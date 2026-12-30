package com.indigo.mobileobservatory.camera.uvc

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.indigo.mobileobservatory.camera.CameraSdkLease
import java.util.Locale
import java.util.UUID

/** Match a VC and a distinct VS interface in the same configuration, including composite cameras. */
internal fun UsbDevice.isUvc() = (0 until configurationCount).any { index ->
    val configuration = getConfiguration(index)
    hasUvcPair(List(configuration.interfaceCount) {
        val intf = configuration.getInterface(it)
        UsbInterfaceInfo(intf.id, intf.interfaceClass, intf.interfaceSubclass)
    })
}

internal data class UvcAttachment(val path: String, val id: Int, val vid: Int, val pid: Int) {
    val model get() = "%04X:%04X".format(Locale.ROOT, vid, pid)

    // The path is exclusive for the lifetime of a connection, including gaps between streams.
    fun claim(owner: Any) = CameraSdkLease.process.claim("uvc:$path", owner)
    fun release(owner: Any) = CameraSdkLease.process.release("uvc:$path", owner)

    /** Never persist a USB path or mistake VID/PID, anonymous or duplicate serials for identity. */
    fun cameraIdentity(serial: String?, peerSerials: List<String?>): String {
        val value = serial?.trim().orEmpty()
        val unique = value.isNotEmpty() && !value.all { it == '0' } &&
            peerSerials.none { it.isNullOrBlank() || it.trim() == value }
        return if (unique) "UVC-$model-SN-$value" else "UVC-$model-session-${UUID.randomUUID()}"
    }
}

internal fun UsbDevice.attachment() = UvcAttachment(deviceName, deviceId, vendorId, productId)
internal fun UsbDevice.matches(other: UsbDevice) = attachment() == other.attachment()

/** Called only after the selected device was authorized. Never prompt for a peer. */
internal fun UsbManager.uvcIdentity(device: UsbDevice): String {
    fun serial(camera: UsbDevice) = runCatching {
        if (hasPermission(camera)) camera.serialNumber else null
    }.getOrNull()
    val peers = deviceList.values.filter {
        it.vendorId == device.vendorId && it.productId == device.productId && !it.matches(device) && it.isUvc()
    }
    return device.attachment().cameraIdentity(serial(device), peers.map(::serial))
}

/** Picker keys survive scans and permission changes but expire on detach, even if a path is reused. */
internal class UvcDeviceIndex {
    private val keys = mutableMapOf<UvcAttachment, String>()
    private var generation = 0L

    /** Vendor SDKs get first choice of an attachment, even if it also advertises video. */
    @Synchronized fun refresh(
        connected: Collection<UvcAttachment>,
        vendorCameras: Collection<UvcAttachment> = emptyList()
    ): Map<UvcAttachment, String> {
        val candidates = connected.filterNot { it in vendorCameras }.sortedBy { it.id }
        keys.keys.retainAll(candidates.toSet())
        return candidates.associateWith { camera ->
            keys.getOrPut(camera) { "UVC-${camera.model}-${camera.id}-${++generation}" }
        }
    }

    @Synchronized fun detach(camera: UvcAttachment) { keys.remove(camera) }

    @Synchronized fun matches(camera: UvcAttachment, key: String) = keys[camera] == key
}
