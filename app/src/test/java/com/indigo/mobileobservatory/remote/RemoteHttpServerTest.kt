package com.indigo.mobileobservatory.remote

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URI
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteHttpServerTest {
    @Test
    fun tokenExchangeProtectsStateFramesAndControlCommands() {
        val commands = mutableListOf<RemoteCommandEnvelope>()
        var frameCalls = 0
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
            "<!doctype html><title>remote</title>"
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
        File(captures, "JPG/shot.jpg").apply {
            parentFile?.mkdirs()
            writeText("file-content")
        }
        val repository = RemoteFileRepository(captures, null)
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
            "<!doctype html><title>remote</title>",
            renderPreview = { source, frame, authorized ->
                check(authorized())
                check(source.name == "shot.jpg")
                RemoteFilePreview("preview-$frame".toByteArray(), 4)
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
            val sample = request("$preview?frame=2", cookie = controlCookie, headers = headers)
            assertEquals(200, sample.first)
            assertEquals("preview-2", sample.second.body)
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

    private fun claimCredential(base: String, cookie: String, instance: String): String {
        val claim = controlRequest("$base/api/v1/control", cookie, instance, "claim")
        assertEquals(200, claim.first)
        val json = JSONObject(claim.second.body)
        assertTrue(json.getBoolean("ok"))
        return json.getString("credential")
    }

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
        return code to ResponseData(responseHeaders, bytes.toString(Charsets.UTF_8))
    }

    private data class ResponseData(
        val headers: Map<String, List<String>>,
        val body: String
    ) {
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
