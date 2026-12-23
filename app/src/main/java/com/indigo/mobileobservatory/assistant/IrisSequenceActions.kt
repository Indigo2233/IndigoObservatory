package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.iris.capability.IrisAccessLevel
import com.indigo.mobileobservatory.iris.capability.IrisActionBinding
import com.indigo.mobileobservatory.iris.capability.IrisActionDescriptor
import com.indigo.mobileobservatory.iris.capability.IrisActionId
import com.indigo.mobileobservatory.iris.capability.IrisActionResult
import com.indigo.mobileobservatory.iris.capability.IrisAuthority
import com.indigo.mobileobservatory.iris.capability.IrisCallContext
import com.indigo.mobileobservatory.iris.capability.IrisCancelRequest
import com.indigo.mobileobservatory.iris.capability.IrisCancelResult
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityDispatcher
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityError
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityErrorCode
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityVersion
import com.indigo.mobileobservatory.iris.capability.IrisCommitRequest
import com.indigo.mobileobservatory.iris.capability.IrisCommitResult
import com.indigo.mobileobservatory.iris.capability.IrisConfirmationProof
import com.indigo.mobileobservatory.iris.capability.IrisEvidence
import com.indigo.mobileobservatory.iris.capability.IrisImpactPreview
import com.indigo.mobileobservatory.iris.capability.IrisModuleBindings
import com.indigo.mobileobservatory.iris.capability.IrisModuleId
import com.indigo.mobileobservatory.iris.capability.IrisModuleRegistration
import com.indigo.mobileobservatory.iris.capability.IrisObserveRequest
import com.indigo.mobileobservatory.iris.capability.IrisObserveResult
import com.indigo.mobileobservatory.iris.capability.IrisObservedKind
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryActionIds
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryActionModule
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryResourceIds
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryResourceModule
import com.indigo.mobileobservatory.iris.capability.IrisOutcome
import com.indigo.mobileobservatory.iris.capability.IrisPrepareRequest
import com.indigo.mobileobservatory.iris.capability.IrisPrepareResult
import com.indigo.mobileobservatory.iris.capability.IrisPreparedAction
import com.indigo.mobileobservatory.iris.capability.IrisPreparationIssue
import com.indigo.mobileobservatory.iris.capability.IrisPreparationIssueCode
import com.indigo.mobileobservatory.iris.capability.IrisReadResult
import com.indigo.mobileobservatory.iris.capability.IrisResourceBinding
import com.indigo.mobileobservatory.iris.capability.IrisResourceId
import com.indigo.mobileobservatory.iris.capability.IrisResourceRef
import com.indigo.mobileobservatory.iris.capability.IrisResourceValidity
import com.indigo.mobileobservatory.iris.capability.IrisResolvedComputationResource
import com.indigo.mobileobservatory.iris.capability.IrisResultBasis
import com.indigo.mobileobservatory.iris.capability.IrisSurface
import com.indigo.mobileobservatory.iris.capability.IrisValue
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.sequence.SequenceDraftOpen
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.catalog.validateSequence
import com.indigo.mobileobservatory.sequence.plannedFrames
import com.indigo.mobileobservatory.sequence.textField
import com.indigo.mobileobservatory.sequence.toNinaSequence
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Typed snapshot used by the local and future remote sequence actions. */
internal data class IrisSequenceActionState(
    val enabled: Boolean,
    val remoteActive: Boolean,
    val phase: SequencePhase,
    val framesDone: Int,
    val plannedFrames: Int?,
    val locked: Boolean,
    val unconfirmedExposure: Boolean,
    val draft: SimpleSequenceDraft,
    val draftIssues: Int,
    val revision: Long,
    val mode: SequenceEditorMode = SequenceEditorMode.Simple,
    val target: String = draft.title,
    val exposureSeconds: Double? = draft.rows.singleOrNull()?.exposureSeconds,
    val generation: Int = 0,
) {
    internal val actionRevision: Long
        get() = irisContentRevision(IrisValue.Record(linkedMapOf(
            "enabled" to IrisValue.Flag(enabled),
            "remoteActive" to IrisValue.Flag(remoteActive),
            "phase" to IrisValue.Text(phase.name),
            "plannedFrames" to IrisValue.Quantity((plannedFrames ?: 0).toDouble(), "count"),
            "locked" to IrisValue.Flag(locked),
            "unconfirmedExposure" to IrisValue.Flag(unconfirmedExposure),
            "mode" to IrisValue.Text(mode.name),
            "target" to IrisValue.Text(target),
            "generation" to IrisValue.Quantity(generation.toDouble(), "count"),
        )))
}

internal sealed interface IrisSequenceOperationOutcome {
    data object Success : IrisSequenceOperationOutcome
    data class Failed(val messageKey: String) : IrisSequenceOperationOutcome
}

internal interface IrisSequenceActionController {
    fun state(): IrisSequenceActionState
    suspend fun validateDraft(draft: SimpleSequenceDraft): Boolean
    suspend fun validateCurrent(): Boolean
    fun startBlockedByAutofocus(): Boolean
    suspend fun applyDraft(draft: IrisDraft): IrisSequenceOperationOutcome
    suspend fun start(confirmRestart: Boolean): IrisSequenceOperationOutcome
    suspend fun pause(): IrisSequenceOperationOutcome
    suspend fun resume(): IrisSequenceOperationOutcome
    suspend fun stop(): IrisSequenceOperationOutcome
}

/** Binds sequence editing and execution to the same SequenceRuntime used by the native page. */
internal class CameraViewModelSequenceActionController(
    private val viewModel: CameraViewModel,
) : IrisSequenceActionController {
    private fun hardwareSnapshot(): SequenceHardwareSnapshot =
        viewModel.virtualSequenceHardwareSnapshot ?: SequenceHardwareSnapshot(
            cameraConnected = viewModel.connectionState.value is ConnectionState.Connected,
            coolingCapable = viewModel.coolingInfo.value != null,
            usbBandwidthCapable = viewModel.usbBandwidthRange.value != null,
            dewHeater = viewModel.heaterSupported.value && viewModel.heaterMaxLevel.value > 0,
            filterWheelConnected = viewModel.filterWheelConnected.value,
            focuserConnected = viewModel.eafConnected.value,
            guiderConnected = viewModel.guideConnectionState.value is ConnectionState.Connected,
            mountConnected = viewModel.mountConnectionState.value is MountConnectionState.Connected,
            coverConnected = viewModel.coverConnected.value,
            rotatorConnected = viewModel.rotatorConnected.value,
            flatPanelConnected = viewModel.coverConnected.value && viewModel.calibratorMaxBrightness.value > 0,
            filterNames = viewModel.filterWheelSlotNames.value.filter { it.isNotBlank() },
        )

    private fun issues(draft: SimpleSequenceDraft): Int {
        if (draft.title.isBlank() || draft.rows.none { it.enabled && it.count > 0 && it.exposureSeconds > 0.0 }) return 1
        return validateSequence(draft.toNinaSequence(), hardwareSnapshot()).size
    }

    private fun activeIssues(): Int {
        val runtime = viewModel.sequenceRuntime
        return when (runtime.mode.value) {
            SequenceEditorMode.Simple -> issues(runtime.draft.value)
            SequenceEditorMode.Advanced -> validateSequence(runtime.currentDocument(), hardwareSnapshot()).size
        }
    }

    override fun state(): IrisSequenceActionState {
        val runtime = viewModel.sequenceRuntime
        val run = runtime.state.value
        val mode = runtime.mode.value
        val draft = runtime.draft.value
        val root = runtime.currentDocument()
        val planned = runtime.plannedFrameCount()?.takeIf { it > 0 }
        val target = (root.textField("Name")?.takeIf { it.isNotBlank() } ?: draft.title).take(128)
        val exposureSeconds = if (mode == SequenceEditorMode.Simple) {
            draft.rows.singleOrNull()?.exposureSeconds
        } else null
        val value = IrisValue.Record(linkedMapOf(
            "enabled" to IrisValue.Flag(SequenceFeature.ENABLED),
            "remoteActive" to IrisValue.Flag(viewModel.remoteSessionActive.value),
            "phase" to IrisValue.Text(run.phase.name),
            "framesDone" to IrisValue.Quantity(run.framesDone.toDouble(), "count"),
            "plannedFrames" to IrisValue.Quantity((planned ?: 0).toDouble(), "count"),
            "locked" to IrisValue.Flag(runtime.locked.value),
            "unconfirmedExposure" to IrisValue.Flag(runtime.unconfirmedExposure.value),
            "target" to IrisValue.Text(target),
            "generation" to IrisValue.Quantity(runtime.generation.value.toDouble(), "count"),
            "mode" to IrisValue.Text(mode.name),
        ))
        return IrisSequenceActionState(
            enabled = SequenceFeature.ENABLED,
            remoteActive = viewModel.remoteSessionActive.value,
            phase = run.phase,
            framesDone = run.framesDone,
            plannedFrames = planned,
            locked = runtime.locked.value,
            unconfirmedExposure = runtime.unconfirmedExposure.value,
            draft = draft,
            draftIssues = activeIssues(),
            revision = irisContentRevision(value),
            mode = mode,
            target = target,
            exposureSeconds = exposureSeconds,
            generation = runtime.generation.value,
        )
    }

    override suspend fun validateDraft(draft: SimpleSequenceDraft): Boolean = issues(draft) == 0

    override suspend fun validateCurrent(): Boolean = activeIssues() == 0

    override fun startBlockedByAutofocus(): Boolean = viewModel.sequenceStartBlockedByAutofocus()

    override suspend fun applyDraft(draft: IrisDraft): IrisSequenceOperationOutcome {
        val proposed = draft.simpleDraft()
        if (!validateDraft(proposed)) return IrisSequenceOperationOutcome.Failed("iris.sequence.draft_incompatible")
        return withContext(Dispatchers.Main.immediate) {
            when (viewModel.sequenceRuntime.openSavedDraft(proposed, replace = true)) {
                SequenceDraftOpen.Opened -> IrisSequenceOperationOutcome.Success
                SequenceDraftOpen.Busy, SequenceDraftOpen.NeedsConfirmation ->
                    IrisSequenceOperationOutcome.Failed("iris.sequence.draft_busy")
            }
        }
    }

    override suspend fun start(confirmRestart: Boolean): IrisSequenceOperationOutcome {
        if (startBlockedByAutofocus()) {
            return IrisSequenceOperationOutcome.Failed("iris.sequence.autofocus_busy")
        }
        if (!validateCurrent()) {
            return IrisSequenceOperationOutcome.Failed("iris.sequence.draft_incompatible")
        }
        return withContext(Dispatchers.Main.immediate) {
            viewModel.sequenceRuntime.start(confirmRestart = confirmRestart)
            val phase = viewModel.sequenceRuntime.state.value.phase
            if (phase == SequencePhase.Running || phase == SequencePhase.Paused) IrisSequenceOperationOutcome.Success
            else IrisSequenceOperationOutcome.Failed(
                if (phase == SequencePhase.Interrupted) "iris.sequence.restart_confirmation_required"
                else "iris.sequence.start_failed"
            )
        }
    }

    override suspend fun pause(): IrisSequenceOperationOutcome = withContext(Dispatchers.Main.immediate) {
        viewModel.sequenceRuntime.pause()
        if (viewModel.sequenceRuntime.state.value.phase == SequencePhase.Paused) IrisSequenceOperationOutcome.Success
        else IrisSequenceOperationOutcome.Failed("iris.sequence.pause_failed")
    }

    override suspend fun resume(): IrisSequenceOperationOutcome = withContext(Dispatchers.Main.immediate) {
        viewModel.sequenceRuntime.resume()
        if (viewModel.sequenceRuntime.state.value.phase == SequencePhase.Running) IrisSequenceOperationOutcome.Success
        else IrisSequenceOperationOutcome.Failed("iris.sequence.resume_failed")
    }

    override suspend fun stop(): IrisSequenceOperationOutcome = withContext(Dispatchers.Main.immediate) {
        viewModel.sequenceRuntime.stop()
        IrisSequenceOperationOutcome.Success
    }
}

internal data class IrisSequenceActionPreviewData(
    val target: String? = null,
    val count: Int? = null,
    val exposureSeconds: Double? = null,
    val phase: String? = null,
)

internal sealed interface IrisSequenceActionOutcome {
    data class Completed(val result: IrisActionResult, val preview: IrisSequenceActionPreviewData) : IrisSequenceActionOutcome
    data class Accepted(val jobId: String, val result: IrisValue.Record) : IrisSequenceActionOutcome
    data class Rejected(val error: IrisCapabilityError) : IrisSequenceActionOutcome
    data class NeedsInput(val issues: List<IrisPreparationIssue>) : IrisSequenceActionOutcome
    data object Cancelled : IrisSequenceActionOutcome
}

/**
 * Shared-contract runtime for sequence draft application and task control.
 * Confirmation stays inside the runtime; async start/stop return jobs that
 * are observed and cancelled through the same capability dispatcher.
 */
internal class IrisSequenceActionRuntime(
    private val controller: IrisSequenceActionController,
    private val liveResources: (suspend () -> Map<IrisResourceId, IrisResolvedComputationResource>)? = null,
    private val nowMillis: () -> Long,
) {
    private data class PendingAction(
        val actionId: IrisActionId,
        val draft: IrisDraft?,
        val confirmRestart: Boolean,
        val expectedRevision: Long,
        val expiresAtEpochMs: Long,
        val preview: IrisSequenceActionPreviewData,
    )

    private enum class JobKind { START, STOP }
    private data class JobRecord(val jobId: String, val kind: JobKind)

    private val ids = AtomicLong(0L)
    private val observationSequence = AtomicLong(0L)
    private val pending = mutableMapOf<String, PendingAction>()
    private val jobs = linkedMapOf<String, JobRecord>()
    internal var pendingDraft: IrisDraft? = null

    private val sequenceIds = listOf(
        IrisObservatoryActionIds.SEQUENCE_APPLY_DRAFT,
        IrisObservatoryActionIds.SEQUENCE_START,
        IrisObservatoryActionIds.SEQUENCE_PAUSE,
        IrisObservatoryActionIds.SEQUENCE_RESUME,
        IrisObservatoryActionIds.SEQUENCE_STOP,
    )
    private val descriptors = IrisObservatoryActionModule.descriptors.filter { it.id in sequenceIds }
    private val sequenceDescriptor = requireNotNull(
        IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.SEQUENCE_STATE)
    )
    private val dispatcher = IrisCapabilityDispatcher(
        modules = listOf(
            IrisModuleRegistration(
                moduleId = IrisModuleId("iris.android.sequence-actions"),
                resources = listOf(sequenceDescriptor),
                actions = descriptors,
                bindings = IrisModuleBindings(
                    resources = mapOf(
                        sequenceDescriptor.id to IrisResourceBinding(read = { _, _ -> readSequence() })
                    ),
                    actions = descriptors.associate { descriptor ->
                        descriptor.id to IrisActionBinding(
                            prepare = { _, request -> prepare(descriptor, request) },
                            commit = { _, request -> commit(descriptor, request) },
                            observe = { _, request -> observe(request) },
                            cancel = { _, request -> cancel(request) },
                        )
                    },
                ),
            ),
        ),
        nowMillis = nowMillis,
    )

    suspend fun prepareDeferred(
        actionId: IrisActionId,
        parameters: IrisValue.Record,
        previousDraft: IrisDraft?,
        controlGeneration: Long?,
    ): IrisDeferredPreparation<IrisSequenceActionPreviewData> {
        pendingDraft = previousDraft
        val descriptor = descriptors.firstOrNull { it.id == actionId }
            ?: return IrisDeferredPreparation.Rejected(IrisCapabilityError(
                IrisCapabilityErrorCode.UNKNOWN_CAPABILITY,
                "iris.capability.unknown_action",
                "actionId",
            ))
        return when (val outcome = dispatcher.prepare(
            IrisPrepareRequest(
                actionId = actionId,
                expectedVersion = descriptor.version,
                parameters = parameters,
            ),
            callContext(controlGeneration),
        )) {
            is IrisOutcome.Failure -> IrisDeferredPreparation.Rejected(outcome.error)
            is IrisOutcome.Success -> when (val prepared = outcome.value) {
                is IrisPrepareResult.NeedsInput -> IrisDeferredPreparation.NeedsInput(prepared.issues)
                is IrisPrepareResult.Ready -> {
                    val pendingAction = pending[prepared.proposal.proposalId]
                        ?: return IrisDeferredPreparation.Rejected(IrisCapabilityError(
                            IrisCapabilityErrorCode.NOT_READY,
                            "iris.action.preview_unavailable",
                        ))
                    val proposal = prepared.proposal
                    IrisDeferredPreparation.Ready(IrisDeferredPrepared(
                        proposal = proposal,
                        preview = pendingAction.preview,
                        commit = { commandId ->
                            dispatcher.commit(
                                IrisCommitRequest(
                                    actionId = actionId,
                                    proposalId = proposal.proposalId,
                                    expectedVersion = proposal.version,
                                    commandId = commandId,
                                    confirmationProof = proposal.confirmationProof,
                                ),
                                callContext(controlGeneration),
                            )
                        },
                    ))
                }
            }
        }
    }

    suspend fun execute(
        actionId: IrisActionId,
        parameters: IrisValue.Record,
        previousDraft: IrisDraft?,
        confirm: suspend (IrisSequenceActionPreviewData) -> Boolean,
    ): IrisSequenceActionOutcome {
        pendingDraft = previousDraft
        val descriptor = descriptors.firstOrNull { it.id == actionId }
            ?: return IrisSequenceActionOutcome.Rejected(IrisCapabilityError(
                IrisCapabilityErrorCode.UNKNOWN_CAPABILITY,
                "iris.capability.unknown_action",
                "actionId",
            ))
        val outcome = dispatcher.prepare(
            IrisPrepareRequest(
                actionId = actionId,
                expectedVersion = descriptor.version,
                parameters = parameters,
            ),
            callContext(),
        )
        val prepared = when (outcome) {
            is IrisOutcome.Failure -> return IrisSequenceActionOutcome.Rejected(outcome.error)
            is IrisOutcome.Success -> when (val value = outcome.value) {
                is IrisPrepareResult.NeedsInput -> return IrisSequenceActionOutcome.NeedsInput(value.issues)
                is IrisPrepareResult.Ready -> value.proposal
            }
        }
        val pendingAction = pending[prepared.proposalId]
            ?: return IrisSequenceActionOutcome.Rejected(IrisCapabilityError(
                IrisCapabilityErrorCode.NOT_READY,
                "iris.action.preview_unavailable",
            ))
        if (!confirm(pendingAction.preview)) {
            pending.remove(prepared.proposalId)
            return IrisSequenceActionOutcome.Cancelled
        }
        val commitOutcome = dispatcher.commit(
            IrisCommitRequest(
                actionId = actionId,
                proposalId = prepared.proposalId,
                expectedVersion = prepared.version,
                commandId = nextId("iris-sequence-command"),
                confirmationProof = prepared.confirmationProof,
            ),
            callContext(),
        )
        return when (commitOutcome) {
            is IrisOutcome.Failure -> IrisSequenceActionOutcome.Rejected(commitOutcome.error)
            is IrisOutcome.Success -> when (val committed = commitOutcome.value) {
                is IrisCommitResult.Completed -> IrisSequenceActionOutcome.Completed(
                    committed.result,
                    pendingAction.preview,
                )
                is IrisCommitResult.Accepted -> IrisSequenceActionOutcome.Accepted(
                    committed.operationId,
                    sequenceResult(controller.state(), stopRequested = null),
                )
            }
        }
    }

    suspend fun observe(jobId: String, afterSequence: Long? = null): IrisOutcome<IrisObserveResult> =
        dispatcher.observe(
            IrisObserveRequest(IrisObservedKind.ACTION, jobId, afterSequence),
            callContext(),
        )

    suspend fun cancel(jobId: String): IrisOutcome<IrisCancelResult> =
        dispatcher.cancel(
            IrisCancelRequest(IrisObservedKind.ACTION, jobId),
            callContext(),
        )

    private suspend fun readSequence(): IrisOutcome<IrisReadResult> {
        val state = controller.state()
        val snapshot = liveResources?.invoke()?.get(sequenceDescriptor.id)
        val value = snapshot?.value ?: irisSequenceSnapshot(
            enabled = state.enabled,
            phase = state.phase.name,
            framesDone = state.framesDone,
            locked = state.locked,
            unconfirmedExposure = state.unconfirmedExposure,
        )
        val revision = snapshot?.revision ?: irisContentRevision(value)
        val sampledAt = nowMillis().coerceAtLeast(0L)
        return IrisOutcome.Success(IrisReadResult(
            resourceId = sequenceDescriptor.id,
            revision = revision,
            sampledAtEpochMs = sampledAt,
            validity = IrisResourceValidity.VALID,
            value = value,
            evidence = IrisEvidence(
                source = sequenceDescriptor.sourceKey,
                sourceVersion = sequenceDescriptor.version,
                basis = IrisResultBasis.MEASURED,
                sampledAtEpochMs = sampledAt,
                inputRevisions = mapOf(sequenceDescriptor.id to revision),
            ),
        ))
    }

    private suspend fun prepare(
        descriptor: IrisActionDescriptor,
        request: IrisPrepareRequest,
    ): IrisOutcome<IrisPrepareResult> {
        val state = controller.state()
        commonBlocked(state)?.let { return failure(IrisCapabilityErrorCode.NOT_READY, it) }
        val now = nowMillis()
        if (now < 0L) return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.action.clock_unavailable")
        if (request.expectedRevision != null && request.expectedRevision != state.revision) {
            return failure(IrisCapabilityErrorCode.CONFLICT, "iris.action.state_changed", "expectedRevision")
        }
        val expiresAt = now + ACTION_PREVIEW_TTL_MS
        return when (descriptor.id) {
            IrisObservatoryActionIds.SEQUENCE_APPLY_DRAFT -> {
                val draft = requestDraft(request) ?: return failure(
                    IrisCapabilityErrorCode.NOT_FOUND,
                    "iris.sequence.draft_missing",
                    "draft",
                )
                if (state.phase == SequencePhase.Running || state.phase == SequencePhase.Paused || state.phase == SequencePhase.Interrupted) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.draft_busy", "sequence")
                }
                if (state.locked) return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.locked", "sequence")
                if (!controller.validateDraft(draft.simpleDraft())) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.draft_incompatible", "draft")
                }
                val preview = IrisSequenceActionPreviewData(
                    target = draft.targetId,
                    count = draft.count,
                    exposureSeconds = draft.exposureSeconds,
                )
                register(descriptor, request, state, draft, false, expiresAt, preview)
            }
            IrisObservatoryActionIds.SEQUENCE_START -> {
                val confirmRestart = (request.parameters.fields["confirm_restart"] as? IrisValue.Flag)?.value ?: false
                if (state.phase == SequencePhase.Running || state.phase == SequencePhase.Paused) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.already_running", "sequence")
                }
                if (state.phase == SequencePhase.Interrupted && !confirmRestart) {
                    return IrisOutcome.Success(IrisPrepareResult.NeedsInput(listOf(
                        IrisPreparationIssue(
                            "confirm_restart",
                            IrisPreparationIssueCode.MISSING,
                            "iris.sequence.restart_confirmation_required",
                        )
                    )))
                }
                if (state.locked) return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.locked", "sequence")
                if (controller.startBlockedByAutofocus()) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.autofocus_busy", "sequence")
                }
                if (!controller.validateCurrent()) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.draft_incompatible", "draft")
                }
                val preview = IrisSequenceActionPreviewData(
                    target = state.target,
                    count = state.plannedFrames,
                    exposureSeconds = state.exposureSeconds,
                    phase = state.phase.name,
                )
                register(descriptor, request, state, null, confirmRestart, expiresAt, preview)
            }
            IrisObservatoryActionIds.SEQUENCE_PAUSE -> {
                if (state.phase != SequencePhase.Running) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.not_running", "sequence")
                }
                register(descriptor, request, state, null, false, expiresAt,
                    IrisSequenceActionPreviewData(phase = state.phase.name, target = state.target))
            }
            IrisObservatoryActionIds.SEQUENCE_RESUME -> {
                if (state.phase != SequencePhase.Paused) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.not_paused", "sequence")
                }
                register(descriptor, request, state, null, false, expiresAt,
                    IrisSequenceActionPreviewData(phase = state.phase.name, target = state.target))
            }
            IrisObservatoryActionIds.SEQUENCE_STOP -> {
                if (state.phase != SequencePhase.Running && state.phase != SequencePhase.Paused) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.not_running", "sequence")
                }
                register(descriptor, request, state, null, false, expiresAt,
                    IrisSequenceActionPreviewData(phase = state.phase.name, target = state.target))
            }
            else -> failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_action", "actionId")
        }
    }

    private fun register(
        descriptor: IrisActionDescriptor,
        request: IrisPrepareRequest,
        state: IrisSequenceActionState,
        draft: IrisDraft?,
        confirmRestart: Boolean,
        expiresAt: Long,
        preview: IrisSequenceActionPreviewData,
    ): IrisOutcome<IrisPrepareResult> {
        val proposalId = nextId("iris-sequence-proposal")
        pending[proposalId] = PendingAction(
            actionId = descriptor.id,
            draft = draft,
            confirmRestart = confirmRestart,
            expectedRevision = state.actionRevision,
            expiresAtEpochMs = expiresAt,
            preview = preview,
        )
        return IrisOutcome.Success(IrisPrepareResult.Ready(IrisPreparedAction(
            proposalId = proposalId,
            actionId = descriptor.id,
            version = descriptor.version,
            parameters = request.parameters,
            impacts = listOf(IrisImpactPreview(
                resource = IrisResourceRef(IrisObservatoryResourceIds.SEQUENCE_STATE),
                changeKey = descriptor.impactKeys.single(),
                disclosure = IrisAccessLevel.CONTROL,
            )),
            confirmation = descriptor.confirmation,
            confirmationProof = IrisConfirmationProof.issue(nextId("iris-sequence-confirm")),
            expiresAtEpochMs = expiresAt,
        )))
    }

    private suspend fun commit(
        descriptor: IrisActionDescriptor,
        request: IrisCommitRequest,
    ): IrisOutcome<IrisCommitResult> {
        val pendingAction = pending[request.proposalId]
            ?: return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.action.preview_not_found", "proposalId")
        if (pendingAction.actionId != descriptor.id) {
            return failure(IrisCapabilityErrorCode.CONFLICT, "iris.action.preview_mismatch", "proposalId")
        }
        val now = nowMillis()
        if (now < 0L) return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.action.clock_unavailable")
        if (pendingAction.expiresAtEpochMs <= now) {
            pending.remove(request.proposalId)
            return failure(IrisCapabilityErrorCode.EXPIRED, "iris.capability.proposal_expired", "proposalId")
        }
        val state = controller.state()
        commonBlocked(state)?.let {
            pending.remove(request.proposalId)
            return failure(IrisCapabilityErrorCode.NOT_READY, it)
        }
        if (state.actionRevision != pendingAction.expectedRevision) {
            pending.remove(request.proposalId)
            return failure(IrisCapabilityErrorCode.CONFLICT, "iris.action.state_changed", "expectedRevision")
        }
        pending.remove(request.proposalId)
        return when (descriptor.id) {
            IrisObservatoryActionIds.SEQUENCE_APPLY_DRAFT -> {
                val draft = pendingAction.draft ?: return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.sequence.draft_missing")
                when (val applied = controller.applyDraft(draft)) {
                    is IrisSequenceOperationOutcome.Failed ->
                        failure(IrisCapabilityErrorCode.NOT_READY, applied.messageKey, "draft")
                    IrisSequenceOperationOutcome.Success -> {
                        val value = IrisValue.Record(linkedMapOf(
                            "applied" to IrisValue.Flag(true),
                            "target" to IrisValue.Text(draft.targetId),
                            "count" to IrisValue.Quantity(draft.count.toDouble(), "count"),
                            "exposure_seconds" to IrisValue.Quantity(draft.exposureSeconds, "s"),
                            "total_seconds" to IrisValue.Quantity(draft.totalSeconds, "s"),
                        ))
                        completed(value, "iris.sequence.apply_draft", controller.state().revision)
                    }
                }
            }
            IrisObservatoryActionIds.SEQUENCE_START -> {
                if (state.phase == SequencePhase.Interrupted && !pendingAction.confirmRestart) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.restart_confirmation_required")
                }
                if (controller.startBlockedByAutofocus()) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.autofocus_busy", "sequence")
                }
                if (!controller.validateCurrent()) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.sequence.draft_incompatible", "draft")
                }
                when (val started = controller.start(pendingAction.confirmRestart)) {
                    is IrisSequenceOperationOutcome.Failed ->
                        failure(IrisCapabilityErrorCode.NOT_READY, started.messageKey, "sequence")
                    IrisSequenceOperationOutcome.Success -> {
                        val jobId = nextId("iris-sequence-start")
                        jobs[jobId] = JobRecord(jobId, JobKind.START)
                        IrisOutcome.Success(IrisCommitResult.Accepted(jobId))
                    }
                }
            }
            IrisObservatoryActionIds.SEQUENCE_PAUSE -> when (val paused = controller.pause()) {
                is IrisSequenceOperationOutcome.Failed -> failure(IrisCapabilityErrorCode.NOT_READY, paused.messageKey, "sequence")
                IrisSequenceOperationOutcome.Success -> completed(
                    sequenceResult(controller.state(), stopRequested = false),
                    "iris.sequence.pause",
                    controller.state().revision,
                )
            }
            IrisObservatoryActionIds.SEQUENCE_RESUME -> when (val resumed = controller.resume()) {
                is IrisSequenceOperationOutcome.Failed -> failure(IrisCapabilityErrorCode.NOT_READY, resumed.messageKey, "sequence")
                IrisSequenceOperationOutcome.Success -> completed(
                    sequenceResult(controller.state(), stopRequested = false),
                    "iris.sequence.resume",
                    controller.state().revision,
                )
            }
            IrisObservatoryActionIds.SEQUENCE_STOP -> when (val stopped = controller.stop()) {
                is IrisSequenceOperationOutcome.Failed -> failure(IrisCapabilityErrorCode.NOT_READY, stopped.messageKey, "sequence")
                IrisSequenceOperationOutcome.Success -> {
                    val jobId = nextId("iris-sequence-stop")
                    jobs[jobId] = JobRecord(jobId, JobKind.STOP)
                    IrisOutcome.Success(IrisCommitResult.Accepted(jobId))
                }
            }
            else -> failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_action")
        }
    }

    private suspend fun observe(request: IrisObserveRequest): IrisOutcome<IrisObserveResult> {
        val job = jobs[request.jobId]
            ?: return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.capability.job_not_found", "jobId")
        val state = controller.state()
        val sequence = maxOf(
            observationSequence.incrementAndGet(),
            (request.afterSequence ?: -1L) + 1L,
        )
        return when (job.kind) {
            JobKind.START -> when (state.phase) {
                SequencePhase.Running, SequencePhase.Paused -> {
                    val progress = state.plannedFrames?.takeIf { it > 0 }?.let {
                        (state.framesDone.toDouble() / it.toDouble()).coerceIn(0.0, 1.0)
                    }
                    IrisOutcome.Success(IrisObserveResult.Running(
                        job.jobId,
                        sequence,
                        progress,
                        "iris.sequence.running",
                    ))
                }
                SequencePhase.Completed -> {
                    jobs.remove(job.jobId)
                    IrisOutcome.Success(IrisObserveResult.Completed(
                        job.jobId,
                        sequence,
                        IrisActionResult(
                            sequenceResult(state, stopRequested = false),
                            sequenceEvidence("iris.sequence.completed", state.revision),
                        ),
                    ))
                }
                SequencePhase.Stopped -> IrisOutcome.Success(IrisObserveResult.Failed(
                    job.jobId,
                    sequence,
                    IrisCapabilityError(IrisCapabilityErrorCode.CANCELLED, "iris.sequence.stopped"),
                ))
                SequencePhase.Interrupted -> IrisOutcome.Success(IrisObserveResult.Failed(
                    job.jobId,
                    sequence,
                    IrisCapabilityError(IrisCapabilityErrorCode.UNAVAILABLE, "iris.sequence.interrupted", retryable = true),
                ))
                SequencePhase.Failed -> IrisOutcome.Success(IrisObserveResult.Failed(
                    job.jobId,
                    sequence,
                    IrisCapabilityError(IrisCapabilityErrorCode.UNAVAILABLE, "iris.sequence.failed"),
                ))
                SequencePhase.Idle -> IrisOutcome.Success(IrisObserveResult.Failed(
                    job.jobId,
                    sequence,
                    IrisCapabilityError(IrisCapabilityErrorCode.UNAVAILABLE, "iris.sequence.not_running"),
                ))
            }
            JobKind.STOP -> when (state.phase) {
                SequencePhase.Running, SequencePhase.Paused -> IrisOutcome.Success(IrisObserveResult.Running(
                    job.jobId,
                    sequence,
                    null,
                    "iris.sequence.stopping",
                ))
                else -> {
                    jobs.remove(job.jobId)
                    IrisOutcome.Success(IrisObserveResult.Completed(
                        job.jobId,
                        sequence,
                        IrisActionResult(
                            sequenceResult(state, stopRequested = true),
                            sequenceEvidence("iris.sequence.stop", state.revision),
                        ),
                    ))
                }
            }
        }
    }

    private suspend fun cancel(request: IrisCancelRequest): IrisOutcome<IrisCancelResult> {
        jobs[request.jobId]
            ?: return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.capability.job_not_found", "jobId")
        return when (val stopped = controller.stop()) {
            is IrisSequenceOperationOutcome.Failed -> failure(IrisCapabilityErrorCode.NOT_READY, stopped.messageKey)
            IrisSequenceOperationOutcome.Success -> {
                jobs.remove(request.jobId)
                IrisOutcome.Success(IrisCancelResult(request.jobId, true))
            }
        }
    }

    private fun sequenceResult(
        state: IrisSequenceActionState,
        stopRequested: Boolean?,
    ): IrisValue.Record {
        val fields = linkedMapOf<String, IrisValue>(
            "phase" to IrisValue.Text(state.phase.name),
            "framesDone" to IrisValue.Quantity(state.framesDone.toDouble(), "count"),
        )
        state.plannedFrames?.let { fields["plannedFrames"] = IrisValue.Quantity(it.toDouble(), "count") }
        stopRequested?.let { fields["stopRequested"] = IrisValue.Flag(it) }
        return IrisValue.Record(fields)
    }

    private fun sequenceEvidence(source: String, revision: Long) = IrisEvidence(
        source = source,
        sourceVersion = IrisCapabilityVersion(1, 0),
        basis = IrisResultBasis.MEASURED,
        sampledAtEpochMs = nowMillis().coerceAtLeast(0L),
        inputRevisions = mapOf(IrisObservatoryResourceIds.SEQUENCE_STATE to revision),
        limitations = listOf("Sequence task state from the local SequenceRuntime."),
    )

    private fun completed(
        value: IrisValue.Record,
        source: String,
        revision: Long,
    ): IrisOutcome<IrisCommitResult> = IrisOutcome.Success(
        IrisCommitResult.Completed(IrisActionResult(value, sequenceEvidence(source, revision)))
    )

    private fun requestDraft(request: IrisPrepareRequest): IrisDraft? {
        val fields = request.parameters.fields
        val target = (fields["target"] as? IrisValue.Text)?.value?.takeIf { it.isNotBlank() } ?: return null
        val count = (fields["count"] as? IrisValue.Quantity)?.value?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        val exposure = (fields["exposure_seconds"] as? IrisValue.Quantity)?.value?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        val respect = (fields["respect_site_horizon"] as? IrisValue.Flag)?.value ?: return null
        val draft = pendingDraft ?: return null
        if (draft.targetId != target || draft.count.toDouble() != count ||
            draft.exposureSeconds != exposure || draft.respectSiteHorizon != respect
        ) return null
        return draft
    }

    private fun commonBlocked(state: IrisSequenceActionState): String? = when {
        !state.enabled -> "iris.sequence.disabled"
        state.remoteActive -> "iris.sequence.remote_session_active"
        else -> null
    }

    private fun callContext(controlGeneration: Long? = null): IrisCallContext {
        val now = nowMillis().coerceAtLeast(0L)
        return IrisCallContext(
            surface = IrisSurface.ANDROID_HOST,
            authority = IrisAuthority.HOST,
            scopeKey = "android-iris-sequence-actions",
            sessionRevision = now,
            requestId = nextId("iris-sequence-action"),
            controlGeneration = controlGeneration,
        )
    }

    private fun nextId(prefix: String): String = "$prefix-${ids.incrementAndGet()}"

    private fun failure(
        code: IrisCapabilityErrorCode,
        messageKey: String,
        field: String? = null,
        retryable: Boolean = false,
    ) = IrisOutcome.Failure(IrisCapabilityError(code, messageKey, field, retryable))

    private companion object {
        const val ACTION_PREVIEW_TTL_MS = 60_000L
    }
}
