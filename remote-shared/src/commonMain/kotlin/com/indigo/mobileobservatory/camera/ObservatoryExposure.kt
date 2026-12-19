package com.indigo.mobileobservatory.camera

import kotlin.math.abs
import kotlin.math.round

object ObservatoryExposurePresets {
    const val SHORT_MAX_US = 5_000_000f
    const val LONG_MIN_US = 1_000_000f
    const val STACKING_MAX_US = 300_000_000f
    const val BULB_MAX_US = 600_000_000f

    val SHORT_PRESETS = listOf(
        1_000f, 10_000f, 33_333f, 100_000f, 500_000f, 1_000_000f, 5_000_000f
    )
    val LONG_PRESETS = listOf(
        1_000_000f, 5_000_000f, 10_000_000f, 20_000_000f, 30_000_000f,
        60_000_000f, 120_000_000f, 300_000_000f, 600_000_000f
    )

    fun presets(longExposure: Boolean, maxUs: Float): List<Float> {
        val all = if (longExposure) LONG_PRESETS else SHORT_PRESETS
        return all.filter { it <= maxUs + 1f }
    }
}

object ObservatoryExposureFormat {
    fun format(us: Float): String = when {
        us >= 100_000_000f -> "${formatFixed(us / 1_000_000f, 0)}s"
        us >= 1_000_000f -> "${formatFixed(us / 1_000_000f, 2)}s"
        us >= 1000f -> {
            val milliseconds = us / 1000f
            if (abs(milliseconds - round(milliseconds)) < 0.0001f) {
                "${formatFixed(milliseconds, 0)}ms"
            } else {
                "${formatFixed(milliseconds, 1)}ms"
            }
        }
        else -> "${formatFixed(us, 0)}μs"
    }

    fun parseUs(text: String): Float? {
        val trimmed = text.trim().lowercase().replace(',', '.')
        if (trimmed.isEmpty()) return null
        val match = Regex("""^\s*([+-]?\d+(?:\.\d+)?)\s*(us|μs|ms|s|m)?\s*$""")
            .matchEntire(trimmed) ?: return null
        val value = match.groupValues[1].toFloatOrNull() ?: return null
        if (!value.isFinite() || value < 0f) return null
        val factor = when (match.groupValues[2]) {
            "us", "μs" -> 1f
            "ms" -> 1_000f
            "s" -> 1_000_000f
            "m" -> 60_000_000f
            else -> 1_000_000f
        }
        return value * factor
    }

    private fun formatFixed(value: Float, decimals: Int): String {
        if (!value.isFinite()) return "--"
        var factor = 1.0
        repeat(decimals) { factor *= 10.0 }
        val rounded = round(value.toDouble() * factor) / factor
        val text = rounded.toString()
        if (decimals <= 0) return text.substringBefore('.')
        val dot = text.indexOf('.')
        if (dot < 0) return "$text." + "0".repeat(decimals)
        val present = text.length - dot - 1
        return if (present >= decimals) text.substring(0, dot + 1 + decimals)
        else text + "0".repeat(decimals - present)
    }
}
