package com.guitarcraft.app

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.guitarcraft.export.ScorePngExporter
import com.guitarcraft.export.ScorePngRenderer
import com.guitarcraft.layout.ScoreLayoutEngine
import com.guitarcraft.model.Bar
import com.guitarcraft.model.BarDirection
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BeatAutomation
import com.guitarcraft.model.Duration
import com.guitarcraft.model.Marker
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.NoteEffects
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ScoreMarkRowsTest {
    private val mostMarks = 6

    /** Three bars; the second has an ending bracket, and its first beat [marks] - 1 other marks. */
    private fun score(marks: Int): Score {
        fun beat(marked: Boolean) = Beat(
            Duration.QUARTER,
            // Low, so that its stem stays below the top staff line.
            notes = listOf(Note(string = 5, fret = 2, effects = NoteEffects(palmMute = marked && marks > 1))),
            text = "Solo".takeIf { marked && marks > 2 },
            automation = if (marked && marks > 3) BeatAutomation(tempoBpm = 90) else null,
        )
        return Score(
            masterBars = List(3) {
                MasterBar(
                    it,
                    alternateEndingMask = if (it == 1) 1 else 0,
                    marker = if (it == 1 && marks > 4) Marker("Chorus", 0) else null,
                    directions = if (it == 1 && marks > 5) setOf(BarDirection.SEGNO) else emptySet(),
                )
            },
            tracks = listOf(
                Track(
                    0, "Guitar", false, listOf(64, 59, 55, 50, 45, 40),
                    bars = List(3) { b -> Bar(b, listOf(Voice(List(4) { i -> beat(b == 1 && i == 0) }))) },
                ),
            ),
        )
    }

    /** Separate stretches of rows with ink between [fromY] and the top staff line, in the marks of the beat at [x], right of the ending's number. */
    private fun inkBands(img: BufferedImage, x: Float, fromY: Float, scale: Float): Int {
        val paper = img.getRGB(2, img.height - 2)
        fun ink(x: Int, y: Int) = listOf(16, 8, 0).any { abs((img.getRGB(x, y) shr it and 0xFF) - (paper shr it and 0xFF)) > 12 }
        val widths = (0 until img.height).map { y -> (0 until img.width).count { ink(it, y) } }
        val staffTop = widths.indexOfFirst { it >= widths.max() * 0.9f }
        val rows = ((fromY * scale).toInt() until staffTop - 1).map { y -> (((x + 10f) * scale).toInt()..((x + 24f) * scale).toInt()).any { ink(it, y) } }
        return rows.indices.count { rows[it] && !(rows.getOrNull(it - 1) ?: false) }
    }

    @Test
    fun marksOfOneBeatStandApartUnderAnEndingInThePng() {
        for (marks in 1..mostMarks) for (notation in listOf(true, false)) {
            val score = score(marks)
            val system = ScorePngRenderer.prepareDocument(score, 0, notation).systems.first()
            val x = ScorePngRenderer.MARGIN_X + system.bars[1].let { it.x + it.beats[0].xInBar } * system.xScale
            val img = ImageIO.read(ByteArrayInputStream(ScorePngExporter.exportPng(score, 0, notation)))
            assertEquals(marks, inkBands(img, x, system.yTop, ScorePngRenderer.PIXEL_SCALE), "notation=$notation")
        }
    }

    @Test
    fun marksOfOneBeatStandApartUnderAnEndingOnScreen() = runDesktopComposeUiTest(width = 2000, height = 1000) {
        val shown = mutableStateOf(score(1))
        val fontScale = mutableStateOf(1f)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, fontScale.value)) {
                TabView(shown.value, shown.value.tracks[0], Modifier.size(1000.dp, 500.dp), lightPaperTheme = true)
            }
        }
        for (scale in listOf(1f, 1.5f)) for (marks in 1..mostMarks) {
            fontScale.value = scale
            shown.value = score(marks)
            waitForIdle()
            val bar = ScoreLayoutEngine(maxSystemWidth = 920f).layout(shown.value, shown.value.tracks[0]).systems.first().bars[1]
            val img = onRoot().captureToImage().toAwtImage()
            // 12dp box padding and 16dp left margin.
            assertEquals(marks, inkBands(img, 28f + bar.x + bar.beats[0].xInBar, 0f, 2f), "font scale=$scale")
        }
    }
}
