package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.domain.ObservatoryDomainNative
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import org.json.JSONObject

enum class MotionPhase {
    STILL,
    MOVING,
    SETTLING
}

/**
 * Dob push-to motion gate. Plate-solve only when the tube is still; never while
 * it is being pushed. Mirrors StarSense Explorer's "hold still to align" usage
 * without keeping the camera streaming.
 */
class MotionGate(
    private val moveOnDegPerSec: Double = 0.12,
    private val stillBelowDegPerSec: Double = 0.035,
    private val settleMs: Long = 400,
    private val minPushDeg: Double = 0.02,
    private val motionNoiseFloorDegPerSec: Double = 0.015
) {
    // JNI layout in pointing_motion.rs. Android elapsed milliseconds and epochs are
    // exactly representable here. Each instance owns its own buffer and no native handles.
    private val state = doubleArrayOf(
        moveOnDegPerSec, stillBelowDegPerSec, settleMs.toDouble(), minPushDeg, motionNoiseFloorDegPerSec,
        MotionPhase.STILL.ordinal.toDouble(), 0.0, 1.0, 0.0, -1.0, -1.0, 0.0
    )
    @Volatile var phase = MotionPhase.STILL
        private set
    @Volatile var movedSinceCapture = false
        private set
    @Volatile var autoCaptureDue = true
        private set
    @Volatile var motionEpoch = 0L
        private set
    @Volatile var nextWakeAtMs: Long? = null
        private set

    @Synchronized private fun step(op: Int, time: Long = 0, rate: Double = 0.0, flag: Boolean = false): Int {
        val result = ObservatoryDomainNative.motionStep(op, state, time, rate, flag)
        check(result >= 0) { "Invalid motion gate state" }
        phase = MotionPhase.entries[state[5].toInt()]
        movedSinceCapture = state[6] != 0.0
        autoCaptureDue = state[7] != 0.0
        motionEpoch = state[8].toLong()
        nextWakeAtMs = if (state[10] < 0) null else state[10].toLong()
        return result
    }

    fun ingest(rateDegPerSec: Double, timestampMs: Long, measuredExcursion: Boolean = false): MotionPhase {
        require(rateDegPerSec.isFinite() && timestampMs >= 0)
        step(0, timestampMs, rateDegPerSec, measuredExcursion)
        return phase
    }

    fun tick(nowMs: Long): MotionPhase {
        step(1, nowMs)
        return phase
    }

    fun invalidateForDiscontinuity(nowMs: Long) {
        require(nowMs >= 0)
        step(2, nowMs)
    }

    fun consumeAutoCapture(): Boolean = step(3) == 1
    fun notifyCaptureFinished(capturedMotionEpoch: Long = motionEpoch, success: Boolean = true) {
        step(4, capturedMotionEpoch, flag = success)
    }
    fun requestVerification() { step(5) }
    fun acknowledgeIdle() { step(6) }
}

internal class QuickPushMotionSampler {
    // Current, anchor, and window poses (three column vectors each), window timestamp, output rate.
    private val samples = DoubleArray(29).apply { this[27] = -1.0 }

    fun clear() { samples[27] = -1.0 }

    private fun put(offset: Int, axis: SkyVector) {
        samples[offset] = axis.x
        samples[offset + 1] = axis.y
        samples[offset + 2] = axis.z
    }

    fun observe(pose: SkyPose, elapsedMs: Long, gate: MotionGate) {
        put(0, pose.right)
        put(3, pose.up)
        put(6, pose.forward)
        val result = ObservatoryDomainNative.motionStep(7, samples, elapsedMs, 0.0, false)
        check(result >= 0) { "Invalid pose sample" }
        if (result != 0) gate.ingest(samples[28], elapsedMs, measuredExcursion = result == 2)
    }
}

object PushToAutoSolve {
    fun shouldFire(
        phase: MotionPhase,
        autoCaptureDue: Boolean,
        alreadySolved: Boolean,
        onTarget: Boolean,
        solving: Boolean,
        nowMs: Long,
        lastSolveEndedMs: Long,
        cooldownMs: Long = 1_500L,
        verifiedForCurrentMotion: Boolean = false
    ): Boolean {
        // alreadySolved may describe an older field. Use only proof for the current motion.
        return callObservatoryDomain("pointing.motion", JSONObject()
            .put("op", "autoSolve").put("still", phase == MotionPhase.STILL)
            .put("due", autoCaptureDue).put("solving", solving)
            .put("verified", verifiedForCurrentMotion).put("onTarget", onTarget)
            .put("nowMs", nowMs).put("lastMs", lastSolveEndedMs).put("cooldown", cooldownMs)) as Boolean
    }
}
