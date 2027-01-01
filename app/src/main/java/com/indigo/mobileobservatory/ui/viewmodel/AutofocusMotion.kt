package com.indigo.mobileobservatory.ui.viewmodel

import com.indigo.mobileobservatory.accessories.focuser.FocuserController
import com.indigo.mobileobservatory.accessories.focuser.RemoteFocuserGrant
import com.indigo.mobileobservatory.mount.MountMotionStopped
import com.indigo.mobileobservatory.sequence.DeviceUnavailable
import com.indigo.mobileobservatory.sequence.SequenceControl
import com.indigo.mobileobservatory.sequence.SequenceInstructionSkipped
import com.indigo.mobileobservatory.sequence.SequenceSkipToEnd
import com.indigo.mobileobservatory.sequence.SequenceStopped
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull

/** One sweep owns one open focuser, including the optional return after a failed fit. */
internal class AutofocusMotion(
    private val focuser: FocuserController,
    private val owner: Job,
    private val grant: RemoteFocuserGrant? = null,
    private val mountStopped: () -> Boolean
) {
    val connectionId = focuser.connectionId
    val sameFocuser get() = connectionId != null && focuser.connectionId == connectionId
    val interrupted get() = cancelled || !owner.isActive || mountStopped() || grant?.invoke() == false

    // Lease cleanup has already queued an epoch-specific release. Do not issue
    // an unconditional STOP here: another client may now own this connection.
    fun leaseLost(epoch: Long) {
        if (grant?.epoch == epoch) owner.cancel()
    }
    private var needsHalt = false
    @Volatile private var stopGeneration = 0L
    @Volatile private var cancelled = false
    var moved = false
        private set

    @Synchronized
    fun moveTo(position: Int, sameSetup: () -> Boolean) {
        if (interrupted || !sameFocuser || !sameSetup()) return
        moved = true
        needsHalt = true
        // A STOP can win between this call and enqueue, during a status read or
        // between backlash legs. The adapter rechecks at each physical write.
        val generation = stopGeneration
        val valid = { generation == stopGeneration && sameFocuser && sameSetup() && !interrupted }
        focuser.moveTo(position, if (grant == null) valid else RemoteFocuserGrant(grant.epoch, valid))
    }

    @Synchronized
    fun halt(retry: Boolean = false, explicit: Boolean = false) {
        if (connectionId == null || !(needsHalt || retry)) return
        // A still-authorized sweep can also unwind before its first MOVE is issued.
        ++stopGeneration
        // Explicit local/global STOP invalidates queued moves even after this lease expired.
        // Passive unwinding is scoped to the original writer, including a concurrent takeover.
        if (!explicit && grant != null) focuser.releaseRemoteMotion(grant.epoch)
        else focuser.halt(connectionId)
        needsHalt = false
    }

    fun stopMotion(retry: Boolean = true) {
        cancelled = true
        // Drivers enqueue the halt. A successful enqueue does not mean the USB write
        // succeeded. Every explicit STOP can retry on this same physical connection.
        halt(retry, explicit = true)
    }

    fun cancel() {
        try {
            stopMotion()
        } finally {
            owner.cancel()
        }
    }
}

/** Advanced sequence moves share the same queued-write and backlash guards as a sweep. */
internal class SequenceFocuserMove(private val focuser: FocuserController) {
    private val active = AtomicReference<AutofocusMotion?>()
    val running get() = active.get() != null

    fun stop(): Boolean {
        val motion = active.get() ?: return false
        motion.stopMotion()
        return true
    }

    suspend fun run(
        position: Int,
        control: SequenceControl?,
        mountStopped: () -> Boolean,
        available: () -> Boolean
    ) = coroutineScope {
        val motion = AutofocusMotion(focuser, coroutineContext.job, mountStopped = mountStopped)
        val info = focuser.eafInfo.value ?: throw DeviceUnavailable("focuser")
        fun sameSetup() = available() && focuser.isConnected.value && focuser.eafInfo.value == info &&
            control?.isStopped != true && control?.peekSkipToEnd() != true
        fun checkMotion() {
            if (control?.isStopped == true) throw SequenceStopped()
            if (control?.peekSkipToEnd() == true) throw SequenceSkipToEnd()
            if (mountStopped()) throw MountMotionStopped()
            if (motion.interrupted || !motion.sameFocuser || !sameSetup()) throw DeviceUnavailable("focuser")
        }
        control?.checkpoint()
        checkMotion()
        if (position !in info.minPosition..info.maxPosition || focuser.isMoving.value ||
            !active.compareAndSet(null, motion)) throw DeviceUnavailable("focuser")
        try {
            // Even a one-step move may involve a long backlash leg. A nearby initial
            // position or a transient pass through the target is not completion.
            if (focuser.currentPosition.value != position) {
                motion.moveTo(position, ::sameSetup)
                val arrived = withTimeoutOrNull(20_000) {
                    do {
                        delay(100)
                        checkMotion()
                    } while (focuser.isMoving.value || focuser.currentPosition.value != position)
                    true
                }
                if (arrived != true) throw DeviceUnavailable("focuser")
            }
            checkMotion()
        } catch (failure: Exception) {
            motion.stopMotion(retry = false)
            throw failure
        } finally {
            active.compareAndSet(motion, null)
        }
    }
}

/** A global STOP already installed a pause. Only a focuser-only stop needs a prompt. */
internal fun sequenceAutofocusInterruption(
    cause: CancellationException,
    parentActive: Boolean,
    mountStopped: Boolean,
    message: () -> String
): Exception = when {
    !parentActive || cause is SequenceInstructionSkipped -> cause
    mountStopped -> MountMotionStopped()
    else -> DeviceUnavailable(message())
}
