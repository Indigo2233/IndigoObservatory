package com.indigo.mobileobservatory.accessories.oasis

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryBytes
import com.indigo.mobileobservatory.domain.observatoryBoolean
import com.indigo.mobileobservatory.domain.observatoryDouble
import com.indigo.mobileobservatory.domain.observatoryInt
import com.indigo.mobileobservatory.domain.observatoryObject
import com.indigo.mobileobservatory.domain.observatoryString
import com.indigo.mobileobservatory.domain.toObservatoryJson
import org.json.JSONObject

object OasisUsbIds {
    const val vendorId = 0x338F
    const val focuserProductId = 0xA0F0
    const val filterWheelProductId = 0x0FE0

    fun isFocuser(productId: Int) = productId == focuserProductId
    fun isFilterWheel(productId: Int) = productId == filterWheelProductId
}

data class OasisHidMessage(
    val command: Int,
    val payload: ByteArray
)

object OasisHidProtocol {
    const val reportLength = 65

    fun encode(command: Int, payload: ByteArray = byteArrayOf()): ByteArray {
        require(command in 0..0xFF)
        return callObservatoryDomain(
            "oasis.encode",
            JSONObject()
                .put("command", command)
                .put("payload", payload.toObservatoryJson())
        ).observatoryBytes()
    }

    fun endpointReport(report: ByteArray, maxPacketSize: Int): ByteArray =
        callObservatoryDomain(
            "oasis.endpointReport",
            JSONObject()
                .put("report", report.toObservatoryJson())
                .put("maxPacketSize", maxPacketSize)
        ).observatoryBytes()

    fun decode(report: ByteArray, length: Int = report.size): OasisHidMessage? =
        callObservatoryDomain(
            "oasis.decode",
            JSONObject()
                .put("report", report.toObservatoryJson())
                .put("length", length)
        ).observatoryObject()?.let { message ->
            OasisHidMessage(
                command = requireNotNull(message.opt("command").observatoryInt()),
                payload = message.opt("payload").observatoryBytes()
            )
        }

    fun int32(value: Int): ByteArray =
        callObservatoryDomain(
            "oasis.int32Encode",
            JSONObject().put("value", value)
        ).observatoryBytes()

    fun int32(payload: ByteArray, offset: Int): Int? =
        callObservatoryDomain(
            "oasis.int32Decode",
            JSONObject()
                .put("payload", payload.toObservatoryJson())
                .put("offset", offset)
        ).observatoryInt()

    fun uint8(payload: ByteArray, offset: Int): Int? = payload.getOrNull(offset)?.toInt()?.and(0xFF)
}

enum class OasisFocuserGeneration {
    FIRST,
    ROSE
}

data class OasisFocuserStatus(
    val position: Int,
    val moving: Boolean,
    val temperatureC: Float?
)

data class OasisFocuserConfig(
    val maxStep: Int,
    val backlash: Int,
    val speed: Int,
    val reverseDirection: Int,
    val backlashDirection: Int,
    val beepOnMove: Int,
    val beepOnStartup: Int,
    val bluetoothOn: Int
)

object OasisFocuserProtocol {
    const val defaultFineStep = 10
    const val defaultCoarseStep = 50

    const val commandSetZero = 0x34
    const val commandMoveRelative = 0x35
    const val commandMoveTo = 0x36
    const val commandStop = 0x37
    const val commandSync = 0x38
    const val commandGetConfigFirst = 0x30
    const val commandSetConfigFirst = 0x31
    const val commandGetStatusFirst = 0x32
    const val commandGetConfigRose = 0x3A
    const val commandSetConfigRose = 0x3B
    const val commandGetStatusRose = 0x3C

    const val maskMaxStep = 1 shl 0
    const val maskBacklash = 1 shl 1
    const val maskSpeed = 1 shl 2
    const val maskReverseDirection = 1 shl 3
    const val maskBacklashDirection = 1 shl 4

    fun statusCommand(generation: OasisFocuserGeneration): Int = when (generation) {
        OasisFocuserGeneration.FIRST -> commandGetStatusFirst
        OasisFocuserGeneration.ROSE -> commandGetStatusRose
    }

    fun configCommand(generation: OasisFocuserGeneration): Int = when (generation) {
        OasisFocuserGeneration.FIRST -> commandGetConfigFirst
        OasisFocuserGeneration.ROSE -> commandGetConfigRose
    }

    fun setConfigCommand(generation: OasisFocuserGeneration): Int = when (generation) {
        OasisFocuserGeneration.FIRST -> commandSetConfigFirst
        OasisFocuserGeneration.ROSE -> commandSetConfigRose
    }

    fun relativeMovePayload(steps: Int): ByteArray {
        require(steps != Int.MIN_VALUE)
        return callObservatoryDomain(
            "oasis.relativeMovePayload",
            JSONObject().put("steps", steps)
        ).observatoryBytes()
    }

    fun expectedStatusLength(generation: OasisFocuserGeneration): Int = when (generation) {
        OasisFocuserGeneration.FIRST -> 14
        OasisFocuserGeneration.ROSE -> 40
    }

    fun expectedConfigLength(generation: OasisFocuserGeneration): Int = when (generation) {
        OasisFocuserGeneration.FIRST -> 18
        OasisFocuserGeneration.ROSE -> 40
    }

    fun parseStatus(payload: ByteArray): OasisFocuserStatus? {
        return callObservatoryDomain(
            "oasis.focuserStatus",
            JSONObject().put("payload", payload.toObservatoryJson())
        ).observatoryObject()?.let { status ->
            OasisFocuserStatus(
                position = requireNotNull(status.opt("position").observatoryInt()),
                moving = requireNotNull(status.opt("moving").observatoryBoolean()),
                temperatureC = status.opt("temperatureC").observatoryDouble()?.toFloat()
            )
        }
    }

    fun parseConfig(payload: ByteArray): OasisFocuserConfig? {
        return callObservatoryDomain(
            "oasis.focuserConfig",
            JSONObject().put("payload", payload.toObservatoryJson())
        ).observatoryObject()?.let { config ->
            OasisFocuserConfig(
                maxStep = requireNotNull(config.opt("maxStep").observatoryInt()),
                backlash = requireNotNull(config.opt("backlash").observatoryInt()),
                speed = requireNotNull(config.opt("speed").observatoryInt()),
                reverseDirection = requireNotNull(config.opt("reverseDirection").observatoryInt()),
                backlashDirection = requireNotNull(config.opt("backlashDirection").observatoryInt()),
                beepOnMove = requireNotNull(config.opt("beepOnMove").observatoryInt()),
                beepOnStartup = requireNotNull(config.opt("beepOnStartup").observatoryInt()),
                bluetoothOn = requireNotNull(config.opt("bluetoothOn").observatoryInt())
            )
        }
    }

    fun configPayload(
        generation: OasisFocuserGeneration,
        mask: Int,
        config: OasisFocuserConfig
    ): ByteArray {
        return callObservatoryDomain(
            "oasis.focuserConfigPayload",
            JSONObject()
                .put("generation", generation.name)
                .put("mask", mask)
                .put(
                    "config",
                    JSONObject()
                        .put("maxStep", config.maxStep)
                        .put("backlash", config.backlash)
                        .put("speed", config.speed)
                        .put("reverseDirection", config.reverseDirection)
                        .put("backlashDirection", config.backlashDirection)
                        .put("beepOnMove", config.beepOnMove)
                        .put("beepOnStartup", config.beepOnStartup)
                        .put("bluetoothOn", config.bluetoothOn)
                )
        ).observatoryBytes()
    }
}

data class OasisFilterWheelStatus(
    val state: Int,
    val position: Int,
    val temperatureC: Float?
)

object OasisFilterWheelProtocol {
    const val commandGetConfig = 0x30
    const val commandSetConfig = 0x31
    const val commandGetStatus = 0x32
    const val commandFactoryReset = 0x33
    const val commandGetSlotCount = 0x50
    const val commandGetSlotName = 0x51
    const val commandSetSlotName = 0x52
    const val commandSetPosition = 0x57
    const val commandCalibrate = 0x58

    const val statusIdle = 0
    const val statusMoving = 1
    const val statusCalibrating = 2
    const val statusBenchmarking = 3

    fun parseStatus(payload: ByteArray): OasisFilterWheelStatus? {
        return callObservatoryDomain(
            "oasis.filterWheelStatus",
            JSONObject().put("payload", payload.toObservatoryJson())
        ).observatoryObject()?.let { status ->
            OasisFilterWheelStatus(
                state = requireNotNull(status.opt("state").observatoryInt()),
                position = requireNotNull(status.opt("position").observatoryInt()),
                temperatureC = status.opt("temperatureC").observatoryDouble()?.toFloat()
            )
        }
    }

    fun slotNamePayload(slot: Int, name: String): ByteArray {
        require(slot in 1..0xFF)
        return callObservatoryDomain(
            "oasis.slotNamePayload",
            JSONObject()
                .put("slot", slot)
                .put("name", name)
        ).observatoryBytes()
    }

    fun slotNameQueryPayload(slot: Int): ByteArray {
        require(slot in 1..0xFF)
        return callObservatoryDomain(
            "oasis.slotNameQueryPayload",
            JSONObject().put("slot", slot)
        ).observatoryBytes()
    }

    fun parseSlotName(payload: ByteArray): String? {
        return callObservatoryDomain(
            "oasis.parseSlotName",
            JSONObject().put("payload", payload.toObservatoryJson())
        ).observatoryString()
    }
}
