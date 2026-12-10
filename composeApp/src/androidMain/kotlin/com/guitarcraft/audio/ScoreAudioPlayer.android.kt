package com.guitarcraft.audio

import com.guitarcraft.i18n.tr
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

actual class ScoreAudioPlayer {
    private val lock = Any()
    private var sequence: SequencedScore? = null
    private var audioTrack: AudioTrack? = null
    private var workerThread: Thread? = null

    actual val loadedSoundFontName: String?
        get() = null

    /** Per-track fx (EQ/drive/reverb) run in the synth's mix loop, mono after the chain. */
    actual val trackFxLiveNote: String? = null
    private var fxProcessors: Map<Int, TrackFxProcessor> = emptyMap()
    private val fxSum = HashMap<Int, DoubleArray>()

    @Volatile
    private var tempoScale: Float = 1.0f

    @Volatile
    private var mixState: TrackMixState = TrackMixState()

    @Volatile
    private var activeBpm: Int = 120

    @Volatile
    private var playing: Boolean = false

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var playGeneration: Long = 0L

    private var eventCursor: Int = 0
    private var currentTick: Double = 0.0
    private var lastReportedBar: Int = -1
    private var lastReportedBeat: Int = -1
    private var loopStartBar: Int? = null
    private var loopEndBar: Int? = null
    private var loopRangeTicks: Pair<Long, Long>? = null

    private val channelPrograms = IntArray(16) { 25 }
    private val channelPitchBends = IntArray(16) { 8192 }
    private val voices = Array(MAX_VOICES) { SynthVoice() }
    private val pcmBuffer = ShortArray(CHUNK_SAMPLES)
    private var rngState: Int = 0x13579BDF

    @Volatile
    private var countInEnabled: Boolean = false

    @Volatile
    private var playbackMetronomeEnabled: Boolean = false

    private var speedTrainerConfig: SpeedTrainerConfig = SpeedTrainerConfig()
    private var speedTrainerCallback: ((Float) -> Unit)? = null
    private val metronomeCursor = MetronomeTickCursor()
    private var metronomeSyncNeeded: Boolean = false

    private val accentClick: DoubleArray = buildClick(freqHz = 1200.0, amplitude = 0.90)
    private val normalClick: DoubleArray = buildClick(freqHz = 800.0, amplitude = 0.62)
    private var activeMetronomeClick: DoubleArray? = null
    private var metronomeClickPos: Int = 0

    private class SynthVoice {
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

        val delayLine: FloatArray = FloatArray(MAX_DELAY_SAMPLES)
        var ksIndex: Int = 0
        var ksPrevSample: Float = 0f
        var ksDampingBlend: Float = 0.5f
        var ksLoopGain: Float = 0.996f
    }

    actual fun load(sequence: SequencedScore) {
        stop()
        synchronized(lock) {
            this.sequence = sequence
            this.fxProcessors = sequence.trackFx.mapValues { TrackFxProcessor(it.value, SAMPLE_RATE) }
            this.fxSum.clear()
            for (k in fxProcessors.keys) fxSum[k] = DoubleArray(1)
            this.loopRangeTicks = computeLoopRangeTicks(sequence, loopStartBar, loopEndBar)
            this.eventCursor = 0
            this.currentTick = 0.0
            this.lastReportedBar = -1
            this.lastReportedBeat = -1
            this.metronomeCursor.reset(sequence, 0L)
            this.metronomeSyncNeeded = false
            this.activeMetronomeClick = null
            this.metronomeClickPos = 0
            this.activeBpm = sequence.tempoBpm.coerceAtLeast(1)
        }
    }

    actual fun play(onPosition: (barIndex: Int, beatIndex: Int) -> Unit, onFinished: () -> Unit) {
        val seq: SequencedScore?
        val gen: Long
        synchronized(lock) {
            if (closed) return
            seq = sequence
            if (seq == null || seq.events.isEmpty()) {
                playing = false
                null
            } else {
                if (playing) return
                ensureAudioTrack()
                if (eventCursor >= seq.events.size && currentTick >= seq.totalTicks) {
                    val restartTick = loopRangeTicks?.first ?: 0L
                    currentTick = restartTick.toDouble()
                    eventCursor = findFirstEventIndexAtOrAfter(seq.events, restartTick)
                    lastReportedBar = -1
                    lastReportedBeat = -1
                }
                val startTick = currentTick.toLong()
                activeBpm = resolveBpmAtTick(seq, startTick)
                metronomeCursor.reset(seq, startTick)
                metronomeSyncNeeded = false
                activeMetronomeClick = null
                metronomeClickPos = 0
                val loopStart = loopRangeTicks?.takeIf { it.second > it.first }?.first
                val shouldCountIn = countInEnabled && (startTick == 0L || (loopStart != null && startTick == loopStart))
                replayProgramChangesUpToLocked(seq.events, startTick)
                playing = true
                playGeneration++
                gen = playGeneration
                val activeTrack = audioTrack
                try { activeTrack?.play() } catch (_: Throwable) {}
                val thread = Thread(
                    { runAudioLoop(seq, gen, shouldCountIn, onPosition, onFinished) },
                    "GuitarCraft-AndroidAudio",
                ).apply {
                    isDaemon = true
                }
                workerThread = thread
                thread.start()
                return
            }
        }
        onFinished()
    }

    actual fun pause() {
        val threadToJoin: Thread?
        synchronized(lock) {
            if (!playing) return
            playing = false
            playGeneration++
            activeMetronomeClick = null
            metronomeClickPos = 0
            activeBpm = sequence?.tempoBpm?.coerceAtLeast(1) ?: 120
            threadToJoin = workerThread
            workerThread = null
        }
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try { threadToJoin.join(150) } catch (_: Throwable) {}
        }
        synchronized(lock) {
            clearVoices(resetChannelState = false)
            val activeTrack = audioTrack
            try {
                activeTrack?.pause()
                activeTrack?.flush()
            } catch (_: Throwable) {}
        }
    }

    actual fun stop() {
        val threadToJoin: Thread?
        synchronized(lock) {
            playing = false
            playGeneration++
            eventCursor = 0
            currentTick = 0.0
            lastReportedBar = -1
            lastReportedBeat = -1
            metronomeCursor.reset(sequence, 0L)
            metronomeSyncNeeded = false
            activeMetronomeClick = null
            metronomeClickPos = 0
            activeBpm = sequence?.tempoBpm?.coerceAtLeast(1) ?: 120
            threadToJoin = workerThread
            workerThread = null
        }
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try { threadToJoin.join(150) } catch (_: Throwable) {}
        }
        synchronized(lock) {
            clearVoices(resetChannelState = true)
            val activeTrack = audioTrack
            try {
                activeTrack?.pause()
                activeTrack?.flush()
            } catch (_: Throwable) {}
        }
    }

    actual fun setTempoScale(scale: Float) {
        tempoScale = scale.coerceIn(0.25f, 3.0f)
    }

    actual fun seekTo(barIndex: Int, beatIndex: Int) {
        synchronized(lock) {
            val seq = sequence ?: return
            val targetTick = seq.tickForPosition(barIndex, beatIndex).coerceIn(0L, seq.totalTicks)
            seekToTickLocked(seq, targetTick)
        }
    }

    actual fun seekToTick(tick: Long) {
        synchronized(lock) {
            val seq = sequence ?: return
            val targetTick = tick.coerceIn(0L, seq.totalTicks)
            seekToTickLocked(seq, targetTick)
        }
    }

    actual fun currentTick(): Long = synchronized(lock) {
        currentTick.toLong()
    }

    private fun seekToTickLocked(seq: SequencedScore, targetTick: Long) {
        currentTick = targetTick.toDouble()
        eventCursor = findFirstEventIndexAtOrAfter(seq.events, targetTick)
        activeBpm = resolveBpmAtTick(seq, targetTick)
        lastReportedBar = -1
        lastReportedBeat = -1
        metronomeCursor.reset(seq, targetTick)
        metronomeSyncNeeded = false
        activeMetronomeClick = null
        metronomeClickPos = 0
        clearVoices(resetChannelState = false)
        channelPitchBends.fill(8192)
        replayProgramChangesUpToLocked(seq.events, targetTick)
        if (!playing) {
            val activeTrack = audioTrack
            try { activeTrack?.flush() } catch (_: Throwable) {}
        }
    }

    actual fun setLoopRange(startBar: Int?, endBar: Int?) {
        synchronized(lock) {
            loopStartBar = startBar
            loopEndBar = endBar
            loopRangeTicks = computeLoopRangeTicks(sequence, startBar, endBar)
        }
    }

    actual fun setMixState(mix: TrackMixState) {
        mixState = mix
    }

    actual fun setCountInEnabled(enabled: Boolean) {
        countInEnabled = enabled
    }

    actual fun setPlaybackMetronomeEnabled(enabled: Boolean) {
        synchronized(lock) {
            val wasEnabled = playbackMetronomeEnabled
            playbackMetronomeEnabled = enabled
            if (enabled && !wasEnabled) {
                metronomeSyncNeeded = true
            }
        }
    }

    actual fun setSpeedTrainer(config: SpeedTrainerConfig, onScaleChanged: ((Float) -> Unit)?) {
        synchronized(lock) {
            speedTrainerConfig = config
            speedTrainerCallback = onScaleChanged
        }
    }

    actual fun loadSoundFont(path: String): Result<String> = Result.failure(
        UnsupportedOperationException(
            tr("SoundFont (.sf2) playback is available on desktop; Android uses the built-in Karplus-Strong synthesizer."),
        ),
    )

    actual fun close() {
        stop()
        synchronized(lock) {
            closed = true
            val activeTrack = audioTrack
            try { activeTrack?.release() } catch (_: Throwable) {}
            audioTrack = null
        }
    }

    private fun runAudioLoop(
        seq: SequencedScore,
        gen: Long,
        shouldCountIn: Boolean,
        onPosition: (barIndex: Int, beatIndex: Int) -> Unit,
        onFinished: () -> Unit,
    ) {
        if (shouldCountIn) {
            val countInTrack = synchronized(lock) { audioTrack }
            if (countInTrack != null) {
                runCountIn(seq, countInTrack, gen)
            }
            if (!playing || closed || playGeneration != gen) return
        }

        val events = seq.events
        while (playing && !closed && playGeneration == gen) {
            val effBpm = (activeBpm * tempoScale.toDouble()).coerceIn(10.0, 600.0)
            var ticksPerSample = ((effBpm / 60.0) * seq.ppq) / SAMPLE_RATE.toDouble()

            var posBar = -1
            var posBeat = -1
            var hasPosUpdate = false
            var finishedNormally = false
            var track: AudioTrack? = null
            var shouldStop = false
            var pendingScaleChange: Float? = null
            var pendingScaleCallback: ((Float) -> Unit)? = null

            synchronized(lock) {
                val activeTrack = audioTrack
                if (!playing || closed || playGeneration != gen || activeTrack == null) {
                    shouldStop = true
                } else {
                    track = activeTrack
                    val loop = loopRangeTicks
                    val hasValidLoop = loop != null && loop.second > loop.first
                    val loopEndTick = if (hasValidLoop) loop!!.second else Long.MAX_VALUE

                    for (s in 0 until CHUNK_SAMPLES) {
                        if (hasValidLoop && currentTick >= loopEndTick) {
                            clearVoices(resetChannelState = false)
                            channelPitchBends.fill(8192)
                            currentTick = loop!!.first.toDouble()
                            eventCursor = findFirstEventIndexAtOrAfter(events, loop.first)
                            activeBpm = resolveBpmAtTick(seq, loop.first)
                            lastReportedBar = -1
                            lastReportedBeat = -1
                            metronomeCursor.reset(seq, loop.first)
                            metronomeSyncNeeded = false
                            replayProgramChangesUpToLocked(events, loop.first)
                            val trainer = speedTrainerConfig
                            if (trainer.enabled) {
                                val nextScale = trainer.nextScale(tempoScale).coerceIn(0.25f, 3.0f)
                                tempoScale = nextScale
                                pendingScaleChange = nextScale
                                pendingScaleCallback = speedTrainerCallback
                            }
                            val nextEffBpm = (activeBpm * tempoScale.toDouble()).coerceIn(10.0, 600.0)
                            ticksPerSample = ((nextEffBpm / 60.0) * seq.ppq) / SAMPLE_RATE.toDouble()
                        }

                        val targetTick = currentTick.toLong()
                        while (
                            eventCursor < events.size &&
                            events[eventCursor].tick <= targetTick &&
                            events[eventCursor].tick < loopEndTick
                        ) {
                            val ev = events[eventCursor]
                            dispatchEvent(ev)
                            if (ev is MidiEvent.TempoChange) {
                                val nextEffBpm = (activeBpm * tempoScale.toDouble()).coerceIn(10.0, 600.0)
                                ticksPerSample = ((nextEffBpm / 60.0) * seq.ppq) / SAMPLE_RATE.toDouble()
                            }
                            if (ev is MidiEvent.BeatMarker &&
                                (ev.barIndex != lastReportedBar || ev.beatIndex != lastReportedBeat)
                            ) {
                                lastReportedBar = ev.barIndex
                                lastReportedBeat = ev.beatIndex
                                posBar = ev.barIndex
                                posBeat = ev.beatIndex
                                hasPosUpdate = true
                            }
                            eventCursor++
                        }

                        if (playbackMetronomeEnabled) {
                            if (metronomeSyncNeeded) {
                                metronomeCursor.reset(seq, targetTick)
                                metronomeSyncNeeded = false
                            }
                            while (
                                metronomeCursor.nextTick <= targetTick &&
                                metronomeCursor.nextTick < loopEndTick
                            ) {
                                activeMetronomeClick = if (metronomeCursor.nextIsDownbeat) accentClick else normalClick
                                metronomeClickPos = 0
                                metronomeCursor.advance(seq)
                            }
                        }

                        var mixed = renderSample()
                        val clickBuf = activeMetronomeClick
                        if (playbackMetronomeEnabled && clickBuf != null && metronomeClickPos < clickBuf.size) {
                            mixed += clickBuf[metronomeClickPos]
                            metronomeClickPos++
                        }
                        val limited = tanh(mixed * 0.65)
                        pcmBuffer[s] = (limited * 32767.0).roundToInt().coerceIn(-32767, 32767).toShort()
                        currentTick += ticksPerSample
                    }

                    if (!hasValidLoop && eventCursor >= events.size && currentTick >= seq.totalTicks) {
                        playing = false
                        eventCursor = 0
                        currentTick = 0.0
                        lastReportedBar = -1
                        lastReportedBeat = -1
                        metronomeCursor.reset(seq, 0L)
                        metronomeSyncNeeded = false
                        activeMetronomeClick = null
                        metronomeClickPos = 0
                        clearVoices(resetChannelState = true)
                        finishedNormally = true
                    }
                }
            }

            val activeTrack = track
            if (shouldStop || activeTrack == null) break

            val scaleCb = pendingScaleCallback
            val scaleVal = pendingScaleChange
            if (scaleCb != null && scaleVal != null) {
                scaleCb.invoke(scaleVal)
            }

            if (hasPosUpdate) {
                onPosition(posBar, posBeat)
            }

            if (playing && !closed && playGeneration == gen) {
                val written = runCatching {
                    activeTrack.write(pcmBuffer, 0, CHUNK_SAMPLES)
                }.getOrDefault(-1)
                if (written < 0) break
            } else if (finishedNormally) {
                try {
                    activeTrack.write(pcmBuffer, 0, CHUNK_SAMPLES)
                    activeTrack.pause()
                    activeTrack.flush()
                } catch (_: Throwable) {}
                onFinished()
                return
            }
        }
    }

    private fun runCountIn(
        seq: SequencedScore,
        track: AudioTrack,
        gen: Long,
    ) {
        var beatsRemaining = 4
        var beatIdx = 0
        var samplesUntilNextBeat = 0.0
        var activeClick: DoubleArray = accentClick
        var clickPos = accentClick.size

        while (playing && !closed && playGeneration == gen && (beatsRemaining > 0 || samplesUntilNextBeat > 0.0)) {
            val effBpm = (seq.tempoBpm * tempoScale.toDouble()).coerceIn(10.0, 600.0)
            val samplesPerBeat = (SAMPLE_RATE * 60.0) / effBpm
            var chunkSamples = 0

            for (s in 0 until CHUNK_SAMPLES) {
                if (samplesUntilNextBeat <= 0.0) {
                    if (beatsRemaining > 0) {
                        activeClick = if (beatIdx == 0) accentClick else normalClick
                        clickPos = 0
                        beatIdx++
                        beatsRemaining--
                        samplesUntilNextBeat += samplesPerBeat
                    } else {
                        break
                    }
                }

                val sample = if (clickPos < activeClick.size) {
                    val v = activeClick[clickPos]
                    clickPos++
                    v
                } else {
                    0.0
                }
                val limited = tanh(sample * 0.65)
                pcmBuffer[s] = (limited * 32767.0).roundToInt().coerceIn(-32767, 32767).toShort()
                samplesUntilNextBeat -= 1.0
                chunkSamples++
            }

            if (!playing || closed || playGeneration != gen) return
            if (chunkSamples > 0) {
                val written = runCatching {
                    track.write(pcmBuffer, 0, chunkSamples)
                }.getOrDefault(-1)
                if (written < 0) return
            }
        }
    }

    private fun dispatchEvent(ev: MidiEvent) {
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
                triggerVoice(ev.channel, ev.pitch, ev.velocity, ev.trackIndex)
            }
            is MidiEvent.NoteOff -> {
                releaseVoice(ev.channel, ev.pitch)
            }
            is MidiEvent.TempoChange -> {
                activeBpm = ev.tempoBpm.coerceAtLeast(1)
            }
            is MidiEvent.BeatMarker -> Unit
        }
    }

    private fun resolveBpmAtTick(seq: SequencedScore, targetTick: Long): Int {
        var bpm = seq.tempoBpm.coerceAtLeast(1)
        for (ev in seq.events) {
            if (ev.tick > targetTick) break
            if (ev is MidiEvent.TempoChange) {
                bpm = ev.tempoBpm.coerceAtLeast(1)
            }
        }
        return bpm
    }

    private fun triggerVoice(channel: Int, pitch: Int, velocity: Int, trackIndex: Int) {
        if (velocity <= 0) {
            releaseVoice(channel, pitch)
            return
        }
        if (mixState.effectiveGain(trackIndex) <= 0f) {
            return
        }
        val slot = allocateVoiceSlot()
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

        if (ch == 9) {
            slot.isPercussion = true
            slot.drumType = classifyDrum(pitch)
            slot.baseFreq = when (slot.drumType) {
                DRUM_KICK -> 135.0
                DRUM_SNARE -> 185.0
                DRUM_TOM -> 90.0 + ((pitch - 41).coerceIn(0, 12) * 11.0)
                else -> 0.0
            }
        } else {
            slot.isPercussion = false
            val baseFreq = 440.0 * 2.0.pow((pitch - 69) / 12.0)
            slot.baseFreq = baseFreq
            initKarplusStrongVoice(slot, baseFreq, pitch, slot.program)
        }
    }

    private fun initKarplusStrongVoice(
        slot: SynthVoice,
        baseFreq: Double,
        pitch: Int,
        program: Int,
    ) {
        val period = (SAMPLE_RATE / baseFreq).coerceIn(4.0, (MAX_DELAY_SAMPLES - 4).toDouble())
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
        slot.ksLoopGain = exp(-period / (SAMPLE_RATE * decayTau)).toFloat().coerceIn(0.95f, 0.9992f)
        slot.ksDampingBlend = dampBlend
        slot.ksIndex = 0
        slot.ksPrevSample = 0f

        var lp = 0f
        var sum = 0f
        for (i in 0 until MAX_DELAY_SAMPLES) {
            val noise = nextNoise().toFloat()
            lp += lpCoeff * (noise - lp)
            val fund = sin((TWO_PI * i) / period).toFloat()
            val sample = lp * (1f - fundMix) + fund * fundMix
            slot.delayLine[i] = sample
            sum += sample
        }
        val mean = sum / MAX_DELAY_SAMPLES
        for (i in 0 until MAX_DELAY_SAMPLES) {
            slot.delayLine[i] -= mean
        }
    }

    private fun releaseVoice(channel: Int, pitch: Int) {
        if (channel == 9) return
        for (v in voices) {
            if (v.active && !v.releasing && v.channel == channel && v.pitch == pitch) {
                v.releasing = true
                v.releaseSamples = 0
                break
            }
        }
    }

    private fun allocateVoiceSlot(): SynthVoice {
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

    private fun renderSample(): Double {
        var sum = 0.0
        for (v in voices) {
            if (!v.active) continue
            val sample = if (v.isPercussion) renderPercussion(v) else renderPitched(v)
            val mixGain = mixState.effectiveGain(v.trackIndex).toDouble()
            if (mixGain > 0.0) {
                val acc = if (fxProcessors.isEmpty()) null else fxSum[v.trackIndex]
                if (acc != null) acc[0] += sample * mixGain else sum += sample * mixGain
            }
            v.ageSamples++
            if (v.releasing) {
                v.releaseSamples++
                if (v.releaseSamples >= RELEASE_SAMPLES) {
                    v.active = false
                }
            }
        }
        for ((trackIdx, proc) in fxProcessors) {
            val acc = fxSum.getValue(trackIdx)
            proc.processFrame(acc[0].toFloat(), acc[0].toFloat())
            sum += (proc.outL + proc.outR) * 0.5
            acc[0] = 0.0
        }
        return sum
    }

    private fun renderPitched(v: SynthVoice): Double {
        val bendSemis = (channelPitchBends[v.channel] - 8192) / 2048.0
        val freq = (v.baseFreq * 2.0.pow(bendSemis / 12.0)).coerceAtLeast(22.0)
        val delaySamples = ((SAMPLE_RATE / freq) - 0.5).coerceIn(2.0, (MAX_DELAY_SAMPLES - 2).toDouble())

        var readPos = v.ksIndex.toDouble() - delaySamples
        if (readPos < 0.0) readPos += MAX_DELAY_SAMPLES
        val idx0 = readPos.toInt() % MAX_DELAY_SAMPLES
        val idx1 = (idx0 + 1) % MAX_DELAY_SAMPLES
        val frac = (readPos - readPos.toInt()).toFloat()
        val delayed = v.delayLine[idx0] * (1f - frac) + v.delayLine[idx1] * frac

        val twoPoint = 0.5f * (delayed + v.ksPrevSample)
        v.ksPrevSample = delayed
        val filtered = delayed * (1f - v.ksDampingBlend) + twoPoint * v.ksDampingBlend
        val effectiveLoopGain = if (v.releasing) v.ksLoopGain * 0.96f else v.ksLoopGain

        v.delayLine[v.ksIndex] = filtered * effectiveLoopGain
        v.ksIndex = (v.ksIndex + 1) % MAX_DELAY_SAMPLES

        val attack = (v.ageSamples / ATTACK_SAMPLES.toDouble()).coerceIn(0.0, 1.0)
        val releaseEnv = if (v.releasing) {
            (1.0 - (v.releaseSamples / RELEASE_SAMPLES.toDouble())).coerceIn(0.0, 1.0)
        } else {
            1.0
        }

        var wave = filtered.toDouble()
        if (v.program in 29..30) {
            wave = tanh(wave * 2.2) * 0.72
        }

        if (v.ageSamples >= MAX_PITCHED_SAMPLES) {
            v.active = false
        }
        return wave * v.velocityGain * attack * releaseEnv
    }

    private fun renderPercussion(v: SynthVoice): Double {
        val tSec = v.ageSamples / SAMPLE_RATE.toDouble()
        val noise = nextNoise()
        val hpNoise = noise - v.prevNoise
        v.prevNoise = noise

        val out: Double
        val alive: Boolean
        when (v.drumType) {
            DRUM_KICK -> {
                val freq = 48.0 + 88.0 * exp(-tSec / 0.03)
                v.phase += (TWO_PI * freq) / SAMPLE_RATE.toDouble()
                val env = exp(-tSec / 0.14)
                out = sin(v.phase) * env * 1.3
                alive = tSec < 0.40
            }
            DRUM_SNARE -> {
                v.phase += (TWO_PI * v.baseFreq) / SAMPLE_RATE.toDouble()
                val body = sin(v.phase) * exp(-tSec / 0.07)
                val snares = hpNoise * exp(-tSec / 0.13)
                out = (body * 0.6 + snares * 0.75)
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
                v.phase += (TWO_PI * v.baseFreq) / SAMPLE_RATE.toDouble()
                out = (sin(v.phase) * exp(-tSec / 0.16) + hpNoise * exp(-tSec / 0.02) * 0.25)
                alive = tSec < 0.45
            }
        }

        if (!alive) {
            v.active = false
        }
        return out * v.velocityGain
    }

    private fun nextNoise(): Double {
        var x = rngState
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        rngState = x
        return (x and 0xFFFF) / 32768.0 - 1.0
    }

    private fun classifyDrum(pitch: Int): Int = when (pitch) {
        35, 36 -> DRUM_KICK
        38, 40 -> DRUM_SNARE
        42, 44 -> DRUM_HIHAT_CLOSED
        46, 49, 51, 52, 55, 57, 59 -> DRUM_CYMBAL
        else -> DRUM_TOM
    }

    private fun clearVoices(resetChannelState: Boolean) {
        for (v in voices) {
            v.active = false
        }
        if (resetChannelState) {
            channelPrograms.fill(25)
            channelPitchBends.fill(8192)
        }
    }

    private fun replayProgramChangesUpToLocked(events: List<MidiEvent>, targetTick: Long) {
        for (ev in events) {
            if (ev.tick > targetTick) break
            if (ev is MidiEvent.ProgramChange && ev.channel in 0..15) {
                channelPrograms[ev.channel] = ev.program
            }
        }
    }

    private fun computeLoopRangeTicks(
        seq: SequencedScore?,
        startBar: Int?,
        endBar: Int?,
    ): Pair<Long, Long>? {
        if (seq == null || startBar == null || endBar == null) return null
        return seq.tickRangeForBars(startBar, endBar)
    }

    private fun findFirstEventIndexAtOrAfter(events: List<MidiEvent>, targetTick: Long): Int {
        var lo = 0
        var hi = events.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (events[mid].tick < targetTick) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }

    private fun ensureAudioTrack() {
        if (audioTrack != null) return
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(CHUNK_SAMPLES * 2)
        val bufSize = maxOf(minBuf, CHUNK_SAMPLES * 2 * 4)

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(bufSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private companion object {
        const val SAMPLE_RATE = 44100
        const val CHUNK_SAMPLES = 512
        const val MAX_VOICES = 24
        const val MAX_DELAY_SAMPLES = 2048
        const val MAX_PITCHED_SAMPLES = SAMPLE_RATE * 5
        const val ATTACK_SAMPLES = 132
        const val RELEASE_SAMPLES = 1102
        const val TWO_PI = 2.0 * PI

        const val DRUM_KICK = 0
        const val DRUM_SNARE = 1
        const val DRUM_HIHAT_CLOSED = 2
        const val DRUM_CYMBAL = 3
        const val DRUM_TOM = 4
        const val CLICK_DURATION_SEC = 0.018

        fun buildClick(freqHz: Double, amplitude: Double): DoubleArray {
            val count = (SAMPLE_RATE * CLICK_DURATION_SEC).roundToInt()
            val attackSamples = (SAMPLE_RATE * 0.0005).coerceAtLeast(1.0)
            return DoubleArray(count) { i ->
                val t = i / SAMPLE_RATE.toDouble()
                val attack = (i / attackSamples).coerceIn(0.0, 1.0)
                val decay = exp(-t / 0.0045)
                sin(TWO_PI * freqHz * t) * attack * decay * amplitude
            }
        }
    }
}
