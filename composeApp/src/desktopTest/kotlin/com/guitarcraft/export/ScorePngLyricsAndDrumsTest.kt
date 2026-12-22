package com.guitarcraft.export

import com.guitarcraft.app.DesktopScorePrinter
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.LyricLine
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import java.awt.Color
import java.awt.image.BufferedImage
import java.awt.print.PageFormat
import java.awt.print.Paper
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScorePngLyricsAndDrumsTest {
    private fun score(notes: List<Note>, percussion: Boolean = false, lyrics: List<LyricLine> = emptyList()) = Score(
        masterBars = listOf(MasterBar(0)),
        tracks = listOf(
            Track(
                0, "Track", percussion, listOf(64, 59, 55, 50, 45, 40),
                bars = listOf(Bar(0, listOf(Voice(List(4) { Beat(Duration.QUARTER, notes = notes) })))), lyrics = lyrics,
            ),
        ),
    )

    private fun png(score: Score, notation: Boolean = true): BufferedImage =
        ImageIO.read(ByteArrayInputStream(ScorePngExporter.exportPng(score, 0, notation)))

    /** The first printed page, in the size of a PNG so that [staffLines] finds its lines. */
    private fun printed(score: Score): BufferedImage {
        val format = PageFormat().apply {
            paper = Paper().apply { setSize(595.0, 842.0); setImageableArea(36.0, 36.0, 523.0, 770.0) }
        }
        val img = BufferedImage(1785, 2526, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color.WHITE
        g.fillRect(0, 0, img.width, img.height)
        g.scale(3.0, 3.0)
        DesktopScorePrinter.ScorePrintable(score, 0, true).print(g, format, 0)
        g.dispose()
        return img
    }

    private fun inkUnderTheTablature(img: BufferedImage): Int =
        (staffLines(img).last() + 24 until img.height).sumOf { y -> (0 until img.width).count { x -> (img.getRGB(x, y) and 0xFF) < 160 } }

    @Test
    fun lyricsStandUnderTheTablature() {
        val notes = listOf(Note(string = 3, fret = 2))
        for (notation in listOf(true, false)) {
            val none = inkUnderTheTablature(png(score(notes), notation))
            val one = inkUnderTheTablature(png(score(notes, lyrics = listOf(LyricLine(0, "one two three four"))), notation))
            val two = inkUnderTheTablature(png(score(notes, lyrics = List(2) { LyricLine(0, "one two three four") }), notation))
            assertTrue(one > none, "none=$none one=$one")
            assertTrue(two > one, "one=$one two=$two")
        }
    }

    @Test
    fun drumsHaveTheirStaffOverTheTablatureInThePngAndOnPaper() {
        val drums = score(listOf(Note(string = 5, fret = 36)), percussion = true)
        for (img in listOf(png(drums), printed(drums))) assertEquals(5 + 6, staffLines(img).size)
    }
}
