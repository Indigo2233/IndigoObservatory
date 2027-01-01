package com.indigo.mobileobservatory.sequence

/** One captured sequence frame shown in the shared session history chart. */
data class SessionFrame(
    val name: String,
    val filter: String?,
    val exposureSeconds: Double,
    val hfr: Double?,
    val starCount: Int? = null,
    val instructionId: String? = null,
    // A looping instruction can produce many frames. Only frameId identifies one exposure.
    val frameId: String = "",
    val capturedAtMillis: Long? = null,
    val capturedTime: String? = null,
    val measurement: String = "legacy",
    val measurementVersion: Int = 0,
    val focusSegment: Int = 0,
    val target: String? = null,
    val available: Boolean = true,
    val decisionMissed: Boolean = false,
    val opticalSignature: String? = null,
    val filterKnown: Boolean = false,
    val imageType: String = "LIGHT",
    val acquisition: FrameAcquisition? = null,
    val quality: FrameQuality? = null,
    val targetId: String? = null,
    // Run-local filter identity. Do not send wheel or slot identifiers to a client or persist them.
    val hfrFilterKey: String? = filter,
    // Opaque, run-scoped equality only. Never use a display trend as an autofocus input.
    val trendGroup: String? = null,
    // Run-only witness to a sequence-requested bin transition. Never serialize or restore.
    val hfrLayoutBeforeBinChange: String? = null
)

/** Recorded at exposure time, never reconstructed from a subsequently connected camera. */
data class FrameAcquisition(
    val revision: String? = null,
    val zoneId: String? = null,
    val camera: String? = null,
    val bin: Int? = null,
    val gain: Double? = null,
    val roiX: Int? = null,
    val roiY: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val pixelFormat: String? = null,
    val softwareBin: Int? = null,
    val simulated: Boolean = false,
    val cropped: Boolean = false,
    /** Private manifest link established at capture, never inferred from a newer scan. */
    val focusScan: String? = null
)

/** Small persisted summary. Per-star measurements belong to the on-demand inspector. */
data class FrameQuality(
    val reason: String? = null,
    val detected: Int = 0,
    val sampled: Int = 0,
    val coverage: Int = 0,
    val hfrMad: Double? = null,
    val fwhm: Double? = null,
    val fwhmMad: Double? = null,
    val fwhmCount: Int = 0,
    val eccentricity: Double? = null,
    val eccentricityMad: Double? = null,
    val eccentricityCount: Int = 0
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
