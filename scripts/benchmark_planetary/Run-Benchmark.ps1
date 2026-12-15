param(
    [ValidateSet('baseline','current')][string]$Variant,
    [string]$BaselineRevision='ca76e1d',
    [int]$Width=640,
    [int]$Height=480,
    [int]$Frames=12,
    [int]$Repetitions=5,
    [switch]$SkipCompile,
    [string]$JavaHome=$env:JAVA_HOME,
    [string]$CompilerLib,
    [string]$NativeLibraryDirectory='app/build/rust-target/host/release'
)
$ErrorActionPreference='Stop'
$root=(Resolve-Path "$PSScriptRoot/../..").Path
$performanceRoot=Join-Path $root 'build/performance/planetary'
$sourceRoot=Join-Path $performanceRoot "source-$Variant"
$classes=Join-Path $performanceRoot "classes-$Variant"
$gradleUser=if($env:GRADLE_USER_HOME){$env:GRADLE_USER_HOME}else{Join-Path $env:USERPROFILE '.gradle'}
if(-not $JavaHome){$JavaHome=$env:JAVA_HOME}
if(-not $JavaHome){throw 'Set JAVA_HOME or pass -JavaHome.'}
$java=Join-Path $JavaHome 'bin/java.exe'
if(-not $CompilerLib){
    $CompilerLib=(Resolve-Path "$gradleUser/wrapper/dists/gradle-8.5-bin/*/gradle-8.5/lib" -ErrorAction SilentlyContinue | Select-Object -First 1).Path
}
if(-not (Test-Path -LiteralPath $java)){throw "Missing Java executable: $java"}
if(-not (Test-Path -LiteralPath $CompilerLib)){throw "Missing Gradle compiler libraries: $CompilerLib"}
$stdlib=(Get-ChildItem -LiteralPath $CompilerLib -Filter 'kotlin-stdlib-*.jar' | Select-Object -First 1).FullName
if(-not (Test-Path -LiteralPath $stdlib)){throw 'Missing kotlin-stdlib jar.'}
$paths=@(
    'app/src/main/java/com/indigo/mobileobservatory/stacking/LinearSamples.kt',
    'app/src/main/java/com/indigo/mobileobservatory/stacking/LinearImage.kt',
    'app/src/main/java/com/indigo/mobileobservatory/stacking/PlanetaryQuality.kt',
    'app/src/main/java/com/indigo/mobileobservatory/stacking/PlanetaryRegistration.kt',
    'app/src/main/java/com/indigo/mobileobservatory/stacking/PlanetaryStacker.kt',
    'app/src/main/java/com/indigo/mobileobservatory/stacking/NativePlanetaryStack.kt'
)
if(-not $SkipCompile){
    New-Item -ItemType Directory -Force -Path $sourceRoot,$classes | Out-Null
    Get-ChildItem -LiteralPath $sourceRoot -Filter '*.kt' -File | Remove-Item -Force
    foreach($repoPath in $paths){
        $target=Join-Path $sourceRoot ([IO.Path]::GetFileName($repoPath))
        if($Variant -eq 'baseline'){
            $text=(& git -C $root show "${BaselineRevision}:$repoPath") -join "`n"
            if($LASTEXITCODE -ne 0){throw "git show failed: $repoPath"}
            [IO.File]::WriteAllText($target,$text,[Text.UTF8Encoding]::new($false))
        }else{
            Copy-Item -LiteralPath (Join-Path $root $repoPath) -Destination $target -Force
        }
    }
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'Compatibility.kt') -Destination $sourceRoot -Force
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'Benchmark.kt') -Destination $sourceRoot -Force
    $files=Get-ChildItem -LiteralPath $sourceRoot -Filter '*.kt' -File | ForEach-Object FullName
    & $java -cp "$CompilerLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler `
        -no-stdlib -no-reflect -jvm-target 17 -classpath $stdlib -d $classes @files
    if($LASTEXITCODE -ne 0){throw 'Planetary benchmark compilation failed.'}
    $manifestFiles=Get-ChildItem -LiteralPath $sourceRoot -Filter '*.kt' -File | Sort-Object Name | ForEach-Object {
        @{name=$_.Name;sha256=(Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash}
    }
    @{
        variant=$Variant
        baselineRevision=$BaselineRevision
        files=$manifestFiles
    } | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $performanceRoot "manifest-$Variant.json") -Encoding utf8
}
$native=(Resolve-Path (Join-Path $root $NativeLibraryDirectory)).Path
$out=Join-Path $performanceRoot "$Variant-${Width}x${Height}-$Frames.json"
& $java "-Djava.library.path=$native" -Xms512m -Xmx512m -XX:+UseG1GC -XX:ActiveProcessorCount=2 `
    -cp "$classes;$stdlib" com.indigo.mobileobservatory.stacking.BenchmarkKt `
    $Variant $Width $Height $Frames $Repetitions $out
if($LASTEXITCODE -ne 0){throw 'Planetary benchmark failed.'}
