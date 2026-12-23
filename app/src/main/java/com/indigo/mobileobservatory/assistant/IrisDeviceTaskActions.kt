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
import com.indigo.mobileobservatory.iris.capability.IrisReadResult
import com.indigo.mobileobservatory.iris.capability.IrisResourceBinding
import com.indigo.mobileobservatory.iris.capability.IrisResourceDescriptor
import com.indigo.mobileobservatory.iris.capability.IrisResourceId
import com.indigo.mobileobservatory.iris.capability.IrisResourceRef
import com.indigo.mobileobservatory.iris.capability.IrisResourceValidity
import com.indigo.mobileobservatory.iris.capability.IrisResolvedComputationResource
import com.indigo.mobileobservatory.iris.capability.IrisResultBasis
import com.indigo.mobileobservatory.iris.capability.IrisSurface
import com.indigo.mobileobservatory.iris.capability.IrisValue
import com.indigo.mobileobservatory.mount.MountAccessMode
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class IrisGuideActionState(
    val remoteActive: Boolean,
    val guideCameraConnected: Boolean,
    val exposing: Boolean,
    val mountConnected: Boolean,
    val mountWritable: Boolean,
    val planetTracking: Boolean,
    val running: Boolean,
    val starting: Boolean,
    val calibrating: Boolean,
    val calibrationState: String,
    val starSelected: Boolean,
    val starCount: Int,
    val revision: Long,
) {
    internal val actionRevision: Long
        get() = irisContentRevision(IrisValue.Record(linkedMapOf(
            "remoteActive" to IrisValue.Flag(remoteActive),
            "guideCameraConnected" to IrisValue.Flag(guideCameraConnected),
            "exposing" to IrisValue.Flag(exposing),
            "mountConnected" to IrisValue.Flag(mountConnected),
            "mountWritable" to IrisValue.Flag(mountWritable),
            "planetTracking" to IrisValue.Flag(planetTracking),
            "running" to IrisValue.Flag(running),
            "starting" to IrisValue.Flag(starting),
            "calibrating" to IrisValue.Flag(calibrating),
            "calibrationState" to IrisValue.Text(calibrationState),
            "starSelected" to IrisValue.Flag(starSelected),
        )))
}

internal data class IrisStackActionState(
    val remoteActive: Boolean,
    val phase: LiveStackPhase,
    val target: String,
    val accepted: Long,
    val stars: Int,
    val startIssue: String?,
    val revision: Long,
) {
    internal fun actionRevision(actionId: IrisActionId): Long {
        val fields = linkedMapOf(
            "remoteActive" to IrisValue.Flag(remoteActive),
            "phase" to IrisValue.Text(phase.name),
        )
        if (actionId == IrisObservatoryActionIds.STACK_START_LIVE) {
            fields["target"] = IrisValue.Text(target)
            fields["startIssue"] = IrisValue.Text(startIssue.orEmpty())
        }
        return irisContentRevision(IrisValue.Record(fields))
    }
}

internal sealed interface IrisDeviceTaskOutcome {
    data object Success : IrisDeviceTaskOutcome
    data class Failed(val messageKey: String) : IrisDeviceTaskOutcome
}

internal interface IrisDeviceTaskActionController {
    fun guideState(): IrisGuideActionState
    fun stackState(): IrisStackActionState
    suspend fun startGuiding(): IrisDeviceTaskOutcome
    suspend fun stopGuiding(): IrisDeviceTaskOutcome
    suspend fun startLiveStack(): IrisDeviceTaskOutcome
    suspend fun pauseLiveStack(): IrisDeviceTaskOutcome
    suspend fun resetLiveStack(): IrisDeviceTaskOutcome
}

internal class CameraViewModelDeviceTaskActionController(
    private val viewModel: CameraViewModel,
) : IrisDeviceTaskActionController {
    override fun guideState(): IrisGuideActionState {
        val state = IrisValue.Record(linkedMapOf(
            "guideCameraStatus" to IrisValue.Text(connectionStatus(viewModel.guideConnectionState.value)),
            "running" to IrisValue.Flag(viewModel.guideRunning.value),
            "starting" to IrisValue.Flag(viewModel.guideAutoStarting.value),
            "calibrating" to IrisValue.Flag(viewModel.guideCalibrating.value),
            "calibrationState" to IrisValue.Text(viewModel.guideCalibrationState.value.name),
            "starSelected" to IrisValue.Flag(viewModel.guideReferenceStar.value != null),
            "starCount" to IrisValue.Quantity(viewModel.guideStars.value.size.toDouble(), "count"),
        ))
        return IrisGuideActionState(
            remoteActive = viewModel.remoteSessionActive.value,
            guideCameraConnected = viewModel.guideConnectionState.value is ConnectionState.Connected,
            exposing = viewModel.guideExposing.value,
            mountConnected = viewModel.mountConnectionState.value == MountConnectionState.Connected,
            mountWritable = viewModel.mountAccessMode.value == MountAccessMode.READ_WRITE,
            planetTracking = viewModel.mountMotionState.value.type == MountMotionType.PLANET_TRACKING,
            running = viewModel.guideRunning.value,
            starting = viewModel.guideAutoStarting.value,
            calibrating = viewModel.guideCalibrating.value,
            calibrationState = viewModel.guideCalibrationState.value.name,
            starSelected = viewModel.guideReferenceStar.value != null,
            starCount = viewModel.guideStars.value.size,
            revision = irisContentRevision(state),
        )
    }

    override fun stackState(): IrisStackActionState {
        val live = viewModel.stacking.live.state.value
        val value = IrisValue.Record(linkedMapOf(
            "phase" to IrisValue.Text(live.phase.name),
            "target" to IrisValue.Text(viewModel.stacking.liveTarget.value.name),
            "accepted" to IrisValue.Quantity(live.accepted.toDouble(), "count"),
            "stars" to IrisValue.Quantity(live.stars.toDouble(), "count"),
        ))
        return IrisStackActionState(
            remoteActive = viewModel.remoteSessionActive.value,
            phase = live.phase,
            target = viewModel.stacking.liveTarget.value.name,
            accepted = live.accepted,
            stars = live.stars,
            startIssue = viewModel.liveStackStartIssue()?.let(::mapStackIssue),
            revision = irisContentRevision(value),
        )
    }

    override suspend fun startGuiding(): IrisDeviceTaskOutcome = withContext(Dispatchers.Main.immediate) {
        viewModel.startGuiding()
        if (viewModel.guideAutoStarting.value || viewModel.guideRunning.value) IrisDeviceTaskOutcome.Success
        else IrisDeviceTaskOutcome.Failed("iris.guide.start_failed")
    }

    override suspend fun stopGuiding(): IrisDeviceTaskOutcome = withContext(Dispatchers.Main.immediate) {
        viewModel.setGuideRunning(false)
        if (!viewModel.guideRunning.value && !viewModel.guideAutoStarting.value && !viewModel.guideCalibrating.value) {
            IrisDeviceTaskOutcome.Success
        } else IrisDeviceTaskOutcome.Failed("iris.guide.stop_failed")
    }

    override suspend fun startLiveStack(): IrisDeviceTaskOutcome = withContext(Dispatchers.Main.immediate) {
        viewModel.startLiveStack()
        if (viewModel.stacking.live.state.value.phase == LiveStackPhase.RUNNING) IrisDeviceTaskOutcome.Success
        else IrisDeviceTaskOutcome.Failed("iris.stack.start_failed")
    }

    override suspend fun pauseLiveStack(): IrisDeviceTaskOutcome = withContext(Dispatchers.Main.immediate) {
        viewModel.pauseLiveStack()
        if (viewModel.stacking.live.state.value.phase in setOf(LiveStackPhase.PAUSING, LiveStackPhase.PAUSED)) {
            IrisDeviceTaskOutcome.Success
        } else IrisDeviceTaskOutcome.Failed("iris.stack.pause_failed")
    }

    override suspend fun resetLiveStack(): IrisDeviceTaskOutcome = withContext(Dispatchers.Main.immediate) {
        viewModel.resetLiveStack()
        if (viewModel.stacking.live.state.value.phase == LiveStackPhase.EMPTY) IrisDeviceTaskOutcome.Success
        else IrisDeviceTaskOutcome.Failed("iris.stack.reset_failed")
    }

    private fun mapStackIssue(issue: String): String = when (issue) {
        "connect_camera" -> "iris.stack.camera_required"
        "preview_only_camera", "high_bit_science_required", "unknown_science_layout" -> "iris.stack.camera_not_ready"
        "settings_busy" -> "iris.stack.settings_busy"
        "software_exposure_unknown" -> "iris.stack.exposure_unverified"
        "disable_auto_exposure" -> "iris.stack.auto_exposure_active"
        "capture_paused" -> "iris.stack.preview_paused"
        "processing_size", "memory_budget", "input_budget", "bayer_hardware_bin" -> "iris.stack.resource_limit"
        "wait_frame" -> "iris.stack.wait_frame"
        else -> "iris.stack.start_unavailable"
    }
}

internal data class IrisDeviceTaskPreviewData(
    val guideState: String? = null,
    val stackPhase: String? = null,
    val stackTarget: String? = null,
    val stackAccepted: Long? = null,
    val stackStars: Int? = null,
)

internal sealed interface IrisDeviceTaskActionOutcome {
    data class Completed(val result: IrisActionResult) : IrisDeviceTaskActionOutcome
    data class Accepted(val jobId: String, val result: IrisValue.Record) : IrisDeviceTaskActionOutcome
    data class Rejected(val error: IrisCapabilityError) : IrisDeviceTaskActionOutcome
    data object Cancelled : IrisDeviceTaskActionOutcome
}

internal class IrisDeviceTaskActionRuntime(
    private val controller: IrisDeviceTaskActionController,
    private val liveResources: (suspend () -> Map<IrisResourceId, IrisResolvedComputationResource>)? = null,
    private val nowMillis: () -> Long,
) {
    private data class PendingAction(
        val actionId: IrisActionId,
        val expectedRevision: Long,
        val expiresAtEpochMs: Long,
        val preview: IrisDeviceTaskPreviewData,
    )

    private val ids = AtomicLong(0L)
    private val observationSequence = AtomicLong(0L)
    private val pending = mutableMapOf<String, PendingAction>()
    private val guideJobs = mutableSetOf<String>()
    private val actionIds = listOf(
        IrisObservatoryActionIds.GUIDE_START,
        IrisObservatoryActionIds.GUIDE_STOP,
        IrisObservatoryActionIds.STACK_START_LIVE,
        IrisObservatoryActionIds.STACK_PAUSE_LIVE,
        IrisObservatoryActionIds.STACK_RESET_LIVE,
    )
    private val descriptors = IrisObservatoryActionModule.descriptors.filter { it.id in actionIds }
    private val guideDescriptor = requireNotNull(
        IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.GUIDING_STATE)
    )
    private val stackDescriptor = requireNotNull(
        IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.STACKING_STATE)
    )
    private val dispatcher = IrisCapabilityDispatcher(
        modules = listOf(
            IrisModuleRegistration(
                moduleId = IrisModuleId("iris.android.device-task-actions"),
                resources = listOf(guideDescriptor, stackDescriptor),
                actions = descriptors,
                bindings = IrisModuleBindings(
                    resources = mapOf(
                        guideDescriptor.id to IrisResourceBinding(read = { _, _ -> readGuide() }),
                        stackDescriptor.id to IrisResourceBinding(read = { _, _ -> readStack() }),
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
        controlGeneration: Long?,
    ): IrisDeferredPreparation<IrisDeviceTaskPreviewData> {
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
                parameters = IrisValue.Record(emptyMap()),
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
        confirm: suspend (IrisDeviceTaskPreviewData) -> Boolean,
    ): IrisDeviceTaskActionOutcome {
        val descriptor = descriptors.firstOrNull { it.id == actionId }
            ?: return IrisDeviceTaskActionOutcome.Rejected(IrisCapabilityError(
                IrisCapabilityErrorCode.UNKNOWN_CAPABILITY,
                "iris.capability.unknown_action",
                "actionId",
            ))
        val outcome = dispatcher.prepare(
            IrisPrepareRequest(
                actionId = actionId,
                expectedVersion = descriptor.version,
                parameters = IrisValue.Record(emptyMap()),
            ),
            callContext(),
        )
        val prepared = when (outcome) {
            is IrisOutcome.Failure -> return IrisDeviceTaskActionOutcome.Rejected(outcome.error)
            is IrisOutcome.Success -> (outcome.value as IrisPrepareResult.Ready).proposal
        }
        val pendingAction = pending[prepared.proposalId]
            ?: return IrisDeviceTaskActionOutcome.Rejected(IrisCapabilityError(
                IrisCapabilityErrorCode.NOT_READY,
                "iris.action.preview_unavailable",
            ))
        if (!confirm(pendingAction.preview)) {
            pending.remove(prepared.proposalId)
            return IrisDeviceTaskActionOutcome.Cancelled
        }
        val committed = dispatcher.commit(
            IrisCommitRequest(
                actionId = actionId,
                proposalId = prepared.proposalId,
                expectedVersion = prepared.version,
                commandId = nextId("iris-task-command"),
                confirmationProof = prepared.confirmationProof,
            ),
            callContext(),
        )
        return when (committed) {
            is IrisOutcome.Failure -> IrisDeviceTaskActionOutcome.Rejected(committed.error)
            is IrisOutcome.Success -> when (val result = committed.value) {
                is IrisCommitResult.Accepted -> IrisDeviceTaskActionOutcome.Accepted(
                    result.operationId,
                    guideResult(controller.guideState()),
                )
                is IrisCommitResult.Completed -> IrisDeviceTaskActionOutcome.Completed(result.result)
            }
        }
    }

    suspend fun observeGuide(jobId: String, afterSequence: Long? = null): IrisOutcome<IrisObserveResult> =
        dispatcher.observe(
            IrisObserveRequest(IrisObservedKind.ACTION, jobId, afterSequence),
            callContext(),
        )

    suspend fun cancelGuide(jobId: String): IrisOutcome<IrisCancelResult> =
        dispatcher.cancel(
            IrisCancelRequest(IrisObservedKind.ACTION, jobId),
            callContext(),
        )

    private suspend fun readGuide(): IrisOutcome<IrisReadResult> {
        val state = controller.guideState()
        val snapshot = liveResources?.invoke()?.get(guideDescriptor.id)
        val value = snapshot?.value ?: guideResult(state)
        val revision = snapshot?.revision ?: state.revision
        val sampledAt = nowMillis().coerceAtLeast(0L)
        return IrisOutcome.Success(IrisReadResult(
            guideDescriptor.id,
            revision,
            sampledAt,
            IrisResourceValidity.VALID,
            value,
            evidence(guideDescriptor, revision, sampledAt),
        ))
    }

    private suspend fun readStack(): IrisOutcome<IrisReadResult> {
        val state = controller.stackState()
        val snapshot = liveResources?.invoke()?.get(stackDescriptor.id)
        val value = snapshot?.value ?: stackResult(state)
        val revision = snapshot?.revision ?: state.revision
        val sampledAt = nowMillis().coerceAtLeast(0L)
        return IrisOutcome.Success(IrisReadResult(
            stackDescriptor.id,
            revision,
            sampledAt,
            IrisResourceValidity.VALID,
            value,
            evidence(stackDescriptor, revision, sampledAt),
        ))
    }

    private fun prepare(
        descriptor: IrisActionDescriptor,
        request: IrisPrepareRequest,
    ): IrisOutcome<IrisPrepareResult> {
        val now = nowMillis()
        if (now < 0L) return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.action.clock_unavailable")
        val preview: IrisDeviceTaskPreviewData
        val revision: Long
        when (descriptor.id) {
            IrisObservatoryActionIds.GUIDE_START -> {
                val state = controller.guideState()
                if (state.remoteActive) return failure(IrisCapabilityErrorCode.NOT_READY, "iris.remote.session_active")
                if (state.running) return failure(IrisCapabilityErrorCode.NOT_READY, "iris.guide.already_running")
                if (state.starting || state.calibrating) return failure(IrisCapabilityErrorCode.NOT_READY, "iris.guide.busy")
                if (state.planetTracking) return failure(IrisCapabilityErrorCode.NOT_READY, "iris.guide.planet_tracking")
                if (!state.guideCameraConnected || !state.exposing) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.guide.exposure_not_ready")
                }
                if (!state.starSelected) return failure(IrisCapabilityErrorCode.NOT_READY, "iris.guide.star_required")
                if (!state.mountConnected) return failure(IrisCapabilityErrorCode.NOT_READY, "iris.guide.mount_not_connected")
                if (!state.mountWritable) return failure(IrisCapabilityErrorCode.NOT_READY, "iris.guide.mount_read_only")
                revision = state.actionRevision
                preview = IrisDeviceTaskPreviewData(
                    guideState = "calibration=${state.calibrationState}",
                )
            }
            IrisObservatoryActionIds.GUIDE_STOP -> {
                val state = controller.guideState()
                if (state.remoteActive) return failure(IrisCapabilityErrorCode.NOT_READY, "iris.remote.session_active")
                if (!state.running && !state.starting && !state.calibrating) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.guide.not_running")
                }
                revision = state.actionRevision
                preview = IrisDeviceTaskPreviewData(guideState = "running=${state.running}, starting=${state.starting}")
            }
            IrisObservatoryActionIds.STACK_START_LIVE,
            IrisObservatoryActionIds.STACK_PAUSE_LIVE,
            IrisObservatoryActionIds.STACK_RESET_LIVE -> {
                val state = controller.stackState()
                if (state.remoteActive) return failure(IrisCapabilityErrorCode.NOT_READY, "iris.remote.session_active")
                when (descriptor.id) {
                    IrisObservatoryActionIds.STACK_START_LIVE -> {
                        if (state.phase !in setOf(LiveStackPhase.EMPTY, LiveStackPhase.PAUSED)) {
                            return failure(IrisCapabilityErrorCode.NOT_READY, "iris.stack.not_ready")
                        }
                        state.startIssue?.let { return failure(IrisCapabilityErrorCode.NOT_READY, it) }
                    }
                    IrisObservatoryActionIds.STACK_PAUSE_LIVE -> if (state.phase !in setOf(LiveStackPhase.RUNNING, LiveStackPhase.PAUSING)) {
                        return failure(IrisCapabilityErrorCode.NOT_READY, "iris.stack.not_running")
                    }
                    IrisObservatoryActionIds.STACK_RESET_LIVE -> if (state.phase == LiveStackPhase.EMPTY) {
                        return failure(IrisCapabilityErrorCode.NOT_READY, "iris.stack.already_empty")
                    }
                }
                revision = state.actionRevision(descriptor.id)
                preview = IrisDeviceTaskPreviewData(
                    stackPhase = state.phase.name,
                    stackTarget = state.target,
                    stackAccepted = state.accepted,
                    stackStars = state.stars,
                )
            }
            else -> return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_action")
        }
        if (request.expectedRevision != null && request.expectedRevision != revision) {
            return failure(IrisCapabilityErrorCode.CONFLICT, "iris.action.state_changed", "expectedRevision")
        }
        val proposalId = nextId("iris-task-proposal")
        pending[proposalId] = PendingAction(descriptor.id, revision, now + ACTION_PREVIEW_TTL_MS, preview)
        val targetId = if (descriptor.id.value.startsWith("guide.")) guideDescriptor.id else stackDescriptor.id
        return IrisOutcome.Success(IrisPrepareResult.Ready(IrisPreparedAction(
            proposalId = proposalId,
            actionId = descriptor.id,
            version = descriptor.version,
            parameters = request.parameters,
            impacts = listOf(IrisImpactPreview(
                resource = IrisResourceRef(targetId),
                changeKey = descriptor.impactKeys.single(),
                disclosure = IrisAccessLevel.CONTROL,
            )),
            confirmation = descriptor.confirmation,
            confirmationProof = IrisConfirmationProof.issue(nextId("iris-task-confirm")),
            expiresAtEpochMs = now + ACTION_PREVIEW_TTL_MS,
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
        val currentRevision = if (descriptor.id.value.startsWith("guide.")) {
            controller.guideState().actionRevision
        } else {
            controller.stackState().actionRevision(descriptor.id)
        }
        if (currentRevision != pendingAction.expectedRevision) {
            pending.remove(request.proposalId)
            return failure(IrisCapabilityErrorCode.CONFLICT, "iris.action.state_changed", "expectedRevision")
        }
        pending.remove(request.proposalId)
        return when (descriptor.id) {
            IrisObservatoryActionIds.GUIDE_START -> when (val started = controller.startGuiding()) {
                is IrisDeviceTaskOutcome.Failed ->
                    failure(IrisCapabilityErrorCode.NOT_READY, started.messageKey, "guide")
                IrisDeviceTaskOutcome.Success -> {
                    val jobId = nextId("iris-guide-start")
                    guideJobs += jobId
                    IrisOutcome.Success(IrisCommitResult.Accepted(jobId))
                }
            }
            IrisObservatoryActionIds.GUIDE_STOP -> when (val stopped = controller.stopGuiding()) {
                is IrisDeviceTaskOutcome.Failed ->
                    failure(IrisCapabilityErrorCode.NOT_READY, stopped.messageKey, "guide")
                IrisDeviceTaskOutcome.Success -> completedGuide("iris.guide.stop")
            }
            IrisObservatoryActionIds.STACK_START_LIVE -> when (val started = controller.startLiveStack()) {
                is IrisDeviceTaskOutcome.Failed ->
                    failure(IrisCapabilityErrorCode.NOT_READY, started.messageKey, "stack")
                IrisDeviceTaskOutcome.Success -> completedStack("iris.stack.start_live")
            }
            IrisObservatoryActionIds.STACK_PAUSE_LIVE -> when (val paused = controller.pauseLiveStack()) {
                is IrisDeviceTaskOutcome.Failed ->
                    failure(IrisCapabilityErrorCode.NOT_READY, paused.messageKey, "stack")
                IrisDeviceTaskOutcome.Success -> completedStack("iris.stack.pause_live")
            }
            IrisObservatoryActionIds.STACK_RESET_LIVE -> when (val reset = controller.resetLiveStack()) {
                is IrisDeviceTaskOutcome.Failed ->
                    failure(IrisCapabilityErrorCode.NOT_READY, reset.messageKey, "stack")
                IrisDeviceTaskOutcome.Success -> completedStack("iris.stack.reset_live")
            }
            else -> failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_action")
        }
    }

    private fun observe(request: IrisObserveRequest): IrisOutcome<IrisObserveResult> {
        if (request.jobId !in guideJobs) {
            return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.capability.job_not_found", "jobId")
        }
        val state = controller.guideState()
        val sequence = maxOf(
            observationSequence.incrementAndGet(),
            (request.afterSequence ?: -1L) + 1L,
        )
        return when {
            state.running -> {
                guideJobs.remove(request.jobId)
                IrisOutcome.Success(IrisObserveResult.Completed(
                    request.jobId,
                    sequence,
                    IrisActionResult(guideResult(state), guideEvidence("iris.guide.running", state.revision)),
                ))
            }
            state.starting || state.calibrating -> IrisOutcome.Success(IrisObserveResult.Running(
                request.jobId,
                sequence,
                null,
                if (state.calibrating) "iris.guide.calibrating" else "iris.guide.starting",
            ))
            else -> IrisOutcome.Success(IrisObserveResult.Failed(
                request.jobId,
                sequence,
                IrisCapabilityError(IrisCapabilityErrorCode.UNAVAILABLE, "iris.guide.start_failed"),
            ))
        }
    }

    private suspend fun cancel(request: IrisCancelRequest): IrisOutcome<IrisCancelResult> {
        if (request.jobId !in guideJobs) {
            return failure(IrisCapabilityErrorCode.NOT_FOUND, "iris.capability.job_not_found", "jobId")
        }
        return when (val stopped = controller.stopGuiding()) {
            is IrisDeviceTaskOutcome.Failed -> failure(IrisCapabilityErrorCode.NOT_READY, stopped.messageKey)
            IrisDeviceTaskOutcome.Success -> {
                guideJobs.remove(request.jobId)
                IrisOutcome.Success(IrisCancelResult(request.jobId, true))
            }
        }
    }

    private fun guideResult(state: IrisGuideActionState): IrisValue.Record = IrisValue.Record(linkedMapOf(
        "running" to IrisValue.Flag(state.running),
        "starting" to IrisValue.Flag(state.starting),
        "calibrating" to IrisValue.Flag(state.calibrating),
        "calibrationState" to IrisValue.Text(state.calibrationState),
        "starCount" to IrisValue.Quantity(state.starCount.toDouble(), "count"),
    ))

    private fun stackResult(state: IrisStackActionState): IrisValue.Record = IrisValue.Record(linkedMapOf(
        "phase" to IrisValue.Text(state.phase.name),
        "liveAccepted" to IrisValue.Quantity(state.accepted.toDouble(), "count"),
        "liveStars" to IrisValue.Quantity(state.stars.toDouble(), "count"),
    ))

    private fun completedGuide(source: String): IrisOutcome<IrisCommitResult> {
        val state = controller.guideState()
        return IrisOutcome.Success(IrisCommitResult.Completed(IrisActionResult(
            guideResult(state),
            guideEvidence(source, state.revision),
        )))
    }

    private fun completedStack(source: String): IrisOutcome<IrisCommitResult> {
        val state = controller.stackState()
        return IrisOutcome.Success(IrisCommitResult.Completed(IrisActionResult(
            stackResult(state),
            stackEvidence(source, state.revision),
        )))
    }

    private fun guideEvidence(source: String, revision: Long) = IrisEvidence(
        source = source,
        sourceVersion = IrisCapabilityVersion(1, 0),
        basis = IrisResultBasis.MEASURED,
        sampledAtEpochMs = nowMillis().coerceAtLeast(0L),
        inputRevisions = mapOf(IrisObservatoryResourceIds.GUIDING_STATE to revision),
    )

    private fun stackEvidence(source: String, revision: Long) = IrisEvidence(
        source = source,
        sourceVersion = IrisCapabilityVersion(1, 0),
        basis = IrisResultBasis.MEASURED,
        sampledAtEpochMs = nowMillis().coerceAtLeast(0L),
        inputRevisions = mapOf(IrisObservatoryResourceIds.STACKING_STATE to revision),
    )

    private fun evidence(descriptor: IrisResourceDescriptor, revision: Long, sampledAt: Long) =
        IrisEvidence(
            source = descriptor.sourceKey,
            sourceVersion = descriptor.version,
            basis = IrisResultBasis.MEASURED,
            sampledAtEpochMs = sampledAt,
            inputRevisions = mapOf(descriptor.id to revision),
        )

    private fun callContext(controlGeneration: Long? = null): IrisCallContext {
        val now = nowMillis().coerceAtLeast(0L)
        return IrisCallContext(
            surface = IrisSurface.ANDROID_HOST,
            authority = IrisAuthority.HOST,
            scopeKey = "android-iris-device-task-actions",
            sessionRevision = now,
            requestId = nextId("iris-task-action"),
            controlGeneration = controlGeneration,
        )
    }

    private fun nextId(prefix: String): String = "$prefix-${ids.incrementAndGet()}"

    private fun failure(
        code: IrisCapabilityErrorCode,
        messageKey: String,
        field: String? = null,
    ) = IrisOutcome.Failure(IrisCapabilityError(code, messageKey, field))

    private companion object {
        const val ACTION_PREVIEW_TTL_MS = 60_000L
    }
}
