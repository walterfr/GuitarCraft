package com.guitarcraft.app

import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.Properties

private const val KEY_RECENT_FILES = "recent_files"
private const val KEY_SOUNDFONT_PATH = "soundfont_path"
private const val KEY_LIGHT_PAPER = "light_paper_theme"
private const val KEY_LANGUAGE = "ui_language"
private const val KEY_CUSTOM_TUNINGS = "custom_tunings"

actual object AppPreferences {
    private val prefsFile: File
        get() = File(System.getProperty("user.home"), ".guitarcraft/prefs.properties")

    @Synchronized
    actual fun loadRecentFiles(): List<RecentFileEntry> =
        decodeRecentFiles(readProperties().getProperty(KEY_RECENT_FILES))

    @Synchronized
    actual fun addRecentFile(name: String, path: String) {
        if (path.isBlank()) return
        val props = readProperties()
        val updated = mergeRecentFile(
            existing = decodeRecentFiles(props.getProperty(KEY_RECENT_FILES)),
            name = name,
            path = path,
        )
        props.setProperty(KEY_RECENT_FILES, encodeRecentFiles(updated))
        writeProperties(props)
    }

    @Synchronized
    actual fun clearRecentFiles() {
        val props = readProperties()
        props.remove(KEY_RECENT_FILES)
        writeProperties(props)
    }

    @Synchronized
    actual fun getSavedSoundFontPath(): String? =
        readProperties().getProperty(KEY_SOUNDFONT_PATH)?.takeIf { it.isNotBlank() }

    @Synchronized
    actual fun setSavedSoundFontPath(path: String?) {
        val props = readProperties()
        if (path.isNullOrBlank()) {
            props.remove(KEY_SOUNDFONT_PATH)
        } else {
            props.setProperty(KEY_SOUNDFONT_PATH, path)
        }
        writeProperties(props)
    }

    @Synchronized
    actual fun getLightPaperTheme(): Boolean =
        readProperties().getProperty(KEY_LIGHT_PAPER)?.toBooleanStrictOrNull() ?: false

    @Synchronized
    actual fun setLightPaperTheme(enabled: Boolean) {
        val props = readProperties()
        props.setProperty(KEY_LIGHT_PAPER, enabled.toString())
        writeProperties(props)
    }

    @Synchronized
    actual fun getLanguage(): String? = readProperties().getProperty(KEY_LANGUAGE)?.takeIf { it.isNotBlank() }

    @Synchronized
    actual fun setLanguage(code: String?) {
        val props = readProperties()
        if (code == null) props.remove(KEY_LANGUAGE) else props.setProperty(KEY_LANGUAGE, code)
        writeProperties(props)
    }

    @Synchronized
    actual fun loadCustomTunings(): List<CustomTuning> =
        decodeCustomTunings(readProperties().getProperty(KEY_CUSTOM_TUNINGS))

    @Synchronized
    actual fun saveCustomTunings(tunings: List<CustomTuning>) {
        val props = readProperties()
        props.setProperty(KEY_CUSTOM_TUNINGS, encodeCustomTunings(tunings))
        writeProperties(props)
    }

    private fun readProperties(): Properties {
        val props = Properties()
        val file = prefsFile
        if (!file.isFile) return props
        try {
            InputStreamReader(file.inputStream(), Charsets.UTF_8).use { reader ->
                props.load(reader)
            }
        } catch (_: Throwable) {}
        return props
    }

    private fun writeProperties(props: Properties) {
        try {
            val file = prefsFile
            file.parentFile?.mkdirs()
            OutputStreamWriter(file.outputStream(), Charsets.UTF_8).use { writer ->
                props.store(writer, "GuitarCraft preferences")
            }
        } catch (_: Throwable) {}
    }
}
