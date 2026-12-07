package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.guitarcraft.model.BendPoint
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private val WHAMMY_DIALOG_BG = Color(0xFF1A1E25)
private val WHAMMY_CARD_BG = Color(0xFF222731)
private val WHAMMY_CANVAS_BG = Color(0xFF11151C)
private val WHAMMY_GRID_MINOR = Color(0xFF242B37)
private val WHAMMY_GRID_MAJOR = Color(0xFF394558)
private val WHAMMY_ZERO_LINE = Color(0xFF34D399)
private val WHAMMY_AMBER = Color(0xFFE8A23A)
private val WHAMMY_ACCENT = Color(0xFF60A5FA)
private val WHAMMY_MUTED = Color(0xFF9CA3AF)
private val WHAMMY_DANGER = Color(0xFFF87171)

private const val WHAMMY_MIN_VALUE = -600
private const val WHAMMY_MAX_VALUE = 300
private const val WHAMMY_VALUE_SPAN = 900f
private const val WHAMMY_SNAP = 25

private data class EditableWhammyPoint(
    val id: Int,
    val position: Int,
    val value: Int,
    val vibrato: Boolean = false,
)

private data class WhammyPreset(
    val label: String,
    val points: List<BendPoint>,
)

private val WHAMMY_PRESETS = listOf(
    WhammyPreset(tr("Clear"), emptyList()),
    WhammyPreset("Dip (-1)", listOf(BendPoint(0, 0), BendPoint(50, -100), BendPoint(100, 0))),
    WhammyPreset("Dive (-3)", listOf(BendPoint(0, 0), BendPoint(50, -300), BendPoint(100, -300))),
    WhammyPreset("Dive Bomb (-6)", listOf(BendPoint(0, 0), BendPoint(100, -600))),
    WhammyPreset("Scoop", listOf(BendPoint(0, -150), BendPoint(25, 0), BendPoint(100, 0))),
    WhammyPreset("Pull (+1)", listOf(BendPoint(0, 0), BendPoint(50, 100), BendPoint(100, 100))),
)

@Composable
fun WhammyBarEditorDialog(
    initialPoints: List<BendPoint>,
    onApply: (List<BendPoint>) -> Unit,
    onDismiss: () -> Unit,
) {
    var editablePoints by remember {
        mutableStateOf(
            initialPoints
                .mapIndexed { idx, pt ->
                    EditableWhammyPoint(
                        id = idx + 1,
                        position = pt.position.coerceIn(0, 100),
                        value = pt.value.coerceIn(WHAMMY_MIN_VALUE, WHAMMY_MAX_VALUE),
                        vibrato = pt.vibrato,
                    )
                }
                .sortedBy { it.position },
        )
    }
    var nextPointId by remember { mutableStateOf(initialPoints.size + 1) }
    var selectedId by remember { mutableStateOf(editablePoints.firstOrNull()?.id) }

    val latestPoints = rememberUpdatedState(editablePoints)
    val selectedPoint = editablePoints.firstOrNull { it.id == selectedId }
    val extremePoint = editablePoints.maxByOrNull { abs(it.value) }
    val textMeasurer = rememberTextMeasurer()
    val axisStyle = remember {
        TextStyle(
            color = WHAMMY_MUTED,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
    val zeroStyle = remember {
        TextStyle(
            color = WHAMMY_ZERO_LINE,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
        )
    }

    fun applyPreset(presetPoints: List<BendPoint>) {
        val loaded = presetPoints
            .map {
                EditableWhammyPoint(
                    id = nextPointId++,
                    position = it.position.coerceIn(0, 100),
                    value = it.value.coerceIn(WHAMMY_MIN_VALUE, WHAMMY_MAX_VALUE),
                    vibrato = it.vibrato,
                )
            }
            .sortedBy { it.position }
        editablePoints = loaded
        selectedId = loaded.firstOrNull()?.id
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 340.dp, max = 580.dp),
            color = WHAMMY_DIALOG_BG,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Color(0xFF333C4A)),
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
                        text = tr("Whammy Bar Editor"),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    val extremeValue = extremePoint?.value ?: 0
                    Text(
                        text = formatWhammySummary(extremeValue),
                        color = when {
                            extremeValue < 0 -> WHAMMY_ACCENT
                            extremeValue > 0 -> WHAMMY_AMBER
                            else -> WHAMMY_MUTED
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Text(
                    text = if (selectedPoint != null) {
                        tr("Selected point: %1% · %2  |  Tap the grid to add a point, or drag one", selectedPoint.position, formatWhammyValue(selectedPoint.value))
                    } else {
                        tr("Tap the grid (-6 to +3) to add points or pick a preset")
                    },
                    color = WHAMMY_MUTED,
                    fontSize = 11.sp,
                )

                // Quick preset chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WHAMMY_PRESETS.forEach { preset ->
                        val isMatch = editablePoints.map { BendPoint(it.position, it.value, it.vibrato) } == preset.points
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { applyPreset(preset.points) },
                            color = if (isMatch) WHAMMY_AMBER.copy(alpha = 0.20f) else WHAMMY_CARD_BG,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, if (isMatch) WHAMMY_AMBER else Color(0xFF363F4D)),
                        ) {
                            Text(
                                text = preset.label,
                                color = if (isMatch) WHAMMY_AMBER else Color.White,
                                fontSize = 11.sp,
                                fontWeight = if (isMatch) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                // Interactive whammy curve grid canvas (-600..300)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(250.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(WHAMMY_CANVAS_BG)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val padLeft = 36.dp.toPx()
                                val padRight = 14.dp.toPx()
                                val padTop = 14.dp.toPx()
                                val padBottom = 24.dp.toPx()
                                val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
                                val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                                val hitRadius = 18.dp.toPx()

                                fun toOffset(pt: EditableWhammyPoint): Offset {
                                    val x = padLeft + (pt.position / 100f) * plotW
                                    val y = padTop + ((WHAMMY_MAX_VALUE - pt.value) / WHAMMY_VALUE_SPAN) * plotH
                                    return Offset(x, y)
                                }

                                fun toSnapped(offset: Offset): Pair<Int, Int> {
                                    val normX = ((offset.x - padLeft) / plotW).coerceIn(0f, 1f)
                                    val normFromBottom = (1f - (offset.y - padTop) / plotH).coerceIn(0f, 1f)
                                    val pos = (((normX * 100f) / WHAMMY_SNAP).roundToInt() * WHAMMY_SNAP)
                                        .coerceIn(0, 100)
                                    val rawValue = WHAMMY_MIN_VALUE + normFromBottom * WHAMMY_VALUE_SPAN
                                    val value = ((rawValue / WHAMMY_SNAP).roundToInt() * WHAMMY_SNAP)
                                        .coerceIn(WHAMMY_MIN_VALUE, WHAMMY_MAX_VALUE)
                                    return pos to value
                                }

                                val currentPts = latestPoints.value
                                val hitPoint = currentPts.minByOrNull { pt ->
                                    val o = toOffset(pt)
                                    hypot(o.x - down.position.x, o.y - down.position.y)
                                }?.takeIf { pt ->
                                    val o = toOffset(pt)
                                    hypot(o.x - down.position.x, o.y - down.position.y) <= hitRadius
                                }

                                if (hitPoint != null) {
                                    selectedId = hitPoint.id
                                    down.consume()
                                    drag(down.id) { change ->
                                        change.consume()
                                        val (newPos, newVal) = toSnapped(change.position)
                                        editablePoints = editablePoints
                                            .map { pt ->
                                                if (pt.id == hitPoint.id) pt.copy(position = newPos, value = newVal) else pt
                                            }
                                            .sortedBy { it.position }
                                    }
                                } else {
                                    val up = waitForUpOrCancellation()
                                    if (up != null) {
                                        up.consume()
                                        val (newPos, newVal) = toSnapped(up.position)
                                        val created = EditableWhammyPoint(
                                            id = nextPointId++,
                                            position = newPos,
                                            value = newVal,
                                        )
                                        editablePoints = (editablePoints + created).sortedBy { it.position }
                                        selectedId = created.id
                                    }
                                }
                            }
                        },
                ) {
                    val padLeft = 36.dp.toPx()
                    val padRight = 14.dp.toPx()
                    val padTop = 14.dp.toPx()
                    val padBottom = 24.dp.toPx()
                    val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
                    val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                    val plotRight = padLeft + plotW
                    val plotBottom = padTop + plotH
                    val zeroY = padTop + ((WHAMMY_MAX_VALUE - 0f) / WHAMMY_VALUE_SPAN) * plotH

                    // Vertical grid lines (0..100 step 25)
                    for (pct in 0..100 step WHAMMY_SNAP) {
                        val x = padLeft + (pct / 100f) * plotW
                        val isMajor = pct == 0 || pct == 50 || pct == 100
                        drawLine(
                            color = if (isMajor) WHAMMY_GRID_MAJOR else WHAMMY_GRID_MINOR,
                            start = Offset(x, padTop),
                            end = Offset(x, plotBottom),
                            strokeWidth = 1.dp.toPx(),
                        )
                        val labelRes = textMeasurer.measure("$pct%", style = axisStyle, softWrap = false, maxLines = 1)
                        drawText(
                            labelRes,
                            topLeft = Offset(
                                (x - labelRes.size.width / 2f).coerceIn(2f, size.width - labelRes.size.width - 2f),
                                plotBottom + 4.dp.toPx(),
                            ),
                        )
                    }

                    // Horizontal grid lines (-600..300)
                    for (v in WHAMMY_MIN_VALUE..WHAMMY_MAX_VALUE step 50) {
                        if (v == 0) continue
                        val y = padTop + ((WHAMMY_MAX_VALUE - v) / WHAMMY_VALUE_SPAN) * plotH
                        val isUnit = v % 100 == 0
                        drawLine(
                            color = if (isUnit) WHAMMY_GRID_MAJOR else WHAMMY_GRID_MINOR,
                            start = Offset(padLeft, y),
                            end = Offset(plotRight, y),
                            strokeWidth = if (isUnit) 1.1.dp.toPx() else 0.7.dp.toPx(),
                        )
                        if (isUnit) {
                            val unit = v / 100
                            val yLabel = if (unit > 0) "+$unit" else "$unit"
                            val res = textMeasurer.measure(yLabel, style = axisStyle, softWrap = false, maxLines = 1)
                            drawText(
                                res,
                                topLeft = Offset(padLeft - res.size.width - 6.dp.toPx(), y - res.size.height / 2f),
                            )
                        }
                    }

                    // Highlighted 0 neutral bar pitch line
                    drawLine(
                        color = WHAMMY_ZERO_LINE.copy(alpha = 0.85f),
                        start = Offset(padLeft, zeroY),
                        end = Offset(plotRight, zeroY),
                        strokeWidth = 1.8.dp.toPx(),
                    )
                    val zeroLabel = textMeasurer.measure("0", style = zeroStyle, softWrap = false, maxLines = 1)
                    drawText(
                        zeroLabel,
                        topLeft = Offset(padLeft - zeroLabel.size.width - 6.dp.toPx(), zeroY - zeroLabel.size.height / 2f),
                    )

                    // Curve fill (relative to 0 neutral line) + segments + handles
                    if (editablePoints.isNotEmpty()) {
                        val offsets = editablePoints.map { pt ->
                            Offset(
                                x = padLeft + (pt.position / 100f) * plotW,
                                y = padTop + ((WHAMMY_MAX_VALUE - pt.value) / WHAMMY_VALUE_SPAN) * plotH,
                            )
                        }

                        if (offsets.size >= 2) {
                            val fillPath = Path().apply {
                                moveTo(offsets.first().x, zeroY)
                                offsets.forEach { lineTo(it.x, it.y) }
                                lineTo(offsets.last().x, zeroY)
                                close()
                            }
                            drawPath(path = fillPath, color = WHAMMY_AMBER.copy(alpha = 0.14f))

                            val linePath = Path().apply {
                                moveTo(offsets.first().x, offsets.first().y)
                                for (i in 1 until offsets.size) {
                                    lineTo(offsets[i].x, offsets[i].y)
                                }
                            }
                            drawPath(
                                path = linePath,
                                color = WHAMMY_AMBER,
                                style = Stroke(
                                    width = 2.6.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                        }

                        for (i in editablePoints.indices) {
                            val pt = editablePoints[i]
                            val center = offsets[i]
                            val isSelected = pt.id == selectedId
                            if (isSelected) {
                                drawCircle(
                                    color = WHAMMY_ACCENT.copy(alpha = 0.28f),
                                    radius = 12.dp.toPx(),
                                    center = center,
                                )
                                drawCircle(
                                    color = Color.White,
                                    radius = 7.dp.toPx(),
                                    center = center,
                                )
                                drawCircle(
                                    color = WHAMMY_AMBER,
                                    radius = 7.dp.toPx(),
                                    center = center,
                                    style = Stroke(width = 2.4.dp.toPx()),
                                )
                            } else {
                                drawCircle(
                                    color = WHAMMY_AMBER,
                                    radius = 5.5.dp.toPx(),
                                    center = center,
                                )
                                drawCircle(
                                    color = WHAMMY_CANVAS_BG,
                                    radius = 5.5.dp.toPx(),
                                    center = center,
                                    style = Stroke(width = 1.4.dp.toPx()),
                                )
                            }
                        }
                    }
                }

                // Footer actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = {
                            val targetId = selectedId ?: return@OutlinedButton
                            val updated = editablePoints.filterNot { it.id == targetId }
                            editablePoints = updated
                            selectedId = updated.firstOrNull()?.id
                        },
                        enabled = selectedPoint != null,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            tr("Remove point"),
                            color = if (selectedPoint != null) WHAMMY_DANGER else WHAMMY_MUTED,
                            fontSize = 12.sp,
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
                                val result = editablePoints
                                    .sortedBy { it.position }
                                    .map { BendPoint(it.position, it.value, it.vibrato) }
                                onApply(result)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = WHAMMY_AMBER,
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

private fun formatWhammyValue(value: Int): String {
    if (value == 0) return tr("0 (Neutral)")
    val sign = if (value > 0) "+" else "-"
    val absVal = abs(value)
    val whole = absVal / 100
    val frac = absVal % 100
    return if (frac == 0) "$sign$whole" else "$sign$whole.${frac.toString().padStart(2, '0').trimEnd('0')}"
}

private fun formatWhammySummary(value: Int): String {
    if (value == 0) return tr("Neutral (0)")
    return tr("Whammy bar %1", formatWhammyValue(value))
}
