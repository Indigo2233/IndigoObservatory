package com.indigo.mobileobservatory.ui

import com.indigo.mobileobservatory.remote.RemoteObservatoryState
import com.indigo.mobileobservatory.remote.shared.RemoteHostSummaryUi
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePowerWarningWiringTest {
    private val sharedRoot = "../remote-shared/src/commonMain"

    @Test
    fun hostSettingsReadControllerPowerHealthAndPowerCardShowsOnlyCollectedWarnings() {
        val hostState = read("src/main/java/com/indigo/mobileobservatory/remote/RemoteModels.kt")
        assertTrue(hostState.contains("val backgroundRestricted: Boolean? = null"))
        assertTrue(hostState.contains("val storageLow: Boolean? = null"))

        val controller = read("src/main/java/com/indigo/mobileobservatory/remote/RemoteObservatoryController.kt")
        assertTrue(controller.contains("backgroundRestricted = snapshot.backgroundRestricted"))
        assertTrue(controller.contains("storageLow = snapshot.storageLow"))

        val settings = read("src/main/java/com/indigo/mobileobservatory/ui/screens/RemoteObservatorySettings.kt")
        assertTrue(settings.contains("backgroundRestricted = state.backgroundRestricted"))
        assertTrue(settings.contains("storageLow = state.storageLow"))

        val powerUi = read("$sharedRoot/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteHostSettings.kt")
        assertTrue(powerUi.contains("val showsBackgroundRestrictedWarning: Boolean get() = backgroundRestricted == true"))
        assertTrue(powerUi.contains("val showsStorageLowWarning: Boolean get() = storageLow == true"))
        assertTrue(powerUi.contains("if (summary.showsBackgroundRestrictedWarning)"))
        assertTrue(powerUi.contains("if (summary.showsStorageLowWarning)"))
        assertTrue(powerUi.contains("remote_power_background_restricted_title"))
        assertTrue(powerUi.contains("remote_power_background_restricted_body"))
        assertTrue(powerUi.contains("remote_power_storage_low_title"))
        assertTrue(powerUi.contains("remote_power_storage_low_body"))
        assertTrue(powerUi.contains("backgroundRestricted = snapshot.power.backgroundRestricted"))
        assertTrue(powerUi.contains("storageLow = snapshot.power.storageLow"))
    }

    @Test
    fun powerWarningResourcesHaveEnglishAndChineseCopies() {
        val english = stringsFrom(File("$sharedRoot/composeResources/values/remote_power_warnings.xml"))
        val chinese = stringsFrom(File("$sharedRoot/composeResources/values-zh/remote_power_warnings.xml"))
        assertEquals(english.keys, chinese.keys)
        assertEquals(
            setOf(
                "remote_power_background_restricted_title",
                "remote_power_background_restricted_body",
                "remote_power_storage_low_title",
                "remote_power_storage_low_body"
            ),
            english.keys
        )
        english.values.forEach { assertTrue(it.isNotBlank()) }
        chinese.values.forEach { assertTrue(it.isNotBlank()) }
    }

    @Test
    fun uncollectedHostPowerHealthDoesNotShowWarnings() {
        val state = RemoteObservatoryState()
        assertNull(state.backgroundRestricted)
        assertNull(state.storageLow)
        val summary = RemoteHostSummaryUi(
            phaseText = "Stopped",
            clients = 0,
            networkText = "LAN",
            backgroundRestricted = state.backgroundRestricted,
            storageLow = state.storageLow
        )
        assertFalse(summary.showsBackgroundRestrictedWarning)
        assertFalse(summary.showsStorageLowWarning)
    }

    private fun read(path: String): String = File(path).readText()

    private fun stringsFrom(file: File): Map<String, String> {
        assertTrue("Missing resource file: ${file.absolutePath}", file.isFile)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        return buildMap {
            repeat(nodes.length) { index ->
                val node = nodes.item(index)
                val key = node.attributes.getNamedItem("name").nodeValue
                assertFalse("Duplicate resource key: $key", containsKey(key))
                put(key, node.textContent)
            }
        }
    }
}
