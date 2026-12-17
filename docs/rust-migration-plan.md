# GuitarCraft — Rust migration plan

Status: **Phase 0 started** (2026-12-10): the workspace is in `rust/`, with `model`, `testkit` and the GP3/GP4/GP5 readers of `gp-format`. Goal: rewrite GuitarCraft in Rust on the shared Craft stack (`storytold/craft-libs`, egui, AccessKit) so it can apply to join the Craft apps as a member. RFC-0115 was closed because the Kotlin app cannot share code with the suite; a Rust rewrite removes that reason.

Facts below were checked on 2026-12-09 against `storytold/soundcraft`, `storytold/stencilcraft`, `storytold/craft-libs`, `storytold/craft-contrib`, `storytold/craft-fonts` and `storytold/craft-i18n`. Re-check them before each phase: the Craft repositories move fast.

---

## 1. What we start from

| Area | Kotlin today | Lines (main) |
| --- | --- | ---: |
| Model, theory | `model/`, `theory/` | ~480 |
| Formats | GP3/GP4/GP5, GPX (BCFZ/BCFS), GPIF read/write, `.gp` ZIP, MusicXML/.mxl read/write, JSON tab, ASCII | ~6,000 |
| Notation layout | `ScoreLayoutEngine`, `MultirestGrouper`, `PercussionMap` | ~760 |
| Renderers | `TabView` (screen), `ScoreSvgWriter`, `ScorePdfWriter`, `ScorePngExporter` (+2 platform actuals), `DesktopScorePrinter` | ~9,900 (mostly the same drawing written five times) |
| Editing | `ScoreEditor`, `ScoreTools`, `FretOptimizer`, `FretInputBuffer` | ~2,370 |
| Audio | `ScoreSequencer` (960 PPQ), `WavAudioRenderer`, `TrackFxProcessor`, `MidiWriter`, waveform, desktop Gervill/SF2 player, Android Karplus-Strong player, backing track | ~3,900 |
| Tools | YIN `PitchDetector`, metronome + mic capture (2 platforms) | ~900 |
| UI | `App.kt`, palette, inspector, docks, 13 dialogs, icons, i18n table | ~12,000 |
| CLI | `guitarcraft-cli mcp` with read/write roots | ~280 |
| Tests | 199 tests, generated fixtures (`ScoreGenerator`, `GpBinaryWriter`, `GpxContainerWriter`) | ~7,700 |

Invariants that must survive the port: exact byte consumption for GP3/GP4/GP5 (`remainingBytes == 0`), GPX BCFS directory traversal from sector 1, GPIF low-to-high string order vs. model high-to-low, round-trip of `.gp` including our `<Gc*>` elements, generated (never third-party) test media, clean room (AGENTS.md §1).

## 2. What the Craft stack gives us, and what it does not

**Reuse from craft-libs** (one shared `rev`, listed per crate in `[workspace.dependencies]`, as SoundCraft and StencilCraft do):

| Need | Crate | Fit |
| --- | --- | --- |
| `.gp` and `.mxl` containers | `craft-zip` (bounded reader, deterministic writer) | good |
| GPIF and MusicXML | `craft-xml` (bounded tree, pull reader, writer, no DTD/entities) | good |
| GP3–GP5 strings | `craft-codepage` (`cp1252`) | good |
| MIDI export | `craft-midi` (`write_timed_smf`, format 1) | good |
| SVG / PNG / WAV export | `craft-svg`, `craft-png`, `craft-audio` (PCM encode) | good |
| PDF export | `craft-pdf` `write` feature (krilla) | **unverified**: test it with an embedded SMuFL font first |
| SF2 | `craft-sf2` (reader only: samples + preset regions) | reader only; we write the sampler |
| Effects | `craft-audio-dsp` (biquad, FFT, resample, pan) | EQ/reverb building blocks |
| UI | `craft-ui` (contract, widgets, panels, canvas, shell), `craft-menu`, `craft-keymap`, `craft-theme`, `craft-settings`, `craft-dialogs`, `craft-host` | the app shell and every panel |
| Text | `craft-i18n` + `i18n-build`; catalogs in `storytold/craft-i18n` (`locales/pt-br/` already exists) | replaces `Tr.kt` |
| Automation | `craft-mcp-server`, `craft-control`, `craft-automation` | replaces our `:cli` MCP code |
| Updates/release | `craft-update`, `storytold/craft-common-actions` (`gate.yml`, `release.yml`) | replaces our workflows |

**Not in the stack — we write it** (and may later offer it to craft-libs under RFC-0010, whose interoperability exception covers file-format parsers):

- GP3/GP4/GP5 readers, GPX BCFZ decompressor + BCFS file system, GPIF reader/writer. Nothing named bcfz, gpif or Guitar Pro exists in craft-libs.
- Notation model and layout (beams, tuplets, TAB, voices, effects, grand staff, multirests). `craft-score` only writes simple MusicXML/SVG from a 16th-note grid; it cannot carry our model.
- Real-time audio: no shared device crate. SoundCraft uses a storytold fork of `cpal` (+ `midir`) inside its own `soundcraft-playback` crate; we do the same. Sequencer, SF2 sampler, Karplus-Strong voice, metronome and the YIN tuner are ours.
- A SMuFL font: `craft-fonts` has 42 families and **no music font**. Fonts must live there, not in the app (house rule 3). Bravura (OFL-1.1, unmodified) has to be added to `storytold/craft-fonts` by PR first.

**Platforms:** Craft apps ship Windows (x64/x86/arm64), macOS, Linux, FreeBSD and web/wasm. **No Craft app or crate targets Android**, and no RFC plans mobile. This is the largest open question (see §3).

## 3. Decisions before any code

| # | Decision | Who | Options / recommendation |
| --- | --- | --- | --- |
| D1 | **Android** | owner + maintainers | (a) Drop Android in the Rust app and keep the Kotlin Android build on maintenance until (c). (b) Be the first Craft app on Android via eframe `android-activity` + cpal AAudio + our own packaging — needs an RFC, and it is real risk. (c) Revisit when the suite plans mobile. **Decided (2026-12-10): (a), desktop first;** the Kotlin Android app gets fixes only. (b) stays possible as a later RFC. |
| D2 | Repository home | maintainers | Stay at `walterfr/GuitarCraft` or move to `storytold/guitarcraft`. No written rule; every current app is under `storytold`. Ask before Phase 1. |
| D3 | Name | owner | **Decided (2026-12-09): `GuitarCraft`**, following `SoundCraft`, `StencilCraft`. Crates `guitarcraft-*`, binaries `guitarcraft` / `guitarcraft-cli`, i18n file `guitarcraft.tsv`. |
| D4 | Licence | owner | **Decided and applied (2026-12-09): `MIT OR Apache-2.0`**, like the Craft apps: `LICENSE-MIT` + `LICENSE-APACHE` at the root, README and NOTICE updated. |
| D5 | Bravura in craft-fonts | craft-fonts maintainers | PR adding `bravura/` (OFL-1.1, unmodified, version 1.482, `ATTRIBUTION.md` row). Blocks the screen renderer and every export. |
| D6 | Kotlin app during the port | owner | **Decided (2026-12-13): no freeze.** The Kotlin app keeps getting features; each one also goes on the Rust port's list, and the differential tests (§6) follow the Kotlin app as it changes. |
| D7 | Admission timing | owner | Recommend: open the new-app RFC once Phase 5 runs on desktop (maintainers can try it), not before. |

Suggested message to the maintainers (on the related-projects PR or a new discussion), after D1 is settled by the owner: "We plan a Rust rewrite on craft-libs; is Android acceptable as a later RFC, and should the repository move under storytold?"

## 4. Target layout

Same shape as SoundCraft/StencilCraft: edition 2024, resolver 3, `crates/*`, `apps/*`, `xtask`, layers checked by `cargo xtask layers` (nothing below the UI layer may depend on egui, eframe, winit or rfd).

```text
guitarcraft/
├── Cargo.toml                # workspace; craft-libs crates at one rev
├── AGENTS.md                 # generated craft-agents block + "This repository"
├── ATTRIBUTION.md  NOTICE  LICENSE-MIT  LICENSE-APACHE  README.md  ROADMAP.md
├── clippy.toml  rustfmt.toml  .cargo/config.toml (xtask alias)
├── contributors/             # people.toml (only with each person's consent)
├── crates/
│   ├── model/        L1  Score, MasterBar, Track, Bar, Voice, Beat, Note, effects, lyrics, theory (scales, chords, tunings, GM)
│   ├── gp-format/    L2  GP3/GP4/GP5 readers, GPX (BCFZ+BCFS), GPIF read/write, .gp ZIP     ← candidate for craft-libs
│   ├── formats/      L2  MusicXML/.mxl read/write, JSON tab, loader (sniffing)
│   ├── notation/     L3  layout engine, multirests, percussion map, grand staff split
│   ├── render/       L3  one display list (glyphs, lines, curves, text) from a layout
│   ├── export/       L4  SVG / PDF / PNG / MIDI / WAV / ASCII TAB writers from the display list and sequence
│   ├── edit/         L4  editor, cursor, selection, undo stack, tools, fret optimizer, fret input buffer
│   ├── playback/     L4  sequencer (960 PPQ), mixer, SF2 sampler, Karplus-Strong, track fx, metronome, cpal I/O, backing track
│   ├── tuner/        L4  YIN pitch detection + mic capture
│   ├── engine/       L5  document + command registry (ids, labels, menu paths, shortcuts, enabled, run)
│   ├── ui-egui/      L6  score canvas (+ AccessKit nodes), palette, inspector, docks, dialogs
│   └── testkit/          fixture generators (port of ScoreGenerator, GpBinaryWriter, GpxContainerWriter)
├── apps/
│   ├── guitarcraft/      eframe GUI
│   └── guitarcraft-cli/  headless commands + `mcp` (requires --automation-read-root/--automation-write-root)
├── xtask/                ci = fmt, clippy -D warnings, test, doctest, assets, layers (+ wasm later)
├── packaging/            WiX MSI, portable ZIP, macOS dmg, AppImage/deb/rpm via craft-common-actions
└── docs/
```

The biggest structural gain: today the score is drawn five times (screen, SVG, PDF, PNG, print). In Rust, `notation` → `render` produces one display list, and the screen canvas, every exporter and printing (through PDF) consume it.

## 5. Kotlin → Rust map

| Kotlin | Rust crate | Notes |
| --- | --- | --- |
| `model/ScoreModel.kt`, `model/Lyrics.kt`, `theory/MusicTheory.kt` | `model` | `Rational`, `Duration::from_gp_value`; no panics on bad input |
| `io/gp5/BinaryReader.kt`, `io/gp5/Gp5Reader.kt`, `io/gp4/Gp3Gp4Reader.kt` | `gp-format` | little-endian cursor returning `Result`; `craft-codepage` for strings; keep the v5.00/v5.10 rules in AGENTS.md §5 |
| `io/gpx/GpxReader.kt`, `io/gpif/*`, `io/gp7/*` | `gp-format` | BCFZ LZ + BCFS from sector 1; `craft-xml`, `craft-zip` |
| `io/musicxml/*`, `io/json/*`, `io/xml/SimpleXmlParser.kt`, `io/ScoreLoader.kt` | `formats` | drop our XML and JSON parsers (`craft-xml`, `serde_json` or craft-libs `jsonc`) |
| `export/ScoreAsciiWriter.kt` | `export` | text only, but needs the tuplet spans and percussion map of `notation` |
| `layout/*` | `notation` | |
| `app/TabView.kt` (drawing part), `export/ScoreSvgWriter.kt`, `ScorePdfWriter.kt`, `ScorePngExporter*.kt`, `DesktopScorePrinter.kt` | `render` + `export` | one display list; printing = PDF + `craft-print` |
| `edit/*` | `edit` | commands become `engine` command ids |
| `audio/ScoreSequencer.kt`, `TrackMixState.kt`, `PlaybackFeatures.kt`, `TrackFxProcessor.kt`, `WavAudioRenderer.kt`, `WavWaveformAnalyzer.kt`, `ScoreAudioPlayer.*`, `BackingTrackPlayer.*` | `playback` (+ `export` for WAV) | one synth path for desktop and offline render; `craft-sf2` samples |
| `audio/MidiWriter.kt` | `export` | `craft-midi` |
| `tools/PitchDetector.kt`, `AudioToolsEngine.*` | `tuner` (+ metronome in `playback`) | cpal input |
| `app/App.kt`, `ui/*`, `tools/ToolsPanel.kt`, `app/MixerPanel.kt` | `ui-egui` | craft-ui components; menus/shortcuts from `engine` commands |
| `i18n/*` | `storytold/craft-i18n` `locales/*/guitarcraft.tsv` | English keys already; pt-BR table converts to TSV |
| `app/AppPreferences*.kt` | `craft-settings` | recent files, SoundFont path, paper theme, language, custom tunings |
| `app/SmuflFont*.kt`, `ui/StudioIcons.kt` | `ui-egui` + craft-fonts Bravura | icons redrawn as vector paths or craft-ui icons |
| `cli/*` | `apps/guitarcraft-cli` | `craft-mcp-server` |
| `androidApp/*` | — | see D1 |

## 6. How we keep behaviour identical (differential testing)

1. **Port the fixture generators first** (`testkit`): the Rust `ScoreGenerator`/`GpBinaryWriter`/`GpxContainerWriter` must produce byte-identical files to the Kotlin ones (compare SHA-256 of each of the 12 fixtures). From then on both implementations read the same bytes.
2. **Canonical score dump.** Add to the Kotlin CLI (last Kotlin feature) a `dump-score <file>` command that prints the parsed `Score` as canonical JSON (sorted keys, fixed number format). The Rust CLI gets the same command. A test compares both dumps for every fixture, and an optional job compares them over the external corpus (`GUITARCRAFT_CORPUS_DIR`, 470 files: `.gp5` 68/68, `.gpx` 2/2, `.gp4` 199/200, `.gp3` 195/200 today — Rust must not do worse).
3. **Layout dump.** Same idea for `ScoreLayoutEngine` output (bar x positions, beam groups, staff steps) rounded to 0.01.
4. **Sequence dump.** MIDI event list from `ScoreSequencer` (tick, kind, channel, key, value) must match exactly.
5. **Port every Kotlin test** whose behaviour still exists; keep the `remainingBytes == 0` assertions. Add `craft-testkit` hostile-input hammering to every reader (house rule: never crash, bounded allocations).
6. Visual checks for render/export: compare PNGs from both apps at the same zoom with a tolerance; review by eye per phase.

## 7. Phases

Each phase ends green on `cargo xtask ci` and its exit check. Phases 1–4 are headless (rule 14: every feature works without the GUI), so they can run in parallel worktrees per AGENTS.md §8.

| Phase | Work | Exit check | Size |
| --- | --- | --- | --- |
| 0. Decisions & bootstrap | D1–D7; Bravura PR to craft-fonts; repo, workspace, `xtask`, CI via `craft-common-actions/gate.yml`, AGENTS block, clippy deny set (`unwrap_used`, `expect_used`, `panic`, `todo`, `unimplemented`, `unreachable`), licences, empty crates with layers | CI green on an empty workspace | S |
| 1. Model + formats | `model`, `gp-format`, `formats`, `testkit`; Kotlin `dump-score` | 12 fixtures byte-identical; score dumps equal on fixtures and corpus; hostile-input tests | L |
| 2. Notation + render + export | `notation`, `render`, `export` (SVG, PDF, PNG, MIDI, ASCII) | layout dumps equal; SVG/PDF/PNG reviewed against Kotlin output; PDF opens in 3 viewers | L |
| 3. Editing engine + CLI | `edit`, `engine` command registry, `guitarcraft-cli` (open, convert, export, edit commands, `mcp`) | ported `ScoreEditorTest`/`ScoreToolsTest`/`FretOptimizerTest`; every command runnable from CLI and MCP | M |
| 4. Playback + tuner | `playback` (sequencer, SF2 sampler on `craft-sf2`, Karplus-Strong, fx, metronome, count-in, loop, speed ramp, backing track), WAV render, `tuner` | sequence dumps equal; WAV renderer tests ported; latency and CPU measured on Windows/macOS/Linux | L |
| 5. Desktop UI | eframe app on craft-ui: score canvas with AccessKit nodes per bar/beat/note, palette, inspector, fretboard/piano/drums docks, mixer, command palette, all dialogs, menus/keymap from commands, settings, drag and drop, i18n via craft-i18n (pt-BR TSV) | kittest tests for each panel; keyboard-only walkthrough; contrast checks in both themes; side-by-side with Kotlin app | XL |
| 6. Packaging & release | `craft-common-actions/release.yml`: MSI + ZIP (Windows), dmg (macOS), AppImage/deb/rpm/tar.gz; `craft-update`; file associations | signed artefacts install and open the sample; Kotlin `.gp` files open unchanged | M |
| 7. Admission | new-app RFC in craft-contrib (7-day period); register with artcraft-services when accepted | RFC merged | S |
| 8. Android (only if D1 = b) | eframe android-activity, cpal AAudio, SAF file access, touch UI | APK runs on the Lenovo tablet and AVD | L |
| 9. Kotlin sunset | last Kotlin release with a notice; archive or keep Android-only (per D1); user notes (settings do not migrate automatically, files do) | — | S |

Sizes are relative (S < M < L < XL); Phase 5 is the largest because the Compose UI (~12k lines) is rebuilt, not translated.

## 8. Risks

- **Android** (D1): no precedent in the suite; may block membership or split the product.
- **Score canvas accessibility**: AccessKit needs a node tree for a drawn score (bars, beats, notes with names like "Bar 3, beat 2, fret 5 on string 2"). No Craft app has done this for music; budget design time in Phase 5.
- **Real-time audio**: Gervill (desktop) gave us a full GM synth for free; the Rust app needs its own SF2 sampler with envelopes, loops, pitch bend and reverb. Quality and CPU are unknown until measured.
- **PDF with SMuFL glyphs** through `craft-pdf`/krilla: unverified.
- **Moving target**: craft-libs changes often and the UI framework is migrating (branch `next`); pin one `rev` and move it in its own PR.
- **Two codebases** during the port: Kotlin features are not frozen (D6), so the reference keeps moving; every Kotlin feature adds to the port.
- **Clean room**: the GP readers are re-implemented from our own Kotlin (ours) and public specs; do not consult other projects' Rust code beyond what AGENTS.md §1 allows.

## 9. First concrete steps

1. ~~Owner decides D6~~ **done** (no freeze; D1, D3 and D4 were already decided).
2. Ask maintainers D2 (and D1 if Android is wanted) — one comment, after step 1.
3. ~~Open the Bravura PR in `storytold/craft-fonts`~~ **done**: [storytold/craft-fonts#84](https://github.com/storytold/craft-fonts/pull/84) (opt-in `fonts/music-manifest.txt`; waiting for review).
4. ~~Add `dump-score` to the Kotlin CLI and commit canonical dumps for the 12 fixtures~~ **done**: `fixtures/dumps/` (format in its README), guarded by `ScoreDumpTest`.
5. Bootstrap the workspace (Phase 0): **done in `rust/`** for the workspace, `xtask`, lints, `model`, canonical Craft `AGENTS.md` rules, and CI (`Rust Gate` in `.github/workflows/ci.yml`, cached via `Swatinem/rust-cache@v2`) running `cargo xtask ci`. Phase 1 is done: `testkit` (all 12 fixtures byte-identical), `gp-format` (GP3/GP4/GP5, `.gpx` and `.gp` readers, equal to the Kotlin dumps; `.gp` writer) and `formats` (JSON tab, MusicXML/.mxl read and write, loader; equal to the Kotlin app on the hand-written samples in `fixtures/formats/` and on every fixture saved as MusicXML and read back). Phase 2 is done for headless vector & raster export: `notation` (layout, multi-bar rests, drum map; layouts equal to the Kotlin engine to the bit on every fixture and sample), `render` (the page display list of the Kotlin `ScoreVectorRenderer`) and `export` (SVG, PDF and text tablature byte-identical to the Kotlin files, plus stacked RGBA PNG export via `craft-png`). Phase 3 is done: `edit` (editor, bar tools, fret optimizer, two-digit fret input; the Kotlin editor, tools, optimizer and fret-input tests ported), music theory in `model`, `engine` (open document, 8 export formats `.gp .musicxml .mid .wav .txt .svg .pdf .png`, plus a registry of 99 commands with ids, labels, menus, shortcuts, typed arguments and an enabled check) and `guitarcraft-cli` (`dump-score`, `info`, `convert`, `commands`, `edit`, and `mcp` with the Kotlin tools plus `list_commands` and `edit`, confined to the two roots). The external corpus (2026-12-13, the 470-file sample of `CorpusStressTest`): the Rust `dump-score` equals the Kotlin one on all 464 files both apps read (`.gp5` 68/68, `.gpx` 2/2, `.gp4` 199/200, `.gp3` 195/200), the same 6 files fail in both, and every file that reads also exports to `.svg`, `.pdf`, `.txt`, `.gp` and `.musicxml` without error. Phase 4 (headless + Windows live playback): `playback` (960 PPQ sequencer, mix state, speed trainer and time formatting, MIDI writer, offline Karplus-Strong WAV renderer, per-track fx, backing-track waveform peaks) and `tuner` (YIN detector, tuning presets); `.mid` and `.wav` match Kotlin byte-for-byte (`MID_SHA256SUMS.txt`, `WAV_SHA256SUMS.txt`); live playback adds a `Synth` trait with `Sampler` (`craft-sf2`) and `PluckSynth`, per-channel `TrackFxProcessor` routing in both synths and `Player`, pull-based `Player` (transport, seek, A–B loop, tempo scale, count-in, metronome, mute/solo/volume, speed trainer, backing track playback) and `guitarcraft-cli play` on storytold's `cpal`. Measured on Windows 11 (WASAPI, 48 kHz, 481-frame callbacks): 32 ms output latency, 0.17 % of real time on average for the plucked-string synth and 0.04 % for the sampler, under 1 % in the slowest callback; left for Phase 4: macOS and Linux audio measurements. Phase 5 (Desktop UI feature-complete in `apps/guitarcraft`): interactive score view (click-to-seek, cursor, selection, dark/light paper, zoom, AccessKit names), editing palette (`V1`–`V4`, durations, effects, bends, harmonics), inspector (song + track + grand staff + tuning), bottom docks (`Fretboard`, `Piano`, `Drum pads`, `Global view`, `Mixer`), tools panel (transport, backing track, tuner, metronome), modal dialogs (all 10 closing on single Escape including `ChordLibrary`), `CommandPalette`, desktop printing (`File -> Print…` / `Ctrl+P` over `craft-print`), `craft-i18n` EN + `pt-BR` catalog (`Language` menu, persisted in settings), opt-in runtime `CRAFT_FONTS_DIR` `Bravura.otf` font loader (`fonts.rs`), drag-and-drop (`DropVeil` + `OsFile` routing scores with unsaved-changes guard, `.sf2` SoundFonts, and backing audio), and headless `egui_kittest` tests (`ui_tests.rs`, zero ignored tests). Left for Phases 5–7: Bravura SMuFL glyph rendering (`storytold/craft-fonts#84` open), manual Narrator/visual side-by-side audit, macOS/Linux live playback measurements, and new-app RFC in `craft-contrib`. Phase 6 (Desktop packaging & self-update): workspace SemVer `2.4.0-alpha.1`, `guitarcraft-cli --version` (`-V`), Windows icon/VERSIONINFO `build.rs` (`winresource`), `AppSpec::icon`, `craft-update` UI integration (`Help -> Check for Updates…`, `Automatic Update Checks`, persisted `Prefs::check_updates`), WiX v5 MSI (`packaging/windows/guitarcraft.wxs` + `package.ps1` with `.gp*`/MusicXML `OpenWithProgids` and portable ZIP), Linux `.desktop`/AppStream/MIME/`nfpm.yaml`/`package.sh` (`.tar.gz`/`.deb`/`.rpm`), macOS `Info.plist.in`/`package.sh` (`.app`/`.dmg`), and release workflow automation in `.github/workflows/release.yml`. UI Parity Round 1 (Waves 1–3): Studio toolbar with vector icons (`IconKind`), LCD readout card, tuning badge, track chips, interactive backing-track waveform bar (`studio_bar.rs`), full 8-section scrollable editing palette (`edit_palette.rs`), and 2-tab Studio Inspector (`Song` + `Track` + FX pedalboard/transpose/track management in `panels/inspector.rs`). UI Parity Round 2 (Waves 4–5): chord-diagram header strip, multi-track mode (+ Focus active track veil), horizontal continuous mode, and Design Mode bar-width drag handles in `score_view.rs`; interactive Global View matrix (`panels/global_view.rs`) with section markers, loop/playhead highlighting, track swatches and note-density fill bars; painted visual Drum Pad cards (`panels/drums.rs`); CentsMeter gauge + target string pills (`tools.rs`); and thread-safe `i18n::tr` (`i18n.rs`) with expanded `pt-BR.tsv` (247 entries) wired across dock tabs, editing palette sections, and inspector tabs/sections.
