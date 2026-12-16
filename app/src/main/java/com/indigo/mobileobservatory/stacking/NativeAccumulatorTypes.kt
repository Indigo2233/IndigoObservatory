package com.indigo.mobileobservatory.stacking

internal class CoverageLimitException : IllegalStateException("coverage_limit")

internal fun interface StackCancelCheck {
    fun isCancelled(): Boolean
}

internal data class DeepSkyAccumulatorResult(val pixels: FloatArray, val coverage: PixelCoverage)

/**
 * Android deep-sky production uses the low-memory PWS shift-and-add backend. Drizzle remains
 * available for planetary work, explicit research and parity tests because its per-pixel
 * working state is much larger.
 */
internal enum class DeepSkyAccumulatorBackend(val algorithmId: String) {
    PWS_SHIFT_ADD("dwt_pws_shift_add_sigma"),
    DRIZZLE("dwt_pws_streaming_drizzle_sigma");

    internal fun accumulatorBytes(width: Int, height: Int, channels: Int): Long {
        require(channels == 1 || channels == 3)
        val bytesPerPixel = when (this) {
            PWS_SHIFT_ADD -> 10L + channels * 8L
            DRIZZLE -> 30L + channels * 12L
        }
        return Math.multiplyExact(Math.multiplyExact(width.toLong(), height.toLong()), bytesPerPixel)
    }

    internal fun create(reference: LinearImage, metrics: DwtFrameMetrics): NativeDeepSkyAccumulator? = when (this) {
        PWS_SHIFT_ADD -> NativeShiftAddStackAccumulator.create(reference, metrics)
        DRIZZLE -> NativeDrizzleStackAccumulator.create(reference, metrics)
    }
}

internal interface NativeDeepSkyAccumulator : AutoCloseable {
    fun accumulate(
        image: LinearImage,
        transform: RigidTransform,
        config: DeepSkyConfig,
        metrics: DwtFrameMetrics,
        cancelled: StackCancelCheck
    ): Int

    fun finish(releaseVariance: Boolean = false): DeepSkyAccumulatorResult
    fun finishBorrowed(): DeepSkyAccumulatorResult
    fun releaseBorrowedExport()
    fun readRows(firstRow: Int, rows: Int, mean: FloatArray, m2: FloatArray?, coverage: ShortArray)
    fun rejectedPixelSamples(): Long
    fun acceptedFrames(): Long
}
