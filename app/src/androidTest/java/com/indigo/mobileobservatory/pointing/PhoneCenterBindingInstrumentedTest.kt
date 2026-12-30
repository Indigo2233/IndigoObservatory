package com.indigo.mobileobservatory.pointing

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.mount.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Real calibration storage, Rust projection and Host motion runner. Only a loopback mount is used. */
class PhoneCenterBindingInstrumentedTest {
    private class Replay {
        val task = AuxiliaryCenterTask("phone-${System.nanoTime()}", "Phone replay", 10.0, 20.0,
            "JNOW", null, null, eyepiece = true, handoff = false, phone = true)
        val context = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = File(cacheDir, task.id)
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("${task.id}-$name", mode)
        }
        val repository = PointingRepository(context)
        val site = ObserverSite(30.0, -30.0)
        val gate = MotionGate()
        val field = VerificationField(circleDiameterDeg = 1.0)
        val calibration: OpticalCalibration
        var current = true
        var releases = 0
        var captures = 0
        private val source = OpticalIdentity("phone", "0/2", "phone")
        private val geometry = CameraGeometry(640, 480, parity = ImageParity.NORMAL,
            intrinsicsFingerprint = "lens/rear-image-axes-v2")

        init {
            PhoneSiteProvider.saveSite(context, site)
            val pairs = listOf(pair(0), pair(1))
            calibration = OpticalCalibrationFitter.fit(pairs.first(), pairs.last())
            repository.saveValidated(calibration, pairs)
        }

        fun pair(index: Int): CalibrationPair {
            val ra = 100.0 + index * 50.0
            val stamp = ObservationStamp(1_700_000_000_000L + index * 5000, 10_000L + index * 5000, 100, 1)
            return CalibrationPair(observation("pair-$index", stamp, SkyDirection(ra, 20.0)),
                OpticalObservation("star-$index", primaryTelescopeAxis, stamp, SkyDirection(ra, 19.5),
                    null, null, .02, OpticalObservationKind.CENTERED_STAR))
        }

        private fun observation(id: String, stamp: ObservationStamp, center: SkyDirection) =
            OpticalObservation(id, source, stamp, center, SkyPose.fromSolution(center, 0.0),
                geometry, .01, OpticalObservationKind.PHONE_PLATE, acquisitionDeviceId = "phone/0/2")

        var latest: Pair<Long, SkyPose>? = null

        fun binding(
            revision: MountModelRevision = MountModelRevision(1, 1, 1, "test"),
            transform: (Int, PhoneSkySolveResult) -> PhoneSkySolveResult = { _, shot -> shot }
        ) = PhoneCenterBinding(context, task, revision, site, field.circleDiameterDeg, repository,
            checkNotNull(repository.phoneMountFor(calibration)), "live", gate, currentPose = { latest }, isCurrent = { current },
            expose = {
                val index = captures++
                delay(140)
                val stamp = ObservationStamp(System.currentTimeMillis() - 60, SystemClock.elapsedRealtime() - 60, 100, 1)
                val center = SkyDirection(150.0, if (index < 2) 20.0 else 20.5, SkyEpoch.JNOW).j2000(stamp.utcMidpointMs)
                val o = observation("exposure-$index", stamp, center)
                val sensor = SkyPoseFrames.j2000ToTrueEnu(checkNotNull(o.pose), stamp.utcMidpointMs, site)
                latest = stamp.elapsedMidpointMs to sensor
                transform(index, PhoneSkySolveResult(true, "ok", skySolution = WideFieldSolveResult(true, "ok"),
                    observation = o, exposureMotionDeg = .002, handEyeSample = HandEyeSample(o, sensor,
                        stamp.utcMidpointMs, stamp.elapsedMidpointMs, site, "live")))
            }, onRelease = { releases++ })
    }

    private suspend fun runCenter(obscured: Boolean) {
        PrecisionGotoVerificationInstrumentedTest().withMount { module, fake ->
            val replay = Replay()
            fake.followSlews = true
            val binding = replay.binding(module.modelRevision.value) { index, shot ->
                if (obscured && index == 1) PhoneSkySolveResult(false, "occluded") else shot
            }
            val session = AuxiliaryCenterSession(binding.task, binding.revision, binding.site, binding.fieldDiameterDeg,
                prepare = { binding.validate() }, validate = binding::validate, measure = binding::measure,
                restoreGuiding = { error("No guide handoff") }, release = { binding.release() },
                beforeSlew = { binding.beforeSlew(); replay.repository.invalidateCurrentDirections() })
            assertTrue(module.startAuxiliaryCenter(session))
            val result = withTimeout(30_000) {
                val finished = module.precisionGotoProgress.first { it.auxiliary == binding.task && !it.isActive }
                module.motionState.first { !it.isActive }
                finished
            }
            val commands = synchronized(fake.events) { fake.events.toList() }
            assertFalse(commands.any { it == ":CM#" || it.startsWith(":Mg") })
            assertNull(module.fieldSyncFields.value)
            assertEquals(1, replay.releases)
            if (obscured) {
                assertEquals(result.message, PrecisionGotoPhase.FAILED, result.phase)
                assertEquals(2, replay.captures)
                assertEquals(1, commands.count { it == ":MS#" })
            } else {
                assertEquals(result.message, PrecisionGotoPhase.SUCCEEDED, result.phase)
                assertEquals(3, replay.captures)
                assertEquals(2, result.iteration)
                assertEquals(2, commands.count { it == ":MS#" })
                assertTrue(":Sd+20*30:00#" in commands)
                assertEquals(20.0, checkNotNull(result.solvedDecDeg), .001)
                assertEquals("exposure-2", session.last?.observation?.id)
            }
        }
    }

    @Test fun measuredEyepieceOffsetIsCorrectedAndIndependentlyConfirmedWithoutSync() =
        runBlocking { runCenter(false) }

    @Test fun obscuredFinalExposureCannotReuseThePreflightPlateOrTrustMountCoordinates() =
        runBlocking { runCenter(true) }

    @Test fun aPersistedFitNeedsAnInPersonRecheckAndRemountRevokesOldBindings() {
        val replay = Replay()
        val binding = replay.binding()
        val repo = replay.repository
        binding.validate()
        assertNull(PointingRepository(replay.context).phoneMountFor(replay.calibration))
        repo.beginPhoneRemount(replay.calibration)
        assertTrue(runCatching { binding.validate() }.isFailure)
        assertTrue(repo.verifyPhoneRemount(repo.relationships.value.single(), replay.pair(2), 19_000,
            replay.field, listOf(repo.captureRevision("phone"), repo.captureRevision("primary"))).passed)
        assertNotNull(repo.phoneMountFor(repo.relationships.value.single()))
        assertTrue(runCatching { binding.validate() }.isFailure)
    }

    @Test fun lossOfForegroundOrPermissionSiteChangesAndMovementRevokeTheStillWindow() = runBlocking {
        val lost = Replay()
        val binding = lost.binding { _, shot -> lost.current = false; shot }
        assertTrue(runCatching { binding.measure(MountTrackingState(true, MountTrackingRate.SIDEREAL)) }.isFailure)
        binding.release()
        binding.release()
        assertEquals(1, lost.releases)

        val site = Replay()
        val changed = site.binding()
        PhoneSiteProvider.saveSite(site.context, ObserverSite(31.0, -30.0))
        assertTrue(runCatching { changed.measure(MountTrackingState(true, MountTrackingRate.SIDEREAL)) }.isFailure)
        assertEquals(0, site.captures)

        val moved = Replay()
        val locked = moved.binding()
        locked.measure(MountTrackingState(true, MountTrackingRate.SIDEREAL))
        moved.gate.ingest(5.0, SystemClock.elapsedRealtime())
        assertTrue(runCatching { locked.beforeSlew() }.isFailure)
    }

    @Test fun revocationIsPermanentAndChangedNamesCannotRecycleAUsedPlate() = runBlocking {
        val revoked = Replay()
        val first = revoked.binding()
        assertTrue(first.revoke())
        assertFalse(first.revoke())
        assertTrue(runCatching { first.measure(MountTrackingState(true, MountTrackingRate.SIDEREAL)) }.isFailure)
        assertEquals(0, revoked.captures)

        val repeated = Replay().binding { index, shot ->
            val o = checkNotNull(shot.observation).copy(id = "different-$index", independentReferenceId = "same-frame")
            shot.copy(observation = o, handEyeSample = checkNotNull(shot.handEyeSample).copy(observation = o))
        }
        repeated.measure(MountTrackingState(true, MountTrackingRate.SIDEREAL))
        repeated.beforeSlew()
        assertTrue(runCatching { repeated.measure(MountTrackingState(true, MountTrackingRate.SIDEREAL)) }.isFailure)
    }

    @Test fun missingOrShiftedSensorPoseAfterSolvingDoesNotAuthorizeASlew() = runBlocking {
        val replay = Replay()
        val locked = replay.binding()
        locked.measure(MountTrackingState(false, MountTrackingRate.OFF))
        replay.latest = null
        assertTrue(runCatching { locked.beforeSlew() }.isFailure)
        replay.latest = SystemClock.elapsedRealtime() to SkyPose.fromSolution(SkyDirection(180.0, 0.0), 0.0)
        assertTrue(runCatching { locked.beforeSlew() }.isFailure)
    }

    @Test fun clockJumpsAndImuGapsRejectEvenASuccessfulSolve() = runBlocking {
        val clock = Replay().binding { _, shot ->
            val old = checkNotNull(shot.observation)
            val stamp = old.stamp.copy(utcMidpointMs = old.stamp.utcMidpointMs + 1000)
            val replacement = old.copy(stamp = stamp)
            shot.copy(observation = replacement, handEyeSample = checkNotNull(shot.handEyeSample)
                .copy(observation = replacement, sensorUtcMs = stamp.utcMidpointMs))
        }
        assertTrue(runCatching { clock.measure(MountTrackingState(true, MountTrackingRate.SIDEREAL)) }.isFailure)
        val sensor = Replay().binding { _, shot ->
            shot.copy(handEyeSample = checkNotNull(shot.handEyeSample).copy(sensorSessionId = "restart"))
        }
        assertTrue(runCatching { sensor.measure(MountTrackingState(true, MountTrackingRate.SIDEREAL)) }.isFailure)
    }
}
