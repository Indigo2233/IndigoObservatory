package com.indigo.mobileobservatory.util

import com.indigo.mobileobservatory.recording.ImagingCodecNative

/** Rust-backed Bayer demosaicing for the display-resolution image path. */
object BayerDemosaic {
    enum class Mode { BILINEAR, DIRECTIONAL }

    fun demosaic8(raw: IntArray, width: Int, height: Int, pattern: String, mode: Mode): IntArray {
        val output = IntArray(width * height)
        return demosaic8(raw, width, height, pattern, mode, output)
    }

    fun demosaic8(
        raw: IntArray,
        width: Int,
        height: Int,
        pattern: String,
        mode: Mode,
        output: IntArray
    ): IntArray {
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        require(width > 0 && height > 0) { "Bayer image dimensions must be positive" }
        val pixelCount = width * height
        require(raw.size >= pixelCount) { "Bayer buffer is smaller than the image" }
        require(output.size >= pixelCount) { "Bayer output buffer is smaller than the image" }
        require(raw !== output) { "Bayer source and output must be distinct arrays" }
        val patternCode = when (pattern) {
            "RGGB" -> 0
            "GRBG" -> 1
            "GBRG" -> 2
            "BGGR" -> 3
            else -> throw IllegalArgumentException("Unsupported Bayer pattern: $pattern")
        }
        check(
            ImagingCodecNative.bayerDemosaic8(
                raw,
                output,
                width,
                height,
                patternCode,
                mode == Mode.DIRECTIONAL
            )
        ) { "Rust Bayer demosaic failed" }
        return output
    }
}
