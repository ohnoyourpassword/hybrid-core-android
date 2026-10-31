param(
    [ValidateSet('all', 'arm64-v8a', 'x86_64')]
    [string]$Abi = 'all',
    [string]$SingBoxZip = ''
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

function Invoke-Checked {
    param([string]$Exe, [string[]]$Arguments)
    & $Exe @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "Command failed ($LASTEXITCODE): $Exe $($Arguments -join ' ')"
    }
}

$Root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
if ([string]::IsNullOrWhiteSpace($SingBoxZip)) {
    $SingBoxZip = Join-Path $Root 'vendor\sing-box-testing.zip'
}
if (-not (Test-Path -LiteralPath $SingBoxZip -PathType Leaf)) {
    throw "Sing-box source archive not found: $SingBoxZip"
}

$GoCommand = Get-Command go -ErrorAction SilentlyContinue
$JavaCommand = Get-Command java -ErrorAction SilentlyContinue
if (-not $GoCommand) { throw 'Go is missing from PATH.' }
if (-not $JavaCommand) { throw 'Java is missing from PATH.' }
if (-not (Get-Command python -ErrorAction SilentlyContinue) -and -not (Get-Command py -ErrorAction SilentlyContinue)) {
    throw 'Python 3 is required for AAR verification. Install Python 3 and add it to PATH.'
}

$PythonCommand = if (Get-Command py -ErrorAction SilentlyContinue) { 'py' } else { 'python' }
$PythonPrefix = if ($PythonCommand -eq 'py') { @('-3') } else { @() }
Invoke-Checked $PythonCommand ($PythonPrefix + @((Join-Path $Root 'scripts\verify-xray.py'), (Join-Path $Root 'vendor\xray-android-arm64-v8a.zip'), 'arm64-v8a'))
Invoke-Checked $PythonCommand ($PythonPrefix + @((Join-Path $Root 'scripts\verify-xray.py'), (Join-Path $Root 'vendor\xray-android-x86_64.zip'), 'x86_64'))

$SdkRoot = $env:ANDROID_SDK_ROOT
if ([string]::IsNullOrWhiteSpace($SdkRoot)) { $SdkRoot = $env:ANDROID_HOME }
if ([string]::IsNullOrWhiteSpace($SdkRoot)) { $SdkRoot = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not (Test-Path -LiteralPath $SdkRoot -PathType Container)) { throw "Android SDK not found: $SdkRoot" }
$ExpectedSourceSha = 'ddc143c44c9fc7298ad0ba0ad3a2ce9a940940ac0e2e38a4a71d2907d119fc83'
$SourceArchiveSha = (Get-FileHash $SingBoxZip -Algorithm SHA256).Hash.ToLowerInvariant()
if ($SourceArchiveSha -ne $ExpectedSourceSha) { throw "Sing-box source ZIP SHA256 mismatch; expected $ExpectedSourceSha, got $SourceArchiveSha" }

$NdkVersion = '28.0.13004108'
$NdkDir = Join-Path $SdkRoot "ndk\$NdkVersion"
if (-not (Test-Path (Join-Path $SdkRoot 'licenses\android-sdk-license'))) {
    throw "Android SDK license not accepted. Run: sdkmanager --licenses"
}
if (-not (Test-Path (Join-Path $NdkDir 'source.properties'))) {
    throw "Android NDK $NdkVersion is not installed. Install it through sdkmanager."
}
if (-not (Test-Path (Join-Path $SdkRoot 'platforms\android-35\android.jar'))) {
    throw 'Android SDK Platform 35 is missing. Install: platforms;android-35'
}

$JavaVersion = (& java --version 2>&1 | Out-String)
if ($JavaVersion -notmatch '(?m)^openjdk 17(?:\.|\s)') {
    throw "This source checkout explicitly checks for OpenJDK 17. Detected: $($JavaVersion.Trim())"
}

$env:ANDROID_HOME = $SdkRoot
$env:ANDROID_SDK_ROOT = $SdkRoot
$env:ANDROID_NDK_HOME = $NdkDir
$env:NDK = $NdkDir
$env:GOTOOLCHAIN = 'go1.25.5'

$WorkDir = Join-Path $Root '.build\libbox'
$UnpackDir = Join-Path $WorkDir 'unpacked'
$OutputDir = Join-Path $Root 'artifacts\libbox'
if (Test-Path $UnpackDir) { Remove-Item $UnpackDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $UnpackDir, $OutputDir | Out-Null
Expand-Archive -LiteralPath $SingBoxZip -DestinationPath $UnpackDir -Force

$BuildMain = Get-ChildItem -Path $UnpackDir -Filter 'main.go' -File -Recurse |
    Where-Object { $_.FullName -match '[\\/]cmd[\\/]internal[\\/]build_libbox[\\/]main\.go$' } |
    Select-Object -First 1
if (-not $BuildMain) { throw 'Archive lacks cmd/internal/build_libbox/main.go' }
$SourceRoot = $BuildMain.Directory.Parent.Parent.Parent.FullName
$GoMod = Join-Path $SourceRoot 'go.mod'
if (-not (Test-Path $GoMod)) { throw 'Could not locate source go.mod' }
$GoDirective = (Select-String -Path $GoMod -Pattern '^go\s+([0-9.]+)' | Select-Object -First 1).Matches.Groups[1].Value
if ($GoDirective -ne '1.25.5') { throw "Expected go 1.25.5 in source go.mod, found '$GoDirective'" }
$CronetPin = (Get-Content (Join-Path $SourceRoot '.github\CRONET_GO_VERSION') -Raw).Trim()
if ($CronetPin -notmatch '^[0-9a-f]{40}$') { throw 'Invalid .github/CRONET_GO_VERSION pin' }
$CronetShort = $CronetPin.Substring(0, 12)
if (-not (Select-String -Path $GoMod -SimpleMatch "github.com/sagernet/cronet-go v0.0.0-20261023060337-$CronetShort" -Quiet)) {
    throw 'Cronet-Go commit pin in go.mod does not match .github/CRONET_GO_VERSION'
}

Write-Host "Source: $SourceRoot"
Write-Host "Go directive: $GoDirective; Cronet-Go pin: $CronetPin"
Write-Host "JDK: $($JavaVersion.Trim())"
Write-Host "Android NDK: $NdkVersion; ABI: $Abi"

$Gopath = (& go env GOPATH).Trim()
if ($LASTEXITCODE -ne 0) { throw 'Could not query GOPATH' }
$GoBin = Join-Path $Gopath 'bin'
$env:PATH = "$GoBin;$env:PATH"

# Go install with @version is intentionally executed outside the sing-box module.
Push-Location $Root
try {
    Invoke-Checked 'go' @('install', 'github.com/sagernet/gomobile/cmd/gomobile@v0.1.13')
    Invoke-Checked 'go' @('install', 'github.com/sagernet/gomobile/cmd/gobind@v0.1.13')
} finally { Pop-Location }
if (-not (Test-Path (Join-Path $GoBin 'gomobile.exe'))) { throw 'gomobile.exe was not installed' }
if (-not (Test-Path (Join-Path $GoBin 'gobind.exe'))) { throw 'gobind.exe was not installed' }

Push-Location $SourceRoot
try {
    Invoke-Checked 'go' @('version')
    Invoke-Checked 'gomobile' @('init')
    Invoke-Checked 'go' @('mod', 'download')
    $BuildArgs = @('run', './cmd/internal/build_libbox', '-target', 'android')
    switch ($Abi) {
        'arm64-v8a' { $BuildArgs += @('-platform', 'android/arm64') }
        'x86_64' { $BuildArgs += @('-platform', 'android/amd64') }
    }
    Invoke-Checked 'go' $BuildArgs
} finally { Pop-Location }

$MainAar = Join-Path $SourceRoot 'libbox.aar'
$LegacyAar = Join-Path $SourceRoot 'libbox-legacy.aar'
if (-not (Test-Path $MainAar -PathType Leaf)) { throw 'libbox.aar was not generated' }
if (-not (Test-Path $LegacyAar -PathType Leaf)) { throw 'libbox-legacy.aar was not generated' }
Copy-Item $MainAar (Join-Path $OutputDir 'libbox.aar') -Force
Copy-Item $LegacyAar (Join-Path $OutputDir 'libbox-legacy.aar') -Force

$RequiredAbis = if ($Abi -eq 'all') { @('arm64-v8a', 'x86_64') } else { @($Abi) }
$Python = $PythonCommand
$VerifyScript = Join-Path $Root 'scripts\verify-aar.py'
foreach ($AarName in @('libbox.aar', 'libbox-legacy.aar')) {
    $VerifyArgs = @()
    $VerifyArgs += $PythonPrefix
    $VerifyArgs += @($VerifyScript, (Join-Path $OutputDir $AarName))
    $VerifyArgs += $RequiredAbis
    Invoke-Checked $Python $VerifyArgs
}

$AppLibs = Join-Path $Root 'android\app\libs'
New-Item -ItemType Directory -Force -Path $AppLibs | Out-Null
Copy-Item (Join-Path $OutputDir 'libbox.aar') (Join-Path $AppLibs 'libbox.aar') -Force

$HashLines = foreach ($Name in @('libbox.aar', 'libbox-legacy.aar')) {
    $Hash = (Get-FileHash (Join-Path $OutputDir $Name) -Algorithm SHA256).Hash.ToLowerInvariant()
    "$Hash  $Name"
}
Set-Content -Path (Join-Path $OutputDir 'SHA256SUMS') -Value $HashLines -Encoding ascii
$SourceHash = $SourceArchiveSha
$GoVersion = (& go version | Out-String).Trim()
@"
Hybrid Core libbox build
Source archive SHA256: $SourceHash
Go module directive: $GoDirective
Go runtime: $GoVersion
JDK: $($JavaVersion.Trim())
Android NDK: $NdkVersion
Cronet-Go source commit pin: $CronetPin
ABI selection: $Abi
SagerNet gomobile/gobind CLI: v0.1.13
Artifacts: libbox.aar (Android API 24), libbox-legacy.aar (Android API 21)
The source ZIP has no .git metadata; upstream git describe version is unavailable.
"@ | Set-Content -Path (Join-Path $OutputDir 'build-info.txt') -Encoding utf8

Write-Host "SUCCESS. AAR files: $OutputDir"
Write-Host "Main AAR installed in Hybrid Core: $AppLibs\libbox.aar"
