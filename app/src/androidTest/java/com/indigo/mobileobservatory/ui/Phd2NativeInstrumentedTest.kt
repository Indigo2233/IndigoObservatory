package com.indigo.mobileobservatory.ui

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.guide.*
import kotlin.math.abs
import kotlin.math.exp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Executes the packaged Android JNI library, including the real upstream GP and Z-filter factory. */
class Phd2NativeInstrumentedTest {
    private fun syntheticFrame(format: PixelFormat): FrameData {
        val width = 64
        val height = 64
        val data = ByteArray(width * height * 2)
        for (y in 0 until height) for (x in 0 until width) {
            val dx = x - 31.25
            val dy = y - 32.75
            val value = (1000.0 + 5000.0 * exp(-(dx * dx + dy * dy) / 8.0))
                .toInt().coerceIn(0, 65535)
            val offset = (y * width + x) * 2
            data[offset] = value.toByte()
            data[offset + 1] = (value ushr 8).toByte()
        }
        return FrameData(data, width, height, format, 1, 0)
    }

    @Test fun packagedRustDetectorFindsMonoAndBayerGuideStars() {
        for (format in listOf(PixelFormat.MONO16, PixelFormat.BAYER_RG16)) {
            val stars = GuideModule().detectStars(syntheticFrame(format))
            assertTrue("$format should detect the synthetic guide star", stars.isNotEmpty())
            val star = stars.minBy { (it.x - 31.25f) * (it.x - 31.25f) + (it.y - 32.75f) * (it.y - 32.75f) }
            assertTrue("$format X ${star.x}", abs(star.x - 31.25) < .2f)
            assertTrue("$format Y ${star.y}", abs(star.y - 32.75) < .2f)
            assertTrue("$format HFD ${star.hfdPx}", star.hfdPx in 1.5f..20f)
        }
    }

    @Test fun packagedPpecCoreProducesFiniteCorrectionsAcrossSeveralWormCycles() {
        val module = GuideModule()
        val parameters = GuideFilterParameters(periodSeconds = 40.0, estimatePeriod = false)
        var error = 0.0
        repeat(100) { i ->
            error += .5 * (kotlin.math.sin(i * 4.0 * Math.PI / 40.0) - kotlin.math.sin((i - 1) * 4.0 * Math.PI / 40.0)) + .01
            val output = module.filter(error.toFloat(), true, GuideAlgorithm.PREDICTIVE_RA, .6f, .05f,
                parameters, 30f, 2.0, i * 2.0)
            assertTrue(output.isFinite())
            error -= output
        }
        assertTrue(kotlin.math.abs(error) < .5)
        module.resetFilter()
    }

    @Test fun packagedZfilterHasIndependentAxisHistoryAndResetsCleanly() {
        val module = GuideModule()
        repeat(20) { module.filter(.5f, true, GuideAlgorithm.Z_FILTER, 1f, .1f) }
        assertEquals(0f, module.filter(0f, false, GuideAlgorithm.Z_FILTER, 1f, .1f), 0f)
        module.resetFilter()
        assertEquals(0f, module.filter(0f, true, GuideAlgorithm.Z_FILTER, 1f, .1f), 0f)
        module.resetFilter()
    }

    @Test fun packagedRustShiftQualityRmsMassAndBacklashStateWorkTogether() {
        val module = GuideModule()
        val reference = listOf(
            GuideStar(12f, 14f, 20f, 400f, 2f, hfdPx = 3.5f),
            GuideStar(40f, 30f, 16f, 220f, 2f, hfdPx = 3.8f)
        )
        val current = reference.map { it.copy(x = it.x + 2f, y = it.y - 1f) }
        assertEquals(GuideVector(2f, -1f), module.matchShift(reference, current))
        val rms = module.rms(listOf(GuideHistoryPoint(1, 4f, -8f), GuideHistoryPoint(2, 6f, -4f)))
        assertEquals(1f, rms.raPx, .0001f)
        assertEquals(2f, rms.decPx, .0001f)
        assertEquals(kotlin.math.sqrt(5f), rms.totalPx, .0001f)
        repeat(6) { index ->
            assertNotNull(module.measureTrackedShift(reference, current, current.first(), 1000, index * 1000L))
        }
        assertEquals(current.first(), module.acceptedPrimary)

        val backlash = GuideBacklashCompensation()
        backlash.accepted(com.indigo.mobileobservatory.mount.MountDirection.NORTH)
        assertEquals(1750, backlash.pulse(
            250,
            com.indigo.mobileobservatory.mount.MountDirection.SOUTH,
            1500,
            true
        ))
    }

    @Test fun packagedRustCalibrationStateProducesAUsableMatrixAndProfile() = runBlocking {
        var x = 100f
        var y = 100f
        val calibration = GuideCalibrator(GuideCalibrationConfig(7, 15f, 300), { direction, ms ->
            when (direction) {
                com.indigo.mobileobservatory.mount.MountDirection.WEST -> x -= ms * .004f
                com.indigo.mobileobservatory.mount.MountDirection.EAST -> x += ms * .004f
                com.indigo.mobileobservatory.mount.MountDirection.NORTH -> y += ms * .006f
                com.indigo.mobileobservatory.mount.MountDirection.SOUTH -> y -= ms * .006f
            }
        }, { listOf(GuideStar(x, y, 30f, 1000f, 2f, hfdPx = 3f)) }).run().calibration
        assertEquals(.004f, calibration.eastXPerMs, .0003f)
        assertEquals(.006f, calibration.northYPerMs, .0003f)

        val frame = syntheticFrame(PixelFormat.MONO16)
        val profile = requireNotNull(GuideStarAnalysis.measure(frame, GuideStar(31.25f, 32.75f, 30f)))
        assertTrue(profile.hfrPx in 1f..5f)
        assertEquals(1f, profile.encircledEnergy.last(), .001f)
    }
}
