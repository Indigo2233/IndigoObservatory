package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun RemoteAccessoriesPanel(
    state: RemoteUiState,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val canControl = state.canControl
    val accessories = snapshot.accessories
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!canControl) {
            RemoteCard(title = "配件状态") {
                Text(
                    if (state.role == RemoteWorkspaceRole.CONTROL) {
                        "当前尚未取得 Host 控制权，详细配件参数在取得控制后显示。"
                    } else {
                        "当前为只读观看端，详细配件参数仅向活动控制端显示。"
                    },
                    color = RemoteColors.Warn,
                    style = MaterialTheme.typography.bodySmall
                )
                RemoteItemLine(
                    "滤镜轮",
                    if (accessories.filterWheel.connected) "已连接" else "未连接"
                )
                RemoteItemLine(
                    "平场罩 / 校准光源",
                    if (accessories.cover.connected) "已连接" else "未连接"
                )
                RemoteItemLine(
                    "旋转器",
                    if (accessories.rotator.connected) "已连接" else "未连接"
                )
                RemoteItemLine(
                    "电源盒",
                    if (accessories.powerBox.connected) "已连接" else "未连接"
                )
            }
        } else {
            FilterWheelCard(canControl, accessories.filterWheel, controller)
            CoverCard(canControl, accessories.cover, controller)
            RotatorCard(canControl, accessories.rotator, controller)
            PowerBoxCard(canControl, accessories.powerBox, controller)
        }
    }
}

@Composable
private fun FilterWheelCard(
    canControl: Boolean,
    filterWheel: RemoteFilterWheelInfo,
    controller: RemoteWorkspaceController
) {
    RemoteCard(title = "滤镜轮", subtitle = filterWheel.name) {
        if (!filterWheel.connected) {
            Text("滤镜轮未连接。可在 Host 的器材页扫描并连接。", color = RemoteColors.Muted, style = MaterialTheme.typography.bodySmall)
            return@RemoteCard
        }
        RemoteItemLine(
            "当前槽位",
            filterWheel.slotNames.getOrNull(filterWheel.position)?.let { "$it（${filterWheel.position + 1}）" }
                ?: "槽位 ${filterWheel.position + 1}",
            RemoteColors.Accent
        )
        if (filterWheel.moving) {
            Text("滤镜轮正在转动…", color = RemoteColors.Warn, style = MaterialTheme.typography.labelSmall)
        }
        val count = maxOf(filterWheel.slotCount, filterWheel.slotNames.size)
        if (count > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                (0 until count).forEach { index ->
                    RemoteActionButton(
                        text = filterWheel.slotNames.getOrNull(index)?.takeIf(String::isNotBlank) ?: "${index + 1}",
                        onClick = {
                            controller.sendCommand(RemoteCommands.setFilterWheelPosition(index))
                        },
                        enabled = canControl && !filterWheel.moving,
                        modifier = Modifier.width(84.dp),
                        accent = if (index == filterWheel.position) RemoteColors.Accent else null
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "双向转动：${if (filterWheel.bidirectional) "开" else "关"}",
                onClick = {
                    controller.sendCommand(
                        RemoteCommands.setFilterWheelBidirectional(!filterWheel.bidirectional)
                    )
                },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "复位滤镜轮",
                onClick = { controller.sendCommand(RemoteCommands.filterWheelReset()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            "槽位名称和数量配置请在 Host 端完成；远程端支持常用换位与方向切换。",
            color = RemoteColors.Faint,
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun CoverCard(
    canControl: Boolean,
    cover: RemoteCoverInfo,
    controller: RemoteWorkspaceController
) {
    var brightnessText by remember(cover.brightness) { mutableStateOf(cover.brightness.toString()) }
    val brightness = brightnessText.toIntOrNull()?.takeIf { it in 0..100_000 }
    RemoteCard(title = "平场罩与校准光源", subtitle = cover.deviceInfo) {
        if (!cover.connected) {
            Text("平场罩或校准光源未连接。", color = RemoteColors.Muted, style = MaterialTheme.typography.bodySmall)
            return@RemoteCard
        }
        RemoteItemLine("罩状态", cover.coverState)
        RemoteItemLine("校准光源", cover.calibratorState)
        RemoteItemLine("亮度", "${cover.brightness}" + if (cover.maxBrightness > 0) " / ${cover.maxBrightness}" else "")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "打开",
                onClick = { controller.sendCommand(RemoteCommands.openCover()) },
                enabled = canControl,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Accent
            )
            RemoteActionButton(
                text = "关闭",
                onClick = { controller.sendCommand(RemoteCommands.closeCover()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "停止",
                onClick = { controller.sendCommand(RemoteCommands.haltCover()) },
                enabled = canControl,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Warn
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteNumberField(
                label = "校准亮度",
                value = brightnessText,
                onValueChange = { brightnessText = it },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "设置亮度",
                onClick = {
                    brightness?.let { controller.sendCommand(RemoteCommands.setCalibratorBrightness(it)) }
                },
                enabled = canControl && brightness != null,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "关灯",
                onClick = { controller.sendCommand(RemoteCommands.calibratorOff()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun RotatorCard(
    canControl: Boolean,
    rotator: RemoteRotatorInfo,
    controller: RemoteWorkspaceController
) {
    var angleText by remember(rotator.angleDegrees) {
        mutableStateOf(formatInputNumber(rotator.angleDegrees, 2))
    }
    val targetAngle = angleText.toDoubleOrNull()?.takeIf { it in -360.0..360.0 }
    RemoteCard(title = "旋转器", subtitle = rotator.deviceInfo) {
        if (!rotator.connected) {
            Text("旋转器未连接。", color = RemoteColors.Muted, style = MaterialTheme.typography.bodySmall)
            return@RemoteCard
        }
        RemoteItemLine(
            "当前角度",
            "${formatFixed(rotator.angleDegrees, 2)}°" + if (rotator.moving) " · 转动中" else "",
            if (rotator.moving) RemoteColors.Warn else RemoteColors.Text
        )
        RemoteToggleRow(
            label = "反向旋转",
            checked = rotator.reversed,
            enabled = canControl,
            onCheckedChange = { controller.sendCommand(RemoteCommands.setRotatorReversed(it)) }
        )
        if (rotator.supportsHold) {
            RemoteToggleRow(
                label = "保持通电",
                checked = rotator.hold,
                enabled = canControl,
                onCheckedChange = { controller.sendCommand(RemoteCommands.setRotatorHold(it)) }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteNumberField(
                label = "目标角度（度）",
                value = angleText,
                onValueChange = { angleText = it },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "转到角度",
                onClick = {
                    targetAngle?.let { controller.sendCommand(RemoteCommands.moveRotatorTo(it)) }
                },
                enabled = canControl && targetAngle != null,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Accent
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "−15°",
                onClick = { controller.sendCommand(RemoteCommands.moveRotatorRelative(-15.0)) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "+15°",
                onClick = { controller.sendCommand(RemoteCommands.moveRotatorRelative(15.0)) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "停止",
                onClick = { controller.sendCommand(RemoteCommands.haltRotator()) },
                enabled = canControl,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Warn
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "回零位",
                onClick = { controller.sendCommand(RemoteCommands.homeRotator()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "设为零点",
                onClick = { controller.sendCommand(RemoteCommands.zeroRotator()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun PowerBoxCard(
    canControl: Boolean,
    powerBox: RemotePowerBoxInfo,
    controller: RemoteWorkspaceController
) {
    RemoteCard(title = "电源盒") {
        if (!powerBox.connected) {
            Text("电源盒未连接。", color = RemoteColors.Muted, style = MaterialTheme.typography.bodySmall)
            return@RemoteCard
        }
        if (powerBox.inputVoltageV != null || powerBox.outputPowerW != null || powerBox.ambientTemperatureC != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteMetric("输入电压", powerBox.inputVoltageV?.let { "${formatFixed(it, 1)} V" } ?: "--", modifier = Modifier.weight(1f))
                RemoteMetric("输出功率", powerBox.outputPowerW?.let { "${formatFixed(it, 1)} W" } ?: "--", modifier = Modifier.weight(1f))
                RemoteMetric("环境温度", powerBox.ambientTemperatureC?.let { "${formatFixed(it, 1)}°C" } ?: "--", modifier = Modifier.weight(1f))
            }
        }
        if (powerBox.dcOutputs.isNotEmpty()) {
            Text("DC 输出", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
            powerBox.dcOutputs.forEachIndexed { index, enabled ->
                RemoteToggleRow(
                    label = "DC 输出 ${index + 1}",
                    checked = enabled,
                    enabled = canControl,
                    onCheckedChange = {
                        controller.sendCommand(RemoteCommands.setPowerBoxDcOutput(index, it))
                    }
                )
            }
        }
        if (powerBox.usbMasterSupported || powerBox.usbMasterEnabled != null) {
            RemoteToggleRow(
                label = "USB 总输出",
                checked = powerBox.usbMasterEnabled ?: false,
                enabled = canControl,
                onCheckedChange = { controller.sendCommand(RemoteCommands.setPowerBoxUsbMaster(it)) }
            )
        }
        if (powerBox.usbOutputs.isNotEmpty()) {
            Text("USB 输出", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
            powerBox.usbOutputs.forEachIndexed { index, enabled ->
                RemoteToggleRow(
                    label = "USB 输出 ${index + 1}",
                    checked = enabled,
                    enabled = canControl,
                    onCheckedChange = {
                        controller.sendCommand(RemoteCommands.setPowerBoxUsbOutput(index, it))
                    }
                )
            }
        }
        if (powerBox.dewHeaters.isNotEmpty()) {
            Text("除露加热", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
            powerBox.dewHeaters.forEach { heater ->
                RemoteToggleRow(
                    label = "除露加热 ${heater.index + 1}",
                    checked = heater.enabled,
                    enabled = canControl && heater.supportsEnabledSwitch,
                    onCheckedChange = {
                        controller.sendCommand(RemoteCommands.setPowerBoxDewEnabled(heater.index, it))
                    },
                    subtitle = "模式 ${heater.mode ?: "--"} · 输出 ${formatFixed(heater.outputValue, 0)}"
                )
                if (heater.supportedModes.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        heater.supportedModes.forEach { mode ->
                            RemoteActionButton(
                                text = when (mode.uppercase()) {
                                    "AUTOMATIC" -> "自动"
                                    "MANUAL_PWM" -> "手动 PWM"
                                    "BINARY_SWITCH" -> "开关"
                                    else -> mode
                                },
                                onClick = {
                                    controller.sendCommand(
                                        RemoteCommands.setPowerBoxDewMode(heater.index, mode)
                                    )
                                },
                                enabled = canControl,
                                modifier = Modifier.width(98.dp),
                                accent = if (heater.mode.equals(mode, ignoreCase = true)) RemoteColors.Accent else null
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(0, 25, 50, 100).forEach { value ->
                        RemoteActionButton(
                            text = "$value%",
                            onClick = {
                                controller.sendCommand(
                                    RemoteCommands.setPowerBoxDewPower(heater.index, value)
                                )
                            },
                            enabled = canControl,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
        if (powerBox.dcOutputs.isEmpty() && powerBox.usbOutputs.isEmpty() && powerBox.dewHeaters.isEmpty() &&
            !powerBox.usbMasterSupported && powerBox.usbMasterEnabled == null
        ) {
            Text("当前电源盒未上报可控输出。", color = RemoteColors.Faint, style = MaterialTheme.typography.labelSmall)
        }
    }
}
