package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.astro.SensorAngleRequest
import com.indigo.mobileobservatory.astro.parseStarMapSensorAngleResponse
import com.indigo.mobileobservatory.astro.toHostRpcJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StarMapSiteParityTest {
    @Test
    fun platformSiteStorePersistsValidatedClientSiteWithoutClaimingPhoneLocation() {
        val platform = InMemoryStarMapPlatform()
        val store = StarMapPlatformSiteStore(platform)
        assertFalse(store.supportsPhoneLocation)
        assertNull(store.savedSite())

        store.saveSite(StarMapObserverSite(31.2, 121.5, 12.0), "manual")
        val saved = assertNotNull(store.savedSite())
        assertEquals(31.2, saved.site.latitudeDeg, 0.0)
        assertEquals(121.5, saved.site.longitudeDeg, 0.0)
        assertEquals(12.0, saved.site.elevationMeters, 0.0)
        assertEquals("manual", saved.origin)

        store.saveSite(StarMapObserverSite(91.0, 121.5), "manual")
        assertEquals(31.2, store.savedSite()?.site?.latitudeDeg ?: 0.0, 0.0)
    }

    @Test
    fun observerSiteRejectsOutOfRangeCoordinates() {
        assertTrue(StarMapObserverSite(-90.0, -180.0).valid)
        assertTrue(StarMapObserverSite(90.0, 180.0).valid)
        assertFalse(StarMapObserverSite(90.1, 0.0).valid)
        assertFalse(StarMapObserverSite(0.0, -180.1).valid)
        assertFalse(StarMapObserverSite(Double.NaN, 0.0).valid)
    }

    @Test
    fun sensorAngleContractUsesHostRustAndRejectsLegacyResponses() {
        val request = SensorAngleRequest.Evaluate(
            skyPositionAngleDeg = 87.0,
            offsetDeg = 0.0,
            reversed = false,
            mechanicalAngleDeg = 12.0,
            solvedSkyPositionAngleDeg = 87.0
        )
        val json = request.toHostRpcJson()
        assertTrue(json.contains("\"operation\":\"sensorAngle\""))
        assertTrue(json.contains("\"action\":\"evaluate\""))
        assertTrue(json.contains("\"mechanicalAngleDeg\":12.0"))

        val parsed = parseStarMapSensorAngleResponse(
            """
                {"ok":true,"value":{"operation":"sensorAngle","action":"evaluate",
                "normalizedSkyPositionAngleDeg":87.0,"targetMechanicalAngleDeg":12.0,
                "angularErrorDeg":0.0,"calibratedOffsetDeg":75.0}}
            """.trimIndent(),
            request
        )
        assertNotNull(parsed)
        assertEquals(12.0, parsed?.targetMechanicalAngleDeg ?: 0.0, 1e-9)
        assertEquals(75.0, parsed?.calibratedOffsetDeg ?: 0.0, 1e-9)

        assertNull(parseStarMapSensorAngleResponse(
            """{"ok":true,"value":{"mode":"SENSOR","rectWidthDeg":0.8,"rectHeightDeg":0.5}}""",
            request
        ))
        assertNull(parseStarMapSensorAngleResponse(
            """{"ok":false,"message":"unknown FOV mode: SENSOR_ANGLE"}""",
            request
        ))
        assertNull(parseStarMapSensorAngleResponse(
            """
                {"ok":true,"value":{"operation":"sensorAngle","action":"evaluate",
                "normalizedSkyPositionAngleDeg":87.0}}
            """.trimIndent(),
            request
        ))
    }

    private class InMemoryStarMapPlatform : StarMapPlatform {
        private val prefs = mutableMapOf<String, String>()
        override val supportsOrientationSensor = false
        override val supportsOnlineSurvey = false
        override val supportsImageryCache = false
        override fun nowEpochMillis(): Long = 0L
        override fun getPreference(key: String): String? = prefs[key]
        override fun putPreference(key: String, value: String?) {
            if (value == null) prefs.remove(key) else prefs[key] = value
        }
    }
}
