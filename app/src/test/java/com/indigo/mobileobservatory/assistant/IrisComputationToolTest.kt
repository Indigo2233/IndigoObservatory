package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.catalog.DemoCatalog
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryResourceIds
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryResourceModule
import com.indigo.mobileobservatory.iris.capability.IrisContractViolation
import com.indigo.mobileobservatory.iris.capability.IrisPayloadRules
import com.indigo.mobileobservatory.iris.capability.IrisResolvedComputationResource
import com.indigo.mobileobservatory.iris.capability.IrisValue
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class IrisComputationToolTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-10T06:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val saved = mutableMapOf<String, IrisDraft>()
    private val store = object : IrisDraftStore {
        override fun migrateLegacyDraft() = Unit
        override fun save(topicId: String, draft: IrisDraft) { saved[topicId] = draft }
    }
    private val tools = IrisTools(DemoCatalog, store, { null }, { "label-$it" }, clock, false)

    private class MutableClock(var millis: Long) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(millis)
        override fun millis(): Long = millis
    }

    private fun quantity(value: Double, unit: String) = JSONObject()
        .put("kind", "quantity").put("value", value).put("unit", unit)
    private fun text(value: String) = JSONObject().put("kind", "text").put("value", value)
    private fun literal(value: JSONObject) = JSONObject().put("literal", value)

    private fun measurementJson(): JSONObject {
        fun recordQuantity(value: Double, unit: String) = quantity(value, unit)
        val fields = JSONObject()
            .put("sourceKind", text("MASTER_FLAT"))
            .put("metadataComplete", JSONObject().put("kind", "flag").put("value", true))
            .put("width", recordQuantity(10.0, "count"))
            .put("height", recordQuantity(10.0, "count"))
            .put("pixelCount", recordQuantity(100.0, "count"))
            .put("min", recordQuantity(60.0, "adu"))
            .put("mean", recordQuantity(80.0, "adu"))
            .put("max", recordQuantity(100.0, "adu"))
            .put("centerMedian", recordQuantity(100.0, "adu"))
            .put("leftRatio", recordQuantity(80.0, "%"))
            .put("rightRatio", recordQuantity(80.0, "%"))
            .put("topRatio", recordQuantity(80.0, "%"))
            .put("bottomRatio", recordQuantity(80.0, "%"))
            .put("edgesMeanRatio", recordQuantity(80.0, "%"))
            .put("edgeMinimumRatio", recordQuantity(80.0, "%"))
            .put("topLeftRatio", recordQuantity(60.0, "%"))
            .put("topRightRatio", recordQuantity(60.0, "%"))
            .put("bottomLeftRatio", recordQuantity(60.0, "%"))
            .put("bottomRightRatio", recordQuantity(60.0, "%"))
            .put("cornersMeanRatio", recordQuantity(60.0, "%"))
            .put("cornerMinimumRatio", recordQuantity(60.0, "%"))
            .put("saturationKnown", JSONObject().put("kind", "flag").put("value", true))
            .put("saturatedFraction", recordQuantity(0.5, "%"))
            .put("lowClipKnown", JSONObject().put("kind", "flag").put("value", true))
            .put("lowClippedFraction", recordQuantity(0.0, "%"))
        return JSONObject().put("kind", "record").put("fields", fields)
    }

    private fun scaleRequest(policy: JSONObject? = null): JSONObject {
        val node = JSONObject()
            .put("nodeId", "total")
            .put("kernelId", "core.quantity.scale")
            .put("version", 1)
            .put("inputs", JSONObject()
                .put("factor", JSONObject().put("parameter", "count"))
                .put("value", JSONObject().put("parameter", "each"))
                .put("outputUnit", literal(text("s"))))
        val request = JSONObject()
            .put("plan", JSONObject()
                .put("outputNodeId", "total")
                .put("nodes", JSONArray().put(node)))
            .put("parameters", JSONObject()
                .put("count", quantity(3.0, "frames"))
                .put("each", quantity(90_000.0, "ms")))
        policy?.let { request.put("policy", it) }
        return request
    }

    @Test
    fun exposesRegisteredKernelsAndRunsTypedPlanThroughIrisTool() = runBlocking {
        val definitions = tools.definitions().map { it.name }
        assertTrue("list_computations" in definitions)
        assertTrue("compute" in definitions)

        val registry = tools.call("list_computations", JSONObject(), "topic")
        assertFalse(registry.output.toString(), registry.output.has("error"))
        val kernels = registry.output.getJSONArray("kernels")
        val ids = (0 until kernels.length()).map { kernels.getJSONObject(it).getString("id") }
        assertTrue("core.quantity.scale" in ids)
        assertTrue("core.policy.quantityRange" in ids)
        assertTrue("image.blocks.statistics" in ids)
        assertEquals(12, registry.output.getJSONArray("resources").length())
        assertEquals(1, registry.output.getJSONArray("policies").length())
        assertEquals(
            "indigo.flat.illumination",
            registry.output.getJSONArray("policies").getJSONObject(0).getString("id"),
        )
        assertEquals(
            "iris.capture.state",
            registry.output.getJSONObject("resource_bindings").getString("current_capture"),
        )
        assertEquals(
            "iris.sequence.runtime",
            registry.output.getJSONObject("resource_bindings").getString("current_sequence"),
        )
        assertEquals(
            "iris.mount.state",
            registry.output.getJSONObject("resource_bindings").getString("current_mount"),
        )
        assertTrue(registry.actions.isEmpty())

        val computed = tools.call("compute", scaleRequest(), "topic")
        assertFalse(computed.output.toString(), computed.output.has("error"))
        val value = computed.output.getJSONObject("value")
        assertEquals("record", value.getString("kind"))
        val result = value.getJSONObject("fields").getJSONObject("result")
        assertEquals("quantity", result.getString("kind"))
        assertEquals(270.0, result.getDouble("value"), 1e-12)
        assertEquals("s", result.getString("unit"))
        assertEquals("derived", computed.output.getString("basis"))
        assertEquals("rust.observatory_domain.computation", computed.output.getString("source"))
        assertEquals("1.0", computed.output.getString("source_version"))
        val limitations = computed.output.getJSONArray("limitations")
        assertTrue(limitations.getString(0).contains("Rust"))
        assertTrue(computed.actions.isEmpty())
        assertTrue(saved.isEmpty())
    }

    @Test
    fun policyVerdictRequiresRegisteredStandardAndModelCannotSupplyThresholds() = runBlocking {
        fun flatPolicyNode(standardVersion: Int = 1) = JSONObject()
            .put("nodeId", "policy")
            .put("kernelId", "flat.policy.assess")
            .put("version", 1)
            .put("inputs", JSONObject()
                .put("measurement", literal(measurementJson()))
                .put("standardId", literal(text("indigo.flat.illumination")))
                .put("standardVersion", literal(quantity(standardVersion.toDouble(), "count"))))
        fun request(version: Int = 1): JSONObject = JSONObject()
            .put("plan", JSONObject().put("outputNodeId", "policy").put("nodes", JSONArray().put(flatPolicyNode(version))))
            .put("parameters", JSONObject())

        val missingPolicy = tools.call("compute", request(), "topic")
        assertTrue(missingPolicy.output.has("error"))
        assertEquals("MISSING_EVIDENCE", missingPolicy.output.getString("error_code"))
        assertEquals("iris.computation.policy_reference_missing", missingPolicy.output.getString("error"))

        val validRequest = request().put(
            "policy",
            JSONObject()
                .put("id", "indigo.flat.illumination")
                .put("major", 1)
                .put("minor", 0)
                .put("source", "indigo.builtin.calibration"),
        )
        val verdict = tools.call("compute", validRequest, "topic")
        assertFalse(verdict.output.toString(), verdict.output.has("error"))
        assertEquals("policyVerdict", verdict.output.getString("basis"))
        assertEquals("PASS", verdict.output.getJSONObject("value")
            .getJSONObject("fields").getJSONObject("verdict").getString("value"))
        assertEquals("indigo.flat.illumination", verdict.output.getJSONObject("policy").getString("id"))

        val forged = request().put(
            "policy",
            JSONObject()
                .put("id", "flat.user-range")
                .put("major", 1)
                .put("minor", 0)
                .put("source", "user-specified"),
        )
        val rejected = tools.call("compute", forged, "topic")
        assertEquals("INVALID_INPUT", rejected.output.getString("error_code"))
        assertEquals("iris.computation.unknown_policy", rejected.output.getString("error"))

        val changedThresholds = request(version = 2).put(
            "policy",
            JSONObject()
                .put("id", "indigo.flat.illumination")
                .put("major", 1)
                .put("minor", 0)
                .put("source", "indigo.builtin.calibration"),
        )
        val mismatch = tools.call("compute", changedThresholds, "topic")
        assertEquals("INVALID_INPUT", mismatch.output.getString("error_code"))
        assertEquals("iris.computation.policy_mismatch", mismatch.output.getString("error"))

        val unknownKernel = scaleRequest()
        unknownKernel.getJSONObject("plan").getJSONArray("nodes").getJSONObject(0).put("kernelId", "app.arbitrary.code")
        val unknown = tools.call("compute", unknownKernel, "topic")
        assertEquals("INVALID_INPUT", unknown.output.getString("error_code"))
        assertEquals("iris.computation.invalid_plan", unknown.output.getString("error"))
        assertFalse(unknown.output.toString().contains("app.arbitrary.code"))
    }

    @Test
    fun currentConversationDraftFeedsTypedResourceBindingsAndRevisionEvidence() = runBlocking {
        val target = checkNotNull(DemoCatalog.findById("M31"))
        val draft = IrisDraft(
            targetId = target.id,
            count = 40,
            exposureSeconds = 30.0,
            raHours = target.raHours,
            decDeg = target.decDeg,
            respectSiteHorizon = true,
        )
        val draftSnapshot = IrisValue.Record(
            mapOf(
                "count" to IrisValue.Quantity(40.0, "count"),
                "exposure_seconds" to IrisValue.Quantity(30.0, "s"),
                "total_seconds" to IrisValue.Quantity(1200.0, "s"),
            )
        )
        assertEquals(
            emptyList<IrisContractViolation>(),
            IrisPayloadRules.validate(IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.CURRENT_DRAFT)!!.type, draftSnapshot),
        )
        val factor = JSONObject().put("resource", "current_draft").put("field", "count")
        val exposure = JSONObject().put("resource", "current_draft").put("field", "exposure_seconds")
        val node = JSONObject()
            .put("nodeId", "total")
            .put("kernelId", "core.quantity.scale")
            .put("version", 1)
            .put("inputs", JSONObject()
                .put("factor", factor)
                .put("value", exposure)
                .put("outputUnit", literal(text("s"))))
        val request = JSONObject()
            .put("plan", JSONObject()
                .put("outputNodeId", "total")
                .put("nodes", JSONArray().put(node)))
            .put("parameters", JSONObject())

        val computed = tools.call("compute", request, "draft-topic", draft)
        assertFalse(computed.output.toString(), computed.output.has("error"))
        val result = computed.output.getJSONObject("value")
            .getJSONObject("fields").getJSONObject("result")
        assertEquals(1200.0, result.getDouble("value"), 1e-12)
        assertEquals("s", result.getString("unit"))
        val revision = computed.output.getJSONObject("input_revisions").getLong("iris.sequence.draft.current")
        assertTrue(revision >= 0L)

        val missingDraft = tools.call("compute", request, "empty-topic")
        assertEquals("INVALID_INPUT", missingDraft.output.getString("error_code"))
        assertFalse(missingDraft.output.toString().contains("current_draft"))
    }

    @Test
    fun liveCaptureAndRemoteSnapshotsCanBeBoundWithoutExposingMutableStateHandles() = runBlocking {
        val capture = IrisValue.Record(
            mapOf(
                "cameraStatus" to IrisValue.Text("connected"),
                "connected" to IrisValue.Flag(true),
                "recording" to IrisValue.Flag(false),
                "finalizingRecording" to IrisValue.Flag(false),
                "virtualObservation" to IrisValue.Flag(false),
                "exposureMicroseconds" to IrisValue.Quantity(30_000.0, "us"),
                "gain" to IrisValue.Quantity(120.0, "gain"),
            )
        )
        val remote = irisRemoteProjection(
            com.indigo.mobileobservatory.remote.RemoteObservatoryState(phase = com.indigo.mobileobservatory.remote.RemoteHostPhase.RUNNING, clientCount = 3),
            com.indigo.mobileobservatory.remote.RemoteClientState(),
            com.indigo.mobileobservatory.remote.RemoteLiveBroadcastState(),
        ).toTypedValue()
        assertEquals(
            emptyList<IrisContractViolation>(),
            IrisPayloadRules.validate(IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.CAPTURE_STATE)!!.type, capture),
        )
        assertEquals(
            emptyList<IrisContractViolation>(),
            IrisPayloadRules.validate(IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.REMOTE_STATE)!!.type, remote),
        )
        val live = mapOf(
            IRIS_CAPTURE_RESOURCE_ID to IrisResolvedComputationResource(capture, 17L),
            IRIS_REMOTE_RESOURCE_ID to IrisResolvedComputationResource(remote, 23L),
        )
        val liveTools = IrisTools(
            catalog = DemoCatalog,
            store = store,
            site = { null },
            string = { "label-$it" },
            clock = clock,
            sequencerEnabled = false,
            liveResources = { live },
        )
        val node = JSONObject()
            .put("nodeId", "seconds")
            .put("kernelId", "core.quantity.convert")
            .put("version", 1)
            .put("inputs", JSONObject()
                .put("value", JSONObject().put("resource", "current_capture").put("field", "exposureMicroseconds"))
                .put("unit", literal(text("s"))))
        val request = JSONObject()
            .put("plan", JSONObject().put("outputNodeId", "seconds").put("nodes", JSONArray().put(node)))
            .put("parameters", JSONObject())
        val computed = liveTools.call("compute", request, "live-topic")
        assertFalse(computed.output.toString(), computed.output.has("error"))
        val result = computed.output.getJSONObject("value").getJSONObject("fields").getJSONObject("result")
        assertEquals(0.03, result.getDouble("value"), 1e-12)
        assertEquals("s", result.getString("unit"))
        assertEquals(17L, computed.output.getJSONObject("input_revisions").getLong("iris.capture.state"))

        val missingLive = tools.call("compute", request, "no-provider")
        assertEquals("INVALID_INPUT", missingLive.output.getString("error_code"))
        assertFalse(missingLive.output.toString().contains("iris.capture.state"))
    }

    @Test
    fun sequenceGuidingStackingAndMountSnapshotsValidateAndFeedComputation() = runBlocking {
        val sequence = irisSequenceSnapshot(
            enabled = true,
            phase = "Running",
            framesDone = 12,
            locked = true,
            unconfirmedExposure = false,
            currentInstruction = "Light",
        )
        val guiding = irisGuidingSnapshot(
            guideCameraStatus = "connected",
            mainCameraStatus = "connected",
            running = true,
            starting = false,
            calibrating = false,
            calibrationState = "COMPLETE",
            calibrationAvailable = true,
            starSelected = true,
            starCount = 5,
            guideConnected = true,
            exposureMicroseconds = 1_000_000.0,
            gain = 80.0,
            raRmsPixels = 0.42,
            decRmsPixels = 0.31,
            totalRmsPixels = 0.52,
        )
        val stacking = irisStackingSnapshot(
            livePhase = "RUNNING",
            liveTarget = "DEEP_SKY",
            showLiveStack = true,
            liveReceived = 15,
            liveAccepted = 12,
            liveRejected = 2,
            liveDropped = 1,
            liveExposureSeconds = 30.0,
            liveStars = 88,
            liveRmsPixels = 1.4,
            offlinePhase = "READY",
            offlineTarget = "DEEP_SKY",
            sourceLoaded = true,
            offlineCompleted = 0,
            offlineTotal = 40,
        )
        val mount = irisMountSnapshot(
            connectionStatus = "connected",
            connected = true,
            accessMode = "READ_WRITE",
            supportsGoto = true,
            supportsSync = true,
            supportsTracking = true,
            supportsManualMove = true,
            trackingEnabled = true,
            trackingRate = "SIDEREAL",
            motionType = "IDLE",
            motionStopping = false,
            motionSlewing = false,
            precisionGotoPhase = "IDLE",
        )
        mapOf(
            IrisObservatoryResourceIds.SEQUENCE_STATE to sequence,
            IrisObservatoryResourceIds.GUIDING_STATE to guiding,
            IrisObservatoryResourceIds.STACKING_STATE to stacking,
            IrisObservatoryResourceIds.MOUNT_STATE to mount,
        ).forEach { (id, value) ->
            val descriptor = IrisObservatoryResourceModule.descriptor(id)!!
            assertEquals("$id", emptyList<IrisContractViolation>(), IrisPayloadRules.validate(descriptor.type, value))
        }

        val idleGuiding = irisGuidingSnapshot(
            guideCameraStatus = "disconnected",
            mainCameraStatus = "connected",
            running = false,
            starting = false,
            calibrating = false,
            calibrationState = "IDLE",
            calibrationAvailable = false,
            starSelected = false,
            starCount = 0,
            guideConnected = false,
            exposureMicroseconds = 1_000_000.0,
            gain = 80.0,
            raRmsPixels = 0.42,
            decRmsPixels = 0.31,
            totalRmsPixels = 0.52,
        )
        assertFalse(idleGuiding.fields.containsKey("totalRmsPixels"))
        assertFalse(idleGuiding.fields.containsKey("exposureMicroseconds"))
        assertEquals(
            emptyList<IrisContractViolation>(),
            IrisPayloadRules.validate(
                IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.GUIDING_STATE)!!.type,
                idleGuiding,
            ),
        )

        val live = mapOf(
            IrisObservatoryResourceIds.SEQUENCE_STATE to IrisResolvedComputationResource(sequence, 31L),
            IrisObservatoryResourceIds.GUIDING_STATE to IrisResolvedComputationResource(guiding, 32L),
            IrisObservatoryResourceIds.STACKING_STATE to IrisResolvedComputationResource(stacking, 33L),
            IrisObservatoryResourceIds.MOUNT_STATE to IrisResolvedComputationResource(mount, 34L),
        )
        val liveTools = IrisTools(
            catalog = DemoCatalog,
            store = store,
            site = { null },
            string = { "label-$it" },
            clock = clock,
            sequencerEnabled = true,
            liveResources = { live },
        )
        val node = JSONObject()
            .put("nodeId", "rms")
            .put("kernelId", "core.quantity.convert")
            .put("version", 1)
            .put("inputs", JSONObject()
                .put("value", JSONObject().put("resource", "current_guiding").put("field", "totalRmsPixels"))
                .put("unit", literal(text("pixels"))))
        val request = JSONObject()
            .put("plan", JSONObject().put("outputNodeId", "rms").put("nodes", JSONArray().put(node)))
            .put("parameters", JSONObject())
        val computed = liveTools.call("compute", request, "live-topic")
        assertFalse(computed.output.toString(), computed.output.has("error"))
        val result = computed.output.getJSONObject("value").getJSONObject("fields").getJSONObject("result")
        assertEquals(0.52, result.getDouble("value"), 1e-12)
        assertEquals("pixels", result.getString("unit"))
        assertEquals(32L, computed.output.getJSONObject("input_revisions").getLong("iris.guide.state"))
    }

    @Test
    fun budgetOverrunAndUnknownArgumentsFailWithoutSideEffects() = runBlocking {
        val request = scaleRequest().put("budget", JSONObject().put("maxOperations", 0))
        val rejected = tools.call("compute", request, "topic")
        assertEquals("INVALID_INPUT", rejected.output.getString("error_code"))
        assertEquals("iris.computation.invalid_arguments", rejected.output.getString("error"))

        val unsupported = tools.call("compute", scaleRequest().put("shell", "rm -rf /"), "topic")
        assertTrue(unsupported.output.has("error"))
        assertTrue(unsupported.actions.isEmpty())
        assertTrue(saved.isEmpty())
    }

    @Test
    fun repeatedIdenticalComputeUsesPersistentCacheWithinTtl() = runBlocking {
        val mutableClock = MutableClock(Instant.parse("2026-12-10T06:00:00Z").toEpochMilli())
        val tool = IrisComputationTool(mutableClock)
        val first = tool.execute(scaleRequest(), null, emptyMap())
        assertFalse(first.output.toString(), first.output.has("error"))
        val firstSampledAt = first.output.getLong("sampled_at_epoch_ms")

        mutableClock.millis += 5_000L
        val cached = tool.execute(scaleRequest(), null, emptyMap())
        assertFalse(cached.output.toString(), cached.output.has("error"))
        assertEquals(firstSampledAt, cached.output.getLong("sampled_at_epoch_ms"))

        mutableClock.millis += 31_000L
        val recomputed = tool.execute(scaleRequest(), null, emptyMap())
        assertFalse(recomputed.output.toString(), recomputed.output.has("error"))
        assertEquals(mutableClock.millis, recomputed.output.getLong("sampled_at_epoch_ms"))
        assertTrue(recomputed.output.getLong("sampled_at_epoch_ms") > firstSampledAt)
    }
}
