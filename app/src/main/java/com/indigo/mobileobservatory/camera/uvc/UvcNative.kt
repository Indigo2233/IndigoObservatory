package com.indigo.mobileobservatory.camera.uvc

/** Synchronous callbacks on the USB worker. Each frame owns a fresh JVM array. */
internal interface UvcCallback {
    fun cancelled(): Boolean
    fun event(message: String)
    fun mode(id: String, label: String)
    fun controls(details: String)
    fun frame(data: ByteArray, format: String, width: Int, height: Int, sequence: Long, monotonicNs: Long, metadata: String)
}

internal interface UvcPreviewCallback : UvcCallback {
    fun configured(
        modeId: String, ae: Int, exposure: LongArray, gain: LongArray, manual: Boolean, auto: Boolean
    )
}

internal object UvcNative {
    init {
        System.loadLibrary("indigo_uvc_jni")
    }

    external fun brightness(pixels: IntArray): String?

    /** Pack Android JPEG pixels as one luma byte or interleaved RGB bytes per pixel. */
    external fun luma(argb: IntArray, rgb24: Boolean): ByteArray?

    /** Returns [hardware exposure in µs, frame count, exceeds frame interval (0/1), applied total in µs] or null.
     * Pass -1 for an unknown step. The preview must still confirm the hardware readback. */
    external fun exposurePlan(
        requestedUs: Long, minUs: Long, maxUs: Long, stepUs: Long, interval100ns: Long, budgetMs: Long
    ): LongArray?

    /** Use native exposure when possible, otherwise divide the guide exposure into equal steps. */
    external fun guideExposurePlan(
        requestedUs: Long, minUs: Long, maxUs: Long, stepUs: Long, interval100ns: Long, budgetMs: Long
    ): LongArray?
    external fun guidePrimeUs(hardwareUs: Long, periodNs: Long): Long
    /** Null if a fresh guide sample can use the current stream, otherwise the reason to restart. */
    external fun guideReuseBlocker(
        exposureUs: Long, hardwareUs: Long, frames: Int, periodNs: Long, sinceRawNs: Long, sinceOutputNs: Long,
        sinceFirstRawNs: Long, priorPeriodNs: Long, sinceStartNs: Long, priorStartupNs: Long
    ): String?

    /** Decoded luma to linear little-endian MONO16. Transfer is UVC bTransferCharacteristics
     * plus bit 8 for studio-range Y. The same conversion precedes additive stacking.
     */
    external fun linearFrame(pixels: ByteArray, width: Int, height: Int, transfer: Int): ByteArray?

    /** One zeroed float plane (four bytes per pixel) and 121-entry history per exposure.
     * Start with -1 for a discarded baseline or -2 to count the first full exposure
     * after a verified guide restart. Then pass the count already summed. Returns
     * 1 on success, 0 on a repeated image or -1 on invalid state.
     */
    external fun burstAdd(
        sum: ByteArray, seen: LongArray, accepted: Int, pixels: ByteArray, width: Int, height: Int, transfer: Int
    ): Int

    /** One full-scale little-endian MONO16 image. No division by frame count. */
    external fun burstFinish(sum: ByteArray, frames: Int, width: Int, height: Int): ByteArray?

    external fun preview(
        fd: Int, callback: UvcPreviewCallback, modeId: String, ae: Int, exposureUs: Long, gain: Int,
        session: Long, experimental: Boolean, rgb24: Boolean, guide: Boolean, warmRestart: Boolean
    ): String

    /** Diagnostic only. Like preview, borrows the FD through native shutdown. */
    external fun run(
        fd: Int, callback: UvcCallback, modeId: String, ae: Int, exposureUs: Long, gain: Int,
        session: Long, experimental: Boolean
    ): String
}
