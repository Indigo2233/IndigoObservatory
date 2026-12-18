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
import kotlin.math.roundToInt

@Composable
fun RemoteCameraPanel(
    state: RemoteUiState,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val camera = snapshot.camera
    val canControl = state.canControl && camera.connected
    var exposureText by remember(camera.exposureUs) {
        mutableStateOf(formatInputNumber(camera.exposureSeconds, 4))
    }
    var gainText by remember(camera.gain) {
        mutableStateOf(formatInputNumber(camera.gain, 2))
    }
    var offsetText by remember(camera.offset) {
        mutableStateOf(camera.offset?.let { formatInputNumber(it, 1) } ?: "")
    }
    var targetTempText by remember(camera.targetTempTenths) {
        mutableStateOf(formatInputNumber(camera.targetTemperatureC, 1))
    }
    val exposureSeconds = exposureText.toDoubleOrNull()?.takeIf { it > 0.0 && it <= 86_400.0 }
    val gainValue = gainText.toDoubleOrNull()?.takeIf { it in -10_000.0..10_000.0 }
    val offsetValue = offsetText.toDoubleOrNull()?.takeIf { it in -100_000.0..100_000.0 }
    val targetTempTenths = targetTempText.toDoubleOrNull()
        ?.takeIf { it in -1_000.0..1_000.0 }
        ?.let { (it * 10.0).roundToInt() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RemoteDeviceConnectionsCard(state, snapshot, controller)
        if (!camera.connected) {
            RemoteCard {
                Text(
                    "主相机未连接",
                    color = RemoteColors.Warn,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "请先在 Host 的器材页连接主相机。连接后此处会自动显示可调参数。",
                    color = RemoteColors.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
                RemoteActionButton(
                    text = "扫描并连接主相机",
                    onClick = {
                        controller.sendCommand(RemoteCommands.mainCameraScan())
                    },
                    enabled = state.canControl,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        RemoteCard(title = "曝光与增益", subtitle = camera.name ?: camera.state) {
            if (camera.imagingWidth > 0 && camera.imagingHeight > 0) {
                RemoteItemLine(
                    "当前参数",
                    "${formatExposureSeconds(camera.exposureUs)} · 增益 ${formatFixed(camera.gain, 1)} · Bin ${camera.binning}"
                )
                RemoteItemLine(
                    "状态",
                    "${camera.state} · ${formatFixed(camera.fps, 1)} fps · ${camera.pixelFormat}"
                )
            }
            RemoteNumberField(
                label = "曝光时间（秒）",
                value = exposureText,
                onValueChange = { exposureText = it },
                enabled = canControl,
                suffix = "s",
                modifier = Modifier.fillMaxWidth()
            )
            RemoteActionButton(
                text = "设置曝光",
                onClick = {
                    exposureSeconds?.let {
                        controller.sendCommand(RemoteCommands.setExposure(it * 1_000_000.0))
                    }
                },
                enabled = canControl && exposureSeconds != null,
                modifier = Modifier.fillMaxWidth(),
                accent = RemoteColors.Accent
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(0.001, 0.01, 0.1, 0.5, 1.0, 5.0, 10.0, 30.0, 60.0, 300.0).forEach { seconds ->
                    val label = when {
                        seconds >= 1.0 -> "${seconds.toInt()} 秒"
                        seconds >= 0.1 -> "${formatFixed(seconds, 1)} 秒"
                        else -> "${formatFixed(seconds * 1000.0, 0)} 毫秒"
                    }
                    RemoteActionButton(
                        text = label,
                        onClick = {
                            exposureText = formatInputNumber(seconds, 4)
                            controller.sendCommand(RemoteCommands.setExposure(seconds * 1_000_000.0))
                        },
                        enabled = canControl,
                        modifier = Modifier.width(86.dp)
                    )
                }
            }
            RemoteDivider()
            RemoteNumberField(
                label = camera.gainLabel,
                value = gainText,
                onValueChange = { gainText = it },
                enabled = canControl,
                suffix = camera.gainUnit,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                val step = camera.gainCapability?.step?.takeIf { it > 0.0 } ?: 1.0
                RemoteActionButton(
                    text = "降低 ${formatFixed(step, 1)}",
                    onClick = {
                        val next = (camera.gain - step).coerceAtLeast(camera.gainCapability?.min ?: -10_000.0)
                        controller.sendCommand(RemoteCommands.setGain(next))
                    },
                    enabled = canControl && camera.gainCapability?.writable != false,
                    modifier = Modifier.weight(1f)
                )
                RemoteActionButton(
                    text = "应用增益",
                    onClick = { gainValue?.let { controller.sendCommand(RemoteCommands.setGain(it)) } },
                    enabled = canControl && gainValue != null && camera.gainCapability?.writable != false,
                    modifier = Modifier.weight(1f),
                    accent = RemoteColors.Accent
                )
                RemoteActionButton(
                    text = "提高 ${formatFixed(step, 1)}",
                    onClick = {
                        val next = (camera.gain + step).coerceAtMost(camera.gainCapability?.max ?: 10_000.0)
                        controller.sendCommand(RemoteCommands.setGain(next))
                    },
                    enabled = canControl && camera.gainCapability?.writable != false,
                    modifier = Modifier.weight(1f)
                )
            }
            if (camera.offset != null || camera.offsetMin != null || camera.offsetMax != null) {
                RemoteDivider()
                RemoteNumberField(
                    label = camera.offsetLabel.ifBlank { "Offset" },
                    value = offsetText,
                    onValueChange = { offsetText = it },
                    enabled = canControl,
                    modifier = Modifier.fillMaxWidth()
                )
                RemoteActionButton(
                    text = "设置 Offset",
                    onClick = { offsetValue?.let { controller.sendCommand(RemoteCommands.setOffset(it)) } },
                    enabled = canControl && offsetValue != null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (camera.supportedPixelFormats.isNotEmpty() || camera.supportedReadoutModes.isNotEmpty()) {
            RemoteCard(title = "传感器读出格式") {
                if (camera.supportedPixelFormats.isNotEmpty()) {
                    Text("像素格式", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        camera.supportedPixelFormats.forEach { format ->
                            RemoteActionButton(
                                text = format,
                                onClick = {
                                    controller.sendCommand(RemoteCommands.setPixelFormat(format))
                                },
                                enabled = canControl,
                                modifier = Modifier.width(112.dp),
                                accent = if (format == camera.pixelFormat) RemoteColors.Accent else null
                            )
                        }
                    }
                }
                if (camera.supportedReadoutModes.isNotEmpty()) {
                    Text("读出模式", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        camera.supportedReadoutModes.forEach { mode ->
                            RemoteActionButton(
                                text = mode,
                                onClick = {
                                    controller.sendCommand(RemoteCommands.setReadoutMode(mode))
                                },
                                enabled = canControl,
                                modifier = Modifier.width(104.dp),
                                accent = if (mode == camera.readoutMode) RemoteColors.Accent else null
                            )
                        }
                    }
                }
                Text("Binning", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 2, 3, 4).forEach { bin ->
                        RemoteActionButton(
                            text = "${bin}×${bin}",
                            onClick = {
                                controller.sendCommand(RemoteCommands.setBinning(bin))
                            },
                            enabled = canControl,
                            modifier = Modifier.width(78.dp),
                            accent = if (bin == camera.binning) RemoteColors.Accent else null
                        )
                    }
                }
            }
        }

        RemoteCard(title = "制冷与环境") {
            RemoteItemLine(
                "传感器温度",
                camera.sensorTemperatureC?.let { "${formatFixed(it, 1)} °C" } ?: "--"
            )
            RemoteItemLine(
                "制冷功率",
                if (camera.coolerOn) "${formatFixed(camera.coolingPowerPct, 0)}%" else "关闭"
            )
            RemoteToggleRow(
                label = "开启制冷",
                checked = camera.coolerOn,
                enabled = canControl && camera.coolingSupported,
                onCheckedChange = {
                    controller.sendCommand(RemoteCommands.setCooler(it))
                },
                subtitle = if (camera.coolingSupported) null else "当前相机不支持制冷"
            )
            if (camera.coolingSupported) {
                RemoteNumberField(
                    label = "目标温度",
                    value = targetTempText,
                    onValueChange = { targetTempText = it },
                    enabled = canControl,
                    suffix = "°C",
                    modifier = Modifier.fillMaxWidth()
                )
                RemoteActionButton(
                    text = "设置目标温度",
                    onClick = {
                        targetTempTenths?.let {
                            controller.sendCommand(RemoteCommands.setTargetTemperature(it))
                        }
                    },
                    enabled = canControl && targetTempTenths != null,
                    modifier = Modifier.fillMaxWidth(),
                    accent = RemoteColors.Accent
                )
                val minText = camera.targetTempMinTenths?.let { formatFixed(it / 10.0, 1) }
                val maxText = camera.targetTempMaxTenths?.let { formatFixed(it / 10.0, 1) }
                if (minText != null && maxText != null) {
                    Text(
                        "允许范围 $minText ～ $maxText °C",
                        color = RemoteColors.Faint,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }

        RemoteCard(title = "拍摄与预览") {
            RemoteToggleRow(
                label = "暂停实时预览",
                checked = camera.previewPaused,
                enabled = canControl,
                onCheckedChange = { controller.sendCommand(RemoteCommands.setPreviewPaused(it)) }
            )
            RemoteToggleRow(
                label = "自动拉伸",
                checked = camera.autoStretch,
                enabled = canControl,
                onCheckedChange = { controller.sendCommand(RemoteCommands.setAutoStretch(it)) }
            )
            RemoteToggleRow(
                label = "LP750 预览映射",
                checked = camera.lp750Enabled,
                enabled = canControl,
                onCheckedChange = { controller.sendCommand(RemoteCommands.setLp750(it)) }
            )
            RemoteToggleRow(
                label = "长曝光预览模式",
                checked = camera.longExposureEnabled,
                enabled = canControl,
                onCheckedChange = { controller.sendCommand(RemoteCommands.setLongExposure(it)) }
            )
            Text("单张保存格式", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("JPG", "FITS").forEach { format ->
                    RemoteActionButton(
                        text = format,
                        onClick = { controller.sendCommand(RemoteCommands.setCaptureFormat(format)) },
                        enabled = canControl,
                        modifier = Modifier.width(96.dp),
                        accent = if (camera.captureFormat.equals(format, ignoreCase = true)) RemoteColors.Accent else null
                    )
                }
            }
            RemoteActionButton(
                text = "拍摄单张",
                onClick = { controller.sendCommand(RemoteCommands.captureSnapshot()) },
                enabled = canControl,
                modifier = Modifier.fillMaxWidth(),
                accent = RemoteColors.Accent
            )
        }

        RemoteCard(title = "调焦座") {
            val focuser = snapshot.focuser
            RemoteItemLine(
                "状态",
                if (focuser.connected) {
                    "位置 ${focuser.position}" + (focuser.temperatureC?.let { " · ${formatFixed(it, 1)}°C" } ?: "")
                } else "未连接"
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteActionButton(
                    text = "−100 步",
                    onClick = { controller.sendCommand(RemoteCommands.moveFocuserRelative(-100)) },
                    enabled = canControl && focuser.connected,
                    modifier = Modifier.weight(1f)
                )
                RemoteActionButton(
                    text = "停止调焦",
                    onClick = { controller.sendCommand(RemoteCommands.stopFocuser()) },
                    enabled = canControl && focuser.connected,
                    modifier = Modifier.weight(1f),
                    accent = RemoteColors.Warn
                )
                RemoteActionButton(
                    text = "+100 步",
                    onClick = { controller.sendCommand(RemoteCommands.moveFocuserRelative(100)) },
                    enabled = canControl && focuser.connected,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        RemoteCameraExtrasCard(state, snapshot, controller)
    }
}
