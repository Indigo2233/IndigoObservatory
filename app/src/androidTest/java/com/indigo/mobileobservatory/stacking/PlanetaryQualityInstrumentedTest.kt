package com.indigo.mobileobservatory.stacking

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlanetaryQualityInstrumentedTest {
    @Test
    fun rustQualityMeasuresDiskAndObservableCancellation() {
        assertTrue(PlanetaryQualityNative.available)
        val image = disk(160, 120)
        val roi = PixelRoi(20, 4, 120, 112)
        val quality = PlanetaryQualityEstimator.measure(image, roi)
        assertEquals(PlanetaryRejection.NONE, quality.rejection)
        assertTrue(quality.score > 0.0)

        var checks = 0
        assertThrows(CancellationException::class.java) {
            PlanetaryQualityEstimator.measure(image, roi) {
                checks++
                if (checks == 2) throw CancellationException("stop")
            }
        }
        assertEquals(2, checks)
    }

    @Test
    fun blackImageIsRejectedAsLowSignal() {
        val black = LinearImage(160, 120, 1, FloatArray(160 * 120))
        val quality = PlanetaryQualityEstimator.measure(black, PixelRoi(20, 4, 120, 112))
        assertEquals(PlanetaryRejection.LOW_SIGNAL, quality.rejection)
        assertEquals(0.0, quality.score, 0.0)
    }

    private fun disk(width: Int, height: Int): LinearImage {
        val values = FloatArray(width * height) { .1f }
        val centerX = width * .5f
        val centerY = height * .5f
        for (y in 0 until height) for (x in 0 until width) {
            val dx = (x - centerX) / (width * .34f)
            val dy = (y - centerY) / (height * .34f)
            val radius = kotlin.math.sqrt(dx * dx + dy * dy)
            if (radius < 1f) values[y * width + x] = .35f + .45f * (1f - radius)
        }
        return LinearImage(width, height, 1, values)
    }
}
