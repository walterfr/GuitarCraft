# ArtCraft Launcher Community App readiness

Local preparation for GuitarCRAFT to join ArtCraft Launcher and the Craft App family rules.
This checklist does not publish a release, create a tag, or open external pull requests.

## Status (2026-12-08)

| Stage | Status | Evidence / remaining work |
| --- | --- | --- |
| 1. Release compatibility | Local validation passed; publish pending | Windows names, checksum manifest generation, and Android `versionCode = 4` are staged. Full Gradle gate and v2.3.0 local packaging passed; ZIP root EXE, MSI publisher, and checksums were verified. No tag/release was created. |
| 2. Licences, attribution and naming | Local files updated; registry check incomplete | Root `NOTICE`, Bravura OFL and Apache-2.0 texts, direct dependency notices, screenshot/icon provenance, and a dated registry-attempt record are added. A resolved transitive dependency inventory remains open. Portal limitations prevented actual mark queries; no name is cleared. Git history rewrite remains an owner decision. |
| 3. Catalog assets and metadata | Draft bundle prepared; upstream gate remains | Local bundle has a 256×256 content-addressed icon, matching SHA-256, MIT icon licence/attribution, catalog entry, 14 tagline rows, and three 1200×750 JPEGs. Screenshots use a proposed `v1` tag that must be published immutably later. Verify bundle fields and screenshot quality; translations need native review. |
| 4. Maintainer alignment | Waiting | Check status of `storytold/craft-contrib#115`; no message or PR will be sent as part of this task. |
| 5. External submissions | Waiting | Requires two external PRs in order: `craft-launcher`, then `craft-launcher-assets`. The second repo's service signs and publishes the catalog. |

## Release compatibility

The release workflow keeps existing Android APK and desktop JAR names. It renames the Windows MSI and portable ZIP to the launcher's lowercase, no-`v` convention. The final publish job hashes every staged release artifact after downloading and merging both build jobs; the checksum file does not hash itself. Existing `v2.2.0` assets are untouched.

The Windows package metadata remains `vendor = "GuitarCRAFT"` and `perUserInstall = true`. The catalog publisher must match the MSI vendor exactly: `GuitarCRAFT`.

The full Gradle verification gate passed. Local packaging with `appVersion=2.3.0` generated the APK, Windows distribution, and `GuitarCRAFT-2.3.0.msi`. A release-shaped local staging check verified `guitarcraft-2.3.0-windows-x64.msi`, `guitarcraft-2.3.0-windows-x64-portable.zip`, `GuitarCRAFT.exe` at the ZIP root, MSI `Manufacturer=GuitarCRAFT`, and checksums for all four binaries. The YAML workflow parsed locally. Creating/publishing a new release requires a later reviewed tag and is not part of local preparation.

## Local catalog bundle

The staged files are under `packaging/community-app/`. The icon is 256×256, 26,379 bytes, and its lowercase content hash is `ef43c7be7142dc14a1956812a0b775362aa71e775f625ebf78cd97cd400f7fe2`. Three optional desktop screenshots are regenerated and checked by `prepare-screenshots.ps1` (1200×750, no EXIF/XMP, each under 150 KiB). They come from the generated Greensleeves showcase screen and use the app's dark background in top/bottom padding; no third-party image is added.

Catalog and translation drafts reflect current upstream examples. `publisher`, bundle identity and visual copy still need maintainer confirmation. Translation review found a few wording fixes; all 14 rows remain draft until native speakers review them.

## External source references

- [craft-launcher-assets README](https://github.com/storytold/craft-launcher-assets): content-addressed icon bytes, canonical catalog source, screenshot dimensions and immutable tag rule.
- [craft-launcher catalog parser](https://github.com/storytold/craft-launcher/blob/main/crates/core/src/catalog.rs): community app fields and tagline translation context.
- [craft-launcher hosted catalog validator](https://github.com/storytold/craft-launcher/blob/main/crates/core/src/hosted_catalog.rs): signed catalog validation and app identity policy.
- [craft-launcher asset parser](https://github.com/storytold/craft-launcher/blob/main/crates/core/src/platform.rs): `<app>-<version>-<os>-<arch>[-portable].<ext>` release naming.
- [craft-launcher screenshot details](https://github.com/storytold/craft-launcher/blob/main/crates/core/src/details.rs): current immutable screenshot revision (`v1`).
- [Craft licence standard](https://github.com/storytold/craft-contrib/blob/main/standards/licences.md): notices and attribution requirements.
- [Craft naming standard](https://github.com/storytold/craft-contrib/blob/main/standards/naming.md): feature-name search and recording requirements.

## Current launcher acceptance gate

The current `hosted_catalog.rs` validator rejects a new `kind = "community"` record unless its identity is already accepted by the compiled launcher suite. Therefore, the local catalog draft is not installable by current launcher builds on its own. Stage 4 must confirm the maintainer's onboarding path and whether launcher code/allowlist work is required before submitting the catalog PR.

## Decisions still owned by project maintainer

- Whether to rewrite old Git history containing third-party tabs. Working-tree removal is already documented; this task will not rewrite history.
- Whether to submit the draft Craft-family RFC or trademark applications/searches beyond the limited record check.
- Whether to create and publish a versioned release/tag after the local validation is reviewed.
