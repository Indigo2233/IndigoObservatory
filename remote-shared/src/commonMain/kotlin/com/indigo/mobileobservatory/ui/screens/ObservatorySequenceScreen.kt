package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import com.indigo.mobileobservatory.remote.shared.downloadSequenceJsonFile
import com.indigo.mobileobservatory.remote.shared.remoteSequenceFilePicker
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.cancel
import com.indigo.mobileobservatory.remote.shared.resources.sequence_save
import com.indigo.mobileobservatory.remote.shared.resources.sequence_save_overwrite_note
import com.indigo.mobileobservatory.remote.shared.resources.sequence_tree_overwrite
import com.indigo.mobileobservatory.remote.shared.resources.sequence_file_error
import com.indigo.mobileobservatory.remote.shared.resources.sequence_file_exported
import com.indigo.mobileobservatory.remote.shared.resources.sequence_file_imported
import com.indigo.mobileobservatory.remote.shared.resources.sequence_library_deleted
import com.indigo.mobileobservatory.remote.shared.resources.sequence_library_renamed
import com.indigo.mobileobservatory.remote.shared.resources.sequence_library_unsaved_changes
import com.indigo.mobileobservatory.remote.shared.resources.sequence_overview
import com.indigo.mobileobservatory.sequence.NinaNode
import com.indigo.mobileobservatory.sequence.SequenceEditorDocument
import com.indigo.mobileobservatory.sequence.SequenceSkyTarget
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.overviewLines
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.editorJson
import com.indigo.mobileobservatory.sequence.findSequenceNode
import com.indigo.mobileobservatory.sequence.parseEditorNode
import com.indigo.mobileobservatory.sequence.sequenceFileStem
import com.indigo.mobileobservatory.sequence.textField
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatorySequenceUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import com.indigo.mobileobservatory.ui.model.sequenceAllowsEditing
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton
import org.jetbrains.compose.resources.stringResource

internal fun sequenceSkyTargetForUi(state: ObservatorySessionUi): SequenceSkyTarget? {
    val restored = StarMapUiSessionStore.load(observatoryUiSessionKey(state))
    fun normalize(value: String): String = value.lowercase().filter { it.isLetterOrDigit() }
    fun matches(a: ObservatoryTargetUi?, b: ObservatoryTargetUi?): Boolean {
        if (a == null || b == null) return false
        val left = listOf(a.name, a.id.removePrefix("sky:")).map(::normalize).filter(String::isNotEmpty)
        val right = (listOf(b.name, b.id) + b.aliases).map(::normalize).filter(String::isNotEmpty)
        return left.any { it in right }
    }
    val live = state.targets.selected
    val restoredTarget = restored.selectedTarget?.takeIf { restored.selectedByUi }
    val restoredStillCurrent = restoredTarget != null &&
        (live == null || matches(restoredTarget, live))
    val selected = (if (restoredStillCurrent) restoredTarget else live) ?: return null
    if (!selected.hasPosition) return null
    if (selected.frame.equals("J2000", true) || selected.frame.equals("ICRF", true)) {
        return SequenceSkyTarget(selected.name, selected.raHours, selected.decDegrees)
    }
    val catalog = state.targets.catalog
    val selectedNames = listOf(selected.name, selected.id.removePrefix("sky:"))
        .map(::normalize)
        .filter(String::isNotEmpty)
    val match = catalog.firstOrNull { candidate ->
        candidate.hasPosition &&
            (candidate.frame.equals("J2000", true) || candidate.frame.equals("ICRF", true)) &&
            (listOf(candidate.name, candidate.id) + candidate.aliases).any { name ->
                normalize(name) in selectedNames
            }
    }
    return match?.let { SequenceSkyTarget(selected.name, it.raHours, it.decDegrees) }
}

internal data class PendingSequenceEdit(
    val base: Int?,
    val original: SimpleSequenceDraft,
    val draft: SimpleSequenceDraft
) {
    fun conflicts(sequence: ObservatorySequenceUi) =
        !sequence.mode.equals("simple", true) || sequence.revision != base || sequence.draft != original
}

internal fun pendingSimpleEdit(
    sequence: ObservatorySequenceUi,
    changed: SimpleSequenceDraft
): PendingSequenceEdit = PendingSequenceEdit(
    base = sequence.revision,
    original = sequence.draft ?: changed,
    draft = changed
)

/**
 * Remote session binding for the shared sequence page. All Host revisions, drafts,
 * confirmations and advanced tree edits are checked against the live session before sending.
 */
@Composable
fun ObservatorySequenceScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    history: SequenceCaptureHistorySource? = null,
    @Suppress("UNUSED_PARAMETER") editorSlot: (@Composable () -> Unit)? = null
) {
    val liveState = rememberUpdatedState(state)
    val coroutineScope = rememberCoroutineScope()
    val sequence = state.sequence
    val revision = sequence.revision
    var fileMessage by remember(state.baseUrl, state.mount.sessionId, state.control.role) {
        mutableStateOf<String?>(null)
    }
    var pendingImport by remember(state.baseUrl, state.mount.sessionId, state.control.role, state.mount.controlEpoch) {
        mutableStateOf<PendingSequenceImport?>(null)
    }
    val importedText = stringResource(Res.string.sequence_file_imported, "%1\$s")
    val exportedText = stringResource(Res.string.sequence_file_exported)
    val deletedText = stringResource(Res.string.sequence_library_deleted, "%1\$s")
    val renamedText = stringResource(Res.string.sequence_library_renamed, "%1\$s")
    val fileErrorText = stringResource(Res.string.sequence_file_error, "%1\$s")
    val unsavedText = stringResource(Res.string.sequence_library_unsaved_changes)
    val advanced = !sequence.mode.equals("simple", true)

    fun sessionAllowsEditing(live: ObservatorySessionUi, requiredMode: String? = null): Boolean {
        val seq = live.sequence
        return sequenceAllowsEditing(
            canControl = live.canControl,
            sequenceCapability = live.capabilities.sequence,
            revision = seq.revision,
            active = seq.active,
            locked = seq.locked,
            applying = seq.applying,
            requiresSkip = seq.requiresSkip,
            phase = seq.phase,
            mode = seq.mode,
            requiredMode = requiredMode
        )
    }

    var pending by remember(state.mount.sessionId, state.mount.controlEpoch, state.control.isController) {
        mutableStateOf<PendingSequenceEdit?>(null)
    }
    var tree by remember(state.mount.sessionId, state.mount.controlEpoch, state.control.isController) {
        mutableStateOf<SequenceEditorDocument?>(null)
    }
    val edit = pending?.takeUnless { !advanced && it.draft == sequence.draft }
    if (pending != null && edit == null) SideEffect { pending = null }
    val treeSnapshot = tree
    val currentTree = treeSnapshot?.takeIf { advanced && it.base == revision }
    val simpleConflict = edit?.conflicts(sequence) == true
    val treeConflict = treeSnapshot?.dirty == true && currentTree == null &&
        (revision == null || treeSnapshot.base <= revision)
    val conflict = simpleConflict || treeConflict
    val useTree = sequence.treeEditor && revision != null
    val canControl = state.canControl && state.capabilities.sequence
    val draft = edit?.draft ?: sequence.draft
    val canEdit = !conflict && sessionAllowsEditing(state)
    val dirty = edit != null || tree?.dirty == true
    val title = if (advanced) sequence.planTitle else sequence.title
    val overview = if (advanced) {
        stringResource(Res.string.sequence_overview, sequence.overviewZh, sequence.overviewEn)
    } else {
        draft?.overviewLines().orEmpty()
    }
    val canStart = canEdit && !dirty && revision != null && sequence.overviewComplete &&
        overview.isNotBlank() &&
        (!advanced || !useTree || (currentTree != null && !currentTree.locked))

    LaunchedEffect(advanced) {
        if (!advanced && tree != null) tree = null
    }

    fun requestTree() {
        val live = liveState.value
        val seq = live.sequence
        val rev = seq.revision
        if (rev == null || !live.canAcceptAdvancedSequenceResponse) return
        val existing = tree
        if (existing?.dirty == true) return
        // A clean tree acknowledged above the polled revision is waiting for the Host poll.
        if (existing != null && existing.base >= rev) return
        val session = live.mount.sessionId
        val epoch = live.mount.controlEpoch
        actions.tasks.readSequenceDocument(rev) { json ->
            val now = liveState.value
            if (tree !== existing || now.mount.sessionId != session || now.mount.controlEpoch != epoch ||
                now.sequence.revision != rev || !now.sequence.treeEditor ||
                !now.canAcceptAdvancedSequenceResponse
            ) return@readSequenceDocument
            tree = runCatching { SequenceEditorDocument(json, rev) }.getOrNull()
        }
    }

    fun treeAllowsEditing(
        live: ObservatorySessionUi,
        ignoreApplying: Boolean = false
    ): Boolean {
        val seq = live.sequence
        if (ignoreApplying) return live.canAcceptAdvancedSequenceResponse
        return seq.treeEditor && sessionAllowsEditing(live, requiredMode = "advanced")
    }

    fun treeSessionAllowed(
        doc: SequenceEditorDocument,
        live: ObservatorySessionUi,
        ignoreApplying: Boolean = false
    ): Boolean {
        return treeAllowsEditing(live, ignoreApplying = ignoreApplying) &&
            live.sequence.revision == doc.base && tree === doc
    }

    fun treeSessionAllowedNow(doc: SequenceEditorDocument): Boolean =
        treeSessionAllowed(doc, liveState.value)

    val hardware = remoteSequenceHardware(state)
    val advancedUi = currentTree?.let { doc ->
        SequenceAdvancedUi(
            root = doc.root,
            generation = doc.generation,
            baseRevision = doc.base,
            canUndo = doc.canUndo,
            canRedo = doc.canRedo,
            locked = doc.locked || sequence.locked,
            dirty = doc.dirty,
            applying = sequence.applying,
            templateNames = if (doc.dirty) emptyList() else sequence.templates,
            setTemplateNames = sequence.setTemplates,
            savedTargetNames = sequence.savedTargets,
            confirmOverwrite = true,
            templateActionLabel = "saveAs",
            runNodeId = sequence.runNodeId,
            nodeStatus = sequence.nodeStatus
        )
    }

    fun canEditLive(): Boolean {
        val live = liveState.value
        val seq = live.sequence
        val currentEdit = pending?.takeUnless { !seq.mode.equals("simple", true) || it.draft == seq.draft }
        val treeDirty = tree?.dirty == true
        return sessionAllowsEditing(live) && currentEdit == null && !treeDirty
    }

    val advancedActions = SequenceAdvancedActions(
        edit = { block ->
            val doc = tree ?: return@SequenceAdvancedActions
            if (!treeSessionAllowedNow(doc)) return@SequenceAdvancedActions
            doc.edit(block)
        },
        undo = { tree?.takeIf(::treeSessionAllowedNow)?.undo() },
        redo = { tree?.takeIf(::treeSessionAllowedNow)?.redo() },
        setLocked = { locked ->
            val doc = tree ?: return@SequenceAdvancedActions
            if (treeSessionAllowedNow(doc)) doc.locked = locked
        },
        load = { name ->
            val live = liveState.value
            val rev = live.sequence.revision
            val doc = tree ?: return@SequenceAdvancedActions
            if (rev != null && treeSessionAllowedNow(doc) && !doc.dirty && !doc.locked) {
                actions.tasks.loadSequenceTemplate("sequence", name, rev)
            }
        },
        saveSequence = { name, done ->
            val doc = tree ?: return@SequenceAdvancedActions done(false)
            if (!treeSessionAllowedNow(doc)) return@SequenceAdvancedActions done(false)
            val live = liveState.value
            val rev = doc.base
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.saveSequenceTemplate("sequence", name, doc.root.editorJson(), rev) { newRevision ->
                val now = liveState.value
                if (tree === doc && treeAllowsEditing(now, ignoreApplying = true) &&
                    now.mount.sessionId == session && now.mount.controlEpoch == epoch
                ) {
                    doc.acknowledge(rev, newRevision)
                    done(true)
                } else done(false)
            }
        },
        saveSet = { id, name, done ->
            val doc = tree ?: return@SequenceAdvancedActions done(false)
            val node = findSequenceNode(doc.root, id)
            if (node == null || !treeSessionAllowedNow(doc)) return@SequenceAdvancedActions done(false)
            val live = liveState.value
            val rev = doc.base
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.saveSequenceTemplate("set", name, node.editorJson(), rev) { newRevision ->
                val now = liveState.value
                if (tree === doc && treeAllowsEditing(now, ignoreApplying = true) &&
                    now.mount.sessionId == session && now.mount.controlEpoch == epoch
                ) {
                    doc.acknowledge(rev, newRevision)
                    done(true)
                } else done(false)
            }
        },
        saveTarget = { id, name, done ->
            val doc = tree ?: return@SequenceAdvancedActions done(false)
            val node = findSequenceNode(doc.root, id)
            if (node == null || !treeSessionAllowedNow(doc)) return@SequenceAdvancedActions done(false)
            val live = liveState.value
            val rev = doc.base
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.saveSequenceTemplate("target", name, node.editorJson(), rev) { newRevision ->
                val now = liveState.value
                if (tree === doc && treeAllowsEditing(now, ignoreApplying = true) &&
                    now.mount.sessionId == session && now.mount.controlEpoch == epoch
                ) {
                    doc.acknowledge(rev, newRevision)
                    done(true)
                } else done(false)
            }
        },
        insertSnippet = { kind, parentId, name, done ->
            val doc = tree ?: return@SequenceAdvancedActions done(false)
            if (!treeSessionAllowed(doc, liveState.value, ignoreApplying = true) || doc.locked) {
                return@SequenceAdvancedActions done(false)
            }
            val live = liveState.value
            val rev = doc.base
            val generation = doc.generation
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.readSequenceSnippet(kind, name) { json ->
                val now = liveState.value
                if (tree === doc && treeSessionAllowed(doc, now, ignoreApplying = true) &&
                    now.mount.sessionId == session && now.mount.controlEpoch == epoch &&
                    doc.base == rev && doc.generation == generation && !doc.locked
                ) {
                    done(doc.insert(parentId, kind, json))
                } else done(false)
            }
        },
        addTarget = { sky ->
            val doc = tree ?: return@SequenceAdvancedActions
            if (treeSessionAllowedNow(doc) && !doc.locked) doc.addTarget(sky)
        },
        apply = {
            val doc = tree ?: return@SequenceAdvancedActions
            if (!treeSessionAllowedNow(doc) || doc.locked || !doc.dirty) return@SequenceAdvancedActions
            val live = liveState.value
            val rev = doc.base
            val submitted = doc.json
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.writeSequenceDocument(submitted, rev) { newRevision ->
                val now = liveState.value
                if (tree === doc && treeAllowsEditing(now, ignoreApplying = true) &&
                    now.mount.sessionId == session && now.mount.controlEpoch == epoch
                ) doc.acknowledge(rev, newRevision, submitted)
            }
        },
        discard = {
            if (liveState.value.canControl && liveState.value.capabilities.sequence) tree = null
        },
        readPointing = { id ->
            val doc = tree ?: return@SequenceAdvancedActions
            if (!treeSessionAllowed(doc, liveState.value, ignoreApplying = true) || doc.locked) {
                return@SequenceAdvancedActions
            }
            val live = liveState.value
            val rev = doc.base
            val generation = doc.generation
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.readSequencePointing { ra, dec ->
                val now = liveState.value
                if (tree === doc && treeSessionAllowed(doc, now, ignoreApplying = true) &&
                    now.mount.sessionId == session && now.mount.controlEpoch == epoch &&
                    doc.base == rev && doc.generation == generation && !doc.locked
                ) {
                    doc.edit { root ->
                        val node = findSequenceNode(root, id) ?: return@edit false
                        com.indigo.mobileobservatory.sequence.applyDsoSkyTarget(
                            root, id,
                            com.indigo.mobileobservatory.sequence.dsoTargetName(node) ?: "Target",
                            ra, dec,
                            com.indigo.mobileobservatory.sequence.dsoPositionAngle(node) ?: 0.0
                        )
                    }
                }
            }
        },
        readAltitude = remember(
            actions.tasks,
            Triple(
                state.canControl,
                state.capabilities.sequence,
                state.mount.siteLatitudeDeg to state.mount.siteLongitudeDeg
            )
        ) {
            if (canReadSequenceAltitude(
                    canControl = state.canControl,
                    sequenceCapability = state.capabilities.sequence,
                    siteLatitudeDeg = state.mount.siteLatitudeDeg,
                    siteLongitudeDeg = state.mount.siteLongitudeDeg
                )
            ) {
                actions.tasks::readSequenceAltitude
            } else null
        }
    )

    val altitudeRequest = remoteSequenceAltitudeRequest(state)
    val altitudeKey = RemoteSequenceAltitudeKey(
        canControl = state.canControl,
        sequenceCapability = state.capabilities.sequence,
        baseUrl = state.baseUrl,
        sessionId = state.mount.sessionId,
        controlEpoch = state.mount.controlEpoch,
        revision = sequence.revision,
        raHours = sequence.raHours,
        decDegrees = sequence.decDegrees,
        siteLatitudeDeg = state.mount.siteLatitudeDeg,
        siteLongitudeDeg = state.mount.siteLongitudeDeg,
        hostCurve = sequence.altitudeCurve
    )
    var altitudeCurve by remember(altitudeKey) { mutableStateOf(sequence.altitudeCurve) }
    val altitudeRequestToken = remember { LongArray(1) }
    DisposableEffect(Unit) {
        onDispose { altitudeRequestToken[0] += 1L }
    }
    LaunchedEffect(altitudeKey) {
        altitudeRequestToken[0] += 1L
        val token = altitudeRequestToken[0]
        altitudeCurve = sequence.altitudeCurve
        val request = altitudeRequest ?: return@LaunchedEffect
        actions.tasks.readSequenceAltitude(request.raHours, request.decDegrees) { values ->
            if (altitudeRequestToken[0] != token) return@readSequenceAltitude
            if (!remoteSequenceAltitudeMatches(liveState.value, request)) return@readSequenceAltitude
            altitudeCurve = values.filter { it.isFinite() && it in -90.0..90.0 }
        }
    }

    val workspaceUi = SequenceWorkspaceUi(
        canControl = canControl,
        readOnlyReason = state.control.reason?.takeIf(String::isNotBlank),
        phase = sequence.phase,
        message = sequence.message,
        statusTitle = title,
        framesDone = sequence.framesDone,
        plannedFrames = sequence.plannedFrames,
        mode = sequence.mode,
        draft = draft,
        simpleDirty = edit != null,
        simpleConflict = simpleConflict,
        simpleSaveEnabled = canEdit && !simpleConflict && revision != null && draft != null,
        simpleValid = draft?.validForUpload(hardware.filterWheelConnected) == true,
        canStart = canStart,
        confirmStart = true,
        title = sequence.title,
        planTitle = sequence.planTitle,
        overviewZh = sequence.overviewZh,
        overviewEn = sequence.overviewEn,
        overviewComplete = sequence.overviewComplete,
        revision = revision,
        locked = sequence.locked,
        requiresSkip = sequence.requiresSkip,
        applying = sequence.applying,
        templates = sequence.templates,
        setTemplates = sequence.setTemplates,
        savedTargets = sequence.savedTargets,
        showEditTemplates = true,
        skyTarget = sequenceSkyTargetForUi(state),
        hardware = hardware,
        mount = state.mount,
        camera = state.camera,
        guide = state.guide,
        filters = state.equipment.filterWheel.slotNames,
        siteLatitudeDeg = state.mount.siteLatitudeDeg,
        siteLongitudeDeg = state.mount.siteLongitudeDeg,
        pointingRaHours = state.mount.raHours.takeIf { state.mount.connected },
        pointingDecDeg = state.mount.decDegrees.takeIf { state.mount.connected },
        history = history,
        autofocus = sequence.autofocus,
        autofocusProgress = sequence.autofocusProgress,
        altitudeCurve = altitudeCurve,
        executionReady = remoteSequenceExecutionReady(sequence),
        advancedSupported = useTree,
        advancedLoading = false,
        advancedLoadFailed = false,
        advancedConflict = treeConflict,
        advanced = advancedUi,
        sessionKey = listOfNotNull(
            state.baseUrl, state.mount.sessionId?.toString(), state.control.role.name
        ).joinToString("|"),
        controlEpoch = state.mount.controlEpoch,
        fileMessage = fileMessage
    )
    val workspaceGuard = workspaceUi.actionGuard()

    val workspaceActions = SequenceWorkspaceActions(
        advanced = advancedActions,
        onBack = actions.navigation::closePage,
        requestStart = { confirmRestart, guard ->
            val live = liveState.value
            if (guard == workspaceGuard && guard.startableFor(workspaceUi) &&
                live.canControl && live.capabilities.sequence && guard.hardware == remoteSequenceHardware(live)
            ) SequenceStartDecision.Start(confirmRestart) else SequenceStartDecision.Blocked
        },
        start = { _, guard ->
            val live = liveState.value
            val rev = live.sequence.revision
            if (guard == workspaceGuard && guard.startableFor(workspaceUi) &&
                live.canControl && live.capabilities.sequence && rev != null &&
                rev == guard.revision && live.sequence.mode.equals(guard.mode, true) &&
                !live.sequence.active && !live.sequence.locked && !live.sequence.applying &&
                guard.hardware == remoteSequenceHardware(live)
            ) actions.tasks.startSequence(rev)
        },
        pause = {
            val live = liveState.value
            if (live.canControl && live.capabilities.sequence && live.sequence.running && !live.sequence.applying) {
                actions.tasks.pauseSequence()
            }
        },
        resume = {
            val live = liveState.value
            if (live.canControl && live.capabilities.sequence && live.sequence.paused &&
                !live.sequence.applying && !live.sequence.requiresSkip
            ) actions.tasks.resumeSequence()
        },
        stop = {
            val live = liveState.value
            if (live.canControl && live.capabilities.sequence && live.sequence.active) actions.tasks.stopSequence()
        },
        skip = {
            val live = liveState.value
            if (live.canControl && live.capabilities.sequence && live.sequence.active && !live.sequence.applying) {
                actions.tasks.skipSequence()
            }
        },
        skipToEnd = {
            val live = liveState.value
            if (live.canControl && live.capabilities.sequence && live.sequence.active && !live.sequence.applying) {
                actions.tasks.skipSequenceToEnd()
            }
        },
        setMode = { mode ->
            val live = liveState.value
            val rev = live.sequence.revision
            if (canEditLive() && rev != null && tree?.dirty != true) {
                if (mode != "simple" && !live.sequence.treeEditor) return@SequenceWorkspaceActions
                actions.tasks.setSequenceMode(mode, rev)
                if (mode != "advanced") tree = null
            }
        },
        onDraftChange = { changed ->
            val live = liveState.value
            val seq = live.sequence
            val currentEdit = pending?.takeUnless { !seq.mode.equals("simple", true) || it.draft == seq.draft }
            if (live.canControl && live.capabilities.sequence && seq.mode.equals("simple", true) &&
                !seq.active && !seq.locked && !seq.applying && !seq.phase.equals("interrupted", true) &&
                currentEdit?.conflicts(seq) != true
            ) {
                pending = if (changed == seq.draft) null
                else pendingSimpleEdit(seq, changed)
            }
        },
        saveSimple = {
            val live = liveState.value
            val seq = live.sequence
            val currentEdit = pending?.takeUnless { !seq.mode.equals("simple", true) || it.draft == seq.draft }
            if (live.canControl && live.capabilities.sequence && currentEdit != null && seq.revision != null &&
                !seq.active && !seq.locked && !seq.applying && !currentEdit.conflicts(seq) &&
                currentEdit.draft.validForUpload(hardware.filterWheelConnected)
            ) {
                actions.tasks.configureSequence(currentEdit.draft, seq.revision)
            } else if (currentEdit == null) pending = null
        },
        reloadSimple = {
            if (liveState.value.canControl) pending = null
        },
        loadTemplate = { name ->
            val live = liveState.value
            val rev = live.sequence.revision
            if (live.canControl && live.capabilities.sequence && rev != null &&
                !live.sequence.active && !live.sequence.locked && !live.sequence.applying &&
                pending == null && tree?.dirty != true
            ) actions.tasks.loadSequenceTemplate("sequence", name, rev)
        },
        importFile = remoteSequenceFilePicker?.let { picker ->
            {
                val live = liveState.value
                val rev = live.sequence.revision
                if (pending != null || tree?.dirty == true) {
                    fileMessage = unsavedText
                } else if (live.canControl && live.capabilities.sequence && rev != null &&
                    !live.sequence.active && !live.sequence.locked && !live.sequence.applying
                ) {
                    coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        val picked = runCatching { picker.pickJsonFile() }
                            .getOrElse { error ->
                                fileMessage = fileErrorText.replace("%1\$s", error.message.orEmpty())
                                return@launch
                            } ?: return@launch
                        if (picked.error != null) {
                            fileMessage = fileErrorText.replace("%1\$s", picked.error)
                            return@launch
                        }
                        val parsed = runCatching { parseEditorNode(picked.json) }.getOrElse { error ->
                            fileMessage = fileErrorText.replace("%1\$s", error.message ?: "Invalid JSON")
                            return@launch
                        }
                        if (parsed.className != "SequenceRootContainer") {
                            fileMessage = fileErrorText.replace("%1\$s", "Expected a NINA sequence root")
                            return@launch
                        }
                        if (pending != null || tree?.dirty == true) {
                            fileMessage = unsavedText
                            return@launch
                        }
                        val rawName = picked.name
                            .substringAfterLast('/')
                            .substringAfterLast('\\')
                            .substringBeforeLast('.', missingDelimiterValue = picked.name)
                            .ifBlank { parsed.textField("Name").orEmpty().ifBlank { "sequence" } }
                        val stem = sequenceFileStem(rawName)
                        val currentLive = liveState.value
                        val currentRev = currentLive.sequence.revision ?: return@launch
                        val willOverwrite = currentLive.sequence.templates.any { it.equals(stem, ignoreCase = true) }
                        if (willOverwrite) {
                            pendingImport = PendingSequenceImport(stem, picked.json)
                        } else {
                            actions.tasks.importSequenceFile(stem, picked.json, currentRev) { newRev, savedName ->
                                if (newRev != null && savedName != null) {
                                    pending = null
                                    tree = null
                                    fileMessage = importedText.replace("%1\$s", savedName)
                                } else {
                                    fileMessage = fileErrorText.replace("%1\$s", "Upload failed")
                                }
                            }
                        }
                    }
                }
            }
        },
        exportFile = if (remoteSequenceFilePicker != null && useTree && !sequence.mode.equals("simple", ignoreCase = true)) {
            {
                val live = liveState.value
                val rev = live.sequence.revision
                val doc = tree
                if (doc != null) {
                    val name = sequenceFileStem(doc.root.textField("Name").orEmpty().ifBlank { "sequence" })
                    downloadSequenceJsonFile("$name.json", doc.root.editorJson())
                    fileMessage = exportedText
                } else if (live.canControl && live.capabilities.sequence && rev != null) {
                    actions.tasks.readSequenceDocument(rev) { json ->
                        val fallback = sequenceFileStem(live.sequence.title.ifBlank { "sequence" })
                        downloadSequenceJsonFile("$fallback.json", json)
                        fileMessage = exportedText
                    }
                }
            }
        } else null,
        exportTemplate = if (remoteSequenceFilePicker != null) {
            { name ->
                actions.tasks.readSequenceSnippet("sequence", name) { json ->
                    downloadSequenceJsonFile("${sequenceFileStem(name)}.json", json)
                    fileMessage = exportedText
                }
            }
        } else null,
        deleteTemplate = { name, onResult ->
            val live = liveState.value
            val rev = live.sequence.revision
            if (live.canControl && live.capabilities.sequence && rev != null &&
                !live.sequence.active && !live.sequence.locked && !live.sequence.applying
            ) {
                actions.tasks.deleteSequenceTemplate("sequence", name, rev) { newRevision ->
                    if (newRevision != null) {
                        tree?.let { doc ->
                            if (doc.base == rev) doc.acknowledge(rev, newRevision)
                        }
                        fileMessage = deletedText.replace("%1\$s", name)
                        onResult(true)
                    } else {
                        fileMessage = fileErrorText.replace("%1\$s", name)
                        onResult(false)
                    }
                }
            } else {
                onResult(false)
            }
        },
        renameTemplate = { name, newName, onResult ->
            val live = liveState.value
            val rev = live.sequence.revision
            if (live.canControl && live.capabilities.sequence && rev != null &&
                !live.sequence.active && !live.sequence.locked && !live.sequence.applying
            ) {
                actions.tasks.renameSequenceTemplate("sequence", name, newName, rev) { newRevision, renamed ->
                    if (newRevision != null && renamed != null) {
                        tree?.let { doc ->
                            if (doc.base == rev) doc.acknowledge(rev, newRevision)
                        }
                        fileMessage = renamedText.replace("%1\$s", renamed)
                        onResult(true)
                    } else {
                        fileMessage = fileErrorText.replace("%1\$s", newName)
                        onResult(false)
                    }
                }
            } else {
                onResult(false)
            }
        },
        requestDocument = ::requestTree,
        reloadAdvanced = {
            if (liveState.value.canControl && liveState.value.capabilities.sequence) tree = null
        },
        openGuiding = actions.navigation::openGuide,
        openAccessories = actions.navigation::openEquipment
    )

    SequencePage(
        state = workspaceUi,
        actions = workspaceActions,
        modifier = modifier.fillMaxWidth()
    )

    pendingImport?.let { queued ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(stringResource(Res.string.sequence_tree_overwrite, queued.stem)) },
            text = { Text(stringResource(Res.string.sequence_save_overwrite_note)) },
            confirmButton = {
                ObservatoryPrimaryButton(onClick = {
                    pendingImport = null
                    val currentLive = liveState.value
                    val currentRev = currentLive.sequence.revision
                    if (pending != null || tree?.dirty == true) {
                        fileMessage = unsavedText
                        return@ObservatoryPrimaryButton
                    }
                    if (currentLive.canControl && currentLive.capabilities.sequence && currentRev != null &&
                        !currentLive.sequence.active && !currentLive.sequence.locked && !currentLive.sequence.applying
                    ) {
                        actions.tasks.importSequenceFile(queued.stem, queued.json, currentRev) { newRev, savedName ->
                            if (newRev != null && savedName != null) {
                                pending = null
                                tree = null
                                fileMessage = importedText.replace("%1\$s", savedName)
                            } else {
                                fileMessage = fileErrorText.replace("%1\$s", "Upload failed")
                            }
                        }
                    }
                }) { Text(stringResource(Res.string.sequence_save)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) { Text(stringResource(Res.string.cancel)) }
            }
        )
    }
}

private data class PendingSequenceImport(
    val stem: String,
    val json: String
)

private data class RemoteSequenceAltitudeKey(
    val canControl: Boolean,
    val sequenceCapability: Boolean,
    val baseUrl: String?,
    val sessionId: Long?,
    val controlEpoch: Long,
    val revision: Int?,
    val raHours: Double,
    val decDegrees: Double,
    val siteLatitudeDeg: Double?,
    val siteLongitudeDeg: Double?,
    val hostCurve: List<Double>
)

internal data class RemoteSequenceAltitudeRequest(
    val raHours: Double,
    val decDegrees: Double,
    val siteLatitudeDeg: Double,
    val siteLongitudeDeg: Double,
    val revision: Int,
    val baseUrl: String? = null,
    val sessionId: Long? = null,
    val controlEpoch: Long = 0L
)

/**
 * The Host computes the altitude curve through sequence.altitude.get. Only an
 * active controller with a known target, site and revision may request it.
 * Viewers, reconnecting sessions and Host summaries without a curve stay empty.
 */
internal fun remoteSequenceAltitudeRequest(state: ObservatorySessionUi): RemoteSequenceAltitudeRequest? {
    if (!state.canControl || !state.capabilities.sequence) return null
    val sequence = state.sequence
    if (sequence.altitudeCurve.isNotEmpty()) return null
    val revision = sequence.revision ?: return null
    val latitude = state.mount.siteLatitudeDeg ?: return null
    val longitude = state.mount.siteLongitudeDeg ?: return null
    if (!sequence.raHours.isFinite() || sequence.raHours !in 0.0..24.0) return null
    if (!sequence.decDegrees.isFinite() || sequence.decDegrees !in -90.0..90.0) return null
    if (!latitude.isFinite() || latitude !in -90.0..90.0) return null
    if (!longitude.isFinite() || longitude !in -180.0..180.0) return null
    return RemoteSequenceAltitudeRequest(
        raHours = sequence.raHours,
        decDegrees = sequence.decDegrees,
        siteLatitudeDeg = latitude,
        siteLongitudeDeg = longitude,
        revision = revision,
        baseUrl = state.baseUrl,
        sessionId = state.mount.sessionId,
        controlEpoch = state.mount.controlEpoch
    )
}

internal fun canReadSequenceAltitude(
    canControl: Boolean,
    sequenceCapability: Boolean,
    siteLatitudeDeg: Double?,
    siteLongitudeDeg: Double?
): Boolean = canControl && sequenceCapability &&
    siteLatitudeDeg != null && siteLongitudeDeg != null

internal fun remoteSequenceAltitudeMatches(
    state: ObservatorySessionUi,
    request: RemoteSequenceAltitudeRequest
): Boolean {
    if (!state.canControl || !state.capabilities.sequence) return false
    if (state.baseUrl != request.baseUrl ||
        state.mount.sessionId != request.sessionId ||
        state.mount.controlEpoch != request.controlEpoch
    ) return false
    val sequence = state.sequence
    return sequence.revision == request.revision &&
        sequence.raHours == request.raHours &&
        sequence.decDegrees == request.decDegrees &&
        state.mount.siteLatitudeDeg == request.siteLatitudeDeg &&
        state.mount.siteLongitudeDeg == request.siteLongitudeDeg &&
        sequence.altitudeCurve.isEmpty()
}

internal fun remoteSequenceExecutionReady(sequence: ObservatorySequenceUi): Boolean =
    sequence.autofocusProgress?.running != true

private fun remoteSequenceHardware(state: ObservatorySessionUi) = SequenceHardwareSnapshot(
    cameraConnected = state.camera.connected,
    coolingCapable = state.camera.coolingSupported,
    usbBandwidthCapable = state.camera.usbBandwidthRange != null,
    dewHeater = state.equipment.powerBox.dewHeaters.isNotEmpty(),
    filterWheelConnected = state.equipment.filterWheel.connected,
    filterNames = state.equipment.filterWheel.slotNames,
    focuserConnected = state.equipment.focuser.connected,
    focuserHasTemperature = state.equipment.focuser.temperatureC != null,
    guiderConnected = state.guide.connected,
    mountConnected = state.mount.connected,
    coverConnected = state.equipment.cover.connected,
    rotatorConnected = state.equipment.rotator.connected,
    flatPanelConnected = state.equipment.cover.connected && state.equipment.cover.maxBrightness > 0
)

// Match the Host command wire limits. Scientific validation and execution stay on the Host.
internal fun SimpleSequenceDraft.validForUpload(filterWheelConnected: Boolean = true): Boolean =
    title.isNotBlank() && title.length <= 80 && raHours in 0.0..24.0 && decDegrees in -90.0..90.0 &&
        positionAngleDeg in -360.0..360.0 && (coolToC == null || coolToC in -273.15..1000.0) &&
        (ditherEvery == null || ditherEvery in 1..1_000_000) && ditherPixels in 0.0..1000.0 &&
        (altitudeEndDeg == null || altitudeEndDeg in -90.0..90.0) &&
        targets.size <= 500 && rows.size <= 64 &&
        (rows.isNotEmpty() || centerBefore) &&
        !(centerBefore && rotateBefore && centerPolicy.auxiliary) &&
        rows.all { it.validForUpload(filterWheelConnected) } &&
        targets.all { target ->
            target.name.isNotBlank() && target.name.length <= 80 &&
                target.raHours in 0.0..24.0 && target.decDegrees in -90.0..90.0 &&
                target.positionAngleDeg in -360.0..360.0 &&
                target.loopCount in 1..10_000 &&
                target.rows.size <= 64 &&
                target.rows.all { it.validForUpload(filterWheelConnected) }
        }

private fun SimpleExposureRow.validForUpload(filterWheelConnected: Boolean): Boolean =
    exposureSeconds in 0.001..86400.0 && count in 1..10000 && gain in -1..10000 &&
        offset in -1..1_000_000 && binX in 1..16 && binY in 1..16 &&
        filterName.orEmpty().length <= 80 &&
        (filterWheelConnected || filterName.isNullOrBlank())
