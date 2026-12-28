package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.solar.SolarProductFileUi
import com.indigo.mobileobservatory.solar.SolarReconstructionSettings
import com.indigo.mobileobservatory.solar.SolarRunUi
import com.indigo.mobileobservatory.solar.SolarScanPhase
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** A selectable source as presented by the current session. Local paths never enter Host commands. */
data class SolarSourceOptionUi(
    val id: String,
    val name: String,
    val detail: String = ""
)

data class SolarLineSelectionUi(val column: Int, val row: Int)

data class SolarAnalysisUi(
    val traceRows: List<Double>,
    val confidence: Double,
    val lineDepth: Double,
    val validColumns: Int
)

/**
 * State for the one reconstruction page. Android local binds Rust preview/analysis and the
 * local repository; remote sessions bind Host files and commands to the same fields.
 */
data class SolarReconstructionUi(
    val busy: Boolean = false,
    val progress: Float = 0f,
    val phase: String = "IDLE",
    val message: String? = null,
    val sources: List<SolarSourceOptionUi> = emptyList(),
    val sourcesLoading: Boolean = false,
    val sourcesError: String? = null,
    val selectedSourceId: String? = null,
    val selectedSourceName: String? = null,
    val selectedSourceBusy: Boolean = false,
    val preview: ImageBitmap? = null,
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val analysis: SolarAnalysisUi? = null,
    val settings: SolarReconstructionSettings = SolarReconstructionSettings(),
    val results: List<SolarRunUi>? = null,
    val downloadingFileId: String? = null,
    val selectedFlatId: String? = null,
    val physicalFlatName: String? = null,
    val canControl: Boolean = true,
    val supportsReconstruct: Boolean = true,
    val requiresPreview: Boolean = true,
    val supportsAnalysis: Boolean = true
)

interface SolarReconstructionActions {
    fun refreshSources()
    fun selectSource(source: SolarSourceOptionUi)
    fun analyze(seed: SolarLineSelectionUi? = null)
    fun updateSettings(transform: (SolarReconstructionSettings) -> SolarReconstructionSettings)
    fun selectPhysicalFlat(source: SolarSourceOptionUi?)
    fun reconstruct()
    fun cancel()
    fun openProduct(product: SolarProductFileUi)
}

private enum class SolarReconstructionPanel { SOURCE, OPTIONS, RESULT, STATUS }

@Composable
fun SolarReconstructionHost(
    ui: SolarReconstructionUi,
    actions: SolarReconstructionActions,
    modifier: Modifier = Modifier
) {
    val selectedBusy = ui.selectedSourceBusy
    val canAnalyze = ui.supportsAnalysis && ui.canControl && !ui.busy && !selectedBusy &&
        ui.selectedSourceId != null && ui.preview != null
    val hasRequiredPreview = ui.preview != null || !ui.requiresPreview
    val canReconstruct = ui.canControl && ui.supportsReconstruct && !ui.busy && !selectedBusy &&
        ui.selectedSourceId != null && ui.settings.hasRequiredDispersion && hasRequiredPreview &&
        (ui.settings.flat.synthetic || ui.selectedFlatId == null || ui.selectedFlatId != ui.selectedSourceId)
    val phase = SolarScanPhase.entries.firstOrNull { it.name == ui.phase } ?: SolarScanPhase.IDLE
    val status = when {
        selectedBusy -> stringResource(Res.string.solar_scan_source_busy)
        ui.busy -> stringResource(solarPhaseLabel(phase))
        !ui.message.isNullOrBlank() -> ui.message
        ui.selectedSourceId == null -> stringResource(Res.string.solar_spectrum_placeholder)
        ui.requiresPreview && ui.preview == null -> stringResource(Res.string.solar_spectrum_unavailable)
        !ui.settings.hasRequiredDispersion -> stringResource(Res.string.solar_reconstruct_doppler_hint)
        else -> null
    }
    val openResult = ui.results?.any { run -> run.legs.any { it.files.isNotEmpty() } } == true
    var panel by rememberSaveable { mutableStateOf<SolarReconstructionPanel?>(null) }
    val formScroll = rememberScrollState()
    val controls: @Composable (Modifier, Boolean) -> Unit = { modifier, showPreview ->
        Column(modifier) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(formScroll).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        ui.selectedSourceName ?: stringResource(Res.string.solar_scan_source),
                        modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    TextButton(enabled = !ui.busy, onClick = {
                        panel = SolarReconstructionPanel.SOURCE
                        actions.refreshSources()
                    }) { Text(stringResource(Res.string.solar_choose_ser)) }
                }
                if (showPreview) {
                    SolarSpectrumPreview(
                        ui = ui,
                        enabled = canAnalyze,
                        onSelect = { actions.analyze(it) }
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(Res.string.solar_reconstruct_pick_line),
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(enabled = canAnalyze, onClick = { actions.analyze(null) }) {
                        Text(stringResource(Res.string.solar_reconstruct_reset_line))
                    }
                }
                SolarNumberField(
                    stringResource(Res.string.solar_scan_offset),
                    ui.settings.lineShiftPixels,
                    Modifier.fillMaxWidth(),
                    ui.canControl && !ui.busy && !selectedBusy
                ) { value -> actions.updateSettings { it.copy(lineShiftPixels = value) } }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = !ui.busy, onClick = {
                        panel = SolarReconstructionPanel.OPTIONS
                        actions.refreshSources()
                    }) { Text(stringResource(Res.string.solar_reconstruction_options)) }
                    TextButton(enabled = openResult, onClick = { panel = SolarReconstructionPanel.RESULT }) {
                        Text(stringResource(Res.string.solar_scan_open_result))
                    }
                }
                Text(
                    stringResource(Res.string.solar_scan_manual_keeps_source),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    LinearProgressIndicator(
                        progress = { if (ui.busy) ui.progress.coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = if (ui.busy) MaterialTheme.colorScheme.primary else Color.Transparent,
                        trackColor = Color.Transparent
                    )
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            status.orEmpty(),
                            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall
                        )
                        TextButton(enabled = status != null || ui.analysis != null, onClick = {
                            panel = SolarReconstructionPanel.STATUS
                        }) { Text(stringResource(Res.string.solar_reconstruction_status)) }
                    }
                    ObservatoryPrimaryButton(
                        onClick = { if (ui.busy) actions.cancel() else actions.reconstruct() },
                        enabled = if (ui.busy) ui.canControl else canReconstruct,
                        modifier = Modifier.fillMaxWidth().testTag("solar-reconstruct-action")
                    ) {
                        Icon(if (ui.busy) Icons.Default.Stop else Icons.Default.Image, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(if (ui.busy) Res.string.solar_scan_stop
                            else Res.string.solar_scan_reconstruct_action))
                    }
                }
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (maxWidth >= 440.dp && maxHeight < 320.dp) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SolarSpectrumPreview(
                    ui = ui,
                    enabled = canAnalyze,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onSelect = { actions.analyze(it) }
                )
                controls(Modifier.weight(1f).fillMaxHeight(), false)
            }
        } else {
            controls(Modifier.fillMaxSize(), true)
        }
    }
    when (panel) {
        SolarReconstructionPanel.SOURCE -> SharedSolarSourceDialog(
            ui = ui,
            onDismiss = { panel = null },
            onSelect = {
                actions.selectSource(it)
                panel = null
            }
        )
        SolarReconstructionPanel.OPTIONS -> Dialog(
            onDismissRequest = { panel = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(.94f).height(560.dp)
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(Res.string.solar_reconstruction_options),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium
                        )
                        TextButton(onClick = { panel = null }) { Text(stringResource(Res.string.close)) }
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(8.dp)) {
                        SharedReconstructionSettingsCard(
                            settings = ui.settings,
                            busy = ui.busy || !ui.canControl,
                            updateReconstruction = actions::updateSettings,
                            localFlatPicker = {
                                SolarFlatPicker(ui, actions)
                            }
                        )
                    }
                }
            }
        }
        SolarReconstructionPanel.RESULT -> ui.results?.let { records ->
            SharedSolarResultsDialog(records, { panel = null }) { product ->
                panel = null
                actions.openProduct(product)
            }
        }
        SolarReconstructionPanel.STATUS -> AlertDialog(
            onDismissRequest = { panel = null },
            title = { Text(stringResource(Res.string.solar_reconstruction_status)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    status?.let { Text(it) }
                    ui.analysis?.let { analysis ->
                        Text("${stringResource(Res.string.solar_scan_confidence)} · ${formatSolarDecimal(analysis.confidence * 100)}%")
                        Text("${stringResource(Res.string.solar_scan_line_depth)} · ${formatSolarDecimal(analysis.lineDepth * 100)}%")
                        Text("${stringResource(Res.string.solar_scan_valid_columns)} · ${analysis.validColumns}")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { panel = null }) { Text(stringResource(Res.string.close)) }
            }
        )
        null -> Unit
    }
}

private fun formatSolarDecimal(value: Double): String {
    val rounded = (value * 10.0).roundToInt() / 10.0
    return if (rounded == rounded.toInt().toDouble()) "${rounded.toInt()}.0" else rounded.toString()
}

@Composable
private fun SolarFlatPicker(ui: SolarReconstructionUi, actions: SolarReconstructionActions) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(Res.string.solar_scan_physical_flat))
            Text(
                ui.physicalFlatName ?: stringResource(Res.string.solar_scan_flat_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box {
            TextButton(
                onClick = {
                    expanded = true
                    actions.refreshSources()
                },
                enabled = ui.canControl && !ui.busy && !ui.settings.flat.synthetic
            ) { Text(stringResource(Res.string.solar_scan_choose_flat)) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.solar_scan_flat_none)) },
                    onClick = {
                        expanded = false
                        actions.selectPhysicalFlat(null)
                    }
                )
                ui.sources.filter { it.id != ui.selectedSourceId }.forEach { source ->
                    DropdownMenuItem(
                        text = { Text(source.name) },
                        onClick = {
                            expanded = false
                            actions.selectPhysicalFlat(source)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SharedSolarSourceDialog(
    ui: SolarReconstructionUi,
    onDismiss: () -> Unit,
    onSelect: (SolarSourceOptionUi) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.solar_choose_ser)) },
        text = {
            when {
                ui.sourcesLoading && ui.sources.isEmpty() -> Text(stringResource(Res.string.media_loading))
                !ui.sourcesError.isNullOrBlank() -> Text(ui.sourcesError, color = MaterialTheme.colorScheme.error)
                ui.sources.isEmpty() -> Text(stringResource(Res.string.solar_scan_no_sources))
                else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(ui.sources, key = { it.id }) { option ->
                        val active = option.id == ui.selectedSourceId
                        Surface(
                            color = if (active) MaterialTheme.colorScheme.secondaryContainer
                            else Color.Transparent,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth().clickable { onSelect(option) }
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text(
                                    option.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (option.detail.isNotBlank()) Text(
                                    option.detail,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.close)) }
        }
    )
}

@Composable
fun SolarSpectrumPreview(
    ui: SolarReconstructionUi,
    enabled: Boolean,
    modifier: Modifier = Modifier.fillMaxWidth().height(174.dp),
    onSelect: (SolarLineSelectionUi) -> Unit
) {
    val bitmap = ui.preview
    val width = ui.sourceWidth.takeIf { it > 0 } ?: bitmap?.width ?: 1
    val height = ui.sourceHeight.takeIf { it > 0 } ?: bitmap?.height ?: 1
    val source = ui.selectedSourceId
    var zoom by rememberSaveable(source, width, height) { mutableStateOf(1f) }
    var panX by rememberSaveable(source, width, height) { mutableStateOf(0f) }
    var panY by rememberSaveable(source, width, height) { mutableStateOf(0f) }
    val select by rememberUpdatedState(onSelect)

    Box(
        modifier.clipToBounds().background(Color.Black)
            .testTag("solar-spectrum-preview")
            .semantics { stateDescription = "${(zoom * 100).roundToInt()}%" }
    ) {
        if (bitmap == null) {
            Text(
                stringResource(when {
                    ui.busy -> solarPhaseLabel(
                        SolarScanPhase.entries.firstOrNull { it.name == ui.phase } ?: SolarScanPhase.IDLE
                    )
                    !ui.selectedSourceId.isNullOrBlank() -> Res.string.solar_spectrum_unavailable
                    else -> Res.string.solar_spectrum_placeholder
                }),
                Modifier.align(Alignment.Center).padding(horizontal = 12.dp),
                color = Color.White
            )
        } else {
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(enabled, source, width, height) {
                        if (enabled) detectTapGestures { point ->
                            solarWorkflowSourceAt(
                                point, size, zoom, Offset(panX, panY), width, height
                            )?.let(select)
                        }
                    }
                    .pointerInput(source, width, height) {
                        detectTransformGestures { centroid, drag, magnification, _ ->
                            val nextZoom = (zoom * magnification).coerceIn(1f, 10f)
                            val anchor = centroid - Offset(size.width / 2f, size.height / 2f)
                            val nextPan = anchor + (Offset(panX, panY) - anchor) *
                                (nextZoom / zoom) + drag
                            val maxX = size.width * (nextZoom - 1f) / 2f
                            val maxY = size.height * (nextZoom - 1f) / 2f
                            zoom = nextZoom
                            panX = nextPan.x.coerceIn(-maxX, maxX)
                            panY = nextPan.y.coerceIn(-maxY, maxY)
                        }
                    }
            ) {
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = panX
                        translationY = panY
                    }
                ) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = stringResource(Res.string.solar_reconstruct_spectrum),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.FillBounds
                    )
                    val primary = MaterialTheme.colorScheme.primary
                    val secondary = MaterialTheme.colorScheme.tertiary
                    ui.analysis?.traceRows?.takeIf { it.isNotEmpty() }?.let { rows ->
                        Canvas(Modifier.fillMaxSize()) {
                            fun tracePath(offset: Double): Path = Path().apply {
                                rows.forEachIndexed { column, row ->
                                    val px = (column + 0.5f) / width * size.width
                                    val py = ((row + offset + 0.5) / height * size.height).toFloat()
                                    if (column == 0) moveTo(px, py) else lineTo(px, py)
                                }
                            }
                            drawPath(tracePath(0.0), primary, style = Stroke(width = 2.5f / zoom))
                            val offset = ui.settings.lineShiftPixels
                            if (offset != 0.0) {
                                drawPath(tracePath(offset), secondary, style = Stroke(width = 2.5f / zoom))
                            }
                        }
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
            FilledTonalIconButton(
                enabled = bitmap != null,
                onClick = {
                    zoom = 1f
                    panX = 0f
                    panY = 0f
                }
            ) {
                Icon(
                    Icons.Default.FitScreen,
                    contentDescription = stringResource(Res.string.fit_to_view)
                )
            }
        }
    }
}

fun solarWorkflowSourceAt(
    point: Offset,
    viewport: IntSize,
    zoom: Float,
    pan: Offset,
    width: Int,
    height: Int
): SolarLineSelectionUi? {
    if (viewport.width <= 0 || viewport.height <= 0) return null
    val center = Offset(viewport.width / 2f, viewport.height / 2f)
    val local = (point - center - pan) / zoom + center
    if (local.x < 0f || local.x >= viewport.width || local.y < 0f || local.y >= viewport.height) return null
    return SolarLineSelectionUi(
        (local.x * width / viewport.width).toInt(),
        (local.y * height / viewport.height).toInt()
    )
}

internal fun formatSolarFileSize(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> formatSolarOneDecimal(bytes / 1_073_741_824.0) + " GiB"
    bytes >= 1_048_576L -> formatSolarOneDecimal(bytes / 1_048_576.0) + " MiB"
    bytes >= 1024L -> formatSolarOneDecimal(bytes / 1024.0) + " KiB"
    else -> "$bytes B"
}

private fun formatSolarOneDecimal(value: Double): String {
    val rounded = ((value * 10.0).roundToInt()) / 10.0
    return if (rounded == rounded.toInt().toDouble()) "${rounded.toInt()}.0" else rounded.toString()
}
