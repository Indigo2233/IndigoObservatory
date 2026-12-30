package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.remote.shared.RemoteConnectionPhase
import com.indigo.mobileobservatory.remote.shared.RemoteUiState
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import com.indigo.mobileobservatory.remote.shared.remoteObservatoryActions
import com.indigo.mobileobservatory.ui.model.NoopNavigationActions
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteTargetSequenceClientTest {
    @Test fun unknownOrNullPolicyLocksOnlyTheSequenceAndPreservesMountStop() {
        for (policy in listOf(JSONObject.NULL, "v2/FUTURE/1/KEEP", JSONObject())) {
            val state = RemoteClientHttpSession.parseState(JSONObject()
                .put("role", "control")
                .put("control", JSONObject().put("held", true).put("isController", true).put("epoch", 1))
                .put("mount", JSONObject().put("state", "Connected").put("showsGlobalStop", true))
                .put("sequence", JSONObject().put("revision", 7).put("centerPolicy", policy))
                .toString())
            assertTrue(state.isController)
            assertEquals(true, state.mount.showsGlobalStop)
            assertNull(state.sequence.revision)
            assertTrue(state.sequence.locked)
            assertNull(state.sequence.centerPolicy)
            RemoteCommand.StopMount.requireSequenceSupport(emptySet(), false)
            assertTrue(runCatching {
                RemoteCommand.StartSequence(expectedRevision = 7).requireSequenceSupport(emptySet(), false)
            }.isFailure)
        }
        val legacy = RemoteClientHttpSession.parseState("""{"role":"control","sequence":{"revision":7}}""")
        assertEquals(7, legacy.sequence.revision)
        assertFalse(legacy.sequence.locked)
    }

    private val orion = ObservatoryTargetUi("M42", "Orion Nebula", "Nebula", 5.588, -5.391)

    private class ReadGate {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
    }

    /**
     * Holds the first command response after the upstream Host has executed it.
     * This keeps the client command in flight while keeping subsequent commands
     * independent of the upstream command ledger monitor.
     */
    private class HeldFirstCommandResponseProxy(
        private val upstreamPort: Int
    ) : NanoHTTPD(0) {
        private val commandRequests = AtomicInteger(0)
        val firstCommandExecuted = CountDownLatch(1)
        val releaseFirstCommand = CountDownLatch(1)

        override fun serve(session: IHTTPSession): Response {
            val method = session.method?.name ?: "GET"
            val query = session.queryParameterString
            val target = "http://127.0.0.1:$upstreamPort${session.uri}" +
                if (query.isNullOrEmpty()) "" else "?$query"
            val connection = URL(target).openConnection() as HttpURLConnection
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            copyRequestHeaders(session, connection)
            if (method == "POST") {
                connection.doOutput = true
                connection.outputStream.use { it.write(readRequestBody(session)) }
            }
            val statusCode = connection.responseCode
            val responseBody = (if (statusCode >= 400) connection.errorStream else connection.inputStream)
                ?.use { it.readBytes() }
                ?: ByteArray(0)
            val hold = method == "POST" && session.uri == "/api/v1/command" &&
                commandRequests.getAndIncrement() == 0
            if (hold) {
                firstCommandExecuted.countDown()
                if (!releaseFirstCommand.await(3, TimeUnit.SECONDS)) {
                    throw IllegalStateException("first command response release timed out")
                }
            }
            val response = newFixedLengthResponse(
                responseStatus(statusCode),
                connection.contentType ?: "application/json; charset=utf-8",
                ByteArrayInputStream(responseBody),
                responseBody.size.toLong()
            )
            connection.headerFields.forEach { (name, values) ->
                if (name != null && name.isNotBlank() && name.lowercase() !in SKIP_RESPONSE_HEADERS) {
                    values.forEach { response.addHeader(name, it) }
                }
            }
            return response
        }

        private fun readRequestBody(session: IHTTPSession): ByteArray {
            val length = header(session, "content-length")?.trim()?.toIntOrNull() ?: 0
            if (length <= 0) return ByteArray(0)
            val bytes = ByteArray(length)
            var offset = 0
            val input = session.inputStream
            while (offset < length) {
                val count = input.read(bytes, offset, length - offset)
                if (count < 0) break
                offset += count
            }
            return if (offset == bytes.size) bytes else bytes.copyOf(offset)
        }

        private fun copyRequestHeaders(session: IHTTPSession, connection: HttpURLConnection) {
            session.headers.forEach { (name, value) ->
                if (name.lowercase() !in SKIP_REQUEST_HEADERS) {
                    connection.setRequestProperty(name, value)
                }
            }
            if (header(session, "origin") != null) {
                connection.setRequestProperty("Origin", "http://127.0.0.1:$upstreamPort")
            }
        }

        private fun header(session: IHTTPSession, name: String): String? =
            session.headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        private fun responseStatus(code: Int): Response.IStatus =
            Response.Status.lookup(code) ?: Response.Status.INTERNAL_ERROR

        private companion object {
            val SKIP_REQUEST_HEADERS = setOf(
                "host",
                "content-length",
                "transfer-encoding",
                "connection",
                "accept-encoding",
                "origin",
                "referer"
            )
            val SKIP_RESPONSE_HEADERS = setOf(
                "content-length",
                "content-type",
                "transfer-encoding",
                "connection",
                "keep-alive",
                "date"
            )
        }
    }

    private class TargetSequenceHost(
        mode: String = "simple",
        var documentJson: String? = null,
        phase: String = "idle",
        locked: Boolean = false,
        requiresSkip: Boolean = false,
        var templateJson: String = "{}",
        val readGate: ReadGate? = null,
        val altitudeGate: ReadGate? = null,
        val writeGate: ReadGate? = null
    ) : RemoteHostPort {
        @Volatile var mode: String = mode
        @Volatile var phase: String = phase
        @Volatile var locked: Boolean = locked
        @Volatile var requiresSkip: Boolean = requiresSkip
        val commands = java.util.concurrent.CopyOnWriteArrayList<RemoteCommand>()
        val revision = 7

        override fun statusJson(context: RemoteRequestContext, clients: Int): String {
            val row = JSONObject()
                .put("exposureSeconds", 5.0)
                .put("gain", 100)
                .put("offset", 0)
                .put("count", 3)
            val sequence = JSONObject()
                .put("phase", phase)
                .put("mode", mode)
                .put("locked", locked)
                .put("revision", revision)
                .put("requiresSkip", requiresSkip)
                .put("treeEditor", true)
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
                        .put("capabilities", JSONArray().put("sequence.simple"))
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
            val gate = when (val current = command.command) {
                is RemoteCommand.ReadSequenceAltitude -> altitudeGate
                is RemoteCommand.ReadSequenceDocument -> readGate
                is RemoteCommand.LoadSequenceTemplate ->
                    if (current.applyRevision == null) readGate else null
                is RemoteCommand.SetSequenceDocument -> writeGate
                else -> null
            }
            gate?.let {
                it.started.countDown()
                if (!it.release.await(8, TimeUnit.SECONDS)) {
                    throw IllegalStateException("sequence read release timed out")
                }
            }
            return when (command.command) {
                is RemoteCommand.ReadSequenceDocument -> RemoteCommandCodec.accepted(
                    "accepted",
                    command.commandId,
                    JSONObject().put("json", documentJson.orEmpty()).put("revision", revision)
                )
                is RemoteCommand.LoadSequenceTemplate -> RemoteCommandCodec.accepted(
                    "accepted",
                    command.commandId,
                    JSONObject().put("json", templateJson)
                )
                is RemoteCommand.ReadSequenceAltitude -> RemoteCommandCodec.accepted(
                    "accepted",
                    command.commandId,
                    JSONObject().put("altitude", JSONArray())
                )
                RemoteCommand.ReadSequencePointing -> RemoteCommandCodec.accepted(
                    "accepted",
                    command.commandId,
                    JSONObject().put("raHours", 5.588).put("decDegrees", -5.391)
                )
                is RemoteCommand.SetSequenceDocument -> RemoteCommandCodec.accepted(
                    "accepted",
                    command.commandId,
                    JSONObject().put("revision", revision + 1)
                )
                else -> RemoteCommandCodec.accepted("accepted", command.commandId)
            }
        }

        override fun clientsChanged(clients: Int) = Unit
    }

    private data class SnippetGateCase(
        val expectedFeedback: String,
        val mutate: (TargetSequenceHost) -> Unit,
        val stateChanged: (RemoteUiState) -> Boolean
    )

    private suspend fun waitFor(timeoutMs: Long = 8_000, condition: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(20)
        }
    }

    /** claimControl requires a completed handshake; wait for the first state before claiming. */
    private suspend fun connect(controller: RemoteWorkspaceController, server: RemoteHttpServer) {
        connect(controller, server.listeningPort)
    }

    private suspend fun connect(controller: RemoteWorkspaceController, port: Int) {
        controller.start("http://127.0.0.1:$port/session?token=control-token")
        withTimeout(10_000) {
            controller.state.first { it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null }
        }
    }

    private suspend fun connectAndClaim(controller: RemoteWorkspaceController, server: RemoteHttpServer) {
        connectAndClaim(controller, server.listeningPort)
    }

    private suspend fun connectAndClaim(controller: RemoteWorkspaceController, port: Int) {
        connect(controller, port)
        controller.claimControl()
        withTimeout(10_000) {
            controller.state.first { it.canControl && it.snapshot?.control?.isController == true }
        }
    }

    private fun RemoteUiState.sequenceDiagnostics(): String {
        val sequence = snapshot?.sequence
        val latestFeedback = feedback?.let { "${it.ok}:${it.message}" } ?: "none"
        return "phase=$phase, canControl=$canControl, busy=$busyCommand, feedback=$latestFeedback, " +
            "role=$role, isController=$isController, snapshotController=${snapshot?.control?.isController}, " +
            "capabilities=${snapshot?.capabilities}, mode=${sequence?.mode}, " +
            "revision=${sequence?.revision}, sequencePhase=${sequence?.phase}, " +
            "locked=${sequence?.locked}, requiresSkip=${sequence?.requiresSkip}"
    }

    private suspend fun advancedAddBlockedDuringRead(
        expectedFeedback: String,
        mutate: (TargetSequenceHost) -> Unit,
        stateChanged: (RemoteUiState) -> Boolean
    ) {
        val document = javaClass.getResource("/sequence/nina-retained-nodes.json")!!.readText()
        val gate = ReadGate()
        val host = TargetSequenceHost(mode = "advanced", documentJson = document, readGate = gate)
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html>legacy</html>"
        )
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
            assertTrue("ReadSequenceDocument was not issued", gate.started.await(5, TimeUnit.SECONDS))
            mutate(host)
            withTimeout(8_000) {
                controller.state.first { state ->
                    val snapshot = state.snapshot
                    state.canControl && snapshot != null &&
                        snapshot.sequence.revision == 7 && stateChanged(state)
                }
            }
            gate.release.countDown()
            val feedback = withTimeout(5_000) {
                controller.state.first { state ->
                    val current = state.feedback
                    current != null && !current.ok &&
                        current.message.contains(expectedFeedback)
                }.feedback
            }
            assertNotNull(feedback)
            val checked = requireNotNull(feedback)
            assertTrue(checked.message.isNotBlank())
            delay(150)
            assertEquals(1, host.commands.size)
            assertTrue(host.commands.single() is RemoteCommand.ReadSequenceDocument)
        } finally {
            gate.release.countDown()
            controller.close()
            server.stop()
        }
    }

    private suspend fun snippetReadBlockedWhenStateChanges(
        expectedFeedback: String,
        mutate: (TargetSequenceHost) -> Unit,
        stateChanged: (RemoteUiState) -> Boolean
    ) {
        val gate = ReadGate()
        val host = TargetSequenceHost(mode = "advanced", readGate = gate)
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html>legacy</html>"
        )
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
            var delivered = false
            actions.tasks.readSequenceSnippet("set", "Night") { delivered = true }
            assertTrue("LoadSequenceTemplate was not issued", gate.started.await(5, TimeUnit.SECONDS))
            mutate(host)
            withTimeout(8_000) {
                controller.state.first { state ->
                    val snapshot = state.snapshot
                    state.canControl && snapshot != null &&
                        snapshot.sequence.revision == 7 && stateChanged(state)
                }
            }
            gate.release.countDown()
            val feedback = withTimeout(5_000) {
                controller.state.first { state ->
                    val current = state.feedback
                    current != null && !current.ok &&
                        current.message.contains(expectedFeedback)
                }.feedback
            }
            assertNotNull(feedback)
            delay(150)
            assertFalse("stale snippet callback must not run", delivered)
            assertTrue(host.commands.single() is RemoteCommand.LoadSequenceTemplate)
        } finally {
            gate.release.countDown()
            controller.close()
            server.stop()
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

    @Test
    fun advancedAddStopsWhenRequiresSkipAppearsDuringRead(): Unit = runBlocking {
        advancedAddBlockedDuringRead(
            expectedFeedback = "跳过",
            mutate = { it.requiresSkip = true },
            stateChanged = { state -> state.snapshot?.sequence?.requiresSkip == true }
        )
    }

    @Test
    fun advancedAddStopsWhenInterruptedDuringRead(): Unit = runBlocking {
        advancedAddBlockedDuringRead(
            expectedFeedback = "中断",
            mutate = { it.phase = "interrupted" },
            stateChanged = { state ->
                state.snapshot?.sequence?.phase?.equals("interrupted", ignoreCase = true) == true
            }
        )
    }

    @Test
    fun advancedAddStopsWhenModeSwitchesDuringRead(): Unit = runBlocking {
        advancedAddBlockedDuringRead(
            expectedFeedback = "模式",
            mutate = { it.mode = "simple" },
            stateChanged = { state -> state.snapshot?.sequence?.mode == "simple" }
        )
    }

    @Test
    fun advancedSnippetCallbackRejectsRequiresSkipInterruptionAndModeChange(): Unit = runBlocking {
        val cases = listOf(
            SnippetGateCase(
                expectedFeedback = "跳过",
                mutate = { it.requiresSkip = true },
                stateChanged = { state -> state.snapshot?.sequence?.requiresSkip == true }
            ),
            SnippetGateCase(
                expectedFeedback = "中断",
                mutate = { it.phase = "interrupted" },
                stateChanged = { state ->
                    state.snapshot?.sequence?.phase?.equals("interrupted", ignoreCase = true) == true
                }
            ),
            SnippetGateCase(
                expectedFeedback = "模式",
                mutate = { it.mode = "simple" },
                stateChanged = { state -> state.snapshot?.sequence?.mode == "simple" }
            )
        )
        for (case in cases) {
            snippetReadBlockedWhenStateChanges(
                expectedFeedback = case.expectedFeedback,
                mutate = case.mutate,
                stateChanged = case.stateChanged
            )
        }
    }

    @Test
    fun documentReadCompletesWhileAltitudeReadIsBusy(): Unit = runBlocking {
        val document = javaClass.getResource("/sequence/nina-retained-nodes.json")!!.readText()
        val host = TargetSequenceHost(
            mode = "advanced",
            documentJson = document
        )
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html>legacy</html>"
        )
        server.start(1_000, true)
        val proxy = HeldFirstCommandResponseProxy(server.listeningPort)
        proxy.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 60)
        try {
            connectAndClaim(controller, proxy.listeningPort)
            withTimeout(10_000) {
                controller.state.first {
                    it.canControl && it.snapshot?.sequence?.mode == "advanced" &&
                        it.snapshot?.sequence?.revision == 7
                }
            }
            val actions = remoteObservatoryActions(controller, NoopNavigationActions)
            val altitude = CompletableDeferred<List<Double>>()
            actions.tasks.readSequenceAltitude(5.588, -5.391) { altitude.complete(it) }
            assertTrue(
                "altitude command did not complete on host: ${controller.state.value.sequenceDiagnostics()}",
                proxy.firstCommandExecuted.await(3, TimeUnit.SECONDS)
            )
            withTimeout(3_000) {
                controller.state.first { it.busyCommand == "sequence.altitude.get" }
            }
            val loaded = CompletableDeferred<String>()
            actions.tasks.readSequenceDocument(7) { loaded.complete(it) }
            val loadedDocument = try {
                withTimeout(3_000) { loaded.await() }
            } catch (failure: Throwable) {
                throw AssertionError(
                    "document read did not complete while altitude response was held: " +
                        controller.state.value.sequenceDiagnostics(),
                    failure
                )
            }
            assertEquals(document, loadedDocument)
            assertFalse("altitude must still be in flight", altitude.isCompleted)
            assertEquals(2, host.commands.size)
            assertTrue(host.commands[0] is RemoteCommand.ReadSequenceAltitude)
            assertEquals(RemoteCommand.ReadSequenceDocument(7), host.commands[1])
            proxy.releaseFirstCommand.countDown()
            withTimeout(3_000) { altitude.await() }
        } finally {
            proxy.releaseFirstCommand.countDown()
            controller.close()
            server.stop()
            proxy.stop()
        }
    }

    @Test
    fun snippetReadCompletesWhileAltitudeReadIsBusy(): Unit = runBlocking {
        val template = "{\"type\":\"SequentialContainer\",\"Name\":\"Night\"}"
        val host = TargetSequenceHost(
            mode = "advanced",
            templateJson = template
        )
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html>legacy</html>"
        )
        server.start(1_000, true)
        val proxy = HeldFirstCommandResponseProxy(server.listeningPort)
        proxy.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 60)
        try {
            connectAndClaim(controller, proxy.listeningPort)
            withTimeout(10_000) {
                controller.state.first {
                    it.canControl && it.snapshot?.sequence?.mode == "advanced" &&
                        it.snapshot?.sequence?.revision == 7
                }
            }
            val actions = remoteObservatoryActions(controller, NoopNavigationActions)
            val altitude = CompletableDeferred<List<Double>>()
            actions.tasks.readSequenceAltitude(5.588, -5.391) { altitude.complete(it) }
            assertTrue(
                "altitude command did not complete on host: ${controller.state.value.sequenceDiagnostics()}",
                proxy.firstCommandExecuted.await(3, TimeUnit.SECONDS)
            )
            withTimeout(3_000) {
                controller.state.first { it.busyCommand == "sequence.altitude.get" }
            }
            val snippet = CompletableDeferred<String>()
            actions.tasks.readSequenceSnippet("set", "Night") { snippet.complete(it) }
            val loadedTemplate = try {
                withTimeout(3_000) { snippet.await() }
            } catch (failure: Throwable) {
                throw AssertionError(
                    "snippet read did not complete while altitude response was held: " +
                        controller.state.value.sequenceDiagnostics(),
                    failure
                )
            }
            assertEquals(template, loadedTemplate)
            val pointing = CompletableDeferred<Pair<Double, Double>>()
            actions.tasks.readSequencePointing { ra, dec -> pointing.complete(ra to dec) }
            val loadedPointing = try {
                withTimeout(3_000) { pointing.await() }
            } catch (failure: Throwable) {
                throw AssertionError(
                    "pointing read did not complete while altitude response was held: " +
                        controller.state.value.sequenceDiagnostics(),
                    failure
                )
            }
            assertEquals(5.588 to -5.391, loadedPointing)
            assertFalse("altitude must still be in flight", altitude.isCompleted)
            assertEquals(3, host.commands.size)
            assertTrue(host.commands[0] is RemoteCommand.ReadSequenceAltitude)
            assertEquals(RemoteCommand.LoadSequenceTemplate("set", "Night"), host.commands[1])
            assertTrue(host.commands[2] is RemoteCommand.ReadSequencePointing)
            proxy.releaseFirstCommand.countDown()
            withTimeout(3_000) { altitude.await() }
        } finally {
            proxy.releaseFirstCommand.countDown()
            controller.close()
            server.stop()
            proxy.stop()
        }
    }

    @Test
    fun writeActionsStillRejectWhileReadOnlySequenceCommandIsBusy(): Unit = runBlocking {
        val altitudeGate = ReadGate()
        val host = TargetSequenceHost(mode = "advanced", altitudeGate = altitudeGate)
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html>legacy</html>"
        )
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
            val altitude = CompletableDeferred<List<Double>>()
            actions.tasks.readSequenceAltitude(5.588, -5.391) { altitude.complete(it) }
            assertTrue("altitude read was not issued", altitudeGate.started.await(5, TimeUnit.SECONDS))
            withTimeout(5_000) {
                controller.state.first { it.busyCommand == "sequence.altitude.get" }
            }
            val document = javaClass.getResource("/sequence/nina-retained-nodes.json")!!.readText()
            val writeSaved = CompletableDeferred<Int>()
            val templateSaved = CompletableDeferred<Int>()
            actions.tasks.writeSequenceDocument(document, 7) { writeSaved.complete(it) }
            actions.tasks.saveSequenceTemplate("sequence", "Night", document, 7) {
                templateSaved.complete(it)
            }
            delay(200)
            assertFalse(writeSaved.isCompleted)
            assertFalse(templateSaved.isCompleted)
            assertEquals(1, host.commands.size)
            assertTrue(host.commands.single() is RemoteCommand.ReadSequenceAltitude)
            val feedback = controller.state.value.feedback
            assertNotNull(feedback)
            val checked = requireNotNull(feedback)
            assertFalse(checked.ok)
            assertTrue(checked.message.contains("更新"))
            altitudeGate.release.countDown()
            withTimeout(5_000) { altitude.await() }
        } finally {
            altitudeGate.release.countDown()
            controller.close()
            server.stop()
        }
    }

    @Test
    fun readActionsStillRejectWhileSequenceWriteIsApplying(): Unit = runBlocking {
        val writeGate = ReadGate()
        val host = TargetSequenceHost(mode = "advanced", writeGate = writeGate)
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html>legacy</html>"
        )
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
            val document = javaClass.getResource("/sequence/nina-retained-nodes.json")!!.readText()
            val writeSaved = CompletableDeferred<Int>()
            actions.tasks.writeSequenceDocument(document, 7) { writeSaved.complete(it) }
            assertTrue("write action was not issued", writeGate.started.await(5, TimeUnit.SECONDS))
            withTimeout(5_000) {
                controller.state.first { it.busyCommand == "sequence.document.set" }
            }
            val documentLoaded = CompletableDeferred<String>()
            val snippet = CompletableDeferred<String>()
            actions.tasks.readSequenceDocument(7) { documentLoaded.complete(it) }
            actions.tasks.readSequenceSnippet("set", "Night") { snippet.complete(it) }
            delay(200)
            assertFalse(documentLoaded.isCompleted)
            assertFalse(snippet.isCompleted)
            assertEquals(1, host.commands.size)
            assertTrue(host.commands.single() is RemoteCommand.SetSequenceDocument)
            assertEquals(document, (host.commands.single() as RemoteCommand.SetSequenceDocument).json)
            val feedback = controller.state.value.feedback
            assertNotNull(feedback)
            val checked = requireNotNull(feedback)
            assertFalse(checked.ok)
            assertTrue(checked.message.contains("更新"))
            writeGate.release.countDown()
            assertEquals(8, withTimeout(5_000) { writeSaved.await() })
        } finally {
            writeGate.release.countDown()
            controller.close()
            server.stop()
        }
    }
}
