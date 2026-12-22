package com.guitarcraft.app

import com.guitarcraft.layout.BarLayout
import com.guitarcraft.layout.BeamGroup
import com.guitarcraft.layout.BeatLayout
import com.guitarcraft.layout.NoteLayout
import com.guitarcraft.layout.PercussionMap
import com.guitarcraft.layout.ScoreLayoutEngine
import com.guitarcraft.layout.TupletSpan
import com.guitarcraft.layout.VoiceLayout
import com.guitarcraft.layout.onStaff
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Track
import com.guitarcraft.model.lyricSyllablesByBeat
import com.guitarcraft.model.showsTimeSignatureAfter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// What the screen, the PNG and the printed page share to draw voices 2 to 4 and dynamics.

// The look of the score, in layout points: a staff space is 6.4.

internal const val STAFF_LINE = 0.35f
internal const val LEDGER_LINE = 0.85f

/** How far a ledger line goes beyond each side of the head. */
internal const val LEDGER_REACH = 1.3f
internal const val STEM_LINE = 0.85f
internal const val BARLINE = 1f
internal const val THICK_BARLINE = 3.2f

/** Between the middles of a thick barline and the thin one beside it, and from there to the repeat dots. */
internal const val BARLINE_GAP = 4.8f
internal const val REPEAT_DOT_GAP = 3.7f
internal const val SYSTEM_LINE = 1.15f

/** Height of a digit over the font size, in the sans-serif fonts of the platforms. */
internal const val DIGIT_HEIGHT = 0.715f

/** Clear space each side of a fret number, where its string line is interrupted. */
internal const val FRET_CLEAR = 1.9f

/** Distance from the middle of a fret label down to its baseline, over the font size; the dead note is a small letter. */
internal fun fretBaseline(note: Note): Float = if (note.isDead) 0.26f else DIGIT_HEIGHT / 2f

/** Where the notes of this bar start, after clef, key, time and repeat signs (the same paddings as the layout engine). */
internal fun BarLayout.leftPad(prevMasterBar: MasterBar?, isFirstInSystem: Boolean): Float {
    val keyWidth = abs(masterBar.keySignature).coerceAtMost(7) * 8f
    return 14f +
        (if (masterBar.isRepeatStart) 10f else 0f) +
        (if (barIndex > 0 && masterBar.showsTimeSignatureAfter(prevMasterBar)) 26f else 0f) +
        (if (barIndex > 0 && prevMasterBar != null && prevMasterBar.keySignature != masterBar.keySignature) keyWidth else 0f) +
        (if (isFirstInSystem) 34f + keyWidth + (if (barIndex == 0) 26f else 0f) else 0f)
}

/** The opening repeat sign stands on the barline, or after clef, key and time at the start of a system. */
internal fun BarLayout.repeatStartX(prevMasterBar: MasterBar?, isFirstInSystem: Boolean): Float =
    if (isFirstInSystem) leftPad(prevMasterBar, true) - 27f else 0f

/** Half the width and height of a filled or half note head; the whole note is wider. */
internal const val HEAD_RX = 4.2f
internal const val HEAD_RY = 2.9f
internal const val HEAD_TILT = -20f
internal const val WHOLE_HEAD_RX = 5.4f

/** How far a head moves right to stand beside another one. */
internal const val HEAD_SHIFT = 2f * HEAD_RX - STEM_LINE

internal const val ACCIDENTAL_GAP = 1f
internal const val BEAM_THICKNESS = 3.2f

/** Space between the (lowest) notation staff and the tablature, before [tabDrop]. */
internal const val NOTATION_TO_TAB = 26f

/** What the rhythm under the tablature takes; it is drawn only without standard notation. */
internal const val RHYTHM_ROW = 30f

/** How far the arrow of a bend ends above the top tab line, and the room between two amounts. */
internal const val BEND_RISE = 19.2f
internal const val BEND_LABEL_ROW = 8f

/** Bar numbers stand this far above the top staff line, on the barline. */
internal const val BAR_NUMBER_RISE = 4f

/** Font size of the time signature: bold digits 12.2 high, two of them fill the staff. */
internal const val TIME_FONT = 17f

// In staff steps (half spaces):
private const val STEM_STEPS = 6.8f
private const val BEAMED_STEM_STEPS = 5.6f
private const val BEAM_STEP = 1.52f
private const val MAX_BEAM_SLOPE = 2
private const val SUB_BEAM_STEPS = 2.2f
private const val TUPLET_STEPS = 1.8f

/** Extra height of a system with a dynamic mark; the marks go there, under the rhythm marks and above the lyrics. */
internal const val DYNAMICS_ROW = 10f

/** Beats closer than this (in layout points) start at the same time. */
private const val SAME_TIME = 0.5f

private fun BeatLayout.playsNote(): Boolean = !beat.isRest && !beat.isEmpty && notes.isNotEmpty()

private fun BeatLayout.startsWith(other: BeatLayout): Boolean = abs(xInBar - other.xInBar) <= SAME_TIME

internal fun noteStaffStep(nl: NoteLayout): Int =
    if (nl.isPercussion) PercussionMap.pieceForMidi(nl.midiPitch).staffStep else nl.stavePitch.staffStep

/** The drawn voices of this bar, voice 1 first. */
private fun BarLayout.voices(): List<VoiceLayout> = listOf(VoiceLayout(0, beats, beamGroups, tupletSpans)) + extraVoices

internal fun BarLayout.mapBeats(move: (BeatLayout) -> BeatLayout): BarLayout =
    copy(beats = beats.map(move), extraVoices = extraVoices.map { it.copy(beats = it.beats.map(move)) })

/** Beats of voice [voiceIndex] if this bar draws that voice, else of voice 1: what a cursor in that voice points at. */
internal fun BarLayout.beatsOfVoice(voiceIndex: Int): List<BeatLayout> =
    extraVoices.firstOrNull { it.voiceIndex == voiceIndex }?.beats ?: beats

/** The voice whose rhythm is written under the tablature: the first one that plays a note in this bar. */
internal fun BarLayout.rhythmVoice(): VoiceLayout = voices().let { all -> all.firstOrNull { v -> v.beats.any { it.playsNote() } } ?: all.first() }

/**
 * The beats drawn on the tablature with their voice index. Rests, chord names, text and tempo are voice 1's only, and a
 * rest is left out where the numbers of another voice would run into it.
 */
internal fun BarLayout.tabBeats(): List<Pair<Int, BeatLayout>> =
    beats.map { bl ->
        val hidden = bl.beat.isRest && extraVoices.any { v -> v.beats.any { it.playsNote() && it.startsWith(bl) } }
        0 to if (hidden) bl.copy(beat = bl.beat.copy(isRest = false, isEmpty = true)) else bl
    } + extraVoices.flatMap { voice ->
        voice.beats.filter { it.playsNote() }
            .map { voice.voiceIndex to it.copy(beat = it.beat.copy(chordName = null, text = null, automation = null)) }
    }

/** The beat of the same voice before or after one, across the barline too, with its bar. */
internal fun adjacentBeat(
    systemBars: List<BarLayout>,
    idxInSys: Int,
    voiceIndex: Int,
    beatIndex: Int,
    forward: Boolean,
): Pair<BarLayout, BeatLayout>? {
    fun BarLayout.ownBeats() = voices().firstOrNull { it.voiceIndex == voiceIndex }?.beats.orEmpty()
    val step = if (forward) 1 else -1
    val bar = systemBars[idxInSys]
    bar.ownBeats().getOrNull(beatIndex + step)?.let { return bar to it }
    val nextBar = systemBars.getOrNull(idxInSys + step) ?: return null
    val beat = nextBar.ownBeats().let { if (forward) it.firstOrNull() else it.lastOrNull() } ?: return null
    return nextBar to beat
}

/** One voice as drawn on one notation staff. */
internal class StaffVoice(
    val beats: List<BeatLayout>,
    /** Only groups with two or more notes left on this staff; the other beats get plain stems and flags. */
    val beamGroups: List<BeamGroup>,
    val tupletSpans: List<TupletSpan>,
    /** Stem direction, or null to choose it by pitch. */
    val stemUp: Boolean?,
    /** Staff steps each rest moves up, by beat index. */
    private val restSteps: Map<Int, Int>,
    /** Beats already moved right by the head shift, because they touch a head of another voice; their accidentals stay. */
    val movedBeats: Set<Int>,
) {
    fun restStep(beatIndex: Int): Int = restSteps[beatIndex] ?: 0
}

internal class Stem(val x: Float, val baseY: Float, val tipY: Float, val flags: Int) {
    val isUp: Boolean get() = tipY < baseY
}

/** The middle line of a beam. */
internal class Beam(val x0: Float, val y0: Float, val x1: Float, val y1: Float)

/** Number of a tuplet with its middle height; with [bracket], a line from [x0] to [x1] whose ends point to the notes. */
internal class TupletMark(val number: Int, val x0: Float, val x1: Float, val y: Float, val bracket: Boolean, val isUp: Boolean)

internal class Stems(val stems: List<Stem>, val beams: List<Beam>, val tuplets: List<TupletMark>)

/**
 * Stems, beams and tuplet marks of this voice: y from the middle line downward for a staff step of [step], x from [centerX] of each
 * beat plus the side of a head [headRx] wide. All stems reach the middle line at least.
 */
internal fun StaffVoice.stems(step: Float, headRx: Float, centerX: (BeatLayout) -> Float): Stems {
    val stems = ArrayList<Stem>()
    val beams = ArrayList<Beam>()
    val side = headRx * (1f - STEM_LINE / 2f / HEAD_RX)
    fun stemsUp(members: List<BeatLayout>) = stemUp ?: (members.flatMap { it.notes }.map(::noteStaffStep).average() < 0.0)
    // The note beside the tip of the stem, and the one at its other end.
    fun BeatLayout.tipStep(up: Boolean) = notes.map(::noteStaffStep).let { if (up) it.max() else it.min() }
    fun BeatLayout.baseStep(up: Boolean) = tipStep(!up)

    val stemOf = HashMap<Int, Stem>()
    val groupOf = HashMap<Int, BeamGroup>()
    fun add(beat: BeatLayout, stem: Stem) {
        stems.add(stem)
        stemOf[beat.beatIndex] = stem
    }
    for (group in beamGroups) {
        val members = (group.startBeatIndex..group.endBeatIndex).mapNotNull { beats.getOrNull(it) }.filter { it.playsNote() }
        if (members.size < 2) continue
        members.forEach { groupOf[it.beatIndex] = group }
        val up = stemsUp(members)
        val dir = if (up) -1f else 1f
        val xs = members.map { centerX(it) - dir * side }
        val slope = if (members.first().notes.first().isPercussion) {
            0f
        } else {
            (members.first().tipStep(up) - members.last().tipStep(up)).coerceIn(-MAX_BEAM_SLOPE, MAX_BEAM_SLOPE) * step
        }
        fun slopeAt(x: Float) = slope * (x - xs.first()) / (xs.last() - xs.first()).coerceAtLeast(1f)
        val length = (BEAMED_STEM_STEPS + (group.maxBeams - 2).coerceAtLeast(0) * BEAM_STEP) * step
        // How far the beam is beyond the middle line at its first note: enough for every stem, and both ends reach the line.
        val reach = members.indices.maxOf { i -> length + dir * (-members[i].tipStep(up) * step - slopeAt(xs[i])) }
        val y0 = dir * maxOf(reach, 0f, -dir * slope)
        members.forEachIndexed { i, b -> add(b, Stem(xs[i], -b.baseStep(up) * step, y0 + slopeAt(xs[i]), flags = 0)) }
        for (level in 1..group.maxBeams) {
            val shift = -dir * (level - 1) * BEAM_STEP * step
            fun add(x0: Float, x1: Float) = beams.add(Beam(x0, y0 + slopeAt(x0) + shift, x1, y0 + slopeAt(x1) + shift))
            var i = 0
            while (i < members.size) {
                var end = i
                while (end < members.size && ScoreLayoutEngine.beamCountForDuration(members[end].beat.duration) >= level) end++
                when (end - i) {
                    0 -> end++
                    1 -> {
                        val length1 = SUB_BEAM_STEPS * step
                        if (i == 0) add(xs[i], xs[i] + length1) else add(xs[i] - length1, xs[i])
                    }
                    else -> add(xs[i], xs[end - 1])
                }
                i = end
            }
        }
    }
    for (b in beats) {
        if (!b.playsNote() || b.beatIndex in groupOf || b.beat.duration == Duration.WHOLE) continue
        val up = stemsUp(listOf(b))
        val dir = if (up) -1f else 1f
        val flags = ScoreLayoutEngine.beamCountForDuration(b.beat.duration)
        val length = (STEM_STEPS + (flags - 2).coerceAtLeast(0) * BEAM_STEP) * step
        val tip = dir * (length - dir * b.tipStep(up) * step).coerceAtLeast(0f)
        add(b, Stem(centerX(b) - dir * side, -b.baseStep(up) * step, tip, flags))
    }
    val tuplets = tupletSpans.mapNotNull { span ->
        val members = (span.startBeatIndex..span.endBeatIndex).mapNotNull { beats.getOrNull(it) }
        val playing = members.filter { it.playsNote() }
        if (playing.isEmpty()) return@mapNotNull null
        val up = playing.firstNotNullOfOrNull { stemOf[it.beatIndex] }?.isUp ?: stemsUp(playing)
        val dir = if (up) -1f else 1f
        // Outside the staff, and beyond all that the group draws on that side.
        val edge = members.maxOf { b ->
            val tip = stemOf[b.beatIndex]?.let { dir * it.tipY } ?: 0f
            val head = when {
                b.playsNote() -> -dir * b.tipStep(up) + 1
                b.beat.isRest -> -dir * restStep(b.beatIndex) + restHalfHeight(b.beat.duration)
                else -> 0f
            }
            maxOf(tip, head * step, 4 * step)
        }
        val group = groupOf[members.first().beatIndex]
        TupletMark(
            number = span.enters,
            x0 = centerX(members.first()) - headRx,
            x1 = centerX(members.last()) + headRx,
            y = dir * (edge + TUPLET_STEPS * step),
            bracket = group == null || playing.size < members.size || groupOf[members.last().beatIndex] !== group,
            isUp = up,
        )
    }
    return Stems(stems, beams, tuplets)
}

/** Beside the heads of a chord with seconds its dots stand right of the displaced ones: how far all of them move. */
internal fun List<NoteLayout>.dotShift(): Float {
    val steps = map(::noteStaffStep).sorted()
    return if (steps.zipWithNext().any { (a, b) -> b - a == 1 }) HEAD_SHIFT else 0f
}

/** Column of each accidental of a chord, 0 nearest to the heads: signs closer than 6 staff steps stand side by side. */
internal fun accidentalColumns(notes: List<NoteLayout>): Map<NoteLayout, Int> {
    val lowest = ArrayList<Int>()
    return notes.filter { !it.isPercussion && it.stavePitch.accidental != 0 }.sortedByDescending(::noteStaffStep).associateWith { note ->
        val step = noteStaffStep(note)
        val column = lowest.indexOfFirst { it - step >= 6 }.takeIf { it >= 0 } ?: lowest.size
        if (column == lowest.size) lowest.add(step) else lowest[column] = step
        column
    }
}

/** Start and end tick in the bar of each beat of a voice. */
private fun List<BeatLayout>.spans(): List<Pair<BeatLayout, IntRange>> {
    var tick = 0
    return map { b -> b to (tick until tick + b.ticks).also { tick += b.ticks } }
}

/** How far a rest sign reaches above and below its middle, in staff steps. */
private fun restHalfHeight(duration: Duration): Int = when (duration) {
    Duration.WHOLE, Duration.HALF -> 1
    Duration.EIGHTH -> 2
    Duration.QUARTER, Duration.SIXTEENTH -> 3
    Duration.THIRTY_SECOND -> 4
    Duration.SIXTY_FOURTH -> 5
}

/**
 * Where a rest of an upper (voice 1 or 3) or lower (2 or 4) voice goes when several voices share the staff: 4 steps
 * from the middle line, or so far that the sign ends 2 steps from the farthest head of another voice sounding at the
 * same time, rounded outward to a line.
 */
private fun restStepClear(up: Boolean, duration: Duration, otherHeads: List<Int>): Int {
    val clear = 2 + restHalfHeight(duration)
    val step = if (up) max(4, (otherHeads.maxOrNull() ?: -clear) + clear) else min(-4, (otherHeads.minOrNull() ?: clear) - clear)
    return if (step % 2 == 0) step else step + if (up) 1 else -1
}

/**
 * The voices to draw on the staff this bar is a view of. Beats whose heads touch those of a lower-numbered voice move
 * right by [headShift] (in layout points).
 */
internal fun BarLayout.staffVoices(grandStaff: Boolean, headShift: Float): List<StaffVoice> {
    val drawn = voices().filter { v -> v.voiceIndex == 0 || v.beats.any { it.playsNote() } }
    val fixedStems = drawn.size > 1 && (!grandStaff || drawn.count { v -> v.beats.any { it.playsNote() } } > 1)
    return drawn.mapIndexed { i, voice ->
        val up = voice.voiceIndex % 2 == 0
        val lower = drawn.take(i).flatMap { it.beats }
        val moved = voice.beats.filter { b -> lower.any { headsTouch(b, it) } }.map { it.beatIndex }.toSet()
        StaffVoice(
            beats = voice.beats.map { if (it.beatIndex in moved) it.copy(xInBar = it.xInBar + headShift) else it },
            beamGroups = voice.beamGroups.filter { g ->
                (g.startBeatIndex..g.endBeatIndex).count { voice.beats.getOrNull(it)?.playsNote() == true } > 1
            },
            tupletSpans = voice.tupletSpans,
            stemUp = if (fixedStems) up else null,
            restSteps = if (drawn.size == 1) emptyMap() else voice.beats.spans().filter { it.first.beat.isRest }.associate { (rest, span) ->
                val heads = drawn.filter { it !== voice }.flatMap { it.beats.spans() }
                    .filter { (b, s) -> b.playsNote() && s.first <= span.last && s.last >= span.first }
                    .flatMap { (b, _) -> b.notes.map(::noteStaffStep) }
                rest.beatIndex to restStepClear(up, rest.beat.duration, heads)
            },
            movedBeats = moved,
        )
    }
}

private fun headsTouch(a: BeatLayout, b: BeatLayout): Boolean {
    if (!a.playsNote() || !b.playsNote() || !a.startsWith(b)) return false
    fun BeatLayout.hollow() = beat.duration == Duration.WHOLE || beat.duration == Duration.HALF
    fun NoteLayout.shape() = if (isPercussion) PercussionMap.pieceForMidi(midiPitch).noteHead else null
    val sameLook = a.hollow() == b.hollow() && a.beat.dotCount == b.beat.dotCount
    return a.notes.any { x ->
        b.notes.any { y ->
            when (abs(noteStaffStep(x) - noteStaffStep(y))) {
                0 -> !sameLook || x.note.isDead != y.note.isDead || x.shape() != y.shape()
                1 -> true
                else -> false
            }
        }
    }
}

/**
 * Where the fret number of [note] goes, as its distance right of the beat, and whether to draw it: a number a
 * lower-numbered voice already has on that string is not drawn twice, a different one moves right by [minShift], or more
 * if the two are too wide for that ([gap] is the room between them).
 */
internal fun BarLayout.placeFret(
    voiceIndex: Int,
    beat: BeatLayout,
    note: Note,
    minShift: Float,
    gap: Float,
    halfWidth: (Note) -> Float,
): Pair<Float, Boolean> {
    if (voiceIndex == 0) return 0f to true
    val lower = voices().filter { it.voiceIndex < voiceIndex }.flatMap { it.beats }
        .filter { it.playsNote() && it.startsWith(beat) }
        .mapNotNull { b -> b.notes.firstOrNull { it.note.string == note.string }?.note }
        .distinctBy { it.fret }
    var shift = 0f
    for ((i, other) in lower.withIndex()) {
        if (other.fret == note.fret) return shift to false
        shift += max(minShift, halfWidth(other) + halfWidth(lower.getOrNull(i + 1) ?: note) + gap)
    }
    return shift to true
}

/** How far a number of another voice moves right on the same string. */
internal const val FRET_SHIFT = 7f

/** How far heads, stems, beams and rests of these voices reach above and below the middle line of their staff. */
private fun List<StaffVoice>.reach(step: Float): Pair<Float, Float> {
    val ys = flatMap { voice ->
        voice.beats.flatMap { b ->
            if (b.beat.isRest) {
                val middle = voice.restStep(b.beatIndex)
                listOf(-1, 1).map { (it * restHalfHeight(b.beat.duration) - middle) * step }
            } else {
                b.notes.map(::noteStaffStep).flatMap { listOf((-it - 1) * step, (1 - it) * step) }
            }
        } + voice.stems(step, 0f) { it.xInBar }.let { drawn ->
            drawn.stems.flatMap { listOf(it.tipY - step / 2f, it.tipY + step / 2f) } + drawn.tuplets.flatMap { listOf(it.y - step, it.y + step) }
        }
    }
    return -(ys.minOrNull() ?: 0f) to (ys.maxOrNull() ?: 0f)
}

/**
 * How far the notation of these bars rises above the top line of their (treble) staff. Notes are written an octave above
 * their sound, so this can reach the marks above the staff, which then move up by it.
 */
internal fun List<BarLayout>.notationRise(step: Float, grandStaff: Boolean): Float =
    maxOfOrNull { bar ->
        (if (grandStaff) bar.onStaff(bass = false) else bar).staffVoices(grandStaff, headShift = 0f).reach(step).first - 4 * step
    }?.coerceAtLeast(0f) ?: 0f

/**
 * The lower edge of each row of marks over a system, as a distance above the notes, and the [height] of them all. A row
 * takes room only if the system has such a mark, so marks of one beat never cross each other or the ending brackets.
 */
internal class MarkRows(
    val palmMute: Float,
    val vibrato: Float,
    /** How often a repeat is played. */
    val repeatCount: Float,
    val fingers: Float,
    val text: Float,
    val tempo: Float,
    val diagram: Float,
    val ending: Float,
    val marker: Float,
    val directions: Float,
    val height: Float,
)

/** Room that palm mutes leave free under them: for accidentals, and for the numbers on the top line of a tablature. */
private const val MARKS_BOTTOM = 6f

/** Room that bar numbers need under the texts. */
private const val BAR_NUMBER_ROOM = 13f

/**
 * Stacks the marks of the bars of one system, for texts [line] high (names) and [smallLine] high (the others).
 * [barMarks]: with the marks of the bars themselves, which only the first of several tracks has. Chords for which
 * [hasDiagram] is true are drawn [diagramHeight] high. [rightFingers]: with a row for the fingers of the right hand.
 */
internal fun List<BarLayout>.markRows(
    line: Float,
    smallLine: Float,
    barMarks: Boolean = true,
    diagramHeight: Float = 0f,
    rightFingers: Boolean = false,
    hasDiagram: (Beat) -> Boolean = { false },
): MarkRows {
    val beats = flatMap { it.tabBeats() }.map { it.second }
    val bars = if (barMarks) map { it.masterBar } else emptyList()
    var y = MARKS_BOTTOM
    fun row(height: Float, shown: Boolean): Float = y.also { if (shown) y += height + 1f }
    val palmMute = row(smallLine, beats.any { it.hasPalmMute() })
    val vibrato = row(VIBRATO_ROW, beats.any { it.hasVibrato() })
    val repeatCount = row(smallLine, bars.any { it.repeatCount > 1 })
    val fingers = row(smallLine, rightFingers && beats.any { b -> b.notes.any { it.note.effects.rightFinger != null } })
    y = max(y, BAR_NUMBER_ROOM)
    return MarkRows(
        palmMute = palmMute,
        vibrato = vibrato,
        repeatCount = repeatCount,
        fingers = fingers,
        text = row(line, beats.any { it.beat.nameOrText(hasDiagram(it.beat)) != null }),
        tempo = row(smallLine, beats.any { (it.beat.automation?.tempoBpm ?: 0) > 0 }),
        diagram = row(diagramHeight, beats.any { hasDiagram(it.beat) }),
        ending = row(smallLine + ENDING_TEXT_DROP, bars.any { it.alternateEndingMask != 0 }),
        marker = row(line, bars.any { !it.marker?.title.isNullOrBlank() }),
        directions = row(smallLine + 2f * DIRECTION_PAD, bars.any { it.directions.isNotEmpty() }),
        height = y + 3f,
    )
}

/** Height of a vibrato wave with its line. */
internal const val VIBRATO_ROW = 4.5f

/** From the line of an ending bracket down to its numbers, and from the edge of a direction's box to its text. */
internal const val ENDING_TEXT_DROP = 1f
internal const val DIRECTION_PAD = 1.5f

internal fun BeatLayout.hasPalmMute(): Boolean = notes.any { it.note.effects.palmMute }

internal fun BeatLayout.hasVibrato(): Boolean = beat.effects.vibrato || notes.any { it.note.effects.vibrato }

/** What stands in the text row at this beat: the chord name or else the text; a diagram has the chord name itself. */
internal fun Beat.nameOrText(hasDiagram: Boolean): String? {
    val written = text?.takeIf { it.isNotBlank() }
    return if (hasDiagram) written?.takeIf { it != chordName } else chordName?.takeIf { it.isNotBlank() } ?: written
}

private const val NUMBER_SPACE = 12f

/** What the tablature of this bar needs free above its top line: for the numbers on it, and for bends, arcs and grace notes. */
private fun BarLayout.spaceAboveTab(): Float {
    val beats = tabBeats().map { it.second }
    val bendRows = beats.maxOfOrNull { b -> (b.bends().values.maxOrNull() ?: -1) + 1 } ?: 0
    val notes = beats.flatMap { it.notes }.map { it.note }
    return when {
        bendRows > 0 -> BEND_RISE + bendRows * BEND_LABEL_ROW + 4f
        notes.any { it.string == 1 && (it.effects.hammerOnPullOff || it.effects.graceNote != null) } -> 21f
        else -> NUMBER_SPACE
    }
}

/** How far the marks above a tablature without notation move up over bends and arcs; numbers alone move nothing. */
internal fun List<BarLayout>.tabRise(): Float = maxOfOrNull { it.spaceAboveTab() }?.takeIf { it > NUMBER_SPACE } ?: 0f

/**
 * How far the tablature of these bars moves down so that low heads, down-stems and rests of the notation stay out of it:
 * what they reach below the bottom line of the lowest staff, less the [gap] between the two staves.
 */
internal fun List<BarLayout>.tabDrop(step: Float, gap: Float, grandStaff: Boolean): Float =
    maxOfOrNull { bar ->
        val low = (if (grandStaff) bar.onStaff(bass = true) else bar).staffVoices(grandStaff, headShift = 0f).reach(step).second - 4 * step
        low.coerceAtLeast(0f) + bar.spaceAboveTab() - gap
    }?.coerceAtLeast(0f) ?: 0f

/** Notes of this beat with a bend, and how many amounts stand below the one of each: equal amounts are written once. */
internal fun BeatLayout.bends(): Map<Note, Int> {
    val amounts = ArrayList<Int>()
    return notes.map { it.note }.filter { it.effects.bendPoints.isNotEmpty() }.associateWith { note ->
        val amount = note.effects.bendPoints.maxOf { it.value }
        if (amount in amounts) -1 else amounts.size.also { amounts.add(amount) }
    }
}

/** The syllables of each lyric line that is drawn, by bar index and beat index of voice 1. ponytail: the first 2 lines only. */
internal fun Track.drawnLyrics(): List<Map<Pair<Int, Int>, String>> = lyrics.take(2).map { lyricSyllablesByBeat(this, it) }

internal fun List<BarLayout>.haveDynamics(marks: Map<Pair<Int, Int>, String>): Boolean =
    any { bar -> bar.beats.any { (bar.barIndex to it.beatIndex) in marks } }
