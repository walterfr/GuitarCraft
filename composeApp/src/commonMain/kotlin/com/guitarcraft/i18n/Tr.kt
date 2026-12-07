package com.guitarcraft.i18n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.intl.Locale

/** Chosen language code ("pt", "en", ...); `null` follows the system locale. Compose state: changing it redraws the UI. */
object I18n {
    var language: String? by mutableStateOf(null)
}

private val systemLanguage: String by lazy { runCatching { Locale.current.language }.getOrDefault("en") }

/**
 * Translates [en] (the English text is the key). Unknown or untranslated text is shown in English.
 * `%1`, `%2`... in [en] are replaced by [args].
 */
fun tr(en: String, vararg args: Any?): String {
    var s = if ((I18n.language ?: systemLanguage) == "pt") ptBR[en] ?: en else en
    args.forEachIndexed { i, a -> s = s.replace("%${i + 1}", a.toString()) }
    return s
}
