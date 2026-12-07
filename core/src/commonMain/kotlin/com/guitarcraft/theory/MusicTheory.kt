package com.guitarcraft.theory

/** Named musical scale defined by semitone intervals from the root (0..11). */
data class ScaleDef(
    val name: String,
    val intervals: List<Int>,
)

/**
 * Guitar chord fingering shape.
 * [frets] is ordered low-E (string 6) to high-E (string 1): `-1` muted, `0` open, `>0` fret number.
 */
data class ChordDiagramShape(
    val name: String,
    val root: String,
    val quality: String,
    val baseFret: Int,
    val frets: List<Int>,
    val fingers: List<Int> = emptyList(),
)

/** Clean-room music theory catalog: scales, chord diagrams, GM instruments, and tunings. */
object MusicTheory {
    val NOTE_NAMES: List<String> = listOf(
        "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B",
    )

    val SCALES: List<ScaleDef> = listOf(
        ScaleDef("Major", listOf(0, 2, 4, 5, 7, 9, 11)),
        ScaleDef("Natural Minor", listOf(0, 2, 3, 5, 7, 8, 10)),
        ScaleDef("Minor Pentatonic", listOf(0, 3, 5, 7, 10)),
        ScaleDef("Major Pentatonic", listOf(0, 2, 4, 7, 9)),
        ScaleDef("Blues", listOf(0, 3, 5, 6, 7, 10)),
        ScaleDef("Dorian", listOf(0, 2, 3, 5, 7, 9, 10)),
        ScaleDef("Phrygian", listOf(0, 1, 3, 5, 7, 8, 10)),
        ScaleDef("Lydian", listOf(0, 2, 4, 6, 7, 9, 11)),
        ScaleDef("Mixolydian", listOf(0, 2, 4, 5, 7, 9, 10)),
        ScaleDef("Harmonic Minor", listOf(0, 2, 3, 5, 7, 8, 11)),
        ScaleDef("Melodic Minor", listOf(0, 2, 3, 5, 7, 9, 11)),
        ScaleDef("Locrian", listOf(0, 1, 3, 5, 6, 8, 10)),
    )

    fun scalePitchClasses(rootPitchClass: Int, scale: ScaleDef): Set<Int> {
        val root = normalizePitchClass(rootPitchClass)
        return scale.intervals.mapTo(LinkedHashSet(scale.intervals.size)) { interval ->
            normalizePitchClass(root + interval)
        }
    }

    fun fretInScale(openStringMidi: Int, fret: Int, rootPitchClass: Int, scale: ScaleDef): Boolean {
        if (fret < 0) return false
        val pitchClass = normalizePitchClass(openStringMidi + fret)
        return pitchClass in scalePitchClasses(rootPitchClass, scale)
    }

    val CHORD_LIBRARY: List<ChordDiagramShape> = listOf(
        // C chords
        ChordDiagramShape("C", "C", "Major", 1, listOf(-1, 3, 2, 0, 1, 0), listOf(0, 3, 2, 0, 1, 0)),
        ChordDiagramShape("Cm", "C", "Minor", 1, listOf(-1, 3, 5, 5, 4, 3), listOf(0, 1, 3, 4, 2, 1)),
        ChordDiagramShape("C7", "C", "7", 1, listOf(-1, 3, 2, 3, 1, 0), listOf(0, 3, 2, 4, 1, 0)),
        ChordDiagramShape("Cmaj7", "C", "maj7", 1, listOf(-1, 3, 2, 0, 0, 0), listOf(0, 3, 2, 0, 0, 0)),
        ChordDiagramShape("Cadd9", "C", "add9", 1, listOf(-1, 3, 2, 0, 3, 3), listOf(0, 2, 1, 0, 3, 4)),
        ChordDiagramShape("C5", "C", "5", 1, listOf(-1, 3, 5, 5, -1, -1), listOf(0, 1, 3, 4, 0, 0)),

        // D chords
        ChordDiagramShape("D", "D", "Major", 1, listOf(-1, -1, 0, 2, 3, 2), listOf(0, 0, 0, 1, 3, 2)),
        ChordDiagramShape("Dm", "D", "Minor", 1, listOf(-1, -1, 0, 2, 3, 1), listOf(0, 0, 0, 2, 3, 1)),
        ChordDiagramShape("D7", "D", "7", 1, listOf(-1, -1, 0, 2, 1, 2), listOf(0, 0, 0, 2, 1, 3)),
        ChordDiagramShape("Dmaj7", "D", "maj7", 1, listOf(-1, -1, 0, 2, 2, 2), listOf(0, 0, 0, 1, 1, 1)),
        ChordDiagramShape("Dsus2", "D", "sus2", 1, listOf(-1, -1, 0, 2, 3, 0), listOf(0, 0, 0, 1, 3, 0)),
        ChordDiagramShape("Dsus4", "D", "sus4", 1, listOf(-1, -1, 0, 2, 3, 3), listOf(0, 0, 0, 1, 2, 3)),
        ChordDiagramShape("D5", "D", "5", 1, listOf(-1, -1, 0, 2, 3, -1), listOf(0, 0, 0, 1, 2, 0)),

        // E chords
        ChordDiagramShape("E", "E", "Major", 1, listOf(0, 2, 2, 1, 0, 0), listOf(0, 2, 3, 1, 0, 0)),
        ChordDiagramShape("Em", "E", "Minor", 1, listOf(0, 2, 2, 0, 0, 0), listOf(0, 2, 3, 0, 0, 0)),
        ChordDiagramShape("E7", "E", "7", 1, listOf(0, 2, 0, 1, 0, 0), listOf(0, 2, 0, 1, 0, 0)),
        ChordDiagramShape("Em7", "E", "m7", 1, listOf(0, 2, 0, 0, 0, 0), listOf(0, 2, 0, 0, 0, 0)),
        ChordDiagramShape("E5", "E", "5", 1, listOf(0, 2, 2, -1, -1, -1), listOf(0, 1, 2, 0, 0, 0)),

        // F chords
        ChordDiagramShape("F", "F", "Major", 1, listOf(1, 3, 3, 2, 1, 1), listOf(1, 3, 4, 2, 1, 1)),
        ChordDiagramShape("Fm", "F", "Minor", 1, listOf(1, 3, 3, 1, 1, 1), listOf(1, 3, 4, 1, 1, 1)),
        ChordDiagramShape("F7", "F", "7", 1, listOf(1, 3, 1, 2, 1, 1), listOf(1, 3, 1, 2, 1, 1)),
        ChordDiagramShape("Fmaj7", "F", "maj7", 1, listOf(-1, -1, 3, 2, 1, 0), listOf(0, 0, 3, 2, 1, 0)),
        ChordDiagramShape("F5", "F", "5", 1, listOf(1, 3, 3, -1, -1, -1), listOf(1, 3, 4, 0, 0, 0)),

        // G chords
        ChordDiagramShape("G", "G", "Major", 1, listOf(3, 2, 0, 0, 0, 3), listOf(2, 1, 0, 0, 0, 3)),
        ChordDiagramShape("Gm", "G", "Minor", 1, listOf(3, 5, 5, 3, 3, 3), listOf(1, 3, 4, 1, 1, 1)),
        ChordDiagramShape("G7", "G", "7", 1, listOf(3, 2, 0, 0, 0, 1), listOf(3, 2, 0, 0, 0, 1)),
        ChordDiagramShape("G5", "G", "5", 1, listOf(3, 5, 5, -1, -1, -1), listOf(1, 3, 4, 0, 0, 0)),

        // A chords
        ChordDiagramShape("A", "A", "Major", 1, listOf(-1, 0, 2, 2, 2, 0), listOf(0, 0, 1, 2, 3, 0)),
        ChordDiagramShape("Am", "A", "Minor", 1, listOf(-1, 0, 2, 2, 1, 0), listOf(0, 0, 2, 3, 1, 0)),
        ChordDiagramShape("A7", "A", "7", 1, listOf(-1, 0, 2, 0, 2, 0), listOf(0, 0, 2, 0, 3, 0)),
        ChordDiagramShape("Am7", "A", "m7", 1, listOf(-1, 0, 2, 0, 1, 0), listOf(0, 0, 2, 0, 1, 0)),
        ChordDiagramShape("Asus2", "A", "sus2", 1, listOf(-1, 0, 2, 2, 0, 0), listOf(0, 0, 1, 2, 0, 0)),
        ChordDiagramShape("Asus4", "A", "sus4", 1, listOf(-1, 0, 2, 2, 3, 0), listOf(0, 0, 1, 2, 3, 0)),
        ChordDiagramShape("A5", "A", "5", 1, listOf(-1, 0, 2, 2, -1, -1), listOf(0, 0, 1, 2, 0, 0)),

        // B chords
        ChordDiagramShape("B", "B", "Major", 1, listOf(-1, 2, 4, 4, 4, 2), listOf(0, 1, 2, 3, 4, 1)),
        ChordDiagramShape("Bm", "B", "Minor", 1, listOf(-1, 2, 4, 4, 3, 2), listOf(0, 1, 3, 4, 2, 1)),
        ChordDiagramShape("B7", "B", "7", 1, listOf(-1, 2, 1, 2, 0, 2), listOf(0, 2, 1, 3, 0, 4)),
        ChordDiagramShape("B5", "B", "5", 1, listOf(-1, 2, 4, 4, -1, -1), listOf(0, 1, 3, 4, 0, 0)),
    )

    fun findChordDiagram(name: String): ChordDiagramShape? {
        val query = name.trim()
        if (query.isEmpty()) return null
        return CHORD_LIBRARY.firstOrNull { it.name.equals(query, ignoreCase = true) }
    }

    val GM_INSTRUMENTS: List<Pair<Int, String>> = listOf(
        24 to "Nylon Guitar",
        25 to "Steel Guitar",
        26 to "Jazz Guitar",
        27 to "Clean Electric",
        28 to "Muted Electric",
        29 to "Overdriven Guitar",
        30 to "Distortion Guitar",
        32 to "Acoustic Bass",
        33 to "Finger Bass",
        34 to "Pick Bass",
        35 to "Fretless Bass",
        36 to "Slap Bass",
        0 to "Acoustic Piano",
        16 to "Hammond Organ",
        48 to "String Ensemble",
    )

    val TUNING_PRESETS: List<Pair<String, List<Int>>> = listOf(
        "Standard E 6c" to listOf(64, 59, 55, 50, 45, 40),
        "Drop D" to listOf(64, 59, 55, 50, 45, 38),
        "Eb Standard" to listOf(63, 58, 54, 49, 44, 39),
        "D Standard" to listOf(62, 57, 53, 48, 43, 38),
        "Drop C" to listOf(62, 57, 53, 48, 43, 36),
        "Open G" to listOf(62, 59, 55, 50, 43, 38),
        "Open D" to listOf(62, 57, 54, 50, 45, 38),
        "DADGAD" to listOf(62, 57, 55, 50, 45, 38),
        "7-String Standard" to listOf(64, 59, 55, 50, 45, 40, 35),
        "4-String Bass" to listOf(43, 38, 33, 28),
        "5-String Bass" to listOf(43, 38, 33, 28, 23),
        "Cavaquinho (D G B D)" to listOf(74, 71, 67, 62),
        // Re-entrant: 4th string (G4) is higher than the 3rd (C4); strings stay ordered by index, not pitch.
        "Ukulele (G C E A)" to listOf(69, 64, 60, 67),
        "Ukulele Baritone (D G B E)" to listOf(64, 59, 55, 50),
        "Mandolin (G D A E)" to listOf(76, 69, 62, 55),
    )

    private fun normalizePitchClass(pitchClass: Int): Int = ((pitchClass % 12) + 12) % 12
}
