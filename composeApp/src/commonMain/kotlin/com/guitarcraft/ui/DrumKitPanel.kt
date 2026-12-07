package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guitarcraft.layout.PercussionMap
import com.guitarcraft.layout.PercussionNoteHead
import com.guitarcraft.layout.PercussionPiece

private val DK_BG = Color(0xFF1A1E25)
private val DK_HEADER_BG = Color(0xFF181C22)
private val DK_GROUP_BG = Color(0xFF222731)
private val DK_PAD_BG = Color(0xFF2A313D)
private val DK_PAD_ACTIVE_BG = Color(0xFF45361B)
private val DK_BORDER_IDLE = Color(0xFF333B48)
private val DK_ACTIVE_AMBER = Color(0xFFE8A23A)
private val DK_ACTIVE_SUBTEXT = Color(0xFFFDE68A)
private val DK_MUTED = Color(0xFF9CA3AF)

private data class DrumGroup(
    val title: String,
    val midis: List<Int>,
)

private val DRUM_GROUPS: List<DrumGroup> = listOf(
    DrumGroup(
        title = tr("Cymbals & Hi-hat"),
        midis = listOf(42, 44, 46, 49, 51, 53, 55, 57),
    ),
    DrumGroup(
        title = tr("Snare & Toms"),
        midis = listOf(37, 38, 40, 48, 47, 45, 41),
    ),
    DrumGroup(
        title = tr("Kick & Percussion"),
        midis = listOf(36, 35, 39, 54, 56),
    ),
)

/**
 * Interactive General MIDI drum kit bottom dock grouped by cymbals, shells, and kick/percussion.
 */
@Composable
fun DrumKitPanel(
    activeDrumMidis: Set<Int>,
    onPadClick: (midi: Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeReadout = if (activeDrumMidis.isEmpty()) {
        "—"
    } else {
        activeDrumMidis.sorted().joinToString(" · ") { midi ->
            val piece = PercussionMap.pieceForMidi(midi)
            "${piece.shortLabel} ($midi)"
        }
    }

    Surface(
        modifier = modifier,
        color = DK_BG,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DK_HEADER_BG)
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
                        text = tr("GM Drum Kit (click to insert)"),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = activeReadout,
                        color = if (activeDrumMidis.isEmpty()) DK_MUTED else DK_ACTIVE_AMBER,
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

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DRUM_GROUPS.forEach { group ->
                    DrumGroupSection(
                        group = group,
                        activeDrumMidis = activeDrumMidis,
                        onPadClick = onPadClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun DrumGroupSection(
    group: DrumGroup,
    activeDrumMidis: Set<Int>,
    onPadClick: (midi: Int) -> Unit,
) {
    val pieces = group.midis.map { PercussionMap.pieceForMidi(it) }
    val splitIdx = (pieces.size + 1) / 2
    val topRow = pieces.take(splitIdx)
    val bottomRow = pieces.drop(splitIdx)

    Surface(
        color = DK_GROUP_BG,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, DK_BORDER_IDLE),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = group.title,
                color = DK_MUTED,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                topRow.forEach { piece ->
                    DrumPadCard(
                        piece = piece,
                        isActive = piece.midi in activeDrumMidis,
                        onClick = { onPadClick(piece.midi) },
                    )
                }
            }
            if (bottomRow.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    bottomRow.forEach { piece ->
                        DrumPadCard(
                            piece = piece,
                            isActive = piece.midi in activeDrumMidis,
                            onClick = { onPadClick(piece.midi) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrumPadCard(
    piece: PercussionPiece,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(6.dp)
    val bgColor = if (isActive) DK_PAD_ACTIVE_BG else DK_PAD_BG
    val borderColor = if (isActive) DK_ACTIVE_AMBER else DK_BORDER_IDLE
    val accentColor = if (isActive) DK_ACTIVE_AMBER else Color(0xFFE5E7EB)

    Surface(
        modifier = Modifier
            .width(102.dp)
            .clip(shape)
            .clickable(onClick = onClick),
        color = bgColor,
        shape = shape,
        border = BorderStroke(if (isActive) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = piece.shortLabel,
                    color = accentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                NoteHeadShapeIcon(
                    noteHead = piece.noteHead,
                    color = accentColor,
                )
            }
            Text(
                text = piece.name,
                color = if (isActive) DK_ACTIVE_SUBTEXT else DK_MUTED,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "MIDI ${piece.midi}",
                color = if (isActive) DK_ACTIVE_AMBER else Color(0xFF6B7280),
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun NoteHeadShapeIcon(
    noteHead: PercussionNoteHead,
    color: Color,
) {
    Canvas(modifier = Modifier.size(11.dp)) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.5f
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        val pad = 1.5.dp.toPx()

        when (noteHead) {
            PercussionNoteHead.NORMAL -> {
                drawOval(
                    color = color,
                    topLeft = Offset(pad * 0.5f, pad * 1.1f),
                    size = androidx.compose.ui.geometry.Size(w - pad, h - pad * 2.2f),
                )
            }
            PercussionNoteHead.CROSS -> {
                drawLine(color, Offset(pad, pad), Offset(w - pad, h - pad), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(color, Offset(w - pad, pad), Offset(pad, h - pad), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            PercussionNoteHead.CIRCLE_CROSS -> {
                drawCircle(color = color, radius = (w * 0.5f) - 1f, center = Offset(cx, cy), style = stroke)
                val inset = pad + 1.dp.toPx()
                drawLine(color, Offset(inset, inset), Offset(w - inset, h - inset), strokeWidth = stroke.width * 0.85f, cap = StrokeCap.Round)
                drawLine(color, Offset(w - inset, inset), Offset(inset, h - inset), strokeWidth = stroke.width * 0.85f, cap = StrokeCap.Round)
            }
            PercussionNoteHead.DIAMOND -> {
                val path = Path().apply {
                    moveTo(cx, pad * 0.5f)
                    lineTo(w - pad * 0.5f, cy)
                    lineTo(cx, h - pad * 0.5f)
                    lineTo(pad * 0.5f, cy)
                    close()
                }
                drawPath(path = path, color = color, style = stroke)
            }
            PercussionNoteHead.TRIANGLE -> {
                val path = Path().apply {
                    moveTo(cx, pad * 0.5f)
                    lineTo(w - pad * 0.5f, h - pad * 0.5f)
                    lineTo(pad * 0.5f, h - pad * 0.5f)
                    close()
                }
                drawPath(path = path, color = color, style = stroke)
            }
        }
    }
}
