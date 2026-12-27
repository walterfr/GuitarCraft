package com.guitarcraft.app

import com.guitarcraft.i18n.I18n
import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.guitarcraft.ui.ValueSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.guitarcraft.audio.BackingTrackPlayer
import com.guitarcraft.audio.MidiWriter
import com.guitarcraft.audio.PPQ
import com.guitarcraft.audio.ScoreAudioPlayer
import com.guitarcraft.audio.ScoreSequencer
import com.guitarcraft.audio.SequencedScore
import com.guitarcraft.audio.SpeedTrainerConfig
import com.guitarcraft.audio.TrackMixState
import com.guitarcraft.audio.WavAudioRenderer
import com.guitarcraft.audio.formatPlaybackTime
import com.guitarcraft.audio.ticksToMs
import com.guitarcraft.edit.BeatSelection
import com.guitarcraft.edit.BendPreset
import com.guitarcraft.edit.FretInputBuffer
import com.guitarcraft.edit.ScoreCursor
import com.guitarcraft.edit.ScoreEditor
import com.guitarcraft.edit.ScoreTools
import com.guitarcraft.export.ScoreAsciiWriter
import com.guitarcraft.export.ScorePdfWriter
import com.guitarcraft.export.ScorePngExporter
import com.guitarcraft.export.ScoreSvgWriter
import com.guitarcraft.io.ScoreLoader
import com.guitarcraft.io.gp7.Gp7Writer
import com.guitarcraft.io.musicxml.MusicXmlWriter
import com.guitarcraft.model.Bar
import com.guitarcraft.model.BarDirection
import com.guitarcraft.model.Beat
import com.guitarcraft.model.BeatAutomation
import com.guitarcraft.model.Duration
import com.guitarcraft.model.HarmonicType
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.SlideType
import com.guitarcraft.model.Tuplet
import com.guitarcraft.tools.ToolsPanel
import com.guitarcraft.ui.BackingWaveformBar
import com.guitarcraft.ui.BarCheckDialog
import com.guitarcraft.ui.BeatAutomationDialog
import com.guitarcraft.ui.BendCurveEditorDialog
import com.guitarcraft.ui.ChordLibraryDialog
import com.guitarcraft.ui.CommandAction
import com.guitarcraft.ui.CommandPaletteDialog
import com.guitarcraft.ui.DrumKitPanel
import com.guitarcraft.ui.EditingPalettePanel
import com.guitarcraft.ui.FretboardPanel
import com.guitarcraft.ui.GlobalViewPanel
import com.guitarcraft.ui.toggleTrackVisible
import com.guitarcraft.ui.GraceNoteDialog
import com.guitarcraft.ui.LyricsEditorDialog
import com.guitarcraft.ui.InspectorPanel
import com.guitarcraft.ui.PianoKeyboardPanel
import com.guitarcraft.ui.ScaleFinderDialog
import com.guitarcraft.ui.SectionNavigatorDialog
import com.guitarcraft.ui.SoundFontGuideDialog
import com.guitarcraft.ui.StudioIcons
import com.guitarcraft.ui.WhammyBarEditorDialog
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.TimeSource
import kotlinx.coroutines.delay

data class LoadedScoreFile(
    val fileName: String,
    val bytes: ByteArray,
)

private val TEMPO_SCALES = listOf(0.5f, 0.75f, 1.0f, 1.25f)

private enum class BottomDock { NONE, GLOBAL, FRETBOARD, PIANO, DRUMS, TOOLS }

private enum class TopMenu {
    FILE, EDIT, TRACK, BAR, NOTE, EFFECTS, SOUND, TOOLS, VIEW
}

@Composable
fun GuitarCraftApp(
    initialFile: LoadedScoreFile?,
    onRequestOpenFile: ((LoadedScoreFile) -> Unit) -> Unit,
    onRequestSaveFile: (suggestedName: String, bytes: ByteArray, onSaved: (String) -> Unit) -> Unit = { _, _, _ -> },
    onRequestMicPermission: ((Boolean) -> Unit) -> Unit = { cb -> cb(true) },
    onRequestPickSoundFont: (((String) -> Unit) -> Unit)? = null,
    onRequestPickBackingTrack: (((String) -> Unit) -> Unit)? = null,
    recentFiles: List<RecentFileEntry> = emptyList(),
    onOpenRecentFile: ((RecentFileEntry) -> Unit)? = null,
    onClearRecentFiles: (() -> Unit)? = null,
    initialSoundFontPath: String? = null,
    onSoundFontPathChanged: ((String?) -> Unit)? = null,
    initialLightPaper: Boolean = false,
    onLightPaperChanged: ((Boolean) -> Unit)? = null,
    externalDropSeq: Int = 0,
    externalFile: LoadedScoreFile? = null,
    externalSoundFontPath: String? = null,
    externalBackingTrackPath: String? = null,
    onRequestPrint: ((Score, trackIndex: Int, includeStandardNotation: Boolean, onStatus: (String) -> Unit) -> Unit)? = null,
    isFullscreen: Boolean = false,
    onToggleFullscreen: (() -> Unit)? = null,
    onLoadBackingWaveform: ((String) -> List<Float>)? = null,
) {
    val editor = remember { ScoreEditor(ScoreEditor.createBlankScore()) }
    var score by remember { mutableStateOf<Score?>(null) }
    var editorCursor by remember { mutableStateOf(ScoreCursor()) }
    var editorSelection by remember { mutableStateOf<BeatSelection?>(null) }
    var loadedName by remember { mutableStateOf(initialFile?.fileName ?: "") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var selectedTrackIndex by remember { mutableStateOf(0) }

    // Workspace view & panel states
    var showStandardNotation by remember { mutableStateOf(true) }
    var showPalette by remember { mutableStateOf(false) }
    var showInspector by remember { mutableStateOf(false) }
    var bottomDock by remember { mutableStateOf(BottomDock.NONE) }
    var showChordDialog by remember { mutableStateOf(false) }
    var showBendCurveDialog by remember { mutableStateOf(false) }
    var showWhammyDialog by remember { mutableStateOf(false) }
    var showAutomationDialog by remember { mutableStateOf(false) }
    var showGraceDialog by remember { mutableStateOf(false) }
    var showLyricsDialog by remember { mutableStateOf(false) }
    var showSectionNavDialog by remember { mutableStateOf(false) }
    var showSoundFontDialog by remember { mutableStateOf(false) }
    var showCommandPalette by remember { mutableStateOf(false) }
    var showBarCheckDialog by remember { mutableStateOf(false) }
    var showScaleFinderDialog by remember { mutableStateOf(false) }
    var openMenu by remember { mutableStateOf<TopMenu?>(null) }

    var zoomScale by remember { mutableStateOf(1.0f) }
    var lightPaperTheme by remember { mutableStateOf(initialLightPaper) }
    var showAllTracks by remember { mutableStateOf(false) }
    // Tracks left out of the several-track score. View state: not saved, not undoable.
    var hiddenTracks by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showChordDiagrams by remember { mutableStateOf(true) }
    var enableMultirests by remember { mutableStateOf(false) }
    var focusActiveTrack by remember { mutableStateOf(false) }
    var horizontalLayout by remember { mutableStateOf(false) }
    var designMode by remember { mutableStateOf(false) }
    var autoScroll by remember { mutableStateOf(true) }

    // Clipboard for beat, selection & bar copy/paste
    var copiedBeat by remember { mutableStateOf<Beat?>(null) }
    var copiedSelectionBeats by remember { mutableStateOf<List<Beat>>(emptyList()) }
    var copiedBar by remember { mutableStateOf<Bar?>(null) }

    // Playback & audio state
    var isPlaying by remember { mutableStateOf(false) }
    var tempoScaleIdx by remember { mutableStateOf(2) } // 1.0x
    var currentTempoScale by remember { mutableStateOf(1.0f) }
    var activeBarIndex by remember { mutableStateOf<Int?>(null) }
    var activeBeatIndex by remember { mutableStateOf<Int?>(null) }
    var currentPlayTick by remember { mutableStateOf(0L) }
    var totalSeqTicks by remember { mutableStateOf(0L) }
    var loadedSequence by remember { mutableStateOf<SequencedScore?>(null) }
    var sequencedDirty by remember { mutableStateOf(true) }
    var loopStartBar by remember { mutableStateOf<Int?>(null) }
    var loopEndBar by remember { mutableStateOf<Int?>(null) }
    var countInEnabled by remember { mutableStateOf(false) }
    var playbackMetronome by remember { mutableStateOf(false) }
    var speedTrainerEnabled by remember { mutableStateOf(false) }
    var mixState by remember { mutableStateOf(TrackMixState()) }

    val player = remember { ScoreAudioPlayer() }
    val backingPlayer = remember { BackingTrackPlayer() }
    val sequencer = remember { ScoreSequencer() }
    val fretBuffer = remember { FretInputBuffer() }
    val clockStart = remember { TimeSource.Monotonic.markNow() }
    val focusRequester = remember { FocusRequester() }
    var soundFontLabel by remember { mutableStateOf(player.loadedSoundFontName) }
    var savedSf2Path by remember { mutableStateOf(initialSoundFontPath) }
    var backingTrackName by remember { mutableStateOf<String?>(backingPlayer.loadedName) }
    var backingPeaks by remember { mutableStateOf<List<Float>>(emptyList()) }
    var backingVolume by remember { mutableStateOf(backingPlayer.volume) }
    var backingOffsetMs by remember { mutableStateOf(backingPlayer.offsetMs) }

    DisposableEffect(Unit) {
        onDispose {
            player.close()
            backingPlayer.close()
        }
    }

    LaunchedEffect(Unit) {
        try { focusRequester.requestFocus() } catch (_: Throwable) {}
    }

    LaunchedEffect(initialSoundFontPath) {
        if (!initialSoundFontPath.isNullOrBlank()) {
            player.loadSoundFont(initialSoundFontPath).onSuccess { name ->
                soundFontLabel = name
                savedSf2Path = initialSoundFontPath
            }
        }
    }

    // The playhead is the beat of the current track at the player's tick.
    fun followPlayer() {
        val track = score?.tracks?.getOrNull(selectedTrackIndex) ?: return
        val (bar, beat) = loadedSequence?.beatAt(track, player.currentTick()) ?: return
        activeBarIndex = bar
        activeBeatIndex = beat
    }

    LaunchedEffect(isPlaying, selectedTrackIndex) {
        if (activeBarIndex != null) followPlayer()
        while (isPlaying) {
            currentPlayTick = player.currentTick()
            repeat(3) {
                if (isPlaying) followPlayer()
                delay(40L)
            }
        }
    }

    // Making a hidden track current shows it.
    LaunchedEffect(selectedTrackIndex) { hiddenTracks = hiddenTracks - selectedTrackIndex }

    fun syncFromEditor(markSequenceDirty: Boolean = true) {
        val sources = trackSources(score?.tracks.orEmpty(), editor.score.tracks)
        if (sources.size != score?.tracks?.size || sources.withIndex().any { (i, source) -> source != i }) {
            hiddenTracks = emptySet()
            mixState = mixState.follow(sources)
            player.setMixState(mixState)
        }
        score = editor.score
        editorCursor = editor.cursor
        editorSelection = editor.selection
        selectedTrackIndex = editor.cursor.trackIndex
        if (markSequenceDirty) {
            sequencedDirty = true
        }
    }

    fun stopPlayback() {
        player.stop()
        backingPlayer.stop()
        isPlaying = false
        activeBarIndex = null
        activeBeatIndex = null
        currentPlayTick = 0L
    }

    fun ensureSequenceLoaded(currentScore: Score) {
        if (sequencedDirty) {
            val seq = sequencer.sequence(currentScore)
            totalSeqTicks = seq.totalTicks
            loadedSequence = seq
            player.load(seq)
            player.setTempoScale(currentTempoScale)
            player.setMixState(mixState)
            player.setLoopRange(loopStartBar, loopEndBar)
            player.setCountInEnabled(countInEnabled)
            player.setPlaybackMetronomeEnabled(playbackMetronome)
            sequencedDirty = false
        }
    }

    fun togglePlayPause() {
        val currentScore = score ?: return
        if (isPlaying) {
            player.pause()
            backingPlayer.pause()
            isPlaying = false
            currentPlayTick = player.currentTick()
        } else {
            ensureSequenceLoaded(currentScore)
            val resumeTick = player.currentTick()
            isPlaying = true
            player.play(
                onPosition = { _, _ -> },
                onFinished = {
                    backingPlayer.stop()
                    isPlaying = false
                    activeBarIndex = null
                    activeBeatIndex = null
                    currentPlayTick = 0L
                },
            )
            if (backingPlayer.isLoaded) {
                backingPlayer.playFromMs(ticksToMs(resumeTick, currentScore.tempo, PPQ, currentTempoScale))
            }
        }
    }

    fun applyScoreToEditor(parsed: Score, fileName: String) {
        stopPlayback()
        fretBuffer.reset()
        editor.reset(parsed)
        editorSelection = null
        loadedName = fileName
        errorMsg = null
        statusMessage = null
        loopStartBar = null
        loopEndBar = null
        mixState = TrackMixState()
        hiddenTracks = emptySet()
        syncFromEditor(markSequenceDirty = true)
        val seq = sequencer.sequence(parsed)
        totalSeqTicks = seq.totalTicks
        player.load(seq)
        player.setTempoScale(currentTempoScale)
        player.setMixState(mixState)
        player.setLoopRange(null, null)
        sequencedDirty = false
    }

    fun saveGpFile() {
        val s = score ?: return
        runCatching { Gp7Writer().write(s) }
            .onSuccess { bytes ->
                val baseName = (loadedName.substringBeforeLast('.').ifBlank { "guitarcraft" }) + ".gp"
                onRequestSaveFile(baseName, bytes) { savedName ->
                    loadedName = savedName
                    statusMessage = tr("Saved: %1", savedName)
                }
            }
            .onFailure { err ->
                statusMessage = tr("Save error: %1", err.message)
            }
    }

    fun exportMidiFile() {
        val s = score ?: return
        runCatching { MidiWriter().write(s) }
            .onSuccess { bytes ->
                val baseName = (loadedName.substringBeforeLast('.').ifBlank { "guitarcraft" }) + ".mid"
                onRequestSaveFile(baseName, bytes) { savedName ->
                    statusMessage = tr("MIDI exported: %1", savedName)
                }
            }
            .onFailure { err ->
                statusMessage = tr("MIDI error: %1", err.message)
            }
    }

    fun exportMusicXmlFile() {
        val s = score ?: return
        runCatching { MusicXmlWriter().write(s) }
            .onSuccess { bytes ->
                val baseName = (loadedName.substringBeforeLast('.').ifBlank { "guitarcraft" }) + ".musicxml"
                onRequestSaveFile(baseName, bytes) { savedName ->
                    val exported = tr("MusicXML exported: %1", savedName)
                    statusMessage = when (val count = MusicXmlWriter().notesLeftOut(s)) {
                        0 -> exported
                        1 -> "$exported. " + tr("1 grace note of a drum track was left out of the MusicXML file.")
                        else -> "$exported. " + tr("%1 grace notes of drum tracks were left out of the MusicXML file.", count)
                    }
                }
            }
            .onFailure { err ->
                statusMessage = tr("MusicXML error: %1", err.message)
            }
    }

    fun exportPdfFile() {
        val s = score ?: return
        runCatching { ScorePdfWriter().write(s, trackIndex = selectedTrackIndex, includeStandardNotation = showStandardNotation) }
            .onSuccess { bytes ->
                val baseName = (loadedName.substringBeforeLast('.').ifBlank { "guitarcraft" }) + ".pdf"
                onRequestSaveFile(baseName, bytes) { savedName ->
                    statusMessage = tr("PDF exported: %1", savedName)
                }
            }
            .onFailure { err ->
                statusMessage = tr("PDF error: %1", err.message)
            }
    }

    fun exportSvgFile() {
        val s = score ?: return
        runCatching { ScoreSvgWriter().write(s, trackIndex = selectedTrackIndex, includeStandardNotation = showStandardNotation) }
            .onSuccess { bytes ->
                val baseName = (loadedName.substringBeforeLast('.').ifBlank { "guitarcraft" }) + ".svg"
                onRequestSaveFile(baseName, bytes) { savedName ->
                    statusMessage = tr("SVG exported: %1", savedName)
                }
            }
            .onFailure { err ->
                statusMessage = tr("SVG error: %1", err.message)
            }
    }

    fun exportWavFile() {
        val s = score ?: return
        runCatching { WavAudioRenderer().render(s, mixState = mixState, tempoScale = currentTempoScale) }
            .onSuccess { bytes ->
                val baseName = (loadedName.substringBeforeLast('.').ifBlank { "guitarcraft" }) + ".wav"
                onRequestSaveFile(baseName, bytes) { savedName ->
                    statusMessage = tr("WAV exported: %1", savedName)
                }
            }
            .onFailure { err ->
                statusMessage = tr("WAV error: %1", err.message)
            }
    }

    fun exportAsciiFile() {
        val s = score ?: return
        runCatching { ScoreAsciiWriter().write(s, trackIndex = selectedTrackIndex) }
            .onSuccess { bytes ->
                val baseName = (loadedName.substringBeforeLast('.').ifBlank { "guitarcraft" }) + ".txt"
                onRequestSaveFile(baseName, bytes) { savedName ->
                    statusMessage = tr("ASCII tab exported: %1", savedName)
                }
            }
            .onFailure { err ->
                statusMessage = tr("ASCII error: %1", err.message)
            }
    }

    fun exportPngFile() {
        val s = score ?: return
        runCatching {
            ScorePngExporter.exportPng(s, trackIndex = selectedTrackIndex, includeStandardNotation = showStandardNotation)
        }
            .onSuccess { bytes ->
                val baseName = (loadedName.substringBeforeLast('.').ifBlank { "guitarcraft" }) + ".png"
                onRequestSaveFile(baseName, bytes) { savedName ->
                    statusMessage = tr("PNG exported: %1", savedName)
                }
            }
            .onFailure { err ->
                statusMessage = tr("PNG error: %1", err.message)
            }
    }

    fun seekToBeat(barIdx: Int, beatIdx: Int) {
        val track = score?.tracks?.getOrNull(selectedTrackIndex) ?: return
        player.seekToTick(loadedSequence?.tickForBeat(track, barIdx, beatIdx) ?: return)
    }

    fun jumpToBarAndSeek(barIdx: Int) {
        val s = score ?: return
        val clamped = barIdx.coerceIn(0, max(0, s.masterBars.lastIndex))
        editor.clearSelection()
        editor.setCursor(clamped, 0, editorCursor.string)
        editorCursor = editor.cursor
        editorSelection = null
        ensureSequenceLoaded(s)
        player.seekTo(clamped, 0)
        activeBarIndex = clamped
        activeBeatIndex = 0
        currentPlayTick = player.currentTick()
    }

    fun selectTrack(trackIdx: Int) {
        editor.selectTrack(trackIdx)
        syncFromEditor(false)
    }

    fun jumpToTrackBar(trackIdx: Int, barIdx: Int) {
        editor.selectTrack(trackIdx)
        jumpToBarAndSeek(barIdx)
        syncFromEditor(false)
    }

    fun selectBars(trackIdx: Int, fromBar: Int, toBar: Int) {
        jumpToTrackBar(trackIdx, min(fromBar, toBar))
        val last = max(fromBar, toBar)
        val voice = editor.score.tracks.getOrNull(trackIdx)?.bars?.getOrNull(last)?.voices?.getOrNull(editor.cursor.voiceIndex)
        editor.extendSelectionTo(last, max(0, voice?.beats?.lastIndex ?: 0))
        syncFromEditor(false)
    }

    fun toggleVisible(trackIdx: Int) {
        val count = score?.tracks?.size ?: return
        val (hidden, current) = toggleTrackVisible(trackIdx, selectedTrackIndex, hiddenTracks, count)
        hiddenTracks = hidden
        if (current != selectedTrackIndex) selectTrack(current)
    }

    fun loadSoundFontPath(path: String) {
        player.loadSoundFont(path)
            .onSuccess { name ->
                soundFontLabel = name
                savedSf2Path = path
                onSoundFontPathChanged?.invoke(path)
                statusMessage = "SF2: $name"
            }
            .onFailure { err ->
                statusMessage = tr("SF2 error: %1", err.message)
            }
    }

    fun loadBackingTrackPath(path: String) {
        backingPlayer.load(path)
            .onSuccess { name ->
                backingTrackName = name
                backingPeaks = onLoadBackingWaveform?.invoke(path).orEmpty()
                statusMessage = "Backing: $name"
                if (isPlaying) {
                    score?.let { s ->
                        backingPlayer.playFromMs(ticksToMs(player.currentTick(), s.tempo, PPQ, currentTempoScale))
                    }
                }
            }
            .onFailure { err ->
                statusMessage = tr("Backing track error: %1", err.message)
            }
    }

    fun toggleSpeedTrainer() {
        val nextEnabled = !speedTrainerEnabled
        speedTrainerEnabled = nextEnabled
        if (nextEnabled) {
            currentTempoScale = 0.6f
            player.setTempoScale(0.6f)
            player.setSpeedTrainer(
                SpeedTrainerConfig(enabled = true, startScale = 0.6f, endScale = 1.0f, stepScale = 0.05f),
            ) { newScale ->
                currentTempoScale = newScale
            }
        } else {
            player.setSpeedTrainer(SpeedTrainerConfig(enabled = false))
            currentTempoScale = TEMPO_SCALES[tempoScaleIdx]
            player.setTempoScale(currentTempoScale)
        }
    }

    val loadBytes: (LoadedScoreFile) -> Unit = remember {
        { file ->
            runCatching { ScoreLoader().readCounted(file.bytes) }
                .onSuccess { loaded ->
                    applyScoreToEditor(loaded.score, file.fileName)
                    statusMessage = when (val count = loaded.notesLeftOut) {
                        0 -> null
                        1 -> tr("1 note of this file was left out: GuitarCraft cannot hold it.")
                        else -> tr("%1 notes of this file were left out: GuitarCraft cannot hold them.", count)
                    }
                }
                .onFailure { err ->
                    errorMsg = err.message ?: err::class.simpleName ?: tr("Failed to read score")
                }
        }
    }

    remember(initialFile) {
        if (initialFile != null && score == null && errorMsg == null) {
            loadBytes(initialFile)
        }
        true
    }

    LaunchedEffect(externalDropSeq) {
        if (externalDropSeq > 0) {
            externalFile?.let(loadBytes)
            externalSoundFontPath?.let(::loadSoundFontPath)
            externalBackingTrackPath?.let(::loadBackingTrackPath)
        }
    }

    // Brand palette from the app icon (harpy eagle): field amber, ink, paper — used discreetly as accents.
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFE8A23A),
            onPrimary = Color(0xFF0B0B0C),
            primaryContainer = Color(0xFF45361B),
            onPrimaryContainer = Color(0xFFEFE9DC),
            secondaryContainer = Color(0xFF3A3225),
            onSecondaryContainer = Color(0xFFEFE9DC),
            onBackground = Color(0xFFEFE9DC),
            onSurface = Color(0xFFEFE9DC),
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        event.isCtrlPressed && event.key == Key.E -> {
                            showCommandPalette = !showCommandPalette
                            return@onPreviewKeyEvent true
                        }
                        event.key == Key.F2 -> {
                            showPalette = !showPalette
                            return@onPreviewKeyEvent true
                        }
                        event.key == Key.F4 -> {
                            if (score != null) showBarCheckDialog = true
                            return@onPreviewKeyEvent true
                        }
                        event.key == Key.F5 || event.key == Key.F6 -> {
                            showInspector = !showInspector
                            return@onPreviewKeyEvent true
                        }
                        event.key == Key.F8 -> {
                            bottomDock = if (bottomDock == BottomDock.GLOBAL) BottomDock.NONE else BottomDock.GLOBAL
                            return@onPreviewKeyEvent true
                        }
                        event.key == Key.F9 -> {
                            bottomDock = if (bottomDock == BottomDock.FRETBOARD) BottomDock.NONE else BottomDock.FRETBOARD
                            return@onPreviewKeyEvent true
                        }
                        event.key == Key.F11 && onToggleFullscreen != null -> {
                            onToggleFullscreen.invoke()
                            return@onPreviewKeyEvent true
                        }
                        event.isCtrlPressed && event.key == Key.P && onRequestPrint != null -> {
                            score?.let { s ->
                                onRequestPrint.invoke(s, selectedTrackIndex, showStandardNotation) { msg ->
                                    statusMessage = msg
                                }
                            }
                            return@onPreviewKeyEvent true
                        }
                    }

                    false
                }
                .onKeyEvent { event ->
                    // Bubble phase: a focused text field consumes typed keys (digits, letters, Space, Backspace, Ctrl+Z)
                    // before these editor shortcuts see them.
                    if (event.type != KeyEventType.KeyDown || score == null) return@onKeyEvent false
                    when {
                        event.key == Key.Escape && editorSelection != null -> {
                            editor.clearSelection()
                            editorSelection = null
                            true
                        }
                        event.isShiftPressed && event.key == Key.DirectionLeft -> {
                            editor.extendSelectionLeft()
                            syncFromEditor(false)
                            true
                        }
                        event.isShiftPressed && event.key == Key.DirectionRight -> {
                            editor.extendSelectionRight()
                            syncFromEditor(false)
                            true
                        }
                        (event.key == Key.Delete || event.key == Key.Backspace) && editorSelection != null -> {
                            if (isPlaying) stopPlayback()
                            editor.deleteSelection()
                            syncFromEditor(true)
                            true
                        }
                        event.isCtrlPressed && event.key == Key.G -> {
                            showGraceDialog = !showGraceDialog
                            true
                        }
                        event.isCtrlPressed && event.key == Key.L -> {
                            showLyricsDialog = !showLyricsDialog
                            true
                        }
                        event.isAltPressed && event.key == Key.DirectionLeft -> {
                            if (editor.jumpToPrevSection()) jumpToBarAndSeek(editor.cursor.barIndex)
                            true
                        }
                        event.isAltPressed && event.key == Key.DirectionRight -> {
                            if (editor.jumpToNextSection()) jumpToBarAndSeek(editor.cursor.barIndex)
                            true
                        }
                        event.key == Key.Spacebar -> {
                            togglePlayPause()
                            true
                        }
                        event.isAltPressed && event.key == Key.DirectionUp -> {
                            if (isPlaying) stopPlayback()
                            if (editor.shiftNoteToAdjacentString(-1)) syncFromEditor(true)
                            true
                        }
                        event.isAltPressed && event.key == Key.DirectionDown -> {
                            if (isPlaying) stopPlayback()
                            if (editor.shiftNoteToAdjacentString(1)) syncFromEditor(true)
                            true
                        }
                        event.isCtrlPressed && event.key == Key.Z && event.isShiftPressed -> {
                            if (editor.redo()) {
                                if (isPlaying) stopPlayback()
                                fretBuffer.reset()
                                syncFromEditor(true)
                            }
                            true
                        }
                        event.isCtrlPressed && event.key == Key.Z -> {
                            if (editor.undo()) {
                                if (isPlaying) stopPlayback()
                                fretBuffer.reset()
                                syncFromEditor(true)
                            }
                            true
                        }
                        event.isCtrlPressed && event.key == Key.Y -> {
                            if (editor.redo()) {
                                if (isPlaying) stopPlayback()
                                fretBuffer.reset()
                                syncFromEditor(true)
                            }
                            true
                        }
                        event.isCtrlPressed && event.isShiftPressed && event.key == Key.C -> {
                            copiedBar = editor.copyCurrentBar()
                            statusMessage = tr("Bar copied")
                            true
                        }
                        event.isCtrlPressed && event.isShiftPressed && event.key == Key.V -> {
                            copiedBar?.let { bar ->
                                if (isPlaying) stopPlayback()
                                editor.pasteBar(bar)
                                syncFromEditor(true)
                            }
                            true
                        }
                        event.isCtrlPressed && event.key == Key.X && editorSelection != null -> {
                            if (isPlaying) stopPlayback()
                            copiedSelectionBeats = editor.cutSelection()
                            syncFromEditor(true)
                            statusMessage = tr("%1 beat(s) cut", copiedSelectionBeats.size)
                            true
                        }
                        event.isCtrlPressed && event.key == Key.C -> {
                            if (editorSelection != null) {
                                copiedSelectionBeats = editor.copySelection()
                                statusMessage = tr("%1 beat(s) copied", copiedSelectionBeats.size)
                            } else {
                                copiedSelectionBeats = emptyList()
                                copiedBeat = editor.copyCurrentBeat()
                                statusMessage = tr("Beat copied")
                            }
                            true
                        }
                        event.isCtrlPressed && event.key == Key.V -> {
                            if (copiedSelectionBeats.isNotEmpty()) {
                                if (isPlaying) stopPlayback()
                                editor.pasteSelection(copiedSelectionBeats)
                                syncFromEditor(true)
                            } else {
                                copiedBeat?.let { beat ->
                                    if (isPlaying) stopPlayback()
                                    editor.pasteBeat(beat)
                                    syncFromEditor(true)
                                }
                            }
                            true
                        }
                        showPalette && !event.isCtrlPressed && !event.isAltPressed -> handleEditKey(
                            key = event.key,
                            editor = editor,
                            fretBuffer = fretBuffer,
                            nowMs = clockStart.elapsedNow().inWholeMilliseconds,
                            onNavigated = {
                                editorCursor = editor.cursor
                                selectedTrackIndex = editor.cursor.trackIndex
                            },
                            onMutated = {
                                if (isPlaying) stopPlayback()
                                syncFromEditor(true)
                            },
                        )
                        else -> false
                    }
                },
            color = Color(0xFF14161A),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding(),
            ) {
                // 1. GP8 Top Menu Bar
                TopMenuBar(
                    openMenu = openMenu,
                    onOpenMenu = { openMenu = it },
                    hasScore = score != null,
                    canUndo = editor.canUndo,
                    canRedo = editor.canRedo,
                    hasSelection = editorSelection != null,
                    hasCopiedBeat = copiedBeat != null || copiedSelectionBeats.isNotEmpty(),
                    hasCopiedBar = copiedBar != null,
                    hasSoundFontPicker = onRequestPickSoundFont != null,
                    hasBackingTrackPicker = onRequestPickBackingTrack != null,
                    hasPrintHandler = onRequestPrint != null,
                    hasFullscreenToggle = onToggleFullscreen != null,
                    recentFiles = recentFiles,
                    backingTrackName = backingTrackName,
                    backingVolume = backingVolume,
                    backingOffsetMs = backingOffsetMs,
                    showPalette = showPalette,
                    showInspector = showInspector,
                    bottomDock = bottomDock,
                    showStandardNotation = showStandardNotation,
                    showAllTracks = showAllTracks,
                    showChordDiagrams = showChordDiagrams,
                    lightPaperTheme = lightPaperTheme,
                    enableMultirests = enableMultirests,
                    focusActiveTrack = focusActiveTrack,
                    horizontalLayout = horizontalLayout,
                    isFullscreen = isFullscreen,
                    currentDirections = score?.masterBars?.getOrNull(editorCursor.barIndex)?.directions.orEmpty(),
                    countInEnabled = countInEnabled,
                    playbackMetronome = playbackMetronome,
                    speedTrainerEnabled = speedTrainerEnabled,
                    onNewTab = {
                        applyScoreToEditor(ScoreEditor.createBlankScore(), "nova_tab.gp")
                        showPalette = true
                    },
                    onOpenFile = { onRequestOpenFile(loadBytes) },
                    onOpenRecentFile = { entry -> onOpenRecentFile?.invoke(entry) },
                    onClearRecentFiles = { onClearRecentFiles?.invoke() },
                    onSaveGp = { saveGpFile() },
                    onExportMidi = { exportMidiFile() },
                    onExportMusicXml = { exportMusicXmlFile() },
                    onExportPdf = { exportPdfFile() },
                    onExportSvg = { exportSvgFile() },
                    onExportWav = { exportWavFile() },
                    onExportPng = { exportPngFile() },
                    onExportAscii = { exportAsciiFile() },
                    onPrint = {
                        score?.let { s ->
                            onRequestPrint?.invoke(s, selectedTrackIndex, showStandardNotation) { msg ->
                                statusMessage = msg
                            }
                        }
                    },
                    onOpenSoundFontGuide = { showSoundFontDialog = true },
                    onPickBackingTrack = {
                        onRequestPickBackingTrack?.invoke { path -> loadBackingTrackPath(path) }
                    },
                    onAdjustBackingVolume = { delta ->
                        val next = (backingVolume + delta).coerceIn(0f, 1f)
                        backingVolume = next
                        backingPlayer.setVolume(next)
                    },
                    onAdjustBackingOffset = { deltaMs ->
                        val next = backingOffsetMs + deltaMs
                        backingOffsetMs = next
                        backingPlayer.setOffsetMs(next)
                    },
                    onClearBackingTrack = {
                        backingPlayer.clear()
                        backingTrackName = null
                        backingPeaks = emptyList()
                        statusMessage = tr("Backing track removed")
                    },
                    onUndo = {
                        if (editor.undo()) {
                            if (isPlaying) stopPlayback()
                            syncFromEditor(true)
                        }
                    },
                    onRedo = {
                        if (editor.redo()) {
                            if (isPlaying) stopPlayback()
                            syncFromEditor(true)
                        }
                    },
                    onCopyBeat = {
                        if (editorSelection != null) {
                            copiedSelectionBeats = editor.copySelection()
                            statusMessage = tr("%1 beat(s) copied", copiedSelectionBeats.size)
                        } else {
                            copiedSelectionBeats = emptyList()
                            copiedBeat = editor.copyCurrentBeat()
                            statusMessage = tr("Beat copied")
                        }
                    },
                    onCutSelection = {
                        if (editorSelection != null) {
                            if (isPlaying) stopPlayback()
                            copiedSelectionBeats = editor.cutSelection()
                            syncFromEditor(true)
                            statusMessage = tr("%1 beat(s) cut", copiedSelectionBeats.size)
                        }
                    },
                    onPasteBeat = {
                        if (copiedSelectionBeats.isNotEmpty()) {
                            if (isPlaying) stopPlayback()
                            editor.pasteSelection(copiedSelectionBeats)
                            syncFromEditor(true)
                        } else {
                            copiedBeat?.let {
                                if (isPlaying) stopPlayback()
                                editor.pasteBeat(it)
                                syncFromEditor(true)
                            }
                        }
                    },
                    onDeleteSelection = {
                        if (editorSelection != null) {
                            if (isPlaying) stopPlayback()
                            editor.deleteSelection()
                            syncFromEditor(true)
                        }
                    },
                    onTransposeSelection = { st ->
                        if (editorSelection != null) {
                            if (isPlaying) stopPlayback()
                            editor.transposeSelection(st)
                            syncFromEditor(true)
                        }
                    },
                    onCopyBar = { copiedBar = editor.copyCurrentBar(); statusMessage = tr("Bar copied") },
                    onPasteBar = {
                        copiedBar?.let {
                            if (isPlaying) stopPlayback()
                            editor.pasteBar(it)
                            syncFromEditor(true)
                        }
                    },
                    onAddTrack = {
                        if (isPlaying) stopPlayback()
                        editor.addTrack("Track ${(score?.tracks?.size ?: 0) + 1}")
                        syncFromEditor(true)
                    },
                    onDuplicateTrack = {
                        if (isPlaying) stopPlayback()
                        editor.duplicateCurrentTrack()
                        syncFromEditor(true)
                    },
                    onDeleteTrack = {
                        if (isPlaying) stopPlayback()
                        if (editor.deleteCurrentTrack()) syncFromEditor(true)
                    },
                    onMoveTrack = { delta ->
                        if (isPlaying) stopPlayback()
                        if (editor.moveCurrentTrack(delta)) syncFromEditor(true)
                    },
                    onInsertBar = {
                        if (isPlaying) stopPlayback()
                        editor.insertBarAt()
                        syncFromEditor(true)
                    },
                    onAppendBar = {
                        if (isPlaying) stopPlayback()
                        editor.appendBar()
                        syncFromEditor(true)
                    },
                    onDeleteBar = {
                        if (isPlaying) stopPlayback()
                        if (editor.deleteBarAt()) syncFromEditor(true)
                    },
                    onShiftString = { delta ->
                        if (isPlaying) stopPlayback()
                        if (editor.shiftNoteToAdjacentString(delta)) {
                            syncFromEditor(true)
                        } else {
                            statusMessage = tr("Note does not fit on the adjacent string")
                        }
                    },
                    onSetDuration = { d ->
                        if (isPlaying) stopPlayback()
                        editor.setDuration(d)
                        syncFromEditor(true)
                    },
                    onToggleRest = {
                        if (isPlaying) stopPlayback()
                        editor.toggleRest()
                        syncFromEditor(true)
                    },
                    onToggleDot = {
                        if (isPlaying) stopPlayback()
                        editor.toggleDot()
                        syncFromEditor(true)
                    },
                    onToggleDoubleDot = {
                        if (isPlaying) stopPlayback()
                        editor.toggleDoubleDot()
                        syncFromEditor(true)
                    },
                    onCycleAccidental = {
                        if (isPlaying) stopPlayback()
                        editor.cycleForcedAccidental()
                        syncFromEditor(true)
                    },
                    onToggleTriplet = {
                        if (isPlaying) stopPlayback()
                        editor.toggleTriplet()
                        syncFromEditor(true)
                    },
                    onSetTuplet = { tuplet ->
                        if (isPlaying) stopPlayback()
                        editor.setTuplet(tuplet)
                        syncFromEditor(true)
                    },
                    onOpenGraceDialog = { showGraceDialog = true },
                    onOpenSectionNavigator = { showSectionNavDialog = true },
                    onOpenLyrics = { showLyricsDialog = true },
                    onOptimizeFingering = {
                        if (isPlaying) stopPlayback()
                        editor.optimizeFingering(selectionOnly = editorSelection != null)
                        syncFromEditor(true)
                        statusMessage = tr("Fingering optimized")
                    },
                    onPrevSection = {
                        if (editor.jumpToPrevSection()) jumpToBarAndSeek(editor.cursor.barIndex)
                    },
                    onNextSection = {
                        if (editor.jumpToNextSection()) jumpToBarAndSeek(editor.cursor.barIndex)
                    },
                    onToggleTie = { if (isPlaying) stopPlayback(); editor.toggleTie(); syncFromEditor(true) },
                    onToggleDead = { if (isPlaying) stopPlayback(); editor.toggleDead(); syncFromEditor(true) },
                    onToggleGhost = { if (isPlaying) stopPlayback(); editor.toggleGhost(); syncFromEditor(true) },
                    onTogglePalmMute = { if (isPlaying) stopPlayback(); editor.togglePalmMute(); syncFromEditor(true) },
                    onToggleLetRing = { if (isPlaying) stopPlayback(); editor.toggleLetRing(); syncFromEditor(true) },
                    onToggleVibrato = { if (isPlaying) stopPlayback(); editor.toggleVibrato(); syncFromEditor(true) },
                    onToggleHopo = { if (isPlaying) stopPlayback(); editor.toggleHammerOnPullOff(); syncFromEditor(true) },
                    onBendPreset = { p -> if (isPlaying) stopPlayback(); editor.setNoteBendPreset(p); syncFromEditor(true) },
                    onOpenBendEditor = { showBendCurveDialog = true },
                    onOpenWhammyEditor = { showWhammyDialog = true },
                    onOpenAutomationDialog = { showAutomationDialog = true },
                    onToggleDirection = { dir ->
                        if (isPlaying) stopPlayback()
                        editor.toggleMasterBarDirection(dir)
                        syncFromEditor(true)
                    },
                    onHarmonic = { h -> if (isPlaying) stopPlayback(); editor.setNoteHarmonic(h); syncFromEditor(true) },
                    onToggleCountIn = {
                        countInEnabled = !countInEnabled
                        player.setCountInEnabled(countInEnabled)
                    },
                    onToggleClick = {
                        playbackMetronome = !playbackMetronome
                        player.setPlaybackMetronomeEnabled(playbackMetronome)
                    },
                    onToggleSpeedTrainer = { toggleSpeedTrainer() },
                    onOpenCommandPalette = { showCommandPalette = true },
                    onOpenBarCheck = { showBarCheckDialog = true },
                    onCompleteReduceRests = {
                        if (isPlaying) stopPlayback()
                        editor.completeOrReduceBarsWithRests()
                        syncFromEditor(true)
                        statusMessage = tr("Rests adjusted in bars")
                    },
                    onArrangeBars = {
                        if (isPlaying) stopPlayback()
                        editor.arrangeCurrentTrackBars()
                        syncFromEditor(true)
                        statusMessage = tr("Bars rearranged")
                    },
                    onOpenScaleFinder = { showScaleFinderDialog = true },
                    onOpenChords = { showChordDialog = true },
                    onTransposeTrack = { st ->
                        if (isPlaying) stopPlayback()
                        editor.transposeTrack(st)
                        syncFromEditor(true)
                    },
                    onTransposeScore = { st ->
                        if (isPlaying) stopPlayback()
                        editor.transposeScore(st)
                        syncFromEditor(true)
                    },
                    onTogglePalette = { showPalette = !showPalette },
                    onToggleInspector = { showInspector = !showInspector },
                    onToggleDock = { target ->
                        bottomDock = if (bottomDock == target) BottomDock.NONE else target
                    },
                    onToggleNotation = { showStandardNotation = !showStandardNotation },
                    onToggleAllTracks = { showAllTracks = !showAllTracks },
                    onToggleChordDiagrams = { showChordDiagrams = !showChordDiagrams },
                    onTogglePaperTheme = {
                        lightPaperTheme = !lightPaperTheme
                        onLightPaperChanged?.invoke(lightPaperTheme)
                    },
                    onToggleMultirests = { enableMultirests = !enableMultirests },
                    onToggleFocusTrack = { focusActiveTrack = !focusActiveTrack },
                    onToggleHorizontalLayout = { horizontalLayout = !horizontalLayout },
                    onToggleFullscreen = { onToggleFullscreen?.invoke() },
                    onZoomChange = { delta -> zoomScale = (zoomScale + delta).coerceIn(0.6f, 1.8f) },
                )

                val currentScore = score
                val currentError = errorMsg

                if (currentError != null) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(tr("Error: %1", currentError), color = MaterialTheme.colorScheme.error)
                    }
                } else if (currentScore == null) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            tr("Open a .gp3, .gp4, .gp5, .gpx or .gp file, or click File > New tablature."),
                            color = Color(0xFF9CA3AF),
                        )
                    }
                } else {
                    // 2. GP8 Transport Bar + LCD + View Toggles
                    TransportAndLcdBar(
                        score = currentScore,
                        loadedName = loadedName,
                        statusMessage = statusMessage,
                        soundFontLabel = soundFontLabel,
                        isPlaying = isPlaying,
                        activeBarIndex = activeBarIndex ?: editorCursor.barIndex,
                        currentTick = currentPlayTick,
                        totalTicks = totalSeqTicks,
                        tempoScale = currentTempoScale,
                        countInEnabled = countInEnabled,
                        playbackMetronome = playbackMetronome,
                        speedTrainerEnabled = speedTrainerEnabled,
                        loopStartBar = loopStartBar,
                        loopEndBar = loopEndBar,
                        zoomScale = zoomScale,
                        lightPaperTheme = lightPaperTheme,
                        showAllTracks = showAllTracks,
                        enableMultirests = enableMultirests,
                        focusActiveTrack = focusActiveTrack,
                        horizontalLayout = horizontalLayout,
                        designMode = designMode,
                        showPalette = showPalette,
                        showInspector = showInspector,
                        bottomDock = bottomDock,
                        onTogglePlay = { togglePlayPause() },
                        onStop = { stopPlayback() },
                        onToggleCountIn = {
                            countInEnabled = !countInEnabled
                            player.setCountInEnabled(countInEnabled)
                        },
                        onToggleClick = {
                            playbackMetronome = !playbackMetronome
                            player.setPlaybackMetronomeEnabled(playbackMetronome)
                        },
                        onToggleSpeedTrainer = { toggleSpeedTrainer() },
                        onCycleSpeed = {
                            if (speedTrainerEnabled) {
                                speedTrainerEnabled = false
                                player.setSpeedTrainer(SpeedTrainerConfig(enabled = false))
                            }
                            tempoScaleIdx = (tempoScaleIdx + 1) % TEMPO_SCALES.size
                            currentTempoScale = TEMPO_SCALES[tempoScaleIdx]
                            player.setTempoScale(currentTempoScale)
                        },
                        onSetLoopA = {
                            val refBar = (activeBarIndex ?: editorCursor.barIndex).coerceIn(0, max(0, currentScore.masterBars.lastIndex))
                            loopStartBar = refBar
                            if (loopEndBar == null || (loopEndBar ?: 0) < refBar) loopEndBar = refBar
                            player.setLoopRange(loopStartBar, loopEndBar)
                        },
                        onSetLoopB = {
                            val refBar = (activeBarIndex ?: editorCursor.barIndex).coerceIn(0, max(0, currentScore.masterBars.lastIndex))
                            if (loopStartBar == null) loopStartBar = 0
                            loopEndBar = refBar
                            player.setLoopRange(loopStartBar, loopEndBar)
                        },
                        onClearLoop = {
                            loopStartBar = null
                            loopEndBar = null
                            player.setLoopRange(null, null)
                        },
                        onSeekTick = { tick ->
                            ensureSequenceLoaded(currentScore)
                            player.seekToTick(tick)
                            currentPlayTick = tick
                            if (isPlaying && backingPlayer.isLoaded) {
                                backingPlayer.playFromMs(ticksToMs(tick, currentScore.tempo, PPQ, currentTempoScale))
                            }
                        },
                        onZoomDelta = { delta -> zoomScale = (zoomScale + delta).coerceIn(0.6f, 1.8f) },
                        onTogglePaper = {
                            lightPaperTheme = !lightPaperTheme
                            onLightPaperChanged?.invoke(lightPaperTheme)
                        },
                        onToggleAllTracks = { showAllTracks = !showAllTracks },
                        onToggleMultirests = { enableMultirests = !enableMultirests },
                        onToggleFocusTrack = { focusActiveTrack = !focusActiveTrack },
                        onToggleHorizontalLayout = { horizontalLayout = !horizontalLayout },
                        onToggleDesign = { designMode = !designMode },
                        onTogglePalette = { showPalette = !showPalette },
                        onToggleInspector = { showInspector = !showInspector },
                        onToggleDock = { target ->
                            bottomDock = if (bottomDock == target) BottomDock.NONE else target
                        },
                        onOpenCommandPalette = { showCommandPalette = true },
                        // Track selector (only useful with more than one track)
                        trackChips = if (currentScore.tracks.size < 2) null else { -> currentScore.tracks.forEachIndexed { idx, track ->
                            val isMuted = !mixState.isAudible(idx)
                            FilterChip(
                                selected = idx == selectedTrackIndex,
                                onClick = {
                                    selectedTrackIndex = idx
                                    editor.selectTrack(idx)
                                    editorCursor = editor.cursor
                                    fretBuffer.reset()
                                },
                                label = {
                                    val base = track.name.ifBlank { "Track ${idx + 1}" }
                                    Text(if (isMuted) "$base (M)" else base, fontSize = 11.sp)
                                },
                            )
                        } },
                    )

                    if (backingTrackName != null) {
                        BackingWaveformBar(
                            trackName = backingTrackName ?: "Backing Track",
                            peaks = backingPeaks,
                            progress = if (totalSeqTicks > 0L) (currentPlayTick.toFloat() / totalSeqTicks.toFloat()).coerceIn(0f, 1f) else 0f,
                            offsetMs = backingOffsetMs,
                            volume = backingVolume,
                            onSeekFraction = { frac ->
                                if (totalSeqTicks > 0L) {
                                    val targetTick = (frac.coerceIn(0f, 1f) * totalSeqTicks).roundToLong()
                                    ensureSequenceLoaded(currentScore)
                                    player.seekToTick(targetTick)
                                    currentPlayTick = targetTick
                                    if (isPlaying && backingPlayer.isLoaded) {
                                        backingPlayer.playFromMs(ticksToMs(targetTick, currentScore.tempo, PPQ, currentTempoScale))
                                    }
                                }
                            },
                            onAdjustOffset = { deltaMs ->
                                val next = backingOffsetMs + deltaMs
                                backingOffsetMs = next
                                backingPlayer.setOffsetMs(next)
                            },
                            onRemove = {
                                backingPlayer.clear()
                                backingTrackName = null
                                backingPeaks = emptyList()
                                statusMessage = tr("Backing track removed")
                            },
                        )
                    }

                    // 3. Main Studio Workspace (Responsive Wide vs Compact)
                    val activeTrack = currentScore.tracks.getOrNull(selectedTrackIndex)
                    val activeBeat = currentBeatAt(currentScore, editorCursor)
                    val activeNote = currentNoteAt(currentScore, editorCursor)

                    if (activeTrack != null) {
                        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            // Side panels also in landscape (phones/tablets lying down); stacked only in portrait.
                            val isWide = maxWidth >= 960.dp || (maxWidth >= 600.dp && maxWidth > maxHeight)
                            // Palette + Inspector together only when there is room; otherwise opening one closes the other.
                            val roomForBoth = maxWidth >= 960.dp
                            val workspaceHeight = maxHeight
                            val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
                            val trackBarMaxHeight = minOf(windowHeight * 0.45f, workspaceHeight * 0.5f)
                            // While editing, the palette's cursor is the place in the score; else it is where playback stands.
                            val currentBarIndex = activeBarIndex?.takeIf { isPlaying || !showPalette } ?: editorCursor.barIndex
                            LaunchedEffect(showPalette, roomForBoth) { if (showPalette && !roomForBoth) showInspector = false }
                            LaunchedEffect(showInspector, roomForBoth) { if (showInspector && !roomForBoth) showPalette = false }

                            if (isWide) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        if (showPalette) {
                                            EditingPalettePanel(
                                                editor = editor,
                                                cursor = editorCursor,
                                                currentBeat = activeBeat,
                                                currentNote = activeNote,
                                                copiedBeatAvailable = copiedBeat != null,
                                                copiedBarAvailable = copiedBar != null,
                                                onMutated = {
                                                    if (isPlaying) stopPlayback()
                                                    fretBuffer.reset()
                                                    syncFromEditor(true)
                                                },
                                                onNavigated = {
                                                    fretBuffer.reset()
                                                    editorCursor = editor.cursor
                                                    selectedTrackIndex = editor.cursor.trackIndex
                                                },
                                                onOpenChordDialog = { showChordDialog = true },
                                                onOpenBendEditor = { showBendCurveDialog = true },
                                                onCopyBeat = { copiedBeat = editor.copyCurrentBeat(); statusMessage = tr("Beat copied") },
                                                onPasteBeat = {
                                                    copiedBeat?.let {
                                                        if (isPlaying) stopPlayback()
                                                        editor.pasteBeat(it)
                                                        syncFromEditor(true)
                                                    }
                                                },
                                                onCopyBar = { copiedBar = editor.copyCurrentBar(); statusMessage = tr("Bar copied") },
                                                onPasteBar = {
                                                    copiedBar?.let {
                                                        if (isPlaying) stopPlayback()
                                                        editor.pasteBar(it)
                                                        syncFromEditor(true)
                                                    }
                                                },
                                                onClose = { showPalette = false },
                                                onOpenGraceDialog = { showGraceDialog = true },
                                                modifier = Modifier.width(220.dp).fillMaxHeight(),
                                            )
                                        }

                                        TabView(
                                            score = currentScore,
                                            track = activeTrack,
                                            modifier = Modifier.weight(1f).fillMaxHeight(),
                                            activeBarIndex = activeBarIndex,
                                            activeBeatIndex = activeBeatIndex,
                                            showStandardNotation = showStandardNotation,
                                            editorCursor = if (showPalette) editorCursor else null,
                                            voiceIndex = editorCursor.voiceIndex,
                                            loopStartBar = loopStartBar,
                                            loopEndBar = loopEndBar,
                                            autoScroll = autoScroll,
                                            zoomScale = zoomScale,
                                            lightPaperTheme = lightPaperTheme,
                                            showAllTracks = showAllTracks,
                                            hiddenTracks = hiddenTracks,
                                            onTrackHit = { if (it != selectedTrackIndex) selectTrack(it) },
                                            showChordDiagrams = showChordDiagrams,
                                            selection = editorSelection,
                                            enableMultirests = enableMultirests,
                                            focusActiveTrack = focusActiveTrack,
                                            horizontalLayout = horizontalLayout,
                                            designMode = designMode,
                                            onBarWidthScale = { barIdx, scale ->
                                                if (isPlaying) stopPlayback()
                                                editor.setBarWidthScale(scale, barIdx..barIdx)
                                                syncFromEditor(true)
                                            },
                                            onRangeStart = { barIdx, beatIdx, str ->
                                                try { focusRequester.requestFocus() } catch (_: Throwable) {}
                                                // Range selection works without the palette: in compact layouts the palette covers the score.
                                                editor.setCursor(barIdx, beatIdx, str)
                                                syncFromEditor(false)
                                                fretBuffer.reset()
                                            },
                                            onRangeExtend = { barIdx, beatIdx ->
                                                editor.extendSelectionTo(barIdx, beatIdx)
                                                syncFromEditor(false)
                                            },

                                            onCellTap = { barIdx, beatIdx, str ->
                                                try { focusRequester.requestFocus() } catch (_: Throwable) {}
                                                if (showPalette) {
                                                    editor.clearSelection()
                                                    editor.setCursor(barIdx, beatIdx, str)
                                                    editorCursor = editor.cursor
                                                    editorSelection = null
                                                    fretBuffer.reset()
                                                } else {
                                                    ensureSequenceLoaded(currentScore)
                                                    seekToBeat(barIdx, beatIdx)
                                                    activeBarIndex = barIdx
                                                    activeBeatIndex = beatIdx
                                                    currentPlayTick = player.currentTick()
                                                }
                                            },
                                        )

                                        if (showInspector) {
                                            InspectorPanel(
                                                score = currentScore,
                                                track = activeTrack,
                                                cursor = editorCursor,
                                                lightPaperTheme = lightPaperTheme,
                                                onTogglePaperTheme = { lightPaperTheme = !lightPaperTheme },
                                                onUpdateSong = { t, a, al, bpm ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.updateSongMetadata(title = t, artist = a, album = al, tempo = bpm)
                                                    syncFromEditor(true)
                                                },
                                                onUpdateMasterBar = { ts, ks, repS, repC, mk, clrMk ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.updateMasterBar(
                                                        timeSignature = ts,
                                                        keySignature = ks,
                                                        isRepeatStart = repS,
                                                        repeatCount = repC,
                                                        markerTitle = mk,
                                                        clearMarker = clrMk,
                                                    )
                                                    syncFromEditor(true)
                                                },
                                                onAddTrack = { nm, perc, strs, prog ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.addTrack(nm, perc, strs, prog)
                                                    syncFromEditor(true)
                                                },
                                                onDuplicateTrack = {
                                                    if (isPlaying) stopPlayback()
                                                    editor.duplicateCurrentTrack()
                                                    syncFromEditor(true)
                                                },
                                                onDeleteTrack = {
                                                    if (isPlaying) stopPlayback()
                                                    if (editor.deleteCurrentTrack()) syncFromEditor(true)
                                                },
                                                onUpdateFx = { fx ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.setCurrentTrackFx(fx)
                                                    syncFromEditor(true)
                                                },
                                                fxNote = player.trackFxLiveNote,
                                                onGrandStaff = { on ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.setCurrentTrackGrandStaff(on)
                                                    syncFromEditor(true)
                                                },
                                                onUpdateTrack = { nm, strs, capo, perc, prog ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.updateCurrentTrack(
                                                        name = nm,
                                                        strings = strs,
                                                        capo = capo,
                                                        isPercussion = perc,
                                                        midiProgram = prog,
                                                    )
                                                    syncFromEditor(true)
                                                },
                                                onTransposeTrack = { st ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.transposeTrack(st)
                                                    syncFromEditor(true)
                                                },
                                                onTransposeScore = { st ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.transposeScore(st)
                                                    syncFromEditor(true)
                                                },
                                                onBarNotation = { freeTime, anacrusis, barline ->
                                                    if (isPlaying) stopPlayback()
                                                    freeTime?.let { editor.updateMasterBar(isFreeTime = it) }
                                                    anacrusis?.let { editor.updateMasterBar(barIndex = 0, isAnacrusis = it) }
                                                    barline?.let { editor.setBarline(it) }
                                                    syncFromEditor(true)
                                                },
                                                onBarWidthScale = { scale ->
                                                    editor.setBarWidthScale(scale)
                                                    syncFromEditor(true)
                                                },
                                                onClose = { showInspector = false },
                                                modifier = Modifier.width(270.dp).fillMaxHeight(),
                                            )
                                        }
                                    }

                                    // Bottom Dock (Global View / Fretboard / Tuner+Metronome)
                                    if (bottomDock != BottomDock.NONE) {
                                        DockHost(
                                            bottomDock = bottomDock,
                                            score = currentScore,
                                            activeTrack = activeTrack,
                                            cursor = editorCursor,
                                            mixState = mixState,
                                            selectedTrackIndex = selectedTrackIndex,
                                            activeBarIndex = activeBarIndex,
                                            activeBeatIndex = activeBeatIndex,
                                            loopStartBar = loopStartBar,
                                            loopEndBar = loopEndBar,
                                            currentBarIndex = currentBarIndex,
                                            selection = editorSelection,
                                            multiTrack = showAllTracks,
                                            hiddenTracks = hiddenTracks,
                                            onSelectTrack = ::selectTrack,
                                            onJumpToBar = ::jumpToTrackBar,
                                            onSelectBars = ::selectBars,
                                            onToggleMultiTrack = { showAllTracks = !showAllTracks },
                                            onToggleTrackVisible = ::toggleVisible,
                                            onMixChange = { updated ->
                                                mixState = updated
                                                player.setMixState(updated)
                                            },
                                            onFretClick = { str, fret ->
                                                if (isPlaying) stopPlayback()
                                                editor.setCursor(editorCursor.barIndex, editorCursor.beatIndex, str)
                                                editor.setFret(fret)
                                                syncFromEditor(true)
                                            },
                                            onMidiClick = { midi ->
                                                if (isPlaying) stopPlayback()
                                                editor.setMidiNoteOnCursor(midi)
                                                syncFromEditor(true)
                                            },
                                            onDrumClick = { midi ->
                                                if (isPlaying) stopPlayback()
                                                editor.toggleDrumOnCursor(midi)
                                                syncFromEditor(true)
                                            },
                                            onRequestMicPermission = onRequestMicPermission,
                                            onCloseDock = { bottomDock = BottomDock.NONE },
                                            modifier = Modifier.fillMaxWidth().heightIn(max = if (bottomDock == BottomDock.GLOBAL) trackBarMaxHeight else minOf(265.dp, workspaceHeight * 0.5f)),
                                        )
                                    }
                                }
                            } else {
                                // Compact phone/tablet layout: drawer panel cleanly stacked above TabView
                                Column(modifier = Modifier.fillMaxSize()) {
                                    when {
                                        bottomDock != BottomDock.NONE -> {
                                            DockHost(
                                                bottomDock = bottomDock,
                                                score = currentScore,
                                                activeTrack = activeTrack,
                                                cursor = editorCursor,
                                                mixState = mixState,
                                                selectedTrackIndex = selectedTrackIndex,
                                                activeBarIndex = activeBarIndex,
                                                activeBeatIndex = activeBeatIndex,
                                                loopStartBar = loopStartBar,
                                                loopEndBar = loopEndBar,
                                                currentBarIndex = currentBarIndex,
                                                selection = editorSelection,
                                                multiTrack = showAllTracks,
                                                hiddenTracks = hiddenTracks,
                                                onSelectTrack = ::selectTrack,
                                                onJumpToBar = ::jumpToTrackBar,
                                                onSelectBars = ::selectBars,
                                                onToggleMultiTrack = { showAllTracks = !showAllTracks },
                                                onToggleTrackVisible = ::toggleVisible,
                                                onMixChange = { updated ->
                                                    mixState = updated
                                                    player.setMixState(updated)
                                                },
                                                onFretClick = { str, fret ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.setCursor(editorCursor.barIndex, editorCursor.beatIndex, str)
                                                    editor.setFret(fret)
                                                    syncFromEditor(true)
                                                },
                                                onMidiClick = { midi ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.setMidiNoteOnCursor(midi)
                                                    syncFromEditor(true)
                                                },
                                                onDrumClick = { midi ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.toggleDrumOnCursor(midi)
                                                    syncFromEditor(true)
                                                },
                                                onRequestMicPermission = onRequestMicPermission,
                                                onCloseDock = { bottomDock = BottomDock.NONE },
                                                modifier = Modifier.fillMaxWidth().heightIn(
                                                    max = when {
                                                        showPalette -> this@BoxWithConstraints.maxHeight * 0.3f
                                                        bottomDock == BottomDock.GLOBAL -> trackBarMaxHeight
                                                        else -> 260.dp
                                                    },
                                                ),
                                            )
                                        }
                                        showInspector -> {
                                            InspectorPanel(
                                                score = currentScore,
                                                track = activeTrack,
                                                cursor = editorCursor,
                                                lightPaperTheme = lightPaperTheme,
                                                onTogglePaperTheme = { lightPaperTheme = !lightPaperTheme },
                                                onUpdateSong = { t, a, al, bpm ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.updateSongMetadata(title = t, artist = a, album = al, tempo = bpm)
                                                    syncFromEditor(true)
                                                },
                                                onUpdateMasterBar = { ts, ks, repS, repC, mk, clrMk ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.updateMasterBar(
                                                        timeSignature = ts,
                                                        keySignature = ks,
                                                        isRepeatStart = repS,
                                                        repeatCount = repC,
                                                        markerTitle = mk,
                                                        clearMarker = clrMk,
                                                    )
                                                    syncFromEditor(true)
                                                },
                                                onAddTrack = { nm, perc, strs, prog ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.addTrack(nm, perc, strs, prog)
                                                    syncFromEditor(true)
                                                },
                                                onDuplicateTrack = {
                                                    if (isPlaying) stopPlayback()
                                                    editor.duplicateCurrentTrack()
                                                    syncFromEditor(true)
                                                },
                                                onDeleteTrack = {
                                                    if (isPlaying) stopPlayback()
                                                    if (editor.deleteCurrentTrack()) syncFromEditor(true)
                                                },
                                                onUpdateFx = { fx ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.setCurrentTrackFx(fx)
                                                    syncFromEditor(true)
                                                },
                                                fxNote = player.trackFxLiveNote,
                                                onGrandStaff = { on ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.setCurrentTrackGrandStaff(on)
                                                    syncFromEditor(true)
                                                },
                                                onUpdateTrack = { nm, strs, capo, perc, prog ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.updateCurrentTrack(
                                                        name = nm,
                                                        strings = strs,
                                                        capo = capo,
                                                        isPercussion = perc,
                                                        midiProgram = prog,
                                                    )
                                                    syncFromEditor(true)
                                                },
                                                onTransposeTrack = { st ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.transposeTrack(st)
                                                    syncFromEditor(true)
                                                },
                                                onTransposeScore = { st ->
                                                    if (isPlaying) stopPlayback()
                                                    editor.transposeScore(st)
                                                    syncFromEditor(true)
                                                },
                                                onBarNotation = { freeTime, anacrusis, barline ->
                                                    if (isPlaying) stopPlayback()
                                                    freeTime?.let { editor.updateMasterBar(isFreeTime = it) }
                                                    anacrusis?.let { editor.updateMasterBar(barIndex = 0, isAnacrusis = it) }
                                                    barline?.let { editor.setBarline(it) }
                                                    syncFromEditor(true)
                                                },
                                                onBarWidthScale = { scale ->
                                                    editor.setBarWidthScale(scale)
                                                    syncFromEditor(true)
                                                },
                                                onClose = { showInspector = false },
                                                modifier = Modifier.fillMaxWidth().heightIn(max = if (showPalette) this@BoxWithConstraints.maxHeight * 0.3f else 280.dp),
                                            )
                                        }
                                    }

                                    TabView(
                                        score = currentScore,
                                        track = activeTrack,
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        activeBarIndex = activeBarIndex,
                                        activeBeatIndex = activeBeatIndex,
                                        showStandardNotation = showStandardNotation,
                                        editorCursor = if (showPalette) editorCursor else null,
                                        voiceIndex = editorCursor.voiceIndex,
                                        loopStartBar = loopStartBar,
                                        loopEndBar = loopEndBar,
                                        autoScroll = autoScroll,
                                        zoomScale = zoomScale,
                                        lightPaperTheme = lightPaperTheme,
                                        showAllTracks = showAllTracks,
                                        hiddenTracks = hiddenTracks,
                                        onTrackHit = { if (it != selectedTrackIndex) selectTrack(it) },
                                        showChordDiagrams = showChordDiagrams,
                                        selection = editorSelection,
                                        enableMultirests = enableMultirests,
                                        focusActiveTrack = focusActiveTrack,
                                        horizontalLayout = horizontalLayout,
                                        designMode = designMode,
                                        onBarWidthScale = { barIdx, scale ->
                                            if (isPlaying) stopPlayback()
                                            editor.setBarWidthScale(scale, barIdx..barIdx)
                                            syncFromEditor(true)
                                        },
                                        onRangeStart = { barIdx, beatIdx, str ->
                                            try { focusRequester.requestFocus() } catch (_: Throwable) {}
                                            // Range selection works without the palette: in compact layouts the palette covers the score.
                                            editor.setCursor(barIdx, beatIdx, str)
                                            syncFromEditor(false)
                                            fretBuffer.reset()
                                        },
                                        onRangeExtend = { barIdx, beatIdx ->
                                            editor.extendSelectionTo(barIdx, beatIdx)
                                            syncFromEditor(false)
                                        },

                                        onCellTap = { barIdx, beatIdx, str ->
                                            try { focusRequester.requestFocus() } catch (_: Throwable) {}
                                            if (showPalette) {
                                                editor.clearSelection()
                                                editor.setCursor(barIdx, beatIdx, str)
                                                editorCursor = editor.cursor
                                                editorSelection = null
                                                fretBuffer.reset()
                                            } else {
                                                ensureSequenceLoaded(currentScore)
                                                seekToBeat(barIdx, beatIdx)
                                                activeBarIndex = barIdx
                                                activeBeatIndex = beatIdx
                                                val tick = player.currentTick()
                                                currentPlayTick = tick
                                                if (isPlaying && backingPlayer.isLoaded) {
                                                    backingPlayer.playFromMs(ticksToMs(tick, currentScore.tempo, PPQ, currentTempoScale))
                                                }
                                            }
                                        },
                                    )
                                    if (showPalette) {
                                    EditingPalettePanel(
                                        editor = editor,
                                        cursor = editorCursor,
                                        currentBeat = activeBeat,
                                        currentNote = activeNote,
                                        copiedBeatAvailable = copiedBeat != null,
                                        copiedBarAvailable = copiedBar != null,
                                        onMutated = {
                                            if (isPlaying) stopPlayback()
                                            fretBuffer.reset()
                                            syncFromEditor(true)
                                        },
                                        onNavigated = {
                                            fretBuffer.reset()
                                            editorCursor = editor.cursor
                                            selectedTrackIndex = editor.cursor.trackIndex
                                        },
                                        onOpenChordDialog = { showChordDialog = true },
                                        onOpenBendEditor = { showBendCurveDialog = true },
                                        onCopyBeat = { copiedBeat = editor.copyCurrentBeat(); statusMessage = tr("Beat copied") },
                                        onPasteBeat = {
                                            copiedBeat?.let {
                                                if (isPlaying) stopPlayback()
                                                editor.pasteBeat(it)
                                                syncFromEditor(true)
                                            }
                                        },
                                        onCopyBar = { copiedBar = editor.copyCurrentBar(); statusMessage = tr("Bar copied") },
                                        onPasteBar = {
                                            copiedBar?.let {
                                                if (isPlaying) stopPlayback()
                                                editor.pasteBar(it)
                                                syncFromEditor(true)
                                            }
                                        },
                                        onClose = { showPalette = false },
                                        onOpenGraceDialog = { showGraceDialog = true },
                                        // Bounded bottom panel (own vertical scroll): score stays visible and tappable.
                                        modifier = Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.45f),
                                    )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (showChordDialog) {
                ChordLibraryDialog(
                    onSelectChord = { chordName ->
                        if (isPlaying) stopPlayback()
                        editor.setChordName(chordName)
                        syncFromEditor(true)
                        showChordDialog = false
                    },
                    onClearChord = {
                        if (isPlaying) stopPlayback()
                        editor.setChordName(null)
                        syncFromEditor(true)
                        showChordDialog = false
                    },
                    onDismiss = { showChordDialog = false },
                )
            }

            if (showBendCurveDialog && score != null) {
                val activeScore = score!!
                val noteBend = currentNoteAt(activeScore, editorCursor)?.effects?.bendPoints.orEmpty()
                BendCurveEditorDialog(
                    initialPoints = noteBend,
                    onApply = { points ->
                        if (isPlaying) stopPlayback()
                        editor.setNoteBendPoints(points)
                        syncFromEditor(true)
                        showBendCurveDialog = false
                    },
                    onDismiss = { showBendCurveDialog = false },
                )
            }

            if (showWhammyDialog && score != null) {
                val curBeat = currentBeatAt(score!!, editorCursor)
                WhammyBarEditorDialog(
                    initialPoints = curBeat?.effects?.tremoloBar.orEmpty(),
                    onApply = { points ->
                        if (isPlaying) stopPlayback()
                        editor.setBeatTremoloBar(points)
                        syncFromEditor(true)
                        showWhammyDialog = false
                    },
                    onDismiss = { showWhammyDialog = false },
                )
            }

            if (showAutomationDialog && score != null) {
                val curScore = score!!
                val curBeat = currentBeatAt(curScore, editorCursor)
                BeatAutomationDialog(
                    initial = curBeat?.automation,
                    currentScoreTempo = curScore.tempo,
                    onApply = { auto ->
                        if (isPlaying) stopPlayback()
                        editor.setBeatAutomation(auto)
                        syncFromEditor(true)
                        showAutomationDialog = false
                    },
                    onDismiss = { showAutomationDialog = false },
                )
            }

            if (showGraceDialog && score != null) {
                val curScore = score!!
                val activeTrk = curScore.tracks.getOrNull(editorCursor.trackIndex)
                val curNote = currentNoteAt(curScore, editorCursor)
                GraceNoteDialog(
                    initial = curNote?.effects?.graceNote,
                    maxFret = activeTrk?.fretCount ?: 24,
                    defaultFret = curNote?.fret ?: 0,
                    onApply = { grace ->
                        if (isPlaying) stopPlayback()
                        editor.setNoteGrace(grace)
                        syncFromEditor(true)
                        showGraceDialog = false
                    },
                    onDismiss = { showGraceDialog = false },
                )
            }

            if (showLyricsDialog && score != null) {
                val lyricTrack = score!!.tracks.getOrNull(editorCursor.trackIndex)
                if (lyricTrack != null) {
                    LyricsEditorDialog(
                        trackName = lyricTrack.name,
                        initial = lyricTrack.lyrics,
                        onApply = { lines ->
                            editor.setCurrentTrackLyrics(lines)
                            syncFromEditor(true)
                            showLyricsDialog = false
                        },
                        onDismiss = { showLyricsDialog = false },
                    )
                }
            }

            if (showSectionNavDialog && score != null) {
                val curScore = score!!
                SectionNavigatorDialog(
                    score = curScore,
                    currentBarIndex = editorCursor.barIndex,
                    onJumpToSection = { targetBar ->
                        jumpToBarAndSeek(targetBar)
                        showSectionNavDialog = false
                    },
                    onSaveSectionAtCurrentBar = { title ->
                        if (isPlaying) stopPlayback()
                        editor.updateMasterBar(
                            barIndex = editorCursor.barIndex,
                            markerTitle = title,
                            clearMarker = title.isNullOrBlank(),
                        )
                        syncFromEditor(true)
                    },
                    onDismiss = { showSectionNavDialog = false },
                )
            }

            if (showSoundFontDialog) {
                SoundFontGuideDialog(
                    loadedSoundFontName = soundFontLabel,
                    savedSoundFontPath = savedSf2Path,
                    onPickSoundFont = {
                        showSoundFontDialog = false
                        onRequestPickSoundFont?.invoke { path -> loadSoundFontPath(path) }
                    },
                    onResetSoundFont = {
                        savedSf2Path = null
                        soundFontLabel = null
                        onSoundFontPathChanged?.invoke(null)
                        statusMessage = tr("SoundFont reset (the default is used on next playback)")
                        showSoundFontDialog = false
                    },
                    onDismiss = { showSoundFontDialog = false },
                )
            }

            if (showCommandPalette) {
                val hasScoreLoaded = score != null
                val cmdActions = listOf(
                    CommandAction("file.new", tr("File"), tr("New tablature")) {
                        applyScoreToEditor(ScoreEditor.createBlankScore(), "nova_tab.gp")
                        showPalette = true
                    },
                    CommandAction("file.open", tr("File"), tr("Open score...")) { onRequestOpenFile(loadBytes) },
                    CommandAction("file.save", tr("File"), tr("Save .gp..."), enabled = hasScoreLoaded) { saveGpFile() },
                    CommandAction("export.mid", tr("Export"), tr("Export MIDI (.mid)..."), enabled = hasScoreLoaded) { exportMidiFile() },
                    CommandAction("export.xml", tr("Export"), tr("Export MusicXML (.musicxml)..."), enabled = hasScoreLoaded) { exportMusicXmlFile() },
                    CommandAction("export.pdf", tr("Export"), tr("Export Score PDF (.pdf)..."), enabled = hasScoreLoaded) { exportPdfFile() },
                    CommandAction("export.svg", tr("Export"), tr("Export Score SVG (.svg)..."), enabled = hasScoreLoaded) { exportSvgFile() },
                    CommandAction("export.png", tr("Export"), tr("Export Score PNG (.png)..."), enabled = hasScoreLoaded) { exportPngFile() },
                    CommandAction("export.txt", tr("Export"), tr("Export ASCII Tablature (.txt)..."), enabled = hasScoreLoaded) { exportAsciiFile() },
                    CommandAction("export.wav", tr("Export"), tr("Export WAV Audio (.wav)..."), enabled = hasScoreLoaded) { exportWavFile() },
                    CommandAction("file.print", tr("File"), tr("Print Score..."), "Ctrl+P", enabled = hasScoreLoaded && onRequestPrint != null) {
                        score?.let { s ->
                            onRequestPrint?.invoke(s, selectedTrackIndex, showStandardNotation) { msg ->
                                statusMessage = msg
                            }
                        }
                    },
                    CommandAction("edit.undo", tr("Edit"), tr("Undo"), "Ctrl+Z", enabled = editor.canUndo) {
                        if (editor.undo()) { if (isPlaying) stopPlayback(); syncFromEditor(true) }
                    },
                    CommandAction("edit.redo", tr("Edit"), tr("Redo"), "Ctrl+Y", enabled = editor.canRedo) {
                        if (editor.redo()) { if (isPlaying) stopPlayback(); syncFromEditor(true) }
                    },
                    CommandAction("play.toggle", tr("Sound"), if (isPlaying) tr("Pause") else tr("Start playback"), "Space", enabled = hasScoreLoaded) { togglePlayPause() },
                    CommandAction("play.stop", tr("Sound"), tr("Stop playback"), enabled = hasScoreLoaded) { stopPlayback() },
                    CommandAction("tools.barcheck", tr("Tools"), tr("Check bar durations"), "F4", enabled = hasScoreLoaded) { showBarCheckDialog = true },
                    CommandAction("tools.completerests", tr("Tools"), tr("Complete / reduce rests in bars"), enabled = hasScoreLoaded) {
                        if (isPlaying) stopPlayback()
                        editor.completeOrReduceBarsWithRests()
                        syncFromEditor(true)
                        statusMessage = tr("Rests adjusted in bars")
                    },
                    CommandAction("tools.arrangebars", tr("Tools"), tr("Rearrange bars"), enabled = hasScoreLoaded) {
                        if (isPlaying) stopPlayback()
                        editor.arrangeCurrentTrackBars()
                        syncFromEditor(true)
                        statusMessage = tr("Bars rearranged")
                    },
                    CommandAction("tools.scalefinder", tr("Tools"), tr("Scale Detector"), enabled = hasScoreLoaded) { showScaleFinderDialog = true },
                    CommandAction("tools.chords", tr("Tools"), tr("Chord Library..."), enabled = hasScoreLoaded) { showChordDialog = true },
                    CommandAction("fx.bend", tr("Effects"), tr("Bend Curve Editor..."), enabled = hasScoreLoaded) { showBendCurveDialog = true },
                    CommandAction("fx.whammy", tr("Effects"), tr("Whammy Bar Editor..."), enabled = hasScoreLoaded) { showWhammyDialog = true },
                    CommandAction("bar.automation", tr("Bar"), tr("Tempo / Volume / Pan Automation..."), enabled = hasScoreLoaded) { showAutomationDialog = true },
                    CommandAction("bar.sections", tr("Bar"), tr("Section Navigator..."), enabled = hasScoreLoaded) { showSectionNavDialog = true },
                    CommandAction("bar.prevsec", tr("Bar"), tr("Previous Section"), "Alt+Left", enabled = hasScoreLoaded) {
                        if (editor.jumpToPrevSection()) jumpToBarAndSeek(editor.cursor.barIndex)
                    },
                    CommandAction("bar.nextsec", tr("Bar"), tr("Next Section"), "Alt+Right", enabled = hasScoreLoaded) {
                        if (editor.jumpToNextSection()) jumpToBarAndSeek(editor.cursor.barIndex)
                    },
                    CommandAction("track.lyrics", tr("Track"), tr("Track Lyrics..."), "Ctrl+L", enabled = hasScoreLoaded) { showLyricsDialog = true },
                    CommandAction("track.grandstaff", tr("Track"), tr("Grand staff (piano)"), "", enabled = hasScoreLoaded) {
                        if (isPlaying) stopPlayback()
                        val on = editor.score.tracks.getOrNull(editor.cursor.trackIndex)?.grandStaff == true
                        editor.setCurrentTrackGrandStaff(!on)
                        syncFromEditor(true)
                    },
                    CommandAction("track.fingering", tr("Track"), tr("Optimize Fingering (track or selection)"), "", enabled = hasScoreLoaded) {
                        if (isPlaying) stopPlayback()
                        editor.optimizeFingering(selectionOnly = editorSelection != null)
                        syncFromEditor(true)
                        statusMessage = tr("Fingering optimized")
                    },
                    CommandAction("note.grace", tr("Note"), tr("Grace Note / Appoggiatura..."), "Ctrl+G", enabled = hasScoreLoaded) { showGraceDialog = true },
                    CommandAction("edit.cutsel", tr("Edit"), tr("Cut Beat Selection"), "Ctrl+X", enabled = editorSelection != null) {
                        if (isPlaying) stopPlayback()
                        copiedSelectionBeats = editor.cutSelection()
                        syncFromEditor(true)
                    },
                    CommandAction("note.shiftup", tr("Note"), tr("Move note to the string above (same pitch)"), "Alt+Up", enabled = hasScoreLoaded) {
                        if (isPlaying) stopPlayback()
                        if (editor.shiftNoteToAdjacentString(-1)) syncFromEditor(true)
                    },
                    CommandAction("note.shiftdown", tr("Note"), tr("Move note to the string below (same pitch)"), "Alt+Down", enabled = hasScoreLoaded) {
                        if (isPlaying) stopPlayback()
                        if (editor.shiftNoteToAdjacentString(1)) syncFromEditor(true)
                    },
                    CommandAction("track.up", tr("Track"), tr("Move track up"), enabled = hasScoreLoaded) {
                        if (isPlaying) stopPlayback()
                        if (editor.moveCurrentTrack(-1)) syncFromEditor(true)
                    },
                    CommandAction("track.down", tr("Track"), tr("Move track down"), enabled = hasScoreLoaded) {
                        if (isPlaying) stopPlayback()
                        if (editor.moveCurrentTrack(1)) syncFromEditor(true)
                    },
                    CommandAction("view.palette", tr("View"), tr("Toggle Side Palette"), "F2") { showPalette = !showPalette },
                    CommandAction("view.inspector", tr("View"), tr("Toggle Inspector"), "F5") { showInspector = !showInspector },
                    CommandAction("view.global", tr("View"), tr("Toggle Overview / Mixer"), "F8") {
                        bottomDock = if (bottomDock == BottomDock.GLOBAL) BottomDock.NONE else BottomDock.GLOBAL
                    },
                    CommandAction("view.fretboard", tr("View"), tr("Toggle Instrument Fretboard"), "F9") {
                        bottomDock = if (bottomDock == BottomDock.FRETBOARD) BottomDock.NONE else BottomDock.FRETBOARD
                    },
                    CommandAction("view.piano", tr("View"), tr("Toggle Piano Keyboard")) {
                        bottomDock = if (bottomDock == BottomDock.PIANO) BottomDock.NONE else BottomDock.PIANO
                    },
                    CommandAction("view.drums", tr("View"), tr("Toggle GM Drum Kit")) {
                        bottomDock = if (bottomDock == BottomDock.DRUMS) BottomDock.NONE else BottomDock.DRUMS
                    },
                    CommandAction("view.tuner", tr("View"), tr("Toggle Tuner & Metronome")) {
                        bottomDock = if (bottomDock == BottomDock.TOOLS) BottomDock.NONE else BottomDock.TOOLS
                    },
                    CommandAction("view.paper", tr("View"), tr("Toggle Light / Dark Paper")) {
                        lightPaperTheme = !lightPaperTheme
                        onLightPaperChanged?.invoke(lightPaperTheme)
                    },
                    CommandAction("view.multirest", tr("View"), tr("Toggle Multi-bar Rests (Grouped)")) { enableMultirests = !enableMultirests },
                    CommandAction("view.focus", tr("View"), tr("Toggle Active Track Highlight (Focus)")) { focusActiveTrack = !focusActiveTrack },
                    CommandAction("view.horizontal", tr("View"), tr("Toggle Continuous Horizontal Layout")) { horizontalLayout = !horizontalLayout },
                    CommandAction("view.design", tr("View"), tr("Adjust Bar Widths (drag handles)")) { designMode = !designMode },
                    CommandAction("view.fullscreen", tr("View"), tr("Toggle Fullscreen"), "F11", enabled = onToggleFullscreen != null) {
                        onToggleFullscreen?.invoke()
                    },
                    CommandAction("sound.sf2", tr("Sound"), tr("Configure SoundFont (.sf2)..."), enabled = onRequestPickSoundFont != null) {
                        showSoundFontDialog = true
                    },
                )
                CommandPaletteDialog(
                    actions = cmdActions,
                    onQuickChord = { chordName ->
                        if (score != null) {
                            if (isPlaying) stopPlayback()
                            editor.setChordName(chordName)
                            syncFromEditor(true)
                            statusMessage = tr("Chord applied: %1", chordName)
                        }
                    },
                    onJumpToBar = { barIdx ->
                        val s = score
                        if (s != null) {
                            val clamped = barIdx.coerceIn(0, max(0, s.masterBars.lastIndex))
                            editor.setCursor(clamped, 0, editorCursor.string)
                            editorCursor = editor.cursor
                            ensureSequenceLoaded(s)
                            player.seekTo(clamped, 0)
                            activeBarIndex = clamped
                            activeBeatIndex = 0
                            currentPlayTick = player.currentTick()
                        }
                    },
                    onDismiss = { showCommandPalette = false },
                )
            }

            if (showBarCheckDialog && score != null) {
                val curScore = score!!
                val issues = remember(curScore) { ScoreTools.checkBarDurations(curScore) }
                BarCheckDialog(
                    issues = issues,
                    onJumpToBar = { tIdx, bIdx ->
                        selectedTrackIndex = tIdx
                        editor.selectTrack(tIdx)
                        editor.setCursor(bIdx, 0, 1)
                        editorCursor = editor.cursor
                        ensureSequenceLoaded(curScore)
                        player.seekTo(bIdx, 0)
                        activeBarIndex = bIdx
                        activeBeatIndex = 0
                        currentPlayTick = player.currentTick()
                        showBarCheckDialog = false
                    },
                    onCompleteReduceRests = {
                        if (isPlaying) stopPlayback()
                        editor.completeOrReduceBarsWithRests(allTracks = true)
                        syncFromEditor(true)
                        statusMessage = tr("Rests adjusted in all tracks")
                    },
                    onArrangeBars = {
                        if (isPlaying) stopPlayback()
                        editor.arrangeCurrentTrackBars()
                        syncFromEditor(true)
                        statusMessage = tr("Track bars rearranged")
                    },
                    onDismiss = { showBarCheckDialog = false },
                )
            }

            if (showScaleFinderDialog && score != null) {
                val curScore = score!!
                val matches = remember(curScore, selectedTrackIndex) {
                    ScoreTools.findMatchingScales(curScore, selectedTrackIndex)
                }
                ScaleFinderDialog(
                    matches = matches,
                    onDismiss = { showScaleFinderDialog = false },
                )
            }
        }
    }
}

/** Where each track of [new] was in [old], null for an added one. An edited track stays put. */
private fun trackSources(old: List<Track>, new: List<Track>): List<Int?> = new.mapIndexed { i, track ->
    i.takeIf { old.getOrNull(i)?.bars === track.bars }
        ?: old.indexOfFirst { it.bars === track.bars }.takeIf { it >= 0 }
        ?: i.takeIf { old.size == new.size }
}

@Composable
private fun DockHost(
    bottomDock: BottomDock,
    score: Score,
    activeTrack: Track,
    cursor: ScoreCursor,
    mixState: TrackMixState,
    selectedTrackIndex: Int,
    activeBarIndex: Int?,
    activeBeatIndex: Int?,
    loopStartBar: Int?,
    loopEndBar: Int?,
    currentBarIndex: Int,
    selection: BeatSelection?,
    multiTrack: Boolean,
    hiddenTracks: Set<Int>,
    onSelectTrack: (Int) -> Unit,
    onJumpToBar: (trackIndex: Int, barIndex: Int) -> Unit,
    onSelectBars: (trackIndex: Int, fromBar: Int, toBar: Int) -> Unit,
    onToggleMultiTrack: () -> Unit,
    onToggleTrackVisible: (Int) -> Unit,
    onMixChange: (TrackMixState) -> Unit,
    onFretClick: (string: Int, fret: Int) -> Unit,
    onMidiClick: (midi: Int) -> Unit,
    onDrumClick: (midi: Int) -> Unit,
    onRequestMicPermission: ((Boolean) -> Unit) -> Unit,
    onCloseDock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val beatBar = activeBarIndex ?: cursor.barIndex
    val beatIdx = activeBeatIndex ?: cursor.beatIndex
    val activeNotes = activeTrack.bars.getOrNull(beatBar)
        ?.voices?.getOrNull(if (activeBeatIndex != null) 0 else cursor.voiceIndex) // playback counts the beats of voice 1
        ?.beats?.getOrNull(beatIdx)
        ?.notes.orEmpty()

    when (bottomDock) {
        BottomDock.GLOBAL -> GlobalViewPanel(
            score = score,
            mixState = mixState,
            selectedTrackIndex = selectedTrackIndex,
            currentBarIndex = currentBarIndex,
            loopStartBar = loopStartBar,
            loopEndBar = loopEndBar,
            onSelectTrack = onSelectTrack,
            onJumpToBar = onJumpToBar,
            onSelectBars = onSelectBars,
            selection = selection,
            multiTrack = multiTrack,
            hiddenTracks = hiddenTracks,
            onToggleMultiTrack = onToggleMultiTrack,
            onToggleTrackVisible = onToggleTrackVisible,
            onMixChange = onMixChange,
            onClose = onCloseDock,
            modifier = modifier,
        )
        BottomDock.FRETBOARD -> FretboardPanel(
            track = activeTrack,
            activeNotes = activeNotes,
            onFretClick = onFretClick,
            onClose = onCloseDock,
            modifier = modifier,
        )
        BottomDock.PIANO -> {
            val activePitches = activeNotes.mapNotNull { n ->
                activeTrack.strings.getOrNull(n.string - 1)?.let { it + activeTrack.capo + n.fret }
            }.toSet()
            PianoKeyboardPanel(
                activeMidiPitches = activePitches,
                onKeyClick = onMidiClick,
                onClose = onCloseDock,
                modifier = modifier,
            )
        }
        BottomDock.DRUMS -> {
            val activeDrums = if (activeTrack.isPercussion) {
                activeNotes.map { it.fret }.toSet()
            } else {
                emptySet()
            }
            DrumKitPanel(
                activeDrumMidis = activeDrums,
                onPadClick = onDrumClick,
                onClose = onCloseDock,
                modifier = modifier,
            )
        }
        BottomDock.TOOLS -> {
            val initBeats = score.masterBars.firstOrNull()?.timeSignature?.numerator ?: 4
            ToolsPanel(
                initialBpm = score.tempo,
                initialBeatsPerBar = initBeats,
                onRequestMicPermission = onRequestMicPermission,
                onClose = onCloseDock,
                modifier = modifier,
            )
        }
        BottomDock.NONE -> Unit
    }
}

@Composable
private fun TopMenuBar(
    openMenu: TopMenu?,
    onOpenMenu: (TopMenu?) -> Unit,
    hasScore: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    hasSelection: Boolean,
    hasCopiedBeat: Boolean,
    hasCopiedBar: Boolean,
    hasSoundFontPicker: Boolean,
    hasBackingTrackPicker: Boolean,
    hasPrintHandler: Boolean,
    hasFullscreenToggle: Boolean,
    recentFiles: List<RecentFileEntry>,
    backingTrackName: String?,
    backingVolume: Float,
    backingOffsetMs: Long,
    showPalette: Boolean,
    showInspector: Boolean,
    bottomDock: BottomDock,
    showStandardNotation: Boolean,
    showAllTracks: Boolean,
    showChordDiagrams: Boolean,
    lightPaperTheme: Boolean,
    enableMultirests: Boolean,
    focusActiveTrack: Boolean,
    horizontalLayout: Boolean,
    isFullscreen: Boolean,
    currentDirections: Set<BarDirection>,
    countInEnabled: Boolean,
    playbackMetronome: Boolean,
    speedTrainerEnabled: Boolean,
    onNewTab: () -> Unit,
    onOpenFile: () -> Unit,
    onOpenRecentFile: (RecentFileEntry) -> Unit,
    onClearRecentFiles: () -> Unit,
    onSaveGp: () -> Unit,
    onExportMidi: () -> Unit,
    onExportMusicXml: () -> Unit,
    onExportPdf: () -> Unit,
    onExportSvg: () -> Unit,
    onExportWav: () -> Unit,
    onExportPng: () -> Unit,
    onExportAscii: () -> Unit,
    onPrint: () -> Unit,
    onOpenSoundFontGuide: () -> Unit,
    onPickBackingTrack: () -> Unit,
    onAdjustBackingVolume: (Float) -> Unit,
    onAdjustBackingOffset: (Long) -> Unit,
    onClearBackingTrack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onCopyBeat: () -> Unit,
    onCutSelection: () -> Unit,
    onPasteBeat: () -> Unit,
    onDeleteSelection: () -> Unit,
    onTransposeSelection: (Int) -> Unit,
    onCopyBar: () -> Unit,
    onPasteBar: () -> Unit,
    onAddTrack: () -> Unit,
    onDuplicateTrack: () -> Unit,
    onDeleteTrack: () -> Unit,
    onMoveTrack: (Int) -> Unit,
    onInsertBar: () -> Unit,
    onAppendBar: () -> Unit,
    onDeleteBar: () -> Unit,
    onShiftString: (Int) -> Unit,
    onSetDuration: (Duration) -> Unit,
    onToggleRest: () -> Unit,
    onToggleDot: () -> Unit,
    onToggleDoubleDot: () -> Unit,
    onCycleAccidental: () -> Unit,
    onToggleTriplet: () -> Unit,
    onSetTuplet: (Tuplet?) -> Unit,
    onOpenGraceDialog: () -> Unit,
    onOpenSectionNavigator: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOptimizeFingering: () -> Unit,
    onPrevSection: () -> Unit,
    onNextSection: () -> Unit,
    onToggleTie: () -> Unit,
    onToggleDead: () -> Unit,
    onToggleGhost: () -> Unit,
    onTogglePalmMute: () -> Unit,
    onToggleLetRing: () -> Unit,
    onToggleVibrato: () -> Unit,
    onToggleHopo: () -> Unit,
    onBendPreset: (BendPreset) -> Unit,
    onOpenBendEditor: () -> Unit,
    onOpenWhammyEditor: () -> Unit,
    onOpenAutomationDialog: () -> Unit,
    onToggleDirection: (BarDirection) -> Unit,
    onHarmonic: (HarmonicType?) -> Unit,
    onToggleCountIn: () -> Unit,
    onToggleClick: () -> Unit,
    onToggleSpeedTrainer: () -> Unit,
    onOpenCommandPalette: () -> Unit,
    onOpenBarCheck: () -> Unit,
    onCompleteReduceRests: () -> Unit,
    onArrangeBars: () -> Unit,
    onOpenScaleFinder: () -> Unit,
    onOpenChords: () -> Unit,
    onTransposeTrack: (Int) -> Unit,
    onTransposeScore: (Int) -> Unit,
    onTogglePalette: () -> Unit,
    onToggleInspector: () -> Unit,
    onToggleDock: (BottomDock) -> Unit,
    onToggleNotation: () -> Unit,
    onToggleAllTracks: () -> Unit,
    onToggleChordDiagrams: () -> Unit,
    onTogglePaperTheme: () -> Unit,
    onToggleMultirests: () -> Unit,
    onToggleFocusTrack: () -> Unit,
    onToggleHorizontalLayout: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onZoomChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF141820))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = "GuitarCraft",
            color = Color(0xFFE8A23A),
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 6.dp),
        )

        MenuChip(tr("File"), TopMenu.FILE, openMenu, onOpenMenu) {
            MenuItem(tr("New tablature")) { onOpenMenu(null); onNewTab() }
            MenuItem(tr("Open (.gp*, .musicxml, .mxl, .json)...")) { onOpenMenu(null); onOpenFile() }
            if (recentFiles.isNotEmpty()) {
                HorizontalDivider()
                recentFiles.take(8).forEach { entry ->
                    MenuItem(tr("Recent: %1", entry.name)) { onOpenMenu(null); onOpenRecentFile(entry) }
                }
                MenuItem(tr("Clear recent")) { onOpenMenu(null); onClearRecentFiles() }
            }
            HorizontalDivider()
            MenuItem(tr("Save .gp..."), enabled = hasScore) { onOpenMenu(null); onSaveGp() }
            MenuItem(tr("Export MIDI (.mid)..."), enabled = hasScore) { onOpenMenu(null); onExportMidi() }
            MenuItem(tr("Export MusicXML (.musicxml)..."), enabled = hasScore) { onOpenMenu(null); onExportMusicXml() }
            MenuItem(tr("Export PDF (.pdf)..."), enabled = hasScore) { onOpenMenu(null); onExportPdf() }
            MenuItem(tr("Export SVG (.svg)..."), enabled = hasScore) { onOpenMenu(null); onExportSvg() }
            MenuItem(tr("Export PNG Image (.png)..."), enabled = hasScore) { onOpenMenu(null); onExportPng() }
            MenuItem(tr("Export ASCII Tab (.txt)..."), enabled = hasScore) { onOpenMenu(null); onExportAscii() }
            MenuItem(tr("Export WAV Audio (.wav)..."), enabled = hasScore) { onOpenMenu(null); onExportWav() }
            if (hasPrintHandler) {
                HorizontalDivider()
                MenuItem(tr("Print (Ctrl+P)..."), enabled = hasScore) { onOpenMenu(null); onPrint() }
            }
        }

        MenuChip(tr("Edit"), TopMenu.EDIT, openMenu, onOpenMenu) {
            MenuItem(tr("Undo (Ctrl+Z)"), enabled = canUndo) { onOpenMenu(null); onUndo() }
            MenuItem(tr("Redo (Ctrl+Y)"), enabled = canRedo) { onOpenMenu(null); onRedo() }
            HorizontalDivider()
            MenuItem(if (hasSelection) tr("Copy Selection (Ctrl+C)") else tr("Copy Beat (Ctrl+C)"), enabled = hasScore) {
                onOpenMenu(null); onCopyBeat()
            }
            MenuItem(tr("Cut Selection (Ctrl+X)"), enabled = hasScore && hasSelection) { onOpenMenu(null); onCutSelection() }
            MenuItem(tr("Paste (Ctrl+V)"), enabled = hasScore && hasCopiedBeat) { onOpenMenu(null); onPasteBeat() }
            MenuItem(tr("Delete Selection (Del)"), enabled = hasScore && hasSelection) { onOpenMenu(null); onDeleteSelection() }
            MenuItem(tr("Transpose Selection +1"), enabled = hasScore && hasSelection) { onOpenMenu(null); onTransposeSelection(1) }
            MenuItem(tr("Transpose Selection -1"), enabled = hasScore && hasSelection) { onOpenMenu(null); onTransposeSelection(-1) }
            HorizontalDivider()
            MenuItem(tr("Copy Bar (Ctrl+Shift+C)"), enabled = hasScore) { onOpenMenu(null); onCopyBar() }
            MenuItem(tr("Paste Bar (Ctrl+Shift+V)"), enabled = hasScore && hasCopiedBar) { onOpenMenu(null); onPasteBar() }
        }

        MenuChip(tr("Track"), TopMenu.TRACK, openMenu, onOpenMenu) {
            MenuItem(tr("New Track"), enabled = hasScore) { onOpenMenu(null); onAddTrack() }
            MenuItem(tr("Duplicate Track"), enabled = hasScore) { onOpenMenu(null); onDuplicateTrack() }
            MenuItem(tr("Delete Track"), enabled = hasScore) { onOpenMenu(null); onDeleteTrack() }
            HorizontalDivider()
            MenuItem(tr("Move Track Up"), enabled = hasScore) { onOpenMenu(null); onMoveTrack(-1) }
            MenuItem(tr("Move Track Down"), enabled = hasScore) { onOpenMenu(null); onMoveTrack(1) }
            MenuItem(tr("Lyrics... (Ctrl+L)"), enabled = hasScore) { onOpenMenu(null); onOpenLyrics() }
            MenuItem(tr("Optimize Fingering"), enabled = hasScore) { onOpenMenu(null); onOptimizeFingering() }
            HorizontalDivider()
            MenuItem(tr("Track Properties (Inspector F5)")) { onOpenMenu(null); if (!showInspector) onToggleInspector() }
        }

        MenuChip(tr("Bar"), TopMenu.BAR, openMenu, onOpenMenu) {
            MenuItem(tr("Insert Bar Here"), enabled = hasScore) { onOpenMenu(null); onInsertBar() }
            MenuItem(tr("Add Bar at End"), enabled = hasScore) { onOpenMenu(null); onAppendBar() }
            MenuItem(tr("Delete Bar"), enabled = hasScore) { onOpenMenu(null); onDeleteBar() }
            HorizontalDivider()
            MenuItem(tr("Tempo / Vol / Pan Automation..."), enabled = hasScore) { onOpenMenu(null); onOpenAutomationDialog() }
            MenuItem(tr("Section Navigator..."), enabled = hasScore) { onOpenMenu(null); onOpenSectionNavigator() }
            MenuItem(tr("Previous Section (Alt+←)"), enabled = hasScore) { onOpenMenu(null); onPrevSection() }
            MenuItem(tr("Next Section (Alt+→)"), enabled = hasScore) { onOpenMenu(null); onNextSection() }
            HorizontalDivider()
            BarDirection.entries.forEach { dir ->
                val checked = dir in currentDirections
                MenuItem(if (checked) "✓ " + tr("Direction: %1", dir.label) else tr("Direction: %1", dir.label), enabled = hasScore) {
                    onOpenMenu(null); onToggleDirection(dir)
                }
            }
            HorizontalDivider()
            MenuItem(tr("Time Signature / Repeats / Marker (Inspector)")) { onOpenMenu(null); if (!showInspector) onToggleInspector() }
        }

        MenuChip(tr("Note"), TopMenu.NOTE, openMenu, onOpenMenu) {
            MenuItem(tr("Whole Note (1/1)"), enabled = hasScore) { onOpenMenu(null); onSetDuration(Duration.WHOLE) }
            MenuItem(tr("Half Note (1/2)"), enabled = hasScore) { onOpenMenu(null); onSetDuration(Duration.HALF) }
            MenuItem(tr("Quarter Note (1/4)"), enabled = hasScore) { onOpenMenu(null); onSetDuration(Duration.QUARTER) }
            MenuItem(tr("Eighth Note (1/8)"), enabled = hasScore) { onOpenMenu(null); onSetDuration(Duration.EIGHTH) }
            MenuItem(tr("Sixteenth Note (1/16)"), enabled = hasScore) { onOpenMenu(null); onSetDuration(Duration.SIXTEENTH) }
            HorizontalDivider()
            MenuItem(tr("Dot (.)"), enabled = hasScore) { onOpenMenu(null); onToggleDot() }
            MenuItem(tr("Double Dot (,)"), enabled = hasScore) { onOpenMenu(null); onToggleDoubleDot() }
            MenuItem(tr("Forced Accidental (A)"), enabled = hasScore) { onOpenMenu(null); onCycleAccidental() }
            MenuItem(tr("Triplet"), enabled = hasScore) { onOpenMenu(null); onToggleTriplet() }
            MenuItem(tr("Tuplet 3:2"), enabled = hasScore) { onOpenMenu(null); onSetTuplet(Tuplet(3, 2)) }
            MenuItem(tr("Tuplet 5:4"), enabled = hasScore) { onOpenMenu(null); onSetTuplet(Tuplet(5, 4)) }
            MenuItem(tr("Tuplet 6:4"), enabled = hasScore) { onOpenMenu(null); onSetTuplet(Tuplet(6, 4)) }
            MenuItem(tr("Tuplet 7:4"), enabled = hasScore) { onOpenMenu(null); onSetTuplet(Tuplet(7, 4)) }
            MenuItem(tr("Tuplet 9:8"), enabled = hasScore) { onOpenMenu(null); onSetTuplet(Tuplet(9, 8)) }
            MenuItem(tr("Remove Tuplet"), enabled = hasScore) { onOpenMenu(null); onSetTuplet(null) }
            MenuItem(tr("Grace Note (Ctrl+G)..."), enabled = hasScore) { onOpenMenu(null); onOpenGraceDialog() }
            MenuItem(tr("Rest"), enabled = hasScore) { onOpenMenu(null); onToggleRest() }
            HorizontalDivider()
            MenuItem(tr("String Up (same pitch · Alt+↑)"), enabled = hasScore) { onOpenMenu(null); onShiftString(-1) }
            MenuItem(tr("String Down (same pitch · Alt+↓)"), enabled = hasScore) { onOpenMenu(null); onShiftString(1) }
        }

        MenuChip(tr("Effects"), TopMenu.EFFECTS, openMenu, onOpenMenu) {
            MenuItem(tr("Tie"), enabled = hasScore) { onOpenMenu(null); onToggleTie() }
            MenuItem(tr("Dead Note (X)"), enabled = hasScore) { onOpenMenu(null); onToggleDead() }
            MenuItem(tr("Ghost Note"), enabled = hasScore) { onOpenMenu(null); onToggleGhost() }
            MenuItem(tr("Palm Mute"), enabled = hasScore) { onOpenMenu(null); onTogglePalmMute() }
            MenuItem(tr("Let Ring"), enabled = hasScore) { onOpenMenu(null); onToggleLetRing() }
            MenuItem(tr("Vibrato"), enabled = hasScore) { onOpenMenu(null); onToggleVibrato() }
            MenuItem(tr("Hammer-On / Pull-Off"), enabled = hasScore) { onOpenMenu(null); onToggleHopo() }
            HorizontalDivider()
            MenuItem(tr("Bend 1/2 Tone"), enabled = hasScore) { onOpenMenu(null); onBendPreset(BendPreset.HALF) }
            MenuItem(tr("Bend 1 Tone"), enabled = hasScore) { onOpenMenu(null); onBendPreset(BendPreset.FULL) }
            MenuItem(tr("Bend & Release"), enabled = hasScore) { onOpenMenu(null); onBendPreset(BendPreset.FULL_RELEASE) }
            MenuItem(tr("Bend Curve Editor..."), enabled = hasScore) { onOpenMenu(null); onOpenBendEditor() }
            MenuItem(tr("Whammy / Tremolo Bar Editor..."), enabled = hasScore) { onOpenMenu(null); onOpenWhammyEditor() }
            MenuItem(tr("Remove Bend"), enabled = hasScore) { onOpenMenu(null); onBendPreset(BendPreset.NONE) }
            HorizontalDivider()
            MenuItem(tr("Natural Harmonic"), enabled = hasScore) { onOpenMenu(null); onHarmonic(HarmonicType.NATURAL) }
            MenuItem(tr("Pinch Harmonic"), enabled = hasScore) { onOpenMenu(null); onHarmonic(HarmonicType.PINCH) }
            MenuItem(tr("Remove Harmonic"), enabled = hasScore) { onOpenMenu(null); onHarmonic(null) }
        }

        MenuChip(tr("Sound"), TopMenu.SOUND, openMenu, onOpenMenu) {
            MenuItem(if (countInEnabled) "✓ " + tr("Count-in (1-2-3-4)") else tr("Count-in (1-2-3-4)")) { onOpenMenu(null); onToggleCountIn() }
            MenuItem(if (playbackMetronome) "✓ " + tr("Metronome During Playback") else tr("Metronome During Playback")) { onOpenMenu(null); onToggleClick() }
            MenuItem(if (speedTrainerEnabled) "✓ " + tr("Practice Ramp (60→100%)") else tr("Practice Ramp (60→100%)")) { onOpenMenu(null); onToggleSpeedTrainer() }
            if (hasSoundFontPicker) {
                HorizontalDivider()
                MenuItem(tr("Configure SoundFont (.sf2)...")) { onOpenMenu(null); onOpenSoundFontGuide() }
            }
            if (hasBackingTrackPicker) {
                HorizontalDivider()
                MenuItem(tr("Load Backing Track (WAV/MP3)...")) { onOpenMenu(null); onPickBackingTrack() }
                if (backingTrackName != null) {
                    MenuItem("Backing +10% Vol (${(backingVolume * 100).roundToInt()}%)") {
                        onOpenMenu(null); onAdjustBackingVolume(0.1f)
                    }
                    MenuItem("Backing -10% Vol (${(backingVolume * 100).roundToInt()}%)") {
                        onOpenMenu(null); onAdjustBackingVolume(-0.1f)
                    }
                    MenuItem("Sync Backing +50ms (${backingOffsetMs}ms)") {
                        onOpenMenu(null); onAdjustBackingOffset(50L)
                    }
                    MenuItem("Sync Backing -50ms (${backingOffsetMs}ms)") {
                        onOpenMenu(null); onAdjustBackingOffset(-50L)
                    }
                    MenuItem(tr("Remove Backing Track (%1)", backingTrackName)) {
                        onOpenMenu(null); onClearBackingTrack()
                    }
                }
            }
            HorizontalDivider()
            MenuItem(tr("Tracks (F8)")) { onOpenMenu(null); onToggleDock(BottomDock.GLOBAL) }
        }

        MenuChip(tr("Tools"), TopMenu.TOOLS, openMenu, onOpenMenu) {
            MenuItem(tr("Command Palette (Ctrl+E)...")) { onOpenMenu(null); onOpenCommandPalette() }
            HorizontalDivider()
            MenuItem(tr("Check Bar Durations (F4)..."), enabled = hasScore) { onOpenMenu(null); onOpenBarCheck() }
            MenuItem(tr("Complete / Reduce Rests"), enabled = hasScore) { onOpenMenu(null); onCompleteReduceRests() }
            MenuItem(tr("Rearrange Bars"), enabled = hasScore) { onOpenMenu(null); onArrangeBars() }
            HorizontalDivider()
            MenuItem(tr("Chord Library..."), enabled = hasScore) { onOpenMenu(null); onOpenChords() }
            MenuItem(tr("Scale Detector..."), enabled = hasScore) { onOpenMenu(null); onOpenScaleFinder() }
            MenuItem(tr("Fretboard & Scales (F9)")) { onOpenMenu(null); onToggleDock(BottomDock.FRETBOARD) }
            MenuItem(tr("Piano Keyboard")) { onOpenMenu(null); onToggleDock(BottomDock.PIANO) }
            MenuItem(tr("Drum Kit")) { onOpenMenu(null); onToggleDock(BottomDock.DRUMS) }
            MenuItem(tr("Tuner & Metronome")) { onOpenMenu(null); onToggleDock(BottomDock.TOOLS) }
            HorizontalDivider()
            MenuItem(tr("Transpose Track +1 Semitone"), enabled = hasScore) { onOpenMenu(null); onTransposeTrack(1) }
            MenuItem(tr("Transpose Track -1 Semitone"), enabled = hasScore) { onOpenMenu(null); onTransposeTrack(-1) }
            MenuItem(tr("Transpose Song +1 Semitone"), enabled = hasScore) { onOpenMenu(null); onTransposeScore(1) }
            MenuItem(tr("Transpose Song -1 Semitone"), enabled = hasScore) { onOpenMenu(null); onTransposeScore(-1) }
        }

        MenuChip(tr("View"), TopMenu.VIEW, openMenu, onOpenMenu) {
            MenuItem(if (showPalette) "✓ " + tr("Side Palette (F2)") else tr("Side Palette (F2)")) { onOpenMenu(null); onTogglePalette() }
            MenuItem(if (showInspector) "✓ " + tr("Inspector (F5)") else tr("Inspector (F5)")) { onOpenMenu(null); onToggleInspector() }
            MenuItem(if (bottomDock == BottomDock.GLOBAL) "✓ " + tr("Tracks (F8)") else tr("Tracks (F8)")) { onOpenMenu(null); onToggleDock(BottomDock.GLOBAL) }
            MenuItem(if (bottomDock == BottomDock.FRETBOARD) "✓ " + tr("Instrument Fretboard (F9)") else tr("Instrument Fretboard (F9)")) { onOpenMenu(null); onToggleDock(BottomDock.FRETBOARD) }
            MenuItem(if (bottomDock == BottomDock.PIANO) "✓ " + tr("Piano Keyboard") else tr("Piano Keyboard")) { onOpenMenu(null); onToggleDock(BottomDock.PIANO) }
            MenuItem(if (bottomDock == BottomDock.DRUMS) "✓ " + tr("Drum Kit") else tr("Drum Kit")) { onOpenMenu(null); onToggleDock(BottomDock.DRUMS) }
            HorizontalDivider()
            MenuItem(if (showStandardNotation) "✓ " + tr("Standard Notation") else tr("Standard Notation")) { onOpenMenu(null); onToggleNotation() }
            MenuItem(if (showAllTracks) "✓ " + tr("Multitrack View (Score)") else tr("Multitrack View (Score)")) { onOpenMenu(null); onToggleAllTracks() }
            MenuItem(if (focusActiveTrack) "✓ " + tr("Highlight Active Track (Focus)") else tr("Highlight Active Track (Focus)")) { onOpenMenu(null); onToggleFocusTrack() }
            MenuItem(if (enableMultirests) "✓ " + tr("Multi-bar Rests (Grouped)") else tr("Multi-bar Rests (Grouped)")) { onOpenMenu(null); onToggleMultirests() }
            MenuItem(if (horizontalLayout) "✓ " + tr("Horizontal Layout (Continuous)") else tr("Horizontal Layout (Continuous)")) { onOpenMenu(null); onToggleHorizontalLayout() }
            MenuItem(if (showChordDiagrams) "✓ " + tr("Chord Diagrams") else tr("Chord Diagrams")) { onOpenMenu(null); onToggleChordDiagrams() }
            MenuItem(if (lightPaperTheme) "✓ " + tr("Light Paper") else tr("Light Paper")) { onOpenMenu(null); onTogglePaperTheme() }
            if (hasFullscreenToggle) {
                MenuItem(if (isFullscreen) "✓ " + tr("Fullscreen (F11)") else tr("Fullscreen (F11)")) { onOpenMenu(null); onToggleFullscreen() }
            }
            HorizontalDivider()
            // Language names stay in their own language so they can be found from either UI language.
            for ((code, label) in listOf(null to tr("Language: Automatic (system)"), "pt" to "Idioma: Português", "en" to "Language: English")) {
                MenuItem(if (I18n.language == code) "✓ $label" else label) {
                    onOpenMenu(null)
                    I18n.language = code
                    AppPreferences.setLanguage(code)
                }
            }
            HorizontalDivider()
            MenuItem(tr("Zoom +10%")) { onOpenMenu(null); onZoomChange(0.1f) }
            MenuItem(tr("Zoom -10%")) { onOpenMenu(null); onZoomChange(-0.1f) }
        }
    }
}

@Composable
private fun MenuChip(
    label: String,
    menu: TopMenu,
    openMenu: TopMenu?,
    onOpenMenu: (TopMenu?) -> Unit,
    content: @Composable () -> Unit,
) {
    Box {
        Text(
            text = label,
            color = if (openMenu == menu) Color(0xFF60A5FA) else Color(0xFFE5E7EB),
            fontSize = 12.sp,
            modifier = Modifier
                .clickable { onOpenMenu(if (openMenu == menu) null else menu) }
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        DropdownMenu(
            expanded = openMenu == menu,
            onDismissRequest = { onOpenMenu(null) },
        ) {
            content()
        }
    }
}

@Composable
private fun MenuItem(
    text: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(text, fontSize = 12.sp) },
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun trackChipRow(chips: (@Composable () -> Unit)?) {
    if (chips == null) return
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { chips() }
}

@Composable
private fun TransportAndLcdBar(
    score: Score,
    loadedName: String,
    statusMessage: String?,
    soundFontLabel: String?,
    isPlaying: Boolean,
    activeBarIndex: Int,
    currentTick: Long,
    totalTicks: Long,
    tempoScale: Float,
    countInEnabled: Boolean,
    playbackMetronome: Boolean,
    speedTrainerEnabled: Boolean,
    loopStartBar: Int?,
    loopEndBar: Int?,
    zoomScale: Float,
    lightPaperTheme: Boolean,
    showAllTracks: Boolean,
    enableMultirests: Boolean,
    focusActiveTrack: Boolean,
    horizontalLayout: Boolean,
    designMode: Boolean,
    showPalette: Boolean,
    showInspector: Boolean,
    bottomDock: BottomDock,
    onTogglePlay: () -> Unit,
    onStop: () -> Unit,
    onToggleCountIn: () -> Unit,
    onToggleClick: () -> Unit,
    onToggleSpeedTrainer: () -> Unit,
    onCycleSpeed: () -> Unit,
    onSetLoopA: () -> Unit,
    onSetLoopB: () -> Unit,
    onClearLoop: () -> Unit,
    onSeekTick: (Long) -> Unit,
    onZoomDelta: (Float) -> Unit,
    onTogglePaper: () -> Unit,
    onToggleAllTracks: () -> Unit,
    onToggleMultirests: () -> Unit,
    onToggleFocusTrack: () -> Unit,
    onToggleHorizontalLayout: () -> Unit,
    onToggleDesign: () -> Unit,
    onTogglePalette: () -> Unit,
    onToggleInspector: () -> Unit,
    onToggleDock: (BottomDock) -> Unit,
    onOpenCommandPalette: () -> Unit,
    trackChips: (@Composable () -> Unit)? = null,
) {
    val curTime = formatPlaybackTime(ticksToMs(currentTick, score.tempo, PPQ, tempoScale))
    val totalTime = formatPlaybackTime(ticksToMs(totalTicks, score.tempo, PPQ, tempoScale))
    val activeTs = score.masterBars.getOrNull(activeBarIndex)?.timeSignature
        ?: score.masterBars.firstOrNull()?.timeSignature
    val tsText = if (score.masterBars.getOrNull(activeBarIndex)?.isFreeTime == true) tr("free")
        else activeTs?.let { "${it.numerator}/${it.denominator}" } ?: "4/4"
    val effBpm = (score.tempo * tempoScale).roundToInt()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1B2028))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        val isCompact = maxWidth < 860.dp
        // Short windows (phone landscape): transport, track chips and view toggles share one scrolling row.
        val isShort = maxHeight < 520.dp

        @Composable
        fun transportButtons(scroll: Boolean = true) {
            Row(
                modifier = if (scroll) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Button(
                    onClick = onTogglePlay,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = if (isPlaying) StudioIcons.Pause else StudioIcons.Play,
                        contentDescription = if (isPlaying) tr("Pause") else tr("Play"),
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (isPlaying) tr("Pause") else tr("Play"), fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onStop,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = StudioIcons.Stop,
                        contentDescription = "Stop",
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(3.dp))
                    Text("Stop", fontSize = 12.sp)
                }
                FilterChip(
                    selected = countInEnabled,
                    onClick = onToggleCountIn,
                    leadingIcon = { Icon(StudioIcons.Timer, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("1234", fontSize = 11.sp) },
                )
                FilterChip(
                    selected = playbackMetronome,
                    onClick = onToggleClick,
                    leadingIcon = { Icon(StudioIcons.Metronome, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text(tr("Click"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = speedTrainerEnabled,
                    onClick = onToggleSpeedTrainer,
                    leadingIcon = { Icon(StudioIcons.Gauge, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text(tr("Ramp"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = tempoScale != 1.0f,
                    onClick = onCycleSpeed,
                    label = { Text("${(tempoScale * 100).roundToInt()}%", fontSize = 11.sp) },
                )
                FilterChip(
                    selected = loopStartBar != null,
                    onClick = onSetLoopA,
                    leadingIcon = { Icon(StudioIcons.Repeat, contentDescription = null, modifier = Modifier.size(13.dp)) },
                    label = { Text(loopStartBar?.let { "A:${it + 1}" } ?: "A", fontSize = 11.sp) },
                )
                FilterChip(
                    selected = loopEndBar != null,
                    onClick = onSetLoopB,
                    label = { Text(loopEndBar?.let { "B:${it + 1}" } ?: "B", fontSize = 11.sp) },
                )
                if (loopStartBar != null || loopEndBar != null) {
                    OutlinedButton(
                        onClick = onClearLoop,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Icon(StudioIcons.Close, contentDescription = tr("Clear Loop"), modifier = Modifier.size(13.dp))
                    }
                }
            }
        }

        @Composable
        fun lcdPanel(lcdModifier: Modifier) {
            Surface(
                modifier = lcdModifier,
                color = Color(0xFF0E141E),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, Color(0xFF2B384B)),
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val title = score.title.ifBlank { loadedName }.ifBlank { "GuitarCraft" }
                        val extra = statusMessage ?: soundFontLabel?.let { "SF2: $it" } ?: score.artist
                        Text(
                            text = if (extra.isNotBlank()) "$title · $extra" else title,
                            color = Color(0xFFE2E8F0),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = tr("Bar %1/%2 · %3/%4 · %5bpm · %6", activeBarIndex + 1, max(1, score.masterBars.size), curTime, totalTime, effBpm, tsText),
                            color = Color(0xFF60A5FA),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                    }
                    if (totalTicks > 0L) {
                        ValueSlider(
                            value = (currentTick.toFloat() / totalTicks.toFloat()).coerceIn(0f, 1f),
                            onValueChange = { frac ->
                                onSeekTick((frac * totalTicks).roundToLong())
                            },
                            modifier = Modifier.fillMaxWidth().height(18.dp),
                        )
                    }
                }
            }
        }

        @Composable
        fun viewToggles(scroll: Boolean = true) {
            Row(
                modifier = if (scroll) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                OutlinedButton(
                    onClick = { onZoomDelta(-0.1f) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                ) { Icon(StudioIcons.ZoomOut, contentDescription = tr("Zoom Out"), modifier = Modifier.size(14.dp)) }
                Text("${(zoomScale * 100).roundToInt()}%", color = Color(0xFFCBD5E1), fontSize = 11.sp)
                OutlinedButton(
                    onClick = { onZoomDelta(0.1f) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                ) { Icon(StudioIcons.ZoomIn, contentDescription = tr("Zoom In"), modifier = Modifier.size(14.dp)) }

                FilterChip(
                    selected = lightPaperTheme,
                    onClick = onTogglePaper,
                    leadingIcon = {
                        Icon(
                            imageVector = if (lightPaperTheme) StudioIcons.Sun else StudioIcons.Moon,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                    label = { Text(tr("Paper"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = showAllTracks,
                    onClick = onToggleAllTracks,
                    leadingIcon = { Icon(StudioIcons.Layers, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text(tr("Score"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = focusActiveTrack,
                    onClick = onToggleFocusTrack,
                    label = { Text(tr("Focus"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = enableMultirests,
                    onClick = onToggleMultirests,
                    label = { Text(tr("Multirest"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = horizontalLayout,
                    onClick = onToggleHorizontalLayout,
                    label = { Text(tr("Horizontal"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = designMode,
                    onClick = onToggleDesign,
                    label = { Text(tr("Widths"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = showPalette,
                    onClick = onTogglePalette,
                    leadingIcon = { Icon(StudioIcons.Sliders, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text(tr("Palette"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = showInspector,
                    onClick = onToggleInspector,
                    leadingIcon = { Icon(StudioIcons.PanelRight, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text(tr("Inspector"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = bottomDock == BottomDock.GLOBAL,
                    onClick = { onToggleDock(BottomDock.GLOBAL) },
                    leadingIcon = { Icon(StudioIcons.LayoutGrid, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text(tr("Tracks"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = bottomDock == BottomDock.FRETBOARD,
                    onClick = { onToggleDock(BottomDock.FRETBOARD) },
                    leadingIcon = { Icon(StudioIcons.Fretboard, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text(tr("Fretboard"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = bottomDock == BottomDock.PIANO,
                    onClick = { onToggleDock(BottomDock.PIANO) },
                    leadingIcon = { Icon(StudioIcons.Piano, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text(tr("Piano"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = bottomDock == BottomDock.DRUMS,
                    onClick = { onToggleDock(BottomDock.DRUMS) },
                    leadingIcon = { Icon(StudioIcons.Drum, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text(tr("Drums"), fontSize = 11.sp) },
                )
                FilterChip(
                    selected = bottomDock == BottomDock.TOOLS,
                    onClick = { onToggleDock(BottomDock.TOOLS) },
                    leadingIcon = { Icon(StudioIcons.Tuner, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text(tr("Tuner"), fontSize = 11.sp) },
                )
                OutlinedButton(
                    onClick = onOpenCommandPalette,
                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 4.dp),
                ) {
                    Icon(StudioIcons.Search, contentDescription = tr("Commands"), modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(3.dp))
                    Text(tr("Cmd"), fontSize = 11.sp)
                }
            }
        }

        if (isShort) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                lcdPanel(Modifier.fillMaxWidth())
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    transportButtons(scroll = false)
                    trackChips?.invoke()
                    viewToggles(scroll = false)
                }
            }
        } else if (isCompact) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                lcdPanel(Modifier.fillMaxWidth())
                transportButtons()
                viewToggles()
                trackChipRow(trackChips)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    transportButtons()
                    lcdPanel(Modifier.weight(1f))
                }
                viewToggles()
                trackChipRow(trackChips)
            }
        }
    }
}

private fun handleEditKey(
    key: Key,
    editor: ScoreEditor,
    fretBuffer: FretInputBuffer,
    nowMs: Long,
    onNavigated: () -> Unit,
    onMutated: () -> Unit,
): Boolean {
    when (key) {
        Key.DirectionLeft -> { fretBuffer.reset(); editor.moveLeft(); onNavigated(); return true }
        Key.DirectionRight -> { fretBuffer.reset(); editor.moveRight(); onNavigated(); return true }
        Key.DirectionUp -> { fretBuffer.reset(); editor.moveUp(); onNavigated(); return true }
        Key.DirectionDown -> { fretBuffer.reset(); editor.moveDown(); onNavigated(); return true }
        Key.Delete, Key.Backspace -> { fretBuffer.reset(); editor.deleteNote(); onMutated(); return true }
        Key.Period -> { fretBuffer.reset(); editor.toggleDot(); onMutated(); return true }
        Key.Comma -> { fretBuffer.reset(); editor.toggleDoubleDot(); onMutated(); return true }
        Key.A -> { fretBuffer.reset(); editor.cycleForcedAccidental(); onMutated(); return true }
        Key.Equals, Key.NumPadAdd -> {
            fretBuffer.reset()
            val curBeat = currentBeatAt(editor.score, editor.cursor)
            val entries = Duration.entries
            val idx = curBeat?.duration?.let { entries.indexOf(it) } ?: 2
            editor.setDuration(entries[(idx + 1).coerceAtMost(entries.lastIndex)])
            onMutated()
            return true
        }
        Key.Minus, Key.NumPadSubtract -> {
            fretBuffer.reset()
            val curBeat = currentBeatAt(editor.score, editor.cursor)
            val entries = Duration.entries
            val idx = curBeat?.duration?.let { entries.indexOf(it) } ?: 2
            editor.setDuration(entries[(idx - 1).coerceAtLeast(0)])
            onMutated()
            return true
        }
        else -> {
            val digit = keyToDigit(key) ?: return false
            val maxFret = editor.score.tracks.getOrNull(editor.cursor.trackIndex)?.fretCount ?: 24
            val fret = fretBuffer.onDigit(digit, nowMs, maxFret, editor.cursor)
            editor.setFret(fret)
            onMutated()
            return true
        }
    }
}

private fun keyToDigit(key: Key): Int? = when (key) {
    Key.Zero, Key.NumPad0 -> 0
    Key.One, Key.NumPad1 -> 1
    Key.Two, Key.NumPad2 -> 2
    Key.Three, Key.NumPad3 -> 3
    Key.Four, Key.NumPad4 -> 4
    Key.Five, Key.NumPad5 -> 5
    Key.Six, Key.NumPad6 -> 6
    Key.Seven, Key.NumPad7 -> 7
    Key.Eight, Key.NumPad8 -> 8
    Key.Nine, Key.NumPad9 -> 9
    else -> null
}

private fun currentBeatAt(score: Score, cursor: ScoreCursor): Beat? =
    score.tracks.getOrNull(cursor.trackIndex)
        ?.bars?.getOrNull(cursor.barIndex)
        ?.voices?.getOrNull(cursor.voiceIndex)
        ?.beats?.getOrNull(cursor.beatIndex)

private fun currentNoteAt(score: Score, cursor: ScoreCursor): Note? =
    currentBeatAt(score, cursor)?.notes?.firstOrNull { it.string == cursor.string }
