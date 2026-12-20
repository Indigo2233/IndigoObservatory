package com.indigo.mobileobservatory.ui.screens

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StarMapSlewRateGateTest {
    @Test
    fun rateSelectionRequiresConnectedManualMountWithCapability() {
        val capable = StarMapPageMount(
            connected = true,
            canManualMove = true,
            canSetSlewRate = true,
            moveEnabled = true
        )

        assertTrue(starMapMountRateChangeAvailable(capable))
        assertFalse(starMapMountRateChangeAvailable(capable.copy(canSetSlewRate = false)))
        assertFalse(starMapMountRateChangeAvailable(capable.copy(connected = false)))
        assertFalse(starMapMountRateChangeAvailable(capable.copy(canManualMove = false)))
    }

    @Test
    fun unsupportedRateKeepsManualMoveStateIndependent() {
        val manualOnly = StarMapPageMount(
            connected = true,
            canManualMove = true,
            canSetSlewRate = false,
            moveEnabled = true
        )

        assertFalse(starMapMountRateChangeAvailable(manualOnly))
        assertTrue(manualOnly.canManualMove)
        assertTrue(manualOnly.moveEnabled)
    }
}
