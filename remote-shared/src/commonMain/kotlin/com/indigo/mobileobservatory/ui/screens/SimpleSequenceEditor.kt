@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.sequence.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.components.ObservatoryConsolePanel
import com.indigo.mobileobservatory.ui.components.ObservatoryIconButton
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton
import com.indigo.mobileobservatory.ui.components.ObservatorySegmentedToggle
import com.indigo.mobileobservatory.ui.components.SequenceDropdownField
import com.indigo.mobileobservatory.ui.components.SequenceEditorDialog
import com.indigo.mobileobservatory.ui.components.SequenceFormCard
import com.indigo.mobileobservatory.ui.components.SequenceFormSection
import com.indigo.mobileobservatory.ui.components.SequenceInlineNotice
import com.indigo.mobileobservatory.ui.components.SequenceInputField
import com.indigo.mobileobservatory.ui.components.SequenceToggleChip
import com.indigo.mobileobservatory.ui.components.SequenceToggleFlow
import org.jetbrains.compose.resources.stringResource

@Composable
fun SequenceDisclosure(title: String, summary: String = "", content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    ObservatoryConsolePanel {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (summary.isNotBlank()) {
                    Text(
                        summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = stringResource(if (expanded) Res.string.seq_collapse else Res.string.seq_expand),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        if (expanded) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                content()
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun SimpleEditor(
    draft: SimpleSequenceDraft,
    enabled: Boolean,
    rotatorConnected: Boolean,
    filterWheelConnected: Boolean = true,
    skyTarget: SequenceSkyTarget? = null,
    filterNames: List<String> = emptyList(),
    onChange: (SimpleSequenceDraft) -> Unit
) {
    var targetEditorOpen by remember { mutableStateOf(false) }
    var editingMultiTargetIndex by remember { mutableStateOf<Int?>(null) }
    var selectedTargetIndex by rememberSaveable { mutableStateOf(0) }
    var editingRowIndex by remember { mutableStateOf<Int?>(null) }
    var editingRowSnapshot by remember { mutableStateOf<SimpleExposureRow?>(null) }
    var expandedRows by remember { mutableStateOf<Set<Int>>(emptySet()) }

    val targets = draft.effectiveTargets()
    val safeIndex = selectedTargetIndex.coerceIn(0, targets.lastIndex.coerceAtLeast(0))
    val currentTarget = targets[safeIndex]
    val activeRows = draft.effectiveRowsFor(currentTarget)

    fun updateTargetAt(idx: Int, transform: (SimpleSequenceTarget) -> SimpleSequenceTarget) {
        if (draft.targets.isEmpty()) {
            val next = transform(currentTarget)
            val updatedTargets = if (next.loopExposures || !next.enabled) listOf(next) else emptyList()
            onChange(
                draft.copy(
                    title = next.name,
                    raHours = next.raHours,
                    decDegrees = next.decDegrees,
                    positionAngleDeg = next.positionAngleDeg,
                    rows = next.rows.ifEmpty { draft.rows },
                    targets = updatedTargets
                )
            )
        } else {
            val nextTargets = draft.targets.mapIndexed { i, t -> if (i == idx) transform(t) else t }
            val primary = nextTargets.first()
            onChange(
                draft.copy(
                    title = primary.name,
                    raHours = primary.raHours,
                    decDegrees = primary.decDegrees,
                    positionAngleDeg = primary.positionAngleDeg,
                    rows = primary.rows.ifEmpty { draft.rows },
                    targets = nextTargets
                )
            )
        }
    }

    fun updateActiveRows(nextRows: List<SimpleExposureRow>) {
        if (draft.targets.isEmpty()) {
            onChange(draft.copy(rows = nextRows))
        } else {
            updateTargetAt(safeIndex) { it.copy(rows = nextRows) }
        }
    }

    // N.I.N.A.-style horizontal top target tab strip: [ Target 1 ] [ Target 2 ] [ + ]
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        targets.forEachIndexed { index, target ->
            val selected = index == safeIndex
            val tabShape = RoundedCornerShape(6.dp)
            Box(
                modifier = Modifier
                    .clip(tabShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surface
                    )
                    .border(
                        1.dp,
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant,
                        tabShape
                    )
                    .clickable {
                        selectedTargetIndex = index
                        expandedRows = emptySet()
                        editingRowIndex = null
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = target.name.ifBlank { "Target ${index + 1}" },
                    style = MaterialTheme.typography.labelLarge,
                    textDecoration = if (target.enabled) TextDecoration.None else TextDecoration.LineThrough,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
        ObservatoryIconButton(
            icon = Icons.Default.Add,
            contentDescription = stringResource(Res.string.sequence_add_target),
            enabled = enabled,
            size = 34.dp,
            onClick = {
                val base = if (draft.targets.isEmpty()) {
                    listOf(
                        SimpleSequenceTarget(
                            name = draft.title.ifBlank { "Target 1" },
                            raHours = draft.raHours,
                            decDegrees = draft.decDegrees,
                            positionAngleDeg = draft.positionAngleDeg,
                            rows = draft.rows
                        )
                    )
                } else {
                    draft.targets
                }
                val seedRows = activeRows.ifEmpty { draft.rows }
                val next = if (skyTarget != null) {
                    SimpleSequenceTarget(
                        name = skyTarget.name,
                        raHours = skyTarget.raHours,
                        decDegrees = skyTarget.decDeg,
                        positionAngleDeg = skyTarget.positionAngleDeg,
                        rows = seedRows
                    )
                } else {
                    SimpleSequenceTarget(
                        name = "Target ${base.size + 1}",
                        raHours = draft.raHours,
                        decDegrees = draft.decDegrees,
                        positionAngleDeg = draft.positionAngleDeg,
                        rows = seedRows
                    )
                }
                onChange(draft.copy(targets = base + next))
                selectedTargetIndex = base.size
                expandedRows = emptySet()
            }
        )
    }

    ObservatoryConsolePanel(
        modifier = Modifier.testTag("sequence-title"),
        onClick = {
            if (draft.targets.isEmpty()) targetEditorOpen = true
            else editingMultiTargetIndex = safeIndex
        }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    currentTarget.name.ifBlank { stringResource(Res.string.sequence_target_name) },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1
                )
                Text(
                    "${formatDecimal(currentTarget.raHours, 4)} h  ${formatDecimal(currentTarget.decDegrees, 3)}°  PA ${formatDecimal(currentTarget.positionAngleDeg, 1)}° · J2000",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                Icons.Default.Edit,
                contentDescription = stringResource(Res.string.sequence_edit),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            if (targets.size > 1) {
                IconButton(
                    onClick = {
                        val remaining = draft.targets.filterIndexed { i, _ -> i != safeIndex }
                        val nextIdx = (safeIndex - 1).coerceAtLeast(0)
                        selectedTargetIndex = nextIdx
                        if (remaining.size == 1) {
                            val only = remaining.first()
                            onChange(
                                draft.copy(
                                    title = only.name,
                                    raHours = only.raHours,
                                    decDegrees = only.decDegrees,
                                    positionAngleDeg = only.positionAngleDeg,
                                    rows = only.rows.ifEmpty { draft.rows },
                                    targets = if (only.loopExposures || !only.enabled) remaining else emptyList()
                                )
                            )
                        } else {
                            val primary = remaining.first()
                            onChange(
                                draft.copy(
                                    title = primary.name,
                                    raHours = primary.raHours,
                                    decDegrees = primary.decDegrees,
                                    positionAngleDeg = primary.positionAngleDeg,
                                    rows = primary.rows.ifEmpty { draft.rows },
                                    targets = remaining
                                )
                            )
                        }
                    },
                    enabled = enabled,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = stringResource(Res.string.sequence_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ObservatorySegmentedToggle(
                options = listOf(
                    stringResource(Res.string.sequence_mode_sequential),
                    stringResource(Res.string.sequence_mode_rotate)
                ),
                selectedIndex = if (currentTarget.loopExposures) 1 else 0,
                onSelect = { idx ->
                    if (enabled) {
                        updateTargetAt(safeIndex) {
                            it.copy(
                                loopExposures = idx == 1,
                                loopCount = if (idx == 1) it.loopCount.coerceAtLeast(2) else 1
                            )
                        }
                    }
                },
                enabled = enabled
            )
            if (currentTarget.loopExposures) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ObservatoryIconButton(
                        icon = Icons.Default.Remove,
                        contentDescription = "-",
                        enabled = enabled && currentTarget.loopCount > 1,
                        size = 28.dp,
                        onClick = {
                            updateTargetAt(safeIndex) { it.copy(loopCount = (it.loopCount - 1).coerceAtLeast(1)) }
                        }
                    )
                    Text(
                        "${currentTarget.loopCount}×",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    ObservatoryIconButton(
                        icon = Icons.Default.Add,
                        contentDescription = "+",
                        enabled = enabled && currentTarget.loopCount < 999,
                        size = 28.dp,
                        onClick = {
                            updateTargetAt(safeIndex) { it.copy(loopCount = (it.loopCount + 1).coerceAtMost(999)) }
                        }
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = currentTarget.enabled,
                onClick = {
                    if (enabled) updateTargetAt(safeIndex) { it.copy(enabled = !it.enabled) }
                },
                enabled = enabled,
                label = {
                    Text(
                        stringResource(
                            if (currentTarget.enabled) Res.string.sequence_enabled else Res.string.sequence_disabled
                        )
                    )
                },
                shape = MaterialTheme.shapes.small
            )
        }
    }
    if (targetEditorOpen) {
        SimpleTargetDialog(
            initial = draft,
            enabled = enabled,
            rotatorConnected = rotatorConnected,
            skyTarget = skyTarget,
            onApply = {
                onChange(it)
                targetEditorOpen = false
            },
            onDismiss = { targetEditorOpen = false }
        )
    }
    editingMultiTargetIndex?.let { idx ->
        val existing = draft.targets.getOrNull(idx)
        if (existing != null) {
            var nameText by remember(idx, existing) { mutableStateOf(existing.name) }
            var raText by remember(idx, existing) { mutableStateOf(formatDecimal(existing.raHours, 4)) }
            var decText by remember(idx, existing) { mutableStateOf(formatDecimal(existing.decDegrees, 3)) }
            var paText by remember(idx, existing) { mutableStateOf(formatDecimal(existing.positionAngleDeg, 1)) }
            AlertDialog(
                onDismissRequest = { editingMultiTargetIndex = null },
                title = { Text(stringResource(Res.string.sequence_edit)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SequenceInputField(
                            value = nameText,
                            onValueChange = { nameText = it },
                            label = stringResource(Res.string.sequence_target_name),
                            modifier = Modifier.fillMaxWidth()
                        )
                        SequenceInputField(
                            value = raText,
                            onValueChange = { raText = it },
                            label = "RA (h)",
                            modifier = Modifier.fillMaxWidth()
                        )
                        SequenceInputField(
                            value = decText,
                            onValueChange = { decText = it },
                            label = "Dec (°)",
                            modifier = Modifier.fillMaxWidth()
                        )
                        SequenceInputField(
                            value = paText,
                            onValueChange = { paText = it },
                            label = "PA (°)",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    ObservatoryPrimaryButton(
                        onClick = {
                            val ra = raText.trim().toDoubleOrNull() ?: existing.raHours
                            val dec = decText.trim().toDoubleOrNull() ?: existing.decDegrees
                            val pa = paText.trim().toDoubleOrNull() ?: existing.positionAngleDeg
                            updateTargetAt(idx) {
                                it.copy(
                                    name = nameText.trim().ifBlank { existing.name },
                                    raHours = ra.coerceIn(0.0, 24.0),
                                    decDegrees = dec.coerceIn(-90.0, 90.0),
                                    positionAngleDeg = pa
                                )
                            }
                            editingMultiTargetIndex = null
                        }
                    ) { Text(stringResource(Res.string.sequence_save)) }
                },
                dismissButton = {
                    TextButton(onClick = { editingMultiTargetIndex = null }) {
                        Text(stringResource(Res.string.cancel))
                    }
                }
            )
        }
    }
    activeRows.forEachIndexed { index, row ->
        ObservatoryConsolePanel {
            val expanded = index in expandedRows
            val filterLabel = if (!filterWheelConnected) {
                row.filterName?.takeIf(String::isNotBlank)?.let {
                    "$it · ${stringResource(Res.string.sequence_filter_wheel_required)}"
                } ?: stringResource(Res.string.sequence_current_filter)
            } else row.filterName?.takeIf(String::isNotBlank)
                ?: stringResource(Res.string.sequence_current_filter)
            val summary = listOfNotNull(
                filterLabel,
                "${row.count} × ${simpleNumber(row.exposureSeconds)} s",
                row.imageType.takeUnless { it == "LIGHT" },
                stringResource(Res.string.sequence_disabled).takeUnless { row.enabled }
            ).joinToString(" · ")
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        expandedRows = if (expanded) expandedRows - index else expandedRows + index
                    }) {
                        Icon(
                            if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = stringResource(
                                if (expanded) Res.string.seq_collapse else Res.string.seq_expand
                            )
                        )
                    }
                    Column(
                        Modifier.weight(1f).clickable {
                            editingRowSnapshot = row
                            editingRowIndex = index
                        }
                    ) {
                        Text(
                            stringResource(Res.string.seq_exposure_options, index + 1),
                            style = MaterialTheme.typography.titleSmall,
                            color = if (row.enabled) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (!filterWheelConnected && !row.filterName.isNullOrBlank())
                                MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2
                        )
                    }
                    IconButton(onClick = {
                        editingRowSnapshot = row
                        editingRowIndex = index
                    }) {
                        Icon(Icons.Default.Edit, contentDescription = stringResource(Res.string.sequence_edit))
                    }
                }
                if (expanded) {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TextButton(onClick = {
                            if (enabled) {
                                updateActiveRows(activeRows.mapIndexed { i, r -> if (i == index) row.copy(enabled = !row.enabled) else r })
                            }
                        }, enabled = enabled) {
                            Text(
                                stringResource(
                                    if (row.enabled) Res.string.sequence_disable
                                    else Res.string.sequence_enable
                                )
                            )
                        }
                        TextButton(onClick = {
                            if (enabled) {
                                val rows = activeRows.toMutableList()
                                rows.add(index + 1, row)
                                updateActiveRows(rows)
                            }
                        }, enabled = enabled) {
                            Text(stringResource(Res.string.sequence_copy))
                        }
                        TextButton(onClick = {
                            if (enabled && index > 0) {
                                val rows = activeRows.toMutableList()
                                val item = rows.removeAt(index)
                                rows.add(index - 1, item)
                                updateActiveRows(rows)
                                expandedRows = emptySet()
                            }
                        }, enabled = enabled && index > 0) {
                            Text(stringResource(Res.string.sequence_move_up))
                        }
                        TextButton(onClick = {
                            if (enabled && index < activeRows.lastIndex) {
                                val rows = activeRows.toMutableList()
                                val item = rows.removeAt(index)
                                rows.add(index + 1, item)
                                updateActiveRows(rows)
                                expandedRows = emptySet()
                            }
                        }, enabled = enabled && index < activeRows.lastIndex) {
                            Text(stringResource(Res.string.sequence_move_down))
                        }
                        TextButton(onClick = {
                            if (enabled && activeRows.size > 1) {
                                updateActiveRows(activeRows.filterIndexed { rowIndex, _ -> rowIndex != index })
                                expandedRows = emptySet()
                            }
                        }, enabled = enabled && activeRows.size > 1) {
                            Icon(Icons.Default.Delete, contentDescription = null)
                            Text(stringResource(Res.string.sequence_remove))
                        }
                    }
                }
            }
        }
    }
    val editIndex = editingRowIndex
    val editSnapshot = editingRowSnapshot
    if (editIndex != null && editSnapshot != null) {
        val currentRow = activeRows.getOrNull(editIndex)
        if (currentRow == null) {
            LaunchedEffect(editIndex) {
                editingRowIndex = null
                editingRowSnapshot = null
            }
        } else {
            SimpleRowDialog(
                index = editIndex,
                initial = editSnapshot,
                current = currentRow,
                enabled = enabled,
                filterWheelConnected = filterWheelConnected,
                filterNames = filterNames,
                onApply = { next ->
                    updateActiveRows(activeRows.mapIndexed { i, r -> if (i == editIndex) next else r })
                    editingRowIndex = null
                    editingRowSnapshot = null
                },
                onDismiss = {
                    editingRowIndex = null
                    editingRowSnapshot = null
                }
            )
        }
    }
    ObservatorySecondaryButton(
        onClick = {
            if (enabled) updateActiveRows(activeRows + SimpleExposureRow(null, 30.0, -1, -1, 1))
        },
        enabled = enabled
    ) { Text("+ ${stringResource(Res.string.sequence_add_row)}") }
    val chinese = sequenceUsesChinese()
    val auxiliaryCenter = draft.centerBefore && draft.centerPolicy.auxiliary
    val preparation = listOfNotNull(
        Res.string.sequence_cool.takeIf { draft.coolToC != null },
        Res.string.sequence_slew.takeIf { draft.slewBefore },
        Res.string.sequence_center.takeIf { draft.centerBefore },
        Res.string.sequence_rotate_to_angle.takeIf { draft.rotateBefore },
        Res.string.sequence_guide.takeIf { draft.guideBefore },
        Res.string.sequence_autofocus_before.takeIf { draft.autofocusBefore }
    ).map { stringResource(it) }.joinToString(" · ")
    val summary = if (draft.centerBefore) "$preparation · ${draft.centerPolicy.summary(chinese)}" else preparation
    SequenceDisclosure(stringResource(Res.string.seq_before), summary) {
        SequenceToggleFlow(Modifier.testTag("sequence_toggles_before")) {
            ToggleLine(
                stringResource(Res.string.sequence_slew),
                draft.slewBefore,
                enabled && !auxiliaryCenter,
                "sequence_toggle_slew"
            ) { onChange(draft.copy(slewBefore = it)) }
            ToggleLine(
                stringResource(Res.string.sequence_center),
                draft.centerBefore,
                enabled,
                "sequence_toggle_center"
            ) { center -> onChange(draft.copy(
                centerBefore = center,
                slewBefore = draft.slewBefore && !(center && draft.centerPolicy.auxiliary)
            )) }
            if (rotatorConnected || draft.rotateBefore) {
                ToggleLine(
                    stringResource(Res.string.sequence_rotate_to_angle),
                    draft.rotateBefore,
                    enabled && (!auxiliaryCenter || draft.rotateBefore),
                    "sequence_toggle_rotate"
                ) { onChange(draft.copy(rotateBefore = it)) }
            }
            ToggleLine(
                stringResource(Res.string.sequence_guide),
                draft.guideBefore,
                enabled,
                "sequence_toggle_guide"
            ) { onChange(draft.copy(guideBefore = it)) }
            ToggleLine(
                stringResource(Res.string.sequence_autofocus_before),
                draft.autofocusBefore,
                enabled,
                "sequence_toggle_autofocus"
            ) { onChange(draft.copy(autofocusBefore = it)) }
        }
        if (draft.centerBefore) {
            SequenceCenterFields(draft.centerPolicy, draft.rotateBefore, enabled) { policy ->
                onChange(draft.copy(centerPolicy = policy, slewBefore = draft.slewBefore && !policy.auxiliary))
            }
        }
        OptionalDecimalInputField(
            value = draft.coolToC,
            onValueChange = { onChange(draft.copy(coolToC = it)) },
            enabled = enabled,
            label = stringResource(Res.string.sequence_cool),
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
            label = stringResource(Res.string.sequence_dither_every),
            modifier = Modifier.fillMaxWidth()
        )
        DecimalInputField(
            value = draft.ditherPixels,
            onValueChange = { onChange(draft.copy(ditherPixels = it)) },
            enabled = enabled && draft.ditherEvery != null,
            label = stringResource(Res.string.sequence_dither_pixels),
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
        OptionalDecimalInputField(
            value = draft.altitudeEndDeg,
            onValueChange = { onChange(draft.copy(altitudeEndDeg = it)) },
            enabled = enabled,
            label = stringResource(Res.string.sequence_altitude_end),
            modifier = Modifier.fillMaxWidth()
        )
        SequenceToggleFlow(Modifier.testTag("sequence_toggles_finish")) {
            ToggleLine(
                stringResource(Res.string.sequence_respect_site_horizon),
                draft.respectSiteHorizon,
                enabled,
                "sequence_toggle_horizon"
            ) { onChange(draft.copy(respectSiteHorizon = it)) }
            ToggleLine(
                stringResource(Res.string.sequence_end_guide),
                draft.endStopGuide,
                enabled,
                "sequence_toggle_end_guide"
            ) { onChange(draft.copy(endStopGuide = it)) }
            ToggleLine(
                stringResource(Res.string.sequence_end_warm),
                draft.endWarm,
                enabled,
                "sequence_toggle_end_warm"
            ) { onChange(draft.copy(endWarm = it)) }
            ToggleLine(
                stringResource(Res.string.sequence_end_tracking),
                draft.endStopTracking,
                enabled,
                "sequence_toggle_end_tracking"
            ) { onChange(draft.copy(endStopTracking = it)) }
            ToggleLine(
                stringResource(Res.string.sequence_end_home),
                draft.endGoHome,
                enabled,
                "sequence_toggle_end_home"
            ) { onChange(draft.copy(endGoHome = it)) }
            ToggleLine(
                stringResource(Res.string.sequence_end_cover),
                draft.endCloseCover,
                enabled,
                "sequence_toggle_end_cover"
            ) { onChange(draft.copy(endCloseCover = it)) }
        }
    }
}

@Composable
private fun SimpleTargetDialog(
    initial: SimpleSequenceDraft,
    enabled: Boolean,
    rotatorConnected: Boolean,
    skyTarget: SequenceSkyTarget?,
    onApply: (SimpleSequenceDraft) -> Unit,
    onDismiss: () -> Unit
) {
    var snapshot by remember { mutableStateOf(initial) }
    var edited by remember { mutableStateOf(initial) }
    val invalidFields = remember { mutableStateMapOf<String, Boolean>() }
    fun reportValidity(key: String, valid: Boolean) {
        if (valid) invalidFields.remove(key) else invalidFields[key] = true
    }
    val conflict = initial != snapshot
    SequenceEditorDialog(
        title = stringResource(Res.string.seq_coordinates),
        subtitle = edited.title.takeIf(String::isNotBlank),
        onDismissRequest = onDismiss,
        confirmText = stringResource(Res.string.sequence_apply_changes),
        confirmEnabled = enabled && !conflict && edited.title.isNotBlank() && invalidFields.isEmpty(),
        onConfirm = { onApply(edited) },
        dismissText = stringResource(Res.string.cancel),
        modifier = Modifier.testTag("simple_target_dialog")
    ) {
        SequenceFormSection(stringResource(Res.string.sequence_target_name))
        SequenceInputField(
            value = edited.title,
            onValueChange = { edited = edited.copy(title = it) },
            label = stringResource(Res.string.sequence_target_name),
            enabled = enabled,
            modifier = Modifier.fillMaxWidth()
        )
        if (skyTarget != null) {
            ObservatorySecondaryButton(
                onClick = {
                    edited = edited.copy(
                        title = skyTarget.name,
                        raHours = skyTarget.raHours,
                        decDegrees = skyTarget.decDeg,
                        positionAngleDeg = skyTarget.positionAngleDeg
                    )
                },
                enabled = enabled && edited.targets.isEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(Res.string.sequence_from_star_map, skyTarget.name))
            }
        }
        SequenceFormSection(stringResource(Res.string.seq_coordinates), subtitle = "J2000")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DecimalInputField(
                value = edited.raHours,
                onValueChange = { edited = edited.copy(raHours = it) },
                enabled = enabled,
                label = "RA (h)",
                modifier = Modifier.weight(1f),
                onValidChange = { reportValidity("ra", it) }
            )
            DecimalInputField(
                value = edited.decDegrees,
                onValueChange = { edited = edited.copy(decDegrees = it) },
                enabled = enabled,
                label = "Dec (°)",
                modifier = Modifier.weight(1f),
                onValidChange = { reportValidity("dec", it) }
            )
        }
        if (rotatorConnected || edited.rotateBefore) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DecimalInputField(
                    value = edited.positionAngleDeg,
                    onValueChange = { edited = edited.copy(positionAngleDeg = it) },
                    enabled = enabled,
                    label = stringResource(Res.string.sequence_position_angle),
                    modifier = Modifier.weight(1f),
                    onValidChange = { reportValidity("positionAngle", it) }
                )
                Spacer(Modifier.weight(1f))
            }
        }
        if (conflict) {
            SequenceInlineNotice(
                text = stringResource(Res.string.sequence_dialog_stale),
                isError = true,
                action = {
                    TextButton(onClick = {
                        snapshot = initial
                        edited = initial
                    }) {
                        Text(stringResource(Res.string.sequence_reload_latest))
                    }
                }
            )
        }
    }
}

@Composable
private fun SimpleRowDialog(
    index: Int,
    initial: SimpleExposureRow,
    current: SimpleExposureRow,
    enabled: Boolean,
    filterWheelConnected: Boolean,
    filterNames: List<String>,
    onApply: (SimpleExposureRow) -> Unit,
    onDismiss: () -> Unit
) {
    var snapshot by remember { mutableStateOf(initial) }
    var edited by remember { mutableStateOf(initial) }
    val invalidFields = remember { mutableStateMapOf<String, Boolean>() }
    fun reportValidity(key: String, valid: Boolean) {
        if (valid) invalidFields.remove(key) else invalidFields[key] = true
    }
    val conflict = current != snapshot
    val currentFilterText = stringResource(Res.string.sequence_current_filter)
    val rowEnabled = enabled && edited.enabled
    SequenceEditorDialog(
        title = stringResource(Res.string.seq_exposure_options, index + 1),
        subtitle = buildString {
            append(edited.filterName ?: currentFilterText)
            append(" · ${simpleNumber(edited.exposureSeconds)} s")
            if (edited.imageType != "LIGHT") append(" · ${edited.imageType}")
        },
        onDismissRequest = onDismiss,
        confirmText = stringResource(Res.string.sequence_apply_changes),
        confirmEnabled = enabled && !conflict && edited.exposureSeconds > 0.0 && edited.count >= 1 && invalidFields.isEmpty(),
        onConfirm = { onApply(edited) },
        dismissText = stringResource(Res.string.cancel),
        modifier = Modifier.testTag("simple_exposure_dialog")
    ) {
        if (!filterWheelConnected && !edited.filterName.isNullOrBlank()) {
            SequenceInlineNotice(
                text = stringResource(Res.string.sequence_filter_wheel_missing_detail, edited.filterName.orEmpty()),
                isError = true,
                action = {
                    TextButton(
                        onClick = { edited = edited.copy(filterName = null) },
                        enabled = rowEnabled
                    ) {
                        Text(stringResource(Res.string.sequence_use_current_filter))
                    }
                }
            )
        }
        SequenceFormSection(stringResource(Res.string.seq_exposure_options, index + 1))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val filterOptions = buildList {
                add("" to currentFilterText)
                if (filterWheelConnected) {
                    filterNames.distinct().forEach { add(it to it) }
                } else if (!edited.filterName.isNullOrBlank()) {
                    add(edited.filterName.orEmpty() to edited.filterName.orEmpty())
                }
            }
            SequenceDropdownField(
                value = edited.filterName.orEmpty(),
                valueLabel = edited.filterName ?: currentFilterText,
                options = filterOptions,
                label = stringResource(Res.string.sequence_filter),
                enabled = rowEnabled && filterWheelConnected,
                onSelect = { edited = edited.copy(filterName = it.ifBlank { null }) },
                modifier = Modifier.weight(1f)
            )
            val imageOptions = listOf(
                "LIGHT" to stringResource(Res.string.sequence_image_light),
                "FLAT" to stringResource(Res.string.sequence_image_flat),
                "DARK" to stringResource(Res.string.sequence_image_dark),
                "BIAS" to stringResource(Res.string.sequence_image_bias),
                "SNAPSHOT" to stringResource(Res.string.sequence_image_snapshot)
            )
            SequenceDropdownField(
                value = edited.imageType,
                valueLabel = imageOptions.firstOrNull { it.first == edited.imageType }?.second ?: edited.imageType,
                options = imageOptions,
                label = stringResource(Res.string.sequence_image_type),
                enabled = rowEnabled,
                onSelect = { edited = edited.copy(imageType = it) },
                modifier = Modifier.weight(1f)
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DecimalInputField(
                value = edited.exposureSeconds,
                onValueChange = { edited = edited.copy(exposureSeconds = it) },
                enabled = rowEnabled,
                label = stringResource(Res.string.sequence_exposure),
                modifier = Modifier.weight(1f),
                onValidChange = { reportValidity("exposure", it) }
            )
            IntegerInputField(
                value = edited.count,
                onValueChange = { edited = edited.copy(count = it.coerceAtLeast(1)) },
                enabled = rowEnabled,
                label = stringResource(Res.string.sequence_count),
                modifier = Modifier.weight(1f),
                onValidChange = { reportValidity("count", it) }
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val binOptions = buildList {
                (1..4).map { "$it×$it" }.forEach { add(it to it) }
                val current = "${edited.binX}×${edited.binY}"
                if (current !in setOf("1×1", "2×2", "3×3", "4×4")) add(current to current)
            }
            SequenceDropdownField(
                value = "${edited.binX}×${edited.binY}",
                valueLabel = "${edited.binX}×${edited.binY}",
                options = binOptions,
                label = stringResource(Res.string.sequence_binning),
                enabled = rowEnabled,
                onSelect = { value ->
                    val bin = value.substringBefore('×').toIntOrNull()?.coerceAtLeast(1) ?: 1
                    edited = edited.copy(binX = bin, binY = bin)
                },
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OptionalIntegerInputField(
                value = edited.gain.takeIf { it >= 0 },
                onValueChange = { edited = edited.copy(gain = it ?: -1) },
                enabled = rowEnabled,
                label = stringResource(Res.string.gain),
                modifier = Modifier.weight(1f),
                onValidChange = { reportValidity("gain", it) }
            )
            OptionalIntegerInputField(
                value = edited.offset.takeIf { it >= 0 },
                onValueChange = { edited = edited.copy(offset = it ?: -1) },
                enabled = rowEnabled,
                label = stringResource(Res.string.sequence_offset),
                modifier = Modifier.weight(1f),
                onValidChange = { reportValidity("offset", it) }
            )
        }
        if (conflict) {
            SequenceInlineNotice(
                text = stringResource(Res.string.sequence_dialog_stale),
                isError = true,
                action = {
                    TextButton(onClick = {
                        snapshot = current
                        edited = current
                    }) {
                        Text(stringResource(Res.string.sequence_reload_latest))
                    }
                }
            )
        }
    }
}

@Composable
private fun DecimalInputField(
    value: Double,
    onValueChange: (Double) -> Unit,
    enabled: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    onValidChange: (Boolean) -> Unit = {}
) {
    var text by rememberSaveable { mutableStateOf(simpleNumber(value)) }
    val parsed = text.toDoubleOrNull()?.takeIf { it.isFinite() }
    LaunchedEffect(parsed != null) { onValidChange(parsed != null) }
    LaunchedEffect(value) {
        if (text.toDoubleOrNull()?.takeIf { it.isFinite() } != value) text = simpleNumber(value)
    }
    SequenceInputField(
        value = text,
        onValueChange = { next ->
            text = next
            next.toDoubleOrNull()?.takeIf { it.isFinite() }?.let(onValueChange)
        },
        enabled = enabled,
        label = label,
        isError = parsed == null,
        errorText = if (parsed == null) stringResource(Res.string.sequence_invalid_number) else null,
        keyboardType = KeyboardType.Decimal,
        modifier = modifier
    )
}

@Composable
private fun OptionalDecimalInputField(
    value: Double?,
    onValueChange: (Double?) -> Unit,
    enabled: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    onValidChange: (Boolean) -> Unit = {}
) {
    var text by rememberSaveable { mutableStateOf(value?.let(::simpleNumber).orEmpty()) }
    val valid = text.isBlank() || text.toDoubleOrNull()?.isFinite() == true
    LaunchedEffect(valid) { onValidChange(valid) }
    LaunchedEffect(value) {
        val current = text.toDoubleOrNull()?.takeIf { it.isFinite() }
        if ((text.isBlank() && value != null) || (text.isNotBlank() && current != value)) {
            text = value?.let(::simpleNumber).orEmpty()
        }
    }
    SequenceInputField(
        value = text,
        onValueChange = { next ->
            text = next
            if (next.isBlank()) onValueChange(null)
            else next.toDoubleOrNull()?.takeIf { it.isFinite() }?.let(onValueChange)
        },
        enabled = enabled,
        label = label,
        isError = !valid,
        errorText = if (!valid) stringResource(Res.string.sequence_invalid_number) else null,
        keyboardType = KeyboardType.Decimal,
        modifier = modifier
    )
}

@Composable
private fun IntegerInputField(
    value: Int,
    onValueChange: (Int) -> Unit,
    enabled: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    onValidChange: (Boolean) -> Unit = {}
) {
    var text by rememberSaveable { mutableStateOf(value.toString()) }
    val parsed = text.toIntOrNull()
    LaunchedEffect(parsed != null) { onValidChange(parsed != null) }
    LaunchedEffect(value) {
        if (text.toIntOrNull() != value) text = value.toString()
    }
    SequenceInputField(
        value = text,
        onValueChange = { next ->
            text = next
            next.toIntOrNull()?.let(onValueChange)
        },
        enabled = enabled,
        label = label,
        isError = parsed == null,
        errorText = if (parsed == null) stringResource(Res.string.sequence_invalid_integer) else null,
        keyboardType = KeyboardType.Number,
        modifier = modifier
    )
}

@Composable
private fun OptionalIntegerInputField(
    value: Int?,
    onValueChange: (Int?) -> Unit,
    enabled: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    onValidChange: (Boolean) -> Unit = {}
) {
    var text by rememberSaveable { mutableStateOf(value?.toString().orEmpty()) }
    val valid = text.isBlank() || text.toIntOrNull() != null
    LaunchedEffect(valid) { onValidChange(valid) }
    LaunchedEffect(value) {
        val current = text.toIntOrNull()
        if ((text.isBlank() && value != null) || (text.isNotBlank() && current != value)) {
            text = value?.toString().orEmpty()
        }
    }
    SequenceInputField(
        value = text,
        onValueChange = { next ->
            text = next
            if (next.isBlank()) onValueChange(null) else next.toIntOrNull()?.let(onValueChange)
        },
        enabled = enabled,
        label = label,
        isError = !valid,
        errorText = if (!valid) stringResource(Res.string.sequence_invalid_integer) else null,
        keyboardType = KeyboardType.Number,
        modifier = modifier
    )
}

fun simpleNumber(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()


@Composable
private fun ToggleLine(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    testTag: String,
    onChange: (Boolean) -> Unit
) {
    SequenceToggleChip(
        label = label,
        checked = checked,
        onCheckedChange = onChange,
        enabled = enabled,
        testTag = testTag
    )
}

private fun updateRow(
    draft: SimpleSequenceDraft,
    index: Int,
    row: SimpleExposureRow,
    onChange: (SimpleSequenceDraft) -> Unit
) {
    onChange(draft.copy(rows = draft.rows.mapIndexed { rowIndex, current -> if (rowIndex == index) row else current }))
}
