package com.guitarcraft.layout

/** Notehead shapes used for standard percussion / drum kit notation. */
enum class PercussionNoteHead {
    NORMAL,
    CROSS,
    CIRCLE_CROSS,
    DIAMOND,
    TRIANGLE,
}

/** Mapping from General MIDI drum pitch to drum name, staff step, and notehead shape. */
data class PercussionPiece(
    val midi: Int,
    val name: String,
    val shortLabel: String,
    val staffStep: Int,
    val noteHead: PercussionNoteHead,
)

/**
 * Pure-Kotlin GM percussion mapping for drum notation rendering and legend display.
 * [PercussionPiece.staffStep] is relative to the 5-line middle staff line (0 = line 3, +4 = top line, -4 = bottom line).
 */
object PercussionMap {
    private val PIECES: List<PercussionPiece> = listOf(
        PercussionPiece(35, "Acoustic Bass Drum", "Kick", -3, PercussionNoteHead.NORMAL),
        PercussionPiece(36, "Bass Drum 1", "Kick", -3, PercussionNoteHead.NORMAL),
        PercussionPiece(37, "Side Stick", "XStk", 1, PercussionNoteHead.CROSS),
        PercussionPiece(38, "Acoustic Snare", "Snare", 1, PercussionNoteHead.NORMAL),
        PercussionPiece(39, "Hand Clap", "Clap", 1, PercussionNoteHead.CROSS),
        PercussionPiece(40, "Electric Snare", "Snare", 1, PercussionNoteHead.NORMAL),
        PercussionPiece(41, "Low Floor Tom", "Fl.Tom", -2, PercussionNoteHead.NORMAL),
        PercussionPiece(42, "Closed Hi-Hat", "HH", 5, PercussionNoteHead.CROSS),
        PercussionPiece(43, "High Floor Tom", "Fl.Tom", -2, PercussionNoteHead.NORMAL),
        PercussionPiece(44, "Pedal Hi-Hat", "Ped.HH", -5, PercussionNoteHead.CROSS),
        PercussionPiece(45, "Low Tom", "L.Tom", 0, PercussionNoteHead.NORMAL),
        PercussionPiece(46, "Open Hi-Hat", "Open", 5, PercussionNoteHead.CIRCLE_CROSS),
        PercussionPiece(47, "Low-Mid Tom", "Tom", 2, PercussionNoteHead.NORMAL),
        PercussionPiece(48, "Hi-Mid Tom", "H.Tom", 3, PercussionNoteHead.NORMAL),
        PercussionPiece(49, "Crash Cymbal 1", "Crash", 6, PercussionNoteHead.CROSS),
        PercussionPiece(50, "High Tom", "H.Tom", 3, PercussionNoteHead.NORMAL),
        PercussionPiece(51, "Ride Cymbal 1", "Ride", 4, PercussionNoteHead.CROSS),
        PercussionPiece(52, "Chinese Cymbal", "China", 6, PercussionNoteHead.CROSS),
        PercussionPiece(53, "Ride Bell", "Ride", 4, PercussionNoteHead.DIAMOND),
        PercussionPiece(54, "Tambourine", "Tamb", 5, PercussionNoteHead.DIAMOND),
        PercussionPiece(55, "Splash Cymbal", "Splash", 6, PercussionNoteHead.CROSS),
        PercussionPiece(56, "Cowbell", "Cowbell", 5, PercussionNoteHead.TRIANGLE),
        PercussionPiece(57, "Crash Cymbal 2", "Crash", 6, PercussionNoteHead.CROSS),
        PercussionPiece(59, "Ride Cymbal 2", "Ride", 4, PercussionNoteHead.CROSS),
    )

    private val BY_MIDI: Map<Int, PercussionPiece> = PIECES.associateBy { it.midi }

    private val LEGEND_MIDIS = listOf(36, 38, 47, 42, 46, 49, 53)

    /** Resolves any MIDI drum note to a [PercussionPiece], falling back safely for unmapped GM pitches. */
    fun pieceForMidi(midi: Int): PercussionPiece {
        BY_MIDI[midi]?.let { return it }
        val step = (midi.coerceIn(0, 127) % 7) - 3
        val head = if (midi in 49..59) PercussionNoteHead.CROSS else PercussionNoteHead.NORMAL
        return PercussionPiece(
            midi = midi,
            name = "Percussion $midi",
            shortLabel = "Perc $midi",
            staffStep = step,
            noteHead = head,
        )
    }

    /** Returns the core 7 kit pieces used in the compact drum notation legend strip. */
    fun legendSummary(): List<PercussionPiece> =
        LEGEND_MIDIS.mapNotNull { BY_MIDI[it] }
}
