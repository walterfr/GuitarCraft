package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.guitarcraft.edit.BarDurationIssue
import kotlin.math.abs
import kotlin.math.roundToInt

private val CHECK_DIALOG_BG = Color(0xFF1A1E25)
private val CHECK_CARD_BG = Color(0xFF222731)
private val CHECK_BORDER = Color(0xFF333C4A)
private val CHECK_ACCENT = Color(0xFF60A5FA)
private val CHECK_GREEN = Color(0xFF34D399)
private val CHECK_AMBER = Color(0xFFE8A23A)
private val CHECK_RED = Color(0xFFF87171)
private val CHECK_MUTED = Color(0xFF9CA3AF)

private const val TICKS_PER_BEAT = 960.0

@Composable
fun BarCheckDialog(
    issues: List<BarDurationIssue>,
    onJumpToBar: (trackIndex: Int, barIndex: Int) -> Unit,
    onCompleteReduceRests: () -> Unit,
    onArrangeBars: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 340.dp, max = 600.dp),
            color = CHECK_DIALOG_BG,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, CHECK_BORDER),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = tr("Bar Duration Check"),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = tr(if (issues.size == 1) "%1 issue" else "%1 issues", issues.size),
                        color = if (issues.isEmpty()) CHECK_GREEN else CHECK_AMBER,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (issues.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = CHECK_GREEN.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, CHECK_GREEN.copy(alpha = 0.55f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = tr("All bars have the exact duration!"),
                                color = CHECK_GREEN,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        issues.forEach { issue ->
                            val diffTicks = issue.actualTicks - issue.expectedTicks
                            val isOver = diffTicks > 0
                            val diffColor = if (isOver) CHECK_RED else CHECK_AMBER
                            val diffPrefix = if (isOver) "+" else ""
                            val diffLabel = "$diffPrefix${formatBeatCount(diffTicks)} beats"

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onJumpToBar(issue.trackIndex, issue.barIndex) },
                                color = CHECK_CARD_BG,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, CHECK_BORDER),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = tr("Track %1 · Bar %2 · Voice %3 — Expected: %4 / Actual: %5", issue.trackIndex + 1, issue.barIndex + 1, issue.voiceIndex + 1, formatBeatCount(issue.expectedTicks), formatBeatCount(issue.actualTicks)),
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = tr("Click to go to the bar"),
                                            color = CHECK_MUTED,
                                            fontSize = 10.sp,
                                        )
                                    }

                                    Surface(
                                        color = diffColor.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(1.dp, diffColor.copy(alpha = 0.55f)),
                                    ) {
                                        Text(
                                            text = diffLabel,
                                            color = diffColor,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onCompleteReduceRests,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CHECK_ACCENT.copy(alpha = 0.22f),
                            contentColor = Color(0xFF93C5FD),
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(tr("Complete / Reduce Rests"), fontSize = 12.sp)
                    }
                    Button(
                        onClick = onArrangeBars,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2B3442),
                            contentColor = Color.White,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(tr("Bar Arranger"), fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(tr("Close"), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun formatBeatCount(ticks: Long): String {
    val hundredths = ((ticks * 100.0) / TICKS_PER_BEAT).roundToInt()
    val absVal = abs(hundredths)
    val whole = absVal / 100
    val rem = absVal % 100
    val frac = if (rem % 10 == 0) "${rem / 10}" else rem.toString().padStart(2, '0')
    val sign = if (hundredths < 0) "-" else ""
    return "$sign$whole.$frac"
}
