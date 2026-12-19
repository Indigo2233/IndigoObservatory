package com.indigo.mobileobservatory.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.ui.model.*
import com.indigo.mobileobservatory.ui.screens.ObservatoryCaptureScreen
import com.indigo.mobileobservatory.ui.theme.MobileObservatoryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise the controller page with a fake action sink. No transport or physical camera is involved. */
@RunWith(AndroidJUnit4::class)
class SharedCapturePanelInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<WorkflowTestActivity>()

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
}
