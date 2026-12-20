package com.indigo.mobileobservatory.remote

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteManualLeaseTest {
    @Test fun startsRenewsAndStopsIndependentlyOfNetworkOrHeartbeat() = runTest {
        val events = mutableListOf<String>()
        val lease = RemoteManualLease(this, { testScheduler.currentTime }) { events += "stop:$it" }
        lease.start("east", 7, 900) { events += "start" }
        repeat(5) {
            advanceTimeBy(350)
            lease.renew("east", 7, 900)
        }
        advanceTimeBy(899)
        assertTrue(lease.active)
        assertEquals(listOf("start"), events)
        advanceTimeBy(1)
        runCurrent()
        assertFalse(lease.active)
        assertEquals(listOf("start", "stop:east"), events)
        assertTrue(runCatching { lease.renew("east", 7, 900) }.isFailure)
        assertTrue(runCatching { lease.start("east", 7, 900) { events += "late" } }.isFailure)
        lease.stop()
        assertEquals(2, events.size)
    }

    @Test fun lateRenewWhileMainThreadIsDelayedReleasesWithoutWaitingForWatchdog() = runTest {
        var clock = 1000L
        var stopped = false
        val lease = RemoteManualLease(this, { clock }) { stopped = true }
        lease.start("north", 12, 500) {}
        clock += 501
        assertTrue(runCatching { lease.renew("north", 12, 500) }.isFailure)
        assertTrue(stopped)
        assertFalse(lease.active)
    }

    @Test fun controlEpochAndPointerOwnerAreIndependentReleaseGuards() = runTest {
        val stopped = mutableListOf<String>()
        val lease = RemoteManualLease(this, { testScheduler.currentTime }) { stopped += it }
        lease.stop("late", 15)
        assertTrue(runCatching { lease.start("late", 15, 500) {} }.isFailure)
        lease.start("west", 15, 500) {}
        lease.stop("other", 15)
        lease.stop(epoch = 14)
        assertTrue(runCatching { lease.renew("west", 16, 500) }.isFailure)
        assertTrue(runCatching { lease.renew("other", 15, 500) }.isFailure)
        assertTrue(lease.active)
        lease.stop(epoch = 15)
        lease.start("west", 16, 500) {}
        lease.stop("west", 15)
        assertTrue(lease.active)
        lease.stop("west", 16)
        advanceTimeBy(1000)
        assertEquals(listOf("west", "west"), stopped)
    }
}
