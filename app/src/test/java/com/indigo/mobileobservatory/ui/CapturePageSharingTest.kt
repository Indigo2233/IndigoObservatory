package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the capture workspace against returning to two independent page layouts. */
class CapturePageSharingTest {
    private fun read(path: String): String = File(path).readText()

    @Test
    fun nativeAndRemoteCapturePagesUseTheSharedPageBodyAndPreviewChrome() {
        val native = read("src/main/java/com/indigo/mobileobservatory/ui/screens/CameraScreen.kt")
        val shared = read("../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryCaptureScreen.kt")
        val page = read("../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryCapturePage.kt")
        assertTrue(native.contains("ObservatoryCapturePage("))
        assertTrue(shared.contains("ObservatoryCapturePage("))
        assertTrue(page.contains("CapturePreviewLayout("))
        assertTrue(page.contains("Res.string.observatory_sim_camera_badge"))
        assertTrue(native.contains("CameraPreviewTools("))
        assertTrue(native.contains("CaptureVirtualObservationMenu("))
        val focusAdapter = read("src/main/java/com/indigo/mobileobservatory/ui/components/FocusAssistOverlay.kt")
        assertTrue(focusAdapter.contains("SharedFocusAssistOverlay("))
        assertTrue(!focusAdapter.contains("private fun FocusSelectionBar("))
        val nativeBar = read("src/main/java/com/indigo/mobileobservatory/ui/screens/VirtualObservationControls.kt")
        assertTrue(nativeBar.contains("SharedVirtualObservationBar("))
        assertTrue(!nativeBar.contains("private fun VirtualObservationControls("))
        assertTrue(shared.contains("SharedVirtualObservationBar("))
        val nativeActions = read("src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidObservatorySession.kt")
        assertTrue(nativeActions.contains("override fun virtualObservation()"))
        assertTrue(nativeActions.contains("override fun recommendSolarRoi("))
        val sharedActions = read("src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidCapturePreviewSharing.kt")
        assertTrue(!sharedActions.contains("class AndroidVirtualObservationActions"))
    }
}
