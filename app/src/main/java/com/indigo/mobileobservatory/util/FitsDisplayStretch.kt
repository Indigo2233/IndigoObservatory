package com.indigo.mobileobservatory.util

import com.indigo.mobileobservatory.recording.ImagingCancelCheck
import com.indigo.mobileobservatory.recording.ImagingCodecNative

/** Robust display window and tone mapping backed by the Rust imaging codec. */
object FitsDisplayStretch {
    const val DISPLAY_GAMMA = 1.55f

    data class Window(val black: Int, val white: Int) {
        val range: Int get() = (white - black).coerceAtLeast(1)

        fun normalize(value: Int): Float =
            ((value.toLong() - black.toLong()).toFloat() / range).coerceIn(0f, 1f)

        fun to8(value: Int): Int = (normalize(value) * 255f).toInt().coerceIn(0, 255)
    }

    /** Finds black and white points from a percentile histogram. */
    fun window(values: IntArray, lowFraction: Double = 0.002, highFraction: Double = 0.998): Window {
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        require(values.isNotEmpty()) { "FITS sample buffer is empty" }
        val result = ImagingCodecNative.fitsWindow(values, lowFraction, highFraction)
        return Window(result[0], result[1])
    }

    /** Same calculation for multiple planes without duplicating the Rust histogram path. */
    fun window(values: List<IntArray>, lowFraction: Double = 0.002, highFraction: Double = 0.998): Window {
        require(values.isNotEmpty() && values.all { it.isNotEmpty() }) { "FITS sample buffers are empty" }
        val combined = IntArray(values.sumOf { it.size })
        var offset = 0
        for (array in values) {
            array.copyInto(combined, offset)
            offset += array.size
        }
        return window(combined, lowFraction, highFraction)
    }

    /** Applies the restrained luminance curve while preserving channel ratios. */
    fun applyDisplayToneCurve(pixels: IntArray, gamma: Float = DISPLAY_GAMMA) {
        if (pixels.isEmpty() || gamma <= 0f) return
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        check(
            ImagingCodecNative.applyDisplayToneCurve(
                pixels,
                gamma,
                ImagingCancelCheck { false }
            )
        ) { "Rust FITS display tone curve failed" }
    }
}
