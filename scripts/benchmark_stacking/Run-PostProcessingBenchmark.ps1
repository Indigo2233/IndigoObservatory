param(
    [ValidateSet('baseline','current')][string[]]$Variants = @('baseline','current'),
    [int]$Repeat = 1,
    [switch]$SkipCompile,
    [string]$JavaExecutable,
    [string]$CompilerLib
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path "$PSScriptRoot/../..").Path
$baselineCommit = 'bd577cb'
$benchmarkRoot = Join-Path $root 'build/performance/post-processing'
$gradleUser = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $env:USERPROFILE '.gradle' }
$cargo = (Get-Command cargo -ErrorAction SilentlyContinue).Source
if (-not $cargo) { $cargo = Join-Path $env:USERPROFILE '.cargo/bin/cargo.exe' }
if (-not (Test-Path -LiteralPath $cargo)) { throw 'Missing cargo executable.' }
if (-not $JavaExecutable) { $JavaExecutable = (Get-Command java).Source }
if (-not $CompilerLib) {
    $CompilerLib = (Resolve-Path "$gradleUser/wrapper/dists/gradle-8.5-bin/*/gradle-8.5/lib" -ErrorAction SilentlyContinue | Select-Object -First 1).Path
}
$coroutines = (Resolve-Path "$gradleUser/caches/modules-2/files-2.1/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.7.3/*/kotlinx-coroutines-core-jvm-1.7.3.jar" -ErrorAction SilentlyContinue | Select-Object -First 1).Path
$json = (Resolve-Path "$gradleUser/caches/modules-2/files-2.1/org.json/json/20240303/*/json-20240303.jar" -ErrorAction SilentlyContinue | Select-Object -First 1).Path
foreach ($entry in @(
    @('JavaExecutable', $JavaExecutable),
    @('CompilerLib', $CompilerLib),
    @('CoroutinesJar', $coroutines),
    @('JsonJar', $json)
)) {
    if (-not $entry[1] -or -not (Test-Path -LiteralPath $entry[1])) {
        throw "Missing $($entry[0]); pass its existing path."
    }
}
$classpath = "$CompilerLib/kotlin-stdlib-1.9.20.jar;$coroutines;$json"
$hostTarget = Join-Path $root 'app/build/rust-target/host'
$oldCargoTarget = $env:CARGO_TARGET_DIR
$oldCargoJobs = $env:CARGO_BUILD_JOBS
try {
    $env:CARGO_TARGET_DIR = $hostTarget
    $env:CARGO_BUILD_JOBS = '1'
    foreach ($manifest in @(
        (Join-Path $root 'app/src/main/rust/dwt_stack/Cargo.toml'),
        (Join-Path $root 'app/src/main/rust/imaging_codec/Cargo.toml')
    )) {
        & $cargo build --release --manifest-path $manifest --locked
        if ($LASTEXITCODE -ne 0) { throw "Rust release build failed: $manifest" }
    }
} finally {
    $env:CARGO_TARGET_DIR = $oldCargoTarget
    $env:CARGO_BUILD_JOBS = $oldCargoJobs
}
foreach ($variant in $Variants) {
    $source = Join-Path $benchmarkRoot "source-$variant"
    $classes = Join-Path $benchmarkRoot "classes-$variant"
    if (-not $SkipCompile) {
        Remove-Item -LiteralPath $source,$classes -Recurse -Force -ErrorAction SilentlyContinue
        New-Item -ItemType Directory -Force -Path $source,$classes | Out-Null
        $paths = @(
            'stacking/LinearSamples.kt',
            'stacking/PixelCoverage.kt',
            'stacking/LinearImage.kt',
            'stacking/StarRegistration.kt',
            'stacking/BackgroundGradient.kt',
            'stacking/StackPostProcessor.kt',
            'stacking/StackAutoStretch.kt',
            'recording/ImagingCodecNative.kt'
        )
        if ($variant -eq 'baseline') {
            $paths += @(
                'stacking/StackStripeMemory.kt',
                'stacking/StackFilterStrip.kt',
                'stacking/PlanetaryExportRows.kt'
            )
        } else {
            $paths += @(
                'stacking/StackArrayLimits.kt',
                'stacking/NativeCleaner.kt'
            )
        }
        foreach ($relative in $paths) {
            $repoPath = "app/src/main/java/com/indigo/mobileobservatory/$relative"
            $target = Join-Path $source ([IO.Path]::GetFileName($relative))
            if ($variant -eq 'baseline') {
                $text = (& git -C $root show "${baselineCommit}:$repoPath") -join "`n"
                if ($LASTEXITCODE -ne 0) { throw "git show failed: $repoPath" }
                [IO.File]::WriteAllText($target, $text, [Text.UTF8Encoding]::new($false))
            } else {
                Copy-Item -LiteralPath (Join-Path $root $repoPath) -Destination $target
            }
        }
        $files = Get-ChildItem -LiteralPath $source -Filter '*.kt' | ForEach-Object FullName
        $benchmarkSource = "$PSScriptRoot/PostProcessingPerformance.kt"
        & $JavaExecutable -cp "$CompilerLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler `
            -no-stdlib -no-reflect -jvm-target 17 -classpath $classpath -d $classes @files `
            $benchmarkSource
        if ($LASTEXITCODE -ne 0) { throw "Kotlin compilation failed for $variant" }
    }
    $hostLibraries = Join-Path $hostTarget 'release'
    $mainClass = 'com.indigo.mobileobservatory.stacking.PostProcessingPerformanceKt'
    & $JavaExecutable `
        -Xms512m -Xmx512m -XX:+UseG1GC -XX:ActiveProcessorCount=2 `
        "-Djava.library.path=$hostLibraries" `
        -cp "$classes;$classpath" `
        $mainClass `
        $variant "$benchmarkRoot/results/$variant-$Repeat.json"
    if ($LASTEXITCODE -ne 0) { throw "Benchmark failed for $variant" }
}
