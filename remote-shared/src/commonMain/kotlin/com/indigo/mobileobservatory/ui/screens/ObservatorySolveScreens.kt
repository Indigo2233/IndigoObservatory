package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.foundation.Image
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.indigo.mobileobservatory.ui.model.PolarAxisReading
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
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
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
    initialFileName: String? = null,
    onOpenFrame: ((com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame) -> Unit)? = null,
    localSlot: (@Composable () -> Unit)? = null
) {
    val plate = state.plateSolve
    val hints = plate.hints
    val focalText = rememberSaveable(hints.focalLengthMm) {
        mutableStateOf(hints.focalLengthMm?.let { formatDecimal(it, 2) }.orEmpty())
    }
    val pixelText = rememberSaveable(hints.pixelSizeUm) {
        mutableStateOf(hints.pixelSizeUm?.let(::formatPixelSizeUm).orEmpty())
    }
    var selectedSensorId by rememberSaveable(hints.pixelSizeUm) {
        mutableStateOf(
            OpticsEquipment.matchCatalogSensor(pixelSizeUm = hints.pixelSizeUm)?.id
                ?: OpticsEquipment.CUSTOM_SENSOR_ID
        )
    }
    var searchRadiusText by rememberSaveable { mutableStateOf("30.0") }
    var blindFallback by rememberSaveable { mutableStateOf(false) }
    var fileId by rememberSaveable(initialFileId) { mutableStateOf(initialFileId) }
    var fileName by rememberSaveable(initialFileId) { mutableStateOf(initialFileName) }
    var current by rememberSaveable(initialFileId) { mutableStateOf(initialFileId == null && state.camera.connected) }
    var picking by remember(state.canControl) { mutableStateOf(false) }
    val coordinates = state.mount.let { mount ->
        if (mount.raHours != null && mount.decDegrees != null && mount.connected)
            "${formatRa(mount.raHours)}  ${formatDec(mount.decDegrees)}" else null
    }
    var useHint by rememberSaveable(coordinates != null) { mutableStateOf(coordinates != null) }
    val solving = plate.status == "SOLVING" || plate.status == "CAPTURING"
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
    val canControl = state.canControl && state.capabilities.plateSolve && !solving
    if (picking && canControl) {
        val images = remember(state.media.items, state.media.loading) {
            if (state.media.loading) emptyList() else state.media.items.filter {
                it.kind.uppercase() in setOf("FITS", "FIT", "JPG", "JPEG", "PNG")
            }
        }
        HostSolvePicker(images.map { it.name }, state.media.loading, state.media.error,
            onClose = { picking = false }, onPick = { index ->
                fileId = images[index].id
                fileName = images[index].name
                current = false
                picking = false
            })
    }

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
        HostSolveSource(current, fileName, canControl,
            onChoose = {
                actions.media.load(ObservatoryMediaCategory.RECENT, "")
                picking = true
            },
            onCurrent = { current = true })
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
            HostSolveAction(
                coordinates = coordinates, useMountHint = useHint, onMountHint = { useHint = it },
                solving = solving, editable = canControl,
                enabled = canControl && searchRadius != null &&
                    (if (current) state.camera.connected else !fileId.isNullOrBlank()),
                onSolve = {
                    if (current) {
                        actions.tasks.captureAndSolveCurrentFrame(
                            focalLengthMm = focal, pixelSizeUm = pixel, blindFallback = blindFallback,
                            searchRadiusDeg = searchRadius, useMountHint = useHint && coordinates != null
                        )
                    } else fileId?.let { id ->
                        actions.tasks.solveHostFile(
                            fileId = id, focalLengthMm = focal, pixelSizeUm = pixel, blindFallback = blindFallback,
                            searchRadiusDeg = searchRadius, useMountHint = useHint && coordinates != null
                        )
                    }
                }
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

        SolveResultCard(plate)
        if (onOpenFrame != null && plate.framing != null && state.canControl && plate.status == "READY") {
            SolvedFrameAction { onOpenFrame(plate.framing) }
        }
        localSlot?.invoke()
    }
}

@Composable
fun SolvedFrameAction(open: () -> Unit) {
    Button(
        onClick = open,
        modifier = Modifier.fillMaxWidth().testTag("plate-solve-view-framing")
    ) {
        Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.solved_framing_view))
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
    onSelectPreview: (Boolean?) -> Unit,
    preview: @Composable () -> ImageBitmap?
) {
    val polar = state.polarSolve
    DisposableEffect(Unit) {
        onSelectPreview(false)
        onDispose { onSelectPreview(null) }
    }
    Column(modifier.fillMaxSize()) {
        com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader(
            title = stringResource(Res.string.observatory_tool_polar_alignment),
            onBack = actions.navigation::closePage
        )
        PolarWorkflowLayout(
            modifier = Modifier.weight(1f),
            failureVisible = polar.status == "FAILED",
            resultVisible = polar.status == "READY",
            preview = { pane ->
                Box(pane) {
                    preview()?.let {
                        Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        Text(stringResource(Res.string.polar_camera_live), style = MaterialTheme.typography.labelSmall)
                    }
                    if (polar.status == "FAILED") Text(polar.message.orEmpty(), color = MaterialTheme.colorScheme.error)
                }
            },
            controls = { pane ->
                key(state.mount.sessionId, state.mount.controlEpoch, state.canControl) {
                    PolarControls(state, actions, pane.verticalScroll(rememberScrollState()).padding(12.dp))
                }
            }
        )
    }
}

@Composable
private fun PolarControls(state: ObservatorySessionUi, actions: ObservatoryActions, modifier: Modifier) {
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
    val running = polar.workflow && polar.status in setOf(
        "CAPTURING", "MOVING", "ADJUSTING", "MEASURED", "UNSTABLE"
    )
    val busy = running || polar.status in setOf("CAPTURING", "SOLVING") || state.mount.busy
    val camera = state.camera
    var seconds by remember(camera.connected) { mutableStateOf(exposureSecondsLabel(camera.exposureUs)) }
    var samples by remember { mutableStateOf(emptyList<ObservatoryPolarSolveUi>()) }
    var pending by remember { mutableStateOf<Long?>(null) }
    // The first private snapshot may arrive after the control seat is granted.
    // Follow the Host until the observer starts editing either coordinate.
    var siteDraft by remember { mutableStateOf<Pair<String, String>?>(null) }
    val latitude = siteDraft?.first ?: state.mount.siteLatitudeDeg?.toString().orEmpty()
    val longitude = siteDraft?.second ?: state.mount.siteLongitudeDeg?.toString().orEmpty()
    val lat = latitude.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
    val lon = longitude.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
    var axis by remember(samples, lat, lon) { mutableStateOf<PolarAxisReading?>(null) }
    var autoMove by remember { mutableStateOf(false) }
    var autoRefresh by remember { mutableStateOf(false) }
    var distance by remember { mutableStateOf("10") }
    var east by remember { mutableStateOf(true) }
    var rate by remember { mutableStateOf("3") }
    var tolerance by remember { mutableStateOf("0") }
    var confirm by remember { mutableStateOf<com.indigo.mobileobservatory.ui.model.PolarWorkflowRequest?>(null) }
    var referenceFloor by remember { mutableStateOf(polar.sequence) }
    val workflowEnabled = state.capabilities.polarWorkflow && canControl
    DisposableEffect(Unit) { onDispose { actions.tasks.stopPolarWorkflow() } }
    LaunchedEffect(polar.sequence, polar.axis, polar.workflow) {
        if (workflowEnabled && polar.workflow && polar.sequence > referenceFloor) axis = polar.axis
    }
    // A stale or unrelated Host result must never fill a point on a page opened later.
    LaunchedEffect(pending, polar.sequence, polar.status) {
        val expected = pending ?: return@LaunchedEffect
        if (polar.sequence < expected || polar.status in setOf("CAPTURING", "SOLVING")) return@LaunchedEffect
        if (polar.sequence == expected && polar.status == "READY" && polar.capturedAtMs != null &&
            polar.raDeg != null && polar.decDeg != null && samples.size < 3) samples = samples + polar
        pending = null
    }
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
        if (running && canControl) {
            Button(onClick = { actions.tasks.stopPolarWorkflow(polar.sequence) }, modifier = Modifier.testTag("polar-stop")) {
                Text(stringResource(Res.string.polar_workflow_stop))
            }
            Text(when (polar.status) {
                "MOVING" -> stringResource(Res.string.polar_workflow_moving)
                "UNSTABLE" -> stringResource(Res.string.polar_workflow_unstable)
                else -> if (polar.point in 1..3) stringResource(Res.string.point_number, polar.point)
                    else stringResource(Res.string.polar_workflow_camera)
            })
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
                enabled = canControl && !busy && samples.isEmpty() && axis == null
            )
            PolarExposureControls(
                seconds = seconds, onSecondsChange = { seconds = it },
                minimumUs = camera.exposureMinUs, maximumUs = camera.exposureMaxUs,
                connected = camera.connected, busy = busy || !canControl || pending != null,
                captureEnabled = focalValue != null && pixelValue != null && samples.size < 3 && !autoMove && axis == null
            ) {
                val us = parseExposureInputUs(seconds, camera.exposureMinUs, camera.exposureMaxUs)
                if (us != null && focalValue != null && pixelValue != null) {
                    actions.tasks.capturePolarSolve(focalValue, pixelValue, us.toDouble()) {
                        if (state.capabilities.polarAxis) pending = it
                    }
                }
            }
        }
        if (state.capabilities.polarAxis && canControl) {
            if (workflowEnabled && axis == null && samples.isEmpty()) {
                PolarParameterSwitch(stringResource(Res.string.polar_auto_move), autoMove, Modifier.fillMaxWidth(),
                    enabled = !busy && pending == null) { autoMove = it }
            }
            if (!autoMove && axis == null) Text(stringResource(Res.string.polar_manual_instructions),
                style = MaterialTheme.typography.bodySmall)
            val editable = !busy && pending == null && axis == null
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ObservatoryNumberField(stringResource(Res.string.polar_site_latitude), latitude, { siteDraft = it to longitude }, Modifier.weight(1f), enabled = editable)
                ObservatoryNumberField(stringResource(Res.string.polar_site_longitude), longitude, { siteDraft = latitude to it }, Modifier.weight(1f), enabled = editable)
            }
            if (workflowEnabled && (autoMove || axis != null)) {
                val initial = axis == null
                val motor = state.mount.canHoldManualMove && state.mount.raHours != null
                if (initial) {
                    PolarParameterSwitch(stringResource(Res.string.polar_moves_east), east,
                        Modifier.fillMaxWidth(), enabled = editable) { east = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ObservatoryNumberField(stringResource(Res.string.polar_move_distance), distance,
                            { distance = it }, Modifier.weight(1f), enabled = editable)
                        ObservatoryNumberField(stringResource(Res.string.polar_move_rate), rate,
                            { rate = it }, Modifier.weight(1f), enabled = editable)
                    }
                    if (!motor && !busy) Text(stringResource(Res.string.polar_workflow_mount))
                } else Text(stringResource(Res.string.polar_workflow_adjust))
                if (!running) {
                    PolarRefreshSelector(autoRefresh) { autoRefresh = it }
                    if (autoRefresh) ObservatoryNumberField(stringResource(Res.string.polar_adjust_tolerance), tolerance,
                        { tolerance = it }, Modifier.fillMaxWidth())
                    val arcMin = if (autoRefresh) tolerance.toDoubleOrNull()?.takeIf { it in 0.0..600.0 } else 0.0
                    val degrees = distance.toDoubleOrNull()?.takeIf { it in 1.0..90.0 }
                    val speed = rate.toDoubleOrNull()?.takeIf { it in 0.1..20.0 }
                    val exposure = parseExposureInputUs(seconds, camera.exposureMinUs, camera.exposureMaxUs)
                    val reference = axis?.reference ?: 0L
                    Button(enabled = !busy && camera.connected && exposure != null && lat != null && lon != null &&
                        focalValue != null && pixelValue != null && arcMin != null &&
                        (if (initial) motor && degrees != null && speed != null else reference > 0),
                        modifier = Modifier.testTag("polar-workflow-start"), onClick = {
                            val request = com.indigo.mobileobservatory.ui.model.PolarWorkflowRequest(
                                reference, autoRefresh, arcMin ?: return@Button, exposure?.toDouble() ?: return@Button,
                                focalValue ?: return@Button, pixelValue ?: return@Button, lat ?: return@Button,
                                lon ?: return@Button, degrees ?: 0.0, east, speed ?: 0.0
                            )
                            if (initial) confirm = request else actions.tasks.startPolarWorkflow(request)
                        }) {
                        Text(stringResource(when {
                            initial -> Res.string.polar_start_auto
                            autoRefresh -> Res.string.polar_refresh_start
                            else -> Res.string.polar_refresh_once
                        }))
                    }
                }
                confirm?.let { request ->
                    androidx.compose.material3.AlertDialog(onDismissRequest = { confirm = null },
                        text = { Text(stringResource(Res.string.polar_confirm_motion, distance)) },
                        confirmButton = {
                            Button(enabled = motor && !busy && camera.connected, onClick = {
                                confirm = null
                                actions.tasks.startPolarWorkflow(request)
                            }) { Text(stringResource(Res.string.polar_start_auto)) }
                        }, dismissButton = {
                            TextButton(onClick = { confirm = null }) { Text(stringResource(Res.string.polar_not_now)) }
                        })
                }
                if (polar.status == "ALIGNED" && axis != null) Text(stringResource(Res.string.polar_workflow_aligned))
            }
            samples.forEachIndexed { index, point ->
                PolarMeasurementFrame(index) {
                    Text("RA ${formatRa(requireNotNull(point.raDeg) / 15.0)}  Dec ${formatDec(requireNotNull(point.decDeg))}")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!autoMove && axis == null) Button(enabled = samples.size == 3 && lat != null && lon != null && !busy, onClick = {
                    if (lat != null && lon != null) {
                        actions.tasks.calculatePolarAxis(samples.map { it.sequence }, lat, lon) { axis = it }
                    }
                }) { Text(stringResource(Res.string.calculate)) }
                TextButton(enabled = (samples.isNotEmpty() || axis != null) && !busy && pending == null, onClick = {
                    referenceFloor = polar.sequence
                    axis = null
                    samples = emptyList()
                }) { Text(stringResource(Res.string.polar_axis_reset)) }
            }
            axis?.let {
                ObservatoryCard(title = stringResource(Res.string.result)) {
                    PolarResultRow(stringResource(Res.string.axis_azimuth), "${formatDecimal(it.axisAzimuth, 4)}°")
                    PolarResultRow(stringResource(Res.string.axis_altitude), "${formatDecimal(it.axisAltitude, 4)}°")
                    PolarResultRow(stringResource(Res.string.altitude), "${formatDecimal(it.altitudeError, 4)}°")
                    PolarResultRow(stringResource(Res.string.azimuth), "${formatDecimal(it.azimuthError, 4)}°")
                    PolarResultRow(stringResource(Res.string.total), "${formatDecimal(it.totalError, 4)}°")
                    if (it.spreadLarge || it.errorLarge) Text(stringResource(Res.string.polar_quality_warning),
                        color = MaterialTheme.colorScheme.error)
                }
            }
        }
        PolarResultCard(polar)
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

