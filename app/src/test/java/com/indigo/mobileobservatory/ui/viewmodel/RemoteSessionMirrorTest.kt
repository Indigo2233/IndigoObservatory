package com.indigo.mobileobservatory.ui.viewmodel

import com.indigo.mobileobservatory.accessories.cover.CalibratorState
import com.indigo.mobileobservatory.accessories.cover.CoverState
import com.indigo.mobileobservatory.accessories.power.DewHeaterMode
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.ReadoutMode
import com.indigo.mobileobservatory.guide.GuideCalibrationAdvisory
import com.indigo.mobileobservatory.guide.GuideCalibrationState
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.remote.RemoteAccessoriesTelemetry
import com.indigo.mobileobservatory.remote.RemoteCameraTelemetry
import com.indigo.mobileobservatory.remote.RemoteCaptureTelemetry
import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteCoolingInfo
import com.indigo.mobileobservatory.remote.RemoteCoverTelemetry
import com.indigo.mobileobservatory.remote.RemoteDewHeaterCapabilityTelemetry
import com.indigo.mobileobservatory.remote.RemoteDewHeaterStateTelemetry
import com.indigo.mobileobservatory.remote.RemoteFilterWheelTelemetry
import com.indigo.mobileobservatory.remote.RemoteFocuserTelemetry
import com.indigo.mobileobservatory.remote.RemoteGuideCalibrationTelemetry
import com.indigo.mobileobservatory.remote.RemoteGuideStarTelemetry
import com.indigo.mobileobservatory.remote.RemoteGuideTelemetry
import com.indigo.mobileobservatory.remote.RemoteMountCapabilities
import com.indigo.mobileobservatory.remote.RemoteMountTelemetry
import com.indigo.mobileobservatory.remote.RemoteNativeReadoutMode
import com.indigo.mobileobservatory.remote.RemotePowerBoxCapabilitiesTelemetry
import com.indigo.mobileobservatory.remote.RemotePowerBoxTelemetry
import com.indigo.mobileobservatory.remote.RemotePowerBoxTelemetryState
import com.indigo.mobileobservatory.remote.RemotePowerOutputTelemetry
import com.indigo.mobileobservatory.remote.RemoteRoiTelemetry
import com.indigo.mobileobservatory.remote.RemoteRotatorTelemetry
import com.indigo.mobileobservatory.remote.RemoteSequenceRowTelemetry
import com.indigo.mobileobservatory.remote.RemoteSequenceTargetTelemetry
import com.indigo.mobileobservatory.remote.RemoteSequenceTelemetry
import com.indigo.mobileobservatory.remote.RemoteStackTelemetry
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.stacking.CalibrationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSessionMirrorTest {
    private fun connectedState(
        camera: RemoteCameraTelemetry = RemoteCameraTelemetry(),
        guide: RemoteGuideTelemetry = RemoteGuideTelemetry(),
        mount: RemoteMountTelemetry = RemoteMountTelemetry(),
        focuser: RemoteFocuserTelemetry = RemoteFocuserTelemetry(),
        sequence: RemoteSequenceTelemetry = RemoteSequenceTelemetry(),
        stack: RemoteStackTelemetry = RemoteStackTelemetry(),
        accessories: RemoteAccessoriesTelemetry = RemoteAccessoriesTelemetry(),
        capture: RemoteCaptureTelemetry = RemoteCaptureTelemetry()
    ): RemoteClientState = RemoteClientState(
        phase = RemoteClientPhase.CONNECTED,
        camera = camera,
        guide = guide,
        mount = mount,
        focuser = focuser,
        sequence = sequence,
        stack = stack,
        accessories = accessories,
        capture = capture
    )

    @Test
    fun cameraTelemetryMapsIntoNativeCameraControls() {
        val state = connectedState(
            camera = RemoteCameraTelemetry(
                state = "connected",
                name = "Uranus-C PRO",
                sensorName = "IMX585",
                serialNumber = "SN-1",
                maxBitDepth = 16,
                pixelSizeUm = 2.9f,
                width = 3840,
                height = 2160,
                imagingWidth = 1920,
                imagingHeight = 1080,
                exposureUs = 2_000_000f,
                gain = 120f,
                offset = 120f,
                offsetMin = 0f,
                offsetMax = 300f,
                offsetLabel = "Black level",
                offsetStep = 5f,
                binning = 2,
                pixelFormat = "BAYER_RG16",
                supportedPixelFormats = listOf("BAYER_RG16", "MONO16", "INVALID"),
                readoutMode = "HCG",
                supportedReadoutModes = listOf("NORMAL", "HCG"),
                nativeReadoutModes = listOf(RemoteNativeReadoutMode("m1", "Mode 1")),
                nativeReadoutModeId = "m1",
                usbBandwidth = 45,
                usbBandwidthMin = 10,
                usbBandwidthMax = 90,
                roi = RemoteRoiTelemetry(10, 20, 1000, 800),
                coolingInfo = RemoteCoolingInfo(true, true, -100, 200, 120),
                coolerOn = true,
                targetTempTenths = -50,
                sensorTempTenths = 15,
                coolingPowerPct = 60f,
                rampStatus = "cooling"
            )
        )
        assertTrue(state.isRemoteActive)
        val info = remoteCameraInfo(state)
        assertNotNull(info)
        assertEquals("Uranus-C PRO", info!!.name)
        assertEquals("IMX585", info.sensorName)
        assertEquals(3840, info.sensorWidth)
        assertEquals("SN-1", info.serialNumber)
        assertTrue(remoteConnectionState(state) is ConnectionState.Connected)
        assertEquals(PixelFormat.BAYER_RG16, remotePixelFormat(state))
        assertEquals(
            listOf(PixelFormat.BAYER_RG16, PixelFormat.MONO16),
            remoteSupportedPixelFormats(state)
        )
        assertEquals(ReadoutMode.HCG, remoteReadoutMode(state))
        assertEquals(listOf(ReadoutMode.NORMAL, ReadoutMode.HCG), remoteSupportedReadoutModes(state))
        assertEquals("Mode 1", remoteNativeReadoutModes(state).single().displayName)
        assertEquals(45, remoteUsbBandwidth(state))
        assertEquals(10..90, remoteUsbBandwidthRange(state))
        val cooling = remoteCoolingInfo(state.camera.coolingInfo)
        assertNotNull(cooling)
        assertTrue(cooling!!.hasTec)
        assertEquals(-50, state.camera.targetTempTenths)
        assertEquals(120f, state.camera.offset)
        assertEquals(5f, state.camera.offsetStep)
        assertEquals(1920, remoteImagingWidth(state))
        assertEquals(1080, remoteImagingHeight(state))
        val fallback = state.copy(camera = state.camera.copy(imagingWidth = null, imagingHeight = null))
        assertEquals(3840, remoteImagingWidth(fallback))
        assertEquals(2160, remoteImagingHeight(fallback))
    }

    @Test
    fun captureSelectionMapsTargetCalibrationAndFormat() {
        val state = connectedState(
            capture = RemoteCaptureTelemetry(
                targetName = "M42",
                calibration = "DARK",
                captureFormat = "FITS",
                recordFormat = "SER"
            )
        )
        val selection = remoteCaptureSelection(state)
        assertEquals("M42", selection.targetName)
        assertEquals(CalibrationType.DARK, selection.calibration)
        assertEquals("FITS", state.capture.captureFormat)
        assertEquals("SER", state.capture.recordFormat)
    }

    @Test
    fun guideTelemetryMapsImageStarsAndCalibration() {
        val stars = listOf(
            RemoteGuideStarTelemetry(100.5f, 200.5f, snr = 32f, radiusPx = 3.5f, saturated = false)
        )
        val state = connectedState(
            guide = RemoteGuideTelemetry(
                connected = true,
                running = true,
                calibrating = false,
                locked = true,
                exposing = true,
                exposureRequested = true,
                status = "guiding",
                exposureUs = 1_500_000f,
                gain = 20f,
                pixelFormat = "MONO16",
                supportedPixelFormats = listOf("MONO8", "MONO16"),
                calibrationState = "COMPLETE",
                calibration = RemoteGuideCalibrationTelemetry(
                    eastXPerMs = 0.001f,
                    eastYPerMs = 0.002f,
                    northXPerMs = 0.003f,
                    northYPerMs = 0.004f,
                    pulseMs = 1200,
                    advisories = listOf("FIT_RESIDUAL")
                ),
                stars = stars,
                referenceStars = stars,
                primaryStar = stars.single()
            )
        )
        assertTrue(remoteGuideConnectionState(state) is ConnectionState.Connected)
        assertEquals(100.5f, remoteGuidePrimaryStar(state)?.x)
        assertEquals(32f, remoteGuidePrimaryStar(state)?.snr)
        assertEquals(1, remoteGuideStars(state).size)
        assertEquals(1, remoteGuideReferenceStars(state).size)
        assertEquals(GuideCalibrationState.COMPLETE, remoteGuideCalibrationState(state))
        val calibration = remoteGuideCalibration(state)
        assertNotNull(calibration)
        assertEquals(1200, calibration!!.pulseMs)
        assertEquals(listOf(GuideCalibrationAdvisory.FIT_RESIDUAL), calibration.advisories)
        assertEquals(2.236068f, calibration.eastRatePxPerSec, 0.001f)
        assertNull(remoteGuideDisplayFrame(state, null))
    }

    @Test
    fun mountFocuserSequenceAndStackMapIntoNativeState() {
        val state = connectedState(
            mount = RemoteMountTelemetry(
                state = "connected",
                motion = "GOTO",
                motionLabel = "Slewing to M42",
                manualDirection = "EAST",
                trackingEnabled = true,
                trackingRate = "SIDEREAL",
                slewRate = "RATE_16X",
                busy = true,
                raHours = 5.588,
                decDegrees = -5.391,
                siteLatitudeDeg = 31.2,
                siteLongitudeDeg = 121.5,
                capabilities = RemoteMountCapabilities(
                    readCoordinates = true,
                    goto = true,
                    sync = true,
                    tracking = true,
                    manualMove = true,
                    home = true,
                    setHome = true,
                    readSite = true,
                    writeSite = true,
                    readTime = true,
                    writeTime = true
                )
            ),
            focuser = RemoteFocuserTelemetry(
                connected = true,
                position = 1234,
                moving = true,
                temperatureC = 12.5f
            ),
            sequence = RemoteSequenceTelemetry(
                phase = "running",
                title = "M42",
                framesDone = 3,
                plannedFrames = 10,
                rows = listOf(RemoteSequenceRowTelemetry(30.0, 100, 10, "L"))
            ),
            stack = RemoteStackTelemetry(
                phase = "running",
                received = 10,
                accepted = 8,
                rejected = 1,
                dropped = 1,
                exposureSeconds = 30.0,
                stars = 120,
                rmsPixels = 0.8,
                rotationDegrees = 0.2,
                processingMs = 450.0
            )
        )
        assertEquals(MountConnectionState.Connected, remoteMountConnectionState(state))
        val motion = remoteMountMotionState(state)
        assertEquals(MountMotionType.GOTO, motion.type)
        assertTrue(motion.slewing)
        assertTrue(motion.holdStop)
        assertEquals(5.588, remoteMountCoordinates(state)?.raHours)
        val caps = remoteMountCapabilities(state)
        assertTrue(caps.goto)
        assertTrue(caps.home)
        assertEquals(31.2, remoteMountSite(state)?.latitudeDeg)
        assertEquals(16, state.mount.slewRate?.let { it.removePrefix("RATE_").removeSuffix("X").toInt() })

        val info = remoteFocuserInfo(state.focuser.info)
        assertNull(info)
        assertEquals(1234, state.focuser.position)

        val run = remoteSequenceRunState(state)
        assertEquals(SequencePhase.Running, run.phase)
        assertEquals(3, run.framesDone)
        val draft = remoteSimpleSequenceDraft(state)
        assertEquals("M42", draft.title)
        assertEquals(1, draft.rows.size)
        assertEquals(30.0, draft.rows.single().exposureSeconds, 0.001)
        assertEquals("L", draft.rows.single().filterName)

        val live = remoteLiveStackState(state)
        assertEquals(LiveStackPhase.RUNNING, live.phase)
        assertEquals(8L, live.accepted)
        assertEquals(1L, live.rejected)
        assertEquals(120, live.stars)
    }

    @Test
    fun accessoryTelemetryMapsFilterCoverRotatorAndPowerBox() {
        val state = connectedState(
            accessories = RemoteAccessoriesTelemetry(
                filterWheel = RemoteFilterWheelTelemetry(
                    connected = true,
                    name = "EFW",
                    slotCount = 5,
                    position = 2,
                    slotNames = listOf("L", "R", "G", "B", "Ha"),
                    moving = false,
                    bidirectional = true
                ),
                cover = RemoteCoverTelemetry(
                    connected = true,
                    deviceInfo = "Flat Panel",
                    coverState = "OPEN",
                    calibratorState = "OFF",
                    brightness = 42,
                    maxBrightness = 255
                ),
                rotator = RemoteRotatorTelemetry(
                    connected = true,
                    deviceInfo = "CAA",
                    angleDegrees = 45.5,
                    positionSteps = 910,
                    moving = false,
                    stepsPerDegree = 20,
                    stepsPerDegreeFromBoard = true,
                    supportsStepConfiguration = true,
                    reversed = false,
                    hold = true,
                    supportsHold = true
                ),
                powerBox = RemotePowerBoxTelemetry(
                    connected = true,
                    capabilities = RemotePowerBoxCapabilitiesTelemetry(
                        identity = "Gemini",
                        firmware = 3,
                        dcOutputs = listOf(RemotePowerOutputTelemetry("DC", 0, 2)),
                        dewHeaters = listOf(
                            RemoteDewHeaterCapabilityTelemetry(
                                index = 0,
                                commandAddress = 10,
                                supportedModes = listOf("AUTOMATIC", "MANUAL_PWM"),
                                supportsEnabledSwitch = true,
                                manualOutputMaximum = 100
                            )
                        ),
                        hasAmbientSensor = true,
                        hasDeviceTemperatureSensor = true,
                        canControlOutputs = true
                    ),
                    telemetry = RemotePowerBoxTelemetryState(
                        statusFormat = "EXTENDED",
                        dcOutputs = listOf(true),
                        usbOutputs = emptyList(),
                        dewHeaters = listOf(
                            RemoteDewHeaterStateTelemetry(true, "AUTOMATIC", 55.0)
                        ),
                        ambientTemperatureC = 12.5,
                        humidityPercent = 40.0
                    ),
                    interfaceNames = mapOf("dc:2" to "Camera")
                )
            )
        )
        val wheel = remoteFilterWheelInfo(state)
        assertNotNull(wheel)
        assertEquals("EFW", wheel!!.name)
        assertEquals(5, wheel.slotCount)
        assertEquals(CoverState.OPEN, remoteCoverState(state))
        assertEquals(CalibratorState.OFF, remoteCalibratorState(state))

        val capabilities = remotePowerBoxCapabilities(state)
        assertNotNull(capabilities)
        assertEquals("Gemini", capabilities!!.identity)
        assertEquals(1, capabilities.dcOutputs.size)
        assertEquals(setOf(DewHeaterMode.AUTOMATIC, DewHeaterMode.MANUAL_PWM), capabilities.dewHeaters.single().supportedModes)
        val telemetry = remotePowerBoxTelemetry(state)
        assertNotNull(telemetry)
        assertEquals(listOf(true), telemetry!!.dcOutputs)
        assertEquals(DewHeaterMode.AUTOMATIC, telemetry.dewHeaters.single().mode)
        assertEquals(55.0, telemetry.dewHeaters.single().outputValue, 0.001)
        assertEquals(12.5, telemetry.ambientTemperatureC ?: 0.0, 0.001)
        assertFalse(state.accessories.rotator.moving)
        assertEquals(45.5, state.accessories.rotator.angleDegrees, 0.001)
    }

    @Test
    fun stoppedClientIsNotRemoteActive() {
        assertFalse(RemoteClientState().isRemoteActive)
        assertFalse(RemoteClientState(phase = RemoteClientPhase.ERROR).isRemoteActive)
        assertTrue(RemoteClientState(phase = RemoteClientPhase.CONNECTED).isRemoteActive)
        assertTrue(RemoteClientState(phase = RemoteClientPhase.RECONNECTING).isRemoteActive)
    }

    @Test
    fun fullSimpleSequenceDraftIsMirroredFromHostTelemetry() {
        val state = connectedState(
            sequence = RemoteSequenceTelemetry(
                phase = "paused",
                requiresSkip = true,
                title = "Mosaic plan",
                raHours = 5.588,
                decDegrees = -5.391,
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
                rows = listOf(
                    RemoteSequenceRowTelemetry(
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
                targets = listOf(
                    RemoteSequenceTargetTelemetry(
                        name = "M42",
                        raHours = 5.588,
                        decDegrees = -5.391,
                        positionAngleDeg = 20.0,
                        enabled = false,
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
                )
            )
        )
        assertTrue(state.sequence.requiresSkip)
        val draft = remoteSimpleSequenceDraft(state)
        assertEquals("Mosaic plan", draft.title)
        assertEquals(15.5, draft.positionAngleDeg, 0.001)
        assertEquals(-10.0, draft.coolToC ?: 0.0, 0.001)
        assertTrue(draft.slewBefore && draft.centerBefore && draft.guideBefore &&
            draft.autofocusBefore && draft.rotateBefore)
        assertEquals(3, draft.ditherEvery)
        assertEquals(4.5, draft.ditherPixels, 0.001)
        assertEquals(25.0, draft.altitudeEndDeg ?: 0.0, 0.001)
        assertTrue(draft.endStopGuide && draft.endWarm && draft.endStopTracking &&
            draft.endGoHome && draft.endCloseCover)
        val row = draft.rows.single()
        assertEquals("L", row.filterName)
        assertEquals(12, row.offset)
        assertEquals(2, row.binX)
        assertEquals(2, row.binY)
        assertEquals("DARK", row.imageType)
        assertFalse(row.enabled)
        val target = draft.targets.single()
        assertEquals("M42", target.name)
        assertEquals(20.0, target.positionAngleDeg, 0.001)
        assertFalse(target.enabled)
        assertEquals(3, target.mosaicColumns)
        assertEquals("Orion", target.mosaicPlanName)
    }
}
