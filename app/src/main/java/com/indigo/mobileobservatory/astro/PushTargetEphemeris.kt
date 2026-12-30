package com.indigo.mobileobservatory.astro

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset

/** Named moving targets supported in manual night-time guidance. Fixed sky positions have no body id. */
enum class PushSolarBody {
    Moon, Mercury, Venus, Mars, Jupiter, Saturn, Uranus, Neptune, Pluto;

    fun position(at: Instant, site: ObserverSite?): EquatorialCoordinates {
        val utc = at.atOffset(ZoneOffset.UTC)
        val request = JSONObject()
            .put("body", name)
            .put("year", utc.year).put("month", utc.monthValue).put("day", utc.dayOfMonth)
            .put("hour", utc.hour).put("minute", utc.minute).put("second", utc.second).put("nano", utc.nano)
        if (site != null) {
            request.put("site", JSONObject()
                .put("latitudeDeg", site.latitudeDeg).put("longitudeDeg", site.longitudeDeg)
                .put("elevationMeters", site.elevationMeters))
        }
        val position = callObservatoryDomain("astro.pushTarget", request) as JSONObject
        return EquatorialCoordinates(position.getDouble("raDeg"), position.getDouble("decDeg"))
    }

    companion object {
        // Retain the same conservative margin for optical field confirmation.
        const val MARGIN_DEG = 1.0 / 60.0
        fun fromId(value: String?): PushSolarBody? = entries.firstOrNull { it.name == value }
    }
}
