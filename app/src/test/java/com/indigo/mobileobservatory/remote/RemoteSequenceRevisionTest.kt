package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.sequence.NinaNode
import com.indigo.mobileobservatory.sequence.NinaValue
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RemoteSequenceRevisionTest {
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
}
