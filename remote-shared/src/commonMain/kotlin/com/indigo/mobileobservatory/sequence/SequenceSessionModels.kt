package com.indigo.mobileobservatory.sequence

/** One captured sequence frame shown in the shared session history chart. */
data class SessionFrame(
    val name: String,
    val filter: String?,
    val exposureSeconds: Double,
    val hfr: Double?,
    val starCount: Int? = null,
    val instructionId: String? = null
)

/** One autofocus run shown in the shared session history chart. */
data class AutofocusRun(
    val atMillis: Long,
    val temperatureC: Double?,
    val filter: String?,
    val position: Int,
    val hfr: Double,
    val curve: List<Pair<Int, Double>>
)

fun SimpleSequenceDraft.effectiveTargets(): List<SimpleSequenceTarget> =
    targets.ifEmpty {
        listOf(SimpleSequenceTarget(title, raHours, decDegrees, positionAngleDeg))
    }

fun SimpleSequenceDraft.plannedFrames(): Int {
    val framesPerTarget = rows.filter { it.enabled }.sumOf { it.count.coerceAtLeast(0) }
    return framesPerTarget * effectiveTargets().count { it.enabled }
}
