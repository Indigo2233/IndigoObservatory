package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.callObservatoryDomainFrameToFloatPixels
import com.indigo.mobileobservatory.domain.callObservatoryDomainStarExtraction
import com.indigo.mobileobservatory.domain.observatoryDouble
import org.json.JSONObject

data class ExtractedStar(
    val x: Float,
    val y: Float,
    val peak: Float,
    val flux: Float,
    val snr: Float,
    val background: Float,
    /** Minor/major axis of the detection window; 1 is round, ~0 is a trail or spike. */
    val roundness: Float = 1f,
    /** Mean Gaussian-like width in pixels. */
    val sizePx: Float = 2f
)

data class StarExtractionResult(
    val stars: List<ExtractedStar>,
    val gridCellPx: Int,
    val sigmaThreshold: Float,
    /** Rough completeness magnitude for this FOV from star density (uncalibrated photometry). */
    val estimatedLimitingMagnitude: Float?,
    val backgroundMedian: Float,
    val backgroundSigma: Float
)

/** Finds compact point sources in sensor-native pixel coordinates (integer pixel centers). */
object WideFieldStarExtractor {
    private const val DEFAULT_GRID = 32
    private const val SIGMA_K = 5f

    fun extract(
        pixels: FloatArray,
        width: Int,
        height: Int,
        maxStars: Int = 200,
        gridCellPx: Int = DEFAULT_GRID,
        sigmaK: Float = SIGMA_K,
        fovWidthDeg: Double? = null,
        fovHeightDeg: Double? = null
    ): StarExtractionResult {
        val result = callObservatoryDomainStarExtraction(
            pixels = pixels,
            width = width,
            height = height,
            maxStars = maxStars,
            gridCellPx = gridCellPx,
            sigmaK = sigmaK,
            fovWidthDeg = fovWidthDeg,
            fovHeightDeg = fovHeightDeg
        )
        val starArray = result.getJSONArray("stars")
        val stars = List(starArray.length()) { index ->
            val star = starArray.getJSONObject(index)
            ExtractedStar(
                x = star.getDouble("x").toFloat(),
                y = star.getDouble("y").toFloat(),
                peak = star.getDouble("peak").toFloat(),
                flux = star.getDouble("flux").toFloat(),
                snr = star.getDouble("snr").toFloat(),
                background = star.getDouble("background").toFloat(),
                roundness = star.getDouble("roundness").toFloat(),
                sizePx = star.getDouble("sizePx").toFloat()
            )
        }
        return StarExtractionResult(
            stars = stars,
            gridCellPx = result.getInt("gridCellPx"),
            sigmaThreshold = sigmaK,
            estimatedLimitingMagnitude =
                result.opt("estimatedLimitingMagnitude").observatoryDouble()?.toFloat(),
            backgroundMedian = result.getDouble("backgroundMedian").toFloat(),
            backgroundSigma = result.getDouble("backgroundSigma").toFloat()
        )
    }

    fun extractFromFrame(
        frame: FrameData,
        maxStars: Int = 200,
        fovWidthDeg: Double? = null,
        fovHeightDeg: Double? = null
    ): StarExtractionResult {
        val pixels = frameToFloatPixels(frame)
        return extract(
            pixels = pixels,
            width = frame.width,
            height = frame.height,
            maxStars = maxStars,
            fovWidthDeg = fovWidthDeg,
            fovHeightDeg = fovHeightDeg
        )
    }

    fun frameToFloatPixels(frame: FrameData): FloatArray {
        val bpp = frame.pixelFormat.bytesPerPixel
        require(bpp >= 1) {
            "unsupported pixel format ${frame.pixelFormat}"
        }
        val pixelCount = Math.multiplyExact(frame.width, frame.height)
        return callObservatoryDomainFrameToFloatPixels(
            data = frame.data,
            pixelCount = pixelCount,
            bytesPerPixel = bpp,
            mono8 = frame.pixelFormat == PixelFormat.MONO8
        )
    }

    /**
     * Invert all-sky cumulative star counts (bright end approximation) for this FOV.
     * N(<m) ≈ 10^(0.517·m − 1.52) over whole sky for m ≲ 8 (Allen / Bahcall-style fit).
     */
    fun estimateLimitingMagnitude(starCount: Int, fovWidthDeg: Double, fovHeightDeg: Double): Float {
        if (starCount <= 0) return Float.NEGATIVE_INFINITY
        return requireNotNull(
            (callObservatoryDomain(
                "wideField.estimateLimitingMagnitude",
                JSONObject()
                    .put("starCount", starCount)
                    .put("fovWidthDeg", fovWidthDeg)
                    .put("fovHeightDeg", fovHeightDeg)
            ) as? Number)?.toFloat()
        )
    }
}
