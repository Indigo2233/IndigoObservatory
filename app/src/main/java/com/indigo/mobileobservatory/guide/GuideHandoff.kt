package com.indigo.mobileobservatory.guide

import com.indigo.mobileobservatory.camera.Camera
import com.indigo.mobileobservatory.camera.CameraBinningCapable
import com.indigo.mobileobservatory.camera.CameraNativeReadoutModeCapable
import com.indigo.mobileobservatory.camera.CameraReferenceIdentity
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A temporary loan of an already-running preview. The caller reserves the camera across
 * all captures and recovery. SDK operations here run outside the admission lock. */
internal class GuideHandoff(
    val camera: Camera,
    val guiding: Boolean,
    private val acquisition: GuideAcquisition,
    private val current: () -> Camera?
) {
    private val identity = CameraReferenceIdentity.of(camera)
    private val exposure = camera.currentExposureUs
    private val gain = camera.currentGain
    private val roi = camera.currentRoi
    private val bin = (camera as? CameraBinningCapable)?.currentHardwareBin
    private val format = camera.currentPixelFormat
    private val readout = camera.currentReadoutMode
    private val nativeMode = (camera as? CameraNativeReadoutModeCapable)?.currentNativeReadoutModeId
    private var temporaryExposure: Float? = null
    private var acquired = false
    @Volatile private var disconnected = false

    fun invalidate() { disconnected = true }

    private fun unchanged() = !disconnected && current() === camera && camera.isOpen.value &&
        CameraReferenceIdentity.of(camera) == identity && camera.currentGain == gain &&
        camera.currentRoi == roi && (camera as? CameraBinningCapable)?.currentHardwareBin == bin &&
        camera.currentPixelFormat == format && camera.currentReadoutMode == readout &&
        (camera as? CameraNativeReadoutModeCapable)?.currentNativeReadoutModeId == nativeMode &&
        camera.currentExposureUs == (temporaryExposure ?: exposure)

    fun ready() = unchanged() && acquisition.requested && camera.isCapturing.value

    suspend fun prepare(tasks: GuideTaskRunner): Boolean {
        if (guiding) tasks.cancelAndJoin()
        currentCoroutineContext().ensureActive()
        if (!ready()) return false
        acquired = true
        val temporary = temporaryExposureUs(exposure, guiding) ?: return exposure in SOLVE_EXPOSURE_US
        val context = currentCoroutineContext()
        if (!acquisition.update(camera) {
                context.ensureActive()
                if (!unchanged() || !acquisition.requested) return@update
                try {
                    camera.setExposureTime(temporary)
                } finally {
                    // Record the SDK readback, even if it quantized the value or threw after writing.
                    temporaryExposure = camera.currentExposureUs.takeIf { it != exposure }
                }
            }) return false
        // The SDK may truncate seconds to integer microseconds. Pin the actual
        // readback in unchanged() and never accept a different exposure range.
        return ready() && camera.currentExposureUs in (temporary - 1f)..(temporary + 1f)
    }

    /** Never write to a replacement camera or undo a later user change. Idempotent on STOP. */
    suspend fun restorePreview(): Boolean {
        if (!unchanged()) return false
        if (!acquired) {
            if (!acquisition.requested && camera.isCapturing.value) acquisition.reconcile(camera)
            return false
        }
        if (temporaryExposure != null) {
            if (!acquisition.update(camera) {
                    if (!unchanged()) return@update
                    camera.setExposureTime(exposure)
                    if (camera.currentExposureUs == exposure) temporaryExposure = null
                }) return false
        }
        // An interrupted SDK change can leave the stream stopped. Respect a later stop request.
        if (unchanged() && (acquisition.requested && !camera.isCapturing.value && camera.isCaptureStopped ||
                !acquisition.requested && camera.isCapturing.value)) acquisition.reconcile(camera)
        return temporaryExposure == null && ready()
    }

    companion object {
        val SOLVE_EXPOSURE_US = 500_000f..5_000_000f
        // Leave enough time for three independent stable frames inside the measurement window.
        fun temporaryExposureUs(exposure: Float, handoff: Boolean): Float? = 1_000_000f.takeIf {
            (handoff && exposure !in SOLVE_EXPOSURE_US) || exposure in 2_500_000f..5_000_000f
        }
    }
}

/** Probe the new field without dispatching guide or calibration pulses. Selection, tracking,
 * axis projection and the three-frame settle criterion all use the normal Rust guide path. */
internal class GuideRelock(
    private val module: GuideModule,
    private val startedMs: Long,
    private val multiStar: Boolean,
    private val exposureMs: Int,
    private val raMinMove: Float,
    private val decMinMove: Float
) {
    private var references = emptyList<GuideStar>()
    private var anchor: GuideStar? = null
    private var lastSequence = -1L
    private val history = mutableListOf<GuideHistoryPoint>()

    fun accept(
        frame: GuideMeasurement,
        solve: (GuideVector, GuideStar, Long) -> GuideSolution?
    ): GuideStar? {
        if (frame.sequence <= lastSequence || frame.deliveredMs <= startedMs) return null
        lastSequence = frame.sequence
        val previous = anchor
        if (previous == null) {
            val star = module.autoSelectStar(frame.stars) ?: return null
            references = module.referenceStars(star, frame.stars, multiStar)
            anchor = star
            return null
        }
        val matched = module.matchStar(previous, frame.stars, 15f)
        val solution = matched?.let { star ->
            module.measureTrackedShift(references, frame.stars, star, exposureMs, frame.deliveredMs)
                ?.let { solve(it, star, frame.deliveredMs) }
        }
        if (solution == null) {
            history.clear()
            return null
        }
        anchor = matched
        history += GuideHistoryPoint(frame.deliveredMs, solution.raErrorPx, solution.decErrorPx)
        if (history.size > 3) history.removeAt(0)
        return matched.takeIf { ditherHasSettled(history, startedMs, raMinMove, decMinMove) }
    }
}
