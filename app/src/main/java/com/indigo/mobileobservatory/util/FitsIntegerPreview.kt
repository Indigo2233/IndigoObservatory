package com.indigo.mobileobservatory.util

import com.indigo.mobileobservatory.recording.ImagingCancelCheck
import com.indigo.mobileobservatory.recording.ImagingCodecNative
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.concurrent.CancellationException

/**
 * Cached, pre-tone-map representation of an integer FITS preview.
 * Rust owns sample decoding, preview downsampling, Bayer interpolation and display transforms.
 */
class FitsIntegerPreview(
    val width: Int,
    val height: Int,
    val info: String,
    private val basePixels: IntArray,
    private val lp750Gains: FloatArray?
) {
    fun render(applyLp750: Boolean, cancelled: () -> Boolean = { false }): IntArray {
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        val output = basePixels.copyOf()
        check(
            ImagingCodecNative.fitsPreviewRender(
                basePixels,
                output,
                width,
                height,
                applyLp750,
                lp750Gains,
                ImagingCancelCheck {
                    if (cancelled()) throw CancellationException("FITS preview cancelled")
                    false
                }
            )
        ) { "Rust FITS preview render failed" }
        return output
    }
}

/** Decoder for conventional integer FITS files used by camera captures. */
object FitsIntegerPreviewDecoder {
    private const val MAX_BAYER_SIDE = 1600

    fun read(
        file: File,
        maximumBayerSide: Int = MAX_BAYER_SIDE,
        cancelled: () -> Boolean = { false }
    ): FitsIntegerPreview {
        require(maximumBayerSide > 0)
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        RandomAccessFile(file, "r").use { input ->
            val header = FitsHeaderParser.read(input)
            val sourceWidth = header.intValue("NAXIS1") ?: 0
            val sourceHeight = header.intValue("NAXIS2") ?: 0
            require(sourceWidth > 0 && sourceHeight > 0) {
                "Invalid FITS: ${sourceWidth}x$sourceHeight"
            }
            val bytesPerSample = when (header.intValue("BITPIX") ?: 16) {
                8 -> 1
                16 -> 2
                32, -32 -> 4
                else -> throw IllegalArgumentException(
                    "Unsupported FITS BITPIX=${header.intValue("BITPIX")}"
                )
            }
            val naxis = header.intValue("NAXIS") ?: 2
            val channels = if (naxis >= 3) header.intValue("NAXIS3") ?: 1 else 1
            require(channels > 0) { "Invalid FITS channel count" }
            val sourceSamples = sourceWidth.toLong() * sourceHeight * channels
            val dataBytes = sourceSamples * bytesPerSample
            require(dataBytes > 0 && header.dataOffset + dataBytes <= input.length()) {
                "Truncated FITS image data"
            }
            require(dataBytes <= Int.MAX_VALUE) { "FITS image is too large to preview" }
            val data = input.channel.map(
                FileChannel.MapMode.READ_ONLY,
                header.dataOffset,
                dataBytes
            )
            val bayerPattern = header["BAYERPAT"]?.trim()?.uppercase()
                ?.takeIf { it in setOf("RGGB", "GRBG", "GBRG", "BGGR") }
                .orEmpty()
            val decoded = ImagingCodecNative.fitsPreviewDecode(
                data,
                sourceWidth,
                sourceHeight,
                header.intValue("BITPIX") ?: 16,
                channels,
                header.doubleValue("BSCALE") ?: 1.0,
                header.doubleValue("BZERO") ?: 0.0,
                bayerPattern,
                maximumBayerSide,
                ImagingCancelCheck {
                    if (cancelled()) throw CancellationException("FITS preview cancelled")
                    false
                }
            )
            require(decoded.size >= 6) { "Invalid native FITS preview" }
            val width = decoded[0]
            val height = decoded[1]
            val gainCount = decoded[2]
            val basePixels = decoded.copyOfRange(6, decoded.size)
            require(basePixels.size >= width * height) { "Native FITS preview is truncated" }
            val gains = if (gainCount == 3) {
                FloatArray(3) { Float.fromBits(decoded[3 + it]) }
            } else {
                null
            }
            val type = when {
                channels > 1 -> " RGB"
                bayerPattern.isNotEmpty() -> " Bayer($bayerPattern)"
                else -> " Mono"
            }
            return FitsIntegerPreview(
                width,
                height,
                "${width}x${height} ${header.intValue("BITPIX")}bit$type",
                basePixels,
                gains
            )
        }
    }
}
