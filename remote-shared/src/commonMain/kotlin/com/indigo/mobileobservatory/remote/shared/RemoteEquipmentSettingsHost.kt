package com.indigo.mobileobservatory.remote.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentCameraSettings
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentCoverSettings
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentPowerTarget
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentPowerTargetKind
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsChoice
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsFailure
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsFailureKind
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsHost
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsKind
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsRange
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentSettingsSnapshot
import com.indigo.mobileobservatory.ui.screens.ObservatoryPowerInterfaceKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.math.abs

internal class RemoteEquipmentCommandAuthorization(
    internal val connection: Any,
    internal val credential: String,
    internal val controlEpoch: Long
)

internal fun RemoteEquipmentCommandAuthorization.isStillAuthorized(
    currentConnection: Any?,
    currentCredential: String?,
    current: RemoteUiState
): Boolean = currentConnection === connection &&
    currentCredential == credential &&
    current.canControl &&
    (current.snapshot?.control?.epoch ?: 0L) == controlEpoch

internal sealed interface RemoteEquipmentCommandOutcome {
    data class Accepted(val result: JsonObject?) : RemoteEquipmentCommandOutcome
    data class Rejected(val message: String) : RemoteEquipmentCommandOutcome
}

internal sealed interface RemoteEquipmentStateOutcome {
    data class Current(val snapshot: RemoteSnapshot) : RemoteEquipmentStateOutcome
    data class Rejected(val message: String) : RemoteEquipmentStateOutcome
}

/**
 * Equipment-only fields that `/api/v1/state` already carries for the active
 * controller, without adding them to the shared public protocol model.
 */
data class RemoteEquipmentSettingsProjection(
    val camera: RemoteCameraEquipmentProjection? = null,
    val focuser: RemoteFocuserEquipmentProjection? = null,
    val cover: RemoteCoverEquipmentProjection? = null,
    val rotator: RemoteRotatorEquipmentProjection? = null,
    val powerBox: RemotePowerBoxEquipmentProjection? = null
)

data class RemoteCameraEquipmentProjection(
    val defaults: RemoteCameraDefaultsProjection? = null,
    val nativeReadoutModes: List<ObservatoryEquipmentSettingsChoice> = emptyList(),
    val currentNativeReadoutModeId: String? = null,
    val supportsOverscan: Boolean = false
)

data class RemoteCameraDefaultsProjection(
    val readoutMode: String? = null,
    val nativeReadoutModeId: String? = null,
    val gain: Double? = null,
    val offset: Double? = null,
    val pixelFormat: String? = null,
    val includeOverscan: Boolean = false
)

data class RemoteFocuserDefaultsProjection(
    val fineStep: Int = 10,
    val coarseStep: Int = 100,
    val maxStep: Int? = null,
    val direction: Int = 0,
    val backlashSteps: Int = 0,
    val backlashDirection: Int = 0
)

data class RemoteFocuserEquipmentProjection(
    val name: String = "",
    val defaults: RemoteFocuserDefaultsProjection? = null
)

data class RemoteCoverDefaultsProjection(
    val openAngle: Int = 0,
    val closedAngle: Int = 0,
    val workingAngle: Int = 0,
    val brightness: Int? = null
)

data class RemoteCoverEquipmentProjection(
    val defaults: RemoteCoverDefaultsProjection? = null
)

data class RemoteRotatorEquipmentProjection(
    val stepsPerDegree: Int = 1,
    val supportsHold: Boolean = false
)

data class RemotePowerBoxEquipmentProjection(
    val identity: String = "",
    val targets: List<ObservatoryEquipmentPowerTarget> = emptyList(),
    val interfaceNames: Map<String, String> = emptyMap()
)

fun parseRemoteEquipmentSettingsProjection(root: JsonObject): RemoteEquipmentSettingsProjection {
    val cameraObject = root.jsonObject("camera")
    val cameraDefaults = cameraObject?.obj("defaults")
    val camera = cameraObject?.let { camera ->
        RemoteCameraEquipmentProjection(
            defaults = cameraDefaults?.let { defaults ->
                RemoteCameraDefaultsProjection(
                    readoutMode = defaults.str("readoutMode"),
                    nativeReadoutModeId = defaults.str("nativeReadoutModeId"),
                    gain = defaults.dbl("gain"),
                    offset = defaults.dbl("offset"),
                    pixelFormat = defaults.str("pixelFormat"),
                    includeOverscan = defaults.bool("includeOverscan") ?: false
                )
            },
            nativeReadoutModes = camera.objects("nativeReadoutModes").mapNotNull { mode ->
                val id = mode.str("id") ?: return@mapNotNull null
                ObservatoryEquipmentSettingsChoice(id, mode.str("displayName") ?: id)
            },
            currentNativeReadoutModeId = camera.str("nativeReadoutModeId"),
            supportsOverscan = camera.bool("supportsOverscan") ?: false
        )
    }
    val focuserObject = root.obj("focuser")
    val focuserDefaults = focuserObject?.obj("defaults")
    val focuser = focuserDefaults?.let { defaults ->
        RemoteFocuserEquipmentProjection(
            name = focuserObject.obj("info")?.str("name").orEmpty(),
            defaults = RemoteFocuserDefaultsProjection(
                fineStep = defaults.integer("fineStep") ?: 10,
                coarseStep = defaults.integer("coarseStep") ?: 100,
                maxStep = defaults.integer("maxStep"),
                direction = defaults.integer("direction") ?: 0,
                backlashSteps = defaults.integer("backlashSteps") ?: 0,
                backlashDirection = defaults.integer("backlashDirection") ?: 0
            )
        )
    }
    val accessories = root.obj("accessories")
    val coverDefaults = accessories?.obj("cover")?.obj("defaults")
    val cover = coverDefaults?.let { defaults ->
        RemoteCoverEquipmentProjection(
            defaults = RemoteCoverDefaultsProjection(
                openAngle = defaults.integer("openAngle") ?: 0,
                closedAngle = defaults.integer("closedAngle") ?: 0,
                workingAngle = defaults.integer("workingAngle") ?: 0,
                brightness = defaults.integer("brightness")
            )
        )
    }
    val rotatorObject = accessories?.obj("rotator")
    val rotator = rotatorObject?.let {
        RemoteRotatorEquipmentProjection(
            stepsPerDegree = it.integer("stepsPerDegree") ?: 1,
            supportsHold = it.bool("supportsHold") ?: false
        )
    }
    val powerBoxObject = accessories?.obj("powerBox")
    val powerCapabilities = powerBoxObject?.obj("capabilities")
    val powerBox = powerCapabilities?.let { capabilities ->
        val targets = buildList {
            capabilities.objects("dcOutputs").forEach { output ->
                val address = output.integer("commandAddress") ?: return@forEach
                add(
                    ObservatoryEquipmentPowerTarget(
                        key = ObservatoryPowerInterfaceKeys.dc(address),
                        kind = ObservatoryEquipmentPowerTargetKind.DC,
                        number = address
                    )
                )
            }
            capabilities.obj("usbMasterOutput")?.let { output ->
                output.integer("commandAddress")?.let { address ->
                    add(
                        ObservatoryEquipmentPowerTarget(
                            key = ObservatoryPowerInterfaceKeys.usbMaster(address),
                            kind = ObservatoryEquipmentPowerTargetKind.USB_MASTER
                        )
                    )
                }
            }
            capabilities.objects("usbOutputs").forEach { output ->
                val address = output.integer("commandAddress") ?: return@forEach
                val number = (output.integer("index") ?: 0) + 1
                add(
                    ObservatoryEquipmentPowerTarget(
                        key = ObservatoryPowerInterfaceKeys.usb(address),
                        kind = ObservatoryEquipmentPowerTargetKind.USB,
                        number = number
                    )
                )
            }
            capabilities.objects("dewHeaters").forEach { heater ->
                val number = (heater.integer("index") ?: 0) + 1
                add(
                    ObservatoryEquipmentPowerTarget(
                        key = ObservatoryPowerInterfaceKeys.dew(number),
                        kind = ObservatoryEquipmentPowerTargetKind.DEW,
                        number = number
                    )
                )
            }
        }
        RemotePowerBoxEquipmentProjection(
            identity = capabilities.str("identity").orEmpty(),
            targets = targets,
            interfaceNames = powerBoxObject.obj("interfaceNames")?.mapValues { (_, value) ->
                (value as? JsonPrimitive)?.contentOrNull.orEmpty()
            }.orEmpty()
        )
    }
    return RemoteEquipmentSettingsProjection(camera, focuser, cover, rotator, powerBox)
}

fun remoteEquipmentSettingsSnapshot(
    remote: RemoteSnapshot?,
    projection: RemoteEquipmentSettingsProjection?,
    deviceKey: String
): ObservatoryEquipmentSettingsSnapshot? {
    if (remote == null || projection == null) return null
    return when (deviceKey) {
        "main_camera" -> {
            val camera = remote.camera
            val extra = projection.camera ?: return null
            val defaults = extra.defaults ?: return null
            val identity = camera.serialNumber ?: camera.name ?: "disconnected"
            val gainCapability = camera.gainCapability
            val offsetRange = if (camera.offsetMin != null && camera.offsetMax != null) {
                ObservatoryEquipmentSettingsRange(
                    label = camera.offsetLabel.orEmpty(),
                    min = camera.offsetMin.toFloat(),
                    max = camera.offsetMax.toFloat()
                )
            } else null
            ObservatoryEquipmentSettingsSnapshot(
                deviceKey = "camera:$identity",
                kind = ObservatoryEquipmentSettingsKind.CAMERA,
                title = camera.name.orEmpty(),
                connected = camera.connected,
                values = mapOf(
                    "readout" to (defaults.readoutMode ?: camera.readoutMode),
                    "native" to (defaults.nativeReadoutModeId ?: extra.currentNativeReadoutModeId).orEmpty(),
                    "format" to (defaults.pixelFormat ?: camera.pixelFormat),
                    "gain" to (defaults.gain ?: camera.gain).toString(),
                    "offset" to (defaults.offset ?: camera.offset)?.toString().orEmpty(),
                    "overscan" to if (defaults.includeOverscan) "1" else "0"
                ),
                camera = ObservatoryEquipmentCameraSettings(
                    nativeReadoutModes = extra.nativeReadoutModes,
                    readoutModes = camera.supportedReadoutModes.map {
                        ObservatoryEquipmentSettingsChoice(it, it)
                    },
                    gain = gainCapability?.let {
                        ObservatoryEquipmentSettingsRange(
                            label = it.label,
                            unit = it.unit,
                            min = it.min.toFloat(),
                            max = it.max.toFloat()
                        )
                    },
                    pixelFormats = camera.supportedPixelFormats.map {
                        ObservatoryEquipmentSettingsChoice(it, it)
                    },
                    offset = offsetRange,
                    supportsOverscan = extra.supportsOverscan
                )
            )
        }
        "focuser" -> {
            val focuser = remote.focuser
            val extra = projection.focuser ?: return null
            val defaults = extra.defaults ?: return null
            ObservatoryEquipmentSettingsSnapshot(
                deviceKey = "focuser:${extra.name}",
                kind = ObservatoryEquipmentSettingsKind.FOCUSER,
                title = extra.name,
                connected = focuser.connected,
                values = mapOf(
                    "fine" to defaults.fineStep.toString(),
                    "coarse" to defaults.coarseStep.toString(),
                    "max" to defaults.maxStep?.toString().orEmpty(),
                    "direction" to defaults.direction.toString(),
                    "backlash" to defaults.backlashSteps.toString(),
                    "backlashDirection" to defaults.backlashDirection.toString()
                ),
                busy = focuser.moving
            )
        }
        "cover" -> {
            val cover = remote.accessories.cover
            val defaults = projection.cover?.defaults ?: return null
            ObservatoryEquipmentSettingsSnapshot(
                deviceKey = "cover:${cover.deviceInfo.orEmpty()}",
                kind = ObservatoryEquipmentSettingsKind.COVER,
                title = cover.deviceInfo.orEmpty(),
                connected = cover.connected,
                values = mapOf(
                    "open" to defaults.openAngle.toString(),
                    "closed" to defaults.closedAngle.toString(),
                    "working" to defaults.workingAngle.toString(),
                    "brightness" to defaults.brightness?.toString().orEmpty()
                ),
                cover = ObservatoryEquipmentCoverSettings(cover.maxBrightness)
            )
        }
        "filter_wheel" -> {
            val wheel = remote.accessories.filterWheel
            val count = wheel.slotCount.coerceIn(1, 16)
            val values = buildMap {
                put("count", count.toString())
                put("bidirectional", if (wheel.bidirectional) "1" else "0")
                repeat(16) { index -> put("name$index", wheel.slotNames.getOrNull(index).orEmpty()) }
            }
            ObservatoryEquipmentSettingsSnapshot(
                deviceKey = "filter:${wheel.name.orEmpty()}",
                kind = ObservatoryEquipmentSettingsKind.FILTER_WHEEL,
                title = wheel.name.orEmpty(),
                connected = wheel.connected,
                values = values
            )
        }
        "rotator" -> {
            val rotator = remote.accessories.rotator
            val extra = projection.rotator ?: return null
            ObservatoryEquipmentSettingsSnapshot(
                deviceKey = "rotator:${rotator.deviceInfo.orEmpty()}",
                kind = ObservatoryEquipmentSettingsKind.ROTATOR,
                title = rotator.deviceInfo.orEmpty(),
                connected = rotator.connected,
                values = mapOf(
                    "scale" to extra.stepsPerDegree.toString(),
                    "reverse" to if (rotator.reversed) "1" else "0",
                    "hold" to if (rotator.hold) "1" else "0"
                ),
                rotatorSupportsHold = extra.supportsHold
            )
        }
        "power_box" -> {
            val power = remote.accessories.powerBox
            val extra = projection.powerBox ?: return null
            ObservatoryEquipmentSettingsSnapshot(
                deviceKey = "power:${extra.identity}",
                kind = ObservatoryEquipmentSettingsKind.POWER_BOX,
                title = extra.identity,
                connected = power.connected,
                values = extra.targets.associate { it.key to extra.interfaceNames[it.key].orEmpty() },
                powerTargets = extra.targets
            )
        }
        else -> null
    }
}

internal fun ObservatoryEquipmentSettingsSnapshot?.matchesOriginalDevice(
    expectedDeviceKey: String,
    expectedKind: ObservatoryEquipmentSettingsKind
): Boolean {
    val snapshot = this ?: return false
    return snapshot.connected &&
        snapshot.kind == expectedKind &&
        snapshot.deviceKey == expectedDeviceKey
}

internal data class RemoteEquipmentSaveStep(
    val keys: List<String>,
    val command: JsonObject,
    val expected: Map<String, String>
)

internal sealed interface RemoteEquipmentSaveExecution {
    data class Applied(val values: Map<String, String>) : RemoteEquipmentSaveExecution
    data class Failed(val failure: ObservatoryEquipmentSettingsFailure) : RemoteEquipmentSaveExecution
}

internal fun remoteEquipmentSaveSteps(
    kind: ObservatoryEquipmentSettingsKind,
    fields: Map<String, String>,
    rotatorSupportsHold: Boolean
): List<RemoteEquipmentSaveStep> = when (kind) {
    ObservatoryEquipmentSettingsKind.CAMERA -> {
        val expected = buildMap {
            fields["readout"]?.takeIf(String::isNotBlank)?.let { put("readout", it) }
            fields["native"]?.takeIf(String::isNotBlank)?.let { put("native", it) }
            fields["format"]?.takeIf(String::isNotBlank)?.let { put("format", it) }
            fields["gain"]?.takeIf(String::isNotBlank)?.let { put("gain", it) }
            fields["offset"]?.takeIf(String::isNotBlank)?.let { put("offset", it) }
            put("overscan", if (fields["overscan"] == "1") "1" else "0")
        }
        listOf(
            RemoteEquipmentSaveStep(
                keys = expected.keys.toList(),
                expected = expected,
                command = buildJsonObject {
                    put("type", "device.cameraDefaults.save")
                    putOptionalString("readoutMode", fields["readout"])
                    putOptionalString("nativeReadoutModeId", fields["native"])
                    putOptionalDouble("gain", fields["gain"]?.toDoubleOrNull())
                    putOptionalDouble("offset", fields["offset"]?.toDoubleOrNull())
                    putOptionalString("pixelFormat", fields["format"])
                    put("includeOverscan", fields["overscan"] == "1")
                }
            )
        )
    }
    ObservatoryEquipmentSettingsKind.FOCUSER -> {
        val expected = buildMap {
            put("fine", fields.getValue("fine"))
            put("coarse", fields.getValue("coarse"))
            fields["max"]?.takeIf(String::isNotBlank)?.let { put("max", it) }
            put("direction", fields.getValue("direction"))
            put("backlash", fields.getValue("backlash"))
            put("backlashDirection", fields.getValue("backlashDirection"))
        }
        listOf(
            RemoteEquipmentSaveStep(
                keys = expected.keys.toList(),
                expected = expected,
                command = buildJsonObject {
                    put("type", "device.focuserDefaults.save")
                    put("fineStep", fields.getValue("fine").toInt())
                    put("coarseStep", fields.getValue("coarse").toInt())
                    putOptionalInt("maxStep", fields["max"]?.toIntOrNull())
                    put("direction", fields.getValue("direction").toInt())
                    put("backlashSteps", fields.getValue("backlash").toInt())
                    put("backlashDirection", fields.getValue("backlashDirection").toInt())
                }
            )
        )
    }
    ObservatoryEquipmentSettingsKind.COVER -> {
        val expected = buildMap {
            put("open", fields.getValue("open"))
            put("closed", fields.getValue("closed"))
            put("working", fields.getValue("working"))
            fields["brightness"]?.takeIf(String::isNotBlank)?.let { put("brightness", it) }
        }
        listOf(
            RemoteEquipmentSaveStep(
                keys = expected.keys.toList(),
                expected = expected,
                command = buildJsonObject {
                    put("type", "device.coverDefaults.save")
                    put("openAngle", fields.getValue("open").toInt())
                    put("closedAngle", fields.getValue("closed").toInt())
                    put("workingAngle", fields.getValue("working").toInt())
                    putOptionalInt("brightness", fields["brightness"]?.toIntOrNull())
                }
            )
        )
    }
    ObservatoryEquipmentSettingsKind.FILTER_WHEEL -> {
        val count = fields.getValue("count").toInt().coerceIn(1, 16)
        val names = (0 until count).map { index ->
            fields["name$index"]?.trim()?.takeIf(String::isNotEmpty) ?: "${index + 1}"
        }
        val expected = buildMap {
            put("count", count.toString())
            put("bidirectional", if (fields["bidirectional"] == "1") "1" else "0")
            names.forEachIndexed { index, name -> put("name$index", name) }
        }
        listOf(
            RemoteEquipmentSaveStep(
                keys = expected.keys.toList(),
                expected = expected,
                command = buildJsonObject {
                    put("type", "filterWheel.configure")
                    put("count", count)
                    put("bidirectional", fields["bidirectional"] == "1")
                    put("slotNames", buildJsonArray { names.forEach { add(JsonPrimitive(it)) } })
                }
            )
        )
    }
    ObservatoryEquipmentSettingsKind.ROTATOR -> buildList {
        val steps = fields.getValue("scale").toInt().coerceAtLeast(1).toString()
        add(
            RemoteEquipmentSaveStep(
                keys = listOf("scale"),
                expected = mapOf("scale" to steps),
                command = buildJsonObject {
                    put("type", "rotator.stepsPerDegree.set")
                    put("value", steps.toInt())
                }
            )
        )
        val reversed = fields["reverse"] == "1"
        add(
            RemoteEquipmentSaveStep(
                keys = listOf("reverse"),
                expected = mapOf("reverse" to if (reversed) "1" else "0"),
                command = buildJsonObject {
                    put("type", "rotator.reversed.set")
                    put("reversed", reversed)
                }
            )
        )
        if (rotatorSupportsHold) {
            val hold = fields["hold"] == "1"
            add(
                RemoteEquipmentSaveStep(
                    keys = listOf("hold"),
                    expected = mapOf("hold" to if (hold) "1" else "0"),
                    command = buildJsonObject {
                        put("type", "rotator.hold.set")
                        put("enabled", hold)
                    }
                )
            )
        }
    }
    ObservatoryEquipmentSettingsKind.POWER_BOX -> {
        val normalized = fields.mapNotNull { (key, value) ->
            val name = value.trim().take(ObservatoryPowerInterfaceKeys.MAX_LENGTH)
            if (POWER_KEY_PATTERN.matches(key) && name.isNotEmpty()) key to name else null
        }.toMap()
        listOf(
            RemoteEquipmentSaveStep(
                keys = normalized.keys.toList(),
                expected = normalized,
                command = buildJsonObject {
                    put("type", "powerBox.interfaceNames.set")
                    put("names", buildJsonObject {
                        normalized.forEach { (key, value) -> put(key, value) }
                    })
                }
            )
        )
    }
}

internal fun remoteEquipmentSaveStepMatches(
    step: RemoteEquipmentSaveStep,
    actual: Map<String, String>
): Boolean = step.expected.all { (key, want) ->
    actual[key]?.let { got -> remoteEquipmentReadbackEqual(key, want, got) } == true
}

private fun remoteEquipmentReadbackEqual(key: String, want: String, got: String): Boolean {
    val expected = want.trim()
    val observed = got.trim()
    if (key in NUMERIC_READBACK_KEYS) {
        val left = expected.toDoubleOrNull()
        val right = observed.toDoubleOrNull()
        if (left != null && right != null) {
            return abs(left - right) <= maxOf(1e-6, abs(left) * 1e-6)
        }
    }
    return expected == observed
}

private val NUMERIC_READBACK_KEYS = setOf(
    "gain", "offset", "scale", "fine", "coarse", "max", "backlash",
    "direction", "backlashDirection", "open", "closed", "working",
    "brightness", "count"
)

private val POWER_KEY_PATTERN = Regex("^(dc|usb-master|usb|dew):\\d+$")

private fun failureForCommandCode(code: String): ObservatoryEquipmentSettingsFailure = when (code) {
    "device_changed" -> ObservatoryEquipmentSettingsFailure(
        ObservatoryEquipmentSettingsFailureKind.DEVICE_CHANGED,
        code
    )
    "read_only" -> ObservatoryEquipmentSettingsFailure(
        ObservatoryEquipmentSettingsFailureKind.READ_ONLY,
        code
    )
    else -> ObservatoryEquipmentSettingsFailure(
        ObservatoryEquipmentSettingsFailureKind.FAILED,
        code
    )
}

internal suspend fun executeRemoteEquipmentSave(
    expectedDeviceKey: String,
    kind: ObservatoryEquipmentSettingsKind,
    fields: Map<String, String>,
    readDevice: suspend () -> ObservatoryEquipmentSettingsSnapshot?,
    send: suspend (JsonObject) -> RemoteEquipmentCommandOutcome,
    isAuthorized: () -> Boolean
): RemoteEquipmentSaveExecution {
    var current = readDevice()
    if (!current.matchesOriginalDevice(expectedDeviceKey, kind)) {
        return RemoteEquipmentSaveExecution.Failed(failureForCommandCode("device_changed"))
    }
    val steps = remoteEquipmentSaveSteps(
        kind = kind,
        fields = fields,
        rotatorSupportsHold = kind == ObservatoryEquipmentSettingsKind.ROTATOR &&
            current?.rotatorSupportsHold == true
    )
    val confirmed = mutableListOf<String>()
    for (step in steps) {
        val pre = readDevice()
        if (!pre.matchesOriginalDevice(expectedDeviceKey, kind)) {
            val failure = if (confirmed.isEmpty()) {
                failureForCommandCode("device_changed")
            } else {
                ObservatoryEquipmentSettingsFailure(
                    ObservatoryEquipmentSettingsFailureKind.PARTIAL,
                    "device_changed",
                    confirmed.toList()
                )
            }
            return RemoteEquipmentSaveExecution.Failed(failure)
        }
        current = pre
        when (val outcome = send(step.command)) {
            is RemoteEquipmentCommandOutcome.Rejected -> {
                val failure = if (confirmed.isEmpty()) {
                    failureForCommandCode(outcome.message)
                } else {
                    ObservatoryEquipmentSettingsFailure(
                        ObservatoryEquipmentSettingsFailureKind.PARTIAL,
                        outcome.message,
                        confirmed.toList(),
                        current?.values.orEmpty()
                    )
                }
                return RemoteEquipmentSaveExecution.Failed(failure)
            }
            is RemoteEquipmentCommandOutcome.Accepted -> Unit
        }
        val post = readDevice()
        if (!post.matchesOriginalDevice(expectedDeviceKey, kind)) {
            val failure = if (confirmed.isEmpty()) {
                ObservatoryEquipmentSettingsFailure(
                    ObservatoryEquipmentSettingsFailureKind.READBACK,
                    "device_changed"
                )
            } else {
                ObservatoryEquipmentSettingsFailure(
                    ObservatoryEquipmentSettingsFailureKind.PARTIAL,
                    "device_changed",
                    confirmed.toList()
                )
            }
            return RemoteEquipmentSaveExecution.Failed(failure)
        }
        val postSnapshot = post!!
        if (!remoteEquipmentSaveStepMatches(step, postSnapshot.values)) {
            val failure = if (confirmed.isEmpty()) {
                ObservatoryEquipmentSettingsFailure(
                    ObservatoryEquipmentSettingsFailureKind.READBACK,
                    "readback_mismatch",
                    step.keys,
                    postSnapshot.values
                )
            } else {
                ObservatoryEquipmentSettingsFailure(
                    ObservatoryEquipmentSettingsFailureKind.PARTIAL,
                    "readback_mismatch",
                    confirmed.toList(),
                    postSnapshot.values
                )
            }
            return RemoteEquipmentSaveExecution.Failed(failure)
        }
        confirmed += step.keys
        current = postSnapshot
    }
    if (!isAuthorized()) {
        return RemoteEquipmentSaveExecution.Failed(
            ObservatoryEquipmentSettingsFailure(
                ObservatoryEquipmentSettingsFailureKind.READBACK,
                "device_changed",
                confirmed.toList(),
                current?.values.orEmpty()
            )
        )
    }
    return RemoteEquipmentSaveExecution.Applied(fields + current?.values.orEmpty())
}

private fun JsonObjectBuilder.putOptionalString(key: String, value: String?) {
    value?.takeIf(String::isNotBlank)?.let { put(key, it) } ?: put(key, JsonNull)
}

private fun JsonObjectBuilder.putOptionalInt(key: String, value: Int?) {
    value?.let { put(key, it) } ?: put(key, JsonNull)
}

private fun JsonObjectBuilder.putOptionalDouble(key: String, value: Double?) {
    value?.let { put(key, it) } ?: put(key, JsonNull)
}

class RemoteEquipmentSettingsHost(
    private val controller: RemoteWorkspaceController,
    private val scope: CoroutineScope,
    private val projection: State<RemoteEquipmentSettingsProjection?>
) : ObservatoryEquipmentSettingsHost {
    private val supportedKeys = setOf(
        "main_camera",
        "focuser",
        "cover",
        "filter_wheel",
        "rotator",
        "power_box"
    )

    override fun isAvailable(deviceKey: String): Boolean =
        deviceKey in supportedKeys && projection.value != null

    @Composable
    override fun rememberSnapshot(deviceKey: String): ObservatoryEquipmentSettingsSnapshot? {
        val state by controller.state.collectRemote { it }
        if (!state.canControl) return null
        return remoteEquipmentSettingsSnapshot(state.snapshot, projection.value, deviceKey)
    }

    override fun save(
        deviceKey: String,
        kind: ObservatoryEquipmentSettingsKind,
        fields: Map<String, String>,
        onApplied: (Map<String, String>) -> Unit,
        onFailure: (ObservatoryEquipmentSettingsFailure) -> Unit
    ) {
        val authorization = controller.authorizeEquipmentCommand()
        if (authorization == null) {
            onFailure(
                ObservatoryEquipmentSettingsFailure(
                    ObservatoryEquipmentSettingsFailureKind.READ_ONLY,
                    "read_only"
                )
            )
            return
        }
        val equipmentKey = equipmentKeyFor(kind)
        scope.launch {
            try {
                when (
                    val execution = executeRemoteEquipmentSave(
                        expectedDeviceKey = deviceKey,
                        kind = kind,
                        fields = fields,
                        readDevice = { readDeviceSnapshot(authorization, equipmentKey) },
                        send = { command -> controller.sendEquipmentCommand(authorization, command) },
                        isAuthorized = { controller.isEquipmentCommandAuthorized(authorization) }
                    )
                ) {
                    is RemoteEquipmentSaveExecution.Applied -> onApplied(execution.values)
                    is RemoteEquipmentSaveExecution.Failed -> onFailure(execution.failure)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                onFailure(
                    ObservatoryEquipmentSettingsFailure(
                        ObservatoryEquipmentSettingsFailureKind.FAILED,
                        failure.message.orEmpty()
                    )
                )
            }
        }
    }

    override fun resetFocuserZero(
        deviceKey: String,
        expectedDeviceKey: String,
        onFailure: (ObservatoryEquipmentSettingsFailure) -> Unit
    ) {
        if (deviceKey != "focuser") {
            onFailure(failureForCommandCode("device_changed"))
            return
        }
        val authorization = controller.authorizeEquipmentCommand()
        if (authorization == null) {
            onFailure(failureForCommandCode("read_only"))
            return
        }
        scope.launch {
            val current = readDeviceSnapshot(authorization, "focuser")
            if (!current.matchesOriginalDevice(expectedDeviceKey, ObservatoryEquipmentSettingsKind.FOCUSER)) {
                onFailure(failureForCommandCode("device_changed"))
                return@launch
            }
            when (
                val outcome = controller.sendEquipmentCommand(
                    authorization,
                    buildJsonObject { put("type", "focuser.zero") }
                )
            ) {
                is RemoteEquipmentCommandOutcome.Rejected -> onFailure(failureForCommandCode(outcome.message))
                is RemoteEquipmentCommandOutcome.Accepted -> {
                    val post = readDeviceSnapshot(authorization, "focuser")
                    if (!post.matchesOriginalDevice(expectedDeviceKey, ObservatoryEquipmentSettingsKind.FOCUSER)) {
                        onFailure(
                            ObservatoryEquipmentSettingsFailure(
                                ObservatoryEquipmentSettingsFailureKind.READBACK,
                                "device_changed"
                            )
                        )
                    }
                }
            }
        }
    }

    private suspend fun readDeviceSnapshot(
        authorization: RemoteEquipmentCommandAuthorization,
        equipmentKey: String
    ): ObservatoryEquipmentSettingsSnapshot? = when (val state = controller.readEquipmentState(authorization)) {
        is RemoteEquipmentStateOutcome.Current -> remoteEquipmentSettingsSnapshot(
            state.snapshot,
            state.snapshot.equipmentSettings,
            equipmentKey
        )
        is RemoteEquipmentStateOutcome.Rejected -> null
    }

    private fun equipmentKeyFor(kind: ObservatoryEquipmentSettingsKind): String = when (kind) {
        ObservatoryEquipmentSettingsKind.CAMERA -> "main_camera"
        ObservatoryEquipmentSettingsKind.FOCUSER -> "focuser"
        ObservatoryEquipmentSettingsKind.COVER -> "cover"
        ObservatoryEquipmentSettingsKind.FILTER_WHEEL -> "filter_wheel"
        ObservatoryEquipmentSettingsKind.ROTATOR -> "rotator"
        ObservatoryEquipmentSettingsKind.POWER_BOX -> "power_box"
    }
}
private val REMOTE_EQUIPMENT_SETTINGS_SELECTOR:
    (RemoteUiState) -> RemoteEquipmentSettingsProjection? = { it.snapshot?.equipmentSettings }

@Composable
fun rememberRemoteEquipmentSettingsHost(
    controller: RemoteWorkspaceController
): ObservatoryEquipmentSettingsHost {
    val projection = controller.state.collectRemote(REMOTE_EQUIPMENT_SETTINGS_SELECTOR)
    return rememberRemoteEquipmentSettingsHost(controller, projection)
}

@Composable
fun rememberRemoteEquipmentSettingsHost(
    controller: RemoteWorkspaceController,
    projection: State<RemoteEquipmentSettingsProjection?>
): ObservatoryEquipmentSettingsHost {
    val scope = rememberCoroutineScope()
    return remember(controller, scope, projection) {
        RemoteEquipmentSettingsHost(controller, scope, projection)
    }
}

private fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject
private fun JsonObject?.str(key: String): String? =
    (this?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
private fun JsonObject?.dbl(key: String): Double? = (this?.get(key) as? JsonPrimitive)?.doubleOrNull
private fun JsonObject?.integer(key: String): Int? = (this?.get(key) as? JsonPrimitive)?.intOrNull
private fun JsonObject?.bool(key: String): Boolean? = (this?.get(key) as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.jsonObject(key: String): JsonObject? = get(key) as? JsonObject
private fun JsonObject?.objects(key: String): List<JsonObject> =
    (this?.get(key) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
