package com.indigo.mobileobservatory.ui.viewmodel

import org.junit.Assert.*
import org.junit.Test

class FilterWheelRevisionTest {
    @Test fun lateSettledNotificationCannotInvalidateAfOrStealManualPreviewRestart() {
        var actual = Triple(false, 0, true)
        val wheel = FilterWheelRevision { actual }
        assertTrue(wheel.consumePreviewChange())
        wheel.commandIssued()
        actual = Triple(false, 1, true)
        val scan = wheel.forExclusiveCapture()
        assertFalse(wheel.consumePreviewChange())
        assertEquals(scan, wheel.current())

        wheel.commandIssued()
        actual = Triple(false, 2, true)
        val manual = wheel.current()
        assertNotEquals(scan, manual)
        assertTrue(wheel.consumePreviewChange())
        assertFalse(wheel.consumePreviewChange())
        assertEquals(manual, wheel.current())
        actual = Triple(true, 2, true)
        assertNotEquals(manual, wheel.current())
        val moving = wheel.current()
        wheel.commandIssued()
        assertNotEquals(moving, wheel.current())
    }
}
