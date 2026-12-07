package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlin.math.roundToInt
import com.guitarcraft.app.AppPreferences
import com.guitarcraft.app.CustomTuning
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guitarcraft.edit.ScoreCursor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.roundToInt
import com.guitarcraft.model.BarlineStyle
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Score
import com.guitarcraft.model.TimeSignature
import com.guitarcraft.model.Track
import com.guitarcraft.model.TrackFx
import com.guitarcraft.theory.MusicTheory

private val INSP_BG = Color(0xFF1A1E25)
private val INSP_CARD = Color(0xFF222731)
private val INSP_CTRL_BG = Color(0xFF2A313D)
private val INSP_ACCENT = Color(0xFF60A5FA)
private val INSP_AMBER = Color(0xFFE8A23A)
private val INSP_RED = Color(0xFFF87171)
private val INSP_MUTED = Color(0xFF9CA3AF)

private val TIME_SIGNATURES = listOf(
    TimeSignature(2, 4),
    TimeSignature(3, 4),
    TimeSignature(4, 4),
    TimeSignature(5, 4),
    TimeSignature(6, 8),
    TimeSignature(7, 8),
    TimeSignature(12, 8),
)

@Composable
fun InspectorPanel(
    score: Score,
    track: Track,
    cursor: ScoreCursor,
    lightPaperTheme: Boolean,
    onTogglePaperTheme: () -> Unit,
    onUpdateSong: (title: String, artist: String, album: String, tempo: Int) -> Unit,
    onUpdateMasterBar: (
        timeSig: TimeSignature?,
        keySig: Int?,
        repeatStart: Boolean?,
        repeatCount: Int?,
        markerTitle: String?,
        clearMarker: Boolean,
    ) -> Unit,
    onAddTrack: (name: String, isPercussion: Boolean, strings: List<Int>, program: Int) -> Unit,
    onDuplicateTrack: () -> Unit,
    onDeleteTrack: () -> Unit,
    onUpdateTrack: (name: String?, strings: List<Int>?, capo: Int?, isPercussion: Boolean?, program: Int?) -> Unit,
    onTransposeTrack: (Int) -> Unit,
    onTransposeScore: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Optional per-track amp/pedalboard setter; null hides the section. [fxNote] states what live playback leaves out. */
    onUpdateFx: ((TrackFx) -> Unit)? = null,
    fxNote: String? = null,
    /** Optional (freeTime, anacrusis, barline) setter; null hides the controls. */
    onBarNotation: ((Boolean?, Boolean?, BarlineStyle?) -> Unit)? = null,
    /** Optional manual bar width scale setter (1 = automatic); null hides the control. */
    onBarWidthScale: ((Float) -> Unit)? = null,
    /** Optional grand staff (treble + bass) toggle for the current track; null hides the chip. */
    onGrandStaff: ((Boolean) -> Unit)? = null,
) {
    var selectedTab by remember { mutableStateOf(0) } // 0 = Música, 1 = Faixa

    Surface(
        modifier = modifier,
        color = INSP_BG,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF15181F))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = tr("Inspector"),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                OutlinedButton(
                    onClick = onClose,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(tr("Close"), fontSize = 11.sp)
                }
            }

            // Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF161A22))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                InspectorTabButton(
                    label = tr("Song"),
                    selected = selectedTab == 0,
                    modifier = Modifier.weight(1f),
                ) { selectedTab = 0 }
                InspectorTabButton(
                    label = tr("Track"),
                    selected = selectedTab == 1,
                    modifier = Modifier.weight(1f),
                ) { selectedTab = 1 }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (selectedTab == 0) {
                    SongInspectorTab(
                        score = score,
                        cursor = cursor,
                        lightPaperTheme = lightPaperTheme,
                        onTogglePaperTheme = onTogglePaperTheme,
                        onUpdateSong = onUpdateSong,
                        onUpdateMasterBar = onUpdateMasterBar,
                        onTransposeScore = onTransposeScore,
                        onBarNotation = onBarNotation,
                        onBarWidthScale = onBarWidthScale,
                    )
                } else {
                    TrackInspectorTab(
                        score = score,
                        track = track,
                        onAddTrack = onAddTrack,
                        onDuplicateTrack = onDuplicateTrack,
                        onDeleteTrack = onDeleteTrack,
                        onUpdateTrack = onUpdateTrack,
                        onTransposeTrack = onTransposeTrack,
                        onUpdateFx = onUpdateFx,
                        fxNote = fxNote,
                        onGrandStaff = onGrandStaff,
                    )
                }
            }
        }
    }
}

@Composable
private fun SongInspectorTab(
    score: Score,
    cursor: ScoreCursor,
    lightPaperTheme: Boolean,
    onTogglePaperTheme: () -> Unit,
    onUpdateSong: (title: String, artist: String, album: String, tempo: Int) -> Unit,
    onUpdateMasterBar: (TimeSignature?, Int?, Boolean?, Int?, String?, Boolean) -> Unit,
    onTransposeScore: (Int) -> Unit,
    onBarNotation: ((Boolean?, Boolean?, BarlineStyle?) -> Unit)? = null,
    onBarWidthScale: ((Float) -> Unit)? = null,
) {
    val masterBar = score.masterBars.getOrNull(cursor.barIndex) ?: MasterBar(index = cursor.barIndex)

    var title by remember { mutableStateOf(score.title) }
    var artist by remember { mutableStateOf(score.artist) }
    var album by remember { mutableStateOf(score.album) }
    var markerText by remember { mutableStateOf(masterBar.marker?.title ?: "") }

    LaunchedEffect(score.title, score.artist, score.album) {
        title = score.title
        artist = score.artist
        album = score.album
    }
    LaunchedEffect(cursor.barIndex, masterBar.marker?.title) {
        markerText = masterBar.marker?.title ?: ""
    }

    // Song metadata & Tempo
    InspectorSection(tr("Song Information")) {
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text(tr("Title"), fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = artist,
            onValueChange = { artist = it },
            label = { Text(tr("Artist"), fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = album,
            onValueChange = { album = it },
            label = { Text(tr("Album"), fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { onUpdateSong(title, artist, album, score.tempo) },
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            Text(tr("Apply Metadata"), fontSize = 12.sp)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(tr("Tempo (BPM)"), color = Color.White, fontSize = 12.sp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StepBtn("-5") { onUpdateSong(title, artist, album, (score.tempo - 5).coerceIn(20, 300)) }
                StepBtn("−") { onUpdateSong(title, artist, album, (score.tempo - 1).coerceIn(20, 300)) }
                Text(
                    text = "${score.tempo}",
                    color = INSP_AMBER,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                StepBtn("+") { onUpdateSong(title, artist, album, (score.tempo + 1).coerceIn(20, 300)) }
                StepBtn("+5") { onUpdateSong(title, artist, album, (score.tempo + 5).coerceIn(20, 300)) }
            }
        }
    }

    // MasterBar: Time Sig, Key Sig, Marker, Repeats
    InspectorSection(tr("Bar %1", cursor.barIndex + 1)) {
        Text(tr("Time Signature"), color = INSP_MUTED, fontSize = 11.sp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TIME_SIGNATURES.take(4).forEach { ts ->
                val active = masterBar.timeSignature == ts
                ChipBtn(
                    label = "${ts.numerator}/${ts.denominator}",
                    selected = active,
                    modifier = Modifier.weight(1f),
                ) {
                    onUpdateMasterBar(ts, null, null, null, null, false)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TIME_SIGNATURES.drop(4).forEach { ts ->
                val active = masterBar.timeSignature == ts
                ChipBtn(
                    label = "${ts.numerator}/${ts.denominator}",
                    selected = active,
                    modifier = Modifier.weight(1f),
                ) {
                    onUpdateMasterBar(ts, null, null, null, null, false)
                }
            }
            Spacer(Modifier.weight(1f))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(tr("Key Signature"), color = Color.White, fontSize = 12.sp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StepBtn("−") {
                    val next = (masterBar.keySignature - 1).coerceIn(-7, 7)
                    onUpdateMasterBar(null, next, null, null, null, false)
                }
                Text(
                    text = keySignatureLabel(masterBar.keySignature),
                    color = INSP_ACCENT,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                StepBtn("+") {
                    val next = (masterBar.keySignature + 1).coerceIn(-7, 7)
                    onUpdateMasterBar(null, next, null, null, null, false)
                }
            }
        }

        OutlinedTextField(
            value = markerText,
            onValueChange = { markerText = it },
            label = { Text(tr("Section Marker"), fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ChipBtn(
                label = tr("Set Marker"),
                selected = masterBar.marker != null,
                modifier = Modifier.weight(1f),
            ) {
                val trimmed = markerText.trim()
                if (trimmed.isNotEmpty()) {
                    onUpdateMasterBar(null, null, null, null, trimmed, false)
                }
            }
            ChipBtn(
                label = tr("Clear"),
                selected = false,
                enabled = masterBar.marker != null,
                modifier = Modifier.weight(0.7f),
            ) {
                markerText = ""
                onUpdateMasterBar(null, null, null, null, null, true)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ChipBtn(
                label = if (masterBar.isRepeatStart) tr("Repeat Start: ON") else tr("Repeat Start"),
                selected = masterBar.isRepeatStart,
                modifier = Modifier.weight(1f),
            ) {
                onUpdateMasterBar(null, null, !masterBar.isRepeatStart, null, null, false)
            }
            val repeatActive = masterBar.repeatCount > 0
            ChipBtn(
                label = if (repeatActive) tr("Repeat End (%1x)", masterBar.repeatCount) else tr("Repeat End"),
                selected = repeatActive,
                modifier = Modifier.weight(1f),
            ) {
                val nextCount = if (repeatActive) 0 else 2
                onUpdateMasterBar(null, null, null, nextCount, null, false)
            }
        }
        if (masterBar.repeatCount > 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(tr("Repeats"), color = INSP_MUTED, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StepBtn("−") {
                        val next = (masterBar.repeatCount - 1).coerceAtLeast(1)
                        onUpdateMasterBar(null, null, null, next, null, false)
                    }
                    Text("${masterBar.repeatCount}x", color = Color.White, fontSize = 12.sp)
                    StepBtn("+") {
                        val next = (masterBar.repeatCount + 1).coerceAtMost(16)
                        onUpdateMasterBar(null, null, null, next, null, false)
                    }
                }
            }
        }
        if (onBarNotation != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ChipBtn(
                    label = tr("Free Time"),
                    selected = masterBar.isFreeTime,
                    modifier = Modifier.weight(1f),
                ) { onBarNotation(!masterBar.isFreeTime, null, null) }
                if (cursor.barIndex == 0) {
                    ChipBtn(
                        label = tr("Pickup Bar"),
                        selected = masterBar.isAnacrusis,
                        modifier = Modifier.weight(1f),
                    ) { onBarNotation(null, !masterBar.isAnacrusis, null) }
                }
            }
            Text(tr("Barline"), color = INSP_MUTED, fontSize = 11.sp)
            // Rows of 3 so labels are not truncated in the narrow tablet inspector.
            listOf(
                BarlineStyle.NORMAL to tr("Single"),
                BarlineStyle.DOUBLE to tr("Double"),
                BarlineStyle.FINAL to tr("Final"),
                BarlineStyle.DASHED to tr("Dashed"),
                BarlineStyle.INVISIBLE to tr("Hidden"),
            ).chunked(3).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    row.forEach { (style, label) ->
                        ChipBtn(
                            label = label,
                            selected = masterBar.endBarline == style,
                            modifier = Modifier.weight(1f),
                        ) { onBarNotation(null, null, style) }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (onBarWidthScale != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(tr("Bar width"), color = Color.White, fontSize = 12.sp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ChipBtn(
                        label = "−",
                        selected = false,
                        enabled = masterBar.widthScale > MasterBar.MIN_WIDTH_SCALE,
                        modifier = Modifier.semantics { contentDescription = tr("Decrease bar width") },
                    ) { onBarWidthScale(masterBar.widthScale - 0.1f) }
                    Text(
                        text = "${(masterBar.widthScale * 100).roundToInt()}%",
                        color = INSP_ACCENT,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { contentDescription = tr("Bar width %1 percent", (masterBar.widthScale * 100).roundToInt()) },
                    )
                    ChipBtn(
                        label = "+",
                        selected = false,
                        enabled = masterBar.widthScale < MasterBar.MAX_WIDTH_SCALE,
                        modifier = Modifier.semantics { contentDescription = tr("Increase bar width") },
                    ) { onBarWidthScale(masterBar.widthScale + 0.1f) }
                }
            }
            ChipBtn(
                label = tr("Default"),
                selected = false,
                enabled = masterBar.widthScale != 1f,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = tr("Restore default bar width") },
            ) { onBarWidthScale(1f) }
        }
    }

    // Score Transpose & Theme
    InspectorSection(tr("Score & Appearance")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(tr("Transpose Song"), color = Color.White, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StepBtn("−1 st") { onTransposeScore(-1) }
                StepBtn("+1 st") { onTransposeScore(1) }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(tr("Score Theme"), color = Color.White, fontSize = 12.sp)
            ChipBtn(
                label = if (lightPaperTheme) tr("Light Paper") else tr("Dark"),
                selected = lightPaperTheme,
                amber = lightPaperTheme,
                onClick = onTogglePaperTheme,
            )
        }
    }
}

@Composable
private fun TrackInspectorTab(
    score: Score,
    track: Track,
    onAddTrack: (name: String, isPercussion: Boolean, strings: List<Int>, program: Int) -> Unit,
    onDuplicateTrack: () -> Unit,
    onDeleteTrack: () -> Unit,
    onUpdateTrack: (name: String?, strings: List<Int>?, capo: Int?, isPercussion: Boolean?, program: Int?) -> Unit,
    onTransposeTrack: (Int) -> Unit,
    onUpdateFx: ((TrackFx) -> Unit)?,
    fxNote: String?,
    onGrandStaff: ((Boolean) -> Unit)?,
) {
    var trackName by remember(track.index) { mutableStateOf(track.name) }
    LaunchedEffect(track.index, track.name) {
        trackName = track.name
    }

    val currentProgram = resolveTrackProgram(score, track)
    var customTunings by remember { mutableStateOf(AppPreferences.loadCustomTunings()) }
    var customName by remember { mutableStateOf("") }
    val saveCustom = { list: List<CustomTuning> ->
        AppPreferences.saveCustomTunings(list)
        customTunings = list
    }

    InspectorSection(tr("Manage Track")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ChipBtn(
                label = tr("+ New Track"),
                selected = false,
                modifier = Modifier.weight(1.2f),
            ) {
                val defaultStrings = MusicTheory.TUNING_PRESETS.firstOrNull()?.second
                    ?: listOf(64, 59, 55, 50, 45, 40)
                onAddTrack(tr("Track %1", score.tracks.size + 1), false, defaultStrings, 25)
            }
            ChipBtn(
                label = tr("Duplicate"),
                selected = false,
                modifier = Modifier.weight(1f),
            ) {
                onDuplicateTrack()
            }
            ChipBtn(
                label = tr("Remove"),
                selected = false,
                enabled = score.tracks.size > 1,
                danger = true,
                modifier = Modifier.weight(1f),
            ) {
                onDeleteTrack()
            }
        }

        OutlinedTextField(
            value = trackName,
            onValueChange = { trackName = it },
            label = { Text(tr("Track Name"), fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { onUpdateTrack(trackName, null, null, null, null) },
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            Text(tr("Apply Name"), fontSize = 12.sp)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(tr("Percussion / Drums"), color = Color.White, fontSize = 12.sp)
            Switch(
                checked = track.isPercussion,
                onCheckedChange = { checked ->
                    onUpdateTrack(null, null, null, checked, null)
                },
            )
        }

        if (onGrandStaff != null) {
            ChipBtn(
                label = tr("Grand staff (piano)"),
                selected = track.grandStaff,
                enabled = !track.isPercussion,
                modifier = Modifier.fillMaxWidth(),
            ) {
                onGrandStaff(!track.grandStaff)
            }
        }
    }

    InspectorSection(tr("Capo & Transposition")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(tr("Capo"), color = Color.White, fontSize = 12.sp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StepBtn("−") {
                    onUpdateTrack(null, null, (track.capo - 1).coerceIn(0, 12), null, null)
                }
                Text(
                    text = if (track.capo == 0) tr("No capo") else tr("Fret %1", track.capo),
                    color = INSP_AMBER,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                StepBtn("+") {
                    onUpdateTrack(null, null, (track.capo + 1).coerceIn(0, 12), null, null)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(tr("Transpose Track"), color = Color.White, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StepBtn("−1 st") { onTransposeTrack(-1) }
                StepBtn("+1 st") { onTransposeTrack(1) }
            }
        }
    }

    if (onUpdateFx != null) {
        InspectorSection(tr("Track effects (amp)")) {
            TrackFxControls(track.index, track.fx, fxNote, onUpdateFx)
        }
    }

    InspectorSection(tr("Tuning")) {
        val currentTuningLabel = track.strings.asReversed().joinToString(" ") { midiToNoteLabel(it) }
        Text(tr("Current: %1", currentTuningLabel), color = INSP_AMBER, fontSize = 11.sp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 170.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MusicTheory.TUNING_PRESETS.forEach { (presetName, strings) ->
                val active = track.strings == strings
                SelectableListRow(
                    label = presetName,
                    detail = strings.asReversed().joinToString(" ") { midiToNoteLabel(it) },
                    selected = active,
                ) {
                    onUpdateTrack(null, strings, null, null, null)
                }
            }
            customTunings.forEach { ct ->
                SelectableListRow(
                    label = ct.name,
                    detail = ct.strings.asReversed().joinToString(" ") { midiToNoteLabel(it) },
                    selected = track.strings == ct.strings,
                ) {
                    onUpdateTrack(null, ct.strings, null, null, null)
                }
            }
        }
        Text(tr("Edit strings (1 = highest)"), color = INSP_AMBER, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ChipBtn(tr("− string"), false, enabled = track.strings.size > 1) {
                onUpdateTrack(null, track.strings.dropLast(1), null, null, null)
            }
            ChipBtn(tr("+ string"), false, enabled = track.strings.size < 10) {
                onUpdateTrack(null, track.strings + (track.strings.last() - 5).coerceAtLeast(0), null, null, null)
            }
            Text(tr(if (track.strings.size == 1) "%1 string" else "%1 strings", track.strings.size), color = Color(0xFFE5E7EB), fontSize = 11.sp)
        }
        track.strings.forEachIndexed { i, pitch ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("${i + 1}", color = Color(0xFF9CA3AF), fontSize = 11.sp, modifier = Modifier.width(18.dp))
                StepBtn("−") { onUpdateTrack(null, track.strings.toMutableList().also { it[i] = (pitch - 1).coerceAtLeast(0) }, null, null, null) }
                Text(midiToNoteLabel(pitch), color = Color(0xFFE5E7EB), fontSize = 12.sp, modifier = Modifier.width(40.dp), textAlign = TextAlign.Center)
                StepBtn("+") { onUpdateTrack(null, track.strings.toMutableList().also { it[i] = (pitch + 1).coerceAtMost(127) }, null, null, null) }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedTextField(
                value = customName,
                onValueChange = { customName = it },
                singleLine = true,
                placeholder = { Text(tr("Tuning name"), fontSize = 11.sp) },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = Color(0xFFE5E7EB)),
                modifier = Modifier.weight(1f),
            )
            ChipBtn(tr("Save"), false, enabled = customName.isNotBlank()) {
                saveCustom((customTunings.filter { it.name != customName.trim() } + CustomTuning(customName.trim(), track.strings)))
                customName = ""
            }
        }
        if (customTunings.isNotEmpty()) {
            Text(tr("Delete custom tuning:"), color = Color(0xFF9CA3AF), fontSize = 11.sp)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                customTunings.forEach { ct -> ChipBtn("× ${ct.name}", false, danger = true) { saveCustom(customTunings - ct) } }
            }
        }
    }

    InspectorSection(tr("GM Instrument")) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 210.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MusicTheory.GM_INSTRUMENTS.forEach { (program, displayName) ->
                val active = currentProgram == program
                SelectableListRow(
                    label = displayName,
                    detail = "#$program",
                    selected = active,
                ) {
                    onUpdateTrack(null, null, null, null, program)
                }
            }
        }
    }
}

@Composable
private fun TrackFxControls(trackIndex: Int, fx: TrackFx, note: String?, onChange: (TrackFx) -> Unit) {
    // Local draft so dragging a slider makes one undoable edit (committed on release), not one per tick.
    var draft by remember(trackIndex, fx) { mutableStateOf(fx) }
    FxRow(tr("Bass"), tr("bass"), draft.lowDb, -12f..12f, 0.5f, ::dbLabel, { draft = draft.copy(lowDb = it) }, { onChange(draft.copy(lowDb = it)) }) { onChange(draft) }
    FxRow(tr("Mid"), tr("mid"), draft.midDb, -12f..12f, 0.5f, ::dbLabel, { draft = draft.copy(midDb = it) }, { onChange(draft.copy(midDb = it)) }) { onChange(draft) }
    FxRow(tr("Treble"), tr("treble"), draft.highDb, -12f..12f, 0.5f, ::dbLabel, { draft = draft.copy(highDb = it) }, { onChange(draft.copy(highDb = it)) }) { onChange(draft) }
    FxRow(tr("Drive"), tr("drive"), draft.drive, 0f..1f, 0.05f, { "${(it * 100).roundToInt()}%" }, { draft = draft.copy(drive = it) }, { onChange(draft.copy(drive = it)) }) { onChange(draft) }
    FxRow(tr("Reverb"), tr("reverb"), draft.reverb, 0f..1f, 0.05f, { "${(it * 100).roundToInt()}%" }, { draft = draft.copy(reverb = it) }, { onChange(draft.copy(reverb = it)) }) { onChange(draft) }
    ChipBtn(
        label = tr("Reset effects (bypass)"),
        selected = false,
        enabled = !fx.isBypass,
        onClick = { onChange(TrackFx()) },
        modifier = Modifier.semantics { contentDescription = tr("Reset track effects to bypass") },
    )
    if (note != null) Text(note, color = INSP_AMBER, fontSize = 10.sp)
}

private fun dbLabel(v: Float): String = "${if (v > 0f) "+" else ""}${(v * 10).roundToInt() / 10.0} dB"

@Composable
private fun FxRow(
    label: String,
    description: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    format: (Float) -> String,
    onDrag: (Float) -> Unit,
    onStep: (Float) -> Unit,
    onFinished: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = Color.White, fontSize = 11.sp, modifier = Modifier.width(52.dp))
        ChipBtn(
            "−", selected = false,
            onClick = { onStep((value - step).coerceIn(range)) },
            modifier = Modifier.semantics { contentDescription = tr("Decrease %1", description) },
        )
        ValueSlider(
            value = value,
            onValueChange = { onDrag(((it / step).roundToInt() * step).coerceIn(range)) },
            onValueChangeFinished = onFinished,
            valueRange = range,
            modifier = Modifier.weight(1f).semantics { contentDescription = tr("Adjust %1: %2", description, format(value)) },
        )
        ChipBtn(
            "+", selected = false,
            onClick = { onStep((value + step).coerceIn(range)) },
            modifier = Modifier.semantics { contentDescription = tr("Increase %1", description) },
        )
        Text(format(value), color = INSP_MUTED, fontSize = 10.sp, modifier = Modifier.width(52.dp))
    }
}

@Composable
private fun InspectorTabButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier
            .height(30.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        color = if (selected) Color(0xFF2B3F5E) else INSP_CTRL_BG,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, if (selected) INSP_ACCENT else Color(0xFF363F4D)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = if (selected) Color(0xFF93C5FD) else Color.White,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun InspectorSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = INSP_CARD,
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                color = INSP_MUTED,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            content()
        }
    }
}

@Composable
private fun ChipBtn(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    amber: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val border = when {
        !enabled -> Color(0xFF282E38)
        danger -> INSP_RED.copy(alpha = 0.65f)
        selected && amber -> INSP_AMBER
        selected -> INSP_ACCENT
        else -> Color(0xFF394252)
    }
    val bg = when {
        !enabled -> Color(0xFF1C212A)
        selected && amber -> Color(0xFF45361B)
        selected -> Color(0xFF2B3F5E)
        else -> INSP_CTRL_BG
    }
    val textColor = when {
        !enabled -> Color(0xFF555E6E)
        danger -> INSP_RED
        selected && amber -> INSP_AMBER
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
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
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

@Composable
private fun StepBtn(
    label: String,
    onClick: () -> Unit,
) {
    ChipBtn(label = label, selected = false, onClick = onClick)
}

@Composable
private fun SelectableListRow(
    label: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        color = if (selected) Color(0xFF2B3F5E) else INSP_CTRL_BG,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, if (selected) INSP_ACCENT else Color(0xFF353E4C)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = if (selected) Color(0xFF93C5FD) else Color.White,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = detail,
                color = INSP_MUTED,
                fontSize = 10.sp,
            )
        }
    }
}

private fun resolveTrackProgram(score: Score, track: Track): Int {
    val channel = if (score.midiChannels.size == 64) {
        val portIdx = ((track.port - 1) * 16 + (track.channel - 1)).coerceIn(0, 63)
        score.midiChannels.getOrNull(portIdx) ?: score.midiChannels.getOrNull(track.channel - 1)
    } else {
        score.midiChannels.getOrNull(track.index) ?: score.midiChannels.getOrNull(track.channel - 1)
    }
    return channel?.instrument ?: 25
}

private fun keySignatureLabel(keySig: Int): String = when (keySig) {
    -7 -> "7b (Cb)"
    -6 -> "6b (Gb)"
    -5 -> "5b (Db)"
    -4 -> "4b (Ab)"
    -3 -> "3b (Eb)"
    -2 -> "2b (Bb)"
    -1 -> "1b (F)"
    0 -> "0 (C)"
    1 -> "1# (G)"
    2 -> "2# (D)"
    3 -> "3# (A)"
    4 -> "4# (E)"
    5 -> "5# (B)"
    6 -> "6# (F#)"
    7 -> "7# (C#)"
    else -> "$keySig"
}

private fun midiToNoteLabel(midi: Int): String {
    val pc = ((midi % 12) + 12) % 12
    val octave = (midi / 12) - 1
    val name = MusicTheory.NOTE_NAMES.getOrElse(pc) { "?" }
    return "$name$octave"
}
