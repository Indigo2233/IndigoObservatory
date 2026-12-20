package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StarMapPreferenceStorageWiringTest {
    @Test
    fun wasmStarMapPreferencesUseNamespacedLocalStorageWithMemoryFallback() {
        val source = File(
            "../remote-shared/src/wasmJsMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapPlatform.wasmJs.kt"
        ).readText()
        assertTrue(source.contains("StarMapPreferenceStore(LocalStorageStarMapPreferenceStorage())"))
        assertTrue(source.contains("indigo-observatory.star-map.preferences.v1"))
        assertTrue(source.contains("globalThis.localStorage"))
        assertTrue(source.contains("readStarMapLocalStorage"))
        assertTrue(source.contains("takeIf { it.isNotEmpty() }"))
        assertFalse(source.contains("private val preferences = mutableMapOf"))
        assertFalse(source.contains("token", ignoreCase = true))
    }
}
