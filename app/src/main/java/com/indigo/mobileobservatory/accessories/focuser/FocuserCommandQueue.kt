package com.indigo.mobileobservatory.accessories.focuser

import com.indigo.mobileobservatory.util.FileLogger
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// A poll gives up the transport lock before its caller sees the exception.
// The draining writer may already have dequeued STOP by then.
internal class FocuserStopPreempted : java.io.InterruptedIOException("Focuser stop pending")

/** Preserve the issuing epoch across VM guards and delayed backlash legs. */
internal class RemoteFocuserGrant(val epoch: Long, private val valid: () -> Boolean) : () -> Boolean {
    override fun invoke() = valid()
}

/**
 * Serialize writes for a single adapter. STOP invalidates motion, remote settings and
 * continuations (e.g. backlash) while a poll or exchange holds the transport lock.
 * Local device defaults (settings with no grant) survive a stop.
 * The caller never waits for that lock.
 */
internal class FocuserCommandQueue(
    private val scope: CoroutineScope,
    private val transportLock: Any,
    private val onFailure: (Exception) -> Unit = { FileLogger.e("Focuser", "Device command failed", it) }
) {
    sealed class Kind(val stopsMotor: Boolean = false) {
        object SETTING : Kind()
        object MOVE : Kind()
        object HALT : Kind(true)
        class Released(val epoch: Long) : Kind(true)
    }

    private class Command(val localSetting: Boolean, val kind: Kind, val execute: () -> Unit)
    private val pending = ArrayDeque<Command>()
    private var scheduled = false
    @Volatile private var stopRevision = 0L
    @Volatile var connectionId: UUID? = null
        private set

    private class MoveGuard(val connection: UUID, val epoch: Long?, val valid: () -> Boolean) : () -> Boolean {
        override fun invoke() = valid()
    }

    // Access only under transportLock. Do not claim a local motor on the basis
    // of a remote request that was merely queued, rejected or never sent.
    private data class Motion(val connection: UUID, val epoch: Long)
    private var moving: Motion? = null
    fun motionSent(current: () -> Boolean) {
        val guard = current as? MoveGuard
        moving = guard?.epoch?.let { Motion(guard.connection, it) }
    }
    fun observedIdle() { moving = null }

    // Multi-transfer HID queries should yield to STOP before their next retry.
    // Called under transportLock. A release for an unrelated epoch must
    // never interrupt a valid move being prepared for the next owner.
    fun stopPending(): Boolean = synchronized(pending) {
        for (command in pending) {
            val stop = command.kind
            if (stop == Kind.HALT) return true
            if (stop !is Kind.Released) break
            val owner = moving
            if (owner?.epoch == stop.epoch && owner.connection == connectionId) return true
        }
        false
    }

    fun connected() = synchronized(pending) { connectionId = UUID.randomUUID() }

    fun disconnected() = synchronized(pending) {
        connectionId = null
        pending.clear()
    }

    fun submit(
        kind: Kind,
        expectedConnection: UUID? = null,
        allowed: (() -> Boolean)? = null,
        execute: (current: () -> Boolean) -> Unit
    ) {
        synchronized(pending) {
            val connection = connectionId ?: return
            if (expectedConnection != null && connection != expectedConnection) return
            if (kind == Kind.HALT) {
                stopRevision++
                pending.removeAll { !it.localSetting }
            }
            val revision = stopRevision
            val localSetting = kind == Kind.SETTING && allowed == null
            // Keep this check valid beyond dequeue. A status poll may issue another leg later.
            val current = {
                allowed?.invoke() != false && connectionId == connection &&
                    (localSetting || kind == Kind.HALT || stopRevision == revision)
            }
            val command = Command(localSetting, kind) {
                if (!current()) return@Command
                // Lease cleanup queues behind an in-flight transfer but before
                // later moves. Unlike global STOP it cannot flush another owner.
                if (kind is Kind.Released && moving != Motion(connection, kind.epoch)) return@Command
                if (kind == Kind.MOVE) execute(MoveGuard(connection, (allowed as? RemoteFocuserGrant)?.epoch, current))
                else execute(current)
                // Drivers must throw on a rejected stop. Keep the writer on failure
                // so lease cleanup can retry. Only the driver may publish physical idle.
                if (kind.stopsMotor) moving = null
            }
            if (kind.stopsMotor) pending.addFirst(command) else pending.addLast(command)
            if (scheduled) return
            scheduled = true
        }
        scope.launch { drain() }
    }

    private fun drain() {
        while (true) {
            try {
                // Dequeue only after obtaining the same lock as status polling and close.
                synchronized(transportLock) {
                    val command = synchronized(pending) {
                        pending.removeFirstOrNull() ?: run {
                            scheduled = false
                            return
                        }
                    }
                    command.execute()
                }
            } catch (failure: Exception) {
                // A failed exchange must not strand a pending STOP.
                onFailure(failure)
            }
        }
    }
}
