package com.indigo.mobileobservatory.remote.shared

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Host-side admission control for remote Iris questions. The cooldown belongs
 * to the anonymous viewing client, while request idempotency is isolated by
 * authorization or broadcast scope. Clients cannot call this class directly.
 */
class RemoteIrisRateLimiter(
    private val minimumIntervalMillis: Long = 60_000L,
    private val retentionMillis: Long = 5 * 60_000L,
    private val maxViewers: Int = 1_024,
    private val maxRequestsPerViewer: Int = 16,
    private val monotonicMillis: () -> Long,
) {
    init {
        require(minimumIntervalMillis in 1_000L..3_600_000L) { "minimum interval must be between one second and one hour" }
        require(retentionMillis >= minimumIntervalMillis) { "request retention must cover the full cooldown" }
        require(maxViewers > 0) { "max viewers must be positive" }
        require(maxRequestsPerViewer > 0) { "max requests per viewer must be positive" }
    }

    sealed interface Decision {
        data class Admitted(
            val acceptedAtMonotonicMillis: Long,
            val duplicate: Boolean,
        ) : Decision

        data class Throttled(
            val retryAfterSeconds: Int,
            val retryAtMonotonicMillis: Long,
        ) : Decision

        data object RequestIdConflict : Decision
        data object CapacityExceeded : Decision
        data object InvalidRequest : Decision
        data object ClockUnavailable : Decision
    }

    private data class ScopedRequest(val scope: String, val requestId: String)
    private data class RequestRecord(val fingerprint: String, val acceptedAt: Long)
    private data class ViewerRecord(
        var lastAcceptedAt: Long? = null,
        val requests: LinkedHashMap<ScopedRequest, RequestRecord> = LinkedHashMap(),
    )

    private val mutex = Mutex()
    private val viewers = LinkedHashMap<String, ViewerRecord>()

    suspend fun admit(
        viewerKey: String,
        requestScope: String,
        requestId: String,
        requestFingerprint: String,
    ): Decision = mutex.withLock {
        if (!validToken(viewerKey, 256) || !validToken(requestScope, 256) ||
            !validToken(requestId, 128) || !validFingerprint(requestFingerprint)
        ) return@withLock Decision.InvalidRequest
        val now = monotonicMillis()
        if (now < 0L) return@withLock Decision.ClockUnavailable

        pruneExpired(now)
        val scopedRequest = ScopedRequest(requestScope, requestId)
        val viewer = viewers[viewerKey]
        viewer?.requests?.get(scopedRequest)?.let { prior ->
            return@withLock if (prior.fingerprint == requestFingerprint) {
                Decision.Admitted(prior.acceptedAt, duplicate = true)
            } else {
                Decision.RequestIdConflict
            }
        }

        val lastAccepted = viewer?.lastAcceptedAt
        if (lastAccepted != null) {
            if (now < lastAccepted) return@withLock Decision.ClockUnavailable
            val elapsed = now - lastAccepted
            if (elapsed < minimumIntervalMillis) {
                val remaining = minimumIntervalMillis - elapsed
                return@withLock Decision.Throttled(
                    retryAfterSeconds = ((remaining + 999L) / 1_000L).toInt(),
                    retryAtMonotonicMillis = lastAccepted + minimumIntervalMillis,
                )
            }
        }
        if (viewer == null && viewers.size >= maxViewers) return@withLock Decision.CapacityExceeded
        if (viewer != null && viewer.requests.size >= maxRequestsPerViewer) return@withLock Decision.CapacityExceeded

        val activeViewer = viewer ?: ViewerRecord().also { viewers[viewerKey] = it }
        activeViewer.lastAcceptedAt = now
        activeViewer.requests[scopedRequest] = RequestRecord(requestFingerprint, now)
        Decision.Admitted(now, duplicate = false)
    }

    private fun pruneExpired(now: Long) {
        val iterator = viewers.entries.iterator()
        while (iterator.hasNext()) {
            val viewer = iterator.next().value
            val requests = viewer.requests.entries.iterator()
            while (requests.hasNext()) {
                val acceptedAt = requests.next().value.acceptedAt
                if (now >= acceptedAt && now - acceptedAt >= retentionMillis) requests.remove()
            }
            val lastAccepted = viewer.lastAcceptedAt
            if (viewer.requests.isEmpty() && (lastAccepted == null || (now >= lastAccepted && now - lastAccepted >= retentionMillis))) {
                iterator.remove()
            }
        }
    }

    private fun validToken(value: String, maximum: Int): Boolean =
        value.isNotBlank() && value.length <= maximum && value.none { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f }

    private fun validFingerprint(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
}
