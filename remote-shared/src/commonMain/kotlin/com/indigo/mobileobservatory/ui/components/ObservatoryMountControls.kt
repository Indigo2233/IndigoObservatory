package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import org.jetbrains.compose.resources.stringResource

private val SLEW_RATES = listOf(
    "RATE_0_25X",
    "RATE_0_5X",
    "RATE_1X",
    "RATE_2X",
    "RATE_4X",
    "RATE_8X",
    "RATE_16X",
    "RATE_24X",
    "RATE_HALF",
    "RATE_MAX"
)

@Composable
fun ObservatoryMountPad(
    mount: ObservatoryMountUi,
    canControl: Boolean,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val enabled = canControl && mount.connected && mount.canManualMove
    val size = if (compact) 52.dp else 60.dp
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        DirectionHoldButton(
            label = stringResource(Res.string.observatory_mount_direction_north),
            icon = Icons.Default.ArrowUpward,
            enabled = enabled,
            size = size,
            onStart = { actions.mount.startManualMove("NORTH") },
            onStop = actions.mount::stopManualMove
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DirectionHoldButton(
                label = stringResource(Res.string.observatory_mount_direction_west),
                icon = Icons.Default.ChevronLeft,
                enabled = enabled,
                size = size,
                onStart = { actions.mount.startManualMove("WEST") },
                onStop = actions.mount::stopManualMove
            )
            SquareStopButton(
                enabled = canControl && mount.connected && (mount.canStop || mount.manualDirection != null),
                size = size,
                onClick = actions.mount::stopMountMotion
            )
            DirectionHoldButton(
                label = stringResource(Res.string.observatory_mount_direction_east),
                icon = Icons.Default.ChevronRight,
                enabled = enabled,
                size = size,
                onStart = { actions.mount.startManualMove("EAST") },
                onStop = actions.mount::stopManualMove
            )
        }
        DirectionHoldButton(
            label = stringResource(Res.string.observatory_mount_direction_south),
            icon = Icons.Default.ArrowDownward,
            enabled = enabled,
            size = size,
            onStart = { actions.mount.startManualMove("SOUTH") },
            onStop = actions.mount::stopManualMove
        )
        Text(
            text = mount.manualDirection?.let { stringResource(Res.string.observatory_movement_value, it) }
                ?: stringResource(Res.string.observatory_mount_manual_hint),
            style = MaterialTheme.typography.labelSmall,
            color = if (mount.manualDirection != null) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun DirectionHoldButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    size: androidx.compose.ui.unit.Dp,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    LaunchedEffect(enabled, pressed) {
        if (!enabled) return@LaunchedEffect
        if (pressed) {
            onStart()
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                onStop()
            }
        }
    }
    androidx.compose.material3.Surface(
        modifier = Modifier
            .width(size)
            .heightIn(min = size)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {}
            ),
        color = if (pressed && enabled) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (pressed && enabled) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outline
        )
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, contentDescription = null, modifier = Modifier.width(22.dp))
                Text(label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun SquareStopButton(enabled: Boolean, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    ObservatoryActionButton(
        text = stringResource(Res.string.observatory_stop),
        onClick = onClick,
        enabled = enabled,
        tone = ObservatoryButtonTone.DANGER,
        modifier = Modifier.width(size).heightIn(size)
    )
}

@Composable
fun ObservatoryMountStatusCard(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier
) {
    val mount = state.mount
    val canControl = state.canControl
    ObservatoryCard(
        modifier = modifier,
        title = stringResource(Res.string.observatory_mount),
        subtitle = if (mount.connected) mount.motionLabel.ifBlank { mount.state }
        else stringResource(Res.string.observatory_mount_disconnected)
    ) {
        if (!mount.connected) {
            Text(
                stringResource(Res.string.observatory_mount_disconnected),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_mount_connect),
                    onClick = actions.mount::connectMount,
                    enabled = canControl,
                    tone = ObservatoryButtonTone.PRIMARY,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_mount_read_site),
                    onClick = actions.mount::readMountSite,
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_mount_coordinates),
                "${formatRa(mount.raHours ?: 0.0)}  ${formatDec(mount.decDegrees ?: 0.0)}"
            )
            mount.siteLatitudeDeg?.let { lat ->
                ObservatoryItemLine(
                    stringResource(Res.string.observatory_mount_site),
                    "${formatDecimal(lat, 4)}°, ${formatDecimal(mount.siteLongitudeDeg ?: 0.0, 4)}°"
                )
            } ?: ObservatoryItemLine(
                stringResource(Res.string.observatory_mount_site),
                stringResource(Res.string.observatory_mount_site_missing)
            )
            ObservatoryItemLine(
                stringResource(Res.string.observatory_mount_tracking),
                when (mount.trackingEnabled) {
                    true -> stringResource(Res.string.observatory_mount_tracking_on) +
                        (mount.trackingRate?.takeIf(String::isNotBlank)?.let { " · $it" } ?: "")
                    false -> stringResource(Res.string.observatory_mount_tracking_off)
                    null -> "—"
                }
            )
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_mount_tracking),
                checked = mount.trackingEnabled == true,
                onCheckedChange = actions.mount::setTracking,
                enabled = canControl
            )
            ObservatoryChoiceRow(
                options = listOf(
                    "SIDEREAL" to stringResource(Res.string.observatory_mount_rate_sidereal),
                    "SOLAR" to stringResource(Res.string.observatory_mount_rate_solar),
                    "LUNAR" to stringResource(Res.string.observatory_mount_rate_lunar)
                ),
                selected = mount.trackingRate,
                onSelect = actions.mount::setTrackingRate,
                enabled = canControl
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(Res.string.observatory_mount_slew_rate),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = "−",
                    onClick = {
                        val index = SLEW_RATES.indexOf(mount.slewRate).coerceAtLeast(0)
                        actions.mount.setSlewRate(SLEW_RATES[(index - 1).coerceAtLeast(0)])
                    },
                    enabled = canControl,
                    modifier = Modifier.width(56.dp)
                )
                Text(mount.slewRate, style = MaterialTheme.typography.labelMedium)
                ObservatoryActionButton(
                    text = "+",
                    onClick = {
                        val index = SLEW_RATES.indexOf(mount.slewRate).let { if (it < 0) 0 else it }
                        actions.mount.setSlewRate(SLEW_RATES[(index + 1).coerceAtMost(SLEW_RATES.lastIndex)])
                    },
                    enabled = canControl,
                    modifier = Modifier.width(56.dp)
                )
            }
            ObservatoryDivider()
            ObservatoryMountPad(
                mount = mount,
                canControl = canControl,
                actions = actions,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_mount_home),
                    onClick = actions.mount::goHome,
                    enabled = canControl && mount.canHome && !mount.busy,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_mount_read_site),
                    onClick = actions.mount::readMountSite,
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_mount_sync_time),
                    onClick = actions.mount::syncMountTime,
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
            }
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_mount_disconnect),
                onClick = actions.mount::disconnectMount,
                enabled = canControl,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun ObservatoryGotoPanel(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    selectedTarget: ObservatoryTargetUi?,
    onChooseTarget: () -> Unit,
    modifier: Modifier = Modifier
) {
    val mount = state.mount
    val canControl = state.canControl && mount.connected
    var name by remember { mutableStateOf(selectedTarget?.name.orEmpty()) }
    var raText by remember { mutableStateOf("") }
    var decText by remember { mutableStateOf("") }
    var frame by remember { mutableStateOf("J2000") }
    var confirmed by remember { mutableStateOf(false) }
    var toleranceText by remember { mutableStateOf("5.0") }

    LaunchedEffect(selectedTarget?.id, selectedTarget?.name) {
        selectedTarget?.let { target ->
            name = target.name
            if (target.raHours != 0.0 || target.decDegrees != 0.0) {
                raText = formatDecimal(target.raHours, 5)
                decText = formatDecimal(target.decDegrees, 4)
            }
            confirmed = false
        }
    }
    val ra = raText.toDoubleOrNull()?.takeIf { it in 0.0..24.0 }
    val dec = decText.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
    val tolerance = toleranceText.toDoubleOrNull()?.takeIf { it in 0.5..60.0 }
    val ready = canControl && name.isNotBlank() && ra != null && dec != null

    ObservatoryCard(
        modifier = modifier,
        title = stringResource(Res.string.observatory_mount_goto),
        subtitle = if (canControl) selectedTarget?.type else stringResource(Res.string.observatory_mount_disconnected)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryTextField(
                label = stringResource(Res.string.observatory_mount_target),
                value = name,
                onValueChange = { name = it; confirmed = false },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_choose_target),
                onClick = onChooseTarget,
                enabled = canControl,
                modifier = Modifier.width(96.dp)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_mount_ra),
                value = raText,
                onValueChange = { raText = it; confirmed = false },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_mount_dec),
                value = decText,
                onValueChange = { decText = it; confirmed = false },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
        }
        ObservatoryChoiceRow(
            options = listOf("J2000" to "J2000", "JNOW" to "JNOW"),
            selected = frame,
            onSelect = { frame = it; confirmed = false },
            enabled = canControl
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = confirmed,
                    enabled = canControl,
                    role = Role.Checkbox,
                    onValueChange = { confirmed = it }
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = confirmed,
                onCheckedChange = { confirmed = it },
                enabled = canControl
            )
            Text(
                stringResource(Res.string.observatory_mount_confirm),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_mount_goto_action),
            onClick = {
                actions.mount.goto(name.trim(), requireNotNull(ra), requireNotNull(dec), frame)
                confirmed = false
            },
            enabled = ready && confirmed && mount.canGoto,
            tone = ObservatoryButtonTone.WARNING,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_mount_tolerance),
                value = toleranceText,
                onValueChange = { toleranceText = it; confirmed = false },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_mount_precision_action),
                onClick = {
                    actions.mount.startPrecisionGoto(
                        name = name.trim(),
                        raHours = requireNotNull(ra),
                        decDegrees = requireNotNull(dec),
                        frame = frame,
                        toleranceArcmin = requireNotNull(tolerance)
                    )
                    confirmed = false
                },
                enabled = ready && tolerance != null,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_mount_sync),
                onClick = {
                    actions.mount.sync(name.trim(), requireNotNull(ra), requireNotNull(dec), frame)
                    confirmed = false
                },
                enabled = ready && confirmed,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_stop),
                onClick = actions.mount::stopMountMotion,
                enabled = canControl && mount.moving,
                tone = ObservatoryButtonTone.DANGER,
                modifier = Modifier.weight(1f)
            )
        }
        mount.precisionGotoMessage?.takeIf(String::isNotBlank)?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

