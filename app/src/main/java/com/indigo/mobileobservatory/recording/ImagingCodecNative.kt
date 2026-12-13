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
