package com.indigo.mobileobservatory.camera.uvc

import android.hardware.usb.UsbConstants
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

internal data class UsbInterfaceInfo(val number: Int, val type: Int, val subclass: Int)

/** Evaluate one configuration at a time. Alternate settings may repeat an interface number. */
internal fun hasUvcPair(interfaces: List<UsbInterfaceInfo>): Boolean {
    val video = interfaces.filter { it.type == UsbConstants.USB_CLASS_VIDEO }
    return video.any { control ->
        control.subclass == 1 && video.any { it.subclass == 2 && it.number != control.number }
    }
}

/** A single lease covers the permission dialogs, worker and final FD close, even across rotation. */
internal class UvcReader(private val io: CoroutineDispatcher = Dispatchers.IO) {
    companion object {
        // The diagnostic activity and regular preview share one native USB backend.
        val shared = UvcReader()
    }

    private val lease = Mutex()

    /** Switching the main camera can precede the old reader's last USB poll and FD close.
     * Wait briefly for teardown. The diagnostic remains fail-fast while any reader is active.
     */
    suspend fun <T : Any> run(
        authorize: suspend () -> String?,
        open: () -> T?,
        close: (T) -> Unit,
        waitForClose: Boolean = false,
        read: (T) -> String
    ): String {
        val owner = Any()
        try {
            if (!lease.tryLock(owner)) {
                if (!waitForClose || withTimeoutOrNull(2_000) { lease.lock(owner) } == null) {
                    return "Camera already in use"
                }
            }
            withTimeout(60_000L) { authorize() }?.let { return it }
            return withContext(io) {
                val connection = open() ?: return@withContext "Cannot open USB camera"
                try {
                    ensureActive()
                    read(connection)
                } finally {
                    // Only this worker closes the Java connection, after JNI stops using the FD.
                    close(connection)
                }
            }
        } finally {
            if (lease.holdsLock(owner)) lease.unlock(owner)
        }
    }
}
