package com.indigo.mobileobservatory.ui.screens

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.guide.*
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlin.math.*

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun GuideScreen(viewModel: CameraViewModel, onBack: () -> Unit) {
    val connection by viewModel.guideConnectionState.collectAsStateWithPageLifecycle()
    val exposing by viewModel.guideExposing.collectAsStateWithPageLifecycle()
    val exposureRequested by viewModel.guideExposureRequested.collectAsStateWithPageLifecycle()
    val running by viewModel.guideRunning.collectAsStateWithPageLifecycle()
    val calibrating by viewModel.guideCalibrating.collectAsStateWithPageLifecycle()
    val autoStarting by viewModel.guideAutoStarting.collectAsStateWithPageLifecycle()
    val status by viewModel.guideStatus.collectAsStateWithPageLifecycle()
    val calibration by viewModel.guideCalibration.collectAsStateWithPageLifecycle()
    val displayedStatus = if (!calibrating && calibration?.advisories?.isNotEmpty() == true)
        stringResource(R.string.gw_calibration_advisory_status).trimStart(' ', '·') + "\n" + status else status
    val display by viewModel.guideDisplayFrame.collectAsStateWithPageLifecycle()
    val references by viewModel.guideReferenceStars.collectAsStateWithPageLifecycle()
    val selectedStar by viewModel.guideReferenceStar.collectAsStateWithPageLifecycle()
    val starRawView by viewModel.guideStarRawView.collectAsStateWithPageLifecycle()
    val history by viewModel.guideHistory.collectAsStateWithPageLifecycle()
    val focal by viewModel.guideFocalLength.collectAsStateWithPageLifecycle()
    val geometry by viewModel.guideCameraGeometry.collectAsStateWithPageLifecycle()
    val picker by viewModel.showGuideDevicePicker.collectAsStateWithPageLifecycle()
    val guideCameraChoices by viewModel.availableGuideCameras.collectAsStateWithPageLifecycle()
    val writing by viewModel.guideGainWriteInProgress.collectAsStateWithPageLifecycle()
    var panel by rememberSaveable { mutableStateOf("") }
    var samples by rememberSaveable { mutableIntStateOf(100) }
    var showPulses by rememberSaveable { mutableStateOf(true) }
    var plotRange by rememberSaveable { mutableFloatStateOf(4f) }
    val scale = GuideStarAnalysis.arcsecPerPixel(geometry?.let { it.pixelSizeUm * it.binning }, focal)
    val unit = if (scale != null) "″" else "px"
    val factor = scale ?: 1f
    val window = remember(history, samples) { GuidePlotWindow(history, samples) }
    val foreground = rememberPageForeground()
    val connected = connection is ConnectionState.Connected

    if (picker && foreground) {
        AlertDialog(onDismissRequest = viewModel::hideGuideDevicePicker,
            title = { Text(stringResource(R.string.select_guide_camera)) },
            text = {
                if (guideCameraChoices.isEmpty()) Text(stringResource(R.string.no_guide_camera_found))
                else LazyColumn { items(guideCameraChoices) { entry ->
                    TextButton(onClick = { viewModel.hideGuideDevicePicker(); viewModel.connectGuideCameraBySn(entry.serialNumber) }) {
                        Text("${entry.name} · ${entry.serialNumber}")
                    }
                } }
            }, confirmButton = {}, dismissButton = { TextButton(onClick = viewModel::hideGuideDevicePicker) { Text(stringResource(R.string.cancel)) } })
    }
    if (panel == "settings" && foreground) {
        GuideSettingsDialog(viewModel, onDismiss = { panel = "" },
            guiding = running || calibrating || autoStarting, exposing = exposing || exposureRequested)
    }
    if (panel in listOf("devices", "star", "plots") && foreground) {
        AlertDialog(onDismissRequest = { panel = "" },
            title = { Text(stringResource(when (panel) {
                "devices" -> R.string.gw_devices
                "star" -> R.string.guide_star
                else -> R.string.gw_plot_settings
            })) },
            text = { Box(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                when (panel) {
                    "devices" -> GuideDevices(viewModel) { panel = "" }
                    "star" -> GuideStarPanel(display?.profile, display?.primary, starRawView, viewModel::setGuideStarRawView,
                        Modifier.fillMaxWidth()) { profile, size, raw, toggle -> GuideStarThumbnail(profile, size, raw, toggle) }
                    "plots" -> GuidePlotSettings(samples, { samples = it }, showPulses, { showPulses = it },
                        plotRange, { plotRange = it }, unit)
                }
            } }, confirmButton = {
                if (running || calibrating || autoStarting) TextButton(onClick = { viewModel.setGuideRunning(false) }) { Text(stringResource(R.string.gw_stop_guiding)) }
                if (exposing || exposureRequested) TextButton(onClick = { viewModel.setGuideExposureRunning(false) }) { Text(stringResource(R.string.gw_stop_exposure)) }
                TextButton(onClick = { panel = "" }) { Text(stringResource(R.string.close)) }
            })
    }
    GuideWorkbench(
        connected = connected, exposing = exposing, exposureRequested = exposureRequested,
        running = running, calibrating = calibrating, autoStarting = autoStarting, writing = writing,
        hasStars = display?.stars?.isNotEmpty() == true, selected = selectedStar != null,
        onBack = onBack, onDevices = { panel = "devices" }, onSettings = { panel = "settings" },
        setExposureRunning = viewModel::setGuideExposureRunning, autoSelect = viewModel::autoSelectGuideStar,
        onGuiding = { if (it) viewModel.startGuiding() else viewModel.setGuideRunning(false) },
        preview = { modifier ->
            GuidePreview(display, references, viewModel::selectGuideStar, displayedStatus, modifier,
                foreground && panel.isEmpty(), LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT)
        },
        diagnostics = { plotHeight ->
            GuideStarSummary(display?.profile, display?.primary, starRawView, viewModel::setGuideStarRawView,
                { profile, size, raw, toggle -> GuideStarThumbnail(profile, size, raw, toggle) }) { panel = "star" }
            GuidePlots(window, factor, unit, plotRange, showPulses, plotHeight,
                onSettings = { panel = "plots" }, onClear = viewModel::clearGuideHistory)
        }
    )
}

@Composable
internal fun GuidePreview(frame: GuideDisplayFrame?, references: List<GuideStar>, onSelect: (Float, Float) -> Unit,
    status: String, modifier: Modifier, active: Boolean, portrait: Boolean) {
    GuidePreviewFrame(frame?.width, frame?.height, status, modifier, portrait) { turns ->
        GuideImage(frame, references, onSelect, Modifier.fillMaxSize(), active, turns)
    }
}

@Composable
private fun GuidePlots(window: GuidePlotWindow, factor: Float, unit: String, range: Float,
    pulses: Boolean, plotHeight: Dp, onSettings: () -> Unit, onClear: () -> Unit) {
    val rms = remember(window.points) { GuideModule().use { it.rms(window.points) } }
    SharedGuidePlots(window, factor, unit, range, pulses, plotHeight, onSettings, onClear,
        stringResource(R.string.gw_rms_compact, rms.raPx * factor, rms.decPx * factor, rms.totalPx * factor, unit))
}

@Composable
internal fun GuideImage(frame: GuideDisplayFrame?, references: List<GuideStar>, onSelect: (Float, Float) -> Unit,
    modifier: Modifier = Modifier, active: Boolean = true, quarterTurns: Int = 0) {
    SharedGuideImage(frame?.let {
        GuideImageUi(it.bitmap.asImageBitmap(), it.width, it.height, it.stars, it.primary)
    }, references, onSelect, modifier, active, quarterTurns) { enabled, reset -> BackHandler(enabled, reset) }
}

@Composable
internal fun GuideStarThumbnail(profile: GuideStarProfile, modifier: Modifier, raw: Boolean = false,
    onToggleRaw: (() -> Unit)? = null) {
    val view = remember(profile, raw) { GuideStarView.render(profile, raw) }
    val latestToggle by rememberUpdatedState(onToggleRaw)
    val pixels = view.pixels
    val peak = ((pixels.maxOrNull() ?: profile.background) - profile.background).coerceAtLeast(1f)
    val columns = view.width
    Canvas(modifier.background(Color.Black)
        .then(if (onToggleRaw != null) Modifier.pointerInput(Unit) { detectTapGestures { latestToggle?.invoke() } } else Modifier)) {
        pixels.forEachIndexed { index, value ->
            val level = ((value - profile.background) / peak).coerceIn(0f, 1f)
            val x = index % columns; val y = index / columns
            val left = (x * size.width / columns).roundToInt().toFloat()
            val top = (y * size.height / view.height).roundToInt().toFloat()
            val right = ((x + 1) * size.width / columns).roundToInt().toFloat()
            val bottom = ((y + 1) * size.height / view.height).roundToInt().toFloat()
            drawRect(Color(level, level, level), Offset(left, top), Size(right - left, bottom - top))
        }
    }
}

@Composable
private fun GuideDevices(vm: CameraViewModel, close: () -> Unit) {
    val camera by vm.guideConnectionState.collectAsStateWithPageLifecycle()
    val mount by vm.mountConnectionState.collectAsStateWithPageLifecycle()
    val busy by vm.mountBusy.collectAsStateWithPageLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.guide_camera))
        Text((camera as? ConnectionState.Connected)?.info?.name ?: stringResource(R.string.disconnected))
        Row {
            TextButton(onClick = { close(); vm.scanAndShowGuideDevicePicker() }) { Text(stringResource(R.string.scan)) }
            TextButton(onClick = { if (camera is ConnectionState.Connected) vm.disconnectGuideCamera() else { close(); vm.requestGuideConnect() } }) {
                Text(stringResource(if (camera is ConnectionState.Connected) R.string.disconnect else R.string.connect))
            }
        }
        Divider()
        Text(stringResource(R.string.tab_mount))
        Text(stringResource(if (mount is MountConnectionState.Connected) R.string.connected else R.string.disconnected))
        TextButton(onClick = { if (mount is MountConnectionState.Connected) vm.disconnectMount() else vm.connectMount() }, enabled = !busy) {
            Text(stringResource(if (mount is MountConnectionState.Connected) R.string.disconnect else R.string.connect))
        }
    }
}
