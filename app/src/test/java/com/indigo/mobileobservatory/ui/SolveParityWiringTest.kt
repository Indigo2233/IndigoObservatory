package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SolveParityWiringTest {
    @Test
    fun plateSolveUsesOneSharedPageForNativeAndRemoteSessions() {
        val native = read("src/main/java/com/indigo/mobileobservatory/ui/screens/PlateSolveScreen.kt")
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatorySolveScreens.kt"
        )
        val shared = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SharedPlateSolvePage.kt"
        )
        val model = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SolveParityModels.kt"
        )
        val player = read("src/main/java/com/indigo/mobileobservatory/ui/screens/PlayerScreen.kt")
        val shell = read("src/main/java/com/indigo/mobileobservatory/ui/screens/ObservatoryShell.kt")
        val capturePage = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryCapturePage.kt"
        )
        assertTrue(native.contains("SharedPlateSolvePage("))
        assertTrue(native.contains("AppImagePicker("))
        assertTrue(native.contains("HostSolvePicker("))
        assertTrue(native.contains("PlateSolveOptics.astapFovDeg"))
        assertTrue(native.contains("SolvedFrameFraming.fromSolveResult"))
        assertTrue(native.contains("solveWithFallback("))
        assertTrue(native.contains("buildPlateSolveResultUi("))
        assertFalse(native.contains("private fun DatabaseCard("))
        assertFalse(native.contains("private fun ResultCard("))
        assertTrue(remote.contains("SharedPlateSolvePage("))
        assertTrue(remote.contains("HostSolvePicker("))
        assertTrue(remote.contains("SolvedFrameAction("))
        assertTrue(remote.contains("buildPlateSolveResultUi("))
        assertTrue(shared.contains("SolveOpticsFields("))
        assertTrue(shared.contains("SharedPlateSolveSourceCard("))
        assertTrue(shared.contains("SharedPlateSolveDatabaseCard("))
        assertTrue(shared.contains("SharedSolveMountHint("))
        assertTrue(shared.contains("SharedSolveRunButton("))
        assertTrue(shared.contains("SharedSolveResultCard("))
        assertTrue(shared.contains("plate-source-current-frame"))
        assertTrue(shared.contains("plate-solve-options-toggle"))
        assertTrue(shared.contains("if (state.readOnly)"))
        assertTrue(shared.contains("state.accessNotice"))
        assertTrue(shared.contains("plate-solve-stop"))
        assertTrue(shared.contains("remote-plate-solve"))
        assertFalse(shared.contains("import android."))
        assertFalse(shared.contains("com.indigo.mobileobservatory.R"))
        assertTrue(model.contains("fun plateSolveRunEnabled("))
        assertTrue(model.contains("fun buildPlateSolveResultUi("))
        assertTrue(model.contains("fun resolveInitialPlateSolveSourceMode("))
        assertTrue(player.contains("onPlateSolveFile: ((File) -> Unit)? = null"))
        assertTrue(shell.contains("onPlateSolveFile = { file -> openPlateSolve(file.absolutePath, null) }"))
        assertTrue(shell.contains("onCaptureCurrentFrame = { focal ->"))
        assertTrue(capturePage.contains("actions.navigation.openPlateSolveCurrentFrame()"))
    }

    @Test
    fun polarAlignmentUsesOneSharedPageAndSharedSampleCards() {
        val native = read("src/main/java/com/indigo/mobileobservatory/ui/screens/PolarAlignmentScreen.kt")
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatorySolveScreens.kt"
        )
        val shared = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SharedPolarWorkflowPage.kt"
        )
        assertTrue(native.contains("SharedPolarWorkflowPage("))
        assertTrue(native.contains("SharedPolarSampleCard("))
        assertTrue(native.contains("PolarWorkflowPreview("))
        assertTrue(native.contains("AppImagePicker("))
        assertTrue(native.contains("AppSettingsNavigator.openApplicationDetails"))
        assertTrue(native.contains("ACCESS_FINE_LOCATION"))
        assertFalse(native.contains("private fun PolarAlignmentResultCard("))
        assertFalse(native.contains("private fun OptionField("))
        assertTrue(remote.contains("SharedPolarWorkflowPage("))
        assertTrue(remote.contains("SharedPolarLivePreview("))
        assertTrue(shared.contains("PolarWorkflowLayout("))
        assertTrue(shared.contains("SolveOpticsFields("))
        assertTrue(shared.contains("PolarExposureControls("))
        assertTrue(shared.contains("PolarRefreshSelector("))
        assertTrue(shared.contains("polar-sample-details"))
        assertTrue(shared.contains("polar-retry-actions"))
        assertTrue(shared.contains("polar-parameters-toggle"))
        assertTrue(shared.contains("polar-stop"))
        assertTrue(shared.contains("polar_confirm_motion"))
        assertTrue(shared.contains("LocalClipboardManager"))
        assertTrue(shared.contains("if (!state.canControl)"))
        assertFalse(shared.contains("import android."))
        assertFalse(shared.contains("com.indigo.mobileobservatory.R"))
    }

    @Test
    fun sharedResourcesAreIndependentAndBilingual() {
        val en = read(
            "../remote-shared/src/commonMain/composeResources/values/solve_parity.xml"
        )
        val zh = read(
            "../remote-shared/src/commonMain/composeResources/values-zh/solve_parity.xml"
        )
        val required = listOf(
            "plate_solve", "plate_image_device", "astap_database", "download_database",
            "elapsed_seconds", "show_log", "hide_log", "solved_focal_length_mm", "stop", "polar_parameters",
            "polar_progress", "three_point_polar_alignment", "polar_next_point",
            "polar_retry_solve", "polar_choose_image", "polar_warn_dec_spread",
            "remote_client_view_only"
        )
        val enKeys = Regex("<string name=\"([^\"]+)\">").findAll(en).map { it.groupValues[1] }.toSet()
        val zhKeys = Regex("<string name=\"([^\"]+)\">").findAll(zh).map { it.groupValues[1] }.toSet()
        required.forEach { key ->
            assertTrue("missing en resource $key", key in enKeys)
            assertTrue("missing zh resource $key", key in zhKeys)
        }
        assertTrue(enKeys == zhKeys)
        assertFalse(en.contains("estimated_field_height_deg"))
        assertFalse(zh.contains("estimated_field_height_deg"))
        val duplicateEn = mutableSetOf<String>()
        val duplicateZh = mutableSetOf<String>()
        File("../remote-shared/src/commonMain/composeResources/values").listFiles()
            ?.filter { it.extension == "xml" && it.name != "solve_parity.xml" }
            ?.forEach { file ->
                val keys = Regex("<string name=\"([^\"]+)\">").findAll(file.readText()).map { it.groupValues[1] }
                keys.filter { it in enKeys }.forEach { duplicateEn += it }
            }
        File("../remote-shared/src/commonMain/composeResources/values-zh").listFiles()
            ?.filter { it.extension == "xml" && it.name != "solve_parity.xml" }
            ?.forEach { file ->
                val keys = Regex("<string name=\"([^\"]+)\">").findAll(file.readText()).map { it.groupValues[1] }
                keys.filter { it in zhKeys }.forEach { duplicateZh += it }
            }
        assertTrue("duplicate en keys: $duplicateEn", duplicateEn.isEmpty())
        assertTrue("duplicate zh keys: $duplicateZh", duplicateZh.isEmpty())
    }

    @Test
    fun solveAndElapsedFormattingPassesPreformattedStrings() {
        val resourceFiles = listOf(
            "../remote-shared/src/commonMain/composeResources/values/strings.xml",
            "../remote-shared/src/commonMain/composeResources/values-zh/strings.xml",
            "../remote-shared/src/commonMain/composeResources/values/solve_parity.xml",
            "../remote-shared/src/commonMain/composeResources/values-zh/solve_parity.xml"
        )
        val stringEntry = Regex("<string name=\"([^\"]+)\">(.*?)</string>")
        val unsupported = Regex("%(?![0-9]+\\x24s)[^\\s<]*")
        var checked = 0
        resourceFiles.forEach { path ->
            stringEntry.findAll(read(path)).forEach { match ->
                val key = match.groupValues[1]
                val value = match.groupValues[2]
                if (key == "elapsed_seconds" || key.startsWith("observatory_solve_")) {
                    checked++
                    assertTrue(
                        "unsupported Java format in $path $key: $value",
                        unsupported.find(value) == null
                    )
                }
            }
        }
        assertTrue("expected solve formatting resources", checked >= 8)
        val optics = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SolveOpticsFields.kt"
        )
        val solve = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SharedPlateSolvePage.kt"
        )
        assertTrue(optics.contains("formatDecimal(automaticSensor.pixelSizeUm, 2)"))
        assertTrue(optics.contains("formatDecimal(selected.pixelSizeUm, 2)"))
        assertTrue(optics.contains("formatDecimal(computedFovHeightDeg, 3)"))
        assertTrue(solve.contains("formatDecimal(result.elapsedMs / 1000.0, 1)"))
    }

    private fun read(relative: String): String = File(relative).readText()
}
