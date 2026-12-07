package com.guitarcraft.edit

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FretOptimizerTest {
    private val guitar = listOf(64, 59, 55, 50, 45, 40)

    private fun fixture(name: String) =
        listOf(File("../fixtures/$name"), File("fixtures/$name")).first { it.exists() }

    private fun track(strings: List<Int>, beats: List<Beat>, capo: Int = 0) = Track(
        index = 0, name = "t", isPercussion = false, strings = strings, capo = capo,
        bars = listOf(Bar(0, listOf(Voice(beats)))),
    )

    private fun beat(vararg notes: Note) = Beat(duration = Duration.QUARTER, notes = notes.toList())

    private fun pitches(t: Track) = t.bars.map { b ->
        b.voices.map { v ->
            v.beats.map { bt -> bt.notes.map { t.strings.getOrElse(it.string - 1) { -1 } + t.capo + it.fret }.sorted() }
        }
    }

    private fun movement(t: Track): Double {
        var last: Double? = null
        var total = 0.0
        for (b in t.bars) for (bt in b.voices[0].beats) {
            val nz = bt.notes.map { it.fret }.filter { it > 0 }
            if (nz.isEmpty()) continue
            val p = nz.average()
            last?.let { total += abs(p - it) }
            last = p
        }
        return total
    }

    @Test
    fun fixturesKeepPitchAndStayValid() {
        val loader = ScoreLoader()
        var worst = 0L
        for (f in fixture("abba_gimme.gp4").parentFile.list()!!.filter { it.substringAfterLast(".") in setOf("gp3", "gp4", "gp5", "gpx", "gp") }.sorted()) {
            val score = loader.read(fixture(f).readBytes())
            for (t in score.tracks.filter { !it.isPercussion && it.strings.isNotEmpty() }) {
                val t0 = System.nanoTime()
                val o = optimizeFretPositions(t)
                worst = maxOf(worst, (System.nanoTime() - t0) / 1_000_000)
                assertEquals(pitches(t), pitches(o), "$f ${t.name}")
                for (b in o.bars) for (v in b.voices) for (bt in v.beats) {
                    assertEquals(bt.notes.size, bt.notes.map { it.string }.distinct().size, "$f dup string")
                    bt.notes.forEach { assertTrue(it.string in 1..t.strings.size && it.fret in 0..t.fretCount, "$f range $it") }
                }
            }
        }
        println("FretOptimizer worst track ms=$worst")
    }

    @Test
    fun scaleRunCollapsesToOnePosition() {
        // A minor pentatonic run (A3..A4) written all over the neck
        val notes = listOf(Note(6, 12), Note(5, 15), Note(4, 12), Note(2, 5), Note(1, 3), Note(3, 14), Note(1, 3), Note(2, 5))
        val t = track(guitar, notes.map { beat(it) })
        val o = optimizeFretPositions(t)
        assertEquals(pitches(t), pitches(o))
        assertTrue(movement(o) < movement(t), "${movement(o)} < ${movement(t)}")
        val frets = o.bars[0].voices[0].beats.flatMap { it.notes }.map { it.fret }
        assertTrue(frets.max() - frets.min() <= 5, "frets=$frets")
    }

    @Test
    fun notesWithStringBoundEffectsStayPut() {
        // Same far-flung run, but the 15th-fret note carries a grace note: it must keep string 5.
        val grace = Note(5, 15, effects = com.guitarcraft.model.NoteEffects(graceNote = com.guitarcraft.model.GraceNote(fret = 13)))
        val notes = listOf(Note(6, 12), grace, Note(4, 12), Note(2, 5), Note(1, 3))
        val o = optimizeFretPositions(track(guitar, notes.map { beat(it) }))
        assertEquals(grace, o.bars[0].voices[0].beats[1].notes.single())
    }

    @Test
    fun hammerOnTargetStaysOnSourceString() {
        // Far-flung run with a hammer-on 12h14 on string 5: both notes must stay on one string.
        val src = Note(5, 12, effects = com.guitarcraft.model.NoteEffects(hammerOnPullOff = true))
        val notes = listOf(Note(1, 3), src, Note(5, 14), Note(2, 5), Note(1, 3))
        val o = optimizeFretPositions(track(guitar, notes.map { beat(it) }))
        val beats = o.bars[0].voices[0].beats
        assertEquals(beats[1].notes.single().string, beats[2].notes.single().string)
    }

    @Test
    fun tieChainStaysOnOneString() {
        val t = track(
            guitar,
            listOf(beat(Note(6, 12)), beat(Note(6, 12, isTied = true)), beat(Note(6, 12, isTied = true)), beat(Note(5, 7))),
        )
        val o = optimizeFretPositions(t)
        val b = o.bars[0].voices[0].beats
        assertEquals(1, b.map { it.notes[0].string }.take(3).distinct().size)
        assertEquals(1, b.take(3).map { it.notes[0].fret }.distinct().size)
        assertTrue(b[1].notes[0].isTied && b[2].notes[0].isTied)
        assertEquals(pitches(t), pitches(o))
    }

    @Test
    fun reEntrantUkulele() {
        val uke = listOf(67, 60, 64, 69) // G4 C4 E4 A4
        val t = track(uke, listOf(beat(Note(1, 0)), beat(Note(4, 3)), beat(Note(3, 5), Note(2, 7)), beat(Note(2, 0))))
        val o = optimizeFretPositions(t)
        assertEquals(pitches(t), pitches(o))
        for (bt in o.bars[0].voices[0].beats) {
            assertEquals(bt.notes.size, bt.notes.map { it.string }.distinct().size)
            bt.notes.forEach { assertTrue(it.fret in 0..24) }
        }
    }

    @Test
    fun percussionUntouchedAndCapoRespected() {
        val perc = track(guitar, listOf(beat(Note(1, 3)))).copy(isPercussion = true)
        assertEquals(perc, optimizeFretPositions(perc))
        val t = track(guitar, listOf(beat(Note(6, 12)), beat(Note(1, 7))), capo = 2)
        assertEquals(pitches(t), pitches(optimizeFretPositions(t)))
    }

    @Test
    fun editorOptimizeIsOneUndoStep() {
        val notes = listOf(Note(6, 5), Note(5, 12), Note(4, 2), Note(3, 14), Note(2, 3))
        val score = Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track(guitar, notes.map { beat(it) })))
        val ed = ScoreEditor(score)
        ed.optimizeFingering()
        assertNotEquals(score, ed.score)
        assertEquals("Optimize fingering", ed.undoDescription)
        ed.undo()
        assertEquals(score, ed.score)
        ed.redo()
        ed.optimizeFingering() // already optimal -> no new step
        assertEquals("Optimize fingering", ed.undoDescription)
    }
}
