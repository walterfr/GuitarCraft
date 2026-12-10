package com.guitarcraft.tools

import com.guitarcraft.i18n.tr
import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

actual class MetronomePlayer {
    private val lock = Any()
    private var audioTrack: AudioTrack? = null
    private var workerThread: Thread? = null

    @Volatile
    private var running: Boolean = false

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var generation: Long = 0L

    @Volatile
    private var bpm: Int = 120

    @Volatile
    private var beatsPerBar: Int = 4

    private val accentClick: ShortArray = buildClick(freqHz = 1200.0, amplitude = 0.85)
    private val normalClick: ShortArray = buildClick(freqHz = 800.0, amplitude = 0.58)

    actual fun start(bpm: Int, beatsPerBar: Int, onBeat: (beatInBar: Int) -> Unit) {
        stop()
        val gen: Long
        val activeTrack: AudioTrack
        synchronized(lock) {
            if (closed) return
            this.bpm = bpm.coerceIn(40, 240)
            this.beatsPerBar = beatsPerBar.coerceIn(1, 12)
            val createdTrack = runCatching { ensureAudioTrackLocked() }.getOrNull() ?: return
            if (createdTrack.state != AudioTrack.STATE_INITIALIZED) {
                try { createdTrack.release() } catch (_: Throwable) {}
                audioTrack = null
                return
            }
            activeTrack = createdTrack
            try { activeTrack.play() } catch (_: Throwable) {}
            running = true
            generation++
            gen = generation
            val thread = Thread(
                { runLoop(activeTrack, gen, onBeat) },
                "GuitarCraft-AndroidMetronome",
            ).apply {
                isDaemon = true
            }
            workerThread = thread
            thread.start()
        }
    }

    actual fun updateBpm(bpm: Int) {
        this.bpm = bpm.coerceIn(40, 240)
    }

    actual fun updateBeatsPerBar(beatsPerBar: Int) {
        this.beatsPerBar = beatsPerBar.coerceIn(1, 12)
    }

    actual fun stop() {
        val threadToJoin: Thread?
        val trackToPause: AudioTrack?
        synchronized(lock) {
            running = false
            generation++
            threadToJoin = workerThread
            workerThread = null
            trackToPause = audioTrack
        }
        if (trackToPause != null) {
            try {
                trackToPause.pause()
                trackToPause.flush()
            } catch (_: Throwable) {}
        }
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try { threadToJoin.join(150) } catch (_: Throwable) {}
        }
    }

    actual fun close() {
        stop()
        val trackToRelease: AudioTrack?
        synchronized(lock) {
            closed = true
            trackToRelease = audioTrack
            audioTrack = null
        }
        if (trackToRelease != null) {
            try { trackToRelease.release() } catch (_: Throwable) {}
        }
    }

    private fun ensureAudioTrackLocked(): AudioTrack {
        val existing = audioTrack
        if (existing != null && existing.state == AudioTrack.STATE_INITIALIZED) {
            return existing
        }
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).let { if (it > 0) it else CHUNK_SAMPLES * 2 }
        val bufSize = maxOf(minBuf, CHUNK_SAMPLES * 2 * 4)

        val built = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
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
        audioTrack = built
        return built
    }

    private fun runLoop(
        track: AudioTrack,
        gen: Long,
        onBeat: (beatInBar: Int) -> Unit,
    ) {
        val pcmBuf = ShortArray(CHUNK_SAMPLES)
        var samplesUntilNextBeat = 0.0
        var beatIndex = 0
        var clickPos = accentClick.size
        var activeClick = accentClick

        while (running && !closed && generation == gen) {
            val curBpm = bpm.coerceIn(40, 240)
            val curBeats = beatsPerBar.coerceIn(1, 12)
            val samplesPerBeat = (SAMPLE_RATE * 60.0) / curBpm.toDouble()
            var triggeredBeat = -1

            for (s in 0 until CHUNK_SAMPLES) {
                if (samplesUntilNextBeat <= 0.0) {
                    val beat = beatIndex % curBeats
                    activeClick = if (beat == 0) accentClick else normalClick
                    clickPos = 0
                    triggeredBeat = beat
                    beatIndex = (beat + 1) % curBeats
                    samplesUntilNextBeat += samplesPerBeat
                }

                pcmBuf[s] = if (clickPos < activeClick.size) {
                    val v = activeClick[clickPos]
                    clickPos++
                    v
                } else {
                    0
                }
                samplesUntilNextBeat -= 1.0
            }

            if (triggeredBeat >= 0 && running && !closed && generation == gen) {
                onBeat(triggeredBeat)
            }

            val written = runCatching {
                track.write(pcmBuf, 0, CHUNK_SAMPLES)
            }.getOrDefault(-1)
            if (written < 0) break
        }
    }

    private companion object {
        const val SAMPLE_RATE = 44100
        const val CHUNK_SAMPLES = 256
        const val CLICK_DURATION_SEC = 0.018

        fun buildClick(freqHz: Double, amplitude: Double): ShortArray {
            val count = (SAMPLE_RATE * CLICK_DURATION_SEC).roundToInt()
            val attackSamples = (SAMPLE_RATE * 0.0005).coerceAtLeast(1.0)
            return ShortArray(count) { i ->
                val t = i / SAMPLE_RATE.toDouble()
                val attack = (i / attackSamples).coerceIn(0.0, 1.0)
                val decay = exp(-t / 0.0045)
                val valDouble = sin(2.0 * PI * freqHz * t) * attack * decay * amplitude
                (valDouble * 32767.0).roundToInt().coerceIn(-32767, 32767).toShort()
            }
        }
    }
}

actual class MicPitchCapturer {
    private val lock = Any()
    private val detector = YinPitchDetector(sampleRate = SAMPLE_RATE)
    private var audioRecord: AudioRecord? = null
    private var workerThread: Thread? = null

    @Volatile
    private var running: Boolean = false

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var generation: Long = 0L

    @SuppressLint("MissingPermission")
    actual fun start(onReading: (TunerReading?) -> Unit, onError: (String) -> Unit) {
        stop()
        val gen: Long
        var initError: String? = null

        synchronized(lock) {
            if (closed) return
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).let { if (it > 0) it else BUFFER_SAMPLES * 2 }
            val bufSize = maxOf(minBuf, BUFFER_SAMPLES * 4)

            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize,
                )
            } catch (_: SecurityException) {
                initError = PERMISSION_ERROR_MSG
                null
            } catch (e: Exception) {
                initError = e.message ?: PERMISSION_ERROR_MSG
                null
            }

            if (record != null) {
                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    try { record.release() } catch (_: Throwable) {}
                    initError = PERMISSION_ERROR_MSG
                } else {
                    val started = try {
                        record.startRecording()
                        true
                    } catch (_: SecurityException) {
                        try { record.release() } catch (_: Throwable) {}
                        initError = PERMISSION_ERROR_MSG
                        false
                    } catch (e: Exception) {
                        try { record.release() } catch (_: Throwable) {}
                        initError = e.message ?: PERMISSION_ERROR_MSG
                        false
                    }

                    if (started) {
                        audioRecord = record
                        running = true
                        generation++
                        gen = generation
                        val thread = Thread(
                            { runCaptureLoop(record, gen, onReading, onError) },
                            "GuitarCraft-AndroidTuner",
                        ).apply {
                            isDaemon = true
                        }
                        workerThread = thread
                        thread.start()
                        return
                    }
                }
            }
        }

        onError(initError ?: PERMISSION_ERROR_MSG)
    }

    actual fun stop() {
        val threadToJoin: Thread?
        val recToStop: AudioRecord?
        synchronized(lock) {
            running = false
            generation++
            recToStop = audioRecord
            audioRecord = null
            threadToJoin = workerThread
            workerThread = null
        }
        if (recToStop != null) {
            try {
                recToStop.stop()
                recToStop.release()
            } catch (_: Throwable) {}
        }
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try { threadToJoin.join(200) } catch (_: Throwable) {}
        }
    }

    actual fun close() {
        synchronized(lock) {
            closed = true
        }
        stop()
    }

    private fun runCaptureLoop(
        record: AudioRecord,
        gen: Long,
        onReading: (TunerReading?) -> Unit,
        onError: (String) -> Unit,
    ) {
        val shortBuf = ShortArray(BUFFER_SAMPLES)
        val floatBuf = FloatArray(BUFFER_SAMPLES)

        while (running && !closed && generation == gen) {
            var offset = 0
            var readFailed = false
            while (offset < BUFFER_SAMPLES && running && !closed && generation == gen) {
                val read = try {
                    record.read(shortBuf, offset, BUFFER_SAMPLES - offset)
                } catch (_: SecurityException) {
                    if (running && !closed && generation == gen) {
                        onError(PERMISSION_ERROR_MSG)
                    }
                    readFailed = true
                    -1
                } catch (e: Exception) {
                    if (running && !closed && generation == gen) {
                        onError(e.message ?: PERMISSION_ERROR_MSG)
                    }
                    readFailed = true
                    -1
                }
                if (read <= 0) {
                    if (read < 0 && running && !closed && generation == gen && !readFailed) {
                        onError(tr("Microphone capture failed (code %1)", read))
                    }
                    readFailed = true
                    break
                }
                offset += read
            }
            if (readFailed || !running || closed || generation != gen) break

            for (i in 0 until BUFFER_SAMPLES) {
                floatBuf[i] = shortBuf[i] / 32768f
            }

            val reading = detector.detect(floatBuf)
            if (running && !closed && generation == gen) {
                onReading(reading)
            }
        }
    }

    private companion object {
        const val SAMPLE_RATE = 44100
        const val BUFFER_SAMPLES = 2048
        val PERMISSION_ERROR_MSG: String get() = tr("Microphone permission required")
    }
}
