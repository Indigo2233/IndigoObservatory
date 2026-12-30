package com.indigo.mobileobservatory.astrometry

import com.indigo.mobileobservatory.domain.ObservatoryDomainNative
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.pointing.ImageParity
import com.indigo.mobileobservatory.pointing.SkyDirection
import com.indigo.mobileobservatory.pointing.SkyPose
import com.indigo.mobileobservatory.pointing.SkyVector
import org.json.JSONObject

/** Strict TAN pixel projection in FITS 1-based coordinates. The parsed coefficients are immutable. */
class OpticalWcs private constructor(
    val header: Map<String, String>,
    val parity: ImageParity,
    val scaleDegPerPixel: Double,
    private val coefficients: DoubleArray
) {
    fun direction(x: Double, y: Double): SkyDirection {
        val values = requireNotNull(ObservatoryDomainNative.projectWcs(coefficients, DIRECTION, x, y))
        return SkyDirection(values[0], values[1])
    }

    /** Back-facing rays have no image. */
    fun pixel(direction: SkyDirection): Pair<Double, Double>? =
        ObservatoryDomainNative.projectWcs(coefficients, PIXEL, direction.raDeg, direction.decDeg)
            ?.let { it[0] to it[1] }

    fun pose(x: Double, y: Double): SkyPose {
        val values = requireNotNull(ObservatoryDomainNative.projectWcs(coefficients, POSE, x, y))
        fun vector(i: Int) = SkyVector(values[i], values[i + 1], values[i + 2])
        return SkyPose(vector(0), vector(3), vector(6))
    }

    companion object {
        private const val DIRECTION = 0
        private const val PIXEL = 1
        private const val POSE = 2

        fun parse(header: Map<String, String>): OpticalWcs {
            val snapshot = header.toMap()
            val parsed = callObservatoryDomain("optics.parseWcs", JSONObject(snapshot)) as JSONObject
            val values = parsed.getJSONArray("coefficients")
            return OpticalWcs(
                snapshot,
                if (parsed.getBoolean("mirrored")) ImageParity.MIRRORED else ImageParity.NORMAL,
                parsed.getDouble("scale"),
                DoubleArray(values.length()) { values.getDouble(it) }
            )
        }
    }
}
