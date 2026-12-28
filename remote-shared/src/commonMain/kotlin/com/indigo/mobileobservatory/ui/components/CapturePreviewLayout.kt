package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.camera.ObservatoryExposureFormat
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.observatory_capture_auto_stretch
import com.indigo.mobileobservatory.remote.shared.resources.observatory_capture_exposure
import com.indigo.mobileobservatory.remote.shared.resources.observatory_capture_gain
import com.indigo.mobileobservatory.remote.shared.resources.observatory_capture_long_exposure
import com.indigo.mobileobservatory.remote.shared.resources.observatory_capture_mode_auto
import com.indigo.mobileobservatory.remote.shared.resources.observatory_capture_off
import com.indigo.mobileobservatory.remote.shared.resources.observatory_capture_settings
import com.indigo.mobileobservatory.remote.shared.resources.observatory_close
import com.indigo.mobileobservatory.remote.shared.resources.observatory_record_stop_recording
import com.indigo.mobileobservatory.remote.shared.resources.observatory_settings
import org.jetbrains.compose.resources.stringResource
import kotlin.math.ceil

/** Reposition the same preview and control nodes on rotation; do not recreate the preview view. */
@Composable
fun CapturePreviewLayout(
    portrait: Boolean,
    showControls: Boolean,
    previewAspectRatio: Float?,
    modifier: Modifier = Modifier,
    portraitPanelOpen: Boolean = false,
    preview: @Composable () -> Unit,
    quickControls: @Composable () -> Unit,
    fullControls: @Composable () -> Unit,
    landscapeCapture: (@Composable () -> Unit)? = null
) {
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier.testTag("capture-viewport")) {
        val viewportHeight = constraints.maxHeight
        Layout(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (portrait && portraitPanelOpen) Modifier.fillMaxSize()
                    else Modifier.verticalScroll(scroll, enabled = portrait)
                ),
            content = {
                Box(Modifier.fillMaxSize().testTag("capture-preview")) { preview() }
                Box(Modifier.fillMaxWidth().testTag("capture-quick-controls")) { quickControls() }
                Box(Modifier.fillMaxWidth().testTag("capture-parameter-panel")) { fullControls() }
                if (!portrait && landscapeCapture != null) {
                    Box(Modifier.fillMaxWidth().testTag("landscape-capture-dock")) { landscapeCapture() }
                }
            }
        ) { nodes, constraints ->
            val width = constraints.maxWidth
            val height = viewportHeight
            if (portrait && portraitPanelOpen) {
                val panelMaxHeight = minOf(height * 0.52f, 320.dp.toPx()).toInt().coerceAtLeast(0)
                val panel = nodes[2].measure(
                    Constraints(minWidth = width, maxWidth = width, maxHeight = panelMaxHeight)
                )
                val imageHeight = (height - panel.height).coerceAtLeast(0)
                val image = nodes[0].measure(Constraints.fixed(width, imageHeight))
                return@Layout layout(width, height) {
                    image.placeRelative(0, 0)
                    panel.placeRelative(0, imageHeight)
                }
            }
            val sideWidth = when {
                portrait -> 0
                showControls -> minOf(300.dp.roundToPx(), width / 2)
                landscapeCapture != null -> minOf(56.dp.roundToPx(), width / 2)
                else -> 0
            }
            val quick = if (portrait && showControls) nodes[1].measure(
                Constraints(minWidth = width, maxWidth = width, maxHeight = height / 2)
            ) else null
            val quickHeight = quick?.height ?: 0
            val naturalPreviewHeight = previewAspectRatio?.takeIf { it.isFinite() && it > 0 }
                ?.let { ceil(width / it.toDouble()).toInt() } ?: (height - quickHeight)
            val previewHeight = if (portrait) maxOf(naturalPreviewHeight, height - quickHeight) else height
            val image = nodes[0].measure(Constraints.fixed(width - sideWidth, previewHeight))
            val dock = nodes.getOrNull(3)?.measure(
                if (showControls) Constraints(
                    minWidth = sideWidth,
                    maxWidth = sideWidth,
                    maxHeight = maxOf(height / 2, minOf(145.dp.roundToPx(), height - 96.dp.roundToPx()))
                ) else Constraints.fixed(sideWidth, height)
            )
            val controls = if (!portrait && showControls) nodes[2].measure(
                Constraints.fixed(sideWidth, height - (dock?.height ?: 0))
            ) else null
            layout(width, if (portrait) previewHeight + quickHeight else height) {
                image.placeRelative(0, 0)
                quick?.placeRelative(0, previewHeight)
                controls?.placeRelative(width - sideWidth, 0)
                dock?.placeRelative(width - sideWidth, height - dock.height)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortraitCaptureControls(
    exposureUs: Float,
    exposureMin: Float,
    exposureMax: Float,
    gain: Float,
    capability: GainCapability?,
    gainBusy: Boolean,
    manualEnabled: Boolean,
    autoStretch: Boolean,
    settingsOpen: Boolean,
    onExposure: (Float) -> Unit,
    onGain: (Float) -> Unit,
    onStretch: (Boolean) -> Unit,
    onSettings: () -> Unit,
    recording: Boolean,
    onStopRecording: () -> Unit,
    longExposureEnabled: Boolean,
    onToggleLongExposure: () -> Unit,
    canControl: Boolean = true,
    longExposureProgress: String = "",
    safetyControls: @Composable () -> Unit = {}
) {
    var edit by rememberSaveable(canControl) { mutableStateOf<String?>(null) }
    val largeText = LocalDensity.current.fontScale > 1.35f
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CaptureParameterCell(
                stringResource(Res.string.observatory_capture_exposure),
                if (manualEnabled) ObservatoryExposureFormat.format(exposureUs)
                else stringResource(Res.string.observatory_capture_mode_auto),
                Modifier.weight(if (largeText) 1.4f else 1.12f).testTag("capture-exposure"),
                enabled = canControl && manualEnabled,
                selected = edit == "exposure"
            ) { edit = "exposure" }
            CaptureParameterCell(
                stringResource(Res.string.observatory_capture_gain),
                if (manualEnabled) gain.toString().removeSuffix(".0")
                else stringResource(Res.string.observatory_capture_mode_auto),
                Modifier.weight(1f).testTag("capture-gain"),
                enabled = canControl && manualEnabled && capability != null && !gainBusy,
                selected = edit == "gain"
            ) { edit = "gain" }
            CaptureParameterCell(
                stringResource(Res.string.observatory_capture_auto_stretch),
                stringResource(
                    if (autoStretch) Res.string.observatory_capture_mode_auto
                    else Res.string.observatory_capture_off
                ),
                Modifier.weight(1f).testTag("capture-stretch"),
                enabled = canControl,
                selected = autoStretch,
                disclosure = false
            ) { onStretch(!autoStretch) }
            TextButton(
                onClick = onSettings,
                modifier = Modifier.weight(1f).heightIn(min = 64.dp).testTag("capture-settings-open"),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 3.dp),
                colors = ButtonDefaults.textButtonColors(
                    contentColor = if (settingsOpen) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Tune, null, Modifier.size(20.dp))
                    if (largeText) QuickReadout(stringResource(Res.string.observatory_settings), MaterialTheme.typography.labelSmall)
                    else Text(stringResource(Res.string.observatory_capture_settings), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    if (canControl && edit != null) {
        ModalBottomSheet(
            onDismissRequest = { edit = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            ObservatoryPopupBackHandler { edit = null }
            Column(
                Modifier.fillMaxWidth().testTag("capture-parameter-sheet")
                    .heightIn(max = 420.dp).padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                safetyControls()
                CaptureSheetHeader(
                    stringResource(
                        if (edit == "exposure") Res.string.observatory_capture_exposure
                        else Res.string.observatory_capture_gain
                    ),
                    recording,
                    onStopRecording
                ) { edit = null }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (edit == "exposure") {
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .testTag("capture-long-exposure")
                                .toggleable(
                                    value = longExposureEnabled, enabled = canControl && manualEnabled,
                                    role = Role.Switch, onValueChange = { onToggleLongExposure() }
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                stringResource(Res.string.observatory_capture_long_exposure),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium
                            )
                            if (longExposureProgress.isNotEmpty()) {
                                Text(
                                    longExposureProgress,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.padding(end = 8.dp)
                                )
                            }
                            Switch(checked = longExposureEnabled, onCheckedChange = null, enabled = canControl && manualEnabled)
                        }
                        ExposureSlider(
                            exposureUs, exposureMin, exposureMax,
                            longExposure = longExposureEnabled,
                            enabled = canControl && manualEnabled, onExposureChange = onExposure
                        )
                    } else capability?.let {
                        GainControl(
                            capability = it, gain = gain, onGainChange = onGain,
                            enabled = canControl && manualEnabled, writeInProgress = gainBusy
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CaptureParameterCell(
    label: String,
    value: String,
    modifier: Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    disclosure: Boolean = true,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick, enabled = enabled,
        modifier = modifier.heightIn(min = 64.dp),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 3.dp),
        colors = ButtonDefaults.textButtonColors(
            contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            QuickReadout(label, MaterialTheme.typography.labelSmall, disclosure)
            QuickReadout(value, MaterialTheme.typography.labelLarge)
        }
    }
}

/** Reserve the whole cell for a value and its unit. Drop the optional hint before scaling text. */
@Composable
private fun QuickReadout(text: String, style: TextStyle, disclosure: Boolean = false) {
    val measurer = rememberTextMeasurer()
    val width = remember(text, style, measurer) { measurer.measure(text, style, maxLines = 1).size.width }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val showArrow = disclosure &&
            width + with(LocalDensity.current) { 16.dp.roundToPx() } <= constraints.maxWidth
        val scale = if (width > constraints.maxWidth) {
            (constraints.maxWidth - 2).coerceAtLeast(1).toFloat() / width
        } else 1f
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                style = style,
                fontSize = style.fontSize * scale,
                maxLines = 1,
                modifier = Modifier.width(IntrinsicSize.Max)
            )
            if (showArrow) Icon(Icons.Default.ArrowDropDown, null, Modifier.size(16.dp))
        }
    }
}

@Composable
private fun CaptureSheetHeader(title: String, recording: Boolean, onStopRecording: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (recording) {
            TextButton(onClick = onStopRecording) {
                Text(stringResource(Res.string.observatory_record_stop_recording), color = MaterialTheme.colorScheme.error)
            }
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Default.Close, stringResource(Res.string.observatory_close))
        }
    }
}

@Composable
fun CaptureControlPanelHost(
    portrait: Boolean,
    settingsOpen: Boolean,
    recording: Boolean,
    onStopRecording: () -> Unit,
    onClose: () -> Unit,
    safetyControls: @Composable () -> Unit = {},
    content: @Composable () -> Unit
) {
    if (!portrait) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 1.dp, content = content)
    } else if (settingsOpen) {
        ObservatoryPopupBackHandler { onClose() }
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("capture-settings-sheet"),
            color = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 3.dp,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
        ) {
            Column(
                Modifier.fillMaxWidth()
            ) {
                safetyControls()
                Box(Modifier.padding(horizontal = 16.dp)) {
                    CaptureSheetHeader(
                        stringResource(Res.string.observatory_capture_settings),
                        recording, onStopRecording, onClose
                    )
                }
                Box(Modifier.weight(1f, fill = false)) { content() }
            }
        }
    }
}
