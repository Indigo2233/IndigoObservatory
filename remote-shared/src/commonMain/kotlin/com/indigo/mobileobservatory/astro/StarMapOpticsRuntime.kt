package com.indigo.mobileobservatory.astro

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Minimal request contract shared by native Rust and the Host FOV RPC. */
sealed interface StarMapFovRequest {
    data class Eyepiece(
        val focalLengthMm: Double,
        val eyepieceFocalLengthMm: Double,
        val apparentFovDeg: Double
    ) : StarMapFovRequest

    data class Sensor(
        val focalLengthMm: Double,
        val pixelSizeUm: Double,
        val widthPx: Int,
        val heightPx: Int
    ) : StarMapFovRequest
}

interface StarMapHostFovClient {
    suspend fun computeStarMapFov(request: StarMapFovRequest): FovComputation?

    /** Old hosts return null, so sensor-angle controls stay disabled. */
    suspend fun computeSensorAngle(request: SensorAngleRequest): SensorAngleComputation? = null
}

object StarMapHostFovRpc {
    const val PATH = "/api/v1/star-map/fov"
}

internal fun StarMapFovRequest.toHostRpcJson(): String {
    val request = this
    return buildJsonObject {
        when (request) {
            is StarMapFovRequest.Eyepiece -> {
                put("mode", "EYEPIECE")
                put("focalLengthMm", request.focalLengthMm)
                put("eyepiece", buildJsonObject {
                    put("focalLengthMm", request.eyepieceFocalLengthMm)
                    put("apparentFovDeg", request.apparentFovDeg)
                })
            }
            is StarMapFovRequest.Sensor -> {
                put("mode", "SENSOR")
                put("focalLengthMm", request.focalLengthMm)
                put("sensor", buildJsonObject {
                    put("pixelSizeUm", request.pixelSizeUm)
                    put("widthPx", request.widthPx)
                    put("heightPx", request.heightPx)
                })
            }
        }
    }.toString()
}

private val STAR_MAP_OPTICS_JSON = Json

/** Parse a Rust-backed FOV response; invalid or denied responses stay unavailable. */
internal fun parseStarMapFovResponse(
    body: String,
    expected: StarMapFovRequest? = null
): FovComputation? {
    val response = runCatching {
        STAR_MAP_OPTICS_JSON.parseToJsonElement(body).jsonObject
    }.getOrNull() ?: return null
    if (response["ok"]?.jsonPrimitive?.booleanOrNull != true) return null
    val value = response["value"] as? JsonObject ?: return null
    return when (expected) {
        is StarMapFovRequest.Eyepiece -> value.eyepieceComputation()
        is StarMapFovRequest.Sensor -> value.sensorComputation()
        null -> {
            val mode = (value["mode"] as? JsonPrimitive)?.contentOrNull
            when (mode) {
                "EYEPIECE" -> value.eyepieceComputation()
                "SENSOR" -> value.sensorComputation()
                else -> null
            }
        }
    }
}

private fun JsonObject.eyepieceComputation(): FovComputation? {
    val circle = finiteDouble("circleDeg")?.takeIf { it > 0.0 } ?: return null
    return FovComputation(
        mode = FovInstrumentMode.EYEPIECE,
        circleDeg = circle,
        magnification = finiteDouble("magnification")?.takeIf { it > 0.0 }
    )
}

private fun JsonObject.sensorComputation(): FovComputation? {
    val width = finiteDouble("rectWidthDeg")?.takeIf { it > 0.0 } ?: return null
    val height = finiteDouble("rectHeightDeg")?.takeIf { it > 0.0 } ?: return null
    return FovComputation(
        mode = FovInstrumentMode.SENSOR,
        rectWidthDeg = width,
        rectHeightDeg = height
    )
}

private fun JsonObject.finiteDouble(key: String): Double? =
    this[key]?.jsonPrimitive?.doubleOrNull?.takeIf(Double::isFinite)

internal expect fun computeStarMapFovWithHostRust(
    request: StarMapFovRequest
): FovComputation?
