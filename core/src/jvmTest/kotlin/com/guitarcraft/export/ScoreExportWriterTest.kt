package com.guitarcraft.export

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BeatEffects
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.Duration
import com.guitarcraft.model.Marker
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.NoteEffects
import com.guitarcraft.model.Score
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.Tuplet
import com.guitarcraft.model.Voice
import java.io.ByteArrayInputStream
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScoreExportWriterTest {
    private fun resolveFixture(name: String): File {
        val candidates = listOf(
            File("../fixtures/$name"),
            File("fixtures/$name"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Fixture not found: $name (cwd=${File(".").absolutePath})")
    }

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
            artist = "GuitarCRAFT (Test) — Ensemble",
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
        assertTrue(svg.contains("GuitarCRAFT (Test)"))
        assertTrue(svg.contains(">12</text>"))
        assertTrue(svg.contains(">15</text>"))
        assertTrue(svg.contains("Em"))

        // Verify strict XML well-formedness via standard JAXP DOM parser
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(ByteArrayInputStream(svgBytes))
        assertEquals("svg", doc.documentElement.tagName)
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
        assertTrue(pdfText.contains("""GuitarCRAFT \(Test\) - Ensemble"""))

        assertValidPdfXref(pdfBytes)
    }

    @Test
    fun exportsRealGp5AndGp4FixturesToValidSvgAndPdf() {
        val loader = ScoreLoader()
        val svgWriter = ScoreSvgWriter()
        val pdfWriter = ScorePdfWriter()
        val xmlFactory = DocumentBuilderFactory.newInstance()

        for (fixtureName in listOf("In_My_Life_Harpsichord_Solo.gp5", "abba_gimme.gp4")) {
            val score = loader.read(resolveFixture(fixtureName).readBytes())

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
}
