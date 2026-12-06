package com.guitarcraft.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import java.io.File
import java.io.FileInputStream

actual class BackingTrackPlayer {
    private val lock = Any()
    private var mediaPlayer: MediaPlayer? = null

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
        get() = synchronized(lock) { mediaPlayer != null }

    actual val volume: Float
        get() = _volume

    actual val offsetMs: Long
        get() = _offsetMs

    actual fun load(pathOrUri: String): Result<String> = runCatching {
        val player = MediaPlayer()
        val displayName: String
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            val resolvedFile = resolveLocalFile(pathOrUri)
            if (resolvedFile != null && resolvedFile.isFile) {
                FileInputStream(resolvedFile).use { fis ->
                    player.setDataSource(fis.fd)
                }
                displayName = resolvedFile.name
            } else {
                player.setDataSource(pathOrUri)
                displayName = Uri.parse(pathOrUri)
                    .lastPathSegment
                    ?.substringAfterLast('/')
                    ?.takeIf { it.isNotBlank() }
                    ?: pathOrUri
            }
            player.prepare()
            player.setVolume(_volume, _volume)
        } catch (t: Throwable) {
            releaseSafely(player)
            throw t
        }

        val oldPlayer: MediaPlayer?
        synchronized(lock) {
            if (closed) {
                releaseSafely(player)
                error("BackingTrackPlayer is closed")
            }
            oldPlayer = mediaPlayer
            mediaPlayer = player
            _loadedName = displayName
        }
        if (oldPlayer != null) {
            releaseSafely(oldPlayer)
        }
        displayName
    }

    actual fun playFromMs(positionMs: Long) {
        synchronized(lock) {
            if (closed) return
            val player = mediaPlayer ?: return
            val targetMs = (positionMs + _offsetMs).coerceAtLeast(0L)
            try {
                val durationMs = runCatching { player.duration }.getOrDefault(0)
                if (durationMs > 0 && targetMs >= durationMs.toLong()) {
                    if (player.isPlaying) {
                        player.pause()
                    }
                    player.seekTo(durationMs)
                } else {
                    player.seekTo(targetMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
                    player.setVolume(_volume, _volume)
                    if (!player.isPlaying) {
                        player.start()
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    actual fun pause() {
        synchronized(lock) {
            val player = mediaPlayer ?: return
            try {
                if (player.isPlaying) {
                    player.pause()
                }
            } catch (_: Throwable) {
            }
        }
    }

    actual fun stop() {
        synchronized(lock) {
            val player = mediaPlayer ?: return
            try {
                if (player.isPlaying) {
                    player.pause()
                }
                player.seekTo(0)
            } catch (_: Throwable) {
            }
        }
    }

    actual fun setVolume(vol: Float) {
        val clamped = vol.coerceIn(0f, 1f)
        synchronized(lock) {
            _volume = clamped
            val player = mediaPlayer ?: return
            try {
                player.setVolume(clamped, clamped)
            } catch (_: Throwable) {
            }
        }
    }

    actual fun setOffsetMs(ms: Long) {
        synchronized(lock) {
            _offsetMs = ms
        }
    }

    actual fun clear() {
        val oldPlayer: MediaPlayer?
        synchronized(lock) {
            oldPlayer = mediaPlayer
            mediaPlayer = null
            _loadedName = null
        }
        if (oldPlayer != null) {
            releaseSafely(oldPlayer)
        }
    }

    actual fun close() {
        synchronized(lock) {
            closed = true
        }
        clear()
    }

    private fun resolveLocalFile(pathOrUri: String): File? {
        if (pathOrUri.startsWith("file://", ignoreCase = true)) {
            val parsedPath = runCatching { Uri.parse(pathOrUri).path }.getOrNull()
            if (!parsedPath.isNullOrBlank()) {
                return File(parsedPath)
            }
        }
        if (!pathOrUri.contains("://")) {
            return File(pathOrUri)
        }
        return null
    }

    private fun releaseSafely(player: MediaPlayer) {
        try {
            if (player.isPlaying) {
                player.stop()
            }
        } catch (_: Throwable) {
        }
        try {
            player.reset()
        } catch (_: Throwable) {
        }
        try {
            player.release()
        } catch (_: Throwable) {
        }
    }
}
