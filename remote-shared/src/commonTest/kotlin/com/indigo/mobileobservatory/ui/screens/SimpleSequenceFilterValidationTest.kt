package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SimpleSequenceFilterValidationTest {
    private fun draft(filter: String?) = SimpleSequenceDraft(
        title = "M31",
        raHours = 0.712,
        decDegrees = 41.269,
        rows = listOf(SimpleExposureRow(filter, 30.0, -1, -1, 1))
    )

    @Test
    fun explicitFilterIsRejectedWithoutAWheelAndCurrentFilterIsAccepted() {
        assertFalse(draft("L").validForUpload(filterWheelConnected = false))
        assertTrue(draft(null).validForUpload(filterWheelConnected = false))
        assertTrue(draft("L").validForUpload(filterWheelConnected = true))
    }
}
