package com.guitarcraft.io

import com.guitarcraft.audio.ScoreSequencer
import com.guitarcraft.io.gp4.Gp3Gp4Reader
import com.guitarcraft.io.gp5.Gp5Reader
import com.guitarcraft.layout.ScoreLayoutEngine
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class CorpusStressTest {
    private val corpusDir: File? = System.getenv("GUITARCRAFT_CORPUS_DIR")
        ?.takeIf { it.isNotBlank() }
        ?.let(::File)

    private data class FailureRecord(
        val ext: String,
        val fileName: String,
        val relativePath: String,
        val versionHeader: String,
        val stage: String,
        val causeBucket: String,
        val detail: String,
    )

    @Test
    fun stressTestCorpusAcrossFormats() {
        val dir = corpusDir
        if (dir == null || !dir.exists() || !dir.isDirectory) {
            println("SKIP CorpusStressTest: set GUITARCRAFT_CORPUS_DIR to run batch corpus stress test")
            return
        }

        val allFiles = dir.walkTopDown()
            .filter { it.isFile }
            .sortedBy { it.invariantSeparatorsPath.lowercase() }
            .toList()

        val byExt = linkedMapOf(
            "gp5" to allFiles.filter { it.extension.lowercase() == "gp5" },
            "gpx" to allFiles.filter { it.extension.lowercase() == "gpx" },
            "gp4" to allFiles.filter { it.extension.lowercase() == "gp4" }.take(200),
            "gp3" to allFiles.filter { it.extension.lowercase() == "gp3" }.take(200),
        )

        val loader = ScoreLoader()
        val layoutEngine = ScoreLayoutEngine()
        val sequencer = ScoreSequencer()
        val gp34Reader = Gp3Gp4Reader()
        val gp5Reader = Gp5Reader()

        val passRates = mutableMapOf<String, Double>()
        val nonZeroEofCounts = mutableMapOf<String, Int>()
        val nonZeroEofSamples = mutableListOf<String>()

        for ((ext, files) in byExt) {
            if (files.isEmpty()) {
                println("Format .$ext: 0 files found (skipping)")
                continue
            }

            var passed = 0
            var failed = 0
            var nonZeroEof = 0
            val failures = mutableListOf<FailureRecord>()

            for (file in files) {
                val bytes = file.readBytes()
                val versionHeader = extractVersionHeader(bytes)
                var stage = "read"
                try {
                    val score = loader.read(bytes)
                    stage = "layout"
                    if (score.tracks.isNotEmpty()) {
                        layoutEngine.layout(score, score.tracks.first())
                    }
                    stage = "sequence"
                    sequencer.sequence(score)

                    val rem = when {
                        versionHeader.startsWith("FICHIER GUITAR PRO v3.") ||
                            versionHeader.startsWith("FICHIER GUITAR PRO v4.") ->
                            gp34Reader.readWithDiagnostics(bytes).remainingBytes
                        versionHeader.startsWith("FICHIER GUITAR PRO v5.") ->
                            gp5Reader.readWithDiagnostics(bytes).remainingBytes
                        else -> 0
                    }
                    if (rem != 0) {
                        nonZeroEof++
                        if (nonZeroEofSamples.size < 15) {
                            nonZeroEofSamples.add(".$ext ${file.name} [$versionHeader] remaining=$rem")
                        }
                    }
                    passed++
                } catch (t: Throwable) {
                    failed++
                    val rawMsg = "${t::class.simpleName}: ${t.message ?: ""}"
                    val bucket = "$stage | $versionHeader | ${normalizeMessage(rawMsg)}"
                    failures.add(
                        FailureRecord(
                            ext = ext,
                            fileName = file.name,
                            relativePath = file.relativeTo(corpusDir).invariantSeparatorsPath,
                            versionHeader = versionHeader,
                            stage = stage,
                            causeBucket = bucket,
                            detail = rawMsg,
                        ),
                    )
                }
            }

            val total = files.size
            val rate = passed.toDouble() / total
            passRates[ext] = rate
            nonZeroEofCounts[ext] = nonZeroEof

            println(
                "Format .$ext: total=$total passed=$passed failed=$failed " +
                    "passRate=${"%.2f".format(rate * 100)}% nonZeroEof=$nonZeroEof",
            )

            if (failures.isNotEmpty()) {
                val grouped = failures.groupBy { it.causeBucket }
                    .entries
                    .sortedByDescending { it.value.size }
                for ((bucket, items) in grouped) {
                    println("  BUCKET [${items.size}]: $bucket")
                    items.take(5).forEach { item ->
                        println("    - ${item.relativePath} :: ${item.detail}")
                    }
                }
            }
        }

        if (nonZeroEofSamples.isNotEmpty()) {
            println("Non-zero EOF samples:")
            nonZeroEofSamples.forEach { println("  * $it") }
        }

        for ((ext, rate) in passRates) {
            assertTrue(
                rate >= 0.95,
                "Expected passRate >= 0.95 for .$ext, got ${"%.4f".format(rate)}",
            )
        }
    }

    private fun extractVersionHeader(bytes: ByteArray): String {
        if (bytes.size < 4) return "<too-small:${bytes.size}>"
        if (bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() && bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) {
            return "ZIP(PK)"
        }
        val magic4 = String(bytes, 0, 4, Charsets.ISO_8859_1)
        if (magic4 == "BCFZ" || magic4 == "BCFS") return magic4
        val len = bytes[0].toInt() and 0xFF
        if (len in 1..30 && bytes.size > len) {
            val s = buildString(len) {
                for (i in 1..len) {
                    val c = bytes[i].toInt() and 0xFF
                    append(if (c in 32..126) c.toChar() else '?')
                }
            }
            return s
        }
        val hex = bytes.take(8).joinToString(" ") { "%02x".format(it.toInt() and 0xFF) }
        return "MAGIC($hex)"
    }

    private fun normalizeMessage(msg: String): String =
        msg
            .replace(Regex("offset=\\d+ \\(0x[0-9a-fA-F]+\\), needed=\\d+, size=\\d+"), "offset=..., needed=..., size=...")
            .replace(Regex("0x[0-9a-fA-F]+"), "0x...")
            .replace(Regex("Requested array size exceeds VM limit|Java heap space"), "OOM/BogusSize")
            .take(140)
}
