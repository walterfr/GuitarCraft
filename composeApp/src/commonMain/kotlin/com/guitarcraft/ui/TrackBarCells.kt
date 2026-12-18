package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.guitarcraft.audio.TrackMixState
import com.guitarcraft.edit.BeatSelection
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import kotlin.math.max
import kotlin.math.min

private val GV_CELL_EMPTY = Color(0xFF2A313D)
private val CELL_GAP = 1.dp

internal data class BarCell(val track: Int, val bar: Int)

/**
 * The cells. Mouse: click, double click, drag. Touch: tap, and drag after a long press, so a plain drag still scrolls.
 * Keyboard: one Tab stop; arrows move, Enter or Space goes to the bar, Shift+Left/Right selects bars.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TrackBarCells(
    score: Score,
    mixState: TrackMixState,
    current: BarCell,
    loop: IntRange?,
    selection: BeatSelection?,
    onJumpToBar: (Int, Int) -> Unit,
    onSelectBars: (Int, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trackCount = score.tracks.size
    val barCount = score.masterBars.size
    if (trackCount == 0 || barCount == 0) return
    val jump by rememberUpdatedState(onJumpToBar)
    val selectBars by rememberUpdatedState(onSelectBars)
    var hovered by remember { mutableStateOf<BarCell?>(null) }
    var focused by remember { mutableStateOf(false) }
    var focusCell by remember { mutableStateOf(current) }
    var keyAnchor by remember { mutableStateOf<Int?>(null) }
    val paper = MaterialTheme.colorScheme.onSurface
    val cellPx = with(LocalDensity.current) { TRACK_BAR_ROW.toPx() }
    val intoView = remember { BringIntoViewRequester() }

    fun barAt(x: Float) = (x / cellPx).toInt().coerceIn(0, barCount - 1)
    fun cellAt(p: Offset) = BarCell((p.y / cellPx).toInt().coerceIn(0, trackCount - 1), barAt(p.x))
    fun rectOf(cell: BarCell) = Rect(Offset(cell.bar * cellPx, cell.track * cellPx), Size(cellPx, cellPx))

    LaunchedEffect(current) { intoView.bringIntoView(rectOf(current)) }
    LaunchedEffect(focusCell, focused) { if (focused) intoView.bringIntoView(rectOf(focusCell)) }

    val focusName = score.tracks.getOrNull(focusCell.track)?.let { cellName(it, focusCell.bar, focusCell == current) }.orEmpty()
    val gridName = tr("Bars of each track")

    Box(modifier) {
        Column(
            modifier = Modifier
                .bringIntoViewRequester(intoView)
                .onFocusChanged {
                    if (it.isFocused && !focused) focusCell = current
                    focused = it.isFocused
                }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isAltPressed) return@onKeyEvent false
                    val (track, bar) = focusCell
                    val next = when (event.key) {
                        Key.DirectionLeft -> BarCell(track, max(0, bar - 1))
                        Key.DirectionRight -> BarCell(track, min(barCount - 1, bar + 1))
                        Key.DirectionUp -> BarCell(max(0, track - 1), bar)
                        Key.DirectionDown -> BarCell(min(trackCount - 1, track + 1), bar)
                        Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                            keyAnchor = null
                            jump(track, bar)
                            return@onKeyEvent true
                        }
                        else -> return@onKeyEvent false
                    }
                    if (event.isShiftPressed && next.track == track) {
                        val anchor = keyAnchor ?: bar
                        keyAnchor = anchor
                        selectBars(track, anchor, next.bar)
                    } else {
                        keyAnchor = null
                    }
                    focusCell = next
                    true
                }
                .semantics {
                    contentDescription = gridName
                    stateDescription = focusName
                }
                .focusable()
                .pointerInput(trackCount, barCount, cellPx) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.first()
                            hovered = if (event.type == PointerEventType.Exit || change.type != PointerType.Mouse) null else cellAt(change.position)
                        }
                    }
                }
                .pointerInput(trackCount, barCount, cellPx) {
                    var lastTap: Pair<BarCell, Long>? = null
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val start = cellAt(down.position)
                        if (down.type == PointerType.Mouse) {
                            if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                            val slop = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                            if (slop != null) {
                                var to = barAt(slop.position.x)
                                selectBars(start.track, start.bar, to)
                                drag(down.id) { change ->
                                    change.consume()
                                    val bar = barAt(change.position.x)
                                    if (bar != to) {
                                        to = bar
                                        selectBars(start.track, start.bar, bar)
                                    }
                                }
                                return@awaitEachGesture
                            }
                            if (currentEvent.changes.none { it.id == down.id && it.changedToUp() }) return@awaitEachGesture
                        } else if (waitForUpOrCancellation() == null) {
                            return@awaitEachGesture
                        }
                        val last = lastTap
                        if (last != null && last.first == start && down.uptimeMillis - last.second <= viewConfiguration.doubleTapTimeoutMillis) {
                            lastTap = null
                            selectBars(start.track, start.bar, start.bar)
                        } else {
                            lastTap = start to currentEvent.changes.first().uptimeMillis
                            jump(start.track, start.bar)
                        }
                    }
                }
                .pointerInput(trackCount, barCount, cellPx) {
                    var start = BarCell(0, 0)
                    var to = 0
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            start = cellAt(it)
                            to = start.bar
                            selectBars(start.track, start.bar, to)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val bar = barAt(change.position.x)
                            if (bar != to) {
                                to = bar
                                selectBars(start.track, start.bar, bar)
                            }
                        },
                    )
                }
                .drawWithContent {
                    drawContent()
                    hovered?.let { drawRect(paper.copy(alpha = 0.18f), rectOf(it).topLeft, rectOf(it).size) }
                    if (focused) drawRect(paper, rectOf(focusCell).topLeft, rectOf(focusCell).size, style = Stroke(2.dp.toPx()))
                },
        ) {
            score.tracks.forEach { track ->
                TrackCells(
                    track = track,
                    barCount = barCount,
                    audible = mixState.isAudible(track.index),
                    currentBar = current.bar.takeIf { current.track == track.index },
                    loop = loop,
                    selectedBars = selection?.takeIf { it.trackIndex == track.index }?.let { it.start.barIndex..it.end.barIndex },
                    onBar = { jump(track.index, it) },
                )
            }
        }
    }
}

private fun Track.hasNotes(bar: Int): Boolean =
    bars.getOrNull(bar)?.voices?.any { voice -> voice.beats.any { !it.isRest && !it.isEmpty && it.notes.isNotEmpty() } } == true

@Composable
private fun cellName(track: Track, bar: Int, isCurrent: Boolean): String = listOfNotNull(
    trackName(track),
    tr("Bar %1", bar + 1),
    if (track.hasNotes(bar)) tr("Has notes") else tr("Empty"),
    if (isCurrent) tr("Current") else null,
).joinToString()

// ponytail: one node per cell, for its accessible name; draw rows on one canvas if scores with thousands of bars feel slow.
@Composable
private fun TrackCells(
    track: Track,
    barCount: Int,
    audible: Boolean,
    currentBar: Int?,
    loop: IntRange?,
    selectedBars: IntRange?,
    onBar: (Int) -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onPrimary
    val paper = MaterialTheme.colorScheme.onSurface
    val ownColor = trackBarColor(track.colorRgb, track.index)
    val noteColor = if (audible) ownColor else lerp(GV_CELL_EMPTY, ownColor, 0.4f)
    Row {
        repeat(barCount) { bar ->
            val base = if (track.hasNotes(bar)) noteColor else GV_CELL_EMPTY
            val isSelected = selectedBars != null && bar in selectedBars
            val color = if (isSelected) lerp(base, paper, 0.4f) else base
            val name = cellName(track, bar, bar == currentBar)
            Box(
                modifier = Modifier
                    .size(TRACK_BAR_ROW)
                    .semantics {
                        contentDescription = name
                        selected = isSelected
                        onClick { onBar(bar); true }
                    }
                    .drawBehind {
                        val side = size.width - CELL_GAP.toPx()
                        drawRect(color, size = Size(side, side))
                        if (loop != null && bar in loop) drawRect(GV_LOOP_EMERALD, size = Size(size.width, 2.dp.toPx()))
                        val contrast = if (color.luminance() > 0.18f) ink else paper
                        if (bar == currentBar) drawCurrentMark(side, contrast)
                        if (isSelected) {
                            val line = 3.dp.toPx()
                            if (bar == selectedBars.first) drawRect(contrast, size = Size(line, side))
                            if (bar == selectedBars.last) drawRect(contrast, Offset(side - line, 0f), Size(line, side))
                        }
                    },
            )
        }
    }
}

private fun DrawScope.drawCurrentMark(side: Float, color: Color) {
    val mark = side * 0.5f
    drawRoundRect(color, Offset((side - mark) / 2f, (side - mark) / 2f), Size(mark, mark), CornerRadius(3.dp.toPx()))
}
