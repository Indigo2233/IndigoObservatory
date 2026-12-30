package com.indigo.mobileobservatory.camera.uvc

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.util.Log
import com.indigo.mobileobservatory.BuildConfig
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astro.AndroidOpticsPrefs
import com.indigo.mobileobservatory.astro.FovInstrumentMode
import com.indigo.mobileobservatory.astro.OpticsTrainId
import com.indigo.mobileobservatory.astro.PointingOpticsConfiguration
import com.indigo.mobileobservatory.astro.SensorSpec
import com.indigo.mobileobservatory.astro.resolveSensor
import com.indigo.mobileobservatory.camera.CameraBrand
import com.indigo.mobileobservatory.camera.CameraInfo
import com.indigo.mobileobservatory.camera.DahengCameraManager
import com.indigo.mobileobservatory.camera.DeviceEntry
import com.indigo.mobileobservatory.camera.toupcam.ToupTekDevices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** UVC lacks pixel pitch. Use the confirmed optical train's sensor selection. */
internal fun PointingOpticsConfiguration.configuredSensor(guide: Boolean): SensorSpec? {
    val role = if (guide) OpticsTrainId.SECONDARY else OpticsTrainId.PRIMARY
    val selected = train(role)
    if (role !in confirmedTrains || selected.mode != FovInstrumentMode.SENSOR) return null
    return resolveSensor(sensorsFor(role), selected.sensorId, selected.customSensorPixelUm,
        selected.customSensorWidth, selected.customSensorHeight)
}

/** The host owns the camera slot. Reserve, publish and release it under the same
 * monitor used to open simulated cameras. Permissions and USB I/O run outside it.
 */
internal class UvcConnectionManager(
    private val context: Context,
    sessionName: String,
    private val owner: DahengCameraManager,
    private val canReserve: () -> Boolean,
    private val onConnecting: (UsbDevice) -> Unit,
    private val onConnected: (UsbDevice, UvcCamera, CameraInfo) -> Unit,
    private val onClosed: (String?) -> Unit
) {
    private val guide = sessionName == "guide"
    private val enabled = (sessionName == "main" || guide) && !BuildConfig.EMULATOR_TEST
    private val index = UvcDeviceIndex()
    private val scope = CoroutineScope(Dispatchers.Main)
    val permission = UvcUsbPermission.shared

    // The opening job remains a unique token for callbacks after open() returns.
    @Volatile private var current: Job? = null
    private var reserved: UvcAttachment? = null
    val hasSession get() = current != null

    init {
        // Both slots use the existing Activity binding and revalidate only their own device.
        if (enabled) scope.launch(Dispatchers.Main.immediate) {
            permission.resumed.collect { if (it) recheck() }
        }
    }

    // Galaxy enumerates asynchronously, after the USB scan publishes the UVC list.
    fun recognizes(device: UsbDevice) = enabled && device.isUvc() &&
        (device.vendorId != ToupTekDevices.U3V_VENDOR_ID ||
            !ToupTekDevices.isDahengU3vDevice(device.vendorId, device.productName, device.manufacturerName))

    // Cypress also supplies generic UVC bridges. A known ToupTek model or accessory
    // keeps its SDK. Even the guide session must skip an unrecognized video bridge.
    fun isGenericBridge(device: UsbDevice, model: String?, accessory: Boolean): Boolean =
        !BuildConfig.EMULATOR_TEST && device.vendorId == ToupTekDevices.CYPRESS_VENDOR_ID &&
            model.isNullOrBlank() && !accessory && device.isUvc()

    fun missingDeviceMessage(key: String): String? =
        if (key.startsWith("UVC-")) context.getString(R.string.uvc_detached) else null

    fun appendDevices(allDevices: MutableList<DeviceEntry>, vendorAccessories: Set<String>) {
        if (!enabled) return
        try {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            val video = usbManager.deviceList.values.filter { device ->
                device.deviceName !in vendorAccessories && recognizes(device)
            }.associateBy { it.attachment() }
            val vendorCameras = allDevices.mapNotNull { it.usbDevice?.attachment() }
            for ((target, key) in index.refresh(video.keys, vendorCameras)) {
                val device = video.getValue(target)
                allDevices += DeviceEntry(
                    index = allDevices.size,
                    name = context.getString(R.string.uvc_device_choice, uvcName(device), target.id),
                    serialNumber = key,
                    brand = CameraBrand.UVC,
                    usbDevice = device
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "UVC enumeration failed", e)
        }
    }

    /** Retire the picker key before releasing the slot. A vendor camera may also
     * advertise video interfaces, so only consume detach for our own session.
     */
    fun detach(device: UsbDevice, dropListed: (UsbDevice) -> Unit): Boolean {
        if (!enabled || (!device.isUvc() && owner.devices.value.none {
                it.brand == CameraBrand.UVC && it.usbDevice?.matches(device) == true
            })) return false
        index.detach(device.attachment())
        dropListed(device)
        return synchronized(owner) { owner.holdsUsbDevice(device) && close() }
    }

    fun shutdown() = synchronized(owner) {
        close()
        scope.cancel()
    }

    private fun uvcName(device: UsbDevice): String {
        val product = device.productName?.trim().orEmpty().ifBlank { context.getString(R.string.uvc_device) }
        return context.getString(R.string.uvc_device_label, product, device.attachment().model)
    }

    private fun cameraAllowed() = context.checkSelfPermission(Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

    /** Recheck a live camera after returning from settings or a deferred USB detach broadcast. */
    private fun recheck() {
        val session = current ?: return
        val target = owner.claimedUsbDevice ?: return
        scope.launch(Dispatchers.IO) {
            val failure = try {
                val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
                val device = usb.deviceList[target.deviceName]
                when {
                    device == null || !device.matches(target) || !device.isUvc() -> R.string.uvc_detached
                    !cameraAllowed() -> R.string.uvc_camera_permission
                    !usb.hasPermission(device) -> R.string.uvc_usb_permission
                    else -> null
                }
            } catch (_: SecurityException) {
                R.string.uvc_usb_permission
            } catch (failure: RuntimeException) {
                if (failure is CancellationException) throw failure
                Log.w(TAG, "Cannot recheck UVC attachment", failure)
                R.string.uvc_detached
            }
            if (failure != null) close(session, context.getString(failure))
        }
    }

    fun open(entry: DeviceEntry): Boolean = synchronized(owner) {
        val target = entry.usbDevice ?: return false
        val attachment = target.attachment()
        if (!enabled || !scope.isActive || hasSession || !canReserve() ||
            !index.matches(attachment, entry.serialNumber)) return false
        val opening = scope.launch(start = CoroutineStart.LAZY) {
            val session = coroutineContext.job
            var candidate: UvcCamera? = null
            try {
                val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
                fun attached(): UsbDevice? {
                    if (current !== session || !index.matches(attachment, entry.serialNumber)) return null
                    return usb.deviceList[target.deviceName]?.takeIf { it.matches(target) && it.isUvc() }
                }

                val grant = permission.authorize(
                    attached = { attached() != null },
                    cameraAllowed = ::cameraAllowed,
                    usbAllowed = { usb.hasPermission(target) },
                    requestUsb = { usb.requestUvcPermission(context, target) }
                )
                val failure = when (grant) {
                    UvcGrant.DETACHED -> R.string.uvc_detached
                    UvcGrant.CAMERA_DENIED -> R.string.uvc_camera_permission
                    UvcGrant.USB_DENIED -> R.string.uvc_usb_permission
                    UvcGrant.GRANTED -> null
                }
                if (failure != null) {
                    close(session, context.getString(failure))
                    return@launch
                }
                val (identity, exposureUs, sensor) = withContext(Dispatchers.IO) {
                    val prefs = context.getSharedPreferences("mobile_observatory", Context.MODE_PRIVATE)
                    val saved = if (guide) prefs.getFloat("guide_exposure_us", 1_000_000f) else null
                    val optics = PointingOpticsConfiguration.load(AndroidOpticsPrefs(prefs))
                    Triple(usb.uvcIdentity(target), saved, optics.configuredSensor(guide))
                }
                val camera = UvcCamera(
                    name = uvcName(target),
                    identity = identity,
                    attachment = attachment,
                    guideExposureUs = exposureUs,
                    configuredSensor = sensor,
                    openConnection = {
                        // The adapter owns this connection all the way through JNI teardown.
                        attached()?.takeIf { cameraAllowed() && usb.hasPermission(it) }?.let(usb::openDevice)
                    },
                    onError = { message ->
                        scope.launch { close(session, context.getString(R.string.uvc_failed, message)) }
                    }
                )
                candidate = camera
                val info = withContext(Dispatchers.IO) { camera.open() }
                ensureActive()
                synchronized(owner) {
                    if (session !== current) return@launch
                    onConnected(target, camera, info)
                    candidate = null
                }
            } catch (_: TimeoutCancellationException) {
                close(session, context.getString(R.string.uvc_timeout))
            } catch (cancelled: CancellationException) {
                close(session)
                throw cancelled
            } catch (failure: Throwable) {
                Log.e(TAG, "UVC open failed", failure)
                close(session, context.getString(R.string.uvc_failed, failure.message.orEmpty()))
            } finally {
                candidate?.close()
            }
        }
        if (!attachment.claim(opening)) {
            opening.cancel()
            onClosed(context.getString(R.string.sse_source_busy))
            return false
        }
        reserved = attachment
        current = opening
        onConnecting(target)
        opening.start()
        return true
    }

    fun close(): Boolean = synchronized(owner) {
        val session = current ?: return false
        close(session)
        true
    }

    private fun close(session: Job, error: String? = null) = synchronized(owner) {
        if (current !== session) return
        current = null
        session.cancel()
        (owner.activeCamera as? UvcCamera)?.close()
        reserved?.release(session)
        reserved = null
        onClosed(error)
    }

    private companion object {
        const val TAG = "UvcConnection"
    }
}
