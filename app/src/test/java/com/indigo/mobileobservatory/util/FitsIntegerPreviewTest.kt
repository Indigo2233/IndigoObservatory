package com.indigo.mobileobservatory.util

import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

class FitsIntegerPreviewTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `phase preserving mapped downsample matches full source scan`() {
        val sourceWidth = 3204
        val sourceHeight = 8
        val physical = IntArray(sourceWidth * sourceHeight) { index ->
            val x = index % sourceWidth
            val y = index / sourceWidth
            1_000 + x * 3 + y * 101
        }
        val file = temporaryFolder.newFile("mapped-bayer.fits")
        writeFits(file, sourceWidth, sourceHeight, physical)

        val preview = FitsIntegerPreviewDecoder.read(file)

        assertEquals(801, preview.width)
        assertEquals(2, preview.height)
        assertEquals("801x2 16bit Bayer(RGGB)", preview.info)

        val expectedRaw = legacyPhasePreservingDownsample(physical, sourceWidth, sourceHeight, 4)
        val expected = legacyRender(expectedRaw, preview.width, preview.height, "RGGB")

        assertArrayEquals(expected, preview.render(applyLp750 = false))
    }

    @Test
    fun `render cache source remains stable across LP750 toggles`() {
        val width = 8
        val height = 8
        val physical = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            when {
                x % 2 == 0 && y % 2 == 0 -> 18_000 + index * 7
                x % 2 == 1 && y % 2 == 1 -> 9_000 + index * 5
                else -> 13_000 + index * 3
            }
        }
        val file = temporaryFolder.newFile("toggle-bayer.fits")
        writeFits(file, width, height, physical)
        val preview = FitsIntegerPreviewDecoder.read(file)

        val normalBefore = preview.render(applyLp750 = false)
        val lp750 = preview.render(applyLp750 = true)
        val normalAfter = preview.render(applyLp750 = false)

        assertArrayEquals(normalBefore, normalAfter)
        assertNotEquals(normalBefore.toList(), lp750.toList())
    }

    private fun writeFits(file: File, width: Int, height: Int, physical: IntArray) {
        val cards = listOf(
            card("SIMPLE", "T"),
            card("BITPIX", "16"),
            card("NAXIS", "2"),
            card("NAXIS1", width.toString()),
            card("NAXIS2", height.toString()),
            card("BZERO", "32768"),
            card("BSCALE", "1"),
            card("BAYERPAT", "'RGGB'"),
            "END".padEnd(80, ' ')
        ).joinToString("")
        val header = cards.padEnd(((cards.length + 2879) / 2880) * 2880, ' ')
        DataOutputStream(FileOutputStream(file)).use { output ->
            output.write(header.toByteArray(Charsets.US_ASCII))
            for (value in physical) output.writeShort(value - 32768)
        }
    }

    private fun card(keyword: String, value: String): String =
        (keyword.padEnd(8, ' ') + "= " + value).padEnd(80, ' ')

    private fun legacyPhasePreservingDownsample(
        source: IntArray,
        sourceWidth: Int,
        sourceHeight: Int,
        scale: Int
    ): IntArray {
        val width = sourceWidth / scale
        val height = sourceHeight / scale
        val sums = LongArray(width * height)
        val counts = IntArray(width * height)
        for (sourceY in 0 until sourceHeight) {
            for (sourceX in 0 until sourceWidth) {
                val x = sourceX / scale
                val y = sourceY / scale
                if (x < width && y < height && sourceX % 2 == x % 2 && sourceY % 2 == y % 2) {
                    val index = y * width + x
                    sums[index] = sums[index] + source[sourceY * sourceWidth + sourceX].toLong()
                    counts[index]++
                }
            }
        }
        return IntArray(sums.size) { (sums[it] / counts[it].coerceAtLeast(1)).toInt() }
    }

    private fun legacyRender(raw: IntArray, width: Int, height: Int, pattern: String): IntArray {
        val window = legacyWindow(raw)
        val raw8 = IntArray(raw.size) { window.to8(raw[it]) }
        return legacyTone(legacyBayer(raw8, width, height, pattern))
    }

    private fun legacyWindow(values: IntArray): FitsDisplayStretch.Window {
        val minimum = values.min()
        val maximum = values.max()
        if (maximum <= minimum) return FitsDisplayStretch.Window(minimum, minimum + 1)
        val bins = IntArray(65_536)
        val span = maximum.toLong() - minimum.toLong()
        for (value in values) {
            bins[(((value.toLong() - minimum) * (bins.size - 1)) / span).toInt()]++
        }
        fun percentile(fraction: Double): Int {
            val target = (values.size * fraction).toInt().coerceIn(0, values.size - 1)
            var cumulative = 0
            for (bin in bins.indices) {
                cumulative += bins[bin]
                if (cumulative > target) return (minimum.toLong() + span * bin / (bins.size - 1)).toInt()
            }
            return maximum
        }
        val black = percentile(.002)
        return FitsDisplayStretch.Window(black, percentile(.998).coerceAtLeast(black + 1))
    }

    private fun legacyBayer(raw: IntArray, width: Int, height: Int, pattern: String): IntArray {
        val output = IntArray(width * height)
        val redX = if (pattern == "RGGB" || pattern == "GBRG") 0 else 1
        val redY = if (pattern == "RGGB" || pattern == "GRBG") 0 else 1
        fun reflected(value: Int, size: Int): Int {
            if (size <= 1) return 0
            return when {
                value < 0 -> -value
                value >= size -> 2 * size - 2 - value
                else -> value
            }.coerceIn(0, size - 1)
        }
        fun at(x: Int, y: Int) = raw[reflected(y, height) * width + reflected(x, width)]
        fun avg2(a: Int, b: Int) = (a + b) / 2
        fun avg4(a: Int, b: Int, c: Int, d: Int) = (a + b + c + d) / 4
        fun directional(a: Int, b: Int, c: Int, d: Int): Int {
            val first = abs(a - b)
            val second = abs(c - d)
            return when {
                first < second -> avg2(a, b)
                second < first -> avg2(c, d)
                else -> avg4(a, b, c, d)
            }
        }
        for (y in 0 until height) for (x in 0 until width) {
            val center = at(x, y)
            val isRed = x % 2 == redX && y % 2 == redY
            val isBlue = x % 2 != redX && y % 2 != redY
            val diagonal = directional(at(x - 1, y - 1), at(x + 1, y + 1), at(x + 1, y - 1), at(x - 1, y + 1))
            val cross = directional(at(x - 1, y), at(x + 1, y), at(x, y - 1), at(x, y + 1))
            val red: Int
            val green: Int
            val blue: Int
            when {
                isRed -> { red = center; green = cross; blue = diagonal }
                isBlue -> { red = diagonal; green = cross; blue = center }
                else -> {
                    green = center
                    if (x % 2 != redX) {
                        red = avg2(at(x - 1, y), at(x + 1, y))
                        blue = avg2(at(x, y - 1), at(x, y + 1))
                    } else {
                        red = avg2(at(x, y - 1), at(x, y + 1))
                        blue = avg2(at(x - 1, y), at(x + 1, y))
                    }
                }
            }
            output[y * width + x] = (0xFF shl 24) or
                (red.coerceIn(0, 255) shl 16) or
                (green.coerceIn(0, 255) shl 8) or
                blue.coerceIn(0, 255)
        }
        return output
    }

    private fun legacyTone(pixels: IntArray): IntArray {
        val lut = IntArray(256) { value ->
            (255f * (value / 255f).toDouble().pow(FitsDisplayStretch.DISPLAY_GAMMA.toDouble())).roundToInt().coerceIn(0, 255)
        }
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val red = (pixel ushr 16) and 0xFF
            val green = (pixel ushr 8) and 0xFF
            val blue = pixel and 0xFF
            val luma = (red * 299 + green * 587 + blue * 114) / 1000
            if (luma == 0) continue
            val scale = lut[luma].toFloat() / luma
            val mappedRed = (red * scale).roundToInt().coerceIn(0, 255)
            val mappedGreen = (green * scale).roundToInt().coerceIn(0, 255)
            val mappedBlue = (blue * scale).roundToInt().coerceIn(0, 255)
            pixels[index] = (0xFF shl 24) or (mappedRed shl 16) or (mappedGreen shl 8) or mappedBlue
        }
        return pixels
    }
}
