package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteMediaPickerWiringTest {
    private fun read(path: String): String = File(path).readText()

    @Test
    fun androidRemoteWorkspaceRegistersDocumentPickerInMainActivity() {
        val main = read("src/main/java/com/indigo/mobileobservatory/MainActivity.kt")
        val actual = read(
            "../remote-shared/src/androidMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteMediaPicker.android.kt"
        )
        val adapter = read(
            "../remote-shared/src/androidMain/kotlin/com/indigo/mobileobservatory/remote/shared/AndroidRemoteMediaPicker.kt"
        )
        assertTrue(main.contains("ProvideAndroidRemoteMediaPicker {"))
        assertTrue(
            main.indexOf("ProvideAndroidRemoteMediaPicker {") <
                main.indexOf("SharedRemoteWorkspace(")
        )
        assertFalse(actual.contains("= null"))
        assertTrue(actual.contains("AndroidRemoteMediaPickerBridge.current()"))
        assertTrue(adapter.contains("ActivityResultContracts.OpenDocument()"))
        assertTrue(adapter.contains("remember { ActivityResultContracts.OpenDocument() }"))
        assertTrue(adapter.contains("launcher.launch(arrayOf(\"*/*\"))"))
        assertTrue(adapter.contains("unregister(registration)"))
        assertTrue(adapter.contains("clearRemoteSession()"))
        assertFalse(adapter.contains("takePersistableUriPermission"))
        assertFalse(adapter.contains("private val activity"))
    }

    @Test
    fun androidUploadUsesInMemorySessionAndStopsOnCancellation() {
        val adapter = read(
            "../remote-shared/src/androidMain/kotlin/com/indigo/mobileobservatory/remote/shared/AndroidRemoteMediaPicker.kt"
        )
        val platform = read(
            "../remote-shared/src/androidMain/kotlin/com/indigo/mobileobservatory/remote/shared/Platform.android.kt"
        )
        assertTrue(adapter.contains("AndroidRemoteUploadSession"))
        assertTrue(adapter.contains("setFixedLengthStreamingMode(uploadLength)"))
        assertTrue(adapter.contains("invokeOnCompletion"))
        assertTrue(adapter.contains("active.disconnect()"))
        assertTrue(adapter.contains("invokeOnCancellation"))
        assertTrue(platform.contains("rememberRemoteSession"))
        assertTrue(platform.contains("currentRemoteSession"))
        assertTrue(platform.contains("clearRemoteSession"))
        assertTrue(platform.contains("uploadSession = AndroidRemoteUploadSession"))
        assertFalse(platform.contains("SharedPreferences"))
    }
}
