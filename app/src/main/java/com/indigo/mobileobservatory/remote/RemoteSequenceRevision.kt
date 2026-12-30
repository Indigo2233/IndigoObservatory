package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.sequence.NinaNode
import com.indigo.mobileobservatory.sequence.triggerRunnerNodes
import com.indigo.mobileobservatory.sequence.invalidCenterPolicyNode
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.sequence.SequenceCenterPolicy
import com.indigo.mobileobservatory.sequence.centerPolicy
import com.indigo.mobileobservatory.sequence.usesCenterPolicy
import com.indigo.mobileobservatory.sequence.parseNinaSequence
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.SequenceTemplateKind
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.collectionNodes
import com.indigo.mobileobservatory.sequence.sequenceNodeDisabled
import com.indigo.mobileobservatory.sequence.sequenceStructural
import com.indigo.mobileobservatory.sequence.textField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The native editor generation covers tree mutations, but not simple edits or mode switches. */
internal class RemoteSequenceRevision {
    data class Plan(
        val revision: Int,
        val title: String,
        val zh: String = "",
        val en: String = "",
        val complete: Boolean = false,
        val requiresCenterReview: Boolean = false
    )

    private var previous: SimpleSequenceDraft? = null
    private var mode: SequenceEditorMode? = null
    private var generation = -1
    private var plan = Plan(0, "")

    fun current(runtime: SequenceRuntime) = current(
        runtime.draft.value, runtime.mode.value, runtime.generation.value, runtime.document.value
    )

    @Synchronized
    fun current(draft: SimpleSequenceDraft, editor: SequenceEditorMode, version: Int, root: NinaNode?): Plan {
        if (mode == editor && version == generation && previous == draft) return plan
        val next = plan.revision + 1
        plan = if (editor == SequenceEditorMode.Simple) Plan(
            next, draft.title, complete = true,
            requiresCenterReview = draft.centerPolicy != SequenceCenterPolicy.LEGACY
        ) else describe(next, root)
        previous = draft
        mode = editor
        generation = version
        return plan
    }

    private fun describe(revision: Int, root: NinaNode?): Plan {
        if (root == null) return Plan(revision, "")
        val zh = mutableListOf<String>()
        val en = mutableListOf<String>()
        var complete = root.invalidCenterPolicyNode() == null
        var overviewChars = 0
        fun visit(node: NinaNode) {
            if (!complete || sequenceNodeDisabled(node)) return
            // Bound telemetry by serialized size, not the number of short
            // steps. A normal mosaic exceeds forty rows in just a few panels.
            if (overviewChars >= 64_000) {
                complete = false
                return
            }
            val spec = SequenceCatalog.specByClass(node.className)
            val label = node.textField("Name")?.take(80)?.takeIf(String::isNotBlank)
            if (!sequenceStructural(node) || label != null) {
                val policy = if (SequenceCenterPolicy.FIELD in node.fields) node.centerPolicy() else null
                if (SequenceCenterPolicy.FIELD in node.fields && policy == null) complete = false
                zh += listOfNotNull(spec?.titleZh ?: node.className, label, policy?.summary(true)).distinct().joinToString(" · ")
                en += listOfNotNull(spec?.titleEn ?: node.className, label, policy?.summary(false)).distinct().joinToString(" · ")
                overviewChars += zh.last().length + en.last().length + 2
            }
            listOf("Items", "Conditions", "Triggers").forEach { field ->
                node.collectionNodes(field).forEach(::visit)
            }
            node.triggerRunnerNodes().forEach(::visit)
        }
        visit(root)
        return Plan(revision, root.textField("Name").orEmpty().take(80),
            zh.joinToString("\n"), en.joinToString("\n"), complete && zh.isNotEmpty(), root.usesCenterPolicy())
    }
}

internal fun RemoteCommand.requireSequenceSupport(capabilities: Set<String>, knownPolicy: Boolean = true) {
    if (!knownPolicy && (this is RemoteCommand.ConfigureSequence || this is RemoteCommand.SetSequenceDocument ||
            this is RemoteCommand.SetSequenceMode || this is RemoteCommand.StartSequence ||
            this is RemoteCommand.SaveSequenceTemplate && apply ||
            this is RemoteCommand.LoadSequenceTemplate && applyRevision != null)
    ) error("无法识别主机居中方式，请更新客户端")
    if (SequenceCenterPolicy.CAPABILITY in capabilities) return
    val needsSupport = when (this) {
        is RemoteCommand.ConfigureSequence -> centerPolicy != null && centerPolicy != SequenceCenterPolicy.LEGACY
        is RemoteCommand.SetSequenceDocument -> parseNinaSequence(json).usesCenterPolicy()
        is RemoteCommand.SaveSequenceTemplate -> parseNinaSequence(json).usesCenterPolicy()
        else -> false
    }
    check(!needsSupport) { "主机版本过旧，无法使用指定居中方式" }
}

internal fun validateRemoteSequenceCommand(
    command: RemoteCommand,
    review: RemoteSequenceRevision.Plan,
    mode: SequenceEditorMode,
    running: Boolean,
    locked: Boolean,
    interrupted: Boolean,
    autofocusBusy: Boolean
) {
    val expectedRevision: Int?
    val requiresRevision: Boolean
    when (command) {
        is RemoteCommand.StartSequence -> {
            expectedRevision = command.expectedRevision
            requiresRevision = true
        }
        is RemoteCommand.ConfigureSequence -> {
            expectedRevision = command.expectedRevision
            requiresRevision = true
        }
        is RemoteCommand.SetSequenceMode -> {
            expectedRevision = command.expectedRevision
            requiresRevision = true
        }
        is RemoteCommand.SetSequenceDocument -> {
            expectedRevision = command.expectedRevision
            requiresRevision = true
        }
        is RemoteCommand.SaveSequenceTemplate -> {
            expectedRevision = command.expectedRevision
            requiresRevision = true
        }
        is RemoteCommand.LoadSequenceTemplate -> {
            expectedRevision = command.applyRevision
            requiresRevision = command.applyRevision != null
        }
        is RemoteCommand.DeleteSequenceTemplate -> {
            expectedRevision = command.expectedRevision
            requiresRevision = true
        }
        is RemoteCommand.RenameSequenceTemplate -> {
            expectedRevision = command.expectedRevision
            requiresRevision = true
        }
        else -> return
    }
    if (!requiresRevision) return
    val expected = requireNotNull(expectedRevision) { "sequence_revision_required" }
    require(!interrupted) { "sequence_interrupted" }
    require(review.revision == expected) { "sequence_changed" }
    require(!running && !locked) { "sequence is running or locked" }
    if (review.requiresCenterReview) {
        val reviewed = when (command) {
            is RemoteCommand.SetSequenceDocument -> command.centerPolicyReviewed
            is RemoteCommand.SaveSequenceTemplate -> !command.apply || command.centerPolicyReviewed
            else -> true
        }
        require(reviewed) { "sequence_review_required" }
    }
    if (command is RemoteCommand.ConfigureSequence) {
        require(mode == SequenceEditorMode.Simple) { "not a simple sequence" }
        require(!command.fullDraft || command.rows.isNotEmpty() || command.centerBefore) { "sequence_rows_required" }
        require(!review.requiresCenterReview || command.centerPolicy != null) { "sequence_review_required" }
        if (command.centerPolicy != null && command.centerPolicy != SequenceCenterPolicy.LEGACY) {
            require(command.fullDraft && (command.rows.isNotEmpty() || command.centerBefore)) { "sequence_review_required" }
            require(!command.centerBefore || !command.rotateBefore || !command.centerPolicy.auxiliary) {
                "sequence_center_invalid"
            }
        }
    }
    if (command is RemoteCommand.StartSequence) {
        require(review.complete && (!review.requiresCenterReview || command.centerPolicyReviewed)) {
            "sequence_review_required"
        }
        require(!autofocusBusy) { "autofocus_busy" }
    }
}

internal suspend fun validateRemoteSequenceRuntimeCommand(
    command: RemoteCommand,
    runtime: SequenceRuntime,
    revisions: RemoteSequenceRevision,
    checkControl: () -> Boolean,
    autofocusBusy: () -> Boolean
) {
    check(checkControl()) { "control authority changed" }
    var recoveryFailed = false
    try {
        runtime.restoreInterruptedSession()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        recoveryFailed = true
    }
    val hasUnrestoredInterruptedSession = runtime.state.value.phase == SequencePhase.Idle &&
        withContext(Dispatchers.IO) { runtime.activeSessionDirectory() != null }
    validateRemoteSequenceCommand(
        command = command,
        review = revisions.current(runtime),
        mode = runtime.mode.value,
        running = runtime.running(),
        locked = runtime.locked.value,
        interrupted = recoveryFailed ||
            runtime.state.value.phase == SequencePhase.Interrupted ||
            hasUnrestoredInterruptedSession,
        autofocusBusy = command is RemoteCommand.StartSequence && autofocusBusy()
    )
    // Restoring an interrupted run and scanning its directory can suspend. A
    // takeover during either operation must also block resume, skip and start.
    check(checkControl()) { "control authority changed" }
}

internal fun SequenceRuntime.saveRemoteTemplate(
    command: RemoteCommand.SaveSequenceTemplate,
    checkControl: () -> Boolean
): String {
    val kind = SequenceTemplateKind.fromWire(command.kind) ?: error("unsupported sequence template kind")
    if (command.apply) require(kind == SequenceTemplateKind.SEQUENCE) { "not a complete sequence" }
    check(checkControl()) { "control authority changed" }
    val saved = saveTemplateLibraryEntry(kind, command.name, command.json)
    // Saving to disk and replacing the active editor are separate operations.
    check(checkControl()) { "control authority changed" }
    if (command.apply) importUnsavedDocument(command.json)
    return saved
}
