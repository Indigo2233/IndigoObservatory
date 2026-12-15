package com.indigo.mobileobservatory.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertArrayEquals
import kotlin.math.abs
import org.junit.Test

class BayerDemosaicTest {
    @Test
    fun `all Bayer patterns preserve a flat color field`() {
        val patterns = listOf("RGGB", "GRBG", "GBRG", "BGGR")
        for (pattern in patterns) {
            val raw = IntArray(8 * 8)
            val rX = if (pattern == "RGGB" || pattern == "GBRG") 0 else 1
            val rY = if (pattern == "RGGB" || pattern == "GRBG") 0 else 1
            for (y in 0 until 8) for (x in 0 until 8) {
                raw[y * 8 + x] = when {
                    x % 2 == rX && y % 2 == rY -> 200
                    x % 2 != rX && y % 2 != rY -> 50
                    else -> 100
                }
            }
            val out = BayerDemosaic.demosaic8(raw, 8, 8, pattern, BayerDemosaic.Mode.DIRECTIONAL)
            for ((index, p) in out.withIndex()) {
                assertEquals("$pattern index=$index", 255, p ushr 24)
                assertEquals("$pattern index=$index", 200, (p ushr 16) and 0xFF)
                assertEquals("$pattern index=$index", 100, (p ushr 8) and 0xFF)
                assertEquals("$pattern index=$index", 50, p and 0xFF)
            }
        }
    }

    @Test
    fun `bilinear and directional return complete images`() {
        val raw = IntArray(4 * 4) { it * 7 }
        val bilinear = BayerDemosaic.demosaic8(raw, 4, 4, "RGGB", BayerDemosaic.Mode.BILINEAR)
        val directional = BayerDemosaic.demosaic8(raw, 4, 4, "RGGB", BayerDemosaic.Mode.DIRECTIONAL)
        assertEquals(16, bilinear.size)
        assertEquals(16, directional.size)
        assertTrue(bilinear.all { (it ushr 24) == 255 })
        assertTrue(directional.all { (it ushr 24) == 255 })
    }

    @Test
    fun `caller supplied output buffer is reused`() {
        val raw = IntArray(16) { 128 }
        val output = IntArray(16)

        val result = BayerDemosaic.demosaic8(
            raw, 4, 4, "RGGB", BayerDemosaic.Mode.BILINEAR, output
        )

        assertSame(output, result)
        assertTrue(output.all { it == 0xFF808080.toInt() })
    }

    @Test
    fun `native output matches independent scalar oracle for odd dimensions`() {
        val width = 7
        val height = 5
        val raw = IntArray(width * height) { index ->
            (index * 73 + (index / width) * 19 + (index % width) * 31) and 255
        }
        for (pattern in listOf("RGGB", "GRBG", "GBRG", "BGGR")) {
            for (mode in BayerDemosaic.Mode.entries) {
                assertArrayEquals(
                    "$pattern $mode",
                    oracle(raw, width, height, pattern, mode),
                    BayerDemosaic.demosaic8(raw, width, height, pattern, mode)
                )
            }
        }
    }

    private fun oracle(raw: IntArray, width: Int, height: Int, pattern: String, mode: BayerDemosaic.Mode): IntArray {
        val output = IntArray(width * height)
        val redX: Int
        val redY: Int
        when (pattern) {
            "RGGB" -> { redX = 0; redY = 0 }
            "GRBG" -> { redX = 1; redY = 0 }
            "GBRG" -> { redX = 0; redY = 1 }
            else -> { redX = 1; redY = 1 }
        }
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
        fun pair(a: Int, b: Int, c: Int, d: Int) = if (mode == BayerDemosaic.Mode.BILINEAR) avg4(a, b, c, d) else directional(a, b, c, d)
        for (y in 0 until height) for (x in 0 until width) {
            val center = at(x, y)
            val isRed = x % 2 == redX && y % 2 == redY
            val isBlue = x % 2 != redX && y % 2 != redY
            val northwest = at(x - 1, y - 1)
            val northeast = at(x + 1, y - 1)
            val southwest = at(x - 1, y + 1)
            val southeast = at(x + 1, y + 1)
            val diagonal = if (mode == BayerDemosaic.Mode.BILINEAR) {
                avg4(northwest, northeast, southwest, southeast)
            } else {
                directional(northwest, southeast, northeast, southwest)
            }
            val cross = pair(at(x - 1, y), at(x + 1, y), at(x, y - 1), at(x, y + 1))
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
}
