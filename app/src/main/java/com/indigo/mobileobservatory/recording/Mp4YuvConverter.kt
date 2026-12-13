package com.indigo.mobileobservatory.recording

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.stacking.ChannelOrder
import com.indigo.mobileobservatory.stacking.PixelTraits
import com.indigo.mobileobservatory.stacking.SampleAlignment
import java.nio.ByteOrder

/**
 * Converts science frames into tightly packed NV12 (Y plane + interleaved UV).
 * Used by [Mp4Writer] before copying into a MediaCodec input Image or ByteBuffer.
 */
class Mp4YuvConverter {
    private var grey8: ByteArray = ByteArray(0)
    private var srcY: ByteArray = ByteArray(0)
    private var srcUv: ByteArray = ByteArray(0)
    private var dstY: ByteArray = ByteArray(0)
    private var dstUv: ByteArray = ByteArray(0)
    private val unusedA: ByteArray = ByteArray(0)
    private val unusedB: ByteArray = ByteArray(0)
    private val unusedC: ByteArray = ByteArray(0)
    internal var parallelBayerEnabled = true

    var wbRedGain = 1.0f
    var wbGreenGain = 1.0f
    var wbBlueGain = 1.0f

    fun convert(frame: FrameData, outW: Int, outH: Int, traits: PixelTraits? = null): Nv12Frame {
        val srcW = frame.width
        val srcH = frame.height
        val sourcePixels = planeSize(srcW, srcH)
        val sourceUvSize = uvSize(srcW, srcH)
        val scaling = srcW != outW || srcH != outH
        val outputPixels = if (scaling) planeSize(outW, outH) else 0
        val outputUvSize = if (scaling) uvSize(outW, outH) else 0

        srcY = ensure(srcY, sourcePixels)
        srcUv = ensure(srcUv, sourceUvSize)
        if (frame.pixelFormat.isBayer) grey8 = ensure(grey8, sourcePixels)
        if (scaling) {
            dstY = ensure(dstY, outputPixels)
            dstUv = ensure(dstUv, outputUvSize)
        }

        val kind = when {
            frame.pixelFormat.isRgb -> MP4_YUV_KIND_RGB
            frame.pixelFormat.isBayer -> MP4_YUV_KIND_BAYER
            else -> MP4_YUV_KIND_MONO
        }
        val phase = when {
            !frame.pixelFormat.isBayer -> 0
            frame.pixelFormat.name.startsWith("BAYER_RG") -> 0
            frame.pixelFormat.name.startsWith("BAYER_GR") -> 1
            frame.pixelFormat.name.startsWith("BAYER_GB") -> 2
            else -> 3
        }
        check(Mp4YuvConverterNative.available) {
            "MP4 YUV Rust library is unavailable"
        }
        val status = try {
            Mp4YuvConverterNative.convert(
                frame.data,
                srcY,
                srcUv,
                if (kind == MP4_YUV_KIND_BAYER) grey8 else unusedA,
                if (scaling) dstY else unusedB,
                if (scaling) dstUv else unusedC,
                srcW,
                srcH,
                outW,
                outH,
                kind,
                frame.pixelFormat.isHighBit,
                traits?.validBits ?: frame.pixelFormat.nativeBits,
                traits?.alignment == SampleAlignment.LEFT,
                traits?.byteOrder == ByteOrder.BIG_ENDIAN,
                traits?.channelOrder == ChannelOrder.BGR,
                wbRedGain,
                wbGreenGain,
                wbBlueGain,
                phase,
                parallelBayerEnabled
            )
        } catch (_: LinkageError) {
            throw IllegalStateException("MP4 YUV Rust library is unavailable")
        }
        when (status) {
            MP4_YUV_NATIVE_OK -> Unit
            MP4_YUV_NATIVE_INVALID_INPUT ->
                throw IllegalArgumentException("Invalid MP4 YUV conversion input")
            MP4_YUV_NATIVE_PANIC ->
                throw IllegalStateException("MP4 YUV Rust backend failed")
            else -> throw IllegalStateException("Unknown MP4 YUV status $status")
        }
        return if (scaling) Nv12Frame(dstY, dstUv, outW, outH)
        else Nv12Frame(srcY, srcUv, outW, outH)
    }

    private fun planeSize(width: Int, height: Int): Int {
        require(width > 0 && height > 0) { "MP4 frame dimensions must be positive" }
        val size = width.toLong() * height
        require(size <= Int.MAX_VALUE) { "MP4 frame exceeds buffer limit" }
        return size.toInt()
    }

    private fun uvSize(width: Int, height: Int): Int {
        require(width > 0 && height > 0) { "MP4 frame dimensions must be positive" }
        val size = width.toLong() * ((height.toLong() + 1) / 2)
        require(size <= Int.MAX_VALUE) { "MP4 chroma plane exceeds buffer limit" }
        return size.toInt()
    }

    private fun ensure(buffer: ByteArray, size: Int): ByteArray =
        if (buffer.size >= size) buffer else ByteArray(size)
}

internal const val MP4_YUV_KIND_MONO = 0
internal const val MP4_YUV_KIND_RGB = 1
internal const val MP4_YUV_KIND_BAYER = 2
internal const val MP4_YUV_NATIVE_OK = 0
internal const val MP4_YUV_NATIVE_INVALID_INPUT = -1
internal const val MP4_YUV_NATIVE_PANIC = -2

internal object Mp4YuvConverterNative {
    val available: Boolean = try {
        System.loadLibrary("imaging_codec_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    @Suppress("LongParameterList")
    external fun convert(
        source: ByteArray,
        outputY: ByteArray,
        outputUv: ByteArray,
        grey: ByteArray,
        destinationY: ByteArray,
        destinationUv: ByteArray,
        width: Int,
        height: Int,
        outputWidth: Int,
        outputHeight: Int,
        kind: Int,
        highBit: Boolean,
        displayBits: Int,
        leftAligned: Boolean,
        bigEndian: Boolean,
        bgr: Boolean,
        redGain: Float,
        greenGain: Float,
        blueGain: Float,
        phase: Int,
        parallelBayer: Boolean
    ): Int
}

data class Nv12Frame(
    val y: ByteArray,
    val uv: ByteArray,
    val width: Int,
    val height: Int
)
