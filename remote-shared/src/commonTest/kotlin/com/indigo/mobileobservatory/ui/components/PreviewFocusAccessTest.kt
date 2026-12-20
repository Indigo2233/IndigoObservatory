package com.indigo.mobileobservatory.ui.components

import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.camera.Roi
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreviewFocusAccessTest {
    private class RecordingMeter(private val failure: Exception? = null) : PreviewFocusMeter {
        var calls = 0
        override suspend fun measure(bitmap: ImageBitmap, selection: PreviewFocusSelection): PreviewFocusReading? {
            calls++
            failure?.let { throw it }
            return PreviewFocusReading(2.5f, 40f)
        }
    }

    /** Common code runs the synchronous completion path without a JVM-only runBlocking helper. */
    private fun runSync(block: suspend () -> Unit) {
        var failure: Throwable? = null
        var completed = false
        block.startCoroutine(object : Continuation<Unit> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) {
                completed = true
                failure = result.exceptionOrNull()
            }
        })
        failure?.let { throw it }
        check(completed) { "preview focus test suspension did not complete" }
    }

    @Test
    fun noMeterGrantIsUnavailableAndCannotMeasure() = runSync {
        val session = PreviewFocusAssistSession(null)
        assertFalse(session.available)
        assertFalse(session.apply(64, 64, Roi(16, 16, 32, 32), PreviewFocusTarget.STAR))
        assertNull(session.measure(null, 1L, 1_000_000_000L))
        assertNull(session.selection)
    }

    @Test
    fun invalidSelectionIsRejectedAndMissingFrameNeverCallsMeter() = runSync {
        val meter = RecordingMeter()
        val session = PreviewFocusAssistSession(meter)
        assertTrue(session.available)
        assertFalse(session.apply(64, 64, Roi(0, 0, 8, 8), PreviewFocusTarget.STAR))
        assertFalse(session.apply(64, 64, Roi(48, 48, 32, 32), PreviewFocusTarget.STAR))
        assertNull(session.selection)

        assertTrue(session.apply(64, 64, Roi(16, 16, 32, 32), PreviewFocusTarget.STAR))
        assertEquals(16, session.selection?.region?.x)
        assertNull(session.measure(null, 1L, 1_000_000_000L))
        assertEquals(0, meter.calls)
        session.clear()
        assertNull(session.selection)
    }

    @Test
    fun missingFrameDoesNotSurfaceOrRecordAMeterException() = runSync {
        val meter = RecordingMeter(IllegalStateException("meter should not run without a frame"))
        val session = PreviewFocusAssistSession(meter)
        assertTrue(session.apply(64, 64, Roi(16, 16, 32, 32), PreviewFocusTarget.PLANET))
        assertNull(session.measure(null, 1L, 1_000_000_000L))
        assertEquals(0, meter.calls)
        assertTrue(session.trace.samples.isEmpty())
        session.release()
        assertNull(session.selection)
    }
}
