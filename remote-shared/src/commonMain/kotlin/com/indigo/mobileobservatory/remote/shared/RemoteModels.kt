package com.indigo.mobileobservatory.remote.shared

import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.sequence.AutofocusRun

enum class RemoteConnectionPhase {
    STOPPED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

enum class RemoteWorkspaceRole {
    VIEW,
    CONTROL,
    UNKNOWN
}

data class RemoteControlInfo(
    val held: Boolean = false,
    val isController: Boolean = false,
    val expiresAt: String? = null,
    val epoch: Long = 0L
)

data class RemoteHostInfo(
    val phase: String? = null,
    val clients: Int = 0,
    val useHotspot: Boolean = false,
    val hotspotSsid: String? = null,
    val addresses: List<String> = emptyList(),
    val message: String? = null,
    val virtualObservation: Boolean = false,
    val virtualObservationBusy: Boolean = false,
    val virtualObservationMessage: String? = null,
    val virtualPoleEastDeg: Double? = null,
    val virtualPoleUpDeg: Double? = null,
    val virtualStarsVisible: Boolean = true,
    val virtualFailedSolvesRemaining: Int = 0,
    val virtualDecBacklashMs: Int = 1800
)

data class RemotePowerInfo(
    val batteryPercent: Int? = null,
    val externalPower: Boolean = false,
    val batteryOptimized: Boolean = false,
    val thermalStatus: Int = 0,
    val imageFps: Double = 0.0,
    val backgroundRestricted: Boolean? = null,
    val storageLow: Boolean? = null
)

data class RemoteRoiInfo(
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 0,
    val height: Int = 0
)

data class RemoteGainCapabilityInfo(
    val label: String = "Gain",
    val unit: String? = null,
    val min: Double = 0.0,
    val max: Double = 100.0,
    val step: Double = 1.0,
    val defaultValue: Double = 0.0,
    val writable: Boolean = true,
    val kind: String = "NATIVE_GAIN",
    val helper: String = "NONE",
    val allowedValues: List<Float> = emptyList(),
    val presets: List<com.indigo.mobileobservatory.camera.GainPreset> = emptyList(),
    val decimalPlaces: Int? = null,
    val continuous: Boolean = false
)

data class RemoteCameraInfo(
    val state: String = "Disconnected",
    val name: String? = null,
    val serialNumber: String? = null,
    val sensorName: String? = null,
    val sensorWidth: Int = 0,
    val sensorHeight: Int = 0,
    val detectedBitDepth: Int = 0,
    val bayer: Boolean = false,
    val gainBusy: Boolean = false,
    val offsetStep: Float = 1f,
    val canSetTarget: Boolean = false,
    val binningUsesHardware: Boolean = false,
    val binningUsesSdk: Boolean = false,
    val binningUsesSoftware: Boolean = false,
    val roiApplying: Boolean = false,
    val longExposureProgress: String = "",
    val exposureUs: Double = 0.0,
    val exposureMinUs: Double? = null,
    val exposureMaxUs: Double? = null,
    val exposureUiMinUs: Double? = null,
    val exposureUiMaxUs: Double? = null,
    val gain: Double = 0.0,
    val gainLabel: String = "Gain",
    val gainUnit: String? = null,
    val offset: Double? = null,
    val offsetMin: Double? = null,
    val offsetMax: Double? = null,
    val offsetLabel: String = "Offset",
    val binning: Int = 1,
    val pixelFormat: String = "MONO8",
    val supportedPixelFormats: List<String> = emptyList(),
    val readoutMode: String = "NORMAL",
    val supportedReadoutModes: List<String> = emptyList(),
    val usbBandwidth: Int? = null,
    val usbBandwidthMin: Int? = null,
    val usbBandwidthMax: Int? = null,
    val imagingWidth: Int = 0,
    val imagingHeight: Int = 0,
    val roi: RemoteRoiInfo = RemoteRoiInfo(),
    val supportsRoi: Boolean = false,
    val solarRoiAvailable: Boolean = false,
    val roiMinWidth: Int = 8,
    val roiMinHeight: Int = 8,
    val roiWidthStep: Int = 8,
    val roiHeightStep: Int = 8,
    val roiOffsetXStep: Int = 1,
    val roiOffsetYStep: Int = 1,
    val previewPaused: Boolean = false,
    val fps: Double = 0.0,
    val autoStretch: Boolean = true,
    val lp750Enabled: Boolean = false,
    val longExposureEnabled: Boolean = false,
    val coolerOn: Boolean = false,
    val targetTempTenths: Int = 0,
    val sensorTemperatureC: Double? = null,
    val coolingPowerPct: Double = 0.0,
    val rampStatus: String = "",
    val coolingSupported: Boolean = false,
    val targetTempMinTenths: Int? = null,
    val targetTempMaxTenths: Int? = null,
    val gainCapability: RemoteGainCapabilityInfo? = null,
    val simulated: Boolean = false,
    val captureFormat: String = "JPG",
    val autoExposureMode: String = "OFF",
    val awbMode: String = "OFF",
    val cfa: String = "AUTO"
) {
    val connected: Boolean get() = state.equals("Connected", ignoreCase = true)
    val exposureSeconds: Double get() = exposureUs / 1_000_000.0
    val sensorTemperatureDisplay: Double? get() = sensorTemperatureC ?: sensorTemperatureC
    val targetTemperatureC: Double get() = targetTempTenths / 10.0
}

data class RemoteMountInfo(
    val state: String = "Disconnected",
    val motion: String = "idle",
    val motionLabel: String = "",
    val trackingEnabled: Boolean? = null,
    val trackingRate: String? = null,
    val slewRate: String = "RATE_MAX",
    val busy: Boolean = false,
    val protocol: String? = null,
    val transport: String? = null,
    val host: String = "",
    val port: String = "",
    val raHours: Double? = null,
    val decDegrees: Double? = null,
    val siteLatitudeDeg: Double? = null,
    val siteLongitudeDeg: Double? = null,
    val canGoto: Boolean = true,
    val canSync: Boolean = true,
    val canManualMove: Boolean = true,
    val canStop: Boolean = true,
    val canHome: Boolean = true,
    val precisionGotoPhase: String? = null,
    val precisionGotoMessage: String? = null,
    val focusPosition: Int = 0,
    val focusMoving: Boolean = false,
    val timeEpochMillis: Long? = null,
    val details: RemoteMountDetails = RemoteMountDetails(),
    val auxiliary: com.indigo.mobileobservatory.ui.model.AuxiliaryPointingUi? = null,
    val auxiliaryProgress: com.indigo.mobileobservatory.ui.model.AuxiliaryProgressUi? = null
) {
    val connected: Boolean get() = state.equals("Connected", ignoreCase = true)
    val moving: Boolean get() = motion != "idle" && motion.isNotBlank()
    val raText: String get() = raHours?.let { formatHours(it) } ?: "--"
    val decText: String get() = decDegrees?.let { formatDegrees(it) } ?: "--"
}

data class RemoteFocuserInfo(
    val connected: Boolean = false,
    val position: Int = 0,
    val moving: Boolean = false,
    val temperatureC: Double? = null,
    val minPosition: Int = 0,
    val maxPosition: Int = 100_000
)

data class RemoteGuideInfo(
    val details: com.indigo.mobileobservatory.guide.GuideDetails = com.indigo.mobileobservatory.guide.GuideDetails(),
    val visuals: com.indigo.mobileobservatory.guide.GuideVisuals? = null,
    val connected: Boolean = false,
    val running: Boolean = false,
    val calibrating: Boolean = false,
    val locked: Boolean = false,
    val exposing: Boolean = false,
    val exposureRequested: Boolean = false,
    val autoStarting: Boolean = false,
    val gainBusy: Boolean = false,
    val status: String = "",
    val exposureUs: Double = 0.0,
    val gain: Double = 0.0,
    val gainCapability: RemoteGainCapabilityInfo? = null,
    val pixelFormat: String = "MONO8",
    val supportedPixelFormats: List<String> = emptyList(),
    val readoutMode: String = "NORMAL",
    val supportedReadoutModes: List<String> = emptyList(),
    val algorithm: String = "HYSTERESIS",
    val calibrationState: String = "NONE",
    val raRmsPx: Double = 0.0,
    val decRmsPx: Double = 0.0,
    val totalRmsPx: Double = 0.0,
    val multiStarEnabled: Boolean = false,
    val hasPrimaryStar: Boolean = false,
    val starCount: Int = 0,
    val decAlgorithm: String = "HYSTERESIS",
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

data class SequenceArchiveInfo(val run: String, val count: Int, val revision: Long)

data class RemoteSequenceInfo(
    val archive: SequenceArchiveInfo? = null,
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
    val autofocus: List<AutofocusRun> = emptyList(),
    val altitudeCurve: List<Double> = emptyList()
) {
    val running: Boolean get() = phase.equals("running", ignoreCase = true)
    val paused: Boolean get() = phase.equals("paused", ignoreCase = true) || phase == "pausing"
    val active: Boolean get() = running || paused || phase.equals("starting", ignoreCase = true)
    val idle: Boolean get() = !active
    val progressText: String
        get() = plannedFrames?.let { "$framesDone / $it" } ?: framesDone.toString()
}

data class RemoteAutofocusMeasurementInfo(
    val hfr: Double = 0.0,
    val uncertainty: Double = 0.0,
    val stars: Int = 0
)

data class RemoteAutofocusSampleInfo(
    val position: Int = 0,
    val hfr: Double = 0.0,
    val uncertainty: Double = 0.0,
    val stars: Int = 0
)

data class RemoteAutofocusFitInfo(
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
 * Host-side standalone autofocus progress snapshot. A missing Host field is
 * represented by null at [RemoteSnapshot.autofocus], never by a synthesized
 * IDLE or COMPLETE result.
 */
data class RemoteAutofocusInfo(
    val phase: String,
    val samples: List<RemoteAutofocusSampleInfo> = emptyList(),
    val baseline: RemoteAutofocusMeasurementInfo? = null,
    val fit: RemoteAutofocusFitInfo? = null,
    val target: Int? = null,
    val validation: RemoteAutofocusMeasurementInfo? = null,
    val sampledPositions: Int = 0,
    val plannedPositions: Int = 0,
    val positionRestored: Boolean = false,
    val issue: String? = null,
    val detail: String? = null,
    val fieldRevision: Long = 0L
) {
    val running: Boolean
        get() = phase.uppercase() in RUNNING_REMOTE_AUTOFOCUS_PHASES
    val complete: Boolean
        get() = phase.equals("COMPLETE", ignoreCase = true)
    val failed: Boolean
        get() = phase.equals("FAILED", ignoreCase = true)
}

private val RUNNING_REMOTE_AUTOFOCUS_PHASES = setOf(
    "BASELINE", "SWEEP", "VERIFY", "RETURNING", "STOPPING"
)

data class RemoteStackInfo(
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
    val active: Boolean get() = phase.equals("running", ignoreCase = true) || phase.equals("paused", ignoreCase = true)
    val running: Boolean get() = phase.equals("running", ignoreCase = true)
}

data class RemoteCaptureInfo(
    val targetName: String? = null,
    val calibration: String? = null,
    val captureFormat: String = "JPG",
    val recordFormat: String = "MP4"
)

data class RemoteRecordingInfo(
    val active: Boolean = false,
    val finalizing: Boolean = false,
    val format: String = "MP4",
    val limitType: String = "NONE",
    val limitValue: Int = 0,
    val frameCount: Int = 0,
    val durationMs: Long = 0L,
    val bytes: Long = 0L
)

enum class RemoteCameraPanel { IMAGE, DEVICE, BOTH }

data class RemoteCameraHistogram(
    val bins: List<Int>,
    val maxCount: Int,
    val blackPoint: Int,
    val whitePoint: Int
)

data class RemoteFramesInfo(
    val main: Long = 0L,
    val stack: Long = 0L,
    val guide: Long = 0L,
    val preferred: String = "main",
    val histogram: RemoteCameraHistogram? = null,
    val coolingHistory: List<com.indigo.mobileobservatory.camera.TempHistoryPoint> = emptyList()
) {
    val preferredKind: String get() = if (preferred == "stack" && stack > 0L) "stack" else "main"
    val preferredSequence: Long get() = if (preferredKind == "stack") stack else main
}

data class RemoteSolveCaptureInfo(
    val sequence: Long = 0L,
    val status: String = "IDLE",
    val message: String? = null
)

data class RemoteSolveHintsInfo(
    val width: Int = 0,
    val height: Int = 0,
    val pixelSizeUm: Double? = null,
    val focalLengthMm: Double? = null,
    val binning: Int = 1,
    val fovHeightDeg: Double? = null,
    val instrumentName: String? = null
)

data class RemotePolarSolveInfo(
    val workflow: Boolean = false, val point: Int = 0,
    val axis: com.indigo.mobileobservatory.ui.model.PolarAxisReading? = null,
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
    val imageHeight: Int = 0,
    val previewFileId: String? = null,
    val previewName: String? = null
)

data class RemotePlateSolveInfo(
    val auxiliaryCamera: String? = null,
    val pushSample: com.indigo.mobileobservatory.ui.model.AuxiliaryPushSampleUi? = null,
    val primaryEstimate: com.indigo.mobileobservatory.ui.model.PrimaryEstimateUi? = null,
    val framing: com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame? = null,
    val sequence: Long = 0L,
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
    val hints: RemoteSolveHintsInfo = RemoteSolveHintsInfo(),
    val log: String = ""
)

data class RemoteSolarScanInfo(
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
    val lastManualTrialFileId: String? = null,
    val lastManualTrialName: String? = null,
    val weakFrames: Int = 0,
    val hasRuns: Boolean = false,
    val details: com.indigo.mobileobservatory.solar.SolarTrialDetails = com.indigo.mobileobservatory.solar.SolarTrialDetails(),
    val historyUpdating: Boolean = false,
    val historyRevision: Long = 0L,
    val historyMessage: String? = null,
    val lastProducts: List<com.indigo.mobileobservatory.solar.SolarProductFileUi>? = null
)

data class RemoteFilterWheelInfo(
    val connected: Boolean = false,
    val name: String? = null,
    val slotCount: Int = 0,
    val position: Int = 0,
    val slotNames: List<String> = emptyList(),
    val moving: Boolean = false,
    val bidirectional: Boolean = false
)

data class RemoteCoverInfo(
    val connected: Boolean = false,
    val deviceInfo: String? = null,
    val coverState: String = "UNKNOWN",
    val calibratorState: String = "UNKNOWN",
    val brightness: Int = 0,
    val maxBrightness: Int = 0
)

data class RemoteRotatorInfo(
    val connected: Boolean = false,
    val deviceInfo: String? = null,
    val angleDegrees: Double = 0.0,
    val moving: Boolean = false,
    val reversed: Boolean = false,
    val hold: Boolean = false,
    val supportsHold: Boolean = false
)

data class RemoteDewHeaterInfo(
    val index: Int = 0,
    val enabled: Boolean = false,
    val mode: String? = null,
    val outputValue: Double = 0.0,
    val supportedModes: List<String> = emptyList(),
    val supportsEnabledSwitch: Boolean = true,
    val manualOutputMaximum: Int = 100
)

data class RemotePowerBoxInfo(
    val connected: Boolean = false,
    val ambientTemperatureC: Double? = null,
    val deviceTemperatureC: Double? = null,
    val humidityPercent: Double? = null,
    val inputVoltageV: Double? = null,
    val outputPowerW: Double? = null,
    val dcOutputs: List<Boolean> = emptyList(),
    val usbOutputs: List<Boolean> = emptyList(),
    val usbMasterEnabled: Boolean? = null,
    val usbMasterSupported: Boolean = false,
    val dewHeaters: List<RemoteDewHeaterInfo> = emptyList()
)

data class RemoteCameraEnvironmentInfo(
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

data class RemoteAccessoriesInfo(
    val filterWheel: RemoteFilterWheelInfo = RemoteFilterWheelInfo(),
    val cover: RemoteCoverInfo = RemoteCoverInfo(),
    val rotator: RemoteRotatorInfo = RemoteRotatorInfo(),
    val powerBox: RemotePowerBoxInfo = RemotePowerBoxInfo(),
    val environment: RemoteCameraEnvironmentInfo = RemoteCameraEnvironmentInfo()
)

data class RemoteSnapshot(
    val role: RemoteWorkspaceRole = RemoteWorkspaceRole.UNKNOWN,
    val protocolVersion: Int = 1,
    val minimumClientVersion: Int = 1,
    val capabilities: Set<String> = emptySet(),
    val clientKind: String = "web",
    val serverTime: String? = null,
    val statusMessage: String? = null,
    val control: RemoteControlInfo = RemoteControlInfo(),
    val host: RemoteHostInfo = RemoteHostInfo(),
    val power: RemotePowerInfo = RemotePowerInfo(),
    val camera: RemoteCameraInfo = RemoteCameraInfo(),
    val planet: com.indigo.mobileobservatory.planet.PlanetPanelState? = null,
    val mount: RemoteMountInfo = RemoteMountInfo(),
    val focuser: RemoteFocuserInfo = RemoteFocuserInfo(),
    val guide: RemoteGuideInfo = RemoteGuideInfo(),
    val sequence: RemoteSequenceInfo = RemoteSequenceInfo(),
    val stack: RemoteStackInfo = RemoteStackInfo(),
    val capture: RemoteCaptureInfo = RemoteCaptureInfo(),
    val recording: RemoteRecordingInfo = RemoteRecordingInfo(),
    val autofocus: RemoteAutofocusInfo? = null,
    val frames: RemoteFramesInfo = RemoteFramesInfo(),
    val solveCapture: RemoteSolveCaptureInfo = RemoteSolveCaptureInfo(),
    val polarSolve: RemotePolarSolveInfo = RemotePolarSolveInfo(),
    val plateSolve: RemotePlateSolveInfo = RemotePlateSolveInfo(),
    val solarScan: RemoteSolarScanInfo = RemoteSolarScanInfo(),
    val accessories: RemoteAccessoriesInfo = RemoteAccessoriesInfo(),
    val devices: RemoteDevicesInfo = RemoteDevicesInfo(),
    /** Active-controller only. Viewers and idle control roles always receive null. */
    val equipmentSettings: RemoteEquipmentSettingsProjection? = null,
    val horizonRevision: String? = null,
    val iris: RemoteIrisAvailability? = null,
) {
    fun supports(capability: String): Boolean = capability in capabilities
}

data class RemotePreviewImage(
    val kind: String,
    val sequence: Long,
    val bitmap: ImageBitmap,
    val receivedAtMs: Long
)

data class RemoteCameraDeviceInfo(
    val index: Int = 0,
    val name: String = "",
    val serialNumber: String = "",
    val brand: String = ""
)

data class RemoteAccessoryDeviceInfo(
    val name: String = "",
    val type: String = "",
    val usbDeviceId: Int = 0,
    val serialRoles: List<String> = emptyList(),
    val probing: Boolean = false
)

data class RemoteDevicesInfo(
    val mainCameras: List<RemoteCameraDeviceInfo> = emptyList(),
    val guideCameras: List<RemoteCameraDeviceInfo> = emptyList(),
    val accessories: List<RemoteAccessoryDeviceInfo> = emptyList()
)

data class RemoteFileEntry(
    val id: String,
    val name: String,
    val relativePath: String,
    val scope: String,
    val kind: String,
    val size: Long,
    val modifiedMs: Long,
    val expiresAtMs: Long? = null,
    val archive: SequenceArchiveInfo? = null,
    val contentRevision: String? = null
)

data class RemoteFilesState(
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val scope: String = "all",
    val query: String = "",
    val offset: Int = 0,
    val limit: Int = 100,
    val total: Int = 0,
    val files: List<RemoteFileEntry> = emptyList(),
    val importBusy: Boolean = false,
    val importError: String? = null,
    val error: String? = null,
    val refreshGeneration: Long = 0L
)

data class RemoteFeedback(
    val ok: Boolean,
    val message: String,
    val atMs: Long
)

data class RemoteMediaPreview(
    val itemId: String,
    val name: String,
    val kind: String,
    val bitmap: ImageBitmap? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val frameIndex: Int = 0,
    val frameCount: Int = 1,
    val contentRevision: String? = null
)

data class RemoteUiState(
    val phase: RemoteConnectionPhase = RemoteConnectionPhase.STOPPED,
    val message: String? = null,
    val baseUrl: String? = null,
    val role: RemoteWorkspaceRole = RemoteWorkspaceRole.VIEW,
    val isController: Boolean = false,
    val controlHeld: Boolean = false,
    val snapshot: RemoteSnapshot? = null,
    val preview: RemotePreviewImage? = null,
    val guidePreview: RemotePreviewImage? = null,
    val files: RemoteFilesState = RemoteFilesState(),
    val busyCommand: String? = null,
    val controlBusy: Boolean = false,
    val feedback: RemoteFeedback? = null,
    val mediaPreview: RemoteMediaPreview? = null,
    val lastUpdatedAtMs: Long? = null,
    val manualDirection: String? = null,
    val solarManualDirection: String? = null,
    val connectedAtMs: Long? = null,
    val iris: RemoteIrisUiState = RemoteIrisUiState(),
    val pointingForeground: Boolean = true,
) {
    val connected: Boolean get() = phase == RemoteConnectionPhase.CONNECTED || phase == RemoteConnectionPhase.RECONNECTING
    val canControl: Boolean get() = phase == RemoteConnectionPhase.CONNECTED && role == RemoteWorkspaceRole.CONTROL && isController
    val canClaimControl: Boolean get() = phase == RemoteConnectionPhase.CONNECTED && role == RemoteWorkspaceRole.CONTROL && !isController
}

internal fun formatExposureSeconds(us: Double): String {
    if (!us.isFinite() || us <= 0.0) return "--"
    val seconds = us / 1_000_000.0
    return when {
        seconds >= 1.0 -> "${formatFixed(seconds, if (seconds >= 100.0) 1 else 2)} s"
        seconds >= 0.001 -> "${formatFixed(seconds * 1000.0, 2)} ms"
        else -> "${formatFixed(seconds * 1_000_000.0, 0)} µs"
    }
}

internal fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "--"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> "${formatFixed(bytes / gb, 2)} GB"
        bytes >= mb -> "${formatFixed(bytes / mb, 1)} MB"
        bytes >= kb -> "${formatFixed(bytes / kb, 1)} KB"
        else -> "$bytes B"
    }
}

internal fun formatFixed(value: Double, decimals: Int): String {
    if (!value.isFinite()) return "--"
    val factor = when (decimals) {
        0 -> 1.0
        1 -> 10.0
        2 -> 100.0
        3 -> 1000.0
        else -> 100.0
    }
    val rounded = kotlin.math.round(value * factor) / factor
    val text = rounded.toString()
    val dot = text.indexOf('.')
    if (decimals <= 0) return if (dot >= 0) text.substring(0, dot) else text
    if (dot < 0) return "$text." + "0".repeat(decimals)
    val decimalsPresent = text.length - dot - 1
    return if (decimalsPresent >= decimals) text.substring(0, dot + 1 + decimals)
    else text + "0".repeat(decimals - decimalsPresent)
}

internal fun formatHours(hours: Double): String {
    if (!hours.isFinite()) return "--"
    val normalized = ((hours % 24.0) + 24.0) % 24.0
    val h = normalized.toInt()
    val minutes = ((normalized - h) * 60.0)
    val m = minutes.toInt()
    val s = ((minutes - m) * 60.0)
    return "${h.toString().padStart(2, '0')}h ${m.toString().padStart(2, '0')}m ${formatFixed(s, 1)}s"
}

internal fun formatDegrees(degrees: Double): String {
    if (!degrees.isFinite()) return "--"
    val sign = if (degrees < 0.0) "-" else "+"
    val absolute = kotlin.math.abs(degrees)
    val d = absolute.toInt()
    val minutes = (absolute - d) * 60.0
    val m = minutes.toInt()
    val s = (minutes - m) * 60.0
    return "$sign${d.toString().padStart(2, '0')}° ${m.toString().padStart(2, '0')}′ ${formatFixed(s, 1)}″"
}
