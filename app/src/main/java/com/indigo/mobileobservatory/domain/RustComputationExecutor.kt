package com.indigo.mobileobservatory.domain

import com.indigo.mobileobservatory.iris.capability.IrisCallContext
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityError
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityErrorCode
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityVersion
import com.indigo.mobileobservatory.iris.capability.IrisComputePlanInvocation
import com.indigo.mobileobservatory.iris.capability.IrisComputeResult
import com.indigo.mobileobservatory.iris.capability.IrisComputationPlanExecutor
import com.indigo.mobileobservatory.iris.capability.IrisComputationResourceResolver
import com.indigo.mobileobservatory.iris.capability.IrisEvidence
import com.indigo.mobileobservatory.iris.capability.IrisOutcome
import com.indigo.mobileobservatory.iris.capability.IrisPlanArgument
import com.indigo.mobileobservatory.iris.capability.IrisPolicyCatalog
import com.indigo.mobileobservatory.iris.capability.IrisPolicyEvidence
import com.indigo.mobileobservatory.iris.capability.IrisResultBasis
import com.indigo.mobileobservatory.iris.capability.IrisValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Converts shared typed values to the stable JSON boundary of the Rust computation engine. */
internal object IrisComputeValueJson {
    fun encode(value: IrisValue): JSONObject = JSONObject().apply {
        when (value) {
            is IrisValue.Quantity -> {
                put("kind", "quantity")
                put("value", value.value)
                put("unit", value.unit)
                value.uncertainty?.let { put("uncertainty", it) }
            }
            is IrisValue.Instant -> {
                put("kind", "instant")
                put("epochMillis", value.epochMillis)
                put("timeScale", value.timeScale)
            }
            is IrisValue.Duration -> {
                put("kind", "duration")
                put("seconds", value.seconds)
            }
            is IrisValue.Flag -> {
                put("kind", "flag")
                put("value", value.value)
            }
            is IrisValue.Text -> {
                put("kind", "text")
                put("value", value.value)
            }
            is IrisValue.Record -> {
                put("kind", "record")
                put("fields", JSONObject().apply {
                    value.fields.forEach { (name, field) -> put(name, encode(field)) }
                })
            }
            is IrisValue.Sequence -> {
                put("kind", "sequence")
                put("values", JSONArray().apply { value.values.forEach { put(encode(it)) } })
            }
        }
    }

    fun decode(value: JSONObject): IrisValue = when (val kind = value.getString("kind")) {
        "quantity" -> IrisValue.Quantity(
            value = value.getDouble("value"),
            unit = value.getString("unit"),
            uncertainty = if (value.has("uncertainty") && !value.isNull("uncertainty")) value.getDouble("uncertainty") else null,
        )
        "instant" -> IrisValue.Instant(value.getLong("epochMillis"), value.optString("timeScale", "UTC"))
        "duration" -> IrisValue.Duration(value.getDouble("seconds"))
        "flag" -> IrisValue.Flag(value.getBoolean("value"))
        "text" -> IrisValue.Text(value.getString("value"))
        "record" -> {
            val fields = value.getJSONObject("fields")
            IrisValue.Record(
                fields.keys().asSequence().associateWith { name -> decode(fields.getJSONObject(name)) }
            )
        }
        "sequence" -> {
            val values = value.getJSONArray("values")
            IrisValue.Sequence((0 until values.length()).map { index -> decode(values.getJSONObject(index)) })
        }
        else -> throw IllegalArgumentException("Unsupported typed computation value $kind")
    }
}

/**
 * Executes registered Rust computation plans and attaches the caller's policy evidence.
 * Device state and task writes stay outside this executor.
 */
internal class RustObservatoryComputationExecutor(
    private val resourceResolver: IrisComputationResourceResolver? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val executeNative: (JSONObject) -> Any? = { input ->
        callObservatoryDomain("computation.execute", input)
    },
) : IrisComputationPlanExecutor {
    override suspend fun execute(
        context: IrisCallContext,
        invocation: IrisComputePlanInvocation,
    ): IrisOutcome<IrisComputeResult> {
        invocation.policy?.let { policy ->
            if (policy.version == null) {
                return failure(IrisCapabilityErrorCode.MISSING_EVIDENCE, "iris.computation.policy_version_missing", "policy.version")
            }
            if (policy.source.isNullOrBlank()) {
                return failure(IrisCapabilityErrorCode.MISSING_EVIDENCE, "iris.computation.policy_source_missing", "policy.source")
            }
            if (IrisPolicyCatalog.resolveRegistered(policy) == null) {
                return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.computation.unknown_policy", "policy")
            }
            if (!IrisPolicyCatalog.validatePlan(policy, invocation.graph)) {
                return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.computation.policy_mismatch", "policy")
            }
        }
        val request = when (val built = buildRequest(context, invocation)) {
            is IrisOutcome.Success -> built.value
            is IrisOutcome.Failure -> return built
        }
        val response = try {
            withContext(Dispatchers.IO) {
                executeNative(request) as? JSONObject
                    ?: return@withContext null
            } ?: return failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.computation.invalid_response")
        } catch (_: LinkageError) {
            return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.computation.library_unavailable")
        } catch (_: IllegalStateException) {
            return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.computation.library_unavailable")
        } catch (error: IllegalArgumentException) {
            val budget = error.message.orEmpty().contains("budget")
            return failure(
                if (budget) IrisCapabilityErrorCode.BUDGET_EXCEEDED else IrisCapabilityErrorCode.INVALID_INPUT,
                if (budget) "iris.computation.budget_exceeded" else "iris.computation.invalid_plan",
            )
        } catch (_: JSONException) {
            return failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.computation.invalid_response")
        }
        return decodeResponse(invocation, response)
    }

    private suspend fun buildRequest(
        context: IrisCallContext,
        invocation: IrisComputePlanInvocation,
    ): IrisOutcome<JSONObject> {
        val nodes = JSONArray()
        try {
            for (node in invocation.graph.nodes) {
                if (node.version.major < 1 || node.version.minor != 0) {
                    return failure(IrisCapabilityErrorCode.UNSUPPORTED_VERSION, "iris.computation.unsupported_kernel_version", node.nodeId)
                }
                val inputs = JSONObject()
                for ((name, argument) in node.parameters) {
                    inputs.put(
                        name,
                        when (argument) {
                            is IrisPlanArgument.Literal -> JSONObject().put("literal", IrisComputeValueJson.encode(argument.value))
                            is IrisPlanArgument.Parameter -> JSONObject().put("parameter", argument.field)
                            is IrisPlanArgument.Resource -> JSONObject().put("resource", argument.input).apply {
                                argument.field?.let { put("field", it) }
                            }
                            is IrisPlanArgument.Previous -> JSONObject().put(
                                "node",
                                JSONObject().put("nodeId", argument.nodeId).put("field", argument.field),
                            )
                        }
                    )
                }
                nodes.put(
                    JSONObject()
                        .put("nodeId", node.nodeId)
                        .put("kernelId", node.computationId.value)
                        .put("version", node.version.major)
                        .put("inputs", inputs)
                )
            }
            val parameters = JSONObject()
            invocation.parameters.fields.forEach { (name, value) -> parameters.put(name, IrisComputeValueJson.encode(value)) }
            val resources = JSONObject()
            for ((name, reference) in invocation.resources) {
                val resolver = resourceResolver
                    ?: return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.computation.resource_resolver_missing", name)
                val resolved = resolver.resolve(context, reference)
                    ?: return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.computation.resource_unavailable", name)
                if (resolved.revision < 0) return failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.computation.invalid_resource_revision", name)
                if (reference.expectedRevision != null && reference.expectedRevision != resolved.revision) {
                    return failure(IrisCapabilityErrorCode.CONFLICT, "iris.computation.resource_revision_conflict", name)
                }
                resources.put(
                    name,
                    JSONObject()
                        .put("revision", resolved.revision)
                        .put("value", IrisComputeValueJson.encode(resolved.value))
                )
            }
            val request = JSONObject()
                .put(
                    "plan",
                    JSONObject()
                        .put("outputNodeId", invocation.graph.outputNodeId)
                        .put("nodes", nodes)
                )
                .put("parameters", parameters)
                .put("resources", resources)
            invocation.budget?.let { budget ->
                request.put(
                    "budget",
                    JSONObject()
                        .put("maxInputItems", budget.maxInputItems)
                        .put("maxOperations", budget.maxOperations)
                        .put("maxMemoryBytes", budget.maxMemoryBytes)
                        .put("maxDurationMillis", budget.maxDurationMillis)
                )
            }
            return IrisOutcome.Success(request)
        } catch (_: JSONException) {
            return failure(IrisCapabilityErrorCode.INVALID_REQUEST, "iris.computation.invalid_request")
        }
    }

    private fun decodeResponse(
        invocation: IrisComputePlanInvocation,
        response: JSONObject,
    ): IrisOutcome<IrisComputeResult> {
        return try {
            val value = IrisComputeValueJson.decode(response.getJSONObject("value")) as? IrisValue.Record
                ?: return failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.computation.output_not_record")
            val basis = when (response.getString("basis")) {
                "measured" -> IrisResultBasis.MEASURED
                "derived" -> IrisResultBasis.DERIVED
                "modelEstimate" -> IrisResultBasis.MODEL_ESTIMATE
                "scenario" -> IrisResultBasis.SCENARIO
                "policyVerdict" -> IrisResultBasis.POLICY_VERDICT
                else -> return failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.computation.unknown_basis")
            }
            val requested = invocation.policy
            if (requested != null && basis != IrisResultBasis.POLICY_VERDICT) {
                return failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.computation.policy_not_applied")
            }
            val policy = if (basis == IrisResultBasis.POLICY_VERDICT) {
                val id = requested?.id ?: return failure(IrisCapabilityErrorCode.MISSING_EVIDENCE, "iris.computation.policy_reference_missing")
                val version = requested.version ?: return failure(IrisCapabilityErrorCode.MISSING_EVIDENCE, "iris.computation.policy_version_missing")
                val source = requested.source?.takeIf { it.isNotBlank() }
                    ?: return failure(IrisCapabilityErrorCode.MISSING_EVIDENCE, "iris.computation.policy_source_missing")
                IrisPolicyEvidence(id, version, source)
            } else null
            val revisionObject = response.optJSONObject("resourceRevisions") ?: JSONObject()
            val revisions = linkedMapOf<com.indigo.mobileobservatory.iris.capability.IrisResourceId, Long>()
            for (name in revisionObject.keys()) {
                val reference = invocation.resources[name]
                    ?: return failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.computation.unknown_resource_revision", name)
                val revision = revisionObject.getLong(name)
                if (revision < 0) return failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.computation.invalid_resource_revision", name)
                revisions[reference.resourceId] = revision
            }
            val sampledAt = nowMillis()
            if (sampledAt < 0) return failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.computation.invalid_clock")
            val outputNodeId = response.optString("outputNodeId").takeIf { it.isNotBlank() }
            IrisOutcome.Success(
                IrisComputeResult.Completed(
                    outputNodeId = outputNodeId,
                    value = value,
                    evidence = IrisEvidence(
                        source = "rust.observatory_domain.computation",
                        sourceVersion = IrisCapabilityVersion(1, 0),
                        basis = basis,
                        sampledAtEpochMs = sampledAt,
                        inputRevisions = revisions,
                        limitations = listOf("Computed by the local Rust computation engine."),
                        policy = policy,
                    ),
                )
            )
        } catch (_: JSONException) {
            failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.computation.invalid_response")
        } catch (_: IllegalArgumentException) {
            failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.computation.invalid_response")
        }
    }

    private fun failure(
        code: IrisCapabilityErrorCode,
        messageKey: String,
        field: String? = null,
    ): IrisOutcome.Failure = IrisOutcome.Failure(IrisCapabilityError(code, messageKey, field))
}
