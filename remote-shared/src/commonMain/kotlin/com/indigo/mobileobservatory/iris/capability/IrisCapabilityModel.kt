package com.indigo.mobileobservatory.iris.capability

data class IrisModuleId(val value: String)
data class IrisFeatureId(val value: String)
data class IrisResourceId(val value: String)
data class IrisActionId(val value: String)
data class IrisComputationId(val value: String)
data class IrisPolicyId(val value: String)

data class IrisCapabilityVersion(val major: Int, val minor: Int = 0) {
    override fun toString(): String = "$major.$minor"
}

enum class IrisSurface {
    ANDROID_HOST,
    ANDROID_REMOTE,
    WEB_REMOTE,
    PUBLIC_LIVE,
}

enum class IrisAccessLevel {
    PUBLIC,
    CONTROL,
    HOST,
}

enum class IrisAuthority(val maximumAccess: IrisAccessLevel) {
    HOST(IrisAccessLevel.HOST),
    CONTROLLER(IrisAccessLevel.CONTROL),
    VIEWER(IrisAccessLevel.PUBLIC),
    LIVE_VIEWER(IrisAccessLevel.PUBLIC),
}

fun IrisAuthority.allows(required: IrisAccessLevel): Boolean =
    maximumAccess.ordinal >= required.ordinal

sealed interface IrisTypeSpec {
    data object Any : IrisTypeSpec
    data object AnyQuantity : IrisTypeSpec

    data class Quantity(
        val dimension: String,
        val allowedUnits: Set<String>,
        val preferredUnit: String,
    ) : IrisTypeSpec

    data class Instant(val timeScale: String = "UTC") : IrisTypeSpec
    data object Duration : IrisTypeSpec
    data object Flag : IrisTypeSpec
    data class Text(
        val maxLength: Int,
        val allowedValues: Set<String> = emptySet(),
    ) : IrisTypeSpec

    data class Record(val fields: List<IrisFieldSpec>) : IrisTypeSpec
    data class SequenceOf(val element: IrisTypeSpec, val maxItems: Int) : IrisTypeSpec
}

data class IrisFieldSpec(
    val name: String,
    val type: IrisTypeSpec,
    val required: Boolean = true,
    val disclosure: IrisAccessLevel = IrisAccessLevel.PUBLIC,
)

sealed interface IrisValue {
    data class Quantity(
        val value: Double,
        val unit: String,
        val uncertainty: Double? = null,
    ) : IrisValue

    data class Instant(val epochMillis: Long, val timeScale: String = "UTC") : IrisValue
    data class Duration(val seconds: Double) : IrisValue
    data class Flag(val value: Boolean) : IrisValue
    data class Text(val value: String) : IrisValue
    data class Record(val fields: Map<String, IrisValue>) : IrisValue
    data class Sequence(val values: List<IrisValue>) : IrisValue
}

enum class IrisResultBasis {
    MEASURED,
    DERIVED,
    MODEL_ESTIMATE,
    SCENARIO,
    POLICY_VERDICT,
}

data class IrisPolicyEvidence(
    val id: IrisPolicyId,
    val version: IrisCapabilityVersion,
    val source: String,
)

data class IrisEvidence(
    val source: String,
    val sourceVersion: IrisCapabilityVersion? = null,
    val basis: IrisResultBasis,
    val sampledAtEpochMs: Long,
    val inputRevisions: Map<IrisResourceId, Long> = emptyMap(),
    val assumptions: List<String> = emptyList(),
    val limitations: List<String> = emptyList(),
    val policy: IrisPolicyEvidence? = null,
)

enum class IrisComputationKind {
    ATOM_KERNEL,
    COMPOSITE_METHOD,
}

data class IrisResourceRequirement(
    val name: String,
    val resourceId: IrisResourceId,
    val required: Boolean = true,
)

data class IrisComputeBudget(
    val maxInputItems: Int = 1_000,
    val maxOperations: Int = 10_000,
    val maxMemoryBytes: Long = 16L * 1024 * 1024,
    val maxDurationMillis: Long = 1_000,
)

sealed interface IrisPlanArgument {
    data class Parameter(val field: String) : IrisPlanArgument
    data class Resource(val input: String, val field: String? = null) : IrisPlanArgument
    data class Previous(val nodeId: String, val field: String) : IrisPlanArgument
    data class Literal(val value: IrisValue) : IrisPlanArgument
}

data class IrisComputationNode(
    val nodeId: String,
    val computationId: IrisComputationId,
    val version: IrisCapabilityVersion,
    val parameters: Map<String, IrisPlanArgument> = emptyMap(),
)

data class IrisComputationGraph(
    val graphId: String,
    val nodes: List<IrisComputationNode>,
    val outputNodeId: String,
)

enum class IrisConfirmationRequirement {
    NONE,
    USER_CONFIRMATION,
    DEDICATED_FLOW,
}

enum class IrisActionRisk {
    REVERSIBLE,
    DEVICE_MOTION,
    DESTRUCTIVE,
}

data class IrisFeatureDescriptor(
    val id: IrisFeatureId,
    val version: IrisCapabilityVersion,
    val labelKey: String,
    val descriptionKey: String,
    val surfaces: Set<IrisSurface>,
    val minimumAccess: IrisAccessLevel = IrisAccessLevel.PUBLIC,
    val parent: IrisFeatureId? = null,
    val resourceIds: Set<IrisResourceId> = emptySet(),
    val actionIds: Set<IrisActionId> = emptySet(),
    val computationIds: Set<IrisComputationId> = emptySet(),
)

data class IrisResourceDescriptor(
    val id: IrisResourceId,
    val version: IrisCapabilityVersion,
    val labelKey: String,
    val descriptionKey: String,
    val surfaces: Set<IrisSurface>,
    val minimumAccess: IrisAccessLevel,
    val sourceKey: String,
    val type: IrisTypeSpec,
    val validityMillis: Long? = null,
)

data class IrisActionDescriptor(
    val id: IrisActionId,
    val version: IrisCapabilityVersion,
    val labelKey: String,
    val descriptionKey: String,
    val surfaces: Set<IrisSurface>,
    val minimumAccess: IrisAccessLevel,
    val targetResourceId: IrisResourceId,
    val inputType: IrisTypeSpec,
    val resultType: IrisTypeSpec,
    val confirmation: IrisConfirmationRequirement,
    val risk: IrisActionRisk,
    val impactKeys: List<String>,
    val canRunAsynchronously: Boolean = false,
)

data class IrisComputationDescriptor(
    val id: IrisComputationId,
    val version: IrisCapabilityVersion,
    val labelKey: String,
    val descriptionKey: String,
    val surfaces: Set<IrisSurface>,
    val minimumAccess: IrisAccessLevel,
    val sourceKey: String,
    val kind: IrisComputationKind,
    val inputType: IrisTypeSpec,
    val resourceInputs: List<IrisResourceRequirement> = emptyList(),
    val outputType: IrisTypeSpec.Record,
    val assumptions: List<String> = emptyList(),
    val budget: IrisComputeBudget = IrisComputeBudget(),
    val canRunAsynchronously: Boolean = false,
    val policyAllowed: Boolean = false,
    val graph: IrisComputationGraph? = null,
)

