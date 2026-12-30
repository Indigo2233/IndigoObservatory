package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.mount.MountTrackingState

import android.content.Context
import android.os.SystemClock
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.mount.AuxiliaryAxisMeasurement
import com.indigo.mobileobservatory.mount.AuxiliaryCenterTask
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/** Non-persistent proof of the currently checked mounting. A quick alignment cannot create one. */
internal class PhoneMountWitness private constructor(
    val calibration: OpticalCalibration,
    val geometry: CameraGeometry,
    val handEye: HandEyeCalibration?
) {
    companion object {
        fun from(calibration: OpticalCalibration, verification: OpticalObservation,
                 handEye: HandEyeCalibration?): PhoneMountWitness? {
            val geometry = verification.geometry ?: return null
            if (verification.kind != OpticalObservationKind.PHONE_PLATE || !calibration.canCheckRemount() ||
                verification.acquisitionDeviceId != "phone/" + calibration.source.physicalLensId ||
                !calibration.appliesTo(verification, primaryTelescopeAxis) ||
                calibration.sourceParity == ImageParity.UNKNOWN ||
                calibration.trainingObservationIds.size != 2 || calibration.validationObservationIds.size != 2 ||
                calibration.trainingObservationIds.any { it in calibration.validationObservationIds } ||
                verification.id !in calibration.validationObservationIds &&
                verification.id != calibration.lastRemount?.cameraId) return null
            if (geometry.parity == ImageParity.MIRRORED) {
                // Re-checking a single axis after a remount never verifies the new mirror extrinsic.
                if (handEye == null || !handEye.appliesTo(verification) ||
                    handEye.validationSample.observation != verification ||
                    handEye.trainingObservationIds.size < 3 || verification.id in handEye.trainingObservationIds ||
                    handEye.trainingSamples.any {
                        it.observation.independentReferenceId == verification.independentReferenceId
                    }) return null
            } else if (handEye != null) return null
            return PhoneMountWitness(calibration, geometry, handEye)
        }
    }

    fun accepts(shot: PhoneSkySolveResult, session: String, site: ObserverSite): Boolean {
        val observation = shot.observation ?: return false
        val sample = shot.handEyeSample ?: return false
        if (!shot.success || shot.inputFrameCount != 1 || shot.previewBurst || shot.mirrorBurstFallback ||
            shot.quickLensUnidentified || shot.skySolution?.success != true || shot.exposureMotionDeg == null ||
            observation.kind != OpticalObservationKind.PHONE_PLATE ||
            observation.acquisitionDeviceId != "phone/" + calibration.source.physicalLensId ||
            observation.geometry != geometry || !calibration.appliesTo(observation, primaryTelescopeAxis) ||
            !calibration.isIndependentReading(observation) || sample.observation != observation ||
            sample.sensorSessionId != session || sample.site != site || runCatching { sample.validate() }.isFailure) return false
        return handEye == null || (handEye.trainingSamples + handEye.validationSample).none {
            it.observation.id == observation.id || it.observation.independentReferenceId == observation.independentReferenceId
        }
    }
}

/** Only the local foreground page supplies the Camera2 exposure. No remote or stored optical fix. */
internal class PhoneCenterBinding(
    context: Context,
    val task: AuxiliaryCenterTask,
    val revision: MountModelRevision,
    val site: ObserverSite,
    val fieldDiameterDeg: Double?,
    private val repository: PointingRepository,
    private val witness: PhoneMountWitness,
    private val sensorSession: String,
    private val motion: MotionGate,
    private val currentPose: () -> Pair<Long, SkyPose>?,
    private val isCurrent: () -> Boolean,
    private val expose: suspend () -> PhoneSkySolveResult,
    private val onRelease: () -> Unit
) {
    private val app = context.applicationContext
    private val released = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val used = mutableSetOf<String>()
    private val calibration = witness.calibration
    private var anchor: HandEyeSample? = null
    private var hold: Pair<HandEyeSample, MountTrackingState>? = null
    @Volatile private var lockEpoch: Long? = null
    private val changed = app.getString(R.string.phone_center_changed)
    private val rejected = app.getString(R.string.phone_center_unusable)

    init {
        require(task.phone && !task.secondaryOnly && !task.handoff && sensorSession.isNotBlank())
        require(task.eyepiece == (calibration.model == RelationshipModel.AXIS_ONLY))
    }

    fun validate() {
        check(!cancelled.get() && !released.get() && isCurrent() &&
            repository.phoneMountFor(calibration) === witness && PhoneSiteProvider.savedSite(app)?.site == site) { changed }
        lockEpoch?.let { check(motion.phase == MotionPhase.STILL && motion.motionEpoch == it) { rejected } }
        hold?.let { (shot, tracking) ->
            val (at, sensor) = checkNotNull(currentPose()) { rejected }
            val stable = try {
                callObservatoryDomain("pointing.phoneHold", JSONObject()
                    .put("shot", shot.json()).put("sensor", sensor.json())
                    .put("elapsedMs", at - shot.observation.stamp.elapsedMidpointMs)
                    .put("latitude", site.latitudeDeg).put("longitude", site.longitudeDeg)
                    .put("elevation", site.elevationMeters).put("rate", tracking.confirmedRate?.name ?: "OFF")
                    .put("handEye", witness.handEye?.opticalInImu?.json()))
            } catch (invalid: IllegalArgumentException) {
                throw IllegalStateException(rejected, invalid)
            }
            check(stable == true) { rejected }
        }
    }

    /** Only commanded motion can end this still window. The next exposure starts after settling. */
    fun beforeSlew() {
        validate()
        check(lockEpoch != null) { rejected }
        hold = null
        lockEpoch = null
    }

    fun revoke() = cancelled.compareAndSet(false, true)

    fun release() {
        if (released.compareAndSet(false, true)) onRelease()
    }

    suspend fun measure(tracking: MountTrackingState): AuxiliaryAxisMeasurement {
        validate()
        check(lockEpoch == null) { rejected }
        val settled = withTimeoutOrNull(4_000) {
            while (motion.phase != MotionPhase.STILL) {
                delay(75)
                validate()
            }
            true
        }
        check(settled == true) { rejected }
        lockEpoch = motion.motionEpoch
        validate()
        val start = ObservationStamp(System.currentTimeMillis(), SystemClock.elapsedRealtime(), 0, 0)
        val shot = withTimeoutOrNull(VerificationPolicy().maxCapturePeriodMs) { expose() } ?: error(rejected)
        currentCoroutineContext().ensureActive()
        validate()
        check(witness.accepts(shot, sensorSession, site)) { rejected }
        val sample = checkNotNull(shot.handEyeSample)
        val observation = sample.observation
        val stamp = observation.stamp
        val end = ObservationStamp(System.currentTimeMillis(), SystemClock.elapsedRealtime(), 0, 0)
        check(stamp.exposureDurationMs > 0 && stamp.clockUncertaintyMs >= 0 &&
            stamp.compatibleClock(start) && stamp.compatibleClock(end) &&
            stamp.elapsedMidpointMs - stamp.exposureDurationMs / 2 - stamp.clockUncertaintyMs >= start.elapsedMidpointMs &&
            stamp.elapsedMidpointMs + stamp.exposureDurationMs / 2 + stamp.clockUncertaintyMs <= end.elapsedMidpointMs &&
            observation.id !in used && observation.independentReferenceId !in used) { rejected }
        used += observation.id
        used += observation.independentReferenceId
        val estimate = try {
            project(tracking.isSidereal, sample, checkNotNull(shot.exposureMotionDeg))
        } catch (invalid: IllegalArgumentException) {
            throw IllegalStateException(app.getString(R.string.phone_center_alignment), invalid)
        }
        if (anchor == null) anchor = sample
        hold = sample to tracking
        validate()
        // The frame uncertainty already includes observed motion. The shared assessment
        // supplies the clock and ephemeris terms and checks freshness again before a slew.
        return AuxiliaryAxisMeasurement(observation, estimate, motionUpperBoundDeg = 0.0)
    }

    private fun project(tracking: Boolean, sample: HandEyeSample, motionDeg: Double): PointingEstimate {
        val observation = sample.observation
        val result = callObservatoryDomain("pointing.measurePhoneAxis", JSONObject()
            .put("shot", sample.json()).put("anchor", anchor?.json())
            .put("latitude", site.latitudeDeg).put("longitude", site.longitudeDeg)
            .put("elevation", site.elevationMeters).put("tracking", tracking)
            .put("mirrored", calibration.sourceParity == ImageParity.MIRRORED)
            .put("handEye", witness.handEye?.opticalInImu?.json())
            .put("handEyeBound", witness.handEye?.uncertaintyDeg)
            .put("axis", calibration.axisInSource.json())
            .put("validationResidual", calibration.residualDeg)
            .put("calibrationBound", calibration.uncertaintyDeg)
            .put("remountBound", calibration.lastRemount?.errorBoundDeg ?: 0.0)
            .put("frameBound", observation.uncertaintyDeg)
            .put("exposureMotion", motionDeg)) as JSONObject
        val utc = observation.stamp.utcMidpointMs
        return PointingEstimate(SkyDirection(result.getDouble("raDeg"), result.getDouble("decDeg")),
            calibration.target.opticalPathId, utc, utc, result.getDouble("uncertaintyDeg"),
            calibration.id, calibration.version, observation.kind,
            setOf(observation.id) + calibration.trainingObservationIds + calibration.validationObservationIds +
                listOfNotNull(calibration.lastRemount?.cameraId, calibration.lastRemount?.referenceId),
            propagated = false)
    }

    private fun HandEyeSample.json() = JSONObject().put("utcMs", observation.stamp.utcMidpointMs)
        .put("sensor", sensorPose.json()).put("optical", checkNotNull(observation.pose).json())
    private fun SkyPose.json() = JSONArray().put(right.json()).put(up.json()).put(forward.json())
    private fun SkyVector.json() = JSONArray().put(x).put(y).put(z)
}
