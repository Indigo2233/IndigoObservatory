@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Usb
import com.indigo.mobileobservatory.ui.components.WorkspaceConfirmation
import com.indigo.mobileobservatory.ui.components.LocalSingleSurface
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.indigo.mobileobservatory.camera.ObservatoryExposureFormat
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.quality.InspectionSource
import com.indigo.mobileobservatory.quality.LocalStarWorkspace
import com.indigo.mobileobservatory.remote.shared.remoteEpochMillis
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.CameraCfaDialog
import com.indigo.mobileobservatory.ui.components.CameraOverlayPanel
import com.indigo.mobileobservatory.ui.components.CameraPreviewTools
import com.indigo.mobileobservatory.ui.components.CameraPreviewToolsAvailability
import com.indigo.mobileobservatory.ui.components.CaptureControlPanelHost
import com.indigo.mobileobservatory.ui.components.CaptureMountPad
import com.indigo.mobileobservatory.ui.components.CapturePreviewFrame
import com.indigo.mobileobservatory.ui.components.CapturePreviewLayout
import com.indigo.mobileobservatory.ui.components.ControlPanel
import com.indigo.mobileobservatory.ui.components.ControlPanelSection
import com.indigo.mobileobservatory.ui.components.LocalPreviewFocusMeter
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryDivider
import com.indigo.mobileobservatory.ui.components.ObservatoryIconButton
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatoryStatusChip
import com.indigo.mobileobservatory.ui.components.ObservatoryTargetPickerDialog
import com.indigo.mobileobservatory.ui.components.PortraitCaptureControls
import com.indigo.mobileobservatory.ui.components.PreviewFocusAssistSession
import com.indigo.mobileobservatory.ui.components.PreviewFocusTarget
import com.indigo.mobileobservatory.ui.components.RecordBar
import com.indigo.mobileobservatory.ui.components.RoiEditing
import com.indigo.mobileobservatory.ui.components.RoiEditingLimits
import com.indigo.mobileobservatory.ui.components.SharedFocusAssistOverlay
import com.indigo.mobileobservatory.ui.components.SharedVirtualObservationBar
import com.indigo.mobileobservatory.ui.components.SolarRoiIssue
import com.indigo.mobileobservatory.ui.components.centeredFocusRegion
import com.indigo.mobileobservatory.ui.components.captureTargetDisplayName
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.components.solarRoiAvailable
import com.indigo.mobileobservatory.ui.components.solarRoiIssue
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryRoiUi
import com.indigo.mobileobservatory.ui.model.ObservatorySequenceUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.toMountMotionState
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

internal data class CaptureRoiSessionKey(
    val host: String?,
    val phase: String,
    val role: String,
    val canControl: Boolean,
    val controller: Boolean,
    val mountSession: Long?,
    val controlEpoch: Long,
    val cameraSerial: String?,
    val cameraName: String?,
    val binning: Int,
    val connected: Boolean
)

internal fun captureRoiSessionKey(state: ObservatorySessionUi): CaptureRoiSessionKey {
    val camera = state.camera
    return CaptureRoiSessionKey(
        host = state.baseUrl,
        phase = state.phase.name,
        role = state.role.name,
        canControl = state.canControl,
        controller = state.control.isController,
        mountSession = state.mount.sessionId,
        controlEpoch = state.mount.controlEpoch,
        cameraSerial = camera.serialNumber,
        cameraName = camera.name,
        binning = camera.binning,
        connected = camera.connected
    )
}

/** Shared capture business state used by both Android and remote session adapters. */
internal fun ObservatorySessionUi.canEditCaptureSelection(): Boolean {
    val recording = camera.recording
    val stackBlocking = stack.phase.isNotBlank() &&
        !stack.phase.equals("empty", ignoreCase = true) &&
        !stack.phase.equals("closed", ignoreCase = true) &&
        !stack.phase.equals("idle", ignoreCase = true)
    return canControl && !recording.active && !recording.finalizing &&
        !stackBlocking && !sequence.running && !sequence.paused
}

/** A connected controller keeps the pad mounted for safe disabling while writes are restricted. */
internal fun captureMountPadAvailable(state: ObservatorySessionUi): Boolean =
    state.canControl && state.mount.connected

/** Rate selection requires the Host-reported slew-rate capability in addition to the pad. */
internal fun captureMountRateChangeAvailable(state: ObservatorySessionUi): Boolean =
    captureMountPadAvailable(state) && state.mount.canSetSlewRate

/**
 * One capture page body for Android local, Android remote and Web.
 *
 * Control bars, preview tools, capture entry points, menus, record controls,
 * focus assist chrome, solar ROI and virtual observation orchestration live here.
 * Session adapters bind state/actions and the platform preview frame.
 */
@Composable
fun ObservatoryCapturePage(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    portrait: Boolean,
    preview: @Composable (CapturePreviewHostState, Modifier) -> Unit,
    modifier: Modifier = Modifier,
    platform: CapturePagePlatform = CapturePagePlatform(),
    onOpenSolarReconstruction: () -> Unit = actions.navigation::openSolarScan
) {
    val camera = state.camera
    val mount = state.mount
    val recording = camera.recording
    val connected = camera.connected
    val writable = state.canControl && connected
    val selectionEditable = state.canEditCaptureSelection()
    val targetChooserEnabled = selectionEditable
    val mountMotionState = remember(mount) { mount.toMountMotionState() }
    val histogramChart = platform.histogram
    val roiSessionKey = captureRoiSessionKey(state)

    var showPanel by rememberSaveable { mutableStateOf(true) }
    val panelVisible = showPanel
    val sidePanelVisible = writable && !portrait && panelVisible
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var activeSection by rememberSaveable { mutableStateOf(ControlPanelSection.CAPTURE) }
    var manualRoi by rememberSaveable { mutableStateOf(false) }
    val portraitSettingsOpen = portrait && showSettings && connected
    var showOverlayPanel by rememberSaveable { mutableStateOf(true) }
    var showFocusHistogram by rememberSaveable { mutableStateOf(false) }
    var showCenterMarker by rememberSaveable { mutableStateOf(false) }
    var showCfa by rememberSaveable { mutableStateOf(false) }
    var showAutofocus by rememberSaveable { mutableStateOf(false) }
    val afRunning = state.sequence.autofocusProgress?.running == true
    LaunchedEffect(afRunning) {
        if (afRunning) showAutofocus = true
    }
    var showTargetPicker by rememberSaveable { mutableStateOf(false) }
    var planetDialog by rememberSaveable { mutableStateOf(false) }
    var fitTrigger by rememberSaveable { mutableIntStateOf(0) }
    var actualPixelsTrigger by rememberSaveable { mutableIntStateOf(0) }
    var actualPixels by rememberSaveable { mutableStateOf(false) }
    var showMountPad by rememberSaveable(mount.sessionId, mount.controlEpoch, mount.connected) {
        mutableStateOf(true)
    }
    val scope = rememberCoroutineScope()

    LaunchedEffect(targetChooserEnabled) {
        if (!targetChooserEnabled) showTargetPicker = false
    }
    LaunchedEffect(portrait, connected) {
        if (!portrait || !connected) {
            showSettings = false
            manualRoi = false
        }
    }
    LaunchedEffect(panelVisible) { platform.onPanelVisibilityChanged(panelVisible) }
    ObservatoryPopupBackHandler(enabled = platform.dismissPanelOnBack && !panelVisible && !portraitSettingsOpen) {
        showPanel = true
    }

    val previewImage = platform.previewImage ?: state.preview
    val focusMeter = LocalPreviewFocusMeter.current
    val focusSession = remember(focusMeter) { PreviewFocusAssistSession(focusMeter) }
    DisposableEffect(focusSession) {
        onDispose { focusSession.release() }
    }
    var pageFocusAssistEnabled by rememberSaveable { mutableStateOf(false) }
    var pageFocusTarget by rememberSaveable { mutableStateOf(PreviewFocusTarget.STAR) }
    var pageFocusSizeIndex by rememberSaveable { mutableIntStateOf(0) }
    val pageFocusRegion = remember(previewImage?.width, previewImage?.height, pageFocusSizeIndex) {
        previewImage?.let { centeredFocusRegion(it.width, it.height, pageFocusSizeIndex) }
    }
    val focusSequence = remember { longArrayOf(0L) }
    val boundFocus = platform.focus
    LaunchedEffect(
        previewImage,
        pageFocusAssistEnabled,
        focusSession.selection,
        focusMeter,
        boundFocus == null
    ) {
        if (boundFocus == null && pageFocusAssistEnabled && focusMeter != null &&
            previewImage != null && focusSession.selection != null
        ) {
            focusSession.measure(
                bitmap = previewImage,
                sequence = ++focusSequence[0],
                nowNanos = remoteEpochMillis() * 1_000_000L
            )
        }
    }
    val focusEnabled = boundFocus?.enabled ?: pageFocusAssistEnabled
    val focusAvailable = boundFocus?.available ?: (focusMeter != null)
    val focusTarget = boundFocus?.target ?: pageFocusTarget
    val focusSelection = boundFocus?.selection ?: focusSession.selection
    val focusPlanned = boundFocus?.plannedRegion ?: focusSelection?.region ?: pageFocusRegion
    val focusSamples = boundFocus?.samples ?: focusSession.trace.samples
    val focusAutoExposure = boundFocus?.autoExposure ?: !camera.autoExposureMode.equals("OFF", true)
    val focusWindow = if (focusEnabled) focusPlanned else null
    val toggleFocus: () -> Unit = {
        if (boundFocus != null) {
            boundFocus.onToggle()
        } else {
            pageFocusAssistEnabled = !pageFocusAssistEnabled
            focusSession.clear()
        }
    }
    val changeFocusTarget: (PreviewFocusTarget) -> Unit = { target ->
        if (boundFocus != null) {
            boundFocus.onTargetChange(target)
        } else {
            pageFocusTarget = target
            val current = focusSession.selection
            if (current != null && previewImage != null) {
                focusSession.apply(current.sourceWidth, current.sourceHeight, current.region, target)
            }
        }
    }
    val applyFocus: () -> Unit = {
        if (boundFocus != null) {
            boundFocus.onApply()
        } else {
            val region = pageFocusRegion
            if (region != null && previewImage != null) {
                focusSession.apply(previewImage.width, previewImage.height, region, pageFocusTarget)
            }
        }
    }
    val reselectFocus: () -> Unit = {
        if (boundFocus != null) boundFocus.onReselect() else focusSession.clear()
    }
    val resetFocusScale: () -> Unit = {
        if (boundFocus != null) boundFocus.onResetScale() else focusSession.resetHistory()
    }
    val dismissFocus: () -> Unit = {
        if (boundFocus != null) {
            boundFocus.onDismiss()
        } else {
            pageFocusAssistEnabled = false
            focusSession.clear()
        }
    }
    val changeFocusSize: (() -> Unit)? = if (focusSelection == null) {
        if (boundFocus != null) boundFocus.onChangeSize else ({
            pageFocusSizeIndex = (pageFocusSizeIndex + 1) % 3
        })
    } else null

    val effectiveSolarFormat = platform.solarPixelFormat ?: camera.pixelFormat
    val solarAvailable = state.canControl && connected && (
        actions.capture.solarRoiAvailable() ?: (
            !camera.simulated && solarRoiAvailable(
                canControl = true,
                connected = true,
                supportsRoi = camera.supportsRoi,
                solarScan = state.capabilities.solarScan,
                pixelFormat = effectiveSolarFormat
            )
        )
    )
    val roiLimits = with(camera.roi) {
        RoiEditingLimits(
            sensorWidth = camera.imagingWidth,
            sensorHeight = camera.imagingHeight,
            minWidth = minWidth,
            minHeight = minHeight,
            widthStep = widthStep,
            heightStep = heightStep,
            offsetXStep = offsetXStep,
            offsetYStep = offsetYStep
        )
    }
    val appliedRoi = with(camera.roi) { Roi(x, y, width, height) }
    val roiSaver = remember {
        Saver<Roi, List<Int>>(
            save = { listOf(it.x, it.y, it.width, it.height) },
            restore = { Roi(it[0], it[1], it[2], it[3]) }
        )
    }
    var draft by rememberSaveable(stateSaver = roiSaver) {
        mutableStateOf(RoiEditing.clamp(appliedRoi, roiLimits))
    }
    var draftSessionKey by remember { mutableStateOf(roiSessionKey) }
    val effectiveDraft = if (draftSessionKey == roiSessionKey) draft
    else RoiEditing.clamp(appliedRoi, roiLimits)
    var draftRevision by remember { mutableIntStateOf(0) }
    var solarRequestId by remember { mutableIntStateOf(0) }
    var solarJob by remember { mutableStateOf<Job?>(null) }
    var findingSolarRoi by remember { mutableStateOf(false) }
    var solarBlock by remember { mutableStateOf<SolarRoiIssue?>(null) }
    var solarNoChange by remember { mutableStateOf(false) }
    var solarFailed by remember { mutableStateOf(false) }
    var hasSolarDraft by remember { mutableStateOf(false) }

    val currentRoiSessionKey by rememberUpdatedState(roiSessionKey)
    val currentRoiWritable by rememberUpdatedState(writable)
    LaunchedEffect(appliedRoi, roiLimits, roiSessionKey) {
        solarRequestId++
        solarJob?.cancel()
        solarJob = null
        findingSolarRoi = false
        draft = RoiEditing.clamp(appliedRoi, roiLimits)
        draftSessionKey = roiSessionKey
        draftRevision++
        hasSolarDraft = false
        solarBlock = null
        solarNoChange = false
        solarFailed = false
    }
    DisposableEffect(Unit) {
        onDispose {
            solarRequestId++
            solarJob?.cancel()
        }
    }
    fun updateDraftRoi(next: Roi) {
        draftSessionKey = roiSessionKey
        draft = RoiEditing.clamp(next, roiLimits)
        draftRevision++
    }
    fun applyDraftRoi() {
        val next = effectiveDraft
        draftSessionKey = roiSessionKey
        draft = next
        actions.capture.setRoi(
            ObservatoryRoiUi(
                x = next.x,
                y = next.y,
                width = next.width,
                height = next.height
            )
        )
    }
    fun dismissSolarRoi() {
        if (hasSolarDraft) {
            draft = RoiEditing.clamp(appliedRoi, roiLimits)
            draftSessionKey = roiSessionKey
        }
        hasSolarDraft = false
        solarBlock = null
        solarNoChange = false
        solarFailed = false
    }
    fun findSolarRoi() {
        if (!solarAvailable || findingSolarRoi || !writable) return
        val issue = solarRoiIssue(
            canControl = state.canControl,
            recordingActive = recording.active,
            recordingFinalizing = recording.finalizing,
            roiApplying = camera.roiApplying,
            previewPaused = camera.previewPaused,
            pixelFormat = effectiveSolarFormat,
            autoExposureMode = camera.autoExposureMode
        )
        if (issue != null) {
            solarBlock = issue
            solarNoChange = false
            solarFailed = false
            return
        }
        solarBlock = null
        solarNoChange = false
        solarFailed = false
        findingSolarRoi = true
        val requestId = ++solarRequestId
        val sessionKey = roiSessionKey
        val startRevision = draftRevision
        val sourceRoi = appliedRoi
        val limits = roiLimits
        solarJob?.cancel()
        solarJob = scope.launch {
            val timeoutJob = launch {
                delay(6_000)
                if (findingSolarRoi && solarRequestId == requestId &&
                    currentRoiSessionKey == sessionKey && currentRoiWritable
                ) {
                    findingSolarRoi = false
                    solarFailed = true
                }
            }
            actions.capture.recommendSolarRoi { result, _ ->
                if (solarRequestId != requestId || currentRoiSessionKey != sessionKey ||
                    !currentRoiWritable
                ) return@recommendSolarRoi
                timeoutJob.cancel()
                findingSolarRoi = false
                if (result == null) {
                    solarFailed = true
                    return@recommendSolarRoi
                }
                if (draftRevision != startRevision ||
                    !currentRoiSessionKey.canControl
                ) return@recommendSolarRoi
                val proposed = RoiEditing.fitSpectralStrip(
                    Roi(result.x, result.y, result.width, result.height),
                    sourceRoi,
                    limits
                )
                draft = proposed
                draftSessionKey = sessionKey
                hasSolarDraft = proposed != sourceRoi
                solarNoChange = !hasSolarDraft
                solarFailed = false
            }
        }
    }

    val virtualObservation = platform.virtualObservationOverride ?: actions.capture.virtualObservation()
    val virtualOverlay = virtualObservation?.takeIf {
        it.active || it.busy || !it.message.isNullOrBlank()
    }
    val padAvailable = captureMountPadAvailable(state)
    val mountPadVisible = padAvailable && showMountPad
    val virtualInMenu = virtualOverlay != null && state.canControl && focusEnabled &&
        mountPadVisible && connected
    val virtualStartAvailable = canStartVirtualObservation(
        capability = state.capabilities.virtualObservation,
        canControl = state.canControl,
        virtual = virtualObservation
    )
    val virtualExpansion = remember(virtualOverlay?.active, virtualInMenu, connected) {
        mutableStateOf(false)
    }

    var localFlipH by remember(mount.sessionId, mount.controlEpoch, camera.serialNumber) {
        mutableStateOf(camera.flipHorizontal)
    }
    var localFlipV by remember(mount.sessionId, mount.controlEpoch, camera.serialNumber) {
        mutableStateOf(camera.flipVertical)
    }
    var localRotation by remember(mount.sessionId, mount.controlEpoch, camera.serialNumber) {
        mutableIntStateOf(camera.rotationDegrees)
    }
    val flipH = if (platform.onFlipH != null) camera.flipHorizontal else localFlipH
    val flipV = if (platform.onFlipV != null) camera.flipVertical else localFlipV
    val rotation = if (platform.onRotation != null) camera.rotationDegrees else localRotation
    val toggleFlipH: () -> Unit = {
        platform.onFlipH?.invoke() ?: run { localFlipH = !localFlipH }
    }
    val toggleFlipV: () -> Unit = {
        platform.onFlipV?.invoke() ?: run { localFlipV = !localFlipV }
    }
    val setRotation: (Int) -> Unit = { degrees ->
        platform.onRotation?.invoke(degrees) ?: run { localRotation = degrees % 360 }
    }

    val overlayVisible = writable && histogramChart != null &&
        (if (focusEnabled) showFocusHistogram else showOverlayPanel)
    val lp750Available = camera.bayer
    val availability = remember(
        state.canControl, state.capabilities.plateSolve, state.capabilities.solarScan,
        lp750Available, mount.connected, mount.canManualMove, camera.planet != null,
        focusAvailable, histogramChart != null
    ) {
        CameraPreviewToolsAvailability(
            overlay = state.canControl && histogramChart != null,
            focusAssist = focusAvailable,
            centerMarker = true,
            plateSolve = state.canControl && state.capabilities.plateSolve,
            lp750 = lp750Available && state.canControl,
            planetTracking = camera.planet != null && writable,
            cfa = state.canControl,
            solar = state.capabilities.solarScan,
            mountPad = padAvailable
        )
    }
    platform.charts?.invoke(
        overlayVisible || (sidePanelVisible && activeSection == ControlPanelSection.IMAGE),
        sidePanelVisible && activeSection == ControlPanelSection.DEVICE &&
            (camera.coolingSupported || camera.sensorTempC != null)
    )

    val chooseTarget: () -> Unit = {
        if (targetChooserEnabled) {
            val onPlatformChooseTarget = platform.onChooseTarget
            if (onPlatformChooseTarget != null) onPlatformChooseTarget()
            else showTargetPicker = true
        }
    }
    val requestConnect: () -> Unit = platform.onRequestConnect ?: actions.equipment::scanEquipment
    val solveCurrentFrame: () -> Unit = {
        platform.onSolveCurrentFrame?.invoke() ?: actions.navigation.openPlateSolveCurrentFrame()
    }
    val previewAspectRatio = if (connected && camera.roi.width > 0 && camera.roi.height > 0) {
        if (rotation == 90 || rotation == 270) camera.roi.height.toFloat() / camera.roi.width
        else camera.roi.width.toFloat() / camera.roi.height
    } else null
    val motionStop: @Composable () -> Unit = {
        MountMotionStopBanner(
            state = mountMotionState,
            onStop = actions.mount::stopMountMotion,
            detail = mount.motionLabel.takeIf { it.isNotBlank() }
        )
    }

    val recordBar: @Composable () -> Unit = {
        RecordBar(
            isRecording = recording.active,
            frameCount = recording.frameCount,
            durationMs = recording.durationMs,
            bytesWritten = recording.bytes,
            selection = camera.captureSelection,
            captureFormatLabel = camera.captureFormat,
            recordFormatLabel = camera.recordFormat,
            recordLimit = recording.limit,
            selectionEditable = selectionEditable,
            canControl = writable,
            onFrameType = actions.capture::setCalibrationType,
            onChooseTarget = chooseTarget,
            onStartRecord = actions.capture::startRecording,
            onStopRecord = actions.capture::stopRecording,
            onCapture = actions.capture::capture,
            onSelectCaptureFormat = actions.capture::setCaptureFormat,
            onSelectRecordFormat = actions.capture::setRecordFormat,
            onSelectRecordLimit = actions.capture::setRecordLimit,
            portrait = portrait,
            panelExpanded = panelVisible,
            onOpenLibrary = actions.capture::openMedia,
            isFinalizing = recording.finalizing,
            liveFrameCount = state.stack.accepted,
            liveExposureSeconds = state.stack.exposureSeconds.takeIf { it > 0.0 },
            limitPaused = state.stack.paused &&
                state.stack.reason?.contains("limit", ignoreCase = true) == true,
            onContinueWithoutLimit = actions.capture::continueAfterRecordLimit,
            modifier = Modifier.testTag("capture-record-bar")
        )
    }

    Column(modifier.fillMaxSize()) {
        if (camera.simulated && portrait && connected) {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    // Leave room for the complete no-save warning at large font scales.
                    // Use the same exit icon as landscape, with its own touch target.
                    val compactExit = maxWidth < 300.dp * LocalDensity.current.fontScale
                    val exit = stringResource(Res.string.observatory_sim_camera_stop)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(Res.string.observatory_sim_camera_badge),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium
                        )
                        if (compactExit) {
                            IconButton(enabled = writable, onClick = actions.equipment::stopSimulatedCamera) {
                                Icon(Icons.Default.Close, exit)
                            }
                        } else {
                            TextButton(
                                enabled = writable,
                                onClick = actions.equipment::stopSimulatedCamera,
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            ) { Text(exit) }
                        }
                    }
                }
            }
        }
        if (captureSequenceStripVisible(state)) {
            CaptureSequenceStatusStrip(
                sequence = state.sequence,
                exposureCountdownSeconds = if (!camera.simulated && camera.exposureCountdown > 0.05f) {
                    camera.exposureCountdown.toDouble()
                } else {
                    null
                },
                canControl = state.canControl,
                onPause = actions.tasks::pauseSequence,
                onResume = actions.tasks::resumeSequence,
                onOpenSequence = actions.navigation::openSequence
            )
        }
        CapturePreviewLayout(
            portrait = portrait,
            showControls = connected && panelVisible,
            previewAspectRatio = previewAspectRatio,
            portraitPanelOpen = portraitSettingsOpen,
            modifier = Modifier.weight(1f),
            preview = { viewportHeight ->
                val live = LocalStarWorkspace.current?.takeIf { it.selected is InspectionSource.Live }
                val mountPadWidth = if (LocalDensity.current.fontScale >= 1.5f) 168.dp else 144.dp
                CapturePreviewFrame(
                    live = live,
                    viewportHeight = viewportHeight,
                    histogram = overlayVisible,
                    padWidth = if (mountPadVisible && connected) mountPadWidth else 0.dp,
                    modifier = Modifier.fillMaxSize().background(Color.Black),
                    image = {
                        val previewState = CapturePreviewHostState(
                            flipH = flipH,
                            flipV = flipV,
                            rotation = rotation,
                            showCenterMarker = showCenterMarker,
                            proposedRoi = if (camera.supportsRoi) effectiveDraft else null,
                            sourceRoi = appliedRoi,
                            focusWindow = focusWindow,
                            focusAssistEnabled = focusEnabled,
                            actualPixels = actualPixels,
                            fitTrigger = fitTrigger,
                            actualPixelsTrigger = actualPixelsTrigger,
                            preferFullWidth = portrait && !portraitSettingsOpen,
                            onFocusPosition = if (focusEnabled && focusSelection == null) {
                                boundFocus?.onFocusPosition
                            } else null
                        )
                        if (connected) {
                            preview(previewState, if (live == null) Modifier.fillMaxSize()
                                else Modifier.fillMaxSize().clearAndSetSemantics { })
                        } else if (live == null) {
                            CameraConnectionContent(
                                state = state,
                                actions = actions,
                                requestConnect = requestConnect,
                                platform = platform,
                                modifier = Modifier.align(Alignment.Center).padding(16.dp)
                            )
                        }
                    }
                ) { maxWidth, maxHeight, histogramWidth ->
                    val shortMountPreview = mountPadVisible && maxHeight < 208.dp
                    val compactOverlay = live != null || maxHeight < 260.dp ||
                        (maxHeight < 340.dp && LocalDensity.current.fontScale >= 1.3f)

                    if (connected) {
                        val overlayChart = histogramChart
                        if (overlayVisible && overlayChart != null) {
                            CameraOverlayPanel(
                                histogram = { chartModifier ->
                                    HistogramSlot(overlayChart, chartModifier, overlay = true)
                                },
                                roi = effectiveDraft,
                                sensorWidth = camera.imagingWidth,
                                sensorHeight = camera.imagingHeight,
                                modifier = Modifier
                                    .align(
                                        if (shortMountPreview && !focusEnabled) Alignment.BottomEnd
                                        else Alignment.BottomStart
                                    )
                                    .then(
                                        if (live != null) Modifier.widthIn(max = histogramWidth) else Modifier
                                    )
                                    .padding(8.dp)
                                    .testTag("capture-histogram"),
                                compact = compactOverlay
                            )
                        }

                        Column(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .zIndex(if (virtualExpansion.value) 1f else 0f)
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) indicators@{
                            Surface(
                                onClick = { actions.capture.setPreviewPaused(!camera.previewPaused) },
                                enabled = state.canControl,
                                color = if (camera.previewPaused) MaterialTheme.colorScheme.errorContainer
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
                                shape = MaterialTheme.shapes.small,
                                shadowElevation = 2.dp,
                                modifier = Modifier
                                    .size(44.dp)
                                    .testTag("capture-preview-pause")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (camera.previewPaused) Icons.Default.PlayArrow
                                        else Icons.Default.Pause,
                                        contentDescription = stringResource(
                                            if (camera.previewPaused) Res.string.observatory_capture_preview_resume
                                            else Res.string.observatory_capture_preview_pause
                                        ),
                                        tint = if (camera.previewPaused) MaterialTheme.colorScheme.onErrorContainer
                                        else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            // These indicators describe the changing feed, not the pinned sample.
                            if (live != null) return@indicators
                            if (camera.simulated && !portrait) {
                                val exit = stringResource(Res.string.observatory_sim_camera_stop)
                                Surface(
                                    modifier = Modifier
                                        .testTag("landscape-simulation-badge")
                                        .clickable(
                                            enabled = writable,
                                            onClickLabel = exit,
                                            role = Role.Button,
                                            onClick = actions.equipment::stopSimulatedCamera
                                        ),
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.tertiaryContainer
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            stringResource(Res.string.observatory_sim_camera_compact_badge),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                        Icon(Icons.Default.Close, exit, Modifier.size(14.dp))
                                    }
                                }
                            }

                            if (virtualOverlay != null && !virtualInMenu) {
                                SharedVirtualObservationBar(
                                    state = virtualOverlay,
                                    canControl = state.canControl,
                                    actions = actions.capture,
                                    captureOverlay = true,
                                    expansion = virtualExpansion,
                                    refreshState = { actions.capture.virtualObservation() }
                                )
                            }

                            camera.planet?.let { planet ->
                                PlanetTrackingBadge(
                                    ui = planet,
                                    recording = recording.active,
                                    open = { planetDialog = true }
                                )
                            }

                            if (camera.previewPaused) {
                                ObservatoryStatusChip(
                                    text = stringResource(Res.string.observatory_capture_preview_paused),
                                    tone = ObservatoryButtonTone.WARNING
                                )
                            }
                            if (recording.finalizing) {
                                ObservatoryStatusChip(
                                    text = stringResource(Res.string.observatory_capture_status_finalizing),
                                    tone = ObservatoryButtonTone.WARNING
                                )
                            } else if (recording.active) {
                                Surface(
                                    color = MaterialTheme.colorScheme.error,
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Text(
                                        " ${stringResource(Res.string.observatory_capture_status_recording)} ",
                                        color = MaterialTheme.colorScheme.onError,
                                        fontSize = 12.sp,
                                         fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        val notice = platform.notice
                        if (live == null && !notice.isNullOrBlank()) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(12.dp)
                                    .widthIn(max = 440.dp),
                                color = ObservatoryTheme.colors.scrim,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    notice,
                                    color = ObservatoryTheme.colors.onImage,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    maxLines = 3
                                )
                            }
                        }

                        if (live == null && !camera.simulated && camera.exposureCountdown > 0.05f) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(80.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    progress = { camera.exposureProgress },
                                    modifier = Modifier.size(72.dp),
                                    strokeWidth = 4.dp,
                                    color = ObservatoryTheme.colors.onImage.copy(alpha = 0.82f)
                                )
                                Text(
                                    stringResource(
                                        Res.string.capture_countdown_format,
                                        formatDecimal(camera.exposureCountdown.toDouble(), 1)
                                    ),
                                    color = ObservatoryTheme.colors.onImage,
                                    fontSize = 14.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        if (mountPadVisible) {
                            key(mount.sessionId, mount.controlEpoch) {
                                CaptureMountPad(
                                    rate = MountSlewRate.fromStoredName(mount.slewRate),
                                    enabled = mount.canHoldManualMove,
                                    canStart = mount.canStartManualMove,
                                    onMoveStart = { actions.mount.startManualMove(it.name) },
                                    onMoveStop = { actions.mount.stopManualMove(it.name) },
                                    onRateChange = if (captureMountRateChangeAvailable(state)) {
                                        { rate: MountSlewRate -> actions.mount.setSlewRate(rate.name) }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier
                                        .align(
                                            when {
                                                live != null -> Alignment.BottomEnd
                                                focusEnabled -> Alignment.TopStart
                                                shortMountPreview -> Alignment.BottomStart
                                                else -> Alignment.BottomEnd
                                            }
                                        )
                                        .padding(
                                            start = 8.dp,
                                            end = 8.dp,
                                            bottom = 8.dp,
                                            top = if (live == null && focusEnabled && maxHeight >= 320.dp) 60.dp else 8.dp
                                        )
                                )
                            }
                        }

                        if (live == null && focusEnabled && focusAvailable) {
                            val focusModifier = Modifier
                                .align(Alignment.BottomEnd)
                                .then(
                                    if (mountPadVisible) Modifier.widthIn(
                                        max = (maxWidth - mountPadWidth - 24.dp).coerceAtLeast(80.dp)
                                    ) else Modifier
                                )
                                .padding(8.dp)
                                .testTag("capture-focus-assist")
                                .onSizeChanged { platform.focus?.onPanelSizeChanged?.invoke(it) }
                            SharedFocusAssistOverlay(
                                bitmap = previewImage,
                                selection = focusSelection,
                                planned = focusPlanned,
                                target = focusTarget,
                                samples = focusSamples,
                                available = focusAvailable,
                                autoExposure = focusAutoExposure,
                                onTargetChange = changeFocusTarget,
                                onApply = applyFocus,
                                onReselect = reselectFocus,
                                onResetScale = resetFocusScale,
                                onDismiss = dismissFocus,
                                onChangeSize = changeFocusSize,
                                modifier = focusModifier
                            )
                        }

                        if (live == null && platform.onOpenFullscreen != null && previewImage != null) {
                            IconButton(
                                onClick = { platform.onOpenFullscreen.invoke(previewImage) },
                                modifier = Modifier
                                    .align(if (mountPadVisible) Alignment.BottomCenter else Alignment.BottomEnd)
                                    .padding(8.dp)
                                    .size(44.dp)
                                    .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                                    .testTag("capture-fullscreen")
                            ) {
                                Icon(
                                    Icons.Default.Fullscreen,
                                    stringResource(Res.string.observatory_capture_fullscreen),
                                    tint = Color.White
                                )
                            }
                        }

                        if (live == null && platform.showPreviewReadout && !overlayVisible && !mountPadVisible) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.55f),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "${ObservatoryExposureFormat.format(camera.exposureUs)} · " +
                                            "${formatDecimal(camera.fps.toDouble(), 1)} fps",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    color = Color.Black.copy(alpha = 0.55f),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = camera.pixelFormat,
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    } else if (live == null && virtualOverlay != null && !virtualInMenu) {
                        SharedVirtualObservationBar(
                            state = virtualOverlay,
                            canControl = state.canControl,
                            actions = actions.capture,
                            captureOverlay = true,
                            expansion = virtualExpansion,
                            refreshState = { actions.capture.virtualObservation() },
                            modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                        )
                    }

                    CameraPreviewTools(
                        connected = connected,
                        showPanel = panelVisible,
                        showOverlayPanel = overlayVisible,
                        focusAssistEnabled = focusEnabled,
                        showCenterMarker = showCenterMarker,
                        lp750Enabled = camera.lp750Enabled,
                        lp750Available = lp750Available,
                        selectedTarget = camera.captureSelection.targetName?.let { captureTargetDisplayName(it) },
                        currentFrameSolveBusy = platform.solveCurrentFrameBusy,
                        onFitToView = {
                            actualPixels = false
                            fitTrigger++
                        },
                        onTogglePanel = { showPanel = !showPanel },
                        onToggleOverlay = {
                            if (focusEnabled) showFocusHistogram = !showFocusHistogram
                            else showOverlayPanel = !showOverlayPanel
                        },
                        onToggleFocusAssist = { live?.dismiss(); toggleFocus() },
                        onToggleCenterMarker = { live?.dismiss(); showCenterMarker = !showCenterMarker },
                        onToggleLp750 = actions.capture::setLp750,
                        onSolveCurrentFrame = solveCurrentFrame,
                        onChooseTarget = chooseTarget,
                        onCfaSettings = {
                            platform.onOpenCfaSettings?.invoke() ?: run { showCfa = true }
                        },
                        onAutofocus = if (state.equipment.focuser.connected && state.canControl) {
                            ({ showAutofocus = true })
                        } else null,
                        portrait = portrait,
                        showSequence = state.capabilities.sequence,
                        onOpenSequence = actions.navigation::openSequence,
                        onOpenSolarScan = actions.navigation::openSolarScan,
                        onOpenSolarReconstruction = onOpenSolarReconstruction,
                        mountConnected = mount.connected,
                        showMountPad = mountPadVisible,
                        onToggleMountPad = { showMountPad = !showMountPad },
                        modifier = Modifier.align(Alignment.TopEnd),
                        onActualPixels = {
                            actualPixels = true
                            actualPixelsTrigger++
                        },
                        actualPixelsAvailable = platform.previewAvailable &&
                            !camera.previewPaused && !focusEnabled,
                        onFindSolarRoi = if (solarAvailable) ({ findSolarRoi() }) else null,
                        findingSolarRoi = findingSolarRoi,
                        onPlanetTracking = if (camera.planet != null) ({ planetDialog = true }) else null,
                        chooseTargetEnabled = targetChooserEnabled,
                        virtualControls = if ((virtualInMenu || live != null) && virtualOverlay != null) ({
                            CaptureVirtualObservationMenu(
                                virtual = virtualOverlay,
                                canControl = state.canControl,
                                actions = actions.capture
                            )
                        }) else null,
                        onStartVirtualObservation = if (virtualStartAvailable) {
                            ({ actions.capture.startVirtualObservation() })
                        } else null,
                        availability = availability,
                        inspecting = live != null
                    )
                }
            },
            quickControls = {
                PortraitCaptureControls(
                    exposureUs = camera.exposureUs,
                    exposureMin = camera.exposureMinUs,
                    exposureMax = camera.exposureMaxUs,
                    gain = camera.gain,
                    capability = camera.gainCapability,
                    gainBusy = camera.gainBusy,
                    manualEnabled = camera.autoExposureMode.equals("OFF", ignoreCase = true),
                    autoStretch = camera.autoStretch,
                    settingsOpen = showSettings,
                    onExposure = actions.capture::setExposure,
                    onGain = actions.capture::setGain,
                    onStretch = actions.capture::setAutoStretch,
                    onSettings = { showSettings = true },
                    recording = state.canControl && recording.active,
                    onStopRecording = actions.capture::stopRecording,
                    longExposureEnabled = camera.longExposureEnabled,
                    onToggleLongExposure = {
                        actions.capture.setLongExposure(!camera.longExposureEnabled)
                    },
                    canControl = state.canControl,
                    longExposureProgress = camera.longExposureProgress,
                    safetyControls = motionStop
                )
            },
            fullControls = {
                if (connected) {
                    CaptureControlPanelHost(
                        portrait = portrait,
                        settingsOpen = showSettings,
                        recording = writable && recording.active,
                        onStopRecording = actions.capture::stopRecording,
                        onClose = {
                            showSettings = false
                            manualRoi = false
                        },
                        safetyControls = motionStop
                    ) {
                        ControlPanel(
                            camera = camera.copy(
                                flipHorizontal = flipH,
                                flipVertical = flipV,
                                rotationDegrees = rotation
                            ),
                            actions = actions.capture,
                            canControl = writable,
                            fillWidth = true,
                            captureSettingsOnly = portrait,
                            activeSection = activeSection,
                            onSectionChange = { activeSection = it },
                            manualRoi = manualRoi,
                            onToggleManualRoi = { manualRoi = !manualRoi },
                            roi = effectiveDraft,
                            appliedRoi = appliedRoi,
                            limits = roiLimits,
                            onRoiChange = { updateDraftRoi(it) },
                            onApplyRoi = { applyDraftRoi() },
                            onFlipH = toggleFlipH,
                            onFlipV = toggleFlipV,
                            onRotation = setRotation,
                            onSwitchCamera = requestConnect,
                            onScanDevices = requestConnect,
                            histogram = if (histogramChart != null) {
                                val chart = histogramChart
                                { HistogramSlot(chart, Modifier, overlay = false) }
                            } else null,
                            tempHistory = platform.tempHistory,
                            coolingChart = if (writable && (portrait || panelVisible)) {
                                platform.coolingChart
                            } else null,
                            roiBudgetControls = platform.roiBudgetControls,
                            cameraPicker = platform.cameraPicker,
                            mountControls = {
                                MountControlScreen(mount = mount, actions = actions.mount)
                            }
                        )
                    }
                }
            },
            landscapeCapture = if (!portrait && connected) recordBar else null
        )
        if (solarAvailable && (findingSolarRoi || solarBlock != null || solarNoChange ||
                solarFailed || hasSolarDraft)
        ) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val text = when {
                            findingSolarRoi -> stringResource(Res.string.capture_solar_roi_analyzing)
                            solarBlock != null -> stringResource(
                                when (solarBlock) {
                                    SolarRoiIssue.BUSY -> Res.string.capture_solar_roi_found_busy
                                    SolarRoiIssue.PAUSED -> Res.string.capture_solar_roi_paused
                                    SolarRoiIssue.NOT_MONO -> Res.string.capture_solar_roi_mono
                                    SolarRoiIssue.AUTO_EXPOSURE -> Res.string.capture_solar_roi_exposure
                                    null -> Res.string.capture_solar_roi_failed
                                }
                            )
                            solarNoChange -> stringResource(Res.string.capture_solar_roi_no_change)
                            solarFailed -> stringResource(Res.string.capture_solar_roi_failed)
                            else -> stringResource(
                                Res.string.capture_solar_roi_ready,
                                effectiveDraft.width,
                                effectiveDraft.height
                            )
                        }
                        Text(
                            text = text,
                            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (!findingSolarRoi) {
                            TextButton(
                                onClick = { dismissSolarRoi() },
                                modifier = Modifier.testTag("solar-roi-dismiss")
                            ) {
                                Text(stringResource(Res.string.close))
                            }
                        }
                    }
                    if (hasSolarDraft && !findingSolarRoi) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                enabled = !camera.roiApplying,
                                onClick = {
                                    activeSection = ControlPanelSection.ROI
                                    manualRoi = true
                                    showPanel = true
                                    if (portrait) showSettings = true
                                }
                            ) {
                                Text(stringResource(Res.string.capture_solar_roi_adjust))
                            }
                            ObservatoryPrimaryButton(
                                enabled = writable && !recording.active && !recording.finalizing &&
                                    !camera.roiApplying && effectiveDraft != appliedRoi,
                                onClick = { applyDraftRoi() }
                            ) {
                                Text(stringResource(Res.string.observatory_capture_roi_apply))
                            }
                        }
                    }
                }
            }
        }
        if (portrait && connected) recordBar()
    }

    if (planetDialog && writable && camera.planet != null) {
        val planet = camera.planet
        PlanetTrackingDialog(
            ui = planet,
            recording = recording.active,
            settingsLocked = recording.active || recording.finalizing,
            mountAvailable = planet.mountAvailable,
            select = { mode, fraction, interval ->
                actions.capture.configurePlanetTracking(mode.name, fraction, interval)
            },
            arm = actions.capture::armPlanetTracking,
            editReadout = if (camera.supportsRoi && !camera.roiApplying) ({
                planetDialog = false
                activeSection = ControlPanelSection.ROI
                manualRoi = true
                showPanel = true
                if (portrait) showSettings = true
            }) else null,
            motionStopButton = {
                if (mountMotionState.showsGlobalStop) {
                    MountStopButton(mountMotionState, actions.mount::stopMountMotion)
                }
            },
            close = { planetDialog = false }
        )
    }

    if (showTargetPicker && targetChooserEnabled) {
        ObservatoryTargetPickerDialog(
            targets = state.targets.catalog,
            selectedId = state.targets.selected?.id,
            onSelect = { target ->
                showTargetPicker = false
                if (targetChooserEnabled) actions.capture.setTargetName(target.name)
            },
            onDismiss = { showTargetPicker = false }
        )
    }

    val platformCfaDialog = platform.cfaDialog
    if (platformCfaDialog != null) {
        platformCfaDialog { showCfa = false }
    } else if (showCfa && writable) {
        CameraCfaDialog(
            selection = camera.cfa,
            rawAvailable = !camera.pixelFormat.startsWith("RGB", ignoreCase = true),
            requiresStackReset = state.stack.active || state.stack.accepted > 0,
            applying = false,
            issue = { null },
            onApply = { mode, reset ->
                if (mode != camera.cfa) actions.capture.setCameraCfa(mode, reset)
                showCfa = false
            },
            onDismiss = { showCfa = false }
        )
    }

    if (showAutofocus) {
        WorkspaceConfirmation(
            onDismissRequest = { showAutofocus = false },
            dismissButton = {},
            title = { Text(stringResource(Res.string.autofocus_title)) },
            text = {
                Column(
                    // The single-surface host already provides vertical scrolling.
                    modifier = if (LocalSingleSurface.current) Modifier else Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SharedAutofocusPanel(state = state, actions = actions)
                }
            },
            confirmButton = {
                TextButton(onClick = { showAutofocus = false }) {
                    Text(stringResource(Res.string.close))
                }
            }
        )
    }

    platform.extras?.invoke()
}

@Composable
private fun HistogramSlot(
    histogram: @Composable (Modifier, Boolean) -> Unit,
    modifier: Modifier,
    overlay: Boolean
) {
    histogram(modifier, overlay)
}

@Composable
fun CaptureWaitingFrame(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            Icons.Default.CameraAlt,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.55f),
            modifier = Modifier.size(36.dp)
        )
        Text(
            stringResource(Res.string.observatory_capture_waiting_frame),
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun CameraConnectionContent(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    requestConnect: () -> Unit,
    platform: CapturePagePlatform,
    modifier: Modifier = Modifier
) {
    val camera = state.camera
    when {
        camera.error != null -> Column(
            modifier = modifier,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Default.ErrorOutline, stringResource(Res.string.error), tint = MaterialTheme.colorScheme.error)
            Text(camera.error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            ObservatoryPrimaryButton(onClick = requestConnect) { Text(stringResource(Res.string.capture_camera_retry)) }
        }
        camera.connecting -> Column(
            modifier = modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(32.dp),
                strokeWidth = 3.dp,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                stringResource(Res.string.capture_camera_searching),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )
        }
        else -> Column(
            modifier = modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                Icons.Default.CameraAlt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(48.dp)
            )
            Text(
                stringResource(Res.string.observatory_camera_disconnected),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                stringResource(Res.string.observatory_camera_disconnected_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
            ObservatoryPrimaryButton(
                onClick = requestConnect,
                enabled = state.canControl,
                modifier = Modifier.height(42.dp)
            ) {
                Icon(Icons.Default.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.observatory_camera_scan))
            }
            if (platform.showInlineCameraCandidates) {
                val main = state.equipment.devices.firstOrNull { it.key == "main_camera" }
                main?.candidates?.forEach { candidate ->
                    ObservatoryActionButton(
                        text = candidate.label,
                        onClick = { actions.equipment.connectDevice("main_camera", candidate) },
                        enabled = state.canControl && !main.busy,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            ObservatorySecondaryButton(
                onClick = actions.navigation::openPlateSolve,
                modifier = Modifier.height(42.dp)
            ) {
                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.observatory_plate_solve_image))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                TextButton(
                    onClick = actions.navigation::openStarMap,
                    modifier = Modifier.testTag("capture-open-sky-guide")
                ) {
                    Text(stringResource(Res.string.observatory_no_usb_camera_go_sky))
                }
                TextButton(
                    onClick = actions.equipment::startSimulatedCamera,
                    enabled = state.canControl
                ) {
                    Text(stringResource(Res.string.observatory_sim_camera_start))
                }
            }
        }
    }
}

internal fun captureSequenceStripVisible(state: ObservatorySessionUi): Boolean =
    state.capabilities.sequence && state.sequence.active

internal fun captureSequenceProgressLabel(sequence: ObservatorySequenceUi): String {
    val planned = sequence.plannedFrames?.takeIf { it > 0 }
    return if (planned != null) "${sequence.framesDone}/$planned" else "${sequence.framesDone}"
}

internal fun captureSequenceDisplayTitle(sequence: ObservatorySequenceUi): String =
    if (sequence.mode.equals("advanced", ignoreCase = true)) {
        sequence.planTitle.ifBlank { sequence.title }
    } else {
        sequence.title.ifBlank { sequence.planTitle }
    }

internal fun captureSequenceCanPause(canControl: Boolean, sequence: ObservatorySequenceUi): Boolean =
    canControl && !sequence.applying && sequence.running

internal fun captureSequenceCanResume(canControl: Boolean, sequence: ObservatorySequenceUi): Boolean =
    canControl && !sequence.applying &&
        sequence.phase.equals("paused", ignoreCase = true) &&
        !sequence.requiresSkip

@Composable
private fun CaptureSequenceStatusStrip(
    sequence: ObservatorySequenceUi,
    exposureCountdownSeconds: Double?,
    canControl: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onOpenSequence: () -> Unit
) {
    val accent = if (sequence.paused) {
        ObservatoryTheme.colors.status.neutral
    } else {
        ObservatoryTheme.colors.status.active
    }
    val statusLabel = stringResource(
        if (sequence.paused) Res.string.seq_paused else Res.string.sequence_running
    )
    val targetLabel = captureSequenceDisplayTitle(sequence)
    val framesLabel = captureSequenceProgressLabel(sequence)
    val canTogglePause = if (sequence.paused) {
        captureSequenceCanResume(canControl, sequence)
    } else {
        captureSequenceCanPause(canControl, sequence)
    }
    val detailText = listOfNotNull(
        targetLabel.takeIf { it.isNotBlank() },
        sequence.message?.takeIf { it.isNotBlank() }
    ).joinToString(" · ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .testTag("capture-sequence-strip")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenSequence)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(accent, CircleShape)
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = accent,
                maxLines = 1
            )
            Text(
                text = framesLabel,
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            if (exposureCountdownSeconds != null) {
                Text(
                    text = stringResource(
                        Res.string.capture_countdown_format,
                        formatDecimal(exposureCountdownSeconds, 1)
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = ObservatoryTheme.colors.readout,
                    maxLines = 1
                )
            }
            if (detailText.isNotBlank()) {
                Text(
                    text = detailText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            ObservatoryIconButton(
                icon = if (sequence.paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                contentDescription = stringResource(
                    if (sequence.paused) Res.string.observatory_resume else Res.string.observatory_pause
                ),
                onClick = if (sequence.paused) onResume else onPause,
                enabled = canTogglePause,
                active = !sequence.paused,
                size = 30.dp,
                modifier = Modifier.testTag("capture-sequence-pause-resume")
            )
            ObservatoryIconButton(
                icon = Icons.Default.ChevronRight,
                contentDescription = stringResource(Res.string.observatory_tool_sequence),
                onClick = onOpenSequence,
                size = 30.dp,
                modifier = Modifier.testTag("capture-sequence-open")
            )
        }
        ObservatoryDivider()
    }
}
