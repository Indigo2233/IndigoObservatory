package com.indigo.mobileobservatory.remote.shared

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RemoteIrisRateLimiterConcurrencyTest {
    private fun fingerprint(value: Int): String = value.toString(16).padStart(64, '0')

    @Test
    fun concurrentDifferentQuestionsHaveExactlyOneAdmission() = runBlocking {
        val limiter = RemoteIrisRateLimiter(monotonicMillis = { 12_345L })
        val decisions = (0 until 32).map { index ->
            async(Dispatchers.Default) {
                limiter.admit(
                    viewerKey = "viewer-a",
                    requestScope = "live:generation-7",
                    requestId = "request-$index",
                    requestFingerprint = fingerprint(index + 1),
                )
            }
        }.awaitAll()
        val admitted = decisions.filterIsInstance<RemoteIrisRateLimiter.Decision.Admitted>()
        assertEquals(1, admitted.size)
        assertEquals(false, admitted.single().duplicate)
        assertEquals(31, decisions.count { it is RemoteIrisRateLimiter.Decision.Throttled })
        assertTrue(decisions.all {
            it is RemoteIrisRateLimiter.Decision.Admitted || it is RemoteIrisRateLimiter.Decision.Throttled
        })
    }

    @Test
    fun concurrentRetriesReturnOneAcceptanceAndOnlyDuplicates() = runBlocking {
        val limiter = RemoteIrisRateLimiter(monotonicMillis = { 7_000L })
        val decisions = (0 until 32).map {
            async(Dispatchers.Default) {
                limiter.admit(
                    viewerKey = "viewer-b",
                    requestScope = "workspace:session-9",
                    requestId = "stable-request",
                    requestFingerprint = fingerprint(99),
                )
            }
        }.awaitAll()
        val admitted = decisions.map { assertIs<RemoteIrisRateLimiter.Decision.Admitted>(it) }
        assertEquals(1, admitted.count { !it.duplicate })
        assertEquals(31, admitted.count { it.duplicate })
        assertTrue(admitted.all { it.acceptedAtMonotonicMillis == 7_000L })
    }
}
