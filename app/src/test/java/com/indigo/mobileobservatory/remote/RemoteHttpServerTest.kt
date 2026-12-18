package com.indigo.mobileobservatory.remote

import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class RemoteHttpServerTest {
    @Test
    fun tokenExchangeProtectsStateFramesAndControlCommands() {
        val commands = mutableListOf<RemoteCommandEnvelope>()
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("clients", clients)
                    .put("controller", context.control.isController)
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? =
                EncodedRemoteFrame(7, 1_000, byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()))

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

            val state = request("$base/api/v1/state", cookie = cookie)
            assertEquals(200, state.first)
            assertTrue(state.second.body.contains("\"role\":\"control\""))
            assertTrue(state.second.body.contains("\"controller\":true"))

            val frame = request("$base/api/v1/frame/main.jpg", cookie = cookie)
            assertEquals(200, frame.first)
            assertEquals("image/jpeg", frame.second["Content-Type"]?.singleOrNull())

            val commandBody = """{"commandId":"capture-test-0001","type":"capture.snapshot"}"""
            val command = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = commandBody
            )
            assertEquals(200, command.first)
            assertEquals(listOf(RemoteCommand.CaptureSnapshot), commands.map(RemoteCommandEnvelope::command))
            assertEquals("false", command.second["X-Indigo-Command-Replayed"]?.singleOrNull())

            val replay = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = commandBody
            )
            assertEquals(200, replay.first)
            assertEquals("true", replay.second["X-Indigo-Command-Replayed"]?.singleOrNull())
            assertEquals(1, commands.size)

            val secondSession = request("$base/session?token=control-token&client=android", followRedirects = false)
            val secondCookie = secondSession.second["Set-Cookie"]?.singleOrNull()
            assertNotNull(secondCookie)
            val secondState = request("$base/api/v1/state", cookie = secondCookie)
            assertEquals(200, secondState.first)
            assertTrue(secondState.second.body.contains("\"controller\":false"))
            val blocked = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = secondCookie,
                body = """{"commandId":"capture-test-0002","type":"capture.snapshot"}"""
            )
            assertEquals(409, blocked.first)
            assertEquals(1, commands.size)

            val viewerSession = request("$base/session?token=view-token", followRedirects = false)
            assertTrue(viewerSession.first in 300..399)
            val viewerCookie = viewerSession.second["Set-Cookie"]?.singleOrNull()
            assertNotNull(viewerCookie)
            val viewerCommand = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = viewerCookie,
                body = """{"commandId":"viewer-command-0001","type":"capture.snapshot"}"""
            )
            assertEquals(403, viewerCommand.first)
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
                    .put("control", JSONObject()
                        .put("held", true)
                        .put("isController", context.control.isController))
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

            val viewer = request(
                "$base/api/v1/files/import?name=photo.jpg",
                method = "POST",
                cookie = viewCookie,
                body = "hello",
                contentType = "application/octet-stream"
            )
            assertEquals(403, viewer.first)
            assertFalse(called)

            val wrongType = request(
                "$base/api/v1/files/import?name=photo.jpg",
                method = "POST",
                cookie = controlCookie,
                body = "hello"
            )
            assertEquals(400, wrongType.first)
            assertFalse(called)

            val uploaded = request(
                "$base/api/v1/files/import?name=photo.jpg",
                method = "POST",
                cookie = controlCookie,
                body = "hello",
                contentType = "application/octet-stream"
            )
            assertEquals(200, uploaded.first)
            assertTrue(called)
            assertEquals("hello", received)
        } finally {
            server.stop()
        }
    }

    @Test
    fun fileListAndDownloadRequireControlSessionAndOpaqueIds() {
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
                    .put("control", JSONObject()
                        .put("held", true)
                        .put("isController", context.control.isController))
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
            "<!doctype html><title>remote</title>"
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val controlCookie = request("$base/session?token=control-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val viewCookie = request("$base/session?token=view-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            assertTrue(controlCookie.startsWith("indigo_remote="))
            assertTrue(viewCookie.startsWith("indigo_remote="))

            assertEquals(403, request("$base/api/v1/files", cookie = viewCookie).first)
            val listing = request("$base/api/v1/files?scope=captures", cookie = controlCookie)
            assertEquals(200, listing.first)
            val rootJson = JSONObject(listing.second.body)
            val entry = rootJson.getJSONArray("files").getJSONObject(0)
            val id = entry.getString("id")
            assertTrue(id.startsWith("f-"))
            assertEquals("shot.jpg", entry.getString("name"))
            assertFalse(listing.second.body.contains(captures.absolutePath.replace("\\", "\\\\")))

            assertEquals(403, request("$base/api/v1/files/$id", cookie = viewCookie).first)
            val download = request("$base/api/v1/files/$id", cookie = controlCookie)
            assertEquals(200, download.first)
            assertEquals("file-content", download.second.body)
            assertTrue(download.second["Content-Disposition"]!!.single().contains("shot.jpg"))
            assertTrue(download.second["Content-Disposition"]!!.single().contains("attachment"))

            assertEquals(
                404,
                request("$base/api/v1/files/f-000000000000000000000000", cookie = controlCookie).first
            )
        } finally {
            server.stop()
            root.deleteRecursively()
        }
    }

    private fun request(
        url: String,
        method: String = "GET",
        cookie: String? = null,
        body: String? = null,
        contentType: String = "application/json",
        followRedirects: Boolean = true
    ): Pair<Int, ResponseData> {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = followRedirects
        connection.setRequestProperty("Connection", "close")
        connection.connectTimeout = 3_000
        connection.readTimeout = 3_000
        cookie?.let { connection.setRequestProperty("Cookie", it.substringBefore(';')) }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", contentType)
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = connection.responseCode
        val headers = connection.headerFields
        val bytes = (if (code < 400) connection.inputStream else connection.errorStream)
            ?.use { it.readBytes() }
            ?: byteArrayOf()
        connection.disconnect()
        return code to ResponseData(headers, bytes.toString(Charsets.UTF_8))
    }

    private data class ResponseData(
        val headers: Map<String, List<String>>,
        val body: String
    ) {
        operator fun get(name: String): List<String>? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }
}
