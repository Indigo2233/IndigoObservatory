package com.indigo.mobileobservatory.remote

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLatestFrameSlotTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun oneEncoderKeepsTheLastStillAndDropsTheOldSessionEvenIfNullIsConflated() = runTest {
        val stream = MutableStateFlow<String?>("first")
        var demanded = false
        var epoch = 0L
        var sequence = 0L
        val encoded = mutableListOf<String>()
        val channel = RemoteFrameChannel<String>("main") { testScheduler.currentTime }
        backgroundScope.launch {
            channel.collect(stream, { epoch }, { RemoteFrameEncodingPolicy.plan(0, demanded, false) }, { ++sequence }) {
                encoded.add(it)
                it.toByteArray()
            }
        }
        testScheduler.runCurrent()
        assertTrue(encoded.isEmpty())
        demanded = true
        channel.request()
        testScheduler.runCurrent()
        assertEquals(1L, channel.frame(epoch)?.sequence)
        stream.value = "second"
        testScheduler.runCurrent()
        stream.value = "last"
        testScheduler.advanceTimeBy(500)
        testScheduler.runCurrent()
        assertEquals(listOf("first", "last"), encoded)
        assertEquals(2L, channel.frame(epoch)?.sequence)

        stream.value = null
        epoch++
        stream.value = "reconnected"
        assertNull(channel.frame(epoch))
        testScheduler.runCurrent()
        assertEquals(3L, channel.frame(epoch)?.sequence)
        assertEquals(listOf("first", "last", "reconnected"), encoded)
        stream.value = null
        testScheduler.runCurrent()
        assertNull(channel.frame(epoch))
        assertNull(channel.snapshot())
    }

    @Test fun everySourceDropsEncodedBytesAndRejectsLatePublicationOnDisconnect() {
        val plan = RemoteFrameEncodingPolicy.plan(0, previewDemand = true, liveDemand = false)
        for (kind in listOf("main", "guide", "stack")) {
            var clock = 0L
            val channel = RemoteFrameChannel<Int>(kind) { clock }
            channel.update(1)
            channel.encode(checkNotNull(channel.snapshot()), 1, plan) { byteArrayOf(1) }
            assertEquals(1L, channel.frame()?.sequence)
            clock += 1_000L
            channel.update(2)
            val second = checkNotNull(channel.snapshot())
            var cleared = false
            channel.encode(second, 2, plan) {
                channel.update(null)
                cleared = channel.frame() == null && channel.snapshot() == null
                byteArrayOf(2)
            }
            assertTrue(cleared)
            assertNull(channel.frame())
            channel.update(3)
            channel.encode(checkNotNull(channel.snapshot()), 3, plan) { byteArrayOf(3) }
            assertEquals(3L, channel.frame()?.sequence)
        }
    }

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
