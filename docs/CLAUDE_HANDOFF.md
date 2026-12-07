# GuitarCRAFT — Claude Code Handoff & Context (`v2.2.0`)

This document captures the verified state of `GuitarCRAFT` at commit `a69f64f` (tag `v2.2.0`) so a fresh **Claude Code** session can resume immediately without re-discovering project history, invariants, build rules, or remaining backlog items.

---

## 1. Current Project Snapshot

- **Repository:** `https://github.com/walterfr/GuitarCraft` (`main` branch, clean after `v2.2.0` + this docs update)
- **Latest Release:** `v2.2.0` — `https://github.com/walterfr/GuitarCraft/releases/tag/v2.2.0`
  - CI run `47938154563` (`CI`, on `109b8fb`) and Release run `47938760801` (`Release v2.2.0`) both passed. Android `versionCode = 3`.
  - Published assets:
    - `GuitarCRAFT-v2.2.0-android-debug.apk`
    - `GuitarCRAFT-v2.2.0-desktop.jar`
    - `GuitarCRAFT-v2.2.0-windows-x64.msi`
    - `GuitarCRAFT-v2.2.0-windows-x64-portable.zip`
- **Verified Test Baseline (full gate):**
  - **`:core:jvmTest` + `:composeApp:desktopTest` + `:cli:test`: 189 tests**, `0` failures (2026-12-07, `v2.2.0`).
  - `CorpusStressTest` safely no-ops when `GUITARCRAFT_CORPUS_DIR` is unset.
- **Release Evolution Summary:**
  - `v1.0.0`: KMP + Compose MP core, GP3/GP4/GP5/GPX/GP7/MusicXML/JSON import, `.gp`/`.musicxml`/`.mid` export, Bravura SMuFL rendering, 960 PPQ sequencer, Gervill `.sf2` (Desktop) & Karplus-Strong `AudioTrack` (Android), YIN tuner, metronome, MSI/EXE/APK.
  - `v1.1.0`: Vector PDF 1.4 & SVG export, offline 44.1 kHz stereo WAV renderer, synchronized `BackingTrackPlayer`, `BendCurveEditorDialog`, `PercussionMap`, recent files, drag-and-drop, `SoundFontGuideDialog`.
  - `v1.2.0`: `StudioIcons` + SMuFL palette glyph buttons, `CommandPaletteDialog` (`Ctrl+E`), `ScoreTools` + `BarCheckDialog` (`F4`) + `ScaleFinderDialog`, 6 slide types, string shift (`Alt+Up/Down`), track reordering, `PianoKeyboardPanel`, `DrumKitPanel`.
  - `v2.0.0`: Wave 3 GP8 Pro Parity (`BarDirection` jumps/directions, `BeatAutomation` + `MidiEvent.TempoChange`, `MultirestGrouper`, `WhammyBarEditorDialog`, `BeatAutomationDialog`, `BackingWaveformBar`, `BeatSelection` range edits, Focus Track, Horizontal Layout, `DesktopScorePrinter` `Ctrl+P`, `F11` fullscreen) + coordinated migration to **Gradle 9.9.3 / AGP 9.5.3 / Kotlin 2.5.0 / Compose Multiplatform 1.13.0** and separate `:androidApp` module.
  - `v2.1.0`: Wave 4A complete GPIF `.gp` round-trip (`Directions`, `BeatAutomation`, `Whammy`, `tapping`, `vibrato`, `tremoloPicking`, `GraceNote`, `LeftFingering`, `RightFingering`) + Wave 4B (`ScoreAsciiWriter` `.txt`, `ScorePngExporter` `.png` Desktop/Android, `GraceNoteDialog` `Ctrl+G`, `SectionNavigatorDialog` + `Alt+Left/Right` jumps, custom tuplets `3:2..9:8`, `ScoreSequencer` grace playback) + optional Android release signing pipeline (`.apk` / `.aab`).
  - `v2.2.0`: piano grand staff (screen/SVG/PDF/PNG/print, `.gp` two-staff import), lyrics (GP4/GP5/GPIF/`.gp`/MusicXML, `Ctrl+L`), free time / anacrusis / custom barlines, double dots + forced accidentals, manual bar widths, free tuning editor, fret position optimizer, per-track amp/pedalboard fx, English + pt-BR UI with View > Language, `guitarcraft-cli mcp`, harpy eagle icon, responsive phone/tablet layout, generated test fixtures + own Greensleeves sample.

---

## 2. Environment & Toolchain Matrix

- **Host OS & Shell:** Windows 11, PowerShell 5.1 (`;` command chaining — do **NOT** use bash `&&` or `||`, and note `-PappVersion=x` needs quoting or `ORG_GRADLE_PROJECT_appVersion` in PowerShell).
- **JDK:** OpenJDK 17 (`17.0.21`).
- **Gradle Wrapper:** `9.9.3` (`gradle/wrapper/gradle-wrapper.properties`).
- **Versions (`gradle/libs.versions.toml`):**
  - `kotlin = "2.5.0"`
  - `agp = "9.5.3"`
  - `compose-multiplatform = "1.13.0"`
- **Android SDK:** `%LOCALAPPDATA%\Android\Sdk` (gitignored `local.properties`):
  - `compileSdk` configured with AGP 9 minor-level block: `version = release(37) { minorApiLevel = 2 }` (required by `androidx.compose.ui:ui-android:1.13.0` AAR metadata).
  - `minSdk = 24`, `targetSdk = 36`.
- **Module Architecture (`settings.gradle.kts`):**
  - `:core` — `com.android.kotlin.multiplatform.library` (`android { ... }` block) + `jvm()`. Pure Kotlin in `commonMain`.
  - `:composeApp` — `com.android.kotlin.multiplatform.library` (`android { ... }` block) + `jvm("desktop")` + Compose Multiplatform `1.13.0`. Holds shared UI + `expect`/`actual` platform audio/export/file engines.
  - `:androidApp` — `com.android.application` (`MainActivity.kt`, `AndroidManifest.xml`, `assets/`). Required because AGP 9 forbids mixing `com.android.application` with `org.jetbrains.kotlin.multiplatform` in the same module.

---

## 3. Critical Invariants & Gotchas

1. **Clean-Room Policy:** Never decompile, unpack, or inspect `GuitarPro.exe` or bundle proprietary `.gpbank`/fonts/icons/branding. Only use open specs and SIL OFL (`Bravura.otf`) / Apache / ISC assets.
2. **Pure Kotlin `:core`:** `core/src/commonMain` MUST have **zero** `java.*`, `javax.*`, `android.*`, or Compose imports, and zero external dependencies.
3. **Binary Parser EOF Invariant:** Do not relax `remainingBytes == 0` assertions in `Gp3Gp4ReaderTest` (4 fixtures) or `Gp5ReaderTest` (5 fixtures). When extending GP3/GP4/GP5 parsing, verify exact byte accounting against all checked-in fixtures.
4. **Exhaustive `MidiEvent` Handling:** `MidiEvent` is a `sealed class` in `ScoreSequencer.kt` (`ProgramChange`, `NoteOn`, `NoteOff`, `PitchBend`, `BeatMarker`, `TempoChange`). Any new subclass or field must be updated across:
   - `core/src/commonMain/kotlin/com/guitarcraft/audio/MidiWriter.kt`
   - `core/src/commonMain/kotlin/com/guitarcraft/audio/WavAudioRenderer.kt`
   - `composeApp/src/desktopMain/kotlin/com/guitarcraft/audio/ScoreAudioPlayer.desktop.kt`
   - `composeApp/src/androidMain/kotlin/com/guitarcraft/audio/ScoreAudioPlayer.android.kt`
5. **Compose Multiplatform 1.13.0 Dependencies:** Do not use removed/deprecated `compose.*` plugin accessors in `commonMain.dependencies`; keep explicit `libs.compose.runtime`, `libs.compose.foundation`, `libs.compose.material3`, `libs.compose.ui` coordinates.
6. **Known Non-Blocking Warnings:** Existing builds emit benign deprecation warnings for `compose.desktop.currentOs`, Material3 `Slider(...)` overloads, `BasicTextField(String, ...)`, `expect`/`actual` beta notice (`KT-61573`), and unused `runCatching` return values in `App.kt`/`MainActivity.kt`.

---

## 4. Feature & Codebase Map (`v2.1.0`)

### Supported Formats
- **Import (`ScoreLoader.kt`):** `.gp3`, `.gp4`, `.gp5` (`v5.00`/`v5.10`), `.gpx` (`BCFZ`/`BCFS`), `.gp` (`ZIP`/`GPIF`), `.musicxml`/`.xml`/`.mxl`, offline `.json` (`SimpleJsonParser` + `JsonTabReader`).
- **Export:** `.gp` (`Gp7Writer` + `GpifWriter`), `.musicxml` 4.0 (`MusicXmlWriter`), `.mid` SMF Format 1 (`MidiWriter`), `.pdf` 1.4 (`ScorePdfWriter`), `.svg` (`ScoreSvgWriter`), `.png` (`ScorePngExporter` Desktop Java2D / Android Bitmap), `.txt` ASCII Tab (`ScoreAsciiWriter`), `.wav` 44.1 kHz stereo (`WavAudioRenderer`), plus native OS print on Desktop (`DesktopScorePrinter`).

### Key Shortcuts & Pro Workflows (`App.kt`)
- Navigation & Editing (Palette `F2`): `0–9` (2-digit fret buffer), arrows, `Del`/`Backspace`, `+`/`-` duration, `Alt+Up/Down` string shift, `Ctrl+Z`/`Ctrl+Y`/`Ctrl+Shift+Z` undo/redo, `Ctrl+Shift+C`/`V` copy/paste bar, `Ctrl+G` grace note dialog.
- Range Selection: `Shift+Left/Right` extend beat selection, `Esc` clear, `Ctrl+X/C/V` cut/copy/paste selection, `Del` delete selection.
- Navigation & Tools: `Space` play/pause, `Ctrl+E` Command Palette, `F4` Bar Check & Bar Arranger, `F5`/`F6` Inspector, `F8` Global View / Mixer, `F9` Fretboard, `F11` Fullscreen (Desktop), `Ctrl+P` Print (Desktop), `Alt+Left/Right` jump previous/next section marker.
- View Toggles: Standard Notation, Multitrack (`Score`), Focus Active Track (`Focus`), Multi-measure Rests (`Multirest`), Continuous Ribbon (`Horizontal`), Chord Diagrams, Light/Dark Paper, Zoom `60%–180%`.

---

## 5. Essential Commands

```powershell
# Full verification gate (run after every code change)
.\gradlew.bat :core:jvmTest :composeApp:desktopTest :composeApp:desktopJar :androidApp:assembleDebug :cli:test

# Run Windows Desktop app
.\gradlew.bat :composeApp:run

# Package Windows EXE distributable & MSI installer
.\gradlew.bat :composeApp:createDistributable :composeApp:packageMsi

# Build Android unsigned release APK
.\gradlew.bat :androidApp:assembleRelease

# Build signed Android release APK + AAB (when keystore env vars are set)
.\gradlew.bat :androidApp:assembleRelease :androidApp:bundleRelease

# Run external corpus stress test (optional, skipped when env var is unset)
$env:GUITARCRAFT_CORPUS_DIR = "path\to\corpus"; .\gradlew.bat :core:jvmTest

# Inspect JUnit XML totals
Get-ChildItem "core\build\test-results\jvmTest\TEST-*.xml" | ForEach-Object { [xml]$x = Get-Content $_.FullName; "$($x.testsuite.name): tests=$($x.testsuite.tests) fail=$($x.testsuite.failures) err=$($x.testsuite.errors) skip=$($x.testsuite.skipped)" }
```

---

## 6. Pending Work & Recommended Next Steps

1. **Interactive Tablet UX & Audio Validation:**
   - **Done (2026-12-07, ADB-driven):** `v2.1.0` debug APK on Lenovo `TB361FU` (portrait) and AVD `medium_phone` (portrait + landscape): launch, scroll, zoom buttons, playback cursor + `AudioTrack` logs, SAF picker, `RECORD_AUDIO` denial handling — all PASS, zero crashes.
   - Still manual-only: pinch zoom, audible audio quality, SAF save, tuner pitch with mic granted, tablet landscape. Phone portrait menus/transport overflow horizontally (scrollable, by design).
2. **Production Signed Android Release Secrets (GitHub Ops):**
   - `androidApp/build.gradle.kts` and `.github/workflows/release.yml` are ready for signed `.apk` + `.aab` builds.
   - Generate a production upload keystore (`keytool -genkeypair ...`) and add the 4 GitHub Repository Secrets documented in `CONTRIBUTING.md`: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
3. **Recommended order (simplest first, set 2026-12-07; work it via parallel subagents + audit per `AGENTS.md` §8):**
   1. ~~Keyboard shortcuts~~ **done**: `.` dot, `,` double dot, `A` forced accidental (palette open). Editor shortcuts now run in `onKeyEvent` (bubble) so focused text fields get typed keys first; only F-keys, Ctrl+E, Ctrl+P stay global in `onPreviewKeyEvent`.
   2. ~~Compact-layout palette~~ **done**: palette is a bottom panel capped at 45% height under the score (dock/inspector drop to 30% when both open). Caveat: in phone landscape the score strip is short (~200 px); consider a lower cap in landscape. The Inspector is also cramped in phone landscape (~120 px scroll area); portrait validated on AVD 2026-12-07 (palette, Inspector chips, text-field typing, no crashes).
   2b. ~~App icons & store art~~ **done (2026-12-07)**: Brazilian harpy eagle (*Harpia harpyja*) with a guitar-pick-shaped head, amber field `#E8A23A`, Crafting Apps template (3 colours, 512 tile `rx=112`, engraving style), original artwork. Drawing lives in `packaging/icon-variants.ps1` (writes all SVG sources to `assets/app-icon/`); `packaging/icons.ps1` rasterizes with Edge headless + `packaging/pack_icons.py` (stdlib `.ico`/`.icns`) and self-checks sizes. Wired: Android adaptive/round/monochrome mipmaps + manifest, Windows `.ico` (EXE/MSI), desktop `Window(icon=…)`, Linux hicolor, Play 512 + feature graphic, F-Droid fastlane (en-US/pt-BR text + images), itch cover/thumb. Still open: `phoneScreenshots/` + itch screenshots, MSIX tiles (only if Store), winget manifest (needs stable MSI URL + `ProductCode`), `.icns` untested on macOS.
   3–5. ~~Free Time, Anacrusis, Custom barlines~~ **done**: `MasterBar.isFreeTime` / `isAnacrusis` / `barline: BarlineStyle`, Inspector chips (Tempo Livre, Anacruse, 5 barlines), `MasterBarNotationTest`. Caveats: no visible "free time" marker (time signature is just omitted); FINAL/DASHED/INVISIBLE barlines persist in `.gp` as GuitarCRAFT-specific `<GcBarline>` (other apps may ignore it — verify Guitar Pro tolerates unknown elements); MusicXML uses `senza-misura`, `implicit="yes"`, `bar-style`.
   6. ~~MusicXML forced accidentals~~ **done**: import keeps only accidentals not implied by key/measure (plus cautionary/editorial/parentheses). Still open: GPIF `<Note><Accidental>` element name is UNVERIFIED (no GP-authored `.gp` sample available).
   7. ~~Free Tuning Editor~~ **done**: Inspector per-string pitch, 1–10 strings, saved custom tunings (`AppPreferences`); shrinking string count drops notes on removed strings in one undo step.
   8. ~~Multi-voice copy/paste~~ **done** (tests only; bar/range copy already carried all voices). Editor still exposes V1–V2 only; V3/V4 editing is a wider change.
   8b. ~~Brand UI + responsiveness~~ **done**: icon palette (amber `#E8A23A`, ink `#0B0B0C`, paper `#EFE9DC`) as Material3 dark scheme + accent; paper theme uses brand paper/ink. Layout: side panels in any landscape ≥600 dp, Palette/Inspector mutually exclusive below 960 dp, transport+toggles merged into one row when height < 520 dp, track strip hidden for single-track scores, dock capped at 50% height. Verified on AVD at 360×640, 640×360, 800×1280, 1280×800 dp.
   9. ~~Lyrics~~ **done**: `Track.lyrics` (`LyricLine`), import GP4/GP5 header + GPIF `<Lyrics>`, `.gp` export, `LyricsEditorDialog` (`Ctrl+L`, Faixa menu, command palette), TAB rendering of the first 2 lines under the rhythm marks (active track). Only `californication.gpx` has real lyrics; on-screen rendering not yet checked visually. MusicXML lyrics round-trip (`<lyric>`, voice 1; reader ignores `<extend>`/elisions and closes gaps).
   10. ~~GP3/GP4/GP5 grace notes & fingerings~~ **done** (reader only; no binary writer exists). No fixture contains them: decoding covered by `GraceFingeringBytesTest` (hand-built bytes); GP3 byte order follows the public spec, unverified on a real file.
   11. ~~Compose 1.13 `Slider`/`BasicTextField` migration~~ **done**: `ui/ValueSlider.kt` wraps `SliderState` (value re-synced each composition) for all 5 sliders; palette beat-text field on `TextFieldState`. Seek slider checked on AVD; mixer/BPM/automation sliders and the text field only compile-checked.
   12. ~~Compose UI tests~~ **done**: desktop `runComposeUiTest` (`org.jetbrains.compose.ui:ui-test`) in `composeApp/src/desktopTest`, run by `:composeApp:desktopTest` (now part of the gate). No Android instrumented tests.
   13. ~~Manual bar widths~~ **done**: `MasterBar.widthScale` (0.5–3), "Larguras" chip drag handles at barlines (mouse + touch, one undo step) + Inspector "Largura do compasso" −/+/Padrão; persisted in `.gp` as GuitarCRAFT-specific `<GcBarWidth>`. Drag verified on AVD tablet (`TabViewBarWidthDragTest` guards the mode-switched-on case). Unverified: whether other apps tolerate `<GcBarWidth>`.
   14. ~~Piano grand staff~~ **done**: `Track.grandStaff` (Inspector Faixa chip "Pauta dupla (piano)" + command palette, one undo step), split at middle C (`isBassStaffPitch`), brace + treble/bass clefs/keys/time sigs on screen, SVG and PDF; `.gp` `<GcGrandStaff/>`. Checked on AVD phone. PNG export and desktop print draw it too (print not tried on paper). Multirest drawn on both staves (screen + PNG; SVG/PDF/print have no multirests). GP7/8 two-staff tracks merge staff 2 voices into the track and set the flag (unverified on a GP-authored file; GPIF piano pitch properties are not decoded, only string/fret). Not done: no MusicXML multi-staff; no cross-staff beams.
   15. ~~Fret position optimizer~~ **done**: `edit/FretOptimizer.kt` (Viterbi: chord span + high-fret penalty + hand movement), `ScoreEditor.optimizeFingering(selectionOnly)` one undo step, menu Faixa + command palette. Ties, hammer-on/pull-off and shift/legato slides stay on one string; notes with grace/trill/harmonic stay put. Pitch preserved on every fixture (`FretOptimizerTest`).
   16. ~~Per-track amp/pedalboard~~ **done**: `Track.fx` (3-band EQ, overdrive, reverb) in `TrackFxProcessor` (WAV export + Android live chain, folded to mono); desktop live playback applies reverb only (CC91), the Inspector says so. `.gp` `<GcTrackFx>`. Not listened to; Android reverb CPU cost unmeasured.
   17. ~~Craft family readiness (non-Rust parts)~~ **done (2026-12-07)**: generated test fixtures (no third-party song files; `core/src/jvmTest/.../fixtures/`), bundled `sample.gp` = our Greensleeves arrangement (`SampleScoreTest` checks the bytes), `ATTRIBUTION.md`, `tr()` translation layer with English keys + pt-BR table (`docs/translations.md`; UI follows device language, non-pt shows English, not checked visually in English), `:cli` module with `guitarcraft-cli mcp` read/write-root automation server (`docs/automation.md`, not tried with a real MCP client), borrowed feature names renamed (`docs/feature-names.md`). Draft RFC: `docs/craft-family-rfc-draft.md` (not sent). Owner decisions: purge old song files from git history?; send the RFC?; trademark register search.
   - Owner-only (not code): Android signing keystore + 4 GitHub secrets; manual device checks (pinch zoom, audio quality, SAF save, mic tuner, tablet landscape).
4. **Optional Wave 5 — Remaining GP8 Pro Feature Gaps & Tech Debt (detail):**
   - **Done post-`v2.1.0`:** double-dotted durations (`Beat.isDoubleDotted`, `Beat.augment` x7/4) and forced accidentals (`Note.forcedAccidental`, palette `..`/`Acc`), fretboard uses `track.fretCount`, mouse drag / Shift+click / touch long-press range selection on `TabView`. Open caveats: GPIF persists forced accidentals as `<Note><Accidental>` (element name is a best guess, not verified against GP-authored files); MusicXML import turns every `<accidental>` into a forced accidental; no keyboard shortcuts yet for `..`/`Acc`.
   - **Notation & Score Model:** Free Time bars, Anacrusis (pickup bars), custom barlines, Piano Grand Staff multi-staff rendering, dedicated Lyrics Editor panel, Design Mode manual bar width handles.
   - **Formats & Audio:** Per-track Amp/Pedalboard DSP (EQ, overdrive, reverb), GP5 binary reader/writer support for grace notes & fingerings (keeping `remainingBytes == 0`). (MusicXML round-trip for `BarDirection`/`GraceNote`/fingerings: done post-`v2.1.0`.)
   - **Free Tuning Editor (deferred, user-requested 2026-12-07):** Inspector `Afinação` only offers fixed `MusicTheory.TUNING_PRESETS` (guitar 6/7, bass 4/5, cavaquinho, ukulele soprano/baritone, mandolin). Add a per-string editor in `InspectorPanel.kt`: string count (1–10, add/remove), per-string pitch spinner (note + octave, MIDI 0–127), "save as custom" list persisted via `AppPreferences`. Apply through existing `onUpdateTrack(strings = ...)` → `ScoreEditor.updateCurrentTrack`. Rules: keep `Track.strings` index-ordered high→low by string number, **not** sorted by pitch (re-entrant tunings like ukulele G4 must survive; see `Gp7WriterTest.roundTripsReEntrantFourStringTunings`); when string count shrinks, decide whether to drop or block notes on removed strings (undoable via `CommandStack`).
   - **UI & Quality:** Multi-voice copy/paste (`V1–V4`), automatic finger positioning optimizer, Compose UI instrumented tests, and cleanup of Compose 1.13 deprecation warnings (`Slider` → `SliderState` and `BasicTextField` → `TextFieldState` need semantic migration; `compose.desktop.currentOs` has no OS-neutral replacement; unused `runCatching` warnings already fixed).
