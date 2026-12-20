package com.indigo.mobileobservatory.ui.screens

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.solar.SolarProductFileUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaUi
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.mount.MountTrackingRate
import com.indigo.mobileobservatory.solar.SOLAR_REPEAT_SWEEP_COUNTS
import com.indigo.mobileobservatory.solar.SolarLineSeed
import com.indigo.mobileobservatory.solar.SolarReconstructionSettings
import com.indigo.mobileobservatory.solar.SolarReconstructionSettingsCodec
import com.indigo.mobileobservatory.solar.SolarScanPhase
import com.indigo.mobileobservatory.solar.SolarTrialDetails
import com.indigo.mobileobservatory.solar.SolarTrialUi
import com.indigo.mobileobservatory.ui.model.ObservatorySolarScanUi
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanUiState
import com.indigo.mobileobservatory.ui.viewmodel.SolarHardwareViewState
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanViewModel
import com.indigo.mobileobservatory.ui.viewmodel.remoteSolarHardwareState
import com.indigo.mobileobservatory.ui.viewmodel.toSolarHardwareViewState
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.recording.VideoFileInfo
import com.indigo.mobileobservatory.remote.RemoteCommand
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteFileEntry
import com.indigo.mobileobservatory.remote.RemoteSessionRole
import com.indigo.mobileobservatory.ui.components.LivePreview
import com.indigo.mobileobservatory.ui.components.CaptureMountPad
import com.indigo.mobileobservatory.util.ImageUtils
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun isSolarSourceBusy(selected: File?, recording: File?): Boolean =
    selected != null && recording != null && selected.absoluteFile == recording.absoluteFile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SolarScanScreen(
    viewModel: SolarScanViewModel,
    camera: CameraViewModel,
    onBack: () -> Unit,
    onOpenResult: (File) -> Unit,
    busySource: File? = null,
    selectedTab: SolarTab? = null,
    onTabSelected: (SolarTab) -> Unit
) {
    val localState by viewModel.state.collectAsStateWithLifecycle()
    val localTrials by viewModel.trials.collectAsStateWithLifecycle()
    val remoteState by camera.remoteClient.state.collectAsStateWithPageLifecycle()
    val remoteActive = remoteState.isRemoteActive
    val state = remember(remoteActive, remoteState.host.solarScan, localState, localTrials) {
        if (remoteActive) remoteSolarHardwareState(remoteState)
        else localState.toSolarHardwareViewState(localTrials)
    }
    var demonstration by rememberSaveable { mutableStateOf(false) }
    var demoPhase by rememberSaveable { mutableStateOf(SolarDemoPhase.READY) }
    var chosenTab by rememberSaveable(selectedTab) { mutableStateOf(selectedTab) }
    var remoteSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var remoteSourceName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectTab: (SolarTab) -> Unit = {
        if (it != SolarTab.HARDWARE) demoPhase = SolarDemoPhase.READY
        chosenTab = it
        onTabSelected(it)
    }
    val tabStates = rememberSaveableStateHolder()
    val visibleTabs = if (remoteActive) listOf(SolarTab.HARDWARE, SolarTab.RECONSTRUCT) else SolarTab.entries
    val selectedTabState = chosenTab
    val tab = when {
        state.hardwareActive || state.manualTrialPreparing -> SolarTab.HARDWARE
        selectedTabState == SolarTab.HISTORY && remoteActive -> SolarTab.HARDWARE
        selectedTabState != null -> selectedTabState
        localState.selectedFile != null -> SolarTab.RECONSTRUCT
        else -> SolarTab.HARDWARE
    }
    val cancelHardwareAction: () -> Unit = {
        if (camera.remoteClient.state.value.isRemoteActive) {
            camera.remoteClient.stopSolarManualMove()
            camera.remoteClient.submit(RemoteCommand.SolarCancelHardware)
        } else {
            viewModel.cancelHardware()
        }
    }
    val leavePreparationAction: () -> Unit = {
        if (camera.remoteClient.state.value.isRemoteActive) {
            camera.remoteClient.stopSolarManualMove()
            camera.remoteClient.submit(RemoteCommand.SolarLeaveManualPreparation)
        } else {
            viewModel.leaveManualTrialPreparation()
        }
    }
    val reconstructRemoteTrial: () -> Unit = {
        val current = camera.remoteClient.state.value
        val scan = current.host.solarScan
        val id = scan.lastManualTrialFileId
        if (current.isRemoteActive && id != null) {
            remoteSourceId = id
            remoteSourceName = scan.lastManualTrialName ?: "solar-trial.ser"
            chosenTab = SolarTab.RECONSTRUCT
            onTabSelected(SolarTab.RECONSTRUCT)
        }
    }
    DisposableEffect(remoteActive) {
        if (!remoteActive) {
            remoteSourceId = null
            remoteSourceName = null
        }
        onDispose { }
    }
    DisposableEffect(viewModel, camera) {
        onDispose {
            if (camera.remoteClient.state.value.isRemoteActive) {
                camera.remoteClient.stopSolarManualMove()
                camera.remoteClient.submit(RemoteCommand.SolarCancelHardware)
            } else {
                viewModel.cancelHardware()
            }
        }
    }
    val foreground = rememberPageForeground()
    BackHandler(enabled = foreground && state.manualTrialPreparing, onBack = leavePreparationAction)
    BackHandler(enabled = foreground && state.hardwareActive, onBack = cancelHardwareAction)
    val exitDemo = {
        if (demoPhase == SolarDemoPhase.READY) demonstration = false
        demoPhase = SolarDemoPhase.READY
    }
    BackHandler(enabled = foreground && demonstration && tab == SolarTab.HARDWARE, onBack = exitDemo)
    val hostBack = when {
        state.hardwareActive -> cancelHardwareAction
        state.manualTrialPreparing -> leavePreparationAction
        demonstration && tab == SolarTab.HARDWARE -> exitDemo
        else -> onBack
    }
    val host = LocalView.current
    DisposableEffect(host, state.hardwareActive) {
        val previous = host.keepScreenOn
        if (state.hardwareActive) host.keepScreenOn = true
        onDispose { if (state.hardwareActive) host.keepScreenOn = previous }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.solar_scan)) },
                navigationIcon = {
                    IconButton(onClick = hostBack) {
                        Icon(Icons.Default.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refresh, enabled = !state.busy) {
                        Icon(Icons.Default.Refresh, stringResource(R.string.solar_scan_refresh))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            SharedSolarTabs(tab, visibleTabs, state.hardwareActive || state.manualTrialPreparing, selectTab)
            tabStates.SaveableStateProvider(tab.name) {
                when (tab) {
                    SolarTab.HARDWARE -> HardwareScanTab(
                        state = state,
                        viewModel = viewModel,
                        camera = camera,
                        remoteActive = remoteActive,
                        remoteCanSolarSweep = remoteState.mount.canSolarSweep,
                        onRemoteReconstruct = reconstructRemoteTrial,
                        demonstration = demonstration,
                        demoPhase = demoPhase,
                        onDemoPhase = { demoPhase = it }, onToggleDemo = {
                            demoPhase = SolarDemoPhase.READY
                            demonstration = !demonstration
                        }, onHistory = {
                        selectTab(SolarTab.HISTORY)
                    }) { file ->
                        viewModel.selectSource(file)
                        selectTab(SolarTab.RECONSTRUCT)
                    }
                    SolarTab.RECONSTRUCT -> if (remoteActive) {
                        RemoteReconstructionTab(
                            remoteState = remoteState,
                            remoteClient = camera.remoteClient,
                            localState = localState,
                            viewModel = viewModel,
                            selectedSourceId = remoteSourceId ?: remoteState.host.solarScan.lastManualTrialFileId,
                            selectedSourceName = remoteSourceName ?: remoteState.host.solarScan.lastManualTrialName,
                            onSelectSource = { id, name ->
                                remoteSourceId = id
                                remoteSourceName = name
                            },
                            onOpenResult = onOpenResult
                        )
                    } else ReconstructionTab(localState, viewModel, onOpenResult, busySource)
                    SolarTab.HISTORY -> SolarHistoryTab(
                        localState, onOpenResult = onOpenResult, onUpdate = { ids, action -> viewModel.updateHistory(ids, action) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HardwareScanTab(
    state: SolarHardwareViewState,
    viewModel: SolarScanViewModel,
    camera: CameraViewModel,
    remoteActive: Boolean,
    remoteCanSolarSweep: Boolean,
    onRemoteReconstruct: () -> Unit,
    demonstration: Boolean,
    demoPhase: SolarDemoPhase,
    onDemoPhase: (SolarDemoPhase) -> Unit,
    onToggleDemo: () -> Unit,
    onHistory: () -> Unit,
    onReconstruct: (File) -> Unit
) {
    val captureFrame by camera.capturePreviewFrame.collectAsStateWithLifecycle()
    val cameraPreview = captureFrame?.bitmap
    val roi by camera.roi.collectAsStateWithLifecycle()
    val cameraRate by camera.mountSlewRate.collectAsStateWithLifecycle()
    val motion by camera.mountMotionState.collectAsStateWithLifecycle()
    val mountBusy by camera.mountBusy.collectAsStateWithLifecycle()
    val cameraTrackingRate by camera.mountTrackingRate.collectAsStateWithLifecycle()
    val cameraConnection by camera.connectionState.collectAsStateWithLifecycle()
    val mountConnection by camera.mountConnectionState.collectAsStateWithLifecycle()
    val mountCapabilities by camera.mountPointingCapabilities.collectAsStateWithLifecycle()
    val mountRevision by camera.mountModelRevision.collectAsStateWithLifecycle()
    val paused by camera.previewPaused.collectAsStateWithLifecycle()
    val recording by camera.isRecording.collectAsStateWithLifecycle()
    val finalizing by camera.recordingFinalizing.collectAsStateWithLifecycle()
    val foreground = rememberPageForeground()
    if (demonstration && !state.hardwareActive && !state.manualTrialPreparing) {
        SharedSolarDemo(demoPhase, onDemoPhase, onToggleDemo, foreground) { x, y, reset ->
            val bitmap = remember(x, y) { solarDemoSpectrum(x, y) }
            LivePreview(
                bitmap = bitmap, proposedRoi = null, sourceRoi = null, resetTrigger = reset,
                modifier = Modifier.fillMaxSize(), backResetEnabled = foreground
            )
        }
        return
    }
    val rate = cameraRate
    val trackingRate = cameraTrackingRate
    val canSolarSweep = if (remoteActive) remoteCanSolarSweep else camera.canSolarSweep
    val mountAvailable = mountConnection is MountConnectionState.Connected && mountCapabilities.manualMove && canSolarSweep
    val preparing = state.manualTrialPreparing
    val manualRecording = state.manualTrialRecording
    val active = state.hardwareActive
    val positionMount: @Composable (Boolean, Boolean, Modifier) -> Unit = { manual, raOnly, modifier ->
        if (remoteActive) {
            val padEnabled = !mountBusy && !motion.isStopping &&
                (!motion.isActive || motion.type == MountMotionType.MANUAL)
            CaptureMountPad(rate, enabled = padEnabled,
                onMoveStart = { direction -> camera.remoteClient.startSolarManualMove(direction, manual) },
                onMoveStop = { direction -> camera.remoteClient.stopSolarManualMove(direction) },
                onRateChange = null, raOnly = raOnly, modifier = modifier)
        } else key(mountRevision.connection) {
            val holds = remember { mutableMapOf<MountDirection, String>() }
            val ownMove = motion.type == MountMotionType.MANUAL && motion.ownerToken in holds.values
            val padEnabled = !mountBusy && !motion.isStopping && (!motion.isActive || ownMove)
            CaptureMountPad(rate, enabled = padEnabled,
                onMoveStart = { direction ->
                    val token = UUID.randomUUID().toString()
                    holds[direction] = token
                    viewModel.holdTrialMove(camera, direction, token, manual)
                },
                onMoveStop = { direction -> holds.remove(direction)?.let(camera::releaseSolarManualMove) },
                onRateChange = null, raOnly = raOnly, modifier = modifier)
        }
    }
    val hardwareState = remember(state, active, preparing, manualRecording) {
        ObservatorySolarScanUi(
            hardwareActive = active,
            manualTrialPreparing = preparing,
            manualTrialRecording = manualRecording,
            trialMoving = state.trialMoving,
            mountTesting = state.mountTesting,
            busy = state.busy,
            phase = state.phase.name,
            progress = state.progress.toDouble(),
            currentLeg = state.currentLeg,
            totalLegs = state.totalLegs,
            completedLegs = state.completedLegs,
            currentDirection = state.currentDirection?.name,
            slitMode = state.slitMode.name,
            message = state.message,
            weakFrames = state.weakFrames,
            hasRuns = state.hasRuns,
            details = SolarTrialDetails(
                trials = state.trials.map { SolarTrialUi(it.direction, it.motionMs, it.leftMargin, it.rightMargin) },
                appTimedSweep = state.appTimedSweep,
                appTimedRepeat = state.appTimedRepeat,
                slitTracking = state.slitTracking,
                slitHistory = state.slitHistory,
                paired = state.paired,
                slitModeBlocksRepeat = state.slitModeBlocksRepeat,
                returnExceedsTime = state.returnExceedsTime,
                pairOffsetWestArcsec = state.pairOffsetWestArcsec,
                pairOffsetNorthArcsec = state.pairOffsetNorthArcsec,
                hasRequiredDispersion = state.hasRequiredDispersion
            )
        )
    }
    val remote = camera.remoteClient
    val actions = SolarHardwareActions(
        onSetTracking = { camera.setMountTrackingRate(MountTrackingRate.SOLAR) },
        onRateChange = { camera.setMountSlewRate(it) },
        onCancel = {
            if (remoteActive) {
                remote.stopSolarManualMove()
                remote.submit(RemoteCommand.SolarCancel)
            } else viewModel.cancel()
        },
        onFinishTrial = {
            if (remoteActive) remote.submit(RemoteCommand.SolarFinishTrial)
            else viewModel.finishTrial()
        },
        onStartManual = {
            if (remoteActive) remote.submit(RemoteCommand.SolarStartManualRecording)
            else viewModel.startManualTrialRecording(camera)
        },
        onFinishManual = {
            if (remoteActive) {
                remote.stopSolarManualMove()
                remote.submit(RemoteCommand.SolarFinishManualTrial)
            } else viewModel.finishManualTrial()
        },
        onSlitMode = {
            if (remoteActive) remote.submit(RemoteCommand.SolarSetSlitMode(it.name))
            else viewModel.setSlitMode(it)
        },
        onTrial = { direction ->
            if (remoteActive) remote.submit(RemoteCommand.SolarStartTrial(direction.name))
            else viewModel.startTrial(camera, direction)
        },
        onPrepareManual = {
            if (remoteActive) remote.submit(RemoteCommand.SolarPrepareManualTrial)
            else viewModel.prepareManualTrial()
        },
        onTest = { direction ->
            if (remoteActive) remote.submit(RemoteCommand.SolarTestMountMotion(direction.name))
            else viewModel.testMountMotion(camera, direction)
        },
        onCenter = {
            if (remoteActive) remote.submit(RemoteCommand.SolarCenterSun)
            else viewModel.centerSun(camera)
        },
        onRepeat = { count, deleteSer ->
            if (remoteActive) remote.submit(RemoteCommand.SolarStartReciprocating(count, deleteSer))
            else viewModel.startReciprocating(camera, count, deleteSerAfterReconstruction = deleteSer)
        },
        onToggleDemo = onToggleDemo,
        onHistory = onHistory.takeUnless { remoteActive },
        onReconstruct = if (remoteActive) onRemoteReconstruct.takeIf { state.lastManualTrialFileId != null }
            else state.lastManualTrialFile?.let { file -> { onReconstruct(file) } }
    )
    SharedSolarHardwareTab(
        state = hardwareState, actions = actions, cameraConnected = cameraConnection is ConnectionState.Connected,
        paused = paused, hasPreview = cameraPreview != null, recording = recording, finalizing = finalizing,
        mountAvailable = mountAvailable, trackingRate = trackingRate?.name, rate = rate,
        mountBusy = mountBusy, motionActive = motion.isActive, stopping = motion.isStopping,
        canSync = mountCapabilities.sync, foreground = foreground,
        allowedCounts = SOLAR_REPEAT_SWEEP_COUNTS,
        preview = { reset ->
            LivePreview(
                bitmap = cameraPreview, proposedRoi = roi, sourceRoi = roi,
                resetTrigger = reset, modifier = Modifier.fillMaxSize(), backResetEnabled = foreground
            )
        },
        positionMount = positionMount
    )
}

private fun solarDemoSpectrum(ra: Float, dec: Float): Bitmap {
    val width = 320
    val height = 96
    val coverage = (1.35f - abs(ra)).coerceIn(0f, 0.8f)
    val center = (0.5f + dec * 0.25f) * width
    val halfWidth = width * coverage / 2
    val limb = FloatArray(width) { x -> ((halfWidth - abs(x - center)) / 10f).coerceIn(0f, 1f) }
    val band = FloatArray(height) { y ->
        val illumination = (1f - abs(y - 48f) / 48f).coerceIn(0f, 1f)
        val absorption = when (y) {
            in 48..51 -> 0.3f
            in 25..26, in 66..67 -> 0.65f
            else -> 1f
        }
        215f * illumination * absorption
    }
    val pixels = IntArray(width * height) { index ->
        val x = index % width
        val y = index / width
        val level = (6 + limb[x] * band[y] + (x * 17 + y * 23) % 6).toInt()
        android.graphics.Color.rgb(level, level, level)
    }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}

@OptIn(ExperimentalMaterial3Api::class)
private fun solarPhaseLabel(phase: SolarScanPhase): Int = when (phase) {
    SolarScanPhase.IDLE -> R.string.solar_scan_phase_idle
    SolarScanPhase.PREFLIGHT -> R.string.solar_scan_phase_preflight
    SolarScanPhase.ANALYZING -> R.string.solar_scan_phase_analyzing
    SolarScanPhase.MOVING_TO_START -> R.string.solar_scan_phase_moving
    SolarScanPhase.RECORDING -> R.string.solar_scan_phase_recording
    SolarScanPhase.SETTLING -> R.string.solar_scan_phase_settling
    SolarScanPhase.RECONSTRUCTING -> R.string.solar_scan_phase_reconstructing
    SolarScanPhase.COMMITTING -> R.string.solar_scan_phase_committing
    SolarScanPhase.COMPLETED -> R.string.solar_scan_phase_completed
    SolarScanPhase.STOPPING -> R.string.solar_scan_phase_stopping
    SolarScanPhase.CANCELLED -> R.string.solar_scan_phase_cancelled
    SolarScanPhase.FAILED -> R.string.solar_scan_phase_failed
}

@Composable
private fun ReconstructionTab(
    state: SolarScanUiState,
    viewModel: SolarScanViewModel,
    onOpenResult: (File) -> Unit,
    busySource: File?
) {
    val selectedBusy = isSolarSourceBusy(state.selectedFile, busySource)
    val canAnalyze = !state.busy && !selectedBusy && state.selectedFile != null
    var panel by rememberSaveable { mutableStateOf<ReconstructionPanel?>(null) }
    val files = remember(state.files, busySource) {
        state.files.filterNot { it.file.absoluteFile == busySource?.absoluteFile }
    }
    val status = when {
        selectedBusy -> stringResource(R.string.solar_scan_source_busy)
        state.busy -> stringResource(solarPhaseLabel(state.phase))
        state.message != null -> state.message
        state.selectedFile == null -> stringResource(R.string.solar_spectrum_placeholder)
        state.preview == null -> stringResource(R.string.solar_spectrum_unavailable)
        !state.reconstructionSettings.hasRequiredDispersion -> stringResource(R.string.solar_reconstruct_doppler_hint)
        else -> null
    }
    val formScroll = rememberScrollState()
    val controls: @Composable (Modifier, Boolean) -> Unit = { modifier, showPreview ->
        Column(modifier) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(formScroll).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(state.selectedFile?.name ?: stringResource(R.string.solar_scan_source),
                        modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(enabled = !state.busy, onClick = { panel = ReconstructionPanel.SOURCE }) {
                        Text(stringResource(R.string.solar_choose_ser))
                    }
                }
                if (showPreview) SpectrumPreview(state, enabled = canAnalyze, onSelect = viewModel::analyzeSelected)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.solar_reconstruct_pick_line),
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(enabled = canAnalyze, onClick = { viewModel.analyzeSelected() }) {
                        Text(stringResource(R.string.solar_reconstruct_reset_line))
                    }
                }
                SolarNumberField(stringResource(R.string.solar_scan_offset),
                    state.reconstructionSettings.lineShiftPixels, Modifier.fillMaxWidth(), canAnalyze) { value ->
                    viewModel.updateReconstruction { it.copy(lineShiftPixels = value) }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = !state.busy, onClick = { panel = ReconstructionPanel.OPTIONS }) {
                        Text(stringResource(R.string.solar_reconstruction_options))
                    }
                    TextButton(enabled = state.lastReconstruction != null, onClick = { panel = ReconstructionPanel.RESULT }) {
                        Text(stringResource(R.string.solar_scan_open_result))
                    }
                }
                Text(stringResource(R.string.solar_scan_manual_keeps_source),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    LinearProgressIndicator(
                        progress = if (state.busy) state.progress.coerceIn(0f, 1f) else 0f,
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = if (state.busy) MaterialTheme.colorScheme.primary else Color.Transparent,
                        trackColor = Color.Transparent
                    )
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(status.orEmpty(), modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(enabled = status != null || state.analysis != null,
                            onClick = { panel = ReconstructionPanel.STATUS }) {
                            Text(stringResource(R.string.solar_reconstruction_status))
                        }
                    }
                    Button(
                        onClick = { if (state.busy) viewModel.cancel() else viewModel.reconstructSelected() },
                        enabled = state.busy || canAnalyze && state.preview != null &&
                            state.reconstructionSettings.hasRequiredDispersion,
                        modifier = Modifier.fillMaxWidth().testTag("solar-reconstruct-action")
                    ) {
                        Icon(if (state.busy) Icons.Default.Stop else Icons.Default.Image, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(if (state.busy) R.string.solar_scan_stop else R.string.solar_scan_reconstruct_action))
                    }
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 440.dp && maxHeight < 320.dp) {
            Row(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SpectrumPreview(state, enabled = canAnalyze,
                    modifier = Modifier.weight(1f).fillMaxHeight(), onSelect = viewModel::analyzeSelected)
                controls(Modifier.weight(1f).fillMaxHeight(), false)
            }
        } else {
            controls(Modifier.fillMaxSize(), true)
        }
    }

    when (panel) {
        ReconstructionPanel.SOURCE -> SolarSourceDialog(files, state.selectedFile, onDismiss = { panel = null }) { file ->
            viewModel.selectSource(file)
            panel = null
        }
        ReconstructionPanel.OPTIONS -> Dialog(
            onDismissRequest = { panel = null }, properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(.94f).height(560.dp)) {
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.solar_reconstruction_options), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { panel = null }) { Text(stringResource(R.string.close)) }
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(8.dp)) {
                        SharedReconstructionSettingsCard(
                            settings = state.reconstructionSettings,
                            busy = state.busy,
                            updateReconstruction = viewModel::updateReconstruction,
                            localFlatPicker = {
                                PhysicalFlatPicker(state.files, state.reconstructionSettings, !state.busy, viewModel)
                            }
                        )
                    }
                }
            }
        }
        ReconstructionPanel.RESULT -> state.lastReconstruction?.let { result ->
            SolarResultsDialog(listOf(result), { panel = null }) { file ->
                panel = null
                onOpenResult(file)
            }
        }
        ReconstructionPanel.STATUS -> AlertDialog(
            onDismissRequest = { panel = null },
            title = { Text(stringResource(R.string.solar_reconstruction_status)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    status?.let { Text(it) }
                    state.analysis?.let { analysis ->
                        Text("${stringResource(R.string.solar_scan_confidence)} · ${"%.1f".format(analysis.confidence * 100)}%")
                        Text("${stringResource(R.string.solar_scan_line_depth)} · ${"%.1f".format(analysis.lineDepth * 100)}%")
                        Text("${stringResource(R.string.solar_scan_valid_columns)} · ${analysis.validColumns}")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { panel = null }) { Text(stringResource(R.string.close)) } }
        )
        null -> Unit
    }
}

@Composable
private fun RemoteReconstructionTab(
    remoteState: RemoteClientState,
    remoteClient: com.indigo.mobileobservatory.remote.RemoteClientController,
    localState: SolarScanUiState,
    viewModel: SolarScanViewModel,
    selectedSourceId: String?,
    selectedSourceName: String?,
    onSelectSource: (String?, String?) -> Unit,
    onOpenResult: (File) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scan = remoteState.host.solarScan
    val filePage by remoteClient.fileList.collectAsStateWithPageLifecycle()
    val downloadFailedMessage = stringResource(R.string.remote_file_download_failed)
    var downloadingFileId by remember { mutableStateOf<String?>(null) }
    fun startDownload(output: SolarProductFileUi) {
        if (downloadingFileId != null || output.fileId.isBlank()) return
        downloadingFileId = output.fileId
        scope.launch {
            val result = remoteClient.downloadFile(RemoteFileEntry(
                id = output.fileId,
                name = output.name.ifBlank { "solar-result" },
                relativePath = output.name,
                scope = output.scope,
                kind = output.kind,
                size = output.size,
                modifiedMs = output.modifiedMs
            ))
            downloadingFileId = null
            result.onSuccess(onOpenResult).onFailure { failure ->
                Toast.makeText(
                    context,
                    failure.message?.takeIf(String::isNotBlank) ?: downloadFailedMessage,
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
    SharedRemoteSolarReconstruction(
        busy = scan.busy, hardwareActive = scan.hardwareActive, phase = scan.phase, progress = scan.progress,
        message = scan.message, products = scan.lastReconstruction?.files?.map {
            SolarProductFileUi(it.fileId, it.name, it.product, it.scope, it.kind, it.size, it.modifiedMs)
        },
        isController = remoteState.role == RemoteSessionRole.CONTROL && remoteState.isController,
        supportsReconstruct = "solar.reconstruct" in remoteState.capabilities,
        settings = localState.reconstructionSettings, updateReconstruction = viewModel::updateReconstruction,
        selectedSourceId = selectedSourceId, selectedSourceName = selectedSourceName, onSelectSource = onSelectSource,
        filePage = ObservatoryMediaUi(
            loading = filePage.loading, loaded = filePage.loaded, error = filePage.error,
            category = if (filePage.scope == "recordings") ObservatoryMediaCategory.VIDEOS else ObservatoryMediaCategory.RECENT,
            items = filePage.files.map { ObservatoryMediaItem(it.id, it.name, it.kind, it.size, it.modifiedMs, scope = it.scope) }
        ),
        refreshFiles = { remoteClient.refreshFileList("recordings", ".ser", 0, 200) },
        onCancel = { remoteClient.submit(RemoteCommand.SolarCancel) },
        onReconstruct = { id, settings, flatId ->
            remoteClient.submit(RemoteCommand.SolarReconstruct(
                fileId = id, settingsJson = SolarReconstructionSettingsCodec.encode(settings).toString(), flatFileId = flatId
            ))
        },
        downloadingFileId = downloadingFileId, startDownload = ::startDownload
    )
}

private enum class ReconstructionPanel { SOURCE, OPTIONS, RESULT, STATUS }

@Composable
private fun SolarSourceDialog(
    files: List<VideoFileInfo>,
    selected: File?,
    onDismiss: () -> Unit,
    onSelect: (File) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.solar_choose_ser)) },
        text = {
            if (files.isEmpty()) Text(stringResource(R.string.solar_scan_no_sources))
            else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(files, key = { it.file.absolutePath }) { info ->
                    val active = selected?.absoluteFile == info.file.absoluteFile
                    Surface(
                        color = if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().clickable { onSelect(info.file) }
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(info.name, style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(ImageUtils.formatFileSize(info.size), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } }
    )
}

@Composable
internal fun SpectrumPreview(
    state: SolarScanUiState,
    enabled: Boolean,
    modifier: Modifier = Modifier.fillMaxWidth().height(174.dp),
    onSelect: (SolarLineSeed) -> Unit
) {
    val bitmap = state.preview
    val width = state.sourceWidth.takeIf { it > 0 } ?: bitmap?.width ?: 1
    val height = state.sourceHeight.takeIf { it > 0 } ?: bitmap?.height ?: 1
    val source = state.selectedFile?.absolutePath
    var zoom by rememberSaveable(source, width, height) { mutableStateOf(1f) }
    var panX by rememberSaveable(source, width, height) { mutableStateOf(0f) }
    var panY by rememberSaveable(source, width, height) { mutableStateOf(0f) }
    val select by rememberUpdatedState(onSelect)

    Box(modifier.clipToBounds().background(Color.Black)
        .testTag("solar-spectrum-preview").semantics { stateDescription = "${(zoom * 100).roundToInt()}%" }) {
        if (bitmap == null) {
            Text(stringResource(when {
                state.busy -> solarPhaseLabel(state.phase)
                state.selectedFile != null -> R.string.solar_spectrum_unavailable
                else -> R.string.solar_spectrum_placeholder
            }), Modifier.align(Alignment.Center).padding(horizontal = 12.dp), color = Color.White)
        } else {
            Box(Modifier.fillMaxSize()
                .pointerInput(enabled, source, width, height) {
                    if (enabled) detectTapGestures { point ->
                        spectrumSourceAt(point, size, zoom, Offset(panX, panY), width, height)?.let(select)
                    }
                }
                .pointerInput(source, width, height) {
                    detectTransformGestures { centroid, drag, magnification, _ ->
                        val nextZoom = (zoom * magnification).coerceIn(1f, 10f)
                        val anchor = centroid - Offset(size.width / 2f, size.height / 2f)
                        val nextPan = anchor + (Offset(panX, panY) - anchor) * (nextZoom / zoom) + drag
                        val maxX = size.width * (nextZoom - 1f) / 2f
                        val maxY = size.height * (nextZoom - 1f) / 2f
                        zoom = nextZoom
                        panX = nextPan.x.coerceIn(-maxX, maxX)
                        panY = nextPan.y.coerceIn(-maxY, maxY)
                    }
                }
            ) {
                Box(Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = panX
                    translationY = panY
                }) {
                    Image(bitmap.asImageBitmap(), stringResource(R.string.solar_reconstruct_spectrum),
                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    val primary = MaterialTheme.colorScheme.primary
                    val secondary = MaterialTheme.colorScheme.tertiary
                    state.analysis?.let { analysis ->
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                            fun tracePath(offset: Double): Path = Path().apply {
                                for (x in 0 until analysis.trace.width) {
                                    val px = (x + 0.5f) / width * size.width
                                    val py = ((analysis.trace.rowAt(x) + offset + 0.5) / height * size.height).toFloat()
                                    if (x == 0) moveTo(px, py) else lineTo(px, py)
                                }
                            }
                            drawPath(tracePath(0.0), primary, style = Stroke(width = 2.5f / zoom))
                            val offset = state.reconstructionSettings.lineShiftPixels
                            if (offset != 0.0) drawPath(tracePath(offset), secondary, style = Stroke(width = 2.5f / zoom))
                        }
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
            FilledTonalIconButton(
                enabled = bitmap != null,
                onClick = {
                    zoom = 1f
                    panX = 0f
                    panY = 0f
                },
            ) {
                Icon(Icons.Default.FitScreen, contentDescription = stringResource(R.string.fit_to_view))
            }
        }
    }
}

internal fun spectrumSourceAt(
    point: Offset, viewport: IntSize, zoom: Float, pan: Offset, width: Int, height: Int
): SolarLineSeed? {
    if (viewport.width <= 0 || viewport.height <= 0) return null
    val center = Offset(viewport.width / 2f, viewport.height / 2f)
    val local = (point - center - pan) / zoom + center
    if (local.x < 0f || local.x >= viewport.width || local.y < 0f || local.y >= viewport.height) return null
    return SolarLineSeed((local.x * width / viewport.width).toInt(), (local.y * height / viewport.height).toInt())
}

@Composable
private fun PhysicalFlatPicker(
    files: List<VideoFileInfo>,
    settings: SolarReconstructionSettings,
    enabled: Boolean,
    viewModel: SolarScanViewModel
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedPath = settings.flat.physicalSourcePath
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.solar_scan_physical_flat))
            Text(
                selectedPath?.let { File(it).name } ?: stringResource(R.string.solar_scan_flat_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
        Box {
            TextButton(
                onClick = { expanded = true },
                enabled = enabled
            ) {
                Text(stringResource(R.string.solar_scan_choose_flat))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.solar_scan_flat_none)) },
                    onClick = {
                        expanded = false
                        viewModel.updateReconstruction {
                            it.copy(flat = it.flat.copy(physicalSourcePath = null))
                        }
                    }
                )
                files.forEach { info ->
                    DropdownMenuItem(
                        text = { Text(info.name) },
                        onClick = {
                            expanded = false
                            viewModel.updateReconstruction {
                                it.copy(
                                    flat = it.flat.copy(
                                        synthetic = false,
                                        physicalSourcePath = info.file.absolutePath
                                    )
                                )
                            }
                        }
                    )
                }
            }
        }
    }
}

internal fun formatInstant(value: String): String = runCatching {
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneId.systemDefault())
        .format(Instant.parse(value))
}.getOrDefault(value)
