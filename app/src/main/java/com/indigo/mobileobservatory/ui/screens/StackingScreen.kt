@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.camera.AutoExposureMode
import com.indigo.mobileobservatory.recording.SerEndianConvention
import com.indigo.mobileobservatory.recording.MediaCategory
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.recording.VideoFileInfo
import com.indigo.mobileobservatory.remote.RemoteFileEntry
import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.ui.components.FullscreenImageViewer
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val LiveStackState.atCaptureLimit get() = phase == LiveStackPhase.PAUSED &&
    reason == LiveStackSession.CAPTURE_LIMIT_REASON
private const val STACK_FULLSCREEN_OPEN_TAG = "stack-fullscreen-open"

@Composable
fun StackingScreen(
    viewModel: CameraViewModel,
    mode: StackMode,
    onBack: () -> Unit,
    onCamera: () -> Unit = onBack,
    onOpenResult: (File?) -> Unit = {},
    initialOfflineSource: File? = null,
    initialOfflineSourceKey: String? = null,
    onInitialOfflineSourceConsumed: (() -> Unit)? = null
) {
    val coordinator = viewModel.stacking
    val task by coordinator.task.collectAsStateWithPageLifecycle()
    val rendering by coordinator.rendering.collectAsStateWithPageLifecycle()
    val live by viewModel.liveStackState.collectAsStateWithPageLifecycle()
    val rendered by coordinator.preview.collectAsStateWithPageLifecycle()
    val sourcePreview by coordinator.sourcePreview.collectAsStateWithPageLifecycle()
    val localCameraFrame by viewModel.previewBitmap.collectAsStateWithPageLifecycle()
    val remoteClient by viewModel.remoteClient.state.collectAsStateWithPageLifecycle()
    val remoteFrame by viewModel.remoteClient.previewFrame.collectAsStateWithPageLifecycle()
    val cameraFrame = if (remoteClient.isRemoteActive) remoteFrame?.bitmap else localCameraFrame
    val showStack by coordinator.showLiveStack.collectAsStateWithPageLifecycle()
    val parameters by coordinator.processing.collectAsStateWithPageLifecycle()
    val backgroundWarning by coordinator.backgroundWarning.collectAsStateWithPageLifecycle()
    val liveTarget by viewModel.stackLiveTarget.collectAsStateWithPageLifecycle()
    val offlineTarget by coordinator.offlineTarget.collectAsStateWithPageLifecycle()
    val target = if (mode == StackMode.LIVE) liveTarget else offlineTarget
    val remoteLive = mode == StackMode.LIVE && remoteClient.isRemoteActive
    val localHasResult = coordinator.hasResult(mode) && !remoteLive
    val calibrationState by coordinator.calibration.state.collectAsStateWithPageLifecycle()
    val targetSelectionEnabled = !calibrationState.busy && task.phase != StackTaskPhase.EXPORTING &&
        !(mode == StackMode.LIVE && task.busy)
    val remoteAuthorized = remoteClient.isRemoteActive && remoteClient.isController
    val cacheLifecycle = rememberStackCacheLifecycle(viewModel, coordinator, remoteAuthorized)
    LaunchedEffect(cacheLifecycle, remoteAuthorized) {
        cacheLifecycle.setAuthorized(remoteAuthorized)
    }
    LaunchedEffect(cacheLifecycle, task.busy, task.phase, task.source?.file?.absolutePath) {
        cacheLifecycle.releaseUnused(StackCacheOwnerState(task.busy, task.source?.file))
    }
    DisposableEffect(cacheLifecycle) {
        onDispose { cacheLifecycle.dispose() }
    }
    val algorithm by coordinator.demosaicAlgorithm.collectAsStateWithPageLifecycle()
    val cfaInterpretation by coordinator.serCfaInterpretation.collectAsStateWithPageLifecycle()
    val recordLimit by viewModel.recordLimit.collectAsStateWithPageLifecycle()
    val recording by viewModel.isRecording.collectAsStateWithPageLifecycle()
    val recordingFrames by viewModel.recordingFrameCount.collectAsStateWithPageLifecycle()
    val scienceReady by viewModel.scienceCaptureReady.collectAsStateWithPageLifecycle()
    val roiApplyState by viewModel.stackRoiApplyState.collectAsStateWithPageLifecycle()
    var roiPlanner by remember { mutableStateOf<StackRoiPanelUi?>(null) }
    LaunchedEffect(viewModel) {
        while (true) {
            roiPlanner = viewModel.stackRoiContext()?.panel(0, viewModel.stackRoiApplyState.value)
            delay(300)
        }
    }
    var readiness by remember { mutableStateOf(viewModel.liveStackStartIssue()) }
    var suggestedBin by remember { mutableStateOf(viewModel.recommendedLiveStackBin()) }
    var suggestedRoi by remember { mutableStateOf(viewModel.recommendedLiveStackRoi()) }
    var diagnostic by remember { mutableStateOf(viewModel.liveStackDiagnostic()) }
    LaunchedEffect(viewModel, scienceReady, live.phase) {
        while (true) {
            readiness = viewModel.liveStackStartIssue()
            suggestedBin = viewModel.recommendedLiveStackBin()
            suggestedRoi = viewModel.recommendedLiveStackRoi()
            diagnostic = viewModel.liveStackDiagnostic()
            delay(500)
        }
    }
    var pendingDiscard by remember(mode, target, task.source?.identity) {
        mutableStateOf<(() -> Unit)?>(null)
    }
    var loadedInitialSourceKey by remember { mutableStateOf<String?>(null) }
    var fullscreenImage by remember { mutableStateOf(false) }
    var fullscreenBitmap by remember { mutableStateOf<Bitmap?>(null) }
    val requestReplace: (() -> Unit) -> Unit = { action ->
        if (coordinator.shouldConfirmReplacement()) pendingDiscard = action else action()
    }
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) requestReplace { coordinator.importFiles(uris) }
    }
    if (initialOfflineSource != null) {
        LaunchedEffect(
            mode, initialOfflineSource.absolutePath, initialOfflineSource.lastModified(),
            initialOfflineSource.length(), initialOfflineSourceKey, task.busy
        ) {
            val file = initialOfflineSource
            if (mode != StackMode.PLANETARY || task.busy) return@LaunchedEffect
            val key = initialOfflineSourceKey
                ?: "${file.absolutePath}:${file.lastModified()}:${file.length()}"
            if (loadedInitialSourceKey == key) return@LaunchedEffect
            if (coordinator.shouldConfirmReplacement(file)) {
                loadedInitialSourceKey = key
                pendingDiscard = {
                    coordinator.open(StackMode.PLANETARY)
                    coordinator.loadFile(file)
                    onInitialOfflineSourceConsumed?.invoke()
                }
            } else {
                loadedInitialSourceKey = key
                coordinator.open(StackMode.PLANETARY)
                coordinator.loadFile(file)
                onInitialOfflineSourceConsumed?.invoke()
            }
        }
    }
    val calibrationUi = StackCalibrationUi(
        selected = calibrationState.selectedIds.keys,
        busy = calibrationState.busy,
        locked = calibrationState.locked
    )
    val sourceUi = task.source?.let { source ->
        StackSourceUi(
            id = source.identity,
            name = source.file.name,
            width = source.width,
            height = source.height,
            bits = source.bits,
            frames = source.frames,
            isBayer = source.isBayer,
            fits = source.fitsFiles.isNotEmpty(),
            fitsCount = source.fitsFiles.size,
            canOverrideCfa = source.canOverrideCfa,
            effectiveLayout = source.effectiveLayout,
            headerColorId = source.headerColorId
        )
    }
    val taskUi = StackTaskUi(
        phase = task.phase.toUi(),
        busy = task.busy,
        completed = task.completed,
        total = task.total,
        message = task.message,
        exportedFiles = task.exportedFiles,
        histogram = task.histogram,
        qualityFrames = task.qualityFrames,
        referenceFrame = task.referenceFrame,
        planetaryStats = task.stats?.let { stats ->
            StackPlanetaryStatsUi(
                selectedFrames = stats.selectedFrames,
                stackedFrames = stats.stackedFrames,
                alignmentPoints = stats.alignmentPoints,
                meanCorrelation = stats.meanCorrelation,
                elapsedMillis = stats.elapsedMillis,
                estimatedPeakBytes = stats.estimatedPeakBytes,
                modeCounts = stats.modeCounts.mapKeys { it.key.name },
                rejectionCounts = stats.rejectionCounts.mapKeys { it.key.name },
                framesWithUnknownExposure = stats.framesWithUnknownExposure
            )
        },
        deepSkyStats = task.deepSkyStats?.let { stats ->
            StackDeepSkyStatsUi(
                acceptedFrames = stats.stack.accepted.toLong(),
                rejectedFrames = stats.stack.rejected.toLong(),
                exposureSeconds = stats.stack.exposureSeconds,
                referenceFrame = stats.referenceFrame,
                referenceStars = stats.referenceQuality?.starCount,
                referenceElongation = stats.referenceQuality?.elongation,
                referenceRegistrationSuccess = stats.referenceQuality?.registrationSuccess,
                unknownExposureFrames = stats.unknownExposureFrames,
                rejectionCounts = stats.rejectionCounts.mapKeys { it.key.name }
            )
        }
    )
    val liveUi = StackLiveUi(
        phase = live.phase,
        generation = live.generation,
        received = live.received,
        accepted = live.accepted,
        rejected = live.rejected,
        dropped = live.dropped,
        exposureSeconds = live.exposureSeconds,
        stars = live.stars,
        rmsPixels = live.rmsPixels,
        rotationDegrees = live.rotationDegrees,
        processingMs = live.processingMs,
        javaPeakBytes = live.javaPeakBytes,
        nativePeakBytes = live.nativePeakBytes,
        reason = live.reason,
        hasResult = coordinator.hasResult(StackMode.LIVE) && !remoteLive,
        isBayer = live.key?.format?.isBayer == true,
        readinessCode = readiness,
        recommendedBin = suggestedBin,
        recommendedRoi = suggestedRoi,
        diagnostic = diagnostic?.let {
            StackBudgetDiagnosticUi(
                startable = it.startable,
                workingBytes = it.workingBytes,
                budgetBytes = it.budgetBytes,
                totalBytes = it.totalBytes,
                systemBudgetBytes = it.systemBudgetBytes
            )
        },
        calibration = calibrationUi,
        offlineLocked = coordinator.offlineWorkspaceActive,
        showStack = showStack,
        recordingFrames = recordingFrames.takeIf { recording },
        atCaptureLimit = live.atCaptureLimit,
        recordLimit = recordLimit,
        processing = parameters,
        algorithm = algorithm,
        backgroundWarning = backgroundWarning,
        exporting = task.phase == StackTaskPhase.EXPORTING,
        exported = task.exportedFiles.isNotEmpty(),
        taskMessage = task.message,
        planner = roiPlanner,
        supportsPlanner = true,
        supportsProcessing = localHasResult,
        recordingActive = recording,
        showOfflineWorkspaceAction = mode == StackMode.LIVE
    )
    val offlineUi = StackOfflineUi(
        source = sourceUi,
        hasResult = coordinator.hasResult(StackMode.PLANETARY),
        processing = parameters,
        demosaicAlgorithm = algorithm,
        cfaInterpretation = cfaInterpretation.name,
        endianConvention = coordinator.endianConvention.name,
        sampleAlignment = coordinator.sampleAlignment.name,
        calibration = calibrationUi,
        memoryBudgetBytes = coordinator.memoryBudgetBytes,
        systemBudgetBytes = coordinator.planningSystemBudget,
        heapLimitBytes = coordinator.heapLimitBytes,
        backgroundWarning = backgroundWarning,
        sourcePreviewAvailable = sourcePreview != null
    )
    val renderedImage = rendered?.asImageBitmap()
    val sourcePreviewImage = sourcePreview?.asImageBitmap()
    val livePreviewImage = (if (remoteLive || !showStack || rendered == null) cameraFrame else rendered)
        ?.asImageBitmap()
    val pagePreview = if (mode == StackMode.LIVE) livePreviewImage else renderedImage
    val pageActions = StackPageActions(
        onBack = onBack,
        onOpenCamera = onCamera,
        onOpenCaptureForRecord = { format ->
            viewModel.setRecordFormat(format)
            onCamera()
        },
        onOpenCaptureForFits = {
            viewModel.setCaptureFrameType(null)
            viewModel.setRecordFormat("FITS")
            onCamera()
        },
        onExport = coordinator::export,
        onConfirmDiscard = {
            val action = pendingDiscard
            pendingDiscard = null
            action?.invoke()
        },
        onCancelDiscard = {
            pendingDiscard = null
            cacheLifecycle.releaseUnused(StackCacheOwnerState(task.busy, task.source?.file))
        },
        onCancelTask = { coordinator.cancel() },
        onCancelRendering = coordinator::cancelRendering,
        targetNeedsConfirm = {
            if (remoteLive) live.phase != LiveStackPhase.EMPTY
            else coordinator.targetChangeNeedsReset(mode)
        },
        onSetTarget = { choice, resetConfirmed ->
            if (mode == StackMode.LIVE) {
                viewModel.setLiveStackTarget(choice, resetConfirmed = resetConfirmed)
            } else {
                coordinator.setTarget(mode, choice, resetConfirmed = resetConfirmed)
            }
        },
        onToggleDisplay = coordinator::toggleLiveDisplay,
        onSetDisplay = { want -> if (showStack != want) coordinator.toggleLiveDisplay() },
        onOpenFullscreen = { image ->
            fullscreenBitmap = image.asAndroidBitmap()
            fullscreenImage = true
        },
        onStartLive = viewModel::startLiveStack,
        onPauseLive = viewModel::pauseLiveStack,
        onResetLive = viewModel::resetLiveStack,
        onUseRecommendedBin = { viewModel.useRecommendedLiveStackBin() },
        onUseRecommendedRoi = { viewModel.useRecommendedLiveStackRoi() },
        onDisableAutoExposure = { viewModel.setAutoExposureMode(AutoExposureMode.OFF) },
        onResumeCapture = viewModel::resumeCaptureForStacking,
        onContinueAfterCaptureLimit = viewModel::continueLiveStackAfterCaptureLimit,
        onSetRecordLimit = viewModel::setRecordLimit,
        planLiveRoi = { choice -> viewModel.stackRoiContext()?.plan(choice) },
        changeLiveRoiBin = { bin ->
            viewModel.setStackPlanningBin(bin)
            true
        },
        applyLiveRoi = { roi, _ ->
            viewModel.stackRoiContext()?.let { viewModel.applyStackRoi(it, roi) } ?: false
        },
        onProcessing = coordinator::updateProcessing,
        onPreset = coordinator::selectPreset,
        onAutoStretch = coordinator::autoStretch,
        onResetProcessing = coordinator::resetProcessing,
        onDemosaic = { value, _ -> coordinator.setDemosaicAlgorithm(value) },
        onCfa = { value, _ ->
            runCatching { SerCfaInterpretation.valueOf(value) }.getOrNull()
                ?.let(coordinator::setSerCfaInterpretation)
        },
        onEndian = { endian, alignment ->
            runCatching {
                SerEndianConvention.valueOf(endian) to SampleAlignment.valueOf(alignment)
            }.getOrNull()?.let { (convention, sampleAlignment) ->
                requestReplace { coordinator.setDecodeOptions(convention, sampleAlignment) }
            }
        },
        onChooseFiles = { documentPicker.launch(arrayOf("*/*")) },
        onAnalyze = { region, local, bin ->
            coordinator.analyze(region.toPixelRoi(), local, bin)
        },
        onStackPlanetary = { percent, count, _, _, _ ->
            coordinator.stack(PlanetarySelection(percent, count))
        },
        onStackDeepSky = { region, bin ->
            coordinator.stackDeepSky(region?.toPixelRoi(), bin)
        },
        onClearOffline = { requestReplace { coordinator.clearPlanetary() } },
        planOffline = { region, bin ->
            coordinator.offlinePlan(region?.toPixelRoi(), bin)?.let { plan ->
                val budget = coordinator.memoryBudgetBytes
                val systemBudget = coordinator.planningSystemBudget
                StackOfflinePlanUi(
                    issue = plan.issue(budget, systemBudget),
                    width = plan.width,
                    height = plan.height,
                    workingBytes = plan.workingBytes,
                    budgetBytes = budget,
                    totalBytes = plan.workingSet().totalBytes,
                    systemBudgetBytes = systemBudget,
                    suggestedBin = (1..4).firstOrNull {
                        it > bin && plan.copy(softwareBin = it).issue(budget, systemBudget) == null
                    },
                    suggestedRoi = plan.suggested(budget, systemBudget)?.let {
                        StackPixelRoiUi(it.left, it.top, it.width, it.height)
                    }
                )
            }
        },
        analysisMatches = { region, local, bin ->
            val input = offlineInputs(region, local, bin, target, task, calibrationState.selectedIds)
            input != null && task.analysisInputs == input
        },
        resultMatches = { region, local, bin, percent, count ->
            val input = offlineInputs(region, local, bin, target, task, calibrationState.selectedIds)
            if (input == null) false else {
                val selection = if (target == StackTarget.PLANETARY &&
                    percent > 0.0 && percent <= 100.0 && (count == null || count > 0L)
                ) PlanetarySelection(percent, count) else null
                val expected = input.copy(selection = selection)
                task.resultInputs != null && task.resultInputs == expected
            }
        },
        onOpenResult = { path -> onOpenResult(path?.let(::File)) },
        onOpenResultsLibrary = { onOpenResult(null) },
        onOpenOfflineWorkspace = { coordinator.open(StackMode.PLANETARY) },
        onOpenLiveWorkspace = { coordinator.open(StackMode.LIVE) },
        onStopMount = viewModel::stopMountMotion,
        onStopRecording = viewModel::stopRecording
    )
    val calibrationSlot: (@Composable (onDismiss: () -> Unit) -> Unit)? = { dismiss ->
        CalibrationPanel(
            viewModel,
            onDismiss = dismiss,
            onCamera = onCamera,
            fitsChoices = mode == StackMode.PLANETARY && target == StackTarget.DEEP_SKY
        )
    }
    val recordingPickerSlot: (@Composable (onDismiss: () -> Unit) -> Unit)? = { dismiss ->
        AppRecordingPicker(
            viewModel,
            onDismiss = dismiss,
            onRemoteDownloaded = { files ->
                cacheLifecycle.retainGroup(files) { group ->
                    viewModel.remoteClient.releaseDownloadedFiles(group)
                }
            },
            onSelect = { file ->
                dismiss()
                if (coordinator.shouldConfirmReplacement(file)) {
                    pendingDiscard = { viewModel.openPlanetaryStack(file) }
                } else viewModel.openPlanetaryStack(file)
            },
            onCamera = { dismiss(); onCamera() },
            onSelectFits = { files ->
                dismiss()
                requestReplace { coordinator.loadFitsFiles(files) }
            },
            deepSkyLights = target == StackTarget.DEEP_SKY
        )
    }
    Box(Modifier.fillMaxSize()) {
        SharedStackWorkflowScreen(
            ui = StackPageUi(
                mode = mode,
                target = target,
                canControl = true,
                targetSelectable = targetSelectionEnabled,
                live = liveUi,
                offline = offlineUi,
                task = taskUi,
                preview = pagePreview,
                sourcePreview = sourcePreviewImage,
                accumulatedPreview = renderedImage,
                backgroundMasks = parameters.background.targetMasks,
                rendering = rendering,
                discardPrompt = pendingDiscard?.let {
                    StackDiscardPromptUi(enabled = !task.busy && !calibrationState.busy)
                }
            ),
            actions = pageActions,
            modifier = Modifier.fillMaxSize(),
            showChrome = true,
            fillHeight = true,
            fullscreenTestTag = STACK_FULLSCREEN_OPEN_TAG,
            calibrationPanel = calibrationSlot,
            recordingPicker = recordingPickerSlot
        )
        if (fullscreenImage) fullscreenBitmap?.let { picture ->
            FullscreenImageViewer(
                bitmap = picture,
                onDismiss = {
                    when {
                        fullscreenImage -> fullscreenImage = false
                    }
                    fullscreenBitmap = null
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

private fun StackTaskPhase.toUi(): StackTaskPhaseUi = when (this) {
    StackTaskPhase.EMPTY -> StackTaskPhaseUi.EMPTY
    StackTaskPhase.READING -> StackTaskPhaseUi.READING
    StackTaskPhase.READY -> StackTaskPhaseUi.READY
    StackTaskPhase.REFERENCE_SELECTION -> StackTaskPhaseUi.REFERENCE_SELECTION
    StackTaskPhase.ANALYZING -> StackTaskPhaseUi.ANALYZING
    StackTaskPhase.ANALYZED -> StackTaskPhaseUi.ANALYZED
    StackTaskPhase.REGISTERING -> StackTaskPhaseUi.REGISTERING
    StackTaskPhase.STACKING -> StackTaskPhaseUi.STACKING
    StackTaskPhase.PROCESSING -> StackTaskPhaseUi.PROCESSING
    StackTaskPhase.EXPORTING -> StackTaskPhaseUi.EXPORTING
    StackTaskPhase.COMPLETE -> StackTaskPhaseUi.COMPLETE
    StackTaskPhase.CANCELLED -> StackTaskPhaseUi.CANCELLED
    StackTaskPhase.FAILED -> StackTaskPhaseUi.FAILED
}

private fun StackPixelRoiUi.toPixelRoi() = PixelRoi(left, top, width, height)

private fun offlineInputs(
    region: StackPixelRoiUi?,
    localAlignment: Boolean,
    softwareBin: Int,
    target: StackTarget,
    task: StackingTaskState,
    calibrationIds: Map<CalibrationType, String>
): OfflineStackInputs? {
    val source = task.source ?: return null
    val roi = region?.toPixelRoi() ?: return null
    return OfflineStackInputs(
        sourceId = source.identity,
        region = roi,
        softwareBin = softwareBin,
        calibrationIds = calibrationIds,
        localAlignment = localAlignment.takeIf { target == StackTarget.PLANETARY }
    )
}

/** Defer both navigation and opening the file until the existing offline result is safe to replace. */
@Composable
internal fun mediaStackAction(vm: CameraViewModel, onOpened: () -> Unit): (File) -> Unit {
    var pending by remember(vm) { mutableStateOf<File?>(null) }
    fun openFile(file: File) {
        vm.openPlanetaryStack(file)
        onOpened()
    }
    pending?.let { file ->
        val task by vm.stacking.task.collectAsStateWithPageLifecycle()
        val calibration by vm.stacking.calibration.state.collectAsStateWithPageLifecycle()
        StackDiscardDialog(live = false, enabled = !task.busy && !calibration.busy,
            onCancel = { pending = null },
            onConfirm = { pending = null; openFile(file) })
    }
    return { file ->
        if (vm.stacking.shouldConfirmReplacement(file)) pending = file else openFile(file)
    }
}

internal fun sameCachedFile(left: File, right: File?): Boolean {
    if (right == null) return false
    val a = runCatching { left.canonicalFile }.getOrElse { left.absoluteFile }
    val b = runCatching { right.canonicalFile }.getOrElse { right.absoluteFile }
    return a == b
}

@Composable
internal fun AppRecordingPicker(vm: CameraViewModel, onDismiss: () -> Unit,
    onSelect: (File) -> Unit, onCamera: () -> Unit, onSelectFits: ((List<File>) -> Unit)? = null,
    onRemoteDownloaded: ((List<File>) -> Unit)? = null,
    fitsOnly: Boolean = false, deepSkyLights: Boolean = false) {
    var refresh by remember { mutableIntStateOf(0) }
    val remoteActive by vm.remoteSessionActive.collectAsStateWithPageLifecycle()
    val remoteFiles by vm.remoteClient.fileList.collectAsStateWithPageLifecycle()
    val recording by vm.isRecording.collectAsStateWithPageLifecycle()
    val finalizing by vm.recordingFinalizing.collectAsStateWithPageLifecycle()
    val recordings = vm.getRecordingsDir()
    val captures = vm.getCapturesDir()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var remoteDownloading by remember { mutableStateOf(false) }
    var chooseStills by rememberSaveable { mutableStateOf(deepSkyLights) }
    var selectedPaths by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val remoteScope = if (chooseStills || fitsOnly) null else "recordings"
    LaunchedEffect(remoteActive, remoteScope, refresh) {
        if (remoteActive) vm.remoteClient.refreshFileList(remoteScope, "", 0, 200)
    }
    val files by produceState(emptyList<VideoFileInfo>(), refresh, recording, finalizing, chooseStills, onSelectFits != null, fitsOnly, remoteActive) {
        if (remoteActive) {
            loading = false
            value = emptyList()
            return@produceState
        }
        loading = true
        value = withContext(Dispatchers.IO) {
            val excluded = vm.getActiveRecordingFile()
            when {
                chooseStills -> MediaLibrary.browse(recordings, captures, MediaCategory.PHOTOS, excluded)
                    .filter { it.file.isFitsImage() }
                    .sortedWith(compareBy<VideoFileInfo> { it.name.lowercase() }.thenBy { it.file.absolutePath })
                fitsOnly -> MediaLibrary.browse(recordings, captures, MediaCategory.FITS, excluded).filter { it.file.isDirectory }
                onSelectFits != null -> MediaLibrary.browse(recordings, captures, MediaCategory.VIDEOS, excluded)
                    .filter { it.format != "MP4" }
                else -> MediaLibrary.list(recordings, captures, MediaCategory.SER_PSER, excluded)
            }
        }
        loading = false
    }
    val remoteChoices = remember(remoteActive, remoteFiles.files, chooseStills, fitsOnly) {
        if (!remoteActive) emptyList()
        else remoteFiles.files.filter { entry ->
            val kind = entry.kind.uppercase()
            if (chooseStills || fitsOnly) kind == "FITS" || kind == "FIT"
            else kind == "SER" || kind == "PSER"
        }
    }
    val remoteByPath = remember(remoteChoices) {
        remoteChoices.associateBy { File("indigo-remote", it.id).absolutePath }
    }
    val displayFiles = if (remoteActive) {
        remoteChoices.map { entry ->
            VideoFileInfo(
                file = File("indigo-remote", entry.id),
                name = entry.name,
                size = entry.size,
                format = entry.kind.uppercase(),
                modifiedMs = entry.modifiedMs
            )
        }
    } else files
    val shownLoading = if (remoteActive) {
        (remoteFiles.loading && !remoteFiles.loaded) || remoteDownloading
    } else loading
    fun downloadRemote(entries: List<RemoteFileEntry>, onDone: (List<File>) -> Unit) {
        if (remoteDownloading || entries.isEmpty()) return
        remoteDownloading = true
        scope.launch {
            val result = vm.remoteClient.downloadFiles(entries)
            val downloaded = result.getOrNull()
            remoteDownloading = false
            if (downloaded == null) {
                Toast.makeText(
                    context,
                    result.exceptionOrNull()?.message
                        ?: context.getString(R.string.remote_file_download_failed),
                    Toast.LENGTH_LONG
                ).show()
            } else {
                onRemoteDownloaded?.invoke(downloaded)
                onDone(downloaded)
            }
        }
    }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stack_local_files)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onSelectFits == null) Text(stringResource(R.string.stack_library_hint))
                else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !chooseStills, onClick = { chooseStills = false },
                        label = { Text(stringResource(when {
                            fitsOnly -> R.string.stack_cal_fits_sequences
                            deepSkyLights -> R.string.stack_light_sequences
                            else -> R.string.wf_videos
                        })) }, shape = MaterialTheme.shapes.small)
                    FilterChip(selected = chooseStills, onClick = { chooseStills = true },
                        label = { Text(stringResource(R.string.stack_fits_files)) }, shape = MaterialTheme.shapes.small)
                }
                if (recording || finalizing) Text(stringResource(R.string.stack_recording_excluded), color = MaterialTheme.colorScheme.tertiary)
                if (shownLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (displayFiles.isEmpty()) {
                    Text(stringResource(when {
                        chooseStills || fitsOnly -> R.string.stack_fits_empty
                        deepSkyLights -> R.string.stack_light_sequences_empty
                        else -> R.string.stack_no_recordings
                    }))
                    if (deepSkyLights) ObservatorySecondaryButton(onClick = {
                        vm.setCaptureFrameType(null); vm.setRecordFormat("FITS"); onCamera()
                    }, enabled = !recording && !finalizing) { Text(stringResource(R.string.stack_cal_go_fits_camera)) }
                    else if (!chooseStills && !fitsOnly) ObservatorySecondaryButton(onClick = { vm.setRecordFormat("SER"); onCamera() }, enabled = !recording && !finalizing) {
                        Text(stringResource(R.string.stack_prepare_ser))
                    }
                } else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(displayFiles, key = { it.file.absolutePath }) { entry ->
                        val path = entry.file.absolutePath
                        ObservatorySecondaryButton(onClick = {
                            if (chooseStills) {
                                selectedPaths = if (path in selectedPaths) selectedPaths - path else selectedPaths + path
                            } else if (remoteActive) {
                                remoteByPath[path]?.let { remoteEntry ->
                                    downloadRemote(listOf(remoteEntry)) { files ->
                                        files.firstOrNull()?.let(onSelect)
                                    }
                                }
                            } else onSelect(entry.file)
                        }, modifier = Modifier.fillMaxWidth()) {
                            if (chooseStills) Checkbox(checked = path in selectedPaths, onCheckedChange = null)
                            Column(Modifier.fillMaxWidth()) {
                                Text(entry.name, style = MaterialTheme.typography.bodyMedium)
                                Text("${entry.format} · ${"%.1f".format(entry.size / 1024.0 / 1024.0)} MiB", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (chooseStills && onSelectFits != null) {
                val selected = displayFiles.filter { it.file.absolutePath in selectedPaths }
                TextButton(onClick = {
                    if (remoteActive) {
                        val entries = selected.mapNotNull { remoteByPath[it.file.absolutePath] }
                        downloadRemote(entries) { downloaded ->
                            if (downloaded.isNotEmpty()) onSelectFits(downloaded)
                        }
                    } else {
                        onSelectFits(selected.map { it.file })
                    }
                }, enabled = !shownLoading && !remoteDownloading && selected.isNotEmpty()) {
                    Text(stringResource(R.string.stack_load_fits_files, selected.size))
                }
            } else TextButton(onClick = { refresh++ }) { Text(stringResource(R.string.stack_refresh_library)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}
