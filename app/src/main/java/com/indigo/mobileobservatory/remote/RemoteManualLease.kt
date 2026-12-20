package com.indigo.mobileobservatory.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Main-thread only. No heartbeat or further request is needed to end an unattended hold. */
internal class RemoteManualLease(
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
    private val release: (String) -> Unit
) {
    private data class Hold(val owner: String, val epoch: Long, val deadline: Long)
    private var hold: Hold? = null
    private var timeout: Job? = null

    // HTTP requests can arrive out of order. A release must also retire an in-flight start.
    private val retired = linkedSetOf<Pair<Long, String>>()
    val active get() = hold != null

    fun start(owner: String, epoch: Long, durationMs: Long, begin: () -> Unit) {
        expireIfDue()
        require(!active) { "mount already moving" }
        require((epoch to owner) !in retired) { "mount hold already ended" }
        begin()
        arm(owner, epoch, durationMs)
    }

    fun renew(owner: String, epoch: Long, durationMs: Long) {
        expireIfDue()
        val current = hold
        require(current != null && current.owner == owner && current.epoch == epoch) {
            "mount lease is not active"
        }
        arm(owner, epoch, durationMs)
    }

    private fun arm(owner: String, epoch: Long, durationMs: Long) {
        timeout?.cancel()
        val next = Hold(owner, epoch, nowMs() + durationMs)
        hold = next
        timeout = scope.launch {
            delay(durationMs)
            if (hold === next) stop()
        }
    }

    private fun expireIfDue() {
        // A delayed main-thread watchdog must not let a queued late renew revive the motor.
        if (hold?.let { nowMs() >= it.deadline } == true) stop()
    }

    fun stop(owner: String? = null, epoch: Long? = null) {
        if (owner != null && epoch != null) retire(owner, epoch)
        val current = hold ?: return
        if (owner != null && owner != current.owner || epoch != null && epoch != current.epoch) return
        hold = null
        timeout?.cancel()
        timeout = null
        retire(current.owner, current.epoch)
        release(current.owner)
    }

    private fun retire(owner: String, epoch: Long) {
        retired.add(epoch to owner)
        if (retired.size > 128) retired.remove(retired.first())
    }
}
