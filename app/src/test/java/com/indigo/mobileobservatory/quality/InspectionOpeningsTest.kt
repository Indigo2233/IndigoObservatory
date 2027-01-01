package com.indigo.mobileobservatory.quality

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InspectionOpeningsTest {
    @Test fun onlyTheMatchingEpochAndRequestCanInterruptWork() = runTest {
        for (prefix in listOf("pin", "review")) {
            val guard = InspectionOpenings(prefix) { _, _ -> error("No key issued") }
            val pending = launch(start = CoroutineStart.UNDISPATCHED) {
                guard.open(7, "$prefix-a") { awaitCancellation() }
            }
            guard.cancel(6, "$prefix-a")
            guard.cancel(7, "$prefix-b")
            guard.revoke(6)
            assertTrue(pending.isActive)
            guard.cancel(7, "$prefix-a")
            pending.join()
            assertTrue(pending.isCancelled)
            val next = launch(start = CoroutineStart.UNDISPATCHED) {
                guard.open(8, "$prefix-a") { awaitCancellation() }
            }
            guard.revoke(8)
            next.join()
            assertTrue(next.isCancelled)
        }
    }

    @Test fun cancellationCanOvertakeTheRequestOrRaceKeyPublication() = runTest {
        val released = mutableListOf<String>()
        val guard = InspectionOpenings("pin") { _, key -> released.add(key) }
        guard.cancel(7, "pin-a")
        val failure = runCatching { guard.open(7, "pin-a") { error("Already closed") } }.exceptionOrNull()
        assertTrue(failure is CancellationException)

        val pending = launch(start = CoroutineStart.UNDISPATCHED) {
            guard.open(7, "pin-b") {
                guard.cancel(7, "pin-b")
                JSONObject().put("key", "late")
            }
        }
        pending.join()
        assertTrue(pending.isCancelled)
        guard.cancel(7, "pin-b")
        assertEquals(listOf("late"), released)
    }

    @Test fun lateCleanupCannotReleaseAClaimedOrReplacementKey() = runTest {
        val released = mutableListOf<String>()
        val guard = InspectionOpenings("review", this) { _, key -> released.add(key) }
        guard.open(7, "review-a") { JSONObject().put("key", "a") }
        guard.cancel(6, "review-a")
        assertFalse(guard.claim(6, "a"))
        assertFalse(guard.claim(7, "b"))
        assertTrue(guard.claim(7, "a"))
        guard.cancel(7, "review-a")
        guard.open(7, "review-b") { JSONObject().put("key", "b") }
        guard.cancel(7, "review-a")
        assertTrue(released.isEmpty())
        guard.cancel(7, "review-b")
        guard.cancel(7, "review-b")
        assertEquals(listOf("b"), released)
    }

    @Test fun unclaimedRemoteKeysExpireEvenForLegacyClients() = runTest {
        val released = mutableListOf<String>()
        val guard = InspectionOpenings("review", this) { _, key -> released.add(key) }
        guard.open(7, null) { JSONObject().put("key", "lost") }
        advanceTimeBy(120_001)
        assertEquals(listOf("lost"), released)
        guard.open(7, "review-c") { JSONObject().put("key", "read") }
        assertTrue(guard.claim(7, "read"))
        advanceTimeBy(120_001)
        assertEquals(listOf("lost"), released)
    }
}
