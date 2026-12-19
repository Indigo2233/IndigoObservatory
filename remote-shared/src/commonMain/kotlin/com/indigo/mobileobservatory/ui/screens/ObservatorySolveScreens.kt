package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.astro.OpticsEquipment
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryMetric
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryNumberField
import com.indigo.mobileobservatory.ui.components.ObservatorySectionHeader
import com.indigo.mobileobservatory.ui.components.ObservatoryTextField
import com.indigo.mobileobservatory.ui.components.ObservatoryToggleRow
import com.indigo.mobileobservatory.ui.components.formatDec
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.components.formatRa
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryPlateSolveUi
import com.indigo.mobileobservatory.ui.model.ObservatoryPolarSolveUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatorySolveHintsUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryPlateSolveScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    initialFileId: String? = null,
    localSlot: (@Composable () -> Unit)? = null
) {
    val plate = state.plateSolve
    val hints = plate.hints
    val focalText = remember(hints.focalLengthMm) {
        mutableStateOf(hints.focalLengthMm?.let { formatDecimal(it, 2) }.orEmpty())
    }
    val pixelText = remember(hints.pixelSizeUm) {
        mutableStateOf(hints.pixelSizeUm?.let(::formatPixelSizeUm).orEmpty())
    }
    var selectedSensorId by remember(hints.pixelSizeUm) {
        mutableStateOf(
            OpticsEquipment.matchCatalogSensor(pixelSizeUm = hints.pixelSizeUm)?.id
                ?: OpticsEquipment.CUSTOM_SENSOR_ID
        )
    }
    var searchRadiusText by remember { mutableStateOf("30.0") }
    var blindFallback by remember { mutableStateOf(false) }
    var fileId by remember(initialFileId) { mutableStateOf(initialFileId.orEmpty()) }
    val focal = focalText.value.toDoubleOrNull()?.takeIf { it > 0.0 }
    val pixel = pixelText.value.toDoubleOrNull()?.takeIf { it > 0.0 }
    val selectedSensor = OpticsEquipment.defaultSensors.firstOrNull { it.id == selectedSensorId }
    val computedFov = if (
        focal != null && selectedSensor != null &&
        selectedSensor.id != OpticsEquipment.CUSTOM_SENSOR_ID
    ) {
        OpticsEquipment.computeSensor(focal, selectedSensor).rectHeightDeg
    } else null
    val searchRadius = searchRadiusText.toDoubleOrNull()?.takeIf { it in 1.0..180.0 }
    val canControl = state.canControl && state.capabilities.plateSolve

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!state.canControl) {
            ObservatoryNotice(
                title = stringResource(Res.string.observatory_read_only),
                body = state.control.reason ?: stringResource(Res.string.observatory_read_only),
                tone = NoticeTone.WARNING
            )
        }
        ObservatoryCard(title = stringResource(Res.string.observatory_solve_optics)) {
            SolveOpticsFields(
                focalLengthText = focalText.value,
                onFocalLengthChange = { focalText.value = it },
                selectedSensorId = selectedSensorId,
                onSensorSelected = { sensor ->
                    selectedSensorId = sensor.id
                    pixelText.value = formatPixelSizeUm(sensor.pixelSizeUm)
                },
                pixelSizeText = pixelText.value,
                onPixelSizeChange = { pixelText.value = it },
                sensors = OpticsEquipment.defaultSensors,
                computedFovHeightDeg = computedFov,
                enabled = canControl
            )
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_solve_radius),
                value = searchRadiusText,
                onValueChange = { searchRadiusText = it },
                enabled = canControl,
                modifier = Modifier.fillMaxWidth()
            )
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_solve_blind),
                checked = blindFallback,
                onCheckedChange = { blindFallback = it },
                enabled = canControl
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_solve_current),
                onClick = {
                    actions.tasks.captureAndSolveCurrentFrame(
                        focalLengthMm = focal,
                        pixelSizeUm = pixel,
                        blindFallback = blindFallback,
                        searchRadiusDeg = searchRadius
                    )
                },
                enabled = canControl && state.camera.connected && searchRadius != null,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.fillMaxWidth().testTag("solve-current")
            )
        }

        if (hints.width > 0 && hints.height > 0) {
            ObservatoryCard(title = stringResource(Res.string.observatory_equipment_device_info)) {
                ObservatoryItemLine(
                    stringResource(Res.string.observatory_capture_roi),
                    "${hints.width} × ${hints.height} · Bin ${hints.binning}"
                )
                hints.instrumentName?.takeIf(String::isNotBlank)?.let {
                    ObservatoryItemLine(stringResource(Res.string.observatory_equipment_optical_path), it)
                }
            }
        }

        ObservatoryCard(title = stringResource(Res.string.observatory_solve_host_file)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryTextField(
                    label = stringResource(Res.string.observatory_solve_file_id),
                    value = fileId,
                    onValueChange = { fileId = it },
                    enabled = canControl,
                    modifier = Modifier.weight(1f).testTag("solve-file-id")
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_start),
                    onClick = {
                        val id = fileId.trim()
                        if (id.isNotEmpty()) {
                            actions.tasks.solveHostFile(
                                fileId = id,
                                focalLengthMm = focal,
                                pixelSizeUm = pixel,
                                blindFallback = blindFallback,
                                searchRadiusDeg = searchRadius
                            )
                        }
                    },
                    enabled = canControl && fileId.isNotBlank() && searchRadius != null,
                    tone = ObservatoryButtonTone.PRIMARY,
                    modifier = Modifier.weight(1f)
                )
            }
            val candidates = state.media.items.filter {
                it.kind.equals("FITS", true) || it.kind.equals("FIT", true) ||
                    it.kind.equals("JPG", true) || it.kind.equals("PNG", true)
            }.take(8)
            if (candidates.isNotEmpty()) {
                ObservatorySectionHeader(stringResource(Res.string.observatory_solve_files))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    candidates.forEach { item ->
                        ObservatoryActionButton(
                            text = item.name,
                            onClick = {
                                actions.tasks.solveHostFile(
                                    fileId = item.id,
                                    focalLengthMm = focal,
                                    pixelSizeUm = pixel,
                                    blindFallback = blindFallback,
                                    searchRadiusDeg = searchRadius
                                )
                            },
                            enabled = canControl && searchRadius != null
                        )
                    }
                }
            }
        }

        SolveResultCard(plate)
        localSlot?.invoke()
    }
}

@Composable
internal fun SolveResultCard(plate: ObservatoryPlateSolveUi) {
    ObservatoryCard(
        title = stringResource(Res.string.observatory_solve_result),
        subtitle = plate.status
    ) {
        ObservatoryItemLine(
            stringResource(Res.string.observatory_solve_status),
            plate.status + (plate.message?.takeIf(String::isNotBlank)?.let { " · $it" } ?: ""),
            valueColor = if (plate.status.equals("READY", true)) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface
        )
        if (plate.matchedStars <= 0 && plate.status.equals("IDLE", true)) {
            Text(
                stringResource(Res.string.observatory_solve_no_result),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@ObservatoryCard
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_solve_stars),
                value = plate.matchedStars.toString(),
                modifier = Modifier.weight(1f)
            )
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_solve_elapsed),
                value = "${plate.elapsedMs} ms",
                modifier = Modifier.weight(1f)
            )
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_solve_confidence),
                value = plate.confidence?.let { "${formatDecimal(it * 100.0, 0)}%" } ?: "--",
                modifier = Modifier.weight(1f)
            )
        }
        val ra = plate.raHms ?: plate.raDeg?.let { formatRa(it / 15.0) }
        val dec = plate.decDms ?: plate.decDeg?.let(::formatDec)
        if (ra != null || dec != null) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_center),
                listOfNotNull(ra, dec).joinToString("  ")
            )
        }
        if (plate.fovWidthDeg != null || plate.fovHeightDeg != null) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_field),
                "${plate.fovWidthDeg?.let { formatDecimal(it, 3) } ?: "--"}° × " +
                    "${plate.fovHeightDeg?.let { formatDecimal(it, 3) } ?: "--"}°"
            )
        }
        plate.rotationDeg?.let {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_rotation),
                "${formatDecimal(it, 2)}°"
            )
        }
        plate.arcsecPerPixel?.let {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_scale),
                "${formatDecimal(it, 2)}″/px"
            )
        }
        plate.rmsResidualDeg?.let {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_residual),
                "${formatDecimal(it * 3600.0, 2)}″"
            )
        }
        plate.measuredFocalLengthMm?.let {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_measured_focal),
                "${formatDecimal(it, 2)} mm"
            )
        }
    }
}

@Composable
fun ObservatoryPolarSolveScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    detailSlot: (@Composable () -> Unit)? = null
) {
    val polar = state.polarSolve
    val hints = state.plateSolve.hints
    val focal = remember(hints.focalLengthMm) {
        mutableStateOf(hints.focalLengthMm?.let { formatDecimal(it, 2) }.orEmpty())
    }
    val pixel = remember(hints.pixelSizeUm) {
        mutableStateOf(hints.pixelSizeUm?.let(::formatPixelSizeUm).orEmpty())
    }
    var selectedSensorId by remember(hints.pixelSizeUm) {
        mutableStateOf(
            OpticsEquipment.matchCatalogSensor(pixelSizeUm = hints.pixelSizeUm)?.id
                ?: OpticsEquipment.CUSTOM_SENSOR_ID
        )
    }
    val focalValue = focal.value.toDoubleOrNull()?.takeIf { it > 0.0 }
    val pixelValue = pixel.value.toDoubleOrNull()?.takeIf { it > 0.0 }
    val selectedSensor = OpticsEquipment.defaultSensors.firstOrNull { it.id == selectedSensorId }
    val computedFov = if (
        focalValue != null && selectedSensor != null &&
        selectedSensor.id != OpticsEquipment.CUSTOM_SENSOR_ID
    ) {
        OpticsEquipment.computeSensor(focalValue, selectedSensor).rectHeightDeg
    } else null
    val canControl = state.canControl && state.capabilities.polarSolve
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!state.canControl) {
            ObservatoryNotice(
                title = stringResource(Res.string.observatory_read_only),
                body = state.control.reason ?: stringResource(Res.string.observatory_read_only),
                tone = NoticeTone.WARNING
            )
        }
        ObservatoryCard(title = stringResource(Res.string.observatory_solve_optics)) {
            SolveOpticsFields(
                focalLengthText = focal.value,
                onFocalLengthChange = { focal.value = it },
                selectedSensorId = selectedSensorId,
                onSensorSelected = { sensor ->
                    selectedSensorId = sensor.id
                    pixel.value = formatPixelSizeUm(sensor.pixelSizeUm)
                },
                pixelSizeText = pixel.value,
                onPixelSizeChange = { pixel.value = it },
                sensors = OpticsEquipment.defaultSensors,
                computedFovHeightDeg = computedFov,
                enabled = canControl
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_polar_capture),
                onClick = {
                    if (focalValue != null && pixelValue != null) {
                        actions.tasks.capturePolarSolve(focalValue, pixelValue)
                    }
                },
                enabled = canControl && state.camera.connected && focalValue != null && pixelValue != null,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.fillMaxWidth().testTag("polar-capture-solve")
            )
        }
        PolarResultCard(polar)
        detailSlot?.invoke()
    }
}

@Composable
private fun PolarResultCard(polar: ObservatoryPolarSolveUi) {
    ObservatoryCard(
        title = stringResource(Res.string.observatory_polar_result),
        subtitle = polar.status
    ) {
        ObservatoryItemLine(
            stringResource(Res.string.observatory_polar_status),
            polar.status + (polar.message?.takeIf(String::isNotBlank)?.let { " · $it" } ?: ""),
            valueColor = if (polar.status.equals("READY", true)) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface
        )
        if (polar.matchedStars <= 0 && polar.status.equals("IDLE", true)) {
            Text(
                stringResource(Res.string.observatory_solve_no_result),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@ObservatoryCard
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_solve_stars),
                value = polar.matchedStars.toString(),
                modifier = Modifier.weight(1f)
            )
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_solve_elapsed),
                value = "${polar.elapsedMs} ms",
                modifier = Modifier.weight(1f)
            )
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_solve_confidence),
                value = polar.confidence?.let { "${formatDecimal(it * 100.0, 0)}%" } ?: "--",
                modifier = Modifier.weight(1f)
            )
        }
        if (polar.raDeg != null || polar.decDeg != null) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_center),
                listOfNotNull(
                    polar.raDeg?.let { formatRa(it / 15.0) },
                    polar.decDeg?.let(::formatDec)
                ).joinToString("  ")
            )
        }
        if (polar.fovWidthDeg != null || polar.fovHeightDeg != null) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_field),
                "${polar.fovWidthDeg?.let { formatDecimal(it, 3) } ?: "--"}° × " +
                    "${polar.fovHeightDeg?.let { formatDecimal(it, 3) } ?: "--"}°"
            )
        }
        polar.arcsecPerPixel?.let {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_scale),
                "${formatDecimal(it, 2)}″/px"
            )
        }
        polar.rmsResidualDeg?.let {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_residual),
                "${formatDecimal(it * 3600.0, 2)}″"
            )
        }
        polar.rotationDeg?.let {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solve_rotation),
                "${formatDecimal(it, 2)}°"
            )
        }
    }
}

