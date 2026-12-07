package com.guitarcraft.audio

import com.guitarcraft.model.TrackFx
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Stateful per-track effect chain: overdrive (tanh soft clip + makeup) -> 3-band EQ
 * (RBJ low shelf 200 Hz, peak 1 kHz, high shelf 4 kHz) -> Freeverb-style reverb
 * (8 parallel damped combs + 4 series allpasses per side). One instance per track; bypass is identity.
 */
class TrackFxProcessor(val fx: TrackFx, private val sampleRate: Int = 44100) {
    var outL = 0f
        private set
    var outR = 0f
        private set

    private val drive = fx.drive.coerceIn(0f, 1f)
    private val driveGain = 1.0 + drive * 24.0
    private val driveMakeup = 1.0 / tanh(driveGain * 0.35)
    private val reverbMix = fx.reverb.coerceIn(0f, 1f)

    private val eqL: List<Biquad> = buildEq()
    private val eqR: List<Biquad> = buildEq()
    private val reverb: Reverb? = if (reverbMix > 0f) Reverb(sampleRate) else null

    /** Processes one stereo frame; results in [outL]/[outR]. */
    fun processFrame(l: Float, r: Float) {
        var a = l.toDouble()
        var b = r.toDouble()
        if (drive > 0f) {
            a = tanh(a * driveGain) * driveMakeup
            b = tanh(b * driveGain) * driveMakeup
        }
        for (f in eqL) a = f.process(a)
        for (f in eqR) b = f.process(b)
        var ol = a.toFloat()
        var or = b.toFloat()
        val rv = reverb
        if (rv != null) {
            rv.process(ol, or)
            val dry = 1f - 0.5f * reverbMix
            val wet = reverbMix * REVERB_WET_SCALE
            ol = ol * dry + rv.wetL * wet
            or = or * dry + rv.wetR * wet
        }
        outL = ol
        outR = or
    }

    /** In-place block processing of [count] frames; [right] null = mono (only [left] is touched). */
    fun process(left: FloatArray, right: FloatArray? = null, count: Int = left.size) {
        for (i in 0 until count) {
            processFrame(left[i], right?.get(i) ?: left[i])
            left[i] = outL
            if (right != null) right[i] = outR
        }
    }

    private fun buildEq(): List<Biquad> = buildList {
        if (fx.lowDb != 0f) add(Biquad.lowShelf(sampleRate, 200.0, fx.lowDb.coerceIn(-12f, 12f).toDouble()))
        if (fx.midDb != 0f) add(Biquad.peak(sampleRate, 1000.0, 0.7, fx.midDb.coerceIn(-12f, 12f).toDouble()))
        if (fx.highDb != 0f) add(Biquad.highShelf(sampleRate, 4000.0, fx.highDb.coerceIn(-12f, 12f).toDouble()))
    }

    private class Biquad(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        private val nb0 = b0 / a0
        private val nb1 = b1 / a0
        private val nb2 = b2 / a0
        private val na1 = a1 / a0
        private val na2 = a2 / a0
        private var z1 = 0.0
        private var z2 = 0.0

        fun process(x: Double): Double {
            val y = nb0 * x + z1
            z1 = nb1 * x - na1 * y + z2
            z2 = nb2 * x - na2 * y
            return y
        }

        companion object {
            fun lowShelf(sr: Int, f0: Double, db: Double): Biquad {
                val a = 10.0.pow(db / 40.0)
                val w = 2 * PI * f0 / sr
                val cs = cos(w)
                val alpha = sin(w) / 2 * sqrt(2.0)
                val t = 2 * sqrt(a) * alpha
                return Biquad(
                    a * ((a + 1) - (a - 1) * cs + t),
                    2 * a * ((a - 1) - (a + 1) * cs),
                    a * ((a + 1) - (a - 1) * cs - t),
                    (a + 1) + (a - 1) * cs + t,
                    -2 * ((a - 1) + (a + 1) * cs),
                    (a + 1) + (a - 1) * cs - t,
                )
            }

            fun highShelf(sr: Int, f0: Double, db: Double): Biquad {
                val a = 10.0.pow(db / 40.0)
                val w = 2 * PI * f0 / sr
                val cs = cos(w)
                val alpha = sin(w) / 2 * sqrt(2.0)
                val t = 2 * sqrt(a) * alpha
                return Biquad(
                    a * ((a + 1) + (a - 1) * cs + t),
                    -2 * a * ((a - 1) + (a + 1) * cs),
                    a * ((a + 1) + (a - 1) * cs - t),
                    (a + 1) - (a - 1) * cs + t,
                    2 * ((a - 1) - (a + 1) * cs),
                    (a + 1) - (a - 1) * cs - t,
                )
            }

            fun peak(sr: Int, f0: Double, q: Double, db: Double): Biquad {
                val a = 10.0.pow(db / 40.0)
                val w = 2 * PI * f0 / sr
                val cs = cos(w)
                val alpha = sin(w) / (2 * q)
                return Biquad(1 + alpha * a, -2 * cs, 1 - alpha * a, 1 + alpha / a, -2 * cs, 1 - alpha / a)
            }
        }
    }

    private class Comb(size: Int) {
        private val buf = FloatArray(size)
        private var idx = 0
        private var store = 0f

        fun process(x: Float): Float {
            val o = buf[idx]
            store = o * (1f - DAMP) + store * DAMP
            buf[idx] = x + store * FEEDBACK
            if (++idx >= buf.size) idx = 0
            return o
        }
    }

    private class Allpass(size: Int) {
        private val buf = FloatArray(size)
        private var idx = 0

        fun process(x: Float): Float {
            val b = buf[idx]
            buf[idx] = x + b * 0.5f
            if (++idx >= buf.size) idx = 0
            return b - x
        }
    }

    private class Reverb(sampleRate: Int) {
        private val scale = sampleRate / 44100.0
        private fun n(len: Int) = (len * scale).toInt().coerceAtLeast(1)
        private val combsL = COMB_TUNING.map { Comb(n(it)) }
        private val combsR = COMB_TUNING.map { Comb(n(it + STEREO_SPREAD)) }
        private val allL = ALLPASS_TUNING.map { Allpass(n(it)) }
        private val allR = ALLPASS_TUNING.map { Allpass(n(it + STEREO_SPREAD)) }
        var wetL = 0f
            private set
        var wetR = 0f
            private set

        fun process(l: Float, r: Float) {
            val input = (l + r) * INPUT_GAIN
            var a = 0f
            var b = 0f
            for (c in combsL) a += c.process(input)
            for (c in combsR) b += c.process(input)
            for (p in allL) a = p.process(a)
            for (p in allR) b = p.process(b)
            wetL = a
            wetR = b
        }
    }

    private companion object {
        const val FEEDBACK = 0.84f
        const val DAMP = 0.2f
        const val INPUT_GAIN = 0.015f
        const val REVERB_WET_SCALE = 3f
        const val STEREO_SPREAD = 23
        val COMB_TUNING = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        val ALLPASS_TUNING = intArrayOf(556, 441, 341, 225)
    }
}
