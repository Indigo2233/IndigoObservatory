@file:OptIn(ExperimentalMaterial3Api::class)

package com.indigo.mobileobservatory.ui.screens
import androidx.compose.foundation.layout.PaddingValues

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Adjust
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.GpsFixed
import androidx.compose.material.icons.outlined.Grid4x4
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Polyline
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.astro.OpticsTrainId
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountMotionState
import com.indigo.mobileobservatory.mount.MountSlewRate
import org.jetbrains.compose.resources.StringResource

enum class StarMapCornerPanel { NONE, OBSERVING, SKY }

private val DEFAULT_HORIZON_PROFILE_ACTION: () -> Unit = {}

data class StarMapHorizonControls(
    val hasCustomHorizon: Boolean = false,
    val showCustomHorizon: Boolean = true,
    val onShowCustomHorizonChange: (Boolean) -> Unit = {},
    val onOpenHorizonProfile: (() -> Unit)? = null
)

val LocalStarMapHorizonControls = compositionLocalOf { StarMapHorizonControls() }

/** Both sets of map actions remain directly accessible at high font scales. */
@Composable
fun StarMapActionStrip(content: @Composable RowScope.() -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.93f),
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

/** Give the whole panel a touch surface, including padding between its controls. */
fun Modifier.consumeStarMapPanelTouches(): Modifier = pointerInput(Unit) {
    detectTapGestures(onTap = {})
}

/**
 * Bottom-left chrome: two panel buttons and a compact HUD pin. One opens the
 * observing tools (mount pad, follow, FOV); the other opens sky drawing
 * (grids, constellations, labels). All hide with the rest of the HUD.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StarMapCornerControls(
    modifier: Modifier = Modifier,
    maxPanelHeight: Dp = 420.dp,
    panel: StarMapCornerPanel,
    onPanelChange: (StarMapCornerPanel) -> Unit,
    mountConnected: Boolean,
    followAvailable: Boolean,
    pointingSourceCaption: String,
    canManualMove: Boolean,
    canSetSlewRate: Boolean,
    canHome: Boolean,
    homeEnabled: Boolean,
    moveEnabled: Boolean,
    mountSlewRate: MountSlewRate,
    followMount: Boolean,
    followPhone: Boolean,
    phoneFollowAvailable: Boolean,
    phoneFollowCaption: String,
    activeTrain: OpticsTrainId,
    showFovOverlay: Boolean,
    equatorialGrid: Boolean,
    azimuthalGrid: Boolean,
    meridian: Boolean,
    ecliptic: Boolean,
    constellationLines: Boolean,
    constellationLabels: Boolean,
    constellationBounds: Boolean,
    starHints: Boolean,
    hasObserverSite: Boolean,
    onSetObserverSite: (() -> Unit)?,
    atmosphereVisible: Boolean,
    landscapeVisible: Boolean,
    onlineDssEnabled: Boolean,
    starMapTimeLabel: String,
    overlaysLocked: Boolean,
    hipsCacheSizeLabel: String,
    onSlewRateChange: (MountSlewRate) -> Unit,
    onManualMoveStart: (MountDirection) -> Unit,
    onManualMoveStop: (MountDirection) -> Unit,
    onStopMount: () -> Unit,
    onConfirmHome: () -> Unit,
    onFollowMountChange: (Boolean) -> Unit,
    onFollowPhoneChange: (Boolean) -> Unit,
    onCenterOnPointing: () -> Unit,
    onRefreshPointing: () -> Unit,
    onActiveTrainChange: (OpticsTrainId) -> Unit,
    onOpenFov: () -> Unit,
    onOpenTimeSettings: () -> Unit,
    onShowFovOverlayChange: (Boolean) -> Unit,
    precisionToleranceText: String,
    onPrecisionToleranceChange: (String) -> Unit,
    onEquatorialGridChange: (Boolean) -> Unit,
    onAzimuthalGridChange: (Boolean) -> Unit,
    onMeridianChange: (Boolean) -> Unit,
    onEclipticChange: (Boolean) -> Unit,
    onConstellationLinesChange: (Boolean) -> Unit,
    onConstellationLabelsChange: (Boolean) -> Unit,
    onConstellationBoundsChange: (Boolean) -> Unit,
    onStarHintsChange: (Boolean) -> Unit,
    onAtmosphereChange: (Boolean) -> Unit,
    onLandscapeChange: (Boolean) -> Unit,
    onOnlineDssChange: (Boolean) -> Unit,
    onOverlaysLockedChange: (Boolean) -> Unit,
    onRefreshHipsCache: () -> Unit,
    onClearHipsCache: () -> Unit,
    onReloadStarMap: () -> Unit,
    showPhoneFollow: Boolean = true,
    showFovSection: Boolean = true,
    showTimeSettings: Boolean = true,
    showImageryTools: Boolean = true,
    showOverlayLock: Boolean = true,
    onlineSurveyAvailable: Boolean = true,
    imageryCacheAvailable: Boolean = true,
    hasCustomHorizon: Boolean = false,
    showCustomHorizon: Boolean = true,
    onShowCustomHorizonChange: (Boolean) -> Unit = {},
    onOpenHorizonProfile: () -> Unit = DEFAULT_HORIZON_PROFILE_ACTION
) {
    val horizonControls = LocalStarMapHorizonControls.current
    val resolvedHasCustomHorizon = hasCustomHorizon || horizonControls.hasCustomHorizon
    val resolvedShowCustomHorizon =
        if (hasCustomHorizon) showCustomHorizon else horizonControls.showCustomHorizon
    val resolvedOnShowCustomHorizonChange =
        if (hasCustomHorizon) onShowCustomHorizonChange else horizonControls.onShowCustomHorizonChange
    val resolvedOnOpenHorizonProfile =
        if (onOpenHorizonProfile !== DEFAULT_HORIZON_PROFILE_ACTION) {
            onOpenHorizonProfile
        } else {
            horizonControls.onOpenHorizonProfile ?: DEFAULT_HORIZON_PROFILE_ACTION
        }

    fun toggle(target: StarMapCornerPanel) {
        onPanelChange(if (panel == target) StarMapCornerPanel.NONE else target)
    }

    Column(
        modifier = modifier.padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        when (panel) {
            StarMapCornerPanel.OBSERVING -> StarMapPanel(
                title = stringResource(Res.string.star_map_observing_panel),
                icon = Icons.Default.Explore,
                maxHeight = maxPanelHeight,
                onClose = { onPanelChange(StarMapCornerPanel.NONE) }
            ) {
                if (mountConnected) {
                    MountControls(
                        canManualMove = canManualMove,
                        canSetSlewRate = canSetSlewRate,
                        moveEnabled = moveEnabled,
                        rate = mountSlewRate,
                        onRateChange = onSlewRateChange,
                        onMoveStart = onManualMoveStart,
                        onMoveStop = onManualMoveStop,
                        onStop = onStopMount,
                        canHome = canHome,
                        homeEnabled = homeEnabled,
                        onConfirmHome = onConfirmHome
                    )
                }
                PanelSection(stringResource(Res.string.sky_pointing_section))
                if (showPhoneFollow) {
                    PanelSwitch(
                        icon = Icons.Outlined.ScreenRotation,
                        label = stringResource(Res.string.sky_phone_follow),
                        checked = followPhone,
                        enabled = phoneFollowAvailable,
                        modifier = Modifier.testTag("sky-phone-follow"),
                        onCheckedChange = onFollowPhoneChange
                    )
                    PanelCaption(phoneFollowCaption)
                }
                PanelSwitch(
                    icon = Icons.Outlined.GpsFixed,
                    label = stringResource(Res.string.wf_follow_pointing),
                    checked = followMount,
                    enabled = followAvailable,
                    modifier = Modifier.testTag("pointing-follow"),
                    onCheckedChange = onFollowMountChange
                )
                PanelCaption(pointingSourceCaption)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = onCenterOnPointing,
                        enabled = followAvailable,
                        modifier = Modifier.weight(1f).testTag("pointing-center")
                    ) {
                        Text(stringResource(Res.string.wf_center_pointing))
                    }
                    if (!followAvailable) {
                        TextButton(onClick = onRefreshPointing, modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.wf_follow_refresh))
                        }
                    }
                }
                if (showFovSection) {
                    PanelSection(stringResource(Res.string.sky_framing_section))
                    OpticsTrainSelector(activeTrain, onActiveTrainChange)
                    PanelSwitch(
                        icon = Icons.Outlined.CenterFocusStrong,
                        label = stringResource(Res.string.fov_show_overlay),
                        checked = showFovOverlay,
                        onCheckedChange = onShowFovOverlayChange
                    )
                    PanelAction(Icons.Outlined.Adjust, stringResource(Res.string.star_map_fov), onOpenFov)
                }
                if (showTimeSettings) {
                    PanelAction(
                        Icons.Outlined.Schedule,
                        stringResource(Res.string.star_map_time_button, starMapTimeLabel),
                        onOpenTimeSettings
                    )
                }
                PanelSection(stringResource(Res.string.precision_goto_label))
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val tolerance = stringResource(Res.string.precision_goto_tolerance)
                    Text(tolerance, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    OutlinedTextField(
                        value = precisionToleranceText,
                        onValueChange = onPrecisionToleranceChange,
                        modifier = Modifier.width(104.dp).semantics { contentDescription = tolerance },
                        textStyle = MaterialTheme.typography.bodyLarge,
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                }
                if (!mountConnected) {
                    Text(
                        stringResource(Res.string.connect_mount_for_manual_move),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
            StarMapCornerPanel.SKY -> StarMapPanel(
                title = stringResource(Res.string.star_map_sky_panel),
                icon = Icons.Default.Layers,
                maxHeight = maxPanelHeight,
                onClose = { onPanelChange(StarMapCornerPanel.NONE) }
            ) {
                PanelSection(stringResource(Res.string.sky_environment_section))
                LayerPair(
                    SkyLayer(Icons.Outlined.Cloud, stringResource(Res.string.atmosphere),
                        atmosphereVisible, onAtmosphereChange, "sky-atmosphere", enabled = hasObserverSite),
                    SkyLayer(Icons.Outlined.Landscape, stringResource(Res.string.sky_simulated_landscape),
                        landscapeVisible, onLandscapeChange, "sky-landscape")
                )
                if (resolvedHasCustomHorizon) {
                    PanelSwitch(
                        icon = Icons.Outlined.Landscape,
                        label = stringResource(Res.string.sky_custom_horizon),
                        checked = resolvedShowCustomHorizon,
                        modifier = Modifier.testTag("sky-custom-horizon"),
                        onCheckedChange = resolvedOnShowCustomHorizonChange
                    )
                }
                if (resolvedOnOpenHorizonProfile !== DEFAULT_HORIZON_PROFILE_ACTION) {
                    PanelAction(
                        icon = Icons.Outlined.CenterFocusStrong,
                        label = stringResource(
                            if (resolvedHasCustomHorizon) Res.string.sky_manage_horizon else Res.string.sky_scan_horizon
                        ),
                        onClick = resolvedOnOpenHorizonProfile
                    )
                }
                val openObserverSite = onSetObserverSite
                if (!hasObserverSite && openObserverSite != null) {
                    PanelAction(Icons.Outlined.LocationOn, stringResource(Res.string.sky_layers_location), openObserverSite)
                }
                PanelSection(stringResource(Res.string.star_map_sky_section_grids))
                LayerPair(
                    SkyLayer(Icons.Outlined.Language, stringResource(Res.string.star_map_equatorial_grid),
                        equatorialGrid, onEquatorialGridChange),
                    SkyLayer(Icons.Outlined.Grid4x4, stringResource(Res.string.star_map_azimuthal_grid),
                        azimuthalGrid, onAzimuthalGridChange, enabled = hasObserverSite)
                )
                LayerPair(
                    SkyLayer(Icons.Outlined.Public, stringResource(Res.string.star_map_meridian),
                        meridian, onMeridianChange, enabled = hasObserverSite),
                    SkyLayer(Icons.Outlined.WbSunny, stringResource(Res.string.star_map_ecliptic),
                        ecliptic, onEclipticChange)
                )
                PanelSection(stringResource(Res.string.star_map_sky_section_constellations))
                LayerPair(
                    SkyLayer(Icons.Outlined.Polyline, stringResource(Res.string.star_map_constellation_lines),
                        constellationLines, onConstellationLinesChange),
                    SkyLayer(Icons.Outlined.TextFields, stringResource(Res.string.star_map_constellation_labels),
                        constellationLabels, onConstellationLabelsChange)
                )
                LayerPair(
                    SkyLayer(Icons.Outlined.Straighten, stringResource(Res.string.star_map_constellation_bounds),
                        constellationBounds, onConstellationBoundsChange),
                    SkyLayer(Icons.Outlined.Style, stringResource(Res.string.star_map_star_labels),
                        starHints, onStarHintsChange)
                )
                if (showImageryTools) {
                    PanelSection(stringResource(Res.string.sky_imagery_section))
                    if (onlineSurveyAvailable) {
                        PanelSwitch(
                            icon = Icons.Outlined.Photo,
                            label = stringResource(Res.string.online_dss_survey),
                            checked = onlineDssEnabled,
                            onCheckedChange = onOnlineDssChange
                        )
                    }
                    if (imageryCacheAvailable) Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(Res.string.hips_cache_size, hipsCacheSizeLabel),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onRefreshHipsCache) {
                            Icon(
                                Icons.Default.Refresh,
                                stringResource(Res.string.refresh),
                                Modifier.size(20.dp)
                            )
                        }
                        TextButton(onClick = onClearHipsCache) {
                            Text(stringResource(Res.string.clear_hips_cache))
                        }
                    }
                    if (!onlineSurveyAvailable && !imageryCacheAvailable) {
                        PanelCaption(stringResource(Res.string.star_parity_imagery_unavailable))
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PanelAction(Icons.Default.Refresh, stringResource(Res.string.reload_star_map), onReloadStarMap)
            }
            StarMapCornerPanel.NONE -> Unit
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StarMapCornerButton(
                selected = panel == StarMapCornerPanel.OBSERVING,
                icon = Icons.Default.Explore,
                contentDescription = stringResource(Res.string.star_map_observing_panel),
                onClick = { toggle(StarMapCornerPanel.OBSERVING) }
            )
            StarMapCornerButton(
                selected = panel == StarMapCornerPanel.SKY,
                icon = Icons.Default.Layers,
                contentDescription = stringResource(Res.string.star_map_sky_panel),
                onClick = { toggle(StarMapCornerPanel.SKY) }
            )
            if (showOverlayLock) {
                val lockAction = stringResource(
                    if (overlaysLocked) Res.string.sky_controls_unpin else Res.string.sky_controls_pin
                )
                val lockState = stringResource(
                    if (overlaysLocked) Res.string.sky_controls_pinned else Res.string.sky_controls_auto_hide
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    IconToggleButton(
                        checked = overlaysLocked,
                        onCheckedChange = onOverlaysLockedChange,
                        modifier = Modifier.size(48.dp).testTag("star-map-controls-lock")
                            .semantics {
                                contentDescription = lockAction
                                stateDescription = lockState
                            }
                    ) {
                        Icon(
                            if (overlaysLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = if (overlaysLocked) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StarMapPanel(
    title: String,
    icon: ImageVector,
    maxHeight: Dp,
    onClose: () -> Unit,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).consumeStarMapPanelTouches(),
        color = colors.surface.copy(alpha = 0.97f),
        contentColor = colors.onSurface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        // On very short displays let the title scroll too. The launcher below
        // the panel always stays available as a second way to close it.
        val scroll = Modifier.verticalScroll(rememberScrollState())
        val pinTitle = maxHeight >= 128.dp
        Column(if (pinTitle) Modifier else scroll) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(icon, null, Modifier.size(22.dp), tint = colors.primary)
                Spacer(Modifier.width(10.dp))
                Text(
                    title, style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() }
                )
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, stringResource(Res.string.close), tint = colors.onSurfaceVariant)
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Column(
                modifier = Modifier.fillMaxWidth().then(if (pinTitle) scroll else Modifier)
                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
            ) {
                content()
            }
        }
    }
}

@Composable
private fun PanelSection(title: String) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(Modifier.width(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun StarMapCornerButton(
    selected: Boolean,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = if (selected) colors.primary else colors.surface,
        contentColor = if (selected) colors.onPrimary else colors.onSurface,
        border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant)
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.size(48.dp).semantics { this.selected = selected }
        ) {
            Icon(icon, contentDescription, Modifier.size(23.dp))
        }
    }
}

@Composable
private fun PanelSwitch(
    icon: ImageVector,
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (checked) colors.primary else colors.onSurfaceVariant)
        Text(
            label, style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 4.dp)
        )
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun PanelCaption(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = 30.dp, bottom = 6.dp)
    )
}

@Composable
private fun PanelAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Icon(Icons.Default.ChevronRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

private data class SkyLayer(
    val icon: ImageVector,
    val label: String,
    val checked: Boolean,
    val onChange: (Boolean) -> Unit,
    val tag: String? = null,
    val enabled: Boolean = true
)

@Composable
private fun LayerPair(first: SkyLayer, second: SkyLayer) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        if (maxWidth < 272.dp || LocalDensity.current.fontScale > 1.25f) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LayerOption(first, Modifier.fillMaxWidth())
                LayerOption(second, Modifier.fillMaxWidth())
            }
        } else {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LayerOption(first, Modifier.weight(1f).fillMaxHeight())
                LayerOption(second, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun LayerOption(layer: SkyLayer, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val active = layer.checked && layer.enabled
    val ink = when {
        !layer.enabled -> colors.onSurface.copy(alpha = 0.5f)
        active -> colors.onPrimaryContainer
        else -> colors.onSurface
    }
    Row(
        modifier.heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
            .background(if (active) colors.primaryContainer else colors.surfaceVariant)
            .then(if (layer.tag != null) Modifier.testTag(layer.tag) else Modifier)
            .toggleable(value = active, enabled = layer.enabled, role = Role.Checkbox, onValueChange = layer.onChange)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            layer.icon, null, Modifier.size(19.dp),
            tint = if (layer.enabled && !active) colors.onSurfaceVariant else ink
        )
        Text(layer.label, style = MaterialTheme.typography.bodySmall, color = ink, modifier = Modifier.weight(1f))
        if (active) Icon(Icons.Default.Check, null, Modifier.size(16.dp), tint = ink)
    }
}

@Composable
private fun OpticsTrainSelector(active: OpticsTrainId, onSelect: (OpticsTrainId) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .background(colors.surfaceVariant, MaterialTheme.shapes.medium).padding(3.dp).selectableGroup()
    ) {
        @Composable
        fun TrainOption(id: OpticsTrainId, label: String) {
            val selected = active == id
            val ink = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                    .then(if (selected) Modifier.background(colors.primaryContainer) else Modifier)
                    .selectable(selected, role = Role.RadioButton, onClick = { onSelect(id) }),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (selected) {
                    Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = ink)
                    Spacer(Modifier.width(6.dp))
                }
                Text(label, color = ink, style = MaterialTheme.typography.labelLarge)
            }
        }
        TrainOption(OpticsTrainId.PRIMARY, stringResource(Res.string.star_map_train_primary))
        TrainOption(OpticsTrainId.SECONDARY, stringResource(Res.string.star_map_train_secondary))
    }
}

@Composable
private fun MountControls(
    canManualMove: Boolean,
    canSetSlewRate: Boolean,
    moveEnabled: Boolean,
    rate: MountSlewRate,
    onRateChange: (MountSlewRate) -> Unit,
    onMoveStart: (MountDirection) -> Unit,
    onMoveStop: (MountDirection) -> Unit,
    onStop: () -> Unit,
    canHome: Boolean,
    homeEnabled: Boolean,
    onConfirmHome: () -> Unit
) {
    @Composable
    fun Direction(label: String, description: StringResource, direction: MountDirection) {
        StarMapMountDirectionButton(
            label, stringResource(description), direction, moveEnabled, onMoveStart, onMoveStop
        )
    }

    PanelSection(stringResource(Res.string.mount_control_title))
    if (canManualMove) {
        val rateMenuEnabled = canSetSlewRate && moveEnabled
        var expanded by remember(rateMenuEnabled) { mutableStateOf(false) }
        Box {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).then(
                    if (canSetSlewRate) {
                        Modifier.clickable(enabled = rateMenuEnabled, role = Role.Button) { expanded = true }
                    } else {
                        Modifier
                    }
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(Res.string.capture_mount_speed),
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)
                )
                Text(rate.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                if (canSetSlewRate) {
                    Icon(Icons.Default.ArrowDropDown, null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            if (canSetSlewRate) {
                DropdownMenu(
                    expanded = expanded && rateMenuEnabled,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier.heightIn(max = 320.dp)
                ) {
                    MountSlewRate.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            trailingIcon = { if (option == rate) Icon(Icons.Default.Check, null) },
                            onClick = { expanded = false; onRateChange(option) }
                        )
                    }
                }
            }
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (canManualMove) Direction("N", Res.string.move_north, MountDirection.NORTH)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (canManualMove) Direction("W", Res.string.move_west, MountDirection.WEST)
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            ) {
                IconButton(onClick = onStop, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Stop, stringResource(Res.string.stop_mount))
                }
            }
            if (canManualMove) Direction("E", Res.string.move_east, MountDirection.EAST)
        }
        if (canManualMove) Direction("S", Res.string.move_south, MountDirection.SOUTH)
        if (canHome) TextButton(onClick = onConfirmHome, enabled = homeEnabled) {
            Text(stringResource(Res.string.home))
        }
    }
}

/**
 * Always-on abort chrome for GOTO / home / RA move. Keep this out of the
 * observing tools and target card so it cannot reflow or cover them.
 */
@Composable
fun MountMotionStopBanner(
    state: MountMotionState,
    onStop: () -> Unit,
    detail: String? = null,
    modifier: Modifier = Modifier,
    onDetails: (() -> Unit)? = null
) {
    if (!state.showsGlobalStop) return
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (!detail.isNullOrBlank() || onDetails != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!detail.isNullOrBlank()) Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    ) else Spacer(Modifier.weight(1f))
                    onDetails?.let { open ->
                        TextButton(onClick = open, modifier = Modifier.testTag("precision-goto-details")) {
                            Text(stringResource(Res.string.precision_goto_show_progress))
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    state.label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                MountStopButton(state, onStop)
            }
        }
    }
}

@Composable
fun MountStopButton(state: MountMotionState, onStop: () -> Unit) {
    Button(
        onClick = onStop,
        enabled = !state.isStopping,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError
        ),
        shape = MaterialTheme.shapes.small,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
    ) {
        if (state.isStopping) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onError
            )
        } else {
            Icon(Icons.Default.Stop, contentDescription = null)
        }
        Spacer(Modifier.width(6.dp))
        Text(if (state.isStopping) "STOPPING" else "STOP")
    }
}

@Composable
fun StarMapMountDirectionButton(
    label: String,
    contentDescription: String,
    direction: MountDirection,
    enabled: Boolean,
    onMoveStart: (MountDirection) -> Unit,
    onMoveStop: (MountDirection) -> Unit
) {
    val start by rememberUpdatedState(onMoveStart)
    val stop by rememberUpdatedState(onMoveStop)
    val focused = LocalWindowInfo.current.isWindowFocused
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (enabled) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        tonalElevation = 1.dp,
        modifier = Modifier
            .size(48.dp)
            .semantics { this.contentDescription = contentDescription; if (!enabled) disabled() }
            .pointerInput(enabled, direction, focused) {
                if (enabled && focused) awaitMountPresses {
                    val release = stop
                    start(direction)
                    return@awaitMountPresses { release(direction) }
                }
            }
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}
