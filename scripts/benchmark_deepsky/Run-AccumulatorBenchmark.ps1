param(
    [ValidateSet('baseline','current')][string]$Variant = 'current',
    [int]$Repeat = 1,
    [switch]$SkipCompile,
    [string]$JavaExecutable,
    [string]$CompilerLib
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path "$PSScriptRoot/../..").Path
$baselineCommit = 'bd577cb'
$benchmarkRoot = Join-Path $root 'build/performance/deepsky'
$gradleUser = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $env:USERPROFILE '.gradle' }
$cargo = (Get-Command cargo -ErrorAction SilentlyContinue).Source
if (-not $cargo) { $cargo = Join-Path $env:USERPROFILE '.cargo/bin/cargo.exe' }
if (-not (Test-Path -LiteralPath $cargo)) { throw 'Missing cargo executable.' }
if (-not $JavaExecutable) { $JavaExecutable = (Get-Command java).Source }
if (-not $CompilerLib) {
    $CompilerLib = (Resolve-Path "$gradleUser/wrapper/dists/gradle-8.5-bin/*/gradle-8.5/lib" -ErrorAction SilentlyContinue | Select-Object -First 1).Path
}
if (-not $CompilerLib -or -not (Test-Path -LiteralPath $CompilerLib)) { throw 'Missing Kotlin compiler libraries.' }
$classpath = "$CompilerLib/kotlin-stdlib-1.9.20.jar"
$source = Join-Path $benchmarkRoot "source-$Variant"
$classes = Join-Path $benchmarkRoot "classes-$Variant"
if (-not $SkipCompile) {
    Remove-Item -LiteralPath $source,$classes -Recurse -Force -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force -Path $source,$classes | Out-Null
    $paths = if ($Variant -eq 'baseline') {
        @(
            'stacking/LinearSamples.kt',
            'stacking/PixelCoverage.kt',
            'stacking/LinearImage.kt',
            'stacking/StarRegistration.kt',
            'stacking/NativeStackAccumulator.kt'
        )
    } else {
        @(
            'stacking/LinearSamples.kt',
            'stacking/PixelCoverage.kt',
            'stacking/LinearImage.kt',
            'stacking/StackArrayLimits.kt',
            'stacking/StarRegistration.kt',
            'stacking/NativeAccumulatorTypes.kt',
            'stacking/NativeDrizzleStackAccumulator.kt',
            'stacking/NativeShiftAddStackAccumulator.kt'
        )
    }
    foreach ($relative in $paths) {
        $repoPath = "app/src/main/java/com/indigo/mobileobservatory/$relative"
        $target = Join-Path $source ([IO.Path]::GetFileName($relative))
        if ($Variant -eq 'baseline') {
            $text = (& git -C $root show "${baselineCommit}:$repoPath") -join "`n"
            if ($LASTEXITCODE -ne 0) { throw "git show failed: $repoPath" }
            [IO.File]::WriteAllText($target, $text, [Text.UTF8Encoding]::new($false))
        } else {
            Copy-Item -LiteralPath (Join-Path $root $repoPath) -Destination $target
        }
    }
    $files = Get-ChildItem -LiteralPath $source -Filter '*.kt' | ForEach-Object FullName
    & $JavaExecutable -cp "$CompilerLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler `
        -no-stdlib -no-reflect -jvm-target 17 -classpath $classpath -d $classes @files `
        "$PSScriptRoot/AccumulatorBenchmark.kt" "$PSScriptRoot/Adapter-$Variant.kt"
    if ($LASTEXITCODE -ne 0) { throw "Kotlin compilation failed for $Variant" }
}
$hostTarget = Join-Path $root 'app/build/rust-target/host'
if ($Variant -eq 'baseline') {
    $baselineNative = Join-Path $benchmarkRoot 'native-baseline'
    Remove-Item -LiteralPath $baselineNative -Recurse -Force -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force -Path (Join-Path $baselineNative 'src') | Out-Null
    foreach ($relative in @('Cargo.toml','Cargo.lock','src/lib.rs')) {
        $repoPath = "app/src/main/rust/stack_accumulator/$relative"
        $text = (& git -C $root show "${baselineCommit}:$repoPath") -join "`n"
        if ($LASTEXITCODE -ne 0) { throw "git show failed: $repoPath" }
        [IO.File]::WriteAllText((Join-Path $baselineNative $relative), $text, [Text.UTF8Encoding]::new($false))
    }
    $hostTarget = Join-Path $baselineNative 'target'
    $manifest = Join-Path $baselineNative 'Cargo.toml'
} else {
    $manifest = Join-Path $root 'app/src/main/rust/dwt_stack/Cargo.toml'
}
$oldCargoTarget = $env:CARGO_TARGET_DIR
$oldCargoJobs = $env:CARGO_BUILD_JOBS
try {
    $env:CARGO_TARGET_DIR = $hostTarget
    $env:CARGO_BUILD_JOBS = '1'
    & $cargo build --release --manifest-path $manifest --locked
    if ($LASTEXITCODE -ne 0) { throw "Rust release build failed for $Variant" }
} finally {
    $env:CARGO_TARGET_DIR = $oldCargoTarget
    $env:CARGO_BUILD_JOBS = $oldCargoJobs
}
$hostLibraries = Join-Path $hostTarget 'release'
& $JavaExecutable `
    -Xms768m -Xmx768m -XX:+UseG1GC -XX:ActiveProcessorCount=2 `
    "-Djava.library.path=$hostLibraries" `
    -cp "$classes;$classpath" `
    com.indigo.mobileobservatory.stacking.AccumulatorBenchmarkKt `
    $Variant "$benchmarkRoot/results/$Variant-$Repeat.json"
if ($LASTEXITCODE -ne 0) { throw "Benchmark failed for $Variant" }
