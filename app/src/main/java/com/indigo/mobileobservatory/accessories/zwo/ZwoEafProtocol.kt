package com.indigo.mobileobservatory.accessories.zwo

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryBoolean
import com.indigo.mobileobservatory.domain.observatoryBytes
import com.indigo.mobileobservatory.domain.observatoryDouble
import com.indigo.mobileobservatory.domain.observatoryInt
import com.indigo.mobileobservatory.domain.observatoryObject
import com.indigo.mobileobservatory.domain.observatoryString
import com.indigo.mobileobservatory.domain.toObservatoryJson
import org.json.JSONObject

object ZwoEafUsbIds {
    const val vendorId = 0x03C3
    const val productId = 0x1F10

    fun isEaf(vendorId: Int, productId: Int): Boolean =
        vendorId == this.vendorId && productId == this.productId
}

data class ZwoEafIdentity(
    val model: String,
    val firmwareMajor: Int,
    val firmwareMinor: Int,
    val firmwarePatch: Int,
    val serial: String
) {
    val firmware: String
        get() = "$firmwareMajor.$firmwareMinor.$firmwarePatch"
}

data class ZwoEafStatus(
    val position: Int,
    val moving: Boolean,
    val maxStep: Int,
    val backlash: Int,
    val beep: Boolean,
    val reverse: Boolean,
    val handControllerActive: Boolean,
    val temperatureC: Float?,
    val errorCode: Int
)

/**
 * Packet codec for the 16-byte HID reports used by ZWO EAF firmware 3.3.6+.
 * Report ID 3 is written and report ID 1 is read.
 */
object ZwoEafProtocol {
    const val reportLength = 16
    const val outputReportId = 3
    const val inputReportId = 1
    const val selectorStatus = 0x03
    const val selectorIdentity = 0x04
    const val selectorSerial = 0x0C
    const val maxTravel = 600_000
    const val defaultFineStep = 10
    const val defaultCoarseStep = 50

    fun query(selector: Int): ByteArray {
        require(selector in 0..0xFF)
        return callObservatoryDomain(
            "zwoEaf.query",
            JSONObject().put("selector", selector)
        ).observatoryBytes()
    }

    fun parseIdentity(identityReport: ByteArray, serialReport: ByteArray? = null): ZwoEafIdentity? {
        return callObservatoryDomain(
            "zwoEaf.parseIdentity",
            JSONObject()
                .put("identityReport", identityReport.toObservatoryJson())
                .put("serialReport", serialReport?.toObservatoryJson() ?: JSONObject.NULL)
        ).observatoryObject()?.let { identity ->
            ZwoEafIdentity(
                model = identity.getString("model"),
                firmwareMajor = identity.getInt("firmwareMajor"),
                firmwareMinor = identity.getInt("firmwareMinor"),
                firmwarePatch = identity.getInt("firmwarePatch"),
                serial = identity.getString("serial")
            )
        }
    }

    fun supportsVerifiedProtocol(identity: ZwoEafIdentity): Boolean =
        callObservatoryDomain(
            "zwoEaf.supportsVerifiedProtocol",
            JSONObject().put("identity", identity.toJson())
        ).observatoryBoolean() == true

    fun parseStatus(report: ByteArray): ZwoEafStatus? {
        return callObservatoryDomain(
            "zwoEaf.parseStatus",
            JSONObject().put("report", report.toObservatoryJson())
        ).observatoryObject()?.let { status ->
            ZwoEafStatus(
                position = status.getInt("position"),
                moving = status.getBoolean("moving"),
                maxStep = status.getInt("maxStep"),
                backlash = status.getInt("backlash"),
                beep = status.getBoolean("beep"),
                reverse = status.getBoolean("reverse"),
                handControllerActive = status.getBoolean("handControllerActive"),
                temperatureC = status.opt("temperatureC").observatoryDouble()?.toFloat(),
                errorCode = status.getInt("errorCode")
            )
        }
    }

    fun moveCommand(status: ZwoEafStatus, target: Int): ByteArray {
        return callObservatoryDomain(
            "zwoEaf.moveCommand",
            JSONObject()
                .put("status", status.toJson())
                .put("target", target)
        ).observatoryBytes()
    }

    fun stopCommand(status: ZwoEafStatus): ByteArray =
        callObservatoryDomain(
            "zwoEaf.stopCommand",
            JSONObject().put("status", status.toJson())
        ).observatoryBytes()

    fun resetPositionCommand(status: ZwoEafStatus, position: Int): ByteArray {
        return callObservatoryDomain(
            "zwoEaf.resetPositionCommand",
            JSONObject()
                .put("status", status.toJson())
                .put("position", position)
        ).observatoryBytes()
    }

    fun settingsCommand(
        status: ZwoEafStatus,
        reverse: Boolean = status.reverse,
        backlash: Int = status.backlash,
        maxStep: Int = status.maxStep
    ): ByteArray {
        return callObservatoryDomain(
            "zwoEaf.settingsCommand",
            JSONObject()
                .put("status", status.toJson())
                .put("reverse", reverse)
                .put("backlash", backlash)
                .put("maxStep", maxStep)
        ).observatoryBytes()
    }

    fun isReply(report: ByteArray, selector: Int): Boolean =
        callObservatoryDomain(
            "zwoEaf.isReply",
            JSONObject()
                .put("report", report.toObservatoryJson())
                .put("selector", selector)
        ).observatoryBoolean() == true

    private fun ZwoEafIdentity.toJson(): JSONObject = JSONObject()
        .put("model", model)
        .put("firmwareMajor", firmwareMajor)
        .put("firmwareMinor", firmwareMinor)
        .put("firmwarePatch", firmwarePatch)
        .put("serial", serial)

    private fun ZwoEafStatus.toJson(): JSONObject = JSONObject()
        .put("position", position)
        .put("moving", moving)
        .put("maxStep", maxStep)
        .put("backlash", backlash)
        .put("beep", beep)
        .put("reverse", reverse)
        .put("handControllerActive", handControllerActive)
        .put("temperatureC", temperatureC ?: JSONObject.NULL)
        .put("errorCode", errorCode)
}
