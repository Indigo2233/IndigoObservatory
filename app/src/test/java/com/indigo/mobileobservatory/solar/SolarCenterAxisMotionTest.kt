package com.indigo.mobileobservatory.solar

import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.SolarSweepFailure
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SolarCenterAxisMotionTest {
    private data class Pulse(val direction: MountDirection, val durationMs: Int, val movedArcsec: Double)

    private class SimulatedAxis(
        private val arcsecPerMs: Double,
        private val startupMs: Int = 0,
        private val backlashArcsec: Double = 0.0,
        private val elapsedOverheadMs: Int = 8
    ) {
        var point = SolarPoint(0.0, 0.0)
        val pulses = mutableListOf<Pulse>()
        val diagnostics = mutableListOf<String>()
        private var previousDirection: MountDirection? = null
        private var backlashRemaining = 0.0

        private suspend fun read() = point

        private suspend fun pulse(direction: MountDirection, durationMs: Int): Long {
            val activeMs = max(0, durationMs - startupMs)
            var travel = arcsecPerMs * activeMs
            if (previousDirection != null && previousDirection != direction) backlashRemaining = backlashArcsec
            previousDirection = direction
            if (backlashRemaining > 0) {
                val consumed = min(backlashRemaining, travel.coerceAtLeast(0.0))
                backlashRemaining -= consumed
                travel -= consumed
            }
            val moved = when (direction) {
                MountDirection.WEST -> travel
                MountDirection.EAST -> -travel
                MountDirection.NORTH -> travel
                MountDirection.SOUTH -> -travel
            }
            point = when (direction) {
                MountDirection.WEST, MountDirection.EAST -> point.copy(west = point.west + moved)
                MountDirection.NORTH, MountDirection.SOUTH -> point.copy(north = point.north + moved)
            }
            pulses += Pulse(direction, durationMs, moved)
            return durationMs.toLong() + elapsedOverheadMs
        }

        val motion = SolarCenterAxisMotion(
            read = ::read,
            pulse = ::pulse,
            awaitStopped = {},
            onDiagnostic = { diagnostics.add(it) }
        )
    }

    @Test fun slowRaRateWithStartupDelayConvergesWithoutReversals() = runTest {
        val mount = SimulatedAxis(arcsecPerMs = 0.24, startupMs = 30)
        mount.motion.move(MountDirection.EAST, 240.0)
        assertTrue(kotlin.math.abs(mount.point.west + 240.0) <= 12.0)
        assertTrue(mount.pulses.all { it.direction == MountDirection.EAST })
        assertTrue(mount.pulses.size <= 4)
        assertTrue(mount.diagnostics.any { "axis=RA" in it && "movedArcsec=" in it })
    }

    @Test fun reversalOnFastMountAbsorbsBacklashAndStillConverges() = runTest {
        val mount = SimulatedAxis(arcsecPerMs = 0.50, startupMs = 20, backlashArcsec = 10.0)
        mount.motion.move(MountDirection.WEST, 240.0)
        assertTrue(kotlin.math.abs(mount.point.west - 240.0) <= 12.0)
        assertTrue(mount.pulses.any { it.direction == MountDirection.WEST })
        assertTrue(mount.pulses.any { it.direction == MountDirection.EAST })
        assertTrue(mount.pulses.size <= 5)
    }

    @Test fun stalledShortPulseRaisesMinimumDurationInsteadOfFailing() = runTest {
        val mount = SimulatedAxis(arcsecPerMs = 0.24, startupMs = 70)
        mount.motion.move(MountDirection.WEST, 13.0)
        assertEquals(2, mount.pulses.size)
        assertEquals(60, mount.pulses[0].durationMs)
        assertEquals(120, mount.pulses[1].durationMs)
        assertTrue(kotlin.math.abs(mount.point.west - 13.0) <= 12.0)
        assertTrue(mount.diagnostics.any { "stalled=1" in it })
    }

    @Test fun stationaryMountFailsAfterThreeAdaptivePulses() = runTest {
        val mount = SimulatedAxis(arcsecPerMs = 0.0)
        val failure = runCatching { mount.motion.move(MountDirection.WEST, 240.0) }.exceptionOrNull() as SolarSweepFailure
        assertEquals(R.string.solar_center_no_motion, failure.messageRes)
        assertEquals(3, mount.pulses.size)
        assertTrue(mount.pulses.zipWithNext().all { (first, second) -> second.durationMs >= first.durationMs })
        assertTrue(mount.diagnostics.any { "reason=no_motion" in it })
    }

    @Test fun reversedFeedbackStopsAfterOnePulse() = runTest {
        val mount = SimulatedAxis(arcsecPerMs = -0.24)
        val failure = runCatching { mount.motion.move(MountDirection.WEST, 240.0) }.exceptionOrNull() as SolarSweepFailure
        assertEquals(R.string.solar_center_no_motion, failure.messageRes)
        assertEquals(1, mount.pulses.size)
        assertTrue(mount.diagnostics.any { "reason=wrong_direction" in it })
    }

    @Test fun declinationUsesNorthSouthAxisAndConverges() = runTest {
        val mount = SimulatedAxis(arcsecPerMs = 0.24, startupMs = 20)
        mount.motion.move(MountDirection.NORTH, 45.0)
        assertTrue(kotlin.math.abs(mount.point.north - 45.0) <= 12.0)
        assertEquals(0.0, mount.point.west, 0.0)
        assertTrue(mount.pulses.all { it.direction == MountDirection.NORTH })
        assertTrue(mount.diagnostics.any { "axis=DEC" in it })
    }

    @Test fun centerSearchConvergesThroughTheAxisController() = runTest {
        val mount = SimulatedAxis(arcsecPerMs = 0.24, startupMs = 30)
        var centeredDeclination = false
        findSolarCenter(
            read = { mount.point },
            move = mount.motion::move,
            sample = {
                val x = (mount.point.west - 460.0) / 960.0
                val center = 999.5 + (mount.point.north - 130.0) * 0.8
                val half = 700.0 * kotlin.math.sqrt((1.0 - x * x).coerceAtLeast(0.0))
                val chord = if (half < 8.0) SolarSlitSample(null, null, SolarSlitIssue.LOW_SIGNAL)
                    else SolarSlitSample(center - half, center + half, null)
                chord to 2_000
            },
            onDeclination = { centeredDeclination = true }
        )
        assertTrue(centeredDeclination)
        assertTrue(kotlin.math.abs(mount.point.west - 460.0) <= 30.0)
        assertTrue(kotlin.math.abs(mount.point.north - 130.0) <= 13.0)
        assertTrue(mount.pulses.all { it.durationMs in 60..1_600 })
    }
}
