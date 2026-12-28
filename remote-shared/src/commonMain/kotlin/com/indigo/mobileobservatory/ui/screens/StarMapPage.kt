@file:OptIn(ExperimentalLayoutApi::class)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.astro.OpticsTrainId
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.mount.MountMotionState
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDec
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.components.formatRa
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import org.jetbrains.compose.resources.stringResource

data class StarMapPageSelection(
    val target: ObservatoryTargetUi? = null,
    val cardVisible: Boolean = false,
    val cardExpanded: Boolean = false,
    val panel: StarMapCornerPanel = StarMapCornerPanel.NONE,
    val coordinatesText: String? = null,
    val showCatalogMeta: Boolean = true
)

data class StarMapPageLayout(
    val overlaysVisible: Boolean = true,
    val overlaysLocked: Boolean = false,
    val showGlobalStop: Boolean = false,
    val motionState: MountMotionState = MountMotionState(),
    val globalStopDetail: String? = null,
    val engineLoading: Boolean = false,
    val engineError: String? = null,
    val hasObserverSite: Boolean = false,
    val observerSiteLabel: String? = null
)

data class StarMapPageMount(
    val connected: Boolean = false,
    val canGoto: Boolean = false,
    val canSync: Boolean = false,
    val supportsGoto: Boolean = canGoto,
    val supportsSync: Boolean = canSync,
    val canManualMove: Boolean = false,
    val canSetSlewRate: Boolean = false,
    val canHome: Boolean = false,
    val homeEnabled: Boolean = false,
    val moveEnabled: Boolean = false,
    val slewRate: MountSlewRate = MountSlewRate.DEFAULT,
    val followAvailable: Boolean = false,
    val followMount: Boolean = false,
    val followPhone: Boolean = false,
    val phoneFollowAvailable: Boolean = false,
    val phoneFollowCaption: String = "",
    val pointingSourceCaption: String = "",
    val precisionProgressText: String? = null
)

/** Rate selection requires a connected manual-move mount with reported slew-rate control. */
internal fun starMapMountRateChangeAvailable(mount: StarMapPageMount): Boolean =
    mount.connected && mount.canManualMove && mount.canSetSlewRate

/** Native-shaped sensor-angle and rotator calibration controls. */
data class StarMapPageSensorAngle(
    val text: String = "0",
    val previewActive: Boolean = false,
    val solvedAngleText: String? = null,
    val angleErrorDeg: Double? = null,
    val rotatorConnected: Boolean = false,
    val rotatorMechanicalAngleDeg: Double = 0.0,
    val targetMechanicalAngleDeg: Double? = null,
    val calibrationOffsetDeg: Double = 0.0,
    val calibrationReversed: Boolean = false,
    val canCalibrateRotator: Boolean = false,
    val canMoveRotator: Boolean = false,
    val canAddMosaicToSequence: Boolean = false,
    val angularControlsEnabled: Boolean = true,
    val hostUnavailable: Boolean = false
)

data class StarMapPageOptics(
    val activeTrain: OpticsTrainId = OpticsTrainId.PRIMARY,
    val showFovOverlay: Boolean = true,
    val starMapTimeLabel: String = "",
    val hipsCacheSizeLabel: String = "",
    val onlineDssEnabled: Boolean = false,
    val onlineSurveyAvailable: Boolean = false,
    val imageryCacheAvailable: Boolean = false,
    val atmosphereVisible: Boolean = false,
    val landscapeVisible: Boolean = false,
    val skyStyle: ObservatorySkyStyle = ObservatorySkyStyle(),
    val precisionToleranceText: String = "1"
)

data class StarMapPageActions(
    val onHudInteraction: () -> Unit = {},
    val onHudPointerStateChange: (Boolean) -> Unit = {},
    val onPanelChange: (StarMapCornerPanel) -> Unit = {},
    val onOpenTargets: () -> Unit = {},
    val onOpenSearch: (() -> Unit)? = null,
    val onUseMapCenter: (() -> Unit)? = null,
    val onOpenPushTo: (() -> Unit)? = null,
    val onPushToTarget: (() -> Unit)? = null,
    val onOpenLocation: (() -> Unit)? = null,
    val onOpenPreparation: () -> Unit = {},
    val onShowCurrentTarget: () -> Unit = {},
    val onReloadMap: () -> Unit = {},
    val onUseTargetLibrary: (() -> Unit)? = null,
    val onDismissTargetCard: () -> Unit = {},
    val onToggleTargetDetails: () -> Unit = {},
    val onGoto: () -> Unit = {},
    val onSync: () -> Unit = {},
    val onPrecisionGoto: () -> Unit = {},
    val onUseCapture: (() -> Unit)? = null,
    val useCaptureEnabled: Boolean = false,
    val showSequenceAction: Boolean = false,
    val sequenceEnabled: Boolean = false,
    val onAddToSequence: (() -> Unit)? = null,
    val onSlewRateChange: (MountSlewRate) -> Unit = {},
    val onManualMoveStart: (String) -> Unit = {},
    val onManualMoveStop: (String) -> Unit = {},
    val onStopMount: () -> Unit = {},
    val onConfirmHome: () -> Unit = {},
    val onFollowMountChange: (Boolean) -> Unit = {},
    val onFollowPhoneChange: (Boolean) -> Unit = {},
    val onCenterOnPointing: () -> Unit = {},
    val onRefreshPointing: () -> Unit = {},
    val onActiveTrainChange: (OpticsTrainId) -> Unit = {},
    val onOpenFov: () -> Unit = {},
    val onOpenTimeSettings: () -> Unit = {},
    val onShowFovOverlayChange: (Boolean) -> Unit = {},
    val onPrecisionToleranceChange: (String) -> Unit = {},
    val onEquatorialGridChange: (Boolean) -> Unit = {},
    val onAzimuthalGridChange: (Boolean) -> Unit = {},
    val onMeridianChange: (Boolean) -> Unit = {},
    val onEclipticChange: (Boolean) -> Unit = {},
    val onConstellationLinesChange: (Boolean) -> Unit = {},
    val onConstellationLabelsChange: (Boolean) -> Unit = {},
    val onConstellationBoundsChange: (Boolean) -> Unit = {},
    val onStarHintsChange: (Boolean) -> Unit = {},
    val onAtmosphereChange: (Boolean) -> Unit = {},
    val onLandscapeChange: (Boolean) -> Unit = {},
    val onOnlineDssChange: (Boolean) -> Unit = {},
    val onOverlaysLockedChange: (Boolean) -> Unit = {},
    val onRefreshHipsCache: () -> Unit = {},
    val onClearHipsCache: () -> Unit = {},
    val onGlobalStopDetails: (() -> Unit)? = null,
    val onSensorAngleChange: (String) -> Unit = {},
    val onSensorAngleAdjust: (Double) -> Unit = {},
    val onUseSolvedSensorAngle: () -> Unit = {},
    val onRotatorReversedChange: (Boolean) -> Unit = {},
    val onCalibrateRotator: () -> Unit = {},
    val onMoveRotatorToComposition: () -> Unit = {},
    val onAddMosaicToSequence: (() -> Unit)? = null,
    val onCenterOnTarget: (() -> Unit)? = null,
    val onCenterOnMount: (() -> Unit)? = null,
    val onPrecisionDetails: (() -> Unit)? = null
)

/**
 * Shared star-map page composition. Callers own platform rendering, state
 * timers and dialogs; both native and remote use this same map chrome.
 */
@Composable
fun StarMapPage(
    mapContent: @Composable (Modifier, List<ObservatoryMapCutout>) -> Unit,
    selection: StarMapPageSelection,
    layout: StarMapPageLayout,
    mount: StarMapPageMount,
    optics: StarMapPageOptics,
    actions: StarMapPageActions,
    modifier: Modifier = Modifier,
    showConnectMountHint: Boolean = false,
    sensorAngle: StarMapPageSensorAngle? = null,
    targetDetailsContent: (@Composable ColumnScope.() -> Unit)? = null,
    targetProgressContent: (@Composable ColumnScope.() -> Unit)? = null,
    targetFooterContent: (@Composable ColumnScope.() -> Unit)? = null,
    topStatusContent: (@Composable () -> Unit)? = null
) {
    var topCutout by remember { mutableStateOf<ObservatoryMapCutout?>(null) }
    var controlsCutout by remember { mutableStateOf<ObservatoryMapCutout?>(null) }
    var targetCutout by remember { mutableStateOf<ObservatoryMapCutout?>(null) }
    var motionCutout by remember { mutableStateOf<ObservatoryMapCutout?>(null) }
    var pointerPressed by remember { mutableStateOf(false) }
    val latestPointerStateChange = rememberUpdatedState(actions.onHudPointerStateChange)

    val targetCard = selection.target?.takeIf {
        selection.cardVisible && selection.panel == StarMapCornerPanel.NONE &&
            !layout.showGlobalStop && layout.overlaysVisible
    }
    val engineReady = !layout.engineLoading && layout.engineError == null
    val topVisible = layout.overlaysVisible || !engineReady
    val cutouts = listOfNotNull(
        if (topVisible) topCutout else null,
        if (!layout.showGlobalStop && layout.overlaysVisible && engineReady) controlsCutout else null,
        if (targetCard != null) targetCutout else null,
        if (layout.showGlobalStop) motionCutout else null
    )

    LaunchedEffect(layout.overlaysVisible) {
        if (!layout.overlaysVisible) {
            topCutout = null
            controlsCutout = null
            targetCutout = null
        }
    }

    BoxWithConstraints(
        modifier = modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.any { it.pressed }
                    if (pressed != pointerPressed) {
                        pointerPressed = pressed
                        latestPointerStateChange.value(pressed)
                    }
                }
            }
        }
    ) {
        val panelMax = minOf(360.dp, maxWidth - 16.dp)
        val availablePanelHeight = minOf(420.dp, (maxHeight - 78.dp).coerceAtLeast(48.dp))
        mapContent(Modifier.fillMaxSize(), cutouts)

        if (topVisible) {
            FlowRow(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .onGloballyPositioned { topCutout = it.toMapCutout() }
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                StarMapActionStrip {
                    if (actions.onOpenPushTo != null &&
                        (!selection.cardVisible || selection.target == null)
                    ) {
                        Button(
                            onClick = {
                                actions.onHudInteraction()
                                actions.onOpenPushTo?.invoke()
                            },
                            modifier = Modifier.testTag("sky-open-push-to"),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Icon(Icons.Default.MyLocation, null, Modifier.size(16.dp))
                            Text(
                                stringResource(Res.string.push_to_title),
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }
                    TextButton(
                        onClick = {
                            actions.onHudInteraction()
                            actions.onOpenTargets()
                        },
                        modifier = Modifier.testTag("sky-open-targets")
                    ) {
                        Text(stringResource(Res.string.target_library_title))
                    }
                    if (engineReady && actions.onUseMapCenter != null) {
                        TextButton(onClick = {
                            actions.onHudInteraction()
                            actions.onUseMapCenter?.invoke()
                        }) {
                            Text(stringResource(Res.string.star_map_use_center))
                        }
                    }
                    if (engineReady && actions.onOpenSearch != null) {
                        IconButton(onClick = {
                            actions.onHudInteraction()
                            actions.onOpenSearch?.invoke()
                        }) {
                            Icon(
                                Icons.Default.Search,
                                stringResource(Res.string.star_map_search)
                            )
                        }
                    }
                }
                StarMapActionStrip {
                    val openLocation = actions.onOpenLocation
                    if (openLocation != null) {
                        TextButton(
                            onClick = {
                                actions.onHudInteraction()
                                openLocation()
                            },
                            modifier = Modifier.testTag("star-map-location")
                        ) {
                            Icon(Icons.Default.LocationOn, null, Modifier.size(18.dp))
                            Text(
                                if (!layout.hasObserverSite) {
                                    stringResource(Res.string.sky_set_location)
                                } else {
                                    layout.observerSiteLabel
                                        ?: stringResource(Res.string.wf_observer_site)
                                },
                                    modifier = Modifier.padding(start = 4.dp)
                                        .widthIn(max = 144.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    TextButton(
                        onClick = {
                            actions.onHudInteraction()
                            actions.onOpenPreparation()
                        },
                        modifier = Modifier.testTag("star-map-preparation")
                    ) {
                        Text(stringResource(Res.string.wf_star_map_preparation))
                    }
                    if (selection.target != null && !selection.cardVisible) {
                        TextButton(onClick = {
                            actions.onHudInteraction()
                            actions.onShowCurrentTarget()
                        }) {
                            Text(stringResource(Res.string.wf_star_map_current_target))
                        }
                    }
                }
                when {
                    layout.engineLoading -> Card {
                        Text(
                            stringResource(Res.string.loading_star_map),
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    layout.engineError != null -> Card(Modifier.widthIn(max = 320.dp)) {
                        Column(
                            modifier = Modifier.padding(10.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                layout.engineError.orEmpty(),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                            OutlinedButton(onClick = {
                                actions.onHudInteraction()
                                actions.onReloadMap()
                            }, shape = MaterialTheme.shapes.small) {
                                Text(stringResource(Res.string.reload_star_map))
                            }
                            if (actions.onUseTargetLibrary != null) {
                                TextButton(onClick = { actions.onUseTargetLibrary?.invoke() }) {
                                    Text(stringResource(Res.string.sky_switch_to_list))
                                }
                            }
                        }
                    }
                }
                topStatusContent?.invoke()
            }
        }

        if (layout.showGlobalStop) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onGloballyPositioned { motionCutout = it.toMapCutout() }
                    .padding(12.dp)
            ) {
                MountMotionStopBanner(
                    state = layout.motionState,
                    onStop = actions.onStopMount,
                    detail = layout.globalStopDetail,
                    onDetails = actions.onGlobalStopDetails,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else if (layout.overlaysVisible && engineReady) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Box(
                    modifier = Modifier.onGloballyPositioned {
                        controlsCutout = it.toMapCutout()
                    }
                ) {
                    StarMapCornerControls(
                        modifier = Modifier.widthIn(max = panelMax),
                        maxPanelHeight = availablePanelHeight,
                        panel = selection.panel,
                        onPanelChange = {
                            actions.onHudInteraction()
                            actions.onPanelChange(it)
                        },
                        mountConnected = mount.connected,
                        followAvailable = mount.followAvailable,
                        pointingSourceCaption = mount.pointingSourceCaption,
                        canManualMove = mount.canManualMove,
                        canSetSlewRate = starMapMountRateChangeAvailable(mount),
                        canHome = mount.canHome,
                        homeEnabled = mount.homeEnabled,
                        moveEnabled = mount.moveEnabled,
                        mountSlewRate = mount.slewRate,
                        followMount = mount.followMount,
                        followPhone = mount.followPhone,
                        phoneFollowAvailable = mount.phoneFollowAvailable,
                        phoneFollowCaption = mount.phoneFollowCaption,
                        activeTrain = optics.activeTrain,
                        showFovOverlay = optics.showFovOverlay,
                        equatorialGrid = optics.skyStyle.equatorialGrid,
                        azimuthalGrid = optics.skyStyle.azimuthalGrid,
                        meridian = optics.skyStyle.meridian,
                        ecliptic = optics.skyStyle.ecliptic,
                        constellationLines = optics.skyStyle.constellationLines,
                        constellationLabels = optics.skyStyle.constellationLabels,
                        constellationBounds = optics.skyStyle.constellationBounds,
                        starHints = optics.skyStyle.starHints,
                        hasObserverSite = layout.hasObserverSite,
                        onSetObserverSite = actions.onOpenLocation,
                        atmosphereVisible = optics.atmosphereVisible,
                        landscapeVisible = optics.landscapeVisible,
                        onlineDssEnabled = optics.onlineDssEnabled,
                        starMapTimeLabel = optics.starMapTimeLabel,
                        overlaysLocked = layout.overlaysLocked,
                        hipsCacheSizeLabel = optics.hipsCacheSizeLabel,
                        onSlewRateChange = actions.onSlewRateChange,
                        onManualMoveStart = { actions.onManualMoveStart(it.name) },
                        onManualMoveStop = { actions.onManualMoveStop(it.name) },
                        onStopMount = actions.onStopMount,
                        onConfirmHome = actions.onConfirmHome,
                        onFollowMountChange = actions.onFollowMountChange,
                        onFollowPhoneChange = actions.onFollowPhoneChange,
                        onCenterOnPointing = actions.onCenterOnPointing,
                        onRefreshPointing = actions.onRefreshPointing,
                        onActiveTrainChange = actions.onActiveTrainChange,
                        onOpenFov = actions.onOpenFov,
                        onOpenTimeSettings = actions.onOpenTimeSettings,
                        onShowFovOverlayChange = actions.onShowFovOverlayChange,
                        precisionToleranceText = optics.precisionToleranceText,
                        onPrecisionToleranceChange = actions.onPrecisionToleranceChange,
                        onEquatorialGridChange = actions.onEquatorialGridChange,
                        onAzimuthalGridChange = actions.onAzimuthalGridChange,
                        onMeridianChange = actions.onMeridianChange,
                        onEclipticChange = actions.onEclipticChange,
                        onConstellationLinesChange = actions.onConstellationLinesChange,
                        onConstellationLabelsChange = actions.onConstellationLabelsChange,
                        onConstellationBoundsChange = actions.onConstellationBoundsChange,
                        onStarHintsChange = actions.onStarHintsChange,
                        onAtmosphereChange = actions.onAtmosphereChange,
                        onLandscapeChange = actions.onLandscapeChange,
                        onOnlineDssChange = actions.onOnlineDssChange,
                        onOverlaysLockedChange = {
                            actions.onHudInteraction()
                            actions.onOverlaysLockedChange(it)
                        },
                        onRefreshHipsCache = actions.onRefreshHipsCache,
                        onClearHipsCache = actions.onClearHipsCache,
                        onReloadStarMap = actions.onReloadMap,
                        showPhoneFollow = true,
                        showFovSection = true,
                        showTimeSettings = true,
                        showImageryTools = true,
                        showOverlayLock = true,
                        onlineSurveyAvailable = optics.onlineSurveyAvailable,
                        imageryCacheAvailable = optics.imageryCacheAvailable
                    )
                }

                if (targetCard != null) {
                    Box(
                        modifier = Modifier.onGloballyPositioned {
                            targetCutout = it.toMapCutout()
                        }
                    ) {
                        StarMapTargetCard(
                            target = targetCard,
                            mountConnected = mount.connected,
                            canGoto = mount.canGoto,
                            canSync = mount.canSync,
                            supportsGoto = mount.supportsGoto,
                            supportsSync = mount.supportsSync,
                            showDetails = selection.cardExpanded,
                            coordinatesText = selection.coordinatesText,
                            showCatalogMeta = selection.showCatalogMeta,
                            showConnectMountHint = showConnectMountHint,
                            onPushTo = actions.onPushToTarget,
                            pushToTonal = mount.connected && mount.supportsGoto,
                            onToggleDetails = actions.onToggleTargetDetails,
                            onDismiss = actions.onDismissTargetCard,
                            onGoto = actions.onGoto,
                            onSync = actions.onSync,
                            onPrecisionGoto = actions.onPrecisionGoto,
                            onUseCapture = actions.onUseCapture,
                            useCaptureEnabled = actions.useCaptureEnabled,
                            onAddToSequence = actions.onAddToSequence?.takeIf {
                                actions.showSequenceAction
                            },
                            sequenceEnabled = actions.sequenceEnabled,
                            detailsContent = if (sensorAngle != null || targetDetailsContent != null) {
                                {
                                    val columnScope = this
                                    sensorAngle?.let { StarMapSensorAngleControls(it, actions) }
                                    targetDetailsContent?.invoke(columnScope)
                                }
                            } else null,
                            progressContent = if (mount.precisionProgressText != null ||
                                targetProgressContent != null
                            ) {
                                {
                                    val columnScope = this
                                    val progress = mount.precisionProgressText
                                    val precisionDetails = actions.onPrecisionDetails
                                    if (!progress.isNullOrBlank()) {
                                        Text(
                                            progress,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 2
                                        )
                                    }
                                    if (progress != null && precisionDetails != null) {
                                        TextButton(onClick = precisionDetails) {
                                            Text(stringResource(Res.string.solve_view_capture))
                                        }
                                    }
                                    targetProgressContent?.invoke(columnScope)
                                }
                            } else null,
                            detailsFooterContent = if (actions.onCenterOnTarget != null ||
                                actions.onCenterOnMount != null || targetFooterContent != null
                            ) {
                                {
                                    val columnScope = this
                                    if (actions.onCenterOnTarget != null ||
                                        actions.onCenterOnMount != null
                                    ) {
                                        Text(
                                            stringResource(Res.string.star_map_visual_sync_hint),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.outline
                                        )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        actions.onCenterOnTarget?.let { center ->
                                            TextButton(
                                                onClick = center,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(stringResource(Res.string.center_on_target))
                                            }
                                        }
                                        actions.onCenterOnMount?.let { center ->
                                            TextButton(
                                                onClick = center,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(stringResource(Res.string.center_on_mount))
                                            }
                                        }
                                    }
                                    }
                                    targetFooterContent?.invoke(columnScope)
                                }
                            } else null,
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

@Composable
private fun StarMapSensorAngleControls(
    state: StarMapPageSensorAngle,
    actions: StarMapPageActions
) {
    Text(
        stringResource(Res.string.sequence_sensor_angle),
        style = MaterialTheme.typography.labelMedium
    )
    Text(
        stringResource(
            if (state.previewActive) Res.string.sequence_sensor_angle_preview_active
            else Res.string.sequence_sensor_angle_preview_hint
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (state.hostUnavailable) {
        Text(
            stringResource(Res.string.star_map_sensor_angle_unavailable),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = state.text,
            onValueChange = actions.onSensorAngleChange,
            suffix = { Text("°") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f).testTag("star-map-sensor-angle")
        )
        OutlinedButton(
            enabled = state.angularControlsEnabled,
            onClick = { actions.onSensorAngleAdjust(-1.0) },
            contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.defaultMinSize(minWidth = 0.dp),
            shape = MaterialTheme.shapes.small
        ) { Text("−1°") }
        OutlinedButton(
            enabled = state.angularControlsEnabled,
            onClick = { actions.onSensorAngleAdjust(1.0) },
            contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.defaultMinSize(minWidth = 0.dp),
            shape = MaterialTheme.shapes.small
        ) { Text("+1°") }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        listOf(0, 90, 180, 270).forEach { angle ->
            TextButton(
                onClick = { actions.onSensorAngleChange(angle.toString()) },
                contentPadding = PaddingValues(horizontal = 2.dp),
                modifier = Modifier.weight(1f).defaultMinSize(minWidth = 0.dp)
            ) {
                Text("$angle°", maxLines = 1)
            }
        }
    }
    val solvedAngle = state.solvedAngleText
    if (!solvedAngle.isNullOrBlank()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(Res.string.fov_solved_sensor_angle, solvedAngle),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = actions.onUseSolvedSensorAngle) {
                Text(stringResource(Res.string.fov_use_solved_angle))
            }
        }
    }
    val angleError = state.angleErrorDeg
    if (state.rotatorConnected && angleError != null && angleError > 1.0) {
        Text(
            stringResource(
                Res.string.fov_sensor_angle_error,
                formatDecimal(angleError, 1)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
    if (state.rotatorConnected) {
        val targetAngle = state.targetMechanicalAngleDeg
        if (targetAngle != null) {
            Text(
                stringResource(
                    Res.string.fov_rotator_angle_summary,
                    formatDecimal(state.rotatorMechanicalAngleDeg, 1),
                    formatDecimal(targetAngle, 1),
                    formatDecimal(state.calibrationOffsetDeg, 1)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = state.calibrationReversed,
                onClick = {
                    actions.onRotatorReversedChange(!state.calibrationReversed)
                },
                label = { Text(stringResource(Res.string.fov_rotator_reverse_mapping)) },
                shape = MaterialTheme.shapes.small
            )
            TextButton(
                enabled = state.angularControlsEnabled && state.canCalibrateRotator,
                onClick = actions.onCalibrateRotator,
                modifier = Modifier.testTag("star-map-calibrate-rotator")
            ) {
                Text(stringResource(Res.string.fov_calibrate_rotator_angle))
            }
        }
        OutlinedButton(
            enabled = state.angularControlsEnabled && state.canMoveRotator && targetAngle != null,
            onClick = actions.onMoveRotatorToComposition,
            modifier = Modifier.fillMaxWidth().testTag("star-map-rotate-composition"),
            shape = MaterialTheme.shapes.small
        ) {
            Text(stringResource(Res.string.fov_rotate_to_composition))
        }
    }
    val addMosaic = actions.onAddMosaicToSequence
    if (state.canAddMosaicToSequence && addMosaic != null) {
        OutlinedButton(
            onClick = addMosaic,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxWidth().testTag("star-map-add-mosaic"),
            shape = MaterialTheme.shapes.small
        ) {
            Text(
                stringResource(Res.string.sequence_add_from_star_map),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
