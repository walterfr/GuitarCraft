package com.guitarcraft.io.json

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.BrushDirection
import com.guitarcraft.model.Duration
import com.guitarcraft.model.HarmonicType
import com.guitarcraft.model.PickStroke
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Tuplet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JsonTabReaderTest {

    @Test
    fun simpleJsonParserHandlesEscapesUnicodeNumbersBomAndNesting() {
        val rawJson = "\uFEFF" + """
            {
              "text": "Caf\u00e9 \"rock\" \\ slash\/line\n\t\b\f\r",
              "clef": "\uD834\uDD1E",
              "nums": [-42, 3.1415, 1.5e-3, -2E+4, 0],
              "flags": [true, false, null],
              "nested": { "inner": [ { "k": "v" } ] }
            }
        """.trimIndent()

        val root = SimpleJsonParser.parse(rawJson.encodeToByteArray()).asObject()
        assertNotNull(root)
        assertEquals("Café \"rock\" \\ slash/line\n\t\b\u000C\r", root.field("text")?.asString())
        assertEquals("\uD834\uDD1E", root.field("clef")?.asString())

        val nums = root.field("nums")?.asArray()
        assertNotNull(nums)
        assertEquals(-42, nums[0]?.asInt())
        assertEquals(3.1415, nums[1]?.asDouble())
        assertEquals(0.0015, nums[2]?.asDouble())
        assertEquals(-20000L, nums[3]?.asLong())
        assertEquals(0, nums[4]?.asInt())

        val flags = root.field("flags")?.asArray()
        assertNotNull(flags)
        assertEquals(true, flags[0]?.asBool())
        assertEquals(false, flags[1]?.asBool())
        assertEquals(JsonNull, flags[2])
        assertNull(flags[2]?.asString())

        val innerVal = root.field("nested")
            ?.field("inner")
            ?.asArray()
            ?.get(0)
            ?.field("k")
            ?.asString()
        assertEquals("v", innerVal)
    }

    @Test
    fun simpleJsonParserReportsHelpfulErrorsWithLineAndColumn() {
        val err1 = assertFailsWith<IllegalArgumentException> {
            SimpleJsonParser.parse("{\n  \"a\": 01\n}")
        }
        assertTrue(err1.message.orEmpty().contains("line 2"), "Expected line 2 in: ${err1.message}")

        val err2 = assertFailsWith<IllegalArgumentException> {
            SimpleJsonParser.parse("[1, 2,]")
        }
        assertTrue(err2.message.orEmpty().contains("line 1"), "Expected line 1 in: ${err2.message}")

        val err3 = assertFailsWith<IllegalArgumentException> {
            SimpleJsonParser.parse("{\"a\": 1} extra")
        }
        assertTrue(err3.message.orEmpty().contains("column"), "Expected column info in: ${err3.message}")
    }

    @Test
    fun parsesSingleTrackSongsterrStyleWithZeroBasedStringsTuningReversalAndEffects() {
        val json = """
            {
              "title": "Solo Study",
              "artist": "GuitarCRAFT",
              "tempo": 132,
              "instrument": "Electric Guitar (distortion)",
              "tuning": [40, 45, 50, 55, 59, 64],
              "measures": [
                {
                  "signature": [3, 4],
                  "repeatStart": true,
                  "voices": [
                    {
                      "beats": [
                        {
                          "type": 8,
                          "tuplet": 3,
                          "palmMute": true,
                          "pickStroke": "down",
                          "notes": [
                            { "string": 0, "fret": 12, "harmonic": "natural", "vibrato": true },
                            { "string": 5, "fret": 0, "accent": true }
                          ]
                        },
                        {
                          "type": "quarter",
                          "dots": 1,
                          "letRing": true,
                          "brush": "up",
                          "notes": [
                            {
                              "string": 2,
                              "fret": 7,
                              "hammerOn": true,
                              "slide": "legato",
                              "bend": {
                                "points": [
                                  { "position": 0, "tone": 0 },
                                  { "position": 60, "tone": 100 }
                                ]
                              }
                            }
                          ]
                        }
                      ]
                    }
                  ]
                },
                {
                  "repeat": 2,
                  "alternateEnding": [1, 2],
                  "voices": [
                    {
                      "beats": [
                        {
                          "type": 4,
                          "notes": [
                            { "string": 2, "fret": 9, "tie": true, "ghost": true },
                            { "string": 4, "fret": "x" }
                          ]
                        },
                        {
                          "type": 2,
                          "rest": true
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val score = JsonTabReader().read(json.encodeToByteArray())
        assertEquals("Solo Study", score.title)
        assertEquals("GuitarCRAFT", score.artist)
        assertEquals(132, score.tempo)
        assertEquals(1, score.tracks.size)
        assertEquals(2, score.masterBars.size)
        assertEquals(1, score.midiChannels.size)
        assertEquals(30, score.midiChannels[0].instrument)

        // Low-to-high [40, 45, 50, 55, 59, 64] auto-reversed to high-to-low
        val track = score.tracks[0]
        assertEquals(listOf(64, 59, 55, 50, 45, 40), track.strings)
        assertFalse(track.isPercussion)
        assertEquals(2, track.bars.size)

        // MasterBars: sticky 3/4 signature, repeatStart, repeatCount, alternateEndingMask
        assertEquals(TimeSignature(3, 4), score.masterBars[0].timeSignature)
        assertTrue(score.masterBars[0].isRepeatStart)
        assertEquals(TimeSignature(3, 4), score.masterBars[1].timeSignature)
        assertEquals(2, score.masterBars[1].repeatCount)
        assertEquals(0b11, score.masterBars[1].alternateEndingMask)

        // Bar 0 Beat 0
        val b0 = track.bars[0].voices[0].beats[0]
        assertEquals(Duration.EIGHTH, b0.duration)
        assertEquals(Tuplet(3, 2), b0.tuplet)
        assertEquals(PickStroke.DOWN, b0.effects.pickStroke)
        assertEquals(2, b0.notes.size)
        assertEquals(1, b0.notes[0].string) // 0-based 0 -> 1-based high E
        assertEquals(12, b0.notes[0].fret)
        assertEquals(HarmonicType.NATURAL, b0.notes[0].effects.harmonic)
        assertTrue(b0.notes[0].effects.vibrato)
        assertTrue(b0.notes[0].effects.palmMute)
        assertEquals(6, b0.notes[1].string) // 0-based 5 -> 1-based low E
        assertTrue(b0.notes[1].effects.accent)

        // Bar 0 Beat 1
        val b1 = track.bars[0].voices[0].beats[1]
        assertEquals(Duration.QUARTER, b1.duration)
        assertTrue(b1.isDotted)
        assertEquals(BrushDirection.UP, b1.effects.brushDirection)
        val bendNote = b1.notes[0]
        assertEquals(3, bendNote.string)
        assertTrue(bendNote.effects.hammerOnPullOff)
        assertTrue(bendNote.effects.letRing)
        assertEquals(setOf(SlideType.LEGATO), bendNote.effects.slideTypes)
        assertEquals(listOf(BendPoint(0, 0), BendPoint(60, 100)), bendNote.effects.bendPoints)

        // Bar 1 Beats
        val b2 = track.bars[1].voices[0].beats[0]
        assertTrue(b2.notes[0].isTied)
        assertTrue(b2.notes[0].isGhost)
        assertEquals(5, b2.notes[1].string)
        assertTrue(b2.notes[1].isDead)

        val restBeat = track.bars[1].voices[0].beats[1]
        assertEquals(Duration.HALF, restBeat.duration)
        assertTrue(restBeat.isRest)
    }

    @Test
    fun parsesMultiTrackWrapperWithPercussionNoteNameTuningAndBarPadding() {
        val json = """
            {
              "songName": "Band Jam",
              "author": "Test Band",
              "bpm": 110,
              "tracks": [
                {
                  "name": "Lead Guitar",
                  "program": 29,
                  "tuning": ["E2", "A2", "D3", "G3", "B3", "E4"],
                  "measures": [
                    {
                      "signature": "4/4",
                      "marker": { "text": "Intro" },
                      "beats": [
                        {
                          "type": 4,
                          "chord": "Em",
                          "text": "Let it ring",
                          "velocity": 105,
                          "notes": [{ "string": 6, "fret": 0 }]
                        }
                      ]
                    },
                    {
                      "signature": { "numerator": 7, "denominator": 8 },
                      "tempo": 140,
                      "beats": [
                        {
                          "type": "16th",
                          "notes": [{ "string": 1, "fret": 15, "slide": ["inBelow", "outUp"] }]
                        }
                      ]
                    }
                  ]
                },
                {
                  "name": "Drum Kit",
                  "isPercussion": true,
                  "measures": [
                    {
                      "beats": [
                        {
                          "type": 8,
                          "notes": [{ "string": 1, "fret": 36 }]
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val score = JsonTabReader().read(json.encodeToByteArray())
        assertEquals("Band Jam", score.title)
        assertEquals("Test Band", score.artist)
        assertEquals(110, score.tempo)
        assertEquals(2, score.tracks.size)
        assertEquals(2, score.masterBars.size)
        assertEquals(2, score.midiChannels.size)

        val guitar = score.tracks[0]
        assertEquals("Lead Guitar", guitar.name)
        assertFalse(guitar.isPercussion)
        assertEquals(listOf(64, 59, 55, 50, 45, 40), guitar.strings)
        assertEquals(29, score.midiChannels[0].instrument)

        val beat0 = guitar.bars[0].voices[0].beats[0]
        assertEquals("Em", beat0.chordName)
        assertEquals("Let it ring", beat0.text)
        assertEquals(105, beat0.dynamic)
        assertEquals(6, beat0.notes[0].string)

        val beat1 = guitar.bars[1].voices[0].beats[0]
        assertEquals(Duration.SIXTEENTH, beat1.duration)
        assertEquals(setOf(SlideType.IN_BELOW, SlideType.OUT_UP), beat1.notes[0].effects.slideTypes)

        assertEquals("Intro", score.masterBars[0].marker?.title)
        assertEquals(TimeSignature(4, 4), score.masterBars[0].timeSignature)
        assertEquals(TimeSignature(7, 8), score.masterBars[1].timeSignature)

        // Percussion track padded to 2 bars
        val drums = score.tracks[1]
        assertTrue(drums.isPercussion)
        assertEquals(10, drums.channel)
        assertEquals(0, score.midiChannels[1].instrument)
        assertEquals(2, drums.bars.size)
        assertEquals(36, drums.bars[0].voices[0].beats[0].notes[0].fret)
        assertTrue(drums.bars[1].voices.isEmpty())
    }

    @Test
    fun parsesTopLevelTrackArrayAndTopLevelMeasureArray() {
        val tracksArrayJson = """
            [
              {
                "name": "Bass",
                "instrument": "Picked Bass",
                "tuning": ["E1", "A1", "D2", "G2"],
                "measures": [
                  {
                    "tempo": 96,
                    "beats": [
                      { "duration": 4, "notes": [{ "string": 4, "fret": 3 }] }
                    ]
                  }
                ]
              }
            ]
        """.trimIndent()

        val scoreFromTracks = JsonTabReader().read(tracksArrayJson.encodeToByteArray())
        assertEquals(96, scoreFromTracks.tempo)
        assertEquals(1, scoreFromTracks.tracks.size)
        assertEquals(listOf(43, 38, 33, 28), scoreFromTracks.tracks[0].strings)
        assertEquals(34, scoreFromTracks.midiChannels[0].instrument)
        assertEquals(4, scoreFromTracks.tracks[0].bars[0].voices[0].beats[0].notes[0].string)
        assertEquals(Duration.QUARTER, scoreFromTracks.tracks[0].bars[0].voices[0].beats[0].duration)

        val measuresArrayJson = """
            [
              {
                "signature": [6, 8],
                "beats": [
                  { "duration": -1, "notes": [{ "string": 1, "fret": 5 }] },
                  { "duration": 1, "notes": [{ "string": 1, "fret": 7 }] }
                ]
              }
            ]
        """.trimIndent()

        val scoreFromMeasures = ScoreLoader().read(measuresArrayJson.encodeToByteArray())
        assertEquals(1, scoreFromMeasures.tracks.size)
        assertEquals(1, scoreFromMeasures.masterBars.size)
        assertEquals(TimeSignature(6, 8), scoreFromMeasures.masterBars[0].timeSignature)
        val beats = scoreFromMeasures.tracks[0].bars[0].voices[0].beats
        assertEquals(Duration.HALF, beats[0].duration)
        assertEquals(Duration.EIGHTH, beats[1].duration)

        val scoreViaLoaderFromObject = ScoreLoader().read(tracksArrayJson.encodeToByteArray())
        assertEquals(96, scoreViaLoaderFromObject.tempo)
    }
}
