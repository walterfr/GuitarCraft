# Contributing to GuitarCRAFT

Thank you for helping improve GuitarCRAFT!

## Clean-Room & Legal Requirements

- **Never** unpack, decompile, or analyze proprietary Guitar Pro executables or copy code from copyleft implementations.
- **Never** commit proprietary soundbanks (`.gpbank`), fonts, icons, or copyrighted assets.
- Keep `:core/src/commonMain` strictly **pure Kotlin** (no JVM-only, Android-only, or Compose imports).

## Development Setup

1. Install **JDK 17**.
2. Install **Android SDK** (`compileSdk = 35`, `minSdk = 24`, `targetSdk = 35`) and point `ANDROID_HOME` or a local `local.properties` (`sdk.dir=...`) at it.
3. Verify the full local build and test gate before committing:

```powershell
.\gradlew.bat :core:jvmTest :composeApp:desktopJar :composeApp:assembleDebug
```

## Pull Request Guidelines

- Add unit tests in `core/src/jvmTest` for any new parser, writer, layout, editor, theory, or audio logic.
- New binary parsers should verify exact byte consumption (`remainingBytes == 0`) against checked-in or synthetic fixtures.
- Keep changes minimal, focused, and follow `.editorconfig` formatting rules.
