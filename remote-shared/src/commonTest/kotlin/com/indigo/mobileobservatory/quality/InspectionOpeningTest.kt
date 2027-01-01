package com.indigo.mobileobservatory.quality

import androidx.compose.ui.graphics.ImageBitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class InspectionOpeningTest {
    private class Transport(override val canCancelOpen: Boolean) : StarTransport {
        val cancelled = mutableListOf<String>()
        override fun cancelOpen(request: String) { cancelled.add(request) }
        override suspend fun record(parameters: Map<String, String>): String = error("Unused")
        override suspend fun image(parameters: Map<String, String>): ImageBitmap? = error("Unused")
        override fun close(key: String) = Unit
    }

    @Test fun exitingBeforeTheReplyCancelsOnlyThePendingAttempt() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val transport = Transport(true)
        val requests = mutableListOf<String>()
        for (review in listOf(false, true)) {
            val job = scope.launch {
                transport.opening(review) {
                    requests.add(requireNotNull(it))
                    awaitCancellation()
                }
            }
            job.cancel()
            assertTrue(job.isCancelled)
            assertEquals(requests, transport.cancelled)
        }
        assertTrue(requests.first().startsWith("pin-"))
        assertTrue(requests.last().startsWith("review-"))
        scope.cancel()
    }

    @Test fun legacyHostsReceiveNoRequestAndSuccessfulOpensNeedNoCleanup() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val old = Transport(false)
        val current = Transport(true)
        var legacyRequest: String? = "unopened"
        var key: String? = null
        scope.launch {
            runCatching { old.opening(false) { legacyRequest = it; error("Lost reply") } }
            key = current.opening(true) { "valid" }
        }
        assertNull(legacyRequest)
        assertEquals("valid", key)
        assertTrue(old.cancelled.isEmpty())
        assertTrue(current.cancelled.isEmpty())
        scope.cancel()
    }
}
