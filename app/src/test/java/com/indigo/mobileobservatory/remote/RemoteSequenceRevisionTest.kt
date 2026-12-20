package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.sequence.NinaNode
import com.indigo.mobileobservatory.sequence.NinaValue
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequenceHardware
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.SessionFrame
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.VirtualSequenceHardware
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteSequenceRevisionTest {
    @get:Rule val temporary = TemporaryFolder()
    private val draft = SimpleSequenceDraft("M42", 5.59, -5.4, listOf(SimpleExposureRow(null, 30.0, 12, 3, 20)))

    @Test fun pollsShareRevisionAndEveryActualEditInvalidatesConfirmation() {
        val versions = RemoteSequenceRevision()
        val simple = versions.current(draft, SequenceEditorMode.Simple, 0, null)
        assertSame(simple, versions.current(draft.copy(), SequenceEditorMode.Simple, 0, null))
        val edited = versions.current(draft.copy(title = "M31"), SequenceEditorMode.Simple, 0, null)
        assertNotEquals(simple.revision, edited.revision)
        val restored = versions.current(draft, SequenceEditorMode.Simple, 0, null)
        assertNotEquals(simple.revision, restored.revision)
        val advanced = NinaNode("SequenceRootContainer", "1")
        advanced.fields["Name"] = NinaValue.Text("Tonight")
        advanced.fields["Items"] = NinaValue.Collection("Items", "3", listOf(NinaValue.Obj(NinaNode("TakeExposure", "2"))))
        val plan = versions.current(draft, SequenceEditorMode.Advanced, 1, advanced)
        assertEquals("Tonight", plan.title)
        assertNotEquals(restored.revision, plan.revision)
        assertTrue(plan.zh.isNotEmpty() && plan.en.isNotEmpty())
        assertNotEquals(plan.revision, versions.current(draft, SequenceEditorMode.Advanced, 2, advanced).revision)
        assertFalse(versions.current(draft, SequenceEditorMode.Advanced, 3, null).complete)
    }

    @Test fun onlyActiveControllerGetsTreeAndExecutionDetails() {
        val raw = """{"sequence":{"phase":"running","treeEditor":true,"revision":6,"runNodeId":"private-id",
            "nodeStatus":{"private-id":"RUNNING"},"overviewEn":"private title","setTemplates":["private set"]}}"""
        for (role in RemoteSessionRole.entries) {
            val request = RemoteRequestContext("tab", role, RemoteClientKind.WEB, RemoteControlState())
            val public = JSONObject(projectRemoteStatus(raw, request, activeController = false)).getJSONObject("sequence")
            assertEquals("running", public.getString("phase"))
            listOf("revision", "treeEditor", "runNodeId", "nodeStatus", "overviewEn", "setTemplates").forEach {
                assertFalse(public.has(it))
            }
        }
        val request = RemoteRequestContext("tab", RemoteSessionRole.CONTROL, RemoteClientKind.WEB,
            RemoteControlState(held = true, isController = true))
        val active = JSONObject(projectRemoteStatus(raw, request, activeController = true)).getJSONObject("sequence")
        assertEquals("RUNNING", active.getJSONObject("nodeStatus").getString("private-id"))
    }

    @Test fun reviewedCommandsKeepTheirRevisionAndLegacyTemplateReadsNeverApply() {
        val commands = listOf(
            RemoteCommand.StartSequence(expectedRevision = 8),
            RemoteCommand.ReadSequencePointing,
            RemoteCommand.ReadSequenceAltitude(5.59, -5.4),
            RemoteCommand.ReadSequenceDocument(8),
            RemoteCommand.SetSequenceMode("advanced", 8),
            RemoteCommand.SetSequenceDocument("{}", 8),
            RemoteCommand.SaveSequenceTemplate("set", "Luminance", "{}", 8),
            RemoteCommand.LoadSequenceTemplate("sequence", "M42", applyRevision = 8),
            RemoteCommand.LoadSequenceTemplate("sequence", "M42"),
            RemoteCommand.ConfigureSequence("M42", 5.59, -5.4, 30.0, 12, 20, expectedRevision = 8)
        )
        commands.forEach { command ->
            assertEquals(command, RemoteCommandCodec.parse(RemoteCommandCodec.encode(command).toString()))
        }
        listOf(
            """{"type":"sequence.start","expectedRevision":0}""",
            """{"type":"sequence.document.get"}""",
            """{"type":"sequence.mode.set","mode":"invalid","expectedRevision":1}""",
            """{"type":"sequence.document.set","json":"{}","expectedRevision":-1}"""
        ).forEach { json -> assertTrue(runCatching { RemoteCommandCodec.parse(json) }.isFailure) }
    }

    @Test fun sequenceMutationAndStartRejectMissingRevisionAndUnsafeStates() {
        val review = RemoteSequenceRevision.Plan(revision = 5, title = "M42", zh = "曝光", en = "Expose", complete = true)
        val incomplete = review.copy(complete = false)
        val configure = RemoteCommand.ConfigureSequence("M42", 5.59, -5.4, 30.0, 12, 20)
        val configureRev = configure.copy(expectedRevision = 5)
        val start = RemoteCommand.StartSequence()
        val startRev = RemoteCommand.StartSequence(expectedRevision = 5)

        fun expectFailure(expectedMessage: String, block: () -> Unit) {
            val error = runCatching(block).exceptionOrNull()
            assertNotNull("Expected failure: $expectedMessage", error)
            assertEquals(expectedMessage, error?.message)
        }

        // Omitting expectedRevision cannot bypass review, revision, or runtime gates.
        listOf(
            start,
            RemoteCommand.StartSequence(confirmRestart = true),
            configure,
            RemoteCommand.SetSequenceDocument("{}"),
            RemoteCommand.SaveSequenceTemplate("set", "Lum", "{}")
        ).forEach { cmd ->
            expectFailure("sequence_revision_required") {
                validateRemoteSequenceCommand(cmd, review, SequenceEditorMode.Simple, false, false, false, false)
            }
        }

        // Stale revision, running/locked, and interrupted states are rejected unconditionally.
        expectFailure("sequence_changed") {
            validateRemoteSequenceCommand(RemoteCommand.StartSequence(expectedRevision = 4), review, SequenceEditorMode.Simple, false, false, false, false)
        }
        expectFailure("sequence is running or locked") {
            validateRemoteSequenceCommand(startRev, review, SequenceEditorMode.Simple, true, false, false, false)
        }
        expectFailure("sequence is running or locked") {
            validateRemoteSequenceCommand(RemoteCommand.SaveSequenceTemplate("set", "Lum", "{}", 5), review, SequenceEditorMode.Simple, false, true, false, false)
        }
        expectFailure("sequence_interrupted") {
            validateRemoteSequenceCommand(RemoteCommand.StartSequence(confirmRestart = true, expectedRevision = 5), review, SequenceEditorMode.Simple, false, false, true, false)
        }
        expectFailure("sequence_interrupted") {
            validateRemoteSequenceCommand(configureRev, review, SequenceEditorMode.Simple, false, false, true, false)
        }

        // ConfigureSequence cannot silently overwrite an Advanced plan.
        expectFailure("not a simple sequence") {
            validateRemoteSequenceCommand(configureRev, review, SequenceEditorMode.Advanced, false, false, false, false)
        }

        // StartSequence enforces plan completeness and autofocus exclusion.
        expectFailure("sequence_review_required") {
            validateRemoteSequenceCommand(startRev, incomplete, SequenceEditorMode.Advanced, false, false, false, false)
        }
        expectFailure("autofocus_busy") {
            validateRemoteSequenceCommand(startRev, review, SequenceEditorMode.Simple, false, false, false, true)
        }

        // Read-only template reads remain allowed even when running/locked/interrupted; apply still checks guards.
        validateRemoteSequenceCommand(
            RemoteCommand.LoadSequenceTemplate("sequence", "M42"),
            review, SequenceEditorMode.Advanced, true, true, true, true
        )
        expectFailure("sequence_changed") {
            validateRemoteSequenceCommand(
                RemoteCommand.LoadSequenceTemplate("sequence", "M42", applyRevision = 4),
                review, SequenceEditorMode.Advanced, false, false, false, false
            )
        }

        // Valid reviewed commands pass.
        validateRemoteSequenceCommand(configureRev, review, SequenceEditorMode.Simple, false, false, false, false)
        validateRemoteSequenceCommand(startRev, review, SequenceEditorMode.Simple, false, false, false, false)
        validateRemoteSequenceCommand(RemoteCommand.SetSequenceMode("simple", 5), review, SequenceEditorMode.Advanced, false, false, false, false)
        validateRemoteSequenceCommand(RemoteCommand.SetSequenceDocument("{}", 5), review, SequenceEditorMode.Advanced, false, false, false, false)
        validateRemoteSequenceCommand(RemoteCommand.SaveSequenceTemplate("set", "Lum", "{}", 5), review, SequenceEditorMode.Advanced, false, false, false, false)
        validateRemoteSequenceCommand(RemoteCommand.LoadSequenceTemplate("sequence", "M42", applyRevision = 5), review, SequenceEditorMode.Advanced, false, false, false, false)
    }

    @Test fun coldStartRecoverableInterruptedSessionBlocksConfigureAndStart() = runBlocking {
        val virtual = VirtualSequenceHardware()
        val issuedSecond = CompletableDeferred<Unit>()
        var exposures = 0
        val hardware = object : SequenceHardware by virtual {
            override suspend fun takeExposure(
                seconds: Double, gain: Int, offset: Int, destDir: File, binning: Int, imageType: String
            ): SessionFrame {
                if (++exposures == 2) {
                    issuedSecond.complete(Unit)
                    awaitCancellation()
                }
                return virtual.takeExposure(seconds, gain, offset, destDir, binning, imageType)
            }
        }
        val templates = temporary.newFolder("templates-cold")
        val sessions = temporary.newFolder("sessions-cold")
        val parent = SupervisorJob()
        val initial = SequenceRuntime(templates, sessions, CoroutineScope(coroutineContext + parent), hardware, virtual)
        initial.updateDraft(
            SimpleSequenceDraft(
                "M42",
                5.5,
                -5.0,
                listOf(SimpleExposureRow("R", 0.2, 100, 11, 3, 2, 2))
            )
        )
        try {
            initial.start()
            withTimeout(8_000) { issuedSecond.await() }
        } finally {
            parent.cancelAndJoin()
        }

        // Cold-start runtime has not opened the sequence editor yet and reports Idle in memory.
        val coldStart = SequenceRuntime(templates, sessions, this, virtual, virtual)
        assertEquals(SequencePhase.Idle, coldStart.state.value.phase)
        val revisions = RemoteSequenceRevision()
        val initialRevision = revisions.current(coldStart).revision

        val configureErr = runCatching {
            validateRemoteSequenceRuntimeCommand(
                command = RemoteCommand.ConfigureSequence("M31", 0.71, 41.27, 60.0, 100, 5, expectedRevision = initialRevision),
                runtime = coldStart,
                revisions = revisions,
                autofocusBusy = false
            )
        }.exceptionOrNull()
        assertEquals("sequence_interrupted", configureErr?.message)
        assertEquals(SequencePhase.Interrupted, coldStart.state.value.phase)

        val recoveredRevision = revisions.current(coldStart).revision
        val startErr = runCatching {
            validateRemoteSequenceRuntimeCommand(
                command = RemoteCommand.StartSequence(confirmRestart = true, expectedRevision = recoveredRevision),
                runtime = coldStart,
                revisions = revisions,
                autofocusBusy = false
            )
        }.exceptionOrNull()
        assertEquals("sequence_interrupted", startErr?.message)

        assertTrue(coldStart.prepareRemainingDraft())
        assertEquals(SequencePhase.Idle, coldStart.state.value.phase)
        val clearedRevision = revisions.current(coldStart).revision
        validateRemoteSequenceRuntimeCommand(
            command = RemoteCommand.ConfigureSequence("M31", 0.71, 41.27, 60.0, 100, 5, expectedRevision = clearedRevision),
            runtime = coldStart,
            revisions = revisions,
            autofocusBusy = false
        )
    }

    @Test fun coldStartCorruptInterruptedManifestFailsClosed() = runBlocking {
        val templates = temporary.newFolder("templates-corrupt")
        val sessions = temporary.newFolder("sessions-corrupt")
        val brokenDir = File(sessions, "broken-1700000000000-1").apply { mkdirs() }
        File(brokenDir, "session.json").writeText("""{"phase":"Running","sequence":"corrupt"}""")

        val coldStart = SequenceRuntime(templates, sessions, this, VirtualSequenceHardware())
        val revisions = RemoteSequenceRevision()
        val initialRevision = revisions.current(coldStart).revision
        val error = runCatching {
            validateRemoteSequenceRuntimeCommand(
                command = RemoteCommand.StartSequence(expectedRevision = initialRevision),
                runtime = coldStart,
                revisions = revisions,
                autofocusBusy = false
            )
        }.exceptionOrNull()
        assertEquals("sequence_interrupted", error?.message)
    }
}
