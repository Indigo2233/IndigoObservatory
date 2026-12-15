package com.indigo.mobileobservatory.guide

/** PHD2-compatible filter parameters in guide pixels and seconds. */
data class GuideFilterParameters(
    val hysteresis: Double = .1,
    val slopeWeight: Double = 5.0,
    val fastSwitch: Boolean = true,
    val predictionGain: Double = .5,
    val periodSeconds: Double = 200.0,
    val estimatePeriod: Boolean = true,
    val exposureFactor: Double = 2.0
)

/** Native PHD2 filter state. All numerical history remains inside Rust. */
internal class Phd2GuideFilter(private val ra: Boolean) {
    private val state = NativeFilterState().also { state ->
        NativePhd2.load()
        state.attach(NativePhd2.createFilter(ra))
    }
    internal val nativeHandle: Long get() = state.nativeHandle

    @Synchronized
    fun reset() = state.use(NativePhd2::resetFilter)

    @Synchronized
    fun result(
        input: Double,
        algorithm: GuideAlgorithm,
        aggression: Double,
        minMove: Double,
        parameters: GuideFilterParameters,
        snr: Double,
        exposureSeconds: Double,
        timestampSeconds: Double
    ): Double = state.use { handle ->
        NativePhd2.filterResult(
            handle,
            input,
            algorithm.ordinal,
            aggression,
            minMove,
            parameters.hysteresis,
            parameters.slopeWeight,
            parameters.fastSwitch,
            parameters.predictionGain,
            parameters.periodSeconds,
            parameters.estimatePeriod,
            parameters.exposureFactor,
            snr,
            exposureSeconds,
            timestampSeconds
        )
    }

    @Synchronized
    fun close() = state.close()

    private class NativeFilterState {
        private var handle = 0L

        fun attach(value: Long) {
            check(value != 0L) { "Unable to create PHD2 guide filter" }
            handle = value
        }

        fun <T> use(block: (Long) -> T): T {
            check(handle != 0L) { "PHD2 guide filter is closed" }
            return block(handle)
        }

        val nativeHandle: Long get() {
            check(handle != 0L) { "PHD2 guide filter is closed" }
            return handle
        }

        fun close() {
            if (handle != 0L) {
                NativePhd2.destroyFilter(handle)
                handle = 0L
            }
        }
    }
}

internal object NativePhd2 {
    private var loaded = false

    @Synchronized
    fun load() {
        if (!loaded) {
            System.loadLibrary("phd2_guiding")
            loaded = true
        }
    }

    external fun detectStars(
        data: ByteArray,
        width: Int,
        height: Int,
        bytesPerPixel: Int,
        nativeBits: Int,
        bayer: Boolean,
        rgbMode: Int,
        maxStars: Int,
        saturationLevel: Int,
        preferredX: Double,
        preferredY: Double,
        includeRejected: Boolean
    ): FloatArray
    external fun starFind(
        data: ByteArray,
        width: Int,
        height: Int,
        bytesPerPixel: Int,
        nativeBits: Int,
        bayer: Boolean,
        rgbMode: Int,
        baseX: Int,
        baseY: Int,
        search: Int,
        maxADU: Int,
        minHFD: Double,
        maxHFD: Double
    ): DoubleArray
    external fun matchShift(reference: FloatArray, current: FloatArray, primary: FloatArray): DoubleArray
    external fun trackedShift(
        massHandle: Long,
        reference: FloatArray,
        current: FloatArray,
        primary: FloatArray,
        exposureMs: Int,
        nowMs: Long
    ): DoubleArray
    external fun matchStar(reference: FloatArray, current: FloatArray, searchRadiusPx: Float): FloatArray
    external fun referenceStars(primary: FloatArray, stars: FloatArray, multiStar: Boolean): FloatArray
    external fun usableStars(stars: FloatArray, allowSaturated: Boolean): FloatArray
    external fun autoSelectStar(stars: FloatArray): FloatArray
    external fun projectError(
        eastXPerMs: Float,
        eastYPerMs: Float,
        northXPerMs: Float,
        northYPerMs: Float,
        decBacklashMs: Int,
        dx: Float,
        dy: Float
    ): DoubleArray
    external fun rms(raValues: FloatArray, decValues: FloatArray): DoubleArray
    external fun ditherSettled(
        timestamps: LongArray,
        raErrors: FloatArray,
        decErrors: FloatArray,
        raCorrections: FloatArray,
        decCorrections: FloatArray,
        startedMs: Long,
        raMinMovePx: Float,
        decMinMovePx: Float
    ): Boolean

    external fun createFilter(ra: Boolean): Long
    external fun destroyFilter(handle: Long)
    external fun resetFilter(handle: Long)
    external fun filterResult(
        handle: Long,
        input: Double,
        algorithm: Int,
        aggression: Double,
        minMove: Double,
        hysteresis: Double,
        slopeWeight: Double,
        fastSwitch: Boolean,
        predictionGain: Double,
        periodSeconds: Double,
        estimatePeriod: Boolean,
        exposureFactor: Double,
        snr: Double,
        exposureSeconds: Double,
        timestampSeconds: Double
    ): Double
    external fun solveCorrection(
        raFilterHandle: Long,
        decFilterHandle: Long,
        backlashHandle: Long,
        eastXPerMs: Float,
        eastYPerMs: Float,
        northXPerMs: Float,
        northYPerMs: Float,
        calibrationBacklashMs: Int,
        dx: Float,
        dy: Float,
        algorithm: Int,
        raAggressiveness: Float,
        decAggressiveness: Float,
        minMovePx: Float,
        backlashEnabled: Boolean,
        reverseRa: Boolean,
        reverseDec: Boolean,
        decAlgorithm: Int,
        decMinMovePx: Float,
        raHysteresis: Double,
        raSlopeWeight: Double,
        raFastSwitch: Boolean,
        raPredictionGain: Double,
        raPeriodSeconds: Double,
        raEstimatePeriod: Boolean,
        raExposureFactor: Double,
        decHysteresis: Double,
        decSlopeWeight: Double,
        decFastSwitch: Boolean,
        decPredictionGain: Double,
        decPeriodSeconds: Double,
        decEstimatePeriod: Boolean,
        decExposureFactor: Double,
        snr: Float,
        exposureSeconds: Double,
        timestampSeconds: Double,
        maxRaPulseMs: Int,
        maxDecPulseMs: Int
    ): DoubleArray

    external fun createMassChecker(): Long
    external fun destroyMassChecker(handle: Long)
    external fun resetMassChecker(handle: Long)
    external fun setMassExposure(handle: Long, milliseconds: Int, automatic: Boolean)
    external fun checkMass(handle: Long, mass: Double, threshold: Double): DoubleArray
    external fun appendMass(handle: Long, mass: Double, nowMs: Long)

    external fun createBacklash(): Long
    external fun destroyBacklash(handle: Long)
    external fun resetBacklash(handle: Long)
    external fun acceptBacklashDirection(handle: Long, direction: Int)
    external fun backlashPulse(handle: Long, baseMs: Int, direction: Int, backlashMs: Int, enabled: Boolean): Int

    external fun measureProfile(
        data: ByteArray,
        width: Int,
        height: Int,
        bytesPerPixel: Int,
        nativeBits: Int,
        bayer: Boolean,
        rgbMode: Int,
        star: FloatArray,
        saturationLevel: Int
    ): DoubleArray
    external fun renderStarView(
        pixels: FloatArray,
        width: Int,
        height: Int,
        bayer: Boolean,
        raw: Boolean,
        scale: Int
    ): DoubleArray

    external fun calibrationPulseMs(
        steps: Int,
        distancePx: Float,
        initialPulseMs: Int,
        arcsecPerPixel: Double,
        guideRateSidereal: Float,
        declinationDeg: Float
    ): Int
    external fun createCalibration(
        steps: Int,
        distancePx: Float,
        initialPulseMs: Int,
        arcsecPerPixel: Double,
        guideRateSidereal: Float,
        declinationDeg: Float
    ): Long
    external fun destroyCalibration(handle: Long)
    external fun calibrationStart(handle: Long, stars: FloatArray): DoubleArray
    external fun calibrationAdvance(handle: Long, stars: FloatArray): DoubleArray
}
