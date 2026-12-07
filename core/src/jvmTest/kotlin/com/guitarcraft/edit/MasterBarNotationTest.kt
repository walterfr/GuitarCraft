package com.guitarcraft.edit

import com.guitarcraft.audio.ScoreSequencer
import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.gp7.Gp7Writer
import com.guitarcraft.io.musicxml.MusicXmlWriter
import com.guitarcraft.model.Bar
import com.guitarcraft.model.BarlineStyle
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import com.guitarcraft.model.showsTimeSignatureAfter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MasterBarNotationTest {
    private fun q() = Beat(duration = Duration.QUARTER, notes = listOf(Note(string = 1, fret = 3)))

    private fun scoreOf(masterBars: List<MasterBar>, beatsPerBar: List<Int>) = Score(
        masterBars = masterBars,
        tracks = listOf(
            Track(
                index = 0,
                name = "Guitar",
                isPercussion = false,
                strings = listOf(64, 59, 55, 50, 45, 40),
                bars = beatsPerBar.mapIndexed { i, n ->
                    Bar(masterBarIndex = i, voices = listOf(Voice(beats = List(n) { q() })))
                },
            ),
        ),
    )

    private val sample = scoreOf(
        listOf(
            MasterBar(index = 0, isAnacrusis = true),
            MasterBar(index = 1, isFreeTime = true, barline = BarlineStyle.FINAL),
            MasterBar(index = 2, barline = BarlineStyle.DASHED),
            MasterBar(index = 3, barline = BarlineStyle.INVISIBLE),
            MasterBar(index = 4, isDoubleBar = true, barline = BarlineStyle.DOUBLE),
        ),
        listOf(1, 7, 4, 4, 4),
    )

    @Test
    fun barCheckSkipsFreeTimeAndPickupBars() {
        val issues = ScoreTools.checkBarDurations(sample)
        assertTrue(issues.isEmpty(), "$issues")
        val strict = sample.copy(masterBars = sample.masterBars.map { it.copy(isFreeTime = false, isAnacrusis = false) })
        assertEquals(listOf(0, 1), ScoreTools.checkBarDurations(strict).map { it.barIndex })
        // fixing rests must not pad a flexible bar
        val fixed = ScoreTools.completeOrReduceBarsWithRests(sample)
        assertEquals(1, fixed.tracks[0].bars[0].voices[0].beats.size)
        assertEquals(7, fixed.tracks[0].bars[1].voices[0].beats.size)
    }

    @Test
    fun sequencerUsesRealLengthForPickupAndFreeTime() {
        val ranges = ScoreSequencer().sequence(sample).barTickRanges
        assertEquals(0L, ranges[0].startTick)
        assertEquals(960L, ranges[1].startTick)
        assertEquals(960L + 7 * 960L, ranges[2].startTick)
        assertEquals(960L + 7 * 960L + 4 * 960L, ranges[3].startTick)
    }

    @Test
    fun freeTimeBarsHideTimeSignature() {
        val m = sample.masterBars
        assertFalse(m[1].showsTimeSignatureAfter(m[0]))
        assertTrue(m[2].showsTimeSignatureAfter(m[1]))
        assertFalse(m[3].showsTimeSignatureAfter(m[2]))
        assertTrue(m[0].showsTimeSignatureAfter(null))
        assertEquals(BarlineStyle.DOUBLE, MasterBar(index = 0, isDoubleBar = true).endBarline)
    }

    @Test
    fun editorTogglesAreUndoable() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 2))
        editor.toggleFreeTime()
        assertTrue(editor.score.masterBars[0].isFreeTime)
        editor.toggleAnacrusis()
        assertTrue(editor.score.masterBars[0].isAnacrusis)
        editor.setBarline(BarlineStyle.FINAL)
        assertEquals(BarlineStyle.FINAL, editor.score.masterBars[0].endBarline)
        editor.setBarline(BarlineStyle.DOUBLE)
        assertTrue(editor.score.masterBars[0].isDoubleBar)
        editor.setBarline(BarlineStyle.NORMAL)
        assertFalse(editor.score.masterBars[0].isDoubleBar)
        repeat(5) { assertTrue(editor.undo()) }
        val mb = editor.score.masterBars[0]
        assertFalse(mb.isFreeTime)
        assertFalse(mb.isAnacrusis)
        assertEquals(BarlineStyle.NORMAL, mb.endBarline)
    }

    @Test
    fun barWidthScaleIsOneUndoableCommandOverSelectionAndClamped() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 3))
        editor.setBarWidthScale(1.5f)
        assertEquals(listOf(1.5f, 1f, 1f), editor.score.masterBars.map { it.widthScale })
        editor.setBarWidthScale(99f, 1..2)
        assertEquals(listOf(1.5f, MasterBar.MAX_WIDTH_SCALE, MasterBar.MAX_WIDTH_SCALE), editor.score.masterBars.map { it.widthScale })
        editor.undo()
        assertEquals(listOf(1.5f, 1f, 1f), editor.score.masterBars.map { it.widthScale })
        editor.resetBarWidthScale()
        assertEquals(1f, editor.score.masterBars[0].widthScale)
        editor.undo()
        editor.undo()
        assertEquals(listOf(1f, 1f, 1f), editor.score.masterBars.map { it.widthScale })
    }

    private fun assertRoundTrip(reloaded: Score) {
        val m = reloaded.masterBars
        assertTrue(m[0].isAnacrusis)
        assertFalse(m[1].isAnacrusis)
        assertTrue(m[1].isFreeTime)
        assertFalse(m[2].isFreeTime)
        assertEquals(
            listOf(BarlineStyle.NORMAL, BarlineStyle.FINAL, BarlineStyle.DASHED, BarlineStyle.INVISIBLE, BarlineStyle.DOUBLE),
            m.map { it.endBarline },
        )
    }

    @Test
    fun gpRoundTripKeepsAllThree() {
        assertRoundTrip(ScoreLoader().read(Gp7Writer().write(sample)))
    }

    @Test
    fun musicXmlRoundTripKeepsAllThree() {
        assertRoundTrip(ScoreLoader().read(MusicXmlWriter().write(sample)))
    }
}
