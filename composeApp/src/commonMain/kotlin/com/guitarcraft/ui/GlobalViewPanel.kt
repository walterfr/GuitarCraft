package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guitarcraft.audio.TrackMixState
import com.guitarcraft.model.Score
import kotlin.math.max
import kotlin.math.min

private val GV_BG = Color(0xFF1A1E25)
private val GV_HEADER_BG = Color(0xFF14181F)
private val GV_ROW_BG = Color(0xFF202530)
private val GV_ROW_SELECTED_BG = Color(0xFF273142)
private val GV_CELL_EMPTY = Color(0xFF171B22)
private val GV_CELL_FILLED = Color(0xFF3B82F6)
private val GV_CELL_FILLED_MUTED = Color(0xFF475569)
private val GV_ACTIVE_AMBER = Color(0xFFE8A23A)
private val GV_LOOP_EMERALD = Color(0xFF10B981)
private val GV_MUTE_RED = Color(0xFFF87171)
private val GV_SOLO_AMBER = Color(0xFFE8A23A)
private val GV_TEXT_MUTED = Color(0xFF9CA3AF)

private val CELL_WIDTH = 34.dp
private val ROW_HEIGHT = 44.dp
private val BAR_HEADER_HEIGHT = 30.dp

@Composable
fun GlobalViewPanel(
    score: Score,
    mixState: TrackMixState,
    selectedTrackIndex: Int,
    activeBarIndex: Int?,
    loopStartBar: Int?,
    loopEndBar: Int?,
    onSelectTrack: (Int) -> Unit,
    onJumpToBar: (trackIndex: Int, barIndex: Int) -> Unit,
    onMixChange: (TrackMixState) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hScroll = rememberScrollState()
    val vScroll = rememberScrollState()

    val loopMin = when {
        loopStartBar != null && loopEndBar != null -> min(loopStartBar, loopEndBar)
        loopStartBar != null -> loopStartBar
        else -> null
    }
    val loopMax = when {
        loopStartBar != null && loopEndBar != null -> max(loopStartBar, loopEndBar)
        loopStartBar != null -> loopStartBar
        else -> null
    }

    Surface(
        modifier = modifier,
        color = GV_BG,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GV_HEADER_BG)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = tr("Track Overview (F8)"),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    LegendChip(color = GV_CELL_FILLED, label = tr("Notes"))
                    LegendChip(color = GV_ACTIVE_AMBER, label = tr("Current"))
                    LegendChip(color = GV_LOOP_EMERALD, label = tr("Loop"))
                }
                OutlinedButton(
                    onClick = onClose,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(tr("Close"), fontSize = 11.sp)
                }
            }

            // Matrix body: synced vertical scroll, fixed left column + horizontally scrollable bar grid
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(vScroll)
                    .padding(bottom = 6.dp),
            ) {
                // Left fixed column (Header + Track Controls)
                Column(
                    modifier = Modifier
                        .width(248.dp)
                        .background(GV_HEADER_BG),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(BAR_HEADER_HEIGHT)
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = tr("Tracks (%1)", score.tracks.size),
                            color = GV_TEXT_MUTED,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    score.tracks.forEach { track ->
                        val isSelected = track.index == selectedTrackIndex
                        val isMuted = track.index in mixState.mutedTracks
                        val isSolo = track.index in mixState.soloTracks
                        val audible = mixState.isAudible(track.index)
                        val vol = (mixState.trackVolumes[track.index] ?: 1f).coerceIn(0f, 1.25f)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(ROW_HEIGHT)
                                .background(if (isSelected) GV_ROW_SELECTED_BG else GV_ROW_BG)
                                .border(
                                    width = if (isSelected) 1.dp else 0.5.dp,
                                    color = if (isSelected) Color(0xFF60A5FA) else Color(0xFF282E3A),
                                )
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "${track.index + 1}. ${track.name.ifBlank { tr("Track %1", track.index + 1) }}",
                                color = if (audible) Color.White else GV_TEXT_MUTED,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable { onSelectTrack(track.index) }
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                            )

                            MixToggleChip(
                                label = "M",
                                active = isMuted,
                                activeColor = GV_MUTE_RED,
                            ) {
                                val next = if (isMuted) mixState.mutedTracks - track.index else mixState.mutedTracks + track.index
                                onMixChange(mixState.copy(mutedTracks = next))
                            }

                            MixToggleChip(
                                label = "S",
                                active = isSolo,
                                activeColor = GV_SOLO_AMBER,
                            ) {
                                val next = if (isSolo) mixState.soloTracks - track.index else mixState.soloTracks + track.index
                                onMixChange(mixState.copy(soloTracks = next))
                            }

                            ValueSlider(
                                value = vol,
                                onValueChange = { nextVol ->
                                    onMixChange(
                                        mixState.copy(trackVolumes = mixState.trackVolumes + (track.index to nextVol)),
                                    )
                                },
                                valueRange = 0f..1.25f,
                                modifier = Modifier.width(64.dp),
                            )
                        }
                    }
                }

                // Right horizontally scrollable bar grid
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(hScroll),
                ) {
                    // Master bar numbers header
                    Row(
                        modifier = Modifier
                            .height(BAR_HEADER_HEIGHT)
                            .background(GV_HEADER_BG),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        score.masterBars.forEachIndexed { barIdx, masterBar ->
                            val isActive = barIdx == activeBarIndex
                            val inLoop = loopMin != null && loopMax != null && barIdx in loopMin..loopMax
                            val bg = when {
                                isActive -> GV_ACTIVE_AMBER.copy(alpha = 0.25f)
                                inLoop -> GV_LOOP_EMERALD.copy(alpha = 0.22f)
                                else -> Color.Transparent
                            }
                            val textColor = when {
                                isActive -> GV_ACTIVE_AMBER
                                inLoop -> GV_LOOP_EMERALD
                                else -> GV_TEXT_MUTED
                            }

                            Box(
                                modifier = Modifier
                                    .width(CELL_WIDTH)
                                    .height(BAR_HEADER_HEIGHT)
                                    .background(bg)
                                    .border(0.5.dp, Color(0xFF282E3A))
                                    .clickable { onJumpToBar(selectedTrackIndex, barIdx) },
                                contentAlignment = Alignment.Center,
                            ) {
                                val markerDot = if (masterBar.marker != null) "•" else ""
                                Text(
                                    text = "${barIdx + 1}$markerDot",
                                    color = textColor,
                                    fontSize = 10.sp,
                                    fontWeight = if (isActive || inLoop) FontWeight.Bold else FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // Track rows x bars
                    score.tracks.forEach { track ->
                        val isSelectedTrack = track.index == selectedTrackIndex
                        val audible = mixState.isAudible(track.index)

                        Row(
                            modifier = Modifier
                                .height(ROW_HEIGHT)
                                .background(if (isSelectedTrack) GV_ROW_SELECTED_BG else GV_ROW_BG),
                        ) {
                            score.masterBars.indices.forEach { barIdx ->
                                val bar = track.bars.getOrNull(barIdx)
                                val hasNotes = bar?.voices?.any { voice ->
                                    voice.beats.any { beat -> !beat.isRest && !beat.isEmpty && beat.notes.isNotEmpty() }
                                } == true
                                val isActive = barIdx == activeBarIndex
                                val inLoop = loopMin != null && loopMax != null && barIdx in loopMin..loopMax

                                val borderColor = when {
                                    isActive -> GV_ACTIVE_AMBER
                                    inLoop -> GV_LOOP_EMERALD
                                    else -> Color(0xFF282E3A)
                                }
                                val cellOverlay = when {
                                    isActive -> GV_ACTIVE_AMBER.copy(alpha = 0.16f)
                                    inLoop -> GV_LOOP_EMERALD.copy(alpha = 0.14f)
                                    else -> Color.Transparent
                                }
                                val fillColor = when {
                                    hasNotes && audible -> GV_CELL_FILLED.copy(alpha = if (isSelectedTrack) 0.90f else 0.68f)
                                    hasNotes -> GV_CELL_FILLED_MUTED.copy(alpha = 0.55f)
                                    else -> GV_CELL_EMPTY
                                }

                                Box(
                                    modifier = Modifier
                                        .width(CELL_WIDTH)
                                        .height(ROW_HEIGHT)
                                        .background(cellOverlay)
                                        .border(if (isActive || inLoop) 1.dp else 0.5.dp, borderColor)
                                        .clickable { onJumpToBar(track.index, barIdx) }
                                        .padding(4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(18.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(fillColor),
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

@Composable
private fun MixToggleChip(
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .size(width = 22.dp, height = 22.dp)
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick),
        color = if (active) activeColor.copy(alpha = 0.25f) else Color(0xFF2A313D),
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, if (active) activeColor else Color(0xFF3A4352)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = if (active) activeColor else Color(0xFFCBD5E1),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun LegendChip(
    color: Color,
    label: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color),
        )
        Text(text = label, color = GV_TEXT_MUTED, fontSize = 10.sp)
    }
}
