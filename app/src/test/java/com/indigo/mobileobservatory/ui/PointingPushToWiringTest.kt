package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PointingPushToWiringTest {
    @Test
    fun pushToAndPointingCalibrationShareRealTaskFlowsAndControls() {
        val pushTo = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryPushToScreen.kt"
        )
        val preparation = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryPreparationScreens.kt"
        )
        val remoteApp = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )
        val nativePushScaffold = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/PushToTaskScaffold.kt"
        )
        val nativeMainPushTo = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/MainCameraPushToScreen.kt"
        )
        val nativeCalibration = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/PointingCameraCalibrationScreen.kt"
        )

        assertTrue(pushTo.contains("fun ObservatoryPushToTaskScaffold("))
        assertTrue(pushTo.contains("fun ObservatoryMainCameraPushToScreen("))
        assertTrue(pushTo.contains("class ObservatoryPushToRequestTracker"))
        assertTrue(pushTo.contains("fun ObservatoryPushToResultCard("))
        assertTrue(pushTo.contains("fun ObservatorySessionUi.solveBlocker("))
        assertTrue(pushTo.contains("fun ObservatoryActions.requestCurrentFrameSolve("))
        assertTrue(pushTo.contains("tasks.captureAndSolveCurrentFrameForPushTo("))
        assertFalse(pushTo.contains("actions.mount.goto"))
        assertFalse(pushTo.contains("mount::goto"))

        assertTrue(preparation.contains("fun ObservatoryPointingCalibrationTaskScaffold("))
        assertTrue(preparation.contains("fun ObservatoryPointingCalibrationScreen("))
        assertTrue(preparation.contains("actions.requestCurrentFrameSolve("))
        assertTrue(preparation.contains("ObservatoryPushToRequestTracker"))
        assertTrue(preparation.contains("ObservatoryTrackPushToRequest"))
        assertTrue(preparation.contains("observatory_pointing_measure_only"))
        assertTrue(preparation.contains("pointing-save-unavailable"))
        assertTrue(preparation.contains("observatory_pointing_save_unavailable"))
        assertFalse(preparation.contains("observatory_solve_result\") {\n            SolveResultCard"))

        assertTrue(remoteApp.contains("ObservatoryPointingCalibrationPage("))
        assertTrue(remoteApp.contains("ObservatoryMainCameraPushToScreen("))
        assertTrue(remoteApp.contains("RemoteMainCameraPushToScreen("))
        assertTrue(remoteApp.contains("session.targets.selected"))
        assertTrue(remoteApp.contains("ObservatoryPushToRequestTracker"))
        assertTrue(remoteApp.contains("tracker.matches(plate.sequence, plate.status)"))
        val remoteMainPush = remoteApp.substringAfter("private fun RemoteMainCameraPushToScreen(")
            .substringBefore("private fun WorkspaceRoot(")
        assertTrue(remoteMainPush.contains("ObservatoryPushToScope"))
        assertTrue(remoteMainPush.contains("ObservatoryPushToFailure"))
        assertTrue(remoteMainPush.contains("ObservatoryTrackPushToRequest("))
        assertTrue(pushTo.contains("delay("))
        assertFalse(remoteMainPush.contains("feedback"))
        assertTrue(remoteApp.contains("onChangeTarget = { navigation.openTargetLibrary() }"))
        assertTrue(remoteApp.contains("ObservatoryUnsupportedPushToScreen("))

        assertTrue(nativePushScaffold.contains("ObservatoryPushToTaskScaffold("))
        assertTrue(nativeMainPushTo.contains("ObservatoryMainCameraPushToScreen("))
        assertTrue(nativeMainPushTo.contains("ObservatoryPushToNotice("))
        assertTrue(nativeMainPushTo.contains("onCancelSolve ="))
        assertTrue(nativeMainPushTo.contains("onOpenSite ="))
        assertTrue(nativeMainPushTo.contains("onOpenOptics ="))
        assertTrue(nativeCalibration.contains("ObservatoryPointingCalibrationTaskScaffold("))
    }

    private fun read(relative: String): String {
        val candidates = listOf(File(relative), File("app/$relative"))
        val file = candidates.firstOrNull { it.isFile }
        assertTrue("missing $relative", file != null)
        return file!!.readText()
    }
}
