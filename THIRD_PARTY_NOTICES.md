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
