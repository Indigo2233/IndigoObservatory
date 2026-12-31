package com.indigo.mobileobservatory.remote.shared

import kotlin.test.*
import kotlinx.coroutines.runBlocking

class InspectionReaderTest {
    @Test fun historyUsesTheLiveRevisionOnlyOnDemandAndNeverBorrowsAnotherRun() = runBlocking<Unit> {
        val initial = SequenceArchiveInfo("run-a", 1, 8L)
        var live: SequenceArchiveInfo? = initial
        var reads = 0
        var reply = 8L
        val reader = InspectionReader({ true }, { fail("No image needed") }) { query ->
            assertEquals(mapOf("action" to "history", "run" to "run-a", "end" to "1"), query)
            reads++
            """{"run":"run-a","revision":$reply,"end":1,"frames":[{"frameId":"f1","exposureSeconds":30}]}"""
                .encodeToByteArray()
        }
        val history = RemoteSequenceHistory(initial.copy(revision = 0L), reader) { live }
        val completed = RemoteSequenceHistory(initial, reader)
        assertEquals(8L, history.revision)
        live = initial.copy(revision = 9L)
        assertEquals(9L, history.revision)
        assertEquals(8L, completed.revision)
        assertEquals(0, reads)
        assertFailsWith<IllegalArgumentException> { history.page(1) }
        reply = 9L
        assertEquals("f1", history.page(1).single().frameId)
        live = initial.copy(run = "run-b")
        assertFailsWith<IllegalStateException> { history.page(1) }
        live = null
        assertFailsWith<IllegalStateException> { history.page(1) }
        assertEquals(2, reads)
    }

    @Test fun recordsAreLazyAndStaleFocusRepliesAreDiscarded() = runBlocking<Unit> {
        var current = true
        var reads = 0
        val reader = InspectionReader({ current }, { fail("No image needed") }) { q ->
            reads++
            when (q["action"]) {
                "focusList" -> """{"scans":[{"id":"A","label":"2026","reason":"cancelled"}]}"""
                "focusReport" -> { current = false; """{"scanId":"A"}""" }
                else -> error("Unexpected operation")
            }.encodeToByteArray()
        }
        val field = RemoteFocusFieldSource(reader, "1")
        assertFalse(field.recording)
        val old = RemoteCommands.startAutofocus(1.0, 40, 4, 1)
        assertFalse(old.hasValue("recordField"))
        field.setRecording(true)
        assertEquals(true, RemoteCommands.startAutofocus(1.0, 40, 4, 1, field.recording).bool("recordField"))
        assertEquals(0, reads)
        assertEquals("cancelled", field.scans().single().reason)
        assertFailsWith<IllegalStateException> { field.report("A") }
        assertEquals(2, reads)
        assertFalse(RemoteFocusFieldSource(reader, "2").recording)
    }

    @Test fun atlasDecodesOffTheCallingThreadAndRechecksOwnership() = runBlocking<Unit> {
        val caller = Thread.currentThread()
        var active = true
        var decoded = false
        val reader = InspectionReader({ active }, {
            assertNotSame(caller, Thread.currentThread())
            decoded = true
            active = false
            null
        }) { byteArrayOf(1) }
        assertFailsWith<IllegalStateException> { reader.image(mapOf("action" to "atlas")) }
        assertTrue(decoded)
    }
}
