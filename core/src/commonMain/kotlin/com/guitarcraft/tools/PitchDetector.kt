package com.guitarcraft.tools

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class TunerReading(
    val frequencyHz: Float,
    val midiNote: Int,
    val noteName: String,
    val octave: Int,
    val centsOff: Float,
    val clarity: Float,
    val inTune: Boolean,
)

data class TuningPreset(
    val name: String,
    val stringLabels: List<String>,
    val midiPitches: List<Int>,
)

object TuningReference {
    private val NOTE_NAMES = arrayOf(
        "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B",
    )

    val presets: List<TuningPreset> = listOf(
        TuningPreset(
            name = "Standard E",
            stringLabels = listOf("E4", "B3", "G3", "D3", "A2", "E2"),
            midiPitches = listOf(64, 59, 55, 50, 45, 40),
        ),
        TuningPreset(
            name = "Drop D",
            stringLabels = listOf("E4", "B3", "G3", "D3", "A2", "D2"),
            midiPitches = listOf(64, 59, 55, 50, 45, 38),
        ),
        TuningPreset(
            name = "Half-Step Down Eb",
            stringLabels = listOf("Eb4", "Bb3", "Gb3", "Db3", "Ab2", "Eb2"),
            midiPitches = listOf(63, 58, 54, 49, 44, 39),
        ),
        TuningPreset(
            name = "DADGAD",
            stringLabels = listOf("D4", "A3", "G3", "D3", "A2", "D2"),
            midiPitches = listOf(62, 57, 55, 50, 45, 38),
        ),
        TuningPreset(
            name = "4-String Bass",
            stringLabels = listOf("G2", "D2", "A1", "E1"),
            midiPitches = listOf(43, 38, 33, 28),
        ),
    )

    fun frequencyToReading(
        freqHz: Float,
        clarity: Float,
        a4Hz: Float = 440f,
    ): TunerReading {
        val safeFreq = freqHz.coerceAtLeast(1e-3f)
        val safeA4 = a4Hz.coerceAtLeast(1e-3f)
        val midiFloat = 69.0 + 12.0 * (ln(safeFreq.toDouble() / safeA4.toDouble()) / LN2)
        val midiNote = midiFloat.roundToInt()
        val centsOff = ((midiFloat - midiNote) * 100.0).toFloat()
        val noteIndex = ((midiNote % 12) + 12) % 12
        val octave = floor(midiNote / 12.0).toInt() - 1
        return TunerReading(
            frequencyHz = freqHz,
            midiNote = midiNote,
            noteName = NOTE_NAMES[noteIndex],
            octave = octave,
            centsOff = centsOff,
            clarity = clarity.coerceIn(0f, 1f),
            inTune = abs(centsOff) <= 5f,
        )
    }

    fun midiToFrequency(midi: Int, a4Hz: Float = 440f): Float {
        return (a4Hz.toDouble() * 2.0.pow((midi - 69) / 12.0)).toFloat()
    }

    private val LN2 = ln(2.0)
}

class YinPitchDetector(
    val sampleRate: Int = 44100,
    val threshold: Float = 0.15f,
    val minFreqHz: Float = 35f,
    val maxFreqHz: Float = 1400f,
) {
    fun detect(samples: FloatArray, a4Hz: Float = 440f): TunerReading? {
        if (samples.size < 64 || sampleRate <= 0) return null

        var sumSq = 0.0
        for (i in samples.indices) {
            val s = samples[i].toDouble()
            sumSq += s * s
        }
        val rms = sqrt(sumSq / samples.size).toFloat()
        if (rms < SILENCE_RMS_THRESHOLD) return null

        val minTau = (sampleRate / maxFreqHz).toInt().coerceAtLeast(2)
        val desiredMaxTau = (sampleRate / minFreqHz).toInt()
        // Keep windowSize >= 25% of buffer (or >= 128) while allowing low-frequency lag up to desiredMaxTau
        val maxTau = desiredMaxTau.coerceAtMost(samples.size - maxOf(128, samples.size / 4))
        if (maxTau <= minTau + 2) return null

        val windowSize = (samples.size - maxTau).coerceAtMost(samples.size / 2).coerceAtLeast(1)

        val diff = DoubleArray(maxTau + 1)
        for (tau in 1..maxTau) {
            var sum = 0.0
            for (j in 0 until windowSize) {
                val delta = samples[j].toDouble() - samples[j + tau].toDouble()
                sum += delta * delta
            }
            diff[tau] = sum
        }

        val cmnd = FloatArray(maxTau + 1)
        cmnd[0] = 1f
        var runningSum = 0.0
        for (tau in 1..maxTau) {
            runningSum += diff[tau]
            cmnd[tau] = if (runningSum > 0.0) {
                ((diff[tau] * tau) / runningSum).toFloat()
            } else {
                1f
            }
        }

        // First local minimum below threshold
        var bestTau = -1
        var tau = minTau
        while (tau <= maxTau) {
            if (cmnd[tau] < threshold) {
                while (tau + 1 <= maxTau && cmnd[tau + 1] < cmnd[tau]) {
                    tau++
                }
                bestTau = tau
                break
            }
            tau++
        }

        // Fallback to global minimum if periodic enough (< 0.35f)
        if (bestTau == -1) {
            var globalMinTau = minTau
            var globalMinVal = cmnd[minTau]
            for (t in (minTau + 1)..maxTau) {
                if (cmnd[t] < globalMinVal) {
                    globalMinVal = cmnd[t]
                    globalMinTau = t
                }
            }
            if (globalMinVal < FALLBACK_CMND_THRESHOLD) {
                bestTau = globalMinTau
            } else {
                return null
            }
        }

        val refinedTau = parabolicInterpolate(cmnd, bestTau, maxTau)
        if (refinedTau <= 0f) return null

        val freqHz = sampleRate.toFloat() / refinedTau
        if (freqHz < minFreqHz || freqHz > maxFreqHz) return null

        val clarity = (1f - cmnd[bestTau]).coerceIn(0f, 1f)
        return TuningReference.frequencyToReading(
            freqHz = freqHz,
            clarity = clarity,
            a4Hz = a4Hz,
        )
    }

    private fun parabolicInterpolate(cmnd: FloatArray, tau: Int, maxTau: Int): Float {
        if (tau <= 1 || tau >= maxTau) return tau.toFloat()
        val s0 = cmnd[tau - 1]
        val s1 = cmnd[tau]
        val s2 = cmnd[tau + 1]
        val denom = 2f * (s0 - 2f * s1 + s2)
        if (abs(denom) < 1e-12f) return tau.toFloat()
        val delta = ((s0 - s2) / denom).coerceIn(-0.5f, 0.5f)
        return tau + delta
    }

    private companion object {
        const val SILENCE_RMS_THRESHOLD = 0.008f
        const val FALLBACK_CMND_THRESHOLD = 0.35f
    }
}
