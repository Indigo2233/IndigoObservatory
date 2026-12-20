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

/** Local persisted rotator calibration settings; calculations stay in Rust. */
data class SensorAngleConfiguration(
    val offsetDeg: Double = 0.0,
    val reversed: Boolean = false
)

object SensorAnglePreferenceKeys {
    const val OFFSET = "star_map_rotator_position_angle_offset"
    const val REVERSED = "star_map_rotator_position_angle_reversed"
}

/** Rust-backed rotator sensor-angle request. UI supplies inputs only. */
sealed interface SensorAngleRequest {
    data class Evaluate(
        val skyPositionAngleDeg: Double,
        val offsetDeg: Double,
        val reversed: Boolean,
        val mechanicalAngleDeg: Double? = null,
        val solvedSkyPositionAngleDeg: Double? = null
    ) : SensorAngleRequest

    data class Adjust(
        val skyPositionAngleDeg: Double,
        val deltaDeg: Double
    ) : SensorAngleRequest

    data class Normalize(
        val angleDeg: Double
    ) : SensorAngleRequest

    data class AngularError(
        val firstDeg: Double,
        val secondDeg: Double
    ) : SensorAngleRequest

    data class Calibrate(
        val solvedSkyPositionAngleDeg: Double,
        val mechanicalAngleDeg: Double,
        val reversed: Boolean
    ) : SensorAngleRequest

    data class SkyFromMechanical(
        val mechanicalAngleDeg: Double,
        val offsetDeg: Double,
        val reversed: Boolean
    ) : SensorAngleRequest
}

/** Numeric outputs returned by the Host/Rust angle computation. */
data class SensorAngleComputation(
    val normalizedAngleDeg: Double? = null,
    val normalizedSkyPositionAngleDeg: Double? = null,
    val targetMechanicalAngleDeg: Double? = null,
    val skyPositionAngleDeg: Double? = null,
    val normalizedSolvedSkyPositionAngleDeg: Double? = null,
    val angularErrorDeg: Double? = null,
    val calibratedOffsetDeg: Double? = null
)

private const val SENSOR_ANGLE_OPERATION = "sensorAngle"
private const val HOST_SENSOR_ANGLE_MODE = "SENSOR_ANGLE"

private val SensorAngleRequest.action: String
    get() = when (this) {
        is SensorAngleRequest.Evaluate -> "evaluate"
        is SensorAngleRequest.Adjust -> "adjust"
        is SensorAngleRequest.Normalize -> "normalize"
        is SensorAngleRequest.AngularError -> "angularError"
        is SensorAngleRequest.Calibrate -> "calibrate"
        is SensorAngleRequest.SkyFromMechanical -> "skyFromMechanical"
    }

internal fun SensorAngleRequest.toHostRpcJson(): String {
    val source = this
    return buildJsonObject {
        put("operation", SENSOR_ANGLE_OPERATION)
        put("action", source.action)
        when (source) {
            is SensorAngleRequest.Evaluate -> {
                put("mode", HOST_SENSOR_ANGLE_MODE)
                put("skyPositionAngleDeg", source.skyPositionAngleDeg)
                put("offsetDeg", source.offsetDeg)
                put("reversed", source.reversed)
                source.mechanicalAngleDeg?.let { put("mechanicalAngleDeg", it) }
                source.solvedSkyPositionAngleDeg?.let { put("solvedSkyPositionAngleDeg", it) }
            }
            is SensorAngleRequest.Adjust -> {
                put("skyPositionAngleDeg", source.skyPositionAngleDeg)
                put("deltaDeg", source.deltaDeg)
            }
            is SensorAngleRequest.Normalize -> put("angleDeg", source.angleDeg)
            is SensorAngleRequest.AngularError -> {
                put("firstDeg", source.firstDeg)
                put("secondDeg", source.secondDeg)
            }
            is SensorAngleRequest.Calibrate -> {
                put("solvedSkyPositionAngleDeg", source.solvedSkyPositionAngleDeg)
                put("mechanicalAngleDeg", source.mechanicalAngleDeg)
                put("reversed", source.reversed)
            }
            is SensorAngleRequest.SkyFromMechanical -> {
                put("mechanicalAngleDeg", source.mechanicalAngleDeg)
                put("offsetDeg", source.offsetDeg)
                put("reversed", source.reversed)
            }
        }
    }.toString()
}

private val STAR_MAP_SENSOR_ANGLE_JSON = Json

/** Parse a Rust-backed rotator sensor-angle response; invalid or old responses stay unavailable. */
internal fun parseStarMapSensorAngleResponse(
    body: String,
    expected: SensorAngleRequest? = null
): SensorAngleComputation? {
    val response = runCatching {
        STAR_MAP_SENSOR_ANGLE_JSON.parseToJsonElement(body).jsonObject
    }.getOrNull() ?: return null
    if (response["ok"]?.jsonPrimitive?.booleanOrNull != true) return null
    val value = response["value"] as? JsonObject ?: return null
    if (value.stringOrNull("operation") != SENSOR_ANGLE_OPERATION) return null
    val action = value.stringOrNull("action") ?: return null
    if (expected != null && action != expected.action) return null
    val computation = SensorAngleComputation(
        normalizedAngleDeg = value.finiteDouble("normalizedAngleDeg"),
        normalizedSkyPositionAngleDeg = value.finiteDouble("normalizedSkyPositionAngleDeg"),
        targetMechanicalAngleDeg = value.finiteDouble("targetMechanicalAngleDeg"),
        skyPositionAngleDeg = value.finiteDouble("skyPositionAngleDeg"),
        normalizedSolvedSkyPositionAngleDeg = value.finiteDouble("normalizedSolvedSkyPositionAngleDeg"),
        angularErrorDeg = value.finiteDouble("angularErrorDeg"),
        calibratedOffsetDeg = value.finiteDouble("calibratedOffsetDeg")
    )
    return when (action) {
        "evaluate" -> computation.takeIf {
            it.normalizedSkyPositionAngleDeg != null && it.targetMechanicalAngleDeg != null
        }
        "adjust" -> computation.takeIf { it.normalizedSkyPositionAngleDeg != null }
        "normalize" -> computation.takeIf { it.normalizedAngleDeg != null }
        "angularError" -> computation.takeIf { it.angularErrorDeg != null }
        "calibrate" -> computation.takeIf {
            it.normalizedSolvedSkyPositionAngleDeg != null && it.calibratedOffsetDeg != null
        }
        "skyFromMechanical" -> computation.takeIf { it.skyPositionAngleDeg != null }
        else -> null
    }
}

private fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotEmpty)

private fun JsonObject.finiteDouble(key: String): Double? =
    this[key]?.jsonPrimitive?.doubleOrNull?.takeIf(Double::isFinite)

internal expect fun computeSensorAngleWithLocalRust(
    request: SensorAngleRequest
): SensorAngleComputation?

/** Android invokes JNI directly; browser targets return null and require the Host RPC. */
fun computeStarMapSensorAngleWithHostRust(
    request: SensorAngleRequest
): SensorAngleComputation? = computeSensorAngleWithLocalRust(request)

/**
 * Remote sessions use the existing Host FOV channel. An old host returning an
 * unsupported response yields null; there is no client-side angle fallback.
 */
suspend fun StarMapHostFovClient?.computeStarMapSensorAngle(
    request: SensorAngleRequest
): SensorAngleComputation? =
    if (this != null) computeSensorAngle(request) else computeStarMapSensorAngleWithHostRust(request)
