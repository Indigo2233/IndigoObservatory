package com.indigo.mobileobservatory.accessories.focuser

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** USB broadcasts and automatic serial probing can race. Use the open job
 * itself as the generation token. Only the current one may activate a driver
 * or publish an error. No USB I/O runs under this monitor.
 */
internal class FocuserConnectJobs(
    private val scope: CoroutineScope,
    private val main: CoroutineDispatcher? = null,
    private val detach: (Int) -> Unit
) {
    @Volatile var deviceId: Int? = null
        private set
    private var job: Job? = null

    @Synchronized
    fun cancel(device: Int? = null) {
        val pending = deviceId ?: return
        if (device != null && pending != device) return
        val old = job
        job = null
        deviceId = null
        old?.cancel()
        detach(pending)
    }

    fun <T> start(device: Int, open: suspend CoroutineScope.() -> T, activate: (T) -> Unit) {
        val attempt = scope.launch(start = CoroutineStart.LAZY) {
            val token = coroutineContext.job
            try {
                val opened = open()
                withContext(main ?: Dispatchers.Main.immediate) {
                    synchronized(this@FocuserConnectJobs) {
                        if (job === token && isActive) {
                            job = null
                            deviceId = null
                            activate(opened)
                        }
                    }
                }
            } finally {
                synchronized(this@FocuserConnectJobs) { if (job === token) cancel() }
            }
        }
        synchronized(this) {
            cancel()
            deviceId = device
            job = attempt
        }
        attempt.start()
    }
}
