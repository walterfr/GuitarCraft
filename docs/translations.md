# Translations

All user-visible text goes through `tr("English text")` (`composeApp/.../i18n/Tr.kt`). English is the key: an untranslated string is shown in English, so nothing breaks when a table lacks an entry.

- Values: `tr("Bar %1", n)` replaces `%1`, `%2`... in order. Plurals are chosen in code (`tr(if (n == 1) "%1 item" else "%1 items", n)`).
- Language: the user's choice in View > Language (Automatic / Português / English, saved as `ui_language` in `AppPreferences`, applied without restart), else the system locale language (`pt` selects Portuguese, anything else English). Tests force a language with `I18n.language = "pt"`.
- Portuguese (pt-BR) table: `composeApp/src/commonMain/kotlin/com/guitarcraft/i18n/Translations.ptBR.kt` (`ptBR`, English key to Portuguese text).

## Add a language

1. Add `Translations.<code>.kt` with `internal val <code>: Map<String, String>` (same keys as `ptBR`).
2. In `Tr.kt`, pick the table from the language code (`"pt" -> ptBR`, `"<code>" -> <code>`).
3. Keep placeholders (`%1`...) and trailing `\n` as in the English key.

Not translated: core error messages (`:core`), text drawn into exported PNG/PDF/SVG/ASCII files, command ids, preference keys.
