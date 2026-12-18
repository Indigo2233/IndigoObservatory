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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun RemoteDeviceConnectionsCard(
    state: RemoteUiState,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val canControl = state.canControl
    val devices = snapshot.devices
    val camera = snapshot.camera
    val guide = snapshot.guide
    val accessories = snapshot.accessories
    RemoteCard(title = "设备发现与连接", subtitle = "Host 执行扫描") {
        Text("主相机", color = RemoteColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "扫描主相机",
                onClick = { controller.sendCommand(RemoteCommands.mainCameraScan()) },
                enabled = canControl,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Accent
            )
            if (camera.connected) {
                RemoteActionButton(
                    text = "断开主相机",
                    onClick = { controller.sendCommand(RemoteCommands.mainCameraDisconnect()) },
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (devices.mainCameras.isEmpty()) {
            Text(
                if (camera.connected) "已连接 ${camera.name ?: "主相机"}；扫描可列出其他设备。" else "未发现主相机，请在 Host 侧确认 USB 连接后扫描。",
                color = RemoteColors.Faint,
                style = MaterialTheme.typography.labelSmall
            )
        }
        devices.mainCameras.forEach { device ->
            val current = camera.connected && camera.serialNumber == device.serialNumber
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(device.name.ifBlank { "未命名相机" }, color = RemoteColors.Text, style = MaterialTheme.typography.bodySmall)
                    Text(
                        listOf(device.brand, device.serialNumber).filter(String::isNotBlank).joinToString(" · "),
                        color = RemoteColors.Muted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                if (current) {
                    RemoteStatusChip("当前", RemoteColors.Good)
                } else {
                    RemoteActionButton(
                        text = if (camera.connected) "切换" else "连接",
                        onClick = {
                            val serial = device.serialNumber
                            if (serial.isNotBlank()) {
                                controller.sendCommand(
                                    if (camera.connected) RemoteCommands.switchMainCamera(serial)
                                    else RemoteCommands.connectMainCamera(serial)
                                )
                            }
                        },
                        enabled = canControl && device.serialNumber.isNotBlank(),
                        modifier = Modifier.width(84.dp)
                    )
                }
            }
        }

        RemoteDivider()
        Text("导星相机", color = RemoteColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "扫描导星相机",
                onClick = { controller.sendCommand(RemoteCommands.guideCameraScan()) },
                enabled = canControl,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Accent
            )
            if (guide.connected) {
                RemoteActionButton(
                    text = "断开导星相机",
                    onClick = { controller.sendCommand(RemoteCommands.guideCameraDisconnect()) },
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (devices.guideCameras.isEmpty() && !guide.connected) {
            Text("未发现导星相机。", color = RemoteColors.Faint, style = MaterialTheme.typography.labelSmall)
        }
        devices.guideCameras.forEach { device ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(device.name.ifBlank { "未命名导星相机" }, color = RemoteColors.Text, style = MaterialTheme.typography.bodySmall)
                    Text(
                        listOf(device.brand, device.serialNumber).filter(String::isNotBlank).joinToString(" · "),
                        color = RemoteColors.Muted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                RemoteActionButton(
                    text = "连接",
                    onClick = { controller.sendCommand(RemoteCommands.connectGuideCamera(device.serialNumber)) },
                    enabled = canControl && device.serialNumber.isNotBlank() && !guide.connected,
                    modifier = Modifier.width(84.dp)
                )
            }
        }

        RemoteDivider()
        Text("配件", color = RemoteColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        RemoteActionButton(
            text = "扫描配件",
            onClick = { controller.sendCommand(RemoteCommands.accessoryScan()) },
            enabled = canControl,
            modifier = Modifier.fillMaxWidth(),
            accent = RemoteColors.Accent
        )
        val connectedAccessories = buildList {
            if (snapshot.focuser.connected) add("FOCUSER" to "调焦器")
            if (accessories.filterWheel.connected) add("FILTER" to "滤镜轮")
            if (accessories.cover.connected) add("COVER" to "平场罩")
            if (accessories.rotator.connected) add("ROTATOR" to "旋转器")
            if (accessories.powerBox.connected) add("POWER" to "电源盒")
        }
        if (connectedAccessories.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                connectedAccessories.forEach { (destination, label) ->
                    RemoteActionButton(
                        text = "断开$label",
                        onClick = { controller.sendCommand(RemoteCommands.disconnectAccessory(destination)) },
                        enabled = canControl,
                        modifier = Modifier.width(112.dp)
                    )
                }
            }
        }
        if (devices.accessories.isEmpty()) {
            Text("未发现配件；可点击扫描配件刷新。", color = RemoteColors.Faint, style = MaterialTheme.typography.labelSmall)
        }
        devices.accessories.forEach { device ->
            val destinations = accessoryConnectDestinations(device)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(device.name.ifBlank { "未命名配件" }, color = RemoteColors.Text, style = MaterialTheme.typography.bodySmall)
                Text(
                    listOf(device.type, device.serialRoles.joinToString("/"), "USB ${device.usbDeviceId}")
                        .filter(String::isNotBlank).joinToString(" · "),
                    color = RemoteColors.Muted,
                    style = MaterialTheme.typography.labelSmall
                )
                if (destinations.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        destinations.forEach { (destination, label) ->
                            RemoteActionButton(
                                text = "连接$label",
                                onClick = {
                                    controller.sendCommand(
                                        RemoteCommands.connectAccessory(
                                            destination = destination,
                                            usbDeviceId = device.usbDeviceId,
                                            name = device.name
                                        )
                                    )
                                },
                                enabled = canControl,
                                modifier = Modifier.width(112.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun accessoryConnectDestinations(device: RemoteAccessoryDeviceInfo): List<Pair<String, String>> {
    return when (device.type.uppercase()) {
        "FILTER_WHEEL" -> listOf("FILTER" to "滤镜轮")
        "FOCUSER", "EFUCOSER_FOCUSER" -> listOf("FOCUSER" to "调焦器")
        "SERIAL_DEVICE" -> device.serialRoles.mapNotNull { role ->
            when (role.uppercase()) {
                "FOCUSER", "GEMINI_EAF" -> "FOCUSER" to "调焦器"
                "COVER", "GEMINI_FLAT" -> "COVER" to "平场罩"
                "GEMINI_POWER" -> "POWER" to "电源盒"
                "ROTATOR", "WANDERER_ROTATOR" -> "ROTATOR" to "旋转器"
                else -> null
            }
        }.distinct()
        else -> emptyList()
    }
}

@Composable
internal fun RemoteCameraExtrasCard(
    state: RemoteUiState,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val canControl = state.canControl
    val camera = snapshot.camera
    RemoteCard(title = "扩展相机控制") {
        Text("自动曝光", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("OFF" to "关闭", "CONTINUOUS" to "连续", "SINGLE_SHOT" to "单次").forEach { (mode, label) ->
                RemoteActionButton(
                    text = label,
                    onClick = { controller.sendCommand(RemoteCommands.setAutoExposureMode(mode)) },
                    enabled = canControl && camera.connected,
                    modifier = Modifier.width(88.dp),
                    accent = if (camera.autoExposureMode.equals(mode, ignoreCase = true)) RemoteColors.Accent else null
                )
            }
        }
        Text("自动白平衡", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("OFF" to "关闭", "ONCE" to "单次", "CONTINUOUS" to "连续").forEach { (mode, label) ->
                RemoteActionButton(
                    text = label,
                    onClick = { controller.sendCommand(RemoteCommands.setAwbMode(mode)) },
                    enabled = canControl && camera.connected,
                    modifier = Modifier.weight(1f),
                    accent = if (camera.awbMode.equals(mode, ignoreCase = true)) RemoteColors.Accent else null
                )
            }
        }
        Text("原始 CFA 解释", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("AUTO", "MONO", "RGGB", "BGGR", "GRBG", "GBRG").forEach { mode ->
                RemoteActionButton(
                    text = mode,
                    onClick = { controller.sendCommand(RemoteCommands.setCameraCfa(mode)) },
                    enabled = canControl && camera.connected,
                    modifier = Modifier.width(82.dp),
                    accent = if (camera.cfa.equals(mode, ignoreCase = true)) RemoteColors.Accent else null
                )
            }
        }
        Text("录像容器格式", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("SER", "PSER", "MP4", "FITS").forEach { format ->
                RemoteActionButton(
                    text = format,
                    onClick = { controller.sendCommand(RemoteCommands.setRecordFormat(format)) },
                    enabled = canControl && camera.connected,
                    modifier = Modifier.width(82.dp),
                    accent = if (snapshot.recording.format.equals(format, ignoreCase = true)) RemoteColors.Accent else null
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "启动模拟相机",
                onClick = { controller.sendCommand(RemoteCommands.startSimulatedCamera()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "停止模拟相机",
                onClick = { controller.sendCommand(RemoteCommands.stopSimulatedCamera()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
