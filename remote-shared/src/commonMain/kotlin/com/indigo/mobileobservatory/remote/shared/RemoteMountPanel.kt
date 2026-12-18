package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun RemoteMountPanel(
    state: RemoteUiState,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val mount = snapshot.mount
    val canControl = state.canControl
    val connected = mount.connected
    var gotoName by remember { mutableStateOf("") }
    var gotoRa by remember { mutableStateOf("") }
    var gotoDec by remember { mutableStateOf("") }
    var gotoJnow by remember { mutableStateOf(false) }
    var gotoConfirmed by remember { mutableStateOf(false) }
    var toleranceText by remember { mutableStateOf("5.0") }
    val raValue = gotoRa.toDoubleOrNull()?.takeIf { it in 0.0..24.0 }
    val decValue = gotoDec.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
    val toleranceValue = toleranceText.toDoubleOrNull()?.takeIf { it in 1.0..30.0 }
    val gotoReady = canControl && connected && gotoName.isNotBlank() &&
        raValue != null && decValue != null && gotoConfirmed

    DisposableEffect(Unit) {
        onDispose { controller.stopManualMove() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!connected) {
            RemoteCard {
                Text(
                    "赤道仪未连接",
                    color = RemoteColors.Warn,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "请先通过 Host 连接赤道仪。远程端只传递控制指令，实际串口、USB 或网络连接由 Host 执行。",
                    color = RemoteColors.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
                RemoteActionButton(
                    text = "连接赤道仪",
                    onClick = { controller.sendCommand(RemoteCommands.connectMount()) },
                    enabled = canControl,
                    modifier = Modifier.fillMaxWidth(),
                    accent = RemoteColors.Accent
                )
            }
        }

        RemoteCard(title = "运动与安全") {
            RemoteItemLine(
                "架台状态",
                mount.state + (mount.motionLabel.takeIf(String::isNotBlank)?.let { " · $it" } ?: ""),
                if (connected) RemoteColors.Good else RemoteColors.Muted
            )
            RemoteItemLine(
                "当前坐标",
                "RA ${mount.raText} · Dec ${mount.decText}"
            )
            mount.siteLatitudeDeg?.let { lat ->
                RemoteItemLine(
                    "台址",
                    "${formatFixed(lat, 4)}°, ${formatFixed(mount.siteLongitudeDeg ?: 0.0, 4)}°"
                )
            }
            RemoteItemLine(
                "跟踪",
                if (mount.trackingEnabled == true) "开启 ${mount.trackingRate ?: ""}" else "关闭",
                if (mount.trackingEnabled == true) RemoteColors.Good else RemoteColors.Muted
            )
            Text(
                if (state.manualDirection != null) "正在手动移动：${state.manualDirection}" else "手动移动采用短租约，松手、切页或断线后 Host 会自动停止。",
                color = if (state.manualDirection != null) RemoteColors.Warn else RemoteColors.Faint,
                style = MaterialTheme.typography.labelSmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteActionButton(
                    text = "立即 STOP",
                    onClick = { controller.sendCommand(RemoteCommands.mountStop()) },
                    enabled = canControl && connected,
                    modifier = Modifier.weight(1f),
                    accent = RemoteColors.Danger
                )
                RemoteActionButton(
                    text = "回零位",
                    onClick = { controller.sendCommand(RemoteCommands.mountHome()) },
                    enabled = canControl && connected && mount.canHome,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteActionButton(
                    text = "读取坐标",
                    onClick = { controller.sendCommand(RemoteCommands.readMountCoordinates()) },
                    enabled = canControl && connected,
                    modifier = Modifier.weight(1f)
                )
                RemoteActionButton(
                    text = "读取台址",
                    onClick = { controller.sendCommand(RemoteCommands.readMountSite()) },
                    enabled = canControl && connected,
                    modifier = Modifier.weight(1f)
                )
                RemoteActionButton(
                    text = "同步时间",
                    onClick = { controller.sendCommand(RemoteCommands.syncMountTime()) },
                    enabled = canControl && connected,
                    modifier = Modifier.weight(1f)
                )
            }
            mount.precisionGotoMessage?.let { message ->
                RemoteItemLine(
                    "精度 GOTO",
                    (mount.precisionGotoPhase ?: "") + " · " + message,
                    RemoteColors.Accent
                )
            }
        }

        RemoteCard(title = "跟踪与速率") {
            RemoteToggleRow(
                label = "赤道仪跟踪",
                checked = mount.trackingEnabled == true,
                enabled = canControl && connected,
                onCheckedChange = { controller.sendCommand(RemoteCommands.setMountTracking(it)) }
            )
            Text("跟踪速率", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf("SIDEREAL" to "恒星时", "SOLAR" to "太阳", "LUNAR" to "月球").forEach { (rate, label) ->
                    RemoteActionButton(
                        text = label,
                        onClick = { controller.sendCommand(RemoteCommands.setMountTrackingRate(rate)) },
                        enabled = canControl && connected,
                        modifier = Modifier.weight(1f),
                        accent = if (mount.trackingRate == rate) RemoteColors.Accent else null
                    )
                }
            }
            RemoteItemLine("当前摆速", mount.slewRate)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteActionButton(
                    text = "降低摆速",
                    onClick = {
                        val index = SLEW_RATES.indexOf(mount.slewRate).coerceAtLeast(0)
                        val next = SLEW_RATES[(index - 1).coerceAtLeast(0)]
                        controller.sendCommand(RemoteCommands.setMountSlewRate(next))
                    },
                    enabled = canControl && connected,
                    modifier = Modifier.weight(1f)
                )
                RemoteActionButton(
                    text = "提高摆速",
                    onClick = {
                        val index = SLEW_RATES.indexOf(mount.slewRate).let { if (it < 0) 0 else it }
                        val next = SLEW_RATES[(index + 1).coerceAtMost(SLEW_RATES.lastIndex)]
                        controller.sendCommand(RemoteCommands.setMountSlewRate(next))
                    },
                    enabled = canControl && connected,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        RemoteCard(title = "手动移动", subtitle = "按住移动，松手停止") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RemoteHoldButton(
                    label = "北 N",
                    enabled = canControl && connected,
                    onStart = { controller.startManualMove("NORTH") },
                    onStop = controller::stopManualMove
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RemoteHoldButton(
                        label = "西 W",
                        enabled = canControl && connected,
                        onStart = { controller.startManualMove("WEST") },
                        onStop = controller::stopManualMove
                    )
                    RemoteActionButton(
                        text = "停止",
                        onClick = controller::stopManualMove,
                        enabled = canControl && connected,
                        modifier = Modifier.width(72.dp),
                        accent = RemoteColors.Danger
                    )
                    RemoteHoldButton(
                        label = "东 E",
                        enabled = canControl && connected,
                        onStart = { controller.startManualMove("EAST") },
                        onStop = controller::stopManualMove
                    )
                }
                RemoteHoldButton(
                    label = "南 S",
                    enabled = canControl && connected,
                    onStart = { controller.startManualMove("SOUTH") },
                    onStop = controller::stopManualMove
                )
            }
        }

        RemoteCard(title = "GOTO 指向") {
            RemoteNumberField(
                label = "目标名称",
                value = gotoName,
                onValueChange = { gotoName = it },
                enabled = canControl && connected,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteNumberField(
                    label = "赤经 RA（小时）",
                    value = gotoRa,
                    onValueChange = { gotoRa = it },
                    enabled = canControl && connected,
                    modifier = Modifier.weight(1f)
                )
                RemoteNumberField(
                    label = "赤纬 Dec（度）",
                    value = gotoDec,
                    onValueChange = { gotoDec = it },
                    enabled = canControl && connected,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteActionButton(
                    text = "J2000",
                    onClick = { gotoJnow = false },
                    enabled = canControl && connected,
                    modifier = Modifier.weight(1f),
                    accent = if (!gotoJnow) RemoteColors.Accent else null
                )
                RemoteActionButton(
                    text = "JNOW",
                    onClick = { gotoJnow = true },
                    enabled = canControl && connected,
                    modifier = Modifier.weight(1f),
                    accent = if (gotoJnow) RemoteColors.Accent else null
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Checkbox(
                    checked = gotoConfirmed,
                    onCheckedChange = { gotoConfirmed = it },
                    enabled = canControl && connected
                )
                Text(
                    "确认发送后 Host 将驱动赤道仪转动",
                    color = RemoteColors.Warn,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            RemoteActionButton(
                text = "发送 GOTO",
                onClick = {
                    if (gotoReady) {
                        controller.sendCommand(
                            RemoteCommands.mountGoto(
                                name = gotoName.trim(),
                                raHours = requireNotNull(raValue),
                                decDegrees = requireNotNull(decValue),
                                frame = if (gotoJnow) "JNOW" else "J2000"
                            )
                        )
                        gotoConfirmed = false
                    }
                },
                enabled = gotoReady,
                modifier = Modifier.fillMaxWidth(),
                accent = RemoteColors.Warn
            )
            RemoteNumberField(
                label = "精度 GOTO 容差（角分）",
                value = toleranceText,
                onValueChange = { toleranceText = it },
                enabled = canControl && connected,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteActionButton(
                    text = "精度 GOTO",
                    onClick = {
                        if (gotoReady && toleranceValue != null) {
                            controller.sendCommand(
                                RemoteCommands.startPrecisionGoto(
                                    name = gotoName.trim(),
                                    raHours = requireNotNull(raValue),
                                    decDegrees = requireNotNull(decValue),
                                    frame = if (gotoJnow) "JNOW" else "J2000",
                                    toleranceArcmin = toleranceValue
                                )
                            )
                            gotoConfirmed = false
                        }
                    },
                    enabled = gotoReady && toleranceValue != null,
                    modifier = Modifier.weight(1f),
                    accent = RemoteColors.Accent
                )
                RemoteActionButton(
                    text = "SYNC 校正坐标",
                    onClick = {
                        if (gotoReady) {
                            controller.sendCommand(
                                RemoteCommands.mountSync(
                                    name = gotoName.trim(),
                                    raHours = requireNotNull(raValue),
                                    decDegrees = requireNotNull(decValue),
                                    frame = if (gotoJnow) "JNOW" else "J2000"
                                )
                            )
                            gotoConfirmed = false
                        }
                    },
                    enabled = gotoReady,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(2.dp))
            RemoteItemLine(
                "坐标读取",
                if (raValue == null || decValue == null) "请输入有效 RA（0～24）与 Dec（-90～90）" else "格式有效",
                RemoteColors.Faint
            )
        }
    }
}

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
