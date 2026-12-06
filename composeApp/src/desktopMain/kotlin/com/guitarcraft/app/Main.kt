package com.guitarcraft.app

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

fun main(args: Array<String>) = application {
    val initial = args.firstOrNull()
        ?.let(::File)
        ?.takeIf { it.isFile && it.canRead() }
        ?.let { file -> runCatching { LoadedScoreFile(file.name, file.readBytes()) }.getOrNull() }
        ?: findDefaultFixture()
    val windowState = rememberWindowState(width = 1180.dp, height = 780.dp)
    Window(
        onCloseRequest = ::exitApplication,
        state = windowState,
        title = "GuitarCRAFT",
    ) {
        GuitarCraftApp(
            initialFile = initial,
            onRequestOpenFile = { onLoaded ->
                val dialog = FileDialog(null as Frame?, "Abrir partitura (.gp*, .musicxml, .mxl, .json)", FileDialog.LOAD).apply {
                    setFilenameFilter { _, name ->
                        val lower = name.lowercase()
                        lower.endsWith(".gp3") ||
                            lower.endsWith(".gp4") ||
                            lower.endsWith(".gp5") ||
                            lower.endsWith(".gpx") ||
                            lower.endsWith(".gp") ||
                            lower.endsWith(".musicxml") ||
                            lower.endsWith(".xml") ||
                            lower.endsWith(".mxl") ||
                            lower.endsWith(".json")
                    }
                    isVisible = true
                }
                val dir = dialog.directory
                val file = dialog.file
                if (dir != null && file != null) {
                    val chosen = File(dir, file)
                    if (chosen.exists()) {
                        onLoaded(LoadedScoreFile(chosen.name, chosen.readBytes()))
                    }
                }
            },
            onRequestSaveFile = { suggestedName, bytes, onSaved ->
                val targetExt = when {
                    suggestedName.endsWith(".mid", ignoreCase = true) -> ".mid"
                    suggestedName.endsWith(".musicxml", ignoreCase = true) -> ".musicxml"
                    suggestedName.endsWith(".xml", ignoreCase = true) -> ".xml"
                    else -> ".gp"
                }
                val dialogTitle = when (targetExt) {
                    ".mid" -> "Exportar arquivo MIDI (.mid)"
                    ".musicxml", ".xml" -> "Exportar MusicXML (.musicxml)"
                    else -> "Salvar arquivo .gp"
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
                val dialog = FileDialog(null as Frame?, "Selecionar SoundFont (.sf2)", FileDialog.LOAD).apply {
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
