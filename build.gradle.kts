plugins {
    id("com.android.application") version "8.6.0" apply false
    id("com.android.library") version "8.6.0" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
    id("org.jetbrains.kotlin.multiplatform") version "2.2.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21" apply false
    id("org.jetbrains.compose") version "1.9.3" apply false
}

// Kotlin's Wasm Yarn setup, tooling setup, and workspace install share Yarn
// state. Serialize them so clean parallel builds never race on the Yarn
// distribution or its single-instance lock.
tasks.matching { it.name == "kotlinWasmToolingSetup" }.configureEach {
    mustRunAfter("kotlinWasmYarnSetup")
}
tasks.matching { it.name == "kotlinWasmNpmInstall" }.configureEach {
    mustRunAfter("kotlinWasmToolingSetup")
}
