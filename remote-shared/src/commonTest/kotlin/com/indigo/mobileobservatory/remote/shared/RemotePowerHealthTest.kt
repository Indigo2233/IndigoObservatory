package com.indigo.mobileobservatory.remote.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemotePowerHealthTest {
    @Test
    fun parsesCollectedBackgroundAndStorageHealthFields() {
        val snapshot = parseStateResponse(
            """
            {
              "ok": true,
              "role": "control",
              "protocol": {"version": 2, "minimumClientVersion": 2, "capabilities": []},
              "power": {
                "batteryPercent": 50,
                "backgroundRestricted": true,
                "storageLow": true
              }
            }
            """.trimIndent()
        )
        assertEquals(50, snapshot.power.batteryPercent)
        assertEquals(true, snapshot.power.backgroundRestricted)
        assertEquals(true, snapshot.power.storageLow)
    }

    @Test
    fun missingOrFalseHealthFieldsDoNotRaiseWarnings() {
        val legacy = parseStateResponse(
            """{"ok":true,"role":"view","protocol":{"version":2,"minimumClientVersion":2,"capabilities":[]}}"""
        )
        assertNull(legacy.power.backgroundRestricted)
        assertNull(legacy.power.storageLow)

        val healthy = parseStateResponse(
            """
            {
              "ok": true,
              "role": "control",
              "protocol": {"version": 2, "minimumClientVersion": 2, "capabilities": []},
              "power": {"backgroundRestricted": false, "storageLow": false}
            }
            """.trimIndent()
        )
        assertEquals(false, healthy.power.backgroundRestricted)
        assertEquals(false, healthy.power.storageLow)

        val uncollected = RemoteHostSummaryUi(
            phaseText = "Running",
            clients = 0,
            networkText = "LAN"
        )
        assertFalse(uncollected.showsBackgroundRestrictedWarning)
        assertFalse(uncollected.showsStorageLowWarning)

        val healthySummary = uncollected.copy(
            backgroundRestricted = healthy.power.backgroundRestricted,
            storageLow = healthy.power.storageLow
        )
        assertFalse(healthySummary.showsBackgroundRestrictedWarning)
        assertFalse(healthySummary.showsStorageLowWarning)

        val warningSummary = healthySummary.copy(
            backgroundRestricted = true,
            storageLow = true
        )
        assertTrue(warningSummary.showsBackgroundRestrictedWarning)
        assertTrue(warningSummary.showsStorageLowWarning)
    }
}
