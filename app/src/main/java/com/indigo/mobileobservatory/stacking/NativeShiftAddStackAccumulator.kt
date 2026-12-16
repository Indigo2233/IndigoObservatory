package com.indigo.mobileobservatory.stacking

import java.util.concurrent.CancellationException

/**
 * Low-memory Android accumulator. Each accepted frame is bilinearly aligned to the reference
 * canvas and accumulated with PWS spatial weights. It keeps no per-frame reprojection planes.
 */
internal class NativeShiftAddStackAccumulator private constructor(
    private var handle: Long,
    val width: Int,
    val height: Int,
    val channels: Int
) : NativeDeepSkyAccumulator {
    private var borrowedPixels: FloatArray? = null

    override fun accumulate(
        image: LinearImage,
        transform: RigidTransform,
        config: DeepSkyConfig,
        metrics: DwtFrameMetrics,
        cancelled: StackCancelCheck
    ): Int {
        require(image.width == width && image.height == height && image.channels == channels)
        borrowedPixels = null
        val rejected = DwtShiftAddNative.accumulateShiftAdd(
            handle,
            image.pixels,
            width,
            height,
            channels,
            transform.scale,
            transform.angle,
            transform.dx,
            transform.dy,
            metrics.noise,
            metrics.fwhm,
            metrics.hasFlux,
            metrics.flux,
            config.sigmaThreshold,
            config.warmupSamples,
            DwtCancelCheck { cancelled.isCancelled() }
        )
        if (rejected == -2) throw CoverageLimitException()
        if (rejected == -3) throw CancellationException("Stack generation discarded")
        check(rejected >= 0) { "native_shift_add_accumulate:$rejected" }
        return rejected
    }

    override fun finish(releaseVariance: Boolean): DeepSkyAccumulatorResult {
        if (releaseVariance) DwtShiftAddNative.releaseShiftAddM2(handle)
        val output = FloatArray(width * height * channels)
        val counts = ShortArray(width * height)
        readRows(0, height, output, null, counts)
        return DeepSkyAccumulatorResult(output, PixelCoverage.pack(counts))
    }

    override fun finishBorrowed(): DeepSkyAccumulatorResult {
        val output = borrowedPixels ?: FloatArray(width * height * channels).also {
            borrowedPixels = it
        }
        val counts = ShortArray(width * height)
        readRows(0, height, output, null, counts)
        return DeepSkyAccumulatorResult(output, PixelCoverage.pack(counts))
    }

    override fun releaseBorrowedExport() {
        borrowedPixels = null
    }

    override fun readRows(
        firstRow: Int,
        rows: Int,
        mean: FloatArray,
        m2: FloatArray?,
        coverage: ShortArray
    ) {
        require(firstRow >= 0 && rows > 0 && firstRow + rows <= height)
        require(mean.size >= width * rows * channels)
        require(m2 == null || m2.size >= width * rows * channels)
        require(coverage.size >= width * rows)
        check(
            DwtShiftAddNative.readShiftAddRows(
                handle,
                firstRow,
                rows,
                mean,
                m2,
                coverage
            ) >= 0
        ) { "native_shift_add_read" }
    }

    override fun rejectedPixelSamples(): Long = DwtShiftAddNative.shiftAddRejectedSamples(handle)

    override fun acceptedFrames(): Long = DwtShiftAddNative.shiftAddAcceptedFrames(handle)

    override fun close() {
        if (handle != 0L) {
            DwtShiftAddNative.releaseShiftAdd(handle)
            handle = 0L
        }
        releaseBorrowedExport()
    }

    companion object {
        fun accumulatorBytes(width: Int, height: Int, channels: Int): Long =
            DeepSkyAccumulatorBackend.PWS_SHIFT_ADD.accumulatorBytes(width, height, channels)

        fun create(reference: LinearImage, metrics: DwtFrameMetrics): NativeShiftAddStackAccumulator? {
            if (!DwtShiftAddNative.available) return null
            val handle = DwtShiftAddNative.createShiftAdd(
                reference.width,
                reference.height,
                reference.channels,
                reference.pixels,
                metrics.noise,
                metrics.fwhm,
                metrics.hasFlux,
                metrics.flux
            )
            if (handle == 0L) return null
            return NativeShiftAddStackAccumulator(
                handle,
                reference.width,
                reference.height,
                reference.channels
            )
        }
    }
}

internal object DwtShiftAddNative {
    val available: Boolean = try {
        System.loadLibrary("dwt_stack_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun createShiftAdd(
        width: Int,
        height: Int,
        channels: Int,
        reference: FloatArray,
        noise: Double,
        fwhm: Double,
        hasFlux: Boolean,
        flux: Double
    ): Long

    external fun accumulateShiftAdd(
        handle: Long,
        pixels: FloatArray,
        width: Int,
        height: Int,
        channels: Int,
        scale: Double,
        theta: Double,
        tx: Double,
        ty: Double,
        noise: Double,
        fwhm: Double,
        hasFlux: Boolean,
        flux: Double,
        sigmaThreshold: Double,
        warmupSamples: Int,
        cancelled: DwtCancelCheck
    ): Int

    external fun readShiftAddRows(
        handle: Long,
        firstRow: Int,
        rowCount: Int,
        mean: FloatArray,
        m2: FloatArray?,
        coverage: ShortArray
    ): Long

    external fun releaseShiftAddM2(handle: Long)
    external fun releaseShiftAdd(handle: Long)
    external fun shiftAddRejectedSamples(handle: Long): Long
    external fun shiftAddAcceptedFrames(handle: Long): Long
}
