package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.indigo.mobileobservatory.solar.SolarReconstructionSettings
import com.indigo.mobileobservatory.solar.SolarRunUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaUi
import com.indigo.mobileobservatory.ui.model.ObservatorySolarScanUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTaskActions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.*
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun ObservatorySolarScanScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    hasPreview: Boolean = state.preview != null,
    selectedTab: SolarTab = SolarTab.HARDWARE,
    onTabSelected: (SolarTab) -> Unit = {},
    onSelectPreview: (Boolean?) -> Unit = {},
    preview: @Composable () -> ImageBitmap? = { state.preview }
) {
    val solar = state.solarScan
    val camera = state.camera
    val mount = state.mount
    val tasks = actions.tasks
    val canScan = state.canControl && state.capabilities.solarScan
    val rate = MountSlewRate.entries.firstOrNull { it.name == mount.slewRate } ?: MountSlewRate.RATE_MAX
    if (!canScan) {
        Column(modifier.fillMaxSize()) {
            ObservatorySubpageHeader(
                title = stringResource(Res.string.observatory_tool_solar_scan),
                onBack = actions.navigation::closePage, modifier = Modifier.padding(horizontal = 12.dp)
            )
            ObservatoryNotice(
                title = stringResource(Res.string.observatory_read_only),
                body = state.control.reason ?: stringResource(Res.string.observatory_read_only),
                tone = NoticeTone.WARNING
            )
        }
        return
    }
    // All private IDs and modal state expire with the control grant.
    key(mount.sessionId, mount.controlEpoch) {
        val tabs = SolarTab.entries.filter { it != SolarTab.HISTORY || solar.supportsHistory }
        var selected by remember(selectedTab) { mutableStateOf(selectedTab) }
        fun selectTab(next: SolarTab) {
            selected = next
            onTabSelected(next)
        }
        var demo by remember { mutableStateOf<SolarDemoPhase?>(null) }
        var sourceId by remember { mutableStateOf<String?>(null) }
        var sourceName by remember { mutableStateOf<String?>(null) }
        var settings by remember { mutableStateOf(SolarReconstructionSettings()) }
        var recordingPage by remember { mutableStateOf(ObservatoryMediaUi()) }
        var reload by remember { mutableIntStateOf(0) }
        val tabStates = rememberSaveableStateHolder()
        val locked = solar.hardwareActive || solar.manualTrialPreparing
        val tab = if (locked || selected !in tabs) SolarTab.HARDWARE else selected
        LaunchedEffect(locked, selectedTab) {
            if (locked) {
                selectTab(SolarTab.HARDWARE)
                demo = null
            }
        }
        val leave: () -> Unit = when {
            solar.hardwareActive -> tasks::solarCancelHardware
            solar.manualTrialPreparing -> tasks::solarLeaveManualPreparation
            demo != null -> ({ demo = if (demo == SolarDemoPhase.READY) null else SolarDemoPhase.READY })
            else -> actions.navigation::closePage
        }
        ObservatoryPopupBackHandler(enabled = locked || demo != null, onBack = leave)
        Column(modifier.fillMaxSize()) {
            ObservatorySubpageHeader(
                title = stringResource(Res.string.observatory_tool_solar_scan), onBack = leave,
                modifier = Modifier.padding(horizontal = 12.dp),
                action = if (tab == SolarTab.HISTORY) ({
                    IconButton(onClick = { reload++ }, enabled = !solar.historyUpdating) {
                        Icon(Icons.Default.Refresh, stringResource(Res.string.solar_scan_refresh))
                    }
                }) else null
            )
            SharedSolarTabs(tab, tabs, locked) {
                if (it != SolarTab.HARDWARE) demo = null
                selectTab(it)
            }
            tabStates.SaveableStateProvider(tab.name) {
                when (tab) {
                    SolarTab.RECONSTRUCT -> SharedRemoteSolarReconstruction(
                        busy = solar.busy, hardwareActive = solar.hardwareActive, phase = solar.phase,
                        progress = solar.progress.toFloat(), message = solar.message, products = solar.lastProducts,
                        isController = canScan, supportsReconstruct = solar.supportsReconstruct,
                        settings = settings, updateReconstruction = { settings = it(settings) },
                        selectedSourceId = sourceId, selectedSourceName = sourceName,
                        onSelectSource = { id, name -> sourceId = id; sourceName = name },
                        filePage = recordingPage,
                        refreshFiles = {
                            recordingPage = ObservatoryMediaUi(loading = true)
                            recordingPage = tasks.solarRecordings()
                        },
                        onCancel = tasks::solarCancel, onReconstruct = tasks::solarReconstruct,
                        downloadingFileId = state.media.transfer?.itemId, startDownload = tasks::solarDownload
                    )
                    SolarTab.HISTORY -> RemoteSolarHistoryTab(solar, tasks, reload)
                    SolarTab.HARDWARE -> if (demo != null && !locked) {
                        SharedSolarDemo(demo ?: SolarDemoPhase.READY, { demo = it }, { demo = null }, true)
                    } else {
                        DisposableEffect(Unit) {
                            // Slit monitoring always uses the live camera, even if the host is displaying a stack.
                            onSelectPreview(false)
                            onDispose {
                                tasks.solarStopManualMove()
                                onSelectPreview(null)
                            }
                        }
                        SharedSolarHardwareTab(
                            state = solar,
                            actions = SolarHardwareActions(
                                onSetTracking = { actions.mount.setTrackingRate("SOLAR") },
                                onRateChange = { actions.mount.setSlewRate(it.name) },
                                onCancel = tasks::solarCancel,
                                onFinishTrial = tasks::solarFinishTrial,
                                onStartManual = tasks::solarStartManualRecording,
                                onFinishManual = tasks::solarFinishManualTrial,
                                onSlitMode = { tasks.solarSetSlitMode(it.name) },
                                onTrial = { tasks.solarStartTrial(it.name) },
                                onPrepareManual = tasks::solarPrepareManualTrial,
                                onTest = { tasks.solarTestMountMotion(it.name) },
                                onCenter = tasks::solarCenter,
                                onRepeat = tasks::solarStartReciprocating,
                                onLeavePreparation = tasks::solarLeaveManualPreparation,
                                onToggleDemo = { demo = SolarDemoPhase.READY },
                                onHistory = if (solar.supportsHistory) ({ selectTab(SolarTab.HISTORY) }) else null,
                                onReconstruct = solar.lastManualTrialFileId?.takeIf { solar.supportsReconstruct }?.let { id ->
                                    {
                                        sourceId = id
                                        sourceName = solar.lastManualTrialName ?: "solar-trial.ser"
                                        selectTab(SolarTab.RECONSTRUCT)
                                    }
                                }
                            ),
                            cameraConnected = camera.connected,
                            paused = camera.previewPaused,
                            hasPreview = hasPreview,
                            recording = camera.recording.active,
                            finalizing = camera.recording.finalizing,
                            mountAvailable = mount.canWrite && mount.canManualMove && solar.details.canSolarSweep,
                            trackingRate = mount.selectedTrackingRate,
                            rate = rate,
                            mountBusy = mount.busy,
                            motionActive = mount.moving || solar.manualDirection != null || mount.precisionGotoActive,
                            stopping = mount.motion.equals("STOPPING", ignoreCase = true),
                            canSync = mount.canSync,
                            canSetTracking = mount.canTrack,
                            canSetSlewRate = mount.canSetSlewRate,
                            foreground = true, // CaptureMountPad also observes browser blur, pagehide and offline.
                            preview = { reset -> SolarRemotePreview(preview(), reset) },
                            positionMount = { _, raOnly, padModifier ->
                                CaptureMountPad(
                                    rate = rate,
                                    enabled = mount.canHoldManualMove,
                                    canStart = mount.canStartManualMove && solar.manualDirection == null,
                                    onMoveStart = { tasks.solarStartManualMove(it.name) },
                                    onMoveStop = { tasks.solarStopManualMove() },
                                    onRateChange = null,
                                    modifier = padModifier,
                                    raOnly = raOnly
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteSolarHistoryTab(solar: ObservatorySolarScanUi, tasks: ObservatoryTaskActions, reload: Int) {
    // Keep the selected list and its scroll position when the Host commits a change.
    var active by remember { mutableStateOf<List<SolarRunUi>?>(null) }
    var trash by remember { mutableStateOf<List<SolarRunUi>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(solar.historyRevision, reload) {
        loading = true
        val result = CompletableDeferred<Pair<List<SolarRunUi>, List<SolarRunUi>>>()
        tasks.solarHistory(emptyList()) { runs, deleted -> result.complete(runs to deleted) }
        // If a network or authorization error is reported, allow a retry from the header.
        withTimeoutOrNull(15_000) { result.await() }?.let { (runs, deleted) ->
            active = runs
            trash = deleted
        }
        loading = false
    }
    val current = active
    if (current == null) {
        if (loading) Text(stringResource(Res.string.media_loading), Modifier.padding(16.dp))
        return
    }
    SharedSolarHistoryTab(
        activeRuns = current, trashedRuns = trash, busy = solar.busy,
        historyUpdating = solar.historyUpdating || loading, historyMessage = solar.historyMessage,
        onUpdate = tasks::solarUpdateHistory,
        resultsDialog = { group, dismiss, onTrash ->
            val ids = group.map { it.id }
            var details by remember(ids, reload) { mutableStateOf<List<SolarRunUi>?>(null) }
            LaunchedEffect(ids, reload) {
                val loaded = CompletableDeferred<List<SolarRunUi>>()
                tasks.solarHistory(ids) { results, _ -> loaded.complete(results) }
                details = withTimeoutOrNull(15_000) { loaded.await() }
                if (details.isNullOrEmpty()) dismiss()
            }
            details?.let { records ->
                SharedSolarResultsDialog(records, dismiss, onTrash) {
                    dismiss()
                    tasks.solarDownload(it)
                }
            }
        }
    )
}

@Composable
private fun SolarRemotePreview(frame: ImageBitmap?, reset: Int) {
    if (frame == null) return
    var scale by remember(reset, frame.width, frame.height) { mutableFloatStateOf(1f) }
    var offset by remember(reset, frame.width, frame.height) { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 10f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Image(
        bitmap = frame, contentDescription = stringResource(Res.string.observatory_capture_preview),
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize().transformable(transform, canPan = { scale > 1f }).graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationX = offset.x
            translationY = offset.y
        }
    )
}
