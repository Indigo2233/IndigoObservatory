package com.indigo.mobileobservatory.iris.capability

enum class IrisCapabilityErrorCode {
    INVALID_REQUEST,
    UNKNOWN_CAPABILITY,
    UNSUPPORTED_VERSION,
    UNSUPPORTED_SURFACE,
    PERMISSION_DENIED,
    INVALID_INPUT,
    INVALID_OUTPUT,
    MISSING_EVIDENCE,
    NOT_READY,
    CONFLICT,
    EXPIRED,
    CANCELLED,
    BUDGET_EXCEEDED,
    UNAVAILABLE,
    NOT_FOUND,
}

data class IrisCapabilityError(
    val code: IrisCapabilityErrorCode,
    val messageKey: String,
    val field: String? = null,
    val retryable: Boolean = false,
)

sealed interface IrisOutcome<out T> {
    data class Success<T>(val value: T) : IrisOutcome<T>
    data class Failure(val error: IrisCapabilityError) : IrisOutcome<Nothing>
}

enum class IrisCapabilityKind {
    FEATURE,
    RESOURCE,
    ACTION,
    COMPUTATION,
}

data class IrisCallContext(
    val surface: IrisSurface,
    val authority: IrisAuthority,
    val scopeKey: String,
    val sessionRevision: Long,
    val requestId: String,
    val controlGeneration: Long? = null,
)

data class IrisCapabilityCatalog(
    val features: List<IrisFeatureDescriptor>,
    val resources: List<IrisResourceDescriptor>,
    val actions: List<IrisActionDescriptor>,
    val computations: List<IrisComputationDescriptor>,
)

data class IrisDiscoveryQuery(
    val text: String = "",
    val kinds: Set<IrisCapabilityKind> = IrisCapabilityKind.entries.toSet(),
)

data class IrisDiscoveryResult(val catalog: IrisCapabilityCatalog)

data class IrisResourceRef(
    val resourceId: IrisResourceId,
    val objectId: String? = null,
    val expectedRevision: Long? = null,
)

data class IrisReadRequest(
    val resource: IrisResourceRef,
    val fields: Set<String>? = null,
)

enum class IrisResourceValidity {
    VALID,
    STALE,
    PARTIAL,
}

data class IrisReadResult(
    val resourceId: IrisResourceId,
    val revision: Long,
    val sampledAtEpochMs: Long,
    val validity: IrisResourceValidity,
    val value: IrisValue,
    val evidence: IrisEvidence,
)

data class IrisPolicyReference(
    val id: IrisPolicyId,
    val version: IrisCapabilityVersion? = null,
    val source: String? = null,
)

data class IrisComputeMethodInvocation(
    val computationId: IrisComputationId,
    val expectedVersion: IrisCapabilityVersion,
    val parameters: IrisValue.Record,
    val resources: Map<String, IrisResourceRef> = emptyMap(),
    val policy: IrisPolicyReference? = null,
)

data class IrisComputePlanInvocation(
    val graph: IrisComputationGraph,
    val parameters: IrisValue.Record,
    val resources: Map<String, IrisResourceRef> = emptyMap(),
    val policy: IrisPolicyReference? = null,
    val budget: IrisComputeBudget? = null,
)

sealed interface IrisComputeInvocation {
    data class Registered(val method: IrisComputeMethodInvocation) : IrisComputeInvocation
    data class Plan(val plan: IrisComputePlanInvocation) : IrisComputeInvocation
}

data class IrisComputeRequest(
    val invocation: IrisComputeInvocation,
    val jobKey: String? = null,
)

sealed interface IrisComputeResult {
    data class Completed(
        val outputNodeId: String?,
        val value: IrisValue.Record,
        val evidence: IrisEvidence,
    ) : IrisComputeResult

    data class Accepted(val jobId: String) : IrisComputeResult
}

data class IrisImpactPreview(
    val resource: IrisResourceRef,
    val changeKey: String,
    val disclosure: IrisAccessLevel = IrisAccessLevel.PUBLIC,
)

data class IrisPrepareRequest(
    val actionId: IrisActionId,
    val expectedVersion: IrisCapabilityVersion,
    val parameters: IrisValue.Record,
    val resources: Map<String, IrisResourceRef> = emptyMap(),
    val expectedRevision: Long? = null,
)

class IrisConfirmationProof private constructor(private val secret: String) {
    override fun equals(other: Any?): Boolean = other is IrisConfirmationProof && other.secret == secret
    override fun hashCode(): Int = secret.hashCode()
    override fun toString(): String = "IrisConfirmationProof(<redacted>)"

    companion object {
        fun issue(secret: String): IrisConfirmationProof {
            require(secret.isNotBlank()) { "confirmation secret must not be blank" }
            return IrisConfirmationProof(secret)
        }
    }
}

data class IrisPreparedAction(
    val proposalId: String,
    val actionId: IrisActionId,
    val version: IrisCapabilityVersion,
    val parameters: IrisValue.Record,
    val impacts: List<IrisImpactPreview>,
    val confirmation: IrisConfirmationRequirement,
    val confirmationProof: IrisConfirmationProof? = null,
    val expiresAtEpochMs: Long? = null,
)

enum class IrisPreparationIssueCode {
    MISSING,
    OUT_OF_RANGE,
    UNSUPPORTED,
    AMBIGUOUS,
}

data class IrisPreparationIssue(
    val field: String,
    val code: IrisPreparationIssueCode,
    val messageKey: String,
)

sealed interface IrisPrepareResult {
    data class Ready(val proposal: IrisPreparedAction) : IrisPrepareResult
    data class NeedsInput(val issues: List<IrisPreparationIssue>) : IrisPrepareResult
}

data class IrisCommitRequest(
    val actionId: IrisActionId,
    val proposalId: String,
    val expectedVersion: IrisCapabilityVersion,
    val commandId: String,
    val confirmationProof: IrisConfirmationProof? = null,
)

data class IrisActionResult(
    val value: IrisValue,
    val evidence: IrisEvidence,
)

sealed interface IrisCommitResult {
    data class Accepted(val operationId: String, val queuePosition: Int? = null) : IrisCommitResult
    data class Completed(val result: IrisActionResult) : IrisCommitResult
}

enum class IrisObservedKind {
    ACTION,
    COMPUTATION,
}

data class IrisObserveRequest(
    val kind: IrisObservedKind,
    val jobId: String,
    val afterSequence: Long? = null,
)

sealed interface IrisObserveResult {
    data class Running(
        val jobId: String,
        val sequence: Long,
        val progress: Double? = null,
        val statusKey: String? = null,
    ) : IrisObserveResult

    data class Completed(
        val jobId: String,
        val sequence: Long,
        val result: IrisActionResult,
    ) : IrisObserveResult

    data class Failed(
        val jobId: String,
        val sequence: Long,
        val error: IrisCapabilityError,
    ) : IrisObserveResult
}

data class IrisCancelRequest(
    val kind: IrisObservedKind,
    val jobId: String,
)

data class IrisCancelResult(
    val jobId: String,
    val cancelled: Boolean,
)

data class IrisResolvedComputationResource(
    val value: IrisValue,
    val revision: Long,
)

fun interface IrisComputationResourceResolver {
    suspend fun resolve(context: IrisCallContext, reference: IrisResourceRef): IrisResolvedComputationResource?
}

fun interface IrisComputationPlanExecutor {
    suspend fun execute(
        context: IrisCallContext,
        invocation: IrisComputePlanInvocation,
    ): IrisOutcome<IrisComputeResult>
}

interface IrisCapabilityRuntime {
    suspend fun discover(query: IrisDiscoveryQuery, context: IrisCallContext): IrisOutcome<IrisDiscoveryResult>
    suspend fun read(request: IrisReadRequest, context: IrisCallContext): IrisOutcome<IrisReadResult>
    suspend fun compute(request: IrisComputeRequest, context: IrisCallContext): IrisOutcome<IrisComputeResult>
    suspend fun prepare(request: IrisPrepareRequest, context: IrisCallContext): IrisOutcome<IrisPrepareResult>
    suspend fun commit(request: IrisCommitRequest, context: IrisCallContext): IrisOutcome<IrisCommitResult>
    suspend fun observe(request: IrisObserveRequest, context: IrisCallContext): IrisOutcome<IrisObserveResult>
    suspend fun cancel(request: IrisCancelRequest, context: IrisCallContext): IrisOutcome<IrisCancelResult> =
        IrisOutcome.Failure(IrisCapabilityError(
            IrisCapabilityErrorCode.UNAVAILABLE,
            "iris.capability.cancel_handler_missing",
        ))
}

typealias IrisResourceReadHandler =
    suspend (IrisCallContext, IrisReadRequest) -> IrisOutcome<IrisReadResult>
typealias IrisActionPrepareHandler =
    suspend (IrisCallContext, IrisPrepareRequest) -> IrisOutcome<IrisPrepareResult>
typealias IrisActionCommitHandler =
    suspend (IrisCallContext, IrisCommitRequest) -> IrisOutcome<IrisCommitResult>
typealias IrisObserveHandler =
    suspend (IrisCallContext, IrisObserveRequest) -> IrisOutcome<IrisObserveResult>
typealias IrisCancelHandler =
    suspend (IrisCallContext, IrisCancelRequest) -> IrisOutcome<IrisCancelResult>
typealias IrisComputeHandler =
    suspend (IrisCallContext, IrisComputeRequest) -> IrisOutcome<IrisComputeResult>

data class IrisResourceBinding(val read: IrisResourceReadHandler? = null)

data class IrisActionBinding(
    val prepare: IrisActionPrepareHandler? = null,
    val commit: IrisActionCommitHandler? = null,
    val observe: IrisObserveHandler? = null,
    val cancel: IrisCancelHandler? = null,
)

data class IrisComputationBinding(
    val compute: IrisComputeHandler? = null,
    val observe: IrisObserveHandler? = null,
    val cancel: IrisCancelHandler? = null,
)

data class IrisModuleBindings(
    val resources: Map<IrisResourceId, IrisResourceBinding> = emptyMap(),
    val actions: Map<IrisActionId, IrisActionBinding> = emptyMap(),
    val computations: Map<IrisComputationId, IrisComputationBinding> = emptyMap(),
)

data class IrisModuleRegistration(
    val moduleId: IrisModuleId,
    val features: List<IrisFeatureDescriptor> = emptyList(),
    val resources: List<IrisResourceDescriptor> = emptyList(),
    val actions: List<IrisActionDescriptor> = emptyList(),
    val computations: List<IrisComputationDescriptor> = emptyList(),
    val bindings: IrisModuleBindings = IrisModuleBindings(),
)
