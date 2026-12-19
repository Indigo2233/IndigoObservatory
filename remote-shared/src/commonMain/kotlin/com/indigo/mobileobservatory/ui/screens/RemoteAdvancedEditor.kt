package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.sequence.*
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SequenceEditorModeControls(advanced: Boolean, enabled: Boolean, switch: (String) -> Unit) {
    var importing by remember { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!advanced, { switch("simple") }, enabled = enabled && advanced,
            label = { Text(stringResource(Res.string.sequence_simple)) })
        FilterChip(advanced, { switch("advanced") }, enabled = enabled && !advanced,
            label = { Text(stringResource(Res.string.sequence_advanced)) })
        TextButton(onClick = { importing = true }, enabled = enabled) {
            Text(stringResource(Res.string.sequence_tree_import))
        }
    }
    if (importing) {
        AlertDialog(
            onDismissRequest = { importing = false },
            title = { Text(stringResource(Res.string.sequence_tree_import_confirm)) },
            confirmButton = { Button(enabled = enabled, onClick = {
                importing = false
                switch("import")
            }) { Text(stringResource(Res.string.sequence_tree_import)) } },
            dismissButton = { TextButton(onClick = { importing = false }) { Text(stringResource(Res.string.cancel)) } }
        )
    }
}

private data class TemplateWrite(val kind: String, val name: String, val json: String)

@Composable
internal fun RemoteAdvancedEditor(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    tree: SequenceEditorDocument,
    enabled: Boolean,
    onLoad: (String) -> Unit,
    onDiscard: () -> Unit
) {
    val sequence = state.sequence
    val revision = tree.base
    val generation = tree.generation
    val window = LocalWindowInfo.current.containerSize
    val height = with(LocalDensity.current) { window.height.toDp() }
    val landscape = window.width > window.height
    val equipment = state.equipment
    val editable = enabled && !tree.locked
    var replacement by remember(tree, generation) { mutableStateOf<TemplateWrite?>(null) }
    var failed by remember(tree, generation) { mutableStateOf(false) }
    var saved by remember(tree, generation) { mutableStateOf(false) }
    val currentEditable by rememberUpdatedState(editable)
    val tooLarge = tree.json.length > SEQUENCE_WIRE_CHAR_LIMIT
    fun save(write: TemplateWrite) {
        if (!editable || tooLarge) return
        actions.tasks.saveSequenceTemplate(write.kind, write.name, write.json, revision) {
            tree.acknowledge(revision, it)
            saved = true
        }
    }
    fun offer(kind: String, name: String, node: NinaNode) {
        val names = when (kind) {
            "target" -> sequence.savedTargets
            "set" -> sequence.setTemplates
            else -> sequence.templates
        }
        val request = TemplateWrite(kind, sequenceFileStem(name), node.editorJson())
        if (request.name in names) replacement = request else save(request)
    }
    fun snippet(kind: String, id: String) {
        val node = findSequenceNode(tree.root, id) ?: return
        val name = if (kind == "target") dsoTargetName(node) else null
        offer(kind, name ?: node.textField("Name") ?: node.className, node)
    }
    fun insert(kind: String, parent: String, name: String) {
        if (!editable) return
        actions.tasks.readSequenceSnippet(kind, name) { json ->
            if (tree.base == revision && tree.generation == generation && !tree.locked) {
                failed = !tree.insert(parent, kind, json)
            }
        }
    }
    replacement?.let { write ->
        AlertDialog(
            onDismissRequest = { replacement = null },
            title = { Text(stringResource(Res.string.sequence_tree_overwrite, write.name)) },
            confirmButton = { Button(enabled = editable, onClick = {
                replacement = null
                save(write)
            }) { Text(stringResource(Res.string.sequence_save)) } },
            dismissButton = { TextButton(onClick = { replacement = null }) { Text(stringResource(Res.string.cancel)) } }
        )
    }
    SharedSequenceAdvancedEditor(
        runtime = AdvancedEditorActions(
            onEdit = { if (currentEditable) tree.edit(it) },
            undoEdit = tree::undo,
            redoEdit = tree::redo,
            setLocked = { tree.locked = it },
            load = onLoad,
            save = { offer("sequence", it, tree.root) },
            saveSetTemplate = { snippet("set", it) },
            saveTargetSnippet = { snippet("target", it) },
            insertSetTemplate = { parent, name -> insert("set", parent, name) },
            insertSavedTarget = { parent, name -> insert("target", parent, name) },
            addTarget = tree::addTarget
        ),
        root = tree.root, generation = generation, enabled = enabled,
        chinese = stringResource(Res.string.sequence_tree_zh) == "true", landscape = landscape,
        canUndo = tree.canUndo, canRedo = tree.canRedo, locked = tree.locked || sequence.locked,
        runNodeId = sequence.runNodeId, nodeStatus = sequence.nodeStatus,
        templateNames = if (tree.dirty) emptyList() else sequence.templates,
        setTemplateNames = sequence.setTemplates, savedTargetNames = sequence.savedTargets,
        hardware = SequenceHardwareSnapshot(
            cameraConnected = state.camera.connected, coolingCapable = state.camera.coolingSupported,
            usbBandwidthCapable = state.camera.usbBandwidthRange != null,
            dewHeater = equipment.powerBox.dewHeaters.isNotEmpty(),
            filterWheelConnected = equipment.filterWheel.connected, filterNames = equipment.filterWheel.slotNames,
            focuserConnected = equipment.focuser.connected, focuserHasTemperature = equipment.focuser.temperatureC != null,
            guiderConnected = state.guide.connected, mountConnected = state.mount.connected,
            coverConnected = equipment.cover.connected, rotatorConnected = equipment.rotator.connected,
            flatPanelConnected = equipment.cover.connected && equipment.cover.maxBrightness > 0
        ),
        pointingRaHours = state.mount.raHours.takeIf { state.mount.connected },
        pointingDecDeg = state.mount.decDegrees.takeIf { state.mount.connected },
        readPointing = { id ->
            actions.tasks.readSequencePointing { ra, dec ->
                if (tree.base == revision && tree.generation == generation && !tree.locked) {
                    tree.edit { root ->
                        val node = findSequenceNode(root, id) ?: return@edit false
                        applyDsoSkyTarget(root, id, dsoTargetName(node) ?: "Target", ra, dec, dsoPositionAngle(node) ?: 0.0)
                    }
                }
            }
        },
        readAltitude = remember(actions.tasks, state.mount.siteLatitudeDeg, state.mount.siteLongitudeDeg) {
            if (state.mount.siteLatitudeDeg != null && state.mount.siteLongitudeDeg != null) {
                actions.tasks::readSequenceAltitude
            } else null
        },
        skyTarget = state.targets.selected?.takeIf { it.hasPosition && it.frame == "J2000" }?.let {
            SequenceSkyTarget(it.name, it.raHours, it.decDegrees)
        },
        modifier = Modifier.fillMaxWidth().height((height * .70f).coerceAtLeast(310.dp)),
        templateAction = stringResource(Res.string.sequence_tree_save_as)
    )
    if (tooLarge) Text(stringResource(Res.string.sequence_tree_large), color = MaterialTheme.colorScheme.error)
    if (failed) Text(stringResource(Res.string.sequence_tree_failed), color = MaterialTheme.colorScheme.error)
    if (saved) Text(stringResource(Res.string.sequence_tree_saved))
    if (tree.dirty) {
        Text(stringResource(Res.string.sequence_unsaved))
        Button(
            enabled = editable && !tooLarge, modifier = Modifier.fillMaxWidth().testTag("sequence_tree_apply"),
            onClick = {
                val submitted = tree.json
                actions.tasks.writeSequenceDocument(submitted, revision) { tree.acknowledge(revision, it, submitted) }
            }
        ) { Text(stringResource(Res.string.sequence_tree_apply)) }
        TextButton(onClick = onDiscard, enabled = editable) { Text(stringResource(Res.string.sequence_reload)) }
    }
}
