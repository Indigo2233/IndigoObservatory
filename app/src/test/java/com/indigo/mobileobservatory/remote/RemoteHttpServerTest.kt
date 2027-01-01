package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.horizon.HorizonPoint
import com.indigo.mobileobservatory.horizon.HorizonProfile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteHttpServerTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun idleExpiryReleasesTheInspectionSlotWithoutWaitingForAnotherHttpRequest() = runTest {
        val authority = RemoteControlAuthority(leaseDurationMs = 100, clock = { testScheduler.currentTime },
            expiryScope = backgroundScope)
        val reading = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int) = "{}"
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope) = error("Unused")
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(0, RemoteCredentials("control-token", "view-token"), host, "",
            controlAuthority = authority, inspect = { context, query ->
                if (query["action"] == "measure") runBlocking {
                    val active = coroutineContext[Job]!!
                    authority.onLeaseLost = { _, epoch -> if (context.control.epoch == epoch) active.cancel() }
                    reading.countDown()
                    try { awaitCancellation() } finally { cancelled.countDown() }
                }
                RemoteInspectionPayload(JSONObject().put("ok", true))
            })
        val pool = Executors.newSingleThreadExecutor()
        server.start(3_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val session = request("$base/session?token=control-token", followRedirects = false)
            val cookie = checkNotNull(session.second["Set-Cookie"]?.singleOrNull())
            fun claim() = JSONObject(controlRequest("$base/api/v1/control", cookie, "test", "claim").second.body)
            fun inspect(grant: JSONObject, action: String) = request(
                "$base/api/v1/inspection?action=$action&epoch=${grant.getJSONObject("control").getLong("epoch")}",
                cookie = cookie, headers = mapOf("X-Indigo-Control" to grant.getString("credential")))
            val first = claim()
            val pending = pool.submit(Callable { inspect(first, "measure") })
            assertTrue(reading.await(3, TimeUnit.SECONDS))
            testScheduler.advanceTimeBy(101)
            assertTrue(cancelled.await(2, TimeUnit.SECONDS))
            val failed = pending.get(2, TimeUnit.SECONDS)
            assertEquals(409, failed.first)
            assertEquals("control_lost", JSONObject(failed.second.body).getString("code"))
            assertEquals(200, inspect(claim(), "pin").first)
        } finally {
            authority.revoke()
            pool.shutdownNow()
            server.stop()
        }
    }

    @Test
    fun pendingInspectionCanBeCancelledWhileTheReadSlotIsBusyOnlyByItsCurrentLease() {
        val entered = CountDownLatch(1)
        val released = CountDownLatch(1)
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int) = "{}"
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope) = error("Unused")
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), host, "<html></html>",
            inspect = inspect@{ _, query ->
                check(query["request"] == "pin-a")
                if (query["action"] == "png") return@inspect RemoteInspectionPayload(
                    "image/png", byteArrayOf(1, 2, 3, 99, 100), 3
                )
                when (query["action"]) {
                    "io" -> throw java.io.IOException("private file")
                    "budget" -> throw IllegalArgumentException("memory_budget")
                    "missing" -> throw NoSuchElementException()
                    "changed" -> error("source_changed")
                    "gone" -> error("session_gone")
                    "reviewThumb" -> throw NoSuchElementException()
                    "invalid" -> throw IllegalArgumentException()
                    "cancelled" -> throw java.util.concurrent.CancellationException()
                }
                if (query["action"] == "cancelOpen") released.countDown()
                else {
                    entered.countDown()
                    check(released.await(5, TimeUnit.SECONDS))
                }
                RemoteInspectionPayload(JSONObject().put("ok", true))
            }
        )
        val pool = Executors.newSingleThreadExecutor()
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val session = request("$base/session?token=control-token", followRedirects = false)
            val cookie = checkNotNull(session.second["Set-Cookie"]?.singleOrNull())
            val claim = JSONObject(controlRequest("$base/api/v1/control", cookie, "inspection-test", "claim").second.body)
            val epoch = claim.getJSONObject("control").getLong("epoch")
            val control = mapOf("X-Indigo-Control" to claim.getString("credential"))
            fun send(action: String, grant: Long = epoch) = request(
                "$base/api/v1/inspection?action=$action&epoch=$grant&request=pin-a",
                cookie = cookie, headers = control
            )
            val pending = pool.submit(Callable { send("pin").first })
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            // The thumbnail is dispatched even while a pin holds the inspection permit.
            assertEquals(404, send("reviewThumb").first)
            val busy = send("pin")
            assertEquals(409, busy.first)
            assertEquals("busy", JSONObject(busy.second.body).getString("code"))
            val revoked = send("cancelOpen", epoch - 1)
            assertEquals(409, revoked.first)
            assertEquals("control_lost", JSONObject(revoked.second.body).getString("code"))
            assertEquals(1L, released.count)
            assertEquals(200, send("cancelOpen").first)
            assertEquals(200, send("pin").first)
            assertEquals(200, pending.get(3, TimeUnit.SECONDS))
            assertEquals(404, send("missing").first)
            assertEquals(404, send("cancelled").first)
            assertTrue(send("png").second.bytes.contentEquals(byteArrayOf(1, 2, 3)))
            assertEquals(404, send("gone").first)
            val changed = send("changed")
            assertEquals(409, changed.first)
            assertEquals("source_changed", JSONObject(changed.second.body).getString("code"))
            assertEquals(400, send("invalid").first)
            assertEquals(503, send("budget").first)
            val failed = send("io")
            assertEquals(503, failed.first)
            assertFalse(failed.second.body.contains("private file"))
        } finally {
            released.countDown()
            pool.shutdownNow()
            server.stop()
        }
    }

    @Test
    fun draftConflictStaysPrivateAndCanBeDismissedDuringAReviewRead() {
        val reading = CountDownLatch(1)
        val dismissed = CountDownLatch(1)
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int) = error("No private projection")
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope) = error("Unused")
            override fun clientsChanged(clients: Int) = Unit
        }
        val live = RemoteLiveBroadcast(watchCodeFactory = { "watch-quality" })
        val server = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), host, "<html></html>",
            liveBroadcast = live,
            review = { _, data ->
                when (data.getString("action")) {
                    "io" -> throw java.io.IOException()
                    "expired" -> throw NoSuchElementException()
                    "submit" -> JSONObject().put("status", "conflict").put("proposal", "private-proposal")
                    "page" -> {
                        reading.countDown()
                        check(dismissed.await(8, TimeUnit.SECONDS))
                        JSONObject().put("key", "private-review")
                    }
                    "cancelReplacement" -> {
                        check(data.getString("proposal") == "private-proposal")
                        dismissed.countDown()
                        JSONObject().put("ok", true)
                    }
                    else -> error("Unexpected review action")
                }
            }
        )
        val pool = Executors.newSingleThreadExecutor()
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            fun cookie(path: String) = checkNotNull(
                request("$base/$path", followRedirects = false).second["Set-Cookie"]?.singleOrNull()
            ).substringBefore(';')
            val owner = cookie("session?token=control-token")
            val viewer = cookie("session?token=view-token")
            val claim = JSONObject(controlRequest("$base/api/v1/control", owner, "review-test", "claim").second.body)
            val epoch = claim.getJSONObject("control").getLong("epoch")
            val control = mapOf("X-Indigo-Control" to claim.getString("credential"))
            fun send(action: String, client: String = owner, grant: Long = epoch) = request(
                "$base/api/v1/inspection/review", "POST", client,
                JSONObject().put("action", action).put("key", "private-review").put("epoch", grant)
                    .put("proposal", "private-proposal").toString(), headers = control
            )
            assertEquals(503, send("io").first)
            assertEquals(404, send("expired").first)
            val conflict = send("submit")
            assertEquals(200, conflict.first)
            assertEquals("private-proposal", JSONObject(conflict.second.body).getString("proposal"))
            check(live.start(RemoteLiveBroadcastConfig()))
            val audience = cookie("live?code=watch-quality")
            val state = request("$base/api/v1/live/state", cookie = audience)
            assertEquals(200, state.first)
            assertFalse(state.second.body.contains("private-"))
            val page = pool.submit(Callable { send("page").first })
            assertTrue(reading.await(3, TimeUnit.SECONDS))
            val busy = send("page")
            assertEquals(409, busy.first)
            assertEquals("busy", JSONObject(busy.second.body).getString("code"))
            assertEquals(401, send("cancelReplacement", audience).first)
            assertEquals(403, send("cancelReplacement", viewer).first)
            assertEquals(409, send("cancelReplacement", grant = epoch - 1).first)
            assertEquals(1L, dismissed.count)
            assertEquals(200, send("cancelReplacement").first)
            assertEquals(200, page.get(3, TimeUnit.SECONDS))
        } finally {
            dismissed.countDown()
            pool.shutdownNow()
            server.stop()
        }
    }

    @Test
    fun focusRequestCannotReuseTheJpegOfADisconnectedCamera() {
        var main: EncodedRemoteFrame? = EncodedRemoteFrame(7, 1_000, byteArrayOf(1), 1L)
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int) = "{}"
            override fun frame(kind: String) = main
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String = error("unexpected")
            override fun clientsChanged(clients: Int) = Unit
        }
        var measurements = 0
        val server = RemoteHttpServer(0, RemoteCredentials("control-token", "view-token"), host, "",
            previewFocus = { _, _, _ -> measurements++; "{}" })
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val session = request("$base/session?token=control-token", followRedirects = false)
            val cookie = requireNotNull(session.second["Set-Cookie"]?.singleOrNull())
            val control = mapOf("X-Indigo-Control" to claimCredential(base, cookie, "focus"))
            fun get(path: String) = request("$base/api/v1/$path", cookie = cookie, headers = control).first
            val query = "focus/preview?sequence=7&target=STAR&x=0&y=0&w=16&h=16"
            assertEquals(200, get("frame/main.jpg"))
            main = main?.copy(sequence = 8)
            assertEquals(200, get(query))
            main = null
            assertEquals(404, get(query))
            main = EncodedRemoteFrame(9, 2_000, byteArrayOf(2), 2L)
            assertEquals(404, get(query))
            assertEquals(1, measurements)
        } finally {
            server.stop()
        }
    }

    @Test
    fun tokenExchangeProtectsStateFramesAndControlCommands() {
        val commands = mutableListOf<RemoteCommandEnvelope>()
        var frameCalls = 0
        var inspections = 0
        var reviews = 0
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2))
                    .put("clients", clients)
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? {
                frameCalls += 1
                return EncodedRemoteFrame(
                    7,
                    1_000,
                    byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte())
                )
            }

            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String {
                commands += command
                return RemoteCommandCodec.accepted("accepted", command.commandId)
            }

            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>remote</title>",
            inspect = { context, query ->
                inspections++
                check(context.checkControl())
                RemoteInspectionPayload(JSONObject().put("run", query.getValue("run")))
            },
            review = { context, request ->
                check(context.checkControl() && context.control.epoch == request.getLong("epoch"))
                reviews++
                JSONObject().put("key", "private-review")
            }
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val unauthorized = request("$base/api/v1/state")
            assertEquals(401, unauthorized.first)

            val session = request("$base/session?token=control-token", followRedirects = false)
            assertTrue(session.first in 300..399)
            val cookie = session.second["Set-Cookie"]?.singleOrNull()
            assertNotNull(cookie)
            assertTrue(cookie!!.contains("HttpOnly"))
            assertTrue(cookie.contains("SameSite=Strict"))
            val sessionId = cookie.substringAfter("indigo_remote=").substringBefore(';')

            // Opening a control link only grants claim eligibility.
            val passiveState = request("$base/api/v1/state", cookie = cookie)
            assertEquals(200, passiveState.first)
            val passiveJson = JSONObject(passiveState.second.body)
            assertEquals("control", passiveJson.getString("role"))
            assertFalse(passiveJson.getJSONObject("control").getBoolean("isController"))
            assertFalse(passiveJson.getJSONObject("control").getBoolean("held"))
            assertFalse(passiveState.second.body.contains(sessionId))

            val passiveCommand = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = """{"commandId":"capture-test-0000","type":"capture.snapshot"}"""
            )
            assertEquals(409, passiveCommand.first)
            assertTrue(commands.isEmpty())

            // Viewers may load the approved main/stack channels, not the guide channel.
            val viewerMain = request("$base/api/v1/frame/main.jpg", cookie = cookie)
            assertEquals(200, viewerMain.first)
            assertEquals("image/jpeg", viewerMain.second["Content-Type"]?.singleOrNull())
            assertEquals(1, frameCalls)
            assertEquals(403, request("$base/api/v1/frame/guide.jpg", cookie = cookie).first)
            assertEquals(1, frameCalls)

            val claim = controlRequest(
                "$base/api/v1/control", cookie, "tab-a", "claim"
            )
            assertEquals(200, claim.first)
            val claimJson = JSONObject(claim.second.body)
            assertTrue(claimJson.getBoolean("ok"))
            val credential = claimJson.getString("credential")
            assertTrue(credential.startsWith("ctl-"))
            assertTrue(claimJson.getJSONObject("control").getBoolean("isController"))
            val epoch = claimJson.getJSONObject("control").getLong("epoch")
            assertTrue(epoch > 0L)

            val inspectUrl = "$base/api/v1/inspection?action=history&run=abcdef&end=1&epoch="
            val control = mapOf("X-Indigo-Control" to credential)
            assertEquals(401, request(inspectUrl + epoch).first)
            assertEquals(409, request(inspectUrl + epoch, cookie = cookie).first)
            assertEquals(409, request(inspectUrl + (epoch - 1), cookie = cookie, headers = control).first)
            assertEquals(400, request(inspectUrl + epoch + "&run=second", cookie = cookie, headers = control).first)
            assertEquals(0, inspections)
            val reviewUrl = "$base/api/v1/inspection/review"
            val openReview = JSONObject().put("action", "open").put("epoch", epoch)
            fun open(cookie: String, headers: Map<String, String>, body: JSONObject = openReview) =
                request(reviewUrl, "POST", cookie, body.toString(), headers = headers)
            assertEquals(409, open(cookie, emptyMap()).first)
            assertEquals(409, open(cookie, control, JSONObject().put("epoch", epoch - 1)).first)
            assertEquals(400, request(reviewUrl, "POST", cookie, "{}", "text/plain", control).first)
            val prefix = JSONObject(openReview.toString()).put("note", "星".repeat(32_000)).toString()
            val limit = prefix + " ".repeat(96 * 1024 - prefix.toByteArray().size)
            assertEquals(400, request(reviewUrl, "POST", cookie, limit + " ", headers = control).first)
            assertEquals(0, reviews)
            val group = request(reviewUrl, "POST", cookie, limit, headers = control)
            assertEquals(200, group.first)
            assertTrue(group.second.body.contains("private-review"))
            assertEquals(1, reviews)
            val privateHistory = request(inspectUrl + epoch, cookie = cookie, headers = control)
            assertEquals(200, privateHistory.first)
            assertEquals("abcdef", JSONObject(privateHistory.second.body).getString("run"))
            assertEquals(1, inspections)

            // Another tab sharing the same browser cookie cannot reuse that
            // session to obtain a second control instance.
            val siblingTab = controlRequest("$base/api/v1/control", cookie, "tab-a2", "claim")
            assertEquals(409, siblingTab.first)
            assertFalse(JSONObject(siblingTab.second.body).getBoolean("ok"))

            val activeState = request(
                "$base/api/v1/state",
                cookie = cookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, activeState.first)
            val activeJson = JSONObject(activeState.second.body)
            assertTrue(activeJson.getJSONObject("control").getBoolean("isController"))
            assertEquals(epoch, activeJson.getJSONObject("control").getLong("epoch"))
            assertFalse(activeState.second.body.contains(sessionId))

            val guide = request(
                "$base/api/v1/frame/guide.jpg",
                cookie = cookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, guide.first)
            assertEquals(2, frameCalls)

            val commandBody = """{"commandId":"capture-test-0001","type":"capture.snapshot"}"""
            val command = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = commandBody,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, command.first)
            assertEquals(listOf(RemoteCommand.CaptureSnapshot), commands.map(RemoteCommandEnvelope::command))
            assertEquals("false", command.second["X-Indigo-Command-Replayed"]?.singleOrNull())

            val replay = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = commandBody,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, replay.first)
            assertEquals("true", replay.second["X-Indigo-Command-Replayed"]?.singleOrNull())
            assertEquals(1, commands.size)

            val conflictingReplay = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = """{"commandId":"capture-test-0001","type":"mount.stop"}""",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(409, conflictingReplay.first)
            assertEquals(1, commands.size)

            // A second control-eligible session stays read-only until it takes over explicitly.
            val secondSession = request("$base/session?token=control-token&client=android", followRedirects = false)
            val secondCookie = secondSession.second["Set-Cookie"]?.singleOrNull()
            assertNotNull(secondCookie)
            val secondClaim = controlRequest(
                "$base/api/v1/control", secondCookie!!, "tab-b", "claim"
            )
            assertEquals(409, secondClaim.first)
            val secondClaimJson = JSONObject(secondClaim.second.body)
            assertFalse(secondClaimJson.getBoolean("ok"))
            assertTrue(secondClaimJson.getJSONObject("control").getBoolean("held"))
            assertFalse(secondClaimJson.getJSONObject("control").getBoolean("isController"))

            val secondState = request("$base/api/v1/state", cookie = secondCookie)
            assertEquals(200, secondState.first)
            val secondStateJson = JSONObject(secondState.second.body)
            assertFalse(secondStateJson.getJSONObject("control").getBoolean("isController"))
            assertTrue(secondStateJson.getJSONObject("control").getBoolean("held"))
            val blocked = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = secondCookie,
                body = """{"commandId":"capture-test-0002","type":"capture.snapshot"}"""
            )
            assertEquals(409, blocked.first)
            assertEquals(1, commands.size)

            val takeover = controlRequest(
                "$base/api/v1/control", secondCookie, "tab-b", "takeover"
            )
            assertEquals(200, takeover.first)
            val takeoverJson = JSONObject(takeover.second.body)
            val secondCredential = takeoverJson.getString("credential")
            assertTrue(takeoverJson.getJSONObject("control").getLong("epoch") > epoch)

            // The old in-memory credential and epoch are no longer accepted.
            assertEquals(409, request(inspectUrl + epoch, cookie = cookie, headers = control).first)
            assertEquals(409, request(inspectUrl + epoch, cookie = secondCookie,
                headers = mapOf("X-Indigo-Control" to secondCredential)).first)
            val staleCommand = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = """{"commandId":"capture-test-0003","type":"capture.snapshot"}""",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(409, staleCommand.first)
            assertEquals(1, commands.size)
            val staleState = request(
                "$base/api/v1/state",
                cookie = cookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            val staleStateJson = JSONObject(staleState.second.body)
            assertFalse(staleStateJson.getJSONObject("control").getBoolean("isController"))
            assertTrue(staleStateJson.getJSONObject("control").getBoolean("held"))

            val takeoverCommand = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = secondCookie,
                body = """{"commandId":"capture-test-0004","type":"capture.snapshot"}""",
                headers = mapOf("X-Indigo-Control" to secondCredential)
            )
            assertEquals(200, takeoverCommand.first)
            assertEquals(2, commands.size)

            val heartbeat = controlRequest(
                "$base/api/v1/control",
                secondCookie,
                "tab-b",
                "heartbeat",
                credential = secondCredential
            )
            assertEquals(200, heartbeat.first)
            assertTrue(JSONObject(heartbeat.second.body).getJSONObject("control").getBoolean("isController"))

            val release = controlRequest(
                "$base/api/v1/control",
                secondCookie,
                "tab-b",
                "release",
                credential = secondCredential
            )
            assertEquals(200, release.first)
            assertFalse(JSONObject(release.second.body).getJSONObject("control").getBoolean("held"))
            val afterRelease = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = secondCookie,
                body = """{"commandId":"capture-test-0005","type":"capture.snapshot"}""",
                headers = mapOf("X-Indigo-Control" to secondCredential)
            )
            assertEquals(409, afterRelease.first)

            val viewerSession = request("$base/session?token=view-token", followRedirects = false)
            assertTrue(viewerSession.first in 300..399)
            val viewerCookie = viewerSession.second["Set-Cookie"]?.singleOrNull()
            assertNotNull(viewerCookie)
            assertEquals(403, request(inspectUrl + epoch, cookie = viewerCookie, headers = control).first)
            assertEquals(403, open(requireNotNull(viewerCookie), control).first)
            assertEquals(409, open(cookie, control).first)
            assertEquals(1, reviews)
            assertEquals(1, inspections)
            val viewerState = request("$base/api/v1/state", cookie = viewerCookie)
            assertEquals(200, viewerState.first)
            assertEquals("view", JSONObject(viewerState.second.body).getString("role"))
            assertEquals(
                403,
                request("$base/api/v1/frame/guide.jpg", cookie = viewerCookie).first
            )
            val viewerCommand = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = viewerCookie,
                body = """{"commandId":"viewer-command-0001","type":"capture.snapshot"}"""
            )
            assertEquals(403, viewerCommand.first)
            assertEquals(
                403,
                controlRequest("$base/api/v1/control", viewerCookie!!, "viewer", "claim").first
            )
        } finally {
            server.stop()
        }
    }

    @Test
    fun fileUploadRequiresControllerAndBinaryContentType() {
        var called = false
        var received = ""
        val host = object : RemoteHostPort, RemoteMediaImportPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.accepted("accepted", command.commandId)
            override fun clientsChanged(clients: Int) = Unit
            override fun importRemoteMedia(
                context: RemoteRequestContext,
                name: String,
                mime: String?,
                length: Long,
                input: java.io.InputStream
            ): RemoteImportResult {
                called = true
                if (name == "partial.jpg") {
                    input.read()
                    return RemoteImportResult(415, """{"ok":false}""")
                }
                val bytes = ByteArray(length.toInt())
                var offset = 0
                while (offset < bytes.size) {
                    val read = input.read(bytes, offset, bytes.size - offset)
                    if (read < 0) break
                    offset += read
                }
                received = bytes.copyOf(offset).toString(Charsets.UTF_8)
                return RemoteImportResult(
                    200,
                    JSONObject().put("ok", true).put("name", name).put("size", length).toString()
                )
            }
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>remote</title>"
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val viewCookie = request("$base/session?token=view-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val controlCookie = request("$base/session?token=control-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val credential = claimCredential(base, controlCookie, "upload-tab")

            val viewer = request(
                "$base/api/v1/files/import?name=photo.jpg",
                method = "POST",
                cookie = viewCookie,
                body = "hello",
                contentType = "application/octet-stream"
            )
            assertEquals(403, viewer.first)
            assertFalse(called)

            val unclaimed = request(
                "$base/api/v1/files/import?name=photo.jpg",
                method = "POST",
                cookie = controlCookie,
                body = "hello",
                contentType = "application/octet-stream"
            )
            assertEquals(409, unclaimed.first)
            assertFalse(called)

            val wrongType = request(
                "$base/api/v1/files/import?name=photo.jpg",
                method = "POST",
                cookie = controlCookie,
                body = "hello",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(400, wrongType.first)
            assertFalse(called)

            val uploaded = request(
                "$base/api/v1/files/import?name=photo.jpg",
                method = "POST",
                cookie = controlCookie,
                body = "hello",
                contentType = "application/octet-stream",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, uploaded.first)
            assertTrue(called)
            assertEquals("hello", received)

            // A port may reject the stream after inspecting only its first byte.
            val port = server.listeningPort
            val address = "127.0.0.1:$port"
            val responses = keepAliveSequence(port) { completed ->
                when (completed.size) {
                    0 -> webRequest(
                        "POST", "/api/v1/files/import?name=partial.jpg", address, controlCookie, "upload-tab",
                        credential, "application/octet-stream", base, "remainder"
                    )
                    1 -> webRequest(
                        "POST", "/api/v1/files/import?name=good.jpg", address, controlCookie, "upload-tab",
                        credential, "application/octet-stream", base, "recovered"
                    )
                    2 -> webRequest("GET", "/healthz", address, controlCookie, "upload-tab")
                    else -> null
                }
            }
            assertEquals(listOf(415, 200, 200), responses.map { it.status })
            assertEquals("recovered", received)
        } finally {
            server.stop()
        }
    }

    @Test
    fun fileListDownloadTicketAndDirectAccessRequireActiveController() {
        val root = Files.createTempDirectory("indigo-http-files").toFile()
        val captures = File(root, "captures").apply { mkdirs() }
        val shot = File(captures, "JPG/shot.jpg").apply {
            parentFile?.mkdirs()
            writeText("test-content")
        }
        val repository = RemoteFileRepository(captures, null)
        val authority = RemoteControlAuthority()
        val revokeOnOpen = java.util.concurrent.atomic.AtomicBoolean(false)
        val failOnOpen = java.util.concurrent.atomic.AtomicBoolean(false)
        val host = object : RemoteHostPort, RemoteFilePort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject().put("version", 2))
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.accepted("accepted", command.commandId)
            override fun clientsChanged(clients: Int) = Unit
            override fun listRemoteFiles(
                context: RemoteRequestContext,
                scope: String?,
                offset: Int,
                limit: Int,
                query: String?
            ): String {
                if (query == "revoke") {
                    authority.revoke()
                    require(context.checkControl())
                }
                return RemoteFileRepository.pageJson(repository.list(scope, offset, limit, query))
            }

            override fun openRemoteFile(context: RemoteRequestContext, id: String): RemoteFileDownload? {
                if (revokeOnOpen.get()) authority.revoke()
                if (failOnOpen.get()) error("PRIVATE-DEVICE-ERROR")
                val entry = repository.find(id) ?: return null
                return RemoteFileDownload(entry.file, RemoteFileRepository.mimeType(entry.kind), entry.name)
            }
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>remote</title>",
            controlAuthority = authority,
            renderPreview = { source, frame, authorized ->
                check(authorized())
                check(source.name == "shot.jpg")
                RemoteFilePreview("preview-$frame:${source.readText()}".toByteArray(), 4)
            }
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val controlCookie = request("$base/session?token=control-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val secondControlCookie = request("$base/session?token=control-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val viewCookie = request("$base/session?token=view-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            assertTrue(controlCookie.startsWith("indigo_remote="))
            assertTrue(secondControlCookie.startsWith("indigo_remote="))
            assertTrue(viewCookie.startsWith("indigo_remote="))
            val credential = claimCredential(base, controlCookie, "files-tab")
            assertEquals(
                409,
                controlRequest("$base/api/v1/control", secondControlCookie, "other-tab", "claim").first
            )

            assertEquals(403, request("$base/api/v1/files", cookie = viewCookie).first)
            assertEquals(409, request("$base/api/v1/files", cookie = controlCookie).first)
            val listing = request(
                "$base/api/v1/files?scope=captures",
                cookie = controlCookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, listing.first)
            val rootJson = JSONObject(listing.second.body)
            val entry = rootJson.getJSONArray("files").getJSONObject(0)
            val id = entry.getString("id")
            assertTrue(id.startsWith("f-"))
            assertEquals("shot.jpg", entry.getString("name"))
            assertFalse(listing.second.body.contains(captures.absolutePath.replace("\\", "\\\\")))

            assertEquals(403, request("$base/api/v1/files/$id", cookie = viewCookie).first)
            assertEquals(409, request("$base/api/v1/files/$id", cookie = secondControlCookie).first)
            assertEquals(409, request("$base/api/v1/files/$id", cookie = controlCookie).first)
            val preview = "$base/api/v1/files/$id/preview"
            val headers = mapOf("X-Indigo-Control" to credential)
            assertEquals(403, request("$preview?frame=1", cookie = viewCookie).first)
            assertEquals(409, request("$preview?frame=1", cookie = secondControlCookie, headers = headers).first)
            assertEquals(409, request("$preview?frame=1", cookie = controlCookie).first)
            assertEquals(400, request("$preview?frame=-1", cookie = controlCookie, headers = headers).first)
            assertEquals(404, request("$preview?frame=4", cookie = controlCookie, headers = headers).first)
            val revision = entry.getString("contentRevision")
            fun pinned(token: String) = request("$preview?frame=2&revision=$token", cookie = controlCookie, headers = headers)
            val initial = pinned(revision)
            assertEquals(200, initial.first)
            assertEquals("preview-2:test-content", initial.second.body)
            val time = Files.getLastModifiedTime(shot.toPath())
            val length = shot.length()
            shot.writeText("file-content")
            Files.setLastModifiedTime(shot.toPath(), time)
            assertEquals(length, shot.length())
            assertEquals(time, Files.getLastModifiedTime(shot.toPath()))
            assertEquals(404, pinned(revision).first)
            val refreshed = request("$base/api/v1/files?scope=captures", cookie = controlCookie, headers = headers)
            assertEquals(200, refreshed.first)
            val updated = JSONObject(refreshed.second.body).getJSONArray("files").getJSONObject(0)
            assertEquals(id, updated.getString("id"))
            val current = pinned(updated.getString("contentRevision"))
            assertEquals(200, current.first)
            assertEquals("preview-2:file-content", current.second.body)
            val sample = request("$preview?frame=2", cookie = controlCookie, headers = headers)
            assertEquals(200, sample.first)
            assertEquals("preview-2:file-content", sample.second.body)
            assertEquals("4", sample.second["X-Indigo-Frame-Count"]!!.single())
            val download = request(
                "$base/api/v1/files/$id",
                cookie = controlCookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, download.first)
            assertEquals("file-content", download.second.body)
            assertTrue(download.second["Content-Disposition"]!!.single().contains("shot.jpg"))
            assertTrue(download.second["Content-Disposition"]!!.single().contains("attachment"))

            // Browser anchors cannot add a control header: issue a single-use ticket instead.
            val ticketDenied = request(
                "$base/api/v1/files/$id/ticket",
                method = "POST",
                cookie = controlCookie,
                body = "{}"
            )
            assertEquals(409, ticketDenied.first)
            val ticketResponse = request(
                "$base/api/v1/files/$id/ticket",
                method = "POST",
                cookie = controlCookie,
                body = "{}",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, ticketResponse.first)
            val ticketUrl = JSONObject(ticketResponse.second.body).getString("url")
            assertFalse(ticketUrl.contains(credential))
            val ticketDownload = request("$base$ticketUrl", cookie = controlCookie)
            assertEquals(200, ticketDownload.first)
            assertEquals("file-content", ticketDownload.second.body)
            assertEquals(409, request("$base$ticketUrl", cookie = controlCookie).first)
            assertEquals(
                409,
                request("$base$ticketUrl", cookie = secondControlCookie).first
            )

            val unknownTicket = request(
                "$base/api/v1/files/f-000000000000000000000000/ticket",
                method = "POST",
                cookie = controlCookie,
                body = "{}",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(404, unknownTicket.first)
            assertEquals(
                404,
                request(
                    "$base/api/v1/files/f-000000000000000000000000",
                    cookie = controlCookie,
                    headers = mapOf("X-Indigo-Control" to credential)
                ).first
            )

            failOnOpen.set(true)
            val error = request("$base/api/v1/files/$id", cookie = controlCookie,
                headers = mapOf("X-Indigo-Control" to credential))
            assertEquals(500, error.first)
            assertFalse(error.second.body.contains("PRIVATE-DEVICE-ERROR"))
            failOnOpen.set(false)
            val newTicket = request("$base/api/v1/files/$id/ticket", method = "POST",
                cookie = controlCookie, body = "{}", headers = mapOf("X-Indigo-Control" to credential))
            assertEquals(200, newTicket.first)
            revokeOnOpen.set(true)
            val denied = request(base + JSONObject(newTicket.second.body).getString("url"), cookie = controlCookie)
            assertEquals(409, denied.first)
            assertFalse(denied.second.body.contains("file-content"))
            val next = claimCredential(base, controlCookie, "preview-next")
            val lost = request("$preview?frame=0&revision=stale", cookie = controlCookie,
                headers = mapOf("X-Indigo-Control" to next))
            assertEquals(409, lost.first)
            val listingGrant = claimCredential(base, controlCookie, "list-next")
            val lostList = request("$base/api/v1/files?q=revoke", cookie = controlCookie,
                headers = mapOf("X-Indigo-Control" to listingGrant))
            assertEquals(409, lostList.first)
            assertEquals("control_lost", JSONObject(lostList.second.body).getString("code"))
            fun legacyClaim() = request("$base/api/v1/control", method = "POST", cookie = controlCookie,
                body = """{"action":"claim"}""").first
            assertEquals(200, legacyClaim())
            assertEquals(409, legacyClaim())
        } finally {
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun revocationWhileBuildingStateStripsPrivateWorkflowResults() {
        val authority = RemoteControlAuthority()
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String {
                check(context.checkControl())
                authority.revoke()
                return """{"host":{"plateSolve":{"framing":"private-frame"},"polarSolve":{"axis":"private-axis"}}}"""
            }
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope) =
                error("unexpected command")
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(0, RemoteCredentials("control", "view"), host, "", controlAuthority = authority)
        server.start(3_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val cookie = request("$base/session?token=control", followRedirects = false).second["Set-Cookie"]!!.single()
            val key = claimCredential(base, cookie, "workflow-handoff")
            val response = request("$base/api/v1/state", cookie = cookie, headers = mapOf(
                "X-Indigo-Instance" to "workflow-handoff", "X-Indigo-Control" to key
            ))
            assertEquals(200, response.first)
            val json = JSONObject(response.second.body)
            assertFalse(json.getJSONObject("control").getBoolean("isController"))
            assertFalse(json.toString().contains("private-"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun horizonRequiresActiveLeaseAndRechecksItAfterReadingTheCurve() {
        val authority = RemoteControlAuthority()
        var profile: HorizonProfile? =
            HorizonProfile(
                id = "private-id", name = "private-name", latitudeDeg = 47.1234, longitudeDeg = 12.4321,
                points = listOf(HorizonPoint(0.0, -8.0), HorizonPoint(180.0, 22.0))
            )
        val horizon = RemoteHorizonProjection { profile }
        val initial = checkNotNull(horizon.current())
        assertEquals(initial.revision, horizon.current()?.revision)
        profile = profile?.copy(points = listOf(HorizonPoint(0.0, -9.0), HorizonPoint(180.0, 12.0)))
        val revised = checkNotNull(horizon.current())
        assertFalse(initial.revision == revised.revision)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int) =
                JSONObject().put("horizonRevision", revised.revision).toString()
            override fun horizonJson(): String {
                if (reads.incrementAndGet() == 2) authority.revoke()
                return revised.json
            }
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope) =
                error("unexpected command")
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(0, RemoteCredentials("control", "view"), host, "", controlAuthority = authority)
        server.start(3_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            fun session(token: String) = request("$base/session?token=$token", followRedirects = false)
                .second["Set-Cookie"]!!.single()
            val view = session("view")
            val control = session("control")
            val url = "$base/api/v1/horizon"
            assertEquals(403, request(url, cookie = view).first)
            assertEquals(409, request(url, cookie = control).first)
            assertEquals(0, reads.get())
            for (cookie in listOf(view, control)) {
                assertFalse(JSONObject(request("$base/api/v1/state", cookie = cookie).second.body).has("horizonRevision"))
            }
            val key = claimCredential(base, control, "horizon-test")
            val headers = mapOf("X-Indigo-Instance" to "horizon-test", "X-Indigo-Control" to key)
            val response = request(url, cookie = control, headers = headers)
            assertEquals(200, response.first)
            assertTrue(response.second["Cache-Control"]!!.any { it.contains("no-store") })
            val obj = JSONObject(response.second.body)
            assertEquals(setOf("revision", "points"), jsonKeys(obj))
            assertEquals(revised.revision, obj.getString("revision"))
            val points = obj.getJSONArray("points")
            assertEquals(180, points.length())
            assertEquals(setOf("azimuthDeg", "altitudeDeg"), jsonKeys(points.getJSONObject(0)))
            assertEquals(-9.0, points.getJSONObject(0).getDouble("altitudeDeg"), 0.001)
            val revoked = request(url, cookie = control, headers = headers)
            assertEquals(409, revoked.first)
            assertFalse(revoked.second.body.contains("altitudeDeg"))
            profile = null
            assertEquals(null, horizon.current())
        } finally {
            server.stop()
        }
    }

    @Test
    fun deniedPostsLeaveConnectionReadyForPreview() {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int) = "{}"
            override fun frame(kind: String) = EncodedRemoteFrame(1, 0, byteArrayOf(1, 2, 3))
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope) =
                error("unexpected command")
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(0, RemoteCredentials("control", "view"), host, "")
        server.start(3_000, true)
        try {
            val port = server.listeningPort
            val address = "127.0.0.1:$port"
            fun cookie(token: String) = request("http://$address/session?token=$token", followRedirects = false)
                .second["Set-Cookie"]!!.single()
            val view = cookie("view")
            val passive = cookie("control")
            val cases = listOf(
                Triple("control", view, 403),
                Triple("command", view, 403),
                Triple("command", passive, 409),
                Triple("files/import?name=shot.jpg", view, 403),
                Triple("files/import?name=shot.jpg", passive, 409),
                Triple("control", "indigo_remote=expired", 401)
            )
            cases.forEach { (path, cookie, expectedStatus) ->
                val binary = path.startsWith("files")
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 2_000
                    webRequest(
                        "POST", "/api/v1/$path", address, cookie, "web",
                        contentType = if (binary) "application/octet-stream" else "application/json",
                        body = if (binary) "image-data" else """{"action":"claim"}"""
                    ).writeTo(socket.outputStream)
                    val denied = checkNotNull(readRawResponse(socket.inputStream))
                    assertEquals("POST /api/v1/$path", expectedStatus, denied.status)
                    assertEquals("close", denied.header("Connection")?.lowercase())
                    assertEquals(-1, socket.inputStream.read())
                }
                val preview = request("http://$address/api/v1/frame/main.jpg", cookie = view)
                assertEquals(200, preview.first)
            }
            // A large denied upload must close promptly without reading the body.
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 2_000
                val headers = listOf(
                    "POST /api/v1/files/import?name=recording.ser HTTP/1.1",
                    "Host: $address", "Cookie: ${view.substringBefore(';')}",
                    "Content-Type: application/octet-stream", "Content-Length: 8589934592",
                    "Connection: keep-alive", "", ""
                ).joinToString("\r\n")
                socket.outputStream.write(headers.toByteArray())
                val denied = checkNotNull(readRawResponse(socket.inputStream))
                assertEquals(403, denied.status)
                assertEquals("close", denied.header("Connection")?.lowercase())
                assertEquals(-1, socket.inputStream.read())
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun incompleteDeniedPostReturnsExact4xxAndClosesPromptly() {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int) = "{}"
            override fun frame(kind: String) = EncodedRemoteFrame(1, 0, byteArrayOf(1, 2, 3))
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope) =
                error("unexpected command")
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(0, RemoteCredentials("control", "view"), host, "")
        server.start(3_000, true)
        try {
            val port = server.listeningPort
            val address = "127.0.0.1:$port"
            fun cookie(token: String) = request("http://$address/session?token=$token", followRedirects = false)
                .second["Set-Cookie"]!!.single().substringBefore(';')
            val view = cookie("view")
            val passive = cookie("control")
            val cases = listOf(
                Triple("/api/v1/control", "indigo_remote=expired", 401),
                Triple("/api/v1/command", view, 403),
                Triple("/api/v1/files/import?name=shot.jpg", passive, 409)
            )
            cases.forEach { (path, cookieHeader, expectedStatus) ->
                val startedNs = System.nanoTime()
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 2_000
                    val contentType = if (path.contains("import")) "application/octet-stream" else "application/json"
                    val headers = listOf(
                        "POST $path HTTP/1.1",
                        "Host: $address",
                        "Origin: http://$address",
                        "Cookie: $cookieHeader",
                        "Content-Type: $contentType",
                        "Content-Length: 100",
                        "Connection: keep-alive",
                        "",
                        ""
                    ).joinToString("\r\n")
                    socket.outputStream.write(headers.toByteArray(Charsets.ISO_8859_1))
                    socket.outputStream.flush()
                    val denied = checkNotNull(readRawResponse(socket.inputStream))
                    val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
                    assertEquals("POST $path", expectedStatus, denied.status)
                    assertEquals("close", denied.header("Connection")?.lowercase())
                    assertEquals(-1, socket.inputStream.read())
                    assertTrue("Expected prompt close (<1500ms) for $path, took ${elapsedMs}ms", elapsedMs < 1_500L)
                }
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun slowTrickleAuthenticatedPostHitsDrainDeadlineWithoutReturning500() {
        val host = object : RemoteHostPort, RemoteMediaImportPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int) = "{}"
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope) =
                RemoteCommandCodec.accepted("accepted", command.commandId)
            override fun clientsChanged(clients: Int) = Unit
            override fun importRemoteMedia(
                context: RemoteRequestContext,
                name: String,
                mime: String?,
                length: Long,
                input: InputStream
            ): RemoteImportResult {
                input.read()
                return RemoteImportResult(415, """{"ok":false,"reason":"UNSUPPORTED"}""")
            }
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control", "view"),
            host,
            "",
            bodyDrainTimeoutMs = 150L
        )
        server.start(2_000, true)
        try {
            val port = server.listeningPort
            val address = "127.0.0.1:$port"
            val controlCookie = request("http://$address/session?token=control", followRedirects = false)
                .second["Set-Cookie"]!!.single()
            val claim = controlRequest("http://$address/api/v1/control", controlCookie, "tab-trickle", "claim")
            assertEquals(200, claim.first)
            val credential = JSONObject(claim.second.body).getString("credential")
            val startedNs = System.nanoTime()
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 2_000
                val headers = listOf(
                    "POST /api/v1/files/import?name=partial.jpg HTTP/1.1",
                    "Host: $address",
                    "Origin: http://$address",
                    "Cookie: ${controlCookie.substringBefore(';')}",
                    "X-Indigo-Instance: tab-trickle",
                    "X-Indigo-Control: $credential",
                    "Content-Type: application/octet-stream",
                    "Content-Length: 256",
                    "Connection: keep-alive",
                    "",
                    ""
                ).joinToString("\r\n")
                socket.outputStream.write(headers.toByteArray(Charsets.ISO_8859_1))
                socket.outputStream.write(byteArrayOf(0x01))
                socket.outputStream.flush()
                val trickle = Thread {
                    runCatching {
                        repeat(3) {
                            Thread.sleep(40L)
                            socket.outputStream.write(byteArrayOf(0x02))
                            socket.outputStream.flush()
                        }
                    }
                }.apply { isDaemon = true; start() }
                try {
                    val response = checkNotNull(readRawResponse(socket.inputStream))
                    val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
                    assertEquals(415, response.status)
                    assertEquals("close", response.header("Connection")?.lowercase())
                    assertEquals(-1, socket.inputStream.read())
                    assertTrue("Expected bounded drain (<1500ms), took ${elapsedMs}ms", elapsedMs < 1_500L)
                } finally {
                    trickle.interrupt()
                }
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun stalledAuthenticatedRejectionReturnsBeforeSocketTimeoutAndCloses() {
        val host = object : RemoteHostPort, RemoteMediaImportPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int) = "{}"
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope) =
                RemoteCommandCodec.accepted("accepted", command.commandId)
            override fun clientsChanged(clients: Int) = Unit
            override fun importRemoteMedia(
                context: RemoteRequestContext,
                name: String,
                mime: String?,
                length: Long,
                input: InputStream
            ): RemoteImportResult = RemoteImportResult(415, """{"ok":false,"reason":"UNSUPPORTED"}""")
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control", "view"),
            host,
            "",
            bodyDrainTimeoutMs = 150L
        )
        server.start(5_000, true)
        try {
            val port = server.listeningPort
            val address = "127.0.0.1:$port"
            val controlCookie = request("http://$address/session?token=control", followRedirects = false)
                .second["Set-Cookie"]!!.single()
            val claim = controlRequest("http://$address/api/v1/control", controlCookie, "tab-stall", "claim")
            assertEquals(200, claim.first)
            val credential = JSONObject(claim.second.body).getString("credential")
            val startedNs = System.nanoTime()
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 3_000
                val headers = listOf(
                    "POST /api/v1/files/import?name=bad.exe HTTP/1.1",
                    "Host: $address",
                    "Origin: http://$address",
                    "Cookie: ${controlCookie.substringBefore(';')}",
                    "X-Indigo-Instance: tab-stall",
                    "X-Indigo-Control: $credential",
                    "Content-Type: application/octet-stream",
                    "Content-Length: 256",
                    "Connection: keep-alive",
                    "",
                    ""
                ).joinToString("\r\n")
                socket.outputStream.write(headers.toByteArray(Charsets.ISO_8859_1))
                socket.outputStream.flush()
                val response = checkNotNull(readRawResponse(socket.inputStream))
                val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
                assertEquals(415, response.status)
                assertEquals("close", response.header("Connection")?.lowercase())
                assertEquals(-1, socket.inputStream.read())
                assertTrue("Expected drain deadline (<1500ms) instead of 5s socket timeout, took ${elapsedMs}ms", elapsedMs < 1_500L)
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun signedContentLengthAndNonPostBodyAreRejectedAndClosed() {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int) = "{}"
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope) =
                error("unexpected command")
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(0, RemoteCredentials("control", "view"), host, "")
        server.start(2_000, true)
        try {
            val port = server.listeningPort
            val address = "127.0.0.1:$port"
            val badRequests = listOf(
                "POST /api/v1/control HTTP/1.1\r\nHost: $address\r\nContent-Length: +5\r\nConnection: keep-alive\r\n\r\n12345",
                "POST /api/v1/control HTTP/1.1\r\nHost: $address\r\nContent-Length: -0\r\nConnection: keep-alive\r\n\r\n",
                "GET /healthz HTTP/1.1\r\nHost: $address\r\nContent-Length: 5\r\nConnection: keep-alive\r\n\r\n12345",
                "GET /healthz HTTP/1.1\r\nHost: $address\r\nTransfer-Encoding: chunked\r\nConnection: keep-alive\r\n\r\n0\r\n\r\n",
                "PUT /api/v1/control HTTP/1.1\r\nHost: $address\r\nContent-Length: 5\r\nConnection: keep-alive\r\n\r\n12345"
            )
            badRequests.forEach { raw ->
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 2_000
                    socket.outputStream.write(raw.toByteArray(Charsets.ISO_8859_1))
                    socket.outputStream.flush()
                    val response = checkNotNull(readRawResponse(socket.inputStream))
                    assertEquals(400, response.status)
                    assertEquals("close", response.header("Connection")?.lowercase())
                    assertEquals(-1, socket.inputStream.read())
                }
            }
            val okKeepAlive = keepAliveSequence(port) { completed ->
                if (completed.size < 2) RawRequest("GET", "/healthz", mapOf("Host" to address), ByteArray(0))
                else null
            }
            assertEquals(listOf(200, 200), okKeepAlive.map { it.status })
        } finally {
            server.stop()
        }
    }

    @Test
    fun webTicketDownloadAndFramePreviewShareOneKeepAliveConnection() {
        val root = Files.createTempDirectory("indigo-http-keepalive").toFile()
        val captures = File(root, "captures").apply { mkdirs() }
        val jpeg = byteArrayOf(
            0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte(),
            0x4a, 0x46, 0x49, 0x46, 0x00, 0x01
        )
        File(captures, "JPG/shot.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(jpeg)
        }
        val repository = RemoteFileRepository(captures, null)
        val frameKinds = mutableListOf<String>()
        val host = object : RemoteHostPort, RemoteFilePort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject().put("version", 2))
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? {
                frameKinds += kind
                return EncodedRemoteFrame(21, 1_000, jpeg)
            }

            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.accepted("accepted", command.commandId)

            override fun clientsChanged(clients: Int) = Unit

            override fun listRemoteFiles(
                context: RemoteRequestContext,
                scope: String?,
                offset: Int,
                limit: Int,
                query: String?
            ): String = RemoteFileRepository.pageJson(repository.list(scope, offset, limit, query))

            override fun openRemoteFile(context: RemoteRequestContext, id: String): RemoteFileDownload? {
                val entry = repository.find(id) ?: return null
                return RemoteFileDownload(entry.file, RemoteFileRepository.mimeType(entry.kind), entry.name)
            }
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>remote</title>"
        )
        server.start(1_000, true)
        try {
            val port = server.listeningPort
            val base = "http://127.0.0.1:$port"
            val hostHeader = "127.0.0.1:$port"
            val cookie = request("$base/session?token=control-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            // Both a header-authenticated preview and an anchor use the same web session.
            val instance = "web-1766000000000-9f3c1a"
            val credential = claimCredential(base, cookie, instance)
            val listing = request(
                "$base/api/v1/files?scope=captures",
                cookie = cookie,
                headers = mapOf(
                    "X-Indigo-Instance" to instance,
                    "X-Indigo-Control" to credential
                )
            )
            assertEquals(200, listing.first)
            val fileId = JSONObject(listing.second.body)
                .getJSONArray("files").getJSONObject(0).getString("id")

            // The browser reuses one connection for the media preview
            // (RemoteWorkspaceController -> RemoteApi.fetchFileBytes) and for the frame
            // polling loop, so every POST body has to leave the socket. An unread ticket
            // body leaves "{}" in front of the next request line and the host answers 400.
            val responses = keepAliveSequence(port) { completed ->
                when (completed.size) {
                    0 -> webRequest(
                        method = "POST",
                        target = "/api/v1/control",
                        hostHeader = hostHeader,
                        cookie = cookie,
                        instance = instance,
                        credential = credential,
                        contentType = "application/json",
                        origin = "http://$hostHeader",
                        body = """{"action":"heartbeat"}"""
                    )
                    1 -> webRequest(
                        method = "POST",
                        target = "/api/v1/files/$fileId/ticket",
                        hostHeader = hostHeader,
                        cookie = cookie,
                        instance = instance,
                        credential = credential,
                        contentType = "application/json",
                        origin = "http://$hostHeader",
                        body = "{}"
                    )
                    2 -> webRequest(
                        method = "GET",
                        target = JSONObject(completed[1].body).getString("url"),
                        hostHeader = hostHeader,
                        cookie = cookie,
                        instance = instance,
                        credential = credential
                    )
                    3 -> webRequest(
                        method = "POST",
                        target = "/api/v1/files/$fileId/ticket",
                        hostHeader = hostHeader,
                        cookie = cookie,
                        instance = instance,
                        credential = credential,
                        contentType = "application/json",
                        origin = "http://$hostHeader",
                        body = "{}"
                    )
                    4 -> webRequest(
                        method = "GET",
                        target = JSONObject(completed[3].body).getString("url"),
                        hostHeader = hostHeader,
                        cookie = cookie,
                        instance = instance
                    )
                    5 -> webRequest(
                        method = "GET",
                        target = "/api/v1/frame/main.jpg",
                        hostHeader = hostHeader,
                        cookie = cookie,
                        instance = instance,
                        credential = credential
                    )
                    else -> null
                }
            }

            assertEquals(6, responses.size)
            val heartbeat = responses[0]
            assertEquals(200, heartbeat.status)
            val heartbeatJson = JSONObject(heartbeat.body)
            assertTrue(heartbeatJson.getBoolean("ok"))
            assertTrue(heartbeatJson.getJSONObject("control").getBoolean("isController"))

            val ticket = responses[1]
            assertEquals(200, ticket.status)
            assertFalse(
                "ticket response must keep the connection reusable",
                ticket.header("Connection").orEmpty().contains("close", ignoreCase = true)
            )
            val ticketJson = JSONObject(ticket.body)
            assertTrue(ticketJson.getBoolean("ok"))
            val ticketUrl = ticketJson.getString("url")
            assertTrue(ticketUrl.startsWith("/api/v1/files/$fileId?ticket="))
            assertTrue(ticketJson.getString("expiresAt").isNotBlank())
            assertFalse(ticketUrl.contains(credential))

            // 400 here means the ticket POST body never left the socket.
            val download = responses[2]
            assertEquals(200, download.status)
            assertEquals("image/jpeg", download.header("Content-Type"))
            assertTrue(download.bodyBytes.contentEquals(jpeg))
            assertTrue(download.header("Content-Disposition").orEmpty().contains("shot.jpg"))

            // The first GET also sent the control header. Its ticket is still single use.
            assertEquals(409, request("$base$ticketUrl", cookie = cookie).first)
            assertEquals(409, request(
                "$base$ticketUrl", cookie = cookie,
                headers = mapOf("X-Indigo-Instance" to instance, "X-Indigo-Control" to credential)
            ).first)

            val secondTicket = JSONObject(responses[3].body).getString("url")
            assertEquals(200, responses[3].status)
            assertNotEquals(ticketUrl, secondTicket)

            // A browser anchor cannot add a control header: the ticket alone authorizes.
            val anchored = responses[4]
            assertEquals(200, anchored.status)
            assertEquals("image/jpeg", anchored.header("Content-Type"))
            assertTrue(anchored.bodyBytes.contentEquals(jpeg))

            val preview = responses[5]
            assertEquals(200, preview.status)
            assertEquals("image/jpeg", preview.header("Content-Type"))
            assertTrue(preview.bodyBytes.contentEquals(jpeg))
            assertEquals(listOf("main"), frameKinds)
        } finally {
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun publicStatusProjectionHidesPrivateTelemetryAndGuideChannel() {
        var frameCalls = 0
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("serverTime", "2026-12-19T12:00:00Z")
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2)
                        .put("capabilities", JSONArray().put("camera.gain").put("files.browse")))
                    .put("client", JSONObject()
                        .put("id", context.sessionId)
                        .put("kind", context.clientKind.name.lowercase()))
                    .put("control", JSONObject()
                        .put("held", context.control.held)
                        .put("isController", context.control.isController))
                    .put("statusMessage", "SECRET-STATUS-MESSAGE")
                    .put("host", JSONObject()
                        .put("phase", "RUNNING")
                        .put("clients", clients)
                        .put("useHotspot", true)
                        .put("hotspotSsid", "SECRET-SSID")
                        .put("addresses", JSONArray().put("10.1.2.3"))
                        .put("message", "SECRET-HOST-MESSAGE")
                        .put("virtualObservation", false)
                        .put("virtualPoleEastDeg", 1.23)
                        .put("polarSolve", JSONObject()
                            .put("status", "READY")
                            .put("message", "SECRET-POLAR")
                            .put("matchedStars", 12)
                            .put("raDeg", 10.0)
                            .put("decDeg", 20.0))
                        .put("plateSolve", JSONObject()
                            .put("status", "READY")
                            .put("message", "SECRET-PLATE")
                            .put("raHms", "SECRET-RA"))
                        .put("solarScan", JSONObject()
                            .put("phase", "IDLE")
                            .put("lastManualTrialFileId", "f-secret")
                            .put("lastManualTrialName", "SECRET-SER"))
                        .put("solarScanSummary", "SECRET-SOLAR"))
                    .put("power", JSONObject()
                        .put("batteryPercent", 80)
                        .put("externalPower", true)
                        .put("batteryOptimized", true)
                        .put("thermalStatus", 1)
                        .put("imageFps", 2.0))
                    .put("camera", JSONObject()
                        .put("state", "Connected")
                        .put("name", "ASI585MC")
                        .put("serialNumber", "SECRET-SERIAL")
                        .put("sensorName", "SECRET-SENSOR")
                        .put("exposureUs", 1_000_000.0)
                        .put("gain", 120.0)
                        .put("gainLabel", "Gain")
                        .put("binning", 1)
                        .put("imagingWidth", 3840)
                        .put("imagingHeight", 2160)
                        .put("coolerOn", true)
                        .put("targetTempTenths", 20)
                        .put("sensorTemperatureC", 12.0)
                        .put("supportedPixelFormats", JSONArray().put("SECRET-FORMAT"))
                        .put("nativeReadoutModes", JSONArray().put(JSONObject().put("id", "SECRET-READOUT")))
                        .put("usbBandwidth", 80)
                        .put("roi", JSONObject().put("x", 10).put("y", 20).put("width", 100).put("height", 200)))
                    .put("mount", JSONObject()
                        .put("state", "Connected")
                        .put("motion", "idle")
                        .put("trackingEnabled", true)
                        .put("raHours", 5.5)
                        .put("decDegrees", -5.0)
                        .put("site", JSONObject()
                            .put("latitudeDeg", 31.123456)
                            .put("longitudeDeg", 121.654321))
                        .put("host", "10.0.0.9")
                        .put("port", "4030")
                        .put("protocol", "SECRET-PROTOCOL")
                        .put("precisionGoto", JSONObject().put("phase", "RUNNING")))
                    .put("focuser", JSONObject().put("connected", true).put("position", 1234))
                    .put("guide", JSONObject()
                        .put("connected", true)
                        .put("running", true)
                        .put("locked", true)
                        .put("status", "Guiding")
                        .put("totalRmsPx", 0.43)
                        .put("raRmsPx", 0.3)
                        .put("calibrationSteps", 12)
                        .put("algorithm", "HYSTERESIS")
                        .put("filterParameters", JSONObject().put("hysteresis", .12))
                        .put("rmsByWindow", JSONObject().put("100", JSONArray().put(.21).put(.31).put(.38)))
                        .put("profile", JSONObject().put("pixels", JSONArray().put("SECRET-STAR-SAMPLE")))
                        .put("primaryStar", JSONObject().put("x", 100).put("y", 100))
                        .put("stars", JSONArray().put(JSONObject().put("x", 100).put("y", 100))))
                    .put("sequence", JSONObject()
                        .put("phase", "running")
                        .put("framesDone", 2)
                        .put("plannedFrames", 5)
                        .put("title", "SECRET-TARGET")
                        .put("raHours", 5.5)
                        .put("decDegrees", -5.0)
                        .put("templates", JSONArray().put("SECRET-TEMPLATE"))
                        .put("savedTargets", JSONArray().put("SECRET-SAVED"))
                        .put("rows", JSONArray().put(JSONObject().put("gain", 100))))
                    .put("stack", JSONObject()
                        .put("phase", "running")
                        .put("target", "SECRET-STACK-TARGET")
                        .put("workbench", JSONObject().put("calibration", JSONObject()
                            .put("selectedIds", JSONObject().put("DARK", "SECRET-DARK-ID"))))
                        .put("received", 10)
                        .put("accepted", 9)
                        .put("rejected", 1)
                        .put("dropped", 0)
                        .put("stars", 42)
                        .put("rmsPixels", 0.7))
                    .put("capture", JSONObject()
                        .put("targetName", "SECRET-CAPTURE-TARGET")
                        .put("calibration", "SECRET-CALIBRATION")
                        .put("captureFormat", "FITS")
                        .put("recordFormat", "SER"))
                    .put("recording", JSONObject()
                        .put("active", false)
                        .put("format", "MP4")
                        .put("frameCount", 100)
                        .put("bytes", 12_345L))
                    .put("frames", JSONObject()
                        .put("main", 11)
                        .put("stack", 12)
                        .put("guide", 13)
                        .put("preferred", "stack"))
                    .put("solveCapture", JSONObject()
                        .put("sequence", 3)
                        .put("status", "READY")
                        .put("fileId", "f-secret")
                        .put("name", "SECRET.fit"))
                    .put("devices", JSONObject()
                        .put("mainCameras", JSONArray().put(JSONObject().put("serialNumber", "SECRET-SERIAL")))
                        .put("guideCameras", JSONArray())
                        .put("accessories", JSONArray()))
                    .put("accessories", JSONObject()
                        .put("filterWheel", JSONObject()
                            .put("connected", true)
                            .put("position", 2)
                            .put("slotNames", JSONArray().put("SECRET-L").put("SECRET-R")))
                        .put("cover", JSONObject()
                            .put("connected", true)
                            .put("coverState", "OPEN")
                            .put("brightness", 200))
                        .put("rotator", JSONObject()
                            .put("connected", true)
                            .put("angleDegrees", 45.5))
                        .put("powerBox", JSONObject()
                            .put("connected", true)
                            .put("inputVoltageV", 12.1)
                            .put("ambientTemperatureC", 22.2)))
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? {
                frameCalls += 1
                return EncodedRemoteFrame(11, 1_000, byteArrayOf(0xff.toByte(), 0xd8.toByte()))
            }

            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.accepted("accepted", command.commandId)
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>remote</title>"
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val viewerSessionCookie = request("$base/session?token=view-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val viewerId = viewerSessionCookie.substringAfter("indigo_remote=").substringBefore(';')
            val viewer = request("$base/api/v1/state", cookie = viewerSessionCookie)
            assertEquals(200, viewer.first)
            val viewerBody = viewer.second.body
            listOf(
                "SECRET", "31.123456", "121.654321", "10.1.2.3", "10.0.0.9", "4030",
                "f-secret", viewerId
            ).forEach { secret ->
                assertFalse("viewer response leaked $secret", viewerBody.contains(secret))
            }
            val viewerJson = JSONObject(viewerBody)
            assertEquals("view", viewerJson.getString("role"))
            assertFalse(viewerJson.getJSONObject("control").getBoolean("isController"))
            assertEquals(11L, viewerJson.getJSONObject("frames").getLong("main"))
            assertEquals(12L, viewerJson.getJSONObject("frames").getLong("stack"))
            assertEquals(0L, viewerJson.getJSONObject("frames").getLong("guide"))
            assertEquals("stack", viewerJson.getJSONObject("frames").getString("preferred"))
            assertFalse(viewerJson.getJSONObject("camera").has("serialNumber"))
            assertFalse(viewerJson.getJSONObject("camera").has("nativeReadoutModes"))
            assertFalse(viewerJson.getJSONObject("mount").has("site"))
            assertFalse(viewerJson.getJSONObject("guide").has("status"))
            assertFalse(viewerJson.getJSONObject("guide").has("totalRmsPx"))
            assertFalse(viewerJson.getJSONObject("guide").has("stars"))
            assertFalse(viewerJson.getJSONObject("guide").has("filterParameters"))
            assertFalse(viewerJson.getJSONObject("guide").has("rmsByWindow"))
            assertFalse(viewerJson.getJSONObject("guide").has("profile"))
            assertFalse(viewerJson.getJSONObject("stack").has("workbench"))
            assertFalse(viewerJson.getJSONObject("sequence").has("title"))
            assertFalse(viewerJson.getJSONObject("sequence").has("templates"))
            assertFalse(viewerJson.getJSONObject("stack").has("target"))
            assertFalse(viewerJson.getJSONObject("capture").has("targetName"))
            assertFalse(viewerJson.has("solveCapture"))
            assertEquals(0, viewerJson.getJSONObject("devices").length())
            val wheel = viewerJson.getJSONObject("accessories").getJSONObject("filterWheel")
            assertTrue(wheel.getBoolean("connected"))
            assertFalse(wheel.has("slotNames"))
            assertFalse(wheel.has("position"))
            assertEquals(403, request("$base/api/v1/frame/guide.jpg", cookie = viewerSessionCookie).first)
            val stackFrame = request("$base/api/v1/frame/stack.jpg", cookie = viewerSessionCookie)
            assertEquals(200, stackFrame.first)
            assertEquals(1, frameCalls)

            // A control-eligible session without a lease receives the same public view.
            val controlCookie = request("$base/session?token=control-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val passiveControlId = controlCookie.substringAfter("indigo_remote=").substringBefore(';')
            val passive = request("$base/api/v1/state", cookie = controlCookie)
            assertEquals(200, passive.first)
            val passiveJson = JSONObject(passive.second.body)
            assertEquals("control", passiveJson.getString("role"))
            assertFalse(passiveJson.getJSONObject("control").getBoolean("isController"))
            assertFalse(passive.second.body.contains("SECRET"))
            assertFalse(passiveJson.has("solveCapture"))
            assertFalse(passive.second.body.contains(passiveControlId))
            assertEquals(403, request("$base/api/v1/frame/guide.jpg", cookie = controlCookie).first)

            val credential = claimCredential(base, controlCookie, "rich-tab")
            val active = request(
                "$base/api/v1/state",
                cookie = controlCookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, active.first)
            val activeBody = active.second.body
            assertTrue(activeBody.contains("SECRET-SERIAL"))
            assertTrue(activeBody.contains("31.123456"))
            assertTrue(activeBody.contains("SECRET-TARGET"))
            assertTrue(activeBody.contains("SECRET-TEMPLATE"))
            assertTrue(activeBody.contains("SECRET-STAR-SAMPLE"))
            assertTrue(activeBody.contains("SECRET-DARK-ID"))
            assertTrue(activeBody.contains("SECRET-SSID"))
            assertFalse(activeBody.contains(controlCookie.substringAfter("indigo_remote=").substringBefore(';')))
            val activeJson = JSONObject(activeBody)
            assertTrue(activeJson.getJSONObject("control").getBoolean("isController"))
            assertEquals(13L, activeJson.getJSONObject("frames").getLong("guide"))
            assertEquals("f-secret", activeJson.getJSONObject("solveCapture").getString("fileId"))
            val guide = request(
                "$base/api/v1/frame/guide.jpg",
                cookie = controlCookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, guide.first)
            assertEquals(2, frameCalls)
        } finally {
            server.stop()
        }
    }

    @Test
    fun servesEmbeddedComposeWebAssetsWithSecurityAndCacheHeaders() {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                """{"ok":true,"role":"web"}"""
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.failure("unused")
            override fun clientsChanged(clients: Int) = Unit
        }
        val assets = mapOf(
            "index.html" to RemoteWebAsset(
                "<!doctype html><script src=\"indigo-remote.js\"></script>".toByteArray(),
                "text/html; charset=utf-8",
                "no-cache"
            ),
            "indigo-remote.js" to RemoteWebAsset(
                "console.log('remote')".toByteArray(),
                "text/javascript; charset=utf-8",
                "no-cache"
            ),
            "4bc6d2024c44f02abfe3.wasm" to RemoteWebAsset(
                byteArrayOf(0x00, 0x61, 0x73, 0x6d),
                "application/wasm",
                "public, max-age=31536000, immutable"
            ),
            "composeResources/font/noto_sans_sc.otf" to RemoteWebAsset(
                byteArrayOf(0x4f, 0x54, 0x54, 0x4f),
                "font/otf",
                "public, max-age=86400"
            )
        )
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html>legacy</html>",
            webAssets = RemoteWebAssetStore { assets[it] }
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val index = request("$base/")
            assertEquals(200, index.first)
            assertTrue(index.second.body.contains("indigo-remote.js"))
            val csp = index.second["Content-Security-Policy"]?.singleOrNull().orEmpty()
            assertTrue(csp.contains("'wasm-unsafe-eval'"))
            assertTrue(index.second["Cache-Control"]?.singleOrNull() == "no-cache")

            val wasm = request("$base/4bc6d2024c44f02abfe3.wasm")
            assertEquals(200, wasm.first)
            assertEquals("application/wasm", wasm.second["Content-Type"]?.singleOrNull())
            assertEquals("public, max-age=31536000, immutable", wasm.second["Cache-Control"]?.singleOrNull())
            assertEquals("nosniff", wasm.second["X-Content-Type-Options"]?.singleOrNull())

            val font = request("$base/composeResources/font/noto_sans_sc.otf")
            assertEquals(200, font.first)
            assertEquals("font/otf", font.second["Content-Type"]?.singleOrNull())
            assertEquals("public, max-age=86400", font.second["Cache-Control"]?.singleOrNull())

            assertEquals(404, request("$base/missing.wasm").first)
            assertEquals(404, request("$base/remote/compiled/index.html").first)
        } finally {
            server.stop()
        }
    }

    @Test
    fun liveBroadcastUsesDedicatedCookieAndWhitelistedPublicProjection() {
        val jpegMain = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0x11, 0xff.toByte(), 0xd9.toByte())
        val jpegStack = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0x22, 0xff.toByte(), 0xd9.toByte())
        var mainFrame: EncodedRemoteFrame? = EncodedRemoteFrame(12, 1_700_000_000_000L, jpegMain)
        var stackFrame: EncodedRemoteFrame? = EncodedRemoteFrame(4, 1_700_000_000_100L, jpegStack)
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                throw AssertionError("Live routes must not read private host state")

            override fun frame(kind: String): EncodedRemoteFrame? = when (kind) {
                "main" -> mainFrame
                "stack" -> stackFrame
                else -> null
            }

            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.failure("unused")

            override fun clientsChanged(clients: Int) = Unit
        }
        var now = 1_790_000_000_000L
        var codeCounter = 0
        var sessionCounter = 0
        var statsCalls = 0
        val live = RemoteLiveBroadcast(
            clock = { now },
            watchCodeFactory = { "watch-code-${++codeCounter}" },
            sessionIdFactory = { "live-session-${++sessionCounter}" }
        )
        val assets = RemoteWebAssetStore { path ->
            if (path == "index.html") {
                RemoteWebAsset(
                    "<!doctype html><title>shared-live-index</title>".toByteArray(),
                    "text/html; charset=utf-8",
                    "no-cache"
                )
            } else {
                null
            }
        }
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>",
            webAssets = assets,
            liveBroadcast = live,
            liveStackStats = {
                statsCalls += 1
                RemoteLiveStackStats(stackCount = 12, totalExposureSeconds = 360.0)
            }
        )
        server.start(1_000, true)
        live.attachPort(server.listeningPort)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val index = request("$base/live")
            assertEquals(200, index.first)
            assertTrue(index.second.body.contains("shared-live-index"))
            assertNull(index.second["Set-Cookie"])

            val beforeStart = request("$base/live?code=watch-code-0", followRedirects = false)
            assertEquals(401, beforeStart.first)
            assertNull(beforeStart.second["Set-Cookie"])
            assertFalse(beforeStart.second.body.contains("watch-code-0"))

            val closedState = request("$base/api/v1/live/state")
            assertEquals(401, closedState.first)
            assertEquals("LIVE_REVOKED", JSONObject(closedState.second.body).getString("code"))

            val config = RemoteLiveBroadcastConfig(
                sourceMode = RemoteLiveSourceMode.COMPARE,
                title = "M42 猎户座大星云",
                objectType = "发射星云",
                distance = "约 1,350 光年",
                description = "plain text only",
                showViewerCount = true,
                showStackStats = true,
                allowSavePreview = true
            )
            assertTrue(live.start(config))
            assertEquals("watch-code-1", live.watchCode)
            assertEquals(server.listeningPort, live.port)

            val open = request("$base/live?code=watch-code-1", followRedirects = false)
            assertEquals(303, open.first)
            assertEquals("/live", open.second["Location"]?.singleOrNull())
            val setCookie = open.second["Set-Cookie"]?.singleOrNull()
            assertEquals(
                "indigo_live=live-session-1; Path=/; HttpOnly; SameSite=Strict",
                setCookie
            )
            assertEquals("no-store", open.second["Cache-Control"]?.singleOrNull())
            assertFalse(open.second.body.contains("watch-code-1"))
            val liveCookie = checkNotNull(setCookie).substringBefore(';')

            val state = request("$base/api/v1/live/state", cookie = liveCookie)
            assertEquals(200, state.first)
            assertFalse(state.second.body.contains("watch-code-1"))
            assertFalse(state.second.body.contains("live-session-1"))
            assertFalse(state.second.body.contains("SECRET"))
            val stateJson = JSONObject(state.second.body)
            assertEquals(
                setOf(
                    "ok",
                    "serverTimeMs",
                    "broadcast",
                    "showViewerCount",
                    "showStackStats",
                    "allowSavePreview",
                    "viewerCount",
                    "stackCount",
                    "totalExposureSeconds"
                ),
                jsonKeys(stateJson)
            )
            assertEquals(now, stateJson.getLong("serverTimeMs"))
            val broadcast = stateJson.getJSONObject("broadcast")
            assertEquals(
                setOf(
                    "generation",
                    "status",
                    "defaultSource",
                    "publicSources",
                    "title",
                    "objectType",
                    "distance",
                    "description",
                    "frames"
                ),
                jsonKeys(broadcast)
            )
            assertEquals(1L, broadcast.getLong("generation"))
            assertEquals("LIVE", broadcast.getString("status"))
            assertEquals("main", broadcast.getString("defaultSource"))
            assertEquals(
                listOf("main", "stack"),
                broadcast.getJSONArray("publicSources").let { values ->
                    (0 until values.length()).map(values::getString)
                }
            )
            assertEquals("M42 猎户座大星云", broadcast.getString("title"))
            assertEquals("发射星云", broadcast.getString("objectType"))
            assertEquals("约 1,350 光年", broadcast.getString("distance"))
            assertEquals("plain text only", broadcast.getString("description"))
            val frames = broadcast.getJSONObject("frames")
            assertEquals(setOf("main", "stack"), jsonKeys(frames))
            assertEquals(12L, frames.getJSONObject("main").getLong("frameSeq"))
            assertEquals(1_700_000_000_000L, frames.getJSONObject("main").getLong("capturedAtMs"))
            assertEquals(4L, frames.getJSONObject("stack").getLong("frameSeq"))
            assertEquals(1_700_000_000_100L, frames.getJSONObject("stack").getLong("capturedAtMs"))
            assertTrue(stateJson.getBoolean("showViewerCount"))
            assertTrue(stateJson.getBoolean("showStackStats"))
            assertTrue(stateJson.getBoolean("allowSavePreview"))
            assertEquals(1, stateJson.getInt("viewerCount"))
            assertEquals(12, stateJson.getInt("stackCount"))
            assertEquals(360.0, stateJson.getDouble("totalExposureSeconds"), 0.0)
            assertEquals(1, statsCalls)

            val main = request("$base/api/v1/live/frame.jpg?source=main", cookie = liveCookie)
            assertEquals(200, main.first)
            assertEquals("image/jpeg", main.second["Content-Type"]?.singleOrNull())
            assertEquals(jpegMain.toList(), main.second.bytes.toList())
            assertEquals("\"12\"", main.second["ETag"]?.singleOrNull())
            assertEquals("no-store", main.second["Cache-Control"]?.singleOrNull())
            assertEquals("1", main.second["X-Indigo-Live-Generation"]?.singleOrNull())
            val stack = request("$base/api/v1/live/frame.jpg?source=stack", cookie = liveCookie)
            assertEquals(200, stack.first)
            assertEquals(jpegStack.toList(), stack.second.bytes.toList())
            assertEquals("\"4\"", stack.second["ETag"]?.singleOrNull())
            assertEquals(
                jpegMain.toList(),
                request("$base/api/v1/live/frame.jpg?source=main", cookie = liveCookie).second.bytes.toList()
            )

            mainFrame = null
            val notReady = request("$base/api/v1/live/frame.jpg?source=main", cookie = liveCookie)
            assertEquals(204, notReady.first)
            assertTrue(notReady.second.bytes.isEmpty())
            mainFrame = EncodedRemoteFrame(12, 1_700_000_000_000L, jpegMain)

            live.updateConfig(config.copy(
                sourceMode = RemoteLiveSourceMode.MAIN,
                showViewerCount = false,
                showStackStats = false,
                allowSavePreview = false
            ))
            val mainOnlyJson = JSONObject(request("$base/api/v1/live/state", cookie = liveCookie).second.body)
            assertFalse(mainOnlyJson.has("viewerCount"))
            assertFalse(mainOnlyJson.has("stackCount"))
            assertFalse(mainOnlyJson.has("totalExposureSeconds"))
            assertFalse(mainOnlyJson.getBoolean("showViewerCount"))
            assertFalse(mainOnlyJson.getBoolean("showStackStats"))
            assertFalse(mainOnlyJson.getBoolean("allowSavePreview"))
            assertEquals("main", mainOnlyJson.getJSONObject("broadcast").getString("defaultSource"))
            assertEquals(
                listOf("main"),
                mainOnlyJson.getJSONObject("broadcast").getJSONArray("publicSources").let { values ->
                    (0 until values.length()).map(values::getString)
                }
            )
            val mainOnlyFrames = mainOnlyJson.getJSONObject("broadcast").getJSONObject("frames")
            assertEquals(setOf("main"), jsonKeys(mainOnlyFrames))
            assertFalse(mainOnlyFrames.has("stack"))
            assertEquals(403, request("$base/api/v1/live/frame.jpg?source=stack", cookie = liveCookie).first)
            assertEquals(200, request("$base/api/v1/live/frame.jpg?source=main", cookie = liveCookie).first)

            live.updateConfig(config.copy(sourceMode = RemoteLiveSourceMode.STACK))
            val stackOnlyJson = JSONObject(request("$base/api/v1/live/state", cookie = liveCookie).second.body)
            assertEquals("stack", stackOnlyJson.getJSONObject("broadcast").getString("defaultSource"))
            val stackOnlyFrames = stackOnlyJson.getJSONObject("broadcast").getJSONObject("frames")
            assertEquals(setOf("stack"), jsonKeys(stackOnlyFrames))
            assertFalse(stackOnlyFrames.has("main"))
            assertEquals(403, request("$base/api/v1/live/frame.jpg?source=main", cookie = liveCookie).first)
            assertEquals(200, request("$base/api/v1/live/frame.jpg?source=stack", cookie = liveCookie).first)

            live.updateConfig(config)
            val malformedSources = listOf(
                "/api/v1/live/frame.jpg",
                "/api/v1/live/frame.jpg?source=",
                "/api/v1/live/frame.jpg?source=main&source=stack",
                "/api/v1/live/frame.jpg?source=guide"
            )
            for (path in malformedSources) {
                val malformed = request("$base$path", cookie = liveCookie)
                assertEquals("$path must return 400", 400, malformed.first)
                assertEquals("LIVE_INVALID_SOURCE", JSONObject(malformed.second.body).getString("code"))
            }

            assertTrue(live.pause())
            val pausedState = JSONObject(request("$base/api/v1/live/state", cookie = liveCookie).second.body)
            assertEquals("PAUSED", pausedState.getJSONObject("broadcast").getString("status"))
            assertEquals(1, pausedState.getInt("viewerCount"))
            val pausedFrame = request("$base/api/v1/live/frame.jpg?source=main", cookie = liveCookie)
            assertEquals(409, pausedFrame.first)
            assertEquals("application/json; charset=utf-8", pausedFrame.second["Content-Type"]?.singleOrNull())
            assertEquals("LIVE_PAUSED", JSONObject(pausedFrame.second.body).getString("code"))
            assertTrue(live.resume())
            assertEquals(200, request("$base/api/v1/live/frame.jpg?source=main", cookie = liveCookie).first)

            val newCode = live.rotateWatchCode()
            assertEquals("watch-code-2", newCode)
            assertEquals(2L, live.state.value.generation)
            val rotatedState = request("$base/api/v1/live/state", cookie = liveCookie)
            assertEquals(401, rotatedState.first)
            assertEquals("LIVE_REVOKED", JSONObject(rotatedState.second.body).getString("code"))
            assertEquals(401, request("$base/api/v1/live/frame.jpg?source=main", cookie = liveCookie).first)
            val oldCode = request("$base/live?code=watch-code-1", followRedirects = false)
            assertEquals(401, oldCode.first)
            assertNull(oldCode.second["Set-Cookie"])
            assertFalse(oldCode.second.body.contains("watch-code-1"))
            val reopened = request("$base/live?code=watch-code-2", followRedirects = false)
            assertEquals(303, reopened.first)
            val newCookieHeader = reopened.second["Set-Cookie"]?.singleOrNull()
            assertEquals(
                "indigo_live=live-session-2; Path=/; HttpOnly; SameSite=Strict",
                newCookieHeader
            )
            val newCookie = checkNotNull(newCookieHeader).substringBefore(';')
            val rotatedOk = request("$base/api/v1/live/state", cookie = newCookie)
            assertEquals(200, rotatedOk.first)
            assertEquals(2L, JSONObject(rotatedOk.second.body).getJSONObject("broadcast").getLong("generation"))
            val rotatedFrame = request("$base/api/v1/live/frame.jpg?source=main", cookie = newCookie)
            assertEquals(200, rotatedFrame.first)
            assertEquals("2", rotatedFrame.second["X-Indigo-Live-Generation"]?.singleOrNull())

            val remoteSession = request("$base/session?token=view-token", followRedirects = false)
            assertTrue(remoteSession.first in 300..399)
            val remoteCookie = checkNotNull(remoteSession.second["Set-Cookie"]?.singleOrNull()).substringBefore(';')
            assertEquals(200, request("$base/api/v1/frame/main.jpg", cookie = remoteCookie).first)

            assertTrue(live.stop())
            assertNull(live.watchCode)
            assertEquals(401, request("$base/api/v1/live/state", cookie = newCookie).first)
            assertEquals(401, request("$base/api/v1/live/frame.jpg?source=main", cookie = newCookie).first)
            assertEquals(200, request("$base/api/v1/frame/main.jpg", cookie = remoteCookie).first)
        } finally {
            server.stop()
        }
    }

    @Test
    fun liveCookieCannotAuthenticateExistingRemoteApis() {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                throw AssertionError("Live cookie must not reach the private host port")

            override fun frame(kind: String): EncodedRemoteFrame? =
                EncodedRemoteFrame(1, 1_000, byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte()))

            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                throw AssertionError("Live cookie must not execute commands")

            override fun clientsChanged(clients: Int) = Unit
        }
        val live = RemoteLiveBroadcast(
            clock = { 1_000L },
            watchCodeFactory = { "watch-code-1" },
            sessionIdFactory = { "live-session-1" }
        )
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>",
            liveBroadcast = live
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            live.start(RemoteLiveBroadcastConfig())
            val open = request("$base/live?code=watch-code-1", followRedirects = false)
            assertEquals(303, open.first)
            val liveCookie = checkNotNull(open.second["Set-Cookie"]?.singleOrNull()).substringBefore(';')
            assertEquals(200, request("$base/api/v1/live/state", cookie = liveCookie).first)

            data class ApiCall(
                val method: String,
                val path: String,
                val body: String? = null,
                val contentType: String = "application/json"
            )
            val forbidden = listOf(
                ApiCall("GET", "/api/v1/state"),
                ApiCall("POST", "/api/v1/control", """{"action":"claim"}"""),
                ApiCall(
                    "POST",
                    "/api/v1/command",
                    """{"commandId":"cmd-12345678","type":"capture.snapshot"}"""
                ),
                ApiCall("POST", "/api/v1/star-map/fov", "{}"),
                ApiCall("GET", "/api/v1/frame/main.jpg"),
                ApiCall("GET", "/api/v1/frame/stack.jpg"),
                ApiCall("GET", "/api/v1/frame/guide.jpg"),
                ApiCall("GET", "/api/v1/inspection?action=history&epoch=1"),
                ApiCall("POST", "/api/v1/inspection/review", """{"action":"open","epoch":1}"""),
                ApiCall("GET", "/api/v1/focus/preview?sequence=1&target=STAR&x=0&y=0&w=1&h=1"),
                ApiCall("GET", "/api/v1/files"),
                ApiCall("GET", "/api/v1/files/f-000000000000000000000000/preview?frame=0"),
                ApiCall("POST", "/api/v1/files/f-000000000000000000000000/ticket", "{}"),
                ApiCall("GET", "/api/v1/files/f-000000000000000000000000"),
                ApiCall("POST", "/api/v1/files/import?name=test.jpg", "x", "application/octet-stream")
            )
            for (call in forbidden) {
                val response = request(
                    "$base${call.path}",
                    method = call.method,
                    cookie = liveCookie,
                    body = call.body,
                    contentType = call.contentType
                )
                assertEquals("${call.method} ${call.path} must reject indigo_live", 401, response.first)
            }

            val remoteSession = request("$base/session?token=view-token", followRedirects = false)
            assertTrue(remoteSession.first in 300..399)
            val remoteCookie = checkNotNull(remoteSession.second["Set-Cookie"]?.singleOrNull()).substringBefore(';')
            assertEquals(401, request("$base/api/v1/live/state", cookie = remoteCookie).first)
            assertEquals(401, request("$base/api/v1/live/frame.jpg?source=main", cookie = remoteCookie).first)
        } finally {
            server.stop()
        }
    }

    @Test
    fun liveBroadcastCapsSessionsAtTwentyAndReleasesExpiredCookies() {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = "{}"
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.failure("unused")
            override fun clientsChanged(clients: Int) = Unit
        }
        var now = 1_000L
        var sessionCounter = 0
        val live = RemoteLiveBroadcast(
            clock = { now },
            watchCodeFactory = { "watch-code-1" },
            sessionIdFactory = { "live-session-${++sessionCounter}" }
        )
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>",
            liveBroadcast = live
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            live.start(RemoteLiveBroadcastConfig(
                sourceMode = RemoteLiveSourceMode.COMPARE,
                showViewerCount = true
            ))
            val cookies = mutableListOf<String>()
            repeat(20) {
                val opened = request("$base/live?code=watch-code-1", followRedirects = false)
                assertEquals(303, opened.first)
                val header = checkNotNull(opened.second["Set-Cookie"]?.singleOrNull())
                cookies += header.substringBefore(';')
            }
            val overLimit = request("$base/live?code=watch-code-1", followRedirects = false)
            assertEquals(503, overLimit.first)
            assertNull(overLimit.second["Set-Cookie"])
            assertEquals(20, live.state.value.viewerCount)

            val reused = request(
                "$base/live?code=watch-code-1",
                cookie = cookies.last(),
                followRedirects = false
            )
            assertEquals(303, reused.first)
            assertEquals(
                cookies.last(),
                checkNotNull(reused.second["Set-Cookie"]?.singleOrNull()).substringBefore(';')
            )
            assertEquals(20, live.state.value.viewerCount)

            now += REMOTE_LIVE_VIEWER_TIMEOUT_MS - 1L
            assertEquals(503, request("$base/live?code=watch-code-1", followRedirects = false).first)
            now += 1L
            val afterExpiry = request("$base/live?code=watch-code-1", followRedirects = false)
            assertEquals(303, afterExpiry.first)
            assertEquals(
                "indigo_live=live-session-21; Path=/; HttpOnly; SameSite=Strict",
                afterExpiry.second["Set-Cookie"]?.singleOrNull()
            )
            assertEquals(1, live.state.value.viewerCount)
            val resumedOld = request("$base/api/v1/live/state", cookie = cookies.first())
            assertEquals(200, resumedOld.first)
            assertEquals(
                2,
                JSONObject(resumedOld.second.body).getInt("viewerCount")
            )
            assertEquals(
                "LIVE",
                JSONObject(resumedOld.second.body)
                    .getJSONObject("broadcast")
                    .getString("status")
            )
        } finally {
            server.stop()
        }
    }

    @Test
    fun dormantLiveSessionResumesAfterHiddenWindowAndIsRevokedByRotateAndStop() {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = "{}"
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.failure("unused")
            override fun clientsChanged(clients: Int) = Unit
        }
        var now = 1_000L
        var codeCounter = 0
        var sessionCounter = 0
        val live = RemoteLiveBroadcast(
            clock = { now },
            watchCodeFactory = { "watch-code-${++codeCounter}" },
            sessionIdFactory = { "live-session-${++sessionCounter}" }
        )
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>",
            liveBroadcast = live
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            assertTrue(live.start(RemoteLiveBroadcastConfig(
                sourceMode = RemoteLiveSourceMode.COMPARE,
                showViewerCount = true,
                showStackStats = true
            )))
            fun open(code: String): String {
                val opened = request("$base/live?code=$code", followRedirects = false)
                assertEquals(303, opened.first)
                return checkNotNull(opened.second["Set-Cookie"]?.singleOrNull()).substringBefore(';')
            }
            fun state(cookie: String): Pair<Int, JSONObject?> {
                val result = request("$base/api/v1/live/state", cookie = cookie)
                val json = if (result.first == 200) JSONObject(result.second.body) else null
                return result.first to json
            }

            val hiddenCookie = open("watch-code-1")
            val initial = state(hiddenCookie)
            assertEquals(200, initial.first)
            assertEquals(1, initial.second?.getInt("viewerCount"))

            // A hidden page becomes inactive after 15s and does not count as a viewer.
            now += REMOTE_LIVE_VIEWER_TIMEOUT_MS + 1_000L
            live.pruneExpiredSessions()
            assertEquals(0, live.state.value.viewerCount)
            assertEquals(RemoteLiveBroadcastStatus.LIVE, live.state.value.status)
            assertEquals(1L, live.state.value.generation)

            val secondCookie = open("watch-code-1")
            val secondState = state(secondCookie)
            assertEquals(200, secondState.first)
            assertEquals(1, secondState.second?.getInt("viewerCount"))
            assertEquals(RemoteLiveBroadcastStatus.LIVE, live.state.value.status)

            // Same-generation dormant Cookie can resume within the controlled retention window.
            val resumed = state(hiddenCookie)
            assertEquals(200, resumed.first)
            assertEquals(1L, resumed.second?.getJSONObject("broadcast")?.getLong("generation"))
            assertEquals("LIVE", resumed.second?.getJSONObject("broadcast")?.getString("status"))
            assertEquals(2, resumed.second?.getInt("viewerCount"))
            assertEquals(2, live.state.value.viewerCount)

            // Put both viewers dormant again, then rotate: retained dormant records must be cleared.
            now += REMOTE_LIVE_VIEWER_TIMEOUT_MS + 1_000L
            live.pruneExpiredSessions()
            assertEquals(0, live.state.value.viewerCount)
            assertEquals("watch-code-2", live.rotateWatchCode())
            assertEquals(2L, live.state.value.generation)
            assertEquals(401, state(hiddenCookie).first)
            assertEquals(401, state(secondCookie).first)

            val thirdCookie = open("watch-code-2")
            assertEquals(200, state(thirdCookie).first)
            now += REMOTE_LIVE_VIEWER_TIMEOUT_MS + 1_000L
            live.pruneExpiredSessions()
            assertEquals(0, live.state.value.viewerCount)
            assertTrue(live.stop())
            assertEquals(401, state(thirdCookie).first)
        } finally {
            server.stop()
        }
    }

    @Test
    fun liveFrameRevalidatesSessionBefore204AfterStopRotateOrPause() {
        var raceAction: String? = null
        var codeCounter = 0
        var sessionCounter = 0
        val live = RemoteLiveBroadcast(
            clock = { 1_000L },
            watchCodeFactory = { "watch-${++codeCounter}" },
            sessionIdFactory = { "live-session-${++sessionCounter}" }
        )
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = "{}"

            override fun frame(kind: String): EncodedRemoteFrame? {
                when (raceAction) {
                    "pause" -> live.pause()
                    "stop" -> live.stop()
                    "rotate" -> live.rotateWatchCode()
                }
                return null
            }

            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.failure("unused")

            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>",
            liveBroadcast = live
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            live.start(RemoteLiveBroadcastConfig(sourceMode = RemoteLiveSourceMode.COMPARE))

            fun openLive(code: String): String {
                val opened = request("$base/live?code=$code", followRedirects = false)
                assertEquals(303, opened.first)
                return checkNotNull(opened.second["Set-Cookie"]?.singleOrNull()).substringBefore(';')
            }

            val firstCookie = openLive("watch-1")
            raceAction = "pause"
            val paused = request("$base/api/v1/live/frame.jpg?source=main", cookie = firstCookie)
            assertEquals(409, paused.first)
            assertEquals("LIVE_PAUSED", JSONObject(paused.second.body).getString("code"))

            live.resume()
            raceAction = "stop"
            val stopped = request("$base/api/v1/live/frame.jpg?source=main", cookie = firstCookie)
            assertEquals(401, stopped.first)
            assertEquals("LIVE_REVOKED", JSONObject(stopped.second.body).getString("code"))

            live.start(RemoteLiveBroadcastConfig(sourceMode = RemoteLiveSourceMode.COMPARE))
            assertEquals("watch-2", live.watchCode)
            val secondCookie = openLive("watch-2")
            raceAction = "rotate"
            val rotated = request("$base/api/v1/live/frame.jpg?source=main", cookie = secondCookie)
            assertEquals(401, rotated.first)
            assertEquals("LIVE_REVOKED", JSONObject(rotated.second.body).getString("code"))

            raceAction = null
            assertEquals(401, request("$base/api/v1/live/frame.jpg?source=main", cookie = secondCookie).first)
        } finally {
            server.stop()
        }
    }

    @Test
    fun frameRequestsRecordChannelDemandWhileStatePollingAndLiveStateDoNot() {
        val cached = EncodedRemoteFrame(
            42L,
            1_700_000_000_000L,
            byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0x6a, 0xd9.toByte())
        )
        val requested = java.util.concurrent.CopyOnWriteArrayList<String>()
        val frameCalls = java.util.concurrent.atomic.AtomicInteger()
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = "{}"

            override fun frame(kind: String): EncodedRemoteFrame? {
                frameCalls.incrementAndGet()
                return if (kind == "main" || kind == "stack" || kind == "guide") cached else null
            }

            override fun frameRequested(kind: String) {
                requested += kind
            }

            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.failure("unused")

            override fun clientsChanged(clients: Int) = Unit
        }
        val live = RemoteLiveBroadcast(
            clock = { 1_700_000_000_000L },
            watchCodeFactory = { "watch-code-1" },
            sessionIdFactory = { "live-session-1" }
        )
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>",
            liveBroadcast = live
        )
        server.start(3_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            fun openSession(token: String): String =
                checkNotNull(request("$base/session?token=$token", followRedirects = false)
                    .second["Set-Cookie"]?.singleOrNull()).substringBefore(';')

            val firstView = openSession("view-token")
            val secondView = openSession("view-token")
            val control = openSession("control-token")

            // State polling uses the session but never creates image demand.
            assertEquals(200, request("$base/api/v1/state", cookie = firstView).first)
            assertTrue(requested.isEmpty())

            val firstMain = request("$base/api/v1/frame/main.jpg", cookie = firstView)
            val secondMain = request("$base/api/v1/frame/main.jpg", cookie = secondView)
            assertEquals(200, firstMain.first)
            assertEquals(200, secondMain.first)
            assertTrue(firstMain.second.bytes.contentEquals(cached.jpeg))
            assertTrue(secondMain.second.bytes.contentEquals(cached.jpeg))
            assertEquals("\"42\"", firstMain.second["ETag"]?.singleOrNull())
            assertEquals("\"42\"", secondMain.second["ETag"]?.singleOrNull())
            assertEquals(listOf("main", "main"), requested.toList())

            assertEquals(403, request("$base/api/v1/frame/guide.jpg", cookie = firstView).first)
            assertEquals(listOf("main", "main"), requested.toList())
            val credential = claimCredential(base, control, "frame-demand")
            val guide = request(
                "$base/api/v1/frame/guide.jpg",
                cookie = control,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, guide.first)
            assertTrue(guide.second.bytes.contentEquals(cached.jpeg))
            assertEquals(listOf("main", "main", "guide"), requested.toList())

            assertTrue(live.start(RemoteLiveBroadcastConfig(sourceMode = RemoteLiveSourceMode.COMPARE)))
            val opened = request("$base/live?code=watch-code-1", followRedirects = false)
            assertEquals(303, opened.first)
            val liveCookie = checkNotNull(opened.second["Set-Cookie"]?.singleOrNull()).substringBefore(';')
            val beforeLive = requested.toList()
            val liveState = request("$base/api/v1/live/state", cookie = liveCookie)
            assertEquals(200, liveState.first)
            assertEquals(beforeLive, requested.toList())
            val liveMain = request("$base/api/v1/live/frame.jpg?source=main", cookie = liveCookie)
            assertEquals(200, liveMain.first)
            assertTrue(liveMain.second.bytes.contentEquals(cached.jpeg))
            assertEquals(beforeLive, requested.toList())
            assertTrue(frameCalls.get() >= 6)
        } finally {
            server.stop()
        }
    }

    @Test
    fun concurrentCommandsDoNotBlockOtherIdsAndReplayOneHostExecution() {
        val blockedCalls = AtomicInteger()
        val otherCalls = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = "{}"

            override fun frame(kind: String): EncodedRemoteFrame? = null

            override fun execute(
                context: RemoteRequestContext,
                command: RemoteCommandEnvelope
            ): String = when (command.commandId) {
                "blocked-command-0001" -> {
                    val invocation = blockedCalls.incrementAndGet()
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    RemoteCommandCodec.accepted("first-result-$invocation", command.commandId)
                }
                "blocked-command-0002" -> {
                    val invocation = otherCalls.incrementAndGet()
                    RemoteCommandCodec.accepted("other-result-$invocation", command.commandId)
                }
                else -> throw AssertionError("unexpected command ${command.commandId}")
            }

            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>"
        )
        val pool = Executors.newFixedThreadPool(3)
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val session = request("$base/session?token=control-token", followRedirects = false)
            assertEquals(301, session.first)
            val cookie = checkNotNull(session.second["Set-Cookie"]?.singleOrNull()).substringBefore(';')
            val credential = claimCredential(base, cookie, "command-concurrency")
            val headers = mapOf("X-Indigo-Control" to credential)
            val bodyA = """{"commandId":"blocked-command-0001","type":"capture.snapshot"}"""
            val bodyB = """{"commandId":"blocked-command-0002","type":"mount.stop"}"""

            val firstFuture = pool.submit(Callable {
                request(
                    "$base/api/v1/command",
                    method = "POST",
                    cookie = cookie,
                    body = bodyA,
                    headers = headers
                )
            })
            assertTrue("command A did not reach the host", entered.await(3, TimeUnit.SECONDS))

            val otherFuture = pool.submit(Callable {
                request(
                    "$base/api/v1/command",
                    method = "POST",
                    cookie = cookie,
                    body = bodyB,
                    headers = headers
                )
            })
            val other = otherFuture.get(3, TimeUnit.SECONDS)
            assertEquals(200, other.first)
            assertEquals("false", other.second["X-Indigo-Command-Replayed"]?.singleOrNull())
            assertEquals(
                "other-result-1",
                JSONObject(other.second.body).getString("message")
            )
            assertEquals(1, otherCalls.get())
            assertFalse("command A must remain blocked while B completes", firstFuture.isDone)

            val mismatch = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = """{"commandId":"blocked-command-0001","type":"mount.stop"}""",
                headers = headers
            )
            assertEquals(409, mismatch.first)
            assertEquals(
                "commandId was already used for a different request",
                JSONObject(mismatch.second.body).getString("message")
            )
            assertEquals(1, blockedCalls.get())

            val duplicateFuture = pool.submit(Callable {
                request(
                    "$base/api/v1/command",
                    method = "POST",
                    cookie = cookie,
                    body = bodyA,
                    headers = headers
                )
            })
            Thread.sleep(250)
            assertFalse("same-id duplicate must wait for the in-flight command", duplicateFuture.isDone)

            release.countDown()
            val first = firstFuture.get(3, TimeUnit.SECONDS)
            val duplicate = duplicateFuture.get(3, TimeUnit.SECONDS)
            assertEquals(200, first.first)
            assertEquals(200, duplicate.first)
            assertEquals("false", first.second["X-Indigo-Command-Replayed"]?.singleOrNull())
            assertEquals("true", duplicate.second["X-Indigo-Command-Replayed"]?.singleOrNull())
            assertEquals(
                "first-result-1",
                JSONObject(first.second.body).getString("message")
            )
            assertEquals(first.second.body, duplicate.second.body)
            assertEquals(1, blockedCalls.get())

            val replay = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = bodyA,
                headers = headers
            )
            assertEquals(200, replay.first)
            assertEquals("true", replay.second["X-Indigo-Command-Replayed"]?.singleOrNull())
            assertEquals(first.second.body, replay.second.body)
            assertEquals(1, blockedCalls.get())
            assertEquals(1, otherCalls.get())
        } finally {
            release.countDown()
            pool.shutdownNow()
            pool.awaitTermination(3, TimeUnit.SECONDS)
            server.stop()
        }
    }

    private fun claimCredential(base: String, cookie: String, instance: String): String {
        val claim = controlRequest("$base/api/v1/control", cookie, instance, "claim")
        assertEquals(200, claim.first)
        val json = JSONObject(claim.second.body)
        assertTrue(json.getBoolean("ok"))
        return json.getString("credential")
    }

    private fun jsonKeys(value: JSONObject): Set<String> =
        value.keys().asSequence().toSet()

    private fun controlRequest(
        url: String,
        cookie: String,
        instance: String,
        action: String,
        credential: String? = null
    ): Pair<Int, ResponseData> {
        val headers = mutableMapOf("X-Indigo-Instance" to instance)
        if (credential != null) headers["X-Indigo-Control"] = credential
        return request(
            url,
            method = "POST",
            cookie = cookie,
            body = """{"action":"$action"}""",
            headers = headers
        )
    }

    private fun request(
        url: String,
        method: String = "GET",
        cookie: String? = null,
        body: String? = null,
        contentType: String = "application/json",
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true
    ): Pair<Int, ResponseData> {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = followRedirects
        connection.setRequestProperty("Connection", "close")
        connection.connectTimeout = 3_000
        connection.readTimeout = 3_000
        cookie?.let { connection.setRequestProperty("Cookie", it.substringBefore(';')) }
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", contentType)
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = connection.responseCode
        val responseHeaders = connection.headerFields
        val bytes = (if (code < 400) connection.inputStream else connection.errorStream)
            ?.use { it.readBytes() }
            ?: byteArrayOf()
        connection.disconnect()
        return code to ResponseData(responseHeaders, bytes)
    }

    private data class ResponseData(
        val headers: Map<String, List<String>>,
        val bytes: ByteArray
    ) {
        val body: String get() = bytes.toString(Charsets.UTF_8)

        operator fun get(name: String): List<String>? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    /** Sends every request over one TCP connection, the way the browser does. */
    private fun keepAliveSequence(
        port: Int,
        next: (List<RawResponse>) -> RawRequest?
    ): List<RawResponse> {
        val responses = mutableListOf<RawResponse>()
        val socket = Socket("127.0.0.1", port)
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 5_000
            while (true) {
                val request = next(responses) ?: break
                request.writeTo(socket.outputStream)
                socket.outputStream.flush()
                val response = readRawResponse(socket.inputStream)
                    ?: throw AssertionError(
                        "host closed the connection after ${responses.size} response(s)"
                    )
                responses += response
            }
        } finally {
            socket.close()
        }
        return responses
    }

    private fun webRequest(
        method: String,
        target: String,
        hostHeader: String,
        cookie: String,
        instance: String,
        credential: String? = null,
        contentType: String? = null,
        origin: String? = null,
        body: String = ""
    ): RawRequest {
        val headers = linkedMapOf(
            "Host" to hostHeader,
            "Accept" to "*/*",
            "Cookie" to cookie.substringBefore(';')
        )
        headers["X-Indigo-Instance"] = instance
        if (credential != null) headers["X-Indigo-Control"] = credential
        if (contentType != null) headers["Content-Type"] = contentType
        if (origin != null) headers["Origin"] = origin
        return RawRequest(method, target, headers, body.toByteArray(Charsets.ISO_8859_1))
    }

    private fun readRawResponse(input: InputStream): RawResponse? {
        val statusLine = readAsciiLine(input) ?: return null
        val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
            ?: throw AssertionError("malformed status line: $statusLine")
        val headers = linkedMapOf<String, MutableList<String>>()
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val name = line.substringBefore(':', line)
            headers.getOrPut(name) { mutableListOf() } += line.substringAfter(':', "").trim()
        }
        val length = headers.entries.firstOrNull { it.key.equals("Content-Length", true) }
            ?.value?.firstOrNull()?.toLongOrNull() ?: 0L
        return RawResponse(
            status,
            headers.mapValues { it.value.toList() },
            readExactly(input, length)
        )
    }

    private fun readAsciiLine(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val value = input.read()
            if (value < 0) {
                return if (bytes.size() == 0) null else String(bytes.toByteArray(), Charsets.ISO_8859_1)
            }
            if (value == '\r'.code) {
                input.read()
                break
            }
            bytes.write(value)
        }
        return String(bytes.toByteArray(), Charsets.ISO_8859_1)
    }

    private fun readExactly(input: InputStream, length: Long): ByteArray {
        val bytes = ByteArrayOutputStream()
        var remaining = length
        while (remaining > 0) {
            val value = input.read()
            if (value < 0) break
            bytes.write(value)
            remaining -= 1
        }
        return bytes.toByteArray()
    }

    private class RawRequest(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
        val body: ByteArray
    ) {
        fun writeTo(out: OutputStream) {
            val head = StringBuilder()
            head.append(method).append(' ').append(target).append(" HTTP/1.1\r\n")
            headers.forEach { (name, value) ->
                head.append(name).append(": ").append(value).append("\r\n")
            }
            head.append("Content-Length: ").append(body.size).append("\r\n")
            head.append("Connection: keep-alive\r\n")
            head.append("\r\n")
            out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            out.write(body)
        }
    }

    private class RawResponse(
        val status: Int,
        val headers: Map<String, List<String>>,
        val bodyBytes: ByteArray
    ) {
        val body: String get() = String(bodyBytes, Charsets.ISO_8859_1)

        fun header(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
    }
}
