package com.indigo.mobileobservatory.remote

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLatestFrameSlotTest {
    @Test
    fun clearingStackDuringAsyncEncodePreventsOldFramePublication() {
        val latestSlot = RemoteLatestFrameSlot<ByteArray>()
        val oldFrame = byteArrayOf(1, 2, 3)
        latestSlot.set(oldFrame)
        val snapshot = checkNotNull(latestSlot.snapshot())
        val frameSlot = AtomicReference<EncodedRemoteFrame?>(null)
        val encodeStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val published = AtomicBoolean(false)

        val encoder = Thread {
            encodeStarted.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            published.set(
                publishEncodedFrameIfLatest(
                    latestSlot,
                    snapshot,
                    frameSlot,
                    sequence = 17L,
                    capturedAtMs = 1_000L,
                    bytes = byteArrayOf(9, 8, 7)
                )
            )
        }
        encoder.start()
        assertTrue(encodeStarted.await(5, TimeUnit.SECONDS))

        // The stack preview was cleared while JPEG encoding was still in flight.
        latestSlot.clear()
        frameSlot.set(null)
        release.countDown()
        encoder.join(5_000L)

        assertFalse(encoder.isAlive)
        assertFalse(published.get())
        assertNull(latestSlot.get())
        assertNull(frameSlot.get())

        val next = byteArrayOf(4, 5, 6)
        latestSlot.set(next)
        val nextSnapshot = checkNotNull(latestSlot.snapshot())
        assertTrue(
            publishEncodedFrameIfLatest(
                latestSlot,
                nextSnapshot,
                frameSlot,
                sequence = 18L,
                capturedAtMs = 2_000L,
                bytes = byteArrayOf(6, 5, 4)
            )
        )
        assertEquals(18L, frameSlot.get()?.sequence)
    }

    @Test
    fun replacingLatestFrameInvalidatesOlderInFlightSnapshot() {
        val latestSlot = RemoteLatestFrameSlot<ByteArray>()
        latestSlot.set(byteArrayOf(1))
        val oldSnapshot = checkNotNull(latestSlot.snapshot())
        val replacement = byteArrayOf(2)
        latestSlot.set(replacement)
        val frameSlot = AtomicReference<EncodedRemoteFrame?>(null)

        assertFalse(latestSlot.isCurrent(oldSnapshot))
        assertFalse(
            publishEncodedFrameIfLatest(
                latestSlot,
                oldSnapshot,
                frameSlot,
                sequence = 5L,
                capturedAtMs = 1_000L,
                bytes = byteArrayOf(9)
            )
        )
        assertNull(frameSlot.get())

        val currentSnapshot = checkNotNull(latestSlot.snapshot())
        assertTrue(latestSlot.isCurrent(currentSnapshot))
        assertTrue(
            publishEncodedFrameIfLatest(
                latestSlot,
                currentSnapshot,
                frameSlot,
                sequence = 6L,
                capturedAtMs = 2_000L,
                bytes = byteArrayOf(8)
            )
        )
        assertEquals(6L, frameSlot.get()?.sequence)
    }
}
