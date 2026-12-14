package com.indigo.mobileobservatory.astro

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryDouble
import com.indigo.mobileobservatory.domain.observatoryObject
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

data class EquatorialCoordinates(val raDeg: Double, val decDeg: Double)

data class TopocentricCoordinates(val altitudeDeg: Double, val azimuthDeg: Double)

data class ObserverSite(
    val latitudeDeg: Double,
    val longitudeDeg: Double,
    val elevationMeters: Double = 0.0
)

/**
 * Apparent-place coordinate reduction backed by the shared Rust domain library.
 *
 * Device acquisition and task orchestration remain in Kotlin. All frame,
 * sidereal-time, aberration and refraction calculations run in Rust.
 */
object CoordinateTransform {
    fun j2000ToTopocentric(
        coordinates: EquatorialCoordinates,
        instant: Instant,
        site: ObserverSite,
        refraction: RefractionParameters?
    ): TopocentricCoordinates {
        val result = requireNotNull(
            callObservatoryDomain(
                "astro.j2000ToTopocentric",
                request(coordinates, instant, site, refraction)
            ).observatoryObject()
        )
        return TopocentricCoordinates(
            altitudeDeg = requireNotNull(result.opt("altitudeDeg").observatoryDouble()),
            azimuthDeg = requireNotNull(result.opt("azimuthDeg").observatoryDouble())
        )
    }

    /** Project a complete catalog field through one Rust reduction context. */
    internal fun projectField(
        coordinates: List<EquatorialCoordinates>,
        instant: Instant,
        site: ObserverSite
    ): List<TopocentricCoordinates> {
        if (coordinates.isEmpty()) return emptyList()
        val result = callObservatoryDomain(
            "astro.projectField",
            JSONObject()
                .put("coordinates", JSONArray().also { array ->
                    coordinates.forEach { coordinate ->
                        array.put(
                            JSONObject()
                                .put("raDeg", coordinate.raDeg)
                                .put("decDeg", coordinate.decDeg)
                        )
                    }
                })
                .put("epochMillis", instant.toEpochMilli())
                .put("site", site.toJson())
        ) as? JSONArray ?: error("Observatory domain expected a projected field")
        require(result.length() == coordinates.size)
        return List(result.length()) { index ->
            val position = result.getJSONObject(index)
            TopocentricCoordinates(
                altitudeDeg = requireNotNull(position.opt("altitudeDeg").observatoryDouble()),
                azimuthDeg = requireNotNull(position.opt("azimuthDeg").observatoryDouble())
            )
        }
    }

    fun topocentricToJ2000(
        coordinates: TopocentricCoordinates,
        instant: Instant,
        site: ObserverSite,
        refraction: RefractionParameters?
    ): EquatorialCoordinates {
        val result = requireNotNull(
            callObservatoryDomain(
                "astro.topocentricToJ2000",
                JSONObject()
                    .put("altitudeDeg", coordinates.altitudeDeg)
                    .put("azimuthDeg", coordinates.azimuthDeg)
                    .put("epochMillis", instant.toEpochMilli())
                    .put("site", site.toJson())
                    .put("refraction", refraction?.toJson() ?: JSONObject.NULL)
            ).observatoryObject()
        )
        return EquatorialCoordinates(
            raDeg = requireNotNull(result.opt("raDeg").observatoryDouble()),
            decDeg = requireNotNull(result.opt("decDeg").observatoryDouble())
        )
    }

    internal data class HourAngleCoordinates(
        val hourAngleRad: Double,
        val declinationRad: Double
    )

    /** Apparent axes of a polar-aligned mount. Increasing right ascension decreases hour angle. */
    internal fun horizontalToEquatorial(
        altitudeDeg: Double,
        azimuthDeg: Double,
        latitudeDeg: Double
    ): HourAngleCoordinates {
        val result = requireNotNull(
            callObservatoryDomain(
                "astro.horizontalToEquatorial",
                JSONObject()
                    .put("altitudeDeg", altitudeDeg)
                    .put("azimuthDeg", azimuthDeg)
                    .put("latitudeDeg", latitudeDeg)
            ).observatoryObject()
        )
        return HourAngleCoordinates(
            hourAngleRad = requireNotNull(result.opt("hourAngleRad").observatoryDouble()),
            declinationRad = requireNotNull(result.opt("declinationRad").observatoryDouble())
        )
    }

    private fun request(
        coordinates: EquatorialCoordinates,
        instant: Instant,
        site: ObserverSite,
        refraction: RefractionParameters?
    ): JSONObject = JSONObject()
        .put("raDeg", coordinates.raDeg)
        .put("decDeg", coordinates.decDeg)
        .put("epochMillis", instant.toEpochMilli())
        .put("site", site.toJson())
        .put("refraction", refraction?.toJson() ?: JSONObject.NULL)

    private fun ObserverSite.toJson(): JSONObject = JSONObject()
        .put("latitudeDeg", latitudeDeg)
        .put("longitudeDeg", longitudeDeg)
        .put("elevationMeters", elevationMeters)

    private fun RefractionParameters.toJson(): JSONObject = JSONObject()
        .put("pressureHPa", pressureHPa)
        .put("temperatureC", temperatureC)
        .put("relativeHumidity", relativeHumidity)
        .put("wavelengthMicron", wavelengthMicron)
}
