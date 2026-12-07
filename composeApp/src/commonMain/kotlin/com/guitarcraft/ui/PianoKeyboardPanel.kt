package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guitarcraft.theory.MusicTheory

private val PK_BG = Color(0xFF1A1E25)
private val PK_HEADER_BG = Color(0xFF181C22)
private val PK_WELL_BG = Color(0xFF11151B)
private val PK_WHITE_KEY = Color(0xFFF8FAFC)
private val PK_WHITE_KEY_LIP = Color(0xFFE2E8F0)
private val PK_WHITE_BORDER = Color(0xFF94A3B8)
private val PK_BLACK_KEY = Color(0xFF1E2430)
private val PK_BLACK_SHEEN = Color(0xFF2E3748)
private val PK_BLACK_BORDER = Color(0xFF0B0F17)
private val PK_ACTIVE_AMBER = Color(0xFFE8A23A)
private val PK_ACTIVE_AMBER_DARK = Color(0xFF92400E)
private val PK_ACTIVE_BLUE = Color(0xFF3B82F6)
private val PK_MUTED = Color(0xFF9CA3AF)

private const val MIN_MIDI = 36 // C2
private const val MAX_MIDI = 83 // B5

private data class WhiteKeySpec(val midi: Int, val whiteIndex: Int, val label: String)
private data class BlackKeySpec(val midi: Int, val leftWhiteIndex: Int, val label: String)

private val BLACK_PITCH_CLASSES = setOf(1, 3, 6, 8, 10)

private val KEYBOARD_LAYOUT: Pair<List<WhiteKeySpec>, List<BlackKeySpec>> = buildKeyboardLayout()

private fun buildKeyboardLayout(): Pair<List<WhiteKeySpec>, List<BlackKeySpec>> {
    val whites = mutableListOf<WhiteKeySpec>()
    val blacks = mutableListOf<BlackKeySpec>()
    var whiteIdx = 0
    for (midi in MIN_MIDI..MAX_MIDI) {
        val pc = ((midi % 12) + 12) % 12
        val label = midiNoteName(midi)
        if (pc in BLACK_PITCH_CLASSES) {
            blacks += BlackKeySpec(midi = midi, leftWhiteIndex = whiteIdx - 1, label = label)
        } else {
            whites += WhiteKeySpec(midi = midi, whiteIndex = whiteIdx, label = label)
            whiteIdx++
        }
    }
    return whites to blacks
}

private fun midiNoteName(midi: Int): String {
    val pc = ((midi % 12) + 12) % 12
    val octave = (midi / 12) - 1
    return "${MusicTheory.NOTE_NAMES[pc]}$octave"
}

/**
 * Interactive 4-octave piano keyboard bottom dock (C2–B5, MIDI 36..83).
 */
@Composable
fun PianoKeyboardPanel(
    activeMidiPitches: Set<Int>,
    onKeyClick: (midi: Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (whiteKeys, blackKeys) = KEYBOARD_LAYOUT
    val textMeasurer = rememberTextMeasurer()
    val currentOnKeyClick by rememberUpdatedState(onKeyClick)

    val activeReadout = if (activeMidiPitches.isEmpty()) {
        "—"
    } else {
        activeMidiPitches.sorted().joinToString(" ") { midiNoteName(it) }
    }

    Surface(
        modifier = modifier,
        color = PK_BG,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PK_HEADER_BG)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = tr("Piano Keyboard (C2–B5)"),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = activeReadout,
                        color = if (activeMidiPitches.isEmpty()) PK_MUTED else PK_ACTIVE_AMBER,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onClose,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(tr("Close"), fontSize = 11.sp)
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PK_WELL_BG)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                // Scroll inside the constraints scope: scrolling the BoxWithConstraints itself makes maxWidth infinite.
                val minKeyboardWidth = 840.dp
                val availableWidth = maxWidth.coerceAtLeast(minKeyboardWidth)
                val canvasHeight = 136.dp

                Canvas(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .width(availableWidth)
                        .height(canvasHeight)
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val whiteWidth = size.width / whiteKeys.size.toFloat()
                                val blackWidth = whiteWidth * 0.62f
                                val blackHeight = size.height * 0.60f

                                // Hit-test black keys first since they overlap white keys.
                                if (offset.y <= blackHeight) {
                                    for (bk in blackKeys) {
                                        val bx = (bk.leftWhiteIndex + 1) * whiteWidth - blackWidth * 0.5f
                                        if (offset.x >= bx && offset.x <= bx + blackWidth) {
                                            currentOnKeyClick(bk.midi)
                                            return@detectTapGestures
                                        }
                                    }
                                }

                                val whiteIdx = (offset.x / whiteWidth)
                                    .toInt()
                                    .coerceIn(0, whiteKeys.lastIndex)
                                currentOnKeyClick(whiteKeys[whiteIdx].midi)
                            }
                        },
                ) {
                    val whiteWidth = size.width / whiteKeys.size.toFloat()
                    val keyHeight = size.height
                    val blackWidth = whiteWidth * 0.62f
                    val blackHeight = keyHeight * 0.60f
                    val keyRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    val borderStroke = Stroke(width = 1.dp.toPx())
                    val activeStroke = Stroke(width = 2.dp.toPx())

                    // Draw white keys.
                    for (wk in whiteKeys) {
                        val x = wk.whiteIndex * whiteWidth
                        val isActive = wk.midi in activeMidiPitches
                        val fillColor = if (isActive) PK_ACTIVE_AMBER else PK_WHITE_KEY
                        val lipColor = if (isActive) PK_ACTIVE_AMBER_DARK.copy(alpha = 0.25f) else PK_WHITE_KEY_LIP
                        val borderColor = if (isActive) PK_ACTIVE_AMBER_DARK else PK_WHITE_BORDER

                        drawRoundRect(
                            color = fillColor,
                            topLeft = Offset(x + 0.5f, 0f),
                            size = Size(whiteWidth - 1f, keyHeight),
                            cornerRadius = keyRadius,
                        )
                        drawRect(
                            color = lipColor,
                            topLeft = Offset(x + 1f, keyHeight - 6.dp.toPx()),
                            size = Size(whiteWidth - 2f, 5.dp.toPx()),
                        )
                        drawRoundRect(
                            color = borderColor,
                            topLeft = Offset(x + 0.5f, 0f),
                            size = Size(whiteWidth - 1f, keyHeight),
                            cornerRadius = keyRadius,
                            style = if (isActive) activeStroke else borderStroke,
                        )

                        val isOctaveC = wk.midi % 12 == 0
                        if (isOctaveC || isActive) {
                            val measured = textMeasurer.measure(
                                text = wk.label,
                                style = TextStyle(
                                    color = if (isActive) Color(0xFF111827) else Color(0xFF334155),
                                    fontSize = if (isOctaveC) 10.sp else 9.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                            )
                            drawText(
                                textLayoutResult = measured,
                                topLeft = Offset(
                                    x + (whiteWidth - measured.size.width) * 0.5f,
                                    keyHeight - measured.size.height - 8.dp.toPx(),
                                ),
                            )
                        }
                    }

                    // Draw black keys on top.
                    for (bk in blackKeys) {
                        val bx = (bk.leftWhiteIndex + 1) * whiteWidth - blackWidth * 0.5f
                        val isActive = bk.midi in activeMidiPitches
                        val fillColor = if (isActive) PK_ACTIVE_BLUE else PK_BLACK_KEY
                        val borderColor = if (isActive) PK_ACTIVE_AMBER else PK_BLACK_BORDER

                        drawRoundRect(
                            color = fillColor,
                            topLeft = Offset(bx, 0f),
                            size = Size(blackWidth, blackHeight),
                            cornerRadius = keyRadius,
                        )
                        if (!isActive) {
                            drawRect(
                                color = PK_BLACK_SHEEN,
                                topLeft = Offset(bx + 2.dp.toPx(), 2.dp.toPx()),
                                size = Size((blackWidth - 4.dp.toPx()).coerceAtLeast(1f), blackHeight * 0.72f),
                            )
                        }
                        drawRoundRect(
                            color = borderColor,
                            topLeft = Offset(bx, 0f),
                            size = Size(blackWidth, blackHeight),
                            cornerRadius = keyRadius,
                            style = if (isActive) activeStroke else borderStroke,
                        )
                        if (isActive) {
                            drawCircle(
                                color = PK_ACTIVE_AMBER,
                                radius = 3.dp.toPx(),
                                center = Offset(bx + blackWidth * 0.5f, blackHeight - 8.dp.toPx()),
                            )
                        }
                    }
                }
            }
        }
    }
}
