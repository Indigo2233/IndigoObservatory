package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.ui.components.ObservatoryImageZoomState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StarInspectionNavigationTest {
    @Test fun adjacentTilesPreserveNativeScaleAndManualPanUntilLeavingTheCrop() {
        val left = CropPosition(128, 128, tile = 0)
        val middle = CropPosition(640, 128, tile = 1)
        val zoom = ObservatoryImageZoomState()
        zoom.oneToOne(0.4f)
        zoom.moveCrop(left, middle)
        assertEquals(2.5f, zoom.zoom)
        zoom.moveCrop(middle, null)
        assertTrue(zoom.isFullyFitted)
        val manual = ObservatoryImageZoomState(zoom = 3f, panX = 0.1f, panY = -0.2f)
        val transform = manual.transform
        manual.moveCrop(middle, left)
        assertEquals(transform, manual.transform)
        manual.moveCrop(left, CropPosition(112, 74))
        assertTrue(manual.isFullyFitted)
    }

    @Test fun liveRefreshOnlyKeepsACropInsideTheSameFrameGeometry() {
        val before = StarFrame("first", 1280, 960, true, false, false, 0, false, false, "#1", 0, 1, "sensor")
        val crop = CropPosition(1152, 832, tile = 8)
        val next = before.copy(key = "next", label = "#2")
        assertTrue(next.canReuseView(before, crop))
        assertFalse(next.copy(stamp = null).canReuseView(before.copy(stamp = null), crop))
        assertFalse(next.copy(stamp = "").canReuseView(before.copy(stamp = ""), crop))
        assertFalse(next.copy(width = 640, height = 480, cropped = true).canReuseView(before, crop))
        assertFalse(next.copy(width = 640).canReuseView(before, CropPosition(20, 20)))
        assertFalse(next.copy(rotation = 90).canReuseView(before, crop))
        assertFalse(next.copy(flipV = true).canReuseView(before, crop))
        assertFalse(next.copy(stamp = "new geometry").canReuseView(before, crop))
        assertFalse(next.canReuseView(before, CropPosition(1280, 960)))
        assertFalse(next.canReuseView(null, null))
    }
}
