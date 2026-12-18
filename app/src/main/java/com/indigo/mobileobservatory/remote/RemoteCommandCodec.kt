package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.ReadoutMode
import com.indigo.mobileobservatory.accessories.power.DewHeaterMode
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.mount.MountTrackingRate
import com.indigo.mobileobservatory.stacking.CalibrationType
import org.json.JSONObject

sealed interface RemoteCommand {
    data class SetExposure(val microseconds: Float) : RemoteCommand
    data class SetGain(val value: Float) : RemoteCommand
    data class SetOffset(val value: Float) : RemoteCommand
    data class SetTargetName(val name: String?) : RemoteCommand
    data class SetCalibrationType(val type: String?) : RemoteCommand
    data class SetCaptureFormat(val format: String) : RemoteCommand
    data class SetPreviewPaused(val paused: Boolean) : RemoteCommand
    data object CaptureSnapshot : RemoteCommand
    data class SetLongExposure(val enabled: Boolean) : RemoteCommand
    data class SetBinning(val value: Int) : RemoteCommand
    data class SetRoi(val x: Int, val y: Int, val width: Int, val height: Int) : RemoteCommand
    data class SetPixelFormat(val format: String) : RemoteCommand
    data class SetReadoutMode(val mode: String) : RemoteCommand
    data class SetNativeReadoutMode(val id: String) : RemoteCommand
    data class SetUsbBandwidth(val value: Int) : RemoteCommand
    data class SetHeaterLevel(val level: Int) : RemoteCommand
    data class SetFanLevel(val level: Int) : RemoteCommand
    data class SetAutoStretch(val enabled: Boolean) : RemoteCommand
    data class SetLp750(val enabled: Boolean) : RemoteCommand
    data class SetCooler(val on: Boolean) : RemoteCommand
    data class SetTargetTemperature(val tenthsDegC: Int) : RemoteCommand
    data class StartCoolDown(val targetTenths: Int, val durationMinutes: Int) : RemoteCommand
    data class StartWarmUp(val durationMinutes: Int) : RemoteCommand
    data object StopCoolingRamp : RemoteCommand
    data class MoveFocuserRelative(val steps: Int) : RemoteCommand
    data class MoveFocuserAbsolute(val position: Int) : RemoteCommand
    data object StopFocuser : RemoteCommand
    data class Goto(val name: String, val raHours: Double, val decDegrees: Double, val frame: String) : RemoteCommand
    data class MountSync(val name: String, val raHours: Double, val decDegrees: Double, val frame: String) : RemoteCommand
    data object StopMount : RemoteCommand
    data object GoMountHome : RemoteCommand
    data object SetMountHome : RemoteCommand
    data object ReadMountSite : RemoteCommand
    data class SetMountSite(val latitudeDeg: Double, val longitudeDeg: Double) : RemoteCommand
    data class SetMountTracking(val enabled: Boolean) : RemoteCommand
    data class SetMountRate(val rate: MountSlewRate) : RemoteCommand
    data class SetMountTrackingRate(val rate: MountTrackingRate) : RemoteCommand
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
        val count: Int,
        val rows: List<RemoteSequenceRowSpec> = emptyList(),
        val positionAngleDeg: Double = 0.0,
        val coolToC: Double? = null,
        val slewBefore: Boolean = false,
        val centerBefore: Boolean = false,
        val guideBefore: Boolean = false,
        val autofocusBefore: Boolean = false,
        val rotateBefore: Boolean = false,
        val ditherEvery: Int? = null,
        val ditherPixels: Double = 3.0,
        val altitudeEndDeg: Double? = null,
        val endStopGuide: Boolean = false,
        val endWarm: Boolean = false,
        val endStopTracking: Boolean = false,
        val endGoHome: Boolean = false,
        val endCloseCover: Boolean = false,
        val targets: List<RemoteSequenceTargetSpec> = emptyList(),
        val fullDraft: Boolean = false
    ) : RemoteCommand
    data class StartSequence(val confirmRestart: Boolean = false) : RemoteCommand
    data class SetSequenceDocument(val json: String) : RemoteCommand
    data object PauseSequence : RemoteCommand
    data object ResumeSequence : RemoteCommand
    data object StopSequence : RemoteCommand
    data object SkipSequence : RemoteCommand
    data object SkipSequenceToEnd : RemoteCommand
    data object StartLiveStack : RemoteCommand
    data object PauseLiveStack : RemoteCommand
    data class SetGuideExposureRunning(val enabled: Boolean) : RemoteCommand
    data object StartGuiding : RemoteCommand
    data class SetGuideRunning(val enabled: Boolean) : RemoteCommand
    data object StartGuideCalibration : RemoteCommand
    data object ClearGuideCalibration : RemoteCommand
    data object AutoSelectGuideStar : RemoteCommand
    data class SelectGuideStar(val x: Float, val y: Float) : RemoteCommand
    data class SetGuideExposure(val microseconds: Float) : RemoteCommand
    data class SetGuideGain(val value: Float) : RemoteCommand
    data class SetGuidePixelFormat(val format: String) : RemoteCommand
    data class SetFilterWheelPosition(val position: Int) : RemoteCommand
    data object ResetFilterWheel : RemoteCommand
    data class SetFilterWheelSlotName(val index: Int, val name: String) : RemoteCommand
    data class SetFilterWheelSlotCount(val count: Int) : RemoteCommand
    data class SetFilterWheelBidirectional(val enabled: Boolean) : RemoteCommand
    data object OpenCover : RemoteCommand
    data object CloseCover : RemoteCommand
    data object HaltCover : RemoteCommand
    data class SetCalibratorBrightness(val value: Int) : RemoteCommand
    data object CalibratorOff : RemoteCommand
    data class MoveRotatorTo(val angleDegrees: Double) : RemoteCommand
    data class MoveRotatorRelative(val deltaDegrees: Double) : RemoteCommand
    data object HaltRotator : RemoteCommand
    data object HomeRotator : RemoteCommand
    data object ZeroRotator : RemoteCommand
    data class SetPowerBoxDcOutput(val index: Int, val enabled: Boolean) : RemoteCommand
    data class SetPowerBoxUsbOutput(val index: Int, val enabled: Boolean) : RemoteCommand
    data class SetPowerBoxUsbMaster(val enabled: Boolean) : RemoteCommand
    data class SetPowerBoxDewEnabled(val index: Int, val enabled: Boolean) : RemoteCommand
    data class SetPowerBoxDewMode(val index: Int, val mode: String) : RemoteCommand
    data class SetPowerBoxDewPower(val index: Int, val value: Int) : RemoteCommand
    data class SetPowerBoxInterfaceNames(val names: Map<String, String>) : RemoteCommand
}

data class RemoteCommandEnvelope(
    val commandId: String,
    val command: RemoteCommand
)

data class RemoteSequenceRowSpec(
    val exposureSeconds: Double,
    val gain: Int,
    val count: Int,
    val filterName: String? = null,
    val offset: Int = -1,
    val binX: Int = 1,
    val binY: Int = 1,
    val imageType: String = "LIGHT",
    val enabled: Boolean = true
)

data class RemoteSequenceTargetSpec(
    val name: String,
    val raHours: Double,
    val decDegrees: Double,
    val positionAngleDeg: Double = 0.0,
    val enabled: Boolean = true,
    val panelNumber: Int? = null,
    val panelRow: Int? = null,
    val panelColumn: Int? = null,
    val mosaicRows: Int? = null,
    val mosaicColumns: Int? = null,
    val overlapPercent: Int? = null,
    val mosaicPlanName: String? = null,
    val mosaicTraversal: String? = null,
    val mosaicStartCorner: String? = null,
    val mosaicCenterRaHours: Double? = null,
    val mosaicCenterDecDeg: Double? = null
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
        if (body.length > 512 * 1024) throw RemoteCommandException("command body is too large")
        return runCatching { JSONObject(body) }
            .getOrElse { throw RemoteCommandException("invalid JSON") }
    }

    private fun parseCommand(root: JSONObject): RemoteCommand {
        return when (val type = root.requireString("type")) {
            "exposure.set" -> RemoteCommand.SetExposure(root.requireFloat("microseconds", 1f, 86_400_000_000f))
            "gain.set" -> RemoteCommand.SetGain(root.requireFloat("value", -10_000f, 10_000f))
            "camera.offset.set" -> RemoteCommand.SetOffset(root.requireFloat("value", -100_000f, 100_000f))
            "capture.target.set" -> {
                val name = root.optString("name").trim()
                if (name.length > 80) throw RemoteCommandException("target name is too long")
                RemoteCommand.SetTargetName(name.takeIf(String::isNotBlank))
            }
            "capture.calibration.set" -> {
                val raw = root.optString("calibration").trim()
                if (raw.isEmpty()) {
                    RemoteCommand.SetCalibrationType(null)
                } else {
                    val type = CalibrationType.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                        ?: throw RemoteCommandException("unsupported calibration type")
                    RemoteCommand.SetCalibrationType(type.name)
                }
            }
            "capture.format.set" -> {
                val format = root.requireString("format", 1, 8).uppercase()
                if (format != "FITS" && format != "JPG") {
                    throw RemoteCommandException("unsupported capture format")
                }
                RemoteCommand.SetCaptureFormat(format)
            }
            "preview.setPaused" -> RemoteCommand.SetPreviewPaused(root.requireBoolean("paused"))
            "capture.snapshot" -> RemoteCommand.CaptureSnapshot
            "camera.longExposure.set" -> RemoteCommand.SetLongExposure(root.requireBoolean("enabled"))
            "camera.binning.set" -> RemoteCommand.SetBinning(root.requireInt("value", 1, 16))
            "camera.roi.set" -> RemoteCommand.SetRoi(
                x = root.requireInt("x", 0, 100_000),
                y = root.requireInt("y", 0, 100_000),
                width = root.requireInt("width", 1, 100_000),
                height = root.requireInt("height", 1, 100_000)
            )
            "camera.pixelFormat.set" ->
                RemoteCommand.SetPixelFormat(parsePixelFormat(root.requireString("format", 1, 24)))
            "camera.readoutMode.set" ->
                RemoteCommand.SetReadoutMode(parseReadoutMode(root.requireString("mode", 1, 24)))
            "camera.nativeReadout.set" ->
                RemoteCommand.SetNativeReadoutMode(root.requireString("id", 1, 80))
            "camera.usbBandwidth.set" ->
                RemoteCommand.SetUsbBandwidth(root.requireInt("value", 0, 10_000))
            "camera.environment.heater.set" ->
                RemoteCommand.SetHeaterLevel(root.requireInt("level", 0, 10_000))
            "camera.environment.fan.set" ->
                RemoteCommand.SetFanLevel(root.requireInt("level", 0, 10_000))
            "preview.autoStretch.set" -> RemoteCommand.SetAutoStretch(root.requireBoolean("enabled"))
            "preview.lp750.set" -> RemoteCommand.SetLp750(root.requireBoolean("enabled"))
            "camera.cooler.set" -> RemoteCommand.SetCooler(root.requireBoolean("on"))
            "camera.cooling.target.set" ->
                RemoteCommand.SetTargetTemperature(root.requireInt("tenthsDegC", -10_000, 10_000))
            "camera.cooling.coolDown" -> RemoteCommand.StartCoolDown(
                targetTenths = root.requireInt("targetTenths", -10_000, 10_000),
                durationMinutes = root.requireInt("durationMinutes", 1, 600)
            )
            "camera.cooling.warmUp" ->
                RemoteCommand.StartWarmUp(root.requireInt("durationMinutes", 1, 600))
            "camera.cooling.stopRamp" -> RemoteCommand.StopCoolingRamp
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
            "mount.home" -> RemoteCommand.GoMountHome
            "mount.sync" -> {
                val frame = root.optString("frame", "J2000").uppercase()
                require(frame == "J2000" || frame == "JNOW") { "unsupported coordinate frame" }
                RemoteCommand.MountSync(
                    name = root.requireString("name", 1, 80),
                    raHours = root.requireDouble("raHours", 0.0, 24.0),
                    decDegrees = root.requireDouble("decDegrees", -90.0, 90.0),
                    frame = frame
                )
            }
            "mount.setHome" -> RemoteCommand.SetMountHome
            "mount.readSite" -> RemoteCommand.ReadMountSite
            "mount.setSite" -> RemoteCommand.SetMountSite(
                latitudeDeg = root.requireDouble("latitudeDeg", -90.0, 90.0),
                longitudeDeg = root.requireDouble("longitudeDeg", -180.0, 180.0)
            )
            "mount.tracking.set" -> RemoteCommand.SetMountTracking(root.requireBoolean("enabled"))
            "mount.rate.set" -> RemoteCommand.SetMountRate(parseMountRate(root.requireString("rate")))
            "mount.trackingRate.set" ->
                RemoteCommand.SetMountTrackingRate(parseMountTrackingRate(root.requireString("rate")))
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
                count = root.requireInt("count", 1, 10_000),
                rows = parseSequenceRows(root.optJSONArray("rows")),
                positionAngleDeg = root.requireOptionalDouble("positionAngleDeg", -360.0, 360.0) ?: 0.0,
                coolToC = root.requireOptionalDouble("coolToC", -273.15, 1_000.0),
                slewBefore = root.optBoolean("slewBefore", false),
                centerBefore = root.optBoolean("centerBefore", false),
                guideBefore = root.optBoolean("guideBefore", false),
                autofocusBefore = root.optBoolean("autofocusBefore", false),
                rotateBefore = root.optBoolean("rotateBefore", false),
                ditherEvery = root.requireOptionalInt("ditherEvery", 1, 1_000_000),
                ditherPixels = root.requireOptionalDouble("ditherPixels", 0.0, 1_000.0) ?: 3.0,
                altitudeEndDeg = root.requireOptionalDouble("altitudeEndDeg", -90.0, 90.0),
                endStopGuide = root.optBoolean("endStopGuide", false),
                endWarm = root.optBoolean("endWarm", false),
                endStopTracking = root.optBoolean("endStopTracking", false),
                endGoHome = root.optBoolean("endGoHome", false),
                endCloseCover = root.optBoolean("endCloseCover", false),
                targets = parseSequenceTargets(root.optJSONArray("targets")),
                fullDraft = root.optBoolean("fullDraft", false)
            )
            "sequence.start" -> RemoteCommand.StartSequence(root.optBoolean("confirmRestart", false))
            "sequence.document.set" -> RemoteCommand.SetSequenceDocument(
                json = root.requireString("json", 1, 400_000)
            )
            "sequence.pause" -> RemoteCommand.PauseSequence
            "sequence.resume" -> RemoteCommand.ResumeSequence
            "sequence.stop" -> RemoteCommand.StopSequence
            "sequence.skip" -> RemoteCommand.SkipSequence
            "sequence.skipToEnd" -> RemoteCommand.SkipSequenceToEnd
            "stack.start" -> RemoteCommand.StartLiveStack
            "stack.pause" -> RemoteCommand.PauseLiveStack
            "guide.exposure.setRunning" ->
                RemoteCommand.SetGuideExposureRunning(root.requireBoolean("enabled"))
            "guide.start" -> RemoteCommand.StartGuiding
            "guide.running.set" -> RemoteCommand.SetGuideRunning(root.requireBoolean("enabled"))
            "guide.calibration.start" -> RemoteCommand.StartGuideCalibration
            "guide.calibration.clear" -> RemoteCommand.ClearGuideCalibration
            "guide.star.autoSelect" -> RemoteCommand.AutoSelectGuideStar
            "guide.star.select" -> RemoteCommand.SelectGuideStar(
                x = root.requireFloat("x", -1_000_000f, 1_000_000f),
                y = root.requireFloat("y", -1_000_000f, 1_000_000f)
            )
            "guide.exposure.set" ->
                RemoteCommand.SetGuideExposure(root.requireFloat("microseconds", 50_000f, 5_000_000f))
            "guide.gain.set" -> RemoteCommand.SetGuideGain(root.requireFloat("value", -10_000f, 10_000f))
            "guide.pixelFormat.set" ->
                RemoteCommand.SetGuidePixelFormat(parsePixelFormat(root.requireString("format", 1, 24)))
            "filterWheel.position.set" ->
                RemoteCommand.SetFilterWheelPosition(root.requireInt("position", 0, 64))
            "filterWheel.reset" -> RemoteCommand.ResetFilterWheel
            "filterWheel.slotName.set" -> {
                val name = root.requireString("name", 1, 80).trim()
                if (name.isEmpty()) throw RemoteCommandException("slot name is empty")
                RemoteCommand.SetFilterWheelSlotName(
                    index = root.requireInt("index", 0, 64),
                    name = name
                )
            }
            "filterWheel.slotCount.set" ->
                RemoteCommand.SetFilterWheelSlotCount(root.requireInt("count", 1, 16))
            "filterWheel.bidirectional.set" ->
                RemoteCommand.SetFilterWheelBidirectional(root.requireBoolean("enabled"))
            "cover.open" -> RemoteCommand.OpenCover
            "cover.close" -> RemoteCommand.CloseCover
            "cover.halt" -> RemoteCommand.HaltCover
            "cover.brightness.set" ->
                RemoteCommand.SetCalibratorBrightness(root.requireInt("value", 0, 100_000))
            "cover.calibrator.off" -> RemoteCommand.CalibratorOff
            "rotator.moveTo" -> RemoteCommand.MoveRotatorTo(
                root.requireDouble("angleDegrees", -360.0, 360.0)
            )
            "rotator.moveRelative" -> RemoteCommand.MoveRotatorRelative(
                root.requireDouble("deltaDegrees", -360.0, 360.0)
            )
            "rotator.halt" -> RemoteCommand.HaltRotator
            "rotator.home" -> RemoteCommand.HomeRotator
            "rotator.zero" -> RemoteCommand.ZeroRotator
            "powerBox.dc.set" -> RemoteCommand.SetPowerBoxDcOutput(
                index = root.requireInt("index", 0, 64),
                enabled = root.requireBoolean("enabled")
            )
            "powerBox.usb.set" -> RemoteCommand.SetPowerBoxUsbOutput(
                index = root.requireInt("index", 0, 64),
                enabled = root.requireBoolean("enabled")
            )
            "powerBox.usbMaster.set" ->
                RemoteCommand.SetPowerBoxUsbMaster(root.requireBoolean("enabled"))
            "powerBox.dew.enabled.set" -> RemoteCommand.SetPowerBoxDewEnabled(
                index = root.requireInt("index", 0, 64),
                enabled = root.requireBoolean("enabled")
            )
            "powerBox.dew.mode.set" -> RemoteCommand.SetPowerBoxDewMode(
                index = root.requireInt("index", 0, 64),
                mode = parseDewMode(root.requireString("mode", 1, 24))
            )
            "powerBox.dew.power.set" -> RemoteCommand.SetPowerBoxDewPower(
                index = root.requireInt("index", 0, 64),
                value = root.requireInt("value", 0, 100)
            )
            "powerBox.interfaceNames.set" ->
                RemoteCommand.SetPowerBoxInterfaceNames(parseInterfaceNames(root.optJSONObject("names")))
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

    /**
     * Encodes one native action for the Android client. Mount GOTO over this
     * transport is only sent after the native client UI has obtained the
     * operator's confirmation, so the wire envelope carries `confirmed=true`.
     */
    fun encode(command: RemoteCommand): JSONObject = when (command) {
        is RemoteCommand.SetExposure -> JSONObject()
            .put("type", "exposure.set")
            .put("microseconds", command.microseconds.toDouble())
        is RemoteCommand.SetGain -> JSONObject()
            .put("type", "gain.set")
            .put("value", command.value.toDouble())
        is RemoteCommand.SetOffset -> JSONObject()
            .put("type", "camera.offset.set")
            .put("value", command.value.toDouble())
        is RemoteCommand.SetTargetName -> JSONObject()
            .put("type", "capture.target.set")
            .put("name", command.name ?: "")
        is RemoteCommand.SetCalibrationType -> JSONObject()
            .put("type", "capture.calibration.set")
            .put("calibration", command.type ?: "")
        is RemoteCommand.SetCaptureFormat -> JSONObject()
            .put("type", "capture.format.set")
            .put("format", command.format)
        is RemoteCommand.SetPreviewPaused -> JSONObject()
            .put("type", "preview.setPaused")
            .put("paused", command.paused)
        RemoteCommand.CaptureSnapshot -> JSONObject()
            .put("type", "capture.snapshot")
        is RemoteCommand.SetLongExposure -> JSONObject()
            .put("type", "camera.longExposure.set")
            .put("enabled", command.enabled)
        is RemoteCommand.SetBinning -> JSONObject()
            .put("type", "camera.binning.set")
            .put("value", command.value)
        is RemoteCommand.SetRoi -> JSONObject()
            .put("type", "camera.roi.set")
            .put("x", command.x)
            .put("y", command.y)
            .put("width", command.width)
            .put("height", command.height)
        is RemoteCommand.SetPixelFormat -> JSONObject()
            .put("type", "camera.pixelFormat.set")
            .put("format", command.format)
        is RemoteCommand.SetReadoutMode -> JSONObject()
            .put("type", "camera.readoutMode.set")
            .put("mode", command.mode)
        is RemoteCommand.SetNativeReadoutMode -> JSONObject()
            .put("type", "camera.nativeReadout.set")
            .put("id", command.id)
        is RemoteCommand.SetUsbBandwidth -> JSONObject()
            .put("type", "camera.usbBandwidth.set")
            .put("value", command.value)
        is RemoteCommand.SetHeaterLevel -> JSONObject()
            .put("type", "camera.environment.heater.set")
            .put("level", command.level)
        is RemoteCommand.SetFanLevel -> JSONObject()
            .put("type", "camera.environment.fan.set")
            .put("level", command.level)
        is RemoteCommand.SetAutoStretch -> JSONObject()
            .put("type", "preview.autoStretch.set")
            .put("enabled", command.enabled)
        is RemoteCommand.SetLp750 -> JSONObject()
            .put("type", "preview.lp750.set")
            .put("enabled", command.enabled)
        is RemoteCommand.SetCooler -> JSONObject()
            .put("type", "camera.cooler.set")
            .put("on", command.on)
        is RemoteCommand.SetTargetTemperature -> JSONObject()
            .put("type", "camera.cooling.target.set")
            .put("tenthsDegC", command.tenthsDegC)
        is RemoteCommand.StartCoolDown -> JSONObject()
            .put("type", "camera.cooling.coolDown")
            .put("targetTenths", command.targetTenths)
            .put("durationMinutes", command.durationMinutes)
        is RemoteCommand.StartWarmUp -> JSONObject()
            .put("type", "camera.cooling.warmUp")
            .put("durationMinutes", command.durationMinutes)
        RemoteCommand.StopCoolingRamp -> JSONObject()
            .put("type", "camera.cooling.stopRamp")
        is RemoteCommand.MoveFocuserRelative -> JSONObject()
            .put("type", "focuser.relative")
            .put("steps", command.steps)
        is RemoteCommand.MoveFocuserAbsolute -> JSONObject()
            .put("type", "focuser.absolute")
            .put("position", command.position)
        RemoteCommand.StopFocuser -> JSONObject()
            .put("type", "focuser.stop")
        is RemoteCommand.Goto -> JSONObject()
            .put("type", "mount.goto")
            .put("name", command.name)
            .put("raHours", command.raHours)
            .put("decDegrees", command.decDegrees)
            .put("frame", command.frame)
            .put("confirmed", true)
        RemoteCommand.StopMount -> JSONObject()
            .put("type", "mount.stop")
        RemoteCommand.GoMountHome -> JSONObject()
            .put("type", "mount.home")
        is RemoteCommand.MountSync -> JSONObject()
            .put("type", "mount.sync")
            .put("name", command.name)
            .put("raHours", command.raHours)
            .put("decDegrees", command.decDegrees)
            .put("frame", command.frame)
        RemoteCommand.SetMountHome -> JSONObject()
            .put("type", "mount.setHome")
        RemoteCommand.ReadMountSite -> JSONObject()
            .put("type", "mount.readSite")
        is RemoteCommand.SetMountSite -> JSONObject()
            .put("type", "mount.setSite")
            .put("latitudeDeg", command.latitudeDeg)
            .put("longitudeDeg", command.longitudeDeg)
        is RemoteCommand.SetMountTracking -> JSONObject()
            .put("type", "mount.tracking.set")
            .put("enabled", command.enabled)
        is RemoteCommand.SetMountRate -> JSONObject()
            .put("type", "mount.rate.set")
            .put("rate", command.rate.name)
        is RemoteCommand.SetMountTrackingRate -> JSONObject()
            .put("type", "mount.trackingRate.set")
            .put("rate", command.rate.name)
        is RemoteCommand.StartManualMove -> JSONObject()
            .put("type", "mount.manual.start")
            .put("ownerToken", command.ownerToken)
            .put("direction", command.direction.name)
            .put("durationMs", command.durationMs)
        is RemoteCommand.RenewManualMove -> JSONObject()
            .put("type", "mount.manual.renew")
            .put("ownerToken", command.ownerToken)
            .put("durationMs", command.durationMs)
        is RemoteCommand.StopManualMove -> JSONObject()
            .put("type", "mount.manual.stop")
            .put("ownerToken", command.ownerToken)
        is RemoteCommand.ConfigureSequence -> JSONObject()
            .put("type", "sequence.configure")
            .put("title", command.title)
            .put("raHours", command.raHours)
            .put("decDegrees", command.decDegrees)
            .put("exposureSeconds", command.exposureSeconds)
            .put("gain", command.gain)
            .put("count", command.count)
            .put("rows", org.json.JSONArray(command.rows.map { row ->
                JSONObject()
                    .put("filterName", row.filterName ?: JSONObject.NULL)
                    .put("exposureSeconds", row.exposureSeconds)
                    .put("gain", row.gain)
                    .put("count", row.count)
                    .put("offset", row.offset)
                    .put("binX", row.binX)
                    .put("binY", row.binY)
                    .put("imageType", row.imageType)
                    .put("enabled", row.enabled)
            }))
            .put("positionAngleDeg", command.positionAngleDeg)
            .put("coolToC", command.coolToC ?: JSONObject.NULL)
            .put("slewBefore", command.slewBefore)
            .put("centerBefore", command.centerBefore)
            .put("guideBefore", command.guideBefore)
            .put("autofocusBefore", command.autofocusBefore)
            .put("rotateBefore", command.rotateBefore)
            .put("ditherEvery", command.ditherEvery ?: JSONObject.NULL)
            .put("ditherPixels", command.ditherPixels)
            .put("altitudeEndDeg", command.altitudeEndDeg ?: JSONObject.NULL)
            .put("endStopGuide", command.endStopGuide)
            .put("endWarm", command.endWarm)
            .put("endStopTracking", command.endStopTracking)
            .put("endGoHome", command.endGoHome)
            .put("endCloseCover", command.endCloseCover)
            .put("targets", org.json.JSONArray(command.targets.map { target ->
                JSONObject()
                    .put("name", target.name)
                    .put("raHours", target.raHours)
                    .put("decDegrees", target.decDegrees)
                    .put("positionAngleDeg", target.positionAngleDeg)
                    .put("enabled", target.enabled)
                    .put("panelNumber", target.panelNumber ?: JSONObject.NULL)
                    .put("panelRow", target.panelRow ?: JSONObject.NULL)
                    .put("panelColumn", target.panelColumn ?: JSONObject.NULL)
                    .put("mosaicRows", target.mosaicRows ?: JSONObject.NULL)
                    .put("mosaicColumns", target.mosaicColumns ?: JSONObject.NULL)
                    .put("overlapPercent", target.overlapPercent ?: JSONObject.NULL)
                    .put("mosaicPlanName", target.mosaicPlanName ?: JSONObject.NULL)
                    .put("mosaicTraversal", target.mosaicTraversal ?: JSONObject.NULL)
                    .put("mosaicStartCorner", target.mosaicStartCorner ?: JSONObject.NULL)
                    .put("mosaicCenterRaHours", target.mosaicCenterRaHours ?: JSONObject.NULL)
                    .put("mosaicCenterDecDeg", target.mosaicCenterDecDeg ?: JSONObject.NULL)
            }))
            .put("fullDraft", command.fullDraft)
        is RemoteCommand.StartSequence -> JSONObject()
            .put("type", "sequence.start")
            .put("confirmRestart", command.confirmRestart)
        is RemoteCommand.SetSequenceDocument -> JSONObject()
            .put("type", "sequence.document.set")
            .put("json", command.json)
        RemoteCommand.PauseSequence -> JSONObject()
            .put("type", "sequence.pause")
        RemoteCommand.ResumeSequence -> JSONObject()
            .put("type", "sequence.resume")
        RemoteCommand.StopSequence -> JSONObject()
            .put("type", "sequence.stop")
        RemoteCommand.SkipSequence -> JSONObject()
            .put("type", "sequence.skip")
        RemoteCommand.SkipSequenceToEnd -> JSONObject()
            .put("type", "sequence.skipToEnd")
        RemoteCommand.StartLiveStack -> JSONObject()
            .put("type", "stack.start")
        RemoteCommand.PauseLiveStack -> JSONObject()
            .put("type", "stack.pause")
        is RemoteCommand.SetGuideExposureRunning -> JSONObject()
            .put("type", "guide.exposure.setRunning")
            .put("enabled", command.enabled)
        RemoteCommand.StartGuiding -> JSONObject()
            .put("type", "guide.start")
        is RemoteCommand.SetGuideRunning -> JSONObject()
            .put("type", "guide.running.set")
            .put("enabled", command.enabled)
        RemoteCommand.StartGuideCalibration -> JSONObject()
            .put("type", "guide.calibration.start")
        RemoteCommand.ClearGuideCalibration -> JSONObject()
            .put("type", "guide.calibration.clear")
        RemoteCommand.AutoSelectGuideStar -> JSONObject()
            .put("type", "guide.star.autoSelect")
        is RemoteCommand.SelectGuideStar -> JSONObject()
            .put("type", "guide.star.select")
            .put("x", command.x.toDouble())
            .put("y", command.y.toDouble())
        is RemoteCommand.SetGuideExposure -> JSONObject()
            .put("type", "guide.exposure.set")
            .put("microseconds", command.microseconds.toDouble())
        is RemoteCommand.SetGuideGain -> JSONObject()
            .put("type", "guide.gain.set")
            .put("value", command.value.toDouble())
        is RemoteCommand.SetGuidePixelFormat -> JSONObject()
            .put("type", "guide.pixelFormat.set")
            .put("format", command.format)
        is RemoteCommand.SetFilterWheelPosition -> JSONObject()
            .put("type", "filterWheel.position.set")
            .put("position", command.position)
        RemoteCommand.ResetFilterWheel -> JSONObject()
            .put("type", "filterWheel.reset")
        is RemoteCommand.SetFilterWheelSlotName -> JSONObject()
            .put("type", "filterWheel.slotName.set")
            .put("index", command.index)
            .put("name", command.name)
        is RemoteCommand.SetFilterWheelSlotCount -> JSONObject()
            .put("type", "filterWheel.slotCount.set")
            .put("count", command.count)
        is RemoteCommand.SetFilterWheelBidirectional -> JSONObject()
            .put("type", "filterWheel.bidirectional.set")
            .put("enabled", command.enabled)
        RemoteCommand.OpenCover -> JSONObject()
            .put("type", "cover.open")
        RemoteCommand.CloseCover -> JSONObject()
            .put("type", "cover.close")
        RemoteCommand.HaltCover -> JSONObject()
            .put("type", "cover.halt")
        is RemoteCommand.SetCalibratorBrightness -> JSONObject()
            .put("type", "cover.brightness.set")
            .put("value", command.value)
        RemoteCommand.CalibratorOff -> JSONObject()
            .put("type", "cover.calibrator.off")
        is RemoteCommand.MoveRotatorTo -> JSONObject()
            .put("type", "rotator.moveTo")
            .put("angleDegrees", command.angleDegrees)
        is RemoteCommand.MoveRotatorRelative -> JSONObject()
            .put("type", "rotator.moveRelative")
            .put("deltaDegrees", command.deltaDegrees)
        RemoteCommand.HaltRotator -> JSONObject()
            .put("type", "rotator.halt")
        RemoteCommand.HomeRotator -> JSONObject()
            .put("type", "rotator.home")
        RemoteCommand.ZeroRotator -> JSONObject()
            .put("type", "rotator.zero")
        is RemoteCommand.SetPowerBoxDcOutput -> JSONObject()
            .put("type", "powerBox.dc.set")
            .put("index", command.index)
            .put("enabled", command.enabled)
        is RemoteCommand.SetPowerBoxUsbOutput -> JSONObject()
            .put("type", "powerBox.usb.set")
            .put("index", command.index)
            .put("enabled", command.enabled)
        is RemoteCommand.SetPowerBoxUsbMaster -> JSONObject()
            .put("type", "powerBox.usbMaster.set")
            .put("enabled", command.enabled)
        is RemoteCommand.SetPowerBoxDewEnabled -> JSONObject()
            .put("type", "powerBox.dew.enabled.set")
            .put("index", command.index)
            .put("enabled", command.enabled)
        is RemoteCommand.SetPowerBoxDewMode -> JSONObject()
            .put("type", "powerBox.dew.mode.set")
            .put("index", command.index)
            .put("mode", command.mode)
        is RemoteCommand.SetPowerBoxDewPower -> JSONObject()
            .put("type", "powerBox.dew.power.set")
            .put("index", command.index)
            .put("value", command.value)
        is RemoteCommand.SetPowerBoxInterfaceNames -> JSONObject()
            .put("type", "powerBox.interfaceNames.set")
            .put("names", JSONObject(command.names))
    }

    private fun parseDirection(value: String): MountDirection {
        val normalized = value.trim().uppercase()
        return MountDirection.entries.firstOrNull { it.name == normalized }
            ?: throw RemoteCommandException("unsupported mount direction")
    }

    private fun parseMountRate(value: String): MountSlewRate {
        val normalized = value.trim().uppercase()
        return MountSlewRate.entries.firstOrNull { it.name == normalized }
            ?: throw RemoteCommandException("unsupported mount rate")
    }

    private fun parseMountTrackingRate(value: String): MountTrackingRate {
        val normalized = value.trim().uppercase()
        return MountTrackingRate.entries.firstOrNull { it.name == normalized }
            ?: throw RemoteCommandException("unsupported mount tracking rate")
    }

    private fun parsePixelFormat(value: String): String {
        val normalized = value.trim().uppercase()
        return PixelFormat.entries.firstOrNull { it.name == normalized }?.name
            ?: throw RemoteCommandException("unsupported pixel format")
    }

    private fun parseReadoutMode(value: String): String {
        val normalized = value.trim().uppercase()
        return ReadoutMode.entries.firstOrNull { it.name == normalized }?.name
            ?: throw RemoteCommandException("unsupported readout mode")
    }

    private fun parseDewMode(value: String): String {
        val normalized = value.trim().uppercase()
        return DewHeaterMode.entries.firstOrNull { it.name == normalized }?.name
            ?: throw RemoteCommandException("unsupported dew heater mode")
    }

    private fun parseInterfaceNames(objectValue: JSONObject?): Map<String, String> {
        if (objectValue == null || objectValue.length() == 0) return emptyMap()
        if (objectValue.length() > 64) throw RemoteCommandException("too many interface names")
        val result = LinkedHashMap<String, String>()
        val keys = objectValue.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!INTERFACE_NAME_KEY.matches(key)) {
                throw RemoteCommandException("invalid interface name key")
            }
            val value = objectValue.optString(key).trim()
            if (value.length > 40) throw RemoteCommandException("interface name is too long")
            if (value.isNotEmpty()) result[key] = value
        }
        return result
    }

    private fun parseSequenceRows(array: org.json.JSONArray?): List<RemoteSequenceRowSpec> {
        if (array == null || array.length() == 0) return emptyList()
        if (array.length() > 64) throw RemoteCommandException("too many sequence rows")
        return (0 until array.length()).map { index ->
            val row = array.optJSONObject(index)
                ?: throw RemoteCommandException("sequence row $index is invalid")
            val filter = row.optString("filterName").takeIf(String::isNotBlank)
            if (filter != null && filter.length > 80) {
                throw RemoteCommandException("sequence row $index filter name is too long")
            }
            val imageType = row.optString("imageType", "LIGHT").trim().uppercase().ifBlank { "LIGHT" }
            if (imageType !in IMAGE_TYPES) {
                throw RemoteCommandException("sequence row $index image type is invalid")
            }
            RemoteSequenceRowSpec(
                exposureSeconds = row.requireDouble("exposureSeconds", 0.001, 86_400.0),
                gain = row.requireInt("gain", -1, 10_000),
                count = row.requireInt("count", 1, 10_000),
                filterName = filter,
                offset = row.requireOptionalInt("offset", -1, 1_000_000) ?: -1,
                binX = row.requireOptionalInt("binX", 1, 16) ?: 1,
                binY = row.requireOptionalInt("binY", 1, 16) ?: 1,
                imageType = imageType,
                enabled = row.optBoolean("enabled", true)
            )
        }
    }

    private fun parseSequenceTargets(array: org.json.JSONArray?): List<RemoteSequenceTargetSpec> {
        if (array == null || array.length() == 0) return emptyList()
        if (array.length() > 500) throw RemoteCommandException("too many sequence targets")
        return (0 until array.length()).map { index ->
            val target = array.optJSONObject(index)
                ?: throw RemoteCommandException("sequence target $index is invalid")
            RemoteSequenceTargetSpec(
                name = target.requireString("name", 1, 80),
                raHours = target.requireDouble("raHours", 0.0, 24.0),
                decDegrees = target.requireDouble("decDegrees", -90.0, 90.0),
                positionAngleDeg = target.requireOptionalDouble("positionAngleDeg", -360.0, 360.0) ?: 0.0,
                enabled = target.optBoolean("enabled", true),
                panelNumber = target.requireOptionalInt("panelNumber", 0, 1_000_000),
                panelRow = target.requireOptionalInt("panelRow", 0, 1_000_000),
                panelColumn = target.requireOptionalInt("panelColumn", 0, 1_000_000),
                mosaicRows = target.requireOptionalInt("mosaicRows", 1, 1_000_000),
                mosaicColumns = target.requireOptionalInt("mosaicColumns", 1, 1_000_000),
                overlapPercent = target.requireOptionalInt("overlapPercent", 0, 100),
                mosaicPlanName = target.requireOptionalString("mosaicPlanName", 200),
                mosaicTraversal = target.requireOptionalString("mosaicTraversal", 200),
                mosaicStartCorner = target.requireOptionalString("mosaicStartCorner", 200),
                mosaicCenterRaHours = target.requireOptionalDouble("mosaicCenterRaHours", 0.0, 24.0),
                mosaicCenterDecDeg = target.requireOptionalDouble("mosaicCenterDecDeg", -90.0, 90.0)
            )
        }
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

    private fun JSONObject.requireOptionalInt(key: String, min: Int, max: Int): Int? =
        if (has(key) && !isNull(key)) requireInt(key, min, max) else null

    private fun JSONObject.requireOptionalDouble(key: String, min: Double, max: Double): Double? =
        if (has(key) && !isNull(key)) requireDouble(key, min, max) else null

    private fun JSONObject.requireOptionalString(key: String, max: Int): String? {
        if (!has(key) || isNull(key)) return null
        val value = optString(key)
        if (value.length > max) throw RemoteCommandException("$key is too long")
        return value.takeIf(String::isNotBlank)
    }

    private val COMMAND_ID_PATTERN = Regex("[A-Za-z0-9._:-]+")
    private val INTERFACE_NAME_KEY = Regex("^(dc|usb-master|usb|dew):\\d+$")
    private val IMAGE_TYPES = setOf("LIGHT", "FLAT", "DARK", "BIAS", "SNAPSHOT")
}
