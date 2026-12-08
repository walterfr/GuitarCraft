# Community App submission bundle

Local material for preparing, not submitting, the two ArtCraft Launcher PRs.

## Files

- `catalog-entry.toml`: draft `[[apps]]` block for `storytold/craft-launcher-assets/catalog.toml`.
- `tagline-translations.tsv`: one `context<TAB>source<TAB>translation` row for each of the 14 complete launcher locale catalogs. Add each row to its matching `crates/ui-egui/src/i18n/<locale>.tsv` in the launcher PR.
- `app-icons/guitarcraft-<sha256>.png`: 256×256 PNG named by SHA-256 of its bytes; copy it with the neighboring attribution and icon licence into `craft-launcher-assets/app-icons/`.
- `screenshots/{studio,grandstaff-lyrics,light-paper}.jpg`: optional 1200×750 JPEGs for the launcher details drawer. Copy to `craft-launcher-assets/guitarcraft/` and update its `ATTRIBUTION.md` in the same PR.
- `prepare-screenshots.ps1`: regenerates the JPEGs from committed original desktop captures, fits them without cropping into the 8:5 frame, and checks dimensions, metadata, and size.

## Before submission

1. Resolve the launcher onboarding path. Current `hosted_catalog.rs` rejects an unknown community app identity until launcher policy accepts it.
2. Confirm the catalog schema and pinned `SCREENSHOTS_REV`; screenshot URLs in the draft use `v1`, which does not exist until an immutable upstream tag is published.
3. Confirm `publisher = "Walter Rebouças"` and `bundle = "com.guitarcraft.app"` with the project owner/maintainers.
4. Review the translations natively and finish trademark registry checks. The current register-check record is incomplete.
5. Submit launcher translations first. Submit the assets/catalog PR only after that change merges; ArtCraft Services signs the hosted catalog.

Nothing in this folder publishes assets, creates a tag, or opens a PR.
