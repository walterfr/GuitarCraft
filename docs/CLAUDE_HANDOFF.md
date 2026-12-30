# GuitarCraft: handoff

State of the repository on 2026-12-17, so a fresh session can resume. History is in `git log` and `CHANGELOG.md`; details of the Rust port are in `docs/rust-migration-plan.md`.

---

## 1. Snapshot

- **Repository:** `https://github.com/walterfr/GuitarCraft`, branch `main`.
- **Kotlin app (reference + Android):** its desktop app is retired (owner, 2026-12-26): no packages or releases, new desktop work goes to Rust only; the JVM target stays to run and test the interface shared with Android. last release tag `v2.3.0`. Unreleased since then (see `CHANGELOG.md`): `dump-score` and `fixtures/dumps/`, voices 2 to 4 and dynamics drawn on screen, SVG, PDF, PNG and print, drum pads that stack, melodic channel-9 `.gp` fix. Android `versionCode = 11`.
- **Rust app (`rust/`):** workspace version `2.4.0-alpha.9`; tags `v2.4.0-alpha.1` to `v2.4.0-alpha.9` exist. Phases 0 to 4 done, phases 5 and 6 in progress.
- **Not verified here:** current test counts (run the gates below), what the GitHub releases for the tags contain, signing, any device or audio check.

## 2. Toolchain

- Windows 11, PowerShell 5.1 (`;` to chain, no `&&`). `-PappVersion=x` needs quoting.
- Kotlin: JDK 17, Gradle `9.9.3`, Kotlin `2.5.0`, AGP `9.5.3`, Compose Multiplatform `1.13.0` (`gradle/libs.versions.toml`); Android `compileSdk` 37 minor 2, `minSdk 24`, `targetSdk 36`, SDK path in gitignored `local.properties`.
- Rust: `1.95+` (`rust-version`), edition 2024; CI uses `1.99`. `craft-libs` at one `rev` in `rust/Cargo.toml`.
- Modules: `:core` (pure Kotlin), `:composeApp` (UI, platform `expect`/`actual`), `:androidApp` (AGP 9 forbids mixing `com.android.application` with Kotlin Multiplatform), `:cli`, `rust/`.

## 3. Invariants and gotchas

1. **Clean room:** never decompile or unpack `GuitarPro.exe`; no proprietary assets. Open specs and OFL/Apache/ISC assets only (`AGENTS.md` section 1).
2. **`:core` `commonMain` is pure Kotlin:** no `java.*`, `javax.*`, `android.*`, Compose, or external dependencies.
3. **Binary readers consume every byte** (`remainingBytes == 0`) for each generated GP3/GP4/GP5 fixture, in Kotlin and Rust.
4. **`MidiEvent` is sealed:** a new subclass or field needs `MidiWriter.kt`, `WavAudioRenderer.kt`, `ScoreAudioPlayer.desktop.kt` and `ScoreAudioPlayer.android.kt` (and the Rust `playback` crate).
5. **Compose 1.13:** use the explicit `libs.compose.*` coordinates, not the removed `compose.*` accessors.
6. **Reference dumps:** `ScoreDumpTest` fails when `fixtures/dumps/` is stale. After an intended change, rerun `:core:jvmTest` with `GUITARCRAFT_WRITE_DUMPS=1`, review the diff, and keep the Rust tests (which compare against the same files) green.
7. **`.gp` track form:** `GpifWriter` and `gpif_write.rs` write the same XML (`fixtures/dumps/GPIF_SHA256SUMS.txt`) in the version 6 track form; Guitar Pro 8 crashed on drum tracks in the newer form or with a `Tuning`. Do not go back to `InstrumentSet`/`Staves`: the readers take an `InstrumentSet` without `LineCount` as an old GuitarCraft file, whose channels count from 1 (all others from 0). Drum notes are `Element` + `Variation` (`GpifDrums.kt`, `gpif_drums.rs`). A grand staff has two bars per master bar, its notes are `Tone` + `Octave` without a `Tuning`, and our readers take `GcVoices`, `GcNotes` and `GcFret` instead of merging the two. Chords show in Guitar Pro 8 only as a `DiagramCollection` item whose id the beat's `<Chord>` holds in a CDATA section. `<Gc*>` elements are GuitarCraft extensions (barlines, bar widths, grand staff, track fx, drum strings and keys); Guitar Pro 8 ignored `GcGrandStaff`, its tolerance of the others was not checked.
8. **Known benign warnings:** `compose.desktop.currentOs`, `expect`/`actual` beta notice (`KT-61573`), unused `runCatching` results in `App.kt`/`MainActivity.kt`.

## 4. Map

- **Formats:** import `.gp3 .gp4 .gp5 .gpx .gp .musicxml/.xml/.mxl .json` (`ScoreLoader`); export `.gp .musicxml .mid .pdf .svg .png .txt .wav` and native print on desktop. Both stacks; the Rust CLI converts with `convert`.
- **Pages (SVG, PDF; both apps, byte for byte):** `ScoreSvgWriter.kt` and `crates/render/src/page.rs` draw the first two lyrics lines, grace notes, fingerings and the drum staff; the Rust screen, PNG and print use the same drawing.
- **Voices and dynamics:** voices 2 to 4 are laid out on voice 1's time grid, stems up for voices 1 and 3 and down for 2 and 4; dynamics (`ppp` to `fff`) show under the staff where they change (`layout/Dynamics.kt`, `crates/notation/src/dynamics.rs`). The `.txt` tab export (`ScoreAsciiWriter`, `export/ascii.rs`) merges voices 1 to 4 into one set of columns, the lowest voice winning a shared string.
- **Fixtures:** generated in code (`core/src/jvmTest/.../fixtures/`, `rust/crates/testkit/`); hand-written samples in `fixtures/formats/` (`json_voices.json` is the voices and dynamics sample); dumps in `fixtures/dumps/`.
- **Kotlin shortcuts** (`App.kt`): `F2` palette, `Ctrl+E` command palette, `F4` bar check, `F5`/`F6` inspector, `F8` tracks (track bar with the mix; also in the Rust app), `F9` fretboard, `F11` full screen, `Ctrl+P` print, `Ctrl+G` grace note, `Ctrl+L` lyrics, `Alt+Left/Right` section jump, `Space` play.
- **Rust app:** `rust/apps/guitarcraft` (open files in tabs in `tabs.rs`: `State.open` is the shown one, the others wait in `before` and `after`; score view, edit palette, studio bar, panels, dialogs, tools, transport, print, i18n, update); `rust/apps/guitarcraft-cli`; 99 registered commands in `crates/engine/src/commands.rs`.
- **Automation:** `docs/automation.md` (both CLIs, read/write roots). Naming: `docs/feature-names.md`. Translations: `docs/translations.md`. Launcher submission draft: `packaging/community-app/README.md`.

## 5. Commands

```powershell
# Kotlin gate (repository root)
.\gradlew.bat :core:jvmTest :composeApp:desktopTest :androidApp:assembleDebug :androidApp:assembleDebugAndroidTest :cli:test

# Android interface in a desktop window (development only)
.\gradlew.bat :composeApp:run

# Rust gate (from rust/)
cargo xtask ci
cargo run -p guitarcraft

# Regenerate reference dumps, external corpus
$env:GUITARCRAFT_WRITE_DUMPS = "1"; .\gradlew.bat :core:jvmTest
$env:GUITARCRAFT_CORPUS_DIR = "path\to\corpus"; .\gradlew.bat :core:jvmTest
```

## 6. Open work

**Rust (`docs/rust-migration-plan.md` section 9):**
- Bravura is loaded from `CRAFT_FONTS_DIR` but not drawn: waits on `storytold/craft-fonts#84`.
- Tabs and tracks, left for later (owner, 2026-12-30): save volume, pan and master in the `.gp` file (only the equalizer is); a pan of its own for each track on a shared MIDI channel (the first audible one's counts now); reorder tabs by dragging; check pan, equalizer and master by ear; try the macOS package by hand.
- Code signing, Narrator and keyboard audit, macOS and Linux checks, `craft-i18n` TSV migration, application to the Craft Beta programme (<https://getartcraft.com/beta>).

**Kotlin and Android:**
- Production signing: `androidApp/build.gradle.kts` and `.github/workflows/release.yml` are ready; the keystore and the four secrets in `CONTRIBUTING.md` (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`) are the owner's to create.
- Manual checks not done by tests: pinch zoom, audio quality, SAF save, tuner with microphone, tablet landscape, `connectedDebugAndroidTest` (needs a device or emulator), macOS Finder render of `.icns`, Guitar Pro 8 tolerance of `<Gc*>`.
- Not done: cross-staff beams.
- Owner decisions: git history rewrite, Beta application, trademark search (`docs/craft-family-rfc-draft.md`, `docs/community-app-readiness.md`).
