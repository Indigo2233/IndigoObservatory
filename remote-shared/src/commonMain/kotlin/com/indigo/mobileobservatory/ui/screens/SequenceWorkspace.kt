package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.sequence.*
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.catalog.SequenceIssue
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryBackButton
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton
import com.indigo.mobileobservatory.ui.components.ObservatorySegmentedToggle
import com.indigo.mobileobservatory.ui.components.ObservatorySectionHeader
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusProgressUi
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraUi
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import org.jetbrains.compose.resources.stringResource

data class SequenceVirtualStatusUi(
    val dewHeaterOn: Boolean = false,
    val usbLimit: Int = 40,
    val flatLightOn: Boolean = false,
    val flatBrightness: Int = 0,
    val lastCoolingDurationMinutes: Double = 0.0,
    val lastWarmingDurationMinutes: Double = 0.0,
    val guideForceCalibration: Boolean = false
)

data class SequenceAdvancedUi(
    val root: NinaNode,
    val generation: Int,
    val baseRevision: Int? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val locked: Boolean = false,
    val dirty: Boolean = false,
    val applying: Boolean = false,
    val templateNames: List<String> = emptyList(),
    val setTemplateNames: List<String> = emptyList(),
    val savedTargetNames: List<String> = emptyList(),
    val confirmOverwrite: Boolean = true,
    val templateActionLabel: String = "save",
    val runNodeId: String? = null,
    val nodeStatus: Map<String, String> = emptyMap()
)

data class SequenceAdvancedActions(
    val edit: ((NinaNode) -> Boolean) -> Unit = {},
    val undo: () -> Unit = {},
    val redo: () -> Unit = {},
    val setLocked: (Boolean) -> Unit = {},
    val load: (String) -> Unit = {},
    val saveSequence: (name: String, onResult: (Boolean) -> Unit) -> Unit = { _, done -> done(true) },
    val saveSet: (id: String, name: String, onResult: (Boolean) -> Unit) -> Unit = { _, _, done -> done(true) },
    val saveTarget: (id: String, name: String, onResult: (Boolean) -> Unit) -> Unit = { _, _, done -> done(true) },
    val insertSnippet: (kind: String, parentId: String, name: String, onResult: (Boolean) -> Unit) -> Unit =
        { _, _, _, done -> done(false) },
    val renameSnippet: ((kind: String, oldName: String, newName: String) -> Unit)? = null,
    val deleteSnippet: ((kind: String, name: String) -> Unit)? = null,
    val addTarget: (SequenceSkyTarget) -> Unit = {},
    val apply: () -> Unit = {},
    val discard: () -> Unit = {},
    val readPointing: ((String) -> Unit)? = null,
    val readAltitude: ((Double, Double, (List<Double>) -> Unit) -> Unit)? = null,
    val altitudeCurve: (Double, Double) -> List<Double> = { _, _ -> emptyList() },
    val horizonCurve: (Double, Double) -> List<Double> = { _, _ -> emptyList() }
)

sealed class SequenceStartDecision {
    data class Start(val confirmRestart: Boolean = false) : SequenceStartDecision()
    object ConfirmRestart : SequenceStartDecision()
    data class ReviewIssues(
        val issues: List<SequenceIssue>,
        val confirmRestart: Boolean = false
    ) : SequenceStartDecision()
    object Blocked : SequenceStartDecision()
}

/** Values that make a confirmation meaningful. Any change invalidates the pending action. */
data class SequenceActionGuard(
    val sessionKey: String?,
    val controlEpoch: Long,
    val canControl: Boolean,
    val phase: String,
    val revision: Int?,
    val mode: String,
    val draft: SimpleSequenceDraft?,
    val simpleDirty: Boolean,
    val simpleConflict: Boolean,
    val locked: Boolean,
    val applying: Boolean,
    val checkingRecovery: Boolean,
    val canStart: Boolean,
    val planTitle: String,
    val overviewZh: String,
    val overviewEn: String,
    val advancedGeneration: Int?,
    val advancedDirty: Boolean,
    val advancedLocked: Boolean,
    val advancedConflict: Boolean,
    val hardware: SequenceHardwareSnapshot,
    val executionReady: Boolean
)

fun SequenceWorkspaceUi.actionGuard(): SequenceActionGuard = SequenceActionGuard(
    sessionKey = sessionKey,
    controlEpoch = controlEpoch,
    canControl = canControl,
    phase = sequencePhaseKind(phase).name,
    revision = revision,
    mode = mode.lowercase(),
    draft = draft,
    simpleDirty = simpleDirty,
    simpleConflict = simpleConflict,
    locked = locked,
    applying = applying,
    checkingRecovery = checkingRecovery,
    canStart = canStart,
    planTitle = planTitle,
    overviewZh = overviewZh,
    overviewEn = overviewEn,
    advancedGeneration = advanced?.generation,
    advancedDirty = advanced?.dirty == true,
    advancedLocked = advanced?.locked == true || locked,
    advancedConflict = advancedConflict,
    hardware = hardware,
    executionReady = executionReady
)

fun SequenceActionGuard.matches(state: SequenceWorkspaceUi): Boolean = this == state.actionGuard()

fun SequenceActionGuard.editableFor(state: SequenceWorkspaceUi): Boolean =
    matches(state) && canControl && !locked && !applying && !simpleConflict && !advancedConflict &&
        sequencePhaseKind(phase) !in listOf(SequencePhaseKind.Running, SequencePhaseKind.Paused)

fun SequenceActionGuard.startableFor(state: SequenceWorkspaceUi): Boolean =
    editableFor(state) && canStart && executionReady && !simpleDirty && !advancedDirty && !advancedLocked

private sealed class PendingSequenceAction {
    abstract val guard: SequenceActionGuard
    data class StartReview(override val guard: SequenceActionGuard) : PendingSequenceAction()
    data class Restart(override val guard: SequenceActionGuard) : PendingSequenceAction()
    data class ReviewIssues(
        override val guard: SequenceActionGuard,
        val issues: List<SequenceIssue>,
        val restart: Boolean
    ) : PendingSequenceAction()
    data class ImportSimple(override val guard: SequenceActionGuard) : PendingSequenceAction()
    data class LoadTemplate(
        override val guard: SequenceActionGuard,
        val name: String
    ) : PendingSequenceAction()
    data class SaveTemplate(
        override val guard: SequenceActionGuard,
        val initialName: String
    ) : PendingSequenceAction()
}

data class SequenceWorkspaceUi(
    val canControl: Boolean = true,
    val readOnlyReason: String? = null,
    val phase: String = "idle",
    val message: String? = null,
    val statusTitle: String = "",
    val framesDone: Int = 0,
    val plannedFrames: Int? = null,
    val mode: String = "simple",
    val draft: SimpleSequenceDraft? = null,
    val simpleDirty: Boolean = false,
    val simpleConflict: Boolean = false,
    val simpleSaveEnabled: Boolean = false,
    val simpleValid: Boolean = true,
    val canStart: Boolean = true,
    val confirmStart: Boolean = false,
    val title: String = "",
    val planTitle: String = "",
    val overviewZh: String = "",
    val overviewEn: String = "",
    val overviewComplete: Boolean = false,
    val revision: Int? = null,
    val locked: Boolean = false,
    val requiresSkip: Boolean = false,
    val applying: Boolean = false,
    val templates: List<String> = emptyList(),
    val setTemplates: List<String> = emptyList(),
    val savedTargets: List<String> = emptyList(),
    val showEditTemplates: Boolean = false,
    val skyTarget: SequenceSkyTarget? = null,
    val hardware: SequenceHardwareSnapshot = SequenceHardwareSnapshot(),
    val mount: ObservatoryMountUi = ObservatoryMountUi(),
    val camera: ObservatoryCameraUi = ObservatoryCameraUi(),
    val guide: ObservatoryGuideUi = ObservatoryGuideUi(),
    val filters: List<String> = emptyList(),
    val siteLatitudeDeg: Double? = null,
    val siteLongitudeDeg: Double? = null,
    val pointingRaHours: Double? = null,
    val pointingDecDeg: Double? = null,
    val frames: List<SessionFrame> = emptyList(),
    val autofocus: List<AutofocusRun> = emptyList(),
    val autofocusProgress: ObservatoryAutofocusProgressUi? = null,
    val altitudeCurve: List<Double> = emptyList(),
    val horizonCurve: List<Double> = emptyList(),
    val virtualStatus: SequenceVirtualStatusUi? = null,
    val remainingDraft: SimpleSequenceDraft? = null,
    val unconfirmedExposure: Boolean = false,
    val checkingRecovery: Boolean = false,
    val redNightMode: Boolean = false,
    val fileMessage: String? = null,
    val openEditorRequest: Int = 0,
    val executionReady: Boolean = true,
    val confirmTemplateLoad: Boolean = true,
    val advancedSupported: Boolean = false,
    val advancedLoading: Boolean = false,
    val advancedLoadFailed: Boolean = false,
    val advancedConflict: Boolean = false,
    val advanced: SequenceAdvancedUi? = null,
    val sessionKey: String? = null,
    val controlEpoch: Long = 0L
)

data class SequenceWorkspaceActions(
    val advanced: SequenceAdvancedActions = SequenceAdvancedActions(),
    val onBack: (() -> Unit)? = null,
    val start: (confirmRestart: Boolean, guard: SequenceActionGuard) -> Unit = { _, _ -> },
    val requestStart: (confirmRestart: Boolean, guard: SequenceActionGuard) -> SequenceStartDecision =
        { confirmRestart, _ -> SequenceStartDecision.Start(confirmRestart) },
    val pause: () -> Unit = {},
    val resume: () -> Unit = {},
    val stop: () -> Unit = {},
    val skip: () -> Unit = {},
    val skipToEnd: () -> Unit = {},
    val setMode: (mode: String) -> Unit = {},
    val onDraftChange: (SimpleSequenceDraft) -> Unit = {},
    val saveSimple: () -> Unit = {},
    val reloadSimple: () -> Unit = {},
    val loadTemplate: (String) -> Unit = {},
    val saveSimpleTemplate: ((String) -> Unit)? = null,
    val requestDocument: () -> Unit = {},
    val prepareRemainingDraft: () -> Boolean = { false },
    val openGuiding: () -> Unit = {},
    val openAccessories: () -> Unit = {},
    val importFile: (() -> Unit)? = null,
    val exportFile: (() -> Unit)? = null,
    val shareFile: (() -> Unit)? = null,
    val deleteTemplate: ((name: String, onResult: (Boolean) -> Unit) -> Unit)? = null,
    val renameTemplate: ((name: String, newName: String, onResult: (Boolean) -> Unit) -> Unit)? = null,
    val exportTemplate: ((name: String) -> Unit)? = null,
    val reloadAdvanced: () -> Unit = {}
)

internal enum class SequencePhaseKind { Idle, Running, Paused, Completed, Stopped, Failed, Interrupted }

internal fun sequencePhaseKind(phase: String): SequencePhaseKind = when (phase.lowercase()) {
    "running", "starting" -> SequencePhaseKind.Running
    "paused", "pausing" -> SequencePhaseKind.Paused
    "completed" -> SequencePhaseKind.Completed
    "stopped" -> SequencePhaseKind.Stopped
    "failed" -> SequencePhaseKind.Failed
    "interrupted" -> SequencePhaseKind.Interrupted
    else -> SequencePhaseKind.Idle
}

internal fun SequenceWorkspaceUi.isActive(): Boolean = sequencePhaseKind(phase) in
    listOf(SequencePhaseKind.Running, SequencePhaseKind.Paused)

internal fun SequenceWorkspaceUi.isPaused(): Boolean = sequencePhaseKind(phase) == SequencePhaseKind.Paused

internal fun SequenceWorkspaceUi.showsOfflineDraftNotice(): Boolean =
    !canControl && (simpleDirty || advanced?.dirty == true)

@Composable
fun SequencePage(
    state: SequenceWorkspaceUi,
    actions: SequenceWorkspaceActions,
    modifier: Modifier = Modifier,
    notificationOption: @Composable () -> Unit = {}
) {
    var compactChrome by rememberSaveable { mutableStateOf(true) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val bounded = constraints.hasBoundedHeight
        Column(
            if (bounded) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (!compactChrome) actions.onBack?.let { onBack ->
                ObservatorySubpageHeader(
                    title = stringResource(Res.string.tab_sequence),
                    onBack = onBack,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            SequenceWorkspaceContent(
                state = state,
                actions = actions,
                bounded = bounded,
                notificationOption = notificationOption,
                compactChrome = compactChrome,
                onToggleCompactChrome = { compactChrome = !compactChrome },
                onBack = actions.onBack
            )
        }
    }
}

@Composable
private fun ColumnScope.SequenceWorkspaceContent(
    state: SequenceWorkspaceUi,
    actions: SequenceWorkspaceActions,
    bounded: Boolean,
    notificationOption: @Composable () -> Unit,
    compactChrome: Boolean,
    onToggleCompactChrome: () -> Unit,
    onBack: (() -> Unit)?
) {
    val active = state.isActive()
    val interrupted = sequencePhaseKind(state.phase) == SequencePhaseKind.Interrupted
    val advanced = !state.mode.equals("simple", ignoreCase = true)
    val currentGuard = state.actionGuard()
    val canEdit = currentGuard.editableFor(state)
    val libraryAllowed = state.canControl && !active && !interrupted && !state.locked && !state.requiresSkip
    val offlineEdits = state.showsOfflineDraftNotice()
    val message = sequenceCenterMessage(state.message)
    val chineseReview = sequenceUsesChinese()
    val centering = remember(advanced, state.advanced?.root, state.advanced?.generation, state.draft, chineseReview) {
        if (advanced) state.advanced?.root?.centerReview(chineseReview).orEmpty()
        else listOfNotNull(state.draft?.takeIf { it.centerBefore && it.centerPolicy != SequenceCenterPolicy.LEGACY }
            ?.centerPolicy?.summary(chineseReview))
    }
    val chartColor = if (state.redNightMode) Color(0xFFE53935) else MaterialTheme.colorScheme.primary
    LaunchedEffect(
        state.mode, state.revision, state.advancedSupported,
        state.advanced == null, state.advancedConflict
    ) {
        if (advanced && state.advancedSupported && state.advanced == null && !state.advancedConflict) {
            actions.requestDocument()
        }
    }
    var templateQuery by rememberSaveable { mutableStateOf("") }
    var showLibrary by remember(state.sessionKey, state.controlEpoch) { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PendingSequenceAction?>(null) }
    val activePending = pending?.takeIf { it.guard.matches(state) }
    LaunchedEffect(currentGuard) {
        if (pending != null && pending?.guard != currentGuard) pending = null
    }
    LaunchedEffect(libraryAllowed) {
        if (!libraryAllowed) showLibrary = false
    }

    fun handleStart(confirmRestartFlag: Boolean, reviewed: Boolean = false) {
        val guard = state.actionGuard()
        if (!guard.startableFor(state)) {
            pending = null
            return
        }
        if ((state.confirmStart || centering.isNotEmpty()) && !confirmRestartFlag && !reviewed) {
            pending = PendingSequenceAction.StartReview(guard)
            return
        }
        when (val decision = actions.requestStart(confirmRestartFlag, guard)) {
            is SequenceStartDecision.Start -> actions.start(decision.confirmRestart, guard)
            SequenceStartDecision.ConfirmRestart -> pending = PendingSequenceAction.Restart(guard)
            is SequenceStartDecision.ReviewIssues -> {
                pending = PendingSequenceAction.ReviewIssues(guard, decision.issues, decision.confirmRestart)
            }
            SequenceStartDecision.Blocked -> Unit
        }
    }

    if (state.virtualStatus != null) {
        Text(
            stringResource(Res.string.sequence_virtual_devices_banner),
            color = MaterialTheme.colorScheme.secondary,
            style = MaterialTheme.typography.labelMedium
        )
    }
    if (!state.canControl) {
        Text(
            if (offlineEdits) stringResource(Res.string.sequence_edits_offline)
            else state.readOnlyReason ?: stringResource(Res.string.observatory_read_only),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium
        )
    }
    if (compactChrome) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) ObservatoryBackButton(onBack)
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SequenceModeMenu(
                    advanced = advanced,
                    enabled = canEdit && state.advancedSupported,
                    onSelect = { actions.setMode(it) }
                )
            }
            SequenceChromeToggle(compactChrome, onToggleCompactChrome)
        }
    } else {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SequenceModeMenu(
                    advanced = advanced,
                    enabled = canEdit && state.advancedSupported,
                    onSelect = { actions.setMode(it) }
                )
                SequenceFileMenu(
                    state = state,
                    actions = actions,
                    enabled = canEdit,
                    onOpenLibrary = {
                        if (currentGuard.editableFor(state)) showLibrary = true
                    },
                    onSaveTemplate = {
                        if (currentGuard.editableFor(state)) {
                            pending = PendingSequenceAction.SaveTemplate(currentGuard, state.draft?.title.orEmpty())
                        }
                    },
                    onConvertToAdvanced = {
                        val guard = state.actionGuard()
                        if (state.advancedSupported && guard.editableFor(state) &&
                            !guard.simpleDirty && !guard.advancedDirty
                        ) {
                            if (advanced) pending = PendingSequenceAction.ImportSimple(guard)
                            else actions.setMode("import")
                        }
                    }
                )
            }
            SequenceChromeToggle(compactChrome, onToggleCompactChrome)
        }
    }
    if (interrupted) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    message?.takeIf(String::isNotBlank) ?: stringResource(Res.string.sequence_interrupted),
                    style = MaterialTheme.typography.bodySmall
                )
                if (state.unconfirmedExposure) {
                    Text(
                        stringResource(Res.string.seq_unconfirmed_exposure),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            state.remainingDraft?.takeIf { state.canControl }?.let { remainder ->
                TextButton(onClick = { actions.prepareRemainingDraft() }) {
                    Text(stringResource(Res.string.seq_prepare_remaining, remainder.plannedFrames()))
                }
            }
        }
    } else if (active) {
        val progressText = buildString {
            if (state.statusTitle.isNotBlank()) append(state.statusTitle)
            val total = state.plannedFrames
            if (total != null && total > 0) {
                if (isNotEmpty()) append(" · ")
                append("${state.framesDone}/$total")
            }
            message?.takeIf(String::isNotBlank)?.let {
                if (isNotEmpty()) append(" · ")
                append(it)
            }
        }
        Text(
            progressText.ifBlank { stringResource(Res.string.sequence_running_readonly) },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
        if (state.canControl) {
            notificationOption()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { actions.skip() },
                    enabled = !state.applying
                ) { Text(stringResource(Res.string.sequence_skip)) }
                TextButton(
                    onClick = { actions.skipToEnd() },
                    enabled = !state.applying
                ) { Text(stringResource(Res.string.sequence_skip_to_end)) }
            }
        }
    } else {
        val kind = sequencePhaseKind(state.phase)
        if (kind != SequencePhaseKind.Idle || !state.message.isNullOrBlank()) {
            val phaseText = stringResource(when (kind) {
                SequencePhaseKind.Idle -> Res.string.sequence_idle
                SequencePhaseKind.Running -> Res.string.sequence_running
                SequencePhaseKind.Paused -> Res.string.seq_paused
                SequencePhaseKind.Completed -> Res.string.seq_completed
                SequencePhaseKind.Stopped -> Res.string.seq_stopped
                SequencePhaseKind.Failed -> Res.string.seq_failed
                SequencePhaseKind.Interrupted -> Res.string.sequence_interrupted
            })
            val summary = listOfNotNull(
                phaseText.takeIf { kind != SequencePhaseKind.Idle },
                state.statusTitle.takeIf(String::isNotBlank),
                message?.takeIf(String::isNotBlank)
            ).joinToString(" · ")
            if (summary.isNotBlank()) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (kind == SequencePhaseKind.Failed) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    if (!state.canControl) {
        return@SequenceWorkspaceContent
    }
    state.fileMessage?.takeIf(String::isNotBlank)?.let {
        Text(it, style = MaterialTheme.typography.bodySmall)
    }

        val simpleConflict = state.simpleConflict
        val advancedConflict = state.advancedConflict
        if (simpleConflict || advancedConflict) {
            Text(stringResource(Res.string.sequence_conflict), color = MaterialTheme.colorScheme.error)
            ObservatorySecondaryButton(onClick = {
                if (advancedConflict) actions.reloadAdvanced() else actions.reloadSimple()
            }) {
                Text(stringResource(Res.string.sequence_reload))
            }
            return@SequenceWorkspaceContent
        }

        if (state.showEditTemplates && (!advanced || !state.advancedSupported) &&
            (state.templates.isNotEmpty() || state.setTemplates.isNotEmpty() || state.savedTargets.isNotEmpty())
        ) {
            SequenceDisclosure(stringResource(Res.string.observatory_sequence_templates)) {
                TemplateRow(
                    label = stringResource(Res.string.observatory_sequence_template_sequence),
                    names = state.templates,
                    enabled = canEdit && !state.simpleDirty && state.revision != null,
                    onLoad = {
                        val guard = state.actionGuard()
                        if (guard.editableFor(state) && !guard.simpleDirty && !advanced &&
                            guard.revision != null && !guard.advancedDirty
                        ) pending = PendingSequenceAction.LoadTemplate(guard, it)
                    }
                )
                if (!advanced && (state.setTemplates.isNotEmpty() || state.savedTargets.isNotEmpty())) {
                    Text(stringResource(Res.string.sequence_snippets_host))
                }
            }
        }

        if (advanced) {
            if (!state.advancedSupported) {
                Text(stringResource(Res.string.sequence_advanced_on_host))
                val title = state.planTitle
                if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium)
                val overview = stringResource(Res.string.sequence_overview, state.overviewZh, state.overviewEn)
                if (overview.isNotBlank()) Text(overview)
            } else if (state.advanced != null) {
                if (state.applying) LinearProgressIndicator(Modifier.fillMaxWidth())
                val windowHeight = with(LocalDensity.current) {
                    LocalWindowInfo.current.containerSize.height.toDp()
                }
                val editorModifier = if (bounded) Modifier.weight(1f).fillMaxWidth()
                else Modifier.fillMaxWidth().height((windowHeight * .70f).coerceAtLeast(310.dp))
                SequenceAdvancedEditorHost(
                    ui = state.advanced,
                    actions = actions.advanced,
                    enabled = canEdit,
                    canToggleLock = state.canControl && !state.applying &&
                        sequencePhaseKind(state.phase) !in listOf(
                            SequencePhaseKind.Running,
                            SequencePhaseKind.Paused
                        ),
                    compactChrome = compactChrome,
                    actionGuard = currentGuard,
                    hardware = state.hardware,
                    skyTarget = state.skyTarget,
                    pointingRaHours = state.pointingRaHours,
                    pointingDecDeg = state.pointingDecDeg,
                    chartColor = chartColor,
                    modifier = editorModifier,
                    onRequestLoadTemplate = { name ->
                        val guard = state.actionGuard()
                        if (state.confirmTemplateLoad) {
                            if (guard.editableFor(state) && !guard.simpleDirty && !guard.advancedDirty &&
                                guard.revision != null
                            ) pending = PendingSequenceAction.LoadTemplate(guard, name)
                        } else if (guard.editableFor(state)) {
                            actions.loadTemplate(name)
                        }
                    }
                )
            } else if (state.advancedLoading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                ObservatorySecondaryButton(onClick = actions.requestDocument) {
                    Text(stringResource(Res.string.sequence_tree_retry))
                }
            }
            val dirty = state.advanced?.dirty == true
            if (!dirty && !state.overviewComplete) {
                Text(stringResource(Res.string.sequence_review_host), style = MaterialTheme.typography.bodySmall)
            }
        } else {
            val draft = state.draft
            if (draft != null) {
                val editor: @Composable () -> Unit = {
                    SimpleEditor(
                        draft = draft,
                        enabled = canEdit,
                        rotatorConnected = state.hardware.rotatorConnected,
                        filterWheelConnected = state.hardware.filterWheelConnected,
                        skyTarget = state.skyTarget,
                        filterNames = state.filters
                    ) { actions.onDraftChange(it) }
                }
                if (bounded) {
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) { editor() }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { editor() }
                }
                if (state.simpleDirty) {
                    Text(
                        stringResource(if (state.simpleValid) Res.string.sequence_unsaved else Res.string.sequence_invalid),
                        style = MaterialTheme.typography.bodySmall
                    )
                    ObservatoryPrimaryButton(
                        onClick = { actions.saveSimple() },
                        enabled = canEdit && state.simpleValid && state.simpleSaveEnabled,
                        modifier = Modifier.fillMaxWidth().testTag("sequence-save")
                    ) {
                        Text(stringResource(Res.string.observatory_sequence_save_config))
                    }
                }
            } else {
                Text(stringResource(Res.string.sequence_invalid))
            }
        }

        val dirty = state.simpleDirty || state.advanced?.dirty == true
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (state.checkingRecovery) stringResource(Res.string.seq_check_last_run)
                else state.plannedFrames?.let { stringResource(Res.string.seq_planned_frames, it) }.orEmpty(),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium
            )
            if (active) {
                if (state.isPaused()) {
                    ObservatoryPrimaryButton(
                        onClick = { actions.resume() },
                        enabled = state.canControl && !state.applying && !state.requiresSkip
                    ) { Text(stringResource(Res.string.resume)) }
                } else {
                    ObservatorySecondaryButton(
                        onClick = { actions.pause() },
                        enabled = state.canControl && !state.applying
                    ) { Text(stringResource(Res.string.pause)) }
                }
                ObservatorySecondaryButton(
                    onClick = { actions.stop() },
                    enabled = state.canControl
                ) { Text(stringResource(Res.string.sequence_stop)) }
            } else {
                ObservatoryPrimaryButton(
                    onClick = { handleStart(false) },
                    enabled = state.canStart && !dirty && canEdit,
                    modifier = Modifier.testTag("sequence_start_plan")
                ) {
                    Text(stringResource(Res.string.sequence_start))
                }
            }
        }

    activePending?.let { item ->
        when (item) {
            is PendingSequenceAction.SaveTemplate -> {
                var saveName by rememberSaveable(item.guard, item.initialName) {
                    mutableStateOf(item.initialName.ifBlank { templateQuery })
                }
                AlertDialog(
                    onDismissRequest = { pending = null },
                    title = { Text(stringResource(Res.string.sequence_save_as_template)) },
                    text = {
                        OutlinedTextField(
                            value = saveName,
                            onValueChange = { saveName = it },
                            singleLine = true,
                            label = { Text(stringResource(Res.string.sequence_template)) }
                        )
                    },
                    confirmButton = {
                        TextButton(
                            enabled = saveName.isNotBlank() && item.guard.editableFor(state) &&
                                actions.saveSimpleTemplate != null,
                            onClick = {
                                val guard = item.guard
                                val name = saveName
                                pending = null
                                if (guard.editableFor(state)) {
                                    templateQuery = name
                                    actions.saveSimpleTemplate?.invoke(name)
                                }
                            }
                        ) { Text(stringResource(Res.string.sequence_save)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { pending = null }) {
                            Text(stringResource(Res.string.cancel))
                        }
                    }
                )
            }
            is PendingSequenceAction.LoadTemplate -> {
                val valid = item.guard.editableFor(state) && !item.guard.simpleDirty &&
                    !item.guard.advancedDirty && !item.guard.advancedLocked &&
                    item.guard.revision != null
                AlertDialog(
                    onDismissRequest = { pending = null },
                    title = { Text(stringResource(Res.string.sequence_load_confirm, item.name)) },
                    text = { Text(stringResource(Res.string.sequence_load_hint)) },
                    confirmButton = {
                        ObservatoryPrimaryButton(enabled = valid, onClick = {
                            val guard = item.guard
                            val name = item.name
                            pending = null
                            if (guard.editableFor(state) && !guard.simpleDirty && !guard.advancedDirty &&
                                !guard.advancedLocked && guard.revision != null
                            ) actions.loadTemplate(name)
                        }) { Text(stringResource(Res.string.sequence_load_apply)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { pending = null }) {
                            Text(stringResource(Res.string.cancel))
                        }
                    }
                )
            }
            is PendingSequenceAction.ImportSimple -> {
                val valid = item.guard.editableFor(state) && !item.guard.simpleDirty && !item.guard.advancedDirty
                AlertDialog(
                    onDismissRequest = { pending = null },
                    title = { Text(stringResource(Res.string.sequence_tree_import_confirm)) },
                    confirmButton = {
                        ObservatoryPrimaryButton(enabled = valid, onClick = {
                            val guard = item.guard
                            pending = null
                            if (guard.editableFor(state) && !guard.simpleDirty && !guard.advancedDirty) {
                                actions.setMode("import")
                            }
                        }) { Text(stringResource(Res.string.sequence_tree_import)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { pending = null }) {
                            Text(stringResource(Res.string.cancel))
                        }
                    }
                )
            }
            is PendingSequenceAction.StartReview -> {
                val title = if (advanced) state.planTitle else state.title
                val overview = if (advanced) {
                    stringResource(Res.string.sequence_overview, state.overviewZh, state.overviewEn)
                } else {
                    state.draft?.overviewLines().orEmpty()
                }
                AlertDialog(
                    onDismissRequest = { pending = null },
                    title = { Text(stringResource(Res.string.sequence_start_confirm)) },
                    text = {
                        Column(
                            Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium)
                            state.plannedFrames?.let { Text(stringResource(Res.string.seq_planned_frames, it)) }
                            if (overview.isNotBlank()) Text(overview)
                            if (!advanced || overview.isBlank()) centering.forEach { Text(it) }
                            Text(stringResource(Res.string.sequence_start_hint))
                        }
                    },
                    confirmButton = {
                        ObservatoryPrimaryButton(enabled = item.guard.startableFor(state), onClick = {
                            val guard = item.guard
                            pending = null
                            if (guard.startableFor(state)) handleStart(false, reviewed = true)
                        }) { Text(stringResource(Res.string.sequence_start)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { pending = null }) {
                            Text(stringResource(Res.string.cancel))
                        }
                    }
                )
            }
            is PendingSequenceAction.Restart -> AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text(stringResource(Res.string.seq_restart_title)) },
                text = { Text(stringResource(Res.string.seq_restart_detail)) },
                confirmButton = {
                    TextButton(enabled = item.guard.startableFor(state), onClick = {
                        val guard = item.guard
                        pending = null
                        if (guard.startableFor(state)) handleStart(true)
                    }) { Text(stringResource(Res.string.seq_restart_full)) }
                },
                dismissButton = {
                    TextButton(onClick = { pending = null }) {
                        Text(stringResource(Res.string.cancel))
                    }
                }
            )
            is PendingSequenceAction.ReviewIssues -> {
                val chinese = sequenceUsesChinese()
                val missingFilterWheel = !state.hardware.filterWheelConnected &&
                    item.issues.any { it.className == "SwitchFilter" }
                AlertDialog(
                    onDismissRequest = { pending = null },
                    title = { Text(stringResource(Res.string.sequence_preflight_title)) },
                    text = {
                        Column(
                            Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            item.issues.forEach { issue ->
                                Text(
                                    "${sequenceCommandTitle(issue.className, chinese)} · " +
                                        if (chinese) issue.messageZh else issue.messageEn,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (missingFilterWheel) {
                                Text(
                                    if (chinese) "计划需要切换滤镜，请连接滤镜轮或先移除切换滤镜步骤。"
                                    else "This plan switches filters. Connect the wheel or remove the switch step first.",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = item.guard.startableFor(state) &&
                                !state.checkingRecovery && !missingFilterWheel,
                            onClick = {
                                val guard = item.guard
                                val restart = item.restart
                                pending = null
                                if (guard.startableFor(state) && !state.checkingRecovery) {
                                    actions.start(restart, guard)
                                }
                            }
                        ) { Text(stringResource(Res.string.sequence_preflight_continue)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { pending = null }) {
                            Text(stringResource(Res.string.cancel))
                        }
                    }
                )
            }
        }
    }
    if (showLibrary && libraryAllowed) {
        SequenceLibraryDialog(
            state = state,
            actions = actions,
            onLoad = { name ->
                val guard = state.actionGuard()
                if (state.confirmTemplateLoad) {
                    if (guard.editableFor(state) && !guard.simpleDirty && !guard.advancedDirty &&
                        !guard.advancedLocked && guard.revision != null
                    ) {
                        showLibrary = false
                        pending = PendingSequenceAction.LoadTemplate(guard, name)
                    }
                } else if (guard.editableFor(state) && !guard.advancedLocked) {
                    showLibrary = false
                    actions.loadTemplate(name)
                }
            },
            onDismiss = { showLibrary = false }
        )
    }
}

@Composable
private fun SequenceChromeToggle(compact: Boolean, onToggle: () -> Unit) {
    TextButton(
        onClick = onToggle,
        modifier = Modifier.testTag("sequence_chrome_toggle")
    ) {
        Text(
            stringResource(
                if (compact) Res.string.sequence_show_top_controls
                else Res.string.sequence_hide_top_controls
            )
        )
        Icon(
            if (compact) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
            contentDescription = null
        )
    }
}

@Composable
private fun SequenceModeMenu(
    advanced: Boolean,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    ObservatorySegmentedToggle(
        options = listOf(
            stringResource(Res.string.sequence_simple),
            stringResource(Res.string.sequence_advanced)
        ),
        selectedIndex = if (advanced) 1 else 0,
        onSelect = { index -> onSelect(if (index == 1) "advanced" else "simple") },
        enabled = enabled,
        modifier = Modifier.testTag("sequence_mode")
    )
}

@Composable
private fun SequenceFileMenu(
    state: SequenceWorkspaceUi,
    actions: SequenceWorkspaceActions,
    enabled: Boolean,
    onOpenLibrary: () -> Unit,
    onSaveTemplate: () -> Unit,
    onConvertToAdvanced: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val simple = state.mode.equals("simple", ignoreCase = true)
    val hasLibrary = state.templates.isNotEmpty() ||
        actions.importFile != null ||
        actions.deleteTemplate != null ||
        actions.renameTemplate != null ||
        actions.exportTemplate != null
    val items = buildList {
        if (hasLibrary) {
            add(Res.string.sequence_library to onOpenLibrary)
        }
        if (simple && actions.saveSimpleTemplate != null) {
            add(Res.string.sequence_save_as_template to onSaveTemplate)
        }
        actions.importFile?.let { add(Res.string.sequence_import_file to it) }
        actions.exportFile?.let { add(Res.string.sequence_export_file to it) }
        actions.shareFile?.let { add(Res.string.sequence_share_file to it) }
        if (state.advancedSupported) {
            if (simple) {
                add(Res.string.sequence_convert_advanced to onConvertToAdvanced)
            } else {
                add(Res.string.sequence_tree_import to onConvertToAdvanced)
            }
        }
    }
    Box {
        IconButton(
            onClick = { expanded = true },
            enabled = enabled && items.isNotEmpty()
        ) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = stringResource(Res.string.seq_file)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEach { (label, action) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        expanded = false
                        action()
                    }
                )
            }
        }
    }
}

@Composable
private fun SequenceLibraryDialog(
    state: SequenceWorkspaceUi,
    actions: SequenceWorkspaceActions,
    onLoad: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var renaming by remember { mutableStateOf<String?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val actionBusy = busy || state.applying
    val hasUnsaved = state.simpleDirty || state.advanced?.dirty == true
    val canLoad = if (state.confirmTemplateLoad) {
        !hasUnsaved && !state.locked && state.advanced?.locked != true && state.revision != null
    } else {
        !state.locked && state.advanced?.locked != true
    }
    val canImport = !state.confirmTemplateLoad || !hasUnsaved

    val sourceName = renaming
    val deleteTarget = deleting
    when {
        sourceName != null -> {
            val candidateStem = sequenceFileStem(renameInput)
            val unchanged = candidateStem == sourceName
            val duplicate = !unchanged && candidateStem in state.templates
            val valid = renameInput.isNotBlank() && candidateStem.isNotBlank() && !unchanged && !duplicate
            AlertDialog(
                onDismissRequest = { if (!actionBusy) renaming = null },
                title = { Text(stringResource(Res.string.sequence_library_rename_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = renameInput,
                            onValueChange = { renameInput = it },
                            singleLine = true,
                            label = { Text(stringResource(Res.string.sequence_library_rename_hint)) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (duplicate) {
                            Text(
                                stringResource(Res.string.sequence_library_exists),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                },
                confirmButton = {
                    ObservatoryPrimaryButton(
                        enabled = !actionBusy && valid,
                        onClick = {
                            val renameAction = actions.renameTemplate ?: return@ObservatoryPrimaryButton
                            busy = true
                            renameAction(sourceName, candidateStem) {
                                busy = false
                                renaming = null
                            }
                        }
                    ) { Text(stringResource(Res.string.sequence_library_rename)) }
                },
                dismissButton = {
                    TextButton(onClick = { renaming = null }, enabled = !actionBusy) {
                        Text(stringResource(Res.string.cancel))
                    }
                }
            )
        }
        deleteTarget != null -> {
            AlertDialog(
                onDismissRequest = { if (!actionBusy) deleting = null },
                title = { Text(stringResource(Res.string.sequence_library_delete_title, deleteTarget)) },
                text = { Text(stringResource(Res.string.sequence_library_delete_hint)) },
                confirmButton = {
                    ObservatoryPrimaryButton(
                        enabled = !actionBusy,
                        onClick = {
                            val deleteAction = actions.deleteTemplate ?: return@ObservatoryPrimaryButton
                            busy = true
                            deleteAction(deleteTarget) {
                                busy = false
                                deleting = null
                            }
                        }
                    ) { Text(stringResource(Res.string.sequence_delete)) }
                },
                dismissButton = {
                    TextButton(onClick = { deleting = null }, enabled = !actionBusy) {
                        Text(stringResource(Res.string.cancel))
                    }
                }
            )
        }
        else -> {
            AlertDialog(
                onDismissRequest = { if (!actionBusy) onDismiss() },
                title = { Text(stringResource(Res.string.sequence_library)) },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        actions.importFile?.let { importAction ->
                            OutlinedButton(
                                onClick = importAction,
                                enabled = !actionBusy && canImport,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("sequence_library_import")
                            ) {
                                Text(stringResource(Res.string.sequence_import_file))
                            }
                        }
                        if (state.confirmTemplateLoad && hasUnsaved) {
                            Text(
                                stringResource(Res.string.sequence_library_unsaved_changes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (state.templates.isEmpty()) {
                            Text(
                                stringResource(Res.string.sequence_library_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            state.templates.forEach { name ->
                                Card(Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            name,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            TextButton(
                                                onClick = { onLoad(name) },
                                                enabled = !actionBusy && canLoad
                                            ) {
                                                Text(stringResource(Res.string.sequence_library_load))
                                            }
                                            actions.exportTemplate?.let { exportAction ->
                                                TextButton(
                                                    onClick = { exportAction(name) },
                                                    enabled = !actionBusy
                                                ) {
                                                    Text(stringResource(Res.string.sequence_library_export))
                                                }
                                            }
                                            actions.renameTemplate?.let {
                                                TextButton(
                                                    onClick = {
                                                        renaming = name
                                                        renameInput = name
                                                    },
                                                    enabled = !actionBusy
                                                ) {
                                                    Text(stringResource(Res.string.sequence_library_rename))
                                                }
                                            }
                                            actions.deleteTemplate?.let {
                                                TextButton(
                                                    onClick = { deleting = name },
                                                    enabled = !actionBusy
                                                ) {
                                                    Text(
                                                        stringResource(Res.string.sequence_delete),
                                                        color = MaterialTheme.colorScheme.error
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = onDismiss, enabled = !actionBusy) {
                        Text(stringResource(Res.string.sequence_library_close))
                    }
                }
            )
        }
    }
}

private data class PendingTemplateSave(
    val kind: String,
    val id: String?,
    val name: String,
    val overwrite: Boolean,
    val guard: SequenceActionGuard,
    val baseRevision: Int?,
    val generation: Int
)

@Composable
fun SequenceAdvancedEditorHost(
    ui: SequenceAdvancedUi,
    actions: SequenceAdvancedActions,
    enabled: Boolean,
    canToggleLock: Boolean = enabled,
    compactChrome: Boolean = false,
    actionGuard: SequenceActionGuard,
    hardware: SequenceHardwareSnapshot,
    skyTarget: SequenceSkyTarget?,
    pointingRaHours: Double?,
    pointingDecDeg: Double?,
    chartColor: Color,
    modifier: Modifier = Modifier,
    onRequestLoadTemplate: ((String) -> Unit)? = null
) {
    val root = ui.root
    val editable = enabled && !ui.locked
    val tooLarge = remember(root, ui.generation) { root.editorJson().length > SEQUENCE_WIRE_CHAR_LIMIT }
    var pendingSave by remember(root, ui.generation, ui.baseRevision, actionGuard) {
        mutableStateOf<PendingTemplateSave?>(null)
    }
    var failed by remember(root, ui.generation, ui.baseRevision, actionGuard) { mutableStateOf(false) }
    var saved by remember(root, ui.generation, ui.baseRevision, actionGuard) { mutableStateOf(false) }

    fun performSave(kind: String, id: String?, name: String) {
        val done: (Boolean) -> Unit = { ok ->
            saved = ok
            failed = !ok
        }
        when (kind) {
            "sequence" -> actions.saveSequence(name, done)
            "set" -> if (id != null) actions.saveSet(id, name, done) else done(false)
            "target" -> if (id != null) actions.saveTarget(id, name, done) else done(false)
            else -> done(false)
        }
    }
    fun offerSave(kind: String, id: String?, name: String) {
        if (!editable || tooLarge) return
        val existing = when (kind) {
            "sequence" -> ui.templateNames
            "set" -> ui.setTemplateNames
            "target" -> ui.savedTargetNames
            else -> emptyList()
        }
        val stem = sequenceFileStem(name)
        val willOverwrite = stem in existing
        if (kind == "set" || kind == "target" || (ui.confirmOverwrite && willOverwrite)) {
            pendingSave = PendingTemplateSave(kind, id, stem, willOverwrite, actionGuard, ui.baseRevision, ui.generation)
        } else {
            performSave(kind, id, stem)
        }
    }
    fun saveNode(kind: String, id: String) {
        val node = findSequenceNode(root, id) ?: return
        val fallback = if (kind == "target") dsoTargetName(node) else null
        val name = fallback ?: node.textField("Name") ?: node.className
        offerSave(kind, id, name)
    }

    val activeSave = pendingSave?.takeIf {
        editable && !tooLarge && it.guard == actionGuard &&
            it.baseRevision == ui.baseRevision && it.generation == ui.generation
    }
    LaunchedEffect(actionGuard) {
        if (pendingSave != null && pendingSave?.guard != actionGuard) pendingSave = null
    }
    activeSave?.let { pending ->
        val dialogTitle = when (pending.kind) {
            "set" -> stringResource(Res.string.sequence_save_as_template)
            "target" -> stringResource(Res.string.sequence_save_as_target)
            else -> stringResource(Res.string.sequence_tree_overwrite, pending.name)
        }
        val dialogBody = when (pending.kind) {
            "set" -> buildString {
                append(stringResource(Res.string.sequence_save_set_desc, pending.name))
                if (pending.overwrite) {
                    append("\n\n")
                    append(stringResource(Res.string.sequence_save_overwrite_note))
                }
            }
            "target" -> buildString {
                append(stringResource(Res.string.sequence_save_target_desc, pending.name))
                if (pending.overwrite) {
                    append("\n\n")
                    append(stringResource(Res.string.sequence_save_overwrite_note))
                }
            }
            else -> null
        }
        AlertDialog(
            onDismissRequest = { pendingSave = null },
            title = { Text(dialogTitle) },
            text = dialogBody?.let { body -> { Text(body) } },
            confirmButton = {
                ObservatoryPrimaryButton(enabled = editable && !tooLarge, onClick = {
                    val current = pendingSave?.takeIf {
                        it == pending && it.guard == actionGuard &&
                            it.baseRevision == ui.baseRevision && it.generation == ui.generation
                    }
                    pendingSave = null
                    if (current != null) performSave(current.kind, current.id, current.name)
                }) { Text(stringResource(Res.string.sequence_save)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingSave = null }) { Text(stringResource(Res.string.cancel)) }
            }
        )
    }

    val chinese = sequenceUsesChinese()
    BoxWithConstraints(modifier) {
        val landscape = maxWidth > maxHeight
        SharedSequenceAdvancedEditor(
            runtime = AdvancedEditorActions(
                onEdit = if (editable) actions.edit else { _ -> },
                undoEdit = actions.undo,
                redoEdit = actions.redo,
                setLocked = actions.setLocked,
                load = { name -> onRequestLoadTemplate?.invoke(name) ?: actions.load(name) },
                save = { name ->
                    val nodeName = root.textField("Name")?.takeIf(String::isNotBlank) ?: name.ifBlank { "sequence" }
                    offerSave("sequence", null, nodeName)
                },
                saveSetTemplate = { id -> saveNode("set", id) },
                saveTargetSnippet = { id -> saveNode("target", id) },
                insertSetTemplate = { parent, name ->
                    actions.insertSnippet("set", parent, name) { ok ->
                        if (!ok) failed = true
                    }
                },
                insertSavedTarget = { parent, name ->
                    actions.insertSnippet("target", parent, name) { ok ->
                        if (!ok) failed = true
                    }
                },
                renameSnippet = actions.renameSnippet,
                deleteSnippet = actions.deleteSnippet,
                addTarget = actions.addTarget
            ),
            root = root,
            generation = ui.generation,
            chinese = chinese,
            landscape = landscape,
            canUndo = ui.canUndo,
            canRedo = ui.canRedo,
            locked = ui.locked,
            templateNames = ui.templateNames,
            setTemplateNames = ui.setTemplateNames,
            savedTargetNames = ui.savedTargetNames,
            runNodeId = ui.runNodeId,
            nodeStatus = ui.nodeStatus,
            enabled = enabled,
            canToggleLock = canToggleLock,
            showEditorBar = !compactChrome,
            hardware = hardware,
            altitudeCurve = actions.altitudeCurve,
            horizonCurve = actions.horizonCurve,
            readAltitude = actions.readAltitude,
            readPointing = actions.readPointing,
            chartColor = chartColor,
            skyTarget = skyTarget,
            pointingRaHours = pointingRaHours,
            pointingDecDeg = pointingDecDeg,
            templateAction = stringResource(
                if (ui.templateActionLabel == "saveAs") Res.string.sequence_tree_save_as
                else Res.string.sequence_save
            )
        )
    }
    if (tooLarge) Text(stringResource(Res.string.sequence_tree_large), color = MaterialTheme.colorScheme.error)
    if (failed) Text(stringResource(Res.string.sequence_tree_failed), color = MaterialTheme.colorScheme.error)
    if (saved) Text(stringResource(Res.string.sequence_tree_saved))
    if (ui.dirty) {
        Text(stringResource(Res.string.sequence_unsaved))
        ObservatoryPrimaryButton(
            enabled = editable && !tooLarge && !ui.applying,
            modifier = Modifier.fillMaxWidth().testTag("sequence_tree_apply"),
            onClick = { actions.apply() }
        ) { Text(stringResource(Res.string.sequence_tree_apply)) }
        TextButton(onClick = { actions.discard() }, enabled = editable) {
            Text(stringResource(Res.string.sequence_reload))
        }
    }
}

@Composable
fun SequencePageTabs(page: String, edit: String, status: String, select: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(
            selected = page == "edit",
            onClick = { select("edit") },
            label = { Text(edit) },
            modifier = Modifier.height(48.dp),
            shape = MaterialTheme.shapes.small
        )
        FilterChip(
            selected = page == "status",
            onClick = { select("status") },
            label = { Text(status) },
            modifier = Modifier.height(48.dp),
            shape = MaterialTheme.shapes.small
        )
    }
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
            ObservatoryActionButton(text = name, onClick = { onLoad(name) }, enabled = enabled)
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

@Composable
fun SequenceFrameHistory(frames: List<SessionFrame>, chartColor: Color) {
    val latest = frames.lastOrNull() ?: return
    SequenceDisclosure(stringResource(Res.string.sequence_history), latest.name) {
        val pageSize = 12
        var endAt by rememberSaveable { mutableStateOf<Int?>(null) }
        val end = endAt?.coerceIn(1, frames.size) ?: frames.size
        val start = (end - pageSize).coerceAtLeast(0)
        val pageFrames = frames.subList(start, end)
        if (frames.size > pageSize) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { endAt = start }, enabled = start > 0) {
                    Text(stringResource(Res.string.seq_earlier))
                }
                Text(stringResource(Res.string.seq_frame_range, start + 1, end, frames.size))
                TextButton(onClick = { endAt = (end + pageSize).takeIf { it < frames.size } }, enabled = end < frames.size) {
                    Text(stringResource(Res.string.seq_newer))
                }
            }
        }
        pageFrames.asReversed().forEach { frame ->
            Text("${frame.name}  ${frame.filter.orEmpty()}  ${simpleNumber(frame.exposureSeconds)} s  HFR ${frame.hfr ?: "–"}")
            frame.starCount?.let { Text(stringResource(Res.string.seq_stars, it), style = MaterialTheme.typography.bodySmall) }
        }
        val hfr = remember(frames) { sessionHfrPoints(frames) }
        if (hfr.isNotEmpty()) {
            Text(stringResource(Res.string.seq_session_hfr), style = MaterialTheme.typography.labelMedium)
            SequenceMetricChart(hfr, frames.size, chartColor, Modifier.fillMaxWidth().height(100.dp))
        }
    }
}

internal fun sessionHfrPoints(frames: List<SessionFrame>): List<Pair<Int, Double>> = buildList {
    if (frames.isEmpty()) return@buildList
    frames.first().hfr?.takeIf { it.isFinite() }?.let { add(0 to it) }
    val stride = 1 + (frames.size - 1) / 96
    for (start in 1 until frames.lastIndex step stride) {
        val end = start + minOf(stride, frames.lastIndex - start)
        var low = Double.POSITIVE_INFINITY
        var high = Double.NEGATIVE_INFINITY
        var lowIndex = -1
        var highIndex = -1
        for (index in start until end) {
            val value = frames[index].hfr ?: continue
            if (!value.isFinite()) continue
            if (value < low) { low = value; lowIndex = index }
            if (value >= high) { high = value; highIndex = index }
        }
        if (lowIndex < 0) continue
        if (highIndex < lowIndex) add(highIndex to high)
        add(lowIndex to low)
        if (highIndex > lowIndex) add(highIndex to high)
    }
    if (frames.size > 1) frames.last().hfr?.takeIf { it.isFinite() }?.let { add(frames.lastIndex to it) }
}

private fun autofocusProgressLine(progress: ObservatoryAutofocusProgressUi): String {
    val parts = mutableListOf(progress.phase)
    if (progress.plannedPositions > 0) {
        parts += "${progress.sampledPositions.coerceAtLeast(0)}/${progress.plannedPositions}"
    } else if (progress.sampledPositions > 0) {
        parts += progress.sampledPositions.toString()
    }
    val hfr = progress.validation?.hfr ?: progress.samples.lastOrNull()?.hfr
    if (hfr != null && hfr.isFinite()) parts += "HFR ${formatDecimal(hfr, 2)}"
    progress.issue?.takeIf(String::isNotBlank)?.let { parts += it }
    progress.detail?.takeIf(String::isNotBlank)?.let { parts += it.take(120) }
    return parts.joinToString(" · ")
}

@Composable
private fun SequenceMetricChart(
    values: List<Double?>,
    color: Color,
    modifier: Modifier,
    horizonValues: List<Double?> = emptyList()
) {
    val points = values.mapIndexedNotNull { index, value -> value?.let { index to it } }
    val horizonPoints = if (horizonValues.size == values.size) {
        horizonValues.mapIndexedNotNull { index, value -> value?.let { index to it } }
    } else {
        emptyList()
    }
    SequenceMetricChart(points, values.size, color, modifier, horizonPoints)
}

@Composable
private fun SequenceMetricChart(
    points: List<Pair<Int, Double>>,
    sampleCount: Int,
    color: Color,
    modifier: Modifier,
    horizonPoints: List<Pair<Int, Double>> = emptyList()
) {
    val redNight = com.indigo.mobileobservatory.ui.theme.ObservatoryTheme.redNight
    val horizonFillColor = if (redNight) {
        com.indigo.mobileobservatory.ui.theme.ObservatoryTheme.colors.status.active.copy(alpha = 0.28f)
    } else {
        Color(0x55E65100)
    }
    val horizonRidgeColor = if (redNight) {
        com.indigo.mobileobservatory.ui.theme.ObservatoryTheme.colors.status.ready.copy(alpha = 0.85f)
    } else {
        Color(0xCCFF9800)
    }
    Canvas(modifier) {
        if (points.size < 2) return@Canvas
        val allValues = points.map { it.second } + horizonPoints.map { it.second }
        val min = allValues.min()
        val max = allValues.max()
        val span = (max - min).takeIf { it > 1e-6 } ?: 1.0
        if (horizonPoints.size >= 2) {
            val fillPath = Path()
            val ridgePath = Path()
            var firstX = 0f
            var lastX = 0f
            horizonPoints.forEachIndexed { drawn, (index, value) ->
                val x = size.width * index / (sampleCount - 1).coerceAtLeast(1)
                val y = size.height - ((value - min) / span).toFloat() * size.height
                if (drawn == 0) {
                    firstX = x
                    fillPath.moveTo(x, size.height)
                    fillPath.lineTo(x, y)
                    ridgePath.moveTo(x, y)
                } else {
                    fillPath.lineTo(x, y)
                    ridgePath.lineTo(x, y)
                }
                lastX = x
            }
            fillPath.lineTo(lastX, size.height)
            fillPath.lineTo(firstX, size.height)
            fillPath.close()
            drawPath(fillPath, horizonFillColor)
            drawPath(ridgePath, horizonRidgeColor, style = Stroke(width = 2f))
        }
        val path = Path()
        points.forEachIndexed { drawn, (index, value) ->
            val x = size.width * index / (sampleCount - 1).coerceAtLeast(1)
            val y = size.height - ((value - min) / span).toFloat() * size.height
            if (drawn == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 3f))
        points.forEach { (index, value) ->
            val x = size.width * index / (sampleCount - 1).coerceAtLeast(1)
            val y = size.height - ((value - min) / span).toFloat() * size.height
            drawCircle(color, radius = 4f, center = Offset(x, y))
        }
    }
}

@Composable
private fun sequenceFrameProgressText(done: Int, planned: Int?): String =
    if (planned == null) stringResource(Res.string.sequence_frames_saved, done)
    else stringResource(Res.string.sequence_progress, done, planned)

private fun sequenceCommandTitle(className: String, chinese: Boolean): String {
    val spec = SequenceCatalog.specByClass(className) ?: return className
    return if (chinese) spec.titleZh else spec.titleEn
}
