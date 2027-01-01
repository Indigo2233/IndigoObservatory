package com.indigo.mobileobservatory.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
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
import com.indigo.mobileobservatory.ui.screens.SequenceCaptureHistorySource
import com.indigo.mobileobservatory.ui.screens.SequenceFrameHistory
import com.indigo.mobileobservatory.ui.screens.SequencePage
import com.indigo.mobileobservatory.ui.screens.SequenceWorkspaceActions
import com.indigo.mobileobservatory.ui.screens.SequenceWorkspaceUi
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
import kotlinx.coroutines.CompletableDeferred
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

    private class CaptureHistoryFixture {
        val pages = mutableListOf<Int>()
        val previews = mutableListOf<String>()
        var unavailable: Int? = null
        var pageGate: CompletableDeferred<Unit>? = null
        var failPage = false
        var pending: Int? = null
        var gate: CompletableDeferred<Unit>? = null
        var finishedPreview = false

        fun source(count: Int, id: String = "run", version: Long = 1L) = object : SequenceCaptureHistorySource {
            override val runId = id
            override val total = count
            override val revision = version

            override suspend fun page(endExclusive: Int): List<SessionFrame> {
                pages += endExclusive
                pageGate?.await()
                if (failPage) error("transient disconnect")
                return ((endExclusive - 96).coerceAtLeast(0) until endExclusive).map { index ->
                    val number = index + 1
                    SessionFrame(
                        // Repeated display names and instruction IDs deliberately cannot identify a frame.
                        "same.fits", "L", 30.0, 2.0, 42, "loop",
                        frameId = "frame-$number", capturedTime = "21:30:00",
                        measurement = if (pending == number) "pending" else "valid",
                        measurementVersion = 1, available = number != unavailable,
                        trendGroup = "group", filterKnown = true
                    )
                }
            }

            override suspend fun preview(frameId: String): ImageBitmap {
                previews += frameId
                try {
                    gate?.await()
                    return ImageBitmap(64, 64)
                } finally {
                    finishedPreview = true
                }
            }
        }
    }

    @Test
    fun liveHistoryStaysVisibleDuringRefreshAndStopsFetchingForSettledAnchors() {
        val history = CaptureHistoryFixture()
        val state = mutableStateOf(SequenceWorkspaceUi(
            phase = "running", locked = true, framesDone = 22, plannedFrames = 60,
            history = history.source(22)
        ))
        fun publish(count: Int, version: Long) {
            state.value = state.value.copy(framesDone = count, history = history.source(count, version = version))
        }
        compose.setContent {
            MaterialTheme { SequencePage(state.value, SequenceWorkspaceActions(), Modifier.size(360.dp, 560.dp)) }
        }
        compose.onNodeWithTag("sequence-history-open").performClick()
        compose.onNodeWithTag("sequence-history-row-22").assertIsDisplayed()
        compose.runOnIdle {
            history.pageGate = CompletableDeferred()
            publish(23, 2)
        }
        compose.onNodeWithTag("sequence-history-list").assertIsDisplayed()
        compose.onNodeWithTag("sequence-history-row-22").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf(22, 23), history.pages)
            history.failPage = true
            history.pageGate!!.complete(Unit)
        }
        compose.onNodeWithTag("sequence-history-row-22").assertIsDisplayed()
        compose.onNodeWithTag("sequence-history-chart").assertIsDisplayed()
        compose.runOnIdle { history.failPage = false }
        compose.onNodeWithTag("sequence-history-retry").performClick()
        compose.onNodeWithTag("sequence-history-row-23").assertIsDisplayed()
        compose.onNodeWithTag("sequence-history-earlier").performClick()
        repeat(5) { tick ->
            compose.runOnIdle { publish(24 + tick, 3L + tick) }
            compose.onNodeWithTag("sequence-history-row-11").assertIsDisplayed()
        }
        compose.runOnIdle { assertEquals(listOf(22, 23, 23), history.pages) }
    }

    @Test
    fun sequencePageLoadsOnlyOnDemandAndPinsTheSelectedFrameAcrossNewCaptures() {
        val history = CaptureHistoryFixture().apply { pending = 18 }
        val state = mutableStateOf(SequenceWorkspaceUi(
            phase = "running", locked = true, framesDone = 30, plannedFrames = 60, statusTitle = "M42",
            draft = SimpleSequenceDraft("M42", 5.6, -5.4, rows = listOf(SimpleExposureRow("L", 30.0, 100, 0, 60))),
            history = history.source(30)
        ))
        val calls = mutableListOf<String>()
        val actions = SequenceWorkspaceActions(
            pause = { calls += "pause" }, stop = { calls += "stop" }, onBack = { calls += "leave" },
            start = { _, _ -> calls += "start" }, skip = { calls += "skip" },
            onDraftChange = { calls += "edit" }, setMode = { calls += "mode" }
        )
        compose.setContent {
            MaterialTheme { SequencePage(state.value, actions, Modifier.size(360.dp, 560.dp)) }
        }
        compose.onAllNodesWithTag("sequence-history-chart").assertCountEquals(0)
        compose.runOnIdle { assertTrue(history.pages.isEmpty()) }
        compose.onNodeWithTag("sequence-history-open").assertIsDisplayed().performClick()
        compose.onNodeWithTag("sequence-history-row-30").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("sequence-history-earlier").performClick()
        compose.onNodeWithTag("sequence-history-row-18").assertIsDisplayed().assertIsSelected()
        repeat(8) { tick ->
            compose.runOnIdle {
                state.value = state.value.copy(message = "tick $tick", history = history.source(30))
            }
        }
        compose.onNodeWithTag("sequence-history-row-18").performClick()
        compose.onNodeWithTag("media-image-zoom").assertIsDisplayed()
        val heading = compose.onNodeWithTag("history-heading-18").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val stats = compose.onNodeWithTag("history-statistics-18").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Exposure and HFR rows overlap", heading.bottom <= stats.top)
        compose.onNode(hasText("Stop sequence") or hasText("停止序列")).assertIsDisplayed()
        compose.onNode(hasText("Pause") or hasText("暂停")).assertIsDisplayed()
        compose.runOnIdle {
            history.pending = null
            state.value = state.value.copy(framesDone = 31, history = history.source(31, version = 2L))
        }
        compose.runOnIdle {
            assertEquals(listOf(30), history.pages)
            assertEquals(listOf("frame-18"), history.previews)
        }
        dismissEditorWithBack("sequence-history-preview")
        compose.onNodeWithTag("sequence-history-row-18").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("sequence-history-back").performClick()
        compose.onNodeWithTag("sequence-history-open").assertIsDisplayed()
        compose.onAllNodesWithTag("sequence-history").assertCountEquals(0)
        compose.runOnIdle {
            assertTrue(calls.isEmpty())
            assertEquals(listOf(30, 30), history.pages)
            assertEquals(listOf("frame-18"), history.previews)
        }
    }

    @Test
    fun expandedSequencePageOpensTheSameFrameFromTrendAndRowAndKeepsMissingMetadata() {
        val history = CaptureHistoryFixture().apply { unavailable = 25 }
        val state = SequenceWorkspaceUi(
            phase = "failed", message = "Exposure failed", mode = "advanced",
            framesDone = 25, history = history.source(25)
        )
        compose.setContent {
            MaterialTheme { SequencePage(state, SequenceWorkspaceActions(), Modifier.size(360.dp, 560.dp)) }
        }
        compose.onNodeWithTag("sequence_chrome_toggle").performClick()
        compose.onNodeWithTag("sequence-history-open").performClick()
        compose.onNodeWithTag("sequence-history-row-25").performClick()
        compose.onNode(hasText("Original unavailable", substring = true) or hasText("原片不可用", substring = true))
            .assertIsDisplayed()
        compose.runOnIdle { assertTrue(history.previews.isEmpty()) }
        compose.onNodeWithTag("sequence-history-back").performClick()
        // Constant HFR, 25 samples. The middle point lies in an earlier list page.
        compose.onNodeWithTag("sequence-history-chart").performTouchInput { click(center) }
        compose.onNodeWithTag("media-image-zoom").assertIsDisplayed()
        compose.onNodeWithTag("sequence-history-back").performClick()
        compose.onNodeWithTag("sequence-history-row-13").assertIsDisplayed().assertIsSelected().performClick()
        compose.runOnIdle { assertEquals(listOf("frame-13", "frame-13"), history.previews) }
        compose.onNodeWithTag("sequence-history-back").performClick()
        dismissEditorWithBack("sequence-history")
        compose.onNodeWithTag("sequence_chrome_toggle").assertIsDisplayed()
    }

    @Test
    fun revocationCancelsPreviewAndAReconnectedRunStartsClosed() {
        val history = CaptureHistoryFixture().apply { gate = CompletableDeferred() }
        val state = mutableStateOf(SequenceWorkspaceUi(
            phase = "interrupted", unconfirmedExposure = true, controlEpoch = 1L,
            sessionKey = "host-a", history = history.source(1)
        ))
        compose.setContent {
            MaterialTheme { SequencePage(state.value, SequenceWorkspaceActions(), Modifier.size(360.dp, 560.dp)) }
        }
        compose.onNodeWithTag("sequence-history-open").performClick()
        compose.onNodeWithTag("sequence-history-row-1").performClick()
        compose.runOnIdle {
            assertEquals(listOf("frame-1"), history.previews)
            state.value = state.value.copy(canControl = false, controlEpoch = 2L)
        }
        compose.onAllNodesWithTag("sequence-history").assertCountEquals(0)
        compose.onAllNodesWithTag("sequence-history-open").assertCountEquals(0)
        compose.runOnIdle {
            assertTrue(history.finishedPreview)
            state.value = state.value.copy(canControl = true, controlEpoch = 3L)
        }
        compose.onNodeWithTag("sequence-history-open").performClick()
        compose.onNodeWithTag("sequence-history-row-1").assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(sessionKey = "host-b") }
        compose.onAllNodesWithTag("sequence-history").assertCountEquals(0)
        compose.onNodeWithTag("sequence-history-open").performClick()
        compose.runOnIdle { state.value = state.value.copy(history = history.source(1, id = "other")) }
        compose.onAllNodesWithTag("sequence-history").assertCountEquals(0)
        compose.runOnIdle { state.value = state.value.copy(phase = "idle") }
        compose.onAllNodesWithTag("sequence-history-open").assertCountEquals(0)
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
            .performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithTag("sequence_add_category_Workflow")
                .fetchSemanticsNodes().isNotEmpty()
        }
        // On API 26 the window can open the IME for Search *after* Compose is idle.
        // Wait for the actual sheet viewport to settle before a single scroll and tap.
        // Do not hide the keyboard, repeat the action or accept a clipped result.
        fun tapSheetItem(tag: String) {
            val item = compose.onNodeWithTag(tag)
            var last: Pair<android.graphics.Rect, androidx.compose.ui.geometry.Rect>? = null
            var since = SystemClock.uptimeMillis()
            compose.waitUntil(5_000) {
                val node = item.fetchSemanticsNode()
                val current = compose.runOnIdle {
                    val host = (node.root as ViewRootForTest).view
                    if (!host.hasWindowFocus() || !host.isShown || !node.layoutInfo.isPlaced) null
                    else android.graphics.Rect().apply { host.getWindowVisibleDisplayFrame(this) } to node.boundsInRoot
                }
                if (last != current) {
                    since = SystemClock.uptimeMillis()
                    last = current
                }
                current != null && SystemClock.uptimeMillis() - since >= 400
            }
            item.performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        }
        tapSheetItem("sequence_add_category_Workflow")
        // The sheet may still be resizing after exchanging the list for a category.
        // Wait for the button itself without scrolling it into view or retrying the tap.
        val categoriesBack = compose.onNodeWithTag("sequence_categories_back")
        compose.waitUntil(5_000) { categoriesBack.isDisplayed() }
        categoriesBack.assertIsDisplayed()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithTag("sequence_catalog_MessageBox")
                .fetchSemanticsNodes().isNotEmpty()
        }
        tapSheetItem("sequence_catalog_MessageBox")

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
