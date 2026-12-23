package com.indigo.mobileobservatory.iris.capability

import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IrisCapabilityContractTest {
    @Test
    fun validModuleCompletesDiscoveryReadComputePrepareCommitAndObserve() {
        val fixture = SimulationFixture()
        val dispatcher = IrisCapabilityDispatcher(listOf(fixture.module()), nowMillis = { 1_000L })
        val host = context(IrisAuthority.HOST)
        val viewer = context(IrisAuthority.VIEWER)

        runImmediate {
            val discovered = dispatcher.discover(IrisDiscoveryQuery("exposure"), host).success()
            assertEquals(listOf("sim.exposure.feature"), discovered.catalog.features.map { it.id.value })
            assertEquals(listOf("sim.exposure.state"), discovered.catalog.resources.map { it.id.value })
            assertEquals(listOf("sim.exposure.set"), discovered.catalog.actions.map { it.id.value })
            assertEquals(
                listOf("sim.exposure.total"),
                discovered.catalog.computations.map { it.id.value },
            )
            assertEquals(0, fixture.readCalls)
            assertEquals(0, fixture.computeCalls)

            val viewerCatalog = dispatcher.discover(IrisDiscoveryQuery("exposure"), viewer).success().catalog
            assertTrue(viewerCatalog.resources.any { it.id == RESOURCE_ID })
            assertFalse(viewerCatalog.actions.any { it.id == ACTION_ID })
            assertTrue(viewerCatalog.computations.any { it.id == COMPUTATION_ID })

            val liveCatalog = dispatcher.discover(
                IrisDiscoveryQuery("exposure"),
                context(IrisAuthority.LIVE_VIEWER, surface = IrisSurface.PUBLIC_LIVE),
            ).success().catalog
            assertTrue(liveCatalog.features.isEmpty())
            assertTrue(liveCatalog.resources.isEmpty())
            assertTrue(liveCatalog.actions.isEmpty())
            assertTrue(liveCatalog.computations.isEmpty())

            val hostState = dispatcher.read(IrisReadRequest(IrisResourceRef(RESOURCE_ID)), host).success()
            val hostFields = (hostState.value as IrisValue.Record).fields
            assertEquals(3, hostFields.size)
            assertEquals(7L, hostState.revision)
            assertEquals(1, fixture.readCalls)

            val viewerState = dispatcher.read(IrisReadRequest(IrisResourceRef(RESOURCE_ID)), viewer).success()
            assertEquals(setOf("exposure"), (viewerState.value as IrisValue.Record).fields.keys)
            assertEquals(IrisResourceValidity.PARTIAL, viewerState.validity)
            val viewerHidden = dispatcher.read(
                IrisReadRequest(IrisResourceRef(RESOURCE_ID), fields = setOf("deviceSerial")),
                viewer,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.PERMISSION_DENIED, viewerHidden.code)
            val staleRevision = dispatcher.read(
                IrisReadRequest(IrisResourceRef(RESOURCE_ID, expectedRevision = 6)),
                host,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.CONFLICT, staleRevision.code)

            val calculated = dispatcher.compute(
                IrisComputeRequest(
                    IrisComputeInvocation.Registered(
                        IrisComputeMethodInvocation(
                            computationId = COMPUTATION_ID,
                            expectedVersion = VERSION,
                            parameters = countParameters(count = 3.0, each = 90.0, unit = "s"),
                        )
                    )
                ),
                host,
            ).success()
            assertTrue(calculated is IrisComputeResult.Completed)
            val total = (calculated.value.fields.getValue("total") as IrisValue.Quantity)
            assertEquals(270.0, total.value, 1e-12)
            assertEquals("s", total.unit)
            assertEquals(IrisResultBasis.DERIVED, calculated.evidence.basis)
            assertEquals(1, fixture.computeCalls)

            val invalidUnit = dispatcher.compute(
                IrisComputeRequest(
                    IrisComputeInvocation.Registered(
                        IrisComputeMethodInvocation(
                            computationId = COMPUTATION_ID,
                            expectedVersion = VERSION,
                            parameters = countParameters(count = 3.0, each = 90.0, unit = "frames"),
                        )
                    )
                ),
                host,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.INVALID_INPUT, invalidUnit.code)
            assertEquals(1, fixture.computeCalls)

            val prepare = dispatcher.prepare(
                IrisPrepareRequest(
                    actionId = ACTION_ID,
                    expectedVersion = VERSION,
                    parameters = exposureParameters(5.0),
                    resources = mapOf("device" to IrisResourceRef(RESOURCE_ID, expectedRevision = 7)),
                ),
                host,
            ).success()
            assertTrue(prepare is IrisPrepareResult.Ready)
            val proposal = prepare.proposal
            assertEquals(ACTION_ID, proposal.actionId)
            assertEquals(listOf("camera.exposure"), proposal.impacts.map { it.changeKey })
            val proof = proposal.confirmationProof ?: error("confirmation proof was not issued")
            assertFalse(proof.toString().contains("sim-proof-"))

            val wrongProof = dispatcher.commit(
                IrisCommitRequest(ACTION_ID, proposal.proposalId, VERSION, "command-1", IrisConfirmationProof.issue("wrong")),
                host,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.PERMISSION_DENIED, wrongProof.code)
            assertEquals(0, fixture.commitCalls)

            val accepted = dispatcher.commit(
                IrisCommitRequest(ACTION_ID, proposal.proposalId, VERSION, "command-1", proof),
                host,
            ).success()
            assertTrue(accepted is IrisCommitResult.Accepted)
            assertEquals("operation-1", accepted.operationId)
            assertEquals(1, fixture.commitCalls)

            val duplicate = dispatcher.commit(
                IrisCommitRequest(ACTION_ID, proposal.proposalId, VERSION, "command-1", proof),
                host,
            ).success()
            assertEquals(accepted, duplicate)
            assertEquals(1, fixture.commitCalls)
            val reusedId = dispatcher.commit(
                IrisCommitRequest(ACTION_ID, proposal.proposalId, VERSION, "command-1", proof).copy(proposalId = "different"),
                host,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.CONFLICT, reusedId.code)

            val wrongScope = dispatcher.observe(
                IrisObserveRequest(IrisObservedKind.ACTION, "operation-1"),
                host.copy(scopeKey = "another-session"),
            ).failure()
            assertEquals(IrisCapabilityErrorCode.NOT_FOUND, wrongScope.code)
            val wrongKind = dispatcher.observe(
                IrisObserveRequest(IrisObservedKind.COMPUTATION, "operation-1"),
                host,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.INVALID_INPUT, wrongKind.code)

            val running = dispatcher.observe(
                IrisObserveRequest(IrisObservedKind.ACTION, "operation-1"),
                host,
            ).success()
            assertTrue(running is IrisObserveResult.Running)
            assertEquals(1L, running.sequence)
            assertEquals(0.5, running.progress)
            val completed = dispatcher.observe(
                IrisObserveRequest(IrisObservedKind.ACTION, "operation-1", afterSequence = 1),
                host,
            ).success()
            assertTrue(completed is IrisObserveResult.Completed)
            val readBack = (completed.result.value as IrisValue.Record).fields.getValue("newExposure") as IrisValue.Quantity
            assertEquals(5.0, readBack.value)
            assertEquals("s", readBack.unit)

            val expired = dispatcher.prepare(
                IrisPrepareRequest(
                    actionId = ACTION_ID,
                    expectedVersion = VERSION,
                    parameters = exposureParameters(999.0),
                ),
                host,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.EXPIRED, expired.code)
        }
    }

    @Test
    fun computeAsyncAndCompositionBoundariesAreExplicit() {
        val fixture = SimulationFixture()
        val dispatcher = IrisCapabilityDispatcher(listOf(fixture.module()), nowMillis = { 1_000L })
        val host = context(IrisAuthority.HOST)
        runImmediate {
            val accepted = dispatcher.compute(
                IrisComputeRequest(
                    IrisComputeInvocation.Registered(
                        IrisComputeMethodInvocation(COMPUTATION_ID, VERSION, countParameters(99.0, 10.0, "s"))
                    )
                ),
                host,
            ).success()
            assertTrue(accepted is IrisComputeResult.Accepted)
            assertEquals("compute-job-1", accepted.jobId)

            val running = dispatcher.observe(
                IrisObserveRequest(IrisObservedKind.COMPUTATION, accepted.jobId),
                host,
            ).success()
            assertTrue(running is IrisObserveResult.Running)
            val completed = dispatcher.observe(
                IrisObserveRequest(IrisObservedKind.COMPUTATION, accepted.jobId, afterSequence = 1),
                host,
            ).success()
            assertTrue(completed is IrisObserveResult.Completed)
            assertEquals(990.0, ((completed.result.value as IrisValue.Record).fields.getValue("total") as IrisValue.Quantity).value)

            val composite = dispatcher.compute(
                IrisComputeRequest(
                    IrisComputeInvocation.Registered(
                        IrisComputeMethodInvocation(COMPOSITE_ID, VERSION, countParameters(3.0, 30.0, "s"))
                    )
                ),
                host,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.UNAVAILABLE, composite.code)

            val plan = IrisComputePlanInvocation(
                graph = fixture.compositeGraph,
                parameters = countParameters(3.0, 30.0, "s"),
            )
            val planned = dispatcher.compute(IrisComputeRequest(IrisComputeInvocation.Plan(plan)), host).failure()
            assertEquals(IrisCapabilityErrorCode.UNAVAILABLE, planned.code)

            val policyRejected = dispatcher.compute(
                IrisComputeRequest(
                    IrisComputeInvocation.Registered(
                        IrisComputeMethodInvocation(
                            COMPUTATION_ID,
                            VERSION,
                            countParameters(3.0, 30.0, "s"),
                            policy = IrisPolicyReference(POLICY_ID, VERSION),
                        )
                    )
                ),
                host,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.INVALID_INPUT, policyRejected.code)
            assertEquals(1, fixture.computeCalls)
        }
    }

    @Test
    fun requestedPolicyRequiresMatchingEvidence() {
        val reference = IrisPolicyReference(POLICY_ID, VERSION, "sim.policy")
        val request = IrisComputeRequest(
            IrisComputeInvocation.Registered(
                IrisComputeMethodInvocation(
                    COMPUTATION_ID,
                    VERSION,
                    countParameters(3.0, 30.0, "s"),
                    policy = reference,
                )
            )
        )
        runImmediate {
            val missingFixture = SimulationFixture(policyAllowed = true)
            val missing = IrisCapabilityDispatcher(listOf(missingFixture.module()), nowMillis = { 1_000L })
                .compute(request, context(IrisAuthority.HOST))
                .failure()
            assertEquals(IrisCapabilityErrorCode.MISSING_EVIDENCE, missing.code)
            assertEquals("iris.capability.missing_policy_evidence", missing.messageKey)
            assertEquals("evidence.policy", missing.field)

            val policy = IrisPolicyEvidence(POLICY_ID, VERSION, "sim.policy")
            val matchingFixture = SimulationFixture(policyAllowed = true, policyEvidence = policy)
            val completed = IrisCapabilityDispatcher(listOf(matchingFixture.module()), nowMillis = { 1_000L })
                .compute(request, context(IrisAuthority.HOST))
                .success() as IrisComputeResult.Completed
            assertEquals(policy, completed.evidence.policy)
        }
    }

    @Test
    fun cacheUsesRevisionBoundKeysAndCancelInvalidatesAsyncJobs() {
        val fixture = SimulationFixture()
        var now = 1_000L
        val dispatcher = IrisCapabilityDispatcher(
            listOf(fixture.module()),
            nowMillis = { now },
            cacheTtlMillis = 60_000L,
        )
        val host = context(IrisAuthority.HOST)
        val request = IrisComputeRequest(
            IrisComputeInvocation.Registered(
                IrisComputeMethodInvocation(COMPUTATION_ID, VERSION, countParameters(3.0, 10.0, "s"))
            )
        )
        runImmediate {
            val first = dispatcher.compute(request, host).success() as IrisComputeResult.Completed
            val second = dispatcher.compute(request, host).success() as IrisComputeResult.Completed
            assertEquals(first, second)
            assertEquals(1, fixture.computeCalls)

            now += 60_000L
            dispatcher.compute(request, host).success()
            assertEquals(2, fixture.computeCalls)

            val async = dispatcher.compute(
                IrisComputeRequest(
                    IrisComputeInvocation.Registered(
                        IrisComputeMethodInvocation(COMPUTATION_ID, VERSION, countParameters(99.0, 10.0, "s"))
                    )
                ),
                host,
            ).success() as IrisComputeResult.Accepted
            val wrongKind = dispatcher.cancel(IrisCancelRequest(IrisObservedKind.ACTION, async.jobId), host).failure()
            assertEquals(IrisCapabilityErrorCode.INVALID_INPUT, wrongKind.code)
            val cancelled = dispatcher.cancel(IrisCancelRequest(IrisObservedKind.COMPUTATION, async.jobId), host).success()
            assertTrue(cancelled.cancelled)
            assertEquals(1, fixture.cancelCalls)
            val afterCancel = dispatcher.observe(
                IrisObserveRequest(IrisObservedKind.COMPUTATION, async.jobId),
                host,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.NOT_FOUND, afterCancel.code)
        }
    }

    @Test
    fun controlGenerationChangesInvalidatePreparedActionsAndOwnedJobs() {
        val fixture = SimulationFixture()
        val dispatcher = IrisCapabilityDispatcher(listOf(fixture.module()), nowMillis = { 1_000L })
        val generationOne = context(IrisAuthority.CONTROLLER, controlGeneration = 11L)
        val generationTwo = generationOne.copy(controlGeneration = 12L)
        runImmediate {
            val prepared = dispatcher.prepare(
                IrisPrepareRequest(ACTION_ID, VERSION, exposureParameters(5.0)),
                generationOne,
            ).success() as IrisPrepareResult.Ready
            val lostProposal = dispatcher.commit(
                IrisCommitRequest(
                    ACTION_ID,
                    prepared.proposal.proposalId,
                    VERSION,
                    "command-gen-1",
                    prepared.proposal.confirmationProof,
                ),
                generationTwo,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.PERMISSION_DENIED, lostProposal.code)
            assertEquals("iris.capability.control_generation_changed", lostProposal.messageKey)
            assertEquals(0, fixture.commitCalls)

            val accepted = dispatcher.compute(
                IrisComputeRequest(
                    IrisComputeInvocation.Registered(
                        IrisComputeMethodInvocation(COMPUTATION_ID, VERSION, countParameters(99.0, 10.0, "s"))
                    )
                ),
                generationOne,
            ).success() as IrisComputeResult.Accepted
            val lostJob = dispatcher.observe(
                IrisObserveRequest(IrisObservedKind.COMPUTATION, accepted.jobId),
                generationTwo,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.NOT_FOUND, lostJob.code)
            val lostCancel = dispatcher.cancel(
                IrisCancelRequest(IrisObservedKind.COMPUTATION, accepted.jobId),
                generationTwo,
            ).failure()
            assertEquals(IrisCapabilityErrorCode.NOT_FOUND, lostCancel.code)
        }
    }

    @Test
    fun commandIdsAreScopedToControlGenerationAndPrunedAfterRetention() {
        val fixture = SimulationFixture()
        var now = 1_000L
        val dispatcher = IrisCapabilityDispatcher(
            listOf(fixture.module()),
            nowMillis = { now },
            commandRetentionMillis = 500L,
        )
        val base = context(IrisAuthority.HOST, controlGeneration = 1L)
        runImmediate {
            suspend fun prepareAndCommit(context: IrisCallContext, commandId: String) {
                val prepared = dispatcher.prepare(
                    IrisPrepareRequest(ACTION_ID, VERSION, exposureParameters(5.0)),
                    context,
                ).success() as IrisPrepareResult.Ready
                val committed = dispatcher.commit(
                    IrisCommitRequest(
                        ACTION_ID,
                        prepared.proposal.proposalId,
                        VERSION,
                        commandId,
                        prepared.proposal.confirmationProof,
                    ),
                    context,
                ).success()
                assertTrue(committed is IrisCommitResult.Accepted)
            }
            val stale = dispatcher.prepare(
                IrisPrepareRequest(ACTION_ID, VERSION, exposureParameters(5.0)),
                base,
            ).success() as IrisPrepareResult.Ready
            val staleCommit = dispatcher.commit(
                IrisCommitRequest(
                    ACTION_ID,
                    stale.proposal.proposalId,
                    VERSION,
                    "command-stale",
                    stale.proposal.confirmationProof,
                ),
                base.copy(controlGeneration = 2L),
            ).failure()
            assertEquals(IrisCapabilityErrorCode.PERMISSION_DENIED, staleCommit.code)
            assertEquals(0, fixture.commitCalls)

            prepareAndCommit(base, "command-1")
            assertEquals(1, fixture.commitCalls)
            prepareAndCommit(base.copy(controlGeneration = 2L), "command-1")
            assertEquals(2, fixture.commitCalls)

            val invalidId = dispatcher.commit(
                IrisCommitRequest(ACTION_ID, "proposal-missing", VERSION, "bad id!"),
                base.copy(controlGeneration = 3L),
            ).failure()
            assertEquals(IrisCapabilityErrorCode.INVALID_INPUT, invalidId.code)

            now += 600L
            val prepared = dispatcher.prepare(
                IrisPrepareRequest(ACTION_ID, VERSION, exposureParameters(4.0)),
                base.copy(controlGeneration = 4L),
            ).success() as IrisPrepareResult.Ready
            val reusedAfterRetention = dispatcher.commit(
                IrisCommitRequest(
                    ACTION_ID,
                    prepared.proposal.proposalId,
                    VERSION,
                    "command-1",
                    prepared.proposal.confirmationProof,
                ),
                base.copy(controlGeneration = 4L),
            ).success()
            assertTrue(reusedAfterRetention is IrisCommitResult.Accepted)
            assertEquals(3, fixture.commitCalls)
        }
    }

    @Test
    fun auditDetectsMissingHandlersOrphansDanglingReferencesAndDuplicateIds() {
        val fixture = SimulationFixture()
        val valid = fixture.module()
        assertEquals(emptyList(), IrisCapabilityAudit.inspect(listOf(valid)))
        val validCoverage = listOf(IrisCoverageExpectation(FEATURE_ID, FIXTURE_SURFACES, "iris.sim.required"))
        assertEquals(emptyList(), IrisCapabilityAudit.inspect(listOf(valid), validCoverage))

        val invalidBindings = valid.copy(
            bindings = valid.bindings.copy(
                resources = mapOf(RESOURCE_ID to IrisResourceBinding()),
                actions = mapOf(
                    ACTION_ID to IrisActionBinding(
                        prepare = fixture.actionBinding.prepare,
                        commit = fixture.actionBinding.commit,
                    ),
                    IrisActionId("sim.orphan") to IrisActionBinding(),
                ),
                computations = mapOf(
                    COMPUTATION_ID to IrisComputationBinding(),
                    IrisComputationId("sim.orphan.compute") to IrisComputationBinding(),
                ),
            )
        )
        val bindingCodes = IrisCapabilityAudit.inspect(listOf(invalidBindings)).map { it.code }.toSet()
        assertTrue(IrisCapabilityIssueCode.UNBOUND_RESOURCE_HANDLER in bindingCodes)
        assertTrue(IrisCapabilityIssueCode.UNBOUND_ACTION_OBSERVE in bindingCodes)
        assertTrue(IrisCapabilityIssueCode.UNBOUND_COMPUTATION_KERNEL in bindingCodes)
        assertTrue(IrisCapabilityIssueCode.UNBOUND_COMPUTATION_OBSERVE in bindingCodes)
        assertTrue(IrisCapabilityIssueCode.ORPHAN_BINDING in bindingCodes)
        assertTrue(IrisCapabilityIssueCode.EMPTY_BINDING in bindingCodes)

        val feature = valid.features.single().copy(
            resourceIds = setOf(RESOURCE_ID, IrisResourceId("missing.resource")),
            actionIds = setOf(ACTION_ID, IrisActionId("missing.action")),
            computationIds = setOf(COMPUTATION_ID, IrisComputationId("missing.compute")),
        )
        val dangling = IrisCapabilityAudit.inspect(listOf(valid.copy(features = listOf(feature)))).map { it.code }.toSet()
        assertTrue(IrisCapabilityIssueCode.DANGLING_RESOURCE_REFERENCE in dangling)
        assertTrue(IrisCapabilityIssueCode.DANGLING_ACTION_REFERENCE in dangling)
        assertTrue(IrisCapabilityIssueCode.DANGLING_COMPUTATION_REFERENCE in dangling)

        val duplicate = valid.copy(resources = listOf(valid.resources.single(), valid.resources.single()))
        val duplicateCodes = IrisCapabilityAudit.inspect(listOf(duplicate)).map { it.code }
        assertTrue(IrisCapabilityIssueCode.DUPLICATE_CAPABILITY_ID in duplicateCodes)

        val badCoverage = IrisCapabilityAudit.inspect(
            listOf(valid),
            listOf(
                IrisCoverageExpectation(FEATURE_ID, FIXTURE_SURFACES + IrisSurface.PUBLIC_LIVE, "iris.sim.live"),
                IrisCoverageExpectation(IrisFeatureId("sim.missing"), FIXTURE_SURFACES, "iris.sim.missing"),
            ),
        ).map { it.code }.toSet()
        assertTrue(IrisCapabilityIssueCode.MISSING_COVERAGE_SURFACE in badCoverage)
        assertTrue(IrisCapabilityIssueCode.MISSING_COVERAGE_FEATURE in badCoverage)
    }

    @Test
    fun auditRejectsUnknownIncompatibleAndCyclicComputationGraphs() {
        val fixture = SimulationFixture()
        val valid = fixture.module()
        val composite = valid.computations.first { it.id == COMPOSITE_ID }
        fun codes(descriptor: IrisComputationDescriptor): Set<IrisCapabilityIssueCode> =
            IrisCapabilityAudit.inspect(
                listOf(valid.copy(computations = valid.computations.map { if (it.id == COMPOSITE_ID) descriptor else it }))
            ).map { it.code }.toSet()

        val unknownNode = composite.copy(
            graph = IrisComputationGraph(
                "plan.unknown",
                listOf(IrisComputationNode("total", IrisComputationId("missing.kernel"), VERSION)),
                "total",
            )
        )
        assertTrue(IrisCapabilityIssueCode.UNKNOWN_COMPOSITE_NODE in codes(unknownNode))

        val cyclic = composite.copy(
            graph = IrisComputationGraph(
                "plan.cycle",
                listOf(
                    IrisComputationNode(
                        "total", COMPOSITE_ID, VERSION,
                        mapOf("count" to IrisPlanArgument.Parameter("count"), "each" to IrisPlanArgument.Parameter("each")),
                    )
                ),
                "total",
            )
        )
        assertTrue(IrisCapabilityIssueCode.COMPUTATION_CYCLE in codes(cyclic))

        val incompatible = composite.copy(
            graph = IrisComputationGraph(
                "plan.types",
                listOf(
                    IrisComputationNode(
                        "total", COMPUTATION_ID, VERSION,
                        mapOf("count" to IrisPlanArgument.Parameter("each"), "each" to IrisPlanArgument.Parameter("count")),
                    )
                ),
                "total",
            )
        )
        assertTrue(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT in codes(incompatible))

        val swappedOutput = composite.copy(
            outputType = IrisTypeSpec.Record(listOf(IrisFieldSpec("wrong", TIME_QUANTITY))),
        )
        assertTrue(IrisCapabilityIssueCode.INVALID_PLAN_ARGUMENT in codes(swappedOutput))
    }

    @Test
    fun baselineInventoryNamesProductDomainsAndReportsUnregisteredCoverage() {
        val expected = IrisBaselineInventory.coverage.map { it.featureId.value }.toSet()
        assertEquals(20, expected.size)
        assertTrue("iris.feature.settings-remote" in expected)
        assertTrue("iris.feature.capture" in expected)
        assertTrue("iris.feature.live-broadcast" in expected)

        val missing = IrisCapabilityAudit.inspect(emptyList(), IrisBaselineInventory.coverage)
        assertEquals(IrisBaselineInventory.coverage.size, missing.size)
        assertTrue(missing.all { it.code == IrisCapabilityIssueCode.MISSING_COVERAGE_FEATURE })
        val remoteSettings = IrisBaselineInventory.coverage.first { it.featureId.value == "iris.feature.settings-remote" }
        assertEquals(setOf(IrisSurface.ANDROID_HOST), remoteSettings.requiredSurfaces)
        assertEquals(
            emptyList(),
            IrisCapabilityAudit.inspect(
                listOf(IrisApplicationFeatureModule.featureRegistration()),
                IrisBaselineInventory.coverage,
            ),
        )
    }

    @Test
    fun payloadRulesEnforceUnitsRequiredFieldsEvidenceAndFieldDisclosure() {
        val serialized = IrisValue.Record(
            mapOf(
                "exposure" to IrisValue.Quantity(5.0, "s"),
                "deviceSerial" to IrisValue.Text("SERIAL-PRIVATE"),
                "diagnostic" to IrisValue.Text("HOST-ONLY"),
            )
        )
        val violations = IrisPayloadRules.validate(EXPOSURE_RECORD, serialized)
        assertEquals(emptyList(), violations)

        val wrongUnit = IrisPayloadRules.validate(TIME_QUANTITY, IrisValue.Quantity(5.0, "frames"))
        assertTrue(wrongUnit.isNotEmpty())
        val missing = IrisPayloadRules.validate(EXPOSURE_RECORD, IrisValue.Record(mapOf("deviceSerial" to IrisValue.Text("x"))))
        assertTrue(missing.any { it.path.endsWith(".exposure") })
        val nonFinite = IrisPayloadRules.validate(TIME_QUANTITY, IrisValue.Quantity(Double.NaN, "s"))
        assertTrue(nonFinite.any { it.path == "$" })

        val viewer = IrisPayloadRules.filterFieldsForAccess(EXPOSURE_RECORD, serialized, IrisAccessLevel.PUBLIC)
        assertEquals(setOf("exposure"), viewer.fields.keys)
        val controller = IrisPayloadRules.filterFieldsForAccess(EXPOSURE_RECORD, serialized, IrisAccessLevel.CONTROL)
        assertEquals(setOf("exposure", "deviceSerial"), controller.fields.keys)
        val host = IrisPayloadRules.filterFieldsForAccess(EXPOSURE_RECORD, serialized, IrisAccessLevel.HOST)
        assertEquals(setOf("exposure", "deviceSerial", "diagnostic"), host.fields.keys)

        val verdictWithoutPolicy = IrisEvidence(
            source = "sim.policy",
            basis = IrisResultBasis.POLICY_VERDICT,
            sampledAtEpochMs = 1_000,
        )
        assertTrue(IrisPayloadRules.validateEvidence(verdictWithoutPolicy).isNotEmpty())
        val verdict = verdictWithoutPolicy.copy(policy = IrisPolicyEvidence(POLICY_ID, VERSION, "sim.policy"))
        assertEquals(emptyList(), IrisPayloadRules.validateEvidence(verdict))
    }
}

private fun <T> runImmediate(block: suspend () -> T): T {
    var outcome: Result<T>? = null
    block.startCoroutine(
        object : kotlin.coroutines.Continuation<T> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<T>) { outcome = result }
        }
    )
    return outcome?.getOrThrow() ?: error("simulated capability test suspended unexpectedly")
}

private fun <T> IrisOutcome<T>.success(): T = when (this) {
    is IrisOutcome.Success -> value
    is IrisOutcome.Failure -> error("expected success, got ${error.code}")
}

private fun <T> IrisOutcome<T>.failure(): IrisCapabilityError = when (this) {
    is IrisOutcome.Success -> error("expected failure, got $value")
    is IrisOutcome.Failure -> error
}

private fun context(
    authority: IrisAuthority,
    surface: IrisSurface = IrisSurface.ANDROID_HOST,
    scopeKey: String = "sim-session",
    controlGeneration: Long? = null,
): IrisCallContext = IrisCallContext(
    surface = surface,
    authority = authority,
    scopeKey = scopeKey,
    sessionRevision = 1,
    requestId = "test-request",
    controlGeneration = controlGeneration ?: if (authority == IrisAuthority.CONTROLLER) 3 else null,
)

private val VERSION = IrisCapabilityVersion(1, 0)
private val TIME_QUANTITY = IrisTypeSpec.Quantity("time", setOf("s", "ms", "us"), "s")
private val COUNT_QUANTITY = IrisTypeSpec.Quantity("count", setOf("count"), "count")
private val EXPOSURE_RECORD = IrisTypeSpec.Record(
    listOf(
        IrisFieldSpec("exposure", TIME_QUANTITY, required = true, disclosure = IrisAccessLevel.PUBLIC),
        IrisFieldSpec("deviceSerial", IrisTypeSpec.Text(64), required = false, disclosure = IrisAccessLevel.CONTROL),
        IrisFieldSpec("diagnostic", IrisTypeSpec.Text(128), required = false, disclosure = IrisAccessLevel.HOST),
    )
)
private val EXPOSURE_INPUT = IrisTypeSpec.Record(listOf(IrisFieldSpec("value", TIME_QUANTITY)))
private val EXPOSURE_OUTPUT = IrisTypeSpec.Record(listOf(IrisFieldSpec("newExposure", TIME_QUANTITY)))
private val COUNT_INPUT = IrisTypeSpec.Record(
    listOf(
        IrisFieldSpec("count", COUNT_QUANTITY),
        IrisFieldSpec("each", TIME_QUANTITY),
    )
)
private val COUNT_OUTPUT = IrisTypeSpec.Record(listOf(IrisFieldSpec("total", TIME_QUANTITY)))
private val FIXTURE_SURFACES = setOf(IrisSurface.ANDROID_HOST, IrisSurface.ANDROID_REMOTE, IrisSurface.WEB_REMOTE)

private fun countParameters(count: Double, each: Double, unit: String): IrisValue.Record =
    IrisValue.Record(
        mapOf(
            "count" to IrisValue.Quantity(count, "count"),
            "each" to IrisValue.Quantity(each, unit),
        )
    )

private fun exposureParameters(value: Double): IrisValue.Record =
    IrisValue.Record(mapOf("value" to IrisValue.Quantity(value, "s")))

private class SimulationFixture(
    private val policyAllowed: Boolean = false,
    private val policyEvidence: IrisPolicyEvidence? = null,
) {
    var readCalls = 0
    var computeCalls = 0
    var commitCalls = 0
    var prepareCalls = 0
    var cancelCalls = 0
    var acceptedTotal = 0.0

    private val resourceDescriptor = IrisResourceDescriptor(
        id = RESOURCE_ID,
        version = VERSION,
        labelKey = "iris.sim.exposure.resource",
        descriptionKey = "iris.sim.exposure.resource.desc",
        surfaces = FIXTURE_SURFACES,
        minimumAccess = IrisAccessLevel.PUBLIC,
        sourceKey = "sim.state",
        type = EXPOSURE_RECORD,
    )
    private val actionDescriptor = IrisActionDescriptor(
        id = ACTION_ID,
        version = VERSION,
        labelKey = "iris.sim.exposure.action",
        descriptionKey = "iris.sim.exposure.action.desc",
        surfaces = FIXTURE_SURFACES,
        minimumAccess = IrisAccessLevel.CONTROL,
        targetResourceId = RESOURCE_ID,
        inputType = EXPOSURE_INPUT,
        resultType = EXPOSURE_OUTPUT,
        confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
        risk = IrisActionRisk.REVERSIBLE,
        impactKeys = listOf("camera.exposure"),
        canRunAsynchronously = true,
    )
    private val computationDescriptor = IrisComputationDescriptor(
        id = COMPUTATION_ID,
        version = VERSION,
        labelKey = "iris.sim.exposure.total",
        descriptionKey = "iris.sim.exposure.total.desc",
        surfaces = FIXTURE_SURFACES,
        minimumAccess = IrisAccessLevel.PUBLIC,
        sourceKey = "sim.kernel",
        kind = IrisComputationKind.ATOM_KERNEL,
        inputType = COUNT_INPUT,
        outputType = COUNT_OUTPUT,
        budget = IrisComputeBudget(),
        canRunAsynchronously = true,
        policyAllowed = policyAllowed,
    )
    val compositeGraph = IrisComputationGraph(
        graphId = "sim.plan.total",
        nodes = listOf(
            IrisComputationNode(
                nodeId = "sum",
                computationId = COMPUTATION_ID,
                version = VERSION,
                parameters = mapOf(
                    "count" to IrisPlanArgument.Parameter("count"),
                    "each" to IrisPlanArgument.Parameter("each"),
                ),
            )
        ),
        outputNodeId = "sum",
    )
    private val compositeDescriptor = IrisComputationDescriptor(
        id = COMPOSITE_ID,
        version = VERSION,
        labelKey = "iris.sim.plan",
        descriptionKey = "iris.sim.plan.desc",
        surfaces = FIXTURE_SURFACES,
        minimumAccess = IrisAccessLevel.PUBLIC,
        sourceKey = "sim.plan",
        kind = IrisComputationKind.COMPOSITE_METHOD,
        inputType = COUNT_INPUT,
        outputType = COUNT_OUTPUT,
        graph = compositeGraph,
    )
    private val featureDescriptor = IrisFeatureDescriptor(
        id = FEATURE_ID,
        version = VERSION,
        labelKey = "iris.sim.exposure.feature",
        descriptionKey = "iris.sim.exposure.feature.desc",
        surfaces = FIXTURE_SURFACES,
        minimumAccess = IrisAccessLevel.PUBLIC,
        resourceIds = setOf(RESOURCE_ID),
        actionIds = setOf(ACTION_ID),
        computationIds = setOf(COMPUTATION_ID, COMPOSITE_ID),
    )

    val actionBinding = IrisActionBinding(
        prepare = { _, request ->
            prepareCalls += 1
            val value = (request.parameters.fields.getValue("value") as IrisValue.Quantity).value
            val proof = IrisConfirmationProof.issue("sim-proof-$prepareCalls")
            IrisOutcome.Success(
                IrisPrepareResult.Ready(
                    IrisPreparedAction(
                        proposalId = "proposal-$prepareCalls",
                        actionId = ACTION_ID,
                        version = VERSION,
                        parameters = request.parameters,
                        impacts = listOf(
                            IrisImpactPreview(
                                resource = request.resources["device"] ?: IrisResourceRef(RESOURCE_ID),
                                changeKey = "camera.exposure",
                                disclosure = IrisAccessLevel.PUBLIC,
                            )
                        ),
                        confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
                        confirmationProof = proof,
                        expiresAtEpochMs = if (value >= 999.0) 500L else 2_000L,
                    )
                )
            )
        },
        commit = { _, _ ->
            commitCalls += 1
            IrisOutcome.Success(IrisCommitResult.Accepted("operation-$commitCalls"))
        },
        observe = { _, request ->
            IrisOutcome.Success(
                if (request.afterSequence == null || request.afterSequence < 1) {
                    IrisObserveResult.Running("operation-1", 1L, 0.5, "sim.applying")
                } else {
                    IrisObserveResult.Completed(
                        "operation-1",
                        2L,
                        IrisActionResult(
                            value = IrisValue.Record(mapOf("newExposure" to IrisValue.Quantity(5.0, "s"))),
                            evidence = evidence(IrisResultBasis.DERIVED, 1_000L),
                        ),
                    )
                }
            )
        },
        cancel = { _, request ->
            cancelCalls += 1
            IrisOutcome.Success(IrisCancelResult(request.jobId, cancelled = true))
        },
    )

    fun module(): IrisModuleRegistration = IrisModuleRegistration(
        moduleId = IrisModuleId("sim.observatory"),
        features = listOf(featureDescriptor),
        resources = listOf(resourceDescriptor),
        actions = listOf(actionDescriptor),
        computations = listOf(computationDescriptor, compositeDescriptor),
        bindings = IrisModuleBindings(
            resources = mapOf(
                RESOURCE_ID to IrisResourceBinding(
                    read = { _, _ ->
                        readCalls += 1
                        IrisOutcome.Success(
                            IrisReadResult(
                                resourceId = RESOURCE_ID,
                                revision = 7L,
                                sampledAtEpochMs = 1_000L,
                                validity = IrisResourceValidity.VALID,
                                value = IrisValue.Record(
                                    mapOf(
                                        "exposure" to IrisValue.Quantity(5.0, "s"),
                                        "deviceSerial" to IrisValue.Text("SERIAL-PRIVATE"),
                                        "diagnostic" to IrisValue.Text("HOST-ONLY"),
                                    )
                                ),
                                evidence = evidence(IrisResultBasis.MEASURED, 1_000L),
                            )
                        )
                    }
                )
            ),
            actions = mapOf(ACTION_ID to actionBinding),
            computations = mapOf(
                COMPUTATION_ID to IrisComputationBinding(
                    compute = { _, request ->
                        computeCalls += 1
                        val method = (request.invocation as IrisComputeInvocation.Registered).method
                        val count = (method.parameters.fields.getValue("count") as IrisValue.Quantity).value
                        val each = method.parameters.fields.getValue("each") as IrisValue.Quantity
                        val seconds = when (each.unit) {
                            "s" -> each.value
                            "us" -> each.value / 1_000_000.0
                            else -> error("dispatcher should reject unsupported unit")
                        }
                        if (count == 99.0) {
                            acceptedTotal = count * seconds
                            IrisOutcome.Success(IrisComputeResult.Accepted("compute-job-1"))
                        } else {
                            IrisOutcome.Success(
                                IrisComputeResult.Completed(
                                    outputNodeId = null,
                                    value = IrisValue.Record(mapOf("total" to IrisValue.Quantity(count * seconds, "s"))),
                                    evidence = evidence(
                                        if (policyEvidence == null) IrisResultBasis.DERIVED else IrisResultBasis.POLICY_VERDICT,
                                        1_000L,
                                    ).copy(
                                        policy = policyEvidence,
                                    ),
                                )
                            )
                        }
                    },
                    observe = { _, request ->
                        IrisOutcome.Success(
                            if (request.afterSequence == null || request.afterSequence < 1) {
                                IrisObserveResult.Running("compute-job-1", 1L, 0.4, "sim.computing")
                            } else {
                                IrisObserveResult.Completed(
                                    "compute-job-1",
                                    2L,
                                    IrisActionResult(
                                        value = IrisValue.Record(mapOf("total" to IrisValue.Quantity(acceptedTotal, "s"))),
                                        evidence = evidence(
                                            if (policyEvidence == null) IrisResultBasis.DERIVED else IrisResultBasis.POLICY_VERDICT,
                                            1_000L,
                                        ).copy(
                                            policy = policyEvidence,
                                        ),
                                    ),
                                )
                            }
                        )
                    },
                    cancel = { _, request ->
                        cancelCalls += 1
                        IrisOutcome.Success(IrisCancelResult(request.jobId, cancelled = true))
                    },
                )
            ),
        ),
    )

    private fun evidence(basis: IrisResultBasis, sampledAt: Long) = IrisEvidence(
        source = "simulation",
        sourceVersion = VERSION,
        basis = basis,
        sampledAtEpochMs = sampledAt,
        limitations = listOf("synthetic fixture"),
    )
}

private val FEATURE_ID = IrisFeatureId("sim.exposure.feature")
private val RESOURCE_ID = IrisResourceId("sim.exposure.state")
private val ACTION_ID = IrisActionId("sim.exposure.set")
private val COMPUTATION_ID = IrisComputationId("sim.exposure.total")
private val COMPOSITE_ID = IrisComputationId("sim.plan.simple")
private val POLICY_ID = IrisPolicyId("sim.exposure.policy")
