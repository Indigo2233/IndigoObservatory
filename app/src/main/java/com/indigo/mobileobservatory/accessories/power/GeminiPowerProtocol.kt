package com.indigo.mobileobservatory.accessories.power

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryBoolean
import com.indigo.mobileobservatory.domain.observatoryDouble
import com.indigo.mobileobservatory.domain.observatoryInt
import com.indigo.mobileobservatory.domain.observatoryObject
import com.indigo.mobileobservatory.domain.observatoryString
import org.json.JSONArray
import org.json.JSONObject

enum class DewHeaterMode { AUTOMATIC, MANUAL_PWM, BINARY_SWITCH }

enum class DewHeaterControlType { MANUAL_VALUE, ENABLED_SWITCH, STATUS_ONLY }

enum class PowerOutputKind { DC, USB }

enum class GeminiStatusFormat { EXTENDED, COMPACT }

data class PowerOutputCapability(
    val kind: PowerOutputKind,
    val index: Int,
    val commandAddress: Int
)

data class DewHeaterCapability(
    val index: Int,
    val commandAddress: Int,
    val supportedModes: Set<DewHeaterMode>,
    val supportsEnabledSwitch: Boolean = true,
    val manualOutputMaximum: Int = 100
) {
    fun controlType(mode: DewHeaterMode?): DewHeaterControlType = when {
        supportedModes == setOf(DewHeaterMode.MANUAL_PWM) -> DewHeaterControlType.MANUAL_VALUE
        mode == DewHeaterMode.MANUAL_PWM -> DewHeaterControlType.MANUAL_VALUE
        supportsEnabledSwitch &&
            (mode == DewHeaterMode.AUTOMATIC || mode == DewHeaterMode.BINARY_SWITCH) ->
            DewHeaterControlType.ENABLED_SWITCH
        else -> DewHeaterControlType.STATUS_ONLY
    }
}

data class GeminiPowerCapabilities(
    val identity: String,
    val firmware: Int,
    val dcOutputs: List<PowerOutputCapability>,
    val usbMasterOutput: PowerOutputCapability?,
    val usbOutputs: List<PowerOutputCapability>,
    val dewHeaters: List<DewHeaterCapability>,
    val hasAmbientSensor: Boolean,
    val hasDeviceTemperatureSensor: Boolean,
    val canControlOutputs: Boolean
) {
    val controllableUsbGroupCount: Int
        get() = usbOutputs.size + if (usbMasterOutput == null) 0 else 1
}

data class DewHeaterState(
    val enabled: Boolean,
    val mode: DewHeaterMode?,
    val outputValue: Double
)

data class GeminiPowerTelemetry(
    val statusFormat: GeminiStatusFormat,
    val dcOutputs: List<Boolean>,
    val usbMasterEnabled: Boolean? = null,
    val usbOutputs: List<Boolean>,
    val usbControlCount: Int = usbOutputs.size,
    val dewHeaters: List<DewHeaterState>,
    val ambientSensorAttached: Boolean,
    val deviceTemperatureSensorAttached: Boolean,
    val deviceTemperatureC: Double?,
    val ambientTemperatureC: Double?,
    val humidityPercent: Double?,
    val dewPointC: Double?,
    val inputVoltageV: Double?,
    val outputCurrentA: Double?,
    val outputPowerW: Double?
)

data class GeminiStatusParseResult(
    val telemetry: GeminiPowerTelemetry? = null,
    val error: String? = null
)

/**
 * Wire codec for Gemini Power Box controllers.
 *
 * Channel counts come from the live `*G` status frame. Command addresses are
 * protocol addresses and stay outside the UI/state layer.
 */
object GeminiPowerProtocol {
    const val BAUD_RATE = 19200
    const val ADV3_IDENTITY = "GeminiPowerBoxPlusAdv3"
    const val V3_IDENTITY = "GeminiPowerBoxPlusV3"

    fun parseIdentity(frame: String): String? =
        callObservatoryDomain(
            "gemini.identity",
            JSONObject().put("frame", frame)
        ).observatoryString()

    fun parseFirmware(frame: String): Int? =
        callObservatoryDomain(
            "gemini.firmware",
            JSONObject().put("frame", frame)
        ).observatoryInt()

    fun parseStatus(frame: String): GeminiPowerTelemetry? = parseStatusDetailed(frame).telemetry

    fun firstValidStatus(frames: Iterable<String>): GeminiPowerTelemetry? =
        frames.firstNotNullOfOrNull { parseStatus(it) }

    fun parseStatusDetailed(frame: String): GeminiStatusParseResult {
        val result = requireNotNull(
            callObservatoryDomain(
                "gemini.status",
                JSONObject().put("frame", frame)
            ).observatoryObject()
        )
        val telemetry = result.opt("telemetry").observatoryObject()?.let(::parseTelemetry)
        return GeminiStatusParseResult(
            telemetry = telemetry,
            error = result.opt("error").observatoryString()
        )
    }

    fun discoverCapabilities(
        identity: String,
        firmware: Int,
        telemetry: GeminiPowerTelemetry
    ): GeminiPowerCapabilities {
        val recognizedFamily = identity.startsWith("GeminiPowerBox")
        val hasControllableOutputs = telemetry.dcOutputs.isNotEmpty() ||
            telemetry.usbOutputs.isNotEmpty() || telemetry.dewHeaters.isNotEmpty()
        return GeminiPowerCapabilities(
            identity = identity,
            firmware = firmware,
            dcOutputs = telemetry.dcOutputs.indices.map {
                PowerOutputCapability(PowerOutputKind.DC, it, 2 + it)
            },
            usbMasterOutput = telemetry.usbMasterEnabled?.let {
                PowerOutputCapability(PowerOutputKind.USB, -1, 6)
            },
            usbOutputs = (0 until telemetry.usbControlCount).map {
                PowerOutputCapability(
                    PowerOutputKind.USB,
                    it,
                    if (telemetry.usbMasterEnabled != null) 7 + it else 6 + it
                )
            },
            dewHeaters = telemetry.dewHeaters.indices.map {
                DewHeaterCapability(
                    index = it,
                    commandAddress = 6 + it,
                    supportedModes = DewHeaterMode.entries.toSet(),
                    supportsEnabledSwitch = true,
                    manualOutputMaximum = when (telemetry.statusFormat) {
                        GeminiStatusFormat.COMPACT -> 255
                        GeminiStatusFormat.EXTENDED -> 100
                    }
                )
            },
            hasAmbientSensor = telemetry.ambientSensorAttached,
            hasDeviceTemperatureSensor = telemetry.deviceTemperatureSensorAttached,
            canControlOutputs = recognizedFamily && hasControllableOutputs
        )
    }

    fun mergeUsbOutputStates(
        telemetry: GeminiPowerTelemetry,
        previous: List<Boolean>,
        requested: Map<Int, Boolean>
    ): List<Boolean> {
        if (telemetry.usbOutputs.size >= telemetry.usbControlCount) {
            return telemetry.usbOutputs.take(telemetry.usbControlCount)
        }
        return List(telemetry.usbControlCount) { index ->
            requested[index]
                ?: telemetry.usbOutputs.getOrNull(index)
                ?: previous.getOrNull(index)
                ?: false
        }
    }

    fun outputCommand(capability: PowerOutputCapability, enabled: Boolean): String =
        ">${if (enabled) 'O' else 'C'}${capability.commandAddress}#"

    fun usbOutputCommandPlan(
        capability: PowerOutputCapability,
        masterCapability: PowerOutputCapability?,
        masterEnabled: Boolean?,
        enabled: Boolean
    ): List<String> = buildList {
        if (enabled && masterCapability != null && masterEnabled != true) {
            add(outputCommand(masterCapability, true))
        }
        add(outputCommand(capability, enabled))
    }.distinct()

    fun dewEnabledCommand(capability: DewHeaterCapability, enabled: Boolean): String {
        require(capability.supportsEnabledSwitch)
        val channel = capability.commandAddress - 5
        require(channel in 1..2)
        return ">Z${channel}${if (enabled) 1 else 0}#"
    }

    fun dewModeCommand(capability: DewHeaterCapability, mode: DewHeaterMode): String {
        require(mode in capability.supportedModes)
        val channel = capability.commandAddress - 5
        require(channel in 1..2)
        val modeCode = when (mode) {
            DewHeaterMode.AUTOMATIC -> 0
            DewHeaterMode.MANUAL_PWM -> 1
            DewHeaterMode.BINARY_SWITCH -> 2
        }
        return ">M$channel$modeCode#"
    }

    fun dewPowerCommand(capability: DewHeaterCapability, value: Int): String {
        require(value in 0..capability.manualOutputMaximum)
        val command = when (capability.commandAddress) {
            6 -> 'X'
            7 -> 'Y'
            else -> error("Unsupported Gemini dew channel ${capability.commandAddress}")
        }
        return ">$command$value#"
    }

    private fun parseTelemetry(value: JSONObject): GeminiPowerTelemetry {
        fun booleans(key: String): List<Boolean> {
            val array = value.getJSONArray(key)
            return List(array.length()) { index -> array.getBoolean(index) }
        }

        val dewHeaters = value.getJSONArray("dewHeaters")
        return GeminiPowerTelemetry(
            statusFormat = GeminiStatusFormat.valueOf(value.getString("statusFormat")),
            dcOutputs = booleans("dcOutputs"),
            usbMasterEnabled = value.opt("usbMasterEnabled").observatoryBoolean(),
            usbOutputs = booleans("usbOutputs"),
            usbControlCount = value.getInt("usbControlCount"),
            dewHeaters = List(dewHeaters.length()) { index ->
                val heater = dewHeaters.getJSONObject(index)
                DewHeaterState(
                    enabled = heater.getBoolean("enabled"),
                    mode = DewHeaterMode.valueOf(heater.getString("mode")),
                    outputValue = heater.getDouble("outputValue")
                )
            },
            ambientSensorAttached = value.getBoolean("ambientSensorAttached"),
            deviceTemperatureSensorAttached = value.getBoolean("deviceTemperatureSensorAttached"),
            deviceTemperatureC = value.opt("deviceTemperatureC").observatoryDouble(),
            ambientTemperatureC = value.opt("ambientTemperatureC").observatoryDouble(),
            humidityPercent = value.opt("humidityPercent").observatoryDouble(),
            dewPointC = value.opt("dewPointC").observatoryDouble(),
            inputVoltageV = value.opt("inputVoltageV").observatoryDouble(),
            outputCurrentA = value.opt("outputCurrentA").observatoryDouble(),
            outputPowerW = value.opt("outputPowerW").observatoryDouble()
        )
    }
}
