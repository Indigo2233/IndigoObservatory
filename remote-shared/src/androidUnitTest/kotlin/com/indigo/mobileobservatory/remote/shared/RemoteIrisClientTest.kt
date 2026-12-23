package com.indigo.mobileobservatory.remote.shared

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteIrisClientTest {
    private class Holder {
        var state = RemoteIrisUiState()
        var invalidations = 0
    }

    private fun client(
        holder: Holder,
        scope: CoroutineScope,
        canAsk: () -> Boolean = { true },
        ask: suspend (String, String) -> RemoteIrisAskOutcome,
        poll: suspend (String) -> RemoteIrisPollOutcome = { RemoteIrisPollOutcome(RemoteIrisPollKind.UNAVAILABLE) },
        cancel: suspend (String) -> RemoteIrisCancelOutcome = { RemoteIrisCancelOutcome(RemoteIrisCancelKind.CANCELLED) },
        action: suspend (String, String, Boolean) -> RemoteIrisActionOutcome = { _, _, _ ->
            RemoteIrisActionOutcome(RemoteIrisActionKind.UNAVAILABLE)
        },
    ) = RemoteIrisClient(
        scope = scope,
        canAsk = canAsk,
        askCall = ask,
        pollCall = poll,
        cancelCall = cancel,
        onSessionInvalid = { holder.invalidations += 1 },
        current = { holder.state },
        update = { transform -> holder.state = transform(holder.state) },
        actionCall = action,
    )

    @Test
    fun completedQuestionSurfacesAnswerAndStartsViewerCooldown() = runBlocking<Unit> {
        val holder = Holder()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var asked = 0
            val client = client(holder, scope, ask = { requestId, question ->
                asked += 1
                assertTrue(validRemoteIrisRequestId(requestId), requestId)
                assertEquals("问题", question)
                RemoteIrisAskOutcome(
                    kind = RemoteIrisAskKind.ACCEPTED,
                    jobId = "iris-job-1",
                    status = "completed",
                    answer = "答案",
                )
            })
            client.applyAvailability(RemoteIrisAvailability(1, 60, true))
            assertTrue(holder.state.available)
            assertTrue(holder.state.cooldownApplies)
            assertEquals(0, holder.state.cooldownRemainingSeconds)
            client.send("  问题 ")
            withTimeout(2_000L) {
                while (holder.state.busy || holder.state.answer == null) delay(10L)
            }
            assertEquals(1, asked)
            assertEquals("答案", holder.state.answer)
            assertEquals("问题", holder.state.answerQuestion)
            assertNull(holder.state.errorCode)
            assertTrue(holder.state.cooldownRemainingSeconds in 1..60)

            // A second send inside the local cooldown does not reach the Host.
            client.send("第二个问题")
            delay(30L)
            assertEquals(1, asked)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pollingCancelAndRateLimitStayOnTheClientContract() = runBlocking<Unit> {
        val holder = Holder()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pollGate = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<String>()
            var pollCalls = 0
            val client = client(
                holder,
                scope,
                ask = { _, _ -> RemoteIrisAskOutcome(RemoteIrisAskKind.ACCEPTED, jobId = "iris-job-2", status = "accepted") },
                poll = {
                    pollCalls += 1
                    pollGate.await()
                    RemoteIrisPollOutcome(RemoteIrisPollKind.JOB, jobId = "iris-job-2", status = "completed", answer = "late")
                },
                cancel = { jobId ->
                    cancelled.complete(jobId)
                    RemoteIrisCancelOutcome(RemoteIrisCancelKind.CANCELLED, jobId = jobId, status = "cancelled")
                },
            )
            client.applyAvailability(RemoteIrisAvailability(1, 60, true))
            client.send("等待中的问题")
            withTimeout(2_000L) {
                while (pollCalls == 0) delay(10L)
            }
            assertTrue(holder.state.busy)
            client.cancel()
            assertEquals("iris-job-2", withTimeout(2_000L) { cancelled.await() })
            assertFalse(holder.state.busy)
            pollGate.complete(Unit)
            delay(50L)
            assertNull(holder.state.answer)

            holder.state = RemoteIrisUiState()
            var attempts = 0
            val limited = client(
                holder,
                scope,
                ask = { _, _ ->
                    attempts += 1
                    RemoteIrisAskOutcome(RemoteIrisAskKind.RATE_LIMITED, retryAfterSeconds = 45)
                },
            )
            limited.applyAvailability(RemoteIrisAvailability(1, 60, true))
            limited.send("太快的问题")
            withTimeout(2_000L) {
                while (holder.state.busy || holder.state.errorCode == null) delay(10L)
            }
            assertEquals("IRIS_RATE_LIMITED", holder.state.errorCode)
            assertTrue(holder.state.cooldownRemainingSeconds in 1..45)
            assertEquals(1, attempts)
            limited.send("再试一次")
            delay(30L)
            assertEquals(1, attempts)
            assertNull(holder.state.answer)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unauthorizedCallsSessionCallbackAndRemovedAvailabilityCancelsActiveJob() = runBlocking<Unit> {
        val holder = Holder()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val unauthorized = client(holder, scope, ask = { _, _ ->
                RemoteIrisAskOutcome(RemoteIrisAskKind.UNAUTHORIZED, errorCode = "IRIS_UNAUTHORIZED")
            })
            unauthorized.applyAvailability(RemoteIrisAvailability(1, 60, true))
            unauthorized.send("失效会话")
            withTimeout(2_000L) { while (holder.invalidations == 0) delay(10L) }
            assertEquals(1, holder.invalidations)
            assertFalse(holder.state.busy)

            holder.state = RemoteIrisUiState()
            val cancelled = CompletableDeferred<String>()
            val pollGate = CompletableDeferred<Unit>()
            val active = client(
                holder,
                scope,
                ask = { _, _ -> RemoteIrisAskOutcome(RemoteIrisAskKind.ACCEPTED, jobId = "iris-job-3", status = "accepted") },
                poll = {
                    pollGate.await()
                    RemoteIrisPollOutcome(RemoteIrisPollKind.UNAVAILABLE)
                },
                cancel = { jobId ->
                    cancelled.complete(jobId)
                    RemoteIrisCancelOutcome(RemoteIrisCancelKind.CANCELLED, jobId = jobId, status = "cancelled")
                },
            )
            active.applyAvailability(RemoteIrisAvailability(1, 60, true))
            active.send("主机将关闭的问题")
            withTimeout(2_000L) { while (!holder.state.busy) delay(10L) }
            active.applyAvailability(null)
            assertEquals("iris-job-3", withTimeout(2_000L) { cancelled.await() })
            assertFalse(holder.state.available)
            assertFalse(holder.state.busy)
            assertNull(holder.state.pendingQuestion)
            pollGate.complete(Unit)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellingBeforeAskReturnsStopsTheAcceptedHostJobWhenItsIdArrives() = runBlocking<Unit> {
        val holder = Holder()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val askStarted = CompletableDeferred<Unit>()
            val askResult = CompletableDeferred<RemoteIrisAskOutcome>()
            val cancelled = CompletableDeferred<String>()
            val client = client(
                holder,
                scope,
                ask = { _, _ ->
                    askStarted.complete(Unit)
                    askResult.await()
                },
                cancel = { jobId ->
                    cancelled.complete(jobId)
                    RemoteIrisCancelOutcome(RemoteIrisCancelKind.CANCELLED, jobId = jobId, status = "cancelled")
                },
            )
            client.applyAvailability(RemoteIrisAvailability(1, 60, true))
            client.send("等待 Host 受理")
            withTimeout(2_000L) { askStarted.await() }
            client.cancel()
            assertFalse(holder.state.busy)
            assertFalse(cancelled.isCompleted)
            askResult.complete(
                RemoteIrisAskOutcome(
                    kind = RemoteIrisAskKind.ACCEPTED,
                    jobId = "iris-job-late-id",
                    status = "accepted",
                )
            )
            assertEquals("iris-job-late-id", withTimeout(2_000L) { cancelled.await() })
            assertNull(holder.state.answer)
            assertFalse(holder.state.busy)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pendingActionConfirmRetriesWithSameCommandIdAndRejectsLiveDefaults() = runBlocking<Unit> {
        val holder = Holder()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pending = RemoteIrisPendingAction(
                proposalId = "proposal-0001",
                actionId = "capture.set_exposure",
                title = "Change main camera exposure?",
                current = "Current: 1 s",
                requested = "Requested: 5 s",
                detail = "Applies to the main camera only.",
                confirmLabel = "Confirm",
            )
            val commands = mutableListOf<String>()
            var attempts = 0
            val client = client(
                holder, scope,
                ask = { _, _ -> RemoteIrisAskOutcome(RemoteIrisAskKind.ACCEPTED, jobId = "iris-job-1", status = "accepted") },
                poll = { RemoteIrisPollOutcome(
                    kind = RemoteIrisPollKind.JOB,
                    jobId = "iris-job-1",
                    status = "completed",
                    answer = "Please confirm.",
                    pendingAction = pending,
                ) },
                action = { proposalId, commandId, confirm ->
                    assertEquals(pending.proposalId, proposalId)
                    assertTrue(confirm)
                    commands += commandId
                    attempts += 1
                    if (attempts == 1) RemoteIrisActionOutcome(RemoteIrisActionKind.UNAVAILABLE, errorCode = "IRIS_BUSY")
                    else RemoteIrisActionOutcome(RemoteIrisActionKind.COMPLETED, status = "completed")
                },
            )
            client.applyAvailability(RemoteIrisAvailability(1, 60, true))
            client.send("改曝光")
            withTimeout(2_000L) { while (holder.state.pendingAction == null) delay(10L) }
            assertEquals("proposal-0001", holder.state.pendingAction?.proposalId)

            client.confirmPendingAction()
            withTimeout(2_000L) { while (holder.state.busy) delay(10L) }
            assertEquals("IRIS_BUSY", holder.state.errorCode)
            assertNotNull(holder.state.pendingAction)
            client.confirmPendingAction()
            withTimeout(2_000L) { while (holder.state.busy) delay(10L) }
            assertEquals(2, commands.size)
            assertEquals(commands[0], commands[1])
            assertNull(holder.state.pendingAction)
            assertEquals("IRIS_ACTION_COMPLETED", holder.state.actionMessageCode)

            val liveClient = RemoteIrisClient(
                scope = scope,
                canAsk = { true },
                askCall = { _, _ -> RemoteIrisAskOutcome(RemoteIrisAskKind.ACCEPTED, jobId = "iris-job-2", status = "accepted") },
                pollCall = { RemoteIrisPollOutcome(
                    kind = RemoteIrisPollKind.JOB,
                    jobId = "iris-job-2",
                    status = "completed",
                    answer = "answer",
                    pendingAction = pending,
                ) },
                cancelCall = { RemoteIrisCancelOutcome(RemoteIrisCancelKind.CANCELLED) },
                onSessionInvalid = {},
                current = { holder.state },
                update = { transform -> holder.state = transform(holder.state) },
            )
            holder.state = RemoteIrisUiState(
                available = true,
                pendingAction = pending,
            )
            liveClient.confirmPendingAction()
            withTimeout(2_000L) { while (holder.state.busy) delay(10L) }
            assertEquals("IRIS_UNAVAILABLE", holder.state.errorCode)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun inFlightActionConflictKeepsPendingCardAndRetryCommand() = runBlocking<Unit> {
        val holder = Holder()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pending = RemoteIrisPendingAction(
                proposalId = "proposal-0002",
                actionId = "capture.capture_single",
                title = "Capture one frame?",
                current = "Current: LIGHT 30 s",
                requested = "Capture one frame",
                detail = "Saves one frame on the Host.",
                confirmLabel = "Confirm",
            )
            val commands = mutableListOf<String>()
            var attempts = 0
            val client = client(
                holder,
                scope,
                ask = { _, _ ->
                    RemoteIrisAskOutcome(RemoteIrisAskKind.ACCEPTED, jobId = "iris-job-3", status = "accepted")
                },
                poll = {
                    RemoteIrisPollOutcome(
                        kind = RemoteIrisPollKind.JOB,
                        jobId = "iris-job-3",
                        status = "completed",
                        answer = "Please confirm.",
                        pendingAction = pending,
                    )
                },
                action = { proposalId, commandId, confirm ->
                    assertEquals(pending.proposalId, proposalId)
                    assertTrue(confirm)
                    commands += commandId
                    attempts += 1
                    if (attempts == 1) {
                        RemoteIrisActionOutcome(
                            RemoteIrisActionKind.CONFLICT,
                            errorCode = "IRIS_ACTION_IN_PROGRESS",
                        )
                    } else {
                        RemoteIrisActionOutcome(RemoteIrisActionKind.COMPLETED, status = "completed")
                    }
                },
            )
            client.applyAvailability(RemoteIrisAvailability(1, 60, true))
            client.send("拍一张")
            withTimeout(2_000L) { while (holder.state.pendingAction == null) delay(10L) }

            client.confirmPendingAction()
            withTimeout(2_000L) {
                while (holder.state.busy || holder.state.errorCode != "IRIS_ACTION_IN_PROGRESS") delay(10L)
            }
            assertNotNull(holder.state.pendingAction)
            client.confirmPendingAction()
            withTimeout(2_000L) { while (holder.state.busy || holder.state.pendingAction != null) delay(10L) }
            assertEquals(2, commands.size)
            assertEquals(commands[0], commands[1])
            assertEquals("IRIS_ACTION_COMPLETED", holder.state.actionMessageCode)
        } finally {
            scope.cancel()
        }
    }
}
