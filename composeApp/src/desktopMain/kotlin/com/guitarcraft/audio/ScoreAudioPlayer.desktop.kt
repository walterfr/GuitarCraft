package com.guitarcraft.audio

import com.guitarcraft.i18n.tr
import java.io.File
import javax.sound.midi.MidiSystem
import javax.sound.midi.Soundbank
import javax.sound.midi.Synthesizer
import kotlin.math.roundToInt

actual class ScoreAudioPlayer {
    private val lock = Any()
    private var synth: Synthesizer? = null
    private var loadedSoundbank: Soundbank? = null
    private var customSoundFontFile: File? = null
    private var sequence: SequencedScore? = null
    private var trackChannels: Map<Int, Int> = emptyMap()

    @Volatile
    private var _loadedSoundFontName: String? = null

    actual val loadedSoundFontName: String?
        get() = _loadedSoundFontName

    // Gervill renders MIDI channels straight to the sound card, so per-track DSP is not possible in live playback.
    actual val trackFxLiveNote: String? = tr("Approximate reverb via MIDI CC91 during playback. EQ and Drive only apply to WAV export on desktop.")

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
    private var workerThread: Thread? = null

    @Volatile
    private var countInEnabled: Boolean = false

    @Volatile
    private var playbackMetronomeEnabled: Boolean = false

    private var speedTrainerConfig: SpeedTrainerConfig = SpeedTrainerConfig()
    private var speedTrainerCallback: ((Float) -> Unit)? = null
    private val metronomeCursor = MetronomeTickCursor()
    private var metronomeSyncNeeded: Boolean = false

    actual fun load(sequence: SequencedScore) {
        stop()
        synchronized(lock) {
            this.sequence = sequence
            this.trackChannels = buildTrackChannelMap(sequence)
            this.loopRangeTicks = computeLoopRangeTicks(sequence, loopStartBar, loopEndBar)
            this.eventCursor = 0
            this.currentTick = 0.0
            this.lastReportedBar = -1
            this.lastReportedBeat = -1
            this.metronomeCursor.reset(sequence, 0L)
            this.metronomeSyncNeeded = false
            this.activeBpm = sequence.tempoBpm.coerceAtLeast(1)
        }
    }

    actual fun play(onPosition: (barIndex: Int, beatIndex: Int) -> Unit, onFinished: () -> Unit) {
        val gen: Long
        val seq: SequencedScore?
        synchronized(lock) {
            if (closed) return
            seq = sequence
            if (seq == null || seq.events.isEmpty()) {
                playing = false
                null
            } else {
                if (playing) return
                ensureSynthesizerOpenLocked()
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
                val loopStart = loopRangeTicks?.takeIf { it.second > it.first }?.first
                val shouldCountIn = countInEnabled && (startTick == 0L || (loopStart != null && startTick == loopStart))
                replayProgramChangesUpToLocked(seq, startTick)
                applyReverbSendLocked(seq)
                playing = true
                playGeneration++
                gen = playGeneration
                val thread = Thread(
                    { runPlaybackLoop(seq, gen, shouldCountIn, onPosition, onFinished) },
                    "GuitarCRAFT-MidiPlayer",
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
        synchronized(lock) {
            if (!playing) return
            playing = false
            playGeneration++
        }
        allNotesOff(resetPitchBend = false)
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
            activeBpm = sequence?.tempoBpm?.coerceAtLeast(1) ?: 120
            threadToJoin = workerThread
            workerThread = null
        }
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try { threadToJoin.join(100) } catch (_: Throwable) {}
        }
        allNotesOff(resetPitchBend = true)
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
        allNotesOffLocked(resetPitchBend = true)
        replayProgramChangesUpToLocked(seq, targetTick)
    }

    actual fun setLoopRange(startBar: Int?, endBar: Int?) {
        synchronized(lock) {
            loopStartBar = startBar
            loopEndBar = endBar
            loopRangeTicks = computeLoopRangeTicks(sequence, startBar, endBar)
        }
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

    actual fun setMixState(mix: TrackMixState) {
        synchronized(lock) {
            val prevMix = mixState
            mixState = mix
            val activeSynth = synth
            val channels = activeSynth?.channels
            if (channels != null && trackChannels.isNotEmpty()) {
                val audibleChannels = HashSet<Int>()
                for ((trackIdx, ch) in trackChannels) {
                    if (mix.isAudible(trackIdx)) {
                        audibleChannels.add(ch)
                    }
                }
                for ((trackIdx, ch) in trackChannels) {
                    if (prevMix.isAudible(trackIdx) && !mix.isAudible(trackIdx) && ch !in audibleChannels) {
                        val channelObj = channels.getOrNull(ch)
                        if (channelObj != null) {
                            channelObj.allNotesOff()
                            channelObj.allSoundOff()
                        }
                    }
                }
            }
        }
    }

    actual fun loadSoundFont(path: String): Result<String> = runCatching {
        val file = File(path)
        require(file.isFile) { tr("SoundFont file not found: %1", path) }
        val soundbank = MidiSystem.getSoundbank(file)
        synchronized(lock) {
            check(!closed) { tr("Audio player is closed") }
            ensureSynthesizerOpenLocked()
            val activeSynth = synth ?: error(tr("MIDI synthesizer unavailable"))
            require(activeSynth.isSoundbankSupported(soundbank)) {
                tr("Unsupported SoundFont: %1", file.name)
            }
            val prevBank = loadedSoundbank
            if (prevBank != null) {
                try { activeSynth.unloadAllInstruments(prevBank) } catch (_: Throwable) {}
            } else {
                activeSynth.defaultSoundbank?.let { defBank ->
                    try { activeSynth.unloadAllInstruments(defBank) } catch (_: Throwable) {}
                }
            }
            activeSynth.loadAllInstruments(soundbank)
            loadedSoundbank = soundbank
            customSoundFontFile = file
            _loadedSoundFontName = file.name
            val seq = sequence
            if (seq != null) {
                replayProgramChangesUpToLocked(seq, currentTick.toLong())
            }
            file.name
        }
    }

    actual fun close() {
        stop()
        synchronized(lock) {
            closed = true
            val activeSynth = synth
            try { activeSynth?.close() } catch (_: Throwable) {}
            synth = null
            loadedSoundbank = null
        }
    }

    private fun runPlaybackLoop(
        seq: SequencedScore,
        gen: Long,
        shouldCountIn: Boolean,
        onPosition: (barIndex: Int, beatIndex: Int) -> Unit,
        onFinished: () -> Unit,
    ) {
        if (shouldCountIn) {
            runCountIn(seq, gen)
            if (!playing || closed || playGeneration != gen) return
        }

        var lastNs = System.nanoTime()
        var finishedNormally = false

        while (playing && !closed && playGeneration == gen) {
            val nowNs = System.nanoTime()
            val dtSec = ((nowNs - lastNs).coerceAtLeast(0L)) / 1_000_000_000.0
            lastNs = nowNs

            val effBpm = (activeBpm * tempoScale.toDouble()).coerceIn(10.0, 600.0)
            val ticksPerSec = (effBpm / 60.0) * seq.ppq

            var posBar = -1
            var posBeat = -1
            var hasPosUpdate = false
            var pendingScaleChange: Float? = null
            var pendingScaleCallback: ((Float) -> Unit)? = null

            var shouldStop = false
            synchronized(lock) {
                if (!playing || closed || playGeneration != gen) {
                    shouldStop = true
                } else {
                    currentTick += dtSec * ticksPerSec
                    val loop = loopRangeTicks
                    val loopTriggered = loop != null && loop.second > loop.first && currentTick >= loop.second
                    val targetTick = currentTick.toLong()
                    val activeSynth = synth
                    val channels = activeSynth?.channels

                    while (
                        eventCursor < seq.events.size &&
                        seq.events[eventCursor].tick <= targetTick &&
                        (!loopTriggered || seq.events[eventCursor].tick < loop!!.second)
                    ) {
                        val ev = seq.events[eventCursor]
                        when (ev) {
                            is MidiEvent.ProgramChange -> {
                                channels?.getOrNull(ev.channel)?.programChange(ev.program)
                            }
                            is MidiEvent.NoteOn -> {
                                val gain = mixState.effectiveGain(ev.trackIndex)
                                if (gain > 0f) {
                                    val scaledVel = (ev.velocity * gain).roundToInt().coerceIn(1, 127)
                                    channels?.getOrNull(ev.channel)?.noteOn(ev.pitch, scaledVel)
                                }
                            }
                            is MidiEvent.NoteOff -> {
                                channels?.getOrNull(ev.channel)?.noteOff(ev.pitch)
                            }
                            is MidiEvent.PitchBend -> {
                                channels?.getOrNull(ev.channel)?.pitchBend = ev.value
                            }
                            is MidiEvent.TempoChange -> {
                                activeBpm = ev.tempoBpm.coerceAtLeast(1)
                            }
                            is MidiEvent.BeatMarker -> {
                                if (ev.barIndex != lastReportedBar || ev.beatIndex != lastReportedBeat) {
                                    lastReportedBar = ev.barIndex
                                    lastReportedBeat = ev.beatIndex
                                    posBar = ev.barIndex
                                    posBeat = ev.beatIndex
                                    hasPosUpdate = true
                                }
                            }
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
                            (!loopTriggered || metronomeCursor.nextTick < loop!!.second)
                        ) {
                            val note = if (metronomeCursor.nextIsDownbeat) 76 else 77
                            val vel = if (metronomeCursor.nextIsDownbeat) 115 else 95
                            channels?.getOrNull(9)?.noteOn(note, vel)
                            metronomeCursor.advance(seq)
                        }
                    }

                    if (loopTriggered && loop != null) {
                        allNotesOffLocked(resetPitchBend = true)
                        currentTick = loop.first.toDouble()
                        eventCursor = findFirstEventIndexAtOrAfter(seq.events, loop.first)
                        activeBpm = resolveBpmAtTick(seq, loop.first)
                        lastReportedBar = -1
                        lastReportedBeat = -1
                        metronomeCursor.reset(seq, loop.first)
                        metronomeSyncNeeded = false
                        replayProgramChangesUpToLocked(seq, loop.first)
                        val trainer = speedTrainerConfig
                        if (trainer.enabled) {
                            val nextScale = trainer.nextScale(tempoScale).coerceIn(0.25f, 3.0f)
                            tempoScale = nextScale
                            pendingScaleChange = nextScale
                            pendingScaleCallback = speedTrainerCallback
                        }
                    } else if (eventCursor >= seq.events.size && currentTick >= seq.totalTicks) {
                        playing = false
                        eventCursor = 0
                        currentTick = 0.0
                        lastReportedBar = -1
                        lastReportedBeat = -1
                        metronomeCursor.reset(seq, 0L)
                        metronomeSyncNeeded = false
                        finishedNormally = true
                    }
                }
            }
            if (shouldStop) break

            val scaleCb = pendingScaleCallback
            val scaleVal = pendingScaleChange
            if (scaleCb != null && scaleVal != null) {
                scaleCb.invoke(scaleVal)
            }

            if (hasPosUpdate) {
                onPosition(posBar, posBeat)
            }

            if (finishedNormally) {
                allNotesOff(resetPitchBend = true)
                onFinished()
                return
            }

            try {
                Thread.sleep(2L)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun runCountIn(seq: SequencedScore, gen: Long) {
        for (beat in 0 until 4) {
            if (!playing || closed || playGeneration != gen) return
            val note = if (beat == 0) 76 else 77
            val vel = if (beat == 0) 115 else 95
            synchronized(lock) {
                val activeSynth = synth
                if (playing && !closed && playGeneration == gen && activeSynth != null) {
                    activeSynth.channels?.getOrNull(9)?.noteOn(note, vel)
                }
            }
            val beatStartNs = System.nanoTime()
            while (playing && !closed && playGeneration == gen) {
                val effBpm = (activeBpm * tempoScale.toDouble()).coerceIn(10.0, 600.0)
                val beatDurationNs = ((60.0 / effBpm) * 1_000_000_000.0).toLong()
                val elapsedNs = System.nanoTime() - beatStartNs
                if (elapsedNs >= beatDurationNs) break
                val remainingMs = ((beatDurationNs - elapsedNs) / 1_000_000L).coerceIn(1L, 5L)
                try {
                    Thread.sleep(remainingMs)
                } catch (_: InterruptedException) {
                    return
                }
            }
            synchronized(lock) {
                val activeSynth = synth
                activeSynth?.channels?.getOrNull(9)?.noteOff(note)
            }
        }
    }

    /** Maps each track's fx reverb (0..1) to MIDI CC91 on its channel: 40 (GM default) when off, up to 127. */
    private fun applyReverbSendLocked(seq: SequencedScore) {
        val channels = synth?.channels ?: return
        for ((trackIdx, ch) in trackChannels) {
            val mix = seq.trackFx[trackIdx]?.reverb?.coerceIn(0f, 1f) ?: 0f
            channels.getOrNull(ch)?.controlChange(91, if (mix > 0f) (40 + mix * 87).roundToInt() else 40)
        }
    }

    private fun ensureSynthesizerOpenLocked() {
        val existing = synth
        if (existing != null && existing.isOpen) return
        try {
            val s = MidiSystem.getSynthesizer()
            s.open()
            val sf2 = customSoundFontFile?.takeIf { it.isFile } ?: findSoundFont()
            if (sf2 != null) {
                try {
                    val soundbank = MidiSystem.getSoundbank(sf2)
                    if (s.isSoundbankSupported(soundbank)) {
                        s.defaultSoundbank?.let { s.unloadAllInstruments(it) }
                        s.loadAllInstruments(soundbank)
                        loadedSoundbank = soundbank
                        _loadedSoundFontName = sf2.name
                    }
                } catch (_: Throwable) {}
            }
            synth = s
        } catch (_: Throwable) {}
    }

    private fun findSoundFont(): File? {
        val dirs = listOf(File("soundfonts"), File("../soundfonts"))
        for (dir in dirs) {
            if (!dir.isDirectory) continue
            val sf2 = dir.listFiles()?.firstOrNull {
                it.isFile && it.name.endsWith(".sf2", ignoreCase = true)
            }
            if (sf2 != null) return sf2
        }
        return null
    }

    private fun allNotesOff(resetPitchBend: Boolean) {
        synchronized(lock) {
            allNotesOffLocked(resetPitchBend)
        }
    }

    private fun allNotesOffLocked(resetPitchBend: Boolean) {
        val activeSynth = synth ?: return
        val channels = activeSynth.channels ?: return
        for (ch in channels) {
            if (ch != null) {
                ch.allNotesOff()
                ch.allSoundOff()
                if (resetPitchBend) {
                    ch.pitchBend = 8192
                }
            }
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

    private fun replayProgramChangesUpToLocked(seq: SequencedScore, targetTick: Long) {
        val activeSynth = synth ?: return
        val channels = activeSynth.channels ?: return
        val latestProgramByChannel = HashMap<Int, Int>()
        for (ev in seq.events) {
            if (ev.tick > targetTick) break
            if (ev is MidiEvent.ProgramChange) {
                latestProgramByChannel[ev.channel] = ev.program
            }
        }
        for ((ch, prog) in latestProgramByChannel) {
            channels.getOrNull(ch)?.programChange(prog)
        }
    }

    private fun buildTrackChannelMap(seq: SequencedScore): Map<Int, Int> {
        val map = LinkedHashMap<Int, Int>()
        for (ev in seq.events) {
            when (ev) {
                is MidiEvent.ProgramChange -> map[ev.trackIndex] = ev.channel
                is MidiEvent.NoteOn -> map.putIfAbsent(ev.trackIndex, ev.channel)
                else -> Unit
            }
        }
        return map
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
}
