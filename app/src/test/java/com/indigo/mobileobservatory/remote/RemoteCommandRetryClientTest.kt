package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.remote.shared.RemoteCommands
import com.indigo.mobileobservatory.remote.shared.RemoteConnectionPhase
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exercises the shared client over a real socket with a deliberately unreliable
 * transport. The fake Host records the commandId and exact body bytes before
 * returning or dropping each response.
 */
class RemoteCommandRetryClientTest {
    private enum class CommandMode {
        DROP_RESPONSE_THEN_REPLAY,
        HTTP_503_TWICE_THEN_OK,
        REJECT_409,
        REJECT_BUSINESS,
        HOLD_FIRST_THEN_503
    }

    private data class CapturedCommand(
        val commandId: String,
        val type: String,
        val body: String
    )

    private data class HttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String
    )

    private class FakeRemoteTransportServer(
        val mode: CommandMode
    ) : Closeable {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val workers: ExecutorService = Executors.newCachedThreadPool()
        private val acceptThread = thread(start = true, isDaemon = true, name = "fake-remote-transport") {
            while (!server.isClosed) {
                try {
                    val connection = server.accept()
                    workers.execute { handle(connection) }
                } catch (_: IOException) {
                    break
                }
            }
        }

        val port: Int get() = server.localPort
        val commandRequests = CopyOnWriteArrayList<CapturedCommand>()
        val executeCount = AtomicInteger()
        val firstCommandArrived = CountDownLatch(1)
        val releaseFirstCommand = CountDownLatch(1)
        private val commandRequestCount = AtomicInteger()
        private val executedIds = ConcurrentHashMap.newKeySet<String>()
        @Volatile private var claimed = false

        private fun handle(connection: Socket) {
            connection.use { socket ->
                val request = readRequest(BufferedInputStream(socket.getInputStream())) ?: return
                when {
                    request.method == "GET" && request.path == "/session" ->
                        respond(
                            socket,
                            302,
                            "Found",
                            "",
                            listOf("Set-Cookie: indigo_remote=fake-session; Path=/; HttpOnly")
                        )
                    request.method == "GET" && request.path == "/api/v1/state" ->
                        respondJson(socket, 200, stateJson())
                    request.method == "POST" && request.path == "/api/v1/control" -> control(socket, request)
                    request.method == "POST" && request.path == "/api/v1/command" -> command(socket, request)
                    else -> respondJson(socket, 404, JSONObject().put("ok", false).put("message", "not found").toString())
                }
            }
        }

        private fun control(socket: Socket, request: HttpRequest) {
            val action = runCatching { JSONObject(request.body).optString("action") }.getOrDefault("")
            when (action) {
                "claim", "takeover" -> {
                    claimed = true
                    respondJson(
                        socket,
                        200,
                        JSONObject()
                            .put("ok", true)
                            .put("message", "claimed")
                            .put("control", JSONObject()
                                .put("held", true)
                                .put("isController", true)
                                .put("epoch", 1))
                            .put("credential", "op-1")
                            .toString()
                    )
                }
                "release" -> {
                    claimed = false
                    respondJson(
                        socket,
                        200,
                        JSONObject()
                            .put("ok", true)
                            .put("message", "released")
                            .put("control", JSONObject()
                                .put("held", false)
                                .put("isController", false)
                                .put("epoch", 1))
                            .toString()
                    )
                }
                "heartbeat" -> respondJson(
                    socket,
                    200,
                    JSONObject()
                        .put("ok", claimed)
                        .put("message", if (claimed) "heartbeat" else "not controller")
                        .put("control", JSONObject()
                            .put("held", claimed)
                            .put("isController", claimed)
                            .put("epoch", 1))
                        .apply { if (claimed) put("credential", "op-1") }
                        .toString()
                )
                else -> respondJson(
                    socket,
                    400,
                    JSONObject().put("ok", false).put("message", "invalid control action").toString()
                )
            }
        }

        private fun command(socket: Socket, request: HttpRequest) {
            val root = JSONObject(request.body)
            val commandId = root.optString("commandId")
            val type = root.optString("type")
            commandRequests += CapturedCommand(commandId, type, request.body)
            val requestIndex = commandRequestCount.incrementAndGet()
            when (mode) {
                CommandMode.DROP_RESPONSE_THEN_REPLAY -> {
                    if (executedIds.add(commandId)) executeCount.incrementAndGet()
                    if (requestIndex == 1) {
                        // The Host executed the command, but the response is lost.
                        return
                    }
                    respondCommandSuccess(socket, commandId, replayed = requestIndex > 1)
                }
                CommandMode.HTTP_503_TWICE_THEN_OK -> {
                    if (requestIndex <= 2) {
                        respondJson(
                            socket,
                            503,
                            JSONObject().put("ok", false).put("message", "temporarily busy").toString()
                        )
                        return
                    }
                    if (executedIds.add(commandId)) executeCount.incrementAndGet()
                    respondCommandSuccess(socket, commandId, replayed = false)
                }
                CommandMode.REJECT_409 -> respondJson(
                    socket,
                    409,
                    JSONObject().put("ok", false).put("message", "state conflict").toString()
                )
                CommandMode.REJECT_BUSINESS -> respondJson(
                    socket,
                    200,
                    JSONObject()
                        .put("ok", false)
                        .put("message", "rejected by host")
                        .put("commandId", commandId)
                        .toString()
                )
                CommandMode.HOLD_FIRST_THEN_503 -> {
                    if (requestIndex == 1) {
                        firstCommandArrived.countDown()
                        releaseFirstCommand.await(5, TimeUnit.SECONDS)
                        respondJson(
                            socket,
                            503,
                            JSONObject().put("ok", false).put("message", "temporarily busy").toString()
                        )
                        return
                    }
                    if (executedIds.add(commandId)) executeCount.incrementAndGet()
                    respondCommandSuccess(socket, commandId, replayed = false)
                }
            }
        }

        private fun respondCommandSuccess(socket: Socket, commandId: String, replayed: Boolean) {
            respondJson(
                socket,
                200,
                JSONObject()
                    .put("ok", true)
                    .put("message", "accepted")
                    .put("commandId", commandId)
                    .toString(),
                if (replayed) listOf("X-Indigo-Command-Replayed: true") else emptyList()
            )
        }

        private fun stateJson(): String {
            val capabilities = JSONArray()
                .put("camera.gain")
                .put("mount.manualLease")
                .put("sequence.simple")
                .put("guide.control")
                .put("guide.cameraSettings")
                .put("files.browse")
                .put("files.trash")
                .put("solar.roi")
                .put("camera.virtualObservation")
            return JSONObject()
                .put("ok", true)
                .put("role", "control")
                .put("protocol", JSONObject()
                    .put("version", 2)
                    .put("minimumClientVersion", 2)
                    .put("capabilities", capabilities))
                .put("client", JSONObject().put("id", "fake-session").put("kind", "android"))
                .put("control", JSONObject()
                    .put("held", claimed)
                    .put("isController", claimed)
                    .put("epoch", 1))
                .put("host", JSONObject().put("phase", "RUNNING").put("clients", 1))
                .put("camera", JSONObject()
                    .put("state", "Connected")
                    .put("exposureUs", 1_000_000.0)
                    .put("gain", 120.0))
                .put("frames", JSONObject()
                    .put("main", 0)
                    .put("stack", 0)
                    .put("guide", 0)
                    .put("preferred", "main"))
                .toString()
        }

        private fun readRequest(input: InputStream): HttpRequest? {
            fun line(): String? {
                val value = StringBuilder()
                while (true) {
                    val byte = input.read()
                    if (byte < 0) return value.takeIf { it.isNotEmpty() }?.toString()
                    if (byte == '\n'.code) return value.toString().trimEnd('\r')
                    value.append(byte.toChar())
                }
            }
            val requestLine = line()?.takeIf { it.isNotBlank() } ?: return null
            val parts = requestLine.split(" ")
            val headers = linkedMapOf<String, String>()
            while (true) {
                val header = line() ?: break
                if (header.isEmpty()) break
                val separator = header.indexOf(':')
                if (separator > 0) {
                    headers[header.substring(0, separator).trim().lowercase()] =
                        header.substring(separator + 1).trim()
                }
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyBytes = if (contentLength > 0) input.readNBytes(contentLength) else ByteArray(0)
            if (bodyBytes.size != contentLength) return null
            return HttpRequest(
                method = parts.getOrElse(0) { "" },
                path = parts.getOrElse(1) { "" }.substringBefore('?'),
                headers = headers,
                body = String(bodyBytes, Charsets.UTF_8)
            )
        }

        private fun respondJson(
            socket: Socket,
            code: Int,
            body: String,
            extraHeaders: List<String> = emptyList()
        ) {
            respond(socket, code, reason(code), body, extraHeaders)
        }

        private fun respond(
            socket: Socket,
            code: Int,
            reason: String,
            body: String,
            extraHeaders: List<String> = emptyList()
        ) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            val headers = buildString {
                append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
                if (body.isNotEmpty()) append("Content-Type: application/json; charset=utf-8\r\n")
                append("Content-Length: ").append(bytes.size).append("\r\n")
                append("Connection: close\r\n")
                extraHeaders.forEach { append(it).append("\r\n") }
                append("\r\n")
            }
            val output: OutputStream = socket.getOutputStream()
            output.write(headers.toByteArray(Charsets.US_ASCII))
            if (bytes.isNotEmpty()) output.write(bytes)
            output.flush()
        }

        private fun reason(code: Int): String = when (code) {
            200 -> "OK"
            302 -> "Found"
            400 -> "Bad Request"
            409 -> "Conflict"
            503 -> "Service Unavailable"
            else -> "Error"
        }

        override fun close() {
            releaseFirstCommand.countDown()
            runCatching { server.close() }
            workers.shutdownNow()
            acceptThread.interrupt()
        }
    }

    private suspend fun connectedController(server: FakeRemoteTransportServer): RemoteWorkspaceController {
        val controller = RemoteWorkspaceController(pollIntervalMs = 40)
        controller.start("http://127.0.0.1:${server.port}/session?token=control-token")
        withTimeout(10_000) {
            controller.state.first { it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null }
        }
        controller.claimControl()
        withTimeout(10_000) {
            controller.state.first { it.canControl && it.snapshot?.control?.isController == true }
        }
        return controller
    }

    @Test
    fun droppedCommandResponseRetriesSameCommandIdAndHostExecutesOnce() = runBlocking {
        val server = FakeRemoteTransportServer(CommandMode.DROP_RESPONSE_THEN_REPLAY)
        val controller = connectedController(server)
        try {
            controller.sendCommand(RemoteCommands.setGain(180.0))
            withTimeout(10_000) {
                controller.state.first {
                    it.busyCommand == null && server.commandRequests.size >= 2
                }
            }
            val requests = server.commandRequests.toList()
            assertTrue(requests.size >= 2)
            assertEquals(1, requests.map { it.commandId }.distinct().size)
            assertEquals(1, requests.map { it.body }.distinct().size)
            assertEquals("gain.set", requests.first().type)
            assertEquals(1, server.executeCount.get())
            assertNull(controller.state.value.feedback)
        } finally {
            controller.close()
            server.close()
        }
    }

    @Test
    fun retryable503ReusesSamePayloadUntilAccepted() = runBlocking {
        val server = FakeRemoteTransportServer(CommandMode.HTTP_503_TWICE_THEN_OK)
        val controller = connectedController(server)
        try {
            controller.sendCommand(RemoteCommands.setGain(190.0))
            withTimeout(10_000) {
                controller.state.first {
                    it.busyCommand == null && server.commandRequests.size >= 3
                }
            }
            delay(250)
            val requests = server.commandRequests.toList()
            assertEquals(3, requests.size)
            assertEquals(1, requests.map { it.commandId }.distinct().size)
            assertEquals(1, requests.map { it.body }.distinct().size)
            assertEquals(1, server.executeCount.get())
            assertNull(controller.state.value.feedback)
        } finally {
            controller.close()
            server.close()
        }
    }

    @Test
    fun deterministicHttpAndBusinessRejectionsAreNotRetried() = runBlocking {
        for (mode in listOf(CommandMode.REJECT_409, CommandMode.REJECT_BUSINESS)) {
            val server = FakeRemoteTransportServer(mode)
            val controller = connectedController(server)
            try {
                controller.sendCommand(RemoteCommands.setGain(200.0))
                withTimeout(10_000) {
                    controller.state.first { it.feedback?.ok == false }
                }
                delay(450)
                assertEquals("mode=$mode", 1, server.commandRequests.size)
                assertEquals("mode=$mode", 0, server.executeCount.get())
                assertFalse("mode=$mode", controller.state.value.feedback?.ok ?: true)
            } finally {
                controller.close()
                server.close()
            }
        }
    }

    @Test
    fun releasingControlStopsRetryAndPreventsStaleFeedback() = runBlocking {
        val server = FakeRemoteTransportServer(CommandMode.HOLD_FIRST_THEN_503)
        val controller = connectedController(server)
        try {
            controller.sendCommand(RemoteCommands.setGain(210.0))
            assertTrue(server.firstCommandArrived.await(5, TimeUnit.SECONDS))
            controller.releaseControl()
            withTimeout(5_000) { controller.state.first { !it.isController } }
            server.releaseFirstCommand.countDown()
            delay(700)
            assertEquals(1, server.commandRequests.size)
            assertFalse(controller.state.value.isController)
            assertNull(controller.state.value.feedback)
        } finally {
            controller.close()
            server.close()
        }
    }
}
