package com.indigo.mobileobservatory.ui.screens

import android.graphics.Bitmap
import android.view.View
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.mount.MountTrackingRate
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteCommand
import com.indigo.mobileobservatory.remote.RemoteFileEntry
import com.indigo.mobileobservatory.solar.SOLAR_REPEAT_SWEEP_COUNTS
import com.indigo.mobileobservatory.solar.SolarLineSeed
import com.indigo.mobileobservatory.solar.SolarOutputProduct
import com.indigo.mobileobservatory.solar.SolarReconstructionSettings
import com.indigo.mobileobservatory.solar.SolarReconstructionSettingsCodec
import com.indigo.mobileobservatory.solar.SolarScanPhase
import com.indigo.mobileobservatory.solar.SolarScanTaskRecord
import com.indigo.mobileobservatory.solar.SolarSlitMode
import com.indigo.mobileobservatory.solar.SolarTrialDetails
import com.indigo.mobileobservatory.solar.SolarTrialUi
import com.indigo.mobileobservatory.ui.components.LivePreview
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraUi
import com.indigo.mobileobservatory.ui.model.ObservatoryCapabilities
import com.indigo.mobileobservatory.ui.model.ObservatoryControlUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRecordingUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatorySolarScanUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTaskActions
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.ui.viewmodel.SolarHardwareViewState
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanUiState
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanViewModel
import com.indigo.mobileobservatory.ui.viewmodel.remoteSolarHardwareState
import com.indigo.mobileobservatory.ui.viewmodel.toSolarHardwareViewState
import com.indigo.mobileobservatory.util.ImageUtils
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun isSolarSourceBusy(selected: File?, recording: File?): Boolean =
    selected != null && recording != null && selected.absoluteFile == recording.absoluteFile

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
    val hardwareState = remember(
        remoteActive, remoteState.host.solarScan, remoteState.mount.canSolarSweep,
        localState, localTrials
    ) {
        if (remoteActive) remoteSolarHardwareState(remoteState)
        else localState.toSolarHardwareViewState(localTrials)
    }
    val previewFrame by camera.capturePreviewFrame.collectAsStateWithLifecycle()
    val cameraPreview = previewFrame?.bitmap
    val roi by camera.roi.collectAsStateWithLifecycle()
    val cameraRate by camera.mountSlewRate.collectAsStateWithLifecycle()
    val motion by camera.mountMotionState.collectAsStateWithLifecycle()
    val mountBusy by camera.mountBusy.collectAsStateWithLifecycle()
    val cameraTrackingRate by camera.mountTrackingRate.collectAsStateWithLifecycle()
    val cameraConnection by camera.connectionState.collectAsStateWithLifecycle()
    val mountConnection by camera.mountConnectionState.collectAsStateWithLifecycle()
    val mountCapabilities by camera.mountPointingCapabilities.collectAsStateWithLifecycle()
    val paused by camera.previewPaused.collectAsStateWithLifecycle()
    val recording by camera.isRecording.collectAsStateWithLifecycle()
    val finalizing by camera.recordingFinalizing.collectAsStateWithLifecycle()
    val foreground = rememberPageForeground()
    val scope = rememberCoroutineScope()
    val latestOpenResult = rememberUpdatedState(onOpenResult)
    val localCanSweep = camera.canSolarSweep
    val canSolarSweep = if (remoteActive) remoteState.mount.canSolarSweep else localCanSweep
    val previewBitmap = cameraPreview?.asImageBitmap()
    val solarState = remember(
        hardwareState, canSolarSweep, localState.runs, localState.historyRevision,
        localState.historyUpdating, localState.historyMessage,
        remoteState.host.solarScan, remoteActive, previewBitmap
    ) {
        ObservatorySessionUi(
            phase = ObservatorySessionPhase.CONNECTED,
            role = ObservatoryRole.HOST,
            control = ObservatoryControlUi(role = ObservatoryRole.HOST, isController = true),
            capabilities = ObservatoryCapabilities(
                filesDownload = false,
                imageEdit = true,
                postStack = true,
                solarScan = true
            ),
            camera = ObservatoryCameraUi(
                connected = cameraConnection is ConnectionState.Connected,
                previewPaused = paused,
                recording = ObservatoryRecordingUi(
                    active = recording,
                    finalizing = finalizing,
                    frameCount = camera.recordingFrameCount.value
                )
            ),
            mount = ObservatoryMountUi(
                connected = mountConnection is MountConnectionState.Connected,
                authorized = true,
                readOnly = false,
                moving = motion.isActive,
                motion = if (motion.isStopping) "STOPPING" else motion.type.name,
                trackingEnabled = cameraTrackingRate?.let { true },
                trackingRate = cameraTrackingRate?.name,
                slewRate = cameraRate.name,
                busy = mountBusy,
                canManualMove = mountCapabilities.manualMove,
                canSync = mountCapabilities.sync,
                canSetSlewRate = true,
                canTrack = true
            ),
            solarScan = hardwareState.toObservatorySolarScanUi(
                canSolarSweep = canSolarSweep,
                lastFileId = if (remoteActive) hardwareState.lastManualTrialFileId
                else hardwareState.lastManualTrialFile?.absolutePath,
                lastName = if (remoteActive) hardwareState.lastManualTrialName
                else hardwareState.lastManualTrialFile?.name,
                hasRuns = if (remoteActive) hardwareState.hasRuns else localState.runs.isNotEmpty(),
                supportsReconstruct = !remoteActive || "solar.reconstruct" in remoteState.capabilities,
                supportsHistory = !remoteActive,
                historyUpdating = localState.historyUpdating,
                historyRevision = localState.historyRevision,
                historyMessage = localState.historyMessage,
                lastProducts = if (remoteActive) remoteState.host.solarScan.lastReconstruction?.files
                    ?.map {
                        com.indigo.mobileobservatory.solar.SolarProductFileUi(
                            fileId = it.fileId, name = it.name, product = it.product,
                            scope = it.scope, kind = it.kind, size = it.size,
                            modifiedMs = it.modifiedMs
                        )
                    } else null
            ),
            preview = previewBitmap
        )
    }
    val actions = remember(viewModel, camera, remoteActive, scope) {
        val client = camera.remoteClient
        val solarHold = arrayOfNulls<String>(1)
        val tasks = object : ObservatoryTaskActions {
            override fun solarSetSlitMode(mode: String) {
                if (remoteActive) client.submit(RemoteCommand.SolarSetSlitMode(mode))
                else runCatching { SolarSlitMode.valueOf(mode.uppercase()) }.getOrNull()
                    ?.let(viewModel::setSlitMode)
            }

            override fun solarStartTrial(direction: String) {
                val dir = runCatching { MountDirection.valueOf(direction.uppercase()) }.getOrNull()
                    ?: return
                if (remoteActive) client.submit(RemoteCommand.SolarStartTrial(dir.name))
                else viewModel.startTrial(camera, dir)
            }

            override fun solarCenter() {
                if (remoteActive) client.submit(RemoteCommand.SolarCenterSun)
                else viewModel.centerSun(camera)
            }

            override fun solarReconstruct(
                sourceId: String,
                settings: SolarReconstructionSettings,
                flatId: String?
            ) {
                if (remoteActive) {
                    client.submit(RemoteCommand.SolarReconstruct(
                        fileId = sourceId,
                        settingsJson = SolarReconstructionSettingsCodec.encode(settings).toString(),
                        flatFileId = flatId
                    ))
                }
            }

            override suspend fun solarRecordings(): ObservatoryMediaUi {
                if (!remoteActive) return ObservatoryMediaUi()
                val before = client.fileList.value
                client.refreshFileList("recordings", "", 0, 200)
                val after = withTimeoutOrNull(3_000) {
                    client.fileList.first { it.loaded && !it.loading && it !== before }
                } ?: client.fileList.value
                return ObservatoryMediaUi(
                    loading = after.loading,
                    loaded = after.loaded,
                    error = after.error,
                    category = com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory.VIDEOS,
                    items = after.files
                        .filter { it.kind.equals("SER", true) || it.kind.equals("PSER", true) }
                        .map {
                            ObservatoryMediaItem(
                                id = it.id, name = it.name, kind = it.kind,
                                sizeBytes = it.size, modifiedMs = it.modifiedMs, scope = it.scope
                            )
                        }
                )
            }

            override fun solarDownload(file: com.indigo.mobileobservatory.solar.SolarProductFileUi) {
                if (remoteActive) {
                    scope.launch {
                        val entry = RemoteFileEntry(
                            id = file.fileId, name = file.name, relativePath = file.name,
                            scope = file.scope, kind = file.kind, size = file.size,
                            modifiedMs = file.modifiedMs
                        )
                        client.downloadFile(entry).onSuccess { latestOpenResult.value(it) }
                    }
                } else {
                    latestOpenResult.value(File(file.fileId))
                }
            }

            override fun solarHistory(
                ids: List<String>,
                onLoaded: (List<com.indigo.mobileobservatory.solar.SolarRunUi>,
                    List<com.indigo.mobileobservatory.solar.SolarRunUi>) -> Unit
            ) {
                val state = viewModel.state.value
                val active = state.runs.map { it.toSolarRunUi(detailed = ids.isNotEmpty()) }
                val trash = state.trashedRuns.map { it.toSolarRunUi(detailed = ids.isNotEmpty()) }
                if (ids.isEmpty()) onLoaded(active, trash)
                else {
                    val wanted = ids.toSet()
                    onLoaded(
                        active.filter { it.id in wanted } + trash.filter { it.id in wanted },
                        emptyList()
                    )
                }
            }

            override fun solarUpdateHistory(
                ids: List<String>,
                action: com.indigo.mobileobservatory.solar.SolarHistoryAction
            ) {
                viewModel.updateHistory(ids, action)
            }

            override fun solarCancel() {
                if (remoteActive) {
                    client.stopSolarManualMove()
                    client.submit(RemoteCommand.SolarCancel)
                } else viewModel.cancel()
            }

            override fun solarCancelHardware() {
                if (remoteActive) {
                    client.stopSolarManualMove()
                    client.submit(RemoteCommand.SolarCancelHardware)
                } else viewModel.cancelHardware()
            }

            override fun solarPrepareManualTrial() {
                if (remoteActive) client.submit(RemoteCommand.SolarPrepareManualTrial)
                else viewModel.prepareManualTrial()
            }

            override fun solarLeaveManualPreparation() {
                if (remoteActive) {
                    client.stopSolarManualMove()
                    client.submit(RemoteCommand.SolarLeaveManualPreparation)
                } else viewModel.leaveManualTrialPreparation()
            }

            override fun solarStartManualRecording() {
                if (remoteActive) client.submit(RemoteCommand.SolarStartManualRecording)
                else viewModel.startManualTrialRecording(camera)
            }

            override fun solarFinishManualTrial() {
                if (remoteActive) {
                    client.stopSolarManualMove()
                    client.submit(RemoteCommand.SolarFinishManualTrial)
                } else viewModel.finishManualTrial()
            }

            override fun solarFinishTrial() {
                if (remoteActive) client.submit(RemoteCommand.SolarFinishTrial)
                else viewModel.finishTrial()
            }

            override fun solarTestMountMotion(direction: String) {
                val dir = runCatching { MountDirection.valueOf(direction.uppercase()) }.getOrNull()
                    ?.takeIf { it == MountDirection.EAST || it == MountDirection.WEST } ?: return
                if (remoteActive) client.submit(RemoteCommand.SolarTestMountMotion(dir.name))
                else {
                    val testLocal = { direction: MountDirection ->
                        viewModel.testMountMotion(camera, direction)
                    }
                    testLocal(dir)
                }
            }

            override fun solarStartReciprocating(count: Int, deleteSerAfterReconstruction: Boolean) {
                if (remoteActive) {
                    client.submit(RemoteCommand.SolarStartReciprocating(count, deleteSerAfterReconstruction))
                } else {
                    viewModel.startReciprocating(camera, count, deleteSerAfterReconstruction)
                }
            }

            override fun solarStartManualMove(direction: String) {
                val dir = runCatching { MountDirection.valueOf(direction.uppercase()) }.getOrNull()
                    ?: return
                if (remoteActive) {
                    val scan = client.state.value.host.solarScan
                    client.startSolarManualMove(
                        dir,
                        scan.manualTrialPreparing || scan.manualTrialRecording
                    )
                } else {
                    val manual = viewModel.state.value.let {
                        it.manualTrialPreparing || it.manualTrialRecording
                    }
                    val token = "shared-solar-${System.nanoTime()}"
                    solarHold[0] = token
                    viewModel.holdTrialMove(camera, dir, token, manual)
                }
            }

            override fun solarStopManualMove() {
                if (remoteActive) {
                    client.stopSolarManualMove()
                } else {
                    solarHold[0]?.let { token ->
                        camera.releaseSolarManualMove(token)
                        camera.stopMountManualMove()
                    }
                    solarHold[0] = null
                }
            }
        }
        val mount = object : ObservatoryMountActions {
            override fun setTrackingRate(rate: String) {
                if (rate.equals("SOLAR", ignoreCase = true)) {
                    camera.setMountTrackingRate(MountTrackingRate.SOLAR)
                } else {
                    runCatching { MountTrackingRate.valueOf(rate.uppercase()) }.getOrNull()
                        ?.let(camera::setMountTrackingRate)
                }
            }

            override fun setSlewRate(rate: String) {
                runCatching { MountSlewRate.valueOf(rate.uppercase()) }.getOrNull()
                    ?.let(camera::setMountSlewRate)
            }
        }
        ObservatoryActions(tasks = tasks, mount = mount)
    }
    // Keep the screen awake while an active scan is running.
    val host = LocalView.current
    DisposableEffect(host, hardwareState.hardwareActive) {
        val previous = host.keepScreenOn
        if (hardwareState.hardwareActive) host.keepScreenOn = true
        onDispose { if (hardwareState.hardwareActive) host.keepScreenOn = previous }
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
    val reconstruction = if (!remoteActive) {
        localState.toSolarReconstructionUi(busySource)
    } else null
    val reconstructionActions = remember(viewModel, localState.selectedFile, remoteActive) {
        if (remoteActive) null
        else object : SolarReconstructionActions {
            override fun refreshSources() = viewModel.refresh()

            override fun selectSource(source: SolarSourceOptionUi) {
                viewModel.selectSource(File(source.id))
            }

            override fun analyze(seed: SolarLineSelectionUi?) {
                viewModel.analyzeSelected(seed?.let { SolarLineSeed(it.column, it.row) })
            }

            override fun updateSettings(
                transform: (SolarReconstructionSettings) -> SolarReconstructionSettings
            ) {
                viewModel.updateReconstruction(transform)
            }

            override fun selectPhysicalFlat(source: SolarSourceOptionUi?) {
                viewModel.updateReconstruction { settings ->
                    settings.copy(
                        flat = settings.flat.copy(
                            synthetic = if (source != null) false else settings.flat.synthetic,
                            physicalSourcePath = source?.id
                        )
                    )
                }
            }

            override fun reconstruct() = viewModel.reconstructSelected()

            override fun cancel() {
                val state = viewModel.state.value
                if (state.busy) viewModel.cancel()
            }

            override fun openProduct(product: com.indigo.mobileobservatory.solar.SolarProductFileUi) {
                latestOpenResult.value(File(product.fileId))
            }
        }
    }
    val initialTab = selectedTab ?: if (localState.selectedFile != null) SolarTab.RECONSTRUCT
    else SolarTab.HARDWARE
    val hardwarePreview: @Composable (Int) -> Unit = { reset ->
        LivePreview(
            bitmap = cameraPreview,
            proposedRoi = roi,
            sourceRoi = roi,
            resetTrigger = reset,
            modifier = Modifier.fillMaxSize(),
            backResetEnabled = foreground
        )
    }
    ObservatorySolarScanScreen(
        state = solarState,
        actions = actions,
        hasPreview = cameraPreview != null,
        selectedTab = initialTab,
        onTabSelected = onTabSelected,
        foreground = foreground,
        onBack = onBack,
        onRefresh = if (!remoteActive) viewModel::refresh else null,
        reconstruction = reconstruction,
        reconstructionActions = reconstructionActions,
        hardwarePreview = hardwarePreview
    )
}

private fun SolarHardwareViewState.toObservatorySolarScanUi(
    canSolarSweep: Boolean,
    lastFileId: String?,
    lastName: String?,
    hasRuns: Boolean,
    supportsReconstruct: Boolean,
    supportsHistory: Boolean,
    historyUpdating: Boolean,
    historyRevision: Long,
    historyMessage: String?,
    lastProducts: List<com.indigo.mobileobservatory.solar.SolarProductFileUi>?
): ObservatorySolarScanUi = ObservatorySolarScanUi(
    hardwareActive = hardwareActive,
    manualTrialPreparing = manualTrialPreparing,
    manualTrialRecording = manualTrialRecording,
    trialMoving = trialMoving,
    mountTesting = mountTesting,
    busy = busy,
    phase = phase.name,
    progress = progress.toDouble(),
    currentLeg = currentLeg,
    totalLegs = totalLegs,
    completedLegs = completedLegs,
    currentDirection = currentDirection?.name,
    slitMode = slitMode.name,
    message = message,
    weakFrames = weakFrames,
    hasRuns = hasRuns,
    lastManualTrialFileId = lastFileId,
    lastManualTrialName = lastName,
    supportsReconstruct = supportsReconstruct,
    supportsHistory = supportsHistory,
    historyUpdating = historyUpdating,
    historyRevision = historyRevision,
    historyMessage = historyMessage,
    lastProducts = lastProducts,
    details = SolarTrialDetails(
        canSolarSweep = canSolarSweep,
        trials = trials.map {
            SolarTrialUi(it.direction, it.motionMs, it.leftMargin, it.rightMargin)
        },
        appTimedSweep = appTimedSweep,
        appTimedRepeat = appTimedRepeat,
        slitTracking = slitTracking,
        slitHistory = slitHistory,
        paired = paired,
        slitModeBlocksRepeat = slitModeBlocksRepeat,
        returnExceedsTime = returnExceedsTime,
        pairOffsetWestArcsec = pairOffsetWestArcsec,
        pairOffsetNorthArcsec = pairOffsetNorthArcsec,
        hasRequiredDispersion = hasRequiredDispersion
    )
)

private fun SolarScanUiState.toSolarReconstructionUi(
    busySource: File?
): SolarReconstructionUi = SolarReconstructionUi(
    busy = busy,
    progress = progress,
    phase = phase.name,
    message = message,
    sources = files
        .filterNot { it.file.absoluteFile == busySource?.absoluteFile }
        .map {
            SolarSourceOptionUi(
                id = it.file.absolutePath,
                name = it.name,
                detail = ImageUtils.formatFileSize(it.size)
            )
        },
    selectedSourceId = selectedFile?.absolutePath,
    selectedSourceName = selectedFile?.name,
    selectedSourceBusy = isSolarSourceBusy(selectedFile, busySource),
    preview = preview?.asImageBitmap(),
    sourceWidth = sourceWidth,
    sourceHeight = sourceHeight,
    analysis = analysis?.let { value ->
        SolarAnalysisUi(
            traceRows = List(value.trace.width) { column -> value.trace.rowAt(column) },
            confidence = value.confidence,
            lineDepth = value.lineDepth,
            validColumns = value.validColumns
        )
    },
    settings = reconstructionSettings,
    results = lastReconstruction?.let { listOf(it.toSolarRunUi(detailed = true)) },
    selectedFlatId = reconstructionSettings.flat.physicalSourcePath,
    physicalFlatName = reconstructionSettings.flat.physicalSourcePath?.let { File(it).name },
    canControl = true,
    supportsReconstruct = true,
    requiresPreview = true,
    supportsAnalysis = true
)

private fun SolarScanTaskRecord.toSolarRunUi(detailed: Boolean) = com.indigo.mobileobservatory.solar.SolarRunUi(
    id = id,
    batchId = batchId,
    title = title,
    date = formatInstant(completedAtUtc ?: createdAtUtc),
    legs = legs.map { leg ->
        com.indigo.mobileobservatory.solar.SolarLegUi(
            number = leg.number,
            recordingFrames = leg.recordingFrames,
            coverage = leg.coverage,
            slitTracking = leg.slitTracking,
            slitReports = leg.slitReports,
            files = if (!detailed) emptyList() else SolarOutputProduct.entries.mapNotNull { product ->
                val path = leg.reconstruction?.pathFor(product) ?: return@mapNotNull null
                val file = File(path).takeIf(File::isFile) ?: return@mapNotNull null
                com.indigo.mobileobservatory.solar.SolarProductFileUi(path, file.name, product.name)
            }
        )
    }
)

@Composable
internal fun SpectrumPreview(
    state: SolarScanUiState,
    enabled: Boolean,
    modifier: Modifier = Modifier.fillMaxWidth().height(174.dp),
    onSelect: (SolarLineSeed) -> Unit
) {
    SolarSpectrumPreview(
        ui = state.toSolarReconstructionUi(null),
        enabled = enabled,
        modifier = modifier
    ) { selection ->
        onSelect(SolarLineSeed(selection.column, selection.row))
    }
}

internal fun formatInstant(value: String): String = runCatching {
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneId.systemDefault())
        .format(Instant.parse(value))
}.getOrDefault(value)
