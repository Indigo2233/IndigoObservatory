package com.indigo.mobileobservatory.camera.uvc

import android.hardware.usb.UsbConstants
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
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

/** A reader holds its own USB path through native teardown and final FD close. */
internal class UvcReader(private val io: CoroutineDispatcher = Dispatchers.IO) {
    companion object {
        val shared = UvcReader()
    }

    private val closing = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    /** A reconnect can precede the previous reader's last poll. Only wait on the same
     * device, and keep the diagnostic fail-fast.
     */
    suspend fun <T : Any> run(
        authorize: suspend () -> String?,
        open: () -> T?,
        close: (T) -> Unit,
        waitForClose: Boolean = false,
        path: String = "",
        read: (T) -> String
    ): String {
        val done = CompletableDeferred<Unit>()
        try {
            val previous = closing.putIfAbsent(path, done)
            if (previous != null) {
                if (!waitForClose || withTimeoutOrNull(2_000) { previous.await() } == null ||
                    closing.putIfAbsent(path, done) != null) {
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
            closing.remove(path, done)
            done.complete(Unit)
        }
    }
}
