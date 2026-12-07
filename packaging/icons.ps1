# Regenerates every raster icon from the SVG masters in assets\app-icon.
# Usage: powershell -ExecutionPolicy Bypass -File packaging\icons.ps1
# Needs Microsoft Edge (headless screenshot) and python 3 (stdlib only).
$ErrorActionPreference = 'Stop'
$root  = Split-Path $PSScriptRoot -Parent
$icons = Join-Path $root 'assets\app-icon'
$tmp   = Join-Path $env:TEMP 'guitarcraft-icons'
Remove-Item $tmp -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $tmp | Out-Null
$edge  = "${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe"
if (-not (Test-Path $edge)) { $edge = "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe" }
$FIELD = '#E8A23A'
$script:expected = @{}

function Uri($p) { 'file:///' + ($p -replace '\\', '/' -replace ' ', '%20') }

function PngSize($p) {
    $b = [int[]][IO.File]::ReadAllBytes($p)[0..23]
    $w = ($b[16] -shl 24) + ($b[17] -shl 16) + ($b[18] -shl 8) + $b[19]
    $h = ($b[20] -shl 24) + ($b[21] -shl 16) + ($b[22] -shl 8) + $b[23]
    ,@($w, $h)
}

# mode: plain | round (circle crop) | square (field behind, for Play) | pad (macOS 824/1024 grid)
function Render($svg, $w, $h, $out, $mode = 'plain') {
    $s = Uri (Join-Path $icons $svg)
    $img = switch ($mode) {
        'round'  { "<div style='width:${w}px;height:${h}px;border-radius:50%;overflow:hidden'><img src='$s' width=$w height=$h></div>" }
        'square' { "<div style='width:${w}px;height:${h}px;background:$FIELD'><img src='$s' width=$w height=$h></div>" }
        'pad'    { "<img src='$s' style='position:absolute;left:9.766%;top:9.766%;width:80.469%;height:80.469%'>" }
        default  { "<img src='$s' width=$w height=$h>" }
    }
    $html = Join-Path $tmp ("r{0}.html" -f [guid]::NewGuid().ToString('N'))
    "<!doctype html><html><body style='margin:0;background:transparent;overflow:hidden'>$img</body></html>" | Set-Content $html -Encoding UTF8
    New-Item -ItemType Directory -Force (Split-Path $out) | Out-Null
    Remove-Item $out -ErrorAction SilentlyContinue
    $a = @('--headless=new', '--disable-gpu', '--hide-scrollbars', '--default-background-color=00000000',
           "--user-data-dir=`"$tmp\profile`"", "--window-size=$w,$h", "--screenshot=`"$out`"", (Uri $html))
    Start-Process $edge -ArgumentList $a -Wait -WindowStyle Hidden
    for ($i = 0; $i -lt 50 -and -not (Test-Path $out); $i++) { Start-Sleep -Milliseconds 200 }
    if (-not (Test-Path $out)) { throw "Edge produced no file: $out" }
    for ($i = 0; $i -lt 50; $i++) {
        Start-Sleep -Milliseconds 200
        try { $d = PngSize $out; if ($d[0] -eq $w -and $d[1] -eq $h) { break } } catch { $d = @(0, 0) }
    }
    if ($d[0] -ne $w -or $d[1] -ne $h) { throw "$out is $($d[0])x$($d[1]), expected ${w}x${h}" }
    $script:expected[$out] = "${w}x${h}"
}

$sizes = 16, 24, 32, 48, 64, 128, 256, 512, 1024
$work = Join-Path $tmp 'png'
foreach ($n in $sizes) {
    $svg = if ($n -le 32) { 'guitarcraft-small.svg' } else { 'guitarcraft.svg' }
    Render $svg $n $n "$work\$n.png"
}

# ico (16-256) / master png
Render 'guitarcraft.svg' 1024 1024 "$icons\guitarcraft-1024.png"
$ico = 16, 24, 32, 48, 64, 128, 256 | ForEach-Object { "$work\$_.png" }
python "$PSScriptRoot\pack_icons.py" ico "$icons\guitarcraft.ico" @ico
Copy-Item "$icons\guitarcraft.ico" (Join-Path $root 'composeApp\src\desktopMain\resources\icons\GuitarCRAFT.ico') -Force
Copy-Item "$work\256.png" (Join-Path $root 'composeApp\src\desktopMain\resources\icons\guitarcraft-256.png') -Force

# icns (macOS grid: tile = 824/1024 of canvas, centred)
$pairs = @()
foreach ($e in @(@('icp4', 16), @('icp5', 32), @('icp6', 64), @('ic07', 128), @('ic08', 256), @('ic09', 512), @('ic10', 1024))) {
    $o = "$work\icns$($e[1]).png"
    Render 'guitarcraft.svg' $e[1] $e[1] $o 'pad'
    $pairs += "$($e[0])=$o"
}
python "$PSScriptRoot\pack_icons.py" icns "$icons\guitarcraft.icns" @pairs

# Linux hicolor
foreach ($n in 16, 24, 32, 48, 64, 128, 256, 512) {
    Copy-Item "$work\$n.png" (New-Item -ItemType Directory -Force "$icons\hicolor\${n}x$n\apps").FullName -Force
    Move-Item "$icons\hicolor\${n}x$n\apps\$n.png" "$icons\hicolor\${n}x$n\apps\com.guitarcraft.app.png" -Force
    $script:expected["$icons\hicolor\${n}x$n\apps\com.guitarcraft.app.png"] = "${n}x$n"
}
New-Item -ItemType Directory -Force "$icons\hicolor\scalable\apps" | Out-Null
Copy-Item "$icons\guitarcraft.svg" "$icons\hicolor\scalable\apps\com.guitarcraft.app.svg" -Force

# Android
$res = Join-Path $root 'androidApp\src\main\res'
$dens = @{ mdpi = @(48, 108); hdpi = @(72, 162); xhdpi = @(96, 216); xxhdpi = @(144, 324); xxxhdpi = @(192, 432) }
foreach ($k in $dens.Keys) {
    $l = $dens[$k][0]; $f = $dens[$k][1]; $m = "$res\mipmap-$k"
    $svgL = if ($l -le 32) { 'guitarcraft-small.svg' } else { 'guitarcraft.svg' }
    Render $svgL $l $l "$m\ic_launcher.png"
    Render $svgL $l $l "$m\ic_launcher_round.png" 'round'
    Render 'guitarcraft-foreground.svg' $f $f "$m\ic_launcher_foreground.png"
    Render 'guitarcraft-monochrome.svg' $f $f "$m\ic_launcher_monochrome.png"
}

# Stores: Play (square, no rounded corners; Play masks it), feature graphic, itch.io
$st = "$icons\store"
Render 'guitarcraft.svg' 512 512 "$st\play-icon-512.png" 'square'
Render 'store\feature-graphic.svg' 1024 500 "$st\feature-graphic.png"
Render 'store\itch-cover.svg' 630 500 "$st\itch-cover-630x500.png"
Render 'store\itch-cover.svg' 315 250 "$st\itch-thumb-315x250.png"

# F-Droid / fastlane
foreach ($loc in 'en-US', 'pt-BR') {
    $im = Join-Path $root "fastlane\metadata\android\$loc\images"
    New-Item -ItemType Directory -Force $im | Out-Null
    Copy-Item "$st\play-icon-512.png" "$im\icon.png" -Force
    Copy-Item "$st\feature-graphic.png" "$im\featureGraphic.png" -Force
    $script:expected["$im\icon.png"] = '512x512'
    $script:expected["$im\featureGraphic.png"] = '1024x500'
}

# Self-check
$bad = 0
foreach ($p in $script:expected.Keys) {
    $d = PngSize $p
    if ("$($d[0])x$($d[1])" -ne $script:expected[$p]) { Write-Host "BAD $p"; $bad++ }
}
foreach ($p in "$icons\guitarcraft.ico", "$icons\guitarcraft.icns", "$icons\hicolor\scalable\apps\com.guitarcraft.app.svg",
               (Join-Path $root 'composeApp\src\desktopMain\resources\icons\GuitarCRAFT.ico')) {
    if (-not (Test-Path $p) -or (Get-Item $p).Length -lt 100) { Write-Host "MISSING $p"; $bad++ }
}
$ib = [IO.File]::ReadAllBytes("$icons\guitarcraft.ico")
if ($ib[4] -ne 7) { Write-Host 'ico entry count != 7'; $bad++ }
if ([Text.Encoding]::ASCII.GetString([IO.File]::ReadAllBytes("$icons\guitarcraft.icns"), 0, 4) -ne 'icns') { Write-Host 'bad icns'; $bad++ }
Remove-Item $tmp -Recurse -Force -ErrorAction SilentlyContinue
if ($bad) { throw "$bad icon checks failed" }
Write-Host "OK: $($script:expected.Count) PNGs + ico/icns verified"



