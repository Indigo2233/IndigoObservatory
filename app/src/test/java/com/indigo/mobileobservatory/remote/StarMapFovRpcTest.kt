package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.astro.StarMapFovRequest
import com.indigo.mobileobservatory.astro.SensorAngleRequest
import com.indigo.mobileobservatory.astro.StarMapHostFovClient
import com.indigo.mobileobservatory.remote.shared.RemoteConnectionPhase
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import com.indigo.mobileobservatory.remote.shared.computeStarMapFov
import com.indigo.mobileobservatory.remote.shared.computeSensorAngle
import com.indigo.mobileobservatory.remote.shared.remoteObservatoryActions
import com.indigo.mobileobservatory.ui.model.NoopNavigationActions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StarMapFovRpcTest {
    @Test
    fun hostFovRpcComputesValidRequestsAndRejectsInvalidParameters() {
        val server = startServer()
        try {
            val base = "http://127.0.0.1:${server.first.listeningPort}"
            val cookie = session(base, "control")
            val credential = claim(base, cookie)
            val sensor = """{"mode":"SENSOR","focalLengthMm":500.0,"sensor":{"pixelSizeUm":3.75,"widthPx":1920,"heightPx":1080}}"""
            val sensorResponse = request(
                "$base${HostStarMapFovEndpoint.PATH}",
                method = "POST",
                cookie = cookie,
                headers = mapOf(
                    "X-Indigo-Control" to credential,
                    "X-Indigo-Instance" to "android-test"
                ),
                body = sensor
            )
            assertEquals(200, sensorResponse.first)
            val sensorJson = JSONObject(sensorResponse.second)
            assertTrue(sensorJson.getBoolean("ok"))
            val value = sensorJson.getJSONObject("value")
            assertEquals("SENSOR", value.getString("mode"))
            assertEquals(0.825, value.getDouble("rectWidthDeg"), 0.002)
            assertEquals(0.464, value.getDouble("rectHeightDeg"), 0.002)

            val eyepiece = """{"mode":"EYEPIECE","focalLengthMm":500.0,"eyepiece":{"focalLengthMm":25.0,"apparentFovDeg":50.0}}"""
            val eyepieceResponse = request(
                "$base${HostStarMapFovEndpoint.PATH}",
                method = "POST",
                cookie = cookie,
                headers = mapOf(
                    "X-Indigo-Control" to credential,
                    "X-Indigo-Instance" to "android-test"
                ),
                body = eyepiece
            )
            assertEquals(200, eyepieceResponse.first)
            val eyepieceValue = JSONObject(eyepieceResponse.second).getJSONObject("value")
            assertEquals(2.5, eyepieceValue.getDouble("circleDeg"), 1e-9)
            assertEquals(20.0, eyepieceValue.getDouble("magnification"), 1e-9)

            val invalid = request(
                "$base${HostStarMapFovEndpoint.PATH}",
                method = "POST",
                cookie = cookie,
                headers = mapOf(
                    "X-Indigo-Control" to credential,
                    "X-Indigo-Instance" to "android-test"
                ),
                body = """{"mode":"SENSOR","focalLengthMm":500.0,"sensor":{"pixelSizeUm":0,"widthPx":1920,"heightPx":1080}}"""
            )
            assertEquals(400, invalid.first)
            assertFalse(JSONObject(invalid.second).getBoolean("ok"))
        } finally {
            val owner = server.first
            server.second.set(Long.MAX_VALUE)
            owner.stop()
        }
    }

    @Test
    fun hostFovRpcComputesSensorAngleThroughRustAndRejectsInvalidRequests() {
        val (server, clock) = startServer()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val cookie = session(base, "control")
            val credential = claim(base, cookie)
            val sensorAngle = """
                {"operation":"sensorAngle","action":"evaluate","mode":"SENSOR_ANGLE",
                "skyPositionAngleDeg":87.0,"offsetDeg":75.0,"reversed":false,
                "mechanicalAngleDeg":12.0,"solvedSkyPositionAngleDeg":87.0}
            """.trimIndent()
            val response = request(
                "$base${HostStarMapFovEndpoint.PATH}",
                method = "POST",
                cookie = cookie,
                headers = mapOf("X-Indigo-Control" to credential),
                body = sensorAngle
            )
            assertEquals(200, response.first)
            val body = JSONObject(response.second)
            assertTrue(body.getBoolean("ok"))
            val value = body.getJSONObject("value")
            assertEquals("sensorAngle", value.getString("operation"))
            assertEquals("evaluate", value.getString("action"))
            assertEquals(12.0, value.getDouble("targetMechanicalAngleDeg"), 1e-9)
            assertEquals(87.0, value.getDouble("skyPositionAngleDeg"), 1e-9)
            assertEquals(0.0, value.getDouble("angularErrorDeg"), 1e-9)
            assertEquals(75.0, value.getDouble("calibratedOffsetDeg"), 1e-9)

            val invalid = request(
                "$base${HostStarMapFovEndpoint.PATH}",
                method = "POST",
                cookie = cookie,
                headers = mapOf("X-Indigo-Control" to credential),
                body = """
                    {"operation":"sensorAngle","action":"evaluate",
                    "skyPositionAngleDeg":90.0,"offsetDeg":0.0,"reversed":"false"}
                """.trimIndent()
            )
            assertEquals(400, invalid.first)
            assertFalse(JSONObject(invalid.second).getBoolean("ok"))

            val unsupported = request(
                "$base${HostStarMapFovEndpoint.PATH}",
                method = "POST",
                cookie = cookie,
                headers = mapOf("X-Indigo-Control" to credential),
                body = """
                    {"operation":"unknown","mode":"SENSOR","focalLengthMm":500.0,
                    "sensor":{"pixelSizeUm":3.75,"widthPx":1920,"heightPx":1080}}
                """.trimIndent()
            )
            assertEquals(400, unsupported.first)
        } finally {
            clock.set(Long.MAX_VALUE)
            server.stop()
        }
    }

    @Test
    fun hostFovRpcSensorAngleRequiresControlSessionAndRejectsRevokedControl() {
        val (server, clock) = startServer()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val body = """
                {"operation":"sensorAngle","action":"angularError",
                "firstDeg":359.0,"secondDeg":1.0}
            """.trimIndent()
            assertEquals(401, request("$base${HostStarMapFovEndpoint.PATH}", "POST", body = body).first)

            val viewer = session(base, "view")
            assertEquals(403, request(
                "$base${HostStarMapFovEndpoint.PATH}", "POST", viewer, body = body
            ).first)

            val control = session(base, "control")
            assertEquals(409, request(
                "$base${HostStarMapFovEndpoint.PATH}", "POST", control, body = body
            ).first)

            val credential = claim(base, control)
            val wrong = request(
                "$base${HostStarMapFovEndpoint.PATH}",
                "POST",
                control,
                body = body,
                headers = mapOf("X-Indigo-Control" to "${credential}x")
            )
            assertEquals(409, wrong.first)

            val accepted = request(
                "$base${HostStarMapFovEndpoint.PATH}",
                "POST",
                control,
                body = body,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, accepted.first)
            val value = JSONObject(accepted.second).getJSONObject("value")
            assertEquals(2.0, value.getDouble("angularErrorDeg"), 1e-9)

            clock.addAndGet(2_000L)
            assertEquals(409, request(
                "$base${HostStarMapFovEndpoint.PATH}",
                "POST",
                control,
                body = body,
                headers = mapOf("X-Indigo-Control" to credential)
            ).first)
        } finally {
            clock.set(Long.MAX_VALUE)
            server.stop()
        }
    }

    @Test
    fun hostFovRpcRequiresControlSessionAndRejectsDisconnectedOrExpiredControl() {
        val (server, clock) = startServer()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val body = """{"mode":"SENSOR","focalLengthMm":500.0,"sensor":{"pixelSizeUm":3.75,"widthPx":1920,"heightPx":1080}}"""
            assertEquals(401, request("$base${HostStarMapFovEndpoint.PATH}", "POST", body = body).first)

            val viewer = session(base, "view")
            assertEquals(403, request("$base${HostStarMapFovEndpoint.PATH}", "POST", viewer, body = body).first)

            val control = session(base, "control")
            val noControl = request("$base${HostStarMapFovEndpoint.PATH}", "POST", control, body = body)
            assertEquals(409, noControl.first)

            val credential = claim(base, control)
            val wrongCredential = request(
                "$base${HostStarMapFovEndpoint.PATH}",
                "POST",
                control,
                body = body,
                headers = mapOf("X-Indigo-Control" to "${credential}x")
            )
            assertEquals(409, wrongCredential.first)

            assertEquals(200, request(
                "$base${HostStarMapFovEndpoint.PATH}",
                "POST",
                control,
                body = body,
                headers = mapOf("X-Indigo-Control" to credential)
            ).first)

            clock.addAndGet(2_000L)
            assertEquals(409, request(
                "$base${HostStarMapFovEndpoint.PATH}",
                "POST",
                control,
                body = body,
                headers = mapOf("X-Indigo-Control" to credential)
            ).first)

            val nextCredential = claim(base, control)
            val released = request(
                "$base/api/v1/control",
                method = "POST",
                cookie = control,
                headers = mapOf(
                    "X-Indigo-Control" to nextCredential,
                    "X-Indigo-Instance" to "android-test"
                ),
                body = """{"action":"release"}"""
            )
            assertEquals(200, released.first)
            assertEquals(409, request(
                "$base${HostStarMapFovEndpoint.PATH}",
                "POST",
                control,
                body = body,
                headers = mapOf("X-Indigo-Control" to nextCredential)
            ).first)
        } finally {
            clock.set(Long.MAX_VALUE)
            server.stop()
        }
    }

    @Test
    fun disconnectedRemoteControllerCannotComputeFov() = runBlocking {
        val controller = RemoteWorkspaceController()
        try {
            val request = StarMapFovRequest.Sensor(500.0, 3.75, 1920, 1080)
            assertNull(controller.computeStarMapFov(request))
            controller.disconnect()
            assertNull(controller.computeStarMapFov(request))
        } finally {
            controller.close()
        }
    }

    @Test
    fun remoteObservatoryActionsExposeHostFovClient() {
        val controller = RemoteWorkspaceController()
        try {
            val actions = remoteObservatoryActions(controller, NoopNavigationActions)
            assertTrue(actions.mount is StarMapHostFovClient)
        } finally {
            controller.close()
        }
    }

    @Test
    fun remoteControllerComputesThroughHostRpcAndClearsAfterDisconnect() = runBlocking {
        val (server, clock) = startServer()
        val controller = RemoteWorkspaceController(pollIntervalMs = 60)
        try {
            val link = "http://127.0.0.1:${server.listeningPort}/session?token=control"
            controller.start(link)
            withTimeout(10_000) {
                controller.state.first {
                    it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null
                }
            }
            controller.claimControl()
            withTimeout(10_000) {
                controller.state.first { it.isController && it.canControl }
            }
            val computed = controller.computeStarMapFov(
                StarMapFovRequest.Sensor(500.0, 3.75, 1920, 1080)
            )
            assertNotNull(computed)
            assertEquals(0.825, computed?.rectWidthDeg ?: 0.0, 0.002)
            assertEquals(0.464, computed?.rectHeightDeg ?: 0.0, 0.002)

            controller.disconnect()
            assertNull(controller.computeStarMapFov(
                StarMapFovRequest.Sensor(500.0, 3.75, 1920, 1080)
            ))
        } finally {
            controller.close()
            clock.set(Long.MAX_VALUE)
            server.stop()
        }
    }

    @Test
    fun remoteControllerComputesSensorAngleThroughHostAndClearsAfterDisconnect() = runBlocking {
        val (server, clock) = startServer()
        val controller = RemoteWorkspaceController(pollIntervalMs = 60)
        try {
            val link = "http://127.0.0.1:${server.listeningPort}/session?token=control"
            controller.start(link)
            withTimeout(10_000) {
                controller.state.first {
                    it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null
                }
            }
            controller.claimControl()
            withTimeout(10_000) {
                controller.state.first { it.isController && it.canControl }
            }
            val request = SensorAngleRequest.Evaluate(
                skyPositionAngleDeg = 7.0,
                offsetDeg = 19.0,
                reversed = true,
                mechanicalAngleDeg = 12.0,
                solvedSkyPositionAngleDeg = 7.0
            )
            val computed = controller.computeSensorAngle(request)
            assertNotNull(computed)
            assertEquals(12.0, computed?.targetMechanicalAngleDeg ?: 0.0, 1e-9)
            assertEquals(7.0, computed?.skyPositionAngleDeg ?: 0.0, 1e-9)
            assertEquals(0.0, computed?.angularErrorDeg ?: 0.0, 1e-9)
            assertEquals(19.0, computed?.calibratedOffsetDeg ?: 0.0, 1e-9)

            controller.disconnect()
            assertNull(controller.computeSensorAngle(request))
        } finally {
            controller.close()
            clock.set(Long.MAX_VALUE)
            server.stop()
        }
    }

    private fun startServer(): Pair<RemoteHttpServer, java.util.concurrent.atomic.AtomicLong> {
        val monotonicMs = java.util.concurrent.atomic.AtomicLong(0L)
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2)
                        .put("capabilities", org.json.JSONArray()))
                    .put("control", JSONObject()
                        .put("held", context.control.held)
                        .put("isController", context.control.isController)
                        .put("epoch", context.control.epoch))
                    .put("host", JSONObject()
                        .put("phase", "RUNNING")
                        .put("clients", clients))
                    .put("camera", JSONObject().put("state", "Disconnected"))
                    .put("mount", JSONObject().put("state", "Disconnected"))
                    .put("frames", JSONObject()
                        .put("main", 0)
                        .put("stack", 0)
                        .put("guide", 0))
                    .toString()
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope) = """{"ok":true}"""
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            port = 0,
            credentials = RemoteCredentials("control", "view"),
            host = host,
            pageHtml = "",
            controlAuthority = RemoteControlAuthority(
                leaseDurationMs = 1_000L,
                clock = { monotonicMs.get() }
            )
        )
        server.start(1_000, true)
        return server to monotonicMs
    }

    private fun session(base: String, token: String): String {
        val response = request("$base/session?token=$token&client=android", followRedirects = false)
        assertTrue(response.first in 300..399)
        return response.second
    }

    private fun claim(base: String, cookie: String): String {
        val claim = request(
            "$base/api/v1/control",
            method = "POST",
            cookie = cookie,
            headers = mapOf("X-Indigo-Instance" to "android-test"),
            body = """{"action":"claim"}"""
        )
        assertEquals(200, claim.first)
        return JSONObject(claim.second).getString("credential")
    }

    private fun request(
        url: String,
        method: String = "GET",
        cookie: String? = null,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true
    ): Pair<Int, String> {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = followRedirects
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
        val cookieHeader = connection.headerFields.entries
            .firstOrNull { it.key.equals("Set-Cookie", ignoreCase = true) }
            ?.value?.firstOrNull()
        val text = (if (code < 400) connection.inputStream else connection.errorStream)
            ?.use { it.readBytes() }
            ?.toString(Charsets.UTF_8)
            .orEmpty()
        connection.disconnect()
        return code to (cookieHeader ?: text)
    }
}
