package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.R

import androidx.compose.ui.res.stringResource

import android.Manifest
import android.graphics.Bitmap
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.indigo.mobileobservatory.astrometry.AstapRunner
import com.indigo.mobileobservatory.astrometry.FitsHeaderReader
import com.indigo.mobileobservatory.astrometry.FitsSolveHintReader
import com.indigo.mobileobservatory.astrometry.FitsSolveHints
import com.indigo.mobileobservatory.astrometry.PlateSolveOptics
import com.indigo.mobileobservatory.astrometry.PlateSolveResult
import com.indigo.mobileobservatory.astrometry.ImagePlateSolver
import com.indigo.mobileobservatory.astrometry.retrySolveCapture
import com.indigo.mobileobservatory.astrometry.canRetryCapture
import com.indigo.mobileobservatory.astrometry.solveWithFallback
import com.indigo.mobileobservatory.simulation.VirtualObservatorySession
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.astro.OpticsEquipment
import com.indigo.mobileobservatory.astro.RefractionParameters
import com.indigo.mobileobservatory.camera.CameraInfo
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.mount.MountSite
import com.indigo.mobileobservatory.permissions.AppSettingsNavigator
import com.indigo.mobileobservatory.polar.ContinuousPolarErrorEstimator
import com.indigo.mobileobservatory.polar.CorrectionFieldInfo
import com.indigo.mobileobservatory.polar.PolarAlignmentCalculator
import com.indigo.mobileobservatory.polar.PolarAlignmentResult
import com.indigo.mobileobservatory.polar.PolarErrorDetermination
import com.indigo.mobileobservatory.polar.PolarSolvePoint
import com.indigo.mobileobservatory.polar.PolarSample
import com.indigo.mobileobservatory.polar.PolarSamplePhase
import com.indigo.mobileobservatory.polar.PolarWorkflowTask
import com.indigo.mobileobservatory.polar.PolarSolveConfiguration
import com.indigo.mobileobservatory.polar.PolarSampleAdvice
import com.indigo.mobileobservatory.polar.PolarExposure
import com.indigo.mobileobservatory.polar.PolarSampleSession
import com.indigo.mobileobservatory.polar.PolarAdjustmentSnapshot
import com.indigo.mobileobservatory.polar.formatPolarAngle
import com.indigo.mobileobservatory.polar.runPolarAlignmentWorkflow
import com.indigo.mobileobservatory.polar.runPolarCorrectionPhase
import com.indigo.mobileobservatory.polar.RemotePolarSolveOutcome
import com.indigo.mobileobservatory.polar.RemotePolarSolveRequest
import com.indigo.mobileobservatory.polar.advice
import com.indigo.mobileobservatory.ui.viewmodel.PolarSamplesViewModel
import com.indigo.mobileobservatory.util.FileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.pow

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PolarAlignmentScreen(
    mountCoordinates: MountCoordinates? = null,
    mountSite: MountSite? = null,
    mountBusy: Boolean = false,
    mountMoveStatus: String = "",
    mountStopSignal: Long = 0L,
    cameraInfo: CameraInfo? = null,
    cameraFrameHints: FitsSolveHints = PlateSolveOptics.cameraHints(cameraInfo),
    cameraConnected: Boolean = false,
    cameraPreviewBitmap: Bitmap? = null,
    cameraExposureUs: Float? = null,
    cameraExposureMinUs: Float = 1_000f,
    cameraExposureMaxUs: Float = 30_000_000f,
    cameraPreviewSettings: com.indigo.mobileobservatory.camera.CameraPreviewSettings = com.indigo.mobileobservatory.camera.CameraPreviewSettings(),
    solver: ImagePlateSolver? = null,
    simulation: Boolean = false,
    remoteSolve: (suspend (RemotePolarSolveRequest) -> RemotePolarSolveOutcome)? = null,
    onReadMountSite: () -> Unit = {},
    onSyncPhoneSiteToMount: (Double, Double) -> Unit = { _, _ -> },
    onMoveMountRaBy: (Double, Boolean, Double) -> Unit = { _, _, _ -> },
    onStopMountRaMove: () -> Unit = {},
    onEnsureMountTracking: suspend () -> Unit = {},
    onCaptureFits: suspend (Float) -> File? = { null },
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val sampleModel: PolarSamplesViewModel = androidx.lifecycle.viewmodel.compose.viewModel(key = if (simulation) "virtual-polar-${System.identityHashCode(solver)}" else "polar-samples")
    val sampleSession = sampleModel.session
    val samples by sampleSession.samples.collectAsStateWithPageLifecycle()
    val stopMotion = rememberUpdatedState(onStopMountRaMove)
    val workflowTask = remember(scope) { PolarWorkflowTask(scope) { stopMotion.value() } }
    val workflowBusy by workflowTask.busy.collectAsStateWithHostLifecycle()
    var importJob by remember { mutableStateOf<Job?>(null) }
    val taskBusy = workflowBusy || importJob != null
    val parametersEnabled = !taskBusy && !mountBusy
    var pendingAutomaticRefresh by remember { mutableStateOf(false) }
    var adjustmentLoopActive by remember { mutableStateOf(false) }
    fun stopTask() { pendingAutomaticRefresh = false; importJob?.cancel(); workflowTask.stop() }
    var inspectFile by remember { mutableStateOf<File?>(null) }
    val pageForeground = rememberPageForeground()
    val hostLifecycle = (LocalObservatoryHostLifecycleOwner.current ?: LocalLifecycleOwner.current).lifecycle
    DisposableEffect(workflowTask, hostLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_DESTROY) {
                pendingAutomaticRefresh = false
                workflowTask.stop()
            }
        }
        hostLifecycle.addObserver(observer)
        onDispose { hostLifecycle.removeObserver(observer); stopTask() }
    }
    LaunchedEffect(mountStopSignal) { pendingAutomaticRefresh = false; workflowTask.stop() }
    // Workspace switches retain this composition and its workflow; app background and explicit exit stop it.
    BackHandler(enabled = taskBusy && pageForeground && inspectFile == null) { stopTask(); onBack() }
    BackHandler(enabled = inspectFile != null && pageForeground) { inspectFile = null }
    val phoneLocationFailed = stringResource(R.string.phone_location_failed)
    val plateSolveFailed = stringResource(R.string.plate_solve_failed)
    val tppaFailed = stringResource(R.string.tppa_failed)
    val noCameraFrame = stringResource(R.string.no_camera_frame)
    val threeSolvesRequired = stringResource(R.string.three_solves_required)
    val runner = remember { AstapRunner(context.applicationContext) }
    val solveEngine = solver ?: runner
    val prefs = remember(simulation) { context.applicationContext.getSharedPreferences(if (simulation) "virtual_observation" else "mobile_observatory", android.content.Context.MODE_PRIVATE) }

    // The workflow runs inside a coroutine, so it needs the freshest mount readings, not the ones
    // captured when the coroutine was launched.
    val latestMountCoordinates = rememberUpdatedState(mountCoordinates)
    val latestMountBusy = rememberUpdatedState(mountBusy)

    // Restore input drafts only; an interrupted solve/movement must not resume as a valid result.
    var latitudeText by rememberSaveable { mutableStateOf(prefs.getFloat("polar_latitude_deg", if (simulation) 30f else 0f).toString()) }
    var longitudeText by rememberSaveable { mutableStateOf(prefs.getFloat("polar_longitude_deg", if (simulation) 120f else 0f).toString()) }
    var elevationText by rememberSaveable { mutableStateOf(prefs.getFloat("polar_elevation_m", 0f).toString()) }
    var temperatureText by rememberSaveable { mutableStateOf(prefs.getFloat("polar_temperature_c", 15f).toString()) }
    var pressureText by rememberSaveable { mutableStateOf(prefs.getFloat("polar_pressure_hpa", 0f).takeIf { it > 0f }?.toString() ?: "") }
    var focalLengthText by rememberSaveable { mutableStateOf(prefs.getFloat("plate_focal_length_mm", if (simulation) 200f else 0f).takeIf { it > 0f }?.toString() ?: "") }
    var pixelSizeText by rememberSaveable {
        mutableStateOf(
            prefs.getFloat("plate_pixel_size_um", 0f).takeIf { it > 0f }?.let { formatPixelSizeUm(it.toDouble()) }
                ?: ""
        )
    }
    var selectedSensorId by rememberSaveable { mutableStateOf(prefs.getString("plate_sensor_id", "") ?: "") }
    var manualMode by rememberSaveable { mutableStateOf(prefs.getBoolean("polar_manual_mode", false)) }
    var automaticRefresh by rememberSaveable { mutableStateOf(prefs.getBoolean("polar_automatic_refresh", true)) }
    var eastDirection by rememberSaveable { mutableStateOf(prefs.getBoolean("polar_east_direction", true)) }
    var targetDistanceText by rememberSaveable { mutableStateOf(prefs.getInt("polar_target_distance_deg", 10).toString()) }
    var moveRateText by rememberSaveable { mutableStateOf(prefs.getFloat("polar_move_rate_deg_sec", 3f).toString()) }
    var searchRadiusText by rememberSaveable { mutableStateOf(prefs.getFloat("polar_search_radius_deg", 30f).toString()) }
    var alignmentToleranceText by rememberSaveable { mutableStateOf(prefs.getFloat("polar_alignment_tolerance_arcmin", 0f).toString()) }
    var refractionAdjustment by rememberSaveable { mutableStateOf(prefs.getBoolean("polar_refraction_adjustment", true)) }
    var blindFallback by rememberSaveable { mutableStateOf(prefs.getBoolean("polar_blind_fallback", true)) }
    var monochromePreview by rememberSaveable { mutableStateOf(prefs.getBoolean("polar_monochrome_preview", true)) }
    val alignmentPreviewSettings = cameraPreviewSettings.copy(monochrome = monochromePreview)
    var useMountHint by rememberSaveable { mutableStateOf(prefs.getBoolean("polar_use_mount_hint", true)) }
    var selectedSlot by rememberSaveable { mutableIntStateOf(0) }
    var imagePickerSlot by rememberSaveable { mutableStateOf<Int?>(null) }
    var solvingSlot by remember { mutableStateOf<Int?>(null) }
    var runningAuto by remember { mutableStateOf(false) }
    var workflowStatus by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var exposureSeconds by rememberSaveable {
        mutableStateOf(prefs.getString("polar_exposure_seconds", if (simulation) "0.5" else null)
            ?: PolarExposure.secondsText(cameraExposureUs?.takeIf { it > 0f } ?: 5_000_000f))
    }
    val requestedExposureUs = PolarExposure.parseUs(exposureSeconds, cameraExposureMinUs, cameraExposureMaxUs)
    var locationPermissionDeniedForever by remember { mutableStateOf(false) }
    var determination by remember { mutableStateOf(sampleModel.adjustment?.determination) }
    var currentResult by remember { mutableStateOf(sampleModel.adjustment?.current) }
    var correctionField by remember { mutableStateOf<CorrectionFieldInfo?>(null) }
    var awaitingManualAdvance by remember { mutableStateOf(false) }
    var manualAdvanceRequested by remember { mutableStateOf(false) }
    var phoneSite by remember { mutableStateOf<MountSite?>(null) }
    val files = samples.take(3).map { it.file }
    val solves = samples.take(3).map { it.result }
    val solvedAt = samples.take(3).map { it.capturedAt }
    var showParameters by rememberSaveable { mutableStateOf(!prefs.contains("polar_latitude_deg") ||
        prefs.getFloat("plate_focal_length_mm", 0f) <= 0f ||
        (cameraInfo?.pixelSizeUm?.takeIf { cameraConnected && it.isFinite() && it > 0f }?.toDouble()
            ?: pixelSizeText.toDoubleOrNull() ?: 0.0) <= 0.0) }

    val connectedSensor = remember(cameraInfo, cameraConnected) {
        cameraInfo?.takeIf { cameraConnected }?.let {
            OpticsEquipment.connectedSensor(it.pixelSizeUm, it.sensorWidth, it.sensorHeight, it.name)
        }
    }
    val sensors = remember(connectedSensor) { listOfNotNull(connectedSensor) + OpticsEquipment.defaultSensors }
    val selectedSample = samples.getOrNull(selectedSlot)
    val selectedFile = selectedSample?.file
    val loadedHints by produceState<Pair<File?, FitsSolveHints>?>(null, selectedFile) {
        value = selectedFile to if (selectedFile != null) {
            withContext(Dispatchers.IO) { FitsSolveHintReader.read(selectedFile) }
        } else FitsSolveHints()
    }
    val imageHints = loadedHints?.takeIf { it.first == selectedFile }?.second ?: FitsSolveHints()
    val previewFromCamera = cameraConnected && selectedSample?.imported != true
    val automaticSensor = if (previewFromCamera) connectedSensor
        else PlateSolveOptics.imageSensor(imageHints, stringResource(R.string.solve_image_sensor))

    fun reportFailure(message: String, exposeSettings: Boolean = false) {
        error = message
        if (exposeSettings) showParameters = true
        FileLogger.w("PolarAlign", message)
    }

    fun persistSolveOptics() {
        prefs.edit().apply {
            focalLengthText.toFloatOrNull()?.takeIf { it > 0f }?.let { putFloat("plate_focal_length_mm", it) }
            pixelSizeText.toFloatOrNull()?.takeIf { it > 0f }?.let { putFloat("plate_pixel_size_um", it) }
            putString("plate_sensor_id", selectedSensorId)
        }.apply()
    }

    fun solveConfiguration(fromCamera: Boolean = true): PolarSolveConfiguration {
        val sensor = connectedSensor.takeIf { fromCamera } ?: sensors.firstOrNull { it.id == selectedSensorId }
        val typedPixel = pixelSizeText.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        val pixel = sensor?.let { pixelSizeForSensor(it, typedPixel) } ?: typedPixel
        val catalogHeight = sensor?.heightPx?.takeIf {
            sensor.id != OpticsEquipment.CUSTOM_SENSOR_ID && it > 0
        } ?: 0
        val focal = focalLengthText.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        return PolarSolveConfiguration(focal, pixel, catalogHeight, useMountHint,
            searchRadiusText.toDoubleOrNull()?.coerceIn(.1, 180.0) ?: 30.0, blindFallback)
    }

    val computedFovDeg = solveConfiguration(fromCamera = previewFromCamera)
        .fieldOfView(if (previewFromCamera) cameraFrameHints else imageHints)

    suspend fun awaitCaptureReady() {
        if (!manualMode) {
            workflowStatus = context.getString(R.string.tracking_checking)
            onEnsureMountTracking()
        }
        workflowStatus = context.getString(R.string.polar_settling)
        com.indigo.mobileobservatory.mount.awaitMountSettled(
            moving = { latestMountBusy.value },
            coordinates = { latestMountCoordinates.value })
    }

    suspend fun settledCapture(exposure: Float): File? {
        awaitCaptureReady()
        return onCaptureFits(exposure)
    }

    suspend fun executeSample(
        index: Int,
        configuration: PolarSolveConfiguration,
        exposure: Float?,
        existingFile: File?
    ): PlateSolveResult {
        val hostSolve = remoteSolve
        if (hostSolve != null) {
            return sampleSession.executeRemote(index) {
                val exposureUs = exposure ?: cameraExposureUs
                    ?: error(noCameraFrame)
                val focal = configuration.focalLengthMm
                    ?: error(context.getString(R.string.plate_solve_need_optics))
                val pixel = configuration.pixelSizeUm
                    ?: error(context.getString(R.string.plate_solve_need_optics))
                awaitCaptureReady()
                hostSolve(RemotePolarSolveRequest(
                    exposureUs = exposureUs,
                    focalLengthMm = focal,
                    pixelSizeUm = pixel,
                    searchRadiusDeg = configuration.searchRadiusDeg,
                    blindFallback = configuration.blindFallback,
                    useMountHint = configuration.useMountHint
                ))
            }
        }
        return sampleSession.execute(index,
            capture = { if (exposure != null) settledCapture(exposure) else existingFile },
            fieldOfView = { file ->
                val hints = withContext(Dispatchers.IO) { FitsSolveHintReader.read(requireNotNull(file)) }
                configuration.fieldOfView(hints)
            },
            solve = { file, fov ->
                val hint = latestMountCoordinates.value.takeIf { configuration.useMountHint }
                val activeSolver: ImagePlateSolver = when {
                    solver == null -> runner
                    solver is VirtualObservatorySession && !solver.ownsCaptureFile(file) -> runner
                    else -> solver
                }
                activeSolver.solveWithFallback(file, fov, hint, configuration.searchRadiusDeg, configuration.blindFallback)
            },
            noFrame = noCameraFrame, missingOptics = context.getString(R.string.plate_solve_need_optics),
            exposureTime = ::exposureTimeOf)
    }

    suspend fun captureSample(index: Int, configuration: PolarSolveConfiguration, exposure: Float): PlateSolveResult =
        retrySolveCapture(maxAttempts = 3, onRetry = { attempt, result ->
            workflowStatus = context.getString(R.string.solve_retry_capture, attempt, result.message)
        }) { executeSample(index, configuration, exposure, null) }

    fun publishAdjustment(solved: PolarErrorDetermination, result: PolarAlignmentResult, sample: PolarSample) {
        determination = solved
        currentResult = result
        sampleModel.adjustment = PolarAdjustmentSnapshot.create(solved, result, sample, sampleModel.adjustment)
        val plate = sample.result
        if (plate?.raDeg != null && plate.decDeg != null && sample.capturedAt != null)
            correctionField = solved.correctionFieldInfo(PolarSolvePoint(plate.raDeg, plate.decDeg, sample.capturedAt))
    }

    suspend fun correctAlignment(solved: PolarErrorDetermination, configuration: PolarSolveConfiguration, exposure: Float) {
        adjustmentLoopActive = true
        var retryAttempt = 1
        try {
        runPolarCorrectionPhase(solved, alignmentToleranceText.toDoubleOrNull() ?: 0.0,
            capture = {
                workflowStatus = context.getString(R.string.polar_correction_capturing)
                val result = executeSample(3, configuration, exposure, null)
                if (result.success && result.raDeg != null && result.decDeg != null) {
                    retryAttempt = 1
                    val at = requireNotNull(sampleSession.samples.value[3].capturedAt)
                    PolarSolvePoint(result.raDeg, result.decDeg, at)
                } else {
                    if (!result.canRetryCapture()) error(result.message)
                    workflowStatus = context.getString(R.string.solve_retry_capture, ++retryAttempt, result.message)
                    delay(1500)
                    null
                }
            },
            onEstimate = { result, _ -> publishAdjustment(solved, result, sampleSession.samples.value[3]) },
            onUnstable = { workflowStatus = context.getString(R.string.polar_estimate_unstable) },
            onWithinTolerance = { workflowStatus = context.getString(R.string.polar_tolerance_reached, formatPolarAngle(it / 60.0)) },
            seed = sampleModel.adjustment?.current ?: solved.initial,
            shouldCapture = { automaticRefresh })
        if (!automaticRefresh) workflowStatus = context.getString(R.string.polar_manual_refresh_ready)
        } finally { adjustmentLoopActive = false }
    }

    fun startAutomaticRefresh() {
        val existing = sampleModel.adjustment ?: return
        val exposure = requestedExposureUs ?: return
        if (!cameraConnected || mountBusy || taskBusy) return
        if (remoteSolve == null && !solveEngine.ready) {
            reportFailure(context.getString(R.string.database_required)); return
        }
        val configuration = solveConfiguration()
        workflowTask.start(stopMotionOnFinish = false) {
            error = null
            try { correctAlignment(existing.determination, configuration, exposure) }
            catch (cancel: CancellationException) { workflowStatus = context.getString(R.string.stopped); throw cancel }
            catch (failure: Exception) { error = failure.message ?: tppaFailed }
        }
    }

    LaunchedEffect(pendingAutomaticRefresh, taskBusy, mountBusy, cameraConnected, requestedExposureUs) {
        if (pendingAutomaticRefresh && !taskBusy && !mountBusy && cameraConnected && requestedExposureUs != null) {
            pendingAutomaticRefresh = false
            if (automaticRefresh) startAutomaticRefresh()
        }
    }

    fun runSingleSample(index: Int, recapture: Boolean, blind: Boolean = false) {
        if (taskBusy || mountBusy) return
        val exposure = requestedExposureUs
        if (recapture && exposure == null) {
            reportFailure(context.getString(R.string.polar_exposure_out_of_range, cameraExposureMinUs / 1_000_000f, cameraExposureMaxUs / 1_000_000f))
            return
        }
        if (recapture && index < 3 && index != sampleModel.positionedPoint) {
            reportFailure(context.getString(R.string.polar_recapture_current_only))
            return
        }
        if (remoteSolve == null && !solveEngine.ready) {
            reportFailure(context.getString(R.string.database_required)); return
        }
        val file = files.getOrNull(index) ?: samples.getOrNull(index)?.file
        if (!recapture && file == null) return
        if (recapture && index != sampleModel.positionedPoint || index < sampleModel.positionedPoint) sampleModel.canResume = false
        if (blind) useMountHint = false
        persistSolveOptics()
        val configuration = solveConfiguration(fromCamera = recapture)
        showParameters = false
        workflowTask.start(stopMotionOnFinish = false) {
            solvingSlot = index
            error = null
            if (index < 3) { determination = null; currentResult = null; sampleModel.adjustment = null }
            try {
                val solved = executeSample(
                    index = index,
                    configuration = configuration,
                    exposure = if (recapture || remoteSolve != null) exposure else null,
                    existingFile = if (recapture) null else file
                )
                workflowStatus = context.getString(if (solved.success) R.string.polar_point_solved else R.string.tppa_failed, index + 1)
                if (!solved.success) error = solved.message
                val previous = sampleModel.adjustment
                if (index == 3 && solved.success && previous != null) {
                    val sample = sampleSession.samples.value[3]
                    val estimate = ContinuousPolarErrorEstimator.estimate(previous.determination,
                        PolarSolvePoint(requireNotNull(solved.raDeg), requireNotNull(solved.decDeg), requireNotNull(sample.capturedAt)),
                        previous.current.azimuthErrorDeg, previous.current.altitudeErrorDeg)
                    if (estimate.success) publishAdjustment(previous.determination,
                        previous.determination.resultForResidual(estimate.azimuthErrorDeg, estimate.altitudeErrorDeg), sample)
                    else workflowStatus = context.getString(R.string.polar_estimate_unstable)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { error = failure.message ?: plateSolveFailed }
            finally { solvingSlot = null }
        }
    }

    LaunchedEffect(samples) {
        val index: Int = samples.indexOfFirst { it.phase == PolarSamplePhase.CAPTURING || it.phase == PolarSamplePhase.SOLVING }
        if (index >= 0) {
            val pointNumber: Int = index + 1
            workflowStatus = when {
                index == PolarSampleSession.PREVIEW_INDEX -> context.getString(R.string.polar_test_capturing)
                index == 3 -> context.getString(if (samples[index].phase == PolarSamplePhase.CAPTURING)
                    R.string.solve_capturing_task else R.string.solve_solving_task)
                samples[index].phase == PolarSamplePhase.CAPTURING -> context.getString(R.string.capturing_point, pointNumber)
                else -> context.getString(R.string.solving_point, pointNumber)
            }
        }
    }

    LaunchedEffect(sensors, selectedSensorId) {
        if (sensors.none { it.id == selectedSensorId }) {
            selectedSensorId = OpticsEquipment.matchCatalogSensor(pixelSizeUm = pixelSizeText.toDoubleOrNull())?.id
                ?: OpticsEquipment.CUSTOM_SENSOR_ID
        }
        val sensor = sensors.firstOrNull { it.id == selectedSensorId }
        if (sensor != null && sensor.id != OpticsEquipment.CUSTOM_SENSOR_ID) {
            val formatted = formatPixelSizeUm(sensor.pixelSizeUm)
            if (pixelSizeText != formatted) pixelSizeText = formatted
        }
    }

    val manualAdvanceState = rememberUpdatedState(manualAdvanceRequested)

    fun currentSite(): ObserverSite? {
        val lat = latitudeText.toDoubleOrNull() ?: return null
        val lon = longitudeText.toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return ObserverSite(lat, lon, elevationText.toDoubleOrNull() ?: 0.0)
    }

    fun currentRefraction(): RefractionParameters {
        if (simulation) return RefractionParameters(pressureHPa = 0.0)
        val elevation = elevationText.toDoubleOrNull() ?: 0.0
        return RefractionParameters(
            pressureHPa = pressureText.toDoubleOrNull() ?: standardPressureHPa(elevation),
            temperatureC = temperatureText.toDoubleOrNull() ?: 15.0,
            relativeHumidity = 0.0
        )
    }

    fun importSample(slot: Int, uri: Uri, sourceLastModifiedMs: Long?) {
        if (taskBusy || mountBusy) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            error = null
            workflowStatus = context.getString(R.string.external_media_importing)
            try {
                val selected = runner.copyUriToCache(uri, sourceLastModifiedMs)
                sampleSession.import(slot, selected)
                if (slot < 3) {
                    determination = null
                    currentResult = null
                    sampleModel.adjustment = null
                }
                correctionField = null
                sampleModel.canResume = false
                workflowStatus = context.getString(R.string.polar_sample_imported)
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { error = failure.message ?: plateSolveFailed }
            finally { importJob = null }
        }
        importJob = job
        job.start()
    }

    imagePickerSlot?.let { slot ->
        AppImagePicker(
            recordingsDir = context.getExternalFilesDir("recordings"),
            capturesDir = context.getExternalFilesDir("captures"),
            excludeFile = null,
            selectionLabel = if (slot == 3) stringResource(R.string.polar_correction_sample)
                else stringResource(R.string.point_number, slot + 1),
            onDismiss = { imagePickerSlot = null },
            onSelect = { file -> imagePickerSlot = null; importSample(slot, Uri.fromFile(file), file.lastModified()) },
            onDocumentSelect = { uri -> imagePickerSlot = null; importSample(slot, uri, null) }
        )
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            locationPermissionDeniedForever = false
            scope.launch {
                error = null
                val site = runCatching { getPhoneSite(context.applicationContext) }.getOrElse {
                    error = it.message ?: phoneLocationFailed
                    null
                }
                if (site != null) {
                    phoneSite = site
                    latitudeText = "%.6f".format(Locale.US, site.latitudeDeg)
                    longitudeText = "%.6f".format(Locale.US, site.longitudeDeg)
                    prefs.edit()
                        .putFloat("polar_latitude_deg", site.latitudeDeg.toFloat())
                        .putFloat("polar_longitude_deg", site.longitudeDeg.toFloat())
                        .apply()
                }
            }
        } else {
            locationPermissionDeniedForever = activity != null &&
                !ActivityCompat.shouldShowRequestPermissionRationale(
                    activity,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) &&
                !ActivityCompat.shouldShowRequestPermissionRationale(
                    activity,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            error = context.getString(
                if (locationPermissionDeniedForever) {
                    R.string.location_permission_denied_forever
                } else {
                    R.string.location_permission_required
                }
            )
        }
    }

    val latestEntry = samples.withIndex().maxByOrNull { it.value.displaySequence }?.takeIf { it.value.displaySequence > 0 }
    val latestSample = latestEntry?.value
    val retryIndex = latestEntry?.takeIf { remoteSolve == null && it.index < PolarSampleSession.PREVIEW_INDEX &&
        it.value.phase == PolarSamplePhase.CANCELLED && it.value.failedPhase == PolarSamplePhase.SOLVING &&
        it.value.file != null }?.index
    val controlsScroll = rememberScrollState()
    IrisPageHelp {
        val complete = samples.take(3).count { it.phase == PolarSamplePhase.COMPLETE }
        "polar alignment samples=$complete/3 lastPhase=${latestSample?.phase?.name ?: "none"}" +
            " busy=$taskBusy mountBusy=$mountBusy retrySolveAvailable=${retryIndex != null && !taskBusy && !mountBusy}"
    }
    LaunchedEffect(retryIndex, taskBusy, mountBusy) {
        if (retryIndex != null && !taskBusy && !mountBusy) controlsScroll.scrollTo(0)
    }
    val stopLabel = stringResource(if (taskBusy && latestSample?.phase == PolarSamplePhase.SOLVING)
        R.string.polar_abandon_solve_retry else R.string.stop)
    val adjustment = sampleModel.adjustment
    val previewEntry = (samples.withIndex().filter { it.value.file != null } +
        listOfNotNull(adjustment?.sample?.let { IndexedValue(if (it == samples[2]) 2 else 3, it) }))
        .maxByOrNull { it.value.displaySequence }
    var previewFile by remember { mutableStateOf<File?>(null) }
    var previewIndex by remember { mutableIntStateOf(-1) }
    var previewSequence by remember { mutableLongStateOf(0L) }
    LaunchedEffect(previewEntry, taskBusy, samples.all { it.phase == PolarSamplePhase.EMPTY }) {
        if (previewEntry != null && previewEntry.value.displaySequence >= previewSequence) {
            previewFile = previewEntry.value.file; previewIndex = previewEntry.index
            previewSequence = previewEntry.value.displaySequence
        } else if (!taskBusy && samples.all { it.phase == PolarSamplePhase.EMPTY }) {
            previewFile = null; previewIndex = -1; previewSequence = 0L
        }
    }
    val previewLabel = when (previewIndex) {
        PolarSampleSession.PREVIEW_INDEX -> stringResource(R.string.polar_test_image)
        3 -> stringResource(R.string.polar_correction_sample)
        in 0..2 -> stringResource(R.string.point_number, previewIndex + 1)
        else -> stringResource(R.string.polar_camera_preview)
    }

    fun startWorkflow() {
        val exposure = requestedExposureUs ?: return
        val existing = sampleModel.adjustment
        if (existing != null) {
            if (automaticRefresh) startAutomaticRefresh() else runSingleSample(3, recapture = true)
            return
        }
        val site = currentSite()
        if (site == null) {
            reportFailure(context.getString(R.string.invalid_coordinates), exposeSettings = true)
            return
        }
        if (remoteSolve == null && !solveEngine.ready) {
            reportFailure(context.getString(R.string.database_required))
            return
        }
        if (!manualMode && mountCoordinates == null) {
            reportFailure(context.getString(R.string.tppa_requires_mount), exposeSettings = true)
            return
        }
        persistSolveOptics()
        val configuration = solveConfiguration()
        val moveEast = eastDirection
        val distance = targetDistanceText.toDoubleOrNull()?.coerceIn(1.0, 90.0) ?: 10.0
        val rate = moveRateText.toDoubleOrNull()?.coerceIn(0.1, 20.0) ?: 3.0
        val refraction = currentRefraction()
        val useManual = manualMode
        val useRefractionAdjustment = refractionAdjustment
        showParameters = false
        prefs.edit()
            .putFloat("polar_latitude_deg", site.latitudeDeg.toFloat())
            .putFloat("polar_longitude_deg", site.longitudeDeg.toFloat())
            .apply()
        workflowTask.start {
            FileLogger.i(
                "PolarAlign",
                "Workflow start site=$site optics=$configuration manual=$useManual distanceDeg=$distance rateDegPerSec=$rate east=$moveEast"
            )
            runningAuto = true
            error = null
            determination = null
            currentResult = null
            sampleModel.adjustment = null
            correctionField = null
            try {
                val plan = com.indigo.mobileobservatory.polar.polarResumePlan(
                    samples, sampleModel.positionedPoint, sampleModel.canResume
                )
                val startIndex = plan.startIndex
                if (plan.reset) {
                    sampleSession.clear()
                    sampleModel.positionedPoint = 0
                    sampleModel.canResume = true
                }
                val points = samples.take(startIndex).map { sample ->
                    val result = requireNotNull(sample.result)
                    PolarSolvePoint(
                        requireNotNull(result.raDeg),
                        requireNotNull(result.decDeg),
                        requireNotNull(sample.capturedAt)
                    )
                }.toMutableList()
                val mountDeclinations = mutableListOf<Double>()
                var previousMountRaDeg = latestMountCoordinates.value?.raDeg
                runPolarAlignmentWorkflow(initialPoints = points, moveToPoint = { index ->
                    if (index > sampleModel.positionedPoint) {
                        sampleModel.canResume = false
                        workflowStatus = context.getString(R.string.moving_ra_point, index + 1)
                        if (useManual) {
                            awaitingManualAdvance = true
                            manualAdvanceRequested = false
                            awaitManualMove(
                                latestMountCoordinates,
                                manualAdvanceState,
                                previousMountRaDeg,
                                distance
                            ) { travelled ->
                                workflowStatus = if (travelled == null) {
                                    context.getString(R.string.polar_move_axis_blind, distance)
                                } else {
                                    context.getString(R.string.polar_move_axis_prompt, travelled, distance)
                                }
                            }
                            awaitingManualAdvance = false
                            manualAdvanceRequested = false
                        } else {
                            onMoveMountRaBy(distance, moveEast, rate)
                            when (com.indigo.mobileobservatory.polar.awaitPolarMove(
                                { latestMountBusy.value }, distance, rate
                            )) {
                                com.indigo.mobileobservatory.polar.PolarMoveOutcome.NOT_STARTED ->
                                    error(context.getString(R.string.polar_move_not_started))
                                com.indigo.mobileobservatory.polar.PolarMoveOutcome.TIMED_OUT ->
                                    error(context.getString(R.string.polar_move_timeout))
                                else -> Unit
                            }
                            val travelled = raSeparationDeg(
                                previousMountRaDeg,
                                latestMountCoordinates.value?.raDeg
                            )
                            if (travelled != null && travelled - distance < -1.0) {
                                error(context.getString(R.string.polar_short_move, travelled, distance))
                            }
                        }
                        sampleModel.positionedPoint = index
                        sampleModel.canResume = true
                    }
                }, capturePoint = { index ->
                    previousMountRaDeg = latestMountCoordinates.value?.raDeg
                    workflowStatus = context.getString(R.string.capturing_point, index + 1)
                    solvingSlot = index
                    val solved = captureSample(index, configuration, exposure)
                    val capturedAt = requireNotNull(sampleSession.samples.value[index].capturedAt)
                    solvingSlot = null
                    if (!solved.success) error(solved.message)
                    val point = PolarSolvePoint(
                        raDeg = solved.raDeg ?: error(solved.message),
                        decDeg = solved.decDeg ?: error(solved.message),
                        solvedAt = capturedAt
                    )
                    latestMountCoordinates.value?.let { mountDeclinations += it.decDeg }
                    point
                }, determine = { allPoints ->
                    workflowStatus = context.getString(R.string.polar_calculating)
                    PolarAlignmentCalculator.determine(
                        points = allPoints,
                        site = site,
                        refraction = refraction,
                        correctForRefraction = useRefractionAdjustment,
                        declinationSpreadArcsec =
                            PolarAlignmentCalculator.declinationSpreadArcsec(mountDeclinations)
                    )
                }, onDetermined = { solved ->
                    publishAdjustment(solved, solved.initial, sampleSession.samples.value[2])
                    workflowStatus = context.getString(R.string.tppa_complete)
                }, adjust = { solved ->
                    correctAlignment(solved, configuration, exposure)
                })
            } catch (cancel: CancellationException) {
                FileLogger.i("PolarAlign", "Workflow cancelled stage=$workflowStatus")
                workflowStatus = context.getString(R.string.stopped)
                throw cancel
            } catch (failure: Exception) {
                error = context.getString(
                    R.string.polar_failure_at_stage,
                    workflowStatus,
                    failure.message ?: tppaFailed
                )
                workflowStatus = tppaFailed
                FileLogger.e("PolarAlign", error.orEmpty(), failure)
            } finally {
                awaitingManualAdvance = false
                runningAuto = false
                solvingSlot = null
            }
        }
    }

    fun calculateThreePoints() {
        val site = currentSite()
        if (site == null) {
            error = context.getString(R.string.invalid_coordinates)
            return
        }
        val points = (0..2).mapNotNull { index ->
            val solve = solves[index]
            val time = solvedAt[index]
            val ra = solve?.raDeg
            val dec = solve?.decDeg
            if (solve?.success == true && time != null && ra != null && dec != null) {
                PolarSolvePoint(ra, dec, time)
            } else null
        }
        if (points.size != 3) {
            error = threeSolvesRequired
            return
        }
        prefs.edit()
            .putFloat("polar_latitude_deg", site.latitudeDeg.toFloat())
            .putFloat("polar_longitude_deg", site.longitudeDeg.toFloat())
            .apply()
        try {
            val solved = PolarAlignmentCalculator.determine(
                points = points,
                site = site,
                refraction = currentRefraction(),
                correctForRefraction = refractionAdjustment
            )
            publishAdjustment(solved, solved.initial, sampleSession.samples.value[2])
            correctionField = null
            error = null
        } catch (failure: Exception) {
            error = failure.message ?: tppaFailed
            FileLogger.e("PolarAlign", "Three-point geometry failed", failure)
        }
    }

    val primaryLabel = polarWorkflowActionLabel(
        taskBusy = taskBusy,
        hasAdjustment = adjustment != null,
        automaticRefresh = automaticRefresh,
        allPointsComplete = samples.take(3).all { it.phase == PolarSamplePhase.COMPLETE },
        canResume = sampleModel.canResume,
        hasAnySample = samples.take(3).any { it.phase != PolarSamplePhase.EMPTY }
    )
    val retryUi = retryIndex?.takeIf { !taskBusy && !mountBusy }?.let { index ->
        PolarRetryUi(
            actionsEnabled = true,
            showRecapture = cameraConnected &&
                (index == 3 || index == sampleModel.positionedPoint),
            canSelect = true,
            onRetrySolve = { runSingleSample(index, recapture = false) },
            onRecapture = { runSingleSample(index, recapture = true) },
            onSelect = {
                selectedSlot = index
                imagePickerSlot = index
            }
        )
    }
    val currentPhoneSite = phoneSite
    val currentMountSite = mountSite
    val siteMismatchText = if (currentPhoneSite != null && currentMountSite != null) {
        val distance = siteDifferenceMeters(currentPhoneSite, currentMountSite)
        if (distance > 30.0) context.getString(R.string.site_mismatch_meters, distance) else null
    } else null
    val stopLabelUi = if (taskBusy && latestSample?.phase == PolarSamplePhase.SOLVING) {
        PolarStopLabel.ABANDON_SOLVE_RETRY
    } else PolarStopLabel.STOP
    val adjustmentResultUi = determination?.let { solved ->
        val current = currentResult ?: solved.initial
        val latitudeDeg = solved.site.latitudeDeg
        val moveDown = context.getString(R.string.polar_turn_down)
        val moveUp = context.getString(R.string.polar_turn_up)
        val moveLeft = context.getString(R.string.polar_turn_west)
        val moveRight = context.getString(R.string.polar_turn_east)
        val warnings = buildList {
            if (solved.declinationSpreadLarge) {
                add(
                    PolarResultWarningUi(
                        PolarWarningKind.DECLINATION_SPREAD,
                        "%.1f".format(Locale.US, solved.declinationSpreadArcsec)
                    )
                )
            }
            if (solved.initialErrorHuge) {
                add(PolarResultWarningUi(PolarWarningKind.INITIAL_HUGE))
            } else if (solved.initialErrorLarge) {
                add(PolarResultWarningUi(PolarWarningKind.INITIAL_LARGE))
            }
            correctionField?.takeIf { it.nearEastWest }?.let {
                add(
                    PolarResultWarningUi(
                        PolarWarningKind.NEAR_EAST_WEST,
                        "%.1f".format(Locale.US, it.distanceToEastWestDeg)
                    )
                )
            }
        }
        PolarErrorResultUi(
            axisAzimuthText = formatPolarAngle(current.axisAzimuthDeg),
            axisAltitudeText = formatPolarAngle(current.axisAltitudeDeg),
            altitudeErrorText = context.getString(
                R.string.polar_error_value,
                formatPolarAngle(abs(current.altitudeErrorDeg)),
                altitudeDirection(current.altitudeErrorDeg, latitudeDeg, moveDown, moveUp)
            ),
            azimuthErrorText = context.getString(
                R.string.polar_error_value,
                formatPolarAngle(abs(current.azimuthErrorDeg)),
                azimuthDirection(current.azimuthErrorDeg, latitudeDeg, moveLeft, moveRight)
            ),
            totalErrorText = context.getString(
                R.string.polar_total_value,
                formatPolarAngle(current.totalErrorDeg)
            ),
            initialErrorText = if (current !== solved.initial) {
                formatPolarAngle(solved.initial.totalErrorDeg)
            } else null,
            warnings = warnings
        )
    }
    val sampleUiList = (0..3).filter {
        it < 3 || adjustment != null || samples[3].file != null ||
            samples[3].phase != PolarSamplePhase.EMPTY
    }.map { index ->
        val sample = samples[index]
        val file = sample.file
        val solve = sample.result
        val available = file?.isFile == true
        val diagnostics = if (sample.result != null || sample.failure != null) {
            buildString {
                appendLine("point=${index + 1} phase=${sample.phase} failedPhase=${sample.failedPhase}")
                appendLine("image=${file?.absolutePath} bytes=${file?.length()} capturedAt=${sample.capturedAt}")
                appendLine("reason=${sample.failure.orEmpty()} elapsedMs=${sample.result?.elapsedMs}")
                append(sample.result?.log.orEmpty())
            }
        } else null
        val actionsEnabled = !taskBusy && !mountBusy
        PolarSampleUi(
            index = index,
            phase = sample.phase.toPolarSamplePhaseUi(),
            solving = solvingSlot == index,
            available = available,
            solvedText = solve?.takeIf { it.success }?.let { "RA ${it.raHms}  Dec ${it.decDms}" },
            failureText = if (sample.phase == PolarSamplePhase.FAILED) {
                sample.failure ?: solve?.message.orEmpty()
            } else null,
            advice = if (sample.phase == PolarSamplePhase.FAILED) sample.advice().toPolarSampleAdviceUi() else null,
            showBlindRetry = sample.phase == PolarSamplePhase.FAILED &&
                sample.failedPhase == PolarSamplePhase.SOLVING &&
                sample.advice() !in listOf(PolarSampleAdvice.OPTICS, PolarSampleAdvice.DATABASE),
            actionsVisible = true,
            actionsEnabled = actionsEnabled,
            selectEnabled = remoteSolve == null && actionsEnabled,
            showRecapture = index == 3 || index == sampleModel.positionedPoint,
            diagnostics = diagnostics,
            onViewImage = { inspectFile = file },
            onSolve = { runSingleSample(index, recapture = false) },
            onRecapture = { runSingleSample(index, recapture = true) },
            onSelect = {
                selectedSlot = index
                imagePickerSlot = index
            },
            onBlindRetry = { runSingleSample(index, recapture = false, blind = true) }
        )
    }

    SharedPolarWorkflowPage(
        state = PolarWorkflowPageUi(
            title = PolarPageTitle.THREE_POINT,
            canControl = true,
            failureVisible = latestSample?.phase == PolarSamplePhase.FAILED || error != null,
            resultVisible = adjustment != null,
            settingsVisible = showParameters,
            retry = retryUi,
            exposure = PolarExposureUi(
                seconds = exposureSeconds,
                onSecondsChange = {
                    exposureSeconds = it
                    prefs.edit().putString("polar_exposure_seconds", it).apply()
                },
                minimumUs = cameraExposureMinUs,
                maximumUs = cameraExposureMaxUs,
                connected = cameraConnected,
                busy = taskBusy || mountBusy,
                captureEnabled = true,
                onCapture = {
                    val exposure = requestedExposureUs
                    if (exposure != null) {
                        showParameters = false
                        workflowTask.start(stopMotionOnFinish = false) {
                            error = null
                            workflowStatus = context.getString(R.string.polar_test_capturing)
                            try {
                                val hostSolve = remoteSolve
                                if (hostSolve != null) {
                                    val configuration = solveConfiguration(fromCamera = true)
                                    sampleSession.executeRemote(PolarSampleSession.PREVIEW_INDEX) {
                                        val focal = configuration.focalLengthMm
                                            ?: error(context.getString(R.string.plate_solve_need_optics))
                                        val pixel = configuration.pixelSizeUm
                                            ?: error(context.getString(R.string.plate_solve_need_optics))
                                        hostSolve(
                                            RemotePolarSolveRequest(
                                                exposureUs = exposure,
                                                focalLengthMm = focal,
                                                pixelSizeUm = pixel,
                                                searchRadiusDeg = configuration.searchRadiusDeg,
                                                blindFallback = configuration.blindFallback,
                                                useMountHint = configuration.useMountHint
                                            )
                                        )
                                    }
                                } else {
                                    sampleSession.capturePreview(
                                        capture = { onCaptureFits(exposure) },
                                        exposureTime = ::exposureTimeOf
                                    )
                                }
                                workflowStatus = context.getString(R.string.polar_test_complete)
                            } catch (cancel: CancellationException) {
                                workflowStatus = context.getString(R.string.stopped)
                                throw cancel
                            } catch (failure: Exception) {
                                error = failure.message ?: noCameraFrame
                                workflowStatus = context.getString(R.string.tppa_failed)
                            }
                        }
                    }
                }
            ),
            progress = PolarProgressUi(
                completedSamples = samples.take(3).count { it.phase == PolarSamplePhase.COMPLETE },
                monochromePreview = monochromePreview,
                onMonochromeChange = {
                    monochromePreview = it
                    prefs.edit().putBoolean("polar_monochrome_preview", it).apply()
                }
            ),
            refresh = PolarRefreshUi(
                automatic = automaticRefresh,
                onMode = { auto ->
                    automaticRefresh = auto
                    prefs.edit().putBoolean("polar_automatic_refresh", auto).apply()
                    if (auto) {
                        if (taskBusy && !adjustmentLoopActive && sampleModel.adjustment != null) {
                            pendingAutomaticRefresh = true
                        } else startAutomaticRefresh()
                    } else {
                        pendingAutomaticRefresh = false
                        if (adjustment != null && !taskBusy) {
                            workflowStatus = context.getString(R.string.polar_manual_refresh_ready)
                        }
                    }
                }
            ),
            error = error?.let { message ->
                PolarErrorUi(
                    message = message,
                    openSettings = locationPermissionDeniedForever &&
                        message == context.getString(R.string.location_permission_denied_forever),
                    onOpenSettings = { AppSettingsNavigator.openApplicationDetails(context) }
                )
            },
            primaryAction = PolarPrimaryActionUi(
                label = primaryLabel,
                enabled = cameraConnected && requestedExposureUs != null && !taskBusy && !mountBusy &&
                    solvingSlot == null,
                onClick = ::startWorkflow
            ),
            nextPoint = if (awaitingManualAdvance) {
                PolarNextPointUi(enabled = true, onClick = { manualAdvanceRequested = true })
            } else null,
            stopAction = PolarStopActionUi(
                label = stopLabelUi,
                enabled = taskBusy || mountBusy,
                onClick = {
                    FileLogger.i("PolarAlign", "User stop requested")
                    if (taskBusy) stopTask() else onStopMountRaMove()
                    workflowStatus = context.getString(R.string.stopped)
                }
            ),
            resetAction = PolarResetUi(
                label = PolarResetLabel.START_AGAIN_HERE,
                visible = !taskBusy && samples.any { it.file != null || it.failure != null },
                enabled = true,
                onClick = {
                    sampleSession.clear()
                    sampleModel.positionedPoint = 0
                    sampleModel.canResume = true
                    determination = null
                    currentResult = null
                    error = null
                    workflowStatus = ""
                    sampleModel.adjustment = null
                }
            ),
            parameters = PolarParametersUi(
                visible = showParameters,
                toggleEnabled = !taskBusy,
                onToggle = { showParameters = !showParameters },
                enabled = parametersEnabled,
                site = PolarSiteSettingsUi(
                    latitudeText = latitudeText,
                    onLatitudeChange = { latitudeText = it.filterCoordinateText() },
                    longitudeText = longitudeText,
                    onLongitudeChange = { longitudeText = it.filterCoordinateText() },
                    elevationText = elevationText,
                    onElevationChange = {
                        elevationText = it.filterCoordinateText()
                        elevationText.toFloatOrNull()?.let { value ->
                            prefs.edit().putFloat("polar_elevation_m", value).apply()
                        }
                    },
                    temperatureText = temperatureText,
                    onTemperatureChange = {
                        temperatureText = it.filterCoordinateText()
                        temperatureText.toFloatOrNull()?.let { value ->
                            prefs.edit().putFloat("polar_temperature_c", value).apply()
                        }
                    },
                    pressureText = pressureText,
                    onPressureChange = {
                        pressureText = it.filterCoordinateText()
                        prefs.edit().putFloat("polar_pressure_hpa", pressureText.toFloatOrNull() ?: 0f).apply()
                    },
                    refractionAdjustment = refractionAdjustment,
                    onRefractionChange = {
                        refractionAdjustment = it
                        prefs.edit().putBoolean("polar_refraction_adjustment", it).apply()
                    },
                    enabled = parametersEnabled,
                    phoneSiteText = phoneSite?.format(),
                    mountSiteText = mountSite?.format(),
                    siteMismatchText = siteMismatchText,
                    mountBusy = mountBusy,
                    onPhoneGps = {
                        if (hasLocationPermission(context)) {
                            scope.launch {
                                error = null
                                val site = runCatching { getPhoneSite(context.applicationContext) }.getOrElse {
                                    error = it.message ?: phoneLocationFailed
                                    null
                                }
                                if (site != null) {
                                    phoneSite = site
                                    latitudeText = "%.6f".format(Locale.US, site.latitudeDeg)
                                    longitudeText = "%.6f".format(Locale.US, site.longitudeDeg)
                                    prefs.edit()
                                        .putFloat("polar_latitude_deg", site.latitudeDeg.toFloat())
                                        .putFloat("polar_longitude_deg", site.longitudeDeg.toFloat())
                                        .apply()
                                }
                            }
                        } else {
                            locationPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        }
                    },
                    onReadMountSite = onReadMountSite,
                    mountSiteAvailable = mountSite != null,
                    onUseMountSite = {
                        val site = mountSite
                        if (site != null) {
                            latitudeText = "%.6f".format(Locale.US, site.latitudeDeg)
                            longitudeText = "%.6f".format(Locale.US, site.longitudeDeg)
                            prefs.edit()
                                .putFloat("polar_latitude_deg", site.latitudeDeg.toFloat())
                                .putFloat("polar_longitude_deg", site.longitudeDeg.toFloat())
                                .apply()
                        }
                    },
                    phoneSiteAvailable = phoneSite != null,
                    onSendPhoneSite = {
                        val site = phoneSite
                        if (site != null) {
                            onSyncPhoneSiteToMount(site.latitudeDeg, site.longitudeDeg)
                        }
                    }
                ),
                optics = SolveOpticsUi(
                    focalLengthText = focalLengthText,
                    onFocalLengthChange = { focalLengthText = it },
                    pixelSizeText = pixelSizeText,
                    onPixelSizeChange = { pixelSizeText = it },
                    selectedSensorId = selectedSensorId,
                    onSensorSelected = { sensor ->
                        selectedSensorId = sensor.id
                        pixelSizeText = formatPixelSizeUm(sensor.pixelSizeUm)
                    },
                    sensors = sensors,
                    computedFovHeightDeg = computedFovDeg,
                    enabled = parametersEnabled,
                    automaticSensor = automaticSensor
                ),
                axis = PolarAxisSettingsUi(
                    manualMode = manualMode,
                    onManualModeChange = {
                        manualMode = it
                        prefs.edit().putBoolean("polar_manual_mode", it).apply()
                    },
                    eastDirection = eastDirection,
                    onEastDirectionChange = {
                        eastDirection = it
                        prefs.edit().putBoolean("polar_east_direction", it).apply()
                    },
                    targetDistanceText = targetDistanceText,
                    onTargetDistanceChange = {
                        targetDistanceText = it.filterCoordinateText()
                        targetDistanceText.toIntOrNull()?.let { value ->
                            prefs.edit().putInt("polar_target_distance_deg", value.coerceIn(1, 90)).apply()
                        }
                    },
                    moveRateText = moveRateText,
                    onMoveRateChange = {
                        moveRateText = it.filterCoordinateText()
                        moveRateText.toFloatOrNull()?.let { value ->
                            prefs.edit().putFloat("polar_move_rate_deg_sec", value.coerceIn(0.1f, 20f)).apply()
                        }
                    },
                    enabled = parametersEnabled,
                    canMoveMount = mountCoordinates != null && parametersEnabled && !manualMode,
                    mountBusy = mountBusy,
                    mountMoveStatus = mountMoveStatus,
                    onMoveMount = {
                        onMoveMountRaBy(
                            targetDistanceText.toDoubleOrNull()?.coerceIn(1.0, 90.0) ?: 10.0,
                            eastDirection,
                            moveRateText.toDoubleOrNull()?.coerceIn(0.1, 20.0) ?: 3.0
                        )
                    },
                    onStopMount = onStopMountRaMove
                ),
                solve = PolarSolveSettingsUi(
                    searchRadiusText = searchRadiusText,
                    onSearchRadiusChange = {
                        searchRadiusText = it.filterCoordinateText()
                        searchRadiusText.toFloatOrNull()?.let { value ->
                            prefs.edit().putFloat("polar_search_radius_deg", value.coerceIn(.1f, 180f)).apply()
                        }
                    },
                    toleranceText = alignmentToleranceText,
                    onToleranceChange = {
                        alignmentToleranceText = it.filterCoordinateText()
                        alignmentToleranceText.toFloatOrNull()?.let { value ->
                            prefs.edit().putFloat("polar_alignment_tolerance_arcmin", value.coerceAtLeast(0f)).apply()
                        }
                    },
                    toleranceLabel = PolarToleranceLabel.DEFAULT,
                    blindFallback = blindFallback,
                    onBlindFallbackChange = {
                        blindFallback = it
                        prefs.edit().putBoolean("polar_blind_fallback", it).apply()
                    },
                    useMountHint = useMountHint,
                    onUseMountHintChange = {
                        useMountHint = it
                        prefs.edit().putBoolean("polar_use_mount_hint", it).apply()
                    },
                    mountCoordinatesText = if (useMountHint && mountCoordinates != null) {
                        "${mountCoordinates.formatRa()}  ${mountCoordinates.formatDec()}"
                    } else null,
                    enabled = parametersEnabled
                )
            ),
            samples = PolarSamplesUi(
                showToggle = true,
                initiallyExpanded = false,
                toggleEnabled = true,
                cards = sampleUiList,
                showCalculate = true,
                calculateEnabled = !runningAuto && solvingSlot == null &&
                    solves.count { it?.success == true } == 3,
                onCalculate = ::calculateThreePoints,
                detailResult = adjustmentResultUi
            )
        ),
        onBack = {
            stopTask()
            onBack()
        },
        preview = { modifier ->
            val label = if (previewFile != null && latestSample?.file == null) {
                context.getString(R.string.polar_previous_image, previewLabel)
            } else previewLabel
            PolarWorkflowPreview(
                file = previewFile,
                label = label,
                livePreview = cameraPreviewBitmap,
                previewSettings = alignmentPreviewSettings,
                sample = latestSample,
                status = if (retryIndex != null && !taskBusy) {
                    context.getString(R.string.polar_solve_abandoned)
                } else workflowStatus,
                error = error,
                busy = taskBusy || mountBusy,
                stopLabel = stopLabel,
                onStop = {
                    if (taskBusy) stopTask() else onStopMountRaMove()
                    workflowStatus = context.getString(R.string.stopped)
                },
                inspectFile = inspectFile,
                onInspect = { inspectFile = it },
                adjustment = adjustment,
                modifier = modifier
            )
        },
        samplePreview = { sample ->
            val file = samples.getOrNull(sample.index)?.file
            if (file != null) {
                PolarSampleThumbnail(
                    file = file,
                    onOpen = { inspectFile = file },
                    settings = alignmentPreviewSettings
                )
            }
        },
        controlsScrollState = controlsScroll
    )
}



/** Barometric pressure of the standard atmosphere at a given elevation. */
private fun standardPressureHPa(elevationMeters: Double): Double =
    1013.25 * (1.0 - 2.25577e-5 * elevationMeters).coerceAtLeast(0.0).pow(5.25588)

/**
 * Epoch a solved field belongs to. The sky drifts 15 arcseconds per second of clock error, so a
 * frame loaded from disk long after it was taken must be dated from its header, not from the wall
 * clock.
 */
private suspend fun exposureTimeOf(file: File): Instant = withContext(Dispatchers.IO) {
    FitsHeaderReader.midExposureTime(file) ?: Instant.now()
}

/** Shortest separation between two right ascensions, in degrees. */
private fun raSeparationDeg(fromDeg: Double?, toDeg: Double?): Double? {
    if (fromDeg == null || toDeg == null) return null
    return 180.0 - abs(abs(fromDeg - toDeg) - 180.0)
}

/**
 * Manual mode waits for the observer to rotate the RA axis. With a connected mount the travelled
 * distance is read back, otherwise the observer confirms the move themselves.
 */
private suspend fun awaitManualMove(
    coordinates: State<MountCoordinates?>,
    advanceRequested: State<Boolean>,
    startRaDeg: Double?,
    targetDistanceDeg: Double,
    onProgress: (Double?) -> Unit
) {
    while (true) {
        if (advanceRequested.value) return
        val travelled = raSeparationDeg(startRaDeg, coordinates.value?.raDeg)
        onProgress(travelled)
        if (travelled != null && travelled >= targetDistanceDeg - 1.0) return
        delay(500L)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MeasurementCard(
    index: Int,
    file: File?,
    solve: PlateSolveResult?,
    solving: Boolean,
    onSelect: () -> Unit,
    onSolve: () -> Unit,
    sample: PolarSample = PolarSample(file = file, result = solve),
    actionsEnabled: Boolean = true,
    selectEnabled: Boolean = actionsEnabled,
    canRecapture: Boolean = true,
    onViewImage: () -> Unit = {},
    onRecapture: () -> Unit = {},
    onBlindRetry: () -> Unit = {},
    previewSettings: com.indigo.mobileobservatory.camera.CameraPreviewSettings =
        com.indigo.mobileobservatory.camera.CameraPreviewSettings()
) {
    val available = file?.isFile == true
    val diagnostics = if (sample.result != null || sample.failure != null) {
        buildString {
            appendLine("point=${index + 1} phase=${sample.phase} failedPhase=${sample.failedPhase}")
            appendLine("image=${file?.absolutePath} bytes=${file?.length()} capturedAt=${sample.capturedAt}")
            appendLine("reason=${sample.failure.orEmpty()} elapsedMs=${sample.result?.elapsedMs}")
            append(sample.result?.log.orEmpty())
        }
    } else null
    val preview: (@Composable (PolarSampleUi) -> Unit)? = if (file != null) {
        { PolarSampleThumbnail(file, onViewImage, previewSettings) }
    } else null
    SharedPolarSampleCard(
        sample = PolarSampleUi(
            index = index,
            phase = sample.phase.toPolarSamplePhaseUi(),
            solving = solving,
            available = available,
            solvedText = solve?.takeIf { it.success }?.let { "RA ${it.raHms}  Dec ${it.decDms}" },
            failureText = if (sample.phase == PolarSamplePhase.FAILED) {
                sample.failure ?: solve?.message.orEmpty()
            } else null,
            advice = if (sample.phase == PolarSamplePhase.FAILED) {
                sample.advice().toPolarSampleAdviceUi()
            } else null,
            showBlindRetry = sample.phase == PolarSamplePhase.FAILED &&
                sample.failedPhase == PolarSamplePhase.SOLVING &&
                sample.advice() !in listOf(PolarSampleAdvice.OPTICS, PolarSampleAdvice.DATABASE),
            actionsVisible = true,
            actionsEnabled = actionsEnabled,
            selectEnabled = selectEnabled,
            showRecapture = canRecapture,
            diagnostics = diagnostics,
            onViewImage = onViewImage,
            onSolve = onSolve,
            onRecapture = onRecapture,
            onSelect = onSelect,
            onBlindRetry = onBlindRetry
        ),
        samplePreview = preview
    )
}

private fun PolarSamplePhase.toPolarSamplePhaseUi(): PolarSamplePhaseUi = when (this) {
    PolarSamplePhase.EMPTY -> PolarSamplePhaseUi.EMPTY
    PolarSamplePhase.CAPTURING -> PolarSamplePhaseUi.CAPTURING
    PolarSamplePhase.SOLVING -> PolarSamplePhaseUi.SOLVING
    PolarSamplePhase.COMPLETE -> PolarSamplePhaseUi.COMPLETE
    PolarSamplePhase.FAILED -> PolarSamplePhaseUi.FAILED
    PolarSamplePhase.CANCELLED -> PolarSamplePhaseUi.CANCELLED
}

private fun PolarSampleAdvice.toPolarSampleAdviceUi(): PolarSampleAdviceUi = when (this) {
    PolarSampleAdvice.CAPTURE -> PolarSampleAdviceUi.CAPTURE
    PolarSampleAdvice.OPTICS -> PolarSampleAdviceUi.OPTICS
    PolarSampleAdvice.STARS -> PolarSampleAdviceUi.STARS
    PolarSampleAdvice.DATABASE -> PolarSampleAdviceUi.DATABASE
    PolarSampleAdvice.TIMEOUT -> PolarSampleAdviceUi.TIMEOUT
    PolarSampleAdvice.SOLVE -> PolarSampleAdviceUi.SOLVE
}

private fun altitudeDirection(errorDeg: Double, latitudeDeg: Double, moveDown: String, moveUp: String): String {
    if (abs(errorDeg) < .5 / 3600.0) return ""
    val north = latitudeDeg >= 0.0
    return if ((errorDeg > 0.0 && north) || (errorDeg < 0.0 && !north)) moveDown else moveUp
}

private fun azimuthDirection(errorDeg: Double, latitudeDeg: Double, moveLeft: String, moveRight: String): String {
    if (abs(errorDeg) < .5 / 3600.0) return ""
    val north = latitudeDeg >= 0.0
    return if ((errorDeg > 0.0 && north) || (errorDeg < 0.0 && !north)) moveLeft else moveRight
}

private fun String.filterCoordinateText(): String {
    return filter { it.isDigit() || it == '-' || it == '+' || it == '.' }.take(12)
}

private fun hasLocationPermission(context: Context): Boolean {
    return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
}

@Suppress("DEPRECATION")
@SuppressLint("MissingPermission")
private suspend fun getPhoneSite(context: Context): MountSite {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .filter { manager.isProviderEnabled(it) }
    if (providers.isEmpty()) error(context.getString(R.string.location_provider_disabled))

    val last = providers.mapNotNull { provider -> manager.getLastKnownLocation(provider) }
        .maxWithOrNull(compareBy<Location> { it.time }.thenByDescending { -it.accuracy })
    if (last != null && System.currentTimeMillis() - last.time < 10 * 60 * 1000L) {
        return MountSite(last.latitude, last.longitude)
    }

    return withTimeoutOrNull(15_000L) {
        suspendCancellableCoroutine { continuation ->
            var resumed = false
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (!resumed) {
                        resumed = true
                        manager.removeUpdates(this)
                        continuation.resume(MountSite(location.latitude, location.longitude))
                    }
                }

                @Deprecated("Deprecated in Android framework")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
                }
            }
            providers.forEach { provider ->
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }
            continuation.invokeOnCancellation {
                manager.removeUpdates(listener)
            }
        }
    } ?: error(context.getString(R.string.phone_location_timeout))
}

private fun siteDifferenceMeters(a: MountSite, b: MountSite): Double {
    val dLat = (a.latitudeDeg - b.latitudeDeg) * 111_320.0
    val meanLat = Math.toRadians((a.latitudeDeg + b.latitudeDeg) / 2.0)
    val dLon = (a.longitudeDeg - b.longitudeDeg) * 111_320.0 * kotlin.math.cos(meanLat)
    return kotlin.math.hypot(dLat, dLon)
}
