package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.remote.shared.RemoteConnectionPhase
import com.indigo.mobileobservatory.remote.shared.RemoteControlInfo
import com.indigo.mobileobservatory.remote.shared.RemoteSequenceInfo
import com.indigo.mobileobservatory.remote.shared.RemoteSnapshot
import com.indigo.mobileobservatory.remote.shared.RemoteUiState
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceRole
import com.indigo.mobileobservatory.remote.shared.remoteObservatoryActions
import com.indigo.mobileobservatory.remote.shared.toObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.NoopNavigationActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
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
import org.junit.Assert.fail
import org.junit.Test

class RemoteCapabilityGateClientTest {
    private data class CameraEnvironmentFixture(
        val heaterSupported: Boolean = false,
        val heaterLevel: Int = 0,
        val heaterMaxLevel: Int = 0,
        val fanSupported: Boolean = false,
        val fanLevel: Int = 0,
        val fanMaxLevel: Int = 0
    )

    private class CapabilityHost(
        private val capabilities: Set<String>,
        private val protocolVersion: Int = 2,
        private val minimumClientVersion: Int = 2,
        private val sequencePhase: String = "idle",
        private val sequenceLocked: Boolean = false,
        private val sequenceRevision: Int? = 7,
        private val sequenceMode: String = "simple",
        private val sequenceRequiresSkip: Boolean = false,
        private val solarRoiAvailable: Boolean = true,
        private val exposeFile: Boolean = false,
        virtualObservation: Boolean = false,
        virtualObservationBusy: Boolean = false,
        private val environment: CameraEnvironmentFixture? = null
    ) : RemoteHostPort, RemoteFilePort {
        val commands = CopyOnWriteArrayList<RemoteCommand>()
        @Volatile var virtualActive: Boolean = virtualObservation
        @Volatile var virtualBusy: Boolean = virtualObservationBusy

        override fun statusJson(context: RemoteRequestContext, clients: Int): String {
            val capabilitiesJson = JSONArray()
            capabilities.forEach { capabilitiesJson.put(it) }
            val sequence = JSONObject()
                .put("phase", sequencePhase)
                .put("mode", sequenceMode)
                .put("locked", sequenceLocked)
                .put("requiresSkip", sequenceRequiresSkip)
                .put("treeEditor", true)
            sequenceRevision?.let { sequence.put("revision", it) }
            val accessories = JSONObject()
            environment?.let { env ->
                accessories.put(
                    "environment",
                    JSONObject()
                        .put("heaterSupported", env.heaterSupported)
                        .put("heaterLevel", env.heaterLevel)
                        .put("heaterMaxLevel", env.heaterMaxLevel)
                        .put("fanSupported", env.fanSupported)
                        .put("fanLevel", env.fanLevel)
                        .put("fanMaxLevel", env.fanMaxLevel)
                )
            }
            return JSONObject()
                .put("ok", true)
                .put("role", "control")
                .put("protocol", JSONObject()
                    .put("version", protocolVersion)
                    .put("minimumClientVersion", minimumClientVersion)
                    .put("capabilities", capabilitiesJson))
                .put("client", JSONObject().put("id", "cap-session").put("kind", "android"))
                .put("control", JSONObject()
                    .put("held", context.control.held)
                    .put("isController", context.control.isController)
                    .put("epoch", context.control.epoch))
                .put("host", JSONObject()
                    .put("phase", "RUNNING")
                    .put("clients", clients)
                    .put("virtualObservation", virtualActive)
                    .put("virtualObservationBusy", virtualBusy))
                .put("camera", JSONObject()
                    .put("state", "Connected")
                    .put("exposureUs", 1_000_000.0)
                    .put("gain", 120.0)
                    .put("supportsHostRoi", true)
                    .put("solarRoiAvailable", solarRoiAvailable))
                .put("guide", JSONObject()
                    .put("connected", true)
                    .put("running", false)
                    .put("exposing", false))
                .put("sequence", sequence)
                .put("accessories", accessories)
                .toString()
        }

        override fun frame(kind: String): EncodedRemoteFrame? = null

        override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String {
            commands += command.command
            return RemoteCommandCodec.accepted("accepted", command.commandId)
        }

        override fun clientsChanged(clients: Int) = Unit

        override fun listRemoteFiles(
            context: RemoteRequestContext,
            scope: String?,
            offset: Int,
            limit: Int,
            query: String?
        ): String {
            val files = JSONArray()
            if (exposeFile && scope.equals("captures", ignoreCase = true)) {
                files.put(
                    JSONObject()
                        .put("id", "f-cap-1")
                        .put("name", "light.fit")
                        .put("relativePath", "light.fit")
                        .put("scope", "captures")
                        .put("kind", "FIT")
                        .put("size", 128L)
                        .put("modifiedMs", 1000L)
                )
            }
            return JSONObject()
                .put("ok", true)
                .put("total", files.length())
                .put("offset", 0)
                .put("limit", 100)
                .put("files", files)
                .toString()
        }

        override fun openRemoteFile(context: RemoteRequestContext, id: String): RemoteFileDownload? = null
    }

    private data class SequenceGateCase(
        val label: String,
        val host: CapabilityHost,
        val feedbackFragment: String,
        val ready: (RemoteUiState) -> Boolean
    )

    private suspend fun connectAndClaim(
        controller: RemoteWorkspaceController,
        server: RemoteHttpServer
    ) {
        controller.start("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
        withTimeout(10_000) {
            controller.state.first { it.phase == RemoteConnectionPhase.CONNECTED && it.snapshot != null }
        }
        controller.claimControl()
        withTimeout(10_000) {
            controller.state.first { it.canControl && it.snapshot?.control?.isController == true }
        }
    }

    private suspend fun waitCommands(host: CapabilityHost, minimum: Int) {
        withTimeout(8_000) {
            while (host.commands.size < minimum) delay(20)
        }
    }

    private suspend fun waitForSequenceState(
        controller: RemoteWorkspaceController,
        ready: (RemoteUiState) -> Boolean
    ): RemoteUiState = withTimeout(8_000) {
        controller.state.first { state ->
            val snapshot = state.snapshot
            state.canControl && snapshot != null && snapshot.control.isController &&
                snapshot.sequence.revision == 7 && ready(state)
        }
    }

    @Test
    fun sessionCapabilitiesSeparateTrashGuideAndVirtualObservation() {
        val base = RemoteUiState(
            phase = RemoteConnectionPhase.CONNECTED,
            role = RemoteWorkspaceRole.CONTROL,
            isController = true,
            snapshot = RemoteSnapshot(
                role = RemoteWorkspaceRole.CONTROL,
                protocolVersion = 2,
                minimumClientVersion = 2,
                capabilities = setOf(
                    "files.browse",
                    "sequence.simple",
                    "camera.gain",
                    "mount.goto"
                ),
                control = RemoteControlInfo(held = true, isController = true, epoch = 1),
                sequence = RemoteSequenceInfo(revision = 5, phase = "idle", mode = "simple")
            )
        )
        val restricted = base.toObservatorySessionUi()
        assertTrue(restricted.capabilities.filesWrite)
        assertFalse(restricted.capabilities.filesTrash)
        assertFalse(restricted.capabilities.solarRoi)
        assertFalse(restricted.capabilities.virtualObservation)
        assertFalse(restricted.capabilities.guideControl)
        assertFalse(restricted.capabilities.guideSettings)
        assertTrue(restricted.canAddTargetToSequence)

        val splitGuide = base.copy(
            snapshot = base.snapshot!!.copy(
                capabilities = base.snapshot!!.capabilities + "guide.cameraSettings"
            )
        ).toObservatorySessionUi()
        assertTrue(splitGuide.capabilities.guide)
        assertTrue(splitGuide.capabilities.guideSettings)
        assertFalse(splitGuide.capabilities.guideControl)

        val locked = base.copy(
            snapshot = base.snapshot!!.copy(
                sequence = base.snapshot!!.sequence!!.copy(locked = true)
            )
        ).toObservatorySessionUi()
        assertFalse(locked.canAddTargetToSequence)
        val running = base.copy(
            snapshot = base.snapshot!!.copy(
                sequence = base.snapshot!!.sequence!!.copy(phase = "running")
            )
        ).toObservatorySessionUi()
        assertFalse(running.canAddTargetToSequence)
        val noRevision = base.copy(
            snapshot = base.snapshot!!.copy(
                sequence = base.snapshot!!.sequence!!.copy(revision = null)
            )
        ).toObservatorySessionUi()
        assertFalse(noRevision.canAddTargetToSequence)
        val requiresSkip = base.copy(
            snapshot = base.snapshot!!.copy(
                sequence = base.snapshot!!.sequence!!.copy(requiresSkip = true)
            )
        ).toObservatorySessionUi()
        assertFalse(requiresSkip.canAddTargetToSequence)
        val interrupted = base.copy(
            snapshot = base.snapshot!!.copy(
                sequence = base.snapshot!!.sequence!!.copy(phase = "interrupted")
            )
        ).toObservatorySessionUi()
        assertFalse(interrupted.canAddTargetToSequence)
        val unsupportedMode = base.copy(
            snapshot = base.snapshot!!.copy(
                sequence = base.snapshot!!.sequence!!.copy(mode = "import")
            )
        ).toObservatorySessionUi()
        assertFalse(unsupportedMode.canAddTargetToSequence)
        val advanced = base.copy(
            snapshot = base.snapshot!!.copy(
                sequence = base.snapshot!!.sequence!!.copy(mode = "advanced")
            )
        ).toObservatorySessionUi()
        assertTrue(advanced.canAddTargetToSequence)
        val advancedTree = base.copy(
            snapshot = base.snapshot!!.copy(
                sequence = base.snapshot!!.sequence!!.copy(
                    mode = "advanced",
                    treeEditor = true
                )
            )
        ).toObservatorySessionUi()
        val inFlight = advancedTree.copy(sequence = advancedTree.sequence.copy(applying = true))
        assertTrue(inFlight.canAcceptAdvancedSequenceResponse)
        assertFalse(inFlight.canAddTargetToSequence)
        assertFalse(inFlight.copy(sequence = inFlight.sequence.copy(requiresSkip = true)).canAcceptAdvancedSequenceResponse)
        assertFalse(inFlight.copy(sequence = inFlight.sequence.copy(phase = "interrupted")).canAcceptAdvancedSequenceResponse)
        assertFalse(inFlight.copy(sequence = inFlight.sequence.copy(mode = "simple")).canAcceptAdvancedSequenceResponse)
        assertFalse(inFlight.copy(sequence = inFlight.sequence.copy(phase = "running")).canAcceptAdvancedSequenceResponse)
        assertFalse(inFlight.copy(sequence = inFlight.sequence.copy(locked = true)).canAcceptAdvancedSequenceResponse)
        assertFalse(inFlight.copy(sequence = inFlight.sequence.copy(treeEditor = false)).canAcceptAdvancedSequenceResponse)
    }

    @Test
    fun guideControlAndCameraSettingsAreGatedSeparately() = runBlocking {
        val controlHost = CapabilityHost(setOf("guide.control"))
        val controlServer = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), controlHost, "<html>legacy</html>"
        )
        controlServer.start(1_000, true)
        val controlController = RemoteWorkspaceController(pollIntervalMs = 50)
        val settingsHost = CapabilityHost(setOf("guide.cameraSettings"))
        val settingsServer = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), settingsHost, "<html>legacy</html>"
        )
        settingsServer.start(1_000, true)
        val settingsController = RemoteWorkspaceController(pollIntervalMs = 50)
        try {
            connectAndClaim(controlController, controlServer)
            val controlActions = remoteObservatoryActions(controlController, NoopNavigationActions)
            controlActions.guide.setGain(12f)
            controlActions.guide.startGuiding()
            waitCommands(controlHost, 1)
            assertEquals(listOf(RemoteCommand.StartGuiding), controlHost.commands.toList())

            connectAndClaim(settingsController, settingsServer)
            val settingsActions = remoteObservatoryActions(settingsController, NoopNavigationActions)
            settingsActions.guide.startGuiding()
            settingsActions.guide.setGain(12f)
            waitCommands(settingsHost, 1)
            delay(200)
            assertEquals(listOf(RemoteCommand.SetGuideGain(12f)), settingsHost.commands.toList())
        } finally {
            controlController.close()
            settingsController.close()
            controlServer.stop()
            settingsServer.stop()
        }
    }

    @Test
    fun solarRoiAndVirtualObservationRequireTheirCapabilities() = runBlocking {
        val restrictedHost = CapabilityHost(
            capabilities = setOf("solar.scan", "camera.roi"),
            solarRoiAvailable = true
        )
        val restrictedServer = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), restrictedHost, "<html>legacy</html>"
        )
        restrictedServer.start(1_000, true)
        val restrictedController = RemoteWorkspaceController(pollIntervalMs = 50)
        val enabledHost = CapabilityHost(
            capabilities = setOf("solar.scan", "camera.roi", "solar.roi", "camera.virtualObservation"),
            solarRoiAvailable = true
        )
        val enabledServer = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), enabledHost, "<html>legacy</html>"
        )
        enabledServer.start(1_000, true)
        val enabledController = RemoteWorkspaceController(pollIntervalMs = 50)
        try {
            connectAndClaim(restrictedController, restrictedServer)
            val restrictedActions = remoteObservatoryActions(restrictedController, NoopNavigationActions)
            assertFalse(restrictedActions.capture.solarRoiAvailable() == true)
            assertNull(restrictedActions.capture.virtualObservation())
            var solarError: String? = null
            restrictedActions.capture.recommendSolarRoi { _, error -> solarError = error }
            restrictedActions.capture.startVirtualObservation()
            delay(200)
            assertNotNull(solarError)
            assertTrue(restrictedHost.commands.isEmpty())

            connectAndClaim(enabledController, enabledServer)
            // claimControl() updates local control flags first; controller-only camera fields
            // become visible on the next authenticated state refresh.
            withTimeout(8_000) {
                enabledController.state.first { state ->
                    state.canControl &&
                        state.snapshot?.control?.isController == true &&
                        state.snapshot?.camera?.solarRoiAvailable == true
                }
            }
            val enabledActions = remoteObservatoryActions(enabledController, NoopNavigationActions)
            assertTrue(enabledActions.capture.solarRoiAvailable() == true)
            assertNotNull(enabledActions.capture.virtualObservation())
            enabledActions.capture.startVirtualObservation()
            waitCommands(enabledHost, 1)
            assertEquals(listOf(RemoteCommand.StartVirtualObservation), enabledHost.commands.toList())
        } finally {
            restrictedController.close()
            enabledController.close()
            restrictedServer.stop()
            enabledServer.stop()
        }
    }

    @Test
    fun mediaTrashIsSeparateFromFileBrowseAndGuardsTrashActions() = runBlocking {
        val browseHost = CapabilityHost(
            capabilities = setOf("files.browse"),
            exposeFile = true
        )
        val browseServer = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), browseHost, "<html>legacy</html>"
        )
        browseServer.start(1_000, true)
        val browseController = RemoteWorkspaceController(pollIntervalMs = 50)
        try {
            connectAndClaim(browseController, browseServer)
            val actions = remoteObservatoryActions(browseController, NoopNavigationActions)
            actions.media.selectCategory(ObservatoryMediaCategory.PHOTOS)
            val entry = withTimeout(8_000) {
                browseController.state.first { it.files.loaded && it.files.files.isNotEmpty() }
            }.files.files.single()
            assertFalse(browseController.state.value.toObservatorySessionUi().capabilities.filesTrash)
            val item = ObservatoryMediaItem(
                id = entry.id, name = entry.name, kind = entry.kind, sizeBytes = entry.size,
                modifiedMs = entry.modifiedMs, scope = entry.scope
            )
            actions.media.moveToTrash(item)
            delay(200)
            assertTrue(browseHost.commands.isEmpty())
        } finally {
            browseController.close()
            browseServer.stop()
        }

        val trashHost = CapabilityHost(
            capabilities = setOf("files.browse", "files.trash"),
            exposeFile = true
        )
        val trashServer = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), trashHost, "<html>legacy</html>"
        )
        trashServer.start(1_000, true)
        val trashController = RemoteWorkspaceController(pollIntervalMs = 50)
        try {
            connectAndClaim(trashController, trashServer)
            val actions = remoteObservatoryActions(trashController, NoopNavigationActions)
            actions.media.selectCategory(ObservatoryMediaCategory.PHOTOS)
            val entry = withTimeout(8_000) {
                trashController.state.first { it.files.loaded && it.files.files.isNotEmpty() }
            }.files.files.single()
            assertTrue(trashController.state.value.toObservatorySessionUi().capabilities.filesTrash)
            val item = ObservatoryMediaItem(
                id = entry.id, name = entry.name, kind = entry.kind, sizeBytes = entry.size,
                modifiedMs = entry.modifiedMs, scope = entry.scope
            )
            actions.media.moveToTrash(item)
            waitCommands(trashHost, 1)
            assertEquals(listOf(RemoteCommand.DeleteRemoteFile(entry.id)), trashHost.commands.toList())

            // File actions use the item id directly so a detail page never depends on a
            // later list refresh still containing the opened entry.
            actions.media.moveToTrash(
                ObservatoryMediaItem("f-cap-2", "second.fit", "FIT", 64L, 2000L)
            )
            waitCommands(trashHost, 2)
            assertEquals(RemoteCommand.DeleteRemoteFile("f-cap-2"), trashHost.commands[1])

            val deleted = CompletableDeferred<Unit>()
            trashController.deleteFile("f-cap-3") { deleted.complete(Unit) }
            waitCommands(trashHost, 3)
            withTimeout(5_000) { deleted.await() }
            assertEquals(RemoteCommand.DeleteRemoteFile("f-cap-3"), trashHost.commands[2])
        } finally {
            trashController.close()
            trashServer.stop()
        }
    }

    @Test
    fun runningSequenceRejectsAddTargetWithFeedbackInsteadOfSilentNoop() = runBlocking {
        val host = CapabilityHost(
            capabilities = setOf("sequence.simple", "mount.goto"),
            sequencePhase = "running",
            sequenceRevision = 7
        )
        val server = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), host, "<html>legacy</html>"
        )
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 50)
        try {
            connectAndClaim(controller, server)
            // Controller-only sequence revision arrives on the next authenticated poll.
            withTimeout(5_000) {
                controller.state.first { state ->
                    state.canControl &&
                        state.snapshot?.control?.isController == true &&
                        state.snapshot?.sequence?.phase == "running" &&
                        state.snapshot?.sequence?.revision == 7
                }
            }
            val session = controller.state.value.toObservatorySessionUi()
            assertFalse(session.canAddTargetToSequence)
            val actions = remoteObservatoryActions(controller, NoopNavigationActions)
            actions.tasks.addToSequence(ObservatoryTargetUi("M42", "Orion Nebula", "Nebula", 5.588, -5.391))
            val feedback = withTimeout(5_000) {
                controller.state.first { it.feedback?.ok == false }.feedback
            }
            assertNotNull(feedback)
            assertTrue(feedback!!.message.isNotBlank())
            delay(150)
            assertTrue(host.commands.isEmpty())
        } finally {
            controller.close()
            server.stop()
        }
    }

    @Test
    fun directAddTargetRejectsRequiresSkipInterruptedAndUnsupportedModeWithFeedback() = runBlocking {
        val target = ObservatoryTargetUi("M42", "Orion Nebula", "Nebula", 5.588, -5.391)
        val cases = listOf(
            SequenceGateCase(
                label = "requiresSkip",
                host = CapabilityHost(
                    capabilities = setOf("sequence.simple"),
                    sequenceRequiresSkip = true
                ),
                feedbackFragment = "跳过",
                ready = { it.snapshot?.sequence?.requiresSkip == true }
            ),
            SequenceGateCase(
                label = "interrupted",
                host = CapabilityHost(
                    capabilities = setOf("sequence.simple"),
                    sequencePhase = "interrupted"
                ),
                feedbackFragment = "中断",
                ready = {
                    it.snapshot?.sequence?.phase?.equals("interrupted", ignoreCase = true) == true
                }
            ),
            SequenceGateCase(
                label = "unsupportedMode",
                host = CapabilityHost(
                    capabilities = setOf("sequence.simple"),
                    sequenceMode = "import"
                ),
                feedbackFragment = "模式",
                ready = { it.snapshot?.sequence?.mode == "import" }
            )
        )
        for (case in cases) {
            val server = RemoteHttpServer(
                0,
                RemoteCredentials("control-token", "view-token"),
                case.host,
                "<html>legacy</html>"
            )
            server.start(1_000, true)
            val controller = RemoteWorkspaceController(pollIntervalMs = 50)
            try {
                connectAndClaim(controller, server)
                waitForSequenceState(controller, case.ready)
                assertFalse(
                    case.label,
                    controller.state.value.toObservatorySessionUi().canAddTargetToSequence
                )
                val actions = remoteObservatoryActions(controller, NoopNavigationActions)
                actions.tasks.addToSequence(target)
                val feedback = withTimeout(5_000) {
                    controller.state.first { state ->
                        val current = state.feedback
                        current != null && !current.ok &&
                            current.message.contains(case.feedbackFragment)
                    }.feedback
                }
                assertNotNull("${case.label} feedback", feedback)
                val checked = requireNotNull(feedback)
                assertTrue("${case.label} feedback", checked.message.isNotBlank())
                delay(150)
                assertTrue(
                    "${case.label} issued ${case.host.commands}",
                    case.host.commands.isEmpty()
                )
            } finally {
                controller.close()
                server.stop()
            }
        }
    }

    @Test
    fun directAdvancedSequenceActionsRejectRequiresSkipInterruptedAndSimpleMode() = runBlocking {
        val cases = listOf(
            SequenceGateCase(
                label = "requiresSkip",
                host = CapabilityHost(
                    capabilities = setOf("sequence.simple"),
                    sequenceMode = "advanced",
                    sequenceRequiresSkip = true
                ),
                feedbackFragment = "跳过",
                ready = { state ->
                    val snapshot = state.snapshot
                    snapshot != null &&
                        snapshot.sequence.mode == "advanced" &&
                        snapshot.sequence.requiresSkip
                }
            ),
            SequenceGateCase(
                label = "interrupted",
                host = CapabilityHost(
                    capabilities = setOf("sequence.simple"),
                    sequenceMode = "advanced",
                    sequencePhase = "interrupted"
                ),
                feedbackFragment = "中断",
                ready = { state ->
                    val snapshot = state.snapshot
                    snapshot != null &&
                        snapshot.sequence.mode == "advanced" &&
                        snapshot.sequence.phase.equals("interrupted", ignoreCase = true)
                }
            ),
            SequenceGateCase(
                label = "simpleMode",
                host = CapabilityHost(
                    capabilities = setOf("sequence.simple"),
                    sequenceMode = "simple"
                ),
                feedbackFragment = "模式",
                ready = { it.snapshot?.sequence?.mode == "simple" }
            )
        )
        for (case in cases) {
            val server = RemoteHttpServer(
                0,
                RemoteCredentials("control-token", "view-token"),
                case.host,
                "<html>legacy</html>"
            )
            server.start(1_000, true)
            val controller = RemoteWorkspaceController(pollIntervalMs = 50)
            try {
                connectAndClaim(controller, server)
                waitForSequenceState(controller, case.ready)
                val actions = remoteObservatoryActions(controller, NoopNavigationActions)
                actions.tasks.readSequenceDocument(7) { fail("${case.label}: read document") }
                actions.tasks.readSequencePointing { _, _ -> fail("${case.label}: read pointing") }
                actions.tasks.writeSequenceDocument("{}", 7) { fail("${case.label}: write document") }
                actions.tasks.saveSequenceTemplate("sequence", "Night", "{}", 7) {
                    fail("${case.label}: save template")
                }
                actions.tasks.readSequenceSnippet("set", "Night") {
                    fail("${case.label}: read snippet")
                }
                if (case.label != "simpleMode") {
                    actions.tasks.setSequenceMode("simple", 7)
                    actions.tasks.loadSequenceTemplate("sequence", "Night", 7)
                }
                delay(200)
                assertTrue(
                    "${case.label} issued ${case.host.commands}",
                    case.host.commands.isEmpty()
                )
                val feedback = controller.state.value.feedback
                assertNotNull("${case.label} feedback", feedback)
                val checked = requireNotNull(feedback)
                assertFalse("${case.label} feedback", checked.ok)
                assertTrue("${case.label} feedback", checked.message.contains(case.feedbackFragment))
            } finally {
                controller.close()
                server.stop()
            }
        }
    }

    @Test
    fun minimumClientVersionAboveSupportedVersionEntersErrorState() = runBlocking {
        val host = CapabilityHost(
            capabilities = emptySet(),
            protocolVersion = 2,
            minimumClientVersion = 3
        )
        val server = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), host, "<html>legacy</html>"
        )
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 50)
        try {
            controller.start("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
            val state = withTimeout(8_000) {
                controller.state.first { it.phase == RemoteConnectionPhase.ERROR }
            }
            assertTrue(state.message.orEmpty().contains("客户端"))
            assertFalse(state.canControl)
            assertNull(state.snapshot)
        } finally {
            controller.close()
            server.stop()
        }
    }

    @Test
    fun protocolBelowRequiredVersionStillEntersErrorState() = runBlocking {
        val host = CapabilityHost(capabilities = emptySet(), protocolVersion = 1)
        val server = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), host, "<html>legacy</html>"
        )
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 50)
        try {
            controller.start("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
            val state = withTimeout(8_000) {
                controller.state.first { it.phase == RemoteConnectionPhase.ERROR }
            }
            assertTrue(state.message.orEmpty().contains("主机"))
            assertFalse(state.canControl)
        } finally {
            controller.close()
            server.stop()
        }
    }

    @Test
    fun cameraEnvironmentActionsRequireCapabilityAndSupportedChannels() = runBlocking {
        val host = CapabilityHost(
            capabilities = setOf("camera.environment"),
            environment = CameraEnvironmentFixture(
                heaterSupported = true,
                heaterLevel = 2,
                heaterMaxLevel = 5,
                fanSupported = true,
                fanLevel = 1,
                fanMaxLevel = 3
            )
        )
        val server = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), host, "<html>legacy</html>"
        )
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 50)
        try {
            connectAndClaim(controller, server)
            // Environment details are projected only on the next authenticated controller poll.
            withTimeout(5_000) {
                controller.state.first { state ->
                    state.canControl &&
                        state.snapshot?.control?.isController == true &&
                        state.snapshot?.accessories?.environment?.heaterAvailable == true &&
                        state.snapshot?.accessories?.environment?.fanAvailable == true
                }
            }
            val session = controller.state.value.toObservatorySessionUi()
            assertTrue(session.capabilities.cameraEnvironment)
            assertTrue(session.camera.environment.heaterAvailable)
            assertEquals(2, session.camera.environment.heaterLevel)
            assertEquals(5, session.camera.environment.heaterMaxLevel)
            assertTrue(session.camera.environment.fanAvailable)
            assertEquals(1, session.camera.environment.fanLevel)
            assertEquals(3, session.camera.environment.fanMaxLevel)

            val actions = remoteObservatoryActions(controller, NoopNavigationActions)
            actions.equipment.setHeaterLevel(4)
            waitCommands(host, 1)
            assertEquals(RemoteCommand.SetHeaterLevel(4), host.commands.last())
            withTimeout(5_000) { controller.state.first { it.busyCommand == null } }

            actions.equipment.setFanLevel(2)
            waitCommands(host, 2)
            assertEquals(RemoteCommand.SetFanLevel(2), host.commands.last())
            withTimeout(5_000) { controller.state.first { it.busyCommand == null } }

            actions.equipment.setHeaterLevel(99)
            waitCommands(host, 3)
            assertEquals(RemoteCommand.SetHeaterLevel(5), host.commands.last())
            withTimeout(5_000) { controller.state.first { it.busyCommand == null } }

            actions.equipment.setFanLevel(-4)
            waitCommands(host, 4)
            assertEquals(RemoteCommand.SetFanLevel(0), host.commands.last())
            withTimeout(5_000) { controller.state.first { it.busyCommand == null } }

            controller.releaseControl()
            withTimeout(5_000) { controller.state.first { !it.isController && !it.canControl } }
            actions.equipment.setHeaterLevel(1)
            actions.equipment.setFanLevel(1)
            delay(200)
            assertEquals(4, host.commands.size)
        } finally {
            controller.close()
            server.stop()
        }
    }

    @Test
    fun cameraEnvironmentUnsupportedHostOrChannelDoesNotSendCommands() = runBlocking {
        val oldHost = CapabilityHost(
            capabilities = emptySet(),
            environment = CameraEnvironmentFixture(
                heaterSupported = true,
                heaterLevel = 1,
                heaterMaxLevel = 5,
                fanSupported = true,
                fanLevel = 1,
                fanMaxLevel = 3
            )
        )
        val oldServer = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), oldHost, "<html>legacy</html>"
        )
        oldServer.start(1_000, true)
        val oldController = RemoteWorkspaceController(pollIntervalMs = 50)
        try {
            connectAndClaim(oldController, oldServer)
            val session = oldController.state.value.toObservatorySessionUi()
            assertFalse(session.capabilities.cameraEnvironment)
            assertFalse(session.camera.environment.available)
            val actions = remoteObservatoryActions(oldController, NoopNavigationActions)
            actions.equipment.setHeaterLevel(2)
            actions.equipment.setFanLevel(1)
            delay(200)
            assertTrue(oldHost.commands.isEmpty())
        } finally {
            oldController.close()
            oldServer.stop()
        }

        val partialHost = CapabilityHost(
            capabilities = setOf("camera.environment"),
            environment = CameraEnvironmentFixture(
                heaterSupported = false,
                fanSupported = true,
                fanLevel = 0,
                fanMaxLevel = 1
            )
        )
        val partialServer = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), partialHost, "<html>legacy</html>"
        )
        partialServer.start(1_000, true)
        val partialController = RemoteWorkspaceController(pollIntervalMs = 50)
        try {
            connectAndClaim(partialController, partialServer)
            withTimeout(5_000) {
                partialController.state.first {
                    it.canControl &&
                        it.snapshot?.control?.isController == true &&
                        it.snapshot?.accessories?.environment?.fanAvailable == true
                }
            }
            val actions = remoteObservatoryActions(partialController, NoopNavigationActions)
            actions.equipment.setHeaterLevel(1)
            actions.equipment.setFanLevel(1)
            waitCommands(partialHost, 1)
            delay(150)
            assertEquals(listOf(RemoteCommand.SetFanLevel(1)), partialHost.commands.toList())
        } finally {
            partialController.close()
            partialServer.stop()
        }
    }

    @Test
    fun virtualObservationActionsRequireControlAndIdleState() = runBlocking {
        val host = CapabilityHost(
            capabilities = setOf("camera.virtualObservation"),
            virtualObservation = false,
            virtualObservationBusy = false
        )
        val server = RemoteHttpServer(
            0, RemoteCredentials("control-token", "view-token"), host, "<html>legacy</html>"
        )
        server.start(1_000, true)
        val controller = RemoteWorkspaceController(pollIntervalMs = 50)
        try {
            connectAndClaim(controller, server)
            val actions = remoteObservatoryActions(controller, NoopNavigationActions)
            actions.capture.startVirtualObservation()
            waitCommands(host, 1)
            assertEquals(RemoteCommand.StartVirtualObservation, host.commands.single())
            withTimeout(5_000) { controller.state.first { it.busyCommand == null } }

            host.virtualActive = true
            withTimeout(5_000) {
                controller.state.first { it.snapshot?.host?.virtualObservation == true }
            }
            actions.capture.startVirtualObservation()
            delay(150)
            assertEquals(1, host.commands.size)

            host.virtualBusy = true
            withTimeout(5_000) {
                controller.state.first { it.snapshot?.host?.virtualObservationBusy == true }
            }
            actions.capture.startVirtualObservation()
            actions.capture.stopVirtualObservation()
            delay(150)
            assertEquals(1, host.commands.size)

            host.virtualBusy = false
            withTimeout(5_000) {
                controller.state.first { it.snapshot?.host?.virtualObservationBusy == false }
            }
            actions.capture.stopVirtualObservation()
            waitCommands(host, 2)
            assertEquals(RemoteCommand.StopVirtualObservation, host.commands.last())
            withTimeout(5_000) { controller.state.first { it.busyCommand == null } }

            controller.releaseControl()
            withTimeout(5_000) { controller.state.first { !it.canControl } }
            actions.capture.startVirtualObservation()
            actions.capture.stopVirtualObservation()
            delay(200)
            assertEquals(2, host.commands.size)
        } finally {
            controller.close()
            server.stop()
        }
    }

    @Test
    fun sharedUiEntriesUseSeparatedCapabilityAndSequenceGuards() {
        val sharedRoot = "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory"
        val guide = File("$sharedRoot/ui/screens/ObservatoryGuideScreen.kt").readText()
        assertTrue(guide.contains("state.capabilities.guideControl"))
        assertTrue(guide.contains("state.capabilities.guideSettings"))

        val capture = File("$sharedRoot/ui/screens/ObservatoryCapturePage.kt").readText()
        assertTrue(capture.contains("state.capabilities.virtualObservation"))
        assertTrue(capture.contains("canStartVirtualObservation("))
        assertTrue(capture.contains("onStartVirtualObservation"))
        val previewTools = File("$sharedRoot/ui/components/CameraPreviewTools.kt").readText()
        assertTrue(previewTools.contains("onStartVirtualObservation"))
        assertTrue(previewTools.contains("testTag(\"virtual-start\")"))

        val media = File("$sharedRoot/ui/screens/ObservatoryMediaScreen.kt").readText()
        assertTrue(media.contains("state.capabilities.filesTrash"))

        val equipment = File("$sharedRoot/ui/screens/ObservatoryEquipmentScreen.kt").readText()
        assertTrue(equipment.contains("state.capabilities.cameraEnvironment"))
        assertTrue(equipment.contains("CameraEnvironmentCard("))
        assertTrue(equipment.contains("actions.equipment::setHeaterLevel"))
        assertTrue(equipment.contains("actions.equipment::setFanLevel"))
        val environment = File("$sharedRoot/ui/components/CameraEnvironmentCard.kt").readText()
        assertTrue(environment.contains("camera-environment-heater"))
        assertTrue(environment.contains("camera-environment-fan"))
        assertTrue(environment.contains("enabled = enabled"))

        val starMap = File("$sharedRoot/ui/screens/ObservatoryStarMapScreen.kt").readText()
        assertTrue(starMap.contains("state.canAddTargetToSequence"))
        assertFalse(starMap.contains("state.capabilities.sequenceTargetAdd"))

        val workspace = File("$sharedRoot/remote/shared/RemoteWorkspaceApp.kt").readText()
        assertTrue(workspace.contains("session.canAddTargetToSequence"))

        val sessionModel = File("$sharedRoot/ui/model/ObservatorySession.kt").readText()
        assertTrue(sessionModel.contains("internal fun sequenceAllowsEditing("))
        val actionSource = File("$sharedRoot/remote/shared/RemoteObservatoryActions.kt").readText()
        val addTarget = actionSource
            .substringAfter("override fun addToSequence")
            .substringBefore("val equipment")
        assertTrue(addTarget.contains("guardSequenceAction("))
        assertTrue(addTarget.contains("allowReadOnlyBusy = true"))
        val simpleTargetCommand = actionSource
            .substringAfter("internal fun sequenceAddTargetCommand")
            .substringBefore("internal fun addTargetToAdvancedSequence")
        assertTrue(simpleTargetCommand.contains("sequenceAllowsEditing("))
        val readPointing = actionSource
            .substringAfter("override fun readSequencePointing")
            .substringBefore("override fun readSequenceAltitude")
        val readDocument = actionSource
            .substringAfter("override fun readSequenceDocument")
            .substringBefore("override fun setSequenceMode")
        val readSnippet = actionSource
            .substringAfter("override fun readSequenceSnippet")
            .substringBefore("override fun loadSequenceTemplate")
        for ((label, block) in listOf(
            "readSequencePointing" to readPointing,
            "readSequenceDocument" to readDocument,
            "readSequenceSnippet" to readSnippet
        )) {
            val count = Regex("allowReadOnlyBusy = true").findAll(block).count()
            assertTrue("$label must relax read-only busy in request and response", count >= 2)
        }
        val busyGuard = actionSource
            .substringAfter("fun sequenceBusyBlocks")
            .substringBefore("fun sequenceGuardAllows")
        assertTrue(busyGuard.contains("\"sequence.altitude.get\""))
        assertTrue(busyGuard.contains("\"sequence.document.get\""))
        assertTrue(busyGuard.contains("\"sequence.pointing.get\""))
        val sequencePage = File("$sharedRoot/ui/screens/ObservatorySequenceScreen.kt").readText()
        assertTrue(sequencePage.contains("sequenceAllowsEditing("))
        assertTrue(sequencePage.contains("canAcceptAdvancedSequenceResponse"))
    }
}
