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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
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
    val enclosingTarget: (String) -> NinaNode? = { null },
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

private val redNightNestColors = listOf(
    Color(0xFFC63F35),
    Color(0xFF9E2B24),
    Color(0xFFE05A4F),
    Color(0xFF7D221C)
)

@Composable
private fun sequenceNestColor(depth: Int): Color {
    val palette = if (com.indigo.mobileobservatory.ui.theme.ObservatoryTheme.redNight) {
        redNightNestColors
    } else {
        nestColors
    }
    return palette[depth % palette.size]
}

@Composable
internal fun SequenceArea(
    title: String,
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
                IconButton(
                    onClick = { actions.onAdd(areaId, SequenceSlot.Item) },
                    enabled = actions.enabled,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = stringResource(Res.string.sequence_add_instruction),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        NodeList(areaId, "Items", area.collectionNodes("Items"), depth, actions)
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
                IconButton(
                    onClick = { actions.onAdd(rootId, SequenceSlot.Trigger) },
                    enabled = actions.enabled,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = stringResource(Res.string.sequence_add_trigger),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        NodeList(
            rootId,
            "Triggers",
            triggers,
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
            IconButton(
                onClick = { actions.onAdd(parentId, slot) },
                enabled = actions.enabled,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = if (slot == SequenceSlot.Trigger) {
                        stringResource(Res.string.sequence_add_trigger)
                    } else {
                        stringResource(Res.string.sequence_add_condition)
                    },
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        NodeList(
            parentId,
            field,
            nodes,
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
    depth: Int,
    actions: SequenceTreeActions
) {
    val drag = LocalSequenceDrag.current
    val acceptsEmptyDrop = drag?.active == true && drag.field == field && nodes.isEmpty()
    val armed = acceptsEmptyDrop && drag?.hoverParent == parentId
    val highlight = if (armed) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent
    Column(
        Modifier.fillMaxWidth().dropList(parentId, field, nodes.size).drawBehind { drawRect(highlight) },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (acceptsEmptyDrop) {
            Box(Modifier.fillMaxWidth().height(36.dp))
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
    val accentColor = sequenceNestColor(depth)
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                drawRect(accentColor, size = Size(4.dp.toPx(), size.height))
            }
            .padding(start = 12.dp, top = 2.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        InstructionRow(node, "Items", actions, showFields = expanded, showFold = true)
        if (expanded && id != null) {
            SequenceLoopSections(id, node, actions)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "≡ ${stringResource(Res.string.sequence_instructions)}",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { actions.onAdd(id, SequenceSlot.Item) },
                    enabled = actions.enabled,
                    modifier = Modifier.size(32.dp).testTag("sequence_add_item_$id")
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = stringResource(Res.string.sequence_add_instruction),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            NodeList(id, "Items", node.collectionNodes("Items"), depth + 1, actions)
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
    var showAltitude by remember(id) { mutableStateOf(false) }
    val coordinateSummary = buildString {
        if (ra != null) append(formatRaHours(ra)) else append("—")
        append("  ")
        if (dec != null) append(formatDecDegrees(dec))
        if (ra != null && dec != null) append("  ·  J2000")
    }
    val accentColor = sequenceNestColor(depth)
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                drawRect(accentColor, size = Size(4.dp.toPx(), size.height))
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
                customSummary = coordinateSummary,
                altitudeExpanded = showAltitude,
                onToggleAltitude = if (ra != null && dec != null) {
                    { showAltitude = !showAltitude }
                } else null
            )
            if (expanded && id != null) {
                if (showAltitude && ra != null && dec != null) {
                    val read = actions.readAltitude
                    var samples by remember(id, ra, dec, read) { mutableStateOf(emptyList<Double>()) }
                    LaunchedEffect(showAltitude, id, ra, dec, read, actions.enabled) {
                        if (read != null && samples.isEmpty() && actions.enabled && ra in 0.0..24.0 && dec in -90.0..90.0) {
                            read(ra, dec) { samples = it }
                        }
                    }
                    val curve = if (read != null) samples else actions.altitudeCurve(ra, dec)
                    val horizon = if (read == null) actions.horizonCurve(ra, dec) else emptyList()
                    if (curve.isNotEmpty()) {
                        val maxAlt = curve.maxOrNull()?.toInt()
                        val minAlt = curve.minOrNull()?.toInt()
                        val twilightLabel = if (actions.chinese) {
                            "天文昏影 — 天文晨光 · 高度 ${minAlt ?: 0}°..${maxAlt ?: 0}°"
                        } else {
                            "Astro dusk — dawn · Alt ${minAlt ?: 0}°..${maxAlt ?: 0}°"
                        }
                        Text(
                            twilightLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SequenceSparkline(
                            values = curve,
                            color = actions.chartColor,
                            modifier = Modifier.fillMaxWidth().height(96.dp),
                            horizonSamples = if (horizon.size == curve.size) horizon else emptyList()
                        )
                    }
                }
                SequenceLoopSections(id, target, actions)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "≡ ${stringResource(Res.string.sequence_instructions)}",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { actions.onAdd(id, SequenceSlot.Item) },
                        enabled = actions.enabled,
                        modifier = Modifier.size(32.dp).testTag("sequence_add_item_$id")
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = stringResource(Res.string.sequence_add_instruction),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                NodeList(id, "Items", target.collectionNodes("Items"), depth + 1, actions)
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
    val summary = sequenceParamSummary(node, chinese)
    if (sequenceInherited(node)) {
        val targetName = node.id
            ?.let(actions.enclosingTarget)
            ?.let(::dsoTargetName)
            ?.takeIf(String::isNotBlank)
        if (targetName != null) return "$summary · $targetName"
    }
    return summary
}

private fun formatCompactNumber(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstructionRow(
    node: NinaNode,
    field: String,
    actions: SequenceTreeActions,
    showFields: Boolean,
    showFold: Boolean = true,
    customTitle: String? = null,
    customSummary: String? = null,
    altitudeExpanded: Boolean = false,
    onToggleAltitude: (() -> Unit)? = null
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
                    modifier = Modifier.size(32.dp).testTag("sequence_fold_$id")
                ) {
                    Icon(
                        if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (actions.chinese) {
                            if (expanded) "收起" else "展开"
                        } else if (expanded) "Collapse" else "Expand",
                        modifier = Modifier.size(18.dp)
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
        if (expanded) {
            nodeIssues.take(2).forEach {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            ActionBar(node, requireNotNull(id), actions, altitudeExpanded, onToggleAltitude)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionBar(
    node: NinaNode,
    id: String,
    actions: SequenceTreeActions,
    altitudeExpanded: Boolean = false,
    onToggleAltitude: (() -> Unit)? = null
) {
    val disabled = sequenceNodeDisabled(node)
    val iconTint = MaterialTheme.colorScheme.onSurfaceVariant
    val canSaveTemplate = SequenceCatalog.isSet(node.className) && node.className !in setOf(
        "SequenceRootContainer",
        "StartAreaContainer",
        "TargetAreaContainer",
        "EndAreaContainer"
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (canSaveTemplate) {
            ActionIconButton(
                icon = Icons.Filled.Save,
                contentDescription = stringResource(Res.string.sequence_save_as_template),
                enabled = actions.enabled,
                tint = iconTint,
                onClick = { actions.onSaveTemplate(id) }
            )
        }
        if (node.className == "DeepSkyObjectContainer") {
            ActionIconButton(
                icon = Icons.Filled.GpsFixed,
                contentDescription = stringResource(Res.string.sequence_save_as_target),
                enabled = actions.enabled,
                tint = iconTint,
                onClick = { actions.onSaveTarget(id) }
            )
        }
        ActionIconButton(
            icon = PowerToggleIcon,
            contentDescription = stringResource(
                if (disabled) Res.string.sequence_enable else Res.string.sequence_disable
            ),
            enabled = actions.enabled,
            tint = if (disabled) MaterialTheme.colorScheme.error else iconTint,
            onClick = { actions.onEdit { setSequenceDisabled(it, id, !disabled) } }
        )
        ActionIconButton(
            icon = Icons.Filled.DeleteOutline,
            contentDescription = stringResource(Res.string.sequence_delete),
            enabled = actions.enabled,
            tint = iconTint,
            onClick = { actions.onEdit { deleteSequenceNode(it, id) } }
        )
        ActionIconButton(
            icon = Icons.Default.Refresh,
            contentDescription = stringResource(Res.string.sequence_reset_progress),
            enabled = actions.enabled,
            tint = iconTint,
            onClick = { actions.onEdit { resetSequenceProgress(it, id) } }
        )
        ActionIconButton(
            icon = DuplicateNodeIcon,
            contentDescription = stringResource(Res.string.sequence_copy),
            enabled = actions.enabled,
            tint = iconTint,
            onClick = { actions.onEdit { duplicateSequenceNode(it, id) } }
        )
        ActionIconButton(
            icon = Icons.Filled.ArrowDropUp,
            contentDescription = stringResource(Res.string.sequence_move_up),
            enabled = actions.enabled,
            tint = iconTint,
            onClick = { actions.onEdit { moveSequenceNode(it, id, true) } }
        )
        ActionIconButton(
            icon = Icons.Default.ArrowDropDown,
            contentDescription = stringResource(Res.string.sequence_move_down),
            enabled = actions.enabled,
            tint = iconTint,
            onClick = { actions.onEdit { moveSequenceNode(it, id, false) } }
        )
        if (onToggleAltitude != null) {
            ActionIconButton(
                icon = AltitudeChartIcon,
                contentDescription = stringResource(Res.string.sequence_tree_altitude),
                enabled = actions.readAltitude == null || actions.enabled,
                tint = if (altitudeExpanded) MaterialTheme.colorScheme.primary else iconTint,
                onClick = onToggleAltitude
            )
        }
        if (node.className == "DeepSkyObjectContainer" && node.intField("MosaicPanelNumber") != null) {
            ActionIconButton(
                icon = Icons.Filled.FilterCenterFocus,
                contentDescription = stringResource(Res.string.sequence_only_this_panel),
                enabled = actions.enabled,
                tint = iconTint,
                onClick = { actions.onEdit { enableOnlyMosaicPanel(it, id) } }
            )
        }
    }
}

@Composable
private fun ActionIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(32.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(18.dp),
            tint = if (enabled) tint else tint.copy(alpha = 0.38f)
        )
    }
}

private val PowerToggleIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "PowerToggle",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(13f, 3f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(10f)
            horizontalLineToRelative(2f)
            close()
            moveTo(17.83f, 5.17f)
            lineToRelative(-1.42f, 1.42f)
            curveTo(17.99f, 7.86f, 19f, 9.81f, 19f, 12f)
            curveToRelative(0f, 3.87f, -3.13f, 7f, -7f, 7f)
            reflectiveCurveToRelative(-7f, -3.13f, -7f, -7f)
            curveToRelative(0f, -2.19f, 1.01f, -4.14f, 2.58f, -5.42f)
            lineTo(6.17f, 5.17f)
            curveTo(4.23f, 6.82f, 3f, 9.26f, 3f, 12f)
            curveToRelative(0f, 4.97f, 4.03f, 9f, 9f, 9f)
            reflectiveCurveToRelative(9f, -4.03f, 9f, -9f)
            curveToRelative(0f, -2.74f, -1.23f, -5.18f, -3.17f, -6.83f)
            close()
        }
    }.build()
}

private val AltitudeChartIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "AltitudeChart",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(3.5f, 18.49f)
            lineToRelative(6f, -6.01f)
            lineToRelative(4f, 4f)
            lineTo(22f, 6.92f)
            lineToRelative(-1.41f, -1.41f)
            lineToRelative(-7.09f, 7.97f)
            lineToRelative(-4f, -4f)
            lineTo(2f, 16.99f)
            close()
        }
    }.build()
}

private val DuplicateNodeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "DuplicateNode",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(16f, 1f)
            horizontalLineTo(4f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(14f)
            horizontalLineToRelative(2f)
            verticalLineTo(3f)
            horizontalLineToRelative(12f)
            verticalLineTo(1f)
            close()
            moveTo(19f, 5f)
            horizontalLineTo(8f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(14f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(11f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineTo(7f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(19f, 21f)
            horizontalLineTo(8f)
            verticalLineTo(7f)
            horizontalLineToRelative(11f)
            verticalLineToRelative(14f)
            close()
        }
    }.build()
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
            .size(width = 28.dp, height = 36.dp)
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
    val redNight = com.indigo.mobileobservatory.ui.theme.ObservatoryTheme.redNight
    val horizonFillColor = if (redNight) {
        com.indigo.mobileobservatory.ui.theme.ObservatoryTheme.colors.status.active.copy(alpha = 0.28f)
    } else {
        Color(0xFF1B3454).copy(alpha = 0.44f)
    }
    val horizonRidgeColor = if (redNight) {
        com.indigo.mobileobservatory.ui.theme.ObservatoryTheme.colors.status.ready.copy(alpha = 0.85f)
    } else {
        Color(0xFF67D2FF).copy(alpha = 0.90f)
    }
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
            drawPath(fillPath, horizonFillColor)
            drawPath(ridgePath, horizonRidgeColor, style = Stroke(width = 2f))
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
