package com.guitarcraft.io.gpx

import com.guitarcraft.io.gpif.GpifReader
import com.guitarcraft.model.Score
import kotlin.math.min

data class GpxReadResult(
    val score: Score,
    val gpRevision: String,
    val files: Set<String>,
    val notesLeftOut: Int = 0,
)

/**
 * Clean-room .gpx (GP6) reader: BCFZ bit-stream decompressor -> BCFS virtual FS -> score.gpif.
 */
class GpxReader {
    fun read(bytes: ByteArray): Score = readWithDiagnostics(bytes).score

    fun readWithDiagnostics(bytes: ByteArray): GpxReadResult {
        val bcfsBytes = when {
            hasMagic(bytes, "BCFZ") -> decompressBcfz(bytes)
            hasMagic(bytes, "BCFS") -> bytes
            else -> error("Unsupported .gpx header (expected BCFZ or BCFS)")
        }
        val files = readBcfsFiles(bcfsBytes)
        val gpifBytes = files["score.gpif"]
            ?: error("Missing score.gpif inside BCFS container (found: ${files.keys})")
        val gpifResult = GpifReader().readWithDiagnostics(gpifBytes)
        return GpxReadResult(
            score = gpifResult.score,
            gpRevision = gpifResult.gpRevision,
            files = files.keys,
            notesLeftOut = gpifResult.notesLeftOut,
        )
    }

    companion object {
        private const val SECTOR_SIZE = 0x1000

        internal fun hasMagic(bytes: ByteArray, magic: String): Boolean {
            if (bytes.size < magic.length) return false
            for (i in magic.indices) {
                if ((bytes[i].toInt() and 0xFF) != magic[i].code) return false
            }
            return true
        }

        fun decompressBcfz(data: ByteArray): ByteArray {
            require(hasMagic(data, "BCFZ") && data.size >= 8) { "Invalid BCFZ header" }
            val expectedSize = readIntLE(data, 4).toLong() and 0xFFFFFFFFL
            val br = BitReader(data, startOffset = 8)
            val out = ByteArrayBuilder(expectedSize.toInt().coerceIn(0, 16 * 1024 * 1024))

            while (out.size.toLong() < expectedSize && br.hasBytes()) {
                val flag = br.readBit()
                if (flag == 1) {
                    val wordSize = br.readBits(4)
                    val offset = br.readBitsReversed(wordSize)
                    val length = br.readBitsReversed(wordSize)
                    if (offset <= 0 || offset > out.size) {
                        error("Invalid BCFZ back-reference offset=$offset at outSize=${out.size}")
                    }
                    val start = out.size - offset
                    for (i in 0 until length) {
                        out.append(out[start + (i % offset)])
                    }
                } else {
                    val length = br.readBitsReversed(2)
                    for (i in 0 until length) {
                        out.append(br.readBits(8).toByte())
                    }
                }
            }
            return out.toByteArray()
        }

        fun readBcfsFiles(bcfsBytes: ByteArray): Map<String, ByteArray> {
            require(hasMagic(bcfsBytes, "BCFS") && bcfsBytes.size >= 4 + SECTOR_SIZE * 2) {
                "Invalid BCFS container"
            }
            val data = bcfsBytes.copyOfRange(4, bcfsBytes.size)
            val files = linkedMapOf<String, ByteArray>()
            val visited = HashSet<Int>()

            fun readPayload(entryOffset: Int): ByteArray {
                val size = readIntLE(data, entryOffset + 0x8C)
                if (size <= 0) return ByteArray(0)
                val out = ByteArray(size)
                var written = 0
                var i = 0
                while (written < size && entryOffset + 0x94 + 4 * i + 4 <= entryOffset + SECTOR_SIZE) {
                    val sec = readIntLE(data, entryOffset + 0x94 + 4 * i)
                    if (sec <= 0) break
                    val secOff = sec * SECTOR_SIZE
                    if (secOff < 0 || secOff >= data.size) break
                    val avail = min(SECTOR_SIZE, data.size - secOff)
                    val toCopy = min(avail, size - written)
                    data.copyInto(out, destinationOffset = written, startIndex = secOff, endIndex = secOff + toCopy)
                    written += toCopy
                    i++
                }
                return out
            }

            fun visitSector(sectorIndex: Int, prefix: String) {
                if (sectorIndex <= 0 || !visited.add(sectorIndex)) return
                val off = sectorIndex * SECTOR_SIZE
                if (off + SECTOR_SIZE > data.size) return

                val entryType = readIntLE(data, off)
                val rawNameEnd = (off + 4 until off + 131).firstOrNull { data[it] == 0.toByte() } ?: (off + 131)
                val name = data.copyOfRange(off + 4, rawNameEnd).decodeToString()

                when (entryType) {
                    1 -> {
                        val nextPrefix = if (name == "/" || name.isEmpty()) prefix else "$prefix$name/"
                        val dirBytes = readPayload(off)
                        var p = 0
                        while (p + 4 <= dirBytes.size) {
                            val childSec = readIntLE(dirBytes, p)
                            if (childSec > 0) visitSector(childSec, nextPrefix)
                            p += 4
                        }
                    }
                    2 -> {
                        if (name.isNotEmpty()) {
                            files["$prefix$name"] = readPayload(off)
                        }
                    }
                }
            }

            visitSector(sectorIndex = 1, prefix = "")
            return files
        }

        private fun readIntLE(buf: ByteArray, off: Int): Int {
            return (buf[off].toInt() and 0xFF) or
                ((buf[off + 1].toInt() and 0xFF) shl 8) or
                ((buf[off + 2].toInt() and 0xFF) shl 16) or
                ((buf[off + 3].toInt() and 0xFF) shl 24)
        }
    }

    private class BitReader(private val data: ByteArray, startOffset: Int) {
        private var pos = startOffset
        private var bit = 0

        fun hasBytes(): Boolean = pos < data.size

        fun readBit(): Int {
            if (pos >= data.size) return 0
            val v = ((data[pos].toInt() and 0xFF) ushr (7 - bit)) and 1
            bit++
            if (bit == 8) {
                bit = 0
                pos++
            }
            return v
        }

        fun readBits(count: Int): Int {
            var v = 0
            for (i in 0 until count) {
                v = (v shl 1) or readBit()
            }
            return v
        }

        fun readBitsReversed(count: Int): Int {
            var v = 0
            for (i in 0 until count) {
                v = v or (readBit() shl i)
            }
            return v
        }
    }

    private class ByteArrayBuilder(initialCapacity: Int) {
        private var buf = ByteArray(initialCapacity.coerceAtLeast(256))
        var size: Int = 0
            private set

        operator fun get(index: Int): Byte = buf[index]

        fun append(b: Byte) {
            if (size == buf.size) {
                buf = buf.copyOf(buf.size * 2)
            }
            buf[size++] = b
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}
