package com.indigo.mobileobservatory.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.quality.FocusFieldScan
import com.indigo.mobileobservatory.quality.FocusFieldSource
import com.indigo.mobileobservatory.quality.LocalFocusField
import com.indigo.mobileobservatory.ui.model.*
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FocusFieldInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    internal class Source : FocusFieldSource {
        override val key = "controller-1"
        var version by mutableStateOf(1L)
        override val revision get() = version
        private var armed by mutableStateOf(false)
        override val recording get() = armed
        val toggles = mutableListOf<Boolean>()
        var loads = 0
        val reads = mutableListOf<String>()
        var stale = false

        override fun setRecording(enabled: Boolean) {
            toggles += enabled
            armed = enabled
        }

        override suspend fun scans(): List<FocusFieldScan> {
            loads++
            return listOf(
                FocusFieldScan("new", "00:12", filter = "R"),
                FocusFieldScan("old", "23:51", filter = "L", reason = "cancelled")
            )
        }

        override suspend fun report(scanId: String): String {
            reads += scanId
            val rows = listOf(0, 2, 4, 6, 8).joinToString(",") { index ->
                if (index == 4 && scanId == "old") {
                    """{"index":4,"valid":false,"reason":"star_mismatch"}"""
                } else """{"index":$index,"valid":true,"bestPosition":1025,"uncertainty":2.5}"""
            }
            val id = if (stale) "other" else scanId
            return """{
                "scanId":"$id","direction":"outward","version":1,"status":"valid","fullField":true,"validated":true,
                "positions":7,"sampleCount":7,"regions":[$rows],
                "plane":{"unit":"steps","diagonal":0,"diagonalSigma":1,"leftRight":30,"leftRightSigma":3,
                         "topBottom":-19,"topBottomSigma":3,"cornerCenter":2,"cornerCenterSigma":3},
                "repeatability":{"status":"different","count":2}
            }"""
        }
    }

    private val source = Source()
    private var provider by mutableStateOf<FocusFieldSource?>(source)
    private var session by mutableStateOf(ObservatorySessionUi(
        phase = ObservatorySessionPhase.CONNECTED,
        role = ObservatoryRole.CONTROL,
        camera = ObservatoryCameraUi(connected = true),
        equipment = ObservatoryEquipmentUi(focuser = ObservatoryFocuserUi(connected = true))
    ))
    private val starts = mutableListOf<Boolean>()
    private var stops = 0

    private fun show() {
        val actions = ObservatoryActions(equipment = object : ObservatoryEquipmentActions {
            override fun startAutofocus(
                exposureSeconds: Double, stepSize: Int, offsetSteps: Int, framesPerPosition: Int
            ) { starts += source.recording }
            override fun stopAutofocus() { stops++ }
            override fun moveFocuserAbsolute(position: Int) = error("Unexpected focuser motion")
            override fun moveFocuserRelative(steps: Int) = error("Unexpected focuser motion")
        })
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalFocusField provides provider) {
                    ObservatoryEquipmentScreen(
                        state = session, actions = actions, initialDeviceKey = "focuser",
                        modifier = Modifier.size(360.dp, 540.dp).verticalScroll(rememberScrollState())
                    )
                }
            }
        }
    }

    private fun waitFor(tag: String) {
        compose.waitUntil(5000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun explicitConfirmationArmsOnlyTheExistingStartAndDoesNotCoverStop() {
        show()
        val record = compose.onNodeWithTag("focus-field-record")
        record.performScrollTo().assertIsOff().performClick()
        compose.onNodeWithTag("focus-field-cancel").performClick()
        record.assertIsOff().performClick()
        compose.onNodeWithTag("focus-field-confirm").performClick()
        record.assertIsOn()
        compose.runOnIdle {
            assertEquals(listOf(true), source.toggles)
            assertTrue(starts.isEmpty())
            assertEquals(0, source.loads)
        }
        compose.onNodeWithTag("shared-autofocus-start").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(true), starts)
            session = session.copy(sequence = session.sequence.copy(
                autofocusProgress = ObservatoryAutofocusProgressUi(phase = "SWEEP")
            ))
        }
        record.assertIsNotEnabled()
        compose.onNodeWithTag("focus-field-open").assertIsNotEnabled()
        compose.onNodeWithTag("shared-autofocus-stop").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, stops)
            assertEquals(0, source.loads)
            session = session.copy(sequence = session.sequence.copy(autofocusProgress = null))
        }
        record.performScrollTo().performClick().assertIsOff()
        compose.runOnIdle { assertEquals(listOf(true, false), source.toggles) }
    }

    @Test
    fun disconnectedHistoryIsLazyAndInterruptedScanCannotInheritTheLastPlane() {
        session = session.copy(equipment = ObservatoryEquipmentUi(), camera = ObservatoryCameraUi())
        show()
        compose.onNodeWithTag("focus-field-record").assertDoesNotExist()
        compose.onNodeWithTag("focus-field-open").performScrollTo().performClick()
        waitFor("focus-field-plane")
        compose.onNodeWithTag("focus-field-repeat").assertIsDisplayed()
        repeat(8) { tick -> compose.runOnIdle { session = session.copy(message = "poll $tick") } }
        compose.runOnIdle {
            assertEquals(1, source.loads)
            assertEquals(listOf("new"), source.reads)
        }
        compose.onNodeWithTag("focus-field-scans").performClick()
        compose.onNodeWithTag("focus-field-scan-1").performClick()
        waitFor("focus-field-reason")
        compose.onNodeWithTag("focus-field-plane").assertDoesNotExist()
        compose.onNodeWithTag("focus-field-repeat").assertDoesNotExist()
        compose.onNodeWithTag("focus-field-region-4").performScrollTo().pressQualityControl()
        compose.onNodeWithTag("focus-field-region-reason").assertIsDisplayed()
        compose.onNodeWithTag("focus-field-back").pressQualityControl()
        compose.runOnIdle {
            assertEquals(listOf("new", "old"), source.reads)
            assertTrue(starts.isEmpty())
            assertTrue(source.toggles.isEmpty())
            session = session.copy(role = ObservatoryRole.VIEW)
        }
        compose.onNodeWithTag("focus-field-dialog").assertDoesNotExist()
        compose.onNodeWithTag("focus-field-open").assertDoesNotExist()
    }

    @Test
    fun failedReloadClearsDataAndAnOlderHostKeepsTheOriginalAction() {
        show()
        compose.onNodeWithTag("focus-field-open").performScrollTo().performClick()
        waitFor("focus-field-plane")
        compose.runOnIdle {
            source.stale = true
            source.version++
        }
        waitFor("focus-field-retry")
        compose.onNodeWithTag("focus-field-plane").assertDoesNotExist()
        compose.runOnIdle { provider = null }
        compose.onNodeWithTag("focus-field-dialog").assertDoesNotExist()
        compose.onNodeWithTag("focus-field-record").assertDoesNotExist()
        compose.onNodeWithTag("shared-autofocus-start").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(false), starts) }
    }
}
