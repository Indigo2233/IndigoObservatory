package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.ui.model.ObservatoryVirtualObservationUi
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CaptureVirtualObservationStartTest {
    @Test
    fun startRequiresCapabilityAndControl() {
        assertFalse(canStartVirtualObservation(false, true, null))
        assertFalse(canStartVirtualObservation(true, false, ObservatoryVirtualObservationUi()))
        assertTrue(canStartVirtualObservation(true, true, ObservatoryVirtualObservationUi()))
    }

    @Test
    fun startIsBlockedWhileActiveOrBusyButAllowedAfterAnIdleError() {
        assertFalse(canStartVirtualObservation(
            capability = true,
            canControl = true,
            virtual = ObservatoryVirtualObservationUi(active = true)
        ))
        assertFalse(canStartVirtualObservation(
            capability = true,
            canControl = true,
            virtual = ObservatoryVirtualObservationUi(busy = true)
        ))
        assertFalse(canStartVirtualObservation(
            capability = true,
            canControl = true,
            virtual = ObservatoryVirtualObservationUi(active = true, busy = true)
        ))
        assertTrue(canStartVirtualObservation(
            capability = true,
            canControl = true,
            virtual = ObservatoryVirtualObservationUi(message = "Previous start failed")
        ))
    }
}
