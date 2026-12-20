package com.indigo.mobileobservatory.ui.viewmodel

import com.indigo.mobileobservatory.accessories.cover.CalibratorState
import com.indigo.mobileobservatory.accessories.cover.CoverState
import com.indigo.mobileobservatory.accessories.power.DewHeaterMode
import com.indigo.mobileobservatory.accessories.SerialAccessoryRole
import com.indigo.mobileobservatory.accessories.focuser.AutofocusIssue
import com.indigo.mobileobservatory.accessories.focuser.AutofocusPhase
import com.indigo.mobileobservatory.camera.AccessoryType
import com.indigo.mobileobservatory.camera.AutoExposureMode
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.camera.FrameProcessor
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.ReadoutMode
import com.indigo.mobileobservatory.guide.GuideCalibrationAdvisory
import com.indigo.mobileobservatory.guide.GuideCalibrationState
import com.indigo.mobileobservatory.guide.GuideAlgorithm
import com.indigo.mobileobservatory.mount.MountAccessMode
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.mount.MountProtocolType
import com.indigo.mobileobservatory.mount.MountTransportType
import com.indigo.mobileobservatory.mount.PrecisionGotoPhase
import com.indigo.mobileobservatory.mount.SkyWatcherMountMode
import com.indigo.mobileobservatory.remote.RemoteAccessoriesTelemetry
import com.indigo.mobileobservatory.remote.RemoteAccessoryDeviceTelemetry
import com.indigo.mobileobservatory.remote.RemoteAutofocusFitTelemetry
import com.indigo.mobileobservatory.remote.RemoteAutofocusMeasurementTelemetry
import com.indigo.mobileobservatory.remote.RemoteAutofocusSampleTelemetry
import com.indigo.mobileobservatory.remote.RemoteAutofocusTelemetry
import com.indigo.mobileobservatory.remote.RemoteCameraTelemetry
import com.indigo.mobileobservatory.remote.RemoteCameraDeviceTelemetry
import com.indigo.mobileobservatory.remote.RemoteCameraDefaultsTelemetry
import com.indigo.mobileobservatory.remote.RemoteCaptureTelemetry
import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteCoolingInfo
import com.indigo.mobileobservatory.remote.RemoteCoverTelemetry
import com.indigo.mobileobservatory.remote.RemoteCoverDefaultsTelemetry
import com.indigo.mobileobservatory.remote.RemoteDevicesTelemetry
import com.indigo.mobileobservatory.remote.RemoteDewHeaterCapabilityTelemetry
import com.indigo.mobileobservatory.remote.RemoteDewHeaterStateTelemetry
import com.indigo.mobileobservatory.remote.RemoteFilterWheelTelemetry
import com.indigo.mobileobservatory.remote.RemoteFocuserTelemetry
import com.indigo.mobileobservatory.remote.RemoteFocuserDefaultsTelemetry
import com.indigo.mobileobservatory.remote.RemoteGuideCalibrationTelemetry
import com.indigo.mobileobservatory.remote.RemoteGuideFilterParametersTelemetry
import com.indigo.mobileobservatory.remote.RemoteGuideGeometryTelemetry
import com.indigo.mobileobservatory.remote.RemoteGuideStarTelemetry
import com.indigo.mobileobservatory.remote.RemoteGuideTelemetry
import com.indigo.mobileobservatory.remote.RemoteHostTelemetry
import com.indigo.mobileobservatory.remote.RemoteMountBluetoothDeviceTelemetry
import com.indigo.mobileobservatory.remote.RemoteMountCapabilities
import com.indigo.mobileobservatory.remote.RemoteMountTelemetry
import com.indigo.mobileobservatory.remote.RemoteMountUsbDeviceTelemetry
import com.indigo.mobileobservatory.remote.RemoteNativeReadoutMode
import com.indigo.mobileobservatory.remote.RemotePlanetDiagnosticsTelemetry
import com.indigo.mobileobservatory.remote.RemotePlanetObservationTelemetry
import com.indigo.mobileobservatory.remote.RemotePlanetPointTelemetry
import com.indigo.mobileobservatory.remote.RemotePlanetTrackingTelemetry
import com.indigo.mobileobservatory.remote.RemotePrecisionGotoTelemetry
import com.indigo.mobileobservatory.remote.RemotePowerBoxCapabilitiesTelemetry
import com.indigo.mobileobservatory.remote.RemotePowerBoxTelemetry
import com.indigo.mobileobservatory.remote.RemotePowerBoxTelemetryState
import com.indigo.mobileobservatory.remote.RemotePowerOutputTelemetry
import com.indigo.mobileobservatory.remote.RemoteRecordingTelemetry
import com.indigo.mobileobservatory.remote.RemoteRoiTelemetry
import com.indigo.mobileobservatory.remote.RemoteRotatorTelemetry
import com.indigo.mobileobservatory.remote.RemoteSequenceRowTelemetry
import com.indigo.mobileobservatory.remote.RemoteSequenceTargetTelemetry
import com.indigo.mobileobservatory.remote.RemoteSequenceTelemetry
import com.indigo.mobileobservatory.remote.RemoteSolarScanTelemetry
import com.indigo.mobileobservatory.remote.RemoteSolarTrialTelemetry
import com.indigo.mobileobservatory.remote.RemoteStackTelemetry
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.solar.SolarScanDirection
import com.indigo.mobileobservatory.solar.SolarScanPhase
import com.indigo.mobileobservatory.solar.SolarSlitMode
import com.indigo.mobileobservatory.solar.SolarSlitModeRecord
import com.indigo.mobileobservatory.solar.SolarSlitStatus
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.stacking.CalibrationType
import com.indigo.mobileobservatory.stacking.SerCfaInterpretation
import com.indigo.mobileobservatory.ui.components.RecordLimitType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

class RemoteSessionMirrorTest {
    private fun connectedState(
        camera: RemoteCameraTelemetry = RemoteCameraTelemetry(),
        guide: RemoteGuideTelemetry = RemoteGuideTelemetry(),
        mount: RemoteMountTelemetry = RemoteMountTelemetry(),
        focuser: RemoteFocuserTelemetry = RemoteFocuserTelemetry(),
        sequence: RemoteSequenceTelemetry = RemoteSequenceTelemetry(),
        stack: RemoteStackTelemetry = RemoteStackTelemetry(),
        accessories: RemoteAccessoriesTelemetry = RemoteAccessoriesTelemetry(),
        capture: RemoteCaptureTelemetry = RemoteCaptureTelemetry(),
        devices: RemoteDevicesTelemetry = RemoteDevicesTelemetry(),
        recording: RemoteRecordingTelemetry = RemoteRecordingTelemetry(),
        autofocus: RemoteAutofocusTelemetry = RemoteAutofocusTelemetry(),
        planetTracking: RemotePlanetTrackingTelemetry = RemotePlanetTrackingTelemetry()
    ): RemoteClientState = RemoteClientState(
        phase = RemoteClientPhase.CONNECTED,
        camera = camera,
        guide = guide,
        mount = mount,
        focuser = focuser,
        sequence = sequence,
        stack = stack,
        accessories = accessories,
        capture = capture,
        devices = devices,
        recording = recording,
        autofocus = autofocus,
        planetTracking = planetTracking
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
                rampStatus = "cooling",
                cfa = "RGGB"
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
        assertEquals(SerCfaInterpretation.RGGB, remoteCameraCfa(state))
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
    fun guideConfigurationAndGeometryMapIntoNativeSettings() {
        val state = connectedState(
            guide = RemoteGuideTelemetry(
                readoutMode = "HCG",
                supportedReadoutModes = listOf("NORMAL", "HCG"),
                nativeReadoutModes = listOf(RemoteNativeReadoutMode("g-mode", "Guide Mode")),
                nativeReadoutModeId = "g-mode",
                calibrationSteps = 15,
                calibrationDistancePx = 30f,
                calibrationPulseMs = 900,
                rateSidereal = 0.75f,
                backlashEnabled = false,
                focalLengthMm = 180f,
                algorithm = "LOW_PASS",
                decAlgorithm = "HYSTERESIS",
                raAggressiveness = 0.6f,
                decAggressiveness = 0.8f,
                minMovePx = 0.3f,
                decMinMovePx = 0.25f,
                filterParameters = RemoteGuideFilterParametersTelemetry(
                    hysteresis = 0.2,
                    slopeWeight = 7.0,
                    fastSwitch = false,
                    predictionGain = 0.4,
                    periodSeconds = 300.0,
                    estimatePeriod = false,
                    exposureFactor = 3.0
                ),
                decFilterParameters = RemoteGuideFilterParametersTelemetry(
                    hysteresis = 0.15,
                    slopeWeight = 4.0,
                    fastSwitch = true,
                    predictionGain = 0.6,
                    periodSeconds = 150.0,
                    estimatePeriod = true,
                    exposureFactor = 2.5
                ),
                multiStarEnabled = false,
                reverseRa = true,
                reverseDec = true,
                geometry = RemoteGuideGeometryTelemetry(
                    pixelSizeUm = 3.76f,
                    widthPx = 1920,
                    heightPx = 1080,
                    binning = 2,
                    deviceId = "guide-device",
                    axisPixelX = 960.0,
                    axisPixelY = 540.0,
                    axisKnown = true
                )
            )
        )
        assertEquals(ReadoutMode.HCG, remoteGuideReadoutMode(state))
        assertEquals(listOf(ReadoutMode.NORMAL, ReadoutMode.HCG), remoteGuideReadoutModes(state))
        assertEquals("Guide Mode", remoteGuideNativeReadoutModes(state).single().displayName)
        assertEquals("g-mode", remoteGuideNativeReadoutId(state))
        assertEquals(GuideAlgorithm.LOW_PASS, remoteGuideAlgorithm(state, dec = false))
        assertEquals(GuideAlgorithm.HYSTERESIS, remoteGuideAlgorithm(state, dec = true))
        val filter = remoteGuideFilterParameters(state.guide.filterParameters)
        assertEquals(0.2, filter.hysteresis, 0.0001)
        assertEquals(7.0, filter.slopeWeight, 0.0001)
        assertFalse(filter.fastSwitch)
        assertEquals(0.4, filter.predictionGain, 0.0001)
        assertEquals(300.0, filter.periodSeconds, 0.0001)
        assertFalse(filter.estimatePeriod)
        assertEquals(3.0, filter.exposureFactor, 0.0001)
        val decFilter = remoteGuideFilterParameters(state.guide.decFilterParameters)
        assertEquals(2.5, decFilter.exposureFactor, 0.0001)
        val geometry = remoteGuideGeometry(state)
        assertNotNull(geometry)
        assertEquals(3.76f, geometry!!.pixelSizeUm)
        assertEquals(1920, geometry.widthPx)
        assertEquals(1080, geometry.heightPx)
        assertEquals(2, geometry.binning)
        assertEquals("guide-device", geometry.deviceId)
        assertTrue(geometry.axisKnown)
        assertEquals(960.0, geometry.axisPixelX ?: 0.0, 0.0001)
        assertEquals(540.0, geometry.axisPixelY ?: 0.0, 0.0001)
    }

    @Test
    fun mountConfigurationAndPrecisionGotoMapIntoNativeState() {
        val state = connectedState(
            camera = RemoteCameraTelemetry(
                state = "connected",
                roiSensorScale = 2,
                exposureMinUs = 1_000f,
                exposureMaxUs = 3_600_000_000f
            ),
            mount = RemoteMountTelemetry(
                state = "connected",
                host = "192.168.1.50",
                port = "4030",
                transport = "SYNSCAN_WIFI",
                protocol = "SKYWATCHER",
                accessMode = "READ_ONLY",
                synScanHost = "192.168.1.40",
                synScanPort = "11880",
                skyWatcherMode = "ALTAZ",
                usbDeviceId = 12,
                baudRate = "115200",
                bluetoothAddress = "AA:BB:CC:DD:EE:FF",
                detectedInfo = "SynScan Wi-Fi",
                timeEpochMillis = 1_700_000_000_000L,
                usbDevices = listOf(RemoteMountUsbDeviceTelemetry(12, "USB-Serial", 1, 2)),
                bluetoothDevices = listOf(RemoteMountBluetoothDeviceTelemetry(
                    "AA:BB:CC:DD:EE:FF", "EQ6-R"
                )),
                precisionGoto = RemotePrecisionGotoTelemetry(
                    phase = "CORRECTING",
                    targetName = "M31",
                    iteration = 2,
                    maxIterations = 5,
                    errorArcmin = 0.8,
                    solvedRaHours = 0.71,
                    solvedDecDeg = 41.26,
                    message = "Centering"
                ),
                capabilities = RemoteMountCapabilities(
                    readCoordinates = true,
                    goto = true,
                    readTime = true,
                    writeTime = true,
                    siteUsesLocalConfiguration = true
                )
            )
        )
        assertEquals(MountTransportType.SYNSCAN_WIFI, remoteMountTransport(state))
        assertEquals(MountProtocolType.SKYWATCHER, remoteMountProtocol(state))
        assertEquals(MountAccessMode.READ_ONLY, remoteMountAccessMode(state))
        assertEquals(SkyWatcherMountMode.ALTAZ, remoteSkyWatcherMountMode(state))
        assertEquals("USB-Serial", remoteMountUsbDevices(state).single().label)
        assertEquals(1, remoteMountUsbDevices(state).single().vendorId)
        assertEquals("EQ6-R", remoteMountBluetoothDevices(state).single().label)
        assertEquals(1_700_000_000_000L, remoteMountTime(state)?.epochMillis)
        val capabilities = remoteMountCapabilities(state)
        assertTrue(capabilities.siteUsesLocalConfiguration)
        assertTrue(capabilities.readTime)
        val progress = remotePrecisionGotoProgress(state)
        assertEquals(PrecisionGotoPhase.CORRECTING, progress.phase)
        assertEquals("M31", progress.targetName)
        assertEquals(2, progress.iteration)
        assertEquals(5, progress.maxIterations)
        assertEquals(0.8, progress.errorArcmin ?: 0.0, 0.0001)
        assertEquals(0.71, progress.solvedRaHours ?: 0.0, 0.0001)
        assertEquals(41.26, progress.solvedDecDeg ?: 0.0, 0.0001)
        assertEquals("Centering", progress.message)
        assertEquals(2, state.camera.roiSensorScale)
    }

    @Test
    fun deviceDefaultsMapIntoNativeSettings() {
        val state = connectedState(
            camera = RemoteCameraTelemetry(
                state = "connected",
                defaults = RemoteCameraDefaultsTelemetry(
                    readoutMode = "HCG",
                    nativeReadoutModeId = "mode-a",
                    gain = 120f,
                    offset = 20f,
                    pixelFormat = "MONO16",
                    includeOverscan = true
                )
            ),
            focuser = RemoteFocuserTelemetry(
                connected = true,
                defaults = RemoteFocuserDefaultsTelemetry(
                    fineStep = 10,
                    coarseStep = 50,
                    maxStep = 2000,
                    direction = 1,
                    backlashSteps = 15,
                    backlashDirection = 1
                )
            ),
            accessories = RemoteAccessoriesTelemetry(
                cover = RemoteCoverTelemetry(
                    connected = true,
                    defaults = RemoteCoverDefaultsTelemetry(
                        openAngle = 180,
                        closedAngle = 0,
                        workingAngle = 180,
                        brightness = 64
                    )
                )
            )
        )
        val camera = remoteCameraDefaults(state.camera.defaults)
        assertNotNull(camera)
        assertEquals(ReadoutMode.HCG, camera!!.readoutMode)
        assertEquals("mode-a", camera.nativeReadoutModeId)
        assertEquals(120f, camera.gain)
        assertEquals(20f, camera.offset)
        assertEquals(PixelFormat.MONO16, camera.pixelFormat)
        assertTrue(camera.includeOverscan)
        val focuser = remoteFocuserDefaults(state.focuser.defaults)
        assertNotNull(focuser)
        assertEquals(10, focuser!!.fineStep)
        assertEquals(50, focuser.coarseStep)
        assertEquals(2000, focuser.maxStep)
        assertEquals(1, focuser.direction)
        assertEquals(15, focuser.backlashSteps)
        assertEquals(1, focuser.backlashDirection)
        val cover = remoteCoverDefaults(state.accessories.cover.defaults)
        assertNotNull(cover)
        assertEquals(180, cover!!.openAngle)
        assertEquals(0, cover.closedAngle)
        assertEquals(180, cover.workingAngle)
        assertEquals(64, cover.brightness)
    }

    @Test
    fun planetTrackingTelemetryMapsIntoNativeUiState() {
        val state = connectedState(
            planetTracking = RemotePlanetTrackingTelemetry(
                mode = "CONTINUOUS",
                fraction = 0.5,
                phase = "READY",
                width = 1920,
                height = 1080,
                target = RemotePlanetObservationTelemetry(
                    x = 960.0,
                    y = 540.0,
                    radius = 12.0,
                    halfWidth = 14.0,
                    halfHeight = 13.0
                ),
                crop = com.indigo.mobileobservatory.remote.RemoteRoiTelemetry(480, 270, 960, 540),
                detail = "tracking",
                diagnostics = RemotePlanetDiagnosticsTelemetry(
                    axis = "WEST",
                    step = 2,
                    destination = RemotePlanetPointTelemetry(30.0, -12.0),
                    corrections = 3,
                    beforePx = 4.5,
                    afterPx = 0.8
                ),
                detectionIntervalMs = 100,
                outputBin = 2,
                hasFreshMountTarget = true,
                mountAvailable = true
            )
        )
        val ui = remotePlanetCaptureUi(state)
        assertEquals(com.indigo.mobileobservatory.planet.PlanetTrackingMode.CONTINUOUS, ui.mode)
        assertEquals(0.5, ui.fraction, 0.0001)
        assertEquals(PlanetPhase.READY, ui.phase)
        assertEquals(1920, ui.width)
        assertEquals(1080, ui.height)
        assertEquals(960.0, ui.target?.x ?: 0.0, 0.0001)
        assertEquals(14.0, ui.target?.halfWidth ?: 0.0, 0.0001)
        assertEquals(480, ui.crop?.x)
        assertEquals(960, ui.crop?.width)
        assertEquals("tracking", ui.detail)
        assertEquals(com.indigo.mobileobservatory.guide.GuideCalibrationPhase.WEST, ui.diagnostics.axis)
        assertEquals(2, ui.diagnostics.step)
        assertEquals(30.0, ui.diagnostics.destination?.x ?: 0.0, 0.0001)
        assertEquals(-12.0, ui.diagnostics.destination?.y ?: 0.0, 0.0001)
        assertEquals(3, ui.diagnostics.corrections)
        assertEquals(4.5, ui.diagnostics.beforePx ?: 0.0, 0.0001)
        assertEquals(0.8, ui.diagnostics.afterPx ?: 0.0, 0.0001)
        assertEquals(100, ui.detectionIntervalMs)
        assertEquals(2, ui.outputBin)
        assertTrue(ui.hasFreshMountTarget)
        assertTrue(state.planetTracking.mountAvailable)
    }

    @Test
    fun remoteMountKeepsDeviceErrorsAndUsesHostStopPresentation() {
        val state = connectedState(mount = RemoteMountTelemetry(
            state = "error", connectionMessage = "USB disconnected",
            motion = "GOTO", showsGlobalStop = false
        ))
        assertEquals("USB disconnected", (remoteMountConnectionState(state) as MountConnectionState.Error).message)
        assertFalse(remoteMountMotionState(state).showsGlobalStop)
        assertTrue(remoteMountMotionState(state.copy(mount = state.mount.copy(showsGlobalStop = true))).showsGlobalStop)
        val moving = remoteMountMotionState(state.copy(mount = state.mount.copy(
            motion = "manual", manualDirection = "north", showsGlobalStop = true
        )))
        assertEquals("NORTH", moving.manualDirection?.name)
        assertFalse(moving.showsGlobalStop)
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
                target = "PLANETARY",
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
        assertEquals(com.indigo.mobileobservatory.stacking.StackTarget.PLANETARY, remoteStackTarget(state))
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

    @Test
    fun deviceDiscoveryTelemetryMapsToNativeChoices() {
        val state = connectedState(
            devices = RemoteDevicesTelemetry(
                mainCameras = listOf(
                    RemoteCameraDeviceTelemetry(
                        index = 0,
                        name = "Uranus-C PRO",
                        serialNumber = "SN-MAIN",
                        brand = "ZWO"
                    )
                ),
                guideCameras = listOf(
                    RemoteCameraDeviceTelemetry(
                        index = 1,
                        name = "Guide Camera",
                        serialNumber = "SN-GUIDE",
                        brand = "TOUPCAM"
                    )
                ),
                accessories = listOf(
                    RemoteAccessoryDeviceTelemetry(
                        name = "EFW",
                        type = "FILTER_WHEEL",
                        usbDeviceId = 42,
                        serialRoles = listOf("FOCUSER"),
                        probing = false
                    ),
                    RemoteAccessoryDeviceTelemetry(
                        name = "Unknown",
                        type = "BOGUS",
                        usbDeviceId = 43,
                        serialRoles = null,
                        probing = true
                    ),
                    RemoteAccessoryDeviceTelemetry(
                        name = "Serial Box",
                        type = "SERIAL_DEVICE",
                        usbDeviceId = 44,
                        serialRoles = null,
                        probing = true
                    )
                )
            )
        )

        assertEquals("SN-MAIN", remoteMainCameraChoices(state).single().serialNumber)
        assertEquals("ZWO", remoteMainCameraChoices(state).single().brand)
        assertEquals("SN-GUIDE", remoteGuideCameraChoices(state).single().serialNumber)
        val accessories = remoteAccessoryChoices(state)
        assertEquals(2, accessories.size)
        val filterWheel = accessories.first()
        assertEquals(AccessoryType.FILTER_WHEEL, filterWheel.type)
        assertEquals(42, filterWheel.usbDeviceId)
        assertEquals(setOf(SerialAccessoryRole.FOCUSER), filterWheel.serialRoles)
        assertFalse(filterWheel.probing)
        val serial = accessories.last()
        assertEquals(AccessoryType.SERIAL_DEVICE, serial.type)
        assertNull(serial.serialRoles)
        assertTrue(serial.probing)
    }

    @Test
    fun recordingAutofocusAndCameraModeTelemetryMapToNativeState() {
        val state = connectedState(
            camera = RemoteCameraTelemetry(
                autoExposureMode = "CONTINUOUS",
                awbMode = "ONCE"
            ),
            recording = RemoteRecordingTelemetry(
                active = true,
                finalizing = true,
                format = "SER",
                limitType = "FRAMES",
                limitValue = 500,
                frameCount = 12,
                durationMs = 3_500L,
                bytes = 1_024L
            ),
            autofocus = RemoteAutofocusTelemetry(
                phase = "FAILED",
                samples = listOf(
                    RemoteAutofocusSampleTelemetry(
                        position = 1500,
                        hfr = 2.5,
                        uncertainty = 0.05,
                        stars = 40
                    )
                ),
                baseline = RemoteAutofocusMeasurementTelemetry(2.8, 0.06, 38),
                fit = RemoteAutofocusFitTelemetry(1450.0, 100.0, 0.2, -0.1, 2.4),
                target = 1460,
                validation = RemoteAutofocusMeasurementTelemetry(2.4, 0.04, 42),
                sampledPositions = 4,
                plannedPositions = 9,
                positionRestored = true,
                issue = "POOR_FIT",
                detail = "curve"
            )
        )

        assertEquals(AutoExposureMode.CONTINUOUS, remoteAutoExposureMode(state))
        assertEquals(FrameProcessor.AwbMode.ONCE, remoteAwbMode(state))
        assertTrue(state.recording.active)
        assertTrue(state.recording.finalizing)
        assertEquals(12, state.recording.frameCount)
        assertEquals(3_500L, state.recording.durationMs)
        assertEquals(1_024L, state.recording.bytes)
        assertEquals(RecordFormat.SER, remoteRecordFormat(state))
        val limit = remoteRecordLimit(state)
        assertEquals(RecordLimitType.FRAMES, limit.type)
        assertEquals(500, limit.value)
        val autofocus = remoteAutofocusProgress(state)
        assertEquals(AutofocusPhase.FAILED, autofocus.phase)
        assertEquals(1500, autofocus.samples.single().position)
        assertEquals(2.5, autofocus.samples.single().measurement.hfr, 0.0001)
        assertEquals(2.8, autofocus.baseline?.hfr ?: 0.0, 0.0001)
        assertEquals(0.2, autofocus.fit?.a ?: 0.0, 0.0001)
        assertEquals(1460, autofocus.target)
        assertEquals(2.4, autofocus.validation?.hfr ?: 0.0, 0.0001)
        assertEquals(4, autofocus.sampledPositions)
        assertEquals(9, autofocus.plannedPositions)
        assertTrue(autofocus.positionRestored)
        assertEquals(AutofocusIssue.POOR_FIT, autofocus.issue)
        assertEquals("curve", autofocus.detail)
    }

    @Test
    fun missingRecordingFormatFallsBackToCaptureFormat() {
        val ser = connectedState(
            capture = RemoteCaptureTelemetry(recordFormat = "SER"),
            recording = RemoteRecordingTelemetry(format = null)
        )
        assertNull(ser.recording.format)
        assertEquals(RecordFormat.SER, remoteRecordFormat(ser))

        val fits = connectedState(
            capture = RemoteCaptureTelemetry(recordFormat = "FITS"),
            recording = RemoteRecordingTelemetry(format = "FITS")
        )
        assertEquals(RecordFormat.FITS, remoteRecordFormat(fits))

        assertEquals(RecordFormat.MP4, remoteRecordFormat(connectedState()))
    }

    @Test
    fun remoteSolarTelemetryMapsSlitDiagnosticsAndRepeatConditions() {
        val state = connectedState().copy(
            host = RemoteHostTelemetry(
                solarScan = RemoteSolarScanTelemetry(
                    hardwareActive = true,
                    manualTrialPreparing = true,
                    manualTrialRecording = true,
                    trialMoving = true,
                    mountTesting = true,
                    busy = true,
                    phase = "RECORDING",
                    progress = 0.25f,
                    currentLeg = 1,
                    totalLegs = 4,
                    completedLegs = 2,
                    currentDirection = "B_TO_A",
                    appTimedSweep = true,
                    slitMode = "AUTO",
                    slitTrackingJson = JSONObject()
                        .put("requested", "AUTO")
                        .put("effective", "MONITOR")
                        .put("downgradedAtLeg", 2)
                        .put("downgradeReason", "NO_IMPROVEMENT")
                        .toString(),
                    slitHistoryJson = JSONArray()
                        .put(JSONObject()
                            .put("leg", 2)
                            .put("direction", "B_TO_A")
                            .put("status", "CORRECTED")
                            .put("offsetPx", -0.25)
                            .put("samples", 7)
                            .put("northArcsec", -4.0)
                            .put("referencePx", JSONArray().put(1.0).put(2.0))
                            .put("measuredPx", JSONArray().put(0.5).put(1.5))
                            .put("sourceName", "trial.ser"))
                        .toString(),
                    message = "recording",
                    lastManualTrialFileId = "f-123",
                    lastManualTrialName = "manual.ser",
                    lastManualTrialSize = 1_024L,
                    lastManualTrialModifiedMs = 1_234L,
                    trials = listOf(
                        RemoteSolarTrialTelemetry("WEST", 8_000L, 10, 12, 0, "APP"),
                        RemoteSolarTrialTelemetry("EAST", 8_100L, 11, 13, 2, "FIRMWARE")
                    ),
                    paired = true,
                    appTimedRepeat = true,
                    slitModeBlocksRepeat = true,
                    returnExceedsTime = true,
                    pairOffsetWestArcsec = 15.0,
                    pairOffsetNorthArcsec = -6.0,
                    weakFrames = 2,
                    hasRequiredDispersion = true,
                    hasRuns = true
                )
            )
        )
        val view = remoteSolarHardwareState(state)
        assertTrue(view.hardwareActive)
        assertTrue(view.manualTrialPreparing)
        assertTrue(view.manualTrialRecording)
        assertTrue(view.trialMoving)
        assertTrue(view.mountTesting)
        assertTrue(view.busy)
        assertEquals(SolarScanPhase.RECORDING, view.phase)
        assertEquals(0.25f, view.progress)
        assertEquals(1, view.currentLeg)
        assertEquals(4, view.totalLegs)
        assertEquals(2, view.completedLegs)
        assertEquals(SolarScanDirection.B_TO_A, view.currentDirection)
        assertTrue(view.appTimedSweep)
        assertEquals(SolarSlitMode.AUTO, view.slitMode)
        assertEquals(
            SolarSlitModeRecord(
                SolarSlitMode.AUTO,
                SolarSlitMode.MONITOR,
                2,
                SolarSlitStatus.NO_IMPROVEMENT
            ),
            view.slitTracking
        )
        val report = view.slitHistory.single()
        assertEquals(2, report.leg)
        assertEquals(SolarScanDirection.B_TO_A, report.direction)
        assertEquals(SolarSlitStatus.CORRECTED, report.status)
        assertEquals(-0.25, report.offsetPx ?: 0.0, 0.0001)
        assertEquals(-4.0, report.northArcsec ?: 0.0, 0.0001)
        assertEquals("trial.ser", report.sourceName)
        assertEquals("recording", view.message)
        assertEquals("f-123", view.lastManualTrialFileId)
        assertEquals("manual.ser", view.lastManualTrialName)
        assertEquals(1_024L, view.lastManualTrialSize)
        assertEquals(1_234L, view.lastManualTrialModifiedMs)
        assertEquals(2, view.trials.size)
        assertEquals(MountDirection.WEST, view.trials[0].direction)
        assertEquals(8_000L, view.trials[0].motionMs)
        assertEquals(MountDirection.EAST, view.trials[1].direction)
        assertEquals(2, view.trials[1].weakFrames)
        assertTrue(view.paired)
        assertTrue(view.appTimedRepeat)
        assertTrue(view.slitModeBlocksRepeat)
        assertTrue(view.returnExceedsTime)
        assertEquals(15.0, view.pairOffsetWestArcsec ?: 0.0, 0.0001)
        assertEquals(-6.0, view.pairOffsetNorthArcsec ?: 0.0, 0.0001)
        assertEquals(2, view.weakFrames)
        assertTrue(view.hasRequiredDispersion)
        assertTrue(view.hasRuns)
    }
}
