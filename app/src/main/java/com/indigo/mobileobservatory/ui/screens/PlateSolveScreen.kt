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
import com.indigo.mobileobservatory.astrometry.PlateSolveEngine
import com.indigo.mobileobservatory.astrometry.PlateSolveInputKind
import com.indigo.mobileobservatory.astrometry.PlateSolveOptics
import com.indigo.mobileobservatory.astrometry.PlateSolveResult
import com.indigo.mobileobservatory.astrometry.PlateSolveRouting
import com.indigo.mobileobservatory.astrometry.SolvedFrameFraming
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

@Composable
fun PlateSolveScreen(
    initialFile: File? = null,
    autoSolve: Boolean = false,
    mountCoordinates: MountCoordinates? = null,
    cameraInfo: CameraInfo? = null,
    cameraFrameHints: FitsSolveHints = PlateSolveOptics.cameraHints(cameraInfo),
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
    val prefs = remember {
        context.applicationContext.getSharedPreferences("mobile_observatory", android.content.Context.MODE_PRIVATE)
    }

    var d50Status by remember { mutableStateOf(d50Manager.status()) }
    var selectedDatabase by remember { mutableStateOf(d50Status.database ?: AstapDatabase.D20) }
    var selectedPath by rememberSaveable(initialFile?.absolutePath) { mutableStateOf(initialFile?.absolutePath) }
    val selectedFile = remember(selectedPath) { selectedPath?.let(::File) }
    var showImageLibrary by rememberSaveable { mutableStateOf(false) }
    var loadingFile by remember { mutableStateOf(false) }
    var focalLengthText by rememberSaveable {
        mutableStateOf(prefs.getFloat("plate_focal_length_mm", 0f).takeIf { it > 0f }?.toString() ?: "")
    }
    var pixelSizeText by rememberSaveable {
        mutableStateOf(
            prefs.getFloat("plate_pixel_size_um", 0f).takeIf { it > 0f }
                ?.let { formatPixelSizeUm(it.toDouble()) } ?: ""
        )
    }
    var selectedSensorId by rememberSaveable {
        mutableStateOf(prefs.getString("plate_sensor_id", "") ?: "")
    }
    var sensorEdited by rememberSaveable(selectedPath) { mutableStateOf(false) }
    val progressFlow = remember { MutableStateFlow(DownloadProgress()) }
    val progress by progressFlow.collectAsState()
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    val plateSolveFailedText = context.getString(R.string.plate_solve_failed)
    var solving by remember { mutableStateOf(false) }
    var solveJob by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<PlateSolveResult?>(null) }
    var solvedFraming by remember(initialFile) { mutableStateOf<SolvedFrameFraming?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var useMountHint by remember(mountCoordinates) { mutableStateOf(mountCoordinates != null) }
    var autoSolveAttempted by rememberSaveable(initialFile?.absolutePath, autoSolve) { mutableStateOf(false) }

    LaunchedEffect(result) {
        result?.takeIf { it.success }?.let(onSolved)
    }

    fun selectImage(file: File) {
        selectedPath = file.absolutePath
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
                    selectImage(runner.copyUriToCache(uri))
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
            onSelect = { file -> selectImage(file); showImageLibrary = false }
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
    val currentCameraInput = selectedFile == null || autoSolve && selectedFile == initialFile
    val automaticSensor = PlateSolveOptics.imageSensor(imageHints, context.getString(R.string.solve_image_sensor))
        ?: connectedSensor.takeIf { currentCameraInput }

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
    val previewHints = if (selectedFile == null) cameraFrameHints else imageHints
    val scale = PlateSolveOptics.scaleHint(
        hints = if (previewHints.height > 0) previewHints else previewHints.copy(height = catalogHeight),
        userFocalLengthMm = userFocal,
        userPixelSizeUm = inputPixel
    )
    val computedFovDeg = scale.fovHeightDeg
    val hintText = buildString {
        if (scale.width > 0 && scale.height > 0) append("${scale.width}x${scale.height}")
        if (scale.pixelSizeUm != null) append("  pixel=${formatPixelSizeUm(scale.pixelSizeUm)}um")
        append("  bin=${scale.binning}")
        if (scale.focalLengthMm != null) append("  focal=${"%.1f".format(Locale.US, scale.focalLengthMm)}mm")
        scale.fovHeightDeg?.let { append("  fovH=${"%.4f".format(Locale.US, it)}°") }
    }.trim()

    fun solveSelectedFile() {
        val file = selectedFile ?: return
        val focal = focalLengthText.toFloatOrNull()?.takeIf { it > 0f }
        val pixel = pixelSizeText.toFloatOrNull()?.takeIf { it > 0f }
        val fallbackPixel = inputPixel
        val fallbackHeight = catalogHeight
        val currentFrame = autoSolve && file == initialFile
        val cameraLabel = if (currentFrame) {
            cameraInfo?.name?.takeIf(String::isNotBlank) ?: context.getString(R.string.solved_framing_camera)
        } else file.nameWithoutExtension
        prefs.edit().apply {
            focal?.let { putFloat("plate_focal_length_mm", it) }
            pixel?.let { putFloat("plate_pixel_size_um", it) }
            putString("plate_sensor_id", selectedSensorId)
        }.apply()
        solveJob = scope.launch {
            solving = true
            error = null
            result = null
            solvedFraming = null
            try {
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
                    val solved = runner.solve(file, fov, if (useMountHint) mountCoordinates else null)
                    solved.copy(
                        measuredFocalLengthMm = PlateSolveOptics.impliedFocalLengthMm(
                            scalePixel,
                            solved.arcsecPerPixel,
                            hints.binning
                        )
                    ).also { solvedResult ->
                        if (selectedPath == file.absolutePath) {
                            solvedFraming = SolvedFrameFraming.fromSolveResult(solvedResult, hints, cameraLabel)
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

    val canSolve = plateSolveRunEnabled(
        canControl = !progress.active && !solving && !loadingFile,
        hasSource = selectedFile != null && loadedHints?.first == selectedFile && userFocal != null &&
            d50Status.installed && computedFovDeg != null
    )
    IrisPageHelp {
        "ASTAP inputSelected=${selectedFile != null} databaseInstalled=${d50Status.installed}" +
            " downloading=${progress.active} scaleKnown=${computedFovDeg != null} solveEnabled=$canSolve" +
            " solving=$solving lastSuccess=${result?.success ?: "unknown"} errorShown=${error != null}"
    }
    LaunchedEffect(autoSolve, canSolve) {
        if (autoSolve && canSolve && !autoSolveAttempted) {
            autoSolveAttempted = true
            solveSelectedFile()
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
    val displayResult = result?.toPlateSolveResultUi(openFraming != null)

    SharedPlateSolvePage(
        state = PlateSolvePageUi(
            title = if (autoSolve) PlateSolvePageTitle.CURRENT_FRAME else PlateSolvePageTitle.PLATE_SOLVE,
            source = PlateSolveSourceUi(
                style = PlateSolveSourceStyle.LOCAL_IMAGES,
                fileName = selectedFile?.name,
                hintText = hintText,
                loading = loadingFile,
                enabled = !progress.active && !solving && !loadingFile,
                onOpenImageLibrary = { showImageLibrary = true },
                onOpenDeviceFile = {
                    picker.launch(arrayOf("image/*", "application/fits", "application/octet-stream", "*/*"))
                }
            ),
            database = databaseUi,
            optics = SolveOpticsUi(
                focalLengthText = focalLengthText,
                onFocalLengthChange = { focalLengthText = it },
                pixelSizeText = pixelSizeText,
                onPixelSizeChange = { sensorEdited = true; pixelSizeText = it },
                selectedSensorId = selectedSensorId,
                onSensorSelected = { sensor ->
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
            mountHintEditable = true,
            solving = solving,
            canSolve = canSolve,
            error = error,
            result = displayResult
        ),
        actions = PlateSolvePageActions(
            onBack = onBack,
            onSelectDatabase = { selectedDatabase = it.toAstapDatabase() },
            onDownloadDatabase = {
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
            onMountHintChange = { useMountHint = it },
            onSolve = ::solveSelectedFile,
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
    var sourceKind by rememberSaveable {
        mutableStateOf(when (initialSource) {
            is RemotePlateSolveSource.HostFile -> "file"
            RemotePlateSolveSource.CurrentFrame -> "current"
            null -> if (cameraInfo != null) "current" else "file"
        })
    }
    var hostFileId by rememberSaveable { mutableStateOf(initialHostFile?.fileId) }
    var hostFileName by rememberSaveable { mutableStateOf(initialHostFile?.name) }
    var focalLengthText by rememberSaveable {
        mutableStateOf(prefs.getFloat("plate_focal_length_mm", 0f).takeIf { it > 0f }?.toString() ?: "")
    }
    var pixelSizeText by rememberSaveable {
        mutableStateOf(
            prefs.getFloat("plate_pixel_size_um", 0f).takeIf { it > 0f }
                ?.let { formatPixelSizeUm(it.toDouble()) } ?: ""
        )
    }
    var selectedSensorId by rememberSaveable {
        mutableStateOf(
            prefs.getString("plate_sensor_id", "")?.takeIf(String::isNotBlank)
                ?: connectedSensor?.id
                ?: OpticsEquipment.CUSTOM_SENSOR_ID
        )
    }
    var useMountHint by rememberSaveable { mutableStateOf(mountCoordinates != null) }
    var solving by remember { mutableStateOf(false) }
    var solveJob by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<PlateSolveResult?>(null) }
    var solvedHints by remember { mutableStateOf(FitsSolveHints()) }
    var framing by remember { mutableStateOf<SolvedFrameFraming?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var autoSolveAttempted by rememberSaveable { mutableStateOf(false) }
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

    val manualSensor = sensors.firstOrNull { it.id == selectedSensorId }
    val typedPixel = pixelSizeText.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    val selectedPixel = manualSensor?.let { pixelSizeForSensor(it, typedPixel) } ?: typedPixel
    val focalLength = focalLengthText.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    val hintsForFov = if (sourceKind == "current") cameraFrameHints else solvedHints
    val computedFovHeightDeg = PlateSolveOptics.astapFovDeg(hintsForFov, focalLength, selectedPixel)
    val supportsRemoteSolve = "plate.solve" in remoteState.capabilities
    val isController = remoteState.role == RemoteSessionRole.CONTROL && remoteState.isController
    val sourceReady = sourceKind == "current" || !hostFileId.isNullOrBlank()
    val canSolve = plateSolveRunEnabled(
        canControl = !solving,
        hasSource = sourceReady,
        paramsValid = supportsRemoteSolve && isController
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
        if (sourceKind == "file" && fileId.isNullOrBlank()) {
            error = context.getString(R.string.remote_plate_solve_pick_image)
            return
        }
        prefs.edit().apply {
            focalLength?.let { putFloat("plate_focal_length_mm", it.toFloat()) }
            selectedPixel?.let { putFloat("plate_pixel_size_um", it.toFloat()) }
            putString("plate_sensor_id", selectedSensorId)
        }.apply()
        solving = true
        error = null
        result = null
        framing = null
        val mountHint = useMountHint && mountCoordinates != null
        solveJob = scope.launch {
            val outcome = runCatching {
                if (sourceKind == "current") {
                    remoteClient.captureAndSolveRemoteCurrentFrame(
                        focalLengthMm = focalLength,
                        pixelSizeUm = selectedPixel,
                        useMountHint = mountHint
                    )
                } else {
                    remoteClient.solveRemotePlateSolveFile(
                        fileId = requireNotNull(fileId),
                        focalLengthMm = focalLength,
                        pixelSizeUm = selectedPixel,
                        useMountHint = mountHint
                    )
                }
            }
            solving = false
            solveJob = null
            outcome.onSuccess { value ->
                result = value.result
                solvedHints = value.hints
                val cameraLabel = cameraInfo?.name?.takeIf(String::isNotBlank)
                    ?: context.getString(R.string.solved_framing_camera)
                framing = SolvedFrameFraming.fromSolveResult(value.result, value.hints, cameraLabel)
                if (value.result.success) onSolved(value.result)
            }.onFailure { failure ->
                error = failure.message?.takeIf(String::isNotBlank) ?: solveFailedText
            }
        }
    }

    LaunchedEffect(autoSolve, canSolve, sourceKind, hostFileId) {
        if (autoSolve && canSolve && !autoSolveAttempted) {
            autoSolveAttempted = true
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
                style = PlateSolveSourceStyle.HOST_FILES,
                currentFrame = sourceKind == "current",
                fileName = if (sourceKind == "current") null else hostFileName,
                enabled = !solving,
                onChooseCurrentFrame = {
                    sourceKind = "current"
                    error = null
                    result = null
                    framing = null
                },
                onChooseHostFile = { showFilePicker = true }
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
                computedFovHeightDeg = computedFovHeightDeg,
                enabled = !solving,
                automaticSensor = connectedSensor
            ),
            mountCoordinates = mountCoordinates?.let { "${it.formatRa()}  ${it.formatDec()}" },
            useMountHint = useMountHint,
            mountHintEditable = !solving,
            solving = solving,
            canSolve = canSolve,
            accessNotice = accessNotice,
            error = error,
            result = result?.toPlateSolveResultUi(openFraming != null)
        ),
        actions = PlateSolvePageActions(
            onBack = {
                solveJob?.cancel()
                onBack()
            },
            onMountHintChange = { useMountHint = it },
            onSolve = ::solveNow,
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
                sourceKind = "file"
                hostFileId = entry.id
                hostFileName = entry.name
                showFilePicker = false
                error = null
                result = null
                framing = null
            }
        )
    }
}

private fun PlateSolveResult.toPlateSolveResultUi(framingAvailable: Boolean): PlateSolveResultUi {
    val lines = buildList {
        if (success) {
            add(SolveResultLineUi(SolveResultField.RA, "${raHms}  (${fmt(raDeg)} deg)"))
            add(SolveResultLineUi(SolveResultField.DEC, "${decDms}  (${fmt(decDeg)} deg)"))
            add(SolveResultLineUi(SolveResultField.FIELD, "${fmt(fovWidthDeg)} x ${fmt(fovHeightDeg)} deg"))
            add(SolveResultLineUi(SolveResultField.SCALE, "${fmt(arcsecPerPixel)} arcsec/px"))
            measuredFocalLengthMm?.let {
                add(SolveResultLineUi(SolveResultField.SOLVED_FOCAL, "%.1f mm".format(Locale.US, it)))
            }
            add(SolveResultLineUi(SolveResultField.ROTATION, "${fmt(rotationDeg)} deg"))
            wcsHeaderPath?.let { add(SolveResultLineUi(SolveResultField.WCS, it)) }
        }
    }
    return PlateSolveResultUi(
        success = success,
        message = message,
        elapsedMs = elapsedMs,
        showMetrics = false,
        lines = lines,
        log = log,
        framingAvailable = framingAvailable && success
    )
}

private fun AstapDatabase.toSolveKind(): PlateSolveDatabaseKind = when (this) {
    AstapDatabase.D20 -> PlateSolveDatabaseKind.D20
    AstapDatabase.D50 -> PlateSolveDatabaseKind.D50
}

private fun PlateSolveDatabaseKind.toAstapDatabase(): AstapDatabase = when (this) {
    PlateSolveDatabaseKind.D20 -> AstapDatabase.D20
    PlateSolveDatabaseKind.D50 -> AstapDatabase.D50
}

private fun fmt(value: Double?): String =
    if (value == null) "--" else "%.6f".format(Locale.US, value)

private fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "--"
    val mb = bytes / 1024.0 / 1024.0
    return if (mb < 1024) "%.1f MB".format(Locale.US, mb)
    else "%.2f GB".format(Locale.US, mb / 1024.0)
}
