package com.guitarcraft.app

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.guitarcraft.ui.ValueSlider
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
import com.guitarcraft.audio.TrackMixState
import com.guitarcraft.model.Track
import kotlin.math.roundToInt

private val MIXER_SURFACE_BG = Color(0xFF1A1E25)
private val TRACK_ROW_BG = Color(0xFF222731)
private val TRACK_ROW_SELECTED_BG = Color(0xFF28303D)
private val SELECTED_BORDER = Color(0xFF60A5FA)
private val MUTE_COLOR = Color(0xFFF87171)
private val SOLO_COLOR = Color(0xFFE8A23A)
private val MUTED_TEXT = Color(0xFF9CA3AF)

@Composable
fun MixerPanel(
    tracks: List<Track>,
    mixState: TrackMixState,
    selectedTrackIndex: Int,
    onSelectTrack: (Int) -> Unit,
    onMixChange: (TrackMixState) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MIXER_SURFACE_BG,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = tr("Track Mixer"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onMixChange(TrackMixState()) }) {
                        Text(tr("Reset"))
                    }
                    OutlinedButton(onClick = onClose) {
                        Text(tr("Close"))
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tracks.forEach { track ->
                    val isSelected = track.index == selectedTrackIndex
                    val isMuted = track.index in mixState.mutedTracks
                    val isSolo = track.index in mixState.soloTracks
                    val vol = (mixState.trackVolumes[track.index] ?: 1f).coerceIn(0f, 1.25f)
                    val audible = mixState.isAudible(track.index)

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = if (isSelected) TRACK_ROW_SELECTED_BG else TRACK_ROW_BG,
                        shape = RoundedCornerShape(10.dp),
                        border = if (isSelected) BorderStroke(1.dp, SELECTED_BORDER) else null,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(0.9f)
                                    .widthIn(min = 100.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onSelectTrack(track.index) }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "${track.index + 1}. ${track.name.ifBlank { "Track ${track.index + 1}" }}",
                                    color = if (audible) Color.White else MUTED_TEXT,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (track.isPercussion) {
                                    Surface(
                                        color = Color(0xFF334155),
                                        shape = RoundedCornerShape(4.dp),
                                    ) {
                                        Text(
                                            text = "Perc",
                                            color = Color(0xFFCBD5E1),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }

                            FilterChip(
                                selected = isMuted,
                                onClick = {
                                    val updated = if (isMuted) {
                                        mixState.mutedTracks - track.index
                                    } else {
                                        mixState.mutedTracks + track.index
                                    }
                                    onMixChange(mixState.copy(mutedTracks = updated))
                                },
                                label = { Text("M", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MUTE_COLOR.copy(alpha = 0.25f),
                                    selectedLabelColor = MUTE_COLOR,
                                ),
                            )

                            FilterChip(
                                selected = isSolo,
                                onClick = {
                                    val updated = if (isSolo) {
                                        mixState.soloTracks - track.index
                                    } else {
                                        mixState.soloTracks + track.index
                                    }
                                    onMixChange(mixState.copy(soloTracks = updated))
                                },
                                label = { Text("S", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = SOLO_COLOR.copy(alpha = 0.25f),
                                    selectedLabelColor = SOLO_COLOR,
                                ),
                            )

                            ValueSlider(
                                value = vol,
                                onValueChange = { nextVol ->
                                    onMixChange(
                                        mixState.copy(
                                            trackVolumes = mixState.trackVolumes + (track.index to nextVol),
                                        ),
                                    )
                                },
                                valueRange = 0f..1.25f,
                                modifier = Modifier
                                    .weight(1f)
                                    .widthIn(min = 80.dp),
                            )

                            Text(
                                text = "${(vol * 100).roundToInt()}%",
                                color = if (audible) Color.White else MUTED_TEXT,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.width(42.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
