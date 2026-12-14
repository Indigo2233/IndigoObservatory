package com.indigo.mobileobservatory.astro

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryDouble
import com.indigo.mobileobservatory.domain.observatoryObject
import java.time.Instant
import org.json.JSONObject

/**
 * Convert between ICRS/J2000 equatorial coordinates and the true equator and
 * equinox of date (JNOW). Mount protocols and star-map taps use JNOW; catalogs
 * and ASTAP WCS use J2000/ICRF. Precession is about 20′ in 2026, so mixing the
 * two frames makes a 6′ precision-GOTO stop condition unreachable.
 */
object EquatorialEpoch {
    fun isJ2000(frame: String): Boolean {
        val normalized = frame.trim().uppercase()
        return normalized == "J2000" || normalized == "ICRF"
    }

    fun j2000ToJnow(
        coordinates: EquatorialCoordinates,
        instant: Instant = Instant.now()
    ): EquatorialCoordinates = rotate(coordinates, transpose = false, instant)

    fun jnowToJ2000(
        coordinates: EquatorialCoordinates,
        instant: Instant = Instant.now()
    ): EquatorialCoordinates = rotate(coordinates, transpose = true, instant)

    /**
     * RA hours / Dec degrees expressed in the mount frame (JNOW). Catalog and
     * ASTAP values tagged J2000/ICRF are precessed; JNOW values pass through.
     */
    fun toJnowHours(
        raHours: Double,
        decDeg: Double,
        frame: String,
        instant: Instant = Instant.now()
    ): Pair<Double, Double> {
        val stored = EquatorialCoordinates(
            raDeg = raHours.mod(24.0) * 15.0,
            decDeg = decDeg.coerceIn(-90.0, 90.0)
        )
        val jnow = if (isJ2000(frame)) j2000ToJnow(stored, instant) else stored
        return (jnow.raDeg / 15.0).mod(24.0) to jnow.decDeg
    }

    fun j2000DegToJnowHours(
        raDeg: Double,
        decDeg: Double,
        instant: Instant = Instant.now()
    ): Pair<Double, Double> {
        val jnow = j2000ToJnow(EquatorialCoordinates(raDeg, decDeg), instant)
        return (jnow.raDeg / 15.0).mod(24.0) to jnow.decDeg
    }

    private fun rotate(
        coordinates: EquatorialCoordinates,
        transpose: Boolean,
        instant: Instant
    ): EquatorialCoordinates {
        val rotated = requireNotNull(
            callObservatoryDomain(
                if (transpose) "astro.jnowToJ2000" else "astro.j2000ToJnow",
                JSONObject()
                    .put("raDeg", coordinates.raDeg)
                    .put("decDeg", coordinates.decDeg)
                    .put("epochMillis", instant.toEpochMilli())
            ).observatoryObject()
        )
        return EquatorialCoordinates(
            raDeg = requireNotNull(rotated.opt("raDeg").observatoryDouble()),
            decDeg = requireNotNull(rotated.opt("decDeg").observatoryDouble())
        )
    }
}
