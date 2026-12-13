package com.indigo.mobileobservatory.stacking

import java.nio.ByteBuffer
import java.util.concurrent.CancellationException

internal object NativeCalibration {
    val loaded: Boolean = try {
        System.loadLibrary("calibration_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    fun apply(
        src: FloatArray,
        dst: FloatArray,
        width: Int,
        height: Int,
        channels: Int,
        startOffset: Long,
        masterRowPitch: Long,
        subtraction: ByteBuffer?,
        flat: ByteBuffer?,
        cancelCheck: () -> Unit
    ): Boolean {
        if (!loaded) return false
        when (NativeCalibrationBridge.apply(
            src,
            dst,
            width,
            height,
            channels,
            startOffset,
            masterRowPitch,
            subtraction,
            flat,
            StackCancelCheck {
                cancelCheck()
                false
            }
        )) {
            0 -> return true
            // Invalid parameters, unsupported direct buffers and aliased arrays use the Kotlin path.
            -1 -> return false
            -2 -> throw IllegalArgumentException("calibration_nonfinite_light")
            -3 -> throw CancellationException("Calibration discarded")
            -4 -> throw IllegalArgumentException("calibration_nonfinite_output")
            else -> error("native_calibration")
        }
    }

    fun accumulateMean(
        output: FloatArray,
        source: FloatArray,
        divisor: Double,
        flatCounts: ShortArray?,
        preparedFlat: Boolean,
        cancelCheck: () -> Unit
    ): Int {
        check(loaded) { "native_calibration_unavailable" }
        val result = NativeCalibrationBridge.accumulateMean(
            output,
            source,
            divisor,
            flatCounts,
            preparedFlat,
            StackCancelCheck {
                cancelCheck()
                false
            }
        )
        when (result) {
            in 0..Int.MAX_VALUE -> return result
            -1 -> error("native_calibration")
            -3 -> throw CancellationException("Calibration discarded")
            -5 -> throw IllegalArgumentException("calibration_invalid_source")
            -6 -> throw IllegalArgumentException("calibration_frame_count")
            else -> error("native_calibration")
        }
    }

    fun normalizeFlat(
        output: FloatArray,
        flatCounts: ShortArray?,
        bias: ByteBuffer?,
        width: Int,
        channels: Int,
        bayer: Boolean,
        cancelCheck: () -> Unit
    ): Int {
        check(loaded) { "native_calibration_unavailable" }
        val result = NativeCalibrationBridge.normalizeFlat(
            output, flatCounts, bias, width, channels, bayer,
            StackCancelCheck {
                cancelCheck()
                false
            }
        )
        when (result) {
            in 0..Int.MAX_VALUE -> return result
            -1 -> error("native_calibration")
            -3 -> throw CancellationException("Calibration discarded")
            -6 -> throw IllegalArgumentException("calibration_invalid_flat_response")
            else -> error("native_calibration")
        }
    }

    fun validate(samples: FloatArray, flat: Boolean): Boolean {
        check(loaded) { "native_calibration_unavailable" }
        return NativeCalibrationBridge.validateHeap(samples, flat)
    }

    fun validate(samples: ByteBuffer, count: Int, flat: Boolean): Boolean {
        check(loaded) { "native_calibration_unavailable" }
        return NativeCalibrationBridge.validateDirect(samples, count, flat)
    }
}

private object NativeCalibrationBridge {
    external fun apply(
        src: FloatArray,
        dst: FloatArray,
        width: Int,
        height: Int,
        channels: Int,
        startOffset: Long,
        masterRowPitch: Long,
        subtraction: ByteBuffer?,
        flat: ByteBuffer?,
        cancelled: StackCancelCheck
    ): Int

    external fun accumulateMean(
        output: FloatArray,
        source: FloatArray,
        divisor: Double,
        flatCounts: ShortArray?,
        preparedFlat: Boolean,
        cancelled: StackCancelCheck
    ): Int

    external fun normalizeFlat(
        output: FloatArray,
        flatCounts: ShortArray?,
        bias: ByteBuffer?,
        width: Int,
        channels: Int,
        bayer: Boolean,
        cancelled: StackCancelCheck
    ): Int

    external fun validateHeap(samples: FloatArray, flat: Boolean): Boolean
    external fun validateDirect(samples: ByteBuffer, count: Int, flat: Boolean): Boolean
}
