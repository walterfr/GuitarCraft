package com.guitarcraft.audio

import com.guitarcraft.model.TrackFx
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class TrackFxProcessorTest {
    private val sr = 44100

    private fun sine(freq: Double, amp: Double, n: Int = sr) =
        FloatArray(n) { (amp * sin(2 * PI * freq * it / sr)).toFloat() }

    private fun run(fx: TrackFx, input: FloatArray): FloatArray =
        input.copyOf().also { TrackFxProcessor(fx, sr).process(it) }

    /** Energy of [x] at [freq] (Goertzel-like single-bin DFT), skipping the first 2000 settling samples. */
    private fun bin(x: FloatArray, freq: Double): Double {
        var re = 0.0
        var im = 0.0
        for (i in 2000 until x.size) {
            re += x[i] * cos(2 * PI * freq * i / sr)
            im += x[i] * sin(2 * PI * freq * i / sr)
        }
        return sqrt(re * re + im * im)
    }

    @Test
    fun bypassIsIdentity() {
        val input = sine(440.0, 0.5, 4096)
        assertContentEquals(input, run(TrackFx(), input))
    }

    @Test
    fun highShelfBoostRaisesHighBandRelativeToLow() {
        val fx = TrackFx(highDb = 12f)
        val lowRatio = bin(run(fx, sine(100.0, 0.3)), 100.0) / bin(sine(100.0, 0.3), 100.0)
        val highRatio = bin(run(fx, sine(8000.0, 0.3)), 8000.0) / bin(sine(8000.0, 0.3), 8000.0)
        assertTrue(highRatio > lowRatio * 2, "high=$highRatio low=$lowRatio")
    }

    @Test
    fun overdriveAddsHarmonicsAndClipsPeaks() {
        val input = sine(440.0, 0.3)
        val out = run(TrackFx(drive = 0.8f), input)
        val thirdOverFund = { x: FloatArray -> bin(x, 1320.0) / bin(x, 440.0) }
        assertTrue(thirdOverFund(out) > thirdOverFund(input) * 10 + 0.01)
        // Flatter waveform: crest factor (peak / rms) drops below a pure sine's.
        val crest = { x: FloatArray -> x.maxOf { abs(it) } / sqrt(x.sumOf { it * it.toDouble() } / x.size) }
        assertTrue(crest(out) < crest(input))
    }

    @Test
    fun reverbAddsTailAfterInputStops() {
        val burst = sine(440.0, 0.5, 4410) + FloatArray(sr)
        val dry = run(TrackFx(), burst)
        val wet = run(TrackFx(reverb = 0.6f), burst)
        val tailEnergy = { x: FloatArray -> (10000 until x.size).sumOf { x[it] * x[it].toDouble() } }
        assertTrue(tailEnergy(dry) == 0.0)
        assertTrue(tailEnergy(wet) > 1e-6)
    }
}
