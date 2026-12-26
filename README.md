# GuitarCraft

[![CI](https://github.com/walterfr/GuitarCraft/actions/workflows/ci.yml/badge.svg)](https://github.com/walterfr/GuitarCraft/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/walterfr/GuitarCraft)](https://github.com/walterfr/GuitarCraft/releases)
[![License: MIT OR Apache-2.0](https://img.shields.io/badge/License-MIT%20OR%20Apache--2.0-yellow.svg)](LICENSE-MIT)
[![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF.svg)](https://kotlinlang.org/docs/multiplatform.html)
[![Compose Multiplatform](https://img.shields.io/badge/Compose%20Multiplatform-1.13.0-4285F4.svg)](https://www.jetbrains.com/compose-multiplatform/)

Clean-room guitar tablature and standard score editor, player, and practice studio for the **desktop** (Windows, Linux, macOS) and **Android**.

The desktop app is written in **Rust** (egui, shared Craft libraries) and lives in [`rust/`](rust/README.md); it is a pre-release (`2.4.0-alpha.4` in `rust/Cargo.toml`). The Android app is written in **Kotlin** (Compose Multiplatform). The Kotlin desktop app is retired: `v2.3.0` was its last stable release, and its code stays only to run and test the interface that Android shares. Plan and status: [`docs/rust-migration-plan.md`](docs/rust-migration-plan.md).

---

## Key Features

- **Multi-format Score Interoperability (100% pure Kotlin in `:core`):**
  - **Import:** Guitar Pro `.gp3` (`v3.00`), `.gp4` (`v4.00`/`v4.06`), `.gp5` (`v5.00`/`v5.10`), `.gpx` (`BCFZ`/`BCFS`), `.gp` (ZIP/GPIF), MusicXML (`.musicxml` / `.xml` / compressed `.mxl`), and offline local tab JSON (`.json`).
  - **Export:** Guitar Pro `.gp` (`Gp7Writer` + `GpifWriter` with full Wave 3/4 round-trip), MusicXML 4.0 `.musicxml` (`MusicXmlWriter`), Standard MIDI `.mid` (`MidiWriter`), Vector **PDF 1.4** (`ScorePdfWriter`), **SVG** (`ScoreSvgWriter`), **high-DPI PNG** (`ScorePngExporter`), **ASCII Tab `.txt`** (`ScoreAsciiWriter`), and 44.1 kHz stereo **WAV** (`WavAudioRenderer`).
- **Notation & Tablature Rendering:**
  - Proportional layout engine (`ScoreLayoutEngine`) with system wrapping, beaming, tuplets (including custom ratios `3:2`, `5:4`, `6:4`, `7:4`, `9:8`), staff pitch mapping, and dedicated GM percussion notation (`PercussionMap` with cross/circle-cross/diamond/triangle drum heads + drum legend).
  - Voices 1 to 4 drawn on voice 1's time grid (stems up for voices 1 and 3, down for 2 and 4) and dynamics (`ppp` to `fff`) under the staff where they change, on screen, SVG, PDF, PNG and print. The `.txt` tab export merges voices 1 to 4, the lowest voice winning a shared string.
  - SMuFL **Bravura** notation glyphs (`Bravura.otf`), clefs, key/time signatures, stems, rests, **H-bar multirests**, **musical directions** (`D.C.`, `D.S.`, `Segno`, `Coda`, `To Coda`, `Fine`), bends, slides, hammer-ons/pull-offs, harmonics, vibrato, palm mute, **grace notes (cue frets & slashed noteheads)**, **left/right-hand fingerings (`T/1-4`, `p/i/m/a/c`)**, repeats, chord diagrams, zoom, persistent light-paper mode, **Focus Active Track**, **Horizontal Continuous Layout**, and multi-track view.
- **960 PPQ Playback, Backing Track & Mixer Engine:**
  - **Desktop:** plucked-string synthesizer or your own `.sf2` SoundFont, SoundFont setup guide, native **OS printing (`Ctrl+P`)**, fullscreen (`F11`), and drag-and-drop (`.gp*`, `.musicxml`, `.mxl`, `.json`, `.sf2`, `.wav`).
  - **Android:** 44.1 kHz Karplus-Strong plucked-string & multi-drum synthesizer (`AudioTrack`).
  - **Beat Automations, Grace Notes & Directions:** `ScoreSequencer` follows `D.C.` / `D.S.` / `Coda` / `Fine` navigation, `MidiEvent.TempoChange` mid-song automations, pre-beat/on-beat grace notes, volume scaling, and tremolo/whammy pitch ramps.
  - Synchronized **Backing Track** playback (`BackingTrackPlayer` + `BackingWaveformBar` visual peak scrubber with seek, volume & ms offset sync), recent files history, Transport LCD, A–B loop highlighting, Speed Trainer, count-in, playback metronome, and per-track Mute/Solo/Volume mixer.
- **Tablature Editor, Rhythm Tools & Interactive Studio Views:**
  - Studio vector icons (`StudioIcons`) on transport/docks plus **Bravura SMuFL** glyph buttons in `EditingPalettePanel` (all 6 slide types, pickstrokes, brush, arpeggio, tapping, slap/pop, fade, staccato/accents, trill, tremolo picking, custom tuplets, grace/fingering controls, and beat text/lyrics).
  - Full cursor navigation (`ScoreCursor`), **Beat Range Selection (`Shift+Left/Right`, `Esc`, `Ctrl+X/C/V`, `Del`)** with range transpose, Undo/Redo (`CommandStack`), 2-digit fret entry (`FretInputBuffer`), **Command Palette (`Ctrl+E`)**, **Section Navigator** (`Alt+Left/Right` jump + inline marker editing), **Check Bar Duration (`F4`)**, **Complete/Reduce Rests**, **Bar Arranger**, **Scale Finder**, string shift (`Alt+Up/Down`), track reordering, **Graphical Bend Curve Editor** (`BendCurveEditorDialog`), **Whammy/Tremolo Bar Editor** (`WhammyBarEditorDialog`), **Beat Automation Editor** (`BeatAutomationDialog`), **Grace Note Editor** (`GraceNoteDialog`), **Chord Library** (38 shapes), interactive **Fretboard** (12 scales), **Piano Keyboard (`C2–B5`)**, **GM Drum Kit pads**, Inspector, and Global View matrix.
- **Practice Tools:**
  - Chromatic YIN pitch tuner (`YinPitchDetector`, `< 2` cents accuracy on guitar/bass presets) + sample-accurate standalone metronome with Tap Tempo.

---

## Supported Formats

| Format | Extension(s) | Import | Export | Notes |
|---|---|---|---|---|
| Guitar Pro 3 | `.gp3` | Yes | — | Binary v3.00 parser (`remainingBytes == 0` verified) |
| Guitar Pro 4 | `.gp4` | Yes | — | Binary v4.00/v4.06 parser (`remainingBytes == 0` verified) |
| Guitar Pro 5 | `.gp5` | Yes | — | Binary v5.00 & v5.10 parser (`remainingBytes == 0` verified) |
| Guitar Pro 6 | `.gpx` | Yes | — | Clean-room `BCFZ` decompressor + `BCFS` virtual FS + GPIF |
| Guitar Pro 7/8 | `.gp` | Yes | Yes | ZIP container + `<Staves>`/`<Properties>` GPIF XML |
| MusicXML | `.musicxml`, `.xml`, `.mxl` | Yes | Yes | `<score-partwise>` 4.0 + `.mxl` container + pitch-to-tab fallback |
| Local Tab JSON | `.json` | Yes | — | Multi-track, single-track, and root-array offline JSON parser |
| Standard MIDI | `.mid` | — | Yes | SMF Format 1 multi-track export (`960` PPQ) |
| Vector PDF / SVG | `.pdf`, `.svg` | — | Yes | Multi-page PDF 1.4 & stacked SVG sheet music + TAB (`A4`/`Letter`) |
| High-DPI PNG | `.png` | — | Yes | Cross-platform sheet music + TAB image (`ScorePngExporter`) |
| ASCII Tablature | `.txt` | — | Yes | Pure-Kotlin plain-text TAB with chord, direction & technique tokens |
| Stereo WAV Audio | `.wav` | — | Yes | Offline Karplus-Strong + drums PCM render (`44.1 kHz`, 16-bit stereo) |

---

## Architecture

```text
GuitarCraft/
├── core/                  # Pure Kotlin Multiplatform library (jvm + android)
│   └── src/
│       ├── commonMain/    # ScoreModel, MusicTheory, ScoreEditor, ScoreTools, ScoreLayoutEngine,
│       │                  # MultirestGrouper, ScoreSequencer, MidiWriter, WavAudioRenderer,
│       │                  # WavWaveformAnalyzer, PitchDetector, ScoreSvgWriter, ScorePdfWriter,
│       │                  # ScoreAsciiWriter, PercussionMap, ScoreLoader, Gp3Gp4Reader, Gp5Reader,
│       │                  # GpxReader, GpifReader/Writer, Gp7Reader/Writer, MusicXmlReader/Writer, JsonTabReader
│       └── jvmTest/       # unit, fixture and reference-dump tests
├── composeApp/            # Compose Multiplatform UI + KMP Android/Desktop audio & file engines
│   └── src/
│       ├── commonMain/    # GP8-style workspace, TabView (Bravura SMuFL), StudioIcons,
│       │                  # CommandPalette, BarCheck, ScaleFinder, WhammyBarEditor,
│       │                  # BeatAutomation, GraceNoteDialog, SectionNavigatorDialog,
│       │                  # BackingWaveformBar, ScorePngExporter, Piano, DrumKit, Mixer,
│       │                  # Palette, Inspector, Fretboard, GlobalView, ToolsPanel
│       ├── desktopMain/   # JVM Window, AWT dialogs, DesktopScorePrinter, Gervill/.sf2 (development and tests only)
│       └── androidMain/   # AudioTrack Karplus-Strong synth, MediaPlayer backing, mic tuner
├── androidApp/            # Dedicated AGP 9 Android application module (MainActivity, manifest, assets)
├── cli/                   # Kotlin headless CLI and MCP server (guitarcraft-cli: mcp, dump-score)
├── rust/                  # Rust workspace: model, formats, notation, render, export, edit, engine, playback, tuner, desktop app, CLI
├── fixtures/              # formats/ hand-written samples, dumps/ reference output for the Rust port; GP3-GPX test files are generated in code (core/src/jvmTest/.../fixtures/)
├── docs/                  # Rust migration plan, handoff notes, automation, translations, feature names
├── packaging/             # icons, Windows MSI, Linux and macOS packaging, community-app bundle
└── .github/workflows/     # CI (Linux + Windows MSI) & tagged Release automation
```

---

## Getting Started

### Prerequisites

- **JDK 17** (e.g. Eclipse Temurin or Microsoft OpenJDK 17)
- **Toolchain:** Gradle `9.9.3`, Kotlin `2.5.0`, Compose Multiplatform `1.13.0`, AGP `9.5.3`
- **Android SDK** (`compileSdk = 37.2`, `minSdk = 24`, `targetSdk = 36`) — set `ANDROID_HOME` or create a gitignored `local.properties` file:
  ```properties
  sdk.dir=C:\\Users\\<user>\\AppData\\Local\\Android\\Sdk
  ```

### Build, Test & Run

**Windows (PowerShell):**

```powershell
# Run core unit & fixture tests
.\gradlew.bat :core:jvmTest

# Test the interface shared with Android
.\gradlew.bat :composeApp:desktopTest

# Build Android Debug APK
.\gradlew.bat :androidApp:assembleDebug
```

**Linux / macOS:**

```bash
./gradlew :core:jvmTest :composeApp:desktopTest :androidApp:assembleDebug :cli:test
```

**Rust app** (Rust `1.95+`, from `rust/`; see [`rust/README.md`](rust/README.md)):

```powershell
cargo xtask ci                # fmt, clippy -D warnings, tests, crate layers
cargo run -p guitarcraft      # desktop app
cargo run -p guitarcraft-cli -- --version
..\packaging\windows\package.ps1   # Windows MSI and portable ZIP (needs WiX 5)
```

Optional external corpus stress test (`CorpusStressTest`): set `GUITARCRAFT_CORPUS_DIR` to a local folder of `.gp3`/`.gp4`/`.gp5`/`.gpx` files before running `:core:jvmTest`.

---

## Clean-Room Policy & Notices

GuitarCraft is developed strictly from open specifications and clean-room reverse engineering principles:

- No proprietary binaries, soundbanks (`.gpbank`), fonts, icons, or branding are extracted or bundled.
- No third-party copyleft source code is copied.
- See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for bundled open-source font attribution (**Bravura** SMuFL font under SIL Open Font License 1.1) and [AGENTS.md](AGENTS.md) for engineering conventions.

## Apoie o projeto

Se este projeto te ajudou, considere apoiar o desenvolvimento — qualquer contribuição ajuda a manter e melhorar o projeto:

- ❤️ [GitHub Sponsors](https://github.com/sponsors/walterfr)
- ☕ [Ko-fi](https://ko-fi.com/walterfr)
- ☕ [Buy Me a Coffee](https://buymeacoffee.com/walterfr)

### Pix (Brasil)

Escaneie o QR code no app do seu banco, ou use a chave **copia e cola** abaixo:

<img src="https://raw.githubusercontent.com/walterfr/UltraStarKaraokeMaker/main/docs/pix-qr.png" alt="QR Code Pix" width="200" />

```
00020101021126400014br.gov.bcb.pix0118walterfr@gmail.com5204000053039865802BR5915WALTER REBOUCAS6009FORTALEZA62070503***63045603
```

## Contributing & License

Contributions are welcome! Please read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request.
Dual-licensed under [MIT](LICENSE-MIT) or [Apache-2.0](LICENSE-APACHE), at your option. Required notices are in [NOTICE](NOTICE).
