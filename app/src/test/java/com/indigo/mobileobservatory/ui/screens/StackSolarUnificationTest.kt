package com.indigo.mobileobservatory.ui.screens

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StackSolarUnificationTest {
    @Test
    fun localAndRemoteEntriesUseTheSameStackAndSolarPages() {
        val localStack = read("src/main/java/com/indigo/mobileobservatory/ui/screens/StackingScreen.kt")
        val remoteStack = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStackScreen.kt"
        )
        val stackPage = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStackWorkflow.kt"
        )
        val localSolar = read("src/main/java/com/indigo/mobileobservatory/ui/screens/SolarScanScreen.kt")
        val remoteSolar = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatorySolarScanScreen.kt"
        )
        val solarPage = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatorySolarWorkflow.kt"
        )
        assertTrue(localStack.contains("SharedStackWorkflowScreen("))
        assertTrue(remoteStack.contains("SharedStackWorkflowScreen("))
        assertTrue(stackPage.contains("fun SharedStackWorkflowScreen("))
        assertTrue(localSolar.contains("ObservatorySolarScanScreen("))
        assertTrue(remoteSolar.contains("SolarReconstructionHost("))
        assertTrue(solarPage.contains("fun SolarReconstructionHost("))
        assertFalse(localStack.contains("private fun OfflineStackControls("))
        assertFalse(localSolar.contains("private fun ReconstructionTab("))
        assertFalse(stackPage.contains("isWeb"))
        assertFalse(solarPage.contains("isWeb"))
    }

    @Test
    fun nativeStackStillOwnsCacheAndPostStackEntryUsesTheSamePage() {
        val localStack = read("src/main/java/com/indigo/mobileobservatory/ui/screens/StackingScreen.kt")
        val postStack = read("src/main/java/com/indigo/mobileobservatory/ui/screens/RemotePostStackScreen.kt")
        assertTrue(localStack.contains("rememberStackCacheLifecycle("))
        assertTrue(localStack.contains("initialOfflineSource"))
        assertTrue(localStack.contains("requestReplace"))
        assertTrue(localStack.contains("AppRecordingPicker("))
        assertTrue(postStack.contains("StackingScreen("))
        assertTrue(postStack.contains("initialOfflineSource ="))
    }

    @Test
    fun newPageCopyFilesKeepMatchingKeysForEnglishAndChinese() {
        for (name in listOf("solar_page_parity.xml", "stack_page_parity.xml")) {
            val en = readResourceKeys("../remote-shared/src/commonMain/composeResources/values/$name")
            val zh = readResourceKeys("../remote-shared/src/commonMain/composeResources/values-zh/$name")
            assertTrue("$name must define copy", en.isNotEmpty())
            assertEquals("$name keys must match across languages", en, zh)
        }
    }

    @Test
    fun stackFormattingUsesPreformattedStringsAndNoUnsupportedJavaSpecifiers() {
        val placeholder = Regex(
            "%%|%(?:[0-9]+\\x24)?[-#+ 0,(]*[0-9]*(?:\\.[0-9]+)?[A-Za-z]"
        )
        for (name in listOf("stack_page_parity.xml")) {
            for (language in listOf("values", "values-zh")) {
                val path = "../remote-shared/src/commonMain/composeResources/$language/$name"
                val placeholders = placeholder.findAll(read(path)).map { it.value }.toList()
                assertTrue("$path must format values explicitly", placeholders.isNotEmpty())
                placeholders.forEach { token ->
                    assertTrue(
                        "unsupported Compose format in $path: $token",
                        Regex("%[0-9]+\\x24[sd]").matches(token)
                    )
                }
            }
        }

        val stackPage = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStackWorkflow.kt"
        )
        assertTrue(stackPage.contains("import com.indigo.mobileobservatory.ui.components.formatDecimal"))
        assertTrue(stackPage.contains("formatDecimal(memoryBudget / 1048576.0, 1)"))
        assertTrue(stackPage.contains("formatDecimal(plan.workingBytes / 1048576.0, 1)"))
        assertTrue(stackPage.contains("formatDecimal(stats.meanCorrelation, 3)"))
        assertTrue(stackPage.contains("formatDecimal(stats.exposureSeconds, 1)"))
        assertTrue(stackPage.contains("formatDecimal(live.processingMs, 1)"))
        assertTrue(stackPage.contains("formatDecimal(stats.referenceElongation ?: 0.0, 2)"))
        assertTrue(
            stackPage.contains("formatDecimal((stats.referenceRegistrationSuccess ?: 0.0) * 100.0, 1)")
        )
        assertEquals(
            2,
            Regex("formatDecimal\\(live\\.exposureSeconds, 1\\)").findAll(stackPage).count()
        )
    }

    private fun readResourceKeys(path: String): Set<String> {
        val file = candidates(path).firstOrNull { it.isFile }
        assertTrue("missing $path", file != null)
        return Regex("name=\"([A-Za-z0-9_]+)\"")
            .findAll(file!!.readText())
            .map { it.groupValues[1] }
            .toSet()
    }

    private fun read(relative: String): String {
        val file = candidates(relative).firstOrNull { it.isFile }
        assertTrue("missing $relative", file != null)
        return file!!.readText()
    }

    private fun candidates(relative: String) = listOf(File(relative), File("app/$relative"))
}
