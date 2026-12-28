package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.guide.GuidePlotWindow
import com.indigo.mobileobservatory.guide.GuideRms
import com.indigo.mobileobservatory.guide.GuideVisuals
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.NoopGuideActions
import com.indigo.mobileobservatory.ui.model.NoopMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryDeviceCandidate
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideActions
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import org.jetbrains.compose.resources.stringResource

/** Session state for the one guide page used by native Android, Android remote and Web remote. */
data class GuideWorkspaceUi(
    val guide: ObservatoryGuideUi = ObservatoryGuideUi(),
    val mount: ObservatoryMountUi = ObservatoryMountUi(),
    val guideCandidates: List<ObservatoryDeviceCandidate> = emptyList(),
    val guideCameraName: String? = null,
    val guidePickerOpen: Boolean = false,
    val allowDirectGuideConnect: Boolean = false,
    val canControl: Boolean = true,
    val canGuideControl: Boolean = true,
    val canCameraSettings: Boolean = true,
    val readOnlyReason: String? = null,
    val preview: ImageBitmap? = null,
    val visuals: GuideVisuals? = null,
    val starRawView: Boolean = false,
    val sessionKey: String? = null,
    val controlEpoch: Long = 0L
)

data class GuideWorkspaceActions(
    val guide: ObservatoryGuideActions = NoopGuideActions,
    val mount: ObservatoryMountActions = NoopMountActions,
    val back: () -> Unit = {},
    val scanGuideCamera: (() -> Unit)? = null,
    val connectGuideCamera: ((String?) -> Unit)? = null,
    val disconnectGuideCamera: (() -> Unit)? = null,
    val setStarRawView: ((Boolean) -> Unit)? = null,
    val dismissGuidePicker: () -> Unit = {}
) {
    fun scan() = scanGuideCamera?.invoke() ?: guide.scanGuideCamera()
    fun connect(serialNumber: String?) =
        connectGuideCamera?.invoke(serialNumber)
            ?: serialNumber?.takeIf(String::isNotBlank)?.let(guide::connectGuideCamera)
    fun disconnect() = disconnectGuideCamera?.invoke() ?: guide.disconnectGuideCamera()
    fun setRawStarView(raw: Boolean) = setStarRawView?.invoke(raw)
}

@Composable
fun GuidePage(
    state: GuideWorkspaceUi,
    actions: GuideWorkspaceActions,
    portrait: Boolean,
    rmsProvider: (GuidePlotWindow) -> GuideRms?,
    thumbnail: GuideThumbnail,
    modifier: Modifier = Modifier
) {
    val guide = state.guide
    val canControl = state.canControl
    val canGuide = canControl && state.canGuideControl
    val canSettings = canControl && state.canCameraSettings
    val busy = guide.running || guide.calibrating || guide.autoStarting
    val exposing = guide.exposing || guide.exposureRequested
    var panel by rememberSaveable(state.sessionKey, state.controlEpoch, canControl) { mutableStateOf("") }
    var samples by rememberSaveable { mutableIntStateOf(100) }
    var pulses by rememberSaveable { mutableStateOf(true) }
    var range by rememberSaveable { mutableFloatStateOf(4f) }
    var raw by rememberSaveable(state.starRawView) { mutableStateOf(state.starRawView) }
    val scale = guide.details.scale
    val factor = scale ?: 1f
    val unit = if (scale == null) "px" else "″"
    val visuals = state.visuals
    val history = visuals?.history.orEmpty()
    val window = remember(history, samples) { GuidePlotWindow(history, samples) }
    val baseStatus = guide.error?.takeIf(String::isNotBlank) ?: guide.status
    val displayedStatus = if (!guide.calibrating && guide.details.calibration?.advisories?.isNotEmpty() == true) {
        stringResource(Res.string.gw_calibration_advisory_status).trimStart(' ', '·') + "\n" + baseStatus
    } else baseStatus

    LaunchedEffect(canControl, canSettings) {
        if ((!canControl || !canSettings) && panel == "settings") panel = ""
    }

    if (state.guidePickerOpen && canControl) {
        AlertDialog(
            onDismissRequest = actions.dismissGuidePicker,
            title = { Text(stringResource(Res.string.select_guide_camera)) },
            text = {
                if (state.guideCandidates.isEmpty()) {
                    Text(stringResource(Res.string.no_guide_camera_found))
                } else {
                    LazyColumn {
                        items(state.guideCandidates, { it.key }) { entry ->
                            TextButton(onClick = {
                                actions.dismissGuidePicker()
                                actions.connect(entry.serialNumber)
                            }) {
                                Text(listOfNotNull(entry.label.takeIf(String::isNotBlank), entry.serialNumber)
                                    .joinToString(" · "))
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = actions.dismissGuidePicker) { Text(stringResource(Res.string.cancel)) }
            }
        )
    }

    if (panel == "settings" && canSettings) {
        SharedGuideSettingsDialog(guide, actions.guide, onDismiss = { panel = "" },
            guiding = busy, exposing = exposing, canGuideControl = canGuide)
    }

    if (panel in listOf("devices", "star", "plots")) {
        AlertDialog(
            onDismissRequest = { panel = "" },
            title = {
                Text(stringResource(when (panel) {
                    "devices" -> Res.string.gw_devices
                    "star" -> Res.string.guide_star
                    else -> Res.string.gw_plot_settings
                }))
            },
            text = {
                Box(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                    when (panel) {
                        "devices" -> GuideDevicesPanel(state, actions)
                        "star" -> GuideStarPanel(
                            visuals?.profile, visuals?.measuredStar ?: visuals?.primary, raw,
                            { raw = it; actions.setRawStarView(it) }, Modifier.fillMaxWidth(), thumbnail
                        )
                        else -> GuidePlotSettings(samples, { samples = it }, pulses, { pulses = it },
                            range, { range = it }, unit)
                    }
                }
            },
            confirmButton = {
                if (canGuide && busy) {
                    TextButton(onClick = actions.guide::stopGuiding) { Text(stringResource(Res.string.gw_stop_guiding)) }
                }
                if (canGuide && exposing) {
                    TextButton(onClick = { actions.guide.setExposureRunning(false) }) {
                        Text(stringResource(Res.string.gw_stop_exposure))
                    }
                }
                TextButton(onClick = { panel = "" }) { Text(stringResource(Res.string.close)) }
            }
        )
    }

    Column(modifier.fillMaxSize()) {
        if (!canControl) {
            Text(
                state.readOnlyReason ?: stringResource(Res.string.observatory_read_only),
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        GuideWorkbench(
            connected = guide.connected,
            exposing = guide.exposing,
            exposureRequested = guide.exposureRequested,
            running = guide.running,
            calibrating = guide.calibrating,
            autoStarting = guide.autoStarting,
            writing = guide.gainBusy,
            hasStars = guide.starCount > 0,
            selected = guide.hasPrimaryStar,
            writable = canGuide,
            settingsEnabled = canSettings,
            onBack = actions.back,
            onDevices = { panel = "devices" },
            onSettings = { if (canSettings) panel = "settings" },
            setExposureRunning = actions.guide::setExposureRunning,
            autoSelect = actions.guide::autoSelectStar,
            onGuiding = { active ->
                if (active) actions.guide.startGuiding() else actions.guide.stopGuiding()
            },
            preview = { pane ->
                val preview = state.preview
                val width = visuals?.width?.takeIf { it > 0 } ?: preview?.width
                val height = visuals?.height?.takeIf { it > 0 } ?: preview?.height
                GuidePreviewFrame(width, height, displayedStatus, pane, portrait) { turns ->
                    val imageFrame = preview?.let { bitmap ->
                        val imageWidth = visuals?.width?.takeIf { it > 0 } ?: bitmap.width
                        val imageHeight = visuals?.height?.takeIf { it > 0 } ?: bitmap.height
                        GuideImageUi(bitmap, imageWidth, imageHeight, visuals?.stars.orEmpty(), visuals?.primary)
                    }
                    Box(Modifier.fillMaxSize().testTag("guide-preview")) {
                        SharedGuideImage(
                            frame = imageFrame,
                            references = visuals?.references.orEmpty(),
                            onSelect = { x, y ->
                                if (canGuide && guide.connected && !busy) {
                                    actions.guide.selectStar(x.toDouble(), y.toDouble())
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            active = canGuide && guide.connected && !busy,
                            quarterTurns = turns
                        )
                        if (imageFrame == null) {
                            GuidePreviewPlaceholder(guide.connected, Modifier.fillMaxSize())
                        }
                    }
                }
            },
            diagnostics = { plotHeight ->
                val computedRms = remember(window.points, rmsProvider) { rmsProvider(window) }
                val rms = computedRms ?: GuideRms(
                    guide.raRmsPx.toFloat(), guide.decRmsPx.toFloat(), guide.totalRmsPx.toFloat()
                )
                Column(Modifier.fillMaxWidth()) {
                    GuideStarSummary(
                        visuals?.profile, visuals?.measuredStar ?: visuals?.primary,
                        raw, { raw = it; actions.setRawStarView(it) }, thumbnail
                    ) { panel = "star" }
                    SharedGuidePlots(
                        window, factor, unit, range, pulses, plotHeight,
                        onSettings = { panel = "plots" },
                            onClear = if (canGuide) actions.guide::clearHistory else null,
                        rmsText = stringResource(
                            Res.string.gw_rms_compact,
                            formatDecimal(rms.raPx.toDouble() * factor, 2),
                            formatDecimal(rms.decPx.toDouble() * factor, 2),
                            formatDecimal(rms.totalPx.toDouble() * factor, 2),
                            unit
                        )
                    )
                }
            }
        )
    }
}

@Composable
private fun GuideDevicesPanel(state: GuideWorkspaceUi, actions: GuideWorkspaceActions) {
    val guide = state.guide
    val mount = state.mount
    val canControl = state.canControl
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(stringResource(Res.string.guide_camera))
        Text(state.guideCameraName?.takeIf(String::isNotBlank)
            ?: stringResource(if (guide.connected) Res.string.connected else Res.string.disconnected))
        Row {
            TextButton(onClick = actions::scan, enabled = canControl) {
                Text(stringResource(Res.string.scan))
            }
            when {
                guide.connected -> TextButton(onClick = actions::disconnect, enabled = canControl) {
                    Text(stringResource(Res.string.disconnect))
                }
                state.allowDirectGuideConnect || state.guideCandidates.isNotEmpty() -> TextButton(
                    onClick = { actions.connect(null) }, enabled = canControl
                ) {
                    Text(stringResource(Res.string.connect))
                }
            }
        }
        if (!guide.connected && state.guideCandidates.isNotEmpty()) {
            state.guideCandidates.forEach { candidate ->
                TextButton(
                    onClick = { actions.connect(candidate.serialNumber) },
                    enabled = canControl
                ) {
                    Text(listOfNotNull(
                        candidate.label.takeIf(String::isNotBlank), candidate.serialNumber
                    ).joinToString(" · "))
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(stringResource(Res.string.tab_mount))
        Text(stringResource(if (mount.connected) Res.string.connected else Res.string.disconnected))
        TextButton(
            onClick = { if (mount.connected) actions.mount.disconnectMount() else actions.mount.connectMount() },
            enabled = canControl && !mount.busy
        ) {
            Text(stringResource(if (mount.connected) Res.string.disconnect else Res.string.connect))
        }
    }
}

@Composable
private fun GuidePreviewPlaceholder(connected: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black)) {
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
