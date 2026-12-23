package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryResourceIds
import com.indigo.mobileobservatory.iris.capability.IrisResolvedComputationResource
import com.indigo.mobileobservatory.iris.capability.IrisResourceId
import com.indigo.mobileobservatory.iris.capability.IrisValue
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.ui.viewmodel.IrisPlateSolveSnapshot

internal val IRIS_CAPTURE_RESOURCE_ID = IrisObservatoryResourceIds.CAPTURE_STATE
internal val IRIS_REMOTE_RESOURCE_ID = IrisObservatoryResourceIds.REMOTE_STATE

/** Builds immutable typed snapshots from the same StateFlows used by the local controls. */
internal fun irisSkySnapshot(
    captureTarget: String?,
    imageType: String,
    cameraConnected: Boolean,
    mountTrackingEnabled: Boolean?,
    mountTrackingRate: String?,
    precisionGotoPhase: String,
    precisionGotoActive: Boolean,
): IrisValue.Record {
    val fields = linkedMapOf<String, IrisValue>(
        "imageType" to IrisValue.Text(imageType),
        "cameraConnected" to IrisValue.Flag(cameraConnected),
        "precisionGotoActive" to IrisValue.Flag(precisionGotoActive),
        "precisionGotoPhase" to IrisValue.Text(precisionGotoPhase),
    )
    captureTarget?.trim()?.takeIf(String::isNotEmpty)?.take(64)?.let {
        fields["captureTarget"] = IrisValue.Text(it)
    }
    mountTrackingEnabled?.let { fields["mountTrackingEnabled"] = IrisValue.Flag(it) }
    mountTrackingRate?.let { fields["mountTrackingRate"] = IrisValue.Text(it) }
    return IrisValue.Record(fields)
}

internal fun irisCaptureSnapshot(viewModel: CameraViewModel): IrisValue.Record {
    val connection = viewModel.connectionState.value
    val connected = connection is ConnectionState.Connected
    val captureFields = linkedMapOf<String, IrisValue>(
        "cameraStatus" to IrisValue.Text(connectionStatus(connection)),
        "connected" to IrisValue.Flag(connected),
        "recording" to IrisValue.Flag(viewModel.isRecording.value),
        "finalizingRecording" to IrisValue.Flag(viewModel.recordingFinalizing.value),
        "virtualObservation" to IrisValue.Flag(viewModel.virtualObservation.value != null),
    )
    if (viewModel.isRecording.value) {
        captureFields["recordedFrames"] = IrisValue.Quantity(viewModel.recordingFrameCount.value.toDouble(), "count")
    }
    if (connected) {
        val roi = viewModel.roi.value
        val planet = viewModel.planetTrackingUi.value
        captureFields["previewPaused"] = IrisValue.Flag(viewModel.previewPaused.value)
        captureFields["exposureMicroseconds"] = IrisValue.Quantity(viewModel.exposureUs.value.toDouble(), "us")
        captureFields["gain"] = IrisValue.Quantity(viewModel.gain.value.toDouble(), "gain")
        captureFields["binning"] = IrisValue.Quantity(viewModel.binning.value.toDouble(), "count")
        captureFields["roiWidth"] = IrisValue.Quantity(roi.width.toDouble(), "pixel")
        captureFields["roiHeight"] = IrisValue.Quantity(roi.height.toDouble(), "pixel")
        captureFields["photoFormat"] = IrisValue.Text(viewModel.captureFormat.value.name)
        captureFields["videoFormat"] = IrisValue.Text(viewModel.recordFormat.value.name)
        captureFields["roiApplying"] = IrisValue.Flag(viewModel.roiApplying.value)
        captureFields["focusAssist"] = IrisValue.Flag(viewModel.focusAssistEnabled.value)
        captureFields["planetTrackingMode"] = IrisValue.Text(planet.mode.name)
        captureFields["planetTrackingPhase"] = IrisValue.Text(planet.phase.name)
    }
    return IrisValue.Record(captureFields)
}

internal fun irisEquipmentSnapshot(
    cameraStatus: String,
    guideCameraStatus: String,
    mountStatus: String,
    filterWheelConnected: Boolean,
    filterWheelMoving: Boolean,
    filterWheelPosition: Int?,
    focuserConnected: Boolean,
    focuserMoving: Boolean,
    focuserPosition: Int?,
    focuserTemperatureC: Double?,
    coverConnected: Boolean,
    coverState: String?,
    calibratorState: String?,
    calibratorBrightness: Int?,
    rotatorConnected: Boolean,
    rotatorMoving: Boolean,
    rotatorAngleDeg: Double?,
    rotatorPositionSteps: Int?,
    powerBoxConnected: Boolean,
    powerBoxDcOutputs: List<Boolean>?,
    powerBoxUsbMaster: Boolean?,
    powerBoxUsbOutputs: List<Boolean>?,
): IrisValue.Record {
    val fields = linkedMapOf<String, IrisValue>(
        "cameraStatus" to IrisValue.Text(cameraStatus),
        "guideCameraStatus" to IrisValue.Text(guideCameraStatus),
        "mountStatus" to IrisValue.Text(mountStatus),
        "filterWheelConnected" to IrisValue.Flag(filterWheelConnected),
        "filterWheelMoving" to IrisValue.Flag(filterWheelMoving),
        "focuserConnected" to IrisValue.Flag(focuserConnected),
        "focuserMoving" to IrisValue.Flag(focuserMoving),
        "coverConnected" to IrisValue.Flag(coverConnected),
        "rotatorConnected" to IrisValue.Flag(rotatorConnected),
        "rotatorMoving" to IrisValue.Flag(rotatorMoving),
        "powerBoxConnected" to IrisValue.Flag(powerBoxConnected),
    )
    if (filterWheelConnected && filterWheelPosition != null) {
        fields["filterWheelPosition"] = IrisValue.Quantity(filterWheelPosition.coerceAtLeast(0).toDouble(), "count")
    }
    if (focuserConnected) {
        focuserPosition?.let { fields["focuserPosition"] = IrisValue.Quantity(it.coerceAtLeast(0).toDouble(), "count") }
        focuserTemperatureC?.takeIf { it.isFinite() }?.let {
            fields["focuserTemperatureC"] = IrisValue.Quantity(it, "degC")
        }
    }
    if (coverConnected) {
        coverState?.let { fields["coverState"] = IrisValue.Text(it) }
        calibratorState?.let { fields["calibratorState"] = IrisValue.Text(it) }
        calibratorBrightness?.let {
            fields["calibratorBrightness"] = IrisValue.Quantity(it.coerceAtLeast(0).toDouble(), "count")
        }
    }
    if (rotatorConnected) {
        rotatorAngleDeg?.takeIf { it.isFinite() }?.let {
            fields["rotatorAngleDeg"] = IrisValue.Quantity(it, "deg")
        }
        rotatorPositionSteps?.let {
            fields["rotatorPositionSteps"] = IrisValue.Quantity(it.toDouble(), "count")
        }
    }
    if (powerBoxConnected) {
        powerBoxDcOutputs?.take(8)?.let { outputs ->
            fields["powerBoxDcOutputs"] = IrisValue.Sequence(outputs.map { IrisValue.Flag(it) })
        }
        powerBoxUsbMaster?.let { fields["powerBoxUsbMaster"] = IrisValue.Flag(it) }
        powerBoxUsbOutputs?.take(8)?.let { outputs ->
            fields["powerBoxUsbOutputs"] = IrisValue.Sequence(outputs.map { IrisValue.Flag(it) })
        }
    }
    return IrisValue.Record(fields)
}

internal fun irisEnvironmentSnapshot(
    coolerOn: Boolean,
    sensorTemperatureC: Double,
    targetTemperatureC: Double,
    coolingPowerPercent: Double,
    ambientTemperatureC: Double?,
    humidityPercent: Double?,
    dewPointC: Double?,
    heaterSupported: Boolean,
    heaterLevel: Int,
    heaterMaxLevel: Int,
    fanSupported: Boolean,
    fanLevel: Int,
    fanMaxLevel: Int,
): IrisValue.Record {
    val fields = linkedMapOf<String, IrisValue>(
        "coolerOn" to IrisValue.Flag(coolerOn),
        "sensorTemperatureC" to IrisValue.Quantity(sensorTemperatureC, "degC"),
        "targetTemperatureC" to IrisValue.Quantity(targetTemperatureC, "degC"),
        "coolingPowerPercent" to IrisValue.Quantity(coolingPowerPercent.coerceIn(0.0, 100.0), "%"),
        "heaterSupported" to IrisValue.Flag(heaterSupported),
        "heaterLevel" to IrisValue.Quantity(heaterLevel.coerceAtLeast(0).toDouble(), "count"),
        "heaterMaxLevel" to IrisValue.Quantity(heaterMaxLevel.coerceAtLeast(0).toDouble(), "count"),
        "fanSupported" to IrisValue.Flag(fanSupported),
        "fanLevel" to IrisValue.Quantity(fanLevel.coerceAtLeast(0).toDouble(), "count"),
        "fanMaxLevel" to IrisValue.Quantity(fanMaxLevel.coerceAtLeast(0).toDouble(), "count"),
    )
    ambientTemperatureC?.takeIf { it.isFinite() }?.let {
        fields["ambientTemperatureC"] = IrisValue.Quantity(it, "degC")
    }
    humidityPercent?.takeIf { it.isFinite() }?.let {
        fields["humidityPercent"] = IrisValue.Quantity(it.coerceIn(0.0, 100.0), "%")
    }
    dewPointC?.takeIf { it.isFinite() }?.let {
        fields["dewPointC"] = IrisValue.Quantity(it, "degC")
    }
    return IrisValue.Record(fields)
}

internal fun irisSolarScanSnapshot(
    phase: String,
    busy: Boolean,
    hardwareActive: Boolean,
    mountTesting: Boolean,
    manualTrialPreparing: Boolean,
    manualTrialRecording: Boolean,
    trialMoving: Boolean,
    completedLegs: Int,
    totalLegs: Int,
    currentLeg: Int,
    slitMode: String,
    sourceSelected: Boolean,
    analysisAvailable: Boolean,
    historyAvailable: Boolean,
    lastReconstructionAvailable: Boolean,
    progressPercent: Double,
): IrisValue.Record = IrisValue.Record(
    linkedMapOf(
        "phase" to IrisValue.Text(phase),
        "busy" to IrisValue.Flag(busy),
        "hardwareActive" to IrisValue.Flag(hardwareActive),
        "mountTesting" to IrisValue.Flag(mountTesting),
        "manualTrialPreparing" to IrisValue.Flag(manualTrialPreparing),
        "manualTrialRecording" to IrisValue.Flag(manualTrialRecording),
        "trialMoving" to IrisValue.Flag(trialMoving),
        "completedLegs" to IrisValue.Quantity(completedLegs.coerceAtLeast(0).toDouble(), "count"),
        "totalLegs" to IrisValue.Quantity(totalLegs.coerceAtLeast(0).toDouble(), "count"),
        "currentLeg" to IrisValue.Quantity(currentLeg.coerceAtLeast(0).toDouble(), "count"),
        "slitMode" to IrisValue.Text(slitMode),
        "sourceSelected" to IrisValue.Flag(sourceSelected),
        "analysisAvailable" to IrisValue.Flag(analysisAvailable),
        "historyAvailable" to IrisValue.Flag(historyAvailable),
        "lastReconstructionAvailable" to IrisValue.Flag(lastReconstructionAvailable),
        "progressPercent" to IrisValue.Quantity(progressPercent.coerceIn(0.0, 100.0), "%"),
    )
)

internal fun irisPlateSolveSnapshot(snapshot: IrisPlateSolveSnapshot?): IrisValue.Record {
    val fields = linkedMapOf<String, IrisValue>(
        "available" to IrisValue.Flag(snapshot != null),
        "success" to IrisValue.Flag(snapshot?.success == true),
    )
    if (snapshot != null && snapshot.success) {
        snapshot.raDeg?.let { fields["raDeg"] = IrisValue.Quantity(it, "deg") }
        snapshot.decDeg?.let { fields["decDeg"] = IrisValue.Quantity(it, "deg") }
        snapshot.rotationDeg?.let { fields["rotationDeg"] = IrisValue.Quantity(it, "deg") }
        snapshot.fovWidthDeg?.let { fields["fovWidthDeg"] = IrisValue.Quantity(it, "deg") }
        snapshot.fovHeightDeg?.let { fields["fovHeightDeg"] = IrisValue.Quantity(it, "deg") }
        snapshot.pixelScaleArcsec?.let { fields["pixelScaleArcsec"] = IrisValue.Quantity(it, "arcsec") }
        snapshot.matchedStars?.let { fields["matchedStars"] = IrisValue.Quantity(it.toDouble(), "count") }
        snapshot.rmsResidualDeg?.let { fields["rmsResidualDeg"] = IrisValue.Quantity(it, "deg") }
        snapshot.confidence?.let { fields["confidence"] = IrisValue.Quantity(it, "ratio") }
    }
    return IrisValue.Record(fields)
}

internal fun irisLiveComputationResources(viewModel: CameraViewModel): Map<IrisResourceId, IrisResolvedComputationResource> {
    val connection = viewModel.connectionState.value
    val captureValue = irisCaptureSnapshot(viewModel)
    val connected = connection is ConnectionState.Connected
    val precisionGoto = viewModel.precisionGotoProgress.value
    val skyValue = irisSkySnapshot(
        captureTarget = viewModel.captureSelection.value.targetName,
        imageType = viewModel.captureSelection.value.imageType,
        cameraConnected = connected,
        mountTrackingEnabled = viewModel.mountTrackingEnabled.value,
        mountTrackingRate = viewModel.mountTrackingRate.value?.name,
        precisionGotoPhase = precisionGoto.phase.name,
        precisionGotoActive = precisionGoto.isActive,
    )
    val powerTelemetry = viewModel.powerBoxTelemetry.value
    val equipmentValue = irisEquipmentSnapshot(
        cameraStatus = connectionStatus(connection),
        guideCameraStatus = connectionStatus(viewModel.guideConnectionState.value),
        mountStatus = connectionStatus(viewModel.mountConnectionState.value),
        filterWheelConnected = viewModel.filterWheelConnected.value,
        filterWheelMoving = viewModel.filterWheelMoving.value,
        filterWheelPosition = viewModel.filterWheelPosition.value,
        focuserConnected = viewModel.eafConnected.value,
        focuserMoving = viewModel.eafMoving.value,
        focuserPosition = viewModel.eafPosition.value,
        focuserTemperatureC = viewModel.eafTemperature.value?.toDouble(),
        coverConnected = viewModel.coverConnected.value,
        coverState = viewModel.coverState.value.name,
        calibratorState = viewModel.calibratorState.value.name,
        calibratorBrightness = viewModel.calibratorBrightness.value,
        rotatorConnected = viewModel.rotatorConnected.value,
        rotatorMoving = viewModel.rotatorMoving.value,
        rotatorAngleDeg = viewModel.rotatorAngle.value,
        rotatorPositionSteps = viewModel.rotatorPositionSteps.value,
        powerBoxConnected = viewModel.powerBoxConnected.value,
        powerBoxDcOutputs = powerTelemetry?.dcOutputs,
        powerBoxUsbMaster = powerTelemetry?.usbMasterEnabled,
        powerBoxUsbOutputs = powerTelemetry?.usbOutputs,
    )
    val environmentValue = irisEnvironmentSnapshot(
        coolerOn = viewModel.coolerOn.value,
        sensorTemperatureC = viewModel.sensorTempTenths.value / 10.0,
        targetTemperatureC = viewModel.targetTempTenths.value / 10.0,
        coolingPowerPercent = viewModel.coolingPowerPct.value.toDouble(),
        ambientTemperatureC = powerTelemetry?.ambientTemperatureC,
        humidityPercent = powerTelemetry?.humidityPercent,
        dewPointC = powerTelemetry?.dewPointC,
        heaterSupported = viewModel.heaterSupported.value,
        heaterLevel = viewModel.heaterLevel.value,
        heaterMaxLevel = viewModel.heaterMaxLevel.value,
        fanSupported = viewModel.fanSupported.value,
        fanLevel = viewModel.fanLevel.value,
        fanMaxLevel = viewModel.fanMaxLevel.value,
    )

    val controller = viewModel.remoteObservatory
    val remoteValue = irisRemoteProjection(
        host = controller.state.value,
        client = viewModel.remoteClient.state.value,
        broadcast = controller.liveBroadcast.state.value,
    ).toTypedValue()

    val sequenceRuntime = viewModel.sequenceRuntime
    val sequenceState = sequenceRuntime.state.value
    val sequenceValue = irisSequenceSnapshot(
        enabled = SequenceFeature.ENABLED,
        phase = sequenceState.phase.name,
        framesDone = sequenceState.framesDone,
        locked = sequenceRuntime.locked.value,
        unconfirmedExposure = sequenceRuntime.unconfirmedExposure.value,
        currentInstruction = sequenceState.currentClassName?.let { SequenceCatalog.specByClass(it)?.id ?: "unlisted" },
    )

    val guideConnection = viewModel.guideConnectionState.value
    val guidingValue = irisGuidingSnapshot(
        guideCameraStatus = connectionStatus(guideConnection),
        mainCameraStatus = connectionStatus(connection),
        running = viewModel.guideRunning.value,
        starting = viewModel.guideAutoStarting.value,
        calibrating = viewModel.guideCalibrating.value,
        calibrationState = viewModel.guideCalibrationState.value.name,
        calibrationAvailable = viewModel.guideCalibration.value != null,
        starSelected = viewModel.guideStar.value != null,
        starCount = viewModel.guideStars.value.size,
        guideConnected = guideConnection is ConnectionState.Connected,
        exposureMicroseconds = viewModel.guideExposureUs.value.toDouble(),
        gain = viewModel.guideGain.value.toDouble(),
        raRmsPixels = viewModel.guideRaRmsPx.value.toDouble(),
        decRmsPixels = viewModel.guideDecRmsPx.value.toDouble(),
        totalRmsPixels = viewModel.guideTotalRmsPx.value.toDouble(),
    )

    val stacking = viewModel.stacking
    val live = stacking.live.state.value
    val offline = stacking.task.value
    val stackingValue = irisStackingSnapshot(
        livePhase = live.phase.name,
        liveTarget = stacking.liveTarget.value.name,
        showLiveStack = stacking.showLiveStack.value,
        liveReceived = live.received,
        liveAccepted = live.accepted,
        liveRejected = live.rejected,
        liveDropped = live.dropped,
        liveExposureSeconds = live.exposureSeconds,
        liveStars = live.stars,
        liveRmsPixels = live.rmsPixels,
        offlinePhase = offline.phase.name,
        offlineTarget = stacking.offlineTarget.value.name,
        sourceLoaded = offline.source != null,
        offlineCompleted = offline.completed,
        offlineTotal = offline.total,
    )

    val mountConnection = viewModel.mountConnectionState.value
    val mountConnected = mountConnection == MountConnectionState.Connected
    val motion = viewModel.mountMotionState.value
    val pointing = viewModel.mountPointingCapabilities.value
    val mountValue = irisMountSnapshot(
        connectionStatus = connectionStatus(mountConnection),
        connected = mountConnected,
        accessMode = viewModel.mountAccessMode.value.name,
        supportsGoto = pointing.goto,
        supportsSync = pointing.sync,
        supportsTracking = pointing.tracking,
        supportsManualMove = pointing.manualMove,
        trackingEnabled = viewModel.mountTrackingEnabled.value,
        trackingRate = viewModel.mountTrackingRate.value?.name,
        motionType = motion.type.name,
        motionStopping = motion.isStopping,
        motionSlewing = motion.slewing,
        precisionGotoPhase = viewModel.precisionGotoProgress.value.phase.name,
    )
    val remoteClient = viewModel.remoteClient.state.value
    val solarValue = if (remoteClient.isRemoteActive) {
        val solar = remoteClient.host.solarScan
        irisSolarScanSnapshot(
            phase = solar.phase,
            busy = solar.busy,
            hardwareActive = solar.hardwareActive,
            mountTesting = solar.mountTesting,
            manualTrialPreparing = solar.manualTrialPreparing,
            manualTrialRecording = solar.manualTrialRecording,
            trialMoving = solar.trialMoving,
            completedLegs = solar.completedLegs,
            totalLegs = solar.totalLegs,
            currentLeg = solar.currentLeg,
            slitMode = solar.slitMode,
            sourceSelected = solar.trials.isNotEmpty(),
            analysisAvailable = solar.trials.isNotEmpty() || solar.hasRuns,
            historyAvailable = solar.hasRuns,
            lastReconstructionAvailable = solar.lastReconstruction != null,
            progressPercent = solar.progress * 100.0,
        )
    } else {
        val solar = viewModel.solarScanViewModel.state.value
        irisSolarScanSnapshot(
            phase = solar.phase.name,
            busy = solar.busy,
            hardwareActive = solar.hardwareActive,
            mountTesting = solar.mountTesting,
            manualTrialPreparing = solar.manualTrialPreparing,
            manualTrialRecording = solar.manualTrialRecording,
            trialMoving = solar.trialMoving,
            completedLegs = solar.completedLegs,
            totalLegs = solar.totalLegs,
            currentLeg = solar.currentLeg,
            slitMode = solar.slitMode.name,
            sourceSelected = solar.selectedFile != null,
            analysisAvailable = solar.analysis != null,
            historyAvailable = solar.runs.isNotEmpty(),
            lastReconstructionAvailable = solar.lastReconstruction != null,
            progressPercent = solar.progress.toDouble() * 100.0,
        )
    }
    val plateSolveValue = irisPlateSolveSnapshot(viewModel.lastPlateSolveSummary.value)

    return mapOf(
        IrisObservatoryResourceIds.SKY_STATE to IrisResolvedComputationResource(skyValue, irisContentRevision(skyValue)),
        IRIS_CAPTURE_RESOURCE_ID to IrisResolvedComputationResource(captureValue, irisContentRevision(captureValue)),
        IrisObservatoryResourceIds.EQUIPMENT_STATE to IrisResolvedComputationResource(equipmentValue, irisContentRevision(equipmentValue)),
        IrisObservatoryResourceIds.ENVIRONMENT_STATE to IrisResolvedComputationResource(environmentValue, irisContentRevision(environmentValue)),
        IRIS_REMOTE_RESOURCE_ID to IrisResolvedComputationResource(remoteValue, irisContentRevision(remoteValue)),
        IrisObservatoryResourceIds.SEQUENCE_STATE to IrisResolvedComputationResource(sequenceValue, irisContentRevision(sequenceValue)),
        IrisObservatoryResourceIds.GUIDING_STATE to IrisResolvedComputationResource(guidingValue, irisContentRevision(guidingValue)),
        IrisObservatoryResourceIds.STACKING_STATE to IrisResolvedComputationResource(stackingValue, irisContentRevision(stackingValue)),
        IrisObservatoryResourceIds.MOUNT_STATE to IrisResolvedComputationResource(mountValue, irisContentRevision(mountValue)),
        IrisObservatoryResourceIds.SOLAR_SCAN_STATE to IrisResolvedComputationResource(solarValue, irisContentRevision(solarValue)),
        IrisObservatoryResourceIds.PLATE_SOLVE_STATE to IrisResolvedComputationResource(plateSolveValue, irisContentRevision(plateSolveValue)),
    )
}

/** Typed read-only projections assembled from the same live state flows as the UI. */
internal fun irisSequenceSnapshot(
    enabled: Boolean,
    phase: String,
    framesDone: Int,
    locked: Boolean,
    unconfirmedExposure: Boolean,
    currentInstruction: String? = null,
): IrisValue.Record {
    val fields = linkedMapOf<String, IrisValue>(
        "enabled" to IrisValue.Flag(enabled),
        "phase" to IrisValue.Text(phase),
        "framesDone" to IrisValue.Quantity(framesDone.toDouble(), "count"),
        "locked" to IrisValue.Flag(locked),
        "unconfirmedExposure" to IrisValue.Flag(unconfirmedExposure),
    )
    currentInstruction?.takeIf(String::isNotBlank)?.let { fields["currentInstruction"] = IrisValue.Text(it) }
    return IrisValue.Record(fields)
}

internal fun irisGuidingSnapshot(
    guideCameraStatus: String,
    mainCameraStatus: String,
    running: Boolean,
    starting: Boolean,
    calibrating: Boolean,
    calibrationState: String,
    calibrationAvailable: Boolean,
    starSelected: Boolean,
    starCount: Int,
    guideConnected: Boolean,
    exposureMicroseconds: Double,
    gain: Double,
    raRmsPixels: Double,
    decRmsPixels: Double,
    totalRmsPixels: Double,
): IrisValue.Record {
    val fields = linkedMapOf<String, IrisValue>(
        "guideCameraStatus" to IrisValue.Text(guideCameraStatus),
        "mainCameraStatus" to IrisValue.Text(mainCameraStatus),
        "running" to IrisValue.Flag(running),
        "starting" to IrisValue.Flag(starting),
        "calibrating" to IrisValue.Flag(calibrating),
        "calibrationState" to IrisValue.Text(calibrationState),
        "calibrationAvailable" to IrisValue.Flag(calibrationAvailable),
        "starSelected" to IrisValue.Flag(starSelected),
        "starCount" to IrisValue.Quantity(starCount.toDouble(), "count"),
    )
    if (guideConnected && exposureMicroseconds.isFinite() && gain.isFinite()) {
        fields["exposureMicroseconds"] = IrisValue.Quantity(exposureMicroseconds, "us")
        fields["gain"] = IrisValue.Quantity(gain, "gain")
    }
    if (running && raRmsPixels.isFinite() && decRmsPixels.isFinite() && totalRmsPixels.isFinite()) {
        fields["raRmsPixels"] = IrisValue.Quantity(raRmsPixels, "pixel")
        fields["decRmsPixels"] = IrisValue.Quantity(decRmsPixels, "pixel")
        fields["totalRmsPixels"] = IrisValue.Quantity(totalRmsPixels, "pixel")
    }
    return IrisValue.Record(fields)
}

internal fun irisStackingSnapshot(
    livePhase: String,
    liveTarget: String,
    showLiveStack: Boolean,
    liveReceived: Long,
    liveAccepted: Long,
    liveRejected: Long,
    liveDropped: Long,
    liveExposureSeconds: Double,
    liveStars: Int,
    liveRmsPixels: Double,
    offlinePhase: String,
    offlineTarget: String,
    sourceLoaded: Boolean,
    offlineCompleted: Long,
    offlineTotal: Long,
): IrisValue.Record {
    val fields = linkedMapOf<String, IrisValue>(
        "livePhase" to IrisValue.Text(livePhase),
        "liveTarget" to IrisValue.Text(liveTarget),
        "showLiveStack" to IrisValue.Flag(showLiveStack),
        "liveReceived" to IrisValue.Quantity(liveReceived.toDouble(), "count"),
        "liveAccepted" to IrisValue.Quantity(liveAccepted.toDouble(), "count"),
        "liveRejected" to IrisValue.Quantity(liveRejected.toDouble(), "count"),
        "liveDropped" to IrisValue.Quantity(liveDropped.toDouble(), "count"),
        "offlinePhase" to IrisValue.Text(offlinePhase),
        "offlineTarget" to IrisValue.Text(offlineTarget),
        "sourceLoaded" to IrisValue.Flag(sourceLoaded),
        "offlineCompleted" to IrisValue.Quantity(offlineCompleted.toDouble(), "count"),
        "offlineTotal" to IrisValue.Quantity(offlineTotal.toDouble(), "count"),
    )
    if (liveAccepted > 0L && liveExposureSeconds.isFinite() && liveRmsPixels.isFinite()) {
        fields["liveExposureSeconds"] = IrisValue.Quantity(liveExposureSeconds, "s")
        fields["liveStars"] = IrisValue.Quantity(liveStars.toDouble(), "count")
        fields["liveRmsPixels"] = IrisValue.Quantity(liveRmsPixels, "pixel")
    }
    return IrisValue.Record(fields)
}

internal fun irisMountSnapshot(
    connectionStatus: String,
    connected: Boolean,
    accessMode: String,
    supportsGoto: Boolean,
    supportsSync: Boolean,
    supportsTracking: Boolean,
    supportsManualMove: Boolean,
    trackingEnabled: Boolean?,
    trackingRate: String?,
    motionType: String,
    motionStopping: Boolean,
    motionSlewing: Boolean,
    precisionGotoPhase: String,
): IrisValue.Record {
    val fields = linkedMapOf<String, IrisValue>(
        "connectionStatus" to IrisValue.Text(connectionStatus),
        "motionType" to IrisValue.Text(motionType),
        "motionStopping" to IrisValue.Flag(motionStopping),
        "motionSlewing" to IrisValue.Flag(motionSlewing),
        "precisionGotoPhase" to IrisValue.Text(precisionGotoPhase),
    )
    if (connected) {
        fields["accessMode"] = IrisValue.Text(accessMode)
        fields["supportsGoto"] = IrisValue.Flag(supportsGoto)
        fields["supportsSync"] = IrisValue.Flag(supportsSync)
        fields["supportsTracking"] = IrisValue.Flag(supportsTracking)
        fields["supportsManualMove"] = IrisValue.Flag(supportsManualMove)
    }
    trackingEnabled?.let { fields["trackingEnabled"] = IrisValue.Flag(it) }
    trackingRate?.let { fields["trackingRate"] = IrisValue.Text(it) }
    return IrisValue.Record(fields)
}

internal fun connectionStatus(state: ConnectionState): String = when (state) {
    ConnectionState.Disconnected -> "disconnected"
    ConnectionState.Enumerating -> "enumerating"
    ConnectionState.Connecting -> "connecting"
    is ConnectionState.Connected -> "connected"
    is ConnectionState.Error -> "error"
}

internal fun connectionStatus(state: MountConnectionState): String = when (state) {
    MountConnectionState.Disconnected -> "disconnected"
    MountConnectionState.Connecting -> "connecting"
    MountConnectionState.Connected -> "connected"
    is MountConnectionState.Error -> "error"
}

/** Deterministic content revision for immutable local snapshots, not a security signature. */
internal fun irisContentRevision(value: IrisValue): Long {
    var hash = 0xcbf29ce484222325UL.toLong()
    fun mix(text: String) {
        for (character in text) {
            hash = hash xor character.code.toLong()
            hash *= 0x100000001b3L
        }
        hash = hash xor 0x1fL
        hash *= 0x100000001b3L
    }
    fun visit(current: IrisValue) {
        when (current) {
            is IrisValue.Quantity -> {
                mix("quantity")
                mix(current.unit)
                mix(current.value.toRawBits().toString())
                mix(current.uncertainty?.toRawBits()?.toString() ?: "none")
            }
            is IrisValue.Instant -> {
                mix("instant")
                mix(current.epochMillis.toString())
                mix(current.timeScale)
            }
            is IrisValue.Duration -> {
                mix("duration")
                mix(current.seconds.toRawBits().toString())
            }
            is IrisValue.Flag -> {
                mix("flag")
                mix(current.value.toString())
            }
            is IrisValue.Text -> {
                mix("text")
                mix(current.value)
            }
            is IrisValue.Record -> {
                mix("record")
                current.fields.toSortedMap().forEach { (name, field) ->
                    mix(name)
                    visit(field)
                }
            }
            is IrisValue.Sequence -> {
                mix("sequence")
                current.values.forEach(::visit)
            }
        }
    }
    visit(value)
    return hash and Long.MAX_VALUE
}
