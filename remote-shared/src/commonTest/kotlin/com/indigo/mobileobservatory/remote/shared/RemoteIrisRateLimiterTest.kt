package com.indigo.mobileobservatory.remote.shared

import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RemoteIrisRateLimiterTest {
    private fun fingerprint(character: Char): String = character.toString().repeat(64)
    private fun runImmediate(block: suspend () -> Unit) {
        var failure: Result<Unit>? = null
        block.startCoroutine(object : kotlin.coroutines.Continuation<Unit> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) { failure = result }
        })
        failure?.getOrThrow() ?: error("rate-limiter test suspended unexpectedly")
    }

    private fun accepted(decision: RemoteIrisRateLimiter.Decision): RemoteIrisRateLimiter.Decision.Admitted =
        assertIs<RemoteIrisRateLimiter.Decision.Admitted>(decision)

    private fun throttled(decision: RemoteIrisRateLimiter.Decision): RemoteIrisRateLimiter.Decision.Throttled =
        assertIs<RemoteIrisRateLimiter.Decision.Throttled>(decision)

    @Test
    fun enforcesSixtySecondsBetweenAdmissionsAndRoundsRetryAfterUp() = runImmediate {
        var now = 0L
        val limiter = RemoteIrisRateLimiter(monotonicMillis = { now })
        assertEquals(0L, accepted(limiter.admit("viewer-a", "workspace:1", "request-1", fingerprint('a'))).acceptedAtMonotonicMillis)

        now = 1L
        val nearlyFullSecond = throttled(limiter.admit("viewer-a", "workspace:1", "request-2", fingerprint('b')))
        assertEquals(60, nearlyFullSecond.retryAfterSeconds)
        assertEquals(60_000L, nearlyFullSecond.retryAtMonotonicMillis)

        now = 59_999L
        val lastBlockedMillisecond = throttled(limiter.admit("viewer-a", "workspace:1", "request-2", fingerprint('b')))
        assertEquals(1, lastBlockedMillisecond.retryAfterSeconds)
        assertEquals(60_000L, lastBlockedMillisecond.retryAtMonotonicMillis)

        now = 60_000L
        val second = accepted(limiter.admit("viewer-a", "workspace:1", "request-2", fingerprint('b')))
        assertEquals(60_000L, second.acceptedAtMonotonicMillis)
        assertEquals(false, second.duplicate)

        now = 120_000L
        accepted(limiter.admit("viewer-a", "workspace:1", "request-3", fingerprint('c')))
    }

    @Test
    fun deduplicatesWithinScopeAndConflictsWhenPayloadChanges() = runImmediate {
        var now = 0L
        val limiter = RemoteIrisRateLimiter(monotonicMillis = { now })
        accepted(limiter.admit("viewer-a", "workspace:session-1", "request-1", fingerprint('a')))

        now = 500L
        val duplicate = accepted(limiter.admit("viewer-a", "workspace:session-1", "request-1", fingerprint('a')))
        assertTrue(duplicate.duplicate)
        assertEquals(0L, duplicate.acceptedAtMonotonicMillis)
        assertEquals(
            RemoteIrisRateLimiter.Decision.RequestIdConflict,
            limiter.admit("viewer-a", "workspace:session-1", "request-1", fingerprint('b')),
        )

        val liveSameId = throttled(limiter.admit("viewer-a", "live:generation-1", "request-1", fingerprint('b')))
        assertEquals(60, liveSameId.retryAfterSeconds)
        val otherId = throttled(limiter.admit("viewer-a", "workspace:session-1", "request-2", fingerprint('a')))
        assertEquals(60, otherId.retryAfterSeconds)

        now = 60_000L
        accepted(limiter.admit("viewer-a", "live:generation-1", "request-1", fingerprint('b')))
        assertEquals(
            RemoteIrisRateLimiter.Decision.RequestIdConflict,
            limiter.admit("viewer-a", "live:generation-1", "request-1", fingerprint('c')),
        )
    }

    @Test
    fun viewerBudgetsAreIndependentAndScopeChangesDoNotResetCooldown() = runImmediate {
        var now = 100L
        val limiter = RemoteIrisRateLimiter(monotonicMillis = { now })
        accepted(limiter.admit("viewer-a", "workspace:1", "same-id", fingerprint('a')))
        accepted(limiter.admit("viewer-b", "workspace:1", "same-id", fingerprint('b')))
        assertTrue(throttled(limiter.admit("viewer-a", "workspace:1", "next-id", fingerprint('c'))).retryAfterSeconds > 0)

        now = 60_100L
        accepted(limiter.admit("viewer-a", "workspace:1", "same-id", fingerprint('a')))
    }

    @Test
    fun invalidCapacityAndClockRegressionsDoNotConsumeNewViewerQuota() = runImmediate {
        var now = 0L
        val limiter = RemoteIrisRateLimiter(
            minimumIntervalMillis = 60_000L,
            retentionMillis = 300_000L,
            maxViewers = 1,
            monotonicMillis = { now },
        )
        assertEquals(
            RemoteIrisRateLimiter.Decision.InvalidRequest,
            limiter.admit("viewer-a", "workspace:1", "request-1", "contains-user-text"),
        )
        assertEquals(
            RemoteIrisRateLimiter.Decision.InvalidRequest,
            limiter.admit("viewer with space", "workspace:1", "request-1", fingerprint('a')),
        )
        assertEquals(
            RemoteIrisRateLimiter.Decision.InvalidRequest,
            limiter.admit("viewer-a", "workspace:1", "request-1", "A".repeat(64)),
        )
        accepted(limiter.admit("viewer-a", "workspace:1", "request-1", fingerprint('a')))

        now = 60_000L
        assertEquals(
            RemoteIrisRateLimiter.Decision.CapacityExceeded,
            limiter.admit("viewer-b", "workspace:1", "request-1", fingerprint('b')),
        )
        now = 299_999L
        assertEquals(
            RemoteIrisRateLimiter.Decision.CapacityExceeded,
            limiter.admit("viewer-b", "workspace:1", "request-1", fingerprint('b')),
        )
        now = 300_000L
        accepted(limiter.admit("viewer-b", "workspace:1", "request-1", fingerprint('b')))

        now = 299_999L
        assertEquals(
            RemoteIrisRateLimiter.Decision.ClockUnavailable,
            limiter.admit("viewer-b", "workspace:1", "request-2", fingerprint('c')),
        )
    }

    @Test
    fun perViewerRequestRetentionHasABoundedCapacity() = runImmediate {
        var now = 0L
        val limiter = RemoteIrisRateLimiter(
            retentionMillis = 300_000L,
            maxRequestsPerViewer = 1,
            monotonicMillis = { now },
        )
        accepted(limiter.admit("viewer-a", "workspace:1", "request-1", fingerprint('a')))
        now = 60_000L
        assertEquals(
            RemoteIrisRateLimiter.Decision.CapacityExceeded,
            limiter.admit("viewer-a", "workspace:1", "request-2", fingerprint('b')),
        )
        now = 300_000L
        accepted(limiter.admit("viewer-a", "workspace:1", "request-2", fingerprint('b')))
    }
}
