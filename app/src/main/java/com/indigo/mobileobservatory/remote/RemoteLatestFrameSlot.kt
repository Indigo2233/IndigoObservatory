package com.indigo.mobileobservatory.remote

import java.util.concurrent.atomic.AtomicReference

/**
 * Versioned hand-off for the latest preview frame of one channel. Clearing or
 * replacing the slot advances its version, so an asynchronous encode started
 * from an older frame cannot publish after the source was cleared or updated.
 */
internal class RemoteLatestFrameSlot<T : Any> {
    data class Snapshot<T : Any>(
        val version: Long,
        val value: T
    )

    private val lock = Any()
    private var version = 0L
    private var value: T? = null

    fun set(next: T?) {
        synchronized(lock) {
            version += 1L
            value = next
        }
    }

    fun get(): T? = synchronized(lock) { value }

    fun snapshot(): Snapshot<T>? = synchronized(lock) {
        value?.let { Snapshot(version, it) }
    }

    fun isCurrent(snapshot: Snapshot<*>): Boolean = synchronized(lock) {
        version == snapshot.version && value === snapshot.value
    }

    fun publishIfCurrent(snapshot: Snapshot<*>, publish: () -> Boolean): Boolean =
        synchronized(lock) {
            if (version == snapshot.version && value === snapshot.value) publish() else false
        }

    fun clear() = set(null)
}

internal fun publishEncodedFrameIfLatest(
    latestSlot: RemoteLatestFrameSlot<*>,
    latestSnapshot: RemoteLatestFrameSlot.Snapshot<*>,
    frameSlot: AtomicReference<EncodedRemoteFrame?>,
    sequence: Long,
    capturedAtMs: Long,
    bytes: ByteArray
): Boolean {
    if (bytes.isEmpty()) return false
    return latestSlot.publishIfCurrent(latestSnapshot) {
        publishRemoteFrameIfNewer(frameSlot, sequence, capturedAtMs, bytes)
    }
}
