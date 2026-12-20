package com.indigo.mobileobservatory.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SolveParityContractTest {
    @Test
    fun plateSolveRunGateKeepsControlSourceAndParameterChecks() {
        assertFalse(plateSolveRunEnabled(canControl = false, hasSource = true))
        assertFalse(plateSolveRunEnabled(canControl = true, hasSource = false))
        assertFalse(plateSolveRunEnabled(canControl = true, hasSource = true, paramsValid = false))
        assertTrue(plateSolveRunEnabled(canControl = true, hasSource = true))
        assertTrue(plateSolveRunEnabled(canControl = true, hasSource = true, paramsValid = true))
    }

    @Test
    fun polarPrimaryActionFollowsNativeWorkflowStates() {
        assertEquals(
            PolarActionLabel.RUNNING,
            polarWorkflowActionLabel(true, true, false, false, false, true)
        )
        assertEquals(
            PolarActionLabel.REFRESH_ONCE,
            polarWorkflowActionLabel(false, true, false, true, true, true)
        )
        assertEquals(
            PolarActionLabel.START_ADJUSTMENT,
            polarWorkflowActionLabel(false, true, true, true, true, true)
        )
        assertEquals(
            PolarActionLabel.RESTART,
            polarWorkflowActionLabel(false, false, true, true, true, true)
        )
        assertEquals(
            PolarActionLabel.RESTART,
            polarWorkflowActionLabel(false, false, true, false, false, true)
        )
        assertEquals(
            PolarActionLabel.CONTINUE,
            polarWorkflowActionLabel(false, false, true, false, true, true)
        )
        assertEquals(
            PolarActionLabel.RUN_TPPA,
            polarWorkflowActionLabel(false, false, true, false, true, false)
        )
    }

    @Test
    fun blindRetryStaysHiddenForOpticsAndDatabaseFailures() {
        assertTrue(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.FAILED,
                PolarSamplePhaseUi.SOLVING,
                PolarSampleAdviceUi.STARS
            )
        )
        assertTrue(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.FAILED,
                PolarSamplePhaseUi.SOLVING,
                PolarSampleAdviceUi.TIMEOUT
            )
        )
        assertFalse(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.FAILED,
                PolarSamplePhaseUi.SOLVING,
                PolarSampleAdviceUi.OPTICS
            )
        )
        assertFalse(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.FAILED,
                PolarSamplePhaseUi.SOLVING,
                PolarSampleAdviceUi.DATABASE
            )
        )
        assertFalse(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.CANCELLED,
                PolarSamplePhaseUi.SOLVING,
                PolarSampleAdviceUi.SOLVE
            )
        )
        assertFalse(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.FAILED,
                PolarSamplePhaseUi.CAPTURING,
                PolarSampleAdviceUi.CAPTURE
            )
        )
    }
}
