package com.indigo.mobileobservatory.iris.capability

/**
 * Shared dispatcher for registered capability handlers. A Host supplies
 * transport, device access, scheduling and Rust computation inside the bindings.
 */
class IrisCapabilityDispatcher(
    modules: List<IrisModuleRegistration>,
    private val nowMillis: () -> Long,
    private val planExecutor: IrisComputationPlanExecutor? = null,
    private val cacheTtlMillis: Long = 0L,
    private val commandRetentionMillis: Long = 10 * 60_000L,
) : IrisCapabilityRuntime {
    init {
        require(cacheTtlMillis >= 0L) { "cacheTtlMillis must not be negative" }
        require(commandRetentionMillis > 0L) { "commandRetentionMillis must be positive" }
    }
    private data class ResourceEntry(val descriptor: IrisResourceDescriptor, val binding: IrisResourceBinding)
    private data class ActionEntry(val descriptor: IrisActionDescriptor, val binding: IrisActionBinding)
    private data class ComputationEntry(val descriptor: IrisComputationDescriptor, val binding: IrisComputationBinding)

    private data class ProposalRecord(
        val callerScope: String,
        val controlGeneration: Long?,
        val actionId: IrisActionId,
        val version: IrisCapabilityVersion,
        val proof: IrisConfirmationProof?,
        val expiresAtEpochMs: Long?,
    )

    private sealed interface JobOwner {
        val callerScope: String
        val controlGeneration: Long?
        val valueType: IrisTypeSpec
        val version: IrisCapabilityVersion

        data class ActionJob(
            override val callerScope: String,
            override val controlGeneration: Long?,
            val actionId: IrisActionId,
            override val valueType: IrisTypeSpec,
            override val version: IrisCapabilityVersion,
        ) : JobOwner

        data class ComputationJob(
            override val callerScope: String,
            override val controlGeneration: Long?,
            val computationId: IrisComputationId,
            override val valueType: IrisTypeSpec,
            override val version: IrisCapabilityVersion,
        ) : JobOwner
    }

    private data class CommandKey(
        val callerScope: String,
        val controlGeneration: Long,
        val commandId: String,
    )
    private data class CommandRecord(
        val actionId: IrisActionId,
        val proposalId: String,
        val version: IrisCapabilityVersion,
        val result: IrisCommitResult,
        val createdAtEpochMs: Long,
    )
    private data class ComputeCacheKey(
        val callerScope: String,
        val surface: IrisSurface,
        val authority: IrisAuthority,
        val invocation: IrisComputeInvocation,
    )
    private data class CachedCompute(
        val result: IrisComputeResult.Completed,
        val storedAtEpochMs: Long,
    )

    private val registeredFeatures = modules.flatMap { it.features }
    private val resourceEntries: Map<IrisResourceId, ResourceEntry>
    private val actionEntries: Map<IrisActionId, ActionEntry>
    private val computationEntries: Map<IrisComputationId, ComputationEntry>
    private val proposals = mutableMapOf<String, ProposalRecord>()
    private val jobs = mutableMapOf<String, JobOwner>()
    private val commands = mutableMapOf<CommandKey, CommandRecord>()
    private val computeCache = mutableMapOf<ComputeCacheKey, CachedCompute>()

    val auditIssues: List<IrisCapabilityIssue> = IrisCapabilityAudit.inspect(modules)

    init {
        require(auditIssues.isEmpty()) {
            "invalid Iris capability registry: " + auditIssues.joinToString("; ") { "${it.code}:${it.capabilityId ?: it.moduleId?.value}" }
        }
        resourceEntries = modules.flatMap { module ->
            module.resources.map { descriptor -> descriptor.id to ResourceEntry(descriptor, module.bindings.resources.getValue(descriptor.id)) }
        }.toMap()
        actionEntries = modules.flatMap { module ->
            module.actions.map { descriptor -> descriptor.id to ActionEntry(descriptor, module.bindings.actions.getValue(descriptor.id)) }
        }.toMap()
        computationEntries = modules.flatMap { module ->
            module.computations.map { descriptor -> descriptor.id to ComputationEntry(descriptor, module.bindings.computations[descriptor.id] ?: IrisComputationBinding()) }
        }.toMap()
    }

    override suspend fun discover(query: IrisDiscoveryQuery, context: IrisCallContext): IrisOutcome<IrisDiscoveryResult> {
        contextError(context)?.let { return IrisOutcome.Failure(it) }
        val needle = query.text.trim()
        fun matches(vararg values: String): Boolean = needle.isEmpty() || values.any { it.contains(needle, ignoreCase = true) }

        val catalog = IrisCapabilityCatalog(
            features = if (IrisCapabilityKind.FEATURE in query.kinds) {
                registeredFeatures.filter { descriptor ->
                    context.surface in descriptor.surfaces && context.authority.allows(descriptor.minimumAccess) &&
                        matches(descriptor.id.value, descriptor.labelKey, descriptor.descriptionKey)
                }.sortedBy { it.id.value }
            } else emptyList(),
            resources = if (IrisCapabilityKind.RESOURCE in query.kinds) {
                resourceEntries.values.map { it.descriptor }.filter { descriptor ->
                    context.surface in descriptor.surfaces && context.authority.allows(descriptor.minimumAccess) &&
                        matches(descriptor.id.value, descriptor.labelKey, descriptor.descriptionKey, descriptor.sourceKey)
                }.sortedBy { it.id.value }
            } else emptyList(),
            actions = if (IrisCapabilityKind.ACTION in query.kinds) {
                actionEntries.values.map { it.descriptor }.filter { descriptor ->
                    context.surface in descriptor.surfaces && context.authority.allows(descriptor.minimumAccess) &&
                        matches(descriptor.id.value, descriptor.labelKey, descriptor.descriptionKey)
                }.sortedBy { it.id.value }
            } else emptyList(),
            computations = if (IrisCapabilityKind.COMPUTATION in query.kinds) {
                computationEntries.values.map { it.descriptor }.filter { descriptor ->
                    context.surface in descriptor.surfaces && context.authority.allows(descriptor.minimumAccess) &&
                        matches(descriptor.id.value, descriptor.labelKey, descriptor.descriptionKey, descriptor.sourceKey)
                }.sortedBy { it.id.value }
            } else emptyList(),
        )
        return IrisOutcome.Success(IrisDiscoveryResult(catalog))
    }

    override suspend fun read(request: IrisReadRequest, context: IrisCallContext): IrisOutcome<IrisReadResult> {
        contextError(context)?.let { return IrisOutcome.Failure(it) }
        val entry = resourceEntries[request.resource.resourceId]
            ?: return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_resource", "resource")
        accessError(entry.descriptor.surfaces, entry.descriptor.minimumAccess, context)?.let { return IrisOutcome.Failure(it) }
        if (request.resource.expectedRevision != null && request.resource.expectedRevision < 0) {
            return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.invalid_revision", "expectedRevision")
        }
        val recordType = entry.descriptor.type as? IrisTypeSpec.Record
        if (request.fields != null) {
            if (request.fields.isEmpty() || recordType == null) {
                return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.invalid_fields", "fields")
            }
            val known = recordType.fields.map { it.name }.toSet()
            if ((request.fields - known).isNotEmpty()) {
                return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.unknown_fields", "fields")
            }
        }
        val handler = entry.binding.read
            ?: return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.capability.resource_handler_missing")
        return when (val outcome = handler(context, request)) {
            is IrisOutcome.Failure -> outcome
            is IrisOutcome.Success -> {
                val result = outcome.value
                if (result.resourceId != entry.descriptor.id) return invalidOutput("resource id mismatch")
                if (result.revision < 0 || result.sampledAtEpochMs < 0) return invalidOutput("invalid revision or sampling time")
                if (request.resource.expectedRevision != null && result.revision != request.resource.expectedRevision) {
                    return failure(IrisCapabilityErrorCode.CONFLICT, "iris.capability.revision_conflict", "expectedRevision")
                }
                val payloadViolations = IrisPayloadRules.validate(entry.descriptor.type, result.value)
                if (payloadViolations.isNotEmpty()) return invalidInputOrOutput(payloadViolations.first(), true)
                evidenceError(result.evidence)?.let { return IrisOutcome.Failure(it) }
                var redactedForAccess = false
                val visible = if (recordType != null && result.value is IrisValue.Record) {
                    var filtered: IrisValue = IrisPayloadRules.filterFieldsForAccess(recordType, result.value, context.authority.maximumAccess)
                    redactedForAccess = filtered != result.value
                    if (request.fields != null && filtered is IrisValue.Record) {
                        filtered = IrisValue.Record(filtered.fields.filterKeys { it in request.fields })
                    }
                    if (filtered is IrisValue.Record && filtered.fields.isEmpty()) {
                        return failure(IrisCapabilityErrorCode.PERMISSION_DENIED, "iris.capability.no_visible_fields")
                    }
                    filtered
                } else result.value
                val validity = if (redactedForAccess && result.validity == IrisResourceValidity.VALID) {
                    IrisResourceValidity.PARTIAL
                } else result.validity
                IrisOutcome.Success(result.copy(value = visible, validity = validity))
            }
        }
    }

    override suspend fun compute(request: IrisComputeRequest, context: IrisCallContext): IrisOutcome<IrisComputeResult> {
        contextError(context)?.let { return IrisOutcome.Failure(it) }
        val invocation = request.invocation
        val cacheKey = computeCacheKey(invocation, context)
        if (cacheKey != null) {
            val now = nowMillis()
            val cached = computeCache[cacheKey]
            if (cached != null) {
                val age = now - cached.storedAtEpochMs
                if (now >= 0L && age in 0 until cacheTtlMillis) {
                    return IrisOutcome.Success(cached.result)
                }
                computeCache.remove(cacheKey)
            }
        }
        val outcome = when (invocation) {
            is IrisComputeInvocation.Plan -> executePlan(invocation.plan, context)
            is IrisComputeInvocation.Registered -> computeRegistered(invocation.method, context, request)
        }
        if (cacheKey != null && outcome is IrisOutcome.Success && outcome.value is IrisComputeResult.Completed) {
            val now = nowMillis()
            if (now >= 0L) {
                cacheCompletedCompute(cacheKey, outcome.value, now)
            }
        }
        return outcome
    }

    private fun computeCacheKey(
        invocation: IrisComputeInvocation,
        context: IrisCallContext,
    ): ComputeCacheKey? {
        if (cacheTtlMillis <= 0L) return null
        val resourcesResolvedByRevision = when (invocation) {
            is IrisComputeInvocation.Plan ->
                invocation.plan.resources.values.all { it.expectedRevision != null }
            is IrisComputeInvocation.Registered ->
                invocation.method.resources.values.all { it.expectedRevision != null }
        }
        if (!resourcesResolvedByRevision) return null
        return ComputeCacheKey(context.scopeKey, context.surface, context.authority, invocation)
    }

    private fun cacheCompletedCompute(
        key: ComputeCacheKey,
        result: IrisComputeResult,
        now: Long,
    ) {
        if (result !is IrisComputeResult.Completed) return
        val referenced = when (val invocation = key.invocation) {
            is IrisComputeInvocation.Plan -> invocation.plan.resources.values
            is IrisComputeInvocation.Registered -> invocation.method.resources.values
        }
        val known = referenced.map { it.resourceId to it.expectedRevision }.toMap()
        if (result.evidence.inputRevisions.any { (id, revision) -> known[id] != revision }) return
        computeCache.entries.removeAll { (_, cached) ->
            now < cached.storedAtEpochMs || now - cached.storedAtEpochMs >= cacheTtlMillis
        }
        if (computeCache.size >= 128) {
            computeCache.entries.minByOrNull { it.value.storedAtEpochMs }?.let { computeCache.remove(it.key) }
        }
        computeCache[key] = CachedCompute(result, now)
    }

    private suspend fun executePlan(
        invocation: IrisComputePlanInvocation,
        context: IrisCallContext,
    ): IrisOutcome<IrisComputeResult> {
        val executor = planExecutor
            ?: return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.capability.composition_executor_not_connected", "invocation")
        return validateComputeOutcome(
            outcome = executor.execute(context, invocation),
            outputType = null,
            policyAllowed = true,
            requestedPolicy = invocation.policy,
        )
    }

    private suspend fun computeRegistered(
        method: IrisComputeMethodInvocation,
        context: IrisCallContext,
        request: IrisComputeRequest,
    ): IrisOutcome<IrisComputeResult> {
        val entry = computationEntries[method.computationId]
            ?: return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_computation", "computationId")
        accessError(entry.descriptor.surfaces, entry.descriptor.minimumAccess, context)?.let { return IrisOutcome.Failure(it) }
        if (method.expectedVersion != entry.descriptor.version) {
            return failure(IrisCapabilityErrorCode.UNSUPPORTED_VERSION, "iris.capability.unsupported_version", "expectedVersion")
        }
        if (method.policy != null && !entry.descriptor.policyAllowed) {
            return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.policy_not_allowed", "policy")
        }
        val parameterViolations = IrisPayloadRules.validate(entry.descriptor.inputType, method.parameters)
        if (parameterViolations.isNotEmpty()) return invalidInput(parameterViolations.first())
        val declaredInputs = entry.descriptor.resourceInputs.associateBy { it.name }
        if (method.resources.keys.any { it !in declaredInputs }) {
            return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.unknown_resource_input", "resources")
        }
        for (required in entry.descriptor.resourceInputs) {
            val reference = method.resources[required.name]
            if (reference == null) {
                if (required.required) return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.missing_resource_input", required.name)
                continue
            }
            if (reference.resourceId != required.resourceId) {
                return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.resource_type_mismatch", required.name)
            }
            val resource = resourceEntries[reference.resourceId]
                ?: return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_resource", required.name)
            accessError(resource.descriptor.surfaces, resource.descriptor.minimumAccess, context)?.let { return IrisOutcome.Failure(it) }
        }
        if (entry.descriptor.kind == IrisComputationKind.COMPOSITE_METHOD) {
            val graph = entry.descriptor.graph
                ?: return failure(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.capability.composite_graph_missing")
            val executor = planExecutor
                ?: return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.capability.composition_executor_not_connected", "computationId")
            val plan = IrisComputePlanInvocation(
                graph = graph,
                parameters = method.parameters,
                resources = method.resources,
                policy = method.policy,
                budget = entry.descriptor.budget,
            )
            return validateComputeOutcome(
                outcome = executor.execute(context, plan),
                outputType = entry.descriptor.outputType,
                policyAllowed = entry.descriptor.policyAllowed,
                requestedPolicy = method.policy,
            )
        }
        val handler = entry.binding.compute
            ?: return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.capability.computation_handler_missing")
        return when (val outcome = handler(context, request)) {
            is IrisOutcome.Failure -> outcome
            is IrisOutcome.Success -> when (val result = outcome.value) {
                is IrisComputeResult.Accepted -> {
                    if (!result.jobId.isNotBlank()) return invalidOutput("blank computation job id")
                    if (!entry.descriptor.canRunAsynchronously) return invalidOutput("synchronous computation returned an accepted job")
                    if (jobs.containsKey(result.jobId)) return invalidOutput("computation job id already exists")
                    jobs[result.jobId] = JobOwner.ComputationJob(
                        callerScope = context.scopeKey,
                        controlGeneration = context.controlGeneration,
                        computationId = entry.descriptor.id,
                        valueType = entry.descriptor.outputType,
                        version = entry.descriptor.version,
                    )
                    IrisOutcome.Success(result)
                }
                is IrisComputeResult.Completed -> validateCompletedCompute(
                    result = result,
                    outputType = entry.descriptor.outputType,
                    policyAllowed = entry.descriptor.policyAllowed,
                    requestedPolicy = method.policy,
                )
            }
        }
    }

    private fun validateComputeOutcome(
        outcome: IrisOutcome<IrisComputeResult>,
        outputType: IrisTypeSpec?,
        policyAllowed: Boolean,
        requestedPolicy: IrisPolicyReference?,
    ): IrisOutcome<IrisComputeResult> = when (outcome) {
        is IrisOutcome.Failure -> outcome
        is IrisOutcome.Success -> when (val result = outcome.value) {
            is IrisComputeResult.Accepted -> invalidOutput("plan executor must return a completed result")
            is IrisComputeResult.Completed -> validateCompletedCompute(result, outputType, policyAllowed, requestedPolicy)
        }
    }

    private fun validateCompletedCompute(
        result: IrisComputeResult.Completed,
        outputType: IrisTypeSpec?,
        policyAllowed: Boolean,
        requestedPolicy: IrisPolicyReference?,
    ): IrisOutcome<IrisComputeResult> {
        if (outputType != null) {
            val violations = IrisPayloadRules.validate(outputType, result.value)
            if (violations.isNotEmpty()) return invalidOutput(violations.first().message)
        }
        evidenceError(result.evidence)?.let { return IrisOutcome.Failure(it) }
        if (result.evidence.policy != null && !policyAllowed) return invalidOutput("unexpected policy evidence")
        requestedPolicy?.let { requested ->
            val returned = result.evidence.policy ?: return IrisOutcome.Failure(IrisCapabilityError(
                IrisCapabilityErrorCode.MISSING_EVIDENCE,
                "iris.capability.missing_policy_evidence",
                "evidence.policy",
            ))
            if (returned.id != requested.id ||
                (requested.version != null && requested.version != returned.version) ||
                (requested.source != null && requested.source != returned.source)
            ) return invalidOutput("returned policy differs from requested policy")
        }
        return IrisOutcome.Success(result)
    }

    override suspend fun prepare(request: IrisPrepareRequest, context: IrisCallContext): IrisOutcome<IrisPrepareResult> {
        contextError(context)?.let { return IrisOutcome.Failure(it) }
        val entry = actionEntries[request.actionId]
            ?: return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_action", "actionId")
        accessError(entry.descriptor.surfaces, entry.descriptor.minimumAccess, context)?.let { return IrisOutcome.Failure(it) }
        if (request.expectedVersion != entry.descriptor.version) {
            return failure(IrisCapabilityErrorCode.UNSUPPORTED_VERSION, "iris.capability.unsupported_version", "expectedVersion")
        }
        val violations = IrisPayloadRules.validate(entry.descriptor.inputType, request.parameters)
        if (violations.isNotEmpty()) return invalidInput(violations.first())
        for ((name, reference) in request.resources) {
            val target = resourceEntries[reference.resourceId]
                ?: return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_resource", name)
            accessError(target.descriptor.surfaces, target.descriptor.minimumAccess, context)?.let { return IrisOutcome.Failure(it) }
        }
        val target = resourceEntries[entry.descriptor.targetResourceId]
            ?: return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.capability.target_resource_missing")
        accessError(target.descriptor.surfaces, target.descriptor.minimumAccess, context)?.let { return IrisOutcome.Failure(it) }
        val handler = entry.binding.prepare
            ?: return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.capability.action_prepare_missing")
        return when (val outcome = handler(context, request)) {
            is IrisOutcome.Failure -> outcome
            is IrisOutcome.Success -> when (val result = outcome.value) {
                is IrisPrepareResult.NeedsInput -> {
                    if (result.issues.isEmpty() || result.issues.any { !it.field.isNotBlank() || !it.messageKey.isNotBlank() }) {
                        invalidOutput("needs-input result is empty or incomplete")
                    } else IrisOutcome.Success(result)
                }
                is IrisPrepareResult.Ready -> {
                    val proposal = result.proposal
                    if (!proposal.proposalId.isNotBlank()) return invalidOutput("blank proposal id")
                    if (proposal.actionId != entry.descriptor.id || proposal.version != entry.descriptor.version) return invalidOutput("proposal identity mismatch")
                    val parameterErrors = IrisPayloadRules.validate(entry.descriptor.inputType, proposal.parameters)
                    if (parameterErrors.isNotEmpty()) return invalidOutput(parameterErrors.first().message)
                    if (proposal.confirmation != entry.descriptor.confirmation) return invalidOutput("proposal confirmation rule mismatch")
                    if (entry.descriptor.impactKeys.isNotEmpty() && proposal.impacts.isEmpty()) return invalidOutput("proposal has no impact preview")
                    if (proposal.impacts.any { it.changeKey !in entry.descriptor.impactKeys }) return invalidOutput("proposal contains an unknown impact key")
                    if (proposal.impacts.any { it.disclosure.ordinal > context.authority.maximumAccess.ordinal }) return invalidOutput("proposal exceeds caller disclosure")
                    if (proposal.impacts.any { resourceEntries[it.resource.resourceId] == null }) return invalidOutput("proposal impact references an unknown resource")
                    if (entry.descriptor.confirmation != IrisConfirmationRequirement.NONE && proposal.confirmationProof == null) return invalidOutput("confirmation proof is missing")
                    val now = nowMillis()
                    proposals.entries.removeAll { (_, record) -> record.expiresAtEpochMs != null && record.expiresAtEpochMs <= now }
                    proposal.expiresAtEpochMs?.let { if (it <= now) return failure(IrisCapabilityErrorCode.EXPIRED, "iris.capability.proposal_expired") }
                    if (proposals.containsKey(proposal.proposalId)) return failure(IrisCapabilityErrorCode.CONFLICT, "iris.capability.proposal_id_conflict")
                    proposals[proposal.proposalId] = ProposalRecord(
                        callerScope = context.scopeKey,
                        controlGeneration = context.controlGeneration,
                        actionId = proposal.actionId,
                        version = proposal.version,
                        proof = proposal.confirmationProof,
                        expiresAtEpochMs = proposal.expiresAtEpochMs,
                    )
                    IrisOutcome.Success(result)
                }
            }
        }
    }

    override suspend fun commit(request: IrisCommitRequest, context: IrisCallContext): IrisOutcome<IrisCommitResult> {
        contextError(context)?.let { return IrisOutcome.Failure(it) }
        val entry = actionEntries[request.actionId]
            ?: return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_action", "actionId")
        accessError(entry.descriptor.surfaces, entry.descriptor.minimumAccess, context)?.let { return IrisOutcome.Failure(it) }
        if (request.expectedVersion != entry.descriptor.version) {
            return failure(IrisCapabilityErrorCode.UNSUPPORTED_VERSION, "iris.capability.unsupported_version", "expectedVersion")
        }
        if (!request.commandId.isNotBlank() || !request.proposalId.isNotBlank()) {
            return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.missing_command_identity")
        }
        if (!isValidCommandId(request.commandId)) {
            return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.invalid_command_id", "commandId")
        }
        val now = nowMillis()
        if (now < 0L) return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.action.clock_unavailable")
        pruneCommands(now)
        val commandKey = CommandKey(context.scopeKey, context.controlGeneration ?: 0L, request.commandId)
        commands[commandKey]?.let { previous ->
            if (previous.actionId != request.actionId || previous.proposalId != request.proposalId || previous.version != request.expectedVersion) {
                return failure(IrisCapabilityErrorCode.CONFLICT, "iris.capability.command_id_reused")
            }
            return IrisOutcome.Success(previous.result)
        }
        val proposal = proposals[request.proposalId]
            ?: return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.capability.proposal_not_found", "proposalId")
        if (proposal.callerScope != context.scopeKey) return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.capability.proposal_not_found", "proposalId")
        if (proposal.controlGeneration != context.controlGeneration) {
            proposals.remove(request.proposalId)
            return failure(IrisCapabilityErrorCode.PERMISSION_DENIED, "iris.capability.control_generation_changed", "controlGeneration")
        }
        if (proposal.actionId != request.actionId || proposal.version != request.expectedVersion) {
            return failure(IrisCapabilityErrorCode.CONFLICT, "iris.capability.proposal_mismatch")
        }
        if (proposal.expiresAtEpochMs != null && proposal.expiresAtEpochMs <= nowMillis()) {
            proposals.remove(request.proposalId)
            return failure(IrisCapabilityErrorCode.EXPIRED, "iris.capability.proposal_expired")
        }
        if (entry.descriptor.confirmation != IrisConfirmationRequirement.NONE && request.confirmationProof != proposal.proof) {
            return failure(IrisCapabilityErrorCode.PERMISSION_DENIED, "iris.capability.confirmation_required")
        }
        val handler = entry.binding.commit
            ?: return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.capability.action_commit_missing")
        return when (val outcome = handler(context, request)) {
            is IrisOutcome.Failure -> outcome
            is IrisOutcome.Success -> when (val result = outcome.value) {
                is IrisCommitResult.Accepted -> {
                    if (!result.operationId.isNotBlank()) return invalidOutput("blank operation id")
                    if (!entry.descriptor.canRunAsynchronously) return invalidOutput("synchronous action returned an accepted operation")
                    if (entry.binding.observe == null) return invalidOutput("accepted operation has no observe handler")
                    if (jobs.containsKey(result.operationId)) return invalidOutput("operation id already exists")
                    jobs[result.operationId] = JobOwner.ActionJob(
                        callerScope = context.scopeKey,
                        controlGeneration = context.controlGeneration,
                        actionId = entry.descriptor.id,
                        valueType = entry.descriptor.resultType,
                        version = entry.descriptor.version,
                    )
                    proposals.remove(request.proposalId)
                    commands[commandKey] = CommandRecord(
                        request.actionId, request.proposalId, request.expectedVersion, result, nowMillis().coerceAtLeast(0L)
                    )
                    IrisOutcome.Success(result)
                }
                is IrisCommitResult.Completed -> {
                    val violations = IrisPayloadRules.validate(entry.descriptor.resultType, result.result.value)
                    if (violations.isNotEmpty()) return invalidOutput(violations.first().message)
                    evidenceError(result.result.evidence)?.let { return IrisOutcome.Failure(it) }
                    proposals.remove(request.proposalId)
                    commands[commandKey] = CommandRecord(
                        request.actionId, request.proposalId, request.expectedVersion, result, nowMillis().coerceAtLeast(0L)
                    )
                    IrisOutcome.Success(result)
                }
            }
        }
    }

    override suspend fun observe(request: IrisObserveRequest, context: IrisCallContext): IrisOutcome<IrisObserveResult> {
        contextError(context)?.let { return IrisOutcome.Failure(it) }
        if (!request.jobId.isNotBlank()) return failure(IrisCapabilityErrorCode.INVALID_REQUEST, "iris.capability.missing_job_id", "jobId")
        if (request.afterSequence != null && request.afterSequence < 0) return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.invalid_sequence", "afterSequence")
        val owner = jobs[request.jobId]
            ?: return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.capability.job_not_found", "jobId")
        if (owner.callerScope != context.scopeKey || owner.controlGeneration != context.controlGeneration) {
            return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.capability.job_not_found", "jobId")
        }
        val handler = when (owner) {
            is JobOwner.ActionJob -> {
                if (request.kind != IrisObservedKind.ACTION) return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.job_kind_mismatch", "kind")
                val entry = actionEntries[owner.actionId] ?: return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_action")
                accessError(entry.descriptor.surfaces, entry.descriptor.minimumAccess, context)?.let { return IrisOutcome.Failure(it) }
                entry.binding.observe
            }
            is JobOwner.ComputationJob -> {
                if (request.kind != IrisObservedKind.COMPUTATION) return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.job_kind_mismatch", "kind")
                val entry = computationEntries[owner.computationId] ?: return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_computation")
                accessError(entry.descriptor.surfaces, entry.descriptor.minimumAccess, context)?.let { return IrisOutcome.Failure(it) }
                entry.binding.observe
            }
        } ?: return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.capability.observe_handler_missing")
        return when (val outcome = handler(context, request)) {
            is IrisOutcome.Failure -> outcome
            is IrisOutcome.Success -> when (val result = outcome.value) {
                is IrisObserveResult.Running -> {
                    if (result.jobId != request.jobId || result.sequence < 0) return invalidOutput("invalid running identity or sequence")
                    if (result.progress != null && (result.progress < 0.0 || result.progress > 1.0)) return invalidOutput("progress is outside 0..1")
                    if (request.afterSequence != null && result.sequence <= request.afterSequence) return invalidOutput("running result did not advance sequence")
                    IrisOutcome.Success(result)
                }
                is IrisObserveResult.Completed -> {
                    if (result.jobId != request.jobId || result.sequence < 0) return invalidOutput("invalid completed identity or sequence")
                    if (request.afterSequence != null && result.sequence <= request.afterSequence) return invalidOutput("completed result did not advance sequence")
                    val violations = IrisPayloadRules.validate(owner.valueType, result.result.value)
                    if (violations.isNotEmpty()) return invalidOutput(violations.first().message)
                    evidenceError(result.result.evidence)?.let { return IrisOutcome.Failure(it) }
                    IrisOutcome.Success(result)
                }
                is IrisObserveResult.Failed -> {
                    if (result.jobId != request.jobId || result.sequence < 0) return invalidOutput("invalid failed identity or sequence")
                    if (!result.error.messageKey.isNotBlank()) return invalidOutput("failed result has a blank error key")
                    IrisOutcome.Success(result)
                }
            }
        }
    }

    override suspend fun cancel(
        request: IrisCancelRequest,
        context: IrisCallContext,
    ): IrisOutcome<IrisCancelResult> {
        contextError(context)?.let { return IrisOutcome.Failure(it) }
        if (!request.jobId.isNotBlank()) {
            return failure(IrisCapabilityErrorCode.INVALID_REQUEST, "iris.capability.missing_job_id", "jobId")
        }
        val owner = jobs[request.jobId]
            ?: return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.capability.job_not_found", "jobId")
        if (owner.callerScope != context.scopeKey || owner.controlGeneration != context.controlGeneration) {
            return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.capability.job_not_found", "jobId")
        }
        val handler = when (owner) {
            is JobOwner.ActionJob -> {
                if (request.kind != IrisObservedKind.ACTION) {
                    return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.job_kind_mismatch", "kind")
                }
                val entry = actionEntries[owner.actionId]
                    ?: return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_action")
                accessError(entry.descriptor.surfaces, entry.descriptor.minimumAccess, context)?.let {
                    return IrisOutcome.Failure(it)
                }
                entry.binding.cancel
            }
            is JobOwner.ComputationJob -> {
                if (request.kind != IrisObservedKind.COMPUTATION) {
                    return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.job_kind_mismatch", "kind")
                }
                val entry = computationEntries[owner.computationId]
                    ?: return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_computation")
                accessError(entry.descriptor.surfaces, entry.descriptor.minimumAccess, context)?.let {
                    return IrisOutcome.Failure(it)
                }
                entry.binding.cancel
            }
        } ?: return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.capability.cancel_handler_missing")
        return when (val outcome = handler(context, request)) {
            is IrisOutcome.Failure -> outcome
            is IrisOutcome.Success -> {
                val result = outcome.value
                if (result.jobId != request.jobId) return invalidOutput("cancel job id mismatch")
                if (result.cancelled) jobs.remove(request.jobId)
                IrisOutcome.Success(result)
            }
        }
    }

    private fun pruneCommands(now: Long) {
        commands.entries.removeAll { (_, record) ->
            now < record.createdAtEpochMs || now - record.createdAtEpochMs >= commandRetentionMillis
        }
    }

    private fun isValidCommandId(value: String): Boolean =
        value.length in 8..96 && value.all { it.isLetterOrDigit() || it in "._:-" }

    private fun contextError(context: IrisCallContext): IrisCapabilityError? {
        if (!context.scopeKey.isNotBlank() || !context.requestId.isNotBlank() || context.sessionRevision < 0) {
            return IrisCapabilityError(IrisCapabilityErrorCode.INVALID_REQUEST, "iris.capability.invalid_context")
        }
        return null
    }

    private fun accessError(surfaces: Set<IrisSurface>, required: IrisAccessLevel, context: IrisCallContext): IrisCapabilityError? {
        if (context.surface !in surfaces) return IrisCapabilityError(IrisCapabilityErrorCode.UNSUPPORTED_SURFACE, "iris.capability.unsupported_surface")
        if (!context.authority.allows(required)) return IrisCapabilityError(IrisCapabilityErrorCode.PERMISSION_DENIED, "iris.capability.permission_denied")
        return null
    }

    private fun evidenceError(evidence: IrisEvidence): IrisCapabilityError? {
        val violations = IrisPayloadRules.validateEvidence(evidence)
        if (violations.isEmpty()) return null
        val missing = violations.any { it.path.contains("evidence.policy") || it.path.contains("evidence.source") }
        return IrisCapabilityError(
            if (missing) IrisCapabilityErrorCode.MISSING_EVIDENCE else IrisCapabilityErrorCode.INVALID_OUTPUT,
            if (missing) "iris.capability.missing_evidence" else "iris.capability.invalid_evidence",
            violations.first().path,
        )
    }

    private fun invalidInput(violation: IrisContractViolation): IrisOutcome.Failure =
        IrisOutcome.Failure(IrisCapabilityError(IrisCapabilityErrorCode.INVALID_INPUT, "iris.capability.invalid_input", violation.path))

    private fun invalidInputOrOutput(violation: IrisContractViolation, output: Boolean): IrisOutcome.Failure =
        IrisOutcome.Failure(IrisCapabilityError(if (output) IrisCapabilityErrorCode.INVALID_OUTPUT else IrisCapabilityErrorCode.INVALID_INPUT, if (output) "iris.capability.invalid_output" else "iris.capability.invalid_input", violation.path))

    private fun invalidOutput(reason: String): IrisOutcome.Failure =
        IrisOutcome.Failure(IrisCapabilityError(IrisCapabilityErrorCode.INVALID_OUTPUT, "iris.capability.invalid_output.$reason"))

    private fun failure(code: IrisCapabilityErrorCode, messageKey: String, field: String? = null): IrisOutcome.Failure =
        IrisOutcome.Failure(IrisCapabilityError(code, messageKey, field))
}
