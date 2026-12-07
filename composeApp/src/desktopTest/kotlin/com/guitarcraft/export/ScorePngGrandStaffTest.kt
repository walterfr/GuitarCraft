package com.guitarcraft.export

import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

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
}

