package com.guitarcraft.io.gp4

import com.guitarcraft.fixtures.GeneratedFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class Gp3Gp4ReaderTest {
    private val fixtures = GeneratedFixtures.withExtension("gp3", "gp4")

    @Test
    fun parsesEveryGeneratedGp3AndGp4ToExactEofAndReturnsWhatWasWritten() {
        assertEquals(setOf("3.00", "4.00", "4.06"), fixtures.map { it.version }.toSet())
        for (f in fixtures) {
            val result = Gp3Gp4Reader().readWithDiagnostics(f.bytes)
            assertEquals(0, result.remainingBytes, "remaining bytes for ${f.name}")
            assertEquals(f.version, result.version, f.name)
            assertEquals(f.generated, result.score, "score read back from ${f.name}")
        }
    }

    @Test
    fun trailerAndTruncationHandling() {
        val f = fixtures.first { it.name == "gp4_solo.gp4" }
        // The 4-byte zero trailer is consumed; some third-party writers omit it.
        val noTrailer = f.bytes.copyOf(f.bytes.size - 4)
        assertEquals(0, Gp3Gp4Reader().readWithDiagnostics(noTrailer).remainingBytes)
        assertEquals(f.generated, Gp3Gp4Reader().read(noTrailer))
        // Anything else left over is reported, and a truncated measure fails loudly.
        assertTrue(Gp3Gp4Reader().readWithDiagnostics(f.bytes + byteArrayOf(7)).remainingBytes > 0)
        assertFailsWith<IllegalStateException> { Gp3Gp4Reader().read(f.bytes.copyOf(f.bytes.size - 40)) }
        // A non-zero 4-byte trailer is rejected.
        assertFailsWith<IllegalArgumentException> { Gp3Gp4Reader().read(f.bytes.copyOf().also { it[it.size - 1] = 1 }) }
    }

    @Test
    fun gp3AndGp4CarryTheDocumentedDifferences() {
        val gp3 = Gp3Gp4Reader().read(fixtures.first { it.name == "gp3_band.gp3" }.bytes)
        val gp4 = Gp3Gp4Reader().read(fixtures.first { it.name == "gp4_band.gp4" }.bytes)
        assertTrue(gp3.tracks.all { it.lyrics.isEmpty() }, "GP3 has no lyrics block")
        assertTrue(gp4.tracks.first().lyrics.isNotEmpty(), "GP4 lyrics block is read")
        assertTrue(gp3.tracks.any { it.isPercussion } && gp4.tracks.any { it.isPercussion })
        assertTrue(gp4.tracks.flatMap { it.bars }.flatMap { it.voices }.flatMap { it.beats }.any { it.chordName != null })
    }
}
