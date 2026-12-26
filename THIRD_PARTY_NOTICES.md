# Third-Party Notices

GuitarCraft includes or implements the following open-source assets and open specifications:

## Bravura SMuFL Music Font

- **Files:**
  - `composeApp/src/desktopMain/resources/fonts/Bravura.otf`
  - `androidApp/src/main/assets/fonts/Bravura.otf`
- **Author:** Daniel Spreadbury / Steinberg Media Technologies GmbH
- **License:** SIL Open Font License 1.1 (OFL-1.1) — full text copied to `licenses/Bravura-OFL-1.1.txt` from upstream `LICENSE.txt` (<https://github.com/steinbergmedia/bravura/blob/master/LICENSE.txt>).
- **Standard:** Standard Music Font Layout (SMuFL) — https://www.smufl.org/

## Toolbar Vector Icons

- **File:** `composeApp/src/commonMain/kotlin/com/guitarcraft/ui/StudioIcons.kt`
- **Design Inspiration:** Clean-room Compose `ImageVector` stroke paths inspired by **Lucide** (ISC License — https://lucide.dev/license) and **Material Symbols** (Apache 2.0), bundled with zero third-party runtime packages.

## Open Format Specifications

File readers and writers (`Gp3Gp4Reader`, `Gp5Reader`, `GpxReader`, `GpifReader`/`Writer`, `Gp7Reader`/`Writer`, `MusicXmlReader`/`Writer`, `JsonTabReader`, `MidiWriter`) are clean-room Kotlin implementations built against publicly documented file format specifications.

## Direct application dependencies

The Gradle modules declare Kotlin Standard Library, Compose Multiplatform runtime, foundation, Material 3, and UI, plus AndroidX Activity Compose. These libraries are distributed under Apache License 2.0; its text is in `licenses/Apache-2.0.txt`. Exact versions are in `gradle/libs.versions.toml`; this direct-dependency list is not a substitute for a resolved transitive dependency inventory when adding or changing packaged libraries. A summary notice is in the root `NOTICE`.

## Rust desktop app: fonts and icons

The desktop app embeds, through `craft-ui` and egui: the fonts Inter (OFL-1.1), Noto Emoji (OFL-1.1), Ubuntu Light (Ubuntu Font Licence 1.0), Hack (MIT and Bitstream Vera License) and emoji-icon-font (MIT); and the icon sets Lucide (ISC and MIT), Phosphor (MIT), Tabler (MIT) and IBM Carbon (Apache-2.0). Copyright lines and licence texts are in `licenses/Fonts-and-icons.txt`, which ships in every Rust package.

## Rust desktop app: MPL-2.0 components

The Rust desktop app (`guitarcraft`) and CLI (`guitarcraft-cli`), packaged from `rust/`, link the following crates under the Mozilla Public License 2.0 (MPL-2.0). They are used **unmodified**, exactly as published on crates.io and pinned in `rust/Cargo.lock`; the MPL-2.0 obligations therefore apply only to those files as received, not to GuitarCraft's own code. The same set is linked on `x86_64-pc-windows-msvc`, `x86_64-unknown-linux-gnu` and `aarch64-apple-darwin`.

- **Licence text:** `licenses/MPL-2.0.txt` (copied unchanged from the crates' own `LICENSE` file). It ships in every Rust package next to `NOTICE`.
- **Where to get the source code of these components:** from the crates.io pages below (the "Source" / download link there gives the exact released source), or from the upstream repositories. GuitarCraft makes no changes to it.

### Symphonia (audio decoding, via `craft-audio`)

- **Copyright:** (c) 2019-2026 The Project Symphonia Developers, as stated in the crates' source files. Authors per the crates' `Cargo.toml`: Philip Deljanov; Kostya Shishkov (`symphonia-codec-aac`); Johannes Hackel (`symphonia-codec-adpcm`); Ian Hobson (`symphonia-format-caf`); Dariusz Niedoba (`symphonia-format-mkv`); dedobbin (`symphonia-format-riff`).
- **Upstream repository:** <https://github.com/pdeljanov/Symphonia>
- **Crates (all MPL-2.0, version 0.6.1):**
  - `symphonia` 0.6.1 — <https://crates.io/crates/symphonia/0.6.1>
  - `symphonia-bundle-flac` 0.6.1 — <https://crates.io/crates/symphonia-bundle-flac/0.6.1>
  - `symphonia-bundle-mp3` 0.6.1 — <https://crates.io/crates/symphonia-bundle-mp3/0.6.1>
  - `symphonia-codec-aac` 0.6.1 — <https://crates.io/crates/symphonia-codec-aac/0.6.1>
  - `symphonia-codec-adpcm` 0.6.1 — <https://crates.io/crates/symphonia-codec-adpcm/0.6.1>
  - `symphonia-codec-alac` 0.6.1 — <https://crates.io/crates/symphonia-codec-alac/0.6.1>
  - `symphonia-codec-pcm` 0.6.1 — <https://crates.io/crates/symphonia-codec-pcm/0.6.1>
  - `symphonia-codec-vorbis` 0.6.1 — <https://crates.io/crates/symphonia-codec-vorbis/0.6.1>
  - `symphonia-common` 0.6.1 — <https://crates.io/crates/symphonia-common/0.6.1>
  - `symphonia-core` 0.6.1 — <https://crates.io/crates/symphonia-core/0.6.1>
  - `symphonia-format-caf` 0.6.1 — <https://crates.io/crates/symphonia-format-caf/0.6.1>
  - `symphonia-format-isomp4` 0.6.1 — <https://crates.io/crates/symphonia-format-isomp4/0.6.1>
  - `symphonia-format-mkv` 0.6.1 — <https://crates.io/crates/symphonia-format-mkv/0.6.1>
  - `symphonia-format-ogg` 0.6.1 — <https://crates.io/crates/symphonia-format-ogg/0.6.1>
  - `symphonia-format-riff` 0.6.1 — <https://crates.io/crates/symphonia-format-riff/0.6.1>
  - `symphonia-metadata` 0.6.1 — <https://crates.io/crates/symphonia-metadata/0.6.1>

### option-ext (via `craft-settings` -> `dirs`)

- **Version:** 0.2.0 — <https://crates.io/crates/option-ext/0.2.0>
- **Author per its `Cargo.toml`:** Simon Ochsenreither. The crate's source files carry no separate copyright line.
- **Upstream repository:** <https://github.com/soc/option-ext>
