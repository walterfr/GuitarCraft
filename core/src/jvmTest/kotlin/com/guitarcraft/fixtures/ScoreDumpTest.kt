package com.guitarcraft.fixtures

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.gpif.GpifWriter
import com.guitarcraft.io.json.SimpleJsonParser
import com.guitarcraft.io.json.dumpScore
import com.guitarcraft.audio.MidiWriter
import com.guitarcraft.audio.WavAudioRenderer
import com.guitarcraft.export.ScoreAsciiWriter
import com.guitarcraft.export.ScorePageSize
import com.guitarcraft.export.ScorePdfWriter
import com.guitarcraft.export.ScoreSvgWriter
import com.guitarcraft.io.musicxml.MusicXmlWriter
import com.guitarcraft.layout.BeatLayout
import com.guitarcraft.layout.MultirestGrouper
import com.guitarcraft.layout.ScoreLayoutEngine
import com.guitarcraft.model.*
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `fixtures/dumps/` holds what the Rust port must reproduce: the hash of each generated fixture and the score read from it,
 * the scores read from the hand-written files in `fixtures/formats/`, the hashes of each fixture saved as MusicXML and read back,
 * the hash of the score XML of each saved as `.gp`, the notation layout of every fixture and sample, and the hashes of their SVG and PDF pages, text tablature, MIDI and WAV files.
 * Regenerate with `GUITARCRAFT_WRITE_DUMPS=1` set when running `:core:jvmTest`.
 */
class ScoreDumpTest {
    private val dir = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile }.resolve("fixtures/dumps")

    @Test
    fun committedDumpsMatchTheFixtures() {
        val samples = dir.resolveSibling("formats").listFiles()!!.sortedBy { it.name }
        val musicXml = GeneratedFixtures.all.map { it.name to MusicXmlWriter().write(ScoreLoader().read(it.bytes)) }
        val expected = GeneratedFixtures.all.associate { "${it.name}.json" to dumpScore(ScoreLoader().read(it.bytes)) } +
            samples.associate { "${it.name}.json" to dumpScore(ScoreLoader().read(it.readBytes())) } +
            GeneratedFixtures.all.associate { "${it.name}.layout.txt" to dumpLayout(ScoreLoader().read(it.bytes)) } +
            (
                "SVG_SHA256SUMS.txt" to (GeneratedFixtures.all.map { it.name to it.bytes } + samples.map { it.name to it.readBytes() })
                    .sortedBy { it.first }.joinToString("") { (name, bytes) -> svgSums(name, ScoreLoader().read(bytes)) }
            ) +
            (
                "PDF_SHA256SUMS.txt" to (GeneratedFixtures.all.map { it.name to it.bytes } + samples.map { it.name to it.readBytes() })
                    .sortedBy { it.first }.joinToString("") { (name, bytes) -> pdfSums(name, ScoreLoader().read(bytes)) }
            ) +
            (
                "TXT_SHA256SUMS.txt" to (GeneratedFixtures.all.map { it.name to it.bytes } + samples.map { it.name to it.readBytes() })
                    .sortedBy { it.first }.joinToString("") { (name, bytes) -> txtSums(name, ScoreLoader().read(bytes)) }
            ) +
            (
                "MID_SHA256SUMS.txt" to (GeneratedFixtures.all.map { it.name to it.bytes } + samples.map { it.name to it.readBytes() })
                    .sortedBy { it.first }.joinToString("") { (name, bytes) -> "${sha256(MidiWriter().write(ScoreLoader().read(bytes)))}  $name.mid\n" }
            ) +
            (
                "WAV_SHA256SUMS.txt" to (GeneratedFixtures.all.map { it.name to it.bytes } + samples.map { it.name to it.readBytes() })
                    .sortedBy { it.first }.joinToString("") { (name, bytes) -> "${sha256(WavAudioRenderer().render(ScoreLoader().read(bytes)))}  $name.wav\n" }
            ) +
            (
                "GPIF_SHA256SUMS.txt" to (GeneratedFixtures.all.map { it.name to it.bytes } + samples.map { it.name to it.readBytes() })
                    .sortedBy { it.first }.joinToString("") { (name, bytes) -> "${sha256(GpifWriter().write(ScoreLoader().read(bytes)))}  $name.gpif\n" }
            ) +
            samples.associate { "${it.name}.layout.txt" to dumpLayout(ScoreLoader().read(it.readBytes())) } +
            ("SHA256SUMS.txt" to GeneratedFixtures.all.joinToString("") { "${sha256(it.bytes)}  ${it.name}\n" }) +
            (
                "MUSICXML_SHA256SUMS.txt" to musicXml.joinToString("") { (name, xml) ->
                    "${sha256(xml)}  $name.musicxml\n${sha256(dumpScore(ScoreLoader().read(xml)).toByteArray())}  $name.musicxml.json\n"
                }
            )
        if (System.getenv("GUITARCRAFT_WRITE_DUMPS") == "1") expected.forEach { (name, text) -> File(dir, name).writeText(text) }
        for ((name, text) in expected) {
            val actual = File(dir, name).takeIf { it.isFile }?.readText()?.replace("\r\n", "\n")
            // Not assertEquals: a failure would print both dumps.
            check(actual == text) { "fixtures/dumps/$name is stale; rerun with GUITARCRAFT_WRITE_DUMPS=1" }
            if (name.endsWith(".json")) SimpleJsonParser.parse(text)
        }
        assertEquals(expected.keys + "README.md", dir.list()!!.toSet())
    }

    @Test
    fun dumpIsCanonical() {
        val score = Score(
            title = "a\"\\\n\u0001é",
            masterBars = listOf(MasterBar(index = 0, directions = linkedSetOf(BarDirection.SEGNO, BarDirection.CODA), widthScale = 1.5f)),
        )
        assertEquals(
            """{"album":"","artist":"","copyright":"","instructions":"","masterBars":[
{"alternateEndingMask":0,"barline":"NORMAL","directions":["CODA","SEGNO"],"index":0,"isAnacrusis":false,"isDoubleBar":false,"isFreeTime":false,"isRepeatStart":false,"keySignature":0,"marker":null,"repeatCount":0,"timeSignature":{"denominator":4,"numerator":4},"tripletFeel":"NONE","widthScale":1.5000}],"midiChannels":[],"music":"","notices":[],"subtitle":"","tabAuthor":"","tempo":120,"tempoName":"","title":"a\"\\\u000a\u0001é","tracks":[],"words":""}
""",
            dumpScore(score),
        )
    }

    /** Every track laid out at two widths; floats as their IEEE bits in hex, so both apps must compute them exactly alike. */
    private fun dumpLayout(score: Score): String = buildString {
        fun f(v: Float) = "%08x".format(v.toRawBits())
        for (width in listOf(920f, 400f)) for (track in score.tracks) {
            val l = ScoreLayoutEngine(width).layout(score, track)
            append("track ${track.index} width ${f(width)} strings ${l.stringCount} percussion ${l.isPercussion} bass ${l.useBassClef} grand ${l.grandStaff} octave ${l.octaveClef} total ${f(l.totalWidth)}\n")
            for (g in MultirestGrouper.groupEmptyBars(score, track).values) append("multirest ${g.startBarIndex} ${g.count}\n")
            for (sys in l.systems) {
                append("system ${sys.systemIndex} width ${f(sys.width)}\n")
                for (bar in sys.bars) {
                    append("bar ${bar.barIndex} master ${bar.masterBar.index} x ${f(bar.x)} width ${f(bar.width)}")
                    append(" beams"); bar.beamGroups.forEach { append(" ${it.startBeatIndex}-${it.endBeatIndex}/${it.maxBeams}") }
                    append(" tuplets"); bar.tupletSpans.forEach { append(" ${it.startBeatIndex}-${it.endBeatIndex}/${it.enters}") }
                    append('\n')
                    fun beats(beats: List<BeatLayout>) = beats.forEach { b ->
                        append("beat ${b.beatIndex} x ${f(b.xInBar)} width ${f(b.width)} ticks ${b.ticks} notes")
                        b.notes.forEach { append(" ${it.midiPitch}:${it.stavePitch.staffStep}:${it.stavePitch.accidental}:${if (it.onBassStaff) 1 else 0}") }
                        append('\n')
                    }
                    beats(bar.beats)
                    for (v in bar.extraVoices) {
                        append("voice ${v.voiceIndex} beams"); v.beamGroups.forEach { append(" ${it.startBeatIndex}-${it.endBeatIndex}/${it.maxBeams}") }
                        append(" tuplets"); v.tupletSpans.forEach { append(" ${it.startBeatIndex}-${it.endBeatIndex}/${it.enters}") }
                        append('\n')
                        beats(v.beats)
                    }
                }
            }
        }
    }

    /** Every track on A4 with notation, and the first one on Letter as tablature only. */
    private fun svgSums(name: String, score: Score): String = buildString {
        score.tracks.indices.forEach { append("${sha256(ScoreSvgWriter().write(score, it))}  $name.t$it.svg\n") }
        append("${sha256(ScoreSvgWriter().write(score, 0, includeStandardNotation = false, pageSize = ScorePageSize.LETTER))}  $name.tab.svg\n")
    }

    /** The same pages as [svgSums], as PDF. */
    private fun pdfSums(name: String, score: Score): String = buildString {
        score.tracks.indices.forEach { append("${sha256(ScorePdfWriter().write(score, it))}  $name.t$it.pdf\n") }
        append("${sha256(ScorePdfWriter().write(score, 0, includeStandardNotation = false, pageSize = ScorePageSize.LETTER))}  $name.tab.pdf\n")
    }

    /** The text tablature of every track, 4 bars a line, and of the first track one bar a line. */
    private fun txtSums(name: String, score: Score): String = buildString {
        score.tracks.indices.forEach { append("${sha256(ScoreAsciiWriter().write(score, it))}  $name.t$it.txt\n") }
        append("${sha256(ScoreAsciiWriter().write(score, 0, barsPerLine = 1))}  $name.bar.txt\n")
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
