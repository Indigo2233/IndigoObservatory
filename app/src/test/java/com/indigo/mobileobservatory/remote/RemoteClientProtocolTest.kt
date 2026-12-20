package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.media.ExternalMediaImportError
import com.indigo.mobileobservatory.mount.MountDirection
import java.io.ByteArrayInputStream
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
import org.junit.Assert.assertNull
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
                        .put("clients", clients)
                        .put("virtualObservation", true)
                        .put("virtualObservationBusy", false)
                        .put("virtualObservationMessage", "real camera connected")
                        .put("virtualPoleEastDeg", 0.08)
                        .put("virtualPoleUpDeg", 0.06)
                        .put("virtualStarsVisible", false)
                        .put("virtualFailedSolvesRemaining", 2)
                        .put("virtualDecBacklashMs", 3000))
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
                assertTrue(state.host.virtualObservation)
                assertFalse(state.host.virtualObservationBusy)
                assertEquals("real camera connected", state.host.virtualObservationMessage)
                assertEquals(0.08, state.host.virtualPoleEastDeg ?: 0.0, 0.0001)
                assertEquals(0.06, state.host.virtualPoleUpDeg ?: 0.0, 0.0001)
                assertFalse(state.host.virtualStarsVisible)
                assertEquals(2, state.host.virtualFailedSolvesRemaining)
                assertEquals(3000, state.host.virtualDecBacklashMs)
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
    fun nullHostTelemetryFieldsAreNotParsedAsLiteralNull() = runBlocking {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = JSONObject()
                .put("ok", true)
                .put("role", context.role.name.lowercase())
                .put("protocol", JSONObject()
                    .put("version", 2)
                    .put("capabilities", JSONArray().put("files.browse")))
                .put("control", JSONObject()
                    .put("held", true)
                    .put("isController", context.control.isController))
                .put("host", JSONObject()
                    .put("phase", "running")
                    .put("clients", clients)
                    .put("hotspotSsid", JSONObject.NULL)
                    .put("message", JSONObject.NULL)
                    .put("virtualObservation", false)
                    .put("virtualObservationBusy", false)
                    .put("virtualObservationMessage", JSONObject.NULL))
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
        val client = RemoteClientController()
        try {
            client.connect("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
            val state = withTimeout(5_000) {
                client.state.first { it.phase == RemoteClientPhase.CONNECTED }
            }
            assertNull(state.host.hotspotSsid)
            assertNull(state.host.message)
            assertNull(state.host.virtualObservationMessage)
        } finally {
            client.close()
            server.stop()
        }
    }

    @Test
    fun fullHostStateHydratesCameraGuideAccessoriesAndCapabilities() = runBlocking {
        val issuedEpoch = java.util.concurrent.atomic.AtomicLong(-1)
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = JSONObject()
                .also { if (context.control.isController) issuedEpoch.set(context.control.epoch) }
                .put("ok", true)
                .put("role", "control")
                .put("protocol", JSONObject()
                    .put("version", 2)
                    .put("minimumClientVersion", 1)
                    .put("capabilities", JSONArray()
                        .put("camera.pixelFormat")
                        .put("guide.control")
                        .put("files.browse")))
                .put("control", JSONObject().put("held", true).put("isController", true).put("epoch", 42L))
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
                    .put("roi", JSONObject().put("x", 0).put("y", 0).put("width", 3840).put("height", 2160))
                    .put("roiSensorScale", 2)
                    .put("defaults", JSONObject()
                        .put("readoutMode", "HCG")
                        .put("nativeReadoutModeId", "mode-a")
                        .put("gain", 120.0)
                        .put("offset", 120.0)
                        .put("pixelFormat", "BAYER_RG16")
                        .put("includeOverscan", true))
                    .put("autoExposureMode", "CONTINUOUS")
                    .put("awbMode", "ONCE")
                    .put("cfa", "bggr")
                    .put("simulated", true)
                    .put("solarRoiAvailable", true))
                .put("guide", JSONObject()
                    .put("connected", true)
                    .put("exposing", true)
                    .put("exposureRequested", true)
                    .put("exposureUs", 1_500_000.0)
                    .put("gain", 20.0)
                    .put("pixelFormat", "MONO16")
                    .put("supportedPixelFormats", JSONArray().put("MONO8").put("MONO16"))
                    .put("readoutMode", "HCG")
                    .put("supportedReadoutModes", JSONArray().put("NORMAL").put("HCG"))
                    .put("nativeReadoutModes", JSONArray()
                        .put(JSONObject().put("id", "g-mode").put("displayName", "Guide Mode")))
                    .put("nativeReadoutModeId", "g-mode")
                    .put("calibrationSteps", 15)
                    .put("calibrationDistancePx", 30.0)
                    .put("calibrationPulseMs", 900)
                    .put("rateSidereal", 0.75)
                    .put("backlashEnabled", false)
                    .put("focalLengthMm", 180.0)
                    .put("algorithm", "LOW_PASS")
                    .put("decAlgorithm", "HYSTERESIS")
                    .put("raAggressiveness", 0.6)
                    .put("decAggressiveness", 0.8)
                    .put("minMovePx", 0.3)
                    .put("decMinMovePx", 0.25)
                    .put("filterParameters", JSONObject()
                        .put("hysteresis", 0.2).put("slopeWeight", 7.0).put("fastSwitch", false)
                        .put("predictionGain", 0.4).put("periodSeconds", 300.0)
                        .put("estimatePeriod", false).put("exposureFactor", 3.0))
                    .put("decFilterParameters", JSONObject()
                        .put("hysteresis", 0.15).put("slopeWeight", 4.0).put("fastSwitch", true)
                        .put("predictionGain", 0.6).put("periodSeconds", 150.0)
                        .put("estimatePeriod", true).put("exposureFactor", 2.5))
                    .put("multiStarEnabled", false)
                    .put("reverseRa", true)
                    .put("reverseDec", true)
                    .put("geometry", JSONObject()
                        .put("pixelSizeUm", 3.76).put("widthPx", 1920).put("heightPx", 1080)
                        .put("binning", 2).put("deviceId", "guide-device")
                        .put("axisPixelX", 960.0).put("axisPixelY", 540.0).put("axisKnown", true))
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
                .put("mount", JSONObject()
                    .put("state", "connected")
                    .put("motion", "goto")
                    .put("manualDirection", JSONObject.NULL)
                    .put("showsGlobalStop", false)
                    .put("connectionMessage", "SynScan ready")
                    .put("moveStatus", "Target centered")
                    .put("host", "192.168.1.50")
                    .put("port", "4030")
                    .put("transport", "SYNSCAN_WIFI")
                    .put("protocol", "SKYWATCHER")
                    .put("accessMode", "READ_ONLY")
                    .put("synScanHost", "192.168.1.40")
                    .put("synScanPort", "11880")
                    .put("skyWatcherMode", "ALTAZ")
                    .put("usbDeviceId", 12)
                    .put("baudRate", "115200")
                    .put("bluetoothAddress", "AA:BB:CC:DD:EE:FF")
                    .put("detectedInfo", "SynScan Wi-Fi")
                    .put("timeEpochMillis", 1_700_000_000_000L)
                    .put("usbDevices", JSONArray().put(JSONObject()
                        .put("deviceId", 12).put("label", "USB-Serial")
                        .put("vendorId", 1).put("productId", 2)))
                    .put("bluetoothDevices", JSONArray().put(JSONObject()
                        .put("address", "AA:BB:CC:DD:EE:FF").put("label", "EQ6-R")))
                    .put("precisionGoto", JSONObject()
                        .put("phase", "CORRECTING")
                        .put("targetName", "M31")
                        .put("iteration", 2)
                        .put("maxIterations", 5)
                        .put("errorArcmin", 0.8)
                        .put("solvedRaHours", 0.71)
                        .put("solvedDecDeg", 41.26)
                        .put("message", "Centering"))
                    .put("capabilities", JSONObject()
                        .put("readCoordinates", true).put("goto", true).put("sync", true)
                        .put("tracking", true).put("manualMove", true).put("home", true)
                        .put("setHome", true).put("readSite", true).put("writeSite", true)
                        .put("readTime", true).put("writeTime", true)
                        .put("siteUsesLocalConfiguration", true)))
                .put("focuser", JSONObject()
                    .put("connected", true)
                    .put("defaults", JSONObject()
                        .put("fineStep", 10).put("coarseStep", 50).put("maxStep", 2000)
                        .put("direction", 1).put("backlashSteps", 15).put("backlashDirection", 1)))
                .put("accessories", JSONObject()
                    .put("filterWheel", JSONObject()
                        .put("connected", true).put("name", "EFW").put("slotCount", 5)
                        .put("position", 2)
                        .put("slotNames", JSONArray().put("L").put("R").put("G").put("B").put("Ha"))
                        .put("moving", false).put("bidirectional", true))
                    .put("cover", JSONObject()
                        .put("connected", true).put("deviceInfo", "Flat Panel")
                        .put("coverState", "OPEN").put("calibratorState", "OFF")
                        .put("brightness", 42).put("maxBrightness", 255)
                        .put("defaults", JSONObject()
                            .put("openAngle", 180).put("closedAngle", 0)
                            .put("workingAngle", 180).put("brightness", 64)))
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
                            .put("mosaicCenterDecDeg", -5.4)))
                    .put("templates", JSONArray().put("M42 Plan"))
                    .put("setTemplates", JSONArray().put("Host Set"))
                    .put("savedTargets", JSONArray().put("Orion")))
                .put("devices", JSONObject()
                    .put("mainCameras", JSONArray().put(JSONObject()
                        .put("index", 0)
                        .put("name", "Uranus-C PRO")
                        .put("serialNumber", "SN-MAIN-1")
                        .put("brand", "ZWO")))
                    .put("guideCameras", JSONArray().put(JSONObject()
                        .put("index", 1)
                        .put("name", "Guide Camera")
                        .put("serialNumber", "SN-GUIDE-1")
                        .put("brand", "TOUPCAM")))
                    .put("accessories", JSONArray()
                        .put(JSONObject()
                            .put("name", "EFW")
                            .put("type", "FILTER_WHEEL")
                            .put("usbDeviceId", 42)
                            .put("serialRoles", JSONArray().put("FOCUSER"))
                            .put("probing", false))
                        .put(JSONObject()
                            .put("name", "Serial Box")
                            .put("type", "SERIAL_DEVICE")
                            .put("usbDeviceId", 43)
                            .put("serialRoles", JSONObject.NULL)
                            .put("probing", true))))
                .put("recording", JSONObject()
                    .put("active", true)
                    .put("finalizing", false)
                    .put("format", "SER")
                    .put("limitType", "FRAMES")
                    .put("limitValue", 500)
                    .put("frameCount", 12)
                    .put("durationMs", 3_500L)
                    .put("bytes", 1_024_000L))
                .put("autofocus", JSONObject()
                    .put("phase", "SWEEP")
                    .put("samples", JSONArray().put(JSONObject()
                        .put("position", 1500)
                        .put("hfr", 2.5)
                        .put("uncertainty", 0.05)
                        .put("stars", 40)))
                    .put("baseline", JSONObject()
                        .put("hfr", 2.8)
                        .put("uncertainty", 0.06)
                        .put("stars", 38))
                    .put("fit", JSONObject()
                        .put("center", 1450.0)
                        .put("scale", 100.0)
                        .put("a", 0.2)
                        .put("b", -0.1)
                        .put("c", 2.4))
                    .put("target", 1460)
                    .put("validation", JSONObject()
                        .put("hfr", 2.4)
                        .put("uncertainty", 0.04)
                        .put("stars", 42))
                    .put("sampledPositions", 4)
                    .put("plannedPositions", 9)
                    .put("positionRestored", false)
                    .put("issue", JSONObject.NULL)
                    .put("detail", "sweep"))
                .put("planetTracking", JSONObject()
                    .put("mode", "CONTINUOUS")
                    .put("fraction", 0.5)
                    .put("phase", "READY")
                    .put("width", 1920)
                    .put("height", 1080)
                    .put("target", JSONObject()
                        .put("x", 960.0).put("y", 540.0).put("radius", 12.0)
                        .put("halfWidth", 14.0).put("halfHeight", 13.0))
                    .put("crop", JSONObject()
                        .put("x", 480).put("y", 270).put("width", 960).put("height", 540))
                    .put("detail", "tracking")
                    .put("diagnostics", JSONObject()
                        .put("axis", "WEST").put("step", 2)
                        .put("destination", JSONObject().put("x", 30.0).put("y", -12.0))
                        .put("corrections", 3).put("beforePx", 4.5).put("afterPx", 0.8))
                    .put("detectionIntervalMs", 100)
                    .put("outputBin", 2)
                    .put("hasFreshMountTarget", true)
                    .put("mountAvailable", true))
                .put("solveCapture", JSONObject()
                    .put("sequence", 5L)
                    .put("status", "READY")
                    .put("message", JSONObject.NULL)
                    .put("fileId", "t-abc123")
                    .put("name", "solve.fits")
                    .put("kind", "FITS")
                    .put("size", 12_345L)
                    .put("modifiedMs", 1_700_000_000_000L))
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
                assertEquals(listOf("M42 Plan"), state.sequence.templates)
                assertEquals(listOf("Host Set"), state.sequence.setTemplates)
                assertEquals(listOf("Orion"), state.sequence.savedTargets)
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
                val mainCamera = state.devices.mainCameras.single()
                assertEquals(0, mainCamera.index)
                assertEquals("SN-MAIN-1", mainCamera.serialNumber)
                assertEquals("ZWO", mainCamera.brand)
                val guideCamera = state.devices.guideCameras.single()
                assertEquals("SN-GUIDE-1", guideCamera.serialNumber)
                val filterDevice = state.devices.accessories.first { it.name == "EFW" }
                assertEquals("FILTER_WHEEL", filterDevice.type)
                assertEquals(42, filterDevice.usbDeviceId)
                assertEquals(listOf("FOCUSER"), filterDevice.serialRoles)
                assertFalse(filterDevice.probing)
                val serialDevice = state.devices.accessories.first { it.name == "Serial Box" }
                assertTrue(serialDevice.serialRoles == null)
                assertTrue(serialDevice.probing)
                assertEquals("CONTINUOUS", state.camera.autoExposureMode)
                assertEquals("ONCE", state.camera.awbMode)
                assertEquals("BGGR", state.camera.cfa)
                assertTrue(state.camera.simulated)
                assertTrue(state.camera.solarRoiAvailable)
                assertTrue(state.recording.active)
                assertEquals("SER", state.recording.format)
                assertEquals("FRAMES", state.recording.limitType)
                assertEquals(500, state.recording.limitValue)
                assertEquals(12, state.recording.frameCount)
                assertEquals(3_500L, state.recording.durationMs)
                assertEquals(1_024_000L, state.recording.bytes)
                assertEquals("SWEEP", state.autofocus.phase)
                val afSample = state.autofocus.samples.single()
                assertEquals(1500, afSample.position)
                assertEquals(2.5, afSample.hfr, 0.0001)
                assertEquals(40, afSample.stars)
                assertEquals(2.8, state.autofocus.baseline?.hfr ?: 0.0, 0.0001)
                assertEquals(0.2, state.autofocus.fit?.a ?: 0.0, 0.0001)
                assertEquals(1460, state.autofocus.target)
                assertEquals(2.4, state.autofocus.validation?.hfr ?: 0.0, 0.0001)
                assertEquals(4, state.autofocus.sampledPositions)
                assertEquals(9, state.autofocus.plannedPositions)
                assertEquals("sweep", state.autofocus.detail)
                assertEquals(2, state.camera.roiSensorScale)
                assertEquals("HCG", state.guide.readoutMode)
                assertEquals(listOf("NORMAL", "HCG"), state.guide.supportedReadoutModes)
                assertEquals("Guide Mode", state.guide.nativeReadoutModes.single().displayName)
                assertEquals("g-mode", state.guide.nativeReadoutModeId)
                assertEquals(15, state.guide.calibrationSteps)
                assertEquals(30f, state.guide.calibrationDistancePx)
                assertEquals(900, state.guide.calibrationPulseMs)
                assertEquals(0.75f, state.guide.rateSidereal)
                assertFalse(state.guide.backlashEnabled)
                assertEquals(180f, state.guide.focalLengthMm)
                assertEquals("LOW_PASS", state.guide.algorithm)
                assertEquals("HYSTERESIS", state.guide.decAlgorithm)
                assertEquals(0.6f, state.guide.raAggressiveness)
                assertEquals(0.8f, state.guide.decAggressiveness)
                assertEquals(0.3f, state.guide.minMovePx)
                assertEquals(0.25f, state.guide.decMinMovePx)
                assertEquals(0.2, state.guide.filterParameters.hysteresis, 0.0001)
                assertFalse(state.guide.filterParameters.fastSwitch)
                assertEquals(2.5, state.guide.decFilterParameters.exposureFactor, 0.0001)
                assertFalse(state.guide.multiStarEnabled)
                assertTrue(state.guide.reverseRa)
                assertTrue(state.guide.reverseDec)
                assertEquals("guide-device", state.guide.geometry?.deviceId)
                assertEquals(1920, state.guide.geometry?.widthPx)
                // The HTTP projection replaces untrusted payload control data with the actual grant.
                assertTrue(issuedEpoch.get() > 0)
                assertEquals(issuedEpoch.get(), state.controlEpoch)
                assertTrue(state.controlEpoch != 42L)
                assertEquals("GOTO", state.mount.motion)
                assertEquals(null, state.mount.manualDirection)
                assertEquals(false, state.mount.showsGlobalStop)
                assertEquals("SynScan ready", state.mount.connectionMessage)
                assertEquals("Target centered", state.mount.moveStatus)
                assertEquals("192.168.1.50", state.mount.host)
                assertEquals("4030", state.mount.port)
                assertEquals("SYNSCAN_WIFI", state.mount.transport)
                assertEquals("SKYWATCHER", state.mount.protocol)
                assertEquals("READ_ONLY", state.mount.accessMode)
                assertEquals("192.168.1.40", state.mount.synScanHost)
                assertEquals("11880", state.mount.synScanPort)
                assertEquals("ALTAZ", state.mount.skyWatcherMode)
                assertEquals(12, state.mount.usbDeviceId)
                assertEquals("115200", state.mount.baudRate)
                assertEquals("AA:BB:CC:DD:EE:FF", state.mount.bluetoothAddress)
                assertEquals("SynScan Wi-Fi", state.mount.detectedInfo)
                assertEquals(1_700_000_000_000L, state.mount.timeEpochMillis)
                assertEquals("USB-Serial", state.mount.usbDevices.single().label)
                assertEquals("EQ6-R", state.mount.bluetoothDevices.single().label)
                assertEquals("CORRECTING", state.mount.precisionGoto.phase)
                assertEquals("M31", state.mount.precisionGoto.targetName)
                assertEquals(2, state.mount.precisionGoto.iteration)
                assertEquals(0.8, state.mount.precisionGoto.errorArcmin ?: 0.0, 0.0001)
                assertEquals(0.71, state.mount.precisionGoto.solvedRaHours ?: 0.0, 0.0001)
                assertEquals(41.26, state.mount.precisionGoto.solvedDecDeg ?: 0.0, 0.0001)
                assertTrue(state.mount.capabilities?.siteUsesLocalConfiguration == true)
                val cameraDefaults = state.camera.defaults
                assertNotNull(cameraDefaults)
                assertEquals("HCG", cameraDefaults!!.readoutMode)
                assertEquals("mode-a", cameraDefaults.nativeReadoutModeId)
                assertEquals(120f, cameraDefaults.gain)
                assertEquals(120f, cameraDefaults.offset)
                assertEquals("BAYER_RG16", cameraDefaults.pixelFormat)
                assertTrue(cameraDefaults.includeOverscan)
                val focuserDefaults = state.focuser.defaults
                assertNotNull(focuserDefaults)
                assertEquals(10, focuserDefaults!!.fineStep)
                assertEquals(50, focuserDefaults.coarseStep)
                assertEquals(2000, focuserDefaults.maxStep)
                assertEquals(1, focuserDefaults.direction)
                assertEquals(15, focuserDefaults.backlashSteps)
                assertEquals(1, focuserDefaults.backlashDirection)
                val coverDefaults = state.accessories.cover.defaults
                assertNotNull(coverDefaults)
                assertEquals(180, coverDefaults!!.openAngle)
                assertEquals(0, coverDefaults.closedAngle)
                assertEquals(180, coverDefaults.workingAngle)
                assertEquals(64, coverDefaults.brightness)
                val planet = state.planetTracking
                assertEquals("CONTINUOUS", planet.mode)
                assertEquals(0.5, planet.fraction, 0.0001)
                assertEquals("READY", planet.phase)
                assertEquals(1920, planet.width)
                assertEquals(1080, planet.height)
                assertEquals(960.0, planet.target?.x ?: 0.0, 0.0001)
                assertEquals(14.0, planet.target?.halfWidth ?: 0.0, 0.0001)
                assertEquals(480, planet.crop?.x)
                assertEquals(960, planet.crop?.width)
                assertEquals("WEST", planet.diagnostics.axis)
                assertEquals(2, planet.diagnostics.step)
                assertEquals(30.0, planet.diagnostics.destination?.x ?: 0.0, 0.0001)
                assertEquals(-12.0, planet.diagnostics.destination?.y ?: 0.0, 0.0001)
                assertEquals(3, planet.diagnostics.corrections)
                assertEquals(4.5, planet.diagnostics.beforePx ?: 0.0, 0.0001)
                assertEquals(0.8, planet.diagnostics.afterPx ?: 0.0, 0.0001)
                assertEquals(100, planet.detectionIntervalMs)
                assertEquals(2, planet.outputBin)
                assertTrue(planet.hasFreshMountTarget)
                assertTrue(planet.mountAvailable)
                assertEquals(5L, state.solveCapture.sequence)
                assertEquals("READY", state.solveCapture.status)
                assertEquals("t-abc123", state.solveCapture.fileId)
                assertEquals("solve.fits", state.solveCapture.name)
                assertEquals("FITS", state.solveCapture.kind)
                assertEquals(12_345L, state.solveCapture.size)
                assertEquals(1_700_000_000_000L, state.solveCapture.modifiedMs)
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
    fun batchDownloadKeepsEverySelectedFileBeyondCacheLimit() = runBlocking {
        val root = Files.createTempDirectory("indigo-remote-batch").toFile()
        val captures = File(root, "captures").apply { mkdirs() }
        val expected = (1..3).map { index ->
            File(captures, "JPG/shot-$index.jpg").apply {
                parentFile?.mkdirs()
                writeText("0123456789")
            }
        }
        listOf(4, 5).forEach { index ->
            File(captures, "JPG/shot-$index.jpg").apply {
                parentFile?.mkdirs()
                writeText("0123456789")
            }
        }
        val repository = RemoteFileRepository(captures, null)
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
        val client = RemoteClientController(cache, maxCacheBytes = 25L)
        try {
            client.connect("http://127.0.0.1:${server.listeningPort}/session?token=control-token")
            withTimeout(5_000) { client.state.first { it.phase == RemoteClientPhase.CONNECTED } }
            client.refreshFileList(fileScope = "captures")
            val listState = withTimeout(5_000) {
                client.fileList.first { it.loaded && !it.loading }
            }
            val entries = listState.files.filter { it.name in expected.map { file -> file.name } }
            assertEquals(3, entries.size)

            val result = client.downloadFiles(entries)
            val downloaded = result.getOrThrow()
            assertEquals(3, downloaded.size)
            assertEquals(30L, downloaded.sumOf { it.length() })
            downloaded.forEach { file ->
                assertTrue(file.isFile)
                assertEquals("0123456789", file.readText())
            }
            val next = listState.files.first { it.name == "shot-4.jpg" }
            assertTrue(client.downloadFile(next).isSuccess)
            downloaded.forEach { assertTrue("Batch cache evicted ${it.name}", it.isFile) }

            client.releaseDownloadedFiles(downloaded)
            val finalEntry = listState.files.first { it.name == "shot-5.jpg" }
            assertTrue(client.downloadFile(finalEntry).isSuccess)
            assertTrue("Released batch files should remain evictable", downloaded.any { !it.isFile })
            entries.forEach { entry ->
                assertEquals(
                    RemoteFileTransferPhase.READY,
                    client.fileTransfers.value[entry.id]?.phase
                )
            }
        } finally {
            client.close()
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test
    fun mediaUploadStreamsBytesAndMapsHostRejectionReason() {
        var received = ByteArray(0)
        var receiverName: String? = null
        var rejectTooLarge = false
        val host = object : RemoteHostPort, RemoteMediaImportPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = JSONObject()
                .put("ok", true)
                .put("role", context.role.name.lowercase())
                .put("protocol", JSONObject().put("version", 2))
                .put("control", JSONObject().put("held", true).put("isController", true))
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
                input: InputStream
            ): RemoteImportResult {
                if (rejectTooLarge) {
                    return RemoteImportResult(
                        400,
                        JSONObject()
                            .put("ok", false)
                            .put("reason", ExternalMediaImportError.TOO_LARGE.name)
                            .put("message", "too large")
                            .toString()
                    )
                }
                receiverName = name
                val bytes = ByteArray(length.toInt())
                var offset = 0
                while (offset < bytes.size) {
                    val read = input.read(bytes, offset, bytes.size - offset)
                    if (read < 0) break
                    offset += read
                }
                received = bytes.copyOf(offset)
                return RemoteImportResult(
                    200,
                    JSONObject()
                        .put("ok", true)
                        .put("fileId", "f-222222222222222222222222")
                        .put("name", name)
                        .put("scope", "captures")
                        .put("size", received.size.toLong())
                        .toString()
                )
            }
        }
        val server = RemoteHttpServer(
            0,
            RemoteCredentials("control-token", "view-token"),
            host,
            "<!doctype html><title>host</title>"
        )
        server.start(1_000, true)
        try {
            val session = RemoteClientHttpSession.open(
                "http://127.0.0.1:${server.listeningPort}/session?token=control-token"
            )
            try {
                assertTrue(session.claimControl())
                val payload = "hello".toByteArray()
                val response = session.uploadFile(
                    "photo.jpg",
                    "image/jpeg",
                    payload.size.toLong(),
                    ByteArrayInputStream(payload)
                )
                assertTrue(response.optBoolean("ok"))
                assertEquals("photo.jpg", receiverName)
                assertEquals("hello", received.toString(Charsets.UTF_8))

                rejectTooLarge = true
                val failure = runCatching {
                    session.uploadFile(
                        "big.ser",
                        "application/x-ser",
                        payload.size.toLong(),
                        ByteArrayInputStream(payload)
                    )
                }.exceptionOrNull()
                assertTrue(failure is RemoteMediaImportException)
                assertEquals(
                    ExternalMediaImportError.TOO_LARGE,
                    (failure as RemoteMediaImportException).reason
                )
            } finally {
                session.close()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun solarScanTelemetryParsesHostSolarStateAndCapability() = runBlocking {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = JSONObject()
                .put("ok", true)
                .put("role", context.role.name.lowercase())
                .put("protocol", JSONObject()
                    .put("version", 2)
                    .put("capabilities", JSONArray().put("solar.scan")))
                .put("control", JSONObject().put("held", true).put("isController", true))
                .put("host", JSONObject()
                    .put("phase", "running")
                    .put("clients", clients)
                    .put("solarScan", JSONObject()
                        .put("hardwareActive", true)
                        .put("manualTrialPreparing", false)
                        .put("manualTrialRecording", false)
                        .put("trialMoving", true)
                        .put("mountTesting", false)
                        .put("busy", true)
                        .put("phase", "RECORDING")
                        .put("progress", 0.5)
                        .put("currentLeg", 2)
                        .put("totalLegs", 4)
                        .put("completedLegs", 1)
                        .put("currentDirection", "B_TO_A")
                        .put("appTimedSweep", true)
                        .put("slitMode", "AUTO")
                        .put("slitTracking", JSONObject()
                            .put("requested", "AUTO")
                            .put("effective", "MONITOR")
                            .put("downgradedAtLeg", 2)
                            .put("downgradeReason", "RESPONSE_UNCERTAIN"))
                        .put("slitHistory", JSONArray()
                            .put(JSONObject()
                                .put("leg", 2)
                                .put("direction", "B_TO_A")
                                .put("status", "MONITORING")
                                .put("offsetPx", -0.5)
                                .put("samples", 7)
                                .put("northArcsec", -3.0)
                                .put("referencePx", JSONArray().put(1.0).put(2.0))
                                .put("measuredPx", JSONArray().put(0.5).put(1.5))
                                .put("sourceName", "solar-2.ser")))
                        .put("message", "recording")
                        .put("lastManualTrialFileId", "f-1234567890ab")
                        .put("lastManualTrialName", "manual.ser")
                        .put("lastManualTrialSize", 2_048L)
                        .put("lastManualTrialModifiedMs", 1_700_000_000_000L)
                        .put("trials", JSONArray()
                            .put(JSONObject()
                                .put("direction", "WEST")
                                .put("motionMs", 8_000L)
                                .put("leftMargin", 10)
                                .put("rightMargin", 12)
                                .put("weakFrames", 0)
                                .put("sweepControl", "APP"))
                            .put(JSONObject()
                                .put("direction", "EAST")
                                .put("motionMs", 8_100L)
                                .put("leftMargin", 11)
                                .put("rightMargin", 13)
                                .put("weakFrames", 2)
                                .put("sweepControl", "FIRMWARE")))
                        .put("paired", true)
                        .put("appTimedRepeat", true)
                        .put("slitModeBlocksRepeat", true)
                        .put("returnExceedsTime", false)
                        .put("pairOffsetWestArcsec", 12.5)
                        .put("pairOffsetNorthArcsec", -4.0)
                        .put("weakFrames", 2)
                        .put("hasRequiredDispersion", true)
                        .put("hasRuns", true)
                        .put("lastReconstruction", JSONObject()
                            .put("id", "solar-20261218-test")
                            .put("title", "manual")
                            .put("completedAtUtc", "2026-12-18T10:00:00Z")
                            .put("files", JSONArray()
                                .put(JSONObject()
                                    .put("fileId", "f-result0001")
                                    .put("name", "solar-display.png")
                                    .put("product", "DISPLAY_PNG")
                                    .put("scope", "captures")
                                    .put("kind", "PNG")
                                    .put("size", 4_096L)
                                    .put("modifiedMs", 1_700_000_100_000L)
                                    .put("ignored", "extra"))))))
                .put("mount", JSONObject().put("state", "connected").put("canSolarSweep", true))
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
                    client.state.first {
                        it.phase == RemoteClientPhase.CONNECTED && it.host.solarScan.hardwareActive
                    }
                }
                assertTrue(state.capabilities.contains("solar.scan"))
                assertTrue(state.mount.canSolarSweep)
                val scan = state.host.solarScan
                assertTrue(scan.hardwareActive)
                assertFalse(scan.manualTrialPreparing)
                assertFalse(scan.manualTrialRecording)
                assertTrue(scan.trialMoving)
                assertFalse(scan.mountTesting)
                assertTrue(scan.busy)
                assertEquals("RECORDING", scan.phase)
                assertEquals(0.5f, scan.progress)
                assertEquals(2, scan.currentLeg)
                assertEquals(4, scan.totalLegs)
                assertEquals(1, scan.completedLegs)
                assertEquals("B_TO_A", scan.currentDirection)
                assertTrue(scan.appTimedSweep)
                assertEquals("AUTO", scan.slitMode)
                assertNotNull(scan.slitTrackingJson)
                assertNotNull(scan.slitHistoryJson)
                assertEquals("recording", scan.message)
                assertEquals("f-1234567890ab", scan.lastManualTrialFileId)
                assertEquals("manual.ser", scan.lastManualTrialName)
                assertEquals(2_048L, scan.lastManualTrialSize)
                assertEquals(1_700_000_000_000L, scan.lastManualTrialModifiedMs)
                assertEquals(2, scan.trials.size)
                assertEquals("FIRMWARE", scan.trials[1].sweepControl)
                assertTrue(scan.paired)
                assertTrue(scan.appTimedRepeat)
                assertTrue(scan.slitModeBlocksRepeat)
                assertFalse(scan.returnExceedsTime)
                assertEquals(12.5, scan.pairOffsetWestArcsec ?: 0.0, 0.0001)
                assertEquals(-4.0, scan.pairOffsetNorthArcsec ?: 0.0, 0.0001)
                assertEquals(2, scan.weakFrames)
                assertTrue(scan.hasRequiredDispersion)
                assertTrue(scan.hasRuns)
                val reconstruction = scan.lastReconstruction
                assertNotNull(reconstruction)
                assertEquals("solar-20261218-test", reconstruction?.id)
                assertEquals("manual", reconstruction?.title)
                assertEquals("2026-12-18T10:00:00Z", reconstruction?.completedAtUtc)
                val output = reconstruction?.files?.single()
                assertNotNull(output)
                assertEquals("f-result0001", output?.fileId)
                assertEquals("DISPLAY_PNG", output?.product)
                assertEquals("PNG", output?.kind)
                assertEquals(4_096L, output?.size)
            } finally {
                client.close()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun polarSolveTelemetryParsesHostCaptureAndWcsGeometry() = runBlocking {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = JSONObject()
                .put("ok", true)
                .put("role", context.role.name.lowercase())
                .put("protocol", JSONObject()
                    .put("version", 2)
                    .put("capabilities", JSONArray().put("polar.solve")))
                .put("control", JSONObject().put("held", true).put("isController", true))
                .put("host", JSONObject()
                    .put("phase", "running")
                    .put("polarSolve", JSONObject()
                        .put("sequence", 7L)
                        .put("status", "READY")
                        .put("raDeg", 150.0)
                        .put("decDeg", 20.0)
                        .put("raHms", "10h00m00s")
                        .put("decDms", "+20d00m00s")
                        .put("fovWidthDeg", 1.2)
                        .put("fovHeightDeg", 0.8)
                        .put("rotationDeg", 12.5)
                        .put("arcsecPerPixel", 1.5)
                        .put("elapsedMs", 2_500L)
                        .put("matchedStars", 42)
                        .put("rmsResidualDeg", 0.0005)
                        .put("confidence", 1.0)
                        .put("capturedAtUtcMs", 1_700_000_000_000L)
                        .put("imageWidth", 6000)
                        .put("imageHeight", 4000)
                        .put("previewWidth", 800)
                        .put("previewHeight", 533)
                        .put("wcsHeader", JSONObject().put("PLTSOLVD", "T").put("CRVAL1", "150"))
                        .put("previewFileId", "t-polarpreview")
                        .put("previewName", "polar-preview.jpg")
                        .put("previewSize", 12_345L)
                        .put("previewModifiedMs", 1_700_000_001_000L)
                        .put("log", "Host ASTAP solved")))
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
                    client.state.first {
                        it.phase == RemoteClientPhase.CONNECTED &&
                            it.host.polarSolve.status == "READY"
                    }
                }
                assertTrue(state.capabilities.contains("polar.solve"))
                val solve = state.host.polarSolve
                assertEquals(7L, solve.sequence)
                assertEquals(150.0, solve.raDeg ?: 0.0, 0.0001)
                assertEquals(20.0, solve.decDeg ?: 0.0, 0.0001)
                assertEquals("10h00m00s", solve.raHms)
                assertEquals("+20d00m00s", solve.decDms)
                assertEquals(1.2, solve.fovWidthDeg ?: 0.0, 0.0001)
                assertEquals(0.8, solve.fovHeightDeg ?: 0.0, 0.0001)
                assertEquals(12.5, solve.rotationDeg ?: 0.0, 0.0001)
                assertEquals(42, solve.matchedStars)
                assertEquals(1_700_000_000_000L, solve.capturedAtUtcMs)
                assertEquals(6_000, solve.imageWidth)
                assertEquals(4_000, solve.imageHeight)
                assertEquals(800, solve.previewWidth)
                assertEquals(533, solve.previewHeight)
                assertEquals("T", solve.wcsHeader["PLTSOLVD"])
                assertEquals("150", solve.wcsHeader["CRVAL1"])
                assertEquals("t-polarpreview", solve.previewFileId)
                assertEquals("polar-preview.jpg", solve.previewName)
                assertEquals(12_345L, solve.previewSize)
                assertEquals("Host ASTAP solved", solve.log)
            } finally {
                client.close()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun plateSolveTelemetryParsesHostResultWcsAndFitsHints() = runBlocking {
        val host = object : RemoteHostPort {
            override fun statusJson(context: RemoteRequestContext, clients: Int): String = JSONObject()
                .put("ok", true)
                .put("role", context.role.name.lowercase())
                .put("protocol", JSONObject()
                    .put("version", 2)
                    .put("capabilities", JSONArray().put("plate.solve")))
                .put("control", JSONObject().put("held", true).put("isController", true))
                .put("host", JSONObject()
                    .put("phase", "running")
                    .put("plateSolve", JSONObject()
                        .put("sequence", 9L)
                        .put("status", "READY")
                        .put("raDeg", 210.5)
                        .put("decDeg", 41.2)
                        .put("raHms", "14h02m00s")
                        .put("decDms", "+41d12m00s")
                        .put("fovWidthDeg", 1.4)
                        .put("fovHeightDeg", 0.9)
                        .put("rotationDeg", 8.25)
                        .put("arcsecPerPixel", 1.2)
                        .put("elapsedMs", 1_500L)
                        .put("matchedStars", 64)
                        .put("rmsResidualDeg", 0.0004)
                        .put("confidence", 0.95)
                        .put("measuredFocalLengthMm", 201.4)
                        .put("imageWidth", 6000)
                        .put("imageHeight", 4000)
                        .put("wcsHeader", JSONObject().put("PLTSOLVD", "T").put("CRVAL1", "210.5"))
                        .put("hints", JSONObject()
                            .put("width", 6000)
                            .put("height", 4000)
                            .put("pixelSizeUm", 2.9)
                            .put("focalLengthMm", 200.0)
                            .put("binning", 1)
                            .put("fovHeightDeg", 0.9)
                            .put("instrumentName", "Host Camera")
                            .put("exposureStartedAt", "2026-12-19T00:00:00Z"))
                        .put("log", "Host ASTAP solved")))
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
                    client.state.first {
                        it.phase == RemoteClientPhase.CONNECTED &&
                            it.host.plateSolve.status == "READY"
                    }
                }
                assertTrue(state.capabilities.contains("plate.solve"))
                val solve = state.host.plateSolve
                assertEquals(9L, solve.sequence)
                assertEquals(210.5, solve.raDeg ?: 0.0, 0.0001)
                assertEquals(41.2, solve.decDeg ?: 0.0, 0.0001)
                assertEquals("14h02m00s", solve.raHms)
                assertEquals("+41d12m00s", solve.decDms)
                assertEquals(1.4, solve.fovWidthDeg ?: 0.0, 0.0001)
                assertEquals(0.9, solve.fovHeightDeg ?: 0.0, 0.0001)
                assertEquals(8.25, solve.rotationDeg ?: 0.0, 0.0001)
                assertEquals(1.2, solve.arcsecPerPixel ?: 0.0, 0.0001)
                assertEquals(64, solve.matchedStars)
                assertEquals(201.4, solve.measuredFocalLengthMm ?: 0.0, 0.0001)
                assertEquals(6_000, solve.imageWidth)
                assertEquals(4_000, solve.imageHeight)
                assertEquals("T", solve.wcsHeader["PLTSOLVD"])
                assertEquals(6_000, solve.hints.width)
                assertEquals(4_000, solve.hints.height)
                assertEquals(2.9, solve.hints.pixelSizeUm ?: 0.0, 0.0001)
                assertEquals(200.0, solve.hints.focalLengthMm ?: 0.0, 0.0001)
                assertEquals("Host Camera", solve.hints.instrumentName)
                assertEquals("2026-12-19T00:00:00Z", solve.hints.exposureStartedAt)
                assertEquals("Host ASTAP solved", solve.log)
            } finally {
                client.close()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun solarManualMoveLeaseRenewsAndStopsThroughClient() = runBlocking {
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
                client.startSolarManualMove(MountDirection.WEST, manual = true)
                withTimeout(4_000) {
                    while (true) {
                        val holds = synchronized(commands) {
                            commands.filterIsInstance<RemoteCommand.SolarHoldManualMove>()
                        }
                        if (holds.size >= 2) return@withTimeout
                        delay(50)
                    }
                }
                val holds = synchronized(commands) {
                    commands.filterIsInstance<RemoteCommand.SolarHoldManualMove>()
                }
                assertTrue(holds.all { it.direction == "WEST" && it.manual })
                assertEquals(holds.first().token, holds.last().token)

                client.stopSolarManualMove(MountDirection.EAST)
                delay(100)
                assertTrue(synchronized(commands) {
                    commands.none { it is RemoteCommand.SolarReleaseManualMove }
                })

                client.stopSolarManualMove(MountDirection.WEST)
                withTimeout(4_000) {
                    while (synchronized(commands) {
                        commands.none { it is RemoteCommand.SolarReleaseManualMove }
                    }) delay(50)
                }
                val release = synchronized(commands) {
                    commands.filterIsInstance<RemoteCommand.SolarReleaseManualMove>().single()
                }
                assertEquals(holds.first().token, release.token)
            } finally {
                client.close()
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun remoteTrashListingAndRestoreDeleteCommandsWork() = runBlocking {
        val commands = Collections.synchronizedList(mutableListOf<RemoteCommand>())
        val host = object : RemoteHostPort, RemoteFilePort {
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
            override fun listRemoteFiles(
                context: RemoteRequestContext,
                scope: String?,
                offset: Int,
                limit: Int,
                query: String?
            ): String = JSONObject()
                .put("ok", true)
                .put("total", 1)
                .put("offset", 0)
                .put("limit", 200)
                .put("files", JSONArray().put(JSONObject()
                    .put("id", "f-111111111111111111111111")
                    .put("name", "old.jpg")
                    .put("relativePath", "old.jpg")
                    .put("scope", "trash")
                    .put("kind", "JPG")
                    .put("size", 123L)
                    .put("modifiedMs", 456L)
                    .put("expiresAtMs", 789L)))
                .toString()

            override fun openRemoteFile(context: RemoteRequestContext, id: String): RemoteFileDownload? = null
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
                client.refreshTrashList()
                val list = withTimeout(4_000) {
                    client.trashList.first { it.loaded && it.files.isNotEmpty() }
                }
                assertEquals("trash", list.scope)
                val entry = list.files.single()
                assertEquals("old.jpg", entry.name)
                assertEquals(789L, entry.expiresAtMs)
                client.restoreRemoteFile(entry.id)
                client.deleteRemoteTrashFile(entry.id)
                val recorded = synchronized(commands) { commands.toList() }
                assertEquals(
                    listOf(
                        RemoteCommand.RestoreRemoteFile(entry.id),
                        RemoteCommand.DeleteRemoteTrashFile(entry.id)
                    ),
                    recorded
                )
            } finally {
                client.close()
            }
        } finally {
            server.stop()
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
