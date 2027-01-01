package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.ui.viewmodel.sequenceAutofocusInterruption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SequenceAutofocusStopTest {
    @Test fun globalStopNeedsOnlyOneResumeAndLocalStopStillPrompts() = runTest {
        for (global in listOf(true, false)) {
            val control = SequenceControl()
            val calls = mutableListOf<String>()
            var signal = 0L
            val port = object : SequenceDevicePort {
                override suspend fun execute(instruction: NinaNode, className: String) {
                    if (className !in listOf("RunAutofocus", "TakeExposure")) return
                    calls += className
                    if (calls.size != 1) return
                    val initial = signal
                    val parent = currentCoroutineContext()
                    try {
                        coroutineScope {
                            if (global) {
                                control.pauseForMountStop()
                                signal++
                            }
                            coroutineContext.job.cancel()
                            ensureActive()
                        }
                    } catch (cancel: CancellationException) {
                        throw sequenceAutofocusInterruption(cancel, parent.isActive, signal != initial) { "AF stopped" }
                    }
                }
            }
            val plan = SimpleSequenceDraft("A", 1.0, 2.0, listOf(SimpleExposureRow(null, 1.0, 0, 0, 1)),
                autofocusBefore = true).toNinaSequence()
            val engine = SequenceEngine(port, control)
            val job = launch { engine.run(plan) }
            testScheduler.runCurrent()
            assertTrue(control.isPaused)
            assertEquals(listOf("RunAutofocus"), calls)
            if (!global) assertEquals("AF stopped", engine.state.message)
            control.resume()
            testScheduler.advanceUntilIdle()
            assertTrue(job.isCompleted)
            assertEquals(SequencePhase.Completed, engine.state.phase)
            assertEquals(listOf("RunAutofocus", "RunAutofocus", "TakeExposure"), calls)
        }
    }

    @Test fun parentSkipHasPriorityOverAConcurrentMountStop() {
        val skip = SequenceInstructionSkipped()
        assertSame(skip, sequenceAutofocusInterruption(skip, parentActive = true, mountStopped = false) { "stopped" })
        val parentStopped = SequenceStopped()
        assertSame(parentStopped, sequenceAutofocusInterruption(parentStopped, parentActive = false, mountStopped = true) { "stopped" })
    }
}
