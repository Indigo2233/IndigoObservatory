package com.indigo.mobileobservatory.ui.screens

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astro.*
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.catalog.CatalogObject
import com.indigo.mobileobservatory.pointing.*
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.text.DateFormat
import java.util.Date

/** Share the expensive index check across the active task. Never poll directory contents at
 * preview frequency. Device changes also wake this while the observer is in the source picker. */
@Composable
internal fun rememberMainPushBlocker(viewModel: CameraViewModel): String? {
    val foreground = rememberPageForeground()
    val checking = stringResource(R.string.sse_main_checking)
    val captureBusy = stringResource(R.string.wfp_reference_busy)
    val settingsBusy = stringResource(R.string.wfp_reference_settings)
    val cameraBusy = stringResource(R.string.sse_main_camera_busy)
    val signals = remember(viewModel) {
        with(viewModel) {
            val inputs = mutableListOf<Flow<Any?>>(connectionState, pointingOpticsRevision, roiSyncRevision, binning,
                pixelFormat, previewPaused, exposureUs, autoExposureMode, isRecording, recordingFinalizing,
                gainWriteInProgress, roiApplying, filterWheelMoving, rotatorMoving, focusAssistEnabled,
                guideConnectionState, guideRunning, guideCalibrating, guideAutoStarting,
                guideExposureRequested, guideGainWriteInProgress, auxiliaryCaptureBusy,
                mountMotionState.map { it.isActive }.distinctUntilChanged(),
                stacking.live.state.map { it.phase }.distinctUntilChanged(),
                stacking.calibration.state.map { it.busy }.distinctUntilChanged(),
                planetTrackingUi.map { it.mode }.distinctUntilChanged())
            if (SequenceFeature.ENABLED) inputs.add(sequenceRuntime.state.map { it.phase }.distinctUntilChanged())
            combine(inputs) { Unit }.conflate()
        }
    }
    return produceState<String?>(checking, signals, foreground) {
        if (!foreground) return@produceState
        val installed = withContext(Dispatchers.IO) { viewModel.hasMainPushIndex() }
        signals.collectLatest {
            do {
                value = withContext(Dispatchers.IO) { viewModel.mainPushReferenceBlocker(installed) }
                // Snapshot acquisition and pending setting writes have no public StateFlow.
                // Recheck transient blocks but avoid polling steady equipment configuration.
                if (value != captureBusy && value != settingsBusy && value != cameraBusy) break
                delay(2_000)
            } while (isActive)
        }
    }.value
}

@Composable
internal fun MainCameraPushToScreen(viewModel: CameraViewModel, target: SkyDirection?, targetName: String,
    onBack: () -> Unit, onTargetChanged: (CatalogObject) -> Unit, solarBody: PushSolarBody? = null,
    settingsContent: @Composable () -> Unit = {}, mountControls: @Composable (OpticalObservation?) -> Unit = {},
    blocker: String? = rememberMainPushBlocker(viewModel), onPlateSolve: (() -> Unit)? = null, returnTargetName: String? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connection by viewModel.connectionState.collectAsStateWithPageLifecycle()
    val cameraId = if (connection is ConnectionState.Connected) viewModel.primaryReferenceCameraId() else null
    val opticsRevision by viewModel.pointingOpticsRevision.collectAsStateWithPageLifecycle()
    val roi by viewModel.roi.collectAsStateWithPageLifecycle()
    val bin by viewModel.binning.collectAsStateWithPageLifecycle()
    val repository = viewModel.pointingRepository
    val observations by repository.directObservations.collectAsStateWithPageLifecycle()
    var measured by remember(target, solarBody, cameraId, opticsRevision, roi, bin) { mutableStateOf<MainPushSnapshot?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var failureDetail by remember { mutableStateOf<String?>(null) }
    var settingsOpen by remember { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var siteDialog by rememberSaveable { mutableStateOf(false) }
    var opticsDialog by rememberSaveable { mutableStateOf(false) }
    val site = rememberSavedObserverSite()?.site
    val prefs = rememberGuideDisplayPreferences()
    val snapshot = measured
    val visibility = rememberPushCaptureVisibility { job?.cancel(); measured = null }
    val covered = settingsOpen || picking || siteDialog || opticsDialog
    val blocked = blocker != null
    LaunchedEffect(target, solarBody, cameraId, opticsRevision, roi, bin, blocked, covered) {
        job?.cancel()
        if (blocked || covered) measured = null
        error = null
    }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    fun back() {
        when {
            picking -> picking = false
            else -> { job?.cancel(); onBack() }
        }
    }
    BackHandler(enabled = visibility.visible, onBack = ::back)
    if (picking) {
        IrisPageHelp { "SSE main camera / choose target" }
        PushToTargetPicker({ picking = false }) { choice -> picking = false; onTargetChanged(choice) }
        return
    }
    if (siteDialog) ObserverSiteDialog(site) { siteDialog = false }
    if (opticsDialog) {
        val config = viewModel.pointingOpticsConfiguration()
        PointingOpticsConfigurationSheet(config.primaryGeometry, config.secondaryGeometry,
            onOpticalPathInvalidated = { train, change -> repository.invalidateOpticalPath(train.prefValue(), change.name) },
            onDismiss = { opticsDialog = false }, initialTrain = OpticsTrainId.PRIMARY,
            terminal = PointingOpticsEndpoint.SENSOR, restrictToTrain = true, onConfirmed = { opticsDialog = false })
    }

    val result = remember(snapshot, target, solarBody, site) { snapshot?.comparison(target, solarBody, site) }
    val fresh by produceState(false, snapshot, cameraId, blocked, covered, visibility.visible, observations) {
        value = false
        if (snapshot == null || blocked || covered || !visibility.visible ||
            observations.none { it.id == snapshot.observation.id && it.acquisitionDeviceId == cameraId }) return@produceState
        val stamp = snapshot.observation.stamp
        if (snapshot.freshFor(cameraId, SystemClock.elapsedRealtime(), System.currentTimeMillis())) {
            value = true
            delay((stamp.elapsedMidpointMs - stamp.clockUncertaintyMs + VerificationPolicy().maxAbsoluteAgeMs -
                SystemClock.elapsedRealtime() + 1L).coerceAtLeast(1L))
            value = false
        }
    }
    val directions = remember(snapshot, site, result) {
        if (snapshot == null || result == null || site == null) null else {
            val axis = snapshot.observation.direction
            val from = CoordinateTransform.j2000ToTopocentric(EquatorialCoordinates(axis.raDeg, axis.decDeg), snapshot.at, site, null)
            val to = CoordinateTransform.j2000ToTopocentric(result.goal, snapshot.at, site, null)
            from to to
        }
    }
    IrisPageHelp {
        buildString {
            append("SSE main camera")
            if (targetName.isNotBlank()) append("; target=").append(targetName.singleLineTarget())
            append("; ").append(when {
                opticsDialog -> "optical train setup"
                siteDialog -> "observer site"
                settingsOpen -> "push settings"
                job != null -> context.getString(R.string.sse_main_solving)
                blocker != null -> blocker
                error != null -> context.getString(R.string.sse_main_failed)
                snapshot == null -> context.getString(R.string.sse_main_first)
                else -> context.getString(R.string.sse_main_retake)
            })
            if (snapshot != null) {
                append("; measurementFresh=").append(fresh)
                result?.let { append("; targetInLastExposure=").append(it.inExposure) }
            }
            if (site == null) append("; site unset")
        }
    }
    fun measure() {
        val id = cameraId ?: return
        if (job != null || blocked || covered || !visibility.visible) return
        val generation = visibility.generation
        measured = null
        error = null
        failureDetail = null
        job = scope.launch {
            try {
                val next = withContext(Dispatchers.IO) { viewModel.captureMainPushReference(id) }
                ensureActive()
                if (visibility.visible && generation == visibility.generation) measured = next
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = context.getString(R.string.sse_main_failed)
                failureDetail = failure.message
            } finally { job = null }
        }
    }
    val sharedChart: @Composable (Modifier, (() -> Unit)?) -> Unit = { bounds, onExpand ->
        if (directions != null && snapshot != null && site != null) {
            val (from, to) = directions
            val command = PushToGuidance.compute(from.altitudeDeg, from.azimuthDeg, to.altitudeDeg, to.azimuthDeg, snapshot.fieldDeg)
            LivePushChart(from, to, site, snapshot.at, snapshot.fieldDeg, command, false, prefs.axes, false, bounds,
                onExpand = onExpand)
        }
    }
    val opticsBlocker = stringResource(R.string.sse_main_optics_needed)
    val databaseBlocker = stringResource(R.string.precision_goto_need_d50)
    val opticsActionLabel = stringResource(R.string.wfc_main_optics)
    val plateSolveActionLabel = stringResource(R.string.plate_solve)
    val siteLabel = stringResource(R.string.wf_observer_site)
    val siteNeededMessage = stringResource(R.string.sse_main_site_needed)
    val blockers = if (blocker == null) emptyList() else when (blocker) {
        opticsBlocker -> listOf(ObservatoryPushToNotice(
            message = blocker,
            actionLabel = opticsActionLabel,
            onAction = { opticsDialog = true }
        ))
        databaseBlocker -> if (onPlateSolve != null) {
            listOf(ObservatoryPushToNotice(
                message = blocker,
                actionLabel = plateSolveActionLabel,
                onAction = onPlateSolve
            ))
        } else {
            listOf(ObservatoryPushToNotice(blocker))
        }
        else -> listOf(ObservatoryPushToNotice(blocker))
    }
    val notices = if (site == null && target != null && snapshot != null) {
        listOf(ObservatoryPushToNotice(
            message = siteNeededMessage,
            actionLabel = siteLabel,
            onAction = { siteDialog = true }
        ))
    } else emptyList()
    val solveState = when {
        job != null -> ObservatoryPushToSolveState.SOLVING
        error != null -> ObservatoryPushToSolveState.FAILED
        snapshot != null -> ObservatoryPushToSolveState.READY
        else -> ObservatoryPushToSolveState.IDLE
    }
    val sharedResult = ObservatoryPushToResultUi(
        state = solveState,
        timeText = snapshot?.let { DateFormat.getTimeInstance().format(Date.from(it.at)) },
        raDeg = snapshot?.observation?.direction?.raDeg,
        decDeg = snapshot?.observation?.direction?.decDeg,
        fieldWidthDeg = snapshot?.fieldDeg,
        fieldHeightDeg = snapshot?.fieldDeg,
        separationText = result?.separationDeg?.let { PushToGuidance.formatDegrees(it) },
        inExposure = result?.inExposure == true,
        message = error,
        errorDetail = failureDetail,
        fresh = fresh
    )
    val changeTarget: () -> Unit = if (returnTargetName != null) onBack else ({
        settingsOpen = false
        picking = true
    })
    val changeTargetLabel = stringResource(
        if (returnTargetName != null) R.string.sse_recovery_original
        else if (target == null) R.string.push_to_pick_target
        else R.string.push_to_change_target
    )
    val sharedSettings: @Composable () -> Unit = {
        settingsContent()
        GuideDisplayOptions(prefs)
    }
    ObservatoryMainCameraPushToScreen(
        title = targetName.ifBlank { stringResource(R.string.sse_find_with_scope) },
        result = sharedResult,
        blockers = blockers,
        onBack = ::back,
        onSolve = ::measure,
        modifier = Modifier.fillMaxSize(),
        solving = job != null,
        canSolve = blocker == null && cameraId != null && visibility.visible && !blocked && !covered,
        onChangeTarget = changeTarget,
        changeTargetLabel = changeTargetLabel,
        onCancelSolve = { job?.cancel() },
        onOpenSite = { siteDialog = true },
        siteLabel = siteLabel,
        onOpenOptics = { opticsDialog = true },
        opticsLabel = opticsActionLabel,
        solveLabel = stringResource(if (snapshot == null) R.string.sse_main_capture else R.string.sse_main_retake),
        notices = notices,
        emptyHint = stringResource(R.string.sse_main_first),
        chartLabel = stringResource(R.string.sse_main_chart_label),
        settingsContent = sharedSettings,
        chart = sharedChart,
        chartVisible = directions != null,
        mountControls = {
            mountControls(snapshot?.observation?.takeIf { fresh && !blocked && !covered && visibility.visible })
        },
        notice = { LocalFieldGuideNotice.current() },
        solveTestTag = "main-push-measure",
        onSettingsOpenChange = { settingsOpen = it }
    )
}
