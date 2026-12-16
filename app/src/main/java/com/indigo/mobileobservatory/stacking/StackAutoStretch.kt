package com.indigo.mobileobservatory.stacking

import com.indigo.mobileobservatory.recording.ImagingCancelCheck
import com.indigo.mobileobservatory.recording.ImagingCodecNative
import java.util.concurrent.CancellationException
import kotlin.math.min

/** A bounded display-only estimate. Kotlin performs only row and sample marshalling. */
object StackAutoStretch {
    private const val MAX_SAMPLES = 16_384

    fun estimate(
        linear: LinearSamples,
        current: StackProcessingParameters,
        weights: PixelWeights? = null,
        backgroundCache: BackgroundModelCache? = null,
        cancelled: () -> Boolean = { false }
    ): StackProcessingParameters? {
        require(weights == null || weights.size == linear.pixelCount)
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        if (cancelled()) throw CancellationException("Auto stretch cancelled")
        val background = if (current.background.enabled) {
            backgroundCache?.model(linear, current.background, cancelled)
                ?: BackgroundGradient.estimate(linear, current.background, cancelled)
        } else null
        val applied = background?.takeIf { it.applied }
        val handle = ImagingCodecNative.stackAutoStretchCreate(
            linear.width,
            linear.height,
            linear.channels,
            StackPostProcessor.parameterValues(current),
            StackPostProcessor.parameterFlags(current),
            applied?.coefficients?.flatten()?.toDoubleArray() ?: DoubleArray(0),
            applied?.channelAnchors?.toDoubleArray() ?: DoubleArray(0),
            applied?.strength ?: 0.0
        )
        check(handle != 0L) { "native_auto_stretch_create" }
        try {
            if (current.whiteBalanceEnabled && current.autoWhiteBalance && linear.channels == 3) {
                StackPostProcessor.processSourceRows(linear, cancelled) { rows, first, count ->
                    check(ImagingCodecNative.stackAutoStretchCollectRows(
                        handle,
                        rows,
                        first,
                        count,
                        ImagingCancelCheck { cancelled() }
                    )) { "native_auto_stretch_rows" }
                }
            }
            val gains = requireNotNull(ImagingCodecNative.stackAutoStretchFinishStats(handle)) {
                "native_auto_stretch_stats"
            }
            check(gains.size == 3) { "native_auto_stretch_stats" }

            val count = min(MAX_SAMPLES, linear.pixelCount)
            val indices = IntArray(count)
            val coverage = IntArray(count)
            val samples = FloatArray(count * linear.channels)
            for (i in 0 until count) {
                if (i and 1023 == 0 && cancelled()) {
                    throw CancellationException("Auto stretch cancelled")
                }
                val pixel = ((i.toLong() * linear.pixelCount + linear.pixelCount / 2) / count)
                    .toInt().coerceAtMost(linear.pixelCount - 1)
                indices[i] = pixel
                coverage[i] = weights?.countAt(pixel) ?: 1
                val source = pixel.toLong() * linear.channels
                for (channel in 0 until linear.channels) {
                    samples[i * linear.channels + channel] = linear.sample((source + channel).toInt())
                }
            }
            val result = ImagingCodecNative.stackAutoStretchEstimate(
                handle, samples, indices, coverage
            ) ?: return null
            if (result.isEmpty()) return null
            check(result.size == 4) { "native_auto_stretch_payload" }
            return current.copy(
                preset = if (current.preset == ProcessingPreset.RAW) {
                    ProcessingPreset.NATURAL
                } else current.preset,
                blackPoint = result[0],
                whitePoint = result[1],
                midtone = result[2],
                curve = result[3],
                brightness = 1.0,
                stretchEnabled = true
            )
        } finally {
            ImagingCodecNative.stackAutoStretchRelease(handle)
        }
    }
}
