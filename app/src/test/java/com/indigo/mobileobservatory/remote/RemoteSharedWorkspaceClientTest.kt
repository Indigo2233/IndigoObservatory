package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.remote.shared.RemoteCommands
import com.indigo.mobileobservatory.remote.shared.RemoteConnectionPhase
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceRole
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSharedWorkspaceClientTest {
    @Test
    fun sharedComposeClientClaimsReleasesAndEnforcesOneController() = runBlocking {
        // Host commands are appended on HTTP worker threads while the test
        // polls and snapshots them from the runBlocking thread.
        val commands = CopyOnWriteArrayList<RemoteCommandEnvelope>()
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2)
                        .put("capabilities", org.json.JSONArray().put("camera.gain")))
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
                        .put("gainLabel", "Gain")
                        .put("exposureUiMinUs", 1.0)
                        .put("exposureUiMaxUs", 1_000_000_000.0))
                    .put("frames", JSONObject()
                        .put("main", 0)
                        .put("stack", 0)
                        .put("guide", 0)
                        .put("preferred", "main"))
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? = null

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
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html>legacy</html>"
        )
        server.start(1_000, true)
        val port = server.listeningPort
        val link = "http://127.0.0.1:$port/session?token=control-token"
        val first = RemoteWorkspaceController(pollIntervalMs = 80)
        val second = RemoteWorkspaceController(pollIntervalMs = 80)
        try {
            first.start(link)
            val passiveFirst = withTimeout(10_000) {
                first.state.first { it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null }
            }
            assertEquals(RemoteWorkspaceRole.CONTROL, passiveFirst.role)
            // Opening a control link only grants claim eligibility.
            assertFalse(passiveFirst.isController)
            assertFalse(passiveFirst.canControl)
            assertTrue(passiveFirst.canClaimControl)
            assertEquals("http://127.0.0.1:$port", passiveFirst.baseUrl)
            assertEquals("ZWO ASI585MC", passiveFirst.snapshot?.camera?.name)
            assertEquals(120.0, passiveFirst.snapshot?.camera?.gain ?: 0.0, 0.0)

            first.claimControl()
            val activeFirst = withTimeout(10_000) {
                first.state.first {
                    it.isController && it.snapshot?.control?.isController == true
                }
            }
            assertTrue(activeFirst.canControl)
            assertTrue(activeFirst.controlHeld)
            assertNull(activeFirst.feedback)

            second.start(link)
            val passiveSecond = withTimeout(10_000) {
                second.state.first { it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null }
            }
            assertEquals(RemoteWorkspaceRole.CONTROL, passiveSecond.role)
            assertFalse(passiveSecond.isController)
            assertFalse(passiveSecond.canControl)
            assertTrue(passiveSecond.snapshot?.control?.held == true)

            second.claimControl()
            val rejectedSecond = withTimeout(10_000) {
                second.state.first {
                    !it.controlBusy && it.feedback != null && it.feedback?.ok == false
                }
            }
            assertFalse(rejectedSecond.isController)
            assertFalse(rejectedSecond.canControl)
            assertTrue(rejectedSecond.snapshot?.control?.held == true)
            assertTrue(first.state.value.isController)
            assertTrue(first.state.value.canControl)

            first.sendCommand(RemoteCommands.setGain(180.0))
            withTimeout(5_000) {
                while (commands.isEmpty()) delay(20)
            }
            val firstCommands = commands.toList()
            assertEquals(1, firstCommands.size)
            val firstCommand = firstCommands.single()
            assertEquals(RemoteCommand.SetGain(180.0f), firstCommand.command)
            assertTrue(firstCommand.commandId.startsWith("android-"))
            val settledState = withTimeout(5_000) {
                first.state.first { it.busyCommand == null && commands.size == 1 }
            }
            assertNull(settledState.feedback)

            second.sendCommand(RemoteCommands.setGain(200.0))
            delay(150)
            assertEquals(1, commands.size)
            assertNotNull(second.state.value.feedback)
            assertFalse(second.state.value.feedback?.ok ?: true)

            // Reconnecting while the session is alive must keep the active
            // credential instead of starting a conflicting new claim.
            val updatedBefore = first.state.value.lastUpdatedAtMs ?: 0L
            first.reconnect()
            val afterReconnect = withTimeout(5_000) {
                first.state.first {
                    it.phase == RemoteConnectionPhase.CONNECTED &&
                        (it.lastUpdatedAtMs ?: 0L) > updatedBefore
                }
            }
            assertTrue(afterReconnect.isController)
            assertTrue(afterReconnect.canControl)

            // Hiding the page/app must stop manual renewal and send STOP.
            first.startManualMove("WEST")
            withTimeout(5_000) {
                while (commands.none { it.command is RemoteCommand.StartManualMove }) delay(20)
            }
            first.setForeground(false)
            withTimeout(5_000) {
                while (commands.none { it.command is RemoteCommand.StopManualMove }) delay(20)
            }
            assertEquals(null, first.state.value.manualDirection)
            first.setForeground(true)
            withTimeout(5_000) {
                first.state.first { it.phase == RemoteConnectionPhase.CONNECTED && it.isController }
            }

            first.startSolarManualMove("WEST")
            withTimeout(5_000) {
                while (commands.none { it.command is RemoteCommand.SolarHoldManualMove }) delay(20)
            }
            val hold = commands.last { it.command is RemoteCommand.SolarHoldManualMove }.command
            assertTrue(hold is RemoteCommand.SolarHoldManualMove)
            assertEquals("WEST", (hold as RemoteCommand.SolarHoldManualMove).direction)
            assertFalse(hold.manual)
            assertEquals("WEST", first.state.value.solarManualDirection)
            first.stopSolarManualMove()
            withTimeout(5_000) {
                while (commands.none { it.command is RemoteCommand.SolarReleaseManualMove }) delay(20)
            }
            val release = commands.last { it.command is RemoteCommand.SolarReleaseManualMove }.command
            assertTrue(release is RemoteCommand.SolarReleaseManualMove)
            assertEquals((hold as RemoteCommand.SolarHoldManualMove).token, (release as RemoteCommand.SolarReleaseManualMove).token)

            // An explicit release frees the seat; the waiting session must claim again.
            first.releaseControl()
            val releasedFirst = first.state.value
            assertFalse(releasedFirst.isController)
            assertFalse(releasedFirst.canControl)
            withTimeout(10_000) {
                second.state.first { it.snapshot?.control?.held == false }
            }
            second.claimControl()
            val promotedSecond = withTimeout(10_000) {
                second.state.first { it.isController && it.snapshot?.control?.isController == true }
            }
            assertTrue(promotedSecond.canControl)
            second.sendCommand(RemoteCommands.setGain(220.0))
            withTimeout(5_000) {
                while (commands.none { it.command == RemoteCommand.SetGain(220.0f) }) delay(20)
            }
            assertEquals(2, commands.count { it.command is RemoteCommand.SetGain })

            // After revoking its seat, the released client cannot issue commands.
            first.sendCommand(RemoteCommands.setGain(230.0))
            delay(150)
            val revokedFeedback = first.state.value.feedback
            assertNotNull(revokedFeedback)
            assertFalse(revokedFeedback?.ok ?: true)
            assertEquals(2, commands.count { it.command is RemoteCommand.SetGain })
        } finally {
            first.close()
            second.close()
            server.stop()
        }
    }

    @Test
    fun closingSharedControllerReleasesHostSeatBeforeCancellingScope() = runBlocking {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2))
                    .put("control", JSONObject()
                        .put("held", context.control.held)
                        .put("isController", context.control.isController))
                    .put("host", JSONObject().put("phase", "RUNNING").put("clients", clients))
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(
                context: RemoteRequestContext,
                command: RemoteCommandEnvelope
            ): String = RemoteCommandCodec.accepted("accepted", command.commandId)
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html>legacy</html>"
        )
        server.start(1_000, true)
        val link = "http://127.0.0.1:${server.listeningPort}/session?token=control-token"
        val first = RemoteWorkspaceController(pollIntervalMs = 80)
        val second = RemoteWorkspaceController(pollIntervalMs = 80)
        try {
            first.start(link)
            withTimeout(10_000) {
                first.state.first { it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null }
            }
            first.claimControl()
            withTimeout(10_000) { first.state.first { it.isController } }

            second.start(link)
            withTimeout(10_000) {
                second.state.first { it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null }
            }
            first.close()

            var claimed = false
            val deadline = System.currentTimeMillis() + 5_000L
            while (!claimed && System.currentTimeMillis() < deadline) {
                second.claimControl()
                delay(120)
                claimed = second.state.value.isController
            }
            assertTrue("closing the controller must release the Host control seat", claimed)
        } finally {
            first.close()
            second.close()
            server.stop()
        }
    }

    @Test
    fun staleFileListResponseCannotOverwriteNewerScope() = runBlocking {
        val capturesEntered = CountDownLatch(1)
        val allowCaptures = CountDownLatch(1)
        val host = object : RemoteHostPort, RemoteFilePort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2))
                    .put("control", JSONObject()
                        .put("held", context.control.held)
                        .put("isController", context.control.isController))
                    .put("host", JSONObject().put("phase", "RUNNING").put("clients", clients))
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
            ): String {
                if (scope == "captures") {
                    capturesEntered.countDown()
                    allowCaptures.await(5, TimeUnit.SECONDS)
                    return """{"ok":true,"total":1,"offset":0,"limit":100,"files":[{"id":"f-captures","name":"old.jpg","relativePath":"old.jpg","scope":"captures","kind":"JPG","size":1,"modifiedMs":1}]}"""
                }
                return """{"ok":true,"total":1,"offset":0,"limit":100,"files":[{"id":"f-recordings","name":"new.mp4","relativePath":"new.mp4","scope":"recordings","kind":"MP4","size":2,"modifiedMs":2}]}"""
            }

            override fun openRemoteFile(context: RemoteRequestContext, id: String): RemoteFileDownload? = null
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html>legacy</html>"
        )
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 80)
        try {
            controller.start("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
            withTimeout(10_000) {
                controller.state.first { it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null }
            }
            controller.claimControl()
            withTimeout(10_000) { controller.state.first { it.isController } }

            controller.loadFiles("captures")
            withTimeout(5_000) {
                while (capturesEntered.count > 0) delay(20)
            }
            controller.loadFiles("recordings")
            withTimeout(5_000) {
                controller.state.first {
                    it.files.loaded && it.files.scope == "recordings" && it.files.files.isNotEmpty()
                }
            }
            allowCaptures.countDown()
            delay(250)
            val files = controller.state.value.files
            assertEquals("recordings", files.scope)
            assertEquals(listOf("new.mp4"), files.files.map { it.name })
        } finally {
            allowCaptures.countDown()
            controller.close()
            server.stop()
        }
    }
}
