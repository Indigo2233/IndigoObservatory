package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.iris.capability.IrisActionId
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityError
import com.indigo.mobileobservatory.iris.capability.IrisCapabilityVersion
import com.indigo.mobileobservatory.iris.capability.IrisCommitResult
import com.indigo.mobileobservatory.iris.capability.IrisOutcome
import com.indigo.mobileobservatory.iris.capability.IrisPreparationIssue
import com.indigo.mobileobservatory.iris.capability.IrisPreparedAction

/** A Host-held proposal whose confirmation proof never leaves the Host process. */
internal data class IrisDeferredAction(
    val actionId: IrisActionId,
    val proposalId: String,
    val version: IrisCapabilityVersion,
    val preview: IrisCaptureActionPreview,
    val expiresAtEpochMs: Long?,
    val commit: suspend (commandId: String) -> IrisOutcome<IrisCommitResult>,
)

internal data class IrisDeferredPrepared<P>(
    val proposal: IrisPreparedAction,
    val preview: P,
    val commit: suspend (commandId: String) -> IrisOutcome<IrisCommitResult>,
)

internal sealed interface IrisDeferredPreparation<out P> {
    data class Ready<P>(val prepared: IrisDeferredPrepared<P>) : IrisDeferredPreparation<P>
    data class NeedsInput(val issues: List<IrisPreparationIssue>) : IrisDeferredPreparation<Nothing>
    data class Rejected(val error: IrisCapabilityError) : IrisDeferredPreparation<Nothing>
}
