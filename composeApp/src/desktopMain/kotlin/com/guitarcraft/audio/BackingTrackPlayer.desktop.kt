package com.guitarcraft.audio

import com.guitarcraft.i18n.tr
import java.io.File
import java.net.URI
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.BooleanControl
import javax.sound.sampled.Clip
import javax.sound.sampled.FloatControl
import kotlin.math.log10

actual class BackingTrackPlayer {
    private val lock = Any()
    private var clip: Clip? = null

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var _loadedName: String? = null

    @Volatile
    private var _volume: Float = 0.85f

    @Volatile
    private var _offsetMs: Long = 0L

    actual val loadedName: String?
        get() = _loadedName

    actual val isLoaded: Boolean
        get() = synchronized(lock) { clip != null }

    actual val volume: Float
        get() = _volume

    actual val offsetMs: Long
        get() = _offsetMs

    actual fun load(pathOrUri: String): Result<String> = runCatching {
        val file = resolveLocalFile(pathOrUri)
        require(file.isFile) { tr("Backing track file not found: %1", pathOrUri) }

        val newClip = openClipFromFile(file)
        val oldClip: Clip?
        synchronized(lock) {
            check(!closed) {
                try { newClip.close() } catch (_: Throwable) {}
                "BackingTrackPlayer is closed"
            }
            oldClip = clip
            clip = newClip
            _loadedName = file.name
            applyVolumeLocked(newClip, _volume)
        }
        if (oldClip != null) {
            try { oldClip.stop() } catch (_: Throwable) {}
            try { oldClip.close() } catch (_: Throwable) {}
        }
        file.name
    }

    actual fun playFromMs(positionMs: Long) {
        synchronized(lock) {
            if (closed) return
            val activeClip = clip ?: return
            val targetUs = ((positionMs + _offsetMs).coerceAtLeast(0L) * 1000L)
            val lengthUs = activeClip.microsecondLength
            try {
                activeClip.stop()
                if (lengthUs > 0L && targetUs >= lengthUs) {
                    activeClip.microsecondPosition = lengthUs
                } else {
                    activeClip.microsecondPosition = targetUs
                    applyVolumeLocked(activeClip, _volume)
                    activeClip.start()
                }
            } catch (_: Throwable) {}
        }
    }

    actual fun pause() {
        synchronized(lock) {
            try { clip?.stop() } catch (_: Throwable) {}
        }
    }

    actual fun stop() {
        synchronized(lock) {
            val activeClip = clip ?: return
            try {
                activeClip.stop()
                activeClip.microsecondPosition = 0L
            } catch (_: Throwable) {}
        }
    }

    actual fun setVolume(vol: Float) {
        val clamped = vol.coerceIn(0f, 1f)
        synchronized(lock) {
            _volume = clamped
            val activeClip = clip
            if (activeClip != null) {
                applyVolumeLocked(activeClip, clamped)
            }
        }
    }

    actual fun setOffsetMs(ms: Long) {
        synchronized(lock) {
            _offsetMs = ms
        }
    }

    actual fun clear() {
        val toClose: Clip?
        synchronized(lock) {
            toClose = clip
            clip = null
            _loadedName = null
        }
        if (toClose != null) {
            try { toClose.stop() } catch (_: Throwable) {}
            try { toClose.close() } catch (_: Throwable) {}
        }
    }

    actual fun close() {
        synchronized(lock) {
            closed = true
        }
        clear()
    }

    private fun resolveLocalFile(pathOrUri: String): File {
        if (pathOrUri.startsWith("file://", ignoreCase = true)) {
            val parsed = runCatching { File(URI(pathOrUri)) }.getOrNull()
            if (parsed != null) return parsed
        }
        return File(pathOrUri)
    }

    private fun openClipFromFile(file: File): Clip {
        val rawStream: AudioInputStream = AudioSystem.getAudioInputStream(file)
        return rawStream.use { source ->
            val baseFormat = source.format
            val needsConversion = baseFormat.encoding != AudioFormat.Encoding.PCM_SIGNED ||
                baseFormat.sampleSizeInBits != 16 ||
                baseFormat.isBigEndian ||
                baseFormat.channels <= 0

            val pcmStream = if (needsConversion) {
                val channels = baseFormat.channels.coerceAtLeast(1)
                val targetFormat = AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    baseFormat.sampleRate,
                    16,
                    channels,
                    channels * 2,
                    baseFormat.sampleRate,
                    false,
                )
                AudioSystem.getAudioInputStream(targetFormat, source)
            } else {
                source
            }

            pcmStream.use { stream ->
                val openedClip = AudioSystem.getClip()
                try {
                    openedClip.open(stream)
                    openedClip
                } catch (t: Throwable) {
                    try { openedClip.close() } catch (_: Throwable) {}
                    throw t
                }
            }
        }
    }

    private fun applyVolumeLocked(targetClip: Clip, vol: Float) {
        try {
            if (targetClip.isControlSupported(BooleanControl.Type.MUTE)) {
                val mute = targetClip.getControl(BooleanControl.Type.MUTE) as BooleanControl
                mute.value = vol <= 0.0001f
            }
            if (targetClip.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                val gain = targetClip.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl
                if (vol <= 0.0001f) {
                    gain.value = gain.minimum
                } else {
                    val dB = (20.0 * log10(vol.toDouble())).toFloat()
                    gain.value = dB.coerceIn(gain.minimum, gain.maximum)
                }
            }
        } catch (_: Throwable) {}
    }
}
