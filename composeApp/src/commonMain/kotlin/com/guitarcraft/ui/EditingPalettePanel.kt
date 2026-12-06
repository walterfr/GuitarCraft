package com.guitarcraft.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import com.guitarcraft.edit.BendPreset
import com.guitarcraft.edit.ScoreCursor
import com.guitarcraft.edit.ScoreEditor
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.Duration
import com.guitarcraft.model.HarmonicType
import com.guitarcraft.model.Note
import com.guitarcraft.model.SlideType

private val PALETTE_BG = Color(0xFF1A1E25)
private val SECTION_BG = Color(0xFF222731)
private val BTN_BG = Color(0xFF2A313D)
private val BTN_ACTIVE_BG = Color(0xFF2D4363)
private val BTN_ACTIVE_AMBER_BG = Color(0xFF45361B)
private val BTN_DISABLED_BG = Color(0xFF1D222A)
private val BORDER_IDLE = Color(0xFF333B48)
private val BORDER_BLUE = Color(0xFF60A5FA)
private val BORDER_AMBER = Color(0xFFFBBF24)
private val MUTED_TEXT = Color(0xFF9CA3AF)

private val DURATION_ITEMS = listOf(
    Duration.WHOLE to "1/1",
    Duration.HALF to "1/2",
    Duration.QUARTER to "1/4",
    Duration.EIGHTH to "1/8",
    Duration.SIXTEENTH to "1/16",
    Duration.THIRTY_SECOND to "1/32",
    Duration.SIXTY_FOURTH to "1/64",
)

private val SLIDE_ITEMS = listOf(
    SlideType.LEGATO to "Leg",
    SlideType.SHIFT to "Shift",
    SlideType.OUT_DOWN to "Out↓",
    SlideType.OUT_UP to "Out↑",
)

private val HARMONIC_ITEMS = listOf(
    HarmonicType.NATURAL to "Nat",
    HarmonicType.ARTIFICIAL to "Art",
    HarmonicType.PINCH to "Pinch",
)

private val BEND_ITEMS = listOf(
    BendPreset.NONE to "Off",
    BendPreset.HALF to "½",
    BendPreset.FULL to "Full",
    BendPreset.FULL_RELEASE to "Rel",
    BendPreset.PRE_BEND to "Pre",
)

private val DYNAMIC_ITEMS = listOf(
    31 to "pp",
    47 to "p",
    63 to "mp",
    79 to "mf",
    95 to "f",
    111 to "ff",
)

@Composable
fun EditingPalettePanel(
    editor: ScoreEditor,
    cursor: ScoreCursor,
    currentBeat: Beat?,
    currentNote: Note?,
    copiedBeatAvailable: Boolean,
    copiedBarAvailable: Boolean,
    onMutated: () -> Unit,
    onNavigated: () -> Unit,
    onOpenChordDialog: () -> Unit,
    onCopyBeat: () -> Unit,
    onPasteBeat: () -> Unit,
    onCopyBar: () -> Unit,
    onPasteBar: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeBend = inferBendPreset(currentNote?.effects?.bendPoints.orEmpty())
    val activeDynamicLabel = currentBeat?.dynamic?.let(::dynamicLabelFor)

    Surface(
        modifier = modifier,
        color = PALETTE_BG,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF15181F))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Paleta de Edição",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "C${cursor.barIndex + 1}:B${cursor.beatIndex + 1} · V${cursor.voiceIndex + 1} · Corda ${cursor.string}",
                        color = BORDER_AMBER,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onClose,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text("Fechar", fontSize = 11.sp)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Vozes & Navegação & Histórico
                PaletteSection("Vozes & Navegação") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(
                            label = "V1",
                            selected = cursor.voiceIndex == 0,
                            amber = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.selectVoice(0)
                            onNavigated()
                        }
                        PaletteBtn(
                            label = "V2",
                            selected = cursor.voiceIndex == 1,
                            amber = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.selectVoice(1)
                            onNavigated()
                        }
                        PaletteBtn(
                            label = "Desfazer",
                            enabled = editor.canUndo,
                            modifier = Modifier.weight(1.4f),
                        ) {
                            if (editor.undo()) onMutated()
                        }
                        PaletteBtn(
                            label = "Refazer",
                            enabled = editor.canRedo,
                            modifier = Modifier.weight(1.4f),
                        ) {
                            if (editor.redo()) onMutated()
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn("←", modifier = Modifier.weight(1f)) {
                            editor.moveLeft(); onNavigated()
                        }
                        PaletteBtn("↑", modifier = Modifier.weight(1f)) {
                            editor.moveUp(); onNavigated()
                        }
                        PaletteBtn("↓", modifier = Modifier.weight(1f)) {
                            editor.moveDown(); onNavigated()
                        }
                        PaletteBtn("→", modifier = Modifier.weight(1f)) {
                            editor.moveRight(); onNavigated()
                        }
                    }
                }

                // Durações
                PaletteSection("Duração") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DURATION_ITEMS.take(4).forEach { (dur, label) ->
                            PaletteBtn(
                                label = label,
                                selected = currentBeat?.duration == dur,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setDuration(dur); onMutated()
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DURATION_ITEMS.drop(4).forEach { (dur, label) ->
                            PaletteBtn(
                                label = label,
                                selected = currentBeat?.duration == dur,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setDuration(dur); onMutated()
                            }
                        }
                        PaletteBtn(
                            label = ".",
                            selected = currentBeat?.isDotted == true,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleDot(); onMutated()
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(
                            label = "3 (Quiáltera)",
                            selected = currentBeat?.tuplet != null,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleTriplet(); onMutated()
                        }
                        PaletteBtn(
                            label = "Pausa",
                            selected = currentBeat?.isRest == true,
                            amber = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleRest(); onMutated()
                        }
                    }
                }

                // Casas 0..24 + Beat ops
                PaletteSection("Casas & Batidas") {
                    val fretRows = (0..24).toList().chunked(5)
                    fretRows.forEach { rowFrets ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            rowFrets.forEach { fret ->
                                PaletteBtn(
                                    label = "$fret",
                                    selected = currentNote?.fret == fret,
                                    amber = true,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    editor.setFret(fret); onMutated()
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn("Del", modifier = Modifier.weight(1f)) {
                            editor.deleteNote(); onMutated()
                        }
                        PaletteBtn("+Beat", modifier = Modifier.weight(1f)) {
                            editor.insertBeatAfter(); onMutated()
                        }
                        PaletteBtn("-Beat", modifier = Modifier.weight(1f)) {
                            editor.deleteBeat(); onMutated()
                        }
                    }
                }

                // Efeitos
                PaletteSection("Efeitos & Articulações") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn("Tie", selected = currentNote?.isTied == true, modifier = Modifier.weight(1f)) {
                            editor.toggleTie(); onMutated()
                        }
                        PaletteBtn("X", selected = currentNote?.isDead == true, modifier = Modifier.weight(1f)) {
                            editor.toggleDead(); onMutated()
                        }
                        PaletteBtn("( )", selected = currentNote?.isGhost == true, modifier = Modifier.weight(1f)) {
                            editor.toggleGhost(); onMutated()
                        }
                        PaletteBtn("PM", selected = currentNote?.effects?.palmMute == true, modifier = Modifier.weight(1f)) {
                            editor.togglePalmMute(); onMutated()
                        }
                        PaletteBtn("LR", selected = currentNote?.effects?.letRing == true, modifier = Modifier.weight(1f)) {
                            editor.toggleLetRing(); onMutated()
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn("~", selected = currentNote?.effects?.vibrato == true, modifier = Modifier.weight(1f)) {
                            editor.toggleVibrato(); onMutated()
                        }
                        PaletteBtn("H/P", selected = currentNote?.effects?.hammerOnPullOff == true, modifier = Modifier.weight(1f)) {
                            editor.toggleHammerOnPullOff(); onMutated()
                        }
                        PaletteBtn("Stac", selected = currentNote?.effects?.staccato == true, modifier = Modifier.weight(1f)) {
                            editor.toggleStaccato(); onMutated()
                        }
                        PaletteBtn(">", selected = currentNote?.effects?.accent == true, modifier = Modifier.weight(1f)) {
                            editor.toggleAccent(); onMutated()
                        }
                        PaletteBtn(">>", selected = currentNote?.effects?.heavyAccent == true, modifier = Modifier.weight(1f)) {
                            editor.toggleHeavyAccent(); onMutated()
                        }
                    }

                    Text("Slides", color = MUTED_TEXT, fontSize = 10.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SLIDE_ITEMS.forEach { (slide, label) ->
                            val isSelected = currentNote?.effects?.slideTypes?.contains(slide) == true
                            PaletteBtn(
                                label = label,
                                selected = isSelected,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setNoteSlide(if (isSelected) null else slide)
                                onMutated()
                            }
                        }
                    }

                    Text("Harmônicos", color = MUTED_TEXT, fontSize = 10.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        HARMONIC_ITEMS.forEach { (harmonic, label) ->
                            val isSelected = currentNote?.effects?.harmonic == harmonic
                            PaletteBtn(
                                label = label,
                                selected = isSelected,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setNoteHarmonic(if (isSelected) null else harmonic)
                                onMutated()
                            }
                        }
                    }

                    Text("Bend", color = MUTED_TEXT, fontSize = 10.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BEND_ITEMS.forEach { (preset, label) ->
                            PaletteBtn(
                                label = label,
                                selected = currentNote != null && activeBend == preset &&
                                    (preset != BendPreset.NONE || currentNote.effects.bendPoints.isEmpty()),
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setNoteBendPreset(preset)
                                onMutated()
                            }
                        }
                    }
                }

                // Dinâmica
                PaletteSection("Dinâmica") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DYNAMIC_ITEMS.forEach { (velocity, label) ->
                            PaletteBtn(
                                label = label,
                                selected = activeDynamicLabel == label,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setBeatDynamic(velocity)
                                onMutated()
                            }
                        }
                    }
                }

                // Compasso & Acorde
                PaletteSection("Compasso & Acorde") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn("+Comp", modifier = Modifier.weight(1f)) {
                            editor.appendBar(); onMutated()
                        }
                        PaletteBtn("Ins", modifier = Modifier.weight(1f)) {
                            editor.insertBarAt(cursor.barIndex); onMutated()
                        }
                        PaletteBtn("Del", modifier = Modifier.weight(1f)) {
                            editor.deleteBarAt(cursor.barIndex); onMutated()
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn("Cop B", modifier = Modifier.weight(1f)) {
                            onCopyBeat()
                        }
                        PaletteBtn("Col B", enabled = copiedBeatAvailable, modifier = Modifier.weight(1f)) {
                            onPasteBeat()
                        }
                        PaletteBtn("Cop C", modifier = Modifier.weight(1f)) {
                            onCopyBar()
                        }
                        PaletteBtn("Col C", enabled = copiedBarAvailable, modifier = Modifier.weight(1f)) {
                            onPasteBar()
                        }
                    }
                    val chordLabel = currentBeat?.chordName?.takeIf { it.isNotBlank() }?.let { "Acorde: $it" } ?: "Acorde..."
                    PaletteBtn(
                        label = chordLabel,
                        selected = !currentBeat?.chordName.isNullOrBlank(),
                        amber = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        onOpenChordDialog()
                    }
                }

                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun PaletteSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = SECTION_BG,
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = title,
                color = MUTED_TEXT,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            content()
        }
    }
}

@Composable
private fun PaletteBtn(
    label: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    amber: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        !enabled -> BTN_DISABLED_BG
        selected && amber -> BTN_ACTIVE_AMBER_BG
        selected -> BTN_ACTIVE_BG
        else -> BTN_BG
    }
    val border = when {
        !enabled -> Color(0xFF252A33)
        selected && amber -> BORDER_AMBER
        selected -> BORDER_BLUE
        else -> BORDER_IDLE
    }
    val textColor = when {
        !enabled -> Color(0xFF555E6E)
        selected && amber -> BORDER_AMBER
        selected -> Color(0xFF93C5FD)
        else -> Color(0xFFE5E7EB)
    }

    Surface(
        modifier = modifier
            .height(28.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick),
        color = bg,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, border),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(
                text = label,
                color = textColor,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun dynamicLabelFor(dynamic: Int): String = when {
    dynamic <= 39 -> "pp"
    dynamic <= 55 -> "p"
    dynamic <= 71 -> "mp"
    dynamic <= 87 -> "mf"
    dynamic <= 103 -> "f"
    else -> "ff"
}

private fun inferBendPreset(points: List<BendPoint>): BendPreset {
    if (points.isEmpty()) return BendPreset.NONE
    val first = points.first().value
    val last = points.last().value
    val maxVal = points.maxOf { it.value }
    return when {
        first > 0 -> BendPreset.PRE_BEND
        maxVal >= 100 && last == 0 -> BendPreset.FULL_RELEASE
        maxVal <= 50 -> BendPreset.HALF
        else -> BendPreset.FULL
    }
}
