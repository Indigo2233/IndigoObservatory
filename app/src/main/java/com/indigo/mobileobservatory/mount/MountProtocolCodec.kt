package com.indigo.mobileobservatory.mount

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryDouble
import com.indigo.mobileobservatory.domain.observatoryObject
import com.indigo.mobileobservatory.domain.observatoryString
import org.json.JSONObject

data class MountGotoCommands(val ra: String, val dec: String)

/** Pure protocol codec. Transport I/O stays in mount adapters. */
object MountProtocolCodec {
    fun parseLx200Coordinates(raResponse: String, decResponse: String): MountCoordinates =
        callObservatoryDomain(
            "mount.parseLx200",
            JSONObject()
                .put("raResponse", raResponse)
                .put("decResponse", decResponse)
        ).observatoryObject().let { coordinates ->
            requireNotNull(coordinates)
            MountCoordinates(
                raHours = requireNotNull(coordinates.opt("raHours").observatoryDouble()),
                decDeg = requireNotNull(coordinates.opt("decDeg").observatoryDouble())
            )
        }

    fun parseIoptronCoordinates(response: String): MountCoordinates {
        require(response.length == 20) { "Invalid iOptron coordinate response: $response" }
        val coordinates = callObservatoryDomain(
            "mount.parseIoptron",
            JSONObject().put("response", response)
        ).observatoryObject()
        requireNotNull(coordinates)
        return MountCoordinates(
            raHours = requireNotNull(coordinates.opt("raHours").observatoryDouble()),
            decDeg = requireNotNull(coordinates.opt("decDeg").observatoryDouble())
        )
    }

    fun encodeLx200Goto(coordinates: MountCoordinates): MountGotoCommands {
        require(coordinates.raHours.isFinite()) { "Target RA is invalid." }
        require(coordinates.decDeg.isFinite() && coordinates.decDeg in -90.0..90.0) {
            "Target Dec is invalid."
        }
        val commands = callObservatoryDomain(
            "mount.encodeLx200Goto",
            JSONObject()
                .put("raHours", coordinates.raHours)
                .put("decDeg", coordinates.decDeg)
        ).observatoryObject()
        requireNotNull(commands)
        return MountGotoCommands(
            ra = requireNotNull(commands.opt("ra").observatoryString()),
            dec = requireNotNull(commands.opt("dec").observatoryString())
        )
    }

    fun parseDmsDegrees(value: String): Double =
        requireNotNull(
            callObservatoryDomain(
                "mount.parseDmsDegrees",
                JSONObject().put("value", value)
            ).observatoryDouble()
        )
}
