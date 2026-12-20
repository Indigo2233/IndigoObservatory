package com.indigo.mobileobservatory.ui.components

import com.indigo.mobileobservatory.remote.shared.RemoteCommands
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CaptureParityTest {
    @Test
    fun solarRoiRequiresControllerScienceCameraAndMonoFormat() {
        assertTrue(solarRoiAvailable(true, true, true, true, "MONO16"))
        assertFalse(solarRoiAvailable(false, true, true, true, "MONO16"))
        assertFalse(solarRoiAvailable(true, false, true, true, "MONO16"))
        assertFalse(solarRoiAvailable(true, true, false, true, "MONO16"))
        assertFalse(solarRoiAvailable(true, true, true, false, "MONO16"))
        assertTrue(solarRoiAvailable(true, true, true, true, "BAYER_RG16"))
        assertFalse(solarRoiAvailable(true, true, true, true, "RGB24"))
    }

    @Test
    fun solarRoiReportsTheFirstBlockingReason() {
        assertEquals(
            SolarRoiIssue.BUSY,
            solarRoiIssue(true, recordingActive = true, false, false, false, "MONO16", "OFF")
        )
        assertEquals(
            SolarRoiIssue.BUSY,
            solarRoiIssue(true, false, recordingFinalizing = true, false, false, "MONO16", "OFF")
        )
        assertEquals(
            SolarRoiIssue.BUSY,
            solarRoiIssue(true, false, false, roiApplying = true, false, "MONO16", "OFF")
        )
        assertEquals(
            SolarRoiIssue.PAUSED,
            solarRoiIssue(true, false, false, false, previewPaused = true, "MONO16", "OFF")
        )
        assertEquals(
            SolarRoiIssue.NOT_MONO,
            solarRoiIssue(true, false, false, false, false, "BAYER_RG16", "OFF")
        )
        assertEquals(
            SolarRoiIssue.AUTO_EXPOSURE,
            solarRoiIssue(true, false, false, false, false, "MONO16", "CONTINUOUS")
        )
        assertNull(solarRoiIssue(true, false, false, false, false, "MONO16", "OFF"))
    }

    @Test
    fun capturePreviewCommandsMatchHostWireNames() {
        assertEquals("solarRoi.recommend", RemoteCommands.recommendSolarRoi().str("type"))
        assertEquals("camera.virtualObservation.start", RemoteCommands.startVirtualObservation().str("type"))
        assertEquals("camera.virtualObservation.stop", RemoteCommands.stopVirtualObservation().str("type"))
        assertEquals("virtualObservation.pole.set", RemoteCommands.setVirtualPoleError(0.8, 0.6).str("type"))
        assertEquals("virtualObservation.pole.adjust", RemoteCommands.adjustVirtualPole(0.1, 0.0).str("type"))
        assertEquals("virtualObservation.stars.set", RemoteCommands.setVirtualStarsVisible(false).str("type"))
        assertEquals("virtualObservation.failSolve", RemoteCommands.queueVirtualFailedSolve().str("type"))
        assertEquals("virtualObservation.decBacklash.set", RemoteCommands.setVirtualDecBacklash(3000).str("type"))

        val pole = RemoteCommands.setVirtualPoleError(0.8, 0.6)
        assertEquals(0.8, pole["eastDeg"]!!.jsonPrimitive.double, 1e-9)
        assertEquals(0.6, pole["upDeg"]!!.jsonPrimitive.double, 1e-9)
        assertFalse(RemoteCommands.setVirtualStarsVisible(false)["visible"]!!.jsonPrimitive.boolean)
        assertEquals(3000, RemoteCommands.setVirtualDecBacklash(3000)["milliseconds"]!!.jsonPrimitive.int)
    }

    @Test
    fun focusRegionStaysInsideThePreviewAndCyclesSize() {
        assertNull(centeredFocusRegion(8, 8, 0))
        assertEquals(40, centeredFocusRegion(40, 40, 0)?.width)
        val medium = centeredFocusRegion(640, 480, 1)
        assertEquals(128, medium?.width)
        assertEquals(128, medium?.height)
        assertEquals((640 - 128) / 2, medium?.x)
        assertEquals((480 - 128) / 2, medium?.y)
        val large = centeredFocusRegion(640, 480, 2)
        assertEquals(192, large?.width)
        assertTrue(large!!.x >= 0 && large.y >= 0)
        assertTrue(large.x + large.width <= 640 && large.y + large.height <= 480)
    }

    @Test
    fun focusPlotRangeKeepsFlatAndPercentTracesReadable() {
        assertNull(previewFocusPlotRange(listOf(null, Float.NaN), percent = false))
        val flat = previewFocusPlotRange(listOf(2f, 2f), percent = false)
        assertEquals(1.98f, flat?.start ?: 0f, 0.001f)
        assertEquals(2.02f, flat?.endInclusive ?: 0f, 0.001f)
        val percent = previewFocusPlotRange(listOf(99.5f), percent = true)
        assertEquals(99.52f, percent?.endInclusive ?: 0f, 0.001f)
    }
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content
