package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedUiArchitectureTest {
    @Test
    fun nativeAndRemoteUseSharedWorkspacesAndBusinessScreens() {
        val shell = read("src/main/java/com/indigo/mobileobservatory/ui/screens/ObservatoryShell.kt")
        val remoteApp = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )
        val entries = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryNavigationEntries.kt"
        )
        val bottomBar = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryNavigation.kt"
        )

        val frame = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryWorkspaceFrame.kt"
        )
        for (entry in listOf(shell, remoteApp)) {
            assertTrue(entry.contains("ObservatoryWorkspaceFrame("))
            assertFalse(entry.contains("ObservatoryBottomBar("))
            assertFalse(entry.contains("ObservatoryNavRail("))
        }
        assertTrue(frame.contains("observatoryNavigationEntries()"))
        assertTrue(frame.contains("ObservatoryBottomBar("))
        assertTrue(frame.contains("ObservatoryNavRail("))
        assertTrue(shell.contains("AndroidEquipmentWorkspace("))
        assertTrue(shell.contains("AndroidMediaWorkspace("))
        assertTrue(shell.contains("ToolsScreen("))

        assertFalse(remoteApp.contains("enum class RemoteToolPage"))
        assertTrue(remoteApp.contains("ObservatoryStarMapScreen("))
        assertTrue(remoteApp.contains("ObservatoryCaptureScreen("))
        assertTrue(remoteApp.contains("ObservatoryMediaScreen("))
        assertTrue(remoteApp.contains("ObservatoryEquipmentScreen("))
        assertTrue(remoteApp.contains("ObservatoryToolsScreen("))
        assertTrue(remoteApp.contains("ObservatorySequenceScreen("))
        assertTrue(remoteApp.contains("ObservatoryGuideScreen("))
        assertTrue(remoteApp.contains("ObservatoryStackScreen("))
        assertTrue(remoteApp.contains("ObservatoryPlateSolveScreen("))
        assertTrue(remoteApp.contains("ObservatoryPolarSolveScreen("))
        assertTrue(remoteApp.contains("ObservatorySolarScanScreen("))
        assertFalse(remoteApp.contains("RemoteWorkspaceTab"))
        assertFalse(remoteApp.contains("OVERVIEW"))

        assertTrue(entries.contains("ObservatoryWorkspace.STAR_MAP"))
        assertTrue(entries.contains("ObservatoryWorkspace.CAPTURE"))
        assertTrue(entries.contains("ObservatoryWorkspace.MEDIA"))
        assertTrue(entries.contains("ObservatoryWorkspace.EQUIPMENT"))
        assertTrue(entries.contains("ObservatoryWorkspace.TOOLS"))
        assertTrue(bottomBar.contains("fun ObservatoryBottomBar("))
        assertTrue(bottomBar.contains("fun ObservatoryNavRail("))

        val legacyPanels = listOf(
            "RemoteAccessoriesPanel.kt",
            "RemoteCameraPanel.kt",
            "RemoteDeviceControls.kt",
            "RemoteFilesPanel.kt",
            "RemoteMountPanel.kt",
            "RemoteOverviewPanel.kt",
            "RemotePreviewPanel.kt",
            "RemoteRecordBar.kt",
            "RemoteTasksPanel.kt",
            "RemoteTheme.kt",
            "RemoteUiParts.kt"
        )
        legacyPanels.forEach { name ->
            assertFalse(
                "legacy panel should be removed: $name",
                File(
                    "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/$name"
                ).exists()
            )
        }
    }

    @Test
    fun sharedThemeStatusAndControlsAreUsedByBothTargets() {
        val mainActivity = read("src/main/java/com/indigo/mobileobservatory/MainActivity.kt")
        val deviceBar = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/ObservatoryDeviceBar.kt"
        )
        val remoteApp = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )
        val sharedStatus = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryDeviceStatuses.kt"
        )
        val nativeTools = read("src/main/java/com/indigo/mobileobservatory/ui/screens/ToolsScreen.kt")
        val sharedTools = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryToolsScreen.kt"
        )
        val nativeEquipment = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidEquipmentWorkspace.kt"
        )
        val nativeMedia = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidMediaWorkspace.kt"
        )
        val sharedCapture = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryCaptureScreen.kt"
        )
        val sharedRecordBar = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/RecordBar.kt"
        )
        val sharedCaptureLayout = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/CapturePreviewLayout.kt"
        )
        val nativeViewer = read(
            "src/main/java/com/indigo/mobileobservatory/ui/components/FullscreenImageViewer.kt"
        )
        val sharedViewer = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryFullscreenImageViewer.kt"
        )
        val plateSolve = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/PlateSolveScreen.kt"
        )
        val polar = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/PolarAlignmentScreen.kt"
        )

        assertTrue(mainActivity.contains("MobileObservatoryTheme("))
        assertTrue(mainActivity.contains("SharedRemoteWorkspace("))
        assertTrue(deviceBar.contains("ObservatoryStatusBar("))
        assertTrue(sharedStatus.contains("observatoryDeviceStatuses("))
        assertTrue(remoteApp.contains("MobileObservatoryTheme("))
        assertTrue(remoteApp.contains("ObservatoryStatusBar("))
        assertTrue(remoteApp.contains("observatoryDeviceStatuses(session)"))
        assertTrue(nativeTools.contains("ObservatoryToolsScreen("))
        assertTrue(sharedTools.contains("Res.string.observatory_tools_title"))
        assertTrue(nativeEquipment.contains("ObservatoryEquipmentScreen("))
        assertTrue(nativeMedia.contains("ObservatoryMediaScreen("))
        assertTrue(sharedCapture.contains("RecordBar("))
        val panel = read("../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ControlPanel.kt")
        val cameraScreen = read("src/main/java/com/indigo/mobileobservatory/ui/screens/CameraScreen.kt")
        assertTrue(sharedCapture.contains("ControlPanel("))
        assertTrue(cameraScreen.contains("ControlPanel("))
        assertTrue(sharedCapture.contains("CaptureControlPanelHost("))
        assertTrue(panel.contains("ExposureSlider("))
        assertTrue(panel.contains("GainControl("))
        assertTrue(panel.contains("actions.setBinning(n)"))
        assertTrue(panel.contains("onClick = onApplyRoi"))
        assertTrue(sharedCapture.contains("actions.capture.setRoi("))
        assertTrue(sharedCapture.contains("onRoiChange = { draft = it }"))
        assertTrue(sharedRecordBar.contains("Res.string.observatory_record_capture_desc"))
        assertTrue(sharedCaptureLayout.contains("fun CapturePreviewLayout("))
        assertTrue(sharedCaptureLayout.contains("fun PortraitCaptureControls("))
        assertFalse(
            File("app/src/main/java/com/indigo/mobileobservatory/ui/components/CapturePreviewLayout.kt").exists()
        )
        assertTrue(nativeViewer.contains("ObservatoryFullscreenImageViewer("))
        assertTrue(sharedViewer.contains("detectTransformGestures"))
        assertTrue(remoteApp.contains("ObservatoryFullscreenImageViewer("))
        assertTrue(plateSolve.contains("SolveOpticsFields("))
        assertTrue(polar.contains("SolveOpticsFields("))
    }

    @Test
    fun oneSessionModelDrivesNativeAndRemoteTargets() {
        val model = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/model/ObservatorySession.kt"
        )
        val actions = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/model/ObservatorySessionActions.kt"
        )
        val remoteAdapter = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteObservatorySession.kt"
        )
        val nativeAdapter = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidObservatorySession.kt"
        )
        assertTrue(model.contains("data class ObservatorySessionUi("))
        assertTrue(model.contains("data class ObservatoryCameraUi("))
        assertTrue(model.contains("data class ObservatoryEquipmentUi("))
        assertTrue(model.contains("data class ObservatoryMediaUi("))
        assertTrue(actions.contains("data class ObservatoryActions("))
        assertTrue(actions.contains("interface ObservatoryCaptureActions"))
        assertTrue(actions.contains("interface ObservatoryEquipmentActions"))
        assertTrue(
            remoteAdapter.contains(
                "fun RemoteUiState.toObservatorySessionUi(includePreviews: Boolean = true)"
            )
        )
        assertTrue(nativeAdapter.contains("rememberAndroidObservatorySession("))
    }

    @Test
    fun mountDetailsAreOnePageWithNativePermissionAndLifecycleBindings() {
        val shared = "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui"
        val native = "src/main/java/com/indigo/mobileobservatory/ui/screens"
        val android = read("$native/MountControlScreen.kt")
        val bindings = read("$native/AndroidMountActions.kt")
        val session = read("$native/AndroidObservatorySession.kt")
        val equipment = read("$shared/screens/ObservatoryEquipmentScreen.kt")
        val details = read("$shared/screens/SharedMountControlScreen.kt")
        val settings = read("$shared/screens/MountConnectionSettings.kt")
        val manual = read("$shared/screens/MountManualControlCard.kt")
        val controls = read("$shared/components/ObservatoryMountControls.kt")

        assertTrue(android.contains("rememberAndroidMount(viewModel)"))
        assertTrue(session.contains("rememberAndroidMount(viewModel)"))
        assertTrue(android.contains("mount = binding.state"))
        assertTrue(android.contains("actions = binding.actions"))
        assertTrue(equipment.contains("MountControlScreen(mount = state.mount, actions = actions.mount)"))
        assertTrue(details.contains("fun MountControlScreen("))
        listOf("MountDeviceCard(", "MountConnectionSettings(", "MountSiteTimeDialog(", "MountManualControlCard(").forEach {
            assertTrue(details.contains(it))
            assertFalse(android.contains(it))
        }
        listOf("ObservatoryMountStatusCard(", "ObservatoryMountPad(", "DirectionHoldButton(").forEach {
            assertFalse((equipment + controls + details + manual).contains(it))
        }
        listOf("import android.", "CameraViewModel", "PhoneSiteProvider", "rememberLauncherForActivityResult").forEach {
            assertFalse((details + settings + manual).contains(it))
        }
        assertTrue(bindings.contains("PhoneSiteProvider.currentSite("))
        assertTrue(bindings.contains("BluetoothPermissionPolicy.requiredPermissions("))
        assertTrue(bindings.contains("Lifecycle.Event.ON_STOP -> actions.stopManualMove()"))
        assertTrue(manual.contains("MountSlewRate.entries"))
        assertTrue(manual.contains("TrackingRateChip("))
        assertTrue(manual.contains(".pointerInput(hold, direction)"))
        assertTrue(manual.contains("rememberUpdatedState(actions)"))
        assertTrue(manual.contains("onDispose { hold.end() }"))
    }

    @Test
    fun sharedPagesKeepImplementationTermsOutOfUserCopy() {
        val stringsEn = read(
            "../remote-shared/src/commonMain/composeResources/values/strings.xml"
        )
        val stringsZh = read(
            "../remote-shared/src/commonMain/composeResources/values-zh/strings.xml"
        )
        listOf(stringsEn, stringsZh).forEach { strings ->
            assertFalse(strings.contains("Compose Multiplatform"))
            assertFalse(strings.contains("CMP"))
            assertFalse(strings.contains("协议版本"))
            assertFalse(strings.contains("WebAssembly"))
            assertFalse(strings.contains(">Host<"))
            assertFalse(strings.contains(">Host "))
            assertFalse(strings.contains(" lease"))
            assertFalse(strings.contains("租约"))
        }
        val remoteApp = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )
        assertFalse(remoteApp.contains("Compose Multiplatform"))
        assertFalse(remoteApp.contains("isWeb"))
    }

    @Test
    fun nativeAndRemoteStarMapsUseOneSharedAndroidHud() {
        val nativeMap = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/StarMapScreen.kt"
        )
        val sharedMap = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStarMapScreen.kt"
        )
        val sharedPage = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapPage.kt"
        )
        val sharedHud = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapHud.kt"
        )
        val sharedInteraction = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapInteractionState.kt"
        )
        val sharedMountModels = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/mount/MountModels.kt"
        )
        val nativeTargetLibrary = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/TargetLibraryScreen.kt"
        )
        val sharedTargetLibrary = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryTargetLibrary.kt"
        )
        val sharedTargetCard = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapTargetCard.kt"
        )
        val sharedSearch = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapSearchDialog.kt"
        )
        val sharedOpticsRuntime = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/astro/StarMapOpticsRuntime.kt"
        )
        val wasmOpticsRuntime = read(
            "../remote-shared/src/wasmJsMain/kotlin/com/indigo/mobileobservatory/astro/StarMapOpticsRuntime.wasmJs.kt"
        )
        val sharedOpticsTrain = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/astro/StarMapOpticsTrain.kt"
        )
        val remoteActions = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteObservatoryActions.kt"
        )
        val remoteApi = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteApi.kt"
        )
        val remoteFov = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteStarMapFov.kt"
        )
        val httpServer = read(
            "src/main/java/com/indigo/mobileobservatory/remote/RemoteHttpServer.kt"
        )
        val hostFov = read(
            "src/main/java/com/indigo/mobileobservatory/remote/HostStarMapFovEndpoint.kt"
        )
        assertTrue(nativeMap.contains("StarMapPage("))
        assertTrue(sharedMap.contains("StarMapPage("))
        assertTrue(nativeMap.contains("StarMapSearchDialog("))
        assertTrue(sharedMap.contains("StarMapSearchDialog("))
        assertTrue(sharedPage.contains("StarMapTargetCard("))
        assertTrue(sharedTargetCard.contains("fun StarMapTargetCard("))
        assertTrue(sharedSearch.contains("fun StarMapSearchDialog("))
        assertTrue(sharedOpticsRuntime.contains("computeStarMapFovWithHostRust("))
        assertTrue(sharedOpticsTrain.contains("::computeStarMapFovWithHostRust"))
        assertFalse(sharedOpticsTrain.contains("OpticsEquipment.computeSensor("))
        assertFalse(sharedOpticsTrain.contains("OpticsEquipment.computeEyepiece("))
        assertTrue(wasmOpticsRuntime.contains("FovComputation? = null"))
        assertTrue(sharedMap.contains("actions.mount as? StarMapHostFovClient"))
        assertTrue(sharedMap.contains("client.computeStarMapFov(request)"))
        assertTrue(sharedMap.contains("StarMapFovSheet("))
        assertTrue(sharedMap.contains("statusText = fovStatusText"))
        assertTrue(remoteActions.contains("StarMapHostFovClient"))
        assertTrue(remoteApi.contains("StarMapHostFovRpc.PATH"))
        assertTrue(remoteFov.contains("authorizeEquipmentCommand()"))
        assertTrue(remoteFov.contains("isEquipmentCommandAuthorized(authorization)"))
        assertTrue(httpServer.contains("HostStarMapFovEndpoint.PATH"))
        assertTrue(hostFov.contains("optics.computeFov"))
        assertTrue(sharedPage.contains("StarMapCornerControls("))
        assertTrue(sharedPage.contains("StarMapActionStrip {"))
        assertTrue(sharedPage.contains("MountMotionStopBanner("))
        assertTrue(sharedMap.contains("StarMapTimeDialog("))
        assertTrue(sharedMap.contains("StarMapGotoConfirmation("))
        assertTrue(sharedMap.contains("StarMapSyncConfirmation("))
        assertTrue(sharedMap.contains("ObservatoryTargetLibraryDialog("))
        assertTrue(nativeTargetLibrary.contains("ObservatoryTargetLibraryContent("))
        assertFalse(nativeTargetLibrary.contains("private fun TargetResultCard("))
        assertTrue(sharedTargetLibrary.contains("fun ObservatoryTargetLibraryContent("))
        assertTrue(sharedTargetLibrary.contains("fun ObservatoryTargetLibraryDialog("))
        assertTrue(sharedHud.contains("fun StarMapCornerControls("))
        assertTrue(sharedInteraction.contains("data class StarMapInteractionState("))
        assertTrue(sharedMountModels.contains("data class MountMotionState("))
        assertFalse(
            File("app/src/main/java/com/indigo/mobileobservatory/ui/screens/StarMapHud.kt").exists()
        )
        assertFalse(
            File("app/src/main/java/com/indigo/mobileobservatory/ui/screens/StarMapInteractionState.kt").exists()
        )
    }

    private fun read(relative: String): String {
        val candidates = listOf(File(relative), File("app/$relative"))
        val file = candidates.firstOrNull { it.isFile }
        assertTrue("missing $relative", file != null)
        return file!!.readText()
    }
}

