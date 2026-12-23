package com.indigo.mobileobservatory.iris.capability

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IrisPolicyCatalogTest {
    private val flat = IrisPolicyCatalog.FLAT_ILLUMINATION_V1
    private val reference = IrisPolicyReference(flat.id, flat.version, flat.source)

    @Test
    fun registeredStandardResolvesOnlyWithExactVersionAndAuthoritativeSource() {
        assertEquals(flat, IrisPolicyCatalog.resolveRegistered(reference))
        assertNull(IrisPolicyCatalog.resolveRegistered(reference.copy(source = "user-specified")))
        assertNull(IrisPolicyCatalog.resolveRegistered(reference.copy(version = IrisCapabilityVersion(2, 0))))
        assertNull(IrisPolicyCatalog.resolveRegistered(reference.copy(version = null)))

        val json = IrisPolicyCatalog.definitionsJson()
        assertTrue(json.contains("indigo.flat.illumination"))
        assertTrue(json.contains("70.0"))
        assertTrue(json.contains("1.0.0").not())
    }

    @Test
    fun planValidationRequiresRegisteredKernelAndFixedStandardLiterals() {
        fun graph(standardId: String = flat.standardId, version: Double = 1.0) = IrisComputationGraph(
            graphId = "test.flat",
            nodes = listOf(
                IrisComputationNode(
                    nodeId = "policy",
                    computationId = flat.computationId,
                    version = IrisCapabilityVersion(1, 0),
                    parameters = mapOf(
                        "standardId" to IrisPlanArgument.Literal(IrisValue.Text(standardId)),
                        "standardVersion" to IrisPlanArgument.Literal(IrisValue.Quantity(version, "count")),
                    ),
                )
            ),
            outputNodeId = "policy",
        )
        assertTrue(IrisPolicyCatalog.validatePlan(reference, graph()))
        assertFalse(IrisPolicyCatalog.validatePlan(reference, graph(standardId = "other")))
        assertFalse(IrisPolicyCatalog.validatePlan(reference, graph(version = 2.0)))
        val wrongOutput = graph().copy(outputNodeId = "other")
        assertFalse(IrisPolicyCatalog.validatePlan(reference, wrongOutput))
        val wrongKernel = graph().let { current ->
            current.copy(nodes = current.nodes.map { it.copy(computationId = IrisComputationId("core.policy.quantityRange")) })
        }
        assertFalse(IrisPolicyCatalog.validatePlan(reference, wrongKernel))
    }
}
