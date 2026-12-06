package com.guitarcraft.io.gp7

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.model.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Gp7WriterTest {
    private fun resolveFixture(name: String): File {
        val candidates = listOf(File("../fixtures/$name"), File("fixtures/$name"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Fixture not found: $name (cwd=${File(".").absolutePath})")
    }

    @Test
    fun roundTripsRichSyntheticScore() {
        val original = buildRichSyntheticScore()
        val bytes = Gp7Writer().write(original)

        assertTrue(bytes.size >= 4)
        assertEquals(0x50.toByte(), bytes[0])
        assertEquals(0x4B.toByte(), bytes[1])
        assertEquals(0x03.toByte(), bytes[2])
        assertEquals(0x04.toByte(), bytes[3])
        assertEquals("7.0", readZipEntry(bytes, "VERSION")?.decodeToString())
        assertEquals("{}", readZipEntry(bytes, "meta.json")?.decodeToString())
        assertEquals("{}", readZipEntry(bytes, "Content/Preferences.json")?.decodeToString())
        assertNotNull(readZipEntry(bytes, "Content/score.gpif"))

        val reloaded = ScoreLoader().read(bytes)

        assertEquals(original.title, reloaded.title)
        assertEquals(original.subtitle, reloaded.subtitle)
        assertEquals(original.artist, reloaded.artist)
        assertEquals(original.album, reloaded.album)
        assertEquals(original.words, reloaded.words)
        assertEquals(original.music, reloaded.music)
        assertEquals(original.copyright, reloaded.copyright)
        assertEquals(original.tabAuthor, reloaded.tabAuthor)
        assertEquals(original.instructions, reloaded.instructions)
        assertEquals(original.notices, reloaded.notices)
        assertEquals(original.tempo, reloaded.tempo)
        assertEquals(original.masterBars, reloaded.masterBars)
        assertEquals(original.midiChannels, reloaded.midiChannels)
        assertEquals(original.tracks.size, reloaded.tracks.size)
        for (i in original.tracks.indices) {
            assertEquals(original.tracks[i], reloaded.tracks[i], "Track $i mismatch")
        }
        assertEquals(original, reloaded)
    }

    @Test
    fun roundTripsRealFixturesAcrossGp4Gp5AndGpx() {
        val loader = ScoreLoader()
        val writer = Gp7Writer()
        val fixtureNames = listOf(
            "In_My_Life_Harpsichord_Solo.gp5",
            "californication.gpx",
            "abba_gimme.gp4",
        )

        for (name in fixtureNames) {
            val original = loader.read(resolveFixture(name).readBytes())
            val gpBytes = writer.write(original)

            assertTrue(gpBytes.size >= 4, "$name: output too small")
            assertEquals(0x50.toByte(), gpBytes[0], "$name: expected ZIP magic 'P'")
            assertEquals(0x4B.toByte(), gpBytes[1], "$name: expected ZIP magic 'K'")
            assertEquals(0x03.toByte(), gpBytes[2], "$name: expected ZIP magic 0x03")
            assertEquals(0x04.toByte(), gpBytes[3], "$name: expected ZIP magic 0x04")

            val reloaded = loader.read(gpBytes)

            assertEquals(original.tracks.size, reloaded.tracks.size, "$name: track count")
            assertEquals(original.masterBars.size, reloaded.masterBars.size, "$name: masterBar count")
            assertEquals(original.tempo, reloaded.tempo, "$name: tempo")

            for (tIdx in original.tracks.indices) {
                val origTrack = original.tracks[tIdx]
                val newTrack = reloaded.tracks[tIdx]
                assertEquals(origTrack.strings, newTrack.strings, "$name track $tIdx: tuning strings")
                assertEquals(origTrack.bars.size, newTrack.bars.size, "$name track $tIdx: bar count")

                for (bIdx in origTrack.bars.indices) {
                    val origNotes = origTrack.bars[bIdx].voices.flatMap { it.beats }.flatMap { it.notes }
                        .map { it.string to it.fret }
                    val newNotes = newTrack.bars[bIdx].voices.flatMap { it.beats }.flatMap { it.notes }
                        .map { it.string to it.fret }
                    assertEquals(origNotes.size, newNotes.size, "$name track $tIdx bar $bIdx: note count")
                    assertEquals(origNotes, newNotes, "$name track $tIdx bar $bIdx: (string, fret) pairs")
                }
            }
        }
    }

    private fun buildRichSyntheticScore(): Score {
        val guitarStrings = listOf(64, 59, 55, 50, 45, 40)

        val masterBars = listOf(
            MasterBar(
                index = 0,
                timeSignature = TimeSignature(4, 4),
                keySignature = 1,
                isRepeatStart = true,
                repeatCount = 0,
                alternateEndingMask = 0,
                isDoubleBar = false,
                marker = Marker("Intro & Verse", 0x60A5FA),
                tripletFeel = TripletFeel.EIGHTH,
            ),
            MasterBar(
                index = 1,
                timeSignature = TimeSignature(7, 8),
                keySignature = -2,
                isRepeatStart = false,
                repeatCount = 2,
                alternateEndingMask = 0b01,
                isDoubleBar = true,
                marker = Marker("Bridge <1>", 0x60A5FA),
                tripletFeel = TripletFeel.SIXTEENTH,
            ),
            MasterBar(
                index = 2,
                timeSignature = TimeSignature(4, 4),
                keySignature = 0,
                isRepeatStart = false,
                repeatCount = 0,
                alternateEndingMask = 0b10,
                isDoubleBar = false,
                marker = null,
                tripletFeel = TripletFeel.NONE,
            ),
        )

        val guitarBar0 = Bar(
            masterBarIndex = 0,
            voices = listOf(
                Voice(
                    beats = listOf(
                        Beat(
                            duration = Duration.QUARTER,
                            isDotted = true,
                            chordName = "Am7 & \"9\"",
                            text = "Let ring <intro>",
                            dynamic = 95,
                            effects = BeatEffects(
                                fadeIn = true,
                                brushDirection = BrushDirection.DOWN,
                                pickStroke = PickStroke.DOWN,
                            ),
                            notes = listOf(
                                Note(
                                    string = 1,
                                    fret = 7,
                                    dynamic = 95,
                                    effects = NoteEffects(
                                        bendPoints = listOf(
                                            BendPoint(0, 0),
                                            BendPoint(50, 100),
                                            BendPoint(100, 100),
                                        ),
                                        vibrato = true,
                                        letRing = true,
                                        accent = true,
                                    ),
                                ),
                                Note(
                                    string = 2,
                                    fret = 5,
                                    dynamic = 95,
                                    effects = NoteEffects(
                                        palmMute = true,
                                        hammerOnPullOff = true,
                                        staccato = true,
                                    ),
                                ),
                            ),
                        ),
                        Beat(
                            duration = Duration.EIGHTH,
                            tuplet = Tuplet(3, 2),
                            dynamic = 111,
                            effects = BeatEffects(
                                arpeggio = true,
                                hasRasgueado = true,
                                pickStroke = PickStroke.UP,
                            ),
                            notes = listOf(
                                Note(
                                    string = 3,
                                    fret = 9,
                                    isTied = true,
                                    dynamic = 111,
                                    effects = NoteEffects(
                                        slideTypes = setOf(SlideType.SHIFT, SlideType.LEGATO),
                                        harmonic = HarmonicType.NATURAL,
                                        heavyAccent = true,
                                    ),
                                ),
                            ),
                        ),
                        Beat(
                            duration = Duration.SIXTEENTH,
                            isRest = true,
                            dynamic = 63,
                            notes = emptyList(),
                        ),
                    ),
                ),
                Voice(
                    beats = listOf(
                        Beat(
                            duration = Duration.HALF,
                            dynamic = 47,
                            notes = listOf(
                                Note(
                                    string = 6,
                                    fret = 0,
                                    isDead = true,
                                    isGhost = true,
                                    dynamic = 47,
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val guitarBar1 = Bar(
            masterBarIndex = 1,
            voices = listOf(
                Voice(
                    beats = listOf(
                        Beat(
                            duration = Duration.QUARTER,
                            chordName = "C/G",
                            dynamic = 127,
                            effects = BeatEffects(
                                brushDirection = BrushDirection.UP,
                                slap = true,
                                pop = true,
                            ),
                            notes = listOf(
                                Note(
                                    string = 2,
                                    fret = 10,
                                    dynamic = 127,
                                    effects = NoteEffects(
                                        bendPoints = listOf(
                                            BendPoint(0, 0),
                                            BendPoint(25, 100),
                                            BendPoint(75, 100),
                                            BendPoint(100, 0),
                                        ),
                                        slideTypes = setOf(
                                            SlideType.OUT_DOWN,
                                            SlideType.OUT_UP,
                                            SlideType.IN_BELOW,
                                            SlideType.IN_ABOVE,
                                        ),
                                        harmonic = HarmonicType.PINCH,
                                        trillFret = 12,
                                    ),
                                ),
                            ),
                        ),
                        Beat(
                            duration = Duration.THIRTY_SECOND,
                            dynamic = 79,
                            notes = listOf(
                                Note(
                                    string = 4,
                                    fret = 12,
                                    dynamic = 79,
                                    effects = NoteEffects(harmonic = HarmonicType.ARTIFICIAL),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val guitarBar2 = Bar(
            masterBarIndex = 2,
            voices = listOf(
                Voice(
                    beats = listOf(
                        Beat(
                            duration = Duration.WHOLE,
                            dynamic = 31,
                            notes = listOf(
                                Note(
                                    string = 5,
                                    fret = 5,
                                    dynamic = 31,
                                    effects = NoteEffects(harmonic = HarmonicType.TAPPED),
                                ),
                                Note(
                                    string = 1,
                                    fret = 12,
                                    dynamic = 31,
                                    effects = NoteEffects(harmonic = HarmonicType.SEMI),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val drumBar0 = Bar(
            masterBarIndex = 0,
            voices = listOf(
                Voice(
                    beats = listOf(
                        Beat(
                            duration = Duration.QUARTER,
                            dynamic = 95,
                            notes = listOf(
                                Note(string = 1, fret = 36, dynamic = 95),
                                Note(string = 2, fret = 42, dynamic = 95),
                            ),
                        ),
                        Beat(
                            duration = Duration.QUARTER,
                            dynamic = 15,
                            notes = listOf(
                                Note(string = 1, fret = 38, isGhost = true, dynamic = 15),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val drumBar1 = Bar(masterBarIndex = 1, voices = emptyList())
        val drumBar2 = Bar(masterBarIndex = 2, voices = emptyList())

        return Score(
            title = "Test & <Title> \"1\" 'A'",
            subtitle = "Sub & Title",
            artist = "GuitarCRAFT <Artist>",
            album = "Album '2026'",
            words = "Lyricist & Co",
            music = "Composer <1>",
            copyright = "© 2026 GuitarCRAFT",
            tabAuthor = "Tabber",
            instructions = "Play with capo on fret 2",
            notices = listOf("Line 1 & more", "Line 2 <end>"),
            tempo = 132,
            masterBars = masterBars,
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Lead & Rhythm",
                    isPercussion = false,
                    strings = guitarStrings,
                    capo = 2,
                    fretCount = 22,
                    channel = 0,
                    colorRgb = 0x336699,
                    bars = listOf(guitarBar0, guitarBar1, guitarBar2),
                ),
                Track(
                    index = 1,
                    name = "Drums",
                    isPercussion = true,
                    strings = emptyList(),
                    capo = 0,
                    fretCount = 24,
                    channel = 9,
                    colorRgb = 0xCC4422,
                    bars = listOf(drumBar0, drumBar1, drumBar2),
                ),
            ),
            midiChannels = listOf(
                MidiChannel(
                    instrument = 29,
                    volume = 100,
                    balance = 64,
                    chorus = 0,
                    reverb = 0,
                    phaser = 0,
                    tremolo = 0,
                ),
                MidiChannel(
                    instrument = 0,
                    volume = 100,
                    balance = 64,
                    chorus = 0,
                    reverb = 0,
                    phaser = 0,
                    tremolo = 0,
                ),
            ),
        )
    }
}
