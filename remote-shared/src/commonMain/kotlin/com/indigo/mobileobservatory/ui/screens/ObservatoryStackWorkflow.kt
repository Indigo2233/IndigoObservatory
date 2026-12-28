@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.components.RecordLimitSelector
import com.indigo.mobileobservatory.ui.components.SharedStackRoiPanel
import com.indigo.mobileobservatory.ui.components.formatDecimal
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.ceil
import kotlin.math.roundToInt

enum class StackTaskPhaseUi {
    EMPTY, READING, READY, REFERENCE_SELECTION, ANALYZING, ANALYZED,
    REGISTERING, STACKING, PROCESSING, EXPORTING, COMPLETE, CANCELLED, FAILED
}

data class StackPixelRoiUi(val left: Int, val top: Int, val width: Int, val height: Int) {
    val right: Int get() = left + width
    val bottom: Int get() = top + height
    fun fits(imageWidth: Int, imageHeight: Int): Boolean =
        left >= 0 && top >= 0 && width > 0 && height > 0 &&
            imageWidth > 0 && imageHeight > 0 && right <= imageWidth && bottom <= imageHeight

    fun toMask(imageWidth: Int, imageHeight: Int): TargetMask = TargetMask(
        left.toDouble() / imageWidth,
        top.toDouble() / imageHeight,
        right.toDouble() / imageWidth,
        bottom.toDouble() / imageHeight
    )
}

data class StackSourceUi(
    val id: String,
    val name: String,
    val width: Int = 0,
    val height: Int = 0,
    val bits: Int = 0,
    val frames: Long = 0,
    val isBayer: Boolean = false,
    val fits: Boolean = false,
    val fitsCount: Int = 0,
    val canOverrideCfa: Boolean = false,
    val effectiveLayout: String = "MONO",
    val headerColorId: Int = 0
)

data class StackPlanetaryStatsUi(
    val selectedFrames: Long,
    val stackedFrames: Long,
    val alignmentPoints: Int,
    val meanCorrelation: Double,
    val elapsedMillis: Long,
    val estimatedPeakBytes: Long,
    val modeCounts: Map<String, Long>,
    val rejectionCounts: Map<String, Long>,
    val framesWithUnknownExposure: Long
)

data class StackDeepSkyStatsUi(
    val acceptedFrames: Long,
    val rejectedFrames: Long,
    val exposureSeconds: Double,
    val referenceFrame: Long,
    val referenceStars: Int?,
    val referenceElongation: Double?,
    val referenceRegistrationSuccess: Double?,
    val unknownExposureFrames: Long,
    val rejectionCounts: Map<String, Long>
)

data class StackTaskUi(
    val phase: StackTaskPhaseUi = StackTaskPhaseUi.EMPTY,
    val busy: Boolean = false,
    val completed: Long = 0,
    val total: Long = 0,
    val message: String = "",
    val exportedFiles: List<String> = emptyList(),
    val histogram: List<Long> = emptyList(),
    val qualityFrames: Long = 0,
    val referenceFrame: Long = 0,
    val planetaryStats: StackPlanetaryStatsUi? = null,
    val deepSkyStats: StackDeepSkyStatsUi? = null
)

data class StackOfflinePlanUi(
    val issue: String?,
    val width: Int,
    val height: Int,
    val workingBytes: Long,
    val budgetBytes: Long,
    val totalBytes: Long,
    val systemBudgetBytes: Long,
    val suggestedBin: Int? = null,
    val suggestedRoi: StackPixelRoiUi? = null
)

data class StackBudgetDiagnosticUi(
    val startable: Boolean,
    val workingBytes: Long,
    val budgetBytes: Long,
    val totalBytes: Long,
    val systemBudgetBytes: Long
)

data class StackCalibrationUi(
    val selected: Set<CalibrationType> = emptySet(),
    val busy: Boolean = false,
    val locked: Boolean = false
)

data class StackLiveUi(
    val phase: LiveStackPhase = LiveStackPhase.EMPTY,
    val generation: Long = 0L,
    val received: Long = 0L,
    val accepted: Long = 0L,
    val rejected: Long = 0L,
    val dropped: Long = 0L,
    val exposureSeconds: Double = 0.0,
    val stars: Int = 0,
    val rmsPixels: Double = 0.0,
    val rotationDegrees: Double = 0.0,
    val processingMs: Double = 0.0,
    val javaPeakBytes: Long = 0L,
    val nativePeakBytes: Long = 0L,
    val reason: String = "",
    val hasResult: Boolean = false,
    val isBayer: Boolean = false,
    val readinessCode: String? = null,
    val recommendedBin: Int? = null,
    val recommendedRoi: Roi? = null,
    val diagnostic: StackBudgetDiagnosticUi? = null,
    val calibration: StackCalibrationUi = StackCalibrationUi(),
    val offlineLocked: Boolean = false,
    val showStack: Boolean = true,
    val recordingFrames: Int? = null,
    val atCaptureLimit: Boolean = false,
    val recordLimit: com.indigo.mobileobservatory.ui.components.RecordLimit? = null,
    val processing: StackProcessingParameters? = null,
    val algorithm: DemosaicAlgorithm = DemosaicAlgorithm.DDFAPD,
    val backgroundWarning: String = "",
    val exporting: Boolean = false,
    val exported: Boolean = false,
    val taskMessage: String = "",
    val planner: StackRoiPanelUi? = null,
    val supportsPlanner: Boolean = false,
    val supportsProcessing: Boolean = true,
    val recordingActive: Boolean = false,
    val showOfflineWorkspaceAction: Boolean = false
)

data class StackOfflineUi(
    val source: StackSourceUi? = null,
    val hasResult: Boolean = false,
    val processing: StackProcessingParameters = StackProcessingParameters.preset(ProcessingPreset.NATURAL),
    val demosaicAlgorithm: DemosaicAlgorithm = DemosaicAlgorithm.DDFAPD,
    val cfaInterpretation: String = "AUTO",
    val endianConvention: String = "COMPATIBILITY",
    val sampleAlignment: String = "RIGHT",
    val calibration: StackCalibrationUi = StackCalibrationUi(),
    val memoryBudgetBytes: Long = 0L,
    val systemBudgetBytes: Long = 0L,
    val heapLimitBytes: Long = 0L,
    val backgroundWarning: String = "",
    val sourcePreviewAvailable: Boolean = false
)

data class StackDiscardPromptUi(val enabled: Boolean = true)

data class StackPageUi(
    val mode: StackMode = StackMode.LIVE,
    val target: StackTarget = StackTarget.DEEP_SKY,
    val canControl: Boolean = true,
    val controlReason: String? = null,
    val targetSelectable: Boolean = true,
    val live: StackLiveUi = StackLiveUi(),
    val offline: StackOfflineUi? = null,
    val task: StackTaskUi = StackTaskUi(),
    val preview: ImageBitmap? = null,
    val sourcePreview: ImageBitmap? = null,
    val accumulatedPreview: ImageBitmap? = null,
    val backgroundMasks: List<TargetMask> = emptyList(),
    val rendering: Boolean = false,
    val discardPrompt: StackDiscardPromptUi? = null,
    val fullscreenEnabled: Boolean = true
)

class StackPageActions(
    val onBack: () -> Unit = {},
    val onOpenCamera: () -> Unit = {},
    val onOpenCaptureForRecord: (format: String) -> Unit = {},
    val onOpenCaptureForFits: () -> Unit = {},
    val onExport: () -> Unit = {},
    val onConfirmDiscard: () -> Unit = {},
    val onCancelDiscard: () -> Unit = {},
    val onCancelTask: () -> Unit = {},
    val onCancelRendering: () -> Unit = {},
    val targetNeedsConfirm: (StackTarget) -> Boolean = { false },
    val onSetTarget: (StackTarget, Boolean) -> Unit = { _, _ -> },
    val onToggleDisplay: () -> Unit = {},
    val onSetDisplay: (Boolean) -> Unit = {},
    val onOpenFullscreen: (ImageBitmap) -> Unit = {},
    val onStartLive: () -> Unit = {},
    val onPauseLive: () -> Unit = {},
    val onResetLive: () -> Unit = {},
    val onUseRecommendedBin: (Int) -> Unit = {},
    val onUseRecommendedRoi: (Roi) -> Unit = {},
    val onDisableAutoExposure: () -> Unit = {},
    val onResumeCapture: () -> Unit = {},
    val onContinueAfterCaptureLimit: () -> Unit = {},
    val onSetRecordLimit: (com.indigo.mobileobservatory.ui.components.RecordLimit) -> Unit = {},
    val planLiveRoi: suspend (StackRoiChoice) -> StackRoiPlan? = { null },
    val changeLiveRoiBin: suspend (Int) -> Boolean = { true },
    val applyLiveRoi: suspend (Roi, StackRoiChoice) -> Boolean = { _, _ -> true },
    val onProcessing: (StackProcessingParameters) -> Unit = {},
    val onPreset: (ProcessingPreset) -> Unit = {},
    val onAutoStretch: () -> Unit = {},
    val onResetProcessing: () -> Unit = {},
    val onDemosaic: (DemosaicAlgorithm, Boolean) -> Unit = { _, _ -> },
    val onCfa: (String, Boolean) -> Unit = { _, _ -> },
    val onEndian: (String, String) -> Unit = { _, _ -> },
    val onChooseFiles: () -> Unit = {},
    val onBrowseRecordings: () -> Unit = {},
    val onAnalyze: (StackPixelRoiUi, Boolean, Int) -> Unit = { _, _, _ -> },
    val onStackPlanetary: (
        percent: Double, count: Long?, roi: StackPixelRoiUi, local: Boolean, bin: Int
    ) -> Unit = { _, _, _, _, _ -> },
    val onStackDeepSky: (StackPixelRoiUi?, Int) -> Unit = { _, _ -> },
    val onClearOffline: () -> Unit = {},
    val planOffline: (StackPixelRoiUi?, Int) -> StackOfflinePlanUi? = { _, _ -> null },
    val analysisMatches: (StackPixelRoiUi?, Boolean, Int) -> Boolean = { _, _, _ -> false },
    val resultMatches: (
        roi: StackPixelRoiUi?, local: Boolean, bin: Int, percent: Double, count: Long?
    ) -> Boolean = { _, _, _, _, _ -> false },
    val onOpenResult: (String?) -> Unit = {},
    val onOpenResultsLibrary: () -> Unit = {},
    val onOpenOfflineWorkspace: () -> Unit = {},
    val onOpenLiveWorkspace: () -> Unit = {},
    val onStopMount: () -> Unit = {},
    val onStopRecording: () -> Unit = {}
)

@Composable
fun SharedStackWorkflowScreen(
    ui: StackPageUi,
    actions: StackPageActions,
    modifier: Modifier = Modifier,
    showChrome: Boolean = true,
    fillHeight: Boolean = true,
    fullscreenTestTag: String = "stack-fullscreen-open",
    calibrationPanel: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    recordingPicker: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    bottomSlot: (@Composable () -> Unit)? = null
) {
    val offline = ui.offline
    val source = offline?.source
    val live = ui.live
    val task = ui.task
    val phase = live.phase
    val target = ui.target
    val canControl = ui.canControl
    var pendingTarget by rememberSaveable(ui.mode, target, live.generation, canControl) {
        mutableStateOf<StackTarget?>(null)
    }
    var observingOnly by rememberSaveable(ui.mode) { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var editBackground by remember { mutableStateOf(false) }
    var showCalibration by remember { mutableStateOf(false) }
    var showRecordingPicker by remember { mutableStateOf(false) }
    var showRoiPlanner by remember { mutableStateOf(false) }
    var drawRoi by remember(ui.mode, target, source?.id) { mutableStateOf(false) }
    var drawnRoi by remember(source?.id) { mutableStateOf<StackPixelRoiUi?>(null) }
    var roiX by remember(source?.id) { mutableStateOf("0") }
    var roiY by remember(source?.id) { mutableStateOf("0") }
    var roiW by remember(source?.id) { mutableStateOf((source?.width ?: 0).toString()) }
    var roiH by remember(source?.id) { mutableStateOf((source?.height ?: 0).toString()) }
    var softwareBin by rememberSaveable(source?.id) { mutableIntStateOf(1) }
    var exactRange by rememberSaveable(source?.id) { mutableStateOf(false) }
    var decodeExpanded by rememberSaveable(source?.id) { mutableStateOf(false) }
    var localAlignment by rememberSaveable(source?.id) { mutableStateOf(true) }
    var percent by rememberSaveable(source?.id) { mutableStateOf("25") }
    var count by rememberSaveable(source?.id) { mutableStateOf("") }
    LaunchedEffect(source?.id) {
        softwareBin = 1
        exactRange = false
        decodeExpanded = false
        localAlignment = true
        percent = "25"
        count = ""
        drawnRoi = null
    }
    LaunchedEffect(drawnRoi) {
        drawnRoi?.let {
            roiX = it.left.toString()
            roiY = it.top.toString()
            roiW = it.width.toString()
            roiH = it.height.toString()
        }
    }
    LaunchedEffect(target) {
        drawRoi = false
        drawnRoi = null
        editBackground = false
    }
    val region = source?.let { src ->
        runCatching {
            StackPixelRoiUi(roiX.trim().toInt(), roiY.trim().toInt(), roiW.trim().toInt(), roiH.trim().toInt())
        }.getOrNull()?.takeIf { it.fits(src.width, src.height) }
    }
    val percentValue = percent.toDoubleOrNull()
    val countValue = count.toLongOrNull()
    val selectionValid = percentValue != null && percentValue.isFinite() &&
        percentValue > 0.0 && percentValue <= 100.0 &&
        (count.isBlank() || (countValue != null && countValue > 0L))
    val offlinePlan = if (ui.mode == StackMode.PLANETARY) {
        actions.planOffline(region, softwareBin)
    } else null
    val offlineStale = ui.mode == StackMode.PLANETARY && offline?.hasResult == true &&
        !actions.resultMatches(region, localAlignment, softwareBin, percentValue ?: 0.0, countValue)
    val analysisMatches = ui.mode == StackMode.PLANETARY &&
        actions.analysisMatches(region, localAlignment, softwareBin)
    val canAnalyze = offline != null && canControl && !task.busy && !offline.calibration.busy &&
        region != null && offlinePlan != null && offlinePlan.issue == null &&
        live.phase == LiveStackPhase.EMPTY
    val canStackPlanetary = offline != null && canControl && !task.busy &&
        !offline.calibration.busy && region != null &&
        offlinePlan != null && offlinePlan.issue == null && analysisMatches && selectionValid
    val canStackDeepSky = offline != null && canControl && !task.busy &&
        !offline.calibration.busy && region != null && offlinePlan != null &&
        offlinePlan.issue == null && live.phase == LiveStackPhase.EMPTY
    val canDecode = offline != null && canControl && !task.busy && !offline.calibration.busy &&
        !ui.rendering && live.phase == LiveStackPhase.EMPTY
    val canExport = if (ui.mode == StackMode.LIVE) live.hasResult && canControl
    else offline?.hasResult == true && canControl
    val masks = if (ui.mode == StackMode.PLANETARY && offline != null) {
        if (drawRoi || offlineStale || !offline.hasResult) {
            source?.let { src ->
                region?.takeIf { it.fits(src.width, src.height) }
                    ?.let { listOf(it.toMask(src.width, src.height)) }
            }.orEmpty()
        } else ui.backgroundMasks
    } else ui.backgroundMasks
    val displayedPreview = if (ui.mode == StackMode.PLANETARY &&
        (drawRoi || offlineStale || offline?.hasResult != true)
    ) ui.sourcePreview else ui.preview
    val backgroundPreview = ui.accumulatedPreview ?: ui.preview
    var previousTarget by rememberSaveable(ui.mode) { mutableStateOf(target) }
    LaunchedEffect(target) {
        if (previousTarget != target) {
            drawRoi = false
            drawnRoi = null
            editBackground = false
            previousTarget = target
        }
    }
    pendingTarget?.let { choice ->
        StackTargetChangeDialog(choice, ui.targetSelectable && canControl,
            onCancel = { pendingTarget = null }) {
            pendingTarget = null
            actions.onSetTarget(choice, true)
        }
    }
    ui.discardPrompt?.let { prompt ->
        StackDiscardDialog(live = false, enabled = prompt.enabled && canControl,
            onCancel = actions.onCancelDiscard, onConfirm = actions.onConfirmDiscard)
    }
    if (showCalibration && calibrationPanel != null) {
        calibrationPanel { showCalibration = false }
    }
    if (showRecordingPicker && recordingPicker != null) {
        recordingPicker { showRecordingPicker = false }
    }
    if (showRoiPlanner && canControl) {
        StackLiveRoiDialog(
            planner = live.planner,
            actions = actions,
            onDismiss = { showRoiPlanner = false }
        )
    }
    if (editBackground) {
        SharedBackgroundEditor(
            bitmap = backgroundPreview,
            initial = (if (ui.mode == StackMode.LIVE) live.processing else offline?.processing)
                ?.background ?: BackgroundParameters(),
            onDismiss = { editBackground = false }
        ) { background ->
            if (ui.mode == StackMode.LIVE) {
                live.processing?.let { actions.onProcessing(it.copy(background = background)) }
            } else {
                offline?.processing?.let { actions.onProcessing(it.copy(background = background)) }
            }
            editBackground = false
        }
    }
    val bodyModifier = Modifier.fillMaxWidth()
    val rootModifier = if (fillHeight) modifier.fillMaxSize() else modifier.fillMaxWidth()
    val navigateBack: () -> Unit = {
        when {
            editBackground -> editBackground = false
            showCalibration -> showCalibration = false
            showRecordingPicker -> showRecordingPicker = false
            showRoiPlanner -> showRoiPlanner = false
            drawRoi -> drawRoi = false
            observingOnly -> observingOnly = false
            else -> actions.onBack()
        }
    }
    ObservatoryPopupBackHandler(enabled = true, onBack = navigateBack)
    Column(rootModifier.background(MaterialTheme.colorScheme.background)) {
        if (showChrome) {
            ObservatorySubpageHeader(
                title = stringResource(if (ui.mode == StackMode.LIVE) Res.string.stack_live
                    else Res.string.stack_offline_title),
                onBack = navigateBack,
                modifier = Modifier.padding(horizontal = 4.dp),
                action = {
                    TextButton(onClick = actions.onExport, enabled = canExport && !task.busy) {
                        Text(stringResource(if (offlineStale) Res.string.stack_save_last else Res.string.stack_export))
                    }
                }
            )
        }
        StackTargetTabs(target, enabled = ui.targetSelectable && canControl) { choice ->
            if (choice != target) {
                if (actions.targetNeedsConfirm(choice)) pendingTarget = choice
                else actions.onSetTarget(choice, false)
            }
        }
        if (ui.mode == StackMode.LIVE) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (ui.preview == null || !live.showStack)
                        stringResource(Res.string.stack_eaa_single_hint)
                    else stringResource(
                        Res.string.stack_eaa_summary,
                        live.accepted,
                        formatDecimal(live.exposureSeconds, 1)
                    ),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall
                )
                TextButton(onClick = { observingOnly = !observingOnly }) {
                    Text(stringResource(if (observingOnly) Res.string.stack_show_controls
                        else Res.string.stack_observe_large))
                }
            }
        }
        if (drawRoi) {
            Text(
                stringResource(Res.string.stack_offline_drag_hint),
                Modifier.padding(horizontal = 12.dp),
                color = MaterialTheme.colorScheme.primary
            )
        }
        val previewPane: @Composable (Modifier) -> Unit = { previewModifier ->
            Box(previewModifier) {
                SharedStackImage(
                    bitmap = displayedPreview,
                    masks = masks,
                    selecting = drawRoi,
                    modifier = Modifier.fillMaxSize().testTag("stack-preview"),
                    onOpenFullscreen = if (ui.fullscreenEnabled && displayedPreview != null && !drawRoi) {
                        { displayedPreview?.let(actions.onOpenFullscreen) }
                    } else null
                ) { rectangle ->
                    source?.let { src ->
                        val x = (rectangle.left * src.width).toInt().coerceIn(0, (src.width - 1).coerceAtLeast(0))
                        val y = (rectangle.top * src.height).toInt().coerceIn(0, (src.height - 1).coerceAtLeast(0))
                        drawnRoi = StackPixelRoiUi(
                            x, y,
                            (ceil(rectangle.right * src.width).toInt() - x).coerceAtLeast(1),
                            (ceil(rectangle.bottom * src.height).toInt() - y).coerceAtLeast(1)
                        )
                    }
                    drawRoi = false
                }
                IconButton(
                    onClick = { displayedPreview?.let(actions.onOpenFullscreen) },
                    enabled = ui.fullscreenEnabled && displayedPreview != null && !drawRoi,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).testTag(fullscreenTestTag)
                ) {
                    Icon(Icons.Default.Fullscreen, stringResource(Res.string.stack_fullscreen_open))
                }
            }
        }
        val controlsContent: @Composable (Modifier, Boolean) -> Unit = { panelModifier, scrollable ->
            val panel = if (scrollable) panelModifier.verticalScroll(rememberScrollState())
            else panelModifier
            Column(
                panel.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!canControl) {
                    ObservatoryNotice(
                        title = stringResource(Res.string.observatory_read_only),
                        body = ui.controlReason ?: stringResource(Res.string.observatory_read_only),
                        tone = NoticeTone.WARNING
                    )
                }
                if (offlineStale && !drawRoi) {
                    Text(
                        stringResource(Res.string.stack_offline_stale_result),
                        color = MaterialTheme.colorScheme.tertiary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                if (task.exportedFiles.isNotEmpty()) {
                    StackExportedCard(task.exportedFiles, actions)
                }
                if (ui.mode == StackMode.LIVE) {
                    if (calibrationPanel != null && canControl) {
                        CalibrationEntry(live.calibration.selected) { showCalibration = true }
                    }
                    LiveStackSection(
                        ui = ui,
                        actions = actions,
                        showExportInPanel = !showChrome,
                        onEditBackground = { editBackground = true },
                        onOpenRoiPlanner = { showRoiPlanner = true },
                        onOpenOffline = actions.onOpenOfflineWorkspace
                    )
                } else if (offline != null) {
                    Text(
                        stringResource(
                            if (target == StackTarget.PLANETARY) Res.string.stack_planetary_steps
                            else Res.string.stack_deep_sky_steps
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    OfflineStackSection(
                        ui = ui,
                        offline = offline,
                        source = source,
                        task = task,
                        region = region,
                        plan = offlinePlan,
                        softwareBin = softwareBin,
                        onSoftwareBin = { softwareBin = it },
                        localAlignment = localAlignment,
                        onLocalAlignment = { localAlignment = it },
                        exactRange = exactRange,
                        onExactRange = { exactRange = it },
                        decodeExpanded = decodeExpanded,
                        onDecodeExpanded = { decodeExpanded = it },
                        roiX = roiX, onRoiX = { roiX = it },
                        roiY = roiY, onRoiY = { roiY = it },
                        roiW = roiW, onRoiW = { roiW = it },
                        roiH = roiH, onRoiH = { roiH = it },
                        percent = percent, onPercent = { percent = it },
                        count = count, onCount = { count = it },
                        canDecode = canDecode,
                        canAnalyze = canAnalyze,
                        canStackPlanetary = canStackPlanetary,
                        canStackDeepSky = canStackDeepSky,
                        analysisMatches = analysisMatches,
                        onDrawRoi = { drawRoi = true },
                        onChooseFiles = actions.onChooseFiles,
                        onBrowseRecordings = {
                            showRecordingPicker = true
                            actions.onBrowseRecordings()
                        },
                        onOpenFullFrame = {
                            source?.let {
                                roiX = "0"
                                roiY = "0"
                                roiW = it.width.toString()
                                roiH = it.height.toString()
                            }
                        },
                        actions = actions,
                        showCalibrationEntry = calibrationPanel != null,
                        onOpenCalibration = { showCalibration = true }
                    )
                }
                if (task.message.isNotEmpty()) {
                    Text(
                        stackMessage(task.message),
                        color = if (task.phase == StackTaskPhaseUi.FAILED)
                            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (task.busy) {
                    Text(stackTaskPhaseLabel(task.phase), style = MaterialTheme.typography.titleSmall)
                    if (task.total > 0L) {
                        LinearProgressIndicator(
                            progress = { (task.completed.toDouble() / task.total).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("${task.completed} / ${task.total}")
                    } else LinearProgressIndicator(Modifier.fillMaxWidth())
                    OutlinedButton(onClick = actions.onCancelTask, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                        Text(stringResource(Res.string.cancel))
                    }
                }
                if (ui.rendering && !task.busy) {
                    Text(stringResource(Res.string.stack_rendering))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    OutlinedButton(onClick = actions.onCancelRendering, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                        Text(stringResource(Res.string.cancel))
                    }
                }
                TextButton(onClick = { showDetails = !showDetails }) {
                    Text(stringResource(if (showDetails) Res.string.stack_hide_details
                        else Res.string.stack_show_details))
                }
                if (showDetails) {
                    val heapLimit = offline?.heapLimitBytes ?: 0L
                    val memoryBudget = offline?.memoryBudgetBytes ?: 0L
                    Text(
                        stringResource(
                            Res.string.stack_heap_budget,
                            (heapLimit / 1024L / 1024L).toInt(),
                            formatDecimal(memoryBudget / 1048576.0, 1)
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    task.exportedFiles.forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        stringResource(Res.string.stack_limits, (memoryBudget / 1024L / 1024L).toInt()),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(stringResource(Res.string.stack_foreground), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(Res.string.stack_precision), style = MaterialTheme.typography.bodySmall)
                }
                bottomSlot?.invoke()
            }
        }
        BoxWithConstraints(if (fillHeight) bodyModifier.weight(1f) else bodyModifier) {
            val bounded = constraints.hasBoundedHeight
            val compact = observingOnly && ui.mode == StackMode.LIVE
            if (bounded && maxWidth >= 720.dp) {
                Row(Modifier.fillMaxSize()) {
                    previewPane(Modifier.weight(1f).fillMaxSize())
                    controlsContent(Modifier.width(340.dp).fillMaxSize(), true)
                }
            } else if (bounded) {
                Column(Modifier.fillMaxSize()) {
                    val previewFraction = if (compact) 1f else .42f
                    previewPane(Modifier.weight(previewFraction).fillMaxWidth())
                    if (compact) {
                        StackLiveDock(ui, actions)
                    } else {
                        controlsContent(Modifier.weight(1f - previewFraction).fillMaxWidth(), true)
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth()) {
                    previewPane(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                    controlsContent(Modifier.fillMaxWidth(), false)
                }
            }
        }
    }
}

@Composable
private fun StackExportedCard(files: List<String>, actions: StackPageActions) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.stack_saved_easy), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(Res.string.stack_saved_library), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val png = files.firstOrNull { it.endsWith(".png", true) }
                if (png != null) {
                    Button(onClick = { actions.onOpenResult(png) }, shape = MaterialTheme.shapes.small) {
                        Text(stringResource(Res.string.stack_view_saved))
                    }
                }
                val linear = files.firstOrNull {
                    it.endsWith(".fits", true) || it.endsWith(".fit", true)
                }
                if (linear != null) {
                    OutlinedButton(onClick = { actions.onOpenResult(linear) }, shape = MaterialTheme.shapes.small) {
                        Text(stringResource(Res.string.stack_edit_linear))
                    }
                }
                TextButton(onClick = { actions.onOpenResult(null) }) {
                    Text(stringResource(Res.string.stack_all_results))
                }
            }
        }
    }
}

@Composable
private fun LiveStackSection(
    ui: StackPageUi,
    actions: StackPageActions,
    showExportInPanel: Boolean,
    onEditBackground: () -> Unit,
    onOpenRoiPlanner: () -> Unit,
    onOpenOffline: () -> Unit
) {
    val live = ui.live
    val task = ui.task
    val target = ui.target
    val canControl = ui.canControl
    val phase = live.phase
    val showOfflineNotice = live.offlineLocked ||
        (live.showOfflineWorkspaceAction && (task.busy || ui.offline?.hasResult == true))
    if (showOfflineNotice) {
        Text(
            stringResource(Res.string.stack_reason_reset_offline),
            color = MaterialTheme.colorScheme.tertiary
        )
        if (live.showOfflineWorkspaceAction) {
            TextButton(onClick = onOpenOffline) { Text(stringResource(Res.string.stack_offline_title)) }
        }
    }
    LiveStackControls(
        phase = phase,
        generation = live.generation,
        accepted = live.accepted,
        exposureSeconds = live.exposureSeconds,
        recordedFrames = live.recordingFrames,
        atCaptureLimit = live.atCaptureLimit,
        readiness = live.readinessCode?.let { stackMessage(it) },
        showStack = live.showStack,
        enabled = canControl,
        calibrationBusy = live.calibration.busy,
        hasResult = live.hasResult,
        onStart = actions.onStartLive,
        onPause = actions.onPauseLive,
        onReset = actions.onResetLive,
        onToggleDisplay = actions.onToggleDisplay,
        limitActions = {
            if (canControl) {
                live.recordLimit?.let { limit ->
                    RecordLimitSelector(
                        limit = limit,
                        onSelect = actions.onSetRecordLimit,
                        liveFrameCount = live.accepted.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                        liveExposureSeconds = live.exposureSeconds,
                        limitPaused = false,
                        onContinueWithoutLimit = actions.onContinueAfterCaptureLimit
                    ) { open ->
                        OutlinedButton(onClick = open, shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.stack_change_limit)) }
                    }
                }
                Button(onClick = actions.onContinueAfterCaptureLimit, shape = MaterialTheme.shapes.small) {
                    Text(stringResource(Res.string.capture_limit_continue))
                }
            }
        }
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(if (target == StackTarget.PLANETARY) Res.string.stack_live_planetary_intro
                    else Res.string.stack_eaa_intro),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (canControl && (phase == LiveStackPhase.EMPTY || phase == LiveStackPhase.PAUSED)) {
                live.recommendedBin?.let { bin ->
                    OutlinedButton(
                        onClick = { actions.onUseRecommendedBin(bin) },
                        enabled = live.recordingFrames == null && !task.busy && !live.offlineLocked,
                        shape = MaterialTheme.shapes.small
                    ) { Text(stringResource(Res.string.stack_use_hardware_bin, bin)) }
                }
                live.recommendedRoi?.let { roi ->
                    OutlinedButton(
                        onClick = { actions.onUseRecommendedRoi(roi) },
                        enabled = live.recordingFrames == null && !task.busy && !live.offlineLocked,
                        shape = MaterialTheme.shapes.small
                    ) { Text(stringResource(Res.string.stack_use_roi, roi.width, roi.height)) }
                }
                when (live.readinessCode) {
                    "disable_auto_exposure" -> OutlinedButton(onClick = actions.onDisableAutoExposure, shape = MaterialTheme.shapes.small) {
                        Text(stringResource(Res.string.stack_disable_ae))
                    }
                    "capture_paused" -> OutlinedButton(onClick = actions.onResumeCapture, shape = MaterialTheme.shapes.small) {
                        Text(stringResource(Res.string.stack_resume_capture))
                    }
                }
            }
            if (canControl && live.supportsPlanner && !live.offlineLocked) {
                OutlinedButton(
                    onClick = onOpenRoiPlanner,
                    modifier = Modifier.fillMaxWidth().testTag("stack-roi-open"),
                    shape = MaterialTheme.shapes.small
                ) { Text(stringResource(Res.string.stack_roi_title)) }
            }
            if (canControl) {
                TextButton(onClick = actions.onOpenCamera) {
                    Text(stringResource(Res.string.stack_camera_settings))
                }
            }
            if (live.isBayer) {
                DemosaicSelector(
                    selected = live.algorithm,
                    enabled = canControl && phase == LiveStackPhase.EMPTY && !task.busy &&
                        !live.offlineLocked && !live.calibration.busy && !ui.rendering &&
                        !live.calibration.locked,
                    requiresResetConfirmation = live.hasResult,
                    onSelect = { actions.onDemosaic(it, live.hasResult) }
                )
                if (phase != LiveStackPhase.EMPTY) {
                    Text(
                        stringResource(Res.string.stack_debayer_live_locked),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            LiveStackStats(
                target, live.received, live.accepted, live.rejected, live.dropped,
                live.exposureSeconds, live.stars, live.rmsPixels, live.rotationDegrees
            )
            Text(
                stringResource(
                    Res.string.stack_perf,
                    formatDecimal(live.processingMs, 1),
                    live.javaPeakBytes / 1048576L,
                    live.nativePeakBytes / 1048576L
                ),
                style = MaterialTheme.typography.bodySmall
            )
            if (live.reason.isNotEmpty() && !live.atCaptureLimit) {
                Text(
                    if (live.reason == "capture_limit_reached")
                        stringResource(Res.string.capture_limit_paused_hint)
                    else stackMessage(live.reason),
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
            live.diagnostic?.takeIf {
                !it.startable && (live.readinessCode == "memory_budget" || live.readinessCode == "input_budget")
            }?.let {
                Text(
                    stringResource(
                        Res.string.stack_live_budget_detail,
                        (it.workingBytes / 1048576L).toInt(),
                        (it.budgetBytes / 1048576L).toInt(),
                        (it.totalBytes / 1048576L).toInt(),
                        (it.systemBudgetBytes / 1048576L).toInt()
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (phase == LiveStackPhase.RESET_REQUIRED && live.reason != "REFERENCE_RESTART_REQUIRED") {
                Text(stringResource(Res.string.stack_reset_required))
            }
            if (showExportInPanel && live.hasResult && canControl) {
                Button(onClick = actions.onExport, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                    Text(stringResource(Res.string.stack_export))
                }
            }
            val processing = live.processing
            if (processing != null && live.hasResult && !live.offlineLocked) {
                SharedProcessingControls(
                    p = processing,
                    busy = task.busy,
                    onPreset = actions.onPreset,
                    onAutoStretch = actions.onAutoStretch,
                    update = actions.onProcessing,
                    onReset = actions.onResetProcessing,
                    onBackground = onEditBackground
                )
                if (live.backgroundWarning.isNotEmpty() && live.backgroundWarning != "DISABLED") {
                    Text(
                        stringResource(Res.string.stack_bg_warning, stackMessage(live.backgroundWarning)),
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
                Text(
                    stringResource(Res.string.stack_export_hint),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (live.taskMessage.isNotEmpty()) {
                Text(stackMessage(live.taskMessage), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!task.busy && (live.exporting || ui.rendering)) {
                Text(
                    stringResource(if (live.exporting) Res.string.stack_phase_exporting
                        else Res.string.stack_rendering)
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(onClick = {
                    if (live.exporting) actions.onCancelTask() else actions.onCancelRendering()
                }, shape = MaterialTheme.shapes.small) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        }
    }
}

@Composable
private fun StackLiveDock(ui: StackPageUi, actions: StackPageActions) {
    val live = ui.live
    if (live.atCaptureLimit) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)
        ) {
            Text(
                stringResource(Res.string.capture_limit_paused_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
            live.recordLimit?.let { limit ->
                RecordLimitSelector(
                    limit = limit,
                    onSelect = actions.onSetRecordLimit,
                    liveFrameCount = live.accepted.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    liveExposureSeconds = live.exposureSeconds,
                    limitPaused = false,
                    onContinueWithoutLimit = actions.onContinueAfterCaptureLimit
                ) { open ->
                    OutlinedButton(onClick = open, shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.stack_change_limit)) }
                }
            }
            Button(
                onClick = actions.onContinueAfterCaptureLimit,
                enabled = ui.canControl,
                shape = MaterialTheme.shapes.small
            ) { Text(stringResource(Res.string.capture_limit_continue)) }
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterChip(
            selected = !live.showStack,
            onClick = { if (live.showStack) actions.onSetDisplay(false) },
            label = { Text(stringResource(Res.string.stack_single), maxLines = 1) },
            shape = MaterialTheme.shapes.small
        )
        FilterChip(
            selected = live.showStack,
            onClick = { if (!live.showStack) actions.onSetDisplay(true) },
            label = { Text(stringResource(Res.string.stack_accumulated), maxLines = 1) },
            shape = MaterialTheme.shapes.small
        )
        Text(
            text = if (live.phase == LiveStackPhase.EMPTY) stackLivePhase(live.phase)
            else stringResource(
                Res.string.stack_eaa_summary,
                live.accepted,
                formatDecimal(live.exposureSeconds, 1)
            ),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (live.phase == LiveStackPhase.RUNNING) {
            Button(onClick = actions.onPauseLive, enabled = ui.canControl, shape = MaterialTheme.shapes.small) {
                Icon(Icons.Default.Pause, null, Modifier.size(18.dp))
            }
        } else if (live.phase == LiveStackPhase.PAUSED) {
            Button(onClick = actions.onStartLive, enabled = ui.canControl, shape = MaterialTheme.shapes.small) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun OfflineStackSection(
    ui: StackPageUi,
    offline: StackOfflineUi,
    source: StackSourceUi?,
    task: StackTaskUi,
    region: StackPixelRoiUi?,
    plan: StackOfflinePlanUi?,
    softwareBin: Int,
    onSoftwareBin: (Int) -> Unit,
    localAlignment: Boolean,
    onLocalAlignment: (Boolean) -> Unit,
    exactRange: Boolean,
    onExactRange: (Boolean) -> Unit,
    decodeExpanded: Boolean,
    onDecodeExpanded: (Boolean) -> Unit,
    roiX: String,
    onRoiX: (String) -> Unit,
    roiY: String,
    onRoiY: (String) -> Unit,
    roiW: String,
    onRoiW: (String) -> Unit,
    roiH: String,
    onRoiH: (String) -> Unit,
    percent: String,
    onPercent: (String) -> Unit,
    count: String,
    onCount: (String) -> Unit,
    canDecode: Boolean,
    canAnalyze: Boolean,
    canStackPlanetary: Boolean,
    canStackDeepSky: Boolean,
    analysisMatches: Boolean,
    onDrawRoi: () -> Unit,
    onChooseFiles: () -> Unit,
    onBrowseRecordings: () -> Unit,
    onOpenFullFrame: () -> Unit,
    showCalibrationEntry: Boolean,
    onOpenCalibration: () -> Unit,
    actions: StackPageActions
) {
    val target = ui.target
    val canControl = ui.canControl
    val fits = source?.fits == true
    val livePhase = ui.live.phase
    if (livePhase != LiveStackPhase.EMPTY) {
        Text(
            stringResource(Res.string.stack_reason_reset_live),
            color = MaterialTheme.colorScheme.tertiary
        )
        TextButton(onClick = actions.onOpenLiveWorkspace) {
            Text(stringResource(Res.string.stack_eaa_title))
        }
    }
    if (source == null && task.message.substringBefore(':') == "cfa_unknown_header") {
        Column(Modifier.testTag("offline-cfa-recovery")) {
            Text(
                stringResource(Res.string.stack_decode_settings),
                style = MaterialTheme.typography.titleSmall
            )
            SharedSerCfaSelector(
                selected = offline.cfaInterpretation,
                enabled = canDecode,
                requiresResetConfirmation = false,
                onSelect = { actions.onCfa(it, false) }
            )
        }
    }
    Button(
        onClick = onBrowseRecordings,
        enabled = canControl && !task.busy,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small
    ) {
        Text(stringResource(if (target == StackTarget.DEEP_SKY) Res.string.stack_pick_lights
            else Res.string.stack_local_files))
    }
    OutlinedButton(
        onClick = onChooseFiles,
        enabled = canControl && !task.busy,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small
    ) {
        Text(stringResource(if (target == StackTarget.DEEP_SKY) Res.string.stack_import_lights
            else Res.string.stack_import_other))
    }
    if (source == null) {
        Text(stringResource(Res.string.stack_fits_library_hint), style = MaterialTheme.typography.bodySmall)
    }
    if (showCalibrationEntry) {
        CalibrationEntry(offline.calibration.selected) { onOpenCalibration() }
    }
    Text(
        if (task.phase == StackTaskPhaseUi.READY && target == StackTarget.DEEP_SKY)
            stringResource(Res.string.stack_lights_ready)
        else stackTaskPhaseLabel(task.phase),
        style = MaterialTheme.typography.titleSmall
    )
    if (source != null) {
        val name = if (source.fits && source.fitsCount > 1) stringResource(Res.string.stack_fits_files)
        else source.name
        Text(
            stringResource(
                Res.string.stack_source, name, source.width, source.height,
                source.bits, source.frames.toInt()
            )
        )
        val layoutLabel = if (source.effectiveLayout == "MONO")
            stringResource(Res.string.stack_cfa_mono) else source.effectiveLayout
        Text(
            if (fits || source.canOverrideCfa)
                stringResource(Res.string.stack_cfa_detected, layoutLabel)
            else stringResource(Res.string.stack_cfa_rgb),
            style = MaterialTheme.typography.bodySmall
        )
        if (!fits || source.isBayer) {
            TextButton(onClick = { onDecodeExpanded(!decodeExpanded) }) {
                Text(
                    stringResource(
                        if (decodeExpanded) Res.string.stack_decode_hide_settings
                        else Res.string.stack_decode_settings
                    )
                )
            }
        }
        if (decodeExpanded) {
            if (source.canOverrideCfa) {
                SharedSerCfaSelector(
                    selected = offline.cfaInterpretation,
                    enabled = canDecode,
                    requiresResetConfirmation = task.histogram.isNotEmpty() || offline.hasResult,
                    onSelect = { actions.onCfa(it, false) }
                )
            }
            if (source.isBayer) {
                DemosaicSelector(
                    selected = offline.demosaicAlgorithm,
                    enabled = canDecode,
                    requiresResetConfirmation = task.histogram.isNotEmpty() || offline.hasResult,
                    onSelect = { actions.onDemosaic(it, false) }
                )
            }
            if (!fits) {
                Text(
                    stringResource(
                        Res.string.stack_cfa_effective,
                        layoutLabel,
                        source.headerColorId
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    stringResource(Res.string.stack_decode_hint),
                    style = MaterialTheme.typography.bodySmall
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("COMPATIBILITY" to Res.string.stack_endian_compat,
                        "SPECIFICATION" to Res.string.stack_endian_spec).forEach { (value, label) ->
                        FilterChip(
                            selected = offline.endianConvention == value,
                            enabled = canDecode,
                            onClick = {
                                if (offline.endianConvention != value)
                                    actions.onEndian(value, offline.sampleAlignment)
                            },
                            label = { Text(stringResource(label)) },
                            shape = MaterialTheme.shapes.small
                        )
                    }
                }
                Text(stringResource(Res.string.stack_alignment))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("AUTO" to Res.string.stack_auto,
                        "RIGHT" to Res.string.stack_right,
                        "LEFT" to Res.string.stack_left).forEach { (value, label) ->
                        FilterChip(
                            selected = offline.sampleAlignment == value,
                            enabled = canDecode,
                            onClick = {
                                if (offline.sampleAlignment != value)
                                    actions.onEndian(offline.endianConvention, value)
                            },
                            label = { Text(stringResource(label)) },
                            shape = MaterialTheme.shapes.small
                        )
                    }
                }
            }
        }
        Text(
            stringResource(Res.string.stack_offline_region),
            style = MaterialTheme.typography.titleSmall
        )
        if (region == null) {
            Text(
                stackMessage("invalid_roi"),
                color = MaterialTheme.colorScheme.error
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(Res.string.stack_offline_bin),
                Modifier.align(Alignment.CenterVertically)
            )
            (1..4).forEach { value ->
                FilterChip(
                    selected = softwareBin == value,
                    enabled = canControl && !task.busy,
                    onClick = { onSoftwareBin(value) },
                    modifier = Modifier.testTag("offline-bin-$value"),
                    label = { Text("$value×") },
                    shape = MaterialTheme.shapes.small
                )
            }
        }
        if (plan != null) {
            if (plan.issue == null) {
                Text(
                    stringResource(
                        Res.string.stack_offline_estimate,
                        plan.width, plan.height,
                        formatDecimal(plan.workingBytes / 1048576.0, 1),
                        formatDecimal(plan.budgetBytes / 1048576.0, 1),
                        formatDecimal(plan.totalBytes / 1048576.0, 1),
                        formatDecimal(plan.systemBudgetBytes / 1048576.0, 1)
                    ),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("offline-budget"),
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                ObservatoryNotice(
                    title = stringResource(Res.string.stack_offline_memory_title),
                    body = stringResource(
                        Res.string.stack_offline_estimate,
                        plan.width, plan.height,
                        formatDecimal(plan.workingBytes / 1048576.0, 1),
                        formatDecimal(plan.budgetBytes / 1048576.0, 1),
                        formatDecimal(plan.totalBytes / 1048576.0, 1),
                        formatDecimal(plan.systemBudgetBytes / 1048576.0, 1)
                    ),
                    tone = NoticeTone.ERROR,
                    modifier = Modifier.testTag("offline-budget"),
                    primaryAction = plan.suggestedBin?.let { suggestedBin ->
                        @Composable {
                            Button(
                                onClick = { onSoftwareBin(suggestedBin) },
                                enabled = canControl && !task.busy,
                                modifier = Modifier.testTag("offline-bin-suggested"),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(stringResource(Res.string.stack_offline_use_bin, suggestedBin))
                            }
                        }
                    },
                    secondaryAction = plan.suggestedRoi?.let { suggested ->
                        @Composable {
                            TextButton(
                                enabled = canControl && !task.busy,
                                modifier = Modifier.testTag("offline-roi-suggested"),
                                onClick = {
                                    onRoiX(suggested.left.toString())
                                    onRoiY(suggested.top.toString())
                                    onRoiW(suggested.width.toString())
                                    onRoiH(suggested.height.toString())
                                }
                            ) {
                                Text(stringResource(Res.string.stack_offline_use_roi, suggested.width, suggested.height))
                            }
                        }
                    }
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenFullFrame, enabled = canControl && !task.busy, shape = MaterialTheme.shapes.small) {
                Text(stringResource(Res.string.stack_full_frame))
            }
            OutlinedButton(
                onClick = onDrawRoi,
                enabled = canControl && !task.busy && offline.sourcePreviewAvailable,
                shape = MaterialTheme.shapes.small
            ) { Text(stringResource(Res.string.stack_draw_roi)) }
        }
        TextButton(onClick = { onExactRange(!exactRange) }) {
            Text(stringResource(if (exactRange) Res.string.stack_offline_hide_exact_range
                else Res.string.stack_offline_exact_range))
        }
        if (exactRange) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StackNumberField(roiX, onRoiX, Res.string.stack_roi_x, Modifier.weight(1f), canControl && !task.busy)
                StackNumberField(roiY, onRoiY, Res.string.stack_roi_y, Modifier.weight(1f), canControl && !task.busy)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StackNumberField(roiW, onRoiW, Res.string.stack_roi_w, Modifier.weight(1f), canControl && !task.busy)
                StackNumberField(roiH, onRoiH, Res.string.stack_roi_h, Modifier.weight(1f), canControl && !task.busy)
            }
        }
        if (target == StackTarget.PLANETARY) {
            StackSwitchLine(Res.string.stack_local_alignment, localAlignment, canControl && !task.busy) {
                onLocalAlignment(it)
            }
            Button(
                onClick = {
                    region?.let { actions.onAnalyze(it, localAlignment, softwareBin) }
                },
                enabled = canAnalyze,
                modifier = Modifier.fillMaxWidth().testTag("offline-analyze"),
                shape = MaterialTheme.shapes.small
            ) { Text(stringResource(Res.string.stack_analyze)) }
            if (task.histogram.isNotEmpty()) {
                Text(
                    stringResource(
                        Res.string.stack_quality,
                        task.qualityFrames.toInt(),
                        task.referenceFrame.toInt() + 1
                    )
                )
                StackQualityHistogram(task.histogram)
                Text(stringResource(Res.string.stack_keep), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(10, 25, 50).forEach { value ->
                        FilterChip(
                            selected = percent == value.toString() && count.isBlank(),
                            onClick = {
                                onPercent(value.toString())
                                onCount("")
                            },
                            label = { Text("$value%") },
                            shape = MaterialTheme.shapes.small
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StackNumberField(
                        percent, onPercent, Res.string.stack_percent,
                        Modifier.weight(1f), canControl && !task.busy
                    )
                    StackNumberField(
                        count, onCount, Res.string.stack_count,
                        Modifier.weight(1f), canControl && !task.busy
                    )
                }
                Text(
                    stringResource(Res.string.stack_selection_hint),
                    style = MaterialTheme.typography.bodySmall
                )
                Button(
                    onClick = {
                        val p = percent.toDoubleOrNull() ?: return@Button
                        val n = count.toLongOrNull()
                        region?.let { actions.onStackPlanetary(p, n, it, localAlignment, softwareBin) }
                    },
                    enabled = canStackPlanetary,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small
                ) { Text(stringResource(Res.string.stack_align)) }
            }
            task.planetaryStats?.let { stats ->
                Text(
                    stringResource(
                        Res.string.stack_offline_stats,
                        stats.selectedFrames.toInt(),
                        stats.stackedFrames.toInt(),
                        stats.alignmentPoints,
                        formatDecimal(stats.meanCorrelation, 3),
                        stats.elapsedMillis.toInt(),
                        (stats.estimatedPeakBytes / 1024L / 1024L).toInt()
                    )
                )
                val modeLabels = mapOf(
                    "GLOBAL" to stringResource(Res.string.stack_mode_global),
                    "MULTIPOINT" to stringResource(Res.string.stack_mode_local),
                    "FALLBACK" to stringResource(Res.string.stack_mode_fallback)
                )
                val modes = stats.modeCounts.entries.joinToString { entry ->
                    (modeLabels[entry.key] ?: modeLabels.getValue("FALLBACK")) +
                        ": ${entry.value}"
                }
                val rejectedParts = mutableListOf<String>()
                for ((key, value) in stats.rejectionCounts) {
                    rejectedParts += stackMessage(key) + ": $value"
                }
                val rejected = rejectedParts.joinToString()
                Text(
                    stringResource(Res.string.stack_modes, modes),
                    style = MaterialTheme.typography.bodySmall
                )
                if (rejected.isNotEmpty()) {
                    Text(
                        stringResource(Res.string.stack_rejections, rejected),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (stats.framesWithUnknownExposure > 0) {
                    Text(
                        stringResource(
                            Res.string.stack_unknown_exposure,
                            stats.framesWithUnknownExposure.toInt()
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        } else {
            Button(
                onClick = { region?.let { actions.onStackDeepSky(it, softwareBin) } },
                enabled = canStackDeepSky,
                modifier = Modifier.fillMaxWidth().testTag("stack-deep-sky-start"),
                shape = MaterialTheme.shapes.small
            ) { Text(stringResource(Res.string.stack_deep_sky_start)) }
            task.deepSkyStats?.let { stats ->
                Text(
                    stringResource(
                        Res.string.stack_deep_sky_stats,
                        stats.acceptedFrames.toInt(),
                        stats.rejectedFrames.toInt(),
                        formatDecimal(stats.exposureSeconds, 1)
                    ),
                    style = MaterialTheme.typography.titleSmall
                )
                stats.referenceStars?.let { stars ->
                    Text(
                        stringResource(
                            Res.string.stack_deep_sky_reference,
                            stats.referenceFrame.toInt() + 1,
                            stars,
                            formatDecimal(stats.referenceElongation ?: 0.0, 2),
                            formatDecimal((stats.referenceRegistrationSuccess ?: 0.0) * 100.0, 1)
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (stats.unknownExposureFrames > 0) {
                    Text(
                        stringResource(
                            Res.string.stack_unknown_exposure,
                            stats.unknownExposureFrames.toInt()
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (stats.rejectionCounts.isNotEmpty()) {
                    val rejectedParts = mutableListOf<String>()
                    for ((key, value) in stats.rejectionCounts) {
                        rejectedParts += stackMessage(key) + ": $value"
                    }
                    Text(
                        stringResource(
                            Res.string.stack_rejections,
                            rejectedParts.joinToString()
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        OutlinedButton(
            onClick = actions.onClearOffline,
            enabled = canControl && !task.busy,
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.small
        ) { Text(stringResource(Res.string.stack_clear_offline)) }
    }
}

@Composable
private fun StackLiveRoiDialog(
    planner: StackRoiPanelUi?,
    actions: StackPageActions,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            Modifier.padding(12.dp).fillMaxWidth().height(520.dp),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(Res.string.stack_roi_title),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Button(
                        onClick = actions.onStopMount,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        shape = MaterialTheme.shapes.small
                    ) { Text("STOP") }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, stringResource(Res.string.close))
                    }
                }
                if (planner == null) {
                    Text(
                        stringResource(Res.string.stack_roi_need_camera),
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    var pending by remember { mutableStateOf(false) }
                    var rejected by remember { mutableStateOf(false) }
                    var review by remember { mutableIntStateOf(0) }
                    LaunchedEffect(planner.revision) {
                        pending = false
                        rejected = false
                        review = 0
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        if (rejected) {
                            Text(
                                stringResource(Res.string.stack_roi_changed),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        SharedStackRoiPanel(
                            context = if (pending) planner.copy(
                                application = StackRoiApplyState(StackRoiApplyPhase.APPLYING)
                            ) else planner,
                            showBinning = true,
                            onBin = { bin ->
                                if (!pending) scope.launch {
                                    pending = true
                                    rejected = !actions.changeLiveRoiBin(bin)
                                    if (rejected) review++
                                    pending = false
                                }
                            },
                            plan = { choice ->
                                var retry by remember(planner, choice, review) { mutableIntStateOf(0) }
                                var answer by remember(planner, choice, review) {
                                    mutableStateOf<StackRoiPlan?>(null)
                                }
                                var failed by remember(planner, choice, review) { mutableStateOf(false) }
                                LaunchedEffect(planner, choice, review, retry) {
                                    failed = false
                                    val result = actions.planLiveRoi(choice)
                                    answer = result
                                    failed = result == null
                                }
                                if (failed) {
                                    Column {
                                        Text(
                                            stringResource(Res.string.stack_roi_changed),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                        TextButton(onClick = { retry++ }) {
                                            Text(stringResource(Res.string.observatory_retry))
                                        }
                                    }
                                    null
                                } else if (answer == null) {
                                    LinearProgressIndicator(Modifier.fillMaxWidth())
                                    null
                                } else answer
                            },
                            onApply = { roi, choice ->
                                if (!pending) scope.launch {
                                    pending = true
                                    rejected = !actions.applyLiveRoi(roi, choice)
                                    if (rejected) review++
                                    pending = false
                                }
                                true
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun stackTaskPhaseLabel(phase: StackTaskPhaseUi): String = stringResource(when (phase) {
    StackTaskPhaseUi.EMPTY -> Res.string.stack_phase_empty
    StackTaskPhaseUi.READING -> Res.string.stack_phase_reading
    StackTaskPhaseUi.READY -> Res.string.stack_phase_ready
    StackTaskPhaseUi.REFERENCE_SELECTION -> Res.string.stack_phase_reference_selection
    StackTaskPhaseUi.ANALYZING -> Res.string.stack_phase_analyzing
    StackTaskPhaseUi.ANALYZED -> Res.string.stack_phase_analyzed
    StackTaskPhaseUi.REGISTERING -> Res.string.stack_phase_registering
    StackTaskPhaseUi.STACKING -> Res.string.stack_phase_stacking
    StackTaskPhaseUi.PROCESSING -> Res.string.stack_phase_processing
    StackTaskPhaseUi.EXPORTING -> Res.string.stack_phase_exporting
    StackTaskPhaseUi.COMPLETE -> Res.string.stack_phase_complete
    StackTaskPhaseUi.CANCELLED -> Res.string.stack_phase_cancelled
    StackTaskPhaseUi.FAILED -> Res.string.stack_phase_failed
})

@Composable
private fun StackSwitchLine(
    label: org.jetbrains.compose.resources.StringResource,
    checked: Boolean,
    enabled: Boolean,
    change: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = change, enabled = enabled)
    }
}

@Composable
private fun StackNumberField(
    value: String,
    change: (String) -> Unit,
    label: org.jetbrains.compose.resources.StringResource,
    modifier: Modifier,
    enabled: Boolean
) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        modifier = modifier,
        label = { Text(stringResource(label)) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    )
}

@Composable
private fun StackQualityHistogram(values: List<Long>) {
    val color = MaterialTheme.colorScheme.primary
    val description = stringResource(Res.string.stack_keep)
    Canvas(
        Modifier.fillMaxWidth().height(72.dp).semantics {
            contentDescription = description
        }
    ) {
        val max = values.maxOrNull()?.coerceAtLeast(1) ?: 1
        val bin = size.width / values.size.coerceAtLeast(1)
        values.forEachIndexed { index, count ->
            val h = (count.toDouble() / max * size.height).toFloat()
            drawRect(
                color,
                Offset(index * bin, size.height - h),
                Size((bin - 1).coerceAtLeast(1f), h)
            )
        }
    }
}
