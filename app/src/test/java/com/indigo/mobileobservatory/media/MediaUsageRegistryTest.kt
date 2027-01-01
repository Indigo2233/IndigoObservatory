package com.indigo.mobileobservatory.media

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaUsageRegistryTest {
    @get:Rule val temp = TemporaryFolder()

    // Check only the keys owned by this test. Do not expose mutable process leases for diagnostics.
    @Test fun directoryAndMembersExcludeEachOtherButNotSimilarNames() {
        val root = temp.newFolder("seq")
        val frame = root.resolve("frame.fits").apply { writeText("pixels") }
        val sibling = temp.newFolder("seq-other")
        MediaUsageRegistry.acquire(frame).use {
            assertTrue(MediaUsageRegistry.isInUse(root))
            assertFalse(MediaUsageRegistry.withExclusiveMedia(listOf(root)) { true })
            assertTrue(MediaUsageRegistry.withExclusiveMedia(listOf(sibling)) { true })
        }
        assertTrue(MediaUsageRegistry.withExclusiveMedia(listOf(root)) {
            assertThrows(IllegalStateException::class.java) { MediaUsageRegistry.acquire(frame) }
            true
        })
        assertEquals(0, retainedPaths())
    }

    @Test fun editingAnOpenRecordingProtectsItsDirectoryButAllowsIndividualFrameEdits() {
        val root = temp.newFolder("recording")
        val frame = root.resolve("frame.fits").apply { writeText("image") }
        MediaUsageRegistry.acquireInterruptibly(root, pathOnly = true) {}.use {
            MediaUsageRegistry.acquireForEditing(root).use {
                assertFalse(MediaUsageRegistry.withExclusiveMedia(listOf(root)) { true })
                assertFalse(MediaUsageRegistry.withExclusiveMedia(listOf(root.parentFile)) { true })
                MediaUsageRegistry.acquire(root).use {
                    assertFalse(MediaUsageRegistry.withExclusiveMedia(listOf(frame)) { true })
                }
                MediaUsageRegistry.acquire(frame).use {
                    assertFalse(MediaUsageRegistry.withExclusiveMedia(listOf(frame)) { true })
                }
                assertTrue(MediaUsageRegistry.withExclusiveMedia(listOf(frame)) { true })
            }
        }
        assertEquals(0, retainedPaths())
    }

    private fun retainedPaths(): Int {
        val index = MediaUsageRegistry::class.java.getDeclaredField("entries")
            .apply { isAccessible = true }.get(MediaUsageRegistry) as Map<*, *>
        val prefix = temp.root.canonicalPath + File.separator
        return synchronized(index) { index.keys.count { it.toString().startsWith(prefix) } }
    }

    @Test fun sequenceAndPreviewLeasesAreReclaimedOnCloseAndOnFailure() {
        repeat(300) { i ->
            val file = temp.newFile("frame-$i.fits")
            val first = MediaUsageRegistry.acquire(file)
            MediaUsageRegistry.acquire(listOf(file, File(temp.root, "./frame-$i.fits"))).use {
                first.close()
                first.close()
                assertTrue(MediaUsageRegistry.isInUse(file))
                assertEquals(1, retainedPaths())
            }
        }
        val missing = File(temp.root, "missing.fits")
        assertTrue(runCatching { MediaUsageRegistry.acquire(missing) }.isFailure)
        assertTrue(runCatching {
            MediaUsageRegistry.acquireInterruptibly(temp.newFile("late")) { error("cancelled") }
        }.isFailure)
        assertEquals(0, retainedPaths())
    }

    @Test fun interruptedWaiterAndFailedBulkLockDoNotReleaseAnActiveExclusiveOwner() {
        val free = temp.newFile("1.fits")
        val held = temp.newFile("2.fits")
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val owner = FutureTask {
            MediaUsageRegistry.withExclusiveAccess(held) {
                entered.countDown()
                finish.await(10, TimeUnit.SECONDS)
            }
        }
        thread(isDaemon = true) { owner.run() }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val interrupted = FutureTask {
                runCatching { MediaUsageRegistry.acquireInterruptibly(held) {}.close() }.exceptionOrNull()
            }
            val waiter = thread(isDaemon = true) { interrupted.run() }
            waiter.interrupt()
            assertTrue(interrupted.get(5, TimeUnit.SECONDS) is InterruptedException)
            assertFalse(MediaUsageRegistry.withExclusiveMedia(listOf(free, held)) { error("busy") })
            assertTrue(runCatching { MediaUsageRegistry.acquire(held, waitForExclusive = false) }.isFailure)
            assertEquals(1, retainedPaths())
        } finally {
            finish.countDown()
        }
        assertEquals(ExclusiveAccessResult.SUCCESS, owner.get(5, TimeUnit.SECONDS))
        assertTrue(MediaUsageRegistry.withExclusiveMedia(listOf(held, free)) { true })
        assertEquals(0, retainedPaths())
    }
}
