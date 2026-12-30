package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.parseEditorNode
import com.indigo.mobileobservatory.sequence.usesCenterPolicy
import com.indigo.mobileobservatory.sequence.SequenceCenterPolicy
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.SimpleSequenceTarget
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// A malformed group must never be silently dropped and then overwritten by a fullDraft update.
internal fun parseSimpleDraft(sequence: JsonObject): SimpleSequenceDraft? = try {
    decodeDraft(sequence)
} catch (_: IllegalArgumentException) {
    null
}

internal fun JsonObject.requiresCenterSupport(): Boolean = when (str("type")) {
    SequenceCenterPolicy.CONFIGURE -> true
    "sequence.configure" -> "centerPolicy" in this && str("centerPolicy") != SequenceCenterPolicy.LEGACY.wire
    "sequence.document.set", "sequence.template.save" -> runCatching {
        parseEditorNode(requireNotNull(str("json"))).usesCenterPolicy()
    }.getOrDefault(true)
    else -> false
}

private fun decodeDraft(sequence: JsonObject) = SimpleSequenceDraft(
    title = requireNotNull(sequence.str("title")),
    raHours = requireNotNull(sequence.dbl("raHours")),
    decDegrees = requireNotNull(sequence.dbl("decDegrees")),
    positionAngleDeg = sequence.dbl("positionAngleDeg") ?: 0.0,
    coolToC = sequence.dbl("coolToC"),
    slewBefore = sequence.bool("slewBefore") ?: false,
    centerBefore = sequence.bool("centerBefore") ?: false,
    centerPolicy = if ("centerPolicy" in sequence)
        requireNotNull(sequence.str("centerPolicy")?.let(SequenceCenterPolicy::parse))
    else SequenceCenterPolicy.LEGACY,
    guideBefore = sequence.bool("guideBefore") ?: false,
    autofocusBefore = sequence.bool("autofocusBefore") ?: false,
    rotateBefore = sequence.bool("rotateBefore") ?: false,
    ditherEvery = sequence.integer("ditherEvery"),
    ditherPixels = sequence.dbl("ditherPixels") ?: 3.0,
    altitudeEndDeg = sequence.dbl("altitudeEndDeg"),
    endStopGuide = sequence.bool("endStopGuide") ?: false,
    endWarm = sequence.bool("endWarm") ?: false,
    endStopTracking = sequence.bool("endStopTracking") ?: false,
    endGoHome = sequence.bool("endGoHome") ?: false,
    endCloseCover = sequence.bool("endCloseCover") ?: false,
    respectSiteHorizon = sequence.bool("respectSiteHorizon") ?: false,
    rows = requireNotNull(sequence.arr("rows")).map { decodeRow(requireNotNull(it as? JsonObject)) },
    targets = sequence.arr("targets").orEmpty().map { decodeTarget(requireNotNull(it as? JsonObject)) }
)

private fun decodeRow(row: JsonObject) = SimpleExposureRow(
    filterName = row.str("filterName"),
    exposureSeconds = requireNotNull(row.dbl("exposureSeconds")),
    gain = requireNotNull(row.integer("gain")),
    offset = requireNotNull(row.integer("offset")),
    count = requireNotNull(row.integer("count")),
    binX = row.integer("binX") ?: 1,
    binY = row.integer("binY") ?: 1,
    enabled = row.bool("enabled") ?: true,
    imageType = row.str("imageType") ?: "LIGHT"
)

private fun decodeTarget(target: JsonObject) = SimpleSequenceTarget(
    name = requireNotNull(target.str("name")),
    raHours = requireNotNull(target.dbl("raHours")),
    decDegrees = requireNotNull(target.dbl("decDegrees")),
    positionAngleDeg = target.dbl("positionAngleDeg") ?: 0.0,
    enabled = target.bool("enabled") ?: true,
    panelNumber = target.integer("panelNumber"),
    panelRow = target.integer("panelRow"),
    panelColumn = target.integer("panelColumn"),
    mosaicRows = target.integer("mosaicRows"),
    mosaicColumns = target.integer("mosaicColumns"),
    overlapPercent = target.integer("overlapPercent"),
    mosaicPlanName = target.str("mosaicPlanName"),
    mosaicTraversal = target.str("mosaicTraversal"),
    mosaicStartCorner = target.str("mosaicStartCorner"),
    mosaicCenterRaHours = target.dbl("mosaicCenterRaHours"),
    mosaicCenterDecDeg = target.dbl("mosaicCenterDecDeg"),
    rows = target.arr("rows").orEmpty().map { decodeRow(requireNotNull(it as? JsonObject)) },
    loopExposures = target.bool("loopExposures") ?: false,
    loopCount = (target.integer("loopCount") ?: 1).coerceAtLeast(1)
)

internal fun encodeSimpleDraft(draft: SimpleSequenceDraft, expectedRevision: Int? = null): JsonObject = buildJsonObject {
    val rows = draft.rows
    require(rows.isNotEmpty() || draft.centerBefore)
    put("type", if (draft.centerPolicy == SequenceCenterPolicy.LEGACY) "sequence.configure" else SequenceCenterPolicy.CONFIGURE)
    put("fullDraft", true)
    expectedRevision?.let { put("expectedRevision", it) }
    // Leave scalar exposure fields absent on a centre-only draft. Legacy
    // Hosts require them and must reject instead of inventing an exposure.
    rows.firstOrNull()?.let { first ->
        put("exposureSeconds", first.exposureSeconds)
        put("gain", first.gain)
        put("count", first.count)
    }
    put("title", draft.title)
    put("raHours", draft.raHours)
    put("decDegrees", draft.decDegrees)
    put("positionAngleDeg", draft.positionAngleDeg)
    draft.coolToC?.let { put("coolToC", it) }
    put("slewBefore", draft.slewBefore)
    put("centerBefore", draft.centerBefore)
    put("centerPolicy", draft.centerPolicy.wire)
    put("guideBefore", draft.guideBefore)
    put("autofocusBefore", draft.autofocusBefore)
    put("rotateBefore", draft.rotateBefore)
    draft.ditherEvery?.let { put("ditherEvery", it) }
    put("ditherPixels", draft.ditherPixels)
    draft.altitudeEndDeg?.let { put("altitudeEndDeg", it) }
    put("endStopGuide", draft.endStopGuide)
    put("endWarm", draft.endWarm)
    put("endStopTracking", draft.endStopTracking)
    put("endGoHome", draft.endGoHome)
    put("endCloseCover", draft.endCloseCover)
    put("respectSiteHorizon", draft.respectSiteHorizon)
    put("rows", JsonArray(rows.map(::encodeRow)))
    put("targets", JsonArray(draft.targets.map(::encodeTarget)))
}

private fun encodeRow(row: SimpleExposureRow) = buildJsonObject {
    row.filterName?.let { put("filterName", it) }
    put("exposureSeconds", row.exposureSeconds)
    put("gain", row.gain)
    put("offset", row.offset)
    put("count", row.count)
    put("binX", row.binX)
    put("binY", row.binY)
    put("enabled", row.enabled)
    put("imageType", row.imageType)
}

private fun encodeTarget(target: SimpleSequenceTarget) = buildJsonObject {
    put("name", target.name)
    put("raHours", target.raHours)
    put("decDegrees", target.decDegrees)
    put("positionAngleDeg", target.positionAngleDeg)
    put("enabled", target.enabled)
    target.panelNumber?.let { put("panelNumber", it) }
    target.panelRow?.let { put("panelRow", it) }
    target.panelColumn?.let { put("panelColumn", it) }
    target.mosaicRows?.let { put("mosaicRows", it) }
    target.mosaicColumns?.let { put("mosaicColumns", it) }
    target.overlapPercent?.let { put("overlapPercent", it) }
    target.mosaicPlanName?.let { put("mosaicPlanName", it) }
    target.mosaicTraversal?.let { put("mosaicTraversal", it) }
    target.mosaicStartCorner?.let { put("mosaicStartCorner", it) }
    target.mosaicCenterRaHours?.let { put("mosaicCenterRaHours", it) }
    target.mosaicCenterDecDeg?.let { put("mosaicCenterDecDeg", it) }
    if (target.rows.isNotEmpty()) put("rows", JsonArray(target.rows.map(::encodeRow)))
    if (target.loopExposures) put("loopExposures", true)
    if (target.loopCount != 1) put("loopCount", target.loopCount)
}
