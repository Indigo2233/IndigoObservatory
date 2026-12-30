package com.indigo.mobileobservatory.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.sequence.SequenceCenterPath
import com.indigo.mobileobservatory.sequence.SequenceCenterPolicy
import com.indigo.mobileobservatory.sequence.SessionFrame
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.ui.screens.SimpleEditor
import com.indigo.mobileobservatory.ui.screens.SequenceFrameHistory
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.VirtualSequenceHardware
import com.indigo.mobileobservatory.sequence.addSequenceNode
import com.indigo.mobileobservatory.sequence.childItems
import com.indigo.mobileobservatory.sequence.emptyAdvancedSequence
import com.indigo.mobileobservatory.sequence.findSequenceNode
import com.indigo.mobileobservatory.sequence.setSequenceField
import com.indigo.mobileobservatory.sequence.toJson
import com.indigo.mobileobservatory.ui.screens.SequenceAdvancedEditor
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SequencePortraitUsabilityTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun simpleCaptureShowsExposureFirstAndKeepsSelectedActionsVisible() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val plan = mutableStateOf(SimpleSequenceDraft("M31", 0.71, 41.27,
            rows = listOf(SimpleExposureRow("Ha", 30.0, 150, -1, 10)), endGoHome = true))
        compose.setContent {
            MaterialTheme {
                Column(Modifier.size(360.dp, 560.dp).verticalScroll(rememberScrollState())) {
                    SimpleEditor(plan.value, enabled = true, rotatorConnected = false) { plan.value = it }
                }
            }
        }
        compose.onNodeWithText("10 × 30 s", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText(app.getString(R.string.gain)).assertCountEquals(0)
        val settings = compose.onNodeWithText(app.getString(R.string.seq_exposure_options, 1))
        settings.performScrollTo().performClick()
        compose.onNodeWithTag("simple_exposure_dialog").assertIsDisplayed()
        compose.onNode(hasText(app.getString(R.string.gain)) and hasSetTextAction())
            .performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(app.getString(R.string.sequence_count)) and hasSetTextAction())
            .performScrollTo().assertIsDisplayed().performTextReplacement("12")
        compose.onNode(hasText("Apply") or hasText("应用")).performClick()
        compose.runOnIdle { assertEquals(12, plan.value.rows.single().count) }
        compose.onNodeWithText("12 × 30 s", substring = true).performScrollTo().assertIsDisplayed()
        settings.performScrollTo().performClick()
        dismissEditorWithBack("simple_exposure_dialog")
        compose.onNodeWithText(app.getString(R.string.sequence_end_home)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.seq_finish)).performClick()
        compose.onNodeWithText(app.getString(R.string.sequence_end_warm)).performScrollTo().performClick()
        compose.runOnIdle { assertTrue(plan.value.endWarm && plan.value.endGoHome) }
    }

    @Test
    fun simpleCenterOnlyRequiresExplicitGuideHandoff() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val plan = mutableStateOf(SimpleSequenceDraft("M31", 0.71, 41.27, rows = emptyList(), slewBefore = true))
        compose.setContent {
            MaterialTheme {
                Column(Modifier.size(360.dp, 560.dp).verticalScroll(rememberScrollState())) {
                    SimpleEditor(plan.value, enabled = true, rotatorConnected = false) { plan.value = it }
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.seq_before)).performScrollTo().performClick()
        compose.onNodeWithTag("sequence_toggle_center").performScrollTo().performClick()
        compose.onNodeWithTag("sequence_center_source").performScrollTo().assertIsDisplayed().performClick()
        val policy = SequenceCenterPolicy(SequenceCenterPath.AUX_ONLY)
        compose.onNode(hasText(policy.sourceLabel(false)) or hasText(policy.sourceLabel(true))).performClick()
        compose.runOnIdle {
            assertEquals(policy, plan.value.centerPolicy)
            assertTrue(plan.value.centerBefore && !plan.value.slewBefore)
        }
        compose.onNodeWithTag("sequence_center_handoff").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(policy.copy(allowGuideHandoff = true), plan.value.centerPolicy) }
    }

    @Test
    fun longRunHistoryShowsLatestFrameThenPagesBackThroughEveryFrame() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val frames = (1..30).map { SessionFrame("frame-$it.fits", null, 30.0, 2.0) }
        compose.setContent {
            MaterialTheme {
                Column(Modifier.size(360.dp, 560.dp).verticalScroll(rememberScrollState())) {
                    SequenceFrameHistory(frames, MaterialTheme.colorScheme.primary)
                }
            }
        }
        compose.onNodeWithText("frame-30.fits").assertIsDisplayed()
        compose.onAllNodesWithText("frame-1.fits", substring = true).assertCountEquals(0)
        compose.onNodeWithText(app.getString(R.string.sequence_history)).performClick()
        compose.onNodeWithText(app.getString(R.string.seq_earlier)).performClick()
        compose.onNodeWithText(app.getString(R.string.seq_earlier)).performClick()
        compose.onNodeWithText("frame-1.fits", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.seq_newer)).performScrollTo().performClick()
        compose.onNodeWithText("frame-18.fits", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun importAndExportDesktopSequence() {
        val name = InstrumentationRegistry.getArguments().getString("desktopSequence")
        org.junit.Assume.assumeTrue("Provide a desktop NINA JSON fixture", !name.isNullOrBlank())
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.getExternalFilesDir(null), "nina-roundtrip")
        val incoming = File(directory, File(requireNotNull(name)).name)
        val templates = File(context.cacheDir, "roundtrip-templates")
        val runtime = SequenceRuntime(templates, File(context.cacheDir, "roundtrip-sessions"), scope, VirtualSequenceHardware())
        val source = incoming.readText()
        runtime.importJson(incoming.name, source)
        val exported = runtime.exportJson()
        val root = org.json.JSONObject(exported)
        assertEquals("SequenceRootContainer", root.getString("\$type").substringBefore(',').substringAfterLast('.'))
        File(directory, "android-export.json").writeText(exported)
        val restored = com.indigo.mobileobservatory.sequence.parseNinaSequence(exported)
        val items = org.json.JSONObject(source).getJSONObject("Items").getJSONArray("\$values")
        assertEquals((0 until items.length()).map { items.getJSONObject(it).getString("\$type") },
            restored.childItems().map { it.type })
    }

    @Test
    fun deeplyNestedSequenceCanBeEditedAndReachedOnPortraitScreen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = emptyAdvancedSequence("Portrait nesting")
        var parent = root.childItems().first { it.className == "StartAreaContainer" }
        repeat(6) { index ->
            assertTrue(addSequenceNode(root, checkNotNull(parent.id), "SequentialContainer"))
            parent = parent.childItems().last()
            assertTrue(setSequenceField(root, checkNotNull(parent.id), "Name", "Nested level ${index + 1}"))
        }
        assertTrue(addSequenceNode(root, checkNotNull(parent.id), "Annotation"))
        val deepestId = checkNotNull(parent.id)
        val runtime = SequenceRuntime(
            templatesDir = File(context.cacheDir, "portrait-sequence-templates"),
            sessionsDir = File(context.cacheDir, "portrait-sequence-sessions"),
            scope = scope,
            hardware = VirtualSequenceHardware()
        )
        runtime.importJson("portrait.json", root.toJson())

        val configuration = Configuration(context.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
            screenWidthDp = 360
            screenHeightDp = 640
            setLocale(Locale.ENGLISH)
        }
        val localizedContext = context.createConfigurationContext(configuration)
        compose.setContent {
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides configuration
            ) {
                MaterialTheme {
                    Box(Modifier.size(width = 360.dp, height = 640.dp)) {
                        SequenceAdvancedEditor(
                            runtime = runtime,
                            enabled = true,
                            hardware = VirtualSequenceHardware.SNAPSHOT
                        )
                    }
                }
            }
        }

        compose.onNodeWithTag("sequence_collapse_all").assertIsDisplayed().performClick()
        assertTrue(
            compose.onAllNodesWithTag("sequence_add_item_$deepestId")
                .fetchSemanticsNodes().isEmpty()
        )
        compose.onNodeWithTag("sequence_expand_all").assertIsDisplayed().performClick()

        compose.onNodeWithTag("sequence_add_item_$deepestId")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithTag("sequence_add_category_Workflow")
                .fetchSemanticsNodes().isNotEmpty()
        }
        // Let the bottom sheet finish expanding before scrolling its inner category list.
        compose.waitForIdle()
        val workflow = compose.onNodeWithTag("sequence_add_category_Workflow")
        workflow.performScrollTo().assertIsDisplayed()
        compose.waitForIdle()
        workflow.performClick()
        // The sheet may still be resizing after exchanging the list for a category.
        // Wait for the button itself without scrolling it into view or retrying the tap.
        val categoriesBack = compose.onNodeWithTag("sequence_categories_back")
        compose.waitUntil(5_000) { categoriesBack.isDisplayed() }
        categoriesBack.assertIsDisplayed()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithTag("sequence_catalog_MessageBox")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("sequence_catalog_MessageBox")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        compose.runOnIdle {
            val deepest = checkNotNull(findSequenceNode(checkNotNull(runtime.document.value), deepestId))
            assertEquals(listOf("Annotation", "MessageBox"), deepest.childItems().map { it.className })
        }
        // Shared Compose resources follow the platform language, which may
        // differ from the LocalConfiguration used to exercise portrait sizes.
        compose.onNode(hasText("End") or hasText("结束")).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun simpleToggleGroupsShareRowsInsteadOfOneTogglePerRow() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val plan = mutableStateOf(SimpleSequenceDraft(
            title = "M31", raHours = 0.71, decDegrees = 41.27,
            rows = emptyList(), endWarm = true
        ))
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.size(360.dp, 700.dp)
                        .testTag("sequence_simple_demo_root")
                        .verticalScroll(rememberScrollState())
                ) {
                    SimpleEditor(
                        draft = plan.value,
                        enabled = true,
                        rotatorConnected = true
                    ) { plan.value = it }
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.seq_before)).performScrollTo().performClick()
        compose.onNodeWithText(app.getString(R.string.seq_finish)).performScrollTo().performClick()
        val beforeRows = uniqueRowCount(
            "sequence_toggles_before",
            listOf(
                "sequence_toggle_slew",
                "sequence_toggle_center",
                "sequence_toggle_rotate",
                "sequence_toggle_guide",
                "sequence_toggle_autofocus"
            )
        )
        assertTrue("Pre-start toggles should use at most 3 rows, got $beforeRows", beforeRows <= 3)
        compose.onNodeWithTag("sequence_toggles_before").performScrollTo()
        evidence("demo-app-sequence-toggles-simple-before")
        val finishRows = uniqueRowCount(
            "sequence_toggles_finish",
            listOf(
                "sequence_toggle_horizon",
                "sequence_toggle_end_guide",
                "sequence_toggle_end_warm",
                "sequence_toggle_end_tracking",
                "sequence_toggle_end_home",
                "sequence_toggle_end_cover"
            )
        )
        assertTrue("Finish toggles should use at most 3 rows, got $finishRows", finishRows <= 3)
        compose.onNodeWithTag("sequence_toggles_finish").performScrollTo()
        evidence("demo-app-sequence-toggles-simple-finish")
        compose.onNodeWithTag("sequence_toggle_end_cover").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(plan.value.endCloseCover) }
    }

    @Test
    fun topLevelAreasHideLoopSectionsWhileSequentialSetShowsThem() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = emptyAdvancedSequence("NINA area layout")
        val start = root.childItems().first { it.className == "StartAreaContainer" }
        assertTrue(addSequenceNode(root, checkNotNull(start.id), "SequentialContainer"))
        assertTrue(addSequenceNode(root, checkNotNull(start.id), "LinkedTemplateContainer"))
        val runtime = SequenceRuntime(
            templatesDir = File(context.cacheDir, "area-layout-sequence-templates"),
            sessionsDir = File(context.cacheDir, "area-layout-sequence-sessions"),
            scope = scope,
            hardware = VirtualSequenceHardware()
        )
        runtime.importJson("area-layout.json", root.toJson())

        val configuration = Configuration(context.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
            screenWidthDp = 360
            screenHeightDp = 640
            setLocale(Locale.ENGLISH)
        }
        val localizedContext = context.createConfigurationContext(configuration)
        compose.setContent {
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides configuration
            ) {
                MaterialTheme {
                    Box(Modifier.size(width = 360.dp, height = 640.dp)) {
                        SequenceAdvancedEditor(
                            runtime = runtime,
                            enabled = true,
                            hardware = VirtualSequenceHardware.SNAPSHOT
                        )
                    }
                }
            }
        }

        compose.onAllNodes(hasText("◆ Triggers") or hasText("◆ 触发器")).assertCountEquals(1)
        compose.onAllNodes(hasText("≡ Conditions") or hasText("≡ 条件")).assertCountEquals(1)
    }

    @Test
    fun shortNumericFieldsShareARow() {
        val exposureId = showTakeExposureEditor("compact")
        compose.onNodeWithTag("sequence_node_$exposureId")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose.onNodeWithTag("sequence_field_${exposureId}_ExposureTime").performScrollTo()
        val exposureBounds = compose
            .onNodeWithTag("sequence_field_${exposureId}_ExposureTime")
            .fetchSemanticsNode().boundsInRoot
        val gainBounds = compose
            .onNodeWithTag("sequence_field_${exposureId}_Gain")
            .fetchSemanticsNode().boundsInRoot
        assertTrue("numeric fields should share a row", kotlin.math.abs(exposureBounds.top - gainBounds.top) < 1f)
    }

    @Test
    fun advancedBooleanToggleSharesARowWithNeighbouringCompactFields() {
        val id = showInstructionEditor("MoveFocuserByTemperature", "toggle-row")
        compose.onNodeWithTag("sequence_node_$id")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose.onNodeWithTag("sequence_field_${id}_Absolute").assertIsDisplayed()
        val slope = compose.onNodeWithTag("sequence_field_${id}_Slope")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val intercept = compose.onNodeWithTag("sequence_field_${id}_Intercept")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val absolute = compose.onNodeWithTag("sequence_field_${id}_Absolute")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("sequence_field_${id}_Absolute").performScrollTo()
        evidence("demo-app-sequence-toggles-advanced")
        assertTrue(
            "advanced toggle should share the row: slope=$slope absolute=$absolute",
            shareRow(slope, absolute)
        )
        assertTrue(
            "advanced numeric fields should share the row: slope=$slope intercept=$intercept",
            shareRow(slope, intercept)
        )
        compose.onNodeWithTag("sequence_field_${id}_Absolute").performClick().assertIsSelected()
    }

    @Test
    fun backClosesInstructionEditorAndTheSameStepCanBeReopened() {
        val exposureId = showTakeExposureEditor("toggle")
        val row = compose.onNodeWithTag("sequence_node_$exposureId")
        row.performScrollTo().assertIsDisplayed().performClick()
        val field = "sequence_field_${exposureId}_ExposureTime"
        compose.onNodeWithTag(field).performScrollTo().assertIsDisplayed()
        dismissEditorWithBack("sequence_node_editor")
        compose.onAllNodesWithTag(field).assertCountEquals(0)
        row.performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag(field).performScrollTo().assertIsDisplayed()
        dismissEditorWithBack("sequence_node_editor")
    }

    @Test
    fun closingInstructionWithItsButtonCollapsesFieldsAndAllowsReopening() {
        val id = showTakeExposureEditor("close-button")
        val row = compose.onNodeWithTag("sequence_node_$id")
        val field = "sequence_field_${id}_ExposureTime"
        row.performScrollTo().performClick()
        compose.onNodeWithTag(field).performScrollTo().assertIsDisplayed()
        // The editor is modal. The original list row is covered until Close or Back.
        compose.onNode((hasText("Close") or hasText("关闭")) and
            hasAnyAncestor(hasTestTag("sequence_node_editor"))).performClick()
        compose.onAllNodesWithTag(field).assertCountEquals(0)
        row.performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag(field).performScrollTo().assertIsDisplayed()
    }

    private fun dismissEditorWithBack(tag: String) {
        compose.onNodeWithTag(tag).assertIsDisplayed()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        compose.waitForIdle()
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        // A focused numeric editor on API 26 can consume Back in the input method.
        // Only send the dialog Back when that field still owns focus in the same dialog.
        if (compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() &&
            compose.onAllNodes(hasSetTextAction() and isFocused(), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()) {
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun draggingToFixedRightRailDeletesWithoutVerticalScroll() {
        val exposureId = showTakeExposureEditor("right-rail-delete")
        val handle = compose.onNodeWithTag("sequence_drag_$exposureId")
            .performScrollTo()
            .assertIsDisplayed()
        val contentBounds = compose.onNodeWithTag("sequence_editor_content")
            .fetchSemanticsNode().boundsInRoot
        val handleBounds = handle.fetchSemanticsNode().boundsInRoot
        val scrollBefore = compose.onNodeWithTag("sequence_tree_scroll")
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

        handle.performTouchInput {
            down(center)
            advanceEventTime(100)
            moveTo(
                Offset(
                    x = contentBounds.right - handleBounds.left - 12f,
                    y = handleBounds.center.y - handleBounds.top
                )
            )
            advanceEventTime(100)
            up()
        }

        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithTag("sequence_node_$exposureId")
                .fetchSemanticsNodes().isEmpty()
        }
        val scrollAfter = compose.onNodeWithTag("sequence_tree_scroll")
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertEquals(scrollBefore, scrollAfter, 0.5f)
    }

    private fun showTakeExposureEditor(testName: String): String {
        return showInstructionEditor("TakeExposure", testName)
    }

    private fun showInstructionEditor(className: String, testName: String): String {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = emptyAdvancedSequence("Compact fields")
        val start = root.childItems().first { it.className == "StartAreaContainer" }
        assertTrue(addSequenceNode(root, checkNotNull(start.id), className))
        val exposureId = checkNotNull(start.childItems().single().id)
        val runtime = SequenceRuntime(
            templatesDir = File(context.cacheDir, "$testName-sequence-templates"),
            sessionsDir = File(context.cacheDir, "$testName-sequence-sessions"),
            scope = scope,
            hardware = VirtualSequenceHardware()
        )
        runtime.importJson("$testName.json", root.toJson())

        val configuration = Configuration(context.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
            screenWidthDp = 360
            screenHeightDp = 640
            setLocale(Locale.ENGLISH)
        }
        val localizedContext = context.createConfigurationContext(configuration)
        compose.setContent {
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides configuration
            ) {
                MaterialTheme {
                    Box(
                        Modifier.size(width = 360.dp, height = 640.dp)
                            .testTag("sequence_advanced_demo_root")
                    ) {
                        SequenceAdvancedEditor(
                            runtime = runtime,
                            enabled = true,
                            hardware = VirtualSequenceHardware.SNAPSHOT
                        )
                    }
                }
            }
        }
        return exposureId
    }

    private fun uniqueRowCount(groupTag: String, toggleTags: List<String>): Int {
        compose.onNodeWithTag(groupTag).performScrollTo()
        val tops = toggleTags.map {
            compose.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot.top
        }.sorted()
        return tops.fold(mutableListOf<Float>()) { rows, top ->
            if (rows.isEmpty() || kotlin.math.abs(rows.last() - top) >= 1f) rows += top
            rows
        }.size
    }

    private fun shareRow(first: androidx.compose.ui.geometry.Rect, second: androidx.compose.ui.geometry.Rect): Boolean =
        minOf(first.bottom, second.bottom) - maxOf(first.top, second.top) >= 16f

    private fun evidence(name: String) {
        if (InstrumentationRegistry.getArguments().getString("sequenceDemo") != "true") return
        compose.waitForIdle()
        val tag = if (name.contains("simple")) "sequence_simple_demo_root" else "sequence_node_editor"
        val bitmap = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.filesDir, "sequence-toggle-demo/$name.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
