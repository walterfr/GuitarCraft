package com.guitarcraft.fixtures

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.model.*
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Guards the generator itself: fixtures must be musically valid and actually contain the features tests rely on. */
class GeneratedFixturesTest {
    private fun Score.beats() = tracks.flatMap { it.bars }.flatMap { it.voices }.flatMap { it.beats }
    private fun Score.notes() = beats().flatMap { it.notes }

    @Test
    fun everyVoiceFillsItsBarExactly() {
        for (f in GeneratedFixtures.all) {
            val score = ScoreLoader().read(f.bytes)
            for (t in score.tracks) for (bar in t.bars) {
                val ts = score.masterBars[bar.masterBarIndex].timeSignature
                val voice = bar.voices.first()
                val expected = ts.numerator.toDouble() / ts.denominator
                assertTrue(abs(ScoreGenerator.voiceLength(voice.beats) - expected) < 1e-9, "${f.name} ${t.name} bar ${bar.masterBarIndex}")
                // GP5 second voice is either empty or a whole note (only generated in 4/4)
                bar.voices.drop(1).forEach { v -> assertTrue(v.beats.isEmpty() || ScoreGenerator.voiceLength(v.beats) == 1.0) }
            }
        }
    }

    @Test
    fun bandFixturesCarryTheStructureAndFeaturesTheEditorAndRenderersNeed() {
        for (name in listOf("gp3_band.gp3", GeneratedFixtures.BAND_GP4, GeneratedFixtures.BAND_GP5_V500, GeneratedFixtures.BAND_GP5_V510, GeneratedFixtures.BAND_GPX)) {
            val s = ScoreLoader().read(GeneratedFixtures.bytes(name))
            val notes = s.notes()
            val beats = s.beats()
            assertTrue(s.tracks.any { it.isPercussion } && s.tracks.any { !it.isPercussion && it.strings.size == 4 }, "$name percussion + bass")
            assertTrue(s.masterBars.map { it.timeSignature }.toSet().size >= 3, "$name time signature changes")
            assertTrue(s.masterBars.map { it.keySignature }.toSet().size >= 3, "$name key changes")
            assertTrue(s.masterBars.any { it.isRepeatStart } && s.masterBars.any { it.repeatCount > 0 } && s.masterBars.any { it.alternateEndingMask != 0 }, "$name repeats")
            assertTrue(s.masterBars.any { it.marker != null } && s.masterBars.any { it.isDoubleBar }, "$name markers")
            assertEquals(setOf(3, 5, 6, 7, 9, 10, 11, 12, 13), beats.mapNotNull { it.tuplet?.enters }.toSet(), "$name tuplets")
            assertTrue(beats.any { it.isDotted } && beats.any { it.isRest } && beats.any { it.chordName != null } && beats.any { it.text != null }, "$name rhythm/text")
            val e = notes.map { it.effects }
            assertTrue(e.any { it.bendPoints.isNotEmpty() } && e.any { it.slideTypes.isNotEmpty() } && e.any { it.hammerOnPullOff }, "$name bend/slide/hopo")
            assertTrue(notes.any { it.isTied } && notes.any { it.isDead } && notes.any { it.isGhost } && e.any { it.graceNote != null }, "$name tie/dead/ghost/grace")
            assertTrue(e.any { it.accent } && e.any { it.heavyAccent } && e.any { it.letRing }, "$name accents")
            if (!name.endsWith(".gp3")) {
                assertEquals(HarmonicType.entries.toSet(), e.mapNotNull { it.harmonic }.toSet(), "$name harmonics")
                assertEquals(SlideType.entries.toSet(), e.flatMap { it.slideTypes }.toSet(), "$name slide kinds")
                assertTrue(e.any { it.trillFret != null } && e.any { it.tremoloPicking != null } && e.any { it.palmMute } && e.any { it.vibrato } && e.any { it.staccato }, "$name note effects")
            }
            val be = beats.map { it.effects }
            assertTrue(be.any { it.slap } && be.any { it.pop } && be.any { it.tapping } && be.any { it.fadeIn } && be.any { it.vibrato }, "$name beat effects")
            assertTrue(be.any { it.brushDirection == BrushDirection.UP } && be.any { it.brushDirection == BrushDirection.DOWN } && be.any { it.arpeggio }, "$name strokes")
        }
    }

    @Test
    fun gp5FixturesUseBothVoicesAndLyricsAndTripletFeel() {
        val s = ScoreLoader().read(GeneratedFixtures.bytes(GeneratedFixtures.BAND_GP5_V510))
        assertTrue(s.tracks[0].bars.any { it.voices[1].beats.isNotEmpty() })
        assertTrue(s.tracks[0].lyrics.size == 2)
        assertEquals(setOf(TripletFeel.NONE, TripletFeel.EIGHTH, TripletFeel.SIXTEENTH), s.masterBars.map { it.tripletFeel }.toSet())
        assertTrue(s.notes().any { it.effects.graceNote?.onBeat == true })
        assertTrue(s.tracks.any { it.capo > 0 } && s.tracks.any { it.strings.size == 7 })
        assertEquals("Estudo em Mi – ${GeneratedFixtures.BAND_GP5_V510}", s.title, "Windows-1252 en dash survives")
    }
}
