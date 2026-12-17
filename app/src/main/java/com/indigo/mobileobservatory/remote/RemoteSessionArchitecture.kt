package com.indigo.mobileobservatory.remote

import java.security.SecureRandom
import java.util.Base64

internal const val REMOTE_PROTOCOL_VERSION = 2
internal const val REMOTE_MINIMUM_CLIENT_PROTOCOL_VERSION = 2

internal class RemoteSessionRegistry(
    private val sessionLifetimeMs: Long = 30 * 60_000L,
    private val activeWindowMs: Long = 15_000L,
    private val sessionIdFactory: () -> String = ::secureRemoteSessionId
) {
    private data class Entry(
        val grant: RemoteSessionGrant,
        var lastSeenMs: Long
    )

    private val sessions = LinkedHashMap<String, Entry>()

    @Synchronized
    fun issue(
        role: RemoteSessionRole,
        clientKind: RemoteClientKind,
        nowMs: Long = System.currentTimeMillis()
    ): RemoteSessionGrant {
        prune(nowMs)
        var sessionId: String
        do {
            sessionId = sessionIdFactory()
        } while (sessions.containsKey(sessionId))
        val grant = RemoteSessionGrant(sessionId, role, clientKind)
        sessions[sessionId] = Entry(grant, nowMs)
        return grant
    }

    @Synchronized
    fun touch(sessionId: String?, nowMs: Long = System.currentTimeMillis()): RemoteSessionGrant? {
        prune(nowMs)
        if (sessionId == null) return null
        val entry = sessions[sessionId] ?: return null
        entry.lastSeenMs = nowMs
        return entry.grant
    }

    @Synchronized
    fun activeCount(nowMs: Long = System.currentTimeMillis()): Int {
        prune(nowMs)
        return sessions.values.count { nowMs - it.lastSeenMs <= activeWindowMs }
    }

    @Synchronized
    fun clear() {
        sessions.clear()
    }

    private fun prune(nowMs: Long) {
        sessions.entries.removeIf { nowMs - it.value.lastSeenMs > sessionLifetimeMs }
    }
}

internal data class RemoteSessionGrant(
    val sessionId: String,
    val role: RemoteSessionRole,
    val clientKind: RemoteClientKind
)

/**
 * Keeps one browser or native client in command ownership. Status polling is
 * the lease heartbeat. A second authorized control client can take ownership
 * after the current client stops polling or the host releases it.
 */
internal class RemoteControlAuthority(
    private val leaseDurationMs: Long = 30_000L,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private var holderSessionId: String? = null
    private var expiresAtMs: Long = 0L

    @Synchronized
    fun observe(sessionId: String, role: RemoteSessionRole): RemoteControlState {
        val now = clock()
        expireIfNeeded(now)
        if (role == RemoteSessionRole.CONTROL) {
            when (holderSessionId) {
                null -> {
                    holderSessionId = sessionId
                    expiresAtMs = now + leaseDurationMs
                }
                sessionId -> expiresAtMs = now + leaseDurationMs
            }
        }
        return snapshot(sessionId, now)
    }

    @Synchronized
    fun release(sessionId: String): RemoteControlState {
        if (holderSessionId == sessionId) {
            holderSessionId = null
            expiresAtMs = 0L
        }
        return snapshot(sessionId, clock())
    }

    @Synchronized
    fun clear() {
        holderSessionId = null
        expiresAtMs = 0L
    }

    private fun snapshot(sessionId: String, now: Long): RemoteControlState {
        expireIfNeeded(now)
        return RemoteControlState(
            held = holderSessionId != null,
            isController = holderSessionId == sessionId,
            expiresAtMs = holderSessionId?.let { expiresAtMs }
        )
    }

    private fun expireIfNeeded(now: Long) {
        if (holderSessionId != null && now >= expiresAtMs) {
            holderSessionId = null
            expiresAtMs = 0L
        }
    }
}

/**
 * Caches the first result for a command identifier. Clients can repeat the
 * same request after a timeout without repeating an exposure or mount motion.
 */
internal class RemoteCommandLedger(
    private val maxEntries: Int = 512,
    private val retentionMs: Long = 10 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private data class Entry(val result: String, val storedAtMs: Long)

    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized
    fun executeOnce(
        sessionId: String,
        commandId: String,
        execute: () -> String
    ): RemoteCommandLedgerResult {
        val now = clock()
        prune(now)
        val key = "$sessionId:$commandId"
        entries[key]?.let {
            return RemoteCommandLedgerResult(it.result, duplicate = true)
        }
        val result = execute()
        entries[key] = Entry(result, now)
        trim()
        return RemoteCommandLedgerResult(result, duplicate = false)
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    private fun prune(nowMs: Long) {
        entries.entries.removeIf { nowMs - it.value.storedAtMs > retentionMs }
    }

    private fun trim() {
        while (entries.size > maxEntries) {
            val iterator = entries.entries.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
    }
}

internal data class RemoteCommandLedgerResult(
    val body: String,
    val duplicate: Boolean
)

private fun secureRemoteSessionId(): String {
    val bytes = ByteArray(24)
    SecureRandom().nextBytes(bytes)
    return "sid-" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
