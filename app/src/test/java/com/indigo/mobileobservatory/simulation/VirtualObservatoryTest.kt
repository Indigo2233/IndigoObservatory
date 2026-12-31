package com.indigo.mobileobservatory.simulation

import com.indigo.mobileobservatory.accessories.cover.CalibratorState
import com.indigo.mobileobservatory.accessories.cover.CoverState
import com.indigo.mobileobservatory.accessories.power.DewHeaterMode
import com.indigo.mobileobservatory.accessories.focuser.AutofocusMeter
import com.indigo.mobileobservatory.accessories.focuser.AutofocusPhase
import com.indigo.mobileobservatory.accessories.focuser.AutofocusSettings
import com.indigo.mobileobservatory.accessories.focuser.FocusCurveModel
import com.indigo.mobileobservatory.accessories.focuser.runAutofocusSweep
import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.astro.EquatorialEpoch
import com.indigo.mobileobservatory.astro.RefractionParameters
import com.indigo.mobileobservatory.astrometry.SolvedImageWcs
import com.indigo.mobileobservatory.camera.*
import com.indigo.mobileobservatory.guide.*
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.withPlanetTrackingMount
import com.indigo.mobileobservatory.planet.PlanetFraming
import com.indigo.mobileobservatory.planet.PlanetTracker
import com.indigo.mobileobservatory.polar.*
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.util.zip.GZIPInputStream

class VirtualObservatoryTest {
    private var time = 1_793_232_000_000L
    private fun model() = VirtualObservatory { time }.apply { driftPxPerSecond = 0.0; setPoleError(.8, .6) }

    @Test fun threePointGeometryRecoversTheSpecifiedPolarAxis() {
        val model = model()
        val points = (0..2).map { index ->
            if (index > 0) { model.start(MountDirection.EAST, false); time += 4000; model.stop() }
            val snapshot = model.snapshot()
            PolarSolvePoint(snapshot.center.raDeg, snapshot.center.decDeg, snapshot.at)
        }
        val result = PolarAlignmentCalculator.determine(points, model.site, RefractionParameters(pressureHPa = 0.0)).initial
        assertEquals(.8, result.azimuthErrorDeg, .01)
        assertEquals(.6, result.altitudeErrorDeg, .01)
    }

    @Test fun physicalPoleAdjustmentChangesTheCorrectionMeasurement() {
        val model = model()
        val points = (0..2).map { index ->
            if (index > 0) { model.start(MountDirection.EAST, false); time += 4000; model.stop() }
            model.snapshot().let { PolarSolvePoint(it.center.raDeg, it.center.decDeg, it.at) }
        }
        val initial = PolarAlignmentCalculator.determine(points, model.site, RefractionParameters(pressureHPa = 0.0))
        model.adjustPole(-.4, -.3)
        val frame = model.snapshot()
        val estimate = ContinuousPolarErrorEstimator.estimate(initial, PolarSolvePoint(frame.center.raDeg, frame.center.decDeg, frame.at),
            initial.initial.azimuthErrorDeg, initial.initial.altitudeErrorDeg)
        assertTrue(estimate.success)
        val actual = model.poleError()
        assertEquals(actual.first, estimate.azimuthErrorDeg, .03)
        assertEquals(actual.second, estimate.altitudeErrorDeg, .03)
    }

    @Test fun reversingDeclinationConsumesBacklashBeforeMotion() {
        val model = model()
        val start = model.snapshot()
        model.start(MountDirection.NORTH, true, 1000); time += 1000; model.stop()
        val slack = model.snapshot()
        assertEquals(start.y, slack.y, .1)
        model.start(MountDirection.NORTH, true, 1000); time += 1000; model.stop()
        assertTrue(kotlin.math.abs(model.snapshot().y - slack.y) > .5)
    }

    @Test fun pulseDeadlineAndStopBothBoundMotion() {
        val model = model()
        model.start(MountDirection.EAST, true, 100); time += 100
        val end = model.coordinates()
        time += 10_000
        assertEquals(end.raDeg, model.coordinates().raDeg, .000001)
        model.start(MountDirection.EAST, true); time += 50; model.stop()
        val stopped = model.coordinates()
        time += 10_000
        assertEquals(stopped.raDeg, model.coordinates().raDeg, .000001)
    }

    @Test fun hiddenStarsAndFailedSolvesCanBeRestored() {
        val model = model()
        model.failedSolvesRemaining = 2
        assertTrue(model.consumeSolveFailure()); assertTrue(model.consumeSolveFailure()); assertFalse(model.consumeSolveFailure())
        model.starsVisible = false; assertTrue(model.consumeSolveFailure())
        model.starsVisible = true; assertFalse(model.consumeSolveFailure())
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun mainPlanetFramesCalibrateAndRecenterWithShortVirtualPulses() = runTest {
        val model = VirtualObservatory { time + testScheduler.currentTime }
        val w = VirtualObservatory.WIDTH
        val h = VirtualObservatory.HEIGHT
        val blank = ByteArray(w * h) { 20 }
        val pixels = ByteArray(w * h)
        val camera = VirtualCamera(model, blank, "main").apply { showTrackingPlanet = true }
        val guideCamera = VirtualCamera(model, blank, "guide")
        val telescope = VirtualMountSession(model)
        val detector = PlanetTracker()
        var frameId = 0L
        fun observe() = (1..3).map {
            camera.render(model.snapshot(), pixels)
            detector.measure(FrameData(pixels, w, h, PixelFormat.MONO8, ++frameId, frameId))
        }.last()!!
        try {
            withPlanetTrackingMount(telescope::motionStatus, telescope::setMoveRate,
                telescope::startGuidePulse, telescope::stopMove, sameConnection = { true }, checkOwner = {}) { session ->
                val cal = session.calibrate(measure = {
                    // Five successive frames at the virtual camera's default 500 ms exposure.
                    kotlinx.coroutines.delay(2500)
                    val disk = observe()
                    GuideVector(disk.x.toFloat(), disk.y.toFloat())
                })
                var disk = observe()
                val center = checkNotNull(PlanetFraming.correction(w, h, disk))
                var steps = 0
                while (PlanetFraming.correction(w, h, disk) != null && steps++ < 160) {
                    assertTrue(session.correct(cal, (disk.x - center.x).toFloat(), (disk.y - center.y).toFloat()))
                    disk = observe()
                }
                assertNull("steps=$steps position=$disk", PlanetFraming.correction(w, h, disk))
            }
            assertFalse(camera.recordsLiveViewAsScience)
            assertTrue(guideCamera.render(model.snapshot()).all { it == 20.toByte() })
            camera.showTrackingPlanet = false
            assertTrue(camera.render(model.snapshot()).all { it == 20.toByte() })
        } finally {
            camera.close()
            guideCamera.close()
        }
    }

    @Test fun recordedImageAndVirtualMountCompleteRealCalibration() = runTest {
        val model = VirtualObservatory { time }
        val pixels = GZIPInputStream(requireNotNull(javaClass.getResourceAsStream("/guide/imx585-field.raw8.gz"))).use { it.readBytes() }
        // Use the same CFA-cell luminance conversion as the interactive session.
        for (y in 0 until 768 step 2) for (x in 0 until 1024 step 2) {
            val indices = listOf(y*1024+x, y*1024+x+1, (y+1)*1024+x, (y+1)*1024+x+1)
            val value = indices.sumOf { pixels[it].toInt() and 255 } / 4
            indices.forEach { pixels[it] = value.toByte() }
        }
        val camera = VirtualCamera(model, pixels, "test")
        val module = GuideModule()
        // The fixture moves at 4/6 px/s. Fixed 500 ms pulses provide enough
        // samples on both axes for the residual/backlash checks below.
        val result = GuideCalibrator(GuideCalibrationConfig(initialPulseMs = 500), pulse = { direction, ms ->
            model.start(direction, true, ms); time += ms; model.stop()
        }, measure = {
            // Match a 2 s guide exposure plus processing, including drift between pulses.
            time += 2_200
            module.usableStars(module.detectStars(FrameData(camera.render(model.snapshot()), 1024, 768, PixelFormat.MONO8, 0, time)))
        }).run().calibration
        assertTrue("calibration=$result", result.eastSteps >= 7 && result.northSteps >= 7)
        assertEquals(4f, result.eastRatePxPerSec, .3f)
        assertEquals(6f, result.northRatePxPerSec, .3f)
        assertTrue(result.fitResidualPx < .5f)
        assertEquals(1800f, result.decBacklashMs.toFloat(), 500f)
        camera.close()
    }

    @Test fun slewErrorIsCalibratedBySyncForIterativeCentering() {
        val model = model().apply {
            slewErrorRaArcsec = 180.0
            slewErrorDecArcsec = -140.0
        }
        val targetJ2000 = EquatorialCoordinates(83.822, -5.391)
        val at = java.time.Instant.ofEpochMilli(time)
        val (targetRaH, targetDec) = EquatorialEpoch.j2000DegToJnowHours(targetJ2000.raDeg, targetJ2000.decDeg, at)
        val targetJnow = MountCoordinates(targetRaH, targetDec)

        model.slew(targetJnow)
        val firstShot = model.snapshot().center
        val initialSepArcmin = separationArcmin(targetJ2000, firstShot)
        assertTrue("Expected ~3.8' initial offset, got $initialSepArcmin'", initialSepArcmin in 3.0..4.5)

        val (solvedRaH, solvedDec) = EquatorialEpoch.j2000DegToJnowHours(firstShot.raDeg, firstShot.decDeg, at)
        model.sync(MountCoordinates(solvedRaH, solvedDec))
        model.slew(targetJnow)
        val centered = model.snapshot().center
        val finalSepArcmin = separationArcmin(targetJ2000, centered)
        assertTrue("Expected calibrated centering < 0.05', got $finalSepArcmin'", finalSepArcmin < 0.05)
    }

    private fun separationArcmin(a: EquatorialCoordinates, b: EquatorialCoordinates): Double {
        val dRa = (((b.raDeg - a.raDeg + 540.0) % 360.0) - 180.0) * kotlin.math.cos(Math.toRadians(a.decDeg))
        val dDec = b.decDeg - a.decDeg
        return kotlin.math.hypot(dRa, dDec) * 60.0
    }

    @Test fun focuserBacklashFilterOffsetAndDefocusDriveHyperbolicAutofocus() = runTest {
        val model = VirtualObservatory { time }.apply {
            driftPxPerSecond = 0.0
            bestFocusPosition = 20_000
            focuserBacklashSteps = 20
            setFocuserPositionDirect(20_080)
        }
        // Verify backlash consumption on direction reversal.
        model.moveFocuserStepTo(20_100)
        assertEquals(20_100, model.focuserOpticalPosition())
        model.moveFocuserStepTo(20_090)
        assertEquals(20_100, model.focuserOpticalPosition())
        model.moveFocuserStepTo(20_060)
        assertEquals(20_080, model.focuserOpticalPosition())

        // Reset to L filter (offset 0) and verify end-to-end Rust hyperbolic autofocus on real star field.
        model.setFilterSlot(0)
        model.setFocuserPositionDirect(20_080)
        val pixels = GZIPInputStream(requireNotNull(javaClass.getResourceAsStream("/guide/imx585-field.raw8.gz"))).use { it.readBytes() }
        for (y in 0 until 768 step 2) for (x in 0 until 1024 step 2) {
            val indices = listOf(y * 1024 + x, y * 1024 + x + 1, (y + 1) * 1024 + x, (y + 1) * 1024 + x + 1)
            val value = indices.sumOf { pixels[it].toInt() and 255 } / 4
            indices.forEach { pixels[it] = value.toByte() }
        }
        val camera = VirtualCamera(model, pixels, "af-test")
        val meter = AutofocusMeter()
        try {
            val result = runAutofocusSweep(
                origin = model.focuserPosition(),
                limits = 0..60_000,
                settings = AutofocusSettings(stepSize = 40, offsetSteps = 4, framesPerPosition = 1),
                move = { pos -> model.moveFocuserStepTo(pos) },
                measureFrame = {
                    val rendered = camera.render(model.snapshot())
                    val snapshot = CameraCfaLayout.Snapshot(
                        FrameData(rendered, VirtualObservatory.WIDTH, VirtualObservatory.HEIGHT, PixelFormat.MONO8, 0, time),
                        null
                    )
                    meter.measure(snapshot) {}
                },
                publish = {}
            )
            assertEquals(AutofocusPhase.COMPLETE, result.phase)
            assertEquals(FocusCurveModel.HYPERBOLIC, result.fit!!.model)
            assertTrue("Expected R^2 > 0.90, got ${result.fit!!.rSquared}", result.fit!!.rSquared > 0.90)
            // With 20-step backlash and inward sweep, the optical optimum is reached near 20_000 - 20 = 19_980.
            val opticalAtTarget = model.focuserOpticalPosition()
            assertTrue("Expected optical focus near 20000, got $opticalAtTarget", kotlin.math.abs(opticalAtTarget - 20_000) <= 20)

            // Switching to Ha (slot 4, offset +35) shifts effective best focus by +35 steps.
            model.setFilterSlot(4)
            assertEquals(20_035, model.effectiveBestFocus())
        } finally {
            camera.close()
        }
    }

    @Test fun coverFlatPanelRotatorAndCameraCapabilitiesCoupling() = runTest {
        val model = model()
        val w = VirtualObservatory.WIDTH
        val h = VirtualObservatory.HEIGHT
        val sky = ByteArray(w * h) { 20 }
        // Put a bright marker star off-center to verify rotation.
        sky[200 * w + 300] = 240.toByte()
        val camera = VirtualCamera(model, sky, "cap-test")
        val cover = VirtualCoverCalibratorController(model)
        val rotator = VirtualRotatorController(model)
        val filterWheel = VirtualFilterWheelController(model)
        val focuser = VirtualFocuserController(model)
        try {
            // Closed cover with flat lamp off produces dark frame and blocks plate solving.
            model.coverOpen = false
            model.flatBrightness = 0
            assertTrue(model.consumeSolveFailure())
            val dark = camera.render(model.snapshot())
            assertTrue(dark.all { (it.toInt() and 255) == 16 })

            // Closed cover with flat lamp on produces vignetted flat frame.
            cover.setBrightness(200)
            assertEquals(CalibratorState.READY, cover.calibratorState.value)
            val flat = camera.render(model.snapshot())
            val centerAdu = flat[(h / 2) * w + (w / 2)].toInt() and 255
            val cornerAdu = flat[0].toInt() and 255
            assertTrue("Expected bright flat center, got $centerAdu", centerAdu > 150)
            assertTrue("Expected vignetting center($centerAdu) > corner($cornerAdu)", centerAdu > cornerAdu)

            // Open cover restores star visibility.
            model.coverOpen = true
            cover.calibratorOff()
            assertEquals(CalibratorState.OFF, cover.calibratorState.value)
            assertFalse(model.consumeSolveFailure())

            // Camera capabilities operate.
            assertTrue(camera.setUsbBandwidth(60))
            assertEquals(60, camera.currentUsbBandwidth)
            camera.setHeaterLevel(80)
            assertEquals(80, camera.heaterLevel.value)
            camera.setOffset(25f)
            assertEquals(25f, camera.currentOffset, 0.01f)
            assertEquals(CoverState.OPEN, cover.coverState.value)
            assertEquals(6, filterWheel.slotNames.value.size)
            assertTrue(focuser.isConnected.value)
            assertTrue(rotator.isConnected.value)
        } finally {
            camera.close()
            cover.destroy()
            rotator.destroy()
            filterWheel.destroy()
            focuser.destroy()
        }
    }

    @Test fun virtualPowerBoxControlsAndDynamicTelemetry() {
        val powerBox = VirtualPowerBoxController()
        try {
            assertTrue(powerBox.isConnected.value)
            val caps = requireNotNull(powerBox.capabilities.value)
            assertEquals(4, caps.dcOutputs.size)
            assertEquals(4, caps.usbOutputs.size)
            assertEquals(2, caps.dewHeaters.size)
            val initialCurrent = requireNotNull(powerBox.telemetry.value?.outputCurrentA)

            powerBox.setDcOutput(2, true)
            assertEquals(true, powerBox.telemetry.value?.dcOutputs?.get(2))
            val afterDcCurrent = requireNotNull(powerBox.telemetry.value?.outputCurrentA)
            assertTrue("Expected current increase after enabling DC3: $initialCurrent -> $afterDcCurrent", afterDcCurrent > initialCurrent)

            powerBox.setDewMode(1, DewHeaterMode.MANUAL_PWM)
            powerBox.setDewPower(1, 80)
            val heater1 = requireNotNull(powerBox.telemetry.value?.dewHeaters?.get(1))
            assertEquals(DewHeaterMode.MANUAL_PWM, heater1.mode)
            assertTrue(heater1.enabled)
            assertEquals(80.0, heater1.outputValue, 0.01)

            powerBox.setUsbMasterEnabled(false)
            assertEquals(false, powerBox.telemetry.value?.usbMasterEnabled)
            assertTrue(powerBox.telemetry.value?.usbOutputs?.all { !it } == true)
        } finally {
            powerBox.destroy()
        }
        assertFalse(powerBox.isConnected.value)
        assertEquals(null, powerBox.telemetry.value)
    }

    @Test fun virtualSessionWcsMatrixMatchesRotatorPositionAngle() {
        val scale = VirtualObservatory.SCALE_ARCSEC / 3600.0
        for (rotDeg in listOf(0.0, 35.0, 127.5, 240.0, 350.0)) {
            val rad = Math.toRadians(rotDeg)
            val cosR = kotlin.math.cos(rad)
            val sinR = kotlin.math.sin(rad)
            val header = mapOf(
                "CTYPE1" to "RA---TAN",
                "CTYPE2" to "DEC--TAN",
                "CRVAL1" to "83.822",
                "CRVAL2" to "-5.391",
                "CRPIX1" to "512.5",
                "CRPIX2" to "384.5",
                "CD1_1" to (scale * cosR).toString(),
                "CD1_2" to (-scale * sinR).toString(),
                "CD2_1" to (-scale * sinR).toString(),
                "CD2_2" to (-scale * cosR).toString()
            )
            val wcs = requireNotNull(SolvedImageWcs.parse(header, VirtualObservatory.WIDTH, VirtualObservatory.HEIGHT))
            val pa = wcs.centeredFootprint().positionAngleDeg
            val diff = kotlin.math.abs(Math.IEEEremainder(pa - rotDeg, 360.0))
            assertTrue("Expected PA=$rotDeg deg, got $pa deg (diff=$diff)", diff < 0.1)
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun queuedRelativeClicksAccumulateOnlyWhileTheirTargetIsValid() = runTest {
        val model = model().apply { setFocuserPositionDirect(500) }
        val focuser = VirtualFocuserController(model, StandardTestDispatcher(testScheduler))
        try {
            focuser.moveRelative(10)
            focuser.moveRelative(10)
            testScheduler.advanceUntilIdle()
            assertEquals(520, model.focuserPosition())

            var granted = true
            focuser.moveRelative(100) { granted }
            granted = false
            focuser.moveRelative(-10)
            testScheduler.advanceUntilIdle()
            assertEquals(510, model.focuserPosition())

            focuser.moveRelative(100)
            focuser.halt()
            focuser.moveRelative(-10)
            testScheduler.advanceUntilIdle()
            assertEquals(500, model.focuserPosition())
        } finally {
            focuser.destroy()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun replacedFocuserJobCannotReportIdleOrMoveTheNewJob() = runTest {
        val model = model().apply { setFocuserPositionDirect(0) }
        val focuser = VirtualFocuserController(model, StandardTestDispatcher(testScheduler))
        try {
            focuser.moveTo(100)
            testScheduler.runCurrent()
            focuser.moveTo(500)
            testScheduler.runCurrent() // run the old job's cancellation handler
            assertTrue(focuser.isMoving.value)
            testScheduler.advanceTimeBy(110)
            assertTrue(focuser.isMoving.value)
            assertTrue(focuser.currentPosition.value in 1..499)
            testScheduler.advanceUntilIdle()
            assertFalse(focuser.isMoving.value)
            assertEquals(500, model.focuserPosition())
            focuser.setZero { false }
            assertEquals(500, model.focuserPosition())
            focuser.moveTo(1_000)
            testScheduler.advanceTimeBy(100)
            val halted = model.focuserPosition()
            focuser.halt()
            testScheduler.advanceUntilIdle()
            assertEquals(halted, model.focuserPosition())
            assertFalse(focuser.isMoving.value)
        } finally {
            focuser.destroy()
        }
    }

    @Test fun zeroCalibrationBacklashFilterSlotsAndFrozenSnapshotSemantics() {
        val model = model().apply {
            bestFocusPosition = 20_000
            focuserBacklashSteps = 25
            setFocuserPositionDirect(20_040)
            rotatorAngleDeg = 42.0
        }
        val focuser = VirtualFocuserController(model)
        val rotator = VirtualRotatorController(model)
        val filterWheel = VirtualFilterWheelController(model)
        try {
            // Focuser initializes backlash from model and syncs updates back.
            assertEquals(25, focuser.eafInfo.value?.backlashSteps)
            focuser.setBacklash(35, 1)
            assertEquals(35, model.focuserBacklashSteps)
            assertEquals(1, model.focuserBacklashDirection)
            assertEquals(35, focuser.eafInfo.value?.backlashSteps)
            assertEquals(1, focuser.eafInfo.value?.backlashDirection)

            // With direction=1, outward reversal absorbs backlash instead of inward reversal.
            model.setFocuserPositionDirect(20_040)
            model.moveFocuserStepTo(20_050)
            assertEquals(20_040, model.focuserOpticalPosition())
            model.moveFocuserStepTo(20_090)
            assertEquals(20_055, model.focuserOpticalPosition())
            model.moveFocuserStepTo(20_030)
            assertEquals(20_030, model.focuserOpticalPosition())
            focuser.setBacklash(25, 0)
            model.setFocuserPositionDirect(20_040)

            // Focuser setZero redefines encoder coordinate without changing optical defocus.
            val defocusBeforeZero = model.effectiveDefocusSteps()
            assertEquals(40.0, defocusBeforeZero, 0.01)
            focuser.setZero()
            assertEquals(0, focuser.currentPosition.value)
            assertEquals(0, model.focuserPosition())
            assertEquals(defocusBeforeZero, model.effectiveDefocusSteps(), 0.01)

            // Rotator setZero redefines reported angle to 0 without jumping optical angle.
            rotator.setZero()
            assertEquals(0.0, rotator.angle.value, 0.01)
            assertEquals(42.0, model.rotatorAngleDeg, 0.01)

            // Filter slots beyond the 6-slot offset table keep their slot index and use 0 offset.
            filterWheel.setSlotCount(8)
            model.setFilterSlot(7)
            assertEquals(7, model.filterSlot())
            assertEquals(model.bestFocusPosition, model.effectiveBestFocus())

            // Snapshot freezes optical state at exposure midpoint.
            val snap = model.snapshot()
            model.rotatorAngleDeg = 180.0
            model.coverOpen = false
            model.starsVisible = false
            assertEquals(42.0, snap.rotatorAngleDeg, 0.01)
            assertTrue(snap.coverOpen)
            assertTrue(snap.starsVisible)
        } finally {
            focuser.destroy()
            rotator.destroy()
            filterWheel.destroy()
        }
    }
}
