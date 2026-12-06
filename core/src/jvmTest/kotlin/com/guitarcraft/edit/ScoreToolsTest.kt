package com.guitarcraft.edit

import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.Tuplet
import com.guitarcraft.model.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScoreToolsTest {
    private val standardTuning = listOf(64, 59, 55, 50, 45, 40)

    private fun quarterNote(string: Int = 1, fret: Int = 0): Beat =
        Beat(duration = Duration.QUARTER, notes = listOf(Note(string = string, fret = fret)))

    private fun quarterRest(): Beat =
        Beat(duration = Duration.QUARTER, isRest = true)

    @Test
    fun checkBarDurationsDetectsShortLongAndValidBars() {
        val score = Score(
            masterBars = listOf(
                MasterBar(index = 0, timeSignature = TimeSignature(4, 4)),
                MasterBar(index = 1, timeSignature = TimeSignature(4, 4)),
                MasterBar(index = 2, timeSignature = TimeSignature(3, 4)),
            ),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Guitar",
                    isPercussion = false,
                    strings = standardTuning,
                    bars = listOf(
                        // Bar 0: valid 4/4 (dotted quarter 1440 + eighth 480 + half 1920 = 3840)
                        // plus empty voice 1 that must be ignored
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        Beat(duration = Duration.QUARTER, isDotted = true),
                                        Beat(duration = Duration.EIGHTH),
                                        Beat(duration = Duration.HALF),
                                    ),
                                ),
                                Voice(beats = listOf(Beat(duration = Duration.QUARTER, isEmpty = true))),
                            ),
                        ),
                        // Bar 1: too short in voice 0 (1920 < 3840), too long in active voice 1 (4800 > 3840)
                        Bar(
                            masterBarIndex = 1,
                            voices = listOf(
                                Voice(beats = listOf(quarterNote(), quarterRest())),
                                Voice(beats = List(5) { quarterNote(string = 6, fret = 0) }),
                            ),
                        ),
                        // Bar 2: valid 3/4 using triplet (3 * 320 = 960) + half (1920) = 2880
                        Bar(
                            masterBarIndex = 2,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        Beat(duration = Duration.EIGHTH, tuplet = Tuplet(3, 2)),
                                        Beat(duration = Duration.EIGHTH, tuplet = Tuplet(3, 2)),
                                        Beat(duration = Duration.EIGHTH, tuplet = Tuplet(3, 2)),
                                        Beat(duration = Duration.HALF),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val issues = ScoreTools.checkBarDurations(score)
        assertEquals(2, issues.size)
        assertEquals(
            BarDurationIssue(trackIndex = 0, barIndex = 1, voiceIndex = 0, expectedTicks = 3840L, actualTicks = 1920L),
            issues[0],
        )
        assertEquals(
            BarDurationIssue(trackIndex = 0, barIndex = 1, voiceIndex = 1, expectedTicks = 3840L, actualTicks = 4800L),
            issues[1],
        )
    }

    @Test
    fun completeOrReduceBarsWithRestsFixesShortAndOverflowingBars() {
        val score = Score(
            masterBars = listOf(
                MasterBar(index = 0, timeSignature = TimeSignature(4, 4)),
                MasterBar(index = 1, timeSignature = TimeSignature(4, 4)),
                MasterBar(index = 2, timeSignature = TimeSignature(4, 4)),
            ),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Guitar",
                    isPercussion = false,
                    strings = standardTuning,
                    bars = listOf(
                        // Short: 2/4 (1920 ticks) in 4/4 -> completes to 3840 with Half rest
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(Voice(beats = listOf(quarterNote(1, 5), quarterNote(1, 7)))),
                        ),
                        // Excess: 5 quarters (4800 ticks) in 4/4 -> trims trailing beat to 3840
                        Bar(
                            masterBarIndex = 1,
                            voices = listOf(Voice(beats = List(5) { idx -> quarterNote(1, idx) })),
                        ),
                        // Overflowing beat boundary: 3 quarters + half (4800 ticks) -> trims half, adds quarter rest -> 3840
                        Bar(
                            masterBarIndex = 2,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        quarterNote(1, 0),
                                        quarterNote(1, 2),
                                        quarterNote(1, 3),
                                        Beat(duration = Duration.HALF, notes = listOf(Note(string = 1, fret = 5))),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val fixed = ScoreTools.completeOrReduceBarsWithRests(score)
        assertTrue(ScoreTools.checkBarDurations(fixed).isEmpty())

        val bar0Beats = fixed.tracks[0].bars[0].voices[0].beats
        assertEquals(3, bar0Beats.size)
        assertEquals(Duration.HALF, bar0Beats[2].duration)
        assertTrue(bar0Beats[2].isRest)
        assertEquals(3840L, bar0Beats.sumOf { ScoreTools.beatTicks(it) })

        val bar1Beats = fixed.tracks[0].bars[1].voices[0].beats
        assertEquals(4, bar1Beats.size)
        assertEquals(listOf(0, 1, 2, 3), bar1Beats.map { it.notes.single().fret })

        val bar2Beats = fixed.tracks[0].bars[2].voices[0].beats
        assertEquals(4, bar2Beats.size)
        assertTrue(bar2Beats[3].isRest)
        assertEquals(Duration.QUARTER, bar2Beats[3].duration)
    }

    @Test
    fun arrangeBarsPacksSequentialBeatsAndAddsMasterBarsWhenNeeded() {
        val score = Score(
            masterBars = listOf(
                MasterBar(index = 0, timeSignature = TimeSignature(4, 4)),
            ),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Lead",
                    isPercussion = false,
                    strings = standardTuning,
                    bars = listOf(
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(beats = List(6) { idx -> quarterNote(1, idx) }),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val arranged = ScoreTools.arrangeBars(score, trackIndex = 0)
        assertEquals(2, arranged.masterBars.size)
        assertEquals(2, arranged.tracks[0].bars.size)
        assertTrue(ScoreTools.checkBarDurations(arranged).isEmpty())

        val bar0Beats = arranged.tracks[0].bars[0].voices[0].beats
        assertEquals(listOf(0, 1, 2, 3), bar0Beats.map { it.notes.single().fret })

        val bar1Beats = arranged.tracks[0].bars[1].voices[0].beats
        assertEquals(3, bar1Beats.size)
        assertEquals(4, bar1Beats[0].notes.single().fret)
        assertEquals(5, bar1Beats[1].notes.single().fret)
        assertTrue(bar1Beats[2].isRest)
        assertEquals(Duration.HALF, bar1Beats[2].duration)
    }

    @Test
    fun findMatchingScalesIdentifiesEMinorPentatonicAndCMajor() {
        // E minor pentatonic: E (4), G (7), A (9), B (11), D (2)
        // On high E string (64 = E4): frets 0 (E), 3 (G), 5 (A), 7 (B), 10 (D)
        val eMinorPentatonicScore = Score(
            masterBars = listOf(MasterBar(index = 0)),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Guitar",
                    isPercussion = false,
                    strings = standardTuning,
                    bars = listOf(
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(
                                    beats = listOf(0, 3, 5, 7, 10).map { fret ->
                                        Beat(duration = Duration.EIGHTH, notes = listOf(Note(string = 1, fret = fret)))
                                    },
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val ePentMatches = ScoreTools.findMatchingScales(eMinorPentatonicScore, trackIndex = 0)
        assertTrue(ePentMatches.isNotEmpty())
        val topPent = ePentMatches.first()
        assertEquals("E", topPent.rootName)
        assertEquals("Minor Pentatonic", topPent.scaleName)
        assertEquals(5, topPent.matchedNotes)
        assertEquals(5, topPent.totalNotes)
        assertEquals(1.0f, topPent.coverage)

        // C major: C, D, E, F, G, A, B
        // On B string (59 = B3): 0(B), 1(C), 3(D), 5(E), 6(F), 8(G), 10(A)
        val cMajorScore = Score(
            masterBars = listOf(MasterBar(index = 0)),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Guitar",
                    isPercussion = false,
                    strings = standardTuning,
                    bars = listOf(
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(
                                    beats = listOf(0, 1, 3, 5, 6, 8, 10).map { fret ->
                                        Beat(duration = Duration.EIGHTH, notes = listOf(Note(string = 2, fret = fret)))
                                    },
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val cMajMatches = ScoreTools.findMatchingScales(cMajorScore, trackIndex = 0)
        assertTrue(cMajMatches.isNotEmpty())
        val topCMaj = cMajMatches.first()
        assertEquals("C", topCMaj.rootName)
        assertEquals("Major", topCMaj.scaleName)
        assertEquals(7, topCMaj.matchedNotes)
        assertEquals(7, topCMaj.totalNotes)
        assertEquals(1.0f, topCMaj.coverage)
    }
}
