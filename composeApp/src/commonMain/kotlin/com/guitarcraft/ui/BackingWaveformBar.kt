package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private val BACKING_BAR_BG = Color(0xFF141922)
private val BACKING_CHIP_BG = Color(0xFF1E2532)
private val BACKING_BORDER = Color(0xFF2C3546)
private val BACKING_AMBER = Color(0xFFE8A23A)
private val BACKING_UNPLAYED = Color(0xFF4B5563)
private val BACKING_MUTED = Color(0xFF9CA3AF)
private val BACKING_DANGER = Color(0xFFF87171)

@Composable
fun BackingWaveformBar(
    trackName: String,
    peaks: List<Float>,
    progress: Float,
    offsetMs: Long,
    volume: Float,
    onSeekFraction: (Float) -> Unit,
    onAdjustOffset: (Long) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clampedProgress = progress.coerceIn(0f, 1f)
    val volumePct = (volume.coerceAtLeast(0f) * 100f).roundToInt()
    val latestSeek = rememberUpdatedState(onSeekFraction)

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = BACKING_BAR_BG,
        border = BorderStroke(1.dp, BACKING_BORDER),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = StudioIcons.AudioWaveform,
                contentDescription = "Backing Track",
                tint = BACKING_AMBER,
                modifier = Modifier.size(16.dp),
            )

            Text(
                text = trackName.ifBlank { "Backing Track" },
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(min = 64.dp, max = 160.dp),
            )

            // Clickable & scrubbable waveform / fallback progress bar
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(26.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF0E1218))
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            val width = size.width.toFloat().coerceAtLeast(1f)
                            latestSeek.value((down.position.x / width).coerceIn(0f, 1f))
                            drag(down.id) { change ->
                                change.consume()
                                latestSeek.value((change.position.x / width).coerceIn(0f, 1f))
                            }
                        }
                    },
            ) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas

                val playX = clampedProgress * w
                if (peaks.isEmpty()) {
                    // Clean fallback progress bar for compressed Android URIs without PCM peaks
                    val barH = 6.dp.toPx().coerceAtMost(h * 0.5f)
                    val top = (h - barH) / 2f
                    val radius = CornerRadius(barH / 2f, barH / 2f)
                    drawRoundRect(
                        color = BACKING_UNPLAYED,
                        topLeft = Offset(0f, top),
                        size = Size(w, barH),
                        cornerRadius = radius,
                    )
                    if (playX > 0f) {
                        drawRoundRect(
                            color = BACKING_AMBER,
                            topLeft = Offset(0f, top),
                            size = Size(playX, barH),
                            cornerRadius = radius,
                        )
                    }
                } else {
                    val count = peaks.size
                    val step = w / count.toFloat()
                    val barW = (step * 0.68f).coerceAtLeast(1.5f)
                    val centerY = h / 2f
                    val maxHalfH = (h * 0.44f).coerceAtLeast(2f)
                    val minHalfH = 1.5.dp.toPx()

                    for (i in 0 until count) {
                        val amp = peaks[i].coerceIn(0f, 1f)
                        val halfH = (minHalfH + amp * (maxHalfH - minHalfH)).coerceAtMost(maxHalfH)
                        val x = i * step + (step - barW) / 2f
                        val played = (x + barW * 0.5f) <= playX
                        drawRoundRect(
                            color = if (played) BACKING_AMBER else BACKING_UNPLAYED,
                            topLeft = Offset(x, centerY - halfH),
                            size = Size(barW, halfH * 2f),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                        )
                    }
                }

                // Crisp playhead marker
                drawLine(
                    color = Color.White.copy(alpha = 0.90f),
                    start = Offset(playX, 2f),
                    end = Offset(playX, h - 2f),
                    strokeWidth = 1.5.dp.toPx(),
                )
            }

            // Volume %
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = StudioIcons.Volume,
                    contentDescription = tr("Volume"),
                    tint = BACKING_MUTED,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = "$volumePct%",
                    color = BACKING_MUTED,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }

            // Offset nudge chips (-50ms / offset / +50ms)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OffsetNudgeChip(label = "-50ms") { onAdjustOffset(-50L) }
                Text(
                    text = if (offsetMs >= 0L) "+${offsetMs}ms" else "${offsetMs}ms",
                    color = if (offsetMs == 0L) BACKING_MUTED else BACKING_AMBER,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                )
                OffsetNudgeChip(label = "+50ms") { onAdjustOffset(50L) }
            }

            // Close / Remove button
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onRemove),
                color = BACKING_CHIP_BG,
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, BACKING_BORDER),
            ) {
                Icon(
                    imageVector = StudioIcons.Close,
                    contentDescription = tr("Remove Backing Track"),
                    tint = BACKING_DANGER,
                    modifier = Modifier
                        .padding(4.dp)
                        .size(13.dp),
                )
            }
        }
    }
}

@Composable
private fun OffsetNudgeChip(
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick),
        color = BACKING_CHIP_BG,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, BACKING_BORDER),
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
        )
    }
}
