package com.indigo.mobileobservatory.horizon

import com.indigo.mobileobservatory.astro.CoordinateTransform
import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.catalog.DemoCatalog
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.abs

class HorizonDomainBridgeTest {

    @Test
    fun parseAndFormatHrzRoundTripsProfilePoints() {
        val hrz = """
            # Name: Rooftop Balcony
            0 10.0
            90 42.5
            180 14.0
            270 18.0
        """.trimIndent()

        val parsed = HorizonDomainBridge.parseHrz(hrz)
        assertEquals("Rooftop Balcony", parsed.nameHint)
        assertEquals(4, parsed.points.size)
        assertEquals(42.5, HorizonDomainBridge.horizonAltitudeAt(parsed.points, 90.0), 0.2)

        val profile = HorizonProfile(
            id = "rooftop",
            name = parsed.nameHint ?: "Rooftop",
            points = parsed.points,
            source = HorizonSource.IMPORTED_HRZ,
            latitudeDeg = 32.0,
            longitudeDeg = 118.75
        )
        val formatted = HorizonDomainBridge.formatHrz(profile)
        assertTrue(formatted.contains("# NorthCalibrated: false"))
        val reparsed = HorizonDomainBridge.parseHrz(formatted)
        assertFalse(reparsed.northCalibrated ?: true)
        assertEquals(parsed.points.size, reparsed.points.size)
        for (az in listOf(0.0, 45.0, 90.0, 180.0, 270.0, 315.0)) {
            assertEquals(
                HorizonDomainBridge.horizonAltitudeAt(parsed.points, az),
                HorizonDomainBridge.horizonAltitudeAt(reparsed.points, az),
                0.25
            )
        }

        val calibrated = HorizonDomainBridge.formatHrz(profile.copy(northCalibrated = true))
        assertTrue(calibrated.contains("# NorthCalibrated: true"))
        assertEquals(true, HorizonDomainBridge.parseHrz(calibrated).northCalibrated)

        val legacy = HorizonDomainBridge.parseHrz("# Name: Legacy\n0 10\n180 20\n")
        assertNull(legacy.northCalibrated)
    }

    @Test
    fun sampleProfileAndUniformHandleCircularWrapAround() {
        val points = listOf(
            HorizonPoint(10.0, 12.0),
            HorizonPoint(90.0, 40.0),
            HorizonPoint(180.0, 8.0),
            HorizonPoint(270.0, 16.0),
            HorizonPoint(350.0, 12.0)
        )

        val sampled = HorizonDomainBridge.sampleProfile(points, listOf(0.0, 90.0, 355.0))
        assertEquals(3, sampled.size)
        assertEquals(12.0, sampled[0].altitudeDeg, 0.5)
        assertEquals(40.0, sampled[1].altitudeDeg, 0.5)
        assertEquals(12.0, sampled[2].altitudeDeg, 0.5)

        val uniform = HorizonDomainBridge.sampleUniform(points, stepDeg = 2.0)
        assertEquals(180, uniform.size)
        assertEquals(0.0, uniform.first().azimuthDeg, 1e-6)
        assertEquals(358.0, uniform.last().azimuthDeg, 1e-6)
    }

    @Test
    fun summarizeProfileReportsQuadrantMeansAndClearFraction() {
        val points = listOf(
            HorizonPoint(0.0, 5.0),
            HorizonPoint(90.0, 48.0),
            HorizonPoint(180.0, 6.0),
            HorizonPoint(270.0, 8.0)
        )

        val summary = HorizonDomainBridge.summarizeProfile(points)
        assertTrue(summary.quadrants.eastDeg > summary.quadrants.westDeg + 20.0)
        assertTrue(summary.quadrants.eastDeg > summary.quadrants.northDeg + 20.0)
        assertEquals(5.0, summary.minAltitudeDeg, 0.5)
        assertEquals(48.0, summary.maxAltitudeDeg, 0.5)
        assertTrue(summary.skyClearFraction in 0.0..1.0)
    }

    @Test
    fun imuAttitudeReturnsBoundedAnglesForAllDisplayRotations() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val attitude = HorizonDomainBridge.imuAttitude(0.0, 0.0, 0.0, 1.0, rotation)
            assertTrue(attitude.rawYawDeg.isFinite() && attitude.rawYawDeg in 0.0..360.0)
            assertTrue(attitude.pitchDeg.isFinite() && attitude.pitchDeg in -90.0..90.0)
            assertTrue(attitude.rollDeg.isFinite() && attitude.rollDeg in -180.0..180.0)
        }
    }

    @Test
    fun extractHorizonRidgeAndLoopClosureWorkOnSyntheticSkyGroundFrame() {
        val width = 64
        val height = 48
        val luma = ByteArray(width * height)
        val blueChroma = ByteArray(width * height)
        for (x in 0 until width) {
            val ridgeY = when {
                x < width / 3 -> height / 3
                x < (2 * width) / 3 -> height / 2
                else -> (2 * height) / 3
            }
            for (y in 0 until height) {
                val isSky = y < ridgeY
                val idx = y * width + x
                luma[idx] = if (isSky) 215.toByte() else 35.toByte()
                blueChroma[idx] = if (isSky) 175.toByte() else 120.toByte()
            }
        }

        val frame = HorizonDomainBridge.extractHorizonRidge(
            luma = luma,
            blueChroma = blueChroma,
            width = width,
            height = height,
            pitchDeg = 0.0,
            rollDeg = 0.0,
            relativeAzimuthDeg = 90.0,
            hfovDeg = 60.0,
            vfovDeg = 45.0
        )

        assertEquals(32, frame.ridgeNormalized.size)
        assertEquals(32, frame.samples.size)
        assertEquals(64, frame.signature.size)
        assertEquals(64, frame.ridgeSignature.size)
        assertFalse(frame.lowLight)
        assertTrue(frame.contrastQuality > 0.2)
        assertTrue("Expected horizon near 0 deg, got ${frame.centerAltitudeDeg}", abs(frame.centerAltitudeDeg) < 6.0)

        val closure = HorizonDomainBridge.matchLoopClosure(
            startSignature = frame.signature,
            startRidgeSignature = frame.ridgeSignature,
            currentSignature = frame.signature,
            currentRidgeSignature = frame.ridgeSignature,
            accumulatedYawDeg = 360.0,
            hfovDeg = 60.0
        )
        assertTrue(closure.matched)
        assertTrue(closure.correlation > 0.7)
        assertEquals(1.0, closure.scaleFactor, 0.1)
    }

    @Test
    fun finalizeScanAndCalibrateNorthShiftRidgeAzimuth() {
        val samples = (0 until 360 step 2).map { az ->
            val distToEast = abs(az - 90)
            val alt = if (distToEast <= 16) 42.0 else 6.0
            HorizonScanSample(
                relativeAzimuthDeg = az.toDouble(),
                altitudeDeg = alt,
                confidence = 0.9
            )
        }

        val finalized = HorizonDomainBridge.finalizeScan(
            samples = samples,
            measuredLoopDeg = 360.0,
            northOffsetDeg = 0.0,
            binStepDeg = 2.0,
            smoothWindowBins = 3
        )
        assertTrue(finalized.coverageFraction > 0.9)
        assertTrue(HorizonDomainBridge.horizonAltitudeAt(finalized.points, 90.0) > 35.0)
        assertTrue(HorizonDomainBridge.horizonAltitudeAt(finalized.points, 180.0) < 12.0)

        val calibrated = HorizonDomainBridge.calibrateNorth(
            points = finalized.points,
            anchorCurrentAzimuthDeg = 90.0,
            anchorTrueAzimuthDeg = 180.0
        )
        assertEquals(90.0, calibrated.deltaDeg, 1.0)
        assertTrue(HorizonDomainBridge.horizonAltitudeAt(calibrated.points, 180.0) > 35.0)
        assertTrue(HorizonDomainBridge.horizonAltitudeAt(calibrated.points, 90.0) < 12.0)
    }

    @Test
    fun targetVisibilityRankTargetsAndStarMapJsonReflectObstructions() {
        val site = ObserverSite(32.0, 118.75)
        val instant = Instant.parse("2026-12-10T14:00:00Z")
        val above15 = DemoCatalog.all().mapNotNull { obj ->
            val topo = CoordinateTransform.j2000ToTopocentric(
                EquatorialCoordinates(obj.raHours * 15.0, obj.decDeg),
                instant,
                site,
                refraction = null
            )
            if (topo.altitudeDeg in 20.0..65.0) obj to topo else null
        }
        assertTrue("Need at least two visible demo targets", above15.size >= 2)
        val blockedTarget = above15.first()
        val clearTarget = above15.first { (_, topo) ->
            val diff = abs(topo.azimuthDeg - blockedTarget.second.azimuthDeg)
            val wrapped = minOf(diff, 360.0 - diff)
            wrapped >= 35.0
        }

        // Build a 360-degree profile with a tall 78° obstruction around blockedTarget's azimuth.
        val points = (0 until 360 step 5).map { az ->
            val diff = abs(az - blockedTarget.second.azimuthDeg)
            val wrapped = minOf(diff, 360.0 - diff)
            val wall = if (wrapped <= 20.0) 78.0 else 5.0
            HorizonPoint(az.toDouble(), wall)
        }

        val blockedVis = HorizonDomainBridge.targetVisibility(
            raDeg = blockedTarget.first.raHours * 15.0,
            decDeg = blockedTarget.first.decDeg,
            site = site,
            startEpochMillis = instant.toEpochMilli(),
            points = points,
            durationMinutes = 120L,
            stepMinutes = 10L
        )
        assertTrue(blockedVis.isObstructedNow)
        assertFalse(blockedVis.isVisibleNow)
        assertTrue(blockedVis.currentClearanceDeg < 0.0)

        val clearVis = HorizonDomainBridge.targetVisibility(
            raDeg = clearTarget.first.raHours * 15.0,
            decDeg = clearTarget.first.decDeg,
            site = site,
            startEpochMillis = instant.toEpochMilli(),
            points = points,
            durationMinutes = 120L,
            stepMinutes = 10L
        )
        assertTrue(clearVis.isVisibleNow)
        assertFalse(clearVis.isObstructedNow)
        assertTrue(clearVis.currentClearanceDeg > 0.0)

        val ranked = HorizonDomainBridge.rankTargets(
            site = site,
            epochMillis = instant.toEpochMilli(),
            points = points,
            targets = listOf(blockedTarget.first, clearTarget.first).map {
                Triple(it.id, it.raHours * 15.0, it.decDeg)
            },
            magnitudes = mapOf(
                blockedTarget.first.id to blockedTarget.first.magnitude,
                clearTarget.first.id to clearTarget.first.magnitude
            ),
            includeAll = true
        )
        assertEquals(2, ranked.size)
        assertEquals(clearTarget.first.id, ranked.first().id)

        val starMapJson = HorizonDomainBridge.toStarMapJson(points)
        val parsedArray = JSONArray(starMapJson)
        assertEquals(points.size, parsedArray.length())
        assertEquals(0.0, parsedArray.getJSONObject(0).getDouble("azimuthDeg"), 1e-6)
    }

    @Test
    fun projectTouchSamplesAndApplyEditSegmentPreserveNegativeAltitudes() {
        val projected = HorizonDomainBridge.projectTouchSamples(
            normalizedPoints = listOf(0.5 to 0.8, 0.5 to 0.2),
            pitchDeg = 0.0,
            rollDeg = 0.0,
            relativeAzimuthDeg = 45.0,
            hfovDeg = 60.0,
            vfovDeg = 45.0
        )
        assertEquals(2, projected.size)
        assertTrue("Expected negative altitude below horizontal, got ${projected[0].altitudeDeg}", projected[0].altitudeDeg < -5.0)
        assertTrue("Expected positive altitude above horizontal, got ${projected[1].altitudeDeg}", projected[1].altitudeDeg > 5.0)
        assertTrue(projected[0].manual)

        val base = listOf(
            HorizonPoint(0.0, 5.0),
            HorizonPoint(90.0, 5.0),
            HorizonPoint(180.0, 5.0),
            HorizonPoint(270.0, 5.0)
        )
        val edited = HorizonDomainBridge.applyEditSegment(base, 0.0, -8.0, 180.0, 24.0)
        assertEquals(-8.0, edited[0].altitudeDeg, 1e-6)
        assertEquals(8.0, edited[1].altitudeDeg, 1e-6)
        assertEquals(24.0, edited[2].altitudeDeg, 1e-6)
        assertEquals(5.0, edited[3].altitudeDeg, 1e-6)
    }
}
