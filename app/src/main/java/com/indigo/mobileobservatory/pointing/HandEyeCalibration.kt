package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.domain.ObservatoryDomainNative
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** A photographic pose and its synchronous, full three-axis sensor pose. Neither is overwritten. */
data class HandEyeSample(
    val observation: OpticalObservation,
    val sensorPose: SkyPose,
    val sensorUtcMs: Long,
    val sensorElapsedMs: Long,
    val site: ObserverSite,
    /** Sensor restart, clock/sampling gap or coordinate-basis change starts a different session. */
    val sensorSessionId: String
) {
    internal fun validate() {
        require(observation.kind == OpticalObservationKind.PHONE_PLATE)
        require(observation.pose != null) { "Image roll is required for mirror calibration" }
        require(observation.geometry?.parity in setOf(ImageParity.NORMAL, ImageParity.MIRRORED)) {
            "Image reflection must be normalized before hand-eye calibration"
        }
        require(observation.geometry?.intrinsicsFingerprint?.let { it.isNotBlank() && it != "unknown" } == true) {
            "Known physical lens geometry is required"
        }
        require(sensorUtcMs > 0 && sensorElapsedMs >= 0)
        require(sensorSessionId.isNotBlank())
        require(observation.stamp.clockUncertaintyMs <= 250 &&
            abs(sensorElapsedMs - observation.stamp.elapsedMidpointMs) <= 250 &&
            abs((sensorUtcMs - sensorElapsedMs) -
                (observation.stamp.utcMidpointMs - observation.stamp.elapsedMidpointMs)) <= 250) {
            "No synchronous sensor attitude at the exposure midpoint"
        }
        require(site.latitudeDeg.isFinite() && site.latitudeDeg in -90.0..90.0 &&
            site.longitudeDeg.isFinite() && site.longitudeDeg in -180.0..180.0 && site.elevationMeters.isFinite())
    }
}

/**
 * R_optical = A_world * R_imu * opticalInImu, all proper right-handed rotations.
 * Image parity has already been undone by the solver; X additionally measures the physical
 * mirror/lens installation. A is session-local and is re-anchored by each fresh plate solution.
 * Only the fitter constructs a usable model, after an independent exposure has passed.
 */
class HandEyeCalibration internal constructor(
    val id: String,
    val version: Long,
    val source: OpticalIdentity,
    val geometry: CameraGeometry,
    val opticalInImu: SkyPose,
    val trainingSamples: List<HandEyeSample>,
    val validationSample: HandEyeSample,
    val fitResidualDeg: Double,
    val fitMaximumResidualDeg: Double,
    val validationResidualDeg: Double,
    val uncertaintyDeg: Double,
    val maxResidualDeg: Double,
    val minimumRotationDeg: Double,
    val minimumAxisSeparationDeg: Double,
    val invalidReason: String? = null
) {
    val validatedUtcMs get() = validationSample.observation.stamp.utcMidpointMs
    val trainingObservationIds get() = trainingSamples.map { it.observation.id }.toSet()
    val validationObservationIds get() = setOf(validationSample.observation.id)
    val valid get() = invalidReason == null

    fun appliesTo(observation: OpticalObservation): Boolean = valid && observation.identity == source &&
        observation.geometry == geometry && observation.pose != null

    fun invalidated(reason: String): HandEyeCalibration {
        require(reason.isNotBlank())
        return HandEyeCalibration(id, version, source, geometry, opticalInImu, trainingSamples,
            validationSample, fitResidualDeg, fitMaximumResidualDeg, validationResidualDeg,
            uncertaintyDeg, maxResidualDeg, minimumRotationDeg, minimumAxisSeparationDeg, reason)
    }
}

object HandEyeCalibrationFitter {
    /** At least three training exposures spanning two axes, followed by an unused fourth exposure. */
    fun fit(
        training: List<HandEyeSample>,
        validation: HandEyeSample,
        previousVersion: Long = 0,
        maxResidualDeg: Double = 0.5,
        minimumRotationDeg: Double = 5.0,
        minimumAxisSeparationDeg: Double = 20.0
    ): HandEyeCalibration {
        require(training.size in 3..32) { "Take at least three training exposures" }
        require(previousVersion in 0 until Long.MAX_VALUE)
        require(maxResidualDeg.isFinite() && maxResidualDeg in 0.001..5.0)
        require(minimumRotationDeg.isFinite() && minimumRotationDeg in 1.0..60.0)
        require(minimumAxisSeparationDeg.isFinite() && minimumAxisSeparationDeg in 10.0..90.0)
        val samples = training + validation
        samples.forEach(HandEyeSample::validate)
        val first = training.first()
        require(samples.all { it.observation.identity == first.observation.identity &&
            it.observation.geometry == first.observation.geometry }) { "Installation or lens geometry changed" }
        require(samples.all { it.site == first.site }) { "Observer site changed during calibration" }
        require(samples.all { it.sensorSessionId == first.sensorSessionId }) { "Sensor session changed during calibration; resample" }
        require(samples.all { first.observation.stamp.compatibleClock(it.observation.stamp) }) {
            "Clock changed during calibration"
        }
        require(samples.map { it.observation.id }.toSet().size == samples.size &&
            samples.map { it.observation.independentReferenceId }.toSet().size == samples.size) {
            "Verification must use an independent exposure"
        }
        require(samples.map { it.observation.stamp.elapsedMidpointMs }.toSet().size == samples.size)
        require(validation.observation.stamp.elapsedMidpointMs > training.maxOf { it.observation.stamp.elapsedMidpointMs }) {
            "Verification must be captured after training"
        }
        require(samples.maxOf { it.observation.stamp.elapsedMidpointMs } -
            samples.minOf { it.observation.stamp.elapsedMidpointMs } <= 1_800_000) { "Calibration session expired" }
        val input = first.site.toPoseSite()
            .put("rotation", minimumRotationDeg).put("separation", minimumAxisSeparationDeg)
            .put("tolerance", maxResidualDeg)
            .put("samples", JSONArray(samples.map { sample ->
                JSONObject().put("utcMs", sample.observation.stamp.utcMidpointMs)
                    .put("optical", HandEyeCalibrationJson.pose(requireNotNull(sample.observation.pose)))
                    .put("sensor", HandEyeCalibrationJson.pose(sample.sensorPose))
                    .put("noise", sample.observation.uncertaintyDeg)
            }))
        val result = callObservatoryDomain("pointing.fitHandEye", input) as JSONObject
        val x = HandEyeCalibrationJson.pose(result.getJSONArray("rotation"))
        return HandEyeCalibration("${first.observation.identity.opticalPathId}:imu-extrinsic",
            previousVersion + 1, first.observation.identity, requireNotNull(first.observation.geometry), x,
            training.toList(), validation, result.getDouble("rms"), result.getDouble("maximum"),
            result.getDouble("verification"), result.getDouble("uncertainty"),
            maxResidualDeg, minimumRotationDeg, minimumAxisSeparationDeg)
    }
}

private fun ObserverSite.toPoseSite() = JSONObject()
    .put("latitude", latitudeDeg).put("longitude", longitudeDeg).put("elevation", elevationMeters)

internal object SkyPoseFrames {
    fun j2000ToTrueEnu(pose: SkyPose, utcMs: Long, site: ObserverSite) = convert(pose, utcMs, site, false)
    fun trueEnuToJ2000(pose: SkyPose, utcMs: Long, site: ObserverSite) = convert(pose, utcMs, site, true)

    private fun convert(pose: SkyPose, utcMs: Long, site: ObserverSite, inverse: Boolean) =
        HandEyeCalibrationJson.pose(callObservatoryDomain("pointing.convertPose", site.toPoseSite()
            .put("utcMs", utcMs).put("inverse", inverse)
            .put("optical", HandEyeCalibrationJson.pose(pose))) as JSONArray)
}

internal fun AttitudeSnapshot.imuPose(): SkyPose? {
    val y = imageUp ?: return null
    val data = doubleArrayOf(opticalAxis.east, opticalAxis.north, opticalAxis.up,
        y.east, y.north, y.up, 0.0, 0.0, 0.0)
    if (!ObservatoryDomainNative.imuPose(data)) return null
    return SkyPose(SkyVector(data[0], data[1], data[2]), SkyVector(data[3], data[4], data[5]),
        SkyVector(data[6], data[7], data[8]))
}

internal fun SkyPose.inverseRotation() = SkyPose(
    SkyVector(right.x, up.x, forward.x), SkyVector(right.y, up.y, forward.y),
    SkyVector(right.z, up.z, forward.z))

/** Full SO(3) residual detects pure roll errors as well as axis errors. */
internal fun rotationDistanceDeg(first: SkyPose, second: SkyPose): Double =
    ObservatoryDomainNative.poseDistanceDeg(doubleArrayOf(
        first.right.x, first.right.y, first.right.z, first.up.x, first.up.y, first.up.z,
        first.forward.x, first.forward.y, first.forward.z,
        second.right.x, second.right.y, second.right.z, second.up.x, second.up.y, second.up.z,
        second.forward.x, second.forward.y, second.forward.z
    ))
