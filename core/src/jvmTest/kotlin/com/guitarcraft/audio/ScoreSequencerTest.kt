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
import com.guitarcraft.model.Tuplet
import com.guitarcraft.model.Voice
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScoreSequencerTest {
    private val sequencer = ScoreSequencer()

    private fun resolveFixture(name: String): File {
        val candidates = listOf(File("../fixtures/$name"), File("fixtures/$name"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Fixture not found: $name (cwd=${File(".").absolutePath})")
    }

    @Test
    fun tickMathHandlesStandardDottedAndTripletDurations() {
        assertEquals(960L, sequencer.computeBeatTicks(Beat(duration = Duration.QUARTER)))
        assertEquals(1440L, sequencer.computeBeatTicks(Beat(duration = Duration.QUARTER, isDotted = true)))
        assertEquals(
            320L,
            sequencer.computeBeatTicks(Beat(duration = Duration.EIGHTH, tuplet = Tuplet(enters = 3, times = 2))),
        )
        assertEquals(1920L, sequencer.computeBeatTicks(Beat(duration = Duration.HALF)))
        assertEquals(480L, sequencer.computeBeatTicks(Beat(duration = Duration.EIGHTH)))
        assertEquals(240L, sequencer.computeBeatTicks(Beat(duration = Duration.SIXTEENTH)))
    }

    @Test
    fun repeatAndAlternateEndingsUnrollCorrectly() {
        val masterBars = listOf(
            MasterBar(index = 0, timeSignature = TimeSignature(4, 4), isRepeatStart = true),
            MasterBar(index = 1, timeSignature = TimeSignature(4, 4), repeatCount = 2, alternateEndingMask = 0b01),
            MasterBar(index = 2, timeSignature = TimeSignature(4, 4), alternateEndingMask = 0b10),
            MasterBar(index = 3, timeSignature = TimeSignature(4, 4)),
        )
        val order = sequencer.unrollMasterBars(masterBars)
        assertEquals(listOf(0, 1, 0, 2, 3), order)

        val score = Score(
            tempo = 120,
            masterBars = masterBars,
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Guitar",
                    isPercussion = false,
                    strings = listOf(64, 59, 55, 50, 45, 40),
                    bars = masterBars.map { mb ->
                        Bar(
                            masterBarIndex = mb.index,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        Beat(
                                            duration = Duration.WHOLE,
                                            notes = listOf(Note(string = 1, fret = mb.index)),
                                        ),
                                    ),
                                ),
                            ),
                        )
                    },
                ),
            ),
        )

        val seq = sequencer.sequence(score)
        val markerBars = seq.events.filterIsInstance<MidiEvent.BeatMarker>().map { it.barIndex }
        assertEquals(listOf(0, 1, 0, 2, 3), markerBars)
        assertEquals(5 * 3840L, seq.totalTicks)
    }

    @Test
    fun tiesMergeIntoSingleNoteOnWithCombinedDuration() {
        val score = Score(
            tempo = 120,
            masterBars = listOf(
                MasterBar(index = 0, timeSignature = TimeSignature(4, 4)),
            ),
            tracks = listOf(
                Track(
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
                                        Beat(
                                            duration = Duration.QUARTER,
                                            notes = listOf(Note(string = 1, fret = 5)),
                                        ),
                                        Beat(
                                            duration = Duration.QUARTER,
                                            notes = listOf(Note(string = 1, fret = 5, isTied = true)),
                                        ),
                                        Beat(
                                            duration = Duration.HALF,
                                            isRest = true,
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val seq = sequencer.sequence(score)
        val noteOns = seq.events.filterIsInstance<MidiEvent.NoteOn>()
        val noteOffs = seq.events.filterIsInstance<MidiEvent.NoteOff>()
        assertEquals(1, noteOns.size)
        assertEquals(1, noteOffs.size)
        assertEquals(0L, noteOns[0].tick)
        assertEquals(1920L, noteOffs[0].tick)
        assertEquals(69, noteOns[0].pitch)
    }

    @Test
    fun tuningCapoPercussionAndArticulationEffectsCalculateCorrectly() {
        val score = Score(
            tempo = 100,
            masterBars = listOf(MasterBar(index = 0, timeSignature = TimeSignature(4, 4))),
            midiChannels = listOf(
                MidiChannel(instrument = 27, volume = 100, balance = 64, chorus = 0, reverb = 0, phaser = 0, tremolo = 0),
                MidiChannel(instrument = 0, volume = 100, balance = 64, chorus = 0, reverb = 0, phaser = 0, tremolo = 0),
            ),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Capo Guitar",
                    isPercussion = false,
                    strings = listOf(64, 59, 55, 50, 45, 40),
                    capo = 2,
                    channel = 1,
                    bars = listOf(
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        // Normal note with bend
                                        Beat(
                                            duration = Duration.QUARTER,
                                            notes = listOf(
                                                Note(
                                                    string = 1,
                                                    fret = 3,
                                                    dynamic = 100,
                                                    effects = NoteEffects(
                                                        bendPoints = listOf(
                                                            BendPoint(position = 0, value = 0),
                                                            BendPoint(position = 60, value = 100),
                                                        ),
                                                    ),
                                                ),
                                            ),
                                        ),
                                        // Dead + ghost note
                                        Beat(
                                            duration = Duration.QUARTER,
                                            notes = listOf(
                                                Note(string = 6, fret = 0, isDead = true, isGhost = true, dynamic = 100),
                                            ),
                                        ),
                                        // Palm muted note
                                        Beat(
                                            duration = Duration.QUARTER,
                                            notes = listOf(
                                                Note(
                                                    string = 5,
                                                    fret = 2,
                                                    dynamic = 100,
                                                    effects = NoteEffects(palmMute = true),
                                                ),
                                            ),
                                        ),
                                        // Staccato note
                                        Beat(
                                            duration = Duration.QUARTER,
                                            notes = listOf(
                                                Note(
                                                    string = 4,
                                                    fret = 2,
                                                    dynamic = 100,
                                                    effects = NoteEffects(staccato = true),
                                                ),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
                Track(
                    index = 1,
                    name = "Drums",
                    isPercussion = true,
                    strings = emptyList(),
                    channel = 10,
                    bars = listOf(
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        Beat(duration = Duration.QUARTER, notes = listOf(Note(string = 1, fret = 36))),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val seq = sequencer.sequence(score)
        val gtrNoteOns = seq.events.filterIsInstance<MidiEvent.NoteOn>().filter { it.trackIndex == 0 }
        val gtrNoteOffs = seq.events.filterIsInstance<MidiEvent.NoteOff>().filter { it.trackIndex == 0 }

        assertEquals(listOf(69, 42, 49, 54), gtrNoteOns.map { it.pitch })
        // Dead + ghost velocity: 100 * 0.7 * 0.6 = 42
        assertEquals(42, gtrNoteOns[1].velocity)
        // Gates: 960, 60, 528 (55%), 432 (45%)
        assertEquals(listOf(960L, 60L, 528L, 432L), gtrNoteOffs.zip(gtrNoteOns) { off, on -> off.tick - on.tick })

        val bends = seq.events.filterIsInstance<MidiEvent.PitchBend>().filter { it.trackIndex == 0 }
        assertTrue(bends.size >= 3, "Expected bend ramp plus reset")
        assertTrue(bends.any { it.value > 8192 }, "Expected upward pitch bend")
        assertEquals(8192, bends.last().value)
        assertEquals(960L, bends.last().tick)

        val drumNoteOn = seq.events.filterIsInstance<MidiEvent.NoteOn>().first { it.trackIndex == 1 }
        assertEquals(9, drumNoteOn.channel)
        assertEquals(36, drumNoteOn.pitch)
    }

    @Test
    fun sequencesRealFixturesWithMonotonicTicksAndBalancedNoteEvents() {
        val loader = ScoreLoader()
        val fixtures = listOf(
            "In_My_Life_Harpsichord_Solo.gp5",
            "zero_agora_eu_sei.gp5",
            "californication.gpx",
        )

        for (name in fixtures) {
            val score = loader.read(resolveFixture(name).readBytes())
            val seq = sequencer.sequence(score)

            assertTrue(seq.totalTicks > 0L, "$name: expected totalTicks > 0")
            assertTrue(seq.events.isNotEmpty(), "$name: expected non-empty events")

            val noteOns = seq.events.filterIsInstance<MidiEvent.NoteOn>()
            val noteOffs = seq.events.filterIsInstance<MidiEvent.NoteOff>()
            assertTrue(noteOns.isNotEmpty(), "$name: expected NoteOn events")

            // Monotonic ticks
            for (i in 1 until seq.events.size) {
                assertTrue(
                    seq.events[i].tick >= seq.events[i - 1].tick,
                    "$name: non-monotonic tick at index $i",
                )
            }

            // Balanced NoteOn / NoteOff counts per (channel, pitch)
            val onCounts = noteOns.groupingBy { it.channel to it.pitch }.eachCount()
            val offCounts = noteOffs.groupingBy { it.channel to it.pitch }.eachCount()
            assertEquals(onCounts, offCounts, "$name: unbalanced NoteOn/NoteOff counts")
        }
    }
}
