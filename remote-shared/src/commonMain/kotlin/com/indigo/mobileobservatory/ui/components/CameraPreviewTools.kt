package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.quality.InspectionSource
import com.indigo.mobileobservatory.quality.LocalStarWorkspace
import com.indigo.mobileobservatory.remote.shared.resources.*

private enum class PreviewMenu { MAIN, SOLAR, SIMULATION }

data class CameraPreviewToolsAvailability(
    val overlay: Boolean = true,
    val focusAssist: Boolean = true,
    val centerMarker: Boolean = true,
    val plateSolve: Boolean = true,
    val lp750: Boolean = true,
    val planetTracking: Boolean = true,
    val cfa: Boolean = true,
    val solar: Boolean = true,
    val mountPad: Boolean = true
)

/**
 * Shared preview chrome: panel toggle, fit, actual pixels, and one overflow.
 * Do not restack these as a vertical FAB column — it covers focus assist.
 */
@Composable
fun CameraPreviewTools(
    connected: Boolean,
    showPanel: Boolean,
    showOverlayPanel: Boolean,
    focusAssistEnabled: Boolean,
    showCenterMarker: Boolean,
    lp750Enabled: Boolean,
    lp750Available: Boolean,
    selectedTarget: String?,
    currentFrameSolveBusy: Boolean,
    onFitToView: () -> Unit,
    onTogglePanel: () -> Unit,
    onToggleOverlay: () -> Unit,
    onToggleFocusAssist: () -> Unit,
    onToggleCenterMarker: () -> Unit,
    onToggleLp750: (Boolean) -> Unit,
    onSolveCurrentFrame: () -> Unit,
    onChooseTarget: () -> Unit,
    onCfaSettings: () -> Unit = {},
    onAutofocus: (() -> Unit)? = null,
    portrait: Boolean = false,
    showSequence: Boolean = false,
    onOpenSequence: () -> Unit = {},
    onOpenSolarScan: () -> Unit = {},
    onOpenSolarReconstruction: () -> Unit = {},
    mountConnected: Boolean = false,
    showMountPad: Boolean = false,
    onToggleMountPad: () -> Unit = {},
    modifier: Modifier = Modifier,
    onActualPixels: () -> Unit = {},
    actualPixelsAvailable: Boolean = false,
    onFindSolarRoi: (() -> Unit)? = null,
    findingSolarRoi: Boolean = false,
    onPlanetTracking: (() -> Unit)? = null,
    chooseTargetEnabled: Boolean = true,
    virtualControls: (@Composable () -> Unit)? = null,
    onStartVirtualObservation: (() -> Unit)? = null,
    availability: CameraPreviewToolsAvailability = CameraPreviewToolsAvailability(),
    inspecting: Boolean = false
) {
    var menu by rememberSaveable { mutableStateOf<PreviewMenu?>(null) }
    var showLp750Help by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(focusAssistEnabled) {
        if (focusAssistEnabled) menu = null
    }
    LaunchedEffect(virtualControls != null) {
        if (virtualControls == null && menu == PreviewMenu.SIMULATION) menu = null
    }

    Row(
        modifier = modifier.padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Top
    ) {
        if (connected) {
            PreviewChromeButton(
                onClick = onTogglePanel,
                description = stringResource(Res.string.toggle_panel)
            ) {
                Icon(
                    if (portrait) { if (showPanel) Icons.Default.ExpandMore else Icons.Default.ExpandLess }
                    else if (showPanel) Icons.Default.ChevronRight else Icons.Default.ChevronLeft,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        // The inspection toolbar owns fit and 1:1 for the pinned frame.
        if (connected && !inspecting) {
            PreviewChromeButton(
                onClick = onFitToView,
                description = stringResource(Res.string.fit_to_view)
            ) {
                Icon(
                    Icons.Default.FitScreen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            PreviewChromeButton(
                onClick = onActualPixels,
                description = stringResource(Res.string.preview_actual_pixels),
                enabled = actualPixelsAvailable
            ) {
                Text("100%", Modifier.width(IntrinsicSize.Max).padding(horizontal = 4.dp), fontSize = 11.sp, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (actualPixelsAvailable) 1f else 0.38f))
            }
        }
        Box {
            PreviewChromeButton(
                onClick = { menu = PreviewMenu.MAIN },
                description = stringResource(Res.string.camera_preview_tools),
                highlighted = focusAssistEnabled || showCenterMarker || lp750Enabled
            ) {
                Icon(
                    Icons.Default.MoreVert,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            WorkspaceMenu(
                expanded = menu != null,
                onDismissRequest = { menu = null }
            ) {
                ObservatoryPopupBackHandler(enabled = menu != null) {
                    menu = if (menu == PreviewMenu.MAIN) null else PreviewMenu.MAIN
                }
                if (menu == PreviewMenu.SIMULATION && virtualControls != null) {
                    DropdownMenuItem(text = { Text(stringResource(Res.string.virtual_controls)) },
                        modifier = Modifier.testTag("virtual-controls-back"),
                        leadingIcon = { Icon(Icons.Default.ArrowBack, stringResource(Res.string.back)) },
                        onClick = { menu = PreviewMenu.MAIN })
                    virtualControls()
                    return@WorkspaceMenu
                }
                if (menu == PreviewMenu.SOLAR) {
                    SolarPreviewMenu(
                        onBack = { menu = PreviewMenu.MAIN },
                        onFindSolarRoi = onFindSolarRoi?.let { find ->
                            { menu = null; find() }
                        },
                        findingSolarRoi = findingSolarRoi,
                        onOpenSolarScan = { menu = null; onOpenSolarScan() },
                        onOpenSolarReconstruction = { menu = null; onOpenSolarReconstruction() }
                    )
                    return@WorkspaceMenu
                }
                if (virtualControls != null) DropdownMenuItem(
                    text = { Text(stringResource(Res.string.virtual_controls)) },
                    trailingIcon = { Icon(Icons.Default.ChevronRight, null) },
                    modifier = Modifier.testTag("virtual-controls"),
                    onClick = { menu = PreviewMenu.SIMULATION }
                )
                if (onStartVirtualObservation != null) DropdownMenuItem(
                    text = { Text(stringResource(Res.string.capture_virtual_start)) },
                    leadingIcon = { Icon(Icons.Default.PlayArrow, null) },
                    modifier = Modifier.testTag("virtual-start"),
                    onClick = {
                        menu = null
                        onStartVirtualObservation()
                    }
                )
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(stringResource(Res.string.wf_choose_target))
                            if (!selectedTarget.isNullOrBlank()) {
                                Text(selectedTarget, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    },
                    enabled = chooseTargetEnabled,
                    onClick = { menu = null; onChooseTarget() },
                    leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) }
                )
                if (availability.solar) DropdownMenuItem(
                    text = { Text(stringResource(Res.string.solar_scan)) },
                    onClick = { menu = PreviewMenu.SOLAR },
                    trailingIcon = { Icon(Icons.Default.ChevronRight, null) }
                )
                if (mountConnected && availability.mountPad) DropdownMenuItem(
                    text = { Text(stringResource(Res.string.capture_mount_pad)) },
                    onClick = { menu = null; onToggleMountPad() },
                    leadingIcon = { Icon(Icons.Default.OpenWith, null) },
                    trailingIcon = { Switch(checked = showMountPad, onCheckedChange = null) },
                    modifier = Modifier.testTag("capture-mount-pad-toggle")
                )
                if (connected) {
                    if (onPlanetTracking != null && availability.planetTracking) DropdownMenuItem(
                        text = { Text(stringResource(Res.string.planet_track_title)) },
                        onClick = { menu = null; onPlanetTracking() }
                    )
                    if (availability.overlay) DropdownMenuItem(
                        text = { Text(stringResource(Res.string.toggle_overlay)) },
                        onClick = onToggleOverlay,
                        leadingIcon = {
                            Icon(
                                if (showOverlayPanel) Icons.Default.Visibility
                                else Icons.Default.VisibilityOff,
                                contentDescription = null
                            )
                        },
                        trailingIcon = {
                            Switch(checked = showOverlayPanel, onCheckedChange = null)
                        }
                    )
                    if (availability.focusAssist) DropdownMenuItem(
                        text = { Text(stringResource(Res.string.focus_assist)) },
                        onClick = { if (inspecting) menu = null; onToggleFocusAssist() },
                        leadingIcon = {
                            Icon(Icons.Default.CenterFocusWeak, contentDescription = null)
                        },
                        trailingIcon = {
                            Switch(checked = focusAssistEnabled, onCheckedChange = null)
                        }
                    )
                    if (onAutofocus != null) DropdownMenuItem(
                        text = { Text(stringResource(Res.string.autofocus_title)) },
                        onClick = { menu = null; onAutofocus() },
                        leadingIcon = {
                            Icon(Icons.Default.CenterFocusWeak, contentDescription = null)
                        }
                    )
                    if (availability.centerMarker) DropdownMenuItem(
                        text = { Text(stringResource(Res.string.image_center_marker)) },
                        onClick = { if (inspecting) menu = null; onToggleCenterMarker() },
                        leadingIcon = {
                            Icon(Icons.Default.FilterCenterFocus, contentDescription = null)
                        },
                        trailingIcon = {
                            Switch(checked = showCenterMarker, onCheckedChange = null)
                        }
                    )
                    if (!inspecting) LocalStarWorkspace.current?.let { workspace ->
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.star_inspect)) },
                            onClick = { menu = null; workspace.open(InspectionSource.Live) },
                            modifier = Modifier.testTag("preview-inspect-stars")
                        )
                    }
                    if (availability.plateSolve) DropdownMenuItem(
                        text = { Text(stringResource(Res.string.plate_solve_current_frame)) },
                        onClick = { menu = null; onSolveCurrentFrame() },
                        enabled = !currentFrameSolveBusy,
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
                    )
                    if (availability.lp750) Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = lp750Available) { onToggleLp750(!lp750Enabled) }
                            .padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(Res.string.lp750_preview_mapping),
                            modifier = Modifier.weight(1f),
                            color = if (lp750Available) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        )
                        IconButton(onClick = { showLp750Help = true }) {
                            Icon(Icons.Default.HelpOutline, stringResource(Res.string.lp750_help_button))
                        }
                        Switch(
                            checked = lp750Enabled && lp750Available,
                            onCheckedChange = if (lp750Available) onToggleLp750 else null,
                            enabled = lp750Available
                        )
                    }
                }
            }
        }
    }

    if (showLp750Help) AlertDialog(
        onDismissRequest = { showLp750Help = false },
        title = { Text(stringResource(Res.string.lp750_help_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.lp750_help_description))
                Lp750Credit()
            }
        },
        confirmButton = {
            ObservatoryPrimaryButton(onClick = { showLp750Help = false }) {
                Text(stringResource(Res.string.ok))
            }
        }
    )
}

@Composable
private fun SolarPreviewMenu(
    onBack: () -> Unit,
    onFindSolarRoi: (() -> Unit)?,
    findingSolarRoi: Boolean,
    onOpenSolarScan: () -> Unit,
    onOpenSolarReconstruction: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(stringResource(Res.string.solar_scan)) },
        leadingIcon = { Icon(Icons.Default.ArrowBack, stringResource(Res.string.back)) },
        onClick = onBack
    )
    DropdownMenuItem(
        text = { Text(stringResource(Res.string.solar_capture_find_roi)) },
        enabled = onFindSolarRoi != null && !findingSolarRoi,
        onClick = { onFindSolarRoi?.invoke() }
    )
    DropdownMenuItem(
        text = { Text(stringResource(Res.string.solar_hardware_tab)) },
        onClick = onOpenSolarScan
    )
    DropdownMenuItem(
        text = { Text(stringResource(Res.string.solar_scan_reconstruct)) },
        onClick = onOpenSolarReconstruction
    )
}

/**
 * Preview chrome button: 44dp visual with a 48dp minimum touch target, so it
 * still works with gloves while staying out of the preview's way.
 */
@Composable
private fun PreviewChromeButton(
    onClick: () -> Unit,
    description: String,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    Surface(
        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
        shape = CircleShape,
        shadowElevation = 2.dp,
        modifier = Modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description }
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}
