package com.guitarcraft.tools

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PitchDetectorTest {
    private val sampleRate = 44100
    private val detector = YinPitchDetector(sampleRate = sampleRate)

    private fun synthesizeMultiHarmonic(
        freqHz: Float,
        sampleCount: Int = 2048,
        amplitude: Float = 0.6f,
    ): FloatArray {
        val out = FloatArray(sampleCount)
        val twoPiF = 2.0 * PI * freqHz / sampleRate
        for (i in 0 until sampleCount) {
            val w = twoPiF * i
            val wave = sin(w) +
                0.45 * sin(2.0 * w) +
                0.22 * sin(3.0 * w) +
                0.10 * sin(4.0 * w)
            out[i] = (wave * amplitude * 0.55).toFloat()
        }
        return out
    }

    private fun centsError(measuredHz: Float, expectedHz: Float): Double {
        return 1200.0 * (ln(measuredHz.toDouble() / expectedHz.toDouble()) / ln(2.0))
    }

    @Test
    fun detectsStandardGuitarAndBassStringsWithinTwoCents() {
        val targets = listOf(
            Triple(41.20f, "E", 1),
            Triple(82.41f, "E", 2),
            Triple(110.00f, "A", 2),
            Triple(146.83f, "D", 3),
            Triple(196.00f, "G", 3),
            Triple(246.94f, "B", 3),
            Triple(329.63f, "E", 4),
        )

        for (bufSize in listOf(2048, 4096)) {
            for ((freqHz, expectedNote, expectedOctave) in targets) {
                val samples = synthesizeMultiHarmonic(freqHz, sampleCount = bufSize)
                val reading = detector.detect(samples)
                assertNotNull(reading, "Expected pitch reading for $expectedNote$expectedOctave ($freqHz Hz, buf=$bufSize)")
                assertEquals(expectedNote, reading.noteName, "Note mismatch for $freqHz Hz (buf=$bufSize)")
                assertEquals(expectedOctave, reading.octave, "Octave mismatch for $freqHz Hz (buf=$bufSize)")
                val errCents = abs(centsError(reading.frequencyHz, freqHz))
                assertTrue(
                    errCents <= 2.0,
                    "Frequency accuracy out of bounds for $expectedNote$expectedOctave ($freqHz Hz): got ${reading.frequencyHz} Hz (err=$errCents cents)",
                )
                assertTrue(reading.clarity > 0.8f, "Expected high clarity for clean harmonic signal")
            }
        }
    }

    @Test
    fun detectsDetunedNotesAccurately() {
        val a2 = 110.00f
        val sharpFreq = (a2 * 2.0.pow(18.0 / 1200.0)).toFloat()
        val sharpReading = detector.detect(synthesizeMultiHarmonic(sharpFreq, sampleCount = 2048))
        assertNotNull(sharpReading)
        assertEquals("A", sharpReading.noteName)
        assertEquals(2, sharpReading.octave)
        assertFalse(sharpReading.inTune)
        assertTrue(abs(sharpReading.centsOff - 18f) <= 2.0f, "Expected +18c, got ${sharpReading.centsOff}")
        assertTrue(abs(centsError(sharpReading.frequencyHz, sharpFreq)) <= 2.0)

        val d3 = 146.83f
        val flatFreq = (d3 * 2.0.pow(-25.0 / 1200.0)).toFloat()
        val flatReading = detector.detect(synthesizeMultiHarmonic(flatFreq, sampleCount = 2048))
        assertNotNull(flatReading)
        assertEquals("D", flatReading.noteName)
        assertEquals(3, flatReading.octave)
        assertFalse(flatReading.inTune)
        assertTrue(abs(flatReading.centsOff - (-25f)) <= 2.0f, "Expected -25c, got ${flatReading.centsOff}")
        assertTrue(abs(centsError(flatReading.frequencyHz, flatFreq)) <= 2.0)
    }

    @Test
    fun silenceAndBelowThresholdReturnNull() {
        assertNull(detector.detect(FloatArray(2048)))
        val quiet = synthesizeMultiHarmonic(110f, sampleCount = 2048, amplitude = 0.005f)
        assertNull(detector.detect(quiet))
    }

    @Test
    fun tuningReferencePresetsAndMidiConversionAreConsistent() {
        assertEquals(440f, TuningReference.midiToFrequency(69), 0.01f)
        assertEquals(5, TuningReference.presets.size)
        val standard = TuningReference.presets.first()
        assertEquals(listOf(64, 59, 55, 50, 45, 40), standard.midiPitches)
    }
}
