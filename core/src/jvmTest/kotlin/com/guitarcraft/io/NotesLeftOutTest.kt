package com.guitarcraft.io

import com.guitarcraft.fixtures.GeneratedFixtures
import com.guitarcraft.io.gp7.Gp7Writer
import com.guitarcraft.io.musicxml.MusicXmlWriter
import com.guitarcraft.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class NotesLeftOutTest {
    private fun leftOut(text: String) = ScoreLoader().readCounted(text.encodeToByteArray()).notesLeftOut

    @Test
    fun aNormalFileLeavesNothingOut() {
        for (fixture in GeneratedFixtures.all) {
            val score = ScoreLoader().read(fixture.bytes)
            for (bytes in listOf(fixture.bytes, Gp7Writer().write(score), MusicXmlWriter().write(score))) {
                assertEquals(0, ScoreLoader().readCounted(bytes).notesLeftOut, fixture.name)
            }
        }
    }

    @Test
    fun musicXmlCountsVoicesPastTheFourthAndGraceNotesOfDrums() {
        fun note(voice: Int, extra: String = "") =
            "<note>$extra<pitch><step>C</step><octave>4</octave></pitch><duration>4</duration><voice>$voice</voice></note>"
        fun part(notes: String, attributes: String = "") =
            "<score-partwise><part id='P1'><measure number='1'><attributes>$attributes</attributes>$notes</measure></part></score-partwise>"

        assertEquals(2, leftOut(part((1..6).joinToString("<backup><duration>4</duration></backup>") { note(it) })))
        val grace = note(1, "<grace/>") + note(1)
        assertEquals(0, leftOut(part(grace)))
        assertEquals(1, leftOut(part(grace, "<clef><sign>percussion</sign></clef>")))
    }

    @Test
    fun jsonCountsVoicesPastTheFourthAndTheNotesOfRests() {
        val voices = List(5) { """[{"notes": [{"string": 1, "fret": 2}]}]""" }.joinToString(",")
        assertEquals(2, leftOut("""{"measures": [{"voices": [$voices]}, {"beats": [{"rest": true, "notes": [{"fret": 1}]}]}]}"""))
    }

    @Test
    fun gpifCountsNotesThatFitNoStringExtraVoicesAndExtraGraceNotes() {
        fun gpif(voices: String, beats: String, notes: String) = """<GPIF><MasterBars><MasterBar><Time>4/4</Time><Bars>0</Bars></MasterBar></MasterBars>
            <Tracks><Track id='0'><Name>Solo</Name></Track></Tracks><Bars><Bar id='0'><Voices>$voices</Voices></Bar></Bars>
            <Voices><Voice id='0'><Beats>$beats</Beats></Voice></Voices><Beats><Beat id='0'><Notes>0</Notes></Beat>
            <Beat id='1'><GraceNotes>BeforeBeat</GraceNotes><Notes>0</Notes></Beat></Beats><Notes>$notes</Notes></GPIF>"""
        val plain = "<Note id='0'/>"
        // Key 5 is below the lowest string of every tuning.
        val low = "<Note id='0'><Properties><Property name='Tone'><Step>5</Step></Property>" +
            "<Property name='Octave'><Number>0</Number></Property></Properties></Note>"

        assertEquals(0, leftOut(gpif("0", "0", plain)))
        assertEquals(1, leftOut(gpif("0", "0", low)))
        // One grace note too many in each of the four voices; the fifth has a note and two grace notes.
        assertEquals(4 + 3, leftOut(gpif("0 0 0 0 0", "1 1 0", plain)))
    }

    @Test
    fun musicXmlTellsTheGraceNotesOfDrumTracksItDoesNotWrite() {
        val note = Note(string = 1, fret = 36, effects = NoteEffects(graceNote = GraceNote(fret = 38)))
        fun score(isPercussion: Boolean) = Score(
            masterBars = listOf(MasterBar(index = 0)),
            tracks = listOf(
                Track(
                    index = 0, name = "Drums", isPercussion = isPercussion, strings = emptyList(),
                    bars = listOf(Bar(0, listOf(Voice(listOf(Beat(notes = listOf(note))))))),
                ),
            ),
        )
        assertEquals(1, MusicXmlWriter().notesLeftOut(score(true)))
        assertFalse("<grace" in MusicXmlWriter().write(score(true)).decodeToString())
        assertEquals(0, MusicXmlWriter().notesLeftOut(score(false)))
    }
}
