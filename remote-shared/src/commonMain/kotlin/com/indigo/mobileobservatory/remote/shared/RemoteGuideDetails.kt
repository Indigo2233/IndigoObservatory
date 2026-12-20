package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.guide.*
import kotlinx.serialization.json.*

private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite)
private fun JsonObject.float(key: String) = number(key)?.toFloat()?.takeIf(Float::isFinite)

// The protocol updates a complete axis at once. Don't silently send defaults if the Host omitted a field.
private fun JsonObject.filterParameters(): GuideFilterParameters? {
    return GuideFilterParameters(
        number("hysteresis")?.takeIf { it in 0.0..0.99 } ?: return null,
        number("slopeWeight")?.takeIf { it in 0.0..20.0 } ?: return null,
        bool("fastSwitch") ?: return null,
        number("predictionGain")?.takeIf { it in 0.0..1.0 } ?: return null,
        number("periodSeconds")?.takeIf { it in 10.0..2000.0 } ?: return null,
        bool("estimatePeriod") ?: return null,
        number("exposureFactor")?.takeIf { it in 1.0..20.0 } ?: return null
    )
}

private fun JsonObject.calibrationResult(): GuideCalibrationUi? {
    val advisories = (get("advisories") as? JsonArray).orEmpty().mapNotNull { hint ->
        GuideCalibrationAdvisory.entries.firstOrNull { it.name == (hint as? JsonPrimitive)?.contentOrNull }
    }
    return GuideCalibrationUi(
        integer("pulseMs") ?: return null, integer("eastSteps") ?: return null, integer("northSteps") ?: return null,
        float("eastRatePxPerSec") ?: return null, float("northRatePxPerSec") ?: return null,
        integer("raBacklashMs") ?: return null, integer("decBacklashMs") ?: return null,
        float("fitResidualPx") ?: return null, float("raReturnResidualPx") ?: return null,
        float("decReturnResidualPx") ?: return null, advisories
    )
}

internal fun JsonObject.guideDetails(): GuideDetails {
    fun labels(name: String) = (get(name) as? JsonObject).orEmpty().mapNotNull { (key, value) ->
        (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
    }.toMap()
    val native = (get("nativeReadoutModes") as? JsonArray).orEmpty().mapNotNull {
        val mode = it as? JsonObject ?: return@mapNotNull null
        val id = mode.str("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        id to (mode.str("displayName") ?: id)
    }.toMap()
    return GuideDetails(
        labels("formatLabels"), labels("readoutLabels"), native, str("nativeReadoutModeId").orEmpty(),
        float("focalLengthMm") ?: 0f, float("effectivePixelUm"), float("arcsecPerPixel")?.takeIf { it > 0 },
        integer("recommendedPulseMs")?.takeIf { it > 0 }, float("rateSidereal") ?: .5f, bool("backlashEnabled") ?: false,
        (get("calibration") as? JsonObject)?.calibrationResult(),
        (get("filterParameters") as? JsonObject)?.filterParameters(),
        (get("decFilterParameters") as? JsonObject)?.filterParameters()
    )
}

internal fun JsonObject.guideProfile(): GuideStarProfile? {
    val width = integer("width")?.takeIf { it in 1..65 } ?: return null
    val height = integer("height")?.takeIf { it in 1..65 } ?: return null
    fun samples(key: String, count: IntRange): List<Float>? {
        val values = get(key) as? JsonArray ?: return null
        if (values.size !in count) return null
        return values.map { (it as? JsonPrimitive)?.floatOrNull?.takeIf(Float::isFinite) ?: return null }
    }
    val x = samples("x", 1..65) ?: return null
    val y = samples("y", 1..65) ?: return null
    val area = width * height
    return GuideStarProfile(
        width, height, samples("pixels", area..area) ?: return null,
        float("hfrPx") ?: return null, float("flux") ?: return null,
        float("peak") ?: return null, float("background") ?: return null,
        emptyList(), emptyList(),
        x, samples("row", x.size..x.size) ?: return null,
        y, samples("column", y.size..y.size) ?: return null,
        float("saturationLevel") ?: return null, bool("saturated") ?: return null
    )
}
