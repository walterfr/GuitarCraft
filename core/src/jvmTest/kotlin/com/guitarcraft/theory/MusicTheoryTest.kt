package com.guitarcraft.theory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MusicTheoryTest {
    @Test
    fun noteNamesContainTwelveChromaticPitchClasses() {
        assertEquals(12, MusicTheory.NOTE_NAMES.size)
        assertEquals(12, MusicTheory.NOTE_NAMES.toSet().size)
        assertEquals("C", MusicTheory.NOTE_NAMES.first())
        assertEquals("B", MusicTheory.NOTE_NAMES.last())
    }

    @Test
    fun scalesCoverAllTwelveNamedModesAndIntervals() {
        val expectedNames = listOf(
            "Major",
            "Natural Minor",
            "Minor Pentatonic",
            "Major Pentatonic",
            "Blues",
            "Dorian",
            "Phrygian",
            "Lydian",
            "Mixolydian",
            "Harmonic Minor",
            "Melodic Minor",
            "Locrian",
        )
        assertEquals(expectedNames, MusicTheory.SCALES.map { it.name })
        for (scale in MusicTheory.SCALES) {
            assertEquals(0, scale.intervals.first(), "Scale ${scale.name} must start at root 0")
            assertTrue(scale.intervals.all { it in 0..11 })
            assertEquals(scale.intervals.size, scale.intervals.distinct().size)
        }
    }

    @Test
    fun scalePitchClassesAndFretInScaleWorkAcrossRoots() {
        val major = MusicTheory.SCALES.first { it.name == "Major" }
        val naturalMinor = MusicTheory.SCALES.first { it.name == "Natural Minor" }
        val minorPent = MusicTheory.SCALES.first { it.name == "Minor Pentatonic" }

        assertEquals(setOf(0, 2, 4, 5, 7, 9, 11), MusicTheory.scalePitchClasses(0, major))
        assertEquals(
            MusicTheory.scalePitchClasses(0, major),
            MusicTheory.scalePitchClasses(9, naturalMinor),
        )
        assertEquals(
            MusicTheory.scalePitchClasses(9, naturalMinor),
            MusicTheory.scalePitchClasses(-3, naturalMinor),
        )
        assertEquals(setOf(4, 7, 9, 11, 2), MusicTheory.scalePitchClasses(4, minorPent))

        // Open low-E (MIDI 40 = E2) in E Minor Pentatonic: frets 0, 3, 5, 7, 10, 12
        val inScaleFrets = (0..12).filter { MusicTheory.fretInScale(40, it, 4, minorPent) }
        assertEquals(listOf(0, 3, 5, 7, 10, 12), inScaleFrets)
        assertFalse(MusicTheory.fretInScale(40, -1, 4, minorPent))
    }

    @Test
    fun chordLibraryContainsEssentialShapesAndLookupIsCaseInsensitiveTrimmed() {
        val expectedChords = listOf(
            "C", "Cm", "C7", "Cmaj7",
            "D", "Dm", "D7", "Dmaj7",
            "E", "Em", "E7",
            "F", "Fm", "F7", "Fmaj7",
            "G", "Gm", "G7",
            "A", "Am", "A7", "Am7",
            "B", "Bm", "B7",
            "C5", "D5", "E5", "F5", "G5", "A5", "B5",
            "Asus2", "Asus4", "Dsus2", "Dsus4", "Em7", "Cadd9",
        )
        assertTrue(MusicTheory.CHORD_LIBRARY.size >= 36)

        val standardLowToHigh = listOf(40, 45, 50, 55, 59, 64)
        for (name in expectedChords) {
            val shape = MusicTheory.findChordDiagram(name)
            assertNotNull(shape, "Missing chord $name")
            assertEquals(6, shape.frets.size, "Expected 6 strings for $name")
            assertEquals(6, shape.fingers.size, "Expected 6 finger entries for $name")
            assertTrue(shape.baseFret >= 1)
            assertTrue(shape.frets.all { it in -1..24 })

            // Verify root note is actually sounded in the fingering
            val rootPc = MusicTheory.NOTE_NAMES.indexOf(shape.root)
            assertTrue(rootPc >= 0, "Unknown root ${shape.root}")
            val soundedPitchClasses = shape.frets.mapIndexedNotNull { idx, fret ->
                if (fret < 0) null else (standardLowToHigh[idx] + fret) % 12
            }
            assertTrue(rootPc in soundedPitchClasses, "Root ${shape.root} not sounded in $name")
        }

        assertEquals(MusicTheory.findChordDiagram("Cmaj7"), MusicTheory.findChordDiagram("  cmaj7 "))
        assertEquals(MusicTheory.findChordDiagram("Am7"), MusicTheory.findChordDiagram("AM7"))
        assertNull(MusicTheory.findChordDiagram("   "))
        assertNull(MusicTheory.findChordDiagram("Hmaj9"))
    }

    @Test
    fun gmInstrumentsAndTuningPresetsMatchExpectedSpecifications() {
        assertEquals(15, MusicTheory.GM_INSTRUMENTS.size)
        assertEquals(15, MusicTheory.GM_INSTRUMENTS.map { it.first }.toSet().size)
        assertTrue(25 to "Steel Guitar" in MusicTheory.GM_INSTRUMENTS)
        assertTrue(33 to "Finger Bass" in MusicTheory.GM_INSTRUMENTS)
        assertTrue(48 to "String Ensemble" in MusicTheory.GM_INSTRUMENTS)

        assertEquals(15, MusicTheory.TUNING_PRESETS.size)
        val presets = MusicTheory.TUNING_PRESETS.toMap()
        assertEquals(listOf(64, 59, 55, 50, 45, 40), presets["Standard E 6c"])
        assertEquals(listOf(64, 59, 55, 50, 45, 38), presets["Drop D"])
        assertEquals(listOf(63, 58, 54, 49, 44, 39), presets["Eb Standard"])
        assertEquals(listOf(62, 57, 53, 48, 43, 38), presets["D Standard"])
        assertEquals(listOf(62, 57, 53, 48, 43, 36), presets["Drop C"])
        assertEquals(listOf(62, 59, 55, 50, 43, 38), presets["Open G"])
        assertEquals(listOf(62, 57, 54, 50, 45, 38), presets["Open D"])
        assertEquals(listOf(62, 57, 55, 50, 45, 38), presets["DADGAD"])
        assertEquals(listOf(64, 59, 55, 50, 45, 40, 35), presets["7-String Standard"])
        assertEquals(listOf(43, 38, 33, 28), presets["4-String Bass"])
        assertEquals(listOf(43, 38, 33, 28, 23), presets["5-String Bass"])
        assertEquals(listOf(74, 71, 67, 62), presets["Cavaquinho (D G B D)"])
        assertEquals(listOf(69, 64, 60, 67), presets["Ukulele (G C E A)"])
        assertEquals(listOf(64, 59, 55, 50), presets["Ukulele Baritone (D G B E)"])
        assertEquals(listOf(76, 69, 62, 55), presets["Mandolin (G D A E)"])
    }
}
