package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.model.MountEndpointEdit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Additional fields in the host's private mount snapshot, not inferred from its model name. */
data class RemoteMountDetails(
    val accessMode: String? = null,
    val synScanHost: String = "",
    val synScanPort: String = "",
    val skyWatcherMode: String = "",
    val usbDeviceId: Int? = null,
    val baudRate: String = "",
    val bluetoothAddress: String = "",
    val usbDevices: List<UsbDevice> = emptyList(),
    val bluetoothDevices: List<BluetoothDevice> = emptyList(),
    val detectedInfo: String = "",
    val manualDirection: String? = null,
    val goto: Boolean = false,
    val sync: Boolean = false,
    val manualMove: Boolean = false,
    val home: Boolean = false,
    val showMotionStop: Boolean? = null,
    val connectionMessage: String = "",
    val moveStatus: String = "",
    val readCoordinates: Boolean = false,
    val tracking: Boolean = false,
    val setHome: Boolean = false,
    val readSite: Boolean = false,
    val writeSite: Boolean = false,
    val readTime: Boolean = false,
    val writeTime: Boolean = false,
    val siteUsesLocalConfiguration: Boolean = false
) {
    data class UsbDevice(val deviceId: Int, val label: String)
    data class BluetoothDevice(val address: String, val label: String)
}

internal fun parseRemoteMountDetails(mount: JsonObject?): RemoteMountDetails {
    if (mount == null) return RemoteMountDetails()
    val caps = mount.obj("capabilities")
    return RemoteMountDetails(
        accessMode = mount.nonEmptyString("accessMode"),
        synScanHost = mount.str("synScanHost").orEmpty(),
        synScanPort = mount.str("synScanPort").orEmpty(),
        skyWatcherMode = mount.str("skyWatcherMode").orEmpty(),
        usbDeviceId = mount.integer("usbDeviceId"),
        baudRate = mount.str("baudRate").orEmpty(),
        bluetoothAddress = mount.str("bluetoothAddress").orEmpty(),
        usbDevices = mount.arr("usbDevices").objects().mapNotNull { item ->
            val id = item.integer("deviceId") ?: return@mapNotNull null
            RemoteMountDetails.UsbDevice(id, item.nonEmptyString("label") ?: id.toString())
        },
        bluetoothDevices = mount.arr("bluetoothDevices").objects().mapNotNull { item ->
            val address = item.nonEmptyString("address") ?: return@mapNotNull null
            RemoteMountDetails.BluetoothDevice(address, item.nonEmptyString("label") ?: address)
        },
        detectedInfo = mount.str("detectedInfo").orEmpty(),
        manualDirection = mount.nonEmptyString("manualDirection"),
        goto = caps?.bool("goto") == true,
        sync = caps?.bool("sync") == true,
        manualMove = caps?.bool("manualMove") == true,
        home = caps?.bool("home") == true,
        showMotionStop = mount.bool("showsGlobalStop"),
        connectionMessage = mount.str("connectionMessage").orEmpty(),
        moveStatus = mount.str("moveStatus").orEmpty(),
        readCoordinates = caps?.bool("readCoordinates") == true,
        tracking = caps?.bool("tracking") == true,
        setHome = caps?.bool("setHome") == true,
        readSite = caps?.bool("readSite") == true,
        writeSite = caps?.bool("writeSite") == true,
        readTime = caps?.bool("readTime") == true,
        writeTime = caps?.bool("writeTime") == true,
        siteUsesLocalConfiguration = caps?.bool("siteUsesLocalConfiguration") == true
    )
}

internal fun RemoteCommands.cancelMountConnection() = buildJsonObject { put("type", "mount.cancel") }
internal fun RemoteCommands.setMountHome() = buildJsonObject { put("type", "mount.setHome") }
internal fun RemoteCommands.scanMountUsb() = buildJsonObject { put("type", "mount.usb.scan") }
internal fun RemoteCommands.scanMountBluetooth() = buildJsonObject { put("type", "mount.bluetooth.scan") }

private fun mountSetting(type: String, key: String, value: String) = buildJsonObject {
    put("type", type)
    put(key, value)
}

internal fun RemoteCommands.setMountReadOnly(readOnly: Boolean) =
    mountSetting("mount.accessMode.set", "mode", if (readOnly) "READ_ONLY" else "READ_WRITE")
internal fun RemoteCommands.setMountTransport(transport: String) =
    mountSetting("mount.transport.set", "transport", transport)
internal fun RemoteCommands.setMountProtocol(protocol: String) =
    mountSetting("mount.protocol.set", "protocol", protocol)
internal fun RemoteCommands.setSkyWatcherMode(mode: String) =
    mountSetting("mount.skyWatcherMode.set", "mode", mode)
internal fun RemoteCommands.setMountBluetoothDevice(address: String) =
    mountSetting("mount.bluetoothAddress.set", "address", address)

internal fun RemoteCommands.setMountUsbDevice(deviceId: Int) = buildJsonObject {
    put("type", "mount.usbDevice.set")
    put("deviceId", deviceId)
}

internal fun RemoteCommands.setMountSite(latitudeDeg: Double, longitudeDeg: Double) = buildJsonObject {
    put("type", "mount.setSite")
    put("latitudeDeg", latitudeDeg)
    put("longitudeDeg", longitudeDeg)
}

internal fun RemoteCommands.editMountEndpoint(edit: MountEndpointEdit): List<JsonObject> = buildList {
    when (edit.transport) {
        "TCP" -> {
            edit.host?.let { add(mountSetting("mount.host.set", "host", it)) }
            edit.port?.let { add(mountSetting("mount.port.set", "port", it)) }
        }
        "SYNSCAN_WIFI" -> {
            edit.host?.let { add(mountSetting("mount.synScanHost.set", "host", it)) }
            edit.port?.let { add(mountSetting("mount.synScanPort.set", "port", it)) }
        }
        "USB_SERIAL" -> edit.baudRate?.let { add(mountSetting("mount.baudRate.set", "baudRate", it)) }
    }
}
