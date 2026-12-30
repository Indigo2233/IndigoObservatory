package com.indigo.mobileobservatory.mount

import com.indigo.mobileobservatory.astro.EquatorialEpoch
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.astro.PushSolarBody
import com.indigo.mobileobservatory.pointing.*
import java.time.Instant

/** Only the immutable intent is exposed to progress/retry. A retry needs a new device binding. */
data class AuxiliaryCenterTask(
    val id: String,
    val name: String,
    val raHours: Double,
    val decDeg: Double,
    val frame: String,
    val toleranceArcmin: Double?,
    val solarBody: PushSolarBody?,
    val eyepiece: Boolean,
    val handoff: Boolean,
    val secondaryOnly: Boolean = false,
    val phone: Boolean = false
)

internal data class AuxiliaryAxisMeasurement(
    val observation: OpticalObservation,
    val estimate: PointingEstimate,
    val motionUpperBoundDeg: Double
) {
    constructor(reference: AuxiliaryStableReference, estimate: PointingEstimate) :
        this(reference.observation, estimate, reference.stability.motionUpperBoundDeg)

    val stamp get() = observation.stamp
    val axis: MountCoordinates by lazy {
        val (ra, dec) = EquatorialEpoch.j2000DegToJnowHours(
            estimate.direction.raDeg, estimate.direction.decDeg, Instant.ofEpochMilli(stamp.utcMidpointMs))
        MountCoordinates(ra, dec)
    }

    fun freshAt(now: ObservationStamp) = stamp.compatibleClock(now) &&
        stamp.elapsedMidpointMs <= now.elapsedMidpointMs &&
        now.elapsedMidpointMs - (stamp.elapsedMidpointMs - stamp.clockUncertaintyMs) in 0..VerificationPolicy().maxAbsoluteAgeMs
}

/** One owner, one optical relationship, no sync path. Device handles never leave the Host. */
internal class AuxiliaryCenterSession(
    val task: AuxiliaryCenterTask,
    val revision: MountModelRevision,
    val site: ObserverSite,
    val eyepieceFovDeg: Double?,
    val prepare: suspend () -> Unit,
    val validate: () -> Unit,
    val measure: suspend (tracking: MountTrackingState) -> AuxiliaryAxisMeasurement,
    val restoreGuiding: suspend () -> Boolean,
    val release: suspend () -> Unit,
    val guideRestored: () -> Boolean = { true },
    val beforeSlew: () -> Unit = {}
) {
    val request = FieldMountRequest(FieldMountAction.OFFSET_CENTER, revision,
        movingTarget = task.solarBody?.let { FieldMountMovingTarget(it, site) })
    // Keep the original task for exact sequence verification. Only the 24h alias is valid outside [0, 24).
    private val targetRaHours = if (task.raHours == 24.0) 0.0 else task.raHours
    private val observations = mutableSetOf<String>()
    private var lastSidereal = false
    private var installation: Pair<String, Long?>? = null
    var last: AuxiliaryAxisMeasurement? = null
        private set
    var result: AuxiliaryCenteringAssessment? = null
        private set

    init {
        require(!task.secondaryOnly || (!task.eyepiece && !task.phone && task.toleranceArcmin != null))
        require(!task.phone || !task.handoff)
        require(task.id.isNotBlank() && task.name.isNotBlank())
        require(targetRaHours >= 0.0 && targetRaHours < 24.0 && task.decDeg in -90.0..90.0)
        require(EquatorialEpoch.isJ2000(task.frame) || task.frame.equals("JNOW", ignoreCase = true))
        require(if (task.toleranceArcmin == null) task.eyepiece && eyepieceFovDeg != null &&
            eyepieceFovDeg > 0 && eyepieceFovDeg < 180
        else task.toleranceArcmin in PrecisionGotoMath.MIN_TOLERANCE_ARCMIN..PrecisionGotoMath.MAX_TOLERANCE_ARCMIN)
    }

    fun targetAt(utcMs: Long): MountCoordinates {
        request.movingTarget?.let { return it.at(utcMs) }
        val (ra, dec) = EquatorialEpoch.toJnowHours(targetRaHours, task.decDeg, task.frame, Instant.ofEpochMilli(utcMs))
        return MountCoordinates(ra, dec)
    }

    suspend fun acquire(
        tracking: MountTrackingState, changed: String, readTracking: suspend () -> MountTrackingState
    ): AuxiliaryAxisMeasurement {
        // Guide frames measure residual motion against a tracked star field whenever the
        // drive is running. Only confirmed sidereal tracking waives the post-exposure
        // drift budget. The phone applies that budget inside its own Rust projection.
        val sidereal = tracking.isSidereal
        val measurement = measure(tracking)
        check(readTracking() == tracking) { changed }
        val observation = measurement.observation
        val estimate = measurement.estimate
        val source = if (task.phone) OpticalObservationKind.PHONE_PLATE else OpticalObservationKind.AUXILIARY_PLATE
        val key = if (task.secondaryOnly) {
            // Direct sensor-axis measurement. No relationship, not even an identity calibration.
            check(estimate.relationshipId == null && estimate.relationshipVersion == null &&
                estimate.direction == observation.direction && estimate.uncertaintyDeg == observation.uncertaintyDeg) { changed }
            observation.acquisitionDeviceId to null
        } else checkNotNull(estimate.relationshipId) { changed } to checkNotNull(estimate.relationshipVersion) { changed }
        check(observation.kind == source &&
            observation.identity.opticalPathId == (if (task.phone) "phone" else "secondary") &&
            estimate.opticalPathId == (if (task.secondaryOnly) "secondary" else "primary") &&
            estimate.source == observation.kind && !estimate.propagated &&
            estimate.absoluteUtcMs == observation.stamp.utcMidpointMs &&
            observation.id in estimate.observationIds && observations.add(observation.id) &&
            (installation == null || installation == key)) { changed }
        installation = key
        lastSidereal = sidereal
        last = measurement
        return measurement
    }

    /** Test the error floor at zero residual before permitting any slew. Never count this as arrival. */
    fun assess(readback: MountCoordinates, utcNow: Long, preflight: Boolean, elapsedNowMs: Long): AuxiliaryCenteringAssessment {
        val measurement = checkNotNull(last)
        // The first slew is absolute. Only subsequent assessments reuse an axis relative to
        // current mount readback. Phone measurements already budget the whole validity window.
        val age = elapsedNowMs - measurement.stamp.elapsedMidpointMs
        require(age in 0..VerificationPolicy().maxAbsoluteAgeMs)
        val target = if (preflight) measurement.axis else targetAt(measurement.stamp.utcMidpointMs)
        val assessment = AuxiliaryCentering.assess(
            target, measurement.axis, readback, measurement.estimate.uncertaintyDeg,
            measurement.motionUpperBoundDeg,
            if (task.solarBody == null) 0.0 else PushSolarBody.MARGIN_DEG,
            measurement.stamp.clockUncertaintyMs, if (preflight || lastSidereal || task.phone) 0L else age,
            task.toleranceArcmin,
            eyepieceFovDeg.takeIf { task.toleranceArcmin == null }, result?.residualArcmin,
            if (preflight) target else targetAt(utcNow), result?.uncertaintyArcmin)
        if (!preflight) result = assessment
        return assessment
    }
}
