package com.indigo.mobileobservatory.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.camera.GainPreset
import com.indigo.mobileobservatory.ui.components.ExposureSlider
import com.indigo.mobileobservatory.ui.components.GainControl
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CameraParameterReadbackTest {
    @get:Rule val compose = createComposeRule()

    // Recording requests without echoing them back simulates an adapter refusing a write.
    private val writes = mutableListOf<Float>()

    private fun sliderPosition(tag: String): Float =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

    @Test fun exposureTextSurvivesIncomingReadbackAndRevertsAfterRejectedWrite() {
        val readback = mutableFloatStateOf(500_000f)
        compose.setContent {
            MaterialTheme {
                ExposureSlider(readback.floatValue, onExposureChange = { writes += it })
            }
        }
        val input = compose.onNodeWithTag("exposure_input")
        input.performTextReplacement("250ms")
        compose.runOnIdle { readback.floatValue = 450_000f }
        input.assertTextContains("250ms").performImeAction()
        input.assertTextContains("450ms")
        assertEquals(listOf(250_000f), writes)

        compose.runOnIdle { readback.floatValue = 245_000f }
        input.assertTextContains("245ms").performTextReplacement("245000us")
        input.performImeAction()
        input.assertTextContains("245ms")
        assertEquals(listOf(250_000f), writes)
    }

    @Test fun gainTextSurvivesIncomingReadbackAndRevertsAfterRejectedWrite() {
        val readback = mutableFloatStateOf(100f)
        val busy = mutableStateOf(false)
        val capability = GainCapability(min = 0f, max = 200f, defaultValue = 100f)
        compose.setContent {
            MaterialTheme {
                GainControl(capability, readback.floatValue, { writes += it }, writeInProgress = busy.value)
            }
        }
        val input = compose.onNodeWithTag("gain_input")
        input.performTextReplacement("182")
        compose.runOnIdle { readback.floatValue = 120f }
        input.assertTextContains("182").performImeAction()
        input.assertTextContains("120")
        compose.runOnIdle { busy.value = true }
        input.assertIsNotEnabled().assertTextContains("120")
        compose.runOnIdle { readback.floatValue = 181f; busy.value = false }
        input.assertIsEnabled().assertTextContains("181").performTextReplacement("181.0")
        input.performImeAction()
        input.assertTextContains("181")
        assertEquals(listOf(182f), writes)
    }

    @Test fun rejectedExposureSliderAndPresetRestoreCameraValue() {
        compose.setContent {
            MaterialTheme {
                ExposureSlider(10_000f, minUs = 1_000f, maxUs = 100_000f, onExposureChange = { writes += it })
            }
        }
        val slider = compose.onNodeWithTag("exposure_slider")
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.onNodeWithTag("exposure_input").assertTextContains("10ms")
        assertEquals(0.5f, sliderPosition("exposure_slider"), 0.0001f)
        compose.onNode(hasText("10ms") and isSelected()).performClick()
        compose.onNodeWithText("100ms").performClick()
        compose.onNodeWithTag("exposure_input").assertTextContains("10ms")
        assertEquals(listOf(1_000f, 100_000f), writes)
    }

    @Test fun rejectedGainSliderAndPresetRestoreCameraValue() {
        val capability = GainCapability(min = 0f, max = 200f, defaultValue = 100f,
            presets = listOf(GainPreset(100f, "Base"), GainPreset(155f, "High")))
        compose.setContent {
            MaterialTheme {
                GainControl(capability, 100f, { writes += it })
            }
        }
        val slider = compose.onNodeWithTag("gain_slider")
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        compose.onNodeWithTag("gain_input").assertTextContains("100")
        assertEquals(0.5f, sliderPosition("gain_slider"), 0.0001f)
        compose.onNodeWithText("Base 100").assertIsSelected().performClick()
        compose.onNodeWithText("High 155").performClick()
        compose.onNodeWithText("Base 100").assertIsSelected()
        compose.onNodeWithTag("gain_input").assertTextContains("100")
        assertEquals(listOf(200f, 155f), writes)
    }
}
