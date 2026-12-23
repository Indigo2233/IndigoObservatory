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

internal val IRIS_CAPTURE_RESOURCE_ID = IrisObservatoryResourceIds.CAPTURE_STATE
internal val IRIS_REMOTE_RESOURCE_ID = IrisObservatoryResourceIds.REMOTE_STATE

/** Builds immutable typed snapshots from the same StateFlows used by the local controls. */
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

internal fun irisLiveComputationResources(viewModel: CameraViewModel): Map<IrisResourceId, IrisResolvedComputationResource> {
    val connection = viewModel.connectionState.value
    val captureValue = irisCaptureSnapshot(viewModel)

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

    return mapOf(
        IRIS_CAPTURE_RESOURCE_ID to IrisResolvedComputationResource(captureValue, irisContentRevision(captureValue)),
        IRIS_REMOTE_RESOURCE_ID to IrisResolvedComputationResource(remoteValue, irisContentRevision(remoteValue)),
        IrisObservatoryResourceIds.SEQUENCE_STATE to IrisResolvedComputationResource(sequenceValue, irisContentRevision(sequenceValue)),
        IrisObservatoryResourceIds.GUIDING_STATE to IrisResolvedComputationResource(guidingValue, irisContentRevision(guidingValue)),
        IrisObservatoryResourceIds.STACKING_STATE to IrisResolvedComputationResource(stackingValue, irisContentRevision(stackingValue)),
        IrisObservatoryResourceIds.MOUNT_STATE to IrisResolvedComputationResource(mountValue, irisContentRevision(mountValue)),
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

private fun connectionStatus(state: ConnectionState): String = when (state) {
    ConnectionState.Disconnected -> "disconnected"
    ConnectionState.Enumerating -> "enumerating"
    ConnectionState.Connecting -> "connecting"
    is ConnectionState.Connected -> "connected"
    is ConnectionState.Error -> "error"
}

private fun connectionStatus(state: MountConnectionState): String = when (state) {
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
