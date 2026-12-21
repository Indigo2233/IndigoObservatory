package com.indigo.mobileobservatory.horizon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HorizonCameraAttachmentStateTest {

    @Test
    fun repeatedAttachForSameViewAndLensDoesNotOpenCameraAgain() {
        val state = HorizonTextureAttachmentState()
        val view = Any()
        var openRequests = 0
        repeat(60) { index ->
            val decision = state.attach(
                view = view,
                lensKey = "main",
                started = true,
                surfaceAvailable = true
            )
            if (index == 0) {
                assertTrue(decision.viewChanged)
                assertFalse(decision.lensChanged)
                assertTrue(decision.requestOpen)
            } else {
                assertFalse(decision.viewChanged)
                assertFalse(decision.lensChanged)
                assertFalse(decision.requestOpen)
            }
            if (decision.requestOpen) openRequests++
        }
        assertEquals(1, openRequests)
    }

    @Test
    fun switchingTextureViewReopensOnceAndLensChangeOnSameViewDoesNot() {
        val state = HorizonTextureAttachmentState()
        val first = Any()
        val second = Any()

        val initial = state.attach(first, "main", started = true, surfaceAvailable = true)
        assertTrue(initial.viewChanged)
        assertTrue(initial.requestOpen)

        val switched = state.attach(second, "main", started = true, surfaceAvailable = true)
        assertTrue(switched.viewChanged)
        assertFalse(switched.lensChanged)
        assertTrue(switched.requestOpen)
        repeat(10) {
            assertFalse(state.attach(second, "main", started = true, surfaceAvailable = true).requestOpen)
        }

        val lensChanged = state.attach(second, "ultra-wide", started = true, surfaceAvailable = true)
        assertFalse(lensChanged.viewChanged)
        assertTrue(lensChanged.lensChanged)
        assertFalse(lensChanged.requestOpen)

        val switchedBack = state.attach(first, "ultra-wide", started = true, surfaceAvailable = true)
        assertTrue(switchedBack.viewChanged)
        assertFalse(switchedBack.lensChanged)
        assertTrue(switchedBack.requestOpen)
    }

    @Test
    fun attachBeforeStartOrSurfaceAvailabilityDefersToExistingLifecycleCallbacks() {
        val beforeStart = HorizonTextureAttachmentState().attach(
            view = Any(),
            lensKey = "main",
            started = false,
            surfaceAvailable = true
        )
        assertTrue(beforeStart.viewChanged)
        assertFalse(beforeStart.requestOpen)

        val state = HorizonTextureAttachmentState()
        val view = Any()
        val noSurface = state.attach(view, "main", started = true, surfaceAvailable = false)
        assertTrue(noSurface.viewChanged)
        assertFalse(noSurface.requestOpen)

        val afterSurface = state.attach(view, "main", started = true, surfaceAvailable = true)
        assertFalse(afterSurface.viewChanged)
        assertFalse(afterSurface.requestOpen)
    }
}
