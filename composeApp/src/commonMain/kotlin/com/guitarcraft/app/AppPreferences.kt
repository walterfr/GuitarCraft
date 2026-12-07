package com.guitarcraft.app

data class RecentFileEntry(val name: String, val path: String)

expect object AppPreferences {
    fun loadRecentFiles(): List<RecentFileEntry>
    fun addRecentFile(name: String, path: String)
    fun clearRecentFiles()
    fun getSavedSoundFontPath(): String?
    fun setSavedSoundFontPath(path: String?)
    fun getLightPaperTheme(): Boolean
    fun setLightPaperTheme(enabled: Boolean)
    fun loadCustomTunings(): List<CustomTuning>
    fun saveCustomTunings(tunings: List<CustomTuning>)
    /** UI language code chosen by the user ("pt", "en"); null = follow the system. */
    fun getLanguage(): String?
    fun setLanguage(code: String?)
}

data class CustomTuning(val name: String, val strings: List<Int>)

internal fun encodeCustomTunings(list: List<CustomTuning>): String =
    list.joinToString("\n") { "${escapePrefField(it.name)}|${it.strings.joinToString(",")}" }

internal fun decodeCustomTunings(raw: String?): List<CustomTuning> =
    raw.orEmpty().lineSequence().mapNotNull { line ->
        val sep = line.lastIndexOf('|')
        if (sep <= 0) return@mapNotNull null
        val pitches = line.substring(sep + 1).split(',').mapNotNull { it.toIntOrNull()?.takeIf { p -> p in 0..127 } }
        if (pitches.isEmpty()) null else CustomTuning(unescapePrefField(line.substring(0, sep)), pitches)
    }.toList()

internal const val MAX_RECENT_FILES = 10

internal fun mergeRecentFile(
    existing: List<RecentFileEntry>,
    name: String,
    path: String,
): List<RecentFileEntry> {
    if (path.isBlank()) return existing
    val entry = RecentFileEntry(name = name.ifBlank { path }, path = path)
    return buildList {
        add(entry)
        existing.forEach { if (it.path != path && size < MAX_RECENT_FILES) add(it) }
    }
}

internal fun encodeRecentFiles(entries: List<RecentFileEntry>): String =
    entries.take(MAX_RECENT_FILES).joinToString("\n") { entry ->
        "${escapePrefField(entry.name)}|${escapePrefField(entry.path)}"
    }

internal fun decodeRecentFiles(raw: String?): List<RecentFileEntry> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.lineSequence()
        .mapNotNull { line ->
            val sep = line.indexOf('|')
            if (sep <= 0) return@mapNotNull null
            val name = unescapePrefField(line.substring(0, sep))
            val path = unescapePrefField(line.substring(sep + 1))
            if (path.isBlank()) null else RecentFileEntry(name = name.ifBlank { path }, path = path)
        }
        .distinctBy { it.path }
        .take(MAX_RECENT_FILES)
        .toList()
}

private fun escapePrefField(value: String): String = buildString(value.length) {
    for (ch in value) {
        when (ch) {
            '%' -> append("%25")
            '|' -> append("%7C")
            '\n' -> append("%0A")
            '\r' -> append("%0D")
            else -> append(ch)
        }
    }
}

private fun unescapePrefField(value: String): String = buildString(value.length) {
    var i = 0
    while (i < value.length) {
        if (value[i] == '%' && i + 2 < value.length) {
            when (value.substring(i + 1, i + 3)) {
                "25" -> { append('%'); i += 3; continue }
                "7C" -> { append('|'); i += 3; continue }
                "0A" -> { append('\n'); i += 3; continue }
                "0D" -> { append('\r'); i += 3; continue }
            }
        }
        append(value[i])
        i++
    }
}
