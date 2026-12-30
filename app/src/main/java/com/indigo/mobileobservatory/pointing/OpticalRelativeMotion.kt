package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.evaluateMotion(): Any? = callObservatoryDomain("pointing.motion", this)

internal fun OpticalStarPsf.motionJson(): JSONArray = JSONArray().put(x).put(y).put(sigmaMajorPx)
internal fun List<OpticalStarPsf>.motionStars() = JSONArray().also { array -> forEach { array.put(it.motionJson()) } }
private fun SkyVector.motionJson() = JSONArray().put(x).put(y).put(z)

internal fun OpticalObservation.motionEvidence() = JSONObject()
    .put("elapsed", stamp.elapsedMidpointMs).put("uncertainty", stamp.clockUncertaintyMs)
    .put("error", uncertaintyDeg).put("direction", direction.vector().motionJson())
    .put("up", requireNotNull(pose).up.motionJson())

/** One site/anchor per frame batch. The Rust projection is shared by all stars of a frame. */
internal fun motionRequest(operation: String, trackingSky: Boolean,
    anchor: OpticalObservation? = null, site: ObserverSite? = null): JSONObject {
    val input = JSONObject().put("op", operation).put("tracking", trackingSky)
    if (trackingSky || anchor == null) return input
    val observer = requireNotNull(site)
    val pose = requireNotNull(anchor.pose)
    val geometry = requireNotNull(anchor.geometry)
    return input.put("site", JSONObject().put("latitudeDeg", observer.latitudeDeg)
        .put("longitudeDeg", observer.longitudeDeg).put("elevationMeters", observer.elevationMeters))
        .put("anchor", JSONObject().put("utc", anchor.stamp.utcMidpointMs)
            .put("elapsed", anchor.stamp.elapsedMidpointMs).put("uncertainty", anchor.stamp.clockUncertaintyMs)
            .put("right", pose.right.motionJson()).put("up", pose.up.motionJson())
            .put("forward", pose.forward.motionJson()).put("scale", requireNotNull(anchor.plateScaleDegPerPixel))
            .put("x", geometry.axisPixelX).put("y", geometry.axisPixelY)
            .put("mirror", geometry.parity == ImageParity.MIRRORED))
}

object OpticalRelativeMotion {
    fun predictedPixel(star: OpticalStarPsf, anchor: OpticalObservation, elapsedMs: Long,
        site: ObserverSite?, trackingSky: Boolean): Pair<Double, Double> {
        if (trackingSky) return star.x to star.y
        val predicted = motionRequest("predict", false, anchor, site)
            .put("elapsed", elapsedMs).put("star", star.motionJson()).evaluateMotion() as JSONArray
        return predicted.getDouble(0) to predicted.getDouble(1)
    }
}
