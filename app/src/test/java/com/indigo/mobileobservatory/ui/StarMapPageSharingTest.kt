package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards shared star-map site, push-to, calibration and FOV wiring. */
class StarMapPageSharingTest {
    private fun read(path: String): String = File(path).readText()
    private fun exists(path: String): Boolean = File(path).isFile

    @Test
    fun nativeAndRemoteStarMapsSharePageSiteAndCalibrationBusiness() {
        val native = read("src/main/java/com/indigo/mobileobservatory/ui/screens/StarMapScreen.kt")
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStarMapScreen.kt"
        )
        val page = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapPage.kt"
        )
        val commonSite = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObserverSiteDialog.kt"
        )
        val androidSite = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidObserverSiteDialog.kt"
        )
        val androidMap = read("src/main/java/com/indigo/mobileobservatory/ui/screens/SkyWorkspaceScreen.kt")
        val angleRuntime = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/astro/SensorAngleRuntime.kt"
        )
        val angleUiHost = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SensorAngleUiHost.kt"
        )
        val wasmRuntime = read(
            "../remote-shared/src/wasmJsMain/kotlin/com/indigo/mobileobservatory/astro/StarMapOpticsRuntime.wasmJs.kt"
        )
        val hostEndpoint = read(
            "src/main/java/com/indigo/mobileobservatory/remote/HostStarMapFovEndpoint.kt"
        )

        assertTrue(native.contains("StarMapPage("))
        assertTrue(remote.contains("StarMapPage("))
        assertTrue(native.contains("sensorAngle = sensorAngle"))
        assertTrue(remote.contains("sensorAngle = sensorAngleModel"))
        assertFalse(native.contains("targetDetailsContent = {"))
        assertFalse(native.contains("targetProgressContent = {"))
        assertTrue(page.contains("StarMapSensorAngleControls("))
        assertTrue(page.contains("onCalibrateRotator"))
        assertTrue(page.contains("onMoveRotatorToComposition"))
        assertTrue(page.contains("onOpenPushTo"))
        assertFalse(
            exists("../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/astro/SensorAngleCalibration.kt")
        )
        assertFalse(
            exists("src/main/java/com/indigo/mobileobservatory/astro/SensorAngleCalibration.kt")
        )
        assertTrue(native.contains("rememberSensorAngleUiResult("))
        assertTrue(remote.contains("rememberSensorAngleUiResult("))
        assertTrue(native.contains("rememberSensorAngleAdjuster("))
        assertTrue(remote.contains("rememberSensorAngleAdjuster("))
        assertFalse(native.contains("astro.SensorAngleCalibration"))
        assertFalse(remote.contains("astro.SensorAngleCalibration"))
        assertFalse(Regex("\\bSensorAngleCalibration\\b").containsMatchIn(native))
        assertFalse(Regex("\\bSensorAngleCalibration\\b").containsMatchIn(remote))
        assertFalse(native.contains(".calibrated("))
        assertFalse(native.contains(".mechanicalAngle("))
        assertFalse(native.contains(".angularError("))
        assertFalse(remote.contains(".calibrated("))
        assertFalse(remote.contains(".mechanicalAngle("))
        assertFalse(remote.contains(".angularError("))
        assertFalse(angleRuntime.contains("normalizeAngle"))
        assertTrue(angleRuntime.contains("SENSOR_ANGLE_OPERATION"))
        assertTrue(angleRuntime.contains("put(\"operation\""))
        assertTrue(angleRuntime.contains("optical fallback") ||
            angleRuntime.contains("no client-side angle fallback") ||
            angleRuntime.contains("no local fallback"))
        assertTrue(angleUiHost.contains("computeStarMapSensorAngle(request)"))
        assertTrue(wasmRuntime.contains("SensorAngleComputation? = null"))
        assertTrue(hostEndpoint.contains("optics.computeSensorAngle"))

        assertTrue(commonSite.contains("fun ObserverSiteDialog("))
        assertTrue(commonSite.contains("platform: ObserverSitePlatform"))
        assertTrue(commonSite.contains("showMountControls"))
        assertTrue(commonSite.contains("Res.string.mount_write_site"))
        assertTrue(commonSite.contains("star_site_phone_unavailable"))
        assertTrue(androidSite.contains("ObserverSiteDialog("))
        assertTrue(androidSite.contains("PhoneSiteProvider"))
        assertFalse(
            exists("src/main/java/com/indigo/mobileobservatory/ui/screens/ObserverSiteDialog.kt")
        )
        assertTrue(androidMap.contains("mountCapabilities.readSite"))
        assertTrue(androidMap.contains("mountCapabilities.writeSite"))
    }

    @Test
    fun emptyActiveHorizonStillExposesConfiguredHorizonEntry() {
        val androidSite = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidObserverSiteDialog.kt"
        )
        val commonSite = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObserverSiteDialog.kt"
        )
        val horizonAdapter = androidSite
            .substringAfter("val activeHorizonProfile =")
            .substringBefore("var pendingPhone")

        assertTrue(
            "Missing active profile must still report zero obstruction",
            horizonAdapter.contains("?: context.getString(R.string.horizon_site_summary_open)")
        )
        assertTrue(
            "Configured horizon callback must remain wired without an active profile",
            horizonAdapter.contains("val horizonAction = onOpenHorizonProfile")
        )
        assertTrue(horizonAdapter.contains("val horizonActionLabel = horizonAction?.let"))
        assertTrue(horizonAdapter.contains("R.string.horizon_manage_action"))
        assertTrue(horizonAdapter.contains("R.string.horizon_scan_action"))
        assertFalse(horizonAdapter.contains("val horizonAction = if (activeHorizonProfile != null)"))

        val actionBlock = commonSite
            .substringAfter("if (actionLabel != null && openHorizonProfile != null)")
            .substringBefore("modifier = Modifier")
        val dismissIndex = actionBlock.indexOf("onDismiss()")
        val openIndex = actionBlock.indexOf("openHorizonProfile()")
        assertTrue(
            "Shared dialog must dismiss before navigating to the horizon page",
            dismissIndex >= 0 && openIndex > dismissIndex
        )
    }

    @Test
    fun remoteStarMapWiresPushToSiteAndFovConfirmation() {
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStarMapScreen.kt"
        )
        val library = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryTargetLibrary.kt"
        )
        assertTrue(remote.contains("onOpenPushTo = {"))
        assertTrue(remote.contains("onPushToTarget = selectedTarget?.let"))
        assertTrue(remote.contains("actions.mount.selectTarget(target)"))
        assertTrue(remote.contains("actions.navigation.openPushTo()"))
        assertTrue(remote.contains("ObservatoryTargetLibraryPage("))
        assertFalse(remote.contains("ObservatoryTargetLibraryDialog("))
        assertTrue(
            "Target picker overlay must be emitted after the map page",
            remote.indexOf("ObservatoryTargetLibraryPage(") > remote.indexOf("StarMapPage(")
        )
        assertTrue(
            "Target picker overlay must be emitted at the end of the star-map container",
            remote.indexOf("ObservatoryTargetLibraryPage(") > remote.lastIndexOf("ObserverSiteDialog(")
        )
        assertFalse(
            "Compose Web 1.9.3 stops AX sync when persistent map nodes leave and re-enter the semantics tree",
            remote.contains("clearAndSetSemantics")
        )
        assertTrue(
            "Target picker must remove the map HUD from composition while keeping the map host mounted",
            remote.contains("overlaysVisible = overlaysVisible && !showPicker")
        )
        assertTrue(
            "The global motion stop banner must also leave composition while the picker is open",
            remote.contains("showGlobalStop = showGlobalStop && !showPicker")
        )
        assertTrue(remote.contains("onGuideTo = { target ->"))
        assertTrue(library.contains("onGuideTo: ((ObservatoryTargetUi) -> Unit)? = null"))
        assertTrue(library.contains("fun ObservatoryTargetLibraryPage("))
        assertFalse(library.contains("ObservatoryTargetLibraryDialog"))
        assertFalse(library.contains("androidx.compose.ui.window.Dialog"))

        assertTrue(remote.contains("ObserverSiteDialog("))
        assertTrue(remote.contains("showSiteDialog = true"))
        assertTrue(remote.contains("starMapPlatformSiteStore") || remote.contains("StarMapPlatformSiteStore"))
        assertTrue(remote.contains("canReadSite"))
        assertTrue(remote.contains("canWriteSite"))
        assertTrue(remote.contains("mount.canSubmitSite"))
        assertTrue(remote.contains("actions.mount.readMountSite()"))
        assertTrue(remote.contains("actions.mount.setMountSite("))

        assertTrue(remote.contains("ObservatoryPopupBackHandler("))
        assertTrue(remote.contains("configurationConfirmed = editingTrain in confirmedTrains"))
        assertTrue(remote.contains("onConfirmConfiguration = {"))
        assertTrue(remote.contains("onInvalidConfigurationDraft = {"))
    }

    @Test
    fun hostAndRemoteTargetLibrariesShareOneFullScreenPageHost() {
        val shared = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryTargetLibrary.kt"
        )
        val native = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/TargetLibraryScreen.kt"
        )
        val remoteMap = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStarMapScreen.kt"
        )
        val remoteApp = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )

        assertTrue(shared.contains("fun ObservatoryTargetLibraryPage("))
        assertTrue(shared.contains("ObservatoryTargetLibraryState"))
        assertTrue(shared.contains("Scaffold("))
        assertTrue(shared.contains("ObservatoryTopAppBar("))
        assertTrue(shared.contains("ObservatoryPopupBackHandler(enabled = backEnabled, onBack = onDismiss)"))
        assertTrue(shared.contains("consumePagePointerInput()"))
        assertFalse(shared.contains("ObservatoryTargetLibraryDialog"))
        assertFalse(shared.contains("DialogProperties"))

        assertTrue(native.contains("ObservatoryTargetLibraryPage("))
        assertTrue(native.contains("rememberObservatoryTargetLibraryState()"))
        assertTrue(native.contains("backEnabled = rememberPageForeground()"))
        assertTrue("Android host must keep its catalog loader", native.contains("AssetDeepSkyCatalog("))
        assertTrue(native.contains("catalog.search(query, category)"))
        assertTrue(native.contains("catalog.suggest("))
        assertFalse("Page chrome must live in the shared host", native.contains("Scaffold("))
        assertFalse(native.contains("TopAppBar("))

        assertTrue(remoteMap.contains("ObservatoryTargetLibraryPage("))
        assertTrue(remoteMap.contains("targets = catalog"))
        assertTrue(remoteMap.contains("onAddToSequence = actions.tasks::addToSequence"))
        assertTrue(remoteMap.contains("onDismiss = { showPicker = false }"))

        assertTrue(remoteApp.contains("ObservatoryTargetLibraryPage("))
        assertTrue(remoteApp.contains("if (session.canControl) actions.mount.selectTarget(target)"))
        assertTrue(remoteApp.contains("navigation.closePage()"))
        assertFalse(remoteApp.contains("ObservatoryTargetLibraryDialog"))
    }

    @Test
    fun targetPickerOverlayKeepsStarMapHostAliveAndBlocksUnderlyingAccessibility() {
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStarMapScreen.kt"
        )
        val wasmHost = read(
            "../remote-shared/src/wasmJsMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStellariumMapHost.wasmJs.kt"
        )
        val androidHost = read(
            "../remote-shared/src/androidMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStellariumMapHost.android.kt"
        )
        val webIndex = read("../remote-shared/src/wasmJsMain/resources/index.html")

        // The Stellarium host stays composed in its original mapContent slot so the
        // iframe and its selected target survive the picker round trip.
        assertTrue(remote.contains("key(mapReloadKey)"))
        assertTrue(remote.contains("visible = !dialogsVisible"))
        assertTrue(remote.contains("if (showPicker) {"))
        assertTrue(remote.indexOf("if (showPicker) {") > remote.indexOf("StarMapPage("))
        assertFalse(remote.contains("clearAndSetSemantics"))

        // Hidden map frames remain mounted without receiving clicks or accessibility focus.
        assertTrue(webIndex.contains("entry.wrapper.setAttribute(\"aria-hidden\", \"true\")"))
        assertTrue(webIndex.contains("entry.wrapper.inert = true"))
        assertTrue(webIndex.contains("entry.wrapper.removeAttribute(\"aria-hidden\")"))
        assertTrue(webIndex.contains("entry.wrapper.inert = false"))
        assertTrue(wasmHost.contains("if (visible && (!engineReady || engineFailed))"))
        assertTrue(androidHost.contains("View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS"))
        assertTrue(androidHost.contains("if (visible && (!ready.value || failed.value))"))
    }

    @Test
    fun commonAndAndroidKotlinFilesDoNotShareJvmFacadeNames() {
        val roots = listOf(
            File("../remote-shared/src/commonMain/kotlin"),
            File("src/main/java")
        )
        val owners = mutableMapOf<String, MutableList<String>>()
        for (root in roots) {
            val files = root.walkTopDown().filter { it.isFile && it.extension == "kt" }
            for (file in files) {
                val header = file.readLines().take(20).joinToString("\n")
                val packageName = Regex("""(?m)^package\s+([A-Za-z0-9_.]+)""")
                    .find(header)
                    ?.groupValues
                    ?.get(1)
                    ?: continue
                val jvmName = Regex("""@file:JvmName\("([^"]+)"\)""")
                    .find(header)
                    ?.groupValues
                    ?.get(1)
                val facade = jvmName ?: "${file.nameWithoutExtension}Kt"
                owners.getOrPut("$packageName.$facade") { mutableListOf() }.add(file.path)
            }
        }
        val collisions = owners.filterValues { it.size > 1 }
        assertTrue("Duplicate Kotlin JVM facade names: $collisions", collisions.isEmpty())
    }
}
