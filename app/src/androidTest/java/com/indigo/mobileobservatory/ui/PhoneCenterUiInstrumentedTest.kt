package com.indigo.mobileobservatory.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.indigo.mobileobservatory.ui.screens.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PhoneCenterUiInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<WorkflowTestActivity>()
    private var starts = 0
    private val offer = AuxiliaryCenterUi("lens", "M42", "J2000", "Camera 0",
        eyepiece = true, fieldDiameterDeg = 1.0, residualArcmin = .5, handoff = false,
        temporaryExposureUs = null, issue = null, toleranceArcmin = null,
        onStart = { starts++; true }, onResolve = { error("Unexpected navigation") })

    @Test fun freshMountConfirmationIsRequiredAndCannotSurviveASensorRestart() {
        val revision = mutableStateOf("session 1")
        compose.setContent {
            MaterialTheme {
                val entry = rememberPhoneCenterEntry(offer.copy(revision = revision.value), true)
                PhoneCenterActions(entry, true, false, null, null, null)
            }
        }
        compose.onNodeWithTag("center-request").performClick()
        compose.onNodeWithTag("center-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("center-handoff").performScrollTo().performClick()
        compose.onNodeWithTag("center-confirm").assertIsEnabled()
        compose.runOnIdle { revision.value = "session 2" }
        compose.onNodeWithTag("center-confirm").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(0, starts) }
    }

    @Test fun recheckOpensWithoutMovingAndRequiresAnotherExplicitActionToStart() {
        val checked = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                val entry = rememberPhoneCenterEntry(if (checked.value) offer else null, true)
                PhoneCenterActions(entry, true, false,
                    onCheckMount = if (checked.value) null else ({ checked.value = true }),
                    onMirrorCalibration = null, onDetails = null)
            }
        }
        compose.onNodeWithTag("center-request").assertDoesNotExist()
        compose.onNodeWithTag("phone-center-check").performClick()
        compose.onNodeWithTag("center-confirm").assertDoesNotExist()
        compose.onNodeWithTag("center-request").performClick()
        compose.onNodeWithTag("center-handoff").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(0, starts) }
        compose.onNodeWithTag("center-confirm").performClick()
        compose.runOnIdle { assertEquals(1, starts) }
    }
}
