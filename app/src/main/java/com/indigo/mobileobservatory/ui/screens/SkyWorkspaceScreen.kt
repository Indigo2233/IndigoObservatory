package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.saveable.rememberSaveable
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.ui.components.*
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.BuildConfig
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astrometry.SolvedFrameFraming
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.astro.FovPointingCandidate
import com.indigo.mobileobservatory.astro.OpticsTrainId
import com.indigo.mobileobservatory.astro.PointingOpticsChange
import com.indigo.mobileobservatory.astro.ConnectedOpticsGeometry
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.astro.PointingOpticsConfiguration
import com.indigo.mobileobservatory.astro.StarMapOpticsPrefs
import com.indigo.mobileobservatory.astro.UserOpticsCatalog
import com.indigo.mobileobservatory.pointing.PhoneSiteProvider
import com.indigo.mobileobservatory.horizon.HorizonDomainBridge
import com.indigo.mobileobservatory.horizon.HorizonPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.indigo.mobileobservatory.mount.PrecisionGotoPhase
import java.io.File

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun SkyWorkspaceScreen(viewModel: CameraViewModel, selectedTarget: StarMapTarget?,
    redNightMode: Boolean, useWebMap: Boolean, setWebMap: (Boolean) -> Unit,
    onTargets: () -> Unit, onPreparation: () -> Unit, onPushTo: (StarMapTarget) -> Unit,
    onOpenPushTo: () -> Unit,
    onOpenHorizonProfile: () -> Unit = {},
    onTargetSelected: (StarMapTarget) -> Unit, onBack: () -> Unit,
    pointingSources: List<FovPointingCandidate> = emptyList(),
    solvedFraming: SolvedFrameFraming? = null,
    onReturnToCameraPreview: () -> Unit,
    preferAuxiliary: Boolean = false,
    centerNavigation: CenteringNavigation = CenteringNavigation({ _, _ -> onPreparation() }, onPreparation,
        onPreparation, onPreparation, { target, _ -> onPushTo(target) }),
    opticalPathIds: Map<OpticsTrainId, String> = emptyMap(),
    onOpticalPathInvalidated: (OpticsTrainId, PointingOpticsChange) -> Unit = { _, _ -> }) {
    val holds = remember(viewModel) { mutableMapOf<com.indigo.mobileobservatory.mount.MountDirection, () -> Unit>() }
    DisposableEffect(viewModel) {
        onDispose {
            holds.values.forEach { release -> release() }
            holds.clear()
        }
    }
    val mountCoordinates by viewModel.mountCoordinates.collectAsStateWithPageLifecycle()
    val mountTime by viewModel.mountTime.collectAsStateWithPageLifecycle()
    val mountSite by viewModel.mountSite.collectAsStateWithPageLifecycle()
    val mountConnectionState by viewModel.mountConnectionState.collectAsStateWithPageLifecycle()
    val mountBusy by viewModel.mountBusy.collectAsStateWithPageLifecycle()
    val mountCapabilities by viewModel.mountPointingCapabilities.collectAsStateWithPageLifecycle()
    val globalMountMotionState by viewModel.mountMotionState.collectAsStateWithPageLifecycle()
    val mountSlewRate by viewModel.mountSlewRate.collectAsStateWithPageLifecycle()
    val progress by viewModel.precisionGotoProgress.collectAsStateWithPageLifecycle()
    val precisionSamples by viewModel.precisionSamples.samples.collectAsStateWithPageLifecycle()
    // Capture and solve share one mount operation. The sample is the authority for
    // the active exposure, including while the progress dialog is closed.
    val precisionGotoProgress = if (progress.auxiliary == null && progress.isActive && precisionSamples.isNotEmpty()) when (precisionSamples.first().phase) {
        com.indigo.mobileobservatory.polar.PolarSamplePhase.CAPTURING ->
            progress.copy(message = stringResource(R.string.solve_capturing_task))
        com.indigo.mobileobservatory.polar.PolarSamplePhase.SOLVING ->
            progress.copy(message = stringResource(R.string.solve_solving_task))
        else -> progress
    } else progress
    val cameraPreviewSettings = viewModel.cameraPreviewSettings()
    var pendingSequenceImport by remember { mutableStateOf<Triple<String, Double, Double>?>(null) }
    fun requestImportToSequence(name: String, raHours: Double, decDeg: Double) {
        val existing = viewModel.listSequenceTargets()
        if (existing.isEmpty()) {
            viewModel.addSequenceSkyTarget(name, raHours, decDeg)
        } else {
            pendingSequenceImport = Triple(name, raHours, decDeg)
        }
    }
    val connectionState by viewModel.connectionState.collectAsStateWithPageLifecycle()
    val roi by viewModel.roi.collectAsStateWithPageLifecycle()
    val appBinning by viewModel.binning.collectAsStateWithPageLifecycle()
    val guideCameraGeometry by viewModel.guideCameraGeometry.collectAsStateWithPageLifecycle()
    val opticsRevision by viewModel.pointingOpticsRevision.collectAsStateWithPageLifecycle()
    val roiSensorScale by viewModel.cameraRoiSensorScale.collectAsStateWithPageLifecycle()
    val primaryCameraGeometry = remember(connectionState, roi, appBinning, opticsRevision) {
        viewModel.pointingOpticsConfiguration().primaryGeometry
    }
    val context = LocalContext.current
    var opticsApplied by remember(solvedFraming) { mutableStateOf(false) }
    val applyFramingOptics = {
        val current = viewModel.pointingOpticsConfiguration()
        solvedFraming?.updatedPrimaryOptics(current)?.let { updated ->
            val prefs = context.getSharedPreferences("mobile_observatory", android.content.Context.MODE_PRIVATE)
            val snapshot = StarMapOpticsPrefs.primaryFramingSnapshot(updated.primary)
            with(prefs.edit()) {
                snapshot.strings.forEach { (key, value) -> putString(key, value) }
                snapshot.bools.forEach { (key, value) -> putBoolean(key, value) }
                putString(UserOpticsCatalog.CAMERAS_KEY, UserOpticsCatalog.formatCameras(updated.cameras))
                putBoolean(PointingOpticsConfiguration.confirmationKey(OpticsTrainId.PRIMARY),
                    OpticsTrainId.PRIMARY in updated.confirmedTrains)
                apply()
            }
            current.changeTo(updated, OpticsTrainId.PRIMARY)?.let {
                onOpticalPathInvalidated(OpticsTrainId.PRIMARY, it)
            }
            opticsApplied = true
        }
        Unit
    }
    val savedSite = rememberSavedObserverSite()
    val observerSite = savedSite?.site ?: mountSite?.let { ObserverSite(it.latitudeDeg, it.longitudeDeg) }
    val observerSiteLabel = stringResource(when {
        savedSite?.origin == "manual" -> R.string.wf_observer_manual
        savedSite != null -> R.string.wf_observer_saved
        mountSite != null -> R.string.wf_observer_mount
        else -> R.string.wf_observer_missing
    })
    var siteDialog by rememberSaveable { mutableStateOf(false) }
    val pageForeground = rememberPageForeground()
    val mountConnected = mountConnectionState is com.indigo.mobileobservatory.mount.MountConnectionState.Connected
    val modelRevision by viewModel.mountModelRevision.collectAsStateWithPageLifecycle()
    val client by viewModel.remoteClient.state.collectAsStateWithPageLifecycle()
    val authority = Triple(client.hostAddress, client.controlEpoch, client.isController)
    var inspectPrecision by remember(authority) { mutableStateOf<File?>(null) }
    val details = rememberCenterDetails(authority, precisionGotoProgress.phase.name,
        precisionGotoProgress.isActive, precisionGotoProgress.auxiliary?.id, includeMain = true)
    val hostDefaultsOnly = client.isRemoteActive && "mount.precisionGoto.settings" !in client.capabilities
    val mainRevision = listOf(modelRevision, connectionState, opticsRevision, client.hostAddress,
        client.controlEpoch, client.isController, hostDefaultsOnly)
    val offer = rememberAuxiliaryOffer(viewModel, selectedTarget != null &&
        solvedFraming == null && !details.visible)
    val centering = rememberAndroidCentering(viewModel, selectedTarget, offer, centerNavigation,
        allowMain = connectionState is ConnectionState.Connected && (!client.isRemoteActive || client.isController),
        preferAuxiliary = preferAuxiliary,
        onStarted = details.open)
    fun startMainCenter(target: StarMapTarget, toleranceArcmin: Double, settings: MainCenterSettings?) {
        details.open()
        viewModel.startPrecisionGoto(
            name = target.name,
            raHours = target.raHours,
            decDeg = target.decDegrees,
            frame = target.frame,
            toleranceArcmin = toleranceArcmin, solarBody = target.solarBody, settings = settings
        )
    }
    LaunchedEffect(pageForeground) {
        // Existing permission may refresh the shared location; opening the map never prompts for it.
        if (pageForeground && PhoneSiteProvider.hasPermission(context) && savedSite?.origin != "manual") {
            try { PhoneSiteProvider.currentSite(context) } catch (cancel: CancellationException) { throw cancel }
            catch (_: Throwable) { /* The explicit site action offers permission/manual recovery. */ }
        }
    }
    // Adapters declare whether ROI uses sensor pixels or the hardware-bin grid.
    // Software preview binning does not enlarge the physical field.
    val hardwareBinning = remember(roiSensorScale) { roiSensorScale }
    val sequenceEnabled = SequenceFeature.ENABLED
    val sequenceRunState by viewModel.sequenceRuntime.state.collectAsStateWithPageLifecycle()
    val sequenceLocked by viewModel.sequenceRuntime.locked.collectAsStateWithPageLifecycle()
    val canAddTargetToSequence = sequenceEnabled && !sequenceLocked &&
        sequenceRunState.phase != SequencePhase.Running &&
        sequenceRunState.phase != SequencePhase.Paused &&
        sequenceRunState.phase != SequencePhase.Interrupted
    if (useWebMap) {
                    val solvedPositionAngle by viewModel.lastPlateSolvePositionAngleDeg.collectAsStateWithPageLifecycle()
                    val sequenceMosaicPlan by viewModel.sequenceMosaicPlan.collectAsStateWithPageLifecycle()
                    val sequenceGeneration by viewModel.sequenceRuntime.generation.collectAsStateWithPageLifecycle()
                    val restoredSequencePlan = remember(sequenceMosaicPlan, sequenceGeneration) {
                        viewModel.sequenceRuntime.mosaicPlan() ?: sequenceMosaicPlan
                    }
                    val rotatorConnected by viewModel.rotatorConnected.collectAsStateWithPageLifecycle()
                    val rotatorAngle by viewModel.rotatorAngle.collectAsStateWithPageLifecycle()
                    StarMapScreen(
                        onUseTargetLibrary = { setWebMap(false) },
                        mountCoordinates = mountCoordinates,
                        mountSite = mountSite,
                        observerSite = observerSite,
                        observerSiteLabel = observerSiteLabel,
                        onObserverSiteSettings = { siteDialog = true },
                        mountTime = mountTime,
                        mountConnected = mountConnectionState is
                            com.indigo.mobileobservatory.mount.MountConnectionState.Connected,
                        mountPointingCapabilities = mountCapabilities,
                        mountBusy = mountBusy,
                        mountMotionState = globalMountMotionState,
                        mountSlewRate = mountSlewRate,
                        precisionGotoProgress = precisionGotoProgress,
                        onPrecisionDetails = details.open,
                        cameraPixelSizeUm = (connectionState as? ConnectionState.Connected)
                            ?.info?.pixelSizeUm,
                        cameraFrameWidthPx = roi.width,
                        cameraFrameHeightPx = roi.height,
                        cameraHardwareBinning = hardwareBinning,
                        cameraGeometry = primaryCameraGeometry,
                        cameraDeviceId = (connectionState as? ConnectionState.Connected)?.info
                            ?.let { it.serialNumber.ifBlank { it.name } }.orEmpty(),
                        guideCameraGeometry = guideCameraGeometry,
                        opticsPreferencesRevision = opticsRevision,
                        lastSolvedPositionAngleDeg = solvedPositionAngle,
                        rotatorConnected = rotatorConnected,
                        rotatorMechanicalAngleDeg = rotatorAngle,
                        initialSequencePlan = restoredSequencePlan,
                        onGoto = { target ->
                            viewModel.gotoMountTarget(
                                name = target.name,
                                raHours = target.raHours,
                                decDeg = target.decDegrees,
                                frame = target.frame
                            )
                        },
                        onSync = { target ->
                            viewModel.syncMountToTarget(
                                name = target.name,
                                raHours = target.raHours,
                                decDeg = target.decDegrees,
                                frame = target.frame
                            )
                        },
                        onPrecisionGoto = ::startMainCenter,
                        hostDefaultsOnly = hostDefaultsOnly,
                        centering = centering,
                        mainCenterRevision = mainRevision,
                        onAddToSequence = viewModel::addSequenceMosaic,
                        onAddSelectedToSequence = { target ->
                            requestImportToSequence(target.name, target.raHours, target.decDegrees)
                        },
                        showAddToSequence = canAddTargetToSequence,
                        addToSequenceEnabled = canAddTargetToSequence,
                        onMoveRotator = viewModel::moveRotatorTo,
                        showSequenceActions = sequenceEnabled,
                        onTargetSelected = onTargetSelected,
                        cameraConnected = connectionState is ConnectionState.Connected,
                        onSlewRateChange = viewModel::setMountSlewRate,
                        onManualMoveStart = { direction -> holds.getOrPut(direction) { viewModel.holdSkyMove(direction) } },
                        onManualMoveStop = { holds.remove(it)?.invoke() },
                        onStopMount = viewModel::stopMountMotion,
                        onGoHome = viewModel::goMountHome,
                        redNightMode = redNightMode,
                        onOpenTargets = onTargets,
                        onOpenPreparation = onPreparation,
                        onOpenPushTo = onOpenPushTo,
                        onOpenHorizonProfile = onOpenHorizonProfile,
                        onPushTo = onPushTo,
                        selectedObservationTarget = selectedTarget,
                        pointingSources = pointingSources,
                        solvedFraming = solvedFraming,
                        solvedFramingOpticsApplied = opticsApplied,
                        onApplySolvedFramingOptics = applyFramingOptics,
                        onReturnToCameraPreview = onReturnToCameraPreview,
                        opticalPathIds = opticalPathIds,
                        onOpticalPathInvalidated = onOpticalPathInvalidated,
                        onBack = onBack
                    )
    } else {
        var showOptics by rememberSaveable { mutableStateOf(false) }
        var pendingGoto by remember { mutableStateOf<StarMapTarget?>(null) }
        val mainRequest = rememberMainCenterRequest<StarMapTarget>(mainRevision, selectedTarget?.confirmationTarget(),
            pageForeground && (!client.isRemoteActive || client.isController), centering.mainAvailable, mountConnected,
            mountCapabilities.goto, mountCapabilities.sync, mountBusy)
        mainRequest.target?.let { target ->
            val tolerance = storedCenterTolerance()
            StarMapPrecisionGotoConfirmation(target.name, target.coordinatesText(), tolerance,
                sync = mountCapabilities.sync, enabled = mainRequest.ready, hostDefaultsOnly = hostDefaultsOnly,
                onConfirm = { settings ->
                    mainRequest.consume(target) { startMainCenter(target, tolerance, settings) }
                }, onDismiss = mainRequest::dismiss)
        }
        if (showOptics && pageForeground) {
            PointingOpticsConfigurationSheet(primaryGeometry = primaryCameraGeometry, secondaryGeometry = guideCameraGeometry,
                onOpticalPathInvalidated = onOpticalPathInvalidated, onDismiss = { showOptics = false },
                opticsPreferencesRevision = opticsRevision)
        }
        pendingGoto?.takeIf { pageForeground }?.let { target ->
            StarMapGotoConfirmation(target.name, target.coordinatesText(), onConfirm = {
                pendingGoto = null
                if (mountCapabilities.goto && !mountBusy && mountConnectionState is com.indigo.mobileobservatory.mount.MountConnectionState.Connected)
                    viewModel.gotoMountTarget(target.name, target.raHours, target.decDegrees, target.frame)
            }, onDismiss = { pendingGoto = null })
        }
        val verticalInset = if (solvedFraming == null) 8.dp else 16.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = verticalInset),
            verticalArrangement = Arrangement.spacedBy(if (solvedFraming == null) 4.dp else 12.dp)) {
            if (solvedFraming != null) {
                SolvedFramingControls(
                    solvedFraming,
                    opticsApplied,
                    applyFramingOptics,
                    onReturnToCameraPreview,
                    onBack = onBack
                )
                val targetField = remember(opticsRevision, connectionState, roi, appBinning) {
                    val prefs = context.getSharedPreferences("mobile_observatory", android.content.Context.MODE_PRIVATE)
                    val active = StarMapOpticsPrefs.loadActive(com.indigo.mobileobservatory.astro.AndroidOpticsPrefs(prefs))
                    viewModel.pointingOpticsConfiguration().computation(active)
                }
                NativeSolvedFraming(solvedFraming, selectedTarget, targetField, Modifier.fillMaxWidth().weight(1f))
            } else {
                val profile by viewModel.horizonRepository.activeProfile.collectAsStateWithPageLifecycle()
                val prefs = remember(context) {
                    context.getSharedPreferences("mobile_observatory", android.content.Context.MODE_PRIVATE)
                }
                var horizonVisible by remember {
                    mutableStateOf(prefs.getBoolean("star_map_custom_horizon_visible", true))
                }
                val horizon = profile?.points.orEmpty()
                NativeSkyToolbar(
                    showHorizon = horizonVisible.takeIf { horizon.isNotEmpty() },
                    toggleHorizon = {
                        horizonVisible = !horizonVisible
                        prefs.edit().putBoolean("star_map_custom_horizon_visible", horizonVisible).apply()
                    },
                    selected = selectedTarget,
                    siteLabel = if (observerSite == null) stringResource(R.string.sky_set_location) else observerSiteLabel,
                    onPush = { selectedTarget?.let(onPushTo) ?: onOpenPushTo() },
                    onPrepare = onPreparation,
                    onOptics = { showOptics = true },
                    onLocation = { siteDialog = true },
                    onHorizonProfile = onOpenHorizonProfile,
                    onReload = if (BuildConfig.STELLARIUM_ENABLED) ({ setWebMap(true) }) else null
                )
                val canGoto = selectedTarget != null && mountCapabilities.goto &&
                    mountConnectionState is com.indigo.mobileobservatory.mount.MountConnectionState.Connected
                LibraryMountActions(centering, canGoto, !mountBusy, details.available,
                    onGoto = { pendingGoto = selectedTarget }, onCenter = { mainRequest.open(selectedTarget) },
                    onDetails = details.open)
                if (horizonVisible && horizon.isNotEmpty()) NativeHorizonSilhouette(horizon)
                TargetLibraryContent(
                    onGuideTo = { obj -> onPushTo(StarMapTarget("${obj.id} · ${obj.name}", obj.raHours, obj.decDeg, "J2000")) },
                    onSelectTarget = { obj -> onTargetSelected(StarMapTarget("${obj.id} · ${obj.name}", obj.raHours, obj.decDeg, "J2000")) },
                    captureTargetName = selectedTarget?.name,
                    showSequenceActions = canAddTargetToSequence,
                    onAddToSequence = { obj ->
                        requestImportToSequence("${obj.id} · ${obj.name}", obj.raHours, obj.decDeg)
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        androidx.activity.compose.BackHandler(enabled = pageForeground && pendingGoto != null) { pendingGoto = null }
    }
    // Register after the workspace's own Back handler: this visible dialog is the top layer.
    pendingSequenceImport?.let { (importName, importRa, importDec) ->
        val existingTargets = remember(importName, importRa, importDec) { viewModel.listSequenceTargets() }
        AlertDialog(
            onDismissRequest = { pendingSequenceImport = null },
            title = { Text(importName) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ObservatoryPrimaryButton(
                        onClick = {
                            viewModel.addSequenceSkyTarget(importName, importRa, importDec)
                            pendingSequenceImport = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.sequence_add_target))
                    }
                    existingTargets.forEach { (targetId, targetLabel) ->
                        ObservatorySecondaryButton(
                            onClick = {
                                viewModel.replaceSequenceSkyTarget(targetId, importName, importRa, importDec)
                                pendingSequenceImport = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(targetLabel)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { pendingSequenceImport = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
    if (details.visible && pageForeground) {
        val dismiss = { details.close(); inspectPrecision = null }
        if (precisionGotoProgress.auxiliary != null) {
            AuxiliaryProgressDialog(viewModel, precisionGotoProgress, centerNavigation, dismiss)
        } else {
            val sample = precisionSamples.first()
            val failure = precisionGotoProgress.message.takeIf { precisionGotoProgress.phase == PrecisionGotoPhase.FAILED }
            var previousFile by remember { mutableStateOf<File?>(null) }
            LaunchedEffect(sample) { if (sample.file != null) previousFile = sample.file }
            CenteringProgressDialog(precisionGotoProgress.targetName, precisionGotoProgress.isActive,
                if (failure == null) precisionGotoProgress.message else "", failure != null, viewModel::stopMountMotion, dismiss) {
                precisionGotoProgress.failedMain?.let { original ->
                    val replacement = rememberAuxiliaryOffer(viewModel, !mountBusy, includeSecondary = false)
                    if (replacement != null) {
                        val frozen = StarMapTarget(original.name, original.raHours, original.decDeg, original.frame,
                            solarBody = original.solarBody)
                        val entry = rememberAndroidCentering(viewModel, frozen, replacement,
                            centerNavigation.copy(mount = { dismiss(); centerNavigation.mount() }),
                            fixedTolerance = original.toleranceArcmin, onStarted = {})
                        AuxiliaryFallbackButton(entry)
                    }
                }
                PolarWorkflowPreview(file = sample.file ?: previousFile, label = stringResource(R.string.solve_view_capture),
                    livePreview = null, sample = sample, status = "", error = failure,
                    busy = precisionGotoProgress.isActive, onStop = viewModel::stopMountMotion,
                    inspectFile = inspectPrecision, onInspect = { inspectPrecision = it }, modifier = Modifier.weight(1f),
                    previewSettings = cameraPreviewSettings.copy(monochrome = true), showInlineStop = false)
            }
        }
    }
    if (siteDialog && pageForeground) {
        ObserverSiteDialog(
            initial = observerSite,
            onDismiss = { siteDialog = false },
            mountSite = mountSite,
            showMountControls = true,
            canReadMountSite = mountConnected && mountCapabilities.readSite && !mountBusy,
            canWriteMountSite = mountConnected && mountCapabilities.writeSite && !mountBusy,
            mountBusy = mountBusy,
            onReadMountSite = {
                if (mountConnected && mountCapabilities.readSite && !mountBusy) {
                    viewModel.readMountSite()
                }
            },
            onWriteMountSite = { site ->
                if (mountConnected && mountCapabilities.writeSite && !mountBusy) {
                    viewModel.syncPhoneSiteToMount(site.latitudeDeg, site.longitudeDeg)
                }
            },
            onOpenHorizonProfile = onOpenHorizonProfile
        )
    }
    androidx.activity.compose.BackHandler(enabled = pageForeground && siteDialog) { siteDialog = false }
}

// The native target library has no perspective sky viewport. Use the same
// north-to-north panorama as the editor, outside the solved-image coordinate frame.
@Composable
internal fun NativeHorizonSilhouette(points: List<HorizonPoint>) = key(points) {
    val samples by produceState<List<HorizonPoint>>(emptyList()) {
        value = withContext(Dispatchers.Default) { HorizonDomainBridge.sampleUniform(points, 2.0) }
    }
    HorizonPanoramaChart(
        points = samples,
        modifier = Modifier.fillMaxWidth().height(84.dp).testTag("sky-native-horizon")
    )
}

/** The selected object owns the main action. Keep setup and renderer recovery out of the list. */
@Composable
private fun NativeSkyToolbar(
    selected: StarMapTarget?,
    siteLabel: String,
    onPush: () -> Unit,
    onPrepare: () -> Unit,
    onOptics: () -> Unit,
    onLocation: () -> Unit,
    onHorizonProfile: () -> Unit,
    showHorizon: Boolean?,
    toggleHorizon: () -> Unit,
    onReload: (() -> Unit)?,
) {
    val foreground = rememberPageForeground()
    var expanded by remember(foreground) { mutableStateOf(false) }
    val host = LocalView.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 284.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Row(
            modifier = Modifier.fillMaxWidth().testTag("sky-library-toolbar"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = selected?.name ?: stringResource(R.string.target_library_title),
                modifier = Modifier.weight(1f),
                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                maxLines = if (!compact && selected == null) 1 else 2,
                overflow = TextOverflow.Ellipsis
            )
            val action = Modifier.testTag("sky-open-push-to")
            if (compact) {
                FilledIconButton(onClick = onPush, modifier = action) {
                    Icon(Icons.Default.MyLocation, stringResource(R.string.sse_find_with_scope))
                }
            } else {
                ObservatoryPrimaryButton(onClick = onPush, modifier = action, contentPadding = PaddingValues(horizontal = 14.dp)) {
                    Icon(Icons.Default.MyLocation, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.push_to_title), maxLines = 1)
                }
            }
            Box {
                IconButton(onClick = { expanded = true }, modifier = Modifier.testTag("sky-library-options")) {
                    Icon(Icons.Default.MoreVert, stringResource(R.string.sky_library_options))
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    if (android.os.Build.VERSION.SDK_INT < 30) {
                        // A focusable popup can clear the host's hide-navigation bit on Oreo,
                        // leaving a bright bar over the tabs even after the OS hides its keys.
                        val popup = LocalView.current.rootView
                        val focused = LocalWindowInfo.current.isWindowFocused
                        @Suppress("DEPRECATION")
                        val flags = remember(popup) { host.rootView.systemUiVisibility }
                        @Suppress("DEPRECATION")
                        SideEffect {
                            popup.systemUiVisibility = flags
                            if (focused) host.rootView.systemUiVisibility = flags
                        }
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.wf_preparation)) },
                        leadingIcon = { Icon(Icons.Default.Checklist, null) },
                        onClick = { expanded = false; onPrepare() }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.wf_optics_title)) },
                        leadingIcon = { Icon(Icons.Default.Tune, null) },
                        onClick = { expanded = false; onOptics() }
                    )
                    DropdownMenuItem(
                        text = { Text(siteLabel) },
                        leadingIcon = { Icon(Icons.Default.LocationOn, null) },
                        onClick = { expanded = false; onLocation() }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.horizon_manage_action)) },
                        leadingIcon = { Icon(Icons.Outlined.Landscape, null) },
                        onClick = { expanded = false; onHorizonProfile() }
                    )
                    if (showHorizon != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.horizon_show_silhouette)) },
                            trailingIcon = { Checkbox(checked = showHorizon, onCheckedChange = null) },
                            modifier = Modifier.testTag("sky-native-horizon-toggle"),
                            onClick = { toggleHorizon(); expanded = false }
                        )
                    }
                    if (onReload != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.reload_star_map)) },
                            leadingIcon = { Icon(Icons.Default.Refresh, null) },
                            modifier = Modifier.testTag("sky-retry-webview"),
                            onClick = { expanded = false; onReload() }
                        )
                    }
                }
            }
        }
    }
}
