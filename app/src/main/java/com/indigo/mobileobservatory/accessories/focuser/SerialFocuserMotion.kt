package com.indigo.mobileobservatory.accessories.focuser

import com.indigo.mobileobservatory.camera.toupcam.EAFInfo

/**
 * Serial devices accept absolute destinations. Resolve relative clicks only after
 * dequeue, against the last accepted destination until an idle poll reconciles it.
 * Both the poll and the command callback hold the adapter's transport lock.
 */
internal class SerialFocuserMotion(
    private val queue: FocuserCommandQueue,
    private val info: () -> EAFInfo?,
    private val position: () -> Int,
    private val send: (target: Int, valid: () -> Boolean, onWritten: () -> Unit) -> Boolean
) {
    private class Jog(val steps: Int, val valid: () -> Boolean)
    private var afterHalt: MutableList<Jog>? = null
    private var pendingTarget = 0
    private var pendingValid: (() -> Boolean)? = null
    var revision = 0L
        private set

    fun reset() {
        afterHalt = null
        pendingValid = null
        revision++
    }

    // A stop request does not report where the motor actually came to rest.
    // Let the regular poll establish that position without delaying STOP with extra reads.
    fun haltRequested() {
        reset()
        afterHalt = mutableListOf()
    }

    fun idlePositionReceived() {
        queue.observedIdle()
        val waiting = afterHalt
        reset()
        waiting?.forEach { jog ->
            if (jog.valid()) execute(jog.steps, relative = true, valid = jog.valid)
        }
    }

    fun move(value: Int, relative: Boolean, current: () -> Boolean) {
        queue.submit(FocuserCommandQueue.Kind.MOVE, allowed = current) { valid ->
            val waiting = afterHalt
            if (relative && waiting != null) {
                waiting.add(Jog(value, valid))
            } else {
                execute(value, relative, valid)
            }
        }
    }

    private fun execute(value: Int, relative: Boolean, valid: () -> Boolean) {
        val limits = info() ?: return
        val base = when {
            !relative -> 0
            pendingValid?.invoke() == true -> pendingTarget
            else -> position()
        }
        val target = (base.toLong() + value)
            .coerceIn(limits.minPosition.toLong(), limits.maxPosition.toLong()).toInt()
        if (!valid()) return
        val confirmed = send(target, valid) {
            // Ownership starts at the physical write, even if the reply is lost or
            // the grant expired during write(). Never claim a move skipped before it.
            queue.motionSent(valid)
            // Invalidate old jogs and any idle poll started before this write.
            reset()
        }
        if (confirmed) {
            pendingTarget = target
            pendingValid = valid
        }
    }
}
