package com.guitarcraft.fixtures

import com.guitarcraft.io.gpif.GpifWriter
import com.guitarcraft.model.Score
import java.io.ByteArrayOutputStream

/**
 * Test-only writer of `.gpx` containers: a BCFS virtual file system (4096-byte sectors, directory entries and
 * file entries with block lists) optionally wrapped in a BCFZ bit stream (LZ77 back-references + literal runs).
 * Layout follows the public description of the container and mirrors what `GpxReader` consumes.
 */
internal object GpxContainerWriter {
    private const val SECTOR = 0x1000

    /** The score XML in the older (GP6) layout: track properties live directly under `<Track>`, no `<Staves>`. */
    fun gp6Gpif(score: Score): ByteArray {
        val xml = GpifWriter().write(score).decodeToString()
        val staves = Regex("<Staves>\\s*<Staff>\\s*(<Properties>.*?</Properties>)\\s*</Staff>\\s*</Staves>", RegexOption.DOT_MATCHES_ALL)
        require(staves.containsMatchIn(xml)) { "GpifWriter layout changed: no <Staves> block to convert" }
        return xml
            .replace(staves) { it.groupValues[1] }
            .replace(Regex("<GPRevision>\\d+</GPRevision>"), "<GPRevision>6000</GPRevision>")
            .encodeToByteArray()
    }

    /** Files a real `.gpx` carries next to `score.gpif`; their content is irrelevant to the reader. */
    fun companionFiles(): Map<String, ByteArray> = linkedMapOf(
        "misc.xml" to "<?xml version=\"1.0\"?><Misc><Generator>GuitarCRAFT tests</Generator></Misc>".encodeToByteArray(),
        "BinaryStylesheet" to ByteArray(300) { (it * 7).toByte() },
        "PartConfiguration" to ByteArray(120) { (it % 5).toByte() },
        "LayoutConfiguration" to ByteArray(64) { 1 },
    )

    fun bcfs(files: Map<String, ByteArray>): ByteArray {
        val sectors = ArrayList<ByteArray>()
        fun newSector(): Int { sectors.add(ByteArray(SECTOR)); return sectors.size - 1 }
        fun putInt(s: ByteArray, off: Int, v: Int) { for (i in 0..3) s[off + i] = (v shr (8 * i)).toByte() }
        fun entry(type: Int, name: String, size: Int, blocks: List<Int>): Int {
            val idx = newSector()
            val s = sectors[idx]
            putInt(s, 0, type)
            name.encodeToByteArray().copyInto(s, 4)
            putInt(s, 0x8C, size)
            blocks.forEachIndexed { i, b -> putInt(s, 0x94 + 4 * i, b) }
            return idx
        }

        newSector() // sector 0: header sector, unused
        val root = newSector() // sector 1: root directory entry, filled in below
        val dirListing = newSector() // sector 2: child entry sector numbers
        val children = ArrayList<Int>()
        for ((name, content) in files) {
            val blocks = (0 until (content.size + SECTOR - 1) / SECTOR).map { newSector() }
            blocks.forEachIndexed { i, b ->
                content.copyInto(sectors[b], 0, i * SECTOR, minOf(content.size, (i + 1) * SECTOR))
            }
            children.add(entry(type = 2, name = name, size = content.size, blocks = blocks))
        }
        children.forEachIndexed { i, c -> putInt(sectors[dirListing], 4 * i, c) }
        val rootSector = sectors[root]
        putInt(rootSector, 0, 1)
        "/".encodeToByteArray().copyInto(rootSector, 4)
        putInt(rootSector, 0x8C, 4 * children.size)
        putInt(rootSector, 0x94, dirListing)

        val out = ByteArrayOutputStream()
        out.write("BCFS".encodeToByteArray())
        sectors.forEach { out.write(it) }
        return out.toByteArray()
    }

    /** BCFZ: "BCFZ", uncompressed size (LE int), then flag-prefixed back-reference / literal chunks. */
    fun bcfz(bcfs: ByteArray): ByteArray {
        val bits = BitSink()
        val heads = HashMap<Int, ArrayList<Int>>()
        fun key(p: Int) = (bcfs[p].toInt() and 0xFF) or ((bcfs[p + 1].toInt() and 0xFF) shl 8) or
            ((bcfs[p + 2].toInt() and 0xFF) shl 16) or ((bcfs[p + 3].toInt() and 0xFF) shl 24)
        fun index(p: Int) { if (p + 4 <= bcfs.size) heads.getOrPut(key(p)) { ArrayList() }.add(p) }

        val literals = ArrayList<Byte>()
        fun flushLiterals() {
            var i = 0
            while (i < literals.size) {
                val len = minOf(3, literals.size - i)
                bits.bit(0); bits.reversed(len, 2)
                repeat(len) { bits.msb(literals[i + it].toInt() and 0xFF, 8) }
                i += len
            }
            literals.clear()
        }

        var pos = 0
        while (pos < bcfs.size) {
            var bestLen = 0
            var bestOff = 0
            if (pos + 4 <= bcfs.size) {
                val cands = heads[key(pos)].orEmpty()
                for (c in cands.asReversed().take(32)) {
                    val off = pos - c
                    if (off > 4095) break
                    var len = 0
                    while (pos + len < bcfs.size && len < 4095 && bcfs[c + len] == bcfs[pos + len]) len++
                    if (len > bestLen) { bestLen = len; bestOff = off }
                }
            }
            if (bestLen >= 4) {
                flushLiterals()
                val word = 32 - Integer.numberOfLeadingZeros(maxOf(bestLen, bestOff))
                bits.bit(1); bits.msb(word, 4); bits.reversed(bestOff, word); bits.reversed(bestLen, word)
                repeat(bestLen) { index(pos + it) }
                pos += bestLen
            } else {
                literals.add(bcfs[pos])
                index(pos)
                pos++
            }
        }
        flushLiterals()

        val out = ByteArrayOutputStream()
        out.write("BCFZ".encodeToByteArray())
        for (i in 0..3) out.write(bcfs.size shr (8 * i))
        out.write(bits.toByteArray())
        return out.toByteArray()
    }

    private class BitSink {
        private val out = ByteArrayOutputStream()
        private var cur = 0
        private var n = 0

        fun bit(b: Int) {
            cur = (cur shl 1) or (b and 1)
            if (++n == 8) { out.write(cur); cur = 0; n = 0 }
        }

        /** [count] bits, most significant first. */
        fun msb(v: Int, count: Int) { for (i in count - 1 downTo 0) bit(v shr i) }

        /** [count] bits, least significant first. */
        fun reversed(v: Int, count: Int) { for (i in 0 until count) bit(v shr i) }

        fun toByteArray(): ByteArray {
            while (n != 0) bit(0)
            return out.toByteArray()
        }
    }
}
