package com.indigo.mobileobservatory.remote

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.update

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
    bytes: ByteArray,
    sourceEpoch: Long = 0L
): Boolean {
    if (bytes.isEmpty()) return false
    return latestSlot.publishIfCurrent(latestSnapshot) {
        publishRemoteFrameIfNewer(frameSlot, sequence, capturedAtMs, bytes, sourceEpoch)
    }
}

/** Changes in demand and incoming frames wake the same single encoder. */
internal class RemoteFrameChannel<T : Any>(
    val kind: String, private val clock: () -> Long
) {
    private val latest = RemoteLatestFrameSlot<T>()
    private val encoded = AtomicReference<EncodedRemoteFrame?>()
    private val gate = RemoteFrameEncodeGate(clock)
    private val requests = MutableStateFlow(0L)
    private var epoch = 0L

    fun frame(currentEpoch: Long = 0L) = encoded.get()?.takeIf { it.sourceEpoch == currentEpoch }
    fun snapshot() = latest.snapshot()
    fun request() = requests.update { it + 1 }

    suspend fun collect(
        source: StateFlow<T?>, sourceEpoch: () -> Long, plan: () -> RemoteFrameEncodingPlan,
        sequence: () -> Long, jpeg: (T) -> ByteArray
    ) {
        source.combine(requests) { _, _ -> Unit }.conflate().collect {
            val origin = sourceEpoch()
            if (origin != epoch || source.value == null) {
                update(null)
                epoch = origin
            }
            val policy = plan()
            if (source.value == null || !policy.shouldEncode) {
                latest.clear()
                return@collect
            }
            if (source.value === latest.get() && frame(origin) != null) return@collect
            // Keep the final still even if it arrived during the throttle interval.
            // Read the newest frame and recheck demand after sleeping, never queue bitmaps.
            var current = policy
            while (true) {
                val wait = gate.remainingMs(kind, current)
                if (wait == 0L) break
                delay(wait)
                if (sourceEpoch() != origin) return@collect
                current = plan()
                if (!current.shouldEncode) return@collect
            }
            val value = source.value ?: return@collect
            if (origin != sourceEpoch()) return@collect
            update(value)
            encode(checkNotNull(snapshot()), sequence(), current) { jpeg(value) }
        }
    }

    fun update(value: T?) {
        latest.set(value)
        if (value == null) {
            encoded.set(null)
            // The next camera may send just one still within the old interval.
            gate.clear()
        }
    }

    fun encode(
        input: RemoteLatestFrameSlot.Snapshot<T>, sequence: Long, plan: RemoteFrameEncodingPlan,
        jpeg: () -> ByteArray
    ) {
        if (!latest.isCurrent(input) || !gate.tryStart(kind, plan)) return
        try {
            val captured = System.currentTimeMillis()
            val bytes = runCatching(jpeg).getOrNull()
            if (bytes == null || !publishEncodedFrameIfLatest(latest, input, encoded, sequence, captured, bytes, epoch)) {
                latest.clear()
            }
        } finally {
            gate.finish(kind)
        }
    }
}
