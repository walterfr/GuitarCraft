package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.guitarcraft.theory.ChordDiagramShape
import com.guitarcraft.theory.MusicTheory

private val CHORD_DIALOG_BG = Color(0xFF1A1E25)
private val CHORD_CARD_BG = Color(0xFF222731)
private val CHORD_ACCENT = Color(0xFF60A5FA)
private val CHORD_AMBER = Color(0xFFE8A23A)
private val CHORD_MUTED = Color(0xFF9CA3AF)

private val ROOT_FILTERS = listOf(tr("All"), "C", "D", "E", "F", "G", "A", "B")

@Composable
fun ChordLibraryDialog(
    onSelectChord: (String) -> Unit,
    onClearChord: () -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedRoot by remember { mutableStateOf(tr("All")) }
    val filteredChords = remember(selectedRoot) {
        if (selectedRoot == tr("All")) {
            MusicTheory.CHORD_LIBRARY
        } else {
            MusicTheory.CHORD_LIBRARY.filter { it.root.startsWith(selectedRoot, ignoreCase = true) }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 320.dp, max = 560.dp),
            color = CHORD_DIALOG_BG,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Color(0xFF333C4A)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = tr("Chord Library"),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = tr(if (filteredChords.size == 1) "%1 chord" else "%1 chords", filteredChords.size),
                        color = CHORD_MUTED,
                        fontSize = 11.sp,
                    )
                }

                // Root filter chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ROOT_FILTERS.forEach { root ->
                        val active = selectedRoot == root
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { selectedRoot = root },
                            color = if (active) CHORD_ACCENT.copy(alpha = 0.22f) else CHORD_CARD_BG,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, if (active) CHORD_ACCENT else Color(0xFF363F4D)),
                        ) {
                            Text(
                                text = root,
                                color = if (active) Color(0xFF93C5FD) else Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                // Scrollable 3-column chord diagram grid
                val rows = filteredChords.chunked(3)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rows.forEach { rowChords ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowChords.forEach { chord ->
                                ChordCard(
                                    chord = chord,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onSelectChord(chord.name) },
                                )
                            }
                            val missing = 3 - rowChords.size
                            for (i in 0 until missing) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                // Footer buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onClearChord,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(tr("Remove chord"), color = Color(0xFFF87171), fontSize = 12.sp)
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

@Composable
private fun ChordCard(
    chord: ChordDiagramShape,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val textMeasurer = rememberTextMeasurer()

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        color = CHORD_CARD_BG,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, Color(0xFF333C4B)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = chord.name,
                color = CHORD_AMBER,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Canvas(
                modifier = Modifier
                    .width(78.dp)
                    .height(84.dp),
            ) {
                val leftPad = 16.dp.toPx()
                val rightPad = 8.dp.toPx()
                val topPad = 14.dp.toPx()
                val bottomPad = 6.dp.toPx()

                val gridWidth = size.width - leftPad - rightPad
                val gridHeight = size.height - topPad - bottomPad
                val stringStep = gridWidth / 5f
                val fretStep = gridHeight / 5f

                val markerStyle = TextStyle(color = Color(0xFFD1D5DB), fontSize = 8.sp, fontWeight = FontWeight.Bold)
                val baseFretStyle = TextStyle(color = CHORD_MUTED, fontSize = 8.sp, fontWeight = FontWeight.SemiBold)
                val fingerStyle = TextStyle(color = Color(0xFF111827), fontSize = 7.sp, fontWeight = FontWeight.Bold)

                // Base fret indicator when shifted above fret 1
                if (chord.baseFret > 1) {
                    val baseLabel = textMeasurer.measure("${chord.baseFret}fr", baseFretStyle)
                    drawText(
                        baseLabel,
                        topLeft = Offset(0f, topPad + fretStep * 0.5f - baseLabel.size.height * 0.5f),
                    )
                }

                // 6 vertical string lines (index 0 = low E left, index 5 = high E right)
                for (s in 0 until 6) {
                    val x = leftPad + s * stringStep
                    drawLine(
                        color = Color(0xFF9CA3AF),
                        start = Offset(x, topPad),
                        end = Offset(x, topPad + gridHeight),
                        strokeWidth = 1.dp.toPx(),
                    )
                }

                // 6 horizontal fret lines (5 fret spaces)
                for (f in 0..5) {
                    val y = topPad + f * fretStep
                    val isNut = f == 0 && chord.baseFret <= 1
                    drawLine(
                        color = if (isNut) Color(0xFFE5DEC9) else Color(0xFF6B7280),
                        start = Offset(leftPad, y),
                        end = Offset(leftPad + gridWidth, y),
                        strokeWidth = if (isNut) 3.dp.toPx() else 1.dp.toPx(),
                    )
                }

                // Fret markers (-1 = X, 0 = O, >0 = fretted dot)
                for (s in 0 until 6) {
                    val fret = chord.frets.getOrNull(s) ?: -1
                    val x = leftPad + s * stringStep
                    when {
                        fret < 0 -> {
                            val m = textMeasurer.measure("x", markerStyle)
                            drawText(m, topLeft = Offset(x - m.size.width * 0.5f, 0f))
                        }
                        fret == 0 -> {
                            drawCircle(
                                color = Color(0xFFD1D5DB),
                                radius = 3.2.dp.toPx(),
                                center = Offset(x, topPad - 6.dp.toPx()),
                                style = Stroke(width = 1.2.dp.toPx()),
                            )
                        }
                        else -> {
                            val relFret = if (chord.baseFret <= 1) fret else fret - chord.baseFret + 1
                            if (relFret in 1..5) {
                                val cy = topPad + (relFret - 0.5f) * fretStep
                                val r = 4.6.dp.toPx()
                                drawCircle(
                                    color = CHORD_AMBER,
                                    radius = r,
                                    center = Offset(x, cy),
                                )
                                val finger = chord.fingers.getOrNull(s) ?: 0
                                if (finger > 0) {
                                    val fm = textMeasurer.measure("$finger", fingerStyle)
                                    drawText(
                                        fm,
                                        topLeft = Offset(x - fm.size.width * 0.5f, cy - fm.size.height * 0.5f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
