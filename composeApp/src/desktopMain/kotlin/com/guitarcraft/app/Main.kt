package com.guitarcraft.app

import com.guitarcraft.i18n.tr
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.guitarcraft.audio.WavWaveformAnalyzer
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.imageio.ImageIO

private val SCORE_EXTENSIONS = setOf("gp3", "gp4", "gp5", "gpx", "gp", "musicxml", "xml", "mxl", "json")
private val AUDIO_EXTENSIONS = setOf("wav", "aiff", "aif", "au")

fun main(args: Array<String>) = application {
    val cliFile = args.firstOrNull()
        ?.let(::File)
        ?.takeIf { it.isFile && it.canRead() }
    val initial = cliFile
        ?.let { file -> runCatching { LoadedScoreFile(file.name, file.readBytes()) }.getOrNull() }
        ?: findDefaultFixture()
    if (cliFile != null) {
        AppPreferences.addRecentFile(cliFile.name, cliFile.absolutePath)
    }

    val windowIcon = remember {
        Thread.currentThread().contextClassLoader.getResourceAsStream("icons/guitarcraft-256.png")
            ?.use { BitmapPainter(ImageIO.read(it).toComposeImageBitmap()) }
    }
    val windowState = rememberWindowState(width = 1180.dp, height = 780.dp)
    Window(
        onCloseRequest = ::exitApplication,
        state = windowState,
        title = "GuitarCRAFT",
        icon = windowIcon,
    ) {
        var recentFiles by remember { mutableStateOf(AppPreferences.loadRecentFiles()) }
        val initialSf2 = remember { AppPreferences.getSavedSoundFontPath()?.takeIf { File(it).isFile } }
        val initialLightPaper = remember { AppPreferences.getLightPaperTheme() }

        var dropSeq by remember { mutableStateOf(0) }
        var externalFile by remember { mutableStateOf<LoadedScoreFile?>(null) }
        var externalSf2Path by remember { mutableStateOf<String?>(null) }
        var externalBackingPath by remember { mutableStateOf<String?>(null) }

        DisposableEffect(window) {
            installFileDropTarget(window) { files ->
                for (dropped in files) {
                    val ext = dropped.extension.lowercase()
                    when {
                        ext in SCORE_EXTENSIONS -> {
                            runCatching { LoadedScoreFile(dropped.name, dropped.readBytes()) }
                                .onSuccess { loaded ->
                                    AppPreferences.addRecentFile(dropped.name, dropped.absolutePath)
                                    recentFiles = AppPreferences.loadRecentFiles()
                                    externalFile = loaded
                                    externalSf2Path = null
                                    externalBackingPath = null
                                    dropSeq++
                                }
                        }
                        ext == "sf2" -> {
                            AppPreferences.setSavedSoundFontPath(dropped.absolutePath)
                            externalFile = null
                            externalSf2Path = dropped.absolutePath
                            externalBackingPath = null
                            dropSeq++
                        }
                        ext in AUDIO_EXTENSIONS -> {
                            externalFile = null
                            externalSf2Path = null
                            externalBackingPath = dropped.absolutePath
                            dropSeq++
                        }
                    }
                }
            }
            onDispose {}
        }

        GuitarCraftApp(
            initialFile = initial,
            onRequestOpenFile = { onLoaded ->
                val dialog = FileDialog(null as Frame?, tr("Open score (.gp*, .musicxml, .mxl, .json)"), FileDialog.LOAD).apply {
                    setFilenameFilter { _, name ->
                        val ext = name.substringAfterLast('.', "").lowercase()
                        ext in SCORE_EXTENSIONS
                    }
                    isVisible = true
                }
                val dir = dialog.directory
                val file = dialog.file
                if (dir != null && file != null) {
                    val chosen = File(dir, file)
                    if (chosen.exists()) {
                        AppPreferences.addRecentFile(chosen.name, chosen.absolutePath)
                        recentFiles = AppPreferences.loadRecentFiles()
                        onLoaded(LoadedScoreFile(chosen.name, chosen.readBytes()))
                    }
                }
            },
            onRequestSaveFile = { suggestedName, bytes, onSaved ->
                val targetExt = when {
                    suggestedName.endsWith(".mid", ignoreCase = true) -> ".mid"
                    suggestedName.endsWith(".musicxml", ignoreCase = true) -> ".musicxml"
                    suggestedName.endsWith(".xml", ignoreCase = true) -> ".xml"
                    suggestedName.endsWith(".pdf", ignoreCase = true) -> ".pdf"
                    suggestedName.endsWith(".svg", ignoreCase = true) -> ".svg"
                    suggestedName.endsWith(".png", ignoreCase = true) -> ".png"
                    suggestedName.endsWith(".txt", ignoreCase = true) -> ".txt"
                    suggestedName.endsWith(".wav", ignoreCase = true) -> ".wav"
                    else -> ".gp"
                }
                val dialogTitle = when (targetExt) {
                    ".mid" -> tr("Export MIDI file (.mid)")
                    ".musicxml", ".xml" -> tr("Export MusicXML (.musicxml)")
                    ".pdf" -> tr("Export Score PDF (.pdf)")
                    ".svg" -> tr("Export Score SVG (.svg)")
                    ".png" -> tr("Export Score PNG (.png)")
                    ".txt" -> tr("Export ASCII Tablature (.txt)")
                    ".wav" -> tr("Export WAV Audio (.wav)")
                    else -> tr("Save .gp file")
                }
                val defaultName = if (suggestedName.endsWith(targetExt, ignoreCase = true)) suggestedName else "$suggestedName$targetExt"
                val dialog = FileDialog(null as Frame?, dialogTitle, FileDialog.SAVE).apply {
                    file = defaultName
                    isVisible = true
                }
                val dir = dialog.directory
                val file = dialog.file
                if (dir != null && file != null) {
                    val hasMusicXmlExt = targetExt == ".musicxml" &&
                        (file.endsWith(".musicxml", ignoreCase = true) || file.endsWith(".xml", ignoreCase = true))
                    val finalName = if (hasMusicXmlExt || file.endsWith(targetExt, ignoreCase = true)) {
                        file
                    } else {
                        "$file$targetExt"
                    }
                    val out = File(dir, finalName)
                    out.writeBytes(bytes)
                    onSaved(out.name)
                }
            },
            onRequestMicPermission = { cb -> cb(true) },
            onRequestPickSoundFont = { onPicked ->
                val dialog = FileDialog(null as Frame?, tr("Select SoundFont (.sf2)"), FileDialog.LOAD).apply {
                    setFilenameFilter { _, name -> name.endsWith(".sf2", ignoreCase = true) }
                    isVisible = true
                }
                val dir = dialog.directory
                val file = dialog.file
                if (dir != null && file != null) {
                    val chosen = File(dir, file)
                    if (chosen.exists()) {
                        onPicked(chosen.absolutePath)
                    }
                }
            },
            onRequestPickBackingTrack = { onPicked ->
                val dialog = FileDialog(null as Frame?, tr("Select Backing Track (.wav / .aiff)"), FileDialog.LOAD).apply {
                    setFilenameFilter { _, name ->
                        val ext = name.substringAfterLast('.', "").lowercase()
                        ext in AUDIO_EXTENSIONS
                    }
                    isVisible = true
                }
                val dir = dialog.directory
                val file = dialog.file
                if (dir != null && file != null) {
                    val chosen = File(dir, file)
                    if (chosen.exists()) {
                        onPicked(chosen.absolutePath)
                    }
                }
            },
            recentFiles = recentFiles,
            onOpenRecentFile = { entry ->
                val f = File(entry.path)
                if (f.isFile && f.canRead()) {
                    AppPreferences.addRecentFile(f.name, f.absolutePath)
                    recentFiles = AppPreferences.loadRecentFiles()
                    externalFile = LoadedScoreFile(f.name, f.readBytes())
                    externalSf2Path = null
                    externalBackingPath = null
                    dropSeq++
                }
            },
            onClearRecentFiles = {
                AppPreferences.clearRecentFiles()
                recentFiles = emptyList()
            },
            initialSoundFontPath = initialSf2,
            onSoundFontPathChanged = { AppPreferences.setSavedSoundFontPath(it) },
            initialLightPaper = initialLightPaper,
            onLightPaperChanged = { AppPreferences.setLightPaperTheme(it) },
            externalDropSeq = dropSeq,
            externalFile = externalFile,
            externalSoundFontPath = externalSf2Path,
            externalBackingTrackPath = externalBackingPath,
            onRequestPrint = { s, trackIdx, showStd, onStatus ->
                DesktopScorePrinter.printScore(s, trackIdx, showStd)
                    .onSuccess { msg -> onStatus(msg) }
                    .onFailure { err -> onStatus(tr("Print error: %1", err.message)) }
            },
            isFullscreen = windowState.placement == WindowPlacement.Fullscreen,
            onToggleFullscreen = {
                windowState.placement = if (windowState.placement == WindowPlacement.Fullscreen) {
                    WindowPlacement.Floating
                } else {
                    WindowPlacement.Fullscreen
                }
            },
            onLoadBackingWaveform = { path ->
                runCatching { WavWaveformAnalyzer.extractPeaks(File(path).readBytes(), 160) }
                    .getOrNull()
                    .orEmpty()
            },
        )
    }
}

private fun findDefaultFixture(): LoadedScoreFile? {
    val candidates = listOf(
        File("fixtures/In_My_Life_Harpsichord_Solo.gp5"),
        File("../fixtures/In_My_Life_Harpsichord_Solo.gp5"),
    )
    val file = candidates.firstOrNull { it.exists() }
    if (file != null) {
        return LoadedScoreFile(file.name, file.readBytes())
    }
    return Thread.currentThread().contextClassLoader
        ?.getResourceAsStream("sample.gp5")
        ?.use { LoadedScoreFile("sample.gp5", it.readBytes()) }
}
