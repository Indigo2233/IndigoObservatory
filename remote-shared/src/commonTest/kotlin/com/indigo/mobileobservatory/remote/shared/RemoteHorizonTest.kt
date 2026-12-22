package com.indigo.mobileobservatory.remote.shared

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.indigo.mobileobservatory.ui.screens.chartPosition
import com.indigo.mobileobservatory.ui.screens.chartY
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteHorizonTest {
    @Test
    fun chartTouchAndRenderingRoundTripBelowAndAboveZero() {
        val size = IntSize(360, 210)
        for (alt in listOf(-15.0, -12.5, -1.0, 0.0, 30.0, 60.0, 89.0)) {
            val y = chartY(alt, 210f)
            val sample = size.chartPosition(Offset(180f, y))
            assertEquals(alt, sample.altitudeDeg, 0.0001)
            assertEquals(180.0, sample.azimuthDeg)
        }
        assertTrue(chartY(-8.0, 210f) > chartY(0.0, 210f))
        assertEquals(-15.0, size.chartPosition(Offset(0f, 500f)).altitudeDeg)
        assertEquals(89.0, size.chartPosition(Offset(0f, -10f)).altitudeDeg)
    }

    @Test
    fun acceptOnlyCurrentValidProfileAndController() {
        fun snapshot(role: String, active: Boolean) = parseStateResponse(
            """{"role":"$role","control":{"isController":$active},"horizonRevision":"v1"}"""
        )
        assertNull(snapshot("view", true).horizonRevision)
        assertNull(snapshot("control", false).horizonRevision)
        assertEquals("v1", snapshot("control", true).horizonRevision)
        val points = (0 until 360 step 2).joinToString(",") {
            """{"azimuthDeg":$it,"altitudeDeg":-8.0}"""
        }
        val response = """{"revision":"v1","points":[$points]}"""
        assertNull(parseRemoteHorizon(response, "v2"))
        assertNull(parseRemoteHorizon(response.replaceFirst("-8.0", "-16.0"), "v1"))
        assertNull(parseRemoteHorizon(response.replace(points, ""), "v1"))
        val profile = checkNotNull(parseRemoteHorizon(response, "v1"))
        assertEquals(-8.0, profile.samples.first().altitudeDeg)
        assertTrue(profile.pointsJson.startsWith("["))
    }
}
