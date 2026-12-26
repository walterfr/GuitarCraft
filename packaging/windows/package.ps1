# Builds Windows MSI installer (WiX v5) and portable ZIP archive for GuitarCraft.
# Usage: powershell -ExecutionPolicy Bypass -File packaging\windows\package.ps1 [-Arch x64|arm64] [-Version X.Y.Z] [-OutDir path] [-SkipBuild]
[CmdletBinding()]
param(
    [ValidateSet('x64', 'arm64')]
    [string]$Arch = 'x64',
    [string]$Version = '',
    [string]$OutDir = '',
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'

$Root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$RustDir = Join-Path $Root 'rust'
$WxsPath = Join-Path $PSScriptRoot 'guitarcraft.wxs'
$IconPath = Join-Path $Root 'assets\app-icon\guitarcraft.ico'
$SampleGp = Join-Path $Root 'composeApp\src\desktopMain\resources\sample.gp'

if (-not (Test-Path -LiteralPath $WxsPath)) {
    throw "Missing WiX source file: $WxsPath"
}
if (-not (Test-Path -LiteralPath $IconPath)) {
    throw "Missing icon file: $IconPath"
}

$TargetMap = @{
    'x64'   = 'x86_64-pc-windows-msvc'
    'arm64' = 'aarch64-pc-windows-msvc'
}
$MachineMap = @{
    'x64'   = [uint16]0x8664
    'arm64' = [uint16]0xAA64
}
$Target = $TargetMap[$Arch]
$ExpectedMachine = $MachineMap[$Arch]

if ([string]::IsNullOrWhiteSpace($Version)) {
    $CargoTomlPath = Join-Path $RustDir 'Cargo.toml'
    $CargoText = Get-Content -Path $CargoTomlPath -Raw -Encoding UTF8
    if ($CargoText -match '(?ms)^\[workspace\.package\]\s*(?:(?!^\[).)*?^\s*version\s*=\s*"([^"]+)"') {
        $Version = $Matches[1]
    } else {
        throw "Could not determine [workspace.package] version from $CargoTomlPath"
    }
}

$Version = $Version.Trim()
if ($Version.StartsWith('v')) {
    $Version = $Version.Substring(1)
}
if ($Version -match '^(\d+)\.(\d+)\.(\d+)') {
    $MsiVersion = "$($Matches[1]).$($Matches[2]).$($Matches[3])"
} else {
    throw "Version '$Version' does not start with a 3-part numeric version (X.Y.Z)."
}

$PackageWorkRoot = Join-Path $RustDir 'target\windows-package'
if ([string]::IsNullOrWhiteSpace($OutDir)) {
    $Dist = Join-Path $PackageWorkRoot 'dist'
} else {
    $Dist = $OutDir
}
New-Item -ItemType Directory -Force -Path $Dist | Out-Null
$Dist = (Resolve-Path -LiteralPath $Dist).Path

function Assert-PeBinary {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)][uint16]$ExpectedMachine,
        [Parameter(Mandatory = $true)][uint16]$ExpectedSubsystem
    )

    if (-not (Test-Path -LiteralPath $Path)) {
        throw "Missing binary: $Path"
    }

    $fs = [System.IO.File]::OpenRead($Path)
    try {
        $br = New-Object System.IO.BinaryReader($fs)
        try {
            $dosMagic = $br.ReadUInt16()
            if ($dosMagic -ne 0x5A4D) {
                throw "Invalid DOS header (not MZ) in $Path"
            }
            $fs.Seek(0x3C, [System.IO.SeekOrigin]::Begin) | Out-Null
            $peOffset = $br.ReadUInt32()
            $fs.Seek($peOffset, [System.IO.SeekOrigin]::Begin) | Out-Null
            $peSig = $br.ReadUInt32()
            if ($peSig -ne 0x00004550) {
                throw "Invalid PE signature in $Path"
            }
            $machine = $br.ReadUInt16()
            if ($machine -ne $ExpectedMachine) {
                throw ("Unexpected COFF Machine in {0}: 0x{1:X4} (expected 0x{2:X4})" -f $Path, $machine, $ExpectedMachine)
            }
            # Skip remaining 18 bytes of COFF header to reach Optional Header.
            $fs.Seek(18, [System.IO.SeekOrigin]::Current) | Out-Null
            $optMagic = $br.ReadUInt16()
            if ($optMagic -ne 0x020B -and $optMagic -ne 0x010B) {
                throw ("Unexpected PE Optional Header magic in {0}: 0x{1:X4}" -f $Path, $optMagic)
            }
            # Subsystem is at offset 68 (0x44) from Optional Header start (2 bytes already read).
            $fs.Seek(66, [System.IO.SeekOrigin]::Current) | Out-Null
            $subsystem = $br.ReadUInt16()
            if ($subsystem -ne $ExpectedSubsystem) {
                throw ("Unexpected PE Subsystem in {0}: {1} (expected {2})" -f $Path, $subsystem, $ExpectedSubsystem)
            }
        } finally {
            $br.Dispose()
        }
    } finally {
        $fs.Dispose()
    }
}

$BinSourceDir = Join-Path $RustDir "target\$Target\release"

if (-not $SkipBuild) {
    Write-Host "Building guitarcraft and guitarcraft-cli for $Target..."
    $prevWinres = $env:GUITARCRAFT_REQUIRE_WINRES
    $env:GUITARCRAFT_REQUIRE_WINRES = '1'
    Push-Location $RustDir
    try {
        & cargo build --release --locked --target $Target -p guitarcraft -p guitarcraft-cli
        if ($LASTEXITCODE -ne 0) {
            throw "cargo build failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
        if ($null -eq $prevWinres) {
            Remove-Item Env:GUITARCRAFT_REQUIRE_WINRES -ErrorAction SilentlyContinue
        } else {
            $env:GUITARCRAFT_REQUIRE_WINRES = $prevWinres
        }
    }
} elseif (-not (Test-Path -LiteralPath (Join-Path $BinSourceDir 'guitarcraft.exe'))) {
    $FallbackBinDir = Join-Path $RustDir 'target\release'
    if (Test-Path -LiteralPath (Join-Path $FallbackBinDir 'guitarcraft.exe')) {
        $BinSourceDir = $FallbackBinDir
    }
}

$GuiExeSrc = Join-Path $BinSourceDir 'guitarcraft.exe'
$CliExeSrc = Join-Path $BinSourceDir 'guitarcraft-cli.exe'

Write-Host "Verifying PE headers in $BinSourceDir..."
Assert-PeBinary -Path $GuiExeSrc -ExpectedMachine $ExpectedMachine -ExpectedSubsystem 2
Assert-PeBinary -Path $CliExeSrc -ExpectedMachine $ExpectedMachine -ExpectedSubsystem 3

$LegalFiles = @('NOTICE', 'LICENSE-MIT', 'LICENSE-APACHE', 'ATTRIBUTION.md', 'THIRD_PARTY_NOTICES.md', 'licenses\MPL-2.0.txt', 'licenses\Fonts-and-icons.txt')
foreach ($f in $LegalFiles) {
    $p = Join-Path $Root $f
    if (-not (Test-Path -LiteralPath $p)) {
        throw "Missing required file: $p"
    }
}
$ReadmePath = Join-Path $Root 'README.md'
if (-not (Test-Path -LiteralPath $ReadmePath)) {
    throw "Missing required file: $ReadmePath"
}

$StageDir = Join-Path $PackageWorkRoot $Arch
if (Test-Path -LiteralPath $StageDir) {
    Remove-Item -LiteralPath $StageDir -Recurse -Force
}
New-Item -ItemType Directory -Force -Path $StageDir | Out-Null

Copy-Item -LiteralPath $GuiExeSrc -Destination $StageDir -Force
Copy-Item -LiteralPath $CliExeSrc -Destination $StageDir -Force
foreach ($f in $LegalFiles) {
    $dest = Join-Path $StageDir $f
    New-Item -ItemType Directory -Force -Path (Split-Path $dest -Parent) | Out-Null
    Copy-Item -LiteralPath (Join-Path $Root $f) -Destination $dest -Force
}

$wixCmd = Get-Command wix -ErrorAction SilentlyContinue
if (-not $wixCmd) {
    throw "WiX CLI ('wix') not found on PATH."
}

$extList = & wix extension list -g
$extText = ($extList | Out-String)
if ($extText -notmatch 'WixToolset\.UI\.wixext\s+5\.0\.2') {
    Write-Host 'Installing WiX extension WixToolset.UI.wixext/5.0.2...'
    & wix extension add -g WixToolset.UI.wixext/5.0.2
    if ($LASTEXITCODE -ne 0) {
        throw "wix extension add failed with exit code $LASTEXITCODE"
    }
}

$MsiName = "guitarcraft-$Version-windows-$Arch.msi"
$MsiPath = Join-Path $Dist $MsiName
$WixPdbPath = [System.IO.Path]::ChangeExtension($MsiPath, '.wixpdb')
if (Test-Path -LiteralPath $MsiPath) { Remove-Item -LiteralPath $MsiPath -Force }
if (Test-Path -LiteralPath $WixPdbPath) { Remove-Item -LiteralPath $WixPdbPath -Force }

Write-Host "Building MSI: $MsiPath (MSI version $MsiVersion)..."
& wix build -ext WixToolset.UI.wixext -arch $Arch -d "Version=$MsiVersion" -d "BinDir=$StageDir" -d "IconPath=$IconPath" -o $MsiPath $WxsPath
if ($LASTEXITCODE -ne 0) {
    throw "wix build failed with exit code $LASTEXITCODE"
}
if (Test-Path -LiteralPath $WixPdbPath) {
    Remove-Item -LiteralPath $WixPdbPath -Force
}

$PortableName = "guitarcraft-$Version-windows-$Arch-portable"
$PortableDir = Join-Path $PackageWorkRoot $PortableName
if (Test-Path -LiteralPath $PortableDir) {
    Remove-Item -LiteralPath $PortableDir -Recurse -Force
}
New-Item -ItemType Directory -Force -Path $PortableDir | Out-Null

Copy-Item -LiteralPath $GuiExeSrc -Destination $PortableDir -Force
Copy-Item -LiteralPath $CliExeSrc -Destination $PortableDir -Force
New-Item -ItemType File -Path (Join-Path $PortableDir 'portable.txt') -Force | Out-Null
Copy-Item -LiteralPath $ReadmePath -Destination $PortableDir -Force
foreach ($f in $LegalFiles) {
    $dest = Join-Path $PortableDir $f
    New-Item -ItemType Directory -Force -Path (Split-Path $dest -Parent) | Out-Null
    Copy-Item -LiteralPath (Join-Path $Root $f) -Destination $dest -Force
}

$ZipPath = Join-Path $Dist "$PortableName.zip"
if (Test-Path -LiteralPath $ZipPath) {
    Remove-Item -LiteralPath $ZipPath -Force
}
Write-Host "Building portable ZIP: $ZipPath..."
Compress-Archive -Path $PortableDir -DestinationPath $ZipPath -Force

$hostArch = if ($env:PROCESSOR_ARCHITEW6432) { $env:PROCESSOR_ARCHITEW6432 } else { $env:PROCESSOR_ARCHITECTURE }
$canExecute = ($hostArch -eq 'AMD64' -and $Arch -eq 'x64') -or ($hostArch -eq 'ARM64')
if ($canExecute) {
    Write-Host 'Smoke-testing guitarcraft-cli.exe...'
    $StagedCli = Join-Path $StageDir 'guitarcraft-cli.exe'
    & $StagedCli --version
    if ($LASTEXITCODE -ne 0) {
        throw "guitarcraft-cli.exe --version failed with exit code $LASTEXITCODE"
    }
    if (Test-Path -LiteralPath $SampleGp) {
        & $StagedCli info $SampleGp
        if ($LASTEXITCODE -ne 0) {
            throw "guitarcraft-cli.exe info failed with exit code $LASTEXITCODE"
        }
    } else {
        throw "Missing sample score for smoke test: $SampleGp"
    }
} else {
    Write-Host "Skipping smoke test: host architecture '$hostArch' cannot execute '$Arch' binaries."
}

Write-Host "Packaged:"
Write-Host "  MSI: $MsiPath"
Write-Host "  ZIP: $ZipPath"
