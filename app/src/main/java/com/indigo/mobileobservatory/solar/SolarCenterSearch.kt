package com.indigo.mobileobservatory.solar

import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.SolarSweepFailure
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlinx.coroutines.delay

private const val SOLAR_CHORD_MAX_SAMPLES = 8
private const val SOLAR_CENTER_AXIS_ATTEMPTS = 12
private const val SOLAR_CENTER_AXIS_TOLERANCE = 12.0
private const val SOLAR_CENTER_PULSE_MIN_MS = 60
private const val SOLAR_CENTER_PULSE_MAX_MS = 1_600
private const val SOLAR_CENTER_NOMINAL_ARCSEC_PER_MS = 0.35
private const val SOLAR_CENTER_MOTION_GAIN = 0.85
private const val SOLAR_CENTER_MIN_PROGRESS = 3.0
private const val SOLAR_CENTER_MAX_STALLS = 3

private fun chordMatches(first: Pair<SolarSlitSample, Int>, second: Pair<SolarSlitSample, Int>): Boolean {
    if (first.second != second.second) return false
    val firstCenter = first.first.center ?: return false
    val secondCenter = second.first.center ?: return false
    val firstWidth = first.first.right!! - first.first.left!!
    val secondWidth = second.first.right!! - second.first.left!!
    return abs(firstCenter - secondCenter) <= 12 && abs(firstWidth - secondWidth) <= maxOf(12.0, firstWidth * 0.08)
}

/**
 * Requires two consecutive consistent frames. Transient detector failures are resampled; low-signal pairs remain
 * distinct from lit frames so limb searches can still identify the boundary of the disk.
 */
internal suspend fun stableSolarChord(
    sample: suspend () -> Pair<SolarSlitSample, Int>
): Pair<SolarSlitSample, Int> {
    var previous: Pair<SolarSlitSample, Int>? = null
    repeat(SOLAR_CHORD_MAX_SAMPLES) {
        val current = sample()
        val issue = current.first.issue
        val prior = previous
        if (issue == SolarSlitIssue.CLIPPED) throw SolarSweepFailure(R.string.solar_center_clipped)
        if (issue == null && prior != null && prior.first.issue == null) {
            if (chordMatches(prior, current)) return current
            previous = current
            return@repeat
        }
        if (issue == SolarSlitIssue.LOW_SIGNAL && prior != null && prior.first.issue == SolarSlitIssue.LOW_SIGNAL &&
            prior.second == current.second) return current
        if (issue == null || issue == SolarSlitIssue.LOW_SIGNAL) {
            previous = current
            return@repeat
        }
        // An isolated unstable or undersampled frame is discarded; the next pair must agree on its own.
        previous = null
    }
    throw SolarSweepFailure(R.string.solar_center_unstable)
}

/** Coordinates are relative to the starting mount position, in arcseconds. */
internal suspend fun findSolarCenter(
    read: suspend () -> SolarPoint,
    move: suspend (MountDirection, Double) -> Unit,
    sample: suspend () -> Pair<SolarSlitSample, Int>,
    onDeclination: () -> Unit
) {
    suspend fun chord(): Pair<SolarSlitSample, Int> = stableSolarChord(sample)

    suspend fun moveWestTo(target: Double) {
        val displacement = target - read().west
        if (abs(displacement) > 12) move(if (displacement > 0) MountDirection.WEST else MountDirection.EAST, abs(displacement))
    }

    // Begin with a visible spectrum, so a dark frame during the bounded search can identify a limb.
    val initial = chord().first
    if (initial.center == null) throw SolarSweepFailure(R.string.solar_center_no_signal)
    var widest = initial.right!! - initial.left!!
    suspend fun limb(sign: Int): Double {
        var lit = read().west
        for (step in 1..10) {
            moveWestTo(sign * step * 240.0)
            var position = read().west
            val observed = chord().first
            if (observed.center != null) {
                widest = maxOf(widest, observed.right!! - observed.left!!)
                lit = position
                continue
            }
            var dark = position
            moveWestTo((position + sign * 90.0).coerceIn(-2_500.0, 2_500.0))
            if (chord().first.center != null) throw SolarSweepFailure(R.string.solar_center_unstable)
            repeat(3) {
                moveWestTo((lit + dark) / 2)
                position = read().west
                val refined = chord().first
                if (refined.center == null) dark = position else {
                    lit = position
                    widest = maxOf(widest, refined.right!! - refined.left!!)
                }
            }
            return (lit + dark) / 2
        }
        throw SolarSweepFailure(R.string.solar_center_limb_missing)
    }
    val east = limb(-1)
    moveWestTo(0.0)
    if (chord().first.center == null) throw SolarSweepFailure(R.string.solar_center_unstable)
    val west = limb(1)
    if (west - east !in 1_400.0..2_200.0) throw SolarSweepFailure(R.string.solar_center_limb_missing)
    val center = (east + west) / 2
    moveWestTo(center)
    if (abs(read().west - center) > 30) throw SolarSweepFailure(R.string.solar_center_unstable)
    onDeclination()
    fun centerError(value: Pair<SolarSlitSample, Int>): Double {
        val signal = value.first
        val mid = signal.center ?: throw SolarSweepFailure(R.string.solar_center_no_signal)
        if (signal.right!! - signal.left!! < 0.9 * widest)
            throw SolarSweepFailure(R.string.solar_center_unstable)
        return mid - (value.second - 1) / 2.0
    }

    val observed = chord()
    val tolerance = maxOf(6.0, observed.second * 0.005)
    val error = centerError(observed)
    if (abs(error) <= tolerance) return

    // A small probe determines the optical orientation and the measured pixels per arcsecond.
    val before = read().north
    move(MountDirection.NORTH, 45.0)
    var nextError = centerError(chord())
    val travelled = read().north - before
    val slope = (nextError - error) / travelled
    if (travelled < 15 || !slope.isFinite() || abs(nextError - error) < 3)
        throw SolarSweepFailure(R.string.solar_center_unstable)
    repeat(6) {
        if (abs(nextError) <= tolerance) {
            if (abs(read().west - center) > 30) throw SolarSweepFailure(R.string.solar_center_unstable)
            return
        }
        val correction = (-nextError / slope).coerceIn(-120.0, 120.0)
        move(if (correction > 0) MountDirection.NORTH else MountDirection.SOUTH, abs(correction).coerceAtLeast(12.0))
        nextError = centerError(chord())
    }
    if (abs(nextError) > tolerance || abs(read().west - center) > 30)
        throw SolarSweepFailure(R.string.solar_center_unstable)
}

/**
 * Executes bounded mount pulses for one requested RA or Dec displacement. The controller keeps startup delay and
 * backlash from turning short correcting pulses into repeated direction reversals.
 */
internal class SolarCenterAxisMotion(
    private val read: suspend () -> SolarPoint,
    private val pulse: suspend (MountDirection, Int) -> Long,
    private val awaitStopped: suspend () -> Unit,
    private val nominalArcsecPerMs: Double = SOLAR_CENTER_NOMINAL_ARCSEC_PER_MS,
    private val onDiagnostic: (String) -> Unit = {}
) {
    private val measuredRates = mutableMapOf<MountDirection, Double>()
    private val minimumPulseMs = mutableMapOf<MountDirection, Int>()
    private val stalled = mutableMapOf<MountDirection, Int>()

    private fun isRightAscension(direction: MountDirection) =
        direction == MountDirection.EAST || direction == MountDirection.WEST

    private fun sign(direction: MountDirection) =
        if (direction == MountDirection.WEST || direction == MountDirection.NORTH) 1 else -1

    private fun opposite(direction: MountDirection) = when (direction) {
        MountDirection.EAST -> MountDirection.WEST
        MountDirection.WEST -> MountDirection.EAST
        MountDirection.NORTH -> MountDirection.SOUTH
        MountDirection.SOUTH -> MountDirection.NORTH
    }

    private fun axis(point: SolarPoint, direction: MountDirection) =
        if (isRightAscension(direction)) point.west else point.north

    private suspend fun axisPosition(direction: MountDirection) = axis(read(), direction)

    private suspend fun settledAxis(direction: MountDirection): Double {
        var previous = axisPosition(direction)
        repeat(3) {
            delay(80)
            val current = axisPosition(direction)
            if (abs(current - previous) <= 1.5) return current
            previous = current
        }
        return previous
    }

    suspend fun move(direction: MountDirection, distance: Double) {
        require(distance.isFinite() && distance > 0) { "Solar centering distance must be positive." }
        val axisName = if (isRightAscension(direction)) "RA" else "DEC"
        stalled.clear()
        val originalSign = sign(direction)
        val start = axisPosition(direction)
        val target = start + distance * originalSign
        repeat(SOLAR_CENTER_AXIS_ATTEMPTS) { attempt ->
            val before = axisPosition(direction)
            val remaining = (target - before) * originalSign
            if (abs(target - before) <= SOLAR_CENTER_AXIS_TOLERANCE) return
            val actualDirection = if (remaining > 0) direction else opposite(direction)
            val distanceToTarget = abs(target - before)
            val estimatedRate = measuredRates[actualDirection] ?: nominalArcsecPerMs
            val calculatedMs = ceil(distanceToTarget / estimatedRate * SOLAR_CENTER_MOTION_GAIN).toInt()
            val floorMs = minimumPulseMs[actualDirection] ?: SOLAR_CENTER_PULSE_MIN_MS
            val durationMs = calculatedMs.coerceIn(floorMs, SOLAR_CENTER_PULSE_MAX_MS)
            val elapsedMs = pulse(actualDirection, durationMs)
            awaitStopped()
            val after = settledAxis(direction)
            val moved = (after - before) * sign(actualDirection)
            val residual = (target - after) * originalSign
            onDiagnostic(
                String.format(
                    Locale.US,
                    "Solar center move axis=%s attempt=%d command=%s pulseMs=%d elapsedMs=%d movedArcsec=%.2f " +
                        "remainingArcsec=%.2f positionArcsec=%.2f",
                    axisName, attempt + 1, actualDirection, durationMs, elapsedMs, moved, residual, after
                )
            )
            if (abs(target - after) <= SOLAR_CENTER_AXIS_TOLERANCE) return
            if (moved < -8.0) {
                onDiagnostic("Solar center move axis=$axisName aborted reason=wrong_direction movedArcsec=$moved")
                throw SolarSweepFailure(R.string.solar_center_no_motion)
            }
            if (moved < SOLAR_CENTER_MIN_PROGRESS) {
                val count = (stalled[actualDirection] ?: 0) + 1
                stalled[actualDirection] = count
                minimumPulseMs[actualDirection] =
                    maxOf(floorMs, durationMs * 2).coerceAtMost(SOLAR_CENTER_PULSE_MAX_MS)
                onDiagnostic("Solar center move axis=$axisName stalled=$count direction=$actualDirection")
                if (count >= SOLAR_CENTER_MAX_STALLS) {
                    onDiagnostic("Solar center move axis=$axisName aborted reason=no_motion stalls=$count")
                    throw SolarSweepFailure(R.string.solar_center_no_motion)
                }
                return@repeat
            }
            if ((stalled[actualDirection] ?: 0) > 0) minimumPulseMs.remove(actualDirection)
            stalled[actualDirection] = 0
            val observedRate = moved / elapsedMs.coerceAtLeast(1).toDouble()
            measuredRates[actualDirection] = observedRate.coerceIn(nominalArcsecPerMs * 0.02, nominalArcsecPerMs * 4.0)
        }
        val finalPosition = axisPosition(direction)
        if (abs(target - finalPosition) > SOLAR_CENTER_AXIS_TOLERANCE) {
            onDiagnostic(
                String.format(
                    Locale.US,
                    "Solar center move axis=%s aborted reason=attempt_limit targetArcsec=%.2f positionArcsec=%.2f",
                    axisName, target, finalPosition
                )
            )
            throw SolarSweepFailure(R.string.solar_center_no_motion)
        }
    }
}
