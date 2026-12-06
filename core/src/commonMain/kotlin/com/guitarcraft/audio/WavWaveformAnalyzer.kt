package com.guitarcraft.audio

import kotlin.math.abs

/**
 * Pure-Kotlin RIFF/WAVE PCM waveform peak extractor.
 *
 * Parses uncompressed PCM WAV streams (8-bit unsigned, 16-bit signed LE, and 24-bit signed LE)
 * across arbitrary channel counts and downsamples frame peaks into normalized `0f..1f` buckets.
 */
object WavWaveformAnalyzer {
    private const val WAVE_FORMAT_PCM = 1
    private const val WAVE_FORMAT_EXTENSIBLE = 0xFFFE

    fun extractPeaks(wavBytes: ByteArray, bucketCount: Int = 160): List<Float> {
        if (bucketCount <= 0 || wavBytes.size < 12) return emptyList()
        if (!matchesAscii(wavBytes, 0, "RIFF") || !matchesAscii(wavBytes, 8, "WAVE")) {
            return emptyList()
        }

        var foundFmt = false
        var isPcm = false
        var channels = 0
        var bitsPerSample = 0

        var foundData = false
        var dataStart = 0
        var dataEnd = 0

        var offset = 12L
        val totalLen = wavBytes.size.toLong()

        while (offset + 8L <= totalLen) {
            val chunkStart = offset.toInt()
            val chunkSize = readUint32Le(wavBytes, chunkStart + 4)
            val payloadStart = offset + 8L
            if (payloadStart > totalLen) break
            val payloadEnd = minOf(totalLen, payloadStart + chunkSize)

            if (matchesAscii(wavBytes, chunkStart, "fmt ")) {
                if (payloadEnd - payloadStart < 16L) return emptyList()
                val fmtOffset = payloadStart.toInt()
                val audioFormat = readUint16Le(wavBytes, fmtOffset)
                channels = readUint16Le(wavBytes, fmtOffset + 2)
                bitsPerSample = readUint16Le(wavBytes, fmtOffset + 14)

                isPcm = when {
                    audioFormat == WAVE_FORMAT_PCM -> true
                    audioFormat == WAVE_FORMAT_EXTENSIBLE && (payloadEnd - payloadStart) >= 40L ->
                        readUint16Le(wavBytes, fmtOffset + 24) == WAVE_FORMAT_PCM
                    else -> false
                }
                foundFmt = true
            } else if (matchesAscii(wavBytes, chunkStart, "data") && !foundData) {
                dataStart = payloadStart.toInt()
                dataEnd = payloadEnd.toInt()
                foundData = true
            }

            if (foundFmt && foundData) break
            val paddedSize = chunkSize + (chunkSize and 1L)
            offset = payloadStart + paddedSize
        }

        if (!foundFmt || !foundData || !isPcm) return emptyList()
        if (channels <= 0 || (bitsPerSample != 8 && bitsPerSample != 16 && bitsPerSample != 24)) {
            return emptyList()
        }

        val bytesPerSample = bitsPerSample / 8
        val frameStride = channels * bytesPerSample
        if (frameStride <= 0) return emptyList()

        val availableBytes = dataEnd - dataStart
        val totalFrames = availableBytes / frameStride
        if (totalFrames <= 0) return emptyList()

        return List(bucketCount) { bucket ->
            if (totalFrames >= bucketCount) {
                val startFrame = ((bucket.toLong() * totalFrames) / bucketCount).toInt()
                val endFrame = (((bucket + 1L) * totalFrames) / bucketCount)
                    .toInt()
                    .coerceIn(startFrame + 1, totalFrames)
                var bucketPeak = 0f
                for (frame in startFrame until endFrame) {
                    val peak = readFramePeak(wavBytes, dataStart + frame * frameStride, channels, bytesPerSample, bitsPerSample)
                    if (peak > bucketPeak) bucketPeak = peak
                }
                bucketPeak
            } else {
                val frame = ((bucket.toLong() * totalFrames) / bucketCount)
                    .toInt()
                    .coerceIn(0, totalFrames - 1)
                readFramePeak(wavBytes, dataStart + frame * frameStride, channels, bytesPerSample, bitsPerSample)
            }
        }
    }

    private fun readFramePeak(
        wavBytes: ByteArray,
        frameOffset: Int,
        channels: Int,
        bytesPerSample: Int,
        bitsPerSample: Int,
    ): Float {
        var maxPeak = 0f
        for (ch in 0 until channels) {
            val sampleOffset = frameOffset + ch * bytesPerSample
            val amp = when (bitsPerSample) {
                8 -> {
                    val unsigned = wavBytes[sampleOffset].toInt() and 0xFF
                    (abs(unsigned - 128) / 128f).coerceIn(0f, 1f)
                }
                16 -> {
                    val lo = wavBytes[sampleOffset].toInt() and 0xFF
                    val hi = wavBytes[sampleOffset + 1].toInt()
                    val sample = (hi shl 8) or lo
                    (abs(sample) / 32768f).coerceIn(0f, 1f)
                }
                else -> {
                    val b0 = wavBytes[sampleOffset].toInt() and 0xFF
                    val b1 = wavBytes[sampleOffset + 1].toInt() and 0xFF
                    val b2 = wavBytes[sampleOffset + 2].toInt()
                    val sample = (b2 shl 16) or (b1 shl 8) or b0
                    (abs(sample) / 8388608f).coerceIn(0f, 1f)
                }
            }
            if (amp > maxPeak) maxPeak = amp
        }
        return maxPeak
    }

    private fun matchesAscii(bytes: ByteArray, offset: Int, tag: String): Boolean {
        if (offset < 0 || offset + tag.length > bytes.size) return false
        for (i in tag.indices) {
            if ((bytes[offset + i].toInt() and 0xFF) != tag[i].code) return false
        }
        return true
    }

    private fun readUint16Le(bytes: ByteArray, offset: Int): Int {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        return (b1 shl 8) or b0
    }

    private fun readUint32Le(bytes: ByteArray, offset: Int): Long {
        val b0 = (bytes[offset].toInt() and 0xFF).toLong()
        val b1 = (bytes[offset + 1].toInt() and 0xFF).toLong()
        val b2 = (bytes[offset + 2].toInt() and 0xFF).toLong()
        val b3 = (bytes[offset + 3].toInt() and 0xFF).toLong()
        return (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
    }
}
