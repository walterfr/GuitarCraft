package com.guitarcraft.app

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.guitarcraft.edit.ScoreCursor
import com.guitarcraft.export.ScorePngExporter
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
            val lower = Voice(listOf(Beat(Duration.QUARTER, isRest = true), Beat(Duration.HALF, notes = listOf(Note(string = 4, fret = 2)))))
            val s = score(upper, lower)
            return ScoreLayoutEngine().layout(s, s.tracks[0]).systems.first().bars.first()
        }
        val step = 3f
        val gap = 30f
        fun drop(bar: BarLayout) = listOf(bar).tabDrop(step, stemLen = 18f, gap = gap, grandStaff = false)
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
