# Generates update.json for a published GitHub release. Consumes the
# *.build-info.txt written by Build.ps1 so the manifest cannot drift from the
# signed APK that was actually built.
param(
    [Parameter(Mandatory = $true)][string]$Tag,
    [string]$Repository = "Indigo2233/IndigoObservatory",
    [string]$InstallerDir = "bin/Installer",
    [string]$OutputPath = "",
    [string]$NotesFile = "",
    [switch]$Mandatory,
    [int]$MinSupportedVersionCode = 0
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot

function Resolve-RootRelativePath {
    param([Parameter(Mandatory = $true)][string]$Path)
    if ([IO.Path]::IsPathRooted($Path)) { return $Path }
    return Join-Path $root $Path
}

function Get-StreamSliceSha256Prefix {
    param(
        [Parameter(Mandatory = $true)][IO.Stream]$Stream,
        [Parameter(Mandatory = $true)][long]$Offset,
        [Parameter(Mandatory = $true)][long]$Length,
        [Parameter(Mandatory = $true)][byte[]]$Buffer,
        [int]$PrefixLength = 8
    )
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $null = $Stream.Seek($Offset, [IO.SeekOrigin]::Begin)
        $remaining = $Length
        while ($remaining -gt 0) {
            $toRead = [int][Math]::Min([long]$Buffer.Length, $remaining)
            $read = $Stream.Read($Buffer, 0, $toRead)
            if ($read -le 0) {
                throw "Unexpected end of stream while hashing APK slice at offset $Offset."
            }
            $null = $sha.TransformBlock($Buffer, 0, $read, $null, 0)
            $remaining -= $read
        }
        $null = $sha.TransformFinalBlock($Buffer, 0, 0)
        $prefix = New-Object byte[] $PrefixLength
        [Array]::Copy($sha.Hash, 0, $prefix, 0, $PrefixLength)
        return ,$prefix
    } finally {
        $sha.Dispose()
    }
}

function New-ApkDeltaIndex {
    param([Parameter(Mandatory = $true)][string]$ApkPath)

    $stream = [IO.File]::OpenRead($ApkPath)
    try {
        $fileSize = $stream.Length
        if ($fileSize -lt 22 -or $fileSize -ge [uint32]::MaxValue) {
            throw "Unsupported APK size for IOAI v1 delta index: $fileSize"
        }

        $tailLen = [int][Math]::Min([long]65557, $fileSize)
        $tailStart = $fileSize - $tailLen
        $tail = New-Object byte[] $tailLen
        $null = $stream.Seek($tailStart, [IO.SeekOrigin]::Begin)
        $offsetRead = 0
        while ($offsetRead -lt $tailLen) {
            $r = $stream.Read($tail, $offsetRead, $tailLen - $offsetRead)
            if ($r -le 0) { throw "Failed to read APK EOCD tail." }
            $offsetRead += $r
        }

        $eocdRel = -1
        for ($pos = $tailLen - 22; $pos -ge 0; $pos--) {
            if ([BitConverter]::ToUInt32($tail, $pos) -eq 0x06054b50) {
                $commentLen = [BitConverter]::ToUInt16($tail, $pos + 20)
                if ($pos + 22 + $commentLen -eq $tailLen) {
                    $eocdRel = $pos
                    break
                }
            }
        }
        if ($eocdRel -lt 0) {
            throw "ZIP End of Central Directory not found in $ApkPath."
        }

        $eocdFileOffset = $tailStart + $eocdRel
        $diskNum = [BitConverter]::ToUInt16($tail, $eocdRel + 4)
        $cdDisk = [BitConverter]::ToUInt16($tail, $eocdRel + 6)
        if ($diskNum -ne 0 -or $cdDisk -ne 0) {
            throw "Multi-disk ZIP archives are not supported."
        }
        $totalEntries = [BitConverter]::ToUInt16($tail, $eocdRel + 10)
        $cdSize = [BitConverter]::ToUInt32($tail, $eocdRel + 12)
        $cdOffset = [BitConverter]::ToUInt32($tail, $eocdRel + 16)
        if ($totalEntries -eq [uint16]::MaxValue -or $cdSize -eq [uint32]::MaxValue -or $cdOffset -eq [uint32]::MaxValue) {
            throw "ZIP64 archives are not supported for IOAI v1."
        }
        if (([long]$cdOffset + [long]$cdSize) -gt $eocdFileOffset) {
            throw "ZIP Central Directory exceeds EOCD offset."
        }

        $cd = New-Object byte[] $cdSize
        $null = $stream.Seek([long]$cdOffset, [IO.SeekOrigin]::Begin)
        $cdRead = 0
        while ($cdRead -lt $cdSize) {
            $r = $stream.Read($cd, $cdRead, [int]$cdSize - $cdRead)
            if ($r -le 0) { throw "Failed to read ZIP Central Directory." }
            $cdRead += $r
        }

        $rawEntries = New-Object System.Collections.Generic.List[object]
        $cursor = 0
        $lfhHeader = New-Object byte[] 30
        for ($i = 0; $i -lt $totalEntries; $i++) {
            if ($cursor + 46 -gt $cd.Length) { throw "Truncated ZIP Central Directory entry." }
            if ([BitConverter]::ToUInt32($cd, $cursor) -ne 0x02014b50) {
                throw "Invalid ZIP Central Directory signature."
            }
            $crc32 = [BitConverter]::ToUInt32($cd, $cursor + 16)
            $compSize = [BitConverter]::ToUInt32($cd, $cursor + 20)
            $uncompSize = [BitConverter]::ToUInt32($cd, $cursor + 24)
            $nameLen = [BitConverter]::ToUInt16($cd, $cursor + 28)
            $extraLen = [BitConverter]::ToUInt16($cd, $cursor + 30)
            $commentLen = [BitConverter]::ToUInt16($cd, $cursor + 32)
            $localOffset = [BitConverter]::ToUInt32($cd, $cursor + 42)
            if ($compSize -eq [uint32]::MaxValue -or $uncompSize -eq [uint32]::MaxValue -or $localOffset -eq [uint32]::MaxValue) {
                throw "ZIP64 entries are not supported for IOAI v1."
            }
            $cursor += 46 + $nameLen + $extraLen + $commentLen

            $null = $stream.Seek([long]$localOffset, [IO.SeekOrigin]::Begin)
            $lfhRead = $stream.Read($lfhHeader, 0, 30)
            if ($lfhRead -ne 30 -or [BitConverter]::ToUInt32($lfhHeader, 0) -ne 0x04034b50) {
                throw "Invalid ZIP Local File Header at offset $localOffset."
            }
            $lfhNameLen = [BitConverter]::ToUInt16($lfhHeader, 26)
            $lfhExtraLen = [BitConverter]::ToUInt16($lfhHeader, 28)
            $lfhLen = 30 + $lfhNameLen + $lfhExtraLen
            if ($lfhLen -lt 30 -or $lfhLen -gt [uint16]::MaxValue) {
                continue
            }
            $rawEntries.Add([pscustomobject]@{
                Offset   = [uint32]$localOffset
                LfhLen   = [uint16]$lfhLen
                CompSize = [uint32]$compSize
                Crc32    = [uint32]$crc32
            })
        }

        $sortedEntries = @($rawEntries | Sort-Object -Property Offset)
        $ioBuffer = New-Object byte[] 65536
        $ms = New-Object IO.MemoryStream
        $bw = New-Object IO.BinaryWriter($ms)
        try {
            $bw.Write([Text.Encoding]::ASCII.GetBytes("IOAI"))
            $bw.Write([byte]1)
            $bw.Write([byte]0)
            $bw.Write([uint32]$sortedEntries.Count)
            $bw.Write([uint64]$fileSize)

            [long]$prevEnd = 0
            foreach ($entry in $sortedEntries) {
                [long]$entryStart = $entry.Offset
                [long]$entryEnd = $entryStart + $entry.LfhLen + $entry.CompSize
                if ($entryStart -lt $prevEnd -or $entryEnd -gt $fileSize) {
                    throw "ZIP entries overlap or exceed APK bounds."
                }
                $lfhHash = Get-StreamSliceSha256Prefix -Stream $stream -Offset $entryStart -Length $entry.LfhLen -Buffer $ioBuffer
                $payloadHash = Get-StreamSliceSha256Prefix -Stream $stream -Offset ($entryStart + $entry.LfhLen) -Length $entry.CompSize -Buffer $ioBuffer

                $bw.Write([uint32]$entry.Offset)
                $bw.Write([uint16]$entry.LfhLen)
                $bw.Write([uint32]$entry.CompSize)
                $bw.Write([uint32]$entry.Crc32)
                $bw.Write($payloadHash)
                $bw.Write($lfhHash)
                $prevEnd = $entryEnd
            }
            $bw.Flush()
            $rawBytes = $ms.ToArray()
        } finally {
            $bw.Dispose()
            $ms.Dispose()
        }

        $indexSha = [Security.Cryptography.SHA256]::Create()
        try {
            $indexSha256 = ([BitConverter]::ToString($indexSha.ComputeHash($rawBytes)) -replace '-', '').ToLowerInvariant()
        } finally {
            $indexSha.Dispose()
        }

        $compressedStream = New-Object IO.MemoryStream
        try {
            $deflate = New-Object IO.Compression.DeflateStream(
                $compressedStream,
                [IO.Compression.CompressionLevel]::Optimal,
                $true
            )
            try {
                $deflate.Write($rawBytes, 0, $rawBytes.Length)
            } finally {
                $deflate.Dispose()
            }
            $compressedBytes = $compressedStream.ToArray()
        } finally {
            $compressedStream.Dispose()
        }

        return [ordered]@{
            apkSize    = [long]$fileSize
            entryCount = $sortedEntries.Count
            rawBytes   = $rawBytes.Length
            deltaIndex = [ordered]@{
                format   = "ioai-v1"
                encoding = "deflate-base64"
                sha256   = $indexSha256
                data     = [Convert]::ToBase64String($compressedBytes)
            }
        }
    } finally {
        $stream.Dispose()
    }
}

$installerPath = Resolve-RootRelativePath $InstallerDir
if (-not (Test-Path -LiteralPath $installerPath)) {
    throw "Installer directory is missing: $installerPath"
}

$buildInfoFile = Get-ChildItem -LiteralPath $installerPath `
    -Filter "IndigoObservatory_android_v*-build*.build-info.txt" -File |
    Sort-Object LastWriteTime |
    Select-Object -Last 1
if ($null -eq $buildInfoFile) {
    throw "No build information file found in $installerPath. Run Build.ps1 -Release first."
}

$buildInfo = @{}
foreach ($line in Get-Content -LiteralPath $buildInfoFile.FullName) {
    $separator = $line.IndexOf('=')
    if ($separator -gt 0) {
        $buildInfo[$line.Substring(0, $separator)] = $line.Substring($separator + 1)
    }
}

$versionName = $buildInfo["versionName"]
$expectedSigningDigest = "46a82d0f1ba2989f42448b7ef9845a8283a9a2cb8e8938bb49a7bae3a27aaa3a"
$expectedLegacyDigest = "bc4b926780ae1826eb2b66c3c2bea99a546bac91f5bc9f6274547680cc86c374"
if ($buildInfo["variant"] -ne "release") {
    throw "Update manifests require a release build: $($buildInfoFile.FullName)"
}
if ($buildInfo["stellariumIncluded"] -ne "True") {
    throw "Published builds must include the licensed Stellarium assets."
}
if ($buildInfo["signingCertificateSha256"] -ne $expectedSigningDigest) {
    throw "Build information does not contain the maintainer signing certificate."
}
if ($buildInfo["legacySigningCertificateSha256"] -ne $expectedLegacyDigest) {
    throw "Build information does not contain the v1.0.6 upgrade certificate."
}
$versionCode = 0
if (-not [int]::TryParse($buildInfo["versionCode"], [ref]$versionCode) -or $versionCode -le 0) {
    throw "Build information does not contain a valid versionCode: $($buildInfoFile.FullName)"
}
$sha256 = $buildInfo["sha256"]
if ([string]::IsNullOrWhiteSpace($sha256)) {
    throw "Build information does not contain a SHA-256 checksum: $($buildInfoFile.FullName)"
}
if ([string]::IsNullOrWhiteSpace($versionName) -or $Tag -notlike "*$versionName*") {
    throw "Release tag '$Tag' does not contain the built version name '$versionName'."
}

$versionedApkPath = Join-Path $installerPath "IndigoObservatory_android_v$versionName-build$versionCode.apk"
if (-not (Test-Path -LiteralPath $versionedApkPath)) {
    throw "Versioned APK is missing: $versionedApkPath"
}
$actualSha256 = (Get-FileHash -LiteralPath $versionedApkPath -Algorithm SHA256).Hash.ToLowerInvariant()
if ($actualSha256 -ne $sha256.ToLowerInvariant()) {
    throw "Versioned APK checksum does not match the build information: $versionedApkPath"
}

$apkName = "IndigoObservatory_android.apk"
$apkPath = Join-Path $installerPath $apkName
if (-not (Test-Path -LiteralPath $apkPath)) {
    throw "Release APK is missing: $apkPath"
}
$releaseSha256 = (Get-FileHash -LiteralPath $apkPath -Algorithm SHA256).Hash.ToLowerInvariant()
if ($releaseSha256 -ne $sha256.ToLowerInvariant()) {
    throw "Release APK checksum does not match the build information: $apkPath"
}
foreach ($requiredAsset in @(
    "IndigoObservatory_android.apk.sha256",
    "IndigoObservatory_android.build-info.txt"
)) {
    $requiredPath = Join-Path $installerPath $requiredAsset
    if (-not (Test-Path -LiteralPath $requiredPath)) {
        throw "Release asset is missing: $requiredPath"
    }
}

$notes = ""
if (-not [string]::IsNullOrWhiteSpace($NotesFile)) {
    $notesPath = Resolve-RootRelativePath $NotesFile
    if (Test-Path -LiteralPath $notesPath) {
        $notes = (Get-Content -LiteralPath $notesPath -Raw).Trim()
    }
}

$deltaInfo = New-ApkDeltaIndex -ApkPath $apkPath

$manifest = [ordered]@{
    schema                  = 1
    versionCode             = $versionCode
    versionName             = $versionName
    apkUrl                  = "https://github.com/$Repository/releases/download/$Tag/$apkName"
    sha256                  = $sha256.ToLowerInvariant()
    apkSize                 = $deltaInfo.apkSize
    deltaIndex              = $deltaInfo.deltaIndex
    notes                   = $notes
    mandatory               = $Mandatory.IsPresent
    minSupportedVersionCode = $MinSupportedVersionCode
    publishedAtUtc          = [DateTime]::UtcNow.ToString("o")
}

if ([string]::IsNullOrWhiteSpace($OutputPath)) {
    $OutputPath = Join-Path $installerPath "update.json"
} else {
    $OutputPath = Resolve-RootRelativePath $OutputPath
}

$json = $manifest | ConvertTo-Json -Depth 4
[IO.File]::WriteAllText($OutputPath, $json, (New-Object System.Text.UTF8Encoding($false)))

Write-Host "Update manifest: $OutputPath" -ForegroundColor Green
Write-Host "Update target: $($manifest.apkUrl)" -ForegroundColor Green
Write-Host "Delta index: $($deltaInfo.entryCount) entries, $($deltaInfo.rawBytes) B raw, $($deltaInfo.deltaIndex.data.Length) B base64" -ForegroundColor Green
Write-Output $OutputPath
