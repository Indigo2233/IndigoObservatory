package com.indigo.mobileobservatory.stacking

import java.util.concurrent.CancellationException
import kotlin.math.exp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanetaryRegistrationInstrumentedTest {
    @Test fun packagedRustRegistrationAlignsAShiftedRgbFrame() {
        val width = 96
        val height = 80
        val reference = planet(width, height, 48.0, 40.0)
        val shifted = LinearImage(width, height, 3, FloatArray(reference.pixels.size) { index ->
            val pixel = index / 3
            val channel = index % 3
            val x = (pixel % width + 2).coerceAtMost(width - 1)
            val y = (pixel / width - 1).coerceAtLeast(0)
            reference.pixels[(y * width + x) * 3 + channel]
        })
        val options = PlanetaryOptions(
            localAlignment = true,
            alignmentPatchSize = 16,
            maxAlignmentPoints = 16,
            maxGlobalShift = 8,
            maxLocalShift = 3
        )
        PlanetaryRegistration(reference, PixelRoi(12, 10, width - 24, height - 20), options).use { registration ->
            val alignment = registration.align(shifted)
            assertEquals(PlanetaryRejection.NONE, alignment.rejection)
            assertTrue("global=${alignment.global}", alignment.global.correlation > .75)
            assertTrue("dx=${alignment.global.dx}", alignment.global.dx in -2.6..-1.4)
            assertTrue("dy=${alignment.global.dy}", alignment.global.dy in .4..1.6)
            assertTrue(registration.points.isNotEmpty())
        }
    }

    @Test fun packagedRustReferenceWeightedAccumulatorAndPointSelectorUseTheExpectedJniSurface() {
        val width = 32
        val height = 24
        val base = LinearImage(width, height, 1, FloatArray(width * height) { (it % 97) / 97f })
        NativePlanetaryReference.create(base)!!.use { reference ->
            val alignment = PlanetaryAlignment(
                PlanetaryShift(0.0, 0.0, 1.0),
                emptyList(),
                0,
                PlanetaryRegistrationMode.GLOBAL
            )
            reference.accumulate(base, PlanetaryWarp(width, height, alignment), StackCancelCheck { false })
            val output = FloatArray(base.pixels.size)
            reference.finish(output, StackCancelCheck { false })
            assertArrayEquals(base.pixels, output, 0f)
        }

        NativePlanetaryAccumulator.createWeighted(width, height, 1)!!.use { accumulator ->
            val alignment = PlanetaryAlignment(
                PlanetaryShift(0.0, 0.0, 1.0),
                emptyList(),
                0,
                PlanetaryRegistrationMode.GLOBAL
            )
            val weights = FloatArray(width * height) { if (it % 2 == 0) 1f else .5f }
            accumulator.accumulateWeighted(
                base,
                PlanetaryWarp(width, height, alignment),
                weights,
                StackCancelCheck { false }
            )
            val output = FloatArray(base.pixels.size)
            accumulator.finish(output, StackCancelCheck { false })
            assertArrayEquals(base.pixels, output, 0f)
        }

        NativePlanetaryPointSelector.create(
            width,
            height,
            1,
            listOf(PlanetaryAlignmentPoint(16.0, 12.0, 6))
        )!!.use { selector ->
            selector.add(base.pixels, 10, 4, PlanetaryShift(0.0, 0.0, 1.0), StackCancelCheck { false })
            selector.add(base.pixels, 11, 7, PlanetaryShift(0.0, 0.0, 1.0), StackCancelCheck { false })
            assertArrayEquals(longArrayOf(11), selector.selectedFrames())
        }

        NativePlanetaryReference.create(base)!!.use { reference ->
            val alignment = PlanetaryAlignment(
                PlanetaryShift(0.0, 0.0, 1.0),
                emptyList(),
                0,
                PlanetaryRegistrationMode.GLOBAL
            )
            assertThrows(CancellationException::class.java) {
                reference.accumulate(
                    base,
                    PlanetaryWarp(width, height, alignment),
                    StackCancelCheck { true }
                )
            }
        }

        assertThrows(CancellationException::class.java) {
            PlanetaryRegistration(
                base,
                PixelRoi(0, 0, width, height),
                PlanetaryOptions(maxAlignmentPoints = 8),
                checkCancelled = { throw CancellationException("test") }
            )
        }
    }

    private fun planet(width: Int, height: Int, centerX: Double, centerY: Double): LinearImage {
        val pixels = FloatArray(width * height * 3)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val dx = x - centerX
                val dy = y - centerY
                val disk = if (dx * dx + dy * dy < 24.0 * 24.0) 1.0 else 0.0
                val texture = .2 + .18 * exp(-(dx * dx + dy * dy) / 160.0) +
                    .03 * kotlin.math.sin(x * .37) * kotlin.math.cos(y * .29)
                val value = (.01 + disk * texture).toFloat()
                val offset = (y * width + x) * 3
                pixels[offset] = value * 1.08f
                pixels[offset + 1] = value
                pixels[offset + 2] = value * .84f
            }
        }
        return LinearImage(width, height, 3, pixels)
    }
}
