package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.guitarcraft.edit.ScaleMatch
import kotlin.math.roundToInt

private val SCALE_DIALOG_BG = Color(0xFF1A1E25)
private val SCALE_CARD_BG = Color(0xFF222731)
private val SCALE_BORDER = Color(0xFF333C4A)
private val SCALE_TRACK_BG = Color(0xFF13171E)
private val SCALE_GREEN = Color(0xFF34D399)
private val SCALE_ACCENT = Color(0xFF60A5FA)
private val SCALE_AMBER = Color(0xFFE8A23A)
private val SCALE_MUTED = Color(0xFF9CA3AF)

@Composable
fun ScaleFinderDialog(
    matches: List<ScaleMatch>,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 320.dp, max = 540.dp),
            color = SCALE_DIALOG_BG,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, SCALE_BORDER),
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
                        text = tr("Scale Detector"),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = tr(if (matches.size == 1) "%1 scale" else "%1 scales", matches.size),
                        color = SCALE_MUTED,
                        fontSize = 11.sp,
                    )
                }

                if (matches.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = SCALE_CARD_BG,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, SCALE_BORDER),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = tr("No scale identified for the current notes."),
                                color = SCALE_MUTED,
                                fontSize = 12.sp,
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 340.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        matches.forEach { match ->
                            val ratio = match.coverage.coerceIn(0f, 1f)
                            val pct = (ratio * 100f).roundToInt()
                            val barColor = when {
                                pct >= 90 -> SCALE_GREEN
                                pct >= 70 -> SCALE_ACCENT
                                else -> SCALE_AMBER
                            }

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = SCALE_CARD_BG,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, SCALE_BORDER),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = "${match.rootName} ${match.scaleName}",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = "${match.matchedNotes}/${match.totalNotes}",
                                            color = SCALE_MUTED,
                                            fontSize = 11.sp,
                                        )
                                        Surface(
                                            color = barColor.copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(1.dp, barColor.copy(alpha = 0.55f)),
                                        ) {
                                            Text(
                                                text = "$pct%",
                                                color = barColor,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    }

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(SCALE_TRACK_BG),
                                    ) {
                                        if (ratio > 0f) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(ratio)
                                                    .fillMaxHeight()
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(barColor),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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
