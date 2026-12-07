# Writes the GuitarCRAFT icon SVG masters (tile, small, Android foreground/monochrome, store art)
# from the single harpy-eagle drawing below. Then run packaging\icons.ps1 to rasterize.
# Usage: powershell -ExecutionPolicy Bypass -File packaging\icon-variants.ps1
$out = Join-Path (Split-Path $PSScriptRoot -Parent) 'assets\app-icon'
$INK = '#0b0b0c'; $PAPER = '#efe9dc'; $FIELD = '#E8A23A'

# Brazilian harpy eagle (Harpia harpyja), frontal: split double crest running off the top edge,
# black chest band and pale belly running off the bottom, and a head shaped like a guitar pick.
function Art([string]$ink, [string]$paper, [bool]$detail) {
  $crestW = if ($detail) { 4 } else { 10 }
  $line = if ($detail) { 10 } else { 14 }
  $rachis = if ($detail) { @"
    <g fill="none" stroke="$paper" stroke-width="4" stroke-linecap="round">
      <use href="#rachis"/>
      <use href="#rachis" transform="matrix(-1 0 0 1 512 0)"/>
    </g>
"@ } else { '' }
  $texture = if ($detail) { @"
    <g clip-path="url(#headClip)" fill="none" stroke="$ink" stroke-width="4" stroke-linecap="round">
      <g id="scales"><path d="M116 190 q 13 12 26 0 M114 222 q 13 12 26 0 M118 254 q 13 12 26 0 M128 286 q 13 12 26 0 M146 318 q 13 12 26 0 M140 206 q 13 12 26 0 M140 270 q 13 12 26 0 M154 300 q 13 12 26 0 M172 334 q 13 12 26 0"/></g>
      <use href="#scales" transform="matrix(-1 0 0 1 512 0)"/>
      <path d="M206 140 C 230 150, 282 150, 306 140 M190 160 C 222 172, 290 172, 322 160"/>
      <path d="M242 362 L 250 398 M270 362 L 262 398"/>
    </g>
    <g fill="none" stroke="$paper" stroke-width="4" stroke-linecap="round">
      <path d="M40 470 C 70 450, 100 446, 130 452 M120 430 C 150 414, 180 410, 206 414 M472 470 C 442 450, 412 446, 382 452 M392 430 C 362 414, 332 410, 306 414"/>
    </g>
    <g clip-path="url(#bellyClip)" fill="none" stroke="$ink" stroke-width="4">
      <path d="M150 520 C 200 506, 312 506, 362 520 M140 552 C 200 538, 312 538, 372 552 M136 584 C 200 570, 312 570, 376 584"/>
    </g>
    <path d="M256 268 L 256 326" stroke="$paper" stroke-width="4" stroke-linecap="round"/>
"@ } else { '' }
  $shine = if ($detail) { 5 } else { 6 }
  return @"
    <use href="#crest" fill="$ink" stroke="$ink" stroke-width="$crestW" stroke-linejoin="round"/>
    <use href="#crest" transform="matrix(-1 0 0 1 512 0)" fill="$ink" stroke="$ink" stroke-width="$crestW" stroke-linejoin="round"/>
$rachis    <use href="#shoulders" fill="$ink"/>
    <use href="#belly" fill="$paper" stroke="$ink" stroke-width="$line"/>
    <use href="#head" fill="$paper"/>
$texture    <use href="#head" fill="none" stroke="$ink" stroke-width="$line" stroke-linejoin="round"/>
    <path d="M146 192 L 238 212 L 232 230 L 152 212 Z M366 192 L 274 212 L 280 230 L 360 212 Z" fill="$ink" stroke="$ink" stroke-width="4" stroke-linejoin="round"/>
    <circle cx="200" cy="240" r="26" fill="$paper" stroke="$ink" stroke-width="8"/>
    <circle cx="312" cy="240" r="26" fill="$paper" stroke="$ink" stroke-width="8"/>
    <circle cx="202" cy="242" r="19" fill="$ink"/>
    <circle cx="310" cy="242" r="19" fill="$ink"/>
    <circle cx="197" cy="237" r="$shine" fill="$paper"/>
    <circle cx="303" cy="237" r="$shine" fill="$paper"/>
    <path d="M222 260 C 222 300, 240 330, 256 358 C 272 330, 290 300, 290 260 C 270 250, 242 250, 222 260 Z" fill="$ink" stroke="$ink" stroke-width="4" stroke-linejoin="round"/>
"@
}

$defs = @"
    <path id="head" d="M256 422 C 228 422, 116 314, 110 226 C 104 148, 178 116, 256 116 C 334 116, 408 148, 402 226 C 396 314, 284 422, 256 422 Z"/>
    <clipPath id="headClip"><use href="#head"/></clipPath>
    <path id="crest" d="M214 180 C 168 122, 108 62, 36 -30 C 118 2, 190 82, 238 164 Z M228 170 C 198 102, 158 32, 106 -60 C 178 -8, 230 72, 248 158 Z M244 162 C 234 90, 214 20, 194 -70 C 250 -10, 264 80, 262 154 Z"/>
    <path id="rachis" d="M222 172 C 170 104, 116 44, 56 -20 M238 162 C 208 92, 170 22, 136 -40 M254 156 C 246 90, 232 20, 218 -40"/>
    <path id="shoulders" d="M-900 1000 L -900 900 L -140 470 C -20 400, 120 372, 256 372 C 392 372, 532 400, 652 470 L 1412 900 L 1412 1000 Z"/>
    <path id="belly" d="M118 700 L 124 540 C 140 490, 196 462, 256 460 C 316 462, 372 490, 388 540 L 394 700 Z"/>
    <clipPath id="bellyClip"><use href="#belly"/></clipPath>
    <clipPath id="tile"><rect width="512" height="512" rx="112"/></clipPath>
"@

function Tile([bool]$detail) { @"
<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 512 512">
  <!-- GuitarCRAFT app icon: an engraved Brazilian harpy eagle whose head is a guitar pick. Original artwork. -->
  <defs>
$defs  </defs>
  <g clip-path="url(#tile)">
    <rect width="512" height="512" fill="$FIELD"/>
$(Art $INK $PAPER $detail)  </g>
</svg>
"@ }

# Android adaptive layers: 108dp canvas (432 units), the 512 art scaled onto the 72dp visible viewport (288 units).
$adaptiveOpen = '<svg xmlns="http://www.w3.org/2000/svg" width="432" height="432" viewBox="0 0 432 432">'
$foreground = @"
$adaptiveOpen
  <defs>
$defs    <clipPath id="canvas"><rect x="-128" y="-128" width="768" height="768"/></clipPath>
  </defs>
  <g transform="translate(72 72) scale(0.5625)" clip-path="url(#canvas)">
$(Art $INK $PAPER $true)  </g>
</svg>
"@
# Themed (monochrome) layer: ink lines opaque, paper knocked out so occlusion is kept.
$monochrome = @"
$adaptiveOpen
  <defs>
$defs    <mask id="ink" maskUnits="userSpaceOnUse" x="-200" y="-200" width="912" height="912">
      <rect x="-200" y="-200" width="912" height="912" fill="#000"/>
$(Art '#fff' '#000' $false)    </mask>
  </defs>
  <g transform="translate(72 72) scale(0.5625)">
    <rect x="-200" y="-200" width="912" height="912" fill="#000" mask="url(#ink)"/>
  </g>
</svg>
"@

function Banner([int]$w, [int]$h, [double]$artScale, [double]$artX, [double]$artY, [double]$tx, [double]$ty, [int]$fs, [string]$anchor) { @"
<svg xmlns="http://www.w3.org/2000/svg" width="$w" height="$h" viewBox="0 0 $w $h">
  <defs>
$defs    <clipPath id="frame"><rect width="$w" height="$h"/></clipPath>
  </defs>
  <g clip-path="url(#frame)">
    <rect width="$w" height="$h" fill="$FIELD"/>
    <g transform="translate($artX $artY) scale($artScale)">
$(Art $INK $PAPER $true)    </g>
    <text x="$tx" y="$ty" text-anchor="$anchor" font-family="Georgia, 'Times New Roman', serif" font-weight="700" font-size="$fs" fill="$INK">GuitarCRAFT</text>
    <text x="$tx" y="$($ty + $fs * 0.62)" text-anchor="$anchor" font-family="Georgia, 'Times New Roman', serif" font-style="italic" font-size="$([int]($fs * 0.36))" fill="$INK">tabs · score · playback</text>
  </g>
</svg>
"@ }

New-Item -ItemType Directory -Force "$out\store" | Out-Null
$utf8 = New-Object Text.UTF8Encoding $false
[IO.File]::WriteAllText("$out\guitarcraft.svg", (Tile $true), $utf8)
[IO.File]::WriteAllText("$out\guitarcraft-small.svg", (Tile $false), $utf8)
[IO.File]::WriteAllText("$out\guitarcraft-foreground.svg", $foreground, $utf8)
[IO.File]::WriteAllText("$out\guitarcraft-monochrome.svg", $monochrome, $utf8)
$itch = @"
<svg xmlns="http://www.w3.org/2000/svg" width="630" height="500" viewBox="0 0 630 500">
  <defs>
$defs    <clipPath id="frame"><rect width="630" height="500"/></clipPath>
  </defs>
  <g clip-path="url(#frame)">
    <rect width="630" height="500" fill="$FIELD"/>
    <g transform="translate(115 -6) scale(0.78)">
$(Art $INK $PAPER $true)    </g>
    <rect x="-10" y="392" width="650" height="120" fill="$PAPER" stroke="$INK" stroke-width="8"/>
    <text x="315" y="448" text-anchor="middle" font-family="Georgia, 'Times New Roman', serif" font-weight="700" font-size="54" fill="$INK">GuitarCRAFT</text>
    <text x="315" y="480" text-anchor="middle" font-family="Georgia, 'Times New Roman', serif" font-style="italic" font-size="20" fill="$INK">tabs · score · playback</text>
  </g>
</svg>
"@
[IO.File]::WriteAllText("$out\store\feature-graphic.svg", (Banner 1024 500 0.9 -20 40 476 255 72 'start'), $utf8)
[IO.File]::WriteAllText("$out\store\itch-cover.svg", $itch, $utf8)
"done"

