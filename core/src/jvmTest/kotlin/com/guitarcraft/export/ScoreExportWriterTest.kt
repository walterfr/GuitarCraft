package com.guitarcraft.export

import com.guitarcraft.fixtures.GeneratedFixtures
import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.model.Bar
import com.guitarcraft.model.BarDirection
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BeatAutomation
import com.guitarcraft.model.BeatEffects
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.Duration
import com.guitarcraft.model.GraceNote
import com.guitarcraft.model.HarmonicType
import com.guitarcraft.model.LeftHandFinger
import com.guitarcraft.model.LyricLine
import com.guitarcraft.model.Marker
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.NoteEffects
import com.guitarcraft.model.RightHandFinger
import com.guitarcraft.model.Score
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.Tuplet
import com.guitarcraft.model.Voice
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScoreExportWriterTest {
    private fun buildSyntheticScore(barCount: Int): Score {
        val masterBars = (0 until barCount).map { idx ->
            MasterBar(
                index = idx,
                timeSignature = if (idx == 0) TimeSignature(4, 4) else TimeSignature(4, 4),
                keySignature = 1,
                isRepeatStart = idx == 0,
                repeatCount = if (idx == barCount - 1) 2 else 0,
                marker = if (idx == 0) Marker("Intro & Theme", 0x2563EB) else null,
            )
        }
        val bars = (0 until barCount).map { idx ->
            val beats = listOf(
                Beat(
                    duration = Duration.QUARTER,
                    chordName = if (idx % 2 == 0) "Em" else "G",
                    notes = listOf(
                        Note(string = 6, fret = 0),
                        Note(string = 1, fret = 12, effects = NoteEffects(vibrato = true)),
                    ),
                    effects = BeatEffects(vibrato = true),
                ),
                Beat(
                    duration = Duration.EIGHTH,
                    notes = listOf(
                        Note(
                            string = 3,
                            fret = 7,
                            effects = NoteEffects(
                                bendPoints = listOf(BendPoint(0, 0), BendPoint(60, 100)),
                                hammerOnPullOff = true,
                            ),
                        ),
                    ),
                ),
                Beat(
                    duration = Duration.EIGHTH,
                    notes = listOf(
                        Note(string = 3, fret = 9, isTied = true),
                    ),
                ),
                Beat(
                    duration = Duration.QUARTER,
                    tuplet = Tuplet(3, 2),
                    notes = listOf(
                        Note(
                            string = 2,
                            fret = 15,
                            effects = NoteEffects(slideTypes = setOf(SlideType.SHIFT)),
                        ),
                    ),
                ),
                Beat(
                    duration = Duration.QUARTER,
                    isRest = true,
                ),
            )
            Bar(masterBarIndex = idx, voices = listOf(Voice(beats)))
        }
        val track = Track(
            index = 0,
            name = "Lead (Guitar) \\ 1",
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            bars = bars,
        )
        return Score(
            title = "Crafted Etude <No. 1> & Variations",
            artist = "GuitarCraft (Test) — Ensemble",
            tempo = 128,
            masterBars = masterBars,
            tracks = listOf(track),
        )
    }

    @Test
    fun svgWriterProducesWellFormedSvgWithMetadataAndFrets() {
        val score = buildSyntheticScore(barCount = 6)
        val svgBytes = ScoreSvgWriter().write(
            score = score,
            trackIndex = 0,
            includeStandardNotation = true,
            pageSize = ScorePageSize.A4,
        )
        val svg = svgBytes.decodeToString()

        assertTrue(svg.contains("<svg xmlns=\"http://www.w3.org/2000/svg\""))
        assertTrue(svg.trimEnd().endsWith("</svg>"))
        assertTrue(svg.contains("Crafted Etude &lt;No. 1&gt; &amp; Variations"))
        assertTrue(svg.contains("GuitarCraft (Test)"))
        assertTrue(svg.contains(">12</text>"))
        assertTrue(svg.contains(">15</text>"))
        assertTrue(svg.contains("Em"))

        // Verify strict XML well-formedness via standard JAXP DOM parser
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(ByteArrayInputStream(svgBytes))
        assertEquals("svg", doc.documentElement.tagName)
    }

    private fun svgTexts(track: Track): List<String> {
        val score = Score(masterBars = listOf(MasterBar(index = 0)), tracks = listOf(track))
        return Regex("<text [^>]*>([^<]*)</text>").findAll(ScoreSvgWriter().write(score).decodeToString()).map { it.groupValues[1] }.toList()
    }

    @Test
    fun svgShowsLyricsGraceNotesAndFingeringsOnlyWhereTheScoreHasThem() {
        val cues = NoteEffects(graceNote = GraceNote(fret = 17), leftFinger = LeftHandFinger.RING, rightFinger = RightHandFinger.M)
        fun track(effects: NoteEffects, lyrics: List<LyricLine>) = Track(
            index = 0, name = "Guitar", isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            bars = listOf(Bar(0, listOf(Voice(listOf(Beat(notes = listOf(Note(string = 2, fret = 5, effects = effects)))))))),
            lyrics = lyrics,
        )
        val shown = listOf("17", "3", "m", "sol")
        assertTrue(svgTexts(track(cues, listOf(LyricLine(0, "sol")))).containsAll(shown))
        assertTrue(svgTexts(track(NoteEffects(), emptyList())).none { it in shown })
    }

    @Test
    fun svgDrawsDrumsOnAStaffOfTheirOwnWithTheHeadsOfTheKit() {
        fun heads(vararg keys: Int): Int {
            val beat = Beat(notes = keys.mapIndexed { i, key -> Note(string = i + 1, fret = key) })
            val track = Track(index = 0, name = "Kit", isPercussion = true, strings = List(6) { 0 }, bars = listOf(Bar(0, listOf(Voice(listOf(beat))))))
            return Regex("<ellipse").findAll(ScoreSvgWriter().write(Score(masterBars = listOf(MasterBar(index = 0)), tracks = listOf(track))).decodeToString()).count()
        }
        assertEquals(2, heads(36, 38), "kick and snare have oval heads")
        assertEquals(1, heads(36, 42), "a hi-hat has a cross")
    }

    @Test
    fun pdfWriterProducesValidMultiPagePdfWithVerifiedXref() {
        val score = buildSyntheticScore(barCount = 24)
        val pdfBytes = ScorePdfWriter().write(
            score = score,
            trackIndex = 0,
            includeStandardNotation = true,
            pageSize = ScorePageSize.A4,
        )
        val pdfText = pdfBytes.decodeToString(throwOnInvalidSequence = false)

        assertTrue(pdfText.startsWith("%PDF-1.4\n"))
        assertTrue(pdfText.contains("xref\n"))
        assertTrue(pdfText.contains("trailer\n"))
        assertTrue(pdfText.contains("startxref\n"))
        assertTrue(pdfText.trimEnd().endsWith("%%EOF"))

        val pageMatches = Regex("/Type /Page ").findAll(pdfText).count()
        assertTrue(pageMatches > 1, "Expected multi-page PDF (>1 /Type /Page ), got $pageMatches")
        assertTrue(pdfText.contains("(Page 1 / $pageMatches) Tj"))
        assertTrue(pdfText.contains("(Page $pageMatches / $pageMatches) Tj"))

        // Verify escaped parentheses and backslash in track/artist strings
        assertTrue(pdfText.contains("""Lead \(Guitar\) \\ 1"""))
        assertTrue(pdfText.contains("""GuitarCraft \(Test\) - Ensemble"""))

        assertValidPdfXref(pdfBytes)
    }

    @Test
    fun exportsGeneratedGp5AndGp4FixturesToValidSvgAndPdf() {
        val loader = ScoreLoader()
        val svgWriter = ScoreSvgWriter()
        val pdfWriter = ScorePdfWriter()
        val xmlFactory = DocumentBuilderFactory.newInstance()

        for (fixtureName in listOf(GeneratedFixtures.SOLO_GP5, GeneratedFixtures.BAND_GP4)) {
            val score = loader.read(GeneratedFixtures.bytes(fixtureName))

            val svgBytes = svgWriter.write(
                score = score,
                trackIndex = 0,
                includeStandardNotation = true,
                pageSize = ScorePageSize.LETTER,
            )
            val svgText = svgBytes.decodeToString()
            assertTrue(svgText.contains("<svg"), "Expected <svg in $fixtureName")
            assertTrue(svgText.trimEnd().endsWith("</svg>"), "Expected </svg> in $fixtureName")
            val doc = xmlFactory.newDocumentBuilder().parse(ByteArrayInputStream(svgBytes))
            assertEquals("svg", doc.documentElement.tagName)

            val pdfBytes = pdfWriter.write(
                score = score,
                trackIndex = 0,
                includeStandardNotation = true,
                pageSize = ScorePageSize.LETTER,
            )
            val pdfText = pdfBytes.decodeToString(throwOnInvalidSequence = false)
            assertTrue(pdfText.startsWith("%PDF-1.4\n"), "Expected %PDF-1.4 in $fixtureName")
            assertTrue(pdfText.contains("/Type /Page "), "Expected /Type /Page in $fixtureName")
            assertTrue(pdfText.trimEnd().endsWith("%%EOF"), "Expected %%EOF in $fixtureName")
            assertValidPdfXref(pdfBytes)
        }
    }

    private fun assertValidPdfXref(pdfBytes: ByteArray) {
        val text = String(pdfBytes, Charsets.ISO_8859_1)
        val startxrefMatch = Regex("""startxref\r?\n(\d+)\r?\n%%EOF""").find(text)
            ?: error("Missing startxref / %%EOF")
        val xrefOffset = startxrefMatch.groupValues[1].toInt()
        assertTrue(
            text.regionMatches(xrefOffset, "xref", 0, 4),
            "startxref offset $xrefOffset does not point to 'xref'",
        )

        val trailerIdx = text.indexOf("trailer", startIndex = xrefOffset)
        assertTrue(trailerIdx > xrefOffset, "Missing trailer after xref")
        val xrefBlock = text.substring(xrefOffset, trailerIdx)
        val lines = xrefBlock.lines().filter { it.isNotBlank() }
        // lines[0] = "xref", lines[1] = "0 N", lines[2] = free entry "0000000000 65535 f "
        val countTokens = lines[1].trim().split(' ')
        val totalEntries = countTokens[1].toInt()
        assertEquals(totalEntries, lines.size - 2, "xref entry count mismatch")

        for (objId in 1 until totalEntries) {
            val entry = lines[2 + objId]
            val offset = entry.substring(0, 10).toInt()
            val expectedHeader = "$objId 0 obj"
            assertTrue(
                text.regionMatches(offset, expectedHeader, 0, expectedHeader.length),
                "Object $objId xref offset $offset does not match '$expectedHeader'",
            )
        }
    }

    @Test
    fun asciiWriterRendersHeaderTechniquesMarkersDirectionsAndConsistentBarlines() {
        val masterBars = listOf(
            MasterBar(
                index = 0,
                timeSignature = TimeSignature(4, 4),
                isRepeatStart = true,
                marker = Marker("Chorus", 0x2563EB),
                directions = setOf(BarDirection.SEGNO),
            ),
            MasterBar(index = 1, timeSignature = TimeSignature(4, 4)),
            MasterBar(index = 2, timeSignature = TimeSignature(3, 4)),
            MasterBar(
                index = 3,
                timeSignature = TimeSignature(3, 4),
                repeatCount = 2,
                directions = setOf(BarDirection.FINE),
            ),
        )
        val bars = listOf(
            Bar(
                masterBarIndex = 0,
                voices = listOf(
                    Voice(
                        listOf(
                            Beat(
                                duration = Duration.QUARTER,
                                chordName = "Am7",
                                automation = BeatAutomation(tempoBpm = 140),
                                notes = listOf(
                                    Note(
                                        string = 1,
                                        fret = 7,
                                        effects = NoteEffects(
                                            graceNote = GraceNote(fret = 5, isHopo = true),
                                            leftFinger = LeftHandFinger.INDEX,
                                            rightFinger = RightHandFinger.I,
                                        ),
                                    ),
                                    Note(
                                        string = 2,
                                        fret = 7,
                                        effects = NoteEffects(graceNote = GraceNote(fret = 5, isSlide = true)),
                                    ),
                                    Note(
                                        string = 3,
                                        fret = 7,
                                        effects = NoteEffects(graceNote = GraceNote(fret = 5)),
                                    ),
                                ),
                            ),
                            Beat(
                                duration = Duration.EIGHTH,
                                notes = listOf(
                                    Note(string = 4, fret = 0, isDead = true),
                                    Note(string = 5, fret = 5, isGhost = true),
                                    Note(string = 6, fret = 12, effects = NoteEffects(harmonic = HarmonicType.NATURAL)),
                                ),
                            ),
                            Beat(
                                duration = Duration.EIGHTH,
                                notes = listOf(
                                    Note(
                                        string = 3,
                                        fret = 7,
                                        effects = NoteEffects(
                                            bendPoints = listOf(BendPoint(0, 0), BendPoint(60, 100)),
                                            palmMute = true,
                                        ),
                                    ),
                                ),
                            ),
                            Beat(
                                duration = Duration.QUARTER,
                                notes = listOf(
                                    Note(string = 2, fret = 7, effects = NoteEffects(vibrato = true)),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
            Bar(
                masterBarIndex = 1,
                voices = listOf(
                    Voice(
                        listOf(
                            Beat(
                                duration = Duration.EIGHTH,
                                tuplet = Tuplet(3, 2),
                                notes = listOf(Note(string = 3, fret = 7, effects = NoteEffects(hammerOnPullOff = true))),
                            ),
                            Beat(
                                duration = Duration.EIGHTH,
                                tuplet = Tuplet(3, 2),
                                notes = listOf(Note(string = 3, fret = 9, isTied = true)),
                            ),
                            Beat(
                                duration = Duration.EIGHTH,
                                tuplet = Tuplet(3, 2),
                                notes = listOf(Note(string = 3, fret = 7, effects = NoteEffects(slideTypes = setOf(SlideType.SHIFT)))),
                            ),
                            Beat(duration = Duration.QUARTER, isRest = true),
                        ),
                    ),
                ),
            ),
            Bar(
                masterBarIndex = 2,
                voices = listOf(
                    Voice(
                        listOf(
                            Beat(duration = Duration.HALF, notes = listOf(Note(string = 6, fret = 0))),
                            Beat(duration = Duration.QUARTER, isRest = true),
                        ),
                    ),
                ),
            ),
            Bar(
                masterBarIndex = 3,
                voices = listOf(
                    Voice(
                        listOf(
                            Beat(duration = Duration.HALF, isDotted = true, notes = listOf(Note(string = 1, fret = 12))),
                        ),
                    ),
                ),
            ),
        )
        val track = Track(
            index = 0,
            name = "Lead Guitar",
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            capo = 2,
            bars = bars,
        )
        val score = Score(
            title = "Ascii Etude",
            artist = "Test Artist",
            album = "Test Album",
            tempo = 132,
            masterBars = masterBars,
            tracks = listOf(track),
        )

        val bytes = ScoreAsciiWriter().write(score, trackIndex = 0, barsPerLine = 2)
        assertTrue(bytes.isNotEmpty())
        val text = bytes.decodeToString()

        assertTrue(text.contains("Ascii Etude"))
        assertTrue(text.contains("Artist: Test Artist"))
        assertTrue(text.contains("Album: Test Album"))
        assertTrue(text.contains("Track: Lead Guitar"))
        assertTrue(text.contains("Tempo: 132 BPM"))
        assertTrue(text.contains("E A D G B E"))
        assertTrue(text.contains("Capo: 2"))
        assertTrue(text.contains("[Chorus]"))
        assertTrue(text.contains("Segno"))
        assertTrue(text.contains("Fine"))
        assertTrue(text.contains("Am7"))
        assertTrue(text.contains("Q=140"))
        assertTrue(text.contains("P.M."))
        assertTrue(text.contains("(3)"))
        assertTrue(text.contains("1/i"))
        assertTrue(text.contains("||:"))
        assertTrue(text.contains(":||"))
        assertTrue(text.contains("g5h7"))
        assertTrue(text.contains("g5/7"))
        assertTrue(text.contains("g5-7"))
        assertTrue(text.contains("-x-"))
        assertTrue(text.contains("(5)"))
        assertTrue(text.contains("<12>"))
        assertTrue(text.contains("7b"))
        assertTrue(text.contains("7~"))
        assertTrue(text.contains("7h"))
        assertTrue(text.contains("9_"))
        assertTrue(text.contains("7/"))

        val stringRows = text.lines().filter { line ->
            line.startsWith("E4|") || line.startsWith("B3|") || line.startsWith("G3|") ||
                line.startsWith("D3|") || line.startsWith("A2|") || line.startsWith("E2|")
        }
        assertEquals(12, stringRows.size, "Expected 2 chunks x 6 string rows")
        for (chunk in stringRows.chunked(6)) {
            val barCounts = chunk.map { row -> row.count { it == '|' } }.distinct()
            val lengths = chunk.map { it.length }.distinct()
            assertEquals(1, barCounts.size, "Inconsistent barline count across strings: $chunk")
            assertEquals(1, lengths.size, "Inconsistent row length across strings: $chunk")
        }
    }

    @Test
    fun asciiWriterShowsVoiceTwoNotesAndLetsVoiceOneWinASharedString() {
        val voice1 = Voice(
            listOf(
                Beat(duration = Duration.HALF, notes = listOf(Note(6, 0))),
                Beat(duration = Duration.HALF, isRest = true),
            ),
        )
        val voice2 = Voice(
            listOf(
                Beat(duration = Duration.QUARTER, notes = listOf(Note(1, 3), Note(6, 12))),
                Beat(duration = Duration.QUARTER, notes = listOf(Note(1, 5))),
                Beat(duration = Duration.HALF, notes = listOf(Note(6, 9))),
            ),
        )
        val score = Score(
            masterBars = listOf(MasterBar(index = 0)),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Guitar",
                    isPercussion = false,
                    strings = listOf(64, 59, 55, 50, 45, 40),
                    bars = listOf(Bar(masterBarIndex = 0, voices = listOf(voice1, voice2))),
                ),
            ),
        )
        val rows = ScoreAsciiWriter().renderText(score).lines()
        val high = rows.single { it.startsWith("E4|") }
        val low = rows.single { it.startsWith("E2|") }
        assertTrue(high.indexOf('3') in 0 until high.indexOf('5'), high)
        assertTrue(low.indexOf('0') in 0 until low.indexOf('9'), low)
        assertTrue("12" !in low, low)
    }

    @Test
    fun asciiWriterHandlesPercussionAndGeneratedGp5Fixture() {
        val drumScore = Score(
            title = "Drum Groove",
            tempo = 110,
            masterBars = listOf(MasterBar(index = 0), MasterBar(index = 1)),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Drums",
                    isPercussion = true,
                    strings = listOf(0, 0, 0, 0, 0, 0),
                    bars = listOf(
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(
                                    listOf(
                                        Beat(duration = Duration.EIGHTH, notes = listOf(Note(1, 49), Note(6, 36))),
                                        Beat(duration = Duration.EIGHTH, notes = listOf(Note(2, 42))),
                                        Beat(duration = Duration.QUARTER, notes = listOf(Note(2, 42), Note(4, 38))),
                                    ),
                                ),
                            ),
                        ),
                        Bar(
                            masterBarIndex = 1,
                            voices = listOf(Voice(emptyList())),
                        ),
                    ),
                ),
            ),
        )
        val drumText = ScoreAsciiWriter().renderText(drumScore, trackIndex = 0, barsPerLine = 4)
        assertTrue(drumText.contains("Percussion"))
        val drumRows = drumText.lines().filter { line ->
            line.startsWith("CC|") || line.startsWith("HH|") || line.startsWith("HT|") ||
                line.startsWith("SD|") || line.startsWith("LT|") || line.startsWith("BD|")
        }
        assertEquals(6, drumRows.size)
        assertEquals(1, drumRows.map { row -> row.count { it == '|' } }.distinct().size)
        assertEquals(1, drumRows.map { it.length }.distinct().size)

        val gp5Score = ScoreLoader().read(GeneratedFixtures.bytes(GeneratedFixtures.SOLO_GP5))
        val gp5Bytes = ScoreAsciiWriter().write(gp5Score, trackIndex = 0, barsPerLine = 4)
        assertTrue(gp5Bytes.isNotEmpty())
        val gp5Text = gp5Bytes.decodeToString()
        assertTrue(gp5Text.contains("${gp5Score.tempo} BPM"))
        assertTrue(gp5Text.contains("Tuning:"))
        assertTrue(gp5Text.contains("|"))

        val track = gp5Score.tracks.first()
        val expectedStrings = if (track.strings.isNotEmpty()) track.strings.size else 6
        val tabRows = gp5Text.lines().filter { line ->
            val pipeIdx = line.indexOf('|')
            pipeIdx in 1..4 && line.substring(0, pipeIdx).trim().isNotEmpty()
        }
        assertTrue(tabRows.isNotEmpty())
        assertEquals(0, tabRows.size % expectedStrings)
        for (chunk in tabRows.chunked(expectedStrings)) {
            assertEquals(1, chunk.map { row -> row.count { it == '|' } }.distinct().size)
            assertEquals(1, chunk.map { it.length }.distinct().size)
        }
    }
}
