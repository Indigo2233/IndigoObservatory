package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.camera.AutoExposureMode
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.camera.GainValueNormalizer
import com.indigo.mobileobservatory.iris.capability.IrisAccessLevel
import com.indigo.mobileobservatory.iris.capability.IrisActionBinding
import com.indigo.mobileobservatory.iris.capability.IrisActionDescriptor
import com.indigo.mobileobservatory.iris.capability.IrisActionId
import com.indigo.mobileobservatory.iris.capability.IrisActionResult
import com.indigo.mobileobservatory.iris.capability.IrisAuthority
import com.indigo.mobileobservatory.iris.capability.IrisCallContext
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
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class IrisCaptureActionState(
    val connected: Boolean,
    val exposureMicroseconds: Float,
    val exposureMinMicroseconds: Float,
    val exposureMaxMicroseconds: Float,
    val gain: Float,
    val gainCapability: GainCapability?,
    val captureFormat: String = "FITS",
    val blockedMessageKey: String?,
    val revision: Long,
)

internal sealed interface IrisCaptureApplyOutcome {
    data class Applied(val readback: Float, val revision: Long) : IrisCaptureApplyOutcome
    data class Blocked(val messageKey: String) : IrisCaptureApplyOutcome
    data class ReadbackUnconfirmed(val messageKey: String) : IrisCaptureApplyOutcome
}

internal sealed interface IrisCaptureSingleOutcome {
    data class Captured(val format: String, val revision: Long) : IrisCaptureSingleOutcome
    data class Failed(val messageKey: String) : IrisCaptureSingleOutcome
}

/** Allow the requested exposure plus 30 seconds for sensor readout and file serialization. */
internal fun irisCaptureCompletionTimeoutMs(exposureMicroseconds: Float): Long {
    val maximumMs = 6 * 60 * 60_000L
    val exposureMs = if (exposureMicroseconds.isFinite() && exposureMicroseconds > 0f) {
        (exposureMicroseconds / 1_000.0).toLong().coerceIn(0L, maximumMs)
    } else {
        0L
    }
    return (exposureMs + 30_000L).coerceIn(30_000L, maximumMs)
}

internal interface IrisCaptureActionController {
    fun state(): IrisCaptureActionState
    suspend fun applyExposure(exposureMicroseconds: Float): IrisCaptureApplyOutcome
    suspend fun applyGain(value: Float): IrisCaptureApplyOutcome
    suspend fun captureSingle(): IrisCaptureSingleOutcome
}

/** Binds typing-level capture actions to the same local ViewModel paths used by the controls. */
internal class CameraViewModelCaptureActionController(
    private val viewModel: CameraViewModel,
    private val readbackTimeoutMs: Long = 5_000L,
) : IrisCaptureActionController {
    override fun state(): IrisCaptureActionState {
        val connection = viewModel.connectionState.value
        val connected = connection is ConnectionState.Connected
        val live = viewModel.stacking.live.state.value.phase
        val liveBusy = live == LiveStackPhase.RUNNING || live == LiveStackPhase.PAUSING
        val sequenceBusy = viewModel.sequenceRuntime.running()
        val manualExposure = viewModel.autoExposureMode.value == AutoExposureMode.OFF
        val deviceBusy = viewModel.irisCaptureBusyReason()
        val blocked = when {
            viewModel.remoteSessionActive.value -> "iris.capture.remote_session_active"
            viewModel.virtualObservation.value != null -> "iris.capture.virtual_observation_active"
            !connected -> "iris.capture.not_connected"
            viewModel.isRecording.value || viewModel.recordingFinalizing.value -> "iris.capture.recording_active"
            liveBusy || sequenceBusy -> "iris.capture.task_active"
            viewModel.gainWriteInProgress.value -> "iris.capture.write_busy"
            !manualExposure -> "iris.capture.auto_exposure_active"
            else -> deviceBusy
        }
        val snapshot = irisCaptureSnapshot(viewModel)
        return IrisCaptureActionState(
            connected = connected,
            exposureMicroseconds = viewModel.exposureUs.value,
            exposureMinMicroseconds = viewModel.exposureUiMinUs.value,
            exposureMaxMicroseconds = viewModel.exposureUiMaxUs.value,
            gain = viewModel.gain.value,
            gainCapability = viewModel.gainCapability.value,
            captureFormat = viewModel.captureFormat.value.name,
            blockedMessageKey = blocked,
            revision = irisContentRevision(snapshot),
        )
    }

    override suspend fun applyExposure(exposureMicroseconds: Float): IrisCaptureApplyOutcome {
        val before = state()
        before.blockedMessageKey?.let { return IrisCaptureApplyOutcome.Blocked(it) }
        if (!withinRange(exposureMicroseconds, before.exposureMinMicroseconds, before.exposureMaxMicroseconds)) {
            return IrisCaptureApplyOutcome.Blocked("iris.capture.exposure_out_of_range")
        }
        try {
            withContext(Dispatchers.Main.immediate) { viewModel.setExposure(exposureMicroseconds) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return IrisCaptureApplyOutcome.Blocked("iris.capture.failed")
        }
        return awaitReadback(
            target = exposureMicroseconds,
            tolerance = max(1f, abs(exposureMicroseconds) * 0.001f),
            read = { viewModel.exposureUs.value },
        )
    }

    override suspend fun applyGain(value: Float): IrisCaptureApplyOutcome {
        val before = state()
        before.blockedMessageKey?.let { return IrisCaptureApplyOutcome.Blocked(it) }
        val capability = before.gainCapability
            ?: return IrisCaptureApplyOutcome.Blocked("iris.capture.gain_unavailable")
        try {
            withContext(Dispatchers.Main.immediate) { viewModel.setGain(value) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return IrisCaptureApplyOutcome.Blocked("iris.capture.failed")
        }
        return awaitReadback(
            target = value,
            tolerance = max(0.01f, abs(value) * 0.0001f),
            read = { viewModel.gain.value },
        )
    }

    override suspend fun captureSingle(): IrisCaptureSingleOutcome {
        val before = state()
        before.blockedMessageKey?.let { return IrisCaptureSingleOutcome.Failed(it) }
        val timeoutMs = irisCaptureCompletionTimeoutMs(before.exposureMicroseconds)
        val outcome = try {
            viewModel.captureSingleFrameForIris(timeoutMs)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return IrisCaptureSingleOutcome.Failed("iris.capture.failed")
        }
        return outcome.fold(
            onSuccess = { format ->
                IrisCaptureSingleOutcome.Captured(
                    format = format,
                    revision = irisContentRevision(irisCaptureSnapshot(viewModel)),
                )
            },
            onFailure = { error ->
                val key = when (error.message) {
                    "iris.capture.completion_unconfirmed" -> "iris.capture.completion_unconfirmed"
                    "iris.capture.remote_session_active" -> "iris.capture.remote_session_active"
                    "iris.capture.simulation_unavailable" -> "iris.capture.simulation_unavailable"
                    "iris.capture.virtual_observation_active" -> "iris.capture.virtual_observation_active"
                    "iris.capture.busy" -> "iris.capture.busy"
                    "iris.capture.disabled" -> "iris.capture.disabled"
                    "iris.capture.not_connected" -> "iris.capture.not_connected"
                    "iris.capture.unsupported_format" -> "iris.capture.unsupported_format"
                    else -> "iris.capture.failed"
                }
                IrisCaptureSingleOutcome.Failed(key)
            },
        )
    }

    private suspend fun awaitReadback(
        target: Float,
        tolerance: Float,
        read: () -> Float,
    ): IrisCaptureApplyOutcome {
        val outcome: IrisCaptureApplyOutcome? = withTimeoutOrNull(readbackTimeoutMs) {
            while (true) {
                val connection = viewModel.connectionState.value
                if (viewModel.remoteSessionActive.value) {
                    return@withTimeoutOrNull IrisCaptureApplyOutcome.Blocked("iris.capture.remote_session_active")
                }
                if (connection !is ConnectionState.Connected) {
                    return@withTimeoutOrNull IrisCaptureApplyOutcome.Blocked("iris.capture.not_connected")
                }
                val current = read()
                if (current.isFinite() && abs(current - target) <= tolerance) {
                    val revision = irisContentRevision(irisCaptureSnapshot(viewModel))
                    return@withTimeoutOrNull IrisCaptureApplyOutcome.Applied(current, revision)
                }
                delay(50L)
            }
            @Suppress("UNREACHABLE_CODE")
            IrisCaptureApplyOutcome.ReadbackUnconfirmed("iris.capture.readback_timeout")
        }
        return outcome ?: IrisCaptureApplyOutcome.ReadbackUnconfirmed("iris.capture.readback_timeout")
    }

    private fun withinRange(value: Float, min: Float, max: Float): Boolean =
        value.isFinite() && min.isFinite() && max.isFinite() &&
            value >= minOf(min, max) - 0.5f && value <= maxOf(min, max) + 0.5f
}

internal data class IrisCaptureActionPreview(
    val actionId: IrisActionId,
    val currentExposureSeconds: Double? = null,
    val requestedExposureSeconds: Double? = null,
    val currentGain: Double? = null,
    val requestedGain: Double? = null,
    val captureFormat: String? = null,
    val sequenceTarget: String? = null,
    val sequenceCount: Int? = null,
    val sequenceExposureSeconds: Double? = null,
    val sequencePhase: String? = null,
    val guideState: String? = null,
    val stackPhase: String? = null,
    val stackTarget: String? = null,
    val stackAccepted: Long? = null,
    val stackStars: Int? = null,
)

internal sealed interface IrisCaptureActionOutcome {
    data class Completed(val result: IrisActionResult) : IrisCaptureActionOutcome
    data class Rejected(val error: IrisCapabilityError) : IrisCaptureActionOutcome
    data class NeedsInput(val issues: List<IrisPreparationIssue>) : IrisCaptureActionOutcome
    data object Cancelled : IrisCaptureActionOutcome
}

/**
 * Shared-contract binding for exposure and gain actions. The runtime never
 * accepts formulas, device handles or model-held confirmation proofs.
 */
internal class IrisCaptureActionRuntime(
    private val controller: IrisCaptureActionController,
    private val liveResources: (suspend () -> Map<IrisResourceId, IrisResolvedComputationResource>)? = null,
    private val nowMillis: () -> Long,
) {
    private data class PendingAction(
        val actionId: IrisActionId,
        val target: Double,
        val expectedRevision: Long,
        val expiresAtEpochMs: Long,
        val preview: IrisCaptureActionPreview,
    )

    private val ids = AtomicLong(0L)
    private val pending = mutableMapOf<String, PendingAction>()
    private val captureDescriptor = requireNotNull(IrisObservatoryResourceModule.descriptor(IrisObservatoryResourceIds.CAPTURE_STATE))
    private val captureActions = IrisObservatoryActionModule.descriptors.filter { it.id.value.startsWith("capture.") }
    private val dispatcher = IrisCapabilityDispatcher(
        modules = listOf(
            IrisModuleRegistration(
                moduleId = IrisModuleId("iris.android.capture-actions"),
                resources = listOf(captureDescriptor),
                actions = captureActions,
                bindings = IrisModuleBindings(
                    resources = mapOf(
                        captureDescriptor.id to IrisResourceBinding(read = { _, _ ->
                            val snapshot = liveResources?.invoke()?.get(captureDescriptor.id)
                            if (snapshot == null) {
                                IrisOutcome.Failure(IrisCapabilityError(
                                    IrisCapabilityErrorCode.UNAVAILABLE,
                                    "iris.capture.resource_unavailable",
                                    "resource",
                                ))
                            } else {
                                val sampledAt = nowMillis().coerceAtLeast(0L)
                                IrisOutcome.Success(IrisReadResult(
                                    resourceId = captureDescriptor.id,
                                    revision = snapshot.revision,
                                    sampledAtEpochMs = sampledAt,
                                    validity = IrisResourceValidity.VALID,
                                    value = snapshot.value,
                                    evidence = IrisEvidence(
                                        source = captureDescriptor.sourceKey,
                                        sourceVersion = captureDescriptor.version,
                                        basis = IrisResultBasis.MEASURED,
                                        sampledAtEpochMs = sampledAt,
                                        inputRevisions = mapOf(captureDescriptor.id to snapshot.revision),
                                    ),
                                ))
                            }
                        }),
                    ),
                    actions = captureActions.associate { descriptor ->
                        descriptor.id to IrisActionBinding(
                            prepare = { _, request -> prepare(descriptor, request) },
                            commit = { _, request -> commit(descriptor, request) },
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
        controlGeneration: Long?,
    ): IrisDeferredPreparation<IrisCaptureActionPreview> {
        val descriptor = IrisObservatoryActionModule.descriptor(actionId)
            ?: return IrisDeferredPreparation.Rejected(IrisCapabilityError(
                IrisCapabilityErrorCode.UNKNOWN_CAPABILITY,
                "iris.capability.unknown_action",
                "actionId",
            ))
        val context = callContext(controlGeneration)
        return when (val outcome = dispatcher.prepare(
            IrisPrepareRequest(
                actionId = actionId,
                expectedVersion = descriptor.version,
                parameters = parameters,
            ),
            context,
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
        confirm: suspend (IrisCaptureActionPreview) -> Boolean,
    ): IrisCaptureActionOutcome {
        val descriptor = IrisObservatoryActionModule.descriptor(actionId)
            ?: return IrisCaptureActionOutcome.Rejected(IrisCapabilityError(
                IrisCapabilityErrorCode.UNKNOWN_CAPABILITY,
                "iris.capability.unknown_action",
                "actionId",
            ))
        val context = callContext()
        val outcome = dispatcher.prepare(
            IrisPrepareRequest(
                actionId = actionId,
                expectedVersion = descriptor.version,
                parameters = parameters,
            ),
            context,
        )
        val prepared = when (outcome) {
            is IrisOutcome.Failure -> return IrisCaptureActionOutcome.Rejected(outcome.error)
            is IrisOutcome.Success -> when (val value = outcome.value) {
                is IrisPrepareResult.NeedsInput -> return IrisCaptureActionOutcome.NeedsInput(value.issues)
                is IrisPrepareResult.Ready -> value.proposal
            }
        }
        val pendingAction = pending[prepared.proposalId]
            ?: return IrisCaptureActionOutcome.Rejected(IrisCapabilityError(
                IrisCapabilityErrorCode.NOT_READY,
                "iris.action.preview_unavailable",
            ))
        if (!confirm(pendingAction.preview)) {
            pending.remove(prepared.proposalId)
            return IrisCaptureActionOutcome.Cancelled
        }
        val commitOutcome = dispatcher.commit(
            IrisCommitRequest(
                actionId = actionId,
                proposalId = prepared.proposalId,
                expectedVersion = prepared.version,
                commandId = nextId("iris-command"),
                confirmationProof = prepared.confirmationProof,
            ),
            callContext(),
        )
        return when (commitOutcome) {
            is IrisOutcome.Failure -> IrisCaptureActionOutcome.Rejected(commitOutcome.error)
            is IrisOutcome.Success -> when (val committed = commitOutcome.value) {
                is IrisCommitResult.Completed -> IrisCaptureActionOutcome.Completed(committed.result)
                is IrisCommitResult.Accepted -> IrisCaptureActionOutcome.Rejected(IrisCapabilityError(
                    IrisCapabilityErrorCode.UNAVAILABLE,
                    "iris.action.async_unavailable",
                ))
            }
        }
    }

    private suspend fun prepare(
        descriptor: IrisActionDescriptor,
        request: IrisPrepareRequest,
    ): IrisOutcome<IrisPrepareResult> {
        val state = controller.state()
        state.blockedMessageKey?.let { return failure(IrisCapabilityErrorCode.NOT_READY, it, "capture") }
        val now = nowMillis()
        if (now < 0L) return failure(IrisCapabilityErrorCode.UNAVAILABLE, "iris.action.clock_unavailable")
        if (request.expectedRevision != null && request.expectedRevision != state.revision) {
            return failure(IrisCapabilityErrorCode.CONFLICT, "iris.action.state_changed", "expectedRevision")
        }
        val expiresAt = now + ACTION_PREVIEW_TTL_MS
        val preview: IrisCaptureActionPreview
        val normalizedParameters: IrisValue.Record
        val target: Double
        return when (descriptor.id) {
            IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE -> {
                val seconds = (request.parameters.fields["exposure_seconds"] as? IrisValue.Quantity)?.value
                    ?: return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.action.invalid_parameters", "exposure_seconds")
                val targetMicroseconds = seconds * 1_000_000.0
                val minimum = minOf(state.exposureMinMicroseconds, state.exposureMaxMicroseconds).toDouble()
                val maximum = maxOf(state.exposureMinMicroseconds, state.exposureMaxMicroseconds).toDouble()
                if (!targetMicroseconds.isFinite() || targetMicroseconds < minimum || targetMicroseconds > maximum) {
                    return IrisOutcome.Success(IrisPrepareResult.NeedsInput(listOf(
                        IrisPreparationIssue("exposure_seconds", IrisPreparationIssueCode.OUT_OF_RANGE, "iris.capture.exposure_out_of_range")
                    )))
                }
                val normalizedSeconds = targetMicroseconds / 1_000_000.0
                normalizedParameters = IrisValue.Record(
                    mapOf("exposure_seconds" to IrisValue.Quantity(normalizedSeconds, "s"))
                )
                target = targetMicroseconds
                preview = IrisCaptureActionPreview(
                    actionId = descriptor.id,
                    currentExposureSeconds = state.exposureMicroseconds / 1_000_000.0,
                    requestedExposureSeconds = normalizedSeconds,
                )
                register(descriptor, request, state, target, expiresAt, preview, normalizedParameters)
            }
            IrisObservatoryActionIds.CAPTURE_SET_GAIN -> {
                val requested = (request.parameters.fields["gain"] as? IrisValue.Quantity)?.value
                    ?: return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.action.invalid_parameters", "gain")
                val capability = state.gainCapability
                    ?: return failure(IrisCapabilityErrorCode.NOT_READY, "iris.capture.gain_unavailable", "gain")
                if (capability.isReadOnly) {
                    return failure(IrisCapabilityErrorCode.NOT_READY, "iris.capture.gain_read_only", "gain")
                }
                val lower = minOf(capability.min, capability.max)
                val upper = maxOf(capability.min, capability.max)
                if (!requested.isFinite() || requested < lower || requested > upper) {
                    return IrisOutcome.Success(IrisPrepareResult.NeedsInput(listOf(
                        IrisPreparationIssue("gain", IrisPreparationIssueCode.OUT_OF_RANGE, "iris.capture.gain_out_of_range")
                    )))
                }
                val input = requested.toFloat()
                val normalized = GainValueNormalizer.normalize(capability, input)
                val tolerance = max(1e-3f, max(abs(capability.step.takeIf { it.isFinite() && it > 0f } ?: 1f) * 1e-3f, 1e-4f))
                if (abs(normalized - input) > tolerance) {
                    return IrisOutcome.Success(IrisPrepareResult.NeedsInput(listOf(
                        IrisPreparationIssue("gain", IrisPreparationIssueCode.OUT_OF_RANGE, "iris.capture.gain_step_unavailable")
                    )))
                }
                normalizedParameters = IrisValue.Record(
                    mapOf("gain" to IrisValue.Quantity(normalized.toDouble(), "gain"))
                )
                target = normalized.toDouble()
                preview = IrisCaptureActionPreview(
                    actionId = descriptor.id,
                    currentGain = state.gain.toDouble(),
                    requestedGain = target,
                )
                register(descriptor, request, state, target, expiresAt, preview, normalizedParameters)
            }
            IrisObservatoryActionIds.CAPTURE_SINGLE -> {
                val count = (request.parameters.fields["count"] as? IrisValue.Quantity)?.value
                    ?: return failure(IrisCapabilityErrorCode.INVALID_INPUT, "iris.action.invalid_parameters", "count")
                if (!count.isFinite() || count != 1.0) {
                    return IrisOutcome.Success(IrisPrepareResult.NeedsInput(listOf(
                        IrisPreparationIssue("count", IrisPreparationIssueCode.OUT_OF_RANGE, "iris.capture.single_count_invalid")
                    )))
                }
                normalizedParameters = request.parameters
                target = 1.0
                preview = IrisCaptureActionPreview(
                    actionId = descriptor.id,
                    currentExposureSeconds = state.exposureMicroseconds / 1_000_000.0,
                    currentGain = state.gain.toDouble(),
                    captureFormat = state.captureFormat,
                )
                register(descriptor, request, state, target, expiresAt, preview, normalizedParameters)
            }
            else -> failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_action", "actionId")
        }
    }

    private fun register(
        descriptor: IrisActionDescriptor,
        request: IrisPrepareRequest,
        state: IrisCaptureActionState,
        target: Double,
        expiresAt: Long,
        preview: IrisCaptureActionPreview,
        parameters: IrisValue.Record,
    ): IrisOutcome<IrisPrepareResult> {
        val proposalId = nextId("iris-proposal")
        val proof = IrisConfirmationProof.issue(nextId("iris-confirm"))
        pending[proposalId] = PendingAction(
            actionId = descriptor.id,
            target = target,
            expectedRevision = state.revision,
            expiresAtEpochMs = expiresAt,
            preview = preview,
        )
        return IrisOutcome.Success(IrisPrepareResult.Ready(IrisPreparedAction(
            proposalId = proposalId,
            actionId = descriptor.id,
            version = descriptor.version,
            parameters = parameters,
            impacts = listOf(IrisImpactPreview(
                resource = IrisResourceRef(IrisObservatoryResourceIds.CAPTURE_STATE),
                changeKey = descriptor.impactKeys.single(),
                disclosure = IrisAccessLevel.CONTROL,
            )),
            confirmation = descriptor.confirmation,
            confirmationProof = proof,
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
        state.blockedMessageKey?.let {
            pending.remove(request.proposalId)
            return failure(IrisCapabilityErrorCode.NOT_READY, it, "capture")
        }
        if (state.revision != pendingAction.expectedRevision) {
            pending.remove(request.proposalId)
            return failure(IrisCapabilityErrorCode.CONFLICT, "iris.action.state_changed", "expectedRevision")
        }
        if (descriptor.id == IrisObservatoryActionIds.CAPTURE_SINGLE) {
            return when (val captured = controller.captureSingle()) {
                is IrisCaptureSingleOutcome.Failed -> {
                    pending.remove(request.proposalId)
                    val code = if (captured.messageKey == "iris.capture.completion_unconfirmed") {
                        IrisCapabilityErrorCode.UNAVAILABLE
                    } else {
                        IrisCapabilityErrorCode.NOT_READY
                    }
                    failure(code, captured.messageKey, "capture")
                }
                is IrisCaptureSingleOutcome.Captured -> {
                    pending.remove(request.proposalId)
                    val completedAt = nowMillis().coerceAtLeast(0L)
                    IrisOutcome.Success(IrisCommitResult.Completed(IrisActionResult(
                        value = IrisValue.Record(mapOf(
                            "format" to IrisValue.Text(captured.format),
                            "cameraStatus" to IrisValue.Text("connected"),
                        )),
                        evidence = IrisEvidence(
                            source = "iris.capture.single",
                            sourceVersion = IrisCapabilityVersion(1, 0),
                            basis = IrisResultBasis.MEASURED,
                            sampledAtEpochMs = completedAt,
                            inputRevisions = mapOf(IrisObservatoryResourceIds.CAPTURE_STATE to captured.revision),
                            limitations = listOf("One local frame was saved by the capture path. File paths are not exposed."),
                        ),
                    )))
                }
            }
        }
        val outcome = when (descriptor.id) {
            IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE -> controller.applyExposure(pendingAction.target.toFloat())
            IrisObservatoryActionIds.CAPTURE_SET_GAIN -> controller.applyGain(pendingAction.target.toFloat())
            else -> return failure(IrisCapabilityErrorCode.UNKNOWN_CAPABILITY, "iris.capability.unknown_action", "actionId")
        }
        return when (outcome) {
            is IrisCaptureApplyOutcome.Blocked -> {
                pending.remove(request.proposalId)
                failure(IrisCapabilityErrorCode.NOT_READY, outcome.messageKey, "capture")
            }
            is IrisCaptureApplyOutcome.ReadbackUnconfirmed -> {
                pending.remove(request.proposalId)
                IrisOutcome.Failure(IrisCapabilityError(
                    IrisCapabilityErrorCode.UNAVAILABLE,
                    outcome.messageKey,
                    field = "capture",
                    retryable = true,
                ))
            }
            is IrisCaptureApplyOutcome.Applied -> {
                pending.remove(request.proposalId)
                val readback = outcome.readback
                val expected = pendingAction.target.toFloat()
                val tolerance = if (descriptor.id == IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE) {
                    max(1f, abs(expected) * 0.001f)
                } else {
                    max(0.01f, abs(expected) * 0.0001f)
                }
                if (abs(readback - expected) > tolerance) {
                    return IrisOutcome.Failure(IrisCapabilityError(
                        IrisCapabilityErrorCode.INVALID_OUTPUT,
                        "iris.capture.readback_mismatch",
                        field = "capture",
                    ))
                }
                val fields = linkedMapOf<String, IrisValue>(
                    "cameraStatus" to IrisValue.Text("connected"),
                )
                val source: String
                when (descriptor.id) {
                    IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE -> {
                        fields["exposureMicroseconds"] = IrisValue.Quantity(readback.toDouble(), "us")
                        source = "iris.capture.exposure"
                    }
                    IrisObservatoryActionIds.CAPTURE_SET_GAIN -> {
                        fields["gain"] = IrisValue.Quantity(readback.toDouble(), "gain")
                        source = "iris.capture.gain"
                    }
                    else -> error("unreachable")
                }
                val completedAt = nowMillis().coerceAtLeast(0L)
                IrisOutcome.Success(IrisCommitResult.Completed(IrisActionResult(
                    value = IrisValue.Record(fields),
                    evidence = IrisEvidence(
                        source = source,
                        sourceVersion = IrisCapabilityVersion(1, 0),
                        basis = IrisResultBasis.MEASURED,
                        sampledAtEpochMs = completedAt,
                        inputRevisions = mapOf(IrisObservatoryResourceIds.CAPTURE_STATE to outcome.revision),
                        limitations = listOf("Local camera setting readback. No frame was captured."),
                    ),
                )))
            }
        }
    }

    private fun callContext(controlGeneration: Long? = null): IrisCallContext {
        val now = nowMillis().coerceAtLeast(0L)
        return IrisCallContext(
            surface = IrisSurface.ANDROID_HOST,
            authority = IrisAuthority.HOST,
            scopeKey = "android-iris-capture-actions",
            sessionRevision = now,
            requestId = nextId("iris-action"),
            controlGeneration = controlGeneration,
        )
    }

    private fun nextId(prefix: String): String = "$prefix-${ids.incrementAndGet()}"

    private fun failure(code: IrisCapabilityErrorCode, messageKey: String, field: String? = null) =
        IrisOutcome.Failure(IrisCapabilityError(code, messageKey, field))

    private companion object {
        const val ACTION_PREVIEW_TTL_MS = 60_000L
    }
}
