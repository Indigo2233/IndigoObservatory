package com.indigo.mobileobservatory.mount

import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.astro.PushSolarBody
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.pointing.*
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AuxiliaryCenterSessionTest {
    private val site = ObserverSite(1.35, 103.82, 15.0)
    private val stamp = ObservationStamp(Instant.parse("2026-12-03T00:00:00Z").toEpochMilli(), 40_000, 500, 250)
    private val guide = OpticalIdentity("guide", "finder", "secondary")
    private val geometry = CameraGeometry(1280, 960, parity = ImageParity.NORMAL, intrinsicsFingerprint = "guide/v1")
    private val offset = Math.toRadians(0.5)
    private val relation = OpticalCalibration(
        id = "guide-to-main", version = 4, source = guide, target = primaryTelescopeAxis,
        sourceParity = ImageParity.NORMAL, axisInSource = SkyVector(0.0, -Math.sin(offset), Math.cos(offset)),
        targetPoseInSource = null, trainingObservationIds = setOf("training"), validationObservationIds = setOf("validation"),
        residualDeg = 0.01, uncertaintyDeg = 0.08, validatedUtcMs = stamp.utcMidpointMs - 60_000,
        sourceIntrinsicsFingerprint = geometry.intrinsicsFingerprint
    )
    private val goal = AuxiliaryCenterTask("task", "Guide", 10.0, 20.0, "J2000",
        toleranceArcmin = null, solarBody = null, eyepiece = true, handoff = false)

    private fun measurement(id: String, center: SkyDirection = SkyDirection(150.0, 20.5)): AuxiliaryAxisMeasurement {
        val observation = OpticalObservation(id, guide, stamp, center, SkyPose.fromSolution(center, 0.0),
            geometry, 0.01, OpticalObservationKind.AUXILIARY_PLATE)
        return AuxiliaryAxisMeasurement(
            AuxiliaryStableReference(observation, OpticalPairStabilityEvidence(emptyList(), emptyList(), 0.01)),
            checkNotNull(relation.estimate(observation, primaryTelescopeAxis))
        )
    }

    private fun newSession(task: AuxiliaryCenterTask = goal, capture: () -> AuxiliaryAxisMeasurement) =
        AuxiliaryCenterSession(task, MountModelRevision(1, 2, 3, "EQ"), site, 1.0,
            prepare = {}, validate = {}, measure = { capture() },
            restoreGuiding = { error("Guiding was idle") }, release = {})

    private val sidereal = MountTrackingState(true, MountTrackingRate.SIDEREAL)
    private val stopped = MountTrackingState(false, MountTrackingRate.OFF)

    private suspend fun AuxiliaryCenterSession.acquireStable(state: MountTrackingState) =
        acquire(state, "changed") { state }

    @Test fun rightAscensionWrapsOnlyAt24HoursWithoutChangingTheSequenceIntent() {
        fun session(ra: Double, frame: String) = newSession(goal.copy(raHours = ra, frame = frame)) {
            error("No exposure needed")
        }
        for (frame in listOf("JNOW", "J2000")) {
            val wrapped = session(24.0, frame)
            assertEquals(24.0, wrapped.task.raHours, 0.0)
            val target = wrapped.targetAt(stamp.utcMidpointMs)
            assertEquals(session(0.0, frame).targetAt(stamp.utcMidpointMs), target)
            assertTrue(target.raHours >= 0.0 && target.raHours < 24.0)
            for (bad in listOf(-0.001, Math.nextUp(24.0), Double.NaN, Double.POSITIVE_INFINITY)) {
                assertThrows(IllegalArgumentException::class.java) { session(bad, frame) }
            }
        }
    }

    @Test fun axisUsesTheInstalledGuideAndPreservesMeasurementIdentity() {
        val sample = measurement("new")
        val observation = sample.observation
        assertEquals(20.5, observation.direction.decDeg, 1e-9)
        assertEquals(20.0, sample.estimate.direction.decDeg, 1e-9)
        assertEquals(OpticalObservationKind.AUXILIARY_PLATE, sample.estimate.source)
        assertEquals(setOf("new", "training", "validation"), sample.estimate.observationIds)
        assertTrue(relation.isIndependentReading(observation))
        assertFalse(relation.isIndependentReading(observation.copy(id = "training")))
        assertFalse(relation.isIndependentReading(observation.copy(independentReferenceId = "validation")))
        listOf(
            observation.copy(identity = guide.copy(deviceId = "other")),
            observation.copy(identity = guide.copy(physicalLensId = "different-lens")),
            observation.copy(identity = guide.copy(installationRevision = 2)),
            observation.copy(geometry = geometry.copy(parity = ImageParity.MIRRORED)),
            observation.copy(geometry = geometry.copy(intrinsicsFingerprint = "different-optics"))
        ).forEach { assertNull(relation.estimate(it, primaryTelescopeAxis)) }
        assertThrows(IllegalArgumentException::class.java) {
            ReferencePixelMapper.sensorCenter(1280, 960, Roi(0, 0, 200, 100), 2, 200, 100)
        }
    }

    @Test fun directFinderRejectsTransferredAxesAndFalsePrimaryClaims() = runBlocking {
        val task = goal.copy(secondaryOnly = true, eyepiece = false, toleranceArcmin = 10.0)
        val paired = measurement("new")
        val direct = paired.copy(estimate = AuxiliaryStableReference(paired.observation,
            OpticalPairStabilityEvidence(emptyList(), emptyList(), .01)).finderAxis())
        val measured = newSession(task) { direct }.acquireStable(stopped)
        assertEquals("secondary", measured.estimate.opticalPathId)
        assertEquals(20.5, measured.estimate.direction.decDeg, 1e-9)
        listOf(paired, direct.copy(estimate = direct.estimate.copy(opticalPathId = "primary")),
            direct.copy(estimate = direct.estimate.copy(direction = paired.estimate.direction))).forEach { invalid ->
            assertTrue(runCatching { newSession(task) { invalid }.acquireStable(stopped) }.isFailure)
        }
        assertTrue(runCatching { newSession() { direct }.acquireStable(stopped) }.isFailure)
        assertTrue(runCatching { newSession(task.copy(eyepiece = true)) { direct } }.isFailure)
    }

    @Test fun freshnessUsesEarliestPossibleObservationAndRejectsClockDiscontinuity() {
        val sample = measurement("time")
        fun now(age: Long, clockJump: Long = 0) = ObservationStamp(
            stamp.utcMidpointMs + age + clockJump, stamp.elapsedMidpointMs + age, 0, 0)
        assertTrue(sample.freshAt(now(9_749)))
        assertFalse(sample.freshAt(now(9_751)))
        assertFalse(sample.freshAt(now(-1)))
        assertFalse(sample.freshAt(now(1000, 251)))
    }

    @Test fun repeatedFrameChangedCalibrationAndIndirectOrMislabelledEvidenceAreRejected() {
        val initial = measurement("first")
        val next = measurement("next")
        val estimate = next.estimate
        listOf(
            initial,
            next.copy(estimate = estimate.copy(relationshipVersion = 5)),
            next.copy(estimate = estimate.copy(relationshipId = null)),
            next.copy(estimate = estimate.copy(source = OpticalObservationKind.MAIN_PLATE)),
            next.copy(estimate = estimate.copy(propagated = true)),
            next.copy(estimate = estimate.copy(absoluteUtcMs = stamp.utcMidpointMs - 1000)),
            next.copy(estimate = estimate.copy(observationIds = setOf("old")))
        ).forEach { invalid ->
            var input = initial
            val session = newSession { input }
            runBlocking { session.acquireStable(sidereal) }
            input = invalid
            assertThrows(IllegalStateException::class.java) { runBlocking { session.acquireStable(sidereal) } }
            assertEquals(initial, session.last)
        }
    }

    @Test fun preflightIsNotArrivalAndFreshEvidenceMustMeetTheConfirmedGoal() = runBlocking {
        var input = measurement("before")
        val session = newSession { input }
        assertEquals(FieldMountAction.OFFSET_CENTER, session.request.action)
        val now = stamp.utcMidpointMs
        val target = session.targetAt(now)
        session.acquireStable(sidereal)
        val check = session.assess(target, now, preflight = true, elapsedNowMs = stamp.elapsedMidpointMs)
        assertEquals(AuxiliaryCenteringDecision.SUCCESS, check.decision)
        assertNull(session.result)
        input = measurement("after", SkyDirection(150.0, 20.0))
        session.acquireStable(sidereal)
        val correction = session.assess(target, now, preflight = false, elapsedNowMs = stamp.elapsedMidpointMs)
        assertEquals(AuxiliaryCenteringDecision.CORRECT, correction.decision)
        assertEquals(30.0, correction.residualArcmin, 1e-6)
        assertEquals(6.063, correction.uncertaintyArcmin, 1e-6)
        input = measurement("verify")
        session.acquireStable(sidereal)
        val final = session.assess(requireNotNull(correction.command), now, preflight = false, elapsedNowMs = stamp.elapsedMidpointMs)
        assertEquals(AuxiliaryCenteringDecision.SUCCESS, final.decision)
        assertEquals(0.0, final.residualArcmin, 1e-6)
        val strict = newSession(goal.copy(toleranceArcmin = 1.0)) { input }
        strict.acquireStable(sidereal)
        assertEquals(AuxiliaryCenteringDecision.INSUFFICIENT, strict.assess(target, now, preflight = true, elapsedNowMs = stamp.elapsedMidpointMs).decision)
    }

    @Test fun stationaryOrUnknownTrackingChargesDriftOnlyAfterAbsoluteSlew() = runBlocking {
        var input = measurement("preflight")
        val session = newSession(goal.copy(toleranceArcmin = 7.0)) { input }
        val target = session.targetAt(stamp.utcMidpointMs)
        fun assess(preflight: Boolean) = session.assess(target, stamp.utcMidpointMs + 6000,
            preflight, stamp.elapsedMidpointMs + 6000)
        session.acquireStable(stopped)
        assertEquals(AuxiliaryCenteringDecision.SUCCESS, assess(true).decision)
        assertNull(session.result)
        input = measurement("stationary")
        session.acquireStable(stopped)
        val untracked = assess(false)
        assertEquals(AuxiliaryCenteringDecision.INSUFFICIENT, untracked.decision)
        assertNull(untracked.command)
        assertEquals(7.575, untracked.uncertaintyArcmin, 1e-6)
        input = measurement("tracking")
        session.acquireStable(sidereal)
        val tracked = assess(false)
        assertEquals(AuxiliaryCenteringDecision.SUCCESS, tracked.decision)
        assertEquals(6.063, tracked.uncertaintyArcmin, 1e-6)
    }

    @Test fun nonSiderealDriveRetainsGuideFrameTrackingButCannotWaiveReadbackDrift() = runBlocking {
        for (rate in listOf(MountTrackingRate.LUNAR, MountTrackingRate.SOLAR, null)) {
            val tracking = MountTrackingState(true, rate)
            val session = AuxiliaryCenterSession(goal.copy(toleranceArcmin = 7.0),
                MountModelRevision(1, 2, 3, "EQ"), site, 1.0, prepare = {}, validate = {},
                measure = { tracked -> assertEquals(tracking, tracked); measurement("guide") },
                restoreGuiding = { false }, release = {})
            val sample = session.acquireStable(tracking)
            val result = session.assess(sample.axis, stamp.utcMidpointMs + 6000, false, stamp.elapsedMidpointMs + 6000)
            assertEquals(AuxiliaryCenteringDecision.INSUFFICIENT, result.decision)
            assertEquals(7.575, result.uncertaintyArcmin, 1e-6)
            assertNull(result.command)
        }
    }

    @Test fun phoneProjectionWaivesItsDriftBudgetOnlyForConfirmedSiderealTracking() = runBlocking {
        val phone = goal.copy(phone = true)
        for (state in listOf(sidereal, MountTrackingState(true, MountTrackingRate.LUNAR),
                MountTrackingState(true, MountTrackingRate.SOLAR), MountTrackingState(true), MountTrackingState(), stopped)) {
            val sample = measurement("phone")
            val session = AuxiliaryCenterSession(phone, MountModelRevision(1, 2, 3, "EQ"), site, 1.0,
                prepare = {}, validate = {}, measure = { drive ->
                    assertEquals(state, drive)
                    assertEquals(state == sidereal, drive.isSidereal)
                    sample.copy(
                        observation = sample.observation.copy(kind = OpticalObservationKind.PHONE_PLATE,
                            identity = OpticalIdentity("phone", "0/2", "phone")),
                        estimate = sample.estimate.copy(source = OpticalObservationKind.PHONE_PLATE))
                }, restoreGuiding = { false }, release = {})
            session.acquireStable(state)
        }
    }

    @Test fun rateChangeWithTrackingStillEnabledRejectsTheExposure() = runBlocking {
        val session = newSession { measurement("interrupted") }
        val result = runCatching {
            session.acquire(sidereal, "changed") { MountTrackingState(true, MountTrackingRate.LUNAR) }
        }
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertNull(session.last)
    }

    @Test fun lunarResidualUsesTopocentricExposureTimeAndJnowAxisOnce() = runBlocking {
        // Same independent JPL Horizons point as PushTargetEphemerisTest, plus the 30' guide offset.
        val session = newSession(goal.copy(solarBody = PushSolarBody.Moon)) {
            measurement("moon", SkyDirection(180.44738, -3.15734))
        }
        val sample = session.acquireStable(sidereal)
        assertEquals(-3.65734, sample.estimate.direction.decDeg, 1e-6)
        assertTrue(sample.axis.raDeg in 180.76..180.82)
        assertTrue(sample.axis.decDeg in -3.84..-3.78)
        // Deliberately separate epochs here to distinguish the two calculations. The motion
        // runner separately rejects expired evidence before it can reach an actual slew.
        val result = session.assess(sample.axis, stamp.utcMidpointMs + 4 * 3_600_000, preflight = false, elapsedNowMs = stamp.elapsedMidpointMs)
        assertEquals(AuxiliaryCenteringDecision.SUCCESS, result.decision)
        assertTrue(result.residualArcmin < 1.5)
        assertEquals(7.063, result.uncertaintyArcmin, 1e-6)
    }
}
