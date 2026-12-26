import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenExec

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            commonWebpackConfig {
                outputFileName = "indigo-remote.js"
            }
        }
        binaries.executable()
    }

    tasks.withType<BinaryenExec>().configureEach {
        binaryenArgs = binaryenArgs
            .filterNot { it in setOf("-O", "-O2", "-O3", "-O4", "-Os", "-Oz", "--converge") }
            .toMutableList()
            .apply { add("-O1") }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
            implementation("io.ktor:ktor-client-core:3.2.2")
        }
        androidMain.dependencies {
            implementation("androidx.activity:activity-compose:1.8.2")
            implementation("androidx.lifecycle:lifecycle-process:2.7.0")
            implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")
            implementation("androidx.webkit:webkit:1.10.0")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
            implementation("io.ktor:ktor-client-okhttp:3.2.2")
        }
        wasmJsMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-browser:0.3")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

android {
    namespace = "com.indigo.mobileobservatory.remote.shared"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}


compose.resources {
    publicResClass = true
    packageOfResClass = "com.indigo.mobileobservatory.remote.shared.resources"
    generateResClass = always
}

// Compose Multiplatform's Android asset copy task does not prune files removed
// from commonMain/composeResources on incremental builds. Remove any stale copy
// of the Wasm-only font so Android APKs never keep it after a source move.
tasks.matching {
    it.name.startsWith("copy") && it.name.endsWith("ComposeResourcesToAndroidAssets")
}.configureEach {
    doFirst {
        outputs.files.files.forEach { outputDir ->
            if (outputDir.isDirectory) {
                outputDir.walkTopDown()
                    .filter { it.isFile && it.name == "noto_sans_sc.otf" }
                    .forEach { it.delete() }
            }
        }
    }
}
