package com.indigo.mobileobservatory.accessories.focuser

import com.indigo.mobileobservatory.util.FileLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Only the I/O side takes transportLock. A USB detach must revoke the command
 * queue immediately, even if a poll is still waiting for the OS timeout.
 * Reopening releases the old handle itself before installing a new one.
 */
internal class FocuserConnection(
    private val scope: CoroutineScope,
    private val transportLock: Any,
    private val setConnected: (Boolean) -> Unit,
    private val releaseTransport: () -> Unit,
    private val pollLoop: suspend (current: () -> Boolean) -> Unit
) {
    val commands = FocuserCommandQueue(scope, transportLock)
    @Volatile private var generation = 0L
    @Volatile var deviceId: Int? = null
        private set
    private var destroyed = false
    private var poll: Job? = null

    // Under the lifecycle monitor only. No reads, writes or transport locks.
    private fun retire(): Long {
        generation++
        commands.disconnected()
        poll?.cancel()
        poll = null
        deviceId = null
        setConnected(false)
        return generation
    }

    fun close(device: Int? = null, destroy: Boolean = false, expected: Long? = null) {
        val ticket = synchronized(this) {
            if (destroyed || device != null && device != deviceId || expected != null && expected != generation) return
            if (!destroy && deviceId == null && commands.connectionId == null) return
            destroyed = destroy
            retire()
        }
        scope.launch {
            try {
                synchronized(transportLock) { if (ticket == generation) releaseLocked() }
            } finally {
                if (destroy) scope.cancel()
            }
        }
    }

    private fun releaseLocked() {
        releaseTransport()
        // An in-flight exchange may have published a final position after retire().
        setConnected(false)
    }

    private fun beginLocked(device: Int?, wanted: () -> Boolean): Long? {
        val ticket = synchronized(this) {
            if (destroyed || !wanted()) return null
            retire().also { deviceId = device }
        }
        releaseLocked()
        return ticket
    }

    private fun finishLocked(
        ticket: Long,
        wanted: () -> Boolean,
        handshake: (current: () -> Boolean) -> Boolean
    ): Boolean {
        val current = { generation == ticket && wanted() }
        if (!current() || !handshake(current)) return false
        synchronized(this) {
            if (!current()) return false
            commands.connected()
            setConnected(true)
            poll = scope.launch {
                // The connection outlives the open request. Never let an old
                // poll error close a replacement on the same USB device ID.
                try {
                    pollLoop { isActive && generation == ticket }
                } catch (failure: Exception) {
                    if (isActive) FileLogger.e("Focuser", "Polling failed", failure)
                } finally {
                    if (isActive) close(expected = ticket)
                }
            }
            return true
        }
    }

    private fun abortLocked(ticket: Long) {
        synchronized(this) {
            if (ticket != generation) return
            retire()
        }
        releaseLocked()
    }

    fun open(
        device: Int?,
        wanted: () -> Boolean = { true },
        handshake: (current: () -> Boolean) -> Boolean
    ): Boolean = synchronized(transportLock) {
        val ticket = beginLocked(device, wanted) ?: return false
        var installed = false
        try {
            installed = finishLocked(ticket, wanted, handshake)
            installed
        } finally {
            if (!installed) abortLocked(ticket)
        }
    }

    suspend fun openSerial(
        device: Int,
        bootMillis: Long,
        setup: () -> Boolean,
        handshake: (current: () -> Boolean) -> Boolean
    ): Boolean {
        val owner = currentCoroutineContext()
        val wanted = { owner.isActive }
        val ticket = synchronized(transportLock) { beginLocked(device, wanted) } ?: return false
        var installed = false
        try {
            synchronized(transportLock) {
                if (ticket != generation || !wanted() || !setup()) return false
            }
            delay(bootMillis)
            synchronized(transportLock) {
                installed = finishLocked(ticket, wanted, handshake)
                return installed
            }
        } finally {
            if (!installed) synchronized(transportLock) { abortLocked(ticket) }
        }
    }
}
