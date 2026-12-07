package com.guitarcraft.io.gp4

import com.guitarcraft.io.gp5.BinaryReader
import com.guitarcraft.io.gp5.readFingering
import com.guitarcraft.io.gp5.readGraceNote
import com.guitarcraft.model.*

data class Gp3Gp4ReadResult(
    val score: Score,
    val version: String,
    val remainingBytes: Int,
)

/**
 * Clean-room Guitar Pro 3 (v3.00) and Guitar Pro 4 (v4.00 / v4.06) binary reader
 * based on the public GP3/GP4 format spec.
 */
class Gp3Gp4Reader {
    fun read(bytes: ByteArray): Score = readWithDiagnostics(bytes).score

    fun readWithDiagnostics(bytes: ByteArray): Gp3Gp4ReadResult {
        val r = BinaryReader(bytes)

        val header = r.readByteSizeString(30)
        val isGp3 = header.startsWith("FICHIER GUITAR PRO v3.")
        val isGp4 = header.startsWith("FICHIER GUITAR PRO v4.")
        require(isGp3 || isGp4) {
            "Unsupported GP3/GP4 header: '$header'"
        }
        val versionStr = header.removePrefix("FICHIER GUITAR PRO v")
        val isV4 = isGp4

        // Score info (8 strings in GP3/GP4 + notices)
        val title = r.readIntByteSizeString()
        val subtitle = r.readIntByteSizeString()
        val artist = r.readIntByteSizeString()
        val album = r.readIntByteSizeString()
        val music = r.readIntByteSizeString()
        val copyright = r.readIntByteSizeString()
        val tabAuthor = r.readIntByteSizeString()
        val instructions = r.readIntByteSizeString()

        val noticeCount = r.readInt()
        val notices = List(noticeCount) { r.readIntByteSizeString() }

        val defaultTripletFeel = if (r.readBool()) TripletFeel.EIGHTH else TripletFeel.NONE

        // Lyrics (GP4 only: 1 track id + 5 lines)
        var lyricTrack = 0 // 1-based, 0 = none
        var lyricLines = emptyList<LyricLine>()
        if (isV4) {
            lyricTrack = r.readInt()
            lyricLines = List(5) { LyricLine(r.readInt() - 1, r.readIntSizeString()) }.filter { it.text.isNotBlank() }
        }

        val tempo = r.readInt()
        val initialKey = r.readInt()
        if (isV4) {
            r.readByte() // octave
        }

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

        val measureCount = r.readInt()
        val trackCount = r.readInt()

        // Measure headers
        val masterBars = readMasterBars(r, measureCount, initialKey, defaultTripletFeel)

        // Tracks
        val trackTemplates = readTracks(r, trackCount)

        // Measures x Tracks (1 voice per measure-track in GP3/GP4)
        val trackBars = List(trackCount) { mutableListOf<Bar>() }
        for (m in 0 until measureCount) {
            for (t in 0 until trackCount) {
                val beatCount = r.readInt()
                val beats = List(beatCount) { readBeat(r, isV4) }
                trackBars[t].add(Bar(masterBarIndex = m, voices = listOf(Voice(beats))))
            }
        }

        val tracks = trackTemplates.mapIndexed { idx, tr ->
            tr.copy(bars = trackBars[idx], lyrics = if (idx == lyricTrack - 1) lyricLines else emptyList())
        }

        // Standard GP3/GP4 files end with a 4-byte zero trailer (some third-party writers omit it).
        if (r.remaining == 4) {
            val trailer = r.readInt()
            require(trailer == 0) { "Unexpected non-zero 4-byte trailer at EOF: 0x${trailer.toString(16)}" }
        }

        val score = Score(
            title = title,
            subtitle = subtitle,
            artist = artist,
            album = album,
            music = music,
            copyright = copyright,
            tabAuthor = tabAuthor,
            instructions = instructions,
            notices = notices,
            tempo = tempo,
            masterBars = masterBars,
            tracks = tracks,
            midiChannels = midiChannels,
        )

        return Gp3Gp4ReadResult(score = score, version = versionStr, remainingBytes = r.remaining)
    }

    private fun readMasterBars(
        r: BinaryReader,
        count: Int,
        initialKey: Int,
        defaultTripletFeel: TripletFeel,
    ): List<MasterBar> {
        val list = ArrayList<MasterBar>(count)
        var curNum = 4
        var curDen = 4
        var curKey = initialKey

        for (i in 0 until count) {
            val flags = r.readUByte()

            if ((flags and 0x01) != 0) curNum = r.readByte().toInt()
            if ((flags and 0x02) != 0) curDen = r.readByte().toInt()
            val isRepeatStart = (flags and 0x04) != 0
            val repeatCount = if ((flags and 0x08) != 0) r.readByte().toInt() else 0
            val altMask = if ((flags and 0x10) != 0) r.readUByte() else 0
            val marker = if ((flags and 0x20) != 0) {
                Marker(title = r.readIntByteSizeString(), colorRgb = r.readColorRgb())
            } else {
                null
            }
            if ((flags and 0x40) != 0) {
                curKey = r.readByte().toInt()
                r.readByte() // minor/major mode
            }
            val isDoubleBar = (flags and 0x80) != 0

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
                    tripletFeel = defaultTripletFeel,
                ),
            )
        }
        return list
    }

    private fun readTracks(r: BinaryReader, count: Int): List<Track> {
        val list = ArrayList<Track>(count)
        for (i in 0 until count) {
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

    private fun readBeat(r: BinaryReader, isV4: Boolean): Beat {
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

        val chordName = if ((flags and 0x02) != 0) readChord(r, isV4) else null
        val text = if ((flags and 0x04) != 0) r.readIntByteSizeString() else null
        val beatEffects = if ((flags and 0x08) != 0) readBeatEffects(r, isV4) else BeatEffects()

        if ((flags and 0x10) != 0) {
            readMixTableChange(r, isV4)
        }

        val stringFlags = r.readUByte()
        val notes = mutableListOf<Note>()
        for (s in 6 downTo 0) {
            if ((stringFlags and (1 shl s)) != 0) {
                val stringNumber = 7 - s
                notes.add(readNote(r, stringNumber, isV4))
            }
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

    private fun readChord(r: BinaryReader, isV4: Boolean): String {
        val newFormat = r.readUByte()
        if (newFormat == 0) {
            val name = r.readIntByteSizeString()
            val firstFret = r.readInt()
            if (firstFret != 0) {
                r.skip(6 * 4)
            }
            return name
        }
        if (!isV4) {
            // GP3 chord diagram
            r.readUByte() // sharp
            r.skip(3) // blank
            r.readInt() // root
            r.readInt() // type
            r.readInt() // nineElevenThirteen
            r.readInt() // bass
            r.readInt() // tonalityType
            r.readUByte() // added
            val name = r.readByteSizeString(20)
            r.skip(2) // blank
            r.skip(3 * 4) // tonality (fifth, ninth, eleventh)
            r.readInt() // firstFret
            r.skip(6 * 4) // 6 fret ints in GP3
            r.readInt() // barreCount
            r.skip(2 * 4) // 2 barre frets
            r.skip(2 * 4) // 2 barre starts
            r.skip(2 * 4) // 2 barre ends
            r.skip(7) // omissions
            r.skip(1) // blank
            return name
        }
        // GP4 chord diagram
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
        r.skip(7) // omissions
        r.skip(1) // blank
        r.skip(7) // fingerings
        r.readUByte() // showDiagramFingering
        return name
    }

    private fun readBeatEffects(r: BinaryReader, isV4: Boolean): BeatEffects {
        if (!isV4) {
            val f1 = r.readUByte()
            var slap = false
            var pop = false
            var tapping = false
            var tremoloBar: List<BendPoint> = emptyList()
            if ((f1 and 0x20) != 0) {
                val effectType = r.readUByte()
                val effectValue = r.readInt()
                when (effectType) {
                    0 -> tremoloBar = listOf(BendPoint(0, effectValue, false))
                    1 -> tapping = true
                    2 -> slap = true
                    3 -> pop = true
                }
            }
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
            return BeatEffects(
                vibrato = (f1 and 0x01) != 0 || (f1 and 0x02) != 0,
                fadeIn = (f1 and 0x10) != 0,
                slap = slap,
                pop = pop,
                tapping = tapping,
                brushDirection = brush,
                arpeggio = (f1 and 0x40) != 0 && brush == BrushDirection.NONE,
                tremoloBar = tremoloBar,
            )
        }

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

    private fun readMixTableChange(r: BinaryReader, isV4: Boolean) {
        r.readByte() // instrument
        val volume = r.readByte().toInt()
        val balance = r.readByte().toInt()
        val chorus = r.readByte().toInt()
        val reverb = r.readByte().toInt()
        val phaser = r.readByte().toInt()
        val tremolo = r.readByte().toInt()
        val tempo = r.readInt()

        if (volume >= 0) r.readUByte()
        if (balance >= 0) r.readUByte()
        if (chorus >= 0) r.readUByte()
        if (reverb >= 0) r.readUByte()
        if (phaser >= 0) r.readUByte()
        if (tremolo >= 0) r.readUByte()
        if (tempo >= 0) r.readUByte()

        if (isV4) {
            r.readUByte() // changeFlags (apply to all tracks)
        }
    }

    private fun readNote(r: BinaryReader, stringNumber: Int, isV4: Boolean): Note {
        val flags = r.readUByte()

        var isTied = false
        var isDead = false
        if ((flags and 0x20) != 0) {
            when (r.readUByte()) {
                2 -> isTied = true
                3 -> isDead = true
            }
        }

        if ((flags and 0x01) != 0) {
            // Time-independent duration: duration + tuplet
            r.readByte()
            r.readByte()
        }

        val velocityIndex = if ((flags and 0x10) != 0) r.readByte().toInt() else 6
        val dynamic = (15 + velocityIndex * 16).coerceIn(15, 127)

        val fret = if ((flags and 0x20) != 0) r.readByte().toInt() else 0

        var fingers: Pair<LeftHandFinger?, RightHandFinger?> = null to null
        if ((flags and 0x80) != 0) fingers = r.readFingering()

        val effects = (if ((flags and 0x08) != 0) {
            readNoteEffects(r, flags, isV4)
        } else {
            NoteEffects(
                accent = (flags and 0x40) != 0,
                heavyAccent = (flags and 0x02) != 0,
            )
        }).copy(leftFinger = fingers.first, rightFinger = fingers.second)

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

    private fun readNoteEffects(r: BinaryReader, noteFlags: Int, isV4: Boolean): NoteEffects {
        if (!isV4) {
            val ef1 = r.readUByte()
            val bendPoints = if ((ef1 and 0x01) != 0) readBendPoints(r) else emptyList()
            val graceNote = if ((ef1 and 0x10) != 0) r.readGraceNote(hasFlags = false) else null
            val slideTypes = if ((ef1 and 0x04) != 0) setOf(SlideType.SHIFT) else emptySet()
            return NoteEffects(
                bendPoints = bendPoints,
                slideTypes = slideTypes,
                letRing = (ef1 and 0x08) != 0,
                hammerOnPullOff = (ef1 and 0x02) != 0,
                accent = (noteFlags and 0x40) != 0,
                heavyAccent = (noteFlags and 0x02) != 0,
                graceNote = graceNote,
            )
        }

        val ef1 = r.readUByte()
        val ef2 = r.readUByte()

        val bendPoints = if ((ef1 and 0x01) != 0) readBendPoints(r) else emptyList()

        val graceNote = if ((ef1 and 0x10) != 0) r.readGraceNote(hasFlags = false) else null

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
            val slideByte = r.readByte().toInt()
            when (slideByte) {
                1 -> setOf(SlideType.SHIFT)
                2 -> setOf(SlideType.LEGATO)
                3 -> setOf(SlideType.OUT_DOWN)
                4 -> setOf(SlideType.OUT_UP)
                -1 -> setOf(SlideType.IN_BELOW)
                -2 -> setOf(SlideType.IN_ABOVE)
                else -> emptySet()
            }
        } else {
            emptySet()
        }

        val harmonic = if ((ef2 and 0x10) != 0) {
            when (r.readByte().toInt()) {
                1 -> HarmonicType.NATURAL
                3 -> HarmonicType.TAPPED
                4 -> HarmonicType.PINCH
                5 -> HarmonicType.SEMI
                15, 17, 22 -> HarmonicType.ARTIFICIAL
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
