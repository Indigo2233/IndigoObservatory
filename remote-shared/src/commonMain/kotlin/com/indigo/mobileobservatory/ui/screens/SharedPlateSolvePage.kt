package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryMetric
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.components.formatDecimal
import org.jetbrains.compose.resources.stringResource

/** One business page for local image solving and Host-backed remote solving. */
@Composable
fun SharedPlateSolvePage(
    state: PlateSolvePageUi,
    actions: PlateSolvePageActions,
    modifier: Modifier = Modifier,
    localSlot: (@Composable () -> Unit)? = null
) {
    val title = stringResource(
        if (state.title == PlateSolvePageTitle.CURRENT_FRAME) Res.string.plate_solve_current_frame
        else Res.string.plate_solve
    )
    Column(
        modifier = if (state.embedded) modifier.fillMaxWidth() else modifier.fillMaxSize(),
        verticalArrangement = if (state.embedded) Arrangement.spacedBy(12.dp) else Arrangement.Top
    ) {
        if (!state.embedded) {
            ObservatorySubpageHeader(
                title = title,
                onBack = actions.onBack,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        if (state.embedded) {
            SharedPlateSolveContent(state, actions, localSlot)
        } else {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SharedPlateSolveContent(state, actions, localSlot)
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.SharedPlateSolveContent(
    state: PlateSolvePageUi,
    actions: PlateSolvePageActions,
    localSlot: (@Composable () -> Unit)?
) {
            if (state.readOnly) {
                ObservatoryNotice(
                    title = stringResource(Res.string.observatory_read_only),
                    body = state.readOnlyReason ?: stringResource(Res.string.observatory_read_only),
                    tone = NoticeTone.WARNING
                )
            }
            state.database?.takeIf { !it.installed }?.let { database ->
                SharedPlateSolveDatabaseCard(database, actions)
            }
            SharedPlateSolveSourceCard(state.source)
            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 1.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!state.source.auxiliarySelected) {
                        SharedSolveMountHint(
                            coordinates = state.mountCoordinates,
                            useMountHint = state.useMountHint,
                            editable = state.mountHintEditable,
                            onMountHintChange = actions.onMountHintChange
                        )
                        SolveOpticsFields(
                            focalLengthText = state.optics.focalLengthText,
                            onFocalLengthChange = state.optics.onFocalLengthChange,
                            selectedSensorId = state.optics.selectedSensorId,
                            onSensorSelected = state.optics.onSensorSelected,
                            pixelSizeText = state.optics.pixelSizeText,
                            onPixelSizeChange = state.optics.onPixelSizeChange,
                            sensors = state.optics.sensors,
                            computedFovHeightDeg = state.optics.computedFovHeightDeg,
                            enabled = state.optics.enabled,
                            automaticSensor = state.optics.automaticSensor
                        )
                        if (state.searchRadiusText != null || state.showBlindFallback) {
                            val radiusInvalid = state.searchRadiusText != null &&
                                parsePlateSolveSearchRadiusDeg(state.searchRadiusText) == null
                            var optionsExpanded by rememberSaveable { mutableStateOf(false) }
                            val expanded = optionsExpanded || radiusInvalid
                            val radiusSummary = state.searchRadiusText?.trim()?.takeIf(String::isNotBlank)?.let { "${it}°" }
                            val blindSummary = if (state.showBlindFallback && state.blindFallback) {
                                stringResource(Res.string.observatory_solve_blind)
                            } else null
                            val summary = listOfNotNull(radiusSummary, blindSummary).joinToString(" · ")
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { optionsExpanded = !expanded }
                                    .padding(vertical = 4.dp)
                                    .testTag("plate-solve-options-toggle"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        stringResource(Res.string.plate_solve_options),
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    if (summary.isNotBlank()) {
                                        Text(
                                            summary,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.outline
                                        )
                                    }
                                }
                                Icon(
                                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null
                                )
                            }
                            if (expanded) {
                                if (state.searchRadiusText != null) {
                                    OutlinedTextField(
                                        value = state.searchRadiusText,
                                        onValueChange = actions.onSearchRadiusChange,
                                        label = { Text(stringResource(Res.string.observatory_solve_radius)) },
                                        singleLine = true,
                                        isError = radiusInvalid,
                                        enabled = state.mountHintEditable,
                                        modifier = Modifier.fillMaxWidth().testTag("plate-solve-search-radius")
                                    )
                                }
                                if (state.showBlindFallback) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Text(stringResource(Res.string.observatory_solve_blind), Modifier.weight(1f))
                                        Switch(
                                            checked = state.blindFallback,
                                            onCheckedChange = actions.onBlindFallbackChange,
                                            enabled = state.mountHintEditable,
                                            modifier = Modifier.testTag("plate-solve-blind-fallback")
                                        )
                                    }
                                }
                            }
                        }
                    }
                    SharedSolveRunButton(
                        solving = state.solving,
                        enabled = state.canSolve,
                        runLabel = state.runLabel,
                        onSolve = actions.onSolve
                    )
                }
            }
            state.progress?.let { progress ->
                LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
            if (state.solving) {
                val onStop = actions.onStop
                if (onStop != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    ObservatorySecondaryButton(
                        onClick = onStop,
                        modifier = Modifier.testTag("plate-solve-stop")
                    ) {
                        Text(stringResource(Res.string.stop))
                    }
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            state.accessNotice?.let { notice ->
                Text(
                    stringResource(
                        when (notice) {
                            PlateSolveAccessNotice.VIEW_ONLY -> Res.string.remote_client_view_only
                            PlateSolveAccessNotice.FEATURE_UNAVAILABLE -> Res.string.remote_feature_unavailable
                        }
                    ),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.deviceHints?.let { hints ->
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
            }
            state.result?.let { result ->
                SharedSolveResultCard(result, actions.onOpenFraming)
            }
            state.database?.takeIf { it.installed }?.let { database ->
                SharedPlateSolveDatabaseCard(database, actions)
            }
            localSlot?.invoke()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SharedPlateSolveSourceCard(source: PlateSolveSourceUi) {
    Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 1.dp) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(Res.string.remote_plate_solve_source),
                style = MaterialTheme.typography.titleSmall
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (source.supportsCurrentFrame && (source.currentFrameAvailable || source.auxiliaryCamera == null)) {
                    FilterChip(
                        selected = source.mode == PlateSolveSourceMode.CURRENT_FRAME && !source.auxiliarySelected,
                        onClick = source.onChooseCurrentFrame,
                        enabled = source.enabled && source.currentFrameAvailable,
                        leadingIcon = {
                            Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        label = {
                            Text(
                                stringResource(
                                    if (source.auxiliaryCamera != null) Res.string.aux_center_main
                                    else if (source.hostBacked) Res.string.remote_plate_solve_current_host
                                    else Res.string.plate_source_current_frame
                                )
                            )
                        },
                        modifier = Modifier.testTag("plate-source-current-frame"),
                        shape = MaterialTheme.shapes.small
                    )
                }
                if (source.onChooseAuxiliary != null && (source.auxiliaryCamera != null || source.auxiliarySelected)) {
                    FilterChip(
                        selected = source.auxiliarySelected,
                        onClick = source.onChooseAuxiliary,
                        enabled = source.enabled && source.auxiliaryCamera != null,
                        label = { Text(stringResource(Res.string.aux_center_guide)) },
                        modifier = Modifier.testTag("plate-source-auxiliary"),
                        shape = MaterialTheme.shapes.small
                    )
                }
                FilterChip(
                    selected = source.mode == PlateSolveSourceMode.LIBRARY_IMAGE &&
                        !source.fileName.isNullOrBlank(),
                    onClick = source.onOpenImageLibrary,
                    enabled = source.enabled,
                    leadingIcon = {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    label = { Text(stringResource(Res.string.plate_image_library)) },
                    modifier = Modifier.testTag("plate-choose-library"),
                    shape = MaterialTheme.shapes.small
                )
                if (source.supportsDeviceFile) {
                    FilterChip(
                        selected = source.mode == PlateSolveSourceMode.DEVICE_FILE &&
                            !source.fileName.isNullOrBlank(),
                        onClick = source.onOpenDeviceFile,
                        enabled = source.enabled,
                        leadingIcon = {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        label = { Text(stringResource(Res.string.plate_image_device)) },
                        modifier = Modifier.testTag("plate-choose-device"),
                        shape = MaterialTheme.shapes.small
                    )
                }
            }
            val selectedText = when (source.mode) {
                PlateSolveSourceMode.CURRENT_FRAME -> {
                    val cameraName = if (source.auxiliarySelected) source.auxiliaryCamera else source.currentFrameLabel?.takeIf(String::isNotBlank)
                    when {
                        cameraName != null -> stringResource(Res.string.plate_source_current_frame_camera, cameraName)
                        source.hostBacked -> stringResource(Res.string.remote_plate_solve_current_host)
                        else -> stringResource(Res.string.plate_source_current_frame)
                    }
                }
                PlateSolveSourceMode.LIBRARY_IMAGE, PlateSolveSourceMode.DEVICE_FILE ->
                    source.fileName ?: stringResource(Res.string.no_image_selected)
            }
            Text(
                selectedText,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier.testTag("plate-selected-image")
            )
            val unavailable = if (source.auxiliarySelected) source.auxiliaryCamera == null else !source.currentFrameAvailable
            if (source.mode == PlateSolveSourceMode.CURRENT_FRAME && unavailable) {
                Text(
                    stringResource(Res.string.plate_source_current_frame_unavailable),
                    color = MaterialTheme.colorScheme.outline,
                    fontSize = 12.sp
                )
            }
            if (source.auxiliarySelected) Text(stringResource(Res.string.finder_settings), style = MaterialTheme.typography.bodySmall)
            else source.hintText?.takeIf(String::isNotBlank)?.let {
                Text(it, color = MaterialTheme.colorScheme.outline, fontSize = 12.sp)
            }
            if (source.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun SharedPlateSolveDatabaseCard(
    database: PlateSolveDatabaseUi,
    actions: PlateSolvePageActions
) {
    Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.astap_database), style = MaterialTheme.typography.titleSmall)
            PlateSolveDatabaseKind.entries.forEach { kind ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    RadioButton(
                        modifier = Modifier.testTag("solve-database-${kind.name}"),
                        selected = database.selected == kind,
                        onClick = { actions.onSelectDatabase(kind) },
                        enabled = !database.downloading && !database.installed
                    )
                    Text(
                        text = stringResource(
                            if (kind == PlateSolveDatabaseKind.D20) Res.string.astap_d20_database
                            else Res.string.astap_d50_database
                        ),
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
            Text(
                if (database.installed) {
                    stringResource(
                        Res.string.database_installed_named,
                        database.installedKind?.name ?: database.selected.name,
                        database.installedFileCount,
                        database.installedBytesText
                    )
                } else {
                    stringResource(Res.string.database_not_installed_named, database.selectedDownloadSize)
                },
                fontSize = 12.sp
            )
            if (database.downloading) {
                val fraction = database.downloadFraction
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        listOfNotNull(
                            database.downloadMessage.takeIf(String::isNotBlank),
                            database.downloadBytesText
                        ).joinToString("  "),
                        fontSize = 12.sp
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (database.downloadMessage.isNotBlank()) Text(database.downloadMessage, fontSize = 12.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (database.downloading) {
                    ObservatorySecondaryButton(onClick = actions.onCancelDownload) {
                        Text(stringResource(Res.string.cancel))
                    }
                } else {
                    ObservatoryPrimaryButton(
                        onClick = actions.onDownloadDatabase,
                        enabled = !database.installed
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(Res.string.download_database, database.selected.name))
                    }
                    ObservatorySecondaryButton(
                        onClick = actions.onDeleteDatabase,
                        enabled = database.installed
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(Res.string.delete))
                    }
                }
            }
        }
    }
}

@Composable
internal fun SharedSolveMountHint(
    coordinates: String?,
    useMountHint: Boolean,
    editable: Boolean,
    onMountHintChange: (Boolean) -> Unit
) {
    if (coordinates == null) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(Res.string.mount_hint),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline
            )
            Text(coordinates, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        Switch(checked = useMountHint, onCheckedChange = onMountHintChange, enabled = editable)
    }
}

@Composable
internal fun SharedSolveRunButton(
    solving: Boolean,
    enabled: Boolean,
    runLabel: PlateSolveRunLabel = PlateSolveRunLabel.SOLVE,
    onSolve: () -> Unit,
    modifier: Modifier = Modifier
) {
    ObservatoryPrimaryButton(
        onClick = onSolve,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().testTag("remote-plate-solve")
    ) {
        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            stringResource(
                when {
                    solving -> Res.string.solving
                    runLabel == PlateSolveRunLabel.CAPTURE_AND_SOLVE -> Res.string.plate_solve_capture_and_solve
                    else -> Res.string.solve
                }
            )
        )
    }
}

@Composable
internal fun SharedSolveResultCard(
    result: PlateSolveResultUi,
    onOpenFraming: (() -> Unit)? = null
) {
    val isEmptyIdle = result.status.equals("IDLE", true) &&
        result.matchedStars <= 0 &&
        result.lines.isEmpty() &&
        result.elapsedMs == 0L &&
        result.message.isNullOrBlank()
    ObservatoryCard(
        title = stringResource(Res.string.observatory_solve_result),
        subtitle = result.status
    ) {
        if (isEmptyIdle) {
            Text(
                stringResource(Res.string.observatory_solve_no_result),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            if (result.status != null) {
                ObservatoryItemLine(
                    label = stringResource(Res.string.observatory_solve_status),
                    value = listOfNotNull(
                        result.status,
                        result.message?.takeIf(String::isNotBlank)
                    ).joinToString(" · "),
                    valueColor = when {
                        result.success -> MaterialTheme.colorScheme.primary
                        result.status.equals("FAILED", true) -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                )
            } else {
                result.message?.takeIf(String::isNotBlank)?.let { message ->
                    Text(
                        message,
                        color = if (result.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.titleSmall
                    )
                }
            }
            val elapsedSecondsText = formatDecimal(result.elapsedMs / 1000.0, 1)
            if (result.showMetrics) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    ObservatoryMetric(
                        label = stringResource(Res.string.observatory_solve_stars),
                        value = if (result.matchedStars > 0) result.matchedStars.toString() else "--",
                        modifier = Modifier.weight(1f)
                    )
                    ObservatoryMetric(
                        label = stringResource(Res.string.observatory_solve_elapsed),
                        value = "$elapsedSecondsText s",
                        modifier = Modifier.weight(1f)
                    )
                    ObservatoryMetric(
                        label = stringResource(Res.string.observatory_solve_confidence),
                        value = result.confidenceText ?: "--",
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                Text(
                    stringResource(Res.string.elapsed_seconds, elapsedSecondsText),
                    fontSize = 12.sp
                )
            }
        }
        if (result.auxiliary) {
            Text(stringResource(Res.string.finder_frame_label), style = MaterialTheme.typography.titleSmall)
            result.primaryEstimate?.let {
                var expanded by remember(it) { mutableStateOf(false) }
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("plate-primary-estimate")) {
                    Text(stringResource(Res.string.finder_estimate, formatDecimal(it.uncertaintyDeg * 60.0, 2)))
                    Text(if (expanded) " ▴" else " ▾")
                }
                if (expanded) Text(stringResource(Res.string.finder_estimate_coords, formatDecimal(it.raDeg, 4),
                    formatDecimal(it.decDeg, 4)), style = MaterialTheme.typography.bodySmall)
            }
        }
        result.lines.forEach { line ->
            when (line.field) {
                SolveResultField.RA, SolveResultField.DEC, SolveResultField.WCS ->
                    SharedSolveResultRow(sharedSolveResultLabel(line.field), line.value)
                SolveResultField.CENTER, SolveResultField.FIELD, SolveResultField.ROTATION,
                SolveResultField.SCALE, SolveResultField.RESIDUAL, SolveResultField.MEASURED_FOCAL,
                SolveResultField.SOLVED_FOCAL ->
                    ObservatoryItemLine(sharedSolveResultLabel(line.field), line.value)
            }
        }
        var showLog by rememberSaveable(result.log) { mutableStateOf(false) }
        if (result.log.isNotBlank()) {
            TextButton(onClick = { showLog = !showLog }) {
                Text(stringResource(if (showLog) Res.string.hide_log else Res.string.show_log))
            }
            if (showLog) {
                Text(
                    result.log,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (result.framingAvailable && onOpenFraming != null) {
            onOpenFraming?.let { SolvedFrameAction(it) }
        }
    }
}

@Composable
private fun sharedSolveResultLabel(field: SolveResultField): String = when (field) {
    SolveResultField.RA -> "RA"
    SolveResultField.DEC -> "Dec"
    SolveResultField.CENTER -> stringResource(Res.string.observatory_solve_center)
    SolveResultField.FIELD -> stringResource(Res.string.observatory_solve_field)
    SolveResultField.ROTATION -> stringResource(Res.string.observatory_solve_rotation)
    SolveResultField.SCALE -> stringResource(Res.string.observatory_solve_scale)
    SolveResultField.RESIDUAL -> stringResource(Res.string.observatory_solve_residual)
    SolveResultField.MEASURED_FOCAL -> stringResource(Res.string.observatory_solve_measured_focal)
    SolveResultField.SOLVED_FOCAL -> stringResource(Res.string.solved_focal_length_mm)
    SolveResultField.WCS -> "WCS"
}

@Composable
private fun SharedSolveResultRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.width(88.dp))
        Text(value, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
    }
}
