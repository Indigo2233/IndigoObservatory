package com.indigo.mobileobservatory.remote

import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteHttpPreviewApiTest {
    @Test
    fun previewRequiresActiveControlAndValidFrameIndex() {
        val root = Files.createTempDirectory("indigo-http-preview-auth").toFile()
        val captures = File(root, "captures").apply { mkdirs() }
        File(captures, "JPG/shot.jpg").apply {
            parentFile?.mkdirs()
            writeText("original-bytes")
        }
        val repository = RemoteFileRepository(captures, null)
        val id = repository.list("captures", 0, 10, null).files.single().id
        val renders = AtomicInteger()
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            previewHost(repository),
            "<html></html>",
            renderPreview = { source, index, authorized ->
                check(authorized())
                assertEquals("shot.jpg", source.name)
                renders.incrementAndGet()
                RemoteFilePreview("frame-$index".toByteArray(), 3)
            }
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val controlCookie = sessionCookie(base, "control-token")
            val secondControlCookie = sessionCookie(base, "control-token")
            val viewCookie = sessionCookie(base, "view-token")
            val preview = "$base/api/v1/files/$id/preview"

            assertEquals(401, request("$preview?frame=0").first)
            assertEquals(403, request("$preview?frame=0", cookie = viewCookie).first)
            assertEquals(409, request("$preview?frame=0", cookie = controlCookie).first)
            assertEquals(0, renders.get())

            val credential = claimCredential(base, controlCookie, "preview-tab")
            val headers = mapOf("X-Indigo-Control" to credential)

            // Another control-eligible session stays read-only until it takes over explicitly.
            assertEquals(409, request("$preview?frame=0", cookie = controlCookie).first)
            assertEquals(
                409,
                request("$preview?frame=0", cookie = controlCookie, headers = mapOf("X-Indigo-Control" to "wrong")).first
            )
            assertEquals(
                409,
                request("$preview?frame=0", cookie = secondControlCookie, headers = headers).first
            )
            // A viewer session cannot borrow the active controller credential.
            assertEquals(
                403,
                request("$preview?frame=0", cookie = viewCookie, headers = headers).first
            )
            assertEquals(0, renders.get())

            // The frame index must be one non-negative integer.
            assertEquals(400, request(preview, cookie = controlCookie, headers = headers).first)
            assertEquals(400, request("$preview?frame=", cookie = controlCookie, headers = headers).first)
            assertEquals(400, request("$preview?frame=abc", cookie = controlCookie, headers = headers).first)
            assertEquals(400, request("$preview?frame=-1", cookie = controlCookie, headers = headers).first)
            assertEquals(
                400,
                request("$preview?frame=1&frame=2", cookie = controlCookie, headers = headers).first
            )
            assertEquals(
                400,
                request(
                    "$preview?frame=999999999999999999999",
                    cookie = controlCookie,
                    headers = headers
                ).first
            )
            assertEquals(0, renders.get())

            // Unknown ids and extra path segments fail before rendering.
            assertEquals(
                404,
                request(
                    "$base/api/v1/files/f-000000000000000000000000/preview?frame=0",
                    cookie = controlCookie,
                    headers = headers
                ).first
            )
            assertEquals(
                404,
                request("$base/api/v1/files/$id/extra/preview?frame=0", cookie = controlCookie, headers = headers).first
            )
            assertEquals(0, renders.get())

            // Index past the Host frame count renders once, then returns 404 without a count header.
            val outOfRange = request("$preview?frame=3", cookie = controlCookie, headers = headers)
            assertEquals(404, outOfRange.first)
            assertNull(outOfRange.second["X-Indigo-Frame-Count"])
            assertEquals(1, renders.get())
            val farOutOfRange = request("$preview?frame=999", cookie = controlCookie, headers = headers)
            assertEquals(404, farOutOfRange.first)
            assertNull(farOutOfRange.second["X-Indigo-Frame-Count"])
            assertEquals(2, renders.get())

            val first = request("$preview?frame=0", cookie = controlCookie, headers = headers)
            assertEquals(200, first.first)
            assertEquals("frame-0", first.second.body)
            assertEquals("image/jpeg", first.second["Content-Type"]?.single())
            assertEquals("3", first.second["X-Indigo-Frame-Count"]?.single())
            assertTrue(first.second["Cache-Control"]?.single().orEmpty().contains("no-store"))
            assertEquals("nosniff", first.second["X-Content-Type-Options"]?.single())

            // Preview frames stay re-fetchable and never require a download ticket.
            val repeated = request("$preview?frame=0", cookie = controlCookie, headers = headers)
            assertEquals(200, repeated.first)
            assertEquals("frame-0", repeated.second.body)
            assertEquals("3", repeated.second["X-Indigo-Frame-Count"]?.single())
            val last = request("$preview?frame=2", cookie = controlCookie, headers = headers)
            assertEquals(200, last.first)
            assertEquals("frame-2", last.second.body)
            assertEquals("3", last.second["X-Indigo-Frame-Count"]?.single())
            assertEquals(5, renders.get())
        } finally {
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun previewRevocationBusyAndRendererFailuresNeverLeakFrames() {
        val root = Files.createTempDirectory("indigo-http-preview-race").toFile()
        val captures = File(root, "captures").apply { mkdirs() }
        File(captures, "JPG/shot.jpg").apply {
            parentFile?.mkdirs()
            writeText("original-bytes")
        }
        val repository = RemoteFileRepository(captures, null)
        val id = repository.list("captures", 0, 10, null).files.single().id
        val authority = RemoteControlAuthority()
        val mode = AtomicReference("normal")
        val renderEntered = CountDownLatch(1)
        val releaseGate = CountDownLatch(1)
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            previewHost(repository),
            "<html></html>",
            controlAuthority = authority,
            renderPreview = { _, index, authorized ->
                when (mode.get()) {
                    "revoke" -> {
                        authority.revoke()
                        check(authorized())
                        RemoteFilePreview("leak-$index".toByteArray(), 3)
                    }
                    "throw" -> throw IllegalStateException("decode failed")
                    "null" -> null
                    "block" -> {
                        renderEntered.countDown()
                        check(releaseGate.await(5, TimeUnit.SECONDS))
                        check(authorized())
                        RemoteFilePreview("frame-$index".toByteArray(), 3)
                    }
                    else -> {
                        check(authorized())
                        RemoteFilePreview("frame-$index".toByteArray(), 3)
                    }
                }
            }
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val controlCookie = sessionCookie(base, "control-token")
            val credential = claimCredential(base, controlCookie, "preview-a")
            val headers = mapOf("X-Indigo-Control" to credential)
            val preview = "$base/api/v1/files/$id/preview"

            assertEquals(200, request("$preview?frame=1", cookie = controlCookie, headers = headers).first)

            mode.set("throw")
            val thrown = request("$preview?frame=1", cookie = controlCookie, headers = headers)
            assertEquals(404, thrown.first)
            assertNull(thrown.second["X-Indigo-Frame-Count"])
            assertFalse(thrown.second.body.contains("frame-"))

            mode.set("null")
            val missing = request("$preview?frame=1", cookie = controlCookie, headers = headers)
            assertEquals(404, missing.first)
            assertNull(missing.second["X-Indigo-Frame-Count"])

            // One native decode at a time: a concurrent preview receives 409 instead of leaking work.
            mode.set("block")
            val firstResult = AtomicReference<Pair<Int, ResponseData>?>(null)
            val firstError = AtomicReference<Throwable?>(null)
            val worker = Thread {
                try {
                    firstResult.set(request("$preview?frame=0", cookie = controlCookie, headers = headers))
                } catch (failure: Throwable) {
                    firstError.set(failure)
                }
            }
            worker.start()
            assertTrue("preview render did not start", renderEntered.await(3, TimeUnit.SECONDS))
            val busy = request("$preview?frame=2", cookie = controlCookie, headers = headers)
            assertEquals(409, busy.first)
            assertNull(busy.second["X-Indigo-Frame-Count"])
            releaseGate.countDown()
            worker.join(5_000)
            assertNull(firstError.get())
            val completed = firstResult.get()
            assertNotNull(completed)
            assertEquals(200, completed!!.first)
            assertEquals("frame-0", completed.second.body)
            assertEquals("3", completed.second["X-Indigo-Frame-Count"]?.single())

            // Losing control during render returns 409 and discards the rendered frame.
            mode.set("revoke")
            val revoked = request("$preview?frame=1", cookie = controlCookie, headers = headers)
            assertEquals(409, revoked.first)
            assertNull(revoked.second["X-Indigo-Frame-Count"])
            assertFalse(revoked.second.body.contains("leak"))

            // The revoked credential cannot preview again.
            mode.set("normal")
            assertEquals(409, request("$preview?frame=0", cookie = controlCookie, headers = headers).first)

            // A fresh explicit claim works after revocation.
            val freshCredential = claimCredential(base, controlCookie, "preview-b")
            val freshHeaders = mapOf("X-Indigo-Control" to freshCredential)
            val fresh = request("$preview?frame=2", cookie = controlCookie, headers = freshHeaders)
            assertEquals(200, fresh.first)
            assertEquals("frame-2", fresh.second.body)
            assertEquals("3", fresh.second["X-Indigo-Frame-Count"]?.single())
        } finally {
            releaseGate.countDown()
            server.stop()
            root.deleteRecursively()
        }
    }

    private fun previewHost(repository: RemoteFileRepository) =
        object : RemoteHostPort, RemoteFilePort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject().put("version", 2))
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? = null

            override fun execute(
                context: RemoteRequestContext,
                command: RemoteCommandEnvelope
            ): String = RemoteCommandCodec.accepted("accepted", command.commandId)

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

    private fun sessionCookie(base: String, token: String): String {
        val response = request("$base/session?token=$token", followRedirects = false)
        val cookie = response.second["Set-Cookie"]!!.single()
        assertTrue(cookie.startsWith("indigo_remote="))
        return cookie.substringBefore(';')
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
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true
    ): Pair<Int, ResponseData> {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = followRedirects
        connection.setRequestProperty("Connection", "close")
        connection.connectTimeout = 3_000
        connection.readTimeout = 3_000
        cookie?.let { connection.setRequestProperty("Cookie", it) }
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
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
}
