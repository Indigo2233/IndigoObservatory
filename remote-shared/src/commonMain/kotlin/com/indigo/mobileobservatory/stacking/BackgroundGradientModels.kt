package com.indigo.mobileobservatory.stacking

/** Normalized image rectangle; excluded only from background estimation, never from output. */
data class TargetMask(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    fun contains(x: Double, y: Double): Boolean = x >= left && x <= right && y >= top && y <= bottom
}
enum class BackgroundMode { AUTO, MANUAL }
/** Center in image coordinates normalized to 0..1; a DBE sample, not an exclusion mask. */
data class BackgroundSamplePoint(val x: Double, val y: Double)
data class BackgroundParameters(
    val enabled: Boolean = true,
    val strength: Double = 0.8,
    val gridSize: Int = 12,
    val targetMasks: List<TargetMask> = emptyList(),
    val mode: BackgroundMode = BackgroundMode.AUTO,
    /** Circular patch radius as a fraction of the shorter image side. */
    val sampleRadius: Double = .025,
    val samplePoints: List<BackgroundSamplePoint> = emptyList()
)
