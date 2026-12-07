package com.guitarcraft.audio

import com.guitarcraft.model.Score
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Pure-Kotlin offline RIFF/WAVE audio renderer using Karplus-Strong plucked-string
 * synthesis and procedural percussion.
 */
class WavAudioRenderer {
    fun render(
        score: Score,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        mixState: TrackMixState = TrackMixState(),
        tempoScale: Float = 1.0f,
    ): ByteArray {
        val sequence = ScoreSequencer().sequence(score)
        return render(
            sequence = sequence,
            sampleRate = sampleRate,
            mixState = mixState,
            tempoScale = tempoScale,
        )
    }

    fun render(
        sequence: SequencedScore,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        mixState: TrackMixState = TrackMixState(),
        tempoScale: Float = 1.0f,
    ): ByteArray {
        val safeRate = sampleRate.coerceIn(MIN_SAMPLE_RATE, MAX_SAMPLE_RATE)
        val clampedScale = tempoScale.coerceIn(0.25f, 2.0f)
        val ppq = sequence.ppq.coerceAtLeast(1).toDouble()

        val sortedEvents = sequence.events.sortedWith(
            compareBy<MidiEvent>({ it.tick }, { eventPriority(it) }),
        )
        val maxEventTick = sortedEvents.lastOrNull()?.tick ?: 0L
        val effectiveTotalTicks = maxOf(sequence.totalTicks, maxEventTick).coerceAtLeast(0L)

        var activeBpm = sequence.tempoBpm.coerceAtLeast(1)
        var curTick = 0L
        var curSec = 0.0
        val eventTimesSec = DoubleArray(sortedEvents.size)
        for (i in sortedEvents.indices) {
            val ev = sortedEvents[i]
            val evTick = ev.tick.coerceAtLeast(curTick)
            val deltaTicks = evTick - curTick
            if (deltaTicks > 0L) {
                val effBpm = (activeBpm * clampedScale.toDouble()).coerceIn(10.0, 600.0)
                curSec += deltaTicks.toDouble() / ((effBpm / 60.0) * ppq)
                curTick = evTick
            }
            eventTimesSec[i] = curSec
            if (ev is MidiEvent.TempoChange) {
                activeBpm = ev.tempoBpm.coerceAtLeast(1)
            }
        }
        val tailTicks = (effectiveTotalTicks - curTick).coerceAtLeast(0L)
        val endEffBpm = (activeBpm * clampedScale.toDouble()).coerceIn(10.0, 600.0)
        val hasReverb = sequence.trackFx.values.any { it.reverb > 0f }
        val totalDurationSec = curSec + (tailTicks.toDouble() / ((endEffBpm / 60.0) * ppq)) + TAIL_SECONDS +
            (if (hasReverb) REVERB_EXTRA_TAIL_SECONDS else 0.0)
        val totalSamples = (totalDurationSec * safeRate).roundToInt().coerceAtLeast(safeRate)
        val eventSampleIndices = IntArray(sortedEvents.size) { i ->
            (eventTimesSec[i] * safeRate).roundToLong().coerceIn(0L, (totalSamples - 1).toLong()).toInt()
        }

        val maxDelaySamples = maxOf(2048, (safeRate / 20) + 8)
        val attackSamples = (safeRate * 0.003).roundToInt().coerceAtLeast(1)
        val releaseSamples = (safeRate * 0.025).roundToInt().coerceAtLeast(1)
        val maxPitchedSamples = safeRate * 5

        val trackPanMap = buildTrackPanMap(sortedEvents)
        val channelPrograms = IntArray(16) { 25 }
        val channelPitchBends = IntArray(16) { 8192 }
        val voices = Array(MAX_VOICES) { SynthVoice(maxDelaySamples) }
        val rng = XorShiftRng()
        // Tracks with effects are summed separately, run through their chain, then added to the dry sum.
        val fxProcessors = sequence.trackFx.mapValues { TrackFxProcessor(it.value, safeRate) }
        val fxSumL = HashMap<Int, DoubleArray>()
        for (k in fxProcessors.keys) fxSumL[k] = DoubleArray(2)

        val dataSize = totalSamples * NUM_CHANNELS * BYTES_PER_SAMPLE
        val wav = ByteArray(WAV_HEADER_BYTES + dataSize)
        writeWavHeader(
            out = wav,
            sampleRate = safeRate,
            numChannels = NUM_CHANNELS,
            bitsPerSample = BITS_PER_SAMPLE,
            dataSize = dataSize,
        )

        var eventCursor = 0
        var writeOffset = WAV_HEADER_BYTES

        for (sampleIdx in 0 until totalSamples) {
            while (eventCursor < sortedEvents.size) {
                val evSample = eventSampleIndices[eventCursor]
                if (evSample > sampleIdx) {
                    break
                }
                val ev = sortedEvents[eventCursor]
                dispatchEvent(
                    ev = ev,
                    sampleRate = safeRate,
                    maxDelaySamples = maxDelaySamples,
                    mixState = mixState,
                    trackPanMap = trackPanMap,
                    channelPrograms = channelPrograms,
                    channelPitchBends = channelPitchBends,
                    voices = voices,
                    rng = rng,
                )
                eventCursor++
            }

            var leftSum = 0.0
            var rightSum = 0.0
            for (acc in fxSumL.values) acc.fill(0.0)

            for (v in voices) {
                if (!v.active) continue
                val monoSample = if (v.isPercussion) {
                    renderPercussion(v, safeRate, rng)
                } else {
                    renderPitched(
                        v = v,
                        sampleRate = safeRate,
                        maxDelaySamples = maxDelaySamples,
                        attackSamples = attackSamples,
                        releaseSamples = releaseSamples,
                        maxPitchedSamples = maxPitchedSamples,
                        channelPitchBends = channelPitchBends,
                    )
                }
                val mixGain = mixState.effectiveGain(v.trackIndex).toDouble()
                if (mixGain > 0.0) {
                    val scaled = monoSample * mixGain
                    val acc = if (fxSumL.isEmpty()) null else fxSumL[v.trackIndex]
                    if (acc != null) {
                        acc[0] += scaled * v.panLeft
                        acc[1] += scaled * v.panRight
                    } else {
                        leftSum += scaled * v.panLeft
                        rightSum += scaled * v.panRight
                    }
                }
                v.ageSamples++
                if (v.releasing) {
                    v.releaseSamples++
                    if (v.releaseSamples >= releaseSamples) {
                        v.active = false
                    }
                }
            }

            for ((trackIdx, proc) in fxProcessors) {
                val acc = fxSumL.getValue(trackIdx)
                proc.processFrame(acc[0].toFloat(), acc[1].toFloat())
                leftSum += proc.outL
                rightSum += proc.outR
            }

            val outL = tanh(leftSum).coerceIn(-1.0, 1.0)
            val outR = tanh(rightSum).coerceIn(-1.0, 1.0)
            val pcmL = (outL * 32767.0).roundToInt().coerceIn(-32768, 32767)
            val pcmR = (outR * 32767.0).roundToInt().coerceIn(-32768, 32767)

            writeInt16Le(wav, writeOffset, pcmL)
            writeInt16Le(wav, writeOffset + 2, pcmR)
            writeOffset += 4
        }

        return wav
    }

    private fun dispatchEvent(
        ev: MidiEvent,
        sampleRate: Int,
        maxDelaySamples: Int,
        mixState: TrackMixState,
        trackPanMap: Map<Int, Double>,
        channelPrograms: IntArray,
        channelPitchBends: IntArray,
        voices: Array<SynthVoice>,
        rng: XorShiftRng,
    ) {
        when (ev) {
            is MidiEvent.ProgramChange -> {
                if (ev.channel in 0..15) {
                    channelPrograms[ev.channel] = ev.program
                }
            }
            is MidiEvent.PitchBend -> {
                if (ev.channel in 0..15) {
                    channelPitchBends[ev.channel] = ev.value
                }
            }
            is MidiEvent.NoteOn -> {
                if (ev.velocity <= 0) {
                    releaseVoice(voices, ev.channel, ev.pitch)
                } else if (mixState.isAudible(ev.trackIndex)) {
                    triggerVoice(
                        channel = ev.channel,
                        pitch = ev.pitch,
                        velocity = ev.velocity,
                        trackIndex = ev.trackIndex,
                        sampleRate = sampleRate,
                        maxDelaySamples = maxDelaySamples,
                        trackPanMap = trackPanMap,
                        channelPrograms = channelPrograms,
                        voices = voices,
                        rng = rng,
                    )
                }
            }
            is MidiEvent.NoteOff -> {
                releaseVoice(voices, ev.channel, ev.pitch)
            }
            is MidiEvent.BeatMarker, is MidiEvent.TempoChange -> Unit
        }
    }

    private fun triggerVoice(
        channel: Int,
        pitch: Int,
        velocity: Int,
        trackIndex: Int,
        sampleRate: Int,
        maxDelaySamples: Int,
        trackPanMap: Map<Int, Double>,
        channelPrograms: IntArray,
        voices: Array<SynthVoice>,
        rng: XorShiftRng,
    ) {
        val slot = allocateVoiceSlot(voices)
        val ch = channel.coerceIn(0, 15)
        slot.active = true
        slot.channel = ch
        slot.trackIndex = trackIndex
        slot.pitch = pitch
        slot.program = channelPrograms[ch]
        slot.velocityGain = (velocity / 127.0) * 0.45
        slot.phase = 0.0
        slot.ageSamples = 0
        slot.releasing = false
        slot.releaseSamples = 0
        slot.prevNoise = 0.0

        val pan: Double
        if (ch == 9) {
            slot.isPercussion = true
            slot.drumType = classifyDrum(pitch)
            slot.baseFreq = when (slot.drumType) {
                DRUM_KICK -> 135.0
                DRUM_SNARE -> 185.0
                DRUM_TOM -> 90.0 + ((pitch - 41).coerceIn(0, 12) * 11.0)
                else -> 0.0
            }
            pan = when (slot.drumType) {
                DRUM_HIHAT_CLOSED -> 0.25
                DRUM_CYMBAL -> if (pitch == 49 || pitch == 57) -0.35 else 0.35
                DRUM_TOM -> ((pitch - 45).coerceIn(-6, 6) / 12.0)
                else -> 0.0
            }
        } else {
            slot.isPercussion = false
            val baseFreq = 440.0 * 2.0.pow((pitch - 69) / 12.0)
            slot.baseFreq = baseFreq
            initKarplusStrongVoice(slot, baseFreq, pitch, slot.program, sampleRate, maxDelaySamples, rng)
            pan = trackPanMap[trackIndex] ?: 0.0
        }

        val panAngle = ((pan.coerceIn(-1.0, 1.0) + 1.0) * 0.25) * PI
        slot.panLeft = cos(panAngle)
        slot.panRight = sin(panAngle)
    }

    private fun initKarplusStrongVoice(
        slot: SynthVoice,
        baseFreq: Double,
        pitch: Int,
        program: Int,
        sampleRate: Int,
        maxDelaySamples: Int,
        rng: XorShiftRng,
    ) {
        val period = (sampleRate / baseFreq).coerceIn(4.0, (maxDelaySamples - 4).toDouble())
        val isBass = program in 32..39
        val isNylon = program == 24
        val isDistorted = program in 29..30
        val isHarpsichord = program == 6 || program == 7

        val lpCoeff: Float
        val fundMix: Float
        val dampBlend: Float
        when {
            isBass -> {
                lpCoeff = 0.25f
                fundMix = 0.32f
                dampBlend = 0.85f
            }
            isNylon -> {
                lpCoeff = 0.42f
                fundMix = 0.20f
                dampBlend = 0.72f
            }
            isDistorted -> {
                lpCoeff = 0.78f
                fundMix = 0.14f
                dampBlend = 0.38f
            }
            isHarpsichord -> {
                lpCoeff = 0.82f
                fundMix = 0.10f
                dampBlend = 0.30f
            }
            else -> {
                lpCoeff = 0.58f
                fundMix = 0.16f
                dampBlend = 0.52f
            }
        }

        val decayTau = (2.4 - (pitch - 36) * 0.018).coerceIn(0.6, 3.2)
        slot.ksLoopGain = exp(-period / (sampleRate * decayTau)).toFloat().coerceIn(0.95f, 0.9992f)
        slot.ksDampingBlend = dampBlend
        slot.ksIndex = 0
        slot.ksPrevSample = 0f

        var lp = 0f
        var sum = 0f
        for (i in 0 until maxDelaySamples) {
            val noise = rng.nextNoise().toFloat()
            lp += lpCoeff * (noise - lp)
            val fund = sin((TWO_PI * i) / period).toFloat()
            val sample = lp * (1f - fundMix) + fund * fundMix
            slot.delayLine[i] = sample
            sum += sample
        }
        val mean = sum / maxDelaySamples
        for (i in 0 until maxDelaySamples) {
            slot.delayLine[i] -= mean
        }
    }

    private fun releaseVoice(voices: Array<SynthVoice>, channel: Int, pitch: Int) {
        if (channel == 9) return
        for (v in voices) {
            if (v.active && !v.releasing && v.channel == channel && v.pitch == pitch) {
                v.releasing = true
                v.releaseSamples = 0
                return
            }
        }
    }

    private fun allocateVoiceSlot(voices: Array<SynthVoice>): SynthVoice {
        for (v in voices) {
            if (!v.active) return v
        }
        var oldest = voices[0]
        for (i in 1 until voices.size) {
            val candidate = voices[i]
            if (candidate.releasing && !oldest.releasing) {
                oldest = candidate
            } else if (candidate.releasing == oldest.releasing && candidate.ageSamples > oldest.ageSamples) {
                oldest = candidate
            }
        }
        return oldest
    }

    private fun renderPitched(
        v: SynthVoice,
        sampleRate: Int,
        maxDelaySamples: Int,
        attackSamples: Int,
        releaseSamples: Int,
        maxPitchedSamples: Int,
        channelPitchBends: IntArray,
    ): Double {
        val bendSemis = (channelPitchBends[v.channel] - 8192) / 2048.0
        val freq = (v.baseFreq * 2.0.pow(bendSemis / 12.0)).coerceAtLeast(22.0)
        val delaySamples = ((sampleRate / freq) - 0.5).coerceIn(2.0, (maxDelaySamples - 2).toDouble())

        var readPos = v.ksIndex.toDouble() - delaySamples
        if (readPos < 0.0) readPos += maxDelaySamples
        val idx0 = readPos.toInt() % maxDelaySamples
        val idx1 = (idx0 + 1) % maxDelaySamples
        val frac = (readPos - readPos.toInt()).toFloat()
        val delayed = v.delayLine[idx0] * (1f - frac) + v.delayLine[idx1] * frac

        val twoPoint = 0.5f * (delayed + v.ksPrevSample)
        v.ksPrevSample = delayed
        val filtered = delayed * (1f - v.ksDampingBlend) + twoPoint * v.ksDampingBlend
        val effectiveLoopGain = if (v.releasing) v.ksLoopGain * 0.96f else v.ksLoopGain

        v.delayLine[v.ksIndex] = filtered * effectiveLoopGain
        v.ksIndex = (v.ksIndex + 1) % maxDelaySamples

        val attack = (v.ageSamples / attackSamples.toDouble()).coerceIn(0.0, 1.0)
        val releaseEnv = if (v.releasing) {
            (1.0 - (v.releaseSamples / releaseSamples.toDouble())).coerceIn(0.0, 1.0)
        } else {
            1.0
        }

        var wave = filtered.toDouble()
        if (v.program in 29..30) {
            wave = tanh(wave * 2.2) * 0.72
        }

        if (v.ageSamples >= maxPitchedSamples) {
            v.active = false
        }
        return wave * v.velocityGain * attack * releaseEnv
    }

    private fun renderPercussion(
        v: SynthVoice,
        sampleRate: Int,
        rng: XorShiftRng,
    ): Double {
        val tSec = v.ageSamples / sampleRate.toDouble()
        val noise = rng.nextNoise()
        val hpNoise = noise - v.prevNoise
        v.prevNoise = noise

        val out: Double
        val alive: Boolean
        when (v.drumType) {
            DRUM_KICK -> {
                val freq = 48.0 + 88.0 * exp(-tSec / 0.03)
                v.phase += (TWO_PI * freq) / sampleRate.toDouble()
                val env = exp(-tSec / 0.14)
                out = sin(v.phase) * env * 1.3
                alive = tSec < 0.40
            }
            DRUM_SNARE -> {
                v.phase += (TWO_PI * v.baseFreq) / sampleRate.toDouble()
                val body = sin(v.phase) * exp(-tSec / 0.07)
                val snares = hpNoise * exp(-tSec / 0.13)
                out = body * 0.6 + snares * 0.75
                alive = tSec < 0.35
            }
            DRUM_HIHAT_CLOSED -> {
                out = hpNoise * exp(-tSec / 0.04) * 0.65
                alive = tSec < 0.15
            }
            DRUM_CYMBAL -> {
                out = hpNoise * exp(-tSec / 0.28) * 0.55
                alive = tSec < 0.85
            }
            else -> {
                v.phase += (TWO_PI * v.baseFreq) / sampleRate.toDouble()
                out = sin(v.phase) * exp(-tSec / 0.16) + hpNoise * exp(-tSec / 0.02) * 0.25
                alive = tSec < 0.45
            }
        }

        if (!alive) {
            v.active = false
        }
        return out * v.velocityGain
    }

    private fun buildTrackPanMap(events: List<MidiEvent>): Map<Int, Double> {
        val pitchedTracks = LinkedHashSet<Int>()
        for (ev in events) {
            when (ev) {
                is MidiEvent.ProgramChange -> if (ev.channel != 9) pitchedTracks.add(ev.trackIndex)
                is MidiEvent.NoteOn -> if (ev.channel != 9) pitchedTracks.add(ev.trackIndex)
                else -> Unit
            }
        }
        val sorted = pitchedTracks.sorted()
        if (sorted.size <= 1) {
            return sorted.associateWith { 0.0 }
        }
        val map = HashMap<Int, Double>(sorted.size)
        val denom = (sorted.size - 1).toDouble()
        for (i in sorted.indices) {
            map[sorted[i]] = -0.45 + (0.90 * i) / denom
        }
        return map
    }

    private fun classifyDrum(pitch: Int): Int = when (pitch) {
        35, 36 -> DRUM_KICK
        38, 40 -> DRUM_SNARE
        42, 44 -> DRUM_HIHAT_CLOSED
        46, 49, 51, 52, 55, 57, 59 -> DRUM_CYMBAL
        else -> DRUM_TOM
    }

    private fun eventPriority(event: MidiEvent): Int = when (event) {
        is MidiEvent.TempoChange -> 0
        is MidiEvent.ProgramChange -> 1
        is MidiEvent.NoteOff -> 2
        is MidiEvent.PitchBend -> 3
        is MidiEvent.NoteOn -> 4
        is MidiEvent.BeatMarker -> 5
    }

    private fun writeWavHeader(
        out: ByteArray,
        sampleRate: Int,
        numChannels: Int,
        bitsPerSample: Int,
        dataSize: Int,
    ) {
        val blockAlign = numChannels * (bitsPerSample / 8)
        val byteRate = sampleRate * blockAlign
        val riffSize = 36 + dataSize

        writeAscii(out, 0, "RIFF")
        writeInt32Le(out, 4, riffSize)
        writeAscii(out, 8, "WAVE")
        writeAscii(out, 12, "fmt ")
        writeInt32Le(out, 16, 16)
        writeInt16Le(out, 20, 1)
        writeInt16Le(out, 22, numChannels)
        writeInt32Le(out, 24, sampleRate)
        writeInt32Le(out, 28, byteRate)
        writeInt16Le(out, 32, blockAlign)
        writeInt16Le(out, 34, bitsPerSample)
        writeAscii(out, 36, "data")
        writeInt32Le(out, 40, dataSize)
    }

    private fun writeAscii(out: ByteArray, offset: Int, text: String) {
        for (i in text.indices) {
            out[offset + i] = text[i].code.toByte()
        }
    }

    private fun writeInt16Le(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeInt32Le(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        out[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private class XorShiftRng {
        private var state: Int = 0x13579BDF

        fun nextNoise(): Double {
            var x = state
            x = x xor (x shl 13)
            x = x xor (x ushr 17)
            x = x xor (x shl 5)
            state = x
            return (x and 0xFFFF) / 32768.0 - 1.0
        }
    }

    private class SynthVoice(maxDelaySamples: Int) {
        var active: Boolean = false
        var isPercussion: Boolean = false
        var channel: Int = 0
        var trackIndex: Int = 0
        var pitch: Int = 60
        var program: Int = 25
        var velocityGain: Double = 0.5
        var baseFreq: Double = 440.0
        var phase: Double = 0.0
        var ageSamples: Int = 0
        var releasing: Boolean = false
        var releaseSamples: Int = 0
        var prevNoise: Double = 0.0
        var drumType: Int = 0
        var panLeft: Double = 0.7071067811865476
        var panRight: Double = 0.7071067811865476

        val delayLine: FloatArray = FloatArray(maxDelaySamples)
        var ksIndex: Int = 0
        var ksPrevSample: Float = 0f
        var ksDampingBlend: Float = 0.5f
        var ksLoopGain: Float = 0.996f
    }

    private companion object {
        const val DEFAULT_SAMPLE_RATE = 44100
        const val MIN_SAMPLE_RATE = 8000
        const val MAX_SAMPLE_RATE = 192000
        const val NUM_CHANNELS = 2
        const val BITS_PER_SAMPLE = 16
        const val BYTES_PER_SAMPLE = BITS_PER_SAMPLE / 8
        const val WAV_HEADER_BYTES = 44
        const val TAIL_SECONDS = 1.0
        const val REVERB_EXTRA_TAIL_SECONDS = 2.0
        const val MAX_VOICES = 48
        const val TWO_PI = 2.0 * PI

        const val DRUM_KICK = 0
        const val DRUM_SNARE = 1
        const val DRUM_HIHAT_CLOSED = 2
        const val DRUM_CYMBAL = 3
        const val DRUM_TOM = 4
    }
}
