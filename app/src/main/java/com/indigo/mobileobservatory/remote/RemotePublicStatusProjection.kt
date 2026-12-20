package com.indigo.mobileobservatory.remote

import java.time.Instant
import org.json.JSONObject

/**
 * Shapes `/api/v1/state` for the actual request authority. Active controllers
 * receive full device and task telemetry. Viewers, view-only sessions and
 * control-eligible sessions without the active lease receive only the public
 * summary and approved preview channels.
 */
internal fun projectRemoteStatus(
    rawBody: String,
    context: RemoteRequestContext,
    activeController: Boolean
): String {
    val root = runCatching { JSONObject(rawBody) }.getOrNull()
        ?: return if (activeController) rawBody else fallbackPublicStatus(context)

    val projected = if (activeController) root else buildPublicStatus(root, context)
    projected.put("role", context.role.name.lowercase())
    projected.put(
        "control",
        JSONObject()
            .put("held", context.control.held)
            .put("isController", activeController)
            .put("expiresAt", context.control.expiresAtMs?.let { Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL)
            .put("epoch", context.control.epoch)
    )
    projected.put(
        "client",
        JSONObject()
            .put("id", remotePublicClientId(context.sessionId))
            .put("kind", context.clientKind.name.lowercase())
    )
    return projected.toString()
}

private fun buildPublicStatus(root: JSONObject, context: RemoteRequestContext): JSONObject {
    val result = JSONObject()
    result.put("ok", root.optBoolean("ok", true))
    result.put("role", context.role.name.lowercase())
    root.optString("serverTime").takeIf(String::isNotBlank)?.let { result.put("serverTime", it) }

    val protocol = root.optJSONObject("protocol")
    if (protocol != null) {
        result.put("protocol", JSONObject(protocol.toString()))
    } else {
        result.put(
            "protocol",
            JSONObject()
                .put("version", REMOTE_PROTOCOL_VERSION)
                .put("minimumClientVersion", REMOTE_MINIMUM_CLIENT_PROTOCOL_VERSION)
        )
    }

    val host = JSONObject()
    host.copySelected(root.optJSONObject("host"), "phase", "clients", "useHotspot", "virtualObservation")
    result.put("host", host)

    val power = JSONObject()
    power.copySelected(
        root.optJSONObject("power"),
        "batteryPercent",
        "externalPower",
        "thermalStatus",
        "imageFps",
        "backgroundRestricted",
        "storageLow"
    )
    result.put("power", power)

    val camera = JSONObject()
    camera.copySelected(
        root.optJSONObject("camera"),
        "state",
        "name",
        "exposureUs",
        "gain",
        "gainLabel",
        "gainUnit",
        "offset",
        "offsetLabel",
        "binning",
        "imagingWidth",
        "imagingHeight",
        "previewPaused",
        "fps",
        "autoStretch",
        "lp750Enabled",
        "longExposureEnabled",
        "coolerOn",
        "targetTempTenths",
        "sensorTemperatureC",
        "coolingPowerPct",
        "coolingInfo",
        "simulated"
    )
    result.put("camera", camera)

    val mount = JSONObject()
    mount.copySelected(
        root.optJSONObject("mount"),
        "state",
        "motion",
        "motionLabel",
        "trackingEnabled",
        "trackingRate",
        "slewRate",
        "busy",
        "raHours",
        "decDegrees",
        "focusPosition",
        "focusMoving"
    )
    result.put("mount", mount)

    val focuser = JSONObject()
    focuser.copySelected(root.optJSONObject("focuser"), "connected", "position", "moving")
    result.put("focuser", focuser)

    val guide = JSONObject()
    guide.copySelected(
        root.optJSONObject("guide"),
        "connected",
        "running",
        "calibrating",
        "locked",
        "exposing",
        "status"
    )
    result.put("guide", guide)

    val sequence = JSONObject()
    sequence.copySelected(
        root.optJSONObject("sequence"),
        "phase",
        "framesDone",
        "plannedFrames",
        "locked",
        "requiresSkip"
    )
    result.put("sequence", sequence)

    val stack = JSONObject()
    stack.copySelected(
        root.optJSONObject("stack"),
        "phase",
        "received",
        "accepted",
        "rejected",
        "dropped"
    )
    result.put("stack", stack)

    val capture = JSONObject()
    capture.copySelected(root.optJSONObject("capture"), "captureFormat", "recordFormat")
    result.put("capture", capture)

    val recording = JSONObject()
    recording.copySelected(
        root.optJSONObject("recording"),
        "active",
        "finalizing",
        "format",
        "durationMs"
    )
    result.put("recording", recording)

    val rawFrames = root.optJSONObject("frames")
    val preferred = rawFrames?.optString("preferred").orEmpty().ifBlank { "main" }
    result.put(
        "frames",
        JSONObject()
            .put("main", rawFrames?.optLong("main", 0L) ?: 0L)
            .put("stack", rawFrames?.optLong("stack", 0L) ?: 0L)
            .put("guide", 0L)
            .put("preferred", if (preferred == "stack") "stack" else "main")
    )

    val rawAccessories = root.optJSONObject("accessories")
    val accessories = JSONObject()
    listOf("filterWheel", "cover", "rotator", "powerBox").forEach { name ->
        val source = rawAccessories?.optJSONObject(name)
        accessories.put(
            name,
            JSONObject().apply {
                copySelected(source, "connected")
            }
        )
    }
    result.put("accessories", accessories)
    result.put("devices", JSONObject())
    return result
}

private fun fallbackPublicStatus(context: RemoteRequestContext): String =
    JSONObject()
        .put("ok", true)
        .put("role", context.role.name.lowercase())
        .put("protocol", JSONObject().put("version", REMOTE_PROTOCOL_VERSION))
        .put("host", JSONObject())
        .toString()

private fun JSONObject.copySelected(source: JSONObject?, vararg keys: String) {
    if (source == null) return
    keys.forEach { key ->
        if (source.has(key)) put(key, source.opt(key))
    }
}
