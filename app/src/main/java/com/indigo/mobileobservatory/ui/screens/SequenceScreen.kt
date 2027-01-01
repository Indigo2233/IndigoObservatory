package com.indigo.mobileobservatory.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.astro.EquatorialEpoch
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.horizon.HorizonProfileRepository
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteSessionRole
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.hasCenterStep
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.catalog.validateSequence
import com.indigo.mobileobservatory.sequence.plannedFrames
import com.indigo.mobileobservatory.sequence.textField
import com.indigo.mobileobservatory.sequence.toNinaSequence
import com.indigo.mobileobservatory.sequence.tonightWindow
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraUi
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.components.ObservatoryFullHeightPage
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import org.json.JSONException

/**
 * Android local/legacy-remote session binding for the shared sequence page. File pickers,
 * notifications and the native runtime stay here; layout and copy come from commonMain.
 */
@Composable
fun SequenceScreen(
    viewModel: CameraViewModel,
    redNightMode: Boolean,
    onOpenGuiding: () -> Unit,
    onOpenAccessories: () -> Unit,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runtime = viewModel.sequenceRuntime
    val state by runtime.state.collectAsStateWithPageLifecycle()
    val mode by runtime.mode.collectAsStateWithPageLifecycle()
    val draft by runtime.draft.collectAsStateWithPageLifecycle()
    val document by runtime.document.collectAsStateWithPageLifecycle()
    val archive = runtime.archive.collectAsStateWithPageLifecycle()
    val historyInfo by remember(archive) {
        derivedStateOf { archive.value?.let { it.runId to it.frames.size } }
    }
    val autofocus by runtime.autofocus.collectAsStateWithPageLifecycle()
    val remainingDraft by runtime.remainingDraft.collectAsStateWithPageLifecycle()
    val unconfirmedExposure by runtime.unconfirmedExposure.collectAsStateWithPageLifecycle()
    val locked by runtime.locked.collectAsStateWithPageLifecycle()
    val showSavedDraft by runtime.showSavedDraft.collectAsStateWithPageLifecycle()
    val templateCatalog = rememberSequenceTemplateCatalog(runtime)

    val remote by viewModel.remoteClient.state.collectAsStateWithPageLifecycle()
    val remoteActive by viewModel.remoteSessionActive.collectAsStateWithPageLifecycle()
    val remoteRequiresSkip by viewModel.sequenceRequiresSkip.collectAsStateWithPageLifecycle()
    val requiresSkip = if (remoteActive) remoteRequiresSkip else runtime.control.requiresSkip
    val sensorTemp by viewModel.sensorTempTenths.collectAsStateWithPageLifecycle()
    val coolerOn by viewModel.coolerOn.collectAsStateWithPageLifecycle()
    val coordinates by viewModel.mountCoordinates.collectAsStateWithPageLifecycle()
    val site by viewModel.mountSite.collectAsStateWithPageLifecycle()
    val tracking by viewModel.mountTrackingEnabled.collectAsStateWithPageLifecycle()
    val guideRms by viewModel.guideTotalRmsPx.collectAsStateWithPageLifecycle()
    val guideRunning by viewModel.guideRunning.collectAsStateWithPageLifecycle()
    val filterWheelConnected by viewModel.filterWheelConnected.collectAsStateWithPageLifecycle()
    val filterNames by viewModel.filterWheelSlotNames.collectAsStateWithPageLifecycle()
    val skyTarget by viewModel.sequenceSkyPick.collectAsStateWithPageLifecycle()
    val connection by viewModel.connectionState.collectAsStateWithPageLifecycle()
    val mountConnection by viewModel.mountConnectionState.collectAsStateWithPageLifecycle()
    val eafConnected by viewModel.eafConnected.collectAsStateWithPageLifecycle()
    val coverConnected by viewModel.coverConnected.collectAsStateWithPageLifecycle()
    val calibratorMaxBrightness by viewModel.calibratorMaxBrightness.collectAsStateWithPageLifecycle()
    val heaterSupported by viewModel.heaterSupported.collectAsStateWithPageLifecycle()
    val heaterMaxLevel by viewModel.heaterMaxLevel.collectAsStateWithPageLifecycle()
    val rotatorConnected by viewModel.rotatorConnected.collectAsStateWithPageLifecycle()
    val sequenceSettings by viewModel.sequenceSettings.collectAsStateWithPageLifecycle()
    val guideConnection by viewModel.guideConnectionState.collectAsStateWithPageLifecycle()
    val coolingInfo by viewModel.coolingInfo.collectAsStateWithPageLifecycle()
    val usbBandwidthRange by viewModel.usbBandwidthRange.collectAsStateWithPageLifecycle()
    val virtualStatus by viewModel.virtualSequenceStatus.collectAsStateWithPageLifecycle()
    val autofocusProgress by viewModel.autofocusProgress.collectAsStateWithPageLifecycle()

    val fileErrorText = stringResource(R.string.sequence_file_error)
    val fileImportedText = stringResource(R.string.sequence_file_imported)
    val fileExportedText = stringResource(R.string.sequence_file_exported)
    val fileSharedText = stringResource(R.string.sequence_file_shared)
    val shareTitle = stringResource(R.string.sequence_share_file)
    var fileMessage by remember { mutableStateOf<String?>(null) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var pendingImportOverwrite by remember { mutableStateOf<PendingAndroidSequenceImport?>(null) }
    var checkingRecovery by remember(runtime) { mutableStateOf(true) }
    var editorRequest by remember { mutableIntStateOf(0) }

    fun runImport(name: String?, json: String) {
        scope.launch {
            val result = runCatching {
                val savedName = suspendCancellableCoroutine<Result<String>> { continuation ->
                    try {
                        runtime.importJson(name, json) { importResult ->
                            if (continuation.isActive) continuation.resume(importResult)
                        }
                    } catch (failure: Throwable) {
                        if (continuation.isActive) continuation.resume(Result.failure(failure))
                    }
                }.getOrThrow()
                editorRequest++
                savedName.ifBlank { name ?: runtime.suggestedFileName() }
            }
            fileMessage = result.fold(
                onSuccess = { fileImportedText.format(it) },
                onFailure = { fileErrorText.format(it.message.orEmpty()) }
            )
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (!runtime.running() && !runtime.locked.value) {
            scope.launch {
                val prepared = runCatching {
                    val name = withContext(Dispatchers.IO) { sequenceDisplayName(context, uri) ?: uri.lastPathSegment }
                    val json = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            input.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        } ?: error("open")
                    }
                    val stem = runtime.resolveImportTemplateStem(name, json)
                    Triple(name, stem, json)
                }
                prepared.fold(
                    onSuccess = { (name, stem, json) ->
                        // The displayed list may still be loading after returning from the picker.
                        val existing = withContext(Dispatchers.IO) { runtime.templateNames() }
                        if (existing.any { it.equals(stem, ignoreCase = true) }) {
                            pendingImportOverwrite = PendingAndroidSequenceImport(name, stem, json)
                        } else {
                            runImport(name, json)
                        }
                    },
                    onFailure = { fileErrorText.format(it.message.orEmpty()) }
                )
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val json = pendingExportJson
        pendingExportJson = null
        if (uri == null || json == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("open")
                }
            }
            fileMessage = result.fold(
                onSuccess = { fileExportedText },
                onFailure = { fileErrorText.format(it.message.orEmpty()) }
            )
        }
    }

    LaunchedEffect(runtime) {
        try {
            runtime.restoreInterruptedSession()
        } catch (error: IOException) {
            fileMessage = fileErrorText.format(error.message.orEmpty())
        } catch (error: JSONException) {
            fileMessage = fileErrorText.format(error.message.orEmpty())
        } catch (error: IllegalArgumentException) {
            fileMessage = fileErrorText.format(error.message.orEmpty())
        } finally {
            checkingRecovery = false
        }
    }
    LaunchedEffect(showSavedDraft) {
        if (showSavedDraft) {
            editorRequest++
            runtime.savedDraftShown()
        }
    }

    val canControl = !remote.isRemoteActive ||
        (remote.phase == RemoteClientPhase.CONNECTED && remote.role == RemoteSessionRole.CONTROL && remote.isController)
    val running = state.phase == SequencePhase.Running || state.phase == SequencePhase.Paused
    val realHardware = SequenceHardwareSnapshot(
        cameraConnected = connection is ConnectionState.Connected,
        coolingCapable = coolingInfo != null,
        usbBandwidthCapable = usbBandwidthRange != null,
        dewHeater = heaterSupported && heaterMaxLevel > 0,
        filterWheelConnected = filterWheelConnected,
        focuserConnected = eafConnected,
        guiderConnected = guideConnection is ConnectionState.Connected,
        mountConnected = mountConnection is MountConnectionState.Connected,
        coverConnected = coverConnected,
        rotatorConnected = rotatorConnected,
        flatPanelConnected = coverConnected && calibratorMaxBrightness > 0,
        filterNames = filterNames.filter { it.isNotBlank() }
    )
    val hardware = viewModel.virtualSequenceHardwareSnapshot ?: realHardware
    fun liveHardware(): SequenceHardwareSnapshot = viewModel.virtualSequenceHardwareSnapshot
        ?: SequenceHardwareSnapshot(
            cameraConnected = viewModel.connectionState.value is ConnectionState.Connected,
            coolingCapable = viewModel.coolingInfo.value != null,
            usbBandwidthCapable = viewModel.usbBandwidthRange.value != null,
            dewHeater = viewModel.heaterSupported.value && viewModel.heaterMaxLevel.value > 0,
            filterWheelConnected = viewModel.filterWheelConnected.value,
            focuserConnected = viewModel.eafConnected.value,
            guiderConnected = viewModel.guideConnectionState.value is ConnectionState.Connected,
            mountConnected = viewModel.mountConnectionState.value is MountConnectionState.Connected,
            coverConnected = viewModel.coverConnected.value,
            rotatorConnected = viewModel.rotatorConnected.value,
            flatPanelConnected = viewModel.coverConnected.value && viewModel.calibratorMaxBrightness.value > 0,
            filterNames = viewModel.filterWheelSlotNames.value.filter { it.isNotBlank() }
        )
    val displayCoordinates = virtualStatus?.let { MountCoordinates(it.raHours, it.decDeg) } ?: coordinates
    val displayTracking = virtualStatus?.tracking ?: tracking
    val displaySensorTemp = virtualStatus?.sensorTemperatureTenths ?: sensorTemp
    val displayCoolerOn = virtualStatus?.coolerOn ?: coolerOn
    val displayGuideRms = virtualStatus?.guideRmsPx ?: guideRms
    val displayGuideRunning = virtualStatus?.guiding ?: guideRunning
    val displayFilterNames = viewModel.virtualSequenceHardwareSnapshot?.filterNames ?: filterNames
    val pointing = remember(displayCoordinates, virtualStatus != null) {
        displayCoordinates?.let { value ->
            if (virtualStatus != null) value else {
                val converted = EquatorialEpoch.jnowToJ2000(EquatorialCoordinates(value.raHours * 15.0, value.decDeg))
                MountCoordinates((converted.raDeg / 15.0).mod(24.0), converted.decDeg)
            }
        }
    }
    val activeHorizon by remember(context) {
        HorizonProfileRepository.shared(context)
    }.activeProfile.collectAsState()
    val altitudeCurves = remember(
        draft.raHours,
        draft.decDegrees,
        site?.latitudeDeg,
        site?.longitudeDeg,
        activeHorizon
    ) {
        if (site != null) {
            sequenceAltitudeCurves(
                raHours = draft.raHours,
                decDegrees = draft.decDegrees,
                latitudeDeg = site!!.latitudeDeg,
                longitudeDeg = site!!.longitudeDeg,
                horizonProfile = activeHorizon,
                window = tonightWindow(Instant.now())
            )
        } else {
            SequenceAltitudeCurves()
        }
    }
    val advancedBinding = rememberRuntimeAdvancedBinding(
        runtime = runtime,
        enabled = canControl,
        hardware = hardware,
        latitudeDeg = site?.latitudeDeg,
        longitudeDeg = site?.longitudeDeg,
        catalog = templateCatalog,
        onFileError = { error -> fileMessage = fileErrorText.format(error.message.orEmpty()) }
    )
    val plannedFrameCount = remember(mode, draft, document, advancedBinding.ui?.generation) {
        if (mode == SequenceEditorMode.Simple) draft.plannedFrames() else document?.plannedFrames()
    }
    val virtualUi = virtualStatus?.let { status ->
        SequenceVirtualStatusUi(
            dewHeaterOn = status.dewHeaterOn,
            usbLimit = status.usbLimit,
            flatLightOn = status.flatLightOn,
            flatBrightness = status.flatBrightness,
            lastCoolingDurationMinutes = status.lastCoolingDurationMinutes,
            lastWarmingDurationMinutes = status.lastWarmingDurationMinutes,
            guideForceCalibration = status.guideForceCalibration
        )
    }
    val workspaceUi = SequenceWorkspaceUi(
        canControl = canControl,
        phase = state.phase.name.lowercase(),
        message = state.message,
        statusTitle = state.currentClassName?.let { sequenceCommandTitle(it) }.orEmpty(),
        framesDone = state.framesDone,
        plannedFrames = plannedFrameCount,
        mode = if (mode == SequenceEditorMode.Simple) "simple" else "advanced",
        draft = draft,
        simpleDirty = false,
        simpleConflict = false,
        simpleSaveEnabled = false,
        simpleValid = true,
        canStart = canControl && !checkingRecovery && !running &&
            (mode != SequenceEditorMode.Simple || draft.plannedFrames() > 0 || draft.hasCenterStep()),
        confirmStart = false,
        title = draft.title,
        planTitle = document?.textField("Name") ?: draft.title,
        overviewComplete = true,
        revision = null,
        locked = locked,
        requiresSkip = requiresSkip,
        applying = false,
        templates = templateCatalog.templates,
        setTemplates = templateCatalog.setTemplates,
        savedTargets = templateCatalog.savedTargets,
        showEditTemplates = false,
        skyTarget = skyTarget,
        hardware = hardware,
        mount = ObservatoryMountUi(
            connected = mountConnection is MountConnectionState.Connected,
            raHours = displayCoordinates?.raHours,
            decDegrees = displayCoordinates?.decDeg,
            trackingEnabled = displayTracking,
            siteLatitudeDeg = site?.latitudeDeg,
            siteLongitudeDeg = site?.longitudeDeg
        ),
        camera = ObservatoryCameraUi(
            connected = connection is ConnectionState.Connected,
            sensorTempC = displaySensorTemp / 10.0,
            coolerOn = displayCoolerOn,
            coolingSupported = coolingInfo != null,
            usbBandwidthRange = usbBandwidthRange
        ),
        guide = ObservatoryGuideUi(
            connected = guideConnection is ConnectionState.Connected,
            running = displayGuideRunning,
            totalRmsPx = displayGuideRms.toDouble()
        ),
        filters = displayFilterNames.filter { it.isNotBlank() },
        siteLatitudeDeg = site?.latitudeDeg,
        siteLongitudeDeg = site?.longitudeDeg,
        pointingRaHours = pointing?.raHours,
        pointingDecDeg = pointing?.decDeg,
        history = if (remoteActive || remote.isRemoteActive) null else remember(runtime, historyInfo) {
            historyInfo?.let { (runId, total) ->
                AndroidSequenceHistory(runtime, runId, total, archive, viewModel::cameraPreviewSettings)
            }
        },
        autofocus = if (remoteActive || remote.isRemoteActive) emptyList() else autofocus,
        altitudeCurve = altitudeCurves.altitude,
        horizonCurve = altitudeCurves.horizon,
        virtualStatus = virtualUi,
        remainingDraft = remainingDraft,
        unconfirmedExposure = unconfirmedExposure,
        checkingRecovery = checkingRecovery,
        redNightMode = redNightMode,
        fileMessage = fileMessage,
        executionReady = !autofocusProgress.running,
        confirmTemplateLoad = false,
        advancedSupported = true,
        advanced = advancedBinding.ui,
        sessionKey = if (remote.isRemoteActive) {
            listOfNotNull(remote.hostAddress, remote.role?.name).joinToString("|")
        } else "android-local",
        controlEpoch = if (remote.isRemoteActive) remote.controlEpoch else 0L,
        openEditorRequest = editorRequest
    )
    val workspaceGuard = workspaceUi.actionGuard()

    fun canControlLive(): Boolean {
        val live = viewModel.remoteClient.state.value
        return !live.isRemoteActive ||
            (live.phase == RemoteClientPhase.CONNECTED &&
                live.role == RemoteSessionRole.CONTROL && live.isController)
    }
    fun requestStart(confirmRestart: Boolean, guard: SequenceActionGuard): SequenceStartDecision {
        if (!canControlLive() || guard != workspaceGuard || !guard.startableFor(workspaceUi) ||
            runtime.running() || runtime.locked.value || checkingRecovery ||
            viewModel.sequenceStartBlockedByAutofocus() || guard.hardware != liveHardware() ||
            runtime.mode.value.name.lowercase() != guard.mode ||
            (runtime.mode.value == SequenceEditorMode.Simple && runtime.draft.value != guard.draft)
        ) return SequenceStartDecision.Blocked
        if (runtime.state.value.phase == SequencePhase.Interrupted && !confirmRestart) {
            return SequenceStartDecision.ConfirmRestart
        }
        val root = if (runtime.mode.value == SequenceEditorMode.Simple) {
            runtime.draft.value.toNinaSequence()
        } else {
            runtime.document.value
        }
        val issues = root?.let { validateSequence(it, hardware) }.orEmpty()
        return if (issues.isEmpty()) SequenceStartDecision.Start(confirmRestart)
        else SequenceStartDecision.ReviewIssues(issues, confirmRestart)
    }
    fun startSequence(confirmRestart: Boolean, guard: SequenceActionGuard) {
        if (!canControlLive() || guard != workspaceGuard || !guard.startableFor(workspaceUi) ||
            runtime.running() || runtime.locked.value || checkingRecovery ||
            viewModel.sequenceStartBlockedByAutofocus() || guard.hardware != liveHardware() ||
            runtime.mode.value.name.lowercase() != guard.mode ||
            (runtime.mode.value == SequenceEditorMode.Simple && runtime.draft.value != guard.draft)
        ) return
        if (runtime.state.value.phase == SequencePhase.Interrupted && !confirmRestart) return
        runtime.start(sequenceSettings, confirmRestart = confirmRestart)
    }
    fun canEditLive(): Boolean =
        canControlLive() && !runtime.running() && !runtime.locked.value &&
            !runtime.state.value.phase.name.equals("Interrupted", true)

    val actions = SequenceWorkspaceActions(
        advanced = advancedBinding.actions,
        onBack = onBack,
        requestStart = ::requestStart,
        start = ::startSequence,
        pause = { if (canControlLive() && runtime.running()) runtime.pause() },
        resume = {
            val skip = if (viewModel.remoteSessionActive.value) viewModel.sequenceRequiresSkip.value else runtime.control.requiresSkip
            if (canControlLive() && runtime.running() && !skip) runtime.resume()
        },
        stop = { if (canControlLive() && runtime.running()) runtime.stop() },
        skip = { if (canControlLive() && runtime.running()) runtime.skip() },
        skipToEnd = { if (canControlLive() && runtime.running()) runtime.skipToEnd() },
        setMode = { next ->
            if (canEditLive()) {
                when (next) {
                    "simple" -> runtime.setMode(SequenceEditorMode.Simple)
                    "advanced" -> runtime.setMode(SequenceEditorMode.Advanced)
                    "import" -> runtime.importSimpleDraft()
                }
            }
        },
        onDraftChange = { changed ->
            if (canEditLive() && runtime.mode.value == SequenceEditorMode.Simple) runtime.updateDraft(changed)
        },
        saveSimple = {},
        reloadSimple = {},
        loadTemplate = { name ->
            if (canEditLive()) {
                runCatching { runtime.load(name) }
                    .onFailure { fileMessage = fileErrorText.format(it.message.orEmpty()) }
            }
        },
        saveSimpleTemplate = { name ->
            if (canEditLive()) {
                runCatching { runtime.save(name) }
                    .onFailure { fileMessage = fileErrorText.format(it.message.orEmpty()) }
            }
        },
        requestDocument = {},
        prepareRemainingDraft = {
            if (canControlLive() && !runtime.running() && !runtime.locked.value) {
                runtime.prepareRemainingDraft()
            } else false
        },
        openGuiding = onOpenGuiding,
        openAccessories = onOpenAccessories,
        importFile = {
            if (canControlLive() && !runtime.running()) {
                importLauncher.launch(arrayOf("application/json", "text/json", "text/plain", "*/*"))
            }
        },
        exportFile = {
            if (canControlLive() && !runtime.running()) {
                runCatching {
                    pendingExportJson = runtime.exportJson()
                    exportLauncher.launch(runtime.suggestedFileName())
                }.onFailure { fileMessage = fileErrorText.format(it.message.orEmpty()) }
            }
        },
        exportTemplate = { name ->
            if (canControlLive() && !runtime.running()) {
                runtime.readSequenceTemplate(name) { result ->
                    result.onSuccess { json ->
                        pendingExportJson = json
                        exportLauncher.launch("${com.indigo.mobileobservatory.sequence.sequenceFileStem(name)}.json")
                    }.onFailure { error ->
                        fileMessage = fileErrorText.format(error.message.orEmpty())
                    }
                }
            }
        },
        deleteTemplate = { name, onResult ->
            if (canControlLive() && !runtime.running()) {
                runtime.deleteSequenceTemplate(name) { result ->
                    result.onSuccess {
                        fileMessage = null
                        onResult(true)
                    }.onFailure { error ->
                        fileMessage = fileErrorText.format(error.message.orEmpty())
                        onResult(false)
                    }
                }
            } else {
                onResult(false)
            }
        },
        renameTemplate = { name, newName, onResult ->
            if (canControlLive() && !runtime.running()) {
                runtime.renameSequenceTemplate(name, newName) { result ->
                    result.onSuccess {
                        fileMessage = null
                        onResult(true)
                    }.onFailure { error ->
                        fileMessage = fileErrorText.format(error.message.orEmpty())
                        onResult(false)
                    }
                }
            } else {
                onResult(false)
            }
        },
        shareFile = {
            if (canControlLive() && !runtime.running()) {
                scope.launch {
                    val result = runCatching {
                        val file = withContext(Dispatchers.IO) { runtime.shareFile() }
                        val uri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            file
                        )
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, file.name)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, shareTitle))
                    }
                    fileMessage = result.fold(
                        onSuccess = { fileSharedText },
                        onFailure = { fileErrorText.format(it.message.orEmpty()) }
                    )
                }
            }
        },
        reloadAdvanced = {}
    )

    ObservatoryFullHeightPage(modifier) {
        SequencePage(
            state = workspaceUi,
            actions = actions,
            modifier = Modifier.fillMaxSize(),
            notificationOption = { SequenceNotificationOption() }
        )
    }

    pendingImportOverwrite?.let { queued ->
        AlertDialog(
            onDismissRequest = { pendingImportOverwrite = null },
            title = { Text(stringResource(R.string.sequence_tree_overwrite, queued.stem)) },
            text = { Text(stringResource(R.string.sequence_save_overwrite_note)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingImportOverwrite = null
                    if (!runtime.running() && !runtime.locked.value) {
                        runImport(queued.name, queued.json)
                    }
                }) { Text(stringResource(R.string.sequence_save)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportOverwrite = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

private data class PendingAndroidSequenceImport(
    val name: String?,
    val stem: String,
    val json: String
)

private fun sequenceDisplayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
        } else {
            null
        }
    }

@Composable
internal fun sequenceCommandTitle(className: String): String {
    val spec = SequenceCatalog.specByClass(className) ?: return className
    return if (LocalConfiguration.current.locales[0].language == "zh") spec.titleZh else spec.titleEn
}
