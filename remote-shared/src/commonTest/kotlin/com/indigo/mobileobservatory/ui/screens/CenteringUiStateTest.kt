package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.ui.model.centerTargetIdentity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CenteringUiStateTest {
    @Test fun mainCenterRunsOnlyOnceAndOnlyWithTheOpenedSnapshot() {
        val opened = listOf("M42")
        val another = listOf("M42")
        val request = MainCenterRequest<List<String>>(ready = true)
        var starts = 0
        request.open(opened)
        request.open(another)
        request.consume(another) { starts++ }
        assertEquals(0, starts)
        request.dismiss()
        request.consume(opened) { starts++ }
        assertEquals(0, starts)
        request.open(opened)
        repeat(2) { request.consume(opened) { starts++ } }
        assertEquals(1, starts)
        assertNull(request.target)
        val blocked = MainCenterRequest<List<String>>(ready = false)
        blocked.open(opened)
        blocked.consume(opened) { starts++ }
        assertNull(blocked.target)
        assertEquals(1, starts)
    }

    @Test fun movingBodyRefreshKeepsIdentityButFixedCoordinatesAndEpochChangesDoNot() {
        fun target(ra: Double, body: String?, frame: String = "J2000") =
            centerTargetIdentity(ra, "Moon", frame, body)
        assertEquals(target(20.0, "Moon"), target(20.1, "Moon"))
        assertFalse(target(20.0, null) == target(20.1, null))
        assertFalse(target(20.0, "Moon") == target(20.0, "Moon", "JNOW"))
        assertFalse(target(20.0, "Moon") == target(20.0, null))
    }

    @Test fun mainSettingsCannotSubmitValuesOutsideHostWireLimits() {
        val valid = MainCenterSettings(1_000_000f, 30f, null, 250f, false)
        assertTrue(valid.valid)
        assertFalse(valid.copy(exposureUs = .5f).valid)
        assertFalse(valid.copy(gain = 10_001f).valid)
        assertFalse(valid.copy(focal = 1_000_001f).valid)
        assertFalse(valid.copy(focal = null).valid)
        assertFalse(valid.copy(searchRadius = Float.NaN).valid)
    }
}
