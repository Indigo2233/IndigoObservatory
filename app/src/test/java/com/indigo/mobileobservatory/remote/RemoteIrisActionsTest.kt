package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.assistant.IrisCaptureActionPreview
import com.indigo.mobileobservatory.assistant.IrisDeferredAction
import com.indigo.mobileobservatory.iris.capability.IrisActionResult
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityVersion
import com.indigo.mobileobservatory.iris.capability.IrisCommitResult
import com.indigo.mobileobservatory.iris.capability.IrisEvidence
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryActionIds
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryResourceIds
import com.indigo.mobileobservatory.iris.capability.IrisOutcome
import com.indigo.mobileobservatory.iris.capability.IrisResultBasis
import com.indigo.mobileobservatory.iris.capability.IrisValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteIrisActionsTest {
    private fun completedResult() = IrisCommitResult.Completed(
        IrisActionResult(
            value = IrisValue.Record(mapOf("applied" to IrisValue.Flag(true))),
            evidence = IrisEvidence(
                source = "test.remote.action",
                sourceVersion = IrisCapabilityVersion(1, 0),
                basis = IrisResultBasis.MEASURED,
                sampledAtEpochMs = 1_000L,
                inputRevisions = mapOf(IrisObservatoryResourceIds.CAPTURE_STATE to 9L),
            ),
        )
    )

    private fun deferred(
        proposalId: String,
        commit: suspend (String) -> IrisOutcome<IrisCommitResult>,
    ) = IrisDeferredAction(
        actionId = IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE,
        proposalId = proposalId,
        version = IrisCapabilityVersion(1, 0),
        preview = IrisCaptureActionPreview(
            actionId = IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE,
            currentExposureSeconds = 1.0,
            requestedExposureSeconds = 5.0,
        ),
        expiresAtEpochMs = 10_000L,
        commit = commit,
    )

    @Test
    fun confirmationIsScopedIdempotentAndExpires() = runBlocking {
        var now = 1_000L
        var commits = 0
        val broker = RemoteIrisActionBroker(
            nowMillis = { now },
            retentionMillis = 60_000L,
        )
        assertTrue(broker.store("controller:s1:7", deferred("proposal-0001") {
            commits += 1
            IrisOutcome.Success(completedResult())
        }, now))

        val wrongScope = broker.confirm("controller:s2:7", "proposal-0001", "command-0001")
        assertEquals(404, wrongScope.statusCode)
        assertEquals(0, commits)

        val first = broker.confirm("controller:s1:7", "proposal-0001", "command-0001")
        assertEquals(200, first.statusCode)
        assertTrue(first.body.getBoolean("ok"))
        assertEquals("completed", first.body.getString("status"))
        assertEquals("capture.set_exposure", first.body.getString("action"))
        assertEquals(9L, first.body.getJSONObject("input_revisions").getLong("iris.capture.state"))
        assertEquals(1, commits)

        val duplicate = broker.confirm("controller:s1:7", "proposal-0001", "command-0001")
        assertEquals(first, duplicate)
        assertEquals(1, commits)

        val conflict = broker.confirm("controller:s1:7", "proposal-0001", "command-0002")
        assertEquals(409, conflict.statusCode)
        assertEquals("IRIS_ACTION_COMMAND_CONFLICT", conflict.body.getString("error"))
        assertEquals(1, commits)

        assertTrue(broker.store("controller:s1:7", deferred("proposal-0002") {
            commits += 100
            IrisOutcome.Success(completedResult())
        }, now))
        now = 10_000L
        val expired = broker.confirm("controller:s1:7", "proposal-0002", "command-expired")
        assertEquals(410, expired.statusCode)
        assertEquals("IRIS_ACTION_EXPIRED", expired.body.getString("error"))
        assertEquals(1, commits)
    }

    @Test
    fun cancelRemovesPendingProposalAndInvalidCommandIdIsRejected() = runBlocking {
        val broker = RemoteIrisActionBroker(nowMillis = { 1_000L })
        var commits = 0
        assertTrue(broker.store("controller:s1:1", deferred("proposal-0003") {
            commits += 1
            IrisOutcome.Success(completedResult())
        }))
        val invalid = broker.confirm("controller:s1:1", "proposal-0003", "bad id")
        assertEquals(400, invalid.statusCode)
        assertEquals(0, commits)

        val cancelled = broker.cancel("controller:s1:1", "proposal-0003")
        assertEquals(200, cancelled.statusCode)
        assertEquals("cancelled", cancelled.body.getString("status"))
        val afterCancel = broker.confirm("controller:s1:1", "proposal-0003", "command-0003")
        assertEquals(404, afterCancel.statusCode)
        assertFalse(afterCancel.body.getBoolean("ok"))
        assertEquals(0, commits)
    }

    @Test
    fun cancelCannotReportSuccessWhileConfirmationIsRunning() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var commits = 0
        val broker = RemoteIrisActionBroker(
            nowMillis = { 1_000L },
            retentionMillis = 60_000L,
        )
        assertTrue(broker.store("controller:s1:7", deferred("proposal-race-01") {
            entered.complete(Unit)
            commits += 1
            release.await()
            IrisOutcome.Success(completedResult())
        }))

        val confirming = async {
            broker.confirm("controller:s1:7", "proposal-race-01", "command-race-01")
        }
        entered.await()
        val cancelled = broker.cancel("controller:s1:7", "proposal-race-01")
        assertEquals(409, cancelled.statusCode)
        assertEquals("IRIS_ACTION_IN_PROGRESS", cancelled.body.getString("error"))
        assertEquals(1, commits)

        release.complete(Unit)
        val confirmed = confirming.await()
        assertEquals(200, confirmed.statusCode)
        assertEquals(
            confirmed,
            broker.confirm("controller:s1:7", "proposal-race-01", "command-race-01"),
        )
    }
}
