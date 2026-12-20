package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.stacking.CalibrationType
import com.indigo.mobileobservatory.stacking.DemosaicAlgorithm
import com.indigo.mobileobservatory.stacking.LiveStackEdit
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.stacking.ProcessingPreset
import com.indigo.mobileobservatory.stacking.StackOperation
import com.indigo.mobileobservatory.stacking.StackTarget
import com.indigo.mobileobservatory.stacking.StackMode
import com.indigo.mobileobservatory.ui.components.RecordLimit
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi

/**
 * Shared remote live-stack entry. It maps the Host snapshot and commands into the same
 * [SharedStackWorkflowScreen] used by the Android local page, so layout, confirmation,
 * preview state, processing and export are not duplicated.
 */
@Composable
fun ObservatoryStackScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    previewSlot: (@Composable (Modifier, ImageBitmap?) -> Unit)? = null,
    advancedSlot: (@Composable () -> Unit)? = null,
    postStackSlot: (@Composable () -> Unit)? = null,
    onSelectPreview: (Boolean?) -> Unit = {},
    onFullscreen: ((ImageBitmap) -> Unit)? = null,
    accumulatedPreview: @Composable () -> ImageBitmap? = { state.preview },
    preview: @Composable () -> ImageBitmap? = { state.preview }
) {
    val stack = state.stack
    val canControl = state.canControl && state.capabilities.liveStack
    val phase = LiveStackPhase.entries.firstOrNull { it.name.equals(stack.phase, true) }
        ?: LiveStackPhase.EMPTY
    val target = StackTarget.entries.firstOrNull { it.name.equals(stack.target, true) }
        ?: StackTarget.DEEP_SKY
    val workbench = stack.workbench?.takeIf { canControl }
    val canSwitch = canControl && !stack.targetLocked
    var previewChoice by remember(state.mount.sessionId, target, stack.generation) {
        mutableStateOf<Boolean?>(null)
    }
    val showStack = previewChoice ?: (stack.accepted > 0 && phase != LiveStackPhase.EMPTY)
    DisposableEffect(showStack) {
        onSelectPreview(showStack)
        onDispose { onSelectPreview(null) }
    }
    val readinessCode = when {
        !canControl -> null
        workbench?.readiness != null -> workbench.readiness
        !state.camera.connected -> "camera_disconnected"
        state.camera.previewPaused -> "capture_paused"
        state.camera.autoExposureMode != "OFF" -> "disable_auto_exposure"
        stack.targetLocked -> "settings_busy"
        else -> null
    }
    val previewImage = preview()
    val calibration = workbench?.calibration
    val live = StackLiveUi(
        phase = phase,
        generation = stack.generation,
        received = stack.received.toLong(),
        accepted = stack.accepted.toLong(),
        rejected = stack.rejected.toLong(),
        dropped = stack.dropped.toLong(),
        exposureSeconds = stack.exposureSeconds,
        stars = stack.stars,
        rmsPixels = stack.rmsPixels,
        rotationDegrees = stack.rotationDegrees,
        processingMs = workbench?.processingMs?.toDouble() ?: 0.0,
        javaPeakBytes = workbench?.javaPeakBytes ?: 0L,
        nativePeakBytes = workbench?.nativePeakBytes ?: 0L,
        reason = stack.reason.orEmpty(),
        hasResult = stack.hasResult,
        isBayer = workbench?.isBayer == true,
        readinessCode = readinessCode,
        recommendedBin = workbench?.recommendedBin,
        recommendedRoi = workbench?.recommendedRoi,
        diagnostic = null,
        calibration = StackCalibrationUi(
            selected = calibration?.selectedIds?.keys.orEmpty(),
            busy = calibration?.busy == true,
            locked = calibration?.locked == true
        ),
        offlineLocked = workbench?.offlineLocked == true,
        showStack = showStack,
        recordingFrames = state.camera.recording.frameCount
            .takeIf { state.camera.recording.active },
        atCaptureLimit = phase == LiveStackPhase.PAUSED && stack.reason == "capture_limit_reached",
        recordLimit = state.camera.recording.limit,
        processing = workbench?.processing,
        algorithm = workbench?.algorithm ?: DemosaicAlgorithm.DDFAPD,
        backgroundWarning = workbench?.backgroundWarning.orEmpty(),
        exporting = workbench?.exporting == true,
        exported = workbench?.exported == true,
        taskMessage = workbench?.taskMessage.orEmpty(),
        planner = workbench?.planner,
        supportsPlanner = workbench?.supportsPlanner == true,
        supportsProcessing = workbench?.supportsPlanner == true || workbench?.processing != null,
        recordingActive = state.camera.recording.active,
        showOfflineWorkspaceAction = false
    )
    val task = StackTaskUi(
        phase = when {
            workbench?.exporting == true -> StackTaskPhaseUi.EXPORTING
            workbench?.busy == true -> StackTaskPhaseUi.PROCESSING
            else -> StackTaskPhaseUi.EMPTY
        },
        busy = workbench?.busy == true,
        completed = 0L,
        total = 0L,
        message = workbench?.taskMessage.orEmpty(),
        exportedFiles = if (workbench?.exported == true) listOf("") else emptyList()
    )
    val openResults: () -> Unit = {
        actions.media.selectCategory(ObservatoryMediaCategory.STACK_RESULTS)
        actions.navigation.openMedia()
    }
    fun edit(
        operation: StackOperation,
        algorithm: DemosaicAlgorithm? = null,
        preset: ProcessingPreset? = null,
        recipe: com.indigo.mobileobservatory.stacking.StackProcessingParameters? = null,
        recommendedBin: Int? = null,
        recommendedRoi: com.indigo.mobileobservatory.camera.Roi? = null,
        choice: com.indigo.mobileobservatory.stacking.StackRoiChoice? = null,
        layoutRevision: Long? = null
    ) {
        actions.tasks.editLiveStack(
            LiveStackEdit(
                operation = operation,
                generation = stack.generation,
                target = target,
                algorithm = algorithm,
                preset = preset,
                recipe = recipe,
                recommendedBin = recommendedBin,
                recommendedRoi = recommendedRoi,
                choice = choice,
                layoutRevision = layoutRevision
            )
        )
    }
    val pageActions = StackPageActions(
        onBack = actions.navigation::closePage,
        onOpenCamera = actions.navigation::openCapture,
        onExport = { edit(StackOperation.EXPORT) },
        onCancelTask = {
            edit(if (workbench?.exporting == true) StackOperation.CANCEL_EXPORT
            else StackOperation.CANCEL_RENDER)
        },
        onCancelRendering = { edit(StackOperation.CANCEL_RENDER) },
        targetNeedsConfirm = {
            phase != LiveStackPhase.EMPTY || stack.hasResult
        },
        onSetTarget = { choice, resetConfirmed ->
            actions.tasks.setLiveStackTarget(choice.name, resetConfirmed = resetConfirmed)
        },
        onToggleDisplay = { previewChoice = !showStack },
        onSetDisplay = { previewChoice = it },
        onOpenFullscreen = { image -> onFullscreen?.invoke(image) },
        onStartLive = actions.tasks::startLiveStack,
        onPauseLive = actions.tasks::pauseLiveStack,
        onResetLive = actions.tasks::resetLiveStack,
        onUseRecommendedBin = { bin -> edit(StackOperation.USE_BIN, recommendedBin = bin) },
        onUseRecommendedRoi = { roi -> edit(StackOperation.USE_ROI, recommendedRoi = roi) },
        onDisableAutoExposure = { actions.capture.setAutoExposureMode("OFF") },
        onResumeCapture = { actions.capture.setPreviewPaused(false) },
        onContinueAfterCaptureLimit = actions.capture::continueAfterRecordLimit,
        onSetRecordLimit = actions.capture::setRecordLimit,
        planLiveRoi = { choice ->
            val planner = workbench?.planner
            if (planner == null) null else {
                actions.tasks.planStackRoi(
                    LiveStackEdit(
                        StackOperation.ROI_PLAN, stack.generation, target,
                        choice = choice, layoutRevision = planner.revision
                    )
                )
            }
        },
        changeLiveRoiBin = { bin ->
            val planner = workbench?.planner
            if (planner == null) false else {
                actions.tasks.changeStackRoi(
                    LiveStackEdit(
                        StackOperation.ROI_BIN, stack.generation, target,
                        recommendedBin = bin, layoutRevision = planner.revision
                    )
                )
            }
        },
        applyLiveRoi = { roi, choice ->
            val planner = workbench?.planner
            if (planner == null) false else {
                actions.tasks.changeStackRoi(
                    LiveStackEdit(
                        StackOperation.ROI_APPLY, stack.generation, target,
                        recommendedRoi = roi, choice = choice, layoutRevision = planner.revision
                    )
                )
            }
        },
        onProcessing = { recipe -> edit(StackOperation.RECIPE, recipe = recipe) },
        onPreset = { preset -> edit(StackOperation.PRESET, preset = preset) },
        onAutoStretch = { edit(StackOperation.AUTO_STRETCH) },
        onResetProcessing = { edit(StackOperation.RESET_PROCESSING) },
        onDemosaic = { algorithm, _ -> edit(StackOperation.DEMOSAIC, algorithm = algorithm) },
        onOpenResult = { openResults() },
        onOpenResultsLibrary = openResults,
        onStopMount = actions.mount::stopMountMotion,
        onStopRecording = actions.capture::stopRecording
    )
    val calibrationSlot: (@Composable (onDismiss: () -> Unit) -> Unit)? =
        if (workbench != null && canControl) {
            { onDismiss ->
                LiveCalibrationDialog(state, workbench, target, phase, actions, onDismiss)
            }
        } else null
    val bottomSlot: (@Composable () -> Unit)? =
        if (advancedSlot != null || postStackSlot != null) {
            {
                advancedSlot?.invoke()
                postStackSlot?.invoke()
            }
        } else null
    SharedStackWorkflowScreen(
        ui = StackPageUi(
            mode = StackMode.LIVE,
            target = target,
            canControl = canControl,
            controlReason = state.control.reason,
            targetSelectable = canSwitch,
            live = live,
            offline = null,
            task = task,
            preview = previewImage,
            accumulatedPreview = accumulatedPreview(),
            backgroundMasks = workbench?.processing?.background?.targetMasks.orEmpty(),
            rendering = workbench?.rendering == true,
            fullscreenEnabled = onFullscreen != null
        ),
        actions = pageActions,
        modifier = modifier,
        showChrome = false,
        fillHeight = false,
        calibrationPanel = calibrationSlot,
        bottomSlot = bottomSlot
    )
}
