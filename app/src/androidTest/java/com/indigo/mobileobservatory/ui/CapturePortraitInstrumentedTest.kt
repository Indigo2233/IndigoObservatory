package com.indigo.mobileobservatory.ui

import android.app.Application
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.camera.SimulatedCamera
import com.indigo.mobileobservatory.mount.MountAccessMode
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.ui.components.RecordLimit
import com.indigo.mobileobservatory.ui.components.RecordLimitType
import com.indigo.mobileobservatory.ui.screens.CameraScreen
import com.indigo.mobileobservatory.ui.theme.MobileObservatoryTheme
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real preview producer, processing pipeline and shell; no injected connected-camera state. */
@RunWith(AndroidJUnit4::class)
class CapturePortraitInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<WorkflowTestActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as Application
    private lateinit var store: ViewModelStore
    private lateinit var vm: CameraViewModel
    private var originalPrefs: Map<String, *> = emptyMap<String, Any>()
    private val fontScale = mutableStateOf(1f)
    private val narrow = mutableStateOf(false)
    private val night = mutableStateOf(false)

    @Before fun startShell() {
        val prefs = app.getSharedPreferences("mobile_observatory", Context.MODE_PRIVATE)
        originalPrefs = prefs.all
        prefs.edit().putBoolean("update_auto_check", false).commit()
        store = ViewModelStore()
        instrumentation.runOnMainSync {
            vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[CameraViewModel::class.java]
        }
        compose.setContent {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val scale = if (narrow.value) minOf(constraints.maxWidth / 320f, constraints.maxHeight / 568f)
                    else LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(scale, fontScale.value)) {
                    MobileObservatoryTheme(redNightMode = night.value) {
                        Surface(if (narrow.value) Modifier.size(320.dp, 568.dp) else Modifier.fillMaxSize()) {
                            CameraScreen(vm, redNightMode = night.value, onRedNightModeChange = { night.value = it })
                        }
                    }
                }
            }
        }
        rotate(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
    }

    @After fun closeShell() {
        shell("settings put system font_scale 1.0")
        instrumentation.runOnMainSync { store.clear() }
        val edit = app.getSharedPreferences("mobile_observatory", Context.MODE_PRIVATE).edit().clear()
        originalPrefs.forEach { (key, value) -> when (value) {
            is String -> edit.putString(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Float -> edit.putFloat(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
        } }
        edit.commit()
    }

    @Test fun portraitExposureSheetSharesLongExposureModeWithTheCamera() {
        startDemo()
        compose.runOnIdle { if (vm.longExposureEnabled.value) vm.toggleLongExposure() }
        compose.onNodeWithTag("capture-exposure").performClick()
        compose.onNodeWithTag("capture-long-exposure").assertIsOff().performClick().assertIsOn()
        val exposureInput = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("capture-parameter-sheet")))
        exposureInput.assertIsDisplayed().performTextReplacement("10s")
        exposureInput.performImeAction()
        compose.waitUntil(5_000) { vm.exposureUs.value == 10_000_000f }
        assertTrue(vm.cameraManager.activeCamera!!.longExposureEnabled)
        compose.onNodeWithContentDescription(app.getString(R.string.close)).performClick()
        // Reopening the same modal while Oreo is still detaching its IME window
        // can observe the outgoing sheet instead of the newly mounted switch.
        compose.waitUntil(3_000) {
            compose.onAllNodesWithTag("capture-parameter-sheet").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("capture-exposure").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("capture-long-exposure").fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithTag("capture-long-exposure").assertIsDisplayed().assertIsOn().performClick().assertIsOff()
        compose.waitUntil(5_000) { !vm.cameraManager.activeCamera!!.longExposureEnabled }
        assertFalse(vm.longExposureEnabled.value)
    }

    @Test fun portraitFillsWidthAndSettingsNeverResizeOrReplaceThePreview() {
        startDemo()
        val width = compose.onNodeWithTag("capture-preview").getUnclippedBoundsInRoot().width
        assertEquals(compose.onNodeWithTag("observatory-workspace-content").getUnclippedBoundsInRoot().width.value, width.value, 1f)
        evidence("portrait")
        compose.onNodeWithTag("capture-settings-open").performClick()
        compose.onNodeWithTag("capture-settings-sheet").assertIsDisplayed()
        val preview = compose.onNodeWithTag("capture-preview").getUnclippedBoundsInRoot()
        val viewport = compose.onNodeWithTag("capture-viewport").getUnclippedBoundsInRoot()
        val panel = compose.onNodeWithTag("capture-parameter-panel").getUnclippedBoundsInRoot()
        assertEquals(width.value, preview.width.value, 1f)
        assertTrue("Preview must stay visible above the settings panel", preview.height.value > 0f)
        assertTrue("Settings panel must not cover the preview", preview.bottom.value <= panel.top.value + 1f)
        assertTrue(
            "Portrait settings panel must stay compact",
            panel.height.value <= viewport.height.value * 0.53f
        )
        evidence("portrait-settings")
        compose.onNodeWithContentDescription(app.getString(R.string.close)).performClick()
        compose.onNodeWithTag("capture-settings-sheet").assertDoesNotExist()
        compose.onNodeWithTag("capture-exposure").performClick()
        val exposureInput = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("capture-parameter-sheet")))
        exposureInput.assertIsDisplayed().performTextReplacement("2s")
        exposureInput.performImeAction()
        compose.waitUntil(5_000) { vm.exposureUs.value == 2_000_000f }
        evidence("portrait-exposure")
        compose.onNodeWithContentDescription(app.getString(R.string.close)).performClick()
        compose.onNodeWithTag("capture-gain").performClick()
        val gainSheet = compose.onNodeWithTag("capture-parameter-sheet").assertIsDisplayed()
        // On Oreo the keyboard opened by editing exposure can remain above the next sheet.
        // Verify that Back dismisses it first, then exercise Back on the focused sheet itself.
        val window = (gainSheet.fetchSemanticsNode().root as androidx.compose.ui.platform.ViewRootForTest).view
        fun keyboardVisible() = compose.runOnIdle {
            androidx.core.view.ViewCompat.getRootWindowInsets(window)
                ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
        }
        compose.waitUntil(5_000) { compose.runOnIdle { window.hasWindowFocus() } }
        if (keyboardVisible()) {
            systemBack()
            compose.waitUntil(5_000) { !keyboardVisible() }
            gainSheet.assertIsDisplayed()
        }
        systemBack()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("capture-parameter-sheet").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("capture-parameter-sheet").assertDoesNotExist()
        compose.onNodeWithTag("workspace-CAPTURE").assertIsSelected()
        assertFalse(compose.activity.isFinishing)
    }

    @Test fun bothParameterSheetsCanStopRecordingWithoutSavingOrQueuingTestFrames() {
        val filesBefore = mediaFiles()
        startDemo()
        listOf("capture-exposure", "capture-settings-open").forEach { tag ->
            compose.onNodeWithContentDescription(app.getString(R.string.start_recording)).performClick()
            compose.waitUntil(5_000) { vm.recordingFrameCount.value >= 3 }
            compose.onNodeWithTag(tag).performClick()
            compose.onNodeWithText(app.getString(R.string.stop_recording)).assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { !vm.isRecording.value }
            compose.onNodeWithContentDescription(app.getString(R.string.close)).performClick()
        }
        compose.onNodeWithContentDescription(app.getString(R.string.capture_desc)).performClick()
        compose.runOnIdle {
            assertEquals(0L, vm.recordingBytes.value)
            assertFalse(vm.scienceCaptureReady.value)
            assertNull(vm.cameraManager.activeCamera!!.scienceCaptureGeneration)
            val queue = vm.javaClass.getDeclaredField("recordWriteQueue").apply { isAccessible = true }.get(vm) as java.util.Queue<*>
            assertTrue("Demo frames must not enter the file-writer queue", queue.isEmpty())
        }
        assertEquals(filesBefore, mediaFiles())
    }

    @Test fun reapplyingCurrentExposureKeepsPreviewFramesArriving() {
        startDemo()
        val camera = requireNotNull(vm.cameraManager.activeCamera)
        val before = requireNotNull(vm.capturePreviewFrame.value).sequence
        compose.runOnIdle { vm.setExposure(camera.currentExposureUs) }
        // The camera can still emit bytes after its callback was accidentally retired.
        // Check the rendered frames which also feed the Web preview.
        compose.waitUntil(8_000) { (vm.capturePreviewFrame.value?.sequence ?: 0L) >= before + 3 }
        assertSame(camera, vm.cameraManager.activeCamera)
    }

    @Test fun simulatedPlanetFollowsFromCameraMenuAndLocksWindowDuringRecording() {
        startDemo()
        fun openMenu() {
            compose.onNodeWithContentDescription(app.getString(R.string.camera_preview_tools)).performClick()
            compose.onNodeWithText(app.getString(R.string.planet_track_title)).performScrollTo().performClick()
        }
        openMenu()
        val follow = compose.onNodeWithText(app.getString(R.string.planet_track_soft))
        val advanced = compose.onNodeWithText(app.getString(R.string.wfc_advanced))
        val mount = compose.onNodeWithText(app.getString(R.string.planet_track_continuous))
        val interval = compose.onNodeWithTag("planet-interval-500")
        follow.assertIsOff().performClick().assertIsOn()
        compose.waitUntil(12_000) { vm.planetTracking.ui.value.crop != null }
        val framing = vm.planetTracking.ui.value
        val crop = requireNotNull(framing.crop)
        compose.onNodeWithText(app.getString(R.string.planet_track_sizes, framing.width, framing.height,
            crop.width / framing.outputBin, crop.height / framing.outputBin)).assertIsDisplayed()
        mount.assertIsOff()
        interval.assertDoesNotExist()
        evidence("planet-default")
        advanced.performScrollTo().performClick()
        interval.performScrollTo().performClick().assertIsSelected()
        assertEquals(500, vm.planetTracking.ui.value.detectionIntervalMs)
        compose.waitUntil(12_000) { vm.planetTracking.ui.value.crop != null }
        evidence("planet-advanced")
        compose.onNodeWithText(app.getString(R.string.planet_track_readout)).performScrollTo().performClick()
        compose.onNodeWithTag("capture-roi-presets-toggle").performScrollTo().performClick()
        // Bring the horizontal list into the vertical viewport before scrolling within the list.
        compose.onNodeWithTag("capture-roi-presets").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("480x480").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
        compose.onNodeWithText(app.getString(R.string.roi_apply_current)).performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(12_000) {
            val current = vm.planetTracking.ui.value
            vm.roi.value.width == 480 && current.width == 480 && current.crop != null &&
                current.detectionIntervalMs == 500
        }
        compose.onNodeWithContentDescription(app.getString(R.string.close)).performClick()
        compose.onNodeWithContentDescription(app.getString(R.string.start_recording)).performClick()
        compose.waitUntil(8_000) { vm.isRecording.value && vm.recordingFrameCount.value > 2 }
        evidence("planet-tracking")
        openMenu()
        follow.assertIsEnabled()
        mount.assertIsNotEnabled()
        advanced.performScrollTo().performClick()
        interval.performScrollTo().assertIsNotEnabled().assertIsSelected()
        assertEquals(com.indigo.mobileobservatory.planet.PlanetTrackingMode.SOFTWARE, vm.planetTracking.ui.value.mode)
        follow.performScrollTo().performClick().assertIsOff().assertIsNotEnabled()
        val fixed = vm.planetTracking.ui.value
        assertNotNull(fixed.crop)
        val count = vm.recordingFrameCount.value
        compose.waitUntil(5_000) { vm.recordingFrameCount.value > count }
        assertEquals(fixed, vm.planetTracking.ui.value)
        compose.onNodeWithText(app.getString(R.string.planet_track_done)).performClick()
        compose.onNodeWithContentDescription(app.getString(R.string.stop_recording)).performClick()
        compose.waitUntil(5_000) { !vm.isRecording.value }
    }

    @Test fun virtualCaptureKeepsTheViewportAndRightDockAcrossRotation() = checkVirtualCaptureLayout(1f)

    @Test fun imageAndBinningLabelsFitBothOrientationsAtNormalAndDoubleFont() {
        startDemo()
        pausePreviewForModalChecks()
        for (scale in listOf(1f, 2f)) {
            shell("settings put system font_scale $scale")
            compose.waitUntil(5_000) { compose.activity.resources.configuration.fontScale == scale }
            compose.runOnIdle { fontScale.value = scale }
            rotate(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
            compose.onNodeWithTag("capture-settings-open").performScrollTo().performClick()
            checkImageAndBinningOptions("capture-settings-sheet", scale, portrait = true)
            systemBack()
            rotate(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)
            checkImageAndBinningOptions("capture-parameter-panel", scale, portrait = false)
        }
    }

    private fun checkImageAndBinningOptions(panelTag: String, scale: Float, portrait: Boolean) {
        val withinPanel = hasAnyAncestor(hasTestTag(panelTag))
        fun control(text: String) = compose.onNode(hasText(text) and withinPanel)
        fun openSection(resource: Int) {
            val tab = control(app.getString(resource))
            // Reveal the tab strip vertically before scrolling the strip itself horizontally.
            tab.onParent().performScrollTo()
            tab.performScrollTo().assertIsDisplayed().performTouchInput { click() }
        }
        fun singleLineLabel(resource: Int): androidx.compose.ui.unit.DpRect {
            val label = control(app.getString(resource)).performScrollTo().assertIsDisplayed()
            val layout = mutableListOf<TextLayoutResult>()
            label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
            assertEquals(1, layout.single().lineCount)
            val result = layout.single()
            assertFalse(
                "Label clipped at scale=$scale portrait=$portrait: ${app.getString(resource)} " +
                    "size=${result.size} mp=${result.multiParagraph.width}x${result.multiParagraph.height} " +
                    "bounds=${label.getUnclippedBoundsInRoot()}",
                result.hasVisualOverflow
            )
            return label.getUnclippedBoundsInRoot()
        }
        openSection(R.string.section_image)
        val title = singleLineLabel(R.string.flip_rot)
        val rotation = vm.rotation.value
        val chips = listOf("H", "V", "${rotation}°").map { control(it).getUnclippedBoundsInRoot() }
        val panel = compose.onNodeWithTag(panelTag).getUnclippedBoundsInRoot()
        assertEquals(chips[0].top.value, chips[2].top.value, 1f)
        assertTrue(chips.zipWithNext().all { (a, b) -> a.right <= b.left })
        assertTrue(chips.first().left >= panel.left && chips.last().right <= panel.right)
        if (scale >= 2f) assertTrue("The whole group must move below the title", title.bottom <= chips.first().top)
        if (scale == 1f && portrait) assertTrue("Wide portrait sheet should fit one line",
            title.right <= chips.first().left && title.bottom > chips.first().top)
        val flip = vm.flipH.value
        control("H").performScrollTo().performClick()
        compose.waitUntil(3_000) { vm.flipH.value != flip }
        control("${rotation}°").performScrollTo().performClick()
        compose.waitUntil(3_000) { vm.rotation.value == (rotation + 90) % 360 }

        openSection(R.string.section_roi)
        val binLabel = singleLineLabel(R.string.bin_label)
        val firstBin = control("1×1").getUnclippedBoundsInRoot()
        if (scale >= 2f) assertTrue(binLabel.bottom <= firstBin.top)
        control("4×4").performScrollTo().assertIsDisplayed().assertHasClickAction()
    }

    @Test fun doubleFontVirtualCaptureKeepsTheViewportAndRightDockAcrossRotation() = checkVirtualCaptureLayout(2f)

    private fun assertComplete(node: SemanticsNodeInteraction, value: String) {
        node.assertIsDisplayed().assertTextContains(value)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single { it.layoutInput.text.text == value }
        // Compose reconstructs the semantic paragraph inside horizontalScroll with
        // Int.MAX_VALUE width. In this case didOverflowWidth compares the node against
        // infinity, not its glyphs. Check the complete rendered line against both the
        // node and its visible clip. Keep the normal overflow check for bounded text.
        val unboundedParagraph = layout.layoutInput.constraints.maxWidth == Int.MAX_VALUE &&
            layout.multiParagraph.width == Int.MAX_VALUE.toFloat()
        val lineWidth = layout.multiParagraph.getLineWidth(0)
        assertEquals(1, layout.lineCount)
        assertEquals(value.length, layout.getLineEnd(0, visibleEnd = true))
        assertTrue("Text wider than node: $value width=$lineWidth size=${layout.size}",
            lineWidth > 0 && lineWidth <= layout.size.width + 1)
        assertFalse(
            "Clipped $value: size=${layout.size} " +
                "mp=${layout.multiParagraph.width}x${layout.multiParagraph.height} " +
                "bounds=${node.getUnclippedBoundsInRoot()} constraints=${layout.layoutInput.constraints} " +
                "ellipsis=${layout.isLineEllipsized(0)}",
            layout.didOverflowHeight || (!unboundedParagraph && layout.didOverflowWidth) ||
                layout.isLineEllipsized(0)
        )
        val visible = node.fetchSemanticsNode().boundsInRoot
        assertTrue("Partially visible $value", visible.height + 1 >= layout.size.height &&
            visible.width + 1 >= layout.size.width)
    }

    private fun checkVirtualCaptureLayout(scale: Float) {
        compose.runOnIdle { fontScale.value = scale; vm.startVirtualObservation() }
        compose.waitUntil(15_000) { vm.virtualObservation.value != null && vm.previewBitmap.value != null }
        val prefix = "virtual-${(scale * 100).toInt()}"
        val shutter = compose.onNodeWithContentDescription(app.getString(R.string.capture_desc))
        val record = compose.onNodeWithContentDescription(app.getString(R.string.start_recording))
        val toggle = compose.onNodeWithContentDescription(app.getString(R.string.toggle_panel))
        val target = compose.onNodeWithTag("record-target-selector")
        fun bounds(tag: String) = compose.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        fun portrait() {
            val work = bounds("observatory-workspace-content")
            val preview = bounds("capture-preview")
            assertEquals(work.left.value, preview.left.value, 1f)
            assertEquals(work.right.value, preview.right.value, 1f)
            target.assertIsDisplayed().assertHasClickAction()
            record.assertIsDisplayed().assertHasClickAction()
        }
        fun landscape(expanded: Boolean) {
            val strip = bounds("observatory-device-strip")
            val work = bounds("observatory-workspace-content")
            val preview = bounds("capture-preview")
            val dock = bounds("landscape-capture-dock")
            val badge = bounds("virtual-banner")
            assertEquals(strip.bottom.value, preview.top.value, 1f)
            assertEquals(work.bottom.value, preview.bottom.value, 1f)
            assertEquals(work.left.value, preview.left.value, 1f)
            assertEquals(preview.right.value, dock.left.value, 1f)
            assertEquals(work.right.value, dock.right.value, 1f)
            assertEquals(work.bottom.value, dock.bottom.value, 1f)
            assertTrue(badge.left >= preview.left && badge.right <= preview.right &&
                badge.top >= preview.top && badge.bottom <= preview.bottom)
            assertTrue(shutter.assertIsDisplayed().getUnclippedBoundsInRoot().left >= dock.left)
            assertTrue(record.assertIsDisplayed().getUnclippedBoundsInRoot().left >= dock.left)
            if (expanded) {
                val panel = bounds("capture-parameter-panel")
                assertEquals(dock.left.value, panel.left.value, 1f)
                assertEquals(preview.top.value, panel.top.value, 1f)
                assertEquals(dock.top.value, panel.bottom.value, 1f)
            }
            val name = "$prefix-landscape-${if (expanded) "open" else "closed"}"
            evidence(name)
            val file = File(app.getExternalFilesDir(null), "capture-ui-evidence/$name.txt")
            val tags = listOf("observatory-device-strip", "observatory-workspace-content", "capture-preview", "virtual-banner",
                "landscape-capture-dock") + if (expanded) listOf("capture-parameter-panel") else emptyList()
            file.writeText(tags.joinToString("\n") { "$it ${bounds(it)}" } +
                "\nshutter ${shutter.getUnclippedBoundsInRoot()}\nrecord ${record.getUnclippedBoundsInRoot()}")
        }
        portrait()
        if (scale >= 2f) {
            // The 4:3 preview must keep its full width. Short screens intentionally scroll
            // the preview and quick controls together. Tall screens must show both immediately.
            val viewport = bounds("capture-viewport")
            val quick = compose.onNodeWithTag("capture-quick-controls").getUnclippedBoundsInRoot()
            val short = viewport.height < viewport.width * .75f + quick.height
            if (short) compose.onNodeWithTag("capture-exposure").performScrollTo().assertIsDisplayed()
            val value = compose.onNode(hasText("500ms") and hasAnyAncestor(hasTestTag("capture-exposure")),
                useUnmergedTree = true).assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            value.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals(1, layout.lineCount)
            assertFalse(
                "Truncated portrait exposure: size=${layout.size} " +
                    "mp=${layout.multiParagraph.width}x${layout.multiParagraph.height} " +
                    "bounds=${value.getUnclippedBoundsInRoot()} overflow=${layout.hasVisualOverflow} " +
                    "ellipsis=${layout.isLineEllipsized(0)}",
                layout.hasVisualOverflow || layout.isLineEllipsized(0)
            )
            assertTrue(value.fetchSemanticsNode().boundsInRoot.height + 1 >= layout.size.height)
            if (short) {
                compose.onNodeWithTag("capture-preview").performScrollTo()
                portrait()
            }
        }
        evidence("$prefix-portrait")
        rotate(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)
        compose.waitUntil(5000) { compose.onAllNodesWithTag("landscape-capture-dock").fetchSemanticsNodes().any {
            it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0
        } }
        landscape(true)
        if (scale >= 2f) {
            val panel = bounds("capture-parameter-panel")
            if (panel.width >= 280.dp && app.getString(R.string.section_info).length == 2) {
                val label = app.getString(R.string.section_info)
                assertComplete(compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag("capture-parameter-panel")),
                    useUnmergedTree = true), label)
            }
            val rail = bounds("observatory-nav-rail")
            if (rail.height >= 336.dp && app.getString(R.string.cockpit_tab_tools).length == 2) {
                assertTrue(bounds("workspace-TOOLS").bottom <= rail.bottom)
            }
            val exposure = compose.onNodeWithTag("exposure_input")
            assertComplete(exposure, "500ms")
            assertComplete(compose.onNodeWithText("100%", useUnmergedTree = true), "100%")
            assertTrue(exposure.getUnclippedBoundsInRoot().bottom <= panel.bottom)
            listOf(vm.captureFormat.value.name, vm.recordFormat.value.name).forEach { format ->
                assertComplete(compose.onNode(hasText(format) and hasAnyAncestor(hasTestTag("landscape-capture-dock")),
                    useUnmergedTree = true), format)
            }
            assertComplete(compose.onNodeWithTag("gain_input").performScrollTo(), "100")
            val videoFormat = compose.onNode(hasContentDescription(app.getString(R.string.capture_motion_format)) and
                hasAnyAncestor(hasTestTag("landscape-capture-dock")))
            videoFormat.performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithText("PSER").assertIsDisplayed()
            systemBack()
            compose.onNodeWithTag("record-limit").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithText(app.getString(R.string.no_limit)).assertIsDisplayed()
            systemBack()
            shutter.assertIsDisplayed().assertIsEnabled().assertHasClickAction()
            record.assertIsDisplayed().assertIsEnabled()
        }
        val expandedWidth = bounds("capture-preview").width
        toggle.performClick()
        landscape(false)
        assertTrue(bounds("capture-preview").width > expandedWidth)
        toggle.performClick()
        target.performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText(app.getString(R.string.target_library_all_deep_sky)).assertExists()
        systemBack()
        rotate(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
        compose.waitUntil(5000) { compose.onAllNodesWithTag("landscape-capture-dock").fetchSemanticsNodes().isEmpty() }
        portrait()
    }

    @Test fun rotationKeepsCameraAndExposureAndLargeTextKeepsCloseAndStopReachable() {
        startDemo()
        val camera = vm.cameraManager.activeCamera
        compose.runOnIdle { vm.setExposure(500_000f) }
        compose.waitUntil(5_000) { vm.exposureUs.value == 500_000f }
        rotate(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)
        compose.onNodeWithTag("capture-settings-open").assertIsNotDisplayed()
        val preview = compose.onNodeWithTag("capture-preview").getUnclippedBoundsInRoot()
        val viewport = compose.onNodeWithTag("capture-viewport").getUnclippedBoundsInRoot()
        val dockNode = compose.onNodeWithTag("landscape-capture-dock")
        val dock = dockNode.getUnclippedBoundsInRoot()
        val panel = compose.onNodeWithTag("capture-parameter-panel").getUnclippedBoundsInRoot()
        val badge = compose.onNodeWithTag("landscape-simulation-badge").assertIsDisplayed().getUnclippedBoundsInRoot()
        val work = compose.onNodeWithTag("observatory-workspace-content").getUnclippedBoundsInRoot()
        val strip = compose.onNodeWithTag("observatory-device-strip").getUnclippedBoundsInRoot()
        assertEquals(strip.bottom.value, preview.top.value, 1f)
        assertEquals(work.bottom.value, preview.bottom.value, 1f)
        assertEquals(viewport.top.value, preview.top.value, 0.5f)
        assertEquals(viewport.bottom.value, preview.bottom.value, 0.5f)
        assertEquals(preview.right.value, dock.left.value, 0.5f)
        assertEquals(panel.left.value, dock.left.value, 0.5f)
        assertEquals(panel.bottom.value, dock.top.value, 0.5f)
        assertEquals(viewport.bottom.value, dock.bottom.value, 0.5f)
        assertTrue(badge.top >= preview.top && badge.bottom <= preview.bottom)
        val shutter = compose.onNode(hasContentDescription(app.getString(R.string.capture_desc)) and
            hasAnyAncestor(hasTestTag("landscape-capture-dock")))
        val record = compose.onNodeWithContentDescription(app.getString(R.string.start_recording))
        val toggle = compose.onNodeWithContentDescription(app.getString(R.string.toggle_panel))
        listOf("record-frame-type", "record-target-selector", "record-limit").forEach {
            compose.onNode(hasTestTag(it) and hasAnyAncestor(hasTestTag("landscape-capture-dock"))).assertIsDisplayed()
        }
        assertTrue(shutter.assertIsDisplayed().getUnclippedBoundsInRoot().left >= dock.left)
        assertTrue(record.assertIsDisplayed().getUnclippedBoundsInRoot().left >= dock.left)
        evidence("landscape")
        toggle.performClick()
        val widerPreview = compose.onNodeWithTag("capture-preview").getUnclippedBoundsInRoot()
        val rail = dockNode.getUnclippedBoundsInRoot()
        assertTrue(widerPreview.width > preview.width)
        assertEquals(preview.height.value, widerPreview.height.value, 0.5f)
        assertEquals(strip.bottom.value, widerPreview.top.value, 1f)
        assertEquals(work.bottom.value, widerPreview.bottom.value, 1f)
        assertEquals(widerPreview.right.value, rail.left.value, 0.5f)
        assertEquals(viewport.bottom.value, rail.bottom.value, 0.5f)
        assertTrue(shutter.assertIsDisplayed().getUnclippedBoundsInRoot().left >= rail.left)
        evidence("landscape-collapsed")
        record.assertIsDisplayed().performClick()
        compose.waitUntil(8_000) { vm.isRecording.value && vm.recordingFrameCount.value > 0 }
        compose.onNodeWithContentDescription(app.getString(R.string.stop_recording)).assertIsDisplayed().performClick()
        compose.waitUntil(8_000) { !vm.isRecording.value && !vm.recordingFinalizing.value }
        toggle.performClick()
        compose.onNodeWithTag("record-frame-type").assertIsDisplayed()
        rotate(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
        compose.onNodeWithTag("capture-settings-open").assertIsDisplayed()
        assertSame(camera, vm.cameraManager.activeCamera)
        assertEquals(500_000f, vm.exposureUs.value)
        // A dialog has its own LocalDensity: change the system scale to cover its real window too.
        shell("settings put system font_scale 2.0")
        compose.waitUntil(5_000) { compose.activity.resources.configuration.fontScale >= 1.9f }
        compose.runOnIdle { fontScale.value = 2f; night.value = true }
        compose.onNodeWithContentDescription(app.getString(R.string.start_recording)).performClick()
        compose.onNodeWithTag("capture-settings-open").performScrollTo().performClick()
        compose.onNodeWithText(app.getString(R.string.stop_recording)).assertIsDisplayed()
        compose.onNodeWithContentDescription(app.getString(R.string.close)).assertIsDisplayed()
        evidence("portrait-large-text-night")
        compose.onNodeWithText(app.getString(R.string.stop_recording)).performClick()
        systemBack()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("capture-settings-sheet").fetchSemanticsNodes().isEmpty() }
        assertFalse(vm.isRecording.value)
    }

    @Test fun explicitVisitCameraFromTargetsOrRecordingReturnsToItsCaller() {
        startDemo()
        fun visitPreview() {
            compose.onNodeWithContentDescription("${app.getString(R.string.calibration_mode_main)} status")
                .performScrollTo().performClick()
            // The shared equipment panel owns the label in both languages.
            compose.onNodeWithTag("equipment-open-capture").performScrollTo()
                .assertIsDisplayed().assertIsEnabled().assertHasClickAction().performClick()
            compose.onNodeWithTag("workspace-CAPTURE").assertIsSelected()
            compose.onNodeWithTag("capture-preview").assertIsDisplayed()
        }
        compose.onNodeWithTag("record-target-selector").performClick()
        val targets = compose.onNodeWithText(app.getString(R.string.target_library_all_deep_sky))
        compose.onNodeWithTag("workspace-CAPTURE").performClick()
        targets.assertIsDisplayed()
        visitPreview()
        systemBack()
        targets.assertIsDisplayed()
        systemBack()
        compose.onNodeWithContentDescription(app.getString(R.string.start_recording)).performClick()
        compose.waitUntil(5_000) { vm.recordingFrameCount.value >= 3 }
        compose.onNodeWithTag("workspace-TOOLS").performClick()
        visitPreview()
        assertTrue(vm.isRecording.value)
        systemBack()
        compose.onNodeWithTag("workspace-TOOLS").assertIsSelected()
        assertTrue(vm.isRecording.value)
        compose.onNodeWithTag("workspace-CAPTURE").performClick()
        compose.onNodeWithContentDescription(app.getString(R.string.stop_recording)).performClick()
        compose.waitUntil(5_000) { !vm.isRecording.value }
    }

    @Test fun formatAndLimitMenusReturnToCaptureWithSystemBack() {
        startDemo()
        val photoFormat = vm.captureFormat.value.name
        val videoFormat = vm.recordFormat.value.name
        listOf(
            Triple(R.string.capture_photo_label, photoFormat, if (photoFormat == "FITS") "JPG" else "FITS"),
            Triple(R.string.capture_video_label, videoFormat, if (videoFormat == "PSER") "SER" else "PSER")
        ).forEach { (label, format, option) ->
            val popupOption = hasText(option) and hasAnyAncestor(androidx.compose.ui.test.isPopup())
            compose.onNode(hasText(app.getString(label)) and hasText(format)).performClick()
            compose.onNode(popupOption).assertIsDisplayed()
            systemBack()
            compose.waitUntil(3_000) { compose.onAllNodes(popupOption).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("workspace-CAPTURE").assertIsSelected()
        }
        compose.onNodeWithText(app.getString(R.string.limit_label)).performClick()
        compose.onNodeWithText(app.getString(R.string.no_limit)).assertIsDisplayed()
        systemBack()
        compose.waitUntil(3_000) { compose.onAllNodesWithText(app.getString(R.string.no_limit)).fetchSemanticsNodes().isEmpty() }
        assertFalse(compose.activity.isFinishing)
    }

    @Test fun recordSettingsFitWithoutSwipingWithLongValuesAndLargeText() {
        startDemo()
        val settings = compose.onNodeWithTag("record-settings")
        val controls = listOf(
            compose.onNodeWithTag("record-frame-type"),
            compose.onNodeWithTag("record-target-selector"),
            compose.onNodeWithText(app.getString(R.string.capture_photo_label)),
            compose.onNodeWithText(app.getString(R.string.capture_video_label)),
            compose.onNodeWithTag("record-limit")
        )
        val horizontalScroll = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        fun bounds() = controls.map { control ->
            control.assertIsDisplayed().assertHasClickAction()
            control.assert(!hasAnyAncestor(horizontalScroll))
            val area = settings.getUnclippedBoundsInRoot()
            control.getUnclippedBoundsInRoot().also {
                assertTrue("Setting outside the bar: $it in $area", it.left >= area.left && it.right <= area.right)
                assertTrue("Small touch target: $it", it.width >= 47.5.dp && it.height >= 47.5.dp)
            }
        }
        val normal = bounds()
        assertEquals(1, normal.map { it.top }.distinct().size)
        normal.zipWithNext().forEach { (a, b) -> assertTrue(a.right <= b.left) }
        compose.runOnIdle {
            vm.setTargetName("NGC 869 · Double Cluster in Perseus")
            vm.setRecordLimit(RecordLimit(RecordLimitType.FRAMES, 2_000_000_000))
        }
        val longValues = bounds()
        longValues.zipWithNext().forEach { (a, b) -> assertTrue(a.right <= b.left || a.bottom <= b.top) }
        controls.last().assertTextContains("2000000000f")
        compose.runOnIdle { fontScale.value = 2f }
        val large = bounds()
        assertTrue("Large text needs a second row", large[2].top >= large[0].bottom)
        controls.last().performClick()
        compose.onNodeWithText(app.getString(R.string.no_limit)).assertIsDisplayed().performClick()
        controls.last().assertTextContains("∞")
        compose.onNodeWithContentDescription(app.getString(R.string.start_recording)).assertIsDisplayed()
    }

    @Test fun simulatorLimitsAndExitCleanUpAndNoDuplicateNightToggleAppears() {
        startDemo()
        assertFalse(vm.cameraManager.openSimulatedCamera("Another demo"))
        assertFalse(vm.guideCameraManager.openSimulatedCamera("Guide demo"))
        compose.runOnIdle { vm.setRecordLimit(RecordLimit(RecordLimitType.FRAMES, 4)); vm.startRecording() }
        compose.waitUntil(5_000) { !vm.isRecording.value }
        assertTrue(vm.recordingFrameCount.value >= 4)
        compose.runOnIdle { vm.setRecordLimit(RecordLimit(RecordLimitType.TIME, 1)); vm.startRecording() }
        compose.waitUntil(5_000) { !vm.isRecording.value }
        assertTrue(vm.recordingDurationMs.value >= 1_000)
        compose.onNodeWithContentDescription(app.getString(R.string.camera_preview_tools)).performClick()
        compose.onNodeWithText(app.getString(R.string.red_night_mode)).assertDoesNotExist()
        systemBack()
        compose.waitUntil(3_000) { compose.onAllNodesWithText(app.getString(R.string.sim_camera_stop)).fetchSemanticsNodes().size == 1 }
        compose.runOnIdle { vm.setRecordLimit(RecordLimit(RecordLimitType.NONE, 0)); vm.startRecording() }
        val camera = vm.cameraManager.activeCamera as SimulatedCamera
        compose.onNodeWithText(app.getString(R.string.sim_camera_stop)).performClick()
        compose.waitUntil(5_000) { vm.connectionState.value is ConnectionState.Disconnected && !vm.isRecording.value }
        assertFalse(camera.isOpen.value)
        assertNull(vm.previewBitmap.value)
        compose.onNodeWithText(app.getString(R.string.sim_camera_start)).assertIsDisplayed()
    }

    @Test fun irisUsesOnlyTheExistingStatusBarWithoutResizingTheCameraPreview() {
        val assistant = com.indigo.mobileobservatory.assistant.IrisConfigStore.get(app)
        org.junit.Assume.assumeTrue(!assistant.enabled.value && assistant.load() == null)
        startDemo()
        try {
            for ((orientation, configuration) in listOf(
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to Configuration.ORIENTATION_PORTRAIT,
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to Configuration.ORIENTATION_LANDSCAPE
            )) {
                rotate(orientation, configuration)
                val preview = compose.onNodeWithTag("capture-preview")
                val original = preview.getUnclippedBoundsInRoot()
                compose.onNodeWithTag("iris-launcher").assertDoesNotExist()
                assistant.enable(com.indigo.mobileobservatory.assistant.IrisConfig(model = "test-chat", key = "test-only"), rememberKey = false)
                compose.waitUntil(5_000) { compose.onAllNodesWithTag("iris-launcher").fetchSemanticsNodes().size == 1 }
                compose.onNodeWithTag("iris-launcher").assertIsDisplayed()
                assertEquals(original, preview.getUnclippedBoundsInRoot())
                compose.onNodeWithTag("iris-launcher").performClick()
                compose.onNodeWithTag("iris-panel").assertIsDisplayed()
                assertEquals(original, preview.getUnclippedBoundsInRoot())
                evidence("iris-panel-$configuration")
                compose.onNodeWithContentDescription(app.getString(R.string.iris_close)).performClick()
                assistant.disable()
                compose.waitUntil(5_000) { compose.onAllNodesWithTag("iris-launcher").fetchSemanticsNodes().isEmpty() }
                compose.onNodeWithTag("iris-launcher").assertDoesNotExist()
                assertEquals(original, preview.getUnclippedBoundsInRoot())
            }
        } finally {
            assistant.disable()
        }
    }
    // Inject touch at the laid-out screen coordinates. Semantics clicks can
    // activate an invisible button underneath a full-screen inspection layer.
    private fun SemanticsNodeInteraction.tapCenter() =
        assertIsDisplayed().assertIsEnabled().performTouchInput { click(center) }

    private fun openLiveInspection() {
        compose.onNodeWithContentDescription(app.getString(R.string.camera_preview_tools)).tapCenter()
        compose.onNodeWithTag("preview-inspect-stars").performScrollTo().tapCenter()
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("star-pixels").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("star-pixels").assertIsDisplayed()
    }

    @Test fun narrowDoubleFontInspectorKeepsTheLiveFieldTouchableWithoutResizingThePreview() {
        startDemo()
        compose.runOnIdle { narrow.value = true; fontScale.value = 2f }
        val preview = compose.onNodeWithTag("capture-preview")
        val before = preview.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val warning = compose.onNodeWithText(app.getString(R.string.sim_camera_badge)).assertIsDisplayed()
        val exit = compose.onNodeWithContentDescription(app.getString(R.string.sim_camera_stop))
        val exitBounds = exit.assertIsDisplayed().assertIsEnabled().fetchSemanticsNode().boundsInRoot
        assertFalse(warning.fetchSemanticsNode().boundsInRoot.overlaps(exitBounds))
        assertFalse(exitBounds.overlaps(before))
        openLiveInspection()
        assertEquals(before, preview.fetchSemanticsNode().boundsInRoot)
        val pixels = compose.onNodeWithTag("star-pixels")
        val field = pixels.fetchSemanticsNode().boundsInRoot
        assertTrue("Field too small: $field in $before", minOf(field.width, field.height) >= before.width * 0.25f)
        val fullSize = pixels.fetchSemanticsNode().size
        assertTrue("Grid clipped: $field of $fullSize", field.height + 1 >= fullSize.height && field.width + 1 >= fullSize.width)
        for (tag in listOf("capture-histogram", "capture-preview-pause", "star-back", "star-refresh")) {
            val bounds = compose.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertFalse("$tag overlaps field", bounds.overlaps(field))
        }
        evidence("star-320x568-double")
        pixels.tapCenter()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("star-tile-next").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("star-back").tapCenter()
        compose.onNodeWithTag("star-back").tapCenter()
        compose.onNodeWithTag("star-inspection").assertDoesNotExist()
        assertEquals(before, preview.fetchSemanticsNode().boundsInRoot)
        exit.tapCenter()
        compose.waitUntil(5_000) { vm.connectionState.value is ConnectionState.Disconnected }
    }

    @Test fun liveInspectionKeepsManualPressAndReleaseOnTheVirtualMount() {
        compose.runOnIdle {
            check(!vm.remoteClient.state.value.isRemoteActive)
            vm.startVirtualObservation()
        }
        compose.waitUntil(20_000) { vm.virtualObservation.value != null && vm.previewBitmap.value != null }
        val session = requireNotNull(vm.virtualObservation.value)
        fun requireVirtualSession() {
            check(!vm.remoteClient.state.value.isRemoteActive && vm.virtualObservation.value === session &&
                vm.cameraManager.activeCamera === session.primary)
        }
        compose.runOnIdle {
            requireVirtualSession()
            vm.setMountAccessMode(MountAccessMode.READ_WRITE)
        }
        val pad = compose.onNodeWithTag("capture-mount-pad")
        val before = pad.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        openLiveInspection()
        val pixels = compose.onNodeWithTag("star-pixels").fetchSemanticsNode().boundsInRoot
        assertFalse(pixels.overlaps(pad.fetchSemanticsNode().boundsInRoot))
        assertEquals(before, pad.fetchSemanticsNode().boundsInRoot)
        val west = compose.onNodeWithTag("capture-mount-west").assertIsDisplayed().assertIsEnabled()
        requireVirtualSession()
        west.performTouchInput { down(center) }
        try {
            compose.waitUntil(5_000) { vm.mountMotionState.value.manualDirection == MountDirection.WEST }
        } finally {
            west.performTouchInput { up() }
        }
        compose.waitUntil(5_000) { !vm.mountMotionState.value.isActive && !vm.mountBusy.value }

        // Manual motion ends on release. The independent global STOP must still
        // handle automatic motion above the same pinned image.
        compose.runOnIdle {
            requireVirtualSession()
            session.solveLatencyMs = 60_000L
            val position = requireNotNull(vm.mountCoordinates.value)
            assertTrue(vm.startPrecisionGoto("Virtual inspection", position.raHours, position.decDeg, "JNOW"))
        }
        try {
            compose.waitUntil(5_000) { vm.mountMotionState.value.showsGlobalStop }
            west.assertIsNotEnabled()
            compose.onNodeWithText("STOP").tapCenter()
            compose.waitUntil(10_000) { !vm.mountMotionState.value.isActive && !vm.mountBusy.value }
        } finally {
            if (vm.mountMotionState.value.isActive) compose.runOnIdle {
                requireVirtualSession()
                vm.stopMountMotion()
            }
        }
        compose.onNodeWithTag("star-pixels").assertIsDisplayed()
        compose.onNodeWithTag("star-back").tapCenter()
        compose.onNodeWithTag("star-inspection").assertDoesNotExist()
        assertEquals(before, pad.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun inspectingTheLiveStreamKeepsTheExactPreviewBoundsAndExistingProducer() {
        startDemo()
        val camera = vm.cameraManager.activeCamera as SimulatedCamera
        val originals = mediaFiles()
        if (InstrumentationRegistry.getArguments().getString("starPreviewPerf") == "true") {
            profileInspection(camera)
        }
        for ((orientation, configuration) in listOf(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to Configuration.ORIENTATION_PORTRAIT,
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to Configuration.ORIENTATION_LANDSCAPE
        )) {
            rotate(orientation, configuration)
            compose.runOnIdle {
                night.value = configuration == Configuration.ORIENTATION_LANDSCAPE
                fontScale.value = if (night.value) 2f else 1f
            }
            val preview = compose.onNodeWithTag("capture-preview")
            val initial = preview.fetchSemanticsNode().boundsInRoot
            val exposure = vm.exposureUs.value
            val frame = camera.framesEmitted
            val pause = compose.onNodeWithTag("capture-preview-pause")
            val shutter = compose.onNodeWithTag("record-capture")
            val record = compose.onNodeWithContentDescription(app.getString(R.string.start_recording))
            val tools = compose.onNodeWithContentDescription(app.getString(R.string.camera_preview_tools))
            val anchors = listOf(preview, pause, tools, shutter, record)
            fun bounds() = anchors.map { it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
            val baseline = bounds()
            compose.onNodeWithTag("preview-inspect-stars").assertDoesNotExist()
            openLiveInspection()
            val inspection = compose.onNodeWithTag("star-inspection")
            assertEquals(initial, inspection.fetchSemanticsNode().boundsInRoot)
            assertEquals(baseline, bounds())
            val pixels = compose.onNodeWithTag("star-pixels")
            val imageBounds = pixels.fetchSemanticsNode().boundsInRoot
            val title = compose.onNodeWithTag("star-frame-label").assertIsDisplayed().fetchSemanticsNode()
            val label = title.config[SemanticsProperties.Text].single().text
            assertComplete(compose.onNodeWithTag("star-frame-label"), label)
            val scope = compose.onNodeWithTag("star-frame-scope")
            assertComplete(scope, scope.fetchSemanticsNode().config[SemanticsProperties.Text].single().text)
            for (mode in listOf("MOSAIC", "ORIGINAL")) {
                val chip = compose.onNodeWithTag("star-mode-$mode")
                val visible = chip.assertIsDisplayed().fetchSemanticsNode()
                assertTrue("Clipped $mode", visible.boundsInRoot.width + 1 >= visible.size.width)
            }
            assertTrue("Missing frame number or timestamp: $label", Regex("""#\d+ · \d\d:\d\d:\d\d""").matches(label))
            val histogram = compose.onNodeWithTag("capture-histogram").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertFalse(imageBounds.overlaps(histogram))
            assertFalse(title.boundsInRoot.overlaps(pause.fetchSemanticsNode().boundsInRoot))
            assertFalse(title.boundsInRoot.overlaps(tools.fetchSemanticsNode().boundsInRoot))
            compose.waitUntil(10_000) { camera.framesEmitted > frame + 2 }
            evidence("star-field-$configuration")
            // A tile tap must reach the pinned field. Back leaves that tile before leaving inspection.
            pixels.tapCenter()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("star-tile-next").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("star-back").tapCenter()
            compose.onNodeWithTag("star-mode-MOSAIC").assertExists()
            pause.tapCenter()
            compose.waitUntil(5_000) { vm.previewPaused.value }
            tools.tapCenter()
            compose.onNodeWithText(app.getString(R.string.toggle_overlay)).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("preview-inspect-stars").assertDoesNotExist()
            systemBack()
            inspection.assertIsDisplayed()
            pause.tapCenter()
            compose.waitUntil(5_000) { !vm.previewPaused.value && camera.isCapturing.value }
            // Collect before injecting the shutter tap because the shell consumes the status as a toast.
            runBlocking {
                val captured = async(Dispatchers.Unconfined) {
                    vm.statusMessage.first { it == app.getString(R.string.sim_camera_capture_done) }
                }
                shutter.tapCenter()
                withTimeout(5_000) { captured.await() }
            }
            record.tapCenter()
            compose.waitUntil(8_000) { vm.isRecording.value && vm.recordingFrameCount.value >= 2 }
            compose.onNodeWithTag("star-stop-recording").assertDoesNotExist()
            compose.onNodeWithContentDescription(app.getString(R.string.stop_recording)).tapCenter()
            compose.waitUntil(5_000) { !vm.isRecording.value }
            compose.onNodeWithTag("star-frame-label").assertTextEquals(label)
            val scale = compose.onNodeWithTag("star-native-scale").performScrollTo()
            assertFalse(scale.fetchSemanticsNode().boundsInRoot.overlaps(pixels.fetchSemanticsNode().boundsInRoot))
            scale.tapCenter()
            compose.onNode(hasText("100%") and hasAnyAncestor(hasTestTag("star-inspection")))
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("star-mode-ORIGINAL").performScrollTo().tapCenter()
            compose.onNodeWithTag("star-mode-ORIGINAL").assertIsSelected()
            compose.waitUntil(8_000) {
                compose.onAllNodesWithTag("star-pixels").fetchSemanticsNodes().isNotEmpty()
            }
            if (night.value) compose.onNodeWithTag("star-back").tapCenter() else systemBack()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("star-inspection").fetchSemanticsNodes().isEmpty()
            }
            assertEquals(baseline, bounds())
            assertSame(camera, vm.cameraManager.activeCamera)
            assertEquals(exposure, vm.exposureUs.value)
            assertEquals(originals, mediaFiles())
        }
    }

    /** Opt-in quiet-device replay. No production sampling, extra UI or unconditional CI delay. */
    private fun profileInspection(camera: SimulatedCamera) {
        val file = File(app.getExternalFilesDir(null), "capture-ui-evidence/inspection-performance.csv")
        file.parentFile?.mkdirs()
        file.writeText("phase,round,nanos,emitted,received,rendered,dropped,render_fps,total_avg_ms,native,heap,gc\n")
        fun sample(phase: String, round: Int) {
            val stats = vm.previewPerformance.value
            file.appendText(listOf(phase, round, System.nanoTime(), camera.framesEmitted, stats.receivedFrames,
                stats.renderedFrames, stats.droppedFrames, stats.renderedFps, stats.averageProcessingMs,
                stats.nativeHeapBytes, stats.javaHeapBytes, stats.gcCount).joinToString(",") + "\n")
        }
        fun period(phase: String, round: Int) {
            // Wait for two fresh stats samples to exclude the transition and first decode.
            var previous = vm.previewPerformance.value.renderedFrames
            repeat(8) {
                compose.waitUntil(5_000) { vm.previewPerformance.value.renderedFrames > previous }
                previous = vm.previewPerformance.value.renderedFrames
                if (it >= 1) sample(phase, round)
            }
        }
        repeat(3) { round ->
            period("closed", round)
            compose.onNodeWithContentDescription(app.getString(R.string.camera_preview_tools)).performClick()
            compose.onNodeWithTag("preview-inspect-stars").performScrollTo().performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("star-pixels").fetchSemanticsNodes().isNotEmpty() }
            period("open", round)
            compose.onNodeWithTag("star-back").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("star-inspection").fetchSemanticsNodes().isEmpty() }
        }
        val before = camera.framesEmitted
        com.indigo.mobileobservatory.quality.profileSavedInspection(vm, app, file.parentFile!!) { round ->
            sample("switch", round)
        }
        assertSame(camera, vm.cameraManager.activeCamera)
        assertTrue(camera.framesEmitted > before)
        period("restored", 0)
    }

    private fun startDemo() {
        compose.onNodeWithText(app.getString(R.string.sim_camera_start)).performClick()
        compose.waitUntil(10_000) { vm.previewBitmap.value != null && (vm.cameraManager.activeCamera as? SimulatedCamera)?.framesEmitted?.let { it >= 4 } == true }
        compose.onNodeWithText(app.getString(R.string.sim_camera_badge)).assertIsDisplayed()
    }

    /**
     * The default Compose test dispatcher is unconfined. Stop the simulated
     * camera producer before modal sheet checks so a background preview frame
     * cannot run the recomposer and create a Dialog off the main thread.
     */
    private fun pausePreviewForModalChecks() {
        if (!vm.previewPaused.value) {
            compose.runOnIdle { vm.togglePreviewPause() }
        }
        compose.waitUntil(5_000) { vm.previewPaused.value }
        compose.waitUntil(5_000) {
            (vm.cameraManager.activeCamera as? SimulatedCamera)?.isCapturing?.value == false
        }
        var stableSequence = vm.capturePreviewFrame.value?.sequence ?: -1L
        var stableSinceNanos = System.nanoTime()
        compose.waitUntil(5_000) {
            val sequence = vm.capturePreviewFrame.value?.sequence ?: -1L
            if (sequence != stableSequence) {
                stableSequence = sequence
                stableSinceNanos = System.nanoTime()
            }
            System.nanoTime() - stableSinceNanos >= 100_000_000L
        }
    }

    private fun rotate(request: Int, expected: Int) {
        compose.runOnIdle { compose.activity.requestedOrientation = request }
        compose.waitUntil(5_000) { compose.activity.resources.configuration.orientation == expected }
        compose.waitForIdle()
    }

    private fun systemBack() {
        // Sheets and menus own a dialog window; exercise platform Back through that window.
        compose.waitForIdle()
        instrumentation.waitForIdleSync()
        shell("input keyevent 4")
        compose.waitForIdle()
    }

    private fun shell(command: String) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
    }

    private fun mediaFiles() = listOf("captures", "recordings").flatMap { dir ->
        app.getExternalFilesDir(dir)?.walkTopDown()?.filter { it.isFile }?.map { it.absolutePath to it.length() }?.toList().orEmpty()
    }.toSet()

    private fun evidence(name: String) {
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        val file = File(app.getExternalFilesDir(null), "capture-ui-evidence/$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
