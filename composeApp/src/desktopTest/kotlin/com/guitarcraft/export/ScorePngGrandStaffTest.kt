package com.guitarcraft.export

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
import kotlin.test.assertTrue

/** The top row of every staff and string line: the only rows with ink across a whole bar. The thin ones are pale grey. */
internal fun staffLines(img: BufferedImage): List<Int> {
    fun isLine(y: Int) = (0 until img.width).count { (img.getRGB(it, y) and 0xFF) < 250 } > 300
    return (1 until img.height).filter { isLine(it) && !isLine(it - 1) }
}

class ScorePngGrandStaffTest {
    private fun score(grand: Boolean): Score {
        val beats = listOf(
            Beat(duration = Duration.QUARTER, notes = listOf(Note(1, 0), Note(6, 0))),
            Beat(duration = Duration.QUARTER, notes = listOf(Note(6, 3))),
        )
        val track = Track(
            0, "Piano", false, listOf(64, 59, 55, 50, 45, 40),
            bars = listOf(Bar(0, listOf(Voice(beats)))), grandStaff = grand,
        )
        return Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track))
    }

    private fun height(grand: Boolean): Int =
        ImageIO.read(ByteArrayInputStream(ScorePngExporter.exportPng(score(grand)))).height

    @Test
    fun grandStaffPngReservesRoomForTheBassStaff() {
        assertTrue(height(true) > height(false))
    }

    @Test
    fun grandStaffMultirestBarIsDrawnOnBothStaves() {
        val track = Track(
            0, "Piano", false, listOf(64, 59, 55, 50, 45, 40),
            bars = List(4) { Bar(it, listOf(Voice(emptyList()))) }, grandStaff = true,
        )
        val score = Score(masterBars = List(4) { MasterBar(it) }, tracks = listOf(track))
        val img = ImageIO.read(ByteArrayInputStream(ScorePngExporter.exportPng(score)))
        fun dark(x: Int, y: Int) = (img.getRGB(x, y) and 0xFF) < 160
        fun rowDark(y: Int) = (0 until img.width).count { dark(it, y) }
        // The first 5 lines are the treble staff, the next 5 the bass staff.
        val lines = staffLines(img)
        val (trebleLines, bassLines) = lines.take(10).chunked(5)
        fun ink(lines: List<Int>) = ((lines.first() - 14)..(lines.last() + 3)).sumOf(::rowDark)
        // Same staff shape, so the bass staff only matches the treble one if it carries the H-bar too.
        assertTrue(ink(bassLines) >= ink(trebleLines) * 4 / 5, "treble=${ink(trebleLines)} bass=${ink(bassLines)}")
    }
}
