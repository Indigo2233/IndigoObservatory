package com.indigo.mobileobservatory.guide

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import kotlin.math.*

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
