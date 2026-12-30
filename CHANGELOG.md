# Changelog

All notable changes to **GuitarCraft** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

Tags `v2.4.0-alpha.1` to `v2.4.0-alpha.9` mark the Rust app's pre-releases (workspace version in `rust/Cargo.toml`); the Kotlin app has had no tag since `2.3.0`.

### Added
- **Score on screen, PNG and print (Kotlin):** lighter staff and string lines, a barline per staff, larger heads, longer stems, thicker beams, staff-high time signatures and larger plain fret numbers. The rhythm under the tablature shows only without standard notation, and tuplet numbers now also stand on the notation. Bends rise above the tablature, bar numbers stand on the barline, and printed pages hold more bars under a centred title.
- **Track bar (Kotlin):** `F8` shows one compact row per track (colour, name, eye, mute, solo, volume to 150 %) and one square cell per bar in the track colour, with bar numbers and section names that stay in place. Click a cell to go there, drag over cells or double click to select whole bars, or use the arrow keys. In the several-track score each eye shows or hides its track, and a click or drag on another track makes it current.
- **Voices 2 to 4 on the score (Kotlin and Rust):** drawn on voice 1's time grid, stems up for voices 1 and 3 and down for 2 and 4. Dynamics (`ppp` to `fff`) show under the staff where they change, on screen, SVG, PDF, PNG and print. The `.txt` tab export merges voices 1 to 4 into one set of columns; where two voices start a note on the same string, the lower voice is shown.
- **`fixtures/formats/json_voices.json`:** own fixture with voices 1 to 4 and dynamics, with reference dumps in `fixtures/dumps/`.
- **`guitarcraft-cli dump-score <file>`:** prints the parsed score as canonical JSON. `fixtures/dumps/` holds reference dumps, notation layouts and hashes of the SVG, PDF, text tab, MIDI, WAV and MusicXML output of every fixture and sample, checked by `ScoreDumpTest`; `GUITARCRAFT_WRITE_DUMPS=1` regenerates them.
- **Rust desktop app (`rust/`):** score view with cursor, selection, click-to-seek, light and dark paper, zoom, multi-track, focus-track and horizontal views, drum staff and chord diagrams; multi-bar rests and loop highlight; drag selection; voice-aware cursor; editing palette with frets up to 24 and `6:4` and `9:8` tuplets; Optimize selection; named custom tunings; drum pads that stack drums and toggle them off; inspector, fretboard, piano, drum pads, global view, mixer, dialogs and command palette; playback with the playhead kept across edits, metronome beats and a backing-track picker; `F11` full screen; printing, drag and drop, English and pt-BR UI, update check; lyrics, grace notes and fingerings drawn on screen, PNG and print; packaging scripts for Windows (MSI, ZIP), Linux and macOS, and a release workflow.
- **Track bar (Rust):** the Tracks page (`F8`) replaces the global view and the mixer: a row per track with visibility, mute, solo and volume, and a cell per bar in the track's colour, with section names, drag and keyboard selection of whole bars, and tracks hidden or shown in the multi-track score.
- **Several files open (Rust app):** each file has a tab, with a button for a new score at the right. New, Open, recent files and dropped files open another tab instead of replacing the score, and a file already open is shown again. `Ctrl+Tab` goes to the next tab and `Ctrl+W` closes one. Each tab keeps its mix, speed, loop, backing track and playhead, and what is copied in one can be pasted in another. Closing the window asks about every file with unsaved changes.
- **Pan, equalizer and master (Rust app):** each row of the track bar has a pan knob and a three-band equalizer, and the last row has the volume and the pan of all tracks together. They change while the score plays and are in the exported WAV. The equalizer is saved in the `.gp` file; volume, pan and master are not.
- **Rust `guitarcraft-cli`:** `dump-score`, `info`, `convert` (`.gp .musicxml .mid .wav .txt .svg .pdf .png`), `commands`, `edit`, `play`, `mcp` and `--version`.
- **Lyrics and drums on paper (Kotlin):** PNG and print draw two lines of lyrics under the tablature, and printed drum tracks have their staff above the tablature, as on screen.
- **D.C. al Coda (Kotlin and Rust):** a bar direction like the other jumps, on the score, in playback and in `.gp`, `.gpx` and MusicXML files; the readers dropped it.
- **Accessibility (Rust app):** the arrows, digits and Space work while the score has the focus; parameter windows keep the focus and give it back; panels, playback and errors are announced; repeated buttons have names of their own; the backing track waveform moves with the arrows.
- **Chinese, Japanese and Korean text:** in PDF (both apps; the PDF viewer supplies the glyphs) and in the Rust app's PNG (with fonts installed on the computer).
- **Notes left out (Kotlin and Rust):** opening a file with notes the score cannot hold (voices past the fourth, notes that fit no string, extra grace notes) says how many, in the apps and the CLIs; so does a MusicXML export for grace notes of drum tracks.
- **New version notice (Android):** once a day the app asks GitHub for a newer release and offers its download page; "Skip this version" silences it. The app now asks for the internet permission, used only for this.

### Changed
- **Main window (Rust app):** a score opens with the editing palette at its left, the inspector at its right and the tracks under all three, and the panels then open as you last left them; a narrow window opens with the tracks only. One toolbar holds the panels, zoom, undo, redo and print at the left, the transport with its display in the middle (first, previous, next and last bar are new) and the instruments and tools at the right. The palette is a grid of small buttons with the signs of notation. The file has a tab under the toolbar, File is in the menu bar, the inspector's two tabs fill its width, and a new track starts from the track list. The tracks replace the row of track buttons.
- **Dark and light (Rust app):** the dark window is darker, in neutral greys, and the highlight is the amber of GuitarCraft in both modes.
- **Paper (Rust app):** the score pages follow the light or dark mode of the system, as the window does. Choosing the other paper keeps it; choosing back follows the system again.
- **Tracks beside an instrument (Rust app):** the tracks page opens together with the fretboard, the piano or the drum pads, under them. "Hide panels" closes them all.
- **Piano (Rust app):** its keys go from B0 to E6 and hold every note of a bass or a 24-fret guitar; they went from C2 to B5.
- **The desktop app is the Rust one:** the Kotlin desktop app is retired, and releases no longer have its JAR or installer. `v2.3.0` was its last stable release. The Android app stays in Kotlin. The Rust installer does not remove an installed Kotlin version; uninstall that one yourself.
- **SVG and PDF (Kotlin and Rust):** show lyrics under the tablature, grace notes, fingerings and the drum staff, as the Rust score view and PNG do.
- **Score layout (Kotlin and Rust):** beats widen so that lyrics do not touch, and a bar starts farther right when grace notes, fingerings or several accidentals stand before its first notes.
- **Score pages:** SVG, PDF, PNG and print (Kotlin and Rust) hold more music on a page, under a centred title. Staff lines are thin, each staff has its own barlines, and heads, stems, beams, clefs, time signatures, rests and accidentals are larger and drawn in proportion. Fret numbers are plain and stand in a break of their line, the rhythm shows under the tablature only when there is no staff above it, tuplets are marked on the staff, bends end above the tablature, and the marks over a system stand in rows that do not overlap. The Rust score view shows the same drawing.
- **Theme (Rust app):** the window follows the light or dark mode of the system. On a dark system some text was nearly invisible on light panels.
- **Portuguese (Rust app):** music terms revised (Capotraste, Apojatura, Alavanca, Batida, Sextina) and missing error messages translated; the catalog is in the `craft-i18n` format.

### Fixed
- **Dialogs by keyboard (Rust app):** the bar check and the scale finder take the focus when they open, one `Esc` closes the chord library, the grace note dialog and the form of a command from any control, the focus returns to the score when a dialog, the print window, the command palette or the update check closes, and the points of a curve and the bars of the scale finder have names of their own for a screen reader.
- **Held arrows (Rust app):** they stay on the score; in `2.4.0-alpha.7` a held or fast arrow moved the focus to a toolbar button.
- **Screen readers (Rust app):** they can read the desktop app; the link to the system was left out of the build, up to `2.4.0-alpha.6`. The only note of a beat is no longer read twice. A score just opened has the keyboard focus, the focus follows the cursor from beat to beat, and another string or fret in the same beat is announced.
- **Playhead (Android and Rust app):** the line on the score, and a tap that moves it, follow the rhythm of the track shown. They counted the beats of the first track with notes, so the line was in the wrong place on the others; so were the fretboard, piano and drum pads on Android.
- **Fretboard, piano and drum pads (Rust app):** they show the notes of the current track as they play, each track in its own rhythm; they stayed at the cursor.
- **Updates of the `.deb` and `.rpm` (Rust app):** the files are named `linux-x86_64`, as the updater expects; it did not find them as `linux-amd64`.
- **Special spaces in PNG (Rust app):** a non-breaking or thin space is blank; it was an empty box.
- **Linux packages:** `v2.4.0-alpha.4` started only on systems as new as Ubuntu 26.04. Packages are now built on Ubuntu 22.04, declare the glibc they need and `libxkbcommon-x11`, and carry the licences of the embedded fonts and icons, as the Windows and macOS packages do.
- **MusicXML without a tuning (Kotlin and Rust):** a part that does not fit on a guitar, such as a bass or a piano, gets strings that do; its low notes came in an octave too high.
- **Marks above the staff (Kotlin screen, PNG and print):** tempo, text, chord names, palm mute, vibrato, repeat counts, endings, section names and directions stand in rows of their own; they crossed the ending bracket and each other. A row takes room only in a system that has such a mark.
- **Lyrics (Kotlin screen):** syllables use a proportional typeface, so neighbours touch less often.
- **Mix of a moved track:** mute, solo and volume now stay with their track when tracks are moved, added or deleted, also by undo. In the Rust app the score keeps showing the current track after such a change.
- **`.gp` files in Guitar Pro 8 (Kotlin and Rust):** files with a drum track crashed it, and the others opened with a one-line staff, wrong written pitch and no title or section names. Both writers now use the older (version 6) track form that it opened in our tests, with clefs, sounding transposition, text in CDATA, drum sounds as element and variation, and channels counted from 0. Hammer-ons and ties name both notes, grace notes are also written as a beat of their own, and left hand fingers as letters. What that form does not store (drum strings, drum keys without a sound of their own) goes to `GcTuning` and `GcDrum`. Older GuitarCraft `.gp` files open as before.
- **PNG export of the Rust app:** accented letters and curly quotes are drawn; they were empty boxes.
- **Wind and keyboard tracks of `.gpx` and `.gp` files (Kotlin and Rust):** their notes have a pitch and no string, and were all read as fret 0 of the first string. They now sound right, on a guitar's strings or, where they do not fit (a piano), on ten.
- **Bends in `.gp` and `.gpx` files (Kotlin and Rust):** the file counts positions from 0 to 100, GP3 to GP5 from 0 to 60. Bends read from Guitar Pro 6 files played too late, and short ones got a wrong curve; bends of GP3 to GP5 scores were saved ending at 60 % of the note. Saved files now also keep every point of a bend. Files saved by earlier GuitarCraft versions open with the bends they had.
- **Skipped notes in lyrics (Kotlin and Rust):** each extra space in the text of a lyrics line leaves a note without a syllable, as Guitar Pro 6 files have it; the syllables all moved forward. This holds for GP4, GP5, `.gpx` and `.gp` files, and the lyrics dialogs. Syllables stored in the beats of a `.gp` or `.gpx` file win over the text, and MusicXML files keep notes without a syllable too.
- **Lyrics in `.gp` files (Kotlin and Rust):** each syllable is now also written in its beat, as Guitar Pro 6 files have it, not only as text in the track. The readers also take the `DaSegno` spelling of the D.S. jumps and chord names from working sets.
- **D.S. jumps in `.gp` files (Kotlin and Rust):** written as `DaSegno`, `DaSegnoAlCoda` and `DaSegnoAlFine`, which Guitar Pro 8 prints; it printed nothing for the `DalSegno` spelling. Files with either spelling open.
- **Harmonics in `.gp` files (Kotlin and Rust):** written with the fret where they are touched, without which Guitar Pro 8 showed plain notes. Seen there for natural and artificial harmonics; tapped, pinch and semi harmonics have the same form.
- **Dynamics in `.gp` files (Kotlin and Rust):** Guitar Pro 8 now shows them, for scores where ours shows any. This takes a stylesheet, which also keeps the artist and tempo bold there.
- **Chords in `.gp` files (Kotlin and Rust):** Guitar Pro 8 now shows their names over the beats and their diagrams under the title.
- **Grand staff in `.gp` files (Kotlin and Rust):** Guitar Pro 8 shows it as a treble and a bass staff in one track; it had one staff. Notes are split between the staves as on our score, and the track opens here as it was saved, in files of older versions too. Piano tracks with two staves in Guitar Pro 6 files are read as a grand staff.
- Saving a GP3, GP4 or GP5 score as `.gp` keeps the instrument of each track (both apps); it was taken by track position instead of by port and channel.
- Guitars tuned below standard (drop D, half a step down, baritone, 7 and 8 strings) are written in treble clef; they fell into bass clef (both apps, screen and exports).
- **Reading `.gpx` and `.gp` files of other programs:** drum sounds get their MIDI key instead of the element number, channels start at 1 like everywhere else in the app, the effect channel is read, and grace notes stored as a beat of their own no longer lengthen the bar.
- **`.gp` files:** a melodic track on MIDI channel 9 (often the fifth track of a GP3, GP4 or GP5 file) became a drum track when saved as `.gp` and reopened.
- **Drum pads (Kotlin and Rust):** pads stack drums on free lines and toggle them off, instead of replacing the beat.

## [2.3.0] - 2026-12-10

### Added
- **MusicXML Multi-Staff Grand Staff (`:core`):** `MusicXmlWriter` exports `Track.grandStaff` tracks with `<staves>2</staves>`, treble (G/2) + bass (F/4) clefs, and per-voice `<staff>1`/`2</staff>` notes and rests; `MusicXmlReader` imports two-staff MusicXML (including shared `<voice>1</voice>` across staves separated by `<backup>`).
- **4-Voice Editing `V1`–`V4` (`:core` + `:composeApp`):** `ScoreEditor.selectVoice` expanded to voices `0..3` with undoable voice creation; `EditingPalettePanel` now exposes `V1`–`V4` buttons with `pt-BR` translations.
- **Validation & Store Assets (`:core`, `:composeApp`, `:cli`, `:androidApp`):**
  - `McpSubprocessClientTest`: real out-of-process MCP JSON-RPC client integration test over stdin/stdout against `guitarcraft-cli mcp`.
  - Strict XML DOM validation for GuitarCraft `<Gc*>` `.gp` extensions and binary validation of `assets/app-icon/guitarcraft.icns` in `Gp7WriterTest`.
  - Compose desktop visual tests (`EnglishUiLyricsAndVoicesTest`) verifying English UI, `Track.lyrics` rendering, and `V1`–`V4` switching, plus opt-in `StoreScreenshotGeneratorTest` generating Fastlane (`en-US`, `pt-BR`) and itch.io screenshots.
  - `MainActivityInstrumentedTest` in `:androidApp/src/androidTest` (`assembleDebugAndroidTest`).

### Changed
- **Name:** the app is now called **GuitarCraft** (was GuitarCRAFT) everywhere it shows its name. The Android package, the Windows upgrade code and saved preferences are unchanged, so the Windows installer replaces earlier versions.
- **Licence:** dual-licensed as MIT OR Apache-2.0 (was MIT).
- **Release packages:** Windows MSI and portable ZIP use ArtCraft Launcher's lowercase asset names; release publishes `SHA256SUMS.txt`. Android `versionCode` is now `4`.

### Fixed
- **Editing Palette Button Widths:** Wrapped `TooltipBox` inside `Box(modifier = modifier, propagateMinConstraints = true)` in `EditingPalettePanel.PaletteBtn` so `RowScope.weight(1f)` is no longer swallowed by Material3 `TooltipBox` (which previously caused the first hinted button in a row, e.g. `V1`, to claim 100% width and squish sibling buttons to `0px`).

## [2.2.0] - 2026-12-07

### Added
- **Notation:** piano grand staff (treble + bass, brace) on screen, SVG, PDF, PNG and desktop print, persisted in `.gp`; two-staff piano tracks from `.gp` files merge into one grand-staff track. Free-time bars, anacrusis (pickup bars), custom barlines, double-dotted durations, forced accidentals, manual bar widths (drag handles or Inspector).
- **Lyrics:** per-track lyrics imported from GP4/GP5/GPIF, saved in `.gp`, round-tripped in MusicXML, edited in a lyrics dialog (`Ctrl+L`) and drawn under the TAB.
- **Editing:** free tuning editor (1–10 strings, per-string pitch, saved custom tunings), automatic fret position optimizer (one undo step), mouse drag / long-press range selection, shortcuts for double dot and forced accidental, cavaquinho/ukulele/mandolin tuning presets.
- **Sound:** per-track amp/pedalboard (3-band EQ, overdrive, reverb) in WAV export and Android playback; desktop live playback applies reverb only.
- **Formats:** grace notes and fingerings read from GP3/GP4/GP5; MusicXML round-trip of bar directions, grace notes and fingerings; MusicXML import keeps only accidentals not implied by key/measure.
- **Language:** English and Brazilian Portuguese UI, chosen in View > Language (Automatic / Português / English), applied without restart and remembered.
- **Automation:** `guitarcraft-cli mcp` read/write-root automation server (`docs/automation.md`).
- **Branding:** harpy eagle app icon on every platform; brand colours (amber, ink, paper) in the UI.

### Changed
- Responsive layout for phones and tablets: side panels in landscape, palette as a bounded bottom panel in portrait, transport + toggles + track selector on one row on short screens.
- Editing palette: abbreviated buttons show their full name as a tooltip (hover / long-press) and screen-reader label.
- Bundled sample is our own arrangement of Greensleeves; test files are generated in code (no third-party song files in the tree).
- Feature names reworded in our own words.
- Compose 1.13 migration (`SliderState`, `TextFieldState`); CI runs the full local gate.

### Fixed
- Editor shortcuts no longer steal keys from focused text fields; range selection works without the palette; fretboard uses the track fret count; bar-width handles respond right after the mode is switched on; free-time first bar no longer forces a time signature.

## [2.1.0] - 2026-12-06

### Added
- **Wave 4A — Complete GPIF `.gp` Round-Trip Persistence (`:core`):**
  - `GpifWriter` and `GpifReader` now preserve Wave 3 & Wave 4 features end-to-end inside `.gp` archives: `<MasterBar>/<Directions>` (`Segno`, `Coda`, `To Coda`, `D.C.`, `D.S.`, `Fine`), `BeatAutomation` (`Tempo`, `Volume`, `Pan`), `BeatEffects.tremoloBar` (`<Whammy>` + `WhammyBarPoints`), `BeatEffects.tapping`, `BeatEffects.vibrato`, `NoteEffects.tremoloPicking`, `NoteEffects.graceNote`, `<LeftFingering>` (`T`, `1–4`), and `<RightFingering>` (`p`, `i`, `m`, `a`, `c`).
- **Wave 4B — ASCII/PNG Export, Grace Notes, Fingering, Custom Tuplets & Section Navigator (`:core` + `:composeApp`):**
  - **Export Formats:** Pure-Kotlin `ScoreAsciiWriter` (`.txt` tablature export) and cross-platform `ScorePngExporter` (Java2D Desktop + `android.graphics.Bitmap` Android `.png` score export with multirests, notations, and fingerings).
  - **Notation & Playback:** `GraceNote`, `LeftHandFinger`, `RightHandFinger` in `ScoreModel`, rendered visually in `TabView` and sequenced in `ScoreSequencer` (pre-beat & on-beat timing).
  - **Studio Tools & Shortcuts:** `GraceNoteDialog` (`Ctrl+G`), `SectionNavigatorDialog` + `Alt+Left/Right` section jumps (`ScoreEditor.listSections`/`jumpToNextSection`/`jumpToPrevSection`), and custom tuplet presets (`3:2`, `5:4`, `6:4`, `7:4`, `9:8`) in `EditingPalettePanel` and menus.
- **Android Release Signing Pipeline (`:androidApp` + `release.yml`):**
  - Optional `signingConfigs.release` in `androidApp/build.gradle.kts` (`ANDROID_KEYSTORE_PATH`/`PASSWORD`/`ALIAS` env vars & properties) and signed `.apk` / `.aab` staging in `.github/workflows/release.yml` when repository secrets are configured.
- **Test Coverage:** Expanded to 20 JUnit suites / 108 tests (`Gp7WriterTest`, `ScoreEditorTest`, `ScoreSequencerTest`, `ScoreExportWriterTest`).

## [2.0.0] - 2026-12-06

### Added
- **Wave 3 — Guitar Pro 8 Pro Parity (`:core` + `:composeApp` + `:androidApp`):**
  - **Musical Directions & Jumps:** `BarDirection` (`Segno`, `Coda`, `To Coda`, `D.C.`, `D.C. al Fine`, `D.S.`, `D.S. al Coda`, `D.S. al Fine`, `Fine`) expanded in `ScoreSequencer`, rendered in `TabView`, `ScoreSvgWriter`, `ScorePdfWriter`, and `DesktopScorePrinter`.
  - **Beat Automations & Mid-Song Tempo Events:** `BeatAutomation` (`tempoBpm`, `volume`, `balance`) + `MidiEvent.TempoChange` propagated across `ScoreSequencer`, `MidiWriter`, `WavAudioRenderer`, `ScoreAudioPlayer.desktop`, and `ScoreAudioPlayer.android`, with `BeatAutomationDialog`.
  - **Whammy / Tremolo Bar Editor:** `WhammyBarEditorDialog` graphical curve editor (`-6` to `+3` tones, presets) + pitch-bend ramps in `ScoreSequencer` and `ScoreEditor.setBeatTremoloBar`.
  - **Multi-Measure Rests (`MultirestGrouper`):** Automatic grouping of consecutive empty rests in `TabView`, `ScoreSvgWriter`, `ScorePdfWriter`, and `DesktopScorePrinter`.
  - **Beat Range Selection:** `BeatSelection`, `Shift+Left/Right` extend, `Esc` clear, `Ctrl+X/C/V` cut/copy/paste, `Del` delete, and `transposeSelection` in `ScoreEditor` with highlight in `TabView`.
  - **Pro Workspace Modes & Scrubber:** **Focus Active Track**, **Horizontal Continuous Layout**, `WavWaveformAnalyzer` + `BackingWaveformBar` visual peak scrubber, `DesktopScorePrinter` native OS print dialog (`Ctrl+P`), and `F11` Fullscreen toggle.
- **Test Coverage:** Expanded to 20 JUnit suites / 99 tests (`MultirestGrouperTest`, `WavWaveformAnalyzerTest`, extended `ScoreSequencerTest` and `ScoreEditorTest`).

### Changed
- **Toolchain & Module Architecture Migration (Breaking for Gradle module paths):**
  - Upgraded to **Gradle 9.9.3**, **AGP 9.5.3**, **Kotlin 2.5.0**, **Compose Multiplatform 1.13.0**, and Android `compileSdk 37.2`.
  - Migrated `:core` and `:composeApp` to `com.android.kotlin.multiplatform.library` and moved the Android application entry point (`MainActivity.kt`, `AndroidManifest.xml`, `assets/`) to a dedicated `:androidApp` module (`:androidApp:assembleDebug`).
  - Removed deprecated Compose plugin accessor shortcuts in favor of explicit `org.jetbrains.compose.*:1.13.0` coordinates and updated Dependabot grouping for Gradle dependencies.

## [1.2.0] - 2026-12-06

### Added
- **Toolbar & Editing Palette Icons:**
  - Custom clean-room vector `StudioIcons` across `TransportAndLcdBar` and bottom docks (`Play`, `Pause`, `Stop`, `Timer`, `Metronome`, `Gauge`, `Repeat`, `Zoom`, `Sun`/`Moon`, `Layers`, `Sliders`, `PanelRight`, `LayoutGrid`, `Fretboard`, `Piano`, `Drum`, `Tuner`, `Search`).
  - SMuFL **Bravura** notation glyphs (`SmuflGlyphs`) rendered on `EditingPalettePanel` duration, rest, dot, triplet, dynamic, articulation, and pickstroke buttons.
- **GP8 Workflow & Rhythm Integrity Tools (`:core` + `:composeApp`):**
  - `CommandPaletteDialog` (`Ctrl+E`) with fuzzy command search, `>Chord` quick entry, and `>bar N` / `>#N` jump.
  - `ScoreTools` (`ScoreTools.checkBarDurations`, `completeOrReduceBarsWithRests`, `arrangeBars`, `findMatchingScales`) + `BarCheckDialog` (`F4`) and `ScaleFinderDialog`.
  - Deep editing extensions in `ScoreEditor` (`shiftNoteToAdjacentString` on `Alt+Up/Down`, `moveCurrentTrack`, `setMidiNoteOnCursor`) + all 6 slide types, pickstroke, brush, arpeggio, tapping, slap/pop, fade, staccato, accents, trill, tremolo picking, and beat text/lyrics controls in `EditingPalettePanel`.
- **Interactive Instrument Docks:**
  - `PianoKeyboardPanel` (4-octave `C2–B5` interactive keyboard) and `DrumKitPanel` (clickable GM drum pads backed by `PercussionMap`).

## [1.1.0] - 2026-12-06

### Added
- **Vector PDF & SVG Score Export (`:core`):**
  - Pure-Kotlin `ScoreSvgWriter` and multi-page `ScorePdfWriter` (PDF 1.4 with verified xref, A4/Letter pagination, standard staff + TAB, chords, markers, and effects).
- **Offline Stereo WAV Export & Synchronized Backing Track:**
  - Pure-Kotlin `WavAudioRenderer` synthesizing 44.1 kHz 16-bit stereo RIFF/WAVE audio (Karplus-Strong plucked strings, pitch bends, drums, mixer gain, tempo scale).
  - Cross-platform `BackingTrackPlayer` (Desktop `AudioSystem` Clip / Android `MediaPlayer`) synchronized with transport play/pause/stop/seek, plus volume & millisecond offset controls.
- **Graphical Bend Curve Editor & Dedicated Percussion Notation:**
  - `BendCurveEditorDialog` interactive canvas (`0–3` full tones, tap/drag control points, presets) backed by `ScoreEditor.setNoteBendPoints`.
  - `PercussionMap` (GM drums 35–81) + distinct percussion noteheads (`CROSS`, `CIRCLE_CROSS`, `DIAMOND`, `TRIANGLE`) and drum kit legend strip in `TabView`.
- **Recent Files, SoundFont Guide & Drag-and-Drop:**
  - `AppPreferences` persistence for up to 10 recent files, saved `.sf2` SoundFont path (auto-loaded on startup), and Light Paper theme.
  - `DesktopFileDrop` drag-and-drop support for score files, `.sf2` SoundFonts, and `.wav`/`.aiff` backing tracks, plus `SoundFontGuideDialog` for open-source SF2 setup.
- **CI / Dependabot:**
  - Updated GitHub Actions workflows (`actions/upload-artifact@v7`, `actions/download-artifact@v8`, `actions/setup-java@v6`, `softprops/action-gh-release@v3`, `gradle/actions@v6`) and grouped/pinned Dependabot updates.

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
