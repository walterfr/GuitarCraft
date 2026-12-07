package com.guitarcraft.audio

import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.Duration
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.NoteEffects
import com.guitarcraft.model.Score
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.TrackFx
import com.guitarcraft.model.Voice
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WavAudioRendererTest {
    private val renderer = WavAudioRenderer()

    private fun resolveFixture(name: String): File {
        val candidates = listOf(File("../fixtures/$name"), File("fixtures/$name"))
        return candidates.firstOrNull { it.exists() }
            ?: error("Fixture not found: $name (cwd=${File(".").absolutePath})")
    }

    private fun readAscii(bytes: ByteArray, offset: Int, length: Int): String =
        buildString(length) {
            for (i in 0 until length) {
                append((bytes[offset + i].toInt() and 0xFF).toChar())
            }
        }

    private fun readInt16Le(bytes: ByteArray, offset: Int): Int {
        val lo = bytes[offset].toInt() and 0xFF
        val hi = bytes[offset + 1].toInt()
        return (hi shl 8) or lo
    }

    private fun readUint16Le(bytes: ByteArray, offset: Int): Int {
        val lo = bytes[offset].toInt() and 0xFF
        val hi = bytes[offset + 1].toInt() and 0xFF
        return (hi shl 8) or lo
    }

    private fun readInt32Le(bytes: ByteArray, offset: Int): Int {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        val b3 = bytes[offset + 3].toInt() and 0xFF
        return (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
    }

    @Test
    fun writesValidRiffWaveHeaderAndPayloadConsistency() {
        val score = Score(
            tempo = 120,
            masterBars = listOf(MasterBar(index = 0, timeSignature = TimeSignature(4, 4))),
            tracks = listOf(
                Track(
                    index = 0,
                    name = "Guitar",
                    isPercussion = false,
                    strings = listOf(64, 59, 55, 50, 45, 40),
                    bars = listOf(
                        Bar(
                            masterBarIndex = 0,
                            voices = listOf(
                                Voice(
                                    beats = listOf(
                                        Beat(
                                            duration = Duration.HALF,
                                            notes = listOf(
                                                Note(
                                                    string = 1,
                                                    fret = 7,
                                                    effects = NoteEffects(
                                                        bendPoints = listOf(
                                                            BendPoint(position = 0, value = 0),
                                                            BendPoint(position = 60, value = 100),
                                                        ),
                                                    ),
                                                ),
                                            ),
                                        ),
                                        Beat(duration = Duration.HALF, isRest = true),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val wav = renderer.render(score, sampleRate = 44100)
        assertTrue(wav.size > 44)
        assertEquals("RIFF", readAscii(wav, 0, 4))
        assertEquals("WAVE", readAscii(wav, 8, 4))
        assertEquals("fmt ", readAscii(wav, 12, 4))
        assertEquals(16, readInt32Le(wav, 16))
        assertEquals(1, readUint16Le(wav, 20))
        assertEquals(2, readUint16Le(wav, 22))
        assertEquals(44100, readInt32Le(wav, 24))
        assertEquals(44100 * 4, readInt32Le(wav, 28))
        assertEquals(4, readUint16Le(wav, 32))
        assertEquals(16, readUint16Le(wav, 34))
        assertEquals("data", readAscii(wav, 36, 4))

        val riffSize = readInt32Le(wav, 4)
        val dataSize = readInt32Le(wav, 40)
        assertEquals(wav.size - 44, dataSize)
        assertEquals(36 + dataSize, riffSize)
        assertEquals(0, dataSize % 4)
    }

    @Test
    fun rendersNonSilentAudioForHarpsichordFixture() {
        val bytes = resolveFixture("In_My_Life_Harpsichord_Solo.gp5").readBytes()
        val score = ScoreLoader().read(bytes)
        val wav = renderer.render(score, sampleRate = 44100)

        assertTrue(wav.size > 44 + 44100 * 4)
        var peak = 0
        var nonZeroSamples = 0
        var offset = 44
        while (offset + 1 < wav.size) {
            val sample = abs(readInt16Le(wav, offset))
            if (sample > peak) peak = sample
            if (sample > 0) nonZeroSamples++
            offset += 2
        }
        assertTrue(peak > 500, "Expected audible peak, got $peak")
        assertTrue(nonZeroSamples > 1000, "Expected sustained audio, got $nonZeroSamples non-zero samples")
    }

    @Test
    fun tempoScaleAndMutedMixStateBehaveCorrectly() {
        val bytes = resolveFixture("In_My_Life_Harpsichord_Solo.gp5").readBytes()
        val score = ScoreLoader().read(bytes)
        val sequence = ScoreSequencer().sequence(score)

        val wav1x = renderer.render(sequence, sampleRate = 44100, tempoScale = 1.0f)
        val wav2x = renderer.render(sequence, sampleRate = 44100, tempoScale = 2.0f)

        val data1x = readInt32Le(wav1x, 40)
        val data2x = readInt32Le(wav2x, 40)
        assertTrue(data2x < data1x, "Expected 2x tempo ($data2x) to be shorter than 1x ($data1x)")

        val allTrackIndices = score.tracks.map { it.index }.toSet()
        val mutedMix = TrackMixState(mutedTracks = allTrackIndices)
        val mutedWav = renderer.render(sequence, sampleRate = 44100, mixState = mutedMix)

        var maxAbs = 0
        var offset = 44
        while (offset + 1 < mutedWav.size) {
            val s = abs(readInt16Le(mutedWav, offset))
            if (s > maxAbs) maxAbs = s
            offset += 2
        }
        assertEquals(0, maxAbs, "Expected exact zero-amplitude silence when all tracks are muted")
    }

    @Test
    fun trackFxChangesOutputAndBypassIsUnchanged() {
        val score = ScoreLoader().read(resolveFixture("In_My_Life_Harpsichord_Solo.gp5").readBytes())
        val base = renderer.render(score, sampleRate = 22050)
        val bypass = renderer.render(score.copy(tracks = score.tracks.map { it.copy(fx = TrackFx()) }), sampleRate = 22050)
        assertTrue(base.contentEquals(bypass), "bypass must equal the dry render")
        val fxScore = score.copy(tracks = score.tracks.map { it.copy(fx = TrackFx(highDb = 12f, drive = 0.5f, reverb = 0.5f)) })
        val wet = renderer.render(fxScore, sampleRate = 22050)
        assertTrue(!base.contentEquals(wet), "fx must change the output")
    }
}
