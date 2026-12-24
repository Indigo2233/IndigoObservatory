package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SequenceUiEditingTest {
    @Test
    fun currentFilterSmartExposureOmitsOnlyTheSwitchStep() {
        val standard = SequenceCatalog.create("SmartExposure")
        assertTrue(standard.childItems().any { it.className == "SwitchFilter" })

        val current = SequenceCatalog.create("SmartExposure", currentFilterOnly = true)
        assertFalse(current.childItems().any { it.className == "SwitchFilter" })
        assertTrue(current.childItems().any { it.className == "TakeExposure" })
        assertTrue(current.collectionNodes("Conditions").any { it.className == "LoopCondition" })
    }

    @Test
    fun smartExposureFilterEditsUseTheExistingNodeSchema() {
        val root = emptyAdvancedSequence("M31")
        val area = root.childItems()[1].id!!
        assertTrue(addSequenceNode(root, area, "SmartExposure", currentFilterOnly = true))
        val smart = root.childItems()[1].childItems().single()
        val original = smart.editorJson()
        assertEquals(1, smart.childItems().size)

        assertTrue(setSmartExposureFilter(root, smart.id!!, "L"))
        assertEquals(2, smart.childItems().size)
        val switch = smart.childItems().first()
        assertEquals("SwitchFilter", switch.className)
        assertEquals("L", switch.textField("ComboBoxText"))

        assertTrue(setSmartExposureFilter(root, smart.id!!, "R"))
        assertEquals("R", smart.childItems().first().textField("ComboBoxText"))
        assertEquals(2, smart.childItems().size)

        assertTrue(setSmartExposureFilter(root, smart.id!!, null))
        assertEquals(1, smart.childItems().size)
        assertEquals(original, smart.editorJson())
    }

    @Test
    fun dialogDraftCommitsEditableFieldsWithoutReplacingChildren() {
        val root = emptyAdvancedSequence("M31")
        val area = root.childItems()[1].id!!
        assertTrue(addSequenceNode(root, area, "SmartExposure", currentFilterOnly = true))
        val smart = root.childItems()[1].childItems().single()
        val draft = copySequenceNodeForEdit(smart)
        assertEquals(smart.id, draft.id)
        assertTrue(setSequenceField(draft, draft.id!!, "Iterations", "12"))
        val exposure = smart.childItems().first { it.className == "TakeExposure" }
        assertTrue(setSequenceField(draft, exposure.id!!, "ExposureTime", "45"))

        val childrenBefore = smart.childItems().map { it.id }
        assertTrue(applySequenceNodeEdit(root, draft))
        assertEquals("12", sequenceFieldText(smart, "Iterations"))
        assertEquals("45", sequenceFieldText(exposure, "ExposureTime"))
        assertEquals(childrenBefore, smart.childItems().map { it.id })
        assertNotNull(smart.childItems().firstOrNull())
    }

    @Test
    fun customSmartExposureFilterTreeIsNotRewrittenByTheSimpleFilterControl() {
        val root = emptyAdvancedSequence("M31")
        val area = root.childItems()[1].id!!
        assertTrue(addSequenceNode(root, area, "SmartExposure", currentFilterOnly = true))
        val smart = root.childItems()[1].childItems().single()
        val exposure = smart.childItems().first()
        val custom = SequenceCatalog.create("SwitchFilter")
        val items = smart.fields["Items"] as NinaValue.Collection
        smart.fields["Items"] = items.copy(
            values = listOf(NinaValue.Obj(exposure), NinaValue.Obj(custom))
        )
        val before = smart.editorJson()
        assertFalse(setSmartExposureFilter(root, smart.id!!, null))
        assertEquals(before, smart.editorJson())
    }

    @Test
    fun negativeNumberPrefixesRemainEditableExpressionInput() {
        assertTrue(sequenceExpressionInputIsIntermediate("-"))
        assertTrue(sequenceExpressionInputIsIntermediate("-."))
        assertFalse(sequenceExpressionInputIsUnsupported("-"))
        assertFalse(sequenceExpressionInputIsUnsupported("-5"))
        assertFalse(sequenceExpressionInputIsUnsupported("-5.5"))
        assertTrue(sequenceExpressionInputIsUnsupported("1+2"))
    }
}
