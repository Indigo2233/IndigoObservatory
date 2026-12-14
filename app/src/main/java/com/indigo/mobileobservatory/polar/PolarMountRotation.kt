package com.indigo.mobileobservatory.polar

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryObject
import org.json.JSONObject

/**
 * Mechanical knob rotation in north/west/zenith coordinates.
 *
 * Align the initial azimuth with the pole's meridian, change altitude about its horizontal
 * adjustment axis, then restore the residual azimuth. The signed altitude convention already
 * accounts for the hemisphere. Applied to the measured mount axis, this gives the axis described
 * by the supplied residuals, including simultaneous azimuth and altitude corrections.
 */
internal object PolarMountRotation {
    fun forResidual(
        vector: PolarVector3,
        initialAzimuthErrorDeg: Double,
        initialAltitudeErrorDeg: Double,
        residualAzimuthErrorDeg: Double,
        residualAltitudeErrorDeg: Double
    ): PolarVector3 = rotate(
        vector = vector,
        initialAzimuthErrorDeg = initialAzimuthErrorDeg,
        initialAltitudeErrorDeg = initialAltitudeErrorDeg,
        residualAzimuthErrorDeg = residualAzimuthErrorDeg,
        residualAltitudeErrorDeg = residualAltitudeErrorDeg,
        inverse = false
    )

    fun inverseForResidual(
        vector: PolarVector3,
        initialAzimuthErrorDeg: Double,
        initialAltitudeErrorDeg: Double,
        residualAzimuthErrorDeg: Double,
        residualAltitudeErrorDeg: Double
    ): PolarVector3 = rotate(
        vector = vector,
        initialAzimuthErrorDeg = initialAzimuthErrorDeg,
        initialAltitudeErrorDeg = initialAltitudeErrorDeg,
        residualAzimuthErrorDeg = residualAzimuthErrorDeg,
        residualAltitudeErrorDeg = residualAltitudeErrorDeg,
        inverse = true
    )

    private fun rotate(
        vector: PolarVector3,
        initialAzimuthErrorDeg: Double,
        initialAltitudeErrorDeg: Double,
        residualAzimuthErrorDeg: Double,
        residualAltitudeErrorDeg: Double,
        inverse: Boolean
    ): PolarVector3 {
        val result = requireNotNull(
            callObservatoryDomain(
                "polar.rotateForResidual",
                JSONObject()
                    .put("vector", vector.toDomainJson())
                    .put("initialAzimuthErrorDeg", initialAzimuthErrorDeg)
                    .put("initialAltitudeErrorDeg", initialAltitudeErrorDeg)
                    .put("residualAzimuthErrorDeg", residualAzimuthErrorDeg)
                    .put("residualAltitudeErrorDeg", residualAltitudeErrorDeg)
                    .put("inverse", inverse)
            ).observatoryObject()
        )
        return result.getJSONObject("vector").toPolarVector3()
    }
}
