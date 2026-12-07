package com.guitarcraft.io.gp5

import com.guitarcraft.model.Duration
import com.guitarcraft.model.GraceNote
import com.guitarcraft.model.LeftHandFinger
import com.guitarcraft.model.RightHandFinger
import kotlin.math.min

/**
 * Little-endian binary reader for Guitar Pro 5 files.
 * Decodes legacy 8-bit Windows-1252 / ISO-8859-1 strings cleanly in commonMain.
 */
class BinaryReader(private val data: ByteArray) {
    var offset: Int = 0
        private set

    val remaining: Int
        get() = data.size - offset

    fun readByte(): Byte {
        checkAvailable(1)
        return data[offset++]
    }

    fun readUByte(): Int = readByte().toInt() and 0xFF

    fun readBool(): Boolean = readUByte() != 0

    fun readShort(): Short {
        checkAvailable(2)
        val b0 = data[offset].toInt() and 0xFF
        val b1 = data[offset + 1].toInt() and 0xFF
        offset += 2
        return ((b1 shl 8) or b0).toShort()
    }

    fun readInt(): Int {
        checkAvailable(4)
        val b0 = data[offset].toInt() and 0xFF
        val b1 = data[offset + 1].toInt() and 0xFF
        val b2 = data[offset + 2].toInt() and 0xFF
        val b3 = data[offset + 3].toInt() and 0xFF
        offset += 4
        return (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
    }

    fun readDouble(): Double {
        checkAvailable(8)
        var bits = 0L
        for (i in 0 until 8) {
            bits = bits or ((data[offset + i].toLong() and 0xFFL) shl (i * 8))
        }
        offset += 8
        return Double.fromBits(bits)
    }

    fun skip(count: Int) {
        if (count <= 0) return
        checkAvailable(count)
        offset += count
    }

    fun readBytes(count: Int): ByteArray {
        if (count <= 0) return ByteArray(0)
        checkAvailable(count)
        val slice = data.copyOfRange(offset, offset + count)
        offset += count
        return slice
    }

    fun readByteSizeString(maxLen: Int): String {
        val len = readUByte()
        val raw = readBytes(maxLen)
        return decodeWin1252(raw, min(len, maxLen))
    }

    fun readIntByteSizeString(): String {
        val total = readInt()
        if (total <= 0) return ""
        val len = readUByte()
        val raw = readBytes(total - 1)
        return decodeWin1252(raw, min(len, raw.size))
    }

    fun readIntSizeString(): String {
        val len = readInt()
        if (len <= 0) return ""
        val raw = readBytes(len)
        return decodeWin1252(raw, raw.size)
    }

    fun readColorRgb(): Int {
        val r = readUByte()
        val g = readUByte()
        val b = readUByte()
        skip(1) // unused alpha/padding byte
        return (r shl 16) or (g shl 8) or b
    }

    private fun checkAvailable(n: Int) {
        if (offset + n > data.size) {
            throw IllegalStateException(
                "Unexpected EOF at offset=$offset (0x${offset.toString(16)}), needed=$n, size=${data.size}",
            )
        }
    }

    companion object {
        private val WIN1252_80_9F = charArrayOf(
            '\u20AC', '\u0081', '\u201A', '\u0192', '\u201E', '\u2026', '\u2020', '\u2021',
            '\u02C6', '\u2030', '\u0160', '\u2039', '\u0152', '\u008D', '\u017D', '\u008F',
            '\u0090', '\u2018', '\u2019', '\u201C', '\u201D', '\u2022', '\u2013', '\u2014',
            '\u02DC', '\u2122', '\u0161', '\u203A', '\u0153', '\u009D', '\u017E', '\u0178',
        )

        private fun decodeWin1252(bytes: ByteArray, count: Int): String {
            if (count <= 0) return ""
            val sb = StringBuilder(count)
            for (i in 0 until count) {
                val u = bytes[i].toInt() and 0xFF
                val ch = if (u in 0x80..0x9F) WIN1252_80_9F[u - 0x80] else u.toChar()
                sb.append(ch)
            }
            return sb.toString()
        }
    }
}

/** Reads the GP4/GP5 note fingering byte pair (-1 = none, 0..4 = thumb/p .. pinky/c). */
internal fun BinaryReader.readFingering(): Pair<LeftHandFinger?, RightHandFinger?> {
    val left = readByte().toInt()
    val right = readByte().toInt()
    return LeftHandFinger.entries.getOrNull(left) to RightHandFinger.entries.getOrNull(right)
}

/** Reads a grace note: fret, dynamic, transition, duration (+ flags byte in GP5). */
internal fun BinaryReader.readGraceNote(hasFlags: Boolean): GraceNote {
    val fret = readByte().toInt().coerceAtLeast(0) // -1 = dead grace note
    readByte() // dynamic
    val transition = readByte().toInt()
    val duration = when (readByte().toInt()) {
        1 -> Duration.SIXTY_FOURTH
        2 -> Duration.THIRTY_SECOND
        else -> Duration.SIXTEENTH
    }
    val onBeat = hasFlags && (readUByte() and 0x02) != 0
    return GraceNote(fret, duration, onBeat, isSlide = transition == 1, isHopo = transition == 3)
}
