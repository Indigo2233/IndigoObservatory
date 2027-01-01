package com.indigo.mobileobservatory.domain

import org.json.JSONArray
import org.json.JSONObject

internal object ObservatoryDomainNative {
    val available: Boolean = try {
        System.loadLibrary("observatory_domain_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic external fun imuPose(data: DoubleArray): Boolean
    @JvmStatic external fun poseDistanceDeg(data: DoubleArray): Double

    @JvmStatic
    external fun execute(operation: String, inputJson: String): String

    @JvmStatic
    external fun starQualitySample(data: ByteArray, inputJson: String): String

    /** Populates the caller-owned motion state without serializing each IMU event. */
    @JvmStatic
    external fun motionStep(operation: Int, state: DoubleArray, timestamp: Long, rate: Double, flag: Boolean): Int

    /** Fixed TAN coefficients are parsed by Rust once and reused by the overlay. */
    @JvmStatic
    external fun projectWcs(coefficients: DoubleArray, operation: Int, x: Double, y: Double): DoubleArray?

    @JvmStatic
    external fun sampleOpticalPsf(
        data: ByteArray, width: Int, height: Int, bytesPerPixel: Int, bayer: Boolean,
        bigEndian: Boolean, centers: DoubleArray?
    ): DoubleArray?

    @JvmStatic
    external fun extractStars(
        pixels: FloatArray,
        width: Int,
        height: Int,
        maxStars: Int,
        gridCellPx: Int,
        sigmaK: Float,
        fovWidthDeg: Double,
        fovHeightDeg: Double
    ): String

    @JvmStatic
    external fun frameToFloatPixels(
        data: ByteArray,
        pixelCount: Int,
        bytesPerPixel: Int,
        mono8: Boolean
    ): FloatArray

    @JvmStatic
    external fun extractHorizonRidge(
        luma: ByteArray,
        blueChroma: ByteArray?,
        width: Int,
        height: Int,
        pitchDeg: Double,
        rollDeg: Double,
        relativeAzimuthDeg: Double,
        hfovDeg: Double,
        vfovDeg: Double
    ): String
}

internal fun callObservatoryDomain(operation: String, input: JSONObject): Any? {
    check(ObservatoryDomainNative.available) {
        "Observatory domain Rust library is unavailable"
    }
    val response = try {
        JSONObject(ObservatoryDomainNative.execute(operation, input.toString()))
    } catch (failure: LinkageError) {
        throw IllegalStateException("Observatory domain Rust library is unavailable", failure)
    }
    if (!response.optBoolean("ok", false)) {
        throw IllegalArgumentException(response.optString("error", "Observatory domain call failed"))
    }
    return response.opt("value").takeUnless { it == JSONObject.NULL }
}

/** Only the opt-in focus-field recorder calls this with a private linear exposure. */
internal fun callObservatoryDomainFocusSample(data: ByteArray, request: JSONObject): JSONObject {
    check(ObservatoryDomainNative.available) { "Observatory domain Rust library is unavailable" }
    val response = try {
        JSONObject(ObservatoryDomainNative.starQualitySample(data, request.toString()))
    } catch (failure: LinkageError) {
        throw IllegalStateException("Observatory domain Rust library is unavailable", failure)
    }
    require(response.optBoolean("ok", false)) {
        response.optString("error", "Focus field sampling failed")
    }
    return response.getJSONObject("value")
}

internal fun callObservatoryDomainStarExtraction(
    pixels: FloatArray,
    width: Int,
    height: Int,
    maxStars: Int,
    gridCellPx: Int,
    sigmaK: Float,
    fovWidthDeg: Double?,
    fovHeightDeg: Double?
): JSONObject {
    check(ObservatoryDomainNative.available) {
        "Observatory domain Rust library is unavailable"
    }
    val response = try {
        JSONObject(
            ObservatoryDomainNative.extractStars(
                pixels,
                width,
                height,
                maxStars,
                gridCellPx,
                sigmaK,
                fovWidthDeg ?: Double.NaN,
                fovHeightDeg ?: Double.NaN
            )
        )
    } catch (failure: LinkageError) {
        throw IllegalStateException("Observatory domain Rust library is unavailable", failure)
    }
    if (!response.optBoolean("ok", false)) {
        throw IllegalArgumentException(
            response.optString("error", "Observatory star extraction failed")
        )
    }
    return requireNotNull(response.optJSONObject("value"))
}

internal fun callObservatoryDomainFrameToFloatPixels(
    data: ByteArray,
    pixelCount: Int,
    bytesPerPixel: Int,
    mono8: Boolean
): FloatArray {
    check(ObservatoryDomainNative.available) {
        "Observatory domain Rust library is unavailable"
    }
    return try {
        ObservatoryDomainNative.frameToFloatPixels(data, pixelCount, bytesPerPixel, mono8)
    } catch (failure: LinkageError) {
        throw IllegalStateException("Observatory domain Rust library is unavailable", failure)
    }
}

internal fun callObservatoryDomainHorizonRidge(
    luma: ByteArray,
    blueChroma: ByteArray?,
    width: Int,
    height: Int,
    pitchDeg: Double,
    rollDeg: Double,
    relativeAzimuthDeg: Double,
    hfovDeg: Double,
    vfovDeg: Double
): JSONObject {
    check(ObservatoryDomainNative.available) {
        "Observatory domain Rust library is unavailable"
    }
    val response = try {
        JSONObject(
            ObservatoryDomainNative.extractHorizonRidge(
                luma,
                blueChroma,
                width,
                height,
                pitchDeg,
                rollDeg,
                relativeAzimuthDeg,
                hfovDeg,
                vfovDeg
            )
        )
    } catch (failure: LinkageError) {
        throw IllegalStateException("Observatory domain Rust library is unavailable", failure)
    }
    if (!response.optBoolean("ok", false)) {
        throw IllegalArgumentException(
            response.optString("error", "Observatory horizon ridge extraction failed")
        )
    }
    return requireNotNull(response.optJSONObject("value"))
}

internal fun ByteArray.toObservatoryJson(): JSONArray = JSONArray().also { array ->
    forEach { array.put(it.toInt() and 0xFF) }
}

internal fun Any?.observatoryBytes(): ByteArray {
    val array = this as? JSONArray
        ?: error("Observatory domain expected a byte array response")
    return ByteArray(array.length()) { index ->
        require(array.getInt(index) in 0..0xFF)
        array.getInt(index).toByte()
    }
}

internal fun Any?.observatoryObject(): JSONObject? =
    this as? JSONObject

internal fun Any?.observatoryString(): String? =
    takeUnless { it == null || it == JSONObject.NULL } as? String

internal fun Any?.observatoryInt(): Int? =
    (takeUnless { it == null || it == JSONObject.NULL } as? Number)?.toInt()

internal fun Any?.observatoryLong(): Long? =
    (takeUnless { it == null || it == JSONObject.NULL } as? Number)?.toLong()

internal fun Any?.observatoryDouble(): Double? =
    (takeUnless { it == null || it == JSONObject.NULL } as? Number)?.toDouble()

internal fun Any?.observatoryBoolean(): Boolean? =
    takeUnless { it == null || it == JSONObject.NULL } as? Boolean
