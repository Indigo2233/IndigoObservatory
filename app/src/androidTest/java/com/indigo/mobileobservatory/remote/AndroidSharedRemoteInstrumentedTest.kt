package com.indigo.mobileobservatory.remote

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.remote.shared.RemoteCommands
import com.indigo.mobileobservatory.remote.shared.RemoteConnectionPhase
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceRole
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidSharedRemoteInstrumentedTest {
    @Test
    fun embeddedComposeWebAssetsAndAndroidSharedClientWorkTogether() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val assets = AndroidRemoteWebAssetStore(context)
        assertTrue("index.html must be packaged inside the APK", assets.hasIndex())
        val index = assets.open("index.html") ?: error("missing index.html")
        val indexText = index.openStream().use { it.readBytes().toString(Charsets.UTF_8) }
        assertTrue(indexText.contains("indigo-remote.js"))
        assertTrue(indexText.contains("apple-mobile-web-app-capable"))
        val script = assets.open("indigo-remote.js") ?: error("missing indigo-remote.js")
        assertEquals("text/javascript; charset=utf-8", script.mimeType)
        val scriptBytes = script.openStream().use { it.readBytes() }
        assertTrue(scriptBytes.isNotEmpty())
        assertEquals(scriptBytes.size.toLong(), script.length)

        val frameBitmap = Bitmap.createBitmap(24, 16, Bitmap.Config.ARGB_8888)
        frameBitmap.eraseColor(0xFF18384A.toInt())
        val frameBytes = ByteArrayOutputStream().use { output ->
            frameBitmap.compress(Bitmap.CompressFormat.JPEG, 85, output)
            output.toByteArray()
        }
        assertTrue(frameBytes.isNotEmpty())

        val commands = mutableListOf<RemoteCommandEnvelope>()
        var frameRequests = 0
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2)
                        .put("capabilities", JSONArray().put("camera.gain")))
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
                        .put("name", "ZWO ASI585MC")
                        .put("exposureUs", 1_000_000.0)
                        .put("gain", 120.0)
                        .put("gainLabel", "Gain"))
                    .put("frames", JSONObject()
                        .put("main", 1)
                        .put("stack", 0)
                        .put("guide", 0)
                        .put("preferred", "main"))
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? {
                if (kind != "main") return null
                frameRequests += 1
                return EncodedRemoteFrame(1, System.currentTimeMillis(), frameBytes)
            }

            override fun execute(
                context: RemoteRequestContext,
                command: RemoteCommandEnvelope
            ): String {
                commands += command
                return RemoteCommandCodec.accepted("accepted", command.commandId)
            }

            override fun clientsChanged(clients: Int) = Unit
        }

        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control-token", "view-token"),
            host = host,
            pageHtml = "<html>legacy</html>",
            webAssets = assets
        )
        server.start(1_000, true)
        val base = "http://127.0.0.1:${server.listeningPort}"
        try {
            val indexResponse = httpGet("$base/")
            assertEquals(200, indexResponse.status)
            assertTrue(indexResponse.body.contains("indigo-remote.js"))
            assertTrue(indexResponse.headers["content-security-policy"].orEmpty().contains("'wasm-unsafe-eval'"))
            assertEquals("no-cache", indexResponse.headers["cache-control"])

            val scriptResponse = httpGet("$base/indigo-remote.js")
            assertEquals(200, scriptResponse.status)
            assertEquals("text/javascript; charset=utf-8", scriptResponse.headers["content-type"])
            assertEquals(scriptBytes.size.toLong(), scriptResponse.length)

            val wasmName = Regex("[0-9a-f]{20}\\.wasm")
                .find(scriptBytes.toString(Charsets.UTF_8))
                ?.value
            assertNotNull("webpack bundle must reference a hashed wasm asset", wasmName)
            val wasmResponse = httpGet("$base/$wasmName")
            assertEquals(200, wasmResponse.status)
            assertEquals("application/wasm", wasmResponse.headers["content-type"])
            assertEquals("public, max-age=31536000, immutable", wasmResponse.headers["cache-control"])
            assertTrue(wasmResponse.length > 1_000_000L)

            val controller = RemoteWorkspaceController(pollIntervalMs = 120)
            try {
                controller.start("$base/session?token=control-token")
                val passive = withTimeout(15_000) {
                    controller.state.first {
                        it.phase == RemoteConnectionPhase.CONNECTED &&
                            it.snapshot != null &&
                            it.preview != null
                    }
                }
                assertEquals(RemoteWorkspaceRole.CONTROL, passive.role)
                assertTrue(!passive.isController)
                val passivePreview = passive.preview
                assertNotNull("Android BitmapFactory must decode the Host JPEG preview", passivePreview)
                assertEquals(24, passivePreview!!.bitmap.width)
                assertEquals(16, passivePreview.bitmap.height)

                controller.claimControl()
                val state = withTimeout(15_000) {
                    controller.state.first {
                        it.isController &&
                            it.snapshot?.control?.isController == true &&
                            it.feedback?.ok == true
                    }
                }
                assertEquals(RemoteWorkspaceRole.CONTROL, state.role)
                assertTrue(state.isController)
                assertTrue(state.canControl)
                val preview = state.preview
                assertNotNull("Android BitmapFactory must decode the Host JPEG preview", preview)
                assertEquals(24, preview!!.bitmap.width)
                assertEquals(16, preview.bitmap.height)
                assertTrue(frameRequests >= 1)

                controller.sendCommand(RemoteCommands.setGain(180.0))
                withTimeout(5_000) {
                    while (commands.isEmpty()) delay(20)
                }
                assertEquals(RemoteCommand.SetGain(180.0f), commands.single().command)
                val feedback = withTimeout(5_000) {
                    controller.state.first { it.feedback?.message == "accepted" }
                }
                assertTrue(feedback.feedback?.ok == true)
                assertEquals("accepted", feedback.feedback?.message)
            } finally {
                controller.close()
            }
        } finally {
            server.stop()
        }
    }

    private data class HttpResult(
        val status: Int,
        val headers: Map<String, String>,
        val body: String,
        val length: Long
    )

    private fun httpGet(url: String): HttpResult {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 10_000
        return try {
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            val bytes = stream?.use { it.readBytes() } ?: byteArrayOf()
            val headers = connection.headerFields.entries
                .filter { it.key != null }
                .associate { it.key.lowercase() to (it.value.firstOrNull().orEmpty()) }
            val contentLength = headers["content-length"]?.toLongOrNull() ?: bytes.size.toLong()
            HttpResult(
                status = status,
                headers = headers,
                body = if (connection.contentType?.startsWith("text/") == true) {
                    bytes.toString(Charsets.UTF_8)
                } else "",
                length = contentLength
            )
        } finally {
            connection.disconnect()
        }
    }
}
