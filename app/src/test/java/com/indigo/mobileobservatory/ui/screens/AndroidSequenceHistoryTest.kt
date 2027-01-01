package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.State
import com.indigo.mobileobservatory.sequence.SequenceFrameArchive
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.SessionFrame
import com.indigo.mobileobservatory.sequence.VirtualSequenceHardware
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidSequenceHistoryTest {
    @Test
    fun summaryDoesNotObserveMeasurementsAndOpenHistoryFollowsOnlyItsRun() = runTest {
        val directory = File("unused")
        val runtime = SequenceRuntime(directory, directory, backgroundScope, VirtualSequenceHardware())
        val frame = SessionFrame("a.fits", null, 1.0, null, frameId = "a", measurement = "pending")
        var current = SequenceFrameArchive("first", directory, 1, listOf(frame))
        var reads = 0
        val archive = object : State<SequenceFrameArchive?> {
            override val value: SequenceFrameArchive get() {
                reads++
                return current
            }
        }
        val history = AndroidSequenceHistory(runtime, "first", 1, archive) { error("Unexpected preview") }
        current = current.copy(revision = 2, frames = listOf(frame.copy(hfr = 2.5, measurement = "valid")))
        assertEquals("first", history.runId)
        assertEquals(1, history.total)
        assertEquals(0, reads)
        assertEquals(2L, history.revision)
        current = current.copy(runId = "next", revision = 3)
        assertEquals(0L, history.revision)
    }
}
