@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.text.style.TextOverflow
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
import com.indigo.mobileobservatory.sequence.applySequenceNodeEdit
import com.indigo.mobileobservatory.sequence.applyDsoSkyTarget
import com.indigo.mobileobservatory.sequence.childItems
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.catalog.validateSequence
import com.indigo.mobileobservatory.sequence.collectionNodes
import com.indigo.mobileobservatory.sequence.copySequenceNodeForEdit
import com.indigo.mobileobservatory.sequence.dsoPositionAngle
import com.indigo.mobileobservatory.sequence.dsoTargetName
import com.indigo.mobileobservatory.sequence.findSequenceNode
import com.indigo.mobileobservatory.sequence.setAllSequenceExpanded
import com.indigo.mobileobservatory.sequence.setSequenceField
import com.indigo.mobileobservatory.sequence.smartExposureFilterNode
import com.indigo.mobileobservatory.sequence.sequenceExpanded
import com.indigo.mobileobservatory.sequence.sequenceEnclosingTarget
import com.indigo.mobileobservatory.sequence.sequenceNodeTitle
import com.indigo.mobileobservatory.sequence.setSmartExposureFilter
import com.indigo.mobileobservatory.sequence.textField
import com.indigo.mobileobservatory.ui.screens.sequence.LocalSequenceDrag
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceAddPanel
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceArea
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceDragState
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceGlobalTriggers
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceErrorBehaviorEditor
import com.indigo.mobileobservatory.ui.screens.sequence.SequenceNodeEditFields
import com.indigo.mobileobservatory.ui.screens.sequence.sequenceNodeSummary
import com.indigo.mobileobservatory.ui.components.SequenceDropdownField
import com.indigo.mobileobservatory.ui.components.SequenceEditorDialog
import com.indigo.mobileobservatory.ui.components.SequenceFormCard
import com.indigo.mobileobservatory.ui.components.SequenceFormSection
import com.indigo.mobileobservatory.ui.components.SequenceInlineNotice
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
    val renameSnippet: ((kind: String, oldName: String, newName: String) -> Unit)? = null,
    val deleteSnippet: ((kind: String, name: String) -> Unit)? = null,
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
    canToggleLock: Boolean = enabled,
    showEditorBar: Boolean = true,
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
    var editingNodeId by remember(root) { mutableStateOf<String?>(null) }
    val expandedOverrides = remember(root) { mutableStateMapOf<String, Boolean>() }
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
    fun isNodeExpanded(node: NinaNode): Boolean =
        node.id?.let { expandedOverrides[it] }
            ?: (node.fields["IsExpanded"] as? com.indigo.mobileobservatory.sequence.NinaValue.Bool)?.value
            ?: false
    fun toggleNodeExpanded(id: String) {
        val node = findSequenceNode(root, id) ?: return
        expandedOverrides[id] = !isNodeExpanded(node)
    }
    fun setAllNodesExpanded(expanded: Boolean) {
        fun walk(node: NinaNode) {
            val id = node.id
            if (id != null && (node.className.endsWith("Container") || SequenceCatalog.isSet(node.className))) {
                expandedOverrides[id] = expanded
            }
            listOf("Items", "Conditions", "Triggers").forEach { field ->
                node.collectionNodes(field).forEach(::walk)
            }
        }
        walk(root)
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
        filterWheelConnected = hardware.filterWheelConnected,
        filterNames = if (hardware.filterWheelConnected) hardware.filterNames else emptyList(),
        pointingRaHours = pointingRaHours,
        pointingDecDeg = pointingDecDeg,
        enclosingTarget = { id -> sequenceEnclosingTarget(root, id) },
        runNodeId = runNodeId,
        nodeStatus = nodeStatus,
        onSelect = { id -> selectedId = if (selectedId == id) null else id },
        onAdd = { parent, slot -> adding = AddRequest(parent, slot) },
        onEdit = { runtime.editSequence(it) },
        isExpanded = ::isNodeExpanded,
        onToggleExpanded = ::toggleNodeExpanded,
        onEditDetails = { id ->
            selectedId = id
            editingNodeId = id
        },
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
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (showEditorBar) {
                EditorBar(
                    root = root,
                    editing = editing,
                    enabled = enabled,
                    canToggleLock = canToggleLock,
                    locked = locked,
                    canUndo = canUndo,
                    canRedo = canRedo,
                    templateAction = templateAction,
                    fileAction = fileAction,
                    runtime = runtime
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = { setAllNodesExpanded(false) },
                        modifier = Modifier.testTag("sequence_collapse_all")
                    ) {
                        Text(stringResource(Res.string.sequence_collapse_all))
                    }
                    TextButton(
                        onClick = { setAllNodesExpanded(true) },
                        modifier = Modifier.testTag("sequence_expand_all")
                    ) {
                        Text(stringResource(Res.string.sequence_expand_all))
                    }
                }
            }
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
                        Column(Modifier.fillMaxWidth().padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SequenceGlobalTriggers(root, actions)
                            if (start != null) {
                                SequenceArea(
                                    title = stringResource(Res.string.sequence_area_start),
                                    area = start,
                                    targetArea = false,
                                    depth = 0,
                                    actions = actions
                                )
                            }
                            if (targets != null) {
                                SequenceArea(
                                    title = stringResource(Res.string.sequence_area_targets),
                                    area = targets,
                                    targetArea = true,
                                    depth = 0,
                                    actions = actions
                                )
                            }
                            if (end != null) {
                                SequenceArea(
                                    title = stringResource(Res.string.sequence_area_end),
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
                                    runtime.editSequence {
                                        addSequenceNode(
                                            it,
                                            parent,
                                            entry.id,
                                            currentFilterOnly = !hardware.filterWheelConnected
                                        )
                                    }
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
                            onRenameSnippet = if (editing) runtime.renameSnippet else null,
                            onDeleteSnippet = if (editing) runtime.deleteSnippet else null,
                            dragEnabled = editing,
                            onDropCatalog = { catalogId, parent, field, index ->
                                if (editing) {
                                    runtime.editSequence {
                                        addSequenceNodeAt(
                                            it,
                                            parent,
                                            catalogId,
                                            field,
                                            index,
                                            currentFilterOnly = !hardware.filterWheelConnected
                                        )
                                    }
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

    val editingNode = editingNodeId?.let { findSequenceNode(root, it) }
    if (editingNode != null) {
        SequenceNodeEditorDialog(
            node = editingNode,
            targetContext = editingNodeId?.let { sequenceEnclosingTarget(root, it) },
            actions = actions,
            runtime = runtime,
            onDismiss = { editingNodeId = null }
        )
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
                    if (editing) runtime.editSequence {
                        addSequenceNode(
                            it,
                            request.parentId,
                            entry.id,
                            currentFilterOnly = !hardware.filterWheelConnected
                        )
                    }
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
                onRenameSnippet = if (editing) runtime.renameSnippet else null,
                onDeleteSnippet = if (editing) runtime.deleteSnippet else null,
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SequenceNodeEditorDialog(
    node: NinaNode,
    targetContext: NinaNode?,
    actions: SequenceTreeActions,
    runtime: AdvancedEditorActions,
    onDismiss: () -> Unit
) {
    val nodeKey = node.id ?: node.className
    var draft by remember(nodeKey) { mutableStateOf(copySequenceNodeForEdit(node)) }
    var changedVersion by remember(nodeKey) { mutableStateOf(0) }
    var importRevision by remember(nodeKey) { mutableStateOf(0) }
    val invalidFields = remember(nodeKey) { mutableStateMapOf<String, Boolean>() }
    val changed = changedVersion > 0
    var confirmDiscard by remember(nodeKey) { mutableStateOf(false) }
    val draftId = draft.id
    val draftActions = actions.copy(
        onSelect = {},
        onAdd = { _, _ -> },
        isExpanded = { false },
        onEditDetails = {},
        onEdit = { block ->
            val applied = draftId != null && block(draft)
            if (applied) changedVersion += 1
            applied
        },
        onApplySkyTarget = { id ->
            val sky = actions.skyTarget
            if (sky != null && id == draftId) {
                applyDsoSkyTarget(
                    draft,
                    id,
                    sky.name,
                    sky.raHours,
                    sky.decDeg,
                    sky.positionAngleDeg
                ).also {
                    if (it) {
                        changedVersion += 1
                        importRevision += 1
                    }
                }
            }
        },
        onApplyPointing = { id ->
            val ra = actions.pointingRaHours
            val dec = actions.pointingDecDeg
            if (ra != null && dec != null && id == draftId) {
                applyDsoSkyTarget(
                    draft,
                    id,
                    dsoTargetName(draft) ?: if (actions.chinese) "目标" else "Target",
                    ra,
                    dec,
                    com.indigo.mobileobservatory.sequence.dsoPositionAngle(draft) ?: 0.0
                ).also {
                    if (it) {
                        changedVersion += 1
                        importRevision += 1
                    }
                }
            }
        }
    )
    val chinese = actions.chinese
    val liveSummary = sequenceNodeSummary(draft, draftActions)
    fun requestDismiss() {
        if (changed) confirmDiscard = true else onDismiss()
    }
    fun reportValidity(key: String, invalid: Boolean) {
        if (invalid) invalidFields[key] = true else invalidFields.remove(key)
    }
    fun applyDraft() {
        if (actions.enabled) {
            val draftFilter = if (draft.className == "SmartExposure") {
                smartExposureFilterNode(draft)
                    ?.textField("ComboBoxText")
                    ?.takeIf(String::isNotBlank)
            } else null
            runtime.editSequence { root ->
                val applied = applySequenceNodeEdit(root, draft)
                if (draft.className == "SmartExposure" && draftId != null) {
                    setSmartExposureFilter(root, draftId, draftFilter)
                }
                applied
            }
        }
        onDismiss()
    }

    SequenceEditorDialog(
        title = sequenceNodeTitle(draft, chinese),
        subtitle = liveSummary.takeIf(String::isNotBlank),
        onDismissRequest = ::requestDismiss,
        confirmText = stringResource(Res.string.sequence_apply_changes),
        confirmEnabled = actions.enabled && changed && invalidFields.isEmpty(),
        onConfirm = ::applyDraft,
        dismissText = stringResource(if (changed) Res.string.cancel else Res.string.close),
        modifier = Modifier.testTag("sequence_node_editor")
    ) {
        if (draft.className == "SmartExposure") {
            SmartExposureFilterEditor(
                node = draft,
                actions = draftActions,
                onChanged = { changedVersion += 1 }
            )
        }
        SequenceNodeEditFields(
            node = draft,
            actions = draftActions,
            refreshKey = importRevision,
            targetContext = targetContext,
            onValidationChange = ::reportValidity
        )
        if (draft.className == "SmartExposure" || draft.className == "TakeManyExposures") {
            draft.childItems()
                .firstOrNull {
                    it.className == "TakeExposure" || it.className == "TakeSubframeExposure"
                }
                ?.let { exposure ->
                    SequenceFormSection(if (chinese) "曝光参数" else "Exposure")
                    SequenceFormCard {
                        SequenceNodeEditFields(
                            node = exposure,
                            actions = draftActions,
                            onValidationChange = ::reportValidity
                        )
                    }
                }
        }
        val showsErrorBehavior = draft.className !in setOf(
            "SequenceRootContainer",
            "StartAreaContainer",
            "TargetAreaContainer",
            "EndAreaContainer"
        ) && SequenceCatalog.specByClass(draft.className)?.slot != SequenceSlot.Condition
        if (showsErrorBehavior) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
            SequenceErrorBehaviorEditor(
                node = draft,
                actions = draftActions,
                onValidationChange = ::reportValidity
            )
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(if (chinese) "放弃修改？" else "Discard changes?") },
            confirmButton = {
                ObservatoryPrimaryButton(onClick = onDismiss) {
                    Text(if (chinese) "放弃" else "Discard")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) {
                    Text(if (chinese) "继续编辑" else "Keep editing")
                }
            }
        )
    }
}

@Composable
private fun SmartExposureFilterEditor(
    node: NinaNode,
    actions: SequenceTreeActions,
    onChanged: () -> Unit
) {
    val id = node.id ?: return
    val chinese = actions.chinese
    val switch = smartExposureFilterNode(node)
    val current = switch?.textField("ComboBoxText")?.takeIf(String::isNotBlank)
    SequenceFormSection(if (chinese) "滤镜" else "Filter")
    if (switch == null && node.childItems().any { it.className == "SwitchFilter" }) {
        SequenceInlineNotice(stringResource(Res.string.sequence_filter_custom_steps))
        return
    }
    if (!actions.filterWheelConnected) {
        if (current != null) {
            SequenceInlineNotice(
                text = stringResource(Res.string.sequence_filter_wheel_disconnected_plan, current),
                isError = true,
                action = {
                    TextButton(
                        onClick = {
                            if (actions.enabled && setSmartExposureFilter(node, id, null)) onChanged()
                        },
                        enabled = actions.enabled
                    ) {
                        Text(stringResource(Res.string.sequence_use_current_filter))
                    }
                }
            )
        } else {
            SequenceInlineNotice(stringResource(Res.string.sequence_filter_current_note))
        }
        return
    }
    val options = buildList {
        add("" to stringResource(Res.string.sequence_current_filter))
        if (current != null && current !in actions.filterNames) add(current to current)
        actions.filterNames.forEach { name -> add(name to name) }
    }
    SequenceDropdownField(
        value = current.orEmpty(),
        valueLabel = current ?: stringResource(Res.string.sequence_current_filter),
        options = options,
        label = if (chinese) "滤镜" else "Filter",
        enabled = actions.enabled,
        onSelect = { next ->
            if (actions.enabled && setSmartExposureFilter(node, id, next.ifBlank { null })) {
                onChanged()
            }
        },
        modifier = Modifier.fillMaxWidth()
    )
    if (actions.filterNames.isEmpty()) {
        SequenceInlineNotice(stringResource(Res.string.sequence_filters_unavailable))
    }
}
@Composable
private fun EditorBar(
    root: NinaNode,
    editing: Boolean,
    enabled: Boolean,
    canToggleLock: Boolean,
    locked: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    templateAction: String,
    fileAction: (() -> Unit) -> Unit,
    runtime: AdvancedEditorActions
) {
    val id = root.id
    var name by remember(id, root.textFieldSafe("Name")) { mutableStateOf(root.textFieldSafe("Name")) }
    var editingTitle by remember(root) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        Row(
            Modifier.weight(1f).clickable(enabled = editing) { editingTitle = true }.padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                name.ifBlank { stringResource(Res.string.sequence_target_name) },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (editing) {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = stringResource(Res.string.sequence_target_name),
                    modifier = Modifier.width(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        IconButton(onClick = runtime.undoEdit, enabled = editing && canUndo) {
            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(Res.string.sequence_undo))
        }
        IconButton(onClick = runtime.redoEdit, enabled = editing && canRedo) {
            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(Res.string.sequence_redo))
        }
        IconButton(
            onClick = { runtime.setLocked(!locked) },
            enabled = canToggleLock
        ) {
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
    if (editingTitle) {
        var draftName by remember(name) { mutableStateOf(name) }
        AlertDialog(
            onDismissRequest = { editingTitle = false },
            title = { Text(stringResource(Res.string.sequence_target_name)) },
            text = {
                OutlinedTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    singleLine = true,
                    label = { Text(stringResource(Res.string.sequence_target_name)) },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                ObservatoryPrimaryButton(
                    onClick = {
                        name = draftName
                        if (id != null) runtime.editSequence { setSequenceField(it, id, "Name", draftName) }
                        editingTitle = false
                    }
                ) { Text(stringResource(Res.string.sequence_tree_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { editingTitle = false }) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        )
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
