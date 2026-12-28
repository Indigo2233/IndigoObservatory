package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import org.jetbrains.compose.resources.stringResource

/** One physical press owns one release, even if a new snapshot supplies a different action object. */
internal class MountManualHold {
    var direction by mutableStateOf<MountDirection?>(null)
        private set
    private var owner: ObservatoryMountActions? = null

    fun begin(request: MountDirection, actions: ObservatoryMountActions): Boolean {
        if (direction != null) return false
        direction = request
        owner = actions
        try {
            actions.startManualMove(request.name)
        } catch (failure: Throwable) {
            end(request)
            throw failure
        }
        return true
    }

    fun end(request: MountDirection? = direction) {
        if (request == null || request != direction) return
        val actions = owner
        owner = null
        direction = null
        actions?.stopManualMove(request.name)
    }
}

@Composable
internal fun MountManualControlCard(mount: ObservatoryMountUi, actions: ObservatoryMountActions) {
    val hold = remember(mount.sessionId, mount.controlEpoch) { MountManualHold() }
    val focused = LocalWindowInfo.current.isWindowFocused
    val mayHold = focused && mount.canHoldManualMove
    // Do not key this effect to busy, feedback, a polling frame or the directions reported by the mount.
    DisposableEffect(hold, mayHold) { onDispose { hold.end() } }
    val mayStart = focused && mount.canStartManualMove && hold.direction == null
    val canChange = mount.canChangeMotion && hold.direction == null
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(Res.string.manual_mount_control), style = MaterialTheme.typography.titleMedium)
            if (mount.canWrite && !mount.canManualMove) {
                Text(stringResource(Res.string.mount_manual_unsupported), style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MountSlewRate.entries.forEach { rate ->
                    FilterChip(selected = rate.name == mount.slewRate, onClick = { actions.setSlewRate(rate.name) },
                        enabled = canChange && mount.canManualMove && mount.canSetSlewRate, label = { Text(rate.label) }, shape = MaterialTheme.shapes.small)
                }
            }
            MountPressButton("N", stringResource(Res.string.move_north), MountDirection.NORTH, hold, actions, mayStart)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                MountPressButton("W", stringResource(Res.string.move_west), MountDirection.WEST, hold, actions, mayStart)
                FilledTonalButton(onClick = { hold.end(); actions.stopMountMotion() }, enabled = mount.canStopMotion, shape = MaterialTheme.shapes.small) {
                    Icon(Icons.Default.Stop, contentDescription = stringResource(Res.string.stop_mount))
                }
                MountPressButton("E", stringResource(Res.string.move_east), MountDirection.EAST, hold, actions, mayStart)
            }
            MountPressButton("S", stringResource(Res.string.move_south), MountDirection.SOUTH, hold, actions, mayStart)
            if (mount.moveStatus.isNotBlank()) Text(mount.moveStatus, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(when (mount.trackingEnabled) {
                null -> Res.string.tracking_unknown
                true -> if (mount.selectedTrackingRate == null) Res.string.tracking else Res.string.tracking_rate
                false -> Res.string.tracking_rate
            }), style = MaterialTheme.typography.labelLarge, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("OFF" to Res.string.tracking_stopped, "SIDEREAL" to Res.string.tracking_sidereal,
                    "LUNAR" to Res.string.tracking_lunar, "SOLAR" to Res.string.tracking_solar).forEach { (rate, label) ->
                    TrackingRateChip(selected = mount.selectedTrackingRate == rate, label = stringResource(label),
                        enabled = canChange && mount.canTrack, onClick = { actions.setTrackingRate(rate) })
                }
            }
            MountZeroActions(mount, actions, canChange)
        }
    }
}

@Composable
private fun TrackingRateChip(selected: Boolean, label: String, enabled: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, enabled = enabled, onClick = onClick,
        label = { Text(label, maxLines = 1) }, modifier = Modifier.heightIn(min = 40.dp), shape = MaterialTheme.shapes.small)
}

private enum class ZeroAction { GO, RESET }

@Composable
private fun MountZeroActions(mount: ObservatoryMountUi, actions: ObservatoryMountActions, canChange: Boolean) {
    val canGo = canChange && mount.canHome
    val canReset = canChange && mount.canSetHome
    var confirmation by remember(canGo, canReset) { mutableStateOf<ZeroAction?>(null) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { confirmation = ZeroAction.GO }, enabled = canGo, shape = MaterialTheme.shapes.small) {
            Icon(Icons.Default.Home, contentDescription = null)
            Text(stringResource(Res.string.home))
        }
        OutlinedButton(onClick = { confirmation = ZeroAction.RESET }, enabled = canReset, shape = MaterialTheme.shapes.small) {
            Text(stringResource(Res.string.set_home))
        }
    }
    val action = confirmation ?: return
    val go = action == ZeroAction.GO
    AlertDialog(
        onDismissRequest = { confirmation = null },
        text = { Text(stringResource(if (go) Res.string.mount_home_confirmation else Res.string.set_home_confirmation)) },
        confirmButton = {
            TextButton(enabled = if (go) canGo else canReset, onClick = {
                confirmation = null
                if (go) actions.goHome() else actions.setHomeHere()
            }) { Text(stringResource(if (go) Res.string.home else Res.string.set_home)) }
        },
        dismissButton = { TextButton(onClick = { confirmation = null }) { Text(stringResource(Res.string.cancel)) } }
    )
}

@Composable
private fun MountPressButton(
    label: String,
    description: String,
    direction: MountDirection,
    hold: MountManualHold,
    actions: ObservatoryMountActions,
    mayStart: Boolean
) {
    val currentActions by rememberUpdatedState(actions)
    val canStart by rememberUpdatedState(mayStart)
    val pressed = hold.direction == direction
    val enabled = pressed || mayStart
    // The Web semantics bridge exposes the label even when it omits aria-disabled.
    val accessibleLabel = if (enabled) description else stringResource(Res.string.mount_move_unavailable, description)
    Surface(
        shape = MaterialTheme.shapes.large,
        color = when {
            pressed -> MaterialTheme.colorScheme.primaryContainer
            enabled -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
        },
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = if (enabled) 1f else .38f),
        tonalElevation = 1.dp,
        modifier = Modifier.size(56.dp).testTag("mount-move-${direction.name}")
            .semantics {
                role = Role.Button
                contentDescription = accessibleLabel
                if (!enabled) disabled()
            }
            .pointerInput(hold, direction) {
                awaitMountPresses {
                    if (!canStart || !hold.begin(direction, currentActions)) null
                    else ({ hold.end(direction) })
                }
            }
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(label) }
    }
}

/** Both pads release the exact press they started, even after a poll replaces the callbacks. */
internal suspend fun PointerInputScope.awaitMountPresses(begin: () -> (() -> Unit)?) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val release = begin() ?: return@awaitEachGesture
        down.consume()
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val position = change.position
                if (!change.pressed || change.isConsumed || event.type == PointerEventType.Exit ||
                    position.x < 0f || position.y < 0f || position.x >= size.width || position.y >= size.height
                ) break
                // A scroll parent may consume this movement after the main pass.
                if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.id == down.id && it.isConsumed }) break
            }
        } finally {
            release()
        }
    }
}
