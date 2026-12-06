# Third-Party Notices

GuitarCRAFT includes or implements the following open-source assets and open specifications:

## Bravura SMuFL Music Font

- **Files:**
  - `composeApp/src/desktopMain/resources/fonts/Bravura.otf`
  - `composeApp/src/androidMain/assets/fonts/Bravura.otf`
- **Author:** Daniel Spreadbury / Steinberg Media Technologies GmbH
- **License:** SIL Open Font License 1.1 (OFL-1.1) — https://scripts.sil.org/OFL
- **Standard:** Standard Music Font Layout (SMuFL) — https://www.smufl.org/

## Toolbar Vector Icons

- **File:** `composeApp/src/commonMain/kotlin/com/guitarcraft/ui/StudioIcons.kt`
- **Design Inspiration:** Clean-room Compose `ImageVector` stroke paths inspired by **Lucide** (ISC License — https://lucide.dev/license) and **Material Symbols** (Apache 2.0), bundled with zero third-party runtime packages.

## Open Format Specifications

File readers and writers (`Gp3Gp4Reader`, `Gp5Reader`, `GpxReader`, `GpifReader`/`Writer`, `Gp7Reader`/`Writer`, `MusicXmlReader`/`Writer`, `JsonTabReader`, `MidiWriter`) are clean-room Kotlin implementations built against publicly documented file format specifications.
