package com.indigo.mobileobservatory.camera

import com.indigo.mobileobservatory.stacking.PixelTraits
import java.nio.ByteOrder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Host-side average binning used when the camera cannot do the requested factor.
 * Bayer frames average each CFA phase separately, never mix colours into a labelled mosaic.
 */
class SoftwareBinning(
    poolCapacity: Int = 8
) {
    private val pool = ReusableByteArrayPool(poolCapacity)
    private val owned = Collections.newSetFromMap(ConcurrentHashMap<ByteArray, Boolean>())

    @Volatile
    var factor: Int = 1

    fun apply(frame: FrameData, traits: PixelTraits? = null, bin: Int = factor): FrameData {
        if (bin <= 1) return frame
        val outW = frame.width / bin
        val outH = frame.height / bin
        if (outW < 1 || outH < 1) return frame
        val bpp = frame.pixelFormat.bytesPerPixel
        val littleEndian = traits?.byteOrder != ByteOrder.BIG_ENDIAN
        val outSize = outW * outH * bpp
        val dst = pool.acquire(outSize)
        owned.add(dst)
        try {
            check(SoftwareBinningNative.available) {
                "Software binning Rust library is unavailable"
            }
            val status = try {
                SoftwareBinningNative.bin(
                    frame.data,
                    dst,
                    frame.width,
                    frame.height,
                    outW,
                    outH,
                    bin,
                    bpp,
                    frame.pixelFormat.isBayer,
                    littleEndian
                )
            } catch (_: LinkageError) {
                throw IllegalStateException("Software binning Rust library is unavailable")
            }
            when (status) {
                SOFTWARE_BINNING_NATIVE_OK -> Unit
                SOFTWARE_BINNING_NATIVE_INVALID_INPUT ->
                    throw IllegalArgumentException("Invalid software binning input")
                SOFTWARE_BINNING_NATIVE_PANIC ->
                    throw IllegalStateException("Software binning Rust backend failed")
                else -> throw IllegalStateException("Unknown software binning status $status")
            }
        } catch (failure: Throwable) {
            owned.remove(dst)
            pool.release(dst)
            throw failure
        }
        return frame.copy(data = dst, width = outW, height = outH)
    }

    fun release(buffer: ByteArray): Boolean {
        if (!owned.remove(buffer)) return false
        pool.release(buffer)
        return true
    }
}

internal const val SOFTWARE_BINNING_NATIVE_OK = 0
internal const val SOFTWARE_BINNING_NATIVE_INVALID_INPUT = -1
internal const val SOFTWARE_BINNING_NATIVE_PANIC = -2

internal object SoftwareBinningNative {
    val available: Boolean = try {
        System.loadLibrary("imaging_codec_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    external fun bin(
        source: ByteArray,
        destination: ByteArray,
        sourceWidth: Int,
        sourceHeight: Int,
        outputWidth: Int,
        outputHeight: Int,
        bin: Int,
        bytesPerPixel: Int,
        bayer: Boolean,
        littleEndian: Boolean
    ): Int
}
