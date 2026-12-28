package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.planet.*
import com.indigo.mobileobservatory.ui.components.formatDecimal

private fun PlanetPhase.label(recording: Boolean) = when (this) {
    PlanetPhase.OFF -> Res.string.planet_track_title
    PlanetPhase.SEARCH -> if (recording) Res.string.planet_track_holding else Res.string.planet_track_search
    PlanetPhase.TOO_LARGE -> if (recording) Res.string.planet_track_clipped else Res.string.planet_track_too_large
    PlanetPhase.SOFTWARE -> Res.string.planet_track_following
    PlanetPhase.ARM -> Res.string.planet_track_needs_calibration
    PlanetPhase.CALIBRATING -> Res.string.planet_track_calibrating
    PlanetPhase.READY -> Res.string.planet_track_ready
    PlanetPhase.FAILED -> Res.string.planet_track_failed
}

@Composable
fun PlanetTrackingBadge(ui: PlanetPanelState, recording: Boolean, open: () -> Unit) {
    val fixed = recording && ui.mode == PlanetTrackingMode.OFF && ui.crop != null
    if (ui.mode == PlanetTrackingMode.OFF && !fixed) return
    val attention = ui.phase == PlanetPhase.FAILED || ui.phase == PlanetPhase.TOO_LARGE ||
        (recording && ui.phase == PlanetPhase.SEARCH)
    Surface(onClick = open, shape = MaterialTheme.shapes.small, color = if (attention)
        MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant) {
        Text(stringResource(if (fixed) Res.string.planet_track_fixed else ui.phase.label(recording)), Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun PlanetTrackingDialog(
    ui: PlanetPanelState,
    recording: Boolean,
    settingsLocked: Boolean,
    mountAvailable: Boolean,
    select: (PlanetTrackingMode, Double, Int) -> Unit,
    arm: () -> Unit,
    editReadout: (() -> Unit)?,
    motionStopButton: @Composable () -> Unit,
    close: () -> Unit
) {
    val enabled = ui.mode != PlanetTrackingMode.OFF
    val mountSelected = ui.mode == PlanetTrackingMode.CONTINUOUS
    val driving = ui.phase == PlanetPhase.CALIBRATING || ui.phase == PlanetPhase.READY
    var advanced by rememberSaveable { mutableStateOf(false) }
    val window = LocalWindowInfo.current.containerSize
    val width = with(LocalDensity.current) { window.width.toDp() }
    val wide = width >= 600.dp && window.width > window.height
    val disclosure: @Composable () -> Unit = {
        val state = stringResource(if (advanced) Res.string.planet_wfc_expanded else Res.string.planet_wfc_collapsed)
        TextButton(onClick = { advanced = !advanced }, modifier = Modifier.semantics { stateDescription = state }) {
            Text(stringResource(Res.string.planet_wfc_advanced))
            Icon(if (advanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
        }
    }
    val settings: @Composable () -> Unit = {
        if (!settingsLocked && driving) Text(stringResource(Res.string.planet_track_motion_locked),
            style = MaterialTheme.typography.bodySmall)
        PlanetTrackingSettings(ui, !settingsLocked && !driving, select, editReadout)
    }
    val mainControls: @Composable () -> Unit = {
        TrackingSwitch(stringResource(Res.string.planet_track_soft), enabled, !settingsLocked || (recording && enabled)) { follow ->
            select(if (follow) PlanetTrackingMode.SOFTWARE else PlanetTrackingMode.OFF, ui.fraction, ui.detectionIntervalMs)
        }
        if (!enabled) {
            Text(stringResource(if (recording && ui.crop != null) Res.string.planet_track_fixed
                else Res.string.planet_track_soft_hint), style = MaterialTheme.typography.bodySmall)
        } else {
            Text(stringResource(ui.phase.label(recording)), style = MaterialTheme.typography.labelLarge,
                color = if (ui.phase == PlanetPhase.FAILED || ui.phase == PlanetPhase.TOO_LARGE)
                    MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            if (ui.outputWidth > 0 && ui.outputHeight > 0) {
                Text(stringResource(Res.string.planet_track_sizes, ui.width, ui.height,
                    ui.outputWidth, ui.outputHeight),
                    style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            TrackingSwitch(stringResource(Res.string.planet_track_continuous), mountSelected, !settingsLocked) { center ->
                select(if (center) PlanetTrackingMode.CONTINUOUS else PlanetTrackingMode.SOFTWARE,
                    ui.fraction, ui.detectionIntervalMs)
            }
            if (mountSelected && !driving) {
                if (!mountAvailable) {
                    Text(stringResource(Res.string.planet_track_mount_required), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                } else if (!settingsLocked && (ui.phase == PlanetPhase.ARM || ui.phase == PlanetPhase.FAILED)) {
                    if (!ui.hasFreshMountTarget) {
                        Text(stringResource(Res.string.planet_track_mount_wait), style = MaterialTheme.typography.bodySmall)
                    }
                    ObservatorySecondaryButton(onClick = arm, enabled = ui.hasFreshMountTarget) {
                        Text(stringResource(Res.string.planet_track_arm))
                    }
                }
            }
            if (!wide) {
                disclosure()
                if (advanced) settings()
            }
        }
        if (settingsLocked) Text(stringResource(Res.string.planet_track_record_locked),
            style = MaterialTheme.typography.bodySmall)
    }
    AlertDialog(
        onDismissRequest = close,
        modifier = if (wide) Modifier.width(minOf(width - 48.dp, if (enabled && advanced) 720.dp else 500.dp))
            else Modifier,
        properties = DialogProperties(usePlatformDefaultWidth = !wide),
        title = {
            if (wide && enabled) Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.planet_track_title), Modifier.weight(1f))
                disclosure()
            } else Text(stringResource(Res.string.planet_track_title))
        },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) { mainControls() }
                if (wide && enabled && advanced) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) { settings() }
                }
            }
        },
        dismissButton = motionStopButton,
        confirmButton = { TextButton(onClick = close) { Text(stringResource(Res.string.planet_track_done)) } })
}

@Composable
private fun TrackingSwitch(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = change)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun PlanetTrackingSettings(ui: PlanetPanelState, editable: Boolean,
    select: (PlanetTrackingMode, Double, Int) -> Unit, editReadout: (() -> Unit)?) {
    Text(stringResource(Res.string.planet_track_window), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(1.0 / 3 to "1/3", .5 to "1/2", 2.0 / 3 to "2/3",
            1.0 to stringResource(Res.string.planet_track_full)).forEach { (fraction, label) ->
            FilterChip(selected = ui.fraction == fraction, enabled = editable,
                onClick = { select(ui.mode, fraction, ui.detectionIntervalMs) }, label = { Text(label) }, shape = MaterialTheme.shapes.small)
        }
    }
    Text(stringResource(Res.string.planet_track_window_hint), style = MaterialTheme.typography.bodySmall)
    if (editReadout != null) TextButton(onClick = editReadout, enabled = editable) {
        Text(stringResource(Res.string.planet_track_readout))
    }
    Text(stringResource(Res.string.planet_track_detection), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(100, 200, 500).forEach { interval ->
            FilterChip(selected = ui.detectionIntervalMs == interval, enabled = editable,
                modifier = Modifier.testTag("planet-interval-$interval"),
                onClick = { select(ui.mode, ui.fraction, interval) },
                label = { Text(interval.toString()) }, shape = MaterialTheme.shapes.small)
        }
    }
    Text(stringResource(Res.string.planet_track_interval_hint), style = MaterialTheme.typography.bodySmall)
    ui.axis?.let { axis ->
        val ra = axis == "WEST" || axis == "EAST"
        Text(stringResource(Res.string.planet_track_axis, if (ra) "RA" else "DEC", ui.step))
    }
    val before = ui.beforePx
    val after = ui.afterPx
    if (before != null && after != null) Text(stringResource(Res.string.planet_track_residual,
        ui.corrections, formatDecimal(before, 1), formatDecimal(after, 1)), style = MaterialTheme.typography.bodySmall)
    if (ui.detail.isNotBlank()) Text(ui.detail, style = MaterialTheme.typography.bodySmall)
}
