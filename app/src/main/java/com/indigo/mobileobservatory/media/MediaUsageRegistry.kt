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
        var leases = 0     // guarded by entries
        var pathLeases = 0 // a player can edit individual frames of the open directory

        fun protects(path: String) =
            (leases > 0 && intersects(key, path)) ||
                (pathLeases > 0 && (path == key || key.startsWith(path + File.separator)))
    }

    private val entries = mutableMapOf<String, Entry>()

    // Publish reservations under the same monitor as leases. Holding only a directory's
    // per-path lock cannot exclude a reader opening a previously unseen member.
    private val mutations = mutableMapOf<String, Thread>()

    private fun intersects(first: String, second: String): Boolean =
        first == second || first.startsWith(second + File.separator) || second.startsWith(first + File.separator)

    private fun <T> reserve(keys: Set<String>, busy: T, action: () -> T): T {
        val added = synchronized(entries) {
            val owner = Thread.currentThread()
            if (mutations.any { (root, thread) -> thread !== owner && keys.any { intersects(root, it) } } ||
                entries.values.any { entry ->
                    (entry.leases > 0 || entry.pathLeases > 0) && keys.any(entry::protects)
                }
            ) return busy
            keys.filterNot { it in mutations }.also { roots -> roots.forEach { mutations[it] = owner } }
        }
        return try {
            if (hasOpenDescriptor(keys)) busy else action()
        } finally {
            synchronized(entries) { added.forEach { mutations.remove(it) } }
        }
    }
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

    fun acquire(file: File, waitForExclusive: Boolean = true): AutoCloseable =
        acquirePath(file, waitForExclusive, pathOnly = false)

    /** Keep the recording itself present without preventing per-frame edits.
     * Exports and other read-only users retain the full subtree via acquire. */
    internal fun acquireForEditing(file: File) = acquirePath(file, waitForExclusive = false, pathOnly = true)

    private fun acquirePath(file: File, waitForExclusive: Boolean, pathOnly: Boolean): AutoCloseable = withEntry(file) { entry ->
        if (waitForExclusive) entry.lock.lock()
        else check(entry.lock.tryLock()) { "Media path is being changed." }
        try {
            registerLease(file, entry, pathOnly)
        } finally {
            entry.lock.unlock()
        }
    }

    internal fun acquireInterruptibly(file: File, pathOnly: Boolean = false, checkActive: () -> Unit): AutoCloseable = withEntry(file) { entry ->
        entry.lock.lockInterruptibly()
        try {
            checkActive()
            registerLease(file, entry, pathOnly)
        } finally {
            entry.lock.unlock()
        }
    }

    private fun registerLease(file: File, entry: Entry, pathOnly: Boolean): AutoCloseable {
        require(file.exists()) { "Media path is no longer available." }
        val lease = Lease(entry, pathOnly)
        synchronized(entries) {
            check(mutations.keys.none { intersects(it, entry.key) }) { "Media directory is being changed." }
            entry.references++
            if (pathOnly) entry.pathLeases++ else entry.leases++
        }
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
            reserve(setOf(entry.key), ExclusiveAccessResult.BUSY) {
                if (action()) ExclusiveAccessResult.SUCCESS else ExclusiveAccessResult.FAILED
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
            }
            reserve(keys.toHashSet(), false, action)
        } finally {
            acquired.asReversed().forEach {
                it.lock.unlock()
                release(it)
            }
        }
    }

    private fun hasUsage(entry: Entry): Boolean =
        synchronized(entries) {
            entries.values.any { it.protects(entry.key) } ||
                mutations.any { (path, owner) -> owner !== Thread.currentThread() && intersects(entry.key, path) }
        } || hasOpenDescriptor(setOf(entry.key))

    private fun hasOpenDescriptor(keys: Set<String>): Boolean {
        if (keys.isEmpty()) return false
        val descriptors = File("/proc/self/fd").listFiles() ?: return false
        return descriptors.any { descriptor ->
            val target = runCatching {
                Files.readSymbolicLink(descriptor.toPath()).toString()
                    .removeSuffix(" (deleted)")
            }.getOrNull() ?: return@any false
            if (!target.startsWith(File.separator)) return@any false
            val path = identity(File(target))
            keys.any { path == it || path.startsWith(it + File.separator) }
        }
    }

    private fun identity(file: File): String =
        runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)

    private class Lease(private val entry: Entry, private val pathOnly: Boolean) : AutoCloseable {
        private val closed = AtomicBoolean()

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            entry.lock.lock()
            try {
                synchronized(entries) { if (pathOnly) entry.pathLeases-- else entry.leases-- }
            } finally {
                entry.lock.unlock()
                release(entry)
            }
        }
    }
}
