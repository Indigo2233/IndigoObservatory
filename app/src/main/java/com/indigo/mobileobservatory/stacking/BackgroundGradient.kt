package com.indigo.mobileobservatory.stacking

import java.util.concurrent.CancellationException
import com.indigo.mobileobservatory.recording.ImagingCancelCheck
import com.indigo.mobileobservatory.recording.ImagingCodecNative
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Normalized image rectangle; excluded only from background estimation, never from output. */
data class TargetMask(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    fun contains(x: Double, y: Double): Boolean = x >= left && x <= right && y >= top && y <= bottom
}
enum class BackgroundMode { AUTO, MANUAL }
/** Center in image coordinates normalized to 0..1; a DBE sample, not an exclusion mask. */
data class BackgroundSamplePoint(val x: Double, val y: Double)
data class BackgroundParameters(
    val enabled: Boolean = true,
    val strength: Double = 0.8,
    val gridSize: Int = 12,
    val targetMasks: List<TargetMask> = emptyList(),
    val mode: BackgroundMode = BackgroundMode.AUTO,
    /** Circular patch radius as a fraction of the shorter image side. */
    val sampleRadius: Double = .025,
    val samplePoints: List<BackgroundSamplePoint> = emptyList()
)
data class BackgroundStatistics(val median: Double, val gridSpread: Double, val noise: Double)
data class BackgroundModel(
    val applied: Boolean, val reason: String, val gridSize: Int, val acceptedSamples: Int,
    val coefficients: List<List<Double>>, val channelAnchors: List<Double>, val strength: Double,
    val before: BackgroundStatistics, val after: BackgroundStatistics,
    val targetMasks: List<TargetMask>, val method: String = "Robust masked quadratic; tile 20th percentile; positive residual clipping",
    val mode: BackgroundMode = BackgroundMode.AUTO, val sampleRadius: Double = .025,
    val samplePoints: List<BackgroundSamplePoint> = emptyList()
)
data class BackgroundResult(val image: LinearImage, val model: BackgroundModel)

/** Conservative smooth additive gradient correction before any nonlinear display operation. */
object BackgroundGradient {
    fun correct(image: LinearImage, parameters: BackgroundParameters, cancelled: () -> Boolean = { false }): BackgroundResult {
        val model = estimate(image, parameters, cancelled)
        if (!model.applied) return BackgroundResult(image,model)
        val out = FloatArray(image.pixels.size)
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        check(ImagingCodecNative.backgroundApply(
            image.pixels,
            out,
            image.width,
            image.height,
            image.channels,
            model.coefficients.flatten().toDoubleArray(),
            model.channelAnchors.toDoubleArray(),
            model.strength,
            ImagingCancelCheck { cancelled() }
        )) { "native_background_apply" }
        return BackgroundResult(LinearImage(image.width,image.height,image.channels,out),model)
    }

    /** Fits/validates only the small model. No corrected image is materialized or retained. */
    fun estimate(image: LinearSamples, parameters: BackgroundParameters, cancelled: () -> Boolean = { false }): BackgroundModel {
        require(parameters.strength.isFinite() && parameters.strength in 0.0..1.0)
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        val field = StarRegistration.detect(image, cancelled = cancelled)
        val nativeParameters = doubleArrayOf(
            parameters.strength,
            parameters.gridSize.toDouble(),
            parameters.sampleRadius,
            if (parameters.enabled) 1.0 else 0.0,
            if (parameters.mode == BackgroundMode.MANUAL) 1.0 else 0.0
        )
        val masks = parameters.targetMasks.flatMap {
            listOf(it.left, it.top, it.right, it.bottom)
        }.toDoubleArray()
        val points = parameters.samplePoints.flatMap { listOf(it.x, it.y) }.toDoubleArray()
        val stars = field.stars.flatMap { listOf(it.x, it.y, it.radius) }.toDoubleArray()
        val encoded = checkNotNull(if (image is LinearImage) {
            ImagingCodecNative.backgroundEstimate(
                image.pixels,
                image.width,
                image.height,
                image.channels,
                nativeParameters,
                masks,
                points,
                stars,
                ImagingCancelCheck { cancelled() }
            )
        } else {
            ImagingCodecNative.backgroundEstimateDirect(
                materializeDirect(image, cancelled),
                image.width,
                image.height,
                image.channels,
                nativeParameters,
                masks,
                points,
                stars,
                ImagingCancelCheck { cancelled() }
            )
        }) { "native_background_estimate" }
        check(encoded.size >= 13) { "native_background_payload" }
        val channelCount = encoded[10].toInt()
        val coefficientCount = encoded[12].toInt()
        check(channelCount == image.channels && coefficientCount in 0..channelCount &&
            encoded.size == 13 + coefficientCount * 7) {
            "native_background_payload"
        }
        val coefficients = List(coefficientCount) { channel ->
            val offset = 13 + channel * 6
            List(6) { encoded[offset + it] }
        }
        val anchors = List(coefficientCount) { encoded[13 + coefficientCount * 6 + it] }
        val manual = encoded[11] != 0.0
        val method = if (manual)
            "Robust masked quadratic; manual patch medians; positive residual clipping"
        else
            "Robust masked quadratic; tile 20th percentile; positive residual clipping"
        return BackgroundModel(
            applied = encoded[0] != 0.0,
            reason = backgroundReason(encoded[1].toInt()),
            gridSize = encoded[2].toInt(),
            acceptedSamples = encoded[3].toInt(),
            coefficients = coefficients,
            channelAnchors = anchors,
            strength = parameters.strength,
            before = BackgroundStatistics(encoded[4], encoded[5], encoded[6]),
            after = BackgroundStatistics(encoded[7], encoded[8], encoded[9]),
            targetMasks = parameters.targetMasks,
            method = method,
            mode = parameters.mode,
            sampleRadius = parameters.sampleRadius,
            samplePoints = parameters.samplePoints
        )
    }

    private fun materializeDirect(image: LinearSamples, cancelled: () -> Boolean): ByteBuffer {
        val count = Math.multiplyExact(image.pixelCount, image.channels)
        val buffer = ByteBuffer.allocateDirect(Math.multiplyExact(count, Float.SIZE_BYTES))
            .order(ByteOrder.nativeOrder())
        val floats = buffer.asFloatBuffer()
        for (index in 0 until count) {
            if (index and 16_383 == 0 && cancelled()) {
                throw CancellationException("Background model cancelled")
            }
            floats.put(image.sample(index))
        }
        return buffer
    }

    private fun backgroundReason(code: Int): String = when (code) {
        0 -> "APPLIED_MANUAL_BACKGROUND"
        1 -> "APPLIED_MASK_LARGE_NEBULAE_MANUALLY"
        2 -> "DISABLED"
        3 -> "INVALID_BACKGROUND_POINTS"
        4 -> "DUPLICATE_BACKGROUND_POINTS"
        5 -> "INSUFFICIENT_BACKGROUND_POINTS"
        6 -> "UNBALANCED_BACKGROUND_COVERAGE"
        7 -> "INSUFFICIENT_UNMASKED_BACKGROUND"
        8 -> "SINGULAR_BACKGROUND_MODEL"
        9 -> "EXTENDED_SIGNAL_OR_POOR_BACKGROUND_COVERAGE"
        10 -> "IRREGULAR_BACKGROUND_MODEL"
        11 -> "UNSAFE_MODEL_EXTRAPOLATION"
        12 -> "CORRECTION_WOULD_CRUSH_SHADOWS"
        else -> "UNKNOWN_BACKGROUND_MODEL:$code"
    }
}

/** One small model per immutable image identity and recipe; no full-image output cache.
 * The weak key does not extend the lifetime of discarded live snapshots. */
class BackgroundModelCache {
    private var imageRef = java.lang.ref.WeakReference<LinearSamples>(null)
    private var parameters: BackgroundParameters? = null
    private var cached: BackgroundModel? = null
    private var generation = 0L
    @Volatile var fitCount: Long = 0L
        private set

    fun clear() = synchronized(this) { generation++; imageRef.clear(); parameters = null; cached = null }

    fun model(image: LinearSamples, requested: BackgroundParameters, cancelled: () -> Boolean = { false }): BackgroundModel {
        if (cancelled()) throw CancellationException("Background model cancelled")
        // Freeze list contents so later edits cannot mutate the stored cache key.
        val key = requested.copy(targetMasks=requested.targetMasks.toList(),samplePoints=requested.samplePoints.toList())
        val startedGeneration = synchronized(this) {
            if (imageRef.get() === image && parameters == key) cached?.let { return it }
            generation
        }
        val result = BackgroundGradient.estimate(image,key,cancelled)
        if (cancelled()) throw CancellationException("Background model cancelled")
        synchronized(this) {
            if (generation == startedGeneration) {
                imageRef = java.lang.ref.WeakReference(image); parameters = key; cached = result
            }
            fitCount++
        }
        return result
    }
}
