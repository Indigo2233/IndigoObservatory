package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.astro.ObserverSite
import org.junit.Assert.*
import org.junit.Test

class PhoneMountWitnessTest {
    private val site = ObserverSite(30.0, 120.0)
    private val phone = OpticalIdentity("phone", "0/2", "phone")
    private val geometry = CameraGeometry(640, 480, parity = ImageParity.NORMAL,
        intrinsicsFingerprint = "lens/rear-image-axes-v2")

    private fun pair(n: Int, mirror: Boolean = false): CalibrationPair {
        val stamp = ObservationStamp(1_700_000_000_000L + n * 1000, 9000L + n * 1000, 100, 2)
        val direction = SkyDirection(30.0 + n * 30.0, 20.0)
        val image = if (mirror) geometry.copy(parity = ImageParity.MIRRORED) else geometry
        val observation = OpticalObservation("phone$n", phone, stamp, direction, SkyPose.fromSolution(direction, 0.0),
            image, .01, OpticalObservationKind.PHONE_PLATE, acquisitionDeviceId = "phone/0/2")
        return CalibrationPair(observation, OpticalObservation("star$n", primaryTelescopeAxis, stamp,
            direction.copy(decDeg = 19.5), null, null, .02, OpticalObservationKind.CENTERED_STAR))
    }

    private fun sensor(o: OpticalObservation) = HandEyeSample(o, checkNotNull(o.pose),
        o.stamp.utcMidpointMs, o.stamp.elapsedMidpointMs, site, "s")

    private fun shot(o: OpticalObservation) = PhoneSkySolveResult(true, "ok",
        skySolution = WideFieldSolveResult(true, "ok"), observation = o, exposureMotionDeg = .002, handEyeSample = sensor(o))

    @Test fun requiresIndependentVerifiedRelationshipAndTheSamePhysicalInstallation() {
        val a = pair(0)
        val b = pair(1)
        val fit = OpticalCalibrationFitter.fit(a, b)
        val witness = checkNotNull(PhoneMountWitness.from(fit, b.camera, null))
        val current = pair(2).camera
        assertNull(PhoneMountWitness.from(fit.copy(invalidReason = PHONE_REMOUNT_PENDING), b.camera, null))
        assertNull(PhoneMountWitness.from(fit.copy(validationObservationIds = emptySet()), b.camera, null))
        assertNull(PhoneMountWitness.from(fit, a.camera, null))
        assertTrue(witness.accepts(shot(current), "s", site))
        listOf(a.camera, b.camera, current.copy(independentReferenceId = a.camera.id),
            current.copy(acquisitionDeviceId = "phone/0/3"),
            current.copy(identity = phone.copy(installationRevision = 1)),
            current.copy(identity = phone.copy(opticsRevision = 1)),
            current.copy(geometry = geometry.copy(cropLeft = 2)),
            current.copy(geometry = geometry.copy(parity = ImageParity.MIRRORED))
        ).forEach { assertFalse(witness.accepts(shot(it), "s", site)) }
    }

    @Test fun rejectsPreviewBurstUnsolvedFramesAndMissingOrDiscontinuousSensorEvidence() {
        val b = pair(1)
        val fit = OpticalCalibrationFitter.fit(pair(0), b)
        val witness = checkNotNull(PhoneMountWitness.from(fit, b.camera, null))
        val good = shot(pair(2).camera)
        assertFalse(witness.accepts(good, "restart", site))
        assertFalse(witness.accepts(good, "s", ObserverSite(30.0, 121.0)))
        listOf(good.copy(previewBurst = true), good.copy(mirrorBurstFallback = true),
            good.copy(inputFrameCount = 4, observation = null, handEyeSample = null),
            good.copy(quickLensUnidentified = true), good.copy(skySolution = null),
            good.copy(success = false), good.copy(handEyeSample = null), good.copy(exposureMotionDeg = null),
            good.copy(handEyeSample = checkNotNull(good.handEyeSample).copy(sensorElapsedMs = 1))
        ).forEach { assertFalse(witness.accepts(it, "s", site)) }
    }

    @Test fun mirrorNeedsThreeIndependentTrainingShotsAndItsOwnFourthHoldout() {
        val a = pair(0, true)
        val b = pair(3, true)
        val fit = OpticalCalibrationFitter.fit(a, b)
        // Deliberately roll one training exposure, so the fitter sees two axes of rotation.
        val offset = SkyPose.fromSolution(SkyDirection(0.0, 0.0), 0.0)
        val samples = (0..3).map { n ->
            val image = pair(n, true).camera
            val pose = SkyPose.fromSolution(image.direction, if (n == 1) 48.0 else 0.0)
            val local = SkyPoseFrames.j2000ToTrueEnu(pose, image.stamp.utcMidpointMs, site)
            sensor(image.copy(pose = pose)).copy(sensorPose = local.apply(offset))
        }
        val model = HandEyeCalibrationFitter.fit(samples.take(3), samples.last())
        assertNull(PhoneMountWitness.from(fit, b.camera, null))
        assertNull(PhoneMountWitness.from(fit, b.camera, model.invalidated(PHONE_REMOUNT_PENDING)))
        val witness = checkNotNull(PhoneMountWitness.from(fit, b.camera, model))
        assertFalse(witness.accepts(shot(samples[1].observation), "s", site))
        assertTrue(witness.accepts(shot(pair(4, true).camera), "s", site))
    }
}
