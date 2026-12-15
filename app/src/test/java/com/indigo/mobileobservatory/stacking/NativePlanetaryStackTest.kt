package com.indigo.mobileobservatory.stacking

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.concurrent.CancellationException

class NativePlanetaryStackTest {
    private val alignment = PlanetaryAlignment(
        PlanetaryShift(0.0, 0.0, 1.0),
        emptyList(),
        0,
        PlanetaryRegistrationMode.GLOBAL
    )

    @Test
    fun nativeAccumulatorAveragesFramesAndPreservesCoverage() {
        val accumulator = requireNotNull(NativePlanetaryAccumulator.create(4, 3, 1))
        accumulator.use {
            val warp = PlanetaryWarp(4, 3, alignment)
            val frame = LinearImage(4, 3, 1, FloatArray(12) { it.toFloat() })
            repeat(2) {
                accumulator.accumulate(frame, warp, StackCancelCheck { false })
            }
            val output = FloatArray(12)
            val coverage = accumulator.finish(output, StackCancelCheck { false })
            assertArrayEquals(frame.pixels, output, 0f)
            assertEquals(List(12) { 2 }, coverage.toFloatArray().map { it.toInt() })
        }
    }

    @Test
    fun nativeAccumulatorMapsCancellationWithoutMutation() {
        val accumulator = requireNotNull(NativePlanetaryAccumulator.create(4, 3, 1))
        accumulator.use {
            val warp = PlanetaryWarp(4, 3, alignment)
            val frame = LinearImage(4, 3, 1, FloatArray(12) { 1f })
            assertThrows(CancellationException::class.java) {
                accumulator.accumulate(frame, warp, StackCancelCheck { true })
            }
            val output = FloatArray(12) { 9f }
            val coverage = accumulator.finish(output, StackCancelCheck { false })
            assertArrayEquals(FloatArray(12), output, 0f)
            assertEquals(List(12) { 0 }, coverage.toFloatArray().map { it.toInt() })
        }
    }

    @Test
    fun nativeReferenceAveragesAlignedFramesAndHonorsCancellation() {
        val base = LinearImage(4, 3, 1, FloatArray(12) { it.toFloat() })
        val reference = requireNotNull(NativePlanetaryReference.create(base))
        reference.use {
            val warp = PlanetaryWarp(4, 3, alignment)
            reference.accumulate(base, warp, StackCancelCheck { false })
            val output = FloatArray(12)
            reference.finish(output, StackCancelCheck { false })
            assertArrayEquals(base.pixels, output, 0f)
        }

        val cancelled = requireNotNull(NativePlanetaryReference.create(base))
        cancelled.use {
            val warp = PlanetaryWarp(4, 3, alignment)
            assertThrows(CancellationException::class.java) {
                cancelled.accumulate(base, warp, StackCancelCheck { true })
            }
        }
    }

    @Test
    fun nativeWeightedAccumulatorUsesFractionalDenominatorsAndFrameCountCoverage() {
        val frame = LinearImage(4, 3, 1, FloatArray(12) { it.toFloat() })
        val weights = FloatArray(12) { if (it % 3 == 0) 1f else .5f }
        NativePlanetaryAccumulator.createWeighted(4, 3, 1)!!.use { accumulator ->
            val warp = PlanetaryWarp(4, 3, alignment)
            accumulator.accumulateWeighted(frame, warp, weights, StackCancelCheck { false })
            val output = FloatArray(12)
            val coverage = accumulator.finish(output, StackCancelCheck { false })
            assertArrayEquals(frame.pixels, output, 0f)
            assertEquals(List(12) { 1 }, coverage.toFloatArray().map { it.toInt() })
        }
    }

    @Test
    fun nativePointSelectorKeepsRankedTopKPerPoint() {
        val points = listOf(PlanetaryAlignmentPoint(16.0, 16.0, 8))
        val selector = requireNotNull(NativePlanetaryPointSelector.create(32, 32, 2, points))
        selector.use {
            val frame = LinearImage(32, 32, 1, FloatArray(32 * 32) { index ->
                val x = index % 32
                val y = index / 32
                (.1 + .2 * ((x * 17 + y * 13) % 29) / 29.0).toFloat()
            })
            selector.add(frame.pixels, 10, 1, PlanetaryShift(0.0, 0.0, 1.0), StackCancelCheck { false })
            selector.add(frame.pixels, 11, 3, PlanetaryShift(0.0, 0.0, 1.0), StackCancelCheck { false })
            selector.add(frame.pixels, 12, 2, PlanetaryShift(0.0, 0.0, 1.0), StackCancelCheck { false })
            assertArrayEquals(longArrayOf(11, 12), selector.selectedFrames())
            assertArrayEquals(intArrayOf(0), selector.pointsFor(11))
            assertArrayEquals(intArrayOf(0), selector.pointsFor(12))
            assertArrayEquals(intArrayOf(), selector.pointsFor(10))
        }
    }

    @Test
    fun nativeRegistrationCreationMapsCancellationToThePublicContract() {
        val image = LinearImage(32, 24, 1, FloatArray(32 * 24) { it.toFloat() })
        assertThrows(CancellationException::class.java) {
            PlanetaryRegistration(
                image,
                PixelRoi(0, 0, image.width, image.height),
                PlanetaryOptions(maxAlignmentPoints = 8),
                checkCancelled = { throw CancellationException("test") }
            )
        }
    }

    @Test
    fun nativeRgbAccumulationMatchesKotlinOracleWithNonFiniteSamples() {
        val width = 32
        val height = 24
        val point = { x: Double, y: Double ->
            PlanetaryAlignmentPoint(x, y, 6)
        }
        val localAlignment = PlanetaryAlignment(
            PlanetaryShift(1.375, -.75, .96),
            listOf(
                PlanetaryLocalShift(point(8.0, 8.0), PlanetaryShift(1.8, -.4, .91)),
                PlanetaryLocalShift(point(22.0, 10.0), PlanetaryShift(.7, -1.1, .93)),
                PlanetaryLocalShift(point(15.0, 18.0), PlanetaryShift(2.0, .5, .89))
            ),
            3,
            PlanetaryRegistrationMode.MULTIPOINT
        )
        val warp = PlanetaryWarp(width, height, localAlignment)
        val frame = LinearImage(width, height, 3, FloatArray(width * height * 3) { index ->
            val channel = index % 3
            val pixel = index / 3
            (pixel % width) * .005f + (pixel / width) * .003f + channel * .007f
        })
        frame.pixels[(12 * width + 16) * 3 + 2] = Float.NaN

        val expectedSums = DoubleArray(frame.pixels.size)
        val expectedWeights = CoverageBuffer(ShortArray(width * height))
        referenceAccumulate(frame, expectedSums, expectedWeights, warp)
        val expectedOutput = FloatArray(frame.pixels.size) { index ->
            val pixel = index / 3
            if (expectedWeights[pixel] > 0) (expectedSums[index] / expectedWeights[pixel]).toFloat() else 0f
        }

        NativePlanetaryAccumulator.create(width, height, 3)!!.use { accumulator ->
            accumulator.accumulate(frame, warp, StackCancelCheck { false })
            val output = FloatArray(frame.pixels.size)
            val coverage = accumulator.finish(output, StackCancelCheck { false })
            assertArrayEquals(expectedOutput, output, 0f)
            assertArrayEquals(
                IntArray(width * height) { expectedWeights[it] },
                coverage.toFloatArray().map { it.toInt() }.toIntArray()
            )
        }
    }

    private fun referenceAccumulate(
        image: LinearImage,
        sums: DoubleArray,
        weights: CoverageBuffer,
        warp: PlanetaryWarp
    ) {
        val width = image.width
        val height = image.height
        val channels = image.channels
        for (y in 0 until height) for (x in 0 until width) {
            val sx = x + warp.offset(warp.dx, x, y)
            val sy = y + warp.offset(warp.dy, x, y)
            if (sx < 0 || sy < 0 || sx > width - 1 || sy > height - 1) continue
            val ix = sx.toInt()
            val iy = sy.toInt()
            val nx = minOf(width - 1, ix + 1)
            val ny = minOf(height - 1, iy + 1)
            val fx = sx - ix
            val fy = sy - iy
            val a = (iy * width + ix) * channels
            val b = (iy * width + nx) * channels
            val c = (ny * width + ix) * channels
            val d = (ny * width + nx) * channels
            var finite = true
            for (channel in 0 until channels) {
                if (!image.pixels[a + channel].isFinite() ||
                    !image.pixels[b + channel].isFinite() ||
                    !image.pixels[c + channel].isFinite() ||
                    !image.pixels[d + channel].isFinite()
                ) {
                    finite = false
                    break
                }
            }
            if (!finite) continue
            val pixel = y * width + x
            for (channel in 0 until channels) {
                sums[pixel * channels + channel] +=
                    (image.pixels[a + channel] * (1 - fx) + image.pixels[b + channel] * fx) * (1 - fy) +
                    (image.pixels[c + channel] * (1 - fx) + image.pixels[d + channel] * fx) * fy
            }
            weights.increment(pixel)
        }
    }
}
