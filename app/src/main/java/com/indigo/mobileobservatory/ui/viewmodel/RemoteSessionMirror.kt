package com.indigo.mobileobservatory.ui.viewmodel

import com.indigo.mobileobservatory.accessories.cover.CalibratorState
import com.indigo.mobileobservatory.accessories.cover.CoverState
import com.indigo.mobileobservatory.accessories.power.DewHeaterCapability
import com.indigo.mobileobservatory.accessories.power.DewHeaterMode
import com.indigo.mobileobservatory.accessories.power.DewHeaterState
import com.indigo.mobileobservatory.accessories.power.GeminiPowerCapabilities
import com.indigo.mobileobservatory.accessories.power.GeminiPowerTelemetry
import com.indigo.mobileobservatory.accessories.power.GeminiStatusFormat
import com.indigo.mobileobservatory.accessories.power.PowerOutputCapability
import com.indigo.mobileobservatory.accessories.power.PowerOutputKind
import com.indigo.mobileobservatory.accessories.SerialAccessoryRole
import com.indigo.mobileobservatory.accessories.focuser.AutofocusIssue
import com.indigo.mobileobservatory.accessories.focuser.AutofocusPhase
import com.indigo.mobileobservatory.accessories.focuser.AutofocusProgress
import com.indigo.mobileobservatory.accessories.focuser.FocusCurveModel
import com.indigo.mobileobservatory.accessories.focuser.FocusFit
import com.indigo.mobileobservatory.accessories.focuser.FocusMeasurement
import com.indigo.mobileobservatory.accessories.focuser.FocusSample
import com.indigo.mobileobservatory.camera.AccessoryDeviceEntry
import com.indigo.mobileobservatory.camera.AccessoryType
import com.indigo.mobileobservatory.camera.AutoExposureMode
import com.indigo.mobileobservatory.camera.CameraInfo
import com.indigo.mobileobservatory.camera.CameraNativeReadoutMode
import com.indigo.mobileobservatory.camera.CaptureSelection
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.camera.CoolingInfo
import com.indigo.mobileobservatory.camera.DeviceEntry
import com.indigo.mobileobservatory.camera.FrameProcessor
import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.camera.GainControlKind
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.PreviewFrame
import com.indigo.mobileobservatory.camera.ReadoutMode
import com.indigo.mobileobservatory.camera.toupcam.FilterWheelInfo
import com.indigo.mobileobservatory.camera.toupcam.EAFInfo
import com.indigo.mobileobservatory.astro.ConnectedOpticsGeometry
import com.indigo.mobileobservatory.guide.GuideAlgorithm
import com.indigo.mobileobservatory.guide.GuideCalibration
import com.indigo.mobileobservatory.guide.GuideCalibrationAdvisory
import com.indigo.mobileobservatory.guide.GuideCalibrationPhase
import com.indigo.mobileobservatory.guide.GuideCalibrationState
import com.indigo.mobileobservatory.guide.GuideDisplayFrame
import com.indigo.mobileobservatory.guide.GuideFilterParameters
import com.indigo.mobileobservatory.guide.GuideHistoryPoint
import com.indigo.mobileobservatory.guide.GuideStar
import com.indigo.mobileobservatory.mount.MountAccessMode
import com.indigo.mobileobservatory.mount.MountBluetoothDevice
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountMotionState
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.mount.MountProtocolType
import com.indigo.mobileobservatory.mount.MountSite
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.mount.MountTime
import com.indigo.mobileobservatory.mount.MountTrackingRate
import com.indigo.mobileobservatory.mount.MountTransportType
import com.indigo.mobileobservatory.mount.MountUsbDevice
import com.indigo.mobileobservatory.mount.PrecisionGotoPhase
import com.indigo.mobileobservatory.mount.PrecisionGotoProgress
import com.indigo.mobileobservatory.mount.SkyWatcherMountMode
import com.indigo.mobileobservatory.pointing.AxisReadingKind
import com.indigo.mobileobservatory.pointing.MountModelRevision
import com.indigo.mobileobservatory.pointing.PointingMountCapabilities
import com.indigo.mobileobservatory.planet.PlanetAim
import com.indigo.mobileobservatory.planet.PlanetObservation
import com.indigo.mobileobservatory.planet.PlanetTrackingMode
import com.indigo.mobileobservatory.remote.RemoteClientController
import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteAccessoryDeviceTelemetry
import com.indigo.mobileobservatory.remote.RemoteAutofocusMeasurementTelemetry
import com.indigo.mobileobservatory.remote.RemoteCameraDeviceTelemetry
import com.indigo.mobileobservatory.remote.RemoteCameraDefaultsTelemetry
import com.indigo.mobileobservatory.remote.RemoteCoverDefaultsTelemetry
import com.indigo.mobileobservatory.remote.RemoteCoolingInfo
import com.indigo.mobileobservatory.remote.RemoteFocuserDefaultsTelemetry
import com.indigo.mobileobservatory.remote.RemoteFocuserInfoTelemetry
import com.indigo.mobileobservatory.remote.RemoteGainCapabilityState
import com.indigo.mobileobservatory.remote.RemoteGuideFilterParametersTelemetry
import com.indigo.mobileobservatory.remote.RemotePreviewFrame
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.sequence.SequenceRunState
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.SimpleSequenceTarget
import com.indigo.mobileobservatory.settings.CameraDefaults
import com.indigo.mobileobservatory.settings.CoverDefaults
import com.indigo.mobileobservatory.settings.FocuserDefaults
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.stacking.LiveStackState
import com.indigo.mobileobservatory.stacking.CalibrationType
import com.indigo.mobileobservatory.stacking.SerCfaInterpretation
import com.indigo.mobileobservatory.stacking.StackTarget
import com.indigo.mobileobservatory.ui.components.RecordLimit
import com.indigo.mobileobservatory.ui.components.RecordLimitType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class CameraDeviceChoice(
    val index: Int,
    val name: String,
    val serialNumber: String,
    val brand: String = "TOUPCAM"
)

data class AccessoryDeviceChoice(
    val name: String,
    val type: AccessoryType,
    val usbDeviceId: Int,
    val serialRoles: Set<SerialAccessoryRole>?,
    val probing: Boolean
)

/**
 * Projects Host telemetry into the native state types read by the existing
 * observation pages. No local camera, mount or sequence operation is invoked
 * while this projection is active; the Host remains the sole owner.
 */
internal class RemoteSessionMirror(
    private val client: RemoteClientController,
    private val scope: CoroutineScope
) {
    val remoteState: StateFlow<RemoteClientState> = client.state
    val isActive: StateFlow<Boolean> = client.state
        .map { it.isRemoteActive }
        .stateIn(scope, SharingStarted.Eagerly, client.state.value.isRemoteActive)

    val previewFrame: StateFlow<PreviewFrame?> = client.previewFrame
        .map { frame -> frame?.toPreviewFrame() }
        .stateIn(scope, SharingStarted.Eagerly, null)

    fun active(): Boolean = client.state.value.isRemoteActive

    fun latest(): RemoteClientState = client.state.value

    fun <T> override(
        local: StateFlow<T>,
        transform: (RemoteClientState) -> T
    ): StateFlow<T> = combine(local, client.state) { localValue, remote ->
        if (remote.isRemoteActive) transform(remote) else localValue
    }.stateIn(scope, SharingStarted.Eagerly, local.value)

    fun <T> overrideLocal(
        local: StateFlow<T>,
        transform: (RemoteClientState, T) -> T
    ): StateFlow<T> = combine(local, client.state) { localValue, remote ->
        if (remote.isRemoteActive) transform(remote, localValue) else localValue
    }.stateIn(scope, SharingStarted.Eagerly, local.value)
}

internal fun RemotePreviewFrame.toPreviewFrame(): PreviewFrame =
    PreviewFrame(
        bitmap = bitmap,
        sequence = sequence,
        sourceWidth = bitmap.width,
        sourceHeight = bitmap.height
    )

internal fun remoteConnectionState(remote: RemoteClientState): ConnectionState =
    when (remote.camera.state?.lowercase()) {
        "connected" -> remoteCameraInfo(remote)
            ?.let(ConnectionState::Connected)
            ?: ConnectionState.Disconnected
        "connecting" -> ConnectionState.Connecting
        "enumerating" -> ConnectionState.Enumerating
        "error" -> ConnectionState.Error("Host 主相机异常")
        else -> ConnectionState.Disconnected
    }

internal fun remoteCameraInfo(remote: RemoteClientState): CameraInfo? {
    val camera = remote.camera
    if (camera.state?.lowercase() != "connected") return null
    return CameraInfo(
        name = camera.name ?: "Host Camera",
        serialNumber = camera.serialNumber ?: "remote",
        sensorWidth = camera.width.coerceAtLeast(1),
        sensorHeight = camera.height.coerceAtLeast(1),
        maxBitDepth = camera.maxBitDepth.coerceAtLeast(1),
        sensorName = camera.sensorName,
        pixelSizeUm = camera.pixelSizeUm
    )
}

internal fun remoteGainCapability(gain: RemoteGainCapabilityState?): GainCapability? {
    gain ?: return null
    return GainCapability(
        kind = if (gain.kind.equals("ISO", ignoreCase = true)) GainControlKind.ISO
        else GainControlKind.NATIVE_GAIN,
        label = gain.label,
        unit = gain.unit,
        min = gain.min,
        max = gain.max,
        step = gain.step.takeIf { it.isFinite() && it > 0f } ?: 1f,
        defaultValue = gain.defaultValue,
        allowedValues = gain.allowedValues,
        decimalPlaces = gain.decimalPlaces,
        continuous = gain.continuous,
        writable = gain.writable
    )
}

internal fun remoteCoolingInfo(info: RemoteCoolingInfo?): CoolingInfo? =
    info?.let {
        CoolingInfo(
            hasTec = it.hasTec,
            canSetTarget = it.canSetTarget,
            targetMinTenths = it.targetMinTenths,
            targetMaxTenths = it.targetMaxTenths,
            tecVoltageMaxTenths = it.tecVoltageMaxTenths
        )
    }

internal fun remotePixelFormat(remote: RemoteClientState): PixelFormat =
    PixelFormat.entries.firstOrNull { it.name.equals(remote.camera.pixelFormat, ignoreCase = true) }
        ?: PixelFormat.MONO8

internal fun remoteSupportedPixelFormats(remote: RemoteClientState): List<PixelFormat> {
    val parsed = remote.camera.supportedPixelFormats.mapNotNull { name ->
        PixelFormat.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }.distinct()
    return parsed.ifEmpty { listOf(remotePixelFormat(remote)) }
}

internal fun remoteReadoutMode(remote: RemoteClientState): ReadoutMode =
    ReadoutMode.entries.firstOrNull { it.name.equals(remote.camera.readoutMode, ignoreCase = true) }
        ?: ReadoutMode.NORMAL

internal fun remoteSupportedReadoutModes(remote: RemoteClientState): List<ReadoutMode> {
    val parsed = remote.camera.supportedReadoutModes.mapNotNull { name ->
        ReadoutMode.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }.distinct()
    return parsed.ifEmpty { listOf(remoteReadoutMode(remote)) }
}

internal fun remoteNativeReadoutModes(remote: RemoteClientState): List<CameraNativeReadoutMode> =
    remote.camera.nativeReadoutModes.map { mode ->
        CameraNativeReadoutMode(mode.id, mode.displayName)
    }

internal fun remoteCameraDefaults(value: RemoteCameraDefaultsTelemetry?): CameraDefaults? =
    value?.let {
        CameraDefaults(
            readoutMode = it.readoutMode?.let { name ->
                ReadoutMode.entries.firstOrNull { mode -> mode.name.equals(name, ignoreCase = true) }
            },
            nativeReadoutModeId = it.nativeReadoutModeId,
            gain = it.gain,
            offset = it.offset,
            pixelFormat = it.pixelFormat?.let { name ->
                PixelFormat.entries.firstOrNull { format -> format.name.equals(name, ignoreCase = true) }
            },
            includeOverscan = it.includeOverscan
        )
    }

internal fun remoteFocuserDefaults(value: RemoteFocuserDefaultsTelemetry?): FocuserDefaults? =
    value?.let {
        FocuserDefaults(
            fineStep = it.fineStep.coerceAtLeast(1),
            coarseStep = it.coarseStep.coerceAtLeast(1),
            maxStep = it.maxStep?.coerceAtLeast(1),
            direction = it.direction.coerceIn(0, 1),
            backlashSteps = it.backlashSteps.coerceAtLeast(0),
            backlashDirection = it.backlashDirection.coerceIn(0, 1)
        )
    }

internal fun remoteCoverDefaults(value: RemoteCoverDefaultsTelemetry?): CoverDefaults? =
    value?.let {
        CoverDefaults(
            openAngle = it.openAngle.coerceIn(0, 360),
            closedAngle = it.closedAngle.coerceIn(0, 360),
            workingAngle = it.workingAngle.coerceIn(0, 360),
            brightness = it.brightness?.coerceAtLeast(0)
        )
    }

internal fun remoteUsbBandwidth(remote: RemoteClientState): Int? = remote.camera.usbBandwidth

internal fun remoteUsbBandwidthRange(remote: RemoteClientState): IntRange? {
    val min = remote.camera.usbBandwidthMin ?: return null
    val max = remote.camera.usbBandwidthMax ?: return null
    return if (max >= min) min..max else null
}

internal fun remoteImagingWidth(remote: RemoteClientState): Int =
    remote.camera.imagingWidth ?: remote.camera.width.coerceAtLeast(1)

internal fun remoteImagingHeight(remote: RemoteClientState): Int =
    remote.camera.imagingHeight ?: remote.camera.height.coerceAtLeast(1)

internal fun remoteCaptureSelection(remote: RemoteClientState): CaptureSelection =
    CaptureSelection(
        targetName = remote.capture.targetName,
        calibration = remote.capture.calibration?.let { name ->
            CalibrationType.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        }
    )

internal fun remoteMountConnectionState(remote: RemoteClientState): MountConnectionState =
    when (remote.mount.state?.lowercase()) {
        "connected" -> MountConnectionState.Connected
        "connecting" -> MountConnectionState.Connecting
        "error" -> MountConnectionState.Error(remote.mount.connectionMessage.ifBlank { "Host 赤道仪异常" })
        else -> MountConnectionState.Disconnected
    }

internal fun remoteMountMotionState(remote: RemoteClientState): MountMotionState {
    val mount = remote.mount
    val type = runCatching { MountMotionType.valueOf(mount.motion.uppercase()) }
        .getOrDefault(MountMotionType.IDLE)
    val manual = mount.manualDirection?.let {
        runCatching { MountDirection.valueOf(it.uppercase()) }.getOrNull()
    }
    return MountMotionState(
        type = type,
        label = mount.motionLabel,
        slewing = type == MountMotionType.GOTO && mount.showsGlobalStop != false,
        holdStop = type != MountMotionType.IDLE && type != MountMotionType.MANUAL && mount.showsGlobalStop != false,
        manualDirection = manual
    )
}

internal fun remoteMountCoordinates(remote: RemoteClientState): MountCoordinates? {
    val ra = remote.mount.raHours ?: return null
    val dec = remote.mount.decDegrees ?: return null
    return MountCoordinates(ra, dec)
}

internal fun remoteMountCapabilities(remote: RemoteClientState): PointingMountCapabilities {
    val caps = remote.mount.capabilities
    if (caps == null) {
        val connected = remote.mount.isConnected
        return PointingMountCapabilities(
            readCoordinates = connected,
            goto = connected && "mount.goto" in remote.capabilities,
            tracking = connected && "mount.tracking" in remote.capabilities,
            manualMove = connected && "mount.manualLease" in remote.capabilities
        )
    }
    return PointingMountCapabilities(
        readCoordinates = caps.readCoordinates,
        goto = caps.goto,
        sync = caps.sync,
        tracking = caps.tracking,
        manualMove = caps.manualMove,
        axisReading = AxisReadingKind.entries.firstOrNull {
            it.name.equals(caps.axisReading, ignoreCase = true)
        } ?: AxisReadingKind.NONE,
        observesReleasedClutch = caps.observesReleasedClutch,
        home = caps.home,
        setHome = caps.setHome,
        readSite = caps.readSite,
        writeSite = caps.writeSite,
        readTime = caps.readTime,
        writeTime = caps.writeTime,
        siteUsesLocalConfiguration = caps.siteUsesLocalConfiguration
    )
}

internal fun remoteMountSlewRate(remote: RemoteClientState): MountSlewRate =
    MountSlewRate.entries.firstOrNull {
        it.name.equals(remote.mount.slewRate, ignoreCase = true)
    } ?: MountSlewRate.RATE_1X

internal fun remoteMountTrackingRate(remote: RemoteClientState): MountTrackingRate? =
    remote.mount.trackingRate?.let { value ->
        MountTrackingRate.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
    }

internal fun remoteMountSite(remote: RemoteClientState): MountSite? {
    val lat = remote.mount.siteLatitudeDeg ?: return null
    val lon = remote.mount.siteLongitudeDeg ?: return null
    return MountSite(lat, lon)
}

internal fun remoteMountAccessMode(remote: RemoteClientState): MountAccessMode? =
    MountAccessMode.entries.firstOrNull {
        it.name.equals(remote.mount.accessMode, ignoreCase = true)
    }

internal fun remoteMountTransport(remote: RemoteClientState): MountTransportType? =
    MountTransportType.entries.firstOrNull {
        it.name.equals(remote.mount.transport, ignoreCase = true)
    }

internal fun remoteMountProtocol(remote: RemoteClientState): MountProtocolType? =
    MountProtocolType.entries.firstOrNull {
        it.name.equals(remote.mount.protocol, ignoreCase = true)
    }

internal fun remoteSkyWatcherMountMode(remote: RemoteClientState): SkyWatcherMountMode? =
    SkyWatcherMountMode.entries.firstOrNull {
        it.name.equals(remote.mount.skyWatcherMode, ignoreCase = true)
    }

internal fun remoteMountUsbDevices(remote: RemoteClientState): List<MountUsbDevice> =
    remote.mount.usbDevices.map {
        MountUsbDevice(
            deviceId = it.deviceId,
            label = it.label,
            vendorId = it.vendorId,
            productId = it.productId
        )
    }

internal fun remoteMountBluetoothDevices(remote: RemoteClientState): List<MountBluetoothDevice> =
    remote.mount.bluetoothDevices.map {
        MountBluetoothDevice(address = it.address, label = it.label)
    }

internal fun remoteMountTime(remote: RemoteClientState): MountTime? =
    remote.mount.timeEpochMillis?.let(::MountTime)

internal fun remotePrecisionGotoProgress(remote: RemoteClientState): PrecisionGotoProgress {
    val progress = remote.mount.precisionGoto
    val auxiliary = remote.mount.auxiliaryProgress?.takeIf {
        remote.isController && remote.phase == com.indigo.mobileobservatory.remote.RemoteClientPhase.CONNECTED &&
            remote.role == com.indigo.mobileobservatory.remote.RemoteSessionRole.CONTROL &&
            com.indigo.mobileobservatory.remote.shared.AUXILIARY_POINTING in remote.capabilities
    }
    return PrecisionGotoProgress(
        phase = PrecisionGotoPhase.entries.firstOrNull {
            it.name.equals(progress.phase, ignoreCase = true)
        } ?: PrecisionGotoPhase.IDLE,
        targetName = progress.targetName,
        iteration = progress.iteration.coerceAtLeast(0),
        maxIterations = progress.maxIterations.coerceAtLeast(1),
        errorArcmin = progress.errorArcmin,
        solvedRaHours = progress.solvedRaHours,
        solvedDecDeg = progress.solvedDecDeg,
        message = progress.message,
        uncertaintyArcmin = auxiliary?.uncertaintyArcmin,
        auxiliary = auxiliary?.let { task ->
            com.indigo.mobileobservatory.mount.AuxiliaryCenterTask(
                task.id, task.target.name, task.target.raHours, task.target.decDegrees, task.target.frame,
                task.toleranceArcmin, com.indigo.mobileobservatory.astro.PushSolarBody.fromId(task.solarBody),
                task.eyepiece, task.handoff, task.secondaryOnly
            )
        }
    )
}

internal fun remoteMountRevision(remote: RemoteClientState): MountModelRevision =
    MountModelRevision(
        connection = if (remote.mount.isConnected) 1L else 0L,
        model = 0L,
        zero = 0L,
        mode = remote.mount.state.orEmpty()
    )

internal fun remoteFocuserInfo(info: RemoteFocuserInfoTelemetry?): EAFInfo? =
    info?.let {
        EAFInfo(
            name = it.name,
            minPosition = it.minPosition,
            maxPosition = it.maxPosition,
            maxStep = it.maxStep,
            stepSize = it.stepSize,
            fineStep = it.fineStep,
            coarseStep = it.coarseStep,
            direction = it.direction,
            backlashSteps = it.backlashSteps,
            backlashDirection = it.backlashDirection
        )
    }

internal fun remoteGuideConnectionState(remote: RemoteClientState): ConnectionState =
    if (remote.guide.connected) {
        ConnectionState.Connected(
            CameraInfo(
                name = "Host Guide Camera",
                serialNumber = "remote-guide",
                sensorWidth = 1,
                sensorHeight = 1,
                maxBitDepth = 8
            )
        )
    } else ConnectionState.Disconnected

internal fun remoteGuideHistory(remote: RemoteClientState): List<GuideHistoryPoint> =
    remote.guide.history.map {
        GuideHistoryPoint(
            timestampMs = it.timestampMs,
            raErrorPx = it.raErrorPx,
            decErrorPx = it.decErrorPx
        )
    }

internal fun remotePlanetCaptureUi(remote: RemoteClientState): PlanetCaptureUi {
    val planet = remote.planetTracking
    val diagnostics = planet.diagnostics
    return PlanetCaptureUi(
        mode = PlanetTrackingMode.entries.firstOrNull {
            it.name.equals(planet.mode, ignoreCase = true)
        } ?: PlanetTrackingMode.OFF,
        fraction = planet.fraction.coerceIn(1.0 / 3.0, 1.0),
        phase = PlanetPhase.entries.firstOrNull {
            it.name.equals(planet.phase, ignoreCase = true)
        } ?: PlanetPhase.OFF,
        width = planet.width.coerceAtLeast(0),
        height = planet.height.coerceAtLeast(0),
        target = planet.target?.let {
            PlanetObservation(
                x = it.x,
                y = it.y,
                radius = it.radius,
                halfWidth = it.halfWidth,
                halfHeight = it.halfHeight
            )
        },
        crop = planet.crop?.let {
            com.indigo.mobileobservatory.camera.Roi(
                x = it.x,
                y = it.y,
                width = it.width.coerceAtLeast(1),
                height = it.height.coerceAtLeast(1)
            )
        },
        detail = planet.detail,
        diagnostics = PlanetDiagnostics(
            axis = diagnostics.axis?.let { name ->
                GuideCalibrationPhase.entries.firstOrNull {
                    it.name.equals(name, ignoreCase = true)
                }
            },
            step = diagnostics.step.coerceAtLeast(0),
            destination = diagnostics.destination?.let { PlanetAim(it.x, it.y) },
            corrections = diagnostics.corrections.coerceAtLeast(0),
            beforePx = diagnostics.beforePx,
            afterPx = diagnostics.afterPx
        ),
        detectionIntervalMs = planet.detectionIntervalMs.coerceIn(100, 500),
        outputBin = planet.outputBin.coerceAtLeast(1),
        hasFreshMountTarget = planet.hasFreshMountTarget
    )
}

private fun com.indigo.mobileobservatory.remote.RemoteGuideStarTelemetry.toGuideStar(): GuideStar =
    GuideStar(
        x = x,
        y = y,
        snr = snr,
        radiusPx = radiusPx ?: Float.NaN,
        saturated = saturated
    )

internal fun remoteGuideStars(remote: RemoteClientState): List<GuideStar> =
    remote.guide.stars.map { it.toGuideStar() }

internal fun remoteGuideReferenceStars(remote: RemoteClientState): List<GuideStar> =
    remote.guide.referenceStars.map { it.toGuideStar() }

internal fun remoteGuidePrimaryStar(remote: RemoteClientState): GuideStar? =
    remote.guide.primaryStar?.toGuideStar()

internal fun remoteGuideReadoutMode(remote: RemoteClientState): ReadoutMode =
    ReadoutMode.entries.firstOrNull {
        it.name.equals(remote.guide.readoutMode, ignoreCase = true)
    } ?: ReadoutMode.NORMAL

internal fun remoteGuideReadoutModes(remote: RemoteClientState): List<ReadoutMode> {
    val parsed = remote.guide.supportedReadoutModes.mapNotNull { name ->
        ReadoutMode.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }.distinct()
    return parsed.ifEmpty { listOf(remoteGuideReadoutMode(remote)) }
}

internal fun remoteGuideNativeReadoutModes(remote: RemoteClientState): List<CameraNativeReadoutMode> =
    remote.guide.nativeReadoutModes.map { CameraNativeReadoutMode(it.id, it.displayName) }

internal fun remoteGuideNativeReadoutId(remote: RemoteClientState): String =
    remote.guide.nativeReadoutModeId.orEmpty()

internal fun remoteGuideAlgorithm(remote: RemoteClientState, dec: Boolean): GuideAlgorithm {
    val fallback = if (dec) GuideAlgorithm.RESIST_SWITCH else GuideAlgorithm.HYSTERESIS
    val name = if (dec) remote.guide.decAlgorithm else remote.guide.algorithm
    val algorithm = GuideAlgorithm.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        ?: fallback
    return if (dec && algorithm == GuideAlgorithm.PREDICTIVE_RA) GuideAlgorithm.RESIST_SWITCH else algorithm
}

internal fun remoteGuideFilterParameters(
    parameters: RemoteGuideFilterParametersTelemetry
): GuideFilterParameters = GuideFilterParameters(
    hysteresis = parameters.hysteresis.coerceIn(0.0, 0.99),
    slopeWeight = parameters.slopeWeight.coerceIn(0.0, 20.0),
    fastSwitch = parameters.fastSwitch,
    predictionGain = parameters.predictionGain.coerceIn(0.0, 1.0),
    periodSeconds = parameters.periodSeconds.coerceIn(10.0, 2000.0),
    estimatePeriod = parameters.estimatePeriod,
    exposureFactor = parameters.exposureFactor.coerceIn(1.0, 20.0)
)

internal fun remoteGuideGeometry(remote: RemoteClientState): ConnectedOpticsGeometry? {
    val geometry = remote.guide.geometry ?: return null
    val axisX = geometry.axisPixelX?.takeIf(Double::isFinite)
    val axisY = geometry.axisPixelY?.takeIf(Double::isFinite)
    return ConnectedOpticsGeometry(
        pixelSizeUm = geometry.pixelSizeUm,
        widthPx = geometry.widthPx,
        heightPx = geometry.heightPx,
        binning = geometry.binning.coerceAtLeast(1),
        deviceId = geometry.deviceId,
        axisPixelX = axisX,
        axisPixelY = axisY,
        axisKnown = geometry.axisKnown && axisX != null && axisY != null
    )
}

/**
 * Keeps an editable text field responsive while the Host polls its own
 * persisted configuration. The draft yields back once the Host reports the
 * same value, or shortly after the last local edit.
 */
internal class RemoteTextFieldDraft(
    private val maxLength: Int,
    private val digitsOnly: Boolean = false
) {
    private val _text = MutableStateFlow<String?>(null)
    val text: StateFlow<String?> = _text.asStateFlow()
    @Volatile private var editedAtMs = 0L

    fun edit(raw: String, send: (String) -> Unit) {
        val normalized = (if (digitsOnly) raw.filter(Char::isDigit) else raw).take(maxLength)
        _text.value = normalized
        editedAtMs = android.os.SystemClock.elapsedRealtime()
        send(normalized)
    }

    fun reconcile(remote: String?) {
        val draft = _text.value ?: return
        if (remote != null && (draft == remote ||
                android.os.SystemClock.elapsedRealtime() - editedAtMs > 2_000L)) {
            _text.value = null
        }
    }

    fun clear() {
        _text.value = null
    }
}

internal fun remoteGuideCalibrationState(remote: RemoteClientState): GuideCalibrationState =
    GuideCalibrationState.entries.firstOrNull {
        it.name.equals(remote.guide.calibrationState, ignoreCase = true)
    } ?: GuideCalibrationState.IDLE

internal fun remoteGuideCalibration(remote: RemoteClientState): GuideCalibration? {
    val calibration = remote.guide.calibration ?: return null
    return GuideCalibration(
        eastXPerMs = calibration.eastXPerMs,
        eastYPerMs = calibration.eastYPerMs,
        northXPerMs = calibration.northXPerMs,
        northYPerMs = calibration.northYPerMs,
        pulseMs = calibration.pulseMs,
        eastSteps = calibration.eastSteps,
        northSteps = calibration.northSteps,
        eastTravelPx = calibration.eastTravelPx,
        northTravelPx = calibration.northTravelPx,
        raBacklashMs = calibration.raBacklashMs,
        decBacklashMs = calibration.decBacklashMs,
        fitResidualPx = calibration.fitResidualPx,
        raReturnResidualPx = calibration.raReturnResidualPx,
        decReturnResidualPx = calibration.decReturnResidualPx,
        advisories = calibration.advisories.mapNotNull { name ->
            GuideCalibrationAdvisory.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        }
    )
}

internal fun remoteGuideDisplayFrame(
    remote: RemoteClientState,
    frame: com.indigo.mobileobservatory.remote.RemotePreviewFrame?
): GuideDisplayFrame? {
    frame ?: return null
    val stars = remoteGuideStars(remote)
    val primary = remoteGuidePrimaryStar(remote)
    return GuideDisplayFrame(
        bitmap = frame.bitmap,
        width = frame.bitmap.width,
        height = frame.bitmap.height,
        stars = stars,
        primary = primary,
        profile = null,
        sequence = frame.sequence,
        profiles = emptyMap()
    )
}

internal fun remoteFilterWheelInfo(remote: RemoteClientState): FilterWheelInfo? {
    val wheel = remote.accessories.filterWheel
    if (!wheel.connected || wheel.slotCount <= 0) return null
    return FilterWheelInfo(
        name = wheel.name?.takeIf(String::isNotBlank) ?: "Host Filter Wheel",
        slotCount = wheel.slotCount
    )
}

internal fun remoteCoverState(remote: RemoteClientState): CoverState =
    CoverState.entries.firstOrNull {
        it.name.equals(remote.accessories.cover.coverState, ignoreCase = true)
    } ?: CoverState.UNKNOWN

internal fun remoteCalibratorState(remote: RemoteClientState): CalibratorState =
    CalibratorState.entries.firstOrNull {
        it.name.equals(remote.accessories.cover.calibratorState, ignoreCase = true)
    } ?: CalibratorState.UNKNOWN

internal fun remotePowerBoxCapabilities(remote: RemoteClientState): GeminiPowerCapabilities? {
    val caps = remote.accessories.powerBox.capabilities ?: return null
    fun output(item: com.indigo.mobileobservatory.remote.RemotePowerOutputTelemetry) =
        PowerOutputCapability(
            kind = if (item.kind.equals("USB", ignoreCase = true)) PowerOutputKind.USB
            else PowerOutputKind.DC,
            index = item.index,
            commandAddress = item.commandAddress
        )
    return GeminiPowerCapabilities(
        identity = caps.identity,
        firmware = caps.firmware,
        dcOutputs = caps.dcOutputs.map(::output),
        usbMasterOutput = caps.usbMasterOutput?.let(::output),
        usbOutputs = caps.usbOutputs.map(::output),
        dewHeaters = caps.dewHeaters.map { heater ->
            DewHeaterCapability(
                index = heater.index,
                commandAddress = heater.commandAddress,
                supportedModes = heater.supportedModes.mapNotNull { name ->
                    DewHeaterMode.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                }.toSet(),
                supportsEnabledSwitch = heater.supportsEnabledSwitch,
                manualOutputMaximum = heater.manualOutputMaximum
            )
        },
        hasAmbientSensor = caps.hasAmbientSensor,
        hasDeviceTemperatureSensor = caps.hasDeviceTemperatureSensor,
        canControlOutputs = caps.canControlOutputs
    )
}

internal fun remotePowerBoxTelemetry(remote: RemoteClientState): GeminiPowerTelemetry? {
    val telemetry = remote.accessories.powerBox.telemetry ?: return null
    return GeminiPowerTelemetry(
        statusFormat = if (telemetry.statusFormat.equals("COMPACT", ignoreCase = true)) {
            GeminiStatusFormat.COMPACT
        } else {
            GeminiStatusFormat.EXTENDED
        },
        dcOutputs = telemetry.dcOutputs,
        usbMasterEnabled = telemetry.usbMasterEnabled,
        usbOutputs = telemetry.usbOutputs,
        usbControlCount = telemetry.usbControlCount,
        dewHeaters = telemetry.dewHeaters.map { heater ->
            DewHeaterState(
                enabled = heater.enabled,
                mode = heater.mode?.let { mode ->
                    DewHeaterMode.entries.firstOrNull { it.name.equals(mode, ignoreCase = true) }
                },
                outputValue = heater.outputValue
            )
        },
        ambientSensorAttached = telemetry.ambientSensorAttached,
        deviceTemperatureSensorAttached = telemetry.deviceTemperatureSensorAttached,
        deviceTemperatureC = telemetry.deviceTemperatureC,
        ambientTemperatureC = telemetry.ambientTemperatureC,
        humidityPercent = telemetry.humidityPercent,
        dewPointC = telemetry.dewPointC,
        inputVoltageV = telemetry.inputVoltageV,
        outputCurrentA = telemetry.outputCurrentA,
        outputPowerW = telemetry.outputPowerW
    )
}

internal fun sequencePhaseFromWire(value: String?): SequencePhase =
    SequencePhase.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
        ?: SequencePhase.Idle

internal fun remoteSequenceRunState(remote: RemoteClientState): SequenceRunState =
    SequenceRunState(
        phase = sequencePhaseFromWire(remote.sequence.phase),
        message = remote.sequence.message,
        framesDone = remote.sequence.framesDone
    )

internal fun remoteSimpleSequenceDraft(remote: RemoteClientState): SimpleSequenceDraft {
    val sequence = remote.sequence
    val sourceRows = sequence.rows.ifEmpty {
        if (sequence.centerBefore && sequence.exposureSeconds == null) emptyList() else listOf(
            com.indigo.mobileobservatory.remote.RemoteSequenceRowTelemetry(
                exposureSeconds = sequence.exposureSeconds ?: 30.0,
                gain = sequence.gain ?: -1,
                count = sequence.count ?: 1,
                enabled = !sequence.centerBefore
            )
        )
    }
    return SimpleSequenceDraft(
        title = sequence.title ?: "Target",
        raHours = sequence.raHours ?: 0.0,
        decDegrees = sequence.decDegrees ?: 0.0,
        rows = sourceRows.map { row ->
            SimpleExposureRow(
                filterName = row.filterName,
                exposureSeconds = row.exposureSeconds,
                gain = row.gain,
                offset = row.offset,
                count = row.count,
                binX = row.binX.coerceAtLeast(1),
                binY = row.binY.coerceAtLeast(1),
                enabled = row.enabled,
                imageType = row.imageType.ifBlank { "LIGHT" }
            )
        },
        positionAngleDeg = sequence.positionAngleDeg,
        coolToC = sequence.coolToC,
        slewBefore = sequence.slewBefore,
        centerBefore = sequence.centerBefore,
        // Unknown wire policies lock editing and invalidate the revision on receipt.
        centerPolicy = sequence.centerPolicy ?: com.indigo.mobileobservatory.sequence.SequenceCenterPolicy.LEGACY,
        guideBefore = sequence.guideBefore,
        autofocusBefore = sequence.autofocusBefore,
        rotateBefore = sequence.rotateBefore,
        ditherEvery = sequence.ditherEvery,
        ditherPixels = sequence.ditherPixels,
        altitudeEndDeg = sequence.altitudeEndDeg,
        endStopGuide = sequence.endStopGuide,
        endWarm = sequence.endWarm,
        endStopTracking = sequence.endStopTracking,
        endGoHome = sequence.endGoHome,
        endCloseCover = sequence.endCloseCover,
        respectSiteHorizon = sequence.respectSiteHorizon,
        targets = sequence.targets.map { target ->
            SimpleSequenceTarget(
                name = target.name,
                raHours = target.raHours,
                decDegrees = target.decDegrees,
                positionAngleDeg = target.positionAngleDeg,
                enabled = target.enabled,
                panelNumber = target.panelNumber,
                panelRow = target.panelRow,
                panelColumn = target.panelColumn,
                mosaicRows = target.mosaicRows,
                mosaicColumns = target.mosaicColumns,
                overlapPercent = target.overlapPercent,
                mosaicPlanName = target.mosaicPlanName,
                mosaicTraversal = target.mosaicTraversal,
                mosaicStartCorner = target.mosaicStartCorner,
                mosaicCenterRaHours = target.mosaicCenterRaHours,
                mosaicCenterDecDeg = target.mosaicCenterDecDeg,
                rows = target.rows.map { row ->
                    SimpleExposureRow(
                        filterName = row.filterName,
                        exposureSeconds = row.exposureSeconds,
                        gain = row.gain,
                        offset = row.offset,
                        count = row.count,
                        binX = row.binX,
                        binY = row.binY,
                        enabled = row.enabled,
                        imageType = row.imageType
                    )
                },
                loopExposures = target.loopExposures,
                loopCount = target.loopCount
            )
        }
    )
}

internal fun remoteLiveStackState(remote: RemoteClientState): LiveStackState {
    val stack = remote.stack
    val phase = LiveStackPhase.entries.firstOrNull {
        it.name.equals(stack.phase, ignoreCase = true)
    } ?: when (stack.phase.lowercase()) {
        "running" -> LiveStackPhase.RUNNING
        "pausing" -> LiveStackPhase.PAUSING
        "paused" -> LiveStackPhase.PAUSED
        "reset_required" -> LiveStackPhase.RESET_REQUIRED
        "failed" -> LiveStackPhase.FAILED
        "closed" -> LiveStackPhase.CLOSED
        else -> LiveStackPhase.EMPTY
    }
    return LiveStackState(
        phase = phase,
        received = stack.received,
        accepted = stack.accepted,
        rejected = stack.rejected,
        dropped = stack.dropped,
        exposureSeconds = stack.exposureSeconds,
        stars = stack.stars,
        rmsPixels = stack.rmsPixels,
        rotationDegrees = stack.rotationDegrees,
        processingMs = stack.processingMs,
        reason = stack.reason,
        imageVersion = remote.frames.stack
    )
}

internal fun remoteStackTarget(remote: RemoteClientState): StackTarget =
    StackTarget.entries.firstOrNull {
        it.name.equals(remote.stack.target, ignoreCase = true)
    } ?: StackTarget.DEEP_SKY

internal fun RemoteClientState.isRemoteConnectedOrReconnecting(): Boolean =
    phase == RemoteClientPhase.CONNECTED || phase == RemoteClientPhase.RECONNECTING

internal fun localCameraDeviceChoice(device: DeviceEntry): CameraDeviceChoice =
    CameraDeviceChoice(
        index = device.index,
        name = device.name,
        serialNumber = device.serialNumber,
        brand = device.brand.name
    )

internal fun localAccessoryDeviceChoice(device: AccessoryDeviceEntry): AccessoryDeviceChoice =
    AccessoryDeviceChoice(
        name = device.name,
        type = device.type,
        usbDeviceId = device.usbDevice.deviceId,
        serialRoles = device.serialRoles,
        probing = device.probing
    )

internal fun remoteCameraDeviceChoice(device: RemoteCameraDeviceTelemetry): CameraDeviceChoice =
    CameraDeviceChoice(
        index = device.index,
        name = device.name,
        serialNumber = device.serialNumber,
        brand = device.brand
    )

internal fun remoteAccessoryDeviceChoice(device: RemoteAccessoryDeviceTelemetry): AccessoryDeviceChoice? {
    val type = AccessoryType.entries.firstOrNull { it.name == device.type } ?: return null
    val roles = device.serialRoles?.mapNotNull { role ->
        SerialAccessoryRole.entries.firstOrNull { it.name == role }
    }?.toSet()
    return AccessoryDeviceChoice(
        name = device.name,
        type = type,
        usbDeviceId = device.usbDeviceId,
        serialRoles = roles,
        probing = device.probing
    )
}

internal fun remoteMainCameraChoices(remote: RemoteClientState): List<CameraDeviceChoice> =
    remote.devices.mainCameras.map(::remoteCameraDeviceChoice)

internal fun remoteGuideCameraChoices(remote: RemoteClientState): List<CameraDeviceChoice> =
    remote.devices.guideCameras.map(::remoteCameraDeviceChoice)

internal fun remoteAccessoryChoices(remote: RemoteClientState): List<AccessoryDeviceChoice> =
    remote.devices.accessories.mapNotNull(::remoteAccessoryDeviceChoice)

internal fun remoteAutoExposureMode(remote: RemoteClientState): AutoExposureMode =
    AutoExposureMode.entries.firstOrNull {
        it.name.equals(remote.camera.autoExposureMode, ignoreCase = true)
    } ?: AutoExposureMode.OFF

internal fun remoteCameraCfa(remote: RemoteClientState): SerCfaInterpretation =
    SerCfaInterpretation.entries.firstOrNull {
        it.name.equals(remote.camera.cfa, ignoreCase = true)
    } ?: SerCfaInterpretation.AUTO

internal fun remoteAwbMode(remote: RemoteClientState): FrameProcessor.AwbMode =
    FrameProcessor.AwbMode.entries.firstOrNull {
        it.name.equals(remote.camera.awbMode, ignoreCase = true)
    } ?: FrameProcessor.AwbMode.OFF

internal fun remoteRecordFormat(remote: RemoteClientState): RecordFormat {
    val format = remote.recording.format?.takeIf(String::isNotBlank) ?: remote.capture.recordFormat
    return RecordFormat.entries.firstOrNull { it.name.equals(format, ignoreCase = true) } ?: RecordFormat.MP4
}

internal fun remoteRecordLimit(remote: RemoteClientState): RecordLimit =
    RecordLimit(
        type = RecordLimitType.entries.firstOrNull {
            it.name.equals(remote.recording.limitType, ignoreCase = true)
        } ?: RecordLimitType.NONE,
        value = remote.recording.limitValue.coerceAtLeast(0)
    )

internal fun remoteAutofocusProgress(remote: RemoteClientState): AutofocusProgress {
    fun measurement(value: RemoteAutofocusMeasurementTelemetry?): FocusMeasurement? =
        value?.let { FocusMeasurement(it.hfr, it.uncertainty, it.stars) }
    val progress = remote.autofocus
    return AutofocusProgress(
        phase = AutofocusPhase.entries.firstOrNull {
            it.name.equals(progress.phase, ignoreCase = true)
        } ?: AutofocusPhase.IDLE,
        samples = progress.samples.map { sample ->
            FocusSample(
                position = sample.position,
                measurement = FocusMeasurement(sample.hfr, sample.uncertainty, sample.stars)
            )
        },
        baseline = measurement(progress.baseline),
        fit = progress.fit?.let {
            FocusFit(
                center = it.center,
                scale = it.scale,
                a = it.a,
                b = it.b,
                c = it.c,
                model = if (it.model.equals("hyperbolic", ignoreCase = true)) {
                    FocusCurveModel.HYPERBOLIC
                } else {
                    FocusCurveModel.QUADRATIC
                },
                rSquared = it.rSquared,
                rejectedPositions = it.rejectedPositions
            )
        },
        target = progress.target,
        validation = measurement(progress.validation),
        sampledPositions = progress.sampledPositions.coerceAtLeast(0),
        plannedPositions = progress.plannedPositions.coerceAtLeast(0),
        positionRestored = progress.positionRestored,
        issue = progress.issue?.let { name ->
            AutofocusIssue.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        },
        detail = progress.detail
    )
}
