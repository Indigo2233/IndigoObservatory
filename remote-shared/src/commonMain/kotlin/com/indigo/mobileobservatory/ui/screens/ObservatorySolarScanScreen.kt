@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class
)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.solar.SolarLegUi
import com.indigo.mobileobservatory.solar.SolarProductFileUi
import com.indigo.mobileobservatory.solar.SolarReconstructionSettings
import com.indigo.mobileobservatory.solar.SolarRunUi
import com.indigo.mobileobservatory.ui.components.*
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource

/**
 * The one solar scan page for Android local, Android remote and Web remote sessions.
 *
 * Page state and actions come from the active session. The local session supplies a
 * [SolarReconstructionUi] with its Rust preview/analysis; remote sessions use the
 * Host command adapter built below. Platform-only wake lock and bitmap rendering are
 * injected through small hooks.
 */
@Composable
fun ObservatorySolarScanScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    hasPreview: Boolean = state.preview != null,
    selectedTab: SolarTab = SolarTab.HARDWARE,
    onTabSelected: (SolarTab) -> Unit = {},
    onSelectPreview: (Boolean?) -> Unit = {},
    preview: @Composable () -> ImageBitmap? = { state.preview },
    foreground: Boolean = true,
    onBack: (() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    reconstruction: SolarReconstructionUi? = null,
    reconstructionActions: SolarReconstructionActions? = null,
    hardwarePreview: (@Composable (Int) -> Unit)? = null
) {
    val solar = state.solarScan
    val camera = state.camera
    val mount = state.mount
    val tasks = actions.tasks
    val back = onBack ?: actions.navigation::closePage
    val canScan = state.canControl && state.capabilities.solarScan
    if (!canScan) {
        Column(modifier.fillMaxSize()) {
            ObservatorySubpageHeader(
                title = stringResource(Res.string.observatory_tool_solar_scan),
                onBack = back,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
            ObservatoryNotice(
                title = stringResource(Res.string.observatory_read_only),
                body = state.control.reason ?: stringResource(Res.string.observatory_read_only),
                tone = NoticeTone.WARNING
            )
        }
        return
    }
    val remoteReconstruction = rememberRemoteSolarReconstruction(state, actions)
    val reconUi = reconstruction ?: remoteReconstruction.ui
    val reconActions = reconstructionActions ?: remoteReconstruction.actions
    // All private IDs and modal state expire with the control grant.
    key(mount.sessionId, mount.controlEpoch) {
        val tabs = SolarTab.entries.filter { it != SolarTab.HISTORY || solar.supportsHistory }
        var selected by rememberSaveable(selectedTab) { mutableStateOf(selectedTab) }
        fun selectTab(next: SolarTab) {
            selected = next
            onTabSelected(next)
        }
        var demo by rememberSaveable { mutableStateOf<SolarDemoPhase?>(null) }
        var reload by remember { mutableIntStateOf(0) }
        val tabStates = rememberSaveableStateHolder()
        val locked = solar.hardwareActive || solar.manualTrialPreparing
        val tab = if (locked || selected !in tabs) SolarTab.HARDWARE else selected
        LaunchedEffect(locked, selectedTab, tabs) {
            if (locked) {
                selectTab(SolarTab.HARDWARE)
                demo = null
            }
        }
        val leave: () -> Unit = when {
            solar.hardwareActive -> tasks::solarCancelHardware
            solar.manualTrialPreparing -> tasks::solarLeaveManualPreparation
            demo != null -> ({ demo = if (demo == SolarDemoPhase.READY) null else SolarDemoPhase.READY })
            else -> back
        }
        ObservatoryPopupBackHandler(enabled = locked || demo != null, onBack = leave)
        Column(modifier.fillMaxSize()) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(Res.string.observatory_tool_solar_scan)) },
                        navigationIcon = {
                            IconButton(onClick = leave) {
                                Icon(Icons.Default.ArrowBack, stringResource(Res.string.back))
                            }
                        },
                        actions = {
                            if (onRefresh != null || tab == SolarTab.HISTORY) {
                                val enabled = if (onRefresh != null) !solar.busy
                                else !solar.historyUpdating && !solar.busy
                                IconButton(
                                    onClick = {
                                        if (onRefresh != null) onRefresh()
                                        if (tab == SolarTab.HISTORY) reload++
                                    },
                                    enabled = enabled
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        stringResource(Res.string.solar_scan_refresh)
                                    )
                                }
                            }
                        }
                    )
                }
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    SharedSolarTabs(tab, tabs, locked) { next ->
                        if (next != SolarTab.HARDWARE) demo = null
                        selectTab(next)
                    }
                    tabStates.SaveableStateProvider(tab.name) {
                        when (tab) {
                            SolarTab.HARDWARE -> SolarHardwarePage(
                                state = state,
                                actions = actions,
                                foreground = foreground,
                                hasPreview = hasPreview,
                                preview = preview,
                                hardwarePreview = hardwarePreview,
                                demo = demo,
                                onDemoChange = { demo = it },
                                onSelectPreview = onSelectPreview,
                                onSelectTab = ::selectTab,
                                onReconstruct = { source ->
                                    reconActions.selectSource(source)
                                    selectTab(SolarTab.RECONSTRUCT)
                                }
                            )
                            SolarTab.RECONSTRUCT -> SolarReconstructionHost(
                                ui = reconUi,
                                actions = reconActions
                            )
                            SolarTab.HISTORY -> SolarHistoryPage(
                                solar = solar,
                                tasks = tasks,
                                reload = reload
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SolarHardwarePage(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    foreground: Boolean,
    hasPreview: Boolean,
    preview: @Composable () -> ImageBitmap?,
    hardwarePreview: (@Composable (Int) -> Unit)?,
    demo: SolarDemoPhase?,
    onDemoChange: (SolarDemoPhase?) -> Unit,
    onSelectPreview: (Boolean?) -> Unit,
    onSelectTab: (SolarTab) -> Unit,
    onReconstruct: (SolarSourceOptionUi) -> Unit
) {
    val solar = state.solarScan
    val camera = state.camera
    val mount = state.mount
    val tasks = actions.tasks
    val rate = MountSlewRate.entries.firstOrNull { it.name == mount.slewRate }
        ?: MountSlewRate.RATE_MAX
    val locked = solar.hardwareActive || solar.manualTrialPreparing
    val activeDemo = demo
    if (activeDemo != null && !locked) {
        SharedSolarDemo(activeDemo, { onDemoChange(it) }, { onDemoChange(null) }, foreground)
        return
    }
    DisposableEffect(Unit) {
        // Slit monitoring always uses the live camera, even if the host is displaying a stack.
        onSelectPreview(false)
        onDispose {
            tasks.solarStopManualMove()
            onSelectPreview(null)
        }
    }
    val mountAvailable = mount.canWrite && mount.canManualMove && solar.details.canSolarSweep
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
            onRepeat = { count, deleteSer -> tasks.solarStartReciprocating(count, deleteSer) },
            onLeavePreparation = tasks::solarLeaveManualPreparation,
            onToggleDemo = { onDemoChange(SolarDemoPhase.READY) },
            onHistory = if (solar.supportsHistory) ({ onSelectTab(SolarTab.HISTORY) }) else null,
            onReconstruct = solar.lastManualTrialFileId
                ?.takeIf { solar.supportsReconstruct && !locked }?.let { id ->
                    {
                        onReconstruct(
                            SolarSourceOptionUi(
                                id = id,
                                name = solar.lastManualTrialName ?: "solar-trial.ser"
                            )
                        )
                    }
                }
        ),
        cameraConnected = camera.connected,
        paused = camera.previewPaused,
        hasPreview = hasPreview,
        recording = camera.recording.active,
        finalizing = camera.recording.finalizing,
        mountAvailable = mountAvailable,
        trackingRate = mount.selectedTrackingRate,
        rate = rate,
        mountBusy = mount.busy,
        motionActive = mount.moving || solar.manualDirection != null || mount.precisionGotoActive,
        stopping = mount.motion.equals("STOPPING", ignoreCase = true),
        canSync = mount.canSync,
        canSetTracking = mount.canTrack,
        canSetSlewRate = mount.canSetSlewRate,
        foreground = foreground,
        preview = { reset ->
            if (hardwarePreview != null) hardwarePreview(reset)
            else SolarRemotePreview(preview(), reset)
        },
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

@Composable
private fun SolarHistoryPage(
    solar: com.indigo.mobileobservatory.ui.model.ObservatorySolarScanUi,
    tasks: com.indigo.mobileobservatory.ui.model.ObservatoryTaskActions,
    reload: Int
) {
    // Keep the selected list and its scroll position when the Host commits a change.
    var active by remember { mutableStateOf<List<SolarRunUi>?>(null) }
    var trash by remember { mutableStateOf<List<SolarRunUi>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(solar.historyRevision, reload) {
        loading = true
        val result = CompletableDeferred<Pair<List<SolarRunUi>, List<SolarRunUi>>>()
        tasks.solarHistory(emptyList()) { runs, deleted -> result.complete(runs to deleted) }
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
        activeRuns = current,
        trashedRuns = trash,
        busy = solar.busy,
        historyUpdating = solar.historyUpdating || loading,
        historyMessage = solar.historyMessage,
        onUpdate = tasks::solarUpdateHistory,
        resultsDialog = { group, dismiss, onTrash ->
            val ids = group.map { it.id }
            var details by remember(ids, reload, solar.historyRevision) {
                mutableStateOf<List<SolarRunUi>?>(null)
            }
            LaunchedEffect(ids, reload, solar.historyRevision) {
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
    var scale by remember(reset, frame.width, frame.height) { mutableStateOf(1f) }
    var offset by remember(reset, frame.width, frame.height) { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 10f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Image(
        bitmap = frame,
        contentDescription = stringResource(Res.string.observatory_capture_preview),
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize().transformable(transform, canPan = { scale > 1f }).graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationX = offset.x
            translationY = offset.y
        }
    )
}

private class RemoteSolarReconstructionBinding(
    val ui: SolarReconstructionUi,
    val actions: SolarReconstructionActions
)

@Composable
private fun rememberRemoteSolarReconstruction(
    state: ObservatorySessionUi,
    actions: ObservatoryActions
): RemoteSolarReconstructionBinding {
    val tasks = actions.tasks
    var page by remember(state.mount.sessionId, state.mount.controlEpoch) {
        mutableStateOf(ObservatoryMediaUi())
    }
    var settings by remember(state.mount.sessionId, state.mount.controlEpoch) {
        mutableStateOf(SolarReconstructionSettings())
    }
    var selectedSourceId by rememberSaveable(state.mount.sessionId, state.mount.controlEpoch) {
        mutableStateOf<String?>(null)
    }
    var selectedSourceName by rememberSaveable(state.mount.sessionId, state.mount.controlEpoch) {
        mutableStateOf<String?>(null)
    }
    var flatId by rememberSaveable(state.mount.sessionId, state.mount.controlEpoch) {
        mutableStateOf<String?>(null)
    }
    var flatName by rememberSaveable(state.mount.sessionId, state.mount.controlEpoch) {
        mutableStateOf<String?>(null)
    }
    var reload by remember(state.mount.sessionId, state.mount.controlEpoch) { mutableIntStateOf(0) }
    LaunchedEffect(tasks, state.mount.controlEpoch, reload) {
        if (state.canControl) {
            page = page.copy(loading = true, error = null)
            page = tasks.solarRecordings()
        }
    }
    LaunchedEffect(settings.flat.synthetic) {
        if (settings.flat.synthetic) {
            flatId = null
            flatName = null
        }
    }
    val sources = remember(page.items) {
        page.items
            .filter { it.kind.equals("SER", true) || it.kind.equals("PSER", true) }
            .map { item ->
                SolarSourceOptionUi(
                    id = item.id,
                    name = item.name,
                    detail = formatSolarFileSize(item.sizeBytes)
                )
            }
    }
    val products = state.solarScan.lastProducts.orEmpty()
    val results = remember(products, selectedSourceName) {
        products.takeIf { it.isNotEmpty() }?.let { files ->
            listOf(
                SolarRunUi(
                    id = "solar-host-result",
                    batchId = null,
                    title = selectedSourceName ?: "",
                    date = "",
                    legs = listOf(SolarLegUi(number = 0, recordingFrames = 0, files = files))
                )
            )
        }
    }
    val restartKey = state.mount.sessionId to state.mount.controlEpoch
    val reconstructionActions = remember(tasks, state.canControl, restartKey) {
        object : SolarReconstructionActions {
            override fun refreshSources() {
                reload++
            }

            override fun selectSource(source: SolarSourceOptionUi) {
                selectedSourceId = source.id
                selectedSourceName = source.name
            }

            override fun analyze(seed: SolarLineSelectionUi?) = Unit

            override fun updateSettings(
                transform: (SolarReconstructionSettings) -> SolarReconstructionSettings
            ) {
                settings = transform(settings)
            }

            override fun selectPhysicalFlat(source: SolarSourceOptionUi?) {
                flatId = source?.id
                flatName = source?.name
            }

            override fun reconstruct() {
                val sourceId = selectedSourceId ?: return
                val sanitized = settings.copy(flat = settings.flat.copy(physicalSourcePath = null))
                tasks.solarReconstruct(
                    sourceId = sourceId,
                    settings = sanitized,
                    flatId = if (settings.flat.synthetic) null else flatId
                )
            }

            override fun cancel() {
                tasks.solarCancel()
            }

            override fun openProduct(product: SolarProductFileUi) {
                tasks.solarDownload(product)
            }
        }
    }
    val ui = SolarReconstructionUi(
        busy = state.solarScan.busy && !state.solarScan.hardwareActive,
        progress = state.solarScan.progress.toFloat(),
        phase = state.solarScan.phase,
        message = state.solarScan.message,
        sources = sources,
        sourcesLoading = page.loading,
        sourcesError = page.error,
        selectedSourceId = selectedSourceId,
        selectedSourceName = selectedSourceName,
        preview = null,
        sourceWidth = 0,
        sourceHeight = 0,
        analysis = null,
        settings = settings,
        results = results,
        downloadingFileId = state.media.transfer?.itemId,
        selectedFlatId = flatId,
        physicalFlatName = flatName,
        canControl = state.canControl,
        supportsReconstruct = state.solarScan.supportsReconstruct,
        requiresPreview = false,
        supportsAnalysis = false
    )
    return RemoteSolarReconstructionBinding(ui, reconstructionActions)
}
