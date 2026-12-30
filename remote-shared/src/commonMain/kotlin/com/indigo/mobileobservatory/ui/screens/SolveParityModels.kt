package com.indigo.mobileobservatory.ui.screens

import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.astro.SensorSpec
import com.indigo.mobileobservatory.ui.components.formatDec
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.components.formatRa

enum class PlateSolvePageTitle { PLATE_SOLVE, CURRENT_FRAME }

enum class PlateSolveDatabaseKind { D20, D50 }

enum class PlateSolveAccessNotice { VIEW_ONLY, FEATURE_UNAVAILABLE }

enum class PlateSolveSourceMode { CURRENT_FRAME, LIBRARY_IMAGE, DEVICE_FILE }

enum class PlateSolveRunLabel { SOLVE, CAPTURE_AND_SOLVE }

enum class SolveResultField {
    RA, DEC, CENTER, FIELD, ROTATION, SCALE, RESIDUAL, MEASURED_FOCAL, SOLVED_FOCAL, WCS
}

data class SolveResultLineUi(val field: SolveResultField, val value: String)

data class SolveOpticsUi(
    val focalLengthText: String,
    val onFocalLengthChange: (String) -> Unit,
    val pixelSizeText: String,
    val onPixelSizeChange: (String) -> Unit,
    val selectedSensorId: String,
    val onSensorSelected: (SensorSpec) -> Unit,
    val sensors: List<SensorSpec>,
    val computedFovHeightDeg: Double?,
    val enabled: Boolean = true,
    val automaticSensor: SensorSpec? = null
)

data class PlateSolveDatabaseUi(
    val selected: PlateSolveDatabaseKind,
    val installed: Boolean,
    val installedKind: PlateSolveDatabaseKind? = null,
    val installedFileCount: Int = 0,
    val installedBytesText: String = "",
    val selectedDownloadSize: String = "",
    val downloading: Boolean = false,
    val downloadFraction: Float? = null,
    val downloadMessage: String = "",
    val downloadBytesText: String? = null
)

data class PlateSolveSourceUi(
    val mode: PlateSolveSourceMode = PlateSolveSourceMode.LIBRARY_IMAGE,
    val supportsCurrentFrame: Boolean = false,
    val currentFrameAvailable: Boolean = false,
    val currentFrameLabel: String? = null,
    val supportsDeviceFile: Boolean = false,
    val hostBacked: Boolean = false,
    val fileName: String? = null,
    val hintText: String? = null,
    val loading: Boolean = false,
    val enabled: Boolean = true,
    val onChooseCurrentFrame: () -> Unit = {},
    val onOpenImageLibrary: () -> Unit = {},
    val onOpenDeviceFile: () -> Unit = {},
    val auxiliaryCamera: String? = null,
    val auxiliarySelected: Boolean = false,
    val onChooseAuxiliary: (() -> Unit)? = null
)

data class PlateSolveResultUi(
    val success: Boolean,
    val status: String? = null,
    val message: String? = null,
    val elapsedMs: Long = 0L,
    val showMetrics: Boolean = false,
    val matchedStars: Int = 0,
    val confidenceText: String? = null,
    val lines: List<SolveResultLineUi> = emptyList(),
    val log: String = "",
    val framingAvailable: Boolean = false,
    val primaryEstimate: com.indigo.mobileobservatory.ui.model.PrimaryEstimateUi? = null,
    val auxiliary: Boolean = false
)

data class PlateSolveDeviceHintsUi(
    val width: Int,
    val height: Int,
    val binning: Int,
    val instrumentName: String? = null
)

data class PlateSolvePageUi(
    val title: PlateSolvePageTitle = PlateSolvePageTitle.PLATE_SOLVE,
    val embedded: Boolean = false,
    val source: PlateSolveSourceUi,
    val database: PlateSolveDatabaseUi? = null,
    val optics: SolveOpticsUi,
    val mountCoordinates: String? = null,
    val useMountHint: Boolean = false,
    val mountHintEditable: Boolean = true,
    val searchRadiusText: String? = null,
    val showBlindFallback: Boolean = false,
    val blindFallback: Boolean = false,
    val solving: Boolean = false,
    val canSolve: Boolean = false,
    val runLabel: PlateSolveRunLabel = PlateSolveRunLabel.SOLVE,
    val readOnly: Boolean = false,
    val readOnlyReason: String? = null,
    val accessNotice: PlateSolveAccessNotice? = null,
    val error: String? = null,
    val result: PlateSolveResultUi? = null,
    val deviceHints: PlateSolveDeviceHintsUi? = null,
    val progress: Float? = null
)

data class PlateSolvePageActions(
    val onBack: () -> Unit,
    val onSelectDatabase: (PlateSolveDatabaseKind) -> Unit = {},
    val onDownloadDatabase: () -> Unit = {},
    val onCancelDownload: () -> Unit = {},
    val onDeleteDatabase: () -> Unit = {},
    val onSearchRadiusChange: (String) -> Unit = {},
    val onBlindFallbackChange: (Boolean) -> Unit = {},
    val onMountHintChange: (Boolean) -> Unit = {},
    val onSolve: () -> Unit = {},
    val onStop: (() -> Unit)? = null,
    val onOpenFraming: (() -> Unit)? = null
)

fun plateSolveRunEnabled(
    canControl: Boolean,
    hasSource: Boolean,
    paramsValid: Boolean = true
): Boolean = canControl && hasSource && paramsValid

fun parsePlateSolveSearchRadiusDeg(text: String): Double? =
    text.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it in 1.0..180.0 }

data class PlateSolveFrameGeometry(
    val widthPx: Int,
    val heightPx: Int,
    val binning: Int
)

fun resolveRemoteCurrentFrameGeometry(
    sensorWidth: Int,
    sensorHeight: Int,
    appBinning: Int,
    fallbackWidth: Int,
    fallbackHeight: Int,
    fallbackBinning: Int
): PlateSolveFrameGeometry {
    val bin = appBinning.coerceAtLeast(1)
    if (sensorWidth > 0 && sensorHeight > 0) {
        return PlateSolveFrameGeometry(
            widthPx = (sensorWidth / bin).coerceAtLeast(1),
            heightPx = (sensorHeight / bin).coerceAtLeast(1),
            binning = bin
        )
    }
    return PlateSolveFrameGeometry(
        widthPx = fallbackWidth.coerceAtLeast(0),
        heightPx = fallbackHeight.coerceAtLeast(0),
        binning = fallbackBinning.coerceAtLeast(1)
    )
}

fun resolveInitialPlateSolveSourceMode(
    requestCurrentFrame: Boolean,
    hasInitialFile: Boolean,
    canCaptureCurrentFrame: Boolean
): PlateSolveSourceMode = when {
    requestCurrentFrame -> PlateSolveSourceMode.CURRENT_FRAME
    hasInitialFile -> PlateSolveSourceMode.LIBRARY_IMAGE
    canCaptureCurrentFrame -> PlateSolveSourceMode.CURRENT_FRAME
    else -> PlateSolveSourceMode.LIBRARY_IMAGE
}

fun buildPlateSolveResultUi(
    success: Boolean,
    status: String? = null,
    message: String? = null,
    elapsedMs: Long = 0L,
    matchedStars: Int = 0,
    confidence: Double? = null,
    raDeg: Double? = null,
    decDeg: Double? = null,
    raHms: String? = null,
    decDms: String? = null,
    fovWidthDeg: Double? = null,
    fovHeightDeg: Double? = null,
    rotationDeg: Double? = null,
    arcsecPerPixel: Double? = null,
    rmsResidualDeg: Double? = null,
    measuredFocalLengthMm: Double? = null,
    wcsHeaderPath: String? = null,
    log: String = "",
    framingAvailable: Boolean = false
): PlateSolveResultUi {
    val lines = buildList {
        if (success) {
            val raText = raHms ?: raDeg?.let { formatRa(it / 15.0) }
            if (raText != null || raDeg != null) {
                val degText = raDeg?.let { "  (${formatDecimal(it, 6)}°)" }.orEmpty()
                add(SolveResultLineUi(SolveResultField.RA, "${raText ?: "--"}$degText"))
            }
            val decText = decDms ?: decDeg?.let(::formatDec)
            if (decText != null || decDeg != null) {
                val degText = decDeg?.let { "  (${formatDecimal(it, 6)}°)" }.orEmpty()
                add(SolveResultLineUi(SolveResultField.DEC, "${decText ?: "--"}$degText"))
            }
            if (fovWidthDeg != null || fovHeightDeg != null) {
                add(
                    SolveResultLineUi(
                        SolveResultField.FIELD,
                        "${fovWidthDeg?.let { formatDecimal(it, 3) } ?: "--"}° × " +
                            "${fovHeightDeg?.let { formatDecimal(it, 3) } ?: "--"}°"
                    )
                )
            }
            arcsecPerPixel?.let {
                add(SolveResultLineUi(SolveResultField.SCALE, "${formatDecimal(it, 2)}″/px"))
            }
            measuredFocalLengthMm?.let {
                add(SolveResultLineUi(SolveResultField.SOLVED_FOCAL, "${formatDecimal(it, 1)} mm"))
            }
            rotationDeg?.let {
                add(SolveResultLineUi(SolveResultField.ROTATION, "${formatDecimal(it, 2)}°"))
            }
            rmsResidualDeg?.let {
                add(SolveResultLineUi(SolveResultField.RESIDUAL, "${formatDecimal(it * 3600.0, 2)}″"))
            }
            wcsHeaderPath?.takeIf(String::isNotBlank)?.let {
                add(SolveResultLineUi(SolveResultField.WCS, it))
            }
        }
    }
    return PlateSolveResultUi(
        success = success,
        status = status,
        message = message,
        elapsedMs = elapsedMs,
        showMetrics = true,
        matchedStars = matchedStars,
        confidenceText = confidence?.takeIf { it.isFinite() && it in 0.0..1.0 }
            ?.let { "${formatDecimal(it * 100.0, 0)}%" },
        lines = lines,
        log = log,
        framingAvailable = framingAvailable && success
    )
}

fun polarWorkflowActionLabel(
    taskBusy: Boolean,
    hasAdjustment: Boolean,
    automaticRefresh: Boolean,
    allPointsComplete: Boolean,
    canResume: Boolean,
    hasAnySample: Boolean
): PolarActionLabel = when {
    taskBusy -> PolarActionLabel.RUNNING
    hasAdjustment && !automaticRefresh -> PolarActionLabel.REFRESH_ONCE
    hasAdjustment -> PolarActionLabel.START_ADJUSTMENT
    allPointsComplete -> PolarActionLabel.RESTART
    !canResume && hasAnySample -> PolarActionLabel.RESTART
    hasAnySample -> PolarActionLabel.CONTINUE
    else -> PolarActionLabel.RUN_TPPA
}

fun polarSampleBlindRetryAvailable(
    phase: PolarSamplePhaseUi,
    failedPhase: PolarSamplePhaseUi?,
    advice: PolarSampleAdviceUi?
): Boolean = phase == PolarSamplePhaseUi.FAILED &&
    failedPhase == PolarSamplePhaseUi.SOLVING &&
    advice != PolarSampleAdviceUi.OPTICS &&
    advice != PolarSampleAdviceUi.DATABASE

enum class PolarPageTitle { THREE_POINT, POLAR_ALIGNMENT }

enum class PolarActionLabel {
    START_AUTO, START_ADJUSTMENT, REFRESH_ONCE, START_UPDATES,
    CONTINUE, RESTART, RUN_TPPA, RUNNING
}

enum class PolarStopLabel { STOP, ABANDON_SOLVE_RETRY, STOP_ALIGNMENT }

enum class PolarResetLabel { START_AGAIN_HERE, CLEAR_SAMPLES }

enum class PolarToleranceLabel { DEFAULT, ADJUSTMENT }

enum class PolarSamplePhaseUi { EMPTY, CAPTURING, SOLVING, COMPLETE, FAILED, CANCELLED }

enum class PolarSampleAdviceUi { CAPTURE, OPTICS, STARS, DATABASE, TIMEOUT, SOLVE }

enum class PolarWarningKind { DECLINATION_SPREAD, INITIAL_LARGE, INITIAL_HUGE, NEAR_EAST_WEST }

data class PolarResultWarningUi(val kind: PolarWarningKind, val value: String? = null)

data class PolarStatusBannerUi(
    val statusText: String,
    val stopEnabled: Boolean,
    val onStop: () -> Unit
)

data class PolarExposureUi(
    val seconds: String,
    val onSecondsChange: (String) -> Unit,
    val minimumUs: Float,
    val maximumUs: Float,
    val connected: Boolean,
    val busy: Boolean,
    val captureEnabled: Boolean = true,
    val onCapture: () -> Unit = {}
)

data class PolarProgressUi(
    val completedSamples: Int,
    val monochromePreview: Boolean? = null,
    val onMonochromeChange: ((Boolean) -> Unit)? = null
)

data class PolarRefreshUi(
    val automatic: Boolean,
    val enabled: Boolean = true,
    val onMode: (Boolean) -> Unit
)

data class PolarErrorUi(
    val message: String,
    val openSettings: Boolean = false,
    val onOpenSettings: () -> Unit = {}
)

data class PolarRetryUi(
    val actionsEnabled: Boolean,
    val showRecapture: Boolean,
    val canSelect: Boolean,
    val onRetrySolve: () -> Unit,
    val onRecapture: () -> Unit,
    val onSelect: () -> Unit
)

data class PolarPrimaryActionUi(
    val label: PolarActionLabel,
    val enabled: Boolean,
    val requiresConfirmation: Boolean = false,
    val confirmationDistance: String = "",
    val onClick: () -> Unit
)

data class PolarNextPointUi(val enabled: Boolean, val onClick: () -> Unit)

data class PolarStopActionUi(
    val label: PolarStopLabel,
    val enabled: Boolean,
    val visible: Boolean = true,
    val onClick: () -> Unit
)

data class PolarResetUi(
    val label: PolarResetLabel,
    val visible: Boolean,
    val enabled: Boolean,
    val onClick: () -> Unit
)

data class PolarSiteSettingsUi(
    val latitudeText: String,
    val onLatitudeChange: (String) -> Unit,
    val longitudeText: String,
    val onLongitudeChange: (String) -> Unit,
    val elevationText: String,
    val onElevationChange: (String) -> Unit,
    val temperatureText: String,
    val onTemperatureChange: (String) -> Unit,
    val pressureText: String,
    val onPressureChange: (String) -> Unit,
    val refractionAdjustment: Boolean,
    val onRefractionChange: (Boolean) -> Unit,
    val enabled: Boolean,
    val phoneSiteText: String? = null,
    val mountSiteText: String? = null,
    val siteMismatchText: String? = null,
    val mountBusy: Boolean = false,
    val onPhoneGps: () -> Unit = {},
    val onReadMountSite: () -> Unit = {},
    val mountSiteAvailable: Boolean = false,
    val onUseMountSite: () -> Unit = {},
    val phoneSiteAvailable: Boolean = false,
    val onSendPhoneSite: () -> Unit = {}
)

data class PolarAxisSettingsUi(
    val manualMode: Boolean,
    val onManualModeChange: (Boolean) -> Unit,
    val eastDirection: Boolean,
    val onEastDirectionChange: (Boolean) -> Unit,
    val targetDistanceText: String,
    val onTargetDistanceChange: (String) -> Unit,
    val moveRateText: String,
    val onMoveRateChange: (String) -> Unit,
    val enabled: Boolean,
    val canMoveMount: Boolean,
    val mountBusy: Boolean,
    val mountMoveStatus: String,
    val onMoveMount: () -> Unit,
    val onStopMount: () -> Unit
)

data class PolarSolveSettingsUi(
    val searchRadiusText: String,
    val onSearchRadiusChange: (String) -> Unit,
    val toleranceText: String,
    val onToleranceChange: (String) -> Unit,
    val toleranceLabel: PolarToleranceLabel = PolarToleranceLabel.DEFAULT,
    val blindFallback: Boolean,
    val onBlindFallbackChange: (Boolean) -> Unit,
    val useMountHint: Boolean,
    val onUseMountHintChange: (Boolean) -> Unit,
    val mountCoordinatesText: String? = null,
    val enabled: Boolean
)

data class PolarParametersUi(
    val visible: Boolean,
    val toggleEnabled: Boolean,
    val onToggle: () -> Unit,
    val enabled: Boolean,
    val site: PolarSiteSettingsUi,
    val optics: SolveOpticsUi,
    val axis: PolarAxisSettingsUi,
    val solve: PolarSolveSettingsUi
)

data class PolarQuickWorkflowUi(
    val enabled: Boolean,
    val busy: Boolean,
    val autoMove: Boolean,
    val showAutoMove: Boolean,
    val onAutoMoveChange: (Boolean) -> Unit,
    val showManualInstructions: Boolean,
    val latitudeText: String,
    val onLatitudeChange: (String) -> Unit,
    val longitudeText: String,
    val onLongitudeChange: (String) -> Unit,
    val siteEditable: Boolean,
    val moveControlsVisible: Boolean,
    val initialMove: Boolean,
    val eastDirection: Boolean,
    val onEastDirectionChange: (Boolean) -> Unit,
    val targetDistanceText: String,
    val onTargetDistanceChange: (String) -> Unit,
    val moveRateText: String,
    val onMoveRateChange: (String) -> Unit,
    val motorAvailable: Boolean,
    val mountBusy: Boolean,
    val refreshVisible: Boolean,
    val automaticRefresh: Boolean,
    val onRefreshMode: (Boolean) -> Unit,
    val toleranceVisible: Boolean,
    val toleranceText: String,
    val onToleranceChange: (String) -> Unit,
    val alignedVisible: Boolean,
    val workflowAction: PolarPrimaryActionUi? = null
)

data class PolarSampleUi(
    val index: Int,
    val phase: PolarSamplePhaseUi,
    val solving: Boolean = false,
    val available: Boolean = false,
    val solvedText: String? = null,
    val failureText: String? = null,
    val advice: PolarSampleAdviceUi? = null,
    val showBlindRetry: Boolean = false,
    val actionsVisible: Boolean = false,
    val actionsEnabled: Boolean = true,
    val selectEnabled: Boolean = true,
    val showRecapture: Boolean = false,
    val diagnostics: String? = null,
    val onViewImage: () -> Unit = {},
    val onSolve: () -> Unit = {},
    val onRecapture: () -> Unit = {},
    val onSelect: () -> Unit = {},
    val onBlindRetry: () -> Unit = {}
)

data class PolarErrorResultUi(
    val axisAzimuthText: String,
    val axisAltitudeText: String,
    val altitudeErrorText: String,
    val azimuthErrorText: String,
    val totalErrorText: String,
    val initialErrorText: String? = null,
    val warnings: List<PolarResultWarningUi> = emptyList(),
    val qualityWarning: Boolean = false
)

data class PolarSamplesUi(
    val showToggle: Boolean = true,
    val initiallyExpanded: Boolean = false,
    val toggleEnabled: Boolean = true,
    val cards: List<PolarSampleUi> = emptyList(),
    val showCalculate: Boolean = false,
    val calculateEnabled: Boolean = false,
    val onCalculate: () -> Unit = {},
    val detailResult: PolarErrorResultUi? = null
)

data class PolarSolveSummaryUi(
    val status: String,
    val message: String? = null,
    val matchedStars: Int = 0,
    val elapsedMs: Long = 0L,
    val confidenceText: String? = null,
    val centerText: String? = null,
    val fieldText: String? = null,
    val rotationText: String? = null,
    val scaleText: String? = null,
    val residualText: String? = null,
    val measuredFocalText: String? = null
)

data class PolarWorkflowPageUi(
    val title: PolarPageTitle = PolarPageTitle.THREE_POINT,
    val canControl: Boolean = true,
    val readOnlyReason: String? = null,
    val failureVisible: Boolean = false,
    val resultVisible: Boolean = false,
    val settingsVisible: Boolean = false,
    val statusBanner: PolarStatusBannerUi? = null,
    val retry: PolarRetryUi? = null,
    val exposure: PolarExposureUi,
    val inlineOptics: SolveOpticsUi? = null,
    val progress: PolarProgressUi? = null,
    val refresh: PolarRefreshUi? = null,
    val error: PolarErrorUi? = null,
    val quickWorkflow: PolarQuickWorkflowUi? = null,
    val primaryAction: PolarPrimaryActionUi? = null,
    val nextPoint: PolarNextPointUi? = null,
    val stopAction: PolarStopActionUi? = null,
    val resetAction: PolarResetUi? = null,
    val parameters: PolarParametersUi? = null,
    val samples: PolarSamplesUi? = null,
    val axisResult: PolarErrorResultUi? = null,
    val solveSummary: PolarSolveSummaryUi? = null
)
