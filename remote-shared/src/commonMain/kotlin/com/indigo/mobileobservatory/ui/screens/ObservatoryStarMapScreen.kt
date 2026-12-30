@file:OptIn(ExperimentalLayoutApi::class)

package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.astro.OpticsTrainId
import com.indigo.mobileobservatory.astro.SensorAngleConfiguration
import com.indigo.mobileobservatory.astro.SensorAnglePreferenceKeys
import com.indigo.mobileobservatory.astro.FovComputation
import com.indigo.mobileobservatory.astro.FovInstrumentMode
import com.indigo.mobileobservatory.astro.StarMapHostFovClient
import com.indigo.mobileobservatory.astro.computeStarMapFovWithHostRust
import com.indigo.mobileobservatory.astro.StarMapMosaicConfig
import com.indigo.mobileobservatory.astro.StarMapOpticsPrefs
import com.indigo.mobileobservatory.astro.UserOpticsCatalog
import com.indigo.mobileobservatory.astro.OpticsTrainConfig
import com.indigo.mobileobservatory.astro.OpticsEquipment
import com.indigo.mobileobservatory.astro.EyepieceSpec
import com.indigo.mobileobservatory.astro.SensorSpec
import com.indigo.mobileobservatory.astro.TelescopeSpec
import com.indigo.mobileobservatory.ui.model.toMountMotionState
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.StarMapGotoConfirmation
import com.indigo.mobileobservatory.ui.components.StarMapSyncConfirmation
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.formatDec
import com.indigo.mobileobservatory.ui.components.formatRa
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.confirmationTarget
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.delay

private enum class StarMapFovUiState {
    PENDING,
    READY,
    INCOMPLETE,
    UNAVAILABLE
}

private fun opticsConfirmationKey(train: OpticsTrainId): String =
    "star_map_${train.prefValue()}_pointing_optics_confirmed"

@Composable
fun ObservatoryStarMapScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    exposure: com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame? = null,
    platform: StarMapPlatform? = null,
    optics: StarMapConnectedOptics = StarMapConnectedOptics(),
    horizonProfileJson: String? = null,
    uiSessionKey: String? = null
) {
    var showHorizon by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    val controls = StarMapHorizonControls(
        hasCustomHorizon = horizonProfileJson != null,
        showCustomHorizon = showHorizon,
        onShowCustomHorizonChange = { showHorizon = it }
    )
    androidx.compose.runtime.CompositionLocalProvider(LocalStarMapHorizonControls provides controls) {
        Box(modifier = modifier.fillMaxSize()) {
            ObservatoryStarMapContent(
                state = state,
                actions = actions,
                exposure = exposure,
                platform = platform,
                optics = optics,
                horizonProfileJson = horizonProfileJson,
                uiSessionKey = uiSessionKey
            )
        }
    }
}

@Composable
private fun ObservatoryStarMapContent(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    exposure: com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame? = null,
    platform: StarMapPlatform? = null,
    optics: StarMapConnectedOptics = StarMapConnectedOptics(),
    horizonProfileJson: String? = null,
    uiSessionKey: String? = null
) {
    val baseSessionUiKey = uiSessionKey ?: observatoryUiSessionKey(state)
    val sessionUiKey = if (exposure != null) "$baseSessionUiKey|solved-framing" else baseSessionUiKey
    val restoredMap = remember(sessionUiKey) { StarMapUiSessionStore.load(sessionUiKey) }
    var initialSavedView by remember(sessionUiKey) { mutableStateOf(restoredMap.view) }
    val mount = state.mount
    val catalog = state.targets.catalog
    val starMapType = stringResource(Res.string.observatory_sky_title)
    val mountSourceCaption = mount.motionLabel.ifBlank { stringResource(Res.string.observatory_mount) }
    val providedPlatform = LocalStarMapPlatform.current
    val resolvedPlatform = remember(platform, providedPlatform) {
        platform ?: providedPlatform ?: createStarMapPlatform()
    }
    val opticsPrefs = remember(resolvedPlatform) { StarMapPlatformPrefReader(resolvedPlatform) }
    val observerSiteStore = remember(resolvedPlatform) {
        StarMapPlatformSiteStore(resolvedPlatform)
    }
    var savedObserverSite by remember(observerSiteStore) {
        mutableStateOf(observerSiteStore.savedSite())
    }
    var showSiteDialog by remember { mutableStateOf(false) }
    val savedSite = savedObserverSite
    val mountLatitude = mount.siteLatitudeDeg
    val mountLongitude = mount.siteLongitudeDeg
    val mountSiteUi = if (mountLatitude != null && mountLongitude != null) {
        StarMapObserverSite(mountLatitude, mountLongitude)
    } else null
    val observerSite = savedSite?.site ?: mountSiteUi
    val observerSiteLabel = when {
        savedSite?.origin == "manual" -> stringResource(Res.string.wf_observer_manual)
        savedSite != null -> stringResource(Res.string.wf_observer_saved)
        mountSiteUi != null -> stringResource(Res.string.wf_observer_mount)
        else -> null
    }
    val mapMount = if (savedSite != null) {
        mount.copy(
            siteLatitudeDeg = savedSite.site.latitudeDeg,
            siteLongitudeDeg = savedSite.site.longitudeDeg
        )
    } else mount
    val connectedSensorName = stringResource(Res.string.connected_camera_sensor)
    val resolvedOptics = remember(state.camera, state.plateSolve.hints, optics, connectedSensorName) {
        optics.withSessionGeometry(state.camera, state.plateSolve.hints, connectedSensorName)
    }
    var selectedTarget by remember(sessionUiKey) {
        mutableStateOf(restoredMap.selectedTarget ?: state.targets.selected)
    }
    var selectedByUi by remember(sessionUiKey) { mutableStateOf(restoredMap.selectedByUi) }
    var interaction by remember(sessionUiKey, exposure) {
        mutableStateOf(
            if (restoredMap.interaction.hasInformationLayer) restoredMap.interaction
            else StarMapInteractionState(
                targetCardVisible = exposure == null &&
                    (restoredMap.selectedTarget ?: state.targets.selected) != null
            )
        )
    }
    var showPicker by remember { mutableStateOf(false) }
    var searchDialogVisible by remember { mutableStateOf(false) }
    var searchQuery by remember(sessionUiKey) { mutableStateOf(restoredMap.searchQuery) }
    var focusRequest by remember { mutableIntStateOf(0) }
    var mountFocusRequest by remember { mutableIntStateOf(0) }
    var mapReloadKey by remember { mutableIntStateOf(0) }
    var followMount by remember { mutableStateOf(false) }
    var precisionTolerance by remember(resolvedPlatform) {
        mutableStateOf(StarMapPrecisionTolerance.initialText(resolvedPlatform))
    }
    var skyStyle by remember(sessionUiKey) { mutableStateOf(restoredMap.skyStyle) }
    var atmosphereVisible by remember(sessionUiKey) { mutableStateOf(restoredMap.atmosphereVisible) }
    var landscapeVisible by remember(sessionUiKey) { mutableStateOf(restoredMap.landscapeVisible) }
    var overlaysLocked by remember(sessionUiKey) { mutableStateOf(restoredMap.overlaysLocked) }
    var hudPointerActive by remember { mutableStateOf(false) }
    var gotoConfirmation by remember { mutableStateOf<ObservatoryTargetUi?>(null) }
    var syncConfirmation by remember { mutableStateOf<ObservatoryTargetUi?>(null) }
    val centerAuthority = listOf(sessionUiKey, mount.sessionId, mount.controlEpoch, state.canControl)
    val mainRequest = rememberMainCenterRequest<ObservatoryTargetUi>(
        listOf(centerAuthority, mount.canSetMainCenterSettings, state.camera.name),
        selectedTarget?.takeIf { it.hasPosition }?.confirmationTarget(), state.canControl,
        state.camera.connected, mount.connected, mount.canGoto, mount.canSync, mount.busy
    )
    val precisionConfirmation = mainRequest.target
    val initialTelescopes = remember(opticsPrefs) {
        UserOpticsCatalog.loadTelescopes(
            opticsPrefs.getString(UserOpticsCatalog.TELESCOPES_KEY, null)
        )
    }
    val initialEyepieces = remember(opticsPrefs) {
        UserOpticsCatalog.loadEyepieces(
            opticsPrefs.getString(UserOpticsCatalog.EYEPIECES_KEY, null)
        )
    }
    val initialCameras = remember(opticsPrefs) {
        UserOpticsCatalog.loadCameras(
            opticsPrefs.getString(UserOpticsCatalog.CAMERAS_KEY, null)
        )
    }
    DisposableEffect(resolvedPlatform) {
        onDispose { resolvedPlatform.stopOrientationFollow() }
    }
    var overlaysVisible by remember { mutableStateOf(true) }
    var hudRevision by remember { mutableIntStateOf(0) }
    var fovDialogVisible by remember { mutableStateOf(false) }
    var editingTrain by remember { mutableStateOf(OpticsTrainId.PRIMARY) }
    var activeTrain by remember(opticsPrefs) {
        mutableStateOf(StarMapOpticsPrefs.loadActive(opticsPrefs))
    }
    var showFovOverlay by remember(opticsPrefs) {
        mutableStateOf(opticsPrefs.getBoolean(StarMapOpticsPrefs.SHOW_OVERLAY, true))
    }
    var telescopes by remember(opticsPrefs) { mutableStateOf(initialTelescopes) }
    var eyepieces by remember(opticsPrefs) { mutableStateOf(initialEyepieces) }
    var cameras by remember(opticsPrefs) { mutableStateOf(initialCameras) }
    var primaryTrain by remember(opticsPrefs, resolvedOptics.primarySensor) {
        mutableStateOf(
            sanitizeSharedOpticsTrain(
                if (opticsPrefs.contains("star_map_fov_mode") || resolvedOptics.primarySensor != null) {
                    StarMapOpticsPrefs.loadPrimary(opticsPrefs)
                } else {
                    OpticsTrainConfig(
                        id = OpticsTrainId.PRIMARY,
                        mode = FovInstrumentMode.EYEPIECE,
                        telescopeId = "scope_80_500",
                        eyepieceId = "ep_25_50"
                    )
                },
                initialTelescopes,
                initialEyepieces
            )
        )
    }
    var secondaryTrain by remember(opticsPrefs, resolvedOptics.secondarySensor) {
        mutableStateOf(
            sanitizeSharedOpticsTrain(
                StarMapOpticsPrefs.loadSecondary(
                    opticsPrefs,
                    hasConnectedCamera = resolvedOptics.secondarySensor != null
                ),
                initialTelescopes,
                initialEyepieces
            )
        )
    }
    var mosaicConfig by remember(opticsPrefs) {
        mutableStateOf(
            StarMapMosaicConfig(
                rows = opticsPrefs.getInt(StarMapMosaicConfig.ROWS_PREF, 1),
                columns = opticsPrefs.getInt(StarMapMosaicConfig.COLUMNS_PREF, 1),
                overlapPercent = opticsPrefs.getInt(StarMapMosaicConfig.OVERLAP_PREF, 10),
                showPanelNumbers = opticsPrefs.getBoolean(
                    StarMapMosaicConfig.SHOW_NUMBERS_PREF,
                    true
                ),
                traversal = com.indigo.mobileobservatory.astro.MosaicTraversal.fromPref(
                    opticsPrefs.getString(StarMapMosaicConfig.TRAVERSAL_PREF, null)
                ),
                startCorner = com.indigo.mobileobservatory.astro.MosaicStartCorner.fromPref(
                    opticsPrefs.getString(StarMapMosaicConfig.START_CORNER_PREF, null)
                )
            ).normalized()
        )
    }
    var positionAngleText by remember { mutableStateOf("0") }
    var angleCalibration by remember(resolvedPlatform) {
        mutableStateOf(
            SensorAngleConfiguration(
                offsetDeg = resolvedPlatform.getPreference(
                    SensorAnglePreferenceKeys.OFFSET
                )?.toDoubleOrNull() ?: 0.0,
                reversed = resolvedPlatform.getPreference(
                    SensorAnglePreferenceKeys.REVERSED
                ) == "true"
            )
        )
    }
    fun updateAngleCalibration(next: SensorAngleConfiguration) {
        angleCalibration = next
        resolvedPlatform.putPreference(SensorAnglePreferenceKeys.OFFSET, next.offsetDeg.toString())
        resolvedPlatform.putPreference(
            SensorAnglePreferenceKeys.REVERSED,
            next.reversed.toString()
        )
    }
    var followPhone by remember { mutableStateOf(false) }
    var phoneFollowFailed by remember { mutableStateOf(false) }
    var phoneFollowHasSample by remember { mutableStateOf(false) }
    var phoneOrientation by remember { mutableStateOf<StarMapOrientationSample?>(null) }
    var starMapTimeManual by remember {
        mutableStateOf(resolvedPlatform.getPreference("star_map_epoch_millis")?.toLongOrNull() != null)
    }
    var starMapEpochMillis by remember {
        mutableStateOf(
            resolvedPlatform.getPreference("star_map_epoch_millis")?.toLongOrNull()?.takeIf { it > 0L }
                ?: resolvedPlatform.nowEpochMillis()
        )
    }
    var starMapTimeDialogVisible by remember { mutableStateOf(false) }
    var starMapTimeText by remember { mutableStateOf("") }
    var starMapTimeError by remember { mutableStateOf(false) }
    var onlineDssEnabled by remember {
        mutableStateOf(resolvedPlatform.supportsOnlineSurvey && resolvedPlatform.initialOnlineSurveyEnabled())
    }
    var hipsCacheBytes by remember { mutableStateOf(resolvedPlatform.imageryCacheBytes()) }
    var confirmedTrains by remember(resolvedPlatform) {
        mutableStateOf(
            OpticsTrainId.entries.filter {
                resolvedPlatform.getPreference(
                    "star_map_${it.prefValue()}_pointing_optics_confirmed"
                ) == "true"
            }.toSet()
        )
    }

    fun wakeHud() {
        overlaysVisible = true
        hudRevision += 1
    }

    fun persistOptics() {
        val optics = StarMapOpticsPrefs.snapshot(
            primaryTrain,
            secondaryTrain,
            activeTrain,
            showFovOverlay
        )
        optics.strings.forEach { (key, value) -> resolvedPlatform.putPreference(key, value) }
        optics.bools.forEach { (key, value) -> resolvedPlatform.putPreference(key, value.toString()) }
        resolvedPlatform.putPreference(
            UserOpticsCatalog.TELESCOPES_KEY,
            UserOpticsCatalog.formatTelescopes(telescopes)
        )
        resolvedPlatform.putPreference(
            UserOpticsCatalog.EYEPIECES_KEY,
            UserOpticsCatalog.formatEyepieces(eyepieces)
        )
        resolvedPlatform.putPreference(
            UserOpticsCatalog.CAMERAS_KEY,
            UserOpticsCatalog.formatCameras(cameras)
        )
        resolvedPlatform.putPreference(StarMapMosaicConfig.ROWS_PREF, mosaicConfig.rows.toString())
        resolvedPlatform.putPreference(
            StarMapMosaicConfig.COLUMNS_PREF,
            mosaicConfig.columns.toString()
        )
        resolvedPlatform.putPreference(
            StarMapMosaicConfig.OVERLAP_PREF,
            mosaicConfig.overlapPercent.toString()
        )
        resolvedPlatform.putPreference(
            StarMapMosaicConfig.SHOW_NUMBERS_PREF,
            mosaicConfig.showPanelNumbers.toString()
        )
        resolvedPlatform.putPreference(
            StarMapMosaicConfig.TRAVERSAL_PREF,
            mosaicConfig.traversal.name
        )
        resolvedPlatform.putPreference(
            StarMapMosaicConfig.START_CORNER_PREF,
            mosaicConfig.startCorner.name
        )
    }

    LaunchedEffect(
        sessionUiKey,
        selectedTarget,
        selectedByUi,
        interaction,
        searchQuery,
        skyStyle,
        atmosphereVisible,
        landscapeVisible,
        overlaysLocked
    ) {
        StarMapUiSessionStore.save(
            sessionUiKey,
            StarMapRestoredState(
                selectedTarget = selectedTarget,
                selectedByUi = selectedByUi,
                interaction = interaction,
                searchQuery = searchQuery,
                skyStyle = skyStyle,
                atmosphereVisible = atmosphereVisible,
                landscapeVisible = landscapeVisible,
                overlaysLocked = overlaysLocked
            )
        )
    }
    LaunchedEffect(
        state.targets.selected?.id,
        state.targets.selected?.name,
        state.targets.selected?.raHours,
        state.targets.selected?.decDegrees,
        state.targets.selected?.frame,
        state.targets.selected?.hasPosition
    ) {
        val incoming = state.targets.selected ?: return@LaunchedEffect
        fun normalized(value: String) = value.lowercase().filter { it.isLetterOrDigit() }
        val current = selectedTarget
        val sameUiTarget = selectedByUi && current != null &&
            listOf(
                normalized(current.name),
                normalized(current.id.removePrefix("sky:"))
            ).filter(String::isNotEmpty).any { key ->
                listOf(incoming.name, incoming.id).plus(incoming.aliases)
                    .any { candidate -> normalized(candidate) == key }
            }
        if (sameUiTarget) {
            return@LaunchedEffect
        }
        if (selectedTarget?.id != incoming.id ||
            selectedTarget?.name != incoming.name ||
            selectedTarget?.raHours != incoming.raHours ||
            selectedTarget?.decDegrees != incoming.decDegrees ||
            selectedTarget?.frame != incoming.frame
        ) {
            selectedTarget = incoming
            selectedByUi = false
            interaction = interaction.selectTarget()
            focusRequest += 1
        }
    }
    LaunchedEffect(starMapTimeManual) {
        if (starMapTimeManual) return@LaunchedEffect
        while (true) {
            starMapEpochMillis = resolvedPlatform.nowEpochMillis()
            delay(60_000L)
        }
    }

    val canGoto = state.canControl && mount.connected && mount.canGoto && !mount.busy
    val canSync = state.canControl && mount.connected && mount.canSync && !mount.busy
    val selectedHasPosition = selectedTarget?.hasPosition == true
    val supportsGotoSelected = mount.connected && mount.canGoto && selectedHasPosition
    val supportsSyncSelected = mount.connected && mount.canSync && selectedHasPosition
    val canGotoSelected = canGoto && selectedHasPosition
    val canSyncSelected = canSync && selectedHasPosition
    val canManualMove = state.canControl && mount.canHoldManualMove &&
        (!mount.busy || mount.manualMotion || mount.manualDirection != null)
    val canHome = state.canControl && mount.connected && mount.canHome && !mount.busy
    val followAvailable = mountConnectedWithPosition(mount)
    val effectiveFollowMount = followMount && followAvailable
    val effectivePhoneFollow = followPhone &&
        resolvedPlatform.supportsOrientationSensor && !phoneFollowFailed
    val tolerance = StarMapPrecisionTolerance.currentArcmin(precisionTolerance)
    val slewRate = remember(mount.slewRate) { MountSlewRate.fromStoredName(mount.slewRate) }
    val motionState = mount.toMountMotionState()
    val showGlobalStop = motionState.showsGlobalStop
    val activeConfig = if (activeTrain == OpticsTrainId.PRIMARY) primaryTrain else secondaryTrain
    val editingConfig = if (editingTrain == OpticsTrainId.PRIMARY) primaryTrain else secondaryTrain
    val primarySensors = remember(resolvedOptics.primarySensor, cameras) {
        listOfNotNull(resolvedOptics.primarySensor?.copy(id = OpticsEquipment.CONNECTED_SENSOR_ID)) +
            cameras.filter { it.id != OpticsEquipment.CONNECTED_SENSOR_ID }
    }
    val secondarySensors = remember(resolvedOptics.secondarySensor, cameras) {
        listOfNotNull(resolvedOptics.secondarySensor?.copy(id = OpticsEquipment.CONNECTED_SENSOR_ID)) +
            cameras.filter { it.id != OpticsEquipment.CONNECTED_SENSOR_ID }
    }
    val activeSensors = if (activeTrain == OpticsTrainId.PRIMARY) primarySensors else secondarySensors
    val editingSensors = if (editingTrain == OpticsTrainId.PRIMARY) primarySensors else secondarySensors
    val hostFovClient = remember(actions.mount) {
        actions.mount as? StarMapHostFovClient
    }
    val activeFovRequest = remember(activeConfig, telescopes, eyepieces, activeSensors) {
        activeConfig.toFovRequest(telescopes, eyepieces, activeSensors)
    }
    val editingFovRequest = remember(editingConfig, telescopes, eyepieces, editingSensors) {
        editingConfig.toFovRequest(telescopes, eyepieces, editingSensors)
    }
    var activeComputation by remember { mutableStateOf<FovComputation?>(null) }
    var editingComputation by remember { mutableStateOf<FovComputation?>(null) }
    var editingFovState by remember { mutableStateOf(StarMapFovUiState.PENDING) }
    LaunchedEffect(
        activeFovRequest,
        hostFovClient,
        state.canControl,
        state.control.isController,
        state.phase
    ) {
        val request = activeFovRequest
        val client = hostFovClient
        activeComputation = null
        if (request == null) {
            return@LaunchedEffect
        }
        if (client == null) {
            val local = computeStarMapFovWithHostRust(request)
            activeComputation = local
            return@LaunchedEffect
        }
        if (!state.canControl || !state.control.isController) {
            return@LaunchedEffect
        }
        delay(120L)
        val result = client.computeStarMapFov(request)
        activeComputation = result
    }
    LaunchedEffect(
        editingFovRequest,
        hostFovClient,
        state.canControl,
        state.control.isController,
        state.phase
    ) {
        val request = editingFovRequest
        val client = hostFovClient
        editingComputation = null
        if (request == null) {
            editingFovState = StarMapFovUiState.INCOMPLETE
            return@LaunchedEffect
        }
        if (client == null) {
            val local = computeStarMapFovWithHostRust(request)
            editingComputation = local
            editingFovState = if (local != null) StarMapFovUiState.READY else StarMapFovUiState.UNAVAILABLE
            return@LaunchedEffect
        }
        if (!state.canControl || !state.control.isController) {
            editingFovState = StarMapFovUiState.UNAVAILABLE
            return@LaunchedEffect
        }
        editingFovState = StarMapFovUiState.PENDING
        delay(120L)
        val result = client.computeStarMapFov(request)
        editingComputation = result
        editingFovState = if (result != null) StarMapFovUiState.READY else StarMapFovUiState.UNAVAILABLE
    }
    val rotator = state.equipment.rotator
    // The finder has independent roll. Its angle cannot calibrate the main rotator.
    val solvedPositionAngle = state.plateSolve.rotationDeg.takeIf { state.plateSolve.auxiliaryCamera == null }
    val sensorAngleSessionKey = sensorAngleAuthorityKey(state)
    val sensorAngleInput = sensorAngleUiInput(
        hasSelectedTarget = selectedTarget != null,
        skyPositionAngleText = positionAngleText,
        configuration = angleCalibration,
        rotatorConnected = rotator.connected,
        rotatorAngleDegrees = rotator.angleDegrees,
        solvedSkyPositionAngleDeg = solvedPositionAngle
    )
    val sensorAngleResult = rememberSensorAngleUiResult(
        hostClient = hostFovClient,
        sessionKey = sensorAngleSessionKey,
        input = sensorAngleInput
    )
    val sensorAngleComputation = sensorAngleResult.computation
    val adjustSensorAngle = rememberSensorAngleAdjuster(
        hostClient = hostFovClient,
        sessionKey = sensorAngleSessionKey,
        currentText = positionAngleText,
        onTextChange = { positionAngleText = it }
    )
    val targetMechanicalAngle = if (rotator.connected) {
        sensorAngleComputation?.targetMechanicalAngleDeg
    } else null
    val sensorAngleError = if (rotator.connected && solvedPositionAngle != null) {
        sensorAngleComputation?.angularErrorDeg
    } else null
    val sensorAngleModel = if (selectedTarget != null) {
        StarMapPageSensorAngle(
            text = positionAngleText,
            previewActive = showFovOverlay && activeComputation?.mode == FovInstrumentMode.SENSOR,
            solvedAngleText = sensorAngleComputation?.normalizedSolvedSkyPositionAngleDeg
                ?.let(::formatSensorAngleText),
            angleErrorDeg = sensorAngleError,
            rotatorConnected = rotator.connected,
            rotatorMechanicalAngleDeg = rotator.angleDegrees,
            targetMechanicalAngleDeg = targetMechanicalAngle,
            calibrationOffsetDeg = angleCalibration.offsetDeg,
            calibrationReversed = angleCalibration.reversed,
            canCalibrateRotator = solvedPositionAngle != null && state.canControl &&
                !rotator.moving && sensorAngleComputation?.calibratedOffsetDeg != null,
            canMoveRotator = state.canControl && rotator.connected && !rotator.moving &&
                targetMechanicalAngle != null,
            canAddMosaicToSequence = state.canControl && state.capabilities.sequence,
            angularControlsEnabled = sensorAngleComputation != null,
            hostUnavailable = sensorAngleResult.unavailable && state.canControl
        )
    } else null
    val details = rememberCenterDetails(centerAuthority, mount.precisionGotoPhase,
        mount.precisionGotoActive, mount.auxiliaryProgress?.id, includeMain = state.canControl)
    val centering = rememberHostCentering(state, actions, selectedTarget, tolerance, onStart = details.open)
    if (details.visible && state.canControl) {
        if (mount.auxiliaryProgress != null) HostCenterProgress(state, actions, details.close)
        else CenteringProgressDialog("", mount.precisionGotoActive, mount.precisionGotoMessage.orEmpty(),
            mount.precisionGotoPhase == "FAILED", actions.mount::stopMountMotion, details.close, compact = true) {}
    }
    val precisionProgressText = mount.precisionGotoMessage?.takeIf { details.available }
    val trainName = UserOpticsCatalog.combinationName(activeConfig, telescopes, eyepieces, activeSensors)
    val starMapCurrentLabel = stringResource(Res.string.wf_fov_mount_estimate)
    val starMapTargetLabel = stringResource(Res.string.star_map_fov_target)
    val phoneFollowCaption = stringResource(when {
        !resolvedPlatform.supportsOrientationSensor -> Res.string.sky_phone_follow_unavailable
        phoneFollowFailed -> Res.string.sky_phone_follow_failed
        followPhone && !phoneFollowHasSample -> Res.string.sky_phone_follow_waiting
        mapMount.siteLatitudeDeg == null || mapMount.siteLongitudeDeg == null -> Res.string.sky_phone_follow_magnetic
        else -> Res.string.sky_phone_follow_hint
    })
    val overlayRequest = remember(
        showFovOverlay, exposure, activeComputation, mount.raHours, mount.decDegrees,
        selectedTarget?.raHours, selectedTarget?.decDegrees, selectedTarget?.frame,
        positionAngleText, mosaicConfig, trainName, starMapCurrentLabel, starMapTargetLabel
    ) {
        StarMapOverlayRequest(
            show = showFovOverlay && exposure == null,
            computation = activeComputation,
            currentAnchor = if (mount.raHours != null && mount.decDegrees != null)
                ObservatoryOverlayAnchor(mount.raHours, mount.decDegrees, "JNOW") else null,
            targetAnchor = selectedTarget?.takeIf { it.hasPosition }?.let {
                ObservatoryOverlayAnchor(it.raHours, it.decDegrees, it.frame)
            },
            currentLabel = "$starMapCurrentLabel · $trainName".trim(),
            targetLabel = trainName.trim(),
            positionAngleDeg = positionAngleText.toDoubleOrNull() ?: 0.0,
            mosaic = mosaicConfig,
            zoomTarget = fovDialogVisible
        )
    }
    val dialogsVisible = showPicker || searchDialogVisible || gotoConfirmation != null ||
        syncConfirmation != null || precisionConfirmation != null || centering?.confirming == true ||
        details.visible ||
        fovDialogVisible || starMapTimeDialogVisible || showSiteDialog
    LaunchedEffect(overlaysVisible, overlaysLocked, hudPointerActive, hudRevision, interaction,
        dialogsVisible, showGlobalStop) {
        if (!overlaysVisible || overlaysLocked || hudPointerActive || showGlobalStop || dialogsVisible ||
            interaction.targetExpanded || interaction.panel != StarMapCornerPanel.NONE
        ) return@LaunchedEffect
        delay(4_000L)
        if (!overlaysLocked && !hudPointerActive && !dialogsVisible &&
            interaction.panel == StarMapCornerPanel.NONE && !interaction.targetExpanded
        ) overlaysVisible = false
    }
    if (searchDialogVisible) {
        val searchResults = remember(catalog, searchQuery) {
            searchStarMapTargets(catalog, searchQuery)
        }
        StarMapSearchDialog(
            query = searchQuery,
            onQueryChange = { value ->
                searchQuery = value
                actions.mount.setTargetQuery(value)
            },
            results = searchResults.map { it.toStarMapSearchItem() },
            onSelect = { item ->
                catalog.firstOrNull { it.id == item.id }?.let { target ->
                    val nextInteraction = interaction.selectTarget()
                    selectedTarget = target
                    selectedByUi = true
                    interaction = nextInteraction
                    StarMapUiSessionStore.selectTarget(sessionUiKey, target, nextInteraction)
                    focusRequest += 1
                    actions.mount.selectTarget(target)
                }
                searchDialogVisible = false
                searchQuery = ""
                wakeHud()
            },
            onDismiss = {
                searchDialogVisible = false
                searchQuery = ""
            }
        )
    }

    gotoConfirmation?.let { target ->
        StarMapGotoConfirmation(
            targetName = target.name,
            coordinates = target.coordinatesText(),
            onConfirm = {
                gotoConfirmation = null
                if (canGoto && target.hasPosition) {
                    actions.mount.goto(
                        target.name,
                        target.raHours,
                        target.decDegrees,
                        target.frame
                    )
                }
            },
            onDismiss = { gotoConfirmation = null }
        )
    }

    syncConfirmation?.let { target ->
        StarMapSyncConfirmation(
            targetName = target.name,
            coordinates = target.coordinatesText(),
            onConfirm = {
                syncConfirmation = null
                if (canSync && target.hasPosition) {
                    actions.mount.sync(
                        target.name,
                        target.raHours,
                        target.decDegrees,
                        target.frame
                    )
                }
            },
            onDismiss = { syncConfirmation = null }
        )
    }

    precisionConfirmation?.let { target ->
        val ready = mainRequest.ready && centering?.mainAvailable == true
        val initial = remember {
            MainCenterSettings(5_000_000f, 30f, null, state.plateSolve.hints.focalLengthMm?.toFloat(), true)
        }
        MainCenterConfirmation(target.name, target.coordinatesText(), tolerance, initial,
            sync = mount.canSync, enabled = ready, hostDefaultsOnly = !mount.canSetMainCenterSettings,
            onConfirm = { settings ->
                if (ready) mainRequest.consume(target) {
                    actions.mount.startPrecisionGoto(
                        target.name, target.raHours, target.decDegrees, target.frame, tolerance,
                        settings.takeIf { mount.canSetMainCenterSettings }
                    )
                }
            },
            onDismiss = mainRequest::dismiss)
    }

    StarMapPage(
        modifier = Modifier.fillMaxSize(),
        showConnectMountHint = true,
        sensorAngle = sensorAngleModel,
        mapContent = { mapModifier, cuts ->
            key(mapReloadKey) {
                ObservatoryStellariumMapHost(
                    selectedTarget = selectedTarget?.takeIf { it.hasPosition },
                    mount = mapMount,
                    skyStyle = skyStyle,
                    atmosphereVisible = atmosphereVisible,
                    landscapeVisible = landscapeVisible,
                    horizonProfileJson = horizonProfileJson,
                    showHorizonProfile = horizonProfileJson != null && LocalStarMapHorizonControls.current.showCustomHorizon,
                    timeEpochMillis = starMapEpochMillis,
                    followMount = effectiveFollowMount,
                    mountFocusRequest = mountFocusRequest,
                    savedView = initialSavedView.takeIf { exposure == null },
                    cutouts = cuts,
                    visible = !dialogsVisible,
                    focusRequest = focusRequest,
                    exposure = exposure,
                    onlineSurveyEnabled = onlineDssEnabled,
                    overlayRequest = overlayRequest,
                    phoneFollow = effectivePhoneFollow,
                    phoneOrientation = phoneOrientation,
                    onBlankTap = {
                        if (!overlaysVisible) {
                            wakeHud()
                        } else {
                            interaction = interaction.dismissTopLayer()
                        }
                    },
                    onFollowMountChanged = { enabled ->
                        followMount = enabled
                    },
                    onPhoneFollowChanged = { enabled ->
                        followPhone = enabled && resolvedPlatform.supportsOrientationSensor
                        if (!followPhone) resolvedPlatform.stopOrientationFollow()
                    },
                    onViewChanged = if (exposure == null) {
                        { view -> StarMapUiSessionStore.updateView(sessionUiKey, view) }
                    } else {
                        {}
                    },
                    onSelection = { selection ->
                        val target = ObservatoryTargetUi(
                            id = "sky:${selection.name}",
                            name = selection.name,
                            type = starMapType,
                            raHours = selection.raHours,
                            decDegrees = selection.decDegrees,
                            aliases = (listOf(selection.name) + selection.designations)
                                .map { it.removePrefix("NAME ").trim() }
                                .filter(String::isNotEmpty)
                                .distinct(),
                            frame = selection.frame,
                            solarBody = com.indigo.mobileobservatory.ui.model.pointingSolarBody(selection.designations)
                        )
                        val nextInteraction = interaction.selectTarget()
                        selectedTarget = target
                        selectedByUi = true
                        interaction = nextInteraction
                        StarMapUiSessionStore.selectTarget(sessionUiKey, target, nextInteraction)
                        actions.mount.selectTarget(target)
                    },
                    modifier = mapModifier.testTag("stellarium-map")
                )
            }
        },
        selection = StarMapPageSelection(
            target = selectedTarget,
            cardVisible = interaction.targetCardVisible,
            cardExpanded = interaction.targetExpanded,
            panel = interaction.panel
        ),
        layout = StarMapPageLayout(
            // The target picker is an opaque full-screen overlay. Remove the map HUD
            // from composition while it is open so Compose Web never reuses a
            // semantics node id after a subtree was hidden, and so no HUD control
            // stays clickable or readable underneath the picker.
            overlaysVisible = overlaysVisible && !showPicker,
            overlaysLocked = overlaysLocked,
            showGlobalStop = showGlobalStop && !showPicker,
            motionState = motionState,
            globalStopDetail = mount.precisionGotoMessage?.takeIf(String::isNotBlank),
            hasObserverSite = observerSite != null,
            observerSiteLabel = observerSiteLabel
        ),
        mount = StarMapPageMount(
            connected = mount.connected,
            canGoto = canGotoSelected,
            canSync = canSyncSelected,
            supportsGoto = supportsGotoSelected,
            supportsSync = supportsSyncSelected,
            canManualMove = mount.canManualMove,
            canSetSlewRate = mount.canSetSlewRate,
            canHome = mount.canHome,
            homeEnabled = canHome,
            moveEnabled = canManualMove,
            slewRate = slewRate,
            precisionProgressText = precisionProgressText ?: mount.auxiliaryProgress?.target?.name,
            centering = centering,
            followAvailable = followAvailable,
            followMount = followMount,
            followPhone = followPhone,
            phoneFollowAvailable = resolvedPlatform.supportsOrientationSensor,
            phoneFollowCaption = phoneFollowCaption,
            pointingSourceCaption = mountSourceCaption
        ),
        optics = StarMapPageOptics(
            activeTrain = activeTrain,
            showFovOverlay = showFovOverlay,
            starMapTimeLabel = formatStarMapTime(starMapEpochMillis),
            hipsCacheSizeLabel = formatStarMapCacheSize(hipsCacheBytes),
            onlineDssEnabled = onlineDssEnabled,
            onlineSurveyAvailable = resolvedPlatform.supportsOnlineSurvey,
            imageryCacheAvailable = resolvedPlatform.supportsImageryCache,
            atmosphereVisible = atmosphereVisible,
            landscapeVisible = landscapeVisible,
            skyStyle = skyStyle,
            precisionToleranceText = precisionTolerance
        ),
        actions = StarMapPageActions(
            onHudInteraction = ::wakeHud,
            onHudPointerStateChange = { pressed ->
                hudPointerActive = pressed
                if (pressed) wakeHud()
            },
            onPanelChange = { panel ->
                interaction = interaction.openPanel(panel)
                if (panel == StarMapCornerPanel.SKY) {
                    hipsCacheBytes = resolvedPlatform.imageryCacheBytes()
                }
            },
            onOpenTargets = {
                showPicker = true
                wakeHud()
            },
            onOpenSearch = {
                searchQuery = ""
                searchDialogVisible = true
                wakeHud()
            },
            onOpenLocation = {
                wakeHud()
                showSiteDialog = true
            },
            onOpenPushTo = {
                val target = selectedTarget
                if (target == null) actions.navigation.openPushTo() else {
                    actions.mount.selectTarget(target)
                    actions.navigation.openPushToTarget(target)
                }
            },
            onPushToTarget = selectedTarget?.let { target ->
                {
                    actions.mount.selectTarget(target)
                    actions.navigation.openPushToTarget(target)
                }
            },
            onOpenPreparation = {
                wakeHud()
                actions.navigation.openPreparation()
            },
            onShowCurrentTarget = {
                interaction = interaction.selectTarget()
                wakeHud()
            },
            onReloadMap = {
                initialSavedView = StarMapUiSessionStore.load(sessionUiKey).view
                mapReloadKey += 1
                wakeHud()
            },
            onDismissTargetCard = {
                interaction = interaction.dismissTopLayer()
            },
            onToggleTargetDetails = {
                interaction = interaction.copy(targetExpanded = !interaction.targetExpanded)
                wakeHud()
            },
            onGoto = {
                if (canGotoSelected) gotoConfirmation = selectedTarget
            },
            onSync = {
                if (canSyncSelected) syncConfirmation = selectedTarget
            },
            onPrecisionDetails = details.open.takeIf { details.available },
            onGlobalStopDetails = details.open.takeIf { mount.precisionGotoActive },
            onPrecisionGoto = {
                if (canGotoSelected && centering?.mainAvailable == true) mainRequest.open(selectedTarget)
            },
            onUseCapture = {
                actions.capture.setTargetName(selectedTarget?.name)
            },
            useCaptureEnabled = state.canControl && state.camera.connected,
            showSequenceAction = state.canAddTargetToSequence,
            sequenceEnabled = state.canControl && state.capabilities.sequence,
            onAddToSequence = {
                selectedTarget?.let(actions.tasks::addToSequence)
            },
            onSlewRateChange = { actions.mount.setSlewRate(it.name) },
            onManualMoveStart = { actions.mount.startManualMove(it) },
            onManualMoveStop = { _ -> actions.mount.stopManualMove() },
            onStopMount = actions.mount::stopMountMotion,
            onConfirmHome = {
                if (canHome) actions.mount.goHome()
            },
            onFollowMountChange = { enabled ->
                followMount = enabled && followAvailable
                if (followMount) mountFocusRequest += 1
                wakeHud()
            },
            onFollowPhoneChange = { enabled ->
                if (enabled) {
                    followMount = false
                    phoneFollowHasSample = false
                    phoneFollowFailed = false
                    followPhone = resolvedPlatform.startOrientationFollow(
                        mapMount.siteLatitudeDeg,
                        mapMount.siteLongitudeDeg
                    ) { sample ->
                        phoneOrientation = sample
                        phoneFollowHasSample = true
                    }
                    if (!followPhone) phoneFollowFailed = true
                } else {
                    followPhone = false
                    resolvedPlatform.stopOrientationFollow()
                }
                wakeHud()
            },
            onCenterOnPointing = {
                if (followAvailable) {
                    followMount = true
                    mountFocusRequest += 1
                    wakeHud()
                }
            },
            onRefreshPointing = actions.mount::readMountCoordinates,
            onActiveTrainChange = {
                activeTrain = it
                persistOptics()
                wakeHud()
            },
            onOpenFov = {
                editingTrain = activeTrain
                fovDialogVisible = true
                wakeHud()
            },
            onOpenTimeSettings = {
                starMapTimeText = formatStarMapTime(starMapEpochMillis)
                starMapTimeError = false
                starMapTimeDialogVisible = true
                wakeHud()
            },
            onShowFovOverlayChange = {
                showFovOverlay = it
                persistOptics()
                wakeHud()
            },
            onPrecisionToleranceChange = { value ->
                precisionTolerance = StarMapPrecisionTolerance.update(resolvedPlatform, value)
            },
            onEquatorialGridChange = { skyStyle = skyStyle.copy(equatorialGrid = it) },
            onAzimuthalGridChange = { skyStyle = skyStyle.copy(azimuthalGrid = it) },
            onMeridianChange = { skyStyle = skyStyle.copy(meridian = it) },
            onEclipticChange = { skyStyle = skyStyle.copy(ecliptic = it) },
            onConstellationLinesChange = { skyStyle = skyStyle.copy(constellationLines = it) },
            onConstellationLabelsChange = { skyStyle = skyStyle.copy(constellationLabels = it) },
            onConstellationBoundsChange = { skyStyle = skyStyle.copy(constellationBounds = it) },
            onStarHintsChange = { skyStyle = skyStyle.copy(starHints = it) },
            onAtmosphereChange = { atmosphereVisible = it },
            onLandscapeChange = { landscapeVisible = it },
            onOnlineDssChange = { enabled ->
                if (resolvedPlatform.supportsOnlineSurvey) {
                    onlineDssEnabled = enabled
                    resolvedPlatform.setOnlineSurveyEnabled(enabled)
                }
            },
            onOverlaysLockedChange = {
                overlaysLocked = it
                overlaysVisible = true
                hudRevision += 1
            },
            onRefreshHipsCache = {
                hipsCacheBytes = resolvedPlatform.imageryCacheBytes()
            },
            onClearHipsCache = {
                resolvedPlatform.clearImageryCache()
                hipsCacheBytes = resolvedPlatform.imageryCacheBytes()
            },
            onSensorAngleChange = { positionAngleText = it },
            onSensorAngleAdjust = adjustSensorAngle,
            onUseSolvedSensorAngle = {
                sensorAngleComputation?.normalizedSolvedSkyPositionAngleDeg?.let {
                    positionAngleText = formatSensorAngleText(it)
                }
            },
            onRotatorReversedChange = { reversed ->
                updateAngleCalibration(angleCalibration.copy(reversed = reversed))
            },
            onCalibrateRotator = {
                val calibrated = sensorAngleComputation?.calibratedOffsetDeg
                if (calibrated != null && solvedPositionAngle != null &&
                    state.canControl && !rotator.moving
                ) {
                    updateAngleCalibration(angleCalibration.copy(offsetDeg = calibrated))
                }
            },
            onMoveRotatorToComposition = {
                val target = sensorAngleComputation?.targetMechanicalAngleDeg
                if (target != null && state.canControl && rotator.connected && !rotator.moving) {
                    actions.equipment.moveRotatorTo(target)
                }
            },
            onAddMosaicToSequence = if (state.canAddTargetToSequence) {
                val target = selectedTarget
                if (target != null) ({ actions.tasks.addToSequence(target) }) else null
            } else null,
            onCenterOnTarget = {
                focusRequest += 1
                overlaysVisible = true
            },
            onCenterOnMount = if (followAvailable) {
                {
                    mountFocusRequest += 1
                    overlaysVisible = true
                }
            } else null
        )
    )

    ObservatoryPopupBackHandler(
        enabled = !dialogsVisible && !showSiteDialog &&
            (interaction.panel != StarMapCornerPanel.NONE || interaction.targetCardVisible)
    ) {
        interaction = interaction.dismissTopLayer()
        wakeHud()
    }

    if (starMapTimeDialogVisible) {
        StarMapTimeDialog(
            initialText = formatStarMapTime(starMapEpochMillis),
            nowMillis = { resolvedPlatform.nowEpochMillis() },
            onApply = { epochMillis, manual ->
                starMapEpochMillis = epochMillis
                starMapTimeManual = manual
                resolvedPlatform.putPreference(
                    "star_map_epoch_millis",
                    if (manual) epochMillis.toString() else null
                )
                starMapTimeDialogVisible = false
                wakeHud()
            },
            onDismiss = { starMapTimeDialogVisible = false }
        )
    }

    if (fovDialogVisible) {
        val fovStatusText = if (editingComputation == null) {
            when (editingFovState) {
                StarMapFovUiState.PENDING ->
                    stringResource(Res.string.star_parity_fov_host_pending)
                StarMapFovUiState.UNAVAILABLE ->
                    stringResource(Res.string.star_parity_fov_host_unavailable)
                StarMapFovUiState.READY,
                StarMapFovUiState.INCOMPLETE -> null
            }
        } else null
        StarMapFovSheet(
            editingTrain = editingTrain,
            config = editingConfig,
            telescopes = telescopes,
            eyepieces = eyepieces,
            sensors = editingSensors,
            showOverlay = showFovOverlay,
            computation = editingComputation,
            statusText = fovStatusText,
            mosaicConfig = mosaicConfig,
            positionAngleText = positionAngleText,
            onEditingTrainChange = { editingTrain = it },
            onConfigChange = { updated ->
                val previous = if (updated.id == OpticsTrainId.PRIMARY) primaryTrain else secondaryTrain
                if (updated.id == OpticsTrainId.PRIMARY) primaryTrain = updated
                else secondaryTrain = updated
                if (previous != updated) {
                    confirmedTrains = confirmedTrains - updated.id
                    resolvedPlatform.putPreference(
                        opticsConfirmationKey(updated.id),
                        "false"
                    )
                }
                showFovOverlay = true
                persistOptics()
                wakeHud()
            },
            onMosaicConfigChange = {
                mosaicConfig = it.normalized()
                showFovOverlay = true
                persistOptics()
                wakeHud()
            },
            onPositionAngleChange = {
                positionAngleText = it
                showFovOverlay = true
            },
            onShowOverlayChange = {
                showFovOverlay = it
                persistOptics()
                wakeHud()
            },
            onTelescopesChange = {
                telescopes = it
                showFovOverlay = true
                persistOptics()
                wakeHud()
            },
            onEyepiecesChange = {
                eyepieces = it
                showFovOverlay = true
                persistOptics()
                wakeHud()
            },
            onCamerasChange = {
                cameras = it
                showFovOverlay = true
                persistOptics()
                wakeHud()
            },
            onDismiss = {
                persistOptics()
                fovDialogVisible = false
                wakeHud()
            },
            configurationConfirmed = editingTrain in confirmedTrains,
            onConfirmConfiguration = {
                confirmedTrains = confirmedTrains + editingTrain
                resolvedPlatform.putPreference(
                    opticsConfirmationKey(editingTrain),
                    "true"
                )
                persistOptics()
                wakeHud()
            },
            onInvalidConfigurationDraft = {
                confirmedTrains = confirmedTrains - editingTrain
                resolvedPlatform.putPreference(
                    opticsConfirmationKey(editingTrain),
                    "false"
                )
            }
        )
    }

    if (showSiteDialog) {
        val canReadSite = state.canControl && mount.connected && mount.canRead && mount.canReadSite
        val canWriteSite = state.canControl && mount.connected && mount.canSubmitSite
        ObserverSiteDialog(
            initial = observerSite,
            platform = observerSiteStore,
            onDismiss = {
                savedObserverSite = observerSiteStore.savedSite()
                showSiteDialog = false
            },
            mountSite = mountSiteUi,
            showMountControls = true,
            canReadMountSite = canReadSite,
            canWriteMountSite = canWriteSite,
            mountBusy = mount.busy,
            onReadMountSite = if (canReadSite) ({ actions.mount.readMountSite() }) else null,
            onWriteMountSite = if (canWriteSite) ({
                site -> actions.mount.setMountSite(site.latitudeDeg, site.longitudeDeg)
            }) else null
        )
    }

    if (showPicker) {
        ObservatoryTargetLibraryPage(
            targets = catalog,
            selectedId = selectedTarget?.id,
            showSequenceActions = state.canAddTargetToSequence,
            onGuideTo = { target ->
                val nextInteraction = interaction.selectTarget()
                selectedTarget = target
                selectedByUi = true
                interaction = nextInteraction
                StarMapUiSessionStore.selectTarget(sessionUiKey, target, nextInteraction)
                focusRequest += 1
                actions.mount.selectTarget(target)
                showPicker = false
                actions.navigation.openPushToTarget(target)
            },
            onSelect = { target ->
                val nextInteraction = interaction.selectTarget()
                selectedTarget = target
                selectedByUi = true
                interaction = nextInteraction
                StarMapUiSessionStore.selectTarget(sessionUiKey, target, nextInteraction)
                focusRequest += 1
                actions.mount.selectTarget(target)
                showPicker = false
            },
            onAddToSequence = actions.tasks::addToSequence,
            onDismiss = { showPicker = false },
            modifier = Modifier.fillMaxSize()
        )
    }
}


internal fun ObservatoryTargetUi.coordinatesText(): String =
    if (!hasPosition) "—" else "${formatRa(raHours)}  ${formatDec(decDegrees)}  $frame"

private fun mountConnectedWithPosition(
    mount: com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
): Boolean =
    mount.connected && mount.raHours != null && mount.decDegrees != null

private fun sanitizeSharedOpticsTrain(
    train: OpticsTrainConfig,
    telescopes: List<TelescopeSpec>,
    eyepieces: List<EyepieceSpec>
): OpticsTrainConfig {
    var next = train
    if (telescopes.none { it.id == next.telescopeId }) {
        val spec = telescopes.firstOrNull() ?: return next
        next = next.copy(
            telescopeId = spec.id,
            customTelescopeFl = sharedOpticsNumber(spec.focalLengthMm)
        )
    }
    if (eyepieces.none { it.id == next.eyepieceId }) {
        val spec = eyepieces.firstOrNull() ?: return next
        next = next.copy(
            eyepieceId = spec.id,
            customEyepieceFl = sharedOpticsNumber(spec.focalLengthMm),
            customEyepieceAfov = sharedOpticsNumber(spec.apparentFovDeg)
        )
    }
    return next
}

private fun sharedOpticsNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
