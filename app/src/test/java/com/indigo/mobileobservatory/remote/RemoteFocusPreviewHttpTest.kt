package com.indigo.mobileobservatory.remote

import java.net.HttpURLConnection
import java.net.URI
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** HTTP permission and exception boundaries for the Host preview-focus endpoint. */
class RemoteFocusPreviewHttpTest {
    private class Data(val headers: Map<String, List<String>>, val body: String) {
        operator fun get(name: String): List<String>? =
            headers.entries.firstOrNull { it.key?.equals(name, ignoreCase = true) == true }?.value
    }

    private fun request(
        url: String,
        method: String = "GET",
        cookie: String? = null,
        body: String? = null,
        headers: Map<String, String> = emptyMap()
    ): Pair<Int, Data> {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 3_000
        connection.readTimeout = 3_000
        connection.setRequestProperty("Connection", "close")
        cookie?.let { connection.setRequestProperty("Cookie", it.substringBefore(';')) }
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = connection.responseCode
        val responseHeaders = connection.headerFields
        val bytes = (if (code < 400) connection.inputStream else connection.errorStream)
            ?.use { it.readBytes() } ?: byteArrayOf()
        connection.disconnect()
        return code to Data(responseHeaders, bytes.toString(Charsets.UTF_8))
    }

    private fun openSession(base: String, token: String): String {
        val response = request("$base/session?token=$token")
        assertTrue(response.first in 300..399)
        val cookie = response.second["Set-Cookie"]?.singleOrNull()
        assertNotNull(cookie)
        return requireNotNull(cookie)
    }

    private fun claim(base: String, cookie: String, instance: String): String {
        val response = request(
            "$base/api/v1/control",
            method = "POST",
            cookie = cookie,
            body = """{"action":"claim"}""",
            headers = mapOf("X-Indigo-Instance" to instance)
        )
        assertEquals(200, response.first)
        val json = JSONObject(response.second.body)
        assertTrue(json.getBoolean("ok"))
        return json.getString("credential")
    }

    @Test
    fun focusPreviewRequiresControlRoleActiveGrantAndFreshSequence() {
        var evaluatorResult: String? = """{"detail":2.5,"brightness":40.0,"issue":null}"""
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = "{}"
            override fun frame(kind: String): EncodedRemoteFrame? = EncodedRemoteFrame(
                7, 1_000L, byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte())
            )
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.accepted("accepted", command.commandId)
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("focus-control-token", "focus-view-token"),
            host,
            "<!doctype html><title>focus</title>",
            previewFocus = { _, _, _ -> evaluatorResult }
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val path = "/api/v1/focus/preview?sequence=7&target=STAR&x=0&y=0&w=32&h=32"

            assertEquals(401, request("$base$path").first)

            val viewerCookie = openSession(base, "focus-view-token")
            val viewer = request("$base$path", cookie = viewerCookie)
            assertEquals(403, viewer.first)
            val viewerFailure = JSONObject(viewer.second.body)
            assertFalse(viewerFailure.getBoolean("ok"))
            assertEquals("control session required", viewerFailure.getString("message"))

            val controlCookie = openSession(base, "focus-control-token")
            // Opening a control link grants eligibility; it does not yet hold the seat.
            val passive = request("$base$path", cookie = controlCookie)
            assertEquals(409, passive.first)

            val credential = claim(base, controlCookie, "focus-tab")
            val controlHeaders = mapOf("X-Indigo-Control" to credential)
            // No active main preview has been delivered yet for this epoch.
            assertEquals(404, request("$base$path", cookie = controlCookie, headers = controlHeaders).first)

            val frame = request(
                "$base/api/v1/frame/main.jpg", cookie = controlCookie, headers = controlHeaders
            )
            assertEquals(200, frame.first)

            assertEquals(
                400,
                request(
                    "$base/api/v1/focus/preview?sequence=7&target=BOGUS&x=0&y=0&w=32&h=32",
                    cookie = controlCookie,
                    headers = controlHeaders
                ).first
            )
            assertEquals(
                400,
                request(
                    "$base/api/v1/focus/preview?sequence=7&target=STAR&x=bad&y=0&w=32&h=32",
                    cookie = controlCookie,
                    headers = controlHeaders
                ).first
            )
            assertEquals(
                404,
                request("$base$path".replace("sequence=7", "sequence=6"), cookie = controlCookie, headers = controlHeaders).first
            )

            val accepted = request("$base$path", cookie = controlCookie, headers = controlHeaders)
            assertEquals(200, accepted.first)
            assertEquals(2.5, JSONObject(accepted.second.body).getDouble("detail"), 1e-9)

            evaluatorResult = null
            assertEquals(400, request("$base$path", cookie = controlCookie, headers = controlHeaders).first)
            evaluatorResult = """{"detail":1.9,"brightness":35.0,"issue":null}"""
            assertEquals(200, request("$base$path", cookie = controlCookie, headers = controlHeaders).first)
        } finally {
            server.stop()
        }
    }

    @Test
    fun focusPreviewExceptionsReturnJsonFailureAndReleaseTheSerializedSlot() {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = "{}"
            override fun frame(kind: String): EncodedRemoteFrame? = EncodedRemoteFrame(
                9, 1_000L, byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte())
            )
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.accepted("accepted", command.commandId)
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("focus-error-control", "focus-error-view"),
            host,
            "<!doctype html><title>focus</title>",
            previewFocus = { _, _, _ -> throw IllegalStateException("focus decoder failed") }
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val cookie = openSession(base, "focus-error-control")
            val credential = claim(base, cookie, "focus-error-tab")
            val headers = mapOf("X-Indigo-Control" to credential)
            assertEquals(200, request("$base/api/v1/frame/main.jpg", cookie = cookie, headers = headers).first)

            // Unit-test Android stubs make the JPEG region decoder throw. The HTTP boundary
            // must return a structured failure instead of crashing and must release the slot.
            val url = "$base/api/v1/focus/preview?sequence=9&target=STAR&x=0&y=0&w=32&h=32"
            repeat(2) { attempt ->
                val response = request(url, cookie = cookie, headers = headers)
                assertEquals("attempt $attempt", 500, response.first)
                val json = JSONObject(response.second.body)
                assertFalse(json.getBoolean("ok"))
                assertEquals("remote request failed", json.getString("message"))
                assertFalse(response.second.body.contains("focus decoder failed"))
                assertEquals(setOf("ok", "message"), json.keys().asSequence().toSet())
            }
        } finally {
            server.stop()
        }
    }
}
