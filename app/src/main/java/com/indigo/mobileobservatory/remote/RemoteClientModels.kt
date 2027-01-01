package com.indigo.mobileobservatory.remote

import android.graphics.Bitmap

enum class RemoteClientPhase {
    STOPPED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

data class RemoteHostTelemetry(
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
    val virtualDecBacklashMs: Int = 1800,
    val solarScan: RemoteSolarScanTelemetry = RemoteSolarScanTelemetry(),
    val polarSolve: RemotePolarSolveTelemetry = RemotePolarSolveTelemetry(),
    val plateSolve: RemotePlateSolveTelemetry = RemotePlateSolveTelemetry()
)

data class RemoteSolarTrialTelemetry(
    val direction: String = "",
    val motionMs: Long = 0L,
    val leftMargin: Int = 0,
    val rightMargin: Int = 0,
    val weakFrames: Int = 0,
    val sweepControl: String = "APP"
)

data class RemoteSolarReconstructionFileTelemetry(
    val fileId: String,
    val name: String,
    val product: String,
    val scope: String = "captures",
    val kind: String = "",
    val size: Long = 0L,
    val modifiedMs: Long = 0L
)

data class RemoteSolarReconstructionTelemetry(
    val id: String,
    val title: String = "",
    val completedAtUtc: String? = null,
    val files: List<RemoteSolarReconstructionFileTelemetry> = emptyList()
)

data class RemotePolarSolveTelemetry(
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
    val capturedAtUtcMs: Long? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val previewWidth: Int = 0,
    val previewHeight: Int = 0,
    val wcsHeader: Map<String, String> = emptyMap(),
    val previewFileId: String? = null,
    val previewName: String? = null,
    val previewSize: Long = 0L,
    val previewModifiedMs: Long = 0L,
    val log: String = ""
)

data class RemoteSolveHintsTelemetry(
    val width: Int = 0,
    val height: Int = 0,
    val pixelSizeUm: Double? = null,
    val focalLengthMm: Double? = null,
    val binning: Int = 1,
    val fovHeightDeg: Double? = null,
    val instrumentName: String? = null,
    val exposureStartedAt: String? = null
)

data class RemotePlateSolveTelemetry(
    val auxiliaryCamera: String? = null,
    val primaryEstimate: com.indigo.mobileobservatory.ui.model.PrimaryEstimateUi? = null,
    val pushSample: com.indigo.mobileobservatory.ui.model.AuxiliaryPushSampleUi? = null,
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
    val wcsHeader: Map<String, String> = emptyMap(),
    val hints: RemoteSolveHintsTelemetry = RemoteSolveHintsTelemetry(),
    val log: String = ""
)

data class RemoteSolarScanTelemetry(
    val hardwareActive: Boolean = false,
    val manualTrialPreparing: Boolean = false,
    val manualTrialRecording: Boolean = false,
    val trialMoving: Boolean = false,
    val mountTesting: Boolean = false,
    val busy: Boolean = false,
    val phase: String = "IDLE",
    val progress: Float = 0f,
    val currentLeg: Int = 0,
    val totalLegs: Int = 0,
    val completedLegs: Int = 0,
    val currentDirection: String? = null,
    val appTimedSweep: Boolean = false,
    val slitMode: String = "OFF",
    val slitTrackingJson: String? = null,
    val slitHistoryJson: String? = null,
    val message: String? = null,
    val lastManualTrialFileId: String? = null,
    val lastManualTrialName: String? = null,
    val lastManualTrialSize: Long = 0L,
    val lastManualTrialModifiedMs: Long = 0L,
    val trials: List<RemoteSolarTrialTelemetry> = emptyList(),
    val paired: Boolean = false,
    val appTimedRepeat: Boolean = false,
    val slitModeBlocksRepeat: Boolean = false,
    val returnExceedsTime: Boolean = false,
    val pairOffsetWestArcsec: Double? = null,
    val pairOffsetNorthArcsec: Double? = null,
    val weakFrames: Int = 0,
    val hasRequiredDispersion: Boolean = false,
    val hasRuns: Boolean = false,
    val lastReconstruction: RemoteSolarReconstructionTelemetry? = null
)

data class RemoteCoolingInfo(
    val hasTec: Boolean = false,
    val canSetTarget: Boolean = false,
    val targetMinTenths: Int = 0,
    val targetMaxTenths: Int = 0,
    val tecVoltageMaxTenths: Int = 0
)

data class RemoteGainCapabilityState(
    val kind: String? = null,
    val label: String = "Gain",
    val unit: String? = null,
    val min: Float = 0f,
    val max: Float = 0f,
    val step: Float = 1f,
    val defaultValue: Float = 0f,
    val allowedValues: List<Float> = emptyList(),
    val decimalPlaces: Int = 0,
    val continuous: Boolean = false,
    val writable: Boolean = true
)

data class RemoteRoiTelemetry(
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 1,
    val height: Int = 1
)

data class RemoteNativeReadoutMode(
    val id: String,
    val displayName: String
)

data class RemoteCameraDefaultsTelemetry(
    val readoutMode: String? = null,
    val nativeReadoutModeId: String? = null,
    val gain: Float? = null,
    val offset: Float? = null,
    val pixelFormat: String? = null,
    val includeOverscan: Boolean = false
)

data class RemoteCameraTelemetry(
    val state: String? = null,
    val name: String? = null,
    val sensorName: String? = null,
    val serialNumber: String? = null,
    val maxBitDepth: Int = 8,
    val pixelSizeUm: Float? = null,
    val width: Int = 0,
    val height: Int = 0,
    val imagingWidth: Int? = null,
    val imagingHeight: Int? = null,
    val exposureUs: Float = 0f,
    val exposureMinUs: Float? = null,
    val exposureMaxUs: Float? = null,
    val exposureUiMinUs: Float? = null,
    val exposureUiMaxUs: Float? = null,
    val roiMinWidth: Int? = null,
    val roiMinHeight: Int? = null,
    val roiWidthStep: Int? = null,
    val roiHeightStep: Int? = null,
    val roiOffsetXStep: Int? = null,
    val roiOffsetYStep: Int? = null,
    val gain: Float = 0f,
    val gainCapability: RemoteGainCapabilityState? = null,
    val offset: Float? = null,
    val offsetMin: Float? = null,
    val offsetMax: Float? = null,
    val offsetLabel: String = "Offset",
    val offsetStep: Float = 1f,
    val binning: Int = 1,
    val pixelFormat: String? = null,
    val supportedPixelFormats: List<String> = emptyList(),
    val readoutMode: String? = null,
    val supportedReadoutModes: List<String> = emptyList(),
    val nativeReadoutModes: List<RemoteNativeReadoutMode> = emptyList(),
    val nativeReadoutModeId: String? = null,
    val usbBandwidth: Int? = null,
    val usbBandwidthMin: Int? = null,
    val usbBandwidthMax: Int? = null,
    val roi: RemoteRoiTelemetry? = null,
    val supportsHostRoi: Boolean = true,
    val longExposureEnabled: Boolean = false,
    val autoStretch: Boolean = true,
    val lp750Enabled: Boolean = false,
    val previewPaused: Boolean = false,
    val fps: Float = 0f,
    val sensorTemperatureC: Double? = null,
    val sensorTempTenths: Int? = null,
    val roiSensorScale: Int = 1,
    val cfa: String? = null,
    val simulated: Boolean = false,
    val solarRoiAvailable: Boolean = false,
    val defaults: RemoteCameraDefaultsTelemetry? = null,
    val coolerOn: Boolean = false,
    val coolingInfo: RemoteCoolingInfo? = null,
    val targetTempTenths: Int? = null,
    val coolingPowerPct: Float? = null,
    val rampStatus: String? = null,
    val autoExposureMode: String = "OFF",
    val awbMode: String = "OFF"
) {
    val isConnected: Boolean get() = state == "connected"
}

data class RemoteRecordingTelemetry(
    val active: Boolean = false,
    val finalizing: Boolean = false,
    val format: String? = null,
    val limitType: String = "NONE",
    val limitValue: Int = 0,
    val frameCount: Int = 0,
    val durationMs: Long = 0L,
    val bytes: Long = 0L
)

data class RemoteSolveCaptureTelemetry(
    val sequence: Long = 0L,
    val status: String = "IDLE",
    val message: String? = null,
    val fileId: String? = null,
    val name: String? = null,
    val kind: String = "FITS",
    val size: Long = 0L,
    val modifiedMs: Long = 0L
)

data class RemoteFileRenameResult(
    val id: String,
    val name: String
)

data class RemotePlanetPointTelemetry(
    val x: Double,
    val y: Double
)

data class RemotePlanetObservationTelemetry(
    val x: Double,
    val y: Double,
    val radius: Double,
    val halfWidth: Double = radius,
    val halfHeight: Double = radius
)

data class RemotePlanetDiagnosticsTelemetry(
    val axis: String? = null,
    val step: Int = 0,
    val destination: RemotePlanetPointTelemetry? = null,
    val corrections: Int = 0,
    val beforePx: Double? = null,
    val afterPx: Double? = null
)

data class RemotePlanetTrackingTelemetry(
    val mode: String = "OFF",
    val fraction: Double = 0.5,
    val phase: String = "OFF",
    val width: Int = 0,
    val height: Int = 0,
    val target: RemotePlanetObservationTelemetry? = null,
    val crop: RemoteRoiTelemetry? = null,
    val detail: String = "",
    val diagnostics: RemotePlanetDiagnosticsTelemetry = RemotePlanetDiagnosticsTelemetry(),
    val detectionIntervalMs: Int = 200,
    val outputBin: Int = 1,
    val hasFreshMountTarget: Boolean = false,
    val mountAvailable: Boolean = false
)

data class RemoteAutofocusMeasurementTelemetry(
    val hfr: Double = 0.0,
    val uncertainty: Double = 0.0,
    val stars: Int = 0
)

data class RemoteAutofocusSampleTelemetry(
    val position: Int,
    val hfr: Double,
    val uncertainty: Double,
    val stars: Int
)

data class RemoteAutofocusFitTelemetry(
    val center: Double,
    val scale: Double,
    val a: Double,
    val b: Double,
    val c: Double,
    val model: String = "quadratic",
    val rSquared: Double = 1.0,
    val rejectedPositions: List<Int> = emptyList()
)

data class RemoteAutofocusTelemetry(
    val phase: String = "IDLE",
    val samples: List<RemoteAutofocusSampleTelemetry> = emptyList(),
    val baseline: RemoteAutofocusMeasurementTelemetry? = null,
    val fit: RemoteAutofocusFitTelemetry? = null,
    val target: Int? = null,
    val validation: RemoteAutofocusMeasurementTelemetry? = null,
    val sampledPositions: Int = 0,
    val plannedPositions: Int = 0,
    val positionRestored: Boolean = false,
    val issue: String? = null,
    val detail: String? = null
)

data class RemoteMountCapabilities(
    val readCoordinates: Boolean = false,
    val goto: Boolean = false,
    val sync: Boolean = false,
    val tracking: Boolean = false,
    val manualMove: Boolean = false,
    val axisReading: String? = null,
    val observesReleasedClutch: Boolean = false,
    val home: Boolean = false,
    val setHome: Boolean = false,
    val readSite: Boolean = false,
    val writeSite: Boolean = false,
    val readTime: Boolean = false,
    val writeTime: Boolean = false,
    val siteUsesLocalConfiguration: Boolean = false
)

data class RemoteMountUsbDeviceTelemetry(
    val deviceId: Int,
    val label: String,
    val vendorId: Int = 0,
    val productId: Int = 0
)

data class RemoteMountBluetoothDeviceTelemetry(
    val address: String,
    val label: String
)

data class RemotePrecisionGotoTelemetry(
    val phase: String = "IDLE",
    val targetName: String = "",
    val iteration: Int = 0,
    val maxIterations: Int = 5,
    val errorArcmin: Double? = null,
    val solvedRaHours: Double? = null,
    val solvedDecDeg: Double? = null,
    val message: String = ""
)

data class RemoteMountTelemetry(
    val state: String? = null,
    val motion: String = "IDLE",
    val motionLabel: String = "",
    val showsGlobalStop: Boolean? = null,
    val connectionMessage: String = "",
    val moveStatus: String = "",
    val manualDirection: String? = null,
    val focusPosition: Int? = null,
    val trackingEnabled: Boolean? = null,
    val trackingRate: String? = null,
    val slewRate: String? = null,
    val busy: Boolean = false,
    val raHours: Double? = null,
    val decDegrees: Double? = null,
    val siteLatitudeDeg: Double? = null,
    val siteLongitudeDeg: Double? = null,
    val host: String? = null,
    val port: String? = null,
    val transport: String? = null,
    val protocol: String? = null,
    val accessMode: String? = null,
    val synScanHost: String? = null,
    val synScanPort: String? = null,
    val skyWatcherMode: String? = null,
    val usbDeviceId: Int? = null,
    val baudRate: String? = null,
    val bluetoothAddress: String? = null,
    val detectedInfo: String? = null,
    val timeEpochMillis: Long? = null,
    val usbDevices: List<RemoteMountUsbDeviceTelemetry> = emptyList(),
    val bluetoothDevices: List<RemoteMountBluetoothDeviceTelemetry> = emptyList(),
    val auxiliary: com.indigo.mobileobservatory.ui.model.AuxiliaryPointingUi? = null,
    val auxiliaryProgress: com.indigo.mobileobservatory.ui.model.AuxiliaryProgressUi? = null,
    val precisionGoto: RemotePrecisionGotoTelemetry = RemotePrecisionGotoTelemetry(),
    val capabilities: RemoteMountCapabilities? = null,
    val canSolarSweep: Boolean = false
) {
    val isConnected: Boolean get() = state.equals("connected", ignoreCase = true)
}

data class RemoteFocuserInfoTelemetry(
    val name: String = "",
    val minPosition: Int = 0,
    val maxPosition: Int = 0,
    val maxStep: Int = 0,
    val stepSize: Int = 0,
    val fineStep: Int = 1,
    val coarseStep: Int = 5,
    val direction: Int = 0,
    val backlashSteps: Int = 0,
    val backlashDirection: Int = 0
)

data class RemoteFocuserTelemetry(
    val connected: Boolean = false,
    val position: Int? = null,
    val moving: Boolean = false,
    val temperatureC: Float? = null,
    val info: RemoteFocuserInfoTelemetry? = null,
    val defaults: RemoteFocuserDefaultsTelemetry? = null
)

data class RemoteFocuserDefaultsTelemetry(
    val fineStep: Int = 10,
    val coarseStep: Int = 50,
    val maxStep: Int? = null,
    val direction: Int = 0,
    val backlashSteps: Int = 0,
    val backlashDirection: Int = 0
)

data class RemoteSequenceRowTelemetry(
    val exposureSeconds: Double,
    val gain: Int,
    val count: Int,
    val filterName: String? = null,
    val offset: Int = -1,
    val binX: Int = 1,
    val binY: Int = 1,
    val imageType: String = "LIGHT",
    val enabled: Boolean = true
)

data class RemoteSequenceTargetTelemetry(
    val name: String,
    val raHours: Double,
    val decDegrees: Double,
    val positionAngleDeg: Double = 0.0,
    val enabled: Boolean = true,
    val panelNumber: Int? = null,
    val panelRow: Int? = null,
    val panelColumn: Int? = null,
    val mosaicRows: Int? = null,
    val mosaicColumns: Int? = null,
    val overlapPercent: Int? = null,
    val mosaicPlanName: String? = null,
    val mosaicTraversal: String? = null,
    val mosaicStartCorner: String? = null,
    val mosaicCenterRaHours: Double? = null,
    val mosaicCenterDecDeg: Double? = null,
    val rows: List<RemoteSequenceRowTelemetry> = emptyList(),
    val loopExposures: Boolean = false,
    val loopCount: Int = 1
)

data class RemoteSequenceTelemetry(
    val phase: String = "idle",
    val message: String? = null,
    val framesDone: Int = 0,
    val plannedFrames: Int? = null,
    val mode: String? = null,
    val revision: Int? = null,
    val locked: Boolean = false,
    val requiresSkip: Boolean = false,
    val title: String? = null,
    val planTitle: String? = null,
    val raHours: Double? = null,
    val decDegrees: Double? = null,
    val exposureSeconds: Double? = null,
    val gain: Int? = null,
    val count: Int? = null,
    val rows: List<RemoteSequenceRowTelemetry> = emptyList(),
    val positionAngleDeg: Double = 0.0,
    val coolToC: Double? = null,
    val slewBefore: Boolean = false,
    val centerBefore: Boolean = false,
    val guideBefore: Boolean = false,
    val autofocusBefore: Boolean = false,
    val rotateBefore: Boolean = false,
    val ditherEvery: Int? = null,
    val ditherPixels: Double = 3.0,
    val altitudeEndDeg: Double? = null,
    val endStopGuide: Boolean = false,
    val endWarm: Boolean = false,
    val endStopTracking: Boolean = false,
    val endGoHome: Boolean = false,
    val endCloseCover: Boolean = false,
    val respectSiteHorizon: Boolean = false,
    val targets: List<RemoteSequenceTargetTelemetry> = emptyList(),
    val templates: List<String> = emptyList(),
    val setTemplates: List<String> = emptyList(),
    val savedTargets: List<String> = emptyList(),
    val centerPolicy: com.indigo.mobileobservatory.sequence.SequenceCenterPolicy? =
        com.indigo.mobileobservatory.sequence.SequenceCenterPolicy.LEGACY
)

data class RemoteStackTelemetry(
    val phase: String = "empty",
    val target: String = "DEEP_SKY",
    val received: Long = 0,
    val accepted: Long = 0,
    val rejected: Long = 0,
    val dropped: Long = 0,
    val exposureSeconds: Double = 0.0,
    val stars: Int = 0,
    val rmsPixels: Double = 0.0,
    val rotationDegrees: Double = 0.0,
    val processingMs: Double = 0.0,
    val reason: String = ""
)

data class RemoteGuidePoint(
    val timestampMs: Long,
    val raErrorPx: Float,
    val decErrorPx: Float
)

data class RemoteGuideStarTelemetry(
    val x: Float,
    val y: Float,
    val snr: Float = 0f,
    val radiusPx: Float? = null,
    val saturated: Boolean = false
)

data class RemoteGuideCalibrationTelemetry(
    val eastXPerMs: Float = 0f,
    val eastYPerMs: Float = 0f,
    val northXPerMs: Float = 0f,
    val northYPerMs: Float = 0f,
    val pulseMs: Int = 0,
    val eastSteps: Int = 0,
    val northSteps: Int = 0,
    val eastTravelPx: Float = 0f,
    val northTravelPx: Float = 0f,
    val raBacklashMs: Int = 0,
    val decBacklashMs: Int = 0,
    val fitResidualPx: Float = 0f,
    val raReturnResidualPx: Float = 0f,
    val decReturnResidualPx: Float = 0f,
    val eastRatePxPerSec: Float = 0f,
    val northRatePxPerSec: Float = 0f,
    val advisories: List<String> = emptyList()
)

data class RemoteGuideFilterParametersTelemetry(
    val hysteresis: Double = 0.1,
    val slopeWeight: Double = 5.0,
    val fastSwitch: Boolean = true,
    val predictionGain: Double = 0.5,
    val periodSeconds: Double = 200.0,
    val estimatePeriod: Boolean = true,
    val exposureFactor: Double = 2.0
)

data class RemoteGuideGeometryTelemetry(
    val pixelSizeUm: Float,
    val widthPx: Int,
    val heightPx: Int,
    val binning: Int = 1,
    val deviceId: String = "",
    val axisPixelX: Double? = null,
    val axisPixelY: Double? = null,
    val axisKnown: Boolean = false
)

data class RemoteGuideTelemetry(
    val connected: Boolean = false,
    val running: Boolean = false,
    val calibrating: Boolean = false,
    val locked: Boolean = false,
    val exposing: Boolean = false,
    val exposureRequested: Boolean = false,
    val status: String = "",
    val exposureUs: Float? = null,
    val gain: Float? = null,
    val gainCapability: RemoteGainCapabilityState? = null,
    val pixelFormat: String? = null,
    val supportedPixelFormats: List<String> = emptyList(),
    val readoutMode: String = "NORMAL",
    val supportedReadoutModes: List<String> = emptyList(),
    val nativeReadoutModes: List<RemoteNativeReadoutMode> = emptyList(),
    val nativeReadoutModeId: String? = null,
    val calibrationSteps: Int = 12,
    val calibrationDistancePx: Float = 25f,
    val calibrationPulseMs: Int = 1200,
    val rateSidereal: Float = 0.5f,
    val backlashEnabled: Boolean = true,
    val focalLengthMm: Float = 0f,
    val algorithm: String = "HYSTERESIS",
    val decAlgorithm: String = "RESIST_SWITCH",
    val raAggressiveness: Float = 0.7f,
    val decAggressiveness: Float = 1f,
    val minMovePx: Float = 0.2f,
    val decMinMovePx: Float = 0.2f,
    val filterParameters: RemoteGuideFilterParametersTelemetry = RemoteGuideFilterParametersTelemetry(),
    val decFilterParameters: RemoteGuideFilterParametersTelemetry = RemoteGuideFilterParametersTelemetry(),
    val multiStarEnabled: Boolean = true,
    val reverseRa: Boolean = false,
    val reverseDec: Boolean = false,
    val geometry: RemoteGuideGeometryTelemetry? = null,
    val calibrationState: String = "IDLE",
    val calibration: RemoteGuideCalibrationTelemetry? = null,
    val stars: List<RemoteGuideStarTelemetry> = emptyList(),
    val referenceStars: List<RemoteGuideStarTelemetry> = emptyList(),
    val primaryStar: RemoteGuideStarTelemetry? = null,
    val raRmsPx: Float = 0f,
    val decRmsPx: Float = 0f,
    val totalRmsPx: Float = 0f,
    val history: List<RemoteGuidePoint> = emptyList()
)

data class RemoteFilterWheelTelemetry(
    val connected: Boolean = false,
    val name: String? = null,
    val slotCount: Int = 0,
    val position: Int = -2,
    val slotNames: List<String> = emptyList(),
    val moving: Boolean = false,
    val bidirectional: Boolean = true
)

data class RemoteCoverTelemetry(
    val connected: Boolean = false,
    val deviceInfo: String? = null,
    val coverState: String = "NOT_PRESENT",
    val calibratorState: String = "NOT_PRESENT",
    val brightness: Int = 0,
    val maxBrightness: Int = 0,
    val defaults: RemoteCoverDefaultsTelemetry? = null
)

data class RemoteCoverDefaultsTelemetry(
    val openAngle: Int = 180,
    val closedAngle: Int = 0,
    val workingAngle: Int = 180,
    val brightness: Int? = null
)

data class RemoteRotatorTelemetry(
    val connected: Boolean = false,
    val deviceInfo: String? = null,
    val angleDegrees: Double = 0.0,
    val positionSteps: Int = 0,
    val moving: Boolean = false,
    val stepsPerDegree: Int = 0,
    val stepsPerDegreeFromBoard: Boolean = false,
    val supportsStepConfiguration: Boolean = false,
    val reversed: Boolean = false,
    val hold: Boolean = false,
    val supportsHold: Boolean = false
)

data class RemotePowerOutputTelemetry(
    val kind: String,
    val index: Int,
    val commandAddress: Int
)

data class RemoteDewHeaterCapabilityTelemetry(
    val index: Int,
    val commandAddress: Int,
    val supportedModes: List<String> = emptyList(),
    val supportsEnabledSwitch: Boolean = true,
    val manualOutputMaximum: Int = 100
)

data class RemotePowerBoxCapabilitiesTelemetry(
    val identity: String = "",
    val firmware: Int = 0,
    val dcOutputs: List<RemotePowerOutputTelemetry> = emptyList(),
    val usbMasterOutput: RemotePowerOutputTelemetry? = null,
    val usbOutputs: List<RemotePowerOutputTelemetry> = emptyList(),
    val dewHeaters: List<RemoteDewHeaterCapabilityTelemetry> = emptyList(),
    val hasAmbientSensor: Boolean = false,
    val hasDeviceTemperatureSensor: Boolean = false,
    val canControlOutputs: Boolean = false
)

data class RemoteDewHeaterStateTelemetry(
    val enabled: Boolean = false,
    val mode: String? = null,
    val outputValue: Double = 0.0
)

data class RemotePowerBoxTelemetryState(
    val statusFormat: String = "EXTENDED",
    val dcOutputs: List<Boolean> = emptyList(),
    val usbMasterEnabled: Boolean? = null,
    val usbOutputs: List<Boolean> = emptyList(),
    val usbControlCount: Int = 0,
    val dewHeaters: List<RemoteDewHeaterStateTelemetry> = emptyList(),
    val ambientSensorAttached: Boolean = false,
    val deviceTemperatureSensorAttached: Boolean = false,
    val deviceTemperatureC: Double? = null,
    val ambientTemperatureC: Double? = null,
    val humidityPercent: Double? = null,
    val dewPointC: Double? = null,
    val inputVoltageV: Double? = null,
    val outputCurrentA: Double? = null,
    val outputPowerW: Double? = null
)

data class RemotePowerBoxTelemetry(
    val connected: Boolean = false,
    val capabilities: RemotePowerBoxCapabilitiesTelemetry? = null,
    val telemetry: RemotePowerBoxTelemetryState? = null,
    val interfaceNames: Map<String, String> = emptyMap()
)

data class RemoteEnvironmentTelemetry(
    val heaterSupported: Boolean = false,
    val heaterLevel: Int = 0,
    val heaterMaxLevel: Int = 0,
    val fanSupported: Boolean = false,
    val fanLevel: Int = 0,
    val fanMaxLevel: Int = 0
)

data class RemoteAccessoriesTelemetry(
    val filterWheel: RemoteFilterWheelTelemetry = RemoteFilterWheelTelemetry(),
    val cover: RemoteCoverTelemetry = RemoteCoverTelemetry(),
    val rotator: RemoteRotatorTelemetry = RemoteRotatorTelemetry(),
    val powerBox: RemotePowerBoxTelemetry = RemotePowerBoxTelemetry(),
    val environment: RemoteEnvironmentTelemetry = RemoteEnvironmentTelemetry()
)

data class RemoteCaptureTelemetry(
    val targetName: String? = null,
    val calibration: String? = null,
    val captureFormat: String = "JPG",
    val recordFormat: String = "MP4"
)

data class RemoteCameraDeviceTelemetry(
    val index: Int,
    val name: String,
    val serialNumber: String,
    val brand: String = "TOUPCAM"
)

data class RemoteAccessoryDeviceTelemetry(
    val name: String,
    val type: String,
    val usbDeviceId: Int,
    val serialRoles: List<String>? = null,
    val probing: Boolean = false
)

data class RemoteDevicesTelemetry(
    val mainCameras: List<RemoteCameraDeviceTelemetry> = emptyList(),
    val guideCameras: List<RemoteCameraDeviceTelemetry> = emptyList(),
    val accessories: List<RemoteAccessoryDeviceTelemetry> = emptyList()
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
    val contentRevision: String? = null
)

data class RemoteMediaImportResult(
    val fileId: String?,
    val name: String,
    val scope: String,
    val size: Long
)

data class RemoteFileListState(
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val scope: String? = null,
    val query: String = "",
    val offset: Int = 0,
    val limit: Int = 0,
    val total: Int = 0,
    val files: List<RemoteFileEntry> = emptyList(),
    val error: String? = null
)

enum class RemoteFileTransferPhase {
    DOWNLOADING,
    READY,
    FAILED
}

data class RemoteFileTransfer(
    val fileId: String,
    val name: String,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val phase: RemoteFileTransferPhase = RemoteFileTransferPhase.DOWNLOADING,
    val localPath: String? = null,
    val message: String? = null
)

data class RemotePowerTelemetry(
    val batteryPercent: Int? = null,
    val externalPower: Boolean = false,
    val batteryOptimized: Boolean = false,
    val thermalStatus: Int = 0,
    val imageFps: Double = 0.0
)

data class RemoteFramesTelemetry(
    val main: Long = 0,
    val stack: Long = 0,
    val guide: Long = 0,
    val preferred: String = "main"
) {
    val preferredKind: String get() = if (preferred == "stack" && stack > 0) "stack" else "main"
    val preferredSequence: Long get() = if (preferredKind == "stack") stack else main
}

data class RemoteClientState(
    val phase: RemoteClientPhase = RemoteClientPhase.STOPPED,
    val hostAddress: String? = null,
    val protocolVersion: Int? = null,
    val minimumClientVersion: Int? = null,
    val role: RemoteSessionRole? = null,
    val controlHeld: Boolean = false,
    val controlEpoch: Long = 0L,
    val isController: Boolean = false,
    val controlExpiresAt: String? = null,
    val capabilities: Set<String> = emptySet(),
    val host: RemoteHostTelemetry = RemoteHostTelemetry(),
    val camera: RemoteCameraTelemetry = RemoteCameraTelemetry(),
    val mount: RemoteMountTelemetry = RemoteMountTelemetry(),
    val focuser: RemoteFocuserTelemetry = RemoteFocuserTelemetry(),
    val guide: RemoteGuideTelemetry = RemoteGuideTelemetry(),
    val sequence: RemoteSequenceTelemetry = RemoteSequenceTelemetry(),
    val stack: RemoteStackTelemetry = RemoteStackTelemetry(),
    val accessories: RemoteAccessoriesTelemetry = RemoteAccessoriesTelemetry(),
    val capture: RemoteCaptureTelemetry = RemoteCaptureTelemetry(),
    val recording: RemoteRecordingTelemetry = RemoteRecordingTelemetry(),
    val autofocus: RemoteAutofocusTelemetry = RemoteAutofocusTelemetry(),
    val planetTracking: RemotePlanetTrackingTelemetry = RemotePlanetTrackingTelemetry(),
    val solveCapture: RemoteSolveCaptureTelemetry = RemoteSolveCaptureTelemetry(),
    val power: RemotePowerTelemetry = RemotePowerTelemetry(),
    val frames: RemoteFramesTelemetry = RemoteFramesTelemetry(),
    val devices: RemoteDevicesTelemetry = RemoteDevicesTelemetry(),
    val statusMessage: String? = null,
    val message: String? = null,
    val lastUpdatedAtMs: Long? = null
) {
    val isRemoteActive: Boolean
        get() = phase == RemoteClientPhase.CONNECTED || phase == RemoteClientPhase.RECONNECTING

    // Compatibility projections used by the existing remote settings summary.
    val hostPhase: String? get() = host.phase
    val cameraName: String? get() = camera.name
    val cameraState: String? get() = camera.state
    val sequenceTitle: String? get() = sequence.title
    val sequencePhase: String? get() = sequence.phase
    val sequenceDone: Int get() = sequence.framesDone
    val sequencePlanned: Int get() = sequence.plannedFrames ?: 0
    val clients: Int get() = host.clients
}

data class RemotePreviewFrame(
    val kind: String,
    val sequence: Long,
    val bitmap: Bitmap,
    val receivedAtMs: Long
)

data class RemoteCommandFeedback(
    val success: Boolean,
    val commandType: String,
    val message: String,
    val atMs: Long = System.currentTimeMillis()
)
