package com.guitarcraft.io

import com.guitarcraft.io.gp4.Gp3Gp4Reader
import com.guitarcraft.io.gp5.Gp5Reader
import com.guitarcraft.io.gp7.Gp7Reader
import com.guitarcraft.io.gp7.readZipEntry
import com.guitarcraft.io.gpif.GpifReader
import com.guitarcraft.io.gpx.GpxReader
import com.guitarcraft.io.json.JsonTabReader
import com.guitarcraft.io.musicxml.MusicXmlReader
import com.guitarcraft.model.Score

/** A score read from a file, with the number of notes in the file that it does not hold. */
data class LoadedScore(val score: Score, val notesLeftOut: Int = 0)

/**
 * Unified clean-room score loader detecting format from file magic bytes or text prefix.
 */
class ScoreLoader {
    fun read(bytes: ByteArray): Score = readCounted(bytes).score

    fun readCounted(bytes: ByteArray): LoadedScore {
        require(bytes.size >= 4) { "File too small (${bytes.size} bytes)" }

        // .gp (GP7/GP8) or .mxl (compressed MusicXML): ZIP local file header PK\x03\x04
        if (bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()
        ) {
            if (readZipEntry(bytes, "Content/score.gpif") != null || readZipEntry(bytes, "score.gpif") != null) {
                return Gp7Reader().readCounted(bytes)
            }
            if (readZipEntry(bytes, "META-INF/container.xml") != null ||
                readZipEntry(bytes, "score.xml") != null ||
                readZipEntry(bytes, "musicxml.xml") != null
            ) {
                return MusicXmlReader().readMxlCounted(bytes)
            }
            return Gp7Reader().readCounted(bytes)
        }

        // .gpx (GP6): BCFZ or BCFS
        if (GpxReader.hasMagic(bytes, "BCFZ") || GpxReader.hasMagic(bytes, "BCFS")) {
            return GpxReader().readWithDiagnostics(bytes).let { LoadedScore(it.score, it.notesLeftOut) }
        }

        // .gp3 / .gp4 / .gp5: byte-length prefixed header "FICHIER GUITAR PRO v..."
        val headerLen = bytes[0].toInt() and 0xFF
        if (headerLen in 20..30 && bytes.size > headerLen) {
            val header = buildString(headerLen) {
                for (i in 1..headerLen) append((bytes[i].toInt() and 0xFF).toChar())
            }
            return when {
                header.startsWith("FICHIER GUITAR PRO v5.") -> LoadedScore(Gp5Reader().read(bytes))
                header.startsWith("FICHIER GUITAR PRO v3.") ||
                    header.startsWith("FICHIER GUITAR PRO v4.") -> LoadedScore(Gp3Gp4Reader().read(bytes))
                else -> throw IllegalArgumentException("Unsupported Guitar Pro version header: '$header'")
            }
        }

        // Text formats (.musicxml/.xml, uncompressed .gpif, or .json)
        val startOffset = skipUtf8BomAndWhitespace(bytes)
        if (startOffset < bytes.size) {
            val firstByte = bytes[startOffset].toInt() and 0xFF
            when (firstByte.toChar()) {
                '{' , '[' -> return JsonTabReader().readCounted(bytes)
                '<' -> {
                    val sample = bytes.decodeToString(
                        startIndex = startOffset,
                        endIndex = minOf(bytes.size, startOffset + 4096),
                    )
                    val rootStart = findXmlRootStart(sample)
                    if (sample.startsWith("<score-partwise", ignoreCase = true, startIndex = rootStart)) {
                        return MusicXmlReader().readCounted(bytes)
                    }
                    if (sample.startsWith("<GPIF", ignoreCase = true, startIndex = rootStart)) {
                        return GpifReader().readWithDiagnostics(bytes).let { LoadedScore(it.score, it.notesLeftOut) }
                    }
                }
            }
        }

        val hexMagic = bytes.take(4).joinToString(" ") { b ->
            (b.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
        throw IllegalArgumentException("Unsupported score format (magic: $hexMagic)")
    }

    private fun skipUtf8BomAndWhitespace(bytes: ByteArray): Int {
        var i = if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            3
        } else {
            0
        }
        while (i < bytes.size) {
            val c = bytes[i].toInt() and 0xFF
            if (c == 0x20 || c == 0x09 || c == 0x0A || c == 0x0D) i++ else break
        }
        return i
    }

    private fun findXmlRootStart(sample: String): Int {
        var i = 0
        while (i < sample.length) {
            while (i < sample.length && sample[i].isWhitespace()) i++
            when {
                sample.startsWith("<?", startIndex = i) -> {
                    val end = sample.indexOf("?>", startIndex = i + 2)
                    if (end < 0) return i
                    i = end + 2
                }
                sample.startsWith("<!--", startIndex = i) -> {
                    val end = sample.indexOf("-->", startIndex = i + 4)
                    if (end < 0) return i
                    i = end + 3
                }
                sample.startsWith("<!", startIndex = i) -> {
                    val end = sample.indexOf('>', startIndex = i + 2)
                    if (end < 0) return i
                    i = end + 1
                }
                else -> return i
            }
        }
        return 0
    }
}
