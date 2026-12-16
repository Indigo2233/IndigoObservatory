package com.indigo.mobileobservatory.stacking

import java.lang.ref.PhantomReference
import java.lang.ref.ReferenceQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Automatic native-handle cleanup that works below API 33.
 *
 * The action must not reference [owner]. Explicit [Cleanable.clean] calls remove the
 * phantom reference immediately. The GC path is a fallback for callers that omit close().
 */
internal object NativeCleaner {
    private val queue = ReferenceQueue<Any>()
    private val references = ConcurrentHashMap.newKeySet<ReferenceAction>()
    private val worker = Thread(::drain, "native-cleaner").apply {
        isDaemon = true
        start()
    }

    fun register(owner: Any, handle: AtomicLong, release: (Long) -> Unit): Cleanable {
        val reference = ReferenceAction(owner, queue, handle, release)
        references.add(reference)
        return reference
    }

    internal fun interface Cleanable {
        fun clean()
    }

    private fun drain() {
        while (true) {
            val reference = queue.remove() as ReferenceAction
            reference.run()
        }
    }

    private class ReferenceAction(
        owner: Any,
        queue: ReferenceQueue<Any>,
        private val handle: AtomicLong,
        private val release: (Long) -> Unit
    ) : PhantomReference<Any>(owner, queue), Cleanable {
        private val active = java.util.concurrent.atomic.AtomicBoolean(true)

        override fun clean() {
            run()
        }

        fun run() {
            if (!active.getAndSet(false)) return
            references.remove(this)
            clear()
            val value = handle.getAndSet(0L)
            if (value != 0L) runCatching { release(value) }
        }
    }
}
