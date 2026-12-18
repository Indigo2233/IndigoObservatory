package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun RemoteOverviewPanel(
    state: RemoteUiState,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val activeController = state.role == RemoteWorkspaceRole.CONTROL && snapshot.control.isController
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.role != RemoteWorkspaceRole.CONTROL) {
            RemoteCard {
                Text(
                    "当前为只读观看端",
                    color = RemoteColors.Warn,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "观看端可以查看 Host 允许的状态与画面。设备调节和拍摄请使用控制二维码。",
                    color = RemoteColors.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        } else if (!activeController) {
            RemoteCard(
                title = if (snapshot.control.held) "控制席位正被占用" else "尚未取得 Host 控制权"
            ) {
                Text(
                    if (snapshot.control.held) {
                        "另一个控制端正在操作 Host。本端保持观看，不会自动接管。"
                    } else {
                        "当前连接拥有申请控制的资格。开始远程操作前，请显式申请控制权。"
                    },
                    color = RemoteColors.Warn,
                    style = MaterialTheme.typography.bodySmall
                )
                if (!snapshot.control.held) {
                    RemoteActionButton(
                        text = if (state.controlBusy) "正在申请…" else "申请控制",
                        onClick = { controller.claimControl(takeover = false) },
                        enabled = !state.controlBusy,
                        accent = RemoteColors.Accent,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(
                        "申请不会打断当前控制端。接管会使旧控制端立即失效，并停止其手动运动。",
                        color = RemoteColors.Muted,
                        style = MaterialTheme.typography.bodySmall
                    )
                    RemoteActionButton(
                        text = if (state.controlBusy) "正在提交…" else "申请控制",
                        onClick = { controller.claimControl(takeover = false) },
                        enabled = !state.controlBusy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    RemoteActionButton(
                        text = "接管控制",
                        onClick = { controller.claimControl(takeover = true) },
                        enabled = !state.controlBusy,
                        accent = RemoteColors.Warn,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (!state.controlBusy) {
                    RemoteActionButton(
                        text = "刷新控制状态",
                        onClick = controller::refreshNow,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            RemoteCard(title = "当前为活动控制端") {
                Text(
                    "控制权仅在显式心跳有效时保留。释放控制、租约到期或另一控制端接管后，旧凭据立即失效。",
                    color = RemoteColors.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
                RemoteActionButton(
                    text = "释放控制权",
                    onClick = controller::releaseControl,
                    enabled = !state.controlBusy,
                    accent = RemoteColors.Warn,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        RemoteCard(title = "主机状态") {
            RemoteItemLine(
                "连接状态",
                snapshot.host.phase ?: if (state.connected) "在线" else "连接中",
                if (state.connected) RemoteColors.Good else RemoteColors.Warn
            )
            RemoteItemLine("在线客户端", snapshot.host.clients.toString())
            RemoteItemLine(
                "网络",
                if (snapshot.host.useHotspot) {
                    "离线热点" + (snapshot.host.hotspotSsid?.let { " · $it" } ?: "")
                } else {
                    "局域网"
                }
            )
            if (snapshot.host.addresses.isNotEmpty()) {
                RemoteItemLine("Host 地址", snapshot.host.addresses.joinToString(" / "))
            }
            if (snapshot.host.virtualObservation) {
                RemoteItemLine("虚拟观测", "运行中", RemoteColors.Accent)
            }
            snapshot.statusMessage?.let { message ->
                RemoteItemLine("Host 提示", message, RemoteColors.Warn)
            }
            snapshot.host.message?.let { message ->
                RemoteItemLine("主机消息", message, RemoteColors.Warn)
            }
        }

        RemoteCard(title = "供电与性能", subtitle = "Host") {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteMetric(
                    "电池",
                    snapshot.power.batteryPercent?.let { "$it%" } ?: "--",
                    if ((snapshot.power.batteryPercent ?: 100) < 25) RemoteColors.Danger else RemoteColors.Text,
                    Modifier.weight(1f)
                )
                RemoteMetric(
                    "外部供电",
                    if (snapshot.power.externalPower) "已连接" else "未连接",
                    if (snapshot.power.externalPower) RemoteColors.Good else RemoteColors.Warn,
                    Modifier.weight(1f)
                )
                RemoteMetric(
                    "预览帧率",
                    formatFixed(snapshot.power.imageFps, 1) + " fps",
                    RemoteColors.Text,
                    Modifier.weight(1f)
                )
            }
            RemoteItemLine(
                "热状态",
                when (snapshot.power.thermalStatus) {
                    0 -> "正常"
                    1 -> "轻微"
                    2 -> "中等"
                    3 -> "严重"
                    4 -> "紧急"
                    5 -> "关机"
                    else -> "状态 ${snapshot.power.thermalStatus}"
                },
                when {
                    snapshot.power.thermalStatus >= 3 -> RemoteColors.Danger
                    snapshot.power.thermalStatus >= 2 -> RemoteColors.Warn
                    else -> RemoteColors.Good
                }
            )
        }

        RemoteCard(title = "拍摄设备", subtitle = snapshot.camera.name ?: "未连接") {
            RemoteItemLine(
                "主相机",
                snapshot.camera.name?.takeIf(String::isNotBlank)
                    ?: snapshot.camera.state
            )
            snapshot.camera.sensorName?.let { RemoteItemLine("传感器", it) }
            RemoteItemLine(
                "曝光 / 增益",
                "${formatExposureSeconds(snapshot.camera.exposureUs)} · ${formatFixed(snapshot.camera.gain, 1)}${snapshot.camera.gainUnit?.let { " $it" } ?: ""}"
            )
            if (snapshot.camera.imagingWidth > 0 && snapshot.camera.imagingHeight > 0) {
                RemoteItemLine(
                    "有效幅面",
                    "${snapshot.camera.imagingWidth} × ${snapshot.camera.imagingHeight} · Bin ${snapshot.camera.binning}"
                )
            }
            RemoteItemLine(
                "制冷",
                buildString {
                    append(if (snapshot.camera.coolerOn) "开启" else "关闭")
                    snapshot.camera.sensorTemperatureC?.let { append(" · 传感器 ") ; append(formatFixed(it, 1)); append("°C") }
                    if (snapshot.camera.coolerOn) {
                        append(" · 目标 ")
                        append(formatFixed(snapshot.camera.targetTemperatureC, 1))
                        append("°C")
                    }
                },
                if (snapshot.camera.coolerOn) RemoteColors.Good else RemoteColors.Muted
            )
            snapshot.capture.targetName?.let { RemoteItemLine("目标", it) }
        }

        RemoteCard(title = "赤道仪与导星") {
            RemoteItemLine(
                "赤道仪",
                snapshot.mount.state,
                if (snapshot.mount.connected) RemoteColors.Good else RemoteColors.Muted
            )
            RemoteItemLine(
                "坐标",
                if (snapshot.mount.raHours != null || snapshot.mount.decDegrees != null) {
                    "RA ${snapshot.mount.raText} · Dec ${snapshot.mount.decText}"
                } else {
                    "尚未读取"
                }
            )
            RemoteItemLine(
                "运动 / 跟踪",
                listOfNotNull(
                    snapshot.mount.motionLabel.takeIf(String::isNotBlank),
                    snapshot.mount.trackingEnabled?.let { if (it) "跟踪中" else "未跟踪" },
                    snapshot.mount.trackingRate?.takeIf(String::isNotBlank)
                ).joinToString(" · ").ifBlank { snapshot.mount.motion }
            )
            RemoteItemLine(
                "导星",
                buildString {
                    append(if (snapshot.guide.running) "运行中" else "未运行")
                    if (snapshot.guide.connected) {
                        if (activeController) {
                            append(" · RMS ").append(formatFixed(snapshot.guide.totalRmsPx, 2)).append(" px")
                            if (snapshot.guide.starCount > 0) append(" · ${snapshot.guide.starCount} 星")
                        } else {
                            append(" · 仅控制端可查看细节")
                        }
                    }
                },
                if (snapshot.guide.running) RemoteColors.Good else RemoteColors.Muted
            )
            RemoteItemLine("调焦座", if (snapshot.focuser.connected) "位置 ${snapshot.focuser.position}" else "未连接")
        }

        RemoteCard(title = "任务与解算") {
            RemoteItemLine(
                "序列",
                snapshot.sequence.title.takeIf(String::isNotBlank)?.let { "$it · ${snapshot.sequence.phase} · ${snapshot.sequence.progressText}" }
                    ?: "${snapshot.sequence.phase} · ${snapshot.sequence.progressText}"
            )
            RemoteItemLine(
                "实时叠加",
                "${snapshot.stack.phase} · 接收 ${snapshot.stack.received} · 接受 ${snapshot.stack.accepted} · 丢弃 ${snapshot.stack.dropped}"
            )
            if (activeController) {
                RemoteItemLine(
                    "极轴解算",
                    snapshot.polarSolve.status + (snapshot.polarSolve.message?.let { " · $it" } ?: ""),
                    if (snapshot.polarSolve.status == "READY") RemoteColors.Good else RemoteColors.Text
                )
                RemoteItemLine(
                    "盲解 / 解析",
                    snapshot.plateSolve.status + (snapshot.plateSolve.message?.let { " · $it" } ?: ""),
                    if (snapshot.plateSolve.status == "READY") RemoteColors.Good else RemoteColors.Text
                )
                RemoteItemLine(
                    "太阳线扫",
                    snapshot.solarScan.phase + (snapshot.solarScan.message?.let { " · $it" } ?: ""),
                    if (snapshot.solarScan.busy) RemoteColors.Warn else RemoteColors.Text
                )
                if (snapshot.solarScan.hasRuns) {
                    RemoteItemLine("太阳重建", "已有可用结果", RemoteColors.Good)
                }
            } else {
                Text(
                    "目标、任务诊断、解算结果与太阳线扫细节仅向当前控制端显示。",
                    color = RemoteColors.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        RemoteCard(title = "配件") {
            RemoteItemLine(
                "滤镜轮",
                if (snapshot.accessories.filterWheel.connected && activeController) {
                    val names = snapshot.accessories.filterWheel.slotNames
                    val current = names.getOrNull(snapshot.accessories.filterWheel.position)
                        ?: "槽位 ${snapshot.accessories.filterWheel.position}"
                    "已连接 · $current"
                } else if (snapshot.accessories.filterWheel.connected) "已连接"
                else "未连接"
            )
            RemoteItemLine(
                "平场罩 / 校准光源",
                if (snapshot.accessories.cover.connected && activeController) {
                    "${snapshot.accessories.cover.coverState} · 亮度 ${snapshot.accessories.cover.brightness}"
                } else if (snapshot.accessories.cover.connected) "已连接"
                else "未连接"
            )
            RemoteItemLine(
                "旋转器",
                if (snapshot.accessories.rotator.connected && activeController) {
                    "${formatFixed(snapshot.accessories.rotator.angleDegrees, 1)}°"
                } else if (snapshot.accessories.rotator.connected) "已连接"
                else "未连接"
            )
            RemoteItemLine(
                "电源盒",
                if (snapshot.accessories.powerBox.connected && activeController) {
                    buildString {
                        append("已连接")
                        snapshot.accessories.powerBox.inputVoltageV?.let { append(" · ${formatFixed(it, 1)} V") }
                        snapshot.accessories.powerBox.outputPowerW?.let { append(" · ${formatFixed(it, 1)} W") }
                        snapshot.accessories.powerBox.ambientTemperatureC?.let { append(" · ${formatFixed(it, 1)}°C") }
                    }
                } else if (snapshot.accessories.powerBox.connected) "已连接"
                else "未连接"
            )
        }
    }
}
