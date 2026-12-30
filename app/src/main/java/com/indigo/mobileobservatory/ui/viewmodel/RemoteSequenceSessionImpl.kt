package com.indigo.mobileobservatory.ui.viewmodel

import com.indigo.mobileobservatory.remote.RemoteClientController
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteCommand
import com.indigo.mobileobservatory.remote.RemoteSequenceRowSpec
import com.indigo.mobileobservatory.remote.RemoteSequenceTargetSpec
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequenceCenterPolicy
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.sequence.SequenceRemoteSession
import com.indigo.mobileobservatory.sequence.SequenceRunState
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.SequenceTemplateCatalog
import com.indigo.mobileobservatory.sequence.SequenceTemplateKind
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject

internal interface RemoteSequenceTransport {
    val state: StateFlow<RemoteClientState>
    suspend fun executeJsonAndWait(command: RemoteCommand): JSONObject
    fun submit(command: RemoteCommand)
}

/**
 * Adapts the native sequence editor to the Host-owned sequence. The Client
 * draft stays editable; Start uploads the draft (simple rows or an advanced
 * NINA document) using the revision of the synced snapshot so concurrent Host
 * edits are never silently overwritten.
 */
internal class RemoteSequenceSessionImpl(
    private val transport: RemoteSequenceTransport,
    private val scope: CoroutineScope
) : SequenceRemoteSession {
    constructor(client: RemoteClientController, scope: CoroutineScope) : this(
        transport = object : RemoteSequenceTransport {
            override val state: StateFlow<RemoteClientState> = client.state
            override suspend fun executeJsonAndWait(command: RemoteCommand): JSONObject =
                client.executeJsonAndWait(command)
            override fun submit(command: RemoteCommand) {
                client.submit(command)
            }
        },
        scope = scope
    )

    @Volatile
    private var syncedSnapshotRevision: Int? = null

    internal fun snapshotRevision(): Int? = syncedSnapshotRevision

    private fun currentExpectedRevision(): Int? =
        syncedSnapshotRevision ?: transport.state.value.sequence.revision

    private fun updateRevisionFromResponse(response: JSONObject) {
        response.optJSONObject("result")?.optInt("revision")?.takeIf { it > 0 }?.let {
            syncedSnapshotRevision = it
        }
    }

    /**
     * Hydrate the legacy Android editor from the Host snapshot once per control
     * session and pin its revision. Subsequent telemetry polls must not advance
     * expectedRevision underneath an unrefreshed local draft.
     */
    internal fun syncSnapshotIfNeeded(runtime: SequenceRuntime, remote: RemoteClientState) {
        if (!remote.isRemoteActive) {
            syncedSnapshotRevision = null
            return
        }
        val revision = remote.sequence.revision
        if (revision == null) {
            syncedSnapshotRevision = null
            return
        }
        if (syncedSnapshotRevision != null) return
        val remotePhase = remoteSequenceRunState(remote).phase
        val remoteRunning = remotePhase == SequencePhase.Running || remotePhase == SequencePhase.Paused
        if (runtime.running() || remoteRunning || runtime.locked.value) return
        if (remote.sequence.mode.equals("advanced", ignoreCase = true)) {
            // Legacy Android mirror only hydrates simple drafts; do not overwrite
            // an Advanced Host plan or synthesize a Simple snapshot revision.
            return
        }
        if (remote.sequence.rows.isNotEmpty() || remote.sequence.title != null) {
            runtime.setMode(SequenceEditorMode.Simple)
            runtime.updateDraft(remoteSimpleSequenceDraft(remote))
            syncedSnapshotRevision = revision
        }
    }
    override val state: StateFlow<SequenceRunState> = transport.state
        .map { remoteSequenceRunState(it) }
        .stateIn(scope, SharingStarted.Eagerly, remoteSequenceRunState(transport.state.value))

    override val plannedFrames: StateFlow<Int?> = transport.state
        .map { it.sequence.plannedFrames }
        .stateIn(scope, SharingStarted.Eagerly, transport.state.value.sequence.plannedFrames)

    override val requiresSkip: StateFlow<Boolean> = transport.state
        .map { it.sequence.requiresSkip }
        .stateIn(scope, SharingStarted.Eagerly, transport.state.value.sequence.requiresSkip)

    override val templateCatalog: StateFlow<SequenceTemplateCatalog> = transport.state
        .map {
            SequenceTemplateCatalog(
                templates = it.sequence.templates,
                setTemplates = it.sequence.setTemplates,
                savedTargets = it.sequence.savedTargets
            )
        }
        .stateIn(
            scope,
            SharingStarted.Eagerly,
            SequenceTemplateCatalog(
                templates = transport.state.value.sequence.templates,
                setTemplates = transport.state.value.sequence.setTemplates,
                savedTargets = transport.state.value.sequence.savedTargets
            )
        )

    override fun start(
        draft: SimpleSequenceDraft,
        mode: SequenceEditorMode,
        documentJson: String?,
        confirmRestart: Boolean
    ) {
        scope.launch {
            try {
                val author = transport.state.value
                if (author.sequence.centerPolicy == null) return@launch
                val aware = SequenceCenterPolicy.CAPABILITY in author.capabilities
                var revision = syncedSnapshotRevision
                if (mode == SequenceEditorMode.Advanced && documentJson != null) {
                    val applied = transport.executeJsonAndWait(
                        RemoteCommand.SetSequenceDocument(documentJson, expectedRevision = revision, centerPolicyReviewed = aware)
                    )
                    revision = applied.optJSONObject("result")?.optInt("revision")?.takeIf { it > 0 } ?: revision
                    syncedSnapshotRevision = revision
                } else {
                    val applied = transport.executeJsonAndWait(
                        remoteSequenceConfigureCommand(draft, expectedRevision = revision)
                    )
                    revision = applied.optJSONObject("result")?.optInt("revision")?.takeIf { it > 0 } ?: revision
                    syncedSnapshotRevision = revision
                }
                val live = transport.state.value
                if (live.hostAddress != author.hostAddress || live.controlEpoch != author.controlEpoch ||
                    live.isController != author.isController || live.phase != author.phase
                ) return@launch
                transport.executeJsonAndWait(RemoteCommand.StartSequence(
                    confirmRestart, expectedRevision = revision, centerPolicyReviewed = aware
                ))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                // executeJsonAndWait already publishes command feedback on failure.
            }
        }
    }

    override fun pause() {
        transport.submit(RemoteCommand.PauseSequence)
    }

    override fun resume() {
        transport.submit(RemoteCommand.ResumeSequence)
    }

    override fun stop() {
        transport.submit(RemoteCommand.StopSequence)
    }

    override fun skip() {
        transport.submit(RemoteCommand.SkipSequence)
    }

    override fun skipToEnd() {
        transport.submit(RemoteCommand.SkipSequenceToEnd)
    }

    override fun saveTemplate(kind: SequenceTemplateKind, name: String, json: String) {
        scope.launch {
            try {
                val response = transport.executeJsonAndWait(
                    RemoteCommand.SaveSequenceTemplate(
                        kind = kind.wireName,
                        name = name,
                        json = json,
                        expectedRevision = currentExpectedRevision()
                    )
                )
                updateRevisionFromResponse(response)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                // executeJsonAndWait already publishes command feedback on failure.
            }
        }
    }

    override fun loadTemplate(
        kind: SequenceTemplateKind,
        name: String,
        onLoaded: (Result<String>) -> Unit
    ) {
        scope.launch {
            val result = runCatching {
                val response = transport.executeJsonAndWait(
                    RemoteCommand.LoadSequenceTemplate(kind.wireName, name)
                )
                val json = response.optJSONObject("result")?.optString("json").orEmpty()
                check(json.isNotBlank()) { "Host returned no sequence template content" }
                json
            }
            onLoaded(result)
        }
    }

    override fun importSequence(
        name: String,
        json: String,
        onImported: (Result<String>) -> Unit
    ) {
        scope.launch {
            val result = runCatching {
                val response = transport.executeJsonAndWait(
                    RemoteCommand.SaveSequenceTemplate(
                        kind = SequenceTemplateKind.SEQUENCE.wireName,
                        name = name,
                        json = json,
                        expectedRevision = currentExpectedRevision(),
                        apply = true,
                        centerPolicyReviewed = SequenceCenterPolicy.CAPABILITY in transport.state.value.capabilities
                    )
                )
                updateRevisionFromResponse(response)
                response.optJSONObject("result")?.optString("name")?.takeIf(String::isNotBlank) ?: name
            }
            onImported(result)
        }
    }

    override fun deleteTemplate(
        kind: SequenceTemplateKind,
        name: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        scope.launch {
            val result = runCatching {
                val response = transport.executeJsonAndWait(
                    RemoteCommand.DeleteSequenceTemplate(
                        kind = kind.wireName,
                        name = name,
                        expectedRevision = currentExpectedRevision()
                    )
                )
                updateRevisionFromResponse(response)
                Unit
            }
            onResult(result)
        }
    }

    override fun renameTemplate(
        kind: SequenceTemplateKind,
        name: String,
        newName: String,
        onResult: (Result<String>) -> Unit
    ) {
        scope.launch {
            val result = runCatching {
                val response = transport.executeJsonAndWait(
                    RemoteCommand.RenameSequenceTemplate(
                        kind = kind.wireName,
                        name = name,
                        newName = newName,
                        expectedRevision = currentExpectedRevision()
                    )
                )
                updateRevisionFromResponse(response)
                response.optJSONObject("result")?.optString("name")?.takeIf(String::isNotBlank) ?: newName
            }
            onResult(result)
        }
    }
}

/** Upload the complete native simple-sequence draft so Host execution matches the Client editor. */
internal fun remoteSequenceConfigureCommand(
    draft: SimpleSequenceDraft,
    expectedRevision: Int? = null
): RemoteCommand.ConfigureSequence {
    val rows = draft.rows.map {
        RemoteSequenceRowSpec(
            exposureSeconds = it.exposureSeconds,
            gain = it.gain,
            count = it.count,
            filterName = it.filterName,
            offset = it.offset,
            binX = it.binX,
            binY = it.binY,
            imageType = it.imageType,
            enabled = it.enabled
        )
    }.ifEmpty {
        // Keep the existing blank-editor default. A deliberate centre-only
        // sequence must round-trip without an extra exposure row.
        if (draft.centerBefore) emptyList() else listOf(RemoteSequenceRowSpec(30.0, -1, 1))
    }
    val first = rows.firstOrNull()
    return RemoteCommand.ConfigureSequence(
        title = draft.title.ifBlank { "Target" },
        raHours = draft.raHours,
        decDegrees = draft.decDegrees,
        exposureSeconds = first?.exposureSeconds ?: 0.0,
        gain = first?.gain ?: -1,
        count = first?.count ?: 0,
        rows = rows,
        positionAngleDeg = draft.positionAngleDeg,
        coolToC = draft.coolToC,
        slewBefore = draft.slewBefore,
        centerBefore = draft.centerBefore,
        centerPolicy = draft.centerPolicy,
        guideBefore = draft.guideBefore,
        autofocusBefore = draft.autofocusBefore,
        rotateBefore = draft.rotateBefore,
        ditherEvery = draft.ditherEvery,
        ditherPixels = draft.ditherPixels,
        altitudeEndDeg = draft.altitudeEndDeg,
        endStopGuide = draft.endStopGuide,
        endWarm = draft.endWarm,
        endStopTracking = draft.endStopTracking,
        endGoHome = draft.endGoHome,
        endCloseCover = draft.endCloseCover,
        respectSiteHorizon = draft.respectSiteHorizon,
        targets = draft.targets.map { target ->
            RemoteSequenceTargetSpec(
                name = target.name,
                raHours = target.raHours,
                decDegrees = target.decDegrees,
                positionAngleDeg = target.positionAngleDeg,
                enabled = target.enabled,
                panelNumber = target.panelNumber,
                panelRow = target.panelRow,
                panelColumn = target.panelColumn,
                mosaicRows = target.mosaicRows,
                mosaicColumns = target.mosaicColumns,
                overlapPercent = target.overlapPercent,
                mosaicPlanName = target.mosaicPlanName,
                mosaicTraversal = target.mosaicTraversal,
                mosaicStartCorner = target.mosaicStartCorner,
                mosaicCenterRaHours = target.mosaicCenterRaHours,
                mosaicCenterDecDeg = target.mosaicCenterDecDeg,
                rows = target.rows.map { row ->
                    RemoteSequenceRowSpec(
                        exposureSeconds = row.exposureSeconds,
                        gain = row.gain,
                        count = row.count,
                        filterName = row.filterName,
                        offset = row.offset,
                        binX = row.binX,
                        binY = row.binY,
                        imageType = row.imageType,
                        enabled = row.enabled
                    )
                },
                loopExposures = target.loopExposures,
                loopCount = target.loopCount
            )
        },
        fullDraft = true,
        expectedRevision = expectedRevision
    )
}
