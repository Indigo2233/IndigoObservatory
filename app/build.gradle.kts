import java.io.File
import java.security.MessageDigest
import java.util.Base64
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.Exec

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Ships the Compose Multiplatform Web client inside the Host APK. The browser
// loads these assets from the existing LAN / hotspot HTTP server.
// Release builds use the Binaryen-optimized production distribution; Debug
// builds use the development distribution to skip multi-minute wasm-opt passes.
val prepareRemoteWebAssets = tasks.register<Sync>("prepareRemoteWebAssets") {
    group = "build"
    description = "Copies the production Compose Multiplatform Web remote client into app assets."
    dependsOn(":remote-shared:wasmJsBrowserDistribution")
    from(rootProject.file("remote-shared/build/dist/wasmJs/productionExecutable")) {
        exclude("**/*.map")
    }
    into(layout.buildDirectory.dir("generated/remoteWebAssets/remote/compiled"))
}

val prepareRemoteWebDebugAssets = tasks.register<Sync>("prepareRemoteWebDebugAssets") {
    group = "build"
    description = "Copies the development Compose Multiplatform Web remote client into app assets for Debug builds."
    dependsOn(":remote-shared:wasmJsBrowserDevelopmentExecutableDistribution")
    from(rootProject.file("remote-shared/build/dist/wasmJs/developmentExecutable")) {
        exclude("**/*.map")
    }
    into(layout.buildDirectory.dir("generated/remoteWebAssets/remote/compiled"))
}

// Only the application packages the web host. Pulling the production webpack task
// into mergeDebugAndroidTestAssets races the debug distribution in the same output directory.
tasks.matching { it.name in setOf("mergeDebugAssets", "mergeReleaseAssets", "mergePerformanceAssets") }.configureEach {
    if (name == "mergeDebugAssets") {
        dependsOn(prepareRemoteWebDebugAssets)
    } else {
        dependsOn(prepareRemoteWebAssets)
    }
}
tasks.matching { it.name.startsWith("lint") || it.name.contains("Lint") }.configureEach {
    if (name.contains("Debug")) {
        dependsOn(prepareRemoteWebDebugAssets)
    } else {
        dependsOn(prepareRemoteWebAssets)
    }
}

abstract class VerifyReleaseSigning : DefaultTask() {
    @get:Input
    abstract val missingProperties: ListProperty<String>

    @get:Input
    abstract val storeFilePath: Property<String>

    @get:Input
    abstract val keyAlias: Property<String>

    @TaskAction
    fun verify() {
        val missing = missingProperties.get()
        if (missing.isNotEmpty()) {
            throw GradleException("Release signing requires: ${missing.joinToString()}")
        }

        val store = storeFilePath.get().takeIf { it.isNotBlank() }?.let(::File)
        if (store == null || !store.isFile) {
            throw GradleException("Release keystore does not exist: $store")
        }
        if (store.name.equals("debug.keystore", ignoreCase = true) ||
            keyAlias.get().equals("androiddebugkey", ignoreCase = true)
        ) {
            throw GradleException("Release builds cannot use the Android debug signing identity.")
        }
    }
}

abstract class ApplyGitPatch : DefaultTask() {
    @get:InputDirectory
    abstract val repository: DirectoryProperty

    @get:InputFile
    abstract val patchFile: RegularFileProperty

    @TaskAction
    fun apply() {
        val repo = repository.get().asFile.absolutePath
        val patch = patchFile.get().asFile.absolutePath

        fun git(vararg arguments: String): Int {
            val process = ProcessBuilder(listOf("git", "-C", repo) + arguments)
                .redirectErrorStream(true)
            process.environment().keys.removeIf { it.startsWith("GIT_CONFIG_") }
            val started = process.start()
            val output = started.inputStream.bufferedReader().use { it.readText() }
            val code = started.waitFor()
            if (output.isNotBlank()) logger.info(output.trimEnd())
            return code
        }

        val reverseCode = git("apply", "--reverse", "--check", patch)
        logger.info("MJSolEx patch reverse-check exit code: $reverseCode")
        if (reverseCode == 0) return
        val forwardCheckCode = git("apply", "--check", patch)
        logger.info("MJSolEx patch forward-check exit code: $forwardCheckCode")
        if (forwardCheckCode != 0) {
            throw GradleException("Could not apply patch: $patch")
        }
        val applyCode = git("apply", patch)
        logger.info("MJSolEx patch apply exit code: $applyCode")
        if (applyCode != 0) throw GradleException("Could not apply patch: $patch")
    }
}

abstract class VerifyRustLibraryPackaging : DefaultTask() {
    @get:InputFiles
    abstract val libraries: ConfigurableFileCollection

    @get:Input
    abstract val maxBytesPerLibrary: Property<Long>

    @TaskAction
    fun verify() {
        val files = libraries.files
        if (files.isEmpty() || files.any { !it.isFile || it.length() <= 0L }) {
            throw GradleException("Rust JNI library output is missing or empty.")
        }
        val oversized = files.firstOrNull { it.length() > maxBytesPerLibrary.get() }
        if (oversized != null) {
            throw GradleException(
                "Rust JNI library ${oversized.name} is ${oversized.length()} bytes; " +
                    "Android GUI dependencies may have been linked."
            )
        }
    }
}

val phd2WindowsHost = System.getProperty("os.name").startsWith("Windows")
val stellariumNonCommercial =
    providers.gradleProperty("stellariumNonCommercial").orNull == "true"

val sequenceEnabled =
    providers.gradleProperty("sequenceEnabled").orNull?.toBooleanStrictOrNull() ?: true

val emulatorTest =
    providers.gradleProperty("emulatorTest").orNull?.toBooleanStrictOrNull() ?: false
val phoneSequenceTest = providers.gradleProperty("phoneSequenceTest").orNull == "true"
require(!phoneSequenceTest || (sequenceEnabled && !emulatorTest)) {
    "phoneSequenceTest requires the sequence enabled and arm64 hardware adapters."
}

val observatoryBuildId =
    providers.gradleProperty("observatoryBuildId").orNull?.takeIf { it.isNotBlank() } ?: "development"
val irisPersonaBootstrapKey =
    providers.environmentVariable("IRIS_PERSONA_BOOTSTRAP_KEY").orNull?.trim().orEmpty()
val irisPersonaPack = file("src/main/assets/iris/persona.pack")
val irisPersonaLocalEnabled = irisPersonaBootstrapKey.isNotEmpty()
if (irisPersonaLocalEnabled) {
    val keyLength = runCatching {
        Base64.getDecoder().decode(irisPersonaBootstrapKey).size
    }.getOrElse {
        throw GradleException("IRIS_PERSONA_BOOTSTRAP_KEY is not valid Base64.")
    }
    require(keyLength == 32) {
        "IRIS_PERSONA_BOOTSTRAP_KEY must decode to 32 bytes."
    }
    require(irisPersonaPack.isFile && irisPersonaPack.length() > 0L) {
        "Encrypted Iris persona pack is missing: $irisPersonaPack"
    }
}
val irisPersonaEffectiveBootstrapKey = if (irisPersonaLocalEnabled) irisPersonaBootstrapKey else ""
val irisPersonaPackSha256 = if (irisPersonaLocalEnabled) {
    MessageDigest.getInstance("SHA-256").digest(irisPersonaPack.readBytes())
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
} else ""

val rustPlanetaryStackDirectory = file("src/main/rust/planetary_stack")
val rustDemosaicDirectory = file("src/main/rust/demosaic")
val rustCalibrationDirectory = file("src/main/rust/calibration")
val rustMjsolexDirectory = file("src/main/rust/mjsolex")
val rustSolarScanDirectory = file("src/main/rust/solar_scan")
val rustDwtStackDirectory = file("src/main/rust/dwt_stack")
val rustImagingCodecDirectory = file("src/main/rust/imaging_codec")
val rustPhd2GuidingDirectory = file("src/main/rust/phd2_guiding")
val rustObservatoryDomainDirectory = file("src/main/rust/observatory_domain")
val rustIrisModelDirectory = file("src/main/rust/iris_model")
val rustVulkanBayerDirectory = file("src/main/rust/vulkan_bayer")
val rustPlanetaryJniLibsDirectory = layout.buildDirectory.dir("rustJniLibs/planetary")
val rustDemosaicJniLibsDirectory = layout.buildDirectory.dir("rustJniLibs/demosaic")
val rustCalibrationJniLibsDirectory = layout.buildDirectory.dir("rustJniLibs/calibration")
val rustSolarScanCargoOutputDirectory = layout.buildDirectory.dir("rustJniLibs/solar_scan-cargo")
val rustSolarScanJniLibsDirectory = layout.buildDirectory.dir("rustJniLibs/solar_scan")
val rustDwtStackJniLibsDirectory = layout.buildDirectory.dir("rustJniLibs/dwt_stack")
val rustImagingCodecJniLibsDirectory = layout.buildDirectory.dir("rustJniLibs/imaging_codec")
val rustPhd2GuidingJniLibsDirectory = layout.buildDirectory.dir("rustJniLibs/phd2_guiding")
val rustObservatoryDomainJniLibsDirectory = layout.buildDirectory.dir("rustJniLibs/observatory_domain")
val rustIrisModelJniLibsDirectory = layout.buildDirectory.dir("rustJniLibs/iris_model")
val rustVulkanBayerJniLibsDirectory = layout.buildDirectory.dir("rustJniLibs/vulkan_bayer")
val rustTargets = if (emulatorTest) listOf("x86", "x86_64") else listOf("arm64-v8a")
val rustAndroidTargetDirectory = layout.buildDirectory.dir("rust-target/android")
val rustHostTargetDirectory = layout.buildDirectory.dir("rust-target/host")
val rustHostLibraryDirectory = rustHostTargetDirectory.map { it.dir("debug") }
val rustPlanetaryHostLibrary = rustHostLibraryDirectory.map {
    it.file(if (phd2WindowsHost) "planetary_stack_jni.dll" else "libplanetary_stack_jni.so")
}
val rustDemosaicHostLibrary = rustHostLibraryDirectory.map {
    it.file(if (phd2WindowsHost) "demosaic_jni.dll" else "libdemosaic_jni.so")
}
val rustCalibrationHostLibrary = rustHostLibraryDirectory.map {
    it.file(if (phd2WindowsHost) "calibration_jni.dll" else "libcalibration_jni.so")
}
val rustSolarScanHostLibrary = rustHostLibraryDirectory.map {
    it.file(if (phd2WindowsHost) "solar_scan_jni.dll" else "libsolar_scan_jni.so")
}
val rustDwtStackHostLibrary = rustHostLibraryDirectory.map {
    it.file(if (phd2WindowsHost) "dwt_stack_jni.dll" else "libdwt_stack_jni.so")
}
val rustImagingCodecHostLibrary = rustHostLibraryDirectory.map {
    it.file(if (phd2WindowsHost) "imaging_codec_jni.dll" else "libimaging_codec_jni.so")
}
val rustPhd2HostLibrary = rustHostLibraryDirectory.map {
    it.file(if (phd2WindowsHost) "phd2_guiding.dll" else "libphd2_guiding.so")
}
val rustObservatoryDomainHostLibrary = rustHostLibraryDirectory.map {
    it.file(if (phd2WindowsHost) "observatory_domain_jni.dll" else "libobservatory_domain_jni.so")
}

val applyMjsolexCorePatch by tasks.registering(ApplyGitPatch::class) {
    description = "Builds only the MJSol'Ex reconstruction core, without its Android GUI."
    repository.set(rustMjsolexDirectory)
    patchFile.set(file("../patches/mjsolex-core-only.patch"))
}

val applyMjsolexSpectrumRangePatch by tasks.registering(ApplyGitPatch::class) {
    description = "Adds bounded spectrum averaging for live solar sweep coverage checks."
    dependsOn(applyMjsolexCorePatch)
    repository.set(rustMjsolexDirectory)
    patchFile.set(file("../patches/mjsolex-spectrum-range.patch"))
}

val applyMjsolexColumnProfilePatch by tasks.registering(ApplyGitPatch::class) {
    description = "Exposes per-frame monochrome column sums for live solar sweeps."
    dependsOn(applyMjsolexSpectrumRangePatch)
    repository.set(rustMjsolexDirectory)
    patchFile.set(file("../patches/mjsolex-column-profile.patch"))
}

val applyMjsolexScanQualityPatch by tasks.registering(ApplyGitPatch::class) {
    description = "Protects diffuse solar limbs during scan alignment and speeds up display PNG export."
    dependsOn(applyMjsolexColumnProfilePatch)
    repository.set(rustMjsolexDirectory)
    patchFile.set(file("../patches/mjsolex-scan-quality.patch"))
}

val applyMjsolexClaheStrengthPatch by tasks.registering(ApplyGitPatch::class) {
    description = "Allows the app to scale the MJSol'Ex CLAHE blend."
    dependsOn(applyMjsolexScanQualityPatch)
    repository.set(rustMjsolexDirectory)
    patchFile.set(file("../patches/mjsolex-clahe-strength.patch"))
}

val applyMjsolexSampledFitsPatch by tasks.registering(ApplyGitPatch::class) {
    description = "Adds streaming FITS export of one detector sample per column and frame."
    dependsOn(applyMjsolexClaheStrengthPatch)
    repository.set(rustMjsolexDirectory)
    patchFile.set(file("../patches/mjsolex-sampled-fits.patch"))
}

val buildRustPlanetaryStack by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the Rust planetary stack core for the selected Android ABI."
    workingDir(rustPlanetaryStackDirectory)
    inputs.files(
        fileTree(rustPlanetaryStackDirectory) {
            exclude("target/**")
        }
    )
    inputs.property("rustTargets", rustTargets)
    outputs.dir(rustPlanetaryJniLibsDirectory)
    environment("CARGO_TARGET_DIR", rustAndroidTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        buildList {
            add("cargo")
            add("ndk")
            rustTargets.forEach {
                add("-t")
                add(it)
            }
            add("-o")
            add(rustPlanetaryJniLibsDirectory.get().asFile.absolutePath)
            add("build")
            add("--release")
        }
    )
}

val buildRustDemosaic by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the Rust Bayer demosaic core for the selected Android ABI."
    workingDir(rustDemosaicDirectory)
    inputs.files(
        fileTree(rustDemosaicDirectory) {
            exclude("target/**")
        }
    )
    inputs.property("rustTargets", rustTargets)
    outputs.dir(rustDemosaicJniLibsDirectory)
    environment("CARGO_TARGET_DIR", rustAndroidTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        buildList {
            add("cargo")
            add("ndk")
            rustTargets.forEach {
                add("-t")
                add(it)
            }
            add("-o")
            add(rustDemosaicJniLibsDirectory.get().asFile.absolutePath)
            add("build")
            add("--release")
        }
    )
}

val buildRustCalibration by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the Rust sensor calibration core for the selected Android ABI."
    workingDir(rustCalibrationDirectory)
    inputs.files(
        fileTree(rustCalibrationDirectory) {
            exclude("target/**")
        }
    )
    inputs.property("rustTargets", rustTargets)
    outputs.dir(rustCalibrationJniLibsDirectory)
    environment("CARGO_TARGET_DIR", rustAndroidTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        buildList {
            add("cargo")
            add("ndk")
            rustTargets.forEach {
                add("-t")
                add(it)
            }
            add("-o")
            add(rustCalibrationJniLibsDirectory.get().asFile.absolutePath)
            add("build")
            add("--release")
        }
    )
}

val buildRustDwtStack by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the DWT star registration and Drizzle core for the selected Android ABI."
    workingDir(rustDwtStackDirectory)
    inputs.files(
        fileTree(rustDwtStackDirectory) {
            exclude("target/**")
        }
    )
    inputs.property("rustTargets", rustTargets)
    outputs.dir(rustDwtStackJniLibsDirectory)
    environment("CARGO_TARGET_DIR", rustAndroidTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        buildList {
            add("cargo")
            add("ndk")
            rustTargets.forEach {
                add("-t")
                add(it)
            }
            add("-o")
            add(rustDwtStackJniLibsDirectory.get().asFile.absolutePath)
            add("build")
            add("--release")
            add("--locked")
        }
    )
}

val buildRustImagingCodec by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the Rust FITS, SER, and packed SER pixel codec."
    workingDir(rustImagingCodecDirectory)
    inputs.files(
        fileTree(rustImagingCodecDirectory) {
            exclude("target/**")
        }
    )
    inputs.property("rustTargets", rustTargets)
    outputs.dir(rustImagingCodecJniLibsDirectory)
    environment("CARGO_TARGET_DIR", rustAndroidTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        buildList {
            add("cargo")
            add("ndk")
            rustTargets.forEach {
                add("-t")
                add(it)
            }
            add("-o")
            add(rustImagingCodecJniLibsDirectory.get().asFile.absolutePath)
            add("build")
            add("--release")
            add("--locked")
        }
    )
}

val buildRustObservatoryDomain by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the Rust observatory protocol and astronomy core."
    workingDir(rustObservatoryDomainDirectory)
    inputs.files(
        fileTree(rustObservatoryDomainDirectory) {
            exclude("target/**")
        }
    )
    inputs.property("rustTargets", rustTargets)
    outputs.dir(rustObservatoryDomainJniLibsDirectory)
    environment("CARGO_TARGET_DIR", rustAndroidTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        buildList {
            add("cargo")
            add("ndk")
            rustTargets.forEach {
                add("-t")
                add(it)
            }
            add("-o")
            add(rustObservatoryDomainJniLibsDirectory.get().asFile.absolutePath)
            add("build")
            add("--release")
            add("--locked")
        }
    )
}

val buildRustIrisModel by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the pure Rust Iris MOC3 evaluator."
    workingDir(rustIrisModelDirectory)
    inputs.files(
        fileTree(rustIrisModelDirectory) {
            exclude("target/**")
        },
        fileTree(file("src/main/assets/iris")) {
            include("iris.model3.json", "iris.moc3")
        }
    )
    inputs.property("rustTargets", rustTargets)
    outputs.dir(rustIrisModelJniLibsDirectory)
    environment("CARGO_TARGET_DIR", rustAndroidTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        buildList {
            add("cargo")
            add("ndk")
            rustTargets.forEach {
                add("-t")
                add(it)
            }
            add("-o")
            add(rustIrisModelJniLibsDirectory.get().asFile.absolutePath)
            add("build")
            add("--release")
            add("--locked")
        }
    )
}

val buildRustVulkanBayer by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the pure Rust Vulkan Bayer preview backend."
    workingDir(rustVulkanBayerDirectory)
    inputs.files(
        fileTree(rustVulkanBayerDirectory) {
            exclude("target/**")
        }
    )
    inputs.property("rustTargets", rustTargets)
    outputs.dir(rustVulkanBayerJniLibsDirectory)
    environment("CARGO_TARGET_DIR", rustAndroidTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        buildList {
            add("cargo")
            add("ndk")
            rustTargets.forEach {
                add("-t")
                add(it)
            }
            add("-o")
            add(rustVulkanBayerJniLibsDirectory.get().asFile.absolutePath)
            add("build")
            add("--release")
            add("--locked")
        }
    )
}

val buildRustPhd2Guiding by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the Rust PHD2 Gaussian-process and Z-filter core."
    workingDir(rustPhd2GuidingDirectory)
    inputs.files(
        fileTree(rustPhd2GuidingDirectory) {
            exclude("target/**")
        }
    )
    inputs.property("rustTargets", rustTargets)
    outputs.dir(rustPhd2GuidingJniLibsDirectory)
    environment("CARGO_TARGET_DIR", rustAndroidTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        buildList {
            add("cargo")
            add("ndk")
            rustTargets.forEach {
                add("-t")
                add(it)
            }
            add("-o")
            add(rustPhd2GuidingJniLibsDirectory.get().asFile.absolutePath)
            add("build")
            add("--release")
            add("--locked")
        }
    )
}

val buildRustSolarScanCargo by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds the MJSol'Ex Rust reconstruction JNI libraries."
    dependsOn(applyMjsolexSampledFitsPatch)
    workingDir(rustSolarScanDirectory)
    inputs.files(
        fileTree(rustSolarScanDirectory) {
            exclude("target/**")
        },
        fileTree(rustMjsolexDirectory) {
            exclude("target/**", ".git")
        }
    )
    inputs.property("rustTargets", rustTargets)
    outputs.dir(rustSolarScanCargoOutputDirectory)
    environment("CARGO_TARGET_DIR", rustAndroidTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        buildList {
            add("cargo")
            add("ndk")
            rustTargets.forEach {
                add("-t")
                add(it)
            }
            add("-o")
            add(rustSolarScanCargoOutputDirectory.get().asFile.absolutePath)
            add("build")
            add("--release")
            add("--locked")
        }
    )
}

val buildRustSolarScan by tasks.registering(Sync::class) {
    group = "build"
    description = "Stages the Solar JNI library without unused dependency cdylibs."
    dependsOn(buildRustSolarScanCargo)
    from(rustSolarScanCargoOutputDirectory) {
        include("**/libsolar_scan_jni.so")
    }
    into(rustSolarScanJniLibsDirectory)
}

val verifyRustSolarScanPackaging by tasks.registering(VerifyRustLibraryPackaging::class) {
    group = "verification"
    description = "Rejects Solar JNI libraries that unexpectedly link the MJSol'Ex Android GUI."
    dependsOn(buildRustSolarScan)
    libraries.from(fileTree(rustSolarScanJniLibsDirectory) {
        include("**/*.so")
    })
    maxBytesPerLibrary.set(5L * 1024L * 1024L)
}

val buildRustPlanetaryStackHost by tasks.registering(Exec::class) {
    group = "verification"
    description = "Builds the Rust planetary stack core for host JVM tests."
    workingDir(rustPlanetaryStackDirectory)
    inputs.files(
        fileTree(rustPlanetaryStackDirectory) {
            exclude("target/**")
        }
    )
    outputs.file(rustPlanetaryHostLibrary)
    environment("CARGO_TARGET_DIR", rustHostTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine("cargo", "build", "--manifest-path", file("src/main/rust/planetary_stack/Cargo.toml").absolutePath)
}

val buildRustDemosaicHost by tasks.registering(Exec::class) {
    group = "verification"
    description = "Builds the Rust Bayer demosaic core for host JVM tests."
    workingDir(rustDemosaicDirectory)
    inputs.files(
        fileTree(rustDemosaicDirectory) {
            exclude("target/**")
        }
    )
    outputs.file(rustDemosaicHostLibrary)
    environment("CARGO_TARGET_DIR", rustHostTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine("cargo", "build", "--manifest-path", file("src/main/rust/demosaic/Cargo.toml").absolutePath)
}

val buildRustCalibrationHost by tasks.registering(Exec::class) {
    group = "verification"
    description = "Builds the Rust sensor calibration core for host JVM tests."
    workingDir(rustCalibrationDirectory)
    inputs.files(
        fileTree(rustCalibrationDirectory) {
            exclude("target/**")
        }
    )
    outputs.file(rustCalibrationHostLibrary)
    environment("CARGO_TARGET_DIR", rustHostTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine("cargo", "build", "--manifest-path", file("src/main/rust/calibration/Cargo.toml").absolutePath)
}

val buildRustDwtStackHost by tasks.registering(Exec::class) {
    group = "verification"
    description = "Builds the DWT star registration and Drizzle core for host JVM tests."
    workingDir(rustDwtStackDirectory)
    inputs.files(
        fileTree(rustDwtStackDirectory) {
            exclude("target/**")
        }
    )
    outputs.file(rustDwtStackHostLibrary)
    environment("CARGO_TARGET_DIR", rustHostTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        "cargo",
        "build",
        "--manifest-path",
        file("src/main/rust/dwt_stack/Cargo.toml").absolutePath,
        "--locked"
    )
}

val buildRustImagingCodecHost by tasks.registering(Exec::class) {
    group = "verification"
    description = "Builds the Rust FITS, SER, and packed SER codec for host tests."
    workingDir(rustImagingCodecDirectory)
    inputs.files(
        fileTree(rustImagingCodecDirectory) {
            exclude("target/**")
        }
    )
    outputs.file(rustImagingCodecHostLibrary)
    environment("CARGO_TARGET_DIR", rustHostTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        "cargo",
        "build",
        "--manifest-path",
        file("src/main/rust/imaging_codec/Cargo.toml").absolutePath,
        "--locked"
    )
}

val buildRustObservatoryDomainHost by tasks.registering(Exec::class) {
    group = "verification"
    description = "Builds the Rust observatory protocol and astronomy core for host tests."
    workingDir(rustObservatoryDomainDirectory)
    inputs.files(
        fileTree(rustObservatoryDomainDirectory) {
            exclude("target/**")
        }
    )
    outputs.file(rustObservatoryDomainHostLibrary)
    environment("CARGO_TARGET_DIR", rustHostTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        "cargo",
        "build",
        "--manifest-path",
        file("src/main/rust/observatory_domain/Cargo.toml").absolutePath,
        "--locked"
    )
}

val buildPhd2Host by tasks.registering(Exec::class) {
    group = "verification"
    description = "Builds the Rust PHD2 numerical core for host JVM tests."
    workingDir(rustPhd2GuidingDirectory)
    inputs.files(
        fileTree(rustPhd2GuidingDirectory) {
            exclude("target/**")
        }
    )
    outputs.file(rustPhd2HostLibrary)
    environment("CARGO_TARGET_DIR", rustHostTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        "cargo",
        "build",
        "--manifest-path",
        file("src/main/rust/phd2_guiding/Cargo.toml").absolutePath,
        "--locked"
    )
}

val buildRustSolarScanHost by tasks.registering(Exec::class) {
    group = "verification"
    description = "Builds the MJSol'Ex Rust reconstruction core for host JVM tests."
    dependsOn(applyMjsolexSampledFitsPatch)
    workingDir(rustSolarScanDirectory)
    inputs.files(
        fileTree(rustSolarScanDirectory) {
            exclude("target/**")
        },
        fileTree(rustMjsolexDirectory) {
            exclude("target/**", ".git")
        }
    )
    outputs.file(rustSolarScanHostLibrary)
    environment("CARGO_TARGET_DIR", rustHostTargetDirectory.get().asFile.absolutePath)
    environment("CARGO_BUILD_JOBS", "1")
    commandLine(
        "cargo",
        "build",
        "--manifest-path",
        file("src/main/rust/solar_scan/Cargo.toml").absolutePath,
        "--locked"
    )
}

val buildRustNativeLibraries by tasks.registering {
    group = "build"
    description = "Builds all Rust native libraries for Android."
    dependsOn(
        buildRustPlanetaryStack,
        buildRustDemosaic,
        buildRustCalibration,
        buildRustDwtStack,
        buildRustImagingCodec,
        buildRustObservatoryDomain,
        buildRustIrisModel,
        buildRustVulkanBayer,
        buildRustPhd2Guiding,
        verifyRustSolarScanPackaging
    )
}

buildRustDemosaic.configure { mustRunAfter(buildRustPlanetaryStack) }
buildRustCalibration.configure { mustRunAfter(buildRustDemosaic) }
buildRustDwtStack.configure { mustRunAfter(buildRustCalibration) }
buildRustImagingCodec.configure { mustRunAfter(buildRustDwtStack) }
buildRustObservatoryDomain.configure { mustRunAfter(buildRustImagingCodec) }
buildRustIrisModel.configure { mustRunAfter(buildRustObservatoryDomain) }
buildRustVulkanBayer.configure { mustRunAfter(buildRustIrisModel) }
buildRustPhd2Guiding.configure { mustRunAfter(buildRustVulkanBayer) }
buildRustSolarScanCargo.configure { mustRunAfter(buildRustCalibration) }

tasks.matching { it.name == "preBuild" || it.name.endsWith("JniLibFolders") }.configureEach {
    dependsOn(buildRustNativeLibraries)
}

val buildRustHostLibraries by tasks.registering {
    group = "verification"
    description = "Builds all Rust native libraries for host JVM tests."
    dependsOn(
        buildRustPlanetaryStackHost,
        buildRustDemosaicHost,
        buildRustCalibrationHost,
        buildRustDwtStackHost,
        buildRustImagingCodecHost,
        buildRustObservatoryDomainHost,
        buildPhd2Host,
        buildRustSolarScanHost
    )
}

buildRustDemosaicHost.configure { mustRunAfter(buildRustPlanetaryStackHost) }
buildRustCalibrationHost.configure { mustRunAfter(buildRustDemosaicHost) }
buildRustDwtStackHost.configure { mustRunAfter(buildRustCalibrationHost) }
buildRustImagingCodecHost.configure { mustRunAfter(buildRustDwtStackHost) }
buildRustObservatoryDomainHost.configure { mustRunAfter(buildRustImagingCodecHost) }
buildPhd2Host.configure { mustRunAfter(buildRustObservatoryDomainHost) }
buildRustSolarScanHost.configure { mustRunAfter(buildRustCalibrationHost) }
buildRustHostLibraries.configure { mustRunAfter(buildRustNativeLibraries) }

tasks.withType<Test>().configureEach {
    dependsOn(buildRustHostLibraries)
    systemProperty(
        "java.library.path",
        listOf(
            rustHostLibraryDirectory.get().asFile.absolutePath
        ).joinToString(File.pathSeparator)
    )
}

val updateManifestUrl =
    providers.gradleProperty("updateManifestUrl").orNull
        ?.takeIf { it.isNotBlank() }
        ?: "https://github.com/Indigo2233/IndigoObservatory/releases/latest/download/update.json"

val updateManifestFallbackUrl =
    providers.gradleProperty("updateManifestFallbackUrl").orNull
        ?.takeIf { it.isNotBlank() }
        ?: "https://indigo2233.github.io/IndigoObservatory/update.json"

fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

fun releaseCredential(propertyName: String, environmentName: String): String? =
    providers.gradleProperty(propertyName)
        .orElse(providers.environmentVariable(environmentName))
        .orNull
        ?.takeIf { it.isNotBlank() }

val releaseStoreFile = releaseCredential("releaseStoreFile", "ANDROID_RELEASE_KEYSTORE")
val releaseStorePassword = releaseCredential("releaseStorePassword", "ANDROID_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = releaseCredential("releaseKeyAlias", "ANDROID_RELEASE_KEY_ALIAS")
val releaseKeyPassword = releaseCredential("releaseKeyPassword", "ANDROID_RELEASE_KEY_PASSWORD")
val releaseSigningValues = listOf(
    "ANDROID_RELEASE_KEYSTORE" to releaseStoreFile,
    "ANDROID_RELEASE_STORE_PASSWORD" to releaseStorePassword,
    "ANDROID_RELEASE_KEY_ALIAS" to releaseKeyAlias,
    "ANDROID_RELEASE_KEY_PASSWORD" to releaseKeyPassword
)
val releaseSigningConfigured = releaseSigningValues.all { it.second != null }
val releaseSigningMissing = releaseSigningValues.filter { it.second == null }.map { it.first }
val releaseStorePath = releaseStoreFile?.let { File(it).absolutePath }
val releaseKeyAliasValue = releaseKeyAlias

android {
    namespace = "com.indigo.mobileobservatory"
    compileSdk = 35

    ndkVersion = "25.1.8937393"

    defaultConfig {
        applicationId = "com.indigo.mobileobservatory"
        manifestPlaceholders["observatoryAppLabel"] = "@string/app_name"
        minSdk = 26
        targetSdk = 34
        versionCode = 95
        versionName = "1.2.6"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "STELLARIUM_ENABLED", stellariumNonCommercial.toString())
        buildConfigField("boolean", "SEQUENCE_ENABLED", sequenceEnabled.toString())
        manifestPlaceholders["sequenceServiceEnabled"] = sequenceEnabled.toString()
        buildConfigField("boolean", "EMULATOR_TEST", emulatorTest.toString())
        buildConfigField("boolean", "IRIS_PERSONA_LOCAL_ENABLED", irisPersonaLocalEnabled.toString())
        buildConfigField(
            "String",
            "IRIS_PERSONA_BOOTSTRAP_KEY",
            buildConfigString(irisPersonaEffectiveBootstrapKey)
        )
        buildConfigField("String", "IRIS_PERSONA_PACK_SHA256", buildConfigString(irisPersonaPackSha256))
        buildConfigField("String", "UPDATE_MANIFEST_URL", buildConfigString(updateManifestUrl))
        buildConfigField(
            "String",
            "UPDATE_MANIFEST_FALLBACK_URL",
            buildConfigString(updateManifestFallbackUrl)
        )
        resValue("string", "source_build_id", observatoryBuildId)

        ndk {
            abiFilters += if (emulatorTest) {
                listOf("x86", "x86_64")
            } else {
                listOf("arm64-v8a")
            }
        }

        externalNativeBuild {
            cmake {
                cppFlags += ""
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            if (emulatorTest) {
                applicationIdSuffix = ".emulatortest"
                versionNameSuffix = "-emulator-test"
            } else if (phoneSequenceTest) {
                applicationIdSuffix = ".sequencetest"
                versionNameSuffix = "-sequence"
                manifestPlaceholders["observatoryAppLabel"] = "@string/sequence_test_app_name"
            }
        }
        release {
            buildConfigField("boolean", "SEQUENCE_ENABLED", sequenceEnabled.toString())
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseSigningConfigured) signingConfigs.getByName("release") else null
        }
        if (providers.gradleProperty("performanceTest").orNull == "true") {
            require(!emulatorTest && !phoneSequenceTest && !sequenceEnabled)
            create("performance") {
                initWith(getByName("release"))
                matchingFallbacks += "release"
                isDebuggable = false
                isJniDebuggable = false
                applicationIdSuffix = ".perftest"
                versionNameSuffix = "-perf"
                manifestPlaceholders["observatoryAppLabel"] = "Indigo Observatory Perf"
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }


    testOptions {
        // Lets tests construct android.webkit/util stubs instead of hitting "Stub!".
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += setOf(
                "**/libtoupcam.so",
                "**/libASICamera2.so",
                // Keep the irreplaceable community ZWO USB binary byte-for-byte in the APK.
                "**/libusb-1.0.so",
                "**/libastap_cli.so"
            )
        }
    }

    sourceSets {
        getByName("androidTest").assets.srcDir("src/test/resources/astrometry")
        getByName("main") {
            jniLibs.srcDir(rustPlanetaryJniLibsDirectory)
            jniLibs.srcDir(rustDemosaicJniLibsDirectory)
            jniLibs.srcDir(rustCalibrationJniLibsDirectory)
            jniLibs.srcDir(rustDwtStackJniLibsDirectory)
            jniLibs.srcDir(rustImagingCodecJniLibsDirectory)
            jniLibs.srcDir(rustObservatoryDomainJniLibsDirectory)
            jniLibs.srcDir(rustIrisModelJniLibsDirectory)
            jniLibs.srcDir(rustVulkanBayerJniLibsDirectory)
            jniLibs.srcDir(rustPhd2GuidingJniLibsDirectory)
            jniLibs.srcDir(rustSolarScanJniLibsDirectory)
            if (stellariumNonCommercial) {
                assets.srcDir("src/stellarium/assets")
            }
            assets.srcDir(layout.buildDirectory.dir("generated/remoteWebAssets"))
        }
    }
}

val verifyReleaseSigning = tasks.register<VerifyReleaseSigning>("verifyReleaseSigning") {
    group = "verification"
    description = "Rejects unsigned or debug-signed release builds."
    missingProperties.set(releaseSigningMissing)
    storeFilePath.set(releaseStorePath ?: "")
    keyAlias.set(releaseKeyAliasValue ?: "")
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    if (emulatorTest || phoneSequenceTest) {
        doFirst {
            throw GradleException("Test installers require a debug build.")
        }
    }
    dependsOn(verifyReleaseSigning)
}

// External FITS replays track the actual source file so Gradle cannot reuse a crop-only run.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    providers.gradleProperty("guideFitsPath").orNull?.let { path ->
        inputs.file(path).withPropertyName("guideFitsSource")
        environment("GUIDE_FITS_PATH", path)
    }
    providers.gradleProperty("guideFitsReportDir").orNull?.let { path ->
        inputs.property("guideFitsReportDir", path)
        environment("GUIDE_FITS_REPORT_DIR", path)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.11.00")
    implementation(composeBom)
    implementation(project(":remote-shared"))

    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.webkit:webkit:1.10.0")
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.foundation:foundation")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("com.github.mik3y:usb-serial-for-android:3.9.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("io.github.cosinekitty:astronomy:2.1.19")

    implementation(files("libs/galaxy-android-source.jar"))
    implementation(files("libs/zwocamera.jar"))
    implementation(files("libs/playerOne_AndroidSdk/playerone-camera-sdk-release.aar"))

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    // Android ships org.json as a stub that throws in unit tests.
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")

    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
