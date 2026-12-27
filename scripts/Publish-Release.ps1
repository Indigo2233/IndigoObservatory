# End-to-end local Release build, manifest generation, asset verification, and
# GitHub Release publication for Indigo Observatory.
param(
    [Parameter(Mandatory = $true)][string]$Tag,
    [string]$Repository = "Indigo2233/IndigoObservatory",
    [string]$NotesFile = "",
    [string]$Notes = "",
    [switch]$Clean,
    [switch]$SkipBuild,
    [switch]$SkipLint,
    [switch]$Clobber,
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot

function Import-LocalReleaseSigning {
    $androidDir = Join-Path $env:USERPROFILE ".android"
    $credPath = Join-Path $androidDir "indigo-observatory-release.credential.xml"
    $keystorePath = Join-Path $androidDir "indigo-observatory-release.jks"
    $oldKeystorePath = Join-Path $androidDir "debug.keystore"

    if (-not (Test-Path -LiteralPath $credPath)) {
        throw "Maintainer credential not found at $credPath"
    }
    if (-not (Test-Path -LiteralPath $keystorePath)) {
        throw "Maintainer keystore not found at $keystorePath"
    }
    if (-not (Test-Path -LiteralPath $oldKeystorePath)) {
        throw "Legacy keystore not found at $oldKeystorePath"
    }

    $cred = Import-Clixml -LiteralPath $credPath
    $password = $cred.GetNetworkCredential().Password
    $env:ANDROID_RELEASE_KEYSTORE = $keystorePath
    $env:ANDROID_RELEASE_KEY_ALIAS = $cred.UserName
    $env:ANDROID_RELEASE_STORE_PASSWORD = $password
    $env:ANDROID_RELEASE_KEY_PASSWORD = $password
    $env:ANDROID_RELEASE_OLD_KEYSTORE = $oldKeystorePath
    $env:ANDROID_RELEASE_OLD_KEY_ALIAS = "androiddebugkey"
    if ([string]::IsNullOrWhiteSpace($env:ANDROID_RELEASE_OLD_STORE_PASSWORD)) {
        $env:ANDROID_RELEASE_OLD_STORE_PASSWORD = "android"
    }
    if ([string]::IsNullOrWhiteSpace($env:ANDROID_RELEASE_OLD_KEY_PASSWORD)) {
        $env:ANDROID_RELEASE_OLD_KEY_PASSWORD = "android"
    }
}

Push-Location $root
try {
    $headCommit = ((@(& git rev-parse HEAD) -join "").Trim())
    if ([string]::IsNullOrWhiteSpace($headCommit)) {
        throw "Failed to resolve git HEAD commit."
    }

    if (-not $SkipBuild) {
        Import-LocalReleaseSigning
        $buildArgs = @{ Release = $true; NonCommercial = $true }
        if ($Clean) { $buildArgs["Clean"] = $true }
        if ($SkipLint) { $buildArgs["SkipLint"] = $true }
        & (Join-Path $root "Build.ps1") @buildArgs
        if ($LASTEXITCODE -ne 0) {
            throw "Build.ps1 failed with exit code $LASTEXITCODE"
        }
    }

    $manifestArgs = @{ Tag = $Tag; Repository = $Repository }
    if (-not [string]::IsNullOrWhiteSpace($NotesFile)) {
        $manifestArgs["NotesFile"] = $NotesFile
    }
    & (Join-Path $root "scripts\Write-UpdateManifest.ps1") @manifestArgs
    if ($LASTEXITCODE -ne 0) {
        throw "Write-UpdateManifest.ps1 failed with exit code $LASTEXITCODE"
    }

    $installerDir = Join-Path $root "bin\Installer"
    $assets = @(
        (Join-Path $installerDir "IndigoObservatory_android.apk"),
        (Join-Path $installerDir "IndigoObservatory_android.apk.sha256"),
        (Join-Path $installerDir "IndigoObservatory_android.build-info.txt"),
        (Join-Path $installerDir "update.json")
    )
    foreach ($asset in $assets) {
        if (-not (Test-Path -LiteralPath $asset)) {
            throw "Required release asset missing: $asset"
        }
        $item = Get-Item -LiteralPath $asset
        if ($item.Length -le 0) {
            throw "Required release asset is empty: $asset"
        }
    }

    $updateJson = Get-Content -LiteralPath (Join-Path $installerDir "update.json") -Raw | ConvertFrom-Json
    $expectedUrl = "https://github.com/$Repository/releases/download/$Tag/IndigoObservatory_android.apk"
    if ($updateJson.apkUrl -ne $expectedUrl) {
        throw "update.json apkUrl mismatch: expected '$expectedUrl', got '$($updateJson.apkUrl)'"
    }

    Write-Host "Verified 4 release assets for $Tag ($headCommit):"
    foreach ($asset in $assets) {
        $item = Get-Item -LiteralPath $asset
        Write-Host ("  - {0} ({1} bytes)" -f $item.Name, $item.Length)
    }

    if ($DryRun) {
        Write-Host "DryRun enabled; skipping git tag and GitHub Release upload."
        return
    }

    function Invoke-Checked {
        param(
            [Parameter(Mandatory = $true)][string]$Exe,
            [Parameter(Mandatory = $true)][string[]]$ArgsList
        )
        & $Exe @ArgsList
        if ($LASTEXITCODE -ne 0) {
            throw "$Exe $($ArgsList -join ' ') failed with exit code $LASTEXITCODE"
        }
    }

    if ($Clobber) {
        Invoke-Checked "git" @("tag", "-f", $Tag, $headCommit)
        Invoke-Checked "git" @("push", "-f", "origin", $Tag)
        Invoke-Checked "gh" (@("release", "upload", $Tag) + $assets + @("--clobber"))
    } else {
        Invoke-Checked "git" @("tag", $Tag, $headCommit)
        Invoke-Checked "git" @("push", "origin", $Tag)
        $releaseArgs = @("release", "create", $Tag) + $assets + @("--title", "Indigo Observatory $Tag")
        if (-not [string]::IsNullOrWhiteSpace($NotesFile)) {
            $releaseArgs += @("--notes-file", $NotesFile)
        } elseif (-not [string]::IsNullOrWhiteSpace($Notes)) {
            $releaseArgs += @("--notes", $Notes)
        } else {
            $releaseArgs += @("--generate-notes")
        }
        Invoke-Checked "gh" $releaseArgs
    }
} finally {
    Pop-Location
}
