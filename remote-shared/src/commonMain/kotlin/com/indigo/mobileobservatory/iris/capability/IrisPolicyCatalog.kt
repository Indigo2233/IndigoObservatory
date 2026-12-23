package com.indigo.mobileobservatory.iris.capability

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Versioned Host-owned standards. Model text can select a standard but never replace its thresholds. */
data class IrisPolicyDefinition(
    val id: IrisPolicyId,
    val version: IrisCapabilityVersion,
    val source: String,
    val computationId: IrisComputationId,
    val standardId: String,
    val labelKey: String,
    val descriptionKey: String,
    val thresholds: Map<String, IrisValue.Quantity>,
    val limitations: List<String> = emptyList(),
)

object IrisPolicyCatalog {
    const val BUILTIN_SOURCE = "indigo.builtin.calibration"

    val FLAT_ILLUMINATION_V1 = IrisPolicyDefinition(
        id = IrisPolicyId("indigo.flat.illumination"),
        version = IrisCapabilityVersion(1, 0),
        source = BUILTIN_SOURCE,
        computationId = IrisComputationId("flat.policy.assess"),
        standardId = "indigo.flat.illumination",
        labelKey = "iris.policy.flat-illumination.label",
        descriptionKey = "iris.policy.flat-illumination.description",
        thresholds = linkedMapOf(
            "minimumEdgeRatio" to IrisValue.Quantity(70.0, "%"),
            "minimumCornerRatio" to IrisValue.Quantity(55.0, "%"),
            "minimumRingRatio" to IrisValue.Quantity(75.0, "%"),
            "maximumSaturatedFraction" to IrisValue.Quantity(1.0, "%"),
            "maximumLowClippedFraction" to IrisValue.Quantity(20.0, "%"),
        ),
        limitations = listOf(
            "Describes relative response under the supplied flat-field conditions.",
            "Does not separate vignetting, illumination, dust shadows or focus without calibration evidence.",
            "Missing saturation metadata or incomplete calibration metadata yields an inconclusive verdict.",
        ),
    )

    val all: List<IrisPolicyDefinition> = listOf(FLAT_ILLUMINATION_V1)

    fun find(id: IrisPolicyId, version: IrisCapabilityVersion? = null): IrisPolicyDefinition? =
        all.firstOrNull { definition ->
            definition.id == id && (version == null || definition.version == version)
        }

    /** A verdict request must name a registered standard, version and authoritative source. */
    fun resolveRegistered(reference: IrisPolicyReference): IrisPolicyDefinition? {
        val version = reference.version ?: return null
        val source = reference.source?.takeIf(String::isNotBlank) ?: return null
        return all.firstOrNull { definition ->
            definition.id == reference.id &&
                definition.version == version &&
                definition.source == source
        }
    }

    /**
     * A registered policy must be produced by its registered Rust kernel and fixed
     * standard literals. Arbitrary threshold parameters cannot carry its identity.
     */
    fun validatePlan(reference: IrisPolicyReference, graph: IrisComputationGraph): Boolean {
        val definition = resolveRegistered(reference) ?: return false
        val output = graph.nodes.firstOrNull { it.nodeId == graph.outputNodeId } ?: return false
        if (output.computationId != definition.computationId) return false
        val standardId = output.parameters["standardId"] as? IrisPlanArgument.Literal
        val standardVersion = output.parameters["standardVersion"] as? IrisPlanArgument.Literal
        val idText = (standardId?.value as? IrisValue.Text)?.value == definition.standardId
        val versionQuantity = standardVersion?.value as? IrisValue.Quantity
        val versionMatches = versionQuantity != null &&
            versionQuantity.unit == "count" &&
            versionQuantity.value == definition.version.major.toDouble()
        return idText && versionMatches
    }

    fun definitionsJson(): String = buildJsonArray {
        all.forEach { definition -> add(definition.toJson()) }
    }.toString()

    private fun IrisPolicyDefinition.toJson(): JsonObject = buildJsonObject {
        put("id", id.value)
        put("version", version.toString())
        put("source", source)
        put("computationId", computationId.value)
        put("standardId", standardId)
        put("labelKey", labelKey)
        put("descriptionKey", descriptionKey)
        put("thresholds", buildJsonObject {
            thresholds.forEach { (name, value) -> put(name, value.value) }
        })
        put("thresholdUnits", buildJsonObject {
            thresholds.forEach { (name, value) -> put(name, value.unit) }
        })
        put("limitations", JsonArray(limitations.map { kotlinx.serialization.json.JsonPrimitive(it) }))
    }
}
