package com.indigo.mobileobservatory.ui.screens

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.mount.MountMotionState
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteSessionRole
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.ui.components.CameraCfaDialog
import com.indigo.mobileobservatory.ui.components.HistogramView
import com.indigo.mobileobservatory.ui.components.ReportObservatoryImmersion
import com.indigo.mobileobservatory.ui.components.StackRoiControls
import com.indigo.mobileobservatory.ui.model.ObservatoryControlUi
import com.indigo.mobileobservatory.ui.model.ObservatoryNavigationActions
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.viewmodel.CameraDeviceChoice
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.File
import kotlinx.coroutines.launch

/**
 * Android local session adapter for [ObservatoryCapturePage].
 *
 * State and actions come from the native camera/mount/session layer. `LivePreview`
 * supplies Android frame rendering, native zoom tiles and focus gestures; the
 * shared page supplies every control bar, preview tool, menu and recording flow.
 */
@Composable
internal fun CaptureWorkspaceScreen(
    viewModel: CameraViewModel,
    portrait: Boolean,
    onPlateSolve: () -> Unit,
    onFindWithScope: () -> Unit,
    onTargets: () -> Unit,
    onSequence: () -> Unit,
    onSolarScan: () -> Unit,
    onSolarReconstruction: () -> Unit,
    onCurrentFrameSolve: (File?) -> Unit
) {
    val navigation = remember(
        onPlateSolve, onFindWithScope, onTargets, onSequence, onSolarScan, viewModel
    ) {
        object : ObservatoryNavigationActions {
            override fun openPlateSolve() = onPlateSolve()
            override fun openTargetLibrary() = onTargets()
            override fun openStarMap() = onFindWithScope()
            override fun openSequence() = onSequence()
            override fun openSolarScan() = onSolarScan()
            override fun openMedia() = viewModel.openPlayer()
        }
    }
    val baseSession = rememberAndroidObservatorySession(
        viewModel = viewModel,
        solarViewModel = viewModel.solarScanViewModel,
        navigation = navigation
    )
    val connectionState by viewModel.connectionState.collectAsStateWithPageLifecycle()
    val remoteClient by viewModel.remoteClient.state.collectAsStateWithPageLifecycle()
    val capturePreviewFrame by viewModel.capturePreviewFrame.collectAsStateWithPageLifecycle()
    val canInspectPreviewPixels by viewModel.canInspectPreviewPixels.collectAsStateWithPageLifecycle()
    val planetTracking by viewModel.planetTrackingUi.collectAsStateWithPageLifecycle()
    val planetMountAvailable by viewModel.planetTrackingMountAvailable.collectAsStateWithPageLifecycle()
    val captureNotice by viewModel.captureNotice.collectAsStateWithPageLifecycle()
    val histogram by viewModel.histogram.collectAsStateWithPageLifecycle()
    val tempHistory by viewModel.tempHistory.collectAsStateWithPageLifecycle()
    val showDevicePicker by viewModel.showDevicePicker.collectAsStateWithPageLifecycle()
    val availableMainCameras by viewModel.availableMainCameras.collectAsStateWithPageLifecycle()
    val showCameraCfa by viewModel.showCameraCfaDialog.collectAsStateWithPageLifecycle()
    val cameraCfaApplying by viewModel.cameraCfaApplying.collectAsStateWithPageLifecycle()
    val cameraCfa by viewModel.cameraCfa.collectAsStateWithPageLifecycle()
    val cfaPixelFormat by viewModel.pixelFormat.collectAsStateWithPageLifecycle()
    val cfaLiveStackState by viewModel.liveStackState.collectAsStateWithPageLifecycle()
    val interpretedFrameFormat by viewModel.liveStackPixelFormat.collectAsStateWithPageLifecycle()
    val cfaCalibrationState by viewModel.stacking.calibration.state.collectAsStateWithPageLifecycle()
    val vulkanPreviewEnabled by viewModel.vulkanPreviewEnabled.collectAsStateWithPageLifecycle()
    val vulkanPreviewStatus by viewModel.vulkanPreviewStatus.collectAsStateWithPageLifecycle()
    val virtualBinding = rememberAndroidVirtualObservation(viewModel)
    val captureForeground = rememberPageForeground()
    val hostActivity = LocalContext.current as? android.app.Activity
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val platePrefs = remember(context) {
        context.applicationContext.getSharedPreferences("mobile_observatory", Context.MODE_PRIVATE)
    }
    val cfaCalibrationMessage = stringResource(R.string.camera_cfa_busy_calibration)
    var capturePanelVisible by remember { mutableStateOf(true) }
    var showFocalLengthDialog by rememberSaveable { mutableStateOf(false) }
    var focalLengthText by rememberSaveable { mutableStateOf("") }
    var currentFrameSolveBusy by remember { mutableStateOf(false) }
    var currentFrameSolveError by rememberSaveable { mutableStateOf(false) }

    ReportObservatoryImmersion(!capturePanelVisible)
    DisposableEffect(captureForeground, viewModel) {
        onDispose {
            if (captureForeground) {
                viewModel.planetTracking.leaveCapture()
                if (hostActivity?.isChangingConfigurations != true) viewModel.closeFocusAssist()
            }
        }
    }

    fun captureCurrentFrameForSolve() {
        if (currentFrameSolveBusy) return
        if (remoteClient.isRemoteActive && "plate.solve" in remoteClient.capabilities) {
            if (remoteClient.role == RemoteSessionRole.CONTROL && remoteClient.isController) {
                onCurrentFrameSolve(null)
            } else {
                currentFrameSolveError = true
            }
            return
        }
        currentFrameSolveBusy = true
        scope.launch {
            val file = runCatching { viewModel.captureTempFitsForPlateSolve() }.getOrNull()
            currentFrameSolveBusy = false
            if (file != null) onCurrentFrameSolve(file) else currentFrameSolveError = true
        }
    }

    fun requestCurrentFrameSolve() {
        val savedFocal = platePrefs.getFloat("plate_focal_length_mm", 0f)
        if (savedFocal > 0f) {
            captureCurrentFrameForSolve()
        } else {
            focalLengthText = ""
            showFocalLengthDialog = true
        }
    }

    val remoteActive = remoteClient.isRemoteActive
    val canControl = !remoteActive ||
        (remoteClient.phase == RemoteClientPhase.CONNECTED && remoteClient.isController)
    val simulated = connectionState is ConnectionState.Connected &&
        if (remoteActive) remoteClient.camera.simulated
        else viewModel.cameraManager.activeCamera is com.indigo.mobileobservatory.camera.SimulatedCamera
    val sessionPhase = when {
        !remoteActive -> ObservatorySessionPhase.CONNECTED
        remoteClient.phase == RemoteClientPhase.CONNECTED -> ObservatorySessionPhase.CONNECTED
        remoteClient.phase == RemoteClientPhase.CONNECTING -> ObservatorySessionPhase.CONNECTING
        remoteClient.phase == RemoteClientPhase.RECONNECTING -> ObservatorySessionPhase.RECONNECTING
        else -> ObservatorySessionPhase.ERROR
    }
    val sessionRole = when {
        !remoteActive -> ObservatoryRole.HOST
        remoteClient.role == RemoteSessionRole.CONTROL -> ObservatoryRole.CONTROL
        else -> ObservatoryRole.VIEW
    }
    val sessionControl = ObservatoryControlUi(
        role = sessionRole,
        isController = canControl,
        heldByOther = remoteActive && !canControl
    )
    val planetPanel = if (connectionState is ConnectionState.Connected && canControl) {
        planetTracking.panelState(planetMountAvailable)
    } else null
    val captureState = baseSession.state.copy(
        phase = sessionPhase,
        role = sessionRole,
        control = sessionControl,
        capabilities = baseSession.state.capabilities.copy(sequence = SequenceFeature.ENABLED),
        camera = baseSession.state.camera.copy(
            planet = planetPanel,
            simulated = simulated
        )
    )
    val previewImage = remember(capturePreviewFrame) {
        capturePreviewFrame?.bitmap?.asImageBitmap()
    }
    val autoExposure = !captureState.camera.autoExposureMode.equals("OFF", ignoreCase = true)
    val focus = rememberAndroidCaptureFocus(viewModel, capturePreviewFrame, autoExposure)
    val effectiveSolarFormat = (interpretedFrameFormat ?: cfaPixelFormat).name

    val platform = CapturePagePlatform(
        previewImage = previewImage,
        previewAvailable = canInspectPreviewPixels,
        notice = captureNotice.takeIf { it.isNotBlank() },
        histogram = { chartModifier, _ ->
            HistogramView(histogramData = histogram, modifier = chartModifier)
        },
        tempHistory = tempHistory,
        roiBudgetControls = { StackRoiControls(viewModel, showTitle = false) },
        focus = focus.host,
        cfaDialog = { _ ->
            if (showCameraCfa && captureForeground) {
                CameraCfaDialog(
                    selection = cameraCfa,
                    rawAvailable = !cfaPixelFormat.isRgb,
                    requiresStackReset = cfaLiveStackState.phase !in setOf(
                        LiveStackPhase.EMPTY, LiveStackPhase.CLOSED
                    ),
                    applying = cameraCfaApplying,
                    issue = { value ->
                        if (cfaCalibrationState.busy) cfaCalibrationMessage
                        else viewModel.cameraCfaChangeMessage(value)
                    },
                    onApply = { value, reset, gpu ->
                        if (viewModel.applyCameraCfa(value, reset)) viewModel.setVulkanPreview(gpu)
                    },
                    onDismiss = viewModel::dismissCameraCfaSettings,
                    supportsVulkan = viewModel.supportsVulkanPreview && !remoteActive,
                    vulkanEnabled = vulkanPreviewEnabled,
                    vulkanStatus = vulkanPreviewStatus
                )
            }
        },
        onOpenCfaSettings = viewModel::showCameraCfaSettings,
        onChooseTarget = onTargets,
        onSolveCurrentFrame = ::requestCurrentFrameSolve,
        solveCurrentFrameBusy = currentFrameSolveBusy,
        onRequestConnect = viewModel::requestConnect,
        onPanelVisibilityChanged = { capturePanelVisible = it },
        dismissPanelOnBack = true,
        onFlipH = viewModel::toggleFlipH,
        onFlipV = viewModel::toggleFlipV,
        onRotation = viewModel::setRotation,
        virtualObservationOverride = virtualBinding?.state,
        solarPixelFormat = effectiveSolarFormat,
        extras = {
            if (showDevicePicker && captureForeground) {
                DevicePickerDialog(
                    devices = availableMainCameras,
                    emptyMessage = stringResource(R.string.no_camera_found),
                    onSelect = { entry ->
                        viewModel.hideDevicePicker()
                        viewModel.switchMainCamera(entry.serialNumber)
                    },
                    onDismiss = viewModel::hideDevicePicker
                )
            }
            if (showFocalLengthDialog) {
                AlertDialog(
                    onDismissRequest = { showFocalLengthDialog = false },
                    title = { Text(stringResource(R.string.plate_solve_current_frame)) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.plate_solve_current_frame_focal_prompt))
                            OutlinedTextField(
                                value = focalLengthText,
                                onValueChange = { value ->
                                    focalLengthText = value.filter { char ->
                                        char.isDigit() || char == '.'
                                    }
                                },
                                label = { Text(stringResource(R.string.focal_length_mm)) },
                                singleLine = true
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                val focal = focalLengthText.toFloatOrNull()?.takeIf { it > 0f }
                                    ?: return@TextButton
                                platePrefs.edit().putFloat("plate_focal_length_mm", focal).apply()
                                showFocalLengthDialog = false
                                captureCurrentFrameForSolve()
                            },
                            enabled = focalLengthText.toFloatOrNull()?.let { it > 0f } == true
                        ) {
                            Text(stringResource(R.string.solve))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showFocalLengthDialog = false }) {
                            Text(stringResource(android.R.string.cancel))
                        }
                    }
                )
            }
            if (currentFrameSolveError) {
                AlertDialog(
                    onDismissRequest = { currentFrameSolveError = false },
                    title = { Text(stringResource(R.string.plate_solve_current_frame)) },
                    text = {
                        Text(stringResource(R.string.plate_solve_current_frame_capture_failed))
                    },
                    confirmButton = {
                        TextButton(onClick = { currentFrameSolveError = false }) {
                            Text(stringResource(android.R.string.ok))
                        }
                    }
                )
            }
        }
    )

    ObservatoryCapturePage(
        state = captureState,
        actions = baseSession.actions,
        portrait = portrait,
        modifier = Modifier,
        platform = platform,
        onOpenSolarReconstruction = onSolarReconstruction,
        preview = { view, previewModifier ->
            BackHandler(enabled = focus.host.enabled && captureForeground) {
                if (focus.host.selection == null) {
                    viewModel.closeFocusAssist()
                } else {
                    viewModel.reselectFocusTarget()
                }
            }
            AndroidCapturePreview(
                viewModel = viewModel,
                frame = capturePreviewFrame,
                tracking = planetTracking,
                view = view,
                focusPanelSize = focus.panelSize,
                modifier = previewModifier
            )
        }
    )
}

@Composable
internal fun MountMotionStopPopup(
    state: MountMotionState,
    onStop: () -> Unit
) {
    if (!state.showsGlobalStop) return
    val followingPlanet = state.type == MountMotionType.PLANET_TRACKING
    Popup(
        alignment = if (followingPlanet) Alignment.CenterStart else Alignment.BottomStart,
        properties = PopupProperties(focusable = false)
    ) {
        if (followingPlanet) Box(Modifier.padding(6.dp).testTag("planet-global-stop")) {
            MountStopButton(state, onStop)
        } else MountMotionStopBanner(
            state = state,
            onStop = onStop,
            modifier = Modifier.padding(12.dp)
        )
    }
}

@Composable
private fun DevicePickerDialog(
    devices: List<CameraDeviceChoice>,
    onSelect: (CameraDeviceChoice) -> Unit,
    onDismiss: () -> Unit,
    emptyMessage: String
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.select_camera)) },
        text = {
            if (devices.isEmpty()) {
                Text(
                    emptyMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(devices) { entry ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(entry) },
                            shape = MaterialTheme.shapes.medium,
                            tonalElevation = 2.dp
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(entry.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    stringResource(R.string.sn_label, entry.serialNumber),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
fun FilterWheelEditDialog(
    slotNames: List<String>,
    currentSlotCount: Int,
    onSave: (List<String>, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var editedSlotCount by remember { mutableIntStateOf(currentSlotCount) }
    var editedNames by remember { mutableStateOf(slotNames.toMutableList()) }

    LaunchedEffect(editedSlotCount) {
        if (editedSlotCount != editedNames.size) {
            editedNames = List(editedSlotCount) { i ->
                editedNames.getOrElse(i) {
                    listOf("L", "R", "G", "B", "R+", "UV", "CH4", "R+610")
                        .getOrElse(i) { "${i + 1}" }
                }
            }.toMutableList()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_filter_wheel)) },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(stringResource(R.string.slot_count), style = MaterialTheme.typography.bodyMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { if (editedSlotCount > 1) editedSlotCount-- },
                                enabled = editedSlotCount > 1
                            ) {
                                Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.decrease))
                            }
                            Text("$editedSlotCount", style = MaterialTheme.typography.bodyLarge)
                            IconButton(
                                onClick = { if (editedSlotCount < 16) editedSlotCount++ },
                                enabled = editedSlotCount < 16
                            ) {
                                Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.increase))
                            }
                        }
                    }
                    Divider(modifier = Modifier.padding(vertical = 8.dp))
                }
                items(editedNames.size) { index ->
                    OutlinedTextField(
                        value = editedNames[index],
                        onValueChange = { newName ->
                            editedNames = editedNames.toMutableList().also {
                                it[index] = newName
                            }
                        },
                        label = { Text(stringResource(R.string.slot_n, index + 1)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(editedNames, editedSlotCount) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
