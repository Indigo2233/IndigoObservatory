package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryGotoPanel(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    selectedTarget: ObservatoryTargetUi?,
    onChooseTarget: () -> Unit,
    modifier: Modifier = Modifier
) {
    val mount = state.mount
    val canControl = state.canControl && mount.canWrite
    var name by remember { mutableStateOf(selectedTarget?.name.orEmpty()) }
    var raText by remember { mutableStateOf("") }
    var decText by remember { mutableStateOf("") }
    var frame by remember { mutableStateOf("J2000") }
    var confirmed by remember(mount.sessionId, mount.controlEpoch, canControl) { mutableStateOf(false) }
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
    val tolerance = toleranceText.toDoubleOrNull()?.takeIf { it in 1.0..30.0 }
    val ready = canControl && mount.canChangeMotion && name.trim().length in 1..80 && ra != null && dec != null

    ObservatoryCard(
        modifier = modifier,
        title = stringResource(Res.string.observatory_mount_goto),
        subtitle = when {
            !mount.connected -> stringResource(Res.string.observatory_mount_disconnected)
            !canControl -> stringResource(Res.string.observatory_control_read_only)
            else -> selectedTarget?.type
        }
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
                enabled = ready && confirmed && mount.canGoto && tolerance != null,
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
                enabled = ready && confirmed && mount.canSync,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_stop),
                onClick = actions.mount::stopMountMotion,
                enabled = mount.canStopMotion && (mount.moving || mount.precisionGotoActive),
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

