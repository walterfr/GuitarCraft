package com.guitarcraft.fixtures

import java.io.ByteArrayOutputStream

/** Test-only little-endian byte sink used by the generated GP3/GP4/GP5 fixture writers. */
internal class LittleEndianSink {
    private val out = ByteArrayOutputStream()

    val size: Int get() = out.size()

    fun byte(v: Int) = apply { out.write(v and 0xFF) }
    fun bool(b: Boolean) = byte(if (b) 1 else 0)
    fun short(v: Int) = apply { byte(v); byte(v shr 8) }
    fun int(v: Int) = apply { for (i in 0..3) byte(v shr (8 * i)) }
    fun zeros(n: Int) = apply { repeat(n) { byte(0) } }
    fun raw(b: ByteArray) = apply { out.write(b) }

    /** 1 length byte followed by exactly [max] bytes (zero padded). */
    fun byteSizeString(s: String, max: Int) = apply {
        val b = encode(s).copyOf(max)
        byte(minOf(s.length, max)); raw(b)
    }

    /** int(len + 1), byte(len), bytes. */
    fun intByteString(s: String) = apply {
        val b = encode(s)
        int(b.size + 1); byte(b.size); raw(b)
    }

    /** int(len), bytes. */
    fun intString(s: String) = apply {
        val b = encode(s)
        int(b.size); raw(b)
    }

    fun color(rgb: Int) = apply { byte(rgb shr 16); byte(rgb shr 8); byte(rgb); byte(0) }

    fun toByteArray(): ByteArray = out.toByteArray()

    companion object {
        /** Windows-1252 for the characters the fixtures use (Latin-1 plus a few C1 punctuation marks). */
        fun encode(s: String): ByteArray = ByteArray(s.length) { i ->
            when (val c = s[i]) {
                '€' -> 0x80.toByte()
                '–' -> 0x96.toByte()
                '—' -> 0x97.toByte()
                else -> {
                    require(c.code < 256) { "Not encodable in the fixture codepage: '$c'" }
                    c.code.toByte()
                }
            }
        }
    }
}
