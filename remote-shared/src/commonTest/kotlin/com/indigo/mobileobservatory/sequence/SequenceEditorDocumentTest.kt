package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.remote.shared.RemoteCommands
import com.indigo.mobileobservatory.remote.shared.requiresCenterSupport
import com.indigo.mobileobservatory.remote.shared.integer
import com.indigo.mobileobservatory.remote.shared.str
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import kotlin.test.*

class SequenceEditorDocumentTest {
    private fun doc() = SequenceEditorDocument(emptyAdvancedSequence("M42").editorJson(), 8)

    @Test fun guidePathSurvivesAdvancedUndoRedoTemplateAndDriftTrigger() {
        val editor = doc()
        val start = editor.root.childItems().first().id!!
        editor.edit { addSequenceNode(it, start, "Center") }
        val step = editor.root.childItems().first().childItems().single().id!!
        val policy = SequenceCenterPolicy(SequenceCenterPath.AUX_TO_PRIMARY, null, true)
        editor.edit { findSequenceNode(it, step)!!.setCenterPolicy(policy) }
        assertTrue("OpticalCenter" in editor.json)
        assertEquals(policy, findSequenceNode(parseEditorNode(editor.json), step)!!.centerPolicy())
        assertTrue(RemoteCommands.saveSequenceTemplate("sequence", "M42", editor.json, 8).requiresCenterSupport())
        editor.undo()
        assertEquals(SequenceCenterPolicy.LEGACY, findSequenceNode(editor.root, step)!!.centerPolicy())
        editor.redo()
        assertEquals(policy, findSequenceNode(editor.root, step)!!.centerPolicy())
        val trigger = SequenceCatalog.create("CenterAfterDriftTrigger")
        assertTrue(trigger.centerAction()!!.setCenterPolicy(policy))
        val loaded = parseEditorNode(trigger.editorJson())
        assertEquals(policy, loaded.centerAction()!!.centerPolicy())
        assertEquals(listOf(policy.summary(true)), loaded.centerReview(true))
        assertTrue(loaded.usesCenterPolicy())
        assertTrue(sequenceParamSummary(loaded, true).contains(policy.summary(true)))
    }

    @Test fun directDriftCollectionKeepsItsShapeAndIsReviewedLikeAContainer() {
        val trigger = SequenceCatalog.create("CenterAfterDriftTrigger")
        val runner = (trigger.fields.getValue("TriggerRunner") as NinaValue.Obj).node
        trigger.fields["TriggerRunner"] = runner.fields.getValue("Items")
        val policy = SequenceCenterPolicy(SequenceCenterPath.AUX_ONLY, 3, true)
        assertTrue(trigger.centerAction()!!.setCenterPolicy(policy))
        val loaded = parseEditorNode(trigger.editorJson())
        assertIs<NinaValue.Collection>(loaded.fields["TriggerRunner"])
        assertEquals(policy, loaded.centerAction()!!.centerPolicy())
        assertNull(loaded.invalidCenterPolicyNode())
        assertEquals(listOf(policy.summary(false)), loaded.centerReview(false))
        assertTrue(RemoteCommands.saveSequenceTemplate("set", "Drift", loaded.editorJson(), 8).requiresCenterSupport())
        loaded.fields[SequenceCenterPolicy.FIELD] = NinaValue.Text(policy.wire)
        assertSame(loaded, loaded.invalidCenterPolicyNode())
    }

    @Test fun sharedTreePreservesUnknownPropertiesAndNestedReferencesAcrossUndo() {
        val source = emptyAdvancedSequence("M42")
        source.fields["extension"] = NinaValue.Array(listOf(NinaValue.Null, NinaValue.Bool(true),
            NinaValue.Text("中文"), NinaValue.Num(3.5, false)))
        val editor = SequenceEditorDocument(source.editorJson(), 8)
        val initial = editor.json
        val start = editor.root.childItems().first().id!!
        val end = editor.root.childItems().last().id!!
        editor.edit { addSequenceNode(it, start, "TakeExposure") }
        val exposure = editor.root.childItems().first().childItems().single().id!!
        editor.edit { setSequenceField(it, exposure, "ExposureTime", "12.5") }
        editor.edit { relocateSequenceNode(it, exposure, end, "Items", 0) }
        val edited = parseEditorNode(editor.json)
        assertEquals(source.fields["extension"], edited.fields["extension"])
        val moved = edited.childItems().last().childItems().single()
        assertEquals(NinaValue.Ref(end), moved.fields["Parent"])
        assertEquals("12.5", sequenceFieldText(moved, "ExposureTime"))
        assertTrue(editor.dirty)
        val after = editor.json
        repeat(3) { editor.undo() }
        assertEquals(initial, editor.json)
        assertFalse(editor.dirty)
        repeat(3) { editor.redo() }
        assertEquals(after, editor.json)
        editor.locked = true
        editor.undo()
        editor.edit { deleteSequenceNode(it, exposure) }
        assertEquals(after, editor.json)
    }

    @Test fun targetAndSetSnippetsCloneIdsAndCannotMoveIntoThemselves() {
        val editor = doc()
        val area = editor.root.childItems()[1].id!!
        val sky = SequenceSkyTarget("M42", 5.59, -5.4)
        editor.addTarget(sky)
        val first = editor.root.childItems()[1].childItems().single()
        assertEquals("M42", dsoTargetName(first))
        assertFalse(editor.insert(area, "target", editor.json))
        assertFalse(editor.insert(area, "set", "invalid"))
        assertTrue(editor.insert(area, "target", first.editorJson()))
        val copy = editor.root.childItems()[1].childItems().last()
        assertNotEquals(first.id, copy.id)
        assertEquals(NinaValue.Ref(area), copy.fields["Parent"])
        val set = SequenceCatalog.create("SequentialContainer")
        assertTrue(editor.insert(copy.id!!, "set", set.editorJson()))
        val child = copy.childItems().last()
        assertEquals(NinaValue.Ref(copy.id!!), child.fields["Parent"])
        val before = editor.json
        editor.edit { relocateSequenceNode(it, copy.id!!, child.id!!, "Items", 0) }
        assertEquals(before, editor.json)
    }

    @Test fun localOversizeHistoryCanUndoAndRedoWithoutRelaxingWireLimits() {
        val editor = doc()
        val initial = editor.json
        editor.edit {
            it.fields["extension"] = NinaValue.Text("x".repeat(SEQUENCE_WIRE_CHAR_LIMIT))
            true
        }
        val oversized = editor.json
        assertTrue(oversized.length > SEQUENCE_WIRE_CHAR_LIMIT)
        assertFailsWith<IllegalArgumentException> { SequenceEditorDocument(oversized, 9) }
        assertFalse(editor.insert(editor.root.id!!, "set", oversized))
        editor.edit {
            it.fields.remove("extension")
            true
        }
        editor.undo()
        assertEquals(oversized, editor.json)
        editor.undo()
        assertEquals(initial, editor.json)
        editor.redo()
        assertEquals(oversized, editor.json)
        editor.redo()
        assertEquals(initial, editor.json)
        assertFalse(editor.dirty)
    }

    @Test fun staleOrTemplateReceiptsNeverMarkNewerEditsApplied() {
        val editor = doc()
        editor.edit { setSequenceField(it, it.id!!, "Name", "night one") }
        val submitted = editor.json
        editor.acknowledge(8, 9)
        assertTrue(editor.dirty)
        editor.acknowledge(8, 10, submitted)
        assertEquals(9, editor.base)
        editor.edit { setSequenceField(it, it.id!!, "Name", "night two") }
        editor.acknowledge(9, 10, submitted)
        assertTrue(editor.dirty)
        editor.undo()
        assertFalse(editor.dirty)
        val commands = listOf(
            RemoteCommands.readSequenceDocument(10), RemoteCommands.setSequenceMode("simple", 10),
            RemoteCommands.writeSequenceDocument(editor.json, 10),
            RemoteCommands.saveSequenceTemplate("sequence", "Night", editor.json, 10),
            RemoteCommands.startSequence(expectedRevision = 10)
        )
        assertTrue(commands.all { it.integer("expectedRevision") == 10 })
        assertEquals(editor.json, commands[2].str("json"))
    }
}
