package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.astrometry.RemotePlateSolveOutcome
import com.indigo.mobileobservatory.astrometry.SolvedFrameFraming
import org.json.JSONObject

/** Reuse the native WCS footprint once per result, including off-centre CRPIX and parity. */
internal fun RemotePlateSolveOutcome.solvedFramingJson(): JSONObject? {
    val frame = SolvedFrameFraming.fromSolveResult(result, hints, "") ?: return null
    val width = frame.field.rectWidthDeg ?: return null
    val height = frame.field.rectHeightDeg ?: return null
    if (!width.isFinite() || !height.isFinite() || !frame.positionAngleDeg.isFinite()) return null
    return JSONObject()
        .put("raHours", frame.anchor.raHours).put("decDegrees", frame.anchor.decDegrees)
        .put("frame", frame.anchor.frame).put("widthDeg", width).put("heightDeg", height)
        .put("positionAngleDeg", frame.positionAngleDeg)
}
