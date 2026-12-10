package com.guitarcraft.tools

import com.guitarcraft.i18n.tr
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

actual class MetronomePlayer {
    private val lock = Any()
    private var line: SourceDataLine? = null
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
        val openedLine: SourceDataLine
        synchronized(lock) {
            if (closed) return
            this.bpm = bpm.coerceIn(40, 240)
            this.beatsPerBar = beatsPerBar.coerceIn(1, 12)
            val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)
            val audioLine = try {
                AudioSystem.getSourceDataLine(format).apply {
                    open(format, LINE_BUFFER_BYTES)
                    start()
                }
            } catch (_: LineUnavailableException) {
                return
            } catch (_: Exception) {
                return
            }
            line = audioLine
            openedLine = audioLine
            running = true
            generation++
            gen = generation
            val thread = Thread(
                { runLoop(openedLine, gen, onBeat) },
                "GuitarCraft-DesktopMetronome",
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
        val activeLine: SourceDataLine?
        synchronized(lock) {
            running = false
            generation++
            activeLine = line
            line = null
            threadToJoin = workerThread
            workerThread = null
        }
        if (activeLine != null) {
            try {
                activeLine.stop()
                activeLine.flush()
                activeLine.close()
            } catch (_: Throwable) {}
        }
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try { threadToJoin.join(150) } catch (_: Throwable) {}
        }
    }

    actual fun close() {
        synchronized(lock) {
            closed = true
        }
        stop()
    }

    private fun runLoop(
        audioLine: SourceDataLine,
        gen: Long,
        onBeat: (beatInBar: Int) -> Unit,
    ) {
        val byteBuf = ByteArray(CHUNK_SAMPLES * 2)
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

                val sample: Short = if (clickPos < activeClick.size) {
                    val v = activeClick[clickPos]
                    clickPos++
                    v
                } else {
                    0
                }
                val idx = s * 2
                byteBuf[idx] = (sample.toInt() and 0xFF).toByte()
                byteBuf[idx + 1] = ((sample.toInt() ushr 8) and 0xFF).toByte()
                samplesUntilNextBeat -= 1.0
            }

            if (triggeredBeat >= 0 && running && !closed && generation == gen) {
                onBeat(triggeredBeat)
            }

            val ok = runCatching {
                audioLine.write(byteBuf, 0, byteBuf.size)
                true
            }.getOrDefault(false)
            if (!ok) break
        }
    }

    private companion object {
        const val SAMPLE_RATE = 44100
        const val CHUNK_SAMPLES = 256
        const val LINE_BUFFER_BYTES = 4096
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
    private var line: TargetDataLine? = null
    private var workerThread: Thread? = null

    @Volatile
    private var running: Boolean = false

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var generation: Long = 0L

    actual fun start(onReading: (TunerReading?) -> Unit, onError: (String) -> Unit) {
        stop()
        val gen: Long
        val openedLine: TargetDataLine
        synchronized(lock) {
            if (closed) return
            val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)
            val captureLine = try {
                AudioSystem.getTargetDataLine(format).apply {
                    open(format, BUFFER_SAMPLES * 4)
                    start()
                }
            } catch (e: LineUnavailableException) {
                onError(e.message ?: tr("Microphone unavailable"))
                return
            } catch (e: Exception) {
                onError(e.message ?: tr("Error starting audio capture"))
                return
            }
            line = captureLine
            openedLine = captureLine
            running = true
            generation++
            gen = generation
            val thread = Thread(
                { runCaptureLoop(openedLine, gen, onReading, onError) },
                "GuitarCraft-DesktopTuner",
            ).apply {
                isDaemon = true
            }
            workerThread = thread
            thread.start()
        }
    }

    actual fun stop() {
        val threadToJoin: Thread?
        val activeLine: TargetDataLine?
        synchronized(lock) {
            running = false
            generation++
            activeLine = line
            line = null
            threadToJoin = workerThread
            workerThread = null
        }
        if (activeLine != null) {
            try {
                activeLine.stop()
                activeLine.close()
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
        captureLine: TargetDataLine,
        gen: Long,
        onReading: (TunerReading?) -> Unit,
        onError: (String) -> Unit,
    ) {
        val byteBuf = ByteArray(BUFFER_SAMPLES * 2)
        val floatBuf = FloatArray(BUFFER_SAMPLES)

        while (running && !closed && generation == gen) {
            var offset = 0
            var readFailed = false
            while (offset < byteBuf.size && running && !closed && generation == gen) {
                val read = try {
                    captureLine.read(byteBuf, offset, byteBuf.size - offset)
                } catch (e: Exception) {
                    if (running && !closed && generation == gen) {
                        onError(e.message ?: tr("Error reading microphone"))
                    }
                    readFailed = true
                    -1
                }
                if (read <= 0) {
                    if (read < 0 && running && !closed && generation == gen && !readFailed) {
                        onError(tr("Microphone capture failed"))
                    }
                    readFailed = true
                    break
                }
                offset += read
            }
            if (readFailed || !running || closed || generation != gen) break

            for (i in 0 until BUFFER_SAMPLES) {
                val lo = byteBuf[i * 2].toInt() and 0xFF
                val hi = byteBuf[i * 2 + 1].toInt()
                val sample = (hi shl 8) or lo
                floatBuf[i] = sample / 32768f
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
    }
}
