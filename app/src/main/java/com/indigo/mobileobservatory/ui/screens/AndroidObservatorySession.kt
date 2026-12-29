package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.asImageBitmap
import com.indigo.mobileobservatory.accessories.power.DewHeaterMode
import com.indigo.mobileobservatory.camera.AutoExposureMode
import com.indigo.mobileobservatory.camera.Camera
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.camera.FrameProcessor
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.ReadoutMode
import com.indigo.mobileobservatory.guide.GuideAlgorithm
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.planet.PlanetTrackingMode
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SequenceTemplateKind
import com.indigo.mobileobservatory.sequence.textField
import com.indigo.mobileobservatory.stacking.CalibrationType
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.stacking.SerCfaInterpretation
import com.indigo.mobileobservatory.stacking.StackTarget
import com.indigo.mobileobservatory.ui.components.RecordLimit
import com.indigo.mobileobservatory.ui.components.RecordLimitType
import com.indigo.mobileobservatory.ui.devices.DeviceConnectionRules
import com.indigo.mobileobservatory.ui.devices.DeviceControlDestination
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySolarRoiUi
import com.indigo.mobileobservatory.ui.model.ObservatoryVirtualObservationUi
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraUi
import com.indigo.mobileobservatory.ui.model.ObservatoryCapabilities
import com.indigo.mobileobservatory.ui.model.ObservatoryCaptureActions
import com.indigo.mobileobservatory.ui.model.ObservatoryControlActions
import com.indigo.mobileobservatory.ui.model.ObservatoryControlUi
import com.indigo.mobileobservatory.ui.model.ObservatoryCoverUi
import com.indigo.mobileobservatory.ui.model.ObservatoryDewHeaterUi
import com.indigo.mobileobservatory.ui.model.ObservatoryDeviceCandidate
import com.indigo.mobileobservatory.ui.model.ObservatoryEquipmentActions
import com.indigo.mobileobservatory.ui.model.ObservatoryEquipmentDevice
import com.indigo.mobileobservatory.ui.model.ObservatoryEquipmentUi
import com.indigo.mobileobservatory.ui.model.ObservatoryFeedbackUi
import com.indigo.mobileobservatory.ui.model.ObservatoryFilterWheelUi
import com.indigo.mobileobservatory.ui.model.ObservatoryFocuserUi
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideActions
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaUi
import com.indigo.mobileobservatory.ui.model.ObservatoryNavigationActions
import com.indigo.mobileobservatory.ui.model.ObservatoryPlateSolveUi
import com.indigo.mobileobservatory.ui.model.ObservatoryPolarSolveUi
import com.indigo.mobileobservatory.accessories.focuser.AutofocusSettings
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusFitUi
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusMeasurementUi
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusProgressUi
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusSampleUi
import com.indigo.mobileobservatory.ui.model.ObservatoryPowerBoxUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRecordingUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatoryRoiUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRotatorUi
import com.indigo.mobileobservatory.ui.model.ObservatorySequenceUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatorySolarScanUi
import com.indigo.mobileobservatory.ui.model.ObservatoryStackUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetSelectionUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTaskActions
import com.indigo.mobileobservatory.ui.model.defaultObservatoryTargets
import com.indigo.mobileobservatory.ui.viewmodel.CameraDeviceChoice
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanViewModel
import kotlinx.coroutines.launch

internal data class AndroidObservatorySession(
    val state: ObservatorySessionUi,
    val actions: ObservatoryActions
)

@Composable
internal fun rememberAndroidObservatorySession(
    viewModel: CameraViewModel,
    solarViewModel: SolarScanViewModel,
    navigation: ObservatoryNavigationActions,
    selectedTarget: ObservatoryTargetUi? = null
): AndroidObservatorySession {
    val connectionState by viewModel.connectionState.collectAsStateWithPageLifecycle()
    val guideConnectionState by viewModel.guideConnectionState.collectAsStateWithPageLifecycle()
    val mountBinding = rememberAndroidMount(viewModel)
    val previewBitmap by viewModel.previewBitmap.collectAsStateWithPageLifecycle()
    val guidePreviewBitmap by viewModel.guidePreviewBitmap.collectAsStateWithPageLifecycle()
    val exposureUs by viewModel.exposureUs.collectAsStateWithPageLifecycle()
    val exposureMin by viewModel.exposureUiMinUs.collectAsStateWithPageLifecycle()
    val exposureMax by viewModel.exposureUiMaxUs.collectAsStateWithPageLifecycle()
    val gain by viewModel.gain.collectAsStateWithPageLifecycle()
    val gainCapability by viewModel.gainCapability.collectAsStateWithPageLifecycle()
    val gainBusy by viewModel.gainWriteInProgress.collectAsStateWithPageLifecycle()
    val offset by viewModel.offset.collectAsStateWithPageLifecycle()
    val offsetLabel by viewModel.offsetLabel.collectAsStateWithPageLifecycle()
    val offsetRange by viewModel.offsetRange.collectAsStateWithPageLifecycle()
    val offsetStep by viewModel.offsetStep.collectAsStateWithPageLifecycle()
    val binning by viewModel.binning.collectAsStateWithPageLifecycle()
    val pixelFormat by viewModel.pixelFormat.collectAsStateWithPageLifecycle()
    val supportedPixelFormats by viewModel.supportedPixelFormats.collectAsStateWithPageLifecycle()
    val readoutMode by viewModel.readoutMode.collectAsStateWithPageLifecycle()
    val supportedReadoutModes by viewModel.supportedReadoutModes.collectAsStateWithPageLifecycle()
    val usbBandwidth by viewModel.usbBandwidth.collectAsStateWithPageLifecycle()
    val usbBandwidthRange by viewModel.usbBandwidthRange.collectAsStateWithPageLifecycle()
    val imagingWidth by viewModel.imagingWidth.collectAsStateWithPageLifecycle()
    val imagingHeight by viewModel.imagingHeight.collectAsStateWithPageLifecycle()
    val roi by viewModel.roi.collectAsStateWithPageLifecycle()
    val supportsRoi by viewModel.supportsHostRoi.collectAsStateWithPageLifecycle()
    val roiApplying by viewModel.roiApplying.collectAsStateWithPageLifecycle()
    val previewPaused by viewModel.previewPaused.collectAsStateWithPageLifecycle()
    val fps by viewModel.fps.collectAsStateWithPageLifecycle()
    val autoStretch by viewModel.autoStretch.collectAsStateWithPageLifecycle()
    val flipH by viewModel.flipH.collectAsStateWithPageLifecycle()
    val flipV by viewModel.flipV.collectAsStateWithPageLifecycle()
    val rotation by viewModel.rotation.collectAsStateWithPageLifecycle()
    val lp750 by viewModel.lp750PreviewEnabled.collectAsStateWithPageLifecycle()
    val longExposure by viewModel.longExposureEnabled.collectAsStateWithPageLifecycle()
    val longExposureProgress by viewModel.longExposureProgress.collectAsStateWithPageLifecycle()
    val exposureCountdown by viewModel.exposureCountdown.collectAsStateWithPageLifecycle()
    val exposureProgress by viewModel.exposureProgressFraction.collectAsStateWithPageLifecycle()
    val autoExposureMode by viewModel.autoExposureMode.collectAsStateWithPageLifecycle()
    val awbMode by viewModel.awbMode.collectAsStateWithPageLifecycle()
    val cameraCfa by viewModel.cameraCfa.collectAsStateWithPageLifecycle()
    val coolingInfo by viewModel.coolingInfo.collectAsStateWithPageLifecycle()
    val coolerOn by viewModel.coolerOn.collectAsStateWithPageLifecycle()
    val targetTempTenths by viewModel.targetTempTenths.collectAsStateWithPageLifecycle()
    val sensorTempTenths by viewModel.sensorTempTenths.collectAsStateWithPageLifecycle()
    val coolingPower by viewModel.coolingPowerPct.collectAsStateWithPageLifecycle()
    val rampStatus by viewModel.rampStatus.collectAsStateWithPageLifecycle()
    val captureSelection by viewModel.captureSelection.collectAsStateWithPageLifecycle()
    val captureFormat by viewModel.captureFormat.collectAsStateWithPageLifecycle()
    val recordFormat by viewModel.recordFormat.collectAsStateWithPageLifecycle()
    val recordLimit by viewModel.recordLimit.collectAsStateWithPageLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithPageLifecycle()
    val recordingFrameCount by viewModel.recordingFrameCount.collectAsStateWithPageLifecycle()
    val recordingDurationMs by viewModel.recordingDurationMs.collectAsStateWithPageLifecycle()
    val recordingBytes by viewModel.recordingBytes.collectAsStateWithPageLifecycle()
    val recordingFinalizing by viewModel.recordingFinalizing.collectAsStateWithPageLifecycle()
    val liveStack by viewModel.liveStackState.collectAsStateWithPageLifecycle()
    val stackTarget by viewModel.stackLiveTarget.collectAsStateWithPageLifecycle()


    val guideRunning by viewModel.guideRunning.collectAsStateWithPageLifecycle()
    val guideCalibrating by viewModel.guideCalibrating.collectAsStateWithPageLifecycle()
    val guideStatus by viewModel.guideStatus.collectAsStateWithPageLifecycle()
    val guideExposure by viewModel.guideExposureUs.collectAsStateWithPageLifecycle()
    val guideGain by viewModel.guideGain.collectAsStateWithPageLifecycle()
    val guideGainCapability by viewModel.guideGainCapability.collectAsStateWithPageLifecycle()
    val guideGainBusy by viewModel.guideGainWriteInProgress.collectAsStateWithPageLifecycle()
    val guidePixelFormat by viewModel.guidePixelFormat.collectAsStateWithPageLifecycle()
    val guidePixelFormats by viewModel.guideSupportedPixelFormats.collectAsStateWithPageLifecycle()
    val guideReadoutMode by viewModel.guideReadoutMode.collectAsStateWithPageLifecycle()
    val guideReadoutModes by viewModel.guideReadoutModes.collectAsStateWithPageLifecycle()
    val guideMultiStar by viewModel.guideMultiStarEnabled.collectAsStateWithPageLifecycle()
    val guideReferenceStars by viewModel.guideReferenceStars.collectAsStateWithPageLifecycle()
    val guideStars by viewModel.guideStars.collectAsStateWithPageLifecycle()
    val guideReferenceStar by viewModel.guideReferenceStar.collectAsStateWithPageLifecycle()
    val guideRaRms by viewModel.guideRaRmsPx.collectAsStateWithPageLifecycle()
    val guideDecRms by viewModel.guideDecRmsPx.collectAsStateWithPageLifecycle()
    val guideTotalRms by viewModel.guideTotalRmsPx.collectAsStateWithPageLifecycle()
    val guideAlgorithm by viewModel.guideAlgorithm.collectAsStateWithPageLifecycle()
    val guideDecAlgorithm by viewModel.guideDecAlgorithm.collectAsStateWithPageLifecycle()
    val guideCalibrationSteps by viewModel.guideCalibrationSteps.collectAsStateWithPageLifecycle()
    val guideCalibrationDistance by viewModel.guideCalibrationDistance.collectAsStateWithPageLifecycle()
    val guideCalibrationPulse by viewModel.guideCalibrationPulseMs.collectAsStateWithPageLifecycle()
    val guideRaAgg by viewModel.guideRaAggressiveness.collectAsStateWithPageLifecycle()
    val guideDecAgg by viewModel.guideDecAggressiveness.collectAsStateWithPageLifecycle()
    val guideMinMove by viewModel.guideMinMovePx.collectAsStateWithPageLifecycle()
    val guideDecMinMove by viewModel.guideDecMinMovePx.collectAsStateWithPageLifecycle()
    val guideReverseRa by viewModel.guideReverseRa.collectAsStateWithPageLifecycle()
    val guideReverseDec by viewModel.guideReverseDec.collectAsStateWithPageLifecycle()
    val guideExposing by viewModel.guideExposing.collectAsStateWithPageLifecycle()
    val guideCalibrationState by viewModel.guideCalibrationState.collectAsStateWithPageLifecycle()

    val sequenceMode by viewModel.sequenceRuntime.mode.collectAsStateWithPageLifecycle()
    val sequenceRun by viewModel.sequenceRunState.collectAsStateWithPageLifecycle()
    val sequenceDraft by viewModel.sequenceRuntime.draft.collectAsStateWithPageLifecycle()
    val autofocusProgress by viewModel.autofocusProgress.collectAsStateWithPageLifecycle()
    val sequenceDocument by viewModel.sequenceRuntime.document.collectAsStateWithPageLifecycle()
    val sequenceGeneration by viewModel.sequenceRuntime.generation.collectAsStateWithPageLifecycle()
    val sequenceRequiresSkip by viewModel.sequenceRequiresSkip.collectAsStateWithPageLifecycle()
    val sequenceLocked by viewModel.sequenceRuntime.locked.collectAsStateWithPageLifecycle()

    val solarState by solarViewModel.state.collectAsStateWithPageLifecycle()

    val filterWheelConnected by viewModel.filterWheelConnected.collectAsStateWithPageLifecycle()
    val filterWheelInfo by viewModel.filterWheelInfo.collectAsStateWithPageLifecycle()
    val filterWheelPosition by viewModel.filterWheelPosition.collectAsStateWithPageLifecycle()
    val filterWheelNames by viewModel.filterWheelSlotNames.collectAsStateWithPageLifecycle()
    val filterWheelMoving by viewModel.filterWheelMoving.collectAsStateWithPageLifecycle()
    val filterWheelBidirectional by viewModel.filterWheelBidirectional.collectAsStateWithPageLifecycle()
    val focuserConnected by viewModel.eafConnected.collectAsStateWithPageLifecycle()
    val focuserInfo by viewModel.eafInfo.collectAsStateWithPageLifecycle()
    val focuserPosition by viewModel.eafPosition.collectAsStateWithPageLifecycle()
    val focuserMoving by viewModel.eafMoving.collectAsStateWithPageLifecycle()
    val focuserTemperature by viewModel.eafTemperature.collectAsStateWithPageLifecycle()
    val coverConnected by viewModel.coverConnected.collectAsStateWithPageLifecycle()
    val coverState by viewModel.coverState.collectAsStateWithPageLifecycle()
    val calibratorState by viewModel.calibratorState.collectAsStateWithPageLifecycle()
    val calibratorBrightness by viewModel.calibratorBrightness.collectAsStateWithPageLifecycle()
    val calibratorMaxBrightness by viewModel.calibratorMaxBrightness.collectAsStateWithPageLifecycle()
    val coverDeviceInfo by viewModel.coverDeviceInfo.collectAsStateWithPageLifecycle()
    val rotatorConnected by viewModel.rotatorConnected.collectAsStateWithPageLifecycle()
    val rotatorAngle by viewModel.rotatorAngle.collectAsStateWithPageLifecycle()
    val rotatorMoving by viewModel.rotatorMoving.collectAsStateWithPageLifecycle()
    val rotatorReversed by viewModel.rotatorReversed.collectAsStateWithPageLifecycle()
    val rotatorHold by viewModel.rotatorHold.collectAsStateWithPageLifecycle()
    val rotatorSupportsHold by viewModel.rotatorSupportsHold.collectAsStateWithPageLifecycle()
    val rotatorDeviceInfo by viewModel.rotatorDeviceInfo.collectAsStateWithPageLifecycle()
    val powerBoxConnected by viewModel.powerBoxConnected.collectAsStateWithPageLifecycle()
    val powerBoxCapabilities by viewModel.powerBoxCapabilities.collectAsStateWithPageLifecycle()
    val powerBoxTelemetry by viewModel.powerBoxTelemetry.collectAsStateWithPageLifecycle()
    val accessoryScanError by viewModel.accessoryScanError.collectAsStateWithPageLifecycle()
    val availableAccessoryDevices by viewModel.availableAccessoryDevices.collectAsStateWithPageLifecycle()
    val availableMainCameras by viewModel.availableMainCameras.collectAsStateWithPageLifecycle()
    val availableGuideCameras by viewModel.availableGuideCameras.collectAsStateWithPageLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithPageLifecycle()
    val remoteClientState by viewModel.remoteClient.state.collectAsStateWithPageLifecycle()

    val connection = connectionState
    val cameraInfo = (connection as? ConnectionState.Connected)?.info
    val cameraConnected = connection is ConnectionState.Connected
    val cameraConnecting = connection is ConnectionState.Connecting ||
        connection is ConnectionState.Enumerating
    val guideConnected = guideConnectionState is ConnectionState.Connected
    val guideConnecting = guideConnectionState is ConnectionState.Connecting ||
        guideConnectionState is ConnectionState.Enumerating
    val remoteActive = remoteClientState.isRemoteActive && remoteClientState.isController

    val camera = ObservatoryCameraUi(
        connected = cameraConnected,
        connecting = cameraConnecting,
        error = (connection as? ConnectionState.Error)?.message,
        state = when (connection) {
            is ConnectionState.Connected -> "Connected"
            is ConnectionState.Connecting -> "Connecting"
            is ConnectionState.Enumerating -> "Searching"
            is ConnectionState.Error -> "Error"
            else -> "Disconnected"
        },
        name = cameraInfo?.name,
        serialNumber = cameraInfo?.serialNumber,
        sensorName = cameraInfo?.sensorName,
        sensorWidth = cameraInfo?.sensorWidth ?: 0,
        sensorHeight = cameraInfo?.sensorHeight ?: 0,
        detectedBitDepth = viewModel.detectedBitDepth.collectAsStateWithPageLifecycle().value,
        bayer = (viewModel.liveStackPixelFormat.collectAsStateWithPageLifecycle().value ?: pixelFormat).isBayer,
        canSetTarget = coolingInfo?.canSetTarget == true,
        binningUsesHardware = viewModel.binningUsesHardware.collectAsStateWithPageLifecycle().value,
        binningUsesSdk = viewModel.binningUsesSdk.collectAsStateWithPageLifecycle().value,
        binningUsesSoftware = viewModel.binningUsesSoftware.collectAsStateWithPageLifecycle().value,
        exposureUs = exposureUs,
        exposureMinUs = exposureMin,
        exposureMaxUs = exposureMax,
        gain = gain,
        gainCapability = gainCapability,
        gainBusy = gainBusy,
        offset = offset,
        offsetLabel = offsetLabel,
        offsetMin = offsetRange?.min,
        offsetMax = offsetRange?.max,
        offsetStep = offsetStep,
        binning = binning,
        pixelFormat = pixelFormat.name,
        supportedPixelFormats = supportedPixelFormats.map { it.name },
        readoutMode = readoutMode.name,
        supportedReadoutModes = supportedReadoutModes.map { it.name },
        usbBandwidth = usbBandwidth,
        usbBandwidthRange = usbBandwidthRange,
        imagingWidth = imagingWidth,
        imagingHeight = imagingHeight,
        roi = ObservatoryRoiUi(
            x = roi.x,
            y = roi.y,
            width = roi.width,
            height = roi.height,
            minWidth = viewModel.cameraManager.activeCamera?.roiMinWidth ?: 8,
            minHeight = viewModel.cameraManager.activeCamera?.roiMinHeight ?: 8,
            widthStep = viewModel.cameraManager.activeCamera?.roiWidthStep ?: 8,
            heightStep = viewModel.cameraManager.activeCamera?.roiHeightStep ?: 8,
            offsetXStep = viewModel.cameraManager.activeCamera?.roiOffsetXStep ?: 1,
            offsetYStep = viewModel.cameraManager.activeCamera?.roiOffsetYStep ?: 1
        ),
        supportsRoi = supportsRoi,
        roiApplying = roiApplying,
        previewPaused = previewPaused,
        fps = fps,
        autoStretch = autoStretch,
        flipHorizontal = flipH,
        flipVertical = flipV,
        rotationDegrees = rotation,
        lp750Enabled = lp750,
        longExposureEnabled = longExposure,
        longExposureProgress = longExposureProgress,
        exposureCountdown = exposureCountdown,
        exposureProgress = exposureProgress,
        autoExposureMode = autoExposureMode.name,
        awbMode = awbMode.name,
        cfa = cameraCfa.name,
        coolingSupported = coolingInfo?.hasTec == true,
        coolerOn = coolerOn,
        targetTempTenths = targetTempTenths,
        targetTempMinTenths = coolingInfo?.targetMinTenths,
        targetTempMaxTenths = coolingInfo?.targetMaxTenths,
        sensorTempC = if (coolingInfo != null || coolerOn) sensorTempTenths / 10.0 else null,
        coolingPowerPct = coolingPower.toDouble(),
        rampStatus = rampStatus,
        captureSelection = captureSelection,
        captureFormat = captureFormat.name,
        recordFormat = recordFormat.name,
        recording = ObservatoryRecordingUi(
            active = isRecording,
            finalizing = recordingFinalizing,
            format = recordFormat.name,
            limit = recordLimit,
            frameCount = recordingFrameCount,
            durationMs = recordingDurationMs,
            bytes = recordingBytes
        )
    )

    val mount = mountBinding.state

    val guide = ObservatoryGuideUi(
        connected = guideConnected,
        connecting = guideConnecting,
        error = (guideConnectionState as? ConnectionState.Error)?.message,
        running = guideRunning,
        calibrating = guideCalibrating,
        locked = guideReferenceStar != null,
        exposing = guideExposing,
        status = guideStatus,
        exposureUs = guideExposure,
        gain = guideGain,
        gainCapability = guideGainCapability,
        gainBusy = guideGainBusy,
        pixelFormat = guidePixelFormat.name,
        supportedPixelFormats = guidePixelFormats.map { it.name },
        readoutMode = guideReadoutMode.name,
        supportedReadoutModes = guideReadoutModes.map { it.name },
        multiStarEnabled = guideMultiStar,
        hasPrimaryStar = guideReferenceStar != null,
        starCount = guideReferenceStars.size.takeIf { it > 0 } ?: guideStars.size,
        raRmsPx = guideRaRms.toDouble(),
        decRmsPx = guideDecRms.toDouble(),
        totalRmsPx = guideTotalRms.toDouble(),
        algorithm = guideAlgorithm.name,
        decAlgorithm = guideDecAlgorithm.name,
        calibrationState = guideCalibrationState.name,
        calibrationSteps = guideCalibrationSteps,
        calibrationDistancePx = guideCalibrationDistance.toDouble(),
        calibrationPulseMs = guideCalibrationPulse,
        raAggressiveness = guideRaAgg.toDouble(),
        decAggressiveness = guideDecAgg.toDouble(),
        minMovePx = guideMinMove.toDouble(),
        decMinMovePx = guideDecMinMove.toDouble(),
        reverseRa = guideReverseRa,
        reverseDec = guideReverseDec
    )

    val draftRow = sequenceDraft.rows.firstOrNull()
    val remoteSequence = remoteClientState.sequence
    val effectiveSequenceMode = if (remoteClientState.isRemoteActive) {
        remoteSequence.mode?.lowercase() ?: sequenceMode.name.lowercase()
    } else {
        sequenceMode.name.lowercase()
    }
    val effectiveSequenceTitle = if (remoteClientState.isRemoteActive) {
        remoteSequence.title.orEmpty()
    } else {
        sequenceDraft.title
    }
    val sequencePlanTitle = when {
        remoteClientState.isRemoteActive ->
            remoteSequence.planTitle ?: remoteSequence.title.orEmpty()
        sequenceMode == SequenceEditorMode.Advanced ->
            sequenceDocument?.textField("Name").orEmpty().take(80)
        else -> sequenceDraft.title
    }
    val sequence = ObservatorySequenceUi(
        phase = sequenceRun.phase.name.lowercase(),
        message = sequenceRun.message,
        framesDone = sequenceRun.framesDone,
        plannedFrames = viewModel.sequenceRuntime.plannedFrameCount(),
        locked = sequenceLocked,
        requiresSkip = sequenceRequiresSkip,
        planTitle = sequencePlanTitle,
        title = effectiveSequenceTitle,
        raHours = sequenceDraft.raHours,
        decDegrees = sequenceDraft.decDegrees,
        positionAngleDeg = sequenceDraft.positionAngleDeg,
        exposureSeconds = draftRow?.exposureSeconds ?: 0.0,
        gain = draftRow?.gain ?: 0,
        count = draftRow?.count ?: 0,
        rowCount = sequenceDraft.rows.size,
        targetCount = sequenceDraft.targets.size,
        mode = effectiveSequenceMode,
        revision = sequenceGeneration,
        draft = sequenceDraft,
        slewBefore = sequenceDraft.slewBefore,
        centerBefore = sequenceDraft.centerBefore,
        guideBefore = sequenceDraft.guideBefore,
        autofocusBefore = sequenceDraft.autofocusBefore,
        templates = viewModel.sequenceRuntime.templateNames(),
        setTemplates = viewModel.sequenceRuntime.setTemplateNames(),
        savedTargets = viewModel.sequenceRuntime.savedTargetNames(),
        autofocusProgress = ObservatoryAutofocusProgressUi(
            phase = autofocusProgress.phase.name,
            samples = autofocusProgress.samples.map {
                ObservatoryAutofocusSampleUi(
                    position = it.position,
                    hfr = it.measurement.hfr,
                    uncertainty = it.measurement.uncertainty,
                    stars = it.measurement.stars
                )
            },
            baseline = autofocusProgress.baseline?.let {
                ObservatoryAutofocusMeasurementUi(hfr = it.hfr, uncertainty = it.uncertainty, stars = it.stars)
            },
            fit = autofocusProgress.fit?.let {
                ObservatoryAutofocusFitUi(
                    center = it.center,
                    scale = it.scale,
                    a = it.a,
                    b = it.b,
                    c = it.c,
                    model = it.model.name.lowercase(),
                    rSquared = it.rSquared,
                    rejectedPositions = it.rejectedPositions
                )
            },
            target = autofocusProgress.target,
            validation = autofocusProgress.validation?.let {
                ObservatoryAutofocusMeasurementUi(hfr = it.hfr, uncertainty = it.uncertainty, stars = it.stars)
            },
            sampledPositions = autofocusProgress.sampledPositions,
            plannedPositions = autofocusProgress.plannedPositions,
            positionRestored = autofocusProgress.positionRestored,
            issue = autofocusProgress.issue?.name,
            detail = autofocusProgress.detail
        )
    )

    val stack = ObservatoryStackUi(
        phase = liveStack.phase.name.lowercase(),
        target = stackTarget.name,
        received = liveStack.received.toInt(),
        accepted = liveStack.accepted.toInt(),
        rejected = liveStack.rejected.toInt(),
        dropped = liveStack.dropped.toInt(),
        exposureSeconds = liveStack.exposureSeconds,
        stars = liveStack.stars,
        rmsPixels = liveStack.rmsPixels,
        rotationDegrees = liveStack.rotationDegrees,
        generation = liveStack.generation,
        targetLocked = viewModel.stacking.calibration.state.value.busy || viewModel.stacking.task.value.busy,
        hasResult = viewModel.stacking.hasResult(com.indigo.mobileobservatory.stacking.StackMode.LIVE),
        reason = liveStack.reason.takeIf(String::isNotBlank)
    )

    val filterCandidates = candidates(availableAccessoryDevices, DeviceControlDestination.FILTER)
    val focuserCandidates = candidates(availableAccessoryDevices, DeviceControlDestination.FOCUSER)
    val coverCandidates = candidates(availableAccessoryDevices, DeviceControlDestination.COVER)
    val rotatorCandidates = candidates(availableAccessoryDevices, DeviceControlDestination.ROTATOR)
    val powerCandidates = candidates(availableAccessoryDevices, DeviceControlDestination.POWER)
    val mainCandidates = availableMainCameras.map { it.toCandidate("CAMERA") }
    val guideCandidates = availableGuideCameras.map { it.toCandidate("GUIDE") }
    val equipment = ObservatoryEquipmentUi(
        scanning = false,
        scanError = accessoryScanError,
        devices = listOf(
            ObservatoryEquipmentDevice(
                key = "main_camera",
                label = "",
                connected = cameraConnected,
                detail = cameraInfo?.name,
                candidates = mainCandidates
            ),
            ObservatoryEquipmentDevice(
                key = "guide_camera",
                label = "",
                connected = guideConnected,
                detail = guideStatus,
                candidates = guideCandidates
            ),
            ObservatoryEquipmentDevice(
                key = "mount",
                label = "",
                connected = mount.connected,
                detail = mount.motionLabel
            ),
            ObservatoryEquipmentDevice(
                key = "filter_wheel",
                label = "",
                connected = filterWheelConnected,
                detail = filterWheelInfo?.name,
                candidates = filterCandidates
            ),
            ObservatoryEquipmentDevice(
                key = "focuser",
                label = "",
                connected = focuserConnected,
                detail = focuserInfo?.name,
                candidates = focuserCandidates
            ),
            ObservatoryEquipmentDevice(
                key = "cover",
                label = "",
                connected = coverConnected,
                detail = coverDeviceInfo,
                candidates = coverCandidates
            ),
            ObservatoryEquipmentDevice(
                key = "rotator",
                label = "",
                connected = rotatorConnected,
                detail = rotatorDeviceInfo,
                candidates = rotatorCandidates
            ),
            ObservatoryEquipmentDevice(
                key = "power_box",
                label = "",
                connected = powerBoxConnected,
                detail = powerBoxCapabilities?.identity,
                candidates = powerCandidates
            )
        ),
        focuser = ObservatoryFocuserUi(
            connected = focuserConnected,
            position = focuserPosition,
            moving = focuserMoving,
            temperatureC = focuserTemperature?.toDouble(),
            minPosition = focuserInfo?.minPosition ?: 0,
            maxPosition = focuserInfo?.maxPosition ?: 100_000
        ),
        filterWheel = ObservatoryFilterWheelUi(
            connected = filterWheelConnected,
            name = filterWheelInfo?.name,
            slotCount = filterWheelInfo?.slotCount ?: filterWheelNames.size,
            position = filterWheelPosition.coerceAtLeast(0),
            slotNames = filterWheelNames,
            moving = filterWheelMoving,
            bidirectional = filterWheelBidirectional
        ),
        cover = ObservatoryCoverUi(
            connected = coverConnected,
            deviceInfo = coverDeviceInfo,
            coverState = coverState.name,
            calibratorState = calibratorState.name,
            brightness = calibratorBrightness,
            maxBrightness = calibratorMaxBrightness
        ),
        rotator = ObservatoryRotatorUi(
            connected = rotatorConnected,
            deviceInfo = rotatorDeviceInfo,
            angleDegrees = rotatorAngle,
            moving = rotatorMoving,
            reversed = rotatorReversed,
            hold = rotatorHold,
            supportsHold = rotatorSupportsHold
        ),
        powerBox = ObservatoryPowerBoxUi(
            connected = powerBoxConnected,
            identity = powerBoxCapabilities?.identity,
            ambientTemperatureC = powerBoxTelemetry?.ambientTemperatureC,
            deviceTemperatureC = powerBoxTelemetry?.deviceTemperatureC,
            humidityPercent = powerBoxTelemetry?.humidityPercent,
            inputVoltageV = powerBoxTelemetry?.inputVoltageV,
            outputPowerW = powerBoxTelemetry?.outputPowerW,
            dcOutputs = powerBoxTelemetry?.dcOutputs.orEmpty(),
            usbOutputs = powerBoxTelemetry?.usbOutputs.orEmpty(),
            usbMasterEnabled = powerBoxTelemetry?.usbMasterEnabled,
            usbMasterSupported = powerBoxCapabilities?.usbMasterOutput != null,
            dewHeaters = powerBoxCapabilities?.dewHeaters.orEmpty().map { capability ->
                val state = powerBoxTelemetry?.dewHeaters?.getOrNull(capability.index)
                ObservatoryDewHeaterUi(
                    index = capability.index,
                    enabled = state?.enabled == true,
                    mode = state?.mode?.name,
                    outputValue = state?.outputValue ?: 0.0,
                    supportedModes = capability.supportedModes.map { it.name },
                    supportsEnabledSwitch = capability.supportsEnabledSwitch,
                    manualOutputMaximum = capability.manualOutputMaximum
                )
            }
        )
    )

    val solar = ObservatorySolarScanUi(
        hardwareActive = solarState.hardwareActive,
        manualTrialPreparing = solarState.manualTrialPreparing,
        manualTrialRecording = solarState.manualTrialRecording,
        trialMoving = solarState.trialMoving,
        mountTesting = solarState.mountTesting,
        busy = solarState.busy,
        phase = solarState.phase.name,
        progress = solarState.progress.toDouble(),
        currentLeg = solarState.currentLeg,
        totalLegs = solarState.totalLegs,
        completedLegs = solarState.completedLegs,
        currentDirection = solarState.currentDirection?.name,
        slitMode = solarState.slitMode.name,
        message = solarState.message,
        weakFrames = 0,
        hasRuns = solarState.runs.isNotEmpty()
    )

    val catalog = defaultObservatoryTargets()
    val activeTarget = selectedTarget ?: captureSelection.targetName?.takeIf(String::isNotBlank)?.let { name ->
        catalog.firstOrNull { it.name == name || it.id == name } ?: ObservatoryTargetUi(name, name)
    }
    val status = statusMessage.takeIf(String::isNotBlank)
    val state = ObservatorySessionUi(
        phase = ObservatorySessionPhase.CONNECTED,
        message = status,
        role = ObservatoryRole.HOST,
        control = ObservatoryControlUi(role = ObservatoryRole.HOST, isController = true),
        capabilities = ObservatoryCapabilities(
            filesDownload = false,
            imageEdit = true,
            postStack = true
        ),
        feedback = if (remoteActive) null else status?.let {
            ObservatoryFeedbackUi(ok = true, message = it)
        },
        camera = camera,
        mount = mount,
        guide = guide,
        sequence = sequence,
        stack = stack,
        plateSolve = ObservatoryPlateSolveUi(),
        polarSolve = ObservatoryPolarSolveUi(),
        solarScan = solar,
        equipment = equipment,
        media = ObservatoryMediaUi(),
        targets = ObservatoryTargetSelectionUi(selected = activeTarget, catalog = catalog),
        preview = previewBitmap?.asImageBitmap(),
        guidePreview = guidePreviewBitmap?.asImageBitmap()
    )

    val controlActions = remember(viewModel, navigation) {
        object : ObservatoryControlActions {
            override fun stopAll() = viewModel.stopMountMotion()
        }
    }
    val captureActions = rememberAndroidCaptureActions(viewModel, navigation)
    val mountActions = mountBinding.actions
    val guideActions = rememberGuideActions(viewModel)
    val solarHold = remember { arrayOfNulls<String>(1) }
    val taskActions = remember(viewModel, navigation) {
        object : ObservatoryTaskActions {
            override fun startSequence(expectedRevision: Int?) = viewModel.sequenceRuntime.start(confirmRestart = false)
            override fun pauseSequence() = viewModel.sequenceRuntime.pause()
            override fun resumeSequence() = viewModel.sequenceRuntime.resume()
            override fun stopSequence() = viewModel.sequenceRuntime.stop()
            override fun skipSequence() = viewModel.sequenceRuntime.skip()
            override fun skipSequenceToEnd() = viewModel.sequenceRuntime.skipToEnd()
            override fun configureSequence(draft: com.indigo.mobileobservatory.sequence.SimpleSequenceDraft, expectedRevision: Int?) {
                val runtime = viewModel.sequenceRuntime
                if (!runtime.running() && !runtime.locked.value &&
                    runtime.mode.value == com.indigo.mobileobservatory.sequence.SequenceEditorMode.Simple
                ) runtime.updateDraft(draft)
            }
            override fun loadSequenceTemplate(kind: String, name: String, applyRevision: Int?) {
                if (SequenceTemplateKind.fromWire(kind) == SequenceTemplateKind.SEQUENCE) {
                    viewModel.sequenceRuntime.load(name)
                }
            }
            override fun openSequenceEditor() = navigation.openSequence()
            override fun startLiveStack() = viewModel.startLiveStack()
            override fun pauseLiveStack() = viewModel.pauseLiveStack()
            override fun resetLiveStack() {
                viewModel.resetLiveStack()
            }
            override fun setLiveStackTarget(target: String, resetConfirmed: Boolean) {
                runCatching { StackTarget.valueOf(target.uppercase()) }.getOrNull()
                    ?.let { viewModel.setLiveStackTarget(it, resetConfirmed) }
            }
            override fun openLiveStack() = navigation.openLiveStack()
            override fun openPostStack() = navigation.openPostStack()
            override fun captureAndSolveCurrentFrame(
                focalLengthMm: Double?,
                pixelSizeUm: Double?,
                fovHeightDeg: Double?,
                fovWidthDeg: Double?,
                blindFallback: Boolean,
                searchRadiusDeg: Double?,
                useMountHint: Boolean
            ) {
                navigation.openPlateSolveCurrentFrame()
            }
            override fun solveHostFile(
                fileId: String,
                focalLengthMm: Double?,
                pixelSizeUm: Double?,
                fovHeightDeg: Double?,
                fovWidthDeg: Double?,
                blindFallback: Boolean,
                searchRadiusDeg: Double?,
                useMountHint: Boolean
            ) {
                navigation.openPlateSolve()
            }
            override fun capturePolarSolve(
                focalLengthMm: Double, pixelSizeUm: Double, exposureUs: Double?, onAccepted: (Long) -> Unit
            ) {
                navigation.openPolarSolve()
            }
            override fun openPolarSolve() = navigation.openPolarSolve()
            override fun openPlateSolve() = navigation.openPlateSolve()
            override fun openGuide() = navigation.openGuide()
            override fun openSequence() = navigation.openSequence()
            override fun openSolarScan() = navigation.openSolarScan()
            override fun solarSetSlitMode(mode: String) {
                runCatching { com.indigo.mobileobservatory.solar.SolarSlitMode.valueOf(mode.uppercase()) }
                    .getOrNull()?.let { solarViewModel.setSlitMode(it) }
            }
            override fun solarStartTrial(direction: String) {
                runCatching { MountDirection.valueOf(direction.uppercase()) }.getOrNull()
                    ?.let { solarViewModel.startTrial(viewModel, it) }
            }
            override fun solarCenter() = solarViewModel.centerSun(viewModel)
            override fun solarCancel() = solarViewModel.cancel()
            override fun solarCancelHardware() = solarViewModel.cancelHardware()
            override fun solarPrepareManualTrial() = solarViewModel.prepareManualTrial()
            override fun solarLeaveManualPreparation() = solarViewModel.leaveManualTrialPreparation()
            override fun solarStartManualRecording() = solarViewModel.startManualTrialRecording(viewModel)
            override fun solarFinishManualTrial() = solarViewModel.finishManualTrial()
            override fun solarFinishTrial() = solarViewModel.finishTrial()
            override fun solarTestMountMotion(direction: String) {
                MountDirection.entries.firstOrNull { it.name == direction && it in listOf(MountDirection.WEST, MountDirection.EAST) }
                    ?.let { solarViewModel.testMountMotion(viewModel, it) }
            }
            override fun solarStartReciprocating(count: Int, deleteSerAfterReconstruction: Boolean) =
                solarViewModel.startReciprocating(viewModel, count, deleteSerAfterReconstruction)
            override fun solarStartManualMove(direction: String) {
                runCatching { MountDirection.valueOf(direction.uppercase()) }.getOrNull()
                    ?.let {
                        val manual = solarViewModel.state.value.let { state ->
                            state.manualTrialPreparing || state.manualTrialRecording
                        }
                        val token = "shared-solar-${System.nanoTime()}"
                        solarHold[0] = token
                        solarViewModel.holdTrialMove(viewModel, it, token, manual)
                    }
            }
            override fun solarStopManualMove() {
                solarHold[0]?.let { token ->
                    viewModel.releaseSolarManualMove(token)
                    viewModel.stopMountManualMove()
                }
                solarHold[0] = null
            }
            override fun addToSequence(target: ObservatoryTargetUi) {
                viewModel.addSequenceSkyTarget(target.name, target.raHours, target.decDegrees)
            }
        }
    }
    val equipmentActions = remember(viewModel, availableAccessoryDevices, mountActions) {
        object : ObservatoryEquipmentActions {
            override fun scanEquipment() {
                viewModel.scanAccessories()
                viewModel.scanMainCameras()
                viewModel.scanGuideCameras()
            }
            override fun startSimulatedCamera() = viewModel.startSimulatedCamera()
            override fun stopSimulatedCamera() = viewModel.stopSimulatedCamera()
            override fun connectDevice(
                deviceKey: String,
                candidate: ObservatoryDeviceCandidate?
            ) {
                when (deviceKey) {
                    "main_camera" -> candidate?.serialNumber?.let(viewModel::connectCameraBySn)
                    "guide_camera" -> candidate?.serialNumber?.let(viewModel::connectGuideCameraBySn)
                    "mount" -> mountActions.connectMount()
                    "filter_wheel", "focuser", "cover", "rotator", "power_box" -> {
                        val destination = when (deviceKey) {
                            "filter_wheel" -> DeviceControlDestination.FILTER
                            "focuser" -> DeviceControlDestination.FOCUSER
                            "cover" -> DeviceControlDestination.COVER
                            "rotator" -> DeviceControlDestination.ROTATOR
                            else -> DeviceControlDestination.POWER
                        }
                        val usbId = candidate?.usbDeviceId ?: return
                        viewModel.availableAccessoryDevices.value
                            .firstOrNull { device ->
                                device.usbDeviceId == usbId &&
                                    DeviceConnectionRules.accepts(destination, device.type, device.serialRoles)
                            }
                            ?.let { viewModel.connectAccessoryDevice(destination, it) }
                    }
                }
            }
            override fun disconnectDevice(deviceKey: String) {
                when (deviceKey) {
                    "main_camera" -> viewModel.disconnectCamera()
                    "guide_camera" -> viewModel.disconnectGuideCamera()
                    "mount" -> mountActions.disconnectMount()
                    "filter_wheel" -> viewModel.disconnectFilterWheel()
                    "focuser" -> viewModel.disconnectEaf()
                    "cover" -> viewModel.disconnectCover()
                    "rotator" -> viewModel.disconnectRotator()
                    "power_box" -> viewModel.disconnectPowerBox()
                }
            }
            override fun setFilterWheelPosition(index: Int) = viewModel.setFilterWheelPosition(index)
            override fun resetFilterWheel() = viewModel.setFilterWheelPosition(0)
            override fun setFilterWheelBidirectional(enabled: Boolean) =
                viewModel.setFilterWheelBidirectional(enabled)
            override fun setFilterWheelSlotName(index: Int, name: String) =
                viewModel.setFilterWheelSlotName(index, name)
            override fun setFilterWheelSlotCount(count: Int) = viewModel.setFilterWheelSlotCount(count)
            override fun configureFilterWheel(count: Int, bidirectional: Boolean, slotNames: List<String>) =
                viewModel.applyFilterWheelConfiguration(count, slotNames, bidirectional)
            override fun moveFocuserRelative(steps: Int) = viewModel.eafMoveRelative(steps)
            override fun moveFocuserAbsolute(position: Int) = viewModel.eafMoveTo(position)
            override fun stopFocuser() = viewModel.eafHalt()
            override fun startAutofocus(
                exposureSeconds: Double,
                stepSize: Int,
                offsetSteps: Int,
                framesPerPosition: Int
            ) = viewModel.startStandaloneAutofocus(
                AutofocusSettings(
                    exposureSeconds = exposureSeconds,
                    stepSize = stepSize,
                    offsetSteps = offsetSteps,
                    framesPerPosition = framesPerPosition
                )
            )
            override fun stopAutofocus() = viewModel.stopStandaloneAutofocus()
            override fun openCover() = viewModel.openCover()
            override fun closeCover() = viewModel.closeCover()
            override fun haltCover() = viewModel.haltCover()
            override fun setCalibratorBrightness(value: Int) = viewModel.setCalibratorBrightness(value)
            override fun turnOffCalibrator() = viewModel.setCalibratorBrightness(0)
            override fun moveRotatorTo(angleDegrees: Double) = viewModel.moveRotatorTo(angleDegrees)
            override fun moveRotatorRelative(deltaDegrees: Double) =
                viewModel.moveRotatorRelative(deltaDegrees)
            override fun haltRotator() = viewModel.haltRotator()
            override fun homeRotator() = viewModel.homeRotator()
            override fun zeroRotator() = viewModel.zeroRotator()
            override fun setRotatorReversed(enabled: Boolean) = viewModel.setRotatorReversed(enabled)
            override fun setRotatorHold(enabled: Boolean) = viewModel.setRotatorHold(enabled)
            override fun setPowerDcOutput(index: Int, enabled: Boolean) =
                viewModel.setPowerBoxDcOutput(index, enabled)
            override fun setPowerUsbOutput(index: Int, enabled: Boolean) =
                viewModel.setPowerBoxUsbOutput(index, enabled)
            override fun setPowerUsbMaster(enabled: Boolean) = viewModel.setPowerBoxUsbMaster(enabled)
            override fun setPowerDewEnabled(index: Int, enabled: Boolean) =
                viewModel.setPowerBoxDewEnabled(index, enabled)
            override fun setPowerDewMode(index: Int, mode: String) {
                runCatching { DewHeaterMode.valueOf(mode.uppercase()) }.getOrNull()
                    ?.let { viewModel.setPowerBoxDewMode(index, it) }
            }
            override fun setPowerDewPower(index: Int, value: Int) =
                viewModel.setPowerBoxDewPower(index, value)
        }
    }
    val mediaActions = remember(navigation) {
        object : ObservatoryMediaActions {
            override fun openItem(item: com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem) {
                navigation.openMediaItem(item)
            }
        }
    }
    val actions = remember(
        controlActions,
        captureActions,
        mountActions,
        guideActions,
        taskActions,
        equipmentActions,
        mediaActions,
        navigation
    ) {
        ObservatoryActions(
            control = controlActions,
            capture = captureActions,
            mount = mountActions,
            guide = guideActions,
            tasks = taskActions,
            equipment = equipmentActions,
            media = mediaActions,
            navigation = navigation
        )
    }
    return AndroidObservatorySession(state = state, actions = actions)
}

private fun candidates(
    devices: List<com.indigo.mobileobservatory.ui.viewmodel.AccessoryDeviceChoice>,
    destination: DeviceControlDestination
): List<ObservatoryDeviceCandidate> = devices
    .filter { DeviceConnectionRules.accepts(destination, it.type, it.serialRoles) }
    .map { device ->
        ObservatoryDeviceCandidate(
            key = "${destination.name}:${device.usbDeviceId}",
            label = device.name.ifBlank { device.type.name },
            usbDeviceId = device.usbDeviceId,
            destination = destination.name
        )
    }

private fun CameraDeviceChoice.toCandidate(destination: String) = ObservatoryDeviceCandidate(
    key = serialNumber.ifBlank { "camera-$index" },
    label = name.ifBlank { serialNumber },
    serialNumber = serialNumber.ifBlank { null },
    destination = destination
)


@Composable
internal fun rememberAndroidCaptureActions(
    viewModel: CameraViewModel,
    navigation: ObservatoryNavigationActions = com.indigo.mobileobservatory.ui.model.NoopNavigationActions
): ObservatoryCaptureActions {
    val scope = rememberCoroutineScope()
    return remember(viewModel, navigation, scope) {
        object : ObservatoryCaptureActions {
            override fun configurePlanetTracking(mode: String, fraction: Double, intervalMs: Int) {
                val parsed = runCatching { PlanetTrackingMode.valueOf(mode) }.getOrNull()
                    ?: return
                viewModel.configurePlanetTracking(parsed, fraction, intervalMs)
            }
            override fun armPlanetTracking() = viewModel.armPlanetTracking()
            override fun setExposure(us: Float) = viewModel.setExposure(us)
            override fun setGain(value: Float) = viewModel.setGain(value)
            override fun setOffset(value: Float) = viewModel.setOffset(value)
            override fun setBinning(value: Int) = viewModel.setBinning(value)
            override fun setPixelFormat(format: String) {
                runCatching { PixelFormat.valueOf(format) }.getOrNull()?.let(viewModel::setPixelFormat)
            }
            override fun setReadoutMode(mode: String) {
                runCatching { ReadoutMode.valueOf(mode) }.getOrNull()?.let(viewModel::setReadoutMode)
            }
            override fun setUsbBandwidth(value: Int) = viewModel.setUsbBandwidth(value)
            override fun setPreviewPaused(paused: Boolean) {
                if (viewModel.previewPaused.value != paused) viewModel.togglePreviewPause()
            }
            override fun setAutoStretch(enabled: Boolean) = viewModel.setAutoStretch(enabled)
            override fun setLp750(enabled: Boolean) = viewModel.setLp750PreviewEnabled(enabled)
            override fun setLongExposure(enabled: Boolean) {
                if (viewModel.longExposureEnabled.value != enabled) viewModel.toggleLongExposure()
            }
            override fun setAutoExposureMode(mode: String) {
                runCatching { AutoExposureMode.valueOf(mode) }.getOrNull()?.let(viewModel::setAutoExposureMode)
            }
            override fun setAwbMode(mode: String) {
                runCatching { FrameProcessor.AwbMode.valueOf(mode) }.getOrNull()?.let(viewModel::setAwbMode)
            }
            override fun setCameraCfa(mode: String, resetLiveStack: Boolean) {
                runCatching { SerCfaInterpretation.valueOf(mode) }.getOrNull()?.let {
                    viewModel.applyCameraCfa(it, resetLiveStack)
                }
            }
            override fun openCfaSettings(): Boolean {
                viewModel.showCameraCfaSettings()
                return true
            }
            override fun setCooler(on: Boolean) = viewModel.setCoolerOn(on)
            override fun setTargetTemperature(tenths: Int) = viewModel.setTargetTemperature(tenths)
            override fun startCoolDown(targetTenths: Int, minutes: Int) =
                viewModel.startCoolDown(targetTenths, minutes)
            override fun startWarmUp(minutes: Int) = viewModel.startWarmUp(minutes)
            override fun stopCoolingRamp() = viewModel.stopRamp()
            override fun setTargetName(name: String?) = viewModel.setTargetName(name.orEmpty())
            override fun setCalibrationType(type: CalibrationType?) = viewModel.setCaptureFrameType(type)
            override fun setCaptureFormat(format: String) = viewModel.setCaptureFormat(format)
            override fun setRecordFormat(format: String) = viewModel.setRecordFormat(format)
            override fun setRecordLimit(limit: RecordLimit) = viewModel.setRecordLimit(limit)
            override fun capture() = viewModel.capture()
            override fun startRecording() = viewModel.startRecording()
            override fun stopRecording() = viewModel.stopRecording()
            override fun continueAfterRecordLimit() = viewModel.continueLiveStackAfterCaptureLimit()
            override fun setRoi(roi: ObservatoryRoiUi) = viewModel.setRoi(
                com.indigo.mobileobservatory.camera.Roi(roi.x, roi.y, roi.width, roi.height)
            )
            override fun resetRoi() {
                val width = viewModel.imagingWidth.value
                val height = viewModel.imagingHeight.value
                if (width > 0 && height > 0) {
                    viewModel.setRoi(com.indigo.mobileobservatory.camera.Roi(0, 0, width, height))
                }
            }
            override fun chooseCaptureTarget() = navigation.openTargetLibrary()
            override fun openMedia() = navigation.openMedia()
            override fun findWithScope() = navigation.openStarMap()
            override fun openPreparation() = navigation.openPreparation()
            override fun openPlateSolve() = navigation.openPlateSolve()
            override fun openSolarScan() = navigation.openSolarScan()
            override fun solarRoiAvailable(): Boolean? {
                if (viewModel.remoteSessionActive.value) return null
                val active = viewModel.cameraManager.activeCamera ?: return false
                return viewModel.supportsHostRoi.value &&
                    active.recordsLiveViewAsScience &&
                    active !is com.indigo.mobileobservatory.camera.SimulatedCamera &&
                    active !is com.indigo.mobileobservatory.simulation.VirtualCamera
            }
            override fun recommendSolarRoi(onResult: (ObservatorySolarRoiUi?, String?) -> Unit) {
                scope.launch {
                    val result = runCatching { viewModel.recommendSolarRoi() }
                    val roi = result.getOrNull()
                    if (roi != null) {
                        onResult(ObservatorySolarRoiUi(roi.x, roi.y, roi.width, roi.height), null)
                    } else {
                        onResult(null, result.exceptionOrNull()?.message ?: "未找到谱线")
                    }
                }
            }
            override fun virtualObservation(): ObservatoryVirtualObservationUi? =
                androidVirtualObservationState(viewModel)
            override fun startVirtualObservation() = viewModel.startVirtualObservation()
            override fun stopVirtualObservation() = viewModel.stopVirtualObservation()
            override fun setVirtualPoleError(eastDeg: Double, upDeg: Double) =
                viewModel.setVirtualPoleError(eastDeg, upDeg)
            override fun adjustVirtualPole(eastDeg: Double, upDeg: Double) =
                viewModel.adjustVirtualPole(eastDeg, upDeg)
            override fun setVirtualStarsVisible(visible: Boolean) =
                viewModel.setVirtualStarsVisible(visible)
            override fun queueVirtualFailedSolve() = viewModel.queueVirtualFailedSolve()
            override fun setVirtualDecBacklash(milliseconds: Int) =
                viewModel.setVirtualDecBacklash(milliseconds)
        }
    }
}

@Composable
internal fun rememberGuideActions(viewModel: CameraViewModel) = remember(viewModel) {
    object : ObservatoryGuideActions {
        override fun setNativeReadoutMode(id: String) = viewModel.setGuideNativeReadoutMode(id)
        override fun setGuideRateSidereal(value: Float) = viewModel.setGuideRateSidereal(value)
        override fun setBacklashEnabled(enabled: Boolean) = viewModel.setGuideBacklashEnabled(enabled)
        override fun setFocalLength(value: Float) = viewModel.setGuideFocalLength(value)
        override fun setFilterParameters(dec: Boolean, parameters: com.indigo.mobileobservatory.guide.GuideFilterParameters) {
            if (dec) viewModel.setGuideDecFilterParameters(parameters) else viewModel.setGuideFilterParameters(parameters)
        }
        override fun setExposureRunning(enabled: Boolean) = viewModel.setGuideExposureRunning(enabled)
        override fun connectGuideCamera(serialNumber: String) =
            viewModel.connectGuideCameraBySn(serialNumber)
        override fun disconnectGuideCamera() = viewModel.disconnectGuideCamera()
        override fun scanGuideCamera() = viewModel.scanGuideCameras()
        override fun startGuiding() = viewModel.startGuiding()
        override fun stopGuiding() = viewModel.setGuideRunning(false)
        override fun startCalibration() = viewModel.startGuideCalibration()
        override fun clearHistory() = viewModel.clearGuideHistory()
        override fun clearCalibration() = viewModel.clearGuideCalibration()
        override fun autoSelectStar() = viewModel.autoSelectGuideStar()
        override fun selectStar(x: Double, y: Double) {
            viewModel.selectGuideStar(x.toFloat(), y.toFloat())
        }
        override fun setExposure(us: Float) = viewModel.setGuideExposure(us)
        override fun setGain(value: Float) = viewModel.setGuideGain(value)
        override fun setPixelFormat(format: String) {
            runCatching { PixelFormat.valueOf(format) }.getOrNull()?.let(viewModel::setGuidePixelFormat)
        }
        override fun setReadoutMode(mode: String) {
            runCatching { ReadoutMode.valueOf(mode) }.getOrNull()?.let(viewModel::setGuideReadoutMode)
        }
        override fun setMultiStar(enabled: Boolean) = viewModel.setGuideMultiStarEnabled(enabled)
        override fun setCalibrationSteps(value: Int) = viewModel.setGuideCalibrationSteps(value)
        override fun setCalibrationDistance(value: Double) = viewModel.setGuideCalibrationDistance(value.toFloat())
        override fun setCalibrationPulseMs(value: Int) = viewModel.setGuideCalibrationPulseMs(value)
        override fun setAlgorithm(algorithm: String) {
            runCatching { GuideAlgorithm.valueOf(algorithm.uppercase()) }.getOrNull()
                ?.let(viewModel::setGuideAlgorithm)
        }
        override fun setDecAlgorithm(algorithm: String) {
            runCatching { GuideAlgorithm.valueOf(algorithm.uppercase()) }.getOrNull()
                ?.let(viewModel::setGuideDecAlgorithm)
        }
        override fun setRaAggressiveness(value: Double) = viewModel.setGuideRaAggressiveness(value.toFloat())
        override fun setDecAggressiveness(value: Double) = viewModel.setGuideDecAggressiveness(value.toFloat())
        override fun setMinMovePx(value: Double) = viewModel.setGuideMinMovePx(value.toFloat())
        override fun setDecMinMovePx(value: Double) = viewModel.setGuideDecMinMove(value.toFloat())
        override fun setReverseRa(enabled: Boolean) = viewModel.setGuideReverseRa(enabled)
        override fun setReverseDec(enabled: Boolean) = viewModel.setGuideReverseDec(enabled)
    }
}
