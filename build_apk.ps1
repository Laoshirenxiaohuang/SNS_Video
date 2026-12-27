param(
    [switch]$Release
)

$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$toolchain = Join-Path $projectRoot '.toolchain'
$env:JAVA_HOME = Join-Path $toolchain 'jdk-17'
$env:ANDROID_HOME = Join-Path $toolchain 'android-sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:PATH = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:PATH"

$localGradle = Join-Path $toolchain 'gradle-8.11.1\bin\gradle.bat'
$gradleCmd = if (Test-Path $localGradle) { $localGradle } else { '.\gradlew.bat' }

Push-Location $projectRoot
try {
    Write-Host "Running unit tests with $gradleCmd..." -ForegroundColor Cyan
    & $gradleCmd testDebugUnitTest --no-daemon
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    if ($Release) {
        Write-Host "Building signed Release APK..." -ForegroundColor Cyan
        & $gradleCmd assembleRelease --no-daemon
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
        $apk = Join-Path $projectRoot 'app\build\outputs\apk\release\app-release.apk'
    } else {
        Write-Host "Building Debug APK..." -ForegroundColor Cyan
        & $gradleCmd assembleDebug --no-daemon
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
        $apk = Join-Path $projectRoot 'app\build\outputs\apk\debug\app-debug.apk'
    }

    if (Test-Path $apk) {
        $sizeMB = [math]::Round((Get-Item $apk).Length / 1MB, 2)
        Write-Host "APK built successfully: $apk ($sizeMB MB)" -ForegroundColor Green
    } else {
        Write-Error "APK file not found at $apk"
    }
} finally {
    Pop-Location
}
