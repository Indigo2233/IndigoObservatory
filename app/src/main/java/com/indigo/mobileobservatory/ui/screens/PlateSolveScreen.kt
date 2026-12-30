package com.indigo.mobileobservatory.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astrometry.AstapDatabase
import com.indigo.mobileobservatory.astrometry.AstapRunner
import com.indigo.mobileobservatory.astrometry.D50Manager
import com.indigo.mobileobservatory.astrometry.DownloadProgress
import com.indigo.mobileobservatory.astrometry.FitsSolveHintReader
import com.indigo.mobileobservatory.astrometry.FitsSolveHints
import com.indigo.mobileobservatory.astrometry.ImagePlateSolver
import com.indigo.mobileobservatory.astrometry.PlateSolveEngine
import com.indigo.mobileobservatory.astrometry.PlateSolveInputKind
import com.indigo.mobileobservatory.astrometry.PlateSolveOptics
import com.indigo.mobileobservatory.astrometry.PlateSolveResult
import com.indigo.mobileobservatory.astrometry.RemotePlateSolveOutcome
import com.indigo.mobileobservatory.ui.model.PrimaryEstimateUi
import com.indigo.mobileobservatory.astrometry.PlateSolveRouting
import com.indigo.mobileobservatory.astrometry.SolvedFrameFraming
import com.indigo.mobileobservatory.simulation.VirtualObservatorySession
import com.indigo.mobileobservatory.astrometry.SolvedFramingSource
import com.indigo.mobileobservatory.astrometry.solveWithFallback
import com.indigo.mobileobservatory.astro.OpticsEquipment
import com.indigo.mobileobservatory.camera.CameraInfo
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.remote.RemoteClientController
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteSessionRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private const val PREF_PLATE_FOCAL_LENGTH_MM = "plate_focal_length_mm"
private const val PREF_PLATE_PIXEL_SIZE_UM = "plate_pixel_size_um"
private const val PREF_PLATE_SENSOR_ID = "plate_sensor_id"
private const val PREF_PLATE_SEARCH_RADIUS_DEG = "plate_search_radius_deg"
private const val PREF_PLATE_BLIND_FALLBACK = "plate_blind_fallback"

@Composable
fun PlateSolveScreen(
    initialFile: File? = null,
    autoSolve: Boolean = false,
    initialCurrentFrame: Boolean = autoSolve,
    mountCoordinates: MountCoordinates? = null,
    cameraInfo: CameraInfo? = null,
    cameraFrameHints: FitsSolveHints = PlateSolveOptics.cameraHints(cameraInfo),
    onCaptureCurrentFrame: (suspend (Float?) -> File?)? = null,
    solver: ImagePlateSolver? = null,
    auxiliaryCamera: String? = null,
    onSolveAuxiliary: (suspend () -> RemotePlateSolveOutcome)? = null,
    onSolved: (PlateSolveResult) -> Unit = {},
    recordingsDir: File? = null,
    capturesDir: File? = null,
    excludeFile: File? = null,
    onViewFraming: ((SolvedFrameFraming) -> Unit)? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val d50Manager = remember { D50Manager(context.applicationContext) }
    val runner = remember { AstapRunner(context.applicationContext) }
    val solveEngine: ImagePlateSolver = solver ?: runner
    val prefs = remember {
        context.applicationContext.getSharedPreferences("mobile_observatory", android.content.Context.MODE_PRIVATE)
    }

    val canCaptureCurrentFrame = cameraInfo != null && onCaptureCurrentFrame != null
    val supportsCurrentFrame = onCaptureCurrentFrame != null || initialCurrentFrame
    var useFinder by rememberSaveable(initialFile?.absolutePath, initialCurrentFrame) {
        mutableStateOf(initialFile == null && !initialCurrentFrame && !canCaptureCurrentFrame && auxiliaryCamera != null)
    }
    var primaryEstimate by remember { mutableStateOf<PrimaryEstimateUi?>(null) }
    var d50Status by remember { mutableStateOf(d50Manager.status()) }
    var selectedDatabase by remember { mutableStateOf(d50Status.database ?: AstapDatabase.D20) }
    var sourceMode by rememberSaveable(initialFile?.absolutePath, initialCurrentFrame) {
        mutableStateOf(
            resolveInitialPlateSolveSourceMode(
                requestCurrentFrame = initialCurrentFrame,
                hasInitialFile = initialFile != null,
                canCaptureCurrentFrame = canCaptureCurrentFrame || useFinder
            )
        )
    }
    var selectedPath by rememberSaveable(initialFile?.absolutePath, initialCurrentFrame) {
        mutableStateOf(initialFile?.absolutePath)
    }
    var ownedTempFile by remember { mutableStateOf<File?>(null) }
    val selectedFile = remember(selectedPath) { selectedPath?.let(::File) }
    var showImageLibrary by rememberSaveable { mutableStateOf(false) }
    var loadingFile by remember { mutableStateOf(false) }
    var focalLengthText by rememberSaveable {
        mutableStateOf(prefs.getFloat(PREF_PLATE_FOCAL_LENGTH_MM, 0f).takeIf { it > 0f }?.toString() ?: "")
    }
    var pixelSizeText by rememberSaveable {
        mutableStateOf(
            prefs.getFloat(PREF_PLATE_PIXEL_SIZE_UM, 0f).takeIf { it > 0f }
                ?.let { formatPixelSizeUm(it.toDouble()) } ?: ""
        )
    }
    var selectedSensorId by rememberSaveable {
        mutableStateOf(prefs.getString(PREF_PLATE_SENSOR_ID, "") ?: "")
    }
    var searchRadiusText by rememberSaveable {
        mutableStateOf(
            prefs.getFloat(PREF_PLATE_SEARCH_RADIUS_DEG, 30f)
                .takeIf { it.isFinite() && it in 1f..180f }
                ?.let { "%.1f".format(Locale.US, it) }
                ?: "30.0"
        )
    }
    var blindFallback by rememberSaveable {
        mutableStateOf(prefs.getBoolean(PREF_PLATE_BLIND_FALLBACK, true))
    }
    var sensorEdited by rememberSaveable(selectedPath) { mutableStateOf(false) }
    val progressFlow = remember { MutableStateFlow(DownloadProgress()) }
    val progress by progressFlow.collectAsState()
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    val plateSolveFailedText = context.getString(R.string.plate_solve_failed)
    val captureFailedText = context.getString(R.string.plate_solve_current_frame_capture_failed)
    var solving by remember { mutableStateOf(false) }
    var solveJob by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<PlateSolveResult?>(null) }
    var solvedFraming by remember(initialFile, initialCurrentFrame) { mutableStateOf<SolvedFrameFraming?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var useMountHint by remember(mountCoordinates) { mutableStateOf(mountCoordinates != null) }
    var autoSolveAttempted by rememberSaveable(initialFile?.absolutePath, initialCurrentFrame, autoSolve) {
        mutableStateOf(false)
    }

    LaunchedEffect(result) {
        if (!useFinder) result?.takeIf { it.success }?.let(onSolved)
    }

    fun selectImage(file: File, mode: PlateSolveSourceMode) {
        useFinder = false
        sourceMode = mode
        selectedPath = file.absolutePath
        result = null
        solvedFraming = null
        error = null
        autoSolveAttempted = true
    }

    fun selectCurrentFrame(auxiliary: Boolean = false) {
        useFinder = auxiliary
        primaryEstimate = null
        sourceMode = PlateSolveSourceMode.CURRENT_FRAME
        selectedPath = null
        result = null
        solvedFraming = null
        error = null
        autoSolveAttempted = true
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                loadingFile = true
                error = null
                try {
                    selectImage(runner.copyUriToCache(uri), PlateSolveSourceMode.DEVICE_FILE)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = context.getString(R.string.plate_image_load_failed)
                } finally {
                    loadingFile = false
                }
            }
        }
    }

    if (showImageLibrary) {
        AppImagePicker(
            recordingsDir, capturesDir, excludeFile,
            onDismiss = { showImageLibrary = false },
            onSelect = { file -> selectImage(file, PlateSolveSourceMode.LIBRARY_IMAGE); showImageLibrary = false }
        )
    }

    val connectedSensor = remember(cameraInfo) {
        cameraInfo?.let {
            OpticsEquipment.connectedSensor(it.pixelSizeUm, it.sensorWidth, it.sensorHeight, it.name)
        }
    }
    val sensors = remember(connectedSensor) { listOfNotNull(connectedSensor) + OpticsEquipment.defaultSensors }
    val loadedHints by produceState<Pair<File?, FitsSolveHints>?>(null, selectedFile) {
        value = selectedFile to if (selectedFile != null) {
            withContext(Dispatchers.IO) { FitsSolveHintReader.read(selectedFile) }
        } else FitsSolveHints()
    }
    val imageHints = loadedHints?.takeIf { it.first == selectedFile }?.second ?: FitsSolveHints()
    val isCurrentFrame = sourceMode == PlateSolveSourceMode.CURRENT_FRAME
    val automaticSensor = PlateSolveOptics.imageSensor(imageHints, context.getString(R.string.solve_image_sensor))
        ?: connectedSensor.takeIf { isCurrentFrame }

    LaunchedEffect(sensors, selectedSensorId, imageHints, automaticSensor, sensorEdited) {
        if (sensors.none { it.id == selectedSensorId }) {
            selectedSensorId = OpticsEquipment.matchCatalogSensor(
                imageHints.width, imageHints.height, pixelSizeText.toDoubleOrNull()
            )?.id ?: OpticsEquipment.CUSTOM_SENSOR_ID
        }
        if (!sensorEdited && automaticSensor == null && selectedSensorId == OpticsEquipment.CUSTOM_SENSOR_ID &&
            imageHints.width > 0 && imageHints.height > 0
        ) {
            OpticsEquipment.matchCatalogSensor(imageHints.width, imageHints.height, pixelSizeText.toDoubleOrNull())
                ?.let { selectedSensorId = it.id }
        }
        val sensor = sensors.firstOrNull { it.id == selectedSensorId }
        if (sensor != null && sensor.id != OpticsEquipment.CUSTOM_SENSOR_ID) {
            val formatted = formatPixelSizeUm(sensor.pixelSizeUm)
            if (pixelSizeText != formatted) pixelSizeText = formatted
        }
    }

    LaunchedEffect(imageHints) {
        if (focalLengthText.isBlank() && imageHints.focalLengthMm?.let { it.isFinite() && it > 0 } == true) {
            focalLengthText = "%.1f".format(Locale.US, imageHints.focalLengthMm)
        }
    }
    val manualSensor = sensors.firstOrNull { it.id == selectedSensorId }
    val typedPixel = pixelSizeText.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
    val inputPixel = automaticSensor?.pixelSizeUm ?: manualSensor?.let { pixelSizeForSensor(it, typedPixel) } ?: typedPixel
    val catalogHeight = (automaticSensor ?: manualSensor)
        ?.takeIf { it.id != OpticsEquipment.CUSTOM_SENSOR_ID }?.heightPx ?: 0
    val userFocal = focalLengthText.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
    val searchRadius = parsePlateSolveSearchRadiusDeg(searchRadiusText)
    val previewHints = when {
        isCurrentFrame && selectedFile == null -> cameraFrameHints
        isCurrentFrame && imageHints.height > 0 -> imageHints
        isCurrentFrame -> cameraFrameHints
        selectedFile == null -> cameraFrameHints
        else -> imageHints
    }
    val scale = PlateSolveOptics.scaleHint(
        hints = if (previewHints.height > 0) previewHints else previewHints.copy(height = catalogHeight),
        userFocalLengthMm = userFocal,
        userPixelSizeUm = inputPixel
    )
    val computedFovDeg = scale.fovHeightDeg
    val hintText = formatSolveHintSummary(
        width = scale.width,
        height = scale.height,
        pixelSizeUm = scale.pixelSizeUm,
        binning = scale.binning,
        focalLengthMm = scale.focalLengthMm,
        fovHeightDeg = scale.fovHeightDeg
    )

    fun solveNow(reusePreCaptured: Boolean = false) {
        if (solving) return
        if (useFinder) {
            val run = onSolveAuxiliary ?: return
            val label = auxiliaryCamera ?: return
            solving = true
            error = null
            result = null
            solvedFraming = null
            primaryEstimate = null
            solveJob = scope.launch {
                try {
                    val outcome = run()
                    result = outcome.result
                    primaryEstimate = outcome.primaryEstimate?.let {
                        PrimaryEstimateUi(it.direction.raDeg, it.direction.decDeg, it.uncertaintyDeg, it.absoluteUtcMs)
                    }
                    solvedFraming = SolvedFrameFraming.fromSolveResult(outcome.result, outcome.hints, label,
                        SolvedFramingSource.AUXILIARY)
                } catch (cancelled: CancellationException) {
                    result = PlateSolveResult(false, context.getString(R.string.stopped))
                    throw cancelled
                } catch (failure: Exception) {
                    result = PlateSolveResult(false, failure.message ?: plateSolveFailedText)
                } finally {
                    solving = false
                    solveJob = null
                }
            }
            return
        }
        val focal = focalLengthText.toFloatOrNull()?.takeIf { it > 0f }
        val pixel = pixelSizeText.toFloatOrNull()?.takeIf { it > 0f }
        val radius = searchRadius ?: 30.0
        val blind = blindFallback
        val fallbackPixel = inputPixel
        val fallbackHeight = catalogHeight
        val currentFrame = isCurrentFrame
        val existingFile = selectedFile
        val needsCapture = currentFrame && (!reusePreCaptured || existingFile == null) && onCaptureCurrentFrame != null
        if (!needsCapture && existingFile == null) return
        prefs.edit().apply {
            focal?.let { putFloat(PREF_PLATE_FOCAL_LENGTH_MM, it) }
            pixel?.let { putFloat(PREF_PLATE_PIXEL_SIZE_UM, it) }
            putString(PREF_PLATE_SENSOR_ID, selectedSensorId)
            putFloat(PREF_PLATE_SEARCH_RADIUS_DEG, radius.toFloat())
            putBoolean(PREF_PLATE_BLIND_FALLBACK, blind)
        }.apply()
        solveJob = scope.launch {
            solving = true
            error = null
            result = null
            solvedFraming = null
            try {
                val file = if (needsCapture) {
                    val captured = onCaptureCurrentFrame?.invoke(focal) ?: error(captureFailedText)
                    val previousOwned = ownedTempFile
                    ownedTempFile = captured
                    if (previousOwned != null && previousOwned.absolutePath != captured.absolutePath) {
                        withContext(Dispatchers.IO) { previousOwned.delete() }
                    }
                    selectedPath = captured.absolutePath
                    captured
                } else {
                    existingFile ?: return@launch
                }
                val cameraLabel = if (currentFrame) {
                    cameraInfo?.name?.takeIf(String::isNotBlank) ?: context.getString(R.string.solved_framing_camera)
                } else file.nameWithoutExtension
                val framingSource = if (currentFrame) {
                    SolvedFramingSource.CURRENT_FRAME
                } else {
                    SolvedFramingSource.OFFLINE_IMAGE
                }
                val hints = withContext(Dispatchers.IO) { FitsSolveHintReader.read(file) }
                val scalePixel = PlateSolveOptics.pixelSizeForImage(hints, fallbackPixel)
                val fov = PlateSolveOptics.astapFovDeg(
                    hints = hints,
                    userFocalLengthMm = focal?.toDouble(),
                    userPixelSizeUm = scalePixel,
                    catalogHeightPx = fallbackHeight
                )
                if (fov == null) {
                    result = PlateSolveResult(false, context.getString(R.string.plate_solve_need_optics))
                    return@launch
                }
                result = if (PlateSolveRouting.select(
                        PlateSolveInputKind.EXTERNAL_CAMERA,
                        focal?.toDouble()
                    ) == PlateSolveEngine.ASTAP
                ) {
                    val hint = if (useMountHint) mountCoordinates else null
                    val activeSolver: ImagePlateSolver = when {
                        solver == null -> runner
                        solver is VirtualObservatorySession && !solver.ownsCaptureFile(file) -> runner
                        else -> solver
                    }
                    val solved = activeSolver.solveWithFallback(file, fov, hint, radius, blind)
                    solved.copy(
                        measuredFocalLengthMm = PlateSolveOptics.impliedFocalLengthMm(
                            scalePixel,
                            solved.arcsecPerPixel,
                            hints.binning
                        )
                    ).also { solvedResult ->
                        if (selectedPath == file.absolutePath) {
                            solvedFraming = SolvedFrameFraming.fromSolveResult(
                                solvedResult,
                                hints,
                                cameraLabel,
                                framingSource
                            )
                        }
                    }
                } else {
                    PlateSolveResult(false, context.getString(R.string.plate_solve_need_optics))
                }
            } catch (cancelled: CancellationException) {
                result = PlateSolveResult(false, context.getString(R.string.stopped))
                throw cancelled
            } catch (failure: Throwable) {
                result = PlateSolveResult(
                    success = false,
                    message = failure.message ?: plateSolveFailedText,
                    log = failure.stackTraceToString()
                )
            } finally {
                solving = false
                solveJob = null
            }
        }
    }

    val useInjectedSolver = solver != null && (
        solver !is VirtualObservatorySession ||
            isCurrentFrame ||
            selectedFile?.let { solver.ownsCaptureFile(it) } == true
        )
    val solverReady = if (useInjectedSolver) solver!!.ready else d50Status.installed
    val hasFileReady = selectedFile != null && loadedHints?.first == selectedFile
    val hasSource = if (isCurrentFrame) (canCaptureCurrentFrame || hasFileReady) else hasFileReady
    val canSolve = plateSolveRunEnabled(
        canControl = !progress.active && !solving && !loadingFile,
        hasSource = if (useFinder) auxiliaryCamera != null && onSolveAuxiliary != null else hasSource,
        paramsValid = if (useFinder) d50Status.installed else userFocal != null && solverReady && computedFovDeg != null && searchRadius != null
    )
    IrisPageHelp {
        "ASTAP sourceMode=${sourceMode.name} inputSelected=${selectedFile != null} databaseInstalled=$solverReady" +
            " downloading=${progress.active} scaleKnown=${computedFovDeg != null} solveEnabled=$canSolve" +
            " solving=$solving lastSuccess=${result?.success ?: "unknown"} errorShown=${error != null}"
    }
    LaunchedEffect(autoSolve, canSolve, initialFile?.absolutePath, initialCurrentFrame) {
        if (autoSolve && !autoSolveAttempted && canSolve) {
            autoSolveAttempted = true
            solveNow(reusePreCaptured = true)
        }
    }

    val databaseUi = PlateSolveDatabaseUi(
        selected = selectedDatabase.toSolveKind(),
        installed = d50Status.installed,
        installedKind = d50Status.database?.toSolveKind(),
        installedFileCount = d50Status.fileCount,
        installedBytesText = formatBytes(d50Status.totalBytes),
        selectedDownloadSize = selectedDatabase.downloadSizeDescription,
        downloading = progress.active,
        downloadFraction = if (progress.totalBytes > 0) {
            progress.bytesRead.toFloat() / progress.totalBytes
        } else null,
        downloadMessage = progress.message,
        downloadBytesText = if (progress.totalBytes > 0) {
            "${formatBytes(progress.bytesRead)} / ${formatBytes(progress.totalBytes)}"
        } else null
    )
    val solvedFrame = solvedFraming
    val viewFraming = onViewFraming
    val openFraming: (() -> Unit)? = if (solvedFrame != null && viewFraming != null) {
        val frame = solvedFrame
        val open = viewFraming
        { open(frame) }
    } else null
    val displayResult = result?.toPlateSolveResultUi(openFraming != null)?.copy(
        auxiliary = useFinder, primaryEstimate = primaryEstimate.takeIf { useFinder })

    SharedPlateSolvePage(
        state = PlateSolvePageUi(
            title = PlateSolvePageTitle.PLATE_SOLVE,
            source = PlateSolveSourceUi(
                mode = sourceMode,
                supportsCurrentFrame = supportsCurrentFrame,
                currentFrameAvailable = cameraInfo != null,
                currentFrameLabel = cameraInfo?.name,
                supportsDeviceFile = true,
                hostBacked = false,
                fileName = selectedFile?.name,
                hintText = hintText,
                loading = loadingFile,
                enabled = !progress.active && !solving && !loadingFile,
                onChooseCurrentFrame = { selectCurrentFrame() },
                auxiliarySelected = useFinder,
                auxiliaryCamera = auxiliaryCamera,
                onChooseAuxiliary = { selectCurrentFrame(true) },
                onOpenImageLibrary = { showImageLibrary = true },
                onOpenDeviceFile = {
                    picker.launch(arrayOf("image/*", "application/fits", "application/octet-stream", "*/*"))
                }
            ),
            database = databaseUi,
            optics = SolveOpticsUi(
                focalLengthText = focalLengthText,
                onFocalLengthChange = { autoSolveAttempted = true; focalLengthText = it },
                pixelSizeText = pixelSizeText,
                onPixelSizeChange = { autoSolveAttempted = true; sensorEdited = true; pixelSizeText = it },
                selectedSensorId = selectedSensorId,
                onSensorSelected = { sensor ->
                    autoSolveAttempted = true
                    sensorEdited = true
                    selectedSensorId = sensor.id
                    pixelSizeText = formatPixelSizeUm(sensor.pixelSizeUm)
                },
                sensors = sensors,
                computedFovHeightDeg = computedFovDeg,
                enabled = !progress.active && !solving,
                automaticSensor = automaticSensor
            ),
            mountCoordinates = mountCoordinates?.let { "${it.formatRa()}  ${it.formatDec()}" },
            useMountHint = useMountHint,
            mountHintEditable = !progress.active && !solving,
            searchRadiusText = searchRadiusText,
            showBlindFallback = true,
            blindFallback = blindFallback,
            solving = solving,
            canSolve = canSolve,
            runLabel = if (isCurrentFrame && canCaptureCurrentFrame) {
                PlateSolveRunLabel.CAPTURE_AND_SOLVE
            } else {
                PlateSolveRunLabel.SOLVE
            },
            error = error,
            result = displayResult
        ),
        actions = PlateSolvePageActions(
            onBack = {
                solveJob?.cancel()
                onBack()
            },
            onSelectDatabase = { selectedDatabase = it.toAstapDatabase() },
            onDownloadDatabase = {
                autoSolveAttempted = true
                if (downloadJob?.isActive != true && !progressFlow.value.active) {
                    progressFlow.value = DownloadProgress(
                        active = true,
                        message = "Preparing ${selectedDatabase.displayName}..."
                    )
                    downloadJob = scope.launch {
                        error = null
                        try {
                            withContext(Dispatchers.IO) {
                                d50Manager.downloadAndInstall(selectedDatabase) { update ->
                                    progressFlow.value = update
                                }
                            }
                            d50Status = d50Manager.status()
                            progressFlow.value = DownloadProgress(active = false)
                        } catch (cancelled: CancellationException) {
                            progressFlow.value = DownloadProgress(
                                active = false,
                                message = context.getString(R.string.download_cancelled)
                            )
                            throw cancelled
                        } catch (failure: Throwable) {
                            error = failure.message ?: context.getString(R.string.download_failed)
                            progressFlow.value = DownloadProgress(active = false)
                        }
                    }
                }
            },
            onCancelDownload = { downloadJob?.cancel() },
            onDeleteDatabase = {
                d50Manager.deleteDatabase()
                d50Status = d50Manager.status()
            },
            onSearchRadiusChange = { autoSolveAttempted = true; searchRadiusText = it },
            onBlindFallbackChange = { autoSolveAttempted = true; blindFallback = it },
            onMountHintChange = { useMountHint = it },
            onSolve = { solveNow(reusePreCaptured = false) },
            onStop = if (solving) {
                { solveJob?.cancel() }
            } else null,
            onOpenFraming = openFraming
        )
    )
}

internal sealed interface RemotePlateSolveSource {
    data object CurrentFrame : RemotePlateSolveSource
    data class HostFile(val fileId: String, val name: String) : RemotePlateSolveSource
}

@Composable
internal fun RemotePlateSolveScreen(
    remoteClient: RemoteClientController,
    remoteState: RemoteClientState,
    initialSource: RemotePlateSolveSource? = null,
    autoSolve: Boolean = false,
    mountCoordinates: MountCoordinates? = null,
    cameraInfo: CameraInfo? = null,
    cameraFrameHints: FitsSolveHints = PlateSolveOptics.cameraHints(cameraInfo),
    onSolved: (PlateSolveResult) -> Unit = {},
    onViewFraming: ((SolvedFrameFraming) -> Unit)? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.applicationContext.getSharedPreferences("mobile_observatory", android.content.Context.MODE_PRIVATE)
    }
    val connectedSensor = remember(cameraInfo) {
        cameraInfo?.let {
            OpticsEquipment.connectedSensor(it.pixelSizeUm, it.sensorWidth, it.sensorHeight, it.name)
        }
    }
    val sensors = remember(connectedSensor) { listOfNotNull(connectedSensor) + OpticsEquipment.defaultSensors }
    val initialHostFile = initialSource as? RemotePlateSolveSource.HostFile
    val auxiliaryCamera = remoteClient.auxiliarySolveCamera()
    var useFinder by rememberSaveable(initialSource) {
        mutableStateOf(initialSource == null && cameraInfo == null && auxiliaryCamera != null)
    }
    var primaryEstimate by remember { mutableStateOf<PrimaryEstimateUi?>(null) }
    var sourceMode by rememberSaveable(initialSource) {
        mutableStateOf(
            resolveInitialPlateSolveSourceMode(
                requestCurrentFrame = initialSource is RemotePlateSolveSource.CurrentFrame,
                hasInitialFile = initialHostFile != null,
                canCaptureCurrentFrame = cameraInfo != null || useFinder
            )
        )
    }
    var hostFileId by rememberSaveable(initialHostFile?.fileId) { mutableStateOf(initialHostFile?.fileId) }
    var hostFileName by rememberSaveable(initialHostFile?.name) { mutableStateOf(initialHostFile?.name) }
    var focalLengthText by rememberSaveable {
        mutableStateOf(prefs.getFloat(PREF_PLATE_FOCAL_LENGTH_MM, 0f).takeIf { it > 0f }?.toString() ?: "")
    }
    var pixelSizeText by rememberSaveable {
        mutableStateOf(
            prefs.getFloat(PREF_PLATE_PIXEL_SIZE_UM, 0f).takeIf { it > 0f }
                ?.let { formatPixelSizeUm(it.toDouble()) } ?: ""
        )
    }
    var selectedSensorId by rememberSaveable {
        mutableStateOf(
            prefs.getString(PREF_PLATE_SENSOR_ID, "")?.takeIf(String::isNotBlank)
                ?: connectedSensor?.id
                ?: OpticsEquipment.CUSTOM_SENSOR_ID
        )
    }
    var searchRadiusText by rememberSaveable {
        mutableStateOf(
            prefs.getFloat(PREF_PLATE_SEARCH_RADIUS_DEG, 30f)
                .takeIf { it.isFinite() && it in 1f..180f }
                ?.let { "%.1f".format(Locale.US, it) }
                ?: "30.0"
        )
    }
    var blindFallback by rememberSaveable {
        mutableStateOf(prefs.getBoolean(PREF_PLATE_BLIND_FALLBACK, true))
    }
    var useMountHint by rememberSaveable { mutableStateOf(mountCoordinates != null) }
    var solving by remember { mutableStateOf(false) }
    var solveJob by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<PlateSolveResult?>(null) }
    var solvedHints by remember { mutableStateOf(FitsSolveHints()) }
    var framing by remember { mutableStateOf<SolvedFrameFraming?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var autoSolveAttempted by rememberSaveable(initialSource, autoSolve) { mutableStateOf(false) }
    var showFilePicker by rememberSaveable { mutableStateOf(false) }
    val fileList by remoteClient.fileList.collectAsStateWithPageLifecycle()
    val solvableFiles = remember(fileList.files) {
        fileList.files.filter {
            it.kind.uppercase() in setOf("FIT", "FITS", "JPG", "JPEG", "PNG")
        }
    }

    LaunchedEffect(sensors, selectedSensorId) {
        if (sensors.none { it.id == selectedSensorId }) {
            selectedSensorId = OpticsEquipment.matchCatalogSensor(
                pixelSizeUm = pixelSizeText.toDoubleOrNull()
            )?.id ?: OpticsEquipment.CUSTOM_SENSOR_ID
        }
        val sensor = sensors.firstOrNull { it.id == selectedSensorId }
        if (sensor != null && sensor.id != OpticsEquipment.CUSTOM_SENSOR_ID) {
            val formatted = formatPixelSizeUm(sensor.pixelSizeUm)
            if (pixelSizeText != formatted) pixelSizeText = formatted
        }
    }
    LaunchedEffect(showFilePicker) {
        if (showFilePicker) remoteClient.refreshFileList(null, "", 0, 200)
    }

    val isCurrentFrame = sourceMode == PlateSolveSourceMode.CURRENT_FRAME
    val automaticSensor = if (isCurrentFrame) {
        connectedSensor
    } else {
        PlateSolveOptics.imageSensor(solvedHints, context.getString(R.string.solve_image_sensor))
    }
    val manualSensor = sensors.firstOrNull { it.id == selectedSensorId }
    val typedPixel = pixelSizeText.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    val selectedPixel = automaticSensor?.pixelSizeUm
        ?: manualSensor?.let { pixelSizeForSensor(it, typedPixel) }
        ?: typedPixel
    val catalogHeight = (automaticSensor ?: manualSensor)
        ?.takeIf { it.id != OpticsEquipment.CUSTOM_SENSOR_ID }?.heightPx ?: 0
    val focalLength = focalLengthText.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    val searchRadius = parsePlateSolveSearchRadiusDeg(searchRadiusText)
    val hintsForFov = if (isCurrentFrame) cameraFrameHints else solvedHints
    val scale = PlateSolveOptics.scaleHint(
        hints = if (hintsForFov.height > 0) hintsForFov else hintsForFov.copy(height = catalogHeight),
        userFocalLengthMm = focalLength,
        userPixelSizeUm = selectedPixel
    )
    val computedFovHeightDeg = scale.fovHeightDeg
    val hintText = formatSolveHintSummary(
        width = scale.width,
        height = scale.height,
        pixelSizeUm = scale.pixelSizeUm,
        binning = scale.binning,
        focalLengthMm = scale.focalLengthMm,
        fovHeightDeg = scale.fovHeightDeg
    )
    val supportsRemoteSolve = "plate.solve" in remoteState.capabilities
    val isController = remoteState.role == RemoteSessionRole.CONTROL && remoteState.isController
    val sourceReady = if (useFinder) auxiliaryCamera != null else if (isCurrentFrame) cameraInfo != null else !hostFileId.isNullOrBlank()
    val canSolve = plateSolveRunEnabled(
        canControl = !solving,
        hasSource = sourceReady,
        paramsValid = supportsRemoteSolve && isController && (useFinder || searchRadius != null)
    )
    val solveFailedText = context.getString(R.string.plate_solve_failed)

    fun solveNow() {
        if (solving) return
        if (!supportsRemoteSolve) {
            error = context.getString(R.string.remote_feature_unavailable)
            return
        }
        if (!isController) {
            error = context.getString(R.string.remote_client_view_only)
            return
        }
        val fileId = hostFileId
        if (!isCurrentFrame && fileId.isNullOrBlank()) {
            error = context.getString(R.string.remote_plate_solve_pick_image)
            return
        }
        val radius = searchRadius ?: 30.0
        val blind = blindFallback
        if (!useFinder) prefs.edit().apply {
            focalLength?.let { putFloat(PREF_PLATE_FOCAL_LENGTH_MM, it.toFloat()) }
            selectedPixel?.let { putFloat(PREF_PLATE_PIXEL_SIZE_UM, it.toFloat()) }
            putString(PREF_PLATE_SENSOR_ID, selectedSensorId)
            putFloat(PREF_PLATE_SEARCH_RADIUS_DEG, radius.toFloat())
            putBoolean(PREF_PLATE_BLIND_FALLBACK, blind)
        }.apply()
        solving = true
        error = null
        result = null
        framing = null
        val mountHint = useMountHint && mountCoordinates != null
        val currentFrame = isCurrentFrame
        primaryEstimate = null
        val pickedName = hostFileName
        solveJob = scope.launch {
            try {
                if (useFinder) {
                    val label = checkNotNull(auxiliaryCamera)
                    val value = remoteClient.solveAuxiliaryFrame()
                    result = value.result
                    primaryEstimate = value.remoteEstimate
                    framing = SolvedFrameFraming.fromSolveResult(value.result, value.hints, label, SolvedFramingSource.AUXILIARY)
                    return@launch
                }
                val value = if (currentFrame) {
                    remoteClient.captureAndSolveRemoteCurrentFrame(
                        focalLengthMm = focalLength,
                        pixelSizeUm = selectedPixel,
                        useMountHint = mountHint,
                        searchRadiusDeg = radius,
                        blindFallback = blind
                    )
                } else {
                    remoteClient.solveRemotePlateSolveFile(
                        fileId = requireNotNull(fileId),
                        focalLengthMm = focalLength,
                        pixelSizeUm = selectedPixel,
                        useMountHint = mountHint,
                        searchRadiusDeg = radius,
                        blindFallback = blind
                    )
                }
                result = value.result
                solvedHints = value.hints
                val cameraLabel = if (currentFrame) {
                    cameraInfo?.name?.takeIf(String::isNotBlank)
                        ?: context.getString(R.string.solved_framing_camera)
                } else {
                    pickedName?.substringBeforeLast('.')?.ifBlank { pickedName }
                        ?: context.getString(R.string.solved_framing_camera)
                }
                val framingSource = if (currentFrame) {
                    SolvedFramingSource.CURRENT_FRAME
                } else {
                    SolvedFramingSource.OFFLINE_IMAGE
                }
                framing = SolvedFrameFraming.fromSolveResult(
                    value.result,
                    value.hints,
                    cameraLabel,
                    framingSource
                )
                if (value.result.success) onSolved(value.result)
            } catch (cancelled: CancellationException) {
                result = PlateSolveResult(false, context.getString(R.string.stopped))
                throw cancelled
            } catch (failure: Throwable) {
                error = failure.message?.takeIf(String::isNotBlank) ?: solveFailedText
            } finally {
                solving = false
                solveJob = null
            }
        }
    }

    LaunchedEffect(autoSolve, initialSource) {
        if (!autoSolve || autoSolveAttempted) return@LaunchedEffect
        autoSolveAttempted = true
        if (canSolve && focalLength != null) {
            solveNow()
        }
    }

    val solvedFrame = framing
    val viewFraming = onViewFraming
    val openFraming: (() -> Unit)? = if (solvedFrame != null && viewFraming != null && result?.success == true) {
        val frame = solvedFrame
        val open = viewFraming
        { open(frame) }
    } else null
    val accessNotice = when {
        !isController -> PlateSolveAccessNotice.VIEW_ONLY
        !supportsRemoteSolve -> PlateSolveAccessNotice.FEATURE_UNAVAILABLE
        else -> null
    }

    SharedPlateSolvePage(
        state = PlateSolvePageUi(
            title = PlateSolvePageTitle.PLATE_SOLVE,
            source = PlateSolveSourceUi(
                mode = sourceMode,
                supportsCurrentFrame = true,
                currentFrameAvailable = cameraInfo != null,
                currentFrameLabel = cameraInfo?.name,
                supportsDeviceFile = false,
                hostBacked = true,
                fileName = if (isCurrentFrame) null else hostFileName,
                hintText = hintText,
                enabled = !solving,
                auxiliaryCamera = auxiliaryCamera,
                auxiliarySelected = useFinder,
                onChooseAuxiliary = {
                    autoSolveAttempted = true
                    useFinder = true
                    sourceMode = PlateSolveSourceMode.CURRENT_FRAME
                    solvedHints = FitsSolveHints()
                    error = null
                    result = null
                    primaryEstimate = null
                    framing = null
                },
                onChooseCurrentFrame = {
                    useFinder = false
                    autoSolveAttempted = true
                    sourceMode = PlateSolveSourceMode.CURRENT_FRAME
                    solvedHints = FitsSolveHints()
                    error = null
                    result = null
                    framing = null
                },
                onOpenImageLibrary = {
                    autoSolveAttempted = true
                    showFilePicker = true
                }
            ),
            optics = SolveOpticsUi(
                focalLengthText = focalLengthText,
                onFocalLengthChange = { autoSolveAttempted = true; focalLengthText = it },
                pixelSizeText = pixelSizeText,
                onPixelSizeChange = { autoSolveAttempted = true; pixelSizeText = it },
                selectedSensorId = selectedSensorId,
                onSensorSelected = { sensor ->
                    autoSolveAttempted = true
                    selectedSensorId = sensor.id
                    pixelSizeText = formatPixelSizeUm(sensor.pixelSizeUm)
                },
                sensors = sensors,
                computedFovHeightDeg = computedFovHeightDeg,
                enabled = !solving,
                automaticSensor = automaticSensor
            ),
            mountCoordinates = mountCoordinates?.let { "${it.formatRa()}  ${it.formatDec()}" },
            useMountHint = useMountHint,
            mountHintEditable = !solving,
            searchRadiusText = searchRadiusText,
            showBlindFallback = true,
            blindFallback = blindFallback,
            solving = solving,
            canSolve = canSolve,
            runLabel = if (isCurrentFrame) PlateSolveRunLabel.CAPTURE_AND_SOLVE else PlateSolveRunLabel.SOLVE,
            accessNotice = accessNotice,
            error = error,
            result = result?.toPlateSolveResultUi(openFraming != null)?.copy(
                auxiliary = useFinder, primaryEstimate = primaryEstimate.takeIf { useFinder })
        ),
        actions = PlateSolvePageActions(
            onBack = {
                solveJob?.cancel()
                onBack()
            },
            onSearchRadiusChange = { autoSolveAttempted = true; searchRadiusText = it },
            onBlindFallbackChange = { autoSolveAttempted = true; blindFallback = it },
            onMountHintChange = { useMountHint = it },
            onSolve = ::solveNow,
            onStop = if (solving) {
                { solveJob?.cancel() }
            } else null,
            onOpenFraming = openFraming
        )
    )
    if (showFilePicker) {
        HostSolvePicker(
            names = solvableFiles.map { it.name },
            loading = fileList.loading,
            error = fileList.error,
            onClose = { showFilePicker = false },
            onPick = { index ->
                val entry = solvableFiles[index]
                useFinder = false
                sourceMode = PlateSolveSourceMode.LIBRARY_IMAGE
                hostFileId = entry.id
                hostFileName = entry.name
                solvedHints = FitsSolveHints()
                showFilePicker = false
                error = null
                result = null
                framing = null
            }
        )
    }
}

private fun PlateSolveResult.toPlateSolveResultUi(framingAvailable: Boolean): PlateSolveResultUi {
    return buildPlateSolveResultUi(
        success = success,
        message = message,
        elapsedMs = elapsedMs,
        matchedStars = matchedStars,
        confidence = confidence,
        raDeg = raDeg,
        decDeg = decDeg,
        raHms = raHms,
        decDms = decDms,
        fovWidthDeg = fovWidthDeg,
        fovHeightDeg = fovHeightDeg,
        rotationDeg = rotationDeg,
        arcsecPerPixel = arcsecPerPixel,
        rmsResidualDeg = rmsResidualDeg,
        measuredFocalLengthMm = measuredFocalLengthMm,
        wcsHeaderPath = wcsHeaderPath,
        log = log,
        framingAvailable = framingAvailable
    )
}

private fun formatSolveHintSummary(
    width: Int,
    height: Int,
    pixelSizeUm: Double?,
    binning: Int,
    focalLengthMm: Double?,
    fovHeightDeg: Double?
): String = buildString {
    if (width > 0 && height > 0) append("${width}x${height}")
    if (pixelSizeUm != null) append("  pixel=${formatPixelSizeUm(pixelSizeUm)}um")
    if (width > 0 && height > 0 || pixelSizeUm != null) append("  bin=$binning")
    if (focalLengthMm != null) append("  focal=${"%.1f".format(Locale.US, focalLengthMm)}mm")
    fovHeightDeg?.let { append("  fovH=${"%.4f".format(Locale.US, it)}°") }
}.trim()

private fun AstapDatabase.toSolveKind(): PlateSolveDatabaseKind = when (this) {
    AstapDatabase.D20 -> PlateSolveDatabaseKind.D20
    AstapDatabase.D50 -> PlateSolveDatabaseKind.D50
}

private fun PlateSolveDatabaseKind.toAstapDatabase(): AstapDatabase = when (this) {
    PlateSolveDatabaseKind.D20 -> AstapDatabase.D20
    PlateSolveDatabaseKind.D50 -> AstapDatabase.D50
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "--"
    val mb = bytes / 1024.0 / 1024.0
    return if (mb < 1024) "%.1f MB".format(Locale.US, mb)
    else "%.2f GB".format(Locale.US, mb / 1024.0)
}
