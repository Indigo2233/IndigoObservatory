package com.indigo.mobileobservatory.ui.screens

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.stacking.StackMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SolarStackWorkflowTest {
    @Test
    fun solarSpectrumTapMapsThroughZoomAndPanIntoSourcePixels() {
        val selection = solarWorkflowSourceAt(
            point = Offset(60f, 40f),
            viewport = IntSize(200, 100),
            zoom = 2f,
            pan = Offset(10f, -5f),
            width = 400,
            height = 200
        )
        assertEquals(SolarLineSelectionUi(150, 95), selection)
        assertNull(
            solarWorkflowSourceAt(
                Offset(-1f, 0f), IntSize(200, 100), 1f, Offset.Zero, 400, 200
            )
        )
    }

    @Test
    fun stackRoiConversionRejectsOutOfBoundsRegions() {
        val roi = StackPixelRoiUi(10, 20, 100, 50)
        assertTrue(roi.fits(200, 100))
        assertFalse(roi.fits(100, 100))
        assertFalse(StackPixelRoiUi(-1, 0, 10, 10).fits(100, 100))
        val mask = roi.toMask(200, 100)
        assertEquals(0.05, mask.left, 1e-9)
        assertEquals(0.2, mask.top, 1e-9)
        assertEquals(0.55, mask.right, 1e-9)
        assertEquals(0.7, mask.bottom, 1e-9)
    }

    @Test
    fun sharedWorkflowModelsKeepSafeDefaults() {
        val reconstruction = SolarReconstructionUi()
        assertTrue(reconstruction.canControl)
        assertTrue(reconstruction.supportsReconstruct)
        assertTrue(reconstruction.requiresPreview)
        val stack = StackPageUi()
        assertEquals(StackMode.LIVE, stack.mode)
        assertTrue(stack.canControl)
        assertTrue(stack.fullscreenEnabled)
        assertEquals(StackTaskPhaseUi.EMPTY, stack.task.phase)
        assertEquals(LiveStackPhase.EMPTY, stack.live.phase)
    }
}
