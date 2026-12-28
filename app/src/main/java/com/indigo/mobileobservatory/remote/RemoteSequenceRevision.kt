package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.sequence.NinaNode
import com.indigo.mobileobservatory.sequence.NinaValue
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.sequence.SequenceRuntime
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
        val complete: Boolean = false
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
        plan = if (editor == SequenceEditorMode.Simple) Plan(next, draft.title, complete = true)
            else describe(next, root)
        previous = draft
        mode = editor
        generation = version
        return plan
    }

    private fun describe(revision: Int, root: NinaNode?): Plan {
        if (root == null) return Plan(revision, "")
        val zh = mutableListOf<String>()
        val en = mutableListOf<String>()
        var complete = true
        fun visit(node: NinaNode) {
            if (!complete || sequenceNodeDisabled(node)) return
            if (zh.size >= 40) {
                complete = false
                return
            }
            val spec = SequenceCatalog.specByClass(node.className)
            val label = node.textField("Name")?.take(80)?.takeIf(String::isNotBlank)
            if (!sequenceStructural(node) || label != null) {
                zh += listOfNotNull(spec?.titleZh ?: node.className, label).distinct().joinToString(" · ")
                en += listOfNotNull(spec?.titleEn ?: node.className, label).distinct().joinToString(" · ")
            }
            listOf("Items", "Conditions", "Triggers").forEach { field ->
                node.collectionNodes(field).forEach(::visit)
            }
            (node.fields["TriggerRunner"] as? NinaValue.Obj)?.node?.let(::visit)
        }
        visit(root)
        return Plan(revision, root.textField("Name").orEmpty().take(80),
            zh.joinToString("\n"), en.joinToString("\n"), complete && zh.isNotEmpty())
    }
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
    if (command is RemoteCommand.ConfigureSequence) {
        require(mode == SequenceEditorMode.Simple) { "not a simple sequence" }
    }
    if (command is RemoteCommand.StartSequence) {
        require(review.complete) { "sequence_review_required" }
        require(!autofocusBusy) { "autofocus_busy" }
    }
}

internal suspend fun validateRemoteSequenceRuntimeCommand(
    command: RemoteCommand,
    runtime: SequenceRuntime,
    revisions: RemoteSequenceRevision,
    autofocusBusy: Boolean
) {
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
        autofocusBusy = autofocusBusy
    )
}
