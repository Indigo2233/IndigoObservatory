package com.indigo.mobileobservatory.guide

internal fun List<GuideStar>.toNativePayload(): FloatArray {
    val values = FloatArray(size * 8)
    forEachIndexed { index, star ->
        val offset = index * 8
        values[offset] = star.x
        values[offset + 1] = star.y
        values[offset + 2] = star.snr
        values[offset + 3] = star.flux
        values[offset + 4] = star.radiusPx
        values[offset + 5] = if (star.saturated) 1f else 0f
        values[offset + 6] = star.hfdPx
        values[offset + 7] = star.peakFraction
    }
    return values
}

internal fun GuideStar.toNativePayload(): FloatArray = listOf(this).toNativePayload()

internal fun FloatArray.toGuideStars(): List<GuideStar> {
    require(size % 8 == 0) { "Invalid native guide star payload" }
    return List(size / 8) { index ->
        val offset = index * 8
        GuideStar(
            this[offset],
            this[offset + 1],
            this[offset + 2],
            this[offset + 3],
            this[offset + 4],
            this[offset + 5] != 0f,
            this[offset + 6],
            this[offset + 7]
        )
    }
}
