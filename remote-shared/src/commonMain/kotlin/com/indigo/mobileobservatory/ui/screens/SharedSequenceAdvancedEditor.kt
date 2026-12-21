@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.sequence.NinaNode
import com.indigo.mobileobservatory.sequence.SequenceSkyTarget
import com.indigo.mobileobservatory.sequence.SequenceSlot
import com.indigo.mobileobservatory.sequence.addSequenceNode
import com.indigo.mobileobservatory.sequence.addSequenceNodeAt
import com.indigo.mobileobservatory.sequence.applyDsoSkyTarget
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.catalog.validateSequence
import com.indigo.mobileobservatory.sequence.collectionNodes
import com.indigo.mobileobservatory.sequence.dsoPositionAngle
import com.indigo.mobileobservatory.sequence.dsoTargetName
import com.indigo.mobileobservatory.sequence.findSequenceNode
import com.indigo.mobileobservatory.sequence.setAllSequenceExpanded
import com.indigo.mobileobservatory.sequence.setSequenceField
import com.indigo.mobileobservatory.ui.screens.sequence.LocalSequenceDrag
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceAddPanel
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceArea
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceDragState
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceGlobalTriggers
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceTreeActions
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class AdvancedEditorActions(
    private val onEdit: ((NinaNode) -> Boolean) -> Unit,
    val undoEdit: () -> Unit,
    val redoEdit: () -> Unit,
    val setLocked: (Boolean) -> Unit,
    val load: (String) -> Unit,
    val save: (String) -> Unit,
    val saveSetTemplate: (String) -> Unit,
    val saveTargetSnippet: (String) -> Unit,
    val insertSetTemplate: (String, String) -> Unit,
    val insertSavedTarget: (String, String) -> Unit,
    val addTarget: (SequenceSkyTarget) -> Unit
) {
    fun editSequence(edit: (NinaNode) -> Boolean) = onEdit(edit)
}

private data class AddRequest(val parentId: String, val slot: SequenceSlot)

@Composable
fun SharedSequenceAdvancedEditor(
    runtime: AdvancedEditorActions,
    root: NinaNode,
    generation: Int,
    chinese: Boolean,
    landscape: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    locked: Boolean,
    templateNames: List<String>,
    setTemplateNames: List<String>,
    savedTargetNames: List<String>,
    runNodeId: String? = null,
    nodeStatus: Map<String, String> = emptyMap(),
    enabled: Boolean,
    hardware: SequenceHardwareSnapshot = SequenceHardwareSnapshot(),
    altitudeCurve: (Double, Double) -> List<Double> = { _, _ -> emptyList() },
    horizonCurve: (Double, Double) -> List<Double> = { _, _ -> emptyList() },
    readAltitude: ((Double, Double, (List<Double>) -> Unit) -> Unit)? = null,
    readPointing: ((String) -> Unit)? = null,
    chartColor: Color = MaterialTheme.colorScheme.primary,
    skyTarget: SequenceSkyTarget? = null,
    pointingRaHours: Double? = null,
    pointingDecDeg: Double? = null,
    modifier: Modifier = Modifier,
    templateAction: String = stringResource(Res.string.sequence_save),
    fileAction: (() -> Unit) -> Unit = { it() }
) {
    val drag = remember { SequenceDragState() }
    val density = LocalDensity.current
    val deleteRailWidth = 80.dp
    val deleteRailWidthPx = with(density) { deleteRailWidth.toPx() }
    val treeScroll = rememberScrollState()
    var selectedId by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf<AddRequest?>(null) }
    var editorOrigin by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(Rect.Zero) }
    val editing = enabled && !locked
    if (generation < 0) return
    LaunchedEffect(editing) {
        if (!editing) {
            drag.cancel()
            adding = null
        }
    }
    drag.gapPx = with(density) { 8.dp.toPx() }
    val issues = remember(generation, hardware, chinese) {
        validateSequence(root, hardware)
            .groupBy { it.nodeId.orEmpty() }
            .mapValues { entry ->
                entry.value.map { if (chinese) it.messageZh else it.messageEn }
            }
    }
    val actions = SequenceTreeActions(
        chinese = chinese,
        enabled = editing,
        selectedId = selectedId,
        issues = issues,
        altitudeCurve = altitudeCurve,
        horizonCurve = horizonCurve,
        readAltitude = readAltitude,
        chartColor = chartColor,
        skyTarget = skyTarget,
        filterNames = hardware.filterNames,
        pointingRaHours = pointingRaHours,
        pointingDecDeg = pointingDecDeg,
        runNodeId = runNodeId,
        nodeStatus = nodeStatus,
        onSelect = { id -> selectedId = if (selectedId == id) null else id },
        onAdd = { parent, slot -> adding = AddRequest(parent, slot) },
        onEdit = { runtime.editSequence(it) },
        onApplySkyTarget = { id ->
            if (skyTarget != null) runtime.editSequence {
                applyDsoSkyTarget(it, id, skyTarget.name, skyTarget.raHours, skyTarget.decDeg, skyTarget.positionAngleDeg)
            }
        },
        onApplyPointing = readPointing ?: { id ->
            val ra = pointingRaHours
            val dec = pointingDecDeg
            if (ra != null && dec != null) {
                runtime.editSequence { root ->
                    val node = findSequenceNode(root, id) ?: return@editSequence false
                    applyDsoSkyTarget(
                        root,
                        id,
                        dsoTargetName(node) ?: "Target",
                        ra,
                        dec,
                        dsoPositionAngle(node) ?: 0.0
                    )
                }
            }
        },
        onSaveTemplate = { id -> fileAction { runtime.saveSetTemplate(id) } },
        onSaveTarget = { id -> fileAction { runtime.saveTargetSnippet(id) } }
    )
    val areas = root.collectionNodes("Items")
    val start = areas.firstOrNull { it.className == "StartAreaContainer" }
    val targets = areas.firstOrNull { it.className == "TargetAreaContainer" }
    val end = areas.firstOrNull { it.className == "EndAreaContainer" }

    LaunchedEffect(drag.active) {
        if (!drag.active) return@LaunchedEffect
        val edge = with(density) { 64.dp.toPx() }
        while (isActive && drag.active) {
            drag.updateHover()
            val delta = when {
                drag.overTrash -> 0f
                viewport.height <= 0f -> 0f
                drag.point.y < viewport.top + edge -> -48f
                drag.point.y > viewport.bottom - edge -> 48f
                else -> 0f
            }
            if (delta != 0f) treeScroll.scrollBy(delta)
            delay(16)
        }
    }

    CompositionLocalProvider(LocalSequenceDrag provides drag) {
        Column(
            modifier.fillMaxSize().onGloballyPositioned { editorOrigin = it.positionInRoot() },
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            EditorBar(
                root = root,
                editing = editing,
                enabled = enabled,
                locked = locked,
                canUndo = canUndo,
                canRedo = canRedo,
                templateAction = templateAction,
                fileAction = fileAction,
                runtime = runtime
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("sequence_editor_content")
                    .onGloballyPositioned { coordinates ->
                        val bounds = coordinates.boundsInRoot()
                        drag.putTrash(
                            Rect(
                                left = bounds.right - deleteRailWidthPx,
                                top = bounds.top,
                                right = bounds.right,
                                bottom = bounds.bottom
                            )
                        )
                    }
            ) {
                Row(Modifier.fillMaxSize()) {
                    Box(
                        Modifier
                            .weight(if (landscape) 0.7f else 1f)
                            .fillMaxHeight()
                            .testTag("sequence_tree_scroll")
                            .onGloballyPositioned { viewport = it.boundsInRoot() }
                            .verticalScroll(treeScroll)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = { runtime.editSequence { setAllSequenceExpanded(it, false) } },
                                    enabled = editing,
                                    modifier = Modifier.testTag("sequence_collapse_all")
                                ) {
                                    Text(stringResource(Res.string.sequence_collapse_all))
                                }
                                TextButton(
                                    onClick = { runtime.editSequence { setAllSequenceExpanded(it, true) } },
                                    enabled = editing,
                                    modifier = Modifier.testTag("sequence_expand_all")
                                ) {
                                    Text(stringResource(Res.string.sequence_expand_all))
                                }
                            }
                            SequenceGlobalTriggers(root, actions)
                            if (start != null) {
                                SequenceArea(
                                    title = stringResource(Res.string.sequence_area_start),
                                    emptyHint = stringResource(Res.string.sequence_area_start_empty),
                                    area = start,
                                    targetArea = false,
                                    depth = 0,
                                    actions = actions
                                )
                            }
                            if (targets != null) {
                                SequenceArea(
                                    title = stringResource(Res.string.sequence_area_targets),
                                    emptyHint = stringResource(Res.string.sequence_area_targets_empty),
                                    area = targets,
                                    targetArea = true,
                                    depth = 0,
                                    actions = actions
                                )
                            }
                            if (end != null) {
                                SequenceArea(
                                    title = stringResource(Res.string.sequence_area_end),
                                    emptyHint = stringResource(Res.string.sequence_area_end_empty),
                                    area = end,
                                    targetArea = false,
                                    depth = 0,
                                    actions = actions
                                )
                            }
                        }
                    }
                    if (landscape) {
                        SequenceAddPanel(
                            slot = adding?.slot ?: SequenceSlot.Item,
                            chinese = chinese,
                            templates = templateNames,
                            onPickInstruction = { entry ->
                                val parent = adding?.parentId ?: start?.id
                                if (parent != null && editing) {
                                    runtime.editSequence { addSequenceNode(it, parent, entry.id) }
                                }
                            },
                            onPickTemplate = { name -> if (editing) fileAction { runtime.load(name) } },
                            skyTarget = skyTarget,
                            onAddSkyTarget = {
                                if (skyTarget != null && editing) {
                                    runtime.addTarget(skyTarget)
                                }
                            },
                            setTemplates = setTemplateNames,
                            savedTargets = savedTargetNames,
                            onInsertTemplate = { name ->
                                val parent = adding?.parentId ?: start?.id
                                if (parent != null && editing) fileAction { runtime.insertSetTemplate(parent, name) }
                            },
                            onInsertTarget = { name ->
                                val parent = adding?.parentId ?: targets?.id
                                if (parent != null && editing) fileAction { runtime.insertSavedTarget(parent, name) }
                            },
                            dragEnabled = editing,
                            onDropCatalog = { catalogId, parent, field, index ->
                                if (editing) {
                                    runtime.editSequence { addSequenceNodeAt(it, parent, catalogId, field, index) }
                                }
                            },
                            modifier = Modifier.weight(0.3f).fillMaxHeight().padding(start = 8.dp)
                        )
                    }
                }
                if (drag.active) {
                    DeleteDropRail(
                        hot = drag.overTrash,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(deleteRailWidth)
                            .fillMaxHeight()
                    )
                }
            }
            if (drag.active) {
                val local = drag.point - editorOrigin
                Popup(
                    alignment = Alignment.TopStart,
                    offset = IntOffset(local.x.toInt() + 36, local.y.toInt() - 20),
                    properties = PopupProperties(focusable = false)
                ) {
                    Surface(shadowElevation = 8.dp, color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text(drag.title, Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                }
            }
        }
    }

    val request = adding
    if (!landscape && request != null) {
        ModalBottomSheet(
            onDismissRequest = { adding = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            SequenceAddPanel(
                slot = request.slot,
                chinese = chinese,
                templates = templateNames,
                onPickInstruction = { entry ->
                    if (editing) runtime.editSequence { addSequenceNode(it, request.parentId, entry.id) }
                    adding = null
                },
                onPickTemplate = { name ->
                    if (editing) fileAction { runtime.load(name) }
                    adding = null
                },
                skyTarget = skyTarget,
                onAddSkyTarget = {
                    if (skyTarget != null && editing) {
                        runtime.addTarget(skyTarget)
                    }
                    adding = null
                },
                setTemplates = setTemplateNames,
                savedTargets = savedTargetNames,
                onInsertTemplate = { name ->
                    if (editing) fileAction { runtime.insertSetTemplate(request.parentId, name) }
                    adding = null
                },
                onInsertTarget = { name ->
                    if (editing) fileAction { runtime.insertSavedTarget(request.parentId, name) }
                    adding = null
                },
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            )
        }
    }
}

@Composable
private fun EditorBar(
    root: NinaNode,
    editing: Boolean,
    enabled: Boolean,
    locked: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    templateAction: String,
    fileAction: (() -> Unit) -> Unit,
    runtime: AdvancedEditorActions
) {
    val id = root.id
    var name by remember(id, root.textFieldSafe("Name")) { mutableStateOf(root.textFieldSafe("Name")) }
    val title: @Composable (Modifier) -> Unit = { modifier ->
        OutlinedTextField(
            value = name,
            onValueChange = { next ->
                name = next
                if (id != null && editing) runtime.editSequence { setSequenceField(it, id, "Name", next) }
            },
            enabled = editing,
            label = { Text(stringResource(Res.string.sequence_target_name)) },
            modifier = modifier, singleLine = true
        )
    }
    val tools: @Composable () -> Unit = {
        IconButton(onClick = runtime.undoEdit, enabled = editing && canUndo) {
            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(Res.string.sequence_undo))
        }
        IconButton(onClick = runtime.redoEdit, enabled = editing && canRedo) {
            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(Res.string.sequence_redo))
        }
        IconButton(onClick = { runtime.setLocked(!locked) }, enabled = enabled) {
            Icon(
                if (locked) Icons.Default.Lock else Icons.Default.LockOpen,
                contentDescription = stringResource(if (locked) Res.string.sequence_unlock else Res.string.sequence_lock)
            )
        }
        TextButton(
            onClick = { fileAction { runtime.save(name.ifBlank { "sequence" }) } },
            enabled = editing
        ) { Text(templateAction) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 480.dp) {
            Column {
                title(Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    tools()
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                title(Modifier.weight(1f))
                tools()
            }
        }
    }
}

@Composable
private fun DeleteDropRail(hot: Boolean, modifier: Modifier = Modifier) {
    val color = if (hot) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.surfaceVariant
    Surface(
        color = color,
        tonalElevation = 8.dp,
        modifier = modifier.testTag("sequence_delete_drop_target")
    ) {
        Column(
            Modifier.fillMaxSize().padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Default.Delete, contentDescription = stringResource(Res.string.sequence_delete))
            Text(
                stringResource(Res.string.sequence_drop_to_delete),
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

private fun NinaNode.textFieldSafe(name: String): String =
    (fields[name] as? com.indigo.mobileobservatory.sequence.NinaValue.Text)?.value.orEmpty()
