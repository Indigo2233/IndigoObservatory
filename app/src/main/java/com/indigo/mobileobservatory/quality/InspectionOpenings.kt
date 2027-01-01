package com.indigo.mobileobservatory.quality

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** One serialized pin or group opener. The client request names an attempt, never a resource.
 * A cancellation may overtake the HTTP request, race publication or arrive after the reply. */
internal class InspectionOpenings(
    private val prefix: String,
    private val expiryScope: CoroutineScope? = null,
    private val release: (Long, String) -> Unit
) {
    private data class Attempt(val owner: Long, val request: String?)
    private class Issued(val attempt: Attempt, val key: String, var expiry: Job? = null)
    private var running: Pair<Attempt, Job>? = null
    private var issued: Issued? = null
    private val cancelled = linkedMapOf<Attempt, Long>()

    private fun attempt(owner: Long, request: String?): Attempt {
        require(request == null || request.length in 1..64 && request.startsWith("$prefix-"))
        return Attempt(owner, request)
    }

    // Called inside the service mutex. Cancellation never waits for that mutex.
    suspend fun open(owner: Long, request: String?, work: suspend () -> JSONObject): JSONObject {
        val id = attempt(owner, request)
        val job = currentCoroutineContext()[Job]!!
        synchronized(this) {
            val now = System.nanoTime()
            cancelled.entries.removeAll { now - it.value > 60_000_000_000L }
            if (id in cancelled) throw CancellationException("Inspection closed")
            running = id to job
        }
        try {
            val reply = work()
            if (reply.isNull("key")) return reply
            val item = Issued(id, reply.getString("key"))
            val abandoned = synchronized(this) {
                issued?.expiry?.cancel()
                issued = item
                if (owner != StarInspectionService.LOCAL) {
                    // Pinned images already have an idle expiry. Groups require a first page
                    // before the host can know the client received the opaque key.
                    item.expiry = expiryScope?.launch {
                        delay(120_000)
                        if (claim(owner, item.key)) release(owner, item.key)
                    }
                }
                id in cancelled || !job.isActive
            }
            if (abandoned) {
                if (claim(owner, item.key)) release(owner, item.key)
                throw CancellationException("Inspection closed")
            }
            return reply
        } finally {
            synchronized(this) { running = null }
        }
    }

    @Synchronized fun claim(owner: Long, key: String): Boolean {
        val item = issued?.takeIf { it.attempt.owner == owner && it.key == key } ?: return false
        issued = null
        item.expiry?.cancel()
        return true
    }

    fun cancel(owner: Long, request: String) {
        val id = attempt(owner, request)
        val (job, key) = synchronized(this) {
            // A bounded grace period covers reordered connections and cleanup retries.
            cancelled[id] = System.nanoTime()
            if (cancelled.size > 64) cancelled.remove(cancelled.keys.first())
            running?.takeIf { it.first == id }?.second to issued?.takeIf { it.attempt == id }?.key
        }
        job?.cancel()
        if (key != null && claim(owner, key)) release(owner, key)
    }

    fun revoke(owner: Long?) {
        val job = synchronized(this) {
            issued?.takeIf { owner == null || it.attempt.owner == owner }?.let { claim(it.attempt.owner, it.key) }
            running?.takeIf { owner == null || it.first.owner == owner }?.second
        }
        job?.cancel()
    }
}
