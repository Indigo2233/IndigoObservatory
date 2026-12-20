package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StarMapPlatformWiringTest {
    @Test
    fun androidStarMapSensorPlatformIsProvidedInMainActivity() {
        val main = read("src/main/java/com/indigo/mobileobservatory/MainActivity.kt")
        val adapter = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidStarMapPlatformAdapter.kt"
        )
        assertTrue(main.contains("ProvideAndroidStarMapPlatform {"))
        assertTrue(main.indexOf("ProvideAndroidStarMapPlatform {") <
            main.indexOf("SharedRemoteWorkspace("))
        assertTrue(adapter.contains("LocalContext.current.applicationContext"))
        assertTrue(adapter.contains("StarMapPhoneOrientation(appContext)"))
        assertTrue(adapter.contains("createAndroidStarMapPlatform(appContext)"))
        assertFalse(adapter.contains("private val activity"))
    }

    @Test
    fun remoteWorkspacePassesConnectedCameraGeometryIntoBothStarMaps() {
        val app = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )
        val platform = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapPlatform.kt"
        )
        assertTrue(app.contains("optics = session.starMapConnectedOptics("))
        assertTrue(app.contains("optics = state.starMapConnectedOptics("))
        assertTrue(platform.contains("fun ObservatorySessionUi.starMapConnectedOptics("))
        assertTrue(platform.contains("withSessionGeometry(camera, plateSolve.hints"))
        assertTrue(platform.contains("camera.sensorWidth"))
        assertTrue(platform.contains("matchCatalogSensor(camera.sensorWidth"))
    }

    private fun read(path: String): String = File(path).readText()
}
