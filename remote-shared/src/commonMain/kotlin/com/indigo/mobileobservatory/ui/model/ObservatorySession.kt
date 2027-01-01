package com.indigo.mobileobservatory.ui.model

import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.camera.CaptureSelection
import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.sequence.AutofocusRun
import com.indigo.mobileobservatory.ui.components.RecordLimit

enum class ObservatorySessionPhase {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

/** HOST is the local app. CONTROL and VIEW are sessions attached to a host. */
enum class ObservatoryRole {
    HOST,
    CONTROL,
    VIEW
}

data class ObservatoryControlUi(
    val role: ObservatoryRole = ObservatoryRole.HOST,
    val isController: Boolean = true,
    val heldByOther: Boolean = false,
    val busy: Boolean = false,
    val expiresAt: String? = null,
    val canClaim: Boolean = false,
    val canTakeover: Boolean = false,
    val canRelease: Boolean = false,
    val reason: String? = null
)

data class ObservatoryCapabilities(
    val camera: Boolean = true,
    val cameraEnvironment: Boolean = true,
    val mount: Boolean = true,
    val guide: Boolean = true,
    val guideControl: Boolean = true,
    val guideSettings: Boolean = true,
    val planTasks: Boolean = true,
    val sequence: Boolean = true,
    val sequenceTargetAdd: Boolean = true,
    val liveStack: Boolean = true,
    val plateSolve: Boolean = true,
    val polarSolve: Boolean = true,
    val polarAxis: Boolean = false,
    val polarWorkflow: Boolean = false,
    val solarScan: Boolean = true,
    val solarRoi: Boolean = true,
    val virtualObservation: Boolean = true,
    val accessories: Boolean = true,
    val filesRead: Boolean = true,
    val filesWrite: Boolean = true,
    val filesImport: Boolean = true,
    val filesDownload: Boolean = false,
    val filesTrash: Boolean = true,
    val imageEdit: Boolean = true,
    val postStack: Boolean = true,
    val starMap: Boolean = true,
    val targetLibrary: Boolean = true
)

data class ObservatoryFeedbackUi(
    val id: Long = 0L,
    val ok: Boolean,
    val message: String
)

data class ObservatoryRoiUi(
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val minWidth: Int = 8,
    val minHeight: Int = 8,
    val widthStep: Int = 8,
    val heightStep: Int = 8,
    val offsetXStep: Int = 1,
    val offsetYStep: Int = 1
)

data class ObservatoryRecordingUi(
    val active: Boolean = false,
    val finalizing: Boolean = false,
    val format: String = "SER",
    val limit: RecordLimit = RecordLimit(com.indigo.mobileobservatory.ui.components.RecordLimitType.NONE, 0),
    val frameCount: Int = 0,
    val durationMs: Long = 0L,
    val bytes: Long = 0L
)

data class ObservatoryCameraEnvironmentUi(
    val heaterSupported: Boolean = false,
    val heaterLevel: Int = 0,
    val heaterMaxLevel: Int = 0,
    val fanSupported: Boolean = false,
    val fanLevel: Int = 0,
    val fanMaxLevel: Int = 0
) {
    val heaterAvailable: Boolean get() = heaterSupported && heaterMaxLevel > 0
    val fanAvailable: Boolean get() = fanSupported && fanMaxLevel > 0
    val available: Boolean get() = heaterAvailable || fanAvailable
}

data class ObservatoryCameraUi(
    val planet: com.indigo.mobileobservatory.planet.PlanetPanelState? = null,
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val error: String? = null,
    val state: String = "Disconnected",
    val name: String? = null,
    val serialNumber: String? = null,
    val sensorName: String? = null,
    val sensorWidth: Int = 0,
    val sensorHeight: Int = 0,
    val detectedBitDepth: Int = 0,
    val bayer: Boolean = false,
    val canSetTarget: Boolean = false,
    val binningUsesHardware: Boolean = false,
    val binningUsesSdk: Boolean = false,
    val binningUsesSoftware: Boolean = false,
    val simulated: Boolean = false,
    val exposureUs: Float = 0f,
    val exposureMinUs: Float = 100f,
    val exposureMaxUs: Float = 1_000_000f,
    val gain: Float = 0f,
    val gainCapability: GainCapability? = null,
    val gainBusy: Boolean = false,
    val offset: Float? = null,
    val offsetLabel: String = "Offset",
    val offsetMin: Float? = null,
    val offsetMax: Float? = null,
    val offsetStep: Float = 1f,
    val binning: Int = 1,
    val supportsBinning: Boolean = true,
    val pixelFormat: String = "MONO8",
    val supportedPixelFormats: List<String> = emptyList(),
    val readoutMode: String = "NORMAL",
    val supportedReadoutModes: List<String> = emptyList(),
    val usbBandwidth: Int? = null,
    val usbBandwidthRange: IntRange? = null,
    val imagingWidth: Int = 0,
    val imagingHeight: Int = 0,
    val roi: ObservatoryRoiUi = ObservatoryRoiUi(),
    val supportsRoi: Boolean = false,
    val roiApplying: Boolean = false,
    val previewPaused: Boolean = false,
    val fps: Float = 0f,
    val autoStretch: Boolean = true,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val rotationDegrees: Int = 0,
    val lp750Enabled: Boolean = false,
    val longExposureEnabled: Boolean = false,
    val longExposureProgress: String = "",
    val exposureCountdown: Float = 0f,
    val exposureProgress: Float = 0f,
    val autoExposureMode: String = "OFF",
    val awbMode: String = "OFF",
    val cfa: String = "AUTO",
    val coolingSupported: Boolean = false,
    val coolerOn: Boolean = false,
    val targetTempTenths: Int = 0,
    val targetTempMinTenths: Int? = null,
    val targetTempMaxTenths: Int? = null,
    val sensorTempC: Double? = null,
    val coolingPowerPct: Double = 0.0,
    val rampStatus: String = "",
    val captureSelection: CaptureSelection = CaptureSelection(),
    val captureFormat: String = "FITS",
    val supportedCaptureFormats: List<String> = listOf("FITS", "JPG"),
    val recordFormat: String = "SER",
    val supportedRecordFormats: List<String> = listOf("SER", "PSER", "MP4", "FITS"),
    val recording: ObservatoryRecordingUi = ObservatoryRecordingUi(),
    val environment: ObservatoryCameraEnvironmentUi = ObservatoryCameraEnvironmentUi()
)

data class ObservatoryMountUsbDevice(val deviceId: Int, val label: String)
data class ObservatoryMountBluetoothDevice(val address: String, val label: String)

/** Private connection settings. Never keep these on a viewing or revoked session. */
data class ObservatoryMountSetupUi(
    val transport: String,
    val protocol: String,
    val host: String,
    val port: String,
    val synScanHost: String,
    val synScanPort: String,
    val skyWatcherMode: String,
    val usbDevices: List<ObservatoryMountUsbDevice>,
    val usbDeviceId: Int?,
    val baudRate: String,
    val bluetoothDevices: List<ObservatoryMountBluetoothDevice>,
    val bluetoothAddress: String,
    val showSetupPanel: Boolean,
    val canScan: Boolean,
    val scanUsbOnOpen: Boolean = false,
    val stageEndpointEdits: Boolean = false,
    val bluetoothPermissionDenied: Boolean = false,
    val bluetoothNeedsSettings: Boolean = false
)

/** Text edits are explicit on asynchronous transports; never commit on blur or disposal. */
data class MountEndpointEdit(
    val transport: String,
    val host: String? = null,
    val port: String? = null,
    val baudRate: String? = null
)

enum class MountControlRestriction { VIEW, WAITING, OCCUPIED, RECONNECTING }

data class ObservatoryMountUi(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val error: String? = null,
    val state: String = "Disconnected",
    val moving: Boolean = false,
    val motion: String = "idle",
    val motionLabel: String = "",
    val trackingEnabled: Boolean? = null,
    val trackingRate: String? = null,
    val slewRate: String = "RATE_MAX",
    val busy: Boolean = false,
    val raHours: Double? = null,
    val decDegrees: Double? = null,
    val siteLatitudeDeg: Double? = null,
    val siteLongitudeDeg: Double? = null,
    val timeEpochMillis: Long? = null,
    val canGoto: Boolean = false,
    val canManualMove: Boolean = false,
    val canStop: Boolean = false,
    val canHome: Boolean = false,
    val canSync: Boolean = false,
    val manualDirection: String? = null,
    val auxiliary: AuxiliaryPointingUi? = null,
    val auxiliaryProgress: AuxiliaryProgressUi? = null,
    val precisionGotoPhase: String? = null,
    val precisionGotoMessage: String? = null,
    val precisionGotoActive: Boolean = false,
    val authorized: Boolean = false,
    val controlRestriction: MountControlRestriction = MountControlRestriction.VIEW,
    val sessionId: Long? = null,
    val controlEpoch: Long = 0L,
    val setup: ObservatoryMountSetupUi? = null,
    val readOnly: Boolean? = null,
    val connectionMessage: String = "",
    val detectedInfo: String = "",
    val moveStatus: String = "",
    val canConnect: Boolean = false,
    val canSetSlewRate: Boolean = false,
    val canTrack: Boolean = false,
    val canSetHome: Boolean = false,
    val canReadCoordinates: Boolean = false,
    val canReadSite: Boolean = false,
    val canWriteSite: Boolean = false,
    val siteUsesLocalConfiguration: Boolean = false,
    val canUsePhoneSite: Boolean = false,
    val canReadTime: Boolean = false,
    val canWriteTime: Boolean = false,
    val showMotionStop: Boolean? = null,
    val shellShowsMotionStop: Boolean = false,
    val canSetMainCenterSettings: Boolean = true
) {
    val manualMotion: Boolean get() = motion.equals("manual", ignoreCase = true)
    val automaticMotion: Boolean get() = precisionGotoActive || (moving && !manualMotion)
    private val idle: Boolean get() = !busy && !moving && !precisionGotoActive && manualDirection == null
    val canConfigure: Boolean get() = authorized && canConnect && setup != null && readOnly != null &&
        !connected && !connecting && idle
    val canDisconnect: Boolean get() = authorized && canConnect && connected && idle
    val canCancelConnection: Boolean get() = authorized && canConnect && connecting && setup?.transport == "BLUETOOTH"
    // Switching to read-only must remain available during motion; the mount stops owned motion on downgrade.
    val canToggleReadOnly: Boolean get() = authorized && canConnect && readOnly != null &&
        (readOnly == false || (!connecting && idle))
    val canRead: Boolean get() = authorized && connected && !busy
    val canWrite: Boolean get() = authorized && connected && readOnly == false
    val canStopMotion: Boolean get() = authorized && canStop &&
        (connected || moving || precisionGotoActive || manualDirection != null)
    // A manual press itself changes busy/moving. Neither is a reason to abandon the owned hold.
    val canHoldManualMove: Boolean get() = canWrite && canManualMove && !automaticMotion
    val canStartManualMove: Boolean get() = canHoldManualMove && idle
    val canChangeMotion: Boolean get() = canWrite && idle
    val selectedTrackingRate: String? get() = when (trackingEnabled) {
        null -> null
        false -> "OFF"
        true -> trackingRate?.takeUnless { it == "OFF" }
    }
    val canSetSite: Boolean get() = authorized && connected && readOnly != null &&
        (siteUsesLocalConfiguration || (canWrite && canWriteSite))
    val canSubmitSite: Boolean get() = canSetSite && idle
    val canUseSiteTime: Boolean get() = authorized && connected &&
        (canReadSite || canSetSite || canReadTime || (canWrite && canWriteTime))
}

data class ObservatoryGuideUi(
    val details: com.indigo.mobileobservatory.guide.GuideDetails = com.indigo.mobileobservatory.guide.GuideDetails(),
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val error: String? = null,
    val running: Boolean = false,
    val calibrating: Boolean = false,
    val locked: Boolean = false,
    val exposing: Boolean = false,
    val exposureRequested: Boolean = false,
    val autoStarting: Boolean = false,
    val status: String = "",
    val exposureUs: Float = 0f,
    val exposureMinUs: Float = 50_000f,
    val exposureMaxUs: Float = 5_000_000f,
    val gain: Float = 0f,
    val gainCapability: GainCapability? = null,
    val gainBusy: Boolean = false,
    val pixelFormat: String = "MONO8",
    val supportedPixelFormats: List<String> = emptyList(),
    val readoutMode: String = "NORMAL",
    val supportedReadoutModes: List<String> = emptyList(),
    val multiStarEnabled: Boolean = false,
    val hasPrimaryStar: Boolean = false,
    val starCount: Int = 0,
    val raRmsPx: Double = 0.0,
    val decRmsPx: Double = 0.0,
    val totalRmsPx: Double = 0.0,
    val algorithm: String = "HYSTERESIS",
    val decAlgorithm: String = "HYSTERESIS",
    val calibrationState: String = "NONE",
    val calibrationSteps: Int = 10,
    val calibrationDistancePx: Double = 25.0,
    val calibrationPulseMs: Int = 1000,
    val raAggressiveness: Double = 0.8,
    val decAggressiveness: Double = 0.8,
    val minMovePx: Double = 0.2,
    val decMinMovePx: Double = 0.2,
    val reverseRa: Boolean = false,
    val reverseDec: Boolean = false
)

data class ObservatoryAutofocusMeasurementUi(
    val hfr: Double = 0.0,
    val uncertainty: Double = 0.0,
    val stars: Int = 0
)

data class ObservatoryAutofocusSampleUi(
    val position: Int = 0,
    val hfr: Double = 0.0,
    val uncertainty: Double = 0.0,
    val stars: Int = 0
)

data class ObservatoryAutofocusFitUi(
    val center: Double = 0.0,
    val scale: Double = 0.0,
    val a: Double = 0.0,
    val b: Double = 0.0,
    val c: Double = 0.0,
    val model: String = "hyperbolic",
    val rSquared: Double? = null,
    val rejectedPositions: List<Int> = emptyList()
)

/**
 * Current Host autofocus progress. This is nullable on the sequence session:
 * older Hosts and viewer projections omit the field instead of implying a run
 * or a successful result.
 */
data class ObservatoryAutofocusProgressUi(
    val phase: String,
    val samples: List<ObservatoryAutofocusSampleUi> = emptyList(),
    val baseline: ObservatoryAutofocusMeasurementUi? = null,
    val fit: ObservatoryAutofocusFitUi? = null,
    val target: Int? = null,
    val validation: ObservatoryAutofocusMeasurementUi? = null,
    val sampledPositions: Int = 0,
    val plannedPositions: Int = 0,
    val positionRestored: Boolean = false,
    val issue: String? = null,
    val detail: String? = null
) {
    val running: Boolean
        get() = phase.uppercase() in setOf("BASELINE", "SWEEP", "VERIFY", "RETURNING", "STOPPING")
    val complete: Boolean
        get() = phase.equals("COMPLETE", ignoreCase = true)
    val failed: Boolean
        get() = phase.equals("FAILED", ignoreCase = true)
}

data class ObservatorySequenceUi(
    val treeEditor: Boolean = false,
    val runNodeId: String? = null,
    val nodeStatus: Map<String, String> = emptyMap(),
    val revision: Int? = null,
    val planTitle: String = "",
    val overviewZh: String = "",
    val overviewEn: String = "",
    val overviewComplete: Boolean = false,
    val phase: String = "idle",
    val message: String? = null,
    val framesDone: Int = 0,
    val plannedFrames: Int? = null,
    val locked: Boolean = false,
    val requiresSkip: Boolean = false,
    val title: String = "",
    val raHours: Double = 0.0,
    val decDegrees: Double = 0.0,
    val positionAngleDeg: Double = 0.0,
    val exposureSeconds: Double = 0.0,
    val gain: Int = 0,
    val count: Int = 0,
    val rowCount: Int = 0,
    val targetCount: Int = 0,
    val mode: String = "simple",
    val slewBefore: Boolean = false,
    val centerBefore: Boolean = false,
    val guideBefore: Boolean = false,
    val autofocusBefore: Boolean = false,
    val templates: List<String> = emptyList(),
    val setTemplates: List<String> = emptyList(),
    val savedTargets: List<String> = emptyList(),
    val draft: com.indigo.mobileobservatory.sequence.SimpleSequenceDraft? = null,
    val applying: Boolean = false,
    val autofocus: List<AutofocusRun> = emptyList(),
    val autofocusProgress: ObservatoryAutofocusProgressUi? = null,
    val altitudeCurve: List<Double> = emptyList()
) {
    val running: Boolean get() = phase.equals("running", ignoreCase = true)
    val paused: Boolean get() = phase.equals("paused", ignoreCase = true) || phase == "pausing"
    val active: Boolean get() = running || paused || phase.equals("starting", ignoreCase = true)
    val idle: Boolean get() = !active
    val progress: Float
        get() = plannedFrames?.takeIf { it > 0 }?.let { (framesDone.toFloat() / it).coerceIn(0f, 1f) } ?: 0f
    val progressText: String get() = plannedFrames?.let { "$framesDone / $it" } ?: framesDone.toString()
}

data class ObservatoryStackUi(
    val workbench: com.indigo.mobileobservatory.stacking.LiveStackWorkbench? = null,
    val phase: String = "idle",
    val target: String = "",
    val received: Int = 0,
    val accepted: Int = 0,
    val rejected: Int = 0,
    val dropped: Int = 0,
    val exposureSeconds: Double = 0.0,
    val stars: Int = 0,
    val rmsPixels: Double = 0.0,
    val rotationDegrees: Double = 0.0,
    val generation: Long = 0L,
    val targetLocked: Boolean = false,
    val hasResult: Boolean = false,
    val reason: String? = null
) {
    val running: Boolean get() = phase.equals("running", ignoreCase = true)
    val paused: Boolean get() = phase.equals("paused", ignoreCase = true)
    val active: Boolean get() = running || paused
}

data class ObservatorySolveHintsUi(
    val width: Int = 0,
    val height: Int = 0,
    val pixelSizeUm: Double? = null,
    val focalLengthMm: Double? = null,
    val binning: Int = 1,
    val fovHeightDeg: Double? = null,
    val instrumentName: String? = null
)

/** J2000 exposure footprint, never used as a live pointing or a slew target. */
data class ObservatoryExposureFrame(
    val raHours: Double, val decDegrees: Double, val widthDeg: Double,
    val heightDeg: Double, val positionAngleDeg: Double,
    val offlineImage: Boolean = false,
    val sourceLabel: String? = null,
    val auxiliary: Boolean = false
)

data class ObservatoryPlateSolveUi(
    val auxiliaryCamera: String? = null,
    val primaryEstimate: PrimaryEstimateUi? = null,
    val pushSample: AuxiliaryPushSampleUi? = null,
    val framing: ObservatoryExposureFrame? = null,
    val status: String = "IDLE",
    val message: String? = null,
    val raDeg: Double? = null,
    val decDeg: Double? = null,
    val raHms: String? = null,
    val decDms: String? = null,
    val fovWidthDeg: Double? = null,
    val fovHeightDeg: Double? = null,
    val rotationDeg: Double? = null,
    val arcsecPerPixel: Double? = null,
    val elapsedMs: Long = 0L,
    val matchedStars: Int = 0,
    val rmsResidualDeg: Double? = null,
    val confidence: Double? = null,
    val measuredFocalLengthMm: Double? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val hints: ObservatorySolveHintsUi = ObservatorySolveHintsUi(),
    val sequence: Long = 0L,
    val log: String = ""
)

data class PolarWorkflowRequest(
    val reference: Long, val continuous: Boolean, val toleranceArcMin: Double,
    val exposureUs: Double, val focalLengthMm: Double, val pixelSizeUm: Double,
    val latitude: Double, val longitude: Double, val distance: Double, val east: Boolean, val rate: Double
)

data class PolarAxisReading(
    val axisAzimuth: Double, val axisAltitude: Double,
    val azimuthError: Double, val altitudeError: Double, val totalError: Double,
    val spreadLarge: Boolean, val errorLarge: Boolean, val reference: Long = 0
)

data class ObservatoryPolarSolveUi(
    val workflow: Boolean = false, val point: Int = 0, val axis: PolarAxisReading? = null,
    val sequence: Long = 0L,
    val status: String = "IDLE",
    val message: String? = null,
    val raDeg: Double? = null,
    val decDeg: Double? = null,
    val fovWidthDeg: Double? = null,
    val fovHeightDeg: Double? = null,
    val rotationDeg: Double? = null,
    val arcsecPerPixel: Double? = null,
    val elapsedMs: Long = 0L,
    val matchedStars: Int = 0,
    val rmsResidualDeg: Double? = null,
    val confidence: Double? = null,
    val capturedAtMs: Long? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0
)

data class ObservatorySolarScanUi(
    val hardwareActive: Boolean = false,
    val manualTrialPreparing: Boolean = false,
    val manualTrialRecording: Boolean = false,
    val trialMoving: Boolean = false,
    val mountTesting: Boolean = false,
    val busy: Boolean = false,
    val phase: String = "IDLE",
    val progress: Double = 0.0,
    val currentLeg: Int = 0,
    val totalLegs: Int = 0,
    val completedLegs: Int = 0,
    val currentDirection: String? = null,
    val slitMode: String = "AUTO",
    val message: String? = null,
    val weakFrames: Int = 0,
    val hasRuns: Boolean = false,
    val manualDirection: String? = null,
    val details: com.indigo.mobileobservatory.solar.SolarTrialDetails = com.indigo.mobileobservatory.solar.SolarTrialDetails(),
    val supportsReconstruct: Boolean = false,
    val supportsHistory: Boolean = false,
    val lastManualTrialFileId: String? = null,
    val lastManualTrialName: String? = null,
    val historyUpdating: Boolean = false,
    val historyRevision: Long = 0L,
    val historyMessage: String? = null,
    val lastProducts: List<com.indigo.mobileobservatory.solar.SolarProductFileUi>? = null
)

data class ObservatoryFocuserUi(
    val connected: Boolean = false,
    val position: Int = 0,
    val moving: Boolean = false,
    val temperatureC: Double? = null,
    val minPosition: Int = 0,
    val maxPosition: Int = 100_000
)

data class ObservatoryFilterWheelUi(
    val connected: Boolean = false,
    val name: String? = null,
    val slotCount: Int = 0,
    val position: Int = 0,
    val slotNames: List<String> = emptyList(),
    val moving: Boolean = false,
    val bidirectional: Boolean = false
)

data class ObservatoryCoverUi(
    val connected: Boolean = false,
    val deviceInfo: String? = null,
    val coverState: String = "UNKNOWN",
    val calibratorState: String = "UNKNOWN",
    val brightness: Int = 0,
    val maxBrightness: Int = 0
)

data class ObservatoryRotatorUi(
    val connected: Boolean = false,
    val deviceInfo: String? = null,
    val angleDegrees: Double = 0.0,
    val moving: Boolean = false,
    val reversed: Boolean = false,
    val hold: Boolean = false,
    val supportsHold: Boolean = false
)

data class ObservatoryDewHeaterUi(
    val index: Int = 0,
    val enabled: Boolean = false,
    val mode: String? = null,
    val outputValue: Double = 0.0,
    val supportedModes: List<String> = emptyList(),
    val supportsEnabledSwitch: Boolean = true,
    val manualOutputMaximum: Int = 100
)

data class ObservatoryPowerBoxUi(
    val connected: Boolean = false,
    val identity: String? = null,
    val ambientTemperatureC: Double? = null,
    val deviceTemperatureC: Double? = null,
    val humidityPercent: Double? = null,
    val inputVoltageV: Double? = null,
    val outputPowerW: Double? = null,
    val dcOutputs: List<Boolean> = emptyList(),
    val usbOutputs: List<Boolean> = emptyList(),
    val usbMasterEnabled: Boolean? = null,
    val usbMasterSupported: Boolean = false,
    val dewHeaters: List<ObservatoryDewHeaterUi> = emptyList()
)

data class ObservatoryDeviceCandidate(
    val key: String,
    val label: String,
    val serialNumber: String? = null,
    val usbDeviceId: Int? = null,
    val destination: String? = null
)

data class ObservatoryEquipmentDevice(
    val key: String,
    val label: String,
    val connected: Boolean = false,
    val busy: Boolean = false,
    val detail: String? = null,
    val error: String? = null,
    val candidates: List<ObservatoryDeviceCandidate> = emptyList()
)

data class ObservatoryEquipmentUi(
    val scanning: Boolean = false,
    val scanError: String? = null,
    val devices: List<ObservatoryEquipmentDevice> = emptyList(),
    val focuser: ObservatoryFocuserUi = ObservatoryFocuserUi(),
    val filterWheel: ObservatoryFilterWheelUi = ObservatoryFilterWheelUi(),
    val cover: ObservatoryCoverUi = ObservatoryCoverUi(),
    val rotator: ObservatoryRotatorUi = ObservatoryRotatorUi(),
    val powerBox: ObservatoryPowerBoxUi = ObservatoryPowerBoxUi()
)

enum class ObservatoryMediaCategory {
    RECENT,
    PHOTOS,
    VIDEOS,
    STACK_RESULTS,
    TRASH
}

data class ObservatoryMediaItem(
    val id: String,
    val name: String,
    val kind: String,
    val sizeBytes: Long = 0L,
    val modifiedMs: Long? = null,
    val expiresAtMs: Long? = null,
    val scope: String = "",
    val thumbnail: ImageBitmap? = null,
    val sequenceCount: Int = 0,
    val sequenceRevision: Long = 0L,
    val contentRevision: String? = null
)

data class ObservatoryMediaTransferUi(
    val itemId: String,
    val name: String,
    val doneBytes: Long,
    val totalBytes: Long
)

data class ObservatoryMediaUi(
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val category: ObservatoryMediaCategory = ObservatoryMediaCategory.RECENT,
    val query: String = "",
    val total: Int = 0,
    val items: List<ObservatoryMediaItem> = emptyList(),
    val trashItems: List<ObservatoryMediaItem> = emptyList(),
    val trashLoading: Boolean = false,
    val error: String? = null,
    val importBusy: Boolean = false,
    val importError: String? = null,
    val importRevision: Long = 0L,
    val transfer: ObservatoryMediaTransferUi? = null,
    val canImport: Boolean = false,
    val canShare: Boolean = false,
    val canEdit: Boolean = false,
    val canPreviewFrames: Boolean = false,
    val canPostStack: Boolean = false,
    val postStackKinds: Set<String>? = null,
    val canPlateSolve: Boolean = false,
    val canDownload: Boolean = false,
    val connectionId: Long? = null,
    val controlEpoch: Long = 0L,
    val thumbnailRefresh: Long = 0L,
    val foreground: Boolean = true
)

data class ObservatoryMediaPreviewUi(
    val itemId: String,
    val name: String,
    val kind: String,
    val bitmap: ImageBitmap? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val frameIndex: Int = 0,
    val frameCount: Int = 1
)

data class ObservatoryTargetUi(
    val id: String,
    val name: String,
    val type: String = "Deep sky",
    val raHours: Double = 0.0,
    val decDegrees: Double = 0.0,
    val magnitude: Double? = null,
    val sizeArcmin: Double? = null,
    val aliases: List<String> = listOf(id, name).distinct(),
    val frame: String = "J2000",
    val hasPosition: Boolean = true,
    val solarBody: String? = null
)

data class ObservatoryTargetSelectionUi(
    val selected: ObservatoryTargetUi? = null,
    val catalog: List<ObservatoryTargetUi> = defaultObservatoryTargets(),
    val query: String = "",
    val loading: Boolean = false,
    val message: String? = null
)

/**
 * Single session guard for sequence target addition and advanced sequence edits.
 * UI visibility and action handlers must use this predicate so a direct action
 * cannot outlive the page's control, runtime, interruption or mode gate.
 */
internal fun sequenceAllowsEditing(
    canControl: Boolean,
    sequenceCapability: Boolean,
    revision: Int?,
    active: Boolean,
    locked: Boolean,
    applying: Boolean,
    requiresSkip: Boolean,
    phase: String,
    mode: String,
    requiredMode: String? = null
): Boolean {
    if (!canControl || !sequenceCapability || revision == null || active || locked ||
        applying || requiresSkip || phase.equals("interrupted", ignoreCase = true)
    ) return false
    if (requiredMode != null) return mode.equals(requiredMode, ignoreCase = true)
    return mode.equals("simple", ignoreCase = true) || mode.equals("advanced", ignoreCase = true)
}

data class ObservatorySessionUi(
    val phase: ObservatorySessionPhase = ObservatorySessionPhase.DISCONNECTED,
    val message: String? = null,
    val baseUrl: String? = null,
    val role: ObservatoryRole = ObservatoryRole.VIEW,
    val control: ObservatoryControlUi = ObservatoryControlUi(canClaim = true),
    val capabilities: ObservatoryCapabilities = ObservatoryCapabilities(),
    val feedback: ObservatoryFeedbackUi? = null,
    val camera: ObservatoryCameraUi = ObservatoryCameraUi(),
    val mount: ObservatoryMountUi = ObservatoryMountUi(),
    val guide: ObservatoryGuideUi = ObservatoryGuideUi(),
    val sequence: ObservatorySequenceUi = ObservatorySequenceUi(),
    val stack: ObservatoryStackUi = ObservatoryStackUi(),
    val plateSolve: ObservatoryPlateSolveUi = ObservatoryPlateSolveUi(),
    val polarSolve: ObservatoryPolarSolveUi = ObservatoryPolarSolveUi(),
    val solarScan: ObservatorySolarScanUi = ObservatorySolarScanUi(),
    val equipment: ObservatoryEquipmentUi = ObservatoryEquipmentUi(),
    val media: ObservatoryMediaUi = ObservatoryMediaUi(),
    val mediaPreview: ObservatoryMediaPreviewUi? = null,
    val targets: ObservatoryTargetSelectionUi = ObservatoryTargetSelectionUi(),
    val preview: ImageBitmap? = null,
    val guidePreview: ImageBitmap? = null,
    val hostClients: Int? = null,
    val hostAddresses: List<String> = emptyList(),
    val hostHotspotSsid: String? = null,
    val batteryPercent: Int? = null,
    val externalPower: Boolean = false,
    val thermalStatus: Int = 0
) {
    val connected: Boolean
        get() = phase == ObservatorySessionPhase.CONNECTED || phase == ObservatorySessionPhase.RECONNECTING
    val canControl: Boolean
        get() = phase == ObservatorySessionPhase.CONNECTED && (role == ObservatoryRole.HOST || (role == ObservatoryRole.CONTROL && control.isController))
    val canReadRestricted: Boolean
        get() = role == ObservatoryRole.HOST || canControl
    val canAddTargetToSequence: Boolean
        get() = sequenceAllowsEditing(
            canControl = canControl,
            sequenceCapability = capabilities.sequence,
            revision = sequence.revision,
            active = sequence.active,
            locked = sequence.locked,
            applying = sequence.applying,
            requiresSkip = sequence.requiresSkip,
            phase = sequence.phase,
            mode = sequence.mode
        )

    /**
     * Response gate for advanced sequence commands. The Compose snapshot may
     * still carry the applying bit of the command that produced the response.
     */
    val canAcceptAdvancedSequenceResponse: Boolean
        get() = sequence.treeEditor && sequenceAllowsEditing(
            canControl = canControl,
            sequenceCapability = capabilities.sequence,
            revision = sequence.revision,
            active = sequence.active,
            locked = sequence.locked,
            applying = false,
            requiresSkip = sequence.requiresSkip,
            phase = sequence.phase,
            mode = sequence.mode,
            requiredMode = "advanced"
        )

}

fun defaultObservatoryTargets(): List<ObservatoryTargetUi> = listOf(
    ObservatoryTargetUi("M31", "Andromeda Galaxy", "Galaxy", 0.712, 41.269, 3.4, 190.0),
    ObservatoryTargetUi("M42", "Orion Nebula", "Nebula", 5.588, -5.391, 4.0, 85.0),
    ObservatoryTargetUi("M45", "Pleiades", "Cluster", 3.791, 24.105, 1.6, 110.0),
    ObservatoryTargetUi("M13", "Hercules Cluster", "Cluster", 16.695, 36.460, 5.8, 20.0),
    ObservatoryTargetUi("M51", "Whirlpool Galaxy", "Galaxy", 13.498, 47.195, 8.4, 11.0),
    ObservatoryTargetUi("M57", "Ring Nebula", "Nebula", 18.893, 33.029, 8.8, 1.4),
    ObservatoryTargetUi("M81", "Bode's Galaxy", "Galaxy", 9.926, 69.065, 6.9, 26.0),
    ObservatoryTargetUi("M104", "Sombrero Galaxy", "Galaxy", 12.667, -11.623, 8.0, 9.0),
    ObservatoryTargetUi("NGC7000", "North America Nebula", "Nebula", 20.971, 44.332, 4.0, 120.0),
    ObservatoryTargetUi("Sun", "Sun", "Solar system", 0.0, 0.0, hasPosition = false),
    ObservatoryTargetUi("Moon", "Moon", "Solar system", 0.0, 0.0, hasPosition = false),
    ObservatoryTargetUi("Jupiter", "Jupiter", "Solar system", 0.0, 0.0, hasPosition = false),
    ObservatoryTargetUi("Saturn", "Saturn", "Solar system", 0.0, 0.0, hasPosition = false),
    ObservatoryTargetUi("Mars", "Mars", "Solar system", 0.0, 0.0, hasPosition = false)
)
