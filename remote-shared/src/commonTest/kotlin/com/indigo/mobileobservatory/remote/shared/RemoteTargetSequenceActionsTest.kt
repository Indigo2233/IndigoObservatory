package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.SimpleSequenceTarget
import com.indigo.mobileobservatory.sequence.NinaValue
import com.indigo.mobileobservatory.sequence.childItems
import com.indigo.mobileobservatory.sequence.dsoDecDegrees
import com.indigo.mobileobservatory.sequence.dsoRaHours
import com.indigo.mobileobservatory.sequence.dsoTargetName
import com.indigo.mobileobservatory.sequence.emptyAdvancedSequence
import com.indigo.mobileobservatory.sequence.editorJson
import com.indigo.mobileobservatory.sequence.parseEditorNode
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteTargetSequenceActionsTest {
    private val orion = ObservatoryTargetUi("M42", "Orion Nebula", "Nebula", 5.588, -5.391)

    private fun simpleDraft() = SimpleSequenceDraft(
        title = "Old target",
        raHours = 1.0,
        decDegrees = 2.0,
        rows = listOf(SimpleExposureRow(null, 5.0, 100, 0, 3)),
        targets = listOf(SimpleSequenceTarget("Mosaic panel", 1.0, 2.0))
    )

    @Test
    fun addingToASimpleSequenceReplacesThePrimaryTargetAndKeepsTheRows() {
        val sequence = RemoteSequenceInfo(mode = "simple", revision = 7, draft = simpleDraft())
        val command = assertNotNull(sequenceAddTargetCommand(sequence, orion, 7))
        assertEquals("sequence.configure", command.str("type"))
        assertEquals(true, command.bool("fullDraft"))
        assertEquals(7, command.integer("expectedRevision"))
        assertEquals("Orion Nebula", command.str("title"))
        assertEquals(5.588, command.dbl("raHours"))
        assertEquals(-5.391, command.dbl("decDegrees"))
        assertEquals(0.0, command.dbl("positionAngleDeg"))
        assertTrue(command.arr("targets")!!.isEmpty())
        val row = command.arr("rows")!!.single() as kotlinx.serialization.json.JsonObject
        assertEquals(5.0, row.dbl("exposureSeconds"))
        assertEquals(100, row.integer("gain"))
        assertEquals(3, row.integer("count"))
    }

    @Test
    fun addingToASimpleSequenceRejectsRuntimeStatesAndInvalidTargets() {
        val ready = RemoteSequenceInfo(mode = "simple", revision = 7, draft = simpleDraft())
        assertNull(sequenceAddTargetCommand(ready.copy(phase = "running"), orion, 7))
        assertNull(sequenceAddTargetCommand(ready.copy(phase = "paused"), orion, 7))
        assertNull(sequenceAddTargetCommand(ready.copy(locked = true), orion, 7))
        assertNull(sequenceAddTargetCommand(ready.copy(mode = "advanced"), orion, 7))
        assertNull(sequenceAddTargetCommand(ready.copy(draft = null), orion, 7))
        assertNull(sequenceAddTargetCommand(ready, orion.copy(name = "   "), 7))
        assertNull(sequenceAddTargetCommand(ready, orion.copy(name = "x".repeat(81)), 7))
        assertNull(sequenceAddTargetCommand(ready, orion.copy(raHours = 25.0), 7))
        assertNull(sequenceAddTargetCommand(ready, orion.copy(decDegrees = -91.0), 7))
    }

    @Test
    fun addingToAnAdvancedSequenceAppendsATargetNodeAndKeepsTheExistingTree() {
        val source = emptyAdvancedSequence("M31")
        source.fields["extension"] = NinaValue.Text("keep")
        val original = source.editorJson()
        val updated = assertNotNull(addTargetToAdvancedSequence(original, orion))
        val root = parseEditorNode(updated)
        assertEquals("keep", (root.fields["extension"] as? NinaValue.Text)?.value)
        val area = root.childItems().single { it.className == "TargetAreaContainer" }
        val added = area.childItems().single()
        assertEquals("DeepSkyObjectContainer", added.className)
        assertEquals("Orion Nebula", dsoTargetName(added))
        assertEquals(5.588, dsoRaHours(added)!!, 1e-6)
        assertEquals(-5.391, dsoDecDegrees(added)!!, 1e-6)
        assertEquals(
            listOf("StartAreaContainer", "TargetAreaContainer", "EndAreaContainer"),
            root.childItems().map { it.className }
        )
    }

    @Test
    fun addingToAnAdvancedSequenceRejectsMalformedDocumentsAndInvalidTargets() {
        val document = emptyAdvancedSequence("M31").editorJson()
        assertNull(addTargetToAdvancedSequence("not json", orion))
        assertNull(addTargetToAdvancedSequence("{}", orion))
        assertNull(addTargetToAdvancedSequence(document, orion.copy(name = "")))
        assertNull(addTargetToAdvancedSequence(document, orion.copy(raHours = -1.0)))
    }

    @Test
    fun targetQueryIsAClientLocalSearchValue() {
        val controller = RemoteWorkspaceController()
        try {
            assertEquals("", controller.targetQuery.value)
            controller.setTargetQuery("  m42  ")
            assertEquals("  m42  ", controller.targetQuery.value)
            controller.setTargetQuery("x".repeat(200))
            assertEquals(80, controller.targetQuery.value.length)
        } finally {
            controller.close()
        }
    }
}
