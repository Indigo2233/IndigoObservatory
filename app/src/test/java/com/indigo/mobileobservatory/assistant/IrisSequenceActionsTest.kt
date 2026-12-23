package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.catalog.DemoCatalog
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityErrorCode
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryActionIds
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IrisSequenceActionsTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-23T06:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val store = object : IrisDraftStore {
        override fun migrateLegacyDraft() = Unit
        override fun save(topicId: String, draft: IrisDraft) = Unit
    }
    private val target = checkNotNull(DemoCatalog.findById("M31"))
    private val draft = IrisDraft(
        targetId = target.id,
        count = 20,
        exposureSeconds = 30.0,
        raHours = target.raHours,
        decDeg = target.decDeg,
        respectSiteHorizon = true,
    )

    private fun initialState(phase: SequencePhase = SequencePhase.Idle, revision: Long = 10L) =
        IrisSequenceActionState(
            enabled = true,
            remoteActive = false,
            phase = phase,
            framesDone = 0,
            plannedFrames = 20,
            locked = phase == SequencePhase.Running,
            unconfirmedExposure = false,
            draft = draft.simpleDraft(),
            draftIssues = 0,
            revision = revision,
        )

    private class FakeController(initial: IrisSequenceActionState) : IrisSequenceActionController {
        var current = initial
        var draftValid = true
        var currentValid = true
        var autofocusBusy = false
        val applied = mutableListOf<IrisDraft>()
        val calls = mutableListOf<String>()

        override fun state(): IrisSequenceActionState = current

        override suspend fun validateDraft(draft: SimpleSequenceDraft): Boolean = draftValid

        override suspend fun validateCurrent(): Boolean = currentValid

        override fun startBlockedByAutofocus(): Boolean = autofocusBusy

        override suspend fun applyDraft(draft: IrisDraft): IrisSequenceOperationOutcome {
            applied += draft
            calls += "apply"
            current = current.copy(
                draft = draft.simpleDraft(),
                revision = current.revision + 1,
            )
            return IrisSequenceOperationOutcome.Success
        }

        override suspend fun start(confirmRestart: Boolean): IrisSequenceOperationOutcome {
            calls += "start:$confirmRestart"
            current = current.copy(
                phase = SequencePhase.Running,
                locked = true,
                revision = current.revision + 1,
            )
            return IrisSequenceOperationOutcome.Success
        }

        override suspend fun pause(): IrisSequenceOperationOutcome {
            calls += "pause"
            current = current.copy(phase = SequencePhase.Paused, revision = current.revision + 1)
            return IrisSequenceOperationOutcome.Success
        }

        override suspend fun resume(): IrisSequenceOperationOutcome {
            calls += "resume"
            current = current.copy(phase = SequencePhase.Running, revision = current.revision + 1)
            return IrisSequenceOperationOutcome.Success
        }

        override suspend fun stop(): IrisSequenceOperationOutcome {
            calls += "stop"
            current = current.copy(
                phase = SequencePhase.Stopped,
                locked = false,
                revision = current.revision + 1,
            )
            return IrisSequenceOperationOutcome.Success
        }
    }

    private fun tools(controller: IrisSequenceActionController) = IrisTools(
        catalog = DemoCatalog,
        store = store,
        site = { null },
        string = { "label-$it" },
        clock = clock,
        sequencerEnabled = true,
        sequenceActions = controller,
    )

    @Test
    fun applyDraftRequiresConfirmationAndReturnsTypedEvidence() = runBlocking {
        val controller = FakeController(initialState())
        val tools = tools(controller)
        val names = tools.definitions().map { it.name }
        assertTrue("sequence_apply_draft" in names)
        assertTrue("sequence_start" in names)
        assertTrue("sequence_observe" in names)
        assertTrue("sequence_cancel" in names)

        var prompts = 0
        val result = tools.call(
            "sequence_apply_draft",
            JSONObject(),
            "topic",
            previousDraft = draft,
            confirmCaptureAction = { preview ->
                prompts += 1
                assertEquals(IrisObservatoryActionIds.SEQUENCE_APPLY_DRAFT, preview.actionId)
                assertEquals(target.id, preview.sequenceTarget)
                assertEquals(20, preview.sequenceCount)
                assertEquals(30.0, preview.sequenceExposureSeconds!!, 1e-9)
                true
            },
        )
        assertFalse(result.output.toString(), result.output.has("error"))
        assertEquals(1, prompts)
        assertEquals("completed", result.output.getString("status"))
        assertTrue(result.output.getBoolean("applied"))
        assertEquals(listOf(draft), controller.applied)
        assertEquals(listOf("apply"), controller.calls)
        val fields = result.output.getJSONObject("value").getJSONObject("fields")
        assertEquals(target.id, fields.getJSONObject("target").getString("value"))
        assertEquals(20.0, fields.getJSONObject("count").getDouble("value"), 1e-9)
        assertEquals(600.0, fields.getJSONObject("total_seconds").getDouble("value"), 1e-9)
        assertEquals("iris.sequence.apply_draft", result.output.getString("source"))
        assertEquals(11L, result.output.getJSONObject("input_revisions").getLong("iris.sequence.runtime"))
    }

    @Test
    fun startReturnsJobAndObserveTracksRunningAndCompletedState() = runBlocking {
        val controller = FakeController(initialState())
        val tools = tools(controller)
        val accepted = tools.call(
            "sequence_start",
            JSONObject(),
            "topic",
            previousDraft = draft,
            confirmCaptureAction = { preview ->
                assertEquals(IrisObservatoryActionIds.SEQUENCE_START, preview.actionId)
                assertEquals("Idle", preview.sequencePhase)
                assertEquals(20, preview.sequenceCount)
                true
            },
        )
        assertFalse(accepted.output.toString(), accepted.output.has("error"))
        assertEquals("accepted", accepted.output.getString("status"))
        val jobId = accepted.output.getString("job_id")
        assertTrue(jobId.startsWith("iris-sequence-start-"))
        assertEquals(listOf("start:false"), controller.calls)

        controller.current = controller.current.copy(framesDone = 5, revision = controller.current.revision + 1)
        val running = tools.call(
            "sequence_observe",
            JSONObject().put("job_id", jobId),
            "topic",
        )
        assertEquals("running", running.output.getString("status"))
        assertEquals(0.25, running.output.getDouble("progress"), 1e-9)

        controller.current = controller.current.copy(
            phase = SequencePhase.Completed,
            framesDone = 20,
            locked = false,
            revision = controller.current.revision + 1,
        )
        val completed = tools.call(
            "sequence_observe",
            JSONObject().put("job_id", jobId).put("after_sequence", running.output.getLong("sequence")),
            "topic",
        )
        assertEquals("completed", completed.output.getString("status"))
        val fields = completed.output.getJSONObject("value").getJSONObject("fields")
        assertEquals("Completed", fields.getJSONObject("phase").getString("value"))
        assertEquals(20.0, fields.getJSONObject("framesDone").getDouble("value"), 1e-9)
    }

    @Test
    fun staleConfirmationAndDeclineNeverStartOrPauseSequence() = runBlocking {
        val declined = FakeController(initialState())
        val declinedTools = tools(declined)
        val cancelled = declinedTools.call(
            "sequence_start",
            JSONObject(),
            "topic",
            confirmCaptureAction = { false },
        )
        assertEquals("cancelled", cancelled.output.getString("status"))
        assertTrue(declined.calls.isEmpty())

        val conflicted = FakeController(initialState())
        val conflictedTools = tools(conflicted)
        val conflict = conflictedTools.call(
            "sequence_start",
            JSONObject(),
            "topic",
            confirmCaptureAction = {
                conflicted.current = conflicted.current.copy(
                    phase = SequencePhase.Running,
                    locked = true,
                )
                true
            },
        )
        assertEquals("CONFLICT", conflict.output.getString("error_code"))
        assertEquals("iris.action.state_changed", conflict.output.getString("error"))
        assertTrue(conflicted.calls.isEmpty())

        val interrupted = FakeController(initialState(SequencePhase.Interrupted))
        val interruptedTools = tools(interrupted)
        var prompts = 0
        val needsInput = interruptedTools.call(
            "sequence_start",
            JSONObject(),
            "topic",
            previousDraft = draft,
            confirmCaptureAction = { prompts += 1; true },
        )
        assertEquals("INVALID_INPUT", needsInput.output.getString("error_code"))
        assertEquals("iris.sequence.restart_confirmation_required", needsInput.output.getString("error"))
        assertEquals(0, prompts)
        assertTrue(interrupted.calls.isEmpty())

        val restarted = interruptedTools.call(
            "sequence_start",
            JSONObject().put("confirm_restart", true),
            "topic",
            previousDraft = draft,
            confirmCaptureAction = { prompts += 1; true },
        )
        assertEquals("accepted", restarted.output.getString("status"))
        assertEquals(1, prompts)
        assertEquals(listOf("start:true"), interrupted.calls)
    }

    @Test
    fun runningFrameProgressDoesNotInvalidatePauseConfirmation() = runBlocking {
        val controller = FakeController(initialState(phase = SequencePhase.Running))
        val tools = tools(controller)
        val paused = tools.call(
            "sequence_pause",
            JSONObject(),
            "topic",
            confirmCaptureAction = {
                controller.current = controller.current.copy(framesDone = 7)
                true
            },
        )
        assertFalse(paused.output.toString(), paused.output.has("error"))
        assertEquals(
            "Paused",
            paused.output.getJSONObject("value")
                .getJSONObject("fields").getJSONObject("phase").getString("value"),
        )
        assertEquals(listOf("pause"), controller.calls)
    }

    @Test
    fun advancedSequenceUsesActiveDocumentPreviewAndValidation() = runBlocking {
        val controller = FakeController(
            initialState().copy(
                mode = SequenceEditorMode.Advanced,
                target = "Advanced Plan",
                plannedFrames = 15,
                exposureSeconds = null,
                generation = 4,
            ),
        )
        val tools = tools(controller)
        controller.currentValid = false
        var prompts = 0
        val invalid = tools.call(
            "sequence_start",
            JSONObject(),
            "topic",
            confirmCaptureAction = {
                prompts += 1
                true
            },
        )
        assertEquals("NOT_READY", invalid.output.getString("error_code"))
        assertEquals("iris.sequence.draft_incompatible", invalid.output.getString("error"))
        assertEquals(0, prompts)
        assertTrue(controller.calls.isEmpty())

        controller.currentValid = true
        val accepted = tools.call(
            "sequence_start",
            JSONObject(),
            "topic",
            confirmCaptureAction = { preview ->
                assertEquals("Advanced Plan", preview.sequenceTarget)
                assertEquals(15, preview.sequenceCount)
                assertEquals(null, preview.sequenceExposureSeconds)
                true
            },
        )
        assertFalse(accepted.output.toString(), accepted.output.has("error"))
        assertEquals("accepted", accepted.output.getString("status"))
        assertEquals(listOf("start:false"), controller.calls)
    }

    @Test
    fun autofocusBlocksSequenceStartBothBeforeAndAfterConfirmation() = runBlocking {
        val blocked = FakeController(initialState())
        blocked.autofocusBusy = true
        val blockedTools = tools(blocked)
        var prompts = 0
        val rejected = blockedTools.call(
            "sequence_start",
            JSONObject(),
            "topic",
            confirmCaptureAction = {
                prompts += 1
                true
            },
        )
        assertEquals("NOT_READY", rejected.output.getString("error_code"))
        assertEquals("iris.sequence.autofocus_busy", rejected.output.getString("error"))
        assertEquals(0, prompts)
        assertTrue(blocked.calls.isEmpty())

        val racing = FakeController(initialState())
        val racingTools = tools(racing)
        val raced = racingTools.call(
            "sequence_start",
            JSONObject(),
            "topic",
            confirmCaptureAction = {
                racing.autofocusBusy = true
                true
            },
        )
        assertEquals("NOT_READY", raced.output.getString("error_code"))
        assertEquals("iris.sequence.autofocus_busy", raced.output.getString("error"))
        assertTrue(racing.calls.isEmpty())
    }

    @Test
    fun pauseResumeStopAndCancelUseTheSameTaskState() = runBlocking {
        val controller = FakeController(initialState(SequencePhase.Running))
        val tools = tools(controller)
        val paused = tools.call(
            "sequence_pause",
            JSONObject(),
            "topic",
            confirmCaptureAction = { true },
        )
        assertEquals("completed", paused.output.getString("status"))
        assertEquals(
            "Paused",
            paused.output.getJSONObject("value").getJSONObject("fields").getJSONObject("phase").getString("value"),
        )

        val resumed = tools.call(
            "sequence_resume",
            JSONObject(),
            "topic",
            confirmCaptureAction = { true },
        )
        assertEquals("completed", resumed.output.getString("status"))
        assertEquals(
            "Running",
            resumed.output.getJSONObject("value").getJSONObject("fields").getJSONObject("phase").getString("value"),
        )

        val stopAccepted = tools.call(
            "sequence_stop",
            JSONObject(),
            "topic",
            confirmCaptureAction = { true },
        )
        assertEquals("accepted", stopAccepted.output.getString("status"))
        val jobId = stopAccepted.output.getString("job_id")
        val observed = tools.call("sequence_observe", JSONObject().put("job_id", jobId), "topic")
        assertEquals("completed", observed.output.getString("status"))
        assertTrue(
            observed.output.getJSONObject("value").getJSONObject("fields")
                .getJSONObject("stopRequested").getBoolean("value")
        )

        controller.current = controller.current.copy(phase = SequencePhase.Running, locked = true)
        val start = tools.call(
            "sequence_start",
            JSONObject(),
            "topic",
            confirmCaptureAction = { true },
        )
        assertEquals("NOT_READY", start.output.getString("error_code"))
        assertEquals("iris.sequence.already_running", start.output.getString("error"))

        controller.current = controller.current.copy(phase = SequencePhase.Running)
        val restart = FakeController(initialState().copy(phase = SequencePhase.Idle))
        val restartTools = tools(restart)
        val started = restartTools.call("sequence_start", JSONObject(), "topic", confirmCaptureAction = { true })
        val cancel = restartTools.call(
            "sequence_cancel",
            JSONObject().put("job_id", started.output.getString("job_id")),
            "topic",
        )
        assertEquals("cancelled", cancel.output.getString("status"))
        val missing = restartTools.call(
            "sequence_observe",
            JSONObject().put("job_id", started.output.getString("job_id")),
            "topic",
        )
        assertEquals(IrisCapabilityErrorCode.NOT_FOUND.name, missing.output.getString("error_code"))
    }
}
