package com.indigo.mobileobservatory.ui.viewmodel

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.indigo.mobileobservatory.BuildConfig
import com.indigo.mobileobservatory.guide.GuideHandoff
import com.indigo.mobileobservatory.guide.GuideRelock
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.pointing.PointingReferenceCameraState
import com.indigo.mobileobservatory.pointing.PointingReferenceIssue
import com.indigo.mobileobservatory.pointing.PointingReferencePreflight
import com.indigo.mobileobservatory.pointing.PointingReferenceState
import com.indigo.mobileobservatory.pointing.MainPushSnapshot
import com.indigo.mobileobservatory.astrometry.SolvedImageWcs
import com.indigo.mobileobservatory.pointing.OpticalObservation
import com.indigo.mobileobservatory.accessories.AccessoryDeviceManager
import com.indigo.mobileobservatory.accessories.power.DewHeaterMode
import com.indigo.mobileobservatory.accessories.power.PowerInterfaceNames
import com.indigo.mobileobservatory.camera.*
import com.indigo.mobileobservatory.camera.playerone.PlayerOneCamera
import com.indigo.mobileobservatory.camera.qhyccd.QhyCamera
import com.indigo.mobileobservatory.camera.zwo.ZwoAsiCamera
import com.indigo.mobileobservatory.camera.toupcam.EAFInfo
import com.indigo.mobileobservatory.camera.toupcam.FilterWheelInfo
import com.indigo.mobileobservatory.camera.toupcam.ToupcamCamera
import com.indigo.mobileobservatory.license.License
import com.indigo.mobileobservatory.astrometry.AstapRunner
import com.indigo.mobileobservatory.astrometry.D50Manager
import com.indigo.mobileobservatory.astrometry.FitsSolveHintReader
import com.indigo.mobileobservatory.astrometry.PlateSolveResult
import com.indigo.mobileobservatory.astrometry.RemotePlateSolveOutcome
import com.indigo.mobileobservatory.astrometry.SolveCaptureSettings
import com.indigo.mobileobservatory.astrometry.retrySolveCapture
import com.indigo.mobileobservatory.astrometry.solveWithFallback
import com.indigo.mobileobservatory.mount.MountModule
import com.indigo.mobileobservatory.mount.AuxiliaryAxisMeasurement
import com.indigo.mobileobservatory.mount.AuxiliaryCenterSession
import com.indigo.mobileobservatory.mount.AuxiliaryCenterTask
import com.indigo.mobileobservatory.pointing.auxiliaryRelationship
import com.indigo.mobileobservatory.pointing.projectAuxiliary
import com.indigo.mobileobservatory.pointing.finderAxis
import com.indigo.mobileobservatory.pointing.PhoneSiteProvider
import com.indigo.mobileobservatory.astro.FovInstrumentMode
import com.indigo.mobileobservatory.astro.OpticsTrainId
import com.indigo.mobileobservatory.quality.FocusFieldHistory
import com.indigo.mobileobservatory.quality.FocusScanLink
import com.indigo.mobileobservatory.quality.FocusFieldSurvey
import com.indigo.mobileobservatory.quality.reviewId
import com.indigo.mobileobservatory.astro.PointingOpticsEndpoint
import com.indigo.mobileobservatory.astro.PointingOpticsSelection
import com.indigo.mobileobservatory.astro.PushSolarBody
import com.indigo.mobileobservatory.mount.MountAccessMode
import com.indigo.mobileobservatory.mount.MountBluetoothDevice
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.mount.MountMotionState
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.mount.SolarSweepRate
import com.indigo.mobileobservatory.solar.SolarFrameCadence
import com.indigo.mobileobservatory.mount.MountTrackingRate
import com.indigo.mobileobservatory.mount.MountProtocolType
import com.indigo.mobileobservatory.mount.MountTransportType
import com.indigo.mobileobservatory.mount.MountUsbDevice
import com.indigo.mobileobservatory.mount.SkyWatcherMountMode
import com.indigo.mobileobservatory.astro.CoordinateTransform
import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.astro.EquatorialEpoch
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.mount.SkyWatcherEquatorialMath
import com.indigo.mobileobservatory.sequence.AutofocusRun
import com.indigo.mobileobservatory.sequence.DeviceUnavailable
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.sequence.SequenceTriggerTarget
import com.indigo.mobileobservatory.sequence.SequenceInstructionSkipped
import com.indigo.mobileobservatory.sequence.SequenceHardware
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequenceMosaicPlan
import com.indigo.mobileobservatory.sequence.SequenceEphemeris
import com.indigo.mobileobservatory.sequence.SequenceCaptureService
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.SequenceRunState
import com.indigo.mobileobservatory.sequence.SequenceSettings
import com.indigo.mobileobservatory.sequence.SequenceSkyTarget
import com.indigo.mobileobservatory.sequence.SequenceWorld
import com.indigo.mobileobservatory.sequence.SessionFrame
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.VirtualSequenceHardware
import com.indigo.mobileobservatory.sequence.VirtualSequenceStatus
import com.indigo.mobileobservatory.sequence.FrameAcquisition
import com.indigo.mobileobservatory.sequence.SavedSequenceExposure
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.mount.PrecisionGotoMath
import com.indigo.mobileobservatory.mount.FieldMountRequest
import com.indigo.mobileobservatory.pointing.OpticalObservationKind
import com.indigo.mobileobservatory.mount.PrecisionGotoProgress
import com.indigo.mobileobservatory.ui.components.RecordLimit
import com.indigo.mobileobservatory.ui.components.RecordLimitType
import com.indigo.mobileobservatory.ui.devices.DeviceControlDestination
import com.indigo.mobileobservatory.util.DeterministicResourceCleaner
import com.indigo.mobileobservatory.util.FileLogger
import com.indigo.mobileobservatory.util.ImageUtils
import com.indigo.mobileobservatory.media.CaptureFitsContext
import com.indigo.mobileobservatory.media.CameraImagePreview
import com.indigo.mobileobservatory.media.StillFitsMetadata
import com.indigo.mobileobservatory.polar.HostPolarSolveOutcome
import com.indigo.mobileobservatory.polar.RemotePolarSolveRequest
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.recording.FitsSequenceWriter
import com.indigo.mobileobservatory.recording.fitsSubframe
import com.indigo.mobileobservatory.recording.PlanetRecordingWindow
import com.indigo.mobileobservatory.planet.PlanetTrackingMode
import com.indigo.mobileobservatory.remote.RemoteClientController
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteCommand
import com.indigo.mobileobservatory.remote.RemoteObservatoryController
import com.indigo.mobileobservatory.recording.Mp4Writer
import com.indigo.mobileobservatory.recording.PSERWriter
import com.indigo.mobileobservatory.recording.SERWriter
import com.indigo.mobileobservatory.recording.RawRecordingNormalizer
import com.indigo.mobileobservatory.recording.RecordingWriteOutcome
import com.indigo.mobileobservatory.recording.RecordingWriteSession
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.stacking.LiveCaptureLimit
import com.indigo.mobileobservatory.stacking.LiveStackSession
import com.indigo.mobileobservatory.stacking.LiveStackState
import com.indigo.mobileobservatory.stacking.LiveStackAdmission
import com.indigo.mobileobservatory.stacking.StackRoiAspect
import com.indigo.mobileobservatory.stacking.StackRoiPlanner
import com.indigo.mobileobservatory.stacking.StackRoiContext
import com.indigo.mobileobservatory.stacking.StackRoiApplyPhase
import com.indigo.mobileobservatory.stacking.StackRoiApplyState
import com.indigo.mobileobservatory.stacking.PixelTraits
import com.indigo.mobileobservatory.stacking.StackSessionKey
import com.indigo.mobileobservatory.stacking.StackMode
import com.indigo.mobileobservatory.stacking.StackingCoordinator
import com.indigo.mobileobservatory.stacking.StackTarget
import com.indigo.mobileobservatory.stacking.ScienceFrameProvenance
import com.indigo.mobileobservatory.stacking.SerCfaInterpretation
import com.indigo.mobileobservatory.stacking.CalibrationRecordingContext
import com.indigo.mobileobservatory.stacking.CalibrationType
import com.indigo.mobileobservatory.settings.CameraDefaults
import com.indigo.mobileobservatory.settings.CoverDefaults
import com.indigo.mobileobservatory.settings.DeviceSettingsRepository
import com.indigo.mobileobservatory.settings.FocuserDefaults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.indigo.mobileobservatory.accessories.focuser.AutofocusFailure
import com.indigo.mobileobservatory.accessories.focuser.AutofocusIssue
import com.indigo.mobileobservatory.accessories.focuser.AutofocusMeter
import com.indigo.mobileobservatory.accessories.focuser.AutofocusPhase
import com.indigo.mobileobservatory.accessories.focuser.AutofocusProgress
import com.indigo.mobileobservatory.accessories.focuser.AutofocusSettings
import com.indigo.mobileobservatory.accessories.focuser.RemoteFocuserGrant
import com.indigo.mobileobservatory.accessories.focuser.runAutofocusSweep
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.LinkedBlockingQueue
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class CaptureFormat { FITS, JPG }
enum class RecordFormat { SER, PSER, MP4, FITS }

typealias GuideStar = com.indigo.mobileobservatory.guide.GuideStar
typealias GuideCorrection = com.indigo.mobileobservatory.guide.GuideCorrection
typealias GuideHistoryPoint = com.indigo.mobileobservatory.guide.GuideHistoryPoint
typealias GuideAlgorithm = com.indigo.mobileobservatory.guide.GuideAlgorithm
typealias GuideCalibrationState = com.indigo.mobileobservatory.guide.GuideCalibrationState
typealias GuideCalibration = com.indigo.mobileobservatory.guide.GuideCalibration
private typealias GuideVector = com.indigo.mobileobservatory.guide.GuideVector

/** Safe numeric projection of the most recent plate-solve attempt. Raw logs and paths are omitted. */
internal data class IrisPlateSolveSnapshot(
    val success: Boolean,
    val raDeg: Double? = null,
    val decDeg: Double? = null,
    val rotationDeg: Double? = null,
    val fovWidthDeg: Double? = null,
    val fovHeightDeg: Double? = null,
    val pixelScaleArcsec: Double? = null,
    val matchedStars: Int? = null,
    val rmsResidualDeg: Double? = null,
    val confidence: Double? = null,
)

class CameraViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application

    companion object {
        private const val TAG = "CameraVM"
        private const val GOTO_TOLERANCE_DEG = 0.05
        private const val GOTO_STABLE_SAMPLES = 2
        private const val MOTION_STABLE_TOLERANCE_DEG = 0.01
        private const val MOTION_STABLE_SAMPLES = 3
        private const val RECORD_QUEUE_CAPACITY = 8
        /** A save notice stays visible for three seconds, then disappears. */
        private const val CAPTURE_NOTICE_MS = 3_000L
        /** One retained preview frame; a 26 MP RGB48 frame stays below this bound. */
        private const val MAX_DISPLAYED_FRAME_BYTES = 160L * 1024 * 1024
        /** Copy bandwidth for the retained frame; keeps the preview's cost unchanged. */
        private const val DISPLAYED_FRAME_COPY_BYTES_PER_SECOND = 256L * 1024 * 1024
        /** The shortest gap between two retained copies. */
        private const val MIN_DISPLAYED_FRAME_COPY_INTERVAL_MS = 50L
    }

    val cameraManager = DahengCameraManager(application)
    val guideCameraManager = DahengCameraManager(
        context = application,
        sessionName = "guide",
        enableAccessories = false
    )
    val accessoryManager = AccessoryDeviceManager(application)
    private val frameProcessor = FrameProcessor()
    private val guideFrameProcessor = FrameProcessor().apply { rawMonochrome = true }
    private val captureFrameProcessor = FrameProcessor(bitmapBufferCount = 1, downsample = false)
    private val softwareBinning = SoftwareBinning()
    val stacking = StackingCoordinator(application, viewModelScope,
        captureTemperature = { calibrationTemperature() },
        isSourceBusy = { file ->
            val recording = currentRecordingFile
            val active = getActiveSequenceSessionDirectory()
            (recording != null || active != null) && runCatching {
                val source = file.canonicalFile
                source == recording?.canonicalFile || active?.let { source.startsWith(it.canonicalFile) } == true
            }.getOrDefault(true)
        }
    )
    private val remoteObservatoryDelegate = lazy { RemoteObservatoryController(application, this) }
    val remoteObservatory by remoteObservatoryDelegate
    private val remoteClientDelegate = lazy {
        // Under cacheDir/media-share so FileProvider can share and play cached Host files.
        RemoteClientController(File(application.cacheDir, "media-share/remote-media"))
    }
    val remoteClient by remoteClientDelegate
    private val remoteMirrorDelegate = lazy { RemoteSessionMirror(remoteClient, viewModelScope) }
    private val remoteMirror by remoteMirrorDelegate
    private val _sharedRemoteLink = MutableStateFlow<String?>(null)
    val sharedRemoteLink: StateFlow<String?> = _sharedRemoteLink.asStateFlow()
    private val solarScanDelegate = lazy { SolarScanViewModel(getApplication()) }
    val solarScanViewModel by solarScanDelegate

    /** Opens the Compose Multiplatform remote workspace shared with the browser client. */
    fun openSharedRemote(link: String) {
        val trimmed = link.trim()
        if (trimmed.isEmpty()) return
        if (remoteClientDelegate.isInitialized() && remoteClient.state.value.isRemoteActive) {
            remoteClient.disconnect()
        }
        _sharedRemoteLink.value = trimmed
    }

    fun closeSharedRemote() {
        _sharedRemoteLink.value = null
    }

    private fun remoteActive(): Boolean = remoteMirror.active()
    val remoteSessionActive: StateFlow<Boolean> get() = remoteMirror.isActive

    private fun remoteSubmit(command: RemoteCommand) {
        remoteClient.submit(command)
    }

    /** Stop local hardware and task engines before the UI is bound to a remote Host. */
    private suspend fun stopLocalTasksForRemote() {
        closeFocusAssist()
        runCatching { sequenceRuntime.stopLocal() }
        _mountStopSignal.update { it + 1L }
        stopLocalFocusMotion()
        runCatching { mountModule.stopMountMotion() }
        synchronized(guideOperationLock) {
            guideAcquisition.requested = false
            runCatching { stopGuideOperations() }
        }
        guideCameraManager.activeCamera?.let { guideCamera ->
            withContext(Dispatchers.IO) {
                try {
                    guideAcquisition.reconcile(guideCamera)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    guideGainWriteMutex.withLock {
                        if (guideCameraManager.activeCamera === guideCamera) guideCamera.stopCapture()
                    }
                }
            }
        }
        _guideExposing.value = false
        guidePreviewPipeline.stop(clearFrame = false)
        runCatching { planetTracking.leaveCapture() }
        if (_isRecording.value || _recordingFinalizing.value) runCatching { stopLocalRecording() }
        val livePhase = stacking.live.state.value.phase
        if (livePhase == LiveStackPhase.RUNNING || livePhase == LiveStackPhase.PAUSING) {
            runCatching { stacking.live.pause("remote_session") }
        }
        cancelPendingFrameSnapshot("remote_session")
    }
    @Volatile private var stackFrameGeometry: Triple<Int, Int, PixelFormat>? = null
    private val scienceProvenance = ScienceFrameProvenance()
    private val previewEpoch = CameraPreviewEpoch()
    @Volatile private var activePreviewTraits: PixelTraits? = null
    @Volatile private var recordingDisplayTraits: PixelTraits? = null
    private val _cameraCfa = MutableStateFlow(SerCfaInterpretation.AUTO)
    val cameraCfa: StateFlow<SerCfaInterpretation> =
        remoteMirror.override(_cameraCfa.asStateFlow()) { remoteCameraCfa(it) }
    private val _showCameraCfaDialog = MutableStateFlow(false)
    val showCameraCfaDialog = _showCameraCfaDialog.asStateFlow()
    private val _cameraCfaApplying = MutableStateFlow(false)
    val cameraCfaApplying = _cameraCfaApplying.asStateFlow()
    private var cameraCfaDialogIdentity: String? = null
    private var cameraCfaDialogLayout: String? = null
    private var requestedPreviewColorIdentity: String? = null
    private val previewColorReset = PreviewColorReset()
    private val cameraCfaChoices = java.util.concurrent.ConcurrentHashMap<String, Pair<SerCfaInterpretation, String>>()
    private val captureSettingsMutex = Mutex()
    private val primaryCaptureOwner = AtomicReference<Camera?>(null)
    private val mainPushSampling = AtomicBoolean(false)
    private val pendingCaptureChanges = java.util.concurrent.atomic.AtomicInteger()
    private val _scienceCaptureReady = MutableStateFlow(false)
    val scienceCaptureReady = _scienceCaptureReady.asStateFlow()
    private val _liveStackPixelFormat = MutableStateFlow<PixelFormat?>(null)
    val liveStackPixelFormat: StateFlow<PixelFormat?> = _liveStackPixelFormat.asStateFlow()
    private val guideModule = com.indigo.mobileobservatory.guide.GuideModule()
    private val previewPipeline = PreviewPipeline(viewModelScope, frameProcessor, targetFps = 30, nativePixels = true)
    private val guidePreviewPipeline = PreviewPipeline(viewModelScope, guideFrameProcessor, targetFps = 12)
    private val autoExposureController = AutoExposureController()
    private val fitsWriter = FITSWriter()
    // Invalidate before preflight opens the camera. A Compose side effect could
    // otherwise discard a fresh reference after the mount had already claimed it.
    private val mountModule = MountModule(application, viewModelScope) { invalidateMountDirections() }
    private fun invalidateMountDirections() = pointingRepository.invalidateCurrentDirections()
    internal val planetTracking = PlanetCaptureCoordinator(viewModelScope, mountModule, ::canMoveForPlanet)
    internal val planetTrackingUi: StateFlow<PlanetCaptureUi> =
        remoteMirror.override(planetTracking.ui) { remotePlanetCaptureUi(it) }
    val planetTrackingEnabled: Boolean
        get() = planetTrackingUi.value.mode != com.indigo.mobileobservatory.planet.PlanetTrackingMode.OFF
    private val planetFrameLock = Any()
    val mountMotionState: StateFlow<MountMotionState> =
        remoteMirror.override(mountModule.motionState) { remoteMountMotionState(it) }
    val precisionGotoProgress: StateFlow<PrecisionGotoProgress> =
        remoteMirror.override(mountModule.precisionGotoProgress, ::remotePrecisionGotoProgress)
    private val astapRunner: com.indigo.mobileobservatory.astrometry.ImagePlateSolver = AstapRunner(application)
    private val _virtualObservation = MutableStateFlow<com.indigo.mobileobservatory.simulation.VirtualObservatorySession?>(null)
    val virtualObservation = _virtualObservation.asStateFlow()
    private val _virtualObservationMessage = MutableStateFlow("")
    val virtualObservationMessage = _virtualObservationMessage.asStateFlow()
    private val _virtualObservationBusy = MutableStateFlow(false)
    val virtualObservationBusy = _virtualObservationBusy.asStateFlow()
    val remoteVirtualObservationActive: StateFlow<Boolean> =
        remoteClient.state.map { it.isRemoteActive && it.host.virtualObservation }.stateIn(
            viewModelScope, SharingStarted.Eagerly, false
        )
    val remoteVirtualObservationBusy: StateFlow<Boolean> =
        remoteClient.state.map { it.isRemoteActive && it.host.virtualObservationBusy }.stateIn(
            viewModelScope, SharingStarted.Eagerly, false
        )
    val remoteVirtualObservationMessage: StateFlow<String?> =
        remoteClient.state.map { if (it.isRemoteActive) it.host.virtualObservationMessage else null }.stateIn(
            viewModelScope, SharingStarted.Eagerly, null
        )
    private var virtualObservationJob: Job? = null
    private var virtualObservationStartToken = 0L

    fun startVirtualObservation() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StartVirtualObservation)
            return
        }
        if (_virtualObservationBusy.value || _virtualObservation.value != null ||
            virtualObservationJob?.isActive == true
        ) return
        val token = ++virtualObservationStartToken
        _virtualObservationMessage.value = ""
        _virtualObservationBusy.value = true
        virtualObservationJob = viewModelScope.launch {
            var session: com.indigo.mobileobservatory.simulation.VirtualObservatorySession? = null
            try {
                requireVirtualObservationStart(token)
                check(cameraManager.activeCamera == null && guideCameraManager.activeCamera == null &&
                    !mountModule.isConnected && !mountBusy.value &&
                    !accessoryManager.hasConnectedPhysicalAccessory()) { app.getString(R.string.virtual_disconnect_first) }
                session = withContext(Dispatchers.IO) { com.indigo.mobileobservatory.simulation.VirtualObservatorySession(app) }
                requireVirtualObservationStart(token)
                check(cameraManager.openVirtualCamera(session.primary)) { app.getString(R.string.virtual_disconnect_first) }
                requireVirtualObservationStart(token)
                check(guideCameraManager.openVirtualCamera(session.guide)) { app.getString(R.string.virtual_disconnect_first) }
                requireVirtualObservationStart(token)
                mountModule.connectVirtual(session.mount)
                requireVirtualObservationStart(token)
                accessoryManager.connectVirtualAccessories(
                    focuser = session.focuser,
                    filterWheel = session.filterWheel,
                    rotator = session.rotator,
                    cover = session.cover,
                    powerBox = session.powerBox
                )
                requireVirtualObservationStart(token)
                _virtualObservation.value = session
                _virtualObservationMessage.value = ""
            } catch (cancelled: CancellationException) {
                session?.let { created ->
                    if (_virtualObservation.value !== created) cleanupFailedVirtualObservation(created)
                }
                throw cancelled
            } catch (failure: Exception) {
                session?.let { created ->
                    if (_virtualObservation.value !== created) cleanupFailedVirtualObservation(created)
                }
                FileLogger.e("VirtualObservation", "Failed to connect virtual devices", failure)
                if (virtualObservationStartToken == token) {
                    _virtualObservationMessage.value =
                        if (failure.message == app.getString(R.string.virtual_disconnect_first))
                            app.getString(R.string.virtual_disconnect_first)
                        else app.getString(R.string.virtual_start_failed)
                }
            } finally {
                if (virtualObservationStartToken == token) {
                    _virtualObservationBusy.value = false
                    virtualObservationJob = null
                }
            }
        }
    }

    fun stopVirtualObservation() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StopVirtualObservation)
            return
        }
        virtualObservationStartToken++
        _virtualObservationMessage.value = ""
        virtualObservationJob?.takeIf { it.isActive }?.cancel()
        virtualObservationJob = null
        _virtualObservationBusy.value = false
        val session = _virtualObservation.value ?: return
        stopMountMotion()
        _virtualObservation.value = null
        if (cameraManager.activeCamera === session.primary) disconnectCamera()
        if (guideCameraManager.activeCamera === session.guide) disconnectGuideCamera()
        mountModule.disconnectMount()
        accessoryManager.disconnectVirtualAccessories()
        session.close()
    }

    private suspend fun requireVirtualObservationStart(token: Long) {
        if (virtualObservationStartToken != token) {
            throw CancellationException("Virtual observation start superseded")
        }
        currentCoroutineContext().ensureActive()
    }

    private fun cleanupFailedVirtualObservation(created: com.indigo.mobileobservatory.simulation.VirtualObservatorySession) {
        if (cameraManager.activeCamera === created.primary) disconnectCamera()
        if (guideCameraManager.activeCamera === created.guide) disconnectGuideCamera()
        if (mountModule.virtualObservatory === created.model) mountModule.disconnectMount()
        accessoryManager.disconnectVirtualAccessories()
        created.close()
    }

    fun setVirtualPoleError(eastDeg: Double, upDeg: Double) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetVirtualPoleError(eastDeg, upDeg))
            return
        }
        _virtualObservation.value?.model?.setPoleError(eastDeg, upDeg)
    }

    fun adjustVirtualPole(eastDeg: Double, upDeg: Double) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.AdjustVirtualPole(eastDeg, upDeg))
            return
        }
        _virtualObservation.value?.model?.adjustPole(eastDeg, upDeg)
    }

    fun setVirtualStarsVisible(visible: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetVirtualStarsVisible(visible))
            return
        }
        _virtualObservation.value?.model?.starsVisible = visible
    }

    fun queueVirtualFailedSolve() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.QueueVirtualFailedSolve)
            return
        }
        _virtualObservation.value?.model?.failedSolvesRemaining = 2
    }

    fun setVirtualDecBacklash(milliseconds: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetVirtualDecBacklash(milliseconds))
            return
        }
        _virtualObservation.value?.model?.decBacklashMs = milliseconds
    }

    private val virtualSequenceHardware = if (BuildConfig.EMULATOR_TEST) {
        VirtualSequenceHardware()
    } else {
        null
    }
    private val noVirtualSequenceStatus = MutableStateFlow<VirtualSequenceStatus?>(null)
    val virtualSequenceStatus: StateFlow<VirtualSequenceStatus?> =
        if (virtualSequenceHardware == null) noVirtualSequenceStatus.asStateFlow()
        else combine(virtualSequenceHardware.status, _virtualObservation) { status, session ->
            if (session != null) null else status
        }.stateIn(viewModelScope, SharingStarted.Eagerly, virtualSequenceHardware.status.value)
    val virtualSequenceHardwareSnapshot: SequenceHardwareSnapshot?
        get() = if (BuildConfig.EMULATOR_TEST && _virtualObservation.value == null) {
            VirtualSequenceHardware.SNAPSHOT
        } else {
            null
        }
    private val d50Manager = D50Manager(application)

    private val _previewBitmap = MutableStateFlow<Bitmap?>(null)
    val previewBitmap: StateFlow<Bitmap?> = _previewBitmap.asStateFlow()
    internal val hostPreviewFrame get() = previewPipeline.frame
    internal val hostPreviewEpoch get() = previewPipeline.frameEpoch
    internal val capturePreviewFrame: StateFlow<PreviewFrame?> =
        combine(previewPipeline.frame, remoteMirror.previewFrame, remoteClient.state) { local, remoteFrame, remote ->
            if (remote.isRemoteActive) remoteFrame else local
        }.stateIn(viewModelScope, SharingStarted.Eagerly, previewPipeline.frame.value)
    internal val canInspectPreviewPixels = capturePreviewFrame.map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), false)

    internal fun setNativePreviewRegion(width: Int, height: Int, region: Roi?, sampleStep: Int) {
        previewPipeline.nativeRequest = region?.let { NativePreviewRequest(width, height, it, sampleStep) }
    }
    val previewPerformance: StateFlow<PreviewPerformanceStats> = previewPipeline.performance

    val histogram: StateFlow<HistogramData?> = frameProcessor.histogram
    private val remoteFocusAssist = RemoteFocusAssist()
    internal val focusTrace: StateFlow<FocusTrace> =
        combine(remoteClient.state, previewPipeline.focusAssist.state, remoteFocusAssist.state) {
                remote, local, remoteTrace ->
            if (remote.isRemoteActive) remoteTrace else local
        }.stateIn(viewModelScope, SharingStarted.Eagerly, previewPipeline.focusAssist.state.value)

    private val _focusAssistEnabled = MutableStateFlow(false)
    private val _remoteFocusAssistEnabled = MutableStateFlow(false)
    val focusAssistEnabled: StateFlow<Boolean> =
        combine(remoteClient.state, _focusAssistEnabled, _remoteFocusAssistEnabled) {
                remote, local, remoteActive ->
            if (remote.isRemoteActive) remoteActive else local
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _lp750PreviewEnabled = MutableStateFlow(false)
    val lp750PreviewEnabled: StateFlow<Boolean> =
        remoteMirror.override(_lp750PreviewEnabled.asStateFlow()) { it.camera.lp750Enabled }

    // Filter wheel state (delegates to FilterWheelController)
    private val fwController get() = accessoryManager.filterWheelController
    val filterWheelConnected: StateFlow<Boolean> =
        remoteMirror.override(accessoryManager.filterWheelController.isConnected) {
            it.accessories.filterWheel.connected
        }
    val filterWheelInfo: StateFlow<FilterWheelInfo?> =
        remoteMirror.override(accessoryManager.filterWheelController.wheelInfo) {
            remoteFilterWheelInfo(it)
        }
    val filterWheelPosition: StateFlow<Int> =
        remoteMirror.override(accessoryManager.filterWheelController.currentPosition) {
            it.accessories.filterWheel.position
        }
    val filterWheelSlotNames: StateFlow<List<String>> =
        remoteMirror.override(accessoryManager.filterWheelController.slotNames) {
            it.accessories.filterWheel.slotNames
        }
    val filterWheelMoving: StateFlow<Boolean> =
        remoteMirror.override(accessoryManager.filterWheelController.isMoving) {
            it.accessories.filterWheel.moving
        }
    val filterWheelBidirectional: StateFlow<Boolean> =
        remoteMirror.override(accessoryManager.filterWheelController.bidirectional) {
            it.accessories.filterWheel.bidirectional
        }
    val accessoryDevices: StateFlow<List<AccessoryDeviceEntry>> = accessoryManager.devices
    val accessoryScanError: StateFlow<String?> = accessoryManager.scanError
    private val occupiedAccessoryIds: Flow<Set<Int>> = combine(
        accessoryManager.activeFilterWheelDeviceId,
        accessoryManager.activeFocuserDeviceId,
        accessoryManager.activeCoverDeviceId,
        accessoryManager.activeRotatorDeviceId,
        accessoryManager.activePowerBoxDeviceId
    ) { filterWheel, focuser, cover, rotator, powerBox ->
        setOfNotNull(filterWheel, focuser, cover, rotator, powerBox)
    }
    private val localAccessoryChoices: Flow<List<AccessoryDeviceChoice>> = combine(
        accessoryManager.devices,
        occupiedAccessoryIds
    ) { devices, occupied ->
        devices.filter { it.usbDevice.deviceId !in occupied }.map(::localAccessoryDeviceChoice)
    }
    val availableAccessoryDevices: StateFlow<List<AccessoryDeviceChoice>> =
        combine(localAccessoryChoices, remoteClient.state) { local, remote ->
            if (remote.isRemoteActive) remoteAccessoryChoices(remote) else local
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val activeFilterWheelDeviceId: StateFlow<Int?> = accessoryManager.activeFilterWheelDeviceId
    val activeFocuserDeviceId: StateFlow<Int?> = accessoryManager.activeFocuserDeviceId
    val activeCoverDeviceId: StateFlow<Int?> = accessoryManager.activeCoverDeviceId
    val activeRotatorDeviceId: StateFlow<Int?> = accessoryManager.activeRotatorDeviceId
    val activePowerBoxDeviceId: StateFlow<Int?> = accessoryManager.activePowerBoxDeviceId
    val powerBoxConnected: StateFlow<Boolean> =
        remoteMirror.override(accessoryManager.powerBoxController.isConnected) {
            it.accessories.powerBox.connected
        }
    val powerBoxCapabilities: StateFlow<com.indigo.mobileobservatory.accessories.power.GeminiPowerCapabilities?> =
        remoteMirror.override(accessoryManager.powerBoxController.capabilities) {
            remotePowerBoxCapabilities(it)
        }
    val powerBoxTelemetry: StateFlow<com.indigo.mobileobservatory.accessories.power.GeminiPowerTelemetry?> =
        remoteMirror.override(accessoryManager.powerBoxController.telemetry) {
            remotePowerBoxTelemetry(it)
        }
    private val _powerBoxInterfaceNames = MutableStateFlow<Map<String, String>>(emptyMap())
    val powerBoxInterfaceNames: StateFlow<Map<String, String>> =
        remoteMirror.override(_powerBoxInterfaceNames.asStateFlow()) {
            it.accessories.powerBox.interfaceNames
        }

    // EAF (Electric Auto Focuser) state
    private val eafCtrl get() = accessoryManager.focuserController
    private val sequenceFocusMove = SequenceFocuserMove(eafCtrl)
    val eafConnected: StateFlow<Boolean> =
        remoteMirror.override(accessoryManager.focuserController.isConnected) { it.focuser.connected }
    val eafInfo: StateFlow<EAFInfo?> =
        remoteMirror.override(accessoryManager.focuserController.eafInfo) { remoteFocuserInfo(it.focuser.info) }
    val eafPosition: StateFlow<Int> =
        remoteMirror.override(accessoryManager.focuserController.currentPosition) { it.focuser.position ?: 0 }
    val eafMoving: StateFlow<Boolean> =
        remoteMirror.override(accessoryManager.focuserController.isMoving) { it.focuser.moving }
    val eafTemperature: StateFlow<Float?> =
        remoteMirror.override(accessoryManager.focuserController.temperature) { it.focuser.temperatureC }
    val eafCommandFailed: StateFlow<Boolean> =
        remoteMirror.override(accessoryManager.focuserController.commandFailed) { false }

    val coverConnected: StateFlow<Boolean> =
        remoteMirror.override(accessoryManager.coverController.isConnected) {
            it.accessories.cover.connected
        }
    val coverState: StateFlow<com.indigo.mobileobservatory.accessories.cover.CoverState> =
        remoteMirror.override(accessoryManager.coverController.coverState) {
            remoteCoverState(it)
        }
    val calibratorState: StateFlow<com.indigo.mobileobservatory.accessories.cover.CalibratorState> =
        remoteMirror.override(accessoryManager.coverController.calibratorState) {
            remoteCalibratorState(it)
        }
    val calibratorBrightness: StateFlow<Int> =
        remoteMirror.override(accessoryManager.coverController.brightness) {
            it.accessories.cover.brightness
        }
    val calibratorMaxBrightness: StateFlow<Int> =
        remoteMirror.override(accessoryManager.coverController.maxBrightness) {
            it.accessories.cover.maxBrightness
        }
    val coverDeviceInfo: StateFlow<String?> =
        remoteMirror.override(accessoryManager.coverController.deviceInfo) {
            it.accessories.cover.deviceInfo
        }

    val rotatorConnected: StateFlow<Boolean> =
        remoteMirror.override(accessoryManager.rotatorController.isConnected) {
            it.accessories.rotator.connected
        }
    val rotatorAngle: StateFlow<Double> =
        remoteMirror.override(accessoryManager.rotatorController.angle) {
            it.accessories.rotator.angleDegrees
        }
    val rotatorPositionSteps: StateFlow<Int> =
        remoteMirror.override(accessoryManager.rotatorController.positionSteps) {
            it.accessories.rotator.positionSteps
        }
    val rotatorMoving: StateFlow<Boolean> =
        remoteMirror.override(accessoryManager.rotatorController.isMoving) {
            it.accessories.rotator.moving
        }
    val rotatorStepsPerDegree: StateFlow<Int> =
        remoteMirror.override(accessoryManager.rotatorController.stepsPerDegree) {
            it.accessories.rotator.stepsPerDegree
        }
    val rotatorStepsPerDegreeFromBoard =
        remoteMirror.override(accessoryManager.rotatorController.stepsPerDegreeFromBoard) {
            it.accessories.rotator.stepsPerDegreeFromBoard
        }
    val rotatorSupportsStepConfiguration =
        remoteMirror.override(accessoryManager.rotatorController.supportsStepConfiguration) {
            it.accessories.rotator.supportsStepConfiguration
        }
    val rotatorReversed = remoteMirror.override(accessoryManager.rotatorController.reversed) {
        it.accessories.rotator.reversed
    }
    val rotatorHold = remoteMirror.override(accessoryManager.rotatorController.hold) {
        it.accessories.rotator.hold
    }
    val rotatorSupportsHold = remoteMirror.override(accessoryManager.rotatorController.supportsHold) {
        it.accessories.rotator.supportsHold
    }
    val rotatorDeviceInfo = remoteMirror.override(accessoryManager.rotatorController.deviceInfo) {
        it.accessories.rotator.deviceInfo
    }

    // Cooling / TEC state (active for any CoolingCapable camera)
    private val _coolingInfo = MutableStateFlow<CoolingInfo?>(null)
    val coolingInfo: StateFlow<CoolingInfo?> =
        remoteMirror.override(_coolingInfo.asStateFlow()) { remoteCoolingInfo(it.camera.coolingInfo) }
    private val _coolerOn = MutableStateFlow(false)
    val coolerOn: StateFlow<Boolean> =
        remoteMirror.override(_coolerOn.asStateFlow()) { it.camera.coolerOn }
    private val _targetTempTenths = MutableStateFlow(0)
    val targetTempTenths: StateFlow<Int> =
        remoteMirror.override(_targetTempTenths.asStateFlow()) { it.camera.targetTempTenths ?: 0 }
    private val _sensorTempTenths = MutableStateFlow(0)
    val sensorTempTenths: StateFlow<Int> =
        remoteMirror.override(_sensorTempTenths.asStateFlow()) { status ->
            status.camera.sensorTempTenths
                ?: status.camera.sensorTemperatureC?.let { (it * 10.0).toInt() }
                ?: 0
        }
    private val _tecVoltageTenths = MutableStateFlow(0)
    val tecVoltageTenths: StateFlow<Int> = _tecVoltageTenths.asStateFlow()
    private val _coolingPowerPct = MutableStateFlow(0f)
    val coolingPowerPct: StateFlow<Float> =
        remoteMirror.override(_coolingPowerPct.asStateFlow()) { it.camera.coolingPowerPct ?: 0f }
    private val _tempHistory = MutableStateFlow<List<TempHistoryPoint>>(emptyList())
    val tempHistory: StateFlow<List<TempHistoryPoint>> = _tempHistory.asStateFlow()
    private val _rampStatus = MutableStateFlow("")
    val rampStatus: StateFlow<String> =
        remoteMirror.override(_rampStatus.asStateFlow()) { it.camera.rampStatus.orEmpty() }

    private val _heaterSupported = MutableStateFlow(false)
    val heaterSupported: StateFlow<Boolean> =
        remoteMirror.override(_heaterSupported.asStateFlow()) {
            it.accessories.environment.heaterSupported
        }
    private val _heaterLevel = MutableStateFlow(0)
    val heaterLevel: StateFlow<Int> =
        remoteMirror.override(_heaterLevel.asStateFlow()) {
            it.accessories.environment.heaterLevel
        }
    private val _heaterMaxLevel = MutableStateFlow(0)
    val heaterMaxLevel: StateFlow<Int> =
        remoteMirror.override(_heaterMaxLevel.asStateFlow()) {
            it.accessories.environment.heaterMaxLevel
        }
    private val _fanSupported = MutableStateFlow(false)
    val fanSupported: StateFlow<Boolean> =
        remoteMirror.override(_fanSupported.asStateFlow()) {
            it.accessories.environment.fanSupported
        }
    private val _fanLevel = MutableStateFlow(0)
    val fanLevel: StateFlow<Int> =
        remoteMirror.override(_fanLevel.asStateFlow()) {
            it.accessories.environment.fanLevel
        }
    private val _fanMaxLevel = MutableStateFlow(0)
    val fanMaxLevel: StateFlow<Int> =
        remoteMirror.override(_fanMaxLevel.asStateFlow()) {
            it.accessories.environment.fanMaxLevel
        }

    val connectionState: StateFlow<ConnectionState> =
        remoteMirror.override(cameraManager.connectionState) { remoteConnectionState(it) }
    val devices: StateFlow<List<DeviceEntry>> = cameraManager.devices
    val availableMainCameras: StateFlow<List<CameraDeviceChoice>> =
        combine(cameraManager.devices, remoteClient.state) { devices, remote ->
            if (remote.isRemoteActive) remoteMainCameraChoices(remote)
            else camerasAvailableToMain(devices).map(::localCameraDeviceChoice)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _exposureUs = MutableStateFlow(10_000f)
    val exposureUs: StateFlow<Float> =
        remoteMirror.override(_exposureUs.asStateFlow()) { it.camera.exposureUs }

    private val _gain = MutableStateFlow(0f)
    val gain: StateFlow<Float> =
        remoteMirror.override(_gain.asStateFlow()) { it.camera.gain }
    private val _gainCapability = MutableStateFlow<GainCapability?>(null)
    val gainCapability: StateFlow<GainCapability?> =
        remoteMirror.override(_gainCapability.asStateFlow()) { remoteGainCapability(it.camera.gainCapability) }
    private val _gainWriteInProgress = MutableStateFlow(false)
    val gainWriteInProgress: StateFlow<Boolean> =
        remoteMirror.override(_gainWriteInProgress.asStateFlow()) { false }

    private val _usbBandwidth = MutableStateFlow<Int?>(null)
    val usbBandwidth: StateFlow<Int?> =
        remoteMirror.override(_usbBandwidth.asStateFlow()) { remoteUsbBandwidth(it) }
    private val _usbBandwidthRange = MutableStateFlow<IntRange?>(null)
    val usbBandwidthRange: StateFlow<IntRange?> =
        remoteMirror.override(_usbBandwidthRange.asStateFlow()) { remoteUsbBandwidthRange(it) }

    private val _offset = MutableStateFlow<Float?>(null)
    val offset: StateFlow<Float?> =
        remoteMirror.override(_offset.asStateFlow()) { it.camera.offset }
    private val _offsetRange = MutableStateFlow<FloatRange?>(null)
    val offsetRange: StateFlow<FloatRange?> =
        remoteMirror.override(_offsetRange.asStateFlow()) { remote ->
            val min = remote.camera.offsetMin
            val max = remote.camera.offsetMax
            if (min != null && max != null) FloatRange(min, max, remote.camera.offset ?: min) else null
        }
    private val _offsetLabel = MutableStateFlow("Offset")
    val offsetLabel: StateFlow<String> =
        remoteMirror.overrideLocal(_offsetLabel.asStateFlow()) { remote, local ->
            if (remote.isRemoteActive) remote.camera.offsetLabel else local
        }
    private val _offsetStep = MutableStateFlow(1f)
    val offsetStep: StateFlow<Float> =
        remoteMirror.override(_offsetStep.asStateFlow()) { it.camera.offsetStep }

    private val _pixelFormat = MutableStateFlow(PixelFormat.MONO8)
    val pixelFormat: StateFlow<PixelFormat> =
        remoteMirror.override(_pixelFormat.asStateFlow()) { remotePixelFormat(it) }

    private val _supportedPixelFormats = MutableStateFlow<List<PixelFormat>>(listOf(PixelFormat.MONO8))
    val supportedPixelFormats: StateFlow<List<PixelFormat>> =
        remoteMirror.override(_supportedPixelFormats.asStateFlow()) { remoteSupportedPixelFormats(it) }

    private val _supportsHostRoi = MutableStateFlow(true)
    val supportsHostRoi: StateFlow<Boolean> =
        remoteMirror.override(_supportsHostRoi.asStateFlow()) { it.camera.supportsHostRoi }
    private val _supportsCameraOverscan = MutableStateFlow(false)
    val supportsCameraOverscan: StateFlow<Boolean> = _supportsCameraOverscan.asStateFlow()
    private val _recordsLiveViewAsScience = MutableStateFlow(true)
    val recordsLiveViewAsScience: StateFlow<Boolean> = _recordsLiveViewAsScience.asStateFlow()

    private val _readoutMode = MutableStateFlow(ReadoutMode.NORMAL)
    val readoutMode: StateFlow<ReadoutMode> =
        remoteMirror.override(_readoutMode.asStateFlow()) { remoteReadoutMode(it) }

    private val _supportedReadoutModes = MutableStateFlow<List<ReadoutMode>>(listOf(ReadoutMode.NORMAL))
    val supportedReadoutModes: StateFlow<List<ReadoutMode>> =
        remoteMirror.override(_supportedReadoutModes.asStateFlow()) { remoteSupportedReadoutModes(it) }

    private val _nativeReadoutModes = MutableStateFlow<List<CameraNativeReadoutMode>>(emptyList())
    val nativeReadoutModes: StateFlow<List<CameraNativeReadoutMode>> =
        remoteMirror.override(_nativeReadoutModes.asStateFlow()) { remoteNativeReadoutModes(it) }
    private val _nativeReadoutModeId = MutableStateFlow<String?>(null)
    val nativeReadoutModeId: StateFlow<String?> =
        remoteMirror.override(_nativeReadoutModeId.asStateFlow()) { it.camera.nativeReadoutModeId }

    private val _detectedBitDepth = MutableStateFlow(8)
    val detectedBitDepth: StateFlow<Int> = _detectedBitDepth.asStateFlow()

    private val _roi = MutableStateFlow(Roi(0, 0, 1920, 1200))
    val roi: StateFlow<Roi> =
        remoteMirror.override(_roi.asStateFlow()) { status ->
            status.camera.roi?.let { Roi(it.x, it.y, it.width, it.height) }
                ?: Roi(0, 0, status.camera.width.coerceAtLeast(1), status.camera.height.coerceAtLeast(1))
        }
    private val _roiApplying = MutableStateFlow(false)
    val roiApplying: StateFlow<Boolean> = _roiApplying.asStateFlow()
    private val _roiSyncRevision = MutableStateFlow(0)
    val roiSyncRevision: StateFlow<Int> = _roiSyncRevision.asStateFlow()
    private val roiApplyInFlight = AtomicBoolean(false)

    private val _binning = MutableStateFlow(1)
    val binning: StateFlow<Int> =
        remoteMirror.override(_binning.asStateFlow()) { it.camera.binning.coerceAtLeast(1) }
    private val _binningUsesHardware = MutableStateFlow(false)
    val binningUsesHardware: StateFlow<Boolean> = _binningUsesHardware.asStateFlow()
    private val _binningUsesSdk = MutableStateFlow(false)
    val binningUsesSdk: StateFlow<Boolean> = _binningUsesSdk.asStateFlow()
    private val _binningUsesSoftware = MutableStateFlow(false)
    val binningUsesSoftware: StateFlow<Boolean> = _binningUsesSoftware.asStateFlow()
    private val _imagingWidth = MutableStateFlow(1920)
    val imagingWidth: StateFlow<Int> =
        remoteMirror.override(_imagingWidth.asStateFlow()) { remoteImagingWidth(it) }
    private val _imagingHeight = MutableStateFlow(1200)
    val imagingHeight: StateFlow<Int> =
        remoteMirror.override(_imagingHeight.asStateFlow()) { remoteImagingHeight(it) }

    private val _autoStretch = MutableStateFlow(true)
    val autoStretch: StateFlow<Boolean> =
        remoteMirror.override(_autoStretch.asStateFlow()) { it.camera.autoStretch }

    private val _flipH = MutableStateFlow(false)
    val flipH: StateFlow<Boolean> = _flipH.asStateFlow()

    private val _flipV = MutableStateFlow(false)
    val flipV: StateFlow<Boolean> = _flipV.asStateFlow()

    private val _rotation = MutableStateFlow(0)
    val rotation: StateFlow<Int> = _rotation.asStateFlow()

    private val _longExposureEnabled = MutableStateFlow(false)
    val longExposureEnabled: StateFlow<Boolean> =
        remoteMirror.override(_longExposureEnabled.asStateFlow()) { it.camera.longExposureEnabled }

    private val _longExposureProgress = MutableStateFlow("")
    val longExposureProgress: StateFlow<String> = _longExposureProgress.asStateFlow()

    private val _exposureUiMinUs = MutableStateFlow(1f)
    val exposureUiMinUs: StateFlow<Float> =
        remoteMirror.override(_exposureUiMinUs.asStateFlow()) {
            it.camera.exposureUiMinUs ?: it.camera.exposureMinUs ?: 1f
        }

    private val _exposureUiMaxUs = MutableStateFlow(ExposureLimits.SHORT_MAX_US)
    val exposureUiMaxUs: StateFlow<Float> =
        remoteMirror.override(_exposureUiMaxUs.asStateFlow()) {
            it.camera.exposureUiMaxUs ?: it.camera.exposureMaxUs ?: 86_400_000_000f
        }
    val cameraExposureMinUs: StateFlow<Float> =
        combine(cameraManager.connectionState, remoteClient.state) { _, remote ->
            if (remote.isRemoteActive) {
                remote.camera.exposureMinUs ?: remote.camera.exposureUiMinUs ?: 1_000f
            } else {
                cameraManager.activeCamera?.exposureRange?.min ?: 1_000f
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, 1_000f)
    val cameraExposureMaxUs: StateFlow<Float> =
        combine(cameraManager.connectionState, remoteClient.state) { _, remote ->
            if (remote.isRemoteActive) {
                remote.camera.exposureMaxUs ?: remote.camera.exposureUiMaxUs ?: 30_000_000f
            } else {
                cameraManager.activeCamera?.hwExposureMaxUs ?: 30_000_000f
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, 30_000_000f)
    val cameraRoiSensorScale: StateFlow<Int> =
        combine(cameraManager.connectionState, remoteClient.state, _roi, _binning) { _, remote, _, _ ->
            if (remote.isRemoteActive) remote.camera.roiSensorScale.coerceAtLeast(1)
            else cameraManager.activeCamera?.roiSensorScale ?: 1
        }.stateIn(viewModelScope, SharingStarted.Eagerly, 1)

    private val _exposureCountdown = MutableStateFlow(0f)
    val exposureCountdown: StateFlow<Float> = _exposureCountdown.asStateFlow()

    private val _exposureProgressFraction = MutableStateFlow(0f)
    val exposureProgressFraction: StateFlow<Float> = _exposureProgressFraction.asStateFlow()

    @Volatile private var lastFrameArrivalMs = 0L
    private var exposureTimerJob: kotlinx.coroutines.Job? = null

    private val _autoExposureMode = MutableStateFlow(AutoExposureMode.OFF)
    val autoExposureMode: StateFlow<AutoExposureMode> =
        remoteMirror.override(_autoExposureMode.asStateFlow()) { remoteAutoExposureMode(it) }

    private val _fps = MutableStateFlow(0f)
    val fps: StateFlow<Float> =
        remoteMirror.override(_fps.asStateFlow()) { it.camera.fps }

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> =
        remoteMirror.override(_isRecording.asStateFlow()) { it.recording.active }

    private val _recordingFrameCount = MutableStateFlow(0)
    val recordingFrameCount: StateFlow<Int> =
        remoteMirror.override(_recordingFrameCount.asStateFlow()) { it.recording.frameCount }

    private val _recordingDurationMs = MutableStateFlow(0L)
    val recordingDurationMs: StateFlow<Long> =
        remoteMirror.override(_recordingDurationMs.asStateFlow()) { it.recording.durationMs }

    private val _recordingBytes = MutableStateFlow(0L)
    val recordingBytes: StateFlow<Long> =
        remoteMirror.override(_recordingBytes.asStateFlow()) { it.recording.bytes }

    private val _previewPaused = MutableStateFlow(false)
    val previewPaused: StateFlow<Boolean> =
        remoteMirror.override(_previewPaused.asStateFlow()) { it.camera.previewPaused }

    private val _statusMessage = MutableStateFlow("")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    init {
        cameraManager.onDeferredOpen = { index -> if (!remoteActive()) connectCamera(index) }
        guideCameraManager.onDeferredOpen = { index ->
            if (!remoteActive()) guideCameraManager.devices.value.firstOrNull { it.index == index }
                ?.let { connectGuideCameraBySn(it.serialNumber) }
        }
        viewModelScope.launch {
            remoteClient.commandFeedback.collect { feedback ->
                if (feedback != null && !feedback.success) _statusMessage.value = feedback.message
            }
        }
        viewModelScope.launch {
            remoteMirror.isActive.collect { active ->
                if (active) stopLocalTasksForRemote()
            }
        }
        viewModelScope.launch {
            remoteClient.previewFrame.collect { frame ->
                if (!_remoteFocusAssistEnabled.value || !remoteActive()) return@collect
                val current = frame ?: return@collect
                val selection = remoteFocusAssist.currentSelection() ?: return@collect
                val bitmap = current.bitmap
                val width = bitmap.width
                val height = bitmap.height
                if (width <= 0 || height <= 0) return@collect
                if (selection.sourceWidth != width || selection.sourceHeight != height) {
                    remoteFocusAssist.clear()
                    return@collect
                }
                val nowNanos = System.nanoTime()
                if (!remoteFocusAssist.isSampleDue(nowNanos)) return@collect
                val region = selection.region
                withContext(Dispatchers.Default) {
                    val pixels = IntArray(region.width * region.height)
                    bitmap.getPixels(pixels, 0, region.width, region.x, region.y, region.width, region.height)
                    remoteFocusAssist.measure(
                        pixels, selection, width, height, current.sequence, nowNanos
                    )
                }
            }
        }
    }

    /** Clears only the message that was presented, so an identical later event can show again. */
    internal fun consumeStatusMessage(shown: String) {
        if (_statusMessage.value == shown) _statusMessage.value = ""
    }

    /**
     * A short-lived notice shown once in the preview, e.g. the name of a saved
     * file. It is cleared on its own so the preview never keeps a stale caption.
     */
    private val _captureNotice = MutableStateFlow("")
    val captureNotice: StateFlow<String> = _captureNotice.asStateFlow()
    private var captureNoticeJob: Job? = null

    /**
     * The science frame behind the picture currently on screen. A still is written
     * from this frame, so a long exposure saves the exposure the user was looking
     * at instead of a later, unrelated frame. Large single exposures use a private
     * file so they do not consume another full-frame heap allocation during capture.
     * [displayedFrameLock] keeps source bytes and metadata consistent.
     */
    private val displayedFrameLock = Any()
    private var displayedFrameBuffer: ByteArray? = null
    private var displayedFrameFile: RandomAccessFile? = null
    private var displayedFrameWidth = 0
    private var displayedFrameHeight = 0
    private var displayedFrameFormat: PixelFormat? = null
    private var displayedFrameId = 0L
    private var displayedFrameTimestamp = 0L
    private var displayedFrameTraits: PixelTraits? = null
    private var displayedFrameExposureUs = 0f
    private var displayedFrameGain = 0f
    private var displayedFrameArrivalMs = 0L
    private var displayedFrameSoftwareBin = 1
    private var displayedFrameValid = false
    @Volatile private var displayedFrameCopyAtMs = 0L

    /** One frame with the exposure and gain that produced it. */
    private data class DisplayedScienceFrame(
        val frame: FrameData,
        val traits: PixelTraits?,
        val exposureUs: Float,
        val gain: Float,
        /** Wall-clock arrival, used to date the exposure in the FITS header. */
        val arrivalMs: Long
    )

    val guideConnectionState: StateFlow<ConnectionState> =
        remoteMirror.override(guideCameraManager.connectionState) { remoteGuideConnectionState(it) }
    val guideDevices: StateFlow<List<DeviceEntry>> = guideCameraManager.devices
    val availableGuideCameras: StateFlow<List<CameraDeviceChoice>> =
        combine(guideCameraManager.devices, remoteClient.state) { devices, remote ->
            if (remote.isRemoteActive) remoteGuideCameraChoices(remote)
            else camerasAvailableToGuide(devices).map(::localCameraDeviceChoice)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _guidePreviewBitmap = MutableStateFlow<Bitmap?>(null)
    val guidePreviewBitmap: StateFlow<Bitmap?> = _guidePreviewBitmap.asStateFlow()
    private val _guideExposing = MutableStateFlow(false)
    val guideExposing: StateFlow<Boolean> =
        remoteMirror.override(_guideExposing.asStateFlow()) { it.guide.exposing }
    private var guideAutoStartJob: Job? = null
    private val _guideAutoStarting = MutableStateFlow(false)
    val guideAutoStarting = _guideAutoStarting.asStateFlow()
    private val _guideProfile = MutableStateFlow<com.indigo.mobileobservatory.guide.GuideStarProfile?>(null)
    val guideProfile = _guideProfile.asStateFlow()
    private val _guideDisplayFrame = MutableStateFlow<com.indigo.mobileobservatory.guide.GuideDisplayFrame?>(null)
    internal val hostGuideFrame = _guideDisplayFrame.asStateFlow()
    @Volatile internal var hostGuideEpoch = 0L
        private set
    val guideDisplayFrame: StateFlow<com.indigo.mobileobservatory.guide.GuideDisplayFrame?> =
        combine(_guideDisplayFrame, remoteClient.state, remoteClient.guideFrame) { local, remote, frame ->
            if (remote.isRemoteActive) remoteGuideDisplayFrame(remote, frame) else local
        }.stateIn(viewModelScope, SharingStarted.Eagerly, _guideDisplayFrame.value)
    private val _guideCalibrationSteps = MutableStateFlow(12)
    val guideCalibrationSteps: StateFlow<Int> =
        remoteMirror.override(_guideCalibrationSteps.asStateFlow()) { it.guide.calibrationSteps }
    private val _guideCalibrationDistance = MutableStateFlow(25f)
    val guideCalibrationDistance: StateFlow<Float> =
        remoteMirror.override(_guideCalibrationDistance.asStateFlow()) { it.guide.calibrationDistancePx }
    private val _guideFocalLength = MutableStateFlow(0f)
    val guideFocalLength: StateFlow<Float> =
        remoteMirror.override(_guideFocalLength.asStateFlow()) { it.guide.focalLengthMm }
    private val _guideBacklashEnabled = MutableStateFlow(true)
    val guideBacklashEnabled: StateFlow<Boolean> =
        remoteMirror.override(_guideBacklashEnabled.asStateFlow()) { it.guide.backlashEnabled }
    private val guideDecBacklash = com.indigo.mobileobservatory.guide.GuideBacklashCompensation()
    private val _guideReadoutMode = MutableStateFlow(com.indigo.mobileobservatory.camera.ReadoutMode.NORMAL)
    val guideReadoutMode: StateFlow<com.indigo.mobileobservatory.camera.ReadoutMode> =
        remoteMirror.override(_guideReadoutMode.asStateFlow()) { remoteGuideReadoutMode(it) }
    private val _guideReadoutModes = MutableStateFlow<List<com.indigo.mobileobservatory.camera.ReadoutMode>>(emptyList())
    val guideReadoutModes: StateFlow<List<com.indigo.mobileobservatory.camera.ReadoutMode>> =
        remoteMirror.override(_guideReadoutModes.asStateFlow()) { remoteGuideReadoutModes(it) }
    private val _guideNativeReadoutModes = MutableStateFlow<List<com.indigo.mobileobservatory.camera.CameraNativeReadoutMode>>(emptyList())
    val guideNativeReadoutModes: StateFlow<List<com.indigo.mobileobservatory.camera.CameraNativeReadoutMode>> =
        remoteMirror.override(_guideNativeReadoutModes.asStateFlow()) { remoteGuideNativeReadoutModes(it) }
    private val _guideNativeReadoutId = MutableStateFlow("")
    val guideNativeReadoutId: StateFlow<String> =
        remoteMirror.override(_guideNativeReadoutId.asStateFlow()) { remoteGuideNativeReadoutId(it) }

    private val _guideExposureUs = MutableStateFlow(1_000_000f)
    val guideExposureUs: StateFlow<Float> =
        remoteMirror.overrideLocal(_guideExposureUs.asStateFlow()) { remote, local ->
            remote.guide.exposureUs ?: local
        }

    private val _guideGain = MutableStateFlow(0f)
    val guideGain: StateFlow<Float> =
        remoteMirror.overrideLocal(_guideGain.asStateFlow()) { remote, local ->
            remote.guide.gain ?: local
        }
    private val _guideGainCapability = MutableStateFlow<GainCapability?>(null)
    val guideGainCapability: StateFlow<GainCapability?> =
        remoteMirror.override(_guideGainCapability.asStateFlow()) {
            remoteGainCapability(it.guide.gainCapability)
        }
    private val _guideGainWriteInProgress = MutableStateFlow(false)
    val guideGainWriteInProgress: StateFlow<Boolean> =
        remoteMirror.override(_guideGainWriteInProgress.asStateFlow()) { false }

    private val _guideFrameSize = MutableStateFlow(0 to 0)
    val guideFrameSize: StateFlow<Pair<Int, Int>> = _guideFrameSize.asStateFlow()
    private val _guideStar = MutableStateFlow<GuideStar?>(null)
    val guideStar: StateFlow<GuideStar?> =
        remoteMirror.override(_guideStar.asStateFlow()) { remoteGuidePrimaryStar(it) }

    private val _guideStars = MutableStateFlow<List<GuideStar>>(emptyList())
    val guideStars: StateFlow<List<GuideStar>> =
        remoteMirror.override(_guideStars.asStateFlow()) { remoteGuideStars(it) }

    private val _guideReferenceStar = MutableStateFlow<GuideStar?>(null)
    val guideReferenceStar: StateFlow<GuideStar?> =
        remoteMirror.override(_guideReferenceStar.asStateFlow()) { remoteGuidePrimaryStar(it) }

    private val _guideReferenceStars = MutableStateFlow<List<GuideStar>>(emptyList())
    val guideReferenceStars: StateFlow<List<GuideStar>> =
        remoteMirror.override(_guideReferenceStars.asStateFlow()) { remote ->
            remoteGuideReferenceStars(remote).ifEmpty { listOfNotNull(remoteGuidePrimaryStar(remote)) }
        }

    private val _guideCorrection = MutableStateFlow<GuideCorrection?>(null)
    val guideCorrection: StateFlow<GuideCorrection?> = _guideCorrection.asStateFlow()

    private val _guideRunning = MutableStateFlow(false)
    val guideRunning: StateFlow<Boolean> =
        remoteMirror.override(_guideRunning.asStateFlow()) { it.guide.running }
    @Volatile private var guideStarLost = false
    private var guideDitherOffset = 0f to 0f // Guarded by guideOperationLock, in guide-camera pixels.
    private var pendingDitherSince: Long? = null // Guarded by guideOperationLock.

    private val _guideCalibrating = MutableStateFlow(false)
    val guideCalibrating: StateFlow<Boolean> =
        remoteMirror.override(_guideCalibrating.asStateFlow()) { it.guide.calibrating }

    private val _guideCalibrationState = MutableStateFlow(GuideCalibrationState.IDLE)
    val guideCalibrationState: StateFlow<GuideCalibrationState> =
        remoteMirror.override(_guideCalibrationState.asStateFlow()) { remoteGuideCalibrationState(it) }

    private val _guideCalibration = MutableStateFlow<GuideCalibration?>(null)
    val guideCalibration: StateFlow<GuideCalibration?> =
        remoteMirror.override(_guideCalibration.asStateFlow()) { remoteGuideCalibration(it) }

    private val _guideStatus = MutableStateFlow(app.getString(R.string.guide_camera_disconnected))
    val guideStatus: StateFlow<String> =
        remoteMirror.override(_guideStatus.asStateFlow()) { it.guide.status }

    private val _showGuideDevicePicker = MutableStateFlow(false)
    val showGuideDevicePicker: StateFlow<Boolean> = _showGuideDevicePicker.asStateFlow()

    private val _guideRaAggressiveness = MutableStateFlow(0.7f)
    val guideRaAggressiveness: StateFlow<Float> =
        remoteMirror.override(_guideRaAggressiveness.asStateFlow()) { it.guide.raAggressiveness }

    private val _guideDecAggressiveness = MutableStateFlow(1.0f)
    val guideDecAggressiveness: StateFlow<Float> =
        remoteMirror.override(_guideDecAggressiveness.asStateFlow()) { it.guide.decAggressiveness }

    private val _guideHistory = MutableStateFlow<List<GuideHistoryPoint>>(emptyList())
    val guideHistory: StateFlow<List<GuideHistoryPoint>> =
        remoteMirror.override(_guideHistory.asStateFlow()) { remoteGuideHistory(it) }

    private val _guideRaRmsPx = MutableStateFlow(0f)
    val guideRaRmsPx: StateFlow<Float> =
        remoteMirror.override(_guideRaRmsPx.asStateFlow()) { it.guide.raRmsPx }

    private val _guideDecRmsPx = MutableStateFlow(0f)
    val guideDecRmsPx: StateFlow<Float> =
        remoteMirror.override(_guideDecRmsPx.asStateFlow()) { it.guide.decRmsPx }

    private val _guideTotalRmsPx = MutableStateFlow(0f)
    val guideTotalRmsPx: StateFlow<Float> =
        remoteMirror.override(_guideTotalRmsPx.asStateFlow()) { it.guide.totalRmsPx }

    private val _guidePulseMsPerPx = MutableStateFlow(120f)
    val guidePulseMsPerPx: StateFlow<Float> = _guidePulseMsPerPx.asStateFlow()

    private val _guideMinMovePx = MutableStateFlow(0.2f)
    val guideMinMovePx: StateFlow<Float> =
        remoteMirror.override(_guideMinMovePx.asStateFlow()) { it.guide.minMovePx }
    private val _guideDecMinMovePx = MutableStateFlow(0.2f)
    val guideDecMinMovePx: StateFlow<Float> =
        remoteMirror.override(_guideDecMinMovePx.asStateFlow()) { it.guide.decMinMovePx }

    private val _guideAlgorithm = MutableStateFlow(GuideAlgorithm.HYSTERESIS)
    val guideAlgorithm: StateFlow<GuideAlgorithm> =
        remoteMirror.override(_guideAlgorithm.asStateFlow()) { remoteGuideAlgorithm(it, dec = false) }
    private val _guideDecAlgorithm = MutableStateFlow(GuideAlgorithm.RESIST_SWITCH)
    val guideDecAlgorithm: StateFlow<GuideAlgorithm> =
        remoteMirror.override(_guideDecAlgorithm.asStateFlow()) { remoteGuideAlgorithm(it, dec = true) }
    private val _guideFilterParameters = MutableStateFlow(com.indigo.mobileobservatory.guide.GuideFilterParameters())
    val guideFilterParameters: StateFlow<com.indigo.mobileobservatory.guide.GuideFilterParameters> =
        remoteMirror.override(_guideFilterParameters.asStateFlow()) {
            remoteGuideFilterParameters(it.guide.filterParameters)
        }
    private val _guideDecFilterParameters = MutableStateFlow(com.indigo.mobileobservatory.guide.GuideFilterParameters())
    val guideDecFilterParameters: StateFlow<com.indigo.mobileobservatory.guide.GuideFilterParameters> =
        remoteMirror.override(_guideDecFilterParameters.asStateFlow()) {
            remoteGuideFilterParameters(it.guide.decFilterParameters)
        }

    private val _guideMultiStarEnabled = MutableStateFlow(true)
    val guideMultiStarEnabled: StateFlow<Boolean> =
        remoteMirror.override(_guideMultiStarEnabled.asStateFlow()) { it.guide.multiStarEnabled }

    private val _guideCalibrationPulseMs = MutableStateFlow(1200)
    val guideCalibrationPulseMs: StateFlow<Int> =
        remoteMirror.override(_guideCalibrationPulseMs.asStateFlow()) { it.guide.calibrationPulseMs }

    private val _guideRateSidereal = MutableStateFlow(.5f)
    val guideRateSidereal: StateFlow<Float> =
        remoteMirror.override(_guideRateSidereal.asStateFlow()) { it.guide.rateSidereal }

    private val _guideReverseRa = MutableStateFlow(false)
    val guideReverseRa: StateFlow<Boolean> =
        remoteMirror.override(_guideReverseRa.asStateFlow()) { it.guide.reverseRa }

    private val _guideReverseDec = MutableStateFlow(false)
    val guideReverseDec: StateFlow<Boolean> =
        remoteMirror.override(_guideReverseDec.asStateFlow()) { it.guide.reverseDec }

    private val frameSnapshots = FrameSnapshotRequests<CameraCfaLayout.Snapshot>()
    private val cameraDefaultsMutex = Mutex()
    private val gainWriteMutex = Mutex()
    private val exposureWriteMutex = Mutex()
    private val guideGainWriteMutex = Mutex()
    private val guideOperationLock = Any()
    // Guide start ownership and settle evidence live under guideOperationLock. An already
    // guiding observer may be awaited by a sequence, never stopped by its failed admission.
    private var guideRunToken = Any()
    private var guideSettleSince: Long? = null
    private val auxiliaryCaptureOwned = java.util.concurrent.atomic.AtomicBoolean(false)
    private var auxiliaryOrSolarCamera: Camera? = null // Protected by guideOperationLock.
    private val auxiliaryCollector = AtomicReference<com.indigo.mobileobservatory.pointing.AuxiliaryFrameCollector?>(null)
    @Volatile private var auxiliaryCaptureJob: Job? = null
    private val guideAcquisition by lazy {
        com.indigo.mobileobservatory.guide.GuideAcquisition(guideGainWriteMutex,
            current = { guideCameraManager.activeCamera },
            start = { startGuidePreview(it) },
            retireFrames = { guidePreviewPipeline.stop(clearFrame = false); guideMeasurements.clear() },
            publish = { _guideExposing.value = it })
    }
    val guideExposureRequested: StateFlow<Boolean> by lazy {
        remoteMirror.override(guideAcquisition.requestedState) { it.guide.exposureRequested }
    }
    private val pendingGuideWrites = mutableListOf<Camera>()
    private val pendingPrimaryWrites = mutableListOf<Camera>() // Under guideOperationLock; one entry per queued write.
    private val pendingGuideSettings get() = pendingGuideWrites.size // Under guideOperationLock.
    private var lastGuideQualityLogMs = 0L
    private val _auxiliaryCaptureBusy = MutableStateFlow(false)
    val auxiliaryCaptureBusy = _auxiliaryCaptureBusy.asStateFlow()
    private val _guideCameraGeometry = MutableStateFlow<com.indigo.mobileobservatory.astro.ConnectedOpticsGeometry?>(null)
    val guideCameraGeometry: StateFlow<com.indigo.mobileobservatory.astro.ConnectedOpticsGeometry?> =
        remoteMirror.override(_guideCameraGeometry.asStateFlow(), ::remoteGuideGeometry)
    private val _guidePixelFormat = MutableStateFlow(PixelFormat.MONO8)
    val guidePixelFormat: StateFlow<PixelFormat> =
        remoteMirror.overrideLocal(_guidePixelFormat.asStateFlow()) { remote, local ->
            remote.guide.pixelFormat?.let { name ->
                PixelFormat.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            } ?: local
        }
    private val _guideSupportedPixelFormats = MutableStateFlow<List<PixelFormat>>(emptyList())
    val guideSupportedPixelFormats: StateFlow<List<PixelFormat>> =
        remoteMirror.override(_guideSupportedPixelFormats.asStateFlow()) { remote ->
            val parsed = remote.guide.supportedPixelFormats.mapNotNull { name ->
                PixelFormat.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            }.distinct()
            if (parsed.isNotEmpty()) parsed else listOfNotNull(
                remote.guide.pixelFormat?.let { name ->
                    PixelFormat.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                }
            )
        }
    private val _guideReferenceReady = MutableStateFlow(false)
    val guideReferenceReady = _guideReferenceReady.asStateFlow()
    private val auxiliaryMotionMonitor = AtomicReference<com.indigo.mobileobservatory.pointing.AuxiliaryOpticalMotion?>(null)
    private val _auxiliaryOpticalMotion = MutableStateFlow(com.indigo.mobileobservatory.pointing.AuxiliaryOpticalMotionState())
    val auxiliaryOpticalMotion = _auxiliaryOpticalMotion.asStateFlow()
    private val guideDeliveryLock = Any()
    private val guideDeliveryTimes = LinkedHashMap<Pair<Long?, Long>, Pair<Long, Long>>()
    private var guideDeliveryElapsedMs = 0L
    private var guideDeliveryGeneration: Long? = null
    private val guideMeasurements = com.indigo.mobileobservatory.guide.GuideMeasurements()
    // Only the serialized pulse runner touches this connection stamp. A late stop must
    // never address a different transport after a disconnect and immediate reconnect.
    private var guidePulseConnection: Long? = null
    private val guideTasks by lazy { com.indigo.mobileobservatory.guide.GuideTaskRunner(viewModelScope,
        { direction, durationMs ->
            check(!mountModule.stopUnconfirmed()) { app.getString(R.string.aux_center_stop_unknown) }
            val connection = mountModule.modelRevision.value.connection
            val virtual = guideCameraManager.activeCamera as? com.indigo.mobileobservatory.simulation.VirtualCamera
            check((virtual == null && mountModule.virtualObservatory == null) ||
                virtual != null && virtual.observatory === mountModule.virtualObservatory) { "Guide camera and mount simulation sessions do not match" }
            // The pulse estimator divides the requested travel by the configured sidereal
            // multiplier. The mount must turn at that same multiplier, or every step
            // travels a scaled distance and the calibration overshoots its target.
            mountModule.setGuideRate(com.indigo.mobileobservatory.mount.MountSlewRate
                .forGuideRateSidereal(_guideRateSidereal.value))
            currentCoroutineContext().ensureActive()
            if (centeringReserved || connection != mountModule.modelRevision.value.connection) {
                throw CancellationException("Guide pulse superseded")
            }
            check(!mountModule.stopUnconfirmed()) { app.getString(R.string.aux_center_stop_unknown) }
            guidePulseConnection = connection
            mountModule.startGuidePulse(direction, durationMs)
        },
        { direction ->
            val connection = guidePulseConnection
            guidePulseConnection = null
            if (connection != null && connection == mountModule.modelRevision.value.connection) {
                try { mountModule.stopGuidePulse(direction) }
                catch (failure: Exception) {
                    if (connection == mountModule.modelRevision.value.connection) {
                        mountModule.markStopUnconfirmed(connection)
                        stopGuideMotionSafely(connection)
                    }
                    throw IllegalStateException(app.getString(R.string.aux_center_stop_unknown), failure)
                }
            }
        }) }
    @Volatile private var pendingGuideConnect = false
    // Both device roles reserve the SDK before checking the other manager. A
    // permission request outlives openCamera(), so also check its USB reservation.
    private val cameraOpenMutex = Mutex()
    private var primaryOpening = false
    private var guideOpening = false
    private var guideClosing = false
    private var guideGeneration = 0L
    private var lastRaGuideOutputPx = 0f
    private var lastDecGuideOutputPx = 0f
    private var lastRaGuideErrorPx = 0f
    private var lastDecGuideErrorPx = 0f
    @Volatile private var serWriter: SERWriter? = null
    @Volatile private var pserWriter: PSERWriter? = null
    @Volatile private var mp4Writer: Mp4Writer? = null
    @Volatile private var fitsSequenceWriter: FitsSequenceWriter? = null
    @Volatile private var currentRecordingFile: File? = null
    @Volatile private var recordingCaptureKey: StackSessionKey? = null
    @Volatile private var recordingCaptureChanged = false
    @Volatile private var recordingCaptureTemperature: Double? = null
    private data class RawRecordingLayout(val width: Int, val height: Int, val format: PixelFormat, val traits: PixelTraits)
    @Volatile private var rawRecordingLayout: RawRecordingLayout? = null
    private val recordingEnqueueLock = Any()
    internal data class QueuedSample(
        val frame: FrameData, val readoutUtc: Instant?, val elapsedMs: Long, val recordingCrop: Roi? = null
    )
    private class RecordingAdmission(val window: PlanetRecordingWindow?, val startedMs: Long) {
        // An incompatible frame ends this writer once. Set under recordingEnqueueLock.
        @Volatile var layoutChanged = false
    }
    @Volatile private var recordingAdmission: RecordingAdmission? = null
    private val recordWriteQueue = LinkedBlockingQueue<QueuedSample>(RECORD_QUEUE_CAPACITY)
    private val recordBufferPool = ReusableByteArrayPool(RECORD_QUEUE_CAPACITY)
    private val recordDroppedFrames = AtomicLong(0)
    private val recordingLifecycleLock = Any()
    private var solarCaptureOwned = false // Protected by recordingLifecycleLock.
    @Volatile private var recordingWriteSession: RecordingWriteSession<QueuedSample>? = null
    @Volatile private var solarRecordingCadence: SolarFrameCadence? = null
    @Volatile private var recordingSaveToGallery = false
    private val _recordingFinalizing = MutableStateFlow(false)
    val recordingFinalizing: StateFlow<Boolean> =
        remoteMirror.override(_recordingFinalizing.asStateFlow()) { it.recording.finalizing }
    private val _stackRoiApplyState = MutableStateFlow(StackRoiApplyState())
    val stackRoiApplyState = _stackRoiApplyState.asStateFlow()

    private val _captureFormat = MutableStateFlow(CaptureFormat.FITS)
    val captureFormat: StateFlow<CaptureFormat> =
        remoteMirror.override(_captureFormat.asStateFlow()) { remote ->
            if (remote.capture.captureFormat.equals("FITS", ignoreCase = true)) CaptureFormat.FITS
            else CaptureFormat.JPG
        }
    private val dslrStillBusy = java.util.concurrent.atomic.AtomicBoolean(false)

    private val _recordFormat = MutableStateFlow(RecordFormat.SER)
    val recordFormat: StateFlow<RecordFormat> =
        remoteMirror.override(_recordFormat.asStateFlow()) { remoteRecordFormat(it) }

    private val _recordLimit = MutableStateFlow(RecordLimit(RecordLimitType.NONE, 0))
    val recordLimit: StateFlow<RecordLimit> =
        remoteMirror.override(_recordLimit.asStateFlow()) { remoteRecordLimit(it) }

    private val _captureSelection = MutableStateFlow(CaptureSelection())
    val captureSelection: StateFlow<CaptureSelection> =
        remoteMirror.override(_captureSelection.asStateFlow()) { remoteCaptureSelection(it) }

    private val _showDevicePicker = MutableStateFlow(false)
    val showDevicePicker: StateFlow<Boolean> = _showDevicePicker.asStateFlow()

    private val prefs = application.getSharedPreferences("mobile_observatory", Context.MODE_PRIVATE)
    init {
        _captureFormat.value = when (prefs.getString("capture_format", CaptureFormat.FITS.name)) {
            CaptureFormat.JPG.name -> CaptureFormat.JPG
            else -> CaptureFormat.FITS
        }
        _recordFormat.value = when (prefs.getString("record_format", RecordFormat.SER.name)) {
            RecordFormat.PSER.name -> RecordFormat.PSER
            RecordFormat.MP4.name -> RecordFormat.MP4
            RecordFormat.FITS.name -> RecordFormat.FITS
            else -> RecordFormat.SER
        }
    }
    val supportsVulkanPreview = application.packageManager.hasSystemFeature(
        android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0x00400000)
    private val _vulkanPreviewEnabled = MutableStateFlow(supportsVulkanPreview && prefs.getBoolean("vulkan_bayer_preview", false))
    val vulkanPreviewEnabled = _vulkanPreviewEnabled.asStateFlow()
    val vulkanPreviewStatus = frameProcessor.vulkanBayerStatus

    init { frameProcessor.vulkanBayerPreview = _vulkanPreviewEnabled.value }

    fun setVulkanPreview(enabled: Boolean) {
        if (remoteActive()) return
        val useGpu = enabled && supportsVulkanPreview
        if (useGpu == _vulkanPreviewEnabled.value) return
        frameProcessor.vulkanBayerPreview = useGpu
        _vulkanPreviewEnabled.value = useGpu
        prefs.edit().putBoolean("vulkan_bayer_preview", useGpu).apply()
    }

    // PHD2 toggles the star view between raw pixels and an interpolated display
    // (src/star_profile.cpp, ProfileWindow::OnLClick). The choice is a display
    // preference, so it survives restarts.
    private val _guideStarRawView = MutableStateFlow(prefs.getBoolean("guide_star_raw_view", false))
    val guideStarRawView: StateFlow<Boolean> = _guideStarRawView.asStateFlow()

    fun setGuideStarRawView(raw: Boolean) {
        _guideStarRawView.value = raw
        prefs.edit().putBoolean("guide_star_raw_view", raw).apply()
    }

    private val deviceSettings = DeviceSettingsRepository(application)
    private val _sequenceSettings = MutableStateFlow(deviceSettings.sequenceSettings())
    val sequenceSettings: StateFlow<SequenceSettings> = _sequenceSettings.asStateFlow()

    fun updateSequenceSettings(settings: SequenceSettings) {
        _sequenceSettings.value = settings
        deviceSettings.saveSequenceSettings(settings)
    }

    val mountConnectionState =
        remoteMirror.override(mountModule.mountConnectionState) { remoteMountConnectionState(it) }
    private val mountHostDraft = RemoteTextFieldDraft(maxLength = 255)
    private val mountPortDraft = RemoteTextFieldDraft(maxLength = 5, digitsOnly = true)
    private val synScanHostDraft = RemoteTextFieldDraft(maxLength = 255)
    private val synScanPortDraft = RemoteTextFieldDraft(maxLength = 5, digitsOnly = true)
    private val mountBaudRateDraft = RemoteTextFieldDraft(maxLength = 7, digitsOnly = true)
    val mountHost: StateFlow<String> = combine(
        mountModule.mountHost, remoteClient.state, mountHostDraft.text
    ) { local, remote, draft ->
        if (!remote.isRemoteActive) local else draft ?: remote.mount.host ?: local
    }.stateIn(viewModelScope, SharingStarted.Eagerly, mountModule.mountHost.value)
    val mountPort: StateFlow<String> = combine(
        mountModule.mountPort, remoteClient.state, mountPortDraft.text
    ) { local, remote, draft ->
        if (!remote.isRemoteActive) local else draft ?: remote.mount.port ?: local
    }.stateIn(viewModelScope, SharingStarted.Eagerly, mountModule.mountPort.value)
    val synScanHost: StateFlow<String> = combine(
        mountModule.synScanHost, remoteClient.state, synScanHostDraft.text
    ) { local, remote, draft ->
        if (!remote.isRemoteActive) local else draft ?: remote.mount.synScanHost ?: local
    }.stateIn(viewModelScope, SharingStarted.Eagerly, mountModule.synScanHost.value)
    val synScanPort: StateFlow<String> = combine(
        mountModule.synScanPort, remoteClient.state, synScanPortDraft.text
    ) { local, remote, draft ->
        if (!remote.isRemoteActive) local else draft ?: remote.mount.synScanPort ?: local
    }.stateIn(viewModelScope, SharingStarted.Eagerly, mountModule.synScanPort.value)
    val skyWatcherMountMode: StateFlow<SkyWatcherMountMode> =
        remoteMirror.overrideLocal(mountModule.skyWatcherMountMode) { remote, local ->
            remoteSkyWatcherMountMode(remote) ?: local
        }
    val mountTransport: StateFlow<MountTransportType> =
        remoteMirror.overrideLocal(mountModule.mountTransport) { remote, local ->
            remoteMountTransport(remote) ?: local
        }
    val mountUsbDevices: StateFlow<List<MountUsbDevice>> =
        remoteMirror.overrideLocal(mountModule.mountUsbDevices) { remote, local ->
            if (remote.mount.host != null) remoteMountUsbDevices(remote) else local
        }
    val mountUsbDeviceId: StateFlow<Int> =
        remoteMirror.overrideLocal(mountModule.mountUsbDeviceId) { remote, local ->
            remote.mount.usbDeviceId ?: local
        }
    val mountBaudRate: StateFlow<String> = combine(
        mountModule.mountBaudRate, remoteClient.state, mountBaudRateDraft.text
    ) { local, remote, draft ->
        if (!remote.isRemoteActive) local else draft ?: remote.mount.baudRate ?: local
    }.stateIn(viewModelScope, SharingStarted.Eagerly, mountModule.mountBaudRate.value)
    val mountBluetoothDevices: StateFlow<List<MountBluetoothDevice>> =
        remoteMirror.overrideLocal(mountModule.mountBluetoothDevices) { remote, local ->
            if (remote.mount.host != null) remoteMountBluetoothDevices(remote) else local
        }
    val mountBluetoothAddress: StateFlow<String> =
        remoteMirror.overrideLocal(mountModule.mountBluetoothAddress) { remote, local ->
            remote.mount.bluetoothAddress ?: local
        }
    val mountProtocol: StateFlow<MountProtocolType> =
        remoteMirror.overrideLocal(mountModule.mountProtocol) { remote, local ->
            remoteMountProtocol(remote) ?: local
        }
    val mountDetectedInfo =
        remoteMirror.override(mountModule.mountDetectedInfo) { remote ->
            remote.mount.detectedInfo ?: if (remote.mount.isConnected) "Host 赤道仪" else ""
        }
    val mountCoordinates =
        remoteMirror.override(mountModule.mountCoordinates) { remoteMountCoordinates(it) }
    val mountAccessMode: StateFlow<MountAccessMode> =
        remoteMirror.overrideLocal(mountModule.mountAccessMode) { remote, local ->
            remoteMountAccessMode(remote) ?: local
        }
    private val _mountStopSignal = MutableStateFlow(0L)
    val mountStopSignal = _mountStopSignal.asStateFlow()
    val mountPointingCapabilities =
        remoteMirror.override(mountModule.pointingCapabilities) { remoteMountCapabilities(it) }
    val planetTrackingMountAvailable: StateFlow<Boolean> =
        combine(remoteClient.state, mountMotionState, connectionState, mountPointingCapabilities) { remote, _, _, _ ->
            if (remote.isRemoteActive) remote.planetTracking.mountAvailable
            else planetTracking.mountAvailable
        }.stateIn(viewModelScope, SharingStarted.Eagerly, planetTracking.mountAvailable)
    val mountModelRevision =
        remoteMirror.override(mountModule.modelRevision) { remoteMountRevision(it) }
    val fieldMountSyncFields = mountModule.fieldSyncFields
    val mountAxisObservation = mountModule.axisObservation
    val mountSite =
        remoteMirror.override(mountModule.mountSite) { remoteMountSite(it) }
    val mountTime =
        remoteMirror.override(mountModule.mountTime) { remoteMountTime(it) }
    init {
        viewModelScope.launch {
            remoteClient.state.collect { remote ->
                if (!remote.isRemoteActive) {
                    mountHostDraft.clear()
                    mountPortDraft.clear()
                    synScanHostDraft.clear()
                    synScanPortDraft.clear()
                    mountBaudRateDraft.clear()
                } else {
                    mountHostDraft.reconcile(remote.mount.host)
                    mountPortDraft.reconcile(remote.mount.port)
                    synScanHostDraft.reconcile(remote.mount.synScanHost)
                    synScanPortDraft.reconcile(remote.mount.synScanPort)
                    mountBaudRateDraft.reconcile(remote.mount.baudRate)
                }
            }
        }
    }
    private val sequenceRuntimeLazy: Lazy<SequenceRuntime> = lazy {
        val files = getApplication<Application>()
        val realHardware = CameraSequenceHardware(this)
        val realWorld = object : SequenceWorld {
            override fun altitudeDeg(target: Pair<Double, Double>?): Double? = sequenceTargetAltitude(target)
            override fun azimuthDeg(target: Pair<Double, Double>?): Double? = sequenceTargetTopocentric(target)?.azimuthDeg
            override fun horizonAltitudeDeg(azimuthDeg: Double): Double? =
                horizonRepository.activeProfile.value?.points?.takeIf { it.isNotEmpty() }?.let {
                    com.indigo.mobileobservatory.horizon.HorizonDomainBridge.horizonAltitudeAt(it, azimuthDeg)
                }
            override fun altitudeRising(target: Pair<Double, Double>?): Boolean? {
                val now = Instant.now()
                val altitude = sequenceTargetAltitude(target, now) ?: return null
                return (sequenceTargetAltitude(target, now.plusSeconds(60)) ?: return null) > altitude
            }
            override fun minutesToMeridian(target: Pair<Double, Double>?): Double? = sequenceMinutesToMeridian(target)
            override fun temperatureC(): Double? = connectedCameraTemperatureC()
            override fun filterName(): String? = currentFilterName()
            override fun hfrFilterKey(): String? = currentHfrFilterKey()
            override fun observerLatitudeDeg(): Double? = mountSite.value?.latitudeDeg
            override fun observerLongitudeDeg(): Double? = mountSite.value?.longitudeDeg
            override fun sunAltitudeDeg(): Double? {
                val site = mountSite.value ?: return null
                return SequenceEphemeris.sunAltitudeDeg(
                    Instant.now(),
                    ObserverSite(site.latitudeDeg, site.longitudeDeg)
                )
            }
            override fun moonAltitudeDeg(): Double? {
                val site = mountSite.value ?: return null
                return SequenceEphemeris.moonAltitudeDeg(
                    Instant.now(),
                    ObserverSite(site.latitudeDeg, site.longitudeDeg)
                )
            }
            override fun moonIlluminationPct(): Double = SequenceEphemeris.moonIlluminationPct(Instant.now())
        }
        val effectiveHardware: SequenceHardware = virtualSequenceHardware?.let { fallback ->
            object : SequenceHardware {
                private fun current(): SequenceHardware = if (_virtualObservation.value != null) realHardware else fallback
                override suspend fun awaitExposureReady() = current().awaitExposureReady()
                override fun opticalSignature(): String? = current().opticalSignature()
                override fun opticalTrainSignature(): String? = current().opticalTrainSignature()
                override suspend fun takeExposure(seconds: Double, gain: Int, offset: Int, destDir: File, binning: Int, imageType: String): SessionFrame =
                    current().takeExposure(seconds, gain, offset, destDir, binning, imageType)
                override suspend fun switchFilter(name: String, fallbackPosition: Int?) = current().switchFilter(name, fallbackPosition)
                override suspend fun switchFilter(name: String) = current().switchFilter(name)
                override suspend fun cool(targetC: Double, durationMinutes: Double) = current().cool(targetC, durationMinutes)
                override suspend fun warm(durationMinutes: Double) = current().warm(durationMinutes)
                override suspend fun slew(raHours: Double, decDeg: Double) = current().slew(raHours, decDeg)
                override suspend fun center(raHours: Double, decDeg: Double) = current().center(raHours, decDeg)
                override suspend fun center(raHours: Double, decDeg: Double,
                    policy: com.indigo.mobileobservatory.sequence.SequenceCenterPolicy) = current().center(raHours, decDeg, policy)
                override suspend fun plateSolve(): Pair<Double, Double> = current().plateSolve()
                override suspend fun syncMount(raHours: Double, decDeg: Double) = current().syncMount(raHours, decDeg)
                override suspend fun guide(enabled: Boolean, forceCalibration: Boolean) = current().guide(enabled, forceCalibration)
                override suspend fun dither(radiusPx: Double) = current().dither(radiusPx)
                override suspend fun tracking(mode: Int) = current().tracking(mode)
                override suspend fun goHome() = current().goHome()
                override suspend fun cover(open: Boolean) = current().cover(open)
                override suspend fun dewHeater(on: Boolean) = current().dewHeater(on)
                override suspend fun usbLimit(value: Int) = current().usbLimit(value)
                override suspend fun flatLight(on: Boolean) = current().flatLight(on)
                override suspend fun flatBrightness(value: Int) = current().flatBrightness(value)
                override suspend fun moveFocuser(position: Int) = current().moveFocuser(position)
                override suspend fun rotateTo(angleDeg: Double) = current().rotateTo(angleDeg)
                override fun isRotatorConnected(): Boolean = current().isRotatorConnected()
                override suspend fun autofocus(destDir: File): AutofocusRun = current().autofocus(destDir)
                override suspend fun waitUntil(epochMillis: Long) = current().waitUntil(epochMillis)
                override fun guidingLocked(): Boolean = current().guidingLocked()
                override fun guidingActive(): Boolean = current().guidingActive()
                override fun raHours(): Double? = current().raHours()
                override fun decDeg(): Double? = current().decDeg()
                override fun focuserPosition(): Int = current().focuserPosition()
            }
        } ?: realHardware
        val effectiveWorld: SequenceWorld = virtualSequenceHardware?.let { fallback ->
            object : SequenceWorld {
                private fun current(): SequenceWorld = if (_virtualObservation.value != null) realWorld else fallback
                override fun nowMillis(): Long = current().nowMillis()
                override fun altitudeDeg(): Double? = current().altitudeDeg()
                override fun altitudeDeg(target: Pair<Double, Double>?): Double? = current().altitudeDeg(target)
                override fun azimuthDeg(): Double? = current().azimuthDeg()
                override fun azimuthDeg(target: Pair<Double, Double>?): Double? = current().azimuthDeg(target)
                override fun horizonAltitudeDeg(azimuthDeg: Double): Double? = current().horizonAltitudeDeg(azimuthDeg)
                override fun altitudeRising(): Boolean? = current().altitudeRising()
                override fun altitudeRising(target: Pair<Double, Double>?): Boolean? = current().altitudeRising(target)
                override fun minutesToMeridian(): Double? = current().minutesToMeridian()
                override fun minutesToMeridian(target: Pair<Double, Double>?): Double? = current().minutesToMeridian(target)
                override fun temperatureC(): Double? = current().temperatureC()
                override fun filterName(): String? = current().filterName()
                override fun hfrFilterKey(): String? = current().hfrFilterKey()
                override fun sunAltitudeDeg(): Double? = current().sunAltitudeDeg()
                override fun moonAltitudeDeg(): Double? = current().moonAltitudeDeg()
                override fun moonIlluminationPct(): Double? = current().moonIlluminationPct()
                override fun observerLatitudeDeg(): Double? = current().observerLatitudeDeg()
                override fun observerLongitudeDeg(): Double? = current().observerLongitudeDeg()
            }
        } ?: realWorld
        val runtime = SequenceRuntime(
            templatesDir = com.indigo.mobileobservatory.sequence.SavedSequences.directory(files.filesDir),
            sessionsDir = File(files.getExternalFilesDir("captures"), "Sequences"),
            scope = viewModelScope,
            hardware = effectiveHardware,
            runLifetime = { work ->
                check(!centeringReserved) { app.getString(R.string.field_mount_equipment_busy) }
                val useRealLifetime = virtualSequenceHardware == null || _virtualObservation.value != null
                if (SequenceFeature.ENABLED && useRealLifetime && sequenceRuntime.runRequiresEquipment()) {
                    SequenceCaptureService.protect(files, sequenceRuntime.state, sequenceRuntime::stop, work)
                } else work()
            },
            world = effectiveWorld
        )
        val remoteSession = RemoteSequenceSessionImpl(remoteClient, viewModelScope)
        viewModelScope.launch {
            var attached = false
            remoteClient.state.collect { remote ->
                val active = remote.isRemoteActive
                if (active != attached) {
                    attached = active
                    runtime.attachRemote(if (active) remoteSession else null)
                }
                remoteSession.syncSnapshotIfNeeded(runtime, remote)
            }
        }
        runtime
    }
    val sequenceRuntime: SequenceRuntime by sequenceRuntimeLazy
    internal fun initializedSequenceRuntime() = if (SequenceFeature.ENABLED && sequenceRuntimeLazy.isInitialized())
        sequenceRuntime else null
    private val _sequenceSkyPick = MutableStateFlow<SequenceSkyTarget?>(null)
    val sequenceRunState: StateFlow<SequenceRunState> by lazy {
        remoteMirror.override(sequenceRuntime.state) { remoteSequenceRunState(it) }
    }
    val sequenceRequiresSkip: StateFlow<Boolean> = remoteClient.state
        .map { it.sequence.requiresSkip }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val remoteSequenceDraft: StateFlow<SimpleSequenceDraft> by lazy {
        remoteMirror.override(sequenceRuntime.draft) { remoteSimpleSequenceDraft(it) }
    }
    val liveStackState: StateFlow<LiveStackState> =
        remoteMirror.override(stacking.live.state) { remoteLiveStackState(it) }
    val stackLiveTarget: StateFlow<StackTarget> =
        remoteMirror.override(stacking.liveTarget) { remoteStackTarget(it) }
    val sequenceSkyPick: StateFlow<SequenceSkyTarget?> = _sequenceSkyPick.asStateFlow()
    private val _sequenceMosaicPlan = MutableStateFlow<SequenceMosaicPlan?>(null)
    val sequenceMosaicPlan: StateFlow<SequenceMosaicPlan?> = _sequenceMosaicPlan.asStateFlow()
    private val _lastPlateSolvePositionAngleDeg = MutableStateFlow(
        prefs.getFloat("last_plate_solve_position_angle_deg", Float.NaN)
            .takeIf { it.isFinite() }
            ?.toDouble()
    )
    val lastPlateSolvePositionAngleDeg: StateFlow<Double?> =
        _lastPlateSolvePositionAngleDeg.asStateFlow()
    private val _lastPlateSolveSummary = MutableStateFlow<IrisPlateSolveSnapshot?>(null)
    internal val lastPlateSolveSummary: StateFlow<IrisPlateSolveSnapshot?> =
        _lastPlateSolveSummary.asStateFlow()

    val pointingRepository = com.indigo.mobileobservatory.pointing.PointingRepository(app)
    // HFR continuity depends on the camera train, not on grid/constellation visibility.
    private val qualityOpticsRevision = AtomicLong()
    private val wheelMotionRevision = AtomicLong()
    private val wheelSampleLock = Any()
    private var sampledWheel: Triple<Boolean, Int, Boolean>? = null

    // Read the actual controller synchronously. A delayed combine emission for an
    // earlier wheel step must never invalidate the next exposure or restart its SDK.
    private fun observeWheel(): Boolean = synchronized(wheelSampleLock) {
        val wheel = fwController
        val snapshot = Triple(wheel.isMoving.value, wheel.currentPosition.value, wheel.isConnected.value)
        if (sampledWheel == snapshot) return@synchronized false
        sampledWheel = snapshot
        wheelMotionRevision.incrementAndGet()
        true
    }

    internal fun wheelSettledForExposure() {
        observeWheel()
    }

    private val rotatorPointingGuard = com.indigo.mobileobservatory.pointing.RotatorPointingGuard {
        qualityOpticsRevision.incrementAndGet()
        // The primary camera's eccentricity is not measured; do not assume rotation preserves
        // either its optical axis or roll. Other optical paths and their hand-eye fits remain valid.
        val hadPrimaryCalibration = pointingRepository.relationships.value.any {
            it.valid && (it.source.opticalPathId == "primary" || it.target.opticalPathId == "primary")
        }
        pointingRepository.invalidateOpticalPath("primary", "rotator_changed")
        _lastPlateSolvePositionAngleDeg.value = null
        _lastPlateSolveSummary.value = null
        prefs.edit().remove("last_plate_solve_position_angle_deg").apply()
        if (hadPrimaryCalibration) _statusMessage.value = app.getString(R.string.wfp_rotator_changed)
    }
    private val _pointingOpticsRevision = MutableStateFlow(0L)
    val pointingOpticsRevision = _pointingOpticsRevision.asStateFlow()
    private val pointingOpticsPreferenceListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && (key.startsWith("star_map_") || key == "plate_focal_length_mm" || key in setOf(
                com.indigo.mobileobservatory.astro.UserOpticsCatalog.TELESCOPES_KEY,
                com.indigo.mobileobservatory.astro.UserOpticsCatalog.EYEPIECES_KEY,
                com.indigo.mobileobservatory.astro.UserOpticsCatalog.CAMERAS_KEY))) {
            if (key == "plate_focal_length_mm" || key == "star_map_telescope_id" ||
                key == "star_map_custom_scope_fl" || key == "star_map_sensor_id" ||
                key.startsWith("star_map_custom_sensor_") ||
                key == com.indigo.mobileobservatory.astro.StarMapOpticsPrefs.focalOverrideKey(OpticsTrainId.PRIMARY) ||
                key == com.indigo.mobileobservatory.astro.UserOpticsCatalog.TELESCOPES_KEY ||
                key == com.indigo.mobileobservatory.astro.UserOpticsCatalog.CAMERAS_KEY
            ) qualityOpticsRevision.incrementAndGet()
            _pointingOpticsRevision.value = _pointingOpticsRevision.value + 1
        }
    }

    fun pointingOpticsConfiguration(): com.indigo.mobileobservatory.astro.PointingOpticsConfiguration {
        val camera = cameraManager.activeCamera
        val info = camera?.cameraInfo
        val primary = if (camera != null && info?.pixelSizeUm != null) com.indigo.mobileobservatory.astro.ConnectedOpticsGeometry.fromSensorRoi(
            info.pixelSizeUm, info.sensorWidth, info.sensorHeight, camera.currentRoi, camera.roiSensorScale,
            CameraReferenceIdentity.of(camera), info.opticalCenterX, info.opticalCenterY) else null
        return com.indigo.mobileobservatory.astro.PointingOpticsConfiguration.load(
            com.indigo.mobileobservatory.astro.AndroidOpticsPrefs(prefs), primary, guideCameraGeometry.value,
            app.getString(R.string.connected_camera_sensor))
    }

    fun primaryReferenceCameraId(): String? = cameraManager.activeCamera?.let(com.indigo.mobileobservatory.camera.CameraReferenceIdentity::of)

    internal fun requireMainPushAvailable(expectedId: String?, allowOwnedMountMotion: Boolean = false) {
        check(expectedId != null && primaryReferenceCameraId() == expectedId) { app.getString(R.string.sse_main_camera_needed) }
        check((allowOwnedMountMotion || !mountModule.motionState.value.isActive) && !_recordingFinalizing.value && !_isRecording.value &&
            (stacking.live.state.value.phase == LiveStackPhase.EMPTY || stacking.live.state.value.phase == LiveStackPhase.CLOSED) &&
            !stacking.calibration.state.value.busy && !planetTracking.enabled && !_focusAssistEnabled.value &&
            solarRecordingCadence == null && !(SequenceFeature.ENABLED && sequenceRuntime.running()) &&
            !synchronized(guideOperationLock) { guideUsesPhysicalCamera(cameraManager.activeCamera) ||
                isGuideCamera(cameraManager.activeCamera, auxiliaryOrSolarCamera) }) {
            app.getString(R.string.sse_main_camera_busy)
        }
        val optics = pointingOpticsConfiguration()
        check(optics.primary.mode == com.indigo.mobileobservatory.astro.FovInstrumentMode.SENSOR &&
            optics.primaryReferenceFocalLengthMm() != null) { app.getString(R.string.sse_main_optics_needed) }
    }

    internal fun hasMainPushIndex() = d50Manager.status().installed

    /** UI may cache the index check for its foreground lifetime. Acquisition always rechecks. */
    internal fun mainPushReferenceBlocker(databaseInstalled: Boolean? = null): String? = try {
        synchronized(recordingLifecycleLock) {
            requireMainPushAvailable(primaryReferenceCameraId())
            if (!mainPushSampling.get()) requirePointingReferenceReady(databaseInstalled = databaseInstalled)
        }
        null
    } catch (failure: IllegalStateException) {
        failure.message ?: app.getString(R.string.sse_main_camera_busy)
    }
    fun auxiliaryReferenceCameraId(): String? = guideCameraManager.activeCamera?.let(com.indigo.mobileobservatory.camera.CameraReferenceIdentity::of)

    fun rememberSequenceSkyTarget(
        name: String,
        raHours: Double,
        decDeg: Double,
        positionAngleDeg: Double = 0.0
    ) {
        _sequenceSkyPick.value = SequenceSkyTarget(name, raHours, decDeg, positionAngleDeg)
    }

    fun addSequenceSkyTarget(
        name: String,
        raHours: Double,
        decDeg: Double,
        positionAngleDeg: Double = 0.0,
        destination: SequenceEditorMode = sequenceRuntime.mode.value
    ) {
        rememberSequenceSkyTarget(name, raHours, decDeg, positionAngleDeg)
        sequenceRuntime.addTarget(name, raHours, decDeg, positionAngleDeg, destination)
    }

    fun listSequenceTargets(): List<Pair<String, String>> = sequenceRuntime.listSequenceTargets()

    fun replaceSequenceSkyTarget(
        targetId: String,
        name: String,
        raHours: Double,
        decDeg: Double,
        positionAngleDeg: Double = 0.0
    ): Boolean {
        rememberSequenceSkyTarget(name, raHours, decDeg, positionAngleDeg)
        return sequenceRuntime.replaceTarget(targetId, name, raHours, decDeg, positionAngleDeg)
    }

    fun addSequenceMosaic(
        plan: SequenceMosaicPlan,
        destination: SequenceEditorMode
    ) {
        _sequenceMosaicPlan.value = plan
        rememberSequenceSkyTarget(
            plan.name,
            plan.centerRaHours,
            plan.centerDecDeg,
            plan.positionAngleDeg
        )
        sequenceRuntime.addMosaic(plan, destination)
    }

    fun recordPlateSolveResult(result: PlateSolveResult) {
        val successful = result.success
        val normalizedRotation = result.rotationDeg
            ?.takeIf { successful && it.isFinite() }
            ?.let { ((it % 360.0) + 360.0) % 360.0 }
        _lastPlateSolveSummary.value = IrisPlateSolveSnapshot(
            success = successful,
            raDeg = result.raDeg?.takeIf { successful && it.isFinite() },
            decDeg = result.decDeg?.takeIf { successful && it.isFinite() },
            rotationDeg = normalizedRotation,
            fovWidthDeg = result.fovWidthDeg?.takeIf { successful && it.isFinite() },
            fovHeightDeg = result.fovHeightDeg?.takeIf { successful && it.isFinite() },
            pixelScaleArcsec = result.arcsecPerPixel?.takeIf { successful && it.isFinite() },
            matchedStars = result.matchedStars.takeIf { successful && it > 0 },
            rmsResidualDeg = result.rmsResidualDeg?.takeIf { successful && it.isFinite() },
            confidence = result.confidence?.takeIf { successful && it.isFinite() && it in 0.0..1.0 },
        )
        val normalized = normalizedRotation ?: return
        _lastPlateSolvePositionAngleDeg.value = normalized
        prefs.edit().putFloat("last_plate_solve_position_angle_deg", normalized.toFloat()).apply()
    }

    val mountBusy =
        remoteMirror.override(mountModule.mountBusy) { it.mount.busy }
    val mountSupportsSync: Boolean
        get() = if (remoteMirror.active()) {
            remoteMirror.latest().mount.capabilities?.sync == true
        } else mountModule.supportsSync
    val mountSupportsTimeSync: Boolean
        get() = if (remoteMirror.active()) {
            remoteMirror.latest().mount.capabilities?.writeTime == true
        } else mountModule.supportsTimeSync
    val mountConnectionMessage =
        remoteMirror.override(mountModule.mountConnectionMessage) { it.mount.connectionMessage }
    val mountMoveStatus =
        remoteMirror.override(mountModule.mountMoveStatus) { it.mount.moveStatus.ifBlank { it.mount.motionLabel } }
    val mountSlewRate =
        remoteMirror.override(mountModule.mountSlewRate) { remoteMountSlewRate(it) }
    val mountTrackingEnabled =
        remoteMirror.override(mountModule.mountTrackingEnabled) { it.mount.trackingEnabled }
    val mountTrackingRate =
        remoteMirror.override(mountModule.mountTrackingRate) { remoteMountTrackingRate(it) }
    private var frameCount = 0L
    private var fpsTimestamp = System.nanoTime()
    private var autoExpFrameSkip = 0
    fun canEditCaptureSelection(
        recording: Boolean = isRecording.value || recordingFinalizing.value,
        live: LiveStackPhase = stacking.live.state.value.phase,
        sequencing: Boolean = SequenceFeature.ENABLED && sequenceRuntime.running()
    ) = !recording && (live == LiveStackPhase.EMPTY || live == LiveStackPhase.CLOSED) && !sequencing

    fun setTargetName(name: String) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetTargetName(name.trim().takeIf(String::isNotBlank)))
            return
        }
        if (canEditCaptureSelection()) _captureSelection.update { it.withTarget(name) }
    }

    fun setCaptureFrameType(calibration: CalibrationType?) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetCalibrationType(calibration?.name))
            return
        }
        if (canEditCaptureSelection()) _captureSelection.update { it.copy(calibration = calibration) }
    }

    fun toggleCaptureFormat() {
        if (remoteActive()) {
            val current = remoteMirror.latest().capture.captureFormat
            remoteSubmit(RemoteCommand.SetCaptureFormat(
                if (current.equals("FITS", ignoreCase = true)) "JPG" else "FITS"
            ))
            return
        }
        val next = when (_captureFormat.value) {
            CaptureFormat.FITS -> CaptureFormat.JPG
            CaptureFormat.JPG -> CaptureFormat.FITS
        }
        _captureFormat.value = next
        prefs.edit().putString("capture_format", next.name).apply()
    }

    fun setCaptureFormat(label: String) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetCaptureFormat(
                if (label.equals("FITS", ignoreCase = true)) "FITS" else "JPG"
            ))
            return
        }
        val next = when (label) {
            "FITS" -> CaptureFormat.FITS
            else -> CaptureFormat.JPG
        }
        _captureFormat.value = next
        prefs.edit().putString("capture_format", next.name).apply()
    }

    fun setRecordFormat(label: String) {
        selectRecordFormat(when (label) {
            "PSER" -> RecordFormat.PSER
            "MP4" -> RecordFormat.MP4
            "FITS" -> RecordFormat.FITS
            else -> RecordFormat.SER
        })
    }

    fun toggleRecordFormat() {
        selectRecordFormat(when (recordFormat.value) {
            RecordFormat.SER -> RecordFormat.PSER
            RecordFormat.PSER -> RecordFormat.MP4
            RecordFormat.MP4 -> RecordFormat.FITS
            RecordFormat.FITS -> RecordFormat.SER
        })
    }

    private fun selectRecordFormat(format: RecordFormat): Unit {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetRecordFormat(format.name))
            return
        }
        synchronized(recordingLifecycleLock) {
        val previous = _recordFormat.value
        if (format == previous || _isRecording.value || recordingWriteSession != null ||
            primaryCaptureOwner.get() != null || frameSnapshots.currentState != null) return@synchronized
        val cam = cameraManager.activeCamera
        if (cam is QhyCamera && cam.supportsSingleExposure &&
            (previous == RecordFormat.FITS) != (format == RecordFormat.FITS) &&
            stacking.live.state.value.phase != LiveStackPhase.RUNNING) {
            changeCaptureSettings(cam) {
                _recordFormat.value = format
                prefs.edit().putString("record_format", format.name).apply()
            }
        } else {
            _recordFormat.value = format
            prefs.edit().putString("record_format", format.name).apply()
        }
        }
    }

    fun setRecordLimit(limit: RecordLimit) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetRecordLimit(limit.type.name, limit.value))
            return
        }
        _recordLimit.value = limit
        updateLiveStackCaptureLimit(limit)
    }

    fun setLiveStackTarget(target: StackTarget, resetConfirmed: Boolean = false): Boolean {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetLiveStackTarget(target.name, resetConfirmed))
            return true
        }
        val changed = stacking.setTarget(StackMode.LIVE, target, resetConfirmed)
        if (changed) updateLiveStackCaptureLimit(_recordLimit.value)
        return changed
    }

    private val _showPlayer = MutableStateFlow(false)
    val showPlayer: StateFlow<Boolean> = _showPlayer.asStateFlow()

    fun openPlayer() {
        _showPlayer.value = true
    }

    fun closePlayer() {
        _showPlayer.value = false
    }

    /** A file remains unavailable until the recording queue and writer have closed. */
    fun getActiveRecordingFile(): File? = currentRecordingFile

    internal val completedSequences by lazy {
        com.indigo.mobileobservatory.sequence.CompletedSequenceIndex(getCapturesDir(), ::initializedSequenceRuntime) {
            listOfNotNull(getActiveSequenceSessionDirectory())
        }
    }

    private val coldSequenceDirectory by lazy {
        com.indigo.mobileobservatory.sequence.recoverableSequenceDirectory(File(getCapturesDir(), "Sequences"))
    }

    fun getActiveSequenceSessionDirectory(): File? {
        val runtime = initializedSequenceRuntime()
        if (runtime != null) return runtime.activeSessionDirectory()
        return coldSequenceDirectory
    }

    fun openPlanetaryStack(file: File) {
        if (file.absoluteFile == currentRecordingFile?.absoluteFile) {
            stacking.open(StackMode.PLANETARY)
            stacking.report("recording_active")
            return
        }
        closePlayer()
        stacking.open(StackMode.PLANETARY, file)
    }

    fun getRecordingsDir(): File? {
        return getApplication<Application>().getExternalFilesDir("recordings")
    }
    
    fun getCapturesDir(): File? {
        return getApplication<Application>().getExternalFilesDir("captures")
    }

    fun showDevicePicker() { _showDevicePicker.value = true }
    fun hideDevicePicker() { _showDevicePicker.value = false }

    private var coolingJobs = mutableListOf<kotlinx.coroutines.Job>()
    private var environmentJobs = mutableListOf<kotlinx.coroutines.Job>()

    init {
        prefs.registerOnSharedPreferenceChangeListener(pointingOpticsPreferenceListener)
        _guideExposureUs.value = prefs.getFloat("guide_exposure_us", 1_000_000f)
            .coerceIn(50_000f, 5_000_000f)
        _guideCalibrationSteps.value = prefs.getInt("guide_calibration_steps", 12).coerceIn(5, 20)
        _guideCalibrationDistance.value = prefs.getFloat("guide_calibration_distance", 25f).coerceIn(10f, 50f)
        _guideCalibrationPulseMs.value = prefs.getInt("guide_calibration_pulse_ms", 1200).coerceIn(300, 5000)
        _guideRateSidereal.value = prefs.getFloat("guide_rate_sidereal", .5f).takeIf { it.isFinite() }?.coerceIn(.1f, 1f) ?: .5f
        _guideFocalLength.value = prefs.getFloat("guide_focal_length_mm", 0f)
        _guideBacklashEnabled.value = prefs.getBoolean("guide_backlash_enabled", true)
        _guideAlgorithm.value = runCatching { GuideAlgorithm.valueOf(prefs.getString("guide_algorithm", "HYSTERESIS")!!) }.getOrDefault(GuideAlgorithm.HYSTERESIS)
        _guideDecAlgorithm.value = runCatching { GuideAlgorithm.valueOf(prefs.getString("guide_dec_algorithm", "RESIST_SWITCH")!!) }
            .getOrDefault(GuideAlgorithm.RESIST_SWITCH).takeUnless { it == GuideAlgorithm.PREDICTIVE_RA } ?: GuideAlgorithm.RESIST_SWITCH
        _guideFilterParameters.value = com.indigo.mobileobservatory.guide.GuideFilterParameters(
            hysteresis = prefs.getFloat("guide_hysteresis", .1f).toDouble().coerceIn(0.0, .99),
            slopeWeight = prefs.getFloat("guide_slope_weight", 5f).toDouble().coerceIn(0.0, 20.0),
            fastSwitch = prefs.getBoolean("guide_fast_switch", true),
            predictionGain = prefs.getFloat("guide_prediction_gain", .5f).toDouble().coerceIn(0.0, 1.0),
            periodSeconds = prefs.getFloat("guide_period_seconds", 200f).toDouble().coerceIn(10.0, 2000.0),
            estimatePeriod = prefs.getBoolean("guide_estimate_period", true),
            exposureFactor = prefs.getFloat("guide_exposure_factor", 2f).toDouble().coerceIn(1.0, 20.0))
        _guideDecFilterParameters.value = com.indigo.mobileobservatory.guide.GuideFilterParameters(
            hysteresis = prefs.getFloat("guide_dec_hysteresis", .1f).toDouble().coerceIn(0.0, .99),
            slopeWeight = prefs.getFloat("guide_dec_slope_weight", 5f).toDouble().coerceIn(0.0, 20.0),
            fastSwitch = prefs.getBoolean("guide_dec_fast_switch", true),
            exposureFactor = prefs.getFloat("guide_dec_exposure_factor", 2f).toDouble().coerceIn(1.0, 20.0))
        _guideMultiStarEnabled.value = prefs.getBoolean("guide_multi_star", true)
        _guideReverseRa.value = prefs.getBoolean("guide_reverse_ra", false)
        _guideReverseDec.value = prefs.getBoolean("guide_reverse_dec", false)
        _guideRaAggressiveness.value = prefs.getFloat("guide_ra_aggressiveness_${_guideAlgorithm.value.name}",
            prefs.getFloat("guide_ra_aggressiveness", guideDefaultAggression(_guideAlgorithm.value)))
            .coerceIn(0.1f, 1.0f)
        _guideDecAggressiveness.value = prefs.getFloat("guide_dec_aggressiveness_${_guideDecAlgorithm.value.name}",
            prefs.getFloat("guide_dec_aggressiveness", guideDefaultAggression(_guideDecAlgorithm.value)))
            .coerceIn(0.1f, 1.0f)
        _guideMinMovePx.value = prefs.getFloat("guide_ra_min_move_${_guideAlgorithm.value.name}",
            prefs.getFloat("guide_min_move_px", if (_guideAlgorithm.value == GuideAlgorithm.Z_FILTER) .1f else .2f))
            .coerceIn(0.05f, 1.0f)
        _guideDecMinMovePx.value = prefs.getFloat("guide_dec_min_move_${_guideDecAlgorithm.value.name}",
            prefs.getFloat("guide_dec_min_move_px", _guideMinMovePx.value)).coerceIn(.05f, 1f)
        cameraManager.register()
        guideCameraManager.register()
        accessoryManager.register()
        mountModule.register()

        viewModelScope.launch {
            combine(rotatorConnected, rotatorMoving, rotatorAngle, rotatorReversed, rotatorStepsPerDegree) {
                    connected, moving, angle, reversed, steps ->
                com.indigo.mobileobservatory.pointing.RotatorPointingGuard.State(connected, moving, angle, reversed, steps)
            }.distinctUntilChanged().collect(rotatorPointingGuard::observe)
        }

        viewModelScope.launch {
            mountModule.activeUsbMountDeviceId.collect { deviceId ->
                accessoryManager.setExcludedUsbDeviceIds(
                    deviceId?.let { setOf(it) } ?: emptySet()
                )
            }
        }

        viewModelScope.launch {
            mountModule.statusMessage.collect { message ->
                if (message.isNotBlank()) _statusMessage.value = message
            }
        }
        viewModelScope.launch {
            combine(filterWheelConnected, activeFilterWheelDeviceId) { connected, id -> connected to id }
                .distinctUntilChanged().drop(1).collect { qualityOpticsRevision.incrementAndGet() }
        }
        viewModelScope.launch {
            combine(filterWheelMoving, filterWheelPosition, filterWheelConnected) { moving, position, connected ->
                Triple(moving, position, connected)
            }.distinctUntilChanged().drop(1).collect {
                if (!observeWheel() || primaryCaptureOwner.get() != null) return@collect
                invalidateStackSettings()
                if (!fwController.isMoving.value) cameraManager.activeCamera?.let { cam -> changeCaptureSettings(cam) {} }
            }
        }
        viewModelScope.launch {
            powerBoxCapabilities
                .map { it?.identity }
                .distinctUntilChanged()
                .collect { identity ->
                    _powerBoxInterfaceNames.value = if (identity == null) {
                        emptyMap()
                    } else {
                        withContext(Dispatchers.IO) {
                            deviceSettings.powerInterfaceNames(identity)
                        }
                    }
                }
        }
        viewModelScope.launch {
            cameraManager.connectionState.collect { state ->
                when (state) {
                    is ConnectionState.Connected -> {
                        val cam = cameraManager.activeCamera ?: return@collect
                        if (_stackRoiApplyState.value.phase != StackRoiApplyPhase.APPLYING)
                            _stackRoiApplyState.value = StackRoiApplyState()
                        _exposureUs.value = cam.currentExposureUs
                        _gainCapability.value = cam.gainCapability
                        _gain.value = cam.currentGain
                        syncOffsetCapability(cam)
                        _pixelFormat.value = cam.currentPixelFormat
                        _supportedPixelFormats.value = cam.supportedPixelFormats
                        _supportsHostRoi.value = cam.supportsHostRoi
                        _readoutMode.value = cam.currentReadoutMode
                        _supportedReadoutModes.value = cam.supportedReadoutModes
                        (cam as? CameraNativeReadoutModeCapable)?.let { readoutCapable ->
                            _nativeReadoutModes.value = readoutCapable.supportedNativeReadoutModes
                            _nativeReadoutModeId.value = readoutCapable.currentNativeReadoutModeId
                        } ?: run {
                            _nativeReadoutModes.value = emptyList()
                            _nativeReadoutModeId.value = null
                        }
                        withContext(Dispatchers.IO) {
                            applyCameraDefaults(cam)
                            applySavedUsbBandwidth(cam)
                        }
                        _gain.value = cam.currentGain
                        _gainCapability.value = cam.gainCapability
                        _pixelFormat.value = cam.currentPixelFormat
                        _supportedPixelFormats.value = cam.supportedPixelFormats
                        _recordsLiveViewAsScience.value = cam.recordsLiveViewAsScience
                        if (!cam.recordsLiveViewAsScience && autoExposureController.mode != AutoExposureMode.OFF) {
                            autoExposureController.mode = AutoExposureMode.OFF
                            autoExposureController.reset()
                            _autoExposureMode.value = AutoExposureMode.OFF
                        }
                        _readoutMode.value = cam.currentReadoutMode
                        (cam as? CameraNativeReadoutModeCapable)?.let { readoutCapable ->
                            _nativeReadoutModes.value = readoutCapable.supportedNativeReadoutModes
                            _nativeReadoutModeId.value = readoutCapable.currentNativeReadoutModeId
                        }
                        syncOffsetCapability(cam)
                        syncUsbBandwidthCapability(cam)
                        _roi.value = cam.currentRoi
                        try {
                            withContext(Dispatchers.IO) {
                                val connectedBin = (cam as? CameraBinningCapable)?.currentHardwareBin ?: 1
                                if (requiresColourBinFallback(cam)) applyBinning(cam, connectedBin)
                                else syncBinningState(cam, appBin = connectedBin)
                            }
                        } catch (failure: CancellationException) { throw failure }
                        catch (failure: Exception) {
                            Log.e(TAG, "Connected camera binning could not be verified", failure)
                            _statusMessage.value = app.getString(R.string.capture_error_detail, failure.message.orEmpty())
                            return@collect
                        }
                        _longExposureEnabled.value = cam.longExposureEnabled
                        refreshExposureUiLimits()
                        _statusMessage.value = ""
                        bindCoolingFlows(cam)
                        bindEnvironmentFlows(cam)
                        _previewPaused.value = false
                        if (cam is QhyCamera) withContext(Dispatchers.IO) {
                            captureSettingsMutex.withLock {
                                if (cameraManager.activeCamera === cam && !_previewPaused.value && !cam.isCapturing.value) startPreview()
                            }
                        } else startPreview()
                    }
                    is ConnectionState.Error -> {
                        _statusMessage.value = state.message
                    }
                    is ConnectionState.Disconnected -> {
                        invalidatePreviewRun()
                        closeFocusAssist()
                        cancelPendingFrameSnapshot("camera_disconnected")
                        clearDisplayedScienceFrame()
                        _showCameraCfaDialog.value = false
                        _cameraCfa.value = SerCfaInterpretation.AUTO
                        stacking.live.invalidate("camera_disconnected")
                        scienceProvenance.clear()
                        _scienceCaptureReady.value = false
                        stackFrameGeometry = null
                        _liveStackPixelFormat.value = null
                        previewPipeline.stop()
                        _previewBitmap.value = null
                        unbindCoolingFlows()
                        unbindEnvironmentFlows()
                        syncOffsetCapability(null)
                        syncUsbBandwidthCapability(null)
                        _nativeReadoutModes.value = emptyList()
                        _nativeReadoutModeId.value = null
                        _gainCapability.value = null
                        _gainWriteInProgress.value = false
                        _supportsHostRoi.value = true
                        _supportsCameraOverscan.value = false
                        _recordsLiveViewAsScience.value = true
                        resetBinningState()
                    }
                    is ConnectionState.Enumerating -> {
                        _statusMessage.value = app.getString(R.string.searching_cameras)
                    }
                    is ConnectionState.Connecting -> {
                        _statusMessage.value = app.getString(R.string.connecting)
                    }
                }
            }
        }

        var appliedFocuserId: String? = null
        viewModelScope.launch {
            eafInfo.collect { info ->
                val deviceId = info?.name ?: run {
                    appliedFocuserId = null
                    return@collect
                }
                if (deviceId != appliedFocuserId) {
                    appliedFocuserId = deviceId
                    if (deviceSettings.hasFocuserDefaults(deviceId)) {
                        applyFocuserDefaults(deviceSettings.focuserDefaults(deviceId))
                    }
                }
            }
        }

        viewModelScope.launch {
            guideCameraManager.connectionState.collect { state ->
                when (state) {
                    is ConnectionState.Connected -> {
                        val cam = guideCameraManager.activeCamera ?: return@collect
                        // USB reconnect can publish the replacement before the old task has drained.
                        auxiliaryCenterLease?.takeIf { it.loan.camera !== cam }?.retireForReplacement()
                        val generation = synchronized(guideOperationLock) { guideGeneration }
                        withContext(Dispatchers.IO) {
                            guideGainWriteMutex.withLock {
                                synchronized(guideOperationLock) {
                                    if (guideCameraManager.activeCamera !== cam || guideClosing ||
                                        generation != guideGeneration || remoteActive() ||
                                        isGuideCamera(primaryCaptureOwner.get(), cam) ||
                                        isGuideCamera(auxiliaryOrSolarCamera, cam) ||
                                        pendingPrimaryWrites.any { isGuideCamera(it, cam) }) return@withLock
                                    guideAcquisition.requested = true
                                    stopGuideOperations(invalidateCalibration = true)
                                }
                                try {
                                    cam.setExposureTime(_guideExposureUs.value)
                                    if (guideCameraManager.activeCamera !== cam || !guideAcquisition.requested) return@withLock
                                    updateGuideCameraGeometry(cam)
                                    refreshGuideReadout(cam)
                                    _guideStatus.value = app.getString(R.string.guide_camera_connected_status, cam.cameraInfo?.name.orEmpty())
                                    startGuidePreview(cam)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    _guideStatus.value = app.getString(R.string.guide_camera_error_detail, error.message.orEmpty())
                                }
                            }
                        }
                    }
                    is ConnectionState.Error -> {
                        auxiliaryCenterLease?.cameraLost()
                        guideAcquisition.requested = false; _guideExposing.value = false
                        guidePreviewPipeline.stop(clearFrame = false)
                        stopGuideOperations(invalidateCalibration = true)
                        auxiliaryCaptureJob?.cancel(CancellationException(state.message))
                        auxiliaryCollector.get()?.fail(IllegalStateException(state.message))
                        _guideCameraGeometry.value = null
                        _guideSupportedPixelFormats.value = emptyList()
                        _guideReferenceReady.value = false
                        _guideStatus.value = state.message
                        _guideRunning.value = false
                    }
                    is ConnectionState.Disconnected -> {
                        auxiliaryCenterLease?.cameraLost()
                        guideAcquisition.requested = false; _guideExposing.value = false
                        _guideProfile.value = null
                        _guideDisplayFrame.value = null
                        hostGuideEpoch++
                        _guideReadoutModes.value = emptyList(); _guideNativeReadoutModes.value = emptyList()
                        stopGuideOperations(invalidateCalibration = true)
                        auxiliaryCaptureJob?.cancel(CancellationException("Auxiliary camera disconnected"))
                        auxiliaryCollector.get()?.fail()
                        _guideCameraGeometry.value = null
                        _guideSupportedPixelFormats.value = emptyList()
                        _guideReferenceReady.value = false
                        guidePreviewPipeline.stop()
                        _guidePreviewBitmap.value = null
                        _guideStar.value = null
                        _guideStars.value = emptyList()
                        _guideReferenceStar.value = null
                        _guideReferenceStars.value = emptyList()
                        _guideGainCapability.value = null
                        _guideGainWriteInProgress.value = false
                        _guideCorrection.value = null
                        _guideRunning.value = false
                        _guideCalibrating.value = false
                        _guideStatus.value = app.getString(R.string.guide_camera_disconnected)
                    }
                    is ConnectionState.Enumerating -> {
                        _guideStatus.value = app.getString(R.string.searching_guide_cameras)
                    }
                    is ConnectionState.Connecting -> {
                        _guideStatus.value = app.getString(R.string.connecting_guide_camera)
                    }
                }
            }
        }

        viewModelScope.launch {
            mountConnectionState.collect { state ->
                if (state !is com.indigo.mobileobservatory.mount.MountConnectionState.Connected &&
                    (_guideRunning.value || _guideCalibrating.value || _guideCalibration.value != null)) {
                    stopGuideOperations(invalidateCalibration = true)
                    _guideStatus.value = app.getString(R.string.connect_mount_before_guiding)
                }
            }
        }

        viewModelScope.launch {
            guideCameraManager.devices.collect { devices ->
                if (pendingGuideConnect && devices.isNotEmpty()) {
                    pendingGuideConnect = false
                    kotlinx.coroutines.delay(300)
                    requestGuideConnect()
                }
            }
        }

    }

    private val resourceCleaner by lazy {
        DeterministicResourceCleaner(
            ::closeMountTransport,
            ::cancelOwnedJobs,
            ::unregisterOwnedReceiver,
            { closeRecordingResources(saveToGallery = false) },
            ::closeOwnedDevices
        )
    }

    private fun cancelOwnedJobs() {
        invalidatePreviewRun()
        cancelPendingFrameSnapshot("workspace_closed")
        clearDisplayedScienceFrame()
        stacking.close()
        viewModelScope.coroutineContext.cancelChildren()
        previewPipeline.close()
        guidePreviewPipeline.close()
        stopExposureTimer()
        coolingJobs.forEach { it.cancel() }
        coolingJobs.clear()
        _guideRunning.value = false
        _guideCalibrating.value = false
        pendingGuideConnect = false
    }

    private fun unregisterOwnedReceiver() {
        prefs.unregisterOnSharedPreferenceChangeListener(pointingOpticsPreferenceListener)
        runCatching {
            mountModule.unregisterReceiver()
        }.onFailure { Log.w(TAG, "Mount USB receiver cleanup failed", it) }
    }

    private fun closeOwnedDevices() {
        runCatching { disconnectGuideCamera() }
            .onFailure { Log.e(TAG, "Guide camera cleanup failed", it) }
        runCatching { cameraManager.unregister() }
            .onFailure { Log.e(TAG, "Camera manager cleanup failed", it) }
        runCatching { guideCameraManager.unregister() }
            .onFailure { Log.e(TAG, "Guide camera manager cleanup failed", it) }
        runCatching { accessoryManager.unregister() }
            .onFailure { Log.e(TAG, "Accessory manager cleanup failed", it) }
    }

    private fun closeMountTransport() {
        // Release the mount USB handle before camera and accessory teardown can take longer.
        runCatching { mountModule.cancelJobs() }
            .onFailure { Log.e(TAG, "Mount job cancellation failed", it) }
        runCatching { mountModule.closeController() }
            .onFailure { Log.e(TAG, "Mount transport cleanup failed", it) }
    }

    override fun onCleared() {
        _sharedRemoteLink.value = null
        if (remoteObservatoryDelegate.isInitialized()) remoteObservatoryDelegate.value.close()
        if (remoteClientDelegate.isInitialized()) remoteClientDelegate.value.close()
        if (solarScanDelegate.isInitialized()) solarScanDelegate.value.closeForOwner()
        _virtualObservation.value?.close()
        resourceCleaner.close()
        frameProcessor.vulkanBayerPreview = false
        guideModule.close()
        guideDecBacklash.close()
        super.onCleared()
    }

    fun setMountHost(value: String) {
        if (remoteActive()) {
            mountHostDraft.edit(value) { remoteSubmit(RemoteCommand.SetMountHost(it)) }
            return
        }
        mountModule.setMountHost(value)
    }
    fun setMountAccessMode(value: MountAccessMode) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetMountAccessMode(value.name))
            return
        }
        mountModule.setMountAccessMode(value)
    }
    fun setMountLocalSite(latitudeDeg: Double, longitudeDeg: Double) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetMountSite(latitudeDeg, longitudeDeg))
            return
        }
        mountModule.setMountLocalSite(latitudeDeg, longitudeDeg)
    }
    fun setMountPort(value: String) {
        if (remoteActive()) {
            mountPortDraft.edit(value) { remoteSubmit(RemoteCommand.SetMountPort(it)) }
            return
        }
        mountModule.setMountPort(value)
    }
    fun setSynScanHost(value: String) {
        if (remoteActive()) {
            synScanHostDraft.edit(value) { remoteSubmit(RemoteCommand.SetSynScanHost(it)) }
            return
        }
        mountModule.setSynScanHost(value)
    }
    fun setSynScanPort(value: String) {
        if (remoteActive()) {
            synScanPortDraft.edit(value) { remoteSubmit(RemoteCommand.SetSynScanPort(it)) }
            return
        }
        mountModule.setSynScanPort(value)
    }
    fun setSkyWatcherMountMode(value: SkyWatcherMountMode) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetSkyWatcherMountMode(value.name))
            return
        }
        mountModule.setSkyWatcherMountMode(value)
    }
    fun setMountTransport(value: MountTransportType) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetMountTransport(value.name))
            return
        }
        mountModule.setMountTransport(value)
    }
    fun setMountProtocol(value: MountProtocolType) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetMountProtocol(value.name))
            return
        }
        mountModule.setMountProtocol(value)
    }
    fun setMountUsbDevice(value: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetMountUsbDevice(value))
            return
        }
        mountModule.setMountUsbDevice(value)
    }
    fun setMountBaudRate(value: String) {
        if (remoteActive()) {
            mountBaudRateDraft.edit(value) { remoteSubmit(RemoteCommand.SetMountBaudRate(it)) }
            return
        }
        mountModule.setMountBaudRate(value)
    }
    fun setMountBluetoothDevice(value: String) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetMountBluetoothDevice(value))
            return
        }
        mountModule.setMountBluetoothDevice(value)
    }
    fun scanMountUsbDevices() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ScanMountUsbDevices)
            return
        }
        mountModule.scanMountUsbDevices()
    }
    fun scanMountBluetoothDevices() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ScanMountBluetoothDevices)
            return
        }
        mountModule.scanMountBluetoothDevices()
    }
    fun connectMount() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ConnectMount)
            return
        }
        mountModule.connectMount()
    }
    fun cancelMountConnection() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.CancelMountConnection)
            return
        }
        mountModule.cancelMountConnection()
    }
    fun disconnectMount() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.DisconnectMount)
            return
        }
        if (_virtualObservation.value != null) stopVirtualObservation() else mountModule.disconnectMount()
    }
    fun readMountSite() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ReadMountSite)
            return
        }
        mountModule.readMountSite()
    }
    fun syncPhoneSiteToMount(latitudeDeg: Double, longitudeDeg: Double) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetMountSite(latitudeDeg, longitudeDeg))
            return
        }
        mountModule.syncPhoneSiteToMount(latitudeDeg, longitudeDeg)
    }
    fun readMountTime() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ReadMountTime)
            return
        }
        mountModule.readMountTime()
    }
    fun syncPhoneTimeToMount(epochMillis: Long = System.currentTimeMillis()) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SyncMountTime)
            return
        }
        mountModule.syncPhoneTimeToMount(epochMillis)
    }
    fun gotoMountTarget(
        name: String,
        raHours: Double,
        decDeg: Double,
        frame: String = "JNOW"
    ) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.Goto(name, raHours, decDeg, frame))
            return
        }
        val (jnowRa, jnowDec) = EquatorialEpoch.toJnowHours(raHours, decDeg, frame)
        mountModule.gotoMountTarget(name, jnowRa, jnowDec)
    }

    internal suspend fun slewSequenceMount(raHours: Double, decDeg: Double) {
        val (ra, dec) = EquatorialEpoch.toJnowHours(raHours, decDeg, "J2000")
        mountModule.slewForSequence(MountCoordinates(ra, dec))
    }

    internal suspend fun syncSequenceMount(raHours: Double, decDeg: Double) {
        val (ra, dec) = EquatorialEpoch.toJnowHours(raHours, decDeg, "J2000")
        mountModule.syncForSequence(MountCoordinates(ra, dec))
    }

    internal suspend fun homeSequenceMount() = mountModule.homeForSequence()
    internal suspend fun trackSequenceMount(rate: MountTrackingRate) = mountModule.setSequenceTrackingRate(rate)

    fun syncMountToTarget(
        name: String,
        raHours: Double,
        decDeg: Double,
        frame: String = "JNOW"
    ) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.MountSync(name, raHours, decDeg, frame))
            return
        }
        val (jnowRa, jnowDec) = EquatorialEpoch.toJnowHours(raHours, decDeg, frame)
        mountModule.syncMountToTarget(name, jnowRa, jnowDec)
    }

    val precisionSamples = com.indigo.mobileobservatory.polar.PolarSampleSession(retainFailure = { index, sample ->
        com.indigo.mobileobservatory.polar.retainSolveFailure(app, "precision_goto", index, sample)
    })
    private val precisionSolveMutex = Mutex()

    private fun precisionSolveSettings() = SolveCaptureSettings(
        exposureUs = prefs.getFloat("precision_exposure_us", if (_virtualObservation.value != null) 500_000f else 5_000_000f),
        searchRadiusDeg = prefs.getFloat("precision_search_radius_deg", 30f).toDouble(),
        blindFallback = prefs.getBoolean("precision_blind_fallback", true),
        gain = if (prefs.contains("precision_gain")) prefs.getFloat("precision_gain", 0f) else cameraManager.activeCamera?.currentGain,
        focalLengthMm = if (_virtualObservation.value != null) com.indigo.mobileobservatory.simulation.VirtualObservatory.FOCAL_MM.toDouble()
            else prefs.getFloat("plate_focal_length_mm", 0f).toDouble().takeIf { it > 0 },
        pixelSizeUm = cameraManager.activeCamera?.cameraInfo?.pixelSizeUm?.toDouble()?.takeIf { it > 0 }
            ?: prefs.getFloat("plate_pixel_size_um", 0f).toDouble().takeIf { it > 0 })

    private fun auxiliaryCenterSite(): ObserverSite? = PhoneSiteProvider.savedSite(app)?.site
        ?: mountModule.mountSite.value?.let { ObserverSite(it.latitudeDeg, it.longitudeDeg) }

    // A visible target polls pending device writes. Do not enumerate the entire catalog per tick.
    // This hint never authorizes a move: every capture rechecks the actual installation on IO.
    @Volatile private var auxiliaryCatalogHint: Pair<Long, Boolean>? = null
    private fun auxiliaryCatalogAvailable(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        auxiliaryCatalogHint?.let { if (now - it.first in 0L..4999L) return it.second }
        return d50Manager.status().installed.also { auxiliaryCatalogHint = now to it }
    }

    /** Read from UI on demand. Never requests a camera, stops guiding or supplies a main capture. */
    fun auxiliaryCenterOffer(secondaryOnly: Boolean = false, sequenceOwner: String? = null): AuxiliaryCenterOffer? {
        if (remoteActive()) return if (sequenceOwner == null) remoteClient.auxiliaryCenterOffer(secondaryOnly) else null
        val camera = guideCameraManager.activeCamera?.takeIf { it.isOpen.value } ?: return null
        val info = camera.cameraInfo ?: return null
        val id = CameraReferenceIdentity.of(camera)
        val site = auxiliaryCenterSite()
        val optics = pointingOpticsConfiguration()
        val eye = !secondaryOnly && optics.primary.mode == FovInstrumentMode.EYEPIECE
        val field = optics.verificationField(PointingOpticsSelection(OpticsTrainId.PRIMARY, PointingOpticsEndpoint.EYEPIECE))
            ?.circleDiameterDeg?.takeIf { eye }
        val primaryFocal = optics.primaryReferenceFocalLengthMm()
        val secondaryFocal = auxiliaryFocalLengthMm()
        val relation = if (secondaryOnly) null else pointingRepository.auxiliaryRelationship(id)
        val handoff = _guideRunning.value
        val exposure = camera.currentExposureUs
        val temporary = GuideHandoff.temporaryExposureUs(exposure, handoff)
        val capabilities = mountModule.pointingCapabilities.value
        val issue = when {
            !mountModule.isConnected -> AuxiliaryCenterProblem.MOUNT_DISCONNECTED
            mountModule.mountAccessMode.value != MountAccessMode.READ_WRITE || !capabilities.goto ->
                AuxiliaryCenterProblem.MOUNT_READ_ONLY
            !capabilities.readCoordinates || mountModule.mountCoordinates.value == null -> AuxiliaryCenterProblem.MOUNT
            site == null -> AuxiliaryCenterProblem.SITE
            isGuideCamera(cameraManager.activeCamera, camera) -> AuxiliaryCenterProblem.SAME_CAMERA
            _guideCalibrating.value || _guideAutoStarting.value -> AuxiliaryCenterProblem.GUIDING
            mountModule.motionState.value.isActive || mountModule.mountBusy.value || auxiliaryCaptureOwned.get() ->
                AuxiliaryCenterProblem.BUSY
            (!secondaryOnly && primaryFocal == null) || secondaryFocal == null || OpticsTrainId.SECONDARY !in optics.confirmedTrains ||
                optics.secondary.mode != FovInstrumentMode.SENSOR || (eye && field == null) ||
                info.pixelSizeUm?.let { it.isFinite() && it > 0 } != true ||
                optics.secondaryGeometry?.hasKnownAxis == false -> AuxiliaryCenterProblem.OPTICS
            !camera.recordsLiveViewAsScience || camera.sciencePixelTraits == null || camera.currentPixelFormat.isRgb ||
                camera.requiresHighBitScienceCapture -> AuxiliaryCenterProblem.RAW
            !handoff && !camera.isCapturing.value -> AuxiliaryCenterProblem.PREVIEW
            (!handoff && exposure !in GuideHandoff.SOLVE_EXPOSURE_US) ||
                (temporary != null && temporary !in camera.exposureRange.min..camera.exposureRange.max) ->
                AuxiliaryCenterProblem.EXPOSURE
            !auxiliaryCenterAvailable(camera, handoff, sequenceOwner) ->
                if (handoff) AuxiliaryCenterProblem.GUIDING else AuxiliaryCenterProblem.BUSY
            !auxiliaryCatalogAvailable() -> AuxiliaryCenterProblem.DATABASE
            secondaryOnly -> null
            relation == null || relation.source.physicalLensId != "sensor" ||
                relation.sourceIntrinsicsFingerprint != "$id/sensor-center-frame-v1" ||
                relation.trainingObservationIds.size != 2 || relation.validationObservationIds.size != 2 ||
                relation.trainingObservationIds.intersect(relation.validationObservationIds).isNotEmpty() ||
                relation.targetAcquisitionDeviceId?.let { it == id ||
                    primaryReferenceCameraId()?.let { current -> current != it } == true } == true ->
                AuxiliaryCenterProblem.CALIBRATION
            else -> null
        }
        return AuxiliaryCenterOffer(info.name, eye, field, handoff, temporary, issue,
            relation?.let { PrecisionGotoMath.degreesToArcmin(it.residualDeg) },
            if (issue == null) AuxiliaryCenterBinding(
                camera, id, checkNotNull(site), mountModule.modelRevision.value, relation,
                pointingRepository.captureRevision("primary").pathRevision,
                pointingRepository.captureRevision("secondary").pathRevision,
                optics.primary, optics.secondary, primaryFocal, checkNotNull(secondaryFocal),
                field, checkNotNull(info.pixelSizeUm), camera.currentRoi, camera.roiSensorScale,
                (camera as? CameraBinningCapable)?.currentHardwareBin ?: 1, camera.currentPixelFormat,
                camera.currentGain, exposure, _mountStopSignal.value
            ) else null, secondaryOnly = secondaryOnly)
    }

    private fun checkAuxiliaryInstallation(binding: AuxiliaryCenterBinding) {
        val optics = pointingOpticsConfiguration()
        val field = optics.verificationField(PointingOpticsSelection(OpticsTrainId.PRIMARY, PointingOpticsEndpoint.EYEPIECE))
        val camera = binding.camera
        val referenceDevice = binding.relationship?.targetAcquisitionDeviceId
        check(!remoteActive() && _mountStopSignal.value == binding.stopSignal &&
            guideCameraManager.activeCamera === camera && camera.isOpen.value &&
            CameraReferenceIdentity.of(camera) == binding.identity && auxiliaryCenterSite() == binding.site &&
            mountModule.modelRevision.value == binding.revision &&
            pointingRepository.captureRevision("secondary").pathRevision == binding.secondaryInstallation &&
            (binding.relationship == null || (pointingRepository.auxiliaryRelationship(binding.identity) == binding.relationship &&
                pointingRepository.captureRevision("primary").pathRevision == binding.primaryInstallation &&
                optics.primary == binding.primary && optics.primaryReferenceFocalLengthMm() == binding.primaryFocal &&
                (binding.fieldDiameterDeg == null || field?.circleDiameterDeg == binding.fieldDiameterDeg))) &&
            (referenceDevice == null || primaryReferenceCameraId()?.let { it == referenceDevice } != false) &&
            optics.secondary == binding.secondary &&
            OpticsTrainId.SECONDARY in optics.confirmedTrains &&
            auxiliaryFocalLengthMm() == binding.secondaryFocal &&
            camera.cameraInfo?.pixelSizeUm == binding.pixelSizeUm && camera.currentRoi == binding.roi &&
            camera.roiSensorScale == binding.scale && camera.currentPixelFormat == binding.pixelFormat &&
            ((camera as? CameraBinningCapable)?.currentHardwareBin ?: 1) == binding.bin &&
            camera.currentGain == binding.gain) { app.getString(R.string.wfp_configuration_changed) }
    }

    /** A remote offer is never forwarded as a legacy StartPrecisionGoto (which may authorize SYNC). */
    fun startAuxiliaryCenter(
        offer: AuxiliaryCenterOffer, name: String, raHours: Double, decDeg: Double, frame: String,
        toleranceArcmin: Double?, solarBody: PushSolarBody? = null, sequenceOwner: String? = null
    ): Boolean {
        if (remoteActive() || offer.remoteRevision != null) {
            return sequenceOwner == null && remoteActive() && offer.remoteRevision != null &&
                remoteClient.startAuxiliaryCenter(offer, name, raHours, decDeg, frame, toleranceArcmin, solarBody)
        }
        val binding = offer.binding
        val changed = app.getString(R.string.wfp_configuration_changed)
        if (binding == null || offer.problem != null || offer != auxiliaryCenterOffer(offer.secondaryOnly, sequenceOwner)) {
            return mountModule.rejectPrecisionGoto(name, changed)
        }
        val task = AuxiliaryCenterTask(sequenceOwner ?: java.util.UUID.randomUUID().toString(), name, raHours, decDeg,
            frame, toleranceArcmin, solarBody, offer.eyepiece, offer.handoff, secondaryOnly = offer.secondaryOnly)
        var lease: AuxiliaryCenterLease? = null
        val seenFrames = mutableSetOf<String>()
        val session = try {
            AuxiliaryCenterSession(task, binding.revision, binding.site, binding.fieldDiameterDeg,
                prepare = {
                    checkAuxiliaryInstallation(binding)
                    check(binding.camera.currentExposureUs == binding.exposureUs) { changed }
                    lease = borrowAuxiliaryCenter(binding.camera, task.handoff, sequenceOwner)
                },
                validate = {
                    checkNotNull(lease).checkActive()
                    checkAuxiliaryInstallation(binding)
                },
                measure = { drive ->
                    val tracking = drive.enabled == true
                    val active = checkNotNull(lease)
                    val notBefore = android.os.SystemClock.elapsedRealtime()
                    val result = try {
                        captureAuxiliaryStableReference(binding.site, tracking, active)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Exception) {
                        throw IllegalStateException(auxiliaryCalibrationFailure(error), error)
                    }
                    active.checkActive()
                    checkAuxiliaryInstallation(binding)
                    val stable = result.stability
                    check(stable.site == binding.site && stable.trackingSky == tracking &&
                        stable.solvedSamples.last().observation == result.observation &&
                        stable.frameSamples.first().earliestExposureElapsedMs >= notBefore &&
                        stable.frameSamples.last().captureGeneration == binding.camera.scienceCaptureGeneration &&
                        stable.solvedSamples.all { sample ->
                            (binding.relationship?.isIndependentReading(sample.observation) != false) &&
                                seenFrames.add(sample.observation.id)
                        } && result.observation in pointingRepository.directObservations.value) { changed }
                    val estimated = if (task.secondaryOnly) result.finderAxis() else
                        checkNotNull(pointingRepository.projectAuxiliary(result, binding.relationship)) {
                            app.getString(R.string.wfa_push_calibrate)
                        }
                    AuxiliaryAxisMeasurement(result, estimated)
                },
                restoreGuiding = { checkNotNull(lease).resumeGuiding() },
                release = { lease?.release() },
                guideRestored = { _guideRunning.value && guideLocked() },
                beforeSlew = pointingRepository::invalidateCurrentDirections)
        } catch (_: IllegalArgumentException) {
            return mountModule.rejectPrecisionGoto(name, changed)
        }
        return mountModule.startAuxiliaryCenter(session)
    }

    /** A phone is a foreground-only optical source. A page or permission loss cancels just this owner. */
    internal fun startPhoneCenter(binding: com.indigo.mobileobservatory.pointing.PhoneCenterBinding): Boolean {
        val task = binding.task
        val changed = app.getString(R.string.wfp_configuration_changed)
        if (remoteActive() || !task.phone || task.handoff || task.secondaryOnly) return false
        val stopSignal = _mountStopSignal.value
        val optics = pointingOpticsRevision.value
        fun checkPhone() {
            requireCenterEquipment(null, null)
            check(!guideOwnsCamera() && !guideTasks.busy && !auxiliaryCaptureOwned.get() &&
                !remoteActive() && _mountStopSignal.value == stopSignal && binding.revision == mountModule.modelRevision.value &&
                optics == pointingOpticsRevision.value && phoneCenterOwner == task.id) { changed }
        }
        val session = try {
            AuxiliaryCenterSession(task, binding.revision, binding.site, binding.fieldDiameterDeg,
                prepare = {
                    withCenterAdmission {
                        check(!centeringReserved) { changed }
                        phoneCenterOwner = task.id
                        checkPhone()
                    }
                    binding.validate()
                },
                validate = { withCenterAdmission { checkPhone() }; binding.validate() },
                measure = { tracking -> binding.measure(tracking) },
                restoreGuiding = { error(changed) },
                release = {
                    try { binding.release() } finally {
                        withCenterAdmission { if (phoneCenterOwner == task.id) phoneCenterOwner = null }
                    }
                },
                beforeSlew = { binding.beforeSlew(); pointingRepository.invalidateCurrentDirections() })
        } catch (_: IllegalArgumentException) {
            return mountModule.rejectPrecisionGoto(task.name, changed)
        }
        return mountModule.startAuxiliaryCenter(session)
    }

    internal fun ownsPhoneCenter(ownerToken: String): Boolean =
        mountModule.motionState.value.ownerToken == ownerToken

    internal fun stopPhoneCenter(ownerToken: String) {
        viewModelScope.launch { mountModule.stopOwnedPrecisionGoto(ownerToken) }
    }

    fun startPrecisionGoto(
        name: String,
        raHours: Double,
        decDeg: Double,
        frame: String = "JNOW",
        toleranceArcmin: Double = PrecisionGotoMath.TOLERANCE_ARCMIN,
        ownerToken: String? = null,
        fieldRequest: FieldMountRequest? = null,
        fieldReference: OpticalObservation? = null,
        solarBody: PushSolarBody? = null,
        settings: com.indigo.mobileobservatory.ui.screens.MainCenterSettings? = null
    ): Boolean {
        if (remoteActive()) {
            if (fieldRequest != null || fieldReference != null || ownerToken != null) {
                _statusMessage.value = "远程模式暂不支持本地视场校准记录"
                return false
            }
            remoteSubmit(RemoteCommand.StartPrecisionGoto(
                name = name,
                raHours = raHours,
                decDegrees = decDeg,
                frame = frame,
                toleranceArcmin = PrecisionGotoMath.clampToleranceArcmin(toleranceArcmin),
                settings = settings?.takeIf { "mount.precisionGoto.settings" in remoteClient.state.value.capabilities }
            ))
            return true
        }
        if (cameraManager.connectionState.value !is ConnectionState.Connected) {
            return mountModule.rejectPrecisionGoto(name, app.getString(R.string.precision_goto_need_camera))
        }
        val preflight = runCatching {
            _virtualObservation.value?.let { check(mountModule.virtualObservatory === it.model) { "Virtual mount is disconnected" } }
            val storedOptions = precisionSolveSettings()
            val options = when {
                fieldRequest != null -> storedOptions.copy(
                    focalLengthMm = pointingOpticsConfiguration().primaryReferenceFocalLengthMm()?.toDouble())
                settings == null -> storedOptions
                else -> {
                    require(settings.valid) { app.getString(R.string.plate_solve_need_optics) }
                    storedOptions.copy(exposureUs = settings.exposureUs, gain = settings.gain,
                        searchRadiusDeg = settings.searchRadius.toDouble(), focalLengthMm = settings.focal?.toDouble(),
                        blindFallback = settings.blindFallback)
                }
            }
            val camera = _virtualObservation.value?.primary ?: synchronized(recordingLifecycleLock) { requirePointingReferenceReady(singleExposure = options) }
            if (fieldRequest != null) {
                check(fieldReference?.kind == OpticalObservationKind.MAIN_PLATE && fieldReference.identity.opticalPathId == "primary" &&
                    fieldReference.acquisitionDeviceId == CameraReferenceIdentity.of(camera) &&
                    fieldReference in pointingRepository.directObservations.value) {
                    app.getString(R.string.field_mount_measure_again)
                }
            }
            check(options.focalLengthMm != null && options.pixelSizeUm != null) { app.getString(R.string.plate_solve_need_optics) }
            options to camera
        }
        val preflightFailure = preflight.exceptionOrNull()
        if (preflightFailure != null) return mountModule.rejectPrecisionGoto(name,
            preflightFailure.message ?: app.getString(R.string.wfp_reference_busy))
        val (options, camera) = preflight.getOrThrow()
        val fieldInstallation = fieldRequest?.let { pointingRepository.captureRevision("primary") }
        var fieldExposureUtcMs: Long? = null
        val (jnowRa, jnowDec) = EquatorialEpoch.toJnowHours(raHours, decDeg, frame)
        if (!mountModule.precisionGotoProgress.value.isActive) precisionSamples.clear()
        return mountModule.startPrecisionGoto(
            name = name,
            raHours = jnowRa,
            decDeg = jnowDec,
            maxIterations = if (fieldRequest?.action == com.indigo.mobileobservatory.mount.FieldMountAction.CHECK_POINTING) 1
                else PrecisionGotoMath.MAX_ITERATIONS,
            toleranceArcmin = PrecisionGotoMath.clampToleranceArcmin(toleranceArcmin),
            ownerToken = ownerToken,
            fieldRequest = fieldRequest?.let { request ->
                val stamp = requireNotNull(fieldReference).stamp
                request.copy(referenceValidUntilElapsedMs = stamp.elapsedMidpointMs - stamp.clockUncertaintyMs +
                    com.indigo.mobileobservatory.pointing.VerificationPolicy().maxAbsoluteAgeMs)
            },
            checkFieldOptics = {
                if (fieldInstallation != null) {
                    check(cameraManager.activeCamera === camera && pointingRepository.isSameInstallation(fieldInstallation)) {
                        app.getString(R.string.wfp_configuration_changed)
                    }
                    requireMainPushAvailable(CameraReferenceIdentity.of(camera), allowOwnedMountMotion = true)
                    check(!_guideRunning.value && !_guideCalibrating.value && !_guideAutoStarting.value &&
                        !guideTasks.busy && !auxiliaryCaptureOwned.get()) { app.getString(R.string.field_mount_equipment_busy) }
                    synchronized(recordingLifecycleLock) { requirePointingReferenceReady(expectedCamera = camera, singleExposure = options) }
                }
            },
            fieldExposureMidpoint = { fieldExposureUtcMs },
            originalTarget = com.indigo.mobileobservatory.mount.FailedMainPointing(
                name, raHours, decDeg, frame, toleranceArcmin, solarBody),
            onFinished = {
                val qhy = camera as? QhyCamera
                if (qhy != null && pausedQhyForCentering.compareAndSet(qhy, null)) resumeQhyAfterCentering(qhy)
            },
            captureAndSolve = { hint ->
                check(cameraManager.activeCamera === camera) { app.getString(R.string.wfp_configuration_changed) }
                fieldExposureUtcMs = null
                captureAndSolveForPrecisionGoto(hint, options) { fieldExposureUtcMs = it }
            }
        )
    }

    internal val sequenceGuideRunning get() = _guideRunning.value
    internal fun sequenceGuideLocked(): Boolean = synchronized(guideOperationLock) {
        if (!guideLocked()) return false
        val since = guideSettleSince ?: return true
        if (guideTasks.busy || !com.indigo.mobileobservatory.guide.ditherHasSettled(
                _guideHistory.value.takeLast(3), since, _guideMinMovePx.value, _guideDecMinMovePx.value)) return false
        guideSettleSince = null
        true
    }

    internal suspend fun awaitSequenceGuideStart() {
        currentCoroutineContext().ensureActive()
        val (owned, token) = synchronized(guideOperationLock) {
            if (remoteActive()) throw DeviceUnavailable("sequence_center_guide_lost")
            val owned = !_guideRunning.value
            if (owned) setGuideRunning(true)
            if (!_guideRunning.value) throw DeviceUnavailable(_guideStatus.value)
            owned to guideRunToken
        }
        var settled = false
        try {
            val deadline = android.os.SystemClock.elapsedRealtime() + 90_000L
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                currentCoroutineContext().ensureActive()
                synchronized(guideOperationLock) {
                    if (guideRunToken !== token || !_guideRunning.value || remoteActive()) {
                        throw DeviceUnavailable("sequence_center_guide_lost")
                    }
                    if (sequenceGuideLocked()) {
                        settled = true
                        return
                    }
                }
                delay(200)
            }
            throw DeviceUnavailable("sequence_center_guide_lost")
        } finally {
            if (owned && !settled) {
                val pulse = synchronized(guideOperationLock) {
                    if (guideRunToken === token && _guideRunning.value) {
                        val active = guideTasks.activeTask()
                        stopGuideOperations()
                        _guideStatus.value = app.getString(R.string.guiding_stopped)
                        active
                    } else null
                }
                if (pulse != null) withContext(NonCancellable) { pulse.join() }
            }
        }
    }

    internal suspend fun calibrateGuideForSequence() {
        val busy = app.getString(R.string.guide_operation_busy)
        val task = synchronized(guideOperationLock) {
            if (remoteActive() || _guideRunning.value || _guideCalibrating.value || _guideAutoStarting.value ||
                guideTasks.busy
            ) throw DeviceUnavailable(busy)
            guideTasks.launchedTask { startGuideCalibration() } ?: throw DeviceUnavailable(_guideStatus.value)
        }
        try {
            if (withTimeoutOrNull(180_000L) { task.join(); true } != true) {
                throw DeviceUnavailable("sequence_center_guide_lost")
            }
            synchronized(guideOperationLock) {
                if (!guideTasks.ownsTask(task) || task.isCancelled || remoteActive()) throw DeviceUnavailable(busy)
                if (_guideCalibrationState.value != GuideCalibrationState.COMPLETE || _guideCalibration.value == null) {
                    throw DeviceUnavailable(_guideStatus.value)
                }
            }
        } finally {
            // A manual stop or a replacement calibration revokes this sequence's cleanup right.
            withContext(NonCancellable) {
                synchronized(guideOperationLock) {
                    if (guideTasks.ownsTask(task) && _guideCalibrating.value) stopGuideOperations()
                }
                task.join()
            }
        }
    }
    internal val sequenceMountMotion get() = mountModule.motionState
    internal val sequenceCenterProgress get() = mountModule.precisionGotoProgress
    internal val sequenceMountConnected get() = mountModule.mountConnectionState.value is
        com.indigo.mobileobservatory.mount.MountConnectionState.Connected

    /** A separate main exposure, never a second slew. The indirect result remains available on failure. */
    internal suspend fun verifySequencePrimary(ownerToken: String, raHours: Double, decDeg: Double, toleranceArcmin: Double) {
        val task = checkNotNull(sequenceCenterProgress.value.auxiliary)
        check(task.id == ownerToken && task.raHours == raHours && task.decDeg == decDeg &&
            EquatorialEpoch.isJ2000(task.frame) && task.toleranceArcmin == toleranceArcmin)
        val residual = checkPrimaryExposure(task, sequence = true)
        check(PrecisionGotoMath.withinTolerance(residual, toleranceArcmin)) {
            app.getString(R.string.aux_verify_failed, residual)
        }
    }

    internal suspend fun checkPrimaryExposure(task: AuxiliaryCenterTask, sequence: Boolean = false): Double {
        val progress = sequenceCenterProgress.value
        val camera = checkNotNull(cameraManager.activeCamera) { app.getString(R.string.precision_goto_need_camera) }
        val revision = mountModule.modelRevision.value
        val stop = _mountStopSignal.value
        val movement = if (sequence) checkNotNull(progress.motionGeneration) else mountModule.motionGeneration
        val targetSite = task.solarBody?.let { checkNotNull(auxiliaryCenterSite()) }
        val optics = pointingOpticsRevision.value
        val conditions = app.getString(R.string.wfp_configuration_changed)
        fun checkVerification() {
            check(!remoteActive() && (sequence == (SequenceFeature.ENABLED && sequenceRuntime.running())) &&
                sequenceMountConnected && mountModule.idleSince(movement) &&
                (targetSite == null || targetSite == auxiliaryCenterSite()) &&
                mountModule.modelRevision.value == revision && !mountModule.stopUnconfirmed() &&
                sequenceCenterProgress.value === progress && progress.ownerToken == task.id &&
                progress.phase == com.indigo.mobileobservatory.mount.PrecisionGotoPhase.SUCCEEDED &&
                !task.phone && !task.secondaryOnly && !task.eyepiece && task == progress.auxiliary &&
                _mountStopSignal.value == stop && optics == pointingOpticsRevision.value &&
                cameraManager.activeCamera === camera && camera.isOpen.value && !isGuideCamera(camera)) { conditions }
        }
        checkVerification()
        val configuration = pointingOpticsConfiguration()
        check(configuration.primary.mode == FovInstrumentMode.SENSOR) { app.getString(R.string.sse_main_optics_needed) }
        val focal = checkNotNull(configuration.primaryReferenceFocalLengthMm()) { app.getString(R.string.sse_main_optics_needed) }
        val settings = precisionSolveSettings().copy(focalLengthMm = focal.toDouble())
        var exposureUtc: Long? = null
        val solved = captureAndSolveForPrecisionGoto(mountModule.mountCoordinates.value, settings) { exposureUtc = it }
        currentCoroutineContext().ensureActive()
        checkVerification()
        val target = task.solarBody?.let {
            com.indigo.mobileobservatory.mount.FieldMountMovingTarget(it, checkNotNull(targetSite))
                .at(checkNotNull(exposureUtc)).let { position -> position.raHours to position.decDeg }
        } ?: EquatorialEpoch.toJnowHours(task.raHours, task.decDeg, task.frame)
        return com.indigo.mobileobservatory.sequence.equatorialSeparationArcmin(
            target.first, target.second, solved.raHours, solved.decDeg)
    }

    internal suspend fun stopSequenceCenter(ownerToken: String) = mountModule.stopOwnedPrecisionGoto(ownerToken)

    /**
     * Host-side capture and plate solve for a supervised remote polar-alignment
     * sample. Only a small preview and the solve telemetry leave the Host.
     */
    internal suspend fun captureAndSolvePolarSample(
        request: RemotePolarSolveRequest
    ): HostPolarSolveOutcome = withContext(Dispatchers.IO) {
        val startedUtcMs = System.currentTimeMillis()
        val file = captureTempFitsForPlateSolve(
            requestedExposureUs = request.exposureUs,
            focalLengthMm = request.focalLengthMm.toFloat(),
            preferFullFrame = true,
            restoreQhySettings = true
        ) ?: return@withContext HostPolarSolveOutcome(
            result = PlateSolveResult(
                false,
                _statusMessage.value.ifBlank { app.getString(R.string.polar_capture_no_camera) }
            ),
            capturedAtUtcMs = startedUtcMs
        )
        var preview: File? = null
        try {
            val capturedAtUtcMs = runCatching {
                com.indigo.mobileobservatory.astrometry.FitsHeaderReader.midExposureTime(file)?.toEpochMilli()
            }.getOrNull() ?: System.currentTimeMillis()
            val hints = FitsSolveHintReader.read(file)
            val fov = com.indigo.mobileobservatory.astrometry.PlateSolveOptics.astapFovDeg(
                hints,
                request.focalLengthMm,
                request.pixelSizeUm
            )
            val solved = if (fov == null) {
                PlateSolveResult(false, app.getString(R.string.plate_solve_need_optics))
            } else {
                val hint = if (request.useMountHint) mountModule.mountCoordinates.value else null
                val solver: com.indigo.mobileobservatory.astrometry.ImagePlateSolver =
                    _virtualObservation.value ?: astapRunner
                solver.solveWithFallback(
                    file,
                    fov,
                    hint,
                    request.searchRadiusDeg,
                    request.blindFallback
                )
            }
            val encoded = encodeRemotePolarPreview(file)
            preview = encoded?.first
            val wcs = solved.imageWcs
            HostPolarSolveOutcome(
                result = solved,
                capturedAtUtcMs = capturedAtUtcMs,
                previewFile = preview,
                previewWidth = encoded?.second ?: 0,
                previewHeight = encoded?.third ?: 0,
                imageWidth = wcs?.width ?: 0,
                imageHeight = wcs?.height ?: 0,
                wcsHeader = wcs?.header.orEmpty()
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            preview?.delete()
            throw cancelled
        } catch (failure: Throwable) {
            preview?.delete()
            HostPolarSolveOutcome(
                result = PlateSolveResult(
                    success = false,
                    message = "Host polar capture failed",
                    log = ""
                ),
                capturedAtUtcMs = startedUtcMs
            )
        } finally {
            file.delete()
        }
    }

    private fun encodeRemotePolarPreview(source: File): Triple<File, Int, Int>? = runCatching {
        val prepared = CameraImagePreview.prepare(
            source,
            cameraPreviewSettings(),
            maximumSide = 800
        )
        val bitmap = prepared.bitmap
        val directory = File(app.cacheDir, "remote-polar").apply {
            check(isDirectory || mkdirs()) { "Cannot create remote polar preview directory" }
        }
        val target = File(
            directory,
            "polar-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}.jpg"
        )
        try {
            FileOutputStream(target).use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output)) {
                    "Could not encode remote polar preview"
                }
            }
            check(target.isFile && target.length() > 0L) { "Empty remote polar preview" }
            Triple(target, bitmap.width, bitmap.height)
        } catch (failure: Throwable) {
            target.delete()
            throw failure
        } finally {
            bitmap.recycle()
        }
    }.getOrNull()

    internal suspend fun solveHostFileForRemote(
        file: File,
        focalLengthMm: Double?,
        pixelSizeUm: Double?,
        useMountHint: Boolean,
        searchRadiusDeg: Double,
        blindFallback: Boolean
    ): RemotePlateSolveOutcome = withContext(Dispatchers.IO) {
        val hints = FitsSolveHintReader.read(file)
        val scalePixel = com.indigo.mobileobservatory.astrometry.PlateSolveOptics.pixelSizeForImage(
            hints,
            pixelSizeUm
        )
        val fov = com.indigo.mobileobservatory.astrometry.PlateSolveOptics.astapFovDeg(
            hints,
            focalLengthMm,
            scalePixel
        )
        if (fov == null) {
            return@withContext RemotePlateSolveOutcome(
                result = PlateSolveResult(false, app.getString(R.string.plate_solve_need_optics)),
                hints = hints
            )
        }
        val hint = if (useMountHint) mountModule.mountCoordinates.value else null
        val solver: com.indigo.mobileobservatory.astrometry.ImagePlateSolver =
            _virtualObservation.value?.takeIf { it.ownsCaptureFile(file) } ?: astapRunner
        val solved = solver.solveWithFallback(
            file,
            fov,
            hint,
            searchRadiusDeg,
            blindFallback
        )
        RemotePlateSolveOutcome(
            result = solved.copy(
                measuredFocalLengthMm = com.indigo.mobileobservatory.astrometry.PlateSolveOptics
                    .impliedFocalLengthMm(scalePixel, solved.arcsecPerPixel, hints.binning)
            ),
            hints = hints
        )
    }

    internal suspend fun captureAndSolveCurrentFrameForRemote(
        exposureUs: Float?,
        gain: Float?,
        focalLengthMm: Double?,
        pixelSizeUm: Double?,
        useMountHint: Boolean,
        searchRadiusDeg: Double,
        blindFallback: Boolean,
        preferFullFrame: Boolean,
        restoreQhySettings: Boolean
    ): RemotePlateSolveOutcome {
        val file = captureTempFitsForPlateSolve(
            requestedExposureUs = exposureUs,
            requestedGain = gain,
            focalLengthMm = focalLengthMm?.toFloat(),
            preferFullFrame = preferFullFrame,
            restoreQhySettings = restoreQhySettings
        ) ?: return RemotePlateSolveOutcome(
            result = PlateSolveResult(
                false,
                _statusMessage.value.ifBlank { app.getString(R.string.polar_capture_no_camera) }
            )
        )
        return try {
            solveHostFileForRemote(
                file = file,
                focalLengthMm = focalLengthMm,
                pixelSizeUm = pixelSizeUm,
                useMountHint = useMountHint,
                searchRadiusDeg = searchRadiusDeg,
                blindFallback = blindFallback
            )
        } finally {
            file.delete()
        }
    }

    private suspend fun captureAndSolveForPrecisionGoto(hint: MountCoordinates?, options: SolveCaptureSettings = precisionSolveSettings(),
        onExposureMidpoint: (Long) -> Unit = {}): MountCoordinates = precisionSolveMutex.withLock {
        _virtualObservation.value?.let { session ->
            val result = retrySolveCapture(maxAttempts = 3) {
                precisionSamples.execute(0, {
                    val start = System.currentTimeMillis()
                    captureTempFitsForPlateSolve(options.exposureUs, options.gain).also {
                        onExposureMidpoint(start + (System.currentTimeMillis() - start) / 2)
                    }
                },
                    { com.indigo.mobileobservatory.simulation.VirtualObservatory.HEIGHT * com.indigo.mobileobservatory.simulation.VirtualObservatory.SCALE_ARCSEC / 3600 },
                    { file, fov -> session.solve(file, fov, hint, options.searchRadiusDeg) })
            }
            check(result.success) { result.message }
            val position = EquatorialEpoch.j2000DegToJnowHours(requireNotNull(result.raDeg), requireNotNull(result.decDeg))
            return@withLock MountCoordinates(position.first, position.second)
        }
        val camera = synchronized(recordingLifecycleLock) { requirePointingReferenceReady(singleExposure = options) }
        val info = requireNotNull(camera.cameraInfo)
        val identity = CameraReferenceIdentity.of(camera)
        pointingRepository.observeConnectedCamera("primary", identity)
        val revision = pointingRepository.captureRevision("primary")
        var captureStamp: com.indigo.mobileobservatory.pointing.ObservationStamp? = null
        var captureFile: File? = null
        var captureRoi = camera.currentRoi
        var captureRoiScale = camera.roiSensorScale
        val solved = retrySolveCapture(maxAttempts = 3) {
            precisionSamples.execute(0,
                capture = {
                    check(cameraManager.activeCamera === camera) { app.getString(R.string.polar_capture_no_camera) }
                    val startedUtc = System.currentTimeMillis()
                    val started = android.os.SystemClock.elapsedRealtime()
                    var capturedExposureUs = camera.currentExposureUs
                    val file = captureTempFitsForPlateSolve(options.exposureUs, options.gain,
                        options.focalLengthMm?.toFloat(), preferFullFrame = true, restoreQhySettings = true) { roi, scale ->
                        captureRoi = roi
                        captureRoiScale = scale
                        capturedExposureUs = camera.currentExposureUs
                    }
                    val ended = android.os.SystemClock.elapsedRealtime()
                    check(kotlin.math.abs((System.currentTimeMillis() - startedUtc) - (ended - started)) <= 250) {
                        "Clock changed during reference capture"
                    }
                    // Includes stop/readout/file-writing time as a conservative timing bound.
                    captureStamp = com.indigo.mobileobservatory.pointing.ObservationStamp(startedUtc + (ended - started) / 2,
                        (started + ended) / 2, (capturedExposureUs / 1000).toLong(), (ended - started + 1) / 2)
                    captureFile = file
                    file
                },
                fieldOfView = { file ->
                    val hints = FitsSolveHintReader.read(requireNotNull(file))
                    com.indigo.mobileobservatory.astrometry.PlateSolveOptics.astapFovDeg(hints,
                        options.focalLengthMm, options.pixelSizeUm)
                },
                solve = { file, fov -> astapRunner.solveWithFallback(file, fov, hint, options.searchRadiusDeg, options.blindFallback) },
                noFrame = app.getString(R.string.precision_goto_no_frame), missingOptics = app.getString(R.string.plate_solve_need_optics))
        }
        check(solved.success) { solved.message }
        val wcs = requireNotNull(solved.imageWcs) { "ASTAP returned no image geometry" }
        val observation = withContext(Dispatchers.IO) {
            recordSolvedReference(requireNotNull(captureFile), requireNotNull(captureStamp), captureRoi, info,
                wcs.width, wcs.height, "primary", captureRoiScale, identity, revision, solved)
        }
        val direction = observation.direction
        onExposureMidpoint(observation.stamp.utcMidpointMs)
        recordPlateSolveResult(solved)
        val (jnowRa, jnowDec) = EquatorialEpoch.j2000DegToJnowHours(direction.raDeg, direction.decDeg)
        MountCoordinates(raHours = jnowRa, decDeg = jnowDec)
    }

    suspend fun runPointingCalibrationMoves(targets: List<com.indigo.mobileobservatory.pointing.PhoneCatalogStar>,
        sample: suspend () -> Unit) = runPointingCalibrationMoves(targets, sample, beforeMove = {})

    suspend fun runPointingCalibrationMoves(targets: List<com.indigo.mobileobservatory.pointing.PhoneCatalogStar>,
        sample: suspend () -> Unit, beforeMove: () -> Unit) {
        require(targets.size in 2..4)
        val camera = synchronized(recordingLifecycleLock) { requirePointingReferenceReady() }
        val acquisitionIdentity = CameraReferenceIdentity.of(camera)
        val site = com.indigo.mobileobservatory.pointing.PhoneSiteProvider.currentSite(app)
        mountModule.verifyCalibrationEnvironment(site)
        val initialModel = mountModule.modelRevision.value
        mountModule.runCalibrationMotion { slew ->
            for (target in targets) {
                check(mountModule.modelRevision.value == initialModel && cameraManager.activeCamera === camera &&
                    CameraReferenceIdentity.of(camera) == acquisitionIdentity) {
                    app.getString(R.string.wfp_configuration_changed)
                }
                val horizontal = com.indigo.mobileobservatory.astro.CoordinateTransform.j2000ToTopocentric(
                    EquatorialCoordinates(target.raDeg, target.decDeg), Instant.now(), site, null)
                check(horizontal.altitudeDeg in 20.0..80.0) { app.getString(R.string.wfp_target_not_visible) }
                val (ra, dec) = EquatorialEpoch.j2000DegToJnowHours(target.raDeg, target.decDeg)
                // A later point can become unavailable after the preceding sample/settings edit.
                // Never begin that move on the assumption that a connected camera can sample.
                synchronized(recordingLifecycleLock) { requirePointingReferenceReady(expectedCamera = camera) }
                beforeMove()
                slew(target.name ?: "HIP ${target.hip}", MountCoordinates(ra, dec))
                sample()
            }
        }
    }

    suspend fun sequencePlateSolve(): Pair<Double, Double> {
        val solved = captureAndSolveForPrecisionGoto(mountModule.mountCoordinates.value)
        val j2000 = EquatorialEpoch.jnowToJ2000(
            EquatorialCoordinates(solved.raHours * 15.0, solved.decDeg)
        )
        return (j2000.raDeg / 15.0).mod(24.0) to j2000.decDeg
    }
    internal val polarMountGeneration: Long get() = mountModule.connectionGeneration

    internal fun requirePolarWorkflowAvailable(motorized: Boolean) {
        // Read the Host directly. The UI mirror can still show the previous motion after
        // its owner has finished, or the previous access mode during a handoff.
        if (motorized) check(
            mountModule.mountConnectionState.value == com.indigo.mobileobservatory.mount.MountConnectionState.Connected &&
            mountModule.mountAccessMode.value == com.indigo.mobileobservatory.mount.MountAccessMode.READ_WRITE &&
            mountModule.pointingCapabilities.value?.manualMove == true && mountModule.mountCoordinates.value != null
        ) { app.getString(R.string.tppa_requires_mount) }
        check(!mountModule.mountBusy.value && !mountModule.motionState.value.isActive &&
            !remoteActive() && !_isRecording.value && !_recordingFinalizing.value &&
            !guideOwnsCamera() && !_focusAssistEnabled.value &&
            !planetTracking.enabled && solarRecordingCadence == null &&
            !stacking.calibration.state.value.busy && !auxiliaryCaptureOwned.get() &&
            stacking.live.state.value.phase in setOf(LiveStackPhase.EMPTY, LiveStackPhase.CLOSED) &&
            !synchronized(guideOperationLock) { guideUsesPhysicalCamera(cameraManager.activeCamera) }) {
            app.getString(R.string.sse_main_camera_busy)
        }
    }

    internal suspend fun movePolarRaBy(distance: Double, east: Boolean, rate: Double) {
        requirePolarWorkflowAvailable(motorized = true)
        mountModule.movePolarRaBy(distance, east, rate)
    }

    fun moveMountRaBy(distanceDeg: Double, east: Boolean, rateDegPerSec: Double) {
        if (remoteActive()) {
            if (!distanceDeg.isFinite() || !rateDegPerSec.isFinite() || distanceDeg <= 0.0 || rateDegPerSec <= 0.0) return
            remoteSubmit(RemoteCommand.MoveMountRaBy(
                distanceDeg = distanceDeg.coerceIn(0.1, 90.0),
                east = east,
                rateDegPerSec = rateDegPerSec.coerceIn(0.1, 20.0)
            ))
            return
        }
        if (centeringReserved) {
            _statusMessage.value = app.getString(R.string.field_mount_equipment_busy)
            return
        }
        stopGuideOperations()
        if (guideTasks.busy) {
            _statusMessage.value = app.getString(R.string.guide_operation_busy)
            return
        }
        mountModule.moveMountRaBy(distanceDeg, east, rateDegPerSec)
    }
    fun stopMountRaMove() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StopMountRaMove)
            return
        }
        mountModule.stopMountRaMove()
    }
    suspend fun ensureMountTracking() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.EnsureMountTracking)
            return
        }
        mountModule.ensureMountTracking()
    }
    fun stopMountMotion() {
        if (remoteActive()) {
            _mountStopSignal.value += 1L
            remoteClient.stopMountMotion()
            return
        }
        // Install the pause revision before either a signal observer or job cancellation
        // can report MountMotionStopped. Manual pad release has its own token.
        initializedSequenceRuntime()?.takeIf { it.running() }?.pauseForMountStop()
        _mountStopSignal.update { it + 1L }
        stopLocalFocusMotion()
        mountModule.stopMountMotion()
        // The global mount stop disarms corrections; the camera can finish the same clip.
        planetTracking.leaveCapture()
        stopGuideOperations()
        _guideStatus.value = app.getString(R.string.guiding_stopped)
    }
    /** Bind release to the pressed pad, route and motion even if the workspace changes. */
    internal fun holdSkyMove(direction: MountDirection): () -> Unit {
        val token = "sky-${java.util.UUID.randomUUID()}"
        if (remoteActive()) {
            remoteClient.startMountManualMove(direction, token = token)
            return { remoteClient.stopMountManualMove(token) }
        }
        mountModule.startMountManualMove(direction, token)
        return { mountModule.releaseManualHold(token) }
    }
    fun startRemoteMountManualMove(direction: MountDirection, ownerToken: String) =
        mountModule.startMountManualMove(direction, ownerToken)
    fun releaseRemoteMountManualMove(ownerToken: String) = mountModule.releaseManualHold(ownerToken)
    internal fun holdSolarManualMove(direction: MountDirection, ownerToken: String, raOnly: Boolean) {
        val rate = mountModule.mountSlewRate.value
        val tracking = mountModule.mountTrackingRate.value
        if ((raOnly && direction != MountDirection.EAST && direction != MountDirection.WEST) ||
            !mountModule.canSolarSweep || tracking != MountTrackingRate.SOLAR ||
            SolarSweepRate.entries.none { it.mountRate == rate }
        ) {
            FileLogger.w(TAG, "Solar manual hold blocked: direction=$direction tracking=$tracking rate=R${rate.index} mount=${mountModule.canSolarSweep}")
            return
        }
        FileLogger.i(TAG, "Solar manual hold requested: direction=$direction rate=R${rate.index}")
        mountModule.startMountManualMove(direction, ownerToken)
    }
    internal fun releaseSolarManualMove(ownerToken: String) = mountModule.releaseManualHold(ownerToken)
    fun setMountSlewRate(rate: MountSlewRate) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetMountRate(rate))
            return
        }
        mountModule.setMountSlewRate(rate)
    }
    fun setMountTracking(enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetMountTracking(enabled))
            return
        }
        mountModule.setMountTracking(enabled)
    }
    fun setMountTrackingRate(rate: MountTrackingRate) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetMountTrackingRate(rate))
            return
        }
        mountModule.setMountTrackingRate(rate)
    }
    fun goMountHome() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.GoMountHome)
            return
        }
        mountModule.goMountHome()
    }
    fun setMountHomeHere() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetMountHome)
            return
        }
        mountModule.setMountHomeHere()
    }
    fun readMountCoordinates() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ReadMountCoordinates)
            return
        }
        mountModule.readMountCoordinates()
    }
    fun connectCamera(index: Int = 0) {
        if (remoteActive()) {
            availableMainCameras.value.firstOrNull { it.index == index }?.let { choice ->
                remoteSubmit(RemoteCommand.ConnectMainCamera(choice.serialNumber))
            }
            return
        }
        openPrimaryCamera(index = index)
    }

    private fun openPrimaryCamera(index: Int = 0, serial: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            cameraOpenMutex.withLock {
                synchronized(guideOperationLock) {
                    if (remoteActive() || centeringReserved || primaryOpening || guideOpening) {
                        _statusMessage.value = app.getString(R.string.wfa_capture_busy)
                        return@launch
                    }
                    primaryOpening = true
                }
                try {
                    if (serial == null) {
                        _statusMessage.value = app.getString(R.string.connecting)
                        cameraManager.openCamera(index) { admitCamera(it, guide = false) }
                    } else {
                        _statusMessage.value = app.getString(R.string.connecting_serial, serial)
                        cameraManager.openCameraBySn(serial) { admitCamera(it, guide = false) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.e(TAG, "connectCamera failed", e)
                    _statusMessage.value = app.getString(R.string.generic_error_detail, e.message.orEmpty())
                } finally {
                    synchronized(guideOperationLock) { primaryOpening = false }
                }
            }
        }
    }

    fun connectCameraBySn(sn: String) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ConnectMainCamera(sn))
            return
        }
        openPrimaryCamera(serial = sn)
    }

    fun switchMainCamera(sn: String) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SwitchMainCamera(sn))
            return
        }
        when (connectionState.value) {
            is ConnectionState.Connected,
            is ConnectionState.Connecting,
            is ConnectionState.Enumerating -> disconnectCamera()
            else -> Unit
        }
        connectCameraBySn(sn)
    }

    fun requestConnect() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ScanMainCameras)
            _showDevicePicker.value = true
            return
        }
        cameraManager.enumerateDevices()
        _showDevicePicker.value = true
    }

    fun scanMainCameras() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ScanMainCameras)
            return
        }
        cameraManager.enumerateDevices()
    }

    /** Manual, session-only demo; never replaces an active or pending real connection. */
    fun startSimulatedCamera() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StartSimulatedCamera)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (!cameraManager.openSimulatedCamera(app.getString(R.string.sim_camera_name))) {
                _statusMessage.value = app.getString(R.string.sim_camera_disconnect_first)
            }
        }
    }

    fun stopSimulatedCamera() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StopSimulatedCamera)
            return
        }
        if (cameraManager.activeCamera is SimulatedCamera) disconnectCamera()
    }

    fun disconnectCamera() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.DisconnectMainCamera)
            return
        }
        if (_virtualObservation.value != null) { stopVirtualObservation(); return }
        invalidatePreviewRun()
        cancelPendingFrameSnapshot("camera_disconnected")
        clearDisplayedScienceFrame()
        stopLocalRecording()
        stopExposureTimer()
        previewPipeline.stop()
        cameraManager.closeCamera()
        _previewBitmap.value = null
        _statusMessage.value = app.getString(R.string.disconnected)
    }

    fun showGuideDevicePicker() { _showGuideDevicePicker.value = true }
    fun hideGuideDevicePicker() { _showGuideDevicePicker.value = false }
    fun scanAndShowGuideDevicePicker() {
        if (remoteActive()) remoteSubmit(RemoteCommand.ScanGuideCameras)
        else guideCameraManager.enumerateDevices()
        _showGuideDevicePicker.value = true
    }
    fun scanGuideCameras() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ScanGuideCameras)
            return
        }
        guideCameraManager.enumerateDevices()
    }

    fun camerasAvailableToMain(devices: List<DeviceEntry>): List<DeviceEntry> =
        devices.filter { cameraConflict(it, guide = false) == null }

    fun camerasAvailableToGuide(devices: List<DeviceEntry>): List<DeviceEntry> =
        devices.filter { cameraConflict(it, guide = true) == null }

    // The manager passes the actual entry after enumeration, under cameraOpenMutex.
    private fun admitCamera(entry: DeviceEntry, guide: Boolean): Boolean {
        val conflict = cameraConflict(entry, guide) ?: return true
        (if (guide) _guideStatus else _statusMessage).value = app.getString(conflict)
        return false
    }

    private fun cameraConflict(entry: DeviceEntry, guide: Boolean): Int? {
        val other = if (guide) cameraManager else guideCameraManager
        val otherBrand = activeCameraBrand(other)
        val sameSerial = (entry.usbDevice == null || other.claimedUsbDevice == null) &&
            CameraSessionIsolation.matchesSerial(entry, otherBrand, other.activeCamera?.cameraInfo?.serialNumber)
        return when {
            other.holdsUsbDevice(entry.usbDevice) || sameSerial ->
                if (guide) R.string.select_different_guide_camera else R.string.camera_in_use_as_guide
            CameraSessionIsolation.incompatible(entry.brand, otherBrand) -> R.string.wfa_sdk_single_camera
            else -> null
        }
    }

    private fun activeCameraBrand(manager: DahengCameraManager): CameraBrand? = when (manager.activeCamera) {
        is DahengCamera -> CameraBrand.DAHENG
        is com.indigo.mobileobservatory.camera.toupcam.ToupcamCamera -> CameraBrand.TOUPCAM
        is com.indigo.mobileobservatory.camera.qhyccd.QhyCamera -> CameraBrand.QHY
        is com.indigo.mobileobservatory.camera.zwo.ZwoAsiCamera -> CameraBrand.ZWO
        is PlayerOneCamera -> CameraBrand.PLAYERONE
        is com.indigo.mobileobservatory.camera.uvc.UvcCamera -> CameraBrand.UVC
        else -> manager.devices.value.firstOrNull { manager.holdsUsbDevice(it.usbDevice) }?.brand
    }

    private fun updateGuideCameraGeometry(cam: Camera) {
        _guideReferenceReady.value = cam.isOpen.value && cam.sciencePixelTraits != null &&
            !cam.currentPixelFormat.isRgb && !cam.requiresHighBitScienceCapture
        val info = cam.cameraInfo ?: return
        _guideCameraGeometry.value = info.pixelSizeUm?.takeIf { it > 0 && it.isFinite() }?.let {
            com.indigo.mobileobservatory.astro.ConnectedOpticsGeometry.fromSensorRoi(it, info.sensorWidth,
                info.sensorHeight, cam.currentRoi, cam.roiSensorScale, CameraReferenceIdentity.of(cam),
                info.opticalCenterX, info.opticalCenterY)
        }
    }

    fun requestGuideConnect() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ScanGuideCameras)
            _showGuideDevicePicker.value = true
            return
        }
        val listed = guideCameraManager.devices.value
        val devs = camerasAvailableToGuide(listed)
        when {
            listed.isEmpty() -> {
                pendingGuideConnect = true
                guideCameraManager.enumerateDevices()
            }
            devs.isEmpty() -> {
                pendingGuideConnect = false
                _guideStatus.value = app.getString(R.string.select_different_guide_camera)
                _showGuideDevicePicker.value = true
            }
            devs.size == 1 -> {
                connectGuideCameraBySn(devs[0].serialNumber)
            }
            else -> {
                _showGuideDevicePicker.value = true
            }
        }
    }

    fun connectGuideCameraBySn(sn: String) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ConnectGuideCamera(sn))
            return
        }
        val generation = synchronized(guideOperationLock) { guideGeneration }
        viewModelScope.launch(Dispatchers.IO) {
            cameraOpenMutex.withLock {
                synchronized(guideOperationLock) {
                    if (remoteActive() || generation != guideGeneration || primaryOpening || guideCaptureBlocked() ||
                        guideOwnsCamera() || pendingGuideSettings > 0) {
                        _guideStatus.value = app.getString(R.string.wfa_capture_busy)
                        return@launch
                    }
                    guideOpening = true
                }
                try {
                    guideGainWriteMutex.withLock {
                        synchronized(guideOperationLock) { if (generation != guideGeneration) return@launch }
                        _guideStatus.value = app.getString(R.string.connecting_guide_serial, sn)
                        guideCameraManager.openCameraBySn(sn) { admitCamera(it, guide = true) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.e(TAG, "connectGuideCameraBySn failed", e)
                    _guideStatus.value = app.getString(R.string.guide_camera_error_detail, e.message.orEmpty())
                } finally {
                    synchronized(guideOperationLock) { guideOpening = false }
                }
            }
        }
    }

    fun disconnectGuideCamera() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.DisconnectGuideCamera)
            return
        }
        if (_virtualObservation.value != null) { stopVirtualObservation(); return }
        val lease = synchronized(guideOperationLock) {
            if (guideClosing) return
            guideClosing = true
            guideGeneration++
            guideAcquisition.requested = false
            auxiliaryCenterLease?.also { it.cameraLost() }
        }
        stopGuideOperations(invalidateCalibration = true)
        val capture = auxiliaryCaptureJob
        capture?.cancel(CancellationException("Auxiliary camera disconnected"))
        auxiliaryCollector.get()?.fail()
        _guideCameraGeometry.value = null
        _guideReferenceReady.value = false
        _guideRunning.value = false
        guidePreviewPipeline.stop()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Neither cleanup can join while holding the SDK mutex: preview
                // restoration and an in-flight guide pulse may still need it.
                lease?.retireForReplacement()
                capture?.join()
                guideGainWriteMutex.withLock {
                    guideAcquisition.requested = false
                    runCatching { guideCameraManager.activeCamera?.stopCapture() }
                    guideCameraManager.closeCamera()
                }
            } finally {
                synchronized(guideOperationLock) { guideClosing = false }
            }
        }
        _guidePreviewBitmap.value = null
        _guideStar.value = null
        _guideStars.value = emptyList()
        _guideReferenceStar.value = null
        _guideReferenceStars.value = emptyList()
        _guideCorrection.value = null
        _guideCalibrating.value = false
        _guideStatus.value = app.getString(R.string.guide_camera_disconnected)
    }

    private fun refreshGuideReadout(cam: Camera) {
        _guideReadoutMode.value = cam.currentReadoutMode
        _guideReadoutModes.value = cam.supportedReadoutModes
        val native = cam as? com.indigo.mobileobservatory.camera.CameraNativeReadoutModeCapable
        _guideNativeReadoutModes.value = native?.supportedNativeReadoutModes.orEmpty()
        _guideNativeReadoutId.value = native?.currentNativeReadoutModeId.orEmpty()
        _guidePixelFormat.value = cam.currentPixelFormat
        _guideSupportedPixelFormats.value = cam.supportedPixelFormats.filterNot { it.isRgb }
        _guideGainCapability.value = cam.gainCapability
        _guideGain.value = cam.currentGain
        _guideExposureUs.value = cam.currentExposureUs
    }

    fun setGuideReadoutMode(mode: com.indigo.mobileobservatory.camera.ReadoutMode) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideReadoutMode(mode.name))
            return
        }
        applyGuideSettings(invalidateCalibration = true) { cam ->
            require(cam != null && mode in cam.supportedReadoutModes)
            cam.setReadoutMode(mode)
            check(cam.currentReadoutMode == mode) { "Readout mode read-back failed" }
        }
    }

    fun setGuideNativeReadoutMode(id: String) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideNativeReadoutMode(id))
            return
        }
        applyGuideSettings(invalidateCalibration = true) { cam ->
            val native = cam as? com.indigo.mobileobservatory.camera.CameraNativeReadoutModeCapable ?: error("Readout mode unavailable")
            check(native.setNativeReadoutMode(id) && native.currentNativeReadoutModeId == id) { "Readout mode read-back failed" }
        }
    }

    fun setGuideExposureRunning(enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideExposureRunning(enabled))
            return
        }
        val cam = synchronized(guideOperationLock) {
            if (!enabled && centeringReserved) {
                guideAcquisition.requested = false
                auxiliaryCenterLease?.cancel()
                return
            }
            if (guideCaptureBlocked()) { _guideStatus.value = app.getString(R.string.wfa_capture_busy); return }
            guideAcquisition.requested = enabled
            if (!enabled) stopGuideOperations()
            (guideCameraManager.activeCamera ?: return).also { pendingGuideWrites.add(it) }
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                guideAcquisition.reconcile(cam)
                if (!guideAcquisition.requested) _guideStatus.value = app.getString(R.string.gw_exposure_stopped)
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) {
                _guideExposing.value = cam.isCapturing.value
                _guideStatus.value = app.getString(R.string.guide_camera_error_detail, failure.message.orEmpty())
            } finally {
                finishGuideWrite(cam)
            }
        }
    }

    fun autoSelectGuideStar() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.AutoSelectGuideStar)
            return
        }
        synchronized(guideOperationLock) {
            if (guideCaptureBlocked() || _guideRunning.value || _guideCalibrating.value ||
                _guideAutoStarting.value || pendingGuideSettings > 0 || guideTasks.busy) {
                _guideStatus.value = app.getString(R.string.guide_operation_busy); return
            }
            val candidates = _guideStars.value
            val star = guideModule.autoSelectStar(candidates)
            FileLogger.i("GuideSelect", "Auto selected=$star candidates=${candidates.size} " +
                "top=${candidates.take(6)} gain=${_guideGain.value} exposureUs=${_guideExposureUs.value} " +
                "format=${_guidePixelFormat.value} frame=${_guideDisplayFrame.value?.sequence}")
            if (star == null) {
                _guideStatus.value = app.getString(R.string.no_guide_stars_detected); return
            }
            applyGuideStarSelection(star, candidates)
        }
    }

    fun startGuiding() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StartGuiding)
            return
        }
        synchronized(guideOperationLock) {
            if (mountModule.stopUnconfirmed()) {
                _guideStatus.value = app.getString(R.string.aux_center_stop_unknown); return
            }
            if (mountModule.motionState.value.type == MountMotionType.PLANET_TRACKING) {
                _guideStatus.value = app.getString(R.string.guide_operation_busy); return
            }
            if (_guideRunning.value || _guideCalibrating.value || _guideAutoStarting.value ||
                guideCaptureBlocked() || pendingGuideSettings > 0 || guideTasks.busy) {
                _guideStatus.value = app.getString(R.string.guide_operation_busy); return
            }
            val selected = _guideReferenceStar.value ?: run {
                _guideStatus.value = app.getString(R.string.gw_select_star_first); return
            }
            if (!_guideExposing.value || !guideAcquisition.requested) {
                _guideStatus.value = app.getString(R.string.gw_start_exposure_first); return
            }
            if (guideCameraManager.activeCamera == null) {
                _guideStatus.value = app.getString(R.string.connect_guide_camera_first); return
            }
            if (!mountModule.isConnected) { _guideStatus.value = app.getString(R.string.connect_mount_before_guiding); return }
            if (mountModule.mountAccessMode.value != com.indigo.mobileobservatory.mount.MountAccessMode.READ_WRITE) {
                _guideStatus.value = app.getString(R.string.guide_mount_read_only); return
            }
            _guideAutoStarting.value = true
            val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
                try {
                    val startupContext = currentCoroutineContext()
                    val stars = awaitGuideStars(afterSequence = guideMeasurements.boundary(), notBeforeMs = android.os.SystemClock.elapsedRealtime())
                    val owner = checkNotNull(startupContext[Job])
                    synchronized(guideOperationLock) {
                        startupContext.ensureActive()
                        if (guideAutoStartJob !== owner || _guideRunning.value || _guideCalibrating.value ||
                            remoteActive()) return@launch
                        val primary = guideModule.matchStar(selected, stars) ?: run {
                            _guideStatus.value = app.getString(R.string.guide_star_lost)
                            return@launch
                        }
                        applyGuideStarSelection(primary, stars)
                        val calibration = _guideCalibration.value
                        if (_guideCalibrationState.value != GuideCalibrationState.COMPLETE || calibration == null ||
                            guideModule.projectError(calibration, 0f, 0f) == null) {
                            startLocalGuideCalibration(owner)
                        }
                    }
                    while (_guideCalibrating.value || guideTasks.busy) delay(50)
                    synchronized(guideOperationLock) {
                        startupContext.ensureActive()
                        if (guideAutoStartJob !== owner || _guideRunning.value || _guideCalibrating.value ||
                            remoteActive() || _guideCalibrationState.value != GuideCalibrationState.COMPLETE) return@launch
                        _guideAutoStarting.value = false
                        guideAutoStartJob = null
                        setGuideRunning(true)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    val owner = currentCoroutineContext()[Job]
                    synchronized(guideOperationLock) {
                        if (guideAutoStartJob === owner && !_guideRunning.value) {
                            _guideStatus.value = app.getString(R.string.gw_start_failed, failure.message.orEmpty())
                        }
                    }
                } finally {
                    val completedJob = currentCoroutineContext()[Job]
                    synchronized(guideOperationLock) {
                        if (guideAutoStartJob === completedJob) {
                            _guideAutoStarting.value = false
                            guideAutoStartJob = null
                        }
                    }
                }
            }
            guideAutoStartJob = job
            job.start()
        }
    }

    fun selectGuideStar(x: Float, y: Float) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SelectGuideStar(x, y))
            return
        }
        synchronized(guideOperationLock) {
            if (_guideRunning.value || _guideCalibrating.value || _guideAutoStarting.value || guideCaptureBlocked() ||
                pendingGuideSettings > 0 || guideTasks.busy) {
                _guideStatus.value = app.getString(R.string.guide_operation_busy); return
            }
            val nearest = _guideStars.value.minByOrNull { hypot(it.x - x, it.y - y) }
                ?.takeIf { hypot(it.x - x, it.y - y) <= 30f }
            if (nearest == null) { _guideStatus.value = app.getString(R.string.no_guide_stars_detected); return }
            applyGuideStarSelection(nearest, _guideStars.value)
        }
    }

    private fun applyGuideStarSelection(star: GuideStar, stars: List<GuideStar>) {
        guideModule.resetTrackingQuality()
        _guideStar.value = star
        _guideReferenceStar.value = star
        _guideReferenceStars.value = guideModule.referenceStars(star, stars, _guideMultiStarEnabled.value)
        _guideCorrection.value = null
        resetGuideAlgorithmState()
        _guideDisplayFrame.value?.let { frame ->
            val displayed = guideModule.matchStar(star, frame.stars)
            _guideProfile.value = frame.profiles[displayed]
            _guideDisplayFrame.value = frame.copy(primary = displayed, profile = _guideProfile.value)
        }
        _guideStatus.value = app.getString(R.string.guide_lock_set, _guideReferenceStars.value.size)
    }

    fun setGuideExposure(us: Float) = setGuideExposure(us, onlyIfIdle = false)

    internal fun setGuideExposure(us: Float, onlyIfIdle: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideExposure(us))
            return
        }
        val requestedUs = us.coerceIn(50_000f, 5_000_000f)
        applyGuideSettings(onlyIfIdle = onlyIfIdle) { cam ->
            cam?.setExposureTime(requestedUs)
            _guideExposureUs.value = cam?.currentExposureUs ?: requestedUs
            prefs.edit().putFloat("guide_exposure_us", _guideExposureUs.value).apply()
        }
    }

    fun setGuideGain(value: Float) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideGain(value))
            return
        }
        applyGuideSettings { cam ->
            cam ?: return@applyGuideSettings
            cam.setGain(value)
            _guideGain.value = cam.currentGain
            _guideGainCapability.value = cam.gainCapability
        }
    }

    fun setGuidePixelFormat(format: PixelFormat) = setGuidePixelFormat(format, onlyIfIdle = false)

    internal fun setGuidePixelFormat(format: PixelFormat, onlyIfIdle: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuidePixelFormat(format.name))
            return
        }
        applyGuideSettings(invalidateCalibration = true, onlyIfIdle = onlyIfIdle) { cam ->
            require(cam != null && !format.isRgb && format in cam.supportedPixelFormats)
            cam.setPixelFormat(format)
            check(cam.currentPixelFormat == format) { "Pixel format read-back failed" }
            _guidePixelFormat.value = cam.currentPixelFormat
        }
    }

    // Per-frame auxiliaryCaptureOwned is released between rounds. The same task must keep
    // the camera and all motion-sensitive work reserved until its final preview cleanup.
    @Volatile private var auxiliaryCenterLease: AuxiliaryCenterLease? = null
    @Volatile private var phoneCenterOwner: String? = null
    private val centeringReserved get() = auxiliaryCenterLease != null || phoneCenterOwner != null
    private var guideCorrectionBoundary = -1L // Under guideOperationLock.

    private fun auxiliaryCenterAvailable(camera: Camera, handoff: Boolean, sequenceOwner: String?): Boolean = try {
        requireAuxiliaryCenterAvailable(camera, handoff, sequenceOwner)
        true
    } catch (_: IllegalStateException) {
        false
    }

    // Lock order matches withSolarCapture. Never wait for a coroutine or an SDK mutex here.
    private inline fun <T> withCenterAdmission(block: () -> T): T =
        synchronized(recordingLifecycleLock) { synchronized(guideOperationLock) { block() } }

    private fun requireCenterEquipment(camera: Camera?, sequenceOwner: String?) {
        check(!mountModule.stopUnconfirmed()) { app.getString(R.string.aux_center_stop_unknown) }
        check(!remoteActive()) { app.getString(R.string.wfp_configuration_changed) }
        if (camera != null) {
            check(guideCameraManager.activeCamera === camera && camera.isOpen.value &&
                guideCameraManager.connectionState.value is ConnectionState.Connected) { app.getString(R.string.wfa_camera_changed) }
            check(!isGuideCamera(cameraManager.activeCamera, camera)) { app.getString(R.string.select_different_guide_camera) }
        }
        check(!guideOpening && !primaryOpening && !guideClosing && pendingGuideSettings == 0 && !_guideGainWriteInProgress.value &&
            pendingPrimaryWrites.isEmpty() && pendingCaptureChanges.get() == 0 &&
            !_gainWriteInProgress.value && !_cameraCfaApplying.value && !binningSwitching && !_roiApplying.value) {
            app.getString(R.string.wfa_wait_settings)
        }
        check(primaryCaptureOwner.get() == null && frameSnapshots.currentState == null && !dslrStillBusy.get() &&
            !_isRecording.value && !_recordingFinalizing.value && recordingWriteSession == null &&
            currentRecordingFile == null && !solarCaptureOwned && solarRecordingCadence == null &&
            !planetTracking.enabled && !_focusAssistEnabled.value && !autofocusProgress.value.running &&
            !stacking.calibration.state.value.busy && stacking.live.state.value.phase in setOf(LiveStackPhase.EMPTY, LiveStackPhase.CLOSED) &&
            ((sequenceOwner != null) == (SequenceFeature.ENABLED && sequenceRuntime.running())) && !mainPushSampling.get() &&
            (cameraManager.activeCamera == null || autoExposureController.mode == AutoExposureMode.OFF)) {
            app.getString(R.string.field_mount_equipment_busy)
        }
    }

    private fun requireAuxiliaryCenterAvailable(camera: Camera, handoff: Boolean, sequenceOwner: String?) = withCenterAdmission {
        requireCenterEquipment(camera, sequenceOwner)
        check(!guideCaptureBlocked()) { app.getString(R.string.wfa_capture_busy) }
        check(!_guideCalibrating.value && !_guideAutoStarting.value && pendingDitherSince == null &&
            _guideRunning.value == handoff && (handoff || !guideTasks.busy)) {
            app.getString(R.string.field_mount_equipment_busy)
        }
        // An active correction owns the SDK mutex and briefly suspends the stream itself.
        val pulsing = handoff && guideTasks.busy
        check(guideAcquisition.requested && (pulsing || camera.isCapturing.value)) {
            app.getString(R.string.wfa_resume_auxiliary)
        }
        if (handoff) {
            check(!guideStarLost && (pulsing || guideLocked()) && _guideReferenceStar.value != null &&
                _guideCalibrationState.value == GuideCalibrationState.COMPLETE && _guideCalibration.value != null) {
                app.getString(R.string.guide_operation_busy)
            }
        }
        val exposure = camera.currentExposureUs
        val temporary = GuideHandoff.temporaryExposureUs(exposure, handoff)
        check(exposure.isFinite() && exposure > 0 && (handoff || exposure in GuideHandoff.SOLVE_EXPOSURE_US) &&
            (temporary == null || temporary in camera.exposureRange.min..camera.exposureRange.max)) {
            app.getString(R.string.wfa_exposure_range)
        }
    }

    private suspend fun borrowAuxiliaryCenter(camera: Camera, handoff: Boolean, sequenceOwner: String?): AuxiliaryCenterLease {
        val owner = currentCoroutineContext()
        val lease = withCenterAdmission {
            owner.ensureActive()
            requireAuxiliaryCenterAvailable(camera, handoff, sequenceOwner)
            val loan = GuideHandoff(camera, handoff, guideAcquisition) { guideCameraManager.activeCamera }
            val reserved = AuxiliaryCenterLease(loan, owner[Job], sequenceOwner)
            if (handoff) {
                // Closing admission and disarming the loop is atomic. Cancel and join outside
                // both locks so the active SDK job can finish its physical stop and restart.
                stopGuideOperations(cancelPulses = false)
                _guideStatus.value = app.getString(R.string.guiding_stopped)
            }
            // Even a manually selected, idle reference belongs to the old field.
            _guideReferenceStar.value = null
            _guideReferenceStars.value = emptyList()
            _guideCorrection.value = null
            auxiliaryCenterLease = reserved
            reserved
        }
        try {
            check(withContext(Dispatchers.IO) { lease.loan.prepare(guideTasks) }) {
                app.getString(R.string.wfa_resume_auxiliary)
            }
            lease.checkActive()
            return lease
        } catch (failure: Throwable) {
            withContext(NonCancellable) { lease.release() }
            throw failure
        }
    }

    private inner class AuxiliaryCenterLease(val loan: GuideHandoff, private val owner: Job?, private val sequenceOwner: String?) {
        private val mountGeneration = mountModule.connectionGeneration
        private val mountRevision = mountModule.modelRevision.value
        private val stopSignal = _mountStopSignal.value
        private val calibration = _guideCalibration.value
        private val rate = _guideRateSidereal.value
        private val focalLength = _guideFocalLength.value
        private val reverseRa = _guideReverseRa.value
        private val reverseDec = _guideReverseDec.value
        private var resumeAllowed = loan.guiding
        private var recoveredStar: GuideStar? = null
        private var recoveredFrame: com.indigo.mobileobservatory.guide.GuideMeasurement? = null

        fun disarm() { resumeAllowed = false }

        fun cancel() {
            synchronized(guideOperationLock) { disarm() }
            owner?.cancel(CancellationException("Auxiliary preview stopped"))
        }

        fun cameraLost() {
            loan.invalidate()
            cancel()
        }

        suspend fun retireForReplacement() {
            cameraLost()
            owner?.join()
        }

        private fun ownsSession() = auxiliaryCenterLease === this && owner?.isCancelled != true &&
            _mountStopSignal.value == stopSignal && mountModule.connectionGeneration == mountGeneration &&
            mountModule.modelRevision.value == mountRevision &&
            mountModule.isConnected && mountModule.mountAccessMode.value == MountAccessMode.READ_WRITE &&
            !mountModule.motionState.value.isStopping && !mountModule.stopUnconfirmed() && !remoteActive()

        fun checkActive() = withCenterAdmission {
            check(ownsSession() && loan.ready()) { app.getString(R.string.wfa_camera_changed) }
            requireCenterEquipment(loan.camera, sequenceOwner)
            check(!guideOwnsCamera() && (!auxiliaryCaptureOwned.get() || auxiliaryOrSolarCamera === loan.camera)) {
                app.getString(R.string.field_mount_equipment_busy)
            }
        }

        private fun calibrationMatches() = calibration != null && _guideCalibration.value === calibration &&
            _guideCalibrationState.value == GuideCalibrationState.COMPLETE && _guideRateSidereal.value == rate &&
            _guideFocalLength.value == focalLength && _guideReverseRa.value == reverseRa &&
            _guideReverseDec.value == reverseDec

        private suspend fun restore(): Boolean = withContext(Dispatchers.IO) {
            try {
                loan.restorePreview()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _guideStatus.value = app.getString(R.string.guide_camera_error_detail, failure.message.orEmpty())
                false
            }
        }

        /** Called only after the last verified capture has released its collector. Keep all
         * corrections inhibited while measuring the new star field, including on timeout. */
        suspend fun resumeGuiding(): Boolean {
            if (!loan.guiding) return true
            if (!restore()) return false
            checkActive()
            return try {
                verifyNewLock()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _guideStatus.value = app.getString(R.string.gw_start_failed, failure.message.orEmpty())
                false
            }
        }

        private suspend fun verifyNewLock(): Boolean {
            val activeCalibration = synchronized(guideOperationLock) {
                if (!resumeAllowed) return false
                if (calibration == null || !calibrationMatches() || guideModule.projectError(calibration, 0f, 0f) == null) {
                    _guideStatus.value = app.getString(R.string.calibrate_before_guiding)
                    return false
                }
                calibration
            }
            val started = android.os.SystemClock.elapsedRealtime()
            var boundary = guideMeasurements.boundary()
            val exposureMs = (loan.camera.currentExposureUs / 1000f).roundToInt().coerceAtLeast(1)
            val relock = GuideRelock(guideModule, started, _guideMultiStarEnabled.value, exposureMs,
                _guideMinMovePx.value, _guideDecMinMovePx.value)
            val success = withTimeoutOrNull(exposureMs * 8L + 5_000L) {
                while (recoveredStar == null) {
                    currentCoroutineContext().ensureActive()
                    val frame = guideMeasurements.fresh(boundary, started)
                    synchronized(guideOperationLock) {
                        if (!ownsSession() || !resumeAllowed || !calibrationMatches() || !loan.ready()) {
                            return@withTimeoutOrNull false
                        }
                        if (frame != null && guideMeasurementIsFresh(frame)) {
                            boundary = frame.sequence
                            val star = relock.accept(frame) { error, primary, timestamp ->
                                solveGuideCorrection(activeCalibration, error.x, error.y, timestamp, primary)
                            }
                            if (star != null) {
                                recoveredStar = star
                                recoveredFrame = frame
                                return@withTimeoutOrNull true
                            }
                        }
                    }
                    delay(50)
                }
                true
            } == true
            if (!success) synchronized(guideOperationLock) {
                if (ownsSession() && resumeAllowed) _guideStatus.value = app.getString(
                    if (calibrationMatches()) R.string.gw_select_star_first else R.string.calibrate_before_guiding)
            }
            return success
        }

        suspend fun release() {
            if (auxiliaryCenterLease !== this) return
            var restored = false
            try {
                // STOP during a pulse must drain the pulse even before prepare() was scheduled.
                if (loan.guiding && guideTasks.busy) guideTasks.cancelAndJoin()
                restored = recoveredStar != null && loan.ready() || restore()
                if (!restored && guideCameraManager.activeCamera === loan.camera && loan.camera.isOpen.value &&
                    guideAcquisition.requested && ownsSession()) {
                    _guideExposureUs.value = loan.camera.currentExposureUs
                    _guideStatus.value = app.getString(R.string.autofocus_preview_failed)
                }
            } finally {
                synchronized(guideOperationLock) {
                    if (auxiliaryCenterLease === this) {
                        try {
                            val frame = recoveredFrame
                            val star = recoveredStar
                            if (restored && resumeAllowed && ownsSession() && calibrationMatches() &&
                                frame != null && star != null && loan.ready() && guideMeasurementIsFresh(frame)) {
                                applyGuideStarSelection(star, frame.stars)
                                clearGuideHistory()
                                guideCorrectionBoundary = guideMeasurements.boundary()
                                guideRunToken = Any()
                                guideSettleSince = null // GuideRelock just verified three fresh corrections.
                                guideStarLost = false
                                _guideStatus.value = app.getString(R.string.guiding)
                                _guideRunning.value = true
                            }
                        } finally {
                            auxiliaryCenterLease = null
                        }
                    }
                }
            }
        }
    }

    // Read under guideOperationLock, including pending auto-start and physical pulse cleanup.
    private fun guideOwnsCamera() = _guideRunning.value || _guideCalibrating.value || _guideAutoStarting.value || guideTasks.busy

    private fun isGuideCamera(primary: Camera?, guide: Camera? = guideCameraManager.activeCamera): Boolean {
        if (primary == null || guide == null) return false
        if (guide === primary) return true
        if (primary === cameraManager.activeCamera && guide === guideCameraManager.activeCamera && cameraManager.claimedUsbDevice != null &&
            guideCameraManager.claimedUsbDevice != null) {
            return guideCameraManager.holdsUsbDevice(cameraManager.claimedUsbDevice)
        }
        return CameraReferenceIdentity.of(guide) == CameraReferenceIdentity.of(primary)
    }

    // Both directions of admission share guideOperationLock. Capture holds the actual device
    // until its finally block, even if the active camera in the manager changes meanwhile.
    private fun guideUsesPhysicalCamera(camera: Camera?, includeGuidePreview: Boolean = true) =
        pendingGuideWrites.any { isGuideCamera(camera, it) } ||
            (isGuideCamera(camera) && (guideOwnsCamera() || (includeGuidePreview && guideAcquisition.requested)))

    private fun tryClaimPrimaryCapture(camera: Camera): Boolean = synchronized(guideOperationLock) {
        !centeringReserved && !guideUsesPhysicalCamera(camera) && !isGuideCamera(camera, auxiliaryOrSolarCamera) &&
            pendingPrimaryWrites.none { isGuideCamera(camera, it) } && primaryCaptureOwner.compareAndSet(null, camera)
    }

    private fun guideCaptureBlocked(lease: AuxiliaryCenterLease? = null) =
        guideClosing || guideOpening || phoneCenterOwner != null || auxiliaryCenterLease !== lease || auxiliaryCaptureOwned.get() || isGuideCamera(primaryCaptureOwner.get()) ||
        pendingPrimaryWrites.any { isGuideCamera(it) }

    // Hold the reservation while waiting for the SDK mutex, through the acquisition restart.
    private fun reservePrimaryWrite(cam: Camera): String? = synchronized(guideOperationLock) {
        when {
            centeringReserved -> app.getString(R.string.field_mount_equipment_busy)
            guideUsesPhysicalCamera(cam) -> app.getString(R.string.capture_camera_in_use_by_guider)
            primaryCaptureOwner.get() != null || isGuideCamera(cam, auxiliaryOrSolarCamera) ->
                app.getString(R.string.polar_capture_busy)
            else -> {
                pendingPrimaryWrites.add(cam)
                null
            }
        }
    }

    private fun finishPrimaryWrite(cam: Camera) = synchronized(guideOperationLock) { pendingPrimaryWrites.remove(cam) }

    private fun finishGuideWrite(cam: Camera?) = synchronized(guideOperationLock) {
        if (cam != null) pendingGuideWrites.remove(cam)
        _guideGainWriteInProgress.value = pendingGuideSettings > 0
    }

    private fun applyGuideSettings(invalidateCalibration: Boolean = false, onlyIfIdle: Boolean = false, write: (Camera?) -> Unit) {
        val cam = synchronized(guideOperationLock) {
            if (onlyIfIdle && (guideOwnsCamera() || pendingGuideSettings > 0 || guideCaptureBlocked())) return
            if (guideCaptureBlocked()) {
                _guideStatus.value = app.getString(R.string.wfa_capture_busy); return
            }
            stopGuideOperations(invalidateCalibration)
            _guideReferenceStar.value = null
            _guideReferenceStars.value = emptyList()
            guideCameraManager.activeCamera?.also { pendingGuideWrites.add(it) }
        }
        invalidateAuxiliaryMotion()
        viewModelScope.launch(Dispatchers.IO) {
            if (cam != null) _guideGainWriteInProgress.value = true
            try {
                if (guideAcquisition.update(cam, write)) cam?.let {
                    refreshGuideReadout(it)
                    updateGuideCameraGeometry(it)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (t: Throwable) { _guideStatus.value = app.getString(R.string.guide_camera_error_detail, t.message.orEmpty()) }
            finally {
                finishGuideWrite(cam)
            }
        }
    }

    fun lockGuideStar() = synchronized(guideOperationLock) {
        if (_guideAutoStarting.value || _guideCalibrating.value || centeringReserved) return@synchronized
        if (_guideRunning.value) stopGuideOperations()
        val star = _guideStar.value
        if (star == null) {
            _guideStatus.value = app.getString(R.string.no_star_detected)
            return@synchronized
        }
        val refs = guideModule.referenceStars(star, _guideStars.value, _guideMultiStarEnabled.value)
        guideModule.resetTrackingQuality()
        _guideReferenceStar.value = star
        _guideReferenceStars.value = refs
        _guideCorrection.value = null
        resetGuideAlgorithmState()
        _guideStatus.value = app.getString(R.string.guide_lock_set, refs.size)
    }

    fun clearGuideLock() {
        stopGuideOperations()
        _guideReferenceStar.value = null
        _guideReferenceStars.value = emptyList()
        _guideCorrection.value = null
        resetGuideAlgorithmState()
        _guideStatus.value = app.getString(R.string.guide_lock_cleared)
    }

    fun guideLocked(): Boolean = _guideRunning.value && !guideStarLost &&
        !mountModule.stopUnconfirmed() && guideMeasurementIsFresh()

    private fun guideMeasurementIsFresh(
        measurement: com.indigo.mobileobservatory.guide.GuideMeasurement? = guideMeasurements.latest
    ): Boolean {
        measurement ?: return false
        return android.os.SystemClock.elapsedRealtime() - measurement.deliveredMs <= (_guideExposureUs.value / 1000).toLong() * 2 + 1500
    }

    private fun stopGuideOperations(invalidateCalibration: Boolean = false, cancelPulses: Boolean = true) = synchronized(guideOperationLock) {
        auxiliaryCenterLease?.disarm()
        pendingDitherSince = null
        guideModule.resetTrackingQuality()
        val starting = guideAutoStartJob
        guideAutoStartJob = null
        starting?.cancel()
        _guideAutoStarting.value = false
        _guideRunning.value = false
        _guideCalibrating.value = false
        guideStarLost = true
        if (cancelPulses) guideTasks.cancel()
        guideDitherOffset = 0f to 0f
        resetGuideAlgorithmState()
        guideDecBacklash.reset()
        if (_guideCalibrationState.value == GuideCalibrationState.RUNNING) {
            _guideCalibration.value = null
            _guideCalibrationState.value = GuideCalibrationState.IDLE
        }
        if (invalidateCalibration) {
            _guideCalibration.value = null
            _guideCalibrationState.value = GuideCalibrationState.IDLE
            _guideReferenceStar.value = null
            _guideReferenceStars.value = emptyList()
            guideMeasurements.forgetSamples()
        }
    }

    internal suspend fun ditherSequenceAndWait(radiusPx: Double) {
        require(radiusPx.isFinite() && radiusPx >= 0)
        if (radiusPx == 0.0) return
        val (previousOffset, started) = synchronized(guideOperationLock) {
            if (!guideLocked()) throw DeviceUnavailable("guide lock")
            val previous = guideDitherOffset
            val angle = Math.random() * 2.0 * Math.PI
            val radius = kotlin.math.sqrt(Math.random()) * radiusPx
            guideDitherOffset = (kotlin.math.cos(angle) * radius).toFloat() to (kotlin.math.sin(angle) * radius).toFloat()
            val now = android.os.SystemClock.elapsedRealtime()
            pendingDitherSince = now
            previous to now
        }
        try {
            awaitPendingDither(requireGuiding = true)
        } catch (cancelled: CancellationException) {
            synchronized(guideOperationLock) {
                if (pendingDitherSince == started && _guideRunning.value) {
                    guideTasks.cancel()
                    guideDitherOffset = previousOffset
                    resetGuideAlgorithmState()
                    pendingDitherSince = android.os.SystemClock.elapsedRealtime()
                }
            }
            throw cancelled
        }
    }

    internal suspend fun awaitPendingDither(requireGuiding: Boolean = false) {
        val deadline = android.os.SystemClock.elapsedRealtime() + maxOf(60_000L, (_guideExposureUs.value / 1000).toLong() * 8)
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            val settled = synchronized(guideOperationLock) {
                if (requireGuiding && !_guideRunning.value) throw DeviceUnavailable("guiding stopped")
                val started = pendingDitherSince ?: return
                val stable = !guideTasks.busy && (!_guideRunning.value || guideLocked() &&
                    com.indigo.mobileobservatory.guide.ditherHasSettled(
                        _guideHistory.value, started, _guideMinMovePx.value, _guideDecMinMovePx.value))
                if (stable) pendingDitherSince = null
                stable
            }
            if (settled) return
            delay(200)
        }
        if (requireGuiding && guideLocked()) error("Guide dither did not settle")
        throw DeviceUnavailable("Guide dither did not settle")
    }

    fun setGuideRunning(enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideRunning(enabled))
            return
        }
        synchronized(guideOperationLock) {
            if (enabled && _guideRunning.value) return
            if (enabled && _guideAutoStarting.value) {
                _guideStatus.value = app.getString(R.string.guide_operation_busy)
                return
            }
            if (enabled && mountModule.stopUnconfirmed()) {
                _guideStatus.value = app.getString(R.string.aux_center_stop_unknown); return
            }
            if (enabled && mountModule.motionState.value.type == MountMotionType.PLANET_TRACKING) {
                _guideStatus.value = app.getString(R.string.guide_operation_busy); return
            }
            if (enabled && guideCaptureBlocked()) {
                _guideStatus.value = app.getString(R.string.wfa_capture_busy); return
            }
            if (enabled) {
                if (!_guideExposing.value) { _guideStatus.value = app.getString(R.string.gw_start_exposure_first); return }
                if (_guideCalibrating.value || guideTasks.busy || pendingGuideSettings > 0 || _guideGainWriteInProgress.value) {
                    _guideStatus.value = app.getString(R.string.guide_operation_busy); return
                }
                if (guideCameraManager.activeCamera == null) {
                    _guideStatus.value = app.getString(R.string.connect_guide_camera_first)
                    return
                }
                if (_guideReferenceStar.value == null) {
                    lockGuideStar()
                }
                if (_guideReferenceStar.value == null) return
                if (_guideCalibrationState.value != GuideCalibrationState.COMPLETE || _guideCalibration.value == null || guideModule.projectError(_guideCalibration.value!!, 0f, 0f) == null) {
                    _guideStatus.value = app.getString(R.string.calibrate_before_guiding)
                    return
                }
                if (!mountModule.isConnected) {
                    _guideStatus.value = app.getString(R.string.connect_mount_before_guiding)
                    return
                }
                if (mountModule.mountAccessMode.value != com.indigo.mobileobservatory.mount.MountAccessMode.READ_WRITE) {
                    _guideStatus.value = app.getString(R.string.guide_mount_read_only)
                    return
                }
                guideRunToken = Any()
                guideSettleSince = android.os.SystemClock.elapsedRealtime()
                guideModule.resetTrackingQuality()
                clearGuideHistory()
                _guideStatus.value = app.getString(R.string.guiding)
            } else {
                auxiliaryCenterLease?.takeIf { it.loan.guiding }?.cancel()
                stopGuideOperations()
                _guideStatus.value = app.getString(R.string.guiding_stopped)
            }
            _guideRunning.value = enabled
        }
    }

    fun setGuideRaAggressiveness(value: Float) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideRaAggressiveness(value.coerceIn(0.1f, 1.0f)))
            return
        }
        _guideRaAggressiveness.value = value.coerceIn(0.1f, 1.0f)
        prefs.edit().putFloat("guide_ra_aggressiveness", _guideRaAggressiveness.value)
            .putFloat("guide_ra_aggressiveness_${_guideAlgorithm.value.name}", _guideRaAggressiveness.value).apply()
    }

    fun setGuideDecAggressiveness(value: Float) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideDecAggressiveness(value.coerceIn(0.1f, 1.0f)))
            return
        }
        _guideDecAggressiveness.value = value.coerceIn(0.1f, 1.0f)
        prefs.edit().putFloat("guide_dec_aggressiveness", _guideDecAggressiveness.value)
            .putFloat("guide_dec_aggressiveness_${_guideDecAlgorithm.value.name}", _guideDecAggressiveness.value).apply()
    }

    fun clearGuideHistory() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ClearGuideHistory)
            return
        }
        _guideHistory.value = emptyList()
        _guideRaRmsPx.value = 0f
        _guideDecRmsPx.value = 0f
        _guideTotalRmsPx.value = 0f
    }

    fun setGuidePulseMsPerPx(value: Float) {
        _guidePulseMsPerPx.value = value.coerceIn(20f, 500f)
    }

    fun setGuideMinMovePx(value: Float) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideMinMovePx(value.coerceIn(0.05f, 1.0f)))
            return
        }
        // PHD2-style deadband: useful values are almost always under 1 px.
        _guideMinMovePx.value = value.coerceIn(0.05f, 1.0f)
        prefs.edit().putFloat("guide_min_move_px", _guideMinMovePx.value)
            .putFloat("guide_ra_min_move_${_guideAlgorithm.value.name}", _guideMinMovePx.value).apply()
        resetGuideAlgorithmState(true)
    }

    fun setGuideAlgorithm(algorithm: GuideAlgorithm) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideAlgorithm(algorithm.name))
            return
        }
        if (_guideAlgorithm.value == algorithm) return
        prefs.edit().putFloat("guide_ra_aggressiveness_${_guideAlgorithm.value.name}", _guideRaAggressiveness.value).apply()
        prefs.edit().putFloat("guide_ra_min_move_${_guideAlgorithm.value.name}", _guideMinMovePx.value).apply()
        _guideAlgorithm.value = algorithm
        _guideRaAggressiveness.value = prefs.getFloat("guide_ra_aggressiveness_${algorithm.name}", guideDefaultAggression(algorithm))
        _guideMinMovePx.value = prefs.getFloat("guide_ra_min_move_${algorithm.name}", if (algorithm == GuideAlgorithm.Z_FILTER) .1f else .2f)
        prefs.edit().putString("guide_algorithm", algorithm.name)
            .putFloat("guide_ra_aggressiveness_${algorithm.name}", _guideRaAggressiveness.value)
            .putFloat("guide_ra_min_move_${algorithm.name}", _guideMinMovePx.value).apply()
        resetGuideAlgorithmState(true)
    }

    fun setGuideDecAlgorithm(algorithm: GuideAlgorithm) {
        if (algorithm == GuideAlgorithm.PREDICTIVE_RA) return
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideDecAlgorithm(algorithm.name))
            return
        }
        if (_guideDecAlgorithm.value == algorithm) return
        prefs.edit().putFloat("guide_dec_aggressiveness_${_guideDecAlgorithm.value.name}", _guideDecAggressiveness.value).apply()
        prefs.edit().putFloat("guide_dec_min_move_${_guideDecAlgorithm.value.name}", _guideDecMinMovePx.value).apply()
        _guideDecAlgorithm.value = algorithm
        _guideDecAggressiveness.value = prefs.getFloat("guide_dec_aggressiveness_${algorithm.name}", guideDefaultAggression(algorithm))
        _guideDecMinMovePx.value = prefs.getFloat("guide_dec_min_move_${algorithm.name}", if (algorithm == GuideAlgorithm.Z_FILTER) .1f else .2f)
        prefs.edit().putString("guide_dec_algorithm", algorithm.name)
            .putFloat("guide_dec_aggressiveness_${algorithm.name}", _guideDecAggressiveness.value)
            .putFloat("guide_dec_min_move_${algorithm.name}", _guideDecMinMovePx.value).apply()
        resetGuideAlgorithmState(false)
    }
    fun setGuideDecMinMove(value: Float) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideDecMinMovePx(value.coerceIn(.05f, 1f)))
            return
        }
        _guideDecMinMovePx.value = value.coerceIn(.05f, 1f)
        prefs.edit().putFloat("guide_dec_min_move_px", _guideDecMinMovePx.value)
            .putFloat("guide_dec_min_move_${_guideDecAlgorithm.value.name}", _guideDecMinMovePx.value).apply()
        resetGuideAlgorithmState(false)
    }
    private fun guideDefaultAggression(algorithm: GuideAlgorithm) = when (algorithm) {
        GuideAlgorithm.IDENTITY, GuideAlgorithm.Z_FILTER -> 1f
        GuideAlgorithm.HYSTERESIS -> .7f
        GuideAlgorithm.LOW_PASS -> 1f
        GuideAlgorithm.LOW_PASS_2 -> .8f
        GuideAlgorithm.RESIST_SWITCH -> 1f
        GuideAlgorithm.PREDICTIVE_RA -> .6f
    }

    fun setGuideFilterParameters(value: com.indigo.mobileobservatory.guide.GuideFilterParameters) = setGuideAxisFilterParameters(value, false)
    fun setGuideDecFilterParameters(value: com.indigo.mobileobservatory.guide.GuideFilterParameters) = setGuideAxisFilterParameters(value, true)
    private fun setGuideAxisFilterParameters(value: com.indigo.mobileobservatory.guide.GuideFilterParameters, dec: Boolean) {
        if (!value.hysteresis.isFinite() || value.hysteresis !in 0.0..0.99 || !value.slopeWeight.isFinite() ||
            value.slopeWeight !in 0.0..20.0 || !value.predictionGain.isFinite() || value.predictionGain !in 0.0..1.0 ||
            !value.periodSeconds.isFinite() || value.periodSeconds !in 10.0..2000.0 ||
            !value.exposureFactor.isFinite() || value.exposureFactor !in 1.0..20.0) return
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideFilterParameters(
                dec = dec,
                hysteresis = value.hysteresis,
                slopeWeight = value.slopeWeight,
                fastSwitch = value.fastSwitch,
                predictionGain = value.predictionGain,
                periodSeconds = value.periodSeconds,
                estimatePeriod = value.estimatePeriod,
                exposureFactor = value.exposureFactor
            ))
            return
        }
        if (dec) _guideDecFilterParameters.value = value else _guideFilterParameters.value = value
        val prefix = if (dec) "guide_dec_" else "guide_"
        prefs.edit().putFloat(prefix + "hysteresis", value.hysteresis.toFloat()).putFloat(prefix + "slope_weight", value.slopeWeight.toFloat())
            .putBoolean(prefix + "fast_switch", value.fastSwitch).putFloat(prefix + "prediction_gain", value.predictionGain.toFloat())
            .putFloat(prefix + "period_seconds", value.periodSeconds.toFloat()).putBoolean(prefix + "estimate_period", value.estimatePeriod)
            .putFloat(prefix + "exposure_factor", value.exposureFactor.toFloat()).apply()
        resetGuideAlgorithmState(!dec)
    }

    fun setGuideMultiStarEnabled(enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideMultiStarEnabled(enabled))
            return
        }
        synchronized(guideOperationLock) {
            if (_guideAutoStarting.value || _guideCalibrating.value || centeringReserved) return
            _guideMultiStarEnabled.value = enabled
            prefs.edit().putBoolean("guide_multi_star", enabled).apply()
            if (_guideReferenceStar.value != null) lockGuideStar()
        }
    }

    fun setGuideCalibrationPulseMs(value: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideCalibrationPulseMs(value.coerceIn(300, 5000)))
            return
        }
        _guideCalibrationPulseMs.value = value.coerceIn(300, 5000)
        prefs.edit().putInt("guide_calibration_pulse_ms", _guideCalibrationPulseMs.value).apply()
    }

    fun setGuideRateSidereal(value: Float) {
        if (!value.isFinite()) return
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideRateSidereal(value.coerceIn(.1f, 1f)))
            return
        }
        _guideRateSidereal.value = value.coerceIn(.1f, 1f)
        prefs.edit().putFloat("guide_rate_sidereal", _guideRateSidereal.value).apply()
    }

    fun setGuideCalibrationSteps(value: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideCalibrationSteps(value.coerceIn(5, 20)))
            return
        }
        _guideCalibrationSteps.value = value.coerceIn(5, 20)
        prefs.edit().putInt("guide_calibration_steps", _guideCalibrationSteps.value).apply()
    }
    fun setGuideCalibrationDistance(value: Float) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideCalibrationDistance(value.coerceIn(10f, 50f)))
            return
        }
        _guideCalibrationDistance.value = value.coerceIn(10f, 50f)
        prefs.edit().putFloat("guide_calibration_distance", _guideCalibrationDistance.value).apply()
    }
    fun setGuideFocalLength(value: Float) {
        if (!value.isFinite()) return
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideFocalLength(value.coerceIn(0f, 10000f)))
            return
        }
        _guideFocalLength.value = value.coerceIn(0f, 10000f)
        prefs.edit().putFloat("guide_focal_length_mm", _guideFocalLength.value).apply()
    }
    fun setGuideBacklashEnabled(value: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideBacklashEnabled(value))
            return
        }
        _guideBacklashEnabled.value = value
        prefs.edit().putBoolean("guide_backlash_enabled", value).apply()
    }

    fun setGuideReverseRa(enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideReverseRa(enabled))
            return
        }
        _guideReverseRa.value = enabled
        prefs.edit().putBoolean("guide_reverse_ra", enabled).apply()
    }

    fun setGuideReverseDec(enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGuideReverseDec(enabled))
            return
        }
        _guideReverseDec.value = enabled
        prefs.edit().putBoolean("guide_reverse_dec", enabled).apply()
    }

    fun startGuideCalibration() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StartGuideCalibration)
            return
        }
        startLocalGuideCalibration(null)
    }

    private fun startLocalGuideCalibration(startup: Job?) {
        synchronized(guideOperationLock) {
            if (guideAutoStartJob !== startup || (_guideAutoStarting.value && startup == null)) {
                _guideStatus.value = app.getString(R.string.guide_operation_busy)
                return
            }
            if (mountModule.stopUnconfirmed()) {
                _guideStatus.value = app.getString(R.string.aux_center_stop_unknown); return
            }
            if (mountModule.motionState.value.type == MountMotionType.PLANET_TRACKING) {
                _guideStatus.value = app.getString(R.string.guide_operation_busy); return
            }
            if (guideCaptureBlocked()) {
                _guideStatus.value = app.getString(R.string.wfa_capture_busy); return
            }
            if (!_guideExposing.value) { _guideStatus.value = app.getString(R.string.gw_start_exposure_first); return }
            if (guideCameraManager.activeCamera == null) {
                _guideStatus.value = app.getString(R.string.connect_guide_camera_first)
                return
            }
            if (!mountModule.isConnected) {
                _guideStatus.value = app.getString(R.string.connect_mount_before_calibration)
                return
            }
            if (mountModule.mountAccessMode.value != com.indigo.mobileobservatory.mount.MountAccessMode.READ_WRITE) {
                _guideStatus.value = app.getString(R.string.guide_mount_read_only)
                return
            }
            if (_guideCalibrating.value || _guideRunning.value || guideTasks.busy || pendingGuideSettings > 0 || _guideGainWriteInProgress.value) {
                _guideStatus.value = app.getString(R.string.guide_operation_busy); return
            }
            var primary = _guideReferenceStar.value ?: run {
                _guideStatus.value = app.getString(R.string.gw_select_star_first); return
            }
            val multiStar = _guideMultiStarEnabled.value
            val focalLength = _guideFocalLength.value
            val geometry = _guideCameraGeometry.value
            // The mount ladder is discrete. Estimate the pulse with the multiplier that is
            // actually commanded, so the requested travel and the measured travel agree.
            val guideRate = com.indigo.mobileobservatory.mount.MountSlewRate
                .forGuideRateSidereal(_guideRateSidereal.value).guideRateMultiplier
            val config = try {
                com.indigo.mobileobservatory.guide.GuideCalibrationConfig(_guideCalibrationSteps.value,
                    _guideCalibrationDistance.value, _guideCalibrationPulseMs.value,
                    com.indigo.mobileobservatory.guide.GuideStarAnalysis.arcsecPerPixel(
                        geometry?.let { it.pixelSizeUm * it.binning }, focalLength),
                    guideRate, mountModule.mountCoordinates.value?.decDeg?.takeIf { it.isFinite() }
                        ?.toFloat()?.coerceIn(-90f, 90f) ?: 0f)
            } catch (failure: IllegalArgumentException) {
                _guideStatus.value = app.getString(R.string.calibration_failed_detail, failure.message.orEmpty())
                return
            }
            _guideCalibrating.value = true
            val calibrationConnection = mountModule.modelRevision.value.connection
            val started = guideTasks.launch {
                _guideRunning.value = false
                _guideCalibrating.value = true
                _guideCalibrationState.value = GuideCalibrationState.RUNNING
                _guideCalibration.value = null
                resetGuideAlgorithmState()
                try {
                    FileLogger.i("GuideCalibration", "Start focalLengthMm=$focalLength " +
                        "pixelSizeUm=${geometry?.pixelSizeUm} bin=${geometry?.binning} " +
                        "arcsecPerPixel=${config.arcsecPerPixel} guideRateSidereal=${config.guideRateSidereal} " +
                        "declinationDeg=${config.declinationDeg} expectedSteps=${config.steps} " +
                        "distancePx=${config.distancePx} source=${if (config.arcsecPerPixel == null) "fallback" else "optics"} " +
                        "pulseMs=${config.pulseMs(true)}")
                    val result = com.indigo.mobileobservatory.guide.GuideCalibrator(
                        config,
                        pulse = { direction, duration -> pulseMount(direction, duration) },
                        measure = {
                            val stars = awaitGuideStarsAfterMotion(primary)
                            primary = guideModule.matchStar(primary, stars) ?: error(app.getString(R.string.guide_star_lost))
                            guideModule.referenceStars(primary, stars, multiStar)
                        },
                        progress = { value ->
                            val phase = when (value.phase) {
                                com.indigo.mobileobservatory.guide.GuideCalibrationPhase.WEST -> R.string.gw_calibration_west
                                com.indigo.mobileobservatory.guide.GuideCalibrationPhase.EAST -> R.string.calibration_ra_return
                                com.indigo.mobileobservatory.guide.GuideCalibrationPhase.CLEAR_NORTH -> R.string.gw_clear_north
                                com.indigo.mobileobservatory.guide.GuideCalibrationPhase.NORTH -> R.string.calibration_dec_north
                                com.indigo.mobileobservatory.guide.GuideCalibrationPhase.SOUTH -> R.string.calibration_dec_return
                                com.indigo.mobileobservatory.guide.GuideCalibrationPhase.NUDGE_SOUTH -> R.string.gw_calibration_nudge
                            }
                            _guideStatus.value = app.getString(R.string.gw_calibration_progress,
                                app.getString(phase), value.step, value.distancePx, value.pulseMs)
                            FileLogger.i("GuideCalibration", "phase=${value.phase} step=${value.step} originDx=${value.xPx} " +
                                "originDy=${value.yPx} distancePx=${value.distancePx} pulseMs=${value.pulseMs} " +
                                "starX=${primary.x} starY=${primary.y} flux=${primary.flux}")
                        }).run()
                    val calibration = result.calibration
                    FileLogger.i("GuideCalibration", "Complete RA return=${calibration.raReturnResidualPx}px " +
                        "DEC return=${calibration.decReturnResidualPx}px advisories=${calibration.advisories}")
                    val calibrationContext = currentCoroutineContext()
                    synchronized(guideOperationLock) {
                        calibrationContext.ensureActive()
                        _guideCalibration.value = calibration
                        _guideCalibrationState.value = GuideCalibrationState.COMPLETE
                        guideDecBacklash.accepted(MountDirection.SOUTH)
                        _guideReferenceStars.value = result.stars
                        _guideReferenceStar.value = result.stars.firstOrNull()
                        _guideStatus.value = app.getString(R.string.calibration_complete_rates, calibration.eastRatePxPerSec, calibration.northRatePxPerSec)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    _guideCalibration.value = null
                    _guideCalibrationState.value = GuideCalibrationState.FAILED
                    _guideStatus.value = app.getString(R.string.calibration_failed_detail, e.message.orEmpty())
                    FileLogger.e("GuideCalibration", "Calibration failed: ${e.message}", e)
                    stopGuideMotionSafely(calibrationConnection)
                } finally {
                    _guideCalibrating.value = false
                }
            }
            if (!started) { _guideCalibrating.value = false; _guideStatus.value = app.getString(R.string.guide_operation_busy) }
        }
    }

    private suspend fun stopGuideMotionSafely(connection: Long) = withContext(NonCancellable) {
        if (connection == mountModule.modelRevision.value.connection) {
            try {
                mountModule.stopAllMotion()
            } catch (failure: Exception) {
                mountModule.markStopUnconfirmed(connection)
                if (failure is CancellationException) throw failure
                FileLogger.e("Guide", "Mount stop failed", failure)
            }
        }
    }

    fun clearGuideCalibration() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ClearGuideCalibration)
            return
        }
        stopGuideOperations()
        _guideCalibration.value = null
        _guideCalibrationState.value = GuideCalibrationState.IDLE
        resetGuideAlgorithmState()
        _guideStatus.value = app.getString(R.string.guide_calibration_cleared)
    }

    private fun startGuidePreview(expected: Camera? = guideCameraManager.activeCamera) {
        val cam = expected?.takeIf { it === guideCameraManager.activeCamera } ?: return
        FileLogger.i("GuideCapture", "Start camera=${cam.cameraInfo?.name} format=${cam.currentPixelFormat} " +
            "mode=${cam.currentReadoutMode} exposureUs=${cam.currentExposureUs} traits=${cam.sciencePixelTraits}")
        synchronized(guideDeliveryLock) {
            guideDeliveryTimes.clear(); guideDeliveryElapsedMs = android.os.SystemClock.elapsedRealtime()
            guideDeliveryGeneration = null
        }
        auxiliaryMotionMonitor.get()?.let {
            if (auxiliaryCaptureOwned.get()) it.expectAcquisitionRestart() else it.invalidate()
            _auxiliaryOpticalMotion.value = it.state
        }

        val measurementRun = guideMeasurements.startRun()
        var previousMeasurement: com.indigo.mobileobservatory.guide.GuideMeasurement? = null
        var lastTimingLogMs = 0L
        val previewRun = guidePreviewPipeline.start(
            onProcessed = processed@ { frame ->
                val analysisStarted = android.os.SystemClock.elapsedRealtime()
                if (guideCameraManager.activeCamera !== cam) return@processed
                val previousSize = _guideFrameSize.value
                if (previousSize.first > 0 && previousSize != (frame.width to frame.height) &&
                    (_guideRunning.value || _guideCalibrating.value || _guideCalibration.value != null)) stopGuideOperations(invalidateCalibration = true)
                _guideFrameSize.value = frame.width to frame.height
                _guidePreviewBitmap.value = guidePreviewPipeline.frame.value?.bitmap
                val locked = _guideReferenceStar.value
                val trackingAnchor = (if (_guideRunning.value) guideModule.acceptedPrimary else _guideDisplayFrame.value?.primary)
                    ?.takeIf { locked != null } ?: locked
                val analysisFrame = guideAnalysisFrame(frame)
                val saturationLevel = guideSaturationLevel(frame)
                val stars = guideModule.detectStars(analysisFrame, saturationLevel = saturationLevel, preferred = trackingAnchor, includeRejected = true)
                val detectionFinished = android.os.SystemClock.elapsedRealtime()
                val usable = guideModule.usableStars(stars, allowSaturated = locked != null)
                observeAuxiliaryMotionFrame(cam, frame, usable.ifEmpty { stars })
                val measurement = guideMeasurements.processed(frame.captureGeneration, frame.frameId, usable, measurementRun) ?: return@processed
                _guideStars.value = usable
                val searchRadius = if (_guideRunning.value) 15f else 60f
                _guideStar.value = if (trackingAnchor == null) usable.firstOrNull()
                    else guideModule.matchStar(trackingAnchor, usable, searchRadius)
                val displayedPrimary = if (trackingAnchor == null) _guideStar.value
                    else guideModule.matchStar(trackingAnchor, stars, searchRadius)
                if ((_guideCalibrating.value || _guideAutoStarting.value) && locked != null && _guideStar.value == null) {
                    val rejected = stars.filterNot { it in usable }
                    FileLogger.w("GuideTrack", "Selected target not detected: frame=${frame.frameId} format=${frame.pixelFormat} " +
                        "detected=${stars.size} usable=${usable.size} saturated=${rejected.count { it.saturated }} " +
                        "anchor=$trackingAnchor nearest=${stars.minByOrNull { hypot(it.x - locked.x, it.y - locked.y) }}")
                }
                val displayStars = (usable + listOfNotNull(displayedPrimary)).distinct()
                val profiles = displayStars.mapNotNull { star ->
                    com.indigo.mobileobservatory.guide.GuideStarAnalysis.measure(analysisFrame, star, saturationLevel)?.let { star to it }
                }.toMap()
                _guideProfile.value = profiles[displayedPrimary]
                guidePreviewPipeline.frame.value?.bitmap?.let { bitmap ->
                    _guideDisplayFrame.value = com.indigo.mobileobservatory.guide.GuideDisplayFrame(bitmap, frame.width, frame.height,
                        displayStars, displayedPrimary, _guideProfile.value, guidePreviewPipeline.frame.value?.sequence ?: 0, profiles)
                }
                processGuideCorrection(measurement, badQuality = stars.isNotEmpty() && usable.isEmpty(), displayedPrimary = displayedPrimary)
                val analysisFinished = android.os.SystemClock.elapsedRealtime()
                if (analysisFinished - lastTimingLogMs >= 10_000) {
                    val preview = guidePreviewPipeline.performance.value
                    FileLogger.i("GuideTiming", "frame=${frame.frameId} size=${frame.width}x${frame.height} " +
                        "exposureMs=${cam.currentExposureUs / 1000} " +
                        "measurementGapMs=${previousMeasurement?.let { measurement.deliveredMs - it.deliveredMs }} " +
                        "deliverySteps=${previousMeasurement?.let { measurement.sequence - it.sequence }} " +
                        "ageBeforeAnalysisMs=${analysisStarted - measurement.deliveredMs} " +
                        "detectMs=${detectionFinished - analysisStarted} analysisMs=${analysisFinished - analysisStarted} " +
                        "renderAverageMs=${preview.averageProcessingMs} dropped=${preview.droppedFrames} " +
                        "pulseBusy=${guideTasks.busy} usableStars=${usable.size}")
                    lastTimingLogMs = analysisFinished
                }
                previousMeasurement = measurement
            },
            recycleBuffer = cam::recycleBuffer
        )

        cam.startCapture(object : FrameCallback {
            override fun onFrame(frame: FrameData) {
                if (frame.previewOnly) { cam.recycleBuffer(frame.data); return }
                guideMeasurements.delivered(frame.captureGeneration, frame.frameId, android.os.SystemClock.elapsedRealtime(), measurementRun)
                if (auxiliaryMotionMonitor.get() != null) synchronized(guideDeliveryLock) {
                    val end = android.os.SystemClock.elapsedRealtime()
                    guideDeliveryTimes[frame.captureGeneration to frame.frameId] = guideDeliveryElapsedMs to end
                    guideDeliveryElapsedMs = end; guideDeliveryGeneration = frame.captureGeneration
                    while (guideDeliveryTimes.size > 8) guideDeliveryTimes.remove(guideDeliveryTimes.keys.first())
                }
                auxiliaryCollector.get()?.accept(frame, cam.sciencePixelTraits,
                    android.os.SystemClock.elapsedRealtime(), System.currentTimeMillis())
                guidePreviewPipeline.submit(frame, cam.sciencePixelTraits, expectedGeneration = previewRun, rejectedRecycler = cam::recycleBuffer)
            }
        })
        _guideExposing.value = cam.isCapturing.value
    }

    fun setAuxiliaryMotionMonitoring(enabled: Boolean, site: ObserverSite? = null, trackingSky: Boolean = false) {
        val previousEpoch = _auxiliaryOpticalMotion.value.epoch
        val monitor = if (enabled) com.indigo.mobileobservatory.pointing.AuxiliaryOpticalMotion(requireNotNull(site), trackingSky) else null
        auxiliaryMotionMonitor.set(monitor)
        synchronized(guideDeliveryLock) { guideDeliveryTimes.clear(); guideDeliveryElapsedMs = android.os.SystemClock.elapsedRealtime() }
        _auxiliaryOpticalMotion.value = monitor?.state ?: com.indigo.mobileobservatory.pointing.AuxiliaryOpticalMotionState(previousEpoch + 1)
    }

    private fun invalidateAuxiliaryMotion() {
        auxiliaryMotionMonitor.get()?.let { it.invalidate(); _auxiliaryOpticalMotion.value = it.state }
    }

    fun tickAuxiliaryMotion(nowElapsedMs: Long): com.indigo.mobileobservatory.pointing.AuxiliaryOpticalMotionState {
        auxiliaryMotionMonitor.get()?.let {
            _auxiliaryOpticalMotion.value = it.tick(nowElapsedMs, (_guideExposureUs.value / 1000).toLong() + 1500)
        }
        return _auxiliaryOpticalMotion.value
    }

    private fun observeAuxiliaryMotionFrame(cam: Camera, frame: FrameData, stars: List<GuideStar>) {
        val monitor = auxiliaryMotionMonitor.get() ?: return
        val time = synchronized(guideDeliveryLock) { guideDeliveryTimes.remove(frame.captureGeneration to frame.frameId) }
        if (time == null || frame.captureGeneration == null || frame.captureGeneration != cam.scienceCaptureGeneration ||
            guideCameraManager.activeCamera !== cam) { monitor.invalidate(); _auxiliaryOpticalMotion.value = monitor.state; return }
        try {
            val psf = com.indigo.mobileobservatory.pointing.OpticalPsfSampler.sample(frame, cam.sciencePixelTraits,
                stars.map { it.x.toDouble() to it.y.toDouble() })
            val evidence = com.indigo.mobileobservatory.pointing.OpticalFrameStability(frame.frameId, time.first, time.second,
                (cam.currentExposureUs / 1000).toLong(), requireNotNull(frame.captureGeneration), frame.width, frame.height, psf)
            val key = "${guideCameraManager.claimedUsbDevice?.deviceName}/${cam.cameraInfo?.serialNumber}/${cam.currentRoi}/${frame.width}x${frame.height}/${frame.pixelFormat}"
            _auxiliaryOpticalMotion.value = monitor.ingest(evidence, key)
        } catch (_: IllegalArgumentException) { monitor.invalidate(); _auxiliaryOpticalMotion.value = monitor.state }
    }

    private fun guideSaturationLevel(frame: FrameData): Int? {
        val traits = guideCameraManager.activeCamera?.sciencePixelTraits
        val bits = traits?.validBits?.coerceIn(8, 16) ?: frame.pixelFormat.nativeBits
        val maximum = when (traits?.alignment) {
            com.indigo.mobileobservatory.stacking.SampleAlignment.LEFT -> ((1 shl bits) - 1) shl (16 - bits)
            com.indigo.mobileobservatory.stacking.SampleAlignment.RIGHT -> (1 shl bits) - 1
            else -> null
        }
        return maximum
    }

    private fun guideAnalysisFrame(frame: FrameData): FrameData {
        val camera = guideCameraManager.activeCamera ?: return frame
        return CameraCfaLayout.displayFrame(frame, cameraCfaTraits(camera, SerCfaInterpretation.AUTO))
    }

    private suspend fun awaitGuideStars(
        timeoutMs: Long = (_guideExposureUs.value / 1000).toLong() * 3 + 4000,
        afterSequence: Long = -1L,
        notBeforeMs: Long = android.os.SystemClock.elapsedRealtime() - (_guideExposureUs.value / 1000).toLong() * 2 - 1000,
        reference: GuideStar? = null
    ): List<GuideStar> {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        var checkedSequence = afterSequence
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val measurement = guideMeasurements.fresh(checkedSequence, notBeforeMs)
            if (measurement != null) {
                checkedSequence = measurement.sequence
                if (measurement.stars.isNotEmpty() && (reference == null || guideModule.matchStar(reference, measurement.stars) != null)) {
                    return measurement.stars
                }
                if (reference != null) FileLogger.w("GuideTrack", "Waiting for selected star after motion: " +
                    "sequence=${measurement.sequence} expectedX=${reference.x} expectedY=${reference.y} " +
                    "expectedFlux=${reference.flux} usable=${measurement.stars.size} " +
                    "nearest=${measurement.stars.minByOrNull { hypot(it.x - reference.x, it.y - reference.y) }}")
            }
            kotlinx.coroutines.delay(100)
        }
        return emptyList()
    }

    private suspend fun awaitGuideStarsAfterMotion(reference: GuideStar? = null): List<GuideStar> = awaitGuideStars(
        afterSequence = guideMeasurements.boundary(),
        notBeforeMs = android.os.SystemClock.elapsedRealtime(),
        reference = reference)

    private fun measureStarShift(referenceStars: List<GuideStar>, currentStars: List<GuideStar>) =
        guideModule.matchShift(referenceStars, currentStars)

    private fun measureGuideError(currentStars: List<GuideStar>, nowMs: Long): GuideVector? {
        val references = if (_guideMultiStarEnabled.value) {
            _guideReferenceStars.value.ifEmpty { _guideReferenceStar.value?.let { listOf(it) } ?: emptyList() }
        } else {
            _guideReferenceStar.value?.let { listOf(it) } ?: emptyList()
        }
        return guideModule.measureTrackedShift(references, currentStars, _guideStar.value,
            (_guideExposureUs.value / 1000f).roundToInt().coerceAtLeast(1), nowMs)
    }

    private fun resetGuideAlgorithmState(raAxis: Boolean? = null) = synchronized(guideOperationLock) { guideModule.resetFilter(raAxis) }

    private fun appendGuideHistory(timestampMs: Long, raErrorPx: Float, decErrorPx: Float) {
        val points = (_guideHistory.value + GuideHistoryPoint(timestampMs, raErrorPx, decErrorPx))
            .takeLast(1000)
        _guideHistory.value = points
        val rms = guideModule.rms(points)
        _guideRaRmsPx.value = rms.raPx
        _guideDecRmsPx.value = rms.decPx
        _guideTotalRmsPx.value = rms.totalPx
    }
    private fun recordGuidePulse(timestamp: Long, ra: Boolean, signedMs: Int, rate: Float) = synchronized(guideOperationLock) {
        _guideHistory.value = _guideHistory.value.map { point ->
            if (point.timestampMs != timestamp) point else if (ra) point.copy(raPulseMs = signedMs, raCorrectionPx = signedMs * rate)
            else point.copy(decPulseMs = signedMs, decCorrectionPx = signedMs * rate)
        }
    }

    private fun solveGuideCorrection(calibration: GuideCalibration, dx: Float, dy: Float, now: Long, primary: GuideStar?) =
        guideModule.solveCorrection(calibration, dx, dy, _guideAlgorithm.value,
            _guideRaAggressiveness.value, _guideDecAggressiveness.value, _guideMinMovePx.value,
            guideDecBacklash, _guideBacklashEnabled.value, _guideReverseRa.value, _guideReverseDec.value,
            decAlgorithm = _guideDecAlgorithm.value, decMinMovePx = _guideDecMinMovePx.value,
            raParameters = _guideFilterParameters.value, decParameters = _guideDecFilterParameters.value,
            snr = primary?.snr ?: 5f, exposureSeconds = _guideExposureUs.value / 1_000_000.0,
            timestampSeconds = now / 1000.0)

    private fun processGuideCorrection(measurement: com.indigo.mobileobservatory.guide.GuideMeasurement,
        badQuality: Boolean = false, displayedPrimary: GuideStar? = null) {
        synchronized(guideOperationLock) {
            if (!_guideRunning.value || centeringReserved || measurement.sequence <= guideCorrectionBoundary) return
            val stars = measurement.stars
            val calibration = _guideCalibration.value ?: return
            if (stars.isEmpty()) {
                guideStarLost = true
                _guideStatus.value = app.getString(if (badQuality) R.string.guide_bad_frame else R.string.guide_star_lost)
                guideTasks.cancel()
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastGuideQualityLogMs >= 5000) {
                    lastGuideQualityLogMs = now
                    FileLogger.w("GuideTrack", "Correction held issue=NO_USABLE_STARS badQuality=$badQuality " +
                        "displayed=$displayedPrimary accepted=${guideModule.acceptedPrimary} lock=${_guideReferenceStar.value}")
                }
                return
            }
            if (!mountModule.isConnected || guideTasks.busy || !guideMeasurementIsFresh()) return

            val now = android.os.SystemClock.elapsedRealtime()

            val error = measureGuideError(stars, now) ?: run {
                guideStarLost = true
                guideTasks.cancel()
                val issue = guideModule.lastFrameIssue
                _guideStatus.value = app.getString(when (issue) {
                    com.indigo.mobileobservatory.guide.GuideFrameIssue.MASS_CHANGE -> R.string.guide_mass_changed
                    com.indigo.mobileobservatory.guide.GuideFrameIssue.MATCH_LOST -> R.string.guide_reference_match_lost
                    else -> if (displayedPrimary != null) R.string.guide_primary_quality else R.string.guide_star_lost
                })
                if (now - lastGuideQualityLogMs >= 5000) {
                    lastGuideQualityLogMs = now
                    FileLogger.w("GuideTrack", "Correction held issue=$issue current=${_guideStar.value} " +
                        "displayed=$displayedPrimary accepted=${guideModule.acceptedPrimary} " +
                        "lock=${_guideReferenceStar.value} usable=${stars.size}")
                }
                return
            }
            val dx = error.x - guideDitherOffset.first
            val dy = error.y - guideDitherOffset.second
            val solution = try {
                solveGuideCorrection(calibration, dx, dy, now, _guideStar.value)
            } catch (failure: Throwable) {
                if (failure is CancellationException) throw failure
                _guideRunning.value = false
                guideTasks.cancel(); resetGuideAlgorithmState()
                _guideStatus.value = app.getString(R.string.guide_pulse_error_detail, failure.message.orEmpty())
                return
            } ?: run {
                guideStarLost = true
                _guideStatus.value = app.getString(R.string.guide_calibration_invalid)
                return
            }
            if (guideStarLost) guideSettleSince = now - 1L // Count this first valid correction.
            guideStarLost = false
            appendGuideHistory(now, solution.raErrorPx, solution.decErrorPx)
            val correction = solution.correction
            _guideCorrection.value = correction
            val raPulse = correction.raPulseMs; val decPulse = correction.decPulseMs
            val raDirection = correction.raDirection; val decDirection = correction.decDirection
            if (raPulse == 0 && decPulse == 0) {
                _guideStatus.value = app.getString(R.string.guiding_status, dx, dy,
                    if (_guideMultiStarEnabled.value) _guideReferenceStars.value.size else 1)
                return
            }
            guideTasks.launch {
                try {
                    if (!_guideRunning.value || !guideMeasurementIsFresh()) return@launch
                    val camera = guideCameraManager.activeCamera ?: return@launch
                    guideAcquisition.withMotion(camera) {
                        if (!_guideRunning.value) return@withMotion
                        if (raDirection != null) guideTasks.pulse(raDirection, raPulse) {
                            recordGuidePulse(now, true, if (raDirection == MountDirection.EAST) raPulse else -raPulse, calibration.eastRatePxPerSec / 1000)
                        }
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        if (_guideRunning.value && decDirection != null) guideTasks.pulse(decDirection, decPulse) {
                            synchronized(guideOperationLock) {
                                if (_guideRunning.value) guideDecBacklash.accepted(decDirection)
                            }
                            recordGuidePulse(now, false, if (decDirection == MountDirection.NORTH) decPulse else -decPulse, calibration.northRatePxPerSec / 1000)
                        }
                    }
                    if (_guideRunning.value) _guideStatus.value = app.getString(R.string.guide_pulse_status, raPulse, decPulse)
                } catch (cancelled: CancellationException) { throw cancelled
                } catch (e: Exception) {
                    _guideRunning.value = false
                    guideStarLost = true
                    _guideStatus.value = app.getString(R.string.guide_pulse_error_detail, e.message.orEmpty())
                    if (!mountModule.stopUnconfirmed()) {
                        mountModule.reportError(e.message ?: app.getString(R.string.guide_pulse_failed))
                    }
                }
            }
        }
    }

    private suspend fun pulseMount(direction: MountDirection, durationMs: Int) {
        val camera = guideCameraManager.activeCamera ?: error(app.getString(R.string.connect_guide_camera_first))
        val virtual = camera as? com.indigo.mobileobservatory.simulation.VirtualCamera
        check((virtual == null && mountModule.virtualObservatory == null) || virtual?.observatory === mountModule.virtualObservatory) {
            "Virtual guide camera requires the matching virtual mount"
        }
        guideAcquisition.withMotion(camera) { guideTasks.pulse(direction, durationMs) }
    }

    /** Read the existing stream only. This must not reserve a capture slot or restart preview. */
    internal suspend fun inspectionFrame(current: () -> Boolean): com.indigo.mobileobservatory.camera.PreviewInspectionFrame? {
        val camera = cameraManager.activeCamera ?: return null
        if (remoteActive() || _previewPaused.value || !camera.isCapturing.value) return null
        return previewPipeline.acquireInspectionFrame(getApplication<Application>().cacheDir, camera, timeoutMs = 23_000L) {
            current() && !remoteActive() && cameraManager.activeCamera === camera && !_previewPaused.value &&
                camera.isCapturing.value
        }
    }

    private fun invalidatePreviewRun(keepPlanetFraming: Boolean = false, retireCallback: Boolean = true) {
        synchronized(planetFrameLock) {
            if (retireCallback) previewEpoch.invalidate()
            planetTracking.reset(keepSoftwareTracking = keepPlanetFraming)
        }
        previewPipeline.cancelInspection()
        stopTrackedRecording()
    }

    private fun stopTrackedRecording() {
        synchronized(recordingLifecycleLock) {
            if (_isRecording.value && recordingAdmission?.window != null) stopLocalRecording()
        }
    }

    internal fun configurePlanetTracking(mode: PlanetTrackingMode, fraction: Double, detectionIntervalMs: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ConfigurePlanetTracking(
                mode = mode.name,
                fraction = fraction.coerceIn(1.0 / 3.0, 1.0),
                detectionIntervalMs = detectionIntervalMs.coerceIn(100, 500)
            ))
            return
        }
        synchronized(recordingLifecycleLock) {
            if (!_recordingFinalizing.value && (!centeringReserved || mode == PlanetTrackingMode.OFF)) {
                if (!_isRecording.value) planetTracking.configure(mode, fraction, detectionIntervalMs)
                else if (mode == PlanetTrackingMode.OFF && recordingAdmission?.window != null)
                    planetTracking.stopFollowingForRecording()
            }
        }
    }

    internal fun armPlanetTracking() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ArmPlanetTracking)
            return
        }
        synchronized(recordingLifecycleLock) {
            if (!centeringReserved && !_isRecording.value && !_recordingFinalizing.value) planetTracking.arm()
        }
    }

    private fun planetOutputBin(): Int = when (_recordFormat.value) {
        RecordFormat.MP4, RecordFormat.FITS -> softwareBinning.factor
        RecordFormat.SER, RecordFormat.PSER -> 1
    }

    private fun canMoveForPlanet(): Boolean {
        val cam = cameraManager.activeCamera ?: return false
        val virtual = cam as? com.indigo.mobileobservatory.simulation.VirtualCamera
        if (cam is SimulatedCamera || virtual?.observatory !== mountModule.virtualObservatory ||
            (virtual != null && virtual !== _virtualObservation.value?.primary)) return false
        return mountModule.isConnected && cam.isCapturing.value && !_previewPaused.value &&
            mountModule.mountAccessMode.value == com.indigo.mobileobservatory.mount.MountAccessMode.READ_WRITE &&
            !_guideRunning.value && !_guideCalibrating.value && !_guideAutoStarting.value && !guideTasks.busy &&
            !centeringReserved && !auxiliaryCaptureOwned.get() && primaryCaptureOwner.get() == null && pendingCaptureChanges.get() == 0 &&
            solarRecordingCadence == null && stacking.live.state.value.phase != LiveStackPhase.RUNNING &&
            !(SequenceFeature.ENABLED && sequenceRuntime.running())
    }

    private fun startPreview(keepPlanetFraming: Boolean = false) {
        val cam = cameraManager.activeCamera ?: return
        _recordsLiveViewAsScience.value = cam.recordsLiveViewAsScience
        stopTrackedRecording()
        val runEpoch = synchronized(planetFrameLock) {
            planetTracking.reset(keepSoftwareTracking = keepPlanetFraming)
            previewEpoch.nextRun()
        }
        clearDisplayedScienceFrame()
        stackFrameGeometry = null
        val selection = loadCameraCfa(cam)
        val colorIdentity = "${CameraReferenceIdentity.of(cam)}|$selection|${cameraCfaLayoutIdentity(cam)}"
        if (colorIdentity != requestedPreviewColorIdentity) { previewPipeline.stop(clearFrame = true); _previewBitmap.value = null }
        requestedPreviewColorIdentity = colorIdentity
        val runTraits = AtomicReference(cameraCfaTraits(cam, selection))
        activePreviewTraits = runTraits.get()
        val runRecycler: (ByteArray) -> Unit = { buf -> if (!softwareBinning.release(buf)) cam.recycleBuffer(buf) }
        scienceProvenance.clear()
        _scienceCaptureReady.value = false

        val previewRun = previewPipeline.start(
            paused = { _previewPaused.value },
            readRetainedRegion = { request, renderer, frameId, timestamp ->
                synchronized(displayedFrameLock) {
                    val buffer = displayedFrameBuffer
                    val format = displayedFrameFormat
                    if (!displayedFrameValid || format == null || !previewEpoch.isCurrent(runEpoch) ||
                        frameId != displayedFrameId || timestamp != displayedFrameTimestamp) {
                        null
                    } else {
                        val raw = FrameData(buffer ?: ByteArray(0), displayedFrameWidth, displayedFrameHeight, format, frameId, timestamp)
                        val traits = displayedFrameTraits
                        renderer.copyRegion(CameraCfaLayout.displayFrame(raw, traits),
                            traits?.copy(bayerPatternAtOutput = true), request, file = displayedFrameFile)
                    }
                }
            },
            onProcessed = {
                if (!previewEpoch.isCurrent(runEpoch)) return@start
                _previewBitmap.value = previewPipeline.frame.value?.bitmap
                val detectedBits = frameProcessor.getDetectedEffectiveBits()
                if (detectedBits != _detectedBitDepth.value) {
                    _detectedBitDepth.value = detectedBits
                }
            },
            recycleBuffer = runRecycler,
            beforeRender = {
                // This runs after the old synchronous renderer has finished, on the same
                // serialized render worker. Old AWB cannot write its gains back after reset.
                previewColorReset.apply(colorIdentity) {
                    frameProcessor.resetWb()
                    frameProcessor.resetBitShiftDetection()
                    _awbMode.value = FrameProcessor.AwbMode.OFF
                }
            }
        )

        fun submitPreview(source: FrameData, processed: FrameData, traits: PixelTraits?) {
            if (!previewEpoch.isCurrent(runEpoch)) {
                if (processed.data !== source.data) cam.recycleBuffer(source.data)
                runRecycler(processed.data)
                return
            }
            val display = CameraCfaLayout.displayFrame(processed, traits)
            val native = if (processed.data !== source.data) {
                if (previewPipeline.needsNativeSource) CameraCfaLayout.displayFrame(source, traits) else {
                    cam.recycleBuffer(source.data)
                    null
                }
            } else null
            previewPipeline.submit(display, traits?.copy(bayerPatternAtOutput = true), previewRun,
                rejectedRecycler = runRecycler, sourceWidth = source.width, sourceHeight = source.height, nativeSource = native)
        }

        startExposureTimer()
        val callback = object : FrameCallback {
            override fun onFrame(frame: FrameData) {
                val admission = recordingAdmission
                val cadence = solarRecordingCadence
                val arrivalMs = if (admission != null) android.os.SystemClock.elapsedRealtime() else 0L
                val trackingEnabled = planetTracking.enabled
                val trackingFrame = trackingEnabled || admission?.window != null
                val arrivalUtcMs = if (trackingFrame) System.currentTimeMillis() else 0L
                // SDKs use different clocks. Player One may queue a completed read before calling onFrame.
                val readoutAgeMs = when {
                    !trackingFrame || frame.timestamp <= 0L -> 0L
                    cam is QhyCamera -> (System.nanoTime() - frame.timestamp).coerceAtLeast(0) / 1_000_000L
                    cam is DahengCamera || cam is PlayerOneCamera || cam is ZwoAsiCamera || cam is ToupcamCamera ->
                        (arrivalUtcMs - frame.timestamp).coerceAtLeast(0)
                    else -> 0L
                }
                val readoutUtc = if (admission?.window != null && !isSimulationCamera(cam))
                    Instant.ofEpochMilli(arrivalUtcMs - readoutAgeMs) else null
                val deliveredAtNs = if (cadence != null) android.os.SystemClock.elapsedRealtimeNanos() else 0L
                val input = frame
                if (!previewEpoch.isCurrent(runEpoch) || cameraManager.activeCamera !== cam) { cam.recycleBuffer(input.data); return }
                val verifiedRun = cam.scienceCaptureGeneration
                if (verifiedRun != null && input.captureGeneration != null && input.captureGeneration != verifiedRun) {
                    // A completed old SDK callback may arrive after a fresh session starts.
                    // Drop its owned delivery, without invalidating the newer stack or recording it.
                    cam.recycleBuffer(input.data)
                    return
                }
                val actualSelection = if (input.pixelFormat.isRgb) SerCfaInterpretation.AUTO else selection
                val interpretedFrame = CameraCfaLayout.interpret(input, actualSelection)
                val traits = runTraits.get()
                onFrameArrived()
                updateFps()
                if (input.previewOnly) {
                    val processed = softwareBinning.apply(interpretedFrame, traits)
                    submitPreview(interpretedFrame, processed, traits)
                    return
                }

                if (cam is SimulatedCamera) cam.showTrackingPlanet = trackingFrame
                if (cam is com.indigo.mobileobservatory.simulation.VirtualCamera) cam.showTrackingPlanet = trackingFrame
                val planetFrame = if (!trackingFrame) {
                    if (!previewEpoch.isCurrent(runEpoch)) { cam.recycleBuffer(input.data); return }
                    PlanetCaptureFrame.UNTRACKED
                } else synchronized(planetFrameLock) {
                    if (!previewEpoch.isCurrent(runEpoch)) { cam.recycleBuffer(input.data); return }
                    planetTracking.onFrame(interpretedFrame, traits, admission?.window != null &&
                        admission === recordingAdmission && _isRecording.value, if (trackingEnabled) cam.currentExposureUs.toLong() else 0L,
                        readoutAgeMs, planetOutputBin())
                }

                // Science receives private raw bytes before display/capture binning and before
                // PreviewPipeline takes ownership. Recording keeps its separate bounded copy.
                val geometry = stackFrameGeometry
                if (geometry == null || geometry.first != interpretedFrame.width || geometry.second != interpretedFrame.height ||
                    geometry.third != interpretedFrame.pixelFormat) {
                    stackFrameGeometry = Triple(interpretedFrame.width, interpretedFrame.height, interpretedFrame.pixelFormat)
                }
                if (_liveStackPixelFormat.value != interpretedFrame.pixelFormat) _liveStackPixelFormat.value = interpretedFrame.pixelFormat
                val scienceKey = currentStackKey(interpretedFrame)
                _scienceCaptureReady.value = scienceKey != null
                if (stacking.live.state.value.phase == LiveStackPhase.RUNNING) {
                    if (filterWheelMoving.value) stacking.live.invalidate("filter_moving")
                    else if (scienceKey == null) stacking.live.invalidate("settings_changed")
                    else stacking.acceptFrame(interpretedFrame, scienceKey)
                }

                // SER/PSER retain sensor samples and geometry. Copy before display binning
                // can combine CFA colors or recycle the SDK-owned input buffer.
                if (_isRecording.value && !isSimulationCamera(cam) && rawRecordingLayout != null) {
                    if (scienceKey?.rawCaptureKey() != recordingCaptureKey || scienceKey == null) recordingCaptureChanged = true
                    val initialTemperature = recordingCaptureTemperature
                    val temperature = calibrationTemperature()
                    if (initialTemperature != null && (temperature == null || kotlin.math.abs(temperature - initialTemperature) > 2.0)) recordingCaptureChanged = true
                    enqueueRecordingFrame(interpretedFrame, admission, planetFrame, arrivalMs, readoutUtc, cadence, deliveredAtNs)
                }

                val processed = softwareBinning.apply(interpretedFrame, traits)
                if (!previewEpoch.isCurrent(runEpoch)) {
                    if (processed.data !== interpretedFrame.data) cam.recycleBuffer(interpretedFrame.data)
                    runRecycler(processed.data)
                    return
                }

                val softwareBin = if (processed.data === interpretedFrame.data) 1 else softwareBinning.factor
                if (isSimulationCamera(cam) && admission?.window != null) {
                    val simulatedInput = if (planetOutputBin() == 1) interpretedFrame else processed
                    synchronized(recordingEnqueueLock) {
                        if (admission === recordingAdmission && _isRecording.value &&
                            recordingCrop(admission, planetFrame, simulatedInput) != null) {
                            _recordingDurationMs.value = (arrivalMs - admission.startedMs).coerceAtLeast(0)
                            _recordingFrameCount.value += 1
                        }
                    }
                }
                fulfillFrameSnapshot(interpretedFrame, processed, traits, runEpoch)

                // Retain the science frame behind the picture on screen. A still is
                // written from this frame, so a long exposure saves the exposure the
                // user was looking at instead of a later, unrelated frame.
                retainDisplayedScienceFrame(interpretedFrame, traits,
                    cam.currentExposureUs, cam.currentGain, runEpoch, softwareBin,
                    onDisk = cam.retainLargeExposuresOnDisk && interpretedFrame.data.size > QhyCamera.MAX_RETAINED_FRAME_BYTES,
                    qhy = cam as? QhyCamera)
                if (cam.recordsLiveViewAsScience && autoExpFrameSkip++ % 10 == 0 &&
                    autoExposureController.mode != AutoExposureMode.OFF &&
                    reserveAutoExposure(cam, runEpoch)) {
                    try {
                        val aeMax = if (_longExposureEnabled.value) ExposureLimits.absoluteMaxUs(cam)
                            else ExposureLimits.uiMaxUs(cam, false)
                        autoExposureController.processFrame(processed, cam, exposureMaxUs = aeMax)
                        if (autoExposureController.mode != AutoExposureMode.OFF) {
                            _exposureUs.value = cam.currentExposureUs
                            _gain.value = cam.currentGain
                        }
                    } finally { finishPrimaryWrite(cam) }
                }

                updateSoftwareStackingProgress(cam)

                if (_isRecording.value && !isSimulationCamera(cam) && rawRecordingLayout == null) {
                    enqueueRecordingFrame(CameraCfaLayout.displayFrame(processed, traits), admission, planetFrame, arrivalMs, readoutUtc)
                }

                // Ownership transfers to the preview pipeline after all synchronous readers finish.
                submitPreview(interpretedFrame, processed, traits)
            }
        }
        if (cam is QhyCamera) cam.startPreviewCapture(callback, _recordFormat.value == RecordFormat.FITS)
        else cam.startCapture(callback)
        publishBinImplementation(cam)
        runTraits.set(cameraCfaTraits(cam, selection))
        activePreviewTraits = runTraits.get()
        val generation = cam.scienceCaptureGeneration
        val snapshot = captureSettingsSnapshot(cam)
        // A concurrent control write clears the generation before changing any settings.
        if (generation != null && snapshot != null && cameraManager.activeCamera === cam &&
            cam.scienceCaptureGeneration == generation) scienceProvenance.bind(generation, snapshot)
    }

    private fun currentStackKey(frame: FrameData? = null): StackSessionKey? {
        val cam = cameraManager.activeCamera ?: return null
        if (pendingCaptureChanges.get() != 0 || filterWheelMoving.value || autoExposureController.mode != AutoExposureMode.OFF) return null
        val key = if (frame == null) scienceProvenance.latest(cam.scienceCaptureGeneration)
            else scienceProvenance.frame(frame, cam.scienceCaptureGeneration)
        if (key == null || key.filter != scienceFilter()) return null
        val algorithm = stacking.demosaicAlgorithm.value
        val target = stacking.liveTarget.value
        return if (key.demosaicAlgorithm == algorithm && key.target == target) key
        else key.copy(demosaicAlgorithm = algorithm, target = target)
    }

    private fun cameraCfaTraits(cam: Camera, selection: SerCfaInterpretation): PixelTraits? =
        CameraCfaLayout.effectiveTraits(cam.sciencePixelTraits?.let { traits ->
            if (cam is QhyCamera) traits else traits.copy(roiX = cam.currentRoi.x, roiY = cam.currentRoi.y,
                binning = (cam as? CameraBinningCapable)?.currentHardwareBin ?: 1)
        }, selection)

    private fun cameraCfaLayoutIdentity(cam: Camera): String =
        "${cam.currentPixelFormat}|${cam.currentRoi}|${cam.cropInfo}|${(cam as? CameraBinningCapable)?.currentHardwareBin ?: 1}|${softwareBinning.factor}|${cam.currentReadoutMode}|${(cam as? CameraNativeReadoutModeCapable)?.currentNativeReadoutModeId}"

    private fun cameraCfaPrefKey(identity: String): String = "camera_cfa_" +
        java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun saveCameraCfa(cam: Camera, selection: SerCfaInterpretation) {
        val identity = CameraReferenceIdentity.of(cam)
        val layout = cameraCfaLayoutIdentity(cam)
        cameraCfaChoices[identity] = selection to layout
        if (!cam.cameraInfo?.serialNumber.isNullOrBlank()) prefs.edit()
            .putString(cameraCfaPrefKey(identity), selection.name).putString("${cameraCfaPrefKey(identity)}_layout", layout).apply()
        _cameraCfa.value = selection
    }

    private fun loadCameraCfa(cam: Camera): SerCfaInterpretation {
        val identity = CameraReferenceIdentity.of(cam)
        val stored = cameraCfaChoices[identity]
        val key = cameraCfaPrefKey(identity)
        val saved = stored?.first ?: runCatching { SerCfaInterpretation.valueOf(prefs.getString(key, "AUTO") ?: "AUTO") }
            .getOrDefault(SerCfaInterpretation.AUTO)
        val layout = cameraCfaLayoutIdentity(cam)
        val selected = if (cam.currentPixelFormat.isRgb) SerCfaInterpretation.AUTO else
            CameraCfaLayout.boundSelection(saved, stored?.second ?: prefs.getString("${key}_layout", null), layout)
        if (selected != saved) {
            saveCameraCfa(cam, SerCfaInterpretation.AUTO)
            _statusMessage.value = app.getString(R.string.camera_cfa_layout_changed)
        } else _cameraCfa.value = selected
        return selected
    }

    fun showCameraCfaSettings() {
        if (remoteActive()) {
            val remote = remoteMirror.latest()
            if (remote.camera.state?.lowercase() != "connected") return
            cameraCfaDialogIdentity = remoteCameraCfaIdentity(remote)
            cameraCfaDialogLayout = remoteCameraCfaLayout(remote)
            _showCameraCfaDialog.value = true
            return
        }
        val cam = cameraManager.activeCamera ?: return
        cameraCfaDialogIdentity = CameraReferenceIdentity.of(cam)
        cameraCfaDialogLayout = cameraCfaLayoutIdentity(cam)
        _showCameraCfaDialog.value = true
    }
    fun dismissCameraCfaSettings() { _showCameraCfaDialog.value = false; cameraCfaDialogIdentity = null; cameraCfaDialogLayout = null }

    private fun remoteCameraCfaIdentity(remote: RemoteClientState): String =
        "remote:${remote.hostAddress}:${remote.camera.serialNumber.orEmpty()}:${remote.camera.name.orEmpty()}"

    private fun remoteCameraCfaLayout(remote: RemoteClientState): String {
        val roi = remote.camera.roi
        return "remote:${remote.camera.pixelFormat.orEmpty()}:" +
            "${roi?.x ?: 0},${roi?.y ?: 0},${roi?.width ?: 0},${roi?.height ?: 0}:" +
            "${remote.camera.binning}:${remote.camera.readoutMode.orEmpty()}:" +
            "${remote.camera.nativeReadoutModeId.orEmpty()}:" +
            "${remote.camera.imagingWidth ?: 0}x${remote.camera.imagingHeight ?: 0}"
    }

    private fun cameraCfaChangeIssue(selection: SerCfaInterpretation, resetConfirmed: Boolean, includeSettings: Boolean = true): String? {
        val cam = cameraManager.activeCamera
        return CameraCfaChangePolicy.issue(CameraCfaChangeState(connected = cam?.isOpen?.value == true,
            format = cam?.currentPixelFormat ?: PixelFormat.MONO8,
            recording = _isRecording.value || recordingWriteSession != null || currentRecordingFile != null,
            calibration = stacking.calibration.state.value.busy,
            snapshot = centeringReserved || primaryCaptureOwner.get() != null || frameSnapshots.currentState != null,
            settings = includeSettings && (_cameraCfaApplying.value || pendingCaptureChanges.get() != 0 || _gainWriteInProgress.value || binningSwitching),
            stackExists = stacking.live.state.value.phase !in setOf(LiveStackPhase.EMPTY, LiveStackPhase.CLOSED)), selection, resetConfirmed)
    }

    fun cameraCfaChangeMessage(selection: SerCfaInterpretation, resetConfirmed: Boolean = true): String? {
        if (remoteActive()) return null
        return cameraCfaChangeIssue(selection, resetConfirmed)?.let(::cameraCfaIssueMessage)
    }

    private fun cameraCfaIssueMessage(issue: String): String = app.getString(when (issue) {
        "recording" -> R.string.camera_cfa_busy_recording
        "calibration" -> R.string.camera_cfa_busy_calibration
        "snapshot" -> R.string.camera_cfa_busy_snapshot
        "settings" -> R.string.camera_cfa_busy_settings
        "reset_stack" -> R.string.camera_cfa_reset_stack
        "rgb_not_raw" -> R.string.camera_cfa_rgb
        else -> R.string.camera_cfa_device_changed
    })

    /** Apply is explicit and serialized with all acquisition writes. It never calls setPixelFormat. */
    fun applyCameraCfa(selection: SerCfaInterpretation, resetLiveStack: Boolean = false): Boolean = synchronized(recordingLifecycleLock) {
        if (remoteActive()) {
            val remote = remoteMirror.latest()
            if (remote.camera.state?.lowercase() != "connected") {
                _statusMessage.value = app.getString(R.string.camera_cfa_device_changed)
                return@synchronized false
            }
            if (cameraCfaDialogIdentity != null && cameraCfaDialogIdentity != remoteCameraCfaIdentity(remote)) {
                _statusMessage.value = app.getString(R.string.camera_cfa_device_changed)
                return@synchronized false
            }
            if (cameraCfaDialogLayout != null && cameraCfaDialogLayout != remoteCameraCfaLayout(remote)) {
                _statusMessage.value = app.getString(R.string.camera_cfa_layout_changed)
                dismissCameraCfaSettings()
                return@synchronized false
            }
            if (selection == cameraCfa.value) {
                dismissCameraCfaSettings()
                return@synchronized true
            }
            remoteSubmit(RemoteCommand.SetCameraCfa(selection.name, resetLiveStack))
            dismissCameraCfaSettings()
            return@synchronized true
        }
        val cam = cameraManager.activeCamera ?: return@synchronized false
        if (cameraCfaDialogIdentity != null && cameraCfaDialogIdentity != CameraReferenceIdentity.of(cam)) {
            _statusMessage.value = app.getString(R.string.camera_cfa_device_changed); return@synchronized false
        }
        if (cameraCfaDialogLayout != null && cameraCfaDialogLayout != cameraCfaLayoutIdentity(cam)) {
            _statusMessage.value = app.getString(R.string.camera_cfa_layout_changed); dismissCameraCfaSettings(); return@synchronized false
        }
        if (selection == _cameraCfa.value) { dismissCameraCfaSettings(); return@synchronized true }
        cameraCfaChangeIssue(selection, resetLiveStack)?.let {
            _statusMessage.value = cameraCfaIssueMessage(it); return@synchronized false
        }
        _cameraCfaApplying.value = true
        changeCaptureSettings(cam, layoutChanged = true, onFinished = { _cameraCfaApplying.value = false }) {
            cameraCfaChangeIssue(selection, resetConfirmed = true, includeSettings = false)?.let { error(cameraCfaIssueMessage(it)) }
            if (resetLiveStack) stacking.resetLive()
            previewPipeline.stop(clearFrame = true)
            _previewBitmap.value = null
            saveCameraCfa(cam, selection)
            dismissCameraCfaSettings()
        }
    }

    private fun scienceFilter(): String =
        if (filterWheelConnected.value) "${filterWheelPosition.value}:${currentFilterName()}" else "none"

    private fun captureSettingsSnapshot(cam: Camera): StackSessionKey? {
        val traits = cameraCfaTraits(cam, _cameraCfa.value) ?: return null
        return StackSessionKey(
            camera = "${cam.cameraInfo?.name}/${cam.cameraInfo?.serialNumber}",
            width = cam.currentRoi.width, height = cam.currentRoi.height, format = CameraCfaLayout.effectiveFormat(cam.currentPixelFormat, _cameraCfa.value),
            roi = cam.currentRoi,
            hardwareBin = (cam as? CameraBinningCapable)?.currentHardwareBin ?: 1,
            softwareBin = softwareBinning.factor,
            exposureUs = cam.currentExposureUs.toDouble(), gain = cam.currentGain,
            filter = scienceFilter(),
            readout = "${cam.currentReadoutMode}/${(cam as? CameraNativeReadoutModeCapable)?.currentNativeReadoutModeId}",
            offset = (cam as? CameraOffsetCapable)?.takeIf { it.offsetSupported }?.currentOffset,
            pixelTraits = traits,
            demosaicAlgorithm = stacking.demosaicAlgorithm.value,
            sensorOriginX = traits.roiX - cam.currentRoi.x,
            sensorOriginY = traits.roiY - cam.currentRoi.y
        )
    }

    private fun connectedCameraTemperatureC(): Double? = (cameraManager.activeCamera as? CoolingCapable)
        ?.takeIf { it.coolingInfo.value != null }?.tempHistory?.value?.lastOrNull()?.sensorTenths?.div(10.0)

    private fun calibrationTemperature(): Double? {
        // Legacy adapters initialise temperature to zero without a validity flag. Treat this
        // ambiguous value as unknown, including an actual 0 °C reading, instead of guessing.
        return (cameraManager.activeCamera as? CoolingCapable)?.sensorTempTenths?.value
            ?.takeIf { it != 0 }?.div(10.0)
    }

    /** Same readiness checks power the inline guide and the actual start action. */
    fun liveStackStartIssue(): String? {
        if (remoteActive()) return null
        if (centeringReserved || primaryCaptureOwner.get() != null) return "settings_busy"
        val cam = cameraManager.activeCamera ?: return "connect_camera"
        if (!cam.recordsLiveViewAsScience) return "preview_only_camera"
        if (cam.requiresHighBitScienceCapture) return "high_bit_science_required"
        if (cam.sciencePixelTraits == null) return "unknown_science_layout"
        if (filterWheelMoving.value || _gainWriteInProgress.value || binningSwitching || pendingCaptureChanges.get() != 0) {
            return "settings_busy"
        }
        // Adapters with software long-exposure averaging synthesize long exposures. Until an adapter supplies explicit
        // completed-exposure provenance, never count partial averages as independent exposures.
        if (cam.supportsSoftwareStacking && cam.currentExposureUs > cam.hwExposureMaxUs) {
            return "software_exposure_unknown"
        }
        if (autoExposureController.mode != AutoExposureMode.OFF) {
            return "disable_auto_exposure"
        }
        if (_previewPaused.value || !cam.isCapturing.value) return "capture_paused"
        val key = liveStackPlanningKey() ?: return "wait_frame"
        return stacking.liveInputIssue(key)
    }

    fun liveStackDiagnostic(): com.indigo.mobileobservatory.stacking.LiveInputDiagnostic? {
        val key = liveStackPlanningKey() ?: return null
        return stacking.liveInputBudgetSnapshot(key)
    }

    /** Explicit recovery, using actual device bins. Never silently crop or discard calibration. */
    fun recommendedLiveStackBin(): Int? {
        val calibration = stacking.calibration.state.value
        if (_isRecording.value || recordingWriteSession != null || currentRecordingFile != null ||
            !calibration.initialized || calibration.busy || calibration.selectedIds.isNotEmpty() ||
            stacking.live.state.value.phase != LiveStackPhase.EMPTY ||
            liveStackStartIssue() !in setOf("processing_size", "memory_budget")) return null
        val cam = cameraManager.activeCamera as? CameraBinningCapable ?: return null
        val info = cameraManager.activeCamera?.cameraInfo ?: return null
        val key = liveStackPlanningKey() ?: return null
        return LiveStackAdmission.recommendHardwareBin(key, info.sensorWidth, info.sensorHeight,
            cam.supportedHardwareBins, stacking.liveMemoryBudgetBytes, stacking.planningSystemBudget)
    }

    fun recommendedLiveStackRoi(): Roi? {
        val budgetIssue = liveStackStartIssue()
        if (budgetIssue !in setOf("processing_size", "memory_budget", "input_budget", "bayer_hardware_bin")) return null
        val context = buildStackRoiContext() ?: return null
        if (context.blockedReason != null) return null
        val target = stacking.liveMemoryBudgetBytes
        return StackRoiPlanner.maximum(context.copy(budgetBytes = target), StackRoiAspect.SENSOR)
    }

    private fun liveStackPlanningKey(): StackSessionKey? {
        val cam = cameraManager.activeCamera ?: return null
        return currentStackKey() ?: if (cam is QhyCamera && cam.isContinuous16Capture) captureSettingsSnapshot(cam) else null
    }

    fun useRecommendedLiveStackRoi() {
        val context = stackRoiContext() ?: return
        val roi = recommendedLiveStackRoi() ?: return
        applyStackRoi(context, roi)
    }

    fun useRecommendedLiveStackBin() { recommendedLiveStackBin()?.let(::setBinning) }

    fun stackRoiContext(): StackRoiContext? = buildStackRoiContext()

    private fun buildStackRoiContext(ignorePendingCaptureChanges: Boolean = false): StackRoiContext? {
        val cam = cameraManager.activeCamera ?: return null
        if (!cam.recordsLiveViewAsScience || !cam.supportsHostRoi) return null
        val key = captureSettingsSnapshot(cam)?.copy(target = stacking.liveTarget.value,
            demosaicAlgorithm = stacking.demosaicAlgorithm.value) ?: return null
        if (key.width < 1 || key.height < 1 || key.softwareBin < 1) return null
        val calibration = stacking.calibration.state.value
        val blocked = when {
            _isRecording.value || recordingWriteSession != null || currentRecordingFile != null -> "recording_active"
            primaryCaptureOwner.get() != null || frameSnapshots.currentState != null -> "roi_capture_busy"
            (!ignorePendingCaptureChanges && pendingCaptureChanges.get() != 0) || binningSwitching ||
                _cameraCfaApplying.value || _gainWriteInProgress.value -> "settings_busy"
            stacking.live.state.value.phase != LiveStackPhase.EMPTY -> "reset_live_first"
            stacking.hasPlanetaryWork() -> "finish_offline_first"
            !calibration.initialized || calibration.busy -> "calibration_busy"
            calibration.selectedIds.isNotEmpty() -> "roi_calibration_selected"
            else -> null
        }
        return StackRoiContext(key, _imagingWidth.value, _imagingHeight.value, stacking.liveMemoryBudgetBytes,
            stacking.calibration.memoryBytes, calibration.selectedIds.isNotEmpty(), cam.roiMinWidth, cam.roiMinHeight,
            cam.roiWidthStep, cam.roiHeightStep, blocked, stacking.planningSystemBudget)
    }

    /** Returns whether the request was accepted. Final SDK/restart outcome is published to
     * stackRoiApplyState, shared by the capture and stacking planners. */
    fun applyStackRoi(expected: StackRoiContext, roi: Roi): Boolean = synchronized(recordingLifecycleLock) {
        if (_stackRoiApplyState.value.phase == StackRoiApplyPhase.APPLYING) return@synchronized false
        fun rejected(reason: String = "settings_changed"): Boolean {
            _stackRoiApplyState.value = StackRoiApplyState(StackRoiApplyPhase.FAILED, reason)
            return false
        }
        val camera = cameraManager.activeCamera ?: return@synchronized rejected("camera_disconnected")
        val current = stackRoiContext() ?: return@synchronized rejected()
        if (current.layoutIdentity != expected.layoutIdentity) return@synchronized rejected()
        current.blockedReason?.let { return@synchronized rejected(it) }
        if (roi.x < 0 || roi.y < 0 || roi.width < current.minWidth || roi.height < current.minHeight ||
            roi.x.toLong() + roi.width > current.sensorWidth || roi.y.toLong() + roi.height > current.sensorHeight ||
            roi.width % current.widthStep != 0 || roi.height % current.heightStep != 0 || current.issue(roi) != null) {
            return@synchronized rejected()
        }
        if (cameraManager.activeCamera !== camera) return@synchronized rejected("camera_disconnected")
        _stackRoiApplyState.value = StackRoiApplyState(StackRoiApplyPhase.APPLYING)
        var applied = false
        var failureReason = "roi_apply_failed"
        changeCaptureSettings(camera, layoutChanged = true, keepPlanetFraming = false, onFinished = {
            _stackRoiApplyState.value = if (applied && cameraManager.activeCamera === camera)
                StackRoiApplyState(StackRoiApplyPhase.APPLIED)
            else StackRoiApplyState(StackRoiApplyPhase.FAILED, failureReason)
            if (_stackRoiApplyState.value.phase == StackRoiApplyPhase.FAILED)
                _statusMessage.value = app.getString(if (failureReason == "settings_changed")
                    R.string.stack_roi_changed else R.string.stack_roi_failed)
        }, onFailure = { failure ->
            applied = false
            failureReason = when (failure.message) {
                "settings_changed", "recording_active", "calibration_busy", "roi_calibration_selected",
                "roi_capture_busy", "reset_live_first", "finish_offline_first" -> failure.message!!
                else -> "roi_apply_failed"
            }
        }) {
            check(!_isRecording.value && recordingWriteSession == null && currentRecordingFile == null) { "recording_active" }
            val latest = buildStackRoiContext(ignorePendingCaptureChanges = true) ?: error("settings_changed")
            latest.blockedReason?.let { error(it) }
            check(latest.layoutIdentity == expected.layoutIdentity && latest.issue(roi) == null) { "settings_changed" }
            camera.setRoi(roi)
            _roi.value = camera.currentRoi
            check(camera.currentRoi == roi) { "roi_apply_failed" }
            applied = true
        }
    }

    fun setStackPlanningBin(bin: Int) {
        val context = stackRoiContext() ?: return
        if (context.blockedReason == null) setBinning(bin)
    }

    fun startLiveStack() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StartLiveStack)
            return
        }
        val rawIssue = liveStackStartIssue()
        val diagnostic = liveStackDiagnostic()
        FileLogger.i(TAG, "Live stack requested camera=${cameraManager.activeCamera?.cameraInfo?.name} " +
            "input=$stackFrameGeometry appBin=${_binning.value} target=${stacking.liveTarget.value} " +
            "demosaic=${stacking.demosaicAlgorithm.value} budget=${stacking.liveMemoryBudgetBytes} " +
            "ceiling=${stacking.memoryBudgetBytes} issue=${rawIssue ?: "none"} " +
            "diagnostic=${com.indigo.mobileobservatory.stacking.liveStackDiagnosticText(diagnostic)}")
        rawIssue?.let {
            FileLogger.w(TAG, "Live stack rejected: $it diagnostic=" +
                com.indigo.mobileobservatory.stacking.liveStackDiagnosticText(diagnostic))
            stacking.report(it)
            return
        }
        val key = currentStackKey() ?: run { stacking.report("wait_frame"); return }
        synchronized(recordingLifecycleLock) {
            if (centeringReserved) { stacking.report("settings_busy"); return }
            if (stacking.live.state.value.phase == LiveStackPhase.PAUSED) stacking.live.resume(key)
            else if (stacking.live.state.value.phase == LiveStackPhase.EMPTY) {
                updateLiveStackCaptureLimit(_recordLimit.value)
                stacking.startLive(key)
            }
        }
        if (stacking.live.state.value.phase == LiveStackPhase.RUNNING) {
            if (_focusAssistEnabled.value) toggleFocusAssist()
            if (!stacking.showLiveStack.value) stacking.toggleLiveDisplay()
        }
    }

    fun pauseLiveStack() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.PauseLiveStack)
            return
        }
        stacking.live.pause()
    }

    /** Removes the limit, then resumes the paused live stack without discarding its result. */
    fun continueLiveStackAfterCaptureLimit() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ContinueLiveStack)
            return
        }
        val session = stacking.live.state.value
        if (session.phase != LiveStackPhase.PAUSED || session.reason != LiveStackSession.CAPTURE_LIMIT_REASON) return
        setRecordLimit(RecordLimit(RecordLimitType.NONE, 0))
        startLiveStack()
    }

    fun resetLiveStack() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ResetLiveStack)
            return
        }
        stacking.resetLive()
    }

    private fun updateLiveStackCaptureLimit(limit: RecordLimit) {
        stacking.live.updateCaptureLimit(recordingLimitForLiveStack(limit))
    }

    private fun recordingLimitForLiveStack(limit: RecordLimit): LiveCaptureLimit? = when (limit.type) {
        RecordLimitType.NONE -> null
        RecordLimitType.FRAMES -> LiveCaptureLimit(frames = limit.value.toLong())
        RecordLimitType.TIME -> LiveCaptureLimit(exposureSeconds = limit.value.toDouble())
    }

    fun resumeCaptureForStacking() {
        val cam = cameraManager.activeCamera ?: return
        if (primaryCaptureOwner.get() != null || pausedQhyForCentering.get() === cam) {
            _statusMessage.value = app.getString(R.string.polar_capture_busy)
            return
        }
        synchronizePreviewCapture(cam, paused = false)
    }

    /** Pause/resume obey the same boundary as settings writes. UI only changes the desired
     * state immediately; a resume must never start a new SDK reader in the middle of a write. */
    private fun synchronizePreviewCapture(cam: Camera, paused: Boolean) {
        reservePrimaryWrite(cam)?.let { _statusMessage.value = it; return }
        _previewPaused.value = paused
        if (paused) {
            previewPipeline.cancelInspection()
            cancelPendingFrameSnapshot("preview_paused")
            stacking.live.pause("capture_paused")
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                captureSettingsMutex.withLock {
                    if (cameraManager.activeCamera !== cam) return@withLock
                    if (_previewPaused.value) {
                        invalidatePreviewRun()
                        cam.stopCapture()
                        scienceProvenance.clear()
                        _scienceCaptureReady.value = false
                        stopExposureTimer()
                    } else if (!cam.isCapturing.value) {
                        stacking.live.onCaptureRestarted()
                        startPreview()
                    }
                }
            } catch (failure: CancellationException) { throw failure }
            catch (failure: Throwable) {
                Log.e(TAG, "Preview capture transition failed", failure)
                _statusMessage.value = failure.message.orEmpty()
            }
        }.invokeOnCompletion { finishPrimaryWrite(cam) }
    }

    // A DSLR keeps its Live View callback through control writes. Simulators and science
    // cameras instead bind new frame geometry and provenance when acquisition restarts.
    private fun restartsOnSettingsChange(cam: Camera) = cam.recordsLiveViewAsScience || isSimulationCamera(cam)

    private fun invalidateStackSettings(
        layoutChanged: Boolean = false,
        keepPlanetFraming: Boolean = false,
        retireCallback: Boolean = true
    ) {
        invalidatePreviewRun(keepPlanetFraming, retireCallback)
        reselectFocusTarget()
        stacking.live.invalidate("settings_changed")
        scienceProvenance.clear()
        _scienceCaptureReady.value = false
        if (_isRecording.value && rawRecordingLayout != null) recordingCaptureChanged = true
        if (layoutChanged) {
            // Finish queued bytes using their original CFA/alignment before a camera mode or
            // ROI can change the interpretation of subsequently delivered samples.
            if (_isRecording.value || recordingWriteSession != null || currentRecordingFile != null) stopLocalRecording()
            clearDisplayedScienceFrame()
            stackFrameGeometry = null
            _liveStackPixelFormat.value = null
        }
    }

    /** Serialize stop -> control writes -> fresh SDK acquisition; never relabel buffered frames. */
    private fun changeCaptureSettings(cam: Camera, layoutChanged: Boolean = false, keepPlanetFraming: Boolean = true,
                                      onFinished: () -> Unit = {}, onFailure: (Throwable) -> Unit = {},
                                      action: suspend () -> Unit): Boolean {
        reservePrimaryWrite(cam)?.let { reason ->
            onFinished()
            _statusMessage.value = reason
            return false
        }
        pendingCaptureChanges.incrementAndGet()
        invalidateStackSettings(layoutChanged, keepPlanetFraming, retireCallback = restartsOnSettingsChange(cam))
        viewModelScope.launch(Dispatchers.IO) {
            try {
                applyCaptureSettingsAndRestart(cam, action)
            } catch (failure: CancellationException) { throw failure }
            catch (failure: Throwable) {
                Log.e(TAG, "Camera settings/acquisition restart failed", failure)
                _statusMessage.value = failure.message.orEmpty()
                onFailure(failure)
            } finally { pendingCaptureChanges.decrementAndGet(); onFinished() }
        }.invokeOnCompletion { finishPrimaryWrite(cam) }
        return true
    }

    private suspend fun applyCaptureSettingsAndRestart(cam: Camera, action: suspend () -> Unit) {
        captureSettingsMutex.withLock {
            if (cameraManager.activeCamera !== cam) return@withLock
            // Layout changes request stop synchronously. Finish the old file with its frozen
            // layout before the SDK or per-frame FITS metadata can observe new settings.
            val finishing = synchronized(recordingLifecycleLock) {
                recordingWriteSession?.takeIf { !_isRecording.value }
            }
            finishing?.awaitCompletion()
            if (cameraManager.activeCamera !== cam) return@withLock
            check(synchronized(guideOperationLock) { !guideUsesPhysicalCamera(cam) }) {
                app.getString(R.string.capture_camera_in_use_by_guider)
            }
            check(primaryCaptureOwner.get() == null) { app.getString(R.string.polar_capture_busy) }
            // DSLR/mirrorless Live View (!recordsLiveViewAsScience) is a framing preview, not
            // recorded science frames; stopping/restarting capture on every Exposure/ISO/LX edit
            // would send EndLiveView + StartLiveView and slam the DSLR reflex mirror up and down.
            // A simulated source uses this same epoch-bound frame callback for ROI and tracking.
            // Its frames have no science provenance, but it still needs a fresh run after invalidation.
            val restart = cam.isCapturing.value && restartsOnSettingsChange(cam)
            if (restart) {
                invalidatePreviewRun(keepPlanetFraming = true)
                cam.stopCapture()
            }
            try {
                action()
                if (cameraManager.activeCamera === cam && cam is CameraBinningCapable && cam.binningStateVerified) {
                    val selectedBin = _binning.value
                    if (cam.currentHardwareBin.toLong() * softwareBinning.factor != selectedBin.toLong() ||
                        requiresColourBinFallback(cam)) {
                        applyBinning(cam, selectedBin)
                    } else {
                        syncBinningState(cam, selectedBin)
                    }
                }
            } finally {
                if (restart && cameraManager.activeCamera === cam && !_previewPaused.value) startPreview(keepPlanetFraming = true)
            }
        }
    }

    private fun reportRecordingDrop() {
        val dropped = recordDroppedFrames.incrementAndGet()
        if (dropped == 1L || dropped % 100L == 0L) {
            Log.w(TAG, "Recording queue full, dropped=$dropped")
        }
    }

    // Caller holds recordingEnqueueLock. A missed detection supplies the last valid window.
    // A null or incompatible window here means the original writer layout no longer applies.
    private fun recordingCrop(admission: RecordingAdmission, planet: PlanetCaptureFrame, frame: FrameData): Roi? {
        if (admission.layoutChanged) return null
        val window = admission.window ?: return null
        window.position(planet.crop, frame.width, frame.height)?.let { return it }
        admission.layoutChanged = true
        viewModelScope.launch(Dispatchers.Default) {
            synchronized(recordingLifecycleLock) {
                if (admission === recordingAdmission && _isRecording.value) {
                    stopLocalRecording()
                    _statusMessage.value = app.getString(R.string.planet_record_layout_changed)
                }
            }
        }
        return null
    }

    private fun enqueueRecordingFrame(
        frame: FrameData, admission: RecordingAdmission?, planet: PlanetCaptureFrame, arrivalMs: Long,
        readoutUtc: Instant?, cadence: SolarFrameCadence? = null, deliveredAtNs: Long = 0L
    ): Unit = synchronized(recordingEnqueueLock) {
        if (!_isRecording.value || admission == null || admission !== recordingAdmission || cadence !== solarRecordingCadence) return
        val crop = if (admission.window == null) null else recordingCrop(admission, planet, frame) ?: return
        val elapsedMs = (arrivalMs - admission.startedMs).coerceAtLeast(0)
        if (recordWriteQueue.remainingCapacity() == 0) { reportRecordingDrop(); return }
        val width = crop?.width ?: frame.width
        val height = crop?.height ?: frame.height
        val sourcePixels = frame.width.toLong() * frame.height
        if (frame.width <= 0 || frame.height <= 0 || sourcePixels > frame.data.size / frame.bytesPerPixel) {
            reportRecordingDrop()
            return
        }
        val size = width * height * frame.bytesPerPixel
        if (size > QhyCamera.MAX_RETAINED_FRAME_BYTES && cameraManager.activeCamera is QhyCamera && recordWriteQueue.isNotEmpty()) {
            reportRecordingDrop()
            return
        }
        val copy = recordBufferPool.acquire(size)
        if (crop == null) System.arraycopy(frame.data, 0, copy, 0, size)
        else PlanetRecordingWindow.copyRows(frame, crop, copy)
        val sample = QueuedSample(frame.copy(data = copy, width = width, height = height), readoutUtc, elapsedMs,
            crop?.takeIf { width != frame.width || height != frame.height })
        if (!recordWriteQueue.offer(sample)) {
            recordBufferPool.release(copy)
            reportRecordingDrop()
        } else cadence?.observe(deliveredAtNs)
    }

    private fun canonicalRecordingFrame(frame: FrameData): FrameData {
        val layout = rawRecordingLayout ?: return frame
        check(frame.width == layout.width && frame.height == layout.height && frame.pixelFormat == layout.format) {
            "Recording pixel layout changed; start a new recording"
        }
        // enqueueRecordingFrame already copied camera bytes into the recording-only pool.
        return RawRecordingNormalizer.normalizeOwnedInPlace(frame, layout.traits)
    }

    private fun startRecordWriteThread(solarCadence: SolarFrameCadence? = null) {
        lateinit var session: RecordingWriteSession<QueuedSample>
        var limitReached = false
        session = RecordingWriteSession(
            queue = recordWriteQueue,
            write = { sample ->
                val frame = sample.frame
                val ser = serWriter
                val pser = pserWriter
                val mp4 = mp4Writer
                val fits = fitsSequenceWriter
                when {
                    ser != null && ser.isOpen -> {
                        val before = ser.currentFrameCount
                        ser.writeFrame(canonicalRecordingFrame(frame), sample.readoutUtc)
                        check(ser.currentFrameCount == before + 1) { "recording_frame_not_written" }
                        _recordingFrameCount.value = ser.currentFrameCount
                        _recordingBytes.value = ser.totalBytesWritten
                    }
                    pser != null && pser.isOpen -> {
                        val before = pser.currentFrameCount
                        pser.writeFrame(canonicalRecordingFrame(frame), sample.readoutUtc)
                        check(pser.currentFrameCount == before + 1) { "recording_frame_not_written" }
                        _recordingFrameCount.value = pser.currentFrameCount
                        _recordingBytes.value = pser.totalBytesWritten
                    }
                    mp4 != null && mp4.isOpen -> {
                        mp4.wbRedGain = frameProcessor.wbRedGain
                        mp4.wbGreenGain = frameProcessor.wbGreenGain
                        mp4.wbBlueGain = frameProcessor.wbBlueGain
                        mp4.writeFrame(frame)
                        _recordingFrameCount.value = mp4.currentFrameCount
                        _recordingBytes.value = mp4.totalBytesWritten
                    }
                    fits != null && fits.isOpen -> {
                        applyFitsRecordingMeta(fits)
                        val snapshot = CameraCfaLayout.canonicalOwned(frame, recordingDisplayTraits)
                        fits.configuredFormat = snapshot.frame.pixelFormat
                        fits.writeFrame(snapshot.frame, sample.readoutUtc, snapshot.verifiedSamples, sample.recordingCrop)
                        _recordingFrameCount.value = fits.currentFrameCount
                        _recordingBytes.value = fits.totalBytesWritten
                    }
                    else -> error("recording_writer_unavailable")
                }
                _recordingDurationMs.value = sample.elapsedMs
                val limit = _recordLimit.value
                val shouldStop = when (limit.type) {
                    RecordLimitType.FRAMES -> _recordingFrameCount.value >= limit.value
                    RecordLimitType.TIME -> _recordingDurationMs.value >= limit.value * 1000L
                    RecordLimitType.NONE -> false
                }
                if (solarCadence == null && shouldStop && !limitReached && !session.hasFailed) {
                    limitReached = true
                    synchronized(recordingEnqueueLock) { _isRecording.value = false }
                    planetTracking.recordingStopped()
                    recordingSaveToGallery = true
                    _recordingFinalizing.value = true
                    session.requestStop()
                    _statusMessage.value = app.getString(R.string.recording_limit_reached)
                }
            },
            release = { recordBufferPool.release(it.frame.data) },
            closeWriter = ::closeRecorders,
            onFailure = { outcome ->
                synchronized(recordingEnqueueLock) { _isRecording.value = false }
                planetTracking.recordingStopped()
                _recordingFinalizing.value = true
                FileLogger.e(TAG, outcome.failure.orEmpty(), outcome.cause)
                _statusMessage.value = app.getString(R.string.recording_error_detail,
                    outcome.cause?.message ?: outcome.failure.orEmpty())
            },
            onFinished = { outcome -> synchronized(recordingLifecycleLock) {
                if (recordingWriteSession === session) {
                    FileLogger.i(TAG, "Recording summary written=${_recordingFrameCount.value} " +
                        "durationMs=${_recordingDurationMs.value} dropped=${recordDroppedFrames.get()} " +
                        "bytes=${_recordingBytes.value} debug=${com.indigo.mobileobservatory.BuildConfig.DEBUG}")
                    val stoppedByUser = recordingSaveToGallery && !limitReached
                    val layoutChanged = recordingAdmission?.layoutChanged == true
                    finishRecordingResources(outcome)
                    recordingWriteSession = null
                    _recordingFinalizing.value = false
                    if (outcome.succeeded && stoppedByUser) _statusMessage.value = app.getString(
                        if (layoutChanged) R.string.planet_record_layout_changed else R.string.recording_stopped)
                }
            } }
        )
        recordingWriteSession = session
        try { session.start() }
        catch (error: Throwable) { recordingWriteSession = null; throw error }
    }

    /** Only the owning session calls this once it has finished every accepted write. */
    private fun closeRecorders() {
        var failure: Throwable? = null
        fun close(action: () -> Unit) {
            try { action() }
            catch (error: Throwable) { if (failure == null) failure = error else failure!!.addSuppressed(error) }
        }
        close { serWriter?.close() }; serWriter = null
        close { pserWriter?.close() }; pserWriter = null
        close { mp4Writer?.close() }; mp4Writer = null
        close { fitsSequenceWriter?.close() }; fitsSequenceWriter = null
        failure?.let { throw it }
    }

    fun setExposure(us: Float) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetExposure(us))
            return
        }
        val cam = cameraManager.activeCamera ?: return
        val uiMax = ExposureLimits.uiMaxUs(cam, _longExposureEnabled.value)
        val uiMin = cam.exposureRange.min
        val clamped = us.coerceIn(uiMin, uiMax)
        if (clamped != us) {
            _statusMessage.value = app.getString(
                R.string.exposure_clamped,
                ImageUtils.formatExposure(clamped)
            )
        }
        if (pendingCaptureChanges.get() == 0 && clamped == cam.currentExposureUs) {
            reservePrimaryWrite(cam)?.let { _statusMessage.value = it; return }
            try {
                // A same-value readback starts no new acquisition. Keep the current frame callback valid.
                _exposureUs.value = cam.currentExposureUs
            } finally { finishPrimaryWrite(cam) }
            return
        }
        changeCaptureSettings(cam) {
            exposureWriteMutex.withLock {
                cam.setExposureTime(clamped)
                if (cameraManager.activeCamera === cam) {
                    _exposureUs.value = cam.currentExposureUs
                    updateSoftwareStackingProgress(cam)
                }
            }
        }
    }

    fun toggleLongExposure() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetLongExposure(!remoteMirror.latest().camera.longExposureEnabled))
            return
        }
        val cam = cameraManager.activeCamera ?: return
        changeCaptureSettings(cam) {
            val newState = !_longExposureEnabled.value
            _longExposureEnabled.value = newState
            cam.longExposureEnabled = newState
            refreshExposureUiLimits()
            updateSoftwareStackingProgress(cam)
            exposureWriteMutex.withLock {
                if (!newState) {
                    val shortMax = ExposureLimits.uiMaxUs(cam, false)
                    if (cam.currentExposureUs > shortMax) cam.setExposureTime(shortMax)
                    _longExposureProgress.value = ""
                }
                if (cameraManager.activeCamera === cam) _exposureUs.value = cam.currentExposureUs
            }
        }
    }

    fun getExposureMax(): Float = _exposureUiMaxUs.value

    private fun refreshExposureUiLimits() {
        val cam = cameraManager.activeCamera
        if (cam == null) {
            _exposureUiMinUs.value = 1f
            _exposureUiMaxUs.value = ExposureLimits.SHORT_MAX_US
            return
        }
        val long = _longExposureEnabled.value
        _exposureUiMinUs.value = ExposureLimits.uiMinUs(cam, long)
        _exposureUiMaxUs.value = ExposureLimits.uiMaxUs(cam, long)
    }

    private fun updateSoftwareStackingProgress(cam: Camera) {
        if (!cam.supportsSoftwareStacking) {
            if (_longExposureProgress.value.isNotEmpty()) _longExposureProgress.value = ""
            return
        }
        val progress = cam.softwareStackingProgress
        _longExposureProgress.value = if (progress != null && progress.second > 1) {
            "${progress.first}/${progress.second}"
        } else {
            ""
        }
    }

    fun setGain(value: Float) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetGain(value))
            return
        }
        val cam = cameraManager.activeCamera ?: return
        changeCaptureSettings(cam) {
            gainWriteMutex.withLock {
                _gainWriteInProgress.value = true
                try {
                    cam.setGain(value)
                    if (cameraManager.activeCamera === cam) {
                        syncGainState(cam)
                    }
                } finally {
                    _gainWriteInProgress.value = false
                }
            }
        }
    }

    fun setOffset(value: Float) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetOffset(value))
            return
        }
        val cam = cameraManager.activeCamera ?: return
        val camera = (cam as? CameraOffsetCapable)
            ?.takeIf { it.offsetSupported } ?: return
        changeCaptureSettings(cam) {
            camera.setOffset(value)
            syncOffsetCapability(cam)
        }
    }

    fun setUsbBandwidth(value: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetUsbBandwidth(value))
            return
        }
        val camera = cameraManager.activeCamera ?: return
        val capable = camera as? CameraUsbBandwidthCapable ?: return
        reservePrimaryWrite(camera)?.let { _statusMessage.value = it; return }
        viewModelScope.launch(Dispatchers.IO) {
            if (cameraManager.activeCamera === camera && capable.setUsbBandwidth(value)) {
                syncUsbBandwidthCapability(camera)
                val info = camera.cameraInfo ?: return@launch
                val applied = capable.currentUsbBandwidth ?: return@launch
                deviceSettings.saveCameraUsbBandwidth(
                    cameraSettingsId(info),
                    camera.currentPixelFormat,
                    applied
                )
            }
        }.invokeOnCompletion { finishPrimaryWrite(camera) }
    }

    @Volatile private var pixelFormatSwitching = false

    /**
     * QHY changes bit depth by re-initialising (and sometimes re-enumerating)
     * the camera, which takes seconds — never run it on the UI thread, and
     * ignore taps while one switch is still in flight.
     */
    fun setPixelFormat(format: PixelFormat): Unit = synchronized(recordingLifecycleLock) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetPixelFormat(format.name))
            return
        }
        if (trackedReadoutLocked()) return
        val cam = cameraManager.activeCamera ?: return
        if (pixelFormatSwitching) return
        pixelFormatSwitching = true
        changeCaptureSettings(cam, layoutChanged = true, onFinished = { pixelFormatSwitching = false }) {
            try {
                frameProcessor.resetBitShiftDetection(
                    forceDeclaredLayout = cam is PlayerOneCamera &&
                        cam.currentReadoutMode == ReadoutMode.HDR
                )
                cam.setPixelFormat(format)
                applySavedUsbBandwidth(cam)
                if (cam.currentPixelFormat != format) {
                    _statusMessage.value =
                        app.getString(R.string.pixel_format_switch_failed, format.displayName)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "setPixelFormat failed", e)
            } finally {
                _pixelFormat.value = cam.currentPixelFormat
                _supportedPixelFormats.value = cam.supportedPixelFormats
                syncGainState(cam)
                syncOffsetCapability(cam)
                syncUsbBandwidthCapability(cam)
            }
        }
    }

    fun setReadoutMode(mode: ReadoutMode): Unit = synchronized(recordingLifecycleLock) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetReadoutMode(mode.name))
            return
        }
        if (trackedReadoutLocked()) return
        val cam = cameraManager.activeCamera ?: return
        changeCaptureSettings(cam, layoutChanged = true) {
            cam.setReadoutMode(mode)
            _readoutMode.value = cam.currentReadoutMode
            syncGainState(cam)
            _pixelFormat.value = cam.currentPixelFormat
            _supportedPixelFormats.value = cam.supportedPixelFormats
            syncOffsetCapability(cam)
            frameProcessor.resetBitShiftDetection(
                forceDeclaredLayout = cam is PlayerOneCamera && cam.currentReadoutMode == ReadoutMode.HDR
            )
        }
    }

    fun setNativeReadoutMode(id: String) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetNativeReadoutMode(id))
            return
        }
        val cam = cameraManager.activeCamera ?: return
        val camera = cam as? CameraNativeReadoutModeCapable ?: return
        changeCaptureSettings(cam, layoutChanged = true) {
            if (camera.setNativeReadoutMode(id)) {
                _nativeReadoutModes.value = camera.supportedNativeReadoutModes
                _nativeReadoutModeId.value = camera.currentNativeReadoutModeId
                _pixelFormat.value = cameraManager.activeCamera?.currentPixelFormat ?: _pixelFormat.value
                _supportedPixelFormats.value = cameraManager.activeCamera?.supportedPixelFormats ?: _supportedPixelFormats.value
                _roi.value = cameraManager.activeCamera?.currentRoi ?: _roi.value
                cameraManager.activeCamera?.let(::updateImagingSize)
                cameraManager.activeCamera?.let(::syncGainState)
                syncOffsetCapability(cameraManager.activeCamera)
            } else {
                error(app.getString(R.string.native_readout_switch_failed))
            }
        }
    }

    fun cameraDefaults(): CameraDefaults? {
        if (remoteActive()) {
            return remoteMirror.latest().camera.defaults?.let(::remoteCameraDefaults)
        }
        val info = cameraManager.activeCamera?.cameraInfo ?: return null
        return deviceSettings.cameraDefaults(cameraSettingsId(info))
    }

    fun saveCameraDefaults(settings: CameraDefaults, onSaved: (CameraDefaults) -> Unit = {}) =
        saveCameraDefaults(settings, onSaved, onFailure = {})

    fun saveCameraDefaults(settings: CameraDefaults, onSaved: (CameraDefaults) -> Unit = {},
        onFailure: (Throwable) -> Unit) {
        if (remoteActive()) {
            val command = RemoteCommand.SaveCameraDefaults(
                readoutMode = settings.readoutMode?.name,
                nativeReadoutModeId = settings.nativeReadoutModeId,
                gain = settings.gain,
                offset = settings.offset,
                pixelFormat = settings.pixelFormat?.name,
                includeOverscan = settings.includeOverscan
            )
            viewModelScope.launch {
                runCatching { remoteClient.saveCameraDefaults(command) }
                    .onSuccess { saved ->
                        onSaved(saved?.let(::remoteCameraDefaults) ?: settings)
                    }
                    .onFailure(onFailure)
            }
            return
        }
        if (primaryCaptureOwner.get() != null) { onFailure(IllegalStateException("Reference capture in progress")); return }
        val camera = cameraManager.activeCamera
        val info = camera?.cameraInfo
        if (camera == null || info == null) { onFailure(IllegalStateException("device_changed")); return }
        val normalized = settings.gain?.let { GainValueNormalizer.normalize(camera.gainCapability, it) }
        val normalizedSettings = settings.copy(gain = normalized)
        reservePrimaryWrite(camera)?.let { reason ->
            _statusMessage.value = reason
            onFailure(IllegalStateException(reason))
            return
        }
        pendingCaptureChanges.incrementAndGet()
        val layoutChanged = settings.pixelFormat?.let { it != camera.currentPixelFormat } == true ||
            settings.readoutMode?.let { it != camera.currentReadoutMode } == true ||
            settings.nativeReadoutModeId?.let { it != (camera as? CameraNativeReadoutModeCapable)?.currentNativeReadoutModeId } == true ||
            (camera is QhyCamera && settings.includeOverscan != camera.includeOverscan)
        invalidateStackSettings(layoutChanged = layoutChanged, retireCallback = restartsOnSettingsChange(camera))
        viewModelScope.launch(Dispatchers.IO) {
            try {
                var applied = false
                applyCaptureSettingsAndRestart(camera) {
                    if (cameraManager.activeCamera !== camera) error("device_changed")
                    applyCameraDefaults(camera, normalizedSettings, requireReadout = true)
                    applied = true
                }
                if (!applied || cameraManager.activeCamera !== camera) error("device_changed")
                val persistedSettings = normalizedSettings.copy(gain = normalized?.let { camera.currentGain },
                    offset = normalizedSettings.offset?.let { (camera as? CameraOffsetCapable)?.currentOffset },
                    pixelFormat = normalizedSettings.pixelFormat?.let { camera.currentPixelFormat },
                    readoutMode = normalizedSettings.readoutMode?.let { camera.currentReadoutMode },
                    nativeReadoutModeId = normalizedSettings.nativeReadoutModeId?.let { (camera as? CameraNativeReadoutModeCapable)?.currentNativeReadoutModeId })
                deviceSettings.saveCameraDefaults(cameraSettingsId(info), persistedSettings)
                withContext(Dispatchers.Main.immediate) {
                    if (cameraManager.activeCamera !== camera) { onFailure(IllegalStateException("device_changed")); return@withContext }
                    _gain.value = camera.currentGain
                    _gainCapability.value = camera.gainCapability
                    _pixelFormat.value = camera.currentPixelFormat
                    _supportedPixelFormats.value = camera.supportedPixelFormats
                    _readoutMode.value = camera.currentReadoutMode
                    val native = camera as? CameraNativeReadoutModeCapable
                    _nativeReadoutModes.value = native?.supportedNativeReadoutModes.orEmpty()
                    _nativeReadoutModeId.value = native?.currentNativeReadoutModeId
                    _roi.value = camera.currentRoi
                    updateImagingSize(camera)
                    syncOffsetCapability(camera)
                    onSaved(persistedSettings)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Throwable) {
                Log.e(TAG, "Saving camera defaults failed", failure)
                withContext(Dispatchers.Main.immediate) { onFailure(failure) }
            } finally { pendingCaptureChanges.decrementAndGet() }
        }.invokeOnCompletion { finishPrimaryWrite(camera) }
    }

    fun focuserDefaults(): FocuserDefaults {
        if (remoteActive()) {
            remoteMirror.latest().focuser.defaults?.let(::remoteFocuserDefaults)?.let { return it }
            return eafInfo.value?.let {
                FocuserDefaults(
                    fineStep = it.fineStep,
                    coarseStep = it.coarseStep,
                    maxStep = it.maxStep.takeIf { value -> value > 0 },
                    direction = it.direction,
                    backlashSteps = it.backlashSteps,
                    backlashDirection = it.backlashDirection
                )
            } ?: FocuserDefaults()
        }
        val info = eafInfo.value
        val deviceId = info?.name ?: "focuser"
        if (deviceSettings.hasFocuserDefaults(deviceId)) {
            return deviceSettings.focuserDefaults(deviceId)
        }
        return info?.let {
            FocuserDefaults(
                fineStep = it.fineStep,
                coarseStep = it.coarseStep,
                maxStep = it.maxStep.takeIf { value -> value > 0 },
                direction = it.direction,
                backlashSteps = it.backlashSteps,
                backlashDirection = it.backlashDirection
            )
        } ?: FocuserDefaults()
    }

    fun saveFocuserDefaults(settings: FocuserDefaults) = saveFocuserDefaults(settings, onSaved = {}, onFailure = {})

    fun saveFocuserDefaults(
        settings: FocuserDefaults,
        onSaved: () -> Unit = {},
        onFailure: (Throwable) -> Unit,
        grant: (() -> Boolean)? = null
    ) {
        if (remoteActive()) {
            check(grant == null) { "cannot forward a host focuser command" }
            val command = RemoteCommand.SaveFocuserDefaults(
                fineStep = settings.fineStep,
                coarseStep = settings.coarseStep,
                maxStep = settings.maxStep,
                direction = settings.direction,
                backlashSteps = settings.backlashSteps,
                backlashDirection = settings.backlashDirection
            )
            viewModelScope.launch {
                runCatching { remoteClient.saveFocuserDefaults(command) }
                    .onSuccess { onSaved() }
                    .onFailure(onFailure)
            }
            return
        }
        if (autofocusProgress.value.running) {
            onFailure(IllegalStateException(app.getString(R.string.autofocus_focuser_busy)))
            return
        }
        val deviceId = eafInfo.value?.name
        if (!eafConnected.value || deviceId == null) { onFailure(IllegalStateException("device_changed")); return }
        try {
            val valid = grant?.let { manualFocusGuard(it) }
            check(valid?.invoke() != false) { "control or focuser changed" }
            applyFocuserDefaults(settings, valid)
            check(valid?.invoke() != false) { "control or focuser changed" }
            deviceSettings.saveFocuserDefaults(deviceId, settings)
            onSaved()
        } catch (failure: Throwable) { onFailure(failure) }
    }

    fun coverDefaults(): CoverDefaults =
        if (remoteActive()) {
            remoteMirror.latest().accessories.cover.defaults?.let(::remoteCoverDefaults)
                ?: CoverDefaults()
        } else {
            deviceSettings.coverDefaults(coverDeviceInfo.value ?: "cover")
        }

    fun saveCoverDefaults(settings: CoverDefaults) = saveCoverDefaults(settings, onSaved = {}, onFailure = {})

    fun saveCoverDefaults(settings: CoverDefaults, onSaved: () -> Unit = {}, onFailure: (Throwable) -> Unit) {
        if (remoteActive()) {
            val command = RemoteCommand.SaveCoverDefaults(
                openAngle = settings.openAngle,
                closedAngle = settings.closedAngle,
                workingAngle = settings.workingAngle,
                brightness = settings.brightness
            )
            viewModelScope.launch {
                runCatching { remoteClient.saveCoverDefaults(command) }
                    .onSuccess { onSaved() }
                    .onFailure(onFailure)
            }
            return
        }
        val deviceId = coverDeviceInfo.value
        if (!coverConnected.value || deviceId == null) { onFailure(IllegalStateException("device_changed")); return }
        try {
            settings.brightness?.let(::setCalibratorBrightness)
            deviceSettings.saveCoverDefaults(deviceId, settings)
            onSaved()
        } catch (failure: Throwable) { onFailure(failure) }
    }

    private suspend fun applyCameraDefaults(camera: Camera, requestedSettings: CameraDefaults? = null,
                                           requireReadout: Boolean = false) {
        cameraDefaultsMutex.withLock {
            val info = camera.cameraInfo ?: return@withLock
            val settings = requestedSettings ?: deviceSettings.cameraDefaults(cameraSettingsId(info))
            settings.readoutMode
                ?.takeIf { it in camera.supportedReadoutModes }
                ?.let(camera::setReadoutMode)
            if (camera is QhyCamera) {
                val mode = settings.nativeReadoutModeId
                    ?.takeIf { requireReadout || camera.supportedNativeReadoutModes.any { mode -> mode.id == it } }
                val format = settings.pixelFormat?.takeIf { requireReadout || it in camera.supportedPixelFormats }
                val changingOverscan = settings.includeOverscan != camera.includeOverscan
                if (mode != null || format != null || changingOverscan) {
                    val applied = camera.setReadoutAndPixelFormat(mode, format, settings.includeOverscan)
                    if (requireReadout) check(applied) {
                        app.getString(if (changingOverscan) R.string.camera_overscan_apply_failed else R.string.native_readout_switch_failed)
                    }
                }
            } else {
                settings.nativeReadoutModeId?.let { id ->
                    (camera as? CameraNativeReadoutModeCapable)?.setNativeReadoutMode(id)
                }
                settings.pixelFormat
                    ?.takeIf { it in camera.supportedPixelFormats }
                    ?.let(camera::setPixelFormat)
            }
            settings.gain?.let { gain ->
                camera.setGain(GainValueNormalizer.normalize(camera.gainCapability, gain))
            }
            settings.offset?.let { offset ->
                (camera as? CameraOffsetCapable)?.takeIf { it.offsetSupported }?.let { offsetCapable ->
                    offsetCapable.setOffset(offset.coerceIn(offsetCapable.offsetRange.min, offsetCapable.offsetRange.max))
                }
            }
        }
    }

    private fun syncGainState(camera: Camera?) {
        if (camera == null) {
            _gainCapability.value = null
            return
        }
        _gain.value = camera.currentGain
        _gainCapability.value = camera.gainCapability
    }

    private fun syncOffsetCapability(camera: Camera?) {
        val offsetCapable = (camera as? CameraOffsetCapable)?.takeIf { it.offsetSupported }
        _offset.value = offsetCapable?.currentOffset
        _offsetRange.value = offsetCapable?.offsetRange
        _offsetLabel.value = offsetCapable?.offsetLabel ?: "Offset"
        _offsetStep.value = offsetCapable?.offsetStep ?: 1f
    }

    private fun syncUsbBandwidthCapability(camera: Camera?) {
        val capable = camera as? CameraUsbBandwidthCapable
        _usbBandwidthRange.value = capable?.usbBandwidthRange
        _usbBandwidth.value = capable?.currentUsbBandwidth
    }

    private fun applySavedUsbBandwidth(camera: Camera) {
        val capable = camera as? CameraUsbBandwidthCapable ?: return
        val range = capable.usbBandwidthRange ?: return
        val info = camera.cameraInfo ?: return
        val saved = deviceSettings.cameraUsbBandwidth(
            cameraSettingsId(info),
            camera.currentPixelFormat
        ) ?: return
        capable.setUsbBandwidth(saved.coerceIn(range.first, range.last))
    }

    private fun applyFocuserDefaults(settings: FocuserDefaults, grant: (() -> Boolean)? = null) {
        if (remoteActive() || autofocusProgress.value.running) return
        FileLogger.i("Focuser", "Applying settings model=${eafInfo.value?.name} deviceId=${activeFocuserDeviceId.value} $settings")
        eafCtrl.setFineStep(settings.fineStep, grant)
        eafCtrl.setCoarseStep(settings.coarseStep, grant)
        settings.maxStep?.let { eafCtrl.setMaxStep(it, grant) }
        eafCtrl.setDirection(settings.direction, grant)
        eafCtrl.setBacklash(settings.backlashSteps, settings.backlashDirection, grant)
    }

    private fun cameraSettingsId(info: CameraInfo): String =
        listOf(info.name, info.serialNumber.ifBlank { "unknown" }).joinToString("_")

    private fun trackedReadoutLocked(): Boolean {
        if (recordingAdmission?.window == null || !(_isRecording.value || _recordingFinalizing.value)) return false
        _statusMessage.value = app.getString(R.string.planet_record_finish_before_layout)
        return true
    }

    fun setRoi(roi: Roi) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetRoi(roi.x, roi.y, roi.width, roi.height))
            return
        }
        setRoiLocal(roi)
    }

    private fun setRoiLocal(roi: Roi): Unit = synchronized(recordingLifecycleLock) {
        if (trackedReadoutLocked()) return
        val cam = cameraManager.activeCamera ?: return
        if (roi == cam.currentRoi || !roiApplyInFlight.compareAndSet(false, true)) return
        _roiApplying.value = true
        changeCaptureSettings(cam, layoutChanged = true, onFinished = {
            roiApplyInFlight.set(false)
            _roiApplying.value = false
            if (cameraManager.activeCamera === cam) _roi.value = cam.currentRoi
            _roiSyncRevision.value += 1
        }, onFailure = {
            _statusMessage.value = app.getString(R.string.roi_apply_failed)
        }) {
            cam.setRoi(roi)
        }
    }

    fun resetRoi() {
        if (remoteActive()) {
            val remote = remoteMirror.latest().camera
            remoteSubmit(RemoteCommand.SetRoi(0, 0, remote.width.coerceAtLeast(1), remote.height.coerceAtLeast(1)))
            return
        }
        resetRoiLocal()
    }

    private fun resetRoiLocal(): Unit = synchronized(recordingLifecycleLock) {
        if (trackedReadoutLocked()) return
        val cam = cameraManager.activeCamera ?: return
        if (!roiApplyInFlight.compareAndSet(false, true)) return
        _roiApplying.value = true
        changeCaptureSettings(cam, layoutChanged = true, onFinished = {
            roiApplyInFlight.set(false)
            _roiApplying.value = false
            if (cameraManager.activeCamera === cam) _roi.value = cam.currentRoi
            _roiSyncRevision.value += 1
        }) {
            cam.resetRoi()
        }
    }

    @Volatile private var binningSwitching = false

    fun setBinning(bin: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetBinning(bin.coerceAtLeast(1)))
            return
        }
        setBinningLocal(bin)
    }

    private fun setBinningLocal(bin: Int): Unit = synchronized(recordingLifecycleLock) {
        if (trackedReadoutLocked()) return
        val cam = cameraManager.activeCamera ?: return
        if (binningSwitching) return
        val requested = bin.coerceAtLeast(1)
        if (!binningNeedsApply(cam, requested)) return
        binningSwitching = true
        changeCaptureSettings(cam, layoutChanged = true, onFinished = { binningSwitching = false }) {
            try {
                applyBinning(cam, requested)
            } catch (e: Throwable) {
                Log.e(TAG, "setBinning($requested) failed", e)
            }
        }
    }

    private fun applyBinning(cam: Camera, requested: Int) {
        val preserveColour = cam.currentPixelFormat.isBayer
        val plan = AppBinning.apply(requested, cam as? CameraBinningCapable) { bin ->
            !preserveColour || (cam.currentPixelFormat.isBayer &&
                (bin % 2 == 1 || cam.sciencePixelTraits?.bayerPatternAtOutput == true))
        }
        publishBinPlan(cam, plan)
    }

    private fun requiresColourBinFallback(cam: Camera): Boolean {
        val bin = (cam as? CameraBinningCapable)?.currentHardwareBin ?: 1
        return cam.currentPixelFormat.isBayer && bin % 2 == 0 &&
            cam.sciencePixelTraits?.bayerPatternAtOutput != true
    }

    private fun binningNeedsApply(cam: Camera, requested: Int): Boolean =
        requested != _binning.value || (cam as? CameraBinningCapable)?.binningStateVerified == false ||
            requiresColourBinFallback(cam)

    private fun syncBinningState(cam: Camera, appBin: Int) {
        val capable = cam as? CameraBinningCapable
        val hw = capable?.currentHardwareBin ?: 1
        val app = appBin.coerceAtLeast(1)
        val software = if (hw > 0 && app % hw == 0) app / hw else app
        publishBinPlan(cam, AppBinPlan(appBin = app, hardwareBin = hw, softwareBin = software.coerceAtLeast(1)))
    }

    private fun publishBinPlan(cam: Camera, plan: AppBinPlan) {
        FileLogger.i(TAG, "Binning applied app=${plan.appBin} hardware=${plan.hardwareBin} " +
            "software=${plan.softwareBin} output=${cam.currentRoi.width}x${cam.currentRoi.height}")
        softwareBinning.factor = plan.softwareBin
        _binning.value = plan.appBin
        publishBinImplementation(cam)
        _binningUsesSoftware.value = plan.usesSoftware
        _roi.value = cam.currentRoi
        updateImagingSize(cam)
    }

    private fun publishBinImplementation(cam: Camera) {
        val native = cam as? CameraBinningCapable
        val hasNativeBin = (native?.currentHardwareBin ?: 1) > 1
        val sensorHardware = native?.sensorHardwareBinningActive == true
        _binningUsesHardware.value = hasNativeBin && sensorHardware
        _binningUsesSdk.value = hasNativeBin && !sensorHardware
    }

    private fun updateImagingSize(cam: Camera) {
        _supportsCameraOverscan.value = (cam as? QhyCamera)?.supportsOverscan == true
        val info = cam.cameraInfo
        val hw = (cam as? CameraBinningCapable)?.currentHardwareBin ?: 1
        val fullW = info?.sensorWidth ?: cam.currentRoi.width
        val fullH = info?.sensorHeight ?: cam.currentRoi.height
        _imagingWidth.value = (fullW / hw).coerceAtLeast(1)
        _imagingHeight.value = (fullH / hw).coerceAtLeast(1)
    }

    private fun resetBinningState() {
        softwareBinning.factor = 1
        _binning.value = 1
        _binningUsesHardware.value = false
        _binningUsesSdk.value = false
        _binningUsesSoftware.value = false
        _imagingWidth.value = 1920
        _imagingHeight.value = 1200
    }

    fun setAutoStretch(enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetAutoStretch(enabled))
            return
        }
        frameProcessor.autoStretchEnabled = enabled
        _autoStretch.value = enabled
    }

    fun cameraPreviewSettings(): CameraPreviewSettings = frameProcessor.previewSettings()

    fun setLp750PreviewEnabled(enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetLp750(enabled))
            return
        }
        frameProcessor.lp750Enabled = enabled
        _lp750PreviewEnabled.value = enabled
    }

    private val _awbMode = MutableStateFlow(FrameProcessor.AwbMode.OFF)
    val awbMode: StateFlow<FrameProcessor.AwbMode> =
        remoteMirror.override(_awbMode.asStateFlow()) { remoteAwbMode(it) }

    fun setAwbMode(mode: FrameProcessor.AwbMode) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetAwbMode(mode.name))
            return
        }
        when (mode) {
            FrameProcessor.AwbMode.OFF -> {
                frameProcessor.resetWb()
                _awbMode.value = FrameProcessor.AwbMode.OFF
            }
            FrameProcessor.AwbMode.ONCE -> {
                frameProcessor.triggerAwbOnce()
                _awbMode.value = FrameProcessor.AwbMode.ONCE
            }
            FrameProcessor.AwbMode.CONTINUOUS -> {
                frameProcessor.setAwbContinuous(true)
                _awbMode.value = FrameProcessor.AwbMode.CONTINUOUS
            }
        }
    }

    fun togglePreviewPause() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetPreviewPaused(!remoteMirror.latest().camera.previewPaused))
            return
        }
        val cam = cameraManager.activeCamera ?: return
        val newPaused = !_previewPaused.value
        if (autofocusProgress.value.running || pausedQhyForCentering.get() === cam ||
            primaryCaptureOwner.get() != null && (!newPaused || cam is QhyCamera && cam.supportsSingleExposure)) {
            _statusMessage.value = app.getString(R.string.polar_capture_busy)
            return
        }
        synchronizePreviewCapture(cam, newPaused)
    }

    internal fun setRemotePreviewFps(fps: Int) {
        previewPipeline.setMaximumFps(fps.coerceIn(1, 30))
        guidePreviewPipeline.setMaximumFps(fps.coerceIn(1, 12))
    }

    fun toggleFlipH() { _flipH.value = !_flipH.value }
    fun toggleFlipV() { _flipV.value = !_flipV.value }
    fun setRotation(deg: Int) { _rotation.value = deg % 360 }

    fun toggleFocusAssist() {
        if (remoteActive()) {
            if (_remoteFocusAssistEnabled.value) {
                _remoteFocusAssistEnabled.value = false
                remoteFocusAssist.clear()
            } else {
                remoteFocusAssist.clear()
                _remoteFocusAssistEnabled.value = true
            }
            return
        }
        if (_focusAssistEnabled.value) closeFocusAssist() else synchronized(recordingLifecycleLock) {
            if (centeringReserved) {
                _statusMessage.value = app.getString(R.string.field_mount_equipment_busy)
                return
            }
            frameProcessor.focusAssistEnabled = true
            _focusAssistEnabled.value = true
        }
    }

    internal fun closeFocusAssist() {
        _focusAssistEnabled.value = false
        _remoteFocusAssistEnabled.value = false
        frameProcessor.focusAssistEnabled = false
        previewPipeline.focusAssist.clear()
        remoteFocusAssist.clear()
    }

    internal fun applyFocusTarget(width: Int, height: Int, region: Roi, target: FocusTarget) {
        if (remoteActive()) {
            if (!_remoteFocusAssistEnabled.value) return
            val frame = capturePreviewFrame.value ?: return
            if (frame.sourceWidth == width && frame.sourceHeight == height) {
                remoteFocusAssist.apply(width, height, region, target)
            }
            return
        }
        if (!_focusAssistEnabled.value) return
        val frame = capturePreviewFrame.value ?: return
        if (frame.sourceWidth == width && frame.sourceHeight == height)
            previewPipeline.focusAssist.apply(width, height, region, target)
    }

    internal fun reselectFocusTarget() {
        if (remoteActive()) remoteFocusAssist.clear()
        else previewPipeline.focusAssist.clear()
    }

    internal fun resetFocusScale() {
        if (remoteActive()) remoteFocusAssist.resetHistory()
        else previewPipeline.focusAssist.resetHistory()
    }

    fun setFilterWheelPosition(pos: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetFilterWheelPosition(pos))
            return
        }
        if (!fwController.isMoving.value && pos == fwController.currentPosition.value) return
        wheelMotionRevision.incrementAndGet()
        invalidateStackSettings()
        fwController.setPosition(pos)
    }

    fun resetFilterWheel() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ResetFilterWheel)
            return
        }
        invalidateStackSettings()
        wheelMotionRevision.incrementAndGet()
        fwController.resetWheel()
    }

    fun setFilterWheelSlotName(index: Int, name: String) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetFilterWheelSlotName(index, name))
            return
        }
        fwController.setSlotName(index, name)
        // The filter label is part of the immutable capture context, even if the wheel
        // did not physically move. Refresh that context after an active-slot rename.
        if (index == filterWheelPosition.value) cameraManager.activeCamera?.let { changeCaptureSettings(it) {} }
    }

    fun setFilterWheelBidirectional(enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetFilterWheelBidirectional(enabled))
            return
        }
        fwController.setBidirectional(enabled)
    }

    fun setFilterWheelSlotCount(count: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetFilterWheelSlotCount(count))
            return
        }
        fwController.setSlotCount(count)
    }

    fun applyFilterWheelConfiguration(count: Int, slotNames: List<String>, bidirectional: Boolean) {
        val safeCount = count.coerceIn(1, 16)
        val normalized = (0 until safeCount).map { index ->
            slotNames.getOrNull(index)?.trim()?.takeIf(String::isNotEmpty) ?: "${index + 1}"
        }
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ConfigureFilterWheel(safeCount, bidirectional, normalized))
            return
        }
        if (filterWheelInfo.value?.slotCount != safeCount) setFilterWheelSlotCount(safeCount)
        normalized.forEachIndexed { index, name -> setFilterWheelSlotName(index, name) }
        if (filterWheelBidirectional.value != bidirectional) setFilterWheelBidirectional(bidirectional)
    }

    fun eafMoveTo(position: Int, grant: (() -> Boolean)? = null) {
        if (remoteActive()) {
            check(grant == null) { "cannot forward a host focuser command" }
            remoteSubmit(RemoteCommand.MoveFocuserAbsolute(position))
            return
        }
        if (!autofocusProgress.value.running) {
            qualityOpticsRevision.incrementAndGet()
            eafCtrl.moveTo(position, manualFocusGuard(grant))
        }
    }
    private fun manualFocusGuard(grant: (() -> Boolean)?): () -> Boolean {
        val connection = eafCtrl.connectionId
        val stop = _mountStopSignal.value
        val current = {
            connection != null && eafCtrl.connectionId == connection && _mountStopSignal.value == stop &&
                !remoteActive() && !autofocusProgress.value.running && !sequenceFocusMove.running && grant?.invoke() != false
        }
        return if (grant is RemoteFocuserGrant) RemoteFocuserGrant(grant.epoch, current) else current
    }

    internal fun releaseRemoteFocusMotion(epoch: Long) {
        eafCtrl.releaseRemoteMotion(epoch)
        // The caller holds the authority monitor. Cancel camera work outside it.
        val motion = activeAutofocus.get() ?: return
        viewModelScope.launch(Dispatchers.Main) { motion.leaseLost(epoch) }
    }

    fun eafMoveRelative(steps: Int, grant: (() -> Boolean)? = null) {
        if (remoteActive()) {
            check(grant == null) { "cannot forward a host focuser command" }
            remoteSubmit(RemoteCommand.MoveFocuserRelative(steps))
            return
        }
        if (!autofocusProgress.value.running) {
            qualityOpticsRevision.incrementAndGet()
            eafCtrl.moveRelative(steps, manualFocusGuard(grant))
        }
    }
    fun eafHalt() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StopFocuser)
            return
        }
        stopLocalFocusMotion()
    }

    private fun stopLocalFocusMotion() {
        val connection = eafCtrl.connectionId
        try {
            val sweep = cancelAutofocusSweep()
            val sequence = sequenceFocusMove.stop()
            // A manual command can still be queued behind a poll, before isMoving turns true.
            if (!sweep && !sequence && connection != null) eafCtrl.halt(connection)
        } catch (failure: Exception) {
            // A focuser fault must not block the global mount and guiding stop.
            FileLogger.e(TAG, "Could not stop focuser", failure)
        }
    }

    private fun configureFocuser(
        command: RemoteCommand,
        grant: (() -> Boolean)?,
        local: ((() -> Boolean)?) -> Unit
    ) {
        if (remoteActive()) {
            check(grant == null) { "cannot forward a host focuser command" }
            remoteSubmit(command)
        } else if (!autofocusProgress.value.running && !sequenceFocusMove.running) {
            local(grant?.let { manualFocusGuard(it) })
        }
    }

    fun eafSetZero(grant: (() -> Boolean)? = null) =
        configureFocuser(RemoteCommand.SetFocuserZero, grant) { eafCtrl.setZero(it) }
    fun eafSetDirection(dir: Int, grant: (() -> Boolean)? = null) =
        configureFocuser(RemoteCommand.SetFocuserDirection(dir), grant) { eafCtrl.setDirection(dir, it) }
    fun eafSetFineStep(step: Int, grant: (() -> Boolean)? = null) =
        configureFocuser(RemoteCommand.SetFocuserFineStep(step), grant) { eafCtrl.setFineStep(step, it) }
    fun eafSetCoarseStep(step: Int, grant: (() -> Boolean)? = null) =
        configureFocuser(RemoteCommand.SetFocuserCoarseStep(step), grant) { eafCtrl.setCoarseStep(step, it) }
    fun eafSetMaxStep(maxStep: Int, grant: (() -> Boolean)? = null) =
        configureFocuser(RemoteCommand.SetFocuserMaxStep(maxStep), grant) { eafCtrl.setMaxStep(maxStep, it) }
    fun eafSetBacklash(steps: Int, direction: Int, grant: (() -> Boolean)? = null) =
        configureFocuser(RemoteCommand.SetFocuserBacklash(steps, direction), grant) { eafCtrl.setBacklash(steps, direction, it) }

    fun scanAccessories() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ScanAccessories)
            return
        }
        accessoryManager.scan()
    }

    fun connectAccessoryDevice(destination: DeviceControlDestination, device: AccessoryDeviceChoice) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.ConnectAccessory(destination.name, device.usbDeviceId, device.name))
            return
        }
        val entry = accessoryManager.devices.value.firstOrNull {
            it.usbDevice.deviceId == device.usbDeviceId && it.name == device.name
        } ?: return
        when (destination) {
            DeviceControlDestination.FILTER -> connectAccessory(entry)
            DeviceControlDestination.FOCUSER ->
                if (entry.type == AccessoryType.FOCUSER) connectAccessory(entry) else connectEfucoser(entry)
            DeviceControlDestination.COVER -> connectCover(entry)
            DeviceControlDestination.ROTATOR -> connectRotator(entry)
            DeviceControlDestination.POWER -> connectPowerBox(entry)
            else -> Unit
        }
    }

    fun connectAccessory(device: AccessoryDeviceEntry) {
        if (remoteActive()) { _statusMessage.value = "请在 Host 上连接配件"; return }
        accessoryManager.connect(device)
    }

    fun connectSerialAuto(device: AccessoryDeviceEntry) {
        if (remoteActive()) { _statusMessage.value = "请在 Host 上连接配件"; return }
        accessoryManager.connectSerialAuto(device)
    }
    fun connectEfucoser(device: AccessoryDeviceEntry) {
        if (remoteActive()) { _statusMessage.value = "请在 Host 上连接配件"; return }
        accessoryManager.connectEfucoser(device)
    }
    fun connectCover(device: AccessoryDeviceEntry) {
        if (remoteActive()) { _statusMessage.value = "请在 Host 上连接配件"; return }
        accessoryManager.connectCover(device)
    }
    fun connectRotator(device: AccessoryDeviceEntry) {
        if (remoteActive()) { _statusMessage.value = "请在 Host 上连接配件"; return }
        accessoryManager.connectRotator(device)
    }
    fun connectPowerBox(device: AccessoryDeviceEntry) {
        if (remoteActive()) { _statusMessage.value = "请在 Host 上连接配件"; return }
        accessoryManager.connectPowerBox(device)
    }

    fun disconnectFilterWheel() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.DisconnectAccessory("FILTER"))
            return
        }
        accessoryManager.disconnectFilterWheel()
    }

    fun disconnectEaf() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.DisconnectAccessory("FOCUSER"))
            return
        }
        if (autofocusProgress.value.running) return
        accessoryManager.disconnectFocuser()
    }

    fun disconnectCover() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.DisconnectAccessory("COVER"))
            return
        }
        accessoryManager.disconnectCover()
    }
    fun disconnectRotator() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.DisconnectAccessory("ROTATOR"))
            return
        }
        accessoryManager.disconnectRotator()
    }
    fun disconnectPowerBox() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.DisconnectAccessory("POWER"))
            return
        }
        accessoryManager.disconnectPowerBox()
    }
    fun setPowerBoxDcOutput(index: Int, enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetPowerBoxDcOutput(index, enabled))
            return
        }
        accessoryManager.powerBoxController.setDcOutput(index, enabled)
    }
    fun setPowerBoxUsbOutput(index: Int, enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetPowerBoxUsbOutput(index, enabled))
            return
        }
        accessoryManager.powerBoxController.setUsbOutput(index, enabled)
    }
    fun setPowerBoxUsbMaster(enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetPowerBoxUsbMaster(enabled))
            return
        }
        accessoryManager.powerBoxController.setUsbMasterEnabled(enabled)
    }
    fun setPowerBoxDewEnabled(index: Int, enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetPowerBoxDewEnabled(index, enabled))
            return
        }
        accessoryManager.powerBoxController.setDewEnabled(index, enabled)
    }
    fun setPowerBoxDewMode(index: Int, mode: DewHeaterMode) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetPowerBoxDewMode(index, mode.name))
            return
        }
        accessoryManager.powerBoxController.setDewMode(index, mode)
    }
    fun setPowerBoxDewPower(index: Int, value: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetPowerBoxDewPower(index, value))
            return
        }
        accessoryManager.powerBoxController.setDewPower(index, value)
    }
    fun setPowerBoxInterfaceNames(names: Map<String, String>) {
        if (remoteActive()) {
            val normalized = PowerInterfaceNames.normalize(names)
            remoteSubmit(RemoteCommand.SetPowerBoxInterfaceNames(normalized))
            return
        }
        val identity = powerBoxCapabilities.value?.identity ?: return
        val normalized = PowerInterfaceNames.normalize(names)
        _powerBoxInterfaceNames.value = normalized
        viewModelScope.launch(Dispatchers.IO) {
            deviceSettings.savePowerInterfaceNames(identity, normalized)
        }
    }
    fun openCover() {
        if (remoteActive()) { remoteSubmit(RemoteCommand.OpenCover); return }
        accessoryManager.coverController.openCover()
    }
    fun closeCover() {
        if (remoteActive()) { remoteSubmit(RemoteCommand.CloseCover); return }
        accessoryManager.coverController.closeCover()
    }
    fun haltCover() {
        if (remoteActive()) { remoteSubmit(RemoteCommand.HaltCover); return }
        accessoryManager.coverController.halt()
    }
    fun setCalibratorBrightness(value: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetCalibratorBrightness(value))
            return
        }
        accessoryManager.coverController.setBrightness(value)
    }
    fun calibratorOff() {
        if (remoteActive()) { remoteSubmit(RemoteCommand.CalibratorOff); return }
        accessoryManager.coverController.calibratorOff()
    }
    fun moveRotatorTo(angle: Double) {
        if (remoteActive()) {
            if (!angle.isFinite()) return
            remoteSubmit(RemoteCommand.MoveRotatorTo(angle))
            return
        }
        if (!angle.isFinite()) return
        rotatorPointingGuard.beforeCommand(rotatorConnected.value)
        accessoryManager.rotatorController.moveTo(angle)
    }
    fun moveRotatorRelative(delta: Double) {
        if (remoteActive()) {
            if (!delta.isFinite() || delta == 0.0) return
            remoteSubmit(RemoteCommand.MoveRotatorRelative(delta))
            return
        }
        if (!delta.isFinite() || delta == 0.0) return
        rotatorPointingGuard.beforeCommand(rotatorConnected.value)
        accessoryManager.rotatorController.moveRelative(delta)
    }
    fun haltRotator() {
        if (remoteActive()) { remoteSubmit(RemoteCommand.HaltRotator); return }
        accessoryManager.rotatorController.halt()
    }
    fun homeRotator() {
        if (remoteActive()) { remoteSubmit(RemoteCommand.HomeRotator); return }
        rotatorPointingGuard.beforeCommand(rotatorConnected.value)
        accessoryManager.rotatorController.home()
    }
    fun zeroRotator() {
        if (remoteActive()) { remoteSubmit(RemoteCommand.ZeroRotator); return }
        rotatorPointingGuard.beforeCommand(rotatorConnected.value)
        accessoryManager.rotatorController.setZero()
    }
    fun setRotatorReversed(reversed: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetRotatorReversed(reversed))
            return
        }
        if (reversed == rotatorReversed.value) return
        rotatorPointingGuard.beforeCommand(rotatorConnected.value)
        accessoryManager.rotatorController.setReversed(reversed)
    }
    fun setRotatorHold(enabled: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetRotatorHold(enabled))
            return
        }
        accessoryManager.rotatorController.setHold(enabled)
    }
    fun setRotatorStepsPerDegree(value: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetRotatorStepsPerDegree(value.coerceAtLeast(1)))
            return
        }
        if (value == rotatorStepsPerDegree.value) return
        rotatorPointingGuard.beforeCommand(rotatorConnected.value)
        accessoryManager.rotatorController.setStepsPerDegree(value)
    }

    private fun currentFilterName(): String? {
        if (!fwController.isConnected.value) return null
        val pos = fwController.currentPosition.value
        if (pos < 0) return null
        return fwController.slotNames.value.getOrNull(pos)
    }

    private fun bindCoolingFlows(cam: Camera) {
        unbindCoolingFlows()
        val cooler = cam as? CoolingCapable ?: run {
            _coolingInfo.value = null
            return
        }
        coolingJobs += viewModelScope.launch { cooler.coolingInfo.collect { _coolingInfo.value = it } }
        coolingJobs += viewModelScope.launch { cooler.coolerOn.collect { _coolerOn.value = it } }
        coolingJobs += viewModelScope.launch { cooler.targetTempTenths.collect { _targetTempTenths.value = it } }
        coolingJobs += viewModelScope.launch { cooler.sensorTempTenths.collect { _sensorTempTenths.value = it } }
        coolingJobs += viewModelScope.launch { cooler.tecVoltageTenths.collect { _tecVoltageTenths.value = it } }
        coolingJobs += viewModelScope.launch { cooler.coolingPowerPct.collect { _coolingPowerPct.value = it } }
        coolingJobs += viewModelScope.launch { cooler.tempHistory.collect { _tempHistory.value = it } }
        coolingJobs += viewModelScope.launch { cooler.rampStatus.collect { _rampStatus.value = it } }
    }

    private fun unbindCoolingFlows() {
        coolingJobs.forEach { it.cancel() }
        coolingJobs.clear()
        _coolingInfo.value = null
        _tempHistory.value = emptyList()
        _rampStatus.value = ""
    }

    private fun bindEnvironmentFlows(cam: Camera) {
        unbindEnvironmentFlows()
        val env = cam as? CameraEnvironmentControlCapable ?: return
        _heaterSupported.value = env.heaterSupported
        _heaterMaxLevel.value = env.heaterMaxLevel
        _fanSupported.value = env.fanSupported
        _fanMaxLevel.value = env.fanMaxLevel
        environmentJobs += viewModelScope.launch { env.heaterLevel.collect { _heaterLevel.value = it } }
        environmentJobs += viewModelScope.launch { env.fanLevel.collect { _fanLevel.value = it } }
    }

    private fun unbindEnvironmentFlows() {
        environmentJobs.forEach { it.cancel() }
        environmentJobs.clear()
        _heaterSupported.value = false
        _heaterMaxLevel.value = 0
        _heaterLevel.value = 0
        _fanSupported.value = false
        _fanMaxLevel.value = 0
        _fanLevel.value = 0
    }

    fun setHeaterLevel(level: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetHeaterLevel(level))
            return
        }
        (cameraManager.activeCamera as? CameraEnvironmentControlCapable)?.setHeaterLevel(level)
    }

    fun setFanLevel(level: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetFanLevel(level))
            return
        }
        (cameraManager.activeCamera as? CameraEnvironmentControlCapable)?.setFanLevel(level)
    }

    fun setCoolerOn(on: Boolean) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetCooler(on))
            return
        }
        applyCoolingControl { setCoolerOn(on) }
    }

    fun setTargetTemperature(tenthsDegC: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetTargetTemperature(tenthsDegC))
            return
        }
        applyCoolingControl { setTargetTemperature(tenthsDegC) }
    }

    fun startCoolDown(targetTenths: Int, durationMinutes: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StartCoolDown(targetTenths, durationMinutes))
            return
        }
        applyCoolingControl { startCoolDown(targetTenths, durationMinutes) }
    }

    fun startWarmUp(durationMinutes: Int) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StartWarmUp(durationMinutes))
            return
        }
        applyCoolingControl { startWarmUp(durationMinutes) }
    }

    fun stopRamp() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StopCoolingRamp)
            return
        }
        applyCoolingControl { stopRamp() }
    }

    private fun applyCoolingControl(control: CoolingCapable.() -> Unit) {
        val camera = cameraManager.activeCamera as? CoolingCapable ?: return
        if (camera !is QhyCamera) {
            camera.control()
            return
        }
        // The QHY parameter lock can be held until a single exposure finishes.
        viewModelScope.launch {
            captureSettingsMutex.withLock {
                withContext(Dispatchers.IO) {
                    if (cameraManager.activeCamera === camera) camera.control()
                }
            }
        }
    }

    // Recheck ownership on each adjustment. A guider can take the same sensor after AE was enabled.
    private fun reserveAutoExposure(cam: Camera, runEpoch: Long): Boolean = synchronized(guideOperationLock) {
        cameraManager.activeCamera === cam && previewEpoch.isCurrent(runEpoch) &&
            primaryCaptureOwner.get() == null && frameSnapshots.currentState == null &&
            pendingPrimaryWrites.none { isGuideCamera(cam, it) } && reservePrimaryWrite(cam) == null
    }

    fun setAutoExposureMode(mode: AutoExposureMode) {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.SetAutoExposureMode(mode.name))
            return
        }
        val effectiveMode = if (mode != AutoExposureMode.OFF &&
            cameraManager.activeCamera?.recordsLiveViewAsScience == false
        ) {
            AutoExposureMode.OFF
        } else {
            mode
        }
        val previous = autoExposureController.mode
        val enabling = cameraManager.activeCamera?.takeIf { effectiveMode != AutoExposureMode.OFF }
        if (enabling != null) {
            if (primaryCaptureOwner.get() != null || frameSnapshots.currentState != null) {
                _statusMessage.value = app.getString(R.string.polar_capture_busy)
                return
            }
            reservePrimaryWrite(enabling)?.let { _statusMessage.value = it; return }
        }
        try {
            // AE needs the next frames to decide its writes. Invalidate science data only;
            // turning AE off below restarts acquisition with fixed settings and fresh provenance.
            if (previous != effectiveMode) invalidateStackSettings(retireCallback = false)
            autoExposureController.mode = effectiveMode
            if (effectiveMode != AutoExposureMode.OFF) autoExposureController.reset()
            _autoExposureMode.value = effectiveMode
        } finally { if (enabling != null) finishPrimaryWrite(enabling) }
        if (effectiveMode == AutoExposureMode.OFF && previous != effectiveMode) {
            cameraManager.activeCamera?.let { cam -> changeCaptureSettings(cam) {} }
        }
    }

    private fun winJuposTimestamp(): String {
        val now = LocalDateTime.now()
        val tenthMinute = now.second / 6
        return now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")) + "_$tenthMinute"
    }

    private var simulatedRecordingJob: Job? = null
    private val simulatedRecordingEpoch = java.util.concurrent.atomic.AtomicLong()

    private fun isSimulationCamera(camera: Camera?): Boolean =
        camera is SimulatedCamera || camera is com.indigo.mobileobservatory.simulation.VirtualCamera

    private fun startSimulatedRecording(camera: Camera, crop: Roi?, framesEmitted: () -> Long) {
        if (!camera.isCapturing.value) { _statusMessage.value = app.getString(R.string.sim_camera_resume); return }
        val run = simulatedRecordingEpoch.incrementAndGet()
        val started = android.os.SystemClock.elapsedRealtime()
        val first = framesEmitted()
        val admission = crop?.let { roi ->
            val source = stackFrameGeometry ?: run {
                _statusMessage.value = app.getString(R.string.planet_record_wait_lock)
                return
            }
            RecordingAdmission(PlanetRecordingWindow(source.first, source.second, roi, planetOutputBin()), started)
        }
        recordingAdmission = admission
        _recordingFrameCount.value = 0; _recordingDurationMs.value = 0; _recordingBytes.value = 0
        _isRecording.value = true
        _statusMessage.value = app.getString(R.string.sim_camera_recording)
        simulatedRecordingJob = viewModelScope.launch {
            try {
                while (isActive && _isRecording.value && camera.isCapturing.value &&
                    cameraManager.activeCamera === camera && simulatedRecordingEpoch.get() == run) {
                    delay(100)
                    if (admission == null) {
                        _recordingDurationMs.value = android.os.SystemClock.elapsedRealtime() - started
                        _recordingFrameCount.value = (framesEmitted() - first).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                    }
                    val limit = _recordLimit.value
                    if (limit.type == RecordLimitType.TIME && _recordingDurationMs.value >= limit.value * 1000L ||
                        limit.type == RecordLimitType.FRAMES && _recordingFrameCount.value >= limit.value) break
                }
            } finally {
                if (simulatedRecordingEpoch.get() == run) {
                    synchronized(recordingEnqueueLock) {
                        _isRecording.value = false
                        recordingAdmission = null
                    }
                    planetTracking.recordingStopped()
                    simulatedRecordingJob = null
                    _statusMessage.value = app.getString(R.string.sim_camera_recording_done)
                }
            }
        }
    }

    fun startRecording() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StartRecording)
            return
        }
        startRecording(solarCadence = null)
    }

    private fun startRecording(solarCadence: SolarFrameCadence?): Unit = synchronized(recordingLifecycleLock) {
        if (solarCadence == null && solarCaptureOwned) {
            _statusMessage.value = app.getString(R.string.solar_trial_task_busy)
            return@synchronized
        }
        val fmt = if (solarCadence == null) _recordFormat.value else RecordFormat.SER
        val source = cameraManager.activeCamera
        if (solarCadence != null && (source is SimulatedCamera ||
                source is com.indigo.mobileobservatory.simulation.VirtualCamera)
        ) return@synchronized
        FileLogger.i(TAG, "Recording requested format=$fmt camera=${source?.cameraInfo?.name} " +
            "roi=${source?.currentRoi} pixels=${source?.currentPixelFormat} capturing=${source?.isCapturing?.value} " +
            "cfaBusy=${_cameraCfaApplying.value} referenceBusy=${primaryCaptureOwner.get() != null} " +
            "recording=${_isRecording.value} writerBusy=${recordingWriteSession != null} license=${License.canRecord}")
        if (_cameraCfaApplying.value || _gainWriteInProgress.value || binningSwitching || pendingCaptureChanges.get() != 0) {
            _statusMessage.value = app.getString(R.string.camera_cfa_busy_settings)
            return@synchronized
        }
        if (centeringReserved || primaryCaptureOwner.get() != null || source is QhyCamera && mountModule.precisionGotoProgress.value.isActive) {
            _statusMessage.value = app.getString(R.string.polar_capture_busy)
            return
        }
        // A timed-out old worker still owns its file and queue until final cleanup returns.
        if (_isRecording.value) return
        if (recordingWriteSession != null || currentRecordingFile != null || hasOpenRecorder()) {
            _statusMessage.value = app.getString(R.string.recording_finishing)
            return
        }
        if (source == null || !source.isOpen.value) return
        if (_previewPaused.value || !source.isCapturing.value) {
            FileLogger.w(TAG, "Recording rejected: previewPaused=${_previewPaused.value} capturing=${source.isCapturing.value}")
            _statusMessage.value = app.getString(R.string.record_resume_capture)
            return
        }
        val tracking = if (solarCadence == null) planetTracking.recordingFrame(planetOutputBin()) else null
        if (tracking?.pause == true) {
            _statusMessage.value = app.getString(R.string.planet_record_wait_lock)
            return
        }
        when (source) {
            is SimulatedCamera -> { startSimulatedRecording(source, tracking?.crop) { source.framesEmitted }; return }
            is com.indigo.mobileobservatory.simulation.VirtualCamera -> {
                startSimulatedRecording(source, tracking?.crop) { source.framesEmitted }; return
            }
        }
        if (!License.canRecord) {
            _statusMessage.value = app.getString(R.string.trial_recording_disabled)
            return
        }
        try {
            val cam = cameraManager.activeCamera ?: return
            if (fmt == RecordFormat.FITS && cam is QhyCamera && cam.isContinuous16Capture) {
                _statusMessage.value = app.getString(R.string.polar_exposure_capture_busy)
                return
            }
            if (fmt != RecordFormat.MP4 &&
                (!cam.recordsLiveViewAsScience || cam.currentPixelFormat == PixelFormat.RGB24)) {
                _statusMessage.value = app.getString(R.string.dslr_live_view_not_science)
                return
            }
            val roi = cam.currentRoi
            val ts = winJuposTimestamp()
            val selection = if (solarCadence != null) CaptureSelection("Sun") else _captureSelection.value
            val target = selection.fileLabel
            val info = cam.cameraInfo
            val cameraShort = (info?.sensorName ?: info?.name)?.replace(" ", "")?.take(20) ?: "Camera"
            val filterName = currentFilterName()
            val filterPart = if (filterName != null) "-$filterName" else ""

            val rawFormat = CameraCfaLayout.effectiveFormat(cam.currentPixelFormat, _cameraCfa.value)
            val rawRecording = fmt == RecordFormat.SER || fmt == RecordFormat.PSER
            val captureKey = if (rawRecording) currentStackKey()?.rawCaptureKey() else null
            val geometry = stackFrameGeometry
            val rawTraits = if (rawRecording) (cameraCfaTraits(cam, _cameraCfa.value)
                ?: error(app.getString(R.string.stack_reason_layout))).copy(
                    roiX = roi.x, roiY = roi.y,
                    binning = (cam as? CameraBinningCapable)?.currentHardwareBin ?: 1) else null
            if (rawRecording) check(geometry != null && geometry.third == rawFormat) { app.getString(R.string.stack_reason_wait) }
            val displayTraits = activePreviewTraits?.copy(bayerPatternAtOutput = true)
            val displayFormat = CameraCfaLayout.displayFormat(rawFormat, activePreviewTraits)
            val pixFmt = if (rawTraits != null) RawRecordingNormalizer.canonicalFormat(rawFormat, rawTraits)
                else if (displayTraits != null && displayTraits.alignment != com.indigo.mobileobservatory.stacking.SampleAlignment.AUTO)
                    RawRecordingNormalizer.canonicalFormat(displayFormat, displayTraits) else displayFormat
            recordingDisplayTraits = displayTraits
            val rawWidth = geometry?.first ?: roi.width
            val rawHeight = geometry?.second ?: roi.height
            val window = tracking?.crop?.let { crop ->
                PlanetRecordingWindow(rawWidth, rawHeight, crop, if (rawRecording) 1 else softwareBinning.factor)
            }
            rawRecordingLayout = if (rawTraits != null) RawRecordingLayout(
                window?.width ?: rawWidth, window?.height ?: rawHeight, rawFormat, rawTraits) else null
            val useSERForPser8bit = fmt == RecordFormat.PSER && pixFmt.nativeBits <= 8
            val effectiveExt = when {
                useSERForPser8bit -> "ser"
                fmt == RecordFormat.MP4 -> "mp4"
                fmt == RecordFormat.PSER -> "pser"
                fmt == RecordFormat.FITS -> "fits"
                else -> "ser"
            }
            val recordingsDir = checkNotNull(getRecordingsDir()) {
                app.getString(R.string.record_storage_unavailable)
            }
            val dir = File(recordingsDir, effectiveExt.uppercase())
            dir.mkdirs()
            check(dir.isDirectory) { app.getString(R.string.record_storage_unavailable) }
            val sessionName = "$ts-$target$filterPart-$cameraShort"
                .replace('/', '_')
                .replace('\\', '_')
            var file = if (fmt == RecordFormat.FITS) {
                File(dir, sessionName)
            } else {
                File(dir, "$sessionName.$effectiveExt")
            }
            // Short calibration recordings can finish within the same six-second name slot.
            // Never overwrite an earlier sequence or leave its provenance attached to new data.
            var suffix = 1
            while (file.exists()) {
                file = File(dir, if (fmt == RecordFormat.FITS) "$sessionName-${suffix++}" else "$sessionName-${suffix++}.$effectiveExt")
            }

            currentRecordingFile = file
            recordingCaptureKey = captureKey
            recordingCaptureChanged = rawRecording && (captureKey == null || autoExposureController.mode != AutoExposureMode.OFF)
            recordingCaptureTemperature = if (rawRecording) calibrationTemperature() else null
            recordingSaveToGallery = false
            // Persist invalid before opening: partial headers and startup failures must not
            // be mistaken for a legacy recording with merely unknown capture settings.
            if (rawRecording) CalibrationRecordingContext.invalidate(file, "recording_in_progress")
            when {
                fmt == RecordFormat.SER || useSERForPser8bit -> {
                    val ser = SERWriter(file)
                    serWriter = ser
                    ser.open(window?.width ?: rawWidth, window?.height ?: rawHeight, pixFmt, cam.cameraInfo?.name, filterName)
                }
                fmt == RecordFormat.PSER -> {
                    val pser = PSERWriter(file)
                    pserWriter = pser
                    pser.open(window?.width ?: rawWidth, window?.height ?: rawHeight, pixFmt, cam.cameraInfo?.name, filterName)
                }
                fmt == RecordFormat.MP4 -> {
                    val mp4 = Mp4Writer(file)
                    mp4.sampleTraits = displayTraits
                    mp4.wbRedGain = frameProcessor.wbRedGain
                    mp4.wbGreenGain = frameProcessor.wbGreenGain
                    mp4.wbBlueGain = frameProcessor.wbBlueGain
                    val recordFps = _fps.value.toInt().coerceIn(1, 60)
                    mp4Writer = mp4
                    mp4.open(window?.width ?: (rawWidth / softwareBinning.factor),
                        window?.height ?: (rawHeight / softwareBinning.factor), recordFps)
                }
                fmt == RecordFormat.FITS -> {
                    val fits = FitsSequenceWriter(file, imageType = selection.imageType, subframe = cam.fitsSubframe(roi))
                    applyFitsRecordingMeta(fits)
                    fits.configuredFormat = pixFmt
                    fitsSequenceWriter = fits
                    fits.open()
                }
            }

            _recordingFrameCount.value = 0
            _recordingBytes.value = 0
            _recordingDurationMs.value = 0
            recordDroppedFrames.set(0)
            synchronized(recordingEnqueueLock) {
                recordingAdmission = RecordingAdmission(window, android.os.SystemClock.elapsedRealtime())
                solarRecordingCadence = solarCadence
                _isRecording.value = true
            }
            val bitsInfo = if (fmt == RecordFormat.PSER && !useSERForPser8bit) " ${pixFmt.nativeBits}bit" else ""
            _statusMessage.value = if (useSERForPser8bit) {
                "REC [SER]: ${file.name} (8bit→SER)"
            } else {
                "REC [$effectiveExt$bitsInfo]: ${file.name}"
            }
            FileLogger.i(TAG, "Recording started ($effectiveExt ${pixFmt.name}): ${file.name}")
            startRecordWriteThread(solarCadence)
        } catch (e: Throwable) {
            FileLogger.e(TAG, "startRecording failed format=${_recordFormat.value}", e)
            recordingWriteSession?.fail("recording_start_failed", e)
            closeRecordingResources(saveToGallery = false)
            val detail = e.message.orEmpty()
            _statusMessage.value = if (fmt == RecordFormat.MP4) {
                app.getString(R.string.record_mp4_encoder_failed, detail)
            } else {
                app.getString(R.string.record_error_detail, detail)
            }
        }
    }

    internal fun solarCaptureKey(): StackSessionKey = solarCaptureKey(allowContinuousPreview = false)

    private fun solarCaptureKey(allowContinuousPreview: Boolean): StackSessionKey {
        val cam = checkNotNull(cameraManager.activeCamera) { "Connect the science camera." }
        check(cam !is SimulatedCamera && cam !is com.indigo.mobileobservatory.simulation.VirtualCamera &&
            cam.isOpen.value && cam.isCapturing.value && !_previewPaused.value
        ) { "Resume the live science camera preview." }
        val key = checkNotNull((currentStackKey() ?: if (allowContinuousPreview && cam is QhyCamera && cam.isContinuous16Capture &&
            pendingCaptureChanges.get() == 0 && !filterWheelMoving.value && autoExposureController.mode == AutoExposureMode.OFF) {
            captureSettingsSnapshot(cam)
        } else null)?.rawCaptureKey()) {
            if (cam is QhyCamera && cam.isContinuous16Capture) "Apply a spectral ROI before starting the solar scan."
            else "Wait for the current camera settings and disable auto exposure."
        }
        check(key.format.isMono && key.width >= 32 && key.height >= 8) { "Select a monochrome spectral ROI." }
        return key
    }

    internal suspend fun recommendSolarRoi(): Roi {
        if (remoteActive()) {
            val response = remoteClient.executeJsonAndWait(RemoteCommand.RecommendSolarRoi)
            val roi = response.optJSONObject("result") ?: error("Host returned no solar ROI")
            return Roi(
                x = roi.optInt("x"),
                y = roi.optInt("y"),
                width = roi.optInt("width").coerceAtLeast(1),
                height = roi.optInt("height").coerceAtLeast(1)
            )
        }
        return withContext(Dispatchers.IO) {
        val camera = checkNotNull(cameraManager.activeCamera)
        val continuous = camera is QhyCamera && camera.isContinuous16Capture
        val key = solarCaptureKey(allowContinuousPreview = continuous)
        val generation = camera.scienceCaptureGeneration
        check(!_isRecording.value && !_recordingFinalizing.value && !_roiApplying.value)
        val snapshot = if (continuous && camera is QhyCamera) withQhyPreviewOwnership(camera) {
            check(solarCaptureKey(allowContinuousPreview = true) == key)
            withQhyCaptureStopped(camera) {
                com.indigo.mobileobservatory.camera.captureSingleExposureFrame(camera, timeoutMs = 10_000,
                    checkCamera = { check(cameraManager.activeCamera === camera && camera.isOpen.value) },
                    snapshot = { CameraCfaLayout.ownedSnapshot(CameraCfaLayout.interpret(it, _cameraCfa.value),
                        cameraCfaTraits(camera, _cameraCfa.value)) })
            }
        } else awaitFrameSnapshotWithTraits(5_000, "solar_roi")
        checkNotNull(snapshot) { app.getString(R.string.capture_snapshot_pending) }
        val frame = snapshot.frame
        check((continuous || frame.captureGeneration == generation) && frame.pixelFormat.isMono &&
            frame.width == key.width && frame.height == key.height &&
            snapshot.traits?.alignment == com.indigo.mobileobservatory.stacking.SampleAlignment.RIGHT)
        val file = File.createTempFile("solar-roi-", ".ser", app.cacheDir)
        try {
            val spectrum = com.indigo.mobileobservatory.solar.SolarScanNative.spectralRoiInput(frame)
            val writer = SERWriter(file)
            try {
                writer.open(spectrum.width, spectrum.height, spectrum.pixelFormat)
                writer.writeFrame(spectrum)
            } finally {
                writer.close()
            }
            val job = currentCoroutineContext()[Job]
            val analysis = com.indigo.mobileobservatory.solar.SolarScanNative.analyze(
                file, object : com.indigo.mobileobservatory.solar.SolarNativeObserver {
                    override fun isCancelled() = job?.isActive == false
                    override fun onProgress(value: Float) = Unit
                }
            )
            currentCoroutineContext().ensureActive()
            check(cameraManager.activeCamera === camera && (continuous || camera.scienceCaptureGeneration == generation) &&
                solarCaptureKey(allowContinuousPreview = continuous) == key && !_isRecording.value && !_recordingFinalizing.value && !_roiApplying.value)
            check(analysis.confidence > 0 && analysis.validColumns >= 8) {
                app.getString(R.string.solar_capture_line_missing)
            }
            val source = key.roi
            val top = (analysis.roiTop.toLong() * source.height / frame.height).toInt()
            val end = (analysis.roiTop + analysis.roiHeight).toLong() * source.height
            val bottom = ((end + frame.height - 1) / frame.height).toInt()
            source.copy(y = source.y + top, height = bottom - top)
        } finally {
            file.delete()
        }
        }
    }

    internal val canSolarSweep: Boolean get() = mountModule.canSolarSweep

    internal suspend fun readSolarChord(key: StackSessionKey, source: File): Pair<com.indigo.mobileobservatory.solar.SolarSlitSample, Int> {
        check(solarCaptureKey() == key)
        val snapshot = checkNotNull(awaitFrameSnapshotWithTraits(2_000, "solar_center")) {
            app.getString(R.string.capture_snapshot_pending)
        }
        val frame = snapshot.frame
        check(solarCaptureKey() == key && frame.width == key.width && frame.height == key.height && frame.pixelFormat.isMono &&
            snapshot.traits?.alignment == com.indigo.mobileobservatory.stacking.SampleAlignment.RIGHT)
        val sample = com.indigo.mobileobservatory.solar.SolarScanNative.spectralRoiInput(frame)
        SERWriter(source).also { writer ->
            try {
                writer.open(sample.width, sample.height, sample.pixelFormat)
                writer.writeFrame(sample)
            } finally { writer.close() }
        }
        return com.indigo.mobileobservatory.solar.SolarScanNative.liveChord(source) to sample.width
    }

    internal suspend fun <T> withSolarCapture(operation: suspend () -> T): T {
        synchronized(recordingLifecycleLock) {
            check(!_isRecording.value && !_recordingFinalizing.value && recordingWriteSession == null &&
                currentRecordingFile == null && !hasOpenRecorder()) {
                app.getString(R.string.solar_trial_recording_busy)
            }
            synchronized(guideOperationLock) {
                val main = cameraManager.activeCamera
                check(!centeringReserved && !guideOwnsCamera() && !guideUsesPhysicalCamera(main) && primaryCaptureOwner.get() == null &&
                    pendingPrimaryWrites.none { isGuideCamera(main, it) } && auxiliaryCaptureOwned.compareAndSet(false, true)) {
                    app.getString(R.string.solar_trial_capture_busy)
                }
                auxiliaryOrSolarCamera = main
                solarCaptureOwned = true
                _auxiliaryCaptureBusy.value = true
            }
        }
        try {
            return operation()
        } finally {
            synchronized(recordingLifecycleLock) {
                solarCaptureOwned = false
                releaseAuxiliaryCapture()
            }
        }
    }

    internal suspend fun withSolarMount(operation: suspend (com.indigo.mobileobservatory.mount.SolarMountMotion) -> Unit) =
        withSolarCapture { mountModule.runSolarMotion(operation) }

    internal class SolarSerRecording(
        val file: File,
        internal val session: RecordingWriteSession<QueuedSample>,
        internal val cadence: SolarFrameCadence,
        internal val droppedAtStop: AtomicLong = AtomicLong()
    )

    internal fun startSolarSer(expected: StackSessionKey, measureTiming: Boolean = true): SolarSerRecording = synchronized(recordingLifecycleLock) {
        check(recordingWriteSession == null && currentRecordingFile == null && !_isRecording.value) {
            "Finish the current recording first."
        }
        check(solarCaptureKey() == expected) { "Camera settings changed. Repeat calibration." }
        val cadence = SolarFrameCadence(measureTiming)
        startRecording(cadence)
        val file = checkNotNull(currentRecordingFile) { _statusMessage.value.ifBlank { "Could not start SER recording." } }
        SolarSerRecording(file, checkNotNull(recordingWriteSession), cadence)
    }

    internal fun checkSolarSer(recording: SolarSerRecording, expected: StackSessionKey) {
        check(_isRecording.value && recordingWriteSession === recording.session &&
            !recording.session.hasFailed && !recordingCaptureChanged && solarCaptureKey() == expected
        ) { "SER capture stopped or the camera settings changed." }
    }

    internal suspend fun finishSolarSer(recording: SolarSerRecording) {
        synchronized(recordingLifecycleLock) {
            if (recordingWriteSession === recording.session) {
                closeRecordingResources(saveToGallery = false)
                recording.droppedAtStop.set(recordDroppedFrames.get())
            }
        }
        val outcome = withTimeout(15_000) { recording.session.awaitCompletion() }
        check(outcome.succeeded) { outcome.cause?.message ?: outcome.failure.orEmpty() }
    }

    fun stopRecording() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StopRecording)
            return
        }
        stopLocalRecording()
    }

    private fun stopLocalRecording() {
        val wasSimulated = simulatedRecordingJob != null
        closeRecordingResources(saveToGallery = true)
        if (wasSimulated) _statusMessage.value = app.getString(R.string.sim_camera_recording_done)
    }

    private fun closeRecordingResources(saveToGallery: Boolean): RecordingWriteOutcome? {
        simulatedRecordingEpoch.incrementAndGet()
        simulatedRecordingJob?.cancel(); simulatedRecordingJob = null
        val session = synchronized(recordingLifecycleLock) {
            synchronized(recordingEnqueueLock) {
                _isRecording.value = false
                solarRecordingCadence = null
            }
            planetTracking.recordingStopped()
            recordingSaveToGallery = recordingSaveToGallery || saveToGallery
            recordingWriteSession?.also {
                _recordingFinalizing.value = true
                it.requestStop()
            } ?: run {
                // Opening failed before a worker could own the file. This is never success.
                if (currentRecordingFile != null || hasOpenRecorder()) {
                    val error = runCatching { closeRecorders() }.exceptionOrNull()
                    finishRecordingResources(RecordingWriteOutcome("recording_start_failed", error))
                } else {
                    recordingAdmission = null
                    rawRecordingLayout = null
                }
                null
            }
        }
        // Completion owns cleanup/status. UI callers return while the writer drains; the
        // SDK-settings coroutine awaits awaitCompletion before applying a new pixel layout.
        return session?.outcome
    }

    private fun finishRecordingResources(outcome: RecordingWriteOutcome) {
        val recordedFile = currentRecordingFile
        val captureKey = recordingCaptureKey
        if (recordedFile != null && recordedFile.extension.lowercase() in setOf("ser", "pser")) {
            runCatching {
                if (!outcome.succeeded)
                    CalibrationRecordingContext.invalidate(recordedFile, outcome.failure ?: "recording_failed")
                else if (recordingAdmission?.window?.preservesReadout == false)
                    CalibrationRecordingContext.invalidate(recordedFile, "moving_planet_roi")
                else if (recordingCaptureChanged || captureKey == null)
                    CalibrationRecordingContext.invalidate(recordedFile, "capture_settings_changed")
                else CalibrationRecordingContext.writeForRecording(recordedFile, captureKey, recordingCaptureTemperature)
            }.onFailure { error ->
                Log.w(TAG, "Recording capture context could not be finalized", error)
                runCatching { CalibrationRecordingContext.invalidate(recordedFile, "recording_context_failed") }
                    .onFailure { Log.w(TAG, "Recording context invalidation also failed", it) }
            }
        }
        // Release the library's busy gate only after the sidecar is final (or explicitly invalid).
        recordingAdmission = null
        currentRecordingFile = null
        recordingCaptureKey = null
        recordingCaptureChanged = false
        recordingCaptureTemperature = null
        rawRecordingLayout = null
        recordingDisplayTraits = null
        while (true) recordBufferPool.release((recordWriteQueue.poll() ?: break).frame.data)
        recordBufferPool.clear()
        if (outcome.succeeded && recordingSaveToGallery && recordedFile != null &&
            recordedFile.extension.equals("mp4", ignoreCase = true) && recordedFile.exists()) {
            viewModelScope.launch(Dispatchers.IO) {
                saveMp4ToGallery(recordedFile)
            }
        }
        recordingSaveToGallery = false
    }

    private fun hasOpenRecorder(): Boolean {
        return serWriter?.isOpen == true ||
            pserWriter?.isOpen == true ||
            mp4Writer?.isOpen == true ||
            fitsSequenceWriter?.isOpen == true
    }

    private fun applyFitsRecordingMeta(writer: FitsSequenceWriter) {
        val cam = cameraManager.activeCamera
        writer.exposureSeconds = (cam?.currentExposureUs ?: _exposureUs.value) / 1_000_000f
        writer.gain = cam?.currentGain ?: _gain.value
        val cap = cam?.gainCapability
        writer.gainKind = cap?.kind ?: GainControlKind.NATIVE_GAIN
        writer.gainLabel = cap?.label ?: "Gain"
        writer.gainUnit = cap?.unit
        writer.gainDbEquivalent = cam?.gainDbEquivalent(writer.gain)
        writer.cameraName = cam?.cameraInfo?.name ?: writer.cameraName
        writer.filterName = currentFilterName()
        writer.configuredFormat = cam?.let { CameraCfaLayout.effectiveFormat(it.currentPixelFormat, _cameraCfa.value) } ?: writer.configuredFormat
        writer.pixelSizeUm = cam?.cameraInfo?.pixelSizeUm
        writer.focalLengthMm = prefs.getFloat("plate_focal_length_mm", 0f).takeIf { it > 0f }
        writer.binning = _binning.value
    }

    private fun saveMp4ToGallery(mp4File: File) {
        val app = getApplication<Application>()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, mp4File.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/MobileObservatory")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = app.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    app.contentResolver.openOutputStream(uri)?.use { os ->
                        mp4File.inputStream().use { it.copyTo(os) }
                    }
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    app.contentResolver.update(uri, values, null, null)
                    Log.i(TAG, "MP4 saved to gallery: $uri")
                }
            } else {
                val moviesDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "MobileObservatory"
                )
                moviesDir.mkdirs()
                val galleryFile = File(moviesDir, mp4File.name)
                mp4File.copyTo(galleryFile, overwrite = true)
                MediaScannerConnection.scanFile(
                    app, arrayOf(galleryFile.absolutePath), arrayOf("video/mp4")
                ) { path, uri -> Log.i(TAG, "MP4 scanned: $path -> $uri") }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to save MP4 to gallery: ${e.message}")
        }
    }

    private data class CaptureAttempt(
        val succeeded: Boolean,
        val format: String,
        val errorKey: String? = null,
    )

    fun capture() {
        requestCapture()
    }

    /** Shared occupancy guard for Iris actions that must not interrupt a pending frame or device write. */
    internal fun irisCaptureBusyReason(): String? = when {
        primaryCaptureOwner.get() != null || frameSnapshots.currentState != null || dslrStillBusy.get() ->
            "iris.capture.capture_busy"
        pendingCaptureChanges.get() != 0 || _cameraCfaApplying.value || binningSwitching || _roiApplying.value ->
            "iris.capture.settings_busy"
        mountModule.precisionGotoProgress.value.isActive -> "iris.capture.precision_goto_active"
        else -> null
    }

    /**
     * Single-frame capture used by the confirmed local Iris action. The result
     * carries only the verified format; file paths stay inside the host.
     */
    internal suspend fun captureSingleFrameForIris(timeoutMs: Long = 30_000L): Result<String> {
        val deferred = CompletableDeferred<Result<String>>()
        withContext(Dispatchers.Main.immediate) {
            requestCapture { attempt ->
                val outcome = if (attempt.succeeded) {
                    Result.success(attempt.format)
                } else {
                    Result.failure(IllegalStateException(attempt.errorKey ?: "iris.capture.failed"))
                }
                deferred.complete(outcome)
            }
        }
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
            ?: Result.failure(IllegalStateException("iris.capture.completion_unconfirmed"))
    }

    private fun requestCapture(onComplete: ((CaptureAttempt) -> Unit)? = null) {
        val format = _captureFormat.value.name
        fun unavailable(key: String) {
            onComplete?.invoke(CaptureAttempt(false, format, key))
        }
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.CaptureSnapshot)
            unavailable("iris.capture.remote_session_active")
            return
        }
        if (isSimulationCamera(cameraManager.activeCamera)) {
            _statusMessage.value = app.getString(R.string.sim_camera_capture_done)
            unavailable("iris.capture.simulation_unavailable")
            return
        }
        if (centeringReserved || primaryCaptureOwner.get() != null || cameraManager.activeCamera is QhyCamera && mountModule.precisionGotoProgress.value.isActive) {
            _statusMessage.value = app.getString(R.string.polar_capture_busy)
            unavailable("iris.capture.busy")
            return
        }
        when (_captureFormat.value) {
            CaptureFormat.FITS -> captureFits(onComplete)
            CaptureFormat.JPG -> captureJpg(onComplete)
        }
    }

    suspend fun captureTempFitsForPlateSolve(requestedExposureUs: Float? = null, requestedGain: Float? = null,
        focalLengthMm: Float? = null, preferFullFrame: Boolean = false,
        restoreQhySettings: Boolean = false,
        onCaptureGeometry: (Roi, Int) -> Unit = { _, _ -> }): File? =
        if (remoteActive()) {
            runCatching {
                remoteClient.captureTempFitsForPlateSolve(
                    RemoteCommand.CaptureTempFitsForPlateSolve(
                        exposureUs = requestedExposureUs,
                        gain = requestedGain,
                        focalLengthMm = focalLengthMm,
                        preferFullFrame = preferFullFrame,
                        restoreQhySettings = restoreQhySettings
                    )
                )
            }.onFailure { failure ->
                _statusMessage.value = failure.message?.takeIf(String::isNotBlank)
                    ?: "远程 FITS 拍摄失败"
            }.getOrNull()
        } else withContext(Dispatchers.IO) {
        captureSettingsMutex.withLock {
            _virtualObservation.value?.let { session ->
                check(cameraManager.activeCamera === session.primary) { app.getString(R.string.polar_capture_no_camera) }
                check(!_isRecording.value) { app.getString(R.string.polar_exposure_capture_busy) }
                if (!tryClaimPrimaryCapture(session.primary))
                    rejectPolarCapture("capture_owned", R.string.polar_capture_owned)
                try {
                    _previewPaused.value = true
                    cancelPendingFrameSnapshot("polar_capture_started")
                    invalidatePreviewRun(); previewPipeline.stop(clearFrame = false); stopExposureTimer()
                    return@withLock session.capture(requestedExposureUs ?: session.primary.currentExposureUs, requestedGain)
                } finally {
                    if (cameraManager.activeCamera === session.primary) {
                        _exposureUs.value = session.primary.currentExposureUs
                        syncGainState(session.primary)
                    }
                    primaryCaptureOwner.set(null)
                }
            }
            val cam = cameraManager.activeCamera ?: error(app.getString(R.string.polar_capture_no_camera))
            check(cam.isOpen.value) { app.getString(R.string.polar_capture_no_camera) }
            check(cam.recordsLiveViewAsScience && cam.currentPixelFormat != PixelFormat.RGB24) {
                app.getString(R.string.dslr_live_view_not_science)
            }
            if (primaryCaptureOwner.get() != null) rejectPolarCapture("capture_owned", R.string.polar_capture_owned)
            frameSnapshots.currentState?.let { snapshot ->
                rejectPolarCapture("snapshot_${snapshot.phase.name.lowercase()}",
                    if (snapshot.phase == FrameSnapshotRequests.Phase.WAITING) R.string.capture_snapshot_pending
                    else R.string.capture_snapshot_finishing)
            }
            check(autoExposureController.mode == AutoExposureMode.OFF) { app.getString(R.string.polar_capture_manual_exposure) }
            check(!_isRecording.value && currentRecordingFile == null && stacking.live.state.value.phase != LiveStackPhase.RUNNING) {
                app.getString(R.string.polar_exposure_capture_busy)
            }
            if (requestedExposureUs != null) {
                check(requestedExposureUs.isFinite() && requestedExposureUs in cam.exposureRange.min..cam.hwExposureMaxUs) {
                    app.getString(R.string.polar_exposure_out_of_range, cam.exposureRange.min / 1_000_000f, cam.hwExposureMaxUs / 1_000_000f)
                }
            }
            if (pendingCaptureChanges.get() != 0) rejectPolarCapture("settings_pending", R.string.polar_settings_busy)
            if (!tryClaimPrimaryCapture(cam))
                rejectPolarCapture("capture_owned", R.string.polar_capture_owned)
            val deferPreview = restoreQhySettings && mountModule.precisionGotoProgress.value.isActive
            val qhy = (cam as? QhyCamera)?.takeIf {
                restoreQhySettings && (it.supportsSingleExposure || it.canSwitchToMono16ForCentering)
            }
            val previewFormat = cam.currentPixelFormat
            val resumePreview = qhy != null && cam.isCapturing.value && !_previewPaused.value
            if (resumePreview && deferPreview && cam is QhyCamera) pausedQhyForCentering.set(cam)
            val previewExposure = cam.currentExposureUs
            val previewGain = cam.currentGain
            val previewLongExposure = cam.longExposureEnabled
            try {
                _previewPaused.value = true
                cancelPendingFrameSnapshot("polar_capture_started")
                invalidatePreviewRun()
                previewPipeline.stop(clearFrame = false)
                stopExposureTimer()
                scienceProvenance.clear()
                _scienceCaptureReady.value = false
                withContext(NonCancellable) { cam.stopCapture() }
                check(cam.isCaptureStopped) { app.getString(R.string.polar_capture_stop_failed) }
                currentCoroutineContext().ensureActive()
                if (qhy?.canSwitchToMono16ForCentering == true) {
                    check(qhy.setReadoutAndPixelFormat(null, PixelFormat.MONO16) && qhy.supportsSingleExposure) {
                        app.getString(R.string.wfp_reference_science)
                    }
                }
                if (requestedGain != null && requestedGain != cam.currentGain) {
                    val normalized = GainValueNormalizer.normalize(cam.gainCapability, requestedGain)
                    check(requestedGain.isFinite() && kotlin.math.abs(normalized - requestedGain) <= maxOf(1f, cam.gainCapability.step)) {
                        app.getString(R.string.solve_gain_invalid)
                    }
                    gainWriteMutex.withLock {
                        invalidateStackSettings()
                        cam.setGain(normalized)
                        syncGainState(cam)
                        check(kotlin.math.abs(cam.currentGain - normalized) <= maxOf(.01f, cam.gainCapability.step)) {
                            app.getString(R.string.solve_gain_invalid)
                        }
                    }
                }
                if (requestedExposureUs != null) {
                    if (requestedExposureUs != cam.currentExposureUs) {
                        invalidateStackSettings()
                        val previousLongExposure = cam.longExposureEnabled
                        var applied = false
                        try {
                            currentCoroutineContext().ensureActive()
                            exposureWriteMutex.withLock {
                                val longExposure = requestedExposureUs > ExposureLimits.SHORT_MAX_US
                                cam.longExposureEnabled = longExposure
                                _longExposureEnabled.value = longExposure
                                cam.setExposureTime(requestedExposureUs)
                                check(cameraManager.activeCamera === cam) { app.getString(R.string.polar_capture_no_camera) }
                                _exposureUs.value = cam.currentExposureUs
                                check(com.indigo.mobileobservatory.polar.PolarExposure.matchesReadback(requestedExposureUs, cam.currentExposureUs)) {
                                    app.getString(R.string.polar_exposure_not_applied, requestedExposureUs / 1_000_000f, cam.currentExposureUs / 1_000_000f)
                                }
                                applied = true
                            }
                        } finally {
                            if (!applied) {
                                cam.longExposureEnabled = previousLongExposure
                                _longExposureEnabled.value = previousLongExposure
                            }
                            refreshExposureUiLimits()
                        }
                    }
                }
                val previousRoi = cam.currentRoi
                val useFullFrame = preferFullFrame && cam.supportsHostRoi
                if (useFullFrame) {
                    cam.resetRoi()
                    _roi.value = cam.currentRoi
                }
                try {
                    if (useFullFrame && qhy != null) check(cam.currentRoi == qhy.fullFrameRoi) {
                        app.getString(R.string.polar_capture_settings_changed)
                    }
                    val exposure = cam.currentExposureUs
                    val gain = cam.currentGain
                    val roi = cam.currentRoi
                    val bin = _binning.value
                    val format = cam.currentPixelFormat
                    onCaptureGeometry(roi, cam.roiSensorScale)
                    val captured = acquireScienceExposure(cam, exposure, gain, roi, bin, format)
                    val frame = captured.frame
                    FileLogger.i("PolarCapture", "Single exposure complete; camera stopped before FITS/solve")
                    val dir = File(app.cacheDir, "polar_align").also { check(it.isDirectory || it.mkdirs()) }
                    val file = File(dir, "polar_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(8)}.fits")
                    val info = cam.cameraInfo
                    try {
                        fitsWriter.write(file = file, frame = frame, exposureSeconds = exposure / 1_000_000f,
                            gain = gain, gainKind = cam.gainCapability.kind, gainLabel = cam.gainCapability.label,
                            gainUnit = cam.gainCapability.unit, gainDbEquivalent = cam.gainDbEquivalent(gain),
                            cameraName = info?.name, filterName = currentFilterName(), configuredFormat = frame.pixelFormat,
                            pixelSizeUm = info?.pixelSizeUm,
                            focalLengthMm = focalLengthMm ?: prefs.getFloat("plate_focal_length_mm", 0f).takeIf { it > 0f }, binning = bin,
                            exposureStartedAt = captured.exposureStartedAt)
                        currentCoroutineContext().ensureActive()
                        FileLogger.i("PolarCapture", "Captured file=${file.absolutePath} bytes=${file.length()} frame=${frame.width}x${frame.height} timestamp=${frame.timestamp}")
                        file
                    } catch (failure: Throwable) { file.delete(); throw failure }
                } finally {
                    if (useFullFrame && cam.currentRoi != previousRoi &&
                        cameraManager.activeCamera === cam) {
                        cam.setRoi(previousRoi)
                        _roi.value = cam.currentRoi
                    }
                }
            } finally {
                try {
                    if (qhy != null) withContext(NonCancellable) {
                        if (cameraManager.activeCamera === qhy && qhy.isOpen.value && qhy.isCaptureStopped) {
                            if (qhy.currentPixelFormat != previewFormat && !qhy.setReadoutAndPixelFormat(null, previewFormat)) {
                                pausedQhyForCentering.compareAndSet(qhy, null)
                                _pixelFormat.value = qhy.currentPixelFormat
                                error(app.getString(R.string.polar_capture_settings_changed))
                            }
                            if (cam.currentExposureUs != previewExposure) cam.setExposureTime(previewExposure)
                            if (cam.currentGain != previewGain) cam.setGain(previewGain)
                            cam.longExposureEnabled = previewLongExposure
                            _longExposureEnabled.value = previewLongExposure
                            _exposureUs.value = cam.currentExposureUs
                            syncGainState(cam)
                            refreshExposureUiLimits()
                            if (resumePreview && !deferPreview) {
                                _previewPaused.value = false
                                restoreQhyCapturePreview(qhy)
                            }
                        }
                    }
                } finally { primaryCaptureOwner.set(null) }
            }
        }
    }

    private data class AuxiliaryCaptureContext(val camera: Camera, val info: CameraInfo, val roi: Roi,
        val gain: Float, val binning: Int, val roiSensorScale: Int, val focalLengthMm: Float?, val generation: Long,
        val acquisitionIdentity: String, val opticalRevision: com.indigo.mobileobservatory.pointing.PointingRepository.CaptureRevision)

    fun auxiliaryCalibrationFailure(error: Throwable): String {
        FileLogger.e(TAG, "Auxiliary optical sampling failed", error)
        val message = error.message.orEmpty()
        val resource = when {
            error is kotlinx.coroutines.TimeoutCancellationException -> R.string.wfa_retry_stable
            message.contains("Choose another direction") -> R.string.wfa_move_further
            message.contains("Validation error") || message.contains("roll validation") -> R.string.wfa_validation_failed
            message.contains("Stop recording") || message.contains("Pause the current capture") -> R.string.wfa_pause_capture
            else -> null
        }
        return resource?.let(app::getString) ?: if (message.any { it in '\u4e00'..'\u9fff' }) message
            else app.getString(R.string.wfa_stability_failed)
    }

    private fun auxiliaryFocalLengthMm(): Float? {
        val reader = object : com.indigo.mobileobservatory.astro.OpticsPrefReader {
            override fun getString(key: String, default: String?) = prefs.getString(key, default)
            override fun getBoolean(key: String, default: Boolean) = prefs.getBoolean(key, default)
            override fun getFloat(key: String, default: Float) = prefs.getFloat(key, default)
            override fun contains(key: String) = prefs.contains(key)
        }
        val config = com.indigo.mobileobservatory.astro.PointingOpticsConfiguration.load(reader,
            secondaryGeometry = _guideCameraGeometry.value)
        val id = com.indigo.mobileobservatory.astro.OpticsTrainId.SECONDARY
        if (id in config.confirmedTrains) {
            val train = config.secondary
            return train.focalLengthMm(config.telescopes)?.takeIf { it.isFinite() && it > 0 }?.toFloat()
        }
        // The legacy explicit plate focal-length setting describes the guide optical path.
        // A planning overlay's built-in 500 mm default is never passed to astrometry.
        return prefs.getFloat("plate_focal_length_mm", 0f).takeIf { it.isFinite() && it > 0 }
    }

    private suspend fun <T> withAuxiliaryCapture(lease: AuxiliaryCenterLease? = null, block: suspend (AuxiliaryCaptureContext,
        com.indigo.mobileobservatory.pointing.AuxiliaryFrameCollector) -> T): T {
        val (cam, generation) = synchronized(guideOperationLock) {
            check(!guideOwnsCamera()) { app.getString(R.string.wfa_stop_guiding) }
            val guide = guideCameraManager.activeCamera
            check(!guideUsesPhysicalCamera(guide, includeGuidePreview = false)) { app.getString(R.string.wfa_wait_settings) }
            check(auxiliaryCenterLease === lease && !guideCaptureBlocked(lease) &&
                auxiliaryCaptureOwned.compareAndSet(false, true)) {
                app.getString(R.string.wfa_capture_busy)
            }
            auxiliaryOrSolarCamera = guide
            _auxiliaryCaptureBusy.value = true
            guide to guideGeneration
        }
        var collector: com.indigo.mobileobservatory.pointing.AuxiliaryFrameCollector? = null
        try {
            return withContext(Dispatchers.IO) {
                val captureJob = currentCoroutineContext()[Job]
                fun requireCamera() {
                    check(!guideClosing && generation == guideGeneration && guideCameraManager.activeCamera === cam) {
                        app.getString(R.string.wfa_camera_changed)
                    }
                }
                synchronized(guideOperationLock) {
                    requireCamera()
                    auxiliaryCaptureJob = captureJob
                }
                check(d50Manager.status().installed) { app.getString(R.string.precision_goto_need_d50) }
                checkNotNull(cam) { app.getString(R.string.connect_guide_camera_first) }
                check(guideCameraManager.activeCamera === cam) { app.getString(R.string.wfa_camera_changed) }
                pointingRepository.observeConnectedCamera("secondary", CameraReferenceIdentity.of(cam))
                val opticalRevision = pointingRepository.captureRevision("secondary")
                check(cam.recordsLiveViewAsScience && cam.sciencePixelTraits != null && !cam.currentPixelFormat.isRgb &&
                    !cam.requiresHighBitScienceCapture) { app.getString(R.string.wfa_choose_raw) }
                check(cam.currentExposureUs in 500_000f..5_000_000f) { app.getString(R.string.wfa_exposure_range) }
                check(cam.isCapturing.value) { app.getString(R.string.wfa_resume_auxiliary) }
                val rawBytes = cam.currentRoi.width.toLong() * cam.currentRoi.height * cam.currentPixelFormat.bytesPerPixel
                val main = cameraManager.activeCamera
                val mainBytes = main?.let { it.currentRoi.width.toLong() * it.currentRoi.height * it.currentPixelFormat.bytesPerPixel } ?: 0
                val runtime = Runtime.getRuntime()
                val freeHeap = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
                check(freeHeap >= com.indigo.mobileobservatory.pointing.AuxiliaryCaptureMemoryBudget.requiredHeapBytes(rawBytes, mainBytes))
                    { app.getString(R.string.wfa_memory_budget) }
                val mainUsb = cameraManager.claimedUsbDevice
                check(mainUsb == null || !guideCameraManager.holdsUsbDevice(mainUsb)) { app.getString(R.string.select_different_guide_camera) }
                val captured = guideGainWriteMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    synchronized(guideOperationLock) { requireCamera() }
                    cam.stopCapture()
                    check(!cam.isCapturing.value) { app.getString(R.string.wfa_resume_auxiliary) }
                    val priorGeneration = cam.scienceCaptureGeneration
                    val startedUtc = System.currentTimeMillis()
                    val started = android.os.SystemClock.elapsedRealtime()
                    val stream = com.indigo.mobileobservatory.pointing.AuxiliaryFrameCollector(started, startedUtc,
                        (cam.currentExposureUs / 1000).toLong(), rawBytes)
                    collector = stream; auxiliaryCollector.set(stream)
                    currentCoroutineContext().ensureActive()
                    synchronized(guideOperationLock) { requireCamera() }
                    startGuidePreview(cam)
                    if (lease != null) check(cam.scienceCaptureGeneration != priorGeneration) {
                        app.getString(R.string.wfa_retry_stable)
                    }
                    AuxiliaryCaptureContext(cam, requireNotNull(cam.cameraInfo), cam.currentRoi, cam.currentGain,
                        (cam as? CameraBinningCapable)?.currentHardwareBin ?: 1, cam.roiSensorScale,
                        auxiliaryFocalLengthMm(), requireNotNull(cam.scienceCaptureGeneration), CameraReferenceIdentity.of(cam), opticalRevision) to stream
                }
                block(captured.first, captured.second)
            }
        } finally {
            collector?.let { auxiliaryCollector.compareAndSet(it, null); it.close() }
            auxiliaryCaptureJob = null
            releaseAuxiliaryCapture()
        }
    }

    private fun releaseAuxiliaryCapture() = synchronized(guideOperationLock) {
        auxiliaryOrSolarCamera = null
        auxiliaryCaptureOwned.set(false)
        _auxiliaryCaptureBusy.value = false
    }

    private fun checkAuxiliaryContext(context: AuxiliaryCaptureContext, raw: com.indigo.mobileobservatory.pointing.AuxiliaryRawSample) {
        check(guideCameraManager.activeCamera === context.camera && context.camera.scienceCaptureGeneration == context.generation &&
            pointingRepository.isCurrent(context.opticalRevision) && CameraReferenceIdentity.of(context.camera) == context.acquisitionIdentity &&
            raw.frame.captureGeneration == context.generation && context.camera.currentRoi == context.roi &&
            context.camera.currentGain == context.gain) { app.getString(R.string.wfa_camera_changed) }
    }

    /** Display-only solve. Neither the finder footprint nor the optional annotation is a primary plate. */
    suspend fun solveAuxiliaryFrame(): RemotePlateSolveOutcome {
        if (remoteActive()) return remoteClient.solveAuxiliaryFrame()
        // A main-camera or imported-file value in the legacy plate-solve preference
        // cannot describe an independent finder. Only use its confirmed sensor train.
        val revision = pointingOpticsRevision.value
        val optics = pointingOpticsConfiguration()
        val focal = optics.secondary.focalLengthMm(optics.telescopes)?.toFloat()
        check(OpticsTrainId.SECONDARY in optics.confirmedTrains && optics.secondary.mode == FovInstrumentMode.SENSOR &&
            focal != null && focal.isFinite() && focal > 0f) { app.getString(R.string.finder_confirm_optics) }
        return withAuxiliaryCapture { context, stream ->
            check(context.focalLengthMm == focal && revision == pointingOpticsRevision.value) {
                app.getString(R.string.wfp_configuration_changed)
            }
            val raw = withTimeout(30_000) { stream.receive() }
            checkAuxiliaryContext(context, raw)
            auxiliaryCollector.compareAndSet(stream, null)
            stream.close()
            val frame = raw.frame
            val info = context.info
            val file = File.createTempFile("finder_", ".fits", app.cacheDir)
            try {
                fitsWriter.write(file = file, frame = frame, exposureSeconds = raw.stamp.exposureDurationMs / 1000f,
                    gain = context.gain, cameraName = info.name, configuredFormat = frame.pixelFormat,
                    pixelSizeUm = info.pixelSizeUm, focalLengthMm = focal, binning = context.binning)
                val hints = FitsSolveHintReader.read(file)
                val fov = checkNotNull(hints.fovHeightDeg?.takeIf { it > 0 }) { app.getString(R.string.plate_solve_need_optics) }
                val result = astapRunner.solve(file, fov, mountCoordinates = null, searchRadiusDeg = null)
                checkAuxiliaryContext(context, raw)
                currentCoroutineContext().ensureActive()
                // A cropped image can still be solved even when the optical axis is outside its ROI.
                val axis = com.indigo.mobileobservatory.pointing.primaryTelescopeAxis
                val installed = pointingRepository.auxiliaryRelationship(context.acquisitionIdentity)
                val estimate = if (result.success && installed != null && result.wcsHeaderPath != null) {
                    val observation = try {
                        solvedReference(file, raw.stamp, context.roi, info, frame.width, frame.height, "secondary",
                            context.roiSensorScale, context.acquisitionIdentity, result, null)
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { null }
                    observation?.takeIf { installed.isIndependentReading(it) &&
                        pointingRepository.relationshipFor(it, axis) == installed }?.let { installed.estimate(it, axis) }
                } else null
                checkAuxiliaryContext(context, raw)
                check(revision == pointingOpticsRevision.value) { app.getString(R.string.wfp_configuration_changed) }
                RemotePlateSolveOutcome(result.copy(wcsHeaderPath = null), hints, estimate)
            } finally {
                file.delete()
            }
        }
    }

    /** A new verified auxiliary observation for push-to; this is never substituted for a main-camera plate. */
    suspend fun captureAuxiliaryReference(): com.indigo.mobileobservatory.pointing.OpticalObservation = withAuxiliaryCapture { context, stream ->
        val raw = withTimeout(30_000) { stream.receive() }
        checkAuxiliaryContext(context, raw)
        auxiliaryCollector.compareAndSet(stream, null); stream.close()
        val solved = solveReferenceFrame(raw.frame, raw.stamp, context.roi, context.info, context.gain,
            context.focalLengthMm, context.binning, "secondary", roiSensorScale = context.roiSensorScale,
            acquisitionIdentity = context.acquisitionIdentity, opticalRevision = context.opticalRevision)
        checkAuxiliaryContext(context, raw)
        solved
    }

    /** Fresh final plate, after two independent solves, with continuous raw motion coverage
     * throughout solver work. A slow final solve is still old; the caller keeps the 10 s limit. */
    suspend fun captureAuxiliaryStableReference(site: ObserverSite, trackingSky: Boolean = false):
        com.indigo.mobileobservatory.pointing.AuxiliaryStableReference = captureAuxiliaryStableReference(site, trackingSky, null)

    private suspend fun captureAuxiliaryStableReference(site: ObserverSite, trackingSky: Boolean, lease: AuxiliaryCenterLease?):
        com.indigo.mobileobservatory.pointing.AuxiliaryStableReference = withAuxiliaryCapture(lease) { context, stream ->
        withTimeout(40_000) { coroutineScope {
            val evidence = ArrayList<com.indigo.mobileobservatory.pointing.OpticalFrameStability>()
            val latest = AtomicReference<com.indigo.mobileobservatory.pointing.AuxiliaryRawSample?>(null)
            suspend fun receive(): com.indigo.mobileobservatory.pointing.AuxiliaryRawSample {
                val raw = stream.receive(); checkAuxiliaryContext(context, raw)
                val psf = com.indigo.mobileobservatory.pointing.OpticalPsfSampler.sample(raw.frame, raw.traits)
                val frameEvidence = com.indigo.mobileobservatory.pointing.OpticalFrameStability(raw.frame.frameId,
                    raw.startElapsedMs, raw.endElapsedMs, raw.exposureDurationMs, context.generation,
                    raw.frame.width, raw.frame.height, psf, raw.earliestExposureElapsedMs)
                frameEvidence.validate()
                synchronized(evidence) {
                    check(evidence.size < 64) { app.getString(R.string.wfa_retry_stable) }
                    evidence += frameEvidence
                }
                latest.set(raw); return raw
            }
            // Keep the first frame: discarding it would leave the conservative exposure
            // interval without optical motion coverage. A delayed start is a retry.
            val initial = stream.receive()
            checkAuxiliaryContext(context, initial)
            val firstEvidence = com.indigo.mobileobservatory.pointing.OpticalFrameStability(initial.frame.frameId,
                initial.startElapsedMs, initial.endElapsedMs, initial.exposureDurationMs, context.generation,
                initial.frame.width, initial.frame.height, com.indigo.mobileobservatory.pointing.OpticalPsfSampler.sample(initial.frame, initial.traits), initial.earliestExposureElapsedMs)
            firstEvidence.validate(); evidence += firstEvidence; latest.set(initial)
            val producer = launch { while (true) receive() }
            val solved = ArrayList<com.indigo.mobileobservatory.pointing.OpticalStabilitySample>()
            var selected = initial
            repeat(3) { index ->
                if (index > 0) {
                    while (latest.get()?.frame?.frameId?.let { it > selected.frame.frameId } != true) delay(20)
                    selected = requireNotNull(latest.get())
                }
                val raw = selected
                val observation = solveReferenceFrame(raw.frame, raw.stamp, context.roi, context.info, context.gain,
                    context.focalLengthMm, context.binning, "secondary", roiSensorScale = context.roiSensorScale,
                    acquisitionIdentity = context.acquisitionIdentity, opticalRevision = context.opticalRevision)
                checkAuxiliaryContext(context, raw)
                val psf = synchronized(evidence) { evidence.first { it.frameId == raw.frame.frameId }.stars }
                solved += com.indigo.mobileobservatory.pointing.OpticalStabilitySample(observation, psf,
                    raw.startElapsedMs, raw.endElapsedMs, context.generation, raw.frame.frameId, raw.earliestExposureElapsedMs)
            }
            producer.cancel(); producer.join()
            auxiliaryCollector.compareAndSet(stream, null); stream.close()
            val frames = synchronized(evidence) { evidence.toList() }
            val observation = solved.last().observation
            val bound = com.indigo.mobileobservatory.pointing.OpticalPairStability.motionBound(frames,
                requireNotNull(observation.plateScaleDegPerPixel), solved.first().observation, site, trackingSky)
            val stability = com.indigo.mobileobservatory.pointing.OpticalPairStabilityEvidence(solved, frames, bound, site, trackingSky)
            stability.validate(observation, solved.first().observation)
            auxiliaryMotionMonitor.get()?.let {
                it.configure(stability)
                _auxiliaryOpticalMotion.value = it.state
            }
            com.indigo.mobileobservatory.pointing.AuxiliaryStableReference(observation, stability)
        } }
    }

    /** Capture first, then solve. The callback marks actual main capture/eyepiece confirmation,
     * not the time a potentially lengthy ASTAP job finishes. All intermediate PSFs are kept. */
    suspend fun captureAuxiliaryCalibrationPair(site: ObserverSite, trackingSky: Boolean,
        captureReference: suspend ((com.indigo.mobileobservatory.pointing.ObservationStamp) -> Unit) ->
            com.indigo.mobileobservatory.pointing.OpticalObservation): com.indigo.mobileobservatory.pointing.CalibrationPair =
        withAuxiliaryCapture { context, stream -> coroutineScope {
            val frameEvidence = ArrayList<com.indigo.mobileobservatory.pointing.OpticalFrameStability>()
            suspend fun next(): com.indigo.mobileobservatory.pointing.AuxiliaryRawSample {
                val raw = stream.receive(); checkAuxiliaryContext(context, raw)
                val psf = com.indigo.mobileobservatory.pointing.OpticalPsfSampler.sample(raw.frame, raw.traits)
                val evidence = com.indigo.mobileobservatory.pointing.OpticalFrameStability(raw.frame.frameId,
                    raw.startElapsedMs, raw.endElapsedMs, raw.exposureDurationMs, context.generation,
                    raw.frame.width, raw.frame.height, psf, raw.earliestExposureElapsedMs)
                evidence.validate(); frameEvidence += evidence
                check(frameEvidence.size <= 64) { app.getString(R.string.wfa_retry_stable) }
                return raw
            }
            val referenceStamp = AtomicReference<com.indigo.mobileobservatory.pointing.ObservationStamp?>(null)
            // A delayed first delivery fails validation instead of hiding missing coverage.
            val first = withTimeout(30_000) {
                val raw = stream.receive()
                checkAuxiliaryContext(context, raw)
                val evidence = com.indigo.mobileobservatory.pointing.OpticalFrameStability(raw.frame.frameId,
                    raw.startElapsedMs, raw.endElapsedMs, raw.exposureDurationMs, context.generation,
                    raw.frame.width, raw.frame.height, com.indigo.mobileobservatory.pointing.OpticalPsfSampler.sample(raw.frame, raw.traits), raw.earliestExposureElapsedMs)
                evidence.validate(); frameEvidence += evidence; raw
            }
            val referenceTask = async { captureReference { stamp -> referenceStamp.set(stamp) } }
            lateinit var previous: com.indigo.mobileobservatory.pointing.AuxiliaryRawSample
            var latest = first
            withTimeout(30_000) {
                do {
                    previous = latest; latest = next()
                    // Fail promptly if the reference path failed before producing a time bracket.
                    if (referenceTask.isCompleted && referenceStamp.get() == null) referenceTask.await()
                } while (frameEvidence.size < 3 || referenceStamp.get()?.let {
                        latest.endElapsedMs >= it.elapsedMidpointMs + it.clockUncertaintyMs
                    } != true)
            }
            auxiliaryCollector.compareAndSet(stream, null); stream.close()
            val reference = referenceTask.await()
            check(reference.stamp == referenceStamp.get()) { app.getString(R.string.wfa_camera_changed) }
            val solved = listOf(first, previous, latest).map { raw ->
                currentCoroutineContext().ensureActive(); checkAuxiliaryContext(context, raw)
                val observation = solveReferenceFrame(raw.frame, raw.stamp, context.roi, context.info, context.gain,
                    context.focalLengthMm, context.binning, "secondary", roiSensorScale = context.roiSensorScale,
                    acquisitionIdentity = context.acquisitionIdentity, opticalRevision = context.opticalRevision)
                val psf = frameEvidence.first { it.frameId == raw.frame.frameId }.stars
                com.indigo.mobileobservatory.pointing.OpticalStabilitySample(observation, psf, raw.startElapsedMs,
                    raw.endElapsedMs, context.generation, raw.frame.frameId, raw.earliestExposureElapsedMs)
            }
            checkAuxiliaryContext(context, latest)
            val camera = solved[1].observation
            val bound = com.indigo.mobileobservatory.pointing.OpticalPairStability.motionBound(frameEvidence,
                requireNotNull(camera.plateScaleDegPerPixel), solved.first().observation, site, trackingSky)
            val stability = com.indigo.mobileobservatory.pointing.OpticalPairStabilityEvidence(solved, frameEvidence, bound, site, trackingSky)
            com.indigo.mobileobservatory.pointing.ReferencePairing.pair(camera, reference, site, trackingSky, bound, stability)
        } }

    private fun requirePointingReferenceReady(ownedByThisCapture: Boolean = false, expectedCamera: Camera? = null,
        singleExposure: SolveCaptureSettings? = null, databaseInstalled: Boolean? = null): Camera {
        val camera = cameraManager.activeCamera
        check(expectedCamera == null || camera === expectedCamera) { app.getString(R.string.wfp_configuration_changed) }
        val state = PointingReferenceState(camera?.let {
            PointingReferenceCameraState.of(it).copy(
                exposureUs = singleExposure?.exposureUs ?: it.currentExposureUs,
                canAcquireFreshReference = it is QhyCamera && it.isContinuous16Capture,
                canSwitchToHighBitStill = it is QhyCamera && it.canSwitchToMono16ForCentering,
                roi = if (singleExposure != null && it is QhyCamera && it.supportsHostRoi) it.fullFrameRoi else it.currentRoi
            )
        }, databaseInstalled ?: d50Manager.status().installed,
            recordingBusy = _isRecording.value || recordingWriteSession != null || currentRecordingFile != null,
            liveStackBusy = stacking.live.state.value.phase == LiveStackPhase.RUNNING,
            calibrationBusy = stacking.calibration.state.value.busy,
            referenceBusy = primaryCaptureOwner.get() != null && !ownedByThisCapture,
            snapshotBusy = frameSnapshots.currentState != null,
            settingsBusy = pendingCaptureChanges.get() != 0 || _gainWriteInProgress.value || binningSwitching,
            autoExposureOff = autoExposureController.mode == AutoExposureMode.OFF,
            previewPaused = _previewPaused.value, filterMoving = filterWheelMoving.value,
            rotatorMoving = rotatorConnected.value && rotatorMoving.value)
        if (singleExposure != null && camera != null) {
            check(singleExposure.exposureUs in camera.exposureRange.min..camera.hwExposureMaxUs) {
                app.getString(R.string.polar_exposure_out_of_range, camera.exposureRange.min / 1_000_000f, camera.hwExposureMaxUs / 1_000_000f)
            }
            singleExposure.gain?.let { gain ->
                check(gain in camera.gainCapability.min..camera.gainCapability.max) { app.getString(R.string.solve_gain_invalid) }
            }
        }
        val issue = PointingReferencePreflight.issue(state, singleExposure = singleExposure != null)
        check(issue == null) { app.getString(when (issue) {
            PointingReferenceIssue.CAMERA -> R.string.precision_goto_need_camera
            PointingReferenceIssue.DATABASE -> R.string.precision_goto_need_d50
            PointingReferenceIssue.BUSY -> R.string.wfp_reference_busy
            PointingReferenceIssue.SETTINGS -> R.string.wfp_reference_settings
            PointingReferenceIssue.SCIENCE_MODE -> R.string.wfp_reference_science
            PointingReferenceIssue.AUTO_EXPOSURE -> R.string.wfp_reference_ae
            PointingReferenceIssue.PREVIEW -> R.string.wfp_reference_preview
            PointingReferenceIssue.FILTER -> R.string.wfp_reference_filter
            PointingReferenceIssue.ROTATOR -> R.string.wfp_reference_rotator
            PointingReferenceIssue.OPTICAL_AXIS -> R.string.wfp_reference_axis
            PointingReferenceIssue.EXPOSURE -> R.string.wfp_reference_exposure
            null -> R.string.wfp_reference_busy
        }) }
        return requireNotNull(camera)
    }

    /** Explicit calibration capture: briefly owns an idle camera and brackets a fresh acquisition run.
     * A USB delivery timestamp is not called an exact exposure time; the whole bracket is retained.
     */
    suspend fun capturePointingReference(hintCoordinates: MountCoordinates? = null,
        onCaptured: (com.indigo.mobileobservatory.pointing.ObservationStamp) -> Unit = {}): OpticalObservation =
        capturePrimaryReference(hintCoordinates, onCaptured)

    internal suspend fun captureMainPushReference(expectedId: String): MainPushSnapshot {
        var imageWcs: SolvedImageWcs? = null
        val observation = capturePrimaryReference(null, {}, expectedId) { imageWcs = it }
        return MainPushSnapshot(observation, requireNotNull(imageWcs))
    }

    private suspend fun capturePrimaryReference(hintCoordinates: MountCoordinates?,
        onCaptured: (com.indigo.mobileobservatory.pointing.ObservationStamp) -> Unit,
        pushCameraId: String? = null, onPushWcs: ((SolvedImageWcs) -> Unit)? = null): OpticalObservation {
        val cam = synchronized(recordingLifecycleLock) {
            if (pushCameraId != null) requireMainPushAvailable(pushCameraId)
            val ready = requirePointingReferenceReady()
            check(tryClaimPrimaryCapture(ready)) { app.getString(R.string.wfp_reference_busy) }
            if (pushCameraId != null) mainPushSampling.set(true)
            ready
        }
        try {
            return withContext(Dispatchers.IO) {
                synchronized(recordingLifecycleLock) { requirePointingReferenceReady(ownedByThisCapture = true, expectedCamera = cam) }
                val info = requireNotNull(cam.cameraInfo)
                val referenceGain = cam.currentGain
                val referenceBinning = _binning.value
                val referenceRoiScale = cam.roiSensorScale
                val referenceIdentity = com.indigo.mobileobservatory.camera.CameraReferenceIdentity.of(cam)
                pointingRepository.observeConnectedCamera("primary", referenceIdentity)
                val opticalRevision = pointingRepository.captureRevision("primary")
                val referenceFocalLength = pointingOpticsConfiguration().primaryReferenceFocalLengthMm()
                val capture = captureSettingsMutex.withLock {
                    if (pushCameraId != null) requireMainPushAvailable(pushCameraId)
                    synchronized(recordingLifecycleLock) { requirePointingReferenceReady(ownedByThisCapture = true, expectedCamera = cam) }
                    val startedUtc = System.currentTimeMillis()
                    val started = android.os.SystemClock.elapsedRealtime()
                    val frame = if (cam is QhyCamera && cam.isContinuous16Capture) {
                        withQhySingleExposure(cam) { it.frame }
                    } else {
                        cam.stopCapture()
                        try { startPreview() } catch (t: Throwable) {
                            if (!cam.isCapturing.value && cameraManager.activeCamera === cam) runCatching { startPreview() }
                            throw t
                        }
                        val generation = requireNotNull(cam.scienceCaptureGeneration)
                        val fresh = awaitFrameSnapshot(PointingReferencePreflight.FRAME_TIMEOUT_MS, "pointing_reference")
                            ?: error(app.getString(R.string.precision_goto_no_frame))
                        check(fresh.captureGeneration == generation && cam.scienceCaptureGeneration == generation && cameraManager.activeCamera === cam)
                            { "Camera settings changed during reference capture" }
                        fresh
                    }
                    val ended = android.os.SystemClock.elapsedRealtime()
                    check(kotlin.math.abs((System.currentTimeMillis() - startedUtc) - (ended - started)) <= 250)
                        { "Clock changed during reference capture" }
                    val midpoint = (started + ended) / 2
                    val stamp = com.indigo.mobileobservatory.pointing.ObservationStamp(startedUtc + midpoint - started,
                        midpoint, (cam.currentExposureUs / 1000).toLong(), (ended - started + 1) / 2)
                    Triple(frame, stamp, cam.currentRoi)
                }
                val (frame, stamp, roi) = capture
                onCaptured(stamp)
                solveReferenceFrame(frame, stamp, roi, info, referenceGain,
                    referenceFocalLength, referenceBinning, "primary", hintCoordinates, referenceRoiScale, referenceIdentity, opticalRevision,
                    onPushWcs = onPushWcs).also { if (pushCameraId != null) requireMainPushAvailable(pushCameraId) }
            }
        } finally {
            synchronized(recordingLifecycleLock) {
                if (pushCameraId != null) mainPushSampling.set(false)
                primaryCaptureOwner.set(null)
            }
        }
    }

    private suspend fun solveReferenceFrame(frame: FrameData,
        stamp: com.indigo.mobileobservatory.pointing.ObservationStamp, roi: Roi,
        info: com.indigo.mobileobservatory.camera.CameraInfo, referenceGain: Float,
        focalLengthMm: Float?, binning: Int, opticalPath: String,
        hintCoordinates: MountCoordinates? = null, roiSensorScale: Int = 1,
        acquisitionIdentity: String = info.serialNumber.ifBlank { info.name },
        opticalRevision: com.indigo.mobileobservatory.pointing.PointingRepository.CaptureRevision,
        onPushWcs: ((SolvedImageWcs) -> Unit)? = null): OpticalObservation {
        check(pointingRepository.isCurrent(opticalRevision)) { app.getString(R.string.wfp_configuration_changed) }
        com.indigo.mobileobservatory.pointing.ReferencePixelMapper.sensorCenter(
            info.sensorWidth, info.sensorHeight, roi, roiSensorScale, frame.width, frame.height,
            info.opticalCenterX, info.opticalCenterY)
        val directory = if (onPushWcs != null) app.cacheDir else File(app.filesDir, "pointing/references").also { it.mkdirs() }
        val file = File(directory, "${opticalPath}_${stamp.utcMidpointMs}_${frame.frameId}.fits")
        try {
            fitsWriter.write(file = file, frame = frame, exposureSeconds = stamp.exposureDurationMs / 1000f, gain = referenceGain,
                cameraName = info.name, configuredFormat = frame.pixelFormat, pixelSizeUm = info.pixelSizeUm,
                focalLengthMm = focalLengthMm, binning = binning)
            val hint = FitsSolveHintReader.read(file)
            val solved = astapRunner.solve(file, hint.fovHeightDeg?.takeIf { it > 0 } ?: 0.0,
                mountCoordinates = hintCoordinates, searchRadiusDeg = if (hintCoordinates != null) 5.0 else null)
            val pushImage = if (onPushWcs != null && solved.success) requireNotNull(solved.imageWcs).also(onPushWcs) else null
            return recordSolvedReference(file, stamp, roi, info, frame.width, frame.height,
                opticalPath, roiSensorScale, acquisitionIdentity, opticalRevision, solved, pushImage)
        } finally {
            if (onPushWcs != null) {
                file.delete()
                File(directory, "${file.nameWithoutExtension}.json").delete()
            }
        }
    }

    private fun solvedReference(file: File, stamp: com.indigo.mobileobservatory.pointing.ObservationStamp,
        roi: Roi, info: CameraInfo, width: Int, height: Int, opticalPath: String, roiSensorScale: Int,
        acquisitionIdentity: String, solved: PlateSolveResult, mainPushWcs: SolvedImageWcs?): OpticalObservation {
        val (axisX, axisY) = com.indigo.mobileobservatory.pointing.ReferencePixelMapper.sensorCenter(
            info.sensorWidth, info.sensorHeight, roi, roiSensorScale, width, height,
            info.opticalCenterX, info.opticalCenterY)
        check(solved.success) { solved.message }
        val header = com.indigo.mobileobservatory.astrometry.FitsHeaderReader.read(File(requireNotNull(solved.wcsHeaderPath)))
        val wcs = com.indigo.mobileobservatory.astrometry.OpticalWcs.parse(header)
        val pose = mainPushWcs?.poseAtImagePixel(com.indigo.mobileobservatory.astrometry.ImagePoint(axisX - 1, axisY - 1))
            ?: wcs.pose(axisX, axisY)
        return com.indigo.mobileobservatory.pointing.OpticalObservation(file.nameWithoutExtension,
            if (opticalPath == "primary") com.indigo.mobileobservatory.pointing.OpticalIdentity("telescope", "axis", opticalPath)
            else com.indigo.mobileobservatory.pointing.OpticalIdentity(acquisitionIdentity, "sensor", opticalPath),
            stamp, pose.forward.direction(), pose,
            com.indigo.mobileobservatory.pointing.CameraGeometry(width, height, roi.x, roi.y, roi.width, roi.height,
                wcs.parity, axisX - 1, axisY - 1, "$acquisitionIdentity/sensor-center-frame-v1", roiSensorScale),
            // A conservative operational bound, not a measured plate-fit RMS. Independent
            // validation still measures the installation error before this can be used.
            maxOf(solved.rmsResidualDeg ?: .05, 2 * wcs.scaleDegPerPixel),
            if (opticalPath == "primary") com.indigo.mobileobservatory.pointing.OpticalObservationKind.MAIN_PLATE
            else com.indigo.mobileobservatory.pointing.OpticalObservationKind.AUXILIARY_PLATE,
            acquisitionDeviceId = acquisitionIdentity, plateScaleDegPerPixel = wcs.scaleDegPerPixel)
    }

    private suspend fun recordSolvedReference(file: File, stamp: com.indigo.mobileobservatory.pointing.ObservationStamp,
        roi: Roi, info: CameraInfo, width: Int, height: Int, opticalPath: String, roiSensorScale: Int,
        acquisitionIdentity: String, opticalRevision: com.indigo.mobileobservatory.pointing.PointingRepository.CaptureRevision,
        solved: PlateSolveResult, mainPushWcs: SolvedImageWcs? = null): com.indigo.mobileobservatory.pointing.OpticalObservation {
        check(pointingRepository.isCurrent(opticalRevision)) { app.getString(R.string.wfp_configuration_changed) }
        val observation = solvedReference(file, stamp, roi, info, width, height, opticalPath, roiSensorScale,
            acquisitionIdentity, solved, mainPushWcs)
        val geometry = checkNotNull(observation.geometry)
        File(file.parentFile, "${file.nameWithoutExtension}.json").writeText(org.json.JSONObject().apply {
            put("camera", observation.acquisitionDeviceId); put("utcMidpointMs", stamp.utcMidpointMs)
            put("elapsedMidpointMs", stamp.elapsedMidpointMs); put("timeUncertaintyMs", stamp.clockUncertaintyMs)
            put("axisFitsX", geometry.axisPixelX + 1); put("axisFitsY", geometry.axisPixelY + 1); put("raDeg", observation.direction.raDeg)
            put("roiSensorScale", roiSensorScale)
            put("decDeg", observation.direction.decDeg); put("uncertaintyDeg", observation.uncertaintyDeg)
            put("scaleDegPerPixel", observation.plateScaleDegPerPixel)
            put("uncertaintyBasis", if (solved.rmsResidualDeg == null) "conservative_operational_bound" else "solver_rms_with_pixel_floor")
        }.toString(2))
        currentCoroutineContext().ensureActive()
        val activeCamera = if (opticalPath == "primary") cameraManager.activeCamera else guideCameraManager.activeCamera
        check(activeCamera?.let(CameraReferenceIdentity::of) == acquisitionIdentity) { app.getString(R.string.wfp_configuration_changed) }
        synchronized(recordingLifecycleLock) {
            if (mainPushWcs != null) requireMainPushAvailable(acquisitionIdentity)
            pointingRepository.recordDirectObservation(observation, opticalRevision)
        }
        return observation
    }

    private suspend fun acquireScienceExposure(
        cam: Camera, exposure: Float, gain: Float, roi: Roi, bin: Int, format: PixelFormat
    ): TimedScienceExposure {
        val timeout = com.indigo.mobileobservatory.astrometry.plateSolveFrameWaitMs(exposure)
        val selection = loadCameraCfa(cam)
        return captureTimedScienceExposure(
            camera = cam, exposureUs = exposure, timeoutMs = timeout, elapsedMs = android.os.SystemClock::elapsedRealtime,
            checkCamera = {
                if (cameraManager.activeCamera !== cam || !cam.isOpen.value) throw DeviceUnavailable(app.getString(R.string.polar_capture_no_camera))
                check(cam.currentExposureUs == exposure && cam.currentGain == gain && cam.currentRoi == roi &&
                    cam.currentPixelFormat == format && _binning.value == bin) { app.getString(R.string.polar_capture_settings_changed) }
            },
            snapshot = { frame ->
                val interpreted = CameraCfaLayout.interpret(frame, selection)
                val traits = cameraCfaTraits(cam, selection)
                val processed = softwareBinning.apply(interpreted, traits)
                try { CameraCfaLayout.ownedSnapshot(processed, traits) }
                finally { if (processed.data !== interpreted.data) softwareBinning.release(processed.data) }
            }
        ) ?: error(app.getString(R.string.polar_capture_timeout, timeout / 1000, exposure / 1_000_000f,
            cam.lastCaptureError ?: app.getString(R.string.polar_capture_no_sdk_error)))
    }

    /** The caller holds the settings mutex and owns the camera for this exposure. */
    private suspend fun <T> withQhySingleExposure(cam: QhyCamera, useFrame: suspend (TimedScienceExposure) -> T): T =
        withQhyCaptureStopped(cam) {
            useFrame(acquireScienceExposure(cam, cam.currentExposureUs, cam.currentGain,
                cam.currentRoi, _binning.value, cam.currentPixelFormat))
        }

    private suspend fun <T> withQhyCaptureStopped(cam: QhyCamera, capture: suspend () -> T): T {
        invalidatePreviewRun()
        previewPipeline.stop(clearFrame = false)
        stopExposureTimer()
        scienceProvenance.clear()
        _scienceCaptureReady.value = false
        try {
            withContext(NonCancellable) { cam.stopCapture() }
            check(cam.isCaptureStopped) { app.getString(R.string.polar_capture_stop_failed) }
            currentCoroutineContext().ensureActive()
            return capture()
        } finally {
            withContext(NonCancellable) {
                if (cameraManager.activeCamera === cam && cam.isOpen.value && cam.isCaptureStopped && !_previewPaused.value) {
                    restoreQhyCapturePreview(cam)
                }
            }
        }
    }

    private fun restoreQhyCapturePreview(cam: QhyCamera) {
        try {
            startPreview()
            check(cam.isCapturing.value) { cam.lastCaptureError.orEmpty() }
        } catch (failure: Exception) {
            FileLogger.e(TAG, "Could not restore QHY preview", failure)
            _previewPaused.value = true
            _statusMessage.value = app.getString(R.string.capture_error_detail, failure.message.orEmpty())
        }
    }

    private val pausedQhyForCentering = AtomicReference<QhyCamera?>(null)

    private suspend fun resumeQhyAfterCentering(cam: QhyCamera) = withContext(Dispatchers.IO) {
        captureSettingsMutex.withLock {
            if (cameraManager.activeCamera === cam && cam.isOpen.value && cam.isCaptureStopped && _previewPaused.value) {
                _previewPaused.value = false
                restoreQhyCapturePreview(cam)
            }
        }
    }

    private suspend fun <T> withQhyPreviewOwnership(cam: QhyCamera, capture: suspend () -> T): T = captureSettingsMutex.withLock {
        synchronized(recordingLifecycleLock) {
            check(cameraManager.activeCamera === cam && cam.isOpen.value && cam.isCapturing.value &&
                !_previewPaused.value && !_isRecording.value && recordingWriteSession == null &&
                currentRecordingFile == null && frameSnapshots.currentState == null && pendingCaptureChanges.get() == 0 &&
                !mountModule.precisionGotoProgress.value.isActive && autoExposureController.mode == AutoExposureMode.OFF &&
                tryClaimPrimaryCapture(cam)) {
                app.getString(R.string.polar_exposure_capture_busy)
            }
        }
        try { capture() }
        finally { primaryCaptureOwner.set(null) }
    }

    private suspend fun captureQhyFitsFrame(cam: QhyCamera): DisplayedScienceFrame = withQhyPreviewOwnership(cam) {
        val exposure = cam.currentExposureUs
        val gain = cam.currentGain
        withQhySingleExposure(cam) { capture ->
            DisplayedScienceFrame(capture.frame, capture.snapshot.traits, exposure, gain,
                capture.exposureStartedAt.toEpochMilli() + (exposure / 1000f).toLong())
        }
    }

    private fun currentHfrFilterKey(): String? {
        val wheel = fwController
        if (!wheel.isConnected.value || wheel.isMoving.value) return null
        val slot = wheel.currentPosition.value
        val label = wheel.slotNames.value.getOrNull(slot)?.takeIf { it.isNotBlank() } ?: return null
        return "$slot:$label"
    }

    internal fun sequenceOpticalSignature(includeSampling: Boolean = true): String? {
        val cam = cameraManager.activeCamera?.takeIf { it.isOpen.value } ?: return null
        val wheel = fwController
        if (eafCtrl.isMoving.value || rotatorMoving.value || (wheel.isConnected.value && currentHfrFilterKey() == null)) return null
        // Stable only for this connection and optical configuration. Never persist a serial number.
        val layout = if (includeSampling) cameraCfaLayoutIdentity(cam) else
            "${cam.currentPixelFormat}|${cam.currentReadoutMode}|${(cam as? CameraNativeReadoutModeCapable)?.currentNativeReadoutModeId}"
        val identity = listOf(CameraReferenceIdentity.of(cam), System.identityHashCode(cam),
            layout, _cameraCfa.value, qualityOpticsRevision.get(),
            wheel.isConnected.value, activeFilterWheelDeviceId.value, eafCtrl.connectionId).joinToString("|")
        return java.util.UUID.nameUUIDFromBytes(identity.toByteArray()).toString()
    }

    suspend fun captureSequenceLight(
        exposureSeconds: Double,
        gain: Int,
        offset: Int,
        destDir: File,
        binning: Int = 1,
        imageType: String = "LIGHT"
    ): SessionFrame = withContext(Dispatchers.IO) {
        if (!License.canRecord) throw DeviceUnavailable("trial")
        val cam = cameraManager.activeCamera ?: throw DeviceUnavailable("camera")
        val isVirtualCamera = cam is com.indigo.mobileobservatory.simulation.VirtualCamera
        if ((!cam.recordsLiveViewAsScience && !isVirtualCamera) || cam.currentPixelFormat == PixelFormat.RGB24) {
            throw DeviceUnavailable(app.getString(R.string.dslr_live_view_not_science))
        }
        val exposureUs = (exposureSeconds * 1_000_000.0).toFloat()
        require(exposureUs.isFinite() && exposureUs in cam.exposureRange.min..cam.hwExposureMaxUs) {
            app.getString(R.string.polar_exposure_out_of_range, cam.exposureRange.min / 1_000_000f, cam.hwExposureMaxUs / 1_000_000f)
        }
        val normalizedImageType = imageType.ifBlank { "LIGHT" }.uppercase()
        val commit = currentCoroutineContext()[SavedSequenceExposure]
        captureSettingsMutex.withLock {
            synchronized(recordingLifecycleLock) {
                if (_isRecording.value || recordingWriteSession != null || currentRecordingFile != null ||
                    stacking.live.state.value.phase == LiveStackPhase.RUNNING || frameSnapshots.currentState != null ||
                    pendingCaptureChanges.get() != 0 || autoExposureController.mode != AutoExposureMode.OFF ||
                    !tryClaimPrimaryCapture(cam)
                ) throw DeviceUnavailable(app.getString(R.string.polar_exposure_capture_busy))
            }
            val restart = cam.isCapturing.value
            try {
                if (cameraManager.activeCamera !== cam || !cam.isOpen.value) throw DeviceUnavailable("camera")
                invalidatePreviewRun()
                previewPipeline.stop(clearFrame = false)
                stopExposureTimer()
                withContext(NonCancellable) { cam.stopCapture() }
                currentCoroutineContext().ensureActive()
                check(cam.isCaptureStopped) { app.getString(R.string.polar_capture_stop_failed) }
                invalidateStackSettings(layoutChanged = binning != _binning.value)
                // Only this explicit switch may bridge two distinct sampling signatures.
                // An intervening camera, ROI, focuser or wheel change breaks that chain.
                val priorLayout = if (binningNeedsApply(cam, binning)) {
                    val before = sequenceOpticalSignature()
                    val train = sequenceOpticalSignature(includeSampling = false)
                    applyBinning(cam, binning)
                    before?.takeIf { train != null && train == sequenceOpticalSignature(includeSampling = false) }
                } else null
                cam.longExposureEnabled = exposureUs > ExposureLimits.SHORT_MAX_US
                _longExposureEnabled.value = cam.longExposureEnabled
                exposureWriteMutex.withLock { cam.setExposureTime(exposureUs) }
                _exposureUs.value = cam.currentExposureUs
                check(com.indigo.mobileobservatory.polar.PolarExposure.matchesReadback(exposureUs, cam.currentExposureUs)) {
                    app.getString(R.string.polar_exposure_not_applied, exposureUs / 1_000_000f, cam.currentExposureUs / 1_000_000f)
                }
                if (gain >= 0) gainWriteMutex.withLock { cam.setGain(gain.toFloat()) }
                if (offset >= 0) {
                    val capable = cam as? CameraOffsetCapable ?: throw DeviceUnavailable("offset")
                    capable.setOffset(offset.toFloat())
                }
                syncGainState(cam)
                _offset.value = (cam as? CameraOffsetCapable)?.currentOffset
                val exposure = cam.currentExposureUs
                val actualGain = cam.currentGain
                val bin = _binning.value
                check(bin == binning) { "Binning $binning unavailable" }
                val roi = cam.currentRoi
                val info = cam.cameraInfo
                val subframe = cam.fitsSubframe(roi)
                observeWheel()
                val wheelRevision = wheelMotionRevision.get()
                val filterName = currentFilterName()
                val filterKey = currentHfrFilterKey()
                val opticalKey = sequenceOpticalSignature()?.takeIf { cameraManager.activeCamera === cam }
                val priorScan = recordedField
                val captured = acquireScienceExposure(cam, exposure, actualGain, roi, bin, cam.currentPixelFormat)
                val frame = captured.frame
                val stamp = DateTimeFormatter.ofPattern("HHmmss").format(LocalDateTime.now())
                val stem = com.indigo.mobileobservatory.sequence.sequenceFileStem(
                    "$stamp-${normalizedImageType.lowercase()}-${filterName.orEmpty()}"
                )
                val verified = captured.snapshot.verifiedSamples
                val signature = opticalKey?.takeIf {
                    verified && cameraManager.activeCamera === cam && it == sequenceOpticalSignature() && cam.currentRoi == roi &&
                        filterKey == currentHfrFilterKey() && wheelRevision == wheelMotionRevision.get()
                }
                val sample = FrameAcquisition(
                    camera = info?.name, bin = bin, gain = actualGain.toDouble().takeIf { it.isFinite() },
                    roiX = roi.x, roiY = roi.y, width = frame.width, height = frame.height,
                    pixelFormat = frame.pixelFormat.name, softwareBin = softwareBinning.factor, simulated = isVirtualCamera,
                    focusScan = priorScan?.takeIf { it === recordedField && it.matches(signature, filterKey) }?.id,
                    cropped = subframe != null
                )
                if (verified && !isVirtualCamera && normalizedImageType == "LIGHT") {
                    commit?.startMeasurement(captured.snapshot)
                }
                val output = com.indigo.mobileobservatory.sequence.writeSequenceFits(destDir, stem) { temp ->
                    fitsWriter.write(file = temp, frame = frame, exposureSeconds = exposure / 1_000_000f,
                        gain = actualGain, gainKind = cam.gainCapability.kind, gainLabel = cam.gainCapability.label,
                        gainUnit = cam.gainCapability.unit, gainDbEquivalent = cam.gainDbEquivalent(actualGain),
                        cameraName = info?.name, filterName = filterName, configuredFormat = frame.pixelFormat,
                        pixelSizeUm = info?.pixelSizeUm, binning = bin,
                        imageType = if (isVirtualCamera) "SIMULATION" else normalizedImageType,
                        verifiedSamples = verified, subframe = subframe,
                        focalLengthMm = prefs.getFloat("plate_focal_length_mm", 0f).takeIf { it > 0f },
                        exposureStartedAt = captured.exposureStartedAt)
                }
                commit?.bindMeasurement(output)
                SessionFrame(
                    name = output.name, filter = filterName, exposureSeconds = exposure / 1_000_000.0,
                    hfr = null, capturedAtMillis = captured.exposureStartedAt.toEpochMilli(),
                    measurement = if (verified) "unmeasured" else "unsupported",
                    opticalSignature = signature, filterKnown = signature != null &&
                        (!fwController.isConnected.value || filterName == currentFilterName() && !filterName.isNullOrBlank()),
                    imageType = normalizedImageType, acquisition = sample, hfrFilterKey = filterKey,
                    hfrLayoutBeforeBinChange = priorLayout
                ).also { commit?.saved = it }
            } finally {
                try {
                    if (restart && cam.isCaptureStopped && !_previewPaused.value && cameraManager.activeCamera === cam) startPreview()
                } finally { primaryCaptureOwner.set(null) }
            }
        }
    }

    private val _autofocusProgress = MutableStateFlow(AutofocusProgress())
    internal val autofocusProgress: StateFlow<AutofocusProgress> =
        remoteMirror.override(_autofocusProgress.asStateFlow()) { remoteAutofocusProgress(it) }
    private val activeAutofocus = AtomicReference<AutofocusMotion?>()

    private inline fun requireAutofocusDevice(condition: Boolean, lazyMessage: () -> String) {
        if (!condition) throw DeviceUnavailable(lazyMessage())
    }

    internal fun autofocusSettings(): AutofocusSettings = AutofocusSettings(
        exposureSeconds = prefs.getFloat("autofocus_exposure_s", 2f).toDouble(),
        stepSize = prefs.getInt("autofocus_step_size", 50),
        offsetSteps = prefs.getInt("autofocus_offset_steps", 4),
        framesPerPosition = prefs.getInt("autofocus_frames_per_point", 1)
    ).takeIf { it.valid } ?: AutofocusSettings()

    @Volatile private var recordedField: FocusScanLink? = null

    internal fun currentFocusLink(): FocusScanLink? = recordedField?.takeIf {
        it.matches(sequenceOpticalSignature(), currentHfrFilterKey())
    }

    internal val focusFieldHistory by lazy { FocusFieldHistory { File(app.filesDir, "focus-field") } }

    internal fun startStandaloneAutofocus(
        settings: AutofocusSettings,
        recordField: Boolean = !remoteActive() && focusFieldHistory.recording,
        grant: RemoteFocuserGrant? = null
    ) {
        if (!settings.valid) return
        if (grant != null && (remoteActive() || !grant())) return
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StartAutofocus(
                exposureSeconds = settings.exposureSeconds,
                stepSize = settings.stepSize,
                offsetSteps = settings.offsetSteps,
                framesPerPosition = settings.framesPerPosition,
                recordField = recordField
            ))
            return
        }
        if (autofocusProgress.value.running) return
        val stopSignal = _mountStopSignal.value
        prefs.edit().putFloat("autofocus_exposure_s", settings.exposureSeconds.toFloat())
            .putInt("autofocus_step_size", settings.stepSize).putInt("autofocus_offset_steps", settings.offsetSteps)
            .putInt("autofocus_frames_per_point", settings.framesPerPosition).apply()
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var survey: FocusFieldSurvey? = null
            try {
                val result = captureAutofocusSweep(settings, stopSignal, grant = grant,
                    onField = if (recordField) { scan -> survey = scan } else null)
                survey?.completed = true
                recordedField = survey?.link()
                _autofocusProgress.value = result.copy(detail = _autofocusProgress.value.detail)
            } catch (cancel: CancellationException) {
                survey?.interruption = "cancelled"
                _autofocusProgress.update { it.copy(phase = AutofocusPhase.STOPPED) }
                throw cancel
            } catch (failure: Exception) {
                survey?.interruption = if (failure is DeviceUnavailable) "disconnected" else "failed"
                FileLogger.e(TAG, "Autofocus failed", failure)
                _autofocusProgress.update { it.copy(phase = AutofocusPhase.FAILED,
                    issue = (failure as? AutofocusFailure)?.issue, detail = it.detail ?: failure.message) }
            } finally {
                // A report cannot retain a hardware lease, delay STOP or change the AF result.
                survey?.let { scan ->
                    viewModelScope.launch(Dispatchers.IO) {
                        try { focusFieldHistory.publish(scan) }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (e: Exception) { FileLogger.e(TAG, "Could not save focus field report", e) }
                    }
                }
            }
        }
    }

    internal fun stopStandaloneAutofocus() {
        if (remoteActive()) {
            remoteSubmit(RemoteCommand.StopAutofocus)
            return
        }
        stopLocalAutofocus()
    }

    private fun stopLocalAutofocus() {
        val connection = eafCtrl.connectionId
        if (!cancelAutofocusSweep() && connection != null) eafCtrl.halt(connection)
    }

    private fun cancelAutofocusSweep(): Boolean {
        val motion = activeAutofocus.get() ?: return false
        _autofocusProgress.update { if (it.running) it.copy(phase = AutofocusPhase.STOPPING) else it }
        motion.cancel()
        return true
    }

    internal fun sequenceStartBlockedByAutofocus(): Boolean {
        if (centeringReserved) {
            _statusMessage.value = app.getString(R.string.field_mount_equipment_busy)
            return true
        }
        if (!autofocusProgress.value.running) return false
        _statusMessage.value = app.getString(R.string.autofocus_stop_before_sequence)
        return true
    }

    private suspend fun captureAutofocusSweep(
        settings: AutofocusSettings,
        stopSignal: Long,
        allowDuringSequence: Boolean = false,
        grant: RemoteFocuserGrant? = null,
        onField: ((FocusFieldSurvey) -> Unit)? = null
    ): AutofocusProgress = coroutineScope {
        // Publish the cancellable owner before dispatching to IO, also for sequence sweeps.
        val motion = AutofocusMotion(eafCtrl, coroutineContext.job, grant) { _mountStopSignal.value != stopSignal }
        requireAutofocusDevice(activeAutofocus.compareAndSet(null, motion)) { app.getString(R.string.autofocus_capture_busy) }
        try {
            _autofocusProgress.value = AutofocusProgress(AutofocusPhase.BASELINE)
            withContext(Dispatchers.IO) {
                captureAutofocusWithDevice(settings, motion, allowDuringSequence, onField)
            }
        } catch (failure: Exception) {
            // A fit failure may still be unwinding a NonCancellable return when STOP wins.
            if (motion.interrupted && failure !is CancellationException) throw CancellationException("Autofocus stopped")
            throw failure
        } finally {
            activeAutofocus.compareAndSet(motion, null)
        }
    }

    private suspend fun captureAutofocusWithDevice(
        settings: AutofocusSettings,
        motion: AutofocusMotion,
        allowDuringSequence: Boolean,
        onField: ((FocusFieldSurvey) -> Unit)?
    ): AutofocusProgress = captureSettingsMutex.withLock {
        if (motion.interrupted) throw CancellationException("Autofocus stopped")
        // The capture mutex can outlive the sequence dispatch check. Never apply a
        // decision from an earlier focuser connection to the replacement device.
        currentCoroutineContext()[SequenceTriggerTarget]?.hfrDecision?.let { decision ->
            if (decision.dispatchSignature != sequenceOpticalSignature() ||
                decision.filterName != currentHfrFilterKey()) throw SequenceInstructionSkipped()
        }
        val cam = cameraManager.activeCamera ?: throw DeviceUnavailable(app.getString(R.string.autofocus_connect_camera))
        val deviceId = activeFocuserDeviceId.value
        val info = eafInfo.value ?: throw DeviceUnavailable(app.getString(R.string.autofocus_focuser_busy))
        requireAutofocusDevice(motion.sameFocuser && eafConnected.value && deviceId != null && !eafMoving.value) {
            app.getString(R.string.autofocus_focuser_busy)
        }
        requireAutofocusDevice(
            cam.isOpen.value &&
                (cam.recordsLiveViewAsScience || cam is com.indigo.mobileobservatory.simulation.VirtualCamera) &&
                !cam.currentPixelFormat.isRgb
        ) {
            app.getString(R.string.autofocus_raw_required)
        }
        val scope = currentCoroutineContext()
        val exposureUs = (settings.exposureSeconds * 1_000_000.0).toFloat()
        requireAutofocusDevice(exposureUs in cam.exposureRange.min..cam.hwExposureMaxUs) {
            app.getString(R.string.polar_exposure_out_of_range, cam.exposureRange.min / 1_000_000f, cam.hwExposureMaxUs / 1_000_000f)
        }
        synchronized(recordingLifecycleLock) {
            requireAutofocusDevice(!_isRecording.value && recordingWriteSession == null && currentRecordingFile == null &&
                stacking.live.state.value.phase != LiveStackPhase.RUNNING && frameSnapshots.currentState == null &&
                pendingCaptureChanges.get() == 0 && autoExposureController.mode == AutoExposureMode.OFF &&
                !mountModule.precisionGotoProgress.value.isActive &&
                (allowDuringSequence || !SequenceFeature.ENABLED || !sequenceRuntime.running()) &&
                tryClaimPrimaryCapture(cam)) { app.getString(R.string.autofocus_capture_busy) }
        }
        val origin = eafPosition.value
        val limits = info.minPosition..info.maxPosition
        val oldExposure = cam.currentExposureUs
        val oldLongExposure = cam.longExposureEnabled
        val restorePreview = cam.isCapturing.value && !_previewPaused.value
        val filter = filterWheelPosition.value
        val filterDevice = activeFilterWheelDeviceId.value
        val filterConnected = filterWheelConnected.value
        val meter = AutofocusMeter()
        fun sameFocuser() = motion.sameFocuser && eafConnected.value && activeFocuserDeviceId.value == deviceId
        fun sameCamera() = cameraManager.activeCamera === cam && cam.isOpen.value
        fun interrupted() = motion.interrupted || !scope.isActive
        fun sameSetup() = sameCamera() && sameFocuser() && info == eafInfo.value &&
            !filterWheelMoving.value && filterWheelPosition.value == filter &&
            activeFilterWheelDeviceId.value == filterDevice && filterWheelConnected.value == filterConnected
        fun checkOptics() {
            if (interrupted()) throw CancellationException("Autofocus stopped")
            requireAutofocusDevice(sameCamera()) { app.getString(R.string.autofocus_connect_camera) }
            requireAutofocusDevice(sameFocuser() && info == eafInfo.value) { app.getString(R.string.autofocus_focuser_busy) }
            requireAutofocusDevice(sameSetup()) {
                app.getString(R.string.autofocus_filter_changed)
            }
        }
        suspend fun move(position: Int) {
            requireAutofocusDevice(sameFocuser() && position in limits) { app.getString(R.string.autofocus_focuser_busy) }
            if (!eafMoving.value && eafPosition.value == position) return
            checkOptics()
            motion.moveTo(position, ::sameSetup)
            awaitStandaloneFocuser(sameDevice = ::sameSetup) {
                interrupted() || (!eafMoving.value && eafPosition.value == position)
            }
            checkOptics()
        }
        try {
            invalidatePreviewRun()
            previewPipeline.stop(clearFrame = false)
            stopExposureTimer()
            scienceProvenance.clear()
            _scienceCaptureReady.value = false
            withContext(NonCancellable) { cam.stopCapture() }
            requireAutofocusDevice(cam.isCaptureStopped) { app.getString(R.string.polar_capture_stop_failed) }
            checkOptics()
            requireAutofocusDevice(cameraManager.activeCamera === cam && cam.isOpen.value) { app.getString(R.string.autofocus_connect_camera) }
            cam.longExposureEnabled = oldLongExposure || exposureUs > ExposureLimits.SHORT_MAX_US
            exposureWriteMutex.withLock {
                checkOptics()
                cam.setExposureTime(exposureUs)
            }
            val exposure = cam.currentExposureUs
            requireAutofocusDevice(com.indigo.mobileobservatory.polar.PolarExposure.matchesReadback(exposureUs, exposure)) {
                app.getString(R.string.polar_exposure_not_applied, exposureUs / 1_000_000f, exposure / 1_000_000f)
            }
            val gain = cam.currentGain
            val roi = cam.currentRoi
            val bin = _binning.value
            val format = cam.currentPixelFormat
            // Only revoke the prior scan's link to new exposures. The active
            // survey, including partial samples on cancellation, is published
            // independently in startAutofocus's finally block.
            recordedField = null
            val optics = if (onField != null) sequenceOpticalSignature() else null
            val wheelRevision = wheelMotionRevision.get()
            val field = onField?.let { callback ->
                val signature = optics?.let {
                    reviewId(it, deviceId, motion.connectionId, info.direction, info.backlashDirection, info.backlashSteps,
                        filterDevice, filter, currentFilterName(), roi.toString(), bin, format.name,
                        gain, exposure, softwareBinning.factor)
                }
                FocusFieldSurvey(signature, currentFilterName(), settings.framesPerPosition,
                    cam is com.indigo.mobileobservatory.simulation.VirtualCamera,
                    FocusFieldSurvey.coverage(cam, softwareBinning.factor),
                    opticalKey = optics, filterKey = currentHfrFilterKey()).also(callback)
            }
            runAutofocusSweep(origin, limits, settings,
                move = { position ->
                    checkOptics()
                    field?.moved(eafPosition.value, position)
                    move(position)
                },
                measureFrame = {
                    checkOptics()
                    val observing = field?.takeIf { it.sampling }
                    val position = observing?.let { eafPosition.value.takeUnless { eafMoving.value } }
                    val captured = acquireScienceExposure(cam, exposure, gain, roi, bin, format)
                    checkOptics()
                    val measured = meter.measure(captured.snapshot, scope::ensureActive)
                    if (observing != null) {
                        val actual = eafPosition.value
                        observing.sample(captured.snapshot, actual, position == actual && !eafMoving.value,
                            optics != null && cameraManager.activeCamera === cam &&
                                wheelMotionRevision.get() == wheelRevision && optics == sequenceOpticalSignature())
                        checkOptics()
                    }
                    measured
                },
                publish = { progress ->
                    field?.sampling = progress.phase == AutofocusPhase.SWEEP
                    _autofocusProgress.update { if (it.phase == AutofocusPhase.STOPPING) it else progress }
                })
        } catch (failure: Exception) {
            if (motion.moved) withContext(NonCancellable) {
                motion.halt()
                if (!sameFocuser()) return@withContext
                try {
                    awaitStandaloneFocuser(sameDevice = ::sameFocuser) { !eafMoving.value }
                    if (!interrupted() && failure !is CancellationException && sameSetup()) {
                        _autofocusProgress.update { if (it.phase == AutofocusPhase.STOPPING) it else it.copy(phase = AutofocusPhase.RETURNING) }
                        // A stop during the return must interrupt the move as well.
                        if (interrupted() || !sameSetup()) return@withContext
                        motion.moveTo(origin, ::sameSetup)
                        awaitStandaloneFocuser(sameDevice = ::sameFocuser) {
                            interrupted() || !sameSetup() || (!eafMoving.value && eafPosition.value == origin)
                        }
                        if (interrupted() || !sameSetup()) {
                            if (!sameFocuser()) return@withContext
                            motion.halt()
                            awaitStandaloneFocuser(sameDevice = ::sameFocuser) { !eafMoving.value }
                        } else {
                            _autofocusProgress.update { it.copy(positionRestored = true) }
                        }
                    }
                } catch (restoreFailure: Exception) {
                    motion.halt(retry = true)
                    _autofocusProgress.update { it.copy(detail = app.getString(R.string.autofocus_return_failed)) }
                    FileLogger.e(TAG, "Could not stop or return focuser", restoreFailure)
                }
            }
            throw failure
        } finally {
            try {
                withContext(NonCancellable) {
                    if (cameraManager.activeCamera === cam && cam.isOpen.value) {
                        check(cam.isCaptureStopped) { app.getString(R.string.polar_capture_stop_failed) }
                        cam.longExposureEnabled = oldLongExposure
                        if (cam.currentExposureUs != oldExposure) exposureWriteMutex.withLock { cam.setExposureTime(oldExposure) }
                        _exposureUs.value = cam.currentExposureUs
                        _longExposureEnabled.value = oldLongExposure
                        refreshExposureUiLimits()
                        if (restorePreview) {
                            startPreview()
                            check(cam.isCapturing.value) { cam.lastCaptureError ?: app.getString(R.string.autofocus_preview_failed) }
                        }
                    }
                }
            } catch (restoreFailure: Exception) {
                FileLogger.e(TAG, "Could not restore camera after autofocus", restoreFailure)
                _autofocusProgress.update {
                    it.copy(detail = listOfNotNull(it.detail, app.getString(R.string.autofocus_preview_failed)).joinToString("\n"))
                }
            } finally {
                meter.release()
                primaryCaptureOwner.compareAndSet(cam, null)
            }
        }
    }

    private suspend fun awaitStandaloneFocuser(sameDevice: () -> Boolean, reached: () -> Boolean) {
        val done = withTimeoutOrNull(30_000) {
            while (sameDevice() && !eafCommandFailed.value && !reached()) delay(100)
            sameDevice() && !eafCommandFailed.value && reached()
        }
        requireAutofocusDevice(done == true) { app.getString(R.string.autofocus_focuser_busy) }
    }

    suspend fun moveFocuserAndWait(position: Int) {
        if (autofocusProgress.value.running) throw DeviceUnavailable(app.getString(R.string.autofocus_capture_busy))
        val signal = _mountStopSignal.value
        sequenceFocusMove.run(position, initializedSequenceRuntime()?.control,
            mountStopped = { _mountStopSignal.value != signal },
            available = { !remoteActive() && !autofocusProgress.value.running })
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun runSequenceAutofocus(destDir: File): AutofocusRun {
        val stopSignal = _mountStopSignal.value
        // Also cover a STOP between optical dispatch and registration of the sweep.
        initializedSequenceRuntime()?.control?.checkpoint()
        if (!eafConnected.value) throw DeviceUnavailable("focuser")
        val settings = autofocusSettings()
        val parentContext = currentCoroutineContext()
        return try {
            val result = captureAutofocusSweep(settings, stopSignal, allowDuringSequence = true)
            _autofocusProgress.value = result.copy(detail = _autofocusProgress.value.detail)
            val target = result.target ?: eafPosition.value
            val hfr = result.validation?.hfr
                ?: result.fit?.let { it.valueAt(it.bestPosition) }
                ?: result.samples.minOfOrNull { it.measurement.hfr }
                ?: throw AutofocusFailure(AutofocusIssue.VALIDATION)
            AutofocusRun(
                atMillis = System.currentTimeMillis(),
                temperatureC = connectedCameraTemperatureC(),
                filter = currentFilterName(),
                position = target,
                hfr = hfr,
                curve = result.samples
                    .sortedBy { it.position }
                    .map { it.position to it.measurement.hfr }
            )
        } catch (cancel: CancellationException) {
            _autofocusProgress.update { it.copy(phase = AutofocusPhase.STOPPED) }
            throw sequenceAutofocusInterruption(cancel, parentContext.isActive, _mountStopSignal.value != stopSignal) {
                app.getString(R.string.autofocus_stopped)
            }
        } catch (failure: Exception) {
            FileLogger.e(TAG, "Sequence autofocus failed", failure)
            _autofocusProgress.update {
                it.copy(
                    phase = AutofocusPhase.FAILED,
                    issue = (failure as? AutofocusFailure)?.issue,
                    detail = it.detail ?: failure.message
                )
            }
            throw failure
        }
    }

    val horizonRepository: com.indigo.mobileobservatory.horizon.HorizonProfileRepository by lazy {
        com.indigo.mobileobservatory.horizon.HorizonProfileRepository.shared(app)
    }

    private fun sequenceTargetTopocentric(
        coordinates: Pair<Double, Double>?,
        instant: Instant = Instant.now()
    ): com.indigo.mobileobservatory.astro.TopocentricCoordinates? {
        val site = mountSite.value ?: return null
        val target = coordinates ?: return null
        return CoordinateTransform.j2000ToTopocentric(
            coordinates = EquatorialCoordinates(target.first * 15.0, target.second),
            instant = instant,
            site = ObserverSite(site.latitudeDeg, site.longitudeDeg),
            refraction = null
        )
    }

    private fun sequenceTargetAltitude(coordinates: Pair<Double, Double>?, instant: Instant = Instant.now()): Double? =
        sequenceTargetTopocentric(coordinates, instant)?.altitudeDeg

    private fun sequenceMinutesToMeridian(coordinates: Pair<Double, Double>?): Double? {
        val site = mountSite.value ?: return null
        val target = coordinates ?: sequenceRuntime.observingTarget()
        val lst = SkyWatcherEquatorialMath.localSiderealHours(site.longitudeDeg, Instant.now())
        val hourAngle = SkyWatcherEquatorialMath.hourAngleHours(lst, target.first)
        return -hourAngle * 60.0
    }

    private fun captureFits(onComplete: ((CaptureAttempt) -> Unit)? = null) {
        if (!License.canRecord) {
            _statusMessage.value = app.getString(R.string.trial_capture_disabled)
            onComplete?.invoke(CaptureAttempt(false, "FITS", "iris.capture.disabled"))
            return
        }
        val cam = cameraManager.activeCamera ?: run {
            onComplete?.invoke(CaptureAttempt(false, "FITS", "iris.capture.not_connected"))
            return
        }
        val filterName = currentFilterName()
        val selection = _captureSelection.value // Snapshot both labels before awaiting a frame.
        val target = selection.fileLabel
        val still = cam as? CameraStillCaptureCapable
        if (still != null && still.stillCaptureSupported) {
            if (!synchronized(guideOperationLock) { !centeringReserved && dslrStillBusy.compareAndSet(false, true) }) {
                _statusMessage.value = "正在拍摄并生成 FITS，请稍候…"
                onComplete?.invoke(CaptureAttempt(false, "FITS", "iris.capture.busy"))
                return
            }
            val expLabel = ImageUtils.formatExposure(cam.currentExposureUs)
            _statusMessage.value = "正在曝光 ($expLabel) 并从相机内存生成 FITS…"
            viewModelScope.launch(Dispatchers.IO) {
                var stagedRaster: File? = null
                try {
                    val capturesRoot = getApplication<Application>().getExternalFilesDir("captures")
                    val rawDir = File(capturesRoot, "RAW").apply { mkdirs() }
                    val fitsDir = File(capturesRoot, "FITS").apply { mkdirs() }
                    val ts = winJuposTimestamp()
                    val info = cam.cameraInfo
                    val cameraShort = (info?.sensorName ?: info?.name)?.replace(" ", "")?.take(20) ?: "Camera"
                    val filterPart = if (filterName != null) "-$filterName" else ""
                    val stem = "$ts-$target$filterPart-$cameraShort"
                    val dslrFormat = when {
                        DslrStillFormat.JPEG_PLUS_RAW in still.supportedStillFormats -> DslrStillFormat.JPEG_PLUS_RAW
                        DslrStillFormat.RAW in still.supportedStillFormats -> DslrStillFormat.RAW
                        else -> DslrStillFormat.JPEG
                    }
                    val shotStartedAt = Instant.now()
                    val result = captureStillWithProgress(still, dslrFormat, rawDir)

                    var archivedRaw: File? = null
                    result.rawFile?.takeIf { it.isFile }?.let { raw ->
                        val ext = raw.extension.lowercase().ifBlank { "nef" }
                        val rawName = "$stem.$ext"
                        val rawDest = File(rawDir, rawName)
                        if (raw.canonicalPath != rawDest.canonicalPath) {
                            raw.copyTo(rawDest, overwrite = true)
                            raw.delete()
                        }
                        saveRawFileToSharedStorage(rawDest, rawName)
                        archivedRaw = rawDest
                        FileLogger.i(TAG, "Archived DSLR RAW companion: $rawName (${rawDest.length()} bytes)")
                    }

                    val rasterSource = result.jpegFile?.takeIf { it.isFile }?.also { stagedRaster = it }
                        ?: archivedRaw?.let { rawFile ->
                            val embedded = com.indigo.mobileobservatory.camera.dslr.PtpJpeg.extract(rawFile.readBytes())
                                ?: error("Camera RAW file did not contain decodable preview image data")
                            File(rawDir, ".stage-$stem.jpg").also { tmp ->
                                tmp.writeBytes(embedded)
                                stagedRaster = tmp
                            }
                        }
                        ?: error("Camera did not return image data for FITS conversion")

                    val fitsFile = File(fitsDir, "$stem.fits")
                    val focalLengthMm = prefs.getFloat("plate_focal_length_mm", 0f).takeIf { it > 0f }
                    StillFitsMetadata.writeRasterAsStandardFits(
                        rasterSourceFile = rasterSource,
                        destFitsFile = fitsFile,
                        rawExifSource = archivedRaw,
                        context = CaptureFitsContext(
                            requestedExposureSec = result.exposureUs / 1_000_000.0,
                            requestedIso = result.iso,
                            bulbMode = result.bulb,
                            cameraName = info?.name,
                            filterName = filterName,
                            targetName = target,
                            imageType = selection.imageType,
                            focalLengthMm = focalLengthMm?.toDouble(),
                            pixelSizeUm = info?.pixelSizeUm?.toDouble(),
                            binning = 1,
                            exposureStartedAt = shotStartedAt,
                            companionRawFileName = archivedRaw?.name,
                            sourceFormat = if (archivedRaw != null) "RAW+FITS" else "FITS"
                        )
                    )
                    FileLogger.i(TAG, "Saved DSLR FITS still: ${fitsFile.name} (${fitsFile.length()} bytes)")
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = ""
                        showCaptureNotice(app.getString(R.string.saved_file, fitsFile.name))
                    }
                    onComplete?.invoke(CaptureAttempt(true, "FITS"))
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    Log.e(TAG, "captureFits RAW still failed", e)
                    FileLogger.e(TAG, "captureFits RAW still failed: ${e.message}", e)
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = app.getString(R.string.capture_error_detail, e.message.orEmpty())
                    }
                    onComplete?.invoke(CaptureAttempt(false, "FITS", "iris.capture.failed"))
                } finally {
                    stagedRaster?.takeIf { it.exists() }?.delete()
                    dslrStillBusy.set(false)
                }
            }
            return
        }
        if (!cam.recordsLiveViewAsScience || cam.currentPixelFormat == PixelFormat.RGB24) {
            _statusMessage.value = app.getString(R.string.dslr_live_view_not_science)
            onComplete?.invoke(CaptureAttempt(false, "FITS", "iris.capture.unsupported_format"))
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val captureBin = _binning.value
                val captureRoi = cam.currentRoi
                val subframe = cam.fitsSubframe(captureRoi)
                val gainCapability = cam.gainCapability
                val cameraInfo = cam.cameraInfo
                val linkedScan = currentFocusLink()
                val filterRevision = wheelMotionRevision.get()
                val save: suspend (DisplayedScienceFrame) -> Unit = { displayed ->
                    val frame = displayed.frame
                    val dir = File(
                        getApplication<Application>().getExternalFilesDir("captures"),
                        "FITS"
                    )
                    dir.mkdirs()
                    val ts = winJuposTimestamp()
                    val info = cameraInfo
                    val cameraShort = (info?.sensorName ?: info?.name)?.replace(" ", "")?.take(20) ?: "Camera"
                    val filterPart = if (filterName != null) "-$filterName" else ""
                    val file = File(dir, "$ts-$target$filterPart-$cameraShort.fits")
                    val focalLengthMm = prefs.getFloat("plate_focal_length_mm", 0f).takeIf { it > 0f }
                    fitsWriter.write(
                        file = file,
                        frame = frame,
                        exposureSeconds = displayed.exposureUs / 1_000_000f,
                        gain = displayed.gain,
                        gainKind = gainCapability.kind,
                        gainLabel = gainCapability.label,
                        gainUnit = gainCapability.unit,
                        gainDbEquivalent = cam.gainDbEquivalent(displayed.gain),
                        cameraName = info?.name,
                        filterName = filterName,
                        configuredFormat = frame.pixelFormat,
                        pixelSizeUm = info?.pixelSizeUm,
                        focalLengthMm = focalLengthMm,
                        binning = captureBin,
                        subframe = subframe?.takeIf { cameraManager.activeCamera === cam && cam.currentRoi == captureRoi },
                        imageType = selection.imageType,
                        verifiedSamples = CameraCfaLayout.verifiedSamples(frame, displayed.traits),
                        exposureStartedAt = java.time.Instant.ofEpochMilli(displayed.arrivalMs)
                            .minusMillis((displayed.exposureUs / 1000f).toLong())
                    )
                    if (linkedScan != null && cameraManager.activeCamera === cam &&
                        filterRevision == wheelMotionRevision.get() && linkedScan === currentFocusLink()) {
                        focusFieldHistory.attach(file, linkedScan.id)
                    }
                    withContext(Dispatchers.Main) {
                        showCaptureNotice(app.getString(R.string.saved_file, file.name))
                    }
                }
                if (cam is QhyCamera && cam.isContinuous16Capture) {
                    save(captureQhyFitsFrame(cam))
                } else awaitDisplayedScienceFrame(owner = "photo_fits", write = save)
                onComplete?.invoke(CaptureAttempt(true, "FITS"))
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                Log.e(TAG, "captureFits failed", e)
                withContext(Dispatchers.Main) {
                    _statusMessage.value = app.getString(R.string.capture_error_detail, e.message.orEmpty())
                }
                onComplete?.invoke(CaptureAttempt(false, "FITS", "iris.capture.failed"))
            }
        }
    }

    private fun captureJpg(onComplete: ((CaptureAttempt) -> Unit)? = null) {
        if (!License.canRecord) {
            _statusMessage.value = app.getString(R.string.trial_capture_disabled)
            onComplete?.invoke(CaptureAttempt(false, "JPG", "iris.capture.disabled"))
            return
        }
        val cam = cameraManager.activeCamera ?: run {
            onComplete?.invoke(CaptureAttempt(false, "JPG", "iris.capture.not_connected"))
            return
        }
        val filterName = currentFilterName()
        val selection = _captureSelection.value
        val target = selection.fileLabel // Snapshot the capture task before awaiting a frame.
        val still = cam as? CameraStillCaptureCapable
        if (still != null && still.stillCaptureSupported) {
            if (!synchronized(guideOperationLock) { !centeringReserved && dslrStillBusy.compareAndSet(false, true) }) {
                _statusMessage.value = "正在拍摄并从相机下载 JPG，请稍候…"
                onComplete?.invoke(CaptureAttempt(false, "JPG", "iris.capture.busy"))
                return
            }
            val expLabel = ImageUtils.formatExposure(cam.currentExposureUs)
            _statusMessage.value = "正在曝光 ($expLabel) 并从相机内存读取 JPG，请稍候…"
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val dir = File(
                        getApplication<Application>().getExternalFilesDir("captures"),
                        "JPG"
                    )
                    dir.mkdirs()
                    val ts = winJuposTimestamp()
                    val info = cam.cameraInfo
                    val cameraShort = (info?.sensorName ?: info?.name)?.replace(" ", "")?.take(20) ?: "Camera"
                    val filterPart = if (filterName != null) "-$filterName" else ""
                    val fileName = "$ts-$target$filterPart-$cameraShort.jpg"
                    val dest = File(dir, fileName)
                    val shotStartedAt = Instant.now()
                    val result = captureStillWithProgress(still, DslrStillFormat.JPEG, dir)

                    val jpeg = result.jpegFile ?: error("Camera did not return a JPEG")
                    if (jpeg.canonicalPath != dest.canonicalPath) {
                        jpeg.copyTo(dest, overwrite = true)
                        if (jpeg.exists() && jpeg.canonicalPath != dest.canonicalPath) {
                            jpeg.delete()
                        }
                    }
                    val focalLengthMm = prefs.getFloat("plate_focal_length_mm", 0f).takeIf { it > 0f }
                    runCatching {
                        StillFitsMetadata.writeCompanionFitsHeaderForStill(
                            imageFile = dest,
                            context = CaptureFitsContext(
                                requestedExposureSec = result.exposureUs / 1_000_000.0,
                                requestedIso = result.iso,
                                bulbMode = result.bulb,
                                cameraName = info?.name,
                                filterName = filterName,
                                targetName = target,
                                imageType = selection.imageType,
                                focalLengthMm = focalLengthMm?.toDouble(),
                                pixelSizeUm = info?.pixelSizeUm?.toDouble(),
                                binning = 1,
                                exposureStartedAt = shotStartedAt,
                                sourceFormat = "JPEG"
                            )
                        )
                    }.onFailure { err ->
                        FileLogger.w(TAG, "Failed to write companion FITS header for $fileName: ${err.message}")
                    }
                    saveJpegFileToGallery(dest, fileName)
                    FileLogger.i(TAG, "Saved DSLR JPEG still + FITS header: $fileName (${dest.length()} bytes)")
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = ""
                        showCaptureNotice(app.getString(R.string.saved_file, fileName))
                    }
                    onComplete?.invoke(CaptureAttempt(true, "JPG"))
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    Log.e(TAG, "captureJpg still failed", e)
                    FileLogger.e(TAG, "captureJpg still failed: ${e.message}", e)
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = app.getString(R.string.capture_error_detail, e.message.orEmpty())
                    }
                    onComplete?.invoke(CaptureAttempt(false, "JPG", "iris.capture.failed"))
                } finally {
                    dslrStillBusy.set(false)
                }
            }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Save the picture on screen, rendered with the live display recipe.
                awaitDisplayedScienceFrame(owner = "photo_jpg") { displayed ->
                    val frame = displayed.frame
                    val dir = File(
                        getApplication<Application>().getExternalFilesDir("captures"),
                        "JPG"
                    )
                    dir.mkdirs()
                    val ts = winJuposTimestamp()
                    val info = cam.cameraInfo
                    val cameraShort = (info?.sensorName ?: info?.name)?.replace(" ", "")?.take(20) ?: "Camera"
                    val filterPart = if (filterName != null) "-$filterName" else ""
                    val fileName = "$ts-$target$filterPart-$cameraShort.jpg"
                    val file = File(dir, fileName)

                    // Render the still with the live display recipe so the file matches
                    // the picture on screen: same white balance, stretch and LP700 mapping.
                    captureFrameProcessor.inheritDisplayStateFrom(frameProcessor)
                    captureFrameProcessor.writeFullResolutionJpeg(file, frame, displayed.traits)
                    val gainCap = cam.gainCapability
                    val focalLengthMm = prefs.getFloat("plate_focal_length_mm", 0f).takeIf { it > 0f }
                    runCatching {
                        StillFitsMetadata.writeCompanionFitsHeaderForStill(
                            imageFile = file,
                            context = CaptureFitsContext(
                                requestedExposureSec = displayed.exposureUs / 1_000_000.0,
                                requestedIso = if (gainCap.kind == GainControlKind.ISO) displayed.gain.toInt() else null,
                                requestedGain = if (gainCap.kind != GainControlKind.ISO) displayed.gain.toDouble() else null,
                                gainDb = cam.gainDbEquivalent(displayed.gain)?.toDouble(),
                                cameraName = info?.name,
                                filterName = filterName,
                                targetName = target,
                                imageType = selection.imageType,
                                focalLengthMm = focalLengthMm?.toDouble(),
                                pixelSizeUm = info?.pixelSizeUm?.toDouble(),
                                binning = _binning.value,
                                exposureStartedAt = Instant.ofEpochMilli(displayed.arrivalMs)
                                    .minusMillis((displayed.exposureUs / 1000f).toLong()),
                                sourceFormat = "JPEG"
                            )
                        )
                    }.onFailure { err ->
                        FileLogger.w(TAG, "Failed to write companion FITS header for $fileName: ${err.message}")
                    }
                    FileLogger.i(TAG, "Saved JPG ${frame.width}x${frame.height}: $fileName")
                    saveJpegFileToGallery(file, fileName)

                    withContext(Dispatchers.Main) {
                        showCaptureNotice(app.getString(R.string.saved_file, fileName))
                    }
                    onComplete?.invoke(CaptureAttempt(true, "JPG"))
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                FileLogger.e(TAG, "captureJpg failed", e)
                withContext(Dispatchers.Main) {
                    _statusMessage.value = app.getString(R.string.capture_error_detail, e.message.orEmpty())
                }
                onComplete?.invoke(CaptureAttempt(false, "JPG", "iris.capture.failed"))
            }
        }
    }

    private fun saveJpegFileToGallery(jpegFile: File, fileName: String) {
        val app = getApplication<Application>()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MobileObservatory")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = app.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    app.contentResolver.openOutputStream(uri)?.use { os ->
                        jpegFile.inputStream().use { it.copyTo(os) }
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    app.contentResolver.update(uri, values, null, null)
                    Log.i(TAG, "JPG saved to gallery: $uri")
                }
            } else {
                val picturesDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "MobileObservatory"
                )
                picturesDir.mkdirs()
                val galleryFile = File(picturesDir, fileName)
                jpegFile.copyTo(galleryFile, overwrite = true)
                MediaScannerConnection.scanFile(
                    app, arrayOf(galleryFile.absolutePath), arrayOf("image/jpeg")
                ) { path, uri -> Log.i(TAG, "JPG scanned: $path -> $uri") }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to save JPG to gallery: ${e.message}")
        }
    }

    private fun saveRawFileToSharedStorage(rawFile: File, fileName: String) {
        val app = getApplication<Application>()
        val mime = when (rawFile.extension.lowercase()) {
            "nef", "nrw" -> "image/x-nikon-nef"
            "cr2", "cr3" -> "image/x-canon-cr2"
            "arw" -> "image/x-sony-arw"
            "dng" -> "image/x-adobe-dng"
            "pef" -> "image/x-pentax-pef"
            "orf" -> "image/x-olympus-orf"
            "raf" -> "image/x-fuji-raf"
            else -> "application/octet-stream"
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/MobileObservatory")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    app.contentResolver.openOutputStream(uri)?.use { os ->
                        rawFile.inputStream().use { it.copyTo(os) }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    app.contentResolver.update(uri, values, null, null)
                    Log.i(TAG, "RAW saved to downloads: $uri")
                }
            } else {
                val downloadsDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "MobileObservatory"
                )
                downloadsDir.mkdirs()
                val destFile = File(downloadsDir, fileName)
                rawFile.copyTo(destFile, overwrite = true)
                MediaScannerConnection.scanFile(
                    app, arrayOf(destFile.absolutePath), arrayOf(mime)
                ) { path, uri -> Log.i(TAG, "RAW scanned: $path -> $uri") }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to mirror RAW file to shared storage: ${e.message}")
        }
    }

    private data class StillIntegrationWindow(val durationMs: Long, val startedAtMonotonicMs: Long)
    @Volatile private var stillIntegrationWindow: StillIntegrationWindow? = null
    private var stillExposureTimerJob: kotlinx.coroutines.Job? = null

    private suspend fun captureStillWithProgress(
        still: CameraStillCaptureCapable,
        format: DslrStillFormat,
        outputDir: File
    ): DslrStillResult {
        stillIntegrationWindow = null
        stillExposureTimerJob?.cancel()
        stillExposureTimerJob = viewModelScope.launch {
            try {
                while (true) {
                    val window = stillIntegrationWindow
                    if (window != null && window.durationMs >= 500L) {
                        val nowMono = System.nanoTime() / 1_000_000L
                        val elapsed = (nowMono - window.startedAtMonotonicMs).coerceAtLeast(0L).toFloat()
                        val total = window.durationMs.toFloat()
                        val remaining = (total - elapsed).coerceAtLeast(0f)
                        _exposureProgressFraction.value = (elapsed / total).coerceIn(0f, 1f)
                        _exposureCountdown.value = remaining / 1000f
                    } else {
                        _exposureProgressFraction.value = 0f
                        _exposureCountdown.value = 0f
                    }
                    kotlinx.coroutines.delay(50)
                }
            } catch (_: kotlinx.coroutines.CancellationException) { }
        }
        return try {
            still.captureStill(format, outputDir) { phase ->
                when (phase) {
                    is DslrExposurePhase.Integrating -> {
                        stillIntegrationWindow = StillIntegrationWindow(phase.durationMs, phase.startedAtMonotonicMs)
                    }
                    DslrExposurePhase.ReadingOut -> {
                        stillIntegrationWindow = null
                        _exposureProgressFraction.value = 0f
                        _exposureCountdown.value = 0f
                    }
                }
            }
        } finally {
            stillIntegrationWindow = null
            stillExposureTimerJob?.cancel()
            stillExposureTimerJob = null
            _exposureProgressFraction.value = 0f
            _exposureCountdown.value = 0f
        }
    }

    private fun fulfillFrameSnapshot(cameraFrame: FrameData, processed: FrameData, traits: PixelTraits?, runEpoch: Long) {
        frameSnapshots.fulfill(accept = { previewEpoch.isCurrent(runEpoch) && !_previewPaused.value }) { owner ->
            val frame = if (owner == "photo_jpg" || owner == "solar_roi" || owner == "solar_center") cameraFrame else processed
            CameraCfaLayout.ownedSnapshot(frame, traits)
        }
    }

    /**
     * Keeps one private copy of the science frame behind the current preview. A save
     * takes its own copy out under the same lock, so a file never mixes two frames.
     * Copying a full sensor frame for every preview frame would cost more than the
     * preview itself, so the copy rate follows a bandwidth budget. A long exposure
     * delivers one frame per exposure and is always copied in full.
     */
    private fun retainDisplayedScienceFrame(frame: FrameData, traits: PixelTraits?, exposureUs: Float,
                                            gain: Float, runEpoch: Long, softwareBin: Int, onDisk: Boolean, qhy: QhyCamera?) {
        if (frame.previewOnly) return
        val bytes = frame.width.toLong() * frame.height * frame.bytesPerPixel
        if (bytes <= 0 || bytes > frame.data.size || (!onDisk && bytes > MAX_DISPLAYED_FRAME_BYTES)) return
        val now = System.currentTimeMillis()
        val intervalMs = (bytes * 1000L / DISPLAYED_FRAME_COPY_BYTES_PER_SECOND)
            .coerceIn(MIN_DISPLAYED_FRAME_COPY_INTERVAL_MS, 1_000L)
        if (now - displayedFrameCopyAtMs < intervalMs) return
        try {
            synchronized(displayedFrameLock) {
                if (!previewEpoch.isCurrent(runEpoch)) return
                displayedFrameCopyAtMs = now
                if (onDisk) {
                    val cacheStartNs = System.nanoTime()
                    try {
                        val file = displayedFrameFile ?: openDisplayedFrameFile().also { displayedFrameFile = it }
                        displayedFrameValid = false
                        displayedFrameBuffer = null
                        file.seek(0)
                        file.write(frame.data, 0, bytes.toInt())
                        file.setLength(bytes)
                    } finally {
                        qhy?.recordFrameCacheIo(System.nanoTime() - cacheStartNs)
                    }
                } else {
                    displayedFrameFile?.close()
                    displayedFrameFile = null
                    val buffer = displayedFrameBuffer
                        ?.takeIf { it.size >= bytes }
                        ?: ByteArray(bytes.toInt()).also { displayedFrameBuffer = it }
                    frame.data.copyInto(buffer, 0, 0, bytes.toInt())
                }
                // The buffer now holds this frame together with the metadata of the
                // same frame. A save that starts after this point sees a consistent
                // image and matching exposure.
                displayedFrameWidth = frame.width
                displayedFrameHeight = frame.height
                displayedFrameFormat = frame.pixelFormat
                displayedFrameId = frame.frameId
                displayedFrameTimestamp = frame.timestamp
                displayedFrameTraits = traits
                displayedFrameExposureUs = exposureUs
                displayedFrameGain = gain
                displayedFrameSoftwareBin = softwareBin
                displayedFrameArrivalMs = System.currentTimeMillis()
                displayedFrameValid = true
            }
        } catch (failure: IOException) {
            FileLogger.w(TAG, "Could not cache current exposure: ${failure.message}")
        } catch (_: OutOfMemoryError) {
            // A still is a convenience; failing to keep the copy only disables it.
        }
    }

    private fun openDisplayedFrameFile(): RandomAccessFile {
        val path = File.createTempFile("current-exposure-", ".raw", app.cacheDir)
        try {
            val file = RandomAccessFile(path, "rw")
            // Android keeps the allocation alive through this descriptor after unlink.
            if (path.delete()) return file
            file.close()
            throw IOException("Could not unlink exposure cache")
        } finally {
            if (path.exists()) path.delete()
        }
    }

    private fun camExposureUs(): Float = cameraManager.activeCamera?.currentExposureUs ?: _exposureUs.value
    private fun camGain(): Float = cameraManager.activeCamera?.currentGain ?: _gain.value

    private fun clearDisplayedScienceFrame() {
        synchronized(displayedFrameLock) {
            displayedFrameValid = false
            displayedFrameBuffer = null
            runCatching { displayedFrameFile?.close() }
            displayedFrameFile = null
            displayedFrameCopyAtMs = 0
        }
    }

    private fun cancelPendingFrameSnapshot(reason: String) {
        val cancelled = frameSnapshots.cancel(reason) ?: return
        FileLogger.i("CaptureSnapshot", "Cancelled reason=$reason owner=${cancelled.owner} phase=${cancelled.phase}")
    }

    private suspend fun awaitFrameSnapshot(timeoutMs: Long = 45_000L, owner: String): FrameData? =
        awaitFrameSnapshotWithTraits(timeoutMs, owner)?.frame

    /**
     * Waits for the science frame behind the visible preview. A still is written from
     * that frame, so the saved image matches what the user was looking at. When no
     * frame has been retained yet, one is awaited and retained.
     *
     * The request is registered with the snapshot queue for the whole write, even
     * when a retained frame is already available. A pending still must stay visible
     * to the other capture paths, which use that queue to refuse a conflicting
     * request.
     */
    private suspend fun awaitDisplayedScienceFrame(
        owner: String,
        write: suspend (DisplayedScienceFrame) -> Unit
    ) {
        // A long exposure delivers its frame only after the shutter closed, so the
        // wait must cover the exposure length.
        val exposureUs = camExposureUs()
        val timeoutMs = (exposureUs / 1000f).toLong().coerceAtLeast(0L) + 45_000L
        var retained: DisplayedScienceFrame? = null
        frameSnapshots.hold(owner, timeoutMs, {
            check(!_cameraCfaApplying.value) { app.getString(R.string.camera_cfa_busy_settings) }
            check(!_previewPaused.value) { app.getString(R.string.capture_snapshot_paused) }
            check(cameraManager.activeCamera?.isCapturing?.value == true) { app.getString(R.string.polar_capture_interrupted) }
            FileLogger.i("CaptureSnapshot", "Waiting owner=$owner timeoutMs=$timeoutMs exposureUs=${_exposureUs.value}")
        }, {
            // The request is now visible to the borrower. Close the race with requestCapture().
            check(!centeringReserved) { app.getString(R.string.field_mount_equipment_busy) }
            retained = copyDisplayedFrame(applySoftwareBin = owner != "photo_jpg")
            retained != null
        }) { snapshot ->
            val displayed = if (snapshot != null) {
                DisplayedScienceFrame(snapshot.frame, snapshot.traits, camExposureUs(), camGain(),
                    System.currentTimeMillis())
            } else {
                retained
            } ?: return@hold
            write(displayed)
        }
    }

    /**
     * Takes a private copy of the retained frame under the same lock the preview
     * thread uses, so the bytes and the metadata always belong to the same frame.
     */
    private fun copyDisplayedFrame(applySoftwareBin: Boolean): DisplayedScienceFrame? {
        return synchronized(displayedFrameLock) {
            val format = displayedFrameFormat ?: return@synchronized null
            val bytes = displayedFrameWidth.toLong() * displayedFrameHeight * format.bytesPerPixel
            if (!displayedFrameValid || bytes <= 0 || bytes > Int.MAX_VALUE) return@synchronized null
            val canonical = try {
                val disk = displayedFrameFile
                val buffer = displayedFrameBuffer ?: disk?.let {
                    ByteArray(bytes.toInt()).also { data ->
                        it.seek(0)
                        it.readFully(data)
                    }
                } ?: return@synchronized null
                val raw = FrameData(buffer, displayedFrameWidth, displayedFrameHeight, format,
                    displayedFrameId, displayedFrameTimestamp)
                val binned = if (applySoftwareBin)
                    softwareBinning.apply(raw, displayedFrameTraits, bin = displayedFrameSoftwareBin) else raw
                try {
                    if (disk != null && binned === raw) CameraCfaLayout.canonicalOwned(raw, displayedFrameTraits)
                    else CameraCfaLayout.ownedSnapshot(binned, displayedFrameTraits)
                }
                finally { if (binned !== raw) softwareBinning.release(binned.data) }
            } catch (failure: IOException) {
                throw IOException("Could not read current exposure", failure)
            } catch (oom: OutOfMemoryError) {
                if (displayedFrameFile != null) throw oom
                return@synchronized null
            }
            DisplayedScienceFrame(
                frame = canonical.frame,
                traits = canonical.traits,
                exposureUs = displayedFrameExposureUs,
                gain = displayedFrameGain,
                arrivalMs = displayedFrameArrivalMs)
        }
    }

    /** A save notice is shown once and then removed on its own. */
    private fun showCaptureNotice(message: String) {
        _captureNotice.value = message
        captureNoticeJob?.cancel()
        captureNoticeJob = viewModelScope.launch {
            delay(CAPTURE_NOTICE_MS)
            _captureNotice.value = ""
        }
    }

    private suspend fun awaitFrameSnapshotWithTraits(timeoutMs: Long = 45_000L, owner: String): CameraCfaLayout.Snapshot? =
        frameSnapshots.await(owner, timeoutMs) {
            check(!_cameraCfaApplying.value) { app.getString(R.string.camera_cfa_busy_settings) }
            check(!_previewPaused.value) { app.getString(R.string.capture_snapshot_paused) }
            check(cameraManager.activeCamera?.isCapturing?.value == true) { app.getString(R.string.polar_capture_interrupted) }
            FileLogger.i("CaptureSnapshot", "Waiting owner=$owner timeoutMs=$timeoutMs exposureUs=${_exposureUs.value}")
        }

    private fun rejectPolarCapture(reason: String, messageId: Int): Nothing {
        FileLogger.w("PolarCapture", "Preflight blocked reason=$reason snapshot=${frameSnapshots.currentState} " +
            "captureOwned=${primaryCaptureOwner.get() != null} pendingSettings=${pendingCaptureChanges.get()} " +
            "previewPaused=${_previewPaused.value} capturing=${cameraManager.activeCamera?.isCapturing?.value}")
        error(app.getString(messageId))
    }

    private fun updateFps() {
        frameCount++
        val now = System.nanoTime()
        val elapsed = (now - fpsTimestamp) / 1_000_000_000.0
        if (elapsed >= 1.0) {
            _fps.value = (frameCount / elapsed).toFloat()
            frameCount = 0
            fpsTimestamp = now
        }
    }

    private fun startExposureTimer() {
        exposureTimerJob?.cancel()
        lastFrameArrivalMs = System.currentTimeMillis()
        exposureTimerJob = viewModelScope.launch {
            try {
                while (true) {
                    val activeCam = cameraManager.activeCamera
                    if (activeCam != null) updateSoftwareStackingProgress(activeCam)
                    if (activeCam != null && !activeCam.recordsLiveViewAsScience) {
                        // DSLR/mirrorless Live View is a framing stream; still exposure countdown is
                        // driven strictly by captureStillWithProgress() while the physical shutter is open.
                        if (stillIntegrationWindow == null) {
                            _exposureProgressFraction.value = 0f
                            _exposureCountdown.value = 0f
                        }
                        kotlinx.coroutines.delay(100)
                        continue
                    }
                    val expUs = _exposureUs.value

                    val expMs = expUs / 1000f
                    if (expMs >= 1000f) {
                        val elapsed = System.currentTimeMillis() - lastFrameArrivalMs
                        val remaining = (expMs - elapsed).coerceAtLeast(0f)
                        val fraction = (elapsed / expMs).coerceIn(0f, 1f)
                        _exposureProgressFraction.value = fraction
                        _exposureCountdown.value = remaining / 1000f
                    } else {
                        _exposureProgressFraction.value = 0f
                        _exposureCountdown.value = 0f
                    }
                    kotlinx.coroutines.delay(100)
                }
            } catch (_: kotlinx.coroutines.CancellationException) { }
        }
    }

    private fun stopExposureTimer() {
        exposureTimerJob?.cancel()
        exposureTimerJob = null
        _exposureProgressFraction.value = 0f
        _exposureCountdown.value = 0f
        _longExposureProgress.value = ""
    }

    internal fun onFrameArrived() {
        lastFrameArrivalMs = System.currentTimeMillis()
    }
}
