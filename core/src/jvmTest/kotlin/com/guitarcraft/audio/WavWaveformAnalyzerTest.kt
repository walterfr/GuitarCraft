package com.guitarcraft.audio

import com.guitarcraft.edit.ScoreEditor
import com.guitarcraft.io.ScoreLoader
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WavWaveformAnalyzerTest {
    private fun resolveFixture(name: String): File {
        val candidates = listOf(File("../fixtures/$name"), File("fixtures/$name"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Fixture not found: $name (cwd=${File(".").absolutePath})")
    }

    @Test
    fun invalidAndEmptyBytesReturnEmptyList() {
        assertTrue(WavWaveformAnalyzer.extractPeaks(byteArrayOf()).isEmpty())
        assertTrue(WavWaveformAnalyzer.extractPeaks(byteArrayOf(1, 2, 3, 4)).isEmpty())
        assertTrue(WavWaveformAnalyzer.extractPeaks("NOT_A_WAV_FILE_DATA_123456".encodeToByteArray()).isEmpty())

        // RIFF header without WAVE
        val nonWave = ByteArray(44)
        "RIFF".encodeToByteArray().copyInto(nonWave, 0)
        "AVI ".encodeToByteArray().copyInto(nonWave, 8)
        assertTrue(WavWaveformAnalyzer.extractPeaks(nonWave).isEmpty())

        // Non-positive bucket count
        val validSilent = buildPcmWav(channels = 1, bitsPerSample = 16, payload = ByteArray(64))
        assertTrue(WavWaveformAnalyzer.extractPeaks(validSilent, bucketCount = 0).isEmpty())
    }

    @Test
    fun extractsNormalizedPeaksFromRenderedFixture() {
        val bytes = resolveFixture("In_My_Life_Harpsichord_Solo.gp5").readBytes()
        val score = ScoreLoader().read(bytes)
        val wavBytes = WavAudioRenderer().render(score, sampleRate = 44100)

        val peaks = WavWaveformAnalyzer.extractPeaks(wavBytes, bucketCount = 64)
        assertEquals(64, peaks.size)
        assertTrue(peaks.all { it in 0f..1f }, "All peaks must be normalized in 0..1")
        assertTrue((peaks.maxOrNull() ?: 0f) > 0.05f, "Expected audible max peak > 0.05f")
    }

    @Test
    fun extractsPeaksFromEditedScoreAndSilentInputProducesZeros() {
        val editor = ScoreEditor(ScoreEditor.createBlankScore(barCount = 1))
        editor.setFret(5)
        val scoreWithNote = editor.score
        val rendered = WavAudioRenderer().render(scoreWithNote, sampleRate = 22050)
        val peaks = WavWaveformAnalyzer.extractPeaks(rendered, bucketCount = 64)
        assertEquals(64, peaks.size)
        assertTrue(peaks.all { it in 0f..1f })
        assertTrue((peaks.maxOrNull() ?: 0f) > 0.05f)

        val silentWav = WavAudioRenderer().render(
            score = scoreWithNote,
            sampleRate = 22050,
            mixState = TrackMixState(mutedTracks = setOf(0)),
        )
        val silentPeaks = WavWaveformAnalyzer.extractPeaks(silentWav, bucketCount = 64)
        assertEquals(64, silentPeaks.size)
        assertTrue(silentPeaks.all { it == 0f }, "Silent WAV must produce all-zero peaks")
    }

    @Test
    fun supports8BitAnd24BitPcmAcrossExtraChunks() {
        // 8-bit unsigned mono: 128 = silence (0f), 255 = ~0.992f, 0 = 1.0f
        val pcm8 = byteArrayOf(128.toByte(), 128.toByte(), 255.toByte(), 0.toByte())
        val wav8 = buildPcmWav(channels = 1, bitsPerSample = 8, payload = pcm8, includeJunkChunk = true)
        val peaks8 = WavWaveformAnalyzer.extractPeaks(wav8, bucketCount = 2)
        assertEquals(2, peaks8.size)
        assertEquals(0f, peaks8[0])
        assertTrue(peaks8[1] > 0.99f)

        // 24-bit signed LE stereo: frame 0 silent, frame 1 half-scale (-4194304 = 0xC00000)
        val pcm24 = byteArrayOf(
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0xC0.toByte(),
        )
        val wav24 = buildPcmWav(channels = 2, bitsPerSample = 24, payload = pcm24)
        val peaks24 = WavWaveformAnalyzer.extractPeaks(wav24, bucketCount = 2)
        assertEquals(2, peaks24.size)
        assertEquals(0f, peaks24[0])
        assertTrue(peaks24[1] in 0.49f..0.51f)
    }

    private fun buildPcmWav(
        channels: Int,
        bitsPerSample: Int,
        payload: ByteArray,
        sampleRate: Int = 44100,
        includeJunkChunk: Boolean = false,
    ): ByteArray {
        val junkBytes = if (includeJunkChunk) 12 else 0 // 4 tag + 4 size + 4 payload
        val totalSize = 12 + junkBytes + 24 + 8 + payload.size
        val out = ByteArray(totalSize)
        var pos = 0

        fun writeAscii(s: String) {
            s.encodeToByteArray().copyInto(out, pos)
            pos += s.length
        }

        fun writeInt32Le(v: Int) {
            out[pos++] = (v and 0xFF).toByte()
            out[pos++] = ((v ushr 8) and 0xFF).toByte()
            out[pos++] = ((v ushr 16) and 0xFF).toByte()
            out[pos++] = ((v ushr 24) and 0xFF).toByte()
        }

        fun writeInt16Le(v: Int) {
            out[pos++] = (v and 0xFF).toByte()
            out[pos++] = ((v ushr 8) and 0xFF).toByte()
        }

        writeAscii("RIFF")
        writeInt32Le(totalSize - 8)
        writeAscii("WAVE")

        if (includeJunkChunk) {
            writeAscii("JUNK")
            writeInt32Le(4)
            writeInt32Le(0)
        }

        val blockAlign = channels * (bitsPerSample / 8)
        writeAscii("fmt ")
        writeInt32Le(16)
        writeInt16Le(1) // PCM
        writeInt16Le(channels)
        writeInt32Le(sampleRate)
        writeInt32Le(sampleRate * blockAlign)
        writeInt16Le(blockAlign)
        writeInt16Le(bitsPerSample)

        writeAscii("data")
        writeInt32Le(payload.size)
        payload.copyInto(out, pos)
        return out
    }
}
