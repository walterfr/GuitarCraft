package com.guitarcraft.tools

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.guitarcraft.ui.ValueSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

private val BEATS_PER_BAR_OPTIONS = listOf(2, 3, 4, 6)
private val CARD_BG = Color(0xFF1E2229)
private val INNER_BG = Color(0xFF16191F)
private val MUTED_TEXT = Color(0xFF9CA3AF)
private val IN_TUNE_GREEN = Color(0xFF4ADE80)
private val CLOSE_AMBER = Color(0xFFE8A23A)
private val OFF_CORAL = Color(0xFFF87171)
private val ACCENT_BLUE = Color(0xFF60A5FA)

@Composable
fun ToolsPanel(
    initialBpm: Int,
    initialBeatsPerBar: Int,
    onRequestMicPermission: ((Boolean) -> Unit) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val metronome = remember { MetronomePlayer() }
    val micCapturer = remember { MicPitchCapturer() }

    var micRunning by remember { mutableStateOf(false) }
    var micError by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf<TunerReading?>(null) }
    var selectedPresetIdx by remember { mutableStateOf(0) }

    var metronomeRunning by remember { mutableStateOf(false) }
    var bpm by remember { mutableStateOf(initialBpm.coerceIn(40, 240)) }
    var beatsPerBar by remember { mutableStateOf(initialBeatsPerBar.coerceIn(1, 12)) }
    var activeBeat by remember { mutableStateOf(-1) }
    var lastTapMark by remember { mutableStateOf<ComparableTimeMark?>(null) }
    val tapIntervalsMs = remember { mutableListOf<Long>() }

    DisposableEffect(Unit) {
        onDispose {
            micCapturer.close()
            metronome.close()
        }
    }

    Surface(
        modifier = modifier,
        color = Color(0xFF14161A),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = tr("Tuner & Metronome"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                OutlinedButton(onClick = onClose) {
                    Text(tr("Close"))
                }
            }

            // Afinador Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = CARD_BG,
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = tr("Tuner"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        Button(
                            onClick = {
                                if (micRunning) {
                                    micCapturer.stop()
                                    micRunning = false
                                    reading = null
                                } else {
                                    onRequestMicPermission { granted ->
                                        if (granted) {
                                            micError = null
                                            micRunning = true
                                            micCapturer.start(
                                                onReading = { newReading ->
                                                    reading = newReading
                                                },
                                                onError = { err ->
                                                    micError = err
                                                    micRunning = false
                                                    reading = null
                                                },
                                            )
                                        } else {
                                            micError = tr("Microphone permission required")
                                        }
                                    }
                                }
                            },
                        ) {
                            Text(if (micRunning) tr("Stop Mic") else tr("Start Mic"))
                        }
                    }

                    val errText = micError
                    if (errText != null) {
                        Text(
                            text = errText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    val curReading = reading
                    val statusColor = when {
                        curReading == null -> MUTED_TEXT
                        curReading.inTune -> IN_TUNE_GREEN
                        abs(curReading.centsOff) <= 15f -> CLOSE_AMBER
                        else -> OFF_CORAL
                    }

                    // Large Note + Hz + Cents Readout
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(INNER_BG)
                            .padding(vertical = 14.dp, horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (curReading != null) "${curReading.noteName}${curReading.octave}" else "--",
                            fontSize = 44.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (curReading != null) statusColor else Color.White,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (curReading != null) "${formatOneDecimal(curReading.frequencyHz)} Hz" else "--.- Hz",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MUTED_TEXT,
                            )
                            val centsLabel = if (curReading != null) {
                                val rounded = curReading.centsOff.roundToInt()
                                if (rounded > 0) "+$rounded c" else "$rounded c"
                            } else {
                                "0 c"
                            }
                            Text(
                                text = centsLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = statusColor,
                            )
                        }

                        Spacer(Modifier.height(4.dp))
                        CentsMeter(
                            centsOff = curReading?.centsOff,
                            inTune = curReading?.inTune == true,
                            statusColor = statusColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp),
                        )
                    }

                    // Tuning presets
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TuningReference.presets.forEachIndexed { idx, preset ->
                            FilterChip(
                                selected = idx == selectedPresetIdx,
                                onClick = { selectedPresetIdx = idx },
                                label = { Text(preset.name) },
                            )
                        }
                    }

                    // String target badges
                    val preset = TuningReference.presets[selectedPresetIdx]
                    val nearestIdx = if (curReading != null) {
                        preset.midiPitches.indices.minByOrNull { i ->
                            abs(curReading.midiNote - preset.midiPitches[i])
                        } ?: -1
                    } else {
                        -1
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        preset.stringLabels.forEachIndexed { idx, label ->
                            val midi = preset.midiPitches[idx]
                            val targetHz = TuningReference.midiToFrequency(midi)
                            val isNearest = idx == nearestIdx
                            val badgeColor = when {
                                isNearest && curReading?.inTune == true -> IN_TUNE_GREEN
                                isNearest -> ACCENT_BLUE
                                else -> Color(0xFF2B313B)
                            }
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isNearest) badgeColor.copy(alpha = 0.22f) else INNER_BG)
                                    .border(1.dp, badgeColor, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isNearest) Color.White else MUTED_TEXT,
                                )
                                Text(
                                    text = "${formatOneDecimal(targetHz)} Hz",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MUTED_TEXT,
                                )
                            }
                        }
                    }
                }
            }

            // Metrônomo Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = CARD_BG,
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = tr("Metronome"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val now = TimeSource.Monotonic.markNow()
                                    val prev = lastTapMark
                                    if (prev != null) {
                                        val deltaMs = (now - prev).inWholeMilliseconds
                                        if (deltaMs in 200L..2000L) {
                                            tapIntervalsMs.add(deltaMs)
                                            if (tapIntervalsMs.size > 5) {
                                                tapIntervalsMs.removeAt(0)
                                            }
                                            val avgMs = tapIntervalsMs.sum().toDouble() / tapIntervalsMs.size
                                            val newBpm = (60_000.0 / avgMs).roundToInt().coerceIn(40, 240)
                                            bpm = newBpm
                                            if (metronomeRunning) {
                                                metronome.updateBpm(newBpm)
                                            }
                                        } else if (deltaMs > 2000L) {
                                            tapIntervalsMs.clear()
                                        }
                                    }
                                    lastTapMark = now
                                },
                            ) {
                                Text(tr("Tap Tempo"))
                            }

                            Button(
                                onClick = {
                                    if (metronomeRunning) {
                                        metronome.stop()
                                        metronomeRunning = false
                                        activeBeat = -1
                                    } else {
                                        metronomeRunning = true
                                        metronome.start(bpm, beatsPerBar) { beat ->
                                            activeBeat = beat
                                        }
                                    }
                                },
                            ) {
                                Text(if (metronomeRunning) tr("Stop") else tr("Start"))
                            }
                        }
                    }

                    // BPM +/- & readout
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        FilledTonalButton(
                            onClick = {
                                val next = (bpm - 1).coerceIn(40, 240)
                                bpm = next
                                if (metronomeRunning) metronome.updateBpm(next)
                            },
                        ) {
                            Text("−", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }

                        Text(
                            text = "$bpm BPM",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )

                        FilledTonalButton(
                            onClick = {
                                val next = (bpm + 1).coerceIn(40, 240)
                                bpm = next
                                if (metronomeRunning) metronome.updateBpm(next)
                            },
                        ) {
                            Text("+", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    ValueSlider(
                        value = bpm.toFloat(),
                        onValueChange = { value ->
                            val next = value.roundToInt().coerceIn(40, 240)
                            if (next != bpm) {
                                bpm = next
                                if (metronomeRunning) metronome.updateBpm(next)
                            }
                        },
                        valueRange = 40f..240f,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Beats per bar selector
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = tr("Beats:"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MUTED_TEXT,
                        )
                        BEATS_PER_BAR_OPTIONS.forEach { count ->
                            FilterChip(
                                selected = beatsPerBar == count,
                                onClick = {
                                    beatsPerBar = count
                                    if (metronomeRunning) {
                                        metronome.updateBeatsPerBar(count)
                                    }
                                },
                                label = { Text("$count") },
                            )
                        }
                    }

                    // Visual beat indicator dots
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(INNER_BG)
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (b in 0 until beatsPerBar) {
                            val isActive = metronomeRunning && b == activeBeat
                            val isAccent = b == 0
                            val dotColor = when {
                                isActive && isAccent -> CLOSE_AMBER
                                isActive -> IN_TUNE_GREEN
                                isAccent -> Color(0xFF4B5563)
                                else -> Color(0xFF2D333D)
                            }
                            val dotSize = if (isActive) 22.dp else 14.dp
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 8.dp)
                                    .size(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(dotSize)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CentsMeter(
    centsOff: Float?,
    inTune: Boolean,
    statusColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val w = size.width
            val h = size.height
            val trackH = 10f
            val trackTop = (h - trackH) / 2f

            // Background bar
            drawRoundRect(
                color = Color(0xFF2B313B),
                topLeft = Offset(0f, trackTop),
                size = Size(w, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )

            // Green +/-5c tolerance zone
            val zoneWidth = w * (10f / 100f)
            drawRect(
                color = IN_TUNE_GREEN.copy(alpha = 0.28f),
                topLeft = Offset((w - zoneWidth) / 2f, trackTop),
                size = Size(zoneWidth, trackH),
            )

            // Tick marks at -50, -25, 0, +25, +50
            val ticks = listOf(-50f, -25f, 0f, 25f, 50f)
            for (t in ticks) {
                val x = ((t + 50f) / 100f) * w
                val tickH = if (t == 0f) h * 0.85f else h * 0.45f
                val top = (h - tickH) / 2f
                drawLine(
                    color = if (t == 0f) IN_TUNE_GREEN.copy(alpha = 0.7f) else Color(0xFF6B7280),
                    start = Offset(x, top),
                    end = Offset(x, top + tickH),
                    strokeWidth = if (t == 0f) 2.5f else 1.5f,
                )
            }

            // Active needle/thumb
            if (centsOff != null) {
                val clamped = centsOff.coerceIn(-50f, 50f)
                val needleX = ((clamped + 50f) / 100f) * w
                drawCircle(
                    color = if (inTune) IN_TUNE_GREEN else statusColor,
                    radius = 9f,
                    center = Offset(needleX, h / 2f),
                )
                drawCircle(
                    color = Color.White,
                    radius = 3.5f,
                    center = Offset(needleX, h / 2f),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("-50c", style = MaterialTheme.typography.labelSmall, color = MUTED_TEXT)
            Text("0", style = MaterialTheme.typography.labelSmall, color = IN_TUNE_GREEN)
            Text("+50c", style = MaterialTheme.typography.labelSmall, color = MUTED_TEXT)
        }
    }
}

private fun formatOneDecimal(value: Float): String {
    val tenths = round(value * 10f).toInt()
    val sign = if (tenths < 0) "-" else ""
    val absTenths = abs(tenths)
    return "$sign${absTenths / 10}.${absTenths % 10}"
}
