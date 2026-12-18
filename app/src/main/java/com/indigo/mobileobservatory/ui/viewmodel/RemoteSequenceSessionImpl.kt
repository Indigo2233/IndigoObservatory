package com.indigo.mobileobservatory.ui.viewmodel

import com.indigo.mobileobservatory.remote.RemoteClientController
import com.indigo.mobileobservatory.remote.RemoteCommand
import com.indigo.mobileobservatory.remote.RemoteSequenceRowSpec
import com.indigo.mobileobservatory.remote.RemoteSequenceTargetSpec
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequenceRemoteSession
import com.indigo.mobileobservatory.sequence.SequenceRunState
import com.indigo.mobileobservatory.sequence.SequenceTemplateCatalog
import com.indigo.mobileobservatory.sequence.SequenceTemplateKind
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Adapts the native sequence editor to the Host-owned sequence. The Client
 * draft stays editable; Start uploads the draft (simple rows or an advanced
 * NINA document) and asks the Host to start its own native sequence engine.
 */
internal class RemoteSequenceSessionImpl(
    private val client: RemoteClientController,
    private val scope: CoroutineScope
) : SequenceRemoteSession {
    override val state: StateFlow<SequenceRunState> = client.state
        .map { remoteSequenceRunState(it) }
        .stateIn(scope, SharingStarted.Eagerly, remoteSequenceRunState(client.state.value))

    override val plannedFrames: StateFlow<Int?> = client.state
        .map { it.sequence.plannedFrames }
        .stateIn(scope, SharingStarted.Eagerly, client.state.value.sequence.plannedFrames)

    override val requiresSkip: StateFlow<Boolean> = client.state
        .map { it.sequence.requiresSkip }
        .stateIn(scope, SharingStarted.Eagerly, client.state.value.sequence.requiresSkip)

    override val templateCatalog: StateFlow<SequenceTemplateCatalog> = client.state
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
                templates = client.state.value.sequence.templates,
                setTemplates = client.state.value.sequence.setTemplates,
                savedTargets = client.state.value.sequence.savedTargets
            )
        )

    override fun start(
        draft: SimpleSequenceDraft,
        mode: SequenceEditorMode,
        documentJson: String?,
        confirmRestart: Boolean
    ) {
        if (mode == SequenceEditorMode.Advanced && documentJson != null) {
            client.submit(RemoteCommand.SetSequenceDocument(documentJson)) { result ->
                if (result.isSuccess) {
                    client.submit(RemoteCommand.StartSequence(confirmRestart))
                }
            }
            return
        }
        val command = remoteSequenceConfigureCommand(draft)
        client.submit(command) { result ->
            if (result.isSuccess) {
                client.submit(RemoteCommand.StartSequence(confirmRestart))
            }
        }
    }

    override fun pause() {
        client.submit(RemoteCommand.PauseSequence)
    }

    override fun resume() {
        client.submit(RemoteCommand.ResumeSequence)
    }

    override fun stop() {
        client.submit(RemoteCommand.StopSequence)
    }

    override fun skip() {
        client.submit(RemoteCommand.SkipSequence)
    }

    override fun skipToEnd() {
        client.submit(RemoteCommand.SkipSequenceToEnd)
    }

    override fun saveTemplate(kind: SequenceTemplateKind, name: String, json: String) {
        client.submit(RemoteCommand.SaveSequenceTemplate(kind.wireName, name, json))
    }

    override fun loadTemplate(
        kind: SequenceTemplateKind,
        name: String,
        onLoaded: (Result<String>) -> Unit
    ) {
        scope.launch {
            val result = runCatching {
                val response = client.executeJsonAndWait(
                    RemoteCommand.LoadSequenceTemplate(kind.wireName, name)
                )
                val json = response.optJSONObject("result")?.optString("json").orEmpty()
                check(json.isNotBlank()) { "Host returned no sequence template content" }
                json
            }
            onLoaded(result)
        }
    }
}

/** Upload the complete native simple-sequence draft so Host execution matches the Client editor. */
internal fun remoteSequenceConfigureCommand(draft: SimpleSequenceDraft): RemoteCommand.ConfigureSequence {
    val first = draft.rows.firstOrNull()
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
        listOf(
            RemoteSequenceRowSpec(
                exposureSeconds = first?.exposureSeconds ?: 30.0,
                gain = first?.gain ?: -1,
                count = first?.count ?: 1,
                filterName = first?.filterName,
                offset = first?.offset ?: -1,
                binX = first?.binX ?: 1,
                binY = first?.binY ?: 1,
                imageType = first?.imageType ?: "LIGHT",
                enabled = true
            )
        )
    }
    return RemoteCommand.ConfigureSequence(
        title = draft.title.ifBlank { "Target" },
        raHours = draft.raHours,
        decDegrees = draft.decDegrees,
        exposureSeconds = rows.first().exposureSeconds,
        gain = rows.first().gain,
        count = rows.first().count,
        rows = rows,
        positionAngleDeg = draft.positionAngleDeg,
        coolToC = draft.coolToC,
        slewBefore = draft.slewBefore,
        centerBefore = draft.centerBefore,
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
                mosaicCenterDecDeg = target.mosaicCenterDecDeg
            )
        },
        fullDraft = true
    )
}
