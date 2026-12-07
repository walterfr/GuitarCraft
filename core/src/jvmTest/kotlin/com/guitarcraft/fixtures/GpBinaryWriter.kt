package com.guitarcraft.fixtures

import com.guitarcraft.model.*

/** Binary dialects the generated fixtures can be written in (version header string, major version, 5.10+ flag). */
internal enum class GpVersion(val header: String, val major: Int) {
    V3_00("FICHIER GUITAR PRO v3.00", 3),
    V4_00("FICHIER GUITAR PRO v4.00", 4),
    V4_06("FICHIER GUITAR PRO v4.06", 4),
    V5_00("FICHIER GUITAR PRO v5.00", 5),
    V5_10("FICHIER GUITAR PRO v5.10", 5),
    ;

    val isV5 get() = major == 5
    val isV4 get() = major == 4
    val isV3 get() = major == 3
    val isV510 get() = this == V5_10
}

/**
 * Test-only clean-room writer for GP3 / GP4 / GP5 binaries, written from the public format description
 * (and mirroring what `Gp3Gp4Reader` / `Gp5Reader` consume). Only the [Score] features the readers
 * decode are written; anything else is a fixture-generator bug and fails fast.
 *
 * @param omitFinalLineBreak GP5 only: leave out the trailing lineBreak byte of the last (bar, track) pair,
 * as some third-party writers do.
 * @param mixTableChange write one mix-table-change record (tempo + volume) on the first beat of bar 3.
 */
internal class GpBinaryWriter(
    private val ver: GpVersion,
    private val omitFinalLineBreak: Boolean = false,
    private val mixTableChange: Boolean = true,
) {
    fun write(score: Score): ByteArray {
        val w = LittleEndianSink()
        w.byteSizeString(ver.header, 30)

        w.intByteString(score.title)
        w.intByteString(score.subtitle)
        w.intByteString(score.artist)
        w.intByteString(score.album)
        if (ver.isV5) w.intByteString(score.words)
        w.intByteString(score.music)
        w.intByteString(score.copyright)
        w.intByteString(score.tabAuthor)
        w.intByteString(score.instructions)
        w.int(score.notices.size)
        score.notices.forEach { w.intByteString(it) }

        if (!ver.isV5) w.bool(score.masterBars.firstOrNull()?.tripletFeel.let { it != null && it != TripletFeel.NONE })

        if (!ver.isV3) writeLyrics(w, score)

        if (ver.isV510) {
            w.int(100) // master volume
            w.int(0) // master reverb
            w.zeros(11) // master EQ
        }
        if (ver.isV5) {
            w.zeros(7 * 4 + 2) // page setup
            listOf(
                "%TITLE%", "%SUBTITLE%", "%ARTIST%", "%ALBUM%", "Words by %WORDS%", "Music by %MUSIC%",
                "Words & Music by %WORDSMUSIC%", "Copyright %COPYRIGHT%", "All rights reserved", "Page %N%/%P%",
            ).forEach { w.intByteString(it) }
            w.intByteString(score.tempoName)
            w.int(score.tempo)
            if (ver.isV510) w.bool(false) // hideTempo
            w.byte(score.masterBars.first().keySignature)
            w.int(0) // octave
        } else {
            w.int(score.tempo)
            w.int(score.masterBars.first().keySignature)
            if (ver.isV4) w.byte(0) // octave
        }

        require(score.midiChannels.size == 64) { "Binary GP needs exactly 64 MIDI channels" }
        for (c in score.midiChannels) {
            w.int(c.instrument)
            w.byte(c.volume); w.byte(c.balance); w.byte(c.chorus); w.byte(c.reverb); w.byte(c.phaser); w.byte(c.tremolo)
            w.zeros(2)
        }
        if (ver.isV5) {
            repeat(19) { w.short(-1) } // directions
            w.int(0) // master reverb
        }

        w.int(score.masterBars.size)
        w.int(score.tracks.size)
        writeMasterBars(w, score.masterBars)
        score.tracks.forEachIndexed { i, t -> writeTrack(w, t, i) }
        if (ver.isV5) w.zeros(if (ver.isV510) 1 else 2)

        for (m in score.masterBars.indices) {
            for ((t, track) in score.tracks.withIndex()) {
                val bar = track.bars[m]
                val voiceCount = if (ver.isV5) 2 else 1
                require(bar.voices.size == voiceCount) { "Bar $m of '${track.name}' needs $voiceCount voice(s)" }
                for (voice in bar.voices) {
                    w.int(voice.beats.size)
                    voice.beats.forEachIndexed { b, beat ->
                        writeBeat(w, beat, mixHere = mixTableChange && m == 3 && t == 0 && b == 0 && voice === bar.voices[0])
                    }
                }
                if (ver.isV5) {
                    val last = m == score.masterBars.size - 1 && t == score.tracks.size - 1
                    if (!(last && omitFinalLineBreak)) w.byte(0) // lineBreak
                }
            }
        }
        if (!ver.isV5) w.int(0) // 4-byte zero EOF trailer
        return w.toByteArray()
    }

    private fun writeLyrics(w: LittleEndianSink, score: Score) {
        val idx = score.tracks.indexOfFirst { it.lyrics.isNotEmpty() }
        w.int(idx + 1)
        val lines = if (idx >= 0) score.tracks[idx].lyrics else emptyList()
        require(lines.size <= 5) { "GP lyrics hold at most 5 lines" }
        repeat(5) { i ->
            val l = lines.getOrNull(i)
            w.int((l?.startBar ?: 0) + 1)
            w.intString(l?.text ?: "")
        }
    }

    private fun writeMasterBars(w: LittleEndianSink, bars: List<MasterBar>) {
        var prev: MasterBar? = null
        for ((i, mb) in bars.withIndex()) {
            if (ver.isV5 && i > 0) w.byte(0)
            val newNum = prev == null || prev.timeSignature.numerator != mb.timeSignature.numerator
            val newDen = prev == null || prev.timeSignature.denominator != mb.timeSignature.denominator
            val newKey = prev != null && prev.keySignature != mb.keySignature
            var flags = 0
            if (newNum) flags = flags or 0x01
            if (newDen) flags = flags or 0x02
            if (mb.isRepeatStart) flags = flags or 0x04
            if (mb.repeatCount > 0) flags = flags or 0x08
            if (mb.alternateEndingMask != 0) flags = flags or 0x10
            if (mb.marker != null) flags = flags or 0x20
            if (newKey) flags = flags or 0x40
            if (mb.isDoubleBar) flags = flags or 0x80
            w.byte(flags)
            if (newNum) w.byte(mb.timeSignature.numerator)
            if (newDen) w.byte(mb.timeSignature.denominator)
            if (mb.repeatCount > 0) w.byte(mb.repeatCount)
            if (ver.isV5) {
                mb.marker?.let { w.intByteString(it.title); w.color(it.colorRgb) }
                if (mb.alternateEndingMask != 0) w.byte(mb.alternateEndingMask)
            } else {
                if (mb.alternateEndingMask != 0) w.byte(mb.alternateEndingMask)
                mb.marker?.let { w.intByteString(it.title); w.color(it.colorRgb) }
            }
            if (newKey) { w.byte(mb.keySignature); w.byte(0) }
            if (ver.isV5) {
                if ((flags and 0x03) != 0) w.raw(byteArrayOf(2, 2, 2, 2)) // beam eighth notes by
                if (mb.alternateEndingMask == 0) w.byte(0)
                w.byte(
                    when (mb.tripletFeel) {
                        TripletFeel.NONE -> 0
                        TripletFeel.EIGHTH -> 1
                        TripletFeel.SIXTEENTH -> 2
                    },
                )
            }
            prev = mb
        }
    }

    private fun writeTrack(w: LittleEndianSink, t: Track, i: Int) {
        if (ver.isV5 && (i == 0 || !ver.isV510)) w.byte(0)
        w.byte(if (t.isPercussion) 0x01 else 0)
        w.byteSizeString(t.name, 40)
        w.int(t.strings.size)
        require(t.strings.size <= 7)
        repeat(7) { w.int(t.strings.getOrElse(it) { 0 }) }
        w.int(t.port); w.int(t.channel); w.int(t.effectChannel); w.int(t.fretCount); w.int(t.capo)
        w.color(t.colorRgb)
        if (ver.isV5) {
            w.short(0) // flags2
            w.byte(0); w.byte(0); w.byte(0) // autoAccentuation, bank, humanize
            w.zeros(3 * 4 + 12)
            w.int(25); w.int(0); w.int(0) // RSE instrument, unknown, soundbank
            if (ver.isV510) w.int(0) else { w.short(0); w.byte(0) } // effect number
            if (ver.isV510) { w.zeros(4); w.intByteString(""); w.intByteString("") }
        }
    }

    private fun writeBeat(w: LittleEndianSink, beat: Beat, mixHere: Boolean) {
        var flags = 0
        if (beat.isDotted) flags = flags or 0x01
        if (beat.chordName != null) flags = flags or 0x02
        if (beat.text != null) flags = flags or 0x04
        val hasEffects = beat.effects != BeatEffects()
        if (hasEffects) flags = flags or 0x08
        if (mixHere) flags = flags or 0x10
        if (beat.tuplet != null) flags = flags or 0x20
        if (beat.isRest || beat.isEmpty) flags = flags or 0x40
        w.byte(flags)
        if ((flags and 0x40) != 0) w.byte(if (beat.isRest) 2 else 0)
        w.byte(beat.duration.gpValue)
        beat.tuplet?.let { w.int(it.enters) }
        beat.chordName?.let { writeChord(w, it) }
        beat.text?.let { w.intByteString(it) }
        if (hasEffects) writeBeatEffects(w, beat.effects)
        if (mixHere) writeMixTableChange(w)

        var stringFlags = 0
        beat.notes.forEach { stringFlags = stringFlags or (1 shl (7 - it.string)) }
        require(beat.notes.map { it.string } == beat.notes.map { it.string }.sorted()) { "notes must be ordered by string" }
        w.byte(stringFlags)
        beat.notes.forEach { writeNote(w, it) }
        if (ver.isV5) w.short(0) // beatFlags2 (no break-secondary byte)
    }

    private fun writeChord(w: LittleEndianSink, name: String) {
        if (name.length < 3) { // old-style chord: name + firstFret
            w.byte(0); w.intByteString(name); w.int(0)
            return
        }
        w.byte(1)
        when {
            ver.isV3 -> {
                w.byte(0); w.zeros(3) // sharp, blank
                repeat(5) { w.int(0) } // root, type, 9/11/13, bass, tonality type
                w.byte(0) // added
                w.byteSizeString(name, 20); w.zeros(2)
                w.zeros(3 * 4) // fifth, ninth, eleventh
                w.int(1) // first fret
                repeat(6) { w.int(it % 3) } // frets
                w.int(0) // barre count
                w.zeros(6 * 4) // barre frets, starts, ends
                w.zeros(7); w.byte(0) // omissions, blank
            }
            else -> { // GP4 / GP5 share this diagram layout
                w.byte(0); w.zeros(3)
                w.byte(0); w.byte(0); w.byte(0) // root, type, 9/11/13
                w.int(0); w.int(0) // bass, tonality type
                w.byte(0) // added
                w.byteSizeString(name, 20); w.zeros(2)
                w.zeros(3) // tonality
                w.int(1) // first fret
                repeat(7) { w.int(if (it < 6) it % 3 else -1) }
                w.byte(0) // barre count
                w.zeros(15); w.zeros(7); w.byte(0) // barre data, omissions, blank
                w.zeros(7) // fingerings
                w.byte(1) // show fingering
            }
        }
    }

    private fun writeBendPoints(w: LittleEndianSink, pts: List<BendPoint>) {
        w.byte(1) // bend type
        w.int(pts.maxOf { it.value })
        w.int(pts.size)
        pts.forEach { w.int(it.position); w.int(it.value); w.bool(it.vibrato) }
    }

    private fun writeBeatEffects(w: LittleEndianSink, e: BeatEffects) {
        val stroke = e.brushDirection != BrushDirection.NONE || e.arpeggio
        val typed = e.slap || e.pop || e.tapping
        val type = if (e.tapping) 1 else if (e.slap) 2 else 3
        if (ver.isV3) {
            require(!e.hasRasgueado && e.pickStroke == PickStroke.NONE)
            val tremolo = e.tremoloBar.isNotEmpty()
            var f1 = 0
            if (e.vibrato) f1 = f1 or 0x02
            if (e.fadeIn) f1 = f1 or 0x10
            if (typed || tremolo) f1 = f1 or 0x20
            if (stroke) f1 = f1 or 0x40
            w.byte(f1)
            if (typed || tremolo) {
                require(!(typed && tremolo))
                if (tremolo) { w.byte(0); w.int(e.tremoloBar.single().value) } else { w.byte(type); w.int(0) }
            }
            if (stroke) writeStroke(w, e)
            return
        }
        var f1 = 0
        var f2 = 0
        if (e.vibrato) f1 = f1 or 0x02
        if (e.fadeIn) f1 = f1 or 0x10
        if (typed) f1 = f1 or 0x20
        if (stroke) f1 = f1 or 0x40
        if (e.hasRasgueado) f2 = f2 or 0x01
        if (e.pickStroke != PickStroke.NONE) f2 = f2 or 0x02
        if (e.tremoloBar.isNotEmpty()) f2 = f2 or 0x04
        w.byte(f1); w.byte(f2)
        if (typed) w.byte(type)
        if (e.tremoloBar.isNotEmpty()) writeBendPoints(w, e.tremoloBar)
        if (stroke) writeStroke(w, e)
        if (e.pickStroke != PickStroke.NONE) w.byte(if (e.pickStroke == PickStroke.UP) 1 else 2)
    }

    private fun writeStroke(w: LittleEndianSink, e: BeatEffects) {
        when (e.brushDirection) {
            BrushDirection.DOWN -> { w.byte(3); w.byte(0) }
            BrushDirection.UP -> { w.byte(0); w.byte(3) }
            BrushDirection.NONE -> { w.byte(0); w.byte(0) } // arpeggio
        }
    }

    private fun writeMixTableChange(w: LittleEndianSink) {
        w.byte(-1) // instrument: unchanged
        if (ver.isV5) w.zeros(16) // RSE instrument
        w.byte(80) // volume
        repeat(5) { w.byte(-1) } // balance, chorus, reverb, phaser, tremolo: unchanged
        if (ver.isV5) w.intByteString("") // tempo name
        w.int(140) // tempo
        w.byte(0) // volume transition
        w.byte(0) // tempo transition
        if (ver.isV510) w.bool(false) // hide tempo
        if (!ver.isV3) w.byte(0) // apply to all tracks
        if (ver.isV5) {
            w.byte(0) // wah
            if (ver.isV510) { w.intByteString(""); w.intByteString("") }
        }
    }

    private fun writeNote(w: LittleEndianSink, n: Note) {
        val e = n.effects
        val hasFingers = e.leftFinger != null || e.rightFinger != null
        val effectBody = e.copy(accent = false, heavyAccent = false, leftFinger = null, rightFinger = null)
        val hasEffects = effectBody != NoteEffects()
        var flags = 0x20 or 0x10 // type + dynamic always present
        if (e.heavyAccent) flags = flags or 0x02
        if (n.isGhost) flags = flags or 0x04
        if (hasEffects) flags = flags or 0x08
        if (e.accent) flags = flags or 0x40
        if (hasFingers) flags = flags or 0x80
        w.byte(flags)
        w.byte(if (n.isTied) 2 else if (n.isDead) 3 else 1)
        w.byte((n.dynamic - 15) / 16)
        w.byte(n.fret)
        if (hasFingers) {
            w.byte(e.leftFinger?.ordinal ?: -1)
            w.byte(e.rightFinger?.ordinal ?: -1)
        }
        if (ver.isV5) w.byte(0) // flags2
        if (hasEffects) writeNoteEffects(w, effectBody)
    }

    private fun writeNoteEffects(w: LittleEndianSink, e: NoteEffects) {
        if (ver.isV3) {
            require(e.slideTypes.all { it == SlideType.SHIFT } && e.harmonic == null && !e.vibrato && !e.palmMute &&
                !e.staccato && e.trillFret == null && e.tremoloPicking == null) { "GP3 note effects: unsupported $e" }
            var ef1 = 0
            if (e.bendPoints.isNotEmpty()) ef1 = ef1 or 0x01
            if (e.hammerOnPullOff) ef1 = ef1 or 0x02
            if (e.slideTypes.isNotEmpty()) ef1 = ef1 or 0x04
            if (e.letRing) ef1 = ef1 or 0x08
            if (e.graceNote != null) ef1 = ef1 or 0x10
            w.byte(ef1)
            if (e.bendPoints.isNotEmpty()) writeBendPoints(w, e.bendPoints)
            e.graceNote?.let { writeGrace(w, it) }
            return
        }
        var ef1 = 0
        var ef2 = 0
        if (e.bendPoints.isNotEmpty()) ef1 = ef1 or 0x01
        if (e.hammerOnPullOff) ef1 = ef1 or 0x02
        if (e.letRing) ef1 = ef1 or 0x08
        if (e.graceNote != null) ef1 = ef1 or 0x10
        if (e.staccato) ef2 = ef2 or 0x01
        if (e.palmMute) ef2 = ef2 or 0x02
        if (e.tremoloPicking != null) ef2 = ef2 or 0x04
        if (e.slideTypes.isNotEmpty()) ef2 = ef2 or 0x08
        if (e.harmonic != null) ef2 = ef2 or 0x10
        if (e.trillFret != null) ef2 = ef2 or 0x20
        if (e.vibrato) ef2 = ef2 or 0x40
        w.byte(ef1); w.byte(ef2)
        if (e.bendPoints.isNotEmpty()) writeBendPoints(w, e.bendPoints)
        e.graceNote?.let { writeGrace(w, it) }
        e.tremoloPicking?.let {
            w.byte(
                when (it) {
                    Duration.EIGHTH -> 1
                    Duration.SIXTEENTH -> 2
                    Duration.THIRTY_SECOND -> 3
                    else -> error("tremolo picking $it not encodable")
                },
            )
        }
        if (e.slideTypes.isNotEmpty()) {
            if (ver.isV5) {
                w.byte(
                    e.slideTypes.sumOf {
                        when (it) {
                            SlideType.SHIFT -> 0x01
                            SlideType.LEGATO -> 0x02
                            SlideType.OUT_DOWN -> 0x04
                            SlideType.OUT_UP -> 0x08
                            SlideType.IN_BELOW -> 0x10
                            SlideType.IN_ABOVE -> 0x20
                        }
                    },
                )
            } else {
                w.byte(
                    when (e.slideTypes.single()) {
                        SlideType.SHIFT -> 1
                        SlideType.LEGATO -> 2
                        SlideType.OUT_DOWN -> 3
                        SlideType.OUT_UP -> 4
                        SlideType.IN_BELOW -> -1
                        SlideType.IN_ABOVE -> -2
                    },
                )
            }
        }
        e.harmonic?.let { h ->
            if (ver.isV5) {
                when (h) {
                    HarmonicType.NATURAL -> w.byte(1)
                    HarmonicType.ARTIFICIAL -> { w.byte(2); w.zeros(3) }
                    HarmonicType.TAPPED -> { w.byte(3); w.byte(12) }
                    HarmonicType.PINCH -> w.byte(4)
                    HarmonicType.SEMI -> w.byte(5)
                }
            } else {
                w.byte(
                    when (h) {
                        HarmonicType.NATURAL -> 1
                        HarmonicType.TAPPED -> 3
                        HarmonicType.PINCH -> 4
                        HarmonicType.SEMI -> 5
                        HarmonicType.ARTIFICIAL -> 15
                    },
                )
            }
        }
        e.trillFret?.let { w.byte(it); w.byte(2) }
    }

    private fun writeGrace(w: LittleEndianSink, g: GraceNote) {
        w.byte(g.fret)
        w.byte(6) // dynamic
        w.byte(if (g.isSlide) 1 else if (g.isHopo) 3 else 0)
        w.byte(
            when (g.duration) {
                Duration.SIXTY_FOURTH -> 1
                Duration.THIRTY_SECOND -> 2
                Duration.SIXTEENTH -> 3
                else -> error("grace duration ${g.duration} not encodable")
            },
        )
        if (ver.isV5) w.byte(if (g.onBeat) 0x02 else 0)
    }
}
