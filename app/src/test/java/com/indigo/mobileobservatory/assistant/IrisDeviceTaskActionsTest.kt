package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.catalog.DemoCatalog
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryActionIds
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IrisDeviceTaskActionsTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-23T06:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val store = object : IrisDraftStore {
        override fun migrateLegacyDraft() = Unit
        override fun save(topicId: String, draft: IrisDraft) = Unit
    }

    private fun guideState(
        running: Boolean = false,
        starting: Boolean = false,
        calibrating: Boolean = false,
        revision: Long = 10L,
    ) = IrisGuideActionState(
        remoteActive = false,
        guideCameraConnected = true,
        exposing = true,
        mountConnected = true,
        mountWritable = true,
        planetTracking = false,
        running = running,
        starting = starting,
        calibrating = calibrating,
        calibrationState = if (running) "COMPLETE" else "IDLE",
        starSelected = true,
        starCount = 8,
        revision = revision,
    )

    private fun stackState(
        phase: LiveStackPhase = LiveStackPhase.EMPTY,
        issue: String? = null,
        revision: Long = 20L,
    ) = IrisStackActionState(
        remoteActive = false,
        phase = phase,
        target = "DEEP_SKY",
        accepted = 12,
        stars = 45,
        startIssue = issue,
        revision = revision,
    )

    private class FakeController(
        var guide: IrisGuideActionState,
        var stack: IrisStackActionState,
    ) : IrisDeviceTaskActionController {
        val calls = mutableListOf<String>()
        var failNext: String? = null
        override fun guideState() = guide
        override fun stackState() = stack
        override suspend fun startGuiding(): IrisDeviceTaskOutcome {
            calls += "guide.start"
            failNext?.let { failNext = null; return IrisDeviceTaskOutcome.Failed(it) }
            guide = guide.copy(starting = true, revision = guide.revision + 1)
            return IrisDeviceTaskOutcome.Success
        }
        override suspend fun stopGuiding(): IrisDeviceTaskOutcome {
            calls += "guide.stop"
            guide = guide.copy(running = false, starting = false, calibrating = false, revision = guide.revision + 1)
            return IrisDeviceTaskOutcome.Success
        }
        override suspend fun startLiveStack(): IrisDeviceTaskOutcome {
            calls += "stack.start"
            stack = stack.copy(phase = LiveStackPhase.RUNNING, revision = stack.revision + 1)
            return IrisDeviceTaskOutcome.Success
        }
        override suspend fun pauseLiveStack(): IrisDeviceTaskOutcome {
            calls += "stack.pause"
            stack = stack.copy(phase = LiveStackPhase.PAUSED, revision = stack.revision + 1)
            return IrisDeviceTaskOutcome.Success
        }
        override suspend fun resetLiveStack(): IrisDeviceTaskOutcome {
            calls += "stack.reset"
            stack = stack.copy(phase = LiveStackPhase.EMPTY, accepted = 0, stars = 0, revision = stack.revision + 1)
            return IrisDeviceTaskOutcome.Success
        }
    }

    private fun tools(controller: IrisDeviceTaskActionController) = IrisTools(
        catalog = DemoCatalog,
        store = store,
        site = { null },
        string = { "label-$it" },
        clock = clock,
        sequencerEnabled = false,
        deviceTaskActions = controller,
    )

    @Test
    fun guideStartReturnsObservedJobAndCancelStopsIt() = runBlocking {
        val controller = FakeController(guideState(), stackState())
        val tools = tools(controller)
        val names = tools.definitions().map { it.name }
        assertTrue("guide_start" in names)
        assertTrue("guide_observe" in names)
        assertTrue("guide_cancel" in names)
        assertTrue("stack_reset_live" in names)

        val started = tools.call(
            "guide_start",
            JSONObject(),
            "topic",
            confirmCaptureAction = { preview ->
                assertEquals(IrisObservatoryActionIds.GUIDE_START, preview.actionId)
                assertTrue(preview.guideState.orEmpty().contains("calibration=IDLE"))
                true
            },
        )
        assertFalse(started.output.toString(), started.output.has("error"))
        assertEquals("accepted", started.output.getString("status"))
        val jobId = started.output.getString("job_id")
        assertEquals(listOf("guide.start"), controller.calls)

        val calibrating = tools.call("guide_observe", JSONObject().put("job_id", jobId), "topic")
        assertEquals("running", calibrating.output.getString("status"))
        assertEquals("iris.guide.starting", calibrating.output.getString("status_key"))

        controller.guide = controller.guide.copy(starting = false, running = true, revision = controller.guide.revision + 1)
        val completed = tools.call(
            "guide_observe",
            JSONObject().put("job_id", jobId).put("after_sequence", calibrating.output.getLong("sequence")),
            "topic",
        )
        assertEquals("completed", completed.output.getString("status"))
        assertTrue(
            completed.output.getJSONObject("value").getJSONObject("fields")
                .getJSONObject("running").getBoolean("value")
        )

        controller.guide = controller.guide.copy(running = false, revision = controller.guide.revision + 1)
        val startedAgain = tools.call(
            "guide_start",
            JSONObject(),
            "topic",
            confirmCaptureAction = { true },
        )
        val cancelled = tools.call(
            "guide_cancel",
            JSONObject().put("job_id", startedAgain.output.getString("job_id")),
            "topic",
        )
        assertEquals("cancelled", cancelled.output.getString("status"))
        assertEquals("guide.stop", controller.calls.last())
    }

    @Test
    fun guidePreconditionsAndConfirmationAreEnforcedBeforeHardwareCalls() = runBlocking {
        val notReady = FakeController(guideState().copy(starSelected = false), stackState())
        val notReadyTools = tools(notReady)
        var prompts = 0
        val missingStar = notReadyTools.call(
            "guide_start",
            JSONObject(),
            "topic",
            confirmCaptureAction = { prompts += 1; true },
        )
        assertEquals("NOT_READY", missingStar.output.getString("error_code"))
        assertEquals("iris.guide.star_required", missingStar.output.getString("error"))
        assertEquals(0, prompts)
        assertTrue(notReady.calls.isEmpty())

        val declined = FakeController(guideState(running = true), stackState())
        val declinedTools = tools(declined)
        val stopped = declinedTools.call(
            "guide_stop",
            JSONObject(),
            "topic",
            confirmCaptureAction = { false },
        )
        assertEquals("cancelled", stopped.output.getString("status"))
        assertTrue(declined.calls.isEmpty())
    }

    @Test
    fun liveStackStartPauseResetReportMeasuredPhasesAndBlockBadTransitions() = runBlocking {
        val controller = FakeController(guideState(), stackState())
        val tools = tools(controller)
        val started = tools.call(
            "stack_start_live",
            JSONObject(),
            "topic",
            confirmCaptureAction = { preview ->
                assertEquals(IrisObservatoryActionIds.STACK_START_LIVE, preview.actionId)
                assertEquals("EMPTY", preview.stackPhase)
                assertEquals("DEEP_SKY", preview.stackTarget)
                assertEquals(12L, preview.stackAccepted)
                true
            },
        )
        assertFalse(started.output.toString(), started.output.has("error"))
        assertEquals("completed", started.output.getString("status"))
        assertEquals("RUNNING", started.output.getJSONObject("value")
            .getJSONObject("fields").getJSONObject("phase").getString("value"))

        val paused = tools.call(
            "stack_pause_live",
            JSONObject(),
            "topic",
            confirmCaptureAction = { true },
        )
        assertEquals("PAUSED", paused.output.getJSONObject("value")
            .getJSONObject("fields").getJSONObject("phase").getString("value"))

        val reset = tools.call(
            "stack_reset_live",
            JSONObject(),
            "topic",
            confirmCaptureAction = { true },
        )
        assertEquals("EMPTY", reset.output.getJSONObject("value")
            .getJSONObject("fields").getJSONObject("phase").getString("value"))
        assertEquals(0.0, reset.output.getJSONObject("value")
            .getJSONObject("fields").getJSONObject("liveAccepted").getDouble("value"), 1e-9)

        val blocked = FakeController(guideState(), stackState(issue = "iris.stack.camera_required"))
        val blockedTools = tools(blocked)
        val unavailable = blockedTools.call(
            "stack_start_live",
            JSONObject(),
            "topic",
            confirmCaptureAction = { true },
        )
        assertEquals("NOT_READY", unavailable.output.getString("error_code"))
        assertEquals("iris.stack.camera_required", unavailable.output.getString("error"))
        assertTrue(blocked.calls.isEmpty())
    }

    @Test
    fun runningProgressCountersDoNotInvalidateConfirmation() = runBlocking {
        val controller = FakeController(
            guideState(running = true),
            stackState(phase = LiveStackPhase.RUNNING),
        )
        val tools = tools(controller)

        val paused = tools.call(
            "stack_pause_live",
            JSONObject(),
            "topic",
            confirmCaptureAction = {
                controller.stack = controller.stack.copy(
                    accepted = controller.stack.accepted + 1,
                    stars = controller.stack.stars + 5,
                    startIssue = "iris.stack.wait_frame",
                    revision = controller.stack.revision + 1,
                )
                true
            },
        )
        assertFalse(paused.output.toString(), paused.output.has("error"))
        assertEquals(
            "PAUSED",
            paused.output.getJSONObject("value")
                .getJSONObject("fields").getJSONObject("phase").getString("value"),
        )

        val stopped = tools.call(
            "guide_stop",
            JSONObject(),
            "topic",
            confirmCaptureAction = {
                controller.guide = controller.guide.copy(
                    starCount = controller.guide.starCount + 1,
                    revision = controller.guide.revision + 1,
                )
                true
            },
        )
        assertFalse(stopped.output.toString(), stopped.output.has("error"))
        assertFalse(controller.guide.running)

        controller.stack = controller.stack.copy(
            phase = LiveStackPhase.RUNNING,
            revision = controller.stack.revision + 1,
        )
        val conflict = tools.call(
            "stack_pause_live",
            JSONObject(),
            "topic",
            confirmCaptureAction = {
                controller.stack = controller.stack.copy(
                    phase = LiveStackPhase.EMPTY,
                    revision = controller.stack.revision + 1,
                )
                true
            },
        )
        assertEquals("CONFLICT", conflict.output.getString("error_code"))
        assertEquals("iris.action.state_changed", conflict.output.getString("error"))

        controller.stack = stackState(phase = LiveStackPhase.EMPTY, issue = null)
        val startConflict = tools.call(
            "stack_start_live",
            JSONObject(),
            "topic",
            confirmCaptureAction = {
                controller.stack = controller.stack.copy(
                    startIssue = "iris.stack.wait_frame",
                    revision = controller.stack.revision + 1,
                )
                true
            },
        )
        assertEquals("CONFLICT", startConflict.output.getString("error_code"))
        assertEquals("iris.action.state_changed", startConflict.output.getString("error"))
    }
}
