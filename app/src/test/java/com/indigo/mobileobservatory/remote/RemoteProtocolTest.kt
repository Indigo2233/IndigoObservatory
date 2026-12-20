package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.solar.SolarReconstructionSettings
import com.indigo.mobileobservatory.solar.SolarReconstructionSettingsCodec
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
        val solarSettings = SolarReconstructionSettingsCodec.encode(
            SolarReconstructionSettings(frameStride = 2)
        ).toString()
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
            RemoteCommand.ClearGuideHistory,
            RemoteCommand.ClearGuideCalibration,
            RemoteCommand.AutoSelectGuideStar,
            RemoteCommand.SelectGuideStar(123.5f, 456.25f),
            RemoteCommand.SetGuideExposure(1_500_000f),
            RemoteCommand.SetGuideGain(12.5f),
            RemoteCommand.SetGuidePixelFormat("MONO16"),
            RemoteCommand.SetGuideReadoutMode("HCG"),
            RemoteCommand.SetGuideNativeReadoutMode("native-mode-1"),
            RemoteCommand.SetGuideCalibrationSteps(15),
            RemoteCommand.SetGuideCalibrationDistance(30f),
            RemoteCommand.SetGuideCalibrationPulseMs(900),
            RemoteCommand.SetGuideRateSidereal(0.75f),
            RemoteCommand.SetGuideBacklashEnabled(false),
            RemoteCommand.SetGuideFocalLength(180f),
            RemoteCommand.SetGuideAlgorithm("LOW_PASS"),
            RemoteCommand.SetGuideDecAlgorithm("HYSTERESIS"),
            RemoteCommand.SetGuideRaAggressiveness(0.6f),
            RemoteCommand.SetGuideDecAggressiveness(0.8f),
            RemoteCommand.SetGuideMinMovePx(0.3f),
            RemoteCommand.SetGuideDecMinMovePx(0.25f),
            RemoteCommand.SetGuideFilterParameters(
                dec = false,
                hysteresis = 0.2,
                slopeWeight = 7.0,
                fastSwitch = false,
                predictionGain = 0.4,
                periodSeconds = 300.0,
                estimatePeriod = false,
                exposureFactor = 3.0
            ),
            RemoteCommand.SetGuideFilterParameters(
                dec = true,
                hysteresis = 0.15,
                slopeWeight = 4.0,
                fastSwitch = true,
                predictionGain = 0.6,
                periodSeconds = 150.0,
                estimatePeriod = true,
                exposureFactor = 2.5
            ),
            RemoteCommand.SetGuideMultiStarEnabled(false),
            RemoteCommand.SetGuideReverseRa(true),
            RemoteCommand.SetGuideReverseDec(true),
            RemoteCommand.SetFilterWheelPosition(3),
            RemoteCommand.ResetFilterWheel,
            RemoteCommand.SetFilterWheelSlotName(2, "Ha"),
            RemoteCommand.SetFilterWheelSlotCount(7),
            RemoteCommand.SetFilterWheelBidirectional(false),
            RemoteCommand.ConfigureFilterWheel(
                count = 5,
                bidirectional = true,
                slotNames = listOf("L", "R", "G", "B", "Ha")
            ),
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
            RemoteCommand.SetRotatorReversed(true),
            RemoteCommand.SetRotatorHold(false),
            RemoteCommand.SetRotatorStepsPerDegree(240),
            RemoteCommand.SetPowerBoxDcOutput(1, true),
            RemoteCommand.SetPowerBoxUsbOutput(0, false),
            RemoteCommand.SetPowerBoxUsbMaster(true),
            RemoteCommand.SetPowerBoxDewEnabled(0, true),
            RemoteCommand.SetPowerBoxDewMode(0, "AUTOMATIC"),
            RemoteCommand.SetPowerBoxDewPower(0, 55),
            RemoteCommand.SetPowerBoxInterfaceNames(mapOf("dc:2" to "Camera", "dew:1" to "Guide dew")),
            RemoteCommand.StartSequence(confirmRestart = true),
            RemoteCommand.SetSequenceDocument("""{"schema":"indigo-sequence-1"}"""),
            RemoteCommand.SaveSequenceTemplate(
                "sequence",
                "M42 Plan",
                """{"${'$'}type":"NINA.Sequencer.Container.SequenceRootContainer, NINA.Sequencer"}"""
            ),
            RemoteCommand.LoadSequenceTemplate("set", "Host Set"),
            RemoteCommand.LoadSequenceTemplate("target", "M42"),
            RemoteCommand.SkipSequence,
            RemoteCommand.SkipSequenceToEnd,
            RemoteCommand.ScanMainCameras,
            RemoteCommand.ConnectMainCamera("SN-MAIN-001"),
            RemoteCommand.SwitchMainCamera("SN-MAIN-002"),
            RemoteCommand.DisconnectMainCamera,
            RemoteCommand.StartSimulatedCamera,
            RemoteCommand.StopSimulatedCamera,
            RemoteCommand.StartVirtualObservation,
            RemoteCommand.StopVirtualObservation,
            RemoteCommand.SetVirtualPoleError(0.8, 0.6),
            RemoteCommand.AdjustVirtualPole(-0.1, 0.1),
            RemoteCommand.SetVirtualStarsVisible(false),
            RemoteCommand.QueueVirtualFailedSolve,
            RemoteCommand.SetVirtualDecBacklash(3000),
            RemoteCommand.SolarSetSlitMode("AUTO"),
            RemoteCommand.SolarStartTrial("WEST"),
            RemoteCommand.SolarTestMountMotion("EAST"),
            RemoteCommand.SolarCenterSun,
            RemoteCommand.SolarFinishTrial,
            RemoteCommand.SolarPrepareManualTrial,
            RemoteCommand.SolarLeaveManualPreparation,
            RemoteCommand.SolarHoldManualMove("NORTH", "solar-manual-token", true),
            RemoteCommand.SolarReleaseManualMove("solar-manual-token"),
            RemoteCommand.SolarStartManualRecording,
            RemoteCommand.SolarFinishManualTrial,
            RemoteCommand.SolarStartReciprocating(4, true),
            RemoteCommand.SolarReconstruct("f-abcdef012345", solarSettings, "f-abcdef012346"),
            RemoteCommand.SolarCancel,
            RemoteCommand.SolarCancelHardware,
            RemoteCommand.ScanGuideCameras,
            RemoteCommand.ConnectGuideCamera("SN-GUIDE-001"),
            RemoteCommand.DisconnectGuideCamera,
            RemoteCommand.ScanAccessories,
            RemoteCommand.ConnectAccessory("FILTER", 42, "EFW"),
            RemoteCommand.DisconnectAccessory("FOCUSER"),
            RemoteCommand.ConnectMount,
            RemoteCommand.DisconnectMount,
            RemoteCommand.CancelMountConnection,
            RemoteCommand.SetMountHost("192.168.1.50"),
            RemoteCommand.SetMountPort("4030"),
            RemoteCommand.SetMountAccessMode("READ_ONLY"),
            RemoteCommand.SetSynScanHost("192.168.1.40"),
            RemoteCommand.SetSynScanPort("11880"),
            RemoteCommand.SetSkyWatcherMountMode("ALTAZ"),
            RemoteCommand.SetMountTransport("SYNSCAN_WIFI"),
            RemoteCommand.SetMountProtocol("SKYWATCHER"),
            RemoteCommand.SetMountUsbDevice(12),
            RemoteCommand.SetMountBaudRate("115200"),
            RemoteCommand.SetMountBluetoothDevice("AA:BB:CC:DD:EE:FF"),
            RemoteCommand.ScanMountUsbDevices,
            RemoteCommand.ScanMountBluetoothDevices,
            RemoteCommand.ReadMountCoordinates,
            RemoteCommand.ReadMountTime,
            RemoteCommand.SyncMountTime,
            RemoteCommand.MoveMountRaBy(10.0, true, 3.0),
            RemoteCommand.StopMountRaMove,
            RemoteCommand.EnsureMountTracking,
            RemoteCommand.StartPrecisionGoto("M31", 0.712, 41.269, "J2000", 1.5),
            RemoteCommand.CaptureTempFitsForPlateSolve(1_000_000f, 100f, 200f, true, true),
            RemoteCommand.CapturePolarSolve(
                exposureUs = 2_000_000f,
                focalLengthMm = 200f,
                pixelSizeUm = 2.9f,
                searchRadiusDeg = 15.0,
                blindFallback = true,
                useMountHint = false,
                preferFullFrame = true,
                restoreQhySettings = true
            ),
            RemoteCommand.CapturePolarSolve(
                exposureUs = null,
                focalLengthMm = 135f,
                pixelSizeUm = 3.76f
            ),
            RemoteCommand.PlateSolveHostFile(
                fileId = "f-abcdef012345",
                focalLengthMm = 200f,
                pixelSizeUm = 2.9f,
                useMountHint = true,
                searchRadiusDeg = 20.0,
                blindFallback = false
            ),
            RemoteCommand.PlateSolveHostFile(
                fileId = "f-abcdef012345",
                focalLengthMm = null,
                pixelSizeUm = null,
                useMountHint = false
            ),
            RemoteCommand.CaptureAndSolveCurrentFrame(
                exposureUs = 1_000_000f,
                gain = 100f,
                focalLengthMm = 200f,
                pixelSizeUm = 2.9f,
                useMountHint = true,
                searchRadiusDeg = 20.0,
                blindFallback = true,
                preferFullFrame = false,
                restoreQhySettings = false
            ),
            RemoteCommand.CaptureAndSolveCurrentFrame(),
            RemoteCommand.SetAutoExposureMode("CONTINUOUS"),
            RemoteCommand.SetAwbMode("ONCE"),
            RemoteCommand.SetCameraCfa("BGGR", resetLiveStack = true),
            RemoteCommand.RecommendSolarRoi,
            RemoteCommand.StartRecording,
            RemoteCommand.StopRecording,
            RemoteCommand.SetRecordFormat("SER"),
            RemoteCommand.SetRecordLimit("FRAMES", 500),
            RemoteCommand.DeleteRemoteFile("f-abcdef012345"),
            RemoteCommand.RestoreRemoteFile("f-abcdef012345"),
            RemoteCommand.DeleteRemoteTrashFile("f-abcdef012345"),
            RemoteCommand.RenameRemoteFile("f-abcdef012345", "M42-Light-1"),
            RemoteCommand.StartAutofocus(
                exposureSeconds = 2.0,
                stepSize = 50,
                offsetSteps = 4,
                framesPerPosition = 2
            ),
            RemoteCommand.StopAutofocus,
            RemoteCommand.ConfigurePlanetTracking("CONTINUOUS", 0.5, 200),
            RemoteCommand.ConfigurePlanetTracking("OFF", 1.0, 500),
            RemoteCommand.ArmPlanetTracking,
            RemoteCommand.SetFocuserZero,
            RemoteCommand.SetFocuserDirection(1),
            RemoteCommand.SetFocuserFineStep(10),
            RemoteCommand.SetFocuserCoarseStep(80),
            RemoteCommand.SetFocuserMaxStep(2000),
            RemoteCommand.SetFocuserBacklash(15, 1),
            RemoteCommand.SetLiveStackTarget("PLANETARY", true),
            RemoteCommand.ContinueLiveStack,
            RemoteCommand.ResetLiveStack,
            RemoteCommand.SaveCameraDefaults(
                readoutMode = "HCG",
                nativeReadoutModeId = "native-mode-1",
                gain = 100f,
                offset = 20f,
                pixelFormat = "MONO16",
                includeOverscan = true
            ),
            RemoteCommand.SaveCameraDefaults(),
            RemoteCommand.SaveFocuserDefaults(10, 50, 2000, 1, 15, 1),
            RemoteCommand.SaveFocuserDefaults(4, 20),
            RemoteCommand.SaveCoverDefaults(180, 0, 180, 64),
            RemoteCommand.SaveCoverDefaults(180, 0, 180, null),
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
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"accessory.connect","destination":"UNKNOWN","usbDeviceId":1}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"accessory.disconnect","destination":"UNKNOWN"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"camera.main.connect","serialNumber":""}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"camera.main.switch","serialNumber":""}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"camera.autoExposure.set","mode":"BOGUS"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"camera.recordFormat.set","format":"AVI"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"camera.cfa.set","mode":"BOGUS"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"virtualObservation.pole.set","eastDeg":200,"upDeg":0}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"virtualObservation.decBacklash.set","milliseconds":-1}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.slitMode.set","mode":"TURBO"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.trial.start","direction":"NORTH"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.mountTest","direction":"NORTH"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.manual.hold","direction":"UP","token":"t","manual":true}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.manual.hold","direction":"WEST","token":"","manual":true}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.manual.hold","direction":"WEST","token":"t"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.reciprocating.start","count":1,"deleteSerAfterReconstruction":false}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.reciprocating.start","count":201,"deleteSerAfterReconstruction":false}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.reconstruct","fileId":"f-abcdef012345"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.reconstruct","fileId":"../escape","settings":${SolarReconstructionSettingsCodec.encode(SolarReconstructionSettings())}}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.reconstruct","fileId":"f-abcdef012345","flatFileId":"bad id","settings":${SolarReconstructionSettingsCodec.encode(SolarReconstructionSettings())}}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"solar.reconstruct","fileId":"f-abcdef012345","settings":{"products":["UNKNOWN"]}}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"sequence.template.save","kind":"bogus","name":"Plan","json":"{}"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"sequence.template.save","kind":"sequence","name":"  ","json":"{}"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"sequence.template.load","kind":"sequence","name":""}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"camera.recordLimit.set","limitType":"TIME","value":0}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"polar.captureSolve","focalLengthMm":0,"pixelSizeUm":2.9}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"polar.captureSolve","focalLengthMm":200,"pixelSizeUm":2.9,"searchRadiusDeg":200}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"plateSolve.file","fileId":"../escape"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"plateSolve.file","fileId":"f-abcdef012345","searchRadiusDeg":200}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"camera.solveCurrent","focalLengthMm":0}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"camera.solveCurrent","blindFallback":"yes"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"focuser.autofocus.start","exposureSeconds":2,"stepSize":50,"offsetSteps":1,"framesPerPosition":1}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"focuser.direction.set","direction":2}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"guide.decAlgorithm.set","algorithm":"PREDICTIVE_RA"}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"guide.rateSidereal.set","value":0.05}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"mount.precisionGoto.start","name":"M31","raHours":0.7,"decDegrees":41,"toleranceArcmin":0}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"camera.solveFits.capture","exposureUs":0}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"file.delete","fileId":"../escape"}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"file.restore","fileId":"../escape"}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"file.trash.delete","fileId":"../escape"}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse("""{"type":"rotator.stepsPerDegree.set","value":0}""")
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"device.coverDefaults.save","openAngle":400,"closedAngle":0,"workingAngle":180}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"planetTracking.configure","mode":"SOFTWARE","fraction":0.1,"detectionIntervalMs":200}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"filterWheel.configure","count":17,"bidirectional":true,"slotNames":[]}"""
            )
        }.isFailure)
        assertTrue(runCatching {
            RemoteCommandCodec.parse(
                """{"type":"stack.target.set","target":"UNKNOWN"}"""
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
        val authority = RemoteControlAuthority(leaseDurationMs = 2_000L, clock = { now })
        var losses = 0
        authority.onLeaseLost = { _, _ -> losses += 1 }

        val passive = authority.observe("sid-a", RemoteSessionRole.CONTROL)
        assertFalse(passive.held)
        assertFalse(passive.isController)

        val first = authority.claim("sid-a", RemoteSessionRole.CONTROL, "instance-a")
        assertTrue(first.granted)
        assertTrue(first.state.isController)
        assertNotNull(first.credential)
        val firstCredential = first.credential!!

        val second = authority.claim("sid-b", RemoteSessionRole.CONTROL, "instance-b")
        assertFalse(second.granted)
        assertFalse(second.state.isController)
        assertTrue(second.state.held)

        val sameInstanceRetry = authority.claim("sid-a", RemoteSessionRole.CONTROL, "instance-a")
        assertTrue(sameInstanceRetry.granted)
        assertNotNull(sameInstanceRetry.credential)
        val retryCredential = sameInstanceRetry.credential!!
        assertFalse(authority.isActive("sid-a", firstCredential))

        // Passive observation must not extend the lease.
        now = 2_900L
        assertTrue(authority.observe("sid-a", RemoteSessionRole.CONTROL, retryCredential).isController)
        now = 3_001L
        assertFalse(authority.heartbeat("sid-a", retryCredential).isController)
        assertFalse(authority.isActive("sid-a", retryCredential))

        val next = authority.claim("sid-b", RemoteSessionRole.CONTROL, "instance-b")
        assertTrue(next.granted)
        val nextCredential = next.credential!!

        // Explicit heartbeat extends the current holder only.
        now = 4_500L
        val heartbeat = authority.heartbeat("sid-b", nextCredential)
        assertTrue(heartbeat.isController)
        now = 6_000L
        assertTrue(authority.isActive("sid-b", nextCredential))

        val viewer = authority.claim("sid-v", RemoteSessionRole.VIEW, "instance-v")
        assertFalse(viewer.granted)

        val takeover = authority.claim(
            "sid-c",
            RemoteSessionRole.CONTROL,
            "instance-c",
            takeover = true
        )
        assertTrue(takeover.granted)
        assertFalse(authority.isActive("sid-b", nextCredential))
        assertTrue(authority.isActive("sid-c", takeover.credential!!))
        val secondSibling = authority.claim("sid-c", RemoteSessionRole.CONTROL, "instance-c2")
        assertFalse(secondSibling.granted)
        assertTrue(authority.isActive("sid-c", takeover.credential!!))
        authority.revoke()
        assertFalse(authority.isActive("sid-c", takeover.credential!!))
        val reacquired = authority.claim("sid-c", RemoteSessionRole.CONTROL, "instance-c2")
        assertTrue(reacquired.granted)
        assertFalse(authority.release("sid-c", takeover.credential))
        assertTrue(authority.release("sid-c", reacquired.credential!!))
        assertFalse(authority.isActive("sid-c", reacquired.credential))
        assertTrue(losses >= 3)
    }

    @Test
    fun commandLedgerReturnsOriginalResultWithoutReexecution() {
        var now = 1_000L
        val ledger = RemoteCommandLedger(maxEntries = 2, retentionMs = 500L) { now }
        var executions = 0
        val first = ledger.executeOnce("sid:1", "command-a", "gain:10") {
            executions++
            """{"ok":true}"""
        }
        val replay = ledger.executeOnce("sid:1", "command-a", "gain:10") {
            executions++
            """{"ok":false}"""
        }
        assertFalse(first.duplicate)
        assertTrue(replay.duplicate)
        assertEquals("""{"ok":true}""", replay.body)
        assertEquals(1, executions)

        val mismatch = ledger.executeOnce("sid:1", "command-a", "gain:20") {
            executions++
            """{"ok":true}"""
        }
        assertTrue(mismatch.fingerprintMismatch)
        assertEquals(1, executions)

        val newEpoch = ledger.executeOnce("sid:2", "command-a", "gain:10") {
            executions++
            """{"ok":true,"epoch":2}"""
        }
        assertFalse(newEpoch.duplicate)
        assertEquals(2, executions)

        now = 1_501L
        val next = ledger.executeOnce("sid:2", "command-a", "gain:10") {
            executions++
            """{"ok":true,"attempt":2}"""
        }
        assertFalse(next.duplicate)
        assertEquals(3, executions)
    }

    @Test
    fun commandLedgerRunsDifferentCommandIdsWhileAnotherIsBlocked() {
        val ledger = RemoteCommandLedger()
        val pool = Executors.newFixedThreadPool(2)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val first = pool.submit(Callable {
                ledger.executeOnce("sid:1", "command-a", "payload-a") {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    "result-a"
                }
            })
            assertTrue("command A did not enter execute", entered.await(3, TimeUnit.SECONDS))

            val second = pool.submit(Callable {
                ledger.executeOnce("sid:1", "command-b", "payload-b") { "result-b" }
            })
            val secondResult = second.get(3, TimeUnit.SECONDS)
            assertEquals("result-b", secondResult.body)
            assertFalse(secondResult.duplicate)
            assertFalse("command A must remain blocked while B completes", first.isDone)

            release.countDown()
            val firstResult = first.get(3, TimeUnit.SECONDS)
            assertEquals("result-a", firstResult.body)
            assertFalse(firstResult.duplicate)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun commandLedgerCoalescesConcurrentSameIdAndReplaysCompletedResult() {
        val ledger = RemoteCommandLedger(maxEntries = 2, retentionMs = 10 * 60_000L)
        val pool = Executors.newFixedThreadPool(2)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executions = AtomicInteger()
        val waiterResult = AtomicReference<RemoteCommandLedgerResult?>()
        val waiterError = AtomicReference<Throwable?>()
        val waiterDone = CountDownLatch(1)
        var waiter: Thread? = null
        try {
            val first = pool.submit(Callable {
                ledger.executeOnce("sid:1", "same-command", "payload") {
                    executions.incrementAndGet()
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    """{"ok":true,"message":"first"}"""
                }
            })
            assertTrue("first command did not enter execute", entered.await(3, TimeUnit.SECONDS))

            val mismatch = ledger.executeOnce("sid:1", "same-command", "other-payload") {
                executions.incrementAndGet()
                "unexpected"
            }
            assertTrue(mismatch.fingerprintMismatch)
            assertEquals(1, executions.get())

            waiter = Thread({
                try {
                    waiterResult.set(
                        ledger.executeOnce("sid:1", "same-command", "payload") {
                            executions.incrementAndGet()
                            "unexpected"
                        }
                    )
                } catch (failure: Throwable) {
                    waiterError.set(failure)
                } finally {
                    waiterDone.countDown()
                }
            }, "command-ledger-waiter").apply { start() }
            val waiting = checkNotNull(waiter)
            awaitThreadState(waiting, waiterDone, Thread.State.WAITING)
            assertFalse(waiterDone.await(100, TimeUnit.MILLISECONDS))

            release.countDown()
            val firstResult = first.get(3, TimeUnit.SECONDS)
            assertTrue(waiterDone.await(3, TimeUnit.SECONDS))
            waiting.join(1_000)
            assertNull(waiterError.get())
            val secondResult = checkNotNull(waiterResult.get())
            assertEquals(firstResult.body, secondResult.body)
            assertFalse(firstResult.duplicate)
            assertTrue(secondResult.duplicate)
            assertEquals(1, executions.get())

            val replay = ledger.executeOnce("sid:1", "same-command", "payload") {
                executions.incrementAndGet()
                "unexpected"
            }
            assertTrue(replay.duplicate)
            assertEquals(firstResult.body, replay.body)
            assertEquals(1, executions.get())
        } finally {
            release.countDown()
            waiter?.interrupt()
            waiter?.join(1_000)
            pool.shutdownNow()
        }
    }

    @Test
    fun commandLedgerClearsInFlightEntryAfterFailureOrCancellation() {
        val ledger = RemoteCommandLedger()
        val pool = Executors.newFixedThreadPool(2)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val waiterFailure = AtomicReference<Throwable?>()
        val waiterDone = CountDownLatch(1)
        var waiter: Thread? = null
        try {
            val first = pool.submit(Callable {
                ledger.executeOnce("sid:1", "cancel-command", "payload") {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    throw CancellationException("execution cancelled")
                }
            })
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            waiter = Thread({
                try {
                    ledger.executeOnce("sid:1", "cancel-command", "payload") {
                        throw AssertionError("waiter must not execute")
                    }
                } catch (failure: Throwable) {
                    waiterFailure.set(failure)
                } finally {
                    waiterDone.countDown()
                }
            }, "command-ledger-cancelled-waiter").apply { start() }
            val waiting = checkNotNull(waiter)
            awaitThreadState(waiting, waiterDone, Thread.State.WAITING)

            release.countDown()
            val firstError = assertThrows(ExecutionException::class.java) {
                first.get(3, TimeUnit.SECONDS)
            }
            assertTrue(firstError.cause is CancellationException)
            assertTrue(waiterDone.await(3, TimeUnit.SECONDS))
            waiting.join(1_000)
            assertTrue(waiterFailure.get() is CancellationException)

            val retriedAfterCancel = pool.submit(Callable {
                ledger.executeOnce("sid:1", "cancel-command", "payload") {
                    """{"ok":true,"attempt":"after-cancel"}"""
                }
            }).get(2, TimeUnit.SECONDS)
            assertFalse(retriedAfterCancel.duplicate)
            assertEquals("""{"ok":true,"attempt":"after-cancel"}""", retriedAfterCancel.body)

            assertThrows(IllegalStateException::class.java) {
                ledger.executeOnce("sid:1", "failure-command", "payload") {
                    throw IllegalStateException("execution failed")
                }
            }
            val retriedAfterFailure = pool.submit(Callable {
                ledger.executeOnce("sid:1", "failure-command", "payload") {
                    """{"ok":true,"attempt":"after-failure"}"""
                }
            }).get(2, TimeUnit.SECONDS)
            assertFalse(retriedAfterFailure.duplicate)
            assertEquals("""{"ok":true,"attempt":"after-failure"}""", retriedAfterFailure.body)
        } finally {
            release.countDown()
            waiter?.interrupt()
            waiter?.join(1_000)
            pool.shutdownNow()
        }
    }

    @Test
    fun commandLedgerBoundsCompletedCacheByCapacityAndRetention() {
        var now = 1_000L
        val ledger = RemoteCommandLedger(maxEntries = 2, retentionMs = 10 * 60_000L) { now }
        val executions = AtomicInteger()
        repeat(3) { index ->
            val result = ledger.executeOnce("sid:1", "capacity-$index", "payload-$index") {
                executions.incrementAndGet()
                "result-$index"
            }
            assertFalse(result.duplicate)
        }
        val stillCached = ledger.executeOnce("sid:1", "capacity-1", "payload-1") {
            executions.incrementAndGet()
            "unexpected"
        }
        assertTrue(stillCached.duplicate)
        assertEquals("result-1", stillCached.body)

        val evictedOldest = ledger.executeOnce("sid:1", "capacity-0", "payload-0") {
            executions.incrementAndGet()
            "result-0-again"
        }
        assertFalse(evictedOldest.duplicate)
        assertEquals("result-0-again", evictedOldest.body)

        now += 10 * 60_000L + 1L
        val expired = ledger.executeOnce("sid:1", "capacity-1", "payload-1") {
            executions.incrementAndGet()
            "result-1-again"
        }
        assertFalse(expired.duplicate)
        assertEquals("result-1-again", expired.body)
        assertEquals(5, executions.get())
    }

    private fun awaitThreadState(
        thread: Thread,
        done: CountDownLatch,
        expected: Thread.State
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (
            thread.state != expected &&
            done.count > 0L &&
            System.nanoTime() < deadline
        ) {
            Thread.sleep(5)
        }
        assertEquals(expected, thread.state)
    }

    @Test
    fun downloadTicketsAreSingleUseAndBoundToSessionFileAndEpoch() {
        var now = 1_000L
        var counter = 0
        val registry = RemoteDownloadTicketRegistry(
            lifetimeMs = 500L,
            clock = { now },
            ticketFactory = { "ticket-${++counter}" }
        )
        val first = registry.issue("sid-a", "f-1", epoch = 7L)
        assertFalse(registry.consume(first.ticket, "sid-b", "f-1", 7L))
        assertFalse(registry.consume(first.ticket, "sid-a", "f-2", 7L))
        assertFalse(registry.consume(first.ticket, "sid-a", "f-1", 8L))
        assertTrue(registry.consume(first.ticket, "sid-a", "f-1", 7L))
        assertFalse(registry.consume(first.ticket, "sid-a", "f-1", 7L))

        val expiring = registry.issue("sid-a", "f-1", 7L)
        now = 1_501L
        assertFalse(registry.consume(expiring.ticket, "sid-a", "f-1", 7L))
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
