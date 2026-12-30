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
        listOf(SimpleSequenceTarget(title, raHours, decDegrees, positionAngleDeg, rows = rows))
    }

fun SimpleSequenceDraft.effectiveRowsFor(target: SimpleSequenceTarget): List<SimpleExposureRow> =
    target.rows.ifEmpty { rows }

fun SimpleSequenceDraft.plannedFrames(): Int {
    return effectiveTargets()
        .filter { it.enabled }
        .sumOf { target ->
            val perPass = effectiveRowsFor(target).filter { it.enabled }.sumOf { it.count.coerceAtLeast(0) }
            val multiplier = if (target.loopExposures) target.loopCount.coerceAtLeast(1) else 1
            perPass * multiplier
        }
}

fun SimpleSequenceDraft.hasCenterStep(): Boolean =
    centerBefore && effectiveTargets().any { it.enabled }

fun SimpleSequenceDraft.overviewLines(): String {
    val enabledTargets = effectiveTargets().filter { it.enabled }
    val multi = enabledTargets.size > 1
    return enabledTargets.mapNotNull { target ->
        val targetRows = effectiveRowsFor(target).filter { it.enabled }
        if (targetRows.isEmpty()) return@mapNotNull target.name.takeIf { centerBefore }
        val loopSuffix = if (target.loopExposures) " (${target.loopCount.coerceAtLeast(1)}×)" else ""
        val header = if (multi || target.loopExposures) "${target.name.ifBlank { "Target" }}$loopSuffix\n" else ""
        header + targetRows.joinToString("\n") { row ->
            listOfNotNull(row.filterName, "${row.count} × ${row.exposureSeconds} s").joinToString(" · ")
        }
    }.joinToString("\n")
}
