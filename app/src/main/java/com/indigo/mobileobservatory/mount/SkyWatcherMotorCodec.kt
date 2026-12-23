package com.indigo.mobileobservatory.mount

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryBoolean
import com.indigo.mobileobservatory.domain.observatoryBytes
import com.indigo.mobileobservatory.domain.observatoryString
import com.indigo.mobileobservatory.domain.toObservatoryJson
import org.json.JSONObject

internal enum class SkyWatcherAxis(val id: Int) {
    RA(1),
    DEC(2)
}

internal enum class SkyWatcherMotorError(val code: Int, val label: String) {
    UNKNOWN_COMMAND(0, "Unknown command"),
    COMMAND_LENGTH(1, "Command length error"),
    MOTOR_NOT_STOPPED(2, "Motor not stopped"),
    INVALID_CHARACTER(3, "Invalid character"),
    NOT_INITIALIZED(4, "Motor not initialized"),
    DRIVER_SLEEPING(5, "Motor driver sleeping"),
    PEC_TRAINING(7, "PEC training is running"),
    NO_PEC_DATA(8, "No valid PEC data");

    companion object {
        fun fromCode(code: Int): SkyWatcherMotorError? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Sky-Watcher motor-controller framing used over UDP 11880 and USB serial.
 *
 * 24-bit values are sent as little-endian hex pairs: 0x123456 → "563412".
 */
internal object SkyWatcherMotorCodec {
    const val POSITION_OFFSET = 0x800000L
    const val STATUS_ACTIVE_MASK = 0x010
    const val STATUS_NOT_INITIALIZED = 0x100
    const val STATUS_SPEED_MODE_MASK = 0x100L
    const val STATUS_REVERSE_MASK = 0x200L
    const val STATUS_HIGH_SPEED_MASK = 0x400L

    fun command(cmd: Char, axis: SkyWatcherAxis, data: Long? = null, digits: Int = 6): ByteArray =
        callObservatoryDomain(
            "skyWatcher.command",
            JSONObject()
                .put("command", cmd.toString())
                .put("axis", axis.id)
                .apply {
                    if (data != null) {
                        put("data", data)
                        put("digits", digits)
                    }
                }
        ).observatoryBytes()

    fun command(cmd: Char, axis: SkyWatcherAxis, mode: Char, directionDigit: Char): ByteArray =
        callObservatoryDomain(
            "skyWatcher.axisCommand",
            JSONObject()
                .put("command", cmd.toString())
                .put("axis", axis.id)
                .put("mode", mode.toString())
                .put("directionDigit", directionDigit.toString())
        ).observatoryBytes()

    fun instantStop(axis: SkyWatcherAxis): ByteArray =
        callObservatoryDomain(
            "skyWatcher.instantStop",
            JSONObject().put("axis", axis.id)
        ).observatoryBytes()

    fun parseReply(raw: ByteArray): String =
        requireNotNull(
            callObservatoryDomain(
                "skyWatcher.parseReply",
                JSONObject().put("raw", raw.toObservatoryJson())
            ).observatoryString()
        )

    fun isMotorReply(raw: ByteArray): Boolean =
        callObservatoryDomain(
            "skyWatcher.isMotorReply",
            JSONObject().put("raw", raw.toObservatoryJson())
        ).observatoryBoolean() == true

    fun intToHex(data: Long, digits: Int): String =
        requireNotNull(
            callObservatoryDomain(
                "skyWatcher.intToHex",
                JSONObject()
                    .put("data", data)
                    .put("digits", digits)
            ).observatoryString()
        )

    fun hexToInt(data: String): Long =
        requireNotNull(
            (callObservatoryDomain(
                "skyWatcher.hexToInt",
                JSONObject().put("data", data)
            ) as? Number)?.toLong()
        )

    fun isAxisActive(status: Long): Boolean =
        callObservatoryDomain(
            "skyWatcher.isAxisActive",
            JSONObject().put("status", status)
        ).observatoryBoolean() == true

    fun isLowSpeedContinuous(status: Long): Boolean =
        callObservatoryDomain(
            "skyWatcher.isLowSpeedContinuous",
            JSONObject().put("status", status)
        ).observatoryBoolean() == true

    fun needsInitialize(status: Long): Boolean =
        callObservatoryDomain(
            "skyWatcher.needsInitialize",
            JSONObject().put("status", status)
        ).observatoryBoolean() == true
}
