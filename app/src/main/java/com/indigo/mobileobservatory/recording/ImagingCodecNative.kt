package com.indigo.mobileobservatory.recording

internal object ImagingCodecNative {
    val available: Boolean = try {
        System.loadLibrary("imaging_codec_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun pserPack(source: ByteArray, bits: Int, pixelCount: Int): ByteArray
    external fun pserUnpack(
        source: ByteArray,
        bits: Int,
        pixelCount: Int,
        cancelled: ImagingCancelCheck
    ): ByteArray
    external fun serUnpackRegion(
        source: ByteArray,
        bitOffset: Int,
        count: Int,
        bits: Int
    ): ByteArray

    external fun fitsSamples(
        source: ByteArray,
        sourceOffset: Int,
        count: Int,
        frameBytesPerPixel: Int,
        targetBits: Int
    ): ByteArray

    external fun fitsHeader(cards: Array<String>): ByteArray

    external fun bayerDemosaic8(
        source: IntArray,
        output: IntArray,
        width: Int,
        height: Int,
        pattern: Int,
        directional: Boolean
    ): Boolean

    external fun fitsWindow(
        values: IntArray,
        lowFraction: Double,
        highFraction: Double
    ): IntArray

    external fun applyDisplayToneCurve(
        pixels: IntArray,
        gamma: Float,
        cancelled: ImagingCancelCheck
    ): Boolean

    external fun fitsPreviewDecode(
        data: java.nio.ByteBuffer,
        sourceWidth: Int,
        sourceHeight: Int,
        bitpix: Int,
        channels: Int,
        bscale: Double,
        bzero: Double,
        bayerPattern: String,
        maximumBayerSide: Int,
        cancelled: ImagingCancelCheck
    ): IntArray

    external fun fitsPreviewRender(
        basePixels: IntArray,
        output: IntArray,
        width: Int,
        height: Int,
        applyLp700: Boolean,
        gains: FloatArray?,
        cancelled: ImagingCancelCheck
    ): Boolean

    external fun lp700ApplyToArgb(
        pixels: IntArray,
        gains: FloatArray?,
        recipe: FloatArray?,
        cancelled: ImagingCancelCheck
    ): FloatArray

    external fun lp700MapLinearRgb(
        source: FloatArray,
        width: Int,
        cancelled: ImagingCancelCheck
    ): FloatArray

    external fun lp700ApplyBackgroundWhiteBalance(
        pixels: IntArray,
        background: FloatArray?,
        cancelled: ImagingCancelCheck
    ): FloatArray

    external fun astapGrayWritePixels(
        sourcePath: String,
        targetPath: String,
        dataOffset: Long,
        width: Int,
        height: Int,
        bytesPerPixel: Int,
        bzero: Double,
        pattern: Int,
        cancelled: ImagingCancelCheck
    )

    external fun astapSum2WritePixels(
        sourcePath: String,
        targetPath: String,
        dataOffset: Long,
        width: Int,
        height: Int,
        sourceBytesPerPixel: Int,
        outputBitpix: Int,
        cancelled: ImagingCancelCheck
    )

    external fun stackProcessFull(
        source: FloatArray,
        output: FloatArray,
        width: Int,
        height: Int,
        channels: Int,
        parameters: DoubleArray,
        flags: IntArray,
        backgroundCoefficients: DoubleArray,
        backgroundAnchors: DoubleArray,
        backgroundStrength: Double,
        cancelled: ImagingCancelCheck
    ): DoubleArray

    external fun serHeader(
        pser: Boolean,
        colorId: Int,
        width: Int,
        height: Int,
        bitDepth: Int,
        frameCount: Int,
        observer: String,
        instrument: String,
        telescope: String,
        fileTime: Long
    ): ByteArray

    external fun parseSerHeader(header: ByteArray, fileLength: Long): LongArray
}

internal fun interface ImagingCancelCheck {
    fun isCancelled(): Boolean
}
