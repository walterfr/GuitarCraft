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

## Rust app (`rust/apps/guitarcraft`)

- Text goes through `tr`, `tr_fmt` (`{name}` placeholders) and `tr_message` (finished English messages from lower crates, matched by `@msg` rows) in `src/i18n.rs`, on the `craft-i18n` crate from craft-libs. English is the key.
- The pt-BR catalog is `rust/apps/guitarcraft/i18n/pt-BR.tsv`, in the [craft-i18n catalog format](https://github.com/storytold/craft-i18n/blob/main/docs/catalog-format.md) and embedded with `include_str!`, so every build shows Portuguese without any external checkout.
- Before the craft-i18n cutover (its [integration guide](https://github.com/storytold/craft-i18n/blob/main/docs/integration.md)), this file is the source of truth: edit it here and copy it over with craft-i18n's `tools/sync_app.py`. Rows equal to the shared `common.tsv` stay here (the app embeds no shared catalog) and are dropped by the sync.
- Cutover (not done): a `build.rs` that reads `CRAFT_I18N_DIR` would leave builds without that variable in English, so the embedded catalog stays.
- `cargo test -p guitarcraft` fails on an invalid row, or a `tr`/`tr_fmt` literal, command label, menu or panel text with no pt-BR row.
