package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.astro.ObserverSite
import org.json.JSONObject

data class AuxiliaryOpticalMotionState(val epoch: Long = 0, val phase: MotionPhase = MotionPhase.SETTLING,
    val observedElapsedMs: Long? = null, val reliable: Boolean = false, val measuredResidualPx: Double? = null,
    val stableFrame: OpticalFrameStability? = null, val lastMeasuredMoveMs: Long? = null, val plateScaleDegPerPixel: Double? = null)

/** Conservative wake-up only. Losing stars, changing ROI or tracking normally cannot validate a
 * different field. The normal WCS and motion evidence are still required after any wake-up. */
internal fun AuxiliaryOpticalMotionState.changedFieldSince(before: OpticalFrameStability, trackingSky: Boolean): Boolean {
    val after = stableFrame ?: return false
    val moved = lastMeasuredMoveMs ?: return false
    if (!reliable || phase != MotionPhase.STILL || moved <= before.endElapsedMs ||
        before.captureGeneration != after.captureGeneration || before.width != after.width || before.height != after.height) return false
    return motionRequest("changedField", trackingSky).put("start", before.endElapsedMs)
        .put("end", after.endElapsedMs).put("knownScale", plateScaleDegPerPixel)
        .put("width", before.width).put("height", before.height)
        .put("before", before.stars.motionStars()).put("after", after.stars.motionStars())
        .evaluateMotion() as Boolean
}

/** Camera pixels observe the rigid auxiliary installation. Missing data never counts as quiet. */
class AuxiliaryOpticalMotion(private val site: ObserverSite, private val trackingSky: Boolean) {
    var state = AuxiliaryOpticalMotionState(); private set
    private var layout = ""
    private var previous: OpticalFrameStability? = null
    private var anchor: OpticalStabilitySample? = null
    private var quietFrames = 0
    private var allowRestart = false
    private var knownScale: Double? = null

    @Synchronized fun expectAcquisitionRestart() { allowRestart = true }

    /** Accept only the validated, contiguous sample produced by captureAuxiliaryStableReference. */
    internal fun configure(evidence: OpticalPairStabilityEvidence) {
        configure(evidence.solvedSamples.first(),
            certifiedQuiet = JSONObject().put("op", "certified").put("motion", evidence.motionUpperBoundDeg)
                .put("maximum", VerificationPolicy().maxExposureMotionDeg).evaluateMotion() as Boolean,
            observedElapsedMs = evidence.frameSamples.last().endElapsedMs)
    }
    @Synchronized fun configure(sample: OpticalStabilitySample, certifiedQuiet: Boolean = false,
        observedElapsedMs: Long? = null) {
        sample.validate(); anchor = sample; knownScale = sample.observation.plateScaleDegPerPixel
        quietFrames = if (certifiedQuiet) 3 else 0
        if (certifiedQuiet) state = state.copy(phase = MotionPhase.STILL, reliable = true,
            observedElapsedMs = observedElapsedMs ?: state.observedElapsedMs)
    }
    @Synchronized fun invalidate() = resetMotion()

    private fun resetMotion(lastMeasuredMoveMs: Long? = null) {
        state = AuxiliaryOpticalMotionState(state.epoch + 1, MotionPhase.SETTLING, state.observedElapsedMs,
            lastMeasuredMoveMs = lastMeasuredMoveMs)
        previous = null; anchor = null; quietFrames = 0
    }
    @Synchronized fun tick(nowElapsedMs: Long, maximumGapMs: Long): AuxiliaryOpticalMotionState {
        if (state.reliable && state.observedElapsedMs?.let { nowElapsedMs - it > maximumGapMs } == true) invalidate()
        return state
    }
    @Synchronized fun ingest(frame: OpticalFrameStability, layoutKey: String): AuxiliaryOpticalMotionState {
        if (runCatching { frame.validate() }.isFailure) { invalidate(); return state }
        if (layout.isNotEmpty() && layout != layoutKey) invalidate()
        layout = layoutKey
        var before = previous
        val controlledRestart = allowRestart && before?.captureGeneration != frame.captureGeneration
        if (before != null && !controlledRestart && (before.captureGeneration != frame.captureGeneration ||
            frame.frameId != before.frameId + 1 || frame.startElapsedMs != before.endElapsedMs)) {
            invalidate()
            before = null
        }
        allowRestart = false
        previous = frame
        val reference = anchor
        val stars = reference?.stars ?: before?.stars
        if (stars == null) return state.copy(observedElapsedMs = frame.endElapsedMs).also { state = it }
        val result = try {
            motionRequest("frame", trackingSky, reference?.observation, site)
                .put("start", frame.startElapsedMs).put("end", frame.endElapsedMs)
                .put("before", stars.motionStars()).put("after", frame.stars.motionStars())
                .put("anchored", reference != null).put("quiet", quietFrames)
                .put("knownScale", knownScale).evaluateMotion() as? JSONObject
        } catch (_: IllegalArgumentException) {
            // An invalid projection cannot establish motion or a quiet frame.
            invalidate()
            return state
        }
        if (result == null) {
            // Two consecutive valid star fields may have no common stars after a large push.
            // Keep this motion boundary only for retry; a stable new field and a fresh solve
            // are still required after old optical proof is revoked.
            val lastMove = when {
                controlledRestart -> null
                state.reliable && before?.captureGeneration == frame.captureGeneration -> frame.endElapsedMs
                else -> state.lastMeasuredMoveMs
            }
            resetMotion(lastMove)
            previous = frame
            return state
        }
        val residual = result.getDouble("residual")
        quietFrames = result.getInt("quiet")
        if (result.getBoolean("moving")) {
            if (state.phase != MotionPhase.MOVING) state = state.copy(epoch = state.epoch + 1)
            anchor = null
            state = state.copy(phase = MotionPhase.MOVING, observedElapsedMs = frame.endElapsedMs, reliable = true,
                measuredResidualPx = residual, stableFrame = null, lastMeasuredMoveMs = frame.endElapsedMs)
        } else {
            val still = result.getBoolean("still")
            state = state.copy(phase = if (still) MotionPhase.STILL else MotionPhase.SETTLING,
                observedElapsedMs = frame.endElapsedMs, reliable = true, measuredResidualPx = residual,
                stableFrame = frame.takeIf { still }, plateScaleDegPerPixel = knownScale)
        }
        return state
    }
}

data class AuxiliaryStableReference(val observation: OpticalObservation, val stability: OpticalPairStabilityEvidence)
