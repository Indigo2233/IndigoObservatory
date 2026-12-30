package com.indigo.mobileobservatory.guide

import com.indigo.mobileobservatory.mount.MountDirection
import kotlinx.coroutines.*

/** One calibration/correction task owns mount pulses until physical stop cleanup has finished. */
class GuideTaskRunner(
    private val scope: CoroutineScope,
    private val startPulse: suspend (MountDirection, Int) -> Unit,
    private val stopPulse: suspend (MountDirection) -> Unit
) {
    private val lock = Any()
    private var job: Job? = null
    private var stopFailure: Throwable? = null
    val busy: Boolean get() = synchronized(lock) { job?.isCompleted == false }

    fun launch(block: suspend GuideTaskRunner.() -> Unit): Boolean {
        val next = synchronized(lock) {
            if (job?.isCompleted == false) return false
            stopFailure = null
            scope.launch(start = CoroutineStart.LAZY) { block() }.also { job = it }
        }
        next.start()
        return true
    }
    /** Called under the VM admission lock. A rejected start never borrows the previous task. */
    internal fun launchedTask(start: () -> Unit): Job? {
        val previous = synchronized(lock) { job }
        start()
        return synchronized(lock) { job?.takeUnless { it === previous } }
    }

    internal fun ownsTask(task: Job): Boolean = synchronized(lock) { job === task }

    /** Capture the task under the admission lock. A later join must never cancel a replacement. */
    internal fun activeTask(): Job? = synchronized(lock) { job?.takeUnless { it.isCompleted } }

    fun cancel() { synchronized(lock) { job }?.cancel() }

    /** Admission is already closed by the caller. Keep it closed until the SDK stop and
     * preview restart have both returned, including when STOP cancels the borrower. */
    suspend fun cancelAndJoin() {
        // A completed job may belong to a previous mount connection. Persistent stop
        // uncertainty is owned by MountModule and checked against that connection.
        val active = synchronized(lock) { job?.takeUnless { it.isCompleted } } ?: return
        withContext(NonCancellable) { active.cancelAndJoin() }
        currentCoroutineContext().ensureActive()
        synchronized(lock) { stopFailure.takeIf { job === active } }?.let { throw IllegalStateException(it.message, it) }
    }
    suspend fun pulse(direction: MountDirection, durationMs: Int, onStarted: () -> Unit = {}) {
        require(durationMs in 1..5000)
        currentCoroutineContext().ensureActive()
        try {
            startPulse(direction, durationMs)
            onStarted()
            currentCoroutineContext().ensureActive()
            delay(durationMs.toLong())
        } finally {
            withContext(NonCancellable) {
                try { stopPulse(direction) }
                catch (failure: Throwable) {
                    synchronized(lock) { stopFailure = failure }
                    throw failure
                }
            }
        }
    }
}
