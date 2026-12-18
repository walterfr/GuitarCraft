package com.guitarcraft.app

import com.guitarcraft.layout.BarLayout
import com.guitarcraft.layout.BeamGroup
import com.guitarcraft.layout.BeatLayout
import com.guitarcraft.layout.NoteLayout
import com.guitarcraft.layout.PercussionMap
import com.guitarcraft.layout.VoiceLayout
import com.guitarcraft.layout.onStaff
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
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
    if (isFirstInSystem) leftPad(prevMasterBar, true) - 24f else 0f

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
    /** Stem direction, or null to choose it by pitch. */
    val stemUp: Boolean?,
    /** Staff steps each rest moves up, by beat index. */
    private val restSteps: Map<Int, Int>,
    /** Beats already moved right by the head shift, because they touch a head of another voice; their accidentals stay. */
    val movedBeats: Set<Int>,
) {
    fun restStep(beatIndex: Int): Int = restSteps[beatIndex] ?: 0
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

/**
 * How far the notation of these bars rises above the top line of their (treble) staff: the highest head, [step] per staff
 * step, plus an up-stem of [stemLen]. Notes are written an octave above their sound, so this can reach the marks above
 * the staff, which then move up by it less a small gap.
 */
internal fun List<BarLayout>.notationRise(step: Float, stemLen: Float): Float =
    maxOfOrNull { bar ->
        bar.staffVoices(grandStaff = false, headShift = 0f).maxOf { voice ->
            voice.beats.filter { it.playsNote() }.maxOfOrNull { b ->
                val steps = b.notes.filter { !it.onBassStaff }.map(::noteStaffStep)
                val stemUp = b.beat.duration != Duration.WHOLE && (voice.stemUp ?: (steps.average() < 0.0))
                if (steps.isEmpty()) 0f else (steps.max() - 4) * step + if (stemUp) stemLen else step
            } ?: 0f
        }
    }?.coerceAtLeast(0f) ?: 0f

/**
 * How far the tablature of these bars moves down so that low heads, down-stems and rests of the notation stay out of it:
 * what they reach below the bottom line of the lowest staff, less the [gap] between the two staves (keeping 8 free: a number on the top line reaches 4 above it).
 */
internal fun List<BarLayout>.tabDrop(step: Float, stemLen: Float, gap: Float, grandStaff: Boolean): Float {
    val reach = maxOfOrNull { bar ->
        (if (grandStaff) bar.onStaff(bass = true) else bar).staffVoices(grandStaff, headShift = 0f).maxOf { voice ->
            voice.beats.withIndex().maxOfOrNull { (i, b) ->
                if (b.beat.isRest) {
                    (restHalfHeight(b.beat.duration) - voice.restStep(b.beatIndex) - 4) * step
                } else if (!b.playsNote()) {
                    0f
                } else {
                    // Beamed notes share the stem direction of their group.
                    val group = voice.beamGroups.firstOrNull { i in it.startBeatIndex..it.endBeatIndex }
                    val stemmed = group?.let { g -> voice.beats.slice(g.startBeatIndex..g.endBeatIndex).filter { it.playsNote() } } ?: listOf(b)
                    val stemUp = voice.stemUp ?: (stemmed.flatMap { it.notes }.map(::noteStaffStep).average() < 0.0)
                    val stemDown = b.beat.duration != Duration.WHOLE && !stemUp
                    (-4 - b.notes.minOf(::noteStaffStep)) * step + if (stemDown) stemLen else step
                }
            } ?: 0f
        }
    } ?: 0f
    return (reach - (gap - 8f)).coerceAtLeast(0f)
}

internal fun List<BarLayout>.haveDynamics(marks: Map<Pair<Int, Int>, String>): Boolean =
    any { bar -> bar.beats.any { (bar.barIndex to it.beatIndex) in marks } }
