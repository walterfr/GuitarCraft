package com.guitarcraft.layout

import com.guitarcraft.model.Bar
import com.guitarcraft.model.BarDirection
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BeatAutomation
import com.guitarcraft.model.Duration
import com.guitarcraft.model.Marker
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MultirestGrouperTest {
    private fun emptyBar(index: Int, isRest: Boolean = true): Bar = Bar(
        masterBarIndex = index,
        voices = listOf(
            Voice(
                beats = listOf(
                    Beat(duration = Duration.WHOLE, isRest = isRest, isEmpty = !isRest),
                ),
            ),
        ),
    )

    private fun noteBar(index: Int): Bar = Bar(
        masterBarIndex = index,
        voices = listOf(
            Voice(
                beats = listOf(
                    Beat(duration = Duration.WHOLE, notes = listOf(Note(string = 1, fret = 0))),
                ),
            ),
        ),
    )

    private fun buildTrack(bars: List<Bar>): Track = Track(
        index = 0,
        name = "Guitar",
        isPercussion = false,
        strings = listOf(64, 59, 55, 50, 45, 40),
        bars = bars,
    )

    @Test
    fun collapsesConsecutiveEmptyRunsAndSkipsSingleIsolatedRestBars() {
        val masterBars = (0 until 7).map { MasterBar(index = it) }
        val bars = listOf(
            emptyBar(0),
            emptyBar(1),
            emptyBar(2),
            noteBar(3),
            emptyBar(4),
            noteBar(5),
            emptyBar(6),
        )
        val track = buildTrack(bars)
        val score = Score(masterBars = masterBars, tracks = listOf(track))

        val groups = MultirestGrouper.groupEmptyBars(score, track)
        assertEquals(
            mapOf(0 to MultirestGroup(startBarIndex = 0, count = 3)),
            groups,
        )
    }

    @Test
    fun breaksRunsOnMarkersRepeatsDirectionsDoubleBarsAndSignatureChanges() {
        val masterBars = listOf(
            MasterBar(index = 0),
            MasterBar(index = 1),
            MasterBar(index = 2, marker = Marker("Verse", 0xFF0000)),
            MasterBar(index = 3),
            MasterBar(index = 4),
            MasterBar(index = 5, timeSignature = TimeSignature(3, 4)),
            MasterBar(index = 6, timeSignature = TimeSignature(3, 4)),
            MasterBar(index = 7, keySignature = 2),
            MasterBar(index = 8, keySignature = 2),
            MasterBar(index = 9, isRepeatStart = true),
            MasterBar(index = 10),
            MasterBar(index = 11, directions = setOf(BarDirection.SEGNO)),
            MasterBar(index = 12),
            MasterBar(index = 13, isDoubleBar = true),
        )
        val track = buildTrack(masterBars.indices.map { emptyBar(it) })
        val score = Score(masterBars = masterBars, tracks = listOf(track))

        val groups = MultirestGrouper.groupEmptyBars(score, track)
        assertEquals(
            mapOf(
                0 to MultirestGroup(startBarIndex = 0, count = 2),
                3 to MultirestGroup(startBarIndex = 3, count = 2),
                5 to MultirestGroup(startBarIndex = 5, count = 2),
                7 to MultirestGroup(startBarIndex = 7, count = 2),
            ),
            groups,
        )
    }

    @Test
    fun breaksRunsOnBeatTextChordOrAutomation() {
        val masterBars = (0 until 7).map { MasterBar(index = it) }
        val bars = listOf(
            emptyBar(0),
            emptyBar(1),
            Bar(
                masterBarIndex = 2,
                voices = listOf(Voice(listOf(Beat(duration = Duration.WHOLE, isRest = true, text = "Break")))),
            ),
            Bar(
                masterBarIndex = 3,
                voices = listOf(Voice(listOf(Beat(duration = Duration.WHOLE, isRest = true, chordName = "Am")))),
            ),
            Bar(
                masterBarIndex = 4,
                voices = listOf(
                    Voice(
                        listOf(
                            Beat(
                                duration = Duration.WHOLE,
                                isRest = true,
                                automation = BeatAutomation(tempoBpm = 140),
                            ),
                        ),
                    ),
                ),
            ),
            emptyBar(5),
            emptyBar(6),
        )
        val track = buildTrack(bars)
        val score = Score(masterBars = masterBars, tracks = listOf(track))

        val groups = MultirestGrouper.groupEmptyBars(score, track)
        assertEquals(
            mapOf(
                0 to MultirestGroup(startBarIndex = 0, count = 2),
                5 to MultirestGroup(startBarIndex = 5, count = 2),
            ),
            groups,
        )
    }

    @Test
    fun singleBarScoreProducesEmptyMap() {
        val track = buildTrack(listOf(emptyBar(0)))
        val score = Score(masterBars = listOf(MasterBar(index = 0)), tracks = listOf(track))
        assertTrue(MultirestGrouper.groupEmptyBars(score, track).isEmpty())
    }
}
