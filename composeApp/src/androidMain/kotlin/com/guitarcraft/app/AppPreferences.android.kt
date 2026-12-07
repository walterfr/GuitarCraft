package com.guitarcraft.app

import android.content.Context
import android.content.SharedPreferences

private const val PREFS_NAME = "guitarcraft_prefs"
private const val KEY_RECENT_FILES = "recent_files"
private const val KEY_SOUNDFONT_PATH = "soundfont_path"
private const val KEY_LIGHT_PAPER = "light_paper_theme"
private const val KEY_LANGUAGE = "ui_language"
private const val KEY_CUSTOM_TUNINGS = "custom_tunings"

actual object AppPreferences {
    @Volatile
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    actual fun loadRecentFiles(): List<RecentFileEntry> =
        runCatching {
            decodeRecentFiles(prefs?.getString(KEY_RECENT_FILES, null))
        }.getOrDefault(emptyList())

    actual fun addRecentFile(name: String, path: String) {
        val sp = prefs ?: return
        if (path.isBlank()) return
        try {
            val updated = mergeRecentFile(
                existing = decodeRecentFiles(sp.getString(KEY_RECENT_FILES, null)),
                name = name,
                path = path,
            )
            sp.edit().putString(KEY_RECENT_FILES, encodeRecentFiles(updated)).apply()
        } catch (_: Throwable) {}
    }

    actual fun clearRecentFiles() {
        val sp = prefs ?: return
        try {
            sp.edit().remove(KEY_RECENT_FILES).apply()
        } catch (_: Throwable) {}
    }

    actual fun getSavedSoundFontPath(): String? =
        runCatching {
            prefs?.getString(KEY_SOUNDFONT_PATH, null)?.takeIf { it.isNotBlank() }
        }.getOrNull()

    actual fun setSavedSoundFontPath(path: String?) {
        val sp = prefs ?: return
        try {
            val editor = sp.edit()
            if (path.isNullOrBlank()) {
                editor.remove(KEY_SOUNDFONT_PATH)
            } else {
                editor.putString(KEY_SOUNDFONT_PATH, path)
            }
            editor.apply()
        } catch (_: Throwable) {}
    }

    actual fun getLightPaperTheme(): Boolean =
        runCatching {
            prefs?.getBoolean(KEY_LIGHT_PAPER, false) ?: false
        }.getOrDefault(false)

    actual fun setLightPaperTheme(enabled: Boolean) {
        val sp = prefs ?: return
        try {
            sp.edit().putBoolean(KEY_LIGHT_PAPER, enabled).apply()
        } catch (_: Throwable) {}
    }

    actual fun getLanguage(): String? =
        runCatching { prefs?.getString(KEY_LANGUAGE, null)?.takeIf { it.isNotBlank() } }.getOrNull()

    actual fun setLanguage(code: String?) {
        val sp = prefs ?: return
        try {
            sp.edit().apply { if (code == null) remove(KEY_LANGUAGE) else putString(KEY_LANGUAGE, code) }.apply()
        } catch (_: Throwable) {}
    }

    actual fun loadCustomTunings(): List<CustomTuning> =
        runCatching { decodeCustomTunings(prefs?.getString(KEY_CUSTOM_TUNINGS, null)) }.getOrDefault(emptyList())

    actual fun saveCustomTunings(tunings: List<CustomTuning>) {
        val sp = prefs ?: return
        try {
            sp.edit().putString(KEY_CUSTOM_TUNINGS, encodeCustomTunings(tunings)).apply()
        } catch (_: Throwable) {}
    }
}
