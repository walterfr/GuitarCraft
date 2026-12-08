$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$sourceDir = Join-Path $repoRoot 'assets/app-icon/store'
$outputDir = Join-Path $PSScriptRoot 'screenshots'
New-Item -ItemType Directory -Force -Path $outputDir | Out-Null

$codec = [System.Drawing.Imaging.ImageCodecInfo]::GetImageEncoders() |
    Where-Object MimeType -eq 'image/jpeg' |
    Select-Object -First 1
$quality = [System.Drawing.Imaging.Encoder]::Quality
$names = @('studio', 'grandstaff-lyrics', 'light-paper')

for ($i = 0; $i -lt $names.Count; $i++) {
    $source = [System.Drawing.Bitmap]::FromFile((Join-Path $sourceDir "itch-screenshot-$($i + 1)-$($names[$i]).png"))
    $target = [System.Drawing.Bitmap]::new(1200, 750)
    $graphics = [System.Drawing.Graphics]::FromImage($target)
    $parameters = [System.Drawing.Imaging.EncoderParameters]::new(1)
    try {
        $graphics.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
        $graphics.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
        $graphics.Clear([System.Drawing.Color]::FromArgb(11, 11, 12))
        $graphics.DrawImage($source, [System.Drawing.Rectangle]::new(0, 37, 1200, 675),
            [System.Drawing.Rectangle]::new(0, 0, $source.Width, $source.Height),
            [System.Drawing.GraphicsUnit]::Pixel)
        $parameters.Param[0] = [System.Drawing.Imaging.EncoderParameter]::new($quality, [long]84)
        $path = Join-Path $outputDir "$($names[$i]).jpg"
        $target.Save($path, $codec, $parameters)
    } finally {
        $parameters.Dispose()
        $graphics.Dispose()
        $target.Dispose()
        $source.Dispose()
    }

    $check = [System.Drawing.Image]::FromFile($path)
    try {
        if ($check.Width -ne 1200 -or $check.Height -ne 750) { throw "Wrong dimensions: $path" }
    } finally {
        $check.Dispose()
    }
    $jpegText = [Text.Encoding]::ASCII.GetString([IO.File]::ReadAllBytes($path))
    if ($jpegText.Contains('Exif') -or $jpegText.Contains('http://ns.adobe.com/xap/1.0/')) {
        throw "Unexpected EXIF/XMP metadata: $path"
    }
    if ((Get-Item -LiteralPath $path).Length -ge 150KB) { throw "Screenshot is >=150 KiB: $path" }
}

Write-Host "OK: 3 JPEGs, 1200x750, no EXIF/XMP metadata, each <150 KiB"
