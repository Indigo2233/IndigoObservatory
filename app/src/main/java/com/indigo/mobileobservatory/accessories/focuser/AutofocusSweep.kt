package com.indigo.mobileobservatory.accessories.focuser

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryBoolean
import com.indigo.mobileobservatory.domain.observatoryDouble
import com.indigo.mobileobservatory.domain.observatoryObject
import com.indigo.mobileobservatory.domain.observatoryString
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

internal data class AutofocusSettings(
    val exposureSeconds: Double = 2.0,
    val stepSize: Int = 50,
    val offsetSteps: Int = 4,
    val framesPerPosition: Int = 1
) {
    val valid get() = exposureSeconds.isFinite() && exposureSeconds in 0.001..120.0 &&
        stepSize in 1..100_000 && offsetSteps in 2..8 && framesPerPosition in 1..5
}

internal data class FocusMeasurement(val hfr: Double, val uncertainty: Double, val stars: Int)
internal data class FocusSample(val position: Int, val measurement: FocusMeasurement)
internal enum class FocusCurveModel { HYPERBOLIC, QUADRATIC }

internal data class FocusFit(
    val center: Double,
    val scale: Double,
    val a: Double,
    val b: Double,
    val c: Double,
    val model: FocusCurveModel = FocusCurveModel.HYPERBOLIC,
    val rSquared: Double = 1.0,
    val rejectedPositions: List<Int> = emptyList()
) {
    val bestPosition: Double
        get() = when (model) {
            FocusCurveModel.HYPERBOLIC -> center
            FocusCurveModel.QUADRATIC -> center - scale * b / (2 * a)
        }

    fun valueAt(position: Double): Double {
        return when (model) {
            FocusCurveModel.HYPERBOLIC -> (a / scale) * hypot(position - center, scale)
            FocusCurveModel.QUADRATIC -> {
                val x = (position - center) / scale
                (a * x + b) * x + c
            }
        }
    }
}

internal enum class AutofocusPhase { IDLE, BASELINE, SWEEP, VERIFY, RETURNING, STOPPING, COMPLETE, FAILED, STOPPED }
internal enum class AutofocusIssue { TRAVEL, TOO_FEW_STARS, POOR_FIT, VALIDATION }
internal class AutofocusFailure(val issue: AutofocusIssue) : IllegalStateException(issue.name)

internal data class AutofocusProgress(
    val phase: AutofocusPhase = AutofocusPhase.IDLE,
    val samples: List<FocusSample> = emptyList(),
    val baseline: FocusMeasurement? = null,
    val fit: FocusFit? = null,
    val target: Int? = null,
    val validation: FocusMeasurement? = null,
    val sampledPositions: Int = 0,
    val plannedPositions: Int = 0,
    val positionRestored: Boolean = false,
    val issue: AutofocusIssue? = null,
    val detail: String? = null
) {
    val running get() = when (phase) {
        AutofocusPhase.BASELINE, AutofocusPhase.SWEEP, AutofocusPhase.VERIFY,
        AutofocusPhase.RETURNING, AutofocusPhase.STOPPING -> true
        else -> false
    }
}

internal fun median(values: List<Double>): Double {
    val sorted = values.sorted()
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 0) (sorted[middle - 1] + sorted[middle]) / 2 else sorted[middle]
}

private fun requiredHfrRise(minimum: Double) = maxOf(0.12, minimum * 0.08)

internal fun fitFocusCurve(samples: List<FocusSample>): FocusFit? {
    val points = samples.distinctBy { it.position }.sortedBy { it.position }
    if (points.size < 5 || points.any { !it.measurement.hfr.isFinite() || it.measurement.hfr <= 0 ||
            !it.measurement.uncertainty.isFinite() }) return null
    val payload = JSONObject().put(
        "samples",
        JSONArray(
            points.map { sample ->
                JSONObject()
                    .put("position", sample.position)
                    .put("hfr", sample.measurement.hfr)
                    .put("uncertainty", sample.measurement.uncertainty)
                    .put("stars", sample.measurement.stars)
            }
        )
    )
    val response = callObservatoryDomain("autofocus.fitCurve", payload).observatoryObject() ?: return null
    if (response.opt("valid").observatoryBoolean() != true) return null
    val bestPosition = response.opt("bestPosition").observatoryDouble() ?: return null
    val minHfr = response.opt("minHfr").observatoryDouble() ?: return null
    val scaleB = response.opt("scaleB").observatoryDouble() ?: return null
    val rSquared = response.opt("rSquared").observatoryDouble() ?: return null
    val model = when (response.opt("model").observatoryString()?.lowercase()) {
        "quadratic" -> FocusCurveModel.QUADRATIC
        else -> FocusCurveModel.HYPERBOLIC
    }
    if (!bestPosition.isFinite() || !minHfr.isFinite() || !scaleB.isFinite() ||
        minHfr <= 0.0 || scaleB <= 0.0) return null
    val rejectedArray = response.optJSONArray("rejectedPositions")
    val rejectedPositions = if (rejectedArray != null) {
        (0 until rejectedArray.length()).mapNotNull { idx ->
            rejectedArray.optInt(idx, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
        }
    } else {
        emptyList()
    }
    return FocusFit(
        center = bestPosition,
        scale = scaleB,
        a = minHfr,
        b = 0.0,
        c = minHfr,
        model = model,
        rSquared = rSquared,
        rejectedPositions = rejectedPositions
    )
}

internal fun autofocusPositions(origin: Int, limits: IntRange, step: Int, offsets: Int): List<Int> =
    (offsets downTo -offsets).mapNotNull { offset ->
        (origin.toLong() + offset.toLong() * step)
            .takeIf { it in limits.first.toLong()..limits.last.toLong() }?.toInt()
    }

internal suspend fun runAutofocusSweep(
    origin: Int,
    limits: IntRange,
    settings: AutofocusSettings,
    move: suspend (Int) -> Unit,
    measureFrame: suspend () -> FocusMeasurement?,
    publish: (AutofocusProgress) -> Unit
): AutofocusProgress {
    require(settings.valid)
    val positions = autofocusPositions(origin, limits, settings.stepSize, settings.offsetSteps)
    if (positions.count { it > origin } < 2 || positions.count { it < origin } < 2) {
        throw AutofocusFailure(AutofocusIssue.TRAVEL)
    }
    suspend fun measure(): FocusMeasurement? {
        val frames = List(settings.framesPerPosition) {
            currentCoroutineContext().ensureActive()
            measureFrame()
        }.filterNotNull()
        if (frames.size <= settings.framesPerPosition / 2) return null
        val values = frames.map { it.hfr }
        val hfr = median(values)
        return FocusMeasurement(hfr, maxOf(median(frames.map { it.uncertainty }),
            1.4826 * median(values.map { abs(it - hfr) })), frames.sumOf { it.stars } / frames.size)
    }
    suspend fun approach(position: Int) {
        val preload = minOf(position.toLong() + settings.stepSize, limits.last.toLong()).toInt()
        if (preload > position) move(preload)
        move(position)
    }
    val baseline = measure() ?: throw AutofocusFailure(AutofocusIssue.TOO_FEW_STARS)
    val samples = mutableListOf<FocusSample>()
    var progress = AutofocusProgress(AutofocusPhase.SWEEP, baseline = baseline, plannedPositions = positions.size)
    publish(progress)
    suspend fun sample(position: Int, approachInward: Boolean) {
        currentCoroutineContext().ensureActive()
        if (approachInward) approach(position) else move(position)
        measure()?.let { samples += FocusSample(position, it) }
        progress = progress.copy(samples = samples.sortedByDescending { it.position },
            sampledPositions = progress.sampledPositions + 1)
        publish(progress)
    }
    for ((index, position) in positions.withIndex()) sample(position, approachInward = index == 0)
    var nextInward = positions.last().toLong() - settings.stepSize
    var nextOutward = positions.first().toLong() + settings.stepSize
    val targetWingPoints = minOf(settings.offsetSteps, 3)
    val maxExtensions = maxOf(4, settings.offsetSteps)
    for (extension in 1..maxExtensions) {
        val best = samples.minByOrNull { it.measurement.hfr } ?: break
        val left = samples.filter { it.position < best.position }.sortedBy { it.position }
        val right = samples.filter { it.position > best.position }.sortedByDescending { it.position }
        val required = best.measurement.hfr + requiredHfrRise(best.measurement.hfr)
        val leftRise = (left.firstOrNull()?.measurement?.hfr ?: best.measurement.hfr) - best.measurement.hfr
        val rightRise = (right.firstOrNull()?.measurement?.hfr ?: best.measurement.hfr) - best.measurement.hfr
        val leftNeedsMore = left.size < targetWingPoints ||
            (left.firstOrNull()?.measurement?.hfr ?: 0.0) < required ||
            (left.size < settings.offsetSteps && rightRise > 0.5 && leftRise < rightRise * 0.65)
        val rightNeedsMore = right.size < targetWingPoints ||
            (right.firstOrNull()?.measurement?.hfr ?: 0.0) < required ||
            (right.size < settings.offsetSteps && leftRise > 0.5 && rightRise < leftRise * 0.65)
        if (fitFocusCurve(samples) != null && !leftNeedsMore && !rightNeedsMore) break
        val next = when {
            leftNeedsMore && nextInward >= limits.first ->
                nextInward.also { nextInward -= settings.stepSize }
            rightNeedsMore && nextOutward <= limits.last ->
                nextOutward.also { nextOutward += settings.stepSize }
            else -> break
        }
        progress = progress.copy(plannedPositions = progress.plannedPositions + 1)
        publish(progress)
        sample(next.toInt(), approachInward = true)
    }
    if (samples.size < 5) throw AutofocusFailure(AutofocusIssue.TOO_FEW_STARS)
    val fit = fitFocusCurve(samples) ?: throw AutofocusFailure(AutofocusIssue.POOR_FIT)
    val target = fit.bestPosition.roundToInt()
    progress = progress.copy(phase = AutofocusPhase.VERIFY, fit = fit, target = target)
    publish(progress)
    approach(target)
    val result = measure() ?: throw AutofocusFailure(AutofocusIssue.VALIDATION)
    publish(progress.copy(validation = result))
    val rejected = fit.rejectedPositions.toSet()
    val inliers = samples.filter { it.position !in rejected }.ifEmpty { samples }
    if (result.hfr > baseline.hfr * 1.15 || result.hfr > inliers.minOf { it.measurement.hfr } * 1.25) {
        throw AutofocusFailure(AutofocusIssue.VALIDATION)
    }
    return progress.copy(phase = AutofocusPhase.COMPLETE, validation = result)
}
