package com.indigo.mobileobservatory.guide

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.mount.MountDirection
import kotlin.math.hypot

data class GuideStar(
    val x: Float,
    val y: Float,
    val snr: Float,
    val flux: Float = snr,
    val radiusPx: Float = Float.NaN,
    val saturated: Boolean = false,
    val hfdPx: Float = Float.NaN,
    val peakFraction: Float = Float.NaN
)

data class GuideCorrection(
    val dxPx: Float,
    val dyPx: Float,
    val raPulseMs: Int,
    val decPulseMs: Int,
    val raDirection: MountDirection?,
    val decDirection: MountDirection?
)

data class GuideHistoryPoint(
    val timestampMs: Long,
    val raErrorPx: Float,
    val decErrorPx: Float,
    val raPulseMs: Int = 0,
    val decPulseMs: Int = 0,
    val raCorrectionPx: Float = 0f,
    val decCorrectionPx: Float = 0f
)

internal fun ditherHasSettled(history: List<GuideHistoryPoint>, startedMs: Long, raMinMovePx: Float, decMinMovePx: Float): Boolean {
    NativePhd2.load()
    return NativePhd2.ditherSettled(
        history.map { it.timestampMs }.toLongArray(),
        history.map { it.raErrorPx }.toFloatArray(),
        history.map { it.decErrorPx }.toFloatArray(),
        history.map { it.raCorrectionPx }.toFloatArray(),
        history.map { it.decCorrectionPx }.toFloatArray(),
        startedMs,
        raMinMovePx,
        decMinMovePx
    )
}

enum class GuideAlgorithm {
    IDENTITY,
    HYSTERESIS,
    LOW_PASS,
    LOW_PASS_2,
    Z_FILTER,
    RESIST_SWITCH,
    PREDICTIVE_RA
}

enum class GuideCalibrationState {
    IDLE,
    RUNNING,
    COMPLETE,
    FAILED
}

data class GuideCalibration(
    val eastXPerMs: Float,
    val eastYPerMs: Float,
    val northXPerMs: Float,
    val northYPerMs: Float,
    val pulseMs: Int,
    val eastSteps: Int = 0,
    val northSteps: Int = 0,
    val eastTravelPx: Float = 0f,
    val northTravelPx: Float = 0f,
    val raBacklashMs: Int = 0,
    val decBacklashMs: Int = 0,
    val fitResidualPx: Float = 0f,
    val raReturnResidualPx: Float = 0f,
    val decReturnResidualPx: Float = 0f,
    val advisories: List<GuideCalibrationAdvisory> = emptyList()
) {
    val eastRatePxPerSec: Float get() = hypot(eastXPerMs, eastYPerMs) * 1000f
    val northRatePxPerSec: Float get() = hypot(northXPerMs, northYPerMs) * 1000f
}

data class GuideVector(val x: Float, val y: Float) {
    val length: Float get() = hypot(x, y)
}

data class GuideRms(val raPx: Float, val decPx: Float, val totalPx: Float)
data class GuideSolution(val raErrorPx: Float, val decErrorPx: Float, val correction: GuideCorrection)

enum class GuideFrameIssue { PRIMARY_LOST, MASS_CHANGE, MATCH_LOST }

/** JNI adapter for the Rust guide-domain implementation. */
class GuideModule : AutoCloseable {
    private val raFilterDelegate = lazy { Phd2GuideFilter(true) }
    private val decFilterDelegate = lazy { Phd2GuideFilter(false) }
    private val massCheckerDelegate = lazy { Phd2MassChecker() }
    private val raFilter by raFilterDelegate
    private val decFilter by decFilterDelegate
    private val massChecker by massCheckerDelegate
    @Volatile var lastFrameIssue: GuideFrameIssue? = null
        private set
    @Volatile var acceptedPrimary: GuideStar? = null
        private set

    @Synchronized fun resetTrackingQuality() { massChecker.reset(); lastFrameIssue = null; acceptedPrimary = null }

    /** Dropped frames preserve filter/GP history. A usable primary is required before any correction. */
    @Synchronized fun measureTrackedShift(reference: List<GuideStar>, current: List<GuideStar>, primary: GuideStar?,
        exposureMs: Int, nowMs: Long): GuideVector? {
        NativePhd2.load()
        val result = NativePhd2.trackedShift(
            massChecker.nativeHandle,
            reference.toNativePayload(),
            current.toNativePayload(),
            primary?.toNativePayload() ?: FloatArray(0),
            exposureMs,
            nowMs
        )
        require(result.size == 3) { "Invalid native tracked-shift payload" }
        lastFrameIssue = when (result[0].toInt()) {
            1 -> GuideFrameIssue.PRIMARY_LOST
            2 -> GuideFrameIssue.MASS_CHANGE
            3 -> GuideFrameIssue.MATCH_LOST
            else -> null
        }
        if (lastFrameIssue != null) return null
        acceptedPrimary = primary
        return GuideVector(result[1].toFloat(), result[2].toFloat())
    }

    fun detectStars(frame: FrameData, maxStars: Int = 16, saturationLevel: Int? = null,
        preferred: GuideStar? = null, includeRejected: Boolean = false): List<GuideStar> {
        if (frame.width < 16 || frame.height < 16) return emptyList()
        NativePhd2.load()
        val rgbMode = when (frame.pixelFormat) {
            PixelFormat.RGB24 -> 1
            PixelFormat.RGB48 -> 2
            else -> 0
        }
        val encoded = NativePhd2.detectStars(
            frame.data,
            frame.width,
            frame.height,
            frame.pixelFormat.bytesPerPixel,
            frame.pixelFormat.nativeBits,
            frame.pixelFormat.isBayer,
            rgbMode,
            maxStars,
            saturationLevel ?: -1,
            preferred?.x?.toDouble() ?: Double.NaN,
            preferred?.y?.toDouble() ?: Double.NaN,
            includeRejected
        )
        return encoded.toGuideStars()
    }

    /** Track an explicitly selected star without replacing it with a brighter neighbour. */
    fun matchStar(reference: GuideStar, current: List<GuideStar>, searchRadiusPx: Float = 60f): GuideStar? {
        NativePhd2.load()
        return NativePhd2.matchStar(
            reference.toNativePayload(),
            current.toNativePayload(),
            searchRadiusPx
        ).toGuideStars().firstOrNull()
    }

    fun referenceStars(primary: GuideStar, stars: List<GuideStar>, multiStar: Boolean): List<GuideStar> {
        NativePhd2.load()
        return NativePhd2.referenceStars(
            primary.toNativePayload(),
            stars.toNativePayload(),
            multiStar
        ).toGuideStars()
    }

    fun matchShift(reference: List<GuideStar>, current: List<GuideStar>, primary: GuideStar? = null): GuideVector? {
        NativePhd2.load()
        val result = NativePhd2.matchShift(
            reference.toNativePayload(),
            current.toNativePayload(),
            primary?.toNativePayload() ?: FloatArray(0)
        )
        return if (result.size == 2) GuideVector(result[0].toFloat(), result[1].toFloat()) else null
    }

    fun projectError(calibration: GuideCalibration, dx: Float, dy: Float): Pair<Float, Float>? {
        NativePhd2.load()
        val result = NativePhd2.projectError(
            calibration.eastXPerMs,
            calibration.eastYPerMs,
            calibration.northXPerMs,
            calibration.northYPerMs,
            calibration.decBacklashMs,
            dx,
            dy
        )
        return if (result.size == 2) result[0].toFloat() to result[1].toFloat() else null
    }

    @Synchronized
    fun filter(
        errorPx: Float,
        raAxis: Boolean,
        algorithm: GuideAlgorithm,
        aggressiveness: Float,
        minMovePx: Float = 0f,
        parameters: GuideFilterParameters = GuideFilterParameters(),
        snr: Float = 20f,
        exposureSeconds: Double = 1.0,
        timestampSeconds: Double = System.nanoTime() / 1e9
    ): Float {
        return (if (raAxis) raFilter else decFilter).result(errorPx.toDouble(), algorithm, aggressiveness.toDouble(),
            minMovePx.toDouble(), parameters, snr.toDouble(), exposureSeconds, timestampSeconds).toFloat()
    }

    /** Shared by the live camera loop and recorded-image replays. Only accepted pulses update backlash state. */
    @Synchronized
    fun solveCorrection(calibration: GuideCalibration, dx: Float, dy: Float, algorithm: GuideAlgorithm,
        raAggressiveness: Float, decAggressiveness: Float, minMovePx: Float,
        backlash: GuideBacklashCompensation, backlashEnabled: Boolean = true,
        reverseRa: Boolean = false, reverseDec: Boolean = false,
        decAlgorithm: GuideAlgorithm = algorithm, decMinMovePx: Float = minMovePx,
        raParameters: GuideFilterParameters = GuideFilterParameters(), decParameters: GuideFilterParameters = GuideFilterParameters(),
        snr: Float = 20f, exposureSeconds: Double = 1.0, timestampSeconds: Double = System.nanoTime() / 1e9,
        maxRaPulseMs: Int = 2500, maxDecPulseMs: Int = 2500): GuideSolution? {
        NativePhd2.load()
        val result = NativePhd2.solveCorrection(
            raFilter.nativeHandle,
            decFilter.nativeHandle,
            backlash.nativeHandle,
            calibration.eastXPerMs,
            calibration.eastYPerMs,
            calibration.northXPerMs,
            calibration.northYPerMs,
            calibration.decBacklashMs,
            dx,
            dy,
            algorithm.ordinal,
            raAggressiveness,
            decAggressiveness,
            minMovePx,
            backlashEnabled,
            reverseRa,
            reverseDec,
            decAlgorithm.ordinal,
            decMinMovePx,
            raParameters.hysteresis,
            raParameters.slopeWeight,
            raParameters.fastSwitch,
            raParameters.predictionGain,
            raParameters.periodSeconds,
            raParameters.estimatePeriod,
            raParameters.exposureFactor,
            decParameters.hysteresis,
            decParameters.slopeWeight,
            decParameters.fastSwitch,
            decParameters.predictionGain,
            decParameters.periodSeconds,
            decParameters.estimatePeriod,
            decParameters.exposureFactor,
            snr,
            exposureSeconds,
            timestampSeconds,
            maxRaPulseMs,
            maxDecPulseMs
        )
        if (result.size != 7) return null
        fun direction(code: Int): MountDirection? = when (code) {
            0 -> MountDirection.NORTH
            1 -> MountDirection.SOUTH
            2 -> MountDirection.EAST
            3 -> MountDirection.WEST
            else -> null
        }
        return GuideSolution(
            result[0].toFloat(),
            result[1].toFloat(),
            GuideCorrection(
                dx,
                dy,
                result[2].toInt(),
                result[6].toInt(),
                direction(result[4].toInt()),
                direction(result[5].toInt())
            )
        )
    }

    /** PHD2 graph RMS is the population deviation around each axis's mean in this window. */
    fun rms(points: List<GuideHistoryPoint>): GuideRms {
        NativePhd2.load()
        val result = NativePhd2.rms(
            points.map { it.raErrorPx }.toFloatArray(),
            points.map { it.decErrorPx }.toFloatArray()
        )
        return GuideRms(result[0].toFloat(), result[1].toFloat(), result[2].toFloat())
    }

    @Synchronized
    fun resetFilter(raAxis: Boolean? = null) {
        if (raAxis != false) raFilter.reset()
        if (raAxis != true) decFilter.reset()
    }

    // Centroid precision improves with SNR and decreases with the spread of the star.
    // The detector's total-flux order can favour broad, low-contrast peaks.
    fun usableStars(stars: List<GuideStar>, allowSaturated: Boolean = false): List<GuideStar> {
        NativePhd2.load()
        return NativePhd2.usableStars(stars.toNativePayload(), allowSaturated).toGuideStars()
    }

    fun autoSelectStar(stars: List<GuideStar>): GuideStar? {
        NativePhd2.load()
        return NativePhd2.autoSelectStar(stars.toNativePayload()).toGuideStars().firstOrNull()
    }

    @Synchronized
    override fun close() {
        if (raFilterDelegate.isInitialized()) raFilter.close()
        if (decFilterDelegate.isInitialized()) decFilter.close()
        if (massCheckerDelegate.isInitialized()) massChecker.close()
    }
}
