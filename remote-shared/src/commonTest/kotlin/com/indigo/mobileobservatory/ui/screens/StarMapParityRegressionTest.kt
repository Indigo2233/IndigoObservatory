package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.astro.FovComputation
import com.indigo.mobileobservatory.astro.FovInstrumentMode
import com.indigo.mobileobservatory.astro.OpticsEquipment
import com.indigo.mobileobservatory.astro.StarMapFovRequest
import com.indigo.mobileobservatory.astro.StarMapMosaicConfig
import com.indigo.mobileobservatory.astro.parseStarMapFovResponse
import com.indigo.mobileobservatory.astro.toHostRpcJson
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraUi
import com.indigo.mobileobservatory.ui.model.ObservatorySolveHintsUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StarMapParityRegressionTest {
    @Test
    fun hiddenOrIncompleteOverlayClearsBothRoles() {
        val scripts = StarMapOverlayBridge.scripts(
            StarMapOverlayRequest(
                show = false,
                computation = FovComputation(FovInstrumentMode.EYEPIECE, circleDeg = 1.0)
            )
        )
        assertEquals(2, scripts.size)
        assertTrue(scripts.any { it.contains("clearCurrentFovOverlay") })
        assertTrue(scripts.any { it.contains("clearTargetFovOverlay") })
        assertFalse(scripts.any { it.contains("setCurrent") || it.contains("setTarget") })
    }

    @Test
    fun targetAndMountEstimateUseDistinctAnchorsAndEscapedLabels() {
        val scripts = StarMapOverlayBridge.scripts(
            StarMapOverlayRequest(
                show = true,
                computation = FovComputation(
                    mode = FovInstrumentMode.SENSOR,
                    rectWidthDeg = 2.0,
                    rectHeightDeg = 1.5
                ),
                currentAnchor = ObservatoryOverlayAnchor(5.0, 20.0, "JNOW"),
                targetAnchor = ObservatoryOverlayAnchor(6.0, 21.0, "J2000"),
                currentLabel = "Mount \"estimate\"",
                targetLabel = "Target",
                positionAngleDeg = 400.0,
                mosaic = StarMapMosaicConfig(rows = 2, columns = 3, overlapPercent = 15)
            )
        )
        assertTrue(scripts.any {
            it.contains("setCurrentRectFovOverlay") &&
                it.contains("5,20,\"JNOW\"") &&
                it.contains("Mount \\\"estimate\\\"")
        })
        assertTrue(scripts.any {
            it.contains("setTargetRectFovOverlay") &&
                it.contains("6,21,\"ICRF\"")
        })
        assertTrue(scripts.any { it.contains("setTargetFovRotation(400);") })
        assertTrue(scripts.any { it.contains("setTargetFovMosaic(2,3,15,true,\"SNAKE\",\"TOP_LEFT\",false)") })
    }

    @Test
    fun emptyCapabilitiesStayUnavailableAndCacheFormattingIsStable() {
        val platform = object : StarMapPlatform {
            override val supportsOrientationSensor = false
            override val supportsOnlineSurvey = false
            override val supportsImageryCache = false
            override fun nowEpochMillis(): Long = 0L
        }
        assertFalse(platform.supportsOrientationSensor)
        assertFalse(platform.supportsOnlineSurvey)
        assertFalse(platform.supportsImageryCache)
        assertFalse(platform.startOrientationFollow(null, null) {})
        assertEquals("0 B", formatStarMapCacheSize(0))
        assertEquals("1.0 KB", formatStarMapCacheSize(1024))
        assertEquals("1.0 MB", formatStarMapCacheSize(1024 * 1024))
    }

    @Test
    fun precisionToleranceUsesSharedMigrationAndClientLocalStorage() {
        val platform = MapStarMapPlatform()
        assertEquals("1", StarMapPrecisionTolerance.initialText(platform))
        assertEquals("1", platform.preferences[StarMapPrecisionTolerance.PREFS_TOLERANCE_ARCMIN])
        assertEquals("true", platform.preferences[StarMapPrecisionTolerance.PREFS_ONE_ARCMIN_DEFAULT])

        assertEquals("5.", StarMapPrecisionTolerance.update(platform, "5."))
        assertEquals("5", platform.preferences[StarMapPrecisionTolerance.PREFS_TOLERANCE_ARCMIN])

        assertEquals("90", StarMapPrecisionTolerance.update(platform, "90"))
        assertEquals("30", platform.preferences[StarMapPrecisionTolerance.PREFS_TOLERANCE_ARCMIN])

        val legacy = MapStarMapPlatform(
            mutableMapOf(StarMapPrecisionTolerance.PREFS_TOLERANCE_ARCMIN to "6")
        )
        assertEquals("1", StarMapPrecisionTolerance.initialText(legacy))

        val laterUserChoice = MapStarMapPlatform(
            mutableMapOf(
                StarMapPrecisionTolerance.PREFS_TOLERANCE_ARCMIN to "6",
                StarMapPrecisionTolerance.PREFS_ONE_ARCMIN_DEFAULT to "true"
            )
        )
        assertEquals("6", StarMapPrecisionTolerance.initialText(laterUserChoice))
    }

    @Test
    fun remoteSearchFiltersLocalCatalogWithoutLosingCatalogPriority() {
        val targets = listOf(
            ObservatoryTargetUi("M31", "Andromeda Galaxy", "Galaxy", .712, 41.269, 3.4),
            ObservatoryTargetUi("M42", "Orion Nebula", "Nebula", 5.588, -5.391, 4.0),
            ObservatoryTargetUi("NGC 2237", "Rosette", "Nebula", 6.53, 5.0, 9.0)
        )
        assertTrue(searchStarMapTargets(targets, "  ").isEmpty())
        assertEquals("M42", searchStarMapTargets(targets, "m 42").single().id)
        assertEquals("M31", searchStarMapTargets(targets, "andromeda").single().id)
        assertEquals("M42", searchStarMapTargets(targets, "42").first().id)
        assertEquals(
            "M42 · Orion Nebula",
            searchStarMapTargets(targets, "m42").single().toStarMapSearchItem().title
        )
    }

    @Test
    fun connectedCameraGeometryOnlyUsesMeasuredOrExactCatalogData() {
        val disconnected = StarMapConnectedOptics().withSessionGeometry(
            ObservatoryCameraUi(connected = false, sensorWidth = 3008, sensorHeight = 3008),
            null,
            "Camera"
        )
        assertNull(disconnected.primarySensor)

        val fromHints = StarMapConnectedOptics().withSessionGeometry(
            ObservatoryCameraUi(
                connected = true,
                sensorWidth = 3840,
                sensorHeight = 2160,
                binning = 2,
                imagingWidth = 1000,
                imagingHeight = 800
            ),
            ObservatorySolveHintsUi(
                width = 1000,
                height = 800,
                pixelSizeUm = 2.9,
                binning = 2
            ),
            "Camera"
        ).primarySensor
        val measuredSensor = assertNotNull(fromHints)
        assertEquals(5.8, measuredSensor.pixelSizeUm, 1e-9)
        assertEquals(1000, measuredSensor.widthPx)
        assertEquals(800, measuredSensor.heightPx)

        val fromExactCatalog = StarMapConnectedOptics().withSessionGeometry(
            ObservatoryCameraUi(
                connected = true,
                sensorWidth = 3008,
                sensorHeight = 3008,
                imagingWidth = 3008,
                imagingHeight = 3008
            ),
            null,
            "Camera"
        ).primarySensor
        assertEquals(OpticsEquipment.CONNECTED_SENSOR_ID, fromExactCatalog?.id)
        assertEquals(3.76, fromExactCatalog?.pixelSizeUm ?: 0.0, 1e-9)

        val fromReportedSensor = StarMapConnectedOptics().withSessionGeometry(
            ObservatoryCameraUi(
                connected = true,
                sensorName = "IMX585",
                sensorWidth = 3840,
                sensorHeight = 2160,
                binning = 2,
                imagingWidth = 1920,
                imagingHeight = 1080
            ),
            null,
            "Camera"
        ).primarySensor
        assertEquals(5.8, fromReportedSensor?.pixelSizeUm ?: 0.0, 1e-9)
        assertEquals(1920, fromReportedSensor?.widthPx ?: 0)
        assertEquals(1080, fromReportedSensor?.heightPx ?: 0)

        val unknown = StarMapConnectedOptics().withSessionGeometry(
            ObservatoryCameraUi(
                connected = true,
                sensorWidth = 1234,
                sensorHeight = 567
            ),
            null,
            "Camera"
        )
        assertNull(unknown.primarySensor)
    }

    @Test
    fun hostFovRpcContractUsesMinimalGeometryAndRejectsInvalidResponses() {
        val request = StarMapFovRequest.Sensor(
            focalLengthMm = 500.0,
            pixelSizeUm = 3.75,
            widthPx = 1920,
            heightPx = 1080
        )
        val json = request.toHostRpcJson()
        assertTrue(json.contains("\"mode\":\"SENSOR\""))
        assertTrue(json.contains("\"pixelSizeUm\":3.75"))
        assertTrue(json.contains("\"widthPx\":1920"))

        val parsed = parseStarMapFovResponse(
            """{"ok":true,"value":{"mode":"SENSOR","rectWidthDeg":0.825,"rectHeightDeg":0.464}}""",
            request
        )
        assertEquals(FovInstrumentMode.SENSOR, parsed?.mode)
        assertEquals(0.825, parsed?.rectWidthDeg ?: 0.0, 1e-9)
        assertNull(
            parseStarMapFovResponse(
                """{"ok":false,"message":"control required"}""",
                request
            )
        )
        assertNull(
            parseStarMapFovResponse(
                """{"ok":true,"value":{"mode":"SENSOR","rectWidthDeg":0}}""",
                request
            )
        )
    }

    private class MapStarMapPlatform(
        val preferences: MutableMap<String, String> = mutableMapOf()
    ) : StarMapPlatform {
        override val supportsOrientationSensor = false
        override val supportsOnlineSurvey = false
        override val supportsImageryCache = false
        override fun nowEpochMillis(): Long = 0L
        override fun getPreference(key: String): String? = preferences[key]
        override fun putPreference(key: String, value: String?) {
            if (value == null) preferences.remove(key) else preferences[key] = value
        }
    }
}
