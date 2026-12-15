package com.indigo.mobileobservatory.guide

import com.indigo.mobileobservatory.mount.MountDirection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class GuideCalibrationConfig(
    val steps: Int = 12,
    val distancePx: Float = 25f,
    val initialPulseMs: Int = 1200,
    val arcsecPerPixel: Float? = null,
    val guideRateSidereal: Float = .5f,
    val declinationDeg: Float = 0f
) {
    init {
        require(steps in 5..20 && distancePx in 10f..50f && initialPulseMs in 50..5000)
        require(guideRateSidereal.isFinite() && guideRateSidereal in .1f..1f)
        require(declinationDeg.isFinite() && declinationDeg in -90f..90f)
        require(arcsecPerPixel == null || arcsecPerPixel.isFinite() && arcsecPerPixel > 0f)
    }

    /** PHD2 uses one fixed pulse on both axes, rounded up to 50 ms, with at least four DEC steps. */
    fun pulseMs(@Suppress("UNUSED_PARAMETER") ra: Boolean): Int {
        NativePhd2.load()
        return NativePhd2.calibrationPulseMs(
            steps,
            distancePx,
            initialPulseMs,
            arcsecPerPixel?.toDouble() ?: Double.NaN,
            guideRateSidereal,
            declinationDeg
        )
    }
}

enum class GuideCalibrationPhase { WEST, EAST, CLEAR_NORTH, NORTH, SOUTH, NUDGE_SOUTH }

enum class GuideCalibrationAdvisory {
    TOO_FEW_STEPS,
    FIT_RESIDUAL,
    RA_RETURN_OFFSET,
    DEC_RETURN_OFFSET,
    REVERSE_RESPONSE,
    AXIS_ANGLE,
    BACKLASH_UNCERTAIN
}

data class GuideCalibrationProgress(
    val phase: GuideCalibrationPhase,
    val step: Int,
    val distancePx: Float,
    val xPx: Float = 0f,
    val yPx: Float = 0f,
    val pulseMs: Int = 0
)

data class GuideCalibrationResult(val calibration: GuideCalibration, val stars: List<GuideStar>)

/**
 * PHD2 calibration cadence. Rust owns all state transitions, fitting, backlash confirmation,
 * return decisions and advisories. Kotlin performs only suspend device pulses and measurements.
 */
class GuideCalibrator(
    private val config: GuideCalibrationConfig,
    private val pulse: suspend (MountDirection, Int) -> Unit,
    private val measure: suspend () -> List<GuideStar>,
    private val progress: (GuideCalibrationProgress) -> Unit = {}
) {
    suspend fun run(): GuideCalibrationResult {
        var stars = measure()
        check(stars.isNotEmpty()) { "No usable calibration stars" }
        NativePhd2.load()
        val handle = NativePhd2.createCalibration(
            config.steps,
            config.distancePx,
            config.initialPulseMs,
            config.arcsecPerPixel?.toDouble() ?: Double.NaN,
            config.guideRateSidereal,
            config.declinationDeg
        )
        check(handle != 0L) { "Unable to create native calibration session" }
        try {
            var action = decodeAction(NativePhd2.calibrationStart(handle, stars.toNativePayload()))
            while (true) {
                action.progress?.let(progress)
                currentCoroutineContext().ensureActive()
                val target = action.target ?: return GuideCalibrationResult(
                    checkNotNull(action.calibration) { "Native calibration completed without a matrix" },
                    stars
                )
                pulse(target.direction, target.pulseMs)
                stars = measure()
                action = decodeAction(NativePhd2.calibrationAdvance(handle, stars.toNativePayload()))
            }
        } finally {
            NativePhd2.destroyCalibration(handle)
        }
    }

    private data class Target(val direction: MountDirection, val pulseMs: Int)
    private data class Action(
        val progress: GuideCalibrationProgress?,
        val target: Target? = null,
        val calibration: GuideCalibration? = null
    )

    private fun decodeAction(encoded: DoubleArray): Action {
        require(encoded.isNotEmpty()) { "Invalid native calibration action" }
        return when (encoded[0].toInt()) {
            0 -> Action(
                progress = decodeProgress(encoded, 3),
                target = Target(direction(encoded[1].toInt()), encoded[2].toInt())
            )
            1 -> Action(
                progress = decodeProgress(encoded, 15),
                calibration = GuideCalibration(
                    eastXPerMs = encoded[1].toFloat(),
                    eastYPerMs = encoded[2].toFloat(),
                    northXPerMs = encoded[3].toFloat(),
                    northYPerMs = encoded[4].toFloat(),
                    pulseMs = encoded[6].toInt(),
                    eastSteps = encoded[7].toInt(),
                    northSteps = encoded[8].toInt(),
                    eastTravelPx = encoded[9].toFloat(),
                    northTravelPx = encoded[10].toFloat(),
                    raBacklashMs = 0,
                    decBacklashMs = encoded[5].toInt(),
                    fitResidualPx = encoded[13].toFloat(),
                    raReturnResidualPx = encoded[11].toFloat(),
                    decReturnResidualPx = encoded[12].toFloat(),
                    advisories = decodeAdvisories(encoded[14].toInt())
                )
            )
            else -> error("Unknown native calibration action")
        }
    }

    private fun decodeProgress(encoded: DoubleArray, offset: Int): GuideCalibrationProgress? {
        require(encoded.size >= offset + 7) { "Invalid native calibration progress" }
        if (encoded[offset] == 0.0) return null
        return GuideCalibrationProgress(
            phase = GuideCalibrationPhase.entries[encoded[offset + 1].toInt()],
            step = encoded[offset + 2].toInt(),
            distancePx = encoded[offset + 3].toFloat(),
            xPx = encoded[offset + 4].toFloat(),
            yPx = encoded[offset + 5].toFloat(),
            pulseMs = encoded[offset + 6].toInt()
        )
    }

    private fun decodeAdvisories(mask: Int): List<GuideCalibrationAdvisory> =
        GuideCalibrationAdvisory.entries.filterIndexed { index, _ -> mask and (1 shl index) != 0 }

    private fun direction(code: Int): MountDirection = when (code) {
        0 -> MountDirection.NORTH
        1 -> MountDirection.SOUTH
        2 -> MountDirection.EAST
        3 -> MountDirection.WEST
        else -> error("Invalid calibration direction")
    }
}
