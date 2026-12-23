package com.indigo.mobileobservatory.remote.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteIrisProtocolTest {
    @Test
    fun requestEncodingAndValidationMatchHostContract() {
        assertEquals(
            """{"requestId":"iris-1","question":"支持远程吗？"}""",
            encodeRemoteIrisAskRequest("iris-1", "支持远程吗？"),
        )
        assertEquals("""{"jobId":"iris-job-1"}""", encodeRemoteIrisJobRequest("iris-job-1"))
        assertTrue(validRemoteIrisRequestId("req-00000001"))
        assertTrue(validRemoteIrisRequestId("A_b:c.12"))
        assertFalse(validRemoteIrisRequestId("short"))
        assertFalse(validRemoteIrisRequestId("has space-0001"))
        assertFalse(validRemoteIrisRequestId("x".repeat(97)))
        assertEquals("支持远程观测吗？", normalizeRemoteIrisQuestion("  支持远程观测吗？ \n"))
        assertNull(normalizeRemoteIrisQuestion("   "))
        assertNull(normalizeRemoteIrisQuestion("x".repeat(2_001)))
        assertNull(normalizeRemoteIrisQuestion("bad\u0000question"))
    }

    @Test
    fun askOutcomeParserCoversAdmissionThrottlePauseAndErrors() {
        val accepted = parseRemoteIrisAskOutcome(
            202,
            """{"ok":true,"jobId":"iris-job-1","status":"accepted","duplicate":false}""",
        )
        assertEquals(RemoteIrisAskKind.ACCEPTED, accepted.kind)
        assertEquals("iris-job-1", accepted.jobId)
        assertEquals("accepted", accepted.status)
        assertFalse(accepted.duplicate)

        val duplicate = parseRemoteIrisAskOutcome(
            200,
            """{"ok":true,"jobId":"iris-job-1","status":"completed","answer":"答案","duplicate":true}""",
        )
        assertEquals(RemoteIrisAskKind.ACCEPTED, duplicate.kind)
        assertTrue(duplicate.duplicate)
        assertEquals("答案", duplicate.answer)

        val throttled = parseRemoteIrisAskOutcome(
            429,
            """{"ok":false,"error":"IRIS_RATE_LIMITED","retryAfterSeconds":17}""",
            "60",
        )
        assertEquals(RemoteIrisAskKind.RATE_LIMITED, throttled.kind)
        assertEquals(17, throttled.retryAfterSeconds)

        val headerFallback = parseRemoteIrisAskOutcome(
            429,
            """{"ok":false,"error":"IRIS_RATE_LIMITED"}""",
            "42",
        )
        assertEquals(42, headerFallback.retryAfterSeconds)

        assertEquals(
            RemoteIrisAskKind.PAUSED,
            parseRemoteIrisAskOutcome(409, """{"ok":false,"code":"LIVE_PAUSED"}""").kind,
        )
        assertEquals(
            RemoteIrisAskKind.CONFLICT,
            parseRemoteIrisAskOutcome(409, """{"ok":false,"error":"IRIS_REQUEST_CONFLICT"}""").kind,
        )
        assertEquals(
            RemoteIrisAskKind.UNAUTHORIZED,
            parseRemoteIrisAskOutcome(401, """{"ok":false}""").kind,
        )
        val busy = parseRemoteIrisAskOutcome(503, """{"ok":false,"error":"IRIS_BUSY"}""")
        assertEquals(RemoteIrisAskKind.UNAVAILABLE, busy.kind)
        assertEquals("IRIS_BUSY", busy.errorCode)
        assertEquals(
            RemoteIrisAskKind.INVALID,
            parseRemoteIrisAskOutcome(400, """{"ok":false,"error":"IRIS_INVALID_REQUEST"}""").kind,
        )
        assertEquals(
            RemoteIrisAskKind.UNAVAILABLE,
            parseRemoteIrisAskOutcome(202, """{"ok":true}""").kind,
        )
    }

    @Test
    fun pollAndCancelParsersPreserveStatusAndLifecycleErrors() {
        val running = parseRemoteIrisPollOutcome(
            200,
            """{"ok":true,"jobId":"iris-job-1","status":"running"}""",
        )
        assertEquals(RemoteIrisPollKind.JOB, running.kind)
        assertEquals("running", running.status)

        val failed = parseRemoteIrisPollOutcome(
            200,
            """{"ok":true,"jobId":"iris-job-1","status":"failed","error":"IRIS_TIMEOUT"}""",
        )
        assertEquals("failed", failed.status)
        assertEquals("IRIS_TIMEOUT", failed.errorCode)

        assertEquals(
            RemoteIrisPollKind.NOT_FOUND,
            parseRemoteIrisPollOutcome(404, """{"ok":false,"error":"IRIS_JOB_NOT_FOUND"}""").kind,
        )
        assertEquals(
            RemoteIrisPollKind.PAUSED,
            parseRemoteIrisPollOutcome(409, """{"ok":false,"code":"LIVE_PAUSED"}""").kind,
        )
        assertEquals(
            RemoteIrisPollKind.UNAUTHORIZED,
            parseRemoteIrisPollOutcome(401, """{"ok":false}""").kind,
        )
        assertEquals(
            RemoteIrisPollKind.UNAVAILABLE,
            parseRemoteIrisPollOutcome(200, """{"ok":true,"jobId":"%s"}""".format("x".repeat(8))).kind,
        )

        val cancelled = parseRemoteIrisCancelOutcome(
            200,
            """{"ok":true,"jobId":"iris-job-1","status":"cancelled"}""",
        )
        assertEquals(RemoteIrisCancelKind.CANCELLED, cancelled.kind)
        assertEquals("cancelled", cancelled.status)
        assertEquals(
            RemoteIrisCancelKind.PAUSED,
            parseRemoteIrisCancelOutcome(409, """{"ok":false,"code":"LIVE_PAUSED"}""").kind,
        )
        assertEquals(
            RemoteIrisCancelKind.NOT_FOUND,
            parseRemoteIrisCancelOutcome(404, """{"ok":false}""").kind,
        )
    }

    @Test
    fun stateAndLiveSnapshotsRetainOnlyValidIrisDeclarations() {
        val availability = parseRemoteIrisAvailability(
            Json.parseToJsonElement("""{"version":1,"cooldownSeconds":60,"cooldownApplies":false}""").jsonObject
        )
        assertEquals(RemoteIrisAvailability(1, 60, false), availability)
        assertNull(parseRemoteIrisAvailability(
            Json.parseToJsonElement("""{"version":0,"cooldownSeconds":60}""").jsonObject
        ))
        assertNull(parseRemoteIrisAvailability(
            Json.parseToJsonElement("""{"version":1,"cooldownSeconds":0}""").jsonObject
        ))

        val state = parseStateResponse(
            """{"ok":true,"role":"view","protocol":{"version":2,"minimumClientVersion":2},"iris":{"version":1,"cooldownSeconds":60,"cooldownApplies":true}}"""
        )
        assertNotNull(state.iris)
        assertTrue(state.iris.cooldownApplies)

        val live = parseRemoteLiveState(
            """{"ok":true,"serverTimeMs":1000,"broadcast":{"generation":3,"status":"LIVE","defaultSource":"main","publicSources":["main"],"title":"","objectType":"","distance":"","description":"","frames":{}},"iris":{"version":1,"cooldownSeconds":60,"cooldownApplies":true}}"""
        )
        assertNotNull(live)
        assertEquals(60, live.iris?.cooldownSeconds)
    }
}
