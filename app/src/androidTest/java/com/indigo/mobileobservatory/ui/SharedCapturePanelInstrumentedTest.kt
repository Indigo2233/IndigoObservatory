package com.indigo.mobileobservatory.ui

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.ui.model.*
import com.indigo.mobileobservatory.ui.screens.ObservatoryCaptureScreen
import com.indigo.mobileobservatory.ui.theme.MobileObservatoryTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise the controller page with a fake action sink. No transport or physical camera is involved. */
@RunWith(AndroidJUnit4::class)
class SharedCapturePanelInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<WorkflowTestActivity>()

    @Test fun portraitRoiEvidenceKeepsFullPreviewAboveSharedControlPanel() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val frame = demoPreviewBitmap(target).asImageBitmap()
        val fullFrame = ObservatoryRoiUi(
            width = 3840, height = 2160,
            minWidth = 8, minHeight = 8, widthStep = 8, heightStep = 8,
            offsetXStep = 4, offsetYStep = 4
        )
        val session = ObservatorySessionUi(
            phase = ObservatorySessionPhase.CONNECTED,
            role = ObservatoryRole.CONTROL,
            control = ObservatoryControlUi(role = ObservatoryRole.CONTROL, isController = true),
            camera = ObservatoryCameraUi(
                name = "ASI585MC", connected = true, supportsRoi = true, supportsBinning = true,
                sensorWidth = 3840, sensorHeight = 2160, imagingWidth = 3840, imagingHeight = 2160,
                roi = fullFrame, pixelFormat = "MONO16", supportedPixelFormats = listOf("MONO16"),
                exposureUs = 1_000_000f, gain = 120f, fps = 9.5f, autoExposureMode = "OFF"
            )
        )
        compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        compose.setContent {
            MobileObservatoryTheme {
                Surface(Modifier.fillMaxSize()) {
                    ObservatoryCaptureScreen(
                        state = session,
                        actions = ObservatoryActions(),
                        portrait = true,
                        previewImage = frame,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        compose.waitForIdle()
        evidence("demo-app-portrait-capture")

        compose.onNodeWithTag("capture-settings-open").performClick()
        compose.onNodeWithTag("capture-settings-sheet").assertIsDisplayed()
        evidence("demo-app-portrait-settings")
        compose.onNodeWithTag("capture-panel-tab-ROI").performScrollTo().performClick()
        compose.onNodeWithTag("capture-roi-manual-toggle").assertIsDisplayed()
        evidence("demo-app-portrait-roi-collapsed")

        compose.onNodeWithTag("capture-roi-manual-toggle").performClick()
        compose.onNodeWithTag("capture-roi-presets-toggle").assertIsDisplayed()
        evidence("demo-app-portrait-roi-manual")

        compose.onNodeWithTag("capture-roi-presets-toggle").performClick()
        compose.onNodeWithTag("capture-roi-presets").assertIsDisplayed()
        evidence("demo-app-portrait-roi-presets")

        compose.onNodeWithText("2560x1440").performScrollTo().performClick()
        compose.waitForIdle()
        evidence("demo-app-portrait-roi-selected")

        val preview = compose.onNodeWithTag("capture-preview").fetchSemanticsNode().boundsInRoot
        val panel = compose.onNodeWithTag("capture-parameter-panel").fetchSemanticsNode().boundsInRoot
        assertTrue("Android portrait preview must stay visible", preview.height > 0f)
        assertTrue("Android settings panel must not cover the preview", preview.bottom <= panel.top + 1f)
    }

    @Test fun portraitRoiIsALocalDraftAndCannotSurviveControlLoss() {
        val fullFrame = ObservatoryRoiUi(width = 1024, height = 768)
        val session = mutableStateOf(ObservatorySessionUi(
            phase = ObservatorySessionPhase.CONNECTED,
            role = ObservatoryRole.CONTROL,
            control = ObservatoryControlUi(role = ObservatoryRole.CONTROL, isController = true),
            camera = ObservatoryCameraUi(
                name = "Test", connected = true, supportsRoi = true,
                imagingWidth = 1024, imagingHeight = 768, roi = fullFrame, exposureUs = 500_000f
            )
        ))
        val writes = mutableListOf<ObservatoryRoiUi>()
        val actions = ObservatoryActions(capture = object : ObservatoryCaptureActions {
            override fun setRoi(roi: ObservatoryRoiUi) { writes += roi }
        })
        compose.setContent {
            MobileObservatoryTheme(redNightMode = false) {
                ObservatoryCaptureScreen(state = session.value, actions = actions, portrait = true)
            }
        }
        val apply = compose.onNodeWithText(compose.activity.getString(R.string.roi_apply_current))
        val preset = compose.onNodeWithText("480x480")
        compose.onNodeWithTag("capture-settings-open").performScrollTo().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.section_roi)).performScrollTo().performClick()
        compose.onNodeWithTag("capture-roi-manual-toggle").assertIsDisplayed()
        preset.assertDoesNotExist()
        compose.onNodeWithTag("capture-roi-manual-toggle").performClick()
        compose.onNodeWithTag("capture-roi-presets-toggle").performClick()
        val preview = compose.onNodeWithTag("capture-preview").fetchSemanticsNode().boundsInRoot
        val panel = compose.onNodeWithTag("capture-parameter-panel").fetchSemanticsNode().boundsInRoot
        assertTrue("Remote portrait preview must stay visible", preview.height > 0f)
        assertTrue("Remote portrait settings must not cover the preview", preview.bottom <= panel.top + 1f)
        apply.assertIsNotEnabled()
        preset.performScrollTo().performClick()
        apply.performScrollTo().assertIsEnabled()
        compose.runOnIdle {
            assertTrue(writes.isEmpty())
            session.value = session.value.copy(phase = ObservatorySessionPhase.RECONNECTING)
        }
        preset.assertIsNotEnabled()
        apply.assertIsNotEnabled()
        compose.onNodeWithTag("record-toggle").assertIsNotEnabled()
        compose.runOnIdle { session.value = session.value.copy(phase = ObservatorySessionPhase.CONNECTED) }
        apply.assertIsNotEnabled()
        preset.performScrollTo().assertIsEnabled().performClick()
        apply.performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(listOf(fullFrame.copy(x = 272, y = 144, width = 480, height = 480)), writes)
        }
    }

    private fun demoPreviewBitmap(context: Context): Bitmap {
        val external = context.getExternalFilesDir(null)
        val preferred = listOfNotNull(
            File(context.filesDir, "mock-frame.jpg"),
            external?.let { File(it, "mock-frame.jpg") }
        ).firstOrNull(File::isFile)
        if (preferred != null) BitmapFactory.decodeFile(preferred.absolutePath)?.let { return it }
        return Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(5, 17, 31))
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(127, 211, 255)
                style = Paint.Style.FILL
            }
            val stars = listOf(
                72f to 92f, 126f to 74f, 178f to 104f, 241f to 72f, 304f to 110f,
                371f to 68f, 438f to 102f, 506f to 76f, 575f to 118f,
                118f to 366f, 228f to 326f, 342f to 370f, 470f to 318f, 558f to 354f
            )
            stars.forEachIndexed { index, (x, y) ->
                canvas.drawCircle(x, y, 15f + (index % 3) * 5f, paint)
            }
        }
    }

    private fun evidence(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.filesDir, "capture-portrait-demo/$name.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
