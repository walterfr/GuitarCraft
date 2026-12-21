package com.guitarcraft.layout

import com.guitarcraft.edit.ScoreEditor
import com.guitarcraft.export.ScorePageSize
import com.guitarcraft.export.ScoreSvgWriter
import com.guitarcraft.export.ScoreVectorRenderer
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GrandStaffTest {
    // strings high->low: string 1 fret 0 = E4 (64, treble), string 6 fret 0 = E2 (40, bass)
    private val tuning = listOf(64, 59, 55, 50, 45, 40)

    private fun score(grand: Boolean): Score {
        val beats = listOf(
            Beat(duration = Duration.QUARTER, notes = listOf(Note(1, 0), Note(6, 0))),
            Beat(duration = Duration.QUARTER, notes = listOf(Note(6, 3))),
            Beat(duration = Duration.QUARTER, isRest = true),
        )
        val track = Track(0, "Piano", false, tuning, bars = listOf(Bar(0, listOf(Voice(beats)))), grandStaff = grand)
        return Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track))
    }

    private fun layout(grand: Boolean): ScoreLayout {
        val s = score(grand)
        return ScoreLayoutEngine().layout(s, s.tracks[0])
    }

    @Test
    fun splitsAtMiddleC() {
        assertFalse(isBassStaffPitch(60))
        assertTrue(isBassStaffPitch(59))
        assertTrue(isBassStaffPitch(0))
        assertFalse(isBassStaffPitch(127))
    }

    @Test
    fun notesLandOnTheirStaffAndKeepStaffRelativeSteps() {
        val bar = layout(grand = true).systems.single().bars.single()
        val chord = bar.beats[0].notes
        assertEquals(listOf(false, true), chord.map { it.onBassStaff })
        assertEquals(listOf(64), bar.onStaff(bass = false).beats[0].notes.map { it.midiPitch })
        assertEquals(listOf(40), bar.onStaff(bass = true).beats[0].notes.map { it.midiPitch })
        // E4 is the bottom line of the treble staff, E2 sits below the bass staff
        assertEquals(-4, chord[0].stavePitch.staffStep)
        assertEquals(StavePitch(-6, 0), ScoreLayoutEngine.midiToStavePitch(40, useBassClef = true))
        assertEquals(chord[1].stavePitch, ScoreLayoutEngine.midiToStavePitch(40, useBassClef = true))
        // rests stay on both staves; x positions are unchanged by the split
        assertTrue(bar.onStaff(bass = true).beats[2].beat.isRest)
        assertEquals(bar.beats.map { it.xInBar }, bar.onStaff(bass = true).beats.map { it.xInBar })
    }

    @Test
    fun editorTogglesGrandStaffInOneUndoStep() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore())
        editor.setCurrentTrackGrandStaff(true)
        assertTrue(editor.score.tracks[0].grandStaff)
        editor.undo()
        assertFalse(editor.score.tracks[0].grandStaff)
    }

    @Test
    fun flagOffKeepsSingleStaffLayout() {
        val plain = layout(grand = false)
        assertFalse(plain.grandStaff)
        assertTrue(plain.systems.single().bars.single().beats.flatMap { it.notes }.none { it.onBassStaff })
    }

    @Test
    fun svgDrawsTwoNotationStavesAndIsTaller() {
        // Lines across the whole bar: those of the staves and the strings.
        fun staffLines(svg: String) = Regex("""<line x1="([\d.]+)" y1="([\d.]+)" x2="([\d.]+)" y2="\2"""").findAll(svg)
            .count { it.groupValues[3].toFloat() - it.groupValues[1].toFloat() > 100f }
        fun sysHeight(grand: Boolean) = ScoreVectorRenderer
            .buildDocument(score(grand), 0, true, ScorePageSize.A4).pages.single().systems.single().height
        val plain = ScoreSvgWriter().write(score(grand = false)).decodeToString()
        val grand = ScoreSvgWriter().write(score(grand = true)).decodeToString()
        assertEquals(5 + tuning.size, staffLines(plain))
        assertEquals(2 * 5 + tuning.size, staffLines(grand))
        // one extra clef: the bass clef adds filled dots the single treble staff does not have
        assertTrue(Regex("<circle").findAll(grand).count() > Regex("<circle").findAll(plain).count())
        assertTrue(sysHeight(true) > sysHeight(false))
    }
}
