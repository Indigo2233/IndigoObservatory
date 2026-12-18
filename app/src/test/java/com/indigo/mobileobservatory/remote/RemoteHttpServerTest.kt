package com.indigo.mobileobservatory.remote

import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteHttpServerTest {
    @Test
    fun tokenExchangeProtectsStateFramesAndControlCommands() {
        val commands = mutableListOf<RemoteCommandEnvelope>()
        var frameCalls = 0
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2))
                    .put("clients", clients)
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? {
                frameCalls += 1
                return EncodedRemoteFrame(
                    7,
                    1_000,
                    byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte())
                )
            }

            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String {
                commands += command
                return RemoteCommandCodec.accepted("accepted", command.commandId)
            }

            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>remote</title>"
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val unauthorized = request("$base/api/v1/state")
            assertEquals(401, unauthorized.first)

            val session = request("$base/session?token=control-token", followRedirects = false)
            assertTrue(session.first in 300..399)
            val cookie = session.second["Set-Cookie"]?.singleOrNull()
            assertNotNull(cookie)
            assertTrue(cookie!!.contains("HttpOnly"))
            assertTrue(cookie.contains("SameSite=Strict"))
            val sessionId = cookie.substringAfter("indigo_remote=").substringBefore(';')

            // Opening a control link only grants claim eligibility.
            val passiveState = request("$base/api/v1/state", cookie = cookie)
            assertEquals(200, passiveState.first)
            val passiveJson = JSONObject(passiveState.second.body)
            assertEquals("control", passiveJson.getString("role"))
            assertFalse(passiveJson.getJSONObject("control").getBoolean("isController"))
            assertFalse(passiveJson.getJSONObject("control").getBoolean("held"))
            assertFalse(passiveState.second.body.contains(sessionId))

            val passiveCommand = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = """{"commandId":"capture-test-0000","type":"capture.snapshot"}"""
            )
            assertEquals(409, passiveCommand.first)
            assertTrue(commands.isEmpty())

            // Viewers may load the approved main/stack channels, not the guide channel.
            val viewerMain = request("$base/api/v1/frame/main.jpg", cookie = cookie)
            assertEquals(200, viewerMain.first)
            assertEquals("image/jpeg", viewerMain.second["Content-Type"]?.singleOrNull())
            assertEquals(1, frameCalls)
            assertEquals(403, request("$base/api/v1/frame/guide.jpg", cookie = cookie).first)
            assertEquals(1, frameCalls)

            val claim = controlRequest(
                "$base/api/v1/control", cookie, "tab-a", "claim"
            )
            assertEquals(200, claim.first)
            val claimJson = JSONObject(claim.second.body)
            assertTrue(claimJson.getBoolean("ok"))
            val credential = claimJson.getString("credential")
            assertTrue(credential.startsWith("ctl-"))
            assertTrue(claimJson.getJSONObject("control").getBoolean("isController"))
            val epoch = claimJson.getJSONObject("control").getLong("epoch")
            assertTrue(epoch > 0L)

            // Another tab sharing the same browser cookie cannot reuse that
            // session to obtain a second control instance.
            val siblingTab = controlRequest("$base/api/v1/control", cookie, "tab-a2", "claim")
            assertEquals(409, siblingTab.first)
            assertFalse(JSONObject(siblingTab.second.body).getBoolean("ok"))

            val activeState = request(
                "$base/api/v1/state",
                cookie = cookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, activeState.first)
            val activeJson = JSONObject(activeState.second.body)
            assertTrue(activeJson.getJSONObject("control").getBoolean("isController"))
            assertEquals(epoch, activeJson.getJSONObject("control").getLong("epoch"))
            assertFalse(activeState.second.body.contains(sessionId))

            val guide = request(
                "$base/api/v1/frame/guide.jpg",
                cookie = cookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, guide.first)
            assertEquals(2, frameCalls)

            val commandBody = """{"commandId":"capture-test-0001","type":"capture.snapshot"}"""
            val command = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = commandBody,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, command.first)
            assertEquals(listOf(RemoteCommand.CaptureSnapshot), commands.map(RemoteCommandEnvelope::command))
            assertEquals("false", command.second["X-Indigo-Command-Replayed"]?.singleOrNull())

            val replay = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = commandBody,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, replay.first)
            assertEquals("true", replay.second["X-Indigo-Command-Replayed"]?.singleOrNull())
            assertEquals(1, commands.size)

            val conflictingReplay = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = """{"commandId":"capture-test-0001","type":"mount.stop"}""",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(409, conflictingReplay.first)
            assertEquals(1, commands.size)

            // A second control-eligible session stays read-only until it takes over explicitly.
            val secondSession = request("$base/session?token=control-token&client=android", followRedirects = false)
            val secondCookie = secondSession.second["Set-Cookie"]?.singleOrNull()
            assertNotNull(secondCookie)
            val secondClaim = controlRequest(
                "$base/api/v1/control", secondCookie!!, "tab-b", "claim"
            )
            assertEquals(409, secondClaim.first)
            val secondClaimJson = JSONObject(secondClaim.second.body)
            assertFalse(secondClaimJson.getBoolean("ok"))
            assertTrue(secondClaimJson.getJSONObject("control").getBoolean("held"))
            assertFalse(secondClaimJson.getJSONObject("control").getBoolean("isController"))

            val secondState = request("$base/api/v1/state", cookie = secondCookie)
            assertEquals(200, secondState.first)
            val secondStateJson = JSONObject(secondState.second.body)
            assertFalse(secondStateJson.getJSONObject("control").getBoolean("isController"))
            assertTrue(secondStateJson.getJSONObject("control").getBoolean("held"))
            val blocked = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = secondCookie,
                body = """{"commandId":"capture-test-0002","type":"capture.snapshot"}"""
            )
            assertEquals(409, blocked.first)
            assertEquals(1, commands.size)

            val takeover = controlRequest(
                "$base/api/v1/control", secondCookie, "tab-b", "takeover"
            )
            assertEquals(200, takeover.first)
            val takeoverJson = JSONObject(takeover.second.body)
            val secondCredential = takeoverJson.getString("credential")
            assertTrue(takeoverJson.getJSONObject("control").getLong("epoch") > epoch)

            // The old in-memory credential and epoch are no longer accepted.
            val staleCommand = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = cookie,
                body = """{"commandId":"capture-test-0003","type":"capture.snapshot"}""",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(409, staleCommand.first)
            assertEquals(1, commands.size)
            val staleState = request(
                "$base/api/v1/state",
                cookie = cookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            val staleStateJson = JSONObject(staleState.second.body)
            assertFalse(staleStateJson.getJSONObject("control").getBoolean("isController"))
            assertTrue(staleStateJson.getJSONObject("control").getBoolean("held"))

            val takeoverCommand = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = secondCookie,
                body = """{"commandId":"capture-test-0004","type":"capture.snapshot"}""",
                headers = mapOf("X-Indigo-Control" to secondCredential)
            )
            assertEquals(200, takeoverCommand.first)
            assertEquals(2, commands.size)

            val heartbeat = controlRequest(
                "$base/api/v1/control",
                secondCookie,
                "tab-b",
                "heartbeat",
                credential = secondCredential
            )
            assertEquals(200, heartbeat.first)
            assertTrue(JSONObject(heartbeat.second.body).getJSONObject("control").getBoolean("isController"))

            val release = controlRequest(
                "$base/api/v1/control",
                secondCookie,
                "tab-b",
                "release",
                credential = secondCredential
            )
            assertEquals(200, release.first)
            assertFalse(JSONObject(release.second.body).getJSONObject("control").getBoolean("held"))
            val afterRelease = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = secondCookie,
                body = """{"commandId":"capture-test-0005","type":"capture.snapshot"}""",
                headers = mapOf("X-Indigo-Control" to secondCredential)
            )
            assertEquals(409, afterRelease.first)

            val viewerSession = request("$base/session?token=view-token", followRedirects = false)
            assertTrue(viewerSession.first in 300..399)
            val viewerCookie = viewerSession.second["Set-Cookie"]?.singleOrNull()
            assertNotNull(viewerCookie)
            val viewerState = request("$base/api/v1/state", cookie = viewerCookie)
            assertEquals(200, viewerState.first)
            assertEquals("view", JSONObject(viewerState.second.body).getString("role"))
            assertEquals(
                403,
                request("$base/api/v1/frame/guide.jpg", cookie = viewerCookie).first
            )
            val viewerCommand = request(
                "$base/api/v1/command",
                method = "POST",
                cookie = viewerCookie,
                body = """{"commandId":"viewer-command-0001","type":"capture.snapshot"}"""
            )
            assertEquals(403, viewerCommand.first)
            assertEquals(
                403,
                controlRequest("$base/api/v1/control", viewerCookie!!, "viewer", "claim").first
            )
        } finally {
            server.stop()
        }
    }

    @Test
    fun fileUploadRequiresControllerAndBinaryContentType() {
        var called = false
        var received = ""
        val host = object : RemoteHostPort, RemoteMediaImportPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.accepted("accepted", command.commandId)
            override fun clientsChanged(clients: Int) = Unit
            override fun importRemoteMedia(
                context: RemoteRequestContext,
                name: String,
                mime: String?,
                length: Long,
                input: java.io.InputStream
            ): RemoteImportResult {
                called = true
                val bytes = ByteArray(length.toInt())
                var offset = 0
                while (offset < bytes.size) {
                    val read = input.read(bytes, offset, bytes.size - offset)
                    if (read < 0) break
                    offset += read
                }
                received = bytes.copyOf(offset).toString(Charsets.UTF_8)
                return RemoteImportResult(
                    200,
                    JSONObject().put("ok", true).put("name", name).put("size", length).toString()
                )
            }
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>remote</title>"
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val viewCookie = request("$base/session?token=view-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val controlCookie = request("$base/session?token=control-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val credential = claimCredential(base, controlCookie, "upload-tab")

            val viewer = request(
                "$base/api/v1/files/import?name=photo.jpg",
                method = "POST",
                cookie = viewCookie,
                body = "hello",
                contentType = "application/octet-stream"
            )
            assertEquals(403, viewer.first)
            assertFalse(called)

            val unclaimed = request(
                "$base/api/v1/files/import?name=photo.jpg",
                method = "POST",
                cookie = controlCookie,
                body = "hello",
                contentType = "application/octet-stream"
            )
            assertEquals(409, unclaimed.first)
            assertFalse(called)

            val wrongType = request(
                "$base/api/v1/files/import?name=photo.jpg",
                method = "POST",
                cookie = controlCookie,
                body = "hello",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(400, wrongType.first)
            assertFalse(called)

            val uploaded = request(
                "$base/api/v1/files/import?name=photo.jpg",
                method = "POST",
                cookie = controlCookie,
                body = "hello",
                contentType = "application/octet-stream",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, uploaded.first)
            assertTrue(called)
            assertEquals("hello", received)
        } finally {
            server.stop()
        }
    }

    @Test
    fun fileListDownloadTicketAndDirectAccessRequireActiveController() {
        val root = Files.createTempDirectory("indigo-http-files").toFile()
        val captures = File(root, "captures").apply { mkdirs() }
        File(captures, "JPG/shot.jpg").apply {
            parentFile?.mkdirs()
            writeText("file-content")
        }
        val repository = RemoteFileRepository(captures, null)
        val host = object : RemoteHostPort, RemoteFilePort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject().put("version", 2))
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
                val entry = repository.find(id) ?: return null
                return RemoteFileDownload(entry.file, RemoteFileRepository.mimeType(entry.kind), entry.name)
            }
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>remote</title>"
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val controlCookie = request("$base/session?token=control-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val secondControlCookie = request("$base/session?token=control-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val viewCookie = request("$base/session?token=view-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            assertTrue(controlCookie.startsWith("indigo_remote="))
            assertTrue(secondControlCookie.startsWith("indigo_remote="))
            assertTrue(viewCookie.startsWith("indigo_remote="))
            val credential = claimCredential(base, controlCookie, "files-tab")
            assertEquals(
                409,
                controlRequest("$base/api/v1/control", secondControlCookie, "other-tab", "claim").first
            )

            assertEquals(403, request("$base/api/v1/files", cookie = viewCookie).first)
            assertEquals(409, request("$base/api/v1/files", cookie = controlCookie).first)
            val listing = request(
                "$base/api/v1/files?scope=captures",
                cookie = controlCookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, listing.first)
            val rootJson = JSONObject(listing.second.body)
            val entry = rootJson.getJSONArray("files").getJSONObject(0)
            val id = entry.getString("id")
            assertTrue(id.startsWith("f-"))
            assertEquals("shot.jpg", entry.getString("name"))
            assertFalse(listing.second.body.contains(captures.absolutePath.replace("\\", "\\\\")))

            assertEquals(403, request("$base/api/v1/files/$id", cookie = viewCookie).first)
            assertEquals(409, request("$base/api/v1/files/$id", cookie = secondControlCookie).first)
            assertEquals(409, request("$base/api/v1/files/$id", cookie = controlCookie).first)
            val download = request(
                "$base/api/v1/files/$id",
                cookie = controlCookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, download.first)
            assertEquals("file-content", download.second.body)
            assertTrue(download.second["Content-Disposition"]!!.single().contains("shot.jpg"))
            assertTrue(download.second["Content-Disposition"]!!.single().contains("attachment"))

            // Browser anchors cannot add a control header: issue a single-use ticket instead.
            val ticketDenied = request(
                "$base/api/v1/files/$id/ticket",
                method = "POST",
                cookie = controlCookie,
                body = "{}"
            )
            assertEquals(409, ticketDenied.first)
            val ticketResponse = request(
                "$base/api/v1/files/$id/ticket",
                method = "POST",
                cookie = controlCookie,
                body = "{}",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, ticketResponse.first)
            val ticketUrl = JSONObject(ticketResponse.second.body).getString("url")
            assertFalse(ticketUrl.contains(credential))
            val ticketDownload = request("$base$ticketUrl", cookie = controlCookie)
            assertEquals(200, ticketDownload.first)
            assertEquals("file-content", ticketDownload.second.body)
            assertEquals(409, request("$base$ticketUrl", cookie = controlCookie).first)
            assertEquals(
                409,
                request("$base$ticketUrl", cookie = secondControlCookie).first
            )

            val unknownTicket = request(
                "$base/api/v1/files/f-000000000000000000000000/ticket",
                method = "POST",
                cookie = controlCookie,
                body = "{}",
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(404, unknownTicket.first)
            assertEquals(
                404,
                request(
                    "$base/api/v1/files/f-000000000000000000000000",
                    cookie = controlCookie,
                    headers = mapOf("X-Indigo-Control" to credential)
                ).first
            )
        } finally {
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun publicStatusProjectionHidesPrivateTelemetryAndGuideChannel() {
        var frameCalls = 0
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                JSONObject()
                    .put("ok", true)
                    .put("serverTime", "2026-12-19T12:00:00Z")
                    .put("role", context.role.name.lowercase())
                    .put("protocol", JSONObject()
                        .put("version", 2)
                        .put("minimumClientVersion", 2)
                        .put("capabilities", JSONArray().put("camera.gain").put("files.browse")))
                    .put("client", JSONObject()
                        .put("id", context.sessionId)
                        .put("kind", context.clientKind.name.lowercase()))
                    .put("control", JSONObject()
                        .put("held", context.control.held)
                        .put("isController", context.control.isController))
                    .put("statusMessage", "SECRET-STATUS-MESSAGE")
                    .put("host", JSONObject()
                        .put("phase", "RUNNING")
                        .put("clients", clients)
                        .put("useHotspot", true)
                        .put("hotspotSsid", "SECRET-SSID")
                        .put("addresses", JSONArray().put("10.1.2.3"))
                        .put("message", "SECRET-HOST-MESSAGE")
                        .put("virtualObservation", false)
                        .put("virtualPoleEastDeg", 1.23)
                        .put("polarSolve", JSONObject()
                            .put("status", "READY")
                            .put("message", "SECRET-POLAR")
                            .put("matchedStars", 12)
                            .put("raDeg", 10.0)
                            .put("decDeg", 20.0))
                        .put("plateSolve", JSONObject()
                            .put("status", "READY")
                            .put("message", "SECRET-PLATE")
                            .put("raHms", "SECRET-RA"))
                        .put("solarScan", JSONObject()
                            .put("phase", "IDLE")
                            .put("lastManualTrialFileId", "f-secret")
                            .put("lastManualTrialName", "SECRET-SER"))
                        .put("solarScanSummary", "SECRET-SOLAR"))
                    .put("power", JSONObject()
                        .put("batteryPercent", 80)
                        .put("externalPower", true)
                        .put("batteryOptimized", true)
                        .put("thermalStatus", 1)
                        .put("imageFps", 2.0))
                    .put("camera", JSONObject()
                        .put("state", "Connected")
                        .put("name", "ASI585MC")
                        .put("serialNumber", "SECRET-SERIAL")
                        .put("sensorName", "SECRET-SENSOR")
                        .put("exposureUs", 1_000_000.0)
                        .put("gain", 120.0)
                        .put("gainLabel", "Gain")
                        .put("binning", 1)
                        .put("imagingWidth", 3840)
                        .put("imagingHeight", 2160)
                        .put("coolerOn", true)
                        .put("targetTempTenths", 20)
                        .put("sensorTemperatureC", 12.0)
                        .put("supportedPixelFormats", JSONArray().put("SECRET-FORMAT"))
                        .put("nativeReadoutModes", JSONArray().put(JSONObject().put("id", "SECRET-READOUT")))
                        .put("usbBandwidth", 80)
                        .put("roi", JSONObject().put("x", 10).put("y", 20).put("width", 100).put("height", 200)))
                    .put("mount", JSONObject()
                        .put("state", "Connected")
                        .put("motion", "idle")
                        .put("trackingEnabled", true)
                        .put("raHours", 5.5)
                        .put("decDegrees", -5.0)
                        .put("site", JSONObject()
                            .put("latitudeDeg", 31.123456)
                            .put("longitudeDeg", 121.654321))
                        .put("host", "10.0.0.9")
                        .put("port", "4030")
                        .put("protocol", "SECRET-PROTOCOL")
                        .put("precisionGoto", JSONObject().put("phase", "RUNNING")))
                    .put("focuser", JSONObject().put("connected", true).put("position", 1234))
                    .put("guide", JSONObject()
                        .put("connected", true)
                        .put("running", true)
                        .put("locked", true)
                        .put("status", "Guiding")
                        .put("totalRmsPx", 0.43)
                        .put("raRmsPx", 0.3)
                        .put("calibrationSteps", 12)
                        .put("algorithm", "HYSTERESIS")
                        .put("primaryStar", JSONObject().put("x", 100).put("y", 100))
                        .put("stars", JSONArray().put(JSONObject().put("x", 100).put("y", 100))))
                    .put("sequence", JSONObject()
                        .put("phase", "running")
                        .put("framesDone", 2)
                        .put("plannedFrames", 5)
                        .put("title", "SECRET-TARGET")
                        .put("raHours", 5.5)
                        .put("decDegrees", -5.0)
                        .put("templates", JSONArray().put("SECRET-TEMPLATE"))
                        .put("savedTargets", JSONArray().put("SECRET-SAVED"))
                        .put("rows", JSONArray().put(JSONObject().put("gain", 100))))
                    .put("stack", JSONObject()
                        .put("phase", "running")
                        .put("target", "SECRET-STACK-TARGET")
                        .put("received", 10)
                        .put("accepted", 9)
                        .put("rejected", 1)
                        .put("dropped", 0)
                        .put("stars", 42)
                        .put("rmsPixels", 0.7))
                    .put("capture", JSONObject()
                        .put("targetName", "SECRET-CAPTURE-TARGET")
                        .put("calibration", "SECRET-CALIBRATION")
                        .put("captureFormat", "FITS")
                        .put("recordFormat", "SER"))
                    .put("recording", JSONObject()
                        .put("active", false)
                        .put("format", "MP4")
                        .put("frameCount", 100)
                        .put("bytes", 12_345L))
                    .put("frames", JSONObject()
                        .put("main", 11)
                        .put("stack", 12)
                        .put("guide", 13)
                        .put("preferred", "stack"))
                    .put("solveCapture", JSONObject()
                        .put("sequence", 3)
                        .put("status", "READY")
                        .put("fileId", "f-secret")
                        .put("name", "SECRET.fit"))
                    .put("devices", JSONObject()
                        .put("mainCameras", JSONArray().put(JSONObject().put("serialNumber", "SECRET-SERIAL")))
                        .put("guideCameras", JSONArray())
                        .put("accessories", JSONArray()))
                    .put("accessories", JSONObject()
                        .put("filterWheel", JSONObject()
                            .put("connected", true)
                            .put("position", 2)
                            .put("slotNames", JSONArray().put("SECRET-L").put("SECRET-R")))
                        .put("cover", JSONObject()
                            .put("connected", true)
                            .put("coverState", "OPEN")
                            .put("brightness", 200))
                        .put("rotator", JSONObject()
                            .put("connected", true)
                            .put("angleDegrees", 45.5))
                        .put("powerBox", JSONObject()
                            .put("connected", true)
                            .put("inputVoltageV", 12.1)
                            .put("ambientTemperatureC", 22.2)))
                    .toString()

            override fun frame(kind: String): EncodedRemoteFrame? {
                frameCalls += 1
                return EncodedRemoteFrame(11, 1_000, byteArrayOf(0xff.toByte(), 0xd8.toByte()))
            }

            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.accepted("accepted", command.commandId)
            override fun clientsChanged(clients: Int) = Unit
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>remote</title>"
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val viewerSessionCookie = request("$base/session?token=view-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val viewerId = viewerSessionCookie.substringAfter("indigo_remote=").substringBefore(';')
            val viewer = request("$base/api/v1/state", cookie = viewerSessionCookie)
            assertEquals(200, viewer.first)
            val viewerBody = viewer.second.body
            listOf(
                "SECRET", "31.123456", "121.654321", "10.1.2.3", "10.0.0.9", "4030",
                "f-secret", viewerId
            ).forEach { secret ->
                assertFalse("viewer response leaked $secret", viewerBody.contains(secret))
            }
            val viewerJson = JSONObject(viewerBody)
            assertEquals("view", viewerJson.getString("role"))
            assertFalse(viewerJson.getJSONObject("control").getBoolean("isController"))
            assertEquals(11L, viewerJson.getJSONObject("frames").getLong("main"))
            assertEquals(12L, viewerJson.getJSONObject("frames").getLong("stack"))
            assertEquals(0L, viewerJson.getJSONObject("frames").getLong("guide"))
            assertEquals("stack", viewerJson.getJSONObject("frames").getString("preferred"))
            assertFalse(viewerJson.getJSONObject("camera").has("serialNumber"))
            assertFalse(viewerJson.getJSONObject("camera").has("nativeReadoutModes"))
            assertFalse(viewerJson.getJSONObject("mount").has("site"))
            assertFalse(viewerJson.getJSONObject("guide").has("totalRmsPx"))
            assertFalse(viewerJson.getJSONObject("guide").has("stars"))
            assertFalse(viewerJson.getJSONObject("sequence").has("title"))
            assertFalse(viewerJson.getJSONObject("sequence").has("templates"))
            assertFalse(viewerJson.getJSONObject("stack").has("target"))
            assertFalse(viewerJson.getJSONObject("capture").has("targetName"))
            assertEquals(0, viewerJson.getJSONObject("devices").length())
            val wheel = viewerJson.getJSONObject("accessories").getJSONObject("filterWheel")
            assertTrue(wheel.getBoolean("connected"))
            assertFalse(wheel.has("slotNames"))
            assertFalse(wheel.has("position"))
            assertEquals(403, request("$base/api/v1/frame/guide.jpg", cookie = viewerSessionCookie).first)
            val stackFrame = request("$base/api/v1/frame/stack.jpg", cookie = viewerSessionCookie)
            assertEquals(200, stackFrame.first)
            assertEquals(1, frameCalls)

            // A control-eligible session without a lease receives the same public view.
            val controlCookie = request("$base/session?token=control-token", followRedirects = false)
                .second["Set-Cookie"]!!.singleOrNull().orEmpty()
            val passiveControlId = controlCookie.substringAfter("indigo_remote=").substringBefore(';')
            val passive = request("$base/api/v1/state", cookie = controlCookie)
            assertEquals(200, passive.first)
            val passiveJson = JSONObject(passive.second.body)
            assertEquals("control", passiveJson.getString("role"))
            assertFalse(passiveJson.getJSONObject("control").getBoolean("isController"))
            assertFalse(passive.second.body.contains("SECRET"))
            assertFalse(passive.second.body.contains(passiveControlId))
            assertEquals(403, request("$base/api/v1/frame/guide.jpg", cookie = controlCookie).first)

            val credential = claimCredential(base, controlCookie, "rich-tab")
            val active = request(
                "$base/api/v1/state",
                cookie = controlCookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, active.first)
            val activeBody = active.second.body
            assertTrue(activeBody.contains("SECRET-SERIAL"))
            assertTrue(activeBody.contains("31.123456"))
            assertTrue(activeBody.contains("SECRET-TARGET"))
            assertTrue(activeBody.contains("SECRET-TEMPLATE"))
            assertTrue(activeBody.contains("SECRET-SSID"))
            assertFalse(activeBody.contains(controlCookie.substringAfter("indigo_remote=").substringBefore(';')))
            val activeJson = JSONObject(activeBody)
            assertTrue(activeJson.getJSONObject("control").getBoolean("isController"))
            assertEquals(13L, activeJson.getJSONObject("frames").getLong("guide"))
            val guide = request(
                "$base/api/v1/frame/guide.jpg",
                cookie = controlCookie,
                headers = mapOf("X-Indigo-Control" to credential)
            )
            assertEquals(200, guide.first)
            assertEquals(2, frameCalls)
        } finally {
            server.stop()
        }
    }

    @Test
    fun servesEmbeddedComposeWebAssetsWithSecurityAndCacheHeaders() {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String =
                """{"ok":true,"role":"web"}"""
            override fun frame(kind: String): EncodedRemoteFrame? = null
            override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String =
                RemoteCommandCodec.failure("unused")
            override fun clientsChanged(clients: Int) = Unit
        }
        val assets = mapOf(
            "index.html" to RemoteWebAsset(
                "<!doctype html><script src=\"indigo-remote.js\"></script>".toByteArray(),
                "text/html; charset=utf-8",
                "no-cache"
            ),
            "indigo-remote.js" to RemoteWebAsset(
                "console.log('remote')".toByteArray(),
                "text/javascript; charset=utf-8",
                "no-cache"
            ),
            "4bc6d2024c44f02abfe3.wasm" to RemoteWebAsset(
                byteArrayOf(0x00, 0x61, 0x73, 0x6d),
                "application/wasm",
                "public, max-age=31536000, immutable"
            ),
            "composeResources/font/noto_sans_sc.otf" to RemoteWebAsset(
                byteArrayOf(0x4f, 0x54, 0x54, 0x4f),
                "font/otf",
                "public, max-age=86400"
            )
        )
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<html>legacy</html>",
            webAssets = RemoteWebAssetStore { assets[it] }
        )
        server.start(1_000, true)
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val index = request("$base/")
            assertEquals(200, index.first)
            assertTrue(index.second.body.contains("indigo-remote.js"))
            val csp = index.second["Content-Security-Policy"]?.singleOrNull().orEmpty()
            assertTrue(csp.contains("'wasm-unsafe-eval'"))
            assertTrue(index.second["Cache-Control"]?.singleOrNull() == "no-cache")

            val wasm = request("$base/4bc6d2024c44f02abfe3.wasm")
            assertEquals(200, wasm.first)
            assertEquals("application/wasm", wasm.second["Content-Type"]?.singleOrNull())
            assertEquals("public, max-age=31536000, immutable", wasm.second["Cache-Control"]?.singleOrNull())
            assertEquals("nosniff", wasm.second["X-Content-Type-Options"]?.singleOrNull())

            val font = request("$base/composeResources/font/noto_sans_sc.otf")
            assertEquals(200, font.first)
            assertEquals("font/otf", font.second["Content-Type"]?.singleOrNull())
            assertEquals("public, max-age=86400", font.second["Cache-Control"]?.singleOrNull())

            assertEquals(404, request("$base/missing.wasm").first)
            assertEquals(404, request("$base/remote/compiled/index.html").first)
        } finally {
            server.stop()
        }
    }

    private fun claimCredential(base: String, cookie: String, instance: String): String {
        val claim = controlRequest("$base/api/v1/control", cookie, instance, "claim")
        assertEquals(200, claim.first)
        val json = JSONObject(claim.second.body)
        assertTrue(json.getBoolean("ok"))
        return json.getString("credential")
    }

    private fun controlRequest(
        url: String,
        cookie: String,
        instance: String,
        action: String,
        credential: String? = null
    ): Pair<Int, ResponseData> {
        val headers = mutableMapOf("X-Indigo-Instance" to instance)
        if (credential != null) headers["X-Indigo-Control"] = credential
        return request(
            url,
            method = "POST",
            cookie = cookie,
            body = """{"action":"$action"}""",
            headers = headers
        )
    }

    private fun request(
        url: String,
        method: String = "GET",
        cookie: String? = null,
        body: String? = null,
        contentType: String = "application/json",
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true
    ): Pair<Int, ResponseData> {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = followRedirects
        connection.setRequestProperty("Connection", "close")
        connection.connectTimeout = 3_000
        connection.readTimeout = 3_000
        cookie?.let { connection.setRequestProperty("Cookie", it.substringBefore(';')) }
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", contentType)
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = connection.responseCode
        val responseHeaders = connection.headerFields
        val bytes = (if (code < 400) connection.inputStream else connection.errorStream)
            ?.use { it.readBytes() }
            ?: byteArrayOf()
        connection.disconnect()
        return code to ResponseData(responseHeaders, bytes.toString(Charsets.UTF_8))
    }

    private data class ResponseData(
        val headers: Map<String, List<String>>,
        val body: String
    ) {
        operator fun get(name: String): List<String>? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }
}
