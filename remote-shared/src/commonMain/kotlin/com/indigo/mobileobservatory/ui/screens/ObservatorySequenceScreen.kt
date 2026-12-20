package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.sequence_overview
import com.indigo.mobileobservatory.sequence.NinaNode
import com.indigo.mobileobservatory.sequence.SequenceEditorDocument
import com.indigo.mobileobservatory.sequence.SequenceSkyTarget
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.editorJson
import com.indigo.mobileobservatory.sequence.findSequenceNode
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatorySequenceUi
import org.jetbrains.compose.resources.stringResource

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
    @Suppress("UNUSED_PARAMETER") editorSlot: (@Composable () -> Unit)? = null
) {
    val liveState = rememberUpdatedState(state)
    val sequence = state.sequence
    val revision = sequence.revision
    val advanced = !sequence.mode.equals("simple", true)
    val interrupted = sequence.phase.equals("interrupted", true)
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
    val canEdit = canControl && !sequence.active && !sequence.locked && !sequence.applying &&
        !interrupted && !conflict
    val dirty = edit != null || tree?.dirty == true
    val title = if (advanced) sequence.planTitle else sequence.title
    val overview = if (advanced) {
        stringResource(Res.string.sequence_overview, sequence.overviewZh, sequence.overviewEn)
    } else {
        draft?.rows?.filter { it.enabled }?.joinToString("\n") { row ->
            listOfNotNull(row.filterName, row.count.toString() + " × " + row.exposureSeconds + " s")
                .joinToString(" · ")
        }.orEmpty()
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
        if (!live.canControl || !live.capabilities.sequence || rev == null ||
            !seq.mode.equals("advanced", true) || !seq.treeEditor ||
            seq.active || seq.locked || seq.applying || seq.phase.equals("interrupted", true)
        ) return
        val existing = tree
        if (existing?.dirty == true) return
        // A clean tree acknowledged above the polled revision is waiting for the Host poll.
        if (existing != null && existing.base >= rev) return
        val session = live.mount.sessionId
        val epoch = live.mount.controlEpoch
        actions.tasks.readSequenceDocument(rev) { json ->
            val now = liveState.value
            if (tree !== existing || !now.canControl || !now.capabilities.sequence ||
                now.mount.sessionId != session || now.mount.controlEpoch != epoch ||
                now.sequence.revision != rev || !now.sequence.mode.equals("advanced", true)
            ) return@readSequenceDocument
            tree = runCatching { SequenceEditorDocument(json, rev) }.getOrNull()
        }
    }

    fun treeSessionAllowed(doc: SequenceEditorDocument): Boolean {
        val live = liveState.value
        return live.canControl && live.capabilities.sequence &&
            live.sequence.mode.equals("advanced", true) &&
            live.sequence.revision == doc.base && tree === doc &&
            !live.sequence.active && !live.sequence.locked && !live.sequence.applying
    }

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
        return live.canControl && live.capabilities.sequence && seq.revision != null &&
            !seq.active && !seq.locked && !seq.applying && !seq.phase.equals("interrupted", true) &&
            currentEdit == null && !treeDirty
    }

    val advancedActions = SequenceAdvancedActions(
        edit = { block ->
            val doc = tree ?: return@SequenceAdvancedActions
            if (!treeSessionAllowed(doc)) return@SequenceAdvancedActions
            doc.edit(block)
        },
        undo = { tree?.takeIf(::treeSessionAllowed)?.undo() },
        redo = { tree?.takeIf(::treeSessionAllowed)?.redo() },
        setLocked = { locked ->
            val doc = tree ?: return@SequenceAdvancedActions
            if (treeSessionAllowed(doc)) doc.locked = locked
        },
        load = { name ->
            val live = liveState.value
            val rev = live.sequence.revision
            val doc = tree ?: return@SequenceAdvancedActions
            if (rev != null && treeSessionAllowed(doc) && !doc.dirty && !doc.locked) {
                actions.tasks.loadSequenceTemplate("sequence", name, rev)
            }
        },
        saveSequence = { name, done ->
            val doc = tree ?: return@SequenceAdvancedActions done(false)
            if (!treeSessionAllowed(doc)) return@SequenceAdvancedActions done(false)
            val live = liveState.value
            val rev = doc.base
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.saveSequenceTemplate("sequence", name, doc.root.editorJson(), rev) { newRevision ->
                val now = liveState.value
                if (tree === doc && now.canControl && now.capabilities.sequence &&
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
            if (node == null || !treeSessionAllowed(doc)) return@SequenceAdvancedActions done(false)
            val live = liveState.value
            val rev = doc.base
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.saveSequenceTemplate("set", name, node.editorJson(), rev) { newRevision ->
                val now = liveState.value
                if (tree === doc && now.canControl && now.capabilities.sequence &&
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
            if (node == null || !treeSessionAllowed(doc)) return@SequenceAdvancedActions done(false)
            val live = liveState.value
            val rev = doc.base
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.saveSequenceTemplate("target", name, node.editorJson(), rev) { newRevision ->
                val now = liveState.value
                if (tree === doc && now.canControl && now.capabilities.sequence &&
                    now.mount.sessionId == session && now.mount.controlEpoch == epoch
                ) {
                    doc.acknowledge(rev, newRevision)
                    done(true)
                } else done(false)
            }
        },
        insertSnippet = { kind, parentId, name, done ->
            val doc = tree ?: return@SequenceAdvancedActions done(false)
            if (!treeSessionAllowed(doc) || doc.locked) return@SequenceAdvancedActions done(false)
            val live = liveState.value
            val rev = doc.base
            val generation = doc.generation
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.readSequenceSnippet(kind, name) { json ->
                val now = liveState.value
                if (tree === doc && now.canControl && now.capabilities.sequence &&
                    now.mount.sessionId == session && now.mount.controlEpoch == epoch &&
                    doc.base == rev && doc.generation == generation && !doc.locked
                ) {
                    done(doc.insert(parentId, kind, json))
                } else done(false)
            }
        },
        addTarget = { sky ->
            val doc = tree ?: return@SequenceAdvancedActions
            if (treeSessionAllowed(doc) && !doc.locked) doc.addTarget(sky)
        },
        apply = {
            val doc = tree ?: return@SequenceAdvancedActions
            if (!treeSessionAllowed(doc) || doc.locked || !doc.dirty) return@SequenceAdvancedActions
            val live = liveState.value
            val rev = doc.base
            val submitted = doc.json
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.writeSequenceDocument(submitted, rev) { newRevision ->
                val now = liveState.value
                if (tree === doc && now.canControl && now.capabilities.sequence &&
                    now.mount.sessionId == session && now.mount.controlEpoch == epoch
                ) doc.acknowledge(rev, newRevision, submitted)
            }
        },
        discard = {
            if (liveState.value.canControl && liveState.value.capabilities.sequence) tree = null
        },
        readPointing = { id ->
            val doc = tree ?: return@SequenceAdvancedActions
            if (!treeSessionAllowed(doc) || doc.locked) return@SequenceAdvancedActions
            val live = liveState.value
            val rev = doc.base
            val generation = doc.generation
            val session = live.mount.sessionId
            val epoch = live.mount.controlEpoch
            actions.tasks.readSequencePointing { ra, dec ->
                val now = liveState.value
                if (tree === doc && now.canControl && now.capabilities.sequence &&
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
        readAltitude = remember(actions.tasks, state.mount.siteLatitudeDeg, state.mount.siteLongitudeDeg) {
            if (state.mount.siteLatitudeDeg != null && state.mount.siteLongitudeDeg != null) {
                actions.tasks::readSequenceAltitude
            } else null
        }
    )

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
        simpleValid = draft?.validForUpload() == true,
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
        skyTarget = state.targets.selected?.takeIf { it.hasPosition && it.frame == "J2000" }?.let {
            SequenceSkyTarget(it.name, it.raHours, it.decDegrees)
        },
        hardware = hardware,
        mount = state.mount,
        camera = state.camera,
        guide = state.guide,
        filters = state.equipment.filterWheel.slotNames,
        siteLatitudeDeg = state.mount.siteLatitudeDeg,
        siteLongitudeDeg = state.mount.siteLongitudeDeg,
        pointingRaHours = state.mount.raHours.takeIf { state.mount.connected },
        pointingDecDeg = state.mount.decDegrees.takeIf { state.mount.connected },
        advancedSupported = useTree,
        advancedLoading = false,
        advancedLoadFailed = false,
        advancedConflict = treeConflict,
        advanced = advancedUi,
        sessionKey = listOfNotNull(
            state.baseUrl, state.mount.sessionId?.toString(), state.control.role.name
        ).joinToString("|"),
        controlEpoch = state.mount.controlEpoch
    )
    val workspaceGuard = workspaceUi.actionGuard()

    val workspaceActions = SequenceWorkspaceActions(
        advanced = advancedActions,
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
                currentEdit.draft.validForUpload()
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
}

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
