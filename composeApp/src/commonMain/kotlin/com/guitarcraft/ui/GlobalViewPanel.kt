package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guitarcraft.audio.TrackMixState
import com.guitarcraft.edit.BeatSelection
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val GV_BG = Color(0xFF1A1E25)
private val GV_HEADER_BG = Color(0xFF14181F)
private val GV_ROW_SELECTED_BG = Color(0xFF273142)
private val GV_ACTIVE_AMBER = Color(0xFFE8A23A)
internal val GV_LOOP_EMERALD = Color(0xFF10B981)
private val GV_MUTE_RED = Color(0xFFF87171)
private val GV_TEXT_MUTED = Color(0xFF9CA3AF)

/** Shared with the Rust app. */
private val TRACK_PALETTE = listOf(
    Color(0xFF4E9AD6),
    Color(0xFF52B788),
    Color(0xFFE06C75),
    Color(0xFFA67CD8),
    Color(0xFF3EB4B0),
    Color(0xFFD97757),
    Color(0xFF7BA05B),
    Color(0xFFC98A3A),
)

/** A track colour with every channel below this is too dark to tell from an empty cell. */
private const val MIN_BRIGHTEST_CHANNEL = 0x60

/** Row height and cell width. */
internal val TRACK_BAR_ROW = 24.dp
private val LEFT_WIDTH = 300.dp

/** Below this panel width the left block loses its volume slider and some of the name, so that cells stay visible. */
private val COMPACT_BELOW = 600.dp
private val LEFT_WIDTH_COMPACT = 176.dp

/** The track's own colour, or one of the shared palette when it is not set or too dark. */
internal fun trackBarColor(colorRgb: Int, trackIndex: Int): Color {
    val brightest = maxOf((colorRgb shr 16) and 0xFF, (colorRgb shr 8) and 0xFF, colorRgb and 0xFF)
    return if (brightest < MIN_BRIGHTEST_CHANNEL) {
        TRACK_PALETTE[trackIndex % TRACK_PALETTE.size]
    } else {
        Color(colorRgb or (0xFF shl 24))
    }
}

/**
 * Shows or hides [track] in the several-track score: the new hidden tracks and the new current track.
 * The last visible track stays; hiding the current one makes the nearest visible track current (the next one on a tie).
 */
internal fun toggleTrackVisible(track: Int, current: Int, hidden: Set<Int>, trackCount: Int): Pair<Set<Int>, Int> {
    if (track in hidden) return hidden - track to current
    val visible = (0 until trackCount).filter { it !in hidden && it != track }
    if (visible.isEmpty()) return hidden to current
    val next = if (track == current) visible.sortedDescending().minBy { abs(it - track) } else current
    return hidden + track to next
}

/** The track bar: one row per track with its controls, and one cell per bar. */
@Composable
fun GlobalViewPanel(
    score: Score,
    mixState: TrackMixState,
    selectedTrackIndex: Int,
    currentBarIndex: Int,
    loopStartBar: Int?,
    loopEndBar: Int?,
    selection: BeatSelection?,
    multiTrack: Boolean,
    hiddenTracks: Set<Int>,
    onSelectTrack: (Int) -> Unit,
    onJumpToBar: (trackIndex: Int, barIndex: Int) -> Unit,
    onSelectBars: (trackIndex: Int, fromBar: Int, toBar: Int) -> Unit,
    onMixChange: (TrackMixState) -> Unit,
    onToggleMultiTrack: () -> Unit,
    onToggleTrackVisible: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hScroll = rememberScrollState()
    val loop = loopStartBar?.let { a -> (loopEndBar ?: a).let { b -> min(a, b)..max(a, b) } }

    Surface(modifier = modifier, color = GV_BG) {
        BoxWithConstraints {
            val compact = maxWidth < COMPACT_BELOW
            val leftWidth = if (compact) LEFT_WIDTH_COMPACT else LEFT_WIDTH
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().height(TRACK_BAR_ROW).background(GV_HEADER_BG)) {
                    Row(
                        modifier = Modifier.width(leftWidth).fillMaxHeight().padding(start = 8.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HeaderText(tr("Tracks (%1)", score.tracks.size), Modifier.weight(1f))
                        PanelToggle(multiTrack, tr("Multitrack View (Score)"), GV_ACTIVE_AMBER, icon = StudioIcons.Layers) { onToggleMultiTrack() }
                        Box(
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .size(22.dp, 20.dp)
                                .focusOutline()
                                .clip(RoundedCornerShape(4.dp))
                                .clickable(role = Role.Button, onClick = onClose),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(StudioIcons.Close, contentDescription = tr("Close"), tint = GV_TEXT_MUTED, modifier = Modifier.size(14.dp))
                        }
                    }
                    BarStrip(score.masterBars.size, hScroll, onBar = { onJumpToBar(selectedTrackIndex, it) }) {
                        BarNumbers(score.masterBars.size, currentBarIndex, loop) { onJumpToBar(selectedTrackIndex, it) }
                    }
                }

                Row(modifier = Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Column(modifier = Modifier.width(leftWidth)) {
                        score.tracks.forEach { track ->
                            val visible = if (multiTrack) track.index !in hiddenTracks else track.index == selectedTrackIndex
                            TrackControls(
                                track = track,
                                isCurrent = track.index == selectedTrackIndex,
                                visible = visible,
                                canToggleVisible = !multiTrack || !visible || score.tracks.size - hiddenTracks.size > 1,
                                showVolume = !compact,
                                mixState = mixState,
                                onSelect = { onSelectTrack(track.index) },
                                onToggleVisible = { if (multiTrack) onToggleTrackVisible(track.index) else onSelectTrack(track.index) },
                                onMixChange = onMixChange,
                            )
                        }
                    }
                    TrackBarCells(
                        score = score,
                        mixState = mixState,
                        current = BarCell(selectedTrackIndex, currentBarIndex),
                        loop = loop,
                        selection = selection,
                        onJumpToBar = onJumpToBar,
                        onSelectBars = onSelectBars,
                        modifier = Modifier.weight(1f).horizontalScroll(hScroll),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().height(TRACK_BAR_ROW).background(GV_HEADER_BG),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HeaderText(tr("Sections"), Modifier.width(leftWidth).padding(start = 8.dp))
                    BarStrip(score.masterBars.size, hScroll, onBar = { onJumpToBar(selectedTrackIndex, it) }) {
                        SectionNames(score.masterBars)
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderText(text: String, modifier: Modifier) {
    Text(
        text = text,
        color = GV_TEXT_MUTED,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun TrackControls(
    track: Track,
    isCurrent: Boolean,
    visible: Boolean,
    canToggleVisible: Boolean,
    showVolume: Boolean,
    mixState: TrackMixState,
    onSelect: () -> Unit,
    onToggleVisible: () -> Unit,
    onMixChange: (TrackMixState) -> Unit,
) {
    val index = track.index
    val name = trackName(track)
    val muted = index in mixState.mutedTracks
    val solo = index in mixState.soloTracks
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(TRACK_BAR_ROW)
            .background(if (isCurrent) GV_ROW_SELECTED_BG else GV_BG)
            .padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(trackBarColor(track.colorRgb, index)))
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .focusOutline()
                .selectable(selected = isCurrent, role = Role.Tab, onClick = onSelect)
                .padding(start = 4.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${index + 1}", color = GV_TEXT_MUTED, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 1, modifier = Modifier.width(18.dp))
            Text(
                text = name,
                color = if (mixState.isAudible(index)) MaterialTheme.colorScheme.onSurface else GV_TEXT_MUTED,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PanelToggle(
            on = visible,
            name = tr("Show in score: %1", name),
            activeColor = null,
            icon = if (visible) StudioIcons.Eye else StudioIcons.EyeOff,
            enabled = canToggleVisible,
        ) { onToggleVisible() }
        PanelToggle(muted, tr("Mute: %1", name), GV_MUTE_RED, letter = "M") {
            onMixChange(mixState.copy(mutedTracks = if (muted) mixState.mutedTracks - index else mixState.mutedTracks + index))
        }
        PanelToggle(solo, tr("Solo: %1", name), GV_ACTIVE_AMBER, letter = "S") {
            onMixChange(mixState.copy(soloTracks = if (solo) mixState.soloTracks - index else mixState.soloTracks + index))
        }
        if (showVolume) {
            val volume = (mixState.trackVolumes[index] ?: 1f).coerceIn(0f, 1.5f)
            val volumeName = tr("Volume: %1", name)
            ValueSlider(
                value = volume,
                onValueChange = { onMixChange(mixState.copy(trackVolumes = mixState.trackVolumes + (index to it))) },
                valueRange = 0f..1.5f,
                compact = true,
                modifier = Modifier
                    .padding(start = 6.dp)
                    .width(90.dp)
                    .height(20.dp)
                    .focusOutline()
                    .semantics {
                        contentDescription = volumeName
                        stateDescription = "${(volume * 100).roundToInt()}%"
                    },
            )
        }
    }
}

@Composable
internal fun trackName(track: Track): String = track.name.ifBlank { tr("Track %1", track.index + 1) }

/** Outline while the control has the keyboard focus. */
@Composable
private fun Modifier.focusOutline(): Modifier {
    var focused by remember { mutableStateOf(false) }
    val color = if (focused) MaterialTheme.colorScheme.onSurface else Color.Transparent
    return onFocusChanged { focused = it.hasFocus }.border(1.dp, color, RoundedCornerShape(4.dp))
}

/** A small on/off button; with no [activeColor] only its icon shows the state. */
@Composable
private fun PanelToggle(
    on: Boolean,
    name: String,
    activeColor: Color?,
    letter: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onToggle: () -> Unit,
) {
    val filled = on && activeColor != null
    val tint = when {
        filled -> MaterialTheme.colorScheme.onPrimary
        on -> MaterialTheme.colorScheme.onSurface
        else -> GV_TEXT_MUTED
    }
    Box(
        modifier = Modifier
            .padding(start = 2.dp)
            .size(22.dp, 20.dp)
            .focusOutline()
            .clip(RoundedCornerShape(4.dp))
            .background(if (on && activeColor != null) activeColor else Color.Transparent)
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = { onToggle() })
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        if (letter != null) Text(letter, color = tint, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
    }
}

/** A row above or below the cells that scrolls sideways with them; a tap gives the bar under the pointer. */
@Composable
private fun RowScope.BarStrip(barCount: Int, hScroll: ScrollState, onBar: (Int) -> Unit, content: @Composable () -> Unit) {
    val currentOnBar by rememberUpdatedState(onBar)
    Box(modifier = Modifier.weight(1f).horizontalScroll(hScroll)) {
        Box(
            modifier = Modifier
                .size(TRACK_BAR_ROW * barCount, TRACK_BAR_ROW)
                .pointerInput(barCount) {
                    detectTapGestures { currentOnBar((it.x / TRACK_BAR_ROW.toPx()).toInt().coerceIn(0, max(0, barCount - 1))) }
                },
        ) { content() }
    }
}

@Composable
private fun BarNumbers(barCount: Int, currentBar: Int, loop: IntRange?, onBar: (Int) -> Unit) {
    Row {
        repeat(barCount) { bar ->
            val isCurrent = bar == currentBar
            val inLoop = loop != null && bar in loop
            val description = listOfNotNull(
                tr("Bar %1", bar + 1),
                if (isCurrent) tr("Current") else null,
                if (inLoop) tr("Loop") else null,
            ).joinToString()
            Box(
                modifier = Modifier
                    .size(TRACK_BAR_ROW)
                    .semantics {
                        contentDescription = description
                        onClick { onBar(bar); true }
                    }
                    .drawBehind {
                        if (inLoop) drawRect(GV_LOOP_EMERALD.copy(alpha = 0.22f))
                        if (isCurrent) {
                            val half = 5.dp.toPx()
                            val marker = Path().apply {
                                moveTo(center.x - half, 0f)
                                lineTo(center.x + half, 0f)
                                lineTo(center.x, half)
                                close()
                            }
                            drawPath(marker, GV_ACTIVE_AMBER)
                        }
                    },
                contentAlignment = Alignment.BottomCenter,
            ) {
                if (bar == 0 || (bar + 1) % 4 == 0) {
                    Text(
                        text = "${bar + 1}",
                        color = if (isCurrent) GV_ACTIVE_AMBER else GV_TEXT_MUTED,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = 2.dp).wrapContentWidth(unbounded = true),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionNames(masterBars: List<MasterBar>) {
    val starts = masterBars.indices.filter { masterBars[it].marker != null }
    starts.forEachIndexed { i, bar ->
        val bars = (starts.getOrNull(i + 1) ?: masterBars.size) - bar
        Row(
            modifier = Modifier
                .offset(x = TRACK_BAR_ROW * bar)
                .size(TRACK_BAR_ROW * bars, TRACK_BAR_ROW)
                .padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.padding(start = 4.dp, end = 4.dp).size(9.dp, 12.dp)) {
                val pole = 1.5.dp.toPx()
                drawRect(GV_ACTIVE_AMBER, size = Size(pole, size.height))
                val flag = Path().apply {
                    moveTo(pole, 0f)
                    lineTo(size.width, size.height * 0.3f)
                    lineTo(pole, size.height * 0.6f)
                    close()
                }
                drawPath(flag, GV_ACTIVE_AMBER)
            }
            Text(
                text = masterBars[bar].marker?.title.orEmpty(),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
