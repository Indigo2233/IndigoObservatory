package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.guide.GuideVisuals
import com.indigo.mobileobservatory.guide.GuidePlotWindow
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryGuideScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    portrait: Boolean,
    preview: @Composable () -> ImageBitmap? = { state.guidePreview },
    visuals: @Composable () -> GuideVisuals? = { null }
) {
    val guide = state.guide
    val canControl = state.canControl && state.capabilities.guide
    val guideDevice = state.equipment.devices.firstOrNull { it.key == "guide_camera" }
    var panel by remember(state.canControl) { mutableStateOf("") }
    var samples by remember { mutableStateOf(100) }
    var pulses by remember { mutableStateOf(true) }
    var range by remember { mutableStateOf(4f) }
    var raw by remember { mutableStateOf(false) }
    val thumbnail: GuideThumbnail = { profile, size, mode, toggle -> RemoteGuideThumbnail(profile, size, mode, toggle) }
    val factor = guide.details.scale ?: 1f
    val unit = if (guide.details.scale == null) "px" else "″"
    if (panel == "settings" && canControl) {
        SharedGuideSettingsDialog(guide, actions.guide, { panel = "" },
            guide.running || guide.calibrating || guide.autoStarting, guide.exposing || guide.exposureRequested)
    } else if (panel == "plots") {
        AlertDialog(
            onDismissRequest = { panel = "" },
            title = { Text(stringResource(Res.string.gw_plot_settings)) },
            text = { GuidePlotSettings(samples, { samples = it }, pulses, { pulses = it }, range, { range = it }, unit) },
            confirmButton = {
                TextButton(onClick = { panel = "" }) { Text(stringResource(Res.string.observatory_close)) }
            }
        )
    } else if (panel == "devices" || panel == "star") {
        AlertDialog(
            onDismissRequest = { panel = "" },
            title = { Text(stringResource(if (panel == "devices") Res.string.gw_devices else Res.string.guide_star)) },
            text = {
                if (panel == "devices") {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        DeviceConnectionCard(guideDevice, state, actions, onScan = actions.guide::scanGuideCamera)
                    }
                } else {
                    val data = visuals()
                    GuideStarPanel(data?.profile, data?.measuredStar ?: data?.primary, raw, { raw = it },
                        Modifier.fillMaxWidth(), thumbnail)
                }
            },
            confirmButton = {
                if (canControl && (guide.running || guide.calibrating || guide.autoStarting))
                    TextButton(onClick = actions.guide::stopGuiding) { Text(stringResource(Res.string.gw_stop_guiding)) }
                if (canControl && (guide.exposing || guide.exposureRequested))
                    TextButton(onClick = { actions.guide.setExposureRunning(false) }) { Text(stringResource(Res.string.gw_stop_exposure)) }
                TextButton(onClick = { panel = "" }) { Text(stringResource(Res.string.observatory_close)) }
            }
        )
    }
    Box(modifier.fillMaxSize()) {
        GuideWorkbench(
            connected = guide.connected, exposing = guide.exposing, exposureRequested = guide.exposureRequested,
            running = guide.running, calibrating = guide.calibrating, autoStarting = guide.autoStarting,
            writing = guide.gainBusy, hasStars = guide.starCount > 0, selected = guide.hasPrimaryStar,
            writable = canControl, onBack = actions.navigation::closePage,
            onDevices = { panel = "devices" }, onSettings = { panel = "settings" },
            setExposureRunning = actions.guide::setExposureRunning, autoSelect = actions.guide::autoSelectStar,
            onGuiding = { if (it) actions.guide.startGuiding() else actions.guide.stopGuiding() },
            preview = { pane ->
                val previewImage = preview()
                val data = visuals()
                val width = data?.width?.takeIf { it > 0 }
                val height = data?.height?.takeIf { it > 0 }
                GuidePreviewFrame(width ?: previewImage?.width, height ?: previewImage?.height, guide.error ?: guide.status,
                    pane, portrait) { turns ->
                    // An older Host only gives us a scaled JPEG. Never send coordinates in JPEG pixels.
                    if (previewImage != null && data != null && width != null && height != null) {
                        SharedGuideImage(
                            GuideImageUi(previewImage, width, height, data.stars, data.primary), data.references,
                            onSelect = { x, y ->
                                if (canControl && guide.connected && !guide.running && !guide.calibrating && !guide.autoStarting)
                                    actions.guide.selectStar(x.toDouble(), y.toDouble())
                            },
                            modifier = Modifier.fillMaxSize().testTag("guide-preview"), quarterTurns = turns
                        )
                    } else BoxWithConstraints(Modifier.fillMaxSize()) {
                        val frame = if (turns % 2 == 1) Modifier.requiredSize(maxHeight, maxWidth)
                            else Modifier.fillMaxSize()
                        GuidePreview(previewImage, guide.connected, frame.rotate(turns * 90f))
                    }
                }
            },
            diagnostics = { plotHeight ->
                val data = visuals()
                val history = data?.history.orEmpty()
                val rms = data?.rmsByWindow?.get(samples)
                val window = remember(history, samples) { GuidePlotWindow(history, samples) }
                Column(Modifier.fillMaxWidth()) {
                    GuideStarSummary(data?.profile, data?.measuredStar ?: data?.primary, raw, { raw = it }, thumbnail) {
                        panel = "star"
                    }
                    SharedGuidePlots(window, factor, unit, range, pulses, plotHeight, { panel = "plots" },
                        if (canControl && rms != null) actions.guide::clearHistory else null,
                        stringResource(Res.string.gw_rms_compact, formatDecimal((rms?.raPx?.toDouble() ?: guide.raRmsPx) * factor, 2),
                            formatDecimal((rms?.decPx?.toDouble() ?: guide.decRmsPx) * factor, 2), formatDecimal((rms?.totalPx?.toDouble() ?: guide.totalRmsPx) * factor, 2), unit))
                }
            }
        )
    }
}

@Composable
private fun GuidePreview(
    bitmap: ImageBitmap?,
    connected: Boolean,
    modifier: Modifier = Modifier
) {
    Box(modifier.background(Color.Black).testTag("guide-preview")) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(Res.string.observatory_guide_preview),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    Icons.Default.CenterFocusWeak,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(32.dp)
                )
                Text(
                    if (connected) stringResource(Res.string.observatory_capture_waiting_frame)
                    else stringResource(Res.string.observatory_capture_guide_unavailable),
                    color = Color.White.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}
