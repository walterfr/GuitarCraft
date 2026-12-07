package com.guitarcraft.io.gp5

import com.guitarcraft.model.*

data class Gp5ReadResult(
    val score: Score,
    val version: String,
    val remainingBytes: Int,
)

/**
 * Clean-room Guitar Pro 5 (v5.00 & v5.10) binary reader based on the public GP5 format spec.
 */
class Gp5Reader {
    fun read(bytes: ByteArray): Score = readWithDiagnostics(bytes).score

    fun readWithDiagnostics(bytes: ByteArray): Gp5ReadResult {
        val r = BinaryReader(bytes)

        val header = r.readByteSizeString(30)
        require(header.startsWith("FICHIER GUITAR PRO v5.")) {
            "Unsupported GP5 header: '$header'"
        }
        val versionStr = header.removePrefix("FICHIER GUITAR PRO v")
        val versionNum = versionStr.toDoubleOrNull() ?: 5.0
        val isV510 = versionNum >= 5.10 - 1e-6

        // Score info (9 strings + notices)
        val title = r.readIntByteSizeString()
        val subtitle = r.readIntByteSizeString()
        val artist = r.readIntByteSizeString()
        val album = r.readIntByteSizeString()
        val words = r.readIntByteSizeString()
        val music = r.readIntByteSizeString()
        val copyright = r.readIntByteSizeString()
        val tabAuthor = r.readIntByteSizeString()
        val instructions = r.readIntByteSizeString()

        val noticeCount = r.readInt()
        val notices = List(noticeCount) { r.readIntByteSizeString() }

        // Lyrics (1 track id + 5 lines)
        val lyricTrack = r.readInt() // 1-based, 0 = none
        val lyricLines = List(5) { LyricLine(r.readInt() - 1, r.readIntSizeString()) }.filter { it.text.isNotBlank() }

        // RSE Master Effect (v5.10+)
        if (isV510) {
            r.readInt() // masterVolume
            r.readInt() // masterReverb
            r.skip(11) // 11-byte master EQ
        }

        // Page setup: 7 ints + flags short + 10 strings
        r.skip(7 * 4 + 2)
        repeat(10) { r.readIntByteSizeString() }

        // Tempo
        val tempoName = r.readIntByteSizeString()
        val tempo = r.readInt()
        if (isV510) {
            r.readBool() // hideTempo
        }

        // Key signature & octave
        val initialKey = r.readByte().toInt()
        r.readInt() // octave

        // 64 MIDI channels (12 bytes each: instrument:int, 6 ubytes, 2 blank)
        val midiChannels = List(64) {
            val instrument = r.readInt()
            val volume = r.readUByte()
            val balance = r.readUByte()
            val chorus = r.readUByte()
            val reverb = r.readUByte()
            val phaser = r.readUByte()
            val tremolo = r.readUByte()
            r.skip(2)
            MidiChannel(instrument, volume, balance, chorus, reverb, phaser, tremolo)
        }

        // Directions (19 shorts) + masterReverb (int)
        r.skip(19 * 2 + 4)

        val measureCount = r.readInt()
        val trackCount = r.readInt()

        // Measure headers
        val masterBars = readMasterBars(r, measureCount, initialKey)

        // Tracks
        val trackTemplates = readTracks(r, trackCount, isV510)

        // Post-tracks padding
        r.skip(if (isV510) 1 else 2)

        // Measures x Tracks
        val trackBars = List(trackCount) { mutableListOf<Bar>() }
        for (m in 0 until measureCount) {
            for (t in 0 until trackCount) {
                val voices = List(2) {
                    val beatCount = r.readInt()
                    val beats = List(beatCount) { readBeat(r, isV510) }
                    Voice(beats)
                }
                // Some GP5 writers (e.g. TuxGuitar) omit the final trailing lineBreak byte at EOF.
                if (m < measureCount - 1 || t < trackCount - 1 || r.remaining > 0) {
                    r.readUByte() // lineBreak
                }
                trackBars[t].add(Bar(masterBarIndex = m, voices = voices))
            }
        }

        val tracks = trackTemplates.mapIndexed { idx, tr ->
            tr.copy(bars = trackBars[idx], lyrics = if (idx == lyricTrack - 1) lyricLines else emptyList())
        }

        val score = Score(
            title = title,
            subtitle = subtitle,
            artist = artist,
            album = album,
            words = words,
            music = music,
            copyright = copyright,
            tabAuthor = tabAuthor,
            instructions = instructions,
            notices = notices,
            tempo = tempo,
            tempoName = tempoName,
            masterBars = masterBars,
            tracks = tracks,
            midiChannels = midiChannels,
        )

        return Gp5ReadResult(score = score, version = versionStr, remainingBytes = r.remaining)
    }

    private fun readMasterBars(r: BinaryReader, count: Int, initialKey: Int): List<MasterBar> {
        val list = ArrayList<MasterBar>(count)
        var curNum = 4
        var curDen = 4
        var curKey = initialKey

        for (i in 0 until count) {
            if (i > 0) r.skip(1)
            val flags = r.readUByte()

            if ((flags and 0x01) != 0) curNum = r.readByte().toInt()
            if ((flags and 0x02) != 0) curDen = r.readByte().toInt()
            val isRepeatStart = (flags and 0x04) != 0
            val repeatCount = if ((flags and 0x08) != 0) r.readByte().toInt() else 0
            val marker = if ((flags and 0x20) != 0) {
                Marker(title = r.readIntByteSizeString(), colorRgb = r.readColorRgb())
            } else {
                null
            }
            val altMask = if ((flags and 0x10) != 0) r.readUByte() else 0
            if ((flags and 0x40) != 0) {
                curKey = r.readByte().toInt()
                r.readByte() // minor/major mode
            }
            val isDoubleBar = (flags and 0x80) != 0

            if ((flags and 0x03) != 0) {
                r.skip(4) // time signature beam pattern
            }
            if ((flags and 0x10) == 0) {
                r.skip(1)
            }
            val tripletFeel = when (r.readUByte()) {
                1 -> TripletFeel.EIGHTH
                2 -> TripletFeel.SIXTEENTH
                else -> TripletFeel.NONE
            }

            list.add(
                MasterBar(
                    index = i,
                    timeSignature = TimeSignature(curNum, curDen),
                    keySignature = curKey,
                    isRepeatStart = isRepeatStart,
                    repeatCount = repeatCount,
                    alternateEndingMask = altMask,
                    isDoubleBar = isDoubleBar,
                    marker = marker,
                    tripletFeel = tripletFeel,
                ),
            )
        }
        return list
    }

    private fun readTracks(r: BinaryReader, count: Int, isV510: Boolean): List<Track> {
        val list = ArrayList<Track>(count)
        for (i in 0 until count) {
            if (i == 0 || !isV510) r.skip(1)
            val flags1 = r.readUByte()
            val isPercussion = (flags1 and 0x01) != 0
            val name = r.readByteSizeString(40)
            val stringCount = r.readInt()
            val tuningAll = List(7) { r.readInt() }
            val strings = tuningAll.take(stringCount.coerceIn(0, 7))
            val port = r.readInt()
            val channel = r.readInt()
            val effectChannel = r.readInt()
            val fretCount = r.readInt()
            val capo = r.readInt()
            val colorRgb = r.readColorRgb()

            r.skip(2) // flags2 short
            r.readUByte() // autoAccentuation
            r.readUByte() // bank
            r.readUByte() // humanize
            r.skip(3 * 4 + 12) // 3 ints + 12 bytes padding

            // RSE Track settings
            r.readInt() // instrument
            r.readInt() // unknown
            r.readInt() // soundBank
            if (isV510) {
                r.readInt() // effectNumber
            } else {
                r.readShort() // effectNumber
                r.skip(1)
            }
            if (isV510) {
                r.skip(4) // EQ
                r.readIntByteSizeString() // effectName
                r.readIntByteSizeString() // effectCategory
            }

            list.add(
                Track(
                    index = i,
                    name = name,
                    isPercussion = isPercussion,
                    strings = strings,
                    capo = capo,
                    fretCount = fretCount,
                    port = port,
                    channel = channel,
                    effectChannel = effectChannel,
                    colorRgb = colorRgb,
                ),
            )
        }
        return list
    }

    private fun readBeat(r: BinaryReader, isV510: Boolean): Beat {
        val flags = r.readUByte()

        var isEmpty = false
        var isRest = false
        if ((flags and 0x40) != 0) {
            val status = r.readUByte()
            isEmpty = status == 0x00
            isRest = status == 0x02
        }

        val duration = Duration.fromGpValue(r.readByte().toInt())
        val isDotted = (flags and 0x01) != 0

        val tuplet = if ((flags and 0x20) != 0) {
            mapTuplet(r.readInt())
        } else {
            null
        }

        val chordName = if ((flags and 0x02) != 0) readChord(r) else null
        val text = if ((flags and 0x04) != 0) r.readIntByteSizeString() else null
        val beatEffects = if ((flags and 0x08) != 0) readBeatEffects(r) else BeatEffects()

        if ((flags and 0x10) != 0) {
            readMixTableChange(r, isV510)
        }

        val stringFlags = r.readUByte()
        val notes = mutableListOf<Note>()
        for (s in 6 downTo 0) {
            if ((stringFlags and (1 shl s)) != 0) {
                val stringNumber = 7 - s
                notes.add(readNote(r, stringNumber))
            }
        }

        val beatFlags2 = r.readShort().toInt()
        if ((beatFlags2 and 0x0800) != 0) {
            r.readUByte() // breakSecondary
        }

        val beatDynamic = notes.firstOrNull()?.dynamic ?: 95

        return Beat(
            duration = duration,
            isDotted = isDotted,
            tuplet = tuplet,
            isRest = isRest,
            isEmpty = isEmpty,
            text = text,
            chordName = chordName,
            dynamic = beatDynamic,
            notes = notes,
            effects = beatEffects,
        )
    }

    private fun readChord(r: BinaryReader): String {
        val newFormat = r.readUByte()
        if (newFormat == 0) {
            val name = r.readIntByteSizeString()
            val firstFret = r.readInt()
            if (firstFret != 0) {
                r.skip(6 * 4)
            }
            return name
        }
        // GP5 chord diagram header
        r.readUByte() // sharp
        r.skip(3) // 3 blank bytes
        r.readUByte() // root
        r.readUByte() // type
        r.readUByte() // nineElevenThirteen
        r.readInt() // bass
        r.readInt() // tonalityType
        r.readUByte() // added
        val name = r.readByteSizeString(20)
        r.skip(2) // 2 blank bytes
        r.skip(3) // tonality (3 bytes)
        r.readInt() // firstFret
        r.skip(7 * 4) // 7 fret ints
        r.readUByte() // barreCount
        r.skip(5 + 5 + 5) // barre frets, starts, ends
        r.skip(7) // omissions (7 bytes)
        r.skip(1) // blank
        r.skip(7) // fingerings
        r.readUByte() // showDiagramFingering
        return name
    }

    private fun readBeatEffects(r: BinaryReader): BeatEffects {
        val f1 = r.readUByte()
        val f2 = r.readUByte()

        var slap = false
        var pop = false
        var tapping = false
        if ((f1 and 0x20) != 0) {
            when (r.readUByte()) {
                1 -> tapping = true
                2 -> slap = true
                3 -> pop = true
            }
        }

        val tremoloBar = if ((f2 and 0x04) != 0) readBendPoints(r) else emptyList()

        var brush = BrushDirection.NONE
        if ((f1 and 0x40) != 0) {
            val down = r.readUByte()
            val up = r.readUByte()
            brush = when {
                down > 0 -> BrushDirection.DOWN
                up > 0 -> BrushDirection.UP
                else -> BrushDirection.NONE
            }
        }

        val pickStroke = if ((f2 and 0x02) != 0) {
            when (r.readByte().toInt()) {
                1 -> PickStroke.UP
                2 -> PickStroke.DOWN
                else -> PickStroke.NONE
            }
        } else {
            PickStroke.NONE
        }

        return BeatEffects(
            vibrato = (f1 and 0x02) != 0,
            fadeIn = (f1 and 0x10) != 0,
            slap = slap,
            pop = pop,
            tapping = tapping,
            brushDirection = brush,
            arpeggio = (f1 and 0x40) != 0 && brush == BrushDirection.NONE,
            tremoloBar = tremoloBar,
            hasRasgueado = (f2 and 0x01) != 0,
            pickStroke = pickStroke,
        )
    }

    private fun readMixTableChange(r: BinaryReader, isV510: Boolean) {
        r.readByte() // instrument
        r.skip(16) // RSE instrument (4 ints)
        val volume = r.readByte().toInt()
        val balance = r.readByte().toInt()
        val chorus = r.readByte().toInt()
        val reverb = r.readByte().toInt()
        val phaser = r.readByte().toInt()
        val tremolo = r.readByte().toInt()
        r.readIntByteSizeString() // tempoName
        val tempo = r.readInt()

        if (volume >= 0) r.readUByte()
        if (balance >= 0) r.readUByte()
        if (chorus >= 0) r.readUByte()
        if (reverb >= 0) r.readUByte()
        if (phaser >= 0) r.readUByte()
        if (tremolo >= 0) r.readUByte()
        if (tempo >= 0) {
            r.readUByte() // tempo duration
            if (isV510) {
                r.readBool() // hideTempo
            }
        }

        r.readUByte() // changeFlags
        r.readByte() // wahType
        if (isV510) {
            r.readIntByteSizeString() // rseEffectName
            r.readIntByteSizeString() // rseEffectCategory
        }
    }

    private fun readNote(r: BinaryReader, stringNumber: Int): Note {
        val flags = r.readUByte()

        var isTied = false
        var isDead = false
        if ((flags and 0x20) != 0) {
            when (r.readUByte()) {
                2 -> isTied = true
                3 -> isDead = true
            }
        }

        val velocityIndex = if ((flags and 0x10) != 0) r.readByte().toInt() else 6
        val dynamic = (15 + velocityIndex * 16).coerceIn(15, 127)

        val fret = if ((flags and 0x20) != 0) r.readByte().toInt() else 0

        var fingers: Pair<LeftHandFinger?, RightHandFinger?> = null to null
        if ((flags and 0x80) != 0) fingers = r.readFingering()
        if ((flags and 0x01) != 0) {
            r.readDouble() // durationPercent (8 bytes)
        }

        r.readUByte() // flags2 (0x02 = swapAccidentals)

        var effects = NoteEffects()
        if ((flags and 0x08) != 0) {
            effects = readNoteEffects(r, flags)
        } else {
            effects = NoteEffects(
                accent = (flags and 0x40) != 0,
                heavyAccent = (flags and 0x02) != 0,
            )
        }
        effects = effects.copy(leftFinger = fingers.first, rightFinger = fingers.second)

        return Note(
            string = stringNumber,
            fret = fret,
            isTied = isTied,
            isDead = isDead,
            isGhost = (flags and 0x04) != 0,
            dynamic = dynamic,
            effects = effects,
        )
    }

    private fun readNoteEffects(r: BinaryReader, noteFlags: Int): NoteEffects {
        val ef1 = r.readUByte()
        val ef2 = r.readUByte()

        val bendPoints = if ((ef1 and 0x01) != 0) readBendPoints(r) else emptyList()

        val graceNote = if ((ef1 and 0x10) != 0) r.readGraceNote(hasFlags = true) else null

        val tremoloPicking = if ((ef2 and 0x04) != 0) {
            when (r.readUByte()) {
                1 -> Duration.EIGHTH
                2 -> Duration.SIXTEENTH
                3 -> Duration.THIRTY_SECOND
                else -> Duration.EIGHTH
            }
        } else {
            null
        }

        val slideTypes = if ((ef2 and 0x08) != 0) {
            val mask = r.readUByte()
            buildSet {
                if ((mask and 0x01) != 0) add(SlideType.SHIFT)
                if ((mask and 0x02) != 0) add(SlideType.LEGATO)
                if ((mask and 0x04) != 0) add(SlideType.OUT_DOWN)
                if ((mask and 0x08) != 0) add(SlideType.OUT_UP)
                if ((mask and 0x10) != 0) add(SlideType.IN_BELOW)
                if ((mask and 0x20) != 0) add(SlideType.IN_ABOVE)
            }
        } else {
            emptySet()
        }

        val harmonic = if ((ef2 and 0x10) != 0) {
            when (r.readUByte()) {
                1 -> HarmonicType.NATURAL
                2 -> {
                    r.skip(3) // semitone, accidental, octave
                    HarmonicType.ARTIFICIAL
                }
                3 -> {
                    r.readUByte() // tapped fret
                    HarmonicType.TAPPED
                }
                4 -> HarmonicType.PINCH
                5 -> HarmonicType.SEMI
                else -> HarmonicType.NATURAL
            }
        } else {
            null
        }

        val trillFret = if ((ef2 and 0x20) != 0) {
            val fret = r.readUByte()
            r.readUByte() // period
            fret
        } else {
            null
        }

        return NoteEffects(
            bendPoints = bendPoints,
            slideTypes = slideTypes,
            harmonic = harmonic,
            vibrato = (ef2 and 0x40) != 0,
            palmMute = (ef2 and 0x02) != 0,
            letRing = (ef1 and 0x08) != 0,
            hammerOnPullOff = (ef1 and 0x02) != 0,
            staccato = (ef2 and 0x01) != 0,
            accent = (noteFlags and 0x40) != 0,
            heavyAccent = (noteFlags and 0x02) != 0,
            trillFret = trillFret,
            tremoloPicking = tremoloPicking,
            graceNote = graceNote,
        )
    }

    private fun readBendPoints(r: BinaryReader): List<BendPoint> {
        r.readByte() // bendType
        r.readInt() // bendValue
        val count = r.readInt()
        return List(count) {
            val pos = r.readInt()
            val value = r.readInt()
            val vibrato = r.readBool()
            BendPoint(pos, value, vibrato)
        }
    }

    private fun mapTuplet(n: Int): Tuplet? = when (n) {
        3 -> Tuplet(3, 2)
        5 -> Tuplet(5, 4)
        6 -> Tuplet(6, 4)
        7 -> Tuplet(7, 4)
        9 -> Tuplet(9, 8)
        10 -> Tuplet(10, 8)
        11 -> Tuplet(11, 8)
        12 -> Tuplet(12, 8)
        13 -> Tuplet(13, 8)
        else -> null
    }
}
