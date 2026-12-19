@file:OptIn(ExperimentalLayoutApi::class)

package com.indigo.mobileobservatory.ui.screens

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountMotionState
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.StarMapGotoConfirmation
import com.indigo.mobileobservatory.ui.components.StarMapSyncConfirmation
import com.indigo.mobileobservatory.ui.components.formatDec
import com.indigo.mobileobservatory.ui.components.formatRa
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryStarMapScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier
) {
    val mount = state.mount
    val catalog = state.targets.catalog
    val starMapType = stringResource(Res.string.observatory_sky_title)
    val mountSourceCaption = mount.motionLabel.ifBlank { stringResource(Res.string.observatory_mount) }
    var selectedTarget by remember { mutableStateOf(state.targets.selected) }
    var interaction by remember {
        mutableStateOf(StarMapInteractionState(targetCardVisible = state.targets.selected != null))
    }
    var showPicker by remember { mutableStateOf(false) }
    var focusRequest by remember { mutableIntStateOf(0) }
    var mountFocusRequest by remember { mutableIntStateOf(0) }
    var mapReloadKey by remember { mutableIntStateOf(0) }
    var followMount by remember { mutableStateOf(false) }
    var precisionTolerance by remember { mutableStateOf("5.0") }
    var skyStyle by remember { mutableStateOf(ObservatorySkyStyle()) }
    var atmosphereVisible by remember { mutableStateOf(false) }
    var landscapeVisible by remember { mutableStateOf(false) }
    var overlaysLocked by remember { mutableStateOf(false) }
    var gotoConfirmation by remember { mutableStateOf<ObservatoryTargetUi?>(null) }
    var syncConfirmation by remember { mutableStateOf<ObservatoryTargetUi?>(null) }
    var precisionConfirmation by remember { mutableStateOf<ObservatoryTargetUi?>(null) }
    var topCutout by remember { mutableStateOf<ObservatoryMapCutout?>(null) }
    var controlsCutout by remember { mutableStateOf<ObservatoryMapCutout?>(null) }
    var targetCutout by remember { mutableStateOf<ObservatoryMapCutout?>(null) }
    var motionCutout by remember { mutableStateOf<ObservatoryMapCutout?>(null) }

    LaunchedEffect(state.targets.selected?.id, state.targets.selected?.name) {
        val incoming = state.targets.selected ?: return@LaunchedEffect
        if (selectedTarget?.id != incoming.id || selectedTarget?.name != incoming.name) {
            selectedTarget = incoming
            interaction = interaction.selectTarget()
            focusRequest += 1
        }
    }

    val canGoto = state.canControl && mount.connected && mount.canGoto && !mount.busy
    val canSync = state.canControl && mount.connected && mount.canSync && !mount.busy
    val selectedHasPosition = selectedTarget?.hasPosition == true
    val canGotoSelected = canGoto && selectedHasPosition
    val canSyncSelected = canSync && selectedHasPosition
    val canManualMove = state.canControl && mount.connected && mount.canManualMove && !mount.busy
    val canHome = state.canControl && mount.connected && mount.canHome && !mount.busy
    val followAvailable = mountConnectedWithPosition(mount)
    val tolerance = precisionTolerance.toDoubleOrNull()?.takeIf { it in 0.5..60.0 }
    val slewRate = remember(mount.slewRate) { MountSlewRate.fromStoredName(mount.slewRate) }
    val manualDirection = remember(mount.manualDirection) {
        runCatching { MountDirection.valueOf(mount.manualDirection.orEmpty().uppercase()) }.getOrNull()
    }
    val motionType = remember(
        mount.precisionGotoActive,
        mount.motion,
        mount.moving
    ) {
        when {
            mount.precisionGotoActive -> MountMotionType.GOTO
            mount.motion.contains("home", ignoreCase = true) -> MountMotionType.HOME
            mount.motion.contains("manual", ignoreCase = true) -> MountMotionType.MANUAL
            mount.motion.contains("solar", ignoreCase = true) -> MountMotionType.SOLAR_SWEEP
            mount.motion.contains("planet", ignoreCase = true) -> MountMotionType.PLANET_TRACKING
            mount.moving || mount.motion.contains("goto", ignoreCase = true) -> MountMotionType.GOTO
            else -> MountMotionType.IDLE
        }
    }
    val motionState = MountMotionState(
        type = motionType,
        label = mount.motionLabel,
        slewing = mount.moving && motionType == MountMotionType.GOTO,
        holdStop = mount.precisionGotoActive,
        manualDirection = manualDirection
    )
    val showGlobalStop = motionState.showsGlobalStop
    val targetCardVisible = selectedTarget != null && interaction.targetCardVisible &&
        interaction.panel == StarMapCornerPanel.NONE && !showGlobalStop
    val dialogsVisible = showPicker || gotoConfirmation != null ||
        syncConfirmation != null || precisionConfirmation != null
    val mapCutouts = listOfNotNull(
        topCutout,
        if (!showGlobalStop) controlsCutout else null,
        if (targetCardVisible) targetCutout else null,
        if (showGlobalStop) motionCutout else null
    )

    LaunchedEffect(showGlobalStop, targetCardVisible) {
        if (showGlobalStop) {
            controlsCutout = null
            targetCutout = null
        } else if (!targetCardVisible) {
            targetCutout = null
        }
        if (!showGlobalStop) motionCutout = null
    }

    if (showPicker) {
        ObservatoryTargetLibraryDialog(
            targets = catalog,
            selectedId = selectedTarget?.id,
            showSequenceActions = state.canControl && state.capabilities.sequence,
            onSelect = { target ->
                selectedTarget = target
                interaction = interaction.selectTarget()
                focusRequest += 1
                actions.mount.selectTarget(target)
                showPicker = false
            },
            onAddToSequence = actions.tasks::addToSequence,
            onDismiss = { showPicker = false }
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
        AlertDialog(
            onDismissRequest = { precisionConfirmation = null },
            title = { Text(stringResource(Res.string.confirm_precision_goto)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(target.name)
                    Text(target.coordinatesText())
                    Text(
                        "${stringResource(Res.string.precision_goto_tolerance)} ≤ " +
                            "${tolerance ?: precisionTolerance}′"
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        precisionConfirmation = null
                        val value = tolerance ?: return@Button
                        if (canGoto && target.hasPosition) {
                            actions.mount.startPrecisionGoto(
                                name = target.name,
                                raHours = target.raHours,
                                decDegrees = target.decDegrees,
                                frame = target.frame,
                                toleranceArcmin = value
                            )
                        }
                    },
                    enabled = canGoto && target.hasPosition && tolerance != null
                ) {
                    Text(stringResource(Res.string.execute_goto))
                }
            },
            dismissButton = {
                TextButton(onClick = { precisionConfirmation = null }) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        )
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val panelMax = minOf(360.dp, maxWidth - 16.dp)
        val availablePanelHeight = minOf(420.dp, (maxHeight - 78.dp).coerceAtLeast(48.dp))
        Box(Modifier.fillMaxSize()) {
            key(mapReloadKey) {
                ObservatoryStellariumMapHost(
                    selectedTarget = selectedTarget?.takeIf { it.hasPosition },
                    mount = mount,
                    skyStyle = skyStyle,
                    atmosphereVisible = atmosphereVisible,
                    landscapeVisible = landscapeVisible,
                    timeEpochMillis = mount.timeEpochMillis,
                    followMount = followMount,
                    mountFocusRequest = mountFocusRequest,
                    cutouts = mapCutouts,
                    visible = !dialogsVisible,
                    focusRequest = focusRequest,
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
                            frame = selection.frame
                        )
                        selectedTarget = target
                        interaction = interaction.selectTarget()
                        actions.mount.selectTarget(target)
                    },
                    modifier = Modifier.fillMaxSize().testTag("stellarium-map")
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .onGloballyPositioned { topCutout = it.toMapCutout() }
                    .padding(8.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StarMapActionStrip {
                        TextButton(
                            onClick = { showPicker = true },
                            modifier = Modifier.testTag("sky-open-targets")
                        ) {
                            Text(stringResource(Res.string.target_library_title))
                        }
                        TextButton(
                            onClick = { showPicker = true },
                            modifier = Modifier.testTag("sky-open-search")
                        ) {
                            Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                            Text(
                                stringResource(Res.string.star_map_search),
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }
                    StarMapActionStrip {
                        TextButton(
                            onClick = actions.mount::readMountSite,
                            modifier = Modifier.testTag("star-map-location")
                        ) {
                            Icon(Icons.Default.LocationOn, null, Modifier.size(18.dp))
                            Text(
                                if (followAvailable) stringResource(Res.string.wf_observer_site)
                                else stringResource(Res.string.sky_set_location),
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                        TextButton(
                            onClick = actions.navigation::openPreparation,
                            modifier = Modifier.testTag("star-map-preparation")
                        ) {
                            Text(stringResource(Res.string.wf_star_map_preparation))
                        }
                        if (selectedTarget != null && !interaction.targetCardVisible) {
                            TextButton(
                                onClick = { interaction = interaction.selectTarget() },
                                modifier = Modifier.testTag("star-map-current-target")
                            ) {
                                Text(stringResource(Res.string.wf_star_map_current_target))
                            }
                        }
                    }
                }
            }

            if (showGlobalStop) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onGloballyPositioned { motionCutout = it.toMapCutout() }
                        .padding(12.dp)
                ) {
                    MountMotionStopBanner(
                        state = motionState,
                        onStop = actions.mount::stopMountMotion,
                        detail = mount.precisionGotoMessage?.takeIf(String::isNotBlank),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Box(Modifier.onGloballyPositioned { controlsCutout = it.toMapCutout() }) {
                        StarMapCornerControls(
                            modifier = Modifier.widthIn(max = panelMax),
                            maxPanelHeight = availablePanelHeight,
                            panel = interaction.panel,
                            onPanelChange = { interaction = interaction.openPanel(it) },
                            mountConnected = mount.connected,
                            followAvailable = followAvailable,
                            pointingSourceCaption = mountSourceCaption,
                            canManualMove = mount.canManualMove,
                            canHome = mount.canHome,
                            homeEnabled = canHome,
                            moveEnabled = canManualMove,
                            mountSlewRate = slewRate,
                            followMount = followMount,
                            followPhone = false,
                            phoneFollowAvailable = false,
                            phoneFollowCaption = "",
                            activeTrain = OpticsTrainId.PRIMARY,
                            showFovOverlay = false,
                            equatorialGrid = skyStyle.equatorialGrid,
                            azimuthalGrid = skyStyle.azimuthalGrid,
                            meridian = skyStyle.meridian,
                            ecliptic = skyStyle.ecliptic,
                            constellationLines = skyStyle.constellationLines,
                            constellationLabels = skyStyle.constellationLabels,
                            constellationBounds = skyStyle.constellationBounds,
                            starHints = skyStyle.starHints,
                            hasObserverSite = mount.siteLatitudeDeg != null &&
                                mount.siteLongitudeDeg != null,
                            onSetObserverSite = actions.mount::readMountSite,
                            atmosphereVisible = atmosphereVisible,
                            landscapeVisible = landscapeVisible,
                            onlineDssEnabled = false,
                            starMapTimeLabel = "",
                            overlaysLocked = overlaysLocked,
                            hipsCacheSizeLabel = "",
                            onSlewRateChange = { actions.mount.setSlewRate(it.name) },
                            onManualMoveStart = { actions.mount.startManualMove(it.name) },
                            onManualMoveStop = { actions.mount.stopManualMove() },
                            onStopMount = actions.mount::stopMountMotion,
                            onConfirmHome = actions.mount::goHome,
                            onFollowMountChange = { enabled ->
                                followMount = enabled && followAvailable
                                if (followMount) mountFocusRequest += 1
                            },
                            onFollowPhoneChange = {},
                            onCenterOnPointing = {
                                if (followAvailable) {
                                    followMount = true
                                    mountFocusRequest += 1
                                }
                            },
                            onRefreshPointing = actions.mount::readMountCoordinates,
                            onActiveTrainChange = {},
                            onOpenFov = {},
                            onOpenTimeSettings = {},
                            onShowFovOverlayChange = {},
                            precisionToleranceText = precisionTolerance,
                            onPrecisionToleranceChange = { value ->
                                precisionTolerance = value.filter { it.isDigit() || it == '.' }
                            },
                            onEquatorialGridChange = {
                                skyStyle = skyStyle.copy(equatorialGrid = it)
                            },
                            onAzimuthalGridChange = {
                                skyStyle = skyStyle.copy(azimuthalGrid = it)
                            },
                            onMeridianChange = {
                                skyStyle = skyStyle.copy(meridian = it)
                            },
                            onEclipticChange = {
                                skyStyle = skyStyle.copy(ecliptic = it)
                            },
                            onConstellationLinesChange = {
                                skyStyle = skyStyle.copy(constellationLines = it)
                            },
                            onConstellationLabelsChange = {
                                skyStyle = skyStyle.copy(constellationLabels = it)
                            },
                            onConstellationBoundsChange = {
                                skyStyle = skyStyle.copy(constellationBounds = it)
                            },
                            onStarHintsChange = {
                                skyStyle = skyStyle.copy(starHints = it)
                            },
                            onAtmosphereChange = { atmosphereVisible = it },
                            onLandscapeChange = { landscapeVisible = it },
                            onOnlineDssChange = {},
                            onOverlaysLockedChange = { overlaysLocked = it },
                            onRefreshHipsCache = {},
                            onClearHipsCache = {},
                            onReloadStarMap = { mapReloadKey += 1 },
                            showPhoneFollow = false,
                            showFovSection = false,
                            showTimeSettings = false,
                            showImageryTools = false,
                            showOverlayLock = false
                        )
                    }

                    if (targetCardVisible) {
                        Box(
                            modifier = Modifier
                                .onGloballyPositioned { targetCutout = it.toMapCutout() }
                        ) {
                            StarMapTargetCard(
                                target = selectedTarget!!,
                                mountConnected = mount.connected,
                                canGoto = canGotoSelected,
                                canSync = canSyncSelected,
                                canHome = canHome,
                                showDetails = interaction.targetExpanded,
                                onToggleDetails = {
                                    interaction = interaction.copy(
                                        targetExpanded = !interaction.targetExpanded
                                    )
                                },
                                onDismiss = { interaction = interaction.dismissTopLayer() },
                                onGoto = {
                                    if (canGotoSelected) gotoConfirmation = selectedTarget
                                },
                                onSync = {
                                    if (canSyncSelected) syncConfirmation = selectedTarget
                                },
                                onPrecisionGoto = {
                                    if (canGotoSelected) precisionConfirmation = selectedTarget
                                },
                                useCaptureEnabled = state.canControl && state.camera.connected,
                                onUseCapture = {
                                    actions.capture.setTargetName(selectedTarget?.name)
                                },
                                showSequenceAction = state.capabilities.sequenceTargetAdd,
                                sequenceEnabled = state.canControl && state.capabilities.sequence,
                                onAddToSequence = {
                                    selectedTarget?.let(actions.tasks::addToSequence)
                                },
                                modifier = Modifier
                                    .widthIn(max = panelMax)
                                    .heightIn(max = availablePanelHeight)
                                    .testTag("star-map-target-card")
                                    .consumeStarMapPanelTouches()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StarMapTargetCard(
    target: ObservatoryTargetUi,
    mountConnected: Boolean,
    canGoto: Boolean,
    canSync: Boolean,
    canHome: Boolean,
    showDetails: Boolean,
    onToggleDetails: () -> Unit,
    onDismiss: () -> Unit,
    onGoto: () -> Unit,
    onSync: () -> Unit,
    onPrecisionGoto: () -> Unit,
    useCaptureEnabled: Boolean,
    onUseCapture: () -> Unit,
    showSequenceAction: Boolean,
    sequenceEnabled: Boolean,
    onAddToSequence: () -> Unit,
    modifier: Modifier = Modifier
) {
    val expandDescription = stringResource(Res.string.expand_target_details)
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(10.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = target.name,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onToggleDetails)
                        .semantics { contentDescription = expandDescription }
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(Res.string.close)
                    )
                }
            }
            if (showDetails) {
                Text(
                    "${target.type} · ${target.id}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    target.coordinatesText(),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (mountConnected && canGoto) {
                Button(onClick = onGoto, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.goto_label))
                }
            }
            if (mountConnected && (canGoto || canSync)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (canSync) {
                        FilledTonalButton(
                            onClick = onSync,
                            enabled = canSync,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(Res.string.sync_label))
                        }
                    }
                    if (canGoto) {
                        OutlinedButton(
                            onClick = onPrecisionGoto,
                            enabled = canGoto,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(Res.string.precision_goto_label))
                        }
                    }
                }
            }
            if (!mountConnected) {
                Text(
                    stringResource(Res.string.connect_mount_for_goto),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = onUseCapture,
                enabled = useCaptureEnabled,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(Res.string.observatory_sky_use_capture))
            }
            if (showSequenceAction) {
                TextButton(
                    onClick = onAddToSequence,
                    enabled = sequenceEnabled,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(Res.string.observatory_sky_add_sequence))
                }
            }
        }
    }
}

private fun mountConnectedWithPosition(mount: com.indigo.mobileobservatory.ui.model.ObservatoryMountUi): Boolean =
    mount.connected && mount.raHours != null && mount.decDegrees != null

private fun ObservatoryTargetUi.coordinatesText(): String =
    if (!hasPosition) "—" else "${formatRa(raHours)}  ${formatDec(decDegrees)}  $frame"

private fun LayoutCoordinates.toMapCutout(): ObservatoryMapCutout? {
    val bounds = boundsInWindow()
    if (bounds.width <= 0f || bounds.height <= 0f) return null
    return ObservatoryMapCutout(
        left = bounds.left,
        top = bounds.top,
        width = bounds.width,
        height = bounds.height
    )
}
