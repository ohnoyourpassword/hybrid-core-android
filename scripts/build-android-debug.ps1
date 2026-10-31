$ErrorActionPreference = 'Stop'
$Root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$AndroidDir = Join-Path $Root 'android'
Push-Location $AndroidDir
try {
    & .\gradlew.bat --no-daemon assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Gradle assembleDebug failed with exit code $LASTEXITCODE" }
} finally { Pop-Location }
Write-Host "APK: $(Join-Path $AndroidDir 'app\build\outputs\apk\debug\app-debug.apk')"
