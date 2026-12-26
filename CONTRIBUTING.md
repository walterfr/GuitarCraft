# Contributing to GuitarCraft

Thank you for helping improve GuitarCraft!

## Clean-Room & Legal Requirements

- **Never** unpack, decompile, or analyze proprietary Guitar Pro executables or copy code from copyleft implementations.
- **Never** commit proprietary soundbanks (`.gpbank`), fonts, icons, or copyrighted assets.
- Keep `:core/src/commonMain` strictly **pure Kotlin** (no JVM-only, Android-only, or Compose imports).

## Development Setup

1. Install **JDK 17** (Gradle `9.9.3` wrapper, Kotlin `2.5.0`, Compose Multiplatform `1.13.0`, AGP `9.5.3`).
2. Install **Android SDK** (`compileSdk = 37.2`, `minSdk = 24`, `targetSdk = 36`) and point `ANDROID_HOME` or a local `local.properties` (`sdk.dir=...`) at it.
3. Verify the full local build and test gate before committing:

```powershell
.\gradlew.bat :core:jvmTest :composeApp:desktopTest :androidApp:assembleDebug :cli:test
```

## Android Release Signing

Release builds in `:androidApp` remain optional—when no signing configuration is supplied, `:androidApp:assembleRelease` builds an unsigned APK cleanly.

### Local Signed `.apk` / `.aab` Builds

Provide all four settings via environment variables (or matching Gradle properties `androidKeystorePath`, `androidKeystorePassword`, `androidKeyAlias`, `androidKeyPassword`):

- `ANDROID_KEYSTORE_PATH`: Path to your `.jks` / `.keystore` file.
- `ANDROID_KEYSTORE_PASSWORD`: Keystore password.
- `ANDROID_KEY_ALIAS`: Signing key alias.
- `ANDROID_KEY_PASSWORD`: Signing key password.

```powershell
.\gradlew.bat :androidApp:assembleRelease :androidApp:bundleRelease
```

### GitHub Actions Release Workflow

To publish signed `android-release.apk` and `android-release.aab` artifacts from `.github/workflows/release.yml`, configure these repository Secrets:

- `ANDROID_KEYSTORE_BASE64`: Base64-encoded `.jks` keystore file.
- `ANDROID_KEYSTORE_PASSWORD`: Keystore password.
- `ANDROID_KEY_ALIAS`: Signing key alias.
- `ANDROID_KEY_PASSWORD`: Signing key password.

## Pull Request Guidelines

- Add unit tests in `core/src/jvmTest` for any new parser, writer, layout, editor, theory, or audio logic.
- New binary parsers should verify exact byte consumption (`remainingBytes == 0`) against checked-in or synthetic fixtures.
- Keep changes minimal, focused, and follow `.editorconfig` formatting rules.
