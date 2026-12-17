package com.guitarcraft.edit

import com.guitarcraft.fixtures.GeneratedFixtures
import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.model.Bar
import com.guitarcraft.model.BarDirection
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BeatAutomation
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.BrushDirection
import com.guitarcraft.model.Duration
import com.guitarcraft.model.GraceNote
import com.guitarcraft.model.HarmonicType
import com.guitarcraft.model.LeftHandFinger
import com.guitarcraft.model.LyricLine
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.MidiChannel
import com.guitarcraft.model.Note
import com.guitarcraft.model.PickStroke
import com.guitarcraft.model.RightHandFinger
import com.guitarcraft.model.Score
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.TripletFeel
import com.guitarcraft.model.Tuplet
import com.guitarcraft.model.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScoreEditorTest {
    private fun currentBeat(editor: ScoreEditor): Beat {
        val c = editor.cursor
        return editor.score.tracks[c.trackIndex].bars[c.barIndex].voices[c.voiceIndex].beats[c.beatIndex]
    }

    @Test
    fun createBlankScoreHasExpectedDefaults() {
        val score = ScoreEditor.createBlankScore(title = "Test Tab", tempo = 140, barCount = 4)
        assertEquals("Test Tab", score.title)
        assertEquals(140, score.tempo)
        assertEquals(4, score.masterBars.size)
        assertTrue(score.masterBars.all { it.timeSignature == TimeSignature(4, 4) })
        assertEquals(1, score.tracks.size)

        val track = score.tracks[0]
        assertEquals("Guitar", track.name)
        assertEquals(listOf(64, 59, 55, 50, 45, 40), track.strings)
        assertEquals(4, track.bars.size)
        for (i in 0 until 4) {
            assertEquals(i, track.bars[i].masterBarIndex)
            assertEquals(1, track.bars[i].voices.size)
            val beats = track.bars[i].voices[0].beats
            assertEquals(1, beats.size)
            assertEquals(Duration.QUARTER, beats[0].duration)
            assertTrue(beats[0].isRest)
        }
    }

    @Test
    fun cursorNavigationAcrossStringsAndBarBoundaries() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 2))
        assertEquals(ScoreCursor(0, 0, 0, 0, 1), editor.cursor)

        // Clamped at top string and start of bar 0
        editor.moveUp()
        editor.moveLeft()
        assertEquals(ScoreCursor(0, 0, 0, 0, 1), editor.cursor)

        // Move down through all 6 strings and clamp at 6
        repeat(10) { editor.moveDown() }
        assertEquals(6, editor.cursor.string)
        editor.moveUp()
        assertEquals(5, editor.cursor.string)

        // Add a second beat to bar 0 so beat-level and bar-boundary wrapping are both tested
        editor.setCursor(0, 0, 2)
        editor.insertBeatAfter()
        assertEquals(ScoreCursor(0, 0, 0, 1, 2), editor.cursor)

        // Move right crosses into bar 1 beat 0
        editor.moveRight()
        assertEquals(ScoreCursor(0, 1, 0, 0, 2), editor.cursor)

        // Clamped at end of last bar
        editor.moveRight()
        assertEquals(ScoreCursor(0, 1, 0, 0, 2), editor.cursor)

        // Move left wraps back to last beat of bar 0
        editor.moveLeft()
        assertEquals(ScoreCursor(0, 0, 0, 1, 2), editor.cursor)

        // Move left again goes to beat 0 of bar 0
        editor.moveLeft()
        assertEquals(ScoreCursor(0, 0, 0, 0, 2), editor.cursor)

        // Out-of-bounds setCursor / selectTrack clamp safely
        editor.setCursor(barIndex = 99, beatIndex = 99, string = 99)
        assertEquals(ScoreCursor(0, 1, 0, 0, 6), editor.cursor)
        editor.selectTrack(99)
        assertEquals(0, editor.cursor.trackIndex)
    }

    @Test
    fun setFretUpdateDeleteNoteAndToggleRest() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore())

        // Set fret on string 1
        editor.setFret(5)
        var beat = currentBeat(editor)
        assertFalse(beat.isRest)
        assertFalse(beat.isEmpty)
        assertEquals(1, beat.notes.size)
        assertEquals(5, beat.notes[0].fret)
        assertEquals(1, beat.notes[0].string)

        // Update existing note on string 1, clamped to fretCount (24)
        editor.setFret(99)
        beat = currentBeat(editor)
        assertEquals(1, beat.notes.size)
        assertEquals(24, beat.notes[0].fret)

        // Add another note on string 2
        editor.moveDown()
        editor.setFret(7)
        beat = currentBeat(editor)
        assertEquals(2, beat.notes.size)
        assertEquals(listOf(24, 7), beat.notes.map { it.fret })

        // Delete note on string 2 -> string 1 remains, not a rest
        editor.deleteNote()
        beat = currentBeat(editor)
        assertEquals(1, beat.notes.size)
        assertEquals(1, beat.notes[0].string)
        assertFalse(beat.isRest)

        // Delete remaining note on string 1 -> becomes rest
        editor.moveUp()
        editor.deleteNote()
        beat = currentBeat(editor)
        assertTrue(beat.notes.isEmpty())
        assertTrue(beat.isRest)

        // Add notes again and toggleRest clears all notes
        editor.setFret(3)
        editor.moveDown()
        editor.setFret(5)
        editor.toggleRest()
        beat = currentBeat(editor)
        assertTrue(beat.notes.isEmpty())
        assertTrue(beat.isRest)
    }

    @Test
    fun durationDotAndTripletToggles() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore())
        assertEquals(Duration.QUARTER, currentBeat(editor).duration)
        assertFalse(currentBeat(editor).isDotted)
        assertNull(currentBeat(editor).tuplet)

        editor.setDuration(Duration.EIGHTH)
        assertEquals(Duration.EIGHTH, currentBeat(editor).duration)

        editor.toggleDot()
        assertTrue(currentBeat(editor).isDotted)
        editor.toggleDot()
        assertFalse(currentBeat(editor).isDotted)

        editor.toggleTriplet()
        assertEquals(Tuplet(3, 2), currentBeat(editor).tuplet)
        editor.toggleTriplet()
        assertNull(currentBeat(editor).tuplet)
    }

    @Test
    fun allNineNoteEffectTogglesAndEmptyStringNoOp() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore())

        // No note on string 1: all toggles must be no-ops (nothing pushed to undo stack)
        editor.toggleTie()
        editor.toggleDead()
        editor.toggleGhost()
        editor.togglePalmMute()
        editor.toggleLetRing()
        editor.toggleVibrato()
        editor.toggleHammerOnPullOff()
        editor.toggleSlide()
        editor.toggleBend()
        assertFalse(editor.canUndo)

        // Add note on string 1 and toggle each effect on & off
        editor.setFret(12)

        editor.toggleTie()
        assertTrue(currentBeat(editor).notes[0].isTied)
        editor.toggleTie()
        assertFalse(currentBeat(editor).notes[0].isTied)

        editor.toggleDead()
        assertTrue(currentBeat(editor).notes[0].isDead)
        editor.toggleDead()
        assertFalse(currentBeat(editor).notes[0].isDead)

        editor.toggleGhost()
        assertTrue(currentBeat(editor).notes[0].isGhost)
        editor.toggleGhost()
        assertFalse(currentBeat(editor).notes[0].isGhost)

        editor.togglePalmMute()
        assertTrue(currentBeat(editor).notes[0].effects.palmMute)
        editor.togglePalmMute()
        assertFalse(currentBeat(editor).notes[0].effects.palmMute)

        editor.toggleLetRing()
        assertTrue(currentBeat(editor).notes[0].effects.letRing)
        editor.toggleLetRing()
        assertFalse(currentBeat(editor).notes[0].effects.letRing)

        editor.toggleVibrato()
        assertTrue(currentBeat(editor).notes[0].effects.vibrato)
        editor.toggleVibrato()
        assertFalse(currentBeat(editor).notes[0].effects.vibrato)

        editor.toggleHammerOnPullOff()
        assertTrue(currentBeat(editor).notes[0].effects.hammerOnPullOff)
        editor.toggleHammerOnPullOff()
        assertFalse(currentBeat(editor).notes[0].effects.hammerOnPullOff)

        editor.toggleSlide()
        assertTrue(SlideType.LEGATO in currentBeat(editor).notes[0].effects.slideTypes)
        editor.toggleSlide()
        assertFalse(SlideType.LEGATO in currentBeat(editor).notes[0].effects.slideTypes)

        val expectedBend = listOf(BendPoint(0, 0), BendPoint(50, 100), BendPoint(100, 100))
        editor.toggleBend()
        assertEquals(expectedBend, currentBeat(editor).notes[0].effects.bendPoints)
        editor.toggleBend()
        assertTrue(currentBeat(editor).notes[0].effects.bendPoints.isEmpty())
    }

    @Test
    fun insertDeleteBeatAndAppendBarAcrossTracks() {
        val base = Score(
            title = "MultiTrack",
            masterBars = listOf(MasterBar(index = 0, timeSignature = TimeSignature(3, 4), keySignature = 2)),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Lead",
                    isPercussion = false,
                    strings = listOf(64, 59, 55, 50, 45, 40),
                    bars = listOf(Bar(0, listOf(Voice(listOf(Beat(isRest = true)))))),
                ),
                Track(
                    index = 1,
                    name = "Bass",
                    isPercussion = false,
                    strings = listOf(43, 38, 33, 28),
                    bars = listOf(Bar(0, listOf(Voice(listOf(Beat(isRest = true)))))),
                ),
            ),
        )
        val editor = ScoreEditor(base)

        editor.setFret(5)
        editor.insertBeatAfter()
        assertEquals(ScoreCursor(0, 0, 0, 1, 1), editor.cursor)
        assertEquals(2, editor.score.tracks[0].bars[0].voices[0].beats.size)
        assertTrue(currentBeat(editor).isRest)

        editor.setFret(7)
        editor.deleteBeat()
        assertEquals(1, editor.score.tracks[0].bars[0].voices[0].beats.size)
        assertEquals(ScoreCursor(0, 0, 0, 0, 1), editor.cursor)
        assertEquals(5, currentBeat(editor).notes[0].fret)

        // Deleting last remaining beat turns it into a rest instead of emptying the voice
        editor.deleteBeat()
        assertEquals(1, editor.score.tracks[0].bars[0].voices[0].beats.size)
        assertTrue(currentBeat(editor).isRest)
        assertTrue(currentBeat(editor).notes.isEmpty())

        // Append bar adds MasterBar copying time/key signature and Bar to every track
        editor.appendBar()
        assertEquals(2, editor.score.masterBars.size)
        val appendedMaster = editor.score.masterBars[1]
        assertEquals(1, appendedMaster.index)
        assertEquals(TimeSignature(3, 4), appendedMaster.timeSignature)
        assertEquals(2, appendedMaster.keySignature)
        assertEquals(2, editor.score.tracks[0].bars.size)
        assertEquals(2, editor.score.tracks[1].bars.size)
        assertEquals(ScoreCursor(0, 1, 0, 0, 1), editor.cursor)
    }

    @Test
    fun multiStepUndoRedoAndRedoClearedOnNewEdit() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 2))
        assertFalse(editor.canUndo)
        assertFalse(editor.canRedo)
        assertFalse(editor.undo())
        assertFalse(editor.redo())

        val s0 = editor.score
        editor.setFret(3)
        val s1 = editor.score
        editor.setDuration(Duration.EIGHTH)
        val s2 = editor.score
        editor.toggleVibrato()
        val s3 = editor.score
        editor.insertBeatAfter()
        val s4 = editor.score

        assertTrue(editor.canUndo)
        assertFalse(editor.canRedo)

        assertTrue(editor.undo())
        assertEquals(s3, editor.score)
        assertEquals(0, editor.cursor.beatIndex) // clamped back after inserted beat removed
        assertTrue(editor.canRedo)

        assertTrue(editor.undo())
        assertEquals(s2, editor.score)

        assertTrue(editor.redo())
        assertEquals(s3, editor.score)

        // New edit clears redo history
        editor.togglePalmMute()
        assertFalse(editor.canRedo)
        assertNull(editor.redoDescription)
        assertTrue(currentBeat(editor).notes[0].effects.palmMute)
        assertTrue(s4 != editor.score)

        // Undo back to initial score
        assertTrue(editor.undo())
        assertTrue(editor.undo())
        assertTrue(editor.undo())
        assertTrue(editor.undo())
        assertEquals(s0, editor.score)
        assertEquals(s1.tracks[0].bars[0].voices[0].beats[0].notes[0].fret, 3)
        assertFalse(editor.canUndo)

        // Reset clears both stacks
        editor.setFret(9)
        editor.reset(s0)
        assertFalse(editor.canUndo)
        assertFalse(editor.canRedo)
    }

    @Test
    fun commandStackRespectsMaxDepth() {
        val stack = CommandStack(maxDepth = 2)
        val base = ScoreEditor.createBlankScore(barCount = 1)
        val cmd1 = object : ScoreCommand {
            override val description = "c1"
            override fun execute(score: Score) = score.copy(tempo = 101)
            override fun undo(score: Score) = score.copy(tempo = 120)
        }
        val cmd2 = object : ScoreCommand {
            override val description = "c2"
            override fun execute(score: Score) = score.copy(tempo = 102)
            override fun undo(score: Score) = score.copy(tempo = 101)
        }
        val cmd3 = object : ScoreCommand {
            override val description = "c3"
            override fun execute(score: Score) = score.copy(tempo = 103)
            override fun undo(score: Score) = score.copy(tempo = 102)
        }

        var current = stack.apply(base, cmd1)
        current = stack.apply(current, cmd2)
        current = stack.apply(current, cmd3)
        assertEquals(103, current.tempo)
        assertEquals("c3", stack.undoDescription)

        current = stack.undo(current)
        assertEquals(102, current.tempo)
        current = stack.undo(current)
        assertEquals(101, current.tempo)
        assertFalse(stack.canUndo)
    }

    @Test
    fun editGeneratedGp5FixtureAndUndoRestoresOriginal() {
        val bytes = GeneratedFixtures.bytes(GeneratedFixtures.SOLO_GP5)
        val original = ScoreLoader().read(bytes)
        val editor = ScoreEditor(original)

        editor.setCursor(barIndex = 0, beatIndex = 0, string = 1)
        editor.setFret(14)
        editor.toggleVibrato()
        editor.appendBar()

        assertEquals(original.masterBars.size + 1, editor.score.masterBars.size)
        assertEquals(14, editor.score.tracks[0].bars[0].voices[0].beats[0].notes.first { it.string == 1 }.fret)

        while (editor.undo()) {
            // unwind all edits
        }
        assertEquals(original, editor.score)
        assertFalse(editor.canUndo)
    }

    @Test
    fun updateSongMetadataSupportsUndoAndRedo() {
        val original = ScoreEditor.createBlankScore(title = "Old", tempo = 120)
        val editor = ScoreEditor(original)

        editor.updateSongMetadata(
            title = "New Title",
            subtitle = "Unplugged",
            artist = "GuitarCraft",
            album = "Sessions",
            tempo = 152,
        )
        assertEquals("New Title", editor.score.title)
        assertEquals("Unplugged", editor.score.subtitle)
        assertEquals("GuitarCraft", editor.score.artist)
        assertEquals("Sessions", editor.score.album)
        assertEquals(152, editor.score.tempo)

        assertTrue(editor.undo())
        assertEquals(original, editor.score)
        assertTrue(editor.redo())
        assertEquals("New Title", editor.score.title)
        assertEquals(152, editor.score.tempo)
    }

    @Test
    fun trackLifecycleAddDuplicateUpdateDeleteAndUndoRedo() {
        val original = ScoreEditor.createBlankScore(barCount = 2)
        val editor = ScoreEditor(original)

        // Cannot delete last remaining track
        assertFalse(editor.deleteCurrentTrack())

        // Add bass track
        editor.addTrack(
            name = "Bass",
            isPercussion = false,
            strings = listOf(43, 38, 33, 28),
            midiProgram = 33,
        )
        assertEquals(2, editor.score.tracks.size)
        assertEquals(1, editor.cursor.trackIndex)
        assertEquals("Bass", editor.score.tracks[1].name)
        assertEquals(listOf(43, 38, 33, 28), editor.score.tracks[1].strings)
        assertEquals(2, editor.score.tracks[1].bars.size)
        assertEquals(33, editor.score.midiChannels[1].instrument)

        // Put a note on Bass and duplicate it
        editor.setFret(5)
        editor.duplicateCurrentTrack()
        assertEquals(3, editor.score.tracks.size)
        assertEquals(2, editor.cursor.trackIndex)
        assertEquals("Bass (Copy)", editor.score.tracks[2].name)
        assertEquals(5, currentBeat(editor).notes.first { it.string == 1 }.fret)
        assertEquals(33, editor.score.midiChannels[2].instrument)

        // Update duplicated track properties
        editor.updateCurrentTrack(
            name = "Synth Bass",
            capo = 2,
            fretCount = 21,
            colorRgb = 0x112233,
            midiProgram = 38,
        )
        val updated = editor.score.tracks[2]
        assertEquals("Synth Bass", updated.name)
        assertEquals(2, updated.capo)
        assertEquals(21, updated.fretCount)
        assertEquals(0x112233, updated.colorRgb)
        assertEquals(38, editor.score.midiChannels[2].instrument)

        // Delete middle track (index 1) -> remaining tracks re-indexed 0..1
        editor.selectTrack(1)
        assertTrue(editor.deleteCurrentTrack())
        assertEquals(2, editor.score.tracks.size)
        assertEquals(listOf(0, 1), editor.score.tracks.map { it.index })
        assertEquals("Synth Bass", editor.score.tracks[1].name)

        // Unwind all edits back to original
        while (editor.undo()) {
            // unwind
        }
        assertEquals(original, editor.score)
        while (editor.redo()) {
            // redo all
        }
        assertEquals(2, editor.score.tracks.size)
        assertEquals("Synth Bass", editor.score.tracks[1].name)
    }

    @Test
    fun barLifecycleInsertDeleteAndUpdateMasterBarWithUndoRedo() {
        val original = ScoreEditor.createBlankScore(barCount = 2)
        val editor = ScoreEditor(original)

        editor.setCursor(barIndex = 0, beatIndex = 0, string = 1)
        editor.setFret(3)
        editor.setCursor(barIndex = 1, beatIndex = 0, string = 1)
        editor.setFret(7)

        // Insert bar at index 1 (between fret 3 and fret 7)
        editor.insertBarAt(barIndex = 1)
        assertEquals(3, editor.score.masterBars.size)
        assertEquals(listOf(0, 1, 2), editor.score.masterBars.map { it.index })
        assertEquals(listOf(0, 1, 2), editor.score.tracks[0].bars.map { it.masterBarIndex })
        assertEquals(3, editor.score.tracks[0].bars[0].voices[0].beats[0].notes[0].fret)
        assertTrue(editor.score.tracks[0].bars[1].voices[0].beats[0].isRest)
        assertEquals(7, editor.score.tracks[0].bars[2].voices[0].beats[0].notes[0].fret)

        // Update master bar properties on inserted bar
        editor.updateMasterBar(
            barIndex = 1,
            timeSignature = TimeSignature(6, 8),
            keySignature = -2,
            isRepeatStart = true,
            repeatCount = 2,
            alternateEndingMask = 1,
            markerTitle = "Bridge",
            tripletFeel = TripletFeel.EIGHTH,
        )
        val mb1 = editor.score.masterBars[1]
        assertEquals(TimeSignature(6, 8), mb1.timeSignature)
        assertEquals(-2, mb1.keySignature)
        assertTrue(mb1.isRepeatStart)
        assertEquals(2, mb1.repeatCount)
        assertEquals(1, mb1.alternateEndingMask)
        assertEquals("Bridge", mb1.marker?.title)
        assertEquals(TripletFeel.EIGHTH, mb1.tripletFeel)

        // Clear marker
        editor.updateMasterBar(barIndex = 1, clearMarker = true)
        assertNull(editor.score.masterBars[1].marker)

        // Delete bars down to 1, then deleting the last bar returns false
        assertTrue(editor.deleteBarAt(1))
        assertEquals(2, editor.score.masterBars.size)
        assertTrue(editor.deleteBarAt(1))
        assertEquals(1, editor.score.masterBars.size)
        assertFalse(editor.deleteBarAt(0))

        while (editor.undo()) {
            // unwind
        }
        assertEquals(original, editor.score)
    }

    @Test
    fun voiceSelectionLazilyCreatesVoice1AndRestoresOnUndo() {
        val original = ScoreEditor.createBlankScore(barCount = 1)
        val editor = ScoreEditor(original)

        editor.setFret(5)
        assertEquals(1, editor.score.tracks[0].bars[0].voices.size)

        editor.selectVoice(1)
        assertEquals(1, editor.cursor.voiceIndex)
        assertEquals(2, editor.score.tracks[0].bars[0].voices.size)
        assertTrue(currentBeat(editor).isRest)

        editor.setFret(12)
        assertEquals(12, editor.score.tracks[0].bars[0].voices[1].beats[0].notes[0].fret)
        assertEquals(5, editor.score.tracks[0].bars[0].voices[0].beats[0].notes[0].fret)

        editor.selectVoice(0)
        assertEquals(0, editor.cursor.voiceIndex)
        assertEquals(5, currentBeat(editor).notes[0].fret)

        while (editor.undo()) {
            // unwind
        }
        assertEquals(original, editor.score)
        assertEquals(0, editor.cursor.voiceIndex)
    }

    @Test
    fun barCopyPasteCarriesAllVoicesInOneUndoStep() {
        val original = ScoreEditor.createBlankScore(barCount = 2)
        val editor = ScoreEditor(original)
        editor.setFret(5)
        editor.selectVoice(1)
        editor.setFret(12)
        val bar = editor.copyCurrentBar()!!
        assertEquals(2, bar.voices.size)

        editor.setCursor(1, 0, 1)
        val before = editor.score
        editor.pasteBar(bar, targetBarIndex = 1)
        val pasted = editor.score.tracks[0].bars[1]
        assertEquals(5, pasted.voices[0].beats[0].notes[0].fret)
        assertEquals(12, pasted.voices[1].beats[0].notes[0].fret)

        assertTrue(editor.undo())
        assertEquals(before, editor.score)
    }

    @Test
    fun rangeCopyFromVoice1PastesIntoVoice2AndUndoRestores() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 1))
        editor.setFret(7)
        val copied = editor.copySelection()
        assertEquals(1, copied.size)

        assertEquals(1, editor.score.tracks[0].bars[0].voices.size)
        editor.selectVoice(1) // creates V2
        assertEquals(2, editor.score.tracks[0].bars[0].voices.size)
        val v1Before = editor.score.tracks[0].bars[0].voices[0]
        val before = editor.score
        editor.pasteSelection(copied)
        val voices = editor.score.tracks[0].bars[0].voices
        assertEquals(7, voices[1].beats[0].notes[0].fret)
        assertEquals(v1Before, voices[0])

        assertTrue(editor.undo())
        assertEquals(before, editor.score)
    }

    @Test
    fun beatMetadataAndNoteExpressionPresetsWithUndoRedo() {
        val original = ScoreEditor.createBlankScore(barCount = 1)
        val editor = ScoreEditor(original)
        editor.setFret(8)

        editor.setChordName("  Cmaj7  ")
        editor.setBeatText("  Ring out ")
        editor.setBeatDynamic(111)
        editor.setTuplet(Tuplet(5, 4))
        assertEquals("Cmaj7", currentBeat(editor).chordName)
        assertEquals("Ring out", currentBeat(editor).text)
        assertEquals(111, currentBeat(editor).dynamic)
        assertEquals(111, currentBeat(editor).notes[0].dynamic)
        assertEquals(Tuplet(5, 4), currentBeat(editor).tuplet)

        editor.setChordName("   ")
        editor.setBeatText(null)
        editor.setTuplet(null)
        assertNull(currentBeat(editor).chordName)
        assertNull(currentBeat(editor).text)
        assertNull(currentBeat(editor).tuplet)

        for (preset in BendPreset.entries) {
            editor.setNoteBendPreset(preset)
            assertEquals(preset.points, currentBeat(editor).notes[0].effects.bendPoints)
        }
        editor.setNoteBendPreset(BendPreset.FULL)
        assertEquals(BendPreset.FULL.points, currentBeat(editor).notes[0].effects.bendPoints)
        editor.setNoteBendPreset(BendPreset.NONE)
        assertTrue(currentBeat(editor).notes[0].effects.bendPoints.isEmpty())

        editor.setNoteSlide(SlideType.SHIFT)
        assertEquals(setOf(SlideType.SHIFT), currentBeat(editor).notes[0].effects.slideTypes)
        editor.setNoteSlide(null)
        assertTrue(currentBeat(editor).notes[0].effects.slideTypes.isEmpty())

        editor.setNoteHarmonic(HarmonicType.PINCH)
        assertEquals(HarmonicType.PINCH, currentBeat(editor).notes[0].effects.harmonic)
        editor.setNoteHarmonic(null)
        assertNull(currentBeat(editor).notes[0].effects.harmonic)

        editor.toggleStaccato()
        assertTrue(currentBeat(editor).notes[0].effects.staccato)
        editor.toggleAccent()
        assertTrue(currentBeat(editor).notes[0].effects.accent)
        editor.toggleHeavyAccent()
        assertTrue(currentBeat(editor).notes[0].effects.heavyAccent)

        while (editor.undo()) {
            // unwind
        }
        assertEquals(original, editor.score)
        assertTrue(editor.redo())
        assertEquals(8, currentBeat(editor).notes[0].fret)
    }

    @Test
    fun copyPasteBeatAndBarAcrossTracksWithClampingAndUndoRedo() {
        val original = ScoreEditor.createBlankScore(barCount = 2)
        val editor = ScoreEditor(original)

        editor.setCursor(barIndex = 0, beatIndex = 0, string = 1)
        editor.setFret(10)
        editor.setCursor(barIndex = 0, beatIndex = 0, string = 6)
        editor.setFret(12)
        editor.setChordName("Em")

        val copiedBeat = editor.copyCurrentBeat()!!
        val copiedBar = editor.copyCurrentBar()!!

        // Paste beat into bar 1
        editor.setCursor(barIndex = 1, beatIndex = 0, string = 1)
        editor.pasteBeat(copiedBeat)
        assertEquals("Em", currentBeat(editor).chordName)
        assertEquals(listOf(10, 12), currentBeat(editor).notes.map { it.fret })

        // Add a 4-string bass track and paste bar 0 onto it (string 6 note is clamped away)
        editor.addTrack(name = "Bass", strings = listOf(43, 38, 33, 28), midiProgram = 33)
        editor.pasteBar(copiedBar, targetBarIndex = 1)
        val bassBar1Beat0 = editor.score.tracks[1].bars[1].voices[0].beats[0]
        assertEquals(1, bassBar1Beat0.notes.size)
        assertEquals(1, bassBar1Beat0.notes[0].string)
        assertEquals(10, bassBar1Beat0.notes[0].fret)

        while (editor.undo()) {
            // unwind
        }
        assertEquals(original, editor.score)
    }

    @Test
    fun transposeTrackAndScorePreservesPercussionAndFindsNearestValidString() {
        val guitar = Track(
            index = 0,
            name = "Guitar",
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            bars = listOf(
                Bar(
                    masterBarIndex = 0,
                    voices = listOf(
                        Voice(
                            beats = listOf(
                                // String 1 fret 2 (F#4=66) and String 2 fret 0 (B3=59)
                                Beat(
                                    notes = listOf(
                                        com.guitarcraft.model.Note(string = 1, fret = 2),
                                        com.guitarcraft.model.Note(string = 2, fret = 0),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val drums = Track(
            index = 1,
            name = "Drums",
            isPercussion = true,
            strings = listOf(64, 59, 55, 50, 45, 40),
            bars = listOf(
                Bar(
                    masterBarIndex = 0,
                    voices = listOf(
                        Voice(beats = listOf(Beat(notes = listOf(com.guitarcraft.model.Note(string = 1, fret = 36))))),
                    ),
                ),
            ),
        )
        val original = Score(
            title = "TransposeTest",
            masterBars = listOf(MasterBar(index = 0)),
            tracks = listOf(guitar, drums),
        )
        val editor = ScoreEditor(original)

        // Transpose down 2 semitones:
        // String 1 fret 2 -> String 1 fret 0 (valid on same string)
        // String 2 fret 0 (59) -> target 57 -> invalid on string 2, nearest valid is string 3 (55) fret 2
        editor.transposeTrack(-2, trackIndex = 0)
        val transposedNotes = editor.score.tracks[0].bars[0].voices[0].beats[0].notes
        assertEquals(listOf(1 to 0, 3 to 2), transposedNotes.map { it.string to it.fret })

        // Calling transposeTrack on percussion track is a no-op
        editor.transposeTrack(5, trackIndex = 1)
        assertEquals(36, editor.score.tracks[1].bars[0].voices[0].beats[0].notes[0].fret)

        // transposeScore(+3) is a single undoable command and skips percussion
        editor.transposeScore(3)
        val afterScoreTranspose = editor.score.tracks[0].bars[0].voices[0].beats[0].notes
        assertEquals(listOf(1 to 3, 3 to 5), afterScoreTranspose.map { it.string to it.fret })
        assertEquals(36, editor.score.tracks[1].bars[0].voices[0].beats[0].notes[0].fret)

        assertTrue(editor.undo())
        assertEquals(listOf(1 to 0, 3 to 2), editor.score.tracks[0].bars[0].voices[0].beats[0].notes.map { it.string to it.fret })
        assertTrue(editor.undo())
        assertEquals(original, editor.score)
        assertFalse(editor.canUndo)
    }

    @Test
    fun setNoteBendPointsNormalizesClearsAndSupportsUndoRedo() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 1))
        editor.setFret(12)
        val beforeBend = editor.score

        editor.setNoteBendPoints(
            listOf(
                BendPoint(position = 130, value = 450),
                BendPoint(position = -10, value = -5),
                BendPoint(position = 50, value = 100, vibrato = true),
            ),
        )
        val expected = listOf(
            BendPoint(position = 0, value = 0),
            BendPoint(position = 50, value = 100, vibrato = true),
            BendPoint(position = 100, value = 300),
        )
        assertEquals(expected, currentBeat(editor).notes.single().effects.bendPoints)

        editor.setNoteBendPoints(emptyList())
        assertTrue(currentBeat(editor).notes.single().effects.bendPoints.isEmpty())

        assertTrue(editor.undo())
        assertEquals(expected, currentBeat(editor).notes.single().effects.bendPoints)

        assertTrue(editor.undo())
        assertEquals(beforeBend, editor.score)

        assertTrue(editor.redo())
        assertEquals(expected, currentBeat(editor).notes.single().effects.bendPoints)
    }

    @Test
    fun shiftNoteToAdjacentStringPreservesMidiPitchAndSupportsUndoRedo() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 1))
        // String 1 (E4=64) fret 5 -> MIDI 69; String 2 (B3=59) -> fret 10 (59+10=69)
        editor.setCursor(0, 0, 1)
        editor.setFret(5)
        val beforeShift = editor.score

        assertTrue(editor.shiftNoteToAdjacentString(1))
        assertEquals(2, editor.cursor.string)
        val shiftedNote = currentBeat(editor).notes.single()
        assertEquals(2, shiftedNote.string)
        assertEquals(10, shiftedNote.fret)

        // Cannot move out of valid string bounds (from string 1 up, or from string 6 down)
        assertFalse(editor.shiftNoteToAdjacentString(10))
        // Cannot move to string 1 if fret 5 already occupied on string 1:
        editor.setCursor(0, 0, 1)
        editor.setFret(5)
        assertFalse(editor.shiftNoteToAdjacentString(1)) // string 2 already has fret 10

        // Undo restores note to string 1 fret 5
        assertTrue(editor.undo()) // undo setFret(5) on string 1
        assertTrue(editor.undo()) // undo shift to string 2
        assertEquals(beforeShift, editor.score)

        assertTrue(editor.redo())
        assertEquals(2 to 10, currentBeat(editor).notes.single().let { it.string to it.fret })
    }

    @Test
    fun moveCurrentTrackSwapsTracksChannelsAndSupportsUndoRedo() {
        val track0 = Track(
            index = 0,
            name = "Lead",
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            channel = 1,
            bars = listOf(Bar(masterBarIndex = 0, voices = listOf(Voice(beats = listOf(Beat(isRest = true)))))),
        )
        val track1 = Track(
            index = 1,
            name = "Bass",
            isPercussion = false,
            strings = listOf(43, 38, 33, 28),
            channel = 2,
            bars = listOf(Bar(masterBarIndex = 0, voices = listOf(Voice(beats = listOf(Beat(isRest = true)))))),
        )
        val ch0 = MidiChannel(instrument = 30, volume = 100, balance = 64, chorus = 0, reverb = 0, phaser = 0, tremolo = 0)
        val ch1 = MidiChannel(instrument = 34, volume = 90, balance = 64, chorus = 0, reverb = 0, phaser = 0, tremolo = 0)
        val original = Score(
            masterBars = listOf(MasterBar(index = 0)),
            tracks = listOf(track0, track1),
            midiChannels = listOf(ch0, ch1),
        )

        val editor = ScoreEditor(original)
        assertFalse(editor.moveCurrentTrack(-1))
        assertTrue(editor.moveCurrentTrack(1))
        assertEquals(1, editor.cursor.trackIndex)
        assertEquals(listOf("Bass", "Lead"), editor.score.tracks.map { it.name })
        assertEquals(listOf(0, 1), editor.score.tracks.map { it.index })
        assertEquals(listOf(34, 30), editor.score.midiChannels.map { it.instrument })
        assertFalse(editor.moveCurrentTrack(1))

        assertTrue(editor.undo())
        assertEquals(original, editor.score)
        assertTrue(editor.redo())
        assertEquals(listOf("Bass", "Lead"), editor.score.tracks.map { it.name })
    }

    @Test
    fun beatAndNoteEffectTogglesAndTextRecordUndoHistory() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 1))
        editor.setFret(7)
        val baseScore = editor.score

        editor.toggleBeatPickStroke(PickStroke.DOWN)
        assertEquals(PickStroke.DOWN, currentBeat(editor).effects.pickStroke)
        editor.toggleBeatPickStroke(PickStroke.DOWN)
        assertEquals(PickStroke.NONE, currentBeat(editor).effects.pickStroke)

        editor.toggleBeatBrush(BrushDirection.UP)
        assertEquals(BrushDirection.UP, currentBeat(editor).effects.brushDirection)
        editor.toggleBeatArpeggio()
        assertTrue(currentBeat(editor).effects.arpeggio)
        editor.toggleBeatTapping()
        assertTrue(currentBeat(editor).effects.tapping)
        editor.toggleBeatSlap()
        assertTrue(currentBeat(editor).effects.slap)
        editor.toggleBeatPop()
        assertTrue(currentBeat(editor).effects.pop)
        editor.toggleBeatFadeIn()
        assertTrue(currentBeat(editor).effects.fadeIn)

        editor.toggleNoteStaccato()
        assertTrue(currentBeat(editor).notes.single().effects.staccato)
        editor.toggleNoteAccent()
        assertTrue(currentBeat(editor).notes.single().effects.accent)
        editor.toggleNoteHeavyAccent()
        assertTrue(currentBeat(editor).notes.single().effects.heavyAccent)
        editor.toggleNoteTrill()
        assertEquals(9, currentBeat(editor).notes.single().effects.trillFret)
        editor.toggleNoteTrill()
        assertNull(currentBeat(editor).notes.single().effects.trillFret)
        editor.toggleNoteTremoloPicking()
        assertEquals(Duration.SIXTEENTH, currentBeat(editor).notes.single().effects.tremoloPicking)

        editor.setBeatText("Palm mute riff")
        assertEquals("Palm mute riff", currentBeat(editor).text)
        editor.setBeatText("   ")
        assertNull(currentBeat(editor).text)

        // Undo back to baseScore (16 edits above; unwind by exact count because toggle on/off hits an intermediate match)
        var undos = 0
        while (undos < 16 && editor.undo()) {
            undos++
        }
        assertEquals(16, undos)
        assertEquals(baseScore, editor.score)
        assertTrue(editor.redo())
        assertEquals(PickStroke.DOWN, currentBeat(editor).effects.pickStroke)
    }

    @Test
    fun setMidiNoteOnCursorFrettedAndPercussionWithUndoRedo() {
        val guitar = Track(
            index = 0,
            name = "Guitar",
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            bars = listOf(Bar(masterBarIndex = 0, voices = listOf(Voice(beats = listOf(Beat(isRest = true)))))),
        )
        val drums = Track(
            index = 1,
            name = "Drums",
            isPercussion = true,
            strings = listOf(64, 59, 55, 50, 45, 40),
            channel = 10,
            bars = listOf(Bar(masterBarIndex = 0, voices = listOf(Voice(beats = listOf(Beat(isRest = true)))))),
        )
        val editor = ScoreEditor(
            Score(
                masterBars = listOf(MasterBar(index = 0)),
                tracks = listOf(guitar, drums),
            ),
        )

        // On string 2 (59), MIDI 62 fits on current string at fret 3
        editor.setCursor(0, 0, 2)
        editor.setMidiNoteOnCursor(62)
        assertEquals(2, editor.cursor.string)
        assertEquals(listOf(2 to 3), currentBeat(editor).notes.map { it.string to it.fret })

        // MIDI 41 doesn't fit on string 2; picks string 6 (40) fret 1 (smallest fret)
        editor.setMidiNoteOnCursor(41)
        assertEquals(6, editor.cursor.string)
        assertTrue(currentBeat(editor).notes.any { it.string == 6 && it.fret == 1 })

        // Percussion track places MIDI directly as string 1, fret = 36 (bass drum)
        editor.selectTrack(1)
        editor.setMidiNoteOnCursor(36)
        assertEquals(1, editor.cursor.string)
        assertEquals(listOf(1 to 36), currentBeat(editor).notes.map { it.string to it.fret })

        assertTrue(editor.undo())
        assertTrue(currentBeat(editor).isRest)
    }

    private fun drumEditor(lines: Int = 6): ScoreEditor = ScoreEditor(
        Score(
            masterBars = listOf(MasterBar(index = 0)),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Drums",
                    isPercussion = true,
                    strings = List(lines) { 40 },
                    channel = 10,
                    bars = listOf(Bar(masterBarIndex = 0, voices = listOf(Voice(beats = listOf(Beat(isRest = true)))))),
                ),
            ),
        ),
    )

    @Test
    fun drumsStackOnFreeLinesAndPadsToggleThemOff() {
        val editor = drumEditor()
        editor.toggleDrumOnCursor(42)
        editor.toggleDrumOnCursor(36)
        assertEquals(listOf(1 to 42, 2 to 36), currentBeat(editor).notes.map { it.string to it.fret })
        assertEquals(2, editor.cursor.string)

        // entering a drum that is there keeps it; the pad switches it off
        editor.setMidiNoteOnCursor(42)
        assertEquals(listOf(1 to 42, 2 to 36), currentBeat(editor).notes.map { it.string to it.fret })
        editor.toggleDrumOnCursor(42)
        assertEquals(listOf(2 to 36), currentBeat(editor).notes.map { it.string to it.fret })
        editor.toggleDrumOnCursor(36)
        assertTrue(currentBeat(editor).isRest)
        assertTrue(currentBeat(editor).notes.isEmpty())

        // one undo step per switch
        assertTrue(editor.undo())
        assertEquals(listOf(2 to 36), currentBeat(editor).notes.map { it.string to it.fret })
        assertTrue(editor.undo())
        assertEquals(listOf(1 to 42, 2 to 36), currentBeat(editor).notes.map { it.string to it.fret })
    }

    @Test
    fun drumNeverOverwritesWhenEveryLineIsTaken() {
        val editor = drumEditor(lines = 2)
        editor.toggleDrumOnCursor(42)
        editor.toggleDrumOnCursor(38)
        val before = editor.score
        editor.toggleDrumOnCursor(36)
        editor.setMidiNoteOnCursor(49)
        assertEquals(before, editor.score)

        // a track without strings counts as six lines
        val bare = drumEditor(lines = 0)
        (0 until 7).forEach { bare.toggleDrumOnCursor(35 + it) }
        assertEquals(6, currentBeat(bare).notes.size)
    }

    @Test
    fun toggleDrumIsIgnoredOnPitchedTracks() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 1))
        val before = editor.score
        editor.toggleDrumOnCursor(36)
        assertEquals(before, editor.score)
    }

    @Test
    fun completeOrReduceAndArrangeWrappersAreUndoable() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 1))
        val initial = editor.score
        // Blank score bar 0 has 1 quarter rest (960 ticks in 4/4)
        editor.completeOrReduceBarsWithRests()
        assertTrue(ScoreTools.checkBarDurations(editor.score).isEmpty())
        assertEquals(3840L, editor.score.tracks[0].bars[0].voices[0].beats.sumOf { ScoreTools.beatTicks(it) })
        assertTrue(editor.undo())
        assertEquals(initial, editor.score)

        // Add 5 quarter notes in bar 0, then arrange across bars
        editor.setFret(0)
        repeat(4) {
            editor.insertBeatAfter()
            editor.setFret(it + 1)
        }
        val beforeArrange = editor.score
        editor.arrangeCurrentTrackBars()
        assertEquals(2, editor.score.masterBars.size)
        assertTrue(ScoreTools.checkBarDurations(editor.score).isEmpty())
        assertTrue(editor.undo())
        assertEquals(beforeArrange, editor.score)
    }

    @Test
    fun rangeSelectionExtendLeftRightAndClearOnNavigationOrTrackChange() {
        val original = ScoreEditor.createBlankScore(barCount = 3)
        val editor = ScoreEditor(original)
        // Bar 0: 2 beats, Bar 1: 2 beats, Bar 2: 1 beat
        editor.setCursor(0, 0, 1)
        editor.setFret(1)
        editor.insertBeatAfter()
        editor.setFret(2)
        editor.setCursor(1, 0, 1)
        editor.setFret(3)
        editor.insertBeatAfter()
        editor.setFret(4)
        editor.addTrack(name = "Bass", strings = listOf(43, 38, 33, 28), midiProgram = 33)
        editor.selectTrack(0)

        // Start at (0, 1) and extend right across bar boundary to (1, 1)
        editor.setCursor(0, 1, 1)
        assertNull(editor.selection)
        editor.extendSelectionRight()
        assertEquals(BeatPosition(0, 1), editor.selection?.anchor)
        assertEquals(BeatPosition(1, 0), editor.selection?.focus)
        assertEquals(BeatPosition(1, 0), BeatPosition(editor.cursor.barIndex, editor.cursor.beatIndex))

        editor.extendSelectionRight()
        val forwardSel = editor.selection!!
        assertEquals(BeatPosition(0, 1), forwardSel.start)
        assertEquals(BeatPosition(1, 1), forwardSel.end)
        assertFalse(forwardSel.contains(0, 0))
        assertTrue(forwardSel.contains(0, 1))
        assertTrue(forwardSel.contains(1, 0))
        assertTrue(forwardSel.contains(1, 1))
        assertFalse(forwardSel.contains(2, 0))

        // Extend left past anchor -> focus becomes earlier than anchor, start..end flips cleanly
        editor.extendSelectionLeft()
        editor.extendSelectionLeft()
        editor.extendSelectionLeft()
        val backwardSel = editor.selection!!
        assertEquals(BeatPosition(0, 1), backwardSel.anchor)
        assertEquals(BeatPosition(0, 0), backwardSel.focus)
        assertEquals(BeatPosition(0, 0), backwardSel.start)
        assertEquals(BeatPosition(0, 1), backwardSel.end)
        assertTrue(backwardSel.contains(0, 0))
        assertTrue(backwardSel.contains(0, 1))

        // Explicit clearSelection
        editor.clearSelection()
        assertNull(editor.selection)

        // Track change clears selection
        editor.extendSelectionRight()
        assertNotNull(editor.selection)
        editor.selectTrack(1)
        assertNull(editor.selection)

        // Plain navigation and reset clear selection
        editor.extendSelectionRight()
        assertNotNull(editor.selection)
        editor.moveLeft()
        assertNull(editor.selection)

        editor.extendSelectionRight()
        assertNotNull(editor.selection)
        editor.reset(original)
        assertNull(editor.selection)
    }

    @Test
    fun rangeSelectionCopyCutPasteDeleteWithUndoRedo() {
        val original = ScoreEditor.createBlankScore(barCount = 2)
        val editor = ScoreEditor(original)

        // Build Bar 0 with 3 beats (frets 3, 5 dotted eighth, 7 triplet) and Bar 1 with 2 beats (frets 9, 11)
        editor.setCursor(0, 0, 1)
        editor.setFret(3)
        editor.insertBeatAfter()
        editor.setFret(5)
        editor.setDuration(Duration.EIGHTH)
        editor.toggleDot()
        editor.insertBeatAfter()
        editor.setFret(7)
        editor.toggleTriplet()

        editor.setCursor(1, 0, 1)
        editor.setFret(9)
        editor.insertBeatAfter()
        editor.setFret(11)

        val beforeOps = editor.score

        // Select from (0, 1) across to (1, 0) -> 3 beats: frets 5, 7, 9
        editor.setCursor(0, 1, 1)
        editor.extendSelectionRight()
        editor.extendSelectionRight()

        val copied = editor.copySelection()
        assertEquals(listOf(5, 7, 9), copied.map { it.notes.single().fret })
        assertEquals(beforeOps, editor.score)

        // Cut selection -> single undoable command replacing 3 beats with rhythm-preserving rests
        val cut = editor.cutSelection()
        assertEquals(copied, cut)
        assertEquals(3, editor.score.tracks[0].bars[0].voices[0].beats.size)
        val b01 = editor.score.tracks[0].bars[0].voices[0].beats[1]
        val b02 = editor.score.tracks[0].bars[0].voices[0].beats[2]
        val b10 = editor.score.tracks[0].bars[1].voices[0].beats[0]
        assertTrue(b01.isRest && b01.duration == Duration.EIGHTH && b01.isDotted)
        assertTrue(b02.isRest && b02.tuplet == Tuplet(3, 2))
        assertTrue(b10.isRest && b10.duration == Duration.QUARTER)
        // Untouched beats remain intact
        assertEquals(3, editor.score.tracks[0].bars[0].voices[0].beats[0].notes.single().fret)
        assertEquals(11, editor.score.tracks[0].bars[1].voices[0].beats[1].notes.single().fret)

        assertTrue(editor.undo())
        assertEquals(beforeOps, editor.score)
        assertTrue(editor.redo())
        assertTrue(editor.score.tracks[0].bars[0].voices[0].beats[1].isRest)

        // Paste 3 copied beats starting at Bar 1 beat 1 -> overwrites (1, 1) and appends 2 beats to last bar
        editor.setCursor(1, 1, 1)
        editor.pasteSelection(copied)
        val bar1Beats = editor.score.tracks[0].bars[1].voices[0].beats
        assertEquals(4, bar1Beats.size)
        assertTrue(bar1Beats[0].isRest)
        assertEquals(listOf(5, 7, 9), bar1Beats.drop(1).map { it.notes.single().fret })

        assertTrue(editor.undo())
        assertEquals(2, editor.score.tracks[0].bars[1].voices[0].beats.size)
        assertEquals(11, editor.score.tracks[0].bars[1].voices[0].beats[1].notes.single().fret)

        // Restore beforeOps, test deleteSelection on single current beat (no range selection)
        assertTrue(editor.undo())
        assertEquals(beforeOps, editor.score)
        editor.setCursor(0, 0, 1)
        editor.deleteSelection()
        assertTrue(editor.score.tracks[0].bars[0].voices[0].beats[0].isRest)
        assertTrue(editor.undo())
        assertEquals(3, editor.score.tracks[0].bars[0].voices[0].beats[0].notes.single().fret)
    }

    @Test
    fun transposeSelectionClampsFretsAndSupportsUndoRedo() {
        val original = ScoreEditor.createBlankScore(barCount = 2)
        val editor = ScoreEditor(original)

        editor.setCursor(0, 0, 1)
        editor.setFret(2)
        editor.insertBeatAfter()
        editor.setFret(22)
        editor.setCursor(1, 0, 1)
        editor.setFret(5)
        editor.insertBeatAfter()
        editor.setFret(12)

        val beforeTranspose = editor.score

        // Select (0, 1) and (1, 0) -> frets 22 and 5
        editor.setCursor(0, 1, 1)
        editor.extendSelectionRight()

        editor.transposeSelection(4)
        assertEquals(2, editor.score.tracks[0].bars[0].voices[0].beats[0].notes.single().fret)
        assertEquals(24, editor.score.tracks[0].bars[0].voices[0].beats[1].notes.single().fret)
        assertEquals(9, editor.score.tracks[0].bars[1].voices[0].beats[0].notes.single().fret)
        assertEquals(12, editor.score.tracks[0].bars[1].voices[0].beats[1].notes.single().fret)

        // Single beat transpose down when selection == null, clamping at 0
        editor.clearSelection()
        editor.setCursor(0, 0, 1)
        editor.transposeSelection(-5)
        assertEquals(0, editor.score.tracks[0].bars[0].voices[0].beats[0].notes.single().fret)

        assertTrue(editor.undo())
        assertEquals(2, editor.score.tracks[0].bars[0].voices[0].beats[0].notes.single().fret)
        assertTrue(editor.undo())
        assertEquals(beforeTranspose, editor.score)
        assertTrue(editor.redo())
        assertEquals(24, editor.score.tracks[0].bars[0].voices[0].beats[1].notes.single().fret)
    }

    @Test
    fun toggleMasterBarDirectionRecordsUndoHistory() {
        val original = ScoreEditor.createBlankScore(barCount = 2)
        val editor = ScoreEditor(original)

        editor.setCursor(barIndex = 1, beatIndex = 0, string = 1)
        editor.toggleMasterBarDirection(BarDirection.SEGNO)
        editor.toggleMasterBarDirection(BarDirection.TO_CODA)
        assertEquals(setOf(BarDirection.SEGNO, BarDirection.TO_CODA), editor.score.masterBars[1].directions)

        editor.toggleMasterBarDirection(BarDirection.SEGNO)
        assertEquals(setOf(BarDirection.TO_CODA), editor.score.masterBars[1].directions)

        assertTrue(editor.undo())
        assertEquals(setOf(BarDirection.SEGNO, BarDirection.TO_CODA), editor.score.masterBars[1].directions)
        assertTrue(editor.undo())
        assertEquals(setOf(BarDirection.SEGNO), editor.score.masterBars[1].directions)
        assertTrue(editor.undo())
        assertEquals(original, editor.score)
        assertTrue(editor.redo())
        assertEquals(setOf(BarDirection.SEGNO), editor.score.masterBars[1].directions)
    }

    @Test
    fun setBeatAutomationAndTremoloBarSupportUndoRedo() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 1))
        editor.setFret(7)
        val base = editor.score

        val auto = BeatAutomation(tempoBpm = 148, volume = 110, balance = 64)
        editor.setBeatAutomation(auto)
        assertEquals(auto, currentBeat(editor).automation)

        val whammy = listOf(
            BendPoint(position = 120, value = 400),
            BendPoint(position = -10, value = -700),
            BendPoint(position = 50, value = -200, vibrato = true),
        )
        val expectedWhammy = listOf(
            BendPoint(position = 0, value = -600),
            BendPoint(position = 50, value = -200, vibrato = true),
            BendPoint(position = 100, value = 300),
        )
        editor.setBeatTremoloBar(whammy)
        assertEquals(expectedWhammy, currentBeat(editor).effects.tremoloBar)

        editor.setBeatAutomation(null)
        editor.setBeatTremoloBar(emptyList())
        assertNull(currentBeat(editor).automation)
        assertTrue(currentBeat(editor).effects.tremoloBar.isEmpty())

        assertTrue(editor.undo())
        assertEquals(expectedWhammy, currentBeat(editor).effects.tremoloBar)
        assertTrue(editor.undo())
        assertEquals(auto, currentBeat(editor).automation)
        assertTrue(editor.undo())
        assertTrue(currentBeat(editor).effects.tremoloBar.isEmpty())
        assertTrue(editor.undo())
        assertEquals(base, editor.score)
        assertTrue(editor.redo())
        assertEquals(auto, currentBeat(editor).automation)
    }

    @Test
    fun setTupletAcrossSelectionAndSingleBeatWithUndoRedo() {
        val original = ScoreEditor.createBlankScore(barCount = 2)
        val editor = ScoreEditor(original)

        editor.setCursor(0, 0, 1)
        editor.setFret(3)
        editor.insertBeatAfter()
        editor.setFret(5)
        editor.setCursor(1, 0, 1)
        editor.setFret(7)
        val beforeTuplet = editor.score

        // Select (0, 0), (0, 1), and (1, 0) -> apply Tuplet(5, 4) as a single undoable command
        editor.setCursor(0, 0, 1)
        editor.extendSelectionRight()
        editor.extendSelectionRight()
        editor.setTuplet(Tuplet(5, 4))

        assertEquals(Tuplet(5, 4), editor.score.tracks[0].bars[0].voices[0].beats[0].tuplet)
        assertEquals(Tuplet(5, 4), editor.score.tracks[0].bars[0].voices[0].beats[1].tuplet)
        assertEquals(Tuplet(5, 4), editor.score.tracks[0].bars[1].voices[0].beats[0].tuplet)

        // Single undo reverts all 3 beats
        assertTrue(editor.undo())
        assertEquals(beforeTuplet, editor.score)
        assertTrue(editor.redo())
        assertEquals(Tuplet(5, 4), editor.score.tracks[0].bars[1].voices[0].beats[0].tuplet)

        // Clear tuplet on selection
        editor.setTuplet(null)
        assertNull(editor.score.tracks[0].bars[0].voices[0].beats[0].tuplet)
        assertNull(editor.score.tracks[0].bars[0].voices[0].beats[1].tuplet)
        assertNull(editor.score.tracks[0].bars[1].voices[0].beats[0].tuplet)

        // Single-beat Tuplet(7, 4) when selection is cleared
        editor.clearSelection()
        editor.setCursor(0, 1, 1)
        editor.setTuplet(Tuplet(7, 4))
        assertNull(editor.score.tracks[0].bars[0].voices[0].beats[0].tuplet)
        assertEquals(Tuplet(7, 4), editor.score.tracks[0].bars[0].voices[0].beats[1].tuplet)
    }

    @Test
    fun setNoteGraceLeftAndRightFingeringSupportUndoRedoAndEmptyStringNoOp() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 1))

        // No note on string 1 -> safe no-op without pushing undo history
        val grace = GraceNote(fret = 10, duration = Duration.THIRTY_SECOND, onBeat = true, isSlide = true)
        editor.setNoteGrace(grace)
        editor.setNoteLeftFinger(LeftHandFinger.INDEX)
        editor.setNoteRightFinger(RightHandFinger.P)
        assertFalse(editor.canUndo)

        editor.setFret(12)
        val withNote = editor.score

        editor.setNoteGrace(grace)
        assertEquals(grace, currentBeat(editor).notes.single().effects.graceNote)

        editor.setNoteLeftFinger(LeftHandFinger.RING)
        assertEquals(LeftHandFinger.RING, currentBeat(editor).notes.single().effects.leftFinger)

        editor.setNoteRightFinger(RightHandFinger.M)
        assertEquals(RightHandFinger.M, currentBeat(editor).notes.single().effects.rightFinger)

        editor.setNoteGrace(null)
        editor.setNoteLeftFinger(null)
        editor.setNoteRightFinger(null)
        assertNull(currentBeat(editor).notes.single().effects.graceNote)
        assertNull(currentBeat(editor).notes.single().effects.leftFinger)
        assertNull(currentBeat(editor).notes.single().effects.rightFinger)

        assertTrue(editor.undo())
        assertEquals(RightHandFinger.M, currentBeat(editor).notes.single().effects.rightFinger)
        assertTrue(editor.undo())
        assertEquals(LeftHandFinger.RING, currentBeat(editor).notes.single().effects.leftFinger)
        assertTrue(editor.undo())
        assertEquals(grace, currentBeat(editor).notes.single().effects.graceNote)

        assertTrue(editor.undo())
        assertTrue(editor.undo())
        assertTrue(editor.undo())
        assertEquals(withNote, editor.score)

        assertTrue(editor.redo())
        assertEquals(grace, currentBeat(editor).notes.single().effects.graceNote)
    }

    @Test
    fun listSectionsAndJumpToNextPrevSectionNavigateAndClearSelection() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 5))
        assertTrue(editor.listSections().isEmpty())
        assertFalse(editor.jumpToNextSection())
        assertFalse(editor.jumpToPrevSection())

        editor.updateMasterBar(barIndex = 0, markerTitle = "Intro")
        editor.updateMasterBar(barIndex = 2, markerTitle = "Verse")
        editor.updateMasterBar(barIndex = 4, markerTitle = "Solo")
        // Add a second beat in bar 2 to verify jump resets beatIndex to 0
        editor.setCursor(2, 0, 1)
        editor.insertBeatAfter()
        assertEquals(1, editor.cursor.beatIndex)

        val sections = editor.listSections()
        assertEquals(listOf(0 to "Intro", 2 to "Verse", 4 to "Solo"), sections.map { it.first to it.second.title })

        // Jump forward from bar 0 -> bar 2 beat 0, clearing active selection
        editor.setCursor(0, 0, 1)
        editor.setCursor(2, 0, 1)
        editor.extendSelectionRight()
        assertNotNull(editor.selection)
        assertTrue(editor.jumpToNextSection())
        assertNull(editor.selection)
        assertEquals(4, editor.cursor.barIndex)
        assertEquals(0, editor.cursor.beatIndex)

        // No section after bar 4
        assertFalse(editor.jumpToNextSection())

        // Jump backward from bar 4 -> bar 2 beat 0, then -> bar 0 beat 0
        editor.setCursor(4, 0, 1)
        assertTrue(editor.jumpToPrevSection())
        assertEquals(2, editor.cursor.barIndex)
        assertEquals(0, editor.cursor.beatIndex)

        assertTrue(editor.jumpToPrevSection())
        assertEquals(0, editor.cursor.barIndex)
        assertEquals(0, editor.cursor.beatIndex)

        // No section before bar 0
        assertFalse(editor.jumpToPrevSection())
    }

    @Test
    fun extendSelectionToSpansBarsFromAnchorAndFlipsBackward() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 3))
        editor.setCursor(1, 0, 1)
        editor.extendSelectionTo(2, 0)
        assertEquals(BeatPosition(1, 0), editor.selection?.anchor)
        assertEquals(BeatPosition(2, 0), editor.selection?.focus)
        editor.extendSelectionTo(0, 0)
        assertEquals(BeatPosition(1, 0), editor.selection?.anchor)
        assertEquals(BeatPosition(0, 0), editor.selection?.start)
        assertTrue(editor.selection!!.contains(0, 0))
    }

    @Test
    fun shrinkingStringsDropsNotesInOneUndoStepAndKeepsOrder() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(title = "T", tempo = 120, barCount = 1))
        editor.setCursor(0, 0, 6)
        editor.setFret(3)
        editor.insertBeatAfter()
        editor.setCursor(0, 1, 5)
        editor.setFret(4)
        editor.setCursor(0, 1, 1)
        editor.setFret(2)
        val before = editor.score
        editor.updateCurrentTrack(strings = listOf(64, 59, 55, 50)) // 6 -> 4
        val beats = editor.score.tracks[0].bars[0].voices[0].beats
        assertEquals(listOf(64, 59, 55, 50), editor.score.tracks[0].strings)
        assertTrue(beats[0].isRest && beats[0].notes.isEmpty())
        assertEquals(listOf(1), beats[1].notes.map { it.string })
        assertTrue(editor.undo())
        assertEquals(before, editor.score)
        // re-entrant order is stored as given
        editor.updateCurrentTrack(strings = listOf(67, 64, 60, 69))
        assertEquals(listOf(67, 64, 60, 69), editor.score.tracks[0].strings)
    }

    @Test
    fun setCurrentTrackLyricsIsUndoableAndDropsBlankLines() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore())
        val before = editor.score
        editor.setCurrentTrackLyrics(listOf(LyricLine(1, "la-la"), LyricLine(3, "  ")))
        assertEquals(listOf(LyricLine(1, "la-la")), editor.score.tracks[0].lyrics)
        assertTrue(editor.undo())
        assertEquals(before, editor.score)
    }

    @Test
    fun setCurrentTrackFxIsUndoableAndClamped() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore())
        val before = editor.score
        editor.setCurrentTrackFx(com.guitarcraft.model.TrackFx(highDb = 30f, drive = 0.5f))
        assertEquals(12f, editor.score.tracks[0].fx.highDb)
        assertTrue(editor.undo())
        assertEquals(before, editor.score)
    }

    @Test
    fun fourVoicesSelectionEditingUndoRedoAndBarCopyPaste() {
        val original = ScoreEditor.createBlankScore(barCount = 2)
        val editor = ScoreEditor(original)

        editor.setFret(3)
        // Jumping directly from V1 to V3 pads V2 and V3 in one command
        editor.selectVoice(2)
        assertEquals(2, editor.cursor.voiceIndex)
        assertEquals(3, editor.score.tracks[0].bars[0].voices.size)
        assertTrue(editor.score.tracks[0].bars[0].voices[1].beats[0].isRest)
        assertTrue(currentBeat(editor).isRest)
        editor.setFret(7)
        assertEquals(7, editor.score.tracks[0].bars[0].voices[2].beats[0].notes.single().fret)

        // Select V4 and insert a note
        editor.selectVoice(3)
        assertEquals(3, editor.cursor.voiceIndex)
        assertEquals(4, editor.score.tracks[0].bars[0].voices.size)
        editor.setFret(12)
        assertEquals(12, editor.score.tracks[0].bars[0].voices[3].beats[0].notes.single().fret)

        // Verify bar copy/paste preserves all 4 voices
        val copiedBar = editor.copyCurrentBar()!!
        assertEquals(4, copiedBar.voices.size)
        editor.setCursor(barIndex = 1, beatIndex = 0, string = 1)
        val beforePaste = editor.score
        editor.pasteBar(copiedBar, targetBarIndex = 1)
        val pastedBar = editor.score.tracks[0].bars[1]
        assertEquals(4, pastedBar.voices.size)
        assertEquals(3, pastedBar.voices[0].beats[0].notes.single().fret)
        assertTrue(pastedBar.voices[1].beats[0].isRest)
        assertEquals(7, pastedBar.voices[2].beats[0].notes.single().fret)
        assertEquals(12, pastedBar.voices[3].beats[0].notes.single().fret)

        // Undo paste, return cursor to bar 0 (V4), then undo V4 note, V4 creation, V3 note, V3 creation, V1 note
        assertTrue(editor.undo())
        assertEquals(beforePaste, editor.score)
        editor.setCursor(barIndex = 0, beatIndex = 0, string = 1)
        editor.selectVoice(3)
        assertTrue(editor.undo()) // V4 fret 12
        assertTrue(editor.undo()) // Add voice 4
        assertEquals(3, editor.score.tracks[0].bars[0].voices.size)
        assertEquals(2, editor.cursor.voiceIndex)
        assertTrue(editor.undo()) // V3 fret 7
        assertTrue(editor.undo()) // Add voice 3
        assertEquals(1, editor.score.tracks[0].bars[0].voices.size)
        assertEquals(0, editor.cursor.voiceIndex)
        assertTrue(editor.undo()) // V1 fret 3
        assertEquals(original, editor.score)
        assertFalse(editor.canUndo)

        // Redo back through V4 note
        repeat(5) { assertTrue(editor.redo()) }
        assertEquals(4, editor.score.tracks[0].bars[0].voices.size)
        assertEquals(7, editor.score.tracks[0].bars[0].voices[2].beats[0].notes.single().fret)
        assertEquals(12, editor.score.tracks[0].bars[0].voices[3].beats[0].notes.single().fret)
    }
}
