package com.indigo.mobileobservatory.camera

import com.indigo.mobileobservatory.stacking.LinearPixelDecoder
import com.indigo.mobileobservatory.stacking.PixelRoi
import com.indigo.mobileobservatory.stacking.PixelTraits

enum class FocusTarget { STAR, PLANET }
enum class FocusIssue { NO_SIGNAL, SATURATED, INVALID_FRAME }

/** Star HFD in delivered pixels, or relative planetary edge sharpness. Brightness is linear % of full scale. */
data class FocusReading(val detail: Float?, val brightnessPercent: Float?, val issue: FocusIssue? = null)

private const val FOCUS_METER_NATIVE_OK = 0
private const val FOCUS_METER_NATIVE_INVALID = -1

internal object FocusMeterNative {
    val available: Boolean = try {
        System.loadLibrary("planetary_stack_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    @Suppress("LongParameterList")
    external fun measure(
        samples: FloatArray,
        result: DoubleArray,
        width: Int,
        height: Int,
        channels: Int,
        bayer: Boolean,
        validBits: Int,
        target: Int
    ): Int

    @JvmStatic
    external fun previewLuma16(argb: IntArray, width: Int, height: Int): ByteArray?
}

/** Preview-worker owned. Only the selected native region is decoded and measured by the Rust focus core. */
class FocusMeter {
    private val workspace = LinearPixelDecoder.SensorWorkspace()

    fun release() {
        workspace.release()
    }

    fun measure(frame: FrameData, traits: PixelTraits?, region: Roi, target: FocusTarget): FocusReading {
        if (frame.previewOnly || region.width !in MIN_EDGE..MAX_EDGE || region.height !in MIN_EDGE..MAX_EDGE ||
            region.x < 0 || region.y < 0 || region.x.toLong() + region.width > frame.width ||
            region.y.toLong() + region.height > frame.height ||
            frame.width.toLong() * frame.height > frame.data.size / frame.bytesPerPixel
        ) {
            return FocusReading(null, null, FocusIssue.INVALID_FRAME)
        }
        val format = frame.pixelFormat
        val sensor = try {
            LinearPixelDecoder.decodeSensorRegionBorrowed(
                frame.data,
                frame.width * if (format.isRgb) 3 else 1,
                PixelRoi(region.x, region.y, region.width, region.height),
                format,
                traits ?: PixelTraits(),
                workspace = workspace
            )
        } catch (_: IllegalArgumentException) {
            return FocusReading(null, null, FocusIssue.INVALID_FRAME)
        }
        check(FocusMeterNative.available) { "Focus meter Rust library is unavailable" }
        val result = DoubleArray(4)
        val status = FocusMeterNative.measure(
            sensor.pixels,
            result,
            sensor.width,
            sensor.height,
            sensor.channels,
            format.isBayer,
            traits?.validBits ?: format.nativeBits,
            when (target) {
                FocusTarget.STAR -> 0
                FocusTarget.PLANET -> 1
            }
        )
        when (status) {
            FOCUS_METER_NATIVE_OK -> Unit
            FOCUS_METER_NATIVE_INVALID -> return FocusReading(null, null, FocusIssue.INVALID_FRAME)
            else -> throw IllegalStateException("Focus meter Rust backend failed ($status)")
        }
        val issue = when (result[2].toInt()) {
            0 -> null
            1 -> FocusIssue.NO_SIGNAL
            2 -> FocusIssue.SATURATED
            3 -> FocusIssue.INVALID_FRAME
            else -> error("Unknown focus issue ${result[2]}")
        }
        return FocusReading(
            detail = result[0].takeUnless { it.isNaN() }?.toFloat(),
            brightnessPercent = result[1].takeUnless { it.isNaN() }?.toFloat(),
            issue = issue
        )
    }

    companion object {
        const val MIN_EDGE = 12
        const val MAX_EDGE = 256
    }
}
