package com.indigo.mobileobservatory.stacking

import kotlin.math.*

/** Coordinates are in the original, unscaled, linear image. */
data class PixelRoi(val left: Int, val top: Int, val width: Int, val height: Int) {
    val right: Int get() = left + width
    val bottom: Int get() = top + height
    fun checked(imageWidth: Int, imageHeight: Int): PixelRoi {
        require(left >= 0 && top >= 0 && width >= 12 && height >= 12 &&
            left.toLong() + width <= imageWidth && top.toLong() + height <= imageHeight) {
            "Target ROI must be at least 12 × 12 pixels and inside the image"
        }
        return this
    }
}

enum class PlanetaryRejection { NONE, LOW_SIGNAL, SATURATION, OUT_OF_FRAME, NOISE, GLOBAL_MATCH, LOCAL_MATCH, FOLDED_WARP, EDGE_MISMATCH }

/** A user crop is not a physical sensor boundary. Only real frame edges can prove clipping. */
data class PlanetaryImageEdges(val left: Boolean = true, val top: Boolean = true,
                              val right: Boolean = true, val bottom: Boolean = true)

data class PlanetaryQuality(
    val score: Double,
    val sharpness: Double,
    val noise: Double,
    val contrast: Double,
    val targetFraction: Double,
    val rejection: PlanetaryRejection
)

/**
 * Original implementation following AS's noise-robust gradient/edge quality and target ROI principles.
 * Reference: https://www.astrokraai.nl/software/manual/as2_planet.html
 * AS code is not used. This implementation ranks whole frames, not separate selections per AP.
 * A smoothed gradient removes single-pixel noise/hot pixels; a Laplacian MAD estimates noise.
 */
object PlanetaryQualityEstimator {
    fun measure(image: LinearImage, roi: PixelRoi, checkCancelled: () -> Unit = {}): PlanetaryQuality =
        measure(image, roi, PlanetaryImageEdges(), checkCancelled)

    fun measure(image: LinearImage, roi: PixelRoi, edges: PlanetaryImageEdges, checkCancelled: () -> Unit = {}): PlanetaryQuality {
        roi.checked(image.width, image.height)
        check(PlanetaryQualityNative.available) {
            "Planetary quality Rust library is unavailable"
        }
        val result = DoubleArray(6)
        val status = try {
            PlanetaryQualityNative.measure(
                image.pixels,
                result,
                image.width,
                image.height,
                image.channels,
                roi.left,
                roi.top,
                roi.width,
                roi.height,
                edges.left,
                edges.top,
                edges.right,
                edges.bottom,
                PlanetaryQualityCancelCheck { checkCancelled(); false }
            )
        } catch (_: LinkageError) {
            throw IllegalStateException("Planetary quality Rust library is unavailable")
        }
        when (status) {
            PLANETARY_QUALITY_NATIVE_OK -> Unit
            PLANETARY_QUALITY_NATIVE_CANCELLED ->
                throw java.util.concurrent.CancellationException("Planetary quality discarded")
            PLANETARY_QUALITY_NATIVE_INVALID_INPUT ->
                throw IllegalArgumentException("Invalid planetary quality input")
            PLANETARY_QUALITY_NATIVE_PANIC ->
                throw IllegalStateException("Planetary quality Rust backend failed")
            else -> throw IllegalStateException("Unknown planetary quality status $status")
        }
        val rejection = PlanetaryRejection.entries.getOrElse(result[5].toInt()) {
            error("Unknown planetary quality rejection ${result[5]}")
        }
        return PlanetaryQuality(
            score = result[0],
            sharpness = result[1],
            noise = result[2],
            contrast = result[3],
            targetFraction = result[4],
            rejection = rejection
        )
    }
}

internal object PlanetarySampling {
    fun luma(image: LinearImage, x: Int, y: Int): Float {
        val p = (y * image.width + x) * image.channels
        return if (image.channels == 1) image.pixels[p] else
            image.pixels[p] * .2126f + image.pixels[p + 1] * .7152f + image.pixels[p + 2] * .0722f
    }
    fun smooth(image: LinearImage, x: Int, y: Int): Double =
        (luma(image, x, y) * 4 + luma(image, x - 1, y) * 2 + luma(image, x + 1, y) * 2 +
            luma(image, x, y - 1) * 2 + luma(image, x, y + 1) * 2 +
            luma(image, x - 1, y - 1) + luma(image, x + 1, y - 1) +
            luma(image, x - 1, y + 1) + luma(image, x + 1, y + 1)) / 16.0

    fun plane(image: LinearImage, checkCancelled: () -> Unit): FloatArray {
        val out = FloatArray(image.width * image.height)
        fillPlane(image, out, checkCancelled)
        return out
    }
    fun fillPlane(image: LinearImage, out: FloatArray, checkCancelled: () -> Unit) {
        require(out.size == image.width * image.height)
        for (y in 0 until image.height) {
            checkCancelled()
            for (x in 0 until image.width) out[y * image.width + x] = luma(image, x, y)
        }
    }
    fun bilinear(p: FloatArray, width: Int, height: Int, x: Double, y: Double): Double {
        if (x < 0 || y < 0 || x > width - 1 || y > height - 1) return Double.NaN
        val ix = x.toInt(); val iy = y.toInt()
        val nx = min(width - 1, ix + 1); val ny = min(height - 1, iy + 1)
        val fx = x - ix; val fy = y - iy
        return (p[iy * width + ix] * (1 - fx) + p[iy * width + nx] * fx) * (1 - fy) +
            (p[ny * width + ix] * (1 - fx) + p[ny * width + nx] * fx) * fy
    }
}

internal fun interface PlanetaryQualityCancelCheck {
    fun isCancelled(): Boolean
}

internal const val PLANETARY_QUALITY_NATIVE_OK = 0
internal const val PLANETARY_QUALITY_NATIVE_INVALID_INPUT = -1
internal const val PLANETARY_QUALITY_NATIVE_PANIC = -2
internal const val PLANETARY_QUALITY_NATIVE_CANCELLED = -3

internal object PlanetaryQualityNative {
    val available: Boolean = try {
        System.loadLibrary("planetary_stack_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    @Suppress("LongParameterList")
    external fun measure(
        samples: FloatArray,
        result: DoubleArray,
        width: Int,
        height: Int,
        channels: Int,
        left: Int,
        top: Int,
        roiWidth: Int,
        roiHeight: Int,
        edgeLeft: Boolean,
        edgeTop: Boolean,
        edgeRight: Boolean,
        edgeBottom: Boolean,
        cancelled: PlanetaryQualityCancelCheck
    ): Int
}
