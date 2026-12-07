package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.guitarcraft.model.Duration
import com.guitarcraft.model.GraceNote
import kotlin.math.min

private val GRACE_DIALOG_BG = Color(0xFF1E232B)
private val GRACE_CARD_BG = Color(0xFF252B36)
private val GRACE_CHIP_BG = Color(0xFF2A313D)
private val GRACE_BORDER = Color(0xFF333C4A)
private val GRACE_ACCENT = Color(0xFF60A5FA)
private val GRACE_AMBER = Color(0xFFE8A23A)
private val GRACE_MUTED = Color(0xFF9CA3AF)
private val GRACE_DANGER = Color(0xFFF87171)

private enum class GraceTransition {
    NORMAL,
    SLIDE,
    HOPO,
}

private val GRACE_DURATIONS = listOf(
    Duration.EIGHTH to "1/8",
    Duration.SIXTEENTH to "1/16",
    Duration.THIRTY_SECOND to "1/32",
    Duration.SIXTY_FOURTH to "1/64",
)

@Composable
fun GraceNoteDialog(
    initial: GraceNote?,
    maxFret: Int,
    defaultFret: Int,
    onApply: (GraceNote?) -> Unit,
    onDismiss: () -> Unit,
) {
    val safeMaxFret = maxFret.coerceAtLeast(0)
    var fret by remember(initial, defaultFret, safeMaxFret) {
        mutableStateOf((initial?.fret ?: defaultFret).coerceIn(0, safeMaxFret))
    }
    var duration by remember(initial) {
        val initDur = initial?.duration
        mutableStateOf(
            if (initDur != null && GRACE_DURATIONS.any { it.first == initDur }) initDur else Duration.SIXTEENTH,
        )
    }
    var onBeat by remember(initial) { mutableStateOf(initial?.onBeat ?: false) }
    var transition by remember(initial) {
        mutableStateOf(
            when {
                initial?.isSlide == true -> GraceTransition.SLIDE
                initial?.isHopo == true -> GraceTransition.HOPO
                else -> GraceTransition.NORMAL
            },
        )
    }

    val quickFrets = remember(safeMaxFret) { (0..min(12, safeMaxFret)).toList() }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 340.dp, max = 520.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
            color = GRACE_DIALOG_BG,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, GRACE_BORDER),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("Grace Note (Appoggiatura)"),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = tr("Fret %1", fret),
                        color = GRACE_AMBER,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                // Fret selector
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = GRACE_CARD_BG,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, GRACE_BORDER),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = tr("Grace note fret (0..%1)", safeMaxFret),
                                color = GRACE_MUTED,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GraceChip(
                                    label = "−",
                                    selected = false,
                                    enabled = fret > 0,
                                    onClick = { fret = (fret - 1).coerceIn(0, safeMaxFret) },
                                )
                                Surface(
                                    color = Color(0xFF151920),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, GRACE_AMBER),
                                ) {
                                    Text(
                                        text = fret.toString(),
                                        color = GRACE_AMBER,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .widthIn(min = 36.dp)
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                                GraceChip(
                                    label = "+",
                                    selected = false,
                                    enabled = fret < safeMaxFret,
                                    onClick = { fret = (fret + 1).coerceIn(0, safeMaxFret) },
                                )
                            }
                        }

                        quickFrets.chunked(7).forEach { rowFrets ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                rowFrets.forEach { presetFret ->
                                    GraceChip(
                                        label = presetFret.toString(),
                                        selected = fret == presetFret,
                                        amber = true,
                                        modifier = Modifier.weight(1f),
                                        onClick = { fret = presetFret.coerceIn(0, safeMaxFret) },
                                    )
                                }
                            }
                        }
                    }
                }

                // Duration chips
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = tr("Duration"),
                        color = GRACE_MUTED,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        GRACE_DURATIONS.forEach { (dur, label) ->
                            GraceChip(
                                label = label,
                                selected = duration == dur,
                                modifier = Modifier.weight(1f),
                                onClick = { duration = dur },
                            )
                        }
                    }
                }

                // Timing chips
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = tr("Rhythmic Position"),
                        color = GRACE_MUTED,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        GraceChip(
                            label = tr("Before the beat"),
                            selected = !onBeat,
                            modifier = Modifier.weight(1f),
                            onClick = { onBeat = false },
                        )
                        GraceChip(
                            label = tr("On the beat"),
                            selected = onBeat,
                            modifier = Modifier.weight(1f),
                            onClick = { onBeat = true },
                        )
                    }
                }

                // Transition chips
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = tr("Transition"),
                        color = GRACE_MUTED,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        GraceChip(
                            label = tr("Normal"),
                            selected = transition == GraceTransition.NORMAL,
                            modifier = Modifier.weight(1f),
                            onClick = { transition = GraceTransition.NORMAL },
                        )
                        GraceChip(
                            label = tr("Slide"),
                            selected = transition == GraceTransition.SLIDE,
                            modifier = Modifier.weight(1f),
                            onClick = { transition = GraceTransition.SLIDE },
                        )
                        GraceChip(
                            label = tr("Hammer / Pull"),
                            selected = transition == GraceTransition.HOPO,
                            modifier = Modifier.weight(1f),
                            onClick = { transition = GraceTransition.HOPO },
                        )
                    }
                }

                // Footer actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (initial != null) {
                        OutlinedButton(
                            onClick = { onApply(null) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(tr("Remove"), color = GRACE_DANGER, fontSize = 12.sp)
                        }
                    } else {
                        Row {}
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
                                onApply(
                                    GraceNote(
                                        fret = fret.coerceIn(0, safeMaxFret),
                                        duration = duration,
                                        onBeat = onBeat,
                                        isSlide = transition == GraceTransition.SLIDE,
                                        isHopo = transition == GraceTransition.HOPO,
                                    ),
                                )
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GRACE_AMBER,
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
private fun GraceChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    amber: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        !enabled -> Color(0xFF1D222A)
        selected && amber -> Color(0xFF45361B)
        selected -> Color(0xFF2D4363)
        else -> GRACE_CHIP_BG
    }
    val border = when {
        !enabled -> Color(0xFF252A33)
        selected && amber -> GRACE_AMBER
        selected -> GRACE_ACCENT
        else -> GRACE_BORDER
    }
    val textColor = when {
        !enabled -> Color(0xFF555E6E)
        selected && amber -> GRACE_AMBER
        selected -> Color(0xFF93C5FD)
        else -> Color(0xFFE5E7EB)
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick),
        color = bg,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, border),
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}
