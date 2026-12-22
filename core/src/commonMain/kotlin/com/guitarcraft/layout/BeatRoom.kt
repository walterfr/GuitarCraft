package com.guitarcraft.layout

import com.guitarcraft.model.Duration
import com.guitarcraft.model.Note
import kotlin.math.abs
import kotlin.math.max

// Sizes of what is drawn beside and under the notes, as far as the layout makes room for it. The pages draw with the same numbers.

/** Lyrics lines shown under the tablature, their font size and the most of one syllable that is drawn. */
internal const val LYRIC_LINES = 2
internal const val LYRIC_FONT = 8f
internal const val LYRIC_MAX_CHARS = 64

/**
 * Beats make room for syllables at the size of the screen, which draws them largest, and a gap that also takes up what the
 * estimate falls short of the real font.
 */
private const val LYRIC_ROOM_FONT = 10f
private const val LYRIC_GAP = 4.5f

/** Size of fret numbers. */
internal const val TAB_FONT = 11f

/** Half the width of a head, as tilted, and of a whole note's. */
internal const val HEAD_HALF = 4.1f
internal const val WHOLE_HEAD_HALF = 5.4f

/** Accidentals nearer than this many steps stand in columns, so far apart. */
private const val ACCIDENTAL_STEPS = 4
internal const val ACCIDENTAL_COLUMN = 7.4f

/** Room between the first notes of a bar and what is before them. */
private const val LEAD_CLEAR = 2f

/** Rough width of [text] in Helvetica at [fontSize], without font metrics. */
internal fun estimateTextWidth(text: String, fontSize: Float, bold: Boolean = false): Float {
    if (text.isEmpty()) return 0f
    var units = 0f
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            units += 0.72f
            i += 2
            continue
        }
        units += when (ch) {
            ' ', '.', ',', '\'', '`', '|', ':', ';', '!', 'i', 'l', 'I' -> 0.28f
            '(', ')', '[', ']', 'f', 'j', 'r', 't', '-', '/' -> 0.35f
            'M', 'W', 'm', 'w', '@' -> 0.82f
            in '\u2E80'..'\uD7FF', in '\uF900'..'\uFFEF' -> 1f
            in '0'..'9' -> 0.556f
            in 'A'..'Z' -> if (bold) 0.70f else 0.67f
            else -> if (bold) 0.56f else 0.53f
        }
        i++
    }
    return units * fontSize
}

/** The first [count] characters, without half of a surrogate pair at the end. */
internal fun String.takeWhole(count: Int): String = take(count).let { if (length > count && it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }

/** The width a beat needs under it for [syllable]; a longer one than [most] is cut when drawn. */
internal fun lyricWidth(syllable: String, most: Float): Float =
    (estimateTextWidth(syllable.takeWhole(LYRIC_MAX_CHARS), LYRIC_ROOM_FONT) + LYRIC_GAP).coerceAtMost(most)

/** What the tablature shows for [note]. */
internal fun tabNoteLabel(note: Note): String = when {
    note.isDead -> "x"
    note.isGhost -> "(${note.fret})"
    note.effects.harmonic != null -> "<${note.fret}>"
    else -> note.fret.toString()
}

/** Staff position of a note; a drum sits where the kit map puts it. */
internal val NoteLayout.step: Int get() = if (isPercussion) PercussionMap.pieceForMidi(midiPitch).staffStep else stavePitch.staffStep

internal fun BeatLayout.sortedNotes(): List<NoteLayout> = notes.sortedBy { it.step }

internal val NoteLayout.drawnStep: Int get() = step.coerceIn(-22, 22)

/**
 * The columns, from the heads to the left, of the accidentals of the last of [beats], which start together, from its lowest
 * note up: for each the first one with room beside the accidentals placed before it.
 */
internal fun accidentalColumns(beats: List<BeatLayout>): List<Int> {
    val columns = mutableListOf<MutableList<Int>>()
    return beats.map { bl ->
        bl.sortedNotes().map { nl ->
            if (nl.stavePitch.accidental == 0) return@map 0
            val free = columns.indexOfFirst { taken -> taken.none { abs(it - nl.drawnStep) in 1 until ACCIDENTAL_STEPS } }
            val column = if (free >= 0) free else columns.size
            if (free < 0) columns.add(mutableListOf())
            columns[column].add(nl.drawnStep)
            column
        }
    }.last()
}

/**
 * How much farther right the content of a bar starts so that what stands left of its first notes keeps clear of the [free]
 * room before their middle: accidentals in more than one column, grace notes and left-hand fingers. [beats] are those that
 * start the bar, from the lowest voice.
 */
internal fun leadRoom(beats: List<BeatLayout>, free: Float): Float {
    var reach = 0f
    for (bass in listOf(false, true)) {
        val staff = beats.map { bl -> bl.copy(notes = bl.notes.filter { it.onBassStaff == bass }) }
        for ((i, bl) in staff.withIndex()) {
            val notes = bl.sortedNotes()
            val columns = accidentalColumns(staff.take(i + 1))
            val lastColumn = notes.indices.filter { notes[it].stavePitch.accidental != 0 }.maxOfOrNull { columns[it] }
            val headHalf = if (bl.beat.duration == Duration.WHOLE) WHOLE_HEAD_HALF else HEAD_HALF
            if (notes.any { it.note.effects.graceNote != null && !it.isPercussion }) {
                reach = max(reach, headHalf + (if (lastColumn == null) 7.1f else 14.2f + lastColumn * ACCIDENTAL_COLUMN))
            } else if (lastColumn != null && lastColumn > 0) {
                reach = max(reach, headHalf + 7.9f + lastColumn * ACCIDENTAL_COLUMN)
            }
            for (nl in notes) reach = max(reach, tabCueReach(nl.note))
        }
    }
    return if (reach > 0f) max(0f, reach + LEAD_CLEAR - free) else 0f
}

/** How far the grace note and left-hand finger beside a fret number reach left of its middle, 0 without them. */
private fun tabCueReach(note: Note): Float {
    val grace = note.effects.graceNote
    val finger = note.effects.leftFinger
    if (grace == null && finger == null) return 0f
    return estimateTextWidth(tabNoteLabel(note), TAB_FONT) / 2f + 1.9f +
        (if (grace != null) estimateTextWidth(grace.fret.toString(), 7.5f, bold = true) + 2f else 0f) +
        (if (finger != null) estimateTextWidth(finger.symbol, 6.5f, bold = true) + 0.5f else 0f)
}
