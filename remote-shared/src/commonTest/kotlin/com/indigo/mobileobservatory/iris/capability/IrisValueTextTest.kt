package com.indigo.mobileobservatory.iris.capability

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IrisValueTextTest {
    @Test
    fun recordTextIsCompactDeterministicAndSanitizesFreeText() {
        val value = IrisValue.Record(
            linkedMapOf(
                "status" to IrisValue.Text("connected"),
                "label" to IrisValue.Text("Target\nName"),
                "exposure" to IrisValue.Quantity(30.0, "s"),
                "active" to IrisValue.Flag(true),
            )
        )
        val text = value.toStateText()
        assertEquals("status=connected label=\"Target Name\" exposure=30 s active=true", text)
        assertFalse(text.contains('\n'))
        assertTrue(value.toStateText(maxChars = 12).length == 12)
    }
}
