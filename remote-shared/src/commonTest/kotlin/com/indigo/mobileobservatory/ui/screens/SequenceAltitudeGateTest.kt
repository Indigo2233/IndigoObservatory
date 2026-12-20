package com.indigo.mobileobservatory.ui.screens

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SequenceAltitudeGateTest {
    @Test
    fun altitudeReaderRequiresControlCapabilityAndKnownSite() {
        assertTrue(canReadSequenceAltitude(true, true, 31.2, 121.5))
        assertFalse(canReadSequenceAltitude(false, true, 31.2, 121.5))
        assertFalse(canReadSequenceAltitude(true, false, 31.2, 121.5))
        assertFalse(canReadSequenceAltitude(true, true, null, 121.5))
        assertFalse(canReadSequenceAltitude(true, true, 31.2, null))
    }
}
