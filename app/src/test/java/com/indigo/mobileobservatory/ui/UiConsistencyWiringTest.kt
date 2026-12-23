package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiConsistencyWiringTest {
    private fun read(relative: String): String {
        val candidates = listOf(File(relative), File("app/$relative"))
        val file = candidates.firstOrNull { it.isFile }
        assertTrue("missing $relative", file != null)
        return file!!.readText()
    }

    @Test
    fun sharedHeaderAndTaskStripsReplacePlatformCopies() {
        val kit = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryKit.kt"
        )
        val sequence = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SequenceWorkspace.kt"
        )
        val stack = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStackWorkflow.kt"
        )
        val plateSolve = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SharedPlateSolvePage.kt"
        )
        val polar = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SharedPolarWorkflowPage.kt"
        )
        val settings = read("src/main/java/com/indigo/mobileobservatory/ui/screens/SettingsScreen.kt")
        val summaries = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryTaskSummaries.kt"
        )
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )
        val native = read("src/main/java/com/indigo/mobileobservatory/ui/screens/ObservatoryShell.kt")

        assertTrue(kit.contains("fun ObservatorySubpageHeader("))
        assertTrue(kit.contains("fun ObservatoryTopAppBar("))
        assertTrue(kit.contains("ObservatoryBackButton("))
        assertTrue(sequence.contains("ObservatorySubpageHeader("))
        assertTrue(sequence.contains("val onBack: (() -> Unit)? = null"))
        assertTrue(stack.contains("ObservatorySubpageHeader("))
        assertTrue(plateSolve.contains("ObservatorySubpageHeader("))
        assertTrue(polar.contains("ObservatorySubpageHeader("))
        assertTrue(settings.contains("ObservatorySubpageHeader("))
        assertFalse(settings.contains("TopAppBar("))
        assertTrue(summaries.contains("fun SequenceProgressStrip("))
        assertTrue(summaries.contains("fun SolarScanProgressStrip("))
        assertTrue(remote.contains("SequenceProgressStrip("))
        assertTrue(remote.contains("SolarScanProgressStrip("))
        assertTrue(native.contains("SequenceProgressStrip("))
        assertTrue(native.contains("SolarScanProgressStrip("))
    }

    @Test
    fun deviceStatusStripUsesOneSharedProjectionAndTarget() {
        val bar = read("src/main/java/com/indigo/mobileobservatory/ui/screens/ObservatoryDeviceBar.kt")
        val statuses = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryDeviceStatuses.kt"
        )
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )
        val navigation = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceNavigation.kt"
        )

        assertTrue(statuses.contains("data class ObservatoryDeviceStatusSnapshot("))
        assertTrue(statuses.contains("val guideError: Boolean = false"))
        assertTrue(statuses.contains("!snapshot.guideConnected && snapshot.guideError -> DeviceStatusCode.ERROR"))
        assertTrue(statuses.contains("fun observatoryDeviceStatuses(snapshot: ObservatoryDeviceStatusSnapshot)"))
        assertTrue(bar.contains("ObservatoryDeviceStatusSnapshot("))
        assertTrue(bar.contains("observatoryDeviceStatuses("))
        assertTrue(bar.contains("guideError = guideConnectionState is ConnectionState.Error"))
        assertFalse(bar.contains("R.string.camera"))
        assertFalse(bar.contains("R.string.guiding"))
        assertFalse(remote.contains("\"camera\", \"cooler\" -> navigation.openCapture()"))
        assertTrue(navigation.contains("\"camera\" -> \"main_camera\""))
        assertTrue(navigation.contains("\"filter\" -> \"filter_wheel\""))
    }

    @Test
    fun irisAndHorizonSurfacesUseSharedComponentsAndTokens() {
        val irisPanel = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteIrisPanel.kt"
        )
        val localIris = read("src/main/java/com/indigo/mobileobservatory/ui/components/IrisAssistant.kt")
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )
        val horizonTokens = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/theme/HorizonScanTokens.kt"
        )
        val ar = read("src/main/java/com/indigo/mobileobservatory/ui/screens/ArHorizonScannerScreen.kt")
        val horizon = read("src/main/java/com/indigo/mobileobservatory/ui/screens/HorizonProfileScreen.kt")

        assertTrue(irisPanel.contains("fun ObservatoryIrisLauncherButton("))
        assertTrue(irisPanel.contains("fun RemoteIrisOverlay("))
        assertTrue(localIris.contains("ObservatoryIrisLauncherButton("))
        assertTrue(remote.contains("assistantButton = if (state.snapshot != null && state.iris.available)"))
        assertTrue(horizonTokens.contains("fun horizonScanColors()"))
        assertTrue(ar.contains("horizonScanColors()"))
        assertFalse(ar.contains("Color(0xFF1F6FEB)"))
        assertFalse(ar.contains("Color(0xFF67D2FF)"))
        assertFalse(horizon.contains("Color(0xFF143D2C)"))
        assertFalse(horizon.contains("Color(0xFF7BE8B4)"))
    }

    @Test
    fun legacyDuplicatedEquipmentPanelsAreRemoved() {
        listOf(
            "EAFPanel.kt",
            "FilterWheelPanel.kt",
            "PowerBoxPanel.kt",
            "OverlayPanel.kt"
        ).forEach { name ->
            assertFalse(
                "$name should be removed",
                File("src/main/java/com/indigo/mobileobservatory/ui/components/$name").exists()
            )
        }
    }
}
