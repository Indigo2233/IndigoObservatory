package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.solar.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private enum class SolarSerPickTarget { SOURCE, FLAT }

@Composable
fun SharedRemoteSolarReconstruction(
    busy: Boolean,
    hardwareActive: Boolean,
    phase: String,
    progress: Float,
    message: String?,
    products: List<SolarProductFileUi>?,
    isController: Boolean,
    supportsReconstruct: Boolean,
    settings: SolarReconstructionSettings,
    updateReconstruction: ((SolarReconstructionSettings) -> SolarReconstructionSettings) -> Unit,
    selectedSourceId: String?,
    selectedSourceName: String?,
    onSelectSource: (String?, String?) -> Unit,
    filePage: ObservatoryMediaUi,
    refreshFiles: suspend () -> Unit,
    onCancel: () -> Unit,
    onReconstruct: (String, SolarReconstructionSettings, String?) -> Unit,
    downloadingFileId: String?,
    startDownload: (SolarProductFileUi) -> Unit
) {
    var pickTargetName by rememberSaveable { mutableStateOf<String?>(null) }
    val pickTarget = pickTargetName?.let { name ->
        SolarSerPickTarget.entries.firstOrNull { it.name == name }
    }
    var remoteFlatId by rememberSaveable { mutableStateOf<String?>(null) }
    var remoteFlatName by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(settings.flat.synthetic) {
        if (settings.flat.synthetic) {
            remoteFlatId = null
            remoteFlatName = null
        }
    }
    val reconstructing = busy && !hardwareActive
    val remotePhase = SolarScanPhase.entries.firstOrNull { it.name == phase } ?: SolarScanPhase.IDLE
    val canControl = isController && supportsReconstruct
    val canStart = selectedSourceId != null && !busy &&
        settings.hasRequiredDispersion && canControl && (settings.flat.synthetic || remoteFlatId != selectedSourceId)
    val status = when {
        message != null -> message
        busy -> stringResource(solarPhaseLabel(remotePhase))
        selectedSourceId == null -> stringResource(Res.string.solar_choose_ser)
        else -> null
    }
    val pickerFiles = filePage.items.filter {
        it.scope == "recordings" && it.kind.equals("SER", true) &&
            (pickTarget != SolarSerPickTarget.FLAT || it.id != selectedSourceId)
    }
    val recordingListingReady = filePage.category == ObservatoryMediaCategory.VIDEOS && filePage.loaded
    LaunchedEffect(pickTargetName) {
        if (pickTargetName != null) refreshFiles()
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        selectedSourceName ?: stringResource(Res.string.solar_scan_source),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        stringResource(Res.string.solar_remote_reconstruct_host),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    enabled = !busy,
                    onClick = { pickTargetName = SolarSerPickTarget.SOURCE.name }
                ) {
                    Text(stringResource(Res.string.solar_choose_ser))
                }
            }
            SolarNumberField(stringResource(Res.string.solar_scan_offset), settings.lineShiftPixels,
                Modifier.fillMaxWidth(), !busy) { value ->
                updateReconstruction { it.copy(lineShiftPixels = value) }
            }
            SharedReconstructionSettingsCard(
                updateReconstruction = updateReconstruction,
                settings = settings,
                busy = busy,
                remoteFlatName = remoteFlatName,
                onChooseRemoteFlat = { pickTargetName = SolarSerPickTarget.FLAT.name }
            )
            if (!settings.hasRequiredDispersion) {
                Text(
                    stringResource(Res.string.solar_reconstruct_doppler_hint),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            products?.let { outputs ->
                Text(stringResource(Res.string.solar_scan_products), style = MaterialTheme.typography.titleSmall)
                if (outputs.isEmpty()) {
                    Text(stringResource(Res.string.solar_scan_message_saved), style = MaterialTheme.typography.bodySmall)
                }
                outputs.forEach { output ->
                    val product = SolarOutputProduct.entries.firstOrNull { it.name == output.product }
                    val label = if (product != null) stringResource(sharedSolarProductLabel(product)) else output.name
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(
                            enabled = downloadingFileId == null,
                            onClick = { startDownload(output) }
                        ) {
                            Text(stringResource(
                                if (downloadingFileId == output.fileId) Res.string.media_loading
                                else Res.string.solar_scan_open_result
                            ))
                        }
                    }
                }
            }
        }
        Surface(tonalElevation = 3.dp) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LinearProgressIndicator(
                    progress = { if (reconstructing) progress.coerceIn(0f, 1f) else 0f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = if (reconstructing) MaterialTheme.colorScheme.primary else Color.Transparent,
                    trackColor = Color.Transparent
                )
                if (status != null) {
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                if (reconstructing) {
                    Button(
                        onClick = { onCancel() },
                        enabled = canControl,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(Res.string.solar_scan_stop))
                    }
                } else {
                    Button(
                        onClick = {
                            val sourceId = selectedSourceId ?: return@Button
                            val flatId = if (settings.flat.synthetic) null else remoteFlatId
                            val sanitized = settings.copy(
                                flat = settings.flat.copy(physicalSourcePath = null)
                            )
                            onReconstruct(sourceId, sanitized, flatId)
                        },
                        enabled = canStart,
                        modifier = Modifier.fillMaxWidth().testTag("solar-reconstruct-action")
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(Res.string.solar_scan_reconstruct_action))
                    }
                }
                if (!isController) {
                    Text(
                        stringResource(Res.string.solar_remote_control_required),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else if (!supportsReconstruct) {
                    Text(
                        stringResource(Res.string.remote_feature_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
    if (pickTarget != null) {
        AlertDialog(
            onDismissRequest = { pickTargetName = null },
            title = {
                Text(stringResource(
                    if (pickTarget == SolarSerPickTarget.SOURCE) Res.string.solar_choose_ser
                    else Res.string.solar_scan_physical_flat
                ))
            },
            text = {
                when {
                    filePage.loading || (!recordingListingReady && filePage.error == null) ->
                        Text(stringResource(Res.string.media_loading))
                    filePage.error != null ->
                        Text(filePage.error.orEmpty())
                    pickerFiles.isEmpty() && pickTarget == SolarSerPickTarget.SOURCE ->
                        Text(stringResource(Res.string.solar_scan_no_sources))
                    else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        if (pickTarget == SolarSerPickTarget.FLAT) {
                            item(key = "solar-flat-none") {
                                Surface(
                                    color = if (remoteFlatId == null)
                                        MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        remoteFlatId = null
                                        remoteFlatName = null
                                        pickTargetName = null
                                    }
                                ) {
                                    Text(
                                        stringResource(Res.string.solar_scan_flat_none),
                                        Modifier.padding(10.dp),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                        items(pickerFiles, key = { it.id }) { entry ->
                            val active = if (pickTarget == SolarSerPickTarget.SOURCE) {
                                entry.id == selectedSourceId
                            } else {
                                entry.id == remoteFlatId
                            }
                            Surface(
                                color = if (active)
                                    MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth().clickable {
                                    if (pickTarget == SolarSerPickTarget.SOURCE) {
                                        onSelectSource(entry.id, entry.name)
                                        if (remoteFlatId == entry.id) {
                                            remoteFlatId = null
                                            remoteFlatName = null
                                        }
                                    } else {
                                        remoteFlatId = entry.id
                                        remoteFlatName = entry.name
                                        updateReconstruction {
                                            it.copy(flat = it.flat.copy(synthetic = false))
                                        }
                                    }
                                    pickTargetName = null
                                }
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(
                                        entry.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        formatMediaSize(entry.sizeBytes),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickTargetName = null }) {
                    Text(stringResource(Res.string.close))
                }
            }
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun SharedReconstructionSettingsCard(
    settings: SolarReconstructionSettings,
    busy: Boolean,
    updateReconstruction: ((SolarReconstructionSettings) -> SolarReconstructionSettings) -> Unit,
    localFlatPicker: (@Composable () -> Unit)? = null,
    remoteFlatName: String? = null,
    onChooseRemoteFlat: (() -> Unit)? = null
) {
    val enabled = !busy
    var advanced by rememberSaveable { mutableStateOf(false) }
    var calibration by rememberSaveable { mutableStateOf(false) }
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SolarWavelengthSelector(settings.wavelengthAngstrom, enabled) { wavelength ->
                updateReconstruction { it.copy(wavelengthAngstrom = wavelength) }
            }
            Text(stringResource(Res.string.solar_scan_products), style = MaterialTheme.typography.titleMedium)
            SolarOutputProduct.entries.filter { it != SolarOutputProduct.SAMPLED_FITS }.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { product ->
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = product in settings.products, onCheckedChange = { checked ->
                                val next = if (checked) settings.products + product else settings.products - product
                                if (next.isNotEmpty()) updateReconstruction { it.copy(products = next) }
                            }, enabled = enabled)
                            Text(stringResource(sharedSolarProductLabel(product)), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (settings.products.any { it.usesClahe }) {
                SolarNumberField(
                    stringResource(Res.string.solar_reconstruct_clahe_strength),
                    settings.claheStrength.toDouble(), Modifier.fillMaxWidth(), enabled
                ) { value ->
                    if (value in 0.0..100.0) updateReconstruction {
                        it.copy(claheStrength = value.roundToInt())
                    }
                }
                Text(
                    stringResource(Res.string.solar_reconstruct_clahe_hint),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (settings.products.any { it != SolarOutputProduct.LINEAR_FITS && it != SolarOutputProduct.LINEAR_PNG }) {
                var toneMenu by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.solar_reconstruct_tone))
                    Box {
                        TextButton(enabled = enabled, onClick = { toneMenu = true }) {
                            Text(stringResource(solarToneLabel(settings.displayTone)))
                        }
                        DropdownMenu(expanded = toneMenu, onDismissRequest = { toneMenu = false }) {
                            SolarDisplayTone.entries.forEach { tone ->
                                DropdownMenuItem(text = { Text(stringResource(solarToneLabel(tone))) }, onClick = {
                                    toneMenu = false
                                    updateReconstruction { it.copy(displayTone = tone) }
                                })
                            }
                        }
                    }
                }
            }
            val doppler = SolarOutputProduct.DOPPLER_PNG in settings.products
            TextButton(onClick = { calibration = !calibration }, enabled = !doppler) {
                Text(stringResource(Res.string.solar_reconstruct_calibration))
                Text(if (calibration || doppler) " −" else " +")
            }
            if (calibration || doppler) {
                SolarNumberField(stringResource(Res.string.solar_reconstruct_dispersion),
                    settings.dispersionAngstromPerPixel, Modifier.fillMaxWidth(), enabled) { value ->
                    updateReconstruction { it.copy(dispersionAngstromPerPixel = value) }
                }
                if (doppler) {
                    SolarNumberField(stringResource(Res.string.solar_reconstruct_wing_offset),
                        settings.wingOffsetPixels, Modifier.fillMaxWidth(), enabled) { value ->
                        if (value >= 0.5) updateReconstruction { it.copy(wingOffsetPixels = value) }
                    }
                    Text(stringResource(Res.string.solar_reconstruct_doppler_hint), style = MaterialTheme.typography.bodySmall)
                }
            }
            TextButton(onClick = { advanced = !advanced }) {
                Text(stringResource(Res.string.solar_scan_correction))
                Text(if (advanced) " −" else " +")
            }
            if (advanced) {
                SolarNumberField(stringResource(Res.string.solar_scan_stretch), settings.frameStride.toDouble(),
                    Modifier.fillMaxWidth(), enabled) { value ->
                    if (value in 1.0..64.0 && value % 1.0 == 0.0) {
                        updateReconstruction { it.copy(frameStride = value.toInt()) }
                    }
                }
                SolarNumberField(stringResource(Res.string.solar_reconstruct_crop_factor), settings.cropFactor ?: 0.0,
                    Modifier.fillMaxWidth(), enabled) { value ->
                    if (value == 0.0 || value in 1.0..2.0) {
                        updateReconstruction { it.copy(cropFactor = value.takeIf { it > 0 }) }
                    }
                }
                SolarNumberField(
                    stringResource(Res.string.solar_reconstruct_rotation), settings.rotationDegrees.toDouble(),
                    Modifier.fillMaxWidth(), enabled
                ) { value ->
                    if (value in 0.0..270.0 && value % 90.0 == 0.0) {
                        updateReconstruction { it.copy(rotationDegrees = value.toInt()) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = settings.correctDisk, enabled = enabled, onCheckedChange = { checked ->
                        updateReconstruction { it.copy(correctDisk = checked) }
                    })
                    Text(stringResource(Res.string.solar_reconstruct_correct_disk))
                }
                if (SolarOutputProduct.NEGATIVE_PNG in settings.products) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = settings.invertProminences, enabled = enabled, onCheckedChange = { checked ->
                            updateReconstruction { it.copy(invertProminences = checked) }
                        })
                        Text(stringResource(Res.string.solar_reconstruct_invert_prominences))
                    }
                    SolarNumberField(stringResource(Res.string.solar_reconstruct_prominence_strength),
                        settings.prominenceStrength.toDouble(), enabled = enabled) { strength ->
                        if (strength in 1.0..100.0) updateReconstruction {
                            it.copy(prominenceStrength = strength.toInt())
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.scanCorrection.bandingAxis == SolarBandingAxis.OFF,
                        onClick = {
                            updateReconstruction {
                                it.copy(
                                    scanCorrection = it.scanCorrection.copy(
                                        bandingAxis = SolarBandingAxis.OFF,
                                        bandingWidthPixels = null
                                    )
                                )
                            }
                        },
                        label = { Text(stringResource(Res.string.solar_scan_banding_off)) },
                        enabled = enabled
                    )
                    FilterChip(
                        selected = settings.scanCorrection.bandingAxis == SolarBandingAxis.AUTO,
                        onClick = {
                            updateReconstruction {
                                it.copy(
                                    scanCorrection = it.scanCorrection.copy(
                                        bandingAxis = SolarBandingAxis.AUTO
                                    )
                                )
                            }
                        },
                        label = { Text(stringResource(Res.string.solar_scan_banding_auto)) },
                        enabled = enabled
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.scanCorrection.bandingAxis == SolarBandingAxis.VERTICAL,
                        onClick = {
                            updateReconstruction {
                                it.copy(
                                    scanCorrection = it.scanCorrection.copy(
                                        bandingAxis = SolarBandingAxis.VERTICAL
                                    )
                                )
                            }
                        },
                        label = { Text(stringResource(Res.string.solar_scan_banding_vertical)) },
                        enabled = enabled
                    )
                    FilterChip(
                        selected = settings.scanCorrection.bandingAxis == SolarBandingAxis.HORIZONTAL,
                        onClick = {
                            updateReconstruction {
                                it.copy(
                                    scanCorrection = it.scanCorrection.copy(
                                        bandingAxis = SolarBandingAxis.HORIZONTAL
                                    )
                                )
                            }
                        },
                        label = { Text(stringResource(Res.string.solar_scan_banding_horizontal)) },
                        enabled = enabled
                    )
                }
                if (settings.scanCorrection.bandingAxis != SolarBandingAxis.OFF) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = settings.scanCorrection.bandingWidthPixels != null,
                            onCheckedChange = { custom ->
                                updateReconstruction {
                                    it.copy(
                                        scanCorrection = it.scanCorrection.copy(
                                            bandingWidthPixels = if (custom) 15 else null
                                        )
                                    )
                                }
                            },
                            enabled = enabled
                        )
                        Text(stringResource(Res.string.solar_scan_banding_width_custom))
                    }
                    settings.scanCorrection.bandingWidthPixels?.let { width ->
                        SolarNumberField(
                            stringResource(Res.string.solar_scan_banding_width),
                            width.toDouble(),
                            Modifier.fillMaxWidth(),
                            enabled = enabled
                        ) { value ->
                            val pixels = value.roundToInt()
                            if (pixels in 7..51 && pixels % 2 == 1) {
                                updateReconstruction {
                                    it.copy(
                                        scanCorrection = it.scanCorrection.copy(
                                            bandingWidthPixels = pixels
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.scanCorrection.alignScanRows,
                        onCheckedChange = { checked ->
                            updateReconstruction {
                                it.copy(
                                    scanCorrection = it.scanCorrection.copy(alignScanRows = checked)
                                )
                            }
                        },
                        enabled = enabled
                    )
                    Text(stringResource(Res.string.solar_scan_align_rows))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.scanCorrection.correctPeriodicOscillation,
                        onCheckedChange = { checked ->
                            updateReconstruction {
                                it.copy(
                                    scanCorrection = it.scanCorrection.copy(
                                        correctPeriodicOscillation = checked
                                    )
                                )
                            }
                        },
                        enabled = enabled
                    )
                    Text(stringResource(Res.string.solar_scan_periodic_oscillation))
                }
                Text(
                    stringResource(Res.string.solar_scan_flat_correction),
                    style = MaterialTheme.typography.titleSmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.flat.synthetic,
                        onCheckedChange = { checked ->
                            updateReconstruction {
                                it.copy(
                                    flat = it.flat.copy(
                                        synthetic = checked,
                                        physicalSourcePath = if (checked) null else it.flat.physicalSourcePath
                                    )
                                )
                            }
                        },
                        enabled = enabled
                    )
                    Text(stringResource(Res.string.solar_scan_synthetic_flat))
                }
                if (settings.flat.synthetic) {
                    SolarNumberField(
                        stringResource(Res.string.solar_scan_synthetic_strength),
                        settings.flat.syntheticStrength.toDouble(),
                        Modifier.fillMaxWidth(),
                        enabled = enabled
                    ) { value ->
                        val strength = value.roundToInt()
                        if (strength in 1..100) {
                            updateReconstruction {
                                it.copy(flat = it.flat.copy(syntheticStrength = strength))
                            }
                        }
                    }
                }
                if (onChooseRemoteFlat != null) {
                    RemotePhysicalFlatPicker(
                        remoteFlatName = if (settings.flat.synthetic) null else remoteFlatName,
                        enabled = enabled,
                        onChoose = onChooseRemoteFlat
                    )
                } else {
                    localFlatPicker?.invoke()
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.flipHorizontal,
                        onCheckedChange = { value -> updateReconstruction {
                            it.copy(flipHorizontal = value)
                        } },
                        enabled = enabled
                    )
                    Text(stringResource(Res.string.solar_scan_flip_horizontal))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.flipVertical,
                        onCheckedChange = { value -> updateReconstruction {
                            it.copy(flipVertical = value)
                        } },
                        enabled = enabled
                    )
                    Text(stringResource(Res.string.solar_scan_flip_vertical))
                }
            }
        }
    }
}

@Composable
private fun RemotePhysicalFlatPicker(
    remoteFlatName: String?,
    enabled: Boolean,
    onChoose: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(Res.string.solar_scan_physical_flat))
            Text(
                remoteFlatName ?: stringResource(Res.string.solar_scan_flat_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        TextButton(onClick = onChoose, enabled = enabled) {
            Text(stringResource(Res.string.solar_scan_choose_flat))
        }
    }
}

// Reference wavelengths in Å, as listed in MJSol'Ex wavelength calibration.
private val solarWavelengthPresets = listOf(
    "Hα" to 6562.81,
    "Ca II K" to 3933.66,
    "Ca II H" to 3968.47,
    "Hβ" to 4861.34,
    "He I D3" to 5875.62
)

@Composable
private fun SolarWavelengthSelector(wavelength: Double, enabled: Boolean, onWavelengthChange: (Double) -> Unit) {
    val preset = solarWavelengthPresets.find { it.second == wavelength }
    var editingCustom by remember { mutableStateOf(false) }
    val custom = editingCustom || (wavelength > 0.0 && preset == null)
    var expanded by remember { mutableStateOf(false) }
    val selection = when {
        custom -> stringResource(Res.string.solar_wavelength_custom)
        preset != null -> stringResource(Res.string.solar_wavelength_preset, preset.first, formatDecimal(preset.second, 2))
        else -> stringResource(Res.string.solar_wavelength_unknown)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.solar_wavelength_reference), Modifier.weight(1f))
        Box {
            TextButton(enabled = enabled, onClick = { expanded = true }) {
                Text(selection)
            }
            DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
                solarWavelengthPresets.forEach { (line, value) ->
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.solar_wavelength_preset, line, formatDecimal(value, 2))) },
                        onClick = {
                            expanded = false
                            editingCustom = false
                            onWavelengthChange(value)
                        }
                    )
                }
                DropdownMenuItem(text = { Text(stringResource(Res.string.solar_wavelength_custom)) }, onClick = {
                    expanded = false
                    editingCustom = true
                })
                DropdownMenuItem(text = { Text(stringResource(Res.string.solar_wavelength_unknown)) }, onClick = {
                    expanded = false
                    editingCustom = false
                    onWavelengthChange(0.0)
                })
            }
        }
    }
    if (custom) {
        SolarNumberField(
            stringResource(Res.string.solar_reconstruct_wavelength), wavelength, Modifier.fillMaxWidth(), enabled
        ) { value ->
            if (value >= 0.0) onWavelengthChange(value)
        }
    }
    Text(stringResource(Res.string.solar_wavelength_hint), style = MaterialTheme.typography.bodySmall)
}

internal fun sharedSolarProductLabel(product: SolarOutputProduct): StringResource = when (product) {
    SolarOutputProduct.DISPLAY_PNG -> Res.string.solar_scan_display_png
    SolarOutputProduct.LINEAR_PNG -> Res.string.solar_scan_linear_png
    SolarOutputProduct.LINEAR_FITS -> Res.string.solar_scan_linear_fits
    SolarOutputProduct.ENHANCED_PNG -> Res.string.solar_product_enhanced
    SolarOutputProduct.NEGATIVE_PNG -> Res.string.solar_product_negative
    SolarOutputProduct.ECLIPSE_PNG -> Res.string.solar_product_eclipse
    SolarOutputProduct.HYDROGEN_PNG -> Res.string.solar_product_hydrogen
    SolarOutputProduct.CALCIUM_PNG -> Res.string.solar_product_calcium
    SolarOutputProduct.HELIUM_PNG -> Res.string.solar_product_helium
    SolarOutputProduct.DOPPLER_PNG -> Res.string.solar_product_doppler
    SolarOutputProduct.HYDROGEN_CLAHE_PNG -> Res.string.solar_product_hydrogen_clahe
    SolarOutputProduct.CALCIUM_CLAHE_PNG -> Res.string.solar_product_calcium_clahe
    SolarOutputProduct.HELIUM_CLAHE_PNG -> Res.string.solar_product_helium_clahe
    SolarOutputProduct.SAMPLED_FITS -> Res.string.solar_product_sampled_fits
}

private fun solarToneLabel(tone: SolarDisplayTone): StringResource = when (tone) {
    SolarDisplayTone.STANDARD -> Res.string.solar_tone_standard
    SolarDisplayTone.DARKER -> Res.string.solar_tone_darker
    SolarDisplayTone.BRIGHTER -> Res.string.solar_tone_brighter
}

@Composable
fun SolarNumberField(
    label: String,
    value: Double,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChange: (Double) -> Unit
) {
    var text by rememberSaveable(label) { mutableStateOf(formatNumber(value)) }
    LaunchedEffect(value) {
        val parsed = text.toDoubleOrNull()
        if (parsed == null || kotlin.math.abs(parsed - value) > 1e-9) text = formatNumber(value)
    }
    OutlinedTextField(
        value = text,
        onValueChange = { next ->
            text = next
            next.toDoubleOrNull()?.takeIf(Double::isFinite)?.let(onValueChange)
        },
        singleLine = true,
        enabled = enabled,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}

private fun formatNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString()
    else formatDecimal(value, 4).trimEnd('0').trimEnd('.')
