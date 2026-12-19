@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.camera.ObservatoryExposureFormat
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.stacking.CalibrationType
import com.indigo.mobileobservatory.ui.components.CameraPreviewTools
import com.indigo.mobileobservatory.ui.components.CameraPreviewToolsAvailability
import com.indigo.mobileobservatory.ui.components.CapturePreviewLayout
import com.indigo.mobileobservatory.ui.components.ExposureSlider
import com.indigo.mobileobservatory.ui.components.GainControl
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryChoiceRow
import com.indigo.mobileobservatory.ui.components.ObservatoryDivider
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryNumberField
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatorySectionHeader
import com.indigo.mobileobservatory.ui.components.ObservatoryStatusChip
import com.indigo.mobileobservatory.ui.components.ObservatoryTargetPickerDialog
import com.indigo.mobileobservatory.ui.components.ObservatoryToggleRow
import com.indigo.mobileobservatory.ui.components.PortraitCaptureControls
import com.indigo.mobileobservatory.ui.components.RecordBar
import com.indigo.mobileobservatory.ui.components.RecordLimit
import com.indigo.mobileobservatory.ui.components.captureTargetDisplayName
import com.indigo.mobileobservatory.ui.components.formatDec
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.components.formatRa
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRoiUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.toMountMotionState
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
fun ObservatoryCaptureScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    portrait: Boolean = false,
    previewSlot: (@Composable (Modifier, ImageBitmap?) -> Unit)? = null,
    extrasSlot: (@Composable () -> Unit)? = null,
    previewImage: ImageBitmap? = state.preview,
    onOpenFullscreen: (ImageBitmap) -> Unit = {}
) {
    var showSettings by remember { mutableStateOf(false) }
    var showTargetPicker by remember { mutableStateOf(false) }
    var showPanel by rememberSaveable { mutableStateOf(true) }
    val camera = state.camera
    val recording = camera.recording
    val selectionEditable = state.canControl && camera.connected && !recording.active && !recording.finalizing
    val mount = state.mount
    val motionState = remember(mount.motion, mount.moving, mount.motionLabel, mount.precisionGotoActive) {
        mount.toMountMotionState()
    }

    if (portrait && showSettings) {
        ObservatoryCaptureSettingsSheet(
            state = state,
            actions = actions,
            onDismiss = { showSettings = false }
        )
    }
    if (showTargetPicker) {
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
            panelExpanded = true,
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
                    TextButton(onClick = actions.equipment::stopSimulatedCamera) {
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
                    if (previewSlot != null) {
                        previewSlot(Modifier.fillMaxSize(), previewImage)
                    } else {
                        CapturePreview(
                            state = state,
                            actions = actions,
                            bitmap = previewImage,
                            modifier = Modifier.fillMaxSize(),
                            onOpenFullscreen = onOpenFullscreen,
                            portrait = portrait,
                            showPanel = showPanel,
                            onTogglePanel = { showPanel = !showPanel },
                            onChooseTarget = { showTargetPicker = true },
                            onOpenSettings = { showSettings = true },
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
                    manualEnabled = state.canControl && camera.autoExposureMode.equals("OFF", true),
                    autoStretch = camera.autoStretch,
                    settingsOpen = showSettings,
                    onExposure = actions.capture::setExposure,
                    onGain = actions.capture::setGain,
                    onStretch = actions.capture::setAutoStretch,
                    onSettings = { showSettings = true },
                    recording = recording.active,
                    onStopRecording = actions.capture::stopRecording,
                    longExposureEnabled = camera.longExposureEnabled,
                    onToggleLongExposure = { actions.capture.setLongExposure(!camera.longExposureEnabled) },
                    safetyControls = {
                        MountMotionStopBanner(
                            state = motionState,
                            onStop = actions.mount::stopMountMotion,
                            detail = mount.motionLabel.takeIf { it.isNotBlank() }
                        )
                    }
                )
            },
            fullControls = {
                Surface(
                    Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    tonalElevation = 1.dp
                ) {
                    CaptureSettingsContent(
                        state = state,
                        actions = actions,
                        onDismiss = { showSettings = false },
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp)
                            .padding(top = 8.dp, bottom = 12.dp)
                    )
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
    onOpenSequence: () -> Unit,
    onOpenSolarScan: () -> Unit
) {
    val camera = state.camera
    var actualPixels by rememberSaveable { mutableStateOf(false) }
    var showOverlayPanel by rememberSaveable { mutableStateOf(true) }
    var showCenterMarker by rememberSaveable { mutableStateOf(false) }
    val selectedTargetLabel = camera.captureSelection.targetName?.let { captureTargetDisplayName(it) }
    val lp750Available = camera.pixelFormat.contains("BAYER", true) ||
        camera.pixelFormat.contains("RGGB", true) || camera.pixelFormat.contains("BGGR", true) ||
        camera.pixelFormat.contains("GRBG", true) || camera.pixelFormat.contains("GBRG", true)
    val availability = remember(
        state.capabilities.plateSolve, state.capabilities.solarScan, lp750Available
    ) {
        CameraPreviewToolsAvailability(
            overlay = false,
            focusAssist = false,
            centerMarker = true,
            plateSolve = state.capabilities.plateSolve,
            lp750 = lp750Available,
            planetTracking = false,
            cfa = true,
            solar = state.capabilities.solarScan,
            mountPad = false
        )
    }
    Box(modifier = modifier.background(Color.Black)) {
        if (!camera.connected) {
            CaptureDisconnectedContent(
                state = state,
                actions = actions,
                modifier = Modifier.align(Alignment.Center).padding(16.dp)
            )
        } else if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(Res.string.observatory_capture_preview),
                contentScale = if (actualPixels) ContentScale.None else ContentScale.Fit,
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

            if (showCenterMarker && bitmap != null) {
                Icon(
                    Icons.Default.FilterCenterFocus,
                    contentDescription = stringResource(Res.string.image_center_marker),
                    tint = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(48.dp)
                        .testTag("capture-center-marker")
                )
            }

            CameraPreviewTools(
                connected = true,
                showPanel = showPanel,
                showOverlayPanel = showOverlayPanel,
                focusAssistEnabled = false,
                showCenterMarker = showCenterMarker,
                lp750Enabled = camera.lp750Enabled,
                lp750Available = lp750Available,
                selectedTarget = selectedTargetLabel,
                currentFrameSolveBusy = false,
                onFitToView = { actualPixels = false },
                onTogglePanel = onTogglePanel,
                onToggleOverlay = { showOverlayPanel = !showOverlayPanel },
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
                mountConnected = false,
                showMountPad = false,
                onToggleMountPad = {},
                modifier = Modifier.align(Alignment.TopEnd),
                onActualPixels = { actualPixels = !actualPixels },
                actualPixelsAvailable = bitmap != null,
                onFindSolarRoi = null,
                findingSolarRoi = false,
                onPlanetTracking = null,
                chooseTargetEnabled = state.canControl,
                virtualControls = null,
                availability = availability
            )

            if (bitmap != null) {
                IconButton(
                    onClick = { onOpenFullscreen(bitmap) },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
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
private fun ObservatoryCaptureSettingsSheet(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        ObservatoryPopupBackHandler(enabled = true, onBack = onDismiss)
        CaptureSettingsContent(
            state = state,
            actions = actions,
            onDismiss = onDismiss,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 12.dp)
                .verticalScroll(rememberScrollState())
        )
    }
}

@Composable
private fun CaptureSettingsContent(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val camera = state.camera
    val canControl = state.canControl
    val mainDevice = state.equipment.devices.firstOrNull { it.key == "main_camera" }
    val fallbackCapability = remember(camera.gain, camera.gainCapability) {
        camera.gainCapability ?: GainCapability(
            label = "Gain",
            min = 0f,
            max = maxOf(100f, camera.gain.coerceAtLeast(0f)),
            step = 1f,
            defaultValue = camera.gain,
            decimalPlaces = 1,
            writable = false
        )
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(Res.string.observatory_capture_settings),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f)
            )
        }
        if (!canControl) {
            ObservatoryNotice(
                title = stringResource(Res.string.observatory_capture_settings),
                body = state.control.reason ?: stringResource(Res.string.observatory_read_only),
                tone = NoticeTone.WARNING
            )
        }
        CameraConnectionSection(
            state = state,
            actions = actions,
            mainDevice = mainDevice,
            onDismiss = onDismiss
        )
        ObservatoryCard(title = stringResource(Res.string.observatory_capture_settings)) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_capture_exposure))
            ExposureSlider(
                exposureUs = camera.exposureUs,
                minUs = camera.exposureMinUs,
                maxUs = camera.exposureMaxUs,
                longExposure = camera.longExposureEnabled,
                enabled = canControl && camera.connected && camera.autoExposureMode.equals("OFF", true),
                onExposureChange = actions.capture::setExposure,
                modifier = Modifier.fillMaxWidth()
            )
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_capture_long_exposure),
                checked = camera.longExposureEnabled,
                onCheckedChange = actions.capture::setLongExposure,
                enabled = canControl && camera.connected && camera.autoExposureMode.equals("OFF", true)
            )
            ObservatorySectionHeader(stringResource(Res.string.observatory_capture_gain))
            GainControl(
                capability = fallbackCapability,
                gain = camera.gain,
                onGainChange = actions.capture::setGain,
                enabled = canControl && camera.connected && camera.autoExposureMode.equals("OFF", true),
                writeInProgress = camera.gainBusy,
                modifier = Modifier.fillMaxWidth()
            )
            if (camera.offset != null) {
                OffsetControl(camera, canControl, actions)
            }
            ObservatorySectionHeader(stringResource(Res.string.observatory_capture_auto_exposure))
            ObservatoryChoiceRow(
                options = listOf(
                    "OFF" to stringResource(Res.string.observatory_capture_mode_off),
                    "CONTINUOUS" to stringResource(Res.string.observatory_capture_mode_continuous),
                    "SINGLE_SHOT" to stringResource(Res.string.observatory_capture_mode_once)
                ),
                selected = camera.autoExposureMode,
                onSelect = actions.capture::setAutoExposureMode,
                enabled = canControl && camera.connected
            )
            ObservatorySectionHeader(stringResource(Res.string.observatory_capture_white_balance))
            ObservatoryChoiceRow(
                options = listOf(
                    "OFF" to stringResource(Res.string.observatory_capture_mode_off),
                    "ONCE" to stringResource(Res.string.observatory_capture_mode_once),
                    "CONTINUOUS" to stringResource(Res.string.observatory_capture_mode_continuous)
                ),
                selected = camera.awbMode,
                onSelect = actions.capture::setAwbMode,
                enabled = canControl && camera.connected
            )
            ObservatorySectionHeader(stringResource(Res.string.observatory_capture_cfa))
            ObservatoryChoiceRow(
                options = listOf("AUTO", "RGGB", "GRBG", "GBRG", "BGGR").map { it to it },
                selected = camera.cfa,
                onSelect = { actions.capture.setCameraCfa(it, false) },
                enabled = canControl && camera.connected
            )
        }
        ObservatoryCard(title = stringResource(Res.string.observatory_capture_settings)) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_capture_binning))
            ObservatoryChoiceRow(
                options = listOf("1", "2", "3", "4").map { "$it×$it" to "$it×$it" },
                selected = camera.binning.toString(),
                onSelect = { actions.capture.setBinning(it.toIntOrNull() ?: 1) },
                enabled = canControl && camera.connected
            )
            if (camera.supportedPixelFormats.isNotEmpty()) {
                ObservatorySectionHeader(stringResource(Res.string.observatory_capture_pixel_format))
                FlowChoiceRow(
                    values = camera.supportedPixelFormats,
                    selected = camera.pixelFormat,
                    enabled = canControl && camera.connected,
                    onSelect = actions.capture::setPixelFormat
                )
            }
            if (camera.supportedReadoutModes.isNotEmpty()) {
                ObservatorySectionHeader(stringResource(Res.string.observatory_capture_readout_mode))
                FlowChoiceRow(
                    values = camera.supportedReadoutModes,
                    selected = camera.readoutMode,
                    enabled = canControl && camera.connected,
                    onSelect = actions.capture::setReadoutMode
                )
            }
            UsbBandwidthControl(camera, canControl, actions)
        }
        if (camera.supportsRoi && camera.roi.width > 0 && camera.roi.height > 0) {
            CaptureRoiSection(camera, canControl, actions)
        }
        CoolingSection(camera, canControl, actions)
        CameraPreviewOptionsSection(camera, canControl, actions)
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_close),
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth().testTag("capture-settings-close-bottom")
        )
    }
}

@Composable
private fun CameraConnectionSection(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    mainDevice: com.indigo.mobileobservatory.ui.model.ObservatoryEquipmentDevice?,
    onDismiss: () -> Unit
) {
    val camera = state.camera
    ObservatoryCard(
        title = stringResource(Res.string.observatory_camera),
        subtitle = camera.name ?: if (camera.connected) camera.state else null
    ) {
        if (camera.connected) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_capture_status_idle),
                "${camera.state} · ${formatDecimal(camera.fps.toDouble(), 1)} fps"
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_camera_scan),
                    onClick = actions.equipment::scanEquipment,
                    enabled = state.canControl,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_close),
                    onClick = onDismiss,
                    modifier = Modifier.width(88.dp).testTag("capture-settings-close")
                )
            }
            val candidates = mainDevice?.candidates.orEmpty()
            candidates.take(6).forEach { candidate ->
                ObservatoryActionButton(
                    text = candidate.label,
                    onClick = { actions.equipment.connectDevice("main_camera", candidate) },
                    enabled = state.canControl,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_disconnect),
                onClick = { actions.equipment.disconnectDevice("main_camera") },
                enabled = state.canControl,
                tone = ObservatoryButtonTone.DANGER,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Text(
                stringResource(Res.string.observatory_camera_disconnected_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_camera_scan),
                    onClick = actions.equipment::scanEquipment,
                    enabled = state.canControl,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_close),
                    onClick = onDismiss,
                    modifier = Modifier.width(88.dp).testTag("capture-settings-close")
                )
            }
            val candidates = mainDevice?.candidates.orEmpty()
            if (candidates.isEmpty()) {
                Text(
                    stringResource(Res.string.observatory_capture_scan_none),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                candidates.forEach { candidate ->
                    ObservatoryActionButton(
                        text = candidate.label,
                        onClick = { actions.equipment.connectDevice("main_camera", candidate) },
                        enabled = state.canControl,
                        tone = ObservatoryButtonTone.PRIMARY,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun OffsetControl(
    camera: ObservatoryCameraUi,
    canControl: Boolean,
    actions: ObservatoryActions
) {
    var text by remember(camera.offset) {
        mutableStateOf(camera.offset?.let { formatDecimal(it.toDouble(), 1) }.orEmpty())
    }
    val parsed = text.toDoubleOrNull()?.toFloat()?.takeIf { it.isFinite() }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ObservatoryNumberField(
            label = camera.offsetLabel.ifBlank { "Offset" },
            value = text,
            onValueChange = { text = it },
            enabled = canControl && camera.connected,
            modifier = Modifier.weight(1f)
        )
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_capture_offset_apply),
            onClick = { parsed?.let { actions.capture.setOffset(it) } },
            enabled = canControl && camera.connected && parsed != null,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun UsbBandwidthControl(
    camera: ObservatoryCameraUi,
    canControl: Boolean,
    actions: ObservatoryActions
) {
    var text by remember(camera.usbBandwidth) {
        mutableStateOf(camera.usbBandwidth?.toString().orEmpty())
    }
    val value = text.toIntOrNull()?.takeIf { candidate ->
        val range = camera.usbBandwidthRange
        if (range != null) candidate in range else candidate in 0..10_000
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ObservatoryNumberField(
            label = stringResource(Res.string.observatory_capture_usb_bandwidth),
            value = text,
            onValueChange = { text = it },
            enabled = canControl && camera.connected,
            modifier = Modifier.weight(1f)
        )
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_apply),
            onClick = { value?.let(actions.capture::setUsbBandwidth) },
            enabled = canControl && camera.connected && value != null,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun FlowChoiceRow(
    values: List<String>,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    androidx.compose.foundation.layout.FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        values.forEach { value ->
            val active = value == selected
            Surface(
                selected = active,
                onClick = { onSelect(value) },
                enabled = enabled,
                color = if (active) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = value,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun CaptureRoiSection(
    camera: ObservatoryCameraUi,
    canControl: Boolean,
    actions: ObservatoryActions
) {
    var xText by remember(camera.roi.x) { mutableStateOf(camera.roi.x.toString()) }
    var yText by remember(camera.roi.y) { mutableStateOf(camera.roi.y.toString()) }
    var widthText by remember(camera.roi.width) { mutableStateOf(camera.roi.width.toString()) }
    var heightText by remember(camera.roi.height) { mutableStateOf(camera.roi.height.toString()) }
    fun roiOrNull(): ObservatoryRoiUi? {
        val x = xText.toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val y = yText.toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val width = widthText.toIntOrNull()?.takeIf { it >= (camera.roi.minWidth.coerceAtLeast(1)) } ?: return null
        val height = heightText.toIntOrNull()?.takeIf { it >= (camera.roi.minHeight.coerceAtLeast(1)) } ?: return null
        if (camera.imagingWidth > 0 && x + width > camera.imagingWidth) return null
        if (camera.imagingHeight > 0 && y + height > camera.imagingHeight) return null
        return camera.roi.copy(x = x, y = y, width = width, height = height)
    }
    ObservatoryCard(title = stringResource(Res.string.observatory_capture_roi)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_capture_roi_x),
                value = xText,
                onValueChange = { xText = it.filter(Char::isDigit) },
                enabled = canControl && camera.connected,
                modifier = Modifier.weight(1f)
            )
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_capture_roi_y),
                value = yText,
                onValueChange = { yText = it.filter(Char::isDigit) },
                enabled = canControl && camera.connected,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_capture_roi_width),
                value = widthText,
                onValueChange = { widthText = it.filter(Char::isDigit) },
                enabled = canControl && camera.connected,
                modifier = Modifier.weight(1f)
            )
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_capture_roi_height),
                value = heightText,
                onValueChange = { heightText = it.filter(Char::isDigit) },
                enabled = canControl && camera.connected,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_capture_roi_apply),
                onClick = { roiOrNull()?.let(actions.capture::setRoi) },
                enabled = canControl && camera.connected && roiOrNull() != null,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_capture_roi_reset),
                onClick = actions.capture::resetRoi,
                enabled = canControl && camera.connected,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun CoolingSection(
    camera: ObservatoryCameraUi,
    canControl: Boolean,
    actions: ObservatoryActions
) {
    var targetText by remember(camera.targetTempTenths) {
        mutableStateOf(formatDecimal(camera.targetTempTenths / 10.0, 1))
    }
    var coolDownMinutesText by remember { mutableStateOf("10") }
    var warmUpMinutesText by remember { mutableStateOf("10") }
    val targetTenths = targetText.toDoubleOrNull()?.let { (it * 10.0).roundToInt() }
    val coolDownMinutes = coolDownMinutesText.toIntOrNull()?.takeIf { it in 1..600 }
    val warmUpMinutes = warmUpMinutesText.toIntOrNull()?.takeIf { it in 1..600 }
    ObservatoryCard(
        title = stringResource(Res.string.observatory_capture_cooling),
        subtitle = camera.sensorTempC?.let { "${formatDecimal(it, 1)} °C" }
    ) {
        if (!camera.coolingSupported) {
            Text(
                stringResource(Res.string.observatory_capture_cooling_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@ObservatoryCard
        }
        ObservatoryToggleRow(
            label = stringResource(Res.string.observatory_capture_cooling_on),
            checked = camera.coolerOn,
            onCheckedChange = actions.capture::setCooler,
            enabled = canControl && camera.connected
        )
        ObservatoryItemLine(
            stringResource(Res.string.observatory_capture_sensor_temp),
            camera.sensorTempC?.let { "${formatDecimal(it, 1)} °C" } ?: "--"
        )
        ObservatoryItemLine(
            stringResource(Res.string.observatory_capture_cooling_power),
            "${formatDecimal(camera.coolingPowerPct, 0)}%"
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_capture_target_temp),
                value = targetText,
                onValueChange = { targetText = it },
                enabled = canControl && camera.connected,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_capture_apply_cooling),
                onClick = { targetTenths?.let(actions.capture::setTargetTemperature) },
                enabled = canControl && camera.connected && targetTenths != null,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_capture_cool_down),
                value = coolDownMinutesText,
                onValueChange = { coolDownMinutesText = it.filter(Char::isDigit) },
                enabled = canControl && camera.connected,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_capture_start_cool_down),
                onClick = {
                    if (targetTenths != null && coolDownMinutes != null) {
                        actions.capture.startCoolDown(targetTenths, coolDownMinutes)
                    }
                },
                enabled = canControl && camera.connected && targetTenths != null && coolDownMinutes != null,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_capture_warm_up),
                value = warmUpMinutesText,
                onValueChange = { warmUpMinutesText = it.filter(Char::isDigit) },
                enabled = canControl && camera.connected,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_capture_start_warm_up),
                onClick = { warmUpMinutes?.let(actions.capture::startWarmUp) },
                enabled = canControl && camera.connected && warmUpMinutes != null,
                modifier = Modifier.weight(1f)
            )
        }
        if (camera.rampStatus.isNotBlank()) {
            Text(
                camera.rampStatus,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_capture_ramp_stop),
            onClick = actions.capture::stopCoolingRamp,
            enabled = canControl && camera.connected,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun CameraPreviewOptionsSection(
    camera: ObservatoryCameraUi,
    canControl: Boolean,
    actions: ObservatoryActions
) {
    ObservatoryCard(title = stringResource(Res.string.observatory_capture_auto_stretch)) {
        ObservatoryToggleRow(
            label = stringResource(Res.string.observatory_capture_auto_stretch),
            checked = camera.autoStretch,
            onCheckedChange = actions.capture::setAutoStretch,
            enabled = canControl && camera.connected
        )
        ObservatoryToggleRow(
            label = stringResource(Res.string.observatory_capture_lp750),
            checked = camera.lp750Enabled,
            onCheckedChange = actions.capture::setLp750,
            enabled = canControl && camera.connected
        )
        ObservatoryToggleRow(
            label = stringResource(Res.string.observatory_capture_preview_pause),
            checked = camera.previewPaused,
            onCheckedChange = actions.capture::setPreviewPaused,
            enabled = canControl && camera.connected
        )
    }
}

