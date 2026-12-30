package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.remote.shared.RemoteConnectionPhase
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteIrisHostTest {
    private var monotonic = 1_000L
    private var wallClock = 5_000L
    private var hostEnabled = true
    private var workspaceViewerEnabled = true
    private var liveEnabled = true
    private val viewerSecret = ByteArray(32) { (it + 1).toByte() }

    @Volatile
    private var answerProvider: suspend (String) -> String? = { question -> "answer:$question" }
    @Volatile
    private var pendingAction: RemoteIrisActionCard? = null
    @Volatile
    private var actionPort: RemoteIrisActionPort? = null

    private val answerCalls = AtomicInteger(0)
    private val answerChannels = Collections.synchronizedList(mutableListOf<String>())
    private val answerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val liveSessionIds = AtomicInteger()
    private val live = RemoteLiveBroadcast(
        clock = { wallClock },
        watchCodeFactory = { "watch-code-123456" },
        sessionIdFactory = { "live-session-" + liveSessionIds.incrementAndGet().toString().padStart(4, '0') },
    )
    private val host = object : RemoteHostPort, RemoteIrisHostPort {
        override fun statusJson(context: RemoteRequestContext, clients: Int): String =
            JSONObject()
                .put("ok", true)
                .put("role", context.role.name.lowercase())
                .put("protocol", JSONObject()
                    .put("version", 2)
                    .put("minimumClientVersion", 2)
                    .put("capabilities", org.json.JSONArray()))
                .put("client", JSONObject()
                    .put("id", context.sessionId)
                    .put("kind", context.clientKind.name.lowercase()))
                .put("control", JSONObject()
                    .put("held", context.control.held)
                    .put("isController", context.control.isController))
                .put("host", JSONObject()
                    .put("phase", "RUNNING")
                    .put("clients", clients))
                .put("camera", JSONObject()
                    .put("state", "Connected")
                    .put("name", "Test Camera")
                    .put("exposureUs", 1_000_000.0)
                    .put("gain", 100.0)
                    .put("gainLabel", "Gain")
                    .put("exposureUiMinUs", 1.0)
                    .put("exposureUiMaxUs", 1_000_000_000.0))
                .put("frames", JSONObject()
                    .put("main", 0)
                    .put("stack", 0)
                    .put("guide", 0)
                    .put("preferred", "main"))
                .toString()

        override fun frame(kind: String): EncodedRemoteFrame? = null

        override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
            RemoteCommandCodec.accepted("unexpected", command.commandId)

        override fun clientsChanged(clients: Int) = Unit

        override fun isEnabled(channel: RemoteIrisChannel, activeController: Boolean): Boolean = when (channel) {
            RemoteIrisChannel.WORKSPACE -> hostEnabled && (activeController || workspaceViewerEnabled)
            RemoteIrisChannel.LIVE -> liveEnabled
        }

        override suspend fun answer(
            channel: RemoteIrisChannel,
            activeController: Boolean,
            question: String,
        ): String? {
            answerCalls.incrementAndGet()
            answerChannels += "${channel.name}:${if (activeController) "control" else "view"}"
            return answerProvider(question)
        }

        override suspend fun answerWithAction(
            channel: RemoteIrisChannel,
            activeController: Boolean,
            ownerScope: String,
            question: String,
            controlGeneration: Long?,
            requestId: String,
        ): RemoteIrisHostAnswer = RemoteIrisHostAnswer(
            text = answer(channel, activeController, question),
            pendingAction = pendingAction.takeIf { activeController && channel == RemoteIrisChannel.WORKSPACE },
        )
    }

    private val gateway = RemoteIrisGateway(
        host = host,
        scope = answerScope,
        monotonicMillis = { monotonic },
        wallClockMillis = { wallClock },
        answerTimeoutMillis = 5_000L,
    )
    private lateinit var server: RemoteHttpServer
    private lateinit var base: String

    private data class ResponseData(
        val code: Int,
        val body: String,
        val headers: Map<String, List<String>>,
    ) {
        fun header(name: String): List<String> =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty()
    }

    private fun startServer() {
        server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<!doctype html>",
            liveBroadcast = live,
            irisGateway = gateway,
            irisActionPort = actionPort,
            irisViewerSecret = viewerSecret,
        )
        server.start(2_000, true)
        base = "http://127.0.0.1:${server.listeningPort}"
    }

    @After
    fun tearDown() {
        gateway.close()
        if (::server.isInitialized) server.stop()
        answerScope.cancel()
    }

    private fun request(
        method: String,
        url: String,
        cookie: String? = null,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): ResponseData {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 3_000
        connection.readTimeout = 3_000
        connection.setRequestProperty("Connection", "close")
        cookie?.let { connection.setRequestProperty("Cookie", it) }
        headers.forEach(connection::setRequestProperty)
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = connection.responseCode
        val stream: InputStream? = if (code < 400) connection.inputStream else connection.errorStream
        val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        val responseHeaders = connection.headerFields.filterKeys { it != null }
        connection.disconnect()
        return ResponseData(code, text, responseHeaders)
    }

    private fun openSession(token: String): String {
        val response = request("GET", "$base/session?token=$token&client=web")
        assertTrue(response.code in 300..399)
        return response.header("Set-Cookie").single().substringBefore(';')
    }

    private fun openLiveSession(): String {
        val response = request("GET", "$base/live?code=${live.watchCode}")
        assertEquals(303, response.code)
        return response.header("Set-Cookie").single().substringBefore(';')
    }

    private fun controlAction(
        cookie: String,
        action: String,
        instance: String = "tab-main",
        credential: String? = null,
    ): ResponseData = request(
        "POST",
        "$base/api/v1/control",
        cookie = cookie,
        body = JSONObject().put("action", action).toString(),
        headers = buildMap {
            put("X-Indigo-Instance", instance)
            credential?.let { put("X-Indigo-Control", it) }
        },
    )

    private fun claim(cookie: String, instance: String = "tab-main", action: String = "claim"): String {
        val response = controlAction(cookie, action, instance)
        assertEquals(response.body, 200, response.code)
        val json = JSONObject(response.body)
        assertTrue(json.getBoolean("ok"))
        return json.getString("credential")
    }

    private fun ask(
        path: String,
        cookie: String,
        requestId: String,
        question: String,
        credential: String? = null,
    ): ResponseData = request(
        "POST",
        "$base$path",
        cookie = cookie,
        body = JSONObject().put("requestId", requestId).put("question", question).toString(),
        headers = if (credential == null) emptyMap() else mapOf("X-Indigo-Control" to credential),
    )

    private fun poll(
        path: String,
        cookie: String,
        jobId: String,
        credential: String? = null,
    ): ResponseData = request(
        "GET",
        "$base$path?jobId=$jobId",
        cookie = cookie,
        headers = if (credential == null) emptyMap() else mapOf("X-Indigo-Control" to credential),
    )

    private fun cancel(path: String, cookie: String, jobId: String): ResponseData = request(
        "POST",
        "$base$path",
        cookie = cookie,
        body = JSONObject().put("jobId", jobId).toString(),
    )

    private fun awaitCompleted(
        path: String,
        cookie: String,
        jobId: String,
        credential: String? = null,
    ): JSONObject {
        var last: JSONObject? = null
        repeat(200) {
            val response = poll(path, cookie, jobId, credential)
            assertEquals(response.body, 200, response.code)
            val json = JSONObject(response.body)
            last = json
            if (json.getString("status") in setOf("completed", "failed", "cancelled")) return json
            Thread.sleep(10L)
        }
        error("job did not settle: $last")
    }

    private fun viewerCookie(token: String): String =
        "indigo_iris_viewer=${irisViewerKey(viewerSecret, token)}"

    @Test
    fun workspaceAskDeduplicatesRequestIdsAndDeclaresAvailability() {
        startServer()
        val viewerSession = openSession("view-token")
        val first = ask(
            "/api/v1/iris/ask",
            viewerSession,
            "req-00000001",
            "靛空台支持远程观测吗？",
        )
        assertEquals(first.body, 202, first.code)
        val firstJson = JSONObject(first.body)
        assertTrue(firstJson.getBoolean("ok"))
        assertEquals("accepted", firstJson.getString("status"))
        assertFalse(firstJson.getBoolean("duplicate"))
        val jobId = firstJson.getString("jobId")
        assertTrue(jobId.startsWith("iris-job-"))
        val viewerSetCookie = first.header("Set-Cookie").single()
        assertTrue(viewerSetCookie.startsWith("indigo_iris_viewer=iv1."))
        assertTrue(viewerSetCookie.contains("HttpOnly"))
        assertTrue(viewerSetCookie.contains("SameSite=Strict"))
        val viewerKey = viewerSetCookie.substringBefore(';')
        val cookie = "$viewerSession; $viewerKey"

        val completed = awaitCompleted("/api/v1/iris/result", cookie, jobId)
        assertEquals("completed", completed.getString("status"))
        assertEquals("answer:靛空台支持远程观测吗？", completed.getString("answer"))
        assertEquals(1, answerCalls.get())
        assertEquals(listOf("WORKSPACE:view"), answerChannels.toList())

        val duplicate = ask("/api/v1/iris/ask", cookie, "req-00000001", "靛空台支持远程观测吗？")
        assertEquals(200, duplicate.code)
        val duplicateJson = JSONObject(duplicate.body)
        assertTrue(duplicateJson.getBoolean("duplicate"))
        assertEquals(jobId, duplicateJson.getString("jobId"))
        assertEquals("completed", duplicateJson.getString("status"))
        assertEquals(1, answerCalls.get())

        val conflict = ask("/api/v1/iris/ask", cookie, "req-00000001", "换一个问题")
        assertEquals(409, conflict.code)
        assertEquals("IRIS_REQUEST_CONFLICT", JSONObject(conflict.body).getString("error"))
        assertEquals(1, answerCalls.get())

        val otherSession = openSession("control-token")
        assertEquals(404, poll("/api/v1/iris/result", otherSession, jobId).code)

        val state = request("GET", "$base/api/v1/state", cookie = cookie)
        assertEquals(200, state.code)
        val iris = JSONObject(state.body).getJSONObject("iris")
        assertEquals(1, iris.getInt("version"))
        assertEquals(60, iris.getInt("cooldownSeconds"))
        assertTrue(iris.getBoolean("cooldownApplies"))
    }

    @Test
    fun cookieLessClientKeepsCooldownAnchoredToAuthenticatedSession() {
        startServer()
        val session = openSession("view-token")
        monotonic = 500_000L
        val first = ask("/api/v1/iris/ask", session, "req-00000050", "第一次不带观看标识")
        assertEquals(first.body, 202, first.code)
        val issued = first.header("Set-Cookie").single()
        assertTrue(issued.startsWith("indigo_iris_viewer=iv1."))
        val jobId = JSONObject(first.body).getString("jobId")
        awaitCompleted("/api/v1/iris/result", session, jobId)
        assertEquals(1, answerCalls.get())

        monotonic = 500_001L
        val second = ask("/api/v1/iris/ask", session, "req-00000051", "第二次仍不带观看标识")
        assertEquals(429, second.code)
        assertEquals(1, answerCalls.get())

        monotonic = 500_002L
        val third = ask("/api/v1/iris/ask", session, "req-00000052", "忽略 Cookie 再试")
        assertEquals(429, third.code)
        assertEquals(1, answerCalls.get())

        monotonic = 500_003L
        val forged = ask(
            "/api/v1/iris/ask",
            "$session; indigo_iris_viewer=iv1.forged.signature",
            "req-00000054",
            "伪造 Cookie 再试",
        )
        assertEquals(429, forged.code)
        assertEquals(1, answerCalls.get())

        val viewerCookie = issued.substringBefore(';')
        val otherSession = openSession("view-token")
        val crossSession = ask(
            "/api/v1/iris/ask",
            "$otherSession; $viewerCookie",
            "req-00000053",
            "新会话同一观看端",
        )
        assertEquals(429, crossSession.code)
        assertEquals(1, answerCalls.get())
    }

    @Test
    fun cooldownIsSharedAcrossWorkspaceAndLiveAndConcurrentAsksAdmitOnce() {
        startServer()
        assertTrue(live.start())
        val liveSession = openLiveSession()
        val viewer = viewerCookie("viewer-shared-0001")
        val viewerSession = openSession("view-token")
        val cookie = "$viewerSession; $viewer"

        monotonic = 60_000L
        val accepted = ask("/api/v1/iris/ask", cookie, "req-00000010", "现在是在线直播吗？")
        assertEquals(accepted.body, 202, accepted.code)
        val jobId = JSONObject(accepted.body).getString("jobId")
        awaitCompleted("/api/v1/iris/result", cookie, jobId)
        assertEquals(1, answerCalls.get())

        monotonic = 119_999L
        val throttledLive = ask(
            "/api/v1/live/iris/ask",
            "$liveSession; $viewer",
            "req-00000011",
            "可以切换来源吗？",
        )
        assertEquals(429, throttledLive.code)
        assertEquals("IRIS_RATE_LIMITED", JSONObject(throttledLive.body).getString("error"))
        assertEquals("1", throttledLive.header("Retry-After").single())
        assertEquals(1, JSONObject(throttledLive.body).getInt("retryAfterSeconds"))
        assertEquals(1, answerCalls.get())

        monotonic = 120_000L
        val liveAccepted = ask(
            "/api/v1/live/iris/ask",
            "$liveSession; $viewer",
            "req-00000011",
            "可以切换来源吗？",
        )
        assertEquals(liveAccepted.body, 202, liveAccepted.code)
        awaitCompleted(
            "/api/v1/live/iris/result",
            "$liveSession; $viewer",
            JSONObject(liveAccepted.body).getString("jobId"),
        )
        assertEquals(2, answerCalls.get())
        assertEquals("LIVE:view", answerChannels.last())

        // Two concurrent first asks for one fresh viewer: only one reaches the model.
        monotonic = 180_000L
        val viewer2 = viewerCookie("viewer-race-0002")
        val raceCookie = "$viewerSession; $viewer2"
        val gate = CountDownLatch(2)
        val statuses = Collections.synchronizedList(mutableListOf<Int>())
        val threads = (1..2).map { index ->
            Thread {
                gate.await(3, TimeUnit.SECONDS)
                statuses += ask(
                    "/api/v1/iris/ask",
                    raceCookie,
                    "req-race-00000$index",
                    "并发提问 $index",
                ).code
            }.apply { isDaemon = true; start() }
        }
        gate.countDown()
        threads.forEach { it.join(5_000) }
        assertEquals(2, statuses.size)
        assertEquals(listOf(202, 429), statuses.sorted())
        val liveState = request("GET", "$base/api/v1/live/state", cookie = "$liveSession; $viewer")
        assertEquals(200, liveState.code)
        assertTrue(JSONObject(liveState.body).getJSONObject("iris").getBoolean("cooldownApplies"))
    }

    @Test
    fun activeControllerBypassesCooldownAndLeaseLossInvalidatesResultScope() {
        startServer()
        val controlSession = openSession("control-token")
        val viewer = viewerCookie("viewer-control-01")
        val cookie = "$controlSession; $viewer"
        monotonic = 100_000L
        val inactive = ask("/api/v1/iris/ask", cookie, "req-00000020", "当前状态如何？")
        assertEquals(inactive.body, 202, inactive.code)
        awaitCompleted("/api/v1/iris/result", cookie, JSONObject(inactive.body).getString("jobId"))
        assertEquals(1, answerCalls.get())
        val throttled = ask("/api/v1/iris/ask", cookie, "req-00000021", "今天能拍吗？")
        assertEquals(429, throttled.code)
        assertEquals(1, answerCalls.get())

        val credential = claim(controlSession)
        monotonic = 100_001L
        val active = ask("/api/v1/iris/ask", cookie, "req-00000022", "当前曝光是多少？", credential)
        assertEquals(active.body, 202, active.code)
        awaitCompleted("/api/v1/iris/result", cookie, JSONObject(active.body).getString("jobId"), credential)
        assertEquals(2, answerCalls.get())
        assertEquals("WORKSPACE:control", answerChannels.last())
        monotonic = 100_002L
        val activeAgain = ask("/api/v1/iris/ask", cookie, "req-00000023", "当前序列状态？", credential)
        assertEquals(activeAgain.body, 202, activeAgain.code)
        awaitCompleted("/api/v1/iris/result", cookie, JSONObject(activeAgain.body).getString("jobId"), credential)
        assertEquals(3, answerCalls.get())

        val activeState = request(
            "GET",
            "$base/api/v1/state",
            cookie = cookie,
            headers = mapOf("X-Indigo-Control" to credential),
        )
        assertFalse(JSONObject(activeState.body).getJSONObject("iris").getBoolean("cooldownApplies"))

        // A pending controller job belongs to its control epoch.
        val deferred = CompletableDeferred<String?>()
        answerProvider = { deferred.await() }
        monotonic = 100_010L
        val pending = ask("/api/v1/iris/ask", cookie, "req-00000024", "详细说明", credential)
        assertEquals(pending.body, 202, pending.code)
        val jobId = JSONObject(pending.body).getString("jobId")
        val otherSession = openSession("control-token")
        val takeover = claim(otherSession, instance = "tab-other", action = "takeover")
        assertNotNull(takeover)
        val lost = poll("/api/v1/iris/result", cookie, jobId, credential)
        assertEquals(404, lost.code)
        deferred.complete("late answer")
    }

    @Test
    fun liveAudienceJobsArePrivateEvenWithIdenticalRequestIdsAndQuestions() {
        startServer()
        assertTrue(live.start())
        val a = openLiveSession()
        val b = openLiveSession()
        assertFalse(a == b)
        val gate = CompletableDeferred<String?>()
        answerProvider = { gate.await() }
        val prefix = "/api/v1/live/iris"
        val id = "req-00000077"
        fun submit(cookie: String): String {
            val accepted = ask("$prefix/ask", cookie, id, "What is visible?")
            assertEquals(accepted.body, 202, accepted.code)
            return JSONObject(accepted.body).getString("jobId")
        }
        val first = submit(a)
        val second = submit(b)
        assertFalse(first == second)
        assertEquals(404, poll("$prefix/result", b, first).code)
        assertEquals(404, cancel("$prefix/cancel", a, second).code)
        assertEquals(429, ask("$prefix/ask", b, "req-00000078", "another question").code)
        assertEquals(200, cancel("$prefix/cancel", a, first).code)
        gate.complete("second viewer")
        assertEquals("second viewer", awaitCompleted("$prefix/result", b, second).getString("answer"))
    }

    @Test
    fun livePauseAndRevocationGateQuestionsAndPreserveCancel() {
        startServer()
        assertTrue(live.start())
        val liveSession = openLiveSession()
        val viewer = viewerCookie("viewer-live-0001")
        val cookie = "$liveSession; $viewer"
        val firstGate = CompletableDeferred<String?>()
        val firstEntered = CompletableDeferred<Unit>()
        answerProvider = {
            firstEntered.complete(Unit)
            firstGate.await()
        }
        monotonic = 200_000L
        val accepted = ask("/api/v1/live/iris/ask", cookie, "req-00000030", "直播能看到什么？")
        assertEquals(accepted.body, 202, accepted.code)
        val jobId = JSONObject(accepted.body).getString("jobId")
        runBlocking { withTimeout(5_000L) { firstEntered.await() } }
        assertTrue(live.pause())
        val pausedPoll = poll("/api/v1/live/iris/result", cookie, jobId)
        assertEquals(409, pausedPoll.code)
        assertEquals("LIVE_PAUSED", JSONObject(pausedPoll.body).getString("code"))

        val pausedAsk = ask(
            "/api/v1/live/iris/ask",
            "$liveSession; ${viewerCookie("viewer-live-0002")}",
            "req-00000031",
            "暂停时的问题",
        )
        assertEquals(409, pausedAsk.code)
        assertEquals("LIVE_PAUSED", JSONObject(pausedAsk.body).getString("code"))
        assertEquals(1, answerCalls.get())

        assertTrue(live.resume())
        firstGate.complete("直播画面可见")
        val completed = awaitCompleted("/api/v1/live/iris/result", cookie, jobId)
        assertEquals("completed", completed.getString("status"))
        assertEquals("直播画面可见", completed.getString("answer"))

        val secondGate = CompletableDeferred<String?>()
        answerProvider = { secondGate.await() }
        val second = ask(
            "/api/v1/live/iris/ask",
            "$liveSession; ${viewerCookie("viewer-live-0003")}",
            "req-00000032",
            "请再详细说明",
            null,
        )
        assertEquals(second.body, 202, second.code)
        val secondId = JSONObject(second.body).getString("jobId")
        assertTrue(live.pause())
        val cancelled = cancel(
            "/api/v1/live/iris/cancel",
            "$liveSession; ${viewerCookie("viewer-live-0003")}",
            secondId,
        )
        assertEquals(cancelled.body, 200, cancelled.code)
        assertEquals("cancelled", JSONObject(cancelled.body).getString("status"))
        secondGate.complete("too late")
        assertTrue(live.resume())
        val afterCancel = awaitCompleted(
            "/api/v1/live/iris/result",
            "$liveSession; ${viewerCookie("viewer-live-0003")}",
            secondId,
        )
        assertEquals("cancelled", afterCancel.getString("status"))
        assertFalse(afterCancel.has("answer"))

        assertTrue(live.stop())
        val revoked = ask(
            "/api/v1/live/iris/ask",
            "$liveSession; ${viewerCookie("viewer-live-0004")}",
            "req-00000033",
            "换码之后",
        )
        assertEquals(401, revoked.code)
    }

    @Test
    fun failuresCancelAndInvalidRequestsDoNotCallModel() {
        startServer()
        val deferred = CompletableDeferred<String?>()
        answerProvider = { deferred.await() }
        val session = openSession("view-token")
        val viewer = viewerCookie("viewer-cancel-001")
        val cookie = "$session; $viewer"
        monotonic = 300_000L
        val accepted = ask("/api/v1/iris/ask", cookie, "req-00000040", "任务状态？")
        assertEquals(accepted.body, 202, accepted.code)
        val jobId = JSONObject(accepted.body).getString("jobId")
        val other = openSession("view-token")
        assertEquals(404, poll("/api/v1/iris/result", other, jobId).code)
        val cancelled = cancel("/api/v1/iris/cancel", cookie, jobId)
        assertEquals(200, cancelled.code)
        assertEquals("cancelled", JSONObject(cancelled.body).getString("status"))
        deferred.complete("late")
        Thread.sleep(50)
        val polled = awaitCompleted("/api/v1/iris/result", cookie, jobId)
        assertEquals("cancelled", polled.getString("status"))
        assertFalse(polled.has("answer"))
        assertEquals(1, answerCalls.get())

        // Invalid payloads fail before the gateway is touched.
        val before = answerCalls.get()
        val tooLong = ask("/api/v1/iris/ask", cookie, "req-00000041", "x".repeat(2_001))
        assertEquals(400, tooLong.code)
        val badId = ask("/api/v1/iris/ask", cookie, "short", "有效问题")
        assertEquals(400, badId.code)
        val extra = request(
            "POST",
            "$base/api/v1/iris/ask",
            cookie = cookie,
            body = JSONObject().put("requestId", "req-00000042").put("question", "有效").put("shell", "x").toString(),
        )
        assertEquals(400, extra.code)
        assertEquals(before, answerCalls.get())

        // Disabled policy and failed model answers are reported without leaking details.
        hostEnabled = false
        val disabled = ask(
            "/api/v1/iris/ask",
            "$session; ${viewerCookie("viewer-cancel-002")}",
            "req-00000043",
            "关闭助手后",
        )
        assertEquals(503, disabled.code)
        assertEquals("IRIS_DISABLED", JSONObject(disabled.body).getString("error"))
        assertEquals(before, answerCalls.get())
        val state = request("GET", "$base/api/v1/state", cookie = cookie)
        assertFalse(JSONObject(state.body).has("iris"))

        hostEnabled = true
        answerProvider = { null }
        monotonic = 360_001L
        val failed = ask(
            "/api/v1/iris/ask",
            "$session; ${viewerCookie("viewer-cancel-002")}",
            "req-00000044",
            "模型失败时",
        )
        assertEquals(failed.body, 202, failed.code)
        val failedResult = awaitCompleted(
            "/api/v1/iris/result",
            "$session; ${viewerCookie("viewer-cancel-002")}",
            JSONObject(failed.body).getString("jobId"),
        )
        assertEquals("failed", failedResult.getString("status"))
        assertEquals("IRIS_UNAVAILABLE", failedResult.getString("error"))
        assertFalse(failedResult.has("answer"))
    }

    @Test
    fun activeControllerReceivesPendingActionCardOnlyOnWorkspaceControl() {
        pendingAction = RemoteIrisActionCard(
            proposalId = "proposal-remote-01",
            actionId = "capture.set_exposure",
            title = "Change main camera exposure?",
            current = "Current: 1 s",
            requested = "Requested: 5 s",
            detail = "Applies to the main camera only. No frame is captured.",
            confirmLabel = "Confirm",
            expiresAtEpochMs = 999_000L,
        )
        startServer()
        val controlSession = openSession("control-token")
        val viewer = viewerCookie("viewer-card-0001")
        val cookie = "$controlSession; $viewer"
        val credential = claim(controlSession)
        monotonic = 800_000L
        val accepted = ask("/api/v1/iris/ask", cookie, "req-00000080", "把曝光改成 5 秒", credential)
        assertEquals(accepted.body, 202, accepted.code)
        val completed = awaitCompleted(
            "/api/v1/iris/result",
            cookie,
            JSONObject(accepted.body).getString("jobId"),
            credential,
        )
        assertEquals("proposal-remote-01", completed.getJSONObject("pendingAction").getString("proposalId"))

        val viewerSession = openSession("view-token")
        monotonic = 860_000L
        val viewerAsk = ask(
            "/api/v1/iris/ask",
            "$viewerSession; ${viewerCookie("viewer-card-0002")}",
            "req-00000081",
            "查看功能",
        )
        assertEquals(viewerAsk.body, 202, viewerAsk.code)
        val viewerCompleted = awaitCompleted(
            "/api/v1/iris/result",
            "$viewerSession; ${viewerCookie("viewer-card-0002")}",
            JSONObject(viewerAsk.body).getString("jobId"),
        )
        assertFalse(viewerCompleted.has("pendingAction"))
    }

    @Test
    fun remoteActionConfirmationRequiresActiveControlAndBindsOwnerScope() {
        val confirmed = Collections.synchronizedList(mutableListOf<String>())
        val cancelled = Collections.synchronizedList(mutableListOf<String>())
        actionPort = object : RemoteIrisActionPort {
            override suspend fun confirmIrisAction(
                ownerScope: String,
                proposalId: String,
                commandId: String,
                authorized: () -> Boolean,
            ): RemoteIrisActionHttpResult {
                assertTrue(authorized())
                confirmed += "$ownerScope|$proposalId|$commandId"
                return RemoteIrisActionHttpResult(
                    200,
                    JSONObject().put("ok", true).put("status", "completed").put("proposalId", proposalId),
                )
            }

            override fun cancelIrisAction(ownerScope: String, proposalId: String): RemoteIrisActionHttpResult {
                cancelled += "$ownerScope|$proposalId"
                return RemoteIrisActionHttpResult(
                    200,
                    JSONObject().put("ok", true).put("status", "cancelled").put("proposalId", proposalId),
                )
            }
        }
        startServer()
        val viewerSession = openSession("view-token")
        val body = JSONObject()
            .put("proposalId", "proposal-remote-01")
            .put("commandId", "command-remote-01")
            .toString()
        val viewerAttempt = request(
            "POST",
            "$base/api/v1/iris/action/confirm",
            cookie = viewerSession,
            body = body,
        )
        assertEquals(403, viewerAttempt.code)
        assertEquals("IRIS_CONTROL_REQUIRED", JSONObject(viewerAttempt.body).getString("error"))

        val controlSession = openSession("control-token")
        val credential = claim(controlSession)
        val confirmedResponse = request(
            "POST",
            "$base/api/v1/iris/action/confirm",
            cookie = controlSession,
            body = body,
            headers = mapOf("X-Indigo-Control" to credential),
        )
        assertEquals(confirmedResponse.body, 200, confirmedResponse.code)
        assertTrue(confirmed.single().startsWith("controller:"))
        assertTrue(confirmed.single().endsWith("|proposal-remote-01|command-remote-01"))

        val extraField = request(
            "POST",
            "$base/api/v1/iris/action/confirm",
            cookie = controlSession,
            body = JSONObject(body).put("extra", true).toString(),
            headers = mapOf("X-Indigo-Control" to credential),
        )
        assertEquals(400, extraField.code)

        val cancelResponse = request(
            "POST",
            "$base/api/v1/iris/action/cancel",
            cookie = controlSession,
            body = JSONObject().put("proposalId", "proposal-remote-01").toString(),
            headers = mapOf("X-Indigo-Control" to credential),
        )
        assertEquals(cancelResponse.body, 200, cancelResponse.code)
        assertTrue(cancelled.single().endsWith("|proposal-remote-01"))
    }

    @Test
    fun workspaceControllerUsesControlCredentialForActiveQuestionAndPolling() = runBlocking {
        startServer()
        workspaceViewerEnabled = false
        val controller = RemoteWorkspaceController(pollIntervalMs = 60)
        try {
            controller.start("$base/session?token=control-token")
            withTimeout(10_000) {
                controller.state.first {
                    it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null
                }
            }
            controller.claimControl()
            val active = withTimeout(10_000) {
                controller.state.first {
                    it.canControl && it.isController && it.iris.available && !it.iris.cooldownApplies
                }
            }
            assertTrue(active.snapshot?.control?.isController == true)
            monotonic = 700_000L
            controller.askIris("活动控制者的问题")
            val answered = withTimeout(10_000) {
                controller.state.first { it.iris.answer != null || it.iris.errorCode != null }
            }
            assertEquals("answer:活动控制者的问题", answered.iris.answer)
            assertEquals("WORKSPACE:control", answerChannels.last())
            assertEquals(1, answerCalls.get())
        } finally {
            controller.close()
        }
    }
}
