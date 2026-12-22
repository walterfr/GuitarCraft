package com.guitarcraft.layout

import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.showsTimeSignatureAfter
import com.guitarcraft.model.ForcedAccidental
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.Tuplet
import com.guitarcraft.model.lyricSyllablesByBeat
import kotlin.math.max

/**
 * Diatonic staff position and accidental for standard notation.
 * [staffStep] is relative to the middle staff line: B4 = 0 (treble) or D3 = 0 (bass).
 * [accidental] is 0 (none), 1 (sharp), -1 (flat), or 2 (explicit natural sign).
 */
data class StavePitch(
    val staffStep: Int,
    val accidental: Int,
)

data class NoteLayout(
    val note: Note,
    val midiPitch: Int,
    val stavePitch: StavePitch,
    val isPercussion: Boolean,
    /** Grand staff only: true when the note sits on the lower (bass clef) staff; [stavePitch] is relative to that staff. */
    val onBassStaff: Boolean = false,
)

/** Grand-staff split rule: middle C (MIDI 60) and above go to the treble staff, everything below to the bass staff. */
fun isBassStaffPitch(midiPitch: Int): Boolean = midiPitch < 60

/**
 * View of this bar for one staff of a grand staff: notes of other staff are dropped (beats stay, so x positions
 * and beam groups are unchanged); rest beats are kept so both staves show the silence.
 */
fun BarLayout.onStaff(bass: Boolean): BarLayout {
    fun List<BeatLayout>.split() = map { bl -> if (bl.beat.isRest) bl else bl.copy(notes = bl.notes.filter { it.onBassStaff == bass }) }
    return copy(beats = beats.split(), extraVoices = extraVoices.map { it.copy(beats = it.beats.split()) })
}

data class BeatLayout(
    val beatIndex: Int,
    val beat: Beat,
    val xInBar: Float,
    val width: Float,
    val ticks: Int,
    val notes: List<NoteLayout>,
)

data class BeamGroup(
    val startBeatIndex: Int,
    val endBeatIndex: Int,
    val maxBeams: Int,
)

data class TupletSpan(
    val startBeatIndex: Int,
    val endBeatIndex: Int,
    val enters: Int,
)

/** One of voices 2 to 4 ([voiceIndex] 1..3), its beats placed at the x of their time in the bar. */
data class VoiceLayout(
    val voiceIndex: Int,
    val beats: List<BeatLayout>,
    val beamGroups: List<BeamGroup>,
    val tupletSpans: List<TupletSpan>,
)

data class BarLayout(
    val barIndex: Int,
    val masterBar: MasterBar,
    val x: Float,
    val width: Float,
    val beats: List<BeatLayout>,
    val beamGroups: List<BeamGroup>,
    val tupletSpans: List<TupletSpan>,
    /** Voices 2 to 4 that play a note in this bar; [beats] and the rest above are voice 1. */
    val extraVoices: List<VoiceLayout> = emptyList(),
)

data class SystemLayout(
    val systemIndex: Int,
    val bars: List<BarLayout>,
    val width: Float,
)

data class ScoreLayout(
    val trackIndex: Int,
    val stringCount: Int,
    val isPercussion: Boolean,
    val useBassClef: Boolean,
    val systems: List<SystemLayout>,
    val totalWidth: Float,
    /** Two notation staves (treble over bass); [useBassClef] is false then. */
    val grandStaff: Boolean = false,
    /** Notes are written an octave above their sound, as for guitar; the clef carries an 8 below. */
    val octaveClef: Boolean = false,
)

/**
 * Pure-Kotlin layout engine computing proportional beat widths, beam groups,
 * tuplet brackets, MIDI-to-staff mapping, and justified system rows.
 */
class ScoreLayoutEngine(
    private val maxSystemWidth: Float = 920f,
) {
    init {
        require(maxSystemWidth > 0f && maxSystemWidth.isFinite()) {
            "maxSystemWidth must be positive and finite"
        }
    }

    fun layout(score: Score, track: Track): ScoreLayout {
        val stringCount = max(1, track.strings.size)
        val grandStaff = track.grandStaff && !track.isPercussion
        val useBassClef = track.useBassClef
        val octaveClef = !grandStaff && !track.isPercussion

        if (track.bars.isEmpty()) {
            return ScoreLayout(
                trackIndex = track.index,
                stringCount = stringCount,
                isPercussion = track.isPercussion,
                useBassClef = useBassClef,
                systems = emptyList(),
                totalWidth = 0f,
                grandStaff = grandStaff,
                octaveClef = octaveClef,
            )
        }

        val lyrics = track.lyrics.take(LYRIC_LINES).map { lyricSyllablesByBeat(track, it) }
        val rawBars = track.bars.mapIndexed { barIndex, bar ->
            val masterBar = score.masterBars.getOrNull(bar.masterBarIndex)
                ?: score.masterBars.getOrNull(barIndex)
                ?: MasterBar(index = barIndex)
            val prevMasterBar = if (barIndex > 0) {
                val prevBar = track.bars[barIndex - 1]
                score.masterBars.getOrNull(prevBar.masterBarIndex)
                    ?: score.masterBars.getOrNull(barIndex - 1)
            } else {
                null
            }
            layoutRawBar(
                barIndex = barIndex,
                bar = bar,
                masterBar = masterBar,
                prevMasterBar = prevMasterBar,
                track = track,
                useBassClef = useBassClef,
                grandStaff = grandStaff,
                octaveClef = octaveClef,
                lyrics = lyrics,
            )
        }

        val packed = packIntoSystems(rawBars)
        val totalWidth = packed.maxOfOrNull { it.width } ?: 0f

        return ScoreLayout(
            trackIndex = track.index,
            stringCount = stringCount,
            isPercussion = track.isPercussion,
            useBassClef = useBassClef,
            systems = packed,
            totalWidth = totalWidth,
            grandStaff = grandStaff,
            octaveClef = octaveClef,
        )
    }

    private data class RawBar(
        val barIndex: Int,
        val masterBar: MasterBar,
        val baseLeftPad: Float,
        val systemStartExtraPad: Float,
        val rightPad: Float,
        val naturalWidth: Float,
        val beats: List<BeatLayout>,
        val beamGroups: List<BeamGroup>,
        val tupletSpans: List<TupletSpan>,
        val extraVoices: List<VoiceLayout> = emptyList(),
    )

    private fun layoutRawBar(
        barIndex: Int,
        bar: Bar,
        masterBar: MasterBar,
        prevMasterBar: MasterBar?,
        track: Track,
        useBassClef: Boolean,
        grandStaff: Boolean,
        octaveClef: Boolean,
        lyrics: List<Map<Pair<Int, Int>, String>>,
    ): RawBar {
        val beats = bar.voices.firstOrNull()?.beats.orEmpty()
        val extras = bar.voices.withIndex().drop(1).filter { (_, v) -> v.beats.any { !it.isRest && !it.isEmpty && it.notes.isNotEmpty() } }
        val hasTimeChange = masterBar.showsTimeSignatureAfter(prevMasterBar)
        val hasKeyChange = prevMasterBar == null || prevMasterBar.keySignature != masterBar.keySignature
        val keyAccidentals = kotlin.math.abs(masterBar.keySignature).coerceAtMost(7)

        val baseLeftPad = BASE_BAR_LEFT_PAD +
            (if (masterBar.isRepeatStart) 10f else 0f) +
            (if (barIndex > 0 && hasTimeChange) 26f else 0f) +
            (if (barIndex > 0 && hasKeyChange && keyAccidentals > 0) keyAccidentals * 8f else 0f)

        val systemStartExtraPad = SYSTEM_HEADER_BASE_PAD +
            keyAccidentals * 8f +
            (if (barIndex == 0) 26f else 0f)

        val rightPad = BASE_BAR_RIGHT_PAD + if (masterBar.repeatCount > 0) 10f else 0f
        // manual Design Mode width: scales the content area only, paddings stay fixed
        val widthScale = masterBar.widthScale.coerceIn(MasterBar.MIN_WIDTH_SCALE, MasterBar.MAX_WIDTH_SCALE)

        val emptyContent = max(EMPTY_BAR_WIDTH, baseLeftPad + rightPad + 48f) - baseLeftPad - rightPad
        if (beats.isEmpty() && extras.isEmpty()) {
            return RawBar(
                barIndex = barIndex,
                masterBar = masterBar,
                baseLeftPad = baseLeftPad,
                systemStartExtraPad = systemStartExtraPad,
                rightPad = rightPad,
                naturalWidth = (baseLeftPad + rightPad) + emptyContent * widthScale,
                beats = emptyList(),
                beamGroups = emptyList(),
                tupletSpans = emptyList(),
            )
        }

        val preferFlats = masterBar.keySignature < 0
        val beatLayouts = ArrayList<BeatLayout>(beats.size)

        fun noteLayouts(beat: Beat): List<NoteLayout> =
            beat.notes.map { note ->
                val midi = computeMidiPitch(track, note)
                val onBass = grandStaff && isBassStaffPitch(midi)
                val stavePitch = if (track.isPercussion) {
                    percussionMidiToStavePitch(midi)
                } else {
                    midiToStavePitch(if (octaveClef) midi + 12 else midi, useBassClef || onBass, preferFlats, note.forcedAccidental)
                }
                NoteLayout(
                    note = note,
                    midiPitch = midi,
                    stavePitch = stavePitch,
                    isPercussion = track.isPercussion,
                    onBassStaff = onBass,
                )
            }

        // A key signature ends nearer to the notes than a barline, repeat dots or a time signature do.
        val free = if (barIndex > 0 && hasKeyChange && !hasTimeChange && keyAccidentals > 0) 13.8f + keyAccidentals else 18f
        val first = (listOf(beats) + extras.map { (_, voice) -> voice.beats }).mapNotNull { it.firstOrNull() }
            .filter { !it.isRest && !it.isEmpty && it.notes.isNotEmpty() }
            .map { BeatLayout(beatIndex = 0, beat = it, xInBar = 0f, width = 0f, ticks = 0, notes = noteLayouts(it)) }
        val contentStart = baseLeftPad + leadRoom(first, free)
        var cursorX = contentStart

        // Room the other voices need between two times: each beat's own width, by the part of it that falls there.
        fun roomNeeded(from: Long, to: Long): Float = extras.maxOfOrNull { (_, voice) ->
            var start = 0L
            var sum = 0f
            for (beat in voice.beats) {
                val ticks = computeBeatTicks(beat)
                val overlap = minOf(to, start + ticks) - maxOf(from, start)
                if (overlap > 0) sum += computeBeatWidth(ticks) * (overlap.toFloat() / ticks.toFloat())
                start += ticks
            }
            sum
        } ?: 0f

        val widths = FloatArray(beats.size)
        var beatStart = 0L
        for ((i, beat) in beats.withIndex()) {
            val ticks = computeBeatTicks(beat)
            widths[i] = max(computeBeatWidth(ticks), roomNeeded(beatStart, beatStart + ticks)) * widthScale
            beatStart += ticks
        }
        // A syllable has the beats up to the next one, or to the end of the bar; its own beat makes up for what they lack.
        for (line in lyrics) {
            val sung = beats.indices.filter { (barIndex to it) in line }
            for ((k, i) in sung.withIndex()) {
                val next = sung.getOrNull(k + 1)
                var room = if (next == null) rightPad else 0f
                for (j in i until (next ?: beats.size)) room += widths[j]
                val needed = lyricWidth(line.getValue(barIndex to i), MAX_BEAT_WIDTH)
                if (needed > room) widths[i] += needed - room
            }
        }

        // Where voice 1 puts each time of the bar; the other voices are placed between these points.
        val anchorTicks = ArrayList<Long>(beats.size + 2)
        val anchorXs = ArrayList<Float>(beats.size + 2)
        var tick = 0L
        for (i in beats.indices) {
            val beat = beats[i]
            val ticks = computeBeatTicks(beat)
            val width = widths[i]
            anchorTicks.add(tick)
            anchorXs.add(cursorX)
            beatLayouts.add(
                BeatLayout(
                    beatIndex = i,
                    beat = beat,
                    xInBar = cursorX,
                    width = width,
                    ticks = ticks,
                    notes = noteLayouts(beat),
                ),
            )
            cursorX += width
            tick += ticks
        }
        anchorTicks.add(tick)
        anchorXs.add(cursorX)
        val lastTick = extras.maxOfOrNull { (_, v) -> v.beats.sumOf { computeBeatTicks(it).toLong() } } ?: 0L
        if (lastTick > tick) {
            // Another voice goes on after voice 1 ended.
            val needed = roomNeeded(tick, lastTick)
            cursorX += (if (beats.isEmpty()) max(needed, emptyContent) else needed) * widthScale
            anchorTicks.add(lastTick)
            anchorXs.add(cursorX)
        }
        fun xAt(t: Long): Float {
            val i = anchorTicks.indexOfLast { it <= t }
            if (i == anchorTicks.lastIndex) return anchorXs[i]
            return anchorXs[i] + (anchorXs[i + 1] - anchorXs[i]) * ((t - anchorTicks[i]).toFloat() / (anchorTicks[i + 1] - anchorTicks[i]).toFloat())
        }
        val extraVoices = extras.map { (voiceIndex, voice) ->
            var start = 0L
            val placed = voice.beats.mapIndexed { i, beat ->
                val ticks = computeBeatTicks(beat)
                val x = xAt(start)
                start += ticks
                BeatLayout(beatIndex = i, beat = beat, xInBar = x, width = xAt(start) - x, ticks = ticks, notes = noteLayouts(beat))
            }
            VoiceLayout(voiceIndex, placed, computeBeamGroups(placed, masterBar.timeSignature), computeTupletSpans(voice.beats))
        }

        val beamGroups = computeBeamGroups(beatLayouts, masterBar.timeSignature)
        val tupletSpans = computeTupletSpans(beats)
        val naturalWidth = cursorX + rightPad

        return RawBar(
            barIndex = barIndex,
            masterBar = masterBar,
            baseLeftPad = contentStart,
            systemStartExtraPad = systemStartExtraPad,
            rightPad = rightPad,
            naturalWidth = naturalWidth,
            beats = beatLayouts,
            beamGroups = beamGroups,
            tupletSpans = tupletSpans,
            extraVoices = extraVoices,
        )
    }

    private fun packIntoSystems(rawBars: List<RawBar>): List<SystemLayout> {
        val groups = mutableListOf<List<RawBar>>()
        var current = mutableListOf<RawBar>()
        var currentWidth = 0f

        for (raw in rawBars) {
            val effectiveWidth = if (current.isEmpty()) {
                raw.naturalWidth + raw.systemStartExtraPad
            } else {
                raw.naturalWidth
            }

            if (current.isNotEmpty() && currentWidth + effectiveWidth > maxSystemWidth) {
                groups.add(current)
                current = mutableListOf(raw)
                currentWidth = raw.naturalWidth + raw.systemStartExtraPad
            } else {
                current.add(raw)
                currentWidth += effectiveWidth
            }
        }
        if (current.isNotEmpty()) {
            groups.add(current)
        }

        return groups.mapIndexed { sysIdx, group ->
            val isLastSystem = sysIdx == groups.lastIndex
            val naturalTotal = group.foldIndexed(0f) { idx, acc, raw ->
                acc + raw.naturalWidth + if (idx == 0) raw.systemStartExtraPad else 0f
            }

            val shouldJustify = naturalTotal < maxSystemWidth &&
                (!isLastSystem || naturalTotal >= maxSystemWidth * LAST_SYSTEM_JUSTIFY_THRESHOLD)

            val totalExtra = if (shouldJustify) maxSystemWidth - naturalTotal else 0f
            val totalContentWidth = group.sumOf { raw ->
                max(1f, raw.naturalWidth - raw.baseLeftPad - raw.rightPad).toDouble()
            }.toFloat().coerceAtLeast(1f)

            var barX = 0f
            val bars = group.mapIndexed { idxInSys, raw ->
                val headerExtra = if (idxInSys == 0) raw.systemStartExtraPad else 0f
                val leftPad = raw.baseLeftPad + headerExtra
                val contentNatural = max(1f, raw.naturalWidth - raw.baseLeftPad - raw.rightPad)
                val barExtra = totalExtra * (contentNatural / totalContentWidth)
                val justifiedBarWidth = raw.naturalWidth + headerExtra + barExtra

                val targetContent = (justifiedBarWidth - leftPad - raw.rightPad).coerceAtLeast(contentNatural)
                val scale = targetContent / contentNatural
                fun justified(beats: List<BeatLayout>) = beats.map { b ->
                    val offsetFromContentStart = b.xInBar - raw.baseLeftPad
                    b.copy(
                        xInBar = leftPad + offsetFromContentStart * scale,
                        width = b.width * scale,
                    )
                }

                val layout = BarLayout(
                    barIndex = raw.barIndex,
                    masterBar = raw.masterBar,
                    x = barX,
                    width = justifiedBarWidth,
                    beats = justified(raw.beats),
                    beamGroups = raw.beamGroups,
                    tupletSpans = raw.tupletSpans,
                    extraVoices = raw.extraVoices.map { it.copy(beats = justified(it.beats)) },
                )
                barX += justifiedBarWidth
                layout
            }

            SystemLayout(
                systemIndex = sysIdx,
                bars = bars,
                width = barX,
            )
        }
    }

    companion object {
        const val PPQ = 960
        const val WHOLE_TICKS = PPQ * 4
        private const val MIN_BEAT_WIDTH = 18f
        private const val MAX_BEAT_WIDTH = 140f
        private const val BASE_BEAT_PAD = 10f
        private const val QUARTER_BEAT_SLOPE = 26f
        private const val BASE_BAR_LEFT_PAD = 14f
        private const val BASE_BAR_RIGHT_PAD = 12f
        private const val SYSTEM_HEADER_BASE_PAD = 34f
        private const val EMPTY_BAR_WIDTH = 76f
        private const val LAST_SYSTEM_JUSTIFY_THRESHOLD = 0.65f

        fun computeBeatTicks(beat: Beat): Int {
            val baseTicks = WHOLE_TICKS / beat.duration.denominator.coerceAtLeast(1)
            val dottedTicks = beat.augment(baseTicks.toLong()).toInt()
            val tuplet = beat.tuplet
            return if (tuplet != null && tuplet.enters > 0 && tuplet.times > 0) {
                max(1, (dottedTicks * tuplet.times) / tuplet.enters)
            } else {
                max(1, dottedTicks)
            }
        }

        fun computeBeatWidth(ticks: Int): Float {
            val raw = BASE_BEAT_PAD + (ticks.toFloat() / PPQ.toFloat()) * QUARTER_BEAT_SLOPE
            return raw.coerceIn(MIN_BEAT_WIDTH, MAX_BEAT_WIDTH)
        }

        fun computeMidiPitch(track: Track, note: Note): Int {
            return if (!track.isPercussion && note.string in 1..track.strings.size) {
                track.strings[note.string - 1] + track.capo + note.fret
            } else {
                note.fret
            }
        }

        fun midiToStavePitch(
            midiPitch: Int,
            useBassClef: Boolean,
            preferFlats: Boolean = false,
            forced: ForcedAccidental = ForcedAccidental.NONE,
        ): StavePitch {
            val m = midiPitch.coerceIn(0, 127)
            val octave = m / 12
            val pc = m % 12
            val refStep = if (useBassClef) 29 else 41
            // Forced spelling of a white key: B#/E# (sharp) or Cb/Fb (flat); other white keys stay natural.
            val enharmonic = when (forced) {
                ForcedAccidental.SHARP -> when (pc) {
                    0 -> octave * 7 - 1 to 1
                    5 -> octave * 7 + 2 to 1
                    else -> null
                }
                ForcedAccidental.FLAT -> when (pc) {
                    4 -> octave * 7 + 3 to -1
                    11 -> octave * 7 + 7 to -1
                    else -> null
                }
                else -> null
            }
            if (enharmonic != null) return StavePitch(enharmonic.first - refStep, enharmonic.second)
            val flats = when (forced) {
                ForcedAccidental.FLAT -> true
                ForcedAccidental.SHARP -> false
                else -> preferFlats
            }
            val isBlack = pc in intArrayOf(1, 3, 6, 8, 10)
            val (stepInOctave, accidental) = if (flats) {
                when (pc) {
                    0 -> 0 to 0
                    1 -> 1 to -1
                    2 -> 1 to 0
                    3 -> 2 to -1
                    4 -> 2 to 0
                    5 -> 3 to 0
                    6 -> 4 to -1
                    7 -> 4 to 0
                    8 -> 5 to -1
                    9 -> 5 to 0
                    10 -> 6 to -1
                    else -> 6 to 0
                }
            } else {
                when (pc) {
                    0 -> 0 to 0
                    1 -> 0 to 1
                    2 -> 1 to 0
                    3 -> 1 to 1
                    4 -> 2 to 0
                    5 -> 3 to 0
                    6 -> 3 to 1
                    7 -> 4 to 0
                    8 -> 4 to 1
                    9 -> 5 to 0
                    10 -> 5 to 1
                    else -> 6 to 0
                }
            }
            val absStep = octave * 7 + stepInOctave
            // B4 (MIDI 71) = 5*7 + 6 = 41; D3 (MIDI 50) = 4*7 + 1 = 29
            val acc = if (forced == ForcedAccidental.NATURAL && !isBlack) 2 else accidental
            return StavePitch(staffStep = absStep - refStep, accidental = acc)
        }

        fun percussionMidiToStavePitch(midiPitch: Int): StavePitch {
            val step = when (midiPitch) {
                35, 36 -> -3 // Kick
                41, 43 -> -2 // Low floor tom
                38, 40 -> 1  // Snare
                45 -> 0      // Low tom
                47 -> 2      // Mid tom
                48, 50 -> 3  // High tom
                42, 44, 46 -> 5 // Hi-hat
                49, 55, 57 -> 6 // Crash
                51, 53, 59 -> 4 // Ride
                else -> (midiPitch % 7) - 3
            }
            return StavePitch(staffStep = step, accidental = 0)
        }

        fun beamCountForDuration(duration: Duration): Int = when (duration) {
            Duration.EIGHTH -> 1
            Duration.SIXTEENTH -> 2
            Duration.THIRTY_SECOND -> 3
            Duration.SIXTY_FOURTH -> 4
            else -> 0
        }

        fun beamUnitTicksForTimeSignature(ts: TimeSignature): Int {
            val num = ts.numerator.coerceAtLeast(1)
            val den = ts.denominator.coerceAtLeast(1)
            return when {
                den == 8 && num % 3 == 0 -> 1440 // Compound meter (3/8, 6/8, 9/8, 12/8): 3 eighths
                den == 16 && num % 3 == 0 -> 720 // 3/16, 6/16, etc.
                den <= 4 -> (WHOLE_TICKS / den).coerceAtLeast(PPQ)
                else -> PPQ
            }
        }

        fun computeBeamGroups(
            beats: List<BeatLayout>,
            timeSignature: TimeSignature,
        ): List<BeamGroup> {
            if (beats.size < 2) return emptyList()
            val beamUnitTicks = beamUnitTicksForTimeSignature(timeSignature)
            val groups = mutableListOf<BeamGroup>()

            var currentTick = 0
            var groupStart = -1
            var groupUnit = -1
            var groupMaxBeams = 0

            fun flush(endIndex: Int) {
                if (groupStart >= 0 && endIndex > groupStart) {
                    groups.add(
                        BeamGroup(
                            startBeatIndex = groupStart,
                            endBeatIndex = endIndex,
                            maxBeams = groupMaxBeams,
                        ),
                    )
                }
                groupStart = -1
                groupUnit = -1
                groupMaxBeams = 0
            }

            for (i in beats.indices) {
                val bl = beats[i]
                val beat = bl.beat
                val beams = if (!beat.isRest && !beat.isEmpty) beamCountForDuration(beat.duration) else 0
                val unit = currentTick / beamUnitTicks

                if (beams > 0) {
                    if (groupStart >= 0 && unit == groupUnit) {
                        groupMaxBeams = max(groupMaxBeams, beams)
                    } else {
                        flush(i - 1)
                        groupStart = i
                        groupUnit = unit
                        groupMaxBeams = beams
                    }
                } else {
                    flush(i - 1)
                }
                currentTick += bl.ticks
            }
            flush(beats.lastIndex)

            return groups
        }

        fun computeTupletSpans(beats: List<Beat>): List<TupletSpan> {
            if (beats.size < 2) return emptyList()
            val spans = mutableListOf<TupletSpan>()

            var activeTuplet: Tuplet? = null
            var startIdx = -1
            var count = 0
            var firstDenominator: Int? = null
            var uniformDuration = true

            fun flush(endIdx: Int) {
                val t = activeTuplet
                if (t != null && startIdx >= 0 && endIdx > startIdx) {
                    spans.add(TupletSpan(startBeatIndex = startIdx, endBeatIndex = endIdx, enters = t.enters))
                }
                activeTuplet = null
                startIdx = -1
                count = 0
                firstDenominator = null
                uniformDuration = true
            }

            for (i in beats.indices) {
                val t = beats[i].tuplet
                val denom = beats[i].duration.denominator
                if (t == null || t.enters <= 1) {
                    flush(i - 1)
                    continue
                }

                if (activeTuplet == t) {
                    if (denom != firstDenominator) {
                        uniformDuration = false
                    }
                    count++
                    if (uniformDuration && count == t.enters) {
                        flush(i)
                    }
                } else {
                    flush(i - 1)
                    activeTuplet = t
                    startIdx = i
                    count = 1
                    firstDenominator = denom
                    uniformDuration = true
                }
            }
            flush(beats.lastIndex)

            return spans
        }
    }
}
