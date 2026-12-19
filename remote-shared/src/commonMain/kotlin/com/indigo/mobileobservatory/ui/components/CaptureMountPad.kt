package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import org.jetbrains.compose.resources.StringResource
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.ui.screens.awaitMountPresses

/** Preview-only manual control. Ownership covers one held press, including cancellation/disposal. */
@Composable
fun CaptureMountPad(
    rate: MountSlewRate,
    enabled: Boolean,
    onMoveStart: (MountDirection) -> Unit,
    onMoveStop: (MountDirection) -> Unit,
    onRateChange: ((MountSlewRate) -> Unit)?,
    modifier: Modifier = Modifier,
    raOnly: Boolean = false,
    canStart: Boolean = enabled
) {
    val start by rememberUpdatedState(onMoveStart)
    val stop by rememberUpdatedState(onMoveStop)
    val focused = LocalWindowInfo.current.isWindowFocused
    val held = remember { CapturePadHold() }
    var ratesOpen by remember { mutableStateOf(false) }
    fun release() = held.end()
    CapturePadLifecycle { release(); ratesOpen = false }
    DisposableEffect(enabled, focused, raOnly) { onDispose { release() } }
    LaunchedEffect(enabled) { if (!enabled) ratesOpen = false }
    val mayStart = focused && enabled && canStart && !ratesOpen
    val begin: (MountDirection) -> Boolean = { direction ->
        if (!mayStart || held.direction != null) false
        else {
            val releaseAtPress = stop
            held.begin(direction) { releaseAtPress(direction) }
            start(direction)
            true
        }
    }
    val centerWidth = if (LocalDensity.current.fontScale >= 1.5f) 72.dp else 48.dp
    val speedDescription = stringResource(Res.string.capture_mount_speed_value, rate.label)
    Column(modifier.testTag("capture-mount-pad"), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!raOnly) DirectionPadButton(Icons.Default.ArrowUpward, MountDirection.NORTH, Res.string.move_north,
            mayStart, held, begin)
        Row(verticalAlignment = Alignment.CenterVertically) {
            DirectionPadButton(Icons.Default.ArrowBack, MountDirection.WEST, Res.string.move_west,
                mayStart, held, begin)
            if (raOnly || onRateChange == null) {
                Text("R${rate.index}", style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 12.dp))
            } else Box {
                FilledTonalButton(
                    onClick = { release(); ratesOpen = true },
                    enabled = mayStart && held.direction == null,
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.width(centerWidth).height(48.dp).testTag("capture-mount-speed")
                        .semantics { contentDescription = speedDescription }
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(rate.label, style = MaterialTheme.typography.labelSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Default.ArrowDropDown, stringResource(Res.string.capture_mount_speed),
                            Modifier.size(14.dp))
                    }
                }
                DropdownMenu(expanded = ratesOpen, onDismissRequest = { ratesOpen = false },
                    modifier = Modifier.heightIn(max = 320.dp).testTag("capture-mount-speeds")) {
                    ObservatoryPopupBackHandler { ratesOpen = false }
                    MountSlewRate.entries.forEach { choice ->
                        DropdownMenuItem(
                            text = { Text(choice.label) },
                            onClick = { ratesOpen = false; onRateChange(choice) },
                            modifier = Modifier.testTag("capture-mount-rate-${choice.name}")
                                .semantics { selected = rate == choice },
                            trailingIcon = {
                                if (choice == rate) Icon(Icons.Default.Check, null, Modifier.size(18.dp))
                            }
                        )
                    }
                }
            }
            DirectionPadButton(Icons.Default.ArrowForward, MountDirection.EAST, Res.string.move_east,
                mayStart, held, begin)
        }
        if (!raOnly) DirectionPadButton(Icons.Default.ArrowDownward, MountDirection.SOUTH, Res.string.move_south,
            mayStart, held, begin)
    }
}

@Composable
private fun DirectionPadButton(
    icon: ImageVector,
    direction: MountDirection,
    description: StringResource,
    canStart: Boolean,
    held: CapturePadHold,
    begin: (MountDirection) -> Boolean
) {
    val currentBegin by rememberUpdatedState(begin)
    val pressed = held.direction == direction
    val enabled = pressed || canStart && held.direction == null
    val label = stringResource(description)
    Box(
        Modifier.size(48.dp).testTag("capture-mount-${direction.name.lowercase()}")
            .semantics {
                contentDescription = label
                role = Role.Button
                if (!enabled) disabled()
            }
            .pointerInput(held, direction) {
                awaitMountPresses {
                    if (!currentBegin(direction)) null else ({ held.end(direction) })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = if (pressed) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .88f),
            contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(22.dp)) }
        }
    }
}

private class CapturePadHold {
    var direction by mutableStateOf<MountDirection?>(null)
        private set
    private var release: (() -> Unit)? = null
    fun begin(move: MountDirection, onRelease: () -> Unit) {
        direction = move
        release = onRelease
    }
    fun end(move: MountDirection? = direction) {
        if (direction == null || move != direction) return
        val stop = release
        direction = null
        release = null
        stop?.invoke()
    }
}

@Composable
internal expect fun CapturePadLifecycle(onPause: () -> Unit)
