package com.indigo.mobileobservatory.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/** Recorded numerical baselines for the migrated Rust focus meter and preview conversion. */
class FocusMeterRustParityTest {
    private fun frame(width: Int, height: Int, value: (Int, Int) -> Double): FrameData =
        FrameData(
            ByteArray(width * height) { index ->
                value(index % width, index / width).roundToInt().coerceIn(0, 255).toByte()
            },
            width, height, PixelFormat.MONO8, 1, 0
        )

    @Test
    fun hfdAndBrightnessMatchRecordedFocusBaselines() {
        val region = Roi(48, 18, 40, 50)
        val meter = FocusMeter()
        try {
            for ((sigma, expectedHfd, expectedPeak) in listOf(
                Triple(2.0, 4.7708335, 60.000004),
                Triple(4.0, 9.145, 17.254902)
            )) {
                val data = frame(96, 96) { x, y ->
                    val flux = 620.0 / (sigma * sigma) *
                        exp(-((x - 64.3).pow(2) + (y - 42.4).pow(2)) / (2.0 * sigma * sigma))
                    val other = 248.0 * exp(-((x - 18.0).pow(2) + (y - 40.0).pow(2)) /
                        (2.0 * 1.9 * 1.9))
                    6.0 + flux + other
                }
                val reading = meter.measure(data, null, region, FocusTarget.STAR)
                assertNull(reading.issue)
                assertEquals(expectedHfd, reading.detail!!.toDouble(), 0.03)
                assertEquals(expectedPeak, reading.brightnessPercent!!.toDouble(), 0.05)
            }
        } finally {
            meter.release()
        }
    }

    @Test
    fun previewLuma16MatchesRecordedChannelBaseline() {
        val bytes = FocusMeterNative.previewLuma16(
            intArrayOf(0x00FF0000, 0x0000FF00, 0x000000FF, 0x00FFFFFF), 4, 1
        )
        assertNotNull(bytes)
        fun value(index: Int): Int = (bytes!![index * 2].toInt() and 0xff) or
            ((bytes!![index * 2 + 1].toInt() and 0xff) shl 8)
        assertEquals(19_372, value(0))
        assertEquals(37_980, value(1))
        assertEquals(7_137, value(2))
        assertEquals(65_000, value(3))
    }

    @Test
    fun nativeFocusMeterRejectsInvalidInputWithoutFallback() {
        val result = DoubleArray(4)
        assertEquals(
            -1,
            FocusMeterNative.measure(FloatArray(3), result, 2, 2, 1, false, 8, 0)
        )
        assertEquals(
            -1,
            FocusMeterNative.measure(FloatArray(144), result, 12, 12, 1, false, 8, 2)
        )
    }
}
