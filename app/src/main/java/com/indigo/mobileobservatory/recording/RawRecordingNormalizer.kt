package com.indigo.mobileobservatory.recording

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.stacking.ChannelOrder
import com.indigo.mobileobservatory.stacking.PixelTraits
import com.indigo.mobileobservatory.stacking.SampleAlignment
import java.nio.ByteOrder

/** Canonical scientific recording bytes, before SER/PSER serialization.
 *
 * The default API returns an independent buffer. The recording queue may explicitly normalize
 * its exclusively owned copy in place; SDK/preview buffers must never use that API. Geometry is
 * unchanged. Samples are right-aligned, little-endian and RGB ordered.
 * CFA remains a mosaic: only its descriptor is shifted to the actual ROI origin. There is no
 * demosaic, white balance, display stretch or spatial binning here.
 */
object RawRecordingNormalizer {
    /** Also used when opening the writer so its header describes the subsequent normalized data. */
    fun canonicalFormat(format: PixelFormat, traits: PixelTraits): PixelFormat {
        validateTraits(format, traits)
        if (format.isRgb) return format
        val bits = traits.validBits ?: format.nativeBits
        if (format.isMono) return PixelFormat.valueOf("MONO$bits")
        val sensorRedX = if (format.name.startsWith("BAYER_GR") || format.name.startsWith("BAYER_BG")) 1 else 0
        val sensorRedY = if (format.name.startsWith("BAYER_GB") || format.name.startsWith("BAYER_BG")) 1 else 0
        val redX = sensorRedX xor (if (traits.bayerPatternAtOutput) 0 else traits.roiX and 1)
        val redY = sensorRedY xor (if (traits.bayerPatternAtOutput) 0 else traits.roiY and 1)
        val pattern = when {
            redY == 0 && redX == 0 -> "RG"
            redY == 0 -> "GR"
            redX == 0 -> "GB"
            else -> "BG"
        }
        return PixelFormat.valueOf("BAYER_$pattern$bits")
    }

    fun normalize(frame: FrameData, traits: PixelTraits): FrameData {
        return convert(frame, traits, null, allowAlias = false)
    }

    /** Reuse caller-owned destination storage; it must not alias the camera's input array. */
    fun normalizeInto(frame: FrameData, traits: PixelTraits, destination: ByteArray): FrameData {
        require(destination !== frame.data) { "Use normalizeOwnedInPlace only for an exclusively owned buffer" }
        return convert(frame, traits, destination, allowAlias = false)
    }

    /** Mutates only the queue's exclusively owned copy. No frame-sized allocation or scratch.
     * A failed conversion leaves this owned copy unusable and it must be discarded. */
    fun normalizeOwnedInPlace(frame: FrameData, traits: PixelTraits): FrameData =
        convert(frame, traits, frame.data, allowAlias = true)

    private fun convert(
        frame: FrameData,
        traits: PixelTraits,
        destinationBuffer: ByteArray?,
        allowAlias: Boolean
    ): FrameData {
        val outputFormat = canonicalFormat(frame.pixelFormat, traits)
        require(frame.width > 0 && frame.height > 0) { "Invalid raw recording dimensions" }
        val pixels = frame.width.toLong() * frame.height
        val inputBytes = frame.pixelFormat.bytesPerPixel
        require(pixels <= Int.MAX_VALUE / inputBytes) { "Raw recording frame exceeds buffer limit" }
        val expectedBytes = (pixels * inputBytes).toInt()
        require(frame.data.size >= expectedBytes) { "Truncated raw recording frame" }
        val bits = traits.validBits ?: frame.pixelFormat.nativeBits
        val inputSampleBytes = if (frame.pixelFormat.isHighBit) 2 else 1
        val outputSampleBytes = if (outputFormat.isHighBit) 2 else 1
        val channels = if (frame.pixelFormat.isRgb) 3 else 1
        val outputBytes = (pixels * outputFormat.bytesPerPixel).toInt()
        val output = destinationBuffer ?: ByteArray(outputBytes)
        require(output.size >= outputBytes) { "Raw recording destination is too small" }
        require(output !== frame.data || allowAlias) { "Raw recording source and destination alias" }
        require(output !== frame.data || outputSampleBytes <= inputSampleBytes) {
            "Raw recording in-place expansion is unsupported"
        }
        val little = traits.byteOrder == ByteOrder.LITTLE_ENDIAN
        check(RawRecordingNormalizerNative.available) {
            "Raw recording Rust library is unavailable"
        }
        val status = try {
            RawRecordingNormalizerNative.normalize(
                frame.data,
                output,
                pixels.toInt(),
                inputSampleBytes,
                outputSampleBytes,
                bits,
                outputFormat.nativeBits,
                channels,
                traits.alignment == SampleAlignment.LEFT,
                little,
                traits.channelOrder == ChannelOrder.BGR,
                allowAlias
            )
        } catch (_: LinkageError) {
            throw IllegalStateException("Raw recording Rust library is unavailable")
        }
        when (status) {
            RAW_RECORDING_NATIVE_OK -> Unit
            RAW_RECORDING_NATIVE_INVALID_INPUT ->
                throw IllegalArgumentException("Invalid raw recording sample or buffer")
            RAW_RECORDING_NATIVE_PANIC ->
                throw IllegalStateException("Raw recording Rust backend failed")
            else -> throw IllegalStateException("Unknown raw recording status $status")
        }
        return if (output === frame.data && outputFormat == frame.pixelFormat) frame
        else frame.copy(data = output, pixelFormat = outputFormat)
    }

    private fun validateTraits(format: PixelFormat, traits: PixelTraits) {
        require(traits.alignment != SampleAlignment.AUTO) { "Scientific recording requires an explicit camera sample alignment" }
        val bits = traits.validBits ?: format.nativeBits
        require(bits in listOf(8, 10, 12, 14, 16) && bits <= if (format.isHighBit) 16 else 8) {
            "Unsupported raw recording sample depth"
        }
        require(traits.roiX >= 0 && traits.roiY >= 0 && traits.binning >= 1) { "Invalid raw recording geometry" }
        require(!format.isBayer || traits.bayerPatternAtOutput || traits.binning % 2 == 1) {
            "Even Bayer hardware binning requires a verified output CFA or monochrome format"
        }
    }
}

internal const val RAW_RECORDING_NATIVE_OK = 0
internal const val RAW_RECORDING_NATIVE_INVALID_INPUT = -1
internal const val RAW_RECORDING_NATIVE_PANIC = -2

internal object RawRecordingNormalizerNative {
    val available: Boolean = try {
        System.loadLibrary("imaging_codec_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    external fun normalize(
        source: ByteArray,
        destination: ByteArray,
        pixels: Int,
        inputSampleBytes: Int,
        outputSampleBytes: Int,
        inputBits: Int,
        outputBits: Int,
        channels: Int,
        leftAligned: Boolean,
        littleEndian: Boolean,
        bgr: Boolean,
        allowAlias: Boolean
    ): Int
}
