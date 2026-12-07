package com.guitarcraft.io.gp5

import com.guitarcraft.fixtures.Dialect
import com.guitarcraft.fixtures.GeneratedFixtures
import com.guitarcraft.fixtures.GpBinaryWriter
import com.guitarcraft.fixtures.GpVersion
import com.guitarcraft.fixtures.Kind
import com.guitarcraft.fixtures.ScoreGenerator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class Gp5ReaderTest {
    private val fixtures = GeneratedFixtures.withExtension("gp5")

    @Test
    fun parsesEveryGeneratedGp5ToExactEofAndReturnsWhatWasWritten() {
        assertTrue(fixtures.size >= 5, "expected v5.00 and v5.10 fixtures")
        assertEquals(setOf("5.00", "5.10"), fixtures.map { it.version }.toSet())
        for (f in fixtures) {
            val result = Gp5Reader().readWithDiagnostics(f.bytes)
            assertEquals(0, result.remainingBytes, "remaining bytes for ${f.name}")
            assertEquals(f.version, result.version, f.name)
            assertEquals(f.generated, result.score, "score read back from ${f.name}")
        }
    }

    @Test
    fun v500AndV510LayoutsDiffer() {
        // Same music, both versions: the byte layouts differ (RSE master effect, padding, track RSE block...)
        // and each one must still parse to the identical score.
        val score = ScoreGenerator.generate(Dialect.GP5, "Version check", listOf(Kind.LEAD, Kind.BASS), 6, 100)
        val v500 = GpBinaryWriter(GpVersion.V5_00).write(score)
        val v510 = GpBinaryWriter(GpVersion.V5_10).write(score)
        assertTrue(v500.size != v510.size)
        for (bytes in listOf(v500, v510)) {
            val r = Gp5Reader().readWithDiagnostics(bytes)
            assertEquals(0, r.remainingBytes)
            assertEquals(score, r.score)
        }
    }

    @Test
    fun finalLineBreakByteIsOptionalButNothingElseIs() {
        val score = ScoreGenerator.generate(Dialect.GP5, "Linebreak check", listOf(Kind.LEAD), 4, 100)
        val withByte = GpBinaryWriter(GpVersion.V5_10).write(score)
        val without = GpBinaryWriter(GpVersion.V5_10, omitFinalLineBreak = true).write(score)
        assertEquals(withByte.size - 1, without.size)
        for (bytes in listOf(withByte, without)) {
            val r = Gp5Reader().readWithDiagnostics(bytes)
            assertEquals(0, r.remainingBytes)
            assertEquals(score, r.score)
        }
        // A stray extra byte must be reported, not swallowed.
        assertEquals(1, Gp5Reader().readWithDiagnostics(without + byteArrayOf(0, 0)).remainingBytes)
        // Missing real content must fail loudly.
        assertFailsWith<IllegalStateException> { Gp5Reader().read(without.copyOf(without.size - 40)) }
    }
}
