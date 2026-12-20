package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EquipmentUnificationWiringTest {
    @Test
    fun quickEquipmentSheetUsesSharedEquipmentAndSettingsPages() {
        val accessories = read("src/main/java/com/indigo/mobileobservatory/ui/screens/AccessoriesScreen.kt")
        val shared = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryEquipmentScreen.kt"
        )
        assertTrue(accessories.contains("ObservatoryEquipmentScreen("))
        assertTrue(accessories.contains("rememberAndroidObservatorySession("))
        assertTrue(accessories.contains("rememberAndroidEquipmentSettingsHost("))
        assertTrue(accessories.contains("deviceSettingsExitBridge = settingsBridge"))
        assertTrue(accessories.contains("onDeviceSettingsVisibleChanged ="))
        assertTrue(accessories.contains("ModalBottomSheet("))
        assertFalse(accessories.contains("private fun EquipmentList("))
        assertFalse(accessories.contains("private fun DeviceDetailContent("))
        assertFalse(accessories.contains("private fun CoolerControls("))
        assertFalse(accessories.contains("private fun FilterWheelControls("))
        assertFalse(accessories.contains("private fun PowerBoxControls("))
        assertFalse(shared.contains("import android."))
        assertTrue(shared.contains("deviceSettingsHost: ObservatoryEquipmentSettingsHost?"))
        assertTrue(shared.contains("onDeviceSettingsVisibleChanged"))
    }

    @Test
    fun deviceSettingsUsesSharedEquipmentSettingsPage() {
        val device = read("src/main/java/com/indigo/mobileobservatory/ui/screens/DeviceSettingsScreen.kt")
        val shared = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryEquipmentSettings.kt"
        )
        val sequenceForm = read("src/main/java/com/indigo/mobileobservatory/ui/screens/SequenceSettingsForm.kt")
        assertTrue(device.contains("ObservatoryEquipmentSettingsPage("))
        assertTrue(device.contains("ObservatoryEquipmentSettingsHost"))
        assertTrue(device.contains("rememberAndroidEquipmentSettingsHost("))
        assertTrue(device.contains("ObservatoryEquipmentSettingsExitBridge()"))
        assertFalse(device.contains("internal fun SettingsDraftEditor("))
        assertTrue(sequenceForm.contains("internal fun SettingsDraftEditor("))
        assertTrue(shared.contains("fun ObservatoryEquipmentSettingsPage("))
        assertTrue(shared.contains("ObservatoryEquipmentSettingsHost"))
        assertFalse(shared.contains("import android."))
    }

    @Test
    fun remoteHostSummaryIsSharedBetweenHostAndClientSettings() {
        val native = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/RemoteObservatorySettings.kt"
        )
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteHostSettings.kt"
        )
        val settings = read("src/main/java/com/indigo/mobileobservatory/ui/screens/SettingsScreen.kt")
        assertTrue(remote.contains("fun SharedRemoteHostStatusCard("))
        assertTrue(remote.contains("fun SharedRemoteHostPowerCard("))
        assertTrue(remote.contains("RemoteHostSummaryUi("))
        assertTrue(native.contains("SharedRemoteHostStatusCard(hostSummary)"))
        assertTrue(native.contains("SharedRemoteHostPowerCard(hostSummary)"))
        assertFalse(native.contains("private fun RemoteRuntimeSummary("))
        assertTrue(settings.contains("RemoteObservatorySettingsPage(viewModel)"))
        assertTrue(settings.contains("GeneralSettingsPage(updates)"))
        assertTrue(settings.contains("DiagnosticsSettingsPage()"))
        // Host-only destructive facilities never enter common settings UI.
        assertFalse(remote.contains("RemoteHostPhase"))
        assertFalse(remote.contains("NEARBY_WIFI_DEVICES"))
        assertFalse(remote.contains("ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
    }

    private fun read(relative: String): String = File(relative).readText()
}
