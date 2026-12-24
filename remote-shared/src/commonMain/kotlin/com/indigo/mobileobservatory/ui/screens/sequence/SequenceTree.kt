@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.indigo.mobileobservatory.ui.screens.sequence

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.sequence.NinaNode
import com.indigo.mobileobservatory.sequence.SequenceEditField
import com.indigo.mobileobservatory.sequence.SequenceSlot
import com.indigo.mobileobservatory.sequence.addSequenceNode
import com.indigo.mobileobservatory.sequence.catalog.FieldKind
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.childItems
import com.indigo.mobileobservatory.sequence.collectionNodes
import com.indigo.mobileobservatory.sequence.deleteSequenceNode
import com.indigo.mobileobservatory.sequence.SEQUENCE_TIME_PROVIDER_IDS
import com.indigo.mobileobservatory.sequence.SequenceSkyTarget
import com.indigo.mobileobservatory.sequence.dsoCoordinateText
import com.indigo.mobileobservatory.sequence.dsoDecDegrees
import com.indigo.mobileobservatory.sequence.dsoExposureSummary
import com.indigo.mobileobservatory.sequence.dsoPositionAngle
import com.indigo.mobileobservatory.sequence.dsoRaHours
import com.indigo.mobileobservatory.sequence.dsoTargetName
import com.indigo.mobileobservatory.sequence.duplicateSequenceNode
import com.indigo.mobileobservatory.sequence.editableFields
import com.indigo.mobileobservatory.sequence.enableOnlyMosaicPanel
import com.indigo.mobileobservatory.sequence.expressionNumber
import com.indigo.mobileobservatory.sequence.formatDecDegrees
import com.indigo.mobileobservatory.sequence.formatRaHours
import com.indigo.mobileobservatory.sequence.intField
import com.indigo.mobileobservatory.sequence.moveSequenceNode
import com.indigo.mobileobservatory.sequence.relocateSequenceNode
import com.indigo.mobileobservatory.sequence.resetSequenceProgress
import com.indigo.mobileobservatory.sequence.sequenceExpanded
import com.indigo.mobileobservatory.sequence.sequenceExpressionInputIsUnsupported
import com.indigo.mobileobservatory.sequence.sequenceFieldText
import com.indigo.mobileobservatory.sequence.sequenceHidesLoopSections
import com.indigo.mobileobservatory.sequence.sequenceInherited
import com.indigo.mobileobservatory.sequence.sequenceNodeDisabled
import com.indigo.mobileobservatory.sequence.sequenceNodeTitle
import com.indigo.mobileobservatory.sequence.sequenceParamSummary
import com.indigo.mobileobservatory.sequence.sequenceTimeProviderLabel
import com.indigo.mobileobservatory.sequence.setDsoCoordinatePart
import com.indigo.mobileobservatory.sequence.smartExposureFilterNode
import com.indigo.mobileobservatory.sequence.textField
import com.indigo.mobileobservatory.sequence.setSequenceDisabled
import com.indigo.mobileobservatory.sequence.setSequenceExpanded
import com.indigo.mobileobservatory.sequence.setSequenceField

internal data class SequenceTreeActions(
    val chinese: Boolean,
    val enabled: Boolean,
    val selectedId: String?,
    val issues: Map<String, List<String>>,
    val altitudeCurve: (Double, Double) -> List<Double>,
    val horizonCurve: (Double, Double) -> List<Double> = { _, _ -> emptyList() },
    val readAltitude: ((Double, Double, (List<Double>) -> Unit) -> Unit)? = null,
    val chartColor: Color,
    val skyTarget: SequenceSkyTarget? = null,
    val filterWheelConnected: Boolean = true,
    val filterNames: List<String> = emptyList(),
    val pointingRaHours: Double? = null,
    val pointingDecDeg: Double? = null,
    val runNodeId: String? = null,
    val nodeStatus: Map<String, String> = emptyMap(),
    val onSelect: (String) -> Unit,
    val onAdd: (String, SequenceSlot) -> Unit,
    val onEdit: ((NinaNode) -> Boolean) -> Unit,
    val isExpanded: (NinaNode) -> Boolean = ::sequenceExpanded,
    val onToggleExpanded: (String) -> Unit = {},
    val onEditDetails: (String) -> Unit = {},
    val onApplySkyTarget: (String) -> Unit = {},
    val onApplyPointing: (String) -> Unit = {},
    val onSaveTemplate: (String) -> Unit = {},
    val onSaveTarget: (String) -> Unit = {}
)

private val nestColors = listOf(
    Color(0xFF7E57C2),
    Color(0xFF26A69A),
    Color(0xFF5C6BC0),
    Color(0xFFEF6C00)
)

@Composable
internal fun SequenceArea(
    title: String,
    emptyHint: String,
    area: NinaNode,
    targetArea: Boolean,
    depth: Int,
    actions: SequenceTreeActions
) {
    val areaId = area.id
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("◆", color = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (areaId != null) {
                if (targetArea) {
                    TextButton(
                        onClick = { actions.onEdit { addSequenceNode(it, areaId, "DeepSkyObjectContainer") } },
                        enabled = actions.enabled
                    ) { Text(stringResource(Res.string.sequence_add_target)) }
                }
                TextButton(
                    onClick = { actions.onAdd(areaId, SequenceSlot.Item) },
                    enabled = actions.enabled
                ) { Text("＋") }
            }
        }
        NodeList(areaId, "Items", area.collectionNodes("Items"), emptyHint, depth, actions)
    }
}

@Composable
internal fun SequenceGlobalTriggers(root: NinaNode, actions: SequenceTreeActions) {
    val rootId = root.id
    val triggers = root.collectionNodes("Triggers")
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "◆ ${stringResource(Res.string.sequence_global_triggers)}",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f)
            )
            if (rootId != null) {
                TextButton(
                    onClick = { actions.onAdd(rootId, SequenceSlot.Trigger) },
                    enabled = actions.enabled
                ) { Text("＋") }
            }
        }
        NodeList(
            rootId,
            "Triggers",
            triggers,
            stringResource(Res.string.sequence_empty_triggers),
            0,
            actions
        )
    }
}

@Composable
private fun SequenceLoopSections(parentId: String, node: NinaNode, actions: SequenceTreeActions) {
    if (sequenceHidesLoopSections(node.className)) return
    SectionBlock("◆ ${stringResource(Res.string.sequence_triggers)}", parentId, "Triggers", node.collectionNodes("Triggers"), SequenceSlot.Trigger, actions)
    SectionBlock("≡ ${stringResource(Res.string.sequence_conditions)}", parentId, "Conditions", node.collectionNodes("Conditions"), SequenceSlot.Condition, actions)
}

@Composable
private fun SectionBlock(
    title: String,
    parentId: String,
    field: String,
    nodes: List<NinaNode>,
    slot: SequenceSlot,
    actions: SequenceTreeActions
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            TextButton(
                onClick = { actions.onAdd(parentId, slot) },
                enabled = actions.enabled
            ) { Text("＋") }
        }
        NodeList(
            parentId,
            field,
            nodes,
            if (slot == SequenceSlot.Trigger) stringResource(Res.string.sequence_add_trigger)
            else stringResource(Res.string.sequence_add_condition),
            0,
            actions
        )
    }
}

@Composable
private fun NodeList(
    parentId: String?,
    field: String,
    nodes: List<NinaNode>,
    emptyLabel: String?,
    depth: Int,
    actions: SequenceTreeActions
) {
    val drag = LocalSequenceDrag.current
    val armed = drag?.active == true && drag.field == field && drag.hoverParent == parentId && nodes.isEmpty()
    val highlight = if (armed) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent
    Column(
        Modifier.fillMaxWidth().dropList(parentId, field, nodes.size).drawBehind { drawRect(highlight) },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (nodes.isEmpty() && !emptyLabel.isNullOrBlank()) {
            Box(Modifier.fillMaxWidth().height(36.dp), contentAlignment = Alignment.CenterStart) {
                Text(emptyLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }
        }
        nodes.forEachIndexed { index, child ->
            val dragging = drag?.active == true && drag.nodeId == child.id
            Box(
                Modifier.fillMaxWidth().alpha(if (dragging) 0.4f else 1f)
                    .asDropRow(parentId, field, index, index == nodes.lastIndex)
            ) {
                when {
                    child.className == "DeepSkyObjectContainer" -> TargetBlock(child, depth, actions)
                    SequenceCatalog.isSet(child.className) || child.className.endsWith("Container") ->
                        NestedSet(child, depth, actions)
                    else -> InstructionRow(child, field, actions, showFields = true)
                }
            }
        }
    }
}

@Composable
private fun NestedSet(node: NinaNode, depth: Int, actions: SequenceTreeActions) {
    val id = node.id
    val expanded = actions.isExpanded(node)
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                drawRect(nestColors[depth % nestColors.size], size = Size(4.dp.toPx(), size.height))
            }
            .padding(start = 12.dp, top = 2.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        InstructionRow(node, "Items", actions, showFields = expanded, showFold = true)
        if (expanded && id != null) {
            SequenceLoopSections(id, node, actions)
            Text("≡ ${stringResource(Res.string.sequence_instructions)}", style = MaterialTheme.typography.labelLarge)
            NodeList(id, "Items", node.collectionNodes("Items"), stringResource(Res.string.sequence_empty), depth + 1, actions)
            TextButton(
                onClick = { actions.onAdd(id, SequenceSlot.Item) },
                enabled = actions.enabled,
                modifier = Modifier.testTag("sequence_add_item_$id")
            ) { Text(stringResource(Res.string.sequence_add_instruction)) }
        }
    }
}

@Composable
private fun TargetBlock(target: NinaNode, depth: Int, actions: SequenceTreeActions) {
    val id = target.id
    val expanded = actions.isExpanded(target)
    val name = dsoTargetName(target) ?: sequenceNodeTitle(target, actions.chinese)
    val ra = dsoRaHours(target)
    val dec = dsoDecDegrees(target)
    val coordinateSummary = buildString {
        if (ra != null) append(formatRaHours(ra)) else append("—")
        append("  ")
        if (dec != null) append(formatDecDegrees(dec))
        if (ra != null && dec != null) append("  ·  J2000")
    }
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                drawRect(nestColors[depth % nestColors.size], size = Size(4.dp.toPx(), size.height))
            }
            .padding(start = 12.dp, top = 2.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
            InstructionRow(
                node = target,
                field = "Items",
                actions = actions,
                showFields = false,
                showFold = true,
                customTitle = name,
                customSummary = coordinateSummary
            )
            if (expanded && id != null) {
                val exposures = dsoExposureSummary(target)
                if (exposures.isNotEmpty()) {
                    Text(stringResource(Res.string.sequence_exposure_summary), style = MaterialTheme.typography.labelLarge)
                    exposures.forEach { line ->
                        Text(
                            "${line.filter}  ${line.count}×${line.seconds}s  ${line.imageType}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
                if (ra != null && dec != null) {
                    val read = actions.readAltitude
                    var samples by remember(id, ra, dec, read) { mutableStateOf(emptyList<Double>()) }
                    if (read != null && samples.isEmpty()) {
                        TextButton(
                            onClick = { read(ra, dec) { samples = it } },
                            enabled = actions.enabled && ra in 0.0..24.0 && dec in -90.0..90.0
                        ) { Text(stringResource(Res.string.sequence_tree_altitude)) }
                    }
                    val curve = if (read != null) samples else actions.altitudeCurve(ra, dec)
                    val horizon = if (read == null) actions.horizonCurve(ra, dec) else emptyList()
                    if (curve.isNotEmpty()) {
                        SequenceSparkline(
                            values = curve,
                            color = actions.chartColor,
                            modifier = Modifier.fillMaxWidth().height(96.dp),
                            horizonSamples = if (horizon.size == curve.size) horizon else emptyList()
                        )
                    }
                }
                SequenceLoopSections(id, target, actions)
                Text("≡ ${stringResource(Res.string.sequence_instructions)}", style = MaterialTheme.typography.labelLarge)
                NodeList(id, "Items", target.collectionNodes("Items"), stringResource(Res.string.sequence_empty), depth + 1, actions)
                Button(
                    onClick = { actions.onAdd(id, SequenceSlot.Item) },
                    enabled = actions.enabled,
                    modifier = Modifier.testTag("sequence_add_item_$id")
                ) {
                    Text(stringResource(Res.string.sequence_add_instruction))
                }
            }
    }
}

internal fun sequenceNodeSummary(node: NinaNode, actions: SequenceTreeActions): String {
    val chinese = actions.chinese
    if (node.className == "SmartExposure" || node.className == "TakeManyExposures") {
        val filterNode = smartExposureFilterNode(node)
        val exposure = node.childItems().firstOrNull {
            it.className == "TakeExposure" || it.className == "TakeSubframeExposure"
        }
        val filter = filterNode?.textField("ComboBoxText")?.takeIf(String::isNotBlank)
        val customFilterSteps = filterNode == null &&
            node.childItems().any { it.className == "SwitchFilter" }
        val filterLabel = when {
            customFilterSteps -> if (chinese) "自定义滤镜步骤" else "Custom filter steps"
            filterNode != null && !actions.filterWheelConnected ->
                if (chinese) "需要滤镜轮" else "Filter wheel required"
            filter != null -> filter
            else -> if (chinese) "当前滤镜" else "Current filter"
        }
        val count = (expressionNumber(node, "Iterations") ?: 1.0).toInt()
        val seconds = exposure?.let { expressionNumber(it, "ExposureTime") } ?: 0.0
        val imageType = exposure?.textField("ImageType")?.takeIf { it != "LIGHT" }
        return buildList {
            add(filterLabel)
            if (seconds > 0.0) add("$count × ${formatCompactNumber(seconds)} s")
            if (imageType != null) add(imageType)
        }.joinToString(" · ")
    }
    return sequenceParamSummary(node, chinese)
}

private fun formatCompactNumber(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

@Composable
internal fun SequenceNodeEditFields(
    node: NinaNode,
    actions: SequenceTreeActions,
    refreshKey: Int = 0
) {
    val id = node.id ?: return
    if (node.className == "DeepSkyObjectContainer") {
        FieldEditor(node, SequenceEditField("TargetName", "目标名", "Target name"), actions, refreshKey = refreshKey)
        CoordinateHmsEditor(node, id, actions, refreshKey)
        FieldEditor(node, SequenceEditField("PositionAngle", "位置角", "Position angle"), actions, refreshKey = refreshKey)
        val sky = actions.skyTarget
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = { actions.onApplySkyTarget(id) },
                enabled = actions.enabled && sky != null
            ) {
                Text(
                    if (sky == null) stringResource(Res.string.sequence_from_star_map_empty)
                    else stringResource(Res.string.sequence_from_star_map, sky.name)
                )
            }
            TextButton(
                onClick = { actions.onApplyPointing(id) },
                enabled = actions.enabled && actions.pointingRaHours != null && actions.pointingDecDeg != null
            ) {
                Text(stringResource(Res.string.sequence_from_pointing))
            }
        }
        return
    }
    val inherited = sequenceInherited(node)
    val fields = editableFields(node).filter { spec ->
        spec.path != "ErrorBehavior" &&
            spec.path != "Attempts" &&
            !(inherited && spec.path in setOf("RAHours", "DecDegrees"))
    }
    EditableFieldGrid(node, fields, actions, refreshKey)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstructionRow(
    node: NinaNode,
    field: String,
    actions: SequenceTreeActions,
    showFields: Boolean,
    showFold: Boolean = true,
    customTitle: String? = null,
    customSummary: String? = null
) {
    val id = node.id
    val disabled = sequenceNodeDisabled(node)
    val expanded = id != null && actions.isExpanded(node)
    val title = customTitle ?: sequenceNodeTitle(node, actions.chinese)
    val summary = customSummary ?: sequenceNodeSummary(node, actions)
    val nodeIssues = id?.let { actions.issues[it] }.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (id != null) DragHandle(node, field, title, actions.enabled, actions.onEdit)
            if (showFold && id != null) {
                IconButton(
                    onClick = { actions.onToggleExpanded(id) },
                    modifier = Modifier.testTag("sequence_fold_$id")
                ) {
                    Icon(
                        if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (actions.chinese) {
                            if (expanded) "收起" else "展开"
                        } else if (expanded) "Collapse" else "Expand"
                    )
                }
            }
            Column(
                Modifier
                    .weight(1f)
                    .testTag("sequence_node_$id")
                    .clickable(enabled = id != null) {
                        if (id != null) {
                            actions.onSelect(id)
                            actions.onEditDetails(id)
                        }
                    }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        textDecoration = if (disabled) TextDecoration.LineThrough else TextDecoration.None,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).alpha(if (disabled) 0.55f else 1f)
                    )
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = if (actions.chinese) "编辑" else "Edit",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                if (summary.isNotBlank()) {
                    Text(
                        summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (disabled) MaterialTheme.colorScheme.outline
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (nodeIssues.isNotEmpty()) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = nodeIssues.first(),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
            }
            RunStatusIcon(id?.let { actions.nodeStatus[it] }, id == actions.runNodeId)
        }
        nodeIssues.take(2).forEach {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (expanded) {
            ActionBar(node, requireNotNull(id), actions)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionBar(node: NinaNode, id: String, actions: SequenceTreeActions) {
    val disabled = sequenceNodeDisabled(node)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (disabled) {
            Button(onClick = { actions.onEdit { setSequenceDisabled(it, id, false) } }, enabled = actions.enabled) {
                Text(stringResource(Res.string.sequence_enable))
            }
        } else {
            TextButton(onClick = { actions.onEdit { setSequenceDisabled(it, id, true) } }, enabled = actions.enabled) {
                Text(stringResource(Res.string.sequence_disable))
            }
        }
        TextButton(onClick = { actions.onEdit { resetSequenceProgress(it, id) } }, enabled = actions.enabled) {
            Text(stringResource(Res.string.sequence_reset_progress))
        }
        if (node.className == "DeepSkyObjectContainer" && node.intField("MosaicPanelNumber") != null) {
            TextButton(
                onClick = { actions.onEdit { enableOnlyMosaicPanel(it, id) } },
                enabled = actions.enabled
            ) {
                Text(stringResource(Res.string.sequence_only_this_panel))
            }
        }
        TextButton(onClick = { actions.onEdit { duplicateSequenceNode(it, id) } }, enabled = actions.enabled) {
            Text(stringResource(Res.string.sequence_copy))
        }
        TextButton(onClick = { actions.onEdit { moveSequenceNode(it, id, true) } }, enabled = actions.enabled) {
            Text(stringResource(Res.string.sequence_move_up))
        }
        TextButton(onClick = { actions.onEdit { moveSequenceNode(it, id, false) } }, enabled = actions.enabled) {
            Text(stringResource(Res.string.sequence_move_down))
        }
        TextButton(onClick = { actions.onEdit { deleteSequenceNode(it, id) } }, enabled = actions.enabled) {
            Text(stringResource(Res.string.sequence_delete))
        }
        if (SequenceCatalog.isSet(node.className) && node.className !in setOf(
                "SequenceRootContainer",
                "StartAreaContainer",
                "TargetAreaContainer",
                "EndAreaContainer"
            )
        ) {
            TextButton(onClick = { actions.onSaveTemplate(id) }, enabled = actions.enabled) {
                Text(stringResource(Res.string.sequence_save_as_template))
            }
        }
        if (node.className == "DeepSkyObjectContainer") {
            TextButton(onClick = { actions.onSaveTarget(id) }, enabled = actions.enabled) {
                Text(stringResource(Res.string.sequence_save_as_target))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ErrorBehaviorChips(node: NinaNode, id: String, actions: SequenceTreeActions) {
    val current = sequenceFieldText(node, "ErrorBehavior").ifBlank { "0" }
    val options = listOf(
        "0" to stringResource(Res.string.sequence_error_continue),
        "1" to stringResource(Res.string.sequence_error_skip_set),
        "2" to stringResource(Res.string.sequence_error_abort),
        "3" to stringResource(Res.string.sequence_error_skip_end)
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = current == value,
                onClick = { if (actions.enabled) actions.onEdit { setSequenceField(it, id, "ErrorBehavior", value) } },
                label = { Text(label) },
                enabled = actions.enabled
            )
        }
    }
}

@Composable
internal fun SequenceErrorBehaviorEditor(
    node: NinaNode,
    actions: SequenceTreeActions
) {
    val id = node.id ?: return
    if (node.className in setOf(
            "SequenceRootContainer",
            "StartAreaContainer",
            "TargetAreaContainer",
            "EndAreaContainer",
            "LoopCondition"
        )
    ) return
    Text(
        if (actions.chinese) "出错后" else "On error",
        style = MaterialTheme.typography.labelLarge
    )
    ErrorBehaviorChips(node, id, actions)
    FieldEditor(
        node,
        SequenceEditField("Attempts", "重试", "Attempts"),
        actions,
        Modifier.fillMaxWidth()
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditableFieldGrid(
    node: NinaNode,
    fields: List<SequenceEditField>,
    actions: SequenceTreeActions,
    refreshKey: Int = 0
) {
    if (fields.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 8.dp
        val twoColumns = maxWidth >= 300.dp
        // Split in whole pixels: halving in dp rounds each field up when the remaining pixel
        // count is odd (8dp is 21px at 2.625x), so two fields plus the gap overflow by 1px
        // and FlowRow wraps the second field.
        val density = LocalDensity.current
        val compactWidth = if (twoColumns) with(density) {
            ((constraints.maxWidth - gap.roundToPx()) / 2).toDp()
        } else maxWidth
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = 2
        ) {
            fields.forEach { field ->
                val modifier = if (twoColumns && compactSequenceField(node, field)) {
                    Modifier.width(compactWidth)
                } else {
                    Modifier.fillMaxWidth()
                }
                FieldEditor(node, field, actions, modifier, refreshKey)
            }
        }
    }
}

private fun compactSequenceField(node: NinaNode, field: SequenceEditField): Boolean {
    if (field.path == "Attempts") return true
    val spec = SequenceCatalog.specByClass(node.className)
        ?.fields
        ?.firstOrNull { it.editPath == field.path }
        ?: return false
    if (spec.kind != FieldKind.Number && spec.kind != FieldKind.Expression) return false
    val value = sequenceFieldText(node, field.path)
    return value.isBlank() || value.toDoubleOrNull() != null
}

@Composable
private fun FieldEditor(
    node: NinaNode,
    field: SequenceEditField,
    actions: SequenceTreeActions,
    modifier: Modifier = Modifier.fillMaxWidth(),
    refreshKey: Int = 0
) {
    val id = node.id ?: return
    val spec = SequenceCatalog.specByClass(node.className)?.fields?.firstOrNull { it.editPath == field.path }
    var text by remember(node, field.path) { mutableStateOf(sequenceFieldText(node, field.path)) }
    LaunchedEffect(refreshKey) {
        text = sequenceFieldText(node, field.path)
    }
    val label = (if (actions.chinese) field.labelZh else field.labelEn) + (spec?.unit?.let { " ($it)" } ?: "")
    if (field.path == "ImageType") {
        ChoiceChips(
            options = listOf("LIGHT", "FLAT", "DARK", "BIAS", "SNAPSHOT").map { it to it },
            selected = text,
            enabled = actions.enabled,
            modifier = modifier,
            onPick = { value ->
                text = value
                actions.onEdit { setSequenceField(it, id, field.path, value) }
            }
        )
        return
    }
    if (field.path == "TrackingMode") {
        val options = listOf(
            "0" to stringResource(Res.string.sequence_track_sidereal),
            "1" to stringResource(Res.string.sequence_track_lunar),
            "2" to stringResource(Res.string.sequence_track_solar),
            "3" to stringResource(Res.string.sequence_track_king),
            "5" to stringResource(Res.string.sequence_track_stopped)
        )
        ChoiceChips(
            options = options,
            selected = text.ifBlank { "0" },
            enabled = actions.enabled,
            modifier = modifier,
            onPick = { value ->
                text = value
                actions.onEdit { setSequenceField(it, id, field.path, value) }
            }
        )
        return
    }
    if (field.path == "Binning") {
        ChoiceChips(
            options = listOf("1x1", "2x2", "3x3", "4x4").map { it to it },
            selected = text.ifBlank { "1x1" },
            enabled = actions.enabled,
            modifier = modifier,
            onPick = { value ->
                text = value
                actions.onEdit { setSequenceField(it, id, field.path, value) }
            }
        )
        return
    }
    if (field.path == "ComboBoxText" && actions.filterNames.isNotEmpty()) {
        ChoiceChips(
            options = actions.filterNames.map { name -> name to name },
            selected = text,
            enabled = actions.enabled,
            modifier = modifier,
            onPick = { value ->
                text = value
                actions.onEdit { setSequenceField(it, id, field.path, value) }
            }
        )
        return
    }
    if (field.path == "SelectedProvider") {
        ChoiceChips(
            options = SEQUENCE_TIME_PROVIDER_IDS.map { provider ->
                provider to sequenceTimeProviderLabel(provider, actions.chinese)
            },
            selected = text.ifBlank { "TimeProvider" },
            enabled = actions.enabled,
            modifier = modifier,
            onPick = { value ->
                text = value
                actions.onEdit { setSequenceField(it, id, field.path, value) }
            }
        )
        return
    }
    if (spec?.kind == FieldKind.Bool) {
        Box(modifier) {
            FilterChip(
                selected = text.equals("true", ignoreCase = true),
                onClick = {
                    val next = if (text.equals("true", ignoreCase = true)) "false" else "true"
                    text = next
                    if (actions.enabled) actions.onEdit { setSequenceField(it, id, field.path, next) }
                },
                label = { Text(label) },
                enabled = actions.enabled
            )
        }
        return
    }
    val unsupported = spec?.kind == FieldKind.Expression &&
        sequenceExpressionInputIsUnsupported(text)
    OutlinedTextField(
        value = text,
        onValueChange = { next ->
            text = next
            if (actions.enabled) actions.onEdit { setSequenceField(it, id, field.path, next) }
        },
        enabled = actions.enabled,
        label = { Text(label) },
        supportingText = if (unsupported) {
            { Text(stringResource(Res.string.sequence_expression_unsupported)) }
        } else {
            null
        },
        isError = unsupported ||
            (spec?.min != null && text.toDoubleOrNull()?.let { it < spec.min } == true) ||
            (spec?.max != null && text.toDoubleOrNull()?.let { it > spec.max } == true),
        modifier = modifier.testTag("sequence_field_${id}_${field.path}")
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceChips(
    options: List<Pair<String, String>>,
    selected: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onPick: (String) -> Unit
) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = selected == value,
                onClick = { if (enabled) onPick(value) },
                label = { Text(label) },
                enabled = enabled
            )
        }
    }
}

@Composable
private fun CoordinateHmsEditor(
    target: NinaNode,
    id: String,
    actions: SequenceTreeActions,
    refreshKey: Int = 0
) {
    Text(stringResource(Res.string.sequence_ra_hms), style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CoordinatePartField(target, id, "RAHours", "h", actions, Modifier.weight(1f), refreshKey)
        CoordinatePartField(target, id, "RAMinutes", "m", actions, Modifier.weight(1f), refreshKey)
        CoordinatePartField(target, id, "RASeconds", "s", actions, Modifier.weight(1f), refreshKey)
    }
    Text(stringResource(Res.string.sequence_dec_dms), style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CoordinatePartField(target, id, "DecDegrees", "°", actions, Modifier.weight(1f), refreshKey)
        CoordinatePartField(target, id, "DecMinutes", "′", actions, Modifier.weight(1f), refreshKey)
        CoordinatePartField(target, id, "DecSeconds", "″", actions, Modifier.weight(1f), refreshKey)
    }
}

@Composable
private fun CoordinatePartField(
    target: NinaNode,
    id: String,
    part: String,
    unit: String,
    actions: SequenceTreeActions,
    modifier: Modifier = Modifier,
    refreshKey: Int = 0
) {
    var text by remember(target, part) { mutableStateOf(dsoCoordinateText(target, part)) }
    LaunchedEffect(refreshKey) {
        text = dsoCoordinateText(target, part)
    }
    OutlinedTextField(
        value = text,
        onValueChange = { next ->
            text = next
            if (actions.enabled) actions.onEdit { setDsoCoordinatePart(it, id, part, next) }
        },
        enabled = actions.enabled,
        label = { Text(unit) },
        modifier = modifier
    )
}

@Composable
private fun RunStatusIcon(status: String?, running: Boolean) {
    when {
        running || status == "RUNNING" -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        status == "FINISHED" -> Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        status == "FAILED" -> Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
        status == "SKIPPED" -> Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun DragHandle(
    node: NinaNode,
    field: String,
    title: String,
    enabled: Boolean,
    onEdit: ((NinaNode) -> Boolean) -> Unit
) {
    val drag = LocalSequenceDrag.current ?: return
    val coords = remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    val currentEdit by androidx.compose.runtime.rememberUpdatedState(onEdit)
    Box(
        Modifier
            .size(48.dp)
            .testTag("sequence_drag_${node.id}")
            .onGloballyPositioned { coords.value = it }
            .pointerInput(node.id, field, enabled) {
            if (!enabled) return@pointerInput
            trackDrag(
                onStart = { local ->
                    val layout = coords.value ?: return@trackDrag
                    drag.begin(node, field, title, layout.localToRoot(local))
                },
                onMove = { delta ->
                    drag.point += delta
                    drag.updateHover()
                },
                onEnd = {
                    val id = drag.nodeId
                    val trash = drag.overTrash
                    val parent = drag.hoverParent
                    val targetField = drag.field
                    val index = drag.hoverIndex
                    drag.cancel()
                    if (id != null && trash) {
                        currentEdit { deleteSequenceNode(it, id) }
                    } else if (id != null && parent != null) {
                        currentEdit { relocateSequenceNode(it, id, parent, targetField, index) }
                    }
                }
            )
        },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Default.DragHandle,
            contentDescription = stringResource(Res.string.sequence_drag),
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.outline
        )
    }
}

internal suspend fun PointerInputScope.trackClickOrDrag(
    slop: Float,
    onClick: () -> Unit,
    onStart: (Offset) -> Unit,
    onMove: (Offset) -> Unit,
    onEnd: () -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        val pointerId = down.id
        var dragging = false
        var last = down.position
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
            if (!change.pressed) {
                if (dragging) onEnd() else onClick()
                break
            }
            val delta = change.position - change.previousPosition
            if (!dragging) {
                val travel = (change.position - down.position).getDistance()
                if (travel >= slop) {
                    dragging = true
                    onStart(last)
                    onMove(change.position - last)
                    last = change.position
                }
            } else if (delta != Offset.Zero) {
                onMove(delta)
            }
            change.consume()
        }
    }
}

internal suspend fun PointerInputScope.trackDrag(
    onStart: (Offset) -> Unit,
    onMove: (Offset) -> Unit,
    onEnd: () -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        onStart(down.position)
        val pointerId = down.id
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
            if (!change.pressed) {
                onEnd()
                break
            }
            val delta = change.position - change.previousPosition
            if (delta != Offset.Zero) onMove(delta)
            change.consume()
        }
    }
}

@Composable
internal fun Modifier.dropList(parentId: String?, field: String, count: Int): Modifier {
    val drag = LocalSequenceDrag.current ?: return this
    if (parentId == null) return this
    return this.onGloballyPositioned { drag.putList(parentId, field, count, it.boundsInRoot()) }
}

@Composable
internal fun Modifier.asDropRow(parentId: String?, field: String, index: Int, last: Boolean): Modifier {
    val drag = LocalSequenceDrag.current ?: return this
    if (parentId == null) return this
    val color = MaterialTheme.colorScheme.primary
    return this
        .onGloballyPositioned { drag.putRow(parentId, field, index, it.boundsInRoot()) }
        .drawBehind {
            if (!drag.active || drag.field != field || drag.hoverParent != parentId) return@drawBehind
            val stroke = 4.dp.toPx()
            if (drag.hoverIndex == index) drawRect(color, size = Size(size.width, stroke))
            if (last && drag.hoverIndex == index + 1) {
                drawRect(color, topLeft = Offset(0f, size.height - stroke), size = Size(size.width, stroke))
            }
        }
}

@Composable
internal fun SequenceSparkline(
    values: List<Double>,
    color: Color,
    modifier: Modifier,
    horizonSamples: List<Double> = emptyList()
) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val hasHorizon = horizonSamples.size == values.size
        val min = if (hasHorizon) {
            minOf(values.min(), horizonSamples.min(), 0.0)
        } else {
            values.min()
        }
        val max = if (hasHorizon) {
            maxOf(values.max(), horizonSamples.max(), 10.0)
        } else {
            values.max()
        }
        val span = (max - min).takeIf { it > 1e-6 } ?: 1.0
        val denom = (values.size - 1).coerceAtLeast(1)
        fun yFor(value: Double): Float =
            (size.height - ((value - min) / span).toFloat() * size.height).coerceIn(0f, size.height)

        if (hasHorizon) {
            val fillPath = Path()
            val ridgePath = Path()
            horizonSamples.forEachIndexed { index, altitude ->
                val x = size.width * index / denom
                val y = yFor(altitude)
                if (index == 0) {
                    fillPath.moveTo(x, size.height)
                    fillPath.lineTo(x, y)
                    ridgePath.moveTo(x, y)
                } else {
                    fillPath.lineTo(x, y)
                    ridgePath.lineTo(x, y)
                }
            }
            fillPath.lineTo(size.width, size.height)
            fillPath.close()
            drawPath(fillPath, Color(0xFF1B3454).copy(alpha = 0.44f))
            drawPath(ridgePath, Color(0xFF67D2FF).copy(alpha = 0.90f), style = Stroke(width = 2f))
        }

        val path = Path()
        values.forEachIndexed { index, value ->
            val x = size.width * index / denom
            val y = yFor(value)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 3f))
    }
}
