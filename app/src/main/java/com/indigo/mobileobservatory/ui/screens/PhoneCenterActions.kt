package com.indigo.mobileobservatory.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.camera.PhoneCameraCapability
import com.indigo.mobileobservatory.mount.*
import com.indigo.mobileobservatory.pointing.*
import com.indigo.mobileobservatory.ui.model.CenteringIssue
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** UI interlock for the existing phone capture loop and the foreground mount owner. */
internal class PhoneCenterControl {
    var binding by mutableStateOf<PhoneCenterBinding?>(null)
    var confirming by mutableStateOf(false)
    var details by mutableStateOf<String?>(null)
    var lastTaskId by mutableStateOf<String?>(null)
    val reserved get() = confirming || binding != null || details != null

    fun lostForeground(vm: CameraViewModel?) {
        details = null
        lastTaskId = null
        confirming = false
        binding?.let { if (it.revoke()) vm?.stopPhoneCenter(it.task.id) }
    }
}

@Composable
internal fun PhoneCenterProgress(vm: CameraViewModel, progress: PrecisionGotoProgress, onDismiss: () -> Unit) {
    val task = progress.auxiliary?.takeIf { it.phone } ?: return
    PhoneCenterProgressDialog(task.name, task.eyepiece, progress.isActive, progress.message,
        progress.phase == PrecisionGotoPhase.FAILED, progress.errorArcmin, progress.uncertaintyArcmin,
        onStop = { vm.stopPhoneCenter(task.id) }, onDismiss)
}

private data class PhoneOfferKey(
    val target: StarMapTarget,
    val witness: PhoneMountWitness,
    val camera: String,
    val sensorSession: String,
    val site: ObserverSite,
    val mount: MountModelRevision,
    val optics: Long,
    val field: VerificationField,
    val capture: PhoneCaptureAttempt,
    val raw: Boolean,
    val foregroundGeneration: Int
)

/** Keep this owner above adaptive layout slots, so moving a button cannot drop an active exposure. */
@Composable
internal fun rememberPhoneActions(
    vm: CameraViewModel,
    control: PhoneCenterControl,
    visibility: PushCaptureVisibility,
    source: PhoneSkyAttitudeSource,
    camera: PhoneCameraCapability?,
    calibration: OpticalCalibration?,
    field: VerificationField?,
    site: ObserverSite?,
    target: StarMapTarget?,
    capture: PhoneCaptureAttempt,
    raw: Boolean,
    available: Boolean,
    idleNow: () -> Boolean,
    onCheck: ((String, String) -> Unit)?,
    onAlign: () -> Unit,
    onOptics: () -> Unit,
    onBegin: () -> Unit
): @Composable () -> Unit {
    val scope = rememberCoroutineScope()
    val idle = idleNow()
    val context = LocalContext.current.applicationContext
    val caps by vm.mountPointingCapabilities.collectAsStateWithPageLifecycle()
    val revision by vm.mountModelRevision.collectAsStateWithPageLifecycle()
    val optics by vm.pointingOpticsRevision.collectAsStateWithPageLifecycle()
    val motion by vm.mountMotionState.collectAsStateWithPageLifecycle()
    val progress by vm.precisionGotoProgress.collectAsStateWithPageLifecycle()
    val guiding by vm.guideRunning.collectAsStateWithPageLifecycle()
    val calibrating by vm.guideCalibrating.collectAsStateWithPageLifecycle()
    val recording by vm.isRecording.collectAsStateWithPageLifecycle()
    val remote by vm.remoteClient.state.collectAsStateWithPageLifecycle()
    val foreground = visibility.visible && !remote.isRemoteActive
    LaunchedEffect(remote.isRemoteActive) {
        if (remote.isRemoteActive) control.lostForeground(vm)
    }
    val task = progress.auxiliary?.takeIf { it.phone && it.id == control.lastTaskId }
    val canOffer = foreground && available && caps.readCoordinates && caps.goto &&
        camera?.supportsManualSensor == true && site != null && target != null && calibration != null && field != null
    val witness = if (canOffer) vm.pointingRepository.phoneMountFor(checkNotNull(calibration)) else null
    val offer = if (witness == null || site == null || camera == null || target == null || field == null) null else {
        val eye = witness.calibration.model == RelationshipModel.AXIS_ONLY
        val key = PhoneOfferKey(target, witness, camera.cameraId, source.sensorSessionId, site, revision,
            optics, field, capture, raw, visibility.generation)
        val issue = when {
            eye && field.circleDiameterDeg == null -> CenteringIssue.OPTICS
            guiding || calibrating || recording -> CenteringIssue.BUSY
            else -> null
        }
        AuxiliaryCenterUi(
            key, target.name, target.coordinatesText(), localizedCameraLabel(camera), eye, field.circleDiameterDeg,
            PrecisionGotoMath.degreesToArcmin(witness.calibration.residualDeg), false, null, issue,
            if (eye) null else storedCenterTolerance(),
            onStart = { tolerance ->
                val id = UUID.randomUUID().toString()
                val request = AuxiliaryCenterTask(id, target.name, target.raHours, target.decDegrees, target.frame,
                    tolerance, target.solarBody, eye, handoff = false, phone = true)
                val binding = PhoneCenterBinding(context, request, key.mount, site, field.circleDiameterDeg,
                    vm.pointingRepository, witness, key.sensorSession, source.motionGate,
                    currentPose = source::recentSensorPose,
                    isCurrent = {
                        !vm.remoteClient.state.value.isRemoteActive && visibility.visible &&
                            visibility.generation == key.foregroundGeneration &&
                            source.sensorSessionId == key.sensorSession && source.hasRecentMotionSample(SystemClock.elapsedRealtime()) &&
                            vm.pointingOpticsRevision.value == key.optics &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    },
                    expose = {
                        source.captureAndSolve(site, capture.exposureSeconds, capture.iso, key.camera,
                            preferRaw = raw, burstFrameCount = 1, updateLivePointing = false,
                            mirrored = witness.geometry.parity == ImageParity.MIRRORED,
                            installationRevision = witness.calibration.source.installationRevision,
                            opticsRevision = witness.calibration.source.opticsRevision,
                            handEyeCalibration = witness.handEye)
                    },
                    onRelease = {
                        scope.launch {
                            if (control.binding?.task?.id == id) control.binding = null
                        }
                    })
                if (control.binding != null || !idleNow() || runCatching { binding.validate() }.isFailure) {
                    binding.release()
                    false
                } else {
                    control.binding = binding
                    if (vm.startPhoneCenter(binding)) {
                        onBegin()
                        control.lastTaskId = id
                        control.details = id
                        true
                    } else {
                        binding.release()
                        false
                    }
                }
            },
            onResolve = { if (it == CenteringIssue.OPTICS) onOptics() else onAlign() }
        )
    }
    val entry = rememberPhoneCenterEntry(offer, foreground && !motion.isActive && idle)
    SideEffect { control.confirming = entry.confirming }
    val active = control.binding
    LaunchedEffect(active) {
        // Cover IMU/session failure even while waiting for the mount, including a late
        // Camera2 callback. STOP before a lazy motion job enters its body may skip cleanup.
        if (active != null) {
            while (control.binding === active) {
                delay(200)
                if (control.binding !== active) break
                if (!vm.ownsPhoneCenter(active.task.id)) {
                    active.release()
                    break
                }
                if (runCatching { active.validate() }.isFailure && active.revoke()) {
                    vm.stopPhoneCenter(active.task.id)
                }
            }
        }
    }
    if (foreground && task != null && task.id == control.details) {
        PhoneCenterProgress(vm, progress) { control.details = null }
    } else if (active == null && control.details != null) {
        LaunchedEffect(control.details, task?.id) { control.details = null }
    }
    return {
        val check = canOffer && witness == null && calibration != null && camera != null
        val mirror = calibration?.sourceParity == ImageParity.MIRRORED
        val local = task?.takeIf { it.id == active?.task?.id || it.target() == target }
        if (canOffer || local != null || active != null) {
            PhoneCenterActions(entry, enabled = idle && !motion.isActive, active = active != null,
                onCheckMount = if (check && !mirror && onCheck != null) ({
                    onCheck(checkNotNull(calibration).remountKey, checkNotNull(camera).cameraId)
                }) else null,
                onMirrorCalibration = if (check && mirror) onAlign else null,
                onDetails = local?.let { current -> { control.details = current.id } })
        }
    }
}
