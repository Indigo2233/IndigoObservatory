package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.guide.*
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideUi
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel

@Composable
internal fun GuideSettingsDialog(vm: CameraViewModel, onDismiss: () -> Unit, guiding: Boolean, exposing: Boolean) {
    val exposure by vm.guideExposureUs.collectAsStateWithPageLifecycle()
    val gain by vm.guideGain.collectAsStateWithPageLifecycle()
    val capability by vm.guideGainCapability.collectAsStateWithPageLifecycle()
    val writing by vm.guideGainWriteInProgress.collectAsStateWithPageLifecycle()
    val format by vm.guidePixelFormat.collectAsStateWithPageLifecycle()
    val formats by vm.guideSupportedPixelFormats.collectAsStateWithPageLifecycle()
    val mode by vm.guideReadoutMode.collectAsStateWithPageLifecycle()
    val modes by vm.guideReadoutModes.collectAsStateWithPageLifecycle()
    val native by vm.guideNativeReadoutModes.collectAsStateWithPageLifecycle()
    val nativeId by vm.guideNativeReadoutId.collectAsStateWithPageLifecycle()
    val connection by vm.guideConnectionState.collectAsStateWithPageLifecycle()
    val steps by vm.guideCalibrationSteps.collectAsStateWithPageLifecycle()
    val distance by vm.guideCalibrationDistance.collectAsStateWithPageLifecycle()
    val pulse by vm.guideCalibrationPulseMs.collectAsStateWithPageLifecycle()
    val calibration by vm.guideCalibration.collectAsStateWithPageLifecycle()
    val calibrating by vm.guideCalibrating.collectAsStateWithPageLifecycle()
    val running by vm.guideRunning.collectAsStateWithPageLifecycle()
    val backlash by vm.guideBacklashEnabled.collectAsStateWithPageLifecycle()
    val focal by vm.guideFocalLength.collectAsStateWithPageLifecycle()
    val geometry by vm.guideCameraGeometry.collectAsStateWithPageLifecycle()
    val guideRate by vm.guideRateSidereal.collectAsStateWithPageLifecycle()
    val coordinates by vm.mountCoordinates.collectAsStateWithPageLifecycle()
    val algorithm by vm.guideAlgorithm.collectAsStateWithPageLifecycle()
    val decAlgorithm by vm.guideDecAlgorithm.collectAsStateWithPageLifecycle()
    val parameters by vm.guideFilterParameters.collectAsStateWithPageLifecycle()
    val decParameters by vm.guideDecFilterParameters.collectAsStateWithPageLifecycle()
    val multi by vm.guideMultiStarEnabled.collectAsStateWithPageLifecycle()
    val ra by vm.guideRaAggressiveness.collectAsStateWithPageLifecycle()
    val dec by vm.guideDecAggressiveness.collectAsStateWithPageLifecycle()
    val minMove by vm.guideMinMovePx.collectAsStateWithPageLifecycle()
    val decMinMove by vm.guideDecMinMovePx.collectAsStateWithPageLifecycle()
    val reverseRa by vm.guideReverseRa.collectAsStateWithPageLifecycle()
    val reverseDec by vm.guideReverseDec.collectAsStateWithPageLifecycle()
    val pixelSize = geometry?.let { it.pixelSizeUm * it.binning }
    val scale = GuideStarAnalysis.arcsecPerPixel(pixelSize, focal)
    val pulseEstimate = remember(steps, distance, pulse, scale, guideRate, coordinates?.decDeg) {
        guidePulseEstimate(steps, distance, pulse, scale, guideRate, coordinates?.decDeg)
    }
    val settings = ObservatoryGuideUi(
        connected = connection is ConnectionState.Connected,
        exposureUs = exposure, gain = gain, gainCapability = capability, gainBusy = writing,
        pixelFormat = format.name, supportedPixelFormats = formats.map { it.name },
        readoutMode = mode.name, supportedReadoutModes = modes.map { it.name },
        calibrationSteps = steps, calibrationDistancePx = distance.toDouble(), calibrationPulseMs = pulse,
        calibrating = calibrating, running = running, algorithm = algorithm.name, decAlgorithm = decAlgorithm.name,
        raAggressiveness = ra.toDouble(), decAggressiveness = dec.toDouble(),
        minMovePx = minMove.toDouble(), decMinMovePx = decMinMove.toDouble(),
        reverseRa = reverseRa, reverseDec = reverseDec, multiStarEnabled = multi,
        details = GuideDetails(
            formatLabels = formats.associate { it.name to "${it.nativeBits} bit · ${it.name}" },
            readoutLabels = modes.associate { it.name to it.displayName },
            nativeModes = native.associate { it.id to it.displayName }, nativeId = nativeId,
            focalLengthMm = focal, pixelSizeUm = pixelSize, scale = scale, recommendedPulseMs = pulseEstimate,
            rateSidereal = guideRate, backlashEnabled = backlash,
            calibration = calibration?.let {
                GuideCalibrationUi(it.pulseMs, it.eastSteps, it.northSteps, it.eastRatePxPerSec, it.northRatePxPerSec,
                    it.raBacklashMs, it.decBacklashMs, it.fitResidualPx, it.raReturnResidualPx, it.decReturnResidualPx, it.advisories)
            },
            filterParameters = parameters, decFilterParameters = decParameters
        )
    )
    SharedGuideSettingsDialog(settings, rememberGuideActions(vm), onDismiss, guiding, exposing)
}
