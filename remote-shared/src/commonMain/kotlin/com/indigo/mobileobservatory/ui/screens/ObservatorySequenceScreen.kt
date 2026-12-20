package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.sequence.SequenceEditorDocument
import com.indigo.mobileobservatory.sequence.SequenceSkyTarget
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryProgressBar
import com.indigo.mobileobservatory.ui.components.ObservatorySectionHeader
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatorySequenceUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun SequencePageTabs(
    page: String,
    edit: String,
    status: String,
    select: (String) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(selected = page == "edit", onClick = { select("edit") }, label = { Text(edit) })
        FilterChip(selected = page == "status", onClick = { select("status") }, label = { Text(status) })
    }
}

internal data class PendingSequenceEdit(
    val base: Int?,
    val original: SimpleSequenceDraft,
    val draft: SimpleSequenceDraft
) {
    fun conflicts(sequence: ObservatorySequenceUi) =
        !sequence.mode.equals("simple", true) || sequence.revision != base || sequence.draft != original
}

@Composable
fun ObservatorySequenceScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    editorSlot: (@Composable () -> Unit)? = null
) {
    val sequence = state.sequence
    val canControl = state.canControl && state.capabilities.sequence
    // Offline is temporary. A different session or owner must never inherit this draft.
    var pending by remember(state.mount.sessionId, state.mount.controlEpoch, state.control.isController) {
        mutableStateOf<PendingSequenceEdit?>(null)
    }
    var tree by remember(state.mount.sessionId, state.mount.controlEpoch, state.control.isController) {
        mutableStateOf<SequenceEditorDocument?>(null)
    }
    if (!canControl) {
        Text(if (pending != null || tree?.dirty == true) stringResource(Res.string.sequence_edits_offline)
            else state.control.reason ?: stringResource(Res.string.observatory_read_only))
        return
    }
    val interrupted = sequence.phase.equals("interrupted", ignoreCase = true)
    val advanced = !sequence.mode.equals("simple", ignoreCase = true)
    var page by rememberSaveable { mutableStateOf(if (sequence.active || interrupted) "status" else "edit") }
    LaunchedEffect(sequence.phase) {
        if (sequence.active || interrupted) page = "status"
    }
    val revision = sequence.revision
    val edit = pending?.takeUnless { !advanced && it.draft == sequence.draft }
    if (pending != null && edit == null) SideEffect { pending = null }
    val useTree = editorSlot == null && sequence.treeEditor && revision != null
    var reload by remember { mutableStateOf(0) }
    val sessionTree = tree
    val currentTree = sessionTree?.takeIf { advanced && it.base == revision }
    val conflict = edit?.conflicts(sequence) == true ||
        (sessionTree?.dirty == true && currentTree == null && (revision == null || sessionTree.base <= revision))
    fun readTree() {
        if (revision == null || !advanced || !useTree || conflict) return
        actions.tasks.readSequenceDocument(revision) { json ->
            if (tree === sessionTree && sessionTree?.dirty != true) {
                tree = runCatching { SequenceEditorDocument(json, revision) }.getOrNull()
            }
        }
    }
    LaunchedEffect(useTree, advanced, page, revision, conflict, state.mount.controlEpoch, reload) {
        if (!conflict && !advanced) tree = null
        if (page == "edit" && currentTree == null && (sessionTree?.base ?: 0) <= (revision ?: 0)) readTree()
    }
    val draft = edit?.draft ?: sequence.draft
    val dirty = edit != null || sessionTree?.dirty == true
    val canEdit = !sequence.active && !sequence.locked && !sequence.applying && !interrupted && !conflict
    val title = if (advanced) sequence.planTitle else sequence.title
    val overview = if (advanced) stringResource(Res.string.sequence_overview, sequence.overviewZh, sequence.overviewEn)
        else draft?.rows?.filter { it.enabled }?.joinToString("\n") { row ->
            listOfNotNull(row.filterName, row.count.toString() + " × " + row.exposureSeconds + " s").joinToString(" · ")
        }.orEmpty()
    val canStart = canEdit && !dirty && revision != null && sequence.overviewComplete && overview.isNotBlank() &&
        (!advanced || !useTree || currentTree != null && !currentTree.locked)
    key(state.mount.controlEpoch, revision, sequence.mode) {
        var starting by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf<String?>(null) }
        if (starting && canStart) {
            AlertDialog(
                onDismissRequest = { starting = false },
                title = { Text(stringResource(Res.string.sequence_start_confirm)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium)
                        sequence.plannedFrames?.let { Text(stringResource(Res.string.seq_planned_frames, it)) }
                        Text(overview)
                        Text(stringResource(Res.string.sequence_start_hint))
                    }
                },
                confirmButton = { Button(onClick = {
                    starting = false
                    actions.tasks.startSequence(revision)
                }) { Text(stringResource(Res.string.sequence_start)) } },
                dismissButton = { TextButton(onClick = { starting = false }) { Text(stringResource(Res.string.cancel)) } }
            )
        }
        loading?.let { name ->
            AlertDialog(
                onDismissRequest = { loading = null },
                title = { Text(stringResource(Res.string.sequence_load_confirm, name)) },
                text = { Text(stringResource(Res.string.sequence_load_hint)) },
                confirmButton = { Button(enabled = canEdit && !dirty && revision != null, onClick = {
                    loading = null
                    actions.tasks.loadSequenceTemplate("sequence", name, revision)
                }) { Text(stringResource(Res.string.sequence_load_apply)) } },
                dismissButton = { TextButton(onClick = { loading = null }) { Text(stringResource(Res.string.cancel)) } }
            )
        }
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SequencePageTabs(
                page, stringResource(Res.string.sequence_edit), stringResource(Res.string.sequence_status)
            ) { page = it }
            if (page == "status") {
                val phase = when (sequence.phase.lowercase()) {
                    "idle" -> stringResource(Res.string.sequence_idle)
                    "running" -> stringResource(Res.string.sequence_running)
                    "paused", "pausing" -> stringResource(Res.string.seq_paused)
                    "completed" -> stringResource(Res.string.seq_completed)
                    "stopped" -> stringResource(Res.string.seq_stopped)
                    "failed" -> stringResource(Res.string.seq_failed)
                    "interrupted" -> stringResource(Res.string.sequence_interrupted)
                    else -> sequence.phase
                }
                Text(listOf(phase, title).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium)
                sequence.message?.takeIf(String::isNotBlank)?.let { Text(it) }
                Text(sequence.progressText)
                ObservatoryProgressBar(sequence.progress, Modifier.fillMaxWidth())
                if (sequence.active) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = actions.tasks::skipSequence, enabled = !sequence.applying, modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.observatory_sequence_skip))
                        }
                        Button(onClick = actions.tasks::skipSequenceToEnd, enabled = !sequence.applying, modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.observatory_sequence_skip_end))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (sequence.paused) {
                            Button(onClick = actions.tasks::resumeSequence, enabled = !sequence.applying && !sequence.requiresSkip, modifier = Modifier.weight(1f)) {
                                Text(stringResource(Res.string.observatory_resume))
                            }
                        } else {
                            Button(onClick = actions.tasks::pauseSequence, enabled = !sequence.applying && sequence.running, modifier = Modifier.weight(1f)) {
                                Text(stringResource(Res.string.observatory_pause))
                            }
                        }
                        Button(onClick = actions.tasks::stopSequence, modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.observatory_stop))
                        }
                    }
                }
                SequenceDisclosure(stringResource(Res.string.seq_observing_details)) {
                    SequenceDeviceStatusCard(
                        ra = state.mount.raHours?.let { formatDecimal(it, 4) + " h" } ?: "–",
                        dec = state.mount.decDegrees?.let { formatDecimal(it, 4) + "°" } ?: "–",
                        tracking = state.mount.trackingEnabled,
                        sensorTempC = state.camera.sensorTempC,
                        coolerOn = state.camera.coolerOn,
                        guideRms = state.guide.totalRmsPx.takeIf { state.guide.connected },
                        guiding = state.guide.running,
                        filters = state.equipment.filterWheel.slotNames,
                        onOpenGuiding = actions.navigation::openGuide,
                        onOpenAccessories = actions.navigation::openEquipment,
                        accessoriesLabel = stringResource(Res.string.observatory_equipment_title)
                    )
                }
                return@Column
            }
            if (sequence.active) {
                Text(stringResource(Res.string.sequence_running_readonly))
                TextButton(onClick = { page = "status" }) { Text(stringResource(Res.string.sequence_open_status)) }
            }
            if (useTree && revision != null) {
                SequenceEditorModeControls(advanced, canEdit && !dirty && currentTree?.locked != true) {
                    actions.tasks.setSequenceMode(it, revision)
                }
            }
            if (conflict) {
                Text(stringResource(Res.string.sequence_conflict), color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { pending = null; tree = null }) { Text(stringResource(Res.string.sequence_reload)) }
            }
            val hasTemplates = sequence.templates.isNotEmpty() ||
                sequence.setTemplates.isNotEmpty() ||
                sequence.savedTargets.isNotEmpty()
            if (hasTemplates && (!advanced || !useTree)) {
                SequenceDisclosure(stringResource(Res.string.observatory_sequence_templates)) {
                    TemplateRow(
                        label = stringResource(Res.string.observatory_sequence_template_sequence),
                        names = sequence.templates,
                        enabled = canEdit && !dirty && revision != null && currentTree?.locked != true,
                        onLoad = { loading = it }
                    )
                    if ((!advanced || !useTree) && (sequence.setTemplates.isNotEmpty() || sequence.savedTargets.isNotEmpty())) {
                        Text(stringResource(if (useTree) Res.string.sequence_tree_insert else Res.string.sequence_snippets_host))
                    }
                }
            }
            if (conflict) return@Column
            if (advanced) {
                when {
                    editorSlot != null -> editorSlot()
                    !useTree -> {
                        Text(stringResource(Res.string.sequence_advanced_on_host))
                        if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium)
                        if (overview.isNotBlank()) Text(overview)
                    }
                    currentTree != null -> RemoteAdvancedEditor(
                        state, actions, currentTree, canEdit, onLoad = { if (!dirty) loading = it },
                        onDiscard = { tree = null; reload++ }
                    )
                    sequence.applying -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> OutlinedButton(onClick = ::readTree) { Text(stringResource(Res.string.sequence_tree_retry)) }
                }
                if (!dirty && !sequence.overviewComplete) Text(stringResource(Res.string.sequence_review_host))
            } else if (draft != null) {
                SimpleEditor(
                    draft = draft,
                    enabled = canEdit,
                    rotatorConnected = state.equipment.rotator.connected,
                    skyTarget = state.targets.selected?.takeIf { it.hasPosition && it.frame == "J2000" }?.let {
                        SequenceSkyTarget(it.name, it.raHours, it.decDegrees)
                    },
                    filterNames = state.equipment.filterWheel.slotNames
                ) { changed ->
                    pending = if (changed == sequence.draft) null
                        else PendingSequenceEdit(revision, draft = changed, original = sequence.draft ?: draft)
                }
                if (dirty && !conflict) {
                    val valid = draft.validForUpload()
                    Text(stringResource(if (valid) Res.string.sequence_unsaved else Res.string.sequence_invalid))
                    Button(
                        onClick = { actions.tasks.configureSequence(draft, revision) },
                        enabled = canEdit && valid && revision != null,
                        modifier = Modifier.fillMaxWidth().testTag("sequence-save")
                    ) { Text(stringResource(Res.string.observatory_sequence_save_config)) }
                }
            } else {
                Text(stringResource(Res.string.sequence_invalid))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (dirty) "" else sequence.plannedFrames?.let { stringResource(Res.string.seq_planned_frames, it) }.orEmpty(),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(
                    onClick = { starting = true },
                    enabled = canStart,
                    modifier = Modifier.testTag("sequence_start_plan")
                ) { Text(stringResource(Res.string.sequence_start)) }
            }
        }
    }
}

// Match the Host command wire limits. Scientific validation and execution stay on the Host.
internal fun SimpleSequenceDraft.validForUpload(): Boolean =
    title.isNotBlank() && title.length <= 80 && raHours in 0.0..24.0 && decDegrees in -90.0..90.0 &&
        positionAngleDeg in -360.0..360.0 && (coolToC == null || coolToC in -273.15..1000.0) &&
        (ditherEvery == null || ditherEvery in 1..1_000_000) && ditherPixels in 0.0..1000.0 &&
        (altitudeEndDeg == null || altitudeEndDeg in -90.0..90.0) &&
        targets.size <= 500 && rows.size in 1..64 && rows.all {
            it.exposureSeconds in 0.001..86400.0 && it.count in 1..10000 && it.gain in -1..10000 &&
                it.offset in -1..1_000_000 && it.binX in 1..16 && it.binY in 1..16 &&
                it.filterName.orEmpty().length <= 80
        }

@Composable
private fun TemplateRow(
    label: String,
    names: List<String>,
    enabled: Boolean,
    onLoad: (String) -> Unit
) {
    if (names.isEmpty()) return
    ObservatorySectionHeader(label)
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        names.forEach { name ->
            ObservatoryActionButton(
                text = name,
                onClick = { onLoad(name) },
                enabled = enabled
            )
        }
    }
}


@Composable
fun SequenceDeviceStatusCard(
    ra: String,
    dec: String,
    tracking: Boolean?,
    sensorTempC: Double?,
    coolerOn: Boolean,
    guideRms: Double?,
    guiding: Boolean,
    filters: List<String>,
    onOpenGuiding: () -> Unit,
    onOpenAccessories: () -> Unit,
    accessoriesLabel: String
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(Res.string.sequence_mount_attitude))
            Text("RA $ra  Dec $dec")
            Text(if (tracking == null) stringResource(Res.string.tracking_unknown)
                else stringResource(Res.string.sequence_tracking, if (tracking) 1 else 0))
            sensorTempC?.let {
                Text(stringResource(Res.string.sequence_camera_temp, formatDecimal(it, 1), if (coolerOn) 1 else 0))
            }
            guideRms?.let {
                Text(stringResource(Res.string.sequence_guide_rms, formatDecimal(it, 2), if (guiding) 1 else 0))
            }
            if (filters.isNotEmpty()) Text(filters.joinToString())
            Row {
                TextButton(onClick = onOpenGuiding) { Text(stringResource(Res.string.guiding)) }
                TextButton(onClick = onOpenAccessories) { Text(accessoriesLabel) }
            }
        }
    }
}
