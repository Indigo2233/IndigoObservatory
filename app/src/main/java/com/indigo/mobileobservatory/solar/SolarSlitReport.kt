package com.indigo.mobileobservatory.solar

import org.json.JSONArray
import org.json.JSONObject

internal fun SolarSlitModeRecord.writeTo(leg: JSONObject) {
    if (requested == SolarSlitMode.OFF) return
    // Legacy AUTO records have no evidence of which mode actually ran. Preserve them on rewrite.
    leg.put("slitMode", (effective ?: requested).name)
    if (effective != null) leg.put("slitRequestedMode", requested.name)
    downgradedAtLeg?.let { leg.put("slitDowngradedAtLeg", it) }
    downgradeReason?.let { leg.put("slitDowngradeReason", it.name) }
}

internal fun SolarSlitModeRecord.Companion.fromLeg(leg: JSONObject): SolarSlitModeRecord {
    val mode = SolarSlitMode.entries.find { it.name == leg.optString("slitMode") }
    val requested = SolarSlitMode.entries.find { it.name == leg.optString("slitRequestedMode") }
    if (requested == null) {
        val legacy = mode ?: SolarSlitMode.OFF
        return SolarSlitModeRecord(legacy, legacy.takeUnless { it == SolarSlitMode.AUTO })
    }
    return SolarSlitModeRecord(requested, mode,
        leg.optInt("slitDowngradedAtLeg", -1).takeIf { it >= 0 },
        SolarSlitStatus.entries.find { it.name == leg.optString("slitDowngradeReason") })
}

internal fun SolarSlitReport.json() = JSONObject().apply {
    put("leg", leg)
    put("direction", direction.name)
    put("status", status.name)
    put("samples", samples)
    offsetPx?.let { put("offsetPx", it) }
    northArcsec?.let { put("northArcsec", it) }
    put("referencePx", JSONArray(referencePx))
    put("measuredPx", JSONArray(measuredPx))
    sourceName?.let { put("sourceName", it) }
}

internal fun SolarSlitReport.Companion.fromJson(json: JSONObject): SolarSlitReport? {
    val direction = SolarScanDirection.entries.find { it.name == json.optString("direction") } ?: return null
    val status = SolarSlitStatus.entries.find { it.name == json.optString("status") } ?: return null
    fun series(key: String): List<Double?> = json.optJSONArray(key)?.let { values ->
        List(values.length()) { i -> values.optDouble(i).takeIf(Double::isFinite) }
    }.orEmpty()
    return SolarSlitReport(json.optInt("leg"), direction, status,
        json.optDouble("offsetPx").takeIf(Double::isFinite), json.optInt("samples"),
        json.optDouble("northArcsec").takeIf(Double::isFinite), series("referencePx"), series("measuredPx"),
        json.optString("sourceName").takeIf(String::isNotEmpty))
}
