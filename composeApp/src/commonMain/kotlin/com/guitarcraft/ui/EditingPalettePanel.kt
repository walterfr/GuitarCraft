package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guitarcraft.app.SmuflGlyphs
import com.guitarcraft.app.rememberSmuflFontFamily
import com.guitarcraft.edit.BendPreset
import com.guitarcraft.edit.ScoreCursor
import com.guitarcraft.edit.ScoreEditor
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BendPoint
import com.guitarcraft.model.BrushDirection
import com.guitarcraft.model.Duration
import com.guitarcraft.model.HarmonicType
import com.guitarcraft.model.LeftHandFinger
import com.guitarcraft.model.ForcedAccidental
import com.guitarcraft.model.Note
import com.guitarcraft.model.PickStroke
import com.guitarcraft.model.RightHandFinger
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.Tuplet

private val PALETTE_BG = Color(0xFF1A1E25)
private val SECTION_BG = Color(0xFF222731)
private val BTN_BG = Color(0xFF2A313D)
private val BTN_ACTIVE_BG = Color(0xFF2D4363)
private val BTN_ACTIVE_AMBER_BG = Color(0xFF45361B)
private val BTN_DISABLED_BG = Color(0xFF1D222A)
private val BORDER_IDLE = Color(0xFF333B48)
private val BORDER_BLUE = Color(0xFF60A5FA)
private val BORDER_AMBER = Color(0xFFE8A23A)
private val MUTED_TEXT = Color(0xFF9CA3AF)

private data class DurationItem(
    val duration: Duration,
    val label: String,
    val glyph: String,
    val baselineEm: Float = 0.36f,
)

private data class DynamicItem(
    val velocity: Int,
    val label: String,
    val glyph: String,
)

private val DURATION_ITEMS = listOf(
    DurationItem(Duration.WHOLE, "1/1", SmuflGlyphs.NOTE_WHOLE, baselineEm = 0.0f),
    DurationItem(Duration.HALF, "1/2", SmuflGlyphs.NOTE_HALF),
    DurationItem(Duration.QUARTER, "1/4", SmuflGlyphs.NOTE_QUARTER),
    DurationItem(Duration.EIGHTH, "1/8", SmuflGlyphs.NOTE_8TH),
    DurationItem(Duration.SIXTEENTH, "1/16", SmuflGlyphs.NOTE_16TH),
    DurationItem(Duration.THIRTY_SECOND, "1/32", SmuflGlyphs.NOTE_32ND),
    DurationItem(Duration.SIXTY_FOURTH, "1/64", SmuflGlyphs.NOTE_64TH),
)

private val SLIDE_ITEMS = listOf(
    SlideType.LEGATO to "Leg",
    SlideType.SHIFT to "Shift",
    SlideType.IN_BELOW to "In↓",
    SlideType.IN_ABOVE to "In↑",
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
    BendPreset.FULL_RELEASE to "Release",
    BendPreset.PRE_BEND to "Pre-bend",
)

/** Full names for short palette labels: tooltip (hover / long-press) and screen-reader label. */
private val PALETTE_HINTS = mapOf(
    "V1" to "Voice 1", "V2" to "Voice 2", "V3" to "Voice 3", "V4" to "Voice 4",
    "." to "Dotted", ".." to "Double-dotted",
    "Del" to "Delete note", "+Beat" to "Insert beat after", "-Beat" to "Delete beat",
    "Tie" to "Tie to previous note", "X" to "Dead note", "( )" to "Ghost note",
    "PM" to "Palm mute", "LR" to "Let ring", "~ Vib" to "Vibrato", "H/P" to "Hammer-on / pull-off",
    "Stac" to "Staccato", "Acc" to "Accent", "Marc" to "Marcato", "Trem" to "Tremolo picking",
    "Arp" to "Arpeggio", "Tap" to "Tapping",
    "Leg" to "Legato slide", "Shift" to "Shift slide",
    "In↓" to "Slide in from below", "In↑" to "Slide in from above",
    "Out↓" to "Slide out downwards", "Out↑" to "Slide out upwards",
    "Nat" to "Natural harmonic", "Art" to "Artificial harmonic", "Pinch" to "Pinch harmonic",
    "½" to "Half-tone bend", "Full" to "Full-tone bend", "Release" to "Bend and release",
    "Ins" to "Insert bar before",
)

private val TUPLET_PRESETS = listOf(
    Tuplet(3, 2) to "3:2",
    Tuplet(5, 4) to "5:4",
    Tuplet(6, 4) to "6:4",
    Tuplet(7, 4) to "7:4",
    Tuplet(9, 8) to "9:8",
)

private val DYNAMIC_ITEMS = listOf(
    DynamicItem(31, "pp", SmuflGlyphs.DYNAMIC_PP),
    DynamicItem(47, "p", SmuflGlyphs.DYNAMIC_P),
    DynamicItem(63, "mp", SmuflGlyphs.DYNAMIC_MP),
    DynamicItem(79, "mf", SmuflGlyphs.DYNAMIC_MF),
    DynamicItem(95, "f", SmuflGlyphs.DYNAMIC_F),
    DynamicItem(111, "ff", SmuflGlyphs.DYNAMIC_FF),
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
    onOpenBendEditor: () -> Unit = {},
    onOpenGraceDialog: () -> Unit = {},
) {
    val smuflFont = rememberSmuflFontFamily()
    val activeBend = inferBendPreset(currentNote?.effects?.bendPoints.orEmpty())
    val activeDynamicLabel = currentBeat?.dynamic?.let(::dynamicLabelFor)
    val beatTextState = rememberTextFieldState(currentBeat?.text.orEmpty())
    val beatText = beatTextState.text.toString()

    LaunchedEffect(
        cursor.trackIndex,
        cursor.barIndex,
        cursor.voiceIndex,
        cursor.beatIndex,
        currentBeat?.text,
    ) {
        beatTextState.setTextAndPlaceCursorAtEnd(currentBeat?.text.orEmpty())
    }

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
                        text = tr("Editing Palette"),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = tr("Bar %1 · Beat %2 · V%3 · String %4", cursor.barIndex + 1, cursor.beatIndex + 1, cursor.voiceIndex + 1, cursor.string),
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
                    Text(tr("Close"), fontSize = 11.sp)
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
                PaletteSection(tr("Voices & Navigation")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (voiceIdx in 0..3) {
                            PaletteBtn(
                                label = "V${voiceIdx + 1}",
                                selected = cursor.voiceIndex == voiceIdx,
                                amber = true,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.selectVoice(voiceIdx)
                                onNavigated()
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(
                            label = tr("Undo"),
                            enabled = editor.canUndo,
                            modifier = Modifier.weight(1f),
                        ) {
                            if (editor.undo()) onMutated()
                        }
                        PaletteBtn(
                            label = tr("Redo"),
                            enabled = editor.canRedo,
                            modifier = Modifier.weight(1f),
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
                PaletteSection(tr("Duration")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DURATION_ITEMS.take(4).forEach { item ->
                            PaletteBtn(
                                label = item.label,
                                selected = currentBeat?.duration == item.duration,
                                glyph = item.glyph,
                                smuflFont = smuflFont,
                                glyphSize = 18.sp,
                                glyphBaselineEm = item.baselineEm,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setDuration(item.duration); onMutated()
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DURATION_ITEMS.drop(4).forEach { item ->
                            PaletteBtn(
                                label = item.label,
                                selected = currentBeat?.duration == item.duration,
                                glyph = item.glyph,
                                smuflFont = smuflFont,
                                glyphSize = 18.sp,
                                glyphBaselineEm = item.baselineEm,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setDuration(item.duration); onMutated()
                            }
                        }
                        PaletteBtn(
                            label = ".",
                            selected = currentBeat?.isDotted == true,
                            glyph = SmuflGlyphs.AUGMENTATION_DOT,
                            smuflFont = smuflFont,
                            glyphSize = 22.sp,
                            glyphBaselineEm = 0.0f,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleDot(); onMutated()
                        }
                        PaletteBtn("..", selected = currentBeat?.isDoubleDotted == true, modifier = Modifier.weight(1f)) {
                            editor.toggleDoubleDot(); onMutated()
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(
                            label = if (smuflFont != null) tr("Tuplet") else tr("3 (Tuplet)"),
                            selected = currentBeat?.tuplet != null,
                            glyph = SmuflGlyphs.TUPLET_3,
                            smuflFont = smuflFont,
                            glyphSize = 15.sp,
                            glyphBaselineEm = 0.0f,
                            showLabelWithGlyph = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleTriplet(); onMutated()
                        }
                        PaletteBtn(
                            label = tr("Rest"),
                            selected = currentBeat?.isRest == true,
                            amber = true,
                            glyph = SmuflGlyphs.REST_QUARTER,
                            smuflFont = smuflFont,
                            glyphSize = 16.sp,
                            glyphBaselineEm = 0.0f,
                            showLabelWithGlyph = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleRest(); onMutated()
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TUPLET_PRESETS.forEach { (tuplet, label) ->
                            PaletteBtn(
                                label = label,
                                selected = currentBeat?.tuplet == tuplet,
                                fontSize = 10.sp,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setTuplet(tuplet); onMutated()
                            }
                        }
                        PaletteBtn(
                            label = "Off",
                            selected = currentBeat != null && currentBeat.tuplet == null,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.setTuplet(null); onMutated()
                        }
                    }
                }

                // Casas 0..24 + Beat ops
                PaletteSection(tr("Frets & Beats")) {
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

                // Efeitos & Articulações
                PaletteSection(tr("Effects & Articulations")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(
                            label = when (currentNote?.forcedAccidental) {
                                ForcedAccidental.SHARP -> "#"
                                ForcedAccidental.FLAT -> "b"
                                ForcedAccidental.NATURAL -> "n"
                                else -> "Acc"
                            },
                            selected = currentNote != null && currentNote.forcedAccidental != ForcedAccidental.NONE,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.cycleForcedAccidental(); onMutated()
                        }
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
                        PaletteBtn("~ Vib", selected = currentNote?.effects?.vibrato == true, modifier = Modifier.weight(1f)) {
                            editor.toggleVibrato(); onMutated()
                        }
                        PaletteBtn("H/P", selected = currentNote?.effects?.hammerOnPullOff == true, modifier = Modifier.weight(1f)) {
                            editor.toggleHammerOnPullOff(); onMutated()
                        }
                    }

                    Text(tr("Articulation"), color = MUTED_TEXT, fontSize = 10.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(
                            label = "Stac",
                            selected = currentNote?.effects?.staccato == true,
                            glyph = SmuflGlyphs.STACCATO,
                            smuflFont = smuflFont,
                            glyphSize = 22.sp,
                            glyphBaselineEm = 0.10f,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleNoteStaccato(); onMutated()
                        }
                        PaletteBtn(
                            label = "Acc",
                            selected = currentNote?.effects?.accent == true,
                            glyph = SmuflGlyphs.ACCENT,
                            smuflFont = smuflFont,
                            glyphSize = 18.sp,
                            glyphBaselineEm = 0.14f,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleNoteAccent(); onMutated()
                        }
                        PaletteBtn(
                            label = "Marc",
                            selected = currentNote?.effects?.heavyAccent == true,
                            glyph = SmuflGlyphs.MARCATO,
                            smuflFont = smuflFont,
                            glyphSize = 18.sp,
                            glyphBaselineEm = 0.18f,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleNoteHeavyAccent(); onMutated()
                        }
                        PaletteBtn(
                            label = "Trill",
                            selected = currentNote?.effects?.trillFret != null,
                            glyph = SmuflGlyphs.TRILL,
                            smuflFont = smuflFont,
                            glyphSize = 17.sp,
                            glyphBaselineEm = 0.16f,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleNoteTrill(); onMutated()
                        }
                        PaletteBtn(
                            label = "Trem",
                            selected = currentNote?.effects?.tremoloPicking != null,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleNoteTremoloPicking(); onMutated()
                        }
                    }

                    Text(tr("Picking / Technique"), color = MUTED_TEXT, fontSize = 10.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(
                            label = "Pick ↓",
                            selected = currentBeat?.effects?.pickStroke == PickStroke.DOWN,
                            glyph = SmuflGlyphs.PICK_DOWN,
                            smuflFont = smuflFont,
                            glyphSize = 16.sp,
                            glyphBaselineEm = 0.18f,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(0.9f),
                        ) {
                            editor.toggleBeatPickStroke(PickStroke.DOWN); onMutated()
                        }
                        PaletteBtn(
                            label = "Pick ↑",
                            selected = currentBeat?.effects?.pickStroke == PickStroke.UP,
                            glyph = SmuflGlyphs.PICK_UP,
                            smuflFont = smuflFont,
                            glyphSize = 16.sp,
                            glyphBaselineEm = 0.18f,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(0.9f),
                        ) {
                            editor.toggleBeatPickStroke(PickStroke.UP); onMutated()
                        }
                        PaletteBtn(
                            label = "Brush ↓",
                            selected = currentBeat?.effects?.brushDirection == BrushDirection.DOWN,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1.1f),
                        ) {
                            editor.toggleBeatBrush(BrushDirection.DOWN); onMutated()
                        }
                        PaletteBtn(
                            label = "Brush ↑",
                            selected = currentBeat?.effects?.brushDirection == BrushDirection.UP,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1.1f),
                        ) {
                            editor.toggleBeatBrush(BrushDirection.UP); onMutated()
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(
                            label = "Arp",
                            selected = currentBeat?.effects?.arpeggio == true,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleBeatArpeggio(); onMutated()
                        }
                        PaletteBtn(
                            label = "Tap",
                            selected = currentBeat?.effects?.tapping == true,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleBeatTapping(); onMutated()
                        }
                        PaletteBtn(
                            label = "Slap",
                            selected = currentBeat?.effects?.slap == true,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleBeatSlap(); onMutated()
                        }
                        PaletteBtn(
                            label = "Pop",
                            selected = currentBeat?.effects?.pop == true,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleBeatPop(); onMutated()
                        }
                        PaletteBtn(
                            label = "Fade",
                            selected = currentBeat?.effects?.fadeIn == true,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.toggleBeatFadeIn(); onMutated()
                        }
                    }

                    Text(tr("Slides"), color = MUTED_TEXT, fontSize = 10.sp)
                    SLIDE_ITEMS.chunked(3).forEach { slideRow ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            slideRow.forEach { (slide, label) ->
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
                    }

                    Text(tr("Harmonics"), color = MUTED_TEXT, fontSize = 10.sp)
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

                    Text(tr("Bend"), color = MUTED_TEXT, fontSize = 10.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BEND_ITEMS.take(3).forEach { (preset, label) ->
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BEND_ITEMS.drop(3).forEach { (preset, label) ->
                            PaletteBtn(
                                label = label,
                                selected = currentNote != null && activeBend == preset,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setNoteBendPreset(preset)
                                onMutated()
                            }
                        }
                        PaletteBtn(
                            label = tr("Curve..."),
                            selected = currentNote?.effects?.bendPoints?.isNotEmpty() == true,
                            amber = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            onOpenBendEditor()
                        }
                    }
                }

                // Grace & Dedilhado
                PaletteSection(tr("Grace Notes & Fingering")) {
                    val hasGrace = currentNote?.effects?.graceNote != null
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(
                            label = tr("Grace Note..."),
                            selected = hasGrace,
                            amber = true,
                            modifier = Modifier.weight(1.6f),
                        ) {
                            onOpenGraceDialog()
                        }
                        if (hasGrace) {
                            PaletteBtn(
                                label = "× Grace",
                                fontSize = 10.sp,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setNoteGrace(null); onMutated()
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tr("Left hand:"),
                            color = MUTED_TEXT,
                            fontSize = 10.sp,
                            modifier = Modifier.width(50.dp),
                        )
                        LeftHandFinger.entries.forEach { finger ->
                            PaletteBtn(
                                label = finger.symbol,
                                selected = currentNote?.effects?.leftFinger == finger,
                                fontSize = 10.sp,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setNoteLeftFinger(
                                    if (currentNote?.effects?.leftFinger == finger) null else finger,
                                )
                                onMutated()
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tr("Right hand:"),
                            color = MUTED_TEXT,
                            fontSize = 10.sp,
                            modifier = Modifier.width(50.dp),
                        )
                        RightHandFinger.entries.forEach { finger ->
                            PaletteBtn(
                                label = finger.symbol,
                                selected = currentNote?.effects?.rightFinger == finger,
                                fontSize = 10.sp,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setNoteRightFinger(
                                    if (currentNote?.effects?.rightFinger == finger) null else finger,
                                )
                                onMutated()
                            }
                        }
                    }
                }

                // Dinâmica
                PaletteSection(tr("Dynamics")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DYNAMIC_ITEMS.forEach { item ->
                            PaletteBtn(
                                label = item.label,
                                selected = activeDynamicLabel == item.label,
                                glyph = item.glyph,
                                smuflFont = smuflFont,
                                glyphSize = 16.sp,
                                glyphBaselineEm = 0.12f,
                                modifier = Modifier.weight(1f),
                            ) {
                                editor.setBeatDynamic(item.velocity)
                                onMutated()
                            }
                        }
                    }
                }

                // Texto / Letra
                PaletteSection(tr("Text / Lyrics")) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = Color(0xFF15181F),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, BORDER_IDLE),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (beatText.isEmpty()) {
                                Text(
                                    text = tr("Beat text or lyric..."),
                                    color = Color(0xFF6B7280),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                state = beatTextState,
                                lineLimits = TextFieldLineLimits.SingleLine,
                                textStyle = TextStyle(
                                    color = Color(0xFFE5E7EB),
                                    fontSize = 11.sp,
                                ),
                                cursorBrush = SolidColor(BORDER_BLUE),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                onKeyboardAction = {
                                    editor.setBeatText(beatTextState.text.toString())
                                    onMutated()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(
                            label = tr("Apply"),
                            enabled = currentBeat != null,
                            modifier = Modifier.weight(1f),
                        ) {
                            editor.setBeatText(beatText)
                            onMutated()
                        }
                        PaletteBtn(
                            label = tr("Clear"),
                            enabled = currentBeat != null && (!currentBeat.text.isNullOrBlank() || beatText.isNotEmpty()),
                            modifier = Modifier.weight(1f),
                        ) {
                            beatTextState.clearText()
                            editor.setBeatText(null)
                            onMutated()
                        }
                    }
                }

                // Compasso & Acorde
                PaletteSection(tr("Bar & Chord")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(tr("+Bar"), modifier = Modifier.weight(1f)) {
                            editor.appendBar(); onMutated()
                        }
                        PaletteBtn("Ins", modifier = Modifier.weight(1f)) {
                            editor.insertBarAt(cursor.barIndex); onMutated()
                        }
                        PaletteBtn("Del", hint = "Delete bar", modifier = Modifier.weight(1f)) {
                            editor.deleteBarAt(cursor.barIndex); onMutated()
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PaletteBtn(tr("Copy Beat"), modifier = Modifier.weight(1f)) {
                            onCopyBeat()
                        }
                        PaletteBtn(tr("Paste Beat"), enabled = copiedBeatAvailable, modifier = Modifier.weight(1f)) {
                            onPasteBeat()
                        }
                        PaletteBtn(tr("Copy Bar"), modifier = Modifier.weight(1f)) {
                            onCopyBar()
                        }
                        PaletteBtn(tr("Paste Bar"), enabled = copiedBarAvailable, modifier = Modifier.weight(1f)) {
                            onPasteBar()
                        }
                    }
                    val chordLabel = currentBeat?.chordName?.takeIf { it.isNotBlank() }?.let { tr("Chord: %1", it) } ?: tr("Chord...")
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaletteBtn(
    label: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    amber: Boolean = false,
    glyph: String? = null,
    smuflFont: FontFamily? = null,
    glyphSize: TextUnit = 17.sp,
    glyphBaselineEm: Float = 0.16f,
    showLabelWithGlyph: Boolean = false,
    fontSize: TextUnit = 11.sp,
    hint: String? = PALETTE_HINTS[label],
    onClick: () -> Unit,
) {
    if (hint == null) return PaletteBtnBody(label, modifier, selected, enabled, amber, glyph, smuflFont, glyphSize, glyphBaselineEm, showLabelWithGlyph, fontSize, null, onClick)
    Box(modifier = modifier, propagateMinConstraints = true) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(tr(hint)) } },
            state = rememberTooltipState(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            PaletteBtnBody(label, Modifier.fillMaxWidth(), selected, enabled, amber, glyph, smuflFont, glyphSize, glyphBaselineEm, showLabelWithGlyph, fontSize, tr(hint), onClick)
        }
    }
}

@Composable
private fun PaletteBtnBody(
    label: String,
    modifier: Modifier,
    selected: Boolean,
    enabled: Boolean,
    amber: Boolean,
    glyph: String?,
    smuflFont: FontFamily?,
    glyphSize: TextUnit,
    glyphBaselineEm: Float,
    showLabelWithGlyph: Boolean,
    fontSize: TextUnit,
    description: String?,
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
            .height(30.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { if (description != null) contentDescription = description },
        color = bg,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, border),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp),
        ) {
            if (glyph != null && smuflFont != null) {
                if (showLabelWithGlyph) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        SmuflGlyphBox(
                            glyph = glyph,
                            fontFamily = smuflFont,
                            color = textColor,
                            fontSize = glyphSize,
                            baselineEm = glyphBaselineEm,
                            modifier = Modifier
                                .width(15.dp)
                                .fillMaxHeight(),
                        )
                        Text(
                            text = tr(label),
                            color = textColor,
                            fontSize = fontSize,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    SmuflGlyphBox(
                        glyph = glyph,
                        fontFamily = smuflFont,
                        color = textColor,
                        fontSize = glyphSize,
                        baselineEm = glyphBaselineEm,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                Text(
                    text = tr(label),
                    color = textColor,
                    fontSize = fontSize,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SmuflGlyphBox(
    glyph: String,
    fontFamily: FontFamily,
    color: Color,
    fontSize: TextUnit,
    baselineEm: Float,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val style = remember(fontFamily, fontSize) {
        TextStyle(
            fontFamily = fontFamily,
            fontSize = fontSize,
        )
    }
    val measured = remember(textMeasurer, glyph, style) {
        textMeasurer.measure(text = glyph, style = style, softWrap = false, maxLines = 1)
    }
    Canvas(modifier = modifier) {
        val emPx = fontSize.toPx()
        val cx = size.width / 2f
        val refY = size.height / 2f + baselineEm * emPx
        drawText(
            textLayoutResult = measured,
            color = color,
            topLeft = Offset(
                x = cx - measured.size.width / 2f,
                y = refY - measured.firstBaseline,
            ),
        )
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
