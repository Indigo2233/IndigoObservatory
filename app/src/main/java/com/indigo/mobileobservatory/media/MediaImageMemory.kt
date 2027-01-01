package com.indigo.mobileobservatory.media

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.Process

/** Java sample buffers and native bitmap pixels have separate admission checks (Android 8+). */
object MediaImageMemory {
    @Volatile private var manager: ActivityManager? = null
    fun configure(context: Context) { manager = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager }

    internal fun hasHeapRoom(bytes: Long): Boolean {
        val runtime = Runtime.getRuntime()
        return admitted(bytes, 0, runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory()), null)
    }

    fun check(managedBytes: Long = 0, nativeBytes: Long = 0) {
        val runtime = Runtime.getRuntime()
        val heapFree = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
        val system = manager?.let { ActivityManager.MemoryInfo().also(it::getMemoryInfo) }
        // Allocated native heap is already reflected in availMem. Compare it to
        // a separate process allowance instead of charging the same bytes twice.
        val nativeLimit = system?.totalMem?.takeIf { nativeBytes > 0 && it > 0 }?.let {
            val share = it / 2
            if (Process.is64Bit()) share else minOf(share, 1L shl 30)
        }
        require(admitted(managedBytes, nativeBytes, heapFree, system?.availMem,
            system?.threshold ?: 0, nativeLimit,
            if (nativeLimit != null) Debug.getNativeHeapAllocatedSize() else 0L)) { "memory_budget" }
    }

    internal fun admitted(
        managed: Long, native: Long, heapFree: Long, systemFree: Long?, reserve: Long = 0,
        nativeLimit: Long? = null, nativeAllocated: Long = 0
    ): Boolean {
        if (managed < 0 || native < 0 || native > Long.MAX_VALUE - managed || managed > heapFree * .85) return false
        if (native > 0 && nativeLimit != null && (nativeAllocated < 0 || nativeAllocated > nativeLimit ||
                native > nativeLimit - nativeAllocated)) return false
        // A missing system reading never substitutes the ART heap limit for native memory.
        return systemFree == null || systemFree > reserve && managed + native <=
            minOf((systemFree * .65).toLong(), systemFree - reserve)
    }
}
