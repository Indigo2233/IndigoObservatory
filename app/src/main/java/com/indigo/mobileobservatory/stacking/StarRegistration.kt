package com.indigo.mobileobservatory.stacking

import java.util.Arrays
import java.util.concurrent.CancellationException
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.sin

data class DetectedStar(
    val x: Double,
    val y: Double,
    val flux: Double,
    val radius: Double,
    val elongation: Double
)

data class StarField(
    val stars: List<DetectedStar>,
    val background: Double,
    val noise: Double,
    val medianElongation: Double
)

/** Similarity transform from source coordinates to the reference canvas. */
data class RigidTransform(
    val angle: Double = 0.0,
    val dx: Double = 0.0,
    val dy: Double = 0.0,
    val scale: Double = 1.0
) {
    val cosine: Double get() = cos(angle)
    val sine: Double get() = sin(angle)
    fun x(x: Double, y: Double): Double = scale * (cosine * x - sine * y) + dx
    fun y(x: Double, y: Double): Double = scale * (sine * x + cosine * y) + dy
}

data class StarMatch(
    val transform: RigidTransform,
    val inliers: Int,
    val rmsPixels: Double,
    val transparency: Double
)

/** Rust DWT star detection and similarity registration boundary. */
object StarRegistration {
    /** Worker-owned native detector workspace. */
    internal class Workspace : AutoCloseable {
        private var handle = 0L
        private var inUse = false
        private var cachedRetainedBytes = 0L

        val retainedBytes: Long
            @Synchronized get() = cachedRetainedBytes

        @Synchronized internal fun acquire(): Long {
            check(!inUse) { "Star detection workspace is already in use" }
            if (handle == 0L) handle = DwtStarRegistrationNative.createDetector()
            check(handle != 0L) { "native_star_detector_create" }
            cachedRetainedBytes = DwtStarRegistrationNative.retainedBytes(handle)
            inUse = true
            return handle
        }

        @Synchronized internal fun finish() {
            if (handle != 0L) cachedRetainedBytes = DwtStarRegistrationNative.retainedBytes(handle)
            inUse = false
        }

        @Synchronized fun release() {
            check(!inUse) { "Cannot release star detection workspace while processing" }
            if (handle != 0L) {
                DwtStarRegistrationNative.destroyDetector(handle)
                handle = 0L
            }
            cachedRetainedBytes = 0L
        }

        override fun close() = release()
    }

    /** Primitive median scratch used by non-registration image analysis. */
    internal class DoubleSamples(initialCapacity: Int = 256) {
        private var values = DoubleArray(initialCapacity)
        var size = 0
            private set
        val bytes: Long get() = values.size * 8L

        fun clear() {
            size = 0
        }

        fun add(value: Double) {
            if (size == values.size) values = values.copyOf(max(256, values.size * 2))
            values[size++] = value
        }

        fun median(): Double {
            if (size == 0) return 0.0
            Arrays.sort(values, 0, size)
            return if (size % 2 == 1) values[size / 2]
            else (values[size / 2 - 1] + values[size / 2]) / 2
        }

        fun percentile20(): Double {
            check(size > 0)
            Arrays.sort(values, 0, size)
            return values[(size * .20).toInt()]
        }

        fun release() {
            values = DoubleArray(0)
            size = 0
        }
    }

    fun detect(
        image: LinearSamples,
        maximumStars: Int = 100,
        cancelled: () -> Boolean = { false }
    ): StarField {
        val workspace = Workspace()
        return try {
            detect(image, maximumStars, workspace, cancelled)
        } finally {
            workspace.close()
        }
    }

    internal fun detect(
        image: LinearSamples,
        maximumStars: Int = 100,
        workspace: Workspace,
        cancelled: () -> Boolean = { false }
    ): StarField {
        val needsPreview = image.pixelCount > DETECTION_PREVIEW_PIXELS ||
            max(image.width, image.height) > DETECTION_PREVIEW_MAX_SIDE
        val input = if (image is LinearImage && !needsPreview) image else detectionPreview(image, cancelled)
        val previewed = input !== image && (input.width != image.width || input.height != image.height)
        val coordinateScaleX = image.width.toDouble() / input.width
        val coordinateScaleY = image.height.toDouble() / input.height
        val handle = workspace.acquire()
        try {
            val encoded = try {
                DwtStarRegistrationNative.detect(
                    handle,
                    input.pixels,
                    input.width,
                    input.height,
                    input.channels,
                    maximumStars,
                    DwtCancelCheck { cancelled() }
                )
            } catch (error: IllegalStateException) {
                if (error.message?.contains("cancelled", ignoreCase = true) == true) {
                    throw CancellationException("Star detection cancelled")
                }
                throw error
            }
            check(encoded != null && encoded.size >= 4) { "native_star_detection" }
            val count = encoded[3].toInt()
            check(count >= 0 && encoded.size == 4 + count * 5) {
                "native_star_detection_payload"
            }
            val stars = ArrayList<DetectedStar>(count)
            for (index in 0 until count) {
                val offset = 4 + index * 5
                stars += DetectedStar(
                    x = if (previewed) mapCoordinate(encoded[offset], image.width, input.width) else encoded[offset],
                    y = if (previewed) mapCoordinate(encoded[offset + 1], image.height, input.height) else encoded[offset + 1],
                    flux = encoded[offset + 2],
                    radius = encoded[offset + 3] * max(coordinateScaleX, coordinateScaleY),
                    elongation = encoded[offset + 4]
                )
            }
            return StarField(stars, encoded[0], encoded[1], encoded[2])
        } finally {
            workspace.finish()
        }
    }

    fun match(
        reference: StarField,
        source: StarField,
        tolerancePixels: Double = 2.5,
        cancelled: () -> Boolean = { false }
    ): StarMatch? {
        if (reference.stars.size < 5 || source.stars.size < 5) return null
        val encoded = try {
            DwtStarRegistrationNative.register(
                encodeStars(reference.stars.take(70)),
                encodeStars(source.stars.take(70)),
                tolerancePixels,
                5,
                DwtCancelCheck { cancelled() }
            )
        } catch (error: IllegalStateException) {
            if (error.message?.contains("cancelled", ignoreCase = true) == true) {
                throw CancellationException("Star registration cancelled")
            }
            throw error
        } ?: return null
        if (encoded.size != 7) return null
        return StarMatch(
            transform = RigidTransform(
                angle = encoded[1],
                dx = encoded[2],
                dy = encoded[3],
                scale = encoded[0]
            ),
            inliers = encoded[4].toInt(),
            rmsPixels = encoded[5],
            transparency = encoded[6]
        )
    }

    private fun encodeStars(stars: List<DetectedStar>): DoubleArray {
        val encoded = DoubleArray(stars.size * 3)
        for ((index, star) in stars.withIndex()) {
            encoded[index * 3] = star.x
            encoded[index * 3 + 1] = star.y
            encoded[index * 3 + 2] = star.flux
        }
        return encoded
    }

    private fun detectionPreview(image: LinearSamples, cancelled: () -> Boolean): LinearImage {
        val scale = max(
            1.0,
            max(
                sqrt(image.pixelCount.toDouble() / DETECTION_PREVIEW_PIXELS),
                max(image.width, image.height).toDouble() / DETECTION_PREVIEW_MAX_SIDE
            )
        )
        val width = max(1, (image.width / scale).toInt())
        val height = max(1, (image.height / scale).toInt())
        val pixels = FloatArray(width * height * image.channels)
        if (width == image.width && height == image.height) {
            for (index in pixels.indices) {
                if (index % 16_384 == 0 && cancelled()) throw CancellationException("Star detection cancelled")
                pixels[index] = image.sample(index)
            }
            return LinearImage(width, height, image.channels, pixels)
        }
        val sampled = FloatArray(image.channels)
        for (y in 0 until height) {
            if (cancelled()) throw CancellationException("Star detection cancelled")
            val sourceY = ((y + .5) * image.height / height - .5).coerceIn(0.0, image.height - 1.0)
            val y0 = floor(sourceY).toInt()
            val y1 = min(y0 + 1, image.height - 1)
            val ay = sourceY - y0
            for (x in 0 until width) {
                if (x and 4095 == 0 && cancelled()) throw CancellationException("Star detection cancelled")
                val sourceX = ((x + .5) * image.width / width - .5).coerceIn(0.0, image.width - 1.0)
                val x0 = floor(sourceX).toInt()
                val x1 = min(x0 + 1, image.width - 1)
                val ax = sourceX - x0
                image.sampleBilinear(x0, y0, x1, y1, ax, ay, sampled)
                sampled.copyInto(pixels, (y * width + x) * image.channels)
            }
        }
        return LinearImage(width, height, image.channels, pixels)
    }

    private fun mapCoordinate(value: Double, original: Int, preview: Int): Double =
        (value + .5) * original / preview - .5

    internal fun detectionPreviewBytes(channels: Int): Long = DETECTION_PREVIEW_PIXELS * channels * 4L

    internal fun luminance(image: LinearSamples, pixel: Int): Double =
        image.luminanceSample(pixel)

    internal fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        return if (sorted.size % 2 == 1) sorted[sorted.size / 2]
        else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
    }

    private const val DETECTION_PREVIEW_PIXELS = 1_048_576L
    private const val DETECTION_PREVIEW_MAX_SIDE = 2048
}

internal object DwtStarRegistrationNative {
    val available: Boolean = try {
        System.loadLibrary("dwt_stack_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun createDetector(): Long
    external fun destroyDetector(handle: Long)
    external fun retainedBytes(handle: Long): Long

    external fun detect(
        handle: Long,
        pixels: FloatArray,
        width: Int,
        height: Int,
        channels: Int,
        maximumStars: Int,
        cancelled: DwtCancelCheck
    ): DoubleArray?

    external fun register(
        reference: DoubleArray,
        source: DoubleArray,
        matchRadius: Double,
        minimumMatches: Int,
        cancelled: DwtCancelCheck
    ): DoubleArray?
}

internal fun interface DwtCancelCheck {
    fun isCancelled(): Boolean
}
