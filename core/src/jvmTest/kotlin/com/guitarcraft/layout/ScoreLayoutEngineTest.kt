package com.guitarcraft.layout

import com.guitarcraft.fixtures.GeneratedFixtures
import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.LyricLine
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.Tuplet
import com.guitarcraft.model.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScoreLayoutEngineTest {
    @Test
    fun proportionalSpacingFollowsDurationAndDotting() {
        val halfBeat = Beat(duration = Duration.HALF, notes = listOf(Note(1, 0)))
        val dottedQuarterBeat = Beat(duration = Duration.QUARTER, isDotted = true, notes = listOf(Note(1, 0)))
        val quarterBeat = Beat(duration = Duration.QUARTER, notes = listOf(Note(1, 0)))
        val dottedEighthBeat = Beat(duration = Duration.EIGHTH, isDotted = true, notes = listOf(Note(1, 0)))
        val eighthBeat = Beat(duration = Duration.EIGHTH, notes = listOf(Note(1, 0)))

        val bar = Bar(
            masterBarIndex = 0,
            voices = listOf(Voice(listOf(halfBeat, dottedQuarterBeat, quarterBeat, dottedEighthBeat, eighthBeat))),
        )
        val track = Track(
            index = 0,
            name = "Guitar",
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            bars = listOf(bar),
        )
        val score = Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track))
        val layout = ScoreLayoutEngine(maxSystemWidth = 920f).layout(score, track)

        val beats = layout.systems.single().bars.single().beats
        assertEquals(5, beats.size)

        val halfW = beats[0].width
        val dottedQuarterW = beats[1].width
        val quarterW = beats[2].width
        val dottedEighthW = beats[3].width
        val eighthW = beats[4].width

        assertTrue(halfW > quarterW, "Expected half ($halfW) > quarter ($quarterW)")
        assertTrue(quarterW > eighthW, "Expected quarter ($quarterW) > eighth ($eighthW)")
        assertTrue(dottedQuarterW > quarterW, "Expected dotted quarter ($dottedQuarterW) > quarter ($quarterW)")
        assertTrue(dottedEighthW > eighthW, "Expected dotted eighth ($dottedEighthW) > eighth ($eighthW)")
    }

    @Test
    fun beamGroupingRespectsTimeSignatureAndRests() {
        // 4/4: 2 eighths (beat 0), rest + eighth (beat 1 - no beam), eighth + two sixteenths (beat 2)
        val beats44 = listOf(
            Beat(duration = Duration.EIGHTH, notes = listOf(Note(1, 0))),
            Beat(duration = Duration.EIGHTH, notes = listOf(Note(1, 2))),
            Beat(duration = Duration.EIGHTH, isRest = true),
            Beat(duration = Duration.EIGHTH, notes = listOf(Note(1, 3))),
            Beat(duration = Duration.EIGHTH, notes = listOf(Note(1, 5))),
            Beat(duration = Duration.SIXTEENTH, notes = listOf(Note(1, 7))),
            Beat(duration = Duration.SIXTEENTH, notes = listOf(Note(1, 8))),
        )
        val bar44 = Bar(0, listOf(Voice(beats44)))
        val track = Track(0, "Guitar", false, listOf(64, 59, 55, 50, 45, 40), bars = listOf(bar44))
        val score44 = Score(masterBars = listOf(MasterBar(0, TimeSignature(4, 4))), tracks = listOf(track))

        val layout44 = ScoreLayoutEngine().layout(score44, track)
        val groups44 = layout44.systems.single().bars.single().beamGroups
        assertEquals(
            listOf(
                BeamGroup(startBeatIndex = 0, endBeatIndex = 1, maxBeams = 1),
                BeamGroup(startBeatIndex = 4, endBeatIndex = 6, maxBeams = 2),
            ),
            groups44,
        )

        // 6/8 compound meter: 6 eighth notes -> two groups of 3
        val beats68 = List(6) { Beat(duration = Duration.EIGHTH, notes = listOf(Note(1, it))) }
        val bar68 = Bar(0, listOf(Voice(beats68)))
        val track68 = track.copy(bars = listOf(bar68))
        val score68 = Score(masterBars = listOf(MasterBar(0, TimeSignature(6, 8))), tracks = listOf(track68))

        val layout68 = ScoreLayoutEngine().layout(score68, track68)
        val groups68 = layout68.systems.single().bars.single().beamGroups
        assertEquals(
            listOf(
                BeamGroup(startBeatIndex = 0, endBeatIndex = 2, maxBeams = 1),
                BeamGroup(startBeatIndex = 3, endBeatIndex = 5, maxBeams = 1),
            ),
            groups68,
        )
    }

    @Test
    fun tupletSpansGroupConsecutiveTuplets() {
        val triplet = Tuplet(3, 2)
        val beats = listOf(
            Beat(duration = Duration.EIGHTH, tuplet = triplet, notes = listOf(Note(1, 0))),
            Beat(duration = Duration.EIGHTH, tuplet = triplet, notes = listOf(Note(1, 2))),
            Beat(duration = Duration.EIGHTH, tuplet = triplet, notes = listOf(Note(1, 3))),
            Beat(duration = Duration.QUARTER, notes = listOf(Note(1, 5))),
            Beat(duration = Duration.EIGHTH, tuplet = triplet, notes = listOf(Note(1, 7))),
            Beat(duration = Duration.EIGHTH, tuplet = triplet, notes = listOf(Note(1, 5))),
            Beat(duration = Duration.EIGHTH, tuplet = triplet, notes = listOf(Note(1, 3))),
        )
        val bar = Bar(0, listOf(Voice(beats)))
        val track = Track(0, "Guitar", false, listOf(64, 59, 55, 50, 45, 40), bars = listOf(bar))
        val score = Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track))

        val layout = ScoreLayoutEngine().layout(score, track)
        val tuplets = layout.systems.single().bars.single().tupletSpans
        assertEquals(
            listOf(
                TupletSpan(startBeatIndex = 0, endBeatIndex = 2, enters = 3),
                TupletSpan(startBeatIndex = 4, endBeatIndex = 6, enters = 3),
            ),
            tuplets,
        )
    }

    @Test
    fun systemWrappingPacksAndJustifiesBars() {
        val quarterBar = List(4) { Beat(duration = Duration.QUARTER, notes = listOf(Note(1, it))) }
        val bars = List(10) { idx -> Bar(idx, listOf(Voice(quarterBar))) }
        val masterBars = List(10) { idx -> MasterBar(idx) }
        val track = Track(0, "Guitar", false, listOf(64, 59, 55, 50, 45, 40), bars = bars)
        val score = Score(masterBars = masterBars, tracks = listOf(track))

        val maxSysW = 600f
        val layout = ScoreLayoutEngine(maxSystemWidth = maxSysW).layout(score, track)
        assertTrue(layout.systems.size >= 3, "Expected >= 3 systems for 10 bars at maxSystemWidth=$maxSysW")

        for (sysIdx in 0 until layout.systems.lastIndex) {
            val sys = layout.systems[sysIdx]
            assertTrue(kotlin.math.abs(sys.width - maxSysW) < 0.5f, "System $sysIdx should justify to $maxSysW, got ${sys.width}")
            var expectedX = 0f
            for (bar in sys.bars) {
                assertTrue(kotlin.math.abs(bar.x - expectedX) < 0.01f)
                expectedX += bar.width
            }
        }
        assertEquals(10, layout.systems.sumOf { it.bars.size })
    }

    @Test
    fun midiToStaffStepMappingForTrebleAndBassClef() {
        // Treble clef: middle line B4 (MIDI 71) == 0
        assertEquals(StavePitch(0, 0), ScoreLayoutEngine.midiToStavePitch(71, useBassClef = false))
        assertEquals(StavePitch(-4, 0), ScoreLayoutEngine.midiToStavePitch(64, useBassClef = false)) // E4 bottom line
        assertEquals(StavePitch(4, 0), ScoreLayoutEngine.midiToStavePitch(77, useBassClef = false))  // F5 top line
        assertEquals(StavePitch(-6, 0), ScoreLayoutEngine.midiToStavePitch(60, useBassClef = false)) // C4 ledger below
        assertEquals(StavePitch(-6, 1), ScoreLayoutEngine.midiToStavePitch(61, useBassClef = false, preferFlats = false)) // C#4
        assertEquals(StavePitch(-5, -1), ScoreLayoutEngine.midiToStavePitch(61, useBassClef = false, preferFlats = true)) // Db4

        // Bass clef: middle line D3 (MIDI 50) == 0
        assertEquals(StavePitch(0, 0), ScoreLayoutEngine.midiToStavePitch(50, useBassClef = true))
        assertEquals(StavePitch(-4, 0), ScoreLayoutEngine.midiToStavePitch(43, useBassClef = true)) // G2 bottom line
        assertEquals(StavePitch(4, 0), ScoreLayoutEngine.midiToStavePitch(57, useBassClef = true))  // A3 top line
        assertEquals(StavePitch(6, 0), ScoreLayoutEngine.midiToStavePitch(60, useBassClef = true))  // C4 ledger above

        // Track clef detection & capo/fret MIDI calculation
        val guitar = Track(0, "Guitar", false, listOf(64, 59, 55, 50, 45, 40), capo = 2)
        val bass = Track(1, "Bass", false, listOf(43, 38, 33, 28))
        val guitarScore = Score(
            masterBars = listOf(MasterBar(0)),
            tracks = listOf(
                guitar.copy(bars = listOf(Bar(0, listOf(Voice(listOf(Beat(notes = listOf(Note(1, 3))))))))),
                bass.copy(bars = listOf(Bar(0, listOf(Voice(listOf(Beat(notes = listOf(Note(4, 0))))))))),
            ),
        )
        val engine = ScoreLayoutEngine()
        val guitarLayout = engine.layout(guitarScore, guitarScore.tracks[0])
        val bassLayout = engine.layout(guitarScore, guitarScore.tracks[1])

        assertFalse(guitarLayout.useBassClef)
        assertTrue(bassLayout.useBassClef)
        val dropD = listOf(64, 59, 55, 50, 45, 38)
        val eightStrings = listOf(64, 59, 55, 50, 45, 40, 35, 30)
        val fiveStringBass = listOf(43, 38, 33, 28, 23)
        assertEquals(listOf(false, false, true), listOf(dropD, eightStrings, fiveStringBass).map { Track(0, "", false, it).useBassClef })
        // High E (64) + capo 2 + fret 3 = 69 (A4)
        assertEquals(69, guitarLayout.systems.single().bars.single().beats.single().notes.single().midiPitch)
        // Bass E1 open (28)
        assertEquals(28, bassLayout.systems.single().bars.single().beats.single().notes.single().midiPitch)
    }

    @Test
    fun manualBarWidthScaleWidensOnlyThatBar() {
        fun bar(i: Int) = Bar(i, listOf(Voice(List(4) { Beat(duration = Duration.QUARTER, notes = listOf(Note(1, 0))) })))
        val track = Track(0, "Guitar", false, listOf(64, 59, 55, 50, 45, 40), bars = List(3) { bar(it) })
        fun widths(scale: Float): List<Float> {
            val score = Score(
                masterBars = List(3) { MasterBar(it, widthScale = if (it == 1) scale else 1f) },
                tracks = listOf(track),
            )
            // wide system: no justification, widths are the natural ones
            return ScoreLayoutEngine(maxSystemWidth = 5000f).layout(score, track).systems.flatMap { it.bars }.map { it.width }
        }
        val base = widths(1f)
        val wide = widths(2f)
        assertTrue(wide[1] > base[1], "scaled bar must be wider")
        assertEquals(base[0], wide[0])
        assertEquals(base[2], wide[2])
        assertTrue(widths(0.5f)[1] < base[1], "scale below 1 must narrow the bar")
        // default scale leaves layout identical to a score without any scale set
        val plain = Score(masterBars = List(3) { MasterBar(it) }, tracks = listOf(track))
        assertEquals(base, ScoreLayoutEngine(maxSystemWidth = 5000f).layout(plain, track).systems.flatMap { it.bars }.map { it.width })
    }

    @Test
    fun manualBarWidthScalePushesBarsToNextSystem() {
        fun bar(i: Int) = Bar(i, listOf(Voice(List(4) { Beat(duration = Duration.QUARTER, notes = listOf(Note(1, 0))) })))
        val track = Track(0, "Guitar", false, listOf(64, 59, 55, 50, 45, 40), bars = List(4) { bar(it) })
        fun systems(scale: Float) = ScoreLayoutEngine(maxSystemWidth = 920f).layout(
            Score(masterBars = List(4) { MasterBar(it, widthScale = scale) }, tracks = listOf(track)), track,
        ).systems.size
        assertTrue(systems(3f) > systems(1f))
    }

    @Test
    fun laysOutGeneratedFixturesWithValidCoordinates() {
        val loader = ScoreLoader()
        val engine = ScoreLayoutEngine(maxSystemWidth = 920f)
        val fixtures = listOf(
            GeneratedFixtures.SOLO_GP5,
            GeneratedFixtures.BAND_GP5_V500,
            GeneratedFixtures.BAND_GPX,
        )

        for (fixture in fixtures) {
            val score = loader.read(GeneratedFixtures.bytes(fixture))
            assertTrue(score.tracks.isNotEmpty(), "Expected tracks in $fixture")
            for (track in score.tracks) {
                val layout = engine.layout(score, track)
                assertTrue(layout.systems.isNotEmpty(), "Expected non-empty systems for $fixture / ${track.name}")
                assertTrue(layout.totalWidth.isFinite() && layout.totalWidth > 0f, "Invalid totalWidth for $fixture")

                val allBars = layout.systems.flatMap { it.bars }
                assertEquals(track.bars.size, allBars.size, "Bar count mismatch for $fixture / ${track.name}")

                for (sys in layout.systems) {
                    assertTrue(sys.width.isFinite() && sys.width > 0f)
                    assertTrue(sys.bars.isNotEmpty())
                    for (bar in sys.bars) {
                        assertTrue(bar.x.isFinite() && bar.x >= 0f)
                        assertTrue(bar.width.isFinite() && bar.width > 0f)
                        for (beat in bar.beats) {
                            assertTrue(beat.xInBar.isFinite() && beat.xInBar >= 0f)
                            assertTrue(beat.width.isFinite() && beat.width > 0f)
                            assertTrue(beat.ticks > 0)
                        }
                    }
                }
            }

            if (fixture == GeneratedFixtures.BAND_GPX) {
                val bassTrack = score.tracks.first { it.name == "Bass" }
                val bassLayout = engine.layout(score, bassTrack)
                assertTrue(bassLayout.useBassClef, "Expected bass clef for Californication Bass track")
            }
        }
    }

    @Test
    fun crowdedSyllablesStandApartWithinABarAndAcrossBarlines() {
        val words = "Through strength and wander strange ly through crowd ed thought less dream while hound thought less".split(" ")
        val eighths = Voice(List(8) { Beat(duration = Duration.EIGHTH, notes = listOf(Note(string = 1, fret = 1))) })
        val track = Track(index = 0, name = "Guitar", isPercussion = false, strings = listOf(64, 59, 55, 50, 45, 40), bars = listOf(Bar(0, listOf(eighths)), Bar(1, listOf(eighths))))
        fun starts(track: Track) = ScoreLayoutEngine().layout(Score(masterBars = List(2) { MasterBar(index = it) }, tracks = listOf(track)), track)
            .systems.flatMap { it.bars }.flatMap { bar -> bar.beats.map { bar.x + it.xInBar } }
        val sung = starts(track.copy(lyrics = listOf(LyricLine(0, words.joinToString(" ")))))
        // The size of the screen, the largest there is.
        fun clear(starts: List<Float>, i: Int) = starts[i + 1] < starts[i] || starts[i] + estimateTextWidth(words[i], 10f) < starts[i + 1]
        assertTrue((0 until 15).all { clear(sung, it) }, "$sung")
        assertFalse((0 until 15).all { clear(starts(track), it) }, "without the words the beats are nearer")
    }
}
