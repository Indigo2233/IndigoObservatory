package com.indigo.mobileobservatory.quality

import androidx.compose.runtime.staticCompositionLocalOf
import com.indigo.mobileobservatory.remote.shared.*
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusFitUi
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusProgressUi
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusSampleUi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** An opaque scan identifier and host-local display time. Newest scan first. */
data class FocusFieldScan(
    val id: String,
    val label: String,
    val filter: String? = null,
    val reason: String? = null
)

/**
 * The recording preference starts off. Changing it must never start a sweep.
 * The existing autofocus action samples this preference on an explicit start.
 * Replace key on connection/authority changes. Reports contain no image data.
 */
interface FocusFieldSource {
    val key: String
    val recording: Boolean
    val revision: Long get() = 0L
    fun setRecording(enabled: Boolean)
    suspend fun scans(): List<FocusFieldScan>
    suspend fun report(scanId: String): String?
}

val LocalFocusField = staticCompositionLocalOf<FocusFieldSource?> { null }

internal data class FocusReading(val steps: Double, val sigma: Double)

internal data class FocusRegion(
    val index: Int,
    val best: FocusReading?,
    val reason: String?,
    val curve: ObservatoryAutofocusProgressUi,
    val omitted: List<Pair<Int, String?>>
)

internal data class FocusFieldReport(
    val positions: Int,
    val sampleCount: Int,
    val direction: String?,
    val reason: String?,
    val regions: Map<Int, FocusRegion>,
    val leftRight: FocusReading?,
    val topBottom: FocusReading?,
    val cornerCenter: FocusReading?,
    val diagonal: FocusReading?,
    val repeatStatus: String?,
    val repeatCount: Int
)

private fun JsonObject.finite(key: String): Double? = dbl(key)?.takeIf(Double::isFinite)

private fun JsonObject.reading(key: String, sigma: String = key + "Sigma"): FocusReading? {
    val value = finite(key) ?: return null
    val error = finite(sigma)?.takeIf { it > 0.0 } ?: return null
    return FocusReading(value, error)
}

private fun JsonObject.region(): FocusRegion {
    val index = requireNotNull(integer("index"))
    require(index in setOf(0, 2, 4, 6, 8))
    val best = if (bool("valid") == true) reading("bestPosition", "uncertainty") else null
    val samples = arr("samples").objects().map { sample ->
        ObservatoryAutofocusSampleUi(
            position = requireNotNull(sample.integer("position")),
            hfr = requireNotNull(sample.finite("hfr")),
            uncertainty = requireNotNull(sample.finite("uncertainty")),
            stars = requireNotNull(sample.integer("stars"))
        )
    }
    val omitted = arr("omitted").objects().map {
        requireNotNull(it.integer("position")) to it.str("reason")
    }
    // Match the Rust report's maximum number of source exposures.
    require(samples.size + omitted.size <= 160)
    val scale = finite("scaleB")
    val minimum = finite("minHfr")
    val fit = if (best != null && str("model") == "hyperbolic" && scale != null && minimum != null) ObservatoryAutofocusFitUi(
        center = best.steps, scale = scale, a = minimum, rSquared = finite("rSquared"),
        rejectedPositions = arr("rejectedPositions").strings().mapNotNull { it.toIntOrNull() }
    ) else null
    return FocusRegion(
        index, best, str("reason"),
        ObservatoryAutofocusProgressUi(phase = "COMPLETE", samples = samples, fit = fit), omitted
    )
}

/** Project the Rust report into the shared chart. Do not fit a curve or infer
 * a regional value from an older, whole-field autofocus history. */
internal fun parseFocusFieldReport(scanId: String, text: String, interruption: String? = null): FocusFieldReport {
    val root = remoteJson.parseToJsonElement(text).jsonObject
    require(root.integer("version") == 1 && scanId.isNotBlank() && root.str("scanId") == scanId)
    val status = root.str("status")
    require(status in setOf("valid", "partial", "unmeasurable"))
    val stopped = if (root.bool("simulated") == true) "simulated"
        else interruption ?: root.nonEmptyString("interruption")
    val rows = if (stopped == "simulated") emptyList() else root.arr("regions").objects()
    require(rows.size <= 5)
    val regions = rows.map { it.region() }.associateBy { it.index }
    require(regions.size == rows.size)
    val validated = root.bool("validated") == true && stopped == null
    val fullField = root.bool("fullField") == true
    // Never display comparisons when the corresponding records are missing
    // from a partial response. The independent center is optional for the sides.
    val plane = root.obj("plane")?.takeIf {
        validated && fullField && status != "unmeasurable" && it.str("unit") == "steps" &&
            listOf(0, 2, 6, 8).all { index -> regions[index]?.best != null }
    }
    val center = plane?.takeIf { regions[4]?.best != null }?.reading("cornerCenter")
    val repeats = root.obj("repeatability")?.takeIf { center != null && status == "valid" && plane.reading("diagonal") != null }
    return FocusFieldReport(
        positions = root.integer("positions") ?: 0,
        sampleCount = root.integer("sampleCount") ?: 0,
        direction = root.str("direction"),
        reason = stopped ?: root.nonEmptyString("reason") ?: when {
            !validated -> "validation_failed"
            !fullField -> "incomplete_field"
            else -> null
        },
        regions = regions,
        leftRight = plane?.reading("leftRight"), topBottom = plane?.reading("topBottom"),
        cornerCenter = center, diagonal = plane?.reading("diagonal"),
        repeatStatus = repeats?.str("status"),
        repeatCount = repeats?.integer("count") ?: 0
    )
}
