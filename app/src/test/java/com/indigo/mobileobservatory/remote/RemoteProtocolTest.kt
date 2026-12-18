package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.mount.MountDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class RemoteProtocolTest {
    @Test
    fun commandEnvelopeRequiresStableIdentifier() {
        assertEquals(
            RemoteCommandEnvelope(
                "capture-12345678",
                RemoteCommand.CaptureSnapshot
            ),
            RemoteCommandCodec.parseEnvelope(
                """{"commandId":"capture-12345678","type":"capture.snapshot"}"""
            )
        )
        assertTrue(
            runCatching {
                RemoteCommandCodec.parseEnvelope("""{"type":"capture.snapshot"}""")
            }.isFailure
        )
        assertTrue(
            runCatching {
                RemoteCommandCodec.parseEnvelope(
                    """{"commandId":"bad id with spaces","type":"capture.snapshot"}"""
                )
            }.isFailure
        )
    }

    @Test
    fun parsesValidatedCameraAndSequenceCommands() {
        assertEquals(
            RemoteCommand.SetExposure(30_000_000f),
            RemoteCommandCodec.parse("""{"type":"exposure.set","microseconds":30000000}""")
        )
        assertEquals(
            RemoteCommand.ConfigureSequence(
                title = "M42",
                raHours = 5.588,
                decDegrees = -5.391,
                exposureSeconds = 60.0,
                gain = 100,
                count = 24
            ),
            RemoteCommandCodec.parse(JSONObject()
                .put("type", "sequence.configure")
                .put("title", "M42")
                .put("raHours", 5.588)
                .put("decDegrees", -5.391)
                .put("exposureSeconds", 60)
                .put("gain", 100)
                .put("count", 24)
                .toString())
        )
    }

    @Test
    fun mountGotoRequiresConfirmationAndValidCoordinates() {
        val body = JSONObject()
            .put("type", "mount.goto")
            .put("name", "M31")
            .put("raHours", 0.712)
            .put("decDegrees", 41.269)
            .put("confirmed", true)
            .toString()
        assertEquals(
            RemoteCommand.Goto("M31", 0.712, 41.269, "J2000"),
            RemoteCommandCodec.parse(body)
        )
        assertTrue(
            runCatching {
                RemoteCommandCodec.parse(
                    JSONObject()
                        .put("type", "mount.goto")
                        .put("name", "M31")
                        .put("raHours", 0.712)
                        .put("decDegrees", 41.269)
                        .toString()
                )
            }.isFailure
        )
    }

    @Test
    fun manualMountCommandsCarryBoundedLease() {
        assertEquals(
            RemoteCommand.StartManualMove("remote-client-1", MountDirection.WEST, 1_500),
            RemoteCommandCodec.parse(JSONObject()
                .put("type", "mount.manual.start")
                .put("ownerToken", "remote-client-1")
                .put("direction", "WEST")
                .put("durationMs", 1500)
                .toString())
        )
        assertTrue(
            runCatching {
                RemoteCommandCodec.parse(
                    JSONObject()
                        .put("type", "mount.manual.start")
                        .put("ownerToken", "remote-client-1")
                        .put("direction", "WEST")
                        .put("durationMs", 5000)
                        .toString()
                )
            }.isFailure
        )
    }

    @Test
    fun rejectsUnknownCommandsAndOversizedValues() {
        assertTrue(runCatching { RemoteCommandCodec.parse("""{"type":"system.shell"}""") }.isFailure)
        assertTrue(
            runCatching {
                RemoteCommandCodec.parse(JSONObject()
                    .put("type", "sequence.configure")
                    .put("title", "x")
                    .put("raHours", 25)
                    .put("decDegrees", 0)
                    .put("exposureSeconds", 1)
                    .put("gain", 0)
                    .put("count", 1)
                    .toString())
            }.isFailure
        )
    }

    @Test
    fun cameraGuideAndAccessoryCommandsRoundTrip() {
        val commands = listOf(
            RemoteCommand.SetPixelFormat("MONO16"),
            RemoteCommand.SetReadoutMode("HCG"),
            RemoteCommand.SetNativeReadoutMode("native-mode-1"),
            RemoteCommand.SetUsbBandwidth(45),
            RemoteCommand.SetOffset(100f),
            RemoteCommand.SetTargetName("M42"),
            RemoteCommand.SetTargetName(null),
            RemoteCommand.SetCalibrationType("DARK"),
            RemoteCommand.SetCalibrationType(null),
            RemoteCommand.SetCaptureFormat("FITS"),
            RemoteCommand.SetHeaterLevel(3),
            RemoteCommand.SetFanLevel(2),
            RemoteCommand.SetGuideExposureRunning(true),
            RemoteCommand.StartGuiding,
            RemoteCommand.SetGuideRunning(false),
            RemoteCommand.StartGuideCalibration,
            RemoteCommand.ClearGuideCalibration,
            RemoteCommand.AutoSelectGuideStar,
            RemoteCommand.SelectGuideStar(123.5f, 456.25f),
            RemoteCommand.SetGuideExposure(1_500_000f),
            RemoteCommand.SetGuideGain(12.5f),
            RemoteCommand.SetGuidePixelFormat("MONO16"),
            RemoteCommand.SetFilterWheelPosition(3),
            RemoteCommand.ResetFilterWheel,
            RemoteCommand.SetFilterWheelSlotName(2, "Ha"),
            RemoteCommand.SetFilterWheelSlotCount(7),
            RemoteCommand.SetFilterWheelBidirectional(false),
            RemoteCommand.MountSync("M31", 0.712, 41.269, "J2000"),
            RemoteCommand.SetMountHome,
            RemoteCommand.ReadMountSite,
            RemoteCommand.SetMountSite(31.2, 121.5),
            RemoteCommand.OpenCover,
            RemoteCommand.CloseCover,
            RemoteCommand.HaltCover,
            RemoteCommand.SetCalibratorBrightness(64),
            RemoteCommand.CalibratorOff,
            RemoteCommand.MoveRotatorTo(12.5),
            RemoteCommand.MoveRotatorRelative(-5.0),
            RemoteCommand.HaltRotator,
            RemoteCommand.HomeRotator,
            RemoteCommand.ZeroRotator,
            RemoteCommand.SetPowerBoxDcOutput(1, true),
            RemoteCommand.SetPowerBoxUsbOutput(0, false),
            RemoteCommand.SetPowerBoxUsbMaster(true),
            RemoteCommand.SetPowerBoxDewEnabled(0, true),
            RemoteCommand.SetPowerBoxDewMode(0, "AUTOMATIC"),
            RemoteCommand.SetPowerBoxDewPower(0, 55),
            RemoteCommand.SetPowerBoxInterfaceNames(mapOf("dc:2" to "Camera", "dew:1" to "Guide dew")),
            RemoteCommand.StartSequence(confirmRestart = true),
            RemoteCommand.SetSequenceDocument("""{"schema":"indigo-sequence-1"}"""),
            RemoteCommand.SkipSequence,
            RemoteCommand.SkipSequenceToEnd,
            RemoteCommand.ConfigureSequence(
                title = "Full plan",
                raHours = 5.588,
                decDegrees = -5.391,
                exposureSeconds = 30.0,
                gain = 100,
                count = 2,
                rows = listOf(
                    RemoteSequenceRowSpec(
                        exposureSeconds = 30.0,
                        gain = 100,
                        count = 2,
                        filterName = "L",
                        offset = 12,
                        binX = 2,
                        binY = 2,
                        imageType = "DARK",
                        enabled = false
                    )
                ),
                positionAngleDeg = 15.5,
                coolToC = -10.0,
                slewBefore = true,
                centerBefore = true,
                guideBefore = true,
                autofocusBefore = true,
                rotateBefore = true,
                ditherEvery = 3,
                ditherPixels = 4.5,
                altitudeEndDeg = 25.0,
                endStopGuide = true,
                endWarm = true,
                endStopTracking = true,
                endGoHome = true,
                endCloseCover = true,
                targets = listOf(
                    RemoteSequenceTargetSpec(
                        name = "M42",
                        raHours = 5.588,
                        decDegrees = -5.391,
                        positionAngleDeg = 20.0,
                        enabled = true,
                        panelNumber = 1,
                        panelRow = 2,
                        panelColumn = 3,
                        mosaicRows = 2,
                        mosaicColumns = 3,
                        overlapPercent = 20,
                        mosaicPlanName = "Orion",
                        mosaicTraversal = "ROW_MAJOR",
                        mosaicStartCorner = "TOP_LEFT",
                        mosaicCenterRaHours = 5.6,
                        mosaicCenterDecDeg = -5.4
                    )
                ),
                fullDraft = true
            )
        )
        commands.forEach { command ->
            val wire = RemoteCommandCodec.encode(command).toString()
            assertEquals(command, RemoteCommandCodec.parse(wire))
        }
    }

    @Test
    fun newCommandValidationRejectsInvalidPayloads() {
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"camera.pixelFormat.set","format":"UNKNOWN"}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"camera.readoutMode.set","mode":"UNKNOWN"}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"powerBox.dew.mode.set","index":0,"mode":"TURBO"}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"powerBox.interfaceNames.set","names":{"../escape":"x"}}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"filterWheel.position.set","position":-1}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"guide.exposure.set","microseconds":1000}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"mount.setSite","latitudeDeg":95,"longitudeDeg":0}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"filterWheel.slotCount.set","count":99}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"sequence.configure","title":"x","raHours":1,"decDegrees":0,"exposureSeconds":1,"gain":1,"count":1,"rows":[{"exposureSeconds":1,"gain":1,"count":1,"imageType":"BOGUS"}]}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"sequence.configure","title":"x","raHours":1,"decDegrees":0,"exposureSeconds":1,"gain":1,"count":1,"targets":[{"name":"M42","raHours":5,"decDegrees":0,"overlapPercent":150}]}"""
            )
        }.isFailure)
    }

    @Test
    fun sessionRegistryExpiresOnlySilentSessions() {
        var sequence = 0
        val registry = RemoteSessionRegistry(
            sessionLifetimeMs = 5_000,
            activeWindowMs = 1_000
        ) { "sid-${++sequence}" }
        val first = registry.issue(RemoteSessionRole.CONTROL, RemoteClientKind.WEB, nowMs = 1_000)
        val second = registry.issue(RemoteSessionRole.VIEW, RemoteClientKind.ANDROID, nowMs = 1_500)
        assertEquals(2, registry.activeCount(nowMs = 2_000))
        assertEquals(first, registry.touch(first.sessionId, nowMs = 2_100))
        assertEquals(1, registry.activeCount(nowMs = 2_900))
        assertEquals(second, registry.touch(second.sessionId, nowMs = 3_100))
        assertEquals(0, registry.activeCount(nowMs = 6_001))
        assertNull(registry.touch(first.sessionId, nowMs = 7_101))
        assertEquals(0, registry.activeCount(nowMs = 7_101))
    }

    @Test
    fun controlAuthorityGrantsOneClientAndExpiresStaleOwner() {
        var now = 1_000L
        val authority = RemoteControlAuthority(leaseDurationMs = 2_000L) { now }
        val first = authority.observe("sid-a", RemoteSessionRole.CONTROL)
        assertTrue(first.isController)
        val second = authority.observe("sid-b", RemoteSessionRole.CONTROL)
        assertFalse(second.isController)

        now = 3_001L
        val takeover = authority.observe("sid-b", RemoteSessionRole.CONTROL)
        assertTrue(takeover.isController)
        val viewer = authority.observe("sid-c", RemoteSessionRole.VIEW)
        assertFalse(viewer.isController)
    }

    @Test
    fun commandLedgerReturnsOriginalResultWithoutReexecution() {
        var now = 1_000L
        val ledger = RemoteCommandLedger(maxEntries = 2, retentionMs = 500L) { now }
        var executions = 0
        val first = ledger.executeOnce("sid", "command-a") {
            executions++
            """{"ok":true}"""
        }
        val replay = ledger.executeOnce("sid", "command-a") {
            executions++
            """{"ok":false}"""
        }
        assertFalse(first.duplicate)
        assertTrue(replay.duplicate)
        assertEquals("""{"ok":true}""", replay.body)
        assertEquals(1, executions)

        now = 1_501L
        val next = ledger.executeOnce("sid", "command-a") {
            executions++
            """{"ok":true,"attempt":2}"""
        }
        assertFalse(next.duplicate)
        assertEquals(2, executions)
    }

    @Test
    fun privateOrPhoneHotspotAddressIsPreferred() {
        val addresses = listOf(
            RemoteNetworkAddress("rmnet0", "10.50.1.2"),
            RemoteNetworkAddress("wlan0", "192.168.10.40"),
            RemoteNetworkAddress("swlan0", "192.168.43.1"),
            RemoteNetworkAddress("ap0", "192.168.43.1")
        )
        assertEquals("192.168.43.1", preferredRemoteHost(addresses))
        assertEquals("192.168.10.40", preferredRemoteHost(addresses, preferHotspot = false))
        assertEquals(
            "http://192.168.43.1:37821/session?token=abc",
            remoteUrl("192.168.43.1", 37821, "session?token=abc")
        )
        assertNull(preferredRemoteHost(emptyList()))
        assertFalse(remoteUrl("127.0.0.1", 1, "/").contains("token"))
    }
}
