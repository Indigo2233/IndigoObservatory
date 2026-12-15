package com.indigo.mobileobservatory.stacking

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.recording.ImagingCancelCheck
import com.indigo.mobileobservatory.recording.ImagingCodecNative
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StackDisplayRustInstrumentedTest {
    private val parameters = doubleArrayOf(
        0.0,
        1.0,
        0.5,
        0.0,
        1.0,
        0.0,
        0.0,
        0.0,
        1.0,
        1.0,
        1.0
    )
    private val flags = intArrayOf(1, 1, 0, 1, 1, 1)

    private fun process(
        source: FloatArray,
        output: FloatArray,
        width: Int,
        channels: Int,
        backgroundCoefficients: DoubleArray = DoubleArray(0),
        backgroundAnchors: DoubleArray = DoubleArray(0),
        backgroundStrength: Double = 0.0,
        cancelled: ImagingCancelCheck = ImagingCancelCheck { false }
    ): DoubleArray = ImagingCodecNative.stackProcessFull(
        source,
        output,
        width,
        1,
        channels,
        parameters,
        flags,
        backgroundCoefficients,
        backgroundAnchors,
        backgroundStrength,
        cancelled
    )

    @Test
    fun monoAndRgbIdentityToneCurveRunThroughRustJni() {
        assertTrue(ImagingCodecNative.available)
        val source = floatArrayOf(0f, 0.25f, 0.5f, 1f)
        for (channels in intArrayOf(1, 3)) {
            val interleaved = FloatArray(source.size * channels) { index ->
                source[index / channels]
            }
            val output = FloatArray(interleaved.size)
            val gains = process(interleaved, output, source.size, channels)
            assertArrayEquals(doubleArrayOf(1.0, 1.0, 1.0), gains, 0.0)
            assertArrayEquals(interleaved, output, 0.0f)
        }
    }

    @Test
    fun backgroundCorrectionUsesSharedPixelCoordinates() {
        val source = floatArrayOf(0.6f, 0.6f, 0.6f, 0.6f)
        val output = FloatArray(source.size)
        process(
            source,
            output,
            source.size,
            1,
            backgroundCoefficients = doubleArrayOf(0.1, 0.2, 0.0, 0.0, 0.0, 0.0),
            backgroundAnchors = doubleArrayOf(0.0),
            backgroundStrength = 1.0
        )
        assertArrayEquals(
            floatArrayOf(0.65f, 0.55f, 0.45f, 0.35f),
            output,
            1e-6f
        )
    }

    @Test
    fun rustFullFrameMatchesPreparedKotlinScalarOracle() {
        val width = 64
        val height = 48
        val source = LinearImage(width, height, 3, FloatArray(width * height * 3) { index ->
            val pixel = index / 3
            val channel = index % 3
            val x = pixel % width
            val y = pixel / width
            val star = 0.35f * kotlin.math.exp(
                -(
                    (x - 31.4) * (x - 31.4) +
                        (y - 22.7) * (y - 22.7)
                    ) / 18.0
            ).toFloat()
            (0.02f + 0.0003f * x + 0.0002f * y + star) *
                when (channel) {
                    0 -> 1.2f
                    1 -> 1.0f
                    else -> 0.8f
                }
        })
        val original = source.pixels.copyOf()
        val settings = StackProcessingParameters(
            sharpening = 0.35,
            localContrast = 0.18,
            autoWhiteBalance = true,
            background = BackgroundParameters(enabled = false)
        )
        val actual = StackPostProcessor.process(source, settings)
        val prepared = StackPostProcessor.prepare(source, settings)
        val expected = FloatArray(source.pixels.size)
        val row = FloatArray(width * 3)
        for (y in 0 until height) {
            prepared.writeRow(y, row)
            row.copyInto(expected, y * width * 3)
        }

        assertArrayEquals(
            prepared.whiteBalanceGains.toDoubleArray(),
            actual.whiteBalanceGains.toDoubleArray(),
            0.0
        )
        assertArrayEquals(expected, actual.image.pixels, 0.0f)
        for (index in expected.indices) {
            assertEquals(
                (expected[index].coerceIn(0f, 1f) * 255f + 0.5f).toInt(),
                (actual.image.pixels[index].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            )
        }
        assertArrayEquals(original, source.pixels, 0.0f)
    }

    @Test
    fun sourceAndOutputMustBeDistinctArrays() {
        val source = floatArrayOf(0f, 0.25f, 0.5f, 1f)
        assertThrows(IllegalArgumentException::class.java) {
            process(source, source, source.size, 1)
        }
    }

    @Test
    fun cancellationDoesNotPublishOutput() {
        val source = FloatArray(32) { 0.1f }
        val output = FloatArray(source.size) { -1f }
        val before = output.copyOf()
        assertThrows(CancellationException::class.java) {
            process(source, output, source.size, 1, cancelled = ImagingCancelCheck { true })
        }
        assertArrayEquals(before, output, 0.0f)
        assertEquals(-1f, output.first())
    }

    @Test
    fun highLevelCancellationPropagatesFromRust() {
        val source = LinearImage(4, 1, 1, FloatArray(4) { 0.1f })
        val error = assertThrows(CancellationException::class.java) {
            StackPostProcessor.process(
                source,
                StackProcessingParameters(background = BackgroundParameters(enabled = false))
            ) { true }
        }
        assertEquals("Processing cancelled", error.message)
    }
}
