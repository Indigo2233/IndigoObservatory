package com.indigo.mobileobservatory.guide

import kotlin.math.hypot
import kotlin.math.min

data class GuideStar(
    val x: Float,
    val y: Float,
    val snr: Float,
    val flux: Float = snr,
    val radiusPx: Float = Float.NaN,
    val saturated: Boolean = false,
    val hfdPx: Float = Float.NaN,
    val peakFraction: Float = Float.NaN
)

data class GuideHistoryPoint(
    val timestampMs: Long,
    val raErrorPx: Float,
    val decErrorPx: Float,
    val raPulseMs: Int = 0,
    val decPulseMs: Int = 0,
    val raCorrectionPx: Float = 0f,
    val decCorrectionPx: Float = 0f
)

data class GuideVector(val x: Float, val y: Float) {
    val length: Float get() = hypot(x, y)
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

data class GuideRms(val raPx: Float, val decPx: Float, val totalPx: Float)

/** Display-only samples. RMS, centroiding and selection validation stay on the Host. */
data class GuideVisuals(
    val width: Int = 0,
    val height: Int = 0,
    val stars: List<GuideStar> = emptyList(),
    val references: List<GuideStar> = emptyList(),
    val primary: GuideStar? = null,
    val history: List<GuideHistoryPoint> = emptyList(),
    val profile: GuideStarProfile? = null,
    val measuredStar: GuideStar? = null,
    val rmsByWindow: Map<Int, GuideRms> = emptyMap()
)
