package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.guitarcraft.model.BeatAutomation
import kotlin.math.roundToInt

private val AUTO_DIALOG_BG = Color(0xFF1E232B)
private val AUTO_CARD_BG = Color(0xFF252B36)
private val AUTO_BORDER = Color(0xFF333C4A)
private val AUTO_AMBER = Color(0xFFE8A23A)
private val AUTO_ACCENT = Color(0xFF60A5FA)
private val AUTO_MUTED = Color(0xFF9CA3AF)
private val AUTO_DANGER = Color(0xFFF87171)

private const val BPM_MIN = 20
private const val BPM_MAX = 400
private const val MIDI_MIN = 0
private const val MIDI_MAX = 127
private const val PAN_CENTER = 64

@Composable
fun BeatAutomationDialog(
    initial: BeatAutomation?,
    currentScoreTempo: Int,
    onApply: (BeatAutomation?) -> Unit,
    onDismiss: () -> Unit,
) {
    val defaultTempo = currentScoreTempo.coerceIn(BPM_MIN, BPM_MAX)
    var tempoEnabled by remember(initial) { mutableStateOf(initial?.tempoBpm != null) }
    var tempoValue by remember(initial) { mutableStateOf((initial?.tempoBpm ?: defaultTempo).coerceIn(BPM_MIN, BPM_MAX)) }
    var tempoText by remember(initial) { mutableStateOf(tempoValue.toString()) }

    var volumeEnabled by remember(initial) { mutableStateOf(initial?.volume != null) }
    var volumeValue by remember(initial) { mutableStateOf((initial?.volume ?: 100).coerceIn(MIDI_MIN, MIDI_MAX)) }
    var volumeText by remember(initial) { mutableStateOf(volumeValue.toString()) }

    var balanceEnabled by remember(initial) { mutableStateOf(initial?.balance != null) }
    var balanceValue by remember(initial) { mutableStateOf((initial?.balance ?: PAN_CENTER).coerceIn(MIDI_MIN, MIDI_MAX)) }
    var balanceText by remember(initial) { mutableStateOf(balanceValue.toString()) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 340.dp, max = 520.dp),
            color = AUTO_DIALOG_BG,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, AUTO_BORDER),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = tr("Tempo / Mix Automation"),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = tr("Enable the changes that apply from this beat onward"),
                        color = AUTO_MUTED,
                        fontSize = 11.sp,
                    )
                }

                // Tempo (BPM)
                AutomationParamCard(
                    title = tr("Tempo (BPM)"),
                    subtitle = if (tempoEnabled) "$tempoValue BPM" else tr("Unchanged (%1 BPM)", defaultTempo),
                    enabled = tempoEnabled,
                    onToggle = { tempoEnabled = it },
                    value = tempoValue,
                    valueRange = BPM_MIN..BPM_MAX,
                    textValue = tempoText,
                    onSliderChange = { next ->
                        tempoValue = next
                        tempoText = next.toString()
                    },
                    onTextChange = { raw ->
                        val filtered = raw.filter { it.isDigit() }.take(3)
                        tempoText = filtered
                        filtered.toIntOrNull()?.let { parsed ->
                            tempoValue = parsed.coerceIn(BPM_MIN, BPM_MAX)
                        }
                    },
                )

                // Volume (0..127)
                AutomationParamCard(
                    title = tr("Track Volume"),
                    subtitle = if (volumeEnabled) "$volumeValue / 127" else tr("Unchanged"),
                    enabled = volumeEnabled,
                    onToggle = { volumeEnabled = it },
                    value = volumeValue,
                    valueRange = MIDI_MIN..MIDI_MAX,
                    textValue = volumeText,
                    onSliderChange = { next ->
                        volumeValue = next
                        volumeText = next.toString()
                    },
                    onTextChange = { raw ->
                        val filtered = raw.filter { it.isDigit() }.take(3)
                        volumeText = filtered
                        filtered.toIntOrNull()?.let { parsed ->
                            volumeValue = parsed.coerceIn(MIDI_MIN, MIDI_MAX)
                        }
                    },
                )

                // Pan / Balance (0..127, center 64)
                AutomationParamCard(
                    title = tr("Pan / Balance"),
                    subtitle = if (balanceEnabled) formatPanLabel(balanceValue) else tr("Unchanged (Center 64)"),
                    enabled = balanceEnabled,
                    onToggle = { balanceEnabled = it },
                    value = balanceValue,
                    valueRange = MIDI_MIN..MIDI_MAX,
                    textValue = balanceText,
                    onSliderChange = { next ->
                        balanceValue = next
                        balanceText = next.toString()
                    },
                    onTextChange = { raw ->
                        val filtered = raw.filter { it.isDigit() }.take(3)
                        balanceText = filtered
                        filtered.toIntOrNull()?.let { parsed ->
                            balanceValue = parsed.coerceIn(MIDI_MIN, MIDI_MAX)
                        }
                    },
                )

                // Footer actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { onApply(null) },
                        enabled = initial != null || tempoEnabled || volumeEnabled || balanceEnabled,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = tr("Remove Automation"),
                            color = if (initial != null || tempoEnabled || volumeEnabled || balanceEnabled) {
                                AUTO_DANGER
                            } else {
                                AUTO_MUTED
                            },
                            fontSize = 11.sp,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onDismiss,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(tr("Cancel"), fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                val resolvedTempo = if (tempoEnabled) {
                                    (tempoText.toIntOrNull() ?: tempoValue).coerceIn(BPM_MIN, BPM_MAX)
                                } else {
                                    null
                                }
                                val resolvedVolume = if (volumeEnabled) {
                                    (volumeText.toIntOrNull() ?: volumeValue).coerceIn(MIDI_MIN, MIDI_MAX)
                                } else {
                                    null
                                }
                                val resolvedBalance = if (balanceEnabled) {
                                    (balanceText.toIntOrNull() ?: balanceValue).coerceIn(MIDI_MIN, MIDI_MAX)
                                } else {
                                    null
                                }
                                val result = if (resolvedTempo == null && resolvedVolume == null && resolvedBalance == null) {
                                    null
                                } else {
                                    BeatAutomation(
                                        tempoBpm = resolvedTempo,
                                        volume = resolvedVolume,
                                        balance = resolvedBalance,
                                    )
                                }
                                onApply(result)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AUTO_AMBER,
                                contentColor = Color(0xFF111827),
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(tr("Apply"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutomationParamCard(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    value: Int,
    valueRange: IntRange,
    textValue: String,
    onSliderChange: (Int) -> Unit,
    onTextChange: (String) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = AUTO_CARD_BG,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (enabled) AUTO_ACCENT.copy(alpha = 0.55f) else AUTO_BORDER),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = title,
                        color = if (enabled) Color.White else AUTO_MUTED,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = subtitle,
                        color = if (enabled) AUTO_AMBER else AUTO_MUTED,
                        fontSize = 11.sp,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggle,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ValueSlider(
                    value = value.coerceIn(valueRange.first, valueRange.last).toFloat(),
                    onValueChange = { onSliderChange(it.roundToInt().coerceIn(valueRange.first, valueRange.last)) },
                    valueRange = valueRange.first.toFloat()..valueRange.last.toFloat(),
                    enabled = enabled,
                    colors = SliderDefaults.colors(
                        thumbColor = AUTO_AMBER,
                        activeTrackColor = AUTO_AMBER,
                        inactiveTrackColor = AUTO_BORDER,
                    ),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = textValue,
                    onValueChange = onTextChange,
                    enabled = enabled,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(78.dp),
                )
            }
        }
    }
}

private fun formatPanLabel(balance: Int): String = when {
    balance == PAN_CENTER -> tr("Center (64)")
    balance < PAN_CENTER -> tr("Left %1 (%2)", PAN_CENTER - balance, balance)
    else -> tr("Right %1 (%2)", balance - PAN_CENTER, balance)
}
