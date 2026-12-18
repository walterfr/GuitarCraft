package com.guitarcraft.export

import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.GraceNote
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.NoteEffects
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

class ScorePngOctaveClefTest {
    @Test
    fun graceNoteIsWrittenInTheSameOctaveAsItsGuitarNote() {
        // Open high E (E5 written) with a grace a tone up (F#5 written): both sit at the top of the treble staff.
        val note = Note(string = 1, fret = 0, effects = NoteEffects(graceNote = GraceNote(fret = 2)))
        val track = Track(
            0, "Guitar", false, listOf(64, 59, 55, 50, 45, 40),
            bars = listOf(Bar(0, listOf(Voice(listOf(Beat(Duration.WHOLE, notes = listOf(note))))))),
        )
        val score = Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track))
        val img = ImageIO.read(ByteArrayInputStream(ScorePngExporter.exportPng(score)))

        fun rowDark(y: Int) = (0 until img.width).count { (img.getRGB(it, y) and 0xFF) < 160 }
        val lines = (0 until img.height).filter { rowDark(it) > 300 }
        val middleLine = lines[2]
        val tabTop = lines[5]
        // The grace note and its slur are the only accent-blue ink above the tablature.
        val graceRows = (0 until tabTop - 6).flatMap { y ->
            (0 until img.width).filter { x ->
                val rgb = img.getRGB(x, y)
                (rgb shr 16 and 0xFF) < 0x60 && (rgb and 0xFF) > 0xB0
            }.map { y }
        }
        assertTrue(graceRows.isNotEmpty(), "no grace note drawn")
        assertTrue(graceRows.average() < middleLine, "grace centre ${graceRows.average()} below middle line $middleLine")
    }
}
