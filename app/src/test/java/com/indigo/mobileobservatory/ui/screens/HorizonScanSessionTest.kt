package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.horizon.HorizonImuState
import com.indigo.mobileobservatory.horizon.HorizonScanSample
import com.indigo.mobileobservatory.horizon.LoopClosureMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HorizonScanSessionTest {
    private val imu = HorizonImuState(active = true, usingGameRotationVector = true)
    private val trace = listOf(HorizonScanSample(175.0, -6.0, 1.0, manual = true))

    @Test
    fun pauseRetiresSweepAndLateCameraResultsCannotWriteIntoRestart() {
        val scan = HorizonScanSession()
        scan.resume()
        val preview = scan.frames
        val old = checkNotNull(scan.start(imu, true) { 90.0 })
        val oldFrames = scan.frames
        assertNotSame(preview, oldFrames)
        old.recordManualSamples(trace)
        old.ensureStartSignatures(DoubleArray(32), DoubleArray(32))
        old.recordLoopMatch(LoopClosureMatch(true, 0.9, 1.0, 358.0, 1.0))
        assertEquals(1, old.snapshotSectors().coveredCount)
        assertTrue(scan.pause())
        assertEquals(ArScannerPhase.READY, scan.phase)
        assertNull(scan.frames)
        assertNull(scan.beginFinalize())
        assertNull(scan.start(imu, true) { error("No camera session while paused") })

        scan.resume()
        assertNull(scan.frames?.sweep)
        val fresh = checkNotNull(scan.start(imu, true) { 270.0 })
        assertNotSame(oldFrames, scan.frames)
        old.recordAutoFrame(trace, 1000L, 0.0)
        assertEquals(270.0, fresh.originHeadingDeg, 0.0)
        assertNull(fresh.startSignaturesOrNull())
        assertNull(fresh.bestMatchedLoopDeg())
        assertTrue(fresh.snapshotSamples().isEmpty())
        assertEquals(0, fresh.snapshotSectors().coveredCount)
        assertNull(scan.beginFinalize())
    }

    @Test
    fun hardwarePauseDoesNotDiscardFinalizedDataOrReopenReview() {
        val scan = HorizonScanSession()
        scan.resume()
        val sweep = checkNotNull(scan.start(imu, true) { 15.0 })
        sweep.recordManualSamples(trace)
        assertSame(sweep, scan.beginFinalize())
        assertNull(scan.beginFinalize())
        assertFalse(scan.pause())
        scan.resume()
        assertEquals(ArScannerPhase.FINALIZING, scan.phase)
        assertNull(scan.frames)
        assertEquals(trace, sweep.snapshotSamples())
        scan.review()
        assertFalse(scan.pause())
        scan.resume()
        assertEquals(ArScannerPhase.REVIEW, scan.phase)
        assertNull(scan.frames)
        scan.reset()
        scan.resume()
        assertEquals(ArScannerPhase.READY, scan.phase)
        assertNull(scan.frames?.sweep)
    }

    @Test
    fun fingerAndButtonStartBothRequireFreshGameAttitudeAndMatchingCameraStreams() {
        val scan = HorizonScanSession()
        scan.resume()
        for (invalid in listOf(
            imu.copy(sensorAvailable = false),
            imu.copy(active = false),
            imu.copy(usingGameRotationVector = false, compassHeadingDeg = 45.0)
        )) {
            assertNull(scan.start(invalid, true) { error("Do not lock an invalid IMU") })
        }
        assertNull(scan.start(imu, false) { error("No preview") })
        assertEquals(ArScannerPhase.READY, scan.phase)
        assertNull(scan.frames?.sweep)
        checkNotNull(scan.start(imu, true) { 120.0 })
        assertNull(scan.start(imu, true) { error("Do not reset an ongoing scan") })
    }
}
