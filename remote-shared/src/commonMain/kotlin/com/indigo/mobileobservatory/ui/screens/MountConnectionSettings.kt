package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton
import com.indigo.mobileobservatory.ui.components.ObservatoryTonalButton

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.model.MountEndpointEdit
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMountSetupUi
import org.jetbrains.compose.resources.stringResource

/** Only submit changed fields. A partial acknowledgement must not erase the remaining draft. */
internal fun MountEndpointEdit.pendingChanges(setup: ObservatoryMountSetupUi?): MountEndpointEdit? {
    if (setup == null || setup.transport != transport) return null
    val synScan = transport == "SYNSCAN_WIFI"
    return copy(
        host = host?.takeUnless { it == if (synScan) setup.synScanHost else setup.host },
        port = port?.takeUnless { it == if (synScan) setup.synScanPort else setup.port },
        baudRate = baudRate?.takeUnless { it == setup.baudRate }
    ).takeIf { it.host != null || it.port != null || it.baudRate != null }
}

@Composable
internal fun MountConnectionSettings(
    setup: ObservatoryMountSetupUi,
    actions: ObservatoryMountActions,
    enabled: Boolean,
    draft: MountEndpointEdit?,
    onEdit: (MountEndpointEdit) -> Unit,
    onDiscard: () -> Unit
) {
    val endpoint = draft ?: MountEndpointEdit(setup.transport)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("TCP" to "TCP", "USB_SERIAL" to "USB", "BLUETOOTH" to stringResource(Res.string.bluetooth),
            "SYNSCAN_WIFI" to "SynScan Wi‑Fi").forEach { (type, label) ->
            FilterChip(selected = setup.transport == type, label = { Text(label) },
                onClick = { actions.setMountTransport(type) }, enabled = enabled && draft == null, shape = MaterialTheme.shapes.small)
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("AUTO" to stringResource(Res.string.protocol_auto), "LX200_ONSTEP" to "LX200 / OnStep",
            "IOPTRON" to "iOptron", "SKYWATCHER" to "Sky-Watcher").forEach { (type, label) ->
            FilterChip(selected = setup.protocol == type, label = { Text(label) },
                onClick = { actions.setMountProtocol(type) }, enabled = enabled, shape = MaterialTheme.shapes.small)
        }
    }
    when (setup.transport) {
        "TCP", "SYNSCAN_WIFI" -> {
            val synScan = setup.transport == "SYNSCAN_WIFI"
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = endpoint.host ?: if (synScan) setup.synScanHost else setup.host,
                    onValueChange = { onEdit(endpoint.copy(host = it.take(255))) },
                    label = { Text(stringResource(if (synScan) Res.string.synscan_app_address else Res.string.mount_address)) },
                    singleLine = true, enabled = enabled, modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = endpoint.port ?: if (synScan) setup.synScanPort else setup.port,
                    onValueChange = { onEdit(endpoint.copy(port = it.filter(Char::isDigit).take(5))) },
                    label = { Text(stringResource(if (synScan) Res.string.udp_port else Res.string.port)) },
                    singleLine = true, enabled = enabled, modifier = Modifier.width(if (synScan) 110.dp else 100.dp)
                )
            }
            Text(stringResource(if (synScan) Res.string.synscan_connection_hint else Res.string.ioptron_tcp_connection_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            if (synScan) Row(Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = setup.skyWatcherMode == "EQUATORIAL", enabled = enabled,
                    onClick = { actions.setSkyWatcherMode("EQUATORIAL") },
                    label = { Text(stringResource(Res.string.synscan_mode_equatorial)) }, shape = MaterialTheme.shapes.small)
                FilterChip(selected = setup.skyWatcherMode == "ALTAZ", enabled = enabled,
                    onClick = { actions.setSkyWatcherMode("ALTAZ") },
                    label = { Text(stringResource(Res.string.synscan_mode_altaz)) }, shape = MaterialTheme.shapes.small)
            }
        }
        "USB_SERIAL" -> {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ObservatoryTonalButton(onClick = actions::scanMount, enabled = enabled && setup.canScan) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Text(stringResource(Res.string.scan))
                }
                OutlinedTextField(
                    value = endpoint.baudRate ?: setup.baudRate,
                    onValueChange = { onEdit(endpoint.copy(baudRate = it.filter(Char::isDigit).take(7))) },
                    label = { Text(stringResource(Res.string.baud_rate)) },
                    singleLine = true, enabled = enabled, modifier = Modifier.width(140.dp)
                )
            }
            if (setup.usbDevices.isEmpty()) Text(stringResource(Res.string.no_usb_serial_devices),
                color = MaterialTheme.colorScheme.outline)
            setup.usbDevices.forEach { device ->
                FilterChip(selected = setup.usbDeviceId == device.deviceId, enabled = enabled,
                    onClick = { actions.setMountUsbDevice(device.deviceId) }, label = { Text(device.label) }, shape = MaterialTheme.shapes.small)
            }
        }
        "BLUETOOTH" -> {
            ObservatoryTonalButton(onClick = actions::scanMountBluetooth, enabled = enabled && setup.canScan) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Text(stringResource(Res.string.paired_devices))
            }
            if (setup.bluetoothPermissionDenied) {
                Text(stringResource(if (setup.bluetoothNeedsSettings) Res.string.nearby_devices_permission_denied_forever
                    else Res.string.nearby_devices_permission_required), color = MaterialTheme.colorScheme.error)
                if (setup.bluetoothNeedsSettings) ObservatorySecondaryButton(onClick = actions::openMountPermissionSettings) {
                    Text(stringResource(Res.string.open_app_settings))
                }
            }
            if (setup.bluetoothDevices.isEmpty()) Text(stringResource(Res.string.pair_mount_in_settings),
                color = MaterialTheme.colorScheme.outline)
            setup.bluetoothDevices.forEach { device ->
                FilterChip(selected = setup.bluetoothAddress == device.address, enabled = enabled,
                    onClick = { actions.setMountBluetoothDevice(device.address) }, label = { Text(device.label) }, shape = MaterialTheme.shapes.small)
            }
        }
    }
    if (draft != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ObservatoryTonalButton(onClick = { actions.editMountEndpoint(draft) }, enabled = enabled &&
                draft.host?.isBlank() != true && (draft.port == null || (draft.port.toIntOrNull() ?: 0) in 1..65535) &&
                (draft.baudRate == null || (draft.baudRate.toIntOrNull() ?: 0) > 0)) {
                Text(stringResource(Res.string.observatory_apply))
            }
            TextButton(onClick = onDiscard, enabled = enabled) { Text(stringResource(Res.string.cancel)) }
        }
    }
}
