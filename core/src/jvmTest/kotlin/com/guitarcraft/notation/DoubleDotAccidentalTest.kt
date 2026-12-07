package com.guitarcraft.notation

import com.guitarcraft.audio.ScoreSequencer
import com.guitarcraft.edit.ScoreEditor
import com.guitarcraft.edit.ScoreTools
import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.gp7.Gp7Writer
import com.guitarcraft.io.musicxml.MusicXmlReader
import com.guitarcraft.io.musicxml.MusicXmlWriter
import com.guitarcraft.layout.ScoreLayoutEngine
import com.guitarcraft.layout.StavePitch
import com.guitarcraft.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DoubleDotAccidentalTest {
    private fun firstBeat(score: Score): Beat = score.tracks[0].bars[0].voices[0].beats[0]

    private fun editedScore(): ScoreEditor {
        val editor = ScoreEditor(ScoreEditor.createBlankScore())
        editor.setFret(1) // F4 on string 1 (standard tuning)
        editor.toggleDoubleDot()
        editor.cycleForcedAccidental() // SHARP -> E#4
        return editor
    }

    @Test
    fun doubleDotTickMath() {
        val beat = Beat(duration = Duration.QUARTER, isDoubleDotted = true)
        assertEquals(1680, ScoreLayoutEngine.computeBeatTicks(beat))
        assertEquals(1680L, ScoreTools.beatTicks(beat))
        assertEquals(1680L, ScoreSequencer().computeBeatTicks(beat))
        assertEquals(1440, ScoreLayoutEngine.computeBeatTicks(Beat(isDotted = true)))
    }

    @Test
    fun barCheckAcceptsDoubleDots() {
        val base = ScoreEditor.createBlankScore()
        val beats = listOf(
            Beat(duration = Duration.HALF, isDoubleDotted = true, isRest = true), // 3360
            Beat(duration = Duration.EIGHTH, isRest = true), // 480
        )
        val bar = base.tracks[0].bars[0].copy(voices = listOf(Voice(beats)))
        val track = base.tracks[0].copy(bars = listOf(bar) + base.tracks[0].bars.drop(1))
        val issues = ScoreTools.checkBarDurations(base.copy(tracks = listOf(track)))
        assertTrue(issues.none { it.barIndex == 0 }, issues.toString())
    }

    @Test
    fun editorTogglesAreExclusiveAndUndoable() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore())
        editor.setFret(3)
        editor.toggleDot()
        editor.toggleDoubleDot()
        assertTrue(firstBeat(editor.score).isDoubleDotted)
        assertFalse(firstBeat(editor.score).isDotted)
        editor.toggleDot()
        assertTrue(firstBeat(editor.score).isDotted)
        assertFalse(firstBeat(editor.score).isDoubleDotted)
        editor.undo()
        assertTrue(firstBeat(editor.score).isDoubleDotted)

        val order = mutableListOf<ForcedAccidental>()
        repeat(4) {
            editor.cycleForcedAccidental()
            order.add(firstBeat(editor.score).notes[0].forcedAccidental)
        }
        assertEquals(
            listOf(ForcedAccidental.SHARP, ForcedAccidental.FLAT, ForcedAccidental.NATURAL, ForcedAccidental.NONE),
            order,
        )
        editor.undo()
        assertEquals(ForcedAccidental.NATURAL, firstBeat(editor.score).notes[0].forcedAccidental)
    }

    @Test
    fun forcedAccidentalSpelling() {
        val e = ScoreLayoutEngine
        assertEquals(StavePitch(-6, 1), e.midiToStavePitch(61, false))
        // Db4 vs C#4
        assertEquals(StavePitch(-5, -1), e.midiToStavePitch(61, false, preferFlats = false, forced = ForcedAccidental.FLAT))
        assertEquals(StavePitch(-6, 1), e.midiToStavePitch(61, false, preferFlats = true, forced = ForcedAccidental.SHARP))
        // E#4 (MIDI 65) on the E line, Fb4 (MIDI 64) on the F space
        assertEquals(StavePitch(-4, 1), e.midiToStavePitch(65, false, forced = ForcedAccidental.SHARP))
        assertEquals(StavePitch(-3, -1), e.midiToStavePitch(64, false, forced = ForcedAccidental.FLAT))
        // B#3 (MIDI 60) and Cb5 (MIDI 71)
        assertEquals(StavePitch(-7, 1), e.midiToStavePitch(60, false, forced = ForcedAccidental.SHARP))
        assertEquals(StavePitch(1, -1), e.midiToStavePitch(71, false, forced = ForcedAccidental.FLAT))
        // explicit natural sign on a white key only
        assertEquals(StavePitch(0, 2), e.midiToStavePitch(71, false, forced = ForcedAccidental.NATURAL))
        assertEquals(StavePitch(-6, 1), e.midiToStavePitch(61, false, forced = ForcedAccidental.NATURAL))
    }

    @Test
    fun gpRoundTripKeepsDoubleDotAndAccidental() {
        val score = editedScore().score
        val loaded = ScoreLoader().read(Gp7Writer().write(score))
        val beat = firstBeat(loaded)
        assertTrue(beat.isDoubleDotted)
        assertFalse(beat.isDotted)
        assertEquals(ForcedAccidental.SHARP, beat.notes[0].forcedAccidental)
    }

    @Test
    fun musicXmlRoundTripKeepsDoubleDotAndAccidental() {
        val score = editedScore().score
        val xml = MusicXmlWriter().write(score)
        val text = xml.decodeToString()
        assertTrue(text.contains("<step>E</step>") && text.contains("<alter>1</alter>"), "E# spelling")
        assertTrue(text.contains("<accidental>sharp</accidental>"))
        assertEquals(2, Regex("<dot />").findAll(text.substringBefore("</note>")).count())
        val loaded = MusicXmlReader().read(xml)
        val beat = firstBeat(loaded)
        assertTrue(beat.isDoubleDotted)
        assertEquals(ForcedAccidental.SHARP, beat.notes[0].forcedAccidental)
    }
}
