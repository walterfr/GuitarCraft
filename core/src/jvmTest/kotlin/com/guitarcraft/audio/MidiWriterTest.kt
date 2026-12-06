package com.guitarcraft.audio

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.MidiChannel
import com.guitarcraft.model.Note
import com.guitarcraft.model.NoteEffects
import com.guitarcraft.model.Score
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import java.io.ByteArrayInputStream
import java.io.File
import javax.sound.midi.MidiSystem
import javax.sound.midi.Sequence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MidiWriterTest {
    private val writer = MidiWriter()
    private val sequencer = ScoreSequencer()

    private fun resolveFixture(name: String): File {
        val candidates = listOf(File("../fixtures/$name"), File("fixtures/$name"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Fixture not found: $name (cwd=${File(".").absolutePath})")
    }

    @Test
    fun writesValidSmfFormat1ForSyntheticScore() {
        val score = Score(
            tempo = 132,
            masterBars = listOf(
                MasterBar(index = 0, timeSignature = TimeSignature(4, 4)),
                MasterBar(index = 1, timeSignature = TimeSignature(4, 4)),
            ),
            midiChannels = listOf(
                MidiChannel(instrument = 25, volume = 100, balance = 64, chorus = 0, reverb = 0, phaser = 0, tremolo = 0),
                MidiChannel(instrument = 33, volume = 100, balance = 64, chorus = 0, reverb = 0, phaser = 0, tremolo = 0),
            ),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Lead Guitar",
                    isPercussion = false,
                    strings = listOf(64, 59, 55, 50, 45, 40),
                    channel = 1,
                    bars = listOf(
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        Beat(
                                            duration = Duration.HALF,
                                            notes = listOf(
                                                Note(
                                                    string = 1,
                                                    fret = 7,
                                                    effects = NoteEffects(
                                                        bendPoints = listOf(
                                                            BendPoint(position = 0, value = 0),
                                                            BendPoint(position = 60, value = 100),
                                                        ),
                                                    ),
                                                ),
                                            ),
                                        ),
                                        Beat(duration = Duration.HALF, isRest = true),
                                    ),
                                ),
                            ),
                        ),
                        Bar(
                            masterBarIndex = 1,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        Beat(duration = Duration.WHOLE, notes = listOf(Note(string = 2, fret = 5))),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
                Track(
                    index = 1,
                    name = "Bass",
                    isPercussion = false,
                    strings = listOf(43, 38, 33, 28),
                    channel = 2,
                    bars = listOf(
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        Beat(duration = Duration.WHOLE, notes = listOf(Note(string = 4, fret = 3))),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val bytes = writer.write(score)
        assertTrue(bytes.size > 14)
        assertEquals('M'.code.toByte(), bytes[0])
        assertEquals('T'.code.toByte(), bytes[1])
        assertEquals('h'.code.toByte(), bytes[2])
        assertEquals('d'.code.toByte(), bytes[3])

        val midiSeq = MidiSystem.getSequence(ByteArrayInputStream(bytes))
        assertEquals(Sequence.PPQ, midiSeq.divisionType)
        assertEquals(PPQ, midiSeq.resolution)
        assertEquals(3, midiSeq.tracks.size)
        assertTrue(midiSeq.tickLength > 0L)
    }

    @Test
    fun writesValidSmfFormat1ForRealFixtures() {
        val loader = ScoreLoader()
        val fixtures = listOf(
            "In_My_Life_Harpsichord_Solo.gp5",
            "californication.gpx",
            "abba_gimme.gp4",
        )

        for (name in fixtures) {
            val score = loader.read(resolveFixture(name).readBytes())
            val bytes = writer.write(score)
            assertEquals("MThd", String(bytes, 0, 4, Charsets.US_ASCII), "$name: missing MThd magic")

            val midiSeq = MidiSystem.getSequence(ByteArrayInputStream(bytes))
            assertEquals(Sequence.PPQ, midiSeq.divisionType, "$name: expected PPQ division")
            assertEquals(960, midiSeq.resolution, "$name: expected 960 PPQ")
            assertTrue(midiSeq.tracks.size >= 2, "$name: expected >= 2 MIDI tracks")
            assertTrue(midiSeq.tickLength > 0L, "$name: expected positive tickLength")
        }
    }

    @Test
    fun trackMixStateComputesEffectiveGainAndAudibility() {
        val defaultMix = TrackMixState()
        assertEquals(1.0f, defaultMix.effectiveGain(0))
        assertTrue(defaultMix.isAudible(0))

        val mutedMix = TrackMixState(
            mutedTracks = setOf(1),
            trackVolumes = mapOf(0 to 1.25f, 1 to 1.0f, 2 to 2.5f, 3 to -0.5f),
        )
        assertEquals(1.25f, mutedMix.effectiveGain(0))
        assertEquals(0f, mutedMix.effectiveGain(1))
        assertFalse(mutedMix.isAudible(1))
        assertEquals(1.5f, mutedMix.effectiveGain(2))
        assertEquals(0f, mutedMix.effectiveGain(3))
        assertFalse(mutedMix.isAudible(3))

        val soloMix = TrackMixState(
            mutedTracks = setOf(2),
            soloTracks = setOf(1, 2),
            trackVolumes = mapOf(1 to 0.8f, 2 to 1.0f),
        )
        assertEquals(0f, soloMix.effectiveGain(0))
        assertEquals(0.8f, soloMix.effectiveGain(1))
        assertEquals(0f, soloMix.effectiveGain(2))
    }

    @Test
    fun sequencedScoreResolvesTickForPositionAndBarRanges() {
        val masterBars = listOf(
            MasterBar(index = 0, timeSignature = TimeSignature(4, 4), isRepeatStart = true),
            MasterBar(index = 1, timeSignature = TimeSignature(4, 4), repeatCount = 2),
            MasterBar(index = 2, timeSignature = TimeSignature(3, 4)),
        )
        val track = Track(
            index = 0,
            name = "Guitar",
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            bars = listOf(
                Bar(
                    masterBarIndex = 0,
                    voices = listOf(
                        Voice(
                            beats = listOf(
                                Beat(duration = Duration.QUARTER, notes = listOf(Note(string = 1, fret = 0))),
                                Beat(duration = Duration.QUARTER, notes = listOf(Note(string = 1, fret = 2))),
                                Beat(duration = Duration.HALF, isRest = true),
                            ),
                        ),
                    ),
                ),
                Bar(
                    masterBarIndex = 1,
                    voices = listOf(
                        Voice(
                            beats = listOf(
                                Beat(duration = Duration.WHOLE, notes = listOf(Note(string = 1, fret = 3))),
                            ),
                        ),
                    ),
                ),
                Bar(
                    masterBarIndex = 2,
                    voices = listOf(
                        Voice(
                            beats = listOf(
                                Beat(duration = Duration.HALF, isDotted = true, notes = listOf(Note(string = 1, fret = 5))),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val seq = sequencer.sequence(
            Score(tempo = 120, masterBars = masterBars, tracks = listOf(track)),
        )

        assertEquals(0L, seq.tickForPosition(0, 0))
        assertEquals(960L, seq.tickForPosition(0, 1))
        assertEquals(1920L, seq.tickForPosition(0, 2))
        assertEquals(3840L, seq.tickForPosition(1, 0))
        // Repeated bars 0, 1, 0, 1, then bar 2 (4*3840 = 15360)
        assertEquals(15360L, seq.tickForPosition(2, 0))

        assertEquals(0L to 7680L, seq.tickRangeForBars(0, 1))
        assertEquals(3840L to 7680L, seq.tickRangeForBars(1, 1))
        assertEquals(0L to 18240L, seq.tickRangeForBars(0, 2))
        assertNull(seq.tickRangeForBars(5, 6))
    }
}
