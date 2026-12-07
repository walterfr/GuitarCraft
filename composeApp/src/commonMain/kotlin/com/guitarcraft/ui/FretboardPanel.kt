package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.guitarcraft.model.Note
import com.guitarcraft.model.Track
import com.guitarcraft.theory.MusicTheory
import kotlin.math.abs
import kotlin.math.max

private val FB_BG = Color(0xFF1A1E25)
private val FB_HEADER_BG = Color(0xFF14181F)
private val FB_WOOD = Color(0xFF2B211B)
private val FB_NUT = Color(0xFFE5DEC9)
private val FB_FRET_WIRE = Color(0xFF7B8596)
private val FB_INLAY = Color(0xFF8E9AAF)
private val FB_STRING = Color(0xFFD1D5DB)
private val FB_SCALE_ROOT = Color(0xFF10B981)
private val FB_SCALE_NOTE = Color(0xFF3B82F6)
private val FB_ACTIVE_AMBER = Color(0xFFE8A23A)
private val FB_ACTIVE_BLUE = Color(0xFF60A5FA)
private val FB_MUTED = Color(0xFF9CA3AF)

private val INLAY_FRETS = setOf(3, 5, 7, 9, 12, 15, 17, 19, 21, 24, 27, 29, 31, 33, 36)

@Composable
fun FretboardPanel(
    track: Track,
    activeNotes: List<Note>,
    onFretClick: (string: Int, fret: Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = if (track.strings.isNotEmpty()) track.strings else listOf(64, 59, 55, 50, 45, 40)
    val stringCount = strings.size
    val maxFret = track.fretCount.takeIf { it in 12..36 } ?: 24
    val scales = MusicTheory.SCALES
    var showScaleOverlay by remember { mutableStateOf(false) }
    var rootPitchClass by remember { mutableStateOf(4) } // E by default
    var selectedScaleIndex by remember { mutableStateOf(0) }
    val selectedScale = scales.getOrNull(selectedScaleIndex)

    val textMeasurer = rememberTextMeasurer()

    Surface(
        modifier = modifier,
        color = FB_BG,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header + Scale Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(FB_HEADER_BG)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = tr("Fretboard (%1)", track.name.ifBlank { tr("Track %1", track.index + 1) }),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FbChip(
                        label = if (showScaleOverlay) tr("Scale: ON") else tr("Scale: OFF"),
                        selected = showScaleOverlay,
                        accentColor = FB_SCALE_ROOT,
                    ) {
                        showScaleOverlay = !showScaleOverlay
                    }
                }
                OutlinedButton(
                    onClick = onClose,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(tr("Close"), fontSize = 11.sp)
                }
            }

            if (showScaleOverlay && scales.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF181C24))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("Root:"), color = FB_MUTED, fontSize = 11.sp)
                        MusicTheory.NOTE_NAMES.forEachIndexed { pc, name ->
                            FbChip(
                                label = name,
                                selected = pc == rootPitchClass,
                                accentColor = FB_SCALE_ROOT,
                            ) {
                                rootPitchClass = pc
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("Scale:"), color = FB_MUTED, fontSize = 11.sp)
                        scales.forEachIndexed { idx, scale ->
                            FbChip(
                                label = scale.name,
                                selected = idx == selectedScaleIndex,
                                accentColor = FB_ACTIVE_BLUE,
                            ) {
                                selectedScaleIndex = idx
                            }
                        }
                    }
                }
            }

            // Fretboard Canvas
            val canvasHeight = max(136, stringCount * 22 + 34).dp
            // Scroll inside the constraints scope: scrolling the BoxWithConstraints itself makes maxWidth infinite.
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val minCanvasWidth = (90 + 39 * maxFret).dp
                val canvasWidth = if (maxWidth > minCanvasWidth) maxWidth else minCanvasWidth
                Canvas(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .width(canvasWidth)
                        .height(canvasHeight)
                        .pointerInput(stringCount, strings, maxFret) {
                            detectTapGestures { offset ->
                                val leftPad = 42.dp.toPx()
                                val fret0Width = 34.dp.toPx()
                                val rightPad = 14.dp.toPx()
                                val nutX = leftPad + fret0Width
                                val fretWidth = (size.width - nutX - rightPad) / maxFret.toFloat()

                                val topPad = 24.dp.toPx()
                                val bottomPad = 14.dp.toPx()
                                val stringAreaHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                                val stringStep = if (stringCount <= 1) 0f else stringAreaHeight / (stringCount - 1)

                                val tappedFret = if (offset.x < nutX) {
                                    0
                                } else {
                                    (((offset.x - nutX) / fretWidth).toInt() + 1).coerceIn(1, maxFret)
                                }

                                var closestString = 1
                                var bestDist = Float.MAX_VALUE
                                for (s in 1..stringCount) {
                                    val sy = if (stringCount == 1) {
                                        topPad + stringAreaHeight * 0.5f
                                    } else {
                                        topPad + (s - 1) * stringStep
                                    }
                                    val dist = abs(offset.y - sy)
                                    if (dist < bestDist) {
                                        bestDist = dist
                                        closestString = s
                                    }
                                }

                                onFretClick(closestString, tappedFret)
                            }
                        },
                ) {
                    val leftPad = 42.dp.toPx()
                    val fret0Width = 34.dp.toPx()
                    val rightPad = 14.dp.toPx()
                    val nutX = leftPad + fret0Width
                    val fretWidth = (size.width - nutX - rightPad) / maxFret.toFloat()

                    val topPad = 24.dp.toPx()
                    val bottomPad = 14.dp.toPx()
                    val stringAreaHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                    val stringStep = if (stringCount <= 1) 0f else stringAreaHeight / (stringCount - 1)

                    fun stringY(s: Int): Float = if (stringCount == 1) {
                        topPad + stringAreaHeight * 0.5f
                    } else {
                        topPad + (s - 1) * stringStep
                    }

                    fun fretCenterX(fret: Int): Float = if (fret == 0) {
                        leftPad + fret0Width * 0.5f
                    } else {
                        nutX + (fret - 0.5f) * fretWidth
                    }

                    val boardTop = topPad - 8.dp.toPx()
                    val boardBottom = stringY(stringCount) + 8.dp.toPx()

                    // Wood fretboard background
                    drawRect(
                        color = FB_WOOD,
                        topLeft = Offset(nutX, boardTop),
                        size = Size(size.width - nutX - rightPad, boardBottom - boardTop),
                    )

                    // Fret 0 column tint
                    drawRect(
                        color = Color(0xFF1F242D),
                        topLeft = Offset(leftPad, boardTop),
                        size = Size(fret0Width, boardBottom - boardTop),
                    )

                    // Fret inlay dots
                    val centerBoardY = (boardTop + boardBottom) * 0.5f
                    INLAY_FRETS.filter { it <= maxFret }.forEach { fret ->
                        val cx = fretCenterX(fret)
                        if (fret % 12 == 0) {
                            val offset = (boardBottom - boardTop) * 0.24f
                            drawCircle(FB_INLAY.copy(alpha = 0.45f), 4.5.dp.toPx(), Offset(cx, centerBoardY - offset))
                            drawCircle(FB_INLAY.copy(alpha = 0.45f), 4.5.dp.toPx(), Offset(cx, centerBoardY + offset))
                        } else {
                            drawCircle(FB_INLAY.copy(alpha = 0.45f), 4.5.dp.toPx(), Offset(cx, centerBoardY))
                        }
                    }

                    // Fret wires & fret numbers
                    val numStyle = TextStyle(color = FB_MUTED, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    val zeroLabel = textMeasurer.measure("0", numStyle)
                    drawText(
                        zeroLabel,
                        topLeft = Offset(
                            fretCenterX(0) - zeroLabel.size.width * 0.5f,
                            (topPad - 20.dp.toPx()).coerceAtLeast(2f),
                        ),
                    )

                    for (f in 1..maxFret) {
                        val wireX = nutX + f * fretWidth
                        drawLine(
                            color = FB_FRET_WIRE,
                            start = Offset(wireX, boardTop),
                            end = Offset(wireX, boardBottom),
                            strokeWidth = 1.5.dp.toPx(),
                        )
                        if (f in INLAY_FRETS || f == 1 || f == maxFret) {
                            val measured = textMeasurer.measure("$f", numStyle)
                            drawText(
                                measured,
                                topLeft = Offset(
                                    fretCenterX(f) - measured.size.width * 0.5f,
                                    (topPad - 20.dp.toPx()).coerceAtLeast(2f),
                                ),
                            )
                        }
                    }

                    // Nut
                    drawRect(
                        color = FB_NUT,
                        topLeft = Offset(nutX - 2.dp.toPx(), boardTop),
                        size = Size(4.dp.toPx(), boardBottom - boardTop),
                    )

                    // Strings + open-string note labels
                    val openStyle = TextStyle(color = Color(0xFFD1D5DB), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    for (s in 1..stringCount) {
                        val y = stringY(s)
                        val thickness = (1.1f + (s - 1) * 0.30f).dp.toPx()
                        drawLine(
                            color = FB_STRING.copy(alpha = 0.85f),
                            start = Offset(leftPad, y),
                            end = Offset(size.width - rightPad, y),
                            strokeWidth = thickness,
                        )
                        val midi = strings[s - 1]
                        val pc = ((midi % 12) + 12) % 12
                        val octave = (midi / 12) - 1
                        val label = "${MusicTheory.NOTE_NAMES.getOrElse(pc) { "?" }}$octave"
                        val measured = textMeasurer.measure(label, openStyle)
                        drawText(
                            measured,
                            topLeft = Offset(
                                (leftPad - measured.size.width) * 0.5f,
                                y - measured.size.height * 0.5f,
                            ),
                        )
                    }

                    // Scale overlay markers
                    val activeLookup = activeNotes.associateBy { it.string to it.fret }
                    if (showScaleOverlay && selectedScale != null) {
                        val scaleNoteStyle = TextStyle(color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        for (s in 1..stringCount) {
                            val openMidi = strings[s - 1]
                            val y = stringY(s)
                            for (f in 0..maxFret) {
                                if ((s to f) !in activeLookup &&
                                    MusicTheory.fretInScale(openMidi, f, rootPitchClass, selectedScale)
                                ) {
                                    val pc = ((openMidi + f) % 12 + 12) % 12
                                    val isRoot = pc == rootPitchClass
                                    val cx = fretCenterX(f)
                                    val radius = 8.dp.toPx()
                                    drawCircle(
                                        color = if (isRoot) FB_SCALE_ROOT else FB_SCALE_NOTE.copy(alpha = 0.80f),
                                        radius = radius,
                                        center = Offset(cx, y),
                                    )
                                    val noteName = MusicTheory.NOTE_NAMES.getOrElse(pc) { "" }
                                    val measured = textMeasurer.measure(noteName, scaleNoteStyle)
                                    drawText(
                                        measured,
                                        topLeft = Offset(cx - measured.size.width * 0.5f, y - measured.size.height * 0.5f),
                                    )
                                }
                            }
                        }
                    }

                    // Active notes highlight (amber + blue ring)
                    val activeStyle = TextStyle(color = Color(0xFF111827), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    activeNotes.forEach { note ->
                        if (note.string in 1..stringCount && note.fret in 0..maxFret) {
                            val cx = fretCenterX(note.fret)
                            val cy = stringY(note.string)
                            val radius = 9.5.dp.toPx()
                            drawCircle(
                                color = if (note.isTied) FB_ACTIVE_BLUE else FB_ACTIVE_AMBER,
                                radius = radius,
                                center = Offset(cx, cy),
                            )
                            drawCircle(
                                color = if (note.isTied) FB_ACTIVE_AMBER else FB_ACTIVE_BLUE,
                                radius = radius + 1.5.dp.toPx(),
                                center = Offset(cx, cy),
                                style = Stroke(width = 1.8.dp.toPx()),
                            )
                            val fretText = if (note.isDead) "X" else "${note.fret}"
                            val measured = textMeasurer.measure(fretText, activeStyle)
                            drawText(
                                measured,
                                topLeft = Offset(cx - measured.size.width * 0.5f, cy - measured.size.height * 0.5f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FbChip(
    label: String,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        color = if (selected) accentColor.copy(alpha = 0.22f) else Color(0xFF252B36),
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, if (selected) accentColor else Color(0xFF384152)),
    ) {
        Text(
            text = label,
            color = if (selected) accentColor else Color(0xFFE5E7EB),
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
