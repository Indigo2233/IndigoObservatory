package com.indigo.mobileobservatory.solar

import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.SolarSweepFailure
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertNull

class SolarCenterSearchTest {
    private fun lit(center: Double = 999.5, halfWidth: Double = 700.0) =
        SolarSlitSample(center - halfWidth, center + halfWidth, null) to 2_000

    private val unstable = SolarSlitSample(null, null, SolarSlitIssue.UNSTABLE) to 2_000
    private val low = SolarSlitSample(null, null, SolarSlitIssue.LOW_SIGNAL) to 2_000

    @Test fun transientUnstableOrLowFramesAreResampled() = runTest {
        val frames = ArrayDeque(listOf(lit(), unstable, lit(), low, lit(center = 999.8), lit(center = 999.8)))
        var calls = 0
        val result = stableSolarChord { frames.removeFirst().also { calls++ } }
        assertEquals(6, calls)
        assertEquals(999.8, result.first.center!!, 0.0)
    }

    @Test fun oneLowFrameDoesNotTurnALitChordDark() = runTest {
        val frames = ArrayDeque(listOf(lit(), low, lit(center = 999.4), lit(center = 999.4)))
        val result = stableSolarChord { frames.removeFirst() }
        assertNull(result.first.issue)
        assertTrue(result.first.center != null)
    }

    @Test fun twoConsecutiveLowFramesIdentifyADarkChord() = runTest {
        var calls = 0
        val result = stableSolarChord { calls++; low }
        assertEquals(SolarSlitIssue.LOW_SIGNAL, result.first.issue)
        assertEquals(2, calls)
    }

    @Test fun inconsistentOrPersistentlyUnstableFramesHaveABoundedRetry() = runTest {
        val drifting = ArrayDeque(listOf(lit(center = 1_000.0), lit(center = 1_020.0), lit(center = 1_020.2)))
        var calls = 0
        val result = stableSolarChord { drifting.removeFirst().also { calls++ } }
        assertEquals(3, calls)
        assertEquals(1_020.2, result.first.center!!, 0.0)

        var unstableCalls = 0
        val failure = runCatching { stableSolarChord { unstableCalls++; unstable } }.exceptionOrNull() as SolarSweepFailure
        assertEquals(R.string.solar_center_unstable, failure.messageRes)
        assertEquals(8, unstableCalls)
    }

    @Test fun clippedSpectrumStillFailsWithoutRetrying() = runTest {
        var calls = 0
        val clipped = SolarSlitSample(null, null, SolarSlitIssue.CLIPPED) to 2_000
        val failure = runCatching { stableSolarChord { calls++; clipped } }.exceptionOrNull() as SolarSweepFailure
        assertEquals(R.string.solar_center_clipped, failure.messageRes)
        assertEquals(1, calls)
    }

    @Test fun findsTheLongestChordAndCentersDeclinationInBothOpticalOrientations() = runTest {
        for (orientation in listOf(-1, 1)) {
            var position = SolarPoint(0.0, 0.0)
            var centeredDeclination = false
            findSolarCenter(read = { position }, move = { direction, distance ->
                position = when (direction) {
                    MountDirection.WEST -> position.copy(west = position.west + distance)
                    MountDirection.EAST -> position.copy(west = position.west - distance)
                    MountDirection.NORTH -> position.copy(north = position.north + distance)
                    MountDirection.SOUTH -> position.copy(north = position.north - distance)
                }
            }, sample = {
                val x = (position.west - 460.0) / 960.0
                val center = 999.5 + (position.north - 130.0) * orientation * 0.8
                val half = 700 * sqrt((1 - x * x).coerceAtLeast(0.0))
                val chord = if (half < 8) SolarSlitSample(null, null, SolarSlitIssue.LOW_SIGNAL)
                    else SolarSlitSample(center - half, center + half, null)
                chord to 2_000
            }, onDeclination = { centeredDeclination = true })
            assertTrue(centeredDeclination)
            assertTrue(abs(position.west - 460.0) <= 30)
            assertTrue(abs(position.north - 130.0) <= 13)
        }
    }

    @Test fun blankPreviewIssuesNoMovement() = runTest {
        val failure = runCatching {
            findSolarCenter({ SolarPoint(0.0, 0.0) }, { _, _ -> error("Unexpected move") },
                { SolarSlitSample(null, null, SolarSlitIssue.LOW_SIGNAL) to 2_000 }, {})
        }.exceptionOrNull() as SolarSweepFailure
        assertEquals(R.string.solar_center_no_signal, failure.messageRes)
    }
}
