package com.indigo.mobileobservatory.stacking

import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundRustParityTest {
    @Test
    fun directStreamingSamplesMatchLinearImageModel() {
        for (channels in listOf(1, 3)) {
            val image = image(channels)
            val direct = object : LinearSamples {
                override val width get() = image.width
                override val height get() = image.height
                override val channels get() = image.channels
                override val storageBytes get() = image.storageBytes
                override fun sample(index: Int) = image.sample(index)
                override fun allFinite() = image.allFinite()
            }
            val parameters = BackgroundParameters(gridSize = 8)
            val expected = BackgroundGradient.estimate(image, parameters)
            val actual = BackgroundGradient.estimate(direct, parameters)
            assertEquals(expected, actual)
        }
    }

    @Test
    fun rustModelMatchesLegacyKotlinOracleFieldByField() {
        val manual = BackgroundParameters(
            mode = BackgroundMode.MANUAL,
            samplePoints = (0..3).flatMap { y ->
                (0..3).map { x -> BackgroundSamplePoint(.12 + x * .25, .12 + y * .25) }
            }
        )
        val recipes = listOf(
            BackgroundParameters(enabled = false),
            BackgroundParameters(),
            manual,
            BackgroundParameters(gridSize = 6, strength = .35),
            BackgroundParameters(strength = .8, targetMasks = listOf(TargetMask(.3, .2, .7, .8)))
        )
        for (channels in listOf(1, 3)) {
            val image = image(channels)
            for (parameters in recipes) {
                val expected = LegacyBackgroundGradient.estimate(image, parameters)
                val actual = BackgroundGradient.estimate(image, parameters)
                assertEquals("applied", expected.applied, actual.applied)
                assertEquals("reason", expected.reason, actual.reason)
                assertEquals("grid", expected.gridSize, actual.gridSize)
                assertEquals("samples", expected.acceptedSamples, actual.acceptedSamples)
                assertEquals("before", expected.before, actual.before)
                assertEquals("coefficients", expected.coefficients, actual.coefficients)
                assertEquals("anchors", expected.channelAnchors, actual.channelAnchors)
                assertEquals("after median", expected.after.median, actual.after.median, 0.0)
                assertEquals("after spread", expected.after.gridSpread, actual.after.gridSpread, 0.0)
                assertEquals("after noise", expected.after.noise, actual.after.noise, 5e-9)
                assertEquals("method", expected.method, actual.method)
            }
        }
    }

    private fun image(channels: Int): LinearImage {
        val width = 160
        val height = 128
        return LinearImage(width, height, channels, FloatArray(width * height * channels) { index ->
            val x = (index / channels) % width
            val y = (index / channels) / width
            val channel = index % channels
            (.04 + .0002 * x + .00015 * y + .01 * channel +
                .0006 * sin(x * 1.5 + y * .7) +
                .35 * exp(-((x - 78.3).pow(2) + (y - 60.7).pow(2)) / 32)).toFloat()
        })
    }
}
