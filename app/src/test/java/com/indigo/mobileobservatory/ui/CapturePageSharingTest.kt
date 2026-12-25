package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the unified capture page against returning to per-platform page implementations. */
class CapturePageSharingTest {
    private fun read(path: String): String = File(path).readText()

    @Test
    fun nativeAndRemoteAdaptersCallOneSharedCapturePage() {
        val native = read("src/main/java/com/indigo/mobileobservatory/ui/screens/CameraScreen.kt")
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryCaptureScreen.kt"
        )
        val page = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryCapturePage.kt"
        )
        val platform = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/CapturePagePlatform.kt"
        )
        val nativePreview = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidCapturePageAdapter.kt"
        )

        assertTrue(native.contains("ObservatoryCapturePage("))
        assertTrue(remote.contains("ObservatoryCapturePage("))
        assertTrue(remote.lines().size < 100)
        assertTrue(platform.contains("data class CapturePagePlatform("))
        assertFalse(page.contains("isWeb"))
        assertFalse(page.contains("LocalContext"))

        // The shared page owns the full native business body.
        listOf(
            "CapturePreviewLayout(",
            "PortraitCaptureControls(",
            "CaptureControlPanelHost(",
            "ControlPanel(",
            "CameraPreviewTools(",
            "RecordBar(",
            "CameraOverlayPanel(",
            "CaptureMountPad(",
            "SharedFocusAssistOverlay(",
            "SharedVirtualObservationBar(",
            "CaptureVirtualObservationMenu(",
            "PlanetTrackingDialog(",
            "LocalPreviewFocusMeter.current",
            "PreviewFocusAssistSession(",
            "focusSession.measure(",
            "recommendSolarRoi",
            "captureRoiSessionKey(",
            "currentRoiSessionKey",
            "onOpenSolarReconstruction"
        ).forEach { marker ->
            assertTrue("shared capture page missing $marker", page.contains(marker))
        }

        // Adapters keep only session/frame bindings; no duplicate control bars or menus.
        listOf(
            "RecordBar(",
            "ControlPanel(",
            "PortraitCaptureControls(",
            "CameraPreviewTools(",
            "CaptureMountPad(",
            "CameraOverlayPanel(",
            "CaptureVirtualObservationMenu(",
            "SharedVirtualObservationBar(",
            "PlanetTrackingDialog(",
            "PreviewFocusAssistSession(",
            "findSolarRoi("
        ).forEach { duplicate ->
            assertFalse("native adapter still owns $duplicate", native.contains(duplicate))
            assertFalse("remote adapter still owns $duplicate", remote.contains(duplicate))
        }
        assertTrue(nativePreview.contains("LivePreview("))
        assertTrue(remote.contains("RemoteCaptureImage("))
    }

    @Test
    fun nativeAndRemoteCaptureActionsWirePlanetTrackingControls() {
        val native = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidObservatorySession.kt"
        )
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteObservatoryActions.kt"
        )
        listOf(native, remote).forEach { actions ->
            assertTrue(actions.contains("override fun configurePlanetTracking("))
            assertTrue(actions.contains("override fun armPlanetTracking("))
        }
        assertTrue(native.contains("viewModel.configurePlanetTracking(parsed, fraction, intervalMs)"))
        assertTrue(native.contains("viewModel.armPlanetTracking()"))
        assertTrue(remote.contains("RemoteCommands.configurePlanetTracking("))
        assertTrue(remote.contains("RemoteCommands.armPlanetTracking()"))
    }

    @Test
    fun captureMountPadStaysMountedForSafeReadOnlyDisabling() {
        val page = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryCapturePage.kt"
        )
        assertTrue(page.contains("internal fun captureMountPadAvailable(state: ObservatorySessionUi)"))
        assertTrue(page.contains("val padAvailable = captureMountPadAvailable(state)"))
        assertTrue(page.contains("internal fun captureMountRateChangeAvailable(state: ObservatorySessionUi)"))
        assertTrue(page.contains("captureMountPadAvailable(state) && state.mount.canSetSlewRate"))
        assertTrue(page.contains("onRateChange = if (captureMountRateChangeAvailable(state))"))
        assertTrue(page.contains("actions.mount.setSlewRate(rate.name)"))
        assertFalse(page.contains("onRateChange = { actions.mount.setSlewRate(it.name) }"))
        assertTrue(page.contains("onMoveStart = { actions.mount.startManualMove(it.name) }"))
        assertTrue(page.contains("onMoveStop = { actions.mount.stopManualMove(it.name) }"))

        val nativeMount = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/MountControlScreen.kt"
        )
        val remoteSession = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteObservatorySession.kt"
        )
        assertTrue(
            nativeMount.contains(
                "canSetSlewRate = writable && capabilities.manualMove && supports(\"mount.rate\")"
            )
        )
        assertTrue(
            remoteSession.contains(
                "canSetSlewRate = writable && details.manualMove && snapshot.supports(\"mount.rate\")"
            )
        )
    }

    @Test
    fun portraitSettingsAndRoiDisclosuresStaySharedAndCompact() {
        val page = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryCapturePage.kt"
        )
        val layout = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/CapturePreviewLayout.kt"
        )
        val panel = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ControlPanel.kt"
        )
        val cameraScreen = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/CameraScreen.kt"
        )
        assertTrue(page.contains("val portraitSettingsOpen = portrait && showSettings && connected"))
        assertTrue(page.contains("portraitPanelOpen = portraitSettingsOpen"))
        assertTrue(page.contains("preferFullWidth = portrait && !portraitSettingsOpen"))
        assertTrue(page.contains("platform.dismissPanelOnBack && !panelVisible && !portraitSettingsOpen"))
        assertTrue(layout.contains("if (portrait && portraitPanelOpen)"))
        assertTrue(layout.contains("minOf(height * 0.52f, 320.dp.toPx())"))
        assertFalse(layout.contains("heightIn(max = 520.dp)"))
        assertTrue(panel.contains("capture-roi-manual-toggle"))
        assertTrue(panel.contains("capture-roi-presets-toggle"))
        assertTrue(panel.contains("capture-stack-range-toggle"))
        assertTrue(panel.contains("if (manualRoi || roi != appliedRoi)"))
        val sectionHeader = panel.substring(panel.indexOf("private fun SectionHeader("))
        assertTrue(sectionHeader.contains(".heightIn(min = 48.dp)"))
        assertTrue(sectionHeader.contains("role = Role.Button"))
        assertTrue(sectionHeader.contains("contentDescription = null"))
        val presetsToggle = panel.substring(
            panel.indexOf("capture-roi-presets-toggle"),
            panel.indexOf("if (presetsExpanded) {")
        )
        assertTrue(presetsToggle.contains("contentDescription = null"))
        val roiStart = panel.indexOf("if (showHostRoi) {")
        val infoStart = panel.indexOf("// ── Info")
        val roiSection = panel.substring(roiStart, infoStart)
        assertTrue(roiSection.indexOf("if (roiBudgetControls != null)") < roiSection.lastIndexOf("                }"))
        assertTrue(cameraScreen.contains("StackRoiControls(viewModel, showTitle = false)"))
        assertFalse(panel.contains("roiBudgetControls == null || manualRoi"))
    }

    @Test
    fun roiDraftAndRecommendationStayBoundToTheCurrentSession() {
        val page = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryCapturePage.kt"
        )
        assertTrue(page.contains("internal data class CaptureRoiSessionKey("))
        assertTrue(page.contains("val roiSessionKey = captureRoiSessionKey(state)"))
        assertTrue(page.contains("val effectiveDraft = if (draftSessionKey == roiSessionKey) draft"))
        assertTrue(page.contains("val requestId = ++solarRequestId"))
        assertTrue(page.contains("solarJob?.cancel()"))
        assertTrue(page.contains("currentRoiSessionKey != sessionKey"))
        assertTrue(page.contains("solarRequestId != requestId"))
        assertTrue(page.contains("currentRoiSessionKey.canControl"))
    }
}
