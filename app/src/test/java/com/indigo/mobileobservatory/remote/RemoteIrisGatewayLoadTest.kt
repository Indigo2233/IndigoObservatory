package com.indigo.mobileobservatory.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteIrisGatewayLoadTest {
    @Test
    fun twentyViewerBurstsUseThreeSlotsAndReserveCapacityForActiveController() = runBlocking {
        val gate = CompletableDeferred<String?>()
        val calls = AtomicInteger(0)
        val host = object : RemoteIrisHostPort {
            override fun isEnabled(channel: RemoteIrisChannel, activeController: Boolean) = true
            override suspend fun answer(
                channel: RemoteIrisChannel,
                activeController: Boolean,
                question: String,
            ): String? {
                calls.incrementAndGet()
                return gate.await()
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val gateway = RemoteIrisGateway(
            host = host,
            scope = scope,
            monotonicMillis = { 1_000L },
            wallClockMillis = { 2_000L },
            maxConcurrentJobs = 4,
            reservedControllerJobs = 1,
            answerTimeoutMillis = 10_000L,
            jobIdFactory = run {
                var next = 0
                { "iris-load-job-${++next}" }
            },
        )
        try {
            val viewerOutcomes = (0 until 20).map { index ->
                gateway.ask(RemoteIrisAdmission(
                    channel = RemoteIrisChannel.WORKSPACE,
                    ownerScope = "workspace:test-session",
                    viewerKey = "viewer-load-${index.toString().padStart(2, '0')}",
                    activeController = false,
                    requestId = "req-load-${index.toString().padStart(4, '0')}",
                    question = "Question $index",
                    fingerprint = remoteIrisFingerprint("Question $index"),
                ))
            }
            assertEquals(3, viewerOutcomes.count { it is RemoteIrisAdmitOutcome.Admitted })
            assertEquals(17, viewerOutcomes.count { it == RemoteIrisAdmitOutcome.Busy })
            kotlinx.coroutines.withTimeout(2_000L) { while (calls.get() < 3) kotlinx.coroutines.delay(5L) }
            assertEquals(3, calls.get())

            val controller = gateway.ask(RemoteIrisAdmission(
                channel = RemoteIrisChannel.WORKSPACE,
                ownerScope = "controller:test-session:9",
                viewerKey = "controller-key",
                activeController = true,
                requestId = "req-controller-0001",
                question = "Controller question",
                fingerprint = remoteIrisFingerprint("Controller question"),
                controlGeneration = 9L,
            ))
            assertTrue(controller is RemoteIrisAdmitOutcome.Admitted)
            kotlinx.coroutines.withTimeout(2_000L) { while (calls.get() < 4) kotlinx.coroutines.delay(5L) }
            assertEquals(4, calls.get())

            val overflow = gateway.ask(RemoteIrisAdmission(
                channel = RemoteIrisChannel.WORKSPACE,
                ownerScope = "controller:test-session:9",
                viewerKey = "controller-key",
                activeController = true,
                requestId = "req-controller-0002",
                question = "Overflow",
                fingerprint = remoteIrisFingerprint("Overflow"),
                controlGeneration = 9L,
            ))
            assertEquals(RemoteIrisAdmitOutcome.Busy, overflow)

            gate.complete("ok")
            val settled = withTimeoutLoop {
                gateway.poll("workspace:test-session", "iris-load-job-1") as? RemoteIrisPollOutcome.Job
            }
            assertEquals("completed", settled.status)
        } finally {
            gateway.close()
            scope.cancel()
        }
    }

    private suspend fun withTimeoutLoop(read: suspend () -> RemoteIrisPollOutcome.Job?): RemoteIrisPollOutcome.Job {
        repeat(200) {
            val value = read()
            if (value?.status in setOf("completed", "failed", "cancelled")) return value!!
            kotlinx.coroutines.delay(5L)
        }
        error("gateway job did not settle")
    }
}
