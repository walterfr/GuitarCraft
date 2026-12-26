# GuitarCraft in Rust

The rewrite planned in [`docs/rust-migration-plan.md`](../docs/rust-migration-plan.md): desktop first, on the shared Craft stack (egui, `craft-libs`). Version `2.4.0-alpha.4` (`Cargo.toml`). This is the only desktop app; the Kotlin app stays the Android build and the reference for the formats. The desktop app opens, edits, plays and exports scores; it is a pre-release, and the open items are listed in the plan.

## Layout

- `crates/`: `model`, `tuner` (L1); `gp-format`, `formats`, `testkit`, `playback` (L2); `audio-out`, `notation`, `render` (L3); `export`, `edit` (L4); `engine` (L5). `cargo xtask layers` checks that nothing below the UI layer depends on egui, eframe, winit or rfd.
- `apps/guitarcraft`: desktop app (eframe + `craft-ui`).
- `apps/guitarcraft-cli`: headless commands and the MCP server (`docs/automation.md`).
- `xtask`: `ci` and `layers`.

## Run

From this directory:

```powershell
cargo xtask ci                              # fmt, clippy, tests, crate layers
cargo run -p guitarcraft                    # desktop app
cargo run -p guitarcraft-cli -- --version
$env:CRAFT_FONTS_DIR = "C:\path\to\craft-fonts"   # optional: directory with Bravura.otf
```

`Bravura.otf` is loaded from `CRAFT_FONTS_DIR` when set but the score is not yet drawn with it (`storytold/craft-fonts#84`). The font is never bundled.
