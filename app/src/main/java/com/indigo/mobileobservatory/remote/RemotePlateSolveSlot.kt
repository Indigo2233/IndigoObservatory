package com.indigo.mobileobservatory.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Start and release on the Host dispatcher. Status may be read from HTTP threads.
 * Drop ownership immediately at revocation, but serialize camera cleanup even
 * when several grants change while a cancelled exposure is still unwinding.
 */
internal class RemotePlateSolveSlot<S>(
    private val scope: CoroutineScope,
    private val busyMessage: String = "A plate solve is still in progress"
) {
    private class Entry<S>(val epoch: Long, @Volatile var state: S)

    @Volatile private var current: Entry<S>? = null
    private var tail: Job? = null
    // A middle job can be cancelled before its body ever runs. Joining only
    // that job would let the next grant race the first camera's cleanup.
    private val acquisition = Mutex()

    // All sessions observe the global epoch, including viewers and passive control tabs.
    fun state(request: RemoteRequestContext): S? {
        val entry = current ?: return null
        if (request.role != RemoteSessionRole.CONTROL || !request.control.isController) return null
        if (entry.epoch != request.control.epoch || !request.checkControl()) return null
        return entry.state
    }

    fun release(epoch: Long? = null) {
        if (epoch != null && current?.epoch != epoch) return
        current = null
        tail?.cancel()
    }

    fun start(
        request: RemoteRequestContext,
        initial: S,
        replace: Boolean,
        solve: suspend () -> S,
        onFailure: (Throwable) -> S,
        onAccepted: (S) -> Unit = {}
    ) {
        check(request.checkControl()) { "control authority changed" }
        val previous = tail
        val entry = Entry(request.control.epoch, initial)
        check(replace || current?.epoch != entry.epoch || previous?.isCompleted != false) {
            busyMessage
        }
        current = entry
        previous?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            acquisition.withLock {
                if (!isActive || current !== entry || !request.checkControl()) return@launch
                val result = try {
                    solve()
                } catch (failure: Exception) {
                    if (isActive && current === entry && request.checkControl()) entry.state = onFailure(failure)
                    if (failure is CancellationException) throw failure
                    return@launch
                }
                // Some native solves complete after cancellation. Re-check the
                // actual grant, even if its loss notification is still queued.
                if (!isActive || current !== entry || !request.checkControl()) return@launch
                entry.state = result
                onAccepted(result)
            }
        }
        tail = job
        job.start()
    }
}

/** A returned temporary file needs an owner even when the old camera ignored cancellation. */
internal suspend fun RemoteFileRepository.registerSolveCapture(
    request: RemoteRequestContext,
    file: java.io.File
): RemoteFileRepository.Entry {
    try {
        currentCoroutineContext().ensureActive()
        check(request.checkControl()) { "control authority changed" }
        return checkNotNull(registerTransient(file, scope = "solve")) { "captured FITS is unavailable" }
    } catch (failure: Exception) {
        file.delete()
        throw failure
    }
}
