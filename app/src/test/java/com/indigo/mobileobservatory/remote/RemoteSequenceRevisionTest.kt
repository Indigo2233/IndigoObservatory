package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.sequence.NinaNode
import com.indigo.mobileobservatory.sequence.SequenceCenterPath
import com.indigo.mobileobservatory.sequence.SequenceCenterPolicy
import com.indigo.mobileobservatory.sequence.toNinaSequence
import com.indigo.mobileobservatory.sequence.toJson
import com.indigo.mobileobservatory.sequence.setCenterPolicy
import com.indigo.mobileobservatory.ui.viewmodel.remoteSequenceConfigureCommand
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

    @Test fun oldClientsAndHostsCannotDowngradeAnExplicitCenterRequest() {
        val policy = SequenceCenterPolicy(SequenceCenterPath.AUX_ONLY, 3, true)
        val plan = draft.copy(centerBefore = true, centerPolicy = policy, rows = emptyList())
        val versions = RemoteSequenceRevision()
        val review = versions.current(plan, SequenceEditorMode.Simple, 0, null)
        fun checkCommand(command: RemoteCommand) = validateRemoteSequenceCommand(
            command, review, SequenceEditorMode.Simple, false, false, false, false
        )
        val cmd = remoteSequenceConfigureCommand(plan, review.revision)
        assertTrue(cmd.rows.isEmpty())
        val encoded = RemoteCommandCodec.encode(cmd)
        assertEquals("sequence.configure.center", encoded.getString("type"))
        assertTrue(runCatching { RemoteCommandCodec.parse(encoded.put("type", "sequence.configure").toString()) }.isFailure)
        val missing = RemoteCommandCodec.encode(cmd).apply { remove("centerPolicy") }
        assertTrue(runCatching { RemoteCommandCodec.parse(missing.toString()) }.isFailure)
        assertEquals(cmd, RemoteCommandCodec.parse(RemoteCommandCodec.encode(cmd).toString()))
        val invalid = RemoteCommandCodec.encode(cmd).put("centerPolicy", "v1/PRIMARY/1/HANDOFF")
        assertTrue(runCatching { RemoteCommandCodec.parse(invalid.toString()) }.isFailure)
        assertTrue(runCatching { checkCommand(cmd.copy(centerPolicy = null)) }.isFailure)
        checkCommand(cmd)
        val start = RemoteCommand.StartSequence(expectedRevision = review.revision)
        assertTrue(runCatching { checkCommand(start) }.isFailure)
        val confirmed = start.copy(centerPolicyReviewed = true)
        checkCommand(RemoteCommandCodec.parse(RemoteCommandCodec.encode(confirmed).toString()))
        val root = plan.toNinaSequence()
        val advanced = versions.current(plan, SequenceEditorMode.Advanced, 0, root)
        assertTrue(advanced.requiresCenterReview)
        assertTrue(advanced.zh.contains(policy.summary(true)))
        for (command in listOf(cmd, RemoteCommand.SetSequenceDocument(root.toJson(), review.revision),
            RemoteCommand.SaveSequenceTemplate("sequence", "M42", root.toJson(), review.revision))) {
            assertTrue(runCatching { command.requireSequenceSupport(emptySet()) }.isFailure)
            command.requireSequenceSupport(setOf(SequenceCenterPolicy.CAPABILITY))
        }
    }

    @Test fun advancedEditsMustAcknowledgeExistingPolicyAndMosaicsKeepEveryStep() {
        val policy = SequenceCenterPolicy(SequenceCenterPath.AUX_ONLY, 3, true)
        val root = draft.toNinaSequence()
        root.fields["Items"] = NinaValue.Collection("", null, List(64) { index ->
            val center = NinaNode("Center", "step-$index")
            center.setCenterPolicy(policy)
            center.fields["Name"] = NinaValue.Text("panel-$index")
            NinaValue.Obj(center)
        })
        val plan = RemoteSequenceRevision().current(draft, SequenceEditorMode.Advanced, 1, root)
        assertTrue(plan.requiresCenterReview && plan.complete)
        assertTrue(plan.zh.contains("panel-63") && plan.en.contains("panel-63"))
        fun validate(command: RemoteCommand) = validateRemoteSequenceCommand(
            RemoteCommandCodec.parse(RemoteCommandCodec.encode(command).toString()),
            plan, SequenceEditorMode.Advanced, false, false, false, false
        )
        val stripped = draft.toNinaSequence().toJson()
        val set = RemoteCommand.SetSequenceDocument(stripped, plan.revision)
        val save = RemoteCommand.SaveSequenceTemplate("sequence", "M42", stripped, plan.revision, apply = true)
        for (legacy in listOf(set, save)) {
            assertEquals("sequence_review_required", runCatching { validate(legacy) }.exceptionOrNull()?.message)
        }
        validate(set.copy(centerPolicyReviewed = true))
        validate(save.copy(centerPolicyReviewed = true))
        validate(save.copy(apply = false))
        validate(RemoteCommand.StartSequence(expectedRevision = plan.revision, centerPolicyReviewed = true))
    }

    @Test fun collectionRunnerRequiresCompatibleHostAndExplicitReview() {
        val policy = SequenceCenterPolicy(SequenceCenterPath.AUX_ONLY, 3, true)
        val root = draft.toNinaSequence()
        val trigger = NinaNode("CenterAfterDriftTrigger", "drift")
        val center = NinaNode("Center", "center")
        assertTrue(center.setCenterPolicy(policy))
        trigger.fields["TriggerRunner"] = NinaValue.Collection("", null, listOf(NinaValue.Obj(center)))
        root.fields["Triggers"] = NinaValue.Collection("", null, listOf(NinaValue.Obj(trigger)))
        val versions = RemoteSequenceRevision()
        val plan = versions.current(draft, SequenceEditorMode.Advanced, 1, root)
        assertTrue(plan.complete && plan.requiresCenterReview)
        assertTrue(plan.en.contains(policy.summary(false)))
        val upload = RemoteCommand.SetSequenceDocument(root.toJson(), plan.revision)
        assertTrue(runCatching { upload.requireSequenceSupport(emptySet()) }.isFailure)
        trigger.fields[SequenceCenterPolicy.FIELD] = NinaValue.Text(policy.wire)
        assertFalse(versions.current(draft, SequenceEditorMode.Advanced, 2, root).complete)
    }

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

    @Test fun takeoverDuringSessionScanBlocksEvenCommandsWithoutRevision() = runBlocking {
        // Change ownership from the actual directory scan, without racing a timer.
        val sessions = object : File(temporary.newFolder().absolutePath) {
            var onScan: (() -> Unit)? = null
            override fun listFiles(): Array<File>? {
                val action = onScan
                onScan = null
                action?.invoke()
                return super.listFiles()
            }
        }
        val runtime = SequenceRuntime(temporary.newFolder(), sessions, this, VirtualSequenceHardware())
        val revisions = RemoteSequenceRevision()
        val revision = revisions.current(runtime).revision
        val authority = RemoteControlAuthority()
        val role = RemoteSessionRole.CONTROL
        for (command in listOf(
            RemoteCommand.ConfigureSequence("M31", 0.71, 41.27, 60.0, 100, 5, expectedRevision = revision),
            RemoteCommand.StartSequence(expectedRevision = revision),
            RemoteCommand.ResumeSequence, RemoteCommand.SkipSequence
        )) {
            val first = authority.claim("A", role, "first", takeover = true)
            sessions.onScan = { authority.claim("B", role, "next", takeover = true) }
            val error = runCatching {
                validateRemoteSequenceRuntimeCommand(command, runtime, revisions,
                    checkControl = { authority.isActive("A", first.credential) }, autofocusBusy = { false })
            }.exceptionOrNull()
            assertEquals("control authority changed", error?.message)
        }
        var busy = false
        sessions.onScan = { busy = true }
        val error = runCatching {
            validateRemoteSequenceRuntimeCommand(RemoteCommand.StartSequence(expectedRevision = revision),
                runtime, revisions, checkControl = { true }, autofocusBusy = { busy })
        }.exceptionOrNull()
        assertEquals("autofocus_busy", error?.message)
    }

    @Test fun revokedTemplateSaveCannotReplaceActiveDocumentAfterDiskWrite() = runBlocking {
        val runtime = SequenceRuntime(temporary.newFolder(), temporary.newFolder(), this, VirtualSequenceHardware())
        val saved = RemoteCommand.SaveSequenceTemplate("sequence", "M42", draft.toNinaSequence().toJson(), 1, apply = true)
        val before = runtime.generation.value
        val error = runCatching { runtime.saveRemoteTemplate(saved) { runtime.generation.value == before } }.exceptionOrNull()
        assertEquals("control authority changed", error?.message)
        assertNull(runtime.document.value)
        assertEquals(SequenceEditorMode.Simple, runtime.mode.value)
        assertEquals("M42", runtime.saveRemoteTemplate(saved) { true })
        assertNotNull(runtime.document.value)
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
                checkControl = { true },
                autofocusBusy = { false }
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
                checkControl = { true },
                autofocusBusy = { false }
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
            checkControl = { true },
            autofocusBusy = { false }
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
                checkControl = { true },
                autofocusBusy = { false }
            )
        }.exceptionOrNull()
        assertEquals("sequence_interrupted", error?.message)
    }
}
