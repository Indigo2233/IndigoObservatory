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
import com.indigo.mobileobservatory.camera.CameraInfo
import com.indigo.mobileobservatory.camera.CameraNativeReadoutMode
import com.indigo.mobileobservatory.camera.CaptureSelection
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.camera.CoolingInfo
import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.camera.GainControlKind
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.PreviewFrame
import com.indigo.mobileobservatory.camera.ReadoutMode
import com.indigo.mobileobservatory.camera.toupcam.FilterWheelInfo
import com.indigo.mobileobservatory.camera.toupcam.EAFInfo
import com.indigo.mobileobservatory.guide.GuideCalibration
import com.indigo.mobileobservatory.guide.GuideCalibrationAdvisory
import com.indigo.mobileobservatory.guide.GuideCalibrationState
import com.indigo.mobileobservatory.guide.GuideDisplayFrame
import com.indigo.mobileobservatory.guide.GuideHistoryPoint
import com.indigo.mobileobservatory.guide.GuideStar
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountMotionState
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.mount.MountSite
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.mount.MountTrackingRate
import com.indigo.mobileobservatory.pointing.AxisReadingKind
import com.indigo.mobileobservatory.pointing.MountModelRevision
import com.indigo.mobileobservatory.pointing.PointingMountCapabilities
import com.indigo.mobileobservatory.remote.RemoteClientController
import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteCoolingInfo
import com.indigo.mobileobservatory.remote.RemoteFocuserInfoTelemetry
import com.indigo.mobileobservatory.remote.RemoteGainCapabilityState
import com.indigo.mobileobservatory.remote.RemotePreviewFrame
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.sequence.SequenceRunState
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.SimpleSequenceTarget
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.stacking.LiveStackState
import com.indigo.mobileobservatory.stacking.CalibrationType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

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
        "error" -> MountConnectionState.Error("Host 赤道仪异常")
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
        slewing = type == MountMotionType.GOTO,
        holdStop = type != MountMotionType.IDLE && type != MountMotionType.MANUAL,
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
        writeTime = caps.writeTime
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
        listOf(
            com.indigo.mobileobservatory.remote.RemoteSequenceRowTelemetry(
                exposureSeconds = sequence.exposureSeconds ?: 30.0,
                gain = sequence.gain ?: -1,
                count = sequence.count ?: 1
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
                mosaicCenterDecDeg = target.mosaicCenterDecDeg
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

internal fun RemoteClientState.isRemoteConnectedOrReconnecting(): Boolean =
    phase == RemoteClientPhase.CONNECTED || phase == RemoteClientPhase.RECONNECTING
