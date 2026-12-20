package com.indigo.mobileobservatory.guide

enum class GuideAlgorithm {
    IDENTITY,
    HYSTERESIS,
    LOW_PASS,
    LOW_PASS_2,
    Z_FILTER,
    RESIST_SWITCH,
    PREDICTIVE_RA
}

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

data class GuideStarProfile(val width: Int, val height: Int, val pixels: List<Float>, val hfrPx: Float,
    val flux: Float, val peak: Float, val background: Float, val radialIntensity: List<Float>, val encircledEnergy: List<Float>,
    val horizontalOffsets: List<Float> = emptyList(), val horizontalIntensity: List<Float> = emptyList(),
    val verticalOffsets: List<Float> = emptyList(), val verticalIntensity: List<Float> = emptyList(),
    val saturationLevel: Float = 255f, val saturated: Boolean = false, val isBayer: Boolean = false)

enum class GuideCalibrationAdvisory {
    TOO_FEW_STEPS,
    FIT_RESIDUAL,
    RA_RETURN_OFFSET,
    DEC_RETURN_OFFSET,
    REVERSE_RESPONSE,
    AXIS_ANGLE,
    BACKLASH_UNCERTAIN
}

/** Host measurements. The thin client never estimates optical scale, pulses or calibration quality. */
data class GuideCalibrationUi(
    val pulseMs: Int,
    val eastSteps: Int, val northSteps: Int,
    val eastRatePxPerSec: Float, val northRatePxPerSec: Float,
    val raBacklashMs: Int, val decBacklashMs: Int,
    val fitResidualPx: Float, val raReturnResidualPx: Float, val decReturnResidualPx: Float,
    val advisories: List<GuideCalibrationAdvisory>
)

data class GuideDetails(
    val formatLabels: Map<String, String> = emptyMap(),
    val readoutLabels: Map<String, String> = emptyMap(),
    val nativeModes: Map<String, String> = emptyMap(),
    val nativeId: String = "",
    val focalLengthMm: Float = 0f,
    val pixelSizeUm: Float? = null,
    val scale: Float? = null,
    val recommendedPulseMs: Int? = null,
    val rateSidereal: Float = .5f,
    val backlashEnabled: Boolean = false,
    val calibration: GuideCalibrationUi? = null,
    val filterParameters: GuideFilterParameters? = null,
    val decFilterParameters: GuideFilterParameters? = null
)
