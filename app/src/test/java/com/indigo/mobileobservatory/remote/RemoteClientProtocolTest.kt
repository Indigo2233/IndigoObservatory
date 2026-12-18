package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.mount.MountDirection
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.ServerSocket
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    @Test
    fun fullHostStateHydratesCameraGuideAccessoriesAndCapabilities() = runBlocking {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = JSONObject()
                .put("ok", true)
                .put("role", "control")
                .put("protocol", JSONObject()
                    .put("version", 2)
                    .put("minimumClientVersion", 1)
                    .put("capabilities", JSONArray()
                        .put("camera.pixelFormat")
                        .put("guide.control")
                        .put("files.browse")))
                .put("control", JSONObject().put("held", true).put("isController", true))
                .put("camera", JSONObject()
                    .put("state", "connected")
                    .put("name", "Uranus-C PRO")
                    .put("width", 3840)
                    .put("height", 2160)
                    .put("imagingWidth", 1920)
                    .put("imagingHeight", 1080)
                    .put("exposureUs", 1_000_000.0)
                    .put("gain", 100.0)
                    .put("offset", 120.0)
                    .put("offsetMin", 0.0)
                    .put("offsetMax", 300.0)
                    .put("offsetLabel", "Black level")
                    .put("offsetStep", 5.0)
                    .put("pixelFormat", "BAYER_RG16")
                    .put("supportedPixelFormats", JSONArray().put("BAYER_RG16").put("MONO16"))
                    .put("readoutMode", "HCG")
                    .put("supportedReadoutModes", JSONArray().put("NORMAL").put("HCG"))
                    .put("nativeReadoutModes", JSONArray()
                        .put(JSONObject().put("id", "mode-a").put("displayName", "Mode A")))
                    .put("nativeReadoutModeId", "mode-a")
                    .put("usbBandwidth", 45)
                    .put("usbBandwidthMin", 10)
                    .put("usbBandwidthMax", 90)
                    .put("roiMinWidth", 8).put("roiMinHeight", 8)
                    .put("roiWidthStep", 4).put("roiHeightStep", 4)
                    .put("roiOffsetXStep", 2).put("roiOffsetYStep", 2)
                    .put("roi", JSONObject().put("x", 0).put("y", 0).put("width", 3840).put("height", 2160)))
                .put("guide", JSONObject()
                    .put("connected", true)
                    .put("exposing", true)
                    .put("exposureRequested", true)
                    .put("exposureUs", 1_500_000.0)
                    .put("gain", 20.0)
                    .put("pixelFormat", "MONO16")
                    .put("supportedPixelFormats", JSONArray().put("MONO8").put("MONO16"))
                    .put("calibrationState", "COMPLETE")
                    .put("calibration", JSONObject()
                        .put("eastXPerMs", 0.001).put("eastYPerMs", 0.002)
                        .put("northXPerMs", 0.003).put("northYPerMs", 0.004)
                        .put("pulseMs", 1200)
                        .put("advisories", JSONArray().put("FIT_RESIDUAL")))
                    .put("stars", JSONArray()
                        .put(JSONObject().put("x", 100.5).put("y", 200.5).put("snr", 30.0)))
                    .put("referenceStars", JSONArray()
                        .put(JSONObject().put("x", 100.5).put("y", 200.5).put("snr", 30.0)))
                    .put("primaryStar", JSONObject()
                        .put("x", 100.5).put("y", 200.5).put("snr", 30.0)))
                .put("accessories", JSONObject()
                    .put("filterWheel", JSONObject()
                        .put("connected", true).put("name", "EFW").put("slotCount", 5)
                        .put("position", 2)
                        .put("slotNames", JSONArray().put("L").put("R").put("G").put("B").put("Ha"))
                        .put("moving", false).put("bidirectional", true))
                    .put("cover", JSONObject()
                        .put("connected", true).put("deviceInfo", "Flat Panel")
                        .put("coverState", "OPEN").put("calibratorState", "OFF")
                        .put("brightness", 42).put("maxBrightness", 255))
                    .put("rotator", JSONObject()
                        .put("connected", true).put("deviceInfo", "CAA")
                        .put("angleDegrees", 45.5).put("positionSteps", 910).put("moving", false)
                        .put("stepsPerDegree", 20).put("stepsPerDegreeFromBoard", true)
                        .put("supportsStepConfiguration", true).put("reversed", false)
                        .put("hold", true).put("supportsHold", true))
                    .put("powerBox", JSONObject()
                        .put("connected", true)
                        .put("capabilities", JSONObject()
                            .put("identity", "Gemini").put("firmware", 3)
                            .put("dcOutputs", JSONArray().put(JSONObject()
                                .put("kind", "DC").put("index", 0).put("commandAddress", 2)))
                            .put("usbOutputs", JSONArray())
                            .put("dewHeaters", JSONArray().put(JSONObject()
                                .put("index", 0).put("commandAddress", 10)
                                .put("supportedModes", JSONArray().put("AUTOMATIC"))
                                .put("supportsEnabledSwitch", true)
                                .put("manualOutputMaximum", 100)))
                            .put("hasAmbientSensor", true)
                            .put("hasDeviceTemperatureSensor", true)
                            .put("canControlOutputs", true))
                        .put("telemetry", JSONObject()
                            .put("statusFormat", "EXTENDED")
                            .put("dcOutputs", JSONArray().put(true))
                            .put("usbOutputs", JSONArray())
                            .put("dewHeaters", JSONArray().put(JSONObject()
                                .put("enabled", true).put("mode", "AUTOMATIC").put("outputValue", 55.0)))
                            .put("ambientTemperatureC", 12.5).put("humidityPercent", 40.0))
                        .put("interfaceNames", JSONObject().put("dc:2", "Camera")))
                    .put("environment", JSONObject()
                        .put("heaterSupported", true).put("heaterLevel", 2).put("heaterMaxLevel", 5)
                        .put("fanSupported", true).put("fanLevel", 1).put("fanMaxLevel", 3)))
                .put("capture", JSONObject()
                    .put("targetName", "M42")
                    .put("calibration", JSONObject.NULL)
                    .put("captureFormat", "FITS")
                    .put("recordFormat", "SER"))
                .put("sequence", JSONObject()
                    .put("title", "Mosaic run")
                    .put("raHours", 5.588)
                    .put("decDegrees", -5.391)
                    .put("phase", "paused")
                    .put("framesDone", 2)
                    .put("plannedFrames", 12)
                    .put("mode", "simple")
                    .put("locked", true)
                    .put("requiresSkip", true)
                    .put("positionAngleDeg", 15.5)
                    .put("coolToC", -10.0)
                    .put("slewBefore", true)
                    .put("centerBefore", true)
                    .put("guideBefore", true)
                    .put("autofocusBefore", true)
                    .put("rotateBefore", true)
                    .put("ditherEvery", 3)
                    .put("ditherPixels", 4.5)
                    .put("altitudeEndDeg", 25.0)
                    .put("endStopGuide", true)
                    .put("endWarm", true)
                    .put("endStopTracking", true)
                    .put("endGoHome", true)
                    .put("endCloseCover", true)
                    .put("rows", JSONArray()
                        .put(JSONObject()
                            .put("filterName", "Ha")
                            .put("exposureSeconds", 120.0)
                            .put("gain", 200)
                            .put("count", 4)
                            .put("offset", 25)
                            .put("binX", 2)
                            .put("binY", 3)
                            .put("imageType", "FLAT")
                            .put("enabled", false)))
                    .put("targets", JSONArray()
                        .put(JSONObject()
                            .put("name", "M42")
                            .put("raHours", 5.588)
                            .put("decDegrees", -5.391)
                            .put("positionAngleDeg", 20.0)
                            .put("enabled", false)
                            .put("panelNumber", 1)
                            .put("panelRow", 2)
                            .put("panelColumn", 3)
                            .put("mosaicRows", 2)
                            .put("mosaicColumns", 3)
                            .put("overlapPercent", 20)
                            .put("mosaicPlanName", "Orion")
                            .put("mosaicTraversal", "ROW_MAJOR")
                            .put("mosaicStartCorner", "TOP_LEFT")
                            .put("mosaicCenterRaHours", 5.6)
                            .put("mosaicCenterDecDeg", -5.4))))
                .put("statusMessage", "ready")
                .toString()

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
                client.connect("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
                val state = withTimeout(5_000) {
                    client.state.first { it.phase == RemoteClientPhase.CONNECTED && it.accessories.filterWheel.connected }
                }
                assertEquals(listOf("BAYER_RG16", "MONO16"), state.camera.supportedPixelFormats)
                assertEquals("HCG", state.camera.readoutMode)
                assertEquals(45, state.camera.usbBandwidth)
                assertEquals(4, state.camera.roiWidthStep)
                assertEquals(1920, state.camera.imagingWidth)
                assertEquals(1080, state.camera.imagingHeight)
                assertEquals(120f, state.camera.offset)
                assertEquals(5f, state.camera.offsetStep)
                assertEquals("Black level", state.camera.offsetLabel)
                assertEquals("M42", state.capture.targetName)
                assertEquals("FITS", state.capture.captureFormat)
                assertTrue(state.guide.exposing)
                assertEquals(1_500_000f, state.guide.exposureUs)
                assertEquals("COMPLETE", state.guide.calibrationState)
                assertEquals(1, state.guide.stars.size)
                assertEquals(100.5f, state.guide.primaryStar?.x)
                assertEquals(5, state.accessories.filterWheel.slotCount)
                assertEquals(2, state.accessories.filterWheel.position)
                assertEquals("OPEN", state.accessories.cover.coverState)
                assertEquals(45.5, state.accessories.rotator.angleDegrees, 0.0001)
                assertEquals("Gemini", state.accessories.powerBox.capabilities?.identity)
                assertEquals(55.0, state.accessories.powerBox.telemetry?.dewHeaters?.first()?.outputValue)
                assertEquals(mapOf("dc:2" to "Camera"), state.accessories.powerBox.interfaceNames)
                assertEquals(2, state.accessories.environment.heaterLevel)
                assertTrue(state.capabilities.contains("files.browse"))
                assertTrue(state.sequence.requiresSkip)
                assertEquals("Mosaic run", state.sequence.title)
                assertEquals(15.5, state.sequence.positionAngleDeg, 0.0001)
                assertEquals(-10.0, state.sequence.coolToC ?: 0.0, 0.0001)
                val sequenceRow = state.sequence.rows.single()
                assertEquals("Ha", sequenceRow.filterName)
                assertEquals(25, sequenceRow.offset)
                assertEquals(2, sequenceRow.binX)
                assertEquals(3, sequenceRow.binY)
                assertEquals("FLAT", sequenceRow.imageType)
                val sequenceTarget = state.sequence.targets.single()
                assertEquals("M42", sequenceTarget.name)
                assertEquals(20.0, sequenceTarget.positionAngleDeg, 0.0001)
                assertEquals(3, sequenceTarget.mosaicColumns)
                assertEquals("Orion", sequenceTarget.mosaicPlanName)
            } finally {
                client.close()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun clientListsAndDownloadsHostFilesThroughCache() = runBlocking {
        val root = Files.createTempDirectory("indigo-remote-files").toFile()
        val captures = File(root, "captures").apply { mkdirs() }
        val jpg = File(captures, "JPG/shot-001.jpg").apply {
            parentFile?.mkdirs()
            writeText("jpeg-bytes-0123456789")
        }
        val repository = RemoteFileRepository(captures, null)
        var openCount = 0
        val host = object : RemoteHostPort, RemoteFilePort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = JSONObject()
                .put("ok", true)
                .put("role", context.role.name.lowercase())
                .put("protocol", JSONObject()
                    .put("version", 2)
                    .put("capabilities", JSONArray().put("files.browse")))
                .put("control", JSONObject()
                    .put("held", true)
                    .put("isController", context.control.isController))
                .toString()

            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.accepted("accepted", command.commandId)
            override fun clientsChanged(clients: Int) = Unit
            override fun listRemoteFiles(
                context: RemoteRequestContext,
                scope: String?,
                offset: Int,
                limit: Int,
                query: String?
            ): String = RemoteFileRepository.pageJson(repository.list(scope, offset, limit, query))

            override fun openRemoteFile(context: RemoteRequestContext, id: String): RemoteFileDownload? {
                openCount++
                val entry = repository.find(id) ?: return null
                return RemoteFileDownload(entry.file, RemoteFileRepository.mimeType(entry.kind), entry.name)
            }
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>host</title>"
        )
        server.start(1_000, true)
        val cache = File(root, "cache")
        val client = RemoteClientController(cache)
        try {
            client.connect("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
            withTimeout(5_000) { client.state.first { it.phase == RemoteClientPhase.CONNECTED } }
            client.refreshFileList(fileScope = "captures")
            val listState = withTimeout(5_000) {
                client.fileList.first { it.loaded && !it.loading }
            }
            assertTrue(listState.files.any { it.name == jpg.name })
            val entry = listState.files.first { it.name == jpg.name }
            assertTrue(entry.id.startsWith("f-"))
            assertEquals(jpg.length(), entry.size)

            val first = client.downloadFile(entry)
            assertTrue(first.isSuccess)
            val cached = first.getOrThrow()
            assertEquals("jpeg-bytes-0123456789", cached.readText())
            assertEquals(1, openCount)
            assertEquals(
                RemoteFileTransferPhase.READY,
                client.fileTransfers.value[entry.id]?.phase
            )
            assertNotNull(client.cachedFile(entry))

            val second = client.downloadFile(entry)
            assertTrue(second.isSuccess)
            assertEquals(1, openCount)
            assertEquals(cached.canonicalPath, second.getOrThrow().canonicalPath)
        } finally {
            client.close()
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun manualMoveLeaseRenewsAndStopsThroughClient() = runBlocking {
        val commands = Collections.synchronizedList(mutableListOf<RemoteCommand>())
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = JSONObject()
                .put("ok", true)
                .put("role", context.role.name.lowercase())
                .put("protocol", JSONObject().put("version", 2))
                .put("control", JSONObject().put("held", true).put("isController", true))
                .toString()

            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String {
                commands += command.command
                return RemoteCommandCodec.accepted("accepted", command.commandId)
            }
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
                client.connect("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
                withTimeout(5_000) { client.state.first { it.phase == RemoteClientPhase.CONNECTED } }
                client.startMountManualMove(MountDirection.EAST)
                withTimeout(4_000) {
                    while (true) {
                        val manual = synchronized(commands) { commands.filterIsInstance<RemoteCommand.RenewManualMove>() }
                        if (manual.isNotEmpty()) return@withTimeout
                        delay(50)
                    }
                }
                val snapshot = synchronized(commands) { commands.toList() }
                val start = snapshot.filterIsInstance<RemoteCommand.StartManualMove>().single()
                val renew = snapshot.filterIsInstance<RemoteCommand.RenewManualMove>().first()
                assertEquals(MountDirection.EAST, start.direction)
                assertEquals(start.ownerToken, renew.ownerToken)

                client.stopMountManualMove()
                withTimeout(4_000) {
                    while (true) {
                        val stopped = synchronized(commands) {
                            commands.filterIsInstance<RemoteCommand.StopManualMove>()
                        }
                        if (stopped.isNotEmpty()) return@withTimeout
                        delay(50)
                    }
                }
                val stop = synchronized(commands) {
                    commands.filterIsInstance<RemoteCommand.StopManualMove>().single()
                }
                assertEquals(start.ownerToken, stop.ownerToken)
            } finally {
                client.close()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun commandTransportRetriesWithSameCommandId() = runBlocking {
        val server = ServerSocket(0)
        val receivedIds = Collections.synchronizedList(mutableListOf<String>())
        val worker = Thread {
            try {
                server.accept().use { socket ->
                    readHttpRequestBody(socket.getInputStream())
                    val response = "HTTP/1.1 302 Found\r\n" +
                        "Location: /\r\n" +
                        "Set-Cookie: indigo_remote=test-session; Path=/; HttpOnly; SameSite=Strict\r\n" +
                        "Content-Length: 0\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
                    socket.getOutputStream().flush()
                }
                var responded = false
                val deadline = System.currentTimeMillis() + 5_000
                while (!responded && System.currentTimeMillis() < deadline) {
                    server.soTimeout = 1_500
                    val socket = runCatching { server.accept() }.getOrNull() ?: continue
                    socket.use { connection ->
                        val body = readHttpRequestBody(connection.getInputStream())
                        val commandId = runCatching {
                            JSONObject(body).getString("commandId")
                        }.getOrNull()
                        if (commandId != null) receivedIds += commandId
                        if (receivedIds.size >= 2) {
                            val response = """{"ok":true,"message":"accepted"}"""
                            val bytes = response.toByteArray(Charsets.UTF_8)
                            val head = "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: application/json\r\n" +
                                "Content-Length: ${bytes.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            connection.getOutputStream().write(head.toByteArray(Charsets.UTF_8))
                            connection.getOutputStream().write(bytes)
                            connection.getOutputStream().flush()
                            responded = true
                        }
                    }
                }
            } finally {
                runCatching { server.close() }
            }
        }.apply { isDaemon = true }
        worker.start()
        val session = RemoteClientHttpSession.open(
            "http://127.0.0.1:${server.localPort}/session?token=test-token"
        )
        val message = session.execute(RemoteCommand.CaptureSnapshot)
        worker.join(3_000)
        assertEquals("accepted", message)
        assertTrue(receivedIds.size >= 2)
        assertEquals(1, receivedIds.distinct().size)
    }

    private fun readHttpRequestBody(input: InputStream): String {
        readHttpLine(input) ?: return ""
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readHttpLine(input) ?: break
            if (line.isEmpty()) break
            val separator = line.indexOf(':')
            if (separator > 0) {
                headers[line.substring(0, separator).trim().lowercase()] =
                    line.substring(separator + 1).trim()
            }
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        val bytes = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(bytes, read, length - read)
            if (count < 0) break
            read += count
        }
        return String(bytes, 0, read, Charsets.UTF_8)
    }

    private fun readHttpLine(input: InputStream): String? {
        val line = ByteArrayOutputStream()
        while (true) {
            val value = input.read()
            if (value < 0) return if (line.size() == 0) null else line.toString(Charsets.UTF_8.name())
            if (value == '\n'.code) {
                return line.toString(Charsets.UTF_8.name()).trimEnd('\r')
            }
            line.write(value)
        }
    }
}
