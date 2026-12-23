package com.indigo.mobileobservatory.iris.capability

enum class IrisCapabilityIssueCode {
    BLANK_MODULE_ID,
    DUPLICATE_MODULE_ID,
    BLANK_CAPABILITY_ID,
    BLANK_LABEL_KEY,
    BLANK_SOURCE_KEY,
    INVALID_VERSION,
    EMPTY_SURFACES,
    INVALID_TYPE,
    DUPLICATE_CAPABILITY_ID,
    DANGLING_PARENT,
    DANGLING_RESOURCE_REFERENCE,
    DANGLING_ACTION_REFERENCE,
    DANGLING_COMPUTATION_REFERENCE,
    UNBOUND_RESOURCE_HANDLER,
    UNBOUND_ACTION_PREPARE,
    UNBOUND_ACTION_COMMIT,
    UNBOUND_ACTION_OBSERVE,
    UNBOUND_COMPUTATION_KERNEL,
    UNBOUND_COMPUTATION_OBSERVE,
    ORPHAN_BINDING,
    EMPTY_BINDING,
    EMPTY_COMPOSITE,
    DUPLICATE_COMPOSITE_NODE,
    MISSING_COMPOSITE_OUTPUT,
    UNKNOWN_COMPOSITE_NODE,
    INVALID_PLAN_ARGUMENT,
    COMPUTATION_CYCLE,
    INVALID_BUDGET,
    MISSING_COVERAGE_FEATURE,
    MISSING_COVERAGE_SURFACE,
}

data class IrisCapabilityIssue(
    val code: IrisCapabilityIssueCode,
    val moduleId: IrisModuleId? = null,
    val capabilityId: String? = null,
    val detail: String,
)

data class IrisCoverageExpectation(
    val featureId: IrisFeatureId,
    val requiredSurfaces: Set<IrisSurface>,
    val reasonKey: String,
)

data class IrisContractViolation(
    val path: String,
    val message: String,
)

object IrisCapabilityAudit {
    fun inspect(
        modules: List<IrisModuleRegistration>,
        coverage: List<IrisCoverageExpectation> = emptyList(),
    ): List<IrisCapabilityIssue> {
        val issues = mutableListOf<IrisCapabilityIssue>()
        fun add(
            code: IrisCapabilityIssueCode,
            module: IrisModuleId? = null,
            capability: String? = null,
            detail: String,
        ) {
            issues += IrisCapabilityIssue(code, module, capability, detail)
        }

        val moduleIds = mutableSetOf<String>()
        modules.forEach { module ->
            val value = module.moduleId.value
            when {
                !value.isNotBlank() -> add(IrisCapabilityIssueCode.BLANK_MODULE_ID, module.moduleId, detail = "module id is blank")
                !moduleIds.add(value) -> add(IrisCapabilityIssueCode.DUPLICATE_MODULE_ID, module.moduleId, detail = "duplicate module id $value")
            }
        }

        val features = modules.flatMap { module -> module.features.map { module.moduleId to it } }
        val resources = modules.flatMap { module -> module.resources.map { module.moduleId to it } }
        val actions = modules.flatMap { module -> module.actions.map { module.moduleId to it } }
        val computations = modules.flatMap { module -> module.computations.map { module.moduleId to it } }

        val featureIds = reportDuplicates(features.map { it.first to it.second.id.value }, issues)
        val resourceIds = reportDuplicates(resources.map { it.first to it.second.id.value }, issues)
        val actionIds = reportDuplicates(actions.map { it.first to it.second.id.value }, issues)
        val computationIds = reportDuplicates(computations.map { it.first to it.second.id.value }, issues)
        val featureIdSet = featureIds.mapTo(mutableSetOf()) { IrisFeatureId(it) }
        val resourceIdSet = resourceIds.mapTo(mutableSetOf()) { IrisResourceId(it) }
        val actionIdSet = actionIds.mapTo(mutableSetOf()) { IrisActionId(it) }
        val computationIdSet = computationIds.mapTo(mutableSetOf()) { IrisComputationId(it) }

        features.forEach { (moduleId, descriptor) ->
            checkIdentity(descriptor.id.value, descriptor.version, descriptor.labelKey, descriptor.descriptionKey, moduleId, issues)
            if (descriptor.surfaces.isEmpty()) add(IrisCapabilityIssueCode.EMPTY_SURFACES, moduleId, descriptor.id.value, "feature has no surfaces")
            descriptor.parent?.takeIf { it !in featureIdSet }?.let {
                add(IrisCapabilityIssueCode.DANGLING_PARENT, moduleId, descriptor.id.value, "unknown parent ${it.value}")
            }
            descriptor.resourceIds.filter { it !in resourceIdSet }.forEach {
                add(IrisCapabilityIssueCode.DANGLING_RESOURCE_REFERENCE, moduleId, descriptor.id.value, "unknown resource ${it.value}")
            }
            descriptor.actionIds.filter { it !in actionIdSet }.forEach {
                add(IrisCapabilityIssueCode.DANGLING_ACTION_REFERENCE, moduleId, descriptor.id.value, "unknown action ${it.value}")
            }
            descriptor.computationIds.filter { it !in computationIdSet }.forEach {
                add(IrisCapabilityIssueCode.DANGLING_COMPUTATION_REFERENCE, moduleId, descriptor.id.value, "unknown computation ${it.value}")
            }
        }

        val moduleResources = modules.associate { module ->
            module.moduleId to module.resources.associateBy { it.id }
        }
        val moduleActions = modules.associate { module ->
            module.moduleId to module.actions.associateBy { it.id }
        }
        val moduleComputations = modules.associate { module ->
            module.moduleId to module.computations.associateBy { it.id }
        }

        resources.forEach { (moduleId, descriptor) ->
            checkIdentity(descriptor.id.value, descriptor.version, descriptor.labelKey, descriptor.descriptionKey, moduleId, issues)
            if (descriptor.surfaces.isEmpty()) add(IrisCapabilityIssueCode.EMPTY_SURFACES, moduleId, descriptor.id.value, "resource has no surfaces")
            if (!descriptor.sourceKey.isNotBlank()) add(IrisCapabilityIssueCode.BLANK_SOURCE_KEY, moduleId, descriptor.id.value, "resource source is blank")
            validateType(descriptor.type, moduleId, descriptor.id.value, "resource", issues)
            val bindings = modules.firstOrNull { it.moduleId == moduleId }?.bindings?.resources.orEmpty()
            if (bindings[descriptor.id]?.read == null) add(IrisCapabilityIssueCode.UNBOUND_RESOURCE_HANDLER, moduleId, descriptor.id.value, "resource read handler is missing")
        }

        actions.forEach { (moduleId, descriptor) ->
            checkIdentity(descriptor.id.value, descriptor.version, descriptor.labelKey, descriptor.descriptionKey, moduleId, issues)
            if (descriptor.surfaces.isEmpty()) add(IrisCapabilityIssueCode.EMPTY_SURFACES, moduleId, descriptor.id.value, "action has no surfaces")
            if (descriptor.targetResourceId !in resourceIdSet) add(IrisCapabilityIssueCode.DANGLING_RESOURCE_REFERENCE, moduleId, descriptor.id.value, "unknown target resource ${descriptor.targetResourceId.value}")
            if (descriptor.impactKeys.isEmpty() || descriptor.impactKeys.any { !it.isNotBlank() }) add(IrisCapabilityIssueCode.INVALID_TYPE, moduleId, descriptor.id.value, "action needs at least one nonblank impact key")
            validateType(descriptor.inputType, moduleId, descriptor.id.value, "action input", issues)
            validateType(descriptor.resultType, moduleId, descriptor.id.value, "action result", issues)
            val binding = modules.firstOrNull { it.moduleId == moduleId }?.bindings?.actions?.get(descriptor.id)
            if (binding?.prepare == null) add(IrisCapabilityIssueCode.UNBOUND_ACTION_PREPARE, moduleId, descriptor.id.value, "action prepare handler is missing")
            if (binding?.commit == null) add(IrisCapabilityIssueCode.UNBOUND_ACTION_COMMIT, moduleId, descriptor.id.value, "action commit handler is missing")
            if (descriptor.canRunAsynchronously && binding?.observe == null) add(IrisCapabilityIssueCode.UNBOUND_ACTION_OBSERVE, moduleId, descriptor.id.value, "asynchronous action observe handler is missing")
        }

        val computationIndex = computations.associate { (_, descriptor) -> descriptor.id to descriptor }
        computations.forEach { (moduleId, descriptor) ->
            checkIdentity(descriptor.id.value, descriptor.version, descriptor.labelKey, descriptor.descriptionKey, moduleId, issues)
            if (descriptor.surfaces.isEmpty()) add(IrisCapabilityIssueCode.EMPTY_SURFACES, moduleId, descriptor.id.value, "computation has no surfaces")
            if (!descriptor.sourceKey.isNotBlank()) add(IrisCapabilityIssueCode.BLANK_SOURCE_KEY, moduleId, descriptor.id.value, "computation source is blank")
            validateType(descriptor.inputType, moduleId, descriptor.id.value, "computation input", issues)
            validateType(descriptor.outputType, moduleId, descriptor.id.value, "computation output", issues)
            if (descriptor.outputType.fields.isEmpty()) add(IrisCapabilityIssueCode.INVALID_TYPE, moduleId, descriptor.id.value, "computation output record has no fields")
            validateBudget(descriptor.budget, moduleId, descriptor.id.value, issues)
            val requirementNames = mutableSetOf<String>()
            descriptor.resourceInputs.forEach { requirement ->
                if (!requirement.name.isNotBlank() || !requirementNames.add(requirement.name)) add(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT, moduleId, descriptor.id.value, "resource input has a blank or duplicate name ${requirement.name}")
                if (requirement.resourceId !in resourceIdSet) add(IrisCapabilityIssueCode.DANGLING_RESOURCE_REFERENCE, moduleId, descriptor.id.value, "unknown resource input ${requirement.resourceId.value}")
            }
            val binding = modules.firstOrNull { it.moduleId == moduleId }?.bindings?.computations?.get(descriptor.id)
            when (descriptor.kind) {
                IrisComputationKind.ATOM_KERNEL -> {
                    if (binding?.compute == null) add(IrisCapabilityIssueCode.UNBOUND_COMPUTATION_KERNEL, moduleId, descriptor.id.value, "atomic computation handler is missing")
                    if (descriptor.graph != null) add(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT, moduleId, descriptor.id.value, "atomic computation must not contain a graph")
                }
                IrisComputationKind.COMPOSITE_METHOD -> {
                    val graph = descriptor.graph
                    if (graph == null) add(IrisCapabilityIssueCode.EMPTY_COMPOSITE, moduleId, descriptor.id.value, "composite computation has no graph")
                    else validateGraph(descriptor, graph, computationIndex, resourceIdSet, moduleId, issues)
                }
            }
            if (descriptor.canRunAsynchronously && binding?.observe == null) add(IrisCapabilityIssueCode.UNBOUND_COMPUTATION_OBSERVE, moduleId, descriptor.id.value, "asynchronous computation observe handler is missing")
        }

        modules.forEach { module ->
            module.bindings.resources.forEach { (id, binding) ->
                if (id !in moduleResources[module.moduleId].orEmpty()) add(IrisCapabilityIssueCode.ORPHAN_BINDING, module.moduleId, id.value, "resource binding was not declared by this module")
                if (binding.read == null) add(IrisCapabilityIssueCode.EMPTY_BINDING, module.moduleId, id.value, "resource binding has no read handler")
            }
            module.bindings.actions.forEach { (id, binding) ->
                if (id !in moduleActions[module.moduleId].orEmpty()) add(IrisCapabilityIssueCode.ORPHAN_BINDING, module.moduleId, id.value, "action binding was not declared by this module")
                if (binding.prepare == null && binding.commit == null && binding.observe == null) add(IrisCapabilityIssueCode.EMPTY_BINDING, module.moduleId, id.value, "action binding is empty")
            }
            module.bindings.computations.forEach { (id, binding) ->
                if (id !in moduleComputations[module.moduleId].orEmpty()) add(IrisCapabilityIssueCode.ORPHAN_BINDING, module.moduleId, id.value, "computation binding was not declared by this module")
                if (binding.compute == null && binding.observe == null) add(IrisCapabilityIssueCode.EMPTY_BINDING, module.moduleId, id.value, "computation binding is empty")
            }
        }

        detectGlobalComputationCycles(computations, issues)

        val featuresById = features.associate { it.second.id to it.second }
        coverage.forEach { expectation ->
            val actual = featuresById[expectation.featureId]
            if (actual == null) {
                add(IrisCapabilityIssueCode.MISSING_COVERAGE_FEATURE, capability = expectation.featureId.value, detail = "expected feature is not registered (${expectation.reasonKey})")
            } else {
                (expectation.requiredSurfaces - actual.surfaces).forEach { surface ->
                    add(IrisCapabilityIssueCode.MISSING_COVERAGE_SURFACE, capability = expectation.featureId.value, detail = "feature does not declare required surface $surface")
                }
            }
        }
        return issues
    }

    private fun reportDuplicates(
        items: List<Pair<IrisModuleId, String>>,
        issues: MutableList<IrisCapabilityIssue>,
    ): Set<String> {
        val seen = mutableSetOf<String>()
        val result = mutableSetOf<String>()
        items.forEach { (moduleId, id) ->
            if (!id.isNotBlank()) return@forEach
            result += id
            if (!seen.add(id)) issues += IrisCapabilityIssue(IrisCapabilityIssueCode.DUPLICATE_CAPABILITY_ID, moduleId, id, "duplicate capability id $id")
        }
        return result
    }

    private fun checkIdentity(
        id: String,
        version: IrisCapabilityVersion,
        labelKey: String,
        descriptionKey: String,
        moduleId: IrisModuleId,
        issues: MutableList<IrisCapabilityIssue>,
    ) {
        if (!id.isNotBlank()) issues += IrisCapabilityIssue(IrisCapabilityIssueCode.BLANK_CAPABILITY_ID, moduleId, id, "capability id is blank")
        if (version.major < 1 || version.minor < 0) issues += IrisCapabilityIssue(IrisCapabilityIssueCode.INVALID_VERSION, moduleId, id, "invalid version $version")
        if (!labelKey.isNotBlank()) issues += IrisCapabilityIssue(IrisCapabilityIssueCode.BLANK_LABEL_KEY, moduleId, id, "label key is blank")
        if (!descriptionKey.isNotBlank()) issues += IrisCapabilityIssue(IrisCapabilityIssueCode.BLANK_LABEL_KEY, moduleId, id, "description key is blank")
    }

    private fun validateType(
        type: IrisTypeSpec,
        moduleId: IrisModuleId,
        id: String,
        path: String,
        issues: MutableList<IrisCapabilityIssue>,
    ) {
        fun bad(detail: String) { issues += IrisCapabilityIssue(IrisCapabilityIssueCode.INVALID_TYPE, moduleId, id, "$path: $detail") }
        when (type) {
            IrisTypeSpec.Any, IrisTypeSpec.AnyQuantity -> Unit
            is IrisTypeSpec.Quantity -> {
                if (!type.dimension.isNotBlank()) bad("quantity dimension is blank")
                if (type.allowedUnits.isEmpty() || type.allowedUnits.any { !it.isNotBlank() }) bad("quantity units are blank")
                if (type.preferredUnit !in type.allowedUnits) bad("preferred unit is not in allowed units")
            }
            is IrisTypeSpec.Instant -> if (!type.timeScale.isNotBlank()) bad("instant time scale is blank")
            IrisTypeSpec.Duration, IrisTypeSpec.Flag -> Unit
            is IrisTypeSpec.Text -> if (type.maxLength <= 0 || type.allowedValues.any { it.length > type.maxLength }) bad("text bounds are invalid")
            is IrisTypeSpec.Record -> {
                if (type.fields.isEmpty()) bad("record has no fields")
                val names = mutableSetOf<String>()
                type.fields.forEach { field ->
                    if (!field.name.isNotBlank() || !names.add(field.name)) bad("record field name is blank or duplicated")
                    validateType(field.type, moduleId, id, "$path.${field.name}", issues)
                }
            }
            is IrisTypeSpec.SequenceOf -> {
                if (type.maxItems <= 0) bad("sequence bound must be positive")
                validateType(type.element, moduleId, id, "$path[]", issues)
            }
        }
    }

    private fun validateBudget(
        budget: IrisComputeBudget,
        moduleId: IrisModuleId,
        id: String,
        issues: MutableList<IrisCapabilityIssue>,
    ) {
        if (budget.maxInputItems <= 0 || budget.maxOperations <= 0 || budget.maxMemoryBytes <= 0 || budget.maxDurationMillis <= 0) {
            issues += IrisCapabilityIssue(IrisCapabilityIssueCode.INVALID_BUDGET, moduleId, id, "compute budget must be positive")
        }
    }

    private fun validateGraph(
        owner: IrisComputationDescriptor,
        graph: IrisComputationGraph,
        index: Map<IrisComputationId, IrisComputationDescriptor>,
        resourceIds: Set<IrisResourceId>,
        moduleId: IrisModuleId,
        issues: MutableList<IrisCapabilityIssue>,
    ) {
        fun bad(code: IrisCapabilityIssueCode, detail: String) {
            issues += IrisCapabilityIssue(code, moduleId, owner.id.value, "$detail")
        }
        if (!graph.graphId.isNotBlank() || graph.nodes.isEmpty()) {
            bad(IrisCapabilityIssueCode.EMPTY_COMPOSITE, "composite graph is empty or unnamed")
            return
        }
        val nodeIds = graph.nodes.map { it.nodeId }.toSet()
        val nodesById = graph.nodes.associateBy { it.nodeId }
        if (nodeIds.size != graph.nodes.size || graph.nodes.any { !it.nodeId.isNotBlank() }) {
            bad(IrisCapabilityIssueCode.DUPLICATE_COMPOSITE_NODE, "node ids must be nonblank and unique")
            return
        }
        if (graph.outputNodeId !in nodeIds) bad(IrisCapabilityIssueCode.MISSING_COMPOSITE_OUTPUT, "output node ${graph.outputNodeId} is not declared")
        val ownerInputFields = (owner.inputType as? IrisTypeSpec.Record)?.fields?.associateBy { it.name }.orEmpty()
        val ownerResourceInputs = owner.resourceInputs.map { it.name }.toSet()

        graph.nodes.forEach { node ->
            val target = index[node.computationId]?.takeIf { it.version == node.version }
            if (target == null) {
                bad(IrisCapabilityIssueCode.UNKNOWN_COMPOSITE_NODE, "node ${node.nodeId} references unknown computation ${node.computationId.value}@${node.version}")
            } else {
                val expectedFields = (target.inputType as? IrisTypeSpec.Record)?.fields?.associateBy { it.name }.orEmpty()
                val unknown = node.parameters.keys - expectedFields.keys
                if (unknown.isNotEmpty()) bad(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT, "node ${node.nodeId} has unknown parameters ${unknown.sorted().joinToString(",")}")
                val missing = expectedFields.values.filter { it.required && it.name !in node.parameters }.map { it.name }
                if (missing.isNotEmpty()) bad(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT, "node ${node.nodeId} is missing required parameters ${missing.sorted().joinToString(",")}")
                node.parameters.forEach { (parameter, argument) ->
                    val expected = expectedFields[parameter]?.type
                    when (argument) {
                        is IrisPlanArgument.Parameter -> {
                            val source = ownerInputFields[argument.field]
                            if (source == null) bad(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT, "node ${node.nodeId} reads unknown request parameter ${argument.field}")
                            else if (expected != null && source.type != expected) bad(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT, "node ${node.nodeId} parameter $parameter has incompatible type")
                        }
                        is IrisPlanArgument.Resource -> {
                            if (argument.input !in ownerResourceInputs) bad(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT, "node ${node.nodeId} reads unknown resource input ${argument.input}")
                            val requirement = owner.resourceInputs.firstOrNull { it.name == argument.input }
                            if (requirement != null && requirement.resourceId !in resourceIds) bad(IrisCapabilityIssueCode.DANGLING_RESOURCE_REFERENCE, "node ${node.nodeId} resource input is unknown")
                        }
                        is IrisPlanArgument.Previous -> {
                            val referenced = nodesById[argument.nodeId]
                            if (referenced == null) {
                                bad(IrisCapabilityIssueCode.UNKNOWN_COMPOSITE_NODE, "node ${node.nodeId} references unknown node ${argument.nodeId}")
                            } else {
                                val previousType = index[referenced.computationId]?.takeIf { it.version == referenced.version }?.outputType?.fields?.firstOrNull { it.name == argument.field }?.type
                                if (previousType == null) bad(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT, "node ${node.nodeId} reads missing output ${argument.nodeId}.${argument.field}")
                                else if (expected != null && previousType != expected) bad(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT, "node ${node.nodeId} parameter $parameter has incompatible previous-output type")
                            }
                        }
                        is IrisPlanArgument.Literal -> if (expected != null) {
                            val violations = IrisPayloadRules.validate(expected, argument.value)
                            if (violations.isNotEmpty()) bad(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT, "node ${node.nodeId} literal for $parameter: ${violations.first().message}")
                        }
                    }
                }
            }
        }

        val outputNode = nodesById[graph.outputNodeId]
        val outputTarget = outputNode?.let { index[it.computationId]?.takeIf { descriptor -> descriptor.version == it.version } }
        if (outputTarget != null && outputTarget.outputType != owner.outputType) {
            bad(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT, "output node schema does not match the composite output schema")
        }

        val dependencies = graph.nodes.associate { node ->
            node.nodeId to node.parameters.values.filterIsInstance<IrisPlanArgument.Previous>().map { it.nodeId }.toSet()
        }
        if (hasCycle(dependencies)) bad(IrisCapabilityIssueCode.COMPUTATION_CYCLE, "composite graph contains a cycle")
    }

    private fun hasCycle(edges: Map<String, Set<String>>): Boolean {
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun visit(node: String): Boolean {
            if (node in visiting) return true
            if (node in visited) return false
            visiting += node
            if (edges[node].orEmpty().any { next -> next in edges && visit(next) }) return true
            visiting -= node
            visited += node
            return false
        }
        return edges.keys.any { visit(it) }
    }

    private fun detectGlobalComputationCycles(
        computations: List<Pair<IrisModuleId, IrisComputationDescriptor>>,
        issues: MutableList<IrisCapabilityIssue>,
    ) {
        val edges = computations.associate { (_, descriptor) ->
            descriptor.id.value to descriptor.graph?.nodes?.map { it.computationId.value }?.toSet().orEmpty()
        }
        fun reaches(start: String, current: String, path: MutableSet<String>): Boolean {
            if (current == start) return true
            if (!path.add(current)) return false
            val found = edges[current].orEmpty().any { next -> reaches(start, next, path) }
            path -= current
            return found
        }
        computations.forEach { (moduleId, descriptor) ->
            if (descriptor.kind == IrisComputationKind.COMPOSITE_METHOD && edges[descriptor.id.value].orEmpty().any { next -> reaches(descriptor.id.value, next, mutableSetOf()) }) {
                issues += IrisCapabilityIssue(IrisCapabilityIssueCode.COMPUTATION_CYCLE, moduleId, descriptor.id.value, "composite computation reaches itself through another computation")
            }
        }
    }
}

object IrisPayloadRules {
    fun isAcceptableValue(value: IrisValue): Boolean = when (value) {
        is IrisValue.Quantity -> value.value.isFinite() && value.unit.isNotBlank() && (value.uncertainty == null || (value.uncertainty.isFinite() && value.uncertainty >= 0.0))
        is IrisValue.Instant -> value.timeScale.isNotBlank() && value.epochMillis >= 0
        is IrisValue.Duration -> value.seconds.isFinite() && value.seconds >= 0.0
        is IrisValue.Flag -> true
        is IrisValue.Text -> true
        is IrisValue.Record -> value.fields.all { (name, field) -> name.isNotBlank() && isAcceptableValue(field) }
        is IrisValue.Sequence -> value.values.all(::isAcceptableValue)
    }

    fun validate(type: IrisTypeSpec, value: IrisValue, path: String = "$"): List<IrisContractViolation> {
        val result = mutableListOf<IrisContractViolation>()
        fun reject(message: String) { result += IrisContractViolation(path, message) }
        if (!isAcceptableValue(value)) {
            reject("value contains a non-finite number, negative duration or other invalid payload")
            return result
        }
        when (type) {
            IrisTypeSpec.Any -> Unit
            IrisTypeSpec.AnyQuantity -> if (value !is IrisValue.Quantity) reject("expected any physical quantity")
            is IrisTypeSpec.Quantity -> {
                if (value !is IrisValue.Quantity) reject("expected quantity, got ${value::class.simpleName}")
                else if (value.unit !in type.allowedUnits) reject("unit ${value.unit} is not accepted by ${type.dimension}")
            }
            is IrisTypeSpec.Instant -> if (value !is IrisValue.Instant || value.timeScale != type.timeScale) reject("expected instant in ${type.timeScale}")
            IrisTypeSpec.Duration -> if (value !is IrisValue.Duration) reject("expected duration")
            IrisTypeSpec.Flag -> if (value !is IrisValue.Flag) reject("expected flag")
            is IrisTypeSpec.Text -> {
                if (value !is IrisValue.Text) reject("expected text")
                else if (value.value.length > type.maxLength) reject("text exceeds ${type.maxLength} characters")
                else if (type.allowedValues.isNotEmpty() && value.value !in type.allowedValues) reject("text is outside declared choices")
            }
            is IrisTypeSpec.Record -> {
                if (value !is IrisValue.Record) reject("expected record")
                else {
                    val declared = type.fields.associateBy { it.name }
                    val unknown = value.fields.keys - declared.keys
                    if (unknown.isNotEmpty()) reject("record contains undeclared fields: ${unknown.sorted().joinToString(",")}")
                    type.fields.forEach { field ->
                        val child = value.fields[field.name]
                        if (child == null) {
                            if (field.required) result += IrisContractViolation("$path.${field.name}", "missing required field ${field.name}")
                        } else result += validate(field.type, child, "$path.${field.name}")
                    }
                }
            }
            is IrisTypeSpec.SequenceOf -> {
                if (value !is IrisValue.Sequence) reject("expected sequence")
                else if (value.values.size > type.maxItems) reject("sequence exceeds ${type.maxItems} items")
                else value.values.forEachIndexed { index, item -> result += validate(type.element, item, "$path[$index]") }
            }
        }
        return result
    }

    fun validateEvidence(evidence: IrisEvidence): List<IrisContractViolation> {
        val result = mutableListOf<IrisContractViolation>()
        if (!evidence.source.isNotBlank()) result += IrisContractViolation("$.evidence.source", "evidence source is blank")
        if (evidence.sampledAtEpochMs < 0) result += IrisContractViolation("$.evidence.sampledAtEpochMs", "sampling time is negative")
        if (evidence.basis == IrisResultBasis.POLICY_VERDICT && evidence.policy == null) {
            result += IrisContractViolation("$.evidence.policy", "policy verdict must retain the applied policy and version")
        }
        evidence.policy?.let { policy ->
            if (!policy.id.value.isNotBlank() || policy.version.major < 1 || !policy.source.isNotBlank()) {
                result += IrisContractViolation("$.evidence.policy", "policy evidence is incomplete")
            }
        }
        evidence.assumptions.forEachIndexed { index, item ->
            if (!item.isNotBlank()) result += IrisContractViolation("$.evidence.assumptions[$index]", "assumption is blank")
        }
        evidence.limitations.forEachIndexed { index, item ->
            if (!item.isNotBlank()) result += IrisContractViolation("$.evidence.limitations[$index]", "limitation is blank")
        }
        return result
    }

    fun filterFieldsForAccess(type: IrisTypeSpec.Record, value: IrisValue.Record, access: IrisAccessLevel): IrisValue.Record {
        val fields = type.fields.mapNotNull { field ->
            val child = value.fields[field.name] ?: return@mapNotNull null
            if (field.disclosure.ordinal > access.ordinal) return@mapNotNull null
            val filtered = when (val childType = field.type) {
                is IrisTypeSpec.Record -> (child as? IrisValue.Record)?.let { filterFieldsForAccess(childType, it, access) } ?: child
                is IrisTypeSpec.SequenceOf -> {
                    val elementType = childType.element as? IrisTypeSpec.Record
                    if (elementType != null && child is IrisValue.Sequence) {
                        IrisValue.Sequence(child.values.map { item -> (item as? IrisValue.Record)?.let { filterFieldsForAccess(elementType, it, access) } ?: item })
                    } else child
                }
                else -> child
            }
            field.name to filtered
        }.toMap()
        return IrisValue.Record(fields)
    }
}
