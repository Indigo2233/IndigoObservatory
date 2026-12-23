package com.indigo.mobileobservatory.domain

import com.indigo.mobileobservatory.iris.capability.IrisAuthority
import com.indigo.mobileobservatory.iris.capability.IrisCallContext
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityDispatcher
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityErrorCode
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityVersion
import com.indigo.mobileobservatory.iris.capability.IrisComputeBudget
import com.indigo.mobileobservatory.iris.capability.IrisComputeInvocation
import com.indigo.mobileobservatory.iris.capability.IrisComputePlanInvocation
import com.indigo.mobileobservatory.iris.capability.IrisComputeRequest
import com.indigo.mobileobservatory.iris.capability.IrisComputeResult
import com.indigo.mobileobservatory.iris.capability.IrisComputationGraph
import com.indigo.mobileobservatory.iris.capability.IrisComputationId
import com.indigo.mobileobservatory.iris.capability.IrisComputationNode
import com.indigo.mobileobservatory.iris.capability.IrisComputationResourceResolver
import com.indigo.mobileobservatory.iris.capability.IrisOutcome
import com.indigo.mobileobservatory.iris.capability.IrisPlanArgument
import com.indigo.mobileobservatory.iris.capability.IrisPolicyEvidence
import com.indigo.mobileobservatory.iris.capability.IrisPolicyCatalog
import com.indigo.mobileobservatory.iris.capability.IrisPolicyId
import com.indigo.mobileobservatory.iris.capability.IrisPolicyReference
import com.indigo.mobileobservatory.iris.capability.IrisResolvedComputationResource
import com.indigo.mobileobservatory.iris.capability.IrisResourceId
import com.indigo.mobileobservatory.iris.capability.IrisResourceRef
import com.indigo.mobileobservatory.iris.capability.IrisResultBasis
import com.indigo.mobileobservatory.iris.capability.IrisSurface
import com.indigo.mobileobservatory.iris.capability.IrisValue
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RustComputationExecutorTest {
    private val context = IrisCallContext(
        surface = IrisSurface.ANDROID_HOST,
        authority = IrisAuthority.HOST,
        scopeKey = "host-scope",
        sessionRevision = 1,
        requestId = "test-request",
    )
    private val version = IrisCapabilityVersion(1, 0)

    private fun scaleGraph() = IrisComputationGraph(
        graphId = "plan.exposure",
        nodes = listOf(
            IrisComputationNode(
                nodeId = "total",
                computationId = IrisComputationId("core.quantity.scale"),
                version = version,
                parameters = mapOf(
                    "factor" to IrisPlanArgument.Parameter("count"),
                    "value" to IrisPlanArgument.Parameter("each"),
                    "outputUnit" to IrisPlanArgument.Literal(IrisValue.Text("s")),
                ),
            )
        ),
        outputNodeId = "total",
    )

    private fun record(vararg fields: Pair<String, IrisValue>) = IrisValue.Record(mapOf(*fields))

    @Test
    fun planRunsThroughDispatcherIntoRustAndReturnsEvidence() = runBlocking {
        val dispatcher = IrisCapabilityDispatcher(
            modules = emptyList(),
            nowMillis = { 2_000L },
            planExecutor = RustObservatoryComputationExecutor(nowMillis = { 5_000L }),
        )
        val invocation = IrisComputePlanInvocation(
            graph = scaleGraph(),
            parameters = record(
                "count" to IrisValue.Quantity(3.0, "frames"),
                "each" to IrisValue.Quantity(90_000.0, "ms"),
            ),
            budget = IrisComputeBudget(maxInputItems = 20, maxOperations = 10),
        )
        val outcome = dispatcher.compute(IrisComputeRequest(IrisComputeInvocation.Plan(invocation)), context)
        val completed = (outcome as IrisOutcome.Success).value as IrisComputeResult.Completed
        assertEquals("total", completed.outputNodeId)
        val total = completed.value.fields.getValue("result") as IrisValue.Quantity
        assertEquals(270.0, total.value, 1e-12)
        assertEquals("s", total.unit)
        assertEquals(IrisResultBasis.DERIVED, completed.evidence.basis)
        assertEquals("rust.observatory_domain.computation", completed.evidence.source)
        assertEquals(version, completed.evidence.sourceVersion)
        assertEquals(5_000L, completed.evidence.sampledAtEpochMs)
        assertTrue(completed.evidence.inputRevisions.isEmpty())
    }

    @Test
    fun resourceResolverCarriesRevisionsAndConflictsAreRejectedBeforeExecution() = runBlocking {
        val resource = IrisResourceId("sim.duration")
        var resolveCalls = 0
        val resolver = IrisComputationResourceResolver { _, reference ->
            resolveCalls += 1
            if (reference.resourceId == resource) {
                IrisResolvedComputationResource(IrisValue.Quantity(90_000.0, "ms"), revision = 4)
            } else null
        }
        val executor = RustObservatoryComputationExecutor(resourceResolver = resolver, nowMillis = { 9_000L })
        val graph = IrisComputationGraph(
            graphId = "plan.convert",
            nodes = listOf(
                IrisComputationNode(
                    nodeId = "converted",
                    computationId = IrisComputationId("core.quantity.convert"),
                    version = version,
                    parameters = mapOf(
                        "value" to IrisPlanArgument.Resource("duration"),
                        "unit" to IrisPlanArgument.Literal(IrisValue.Text("s")),
                    ),
                )
            ),
            outputNodeId = "converted",
        )
        val plan = IrisComputePlanInvocation(
            graph = graph,
            parameters = IrisValue.Record(emptyMap()),
            resources = mapOf("duration" to IrisResourceRef(resource, expectedRevision = 4)),
        )
        val completed = (executor.execute(context, plan) as IrisOutcome.Success).value as IrisComputeResult.Completed
        val result = completed.value.fields.getValue("result") as IrisValue.Quantity
        assertEquals(90.0, result.value, 1e-12)
        assertEquals(mapOf(resource to 4L), completed.evidence.inputRevisions)
        assertEquals(1, resolveCalls)

        val conflict = executor.execute(
            context,
            plan.copy(resources = mapOf("duration" to IrisResourceRef(resource, expectedRevision = 3))),
        )
        val failure = conflict as IrisOutcome.Failure
        assertEquals(IrisCapabilityErrorCode.CONFLICT, failure.error.code)
        assertEquals("duration", failure.error.field)
        assertEquals(2, resolveCalls)
    }

    private fun quantity(value: Double, unit: String, uncertainty: Double? = null) =
        IrisValue.Quantity(value, unit, uncertainty)

    private fun flatMeasurement(center: Double = 100.0, edge: Double = 80.0, corner: Double = 60.0) =
        IrisValue.Record(mapOf(
            "sourceKind" to IrisValue.Text("MASTER_FLAT"),
            "metadataComplete" to IrisValue.Flag(true),
            "width" to quantity(10.0, "count"),
            "height" to quantity(10.0, "count"),
            "pixelCount" to quantity(100.0, "count"),
            "min" to quantity(corner, "adu"),
            "mean" to quantity(edge, "adu"),
            "max" to quantity(center, "adu"),
            "centerMedian" to quantity(center, "adu"),
            "leftRatio" to quantity(edge, "%"),
            "rightRatio" to quantity(edge, "%"),
            "topRatio" to quantity(edge, "%"),
            "bottomRatio" to quantity(edge, "%"),
            "edgesMeanRatio" to quantity(edge, "%"),
            "edgeMinimumRatio" to quantity(edge, "%"),
            "topLeftRatio" to quantity(corner, "%"),
            "topRightRatio" to quantity(corner, "%"),
            "bottomLeftRatio" to quantity(corner, "%"),
            "bottomRightRatio" to quantity(corner, "%"),
            "cornersMeanRatio" to quantity(corner, "%"),
            "cornerMinimumRatio" to quantity(corner, "%"),
            "saturationKnown" to IrisValue.Flag(true),
            "saturatedFraction" to quantity(0.5, "%"),
            "lowClipKnown" to IrisValue.Flag(true),
            "lowClippedFraction" to quantity(0.0, "%"),
        ))

    private fun flatPolicyInvocation(
        policy: IrisPolicyReference? = IrisPolicyReference(
            IrisPolicyCatalog.FLAT_ILLUMINATION_V1.id,
            IrisPolicyCatalog.FLAT_ILLUMINATION_V1.version,
            IrisPolicyCatalog.FLAT_ILLUMINATION_V1.source,
        ),
        measurement: IrisValue.Record = flatMeasurement(),
    ) = IrisComputePlanInvocation(
        graph = IrisComputationGraph(
            graphId = "plan.flat-policy",
            nodes = listOf(
                IrisComputationNode(
                    nodeId = "policy",
                    computationId = IrisPolicyCatalog.FLAT_ILLUMINATION_V1.computationId,
                    version = version,
                    parameters = mapOf(
                        "measurement" to IrisPlanArgument.Literal(measurement),
                        "standardId" to IrisPlanArgument.Literal(
                            IrisValue.Text(IrisPolicyCatalog.FLAT_ILLUMINATION_V1.standardId)
                        ),
                        "standardVersion" to IrisPlanArgument.Literal(
                            IrisValue.Quantity(IrisPolicyCatalog.FLAT_ILLUMINATION_V1.version.major.toDouble(), "count")
                        ),
                    ),
                )
            ),
            outputNodeId = "policy",
        ),
        parameters = IrisValue.Record(emptyMap()),
        policy = policy,
    )

    @Test
    fun registeredPolicyPlanReturnsEvidenceAndRejectsUnregisteredThresholds() = runBlocking {
        val executor = RustObservatoryComputationExecutor(nowMillis = { 7_000L })
        val completed = (executor.execute(context, flatPolicyInvocation()) as IrisOutcome.Success)
            .value as IrisComputeResult.Completed
        assertEquals("PASS", (completed.value.fields.getValue("verdict") as IrisValue.Text).value)
        assertEquals(IrisResultBasis.POLICY_VERDICT, completed.evidence.basis)
        assertEquals(
            IrisPolicyEvidence(
                IrisPolicyCatalog.FLAT_ILLUMINATION_V1.id,
                IrisPolicyCatalog.FLAT_ILLUMINATION_V1.version,
                IrisPolicyCatalog.FLAT_ILLUMINATION_V1.source,
            ),
            completed.evidence.policy,
        )

        val failed = (executor.execute(
            context,
            flatPolicyInvocation(measurement = flatMeasurement(edge = 60.0, corner = 40.0)),
        ) as IrisOutcome.Success).value as IrisComputeResult.Completed
        assertEquals("FAIL", (failed.value.fields.getValue("verdict") as IrisValue.Text).value)

        val missingReference = executor.execute(context, flatPolicyInvocation(policy = null)) as IrisOutcome.Failure
        assertEquals(IrisCapabilityErrorCode.MISSING_EVIDENCE, missingReference.error.code)
        assertEquals("iris.computation.policy_reference_missing", missingReference.error.messageKey)

        val missingSource = executor.execute(
            context,
            flatPolicyInvocation(policy = flatPolicyInvocation().policy!!.copy(source = null)),
        ) as IrisOutcome.Failure
        assertEquals(IrisCapabilityErrorCode.MISSING_EVIDENCE, missingSource.error.code)
        assertEquals("iris.computation.policy_source_missing", missingSource.error.messageKey)

        val unknown = executor.execute(
            context,
            flatPolicyInvocation(
                policy = IrisPolicyReference(IrisPolicyId("flat.user-range"), version, "user-specified"),
            ),
        ) as IrisOutcome.Failure
        assertEquals(IrisCapabilityErrorCode.INVALID_INPUT, unknown.error.code)
        assertEquals("iris.computation.unknown_policy", unknown.error.messageKey)

        val wrongKernel = executor.execute(
            context,
            flatPolicyInvocation().copy(graph = scaleGraph()),
        ) as IrisOutcome.Failure
        assertEquals(IrisCapabilityErrorCode.INVALID_INPUT, wrongKernel.error.code)
        assertEquals("iris.computation.policy_mismatch", wrongKernel.error.messageKey)
    }

    @Test
    fun errorsMapToStableCodesAndBudgetsStopCombinedPlans() = runBlocking {
        val executor = RustObservatoryComputationExecutor()
        val invalid = IrisComputePlanInvocation(
            graph = scaleGraph(),
            parameters = record(
                "count" to IrisValue.Quantity(2.0, "count"),
                "each" to IrisValue.Quantity(10.0, "deg"),
            ),
        )
        val invalidOutcome = executor.execute(context, invalid) as IrisOutcome.Failure
        assertEquals(IrisCapabilityErrorCode.INVALID_INPUT, invalidOutcome.error.code)
        assertEquals("iris.computation.invalid_plan", invalidOutcome.error.messageKey)
        assertFalse(invalidOutcome.error.messageKey.contains("cannot convert"))

        val twoNodes = invalid.graph.copy(
            nodes = listOf(
                invalid.graph.nodes.single().copy(nodeId = "a"),
                invalid.graph.nodes.single().copy(nodeId = "b"),
            ),
            outputNodeId = "b",
        )
        val budgetOutcome = executor.execute(
            context,
            invalid.copy(
                graph = twoNodes,
                parameters = record(
                    "count" to IrisValue.Quantity(2.0, "count"),
                    "each" to IrisValue.Quantity(10.0, "s"),
                ),
                budget = IrisComputeBudget(maxOperations = 1),
            ),
        ) as IrisOutcome.Failure
        assertEquals(IrisCapabilityErrorCode.BUDGET_EXCEEDED, budgetOutcome.error.code)
        assertEquals("iris.computation.budget_exceeded", budgetOutcome.error.messageKey)
    }

    @Test
    fun typedJsonRoundTripCoversAllSharedValueKinds() {
        val value = record(
            "quantity" to IrisValue.Quantity(1.25, "s", 0.05),
            "instant" to IrisValue.Instant(1234L),
            "duration" to IrisValue.Duration(5.5),
            "flag" to IrisValue.Flag(true),
            "text" to IrisValue.Text("观测"),
            "sequence" to IrisValue.Sequence(listOf(IrisValue.Quantity(1.0, "adu"), IrisValue.Quantity(2.0, "adu"))),
        )
        val encoded = IrisComputeValueJson.encode(value)
        assertEquals(value, IrisComputeValueJson.decode(JSONObject(encoded.toString())))
    }
}
