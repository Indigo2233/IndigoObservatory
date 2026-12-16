package com.indigo.mobileobservatory.stacking

import java.util.concurrent.CancellationException

internal data class DwtFrameMetrics(
    val noise: Double,
    val fwhm: Double,
    val flux: Double,
    val hasFlux: Boolean
)

/**
 * Fixed-reference PWS and Drizzle accumulator. Kotlin owns only geometry checks, array transfer,
 * cancellation conversion and snapshot storage.
 */
internal class NativeDrizzleStackAccumulator private constructor(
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
        val rejected = DwtDrizzleNative.accumulateDrizzle(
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
        check(rejected >= 0) { "native_drizzle_accumulate:$rejected" }
        return rejected
    }

    override fun finish(releaseVariance: Boolean): DeepSkyAccumulatorResult {
        if (releaseVariance) DwtDrizzleNative.releaseDrizzleM2(handle)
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

    override fun readRows(firstRow: Int, rows: Int, mean: FloatArray, m2: FloatArray?, coverage: ShortArray) {
        require(firstRow >= 0 && rows > 0 && firstRow + rows <= height)
        require(mean.size >= width * rows * channels)
        require(m2 == null || m2.size >= width * rows * channels)
        require(coverage.size >= width * rows)
        check(
            DwtDrizzleNative.readDrizzleRows(
                handle,
                firstRow,
                rows,
                mean,
                m2,
                coverage
            ) >= 0
        ) { "native_drizzle_read" }
    }

    override fun rejectedPixelSamples(): Long = DwtDrizzleNative.drizzleRejectedSamples(handle)

    override fun acceptedFrames(): Long = DwtDrizzleNative.drizzleAcceptedFrames(handle)

    override fun close() {
        if (handle != 0L) {
            DwtDrizzleNative.releaseDrizzle(handle)
            handle = 0L
        }
        releaseBorrowedExport()
    }

    companion object {
        fun accumulatorBytes(width: Int, height: Int, channels: Int): Long =
            DeepSkyAccumulatorBackend.DRIZZLE.accumulatorBytes(width, height, channels)

        fun metrics(field: StarField): DwtFrameMetrics {
            val stars = field.stars.take(70)
            val encoded = checkNotNull(DwtDrizzleNative.metricsFromStars(
                DoubleArray(stars.size) { stars[it].radius },
                DoubleArray(stars.size) { stars[it].flux },
                field.noise
            )) { "native_drizzle_metrics" }
            check(encoded.size == 3) { "native_drizzle_metrics" }
            return DwtFrameMetrics(
                noise = field.noise,
                fwhm = encoded[0],
                flux = encoded[1],
                hasFlux = encoded[2] != 0.0
            )
        }

        fun create(
            reference: LinearImage,
            metrics: DwtFrameMetrics,
            pixFraction: Double = 1.0
        ): NativeDrizzleStackAccumulator? {
            if (!DwtDrizzleNative.available) return null
            val handle = DwtDrizzleNative.createDrizzle(
                reference.width,
                reference.height,
                reference.channels,
                reference.pixels,
                metrics.noise,
                metrics.fwhm,
                metrics.hasFlux,
                metrics.flux,
                pixFraction
            )
            if (handle == 0L) return null
            return NativeDrizzleStackAccumulator(
                handle,
                reference.width,
                reference.height,
                reference.channels
            )
        }
    }
}

internal object DwtDrizzleNative {
    val available: Boolean = try {
        System.loadLibrary("dwt_stack_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun metricsFromStars(
        radii: DoubleArray,
        fluxes: DoubleArray,
        noise: Double
    ): DoubleArray?

    external fun createDrizzle(
        width: Int,
        height: Int,
        channels: Int,
        reference: FloatArray,
        noise: Double,
        fwhm: Double,
        hasFlux: Boolean,
        flux: Double,
        pixFraction: Double
    ): Long

    external fun accumulateDrizzle(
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

    external fun readDrizzleRows(
        handle: Long,
        firstRow: Int,
        rowCount: Int,
        mean: FloatArray,
        m2: FloatArray?,
        coverage: ShortArray
    ): Long

    external fun releaseDrizzleM2(handle: Long)
    external fun releaseDrizzle(handle: Long)
    external fun drizzleRejectedSamples(handle: Long): Long
    external fun drizzleAcceptedFrames(handle: Long): Long
}
