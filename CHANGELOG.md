# Changelog

All notable changes to **GuitarCRAFT** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.0] - 2026-12-06

### Added
- **Core Data Model & Theory (`:core`):**
  - Pure-Kotlin KMP `ScoreModel` (master bars, tracks, voices, beats, notes, rational timing, effects) targeting JVM and Android with zero JVM/Android leaks in `commonMain`.
  - `MusicTheory` with 12 scale patterns, 38 chord shapes, General MIDI instrument map, and tuning presets.
- **File Format Readers & Writers:**
  - `ScoreLoader` unified detector supporting `.gp3`, `.gp4`, `.gp5` (`v5.00` & `v5.10`), `.gpx` (`BCFZ`/`BCFS`), `.gp` (ZIP/GPIF), `.musicxml`/`.xml`, `.mxl`, and `.json`.
  - `Gp3Gp4Reader` and `Gp5Reader` binary parsers verified to exact EOF (`remainingBytes == 0`) on checked-in fixtures.
  - Clean-room `GpxReader`, `GpifReader`/`GpifWriter`, and `Gp7Reader`/`Gp7Writer` for `.gpx` and `.gp` import/export.
  - Pure-Kotlin `MusicXmlReader` (`.musicxml`/`.xml`/`.mxl` + pitch-to-string/fret fallback) and `MusicXmlWriter` (MusicXML 4.0).
  - Pure-Kotlin RFC 8259 `SimpleJsonParser` and `JsonTabReader` for offline local tab JSON imports.
  - `MidiWriter` exporting multi-track Standard MIDI Files (Format 1, 960 PPQ).
- **Layout, Rendering & Studio Workspace (`:composeApp`):**
  - `ScoreLayoutEngine` and Compose Canvas `TabView` with SIL OFL **Bravura** SMuFL notation glyphs, standard staff + TAB, chord diagrams, zoom, light-paper mode, multi-track view, A–B loop highlight, and auto-scroll.
  - Studio panels: `EditingPalettePanel`, `InspectorPanel`, `FretboardPanel`, `ChordLibraryDialog`, `GlobalViewPanel`, `MixerPanel`, and `ToolsPanel`.
- **Playback, Editing & Practice Tools:**
  - `ScoreSequencer` (960 PPQ with repeats, ties, bends, tempo changes) + `ScoreAudioPlayer` (Desktop Gervill + `.sf2` picker; Android 44.1 kHz Karplus-Strong plucked-string & percussion synth) + Speed Trainer & count-in.
  - `ScoreEditor` (`CommandStack` undo/redo, copy/paste beat/bar, transpose, bend presets) + 2-digit `FretInputBuffer`.
  - Chromatic `YinPitchDetector` tuner and standalone `MetronomePlayer` with Tap Tempo.
- **Packaging & Automation:**
  - Windows Desktop `.exe` distributable and `.msi` installer (`packageMsi`) with `.gp3`–`.gp` file associations and original app icon, plus Android debug APK build.
  - GitHub Actions CI (`ci.yml`) and tagged Release publishing (`release.yml`).
