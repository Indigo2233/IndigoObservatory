package com.indigo.mobileobservatory.camera.uvc

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.withResumed
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/** Only a fresh UsbManager grant authorizes opening. The broadcast just wakes the caller. */
internal suspend fun UsbManager.requestUvcPermission(context: Context, device: UsbDevice) {
    val action = "${context.packageName}.UVC_PERMISSION.${UUID.randomUUID()}"
    val response = CompletableDeferred<Unit>()
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == action) response.complete(Unit)
        }
    }
    val result = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
    ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
    try {
        requestPermission(device, result)
        response.await()
    } finally {
        context.unregisterReceiver(receiver)
        result.cancel()
    }
}

internal enum class UvcGrant { GRANTED, DETACHED, CAMERA_DENIED, USB_DENIED }

/** The Activity services both slots. Each USB grant still belongs to the selected attachment. */
internal class UvcUsbPermission {
    companion object { val shared = UvcUsbPermission() }

    private val dialogs = Mutex()

    internal class Prompt {
        val key = "uvc-camera-${UUID.randomUUID()}"
        val answer = CompletableDeferred<Boolean>()
        var launched = false
    }

    val resumed = MutableStateFlow(false)
    val prompt = MutableStateFlow<Prompt?>(null)

    /** Re-register the same pending result key on configuration changes without launching twice. */
    suspend fun bind(activity: ComponentActivity) {
        val observer = object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { resumed.value = true }
            override fun onPause(owner: LifecycleOwner) { resumed.value = false }
        }
        activity.lifecycle.addObserver(observer)
        try {
            prompt.collectLatest { request ->
                if (request == null) return@collectLatest
                val launcher = activity.activityResultRegistry.register(
                    request.key, ActivityResultContracts.RequestPermission()
                ) { request.answer.complete(it) }
                try {
                    activity.lifecycle.withResumed {
                        if (!request.launched && !request.answer.isCompleted) {
                            request.launched = true
                            launcher.launch(Manifest.permission.CAMERA)
                        }
                    }
                    request.answer.join()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: RuntimeException) {
                    request.answer.completeExceptionally(failure)
                } finally {
                    launcher.unregister()
                }
            }
        } finally {
            activity.lifecycle.removeObserver(observer)
            resumed.value = false
        }
    }

    suspend fun authorize(
        attached: () -> Boolean,
        cameraAllowed: () -> Boolean,
        usbAllowed: () -> Boolean,
        requestUsb: suspend () -> Unit
    ): UvcGrant {
        if (!attached()) return UvcGrant.DETACHED
        if (cameraAllowed() && usbAllowed()) return UvcGrant.GRANTED
        // Re-read permissions after the preceding dialog. Do not queue an authorized camera.
        return dialogs.withLock { requestPermissions(attached, cameraAllowed, usbAllowed, requestUsb) }
    }

    private suspend fun requestPermissions(
        attached: () -> Boolean,
        cameraAllowed: () -> Boolean,
        usbAllowed: () -> Boolean,
        requestUsb: suspend () -> Unit
    ): UvcGrant = withTimeout(60_000L) {
        if (!attached()) return@withTimeout UvcGrant.DETACHED
        if (!cameraAllowed()) {
            resumed.first { it }
            if (!attached()) return@withTimeout UvcGrant.DETACHED
            if (!cameraAllowed()) {
                val request = Prompt()
                prompt.value = request
                try {
                    if (!request.answer.await()) return@withTimeout UvcGrant.CAMERA_DENIED
                } finally {
                    prompt.compareAndSet(request, null)
                }
                resumed.first { it }
            }
        }
        if (!attached()) return@withTimeout UvcGrant.DETACHED
        if (!cameraAllowed()) return@withTimeout UvcGrant.CAMERA_DENIED
        if (!usbAllowed()) {
            resumed.first { it }
            if (!attached()) return@withTimeout UvcGrant.DETACHED
            if (!cameraAllowed()) return@withTimeout UvcGrant.CAMERA_DENIED
            if (!usbAllowed()) {
                requestUsb()
                resumed.first { it }
            }
        }
        when {
            !attached() -> UvcGrant.DETACHED
            !cameraAllowed() -> UvcGrant.CAMERA_DENIED
            !usbAllowed() -> UvcGrant.USB_DENIED
            else -> UvcGrant.GRANTED
        }
    }
}
