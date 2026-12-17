package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.mount.MountDirection
import org.json.JSONObject

sealed interface RemoteCommand {
    data class SetExposure(val microseconds: Float) : RemoteCommand
    data class SetGain(val value: Float) : RemoteCommand
    data class SetPreviewPaused(val paused: Boolean) : RemoteCommand
    data object CaptureSnapshot : RemoteCommand
    data class MoveFocuserRelative(val steps: Int) : RemoteCommand
    data class MoveFocuserAbsolute(val position: Int) : RemoteCommand
    data object StopFocuser : RemoteCommand
    data class Goto(val name: String, val raHours: Double, val decDegrees: Double, val frame: String) : RemoteCommand
    data object StopMount : RemoteCommand
    data class StartManualMove(
        val ownerToken: String,
        val direction: MountDirection,
        val durationMs: Int
    ) : RemoteCommand
    data class RenewManualMove(val ownerToken: String, val durationMs: Int) : RemoteCommand
    data class StopManualMove(val ownerToken: String) : RemoteCommand
    data class ConfigureSequence(
        val title: String,
        val raHours: Double,
        val decDegrees: Double,
        val exposureSeconds: Double,
        val gain: Int,
        val count: Int
    ) : RemoteCommand
    data object StartSequence : RemoteCommand
    data object PauseSequence : RemoteCommand
    data object ResumeSequence : RemoteCommand
    data object StopSequence : RemoteCommand
    data object StartLiveStack : RemoteCommand
    data object PauseLiveStack : RemoteCommand
}

data class RemoteCommandEnvelope(
    val commandId: String,
    val command: RemoteCommand
)

internal class RemoteCommandException(message: String) : IllegalArgumentException(message)

internal object RemoteCommandCodec {
    fun parse(body: String): RemoteCommand {
        return parseCommand(readRoot(body))
    }

    fun parseEnvelope(body: String): RemoteCommandEnvelope {
        val root = readRoot(body)
        val commandId = root.requireString("commandId", 8, 96)
        if (!COMMAND_ID_PATTERN.matches(commandId)) {
            throw RemoteCommandException("commandId contains unsupported characters")
        }
        return RemoteCommandEnvelope(commandId, parseCommand(root))
    }

    private fun readRoot(body: String): JSONObject {
        if (body.length > 16 * 1024) throw RemoteCommandException("command body is too large")
        return runCatching { JSONObject(body) }
            .getOrElse { throw RemoteCommandException("invalid JSON") }
    }

    private fun parseCommand(root: JSONObject): RemoteCommand {
        return when (val type = root.requireString("type")) {
            "exposure.set" -> RemoteCommand.SetExposure(root.requireFloat("microseconds", 1f, 86_400_000_000f))
            "gain.set" -> RemoteCommand.SetGain(root.requireFloat("value", -10_000f, 10_000f))
            "preview.setPaused" -> RemoteCommand.SetPreviewPaused(root.requireBoolean("paused"))
            "capture.snapshot" -> RemoteCommand.CaptureSnapshot
            "focuser.relative" -> RemoteCommand.MoveFocuserRelative(root.requireInt("steps", -10_000, 10_000))
            "focuser.absolute" -> RemoteCommand.MoveFocuserAbsolute(root.requireInt("position", 0, 1_000_000))
            "focuser.stop" -> RemoteCommand.StopFocuser
            "mount.goto" -> {
                require(root.optBoolean("confirmed", false)) { "mount movement was not confirmed" }
                val frame = root.optString("frame", "J2000").uppercase()
                require(frame == "J2000" || frame == "JNOW") { "unsupported coordinate frame" }
                RemoteCommand.Goto(
                    name = root.requireString("name", 1, 80),
                    raHours = root.requireDouble("raHours", 0.0, 24.0),
                    decDegrees = root.requireDouble("decDegrees", -90.0, 90.0),
                    frame = frame
                )
            }
            "mount.stop" -> RemoteCommand.StopMount
            "mount.manual.start" -> RemoteCommand.StartManualMove(
                ownerToken = root.requireString("ownerToken", 8, 80),
                direction = parseDirection(root.requireString("direction")),
                durationMs = root.requireInt("durationMs", 100, 1_500)
            )
            "mount.manual.renew" -> RemoteCommand.RenewManualMove(
                ownerToken = root.requireString("ownerToken", 8, 80),
                durationMs = root.requireInt("durationMs", 100, 1_500)
            )
            "mount.manual.stop" -> RemoteCommand.StopManualMove(
                ownerToken = root.requireString("ownerToken", 8, 80)
            )
            "sequence.configure" -> RemoteCommand.ConfigureSequence(
                title = root.requireString("title", 1, 80),
                raHours = root.requireDouble("raHours", 0.0, 24.0),
                decDegrees = root.requireDouble("decDegrees", -90.0, 90.0),
                exposureSeconds = root.requireDouble("exposureSeconds", 0.001, 86_400.0),
                gain = root.requireInt("gain", -1, 10_000),
                count = root.requireInt("count", 1, 10_000)
            )
            "sequence.start" -> RemoteCommand.StartSequence
            "sequence.pause" -> RemoteCommand.PauseSequence
            "sequence.resume" -> RemoteCommand.ResumeSequence
            "sequence.stop" -> RemoteCommand.StopSequence
            "stack.start" -> RemoteCommand.StartLiveStack
            "stack.pause" -> RemoteCommand.PauseLiveStack
            else -> throw RemoteCommandException("unsupported command: $type")
        }
    }

    fun accepted(message: String, commandId: String? = null): String = JSONObject()
        .put("ok", true)
        .put("message", message)
        .apply { if (commandId != null) put("commandId", commandId) }
        .toString()

    fun failure(message: String): String = JSONObject()
        .put("ok", false)
        .put("message", message)
        .toString()

    private fun parseDirection(value: String): MountDirection {
        val normalized = value.trim().uppercase()
        return MountDirection.entries.firstOrNull { it.name == normalized }
            ?: throw RemoteCommandException("unsupported mount direction")
    }

    private fun JSONObject.requireString(key: String, min: Int = 1, max: Int = 128): String {
        val value = optString(key)
        if (value.length !in min..max) throw RemoteCommandException("$key is invalid")
        return value
    }

    private fun JSONObject.requireBoolean(key: String): Boolean {
        if (!has(key)) throw RemoteCommandException("$key is required")
        return getBoolean(key)
    }

    private fun JSONObject.requireInt(key: String, min: Int, max: Int): Int {
        if (!has(key)) throw RemoteCommandException("$key is required")
        val value = getDouble(key)
        if (!value.isFinite() || value % 1.0 != 0.0 || value < min || value > max) {
            throw RemoteCommandException("$key is out of range")
        }
        return value.toInt()
    }

    private fun JSONObject.requireFloat(key: String, min: Float, max: Float): Float {
        if (!has(key)) throw RemoteCommandException("$key is required")
        val value = getDouble(key).toFloat()
        if (!value.isFinite() || value < min || value > max) {
            throw RemoteCommandException("$key is out of range")
        }
        return value
    }

    private fun JSONObject.requireDouble(key: String, min: Double, max: Double): Double {
        if (!has(key)) throw RemoteCommandException("$key is required")
        val value = getDouble(key)
        if (!value.isFinite() || value < min || value > max) {
            throw RemoteCommandException("$key is out of range")
        }
        return value
    }

    private val COMMAND_ID_PATTERN = Regex("[A-Za-z0-9._:-]+")
}
