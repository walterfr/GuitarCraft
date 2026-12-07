# GuitarCRAFT app icon

- **Animal:** Brazilian harpy eagle (harpia, *Harpia harpyja*), frontal portrait: split double crest running off the top, black chest band and pale belly running off the bottom. Its head is drawn as a **guitar pick** (rounded triangle, tip below the beak).
- **Style:** engraving-style (hatched) line art in the Crafting Apps family framing: full-bleed colour field, head/body filling the tile, parts running off the edges. Original artwork; no copied or traced elements.
- **Palette (exactly 3 colours):** Ink `#0b0b0c` (lines), Paper `#efe9dc` (figure), Field amber `#E8A23A` (background, matches the UI accent).
- **Geometry:** 512-unit SVG tile, rounded square `rx=112`, no border. Windows/Linux use the whole tile. macOS `.icns` pads the tile onto Apple's 824/1024 grid (tile = 80.47% of the canvas, centred, transparent margin). Android adaptive icon: 108dp (432-unit) layers, figure inside the 66dp safe zone (radius 132 units around 216,216); background is the Field colour (`@color/ic_launcher_background`), plus a single-colour monochrome layer for Android 13 themed icons. Play icon is the tile rendered as a full square (Play applies its own mask).

## Sources

| File | Use |
|---|---|
| `guitarcraft.svg` | master tile, sizes >= 48 px |
| `guitarcraft-small.svg` | simplified tile, sizes <= 32 px |
| `guitarcraft-foreground.svg` | Android adaptive foreground (432 viewBox, transparent) |
| `guitarcraft-monochrome.svg` | Android themed icon layer (432 viewBox, black) |
| `store/feature-graphic.svg` | Google Play / F-Droid feature graphic (1024x500) |
| `store/itch-cover.svg` | itch.io cover (630x500) and thumbnail (315x250) |

## Regenerate

```powershell
powershell -ExecutionPolicy Bypass -File packaging\icon-variants.ps1
powershell -ExecutionPolicy Bypass -File packaging\icons.ps1
```

The drawing itself lives in `packaging/icon-variants.ps1`: one harpy eagle with a guitar-pick-shaped head written out as every SVG source above, so edit it there, not in the SVGs. The store SVGs set their title in `Georgia` (system font), so rasterize them on Windows to match the committed PNGs.

`icons.ps1` needs Microsoft Edge (headless rasteriser) and Python 3 (stdlib packer `packaging/pack_icons.py`). The script ends with a self-check of every output size.

## Outputs

- `guitarcraft-1024.png`, `guitarcraft.ico` (16-256), `guitarcraft.icns`
- `hicolor/<size>/apps/com.guitarcraft.app.png` (16-512) and `hicolor/scalable/apps/com.guitarcraft.app.svg`
- `store/play-icon-512.png`, `store/feature-graphic.png`, `store/itch-cover-630x500.png`, `store/itch-thumb-315x250.png`
- Android: `androidApp/src/main/res/mipmap-*/ic_launcher{,_round,_foreground,_monochrome}.png`, `mipmap-anydpi-v26/*.xml`, `values/ic_launcher_background.xml`
- Windows: `composeApp/src/desktopMain/resources/icons/GuitarCRAFT.ico`; desktop window icon `guitarcraft-256.png` (same folder)
- F-Droid: `fastlane/metadata/android/{en-US,pt-BR}/images/{icon,featureGraphic}.png`