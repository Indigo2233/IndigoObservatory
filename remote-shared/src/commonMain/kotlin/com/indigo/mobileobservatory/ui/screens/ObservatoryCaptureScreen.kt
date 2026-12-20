@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.ui.components.CaptureMountPad
import com.indigo.mobileobservatory.ui.components.CameraOverlayPanel
import com.indigo.mobileobservatory.ui.components.RemoteCaptureImage
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.ui.components.CameraCfaDialog
import com.indigo.mobileobservatory.ui.components.CaptureControlPanelHost
import com.indigo.mobileobservatory.ui.components.ControlPanel
import com.indigo.mobileobservatory.ui.components.ControlPanelSection
import com.indigo.mobileobservatory.ui.components.RoiEditingLimits
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.camera.ObservatoryExposureFormat
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.CameraPreviewTools
import com.indigo.mobileobservatory.ui.components.CameraPreviewToolsAvailability
import com.indigo.mobileobservatory.ui.components.CapturePreviewLayout
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryStatusChip
import com.indigo.mobileobservatory.ui.components.ObservatoryTargetPickerDialog
import com.indigo.mobileobservatory.ui.components.PortraitCaptureControls
import com.indigo.mobileobservatory.ui.components.RecordBar
import com.indigo.mobileobservatory.ui.components.captureTargetDisplayName
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.toMountMotionState
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryCaptureScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    portrait: Boolean = false,
    previewSlot: (@Composable (Modifier, ImageBitmap?) -> Unit)? = null,
    extrasSlot: (@Composable () -> Unit)? = null,
    previewImage: ImageBitmap? = state.preview,
    previewImageSlot: (@Composable () -> ImageBitmap?)? = null,
    charts: @Composable (image: Boolean, device: Boolean) -> Unit = { _, _ -> },
    histogramSlot: (@Composable (Modifier, Boolean) -> Unit)? = null,
    coolingChartSlot: (@Composable () -> Unit)? = null,
    onOpenFullscreen: (ImageBitmap) -> Unit = {}
) {
    var showSettings by remember { mutableStateOf(false) }
    var showPanel by rememberSaveable { mutableStateOf(true) }
    val camera = state.camera
    val recording = camera.recording
    val selectionEditable = state.canControl && camera.connected && !recording.active && !recording.finalizing
    val mount = state.mount
    val motionState = mount.toMountMotionState()

    val writable = state.canControl && camera.connected
    val session = mount.sessionId
    val epoch = mount.controlEpoch
    var activeSection by remember { mutableStateOf(ControlPanelSection.CAPTURE) }
    var showOverlayPanel by rememberSaveable { mutableStateOf(true) }
    val overlayVisible = writable && showOverlayPanel && histogramSlot != null
    val sidePanel = writable && !portrait && showPanel
    charts(
        overlayVisible || (sidePanel && activeSection == ControlPanelSection.IMAGE),
        sidePanel && activeSection == ControlPanelSection.DEVICE && (camera.coolingSupported || camera.sensorTempC != null)
    )
    var showCfa by remember(session, epoch, camera.serialNumber, writable) { mutableStateOf(false) }
    var flipH by remember(session, camera.serialNumber) { mutableStateOf(camera.flipHorizontal) }
    var flipV by remember(session, camera.serialNumber) { mutableStateOf(camera.flipVertical) }
    var rotation by remember(session, camera.serialNumber) { mutableStateOf(camera.rotationDegrees) }
    val limits = with(camera.roi) {
        RoiEditingLimits(
            camera.imagingWidth, camera.imagingHeight, minWidth, minHeight, widthStep, heightStep,
            offsetXStep, offsetYStep
        )
    }
    val applied = with(camera.roi) { Roi(x, y, width, height) }
    var draft by remember(session, epoch, writable, camera.serialNumber, camera.name, camera.binning, applied, limits) {
        mutableStateOf(applied)
    }
    val planet = camera.planet.takeIf { writable }
    var planetDialog by remember(session, epoch, camera.serialNumber, writable) { mutableStateOf(false) }
    if (planetDialog && planet != null) {
        PlanetTrackingDialog(
            ui = planet, recording = recording.active, settingsLocked = recording.active || recording.finalizing,
            mountAvailable = planet.mountAvailable,
            select = { mode, fraction, interval -> actions.capture.configurePlanetTracking(mode.name, fraction, interval) },
            arm = actions.capture::armPlanetTracking,
            editReadout = if (camera.supportsRoi && !camera.roiApplying) ({
                planetDialog = false
                activeSection = ControlPanelSection.ROI
                showPanel = true
                showSettings = portrait
            }) else null,
            motionStopButton = {
                MountMotionStopBanner(state = motionState, onStop = actions.mount::stopMountMotion,
                    detail = mount.motionLabel.takeIf { it.isNotBlank() })
            },
            close = { planetDialog = false }
        )
    }
    if (showCfa && writable) {
        CameraCfaDialog(
            selection = camera.cfa,
            rawAvailable = !camera.pixelFormat.startsWith("RGB"),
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
    var showTargetPicker by remember(session, epoch, selectionEditable) { mutableStateOf(false) }
    if (showTargetPicker && selectionEditable) {
        ObservatoryTargetPickerDialog(
            targets = state.targets.catalog,
            selectedId = state.targets.selected?.id,
            onSelect = { target ->
                actions.capture.setTargetName(target.name)
                showTargetPicker = false
            },
            onDismiss = { showTargetPicker = false }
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
            onFrameType = { actions.capture.setCalibrationType(it) },
            onChooseTarget = { showTargetPicker = true },
            onStartRecord = actions.capture::startRecording,
            onStopRecord = actions.capture::stopRecording,
            onCapture = actions.capture::capture,
            onSelectCaptureFormat = actions.capture::setCaptureFormat,
            onSelectRecordFormat = actions.capture::setRecordFormat,
            onSelectRecordLimit = actions.capture::setRecordLimit,
            portrait = portrait,
            panelExpanded = showPanel,
            canControl = writable,
            onOpenLibrary = actions.capture::openMedia,
            isFinalizing = recording.finalizing,
            liveFrameCount = state.stack.accepted.takeIf { state.stack.active || state.stack.paused },
            liveExposureSeconds = state.stack.exposureSeconds.takeIf { it > 0.0 },
            limitPaused = state.stack.paused &&
                state.stack.reason?.contains("limit", ignoreCase = true) == true,
            onContinueWithoutLimit = actions.capture::continueAfterRecordLimit,
            modifier = Modifier.testTag("capture-record-bar")
        )
    }

    Column(modifier.fillMaxSize()) {
        if (camera.simulated && portrait) {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(Res.string.observatory_sim_camera_badge),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium
                    )
                    TextButton(enabled = writable, onClick = actions.equipment::stopSimulatedCamera) {
                        Text(stringResource(Res.string.observatory_sim_camera_stop))
                    }
                }
            }
        }
        CapturePreviewLayout(
            portrait = portrait,
            showControls = camera.connected && showPanel,
            previewAspectRatio = if (camera.connected && camera.roi.width > 0 && camera.roi.height > 0) {
                camera.roi.width.toFloat() / camera.roi.height
            } else {
                null
            },
            modifier = Modifier.weight(1f),
            preview = {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    val image = if (previewImageSlot != null) previewImageSlot() else previewImage
                    if (previewSlot != null) {
                        previewSlot(Modifier.fillMaxSize(), image)
                    } else {
                        CapturePreview(
                            state = state,
                            actions = actions,
                            bitmap = image,
                            modifier = Modifier.fillMaxSize(),
                            onOpenFullscreen = onOpenFullscreen,
                            portrait = portrait,
                            showPanel = showPanel,
                            onTogglePanel = { showPanel = !showPanel },
                            onChooseTarget = { showTargetPicker = true },
                            onOpenSettings = { showCfa = true },
                            onPlanetTracking = if (planet != null) ({ planetDialog = true }) else null,
                            flipH = flipH,
                            flipV = flipV,
                            rotation = rotation,
                            selectionEditable = selectionEditable,
                            roi = draft,
                            overlayVisible = overlayVisible,
                            onToggleOverlay = { showOverlayPanel = !showOverlayPanel },
                            histogramSlot = histogramSlot,
                            onOpenSequence = actions.navigation::openSequence,
                            onOpenSolarScan = actions.navigation::openSolarScan
                        )
                    }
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
                    manualEnabled = camera.autoExposureMode.equals("OFF", true),
                    canControl = writable,
                    autoStretch = camera.autoStretch,
                    settingsOpen = showSettings,
                    onExposure = actions.capture::setExposure,
                    onGain = actions.capture::setGain,
                    onStretch = actions.capture::setAutoStretch,
                    onSettings = { showSettings = true },
                    recording = writable && recording.active,
                    onStopRecording = actions.capture::stopRecording,
                    longExposureEnabled = camera.longExposureEnabled,
                    onToggleLongExposure = { actions.capture.setLongExposure(!camera.longExposureEnabled) },
                    safetyControls = {
                        if (state.canControl) MountMotionStopBanner(
                            state = motionState,
                            onStop = actions.mount::stopMountMotion,
                            detail = mount.motionLabel.takeIf { it.isNotBlank() }
                        )
                    }
                )
            },
            fullControls = {
                if (camera.connected) CaptureControlPanelHost(
                    portrait, showSettings, writable && recording.active, actions.capture::stopRecording,
                    onClose = { showSettings = false },
                    safetyControls = {
                        if (state.canControl) MountMotionStopBanner(
                            state = motionState,
                            onStop = actions.mount::stopMountMotion,
                            detail = mount.motionLabel.takeIf { it.isNotBlank() }
                        )
                    }
                ) {
                    key(session, epoch, writable, camera.serialNumber, camera.name) {
                        ControlPanel(
                            camera = camera.copy(flipHorizontal = flipH, flipVertical = flipV, rotationDegrees = rotation),
                            actions = actions.capture,
                            canControl = writable,
                            fillWidth = true,
                            captureSettingsOnly = portrait,
                            activeSection = activeSection,
                            onSectionChange = { activeSection = it },
                            roi = draft,
                            appliedRoi = applied,
                            limits = limits,
                            onRoiChange = { draft = it },
                            onApplyRoi = {
                                actions.capture.setRoi(camera.roi.copy(
                                    x = draft.x, y = draft.y, width = draft.width, height = draft.height
                                ))
                            },
                            onFlipH = { flipH = !flipH },
                            onFlipV = { flipV = !flipV },
                            onRotation = { rotation = it },
                            onSwitchCamera = actions.equipment::scanEquipment,
                            onScanDevices = actions.equipment::scanEquipment,
                            histogram = { if (sidePanel) histogramSlot?.invoke(Modifier, false) },
                            coolingChart = if (writable && (portrait || showPanel)) coolingChartSlot else null,
                            cameraPicker = {
                                CameraCandidates(state, actions)
                                ObservatoryActionButton(
                                    text = stringResource(Res.string.observatory_disconnect),
                                    onClick = { actions.equipment.disconnectDevice("main_camera") },
                                    enabled = writable,
                                    tone = ObservatoryButtonTone.DANGER,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            },
                            mountControls = { MountControlScreen(mount = mount, actions = actions.mount) }
                        )
                    }
                }
            },
            landscapeCapture = if (!portrait && camera.connected) recordBar else null
        )
        if (portrait && camera.connected) recordBar()
        extrasSlot?.invoke()
    }
}

@Composable
private fun CapturePreview(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    bitmap: ImageBitmap?,
    modifier: Modifier,
    onOpenFullscreen: (ImageBitmap) -> Unit,
    portrait: Boolean,
    showPanel: Boolean,
    onTogglePanel: () -> Unit,
    onChooseTarget: () -> Unit,
    onOpenSettings: () -> Unit,
    onPlanetTracking: (() -> Unit)?,
    flipH: Boolean,
    flipV: Boolean,
    rotation: Int,
    selectionEditable: Boolean,
    roi: Roi,
    overlayVisible: Boolean,
    onToggleOverlay: () -> Unit,
    histogramSlot: (@Composable (Modifier, Boolean) -> Unit)?,
    onOpenSequence: () -> Unit,
    onOpenSolarScan: () -> Unit
) {
    val camera = state.camera
    val mount = state.mount
    val padAvailable = state.canControl && mount.connected && mount.canManualMove
    var showMountPad by remember(mount.sessionId, mount.controlEpoch, mount.connected) { mutableStateOf(true) }
    val padVisible = padAvailable && showMountPad
    var viewportReset by remember { mutableStateOf(0) }
    var actualPixels by remember { mutableStateOf(false) }
    var showCenterMarker by rememberSaveable { mutableStateOf(false) }
    val selectedTargetLabel = camera.captureSelection.targetName?.let { captureTargetDisplayName(it) }
    val lp750Available = camera.pixelFormat.contains("BAYER", true) ||
        camera.pixelFormat.contains("RGGB", true) || camera.pixelFormat.contains("BGGR", true) ||
        camera.pixelFormat.contains("GRBG", true) || camera.pixelFormat.contains("GBRG", true)
    val availability = remember(
        state.capabilities.plateSolve, state.capabilities.solarScan, lp750Available, state.canControl, padAvailable, histogramSlot != null, onPlanetTracking != null
    ) {
        CameraPreviewToolsAvailability(
            overlay = state.canControl && histogramSlot != null,
            focusAssist = false,
            centerMarker = true,
            plateSolve = state.canControl && state.capabilities.plateSolve,
            lp750 = lp750Available && state.canControl,
            planetTracking = onPlanetTracking != null,
            cfa = state.canControl,
            solar = state.capabilities.solarScan,
            mountPad = padAvailable
        )
    }
    BoxWithConstraints(modifier = modifier.background(Color.Black)) {
        val shortMountPreview = padVisible && maxHeight < 208.dp
        if (!camera.connected) {
            CaptureDisconnectedContent(
                state = state,
                actions = actions,
                modifier = Modifier.align(Alignment.Center).padding(16.dp)
            )
        } else if (bitmap != null) {
            val applied = with(camera.roi) { Roi(x, y, width, height) }
            RemoteCaptureImage(
                image = bitmap,
                planet = camera.planet,
                flipH = flipH,
                flipV = flipV,
                rotation = rotation,
                actualPixels = actualPixels,
                reset = viewportReset,
                showCenterMarker = showCenterMarker,
                roi = roi,
                source = applied,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center),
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

        if (camera.connected) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = { actions.capture.setPreviewPaused(!camera.previewPaused) },
                    enabled = state.canControl,
                    color = Color.Black.copy(alpha = 0.55f),
                    shape = CircleShape,
                    modifier = Modifier.size(44.dp).testTag("capture-preview-pause")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (camera.previewPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = stringResource(
                                if (camera.previewPaused) Res.string.observatory_capture_preview_resume
                                else Res.string.observatory_capture_preview_pause
                            ),
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                if (camera.planet != null && onPlanetTracking != null) {
                    PlanetTrackingBadge(camera.planet, camera.recording.active, onPlanetTracking)
                }
                if (camera.previewPaused) {
                    ObservatoryStatusChip(
                        text = stringResource(Res.string.observatory_capture_preview_paused),
                        tone = ObservatoryButtonTone.WARNING
                    )
                }
                if (camera.recording.finalizing) {
                    ObservatoryStatusChip(
                        text = stringResource(Res.string.observatory_capture_status_finalizing),
                        tone = ObservatoryButtonTone.WARNING
                    )
                } else if (camera.recording.active) {
                    ObservatoryStatusChip(
                        text = "${stringResource(Res.string.observatory_capture_status_recording)} ${camera.recording.frameCount}",
                        tone = ObservatoryButtonTone.DANGER
                    )
                }
            }

            if (overlayVisible && histogramSlot != null) {
                CameraOverlayPanel(
                    histogram = { histogramSlot(it, true) },
                    roi = roi,
                    sensorWidth = camera.imagingWidth,
                    sensorHeight = camera.imagingHeight,
                    modifier = Modifier.align(if (shortMountPreview) Alignment.BottomEnd else Alignment.BottomStart).padding(8.dp),
                    compact = maxHeight < 260.dp || maxHeight < 340.dp && LocalDensity.current.fontScale >= 1.3f
                )
            }
            if (padVisible) key(mount.sessionId, mount.controlEpoch) {
                CaptureMountPad(
                    rate = MountSlewRate.fromStoredName(mount.slewRate),
                    enabled = mount.canHoldManualMove,
                    canStart = mount.canStartManualMove,
                    onMoveStart = { actions.mount.startManualMove(it.name) },
                    onMoveStop = { actions.mount.stopManualMove(it.name) },
                    onRateChange = if (mount.canSetSlewRate) ({ actions.mount.setSlewRate(it.name) }) else null,
                    modifier = Modifier.align(if (shortMountPreview) Alignment.BottomStart else Alignment.BottomEnd).padding(8.dp)
                )
            }
            CameraPreviewTools(
                connected = true,
                showPanel = showPanel,
                showOverlayPanel = overlayVisible,
                focusAssistEnabled = false,
                showCenterMarker = showCenterMarker,
                lp750Enabled = camera.lp750Enabled,
                lp750Available = lp750Available,
                selectedTarget = selectedTargetLabel,
                currentFrameSolveBusy = false,
                onFitToView = { actualPixels = false; viewportReset++ },
                onTogglePanel = onTogglePanel,
                onToggleOverlay = onToggleOverlay,
                onToggleFocusAssist = {},
                onToggleCenterMarker = { showCenterMarker = !showCenterMarker },
                onToggleLp750 = actions.capture::setLp750,
                onSolveCurrentFrame = { actions.tasks.captureAndSolveCurrentFrame() },
                onChooseTarget = onChooseTarget,
                onCfaSettings = onOpenSettings,
                portrait = portrait,
                showSequence = state.capabilities.sequence,
                onOpenSequence = onOpenSequence,
                onOpenSolarScan = onOpenSolarScan,
                onOpenSolarReconstruction = onOpenSolarScan,
                mountConnected = mount.connected,
                showMountPad = padVisible,
                onToggleMountPad = { showMountPad = !showMountPad },
                modifier = Modifier.align(Alignment.TopEnd),
                onActualPixels = { actualPixels = true; viewportReset++ },
                actualPixelsAvailable = bitmap != null,
                onFindSolarRoi = null,
                findingSolarRoi = false,
                onPlanetTracking = onPlanetTracking,
                chooseTargetEnabled = selectionEditable,
                virtualControls = null,
                availability = availability
            )

            if (bitmap != null) {
                IconButton(
                    onClick = { onOpenFullscreen(bitmap) },
                    modifier = Modifier
                        .align(if (padVisible) Alignment.BottomCenter else Alignment.BottomEnd)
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

            if (!overlayVisible && !padVisible) Row(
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
                        text = "${ObservatoryExposureFormat.format(camera.exposureUs)} · ${formatDecimal(camera.fps.toDouble(), 1)} fps",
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
    }
}
@Composable
private fun CaptureDisconnectedContent(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier
) {
    Column(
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
        Button(
            onClick = actions.equipment::scanEquipment,
            enabled = state.canControl,
            modifier = Modifier.height(48.dp)
        ) {
            Icon(Icons.Default.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.observatory_camera_scan))
        }
        CameraCandidates(state, actions)
        OutlinedButton(
            onClick = actions.navigation::openPlateSolve,
            modifier = Modifier.height(48.dp)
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

@Composable
private fun CameraCandidates(state: ObservatorySessionUi, actions: ObservatoryActions) {
    val camera = state.equipment.devices.firstOrNull { it.key == "main_camera" } ?: return
    camera.candidates.forEach { candidate ->
        ObservatoryActionButton(
            text = candidate.label,
            onClick = { actions.equipment.connectDevice("main_camera", candidate) },
            enabled = state.canControl && !camera.busy,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
