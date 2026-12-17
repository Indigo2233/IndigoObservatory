package com.indigo.mobileobservatory.remote

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteClientProtocolTest {
    @Test
    fun androidClientLinkUsesSessionEndpointAndReplacesClientKind() {
        val parsed = RemoteClientHttpSession.parseControlLink(
            "http://192.168.1.20:37821/session?token=secret-token&client=web"
        )
        assertEquals("192.168.1.20:37821", parsed.authority)
        assertEquals("/session", parsed.path)
        assertTrue(parsed.query.contains("token=secret-token"))
        assertTrue(parsed.query.contains("client=android"))
        assertFalse(parsed.query.contains("client=web"))
    }

    @Test
    fun cleartextHttpIsLimitedToPrivateNetworkHosts() {
        RemoteClientHttpSession.parseControlLink(
            "http://10.21.26.71:37821/session?token=secret-token"
        )
        RemoteClientHttpSession.parseControlLink(
            "http://127.0.0.1:37821/session?token=secret-token"
        )
        assertTrue(
            runCatching {
                RemoteClientHttpSession.parseControlLink(
                    "http://8.8.8.8/session?token=secret-token"
                )
            }.isFailure
        )
        assertTrue(
            runCatching {
                RemoteClientHttpSession.parseControlLink(
                    "https://8.8.8.8/session?token=secret-token"
                )
            }.isSuccess
        )
    }

    @Test
    fun nativeClientCompletesSessionHandshakeAndReceivesState() = runBlocking {
        var observedKind: RemoteClientKind? = null
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String {
                observedKind = context.clientKind
                return JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("capabilities", org.json.JSONArray()
                            .put("frame.main")
                            .put("camera.exposure")))
                    .put("control", JSONObject()
                        .put("held", true)
                        .put("isController", context.control.isController))
                    .put("host", JSONObject()
                        .put("phase", "running")
                        .put("clients", clients))
                    .put("camera", JSONObject()
                        .put("name", "Test Camera")
                        .put("state", "connected"))
                    .put("sequence", JSONObject()
                        .put("title", "M42")
                        .put("phase", "idle")
                        .put("framesDone", 3)
                        .put("plannedFrames", 10))
                    .put("statusMessage", "ready")
                    .toString()
            }

            override fun frame(kind: String): EncodedRemoteFrame? = null

            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.accepted("accepted", command.commandId)

            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>host</title>"
        )
        server.start(1_000, true)
        try {
            val client = RemoteClientController()
            try {
                client.connect(
                    "http://127.0.0.1:${server.listeningPort}/session?token=control-token"
                )
                val state = withTimeout(5_000) {
                    client.state.first { it.phase == RemoteClientPhase.CONNECTED }
                }
                assertEquals(RemoteClientKind.ANDROID, observedKind)
                assertEquals(2, state.protocolVersion)
                assertEquals("Test Camera", state.cameraName)
                assertEquals("M42", state.sequenceTitle)
                assertEquals(3, state.sequenceDone)
                assertEquals(10, state.sequencePlanned)
                assertTrue(state.isController)
                assertEquals(
                    setOf("frame.main", "camera.exposure"),
                    state.capabilities
                )
            } finally {
                client.close()
            }
        } finally {
            server.stop()
        }
    }
}
