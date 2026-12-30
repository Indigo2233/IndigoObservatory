package com.indigo.mobileobservatory.remote

import android.content.Context
import android.os.SystemClock
import com.indigo.mobileobservatory.astro.*
import com.indigo.mobileobservatory.astrometry.PlateSolveResult
import com.indigo.mobileobservatory.astrometry.RemotePlateSolveOutcome
import com.indigo.mobileobservatory.camera.Camera
import com.indigo.mobileobservatory.mount.PrecisionGotoProgress
import com.indigo.mobileobservatory.pointing.*
import com.indigo.mobileobservatory.ui.model.CenteringIssue
import com.indigo.mobileobservatory.ui.viewmodel.AuxiliaryCenterOffer
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.util.UUID
import org.json.JSONObject

/** The token binds this particular control grant and the Host's own immutable device snapshots.
 * It is never an authorization credential. The Host rechecks both authority and devices on use. */
internal class RemotePointingRevision<T> {
    private var current: Pair<T, String>? = null

    @Synchronized
    fun revision(value: T): String {
        current?.takeIf { it.first == value }?.let { return it.second }
        return UUID.randomUUID().toString().also { current = value to it }
    }

    @Synchronized
    fun clear(matches: (T) -> Boolean = { true }) {
        if (current?.first?.let(matches) == true) current = null
    }
}

internal class RemoteAuxiliaryProjection(private val context: Context, private val vm: CameraViewModel) {
    private data class Equipment(
        val session: String, val epoch: Long, val camera: Camera, val identifier: String,
        val site: ObserverSite?, val optics: Long, val calibration: OpticalCalibration?,
        val roi: com.indigo.mobileobservatory.camera.Roi, val exposureUs: Float, val gain: Float,
        val pixelFormat: com.indigo.mobileobservatory.camera.PixelFormat
    )

    private data class Snapshot(
        val equipment: Equipment,
        val primary: AuxiliaryCenterOffer,
        val secondary: AuxiliaryCenterOffer,
        val pushIssue: CenteringIssue?
    )

    private val revisions = RemotePointingRevision<Snapshot>()

    fun clear(epoch: Long? = null) = revisions.clear { epoch == null || it.equipment.epoch == epoch }

    private fun equipment(request: RemoteRequestContext): Equipment? {
        val camera = vm.guideCameraManager.activeCamera?.takeIf { it.isOpen.value } ?: return null
        val cameraId = vm.auxiliaryReferenceCameraId() ?: return null
        return Equipment(request.sessionId, request.control.epoch, camera, cameraId,
            PhoneSiteProvider.savedSite(context)?.site, vm.pointingOpticsRevision.value,
            vm.pointingRepository.auxiliaryRelationship(cameraId),
            camera.currentRoi, camera.currentExposureUs, camera.currentGain, camera.currentPixelFormat)
    }

    private fun snapshot(request: RemoteRequestContext): Snapshot? {
        if (request.role != RemoteSessionRole.CONTROL || !request.control.isController || !request.checkControl()) return null
        val equipment = equipment(request) ?: return null
        val primary = vm.auxiliaryCenterOffer() ?: return null
        val secondary = vm.auxiliaryCenterOffer(secondaryOnly = true) ?: return null
        // No mount is needed for manual push-to. Do not let its absence hide the actual blocker.
        val issue = when {
            vm.guideRunning.value || vm.guideCalibrating.value || vm.guideAutoStarting.value -> CenteringIssue.GUIDING
            vm.auxiliaryCaptureBusy.value || vm.guideGainWriteInProgress.value || vm.mountMotionState.value.isActive ->
                CenteringIssue.BUSY
            !vm.guideReferenceReady.value -> CenteringIssue.RAW
            !equipment.camera.isCapturing.value -> CenteringIssue.PREVIEW
            equipment.exposureUs !in 500_000f..5_000_000f -> CenteringIssue.EXPOSURE
            equipment.site == null -> CenteringIssue.SITE
            equipment.calibration == null -> CenteringIssue.CALIBRATION
            else -> secondary.problem?.takeUnless { it.isMountIssue }
        }
        return Snapshot(equipment, primary, secondary, issue)
    }

    fun state(request: RemoteRequestContext): JSONObject? {
        // A view poll, or a late poll from a revoked lease, cannot invalidate the active seat.
        if (request.role != RemoteSessionRole.CONTROL || !request.control.isController || !request.checkControl()) {
            return null
        }
        val current = try {
            snapshot(request)
        } catch (_: Exception) {
            // Devices may disconnect while status is being assembled. Never break the STOP surface.
            null
        }
        if (!request.checkControl()) return null
        if (current == null) {
            clear()
            return null
        }
        return JSONObject()
            .put("camera", current.primary.cameraName)
            .put("revision", revisions.revision(current))
            .put("primary", current.primary.projection())
            .put("secondary", current.secondary.projection())
            .put("pushIssue", current.pushIssue?.name)
    }

    private fun requireSnapshot(request: RemoteRequestContext, revision: String): Snapshot {
        val value = checkNotNull(snapshot(request)) { "Guide camera unavailable" }
        check(revisions.revision(value) == revision && request.checkControl()) { "Pointing setup changed" }
        return value
    }

    fun start(request: RemoteRequestContext, command: RemoteCommand.StartAuxiliaryCenter) {
        val current = requireSnapshot(request, command.revision)
        val offer = if (command.secondaryOnly) current.secondary else current.primary
        check(offer.problem == null && offer.binding != null && offer.secondaryOnly == command.secondaryOnly &&
            offer.handoff == command.handoff && (command.toleranceArcmin != null || offer.eyepiece)) {
            "Confirm pointing source, goal and guiding again"
        }
        check(request.checkControl()) { "control authority changed" }
        check(vm.startAuxiliaryCenter(offer, command.name, command.raHours, command.decDegrees,
            command.frame, command.toleranceArcmin, command.solarBody)) { "Auxiliary centering was not started" }
        clear()
    }

    /** Resolve before queueing and verify again after any asynchronous boundary before acquiring a camera. */
    fun solve(request: RemoteRequestContext, revision: String, push: RemoteCommand.PushAuxiliary?): AuxiliarySolve {
        val snapshot = requireSnapshot(request, revision)
        if (push != null) check(snapshot.pushIssue == null) { "Host push-to setup is incomplete" }
        return AuxiliarySolve(snapshot.primary.cameraName) {
            requireSnapshot(request, revision)
            val outcome = if (push == null) vm.solveAuxiliaryFrame() to null else guide(snapshot.equipment, push)
            check(request.checkControl() && equipment(request) == snapshot.equipment) { "Pointing setup changed" }
            outcome
        }
    }

    /** A single time-stamped measurement, never a claim that the scope is still there after a network delay.
     * The existing three-frame stability evidence certifies the exposure. Do not take ownership of a local
     * observer's ongoing motion monitor or use a previous single-frame plate solution. */
    private suspend fun guide(
        input: Equipment, command: RemoteCommand.PushAuxiliary
    ): Pair<RemotePlateSolveOutcome, JSONObject> {
        val site = checkNotNull(input.site)
        val calibration = checkNotNull(input.calibration)
        val verification = PushToVerificationSession(VerificationPolicy(maxClockUncertaintyMs = 15_000.0))
        verification.setTask(command.revision, calibration.id)
        val ticket = checkNotNull(verification.beginCapture(SystemClock.elapsedRealtime()))
        val sample = vm.captureAuxiliaryStableReference(site, command.tracking)
        val estimate = checkNotNull(vm.pointingRepository.projectAuxiliary(sample, calibration))
        val stamp = sample.observation.stamp
        check(stamp.compatibleClock(ObservationStamp(System.currentTimeMillis(), SystemClock.elapsedRealtime(), 0, 0)) &&
            sample.stability.site == site && sample.stability.trackingSky == command.tracking &&
            sample.stability.frameSamples.last().captureGeneration == input.camera.scienceCaptureGeneration &&
            sample.stability.frameSamples.first().earliestExposureElapsedMs >= ticket.requestedElapsedMs)
        val proof = auxiliaryPushEvidence(sample, estimate, site, calibration.id, calibration.valid,
            if (command.solarBody == null) 0.0 else PushSolarBody.MARGIN_DEG) { at ->
            command.solarBody?.position(at, site) ?: EquatorialCoordinates(command.raHours * 15.0, command.decDegrees)
                .let { if (command.frame == "JNOW") EquatorialEpoch.jnowToJ2000(it, at) else it }
        }
        val now = SystemClock.elapsedRealtime()
        val motion = AuxiliaryOpticalMotion(site, command.tracking).apply { configure(sample.stability) }.state
        check(motion.reliable && motion.epoch == ticket.motionEpoch) { "Retake a steady exposure" }
        verification.observeMotion(motion.epoch, motion.phase, now)
        // No current-view or arrival claim. This validates the exposure and error budget only.
        check(verification.complete(ticket, proof, VerificationField(), now)) { "Retake a steady exposure" }
        val direction = PushToGuidance.compute(proof.opticalAltDeg, proof.opticalAzDeg,
            proof.targetAltDegAtObservation, proof.targetAzDegAtObservation)
        val measured = sample.observation.direction
        return RemotePlateSolveOutcome(
            PlateSolveResult(true, "", raDeg = measured.raDeg, decDeg = measured.decDeg), primaryEstimate = estimate
        ) to JSONObject()
            .put("utcMs", stamp.utcMidpointMs)
            .put("altDeg", direction.deltaAltDeg)
            .put("azDeg", direction.deltaAzDeg.takeIf { direction.azimuthDefined && !direction.zenithDegenerate })
            .put("separationDeg", direction.separationDeg)
            .put("uncertaintyDeg", proof.uncertaintyDeg)
    }
}

internal class AuxiliarySolve(
    val camera: String,
    val capture: suspend () -> Pair<RemotePlateSolveOutcome, JSONObject?>
)

private fun AuxiliaryCenterOffer.projection() = JSONObject()
    .put("eyepiece", eyepiece)
    .put("fieldDiameterDeg", fieldDiameterDeg)
    .put("residualArcmin", residualArcmin)
    .put("handoff", handoff)
    .put("temporaryExposureUs", temporaryExposureUs)
    .put("issue", problem?.name)

internal fun PrecisionGotoProgress.auxiliaryProjection(): JSONObject? {
    val task = auxiliary?.takeUnless { it.phone } ?: return null
    return JSONObject()
        .put("id", task.id)
        .put("name", task.name)
        .put("raHours", task.raHours)
        .put("decDegrees", task.decDeg)
        .put("frame", task.frame)
        .put("solarBody", task.solarBody?.name)
        .put("toleranceArcmin", task.toleranceArcmin)
        .put("handoff", task.handoff)
        .put("eyepiece", task.eyepiece)
        .put("secondaryOnly", task.secondaryOnly)
        .put("errorArcmin", errorArcmin)
        .put("uncertaintyArcmin", uncertaintyArcmin)
}

internal fun PointingEstimate.projection() = JSONObject()
    .put("raDeg", direction.raDeg)
    .put("decDeg", direction.decDeg)
    .put("uncertaintyDeg", uncertaintyDeg)
    .put("utcMs", absoluteUtcMs)
