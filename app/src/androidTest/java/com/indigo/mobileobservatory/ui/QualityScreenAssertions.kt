package com.indigo.mobileobservatory.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertTrue

/** Distinct halves make a fallback, black tile, stale row and a mirrored bitmap distinguishable. */
internal fun qualityTestFrame() = Bitmap.createBitmap(
    IntArray(64 * 64) { if (it % 64 < 32) Color.MAGENTA else Color.CYAN },
    64, 64, Bitmap.Config.ARGB_8888
).asImageBitmap()

internal fun SemanticsNodeInteraction.assertQualityFrameVisible() {
    val pixels = assertIsDisplayed().captureToImage().toPixelMap()
    val y = pixels.height / 2
    var left = 0
    var right = 0
    for (x in 0 until pixels.width) {
        val pixel = pixels[x, y]
        if (pixel.blue < 0.8f) continue
        if (pixel.red > 0.8f && pixel.green < 0.2f) {
            assertTrue("Image halves reversed", right == 0)
            left++
        }
        if (pixel.green > 0.8f && pixel.red < 0.2f) right++
    }
    assertTrue("Missing preview halves: $left/$right", left >= 6 && right >= 6)
}

internal fun SemanticsNodeInteraction.pressQualityControl(): SemanticsNodeInteraction {
    val bounds = assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    assertTrue("Clipped hit target $bounds", bounds.width >= 20f && bounds.height >= 20f)
    return performTouchInput { click(center) }
}
