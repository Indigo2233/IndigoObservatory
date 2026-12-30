package com.indigo.mobileobservatory.guide

import com.indigo.mobileobservatory.camera.*
import com.indigo.mobileobservatory.mount.MountDirection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GuideAcquisitionTest {
    private class CameraFixture : Camera {
        override val isOpen = MutableStateFlow(true)
        override val isCapturing = MutableStateFlow(true)
        override val cameraInfo = CameraInfo("Guide fixture", "guide", 64, 64, 16)
        override val exposureRange = FloatRange(1000f, 5000000f, 1000000f)
        override val gainRange = FloatRange(0f, 100f, 0f)
        override var currentExposureUs = 1000000f
        override val currentGain = 0f
        override val currentPixelFormat = PixelFormat.MONO16
        override val supportedPixelFormats = listOf(PixelFormat.MONO16)
        override val currentRoi = Roi(0, 0, 64, 64)
        override val cropInfo = CropInfo(0, 0, 64, 64)
        override val hwExposureMaxUs = 5000000f
        override var longExposureEnabled = false
        var starts = 0; var stops = 0; var refusesStop = false; var readerStillRunning = false
        override val isCaptureStopped get() = !isCapturing.value && !readerStillRunning
        var onStart: () -> Unit = {}
        override fun startCapture(callback: FrameCallback) { starts++; isCapturing.value = true; onStart() }
        override fun stopCapture() { stops++; if (!refusesStop) isCapturing.value = false }
        override fun close() { isOpen.value = false; isCapturing.value = false }
        var temporaryReadback = 1_000_000f
        override fun setExposureTime(us: Float) {
            currentExposureUs = if (us == 1_000_000f) temporaryReadback else us
        }
        override fun setGain(value: Float) = Unit
        override fun setPixelFormat(format: PixelFormat) = Unit
        override fun setRoi(roi: Roi) = Unit
        override fun resetRoi() = Unit
        override fun recycleBuffer(buf: ByteArray) = Unit
    }
    private val callback = object : FrameCallback { override fun onFrame(frame: FrameData) = Unit }

    @Test fun handoffDrainsPhysicalPulseBeforeSlewAndRestoresShortGuideExposureAfterCapture() = runTest {
        val events = mutableListOf<String>()
        val camera = CameraFixture().apply { currentExposureUs = 100_000f }
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        val runner = GuideTaskRunner(this, { d, _ -> events += "start-$d" }, { d ->
            delay(250)
            events += "stop-$d"
        })
        runner.launch {
            try { pulse(MountDirection.EAST, 2000); pulse(MountDirection.NORTH, 2000) }
            finally { events += "pulse-cleanup" }
        }
        runCurrent()
        val loan = GuideHandoff(camera, true, acquisition) { camera }
        assertTrue(loan.prepare(runner))
        events += "slew"
        assertFalse(runner.busy)
        assertTrue(loan.ready())
        assertEquals(1_000_000f, camera.currentExposureUs, 0f)
        events += "captured"
        assertTrue(loan.restorePreview())
        events += "restored"
        assertTrue(loan.restorePreview())
        assertEquals(100_000f, camera.currentExposureUs, 0f)
        assertEquals(2, camera.starts)
        assertEquals(2, camera.stops)
        assertEquals(listOf("start-EAST", "stop-EAST", "pulse-cleanup", "slew", "captured", "restored"), events)
    }

    @Test fun sdkMicrosecondRoundingIsAcceptedButLargerErrorsCannotAuthorizeMotion() = runTest {
        for (readback in listOf(999_999f, 1_000_001f, 999_000f, 100_000f)) {
            val camera = CameraFixture().apply { currentExposureUs = 100_000f; temporaryReadback = readback }
            val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
            acquisition.requested = true
            val loan = GuideHandoff(camera, true, acquisition) { camera }
            val runner = GuideTaskRunner(this, { _, _ -> fail("Unexpected pulse") }, { fail("Unexpected stop") })
            assertEquals(readback in 999_999f..1_000_001f, loan.prepare(runner))
            assertTrue(loan.restorePreview())
            assertEquals(100_000f, camera.currentExposureUs, 0f)
        }
    }

    @Test fun idlePreviewDoesNotTouchTheGuiderAndOnlyConfirmedLongExposuresAreShortened() = runTest {
        val camera = CameraFixture()
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        val runner = GuideTaskRunner(this, { _, _ -> fail("Unexpected guide pulse") }, { fail("Unexpected guide stop") })
        val idle = GuideHandoff(camera, false, acquisition) { camera }
        assertTrue(idle.prepare(runner))
        assertTrue(idle.restorePreview())
        assertEquals(0, camera.starts)
        assertEquals(0, camera.stops)
        camera.currentExposureUs = 200_000f
        assertFalse(GuideHandoff(camera, false, acquisition) { camera }.prepare(runner))
        assertEquals(0, camera.stops)
        camera.currentExposureUs = 5_000_000f
        val longExposure = GuideHandoff(camera, false, acquisition) { camera }
        assertTrue(longExposure.prepare(runner))
        assertEquals(1_000_000f, camera.currentExposureUs, 0f)
        assertTrue(longExposure.restorePreview())
        assertEquals(5_000_000f, camera.currentExposureUs, 0f)
        assertFalse(runner.busy)
    }

    @Test fun laterExposureChangesAndReplacementDevicesAreNeverOverwritten() = runTest {
        val original = CameraFixture().apply { currentExposureUs = 200_000f }
        val replacement = CameraFixture().apply { currentExposureUs = 750_000f }
        var current = original
        val acquisition = GuideAcquisition(Mutex(), { current }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        val runner = GuideTaskRunner(this, { _, _ -> fail() }, { fail() })
        val loan = GuideHandoff(original, true, acquisition) { current }
        assertTrue(loan.prepare(runner))
        original.currentExposureUs = 600_000f
        assertFalse(loan.ready())
        assertFalse(loan.restorePreview())
        assertEquals(600_000f, original.currentExposureUs, 0f)
        original.currentExposureUs = 1_000_000f
        current = replacement
        assertFalse(loan.restorePreview())
        assertEquals(0, replacement.starts)
        assertEquals(0, replacement.stops)
        assertEquals(750_000f, replacement.currentExposureUs, 0f)
        current = original
        loan.invalidate()
        assertFalse(loan.restorePreview())
        assertEquals(1_000_000f, original.currentExposureUs, 0f)
    }

    @Test fun cancelWhilePausingKeepsTheReservationUntilPulseStopReturns() = runTest {
        val camera = CameraFixture().apply { currentExposureUs = 200_000f }
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        val stop = CompletableDeferred<Unit>()
        val runner = GuideTaskRunner(this, { _, _ -> }, { stop.await() })
        runner.launch { pulse(MountDirection.NORTH, 1000) }
        runCurrent()
        val loan = GuideHandoff(camera, true, acquisition) { camera }
        var slews = 0
        val task = async { if (loan.prepare(runner)) slews++ }
        runCurrent()
        task.cancel()
        runCurrent()
        assertFalse(task.isCompleted)
        assertTrue(runner.busy)
        stop.complete(Unit)
        advanceUntilIdle()
        assertTrue(task.isCancelled)
        assertFalse(runner.busy)
        assertEquals(0, camera.starts)
        assertEquals(0, slews)
        assertTrue(GuideHandoff(camera, true, acquisition) { camera }.prepare(runner))
    }

    @Test fun failedAxisStopCannotBecomeSuccessfulHandoffEvenIfThePulseJobHandlesIt() = runTest {
        val camera = CameraFixture()
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        val runner = GuideTaskRunner(this, { _, _ -> }, { error("Stop unconfirmed") })
        runner.launch {
            try { pulse(MountDirection.EAST, 3000) }
            catch (_: IllegalStateException) { }
        }
        runCurrent()
        try {
            GuideHandoff(camera, true, acquisition) { camera }.prepare(runner)
            fail("Failed physical stop must inhibit slewing")
        } catch (error: IllegalStateException) { assertEquals("Stop unconfirmed", error.message) }
        assertFalse(runner.busy)
        assertEquals(0, camera.stops)
    }

    @Test fun cancellingAnIdleBorrowDoesNotOverrideTheLaterPreviewStop() = runTest {
        val camera = CameraFixture().apply { currentExposureUs = 4_000_000f }
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        val loan = GuideHandoff(camera, false, acquisition) { camera }
        assertTrue(loan.prepare(GuideTaskRunner(this, { _, _ -> fail() }, { fail() })))
        acquisition.requested = false
        assertFalse(loan.restorePreview())
        assertEquals(4_000_000f, camera.currentExposureUs, 0f)
        assertTrue(camera.isCaptureStopped)
        assertEquals(1, camera.starts)
    }

    @Test fun stoppedExposureStaysStoppedAfterParameterChanges() = runTest {
        val camera = CameraFixture(); var retired = 0; var published = true
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, { retired++ }, { published = it })
        acquisition.reconcile(camera)
        acquisition.update(camera) { it!!.setExposureTime(500000f) }
        assertFalse(camera.isCapturing.value); assertFalse(published)
        assertEquals(0, camera.starts); assertEquals(500000f, camera.currentExposureUs, .01f)
        assertEquals(2, retired)
    }

    @Test fun stopDuringParameterWritePreventsTheQueuedRestart() = runTest {
        val camera = CameraFixture()
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        acquisition.update(camera) { assertFalse(it!!.isCapturing.value); acquisition.requested = false; it.setExposureTime(250000f) }
        assertFalse(camera.isCapturing.value); assertEquals(0, camera.starts)
    }

    @Test fun runningExposureRestartsOnlyAfterACompletedSettingWrite() = runTest {
        val camera = CameraFixture()
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        acquisition.update(camera) { assertFalse(it!!.isCapturing.value); it.setExposureTime(250000f) }
        assertTrue(camera.isCapturing.value); assertEquals(1, camera.starts)
    }

    @Test fun stopWhileTheSdkIsStartingStillStopsThatCapture() = runTest {
        val camera = CameraFixture().apply { isCapturing.value = false }
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true; camera.onStart = { acquisition.requested = false }
        acquisition.reconcile(camera)
        assertFalse(camera.isCapturing.value); assertEquals(1, camera.stops)
    }

    @Test fun cameraReplacementCannotRestartOrWriteTheOldSession() = runTest {
        val camera = CameraFixture(); var current: Camera? = camera; var active = false
        val acquisition = GuideAcquisition(Mutex(), { current }, { it.startCapture(callback) }, {}, { active = it })
        acquisition.requested = true
        acquisition.update(camera) { current = CameraFixture() }
        assertEquals(0, camera.starts)
        assertTrue(active)
        var writes = 0
        assertFalse(acquisition.update(camera) { writes++ }); assertEquals(0, writes)
    }

    @Test fun failedPhysicalStopPreventsWritesAndKeepsTheRunningStateVisible() = runTest {
        val camera = CameraFixture().apply { refusesStop = true }; var active = false; var writes = 0
        val acquisition = GuideAcquisition(Mutex(), { camera }, {}, {}, { active = it })
        try { acquisition.update(camera) { writes++ }; fail("Stop failure was ignored") } catch (_: IllegalStateException) { }
        assertTrue(active); assertEquals(0, writes)
    }

    @Test fun allPulsesFinishBeforeExposureIsRestarted() = runTest {
        val camera = CameraFixture(); val events = mutableListOf<String>()
        val acquisition = GuideAcquisition(Mutex(), { camera }, {
            events += "exposure"; it.startCapture(callback)
        }, { events += "retire" }, {})
        acquisition.requested = true
        acquisition.withMotion(camera) {
            assertTrue(camera.isCaptureStopped)
            events += "RA"; events += "RA-stop"; events += "DEC"; events += "DEC-stop"
            assertFalse(camera.isCapturing.value)
        }
        assertEquals(listOf("retire", "RA", "RA-stop", "DEC", "DEC-stop", "exposure"), events)
        assertTrue(camera.isCapturing.value)
    }

    @Test fun anAliveReaderPreventsAnyMountPulseEvenWhenCapturingFlagIsFalse() = runTest {
        val camera = CameraFixture().apply { readerStillRunning = true }
        var pulses = 0
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        try { acquisition.withMotion(camera) { pulses++ }; fail("Reader shutdown was ignored") }
        catch (_: IllegalStateException) { }
        assertEquals(0, pulses); assertEquals(0, camera.starts)
    }

    @Test fun aStopDuringMotionCannotRestartExposure() = runTest {
        val camera = CameraFixture()
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        acquisition.withMotion(camera) { acquisition.requested = false }
        assertEquals(0, camera.starts); assertTrue(camera.isCaptureStopped)
    }

    @Test fun failedMotionOrPhysicalStopCannotResumeExposure() = runTest {
        val camera = CameraFixture()
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        try { acquisition.withMotion(camera) { error("Physical mount stop could not be confirmed") }; fail("Stop failure ignored") }
        catch (_: IllegalStateException) { }
        assertFalse(acquisition.requested); assertTrue(camera.isCaptureStopped); assertEquals(0, camera.starts)
    }

    @Test fun cancelledMotionResumesPreviewOnlyAfterItsStopCleanup() = runTest {
        val camera = CameraFixture(); val events = mutableListOf<String>()
        val acquisition = GuideAcquisition(Mutex(), { camera }, { events += "exposure"; it.startCapture(callback) }, {}, {})
        acquisition.requested = true
        try {
            acquisition.withMotion(camera) {
                try { throw kotlinx.coroutines.CancellationException("User stopped guiding") }
                finally { events += "mount-stopped" }
            }
        } catch (_: kotlinx.coroutines.CancellationException) { }
        assertEquals(listOf("mount-stopped", "exposure"), events)
        assertTrue(camera.isCapturing.value)
    }
}
