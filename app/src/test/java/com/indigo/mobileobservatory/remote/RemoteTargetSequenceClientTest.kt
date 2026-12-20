package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.remote.shared.RemoteConnectionPhase
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import com.indigo.mobileobservatory.remote.shared.remoteObservatoryActions
import com.indigo.mobileobservatory.ui.model.NoopNavigationActions
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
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

class RemoteTargetSequenceClientTest {
    private val orion = ObservatoryTargetUi("M42", "Orion Nebula", "Nebula", 5.588, -5.391)

    private class TargetSequenceHost(
        var mode: String = "simple",
        var documentJson: String? = null
    ) : RemoteHostPort {
        val commands = java.util.concurrent.CopyOnWriteArrayList<RemoteCommand>()
        val revision = 7

        override fun statusJson(context: RemoteRequestContext, clients: Int): String {
            val row = JSONObject()
                .put("exposureSeconds", 5.0)
                .put("gain", 100)
                .put("offset", 0)
                .put("count", 3)
            val sequence = JSONObject()
                .put("phase", "idle")
                .put("mode", mode)
                .put("locked", false)
                .put("revision", revision)
                .put("title", "Old target")
                .put("raHours", 1.0)
                .put("decDegrees", 2.0)
                .put("positionAngleDeg", 0.0)
                .put("rows", JSONArray().put(row))
                .put("targets", JSONArray())
            return JSONObject()
                .put("ok", true)
                .put("role", context.role.name.lowercase())
                .put(
                    "protocol",
                    JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2)
                        .put("capabilities", JSONArray().put("sequence.configure"))
                )
                .put("client", JSONObject().put("id", context.sessionId).put("kind", context.clientKind.name.lowercase()))
                .put(
                    "control",
                    JSONObject()
                        .put("held", context.control.held)
                        .put("isController", context.control.isController)
                )
                .put("host", JSONObject().put("phase", "RUNNING").put("clients", clients))
                .put("sequence", sequence)
                .toString()
        }

        override fun frame(kind: String): EncodedRemoteFrame? = null

        override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String {
            commands += command.command
            return when (command.command) {
                is RemoteCommand.ReadSequenceDocument -> RemoteCommandCodec.accepted(
                    "accepted",
                    command.commandId,
                    JSONObject().put("json", documentJson.orEmpty()).put("revision", revision)
                )
                else -> RemoteCommandCodec.accepted("accepted", command.commandId)
            }
        }

        override fun clientsChanged(clients: Int) = Unit
    }

    private suspend fun waitFor(timeoutMs: Long = 8_000, condition: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(20)
        }
    }

    /** claimControl requires a completed handshake; wait for the first state before claiming. */
    private suspend fun connect(controller: RemoteWorkspaceController, server: RemoteHttpServer) {
        controller.start("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
        withTimeout(10_000) {
            controller.state.first { it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null }
        }
    }

    private suspend fun connectAndClaim(controller: RemoteWorkspaceController, server: RemoteHttpServer) {
        connect(controller, server)
        controller.claimControl()
        withTimeout(10_000) {
            controller.state.first { it.canControl && it.snapshot?.control?.isController == true }
        }
    }

    @Test
    fun viewerCannotSelectClearOrEditTheSequence() = runBlocking {
        val host = TargetSequenceHost()
        val server = RemoteHttpServer(0, RemoteCredentials("control-token", "view-token"), host, "<html>legacy</html>")
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 60)
        try {
            connect(controller, server)
            val passive = controller.state.value
            assertFalse(passive.canControl)
            val actions = remoteObservatoryActions(controller, NoopNavigationActions)
            actions.mount.selectTarget(orion)
            actions.mount.clearTarget()
            actions.tasks.addToSequence(orion)
            delay(200)
            assertTrue(host.commands.isEmpty())
            assertNull(controller.state.value.feedback)
            actions.mount.setTargetQuery("orion")
            assertEquals("orion", controller.targetQuery.value)
            assertTrue(host.commands.isEmpty())
        } finally {
            controller.close()
            server.stop()
        }
    }

    @Test
    fun controllerSelectsAndClearsTheCaptureTargetName() = runBlocking {
        val host = TargetSequenceHost()
        val server = RemoteHttpServer(0, RemoteCredentials("control-token", "view-token"), host, "<html>legacy</html>")
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 60)
        try {
            connectAndClaim(controller, server)
            withTimeout(10_000) {
                controller.state.first { it.canControl && it.snapshot?.sequence?.revision == 7 }
            }
            val actions = remoteObservatoryActions(controller, NoopNavigationActions)
            actions.mount.selectTarget(orion)
            waitFor { host.commands.size == 1 }
            assertEquals(RemoteCommand.SetTargetName("Orion Nebula"), host.commands[0])
            actions.mount.clearTarget()
            waitFor { host.commands.size == 2 }
            assertEquals(RemoteCommand.SetTargetName(null), host.commands[1])
            actions.mount.setTargetQuery("m42")
            assertEquals("m42", controller.targetQuery.value)
            delay(150)
            assertEquals(2, host.commands.size)
        } finally {
            controller.close()
            server.stop()
        }
    }

    @Test
    fun simpleAddToSequenceConfiguresTheHostDraft() = runBlocking {
        val host = TargetSequenceHost(mode = "simple")
        val server = RemoteHttpServer(0, RemoteCredentials("control-token", "view-token"), host, "<html>legacy</html>")
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 60)
        try {
            connectAndClaim(controller, server)
            withTimeout(10_000) {
                controller.state.first { it.canControl && it.snapshot?.sequence?.draft != null }
            }
            val actions = remoteObservatoryActions(controller, NoopNavigationActions)
            actions.tasks.addToSequence(orion)
            waitFor { host.commands.isNotEmpty() }
            val configured = host.commands.single() as RemoteCommand.ConfigureSequence
            assertTrue(configured.fullDraft)
            assertEquals(7, configured.expectedRevision)
            assertEquals("Orion Nebula", configured.title)
            assertEquals(5.588, configured.raHours, 0.0)
            assertEquals(-5.391, configured.decDegrees, 0.0)
            assertEquals(0.0, configured.positionAngleDeg, 0.0)
            assertTrue(configured.targets.isEmpty())
            assertEquals(1, configured.rows.size)
            assertEquals(5.0, configured.rows.single().exposureSeconds, 0.0)
            assertEquals(100, configured.rows.single().gain)
            assertEquals(3, configured.rows.single().count)
        } finally {
            controller.close()
            server.stop()
        }
    }

    @Test
    fun advancedAddToSequenceReadsAndWritesTheHostDocument() = runBlocking {
        val document = javaClass.getResource("/sequence/nina-retained-nodes.json")!!.readText()
        val host = TargetSequenceHost(mode = "advanced", documentJson = document)
        val server = RemoteHttpServer(0, RemoteCredentials("control-token", "view-token"), host, "<html>legacy</html>")
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 60)
        try {
            connectAndClaim(controller, server)
            withTimeout(10_000) {
                controller.state.first {
                    it.canControl && it.snapshot?.sequence?.mode == "advanced" &&
                        it.snapshot?.sequence?.revision == 7
                }
            }
            val actions = remoteObservatoryActions(controller, NoopNavigationActions)
            actions.tasks.addToSequence(orion)
            waitFor { host.commands.size == 2 }
            assertEquals(RemoteCommand.ReadSequenceDocument(7), host.commands[0])
            val write = host.commands[1] as RemoteCommand.SetSequenceDocument
            assertEquals(7, write.expectedRevision)
            val root = JSONObject(write.json)
            assertTrue(root.getString("\$type").contains("SequenceRootContainer"))
            assertTrue(root.has("CompatibilityMarker"))
            val areas = root.getJSONObject("Items").getJSONArray("\$values")
            val targets = (0 until areas.length())
                .map { areas.getJSONObject(it) }
                .single { it.getString("\$type").contains("TargetAreaContainer") }
                .getJSONObject("Items")
                .getJSONArray("\$values")
            assertEquals(2, targets.length())
            val added = targets.getJSONObject(1)
            assertTrue(added.getString("\$type").contains("DeepSkyObjectContainer"))
            assertEquals("Orion Nebula", added.getJSONObject("Target").getString("TargetName"))
            val coordinates = added.getJSONObject("Target").getJSONObject("InputCoordinates")
            val raHours = coordinates.getDouble("RAHours") +
                coordinates.getDouble("RAMinutes") / 60.0 +
                coordinates.getDouble("RASeconds") / 3600.0
            assertEquals(
                5.588,
                raHours,
                0.001
            )
        } finally {
            controller.close()
            server.stop()
        }
    }
}
