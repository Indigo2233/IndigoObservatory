package com.indigo.mobileobservatory.guide

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import kotlin.math.*

data class GuideStarProfile(val width: Int, val height: Int, val pixels: List<Float>, val hfrPx: Float,
    val flux: Float, val peak: Float, val background: Float, val radialIntensity: List<Float>, val encircledEnergy: List<Float>,
    val horizontalOffsets: List<Float> = emptyList(), val horizontalIntensity: List<Float> = emptyList(),
    val verticalOffsets: List<Float> = emptyList(), val verticalIntensity: List<Float> = emptyList(),
    val saturationLevel: Float = 255f, val saturated: Boolean = false, val isBayer: Boolean = false)

/**
 * Renders the star view the way PHD2 does: the raw view shows the sensor samples
 * one to one, while the interpolated view spreads them over the displayed pixels.
 * PHD2 switches between wxIMAGE_QUALITY_NEAREST and wxIMAGE_QUALITY_HIGH on a
 * click in the star window (src/star_profile.cpp, ProfileWindow::OnLClick and
 * ProfileWindow::OnPaint). The measured values never change with the display mode.
 */
object GuideStarView {
    /** The rendered star view and its pixel grid. */
    data class Rendered(val pixels: FloatArray, val width: Int, val height: Int)

    /** The luminance samples of the star view. Bayer cells are averaged over 2x2. */
    fun luminance(profile: GuideStarProfile): FloatArray {
        return render(profile, raw = true, scale = 1).pixels
    }

    /**
     * The raw view keeps every sensor sample in a hard block; the interpolated view
     * blends the neighbouring samples. PHD2 switches between wxIMAGE_QUALITY_NEAREST
     * and wxIMAGE_QUALITY_HIGH for the same subframe (src/star_profile.cpp,
     * ProfileWindow::OnPaint), so only the display changes and the measurements stay.
     */
    fun render(profile: GuideStarProfile, raw: Boolean, scale: Int = 4): Rendered {
        NativePhd2.load()
        val encoded = NativePhd2.renderStarView(
            profile.pixels.toFloatArray(),
            profile.width,
            profile.height,
            profile.isBayer,
            raw,
            scale
        )
        if (encoded.size < 2) return Rendered(FloatArray(0), 0, 0)
        return Rendered(
            FloatArray(encoded.size - 2) { encoded[it + 2].toFloat() },
            encoded[0].toInt(),
            encoded[1].toInt()
        )
    }
}

object GuideStarAnalysis {
    fun arcsecPerPixel(pixelSizeUm: Float?, focalLengthMm: Float): Float? =
        pixelSizeUm?.takeIf { it.isFinite() && it > 0 && focalLengthMm.isFinite() && focalLengthMm > 0 }
            ?.let { 206.264806f * it / focalLengthMm }

    fun measure(frame: FrameData, star: GuideStar, saturationLevel: Int? = null): GuideStarProfile? {
        NativePhd2.load()
        val rgbMode = when (frame.pixelFormat) {
            PixelFormat.RGB24 -> 1
            PixelFormat.RGB48 -> 2
            else -> 0
        }
        val encoded = NativePhd2.measureProfile(
            frame.data,
            frame.width,
            frame.height,
            frame.pixelFormat.bytesPerPixel,
            frame.pixelFormat.nativeBits,
            frame.pixelFormat.isBayer,
            rgbMode,
            star.toNativePayload(),
            saturationLevel ?: -1
        )
        if (encoded.isEmpty()) return null
        if (encoded.size < 14) error("Invalid native guide profile payload")
        var offset = 14
        fun takeFloat(count: Int): List<Float> {
            val end = offset + count
            require(end <= encoded.size) { "Invalid native guide profile payload" }
            return List(count) { encoded[offset + it].toFloat() }.also { offset = end }
        }
        val width = encoded[0].toInt()
        val height = encoded[1].toInt()
        val hfr = encoded[2].toFloat()
        val flux = encoded[3].toFloat()
        val peak = encoded[4].toFloat()
        val background = encoded[5].toFloat()
        val saturation = encoded[6].toFloat()
        val saturated = encoded[7] != 0.0
        val bayer = encoded[8] != 0.0
        val pixels = takeFloat(encoded[9].toInt())
        val radial = takeFloat(encoded[10].toInt())
        val energy = takeFloat(encoded[11].toInt())
        val horizontalOffsets = takeFloat(encoded[12].toInt())
        val horizontalIntensity = takeFloat(encoded[12].toInt())
        val verticalOffsets = takeFloat(encoded[13].toInt())
        val verticalIntensity = takeFloat(encoded[13].toInt())
        require(offset == encoded.size) { "Invalid native guide profile payload" }
        return GuideStarProfile(
            width,
            height,
            pixels,
            hfr,
            flux,
            peak,
            background,
            radial,
            energy,
            horizontalOffsets,
            horizontalIntensity,
            verticalOffsets,
            verticalIntensity,
            saturation,
            saturated,
            bayer
        )
    }
}

/** Both diagnostic plots consume exactly this trailing sample window. */
class GuidePlotWindow(history: List<GuideHistoryPoint>, val capacity: Int) {
    init { require(capacity in 2..1000) }
    val points = history.takeLast(capacity)
    fun xFraction(index: Int): Float = index.toFloat() / (capacity - 1)
}

/** The image and overlay share this reversible source-pixel transform. */
data class GuideViewport(val width: Float, val height: Float, val imageWidth: Int, val imageHeight: Int,
    val zoom: Float = 1f, val panX: Float = 0f, val panY: Float = 0f, val quarterTurns: Int = 0) {
    init { require(quarterTurns in 0..3) }
    private val swapped = quarterTurns % 2 != 0
    val scale = if (imageWidth > 0 && imageHeight > 0) min(
        width / (if (swapped) imageHeight else imageWidth),
        height / (if (swapped) imageWidth else imageHeight),
    ) * zoom else 0f
    val centerX = width / 2f + panX
    val centerY = height / 2f + panY
    fun contains(x: Float, y: Float) = x.isFinite() && y.isFinite() && x >= 0 && y >= 0 && x < imageWidth && y < imageHeight
    fun toScreen(x: Float, y: Float): GuideVector {
        val dx = (x - imageWidth / 2f) * scale
        val dy = (y - imageHeight / 2f) * scale
        return when (quarterTurns) {
            1 -> GuideVector(centerX - dy, centerY + dx)
            2 -> GuideVector(centerX - dx, centerY - dy)
            3 -> GuideVector(centerX + dy, centerY - dx)
            else -> GuideVector(centerX + dx, centerY + dy)
        }
    }
    fun toImage(x: Float, y: Float): GuideVector? {
        if (scale <= 0 || !scale.isFinite()) return null
        val dx = (x - centerX) / scale
        val dy = (y - centerY) / scale
        val cx = imageWidth / 2f
        val cy = imageHeight / 2f
        return when (quarterTurns) {
            1 -> GuideVector(cx + dy, cy - dx)
            2 -> GuideVector(cx - dx, cy - dy)
            3 -> GuideVector(cx - dy, cy + dx)
            else -> GuideVector(cx + dx, cy + dy)
        }.takeIf { contains(it.x, it.y) }
    }

    /** Touch tolerance is in screen pixels and stays usable on reduced full-frame previews. */
    fun starAt(stars: List<GuideStar>, x: Float, y: Float, touchRadius: Float): GuideStar? {
        val point = toImage(x, y) ?: return null
        return stars.filter { contains(it.x, it.y) }.minByOrNull { hypot(it.x - point.x, it.y - point.y) }
            ?.takeIf { hypot(it.x - point.x, it.y - point.y) * scale <= touchRadius }
    }
}
