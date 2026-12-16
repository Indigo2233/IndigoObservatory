package com.indigo.mobileobservatory.stacking

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeDrizzleStackAccumulatorTest {
    @Test
    fun identityFramesAccumulateAndTrackCoverage() {
        val reference = image(8, 8, 0.1f)
        val accumulator = requireNotNull(NativeDrizzleStackAccumulator.create(
            reference,
            DwtFrameMetrics(noise = .001, fwhm = 2.5, flux = 10.0, hasFlux = true)
        ))
        accumulator.use {
            val rejected = it.accumulate(
                reference,
                RigidTransform(),
                DeepSkyConfig(warmupSamples = 2),
                DwtFrameMetrics(noise = .001, fwhm = 2.5, flux = 10.0, hasFlux = true),
                StackCancelCheck { false }
            )
            assertEquals(0, rejected)
            val result = it.finish(releaseVariance = true)
            assertArrayEquals(FloatArray(64) { .1f }, result.pixels, 1e-6f)
            assertTrue((0 until result.coverage.size).all { result.coverage.count(it) == 1 })
        }
    }

    @Test
    fun transientOutlierIsRejectedAfterWarmup() {
        val reference = image(8, 8, 0.1f)
        val metrics = DwtFrameMetrics(noise = .001, fwhm = 2.5, flux = 10.0, hasFlux = true)
        val accumulator = requireNotNull(NativeDrizzleStackAccumulator.create(reference, metrics))
        accumulator.use { stack ->
            repeat(3) {
                assertEquals(0, stack.accumulate(
                    reference,
                    RigidTransform(),
                    DeepSkyConfig(warmupSamples = 2),
                    metrics,
                    StackCancelCheck { false }
                ))
            }
            val outlier = reference.deepCopy()
            outlier.pixels[27] = 100f
            assertEquals(1, stack.accumulate(
                outlier,
                RigidTransform(),
                DeepSkyConfig(warmupSamples = 2),
                metrics,
                StackCancelCheck { false }
            ))
            val result = stack.finish(releaseVariance = true)
            assertEquals(.1f, result.pixels[27], 1e-6f)
            assertEquals(3, result.coverage.count(27))
        }
    }

    private fun image(width: Int, height: Int, value: Float) =
        LinearImage(width, height, 1, FloatArray(width * height) { value })
}
