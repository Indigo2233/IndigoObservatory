<#
.SYNOPSIS
    Run the Indigo Observatory Web Remote Mount Manual-Jog browser regression suite.
.DESCRIPTION
    Serves the production Compose Wasm distribution via a zero-dependency simulated Host
    (strict same-origin CSP, Cookie auth, explicit control lease, viewer field projection)
    and drives local Chromium via CDP to verify real Compose UI mount manual jog gestures.

    Does NOT invoke Gradle, install global dependencies, or touch real hardware.
.EXAMPLE
    # 1. Build the production Wasm bundle first:
    #    .\gradlew.bat :remote-shared:wasmJsBrowserDistribution
    # 2. Run the full browser regression suite:
    .\scripts\Test-RemoteWebMount.ps1
.EXAMPLE
    # Run with visible Chrome window and save screenshots + JSON report:
    .\scripts\Test-RemoteWebMount.ps1 -Headed -ArtifactsDir .\build\remote-web-report
.EXAMPLE
    # Verify MockRemoteHost + local Chromium CDP harness without a Wasm dist build:
    .\scripts\Test-RemoteWebMount.ps1 -SelfTest
#>
[CmdletBinding()]
param(
    [string]$DistDir = "remote-shared\build\dist\wasmJs\productionExecutable",
    [string]$Python = "",
    [string]$Chrome = "",
    [string]$ArtifactsDir = "",
    [switch]$Headed,
    [switch]$Portrait,
    [switch]$SelfTest
)

$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).ProviderPath

function Test-RealPython {
    param([string]$Path)
    if (-not $Path -or -not (Test-Path $Path)) { return $false }
    if ($Path -like "*\WindowsApps\*") { return $false }
    try {
        $ver = & $Path --version 2>&1
        return ($LASTEXITCODE -eq 0 -and ("$ver" -match "^Python 3\."))
    } catch {
        return $false
    }
}

function Resolve-PythonExe {
    param([string]$Explicit)
    if ($Explicit) {
        if (-not (Test-Path $Explicit)) {
            throw "Specified Python executable not found: $Explicit"
        }
        return $Explicit
    }
    foreach ($name in @("python", "python3")) {
        $cmds = Get-Command $name -All -ErrorAction SilentlyContinue
        foreach ($c in $cmds) {
            if (Test-RealPython $c.Source) { return $c.Source }
        }
    }
    $candidates = @(
        "D:\ProgramData\anaconda3\python.exe",
        "C:\ProgramData\anaconda3\python.exe",
        "$env:USERPROFILE\anaconda3\python.exe",
        "$env:USERPROFILE\miniconda3\python.exe",
        "$env:LOCALAPPDATA\Programs\Python\Python313\python.exe",
        "$env:LOCALAPPDATA\Programs\Python\Python312\python.exe",
        "$env:LOCALAPPDATA\Programs\Python\Python311\python.exe"
    )
    foreach ($c in $candidates) {
        if (Test-RealPython $c) { return $c }
    }
    throw "Python 3.9+ not found. Pass -Python <path> or ensure a real Python 3 is in PATH."
}

$pyExe = Resolve-PythonExe -Explicit $Python
$runner = Join-Path $RepoRoot "scripts\remote_web\test_mount_manual_move.py"

$cliArgs = @($runner)
if ($SelfTest) {
    $cliArgs += "--self-test"
} else {
    $resolvedDist = if ([System.IO.Path]::IsPathRooted($DistDir)) { $DistDir } else { Join-Path $RepoRoot $DistDir }
    $cliArgs += @("--dist-dir", $resolvedDist)
}
if ($Chrome) {
    $cliArgs += @("--chrome", $Chrome)
}
if ($Portrait) {
    $cliArgs += "--portrait"
}
if ($Headed) {
    $cliArgs += "--headed"
}
if ($ArtifactsDir) {
    $cliArgs += @("--artifacts-dir", $ArtifactsDir)
}

Write-Host "[remote-web] Python: $pyExe"
Write-Host "[remote-web] Runner: $runner"
$ErrorActionPreference = "Continue"
$oldTemp = $env:TEMP
$oldTmp = $env:TMP
try {
    $tempDir = New-Item -ItemType Directory -Force -Path (Join-Path $RepoRoot "build\remote-web-tmp")
    $env:TEMP = $env:TMP = $tempDir.FullName
    & $pyExe -B -X utf8 @cliArgs
    $result = $LASTEXITCODE
} finally {
    $env:TEMP = $oldTemp
    $env:TMP = $oldTmp
}
exit $result
