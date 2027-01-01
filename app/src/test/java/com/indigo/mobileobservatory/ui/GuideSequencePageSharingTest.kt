package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the guide and sequence workspaces against returning to separate native/remote pages. */
class GuideSequencePageSharingTest {
    private fun read(path: String): String = File(path).readText()

    @Test
    fun nativeAndRemoteGuideScreensUseOneSharedPage() {
        val native = read("src/main/java/com/indigo/mobileobservatory/ui/screens/GuideScreen.kt")
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryGuideScreen.kt"
        )
        val page = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/GuideWorkspace.kt"
        )
        assertTrue(native.contains("GuidePage("))
        assertTrue(remote.contains("GuidePage("))
        assertTrue(page.contains("GuideWorkbench("))
        assertTrue(page.contains("SharedGuideSettingsDialog("))
        assertTrue(page.contains("GuidePreviewFrame("))
        assertTrue(page.contains("SharedGuideImage("))
        assertTrue(page.contains("val canGuide = canControl && state.canGuideControl"))
        assertTrue(page.contains("val canSettings = canControl && state.canCameraSettings"))
        assertTrue(page.contains("writable = canGuide"))
        assertTrue(page.contains("settingsEnabled = canSettings"))
        listOf("GuideWorkbench(", "GuidePreviewFrame(", "SharedGuideImage(", "SharedGuideSettingsDialog(")
            .forEach { assertFalse("native guide duplicates $it", native.contains(it)) }
        assertFalse(File("src/main/java/com/indigo/mobileobservatory/ui/screens/GuideSettingsDialog.kt").exists())
        assertFalse(page.contains("import android."))
        assertFalse(page.contains("CameraViewModel"))
    }

    @Test
    fun nativeAndRemoteSequenceScreensUseOneSharedPageAndAdvancedHost() {
        val native = read("src/main/java/com/indigo/mobileobservatory/ui/screens/SequenceScreen.kt")
        val nativeAdvanced = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/SequenceAdvancedEditor.kt"
        )
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatorySequenceScreen.kt"
        )
        val page = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SequenceWorkspace.kt"
        )
        assertTrue(native.contains("SequencePage("))
        assertTrue(remote.contains("SequencePage("))
        assertTrue(native.contains("rememberRuntimeAdvancedBinding("))
        assertTrue(nativeAdvanced.contains("SequenceAdvancedEditorHost("))
        assertTrue(page.contains("SimpleEditor("))
        assertTrue(page.contains("SharedSequenceAdvancedEditor("))
        assertTrue(page.contains("SequenceAdvancedEditorHost("))
        val sequencePage = page.substringAfter("fun SequencePage(").substringBefore("private fun ColumnScope.SequenceWorkspaceContent(")
        assertTrue(sequencePage.contains("state.visibleCaptureHistory()"))
        assertTrue(sequencePage.contains("SequenceFrameHistory("))
        assertTrue(sequencePage.contains("source = history"))
        val workspace = page.substringAfter("private fun ColumnScope.SequenceWorkspaceContent(")
        assertTrue(workspace.contains("SequenceProgressSummary("))
        assertFalse(sequencePage.contains("state.frames."))
        assertTrue(page.contains("SequenceDeviceStatusCard("))
        assertTrue(page.contains("if (!state.canControl)"))
        listOf("SimpleEditor(", "SharedSequenceAdvancedEditor(", "SequenceFrameHistory(", "SequenceDeviceStatusCard(")
            .forEach {
                assertFalse("native sequence duplicates $it", native.contains(it))
                assertFalse("remote sequence duplicates $it", remote.contains(it))
            }
        assertFalse(
            File("../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/RemoteAdvancedEditor.kt")
                .exists()
        )
        assertFalse(page.contains("import android."))
        assertFalse(page.contains("CameraViewModel"))
    }

    @Test
    fun sharedSequencePageRestoresOfflineDraftNotice() {
        val page = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SequenceWorkspace.kt"
        )
        assertTrue(page.contains("showsOfflineDraftNotice()"))
        assertTrue(page.contains("Res.string.sequence_edits_offline"))
    }

    @Test
    fun simpleAndAdvancedSequenceTogglesUseSharedWrappingChips() {
        val controls = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/SequenceFormControls.kt"
        )
        val simple = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SimpleSequenceEditor.kt"
        )
        val advanced = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/sequence/SequenceEditorFields.kt"
        )
        assertTrue(controls.contains("fun SequenceToggleFlow("))
        assertTrue(controls.contains("FlowRow("))
        assertTrue(controls.contains("fun SequenceToggleChip("))
        assertFalse(controls.contains("fun SequenceToggleCard("))
        assertTrue(simple.contains("SequenceToggleFlow("))
        assertTrue(simple.contains("SequenceToggleChip("))
        assertTrue(advanced.contains("SequenceToggleFlow"))
        assertTrue(advanced.contains("SequenceToggleChip("))
        assertTrue(advanced.contains("val triples = pairs"))
    }

    @Test
    fun nativeGuideActionsPreserveCalibrationStartAndExplicitStop() {
        val session = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidObservatorySession.kt"
        )
        val page = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/GuideWorkspace.kt"
        )
        val workbench = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/GuideWorkbench.kt"
        )
        assertTrue(session.contains("override fun startGuiding() = viewModel.startGuiding()"))
        assertTrue(session.contains("override fun stopGuiding() = viewModel.setGuideRunning(false)"))
        assertFalse(session.contains("override fun startGuiding() = viewModel.setGuideRunning(true)"))
        assertTrue(page.contains("if (active) actions.guide.startGuiding() else actions.guide.stopGuiding()"))
        assertTrue(workbench.contains("onGuiding(!busy)"))
    }

    @Test
    fun dedicatedGuideAndSequenceResourcesHaveEnglishAndChineseCopies() {
        val resources = File("../remote-shared/src/commonMain/composeResources")
        val pattern = Regex("name=\"([A-Za-z0-9_]+)\"")
        for (file in listOf("guide_sequence_parity.xml", "sequence_capture_history.xml", "focus_field.xml",
            "media_fits_recording.xml", "media_sequences.xml", "star_inspection.xml", "star_review.xml")) {
            val en = File(resources, "values/$file")
            val zh = File(resources, "values-zh/$file")
            assertTrue(en.isFile)
            assertTrue(zh.isFile)
            assertEqualsSet(
                pattern.findAll(en.readText()).map { it.groupValues[1] }.toSet(),
                pattern.findAll(zh.readText()).map { it.groupValues[1] }.toSet()
            )
        }
    }

    private fun assertEqualsSet(expected: Set<String>, actual: Set<String>) {
        assertTrue("Missing Chinese resources: ${expected - actual}", actual.containsAll(expected))
        assertTrue("Extra Chinese resources: ${actual - expected}", expected.containsAll(actual))
    }
}
