package com.indigo.mobileobservatory.util

import com.indigo.mobileobservatory.recording.ImagingCancelCheck
import com.indigo.mobileobservatory.recording.ImagingCodecNative

/**
 * Display-only color mapping for data captured through a 700 nm infrared long-pass filter.
 * Pixel loops and background statistics execute in the Rust imaging codec.
 */
object Lp700PreviewMapping {
    data class BackgroundBalance(val gains: FloatArray, val high: Int, val fadeEnd: Int)
    data class ArgbRecipe(val gains: FloatArray, val background: BackgroundBalance)

    fun matrix(r: Float, g: Float, b: Float): FloatArray = floatArrayOf(
        (-0.3649013871 * r - 0.7934794639 * g + 2.7793761244 * b).toFloat(),
        (0.0713524433 * r + 1.0864368006 * g - 0.2364007716 * b).toFloat(),
        (3.1869189013 * r - 1.5490042912 * g - 1.6877848393 * b).toFloat()
    )

    fun whiteBalanceGains(r: Float, g: Float, b: Float): FloatArray {
        val converted = matrix(r, g, b)
        val target = converted[1].coerceAtLeast(0.001f)
        return floatArrayOf(
            (target / converted[0].coerceAtLeast(0.001f)).coerceIn(0.25f, 4f),
            1f,
            (target / converted[2].coerceAtLeast(0.001f)).coerceIn(0.25f, 4f)
        )
    }

    /** Applies the complete ARGB display recipe in place. */
    fun applyToArgb(
        pixels: IntArray,
        gains: FloatArray? = null,
        recipe: ArgbRecipe? = null,
        cancellationCheck: () -> Unit = {}
    ): ArgbRecipe {
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        val values = ImagingCodecNative.lp700ApplyToArgb(
            pixels,
            gains,
            recipe?.toNativeValues(),
            ImagingCancelCheck {
                cancellationCheck()
                false
            }
        )
        return recipeFromValues(values)
    }

    /** Maps interleaved linear RGB while retaining floating-point precision. */
    fun mapLinearRgb(
        source: FloatArray,
        width: Int,
        cancellationCheck: () -> Unit = {}
    ): FloatArray {
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        require(source.size % 3 == 0) { "LP700 linear RGB input must be interleaved" }
        return ImagingCodecNative.lp700MapLinearRgb(
            source,
            width,
            ImagingCancelCheck {
                cancellationCheck()
                false
            }
        )
    }

    internal fun to8Bit(r: Float, g: Float, b: Float): IntArray {
        val converted = matrix(r, g, b)
        return IntArray(3) { channel -> (converted[channel] * 255f).coerceIn(0f, 255f).toInt() }
    }

    internal fun argb(
        r: Float,
        g: Float,
        b: Float,
        redGain: Float = 1f,
        greenGain: Float = 1f,
        blueGain: Float = 1f
    ): Int {
        val convertedR = -0.3649013871f * r - 0.7934794639f * g + 2.7793761244f * b
        val convertedG = 0.0713524433f * r + 1.0864368006f * g - 0.2364007716f * b
        val convertedB = 3.1869189013f * r - 1.5490042912f * g - 1.6877848393f * b
        val outR = (convertedR * redGain * 255f).coerceIn(0f, 255f).toInt()
        val outG = (convertedG * greenGain * 255f).coerceIn(0f, 255f).toInt()
        val outB = (convertedB * blueGain * 255f).coerceIn(0f, 255f).toInt()
        return (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
    }

    internal fun backgroundWhiteBalanceGains(r: Float, g: Float, b: Float): FloatArray {
        val target = ((r + g + b) / 3f).coerceAtLeast(0.001f)
        fun gain(channel: Float): Float =
            (target / channel.coerceAtLeast(0.001f)).coerceIn(0.75f, 1.35f)
        return floatArrayOf(gain(r), gain(g), gain(b))
    }

    internal fun applyBackgroundWhiteBalance(
        pixels: IntArray,
        recipe: BackgroundBalance? = null
    ): BackgroundBalance {
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        val values = ImagingCodecNative.lp700ApplyBackgroundWhiteBalance(
            pixels,
            recipe?.let {
                floatArrayOf(it.gains[0], it.gains[1], it.gains[2], it.high.toFloat(), it.fadeEnd.toFloat())
            },
            ImagingCancelCheck { false }
        )
        return BackgroundBalance(
            floatArrayOf(values[0], values[1], values[2]),
            values[3].toInt(),
            values[4].toInt()
        )
    }

    private fun ArgbRecipe.toNativeValues(): FloatArray = floatArrayOf(
        gains[0],
        gains[1],
        gains[2],
        background.gains[0],
        background.gains[1],
        background.gains[2],
        background.high.toFloat(),
        background.fadeEnd.toFloat()
    )

    private fun recipeFromValues(values: FloatArray): ArgbRecipe {
        require(values.size == 8) { "Invalid native LP700 recipe" }
        return ArgbRecipe(
            floatArrayOf(values[0], values[1], values[2]),
            BackgroundBalance(
                floatArrayOf(values[3], values[4], values[5]),
                values[6].toInt(),
                values[7].toInt()
            )
        )
    }
}
