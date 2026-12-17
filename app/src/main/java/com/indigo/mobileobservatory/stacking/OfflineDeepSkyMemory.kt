package com.indigo.mobileobservatory.stacking

/** The coordinator joins the old renderer before stacking/export, and closes the source before
 * starting a new preview. Those phases share the result, not their temporary workspaces. */
internal data class OfflineDeepSkyMemory(
    val stackingBytes: Long,
    val previewBytes: Long,
    val exportBytes: Long,
    val accumulatorBytes: Long = 0,
    val exportNativeBytes: Long = 0,
    val stackingTotalBytes: Long = stackingBytes,
    val renderingTotalBytes: Long = maxOf(previewBytes, exportBytes)
) {
    val peakBytes: Long get() = maxOf(stackingBytes, previewBytes, exportBytes)

    companion object {
        const val PREVIEW_MAX_SIDE = 1280
        private const val HEADROOM = 8L * 1024 * 1024
        private const val PREVIEW_BITMAP_BYTES = PREVIEW_MAX_SIDE * PREVIEW_MAX_SIDE * 4L

        fun estimate(width: Int, height: Int, channels: Int, reusableInput: Boolean,
                     decoderWorkingBytes: Long = 0,
                     retainedCalibrationBytes: Long = 0,
                     backend: DeepSkyAccumulatorBackend =
                         DeepSkyAccumulatorBackend.PWS_SHIFT_ADD): OfflineDeepSkyMemory {
            require(width >= 0 && height >= 0 && channels in listOf(1, 3))
            require(decoderWorkingBytes >= 0 && retainedCalibrationBytes >= 0)
            val pixels = width.toLong() * height
            fun planes(bytesPerPixel: Long) = Math.multiplyExact(pixels, bytesPerPixel)
            val shared = Math.addExact(retainedCalibrationBytes, HEADROOM)
            // The input frame and final result remain Java allocations. The Rust accumulator,
            // including its weight, variance and coverage planes, is charged to native/system
            // memory instead of the JVM heap.
            val accumulator = backend.accumulatorBytes(width, height, channels)
            // Finalization copies the native mean and UInt16 coverage into one Java image plus
            // one count buffer. PixelCoverage keeps that count buffer or replaces it with a
            // bounded run representation, so no second full coverage copy is required.
            val resultSamples = planes(channels * 4L)
            val coverage = planes(2)
            val result = resultSamples + coverage
            val input = planes(channels * if (reusableInput) 4L else 8L)
            // Input is released before finish. Rust drops variance before copying the result.
            val base = shared + decoderWorkingBytes
            val stacking = base + maxOf(input, result)
            // GetArrayElements can duplicate the input, or the final Float/UInt16 output.
            // Drizzle also repacks one channel plane before each projection.
            val resamplingScratch = if (backend == DeepSkyAccumulatorBackend.DRIZZLE)
                planes(channels * 4L) else 0L
            val stackingTotal = base + maxOf(
                input + accumulator + resamplingScratch, result * 3 + coverage)
            // Worst supported recipe: luma, detail blur, contrast blur and a separable-blur
            // temporary during preparation; only three planes survive into Bitmap rendering.
            // An old preview can have a different aspect ratio, so reserve its maximum size.
            val step = maxOf(1L, (maxOf(width, height).toLong() + PREVIEW_MAX_SIDE - 1) / PREVIEW_MAX_SIDE)
            val previewWidth = (width + step - 1) / step
            val previewHeight = (height + step - 1) / step
            val previewBitmap = previewWidth * previewHeight * 4
            val preview = shared + result + planes(16) + previewWidth * (channels * 4L + 4)
            val export = shared + result + StackStripeMemory.exportHeapBytes(width, height, channels)
            val exportNative = StackStripeMemory.exportNativeBytes(width, height, channels)
            val renderTotal = PREVIEW_BITMAP_BYTES + maxOf(export + exportNative, preview,
                shared + result + planes(12) + previewBitmap + previewWidth * (channels * 4L + 4))
            return OfflineDeepSkyMemory(
                stacking,
                preview,
                export,
                accumulator,
                exportNative,
                stackingTotal,
                renderTotal
            )
        }
    }
}
