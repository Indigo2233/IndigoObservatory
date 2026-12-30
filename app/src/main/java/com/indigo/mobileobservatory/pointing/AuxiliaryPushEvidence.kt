package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.astro.CoordinateTransform
import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.astro.ObserverSite
import java.time.Instant

/** A stable exposure is measured against the target at its own midpoint on both local and remote paths. */
internal fun auxiliaryPushEvidence(
    result: AuxiliaryStableReference, estimate: PointingEstimate, observer: ObserverSite,
    expectedCalibration: String, valid: Boolean, ephemerisMargin: Double,
    goalAt: (Instant) -> EquatorialCoordinates
): OpticalVerificationEvidence {
    val observation = result.observation
    val instant = Instant.ofEpochMilli(observation.stamp.utcMidpointMs)
    val axis = CoordinateTransform.j2000ToTopocentric(EquatorialCoordinates(estimate.direction.raDeg,
        estimate.direction.decDeg), instant, observer, null)
    val goal = CoordinateTransform.j2000ToTopocentric(goalAt(instant), instant, observer, null)
    val timingError = observation.stamp.clockUncertaintyMs * .0042 / 1000
    return OpticalVerificationEvidence(observation.stamp.elapsedMidpointMs,
        observation.stamp.elapsedMidpointMs - observation.stamp.clockUncertaintyMs,
        observation.stamp.elapsedMidpointMs + observation.stamp.clockUncertaintyMs,
        axis.altitudeDeg, axis.azimuthDeg, goal.altitudeDeg, goal.azimuthDeg,
        estimate.uncertaintyDeg + result.stability.motionUpperBoundDeg + timingError + ephemerisMargin,
        expectedCalibration, true, true, result.stability.motionUpperBoundDeg,
        observation.stamp.clockUncertaintyMs.toDouble(), valid)
}
