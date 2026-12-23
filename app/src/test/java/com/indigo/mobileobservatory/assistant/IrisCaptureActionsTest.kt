package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.catalog.DemoCatalog
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityErrorCode
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryActionIds
import com.indigo.mobileobservatory.iris.capability.IrisValue
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IrisCaptureActionsTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-23T06:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val store = object : IrisDraftStore {
        val saved = mutableMapOf<String, IrisDraft>()
        override fun migrateLegacyDraft() = Unit
        override fun save(topicId: String, draft: IrisDraft) { saved[topicId] = draft }
    }

    private fun capability() = GainCapability(
        label = "Gain",
        unit = "gain",
        min = 0f,
        max = 300f,
        step = 1f,
        defaultValue = 100f,
        allowedValues = listOf(0f, 80f, 100f, 160f),
    )

    private fun state(
        exposureUs: Float = 1_000_000f,
        gain: Float = 100f,
        blocked: String? = null,
        revision: Long = 7L,
    ) = IrisCaptureActionState(
        connected = true,
        exposureMicroseconds = exposureUs,
        exposureMinMicroseconds = 100_000f,
        exposureMaxMicroseconds = 10_000_000f,
        gain = gain,
        gainCapability = capability(),
        blockedMessageKey = blocked,
        revision = revision,
    )

    private class FakeController(initial: IrisCaptureActionState) : IrisCaptureActionController {
        var state = initial
        val exposureCalls = mutableListOf<Float>()
        val gainCalls = mutableListOf<Float>()
        var exposureOutcome: ((Float) -> IrisCaptureApplyOutcome)? = null
        var gainOutcome: ((Float) -> IrisCaptureApplyOutcome)? = null
        var captureOutcome: IrisCaptureSingleOutcome = IrisCaptureSingleOutcome.Captured("FITS", 9L)
        var captureCalls = 0

        override fun state(): IrisCaptureActionState = state

        override suspend fun applyExposure(exposureMicroseconds: Float): IrisCaptureApplyOutcome {
            exposureCalls += exposureMicroseconds
            exposureOutcome?.let { return it(exposureMicroseconds) }
            state = state.copy(exposureMicroseconds = exposureMicroseconds, revision = state.revision + 1)
            return IrisCaptureApplyOutcome.Applied(exposureMicroseconds, state.revision)
        }

        override suspend fun applyGain(value: Float): IrisCaptureApplyOutcome {
            gainCalls += value
            gainOutcome?.let { return it(value) }
            state = state.copy(gain = value, revision = state.revision + 1)
            return IrisCaptureApplyOutcome.Applied(value, state.revision)
        }

        override suspend fun captureSingle(): IrisCaptureSingleOutcome {
            captureCalls += 1
            return captureOutcome
        }
    }

    private fun tools(controller: IrisCaptureActionController) =
        IrisTools(DemoCatalog, store, { null }, { "label-$it" }, clock, false, captureActions = controller)

    @Test
    fun singleFrameTimeoutCoversLongExposuresAndSerializationMargin() {
        assertEquals(30_000L, irisCaptureCompletionTimeoutMs(0f))
        assertEquals(30_001L, irisCaptureCompletionTimeoutMs(1_000f))
        assertEquals(150_000L, irisCaptureCompletionTimeoutMs(120_000_000f))
        assertEquals(6 * 60 * 60_000L, irisCaptureCompletionTimeoutMs(Float.MAX_VALUE))
        assertEquals(30_000L, irisCaptureCompletionTimeoutMs(Float.NaN))
    }

    @Test
    fun exposureRequiresConfirmationAndReturnsMeasuredReadback() = runBlocking {
        val controller = FakeController(state())
        val tools = tools(controller)
        assertTrue(tools.definitions().any { it.name == "capture_set_exposure" })
        assertTrue(tools.definitions().any { it.name == "capture_set_gain" })
        var prompts = 0
        val result = tools.call(
            "capture_set_exposure",
            JSONObject().put("exposure_seconds", 5.0),
            "topic",
            confirmCaptureAction = { preview ->
                prompts += 1
                assertEquals(IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE, preview.actionId)
                assertEquals(1.0, preview.currentExposureSeconds!!, 1e-9)
                assertEquals(5.0, preview.requestedExposureSeconds!!, 1e-9)
                true
            },
        )
        assertEquals(1, prompts)
        assertEquals(listOf(5_000_000f), controller.exposureCalls)
        assertFalse(result.output.toString(), result.output.has("error"))
        assertTrue(result.output.getBoolean("applied"))
        assertEquals("capture.set_exposure", result.output.getString("action"))
        assertEquals("measured", result.output.getString("basis"))
        assertEquals("iris.capture.exposure", result.output.getString("source"))
        val fields = result.output.getJSONObject("value").getJSONObject("fields")
        assertEquals(5_000_000.0, fields.getJSONObject("exposureMicroseconds").getDouble("value"), 1e-6)
        assertEquals("us", fields.getJSONObject("exposureMicroseconds").getString("unit"))
        assertEquals(8L, result.output.getJSONObject("input_revisions").getLong("iris.capture.state"))
        assertFalse(result.output.toString().contains("proof", ignoreCase = true))
        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun declinedOrUnconfirmedActionsNeverApplyOrCapture() = runBlocking {
        val controller = FakeController(state())
        val tools = tools(controller)
        val declined = tools.call(
            "capture_set_exposure",
            JSONObject().put("exposure_seconds", 5.0),
            "topic",
            confirmCaptureAction = { false },
        )
        assertFalse(declined.output.has("error"))
        assertFalse(declined.output.getBoolean("applied"))
        assertEquals("cancelled", declined.output.getString("status"))
        assertEquals("iris.action.cancelled", declined.output.getString("message_key"))
        assertTrue(controller.exposureCalls.isEmpty())

        val noConfirmation = tools.call("capture_set_gain", JSONObject().put("gain", 80.0), "topic")
        assertEquals("UNAVAILABLE", noConfirmation.output.getString("error_code"))
        assertEquals("iris.action.confirmation_unavailable", noConfirmation.output.getString("error"))
        assertTrue(controller.gainCalls.isEmpty())
    }

    @Test
    fun outOfRangeAndDiscreteGainFailuresReturnAvailableBoundsWithoutApplying() = runBlocking {
        val controller = FakeController(state())
        val tools = tools(controller)
        var prompts = 0
        val tooLong = tools.call(
            "capture_set_exposure",
            JSONObject().put("exposure_seconds", 12.0),
            "topic",
            confirmCaptureAction = { prompts += 1; true },
        )
        assertEquals("INVALID_INPUT", tooLong.output.getString("error_code"))
        assertEquals("iris.capture.exposure_out_of_range", tooLong.output.getString("error"))
        assertEquals(0.1, tooLong.output.getDouble("min_seconds"), 1e-6)
        assertEquals(10.0, tooLong.output.getDouble("max_seconds"), 1e-6)
        assertEquals(0, prompts)
        assertTrue(controller.exposureCalls.isEmpty())

        val badStep = tools.call(
            "capture_set_gain",
            JSONObject().put("gain", 120.0),
            "topic",
            confirmCaptureAction = { prompts += 1; true },
        )
        assertEquals("INVALID_INPUT", badStep.output.getString("error_code"))
        assertEquals("iris.capture.gain_step_unavailable", badStep.output.getString("error"))
        assertEquals(0.0, badStep.output.getDouble("min_gain"), 1e-6)
        assertEquals(300.0, badStep.output.getDouble("max_gain"), 1e-6)
        assertEquals(4, badStep.output.getJSONArray("allowed_values").length())
        assertEquals(0, prompts)
        assertTrue(controller.gainCalls.isEmpty())

        val tooHigh = tools.call(
            "capture_set_gain",
            JSONObject().put("gain", 500.0),
            "topic",
            confirmCaptureAction = { prompts += 1; true },
        )
        assertEquals("iris.capture.gain_out_of_range", tooHigh.output.getString("error"))
        assertEquals(0, prompts)
    }

    @Test
    fun gainSucceedsThroughSharedActionContractWithTypedReadback() = runBlocking {
        val controller = FakeController(state())
        val tools = tools(controller)
        val result = tools.call(
            "capture_set_gain",
            JSONObject().put("gain", 160.0),
            "topic",
            confirmCaptureAction = { preview ->
                assertEquals(IrisObservatoryActionIds.CAPTURE_SET_GAIN, preview.actionId)
                assertEquals(100.0, preview.currentGain!!, 1e-9)
                assertEquals(160.0, preview.requestedGain!!, 1e-9)
                true
            },
        )
        assertFalse(result.output.toString(), result.output.has("error"))
        assertEquals(listOf(160f), controller.gainCalls)
        val fields = result.output.getJSONObject("value").getJSONObject("fields")
        assertEquals(160.0, fields.getJSONObject("gain").getDouble("value"), 1e-6)
        assertEquals("gain", fields.getJSONObject("gain").getString("unit"))
        assertEquals("connected", fields.getJSONObject("cameraStatus").getString("value"))
        assertEquals("iris.capture.gain", result.output.getString("source"))
    }

    @Test
    fun singleFrameRequiresConfirmationAndReportsCapturedFormat() = runBlocking {
        val controller = FakeController(state())
        val tools = tools(controller)
        assertTrue(tools.definitions().any { it.name == "capture_single_frame" })
        val result = tools.call(
            "capture_single_frame",
            JSONObject(),
            "topic",
            confirmCaptureAction = { preview ->
                assertEquals(IrisObservatoryActionIds.CAPTURE_SINGLE, preview.actionId)
                assertEquals("FITS", preview.captureFormat)
                assertEquals(1.0, preview.currentExposureSeconds!!, 1e-9)
                assertEquals(100.0, preview.currentGain!!, 1e-9)
                true
            },
        )
        assertFalse(result.output.toString(), result.output.has("error"))
        assertEquals(1, controller.captureCalls)
        assertTrue(result.output.getBoolean("applied"))
        assertEquals("capture.capture_single", result.output.getString("action"))
        val fields = result.output.getJSONObject("value").getJSONObject("fields")
        assertEquals("FITS", fields.getJSONObject("format").getString("value"))
        assertEquals("connected", fields.getJSONObject("cameraStatus").getString("value"))
        assertEquals("iris.capture.single", result.output.getString("source"))
        assertEquals(9L, result.output.getJSONObject("input_revisions").getLong("iris.capture.state"))

        val declined = tools.call(
            "capture_single_frame",
            JSONObject(),
            "topic",
            confirmCaptureAction = { false },
        )
        assertEquals("cancelled", declined.output.getString("status"))
        assertFalse(declined.output.getBoolean("applied"))
        assertEquals(1, controller.captureCalls)

        controller.captureOutcome = IrisCaptureSingleOutcome.Failed("iris.capture.completion_unconfirmed")
        val unconfirmed = tools.call(
            "capture_single_frame",
            JSONObject(),
            "topic",
            confirmCaptureAction = { true },
        )
        assertEquals("UNAVAILABLE", unconfirmed.output.getString("error_code"))
        assertEquals("iris.capture.completion_unconfirmed", unconfirmed.output.getString("error"))
        assertFalse(unconfirmed.output.optBoolean("retryable", false))
    }

    @Test
    fun previewRevisionExpiryAndReadbackMismatchBlockCommit() = runBlocking {
        val parameters = IrisValue.Record(
            mapOf("exposure_seconds" to IrisValue.Quantity(5.0, "s"))
        )
        val controller = FakeController(state(revision = 7L))
        var now = 1_000L
        var runtime = IrisCaptureActionRuntime(controller, nowMillis = { now })
        val changed = runtime.execute(IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE, parameters) {
            controller.state = state(exposureUs = 2_000_000f, revision = 8L)
            true
        }
        assertTrue(changed is IrisCaptureActionOutcome.Rejected)
        val changedRejected = changed as IrisCaptureActionOutcome.Rejected
        assertEquals(IrisCapabilityErrorCode.CONFLICT, changedRejected.error.code)
        assertEquals("iris.action.state_changed", changedRejected.error.messageKey)
        assertTrue(controller.exposureCalls.isEmpty())

        var prompted = false
        controller.state = state(blocked = "iris.capture.recording_active", revision = 7L)
        val blocked = IrisCaptureActionRuntime(controller, nowMillis = { now })
            .execute(IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE, parameters) {
                prompted = true
                true
            }
        assertFalse(prompted)
        assertTrue(blocked is IrisCaptureActionOutcome.Rejected)
        val blockedRejected = blocked as IrisCaptureActionOutcome.Rejected
        assertEquals(IrisCapabilityErrorCode.NOT_READY, blockedRejected.error.code)
        assertEquals("iris.capture.recording_active", blockedRejected.error.messageKey)

        controller.state = state(revision = 7L)
        controller.exposureOutcome = { IrisCaptureApplyOutcome.Applied(4_000_000f, 8L) }
        val mismatch = IrisCaptureActionRuntime(controller, nowMillis = { now })
            .execute(IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE, parameters) { true }
        assertTrue(mismatch is IrisCaptureActionOutcome.Rejected)
        assertEquals(
            "iris.capture.readback_mismatch",
            (mismatch as IrisCaptureActionOutcome.Rejected).error.messageKey,
        )

        controller.state = state(revision = 7L)
        controller.exposureOutcome = null
        now = 0L
        runtime = IrisCaptureActionRuntime(controller, nowMillis = { now })
        val expired = runtime.execute(IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE, parameters) {
            now = 60_001L
            true
        }
        assertTrue(expired is IrisCaptureActionOutcome.Rejected)
        assertEquals(
            IrisCapabilityErrorCode.EXPIRED,
            (expired as IrisCaptureActionOutcome.Rejected).error.code,
        )
    }
}
