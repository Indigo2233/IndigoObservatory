package com.indigo.mobileobservatory.stacking

/** Split peak accounting for streaming export. */
internal object StackStripeMemory {
    const val FILTER_ROWS = 32
    const val MAX_RADIUS = 16

    fun exportHeapBytes(width: Int, height: Int, channels: Int): Long {
        val strip = minOf(height, PlanetaryExportRows.STRIP_ROWS)
        val filter = minOf(height, FILTER_ROWS)
        val halo = minOf(height, FILTER_ROWS + 2 * MAX_RADIUS)
        val normalized = 3L * strip * (4 * channels + 2)
        val filterBytes = 4L * (2 * halo + 2 * filter)
        val png = channels * (2L * minOf(height, 32) + 6L)
        return width * (normalized + filterBytes + png) + 256L * 1024 +
            StarRegistration.detectionPreviewBytes(channels)
    }

    /**
     * Native peak for streaming export: one direct normalized source used by background fitting
     * plus four full-resolution f32 filter planes (luma, two blurs and one blur temporary).
     */
    fun exportNativeBytes(width: Int, height: Int, channels: Int): Long =
        Math.addExact(
            width.toLong() * height * channels * 4L,
            width.toLong() * height * 16L
        )

    fun exportBytes(width: Int, height: Int, channels: Int): Long =
        Math.addExact(
            exportHeapBytes(width, height, channels),
            exportNativeBytes(width, height, channels)
        )
}
