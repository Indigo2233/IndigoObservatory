package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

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
            MountDirectionWheel(
                hold = hold,
                actions = actions,
                mayStart = mayStart,
                canStopMotion = mount.canStopMotion
            )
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
        label = { Text(label, maxLines = 1) }, shape = MaterialTheme.shapes.small)
}

private enum class ZeroAction { GO, RESET }

@Composable
private fun MountZeroActions(mount: ObservatoryMountUi, actions: ObservatoryMountActions, canChange: Boolean) {
    val canGo = canChange && mount.canHome
    val canReset = canChange && mount.canSetHome
    var confirmation by remember(canGo, canReset) { mutableStateOf<ZeroAction?>(null) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ObservatorySecondaryButton(onClick = { confirmation = ZeroAction.GO }, enabled = canGo) {
            Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(Res.string.home))
        }
        ObservatorySecondaryButton(onClick = { confirmation = ZeroAction.RESET }, enabled = canReset) {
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

private fun wheelSectorDirection(
    position: Offset,
    width: Float,
    height: Float,
    innerRadiusPx: Float,
    outerRadiusPx: Float
): MountDirection? {
    val dx = position.x - width / 2f
    val dy = position.y - height / 2f
    val dist = hypot(dx, dy)
    if (dist <= innerRadiusPx || dist > outerRadiusPx) return null
    val deg = atan2(dy, dx) * (180.0 / PI)
    return when {
        deg >= -135.0 && deg < -45.0 -> MountDirection.NORTH
        deg >= -45.0 && deg < 45.0 -> MountDirection.EAST
        deg >= 45.0 && deg < 135.0 -> MountDirection.SOUTH
        else -> MountDirection.WEST
    }
}

@Composable
private fun MountDirectionWheel(
    hold: MountManualHold,
    actions: ObservatoryMountActions,
    mayStart: Boolean,
    canStopMotion: Boolean
) {
    val currentActions by rememberUpdatedState(actions)
    val canStart by rememberUpdatedState(mayStart)
    val redNight = ObservatoryTheme.redNight
    val activeDirection = hold.direction
    val wheelEnabled = activeDirection != null || mayStart

    val sectorIdleColor = if (wheelEnabled) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    }
    val sectorPressedColor = MaterialTheme.colorScheme.primaryContainer
    val sectorBorderColor = MaterialTheme.colorScheme.outlineVariant
    val sectorPressedStroke = MaterialTheme.colorScheme.primary
    val dividerGapColor = MaterialTheme.colorScheme.background
    val dividerLineColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    val stopBg = if (canStopMotion) {
        if (redNight) MaterialTheme.colorScheme.error else Color(0xFFC62828)
    } else {
        (if (redNight) MaterialTheme.colorScheme.error else Color(0xFFC62828)).copy(alpha = 0.28f)
    }
    val stopInk = if (canStopMotion) {
        if (redNight) MaterialTheme.colorScheme.onError else Color.White
    } else {
        (if (redNight) MaterialTheme.colorScheme.onError else Color.White).copy(alpha = 0.45f)
    }
    val stopBorder = if (canStopMotion) {
        if (redNight) MaterialTheme.colorScheme.errorContainer else Color(0xFFFF7A72).copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Box(
        modifier = Modifier
            .size(224.dp)
            .pointerInput(hold) {
                val innerRadiusPx = 48.dp.toPx()
                val outerRadiusPx = size.width.coerceAtMost(size.height) / 2f
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val dir = wheelSectorDirection(
                        down.position,
                        size.width.toFloat(),
                        size.height.toFloat(),
                        innerRadiusPx,
                        outerRadiusPx
                    ) ?: return@awaitEachGesture
                    if (!canStart || !hold.begin(dir, currentActions)) return@awaitEachGesture
                    down.consume()
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            val nowDir = wheelSectorDirection(
                                change.position,
                                size.width.toFloat(),
                                size.height.toFloat(),
                                innerRadiusPx,
                                outerRadiusPx
                            )
                            if (!change.pressed || change.isConsumed || event.type == PointerEventType.Exit || nowDir != dir) {
                                break
                            }
                            if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.id == down.id && it.isConsumed }) {
                                break
                            }
                        }
                    } finally {
                        hold.end(dir)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val outerR = size.minDimension / 2f - 1.dp.toPx()
            val innerR = 48.dp.toPx()
            val outerRect = Rect(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
            val innerRect = Rect(cx - innerR, cy - innerR, cx + innerR, cy + innerR)
            val sectors = listOf(
                MountDirection.NORTH to -135f,
                MountDirection.EAST to -45f,
                MountDirection.SOUTH to 45f,
                MountDirection.WEST to 135f
            )
            sectors.forEach { (direction, startAngle) ->
                val pressed = activeDirection == direction
                val path = Path().apply {
                    arcTo(outerRect, startAngle, 90f, forceMoveTo = true)
                    arcTo(innerRect, startAngle + 90f, -90f, forceMoveTo = false)
                    close()
                }
                drawPath(path, if (pressed) sectorPressedColor else sectorIdleColor)
                if (pressed) {
                    drawArc(
                        color = sectorPressedStroke,
                        startAngle = startAngle + 1.5f,
                        sweepAngle = 87f,
                        useCenter = false,
                        topLeft = Offset(cx - outerR, cy - outerR),
                        size = androidx.compose.ui.geometry.Size(outerR * 2f, outerR * 2f),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                }
            }
            // Crisp radial dividers separating the 4 directional sectors.
            val dividerGapWidth = 4.dp.toPx()
            val dividerLineWidth = 1.dp.toPx()
            listOf(45.0, 135.0, 225.0, 315.0).forEach { deg ->
                val rad = deg * PI / 180.0
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                val start = Offset(cx + innerR * cosA, cy + innerR * sinA)
                val end = Offset(cx + outerR * cosA, cy + outerR * sinA)
                drawLine(color = dividerGapColor, start = start, end = end, strokeWidth = dividerGapWidth)
                drawLine(color = dividerLineColor, start = start, end = end, strokeWidth = dividerLineWidth)
            }
            drawCircle(
                color = sectorBorderColor,
                radius = outerR,
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx())
            )
            drawCircle(
                color = sectorBorderColor,
                radius = innerR,
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx())
            )
        }

        MountWheelSector(
            label = "N",
            icon = Icons.Default.KeyboardArrowUp,
            description = stringResource(Res.string.move_north),
            direction = MountDirection.NORTH,
            hold = hold,
            actions = actions,
            mayStart = mayStart,
            horizontal = false,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .size(width = 76.dp, height = 56.dp)
        )
        MountWheelSector(
            label = "S",
            icon = Icons.Default.KeyboardArrowDown,
            description = stringResource(Res.string.move_south),
            direction = MountDirection.SOUTH,
            hold = hold,
            actions = actions,
            mayStart = mayStart,
            horizontal = false,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 6.dp)
                .size(width = 76.dp, height = 56.dp)
        )
        MountWheelSector(
            label = "W",
            icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
            description = stringResource(Res.string.move_west),
            direction = MountDirection.WEST,
            hold = hold,
            actions = actions,
            mayStart = mayStart,
            horizontal = true,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 6.dp)
                .size(width = 56.dp, height = 76.dp)
        )
        MountWheelSector(
            label = "E",
            icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            description = stringResource(Res.string.move_east),
            direction = MountDirection.EAST,
            hold = hold,
            actions = actions,
            mayStart = mayStart,
            horizontal = true,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 6.dp)
                .size(width = 56.dp, height = 76.dp)
        )

        val stopDescription = stringResource(Res.string.stop_mount)
        Surface(
            onClick = { hold.end(); actions.stopMountMotion() },
            enabled = canStopMotion,
            shape = CircleShape,
            color = stopBg,
            contentColor = stopInk,
            border = BorderStroke(1.5.dp, stopBorder),
            shadowElevation = if (canStopMotion) 3.dp else 0.dp,
            modifier = Modifier
                .align(Alignment.Center)
                .size(86.dp)
                .testTag("mount-stop")
                .semantics {
                    contentDescription = stopDescription
                }
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(26.dp))
                Text(
                    text = "STOP",
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun MountWheelSector(
    label: String,
    icon: ImageVector,
    description: String,
    direction: MountDirection,
    hold: MountManualHold,
    actions: ObservatoryMountActions,
    mayStart: Boolean,
    horizontal: Boolean,
    modifier: Modifier = Modifier
) {
    val currentActions by rememberUpdatedState(actions)
    val canStart by rememberUpdatedState(mayStart)
    val pressed = hold.direction == direction
    val enabled = pressed || mayStart
    // The Web semantics bridge exposes the label even when it omits aria-disabled.
    val accessibleLabel = if (enabled) description else stringResource(Res.string.mount_move_unavailable, description)
    val contentColor = when {
        pressed -> MaterialTheme.colorScheme.onPrimaryContainer
        enabled -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    }
    Box(
        modifier = modifier
            .testTag("mount-move-${direction.name}")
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
            },
        contentAlignment = Alignment.Center
    ) {
        if (horizontal) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (direction == MountDirection.WEST) {
                    Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
                    Text(label, color = contentColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                } else {
                    Text(label, color = contentColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
                }
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                if (direction == MountDirection.NORTH) {
                    Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
                    Text(label, color = contentColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                } else {
                    Text(label, color = contentColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
                }
            }
        }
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
