package com.indigo.mobileobservatory.camera.uvc

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.indigo.mobileobservatory.ui.screens.UvcDiagnosticDraft
import com.indigo.mobileobservatory.ui.screens.UvcExposureMode
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

internal data class UvcDevice(val id: Int, val label: String)
internal data class UvcState(
    val devices: List<UvcDevice> = emptyList(),
    val selectedId: Int? = null,
    val attachment: Long = 0L,
    val session: Long = 0L,
    val modes: List<Pair<String, String>> = emptyList(),
    val readback: String = "",
    val failure: String? = null,
    val busy: Boolean = false,
    val running: Boolean = false,
    val stopping: Boolean = false
) {
    fun select(id: Int?) = if (id == selectedId) this else copy(
        selectedId = id, attachment = attachment + 1, session = 0L, modes = emptyList(), readback = "", failure = null
    )

    fun refreshed(next: List<UvcDevice>): UvcState {
        val keep = selectedId?.takeIf { id -> next.any { it.id == id } }
        return copy(devices = next).select(keep ?: next.singleOrNull()?.id)
    }

    fun begin(expected: Long, draft: UvcDiagnosticDraft, serial: Long): UvcState? {
        if (busy || selectedId == null || attachment != expected || !draft.valid(modes)) return null
        return copy(session = serial, busy = true, readback = "", failure = null)
    }

    fun accepts(serial: Long) = running && !stopping && session == serial && serial != 0L

    fun finish(serial: Long, discovered: List<Pair<String, String>>): UvcState {
        // Detach clears the selection and serial while the old reader still owns its descriptor.
        if (session != 0L && session != serial) return this
        return copy(
            busy = false, running = false, stopping = false,
            modes = if (session == serial && discovered.isNotEmpty()) discovered else modes
        )
    }
}

internal class UvcFrame(
    val data: ByteArray, val format: String, val width: Int, val height: Int,
    val sequence: Long, val monotonicNs: Long, val session: Long, val metadata: String
)

/** Main-thread owner of the debug diagnostic. All USB streaming happens on the reader's IO worker. */
internal class UvcSession(
    private val activity: ComponentActivity,
    private val onEvent: (String) -> Unit,
    private val onFrame: (UvcFrame) -> Unit
) : DefaultLifecycleObserver {
    private companion object {
        val reader = UvcReader.shared
        val sessions = AtomicLong()
    }

    private val usb = activity.getSystemService(Context.USB_SERVICE) as UsbManager
    private val mutable = MutableStateFlow(UvcState())
    val state: StateFlow<UvcState> = mutable
    private var cameras = emptyList<UsbDevice>()
    private var selected: UsbDevice? = null
    private var capture: Job? = null

    private val hotplug = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                val removed = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                if (removed != null && removed.deviceId == state.value.selectedId) {
                    mutable.value = state.value.select(null)
                    cancel("Camera disconnected")
                }
            }
            refresh()
        }
    }

    init {
        ContextCompat.registerReceiver(activity, hotplug, IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        activity.lifecycle.addObserver(this)
    }

    override fun onResume(owner: LifecycleOwner) = refresh()

    override fun onStop(owner: LifecycleOwner) {
        // Permission dialogs can obscure the activity. No stream opens until the activity resumes.
        if (state.value.running) stop()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        capture?.cancel()
        activity.unregisterReceiver(hotplug)
    }

    private fun event(message: String) {
        Log.i("UvcDiagnostic", message)
        if (activity.lifecycle.currentState != Lifecycle.State.DESTROYED) onEvent(message)
    }

    fun refresh() {
        val all = try {
            usb.deviceList.values
        } catch (_: SecurityException) {
            event("USB access denied")
            emptyList()
        }
        val previous = cameras.firstOrNull { it.deviceId == state.value.selectedId }
        cameras = all.filter { it.isUvc() }.sortedBy { it.deviceId }
        if (previous != null && cameras.none { it.matches(previous) }) mutable.value = state.value.select(null)
        val devices = cameras.mapIndexed { index, device ->
            UvcDevice(device.deviceId, String.format(Locale.ROOT, "#%d  VID=%04X PID=%04X",
                index + 1, device.vendorId, device.productId))
        }
        mutable.value = state.value.refreshed(devices)
        selected?.let { camera ->
            if (cameras.none { it.matches(camera) }) cancel("Camera disconnected")
        }
        // Count separate serial candidates using the mount adapter's descriptor table only.
        // Do not instantiate a driver, request permission, open a port or change DTR/RTS.
        val serial = try {
            val table = UsbSerialProber.getDefaultProbeTable()
            all.count { it !in cameras && table.findDriver(it) != null }.toString()
        } catch (_: RuntimeException) {
            "unknown"
        }
        event("USB scan: ${devices.size} UVC, $serial serial candidates, ${all.size} devices total")
    }

    fun select(deviceId: Int) {
        if (capture == null && cameras.any { it.deviceId == deviceId }) {
            mutable.value = state.value.select(deviceId)
        }
    }

    fun start(attachment: Long, draft: UvcDiagnosticDraft) {
        if (capture != null || activity.lifecycle.currentState != Lifecycle.State.RESUMED) return
        val serial = sessions.incrementAndGet()
        val next = state.value.begin(attachment, draft, serial) ?: return
        val deviceId = next.selectedId
        val camera = cameras.firstOrNull { it.deviceId == deviceId } ?: return refresh()
        val label = next.devices.first { it.id == deviceId }.label
        val ae = when (draft.ae) {
            UvcExposureMode.KEEP -> 0
            UvcExposureMode.MANUAL -> 1
            UvcExposureMode.AUTO -> 2
        }
        // Freeze this start's controls before waiting for Android permissions.
        val exposureUs = draft.exposureUs ?: -1L
        val gain = draft.nativeGain ?: -1
        val experimental = draft.experimental
        selected = camera
        mutable.value = next
        val operation = activity.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            // Native mode enumeration runs synchronously on the leased worker. Publish once it returns.
            val modes = linkedMapOf<String, String>()
            fun fail(message: String) {
                if (serial == state.value.session && !state.value.stopping) {
                    mutable.value = state.value.copy(failure = message)
                }
                event(message)
            }
            val attachment = camera.attachment()
            val session = coroutineContext.job
            try {
                if (!attachment.claim(session)) {
                    fail("Camera already in use")
                    return@launch
                }
                event("Selected $label session=$serial")
                val callback = callback(session, serial, label, modes)
                val result = reader.run(
                    path = attachment.path,
                    authorize = { authorize(camera) },
                    open = { attached(camera)?.takeIf { usb.hasPermission(it) }?.let { usb.openDevice(it) } },
                    close = UsbDeviceConnection::close
                ) { connection ->
                    val fd = connection.fileDescriptor
                    if (fd < 0) "Invalid USB descriptor" else UvcNative.run(
                        fd, callback, draft.modeId, ae, exposureUs, gain, serial, experimental
                    )
                }
                if (result == "Stopped") event(result) else fail(result)
            } catch (_: TimeoutCancellationException) {
                fail("Permission timed out")
            } catch (e: CancellationException) {
                event("Stopped")
                throw e
            } catch (_: LinkageError) {
                fail("Cannot load UVC library")
            } catch (_: OutOfMemoryError) {
                fail("Not enough memory for USB capture")
            } catch (e: Exception) {
                fail("USB camera failed (${e.javaClass.simpleName})")
            } finally {
                attachment.release(session)
                selected = null
                capture = null
                mutable.value = state.value.finish(serial, modes.toList())
            }
        }
        capture = operation
        operation.start()
    }

    fun stop() = cancel("Stopping")

    private fun cancel(reason: String) {
        val job = capture ?: return
        if (state.value.stopping) return
        mutable.value = state.value.copy(stopping = true)
        event(reason)
        job.cancel()
    }

    private fun attached(camera: UsbDevice): UsbDevice? =
        usb.deviceList[camera.deviceName]?.takeIf { it.matches(camera) && it.isUvc() }

    private fun cameraAllowed() =
        activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private suspend fun authorize(camera: UsbDevice): String? {
        if (!cameraAllowed()) {
            event("Requesting camera permission")
            val granted = CompletableDeferred<Boolean>()
            val request = activity.activityResultRegistry.register(
                UUID.randomUUID().toString(), ActivityResultContracts.RequestPermission()
            ) { granted.complete(it) }
            try {
                request.launch(Manifest.permission.CAMERA)
                if (!granted.await() || !cameraAllowed()) return "Camera permission denied"
            } finally {
                request.unregister()
            }
        }
        activity.lifecycle.withResumed { }
        val device = attached(camera) ?: return "Camera disconnected"
        if (!usb.hasPermission(device)) {
            event("Requesting USB permission")
            usb.requestUvcPermission(activity, device)
            activity.lifecycle.withResumed { }
        }
        val current = attached(camera) ?: return "Camera disconnected"
        if (!cameraAllowed()) return "Camera permission denied"
        if (!usb.hasPermission(current)) return "USB permission denied"
        mutable.value = state.value.copy(running = true)
        event("Opening camera")
        return null
    }

    private fun callback(owner: Job, serial: Long, label: String, modes: MutableMap<String, String>) = object : UvcCallback {
        override fun cancelled() = !owner.isActive

        private fun post(action: () -> Unit) {
            activity.runOnUiThread {
                if (owner.isActive && owner === capture && state.value.accepts(serial)) action()
            }
        }

        override fun event(message: String) = post { this@UvcSession.event(message) }

        override fun mode(id: String, label: String) {
            if (owner.isActive && id.isNotEmpty()) modes[id] = label
        }

        override fun controls(details: String) = post {
            mutable.value = state.value.copy(readback = details)
            details.lines().forEach { this@UvcSession.event(it) }
        }

        override fun frame(
            data: ByteArray, format: String, width: Int, height: Int, sequence: Long,
            monotonicNs: Long, metadata: String
        ) = post {
            val record = "$label session=$serial\n$format ${width}x$height seq=$sequence receivedNs=$monotonicNs\n$metadata"
            onFrame(UvcFrame(data, format, width, height, sequence, monotonicNs, serial, record))
        }
    }
}
