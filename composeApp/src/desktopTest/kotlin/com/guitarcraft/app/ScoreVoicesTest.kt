package com.guitarcraft.app

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.guitarcraft.edit.ScoreCursor
import com.guitarcraft.export.ScorePngExporter
import com.guitarcraft.export.staffLines
import com.guitarcraft.layout.BarLayout
import com.guitarcraft.layout.ScoreLayoutEngine
import com.guitarcraft.layout.onStaff
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ScoreVoicesTest {
    private val melody = Voice(listOf(Beat(Duration.WHOLE, notes = listOf(Note(string = 1, fret = 3)))))
    private val bass = Voice(List(4) { Beat(Duration.QUARTER, notes = listOf(Note(string = 5, fret = it))) })

    private fun score(vararg voices: Voice) = Score(
        masterBars = listOf(MasterBar(0)),
        tracks = listOf(Track(0, "Guitar", false, listOf(64, 59, 55, 50, 45, 40), bars = listOf(Bar(0, voices.toList())))),
    )

    private fun png(score: Score): BufferedImage = ImageIO.read(ByteArrayInputStream(ScorePngExporter.exportPng(score)))

    private fun ink(img: BufferedImage): Int =
        (0 until img.height).sumOf { y -> (0 until img.width).count { x -> (img.getRGB(x, y) and 0xFF) < 160 } }

    /** The fret number of each of the last six lines: the middle of the longest gap in its string line. */
    private fun fretNumbers(img: BufferedImage): List<Offset> {
        fun row(y: Int) = (0 until img.width).map { img.getRGB(it, y) }
        val paper = img.getRGB(2, 2)
        fun lineColor(y: Int) = row(y).filter { it != paper }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.value > 100 }?.key
        val lines = (1 until img.height).filter { lineColor(it) != null && lineColor(it - 1) == null }
        return lines.takeLast(6).map { y ->
            val xs = row(y).withIndex().filter { it.value == lineColor(y) }.map { it.index }
            val (left, right) = xs.zipWithNext().maxBy { (a, b) -> b - a }
            Offset((left + right) / 2f, y.toFloat())
        }
    }

    @Test
    fun tapPointsAtTheBeatsOfTheEditorVoiceAndAtVoiceOneWithoutACursor() = runComposeUiTest {
        val score = score(melody, bass)
        val bar = ScoreLayoutEngine(maxSystemWidth = 920f).layout(score, score.tracks[0]).systems.first().bars.first()
        val third = bar.extraVoices.single().beats[2]
        val cursor = mutableStateOf<ScoreCursor?>(ScoreCursor(voiceIndex = 1))
        val tapped = ArrayList<Triple<Int, Int, Int>>()
        setContent {
            TabView(
                score = score,
                track = score.tracks[0],
                modifier = Modifier.size(1200.dp, 900.dp),
                editorCursor = cursor.value,
                onCellTap = { b, i, s -> tapped.add(Triple(b, i, s)) },
            )
        }
        fun tap() {
            onRoot().performTouchInput {
                // 12dp box padding + 16dp left margin + 5dp to the number; y lands inside the first system.
                down(Offset((12f + 16f + bar.x + third.xInBar + 5f).dp.toPx(), 90.dp.toPx()))
                up()
            }
            waitForIdle()
        }
        tap()
        cursor.value = null
        waitForIdle()
        tap()
        assertEquals(listOf(0 to 2, 0 to 0), tapped.map { it.first to it.second })
    }

    @Test
    fun tapOnAFretNumberHitsItsString() = runComposeUiTest {
        // Two bars of one note on each string in turn, so every string has a number.
        val bars = listOf(1..3, 4..6).mapIndexed { i, strings ->
            Bar(i, listOf(Voice(strings.map { Beat(Duration.QUARTER, notes = listOf(Note(string = it, fret = it + 3))) })))
        }
        val score = Score(
            masterBars = List(2) { MasterBar(it) },
            tracks = listOf(Track(0, "Guitar", false, listOf(64, 59, 55, 50, 45, 40), bars = bars)),
        )
        val notation = mutableStateOf(true)
        val tapped = ArrayList<Int>()
        setContent {
            TabView(
                score = score,
                track = score.tracks[0],
                modifier = Modifier.size(1200.dp, 900.dp),
                showStandardNotation = notation.value,
                onCellTap = { _, _, s -> tapped.add(s) },
            )
        }
        for (shown in listOf(true, false)) {
            notation.value = shown
            waitForIdle()
            val numbers = fretNumbers(onRoot().captureToImage().toAwtImage())
            assertEquals(6, numbers.size, "fret numbers found at $numbers")
            tapped.clear()
            for ((x, y) in numbers) {
                onRoot().performTouchInput { click(Offset(x, y)) }
                waitForIdle()
            }
            assertEquals((1..6).toList(), tapped)
        }
    }

    @Test
    fun tabRhythmIsDrawnOnlyWithoutStandardNotation() {
        fun belowTab(duration: Duration, notation: Boolean): Int {
            val beats = List(4) { Beat(duration, notes = listOf(Note(string = 1, fret = 0))) }
            val img = ImageIO.read(ByteArrayInputStream(ScorePngExporter.exportPng(score(Voice(beats)), includeStandardNotation = notation)))
            val lastString = staffLines(img).last()
            return (lastString + 6 until img.height).sumOf { y -> (0 until img.width).count { x -> (img.getRGB(x, y) and 0xFF) < 160 } }
        }
        assertEquals(0, belowTab(Duration.EIGHTH, notation = true))
        assertTrue(belowTab(Duration.EIGHTH, notation = false) > belowTab(Duration.QUARTER, notation = false))
        assertTrue(belowTab(Duration.QUARTER, notation = false) > 0)
    }

    @Test
    fun beamedStemsEndOnTheirBeamAndFarStemsReachTheMiddleLine() {
        fun stems(vararg notes: Note, duration: Duration): Stems {
            val s = score(Voice(notes.map { Beat(duration, notes = listOf(it)) }))
            val bar = ScoreLayoutEngine().layout(s, s.tracks[0]).systems.first().bars.first()
            return bar.staffVoices(grandStaff = false, headShift = 0f).single().stems(step = 1f, headRx = 0f) { it.xInBar }
        }
        // A wide leap: the beam leans less than the notes, and no stem is cut short.
        val drawn = stems(Note(1, 12), Note(3, 0), duration = Duration.EIGHTH)
        val beam = drawn.beams.single()
        assertEquals(listOf(beam.y0, beam.y1), drawn.stems.map { it.tipY })
        assertEquals(1, drawn.stems.map { it.isUp }.distinct().size)
        assertTrue(drawn.stems.all { abs(it.tipY - it.baseY) > 5f })
        // Three ledger lines below the staff and above it.
        val far = stems(Note(6, 0), Note(1, 20), duration = Duration.QUARTER).stems
        assertTrue(far[0].isUp && far[0].tipY <= 0f && !far[1].isUp && far[1].tipY >= 0f)
    }

    @Test
    fun pngDrawsTheSecondVoiceEvenWhenTheFirstIsEmpty() {
        val alone = ink(png(score(melody)))
        assertTrue(ink(png(score(melody, bass))) > alone)
        assertTrue(ink(png(score(Voice(emptyList()), bass))) > ink(png(score(Voice(emptyList())))))
    }

    @Test
    fun onlySystemsWithADynamicMarkGrow() {
        fun height(vararg levels: Int) =
            png(score(Voice(levels.map { Beat(Duration.HALF, dynamic = it, notes = listOf(Note(string = 1, fret = 0))) }))).height
        val plain = height(95, 95)
        assertTrue(height(95, 31) > plain)
    }

    @Test
    fun touchingHeadMovesAsideAndStemsPointApart() {
        // Fret 3 against fret 1 of the first string: one staff step apart.
        val upper = Voice(listOf(Beat(Duration.HALF, notes = listOf(Note(string = 1, fret = 3)))))
        val lower = Voice(listOf(Beat(Duration.HALF, notes = listOf(Note(string = 1, fret = 1)))))
        val score = score(upper, lower)
        val bar = ScoreLayoutEngine(maxSystemWidth = 920f).layout(score, score.tracks[0]).systems.first().bars.first()
        val (first, second) = bar.staffVoices(grandStaff = false, headShift = 5f)
        assertTrue(second.beats[0].xInBar > first.beats[0].xInBar)
        assertEquals(true to false, first.stemUp to second.stemUp)
        // On the bass staff of a grand staff nobody plays, so nothing is forced there.
        assertEquals(listOf(null), bar.onStaff(bass = true).staffVoices(grandStaff = true, headShift = 5f).map { it.stemUp })
    }

    @Test
    fun lowerVoiceRestFitsBetweenALowHeadOfTheUpperVoiceAndTheTablature() {
        fun bar(upperString: Int): BarLayout {
            val upper = Voice(listOf(Beat(Duration.WHOLE, notes = listOf(Note(string = upperString, fret = 0)))))
            val lower = Voice(listOf(Beat(Duration.QUARTER, isRest = true), Beat(Duration.HALF, notes = listOf(Note(string = 3, fret = 2)))))
            val s = score(upper, lower)
            return ScoreLayoutEngine().layout(s, s.tracks[0]).systems.first().bars.first()
        }
        val step = 3f
        val gap = 30f
        fun drop(bar: BarLayout) = listOf(bar).tabDrop(step, gap = gap, grandStaff = false)
        val low = bar(upperString = 6)
        val (first, second) = low.staffVoices(grandStaff = false, headShift = 5f)
        val rest = second.restStep(second.beats[0].beatIndex)
        val quarterRestHalf = 3
        assertTrue(rest + quarterRestHalf < noteStaffStep(first.beats[0].notes[0]) - 1)
        val topTabLine = -4 - (gap + drop(low)) / step
        assertTrue(rest - quarterRestHalf > topTabLine)
        assertEquals(0f, drop(bar(upperString = 1)))
    }

    @Test
    fun equalNumberOnAStringIsDrawnOnceAndADifferentOneMovesAside() {
        fun place(fret: Int): Pair<Float, Boolean> {
            val s = score(melody, Voice(listOf(Beat(Duration.WHOLE, notes = listOf(Note(string = 1, fret = fret))))))
            val bar = ScoreLayoutEngine().layout(s, s.tracks[0]).systems.first().bars.first()
            val (voice, beat) = bar.tabBeats().last()
            return bar.placeFret(voice, beat, beat.notes[0].note, minShift = FRET_SHIFT, gap = 1f) { 3f }
        }
        assertEquals(0f to false, place(3))
        val (shift, drawn) = place(5)
        assertTrue(drawn && shift > 0f)
    }

    @Test
    fun voiceOneRestLeavesTheTablatureWhereAnotherVoicePlays() {
        val rests = Voice(List(2) { Beat(Duration.HALF, isRest = true) })
        val s = score(rests, Voice(listOf(bass.beats[0])))
        val bar = ScoreLayoutEngine().layout(s, s.tracks[0]).systems.first().bars.first()
        assertEquals(listOf(false, true), bar.tabBeats().filter { it.first == 0 }.map { it.second.beat.isRest })
    }
}
