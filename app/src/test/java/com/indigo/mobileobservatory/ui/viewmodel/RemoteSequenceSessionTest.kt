package com.indigo.mobileobservatory.ui.viewmodel

import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteCommand
import com.indigo.mobileobservatory.remote.RemoteCommandCodec
import com.indigo.mobileobservatory.remote.RemoteSequenceRevision
import com.indigo.mobileobservatory.remote.RemoteSequenceTelemetry
import com.indigo.mobileobservatory.remote.validateRemoteSequenceCommand
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.SimpleSequenceTarget
import com.indigo.mobileobservatory.sequence.VirtualSequenceHardware
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteSequenceSessionTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun configureCommandCarriesFullSimpleDraftAndRoundTripsWireFormat() {
        val draft = SimpleSequenceDraft(
            title = "Mosaic run",
            raHours = 5.588,
            decDegrees = -5.391,
            rows = listOf(
                SimpleExposureRow(
                    filterName = "Ha",
                    exposureSeconds = 120.0,
                    gain = 200,
                    offset = 25,
                    count = 4,
                    binX = 2,
                    binY = 3,
                    enabled = false,
                    imageType = "FLAT"
                )
            ),
            positionAngleDeg = 15.5,
            coolToC = -10.0,
            slewBefore = true,
            centerBefore = true,
            guideBefore = true,
            autofocusBefore = true,
            rotateBefore = true,
            ditherEvery = 2,
            ditherPixels = 4.5,
            altitudeEndDeg = 25.0,
            endStopGuide = true,
            endWarm = true,
            endStopTracking = true,
            endGoHome = true,
            endCloseCover = true,
            targets = listOf(
                SimpleSequenceTarget(
                    name = "M42",
                    raHours = 5.588,
                    decDegrees = -5.391,
                    positionAngleDeg = 20.0,
                    enabled = false,
                    panelNumber = 1,
                    panelRow = 2,
                    panelColumn = 3,
                    mosaicRows = 2,
                    mosaicColumns = 3,
                    overlapPercent = 20,
                    mosaicPlanName = "Orion",
                    mosaicTraversal = "ROW_MAJOR",
                    mosaicStartCorner = "TOP_LEFT",
                    mosaicCenterRaHours = 5.6,
                    mosaicCenterDecDeg = -5.4
                )
            )
        )

        val command = remoteSequenceConfigureCommand(draft)

        assertTrue(command.fullDraft)
        assertEquals("Mosaic run", command.title)
        assertEquals(draft.raHours, command.raHours, 0.0)
        assertEquals(draft.decDegrees, command.decDegrees, 0.0)
        assertEquals(120.0, command.exposureSeconds, 0.0)
        assertEquals(200, command.gain)
        assertEquals(4, command.count)
        assertEquals(15.5, command.positionAngleDeg, 0.0)
        assertEquals(-10.0, command.coolToC ?: 0.0, 0.0)
        assertTrue(command.slewBefore && command.centerBefore && command.guideBefore &&
            command.autofocusBefore && command.rotateBefore)
        assertEquals(2, command.ditherEvery)
        assertEquals(4.5, command.ditherPixels, 0.0)
        assertEquals(25.0, command.altitudeEndDeg ?: 0.0, 0.0)
        assertTrue(command.endStopGuide && command.endWarm && command.endStopTracking &&
            command.endGoHome && command.endCloseCover)
        val row = command.rows.single()
        assertEquals("Ha", row.filterName)
        assertEquals(25, row.offset)
        assertEquals(2, row.binX)
        assertEquals(3, row.binY)
        assertEquals("FLAT", row.imageType)
        assertFalse(row.enabled)
        val target = command.targets.single()
        assertEquals("M42", target.name)
        assertEquals(20.0, target.positionAngleDeg, 0.0)
        assertFalse(target.enabled)
        assertEquals(1, target.panelNumber)
        assertEquals(2, target.panelRow)
        assertEquals(3, target.panelColumn)
        assertEquals(2, target.mosaicRows)
        assertEquals(3, target.mosaicColumns)
        assertEquals(20, target.overlapPercent)
        assertEquals("Orion", target.mosaicPlanName)
        assertEquals("ROW_MAJOR", target.mosaicTraversal)
        assertEquals("TOP_LEFT", target.mosaicStartCorner)
        assertEquals(5.6, target.mosaicCenterRaHours ?: 0.0, 0.0)
        assertEquals(-5.4, target.mosaicCenterDecDeg ?: 0.0, 0.0)

        val wire = RemoteCommandCodec.encode(command)
        val decoded = RemoteCommandCodec.parse(wire.toString())
        assertEquals(command, decoded)
    }

    @Test
    fun emptyDraftRowsStillProduceAValidDefaultRow() {
        val draft = SimpleSequenceDraft(
            title = "",
            raHours = 0.0,
            decDegrees = 0.0,
            rows = emptyList()
        )

        val command = remoteSequenceConfigureCommand(draft)

        assertEquals("Target", command.title)
        assertEquals(30.0, command.exposureSeconds, 0.0)
        assertEquals(-1, command.gain)
        assertEquals(1, command.count)
        assertEquals(1, command.rows.size)
        assertEquals(-1, command.rows.single().offset)
        assertEquals("LIGHT", command.rows.single().imageType)
        assertTrue(command.fullDraft)
    }

    @Test
    fun staleAndroidDraftUsesSyncedSnapshotRevisionAndNeverAutoSwitchesAdvancedHost() = runBlocking {
        val initialHost = RemoteClientState(
            phase = RemoteClientPhase.CONNECTED,
            sequence = RemoteSequenceTelemetry(
                phase = "idle",
                mode = "simple",
                revision = 1,
                title = "Sequence A",
                exposureSeconds = 30.0,
                gain = 100,
                count = 5
            )
        )
        val stateFlow = MutableStateFlow(initialHost)
        val sent = mutableListOf<RemoteCommand>()
        val attempted = CompletableDeferred<Unit>()
        val transport = object : RemoteSequenceTransport {
            override val state: StateFlow<RemoteClientState> = stateFlow
            override suspend fun executeJsonAndWait(command: RemoteCommand): JSONObject {
                sent += command
                val hostMode = if (stateFlow.value.sequence.mode == "advanced") {
                    SequenceEditorMode.Advanced
                } else {
                    SequenceEditorMode.Simple
                }
                val hostReview = RemoteSequenceRevision.Plan(
                    revision = checkNotNull(stateFlow.value.sequence.revision),
                    title = stateFlow.value.sequence.title.orEmpty(),
                    complete = true
                )
                return try {
                    validateRemoteSequenceCommand(
                        command = command,
                        review = hostReview,
                        mode = hostMode,
                        running = false,
                        locked = false,
                        interrupted = false,
                        autofocusBusy = false
                    )
                    JSONObject().put("ok", true).put("result", JSONObject().put("revision", hostReview.revision + 1))
                } finally {
                    attempted.complete(Unit)
                }
            }
            override fun submit(command: RemoteCommand) {
                sent += command
            }
        }
        val sessionScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val runtime = SequenceRuntime(
                temporary.newFolder("templates-stale"),
                temporary.newFolder("sessions-stale"),
                sessionScope,
                VirtualSequenceHardware()
            )
            val session = RemoteSequenceSessionImpl(transport, sessionScope)
            runtime.attachRemote(session)
            session.syncSnapshotIfNeeded(runtime, stateFlow.value)
            assertEquals("Sequence A", runtime.draft.value.title)
            assertEquals(1, session.snapshotRevision())

            // Host edits locally to Advanced Sequence B (revision 2) and client polls it.
            stateFlow.value = initialHost.copy(
                sequence = initialHost.sequence.copy(
                    mode = "advanced",
                    revision = 2,
                    title = "Sequence B"
                )
            )
            session.syncSnapshotIfNeeded(runtime, stateFlow.value)
            assertEquals("Sequence A", runtime.draft.value.title)
            assertEquals(1, session.snapshotRevision())

            // Client presses Start while still holding stale draft A.
            runtime.start()
            withTimeout(3_000) { attempted.await() }
            assertEquals(1, sent.size)
            val configure = sent.single() as RemoteCommand.ConfigureSequence
            assertEquals("Sequence A", configure.title)
            assertEquals(1, configure.expectedRevision)
            assertTrue(sent.none { it is RemoteCommand.SetSequenceMode })
            assertTrue(sent.none { it is RemoteCommand.StartSequence })
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun matchedSnapshotRevisionChainsReturnedRevisionIntoStartSequence() = runBlocking {
        val initialHost = RemoteClientState(
            phase = RemoteClientPhase.CONNECTED,
            sequence = RemoteSequenceTelemetry(
                phase = "idle",
                mode = "simple",
                revision = 3,
                title = "M42",
                exposureSeconds = 60.0,
                gain = 100,
                count = 4
            )
        )
        val stateFlow = MutableStateFlow(initialHost)
        val sent = mutableListOf<RemoteCommand>()
        val started = CompletableDeferred<Unit>()
        var hostRevision = 3
        val transport = object : RemoteSequenceTransport {
            override val state: StateFlow<RemoteClientState> = stateFlow
            override suspend fun executeJsonAndWait(command: RemoteCommand): JSONObject {
                sent += command
                validateRemoteSequenceCommand(
                    command = command,
                    review = RemoteSequenceRevision.Plan(hostRevision, "M42", complete = true),
                    mode = SequenceEditorMode.Simple,
                    running = false,
                    locked = false,
                    interrupted = false,
                    autofocusBusy = false
                )
                if (command is RemoteCommand.ConfigureSequence) {
                    hostRevision++
                    return JSONObject().put("ok", true).put("result", JSONObject().put("revision", hostRevision))
                }
                if (command is RemoteCommand.StartSequence) {
                    started.complete(Unit)
                }
                return JSONObject().put("ok", true)
            }
            override fun submit(command: RemoteCommand) {
                sent += command
            }
        }
        val sessionScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val runtime = SequenceRuntime(
                temporary.newFolder("templates-match"),
                temporary.newFolder("sessions-match"),
                sessionScope,
                VirtualSequenceHardware()
            )
            val session = RemoteSequenceSessionImpl(transport, sessionScope)
            runtime.attachRemote(session)
            session.syncSnapshotIfNeeded(runtime, stateFlow.value)
            runtime.updateDraft(runtime.draft.value.copy(title = "M42 edited"))
            runtime.start()
            withTimeout(3_000) { started.await() }

            assertEquals(2, sent.size)
            val configure = sent[0] as RemoteCommand.ConfigureSequence
            val start = sent[1] as RemoteCommand.StartSequence
            assertEquals("M42 edited", configure.title)
            assertEquals(3, configure.expectedRevision)
            assertEquals(4, start.expectedRevision)
            assertEquals(4, session.snapshotRevision())
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun connectingToAdvancedHostDoesNotSynthesizeSimpleSnapshotRevision() = runBlocking {
        val advancedHost = RemoteClientState(
            phase = RemoteClientPhase.CONNECTED,
            sequence = RemoteSequenceTelemetry(
                phase = "idle",
                mode = "advanced",
                revision = 5,
                title = "Advanced Plan"
            )
        )
        val stateFlow = MutableStateFlow(advancedHost)
        val sent = mutableListOf<RemoteCommand>()
        val attempted = CompletableDeferred<Unit>()
        val transport = object : RemoteSequenceTransport {
            override val state: StateFlow<RemoteClientState> = stateFlow
            override suspend fun executeJsonAndWait(command: RemoteCommand): JSONObject {
                sent += command
                return try {
                    validateRemoteSequenceCommand(
                        command = command,
                        review = RemoteSequenceRevision.Plan(5, "Advanced Plan", complete = true),
                        mode = SequenceEditorMode.Advanced,
                        running = false,
                        locked = false,
                        interrupted = false,
                        autofocusBusy = false
                    )
                    JSONObject().put("ok", true)
                } finally {
                    attempted.complete(Unit)
                }
            }
            override fun submit(command: RemoteCommand) {
                sent += command
            }
        }
        val sessionScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val runtime = SequenceRuntime(
                temporary.newFolder("templates-adv"),
                temporary.newFolder("sessions-adv"),
                sessionScope,
                VirtualSequenceHardware()
            )
            val session = RemoteSequenceSessionImpl(transport, sessionScope)
            runtime.attachRemote(session)
            session.syncSnapshotIfNeeded(runtime, stateFlow.value)
            assertNull(session.snapshotRevision())

            runtime.start()
            withTimeout(3_000) { attempted.await() }
            val configure = sent.single() as RemoteCommand.ConfigureSequence
            assertNull(configure.expectedRevision)
            assertTrue(sent.none { it is RemoteCommand.SetSequenceMode })
            assertTrue(sent.none { it is RemoteCommand.StartSequence })
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun templateLibraryCommandsTrackHostRevisionAcrossImportRenameAndDelete() = runBlocking {
        val advancedHost = RemoteClientState(
            phase = RemoteClientPhase.CONNECTED,
            sequence = RemoteSequenceTelemetry(
                phase = "idle",
                mode = "advanced",
                revision = 5,
                title = "Advanced Plan"
            )
        )
        val stateFlow = MutableStateFlow(advancedHost)
        val sent = mutableListOf<RemoteCommand>()
        var hostRevision = 5
        val transport = object : RemoteSequenceTransport {
            override val state: StateFlow<RemoteClientState> = stateFlow
            override suspend fun executeJsonAndWait(command: RemoteCommand): JSONObject {
                sent += command
                hostRevision += 1
                return JSONObject()
                    .put("ok", true)
                    .put("result", JSONObject().put("revision", hostRevision).put("name", "Bench"))
            }
            override fun submit(command: RemoteCommand) {
                sent += command
            }
        }
        val sessionScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val session = RemoteSequenceSessionImpl(transport, sessionScope)
            assertNull(session.snapshotRevision())

            val imported = CompletableDeferred<Result<String>>()
            session.importSequence("Bench", "{}") { imported.complete(it) }
            assertTrue(withTimeout(3_000) { imported.await() }.isSuccess)
            assertEquals(6, session.snapshotRevision())
            assertEquals(5, (sent[0] as RemoteCommand.SaveSequenceTemplate).expectedRevision)

            val renamed = CompletableDeferred<Result<String>>()
            session.renameTemplate(com.indigo.mobileobservatory.sequence.SequenceTemplateKind.SEQUENCE, "Bench", "Bench2") {
                renamed.complete(it)
            }
            assertTrue(withTimeout(3_000) { renamed.await() }.isSuccess)
            assertEquals(7, session.snapshotRevision())
            assertEquals(6, (sent[1] as RemoteCommand.RenameSequenceTemplate).expectedRevision)

            val deleted = CompletableDeferred<Result<Unit>>()
            session.deleteTemplate(com.indigo.mobileobservatory.sequence.SequenceTemplateKind.SEQUENCE, "Bench2") {
                deleted.complete(it)
            }
            assertTrue(withTimeout(3_000) { deleted.await() }.isSuccess)
            assertEquals(8, session.snapshotRevision())
            assertEquals(7, (sent[2] as RemoteCommand.DeleteSequenceTemplate).expectedRevision)
        } finally {
            sessionScope.cancel()
        }
    }
}
