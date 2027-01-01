package com.indigo.mobileobservatory.remote

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
 * Keeps one browser or native client in command ownership. Opening a session
 * only grants eligibility to apply. Status polling never claims, renews or
 * steals ownership. A holder receives an in-memory instance credential from
 * an explicit claim, extends it only with explicit heartbeats, and loses it
 * when the lease expires, the host revokes it, or another instance explicitly
 * takes over.
 */
internal class RemoteControlAuthority(
    private val leaseDurationMs: Long = 30_000L,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val credentialFactory: () -> String = ::newRemoteControlCredential,
    private val expiryScope: CoroutineScope? = null
) {
    private data class Holder(
        val sessionId: String,
        val instanceId: String,
        val credentialHash: ByteArray,
        val epoch: Long,
        var expiresAtMonotonicMs: Long
    )

    private var holder: Holder? = null
    private var epochCounter: Long = 0L
    private var expiry: Job? = null

    // A disconnected client may never issue another request. Wake only at the
    // original deadline, then follow extensions without a timer per heartbeat.
    private fun watchLease(epoch: Long) {
        expiry = expiryScope?.launch {
            while (true) {
                val remaining = synchronized(this@RemoteControlAuthority) {
                    val current = holder?.takeIf { it.epoch == epoch } ?: return@launch
                    val now = clock()
                    expireIfNeeded(now)
                    current.expiresAtMonotonicMs - now
                }
                if (remaining <= 0) break
                delay(remaining)
            }
        }
    }

    /**
     * Invoked after ownership ends for a reason other than a harmless observe.
     * The callback must return quickly and must not call back into this
     * authority synchronously.
     */
    @Volatile
    var onLeaseLost: ((sessionId: String, epoch: Long) -> Unit)? = null

    @Synchronized
    fun observe(
        sessionId: String,
        role: RemoteSessionRole,
        credential: String? = null
    ): RemoteControlState {
        val now = clock()
        expireIfNeeded(now)
        val current = holder
        val isController = role == RemoteSessionRole.CONTROL &&
            current != null &&
            current.sessionId == sessionId &&
            credential != null &&
            matchesCredential(current.credentialHash, credential)
        return snapshot(current, isController, now)
    }

    @Synchronized
    fun claim(
        sessionId: String,
        role: RemoteSessionRole,
        instanceId: String,
        takeover: Boolean = false,
        acceptsControl: () -> Boolean = { true }
    ): RemoteControlGrant {
        val now = clock()
        expireIfNeeded(now)
        // An HTTP worker can finish reading a takeover after this server was retired.
        // Check inside the same monitor as revoke(), before displacing any new lease.
        if (!acceptsControl()) {
            return RemoteControlGrant(false, null, snapshot(null, false, now), "host stopped")
        }
        if (role != RemoteSessionRole.CONTROL) {
            return RemoteControlGrant(
                granted = false,
                credential = null,
                state = snapshot(holder, isController = false, now),
                message = "control session required"
            )
        }
        val existing = holder
        val sameInstance = existing != null &&
            existing.sessionId == sessionId &&
            existing.instanceId == instanceId
        if (existing != null && !sameInstance && !takeover) {
            return RemoteControlGrant(
                granted = false,
                credential = null,
                state = snapshot(existing, isController = false, now),
                message = "another control client currently owns the host"
            )
        }
        val credential = credentialFactory()
        val epoch = ++epochCounter
        holder = Holder(
            sessionId = sessionId,
            instanceId = instanceId,
            credentialHash = hashCredential(credential),
            epoch = epoch,
            expiresAtMonotonicMs = now + leaseDurationMs
        )
        if (existing != null) {
            notifyLeaseLost(existing)
        }
        watchLease(epoch)
        return RemoteControlGrant(
            granted = true,
            credential = credential,
            state = snapshot(holder, isController = true, now),
            message = if (takeover && existing != null) "control taken over" else "control granted"
        )
    }

    @Synchronized
    fun heartbeat(sessionId: String, credential: String?): RemoteControlState {
        val now = clock()
        expireIfNeeded(now)
        val current = holder
        if (current != null &&
            current.sessionId == sessionId &&
            credential != null &&
            matchesCredential(current.credentialHash, credential)
        ) {
            current.expiresAtMonotonicMs = now + leaseDurationMs
            return snapshot(current, isController = true, now)
        }
        return snapshot(current, isController = false, now)
    }

    @Synchronized
    fun release(sessionId: String, credential: String?): Boolean {
        val now = clock()
        expireIfNeeded(now)
        val current = holder ?: return false
        if (current.sessionId != sessionId ||
            credential == null ||
            !matchesCredential(current.credentialHash, credential)
        ) {
            return false
        }
        holder = null
        epochCounter += 1L
        notifyLeaseLost(current)
        return true
    }

    @Synchronized
    fun isActive(sessionId: String, credential: String?): Boolean {
        val now = clock()
        expireIfNeeded(now)
        val current = holder ?: return false
        return current.sessionId == sessionId &&
            credential != null &&
            matchesCredential(current.credentialHash, credential)
    }

    @Synchronized
    fun isEpochActive(sessionId: String, epoch: Long): Boolean {
        val now = clock()
        expireIfNeeded(now)
        val current = holder ?: return false
        return current.sessionId == sessionId && current.epoch == epoch
    }

    @Synchronized
    fun revoke(): RemoteControlState {
        val now = clock()
        val previous = holder
        holder = null
        if (previous != null) {
            epochCounter += 1L
            notifyLeaseLost(previous)
        }
        return snapshot(holder, isController = false, now)
    }

    @Synchronized
    fun clear() {
        val previous = holder
        holder = null
        if (previous != null) {
            epochCounter += 1L
            notifyLeaseLost(previous)
        } else {
            epochCounter += 1L
        }
    }

    private fun snapshot(
        current: Holder?,
        isController: Boolean,
        now: Long
    ): RemoteControlState {
        val expiresAtWallMs = current?.let {
            wallClock() + (it.expiresAtMonotonicMs - now).coerceAtLeast(0L)
        }
        return RemoteControlState(
            held = current != null,
            isController = isController && current != null,
            expiresAtMs = expiresAtWallMs,
            epoch = epochCounter
        )
    }

    private fun expireIfNeeded(now: Long) {
        val current = holder ?: return
        if (now >= current.expiresAtMonotonicMs) {
            holder = null
            epochCounter += 1L
            notifyLeaseLost(current)
        }
    }

    private fun notifyLeaseLost(previous: Holder) {
        expiry?.cancel()
        expiry = null
        onLeaseLost?.invoke(previous.sessionId, previous.epoch)
    }
}

/**
 * Caches the first result for a command identifier. Clients can repeat the
 * same request after a timeout without repeating an exposure or mount motion.
 * Entries are scoped to the session and control authorization epoch. Reusing
 * the same command id for a different request is rejected. Reservations are
 * atomic, execution runs outside the ledger lock, and concurrent duplicates
 * wait for the first result while different command ids proceed independently.
 */
internal class RemoteCommandLedger(
    private val maxEntries: Int = 512,
    private val retentionMs: Long = 10 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private data class Entry(
        val fingerprint: String,
        val result: String,
        val storedAtMs: Long
    )

    private sealed class Outcome {
        data class Success(val result: String) : Outcome()
        data class Failure(val error: Throwable) : Outcome()
        object Cleared : Outcome()
    }

    private class Pending(val fingerprint: String) {
        val done = CountDownLatch(1)
        var outcome: Outcome? = null
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private val inFlight = HashMap<String, Pending>()

    fun executeOnce(
        scopeKey: String,
        commandId: String,
        fingerprint: String,
        execute: () -> String
    ): RemoteCommandLedgerResult {
        val key = "$scopeKey:$commandId"
        val now = clock()
        var immediate: RemoteCommandLedgerResult? = null
        var owner: Pending? = null
        var waiter: Pending? = null
        synchronized(lock) {
            pruneLocked(now)
            val completed = entries[key]
            if (completed != null) {
                immediate = if (completed.fingerprint == fingerprint) {
                    RemoteCommandLedgerResult(completed.result, duplicate = true)
                } else {
                    RemoteCommandLedgerResult(
                        body = "",
                        duplicate = true,
                        fingerprintMismatch = true
                    )
                }
            } else {
                val pending = inFlight[key]
                if (pending != null) {
                    if (pending.fingerprint == fingerprint) {
                        waiter = pending
                    } else {
                        immediate = RemoteCommandLedgerResult(
                            body = "",
                            duplicate = true,
                            fingerprintMismatch = true
                        )
                    }
                } else {
                    val created = Pending(fingerprint)
                    inFlight[key] = created
                    owner = created
                }
            }
        }
        immediate?.let { return it }

        val pendingWaiter = waiter
        if (pendingWaiter != null) {
            return awaitDuplicate(commandId, pendingWaiter)
        }

        val pendingOwner = owner
            ?: throw IllegalStateException("command ledger reservation missing")
        val result = try {
            execute()
        } catch (failure: Throwable) {
            finishFailure(key, pendingOwner, failure)
            throw failure
        }
        val storedAtMs = try {
            clock()
        } catch (failure: Throwable) {
            finishFailure(key, pendingOwner, failure)
            throw failure
        }
        finishSuccess(key, pendingOwner, result, storedAtMs)
        return RemoteCommandLedgerResult(result, duplicate = false)
    }

    fun clear() {
        val cleared = synchronized(lock) {
            entries.clear()
            val pending = inFlight.values.toList()
            inFlight.clear()
            pending.forEach { item ->
                if (item.outcome == null) item.outcome = Outcome.Cleared
            }
            pending
        }
        cleared.forEach { it.done.countDown() }
    }

    private fun awaitDuplicate(commandId: String, pending: Pending): RemoteCommandLedgerResult {
        try {
            pending.done.await()
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CancellationException("interrupted while waiting for command $commandId").also {
                it.initCause(interrupted)
            }
        }
        val outcome = synchronized(lock) { pending.outcome }
            ?: throw IllegalStateException("command $commandId completed without an outcome")
        return when (outcome) {
            is Outcome.Success -> RemoteCommandLedgerResult(outcome.result, duplicate = true)
            is Outcome.Failure -> throw outcome.error
            Outcome.Cleared -> throw CancellationException("command ledger was cleared")
        }
    }

    private fun finishSuccess(
        key: String,
        pending: Pending,
        result: String,
        storedAtMs: Long
    ) {
        try {
            synchronized(lock) {
                if (inFlight[key] === pending) {
                    inFlight.remove(key)
                    entries[key] = Entry(pending.fingerprint, result, storedAtMs)
                    trimLocked()
                    pending.outcome = Outcome.Success(result)
                } else if (pending.outcome == null) {
                    pending.outcome = Outcome.Cleared
                }
            }
        } finally {
            pending.done.countDown()
        }
    }

    private fun finishFailure(key: String, pending: Pending, failure: Throwable) {
        try {
            synchronized(lock) {
                if (inFlight[key] === pending) {
                    inFlight.remove(key)
                }
                if (pending.outcome == null) {
                    pending.outcome = Outcome.Failure(failure)
                }
            }
        } finally {
            pending.done.countDown()
        }
    }

    private fun pruneLocked(nowMs: Long) {
        entries.entries.removeIf { nowMs - it.value.storedAtMs > retentionMs }
    }

    private fun trimLocked() {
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
    val duplicate: Boolean,
    val fingerprintMismatch: Boolean = false
)

/**
 * Issues short-lived single-use download tickets. Browser anchors cannot send
 * custom control headers, so the ticket lets one already-authorized GET stream
 * a file without placing a long-lived control credential in a URL.
 */
internal class RemoteDownloadTicketRegistry(
    private val lifetimeMs: Long = 60_000L,
    private val maxEntries: Int = 64,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ticketFactory: () -> String = ::secureRemoteToken
) {
    internal data class TicketGrant(
        val ticket: String,
        val expiresAtMs: Long
    )

    private data class Entry(
        val sessionId: String,
        val fileId: String,
        val epoch: Long,
        val expiresAtMs: Long
    )

    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized
    fun issue(sessionId: String, fileId: String, epoch: Long): TicketGrant {
        val now = clock()
        prune(now)
        var ticket: String
        do {
            ticket = ticketFactory()
        } while (entries.containsKey(ticket))
        val expiresAtMs = now + lifetimeMs
        entries[ticket] = Entry(sessionId, fileId, epoch, expiresAtMs)
        while (entries.size > maxEntries) {
            val iterator = entries.entries.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        return TicketGrant(ticket, expiresAtMs)
    }

    @Synchronized
    fun consume(
        ticket: String,
        sessionId: String,
        fileId: String,
        epoch: Long
    ): Boolean {
        prune(clock())
        val entry = entries[ticket] ?: return false
        if (entry.sessionId != sessionId || entry.fileId != fileId || entry.epoch != epoch) {
            return false
        }
        entries.remove(ticket)
        return true
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    private fun prune(nowMs: Long) {
        entries.entries.removeIf { nowMs >= it.value.expiresAtMs }
    }
}

internal data class RemoteControlGrant(
    val granted: Boolean,
    val credential: String?,
    val state: RemoteControlState,
    val message: String
)

internal fun remotePublicClientId(sessionId: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("indigo-public-client\n$sessionId".toByteArray(Charsets.UTF_8))
    return "c-" + digest.take(8).joinToString("") { "%02x".format(it) }
}

internal fun secureRemoteToken(byteCount: Int = 32): String {
    val bytes = ByteArray(byteCount)
    SecureRandom().nextBytes(bytes)
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

private fun secureRemoteSessionId(): String {
    return "sid-" + secureRemoteToken(24)
}

private fun newRemoteControlCredential(): String = "ctl-" + secureRemoteToken(32)

private fun hashCredential(credential: String): ByteArray =
    MessageDigest.getInstance("SHA-256")
        .digest(credential.toByteArray(Charsets.UTF_8))

private fun matchesCredential(expectedHash: ByteArray, credential: String): Boolean =
    MessageDigest.isEqual(expectedHash, hashCredential(credential))
