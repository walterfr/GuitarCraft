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
import androidx.compose.foundation.layout.Spacer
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
import kotlin.math.hypot
import kotlin.math.roundToInt

private val BEND_DIALOG_BG = Color(0xFF1A1E25)
private val BEND_CARD_BG = Color(0xFF222731)
private val BEND_CANVAS_BG = Color(0xFF11151C)
private val BEND_GRID_MINOR = Color(0xFF242B37)
private val BEND_GRID_MAJOR = Color(0xFF394558)
private val BEND_AMBER = Color(0xFFE8A23A)
private val BEND_ACCENT = Color(0xFF60A5FA)
private val BEND_MUTED = Color(0xFF9CA3AF)
private val BEND_DANGER = Color(0xFFF87171)

private data class EditableBendPoint(
    val id: Int,
    val position: Int,
    val value: Int,
    val vibrato: Boolean = false,
)

private data class BendCurvePreset(
    val label: String,
    val points: List<BendPoint>,
)

private val QUICK_PRESETS = listOf(
    BendCurvePreset(tr("Clear"), emptyList()),
    BendCurvePreset("1/2", listOf(BendPoint(0, 0), BendPoint(50, 50), BendPoint(100, 50))),
    BendCurvePreset("Full", listOf(BendPoint(0, 0), BendPoint(50, 100), BendPoint(100, 100))),
    BendCurvePreset("Full + Rel", listOf(BendPoint(0, 0), BendPoint(40, 100), BendPoint(80, 0), BendPoint(100, 0))),
    BendCurvePreset("Pre-Bend", listOf(BendPoint(0, 100), BendPoint(100, 100))),
    BendCurvePreset("Pre + Rel", listOf(BendPoint(0, 100), BendPoint(40, 100), BendPoint(80, 0), BendPoint(100, 0))),
    BendCurvePreset("1.5", listOf(BendPoint(0, 0), BendPoint(50, 150), BendPoint(100, 150))),
)

@Composable
fun BendCurveEditorDialog(
    initialPoints: List<BendPoint>,
    onApply: (List<BendPoint>) -> Unit,
    onDismiss: () -> Unit,
) {
    var editablePoints by remember {
        mutableStateOf(
            initialPoints
                .mapIndexed { idx, it ->
                    EditableBendPoint(
                        id = idx + 1,
                        position = it.position.coerceIn(0, 100),
                        value = it.value.coerceIn(0, 300),
                        vibrato = it.vibrato,
                    )
                }
                .sortedBy { it.position },
        )
    }
    var nextPointId by remember { mutableStateOf(initialPoints.size + 1) }
    var selectedId by remember { mutableStateOf(editablePoints.firstOrNull()?.id) }

    val latestPoints = rememberUpdatedState(editablePoints)
    val selectedPoint = editablePoints.firstOrNull { it.id == selectedId }
    val peakValue = editablePoints.maxOfOrNull { it.value } ?: 0
    val textMeasurer = rememberTextMeasurer()
    val axisStyle = remember {
        TextStyle(
            color = BEND_MUTED,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }

    fun applyPreset(presetPoints: List<BendPoint>) {
        val loaded = presetPoints
            .map {
                EditableBendPoint(
                    id = nextPointId++,
                    position = it.position.coerceIn(0, 100),
                    value = it.value.coerceIn(0, 300),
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
            color = BEND_DIALOG_BG,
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
                        text = tr("Bend Curve Editor"),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = formatPeakBend(peakValue),
                        color = if (peakValue > 0) BEND_AMBER else BEND_MUTED,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Text(
                    text = if (selectedPoint != null) {
                        tr("Selected point: %1% · %2  |  Tap the grid to add a point, or drag one", selectedPoint.position, formatShortBendValue(selectedPoint.value))
                    } else {
                        tr("Tap the grid to add points or pick a preset")
                    },
                    color = BEND_MUTED,
                    fontSize = 11.sp,
                )

                // Preset chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    QUICK_PRESETS.forEach { preset ->
                        val isMatch = editablePoints.map { BendPoint(it.position, it.value, it.vibrato) } == preset.points
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { applyPreset(preset.points) },
                            color = if (isMatch) BEND_AMBER.copy(alpha = 0.20f) else BEND_CARD_BG,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, if (isMatch) BEND_AMBER else Color(0xFF363F4D)),
                        ) {
                            Text(
                                text = preset.label,
                                color = if (isMatch) BEND_AMBER else Color.White,
                                fontSize = 11.sp,
                                fontWeight = if (isMatch) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                // Interactive bend curve grid canvas
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(230.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(BEND_CANVAS_BG)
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

                                fun toOffset(pt: EditableBendPoint): Offset {
                                    val x = padLeft + (pt.position / 100f) * plotW
                                    val y = padTop + (1f - pt.value / 300f) * plotH
                                    return Offset(x, y)
                                }

                                fun toSnapped(offset: Offset): Pair<Int, Int> {
                                    val normX = ((offset.x - padLeft) / plotW).coerceIn(0f, 1f)
                                    val normY = (1f - (offset.y - padTop) / plotH).coerceIn(0f, 1f)
                                    val pos = (((normX * 100f) / 5f).roundToInt() * 5).coerceIn(0, 100)
                                    val value = (((normY * 300f) / 25f).roundToInt() * 25).coerceIn(0, 300)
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
                                        val created = EditableBendPoint(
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

                    // Vertical grid lines (0% .. 100% by 25%, minor at 12.5% or 10% -> use 25% major, 50% subtle)
                    for (pct in 0..100 step 25) {
                        val x = padLeft + (pct / 100f) * plotW
                        val isMajor = pct == 0 || pct == 50 || pct == 100
                        drawLine(
                            color = if (isMajor) BEND_GRID_MAJOR else BEND_GRID_MINOR,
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

                    // Horizontal grid lines (0..300 in 25 quarter-tone minor steps, 50 half-tone major labels)
                    for (v in 0..300 step 25) {
                        val y = padTop + (1f - v / 300f) * plotH
                        val isFullTone = v % 100 == 0
                        val isHalfTone = v % 50 == 0
                        drawLine(
                            color = if (isFullTone) BEND_GRID_MAJOR else BEND_GRID_MINOR,
                            start = Offset(padLeft, y),
                            end = Offset(plotRight, y),
                            strokeWidth = if (isFullTone) 1.2.dp.toPx() else 0.7.dp.toPx(),
                        )
                        if (isHalfTone) {
                            val yLabel = when (v) {
                                0 -> "0"
                                50 -> "1/2"
                                100 -> "1"
                                150 -> "1.5"
                                200 -> "2"
                                250 -> "2.5"
                                else -> "3"
                            }
                            val res = textMeasurer.measure(yLabel, style = axisStyle, softWrap = false, maxLines = 1)
                            drawText(
                                res,
                                topLeft = Offset(padLeft - res.size.width - 6.dp.toPx(), y - res.size.height / 2f),
                            )
                        }
                    }

                    // Curve fill + segments
                    if (editablePoints.isNotEmpty()) {
                        val offsets = editablePoints.map { pt ->
                            Offset(
                                x = padLeft + (pt.position / 100f) * plotW,
                                y = padTop + (1f - pt.value / 300f) * plotH,
                            )
                        }

                        if (offsets.size >= 2) {
                            val fillPath = Path().apply {
                                moveTo(offsets.first().x, plotBottom)
                                offsets.forEach { lineTo(it.x, it.y) }
                                lineTo(offsets.last().x, plotBottom)
                                close()
                            }
                            drawPath(path = fillPath, color = BEND_AMBER.copy(alpha = 0.12f))

                            val linePath = Path().apply {
                                moveTo(offsets.first().x, offsets.first().y)
                                for (i in 1 until offsets.size) {
                                    lineTo(offsets[i].x, offsets[i].y)
                                }
                            }
                            drawPath(
                                path = linePath,
                                color = BEND_AMBER,
                                style = Stroke(
                                    width = 2.6.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                        }

                        // Point handles
                        for (i in editablePoints.indices) {
                            val pt = editablePoints[i]
                            val center = offsets[i]
                            val isSelected = pt.id == selectedId
                            if (isSelected) {
                                drawCircle(
                                    color = BEND_ACCENT.copy(alpha = 0.28f),
                                    radius = 12.dp.toPx(),
                                    center = center,
                                )
                                drawCircle(
                                    color = Color.White,
                                    radius = 7.dp.toPx(),
                                    center = center,
                                )
                                drawCircle(
                                    color = BEND_AMBER,
                                    radius = 7.dp.toPx(),
                                    center = center,
                                    style = Stroke(width = 2.4.dp.toPx()),
                                )
                            } else {
                                drawCircle(
                                    color = BEND_AMBER,
                                    radius = 5.5.dp.toPx(),
                                    center = center,
                                )
                                drawCircle(
                                    color = BEND_CANVAS_BG,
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                color = if (selectedPoint != null) BEND_DANGER else BEND_MUTED,
                                fontSize = 12.sp,
                            )
                        }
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
                                containerColor = BEND_AMBER,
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

private fun formatShortBendValue(value: Int): String = when (value) {
    0 -> "0"
    25 -> "+1/4"
    50 -> "+1/2"
    75 -> "+3/4"
    100 -> "+1.0 (Full)"
    150 -> "+1.5"
    200 -> "+2.0"
    300 -> "+3.0"
    else -> "+${value / 100.0}t"
}

private fun formatPeakBend(value: Int): String = when (value) {
    0 -> tr("No bend (0)")
    25 -> tr("+0.25 tone (1/4)")
    50 -> tr("+0.5 tone (1/2)")
    75 -> tr("+0.75 tone (3/4)")
    100 -> tr("+1.0 tone (Full)")
    125 -> tr("+1.25 tones (1 1/4)")
    150 -> tr("+1.5 tones (1 1/2)")
    200 -> tr("+2.0 tones")
    250 -> tr("+2.5 tones")
    300 -> tr("+3.0 tones")
    else -> {
        val whole = value / 100
        val frac = value % 100
        val toneStr = if (frac == 0) "$whole.0" else "$whole.${frac.toString().padStart(2, '0').trimEnd('0')}"
        val unit = if (value <= 100) tr("tone") else tr("tones")
        "+$toneStr $unit"
    }
}
