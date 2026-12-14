package com.indigo.mobileobservatory.astro

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryDouble
import com.indigo.mobileobservatory.domain.observatoryObject
import org.json.JSONObject

/**
 * Atmospheric conditions used for the refraction model. Defaults are the standard atmosphere that
 * NINA falls back to whenever no weather station is connected.
 */
data class RefractionParameters(
    val pressureHPa: Double = 1013.25,
    val temperatureC: Double = 15.0,
    /** Relative humidity as a fraction in [0, 1]. */
    val relativeHumidity: Double = 0.0,
    val wavelengthMicron: Double = 0.55
) {
    companion object {
        val STANDARD = RefractionParameters()
    }
}

/** The two constants of the `A tan z + B tan^3 z` refraction model, in radians. */
data class RefractionConstants(val a: Double, val b: Double)

/**
 * Port of SOFA's `iauRefco` plus the zenith-distance model it feeds.
 *
 * Refraction is only applied to altitudes above a few degrees during polar alignment, so the simple
 * two-term Green expansion is more than sufficient and avoids the near-horizon divergence.
 */
object Refraction {
    fun constants(parameters: RefractionParameters): RefractionConstants {
        val result = requireNotNull(
            callObservatoryDomain(
                "astro.refractionConstants",
                JSONObject().put("parameters", parameters.toJson())
            ).observatoryObject()
        )
        return RefractionConstants(
            a = requireNotNull(result.opt("a").observatoryDouble()),
            b = requireNotNull(result.opt("b").observatoryDouble())
        )
    }

    /**
     * Refraction in degrees for a given observed (refracted) altitude. Green's expansion is defined
     * in terms of the observed zenith distance, so this is the direct evaluation.
     */
    fun refractionAtObservedAltitudeDeg(
        observedAltitudeDeg: Double,
        constants: RefractionConstants
    ): Double = requireNotNull(
        callObservatoryDomain(
            "astro.refractionAtObservedAltitude",
            JSONObject()
                .put("observedAltitudeDeg", observedAltitudeDeg)
                .put("constants", constants.toJson())
        ).observatoryDouble()
    )

    /** Apparent altitude of an object whose geometric altitude is [trueAltitudeDeg]. */
    fun refractedAltitudeDeg(trueAltitudeDeg: Double, parameters: RefractionParameters): Double =
        refractedAltitudeDeg(trueAltitudeDeg, constants(parameters))

    fun refractedAltitudeDeg(trueAltitudeDeg: Double, constants: RefractionConstants): Double =
        requireNotNull(
            callObservatoryDomain(
                "astro.refractedAltitudeFromConstants",
                JSONObject()
                    .put("trueAltitudeDeg", trueAltitudeDeg)
                    .put("constants", constants.toJson())
            ).observatoryDouble()
        )

    /** Geometric altitude of an object seen at [observedAltitudeDeg]. */
    fun trueAltitudeDeg(observedAltitudeDeg: Double, constants: RefractionConstants): Double =
        requireNotNull(
            callObservatoryDomain(
                "astro.trueAltitudeFromConstants",
                JSONObject()
                    .put("observedAltitudeDeg", observedAltitudeDeg)
                    .put("constants", constants.toJson())
            ).observatoryDouble()
        )

    private fun RefractionParameters.toJson(): JSONObject = JSONObject()
        .put("pressureHPa", pressureHPa)
        .put("temperatureC", temperatureC)
        .put("relativeHumidity", relativeHumidity)
        .put("wavelengthMicron", wavelengthMicron)

    private fun RefractionConstants.toJson(): JSONObject = JSONObject()
        .put("a", a)
        .put("b", b)
}
