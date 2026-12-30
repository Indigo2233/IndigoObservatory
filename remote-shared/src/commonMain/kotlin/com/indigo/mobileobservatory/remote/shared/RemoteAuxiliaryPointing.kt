package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.model.AuxiliaryOfferUi
import com.indigo.mobileobservatory.ui.model.AuxiliaryPointingUi
import com.indigo.mobileobservatory.ui.model.AuxiliaryProgressUi
import com.indigo.mobileobservatory.ui.model.AuxiliaryPushSampleUi
import com.indigo.mobileobservatory.ui.model.CenteringIssue
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import com.indigo.mobileobservatory.ui.model.PrimaryEstimateUi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

const val AUXILIARY_POINTING = "pointing.auxiliary"
const val MAIN_CENTER_SETTINGS = "mount.precisionGoto.settings"


private fun JsonObject.issue(key: String): CenteringIssue? = if (!hasValue(key)) null else
    CenteringIssue.entries.firstOrNull { it.name == str(key) } ?: CenteringIssue.BUSY

private fun JsonObject.offer(secondaryOnly: Boolean): AuxiliaryOfferUi? {
    val eye = bool("eyepiece") ?: return null
    if (eye && secondaryOnly) return null
    return AuxiliaryOfferUi(
        eye, bool("handoff") ?: return null,
        dbl("fieldDiameterDeg"), dbl("residualArcmin"), dbl("temporaryExposureUs")?.toFloat(),
        issue("issue")
    )
}

internal fun JsonObject.pointingProjection(): AuxiliaryPointingUi? {
    return AuxiliaryPointingUi(
        camera = nonEmptyString("camera") ?: return null,
        revision = nonEmptyString("revision") ?: return null,
        primary = obj("primary")?.offer(false),
        secondary = obj("secondary")?.offer(true),
        pushIssue = issue("pushIssue")
    )
}

internal fun JsonObject.auxiliaryProgress(): AuxiliaryProgressUi? {
    val id = nonEmptyString("id") ?: return null
    val solarBody = nonEmptyString("solarBody")
    return AuxiliaryProgressUi(
        id,
        ObservatoryTargetUi(
            id = solarBody ?: id, name = nonEmptyString("name") ?: return null,
            raHours = dbl("raHours")?.takeIf { it in 0.0..24.0 } ?: return null,
            decDegrees = dbl("decDegrees")?.takeIf { it in -90.0..90.0 } ?: return null,
            frame = str("frame")?.takeIf { it == "J2000" || it == "JNOW" } ?: return null,
            solarBody = solarBody
        ),
        solarBody, bool("secondaryOnly") ?: return null, bool("eyepiece") ?: return null,
        bool("handoff") ?: return null, dbl("toleranceArcmin"), dbl("errorArcmin"), dbl("uncertaintyArcmin")
    )
}

fun parseAuxiliaryPush(text: String): AuxiliaryPushSampleUi? = parsed(text)?.pushSample()

internal fun JsonObject.pushSample(): AuxiliaryPushSampleUi? {
    return AuxiliaryPushSampleUi(
        long("utcMs")?.takeIf { it > 0 } ?: return null,
        dbl("altDeg")?.takeIf { it in -180.0..180.0 } ?: return null,
        dbl("azDeg")?.takeIf { it in -180.0..180.0 },
        dbl("separationDeg")?.takeIf { it in 0.0..180.0 } ?: return null,
        dbl("uncertaintyDeg")?.takeIf { it.isFinite() && it > 0 } ?: return null
    )
}

internal fun JsonObject.primaryEstimate(): PrimaryEstimateUi? {
    return PrimaryEstimateUi(
        dbl("raDeg")?.takeIf { it in 0.0..360.0 } ?: return null,
        dbl("decDeg")?.takeIf { it in -90.0..90.0 } ?: return null,
        dbl("uncertaintyDeg")?.takeIf { it.isFinite() && it > 0 } ?: return null,
        long("utcMs") ?: return null
    )
}

// The native client has an org.json envelope. Keep the optional extension identical on both clients.
private fun parsed(text: String) = runCatching { remoteJson.parseToJsonElement(text).jsonObject }.getOrNull()
fun parseAuxiliaryPointing(text: String): AuxiliaryPointingUi? = parsed(text)?.pointingProjection()
fun parseAuxiliaryProgress(text: String): AuxiliaryProgressUi? = parsed(text)?.auxiliaryProgress()
fun parsePrimaryEstimate(text: String): PrimaryEstimateUi? = parsed(text)?.primaryEstimate()
