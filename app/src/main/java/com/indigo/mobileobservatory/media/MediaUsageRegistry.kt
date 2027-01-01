package com.indigo.mobileobservatory.media

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock

enum class ExclusiveAccessResult {
    BUSY,
    SUCCESS,
    FAILED
}

/** Process-wide file leases plus open-descriptor detection for destructive media maintenance. */
object MediaUsageRegistry {
    const val SHARE_GRACE_MS = 15L * 60L * 1000L

    // Retain the entry *before* touching its lock, including when waiting for an exclusive move.
    // The last waiter, owner or lease releases it. A long sequence must not retain every path.
    private class Entry(val key: String) {
        val lock = ReentrantLock()
        var references = 0 // guarded by entries
        var leases = 0     // guarded by lock
    }

    private val entries = mutableMapOf<String, Entry>()
    private fun retain(key: String) = synchronized(entries) {
        entries.getOrPut(key) { Entry(key) }.also { it.references++ }
    }

    private fun release(entry: Entry) {
        synchronized(entries) {
            if (--entry.references == 0) entries.remove(entry.key)
        }
    }

    private inline fun <T> withEntry(file: File, action: (Entry) -> T): T {
        val entry = retain(identity(file))
        return try {
            action(entry)
        } finally {
            release(entry)
        }
    }

    private val releaseExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "media-share-lease-release").apply { isDaemon = true }
    }

    fun acquire(file: File, waitForExclusive: Boolean = true): AutoCloseable = withEntry(file) { entry ->
        if (waitForExclusive) entry.lock.lock()
        else check(entry.lock.tryLock()) { "Media path is being changed." }
        try {
            registerLease(file, entry)
        } finally {
            entry.lock.unlock()
        }
    }

    internal fun acquireInterruptibly(file: File, checkActive: () -> Unit): AutoCloseable = withEntry(file) { entry ->
        entry.lock.lockInterruptibly()
        try {
            checkActive()
            registerLease(file, entry)
        } finally {
            entry.lock.unlock()
        }
    }

    private fun registerLease(file: File, entry: Entry): AutoCloseable {
        require(file.exists()) { "Media path is no longer available." }
        val lease = Lease(entry)
        synchronized(entries) { entry.references++ }
        entry.leases++
        return lease
    }

    fun acquire(files: Collection<File>, waitForExclusive: Boolean = true): AutoCloseable {
        val acquired = mutableListOf<AutoCloseable>()
        return try {
            files.distinctBy(::identity).sortedBy(::identity).forEach {
                acquired += acquire(it, waitForExclusive)
            }
            AutoCloseable { acquired.asReversed().forEach(AutoCloseable::close) }
        } catch (error: Throwable) {
            acquired.asReversed().forEach(AutoCloseable::close)
            throw error
        }
    }

    fun releaseAfter(lease: AutoCloseable, delayMs: Long) {
        releaseExecutor.schedule(
            { lease.close() },
            delayMs.coerceAtLeast(0L),
            TimeUnit.MILLISECONDS
        )
    }

    fun isInUse(file: File): Boolean = withEntry(file) { entry ->
        entry.lock.lock()
        try {
            hasUsage(entry)
        } finally {
            entry.lock.unlock()
        }
    }

    /** A directory mutation also affects a protected member, and vice versa. Fail closed
     * if storage is changing and the paths cannot be resolved. Called on the I/O thread. */
    internal fun overlaps(file: File, guarded: Collection<File>): Boolean {
        if (guarded.isEmpty()) return false
        return runCatching {
            val candidate = file.canonicalFile.toPath()
            guarded.any {
                val root = it.canonicalFile.toPath()
                candidate.startsWith(root) || root.startsWith(candidate)
            }
        }.getOrDefault(true)
    }

    fun withExclusiveAccess(
        file: File,
        action: () -> Boolean
    ): ExclusiveAccessResult = withEntry(file) { entry ->
        entry.lock.lock()
        try {
            when {
                hasUsage(entry) -> ExclusiveAccessResult.BUSY
                action() -> ExclusiveAccessResult.SUCCESS
                else -> ExclusiveAccessResult.FAILED
            }
        } finally {
            entry.lock.unlock()
        }
    }

    internal fun withExclusiveMedia(files: Collection<File>, action: () -> Boolean): Boolean {
        val keys = files.map(::identity).distinct().sorted()
        val acquired = ArrayList<Entry>(keys.size)
        return try {
            for (key in keys) {
                val entry = retain(key)
                if (!entry.lock.tryLock()) {
                    release(entry)
                    return false
                }
                acquired += entry
                if (entry.leases > 0) return false
            }
            // Scan process descriptors once even when many dependent images are renamed.
            if (hasOpenDescriptor(keys.toHashSet())) return false
            action()
        } finally {
            acquired.asReversed().forEach {
                it.lock.unlock()
                release(it)
            }
        }
    }

    private fun hasUsage(entry: Entry): Boolean =
        entry.leases > 0 || hasOpenDescriptor(setOf(entry.key))

    private fun hasOpenDescriptor(keys: Set<String>): Boolean {
        if (keys.isEmpty()) return false
        val descriptors = File("/proc/self/fd").listFiles() ?: return false
        return descriptors.any { descriptor ->
            val target = runCatching {
                Files.readSymbolicLink(descriptor.toPath()).toString()
                    .removeSuffix(" (deleted)")
            }.getOrNull() ?: return@any false
            runCatching { identity(File(target)) in keys }.getOrDefault(false)
        }
    }

    private fun identity(file: File): String =
        runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)

    private class Lease(private val entry: Entry) : AutoCloseable {
        private val closed = AtomicBoolean()

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            entry.lock.lock()
            try {
                entry.leases--
            } finally {
                entry.lock.unlock()
                release(entry)
            }
        }
    }
}
