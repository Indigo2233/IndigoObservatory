package com.indigo.mobileobservatory.ui.screens

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.guide.GuideCalibrationUi
import com.indigo.mobileobservatory.guide.GuideDetails
import com.indigo.mobileobservatory.guide.GuideModule
import com.indigo.mobileobservatory.guide.GuidePlotWindow
import com.indigo.mobileobservatory.guide.GuideStarAnalysis
import com.indigo.mobileobservatory.guide.GuideStarProfile
import com.indigo.mobileobservatory.guide.GuideStarView
import com.indigo.mobileobservatory.guide.GuideVisuals
import com.indigo.mobileobservatory.guide.guidePulseEstimate
import com.indigo.mobileobservatory.ui.model.ObservatoryDeviceCandidate
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideUi
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlin.math.roundToInt

/**
 * Android session binding for the shared guide page. Device operations and all guide
 * calculations stay in their existing ViewModel/Rust paths; the page itself is commonMain.
 */
@Composable
fun GuideScreen(viewModel: CameraViewModel, onBack: () -> Unit) {
    val connection by viewModel.guideConnectionState.collectAsStateWithPageLifecycle()
    val exposing by viewModel.guideExposing.collectAsStateWithPageLifecycle()
    val exposureRequested by viewModel.guideExposureRequested.collectAsStateWithPageLifecycle()
    val running by viewModel.guideRunning.collectAsStateWithPageLifecycle()
    val calibrating by viewModel.guideCalibrating.collectAsStateWithPageLifecycle()
    val autoStarting by viewModel.guideAutoStarting.collectAsStateWithPageLifecycle()
    val status by viewModel.guideStatus.collectAsStateWithPageLifecycle()
    val calibrationState by viewModel.guideCalibrationState.collectAsStateWithPageLifecycle()
    val calibration by viewModel.guideCalibration.collectAsStateWithPageLifecycle()
    val display by viewModel.guideDisplayFrame.collectAsStateWithPageLifecycle()
    val guidePreviewBitmap by viewModel.guidePreviewBitmap.collectAsStateWithPageLifecycle()
    val references by viewModel.guideReferenceStars.collectAsStateWithPageLifecycle()
    val selectedStar by viewModel.guideReferenceStar.collectAsStateWithPageLifecycle()
    val history by viewModel.guideHistory.collectAsStateWithPageLifecycle()
    val focal by viewModel.guideFocalLength.collectAsStateWithPageLifecycle()
    val geometry by viewModel.guideCameraGeometry.collectAsStateWithPageLifecycle()
    val picker by viewModel.showGuideDevicePicker.collectAsStateWithPageLifecycle()
    val guideCameraChoices by viewModel.availableGuideCameras.collectAsStateWithPageLifecycle()
    val starRawView by viewModel.guideStarRawView.collectAsStateWithPageLifecycle()

    val exposure by viewModel.guideExposureUs.collectAsStateWithPageLifecycle()
    val gain by viewModel.guideGain.collectAsStateWithPageLifecycle()
    val gainCapability by viewModel.guideGainCapability.collectAsStateWithPageLifecycle()
    val gainBusy by viewModel.guideGainWriteInProgress.collectAsStateWithPageLifecycle()
    val pixelFormat by viewModel.guidePixelFormat.collectAsStateWithPageLifecycle()
    val pixelFormats by viewModel.guideSupportedPixelFormats.collectAsStateWithPageLifecycle()
    val readoutMode by viewModel.guideReadoutMode.collectAsStateWithPageLifecycle()
    val readoutModes by viewModel.guideReadoutModes.collectAsStateWithPageLifecycle()
    val nativeReadoutModes by viewModel.guideNativeReadoutModes.collectAsStateWithPageLifecycle()
    val nativeReadoutId by viewModel.guideNativeReadoutId.collectAsStateWithPageLifecycle()
    val steps by viewModel.guideCalibrationSteps.collectAsStateWithPageLifecycle()
    val distance by viewModel.guideCalibrationDistance.collectAsStateWithPageLifecycle()
    val pulse by viewModel.guideCalibrationPulseMs.collectAsStateWithPageLifecycle()
    val backlash by viewModel.guideBacklashEnabled.collectAsStateWithPageLifecycle()
    val guideRate by viewModel.guideRateSidereal.collectAsStateWithPageLifecycle()
    val coordinates by viewModel.mountCoordinates.collectAsStateWithPageLifecycle()
    val algorithm by viewModel.guideAlgorithm.collectAsStateWithPageLifecycle()
    val decAlgorithm by viewModel.guideDecAlgorithm.collectAsStateWithPageLifecycle()
    val parameters by viewModel.guideFilterParameters.collectAsStateWithPageLifecycle()
    val decParameters by viewModel.guideDecFilterParameters.collectAsStateWithPageLifecycle()
    val multi by viewModel.guideMultiStarEnabled.collectAsStateWithPageLifecycle()
    val ra by viewModel.guideRaAggressiveness.collectAsStateWithPageLifecycle()
    val dec by viewModel.guideDecAggressiveness.collectAsStateWithPageLifecycle()
    val minMove by viewModel.guideMinMovePx.collectAsStateWithPageLifecycle()
    val decMinMove by viewModel.guideDecMinMovePx.collectAsStateWithPageLifecycle()
    val reverseRa by viewModel.guideReverseRa.collectAsStateWithPageLifecycle()
    val reverseDec by viewModel.guideReverseDec.collectAsStateWithPageLifecycle()
    val raRms by viewModel.guideRaRmsPx.collectAsStateWithPageLifecycle()
    val decRms by viewModel.guideDecRmsPx.collectAsStateWithPageLifecycle()
    val totalRms by viewModel.guideTotalRmsPx.collectAsStateWithPageLifecycle()

    val mount = rememberAndroidMount(viewModel)
    val frame = display
    val pixelSize = geometry?.let { it.pixelSizeUm * it.binning }
    val scale = GuideStarAnalysis.arcsecPerPixel(pixelSize, focal)
    val pulseEstimate = remember(steps, distance, pulse, scale, guideRate, coordinates?.decDeg) {
        guidePulseEstimate(steps, distance, pulse, scale, guideRate, coordinates?.decDeg)
    }
    val details = GuideDetails(
        formatLabels = pixelFormats.associate { it.name to "${it.nativeBits} bit · ${it.name}" },
        readoutLabels = readoutModes.associate { it.name to it.displayName },
        nativeModes = nativeReadoutModes.associate { it.id to it.displayName },
        nativeId = nativeReadoutId,
        focalLengthMm = focal,
        pixelSizeUm = pixelSize,
        scale = scale,
        recommendedPulseMs = pulseEstimate,
        rateSidereal = guideRate,
        backlashEnabled = backlash,
        calibration = calibration?.let {
            GuideCalibrationUi(
                pulseMs = it.pulseMs,
                eastSteps = it.eastSteps,
                northSteps = it.northSteps,
                eastRatePxPerSec = it.eastRatePxPerSec,
                northRatePxPerSec = it.northRatePxPerSec,
                raBacklashMs = it.raBacklashMs,
                decBacklashMs = it.decBacklashMs,
                fitResidualPx = it.fitResidualPx,
                raReturnResidualPx = it.raReturnResidualPx,
                decReturnResidualPx = it.decReturnResidualPx,
                advisories = it.advisories
            )
        },
        filterParameters = parameters,
        decFilterParameters = decParameters
    )
    val guide = ObservatoryGuideUi(
        details = details,
        connected = connection is ConnectionState.Connected,
        connecting = connection is ConnectionState.Connecting || connection is ConnectionState.Enumerating,
        error = (connection as? ConnectionState.Error)?.message,
        running = running,
        calibrating = calibrating,
        locked = selectedStar != null,
        exposing = exposing,
        exposureRequested = exposureRequested,
        autoStarting = autoStarting,
        status = status,
        exposureUs = exposure,
        gain = gain,
        gainCapability = gainCapability,
        gainBusy = gainBusy,
        pixelFormat = pixelFormat.name,
        supportedPixelFormats = pixelFormats.map { it.name },
        readoutMode = readoutMode.name,
        supportedReadoutModes = readoutModes.map { it.name },
        multiStarEnabled = multi,
        hasPrimaryStar = selectedStar != null,
        starCount = references.size.takeIf { it > 0 } ?: frame?.stars?.size ?: 0,
        raRmsPx = raRms.toDouble(),
        decRmsPx = decRms.toDouble(),
        totalRmsPx = totalRms.toDouble(),
        algorithm = algorithm.name,
        decAlgorithm = decAlgorithm.name,
        calibrationState = calibrationState.name,
        calibrationSteps = steps,
        calibrationDistancePx = distance.toDouble(),
        calibrationPulseMs = pulse,
        raAggressiveness = ra.toDouble(),
        decAggressiveness = dec.toDouble(),
        minMovePx = minMove.toDouble(),
        decMinMovePx = decMinMove.toDouble(),
        reverseRa = reverseRa,
        reverseDec = reverseDec
    )
    val visuals = GuideVisuals(
        width = frame?.width ?: 0,
        height = frame?.height ?: 0,
        stars = frame?.stars.orEmpty(),
        references = references,
        primary = frame?.primary ?: selectedStar,
        history = history,
        profile = frame?.profile,
        measuredStar = frame?.primary ?: selectedStar,
        rmsByWindow = emptyMap()
    )
    val candidateList = guideCameraChoices.map { choice ->
        ObservatoryDeviceCandidate(
            key = choice.serialNumber.ifBlank { "guide-${choice.index}" },
            label = choice.name,
            serialNumber = choice.serialNumber.ifBlank { null },
            destination = "GUIDE"
        )
    }
    val guideActions = rememberGuideActions(viewModel)
    val actions = GuideWorkspaceActions(
        guide = guideActions,
        mount = mount.actions,
        back = onBack,
        scanGuideCamera = viewModel::scanAndShowGuideDevicePicker,
        connectGuideCamera = { serial ->
            if (serial.isNullOrBlank()) viewModel.requestGuideConnect()
            else viewModel.connectGuideCameraBySn(serial)
        },
        disconnectGuideCamera = viewModel::disconnectGuideCamera,
        setStarRawView = viewModel::setGuideStarRawView,
        dismissGuidePicker = viewModel::hideGuideDevicePicker
    )
    val rmsProvider = remember {
        { window: GuidePlotWindow -> GuideModule().use { it.rms(window.points) } }
    }
    GuidePage(
        state = GuideWorkspaceUi(
            guide = guide,
            mount = mount.state,
            guideCandidates = candidateList,
            guideCameraName = (connection as? ConnectionState.Connected)?.info?.name,
            guidePickerOpen = picker,
            allowDirectGuideConnect = true,
            canControl = mount.state.authorized,
            preview = frame?.bitmap?.asImageBitmap() ?: guidePreviewBitmap?.asImageBitmap(),
            visuals = visuals,
            starRawView = starRawView
        ),
        actions = actions,
        portrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT,
        rmsProvider = rmsProvider,
        thumbnail = { profile, modifier, raw, toggle ->
            GuideStarThumbnail(profile, modifier, raw, toggle)
        }
    )
}

@Composable
internal fun GuideStarThumbnail(
    profile: GuideStarProfile,
    modifier: Modifier,
    raw: Boolean = false,
    onToggleRaw: (() -> Unit)? = null
) {
    val view = remember(profile, raw) { GuideStarView.render(profile, raw) }
    val latestToggle by rememberUpdatedState(onToggleRaw)
    val pixels = view.pixels
    val peak = ((pixels.maxOrNull() ?: profile.background) - profile.background).coerceAtLeast(1f)
    val columns = view.width
    Canvas(
        modifier.background(Color.Black)
            .then(if (onToggleRaw != null) Modifier.pointerInput(Unit) {
                detectTapGestures { latestToggle?.invoke() }
            } else Modifier)
    ) {
        pixels.forEachIndexed { index, value ->
            val level = ((value - profile.background) / peak).coerceIn(0f, 1f)
            val x = index % columns
            val y = index / columns
            val left = (x * size.width / columns).roundToInt().toFloat()
            val top = (y * size.height / view.height).roundToInt().toFloat()
            val right = ((x + 1) * size.width / columns).roundToInt().toFloat()
            val bottom = ((y + 1) * size.height / view.height).roundToInt().toFloat()
            drawRect(Color(level, level, level), Offset(left, top), Size(right - left, bottom - top))
        }
    }
}
