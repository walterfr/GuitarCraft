package com.guitarcraft.audio

import kotlin.math.roundToLong

data class SpeedTrainerConfig(
    val enabled: Boolean = false,
    val startScale: Float = 0.6f,
    val endScale: Float = 1.0f,
    val stepScale: Float = 0.05f,
) {
    fun nextScale(currentScale: Float): Float {
        if (!enabled) return currentScale
        return (currentScale + stepScale).coerceAtMost(endScale)
    }
}

fun formatPlaybackTime(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    val minStr = if (minutes < 10L) "0$minutes" else "$minutes"
    val secStr = if (seconds < 10L) "0$seconds" else "$seconds"
    return "$minStr:$secStr"
}

fun ticksToMs(
    ticks: Long,
    tempoBpm: Int,
    ppq: Int = PPQ,
    tempoScale: Float = 1.0f,
): Long {
    val clampedTicks = ticks.coerceAtLeast(0L)
    if (clampedTicks == 0L) return 0L
    val effBpm = tempoBpm.coerceAtLeast(1) * tempoScale.toDouble().coerceAtLeast(0.01)
    val safePpq = ppq.coerceAtLeast(1).toDouble()
    return ((clampedTicks.toDouble() / safePpq) * (60_000.0 / effBpm)).roundToLong()
}
