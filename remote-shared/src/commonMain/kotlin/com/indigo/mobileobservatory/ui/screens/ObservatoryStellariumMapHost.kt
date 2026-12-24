package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal data class ObservatorySkySelection(
    val name: String,
    val raHours: Double,
    val decDegrees: Double,
    val frame: String = "JNOW",
    val designations: List<String> = emptyList()
)

data class ObservatorySkyStyle(
    val equatorialGrid: Boolean = false,
    val azimuthalGrid: Boolean = false,
    val meridian: Boolean = false,
    val ecliptic: Boolean = false,
    val constellationLines: Boolean = true,
    val constellationLabels: Boolean = true,
    val constellationBounds: Boolean = false,
    val starHints: Boolean = true
)

data class ObservatoryMapCutout(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

@Composable
internal expect fun ObservatoryStellariumMapHost(
    selectedTarget: ObservatoryTargetUi?,
    mount: ObservatoryMountUi,
    skyStyle: ObservatorySkyStyle = ObservatorySkyStyle(),
    atmosphereVisible: Boolean = false,
    landscapeVisible: Boolean = false,
    horizonProfileJson: String? = null,
    showHorizonProfile: Boolean = true,
    timeEpochMillis: Long? = null,
    followMount: Boolean = false,
    mountFocusRequest: Int = 0,
    savedView: ObservatoryMapViewState? = null,
    cutouts: List<ObservatoryMapCutout> = emptyList(),
    visible: Boolean,
    focusRequest: Int,
    exposure: com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame? = null,
    onlineSurveyEnabled: Boolean = false,
    overlayRequest: StarMapOverlayRequest = StarMapOverlayRequest(),
    phoneFollow: Boolean = false,
    phoneOrientation: StarMapOrientationSample? = null,
    onBlankTap: () -> Unit = {},
    onFollowMountChanged: (Boolean) -> Unit = {},
    onPhoneFollowChanged: (Boolean) -> Unit = {},
    onViewChanged: (ObservatoryMapViewState) -> Unit = {},
    onSelection: (ObservatorySkySelection) -> Unit,
    modifier: Modifier = Modifier
)

internal fun parseObservatorySkySelection(payload: String): ObservatorySkySelection? {
    val root = runCatching { Json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
    val ra = root["raHours"]?.jsonPrimitive?.doubleOrNull ?: return null
    val dec = root["decDegrees"]?.jsonPrimitive?.doubleOrNull ?: return null
    if (!ra.isFinite() || !dec.isFinite() || dec !in -90.0..90.0) return null
    val designations = (root["designations"] as? JsonArray)
        ?.mapNotNull { element -> element.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
        ?.take(16)
        .orEmpty()
    val name = root["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
        ?: designations.firstOrNull()?.removePrefix("NAME ")?.trim()?.takeIf(String::isNotEmpty)
        ?: return null
    val frame = root["frame"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) ?: "JNOW"
    return ObservatorySkySelection(
        name = name,
        raHours = ((ra % 24.0) + 24.0) % 24.0,
        decDegrees = dec,
        frame = frame,
        designations = designations
    )
}

internal fun parseObservatoryMapView(payload: String): ObservatoryMapViewState? {
    val root = runCatching { Json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
    val ra = root["raHours"]?.jsonPrimitive?.doubleOrNull ?: return null
    val dec = root["decDegrees"]?.jsonPrimitive?.doubleOrNull ?: return null
    val fov = root["fovDegrees"]?.jsonPrimitive?.doubleOrNull ?: return null
    if (!ra.isFinite() || !dec.isFinite() || dec !in -90.0..90.0 || !fov.isFinite() || fov <= 0.0) return null
    val frame = root["frame"]?.jsonPrimitive?.contentOrNull
        ?.takeIf { it.equals("ICRF", true) || it.equals("J2000", true) }
        ?.let { "ICRF" }
        ?: "JNOW"
    return ObservatoryMapViewState(
        raHours = ((ra % 24.0) + 24.0) % 24.0,
        decDegrees = dec,
        fovDegrees = fov,
        frame = frame
    )
}

internal fun ObservatoryTargetUi.engineFrame(): String =
    when (frame.uppercase()) {
        "J2000", "ICRF" -> "ICRF"
        else -> "JNOW"
    }
