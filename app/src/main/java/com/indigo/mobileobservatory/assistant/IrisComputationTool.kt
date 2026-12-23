package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.domain.IrisComputeValueJson
import com.indigo.mobileobservatory.domain.RustObservatoryComputationExecutor
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.iris.capability.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Clock

/** Tool adapter for registered Rust computations. No formula or implementation is accepted from the model. */
internal class IrisComputationTool(private val clock: Clock) {
    private val computeMutex = Mutex()
    @Volatile
    private var activeResources: Map<IrisResourceId, IrisResolvedComputationResource> = emptyMap()
    private val dispatcher = IrisCapabilityDispatcher(
        modules = emptyList(),
        nowMillis = clock::millis,
        planExecutor = RustObservatoryComputationExecutor(
            resourceResolver = IrisComputationResourceResolver { _, reference ->
                activeResources[reference.resourceId]
            },
            nowMillis = clock::millis,
        ),
        cacheTtlMillis = 30_000L,
    )

    fun definitions(): List<IrisTool> = listOf(
        IrisTool(
            "list_computations",
            "List registered Rust computation kernels, versioned Host policies, plus typed read-only resource schemas and their model binding names.",
            schema(),
        ),
        IrisTool(
            "compute",
            "Run a read-only computation plan assembled only from registered kernel IDs. Use typed literal, parameter, prior-node or resource bindings; call list_computations for current resource binding names and fields. Read-only resources are live snapshots. Bind a field with {resource: current_draft, field: count}. Missing resources fail without using stale values. A policy verdict requires a complete policy reference. This never changes devices, files or tasks.",
            schema(
                "plan" to objectSchema(
                    mapOf(
                        "outputNodeId" to typeSchema("string", "Node whose registered output is returned."),
                        "nodes" to JSONObject()
                            .put("type", "array")
                            .put("description", "Acyclic nodes from list_computations.")
                            .put("items", objectSchema(
                                mapOf(
                                    "nodeId" to typeSchema("string", "Local unique node ID."),
                                    "kernelId" to typeSchema("string", "Registered kernel ID."),
                                    "version" to typeSchema("integer", "Registered kernel version."),
                                    "inputs" to JSONObject().put("type", "object")
                                        .put("description", "Input bindings: {literal: typed value}, {parameter: name}, {resource: name, field?: name}, or {node: {nodeId, field}}."),
                                ),
                                listOf("nodeId", "kernelId", "version", "inputs"),
                            )),
                    ),
                    listOf("nodes", "outputNodeId"),
                ),
                "parameters" to JSONObject().put("type", "object")
                    .put("description", "Named typed values referenced by parameter bindings."),
                "policy" to objectSchema(
                    mapOf(
                        "id" to typeSchema("string", "Applied quality standard ID."),
                        "major" to typeSchema("integer", "Applied standard major version."),
                        "minor" to typeSchema("integer", "Applied standard minor version; default 0."),
                        "source" to typeSchema("string", "Where the standard and its thresholds came from."),
                    ),
                    listOf("id", "major", "source"),
                ),
                "budget" to objectSchema(
                    mapOf(
                        "maxInputItems" to typeSchema("integer", "Maximum typed input leaves."),
                        "maxOperations" to typeSchema("integer", "Maximum declared kernel operations."),
                        "maxMemoryBytes" to typeSchema("integer", "Maximum estimated working bytes."),
                        "maxDurationMillis" to typeSchema("integer", "Maximum execution time in milliseconds."),
                    ),
                ),
                required = listOf("plan", "parameters"),
            ),
        ),
    )

    fun registry(): IrisToolResult = try {
        val entries = callObservatoryDomain("computation.registry", JSONObject()) ?: JSONArray()
        val bindings = JSONObject().apply {
            IrisObservatoryResourceModule.bindingAliases.forEach { (name, id) -> put(name, id.value) }
        }
        IrisToolResult(
            JSONObject()
                .put("kernels", entries)
                .put("resources", JSONArray(IrisObservatoryResourceModule.definitionsJson()))
                .put("policies", JSONArray(IrisPolicyCatalog.definitionsJson()))
                .put("resource_bindings", bindings)
        )
    } catch (_: IllegalStateException) {
        error("Rust computation engine is unavailable.")
    } catch (_: IllegalArgumentException) {
        error("Rust computation registry could not be read.")
    }

    suspend fun execute(
        arguments: JSONObject,
        previousDraft: IrisDraft?,
        liveResources: Map<IrisResourceId, IrisResolvedComputationResource> = emptyMap(),
    ): IrisToolResult = try {
        executeChecked(arguments, previousDraft, liveResources)
    } catch (_: JSONException) {
        invalidArguments()
    } catch (_: IllegalArgumentException) {
        invalidArguments()
    }

    private suspend fun executeChecked(
        arguments: JSONObject,
        previousDraft: IrisDraft?,
        liveResources: Map<IrisResourceId, IrisResolvedComputationResource>,
    ): IrisToolResult {
        val planObject = arguments.getJSONObject("plan")
        val parameterObject = arguments.getJSONObject("parameters")
        require(planObject.keys().asSequence().all { it == "nodes" || it == "outputNodeId" }) { "Unknown plan field." }
        val graph = IrisComputationGraph(
            graphId = "model-plan",
            nodes = decodeNodes(planObject.getJSONArray("nodes")),
            outputNodeId = planObject.getString("outputNodeId"),
        )
        val requestedResources = graph.nodes
            .flatMap { node -> node.parameters.values.filterIsInstance<IrisPlanArgument.Resource>() }
            .mapTo(linkedSetOf()) { it.input }
        val parameters = IrisValue.Record(
            parameterObject.keys().asSequence().associateWith { name ->
                IrisComputeValueJson.decode(parameterObject.getJSONObject(name))
            }
        )
        val policy = arguments.optJSONObject("policy")?.let { raw ->
            require(raw.keys().asSequence().all { it in setOf("id", "major", "minor", "source") }) { "Unknown policy field." }
            val major = raw.getInt("major")
            val minor = raw.optInt("minor", 0)
            require(major > 0 && minor >= 0) { "Policy version must be positive." }
            IrisPolicyReference(
                id = IrisPolicyId(raw.getString("id")),
                version = IrisCapabilityVersion(major, minor),
                source = raw.getString("source"),
            )
        }
        val budget = arguments.optJSONObject("budget")?.let { raw ->
            require(raw.keys().asSequence().all { it in setOf("maxInputItems", "maxOperations", "maxMemoryBytes", "maxDurationMillis") }) {
                "Unknown budget field."
            }
            val defaults = IrisComputeBudget()
            IrisComputeBudget(
                maxInputItems = raw.optInt("maxInputItems", defaults.maxInputItems),
                maxOperations = raw.optInt("maxOperations", defaults.maxOperations),
                maxMemoryBytes = raw.optLong("maxMemoryBytes", defaults.maxMemoryBytes),
                maxDurationMillis = raw.optLong("maxDurationMillis", defaults.maxDurationMillis),
            ).also {
                require(it.maxInputItems > 0 && it.maxOperations > 0 && it.maxMemoryBytes > 0 && it.maxDurationMillis > 0) {
                    "Computation budget must be positive."
                }
            }
        }
        if (policy != null) {
            if (IrisPolicyCatalog.resolveRegistered(policy) == null) {
                return IrisToolResult(
                    JSONObject()
                        .put("error", "iris.computation.unknown_policy")
                        .put("error_code", IrisCapabilityErrorCode.INVALID_INPUT.name)
                        .put("field", "policy")
                )
            }
            if (!IrisPolicyCatalog.validatePlan(policy, graph)) {
                return IrisToolResult(
                    JSONObject()
                        .put("error", "iris.computation.policy_mismatch")
                        .put("error_code", IrisCapabilityErrorCode.INVALID_INPUT.name)
                        .put("field", "plan.outputNodeId")
                )
            }
        }
        val snapshotsByName = linkedMapOf<String, IrisResolvedComputationResource>()
        if (DRAFT_RESOURCE_NAME in requestedResources && previousDraft != null) {
            val draftValue = draftValue(previousDraft)
            snapshotsByName[DRAFT_RESOURCE_NAME] = IrisResolvedComputationResource(
                value = draftValue,
                revision = irisContentRevision(draftValue),
            )
        }
        for ((name, id) in LIVE_RESOURCE_IDS) {
            if (name in requestedResources) liveResources[id]?.let { snapshotsByName[name] = it }
        }
        val resourceIdsByName = snapshotsByName.keys.associateWith { name ->
            if (name == DRAFT_RESOURCE_NAME) DRAFT_RESOURCE_ID else LIVE_RESOURCE_IDS.getValue(name)
        }
        val resources = resourceIdsByName.mapValues { (name, id) ->
            IrisResourceRef(id, expectedRevision = snapshotsByName.getValue(name).revision)
        }
        val snapshotsById = snapshotsByName.entries.associate { (name, snapshot) -> resourceIdsByName.getValue(name) to snapshot }
        return computeMutex.withLock {
            activeResources = snapshotsById
            val now = clock.millis().coerceAtLeast(0L)
            val context = IrisCallContext(
                surface = IrisSurface.ANDROID_HOST,
                authority = IrisAuthority.HOST,
                scopeKey = "android-host-tool",
                sessionRevision = now,
                requestId = "iris-compute-$now",
            )
            val outcome = dispatcher.compute(
                IrisComputeRequest(
                    invocation = IrisComputeInvocation.Plan(
                        IrisComputePlanInvocation(
                            graph = graph,
                            parameters = parameters,
                            resources = resources,
                            policy = policy,
                            budget = budget,
                        )
                    )
                ),
                context,
            )
            when (outcome) {
                is IrisOutcome.Failure -> IrisToolResult(
                    JSONObject()
                        .put("error", outcome.error.messageKey)
                        .put("error_code", outcome.error.code.name)
                        .apply { outcome.error.field?.let { put("field", it) } }
                )
                is IrisOutcome.Success -> when (val result = outcome.value) {
                    is IrisComputeResult.Accepted -> IrisToolResult(
                        JSONObject().put("error", "iris.computation.async_plan_unavailable").put("error_code", IrisCapabilityErrorCode.UNAVAILABLE.name)
                    )
                    is IrisComputeResult.Completed -> IrisToolResult(encodeCompleted(result))
                }
            }
        }
    }

    private fun encodeCompleted(result: IrisComputeResult.Completed): JSONObject {
        val evidence = result.evidence
        val output = JSONObject()
            .put("value", IrisComputeValueJson.encode(result.value))
            .put("basis", when (evidence.basis) {
                IrisResultBasis.MEASURED -> "measured"
                IrisResultBasis.DERIVED -> "derived"
                IrisResultBasis.MODEL_ESTIMATE -> "modelEstimate"
                IrisResultBasis.SCENARIO -> "scenario"
                IrisResultBasis.POLICY_VERDICT -> "policyVerdict"
            })
            .put("source", evidence.source)
            .put("sampled_at_epoch_ms", evidence.sampledAtEpochMs)
        result.outputNodeId?.let { output.put("output_node_id", it) }
        evidence.sourceVersion?.let { output.put("source_version", it.toString()) }
        evidence.policy?.let { policy ->
            output.put(
                "policy",
                JSONObject()
                    .put("id", policy.id.value)
                    .put("version", policy.version.toString())
                    .put("source", policy.source)
            )
        }
        if (evidence.inputRevisions.isNotEmpty()) {
            output.put(
                "input_revisions",
                JSONObject().apply { evidence.inputRevisions.forEach { (id, revision) -> put(id.value, revision) } }
            )
        }
        if (evidence.assumptions.isNotEmpty()) output.put("assumptions", JSONArray(evidence.assumptions))
        if (evidence.limitations.isNotEmpty()) output.put("limitations", JSONArray(evidence.limitations))
        return output
    }

    private fun decodeNodes(nodes: JSONArray): List<IrisComputationNode> {
        require(nodes.length() in 1..128) { "Computation plan must contain 1 to 128 nodes." }
        return (0 until nodes.length()).map { index ->
            val node = nodes.getJSONObject(index)
            require(node.keys().asSequence().all { it in setOf("nodeId", "kernelId", "version", "inputs") }) { "Unknown node field." }
            val version = node.getInt("version")
            require(version > 0) { "Kernel version must be positive." }
            val inputs = node.getJSONObject("inputs")
            val parameters = inputs.keys().asSequence().associateWith { name ->
                decodeBinding(inputs.getJSONObject(name))
            }
            IrisComputationNode(
                nodeId = node.getString("nodeId"),
                computationId = IrisComputationId(node.getString("kernelId")),
                version = IrisCapabilityVersion(version, 0),
                parameters = parameters,
            )
        }
    }

    private fun decodeBinding(binding: JSONObject): IrisPlanArgument {
        require(binding.keys().asSequence().all { it in setOf("literal", "parameter", "resource", "node", "field") }) { "Unknown binding field." }
        val keys = binding.keys().asSequence().filter {
            it == "literal" || it == "parameter" || it == "resource" || it == "node"
        }.toList()
        require(keys.size == 1) { "Each computation input must contain exactly one binding type." }
        require(!binding.has("field") || keys.single() == "resource") { "Only resource bindings accept a field." }
        return when (keys.single()) {
            "literal" -> IrisPlanArgument.Literal(IrisComputeValueJson.decode(binding.getJSONObject("literal")))
            "parameter" -> IrisPlanArgument.Parameter(binding.getString("parameter"))
            "resource" -> {
                val name = binding.getString("resource")
                require(name.isNotBlank()) { "Resource name is blank." }
                val field = if (binding.has("field")) {
                    binding.getString("field").also { require(it.isNotBlank()) { "Resource field is blank." } }
                } else null
                IrisPlanArgument.Resource(name, field)
            }
            "node" -> {
                val source = binding.getJSONObject("node")
                require(source.keys().asSequence().all { it == "nodeId" || it == "field" }) { "Unknown node binding field." }
                IrisPlanArgument.Previous(source.getString("nodeId"), source.getString("field"))
            }
            else -> error("Unsupported computation binding.")
        }
    }

    private fun draftValue(draft: IrisDraft): IrisValue.Record = IrisValue.Record(
        mapOf(
            "count" to IrisValue.Quantity(draft.count.toDouble(), "count"),
            "exposure_seconds" to IrisValue.Quantity(draft.exposureSeconds, "s"),
            "total_seconds" to IrisValue.Quantity(draft.totalSeconds, "s"),
        )
    )

    private fun invalidArguments(): IrisToolResult = IrisToolResult(
        JSONObject()
            .put("error", "iris.computation.invalid_arguments")
            .put("error_code", IrisCapabilityErrorCode.INVALID_INPUT.name)
    )

    private fun schema(vararg fields: Pair<String, JSONObject>, required: List<String> = emptyList()): JSONObject =
        objectSchema(fields.toMap(), required)

    private fun objectSchema(properties: Map<String, JSONObject>, required: List<String> = emptyList()): JSONObject {
        val objectProperties = JSONObject()
        properties.forEach { (name, schema) -> objectProperties.put(name, schema) }
        return JSONObject()
            .put("type", "object")
            .put("properties", objectProperties)
            .put("required", JSONArray(required))
            .put("additionalProperties", false)
    }

    private fun typeSchema(type: String, description: String): JSONObject =
        JSONObject().put("type", type).put("description", description)

    private companion object {
        val DRAFT_RESOURCE_NAME = IrisObservatoryResourceModule.CURRENT_DRAFT_BINDING
        val DRAFT_RESOURCE_ID = IrisObservatoryResourceIds.CURRENT_DRAFT
        val LIVE_RESOURCE_IDS = IrisObservatoryResourceModule.bindingAliases.filterKeys { it != DRAFT_RESOURCE_NAME }
    }
}
