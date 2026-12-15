package com.indigo.mobileobservatory.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class Lp700PreviewRecipeTest {
    @Test fun nativeCropReusesTheWholeImagesColourAndBackgroundBalance() {
        val width = 96
        val source = IntArray(width * 64) { i ->
            val x = i % width; val y = i / width
            (0xFF shl 24) or ((30 + x * 2) shl 16) or ((20 + y * 3) shl 8) or (15 + x + y)
        }
        val full = source.copyOf()
        val recipe = Lp700PreviewMapping.applyToArgb(full)
        val oracleFull = source.copyOf()
        val oracleRecipe = oracleApply(oracleFull)
        assertArrayEquals(oracleFull, full)
        assertArrayEquals(oracleRecipe.gains, recipe.gains, 0f)
        assertArrayEquals(oracleRecipe.background.gains, recipe.background.gains, 0f)
        assertEquals(oracleRecipe.background.high, recipe.background.high)
        assertEquals(oracleRecipe.background.fadeEnd, recipe.background.fadeEnd)
        val crop = IntArray(24 * 16) { i -> source[(i / 24 + 21) * width + i % 24 + 31] }
        Lp700PreviewMapping.applyToArgb(crop, recipe = recipe)
        for (i in crop.indices) assertEquals(full[(i / 24 + 21) * width + i % 24 + 31], crop[i])
    }

    private fun oracleApply(pixels: IntArray): Lp700PreviewMapping.ArgbRecipe {
        val gains = oracleAverageGains(pixels)
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val r = ((pixel ushr 16) and 0xFF) / 255f
            val g = ((pixel ushr 8) and 0xFF) / 255f
            val b = (pixel and 0xFF) / 255f
            val convertedR = -0.3649013871f * r - 0.7934794639f * g + 2.7793761244f * b
            val convertedG = 0.0713524433f * r + 1.0864368006f * g - 0.2364007716f * b
            val convertedB = 3.1869189013f * r - 1.5490042912f * g - 1.6877848393f * b
            val red = (convertedR * gains[0] * 255f).coerceIn(0f, 255f).toInt()
            val green = (convertedG * gains[1] * 255f).coerceIn(0f, 255f).toInt()
            val blue = (convertedB * gains[2] * 255f).coerceIn(0f, 255f).toInt()
            pixels[index] = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
        }
        return Lp700PreviewMapping.ArgbRecipe(gains, oracleBackground(pixels))
    }

    private fun oracleAverageGains(pixels: IntArray): FloatArray {
        val step = (pixels.size / 10_000).coerceAtLeast(1)
        var red = 0f
        var green = 0f
        var blue = 0f
        var count = 0
        for (index in pixels.indices step step) {
            val pixel = pixels[index]
            red += ((pixel ushr 16) and 0xFF) / 255f
            green += ((pixel ushr 8) and 0xFF) / 255f
            blue += (pixel and 0xFF) / 255f
            count++
        }
        return Lp700PreviewMapping.whiteBalanceGains(red / count, green / count, blue / count)
    }

    private fun oracleBackground(pixels: IntArray): Lp700PreviewMapping.BackgroundBalance {
        val histogram = IntArray(256)
        for (pixel in pixels) {
            histogram[(
                ((pixel ushr 16) and 0xFF) * 299 +
                    ((pixel ushr 8) and 0xFF) * 587 +
                    (pixel and 0xFF) * 114
                ) / 1000]++
        }
        fun percentile(fraction: Double): Int {
            val target = (pixels.size * fraction).toInt().coerceIn(0, pixels.size - 1)
            var cumulative = 0
            for (index in histogram.indices) {
                cumulative += histogram[index]
                if (cumulative > target) return index
            }
            return histogram.lastIndex
        }
        val low = percentile(0.10)
        val high = percentile(0.60).coerceAtLeast(low)
        val fadeEnd = (high + 32).coerceAtMost(255)
        var red = 0.0
        var green = 0.0
        var blue = 0.0
        var count = 0
        for (pixel in pixels) {
            val sourceRed = (pixel ushr 16) and 0xFF
            val sourceGreen = (pixel ushr 8) and 0xFF
            val sourceBlue = pixel and 0xFF
            val luma = (sourceRed * 299 + sourceGreen * 587 + sourceBlue * 114) / 1000
            if (luma in low..high) {
                red += sourceRed / 255.0
                green += sourceGreen / 255.0
                blue += sourceBlue / 255.0
                count++
            }
        }
        val gains = Lp700PreviewMapping.backgroundWhiteBalanceGains(
            (red / count).toFloat(),
            (green / count).toFloat(),
            (blue / count).toFloat()
        )
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val sourceRed = (pixel ushr 16) and 0xFF
            val sourceGreen = (pixel ushr 8) and 0xFF
            val sourceBlue = pixel and 0xFF
            val luma = (sourceRed * 299 + sourceGreen * 587 + sourceBlue * 114) / 1000
            val weight = when {
                luma <= high -> 1f
                luma >= fadeEnd -> 0f
                else -> (fadeEnd - luma).toFloat() / (fadeEnd - high).coerceAtLeast(1)
            }
            fun channel(source: Int, gain: Float) =
                (source * (1f + (gain - 1f) * weight)).toInt().coerceIn(0, 255)
            pixels[index] = (0xFF shl 24) or
                (channel(sourceRed, gains[0]) shl 16) or
                (channel(sourceGreen, gains[1]) shl 8) or
                channel(sourceBlue, gains[2])
        }
        return Lp700PreviewMapping.BackgroundBalance(gains, high, fadeEnd)
    }
}
