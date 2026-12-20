@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.sequence.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import org.jetbrains.compose.resources.stringResource

@Composable
fun SequenceDisclosure(title: String, summary: String = "", content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
            Text(title)
            if (summary.isNotBlank()) {
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = stringResource(if (expanded) Res.string.seq_collapse else Res.string.seq_expand))
    }
    if (expanded) content()
}

@Composable
fun SimpleEditor(
    draft: SimpleSequenceDraft,
    enabled: Boolean,
    rotatorConnected: Boolean,
    skyTarget: SequenceSkyTarget? = null,
    filterNames: List<String> = emptyList(),
    onChange: (SimpleSequenceDraft) -> Unit
) {
    OutlinedTextField(
        value = draft.title,
        onValueChange = { onChange(draft.copy(title = it)) },
        enabled = enabled,
        label = { Text(stringResource(Res.string.sequence_target_name)) },
        modifier = Modifier.fillMaxWidth().testTag("sequence-title")
    )
    skyTarget?.let { sky ->
        TextButton(onClick = {
            onChange(draft.copy(title = sky.name, raHours = sky.raHours,
                decDegrees = sky.decDeg, positionAngleDeg = sky.positionAngleDeg))
        }, enabled = enabled && draft.targets.isEmpty()) {
            Text(stringResource(Res.string.sequence_from_star_map, sky.name))
        }
    }
    SequenceDisclosure(stringResource(Res.string.seq_coordinates),
        if (draft.slewBefore || draft.centerBefore) stringResource(Res.string.sequence_sky_target_summary,
            formatDecimal(draft.raHours, 4), formatDecimal(draft.decDegrees, 3),
            formatDecimal(draft.positionAngleDeg, 1)) else "") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DecimalInputField(
                value = draft.raHours,
                onValueChange = { onChange(draft.copy(raHours = it)) },
                enabled = enabled,
                label = { Text("RA") },
                modifier = Modifier.weight(1f)
            )
            DecimalInputField(
                value = draft.decDegrees,
                onValueChange = { onChange(draft.copy(decDegrees = it)) },
                enabled = enabled,
                label = { Text("Dec") },
                modifier = Modifier.weight(1f)
            )
            if (rotatorConnected || draft.rotateBefore) {
                DecimalInputField(
                    value = draft.positionAngleDeg,
                    onValueChange = { onChange(draft.copy(positionAngleDeg = it)) },
                    enabled = enabled,
                    label = { Text(stringResource(Res.string.sequence_position_angle)) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
    if (draft.targets.isNotEmpty()) {
        SequenceDisclosure(stringResource(Res.string.sequence_mosaic_panel_summary,
            draft.targets.count { it.enabled }, draft.targets.size)) {
            draft.targets.forEachIndexed { index, target ->
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = target.enabled,
                                onClick = {
                                    if (enabled) {
                                        onChange(
                                            draft.copy(
                                                targets = draft.targets.mapIndexed { targetIndex, current ->
                                                    if (targetIndex == index) {
                                                        current.copy(enabled = !current.enabled)
                                                    } else {
                                                        current
                                                    }
                                                }
                                            )
                                        )
                                    }
                                },
                                enabled = enabled,
                                label = { Text(target.name) }
                            )
                            TextButton(
                                onClick = {
                                    onChange(
                                        draft.copy(
                                            targets = draft.targets.mapIndexed { targetIndex, current ->
                                                current.copy(enabled = targetIndex == index)
                                            }
                                        )
                                    )
                                },
                                enabled = enabled
                            ) {
                                Text(stringResource(Res.string.sequence_only_this_panel))
                            }
                        }
                        Text(
                            stringResource(
                                Res.string.sequence_mosaic_panel_coordinates,
                                target.panelRow ?: 1,
                                target.panelColumn ?: 1,
                                formatDecimal(target.raHours, 5),
                                (if (target.decDegrees >= 0) "+" else "") + formatDecimal(target.decDegrees, 4)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                onClick = {
                                    if (index > 0) {
                                        val reordered = draft.targets.toMutableList()
                                        val item = reordered.removeAt(index)
                                        reordered.add(index - 1, item)
                                        onChange(draft.copy(targets = reordered))
                                    }
                                },
                                enabled = enabled && index > 0
                            ) { Text(stringResource(Res.string.sequence_move_up)) }
                            TextButton(
                                onClick = {
                                    if (index < draft.targets.lastIndex) {
                                        val reordered = draft.targets.toMutableList()
                                        val item = reordered.removeAt(index)
                                        reordered.add(index + 1, item)
                                        onChange(draft.copy(targets = reordered))
                                    }
                                },
                                enabled = enabled && index < draft.targets.lastIndex
                            ) { Text(stringResource(Res.string.sequence_move_down)) }
                        }
                    }
                }
            }
        }
    }
    draft.rows.forEachIndexed { index, row ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DecimalInputField(
                        value = row.exposureSeconds,
                        onValueChange = { updateRow(draft, index, row.copy(exposureSeconds = it), onChange) },
                        enabled = enabled && row.enabled,
                        label = { Text(stringResource(Res.string.sequence_exposure)) },
                        modifier = Modifier.weight(1f)
                    )
                    IntegerInputField(
                        value = row.count,
                        onValueChange = { updateRow(draft, index, row.copy(count = it), onChange) },
                        enabled = enabled && row.enabled,
                        label = { Text(stringResource(Res.string.sequence_count)) },
                        modifier = Modifier.weight(1f)
                    )
                }
                val rowSummary = listOfNotNull(
                    row.filterName, row.imageType.takeUnless { it == "LIGHT" },
                    stringResource(Res.string.sequence_disabled).takeUnless { row.enabled },
                    "Bin ${row.binX}×${row.binY}".takeUnless { row.binX == 1 && row.binY == 1 }
                ).joinToString(" · ")
                SequenceDisclosure(stringResource(Res.string.seq_exposure_options, index + 1), rowSummary) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = row.enabled,
                            onClick = {
                                if (enabled) updateRow(draft, index, row.copy(enabled = !row.enabled), onChange)
                            },
                            enabled = enabled,
                            label = {
                                Text(stringResource(if (row.enabled) Res.string.sequence_enabled else Res.string.sequence_disabled))
                            }
                        )
                        TextButton(
                            onClick = {
                                onChange(draft.copy(rows = draft.rows.filterIndexed { rowIndex, _ -> rowIndex != index }))
                            },
                            enabled = enabled
                        ) { Text(stringResource(Res.string.sequence_remove)) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SimpleChoiceField(
                            value = row.filterName.orEmpty(),
                            options = listOf("", row.filterName.orEmpty()) + filterNames,
                            optionLabel = { it.ifBlank { stringResource(Res.string.sequence_camera_default) } },
                            onSelect = { updateRow(draft, index, row.copy(filterName = it.ifBlank { null }), onChange) },
                            enabled = enabled && row.enabled,
                            label = stringResource(Res.string.sequence_filter),
                            modifier = Modifier.weight(1f)
                        )
                        SimpleChoiceField(
                            value = row.imageType,
                            options = listOf("LIGHT", "FLAT", "DARK", "BIAS", "SNAPSHOT"),
                            onSelect = { updateRow(draft, index, row.copy(imageType = it), onChange) },
                            enabled = enabled && row.enabled,
                            label = stringResource(Res.string.sequence_image_type),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    IntegerInputField(
                        value = row.binX,
                        onValueChange = {
                            val bin = it.coerceAtLeast(1)
                            updateRow(draft, index, row.copy(binX = bin, binY = bin), onChange)
                        },
                        enabled = enabled && row.enabled,
                        label = { Text(stringResource(Res.string.sequence_binning)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OptionalIntegerInputField(
                            value = row.gain.takeIf { it >= 0 },
                            onValueChange = { updateRow(draft, index, row.copy(gain = it ?: -1), onChange) },
                            enabled = enabled && row.enabled,
                            label = { Text(stringResource(Res.string.gain)) },
                            modifier = Modifier.weight(1f)
                        )
                        OptionalIntegerInputField(
                            value = row.offset.takeIf { it >= 0 },
                            onValueChange = { updateRow(draft, index, row.copy(offset = it ?: -1), onChange) },
                            enabled = enabled && row.enabled,
                            label = { Text(stringResource(Res.string.sequence_offset)) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
    TextButton(onClick = {
        if (enabled) onChange(draft.copy(rows = draft.rows + SimpleExposureRow(null, 30.0, -1, -1, 1)))
    }, enabled = enabled) { Text(stringResource(Res.string.sequence_add_row)) }
    val preparation = listOfNotNull(
        Res.string.sequence_cool.takeIf { draft.coolToC != null },
        Res.string.sequence_slew.takeIf { draft.slewBefore },
        Res.string.sequence_center.takeIf { draft.centerBefore },
        Res.string.sequence_rotate_to_angle.takeIf { draft.rotateBefore },
        Res.string.sequence_guide.takeIf { draft.guideBefore },
        Res.string.sequence_autofocus_before.takeIf { draft.autofocusBefore }
    ).map { stringResource(it) }.joinToString(" · ")
    SequenceDisclosure(stringResource(Res.string.seq_before), preparation) {
        ToggleLine(stringResource(Res.string.sequence_slew), draft.slewBefore, enabled) { onChange(draft.copy(slewBefore = it)) }
        ToggleLine(stringResource(Res.string.sequence_center), draft.centerBefore, enabled) { onChange(draft.copy(centerBefore = it)) }
        if (rotatorConnected || draft.rotateBefore) {
            ToggleLine(stringResource(Res.string.sequence_rotate_to_angle), draft.rotateBefore, enabled) {
                onChange(draft.copy(rotateBefore = it))
            }
        }
        ToggleLine(stringResource(Res.string.sequence_guide), draft.guideBefore, enabled) { onChange(draft.copy(guideBefore = it)) }
        ToggleLine(stringResource(Res.string.sequence_autofocus_before), draft.autofocusBefore, enabled) { onChange(draft.copy(autofocusBefore = it)) }
        OptionalDecimalInputField(
            value = draft.coolToC,
            onValueChange = { onChange(draft.copy(coolToC = it)) },
            enabled = enabled,
            label = { Text(stringResource(Res.string.sequence_cool)) },
            modifier = Modifier.fillMaxWidth()
        )
    }
    SequenceDisclosure(stringResource(Res.string.seq_while), draft.ditherEvery?.let {
        stringResource(Res.string.seq_every_frames, it)
    }.orEmpty()) {
        OptionalIntegerInputField(
            value = draft.ditherEvery,
            onValueChange = { onChange(draft.copy(ditherEvery = it)) },
            enabled = enabled,
            label = { Text(stringResource(Res.string.sequence_dither_every)) },
            modifier = Modifier.fillMaxWidth()
        )
        DecimalInputField(
            value = draft.ditherPixels,
            onValueChange = { onChange(draft.copy(ditherPixels = it)) },
            enabled = enabled && draft.ditherEvery != null,
            label = { Text(stringResource(Res.string.sequence_dither_pixels)) },
            modifier = Modifier.fillMaxWidth()
        )
    }
    val finish = listOfNotNull(
        Res.string.sequence_respect_site_horizon.takeIf { draft.respectSiteHorizon },
        Res.string.sequence_altitude_end.takeIf { draft.altitudeEndDeg != null },
        Res.string.sequence_end_guide.takeIf { draft.endStopGuide },
        Res.string.sequence_end_warm.takeIf { draft.endWarm },
        Res.string.sequence_end_tracking.takeIf { draft.endStopTracking },
        Res.string.sequence_end_home.takeIf { draft.endGoHome },
        Res.string.sequence_end_cover.takeIf { draft.endCloseCover }
    ).map { stringResource(it) }.joinToString(" · ")
    SequenceDisclosure(stringResource(Res.string.seq_finish), finish) {
        ToggleLine(
            stringResource(Res.string.sequence_respect_site_horizon),
            draft.respectSiteHorizon,
            enabled
        ) { onChange(draft.copy(respectSiteHorizon = it)) }
        OptionalDecimalInputField(
            value = draft.altitudeEndDeg,
            onValueChange = { onChange(draft.copy(altitudeEndDeg = it)) },
            enabled = enabled,
            label = { Text(stringResource(Res.string.sequence_altitude_end)) },
            modifier = Modifier.fillMaxWidth()
        )
        ToggleLine(stringResource(Res.string.sequence_end_guide), draft.endStopGuide, enabled) { onChange(draft.copy(endStopGuide = it)) }
        ToggleLine(stringResource(Res.string.sequence_end_warm), draft.endWarm, enabled) { onChange(draft.copy(endWarm = it)) }
        ToggleLine(stringResource(Res.string.sequence_end_tracking), draft.endStopTracking, enabled) { onChange(draft.copy(endStopTracking = it)) }
        ToggleLine(stringResource(Res.string.sequence_end_home), draft.endGoHome, enabled) { onChange(draft.copy(endGoHome = it)) }
        ToggleLine(stringResource(Res.string.sequence_end_cover), draft.endCloseCover, enabled) { onChange(draft.copy(endCloseCover = it)) }
    }
}

@Composable
private fun DecimalInputField(
    value: Double,
    onValueChange: (Double) -> Unit,
    enabled: Boolean,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    var text by rememberSaveable { mutableStateOf(simpleNumber(value)) }
    val parsed = text.toDoubleOrNull()?.takeIf { it.isFinite() }
    LaunchedEffect(value) {
        if (text.toDoubleOrNull()?.takeIf { it.isFinite() } != value) text = simpleNumber(value)
    }
    OutlinedTextField(
        value = text,
        onValueChange = { next ->
            text = next
            next.toDoubleOrNull()?.takeIf { it.isFinite() }?.let(onValueChange)
        },
        enabled = enabled,
        label = label,
        isError = text.isNotBlank() && parsed == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        modifier = modifier
    )
}

@Composable
private fun OptionalDecimalInputField(
    value: Double?,
    onValueChange: (Double?) -> Unit,
    enabled: Boolean,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    var text by rememberSaveable { mutableStateOf(value?.let(::simpleNumber).orEmpty()) }
    val valid = text.isBlank() || text.toDoubleOrNull()?.isFinite() == true
    LaunchedEffect(value) {
        val current = text.toDoubleOrNull()?.takeIf { it.isFinite() }
        if ((text.isBlank() && value != null) || (text.isNotBlank() && current != value)) {
            text = value?.let(::simpleNumber).orEmpty()
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { next ->
            text = next
            if (next.isBlank()) onValueChange(null)
            else next.toDoubleOrNull()?.takeIf { it.isFinite() }?.let(onValueChange)
        },
        enabled = enabled,
        label = label,
        isError = !valid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        modifier = modifier
    )
}

@Composable
private fun IntegerInputField(
    value: Int,
    onValueChange: (Int) -> Unit,
    enabled: Boolean,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    var text by rememberSaveable { mutableStateOf(value.toString()) }
    LaunchedEffect(value) {
        if (text.toIntOrNull() != value) text = value.toString()
    }
    OutlinedTextField(
        value = text,
        onValueChange = { next ->
            text = next
            next.toIntOrNull()?.let(onValueChange)
        },
        enabled = enabled,
        label = label,
        isError = text.isNotBlank() && text.toIntOrNull() == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = modifier
    )
}

@Composable
private fun OptionalIntegerInputField(
    value: Int?,
    onValueChange: (Int?) -> Unit,
    enabled: Boolean,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    var text by rememberSaveable { mutableStateOf(value?.toString().orEmpty()) }
    LaunchedEffect(value) {
        val current = text.toIntOrNull()
        if ((text.isBlank() && value != null) || (text.isNotBlank() && current != value)) {
            text = value?.toString().orEmpty()
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { next ->
            text = next
            if (next.isBlank()) onValueChange(null) else next.toIntOrNull()?.let(onValueChange)
        },
        enabled = enabled,
        label = label,
        isError = text.isNotBlank() && text.toIntOrNull() == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = modifier
    )
}

@Composable
private fun SimpleChoiceField(
    value: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    enabled: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    optionLabel: @Composable (String) -> String = { it }
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = !expanded },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onSelect,
            enabled = enabled,
            label = { Text(label) },
            placeholder = {
                if (value.isBlank()) Text(optionLabel(value))
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            singleLine = true,
            modifier = Modifier.menuAnchor().fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.distinct().forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

fun simpleNumber(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

@Composable
private fun ToggleLine(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(selected = checked, enabled = enabled, onClick = { onChange(!checked) }, label = { Text(label) })
}

private fun updateRow(
    draft: SimpleSequenceDraft,
    index: Int,
    row: SimpleExposureRow,
    onChange: (SimpleSequenceDraft) -> Unit
) {
    onChange(draft.copy(rows = draft.rows.mapIndexed { rowIndex, current -> if (rowIndex == index) row else current }))
}
