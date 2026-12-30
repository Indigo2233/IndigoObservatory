package com.indigo.mobileobservatory.camera.uvc

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbDeviceConnection
import com.indigo.mobileobservatory.camera.FloatRange
import com.indigo.mobileobservatory.camera.PixelFormat

/** Exposure is in microseconds. Gain is a device-native value with no assumed dB scale. */
data class UvcControl(
    val current: Long?,
    val min: Long?,
    val max: Long?,
    val step: Long?,
    val defaultValue: Long?,
    val canSet: Boolean
) {
    internal fun range(): FloatRange {
        // The generic Camera interface has no "unknown" range. Collapse missing limits
        // to the current value. UVC controls use the nullable fields directly.
        val value = current?.toFloat() ?: 0f
        return FloatRange(min?.toFloat() ?: value, max?.toFloat() ?: value, value)
    }

    internal companion object {
        fun from(values: LongArray): UvcControl {
            require(values.size == 6) { "Incomplete USB control readback" }
            fun value(index: Int) = values[index].takeIf { it >= 0 }
            return UvcControl(value(0), value(1), value(2), value(3), value(4), values[5] == 1L)
        }
    }
}

/** Verified at stream startup. AE is the device bitmap value, or -1 when unknown.
 * Manual/auto describe available policies. These samples do not measure integration time.
 */
data class UvcReadback(
    val modeId: String,
    val ae: Int,
    val manual: Boolean,
    val auto: Boolean,
    val exposure: UvcControl,
    val gain: UvcControl,
    val generation: Long,
    val exposurePlan: UvcExposurePlan? = null,
    val pixelFormat: PixelFormat = PixelFormat.MONO16
) {
    val experimental get() = exposurePlan?.experimental == true
}

/** Application exposure and the settings to confirm on the physical camera. */
data class UvcExposurePlan(
    val requestedUs: Long,
    val hardwareUs: Long,
    val frames: Int,
    val experimental: Boolean,
    val appliedUs: Long
) {
    val isStacked get() = frames > 1
}

internal data class UvcRequest(
    val modeId: String = "",
    val ae: Int = 0,
    val gain: Int? = null,
    val exposurePlan: UvcExposurePlan? = null,
    val rgb24: Boolean = false,
    val guide: Boolean = false,
    val warmRestart: Boolean = false
) {
    val exposureUs get() = exposurePlan?.hardwareUs
}

internal fun interface UvcStream {
    suspend fun run(request: UvcRequest, generation: Long, callback: UvcPreviewCallback): String
}

internal fun usbStream(attachment: UvcAttachment, open: () -> UsbDeviceConnection?) = UvcStream { request, generation, callback ->
    // Permission and attachment selection are owned by the camera manager. Recheck
    // permission and reopen the same attachment on every stream configuration.
    UvcReader.shared.run(
        path = attachment.path,
        authorize = { if (callback.cancelled()) "Stopped" else null },
        open = open,
        close = UsbDeviceConnection::close,
        waitForClose = true
    ) { connection ->
        val fd = connection.fileDescriptor
        if (fd < 0) "Invalid USB descriptor" else UvcNative.preview(
            fd, callback, request.modeId, request.ae, request.exposureUs ?: -1L,
            request.gain ?: -1, generation, request.exposurePlan?.experimental == true, request.rgb24,
            request.guide, request.warmRestart
        )
    }
}

/** Per-stream scratch. BitmapFactory decodes JPEG and Rust packs luma or RGB. */
internal class UvcJpegDecoder {
    private var pixels = IntArray(0)

    fun decode(data: ByteArray, width: Int, height: Int, rgb24: Boolean = false): ByteArray? {
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        if (options.outWidth != width || options.outHeight != height || options.outMimeType != "image/jpeg") {
            return null
        }
        options.inJustDecodeBounds = false
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
        try {
            if (bitmap.width != width || bitmap.height != height) return null
            if (pixels.size != width * height) pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        } finally {
            bitmap.recycle()
        }
        return UvcNative.luma(pixels, rgb24)
    }
}
