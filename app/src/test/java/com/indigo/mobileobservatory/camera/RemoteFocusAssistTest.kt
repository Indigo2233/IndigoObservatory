package com.indigo.mobileobservatory.camera

import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFocusAssistTest {
    @Test
    fun measuresStarFromPreviewAndThrottles() {
        val width = 64
        val height = 64
        val pixels = starPreview(width, height, sigma = 2.2f)
        val assist = RemoteFocusAssist()

        val region = Roi(16, 16, 32, 32)
        assist.apply(width, height, region, FocusTarget.STAR)
        val selection = requireNotNull(assist.currentSelection())
        val regionPixels = crop(pixels, width, region)
        val first = assist.measure(
            regionPixels, selection, width, height, sequence = 1L, nowNanos = 1_000_000_000L
        )
        assertNotNull(first)
        assertNull(first!!.issue)
        assertTrue("HFD should be positive", (first.detail ?: 0f) > 1f)
        assertTrue("Brightness should be positive", (first.brightnessPercent ?: 0f) > 0f)
        assertEquals(1, assist.state.value.samples.size)

        val throttled = assist.measure(
            regionPixels, selection, width, height, sequence = 2L, nowNanos = 1_100_000_000L
        )
        assertNull(throttled)
        assertEquals(1, assist.state.value.samples.size)

        val next = assist.measure(
            regionPixels, selection, width, height, sequence = 3L, nowNanos = 1_400_000_000L
        )
        assertNotNull(next)
        assertEquals(2, assist.state.value.samples.size)

        assist.resetHistory()
        assertEquals(1, assist.state.value.samples.size)
        assist.clear()
        assertNull(assist.selection)
        assertTrue(assist.state.value.samples.isEmpty())
    }

    @Test
    fun rejectsInvalidSelectionAndChangedFrameGeometry() {
        val assist = RemoteFocusAssist()
        assist.apply(64, 64, Roi(0, 0, 8, 8), FocusTarget.STAR)
        assertNull(assist.selection)

        assist.apply(64, 64, Roi(16, 16, 32, 32), FocusTarget.PLANET)
        val selection = requireNotNull(assist.currentSelection())
        val resized = starPreview(48, 48, sigma = 2.0f)
        assertNull(
            assist.measure(
                crop(resized, 48, Roi(16, 16, 32, 32)),
                selection,
                frameWidth = 48,
                frameHeight = 48,
                sequence = 1L,
                nowNanos = 1_000_000_000L
            )
        )
        assertNull(assist.selection)
    }

    private fun crop(pixels: IntArray, width: Int, region: Roi): IntArray {
        val result = IntArray(region.width * region.height)
        var out = 0
        for (y in region.y until region.y + region.height) {
            for (x in region.x until region.x + region.width) {
                result[out++] = pixels[y * width + x]
            }
        }
        return result
    }

    private fun starPreview(width: Int, height: Int, sigma: Float): IntArray {
        val pixels = IntArray(width * height)
        val cx = width / 2f
        val cy = height / 2f
        for (y in 0 until height) {
            for (x in 0 until width) {
                val dx = x - cx
                val dy = y - cy
                val gaussian = exp(-(dx * dx + dy * dy) / (2f * sigma * sigma)).toFloat()
                val background = 16
                val value = (background + gaussian * 190f).toInt().coerceIn(0, 255)
                pixels[y * width + x] = (0xff shl 24) or (value shl 16) or (value shl 8) or value
            }
        }
        return pixels
    }
}
