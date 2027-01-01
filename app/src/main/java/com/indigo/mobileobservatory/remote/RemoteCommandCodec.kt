package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.ui.screens.MainCenterSettings
import com.indigo.mobileobservatory.remote.shared.toCommandJson
import com.indigo.mobileobservatory.remote.shared.RemoteCommands
import com.indigo.mobileobservatory.astro.PushSolarBody
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.sequence.SequenceCenterPolicy
import com.indigo.mobileobservatory.camera.ReadoutMode
import com.indigo.mobileobservatory.accessories.power.DewHeaterMode
import com.indigo.mobileobservatory.guide.GuideAlgorithm
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.mount.MountTrackingRate
import com.indigo.mobileobservatory.solar.SolarReconstructionSettingsCodec
import com.indigo.mobileobservatory.stacking.CalibrationType
import org.json.JSONArray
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
        val respectSiteHorizon: Boolean = false,
        val targets: List<RemoteSequenceTargetSpec> = emptyList(),
        val fullDraft: Boolean = false,
        val expectedRevision: Int? = null,
        val centerPolicy: SequenceCenterPolicy? = null
    ) : RemoteCommand
    data class StartSequence(
        val confirmRestart: Boolean = false,
        val expectedRevision: Int? = null,
        val centerPolicyReviewed: Boolean = false
    ) : RemoteCommand
    data object ReadSequencePointing : RemoteCommand
    data class ReadSequenceAltitude(val raHours: Double, val decDegrees: Double) : RemoteCommand
    data class ReadSequenceDocument(val expectedRevision: Int) : RemoteCommand
    data class SetSequenceMode(val mode: String, val expectedRevision: Int) : RemoteCommand
    data class SetSequenceDocument(
        val json: String,
        val expectedRevision: Int? = null,
        val centerPolicyReviewed: Boolean = false
    ) : RemoteCommand
    data class SaveSequenceTemplate(
        val kind: String,
        val name: String,
        val json: String,
        val expectedRevision: Int? = null,
        val apply: Boolean = false,
        val centerPolicyReviewed: Boolean = false
    ) : RemoteCommand
    data class LoadSequenceTemplate(val kind: String, val name: String, val applyRevision: Int? = null) : RemoteCommand
    data class DeleteSequenceTemplate(
        val kind: String,
        val name: String,
        val expectedRevision: Int? = null
    ) : RemoteCommand
    data class RenameSequenceTemplate(
        val kind: String,
        val name: String,
        val newName: String,
        val expectedRevision: Int? = null
    ) : RemoteCommand
    data object PauseSequence : RemoteCommand
    data object ResumeSequence : RemoteCommand
    data object StopSequence : RemoteCommand
    data object SkipSequence : RemoteCommand
    data object SkipSequenceToEnd : RemoteCommand
    data object StartLiveStack : RemoteCommand
    data object PauseLiveStack : RemoteCommand
    data class EditLiveStack(val edit: com.indigo.mobileobservatory.stacking.LiveStackEdit) : RemoteCommand
    data class SetLiveStackTarget(val target: String, val resetConfirmed: Boolean) : RemoteCommand
    data class SetGuideExposureRunning(val enabled: Boolean) : RemoteCommand
    data object StartGuiding : RemoteCommand
    data class SetGuideRunning(val enabled: Boolean) : RemoteCommand
    data object StartGuideCalibration : RemoteCommand
    data object ClearGuideHistory : RemoteCommand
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
    data class ConfigureFilterWheel(
        val count: Int,
        val bidirectional: Boolean,
        val slotNames: List<String>
    ) : RemoteCommand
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
    data class SetRotatorReversed(val reversed: Boolean) : RemoteCommand
    data class SetRotatorHold(val enabled: Boolean) : RemoteCommand
    data class SetRotatorStepsPerDegree(val value: Int) : RemoteCommand
    data class SetPowerBoxDcOutput(val index: Int, val enabled: Boolean) : RemoteCommand
    data class SetPowerBoxUsbOutput(val index: Int, val enabled: Boolean) : RemoteCommand
    data class SetPowerBoxUsbMaster(val enabled: Boolean) : RemoteCommand
    data class SetPowerBoxDewEnabled(val index: Int, val enabled: Boolean) : RemoteCommand
    data class SetPowerBoxDewMode(val index: Int, val mode: String) : RemoteCommand
    data class SetPowerBoxDewPower(val index: Int, val value: Int) : RemoteCommand
    data class SetPowerBoxInterfaceNames(val names: Map<String, String>) : RemoteCommand
    data object ScanMainCameras : RemoteCommand
    data class ConnectMainCamera(val serialNumber: String) : RemoteCommand
    data class SwitchMainCamera(val serialNumber: String) : RemoteCommand
    data object DisconnectMainCamera : RemoteCommand
    data object StartSimulatedCamera : RemoteCommand
    data object StopSimulatedCamera : RemoteCommand
    data object StartVirtualObservation : RemoteCommand
    data object StopVirtualObservation : RemoteCommand
    data class SetVirtualPoleError(val eastDeg: Double, val upDeg: Double) : RemoteCommand
    data class AdjustVirtualPole(val eastDeg: Double, val upDeg: Double) : RemoteCommand
    data class SetVirtualStarsVisible(val visible: Boolean) : RemoteCommand
    data object QueueVirtualFailedSolve : RemoteCommand
    data class SetVirtualDecBacklash(val milliseconds: Int) : RemoteCommand
    data class SolarSetSlitMode(val mode: String) : RemoteCommand
    data class SolarStartTrial(val direction: String) : RemoteCommand
    data class SolarTestMountMotion(val direction: String) : RemoteCommand
    data object SolarCenterSun : RemoteCommand
    data object SolarFinishTrial : RemoteCommand
    data object SolarPrepareManualTrial : RemoteCommand
    data object SolarLeaveManualPreparation : RemoteCommand
    data class SolarHoldManualMove(
        val direction: String,
        val token: String,
        val manual: Boolean
    ) : RemoteCommand
    data class SolarReleaseManualMove(val token: String) : RemoteCommand
    data object SolarStartManualRecording : RemoteCommand
    data object SolarFinishManualTrial : RemoteCommand
    data class SolarStartReciprocating(
        val count: Int,
        val deleteSerAfterReconstruction: Boolean
    ) : RemoteCommand
    data class SolarReconstruct(
        val fileId: String,
        val settingsJson: String,
        val flatFileId: String? = null
    ) : RemoteCommand
    data class SolarHistory(val operation: String, val ids: List<String>) : RemoteCommand
    data object SolarCancel : RemoteCommand
    data object SolarCancelHardware : RemoteCommand
    data object ScanGuideCameras : RemoteCommand
    data class ConnectGuideCamera(val serialNumber: String) : RemoteCommand
    data object DisconnectGuideCamera : RemoteCommand
    data object ScanAccessories : RemoteCommand
    data class ConnectAccessory(
        val destination: String,
        val usbDeviceId: Int,
        val name: String? = null
    ) : RemoteCommand
    data class DisconnectAccessory(val destination: String) : RemoteCommand
    data object ConnectMount : RemoteCommand
    data object DisconnectMount : RemoteCommand
    data object CancelMountConnection : RemoteCommand
    data class SetMountHost(val host: String) : RemoteCommand
    data class SetMountPort(val port: String) : RemoteCommand
    data class SetMountAccessMode(val mode: String) : RemoteCommand
    data class SetSynScanHost(val host: String) : RemoteCommand
    data class SetSynScanPort(val port: String) : RemoteCommand
    data class SetSkyWatcherMountMode(val mode: String) : RemoteCommand
    data class SetMountTransport(val transport: String) : RemoteCommand
    data class SetMountProtocol(val protocol: String) : RemoteCommand
    data class SetMountUsbDevice(val deviceId: Int) : RemoteCommand
    data class SetMountBaudRate(val baudRate: String) : RemoteCommand
    data class SetMountBluetoothDevice(val address: String) : RemoteCommand
    data object ScanMountUsbDevices : RemoteCommand
    data object ScanMountBluetoothDevices : RemoteCommand
    data object ReadMountCoordinates : RemoteCommand
    data object ReadMountTime : RemoteCommand
    data object SyncMountTime : RemoteCommand
    data class MoveMountRaBy(
        val distanceDeg: Double,
        val east: Boolean,
        val rateDegPerSec: Double
    ) : RemoteCommand
    data object StopMountRaMove : RemoteCommand
    data object EnsureMountTracking : RemoteCommand
    data class SolveAuxiliary(val revision: String) : RemoteCommand
    data class PushAuxiliary(
        val revision: String, val raHours: Double, val decDegrees: Double, val frame: String,
        val solarBody: PushSolarBody?, val tracking: Boolean
    ) : RemoteCommand
    data class StartAuxiliaryCenter(
        val revision: String, val name: String, val raHours: Double, val decDegrees: Double, val frame: String,
        val solarBody: PushSolarBody?, val secondaryOnly: Boolean, val toleranceArcmin: Double?, val handoff: Boolean
    ) : RemoteCommand
    data class StartPrecisionGoto(
        val name: String,
        val raHours: Double,
        val decDegrees: Double,
        val frame: String,
        val toleranceArcmin: Double,
        val settings: MainCenterSettings? = null
    ) : RemoteCommand
    data class CaptureTempFitsForPlateSolve(
        val exposureUs: Float? = null,
        val gain: Float? = null,
        val focalLengthMm: Float? = null,
        val preferFullFrame: Boolean = false,
        val restoreQhySettings: Boolean = false
    ) : RemoteCommand
    // Only a fresh, explicit measurement may drive the RA axis. A positive reference
    // identifies a previous determination and can only request a stationary adjustment.
    data class PolarWorkflow(
        val reference: Int, val continuous: Boolean, val toleranceArcMin: Double,
        val exposureUs: Float, val focalLengthMm: Float, val pixelSizeUm: Float,
        val measure: PolarMeasurement?
    ) : RemoteCommand {
        init { require((reference == 0) == (measure != null)) }
    }
    data class PolarMeasurement(
        val latitudeDeg: Double, val longitudeDeg: Double,
        val distanceDeg: Double, val east: Boolean, val rateDegPerSec: Double
    )
    data class CancelPolar(val sequence: Int) : RemoteCommand
    data class CalculatePolarAxis(
        val first: Int, val second: Int, val third: Int,
        val latitudeDeg: Double, val longitudeDeg: Double
    ) : RemoteCommand
    data class CapturePolarSolve(
        val exposureUs: Float? = null,
        val focalLengthMm: Float,
        val pixelSizeUm: Float,
        val searchRadiusDeg: Double = 30.0,
        val blindFallback: Boolean = true,
        val useMountHint: Boolean = true,
        val preferFullFrame: Boolean = true,
        val restoreQhySettings: Boolean = true
    ) : RemoteCommand
    data class PlateSolveHostFile(
        val fileId: String,
        val focalLengthMm: Float? = null,
        val pixelSizeUm: Float? = null,
        val useMountHint: Boolean = true,
        val searchRadiusDeg: Double = 30.0,
        val blindFallback: Boolean = false
    ) : RemoteCommand
    data class CaptureAndSolveCurrentFrame(
        val exposureUs: Float? = null,
        val gain: Float? = null,
        val focalLengthMm: Float? = null,
        val pixelSizeUm: Float? = null,
        val useMountHint: Boolean = true,
        val searchRadiusDeg: Double = 30.0,
        val blindFallback: Boolean = false,
        val preferFullFrame: Boolean = true,
        val restoreQhySettings: Boolean = true
    ) : RemoteCommand
    data class SetAutoExposureMode(val mode: String) : RemoteCommand
    data class SetAwbMode(val mode: String) : RemoteCommand
    data class SetCameraCfa(val mode: String, val resetLiveStack: Boolean = false) : RemoteCommand
    data object RecommendSolarRoi : RemoteCommand
    data object StartRecording : RemoteCommand
    data object StopRecording : RemoteCommand
    data class SetRecordFormat(val format: String) : RemoteCommand
    data class SetRecordLimit(val type: String, val value: Int) : RemoteCommand
    data class DeleteRemoteFile(val fileId: String) : RemoteCommand
    data class RestoreRemoteFile(val fileId: String) : RemoteCommand
    data class DeleteRemoteTrashFile(val fileId: String) : RemoteCommand
    data class RenameRemoteFile(val fileId: String, val stem: String) : RemoteCommand
    data class StartAutofocus(
        val exposureSeconds: Double,
        val stepSize: Int,
        val offsetSteps: Int,
        val framesPerPosition: Int,
        val recordField: Boolean = false
    ) : RemoteCommand
    data object StopAutofocus : RemoteCommand
    data class ConfigurePlanetTracking(
        val mode: String,
        val fraction: Double,
        val detectionIntervalMs: Int
    ) : RemoteCommand
    data object ArmPlanetTracking : RemoteCommand
    data object SetFocuserZero : RemoteCommand
    data class SetFocuserDirection(val direction: Int) : RemoteCommand
    data class SetFocuserFineStep(val step: Int) : RemoteCommand
    data class SetFocuserCoarseStep(val step: Int) : RemoteCommand
    data class SetFocuserMaxStep(val step: Int) : RemoteCommand
    data class SetFocuserBacklash(val steps: Int, val direction: Int) : RemoteCommand
    data object ContinueLiveStack : RemoteCommand
    data object ResetLiveStack : RemoteCommand
    data class SaveCameraDefaults(
        val readoutMode: String? = null,
        val nativeReadoutModeId: String? = null,
        val gain: Float? = null,
        val offset: Float? = null,
        val pixelFormat: String? = null,
        val includeOverscan: Boolean = false
    ) : RemoteCommand
    data class SaveFocuserDefaults(
        val fineStep: Int,
        val coarseStep: Int,
        val maxStep: Int? = null,
        val direction: Int = 0,
        val backlashSteps: Int = 0,
        val backlashDirection: Int = 0
    ) : RemoteCommand
    data class SaveCoverDefaults(
        val openAngle: Int,
        val closedAngle: Int,
        val workingAngle: Int,
        val brightness: Int? = null
    ) : RemoteCommand
    data class SetGuideReadoutMode(val mode: String) : RemoteCommand
    data class SetGuideNativeReadoutMode(val id: String) : RemoteCommand
    data class SetGuideCalibrationSteps(val value: Int) : RemoteCommand
    data class SetGuideCalibrationDistance(val value: Float) : RemoteCommand
    data class SetGuideCalibrationPulseMs(val value: Int) : RemoteCommand
    data class SetGuideRateSidereal(val value: Float) : RemoteCommand
    data class SetGuideBacklashEnabled(val enabled: Boolean) : RemoteCommand
    data class SetGuideFocalLength(val value: Float) : RemoteCommand
    data class SetGuideAlgorithm(val algorithm: String) : RemoteCommand
    data class SetGuideDecAlgorithm(val algorithm: String) : RemoteCommand
    data class SetGuideRaAggressiveness(val value: Float) : RemoteCommand
    data class SetGuideDecAggressiveness(val value: Float) : RemoteCommand
    data class SetGuideMinMovePx(val value: Float) : RemoteCommand
    data class SetGuideDecMinMovePx(val value: Float) : RemoteCommand
    data class SetGuideFilterParameters(
        val dec: Boolean,
        val hysteresis: Double,
        val slopeWeight: Double,
        val fastSwitch: Boolean,
        val predictionGain: Double,
        val periodSeconds: Double,
        val estimatePeriod: Boolean,
        val exposureFactor: Double
    ) : RemoteCommand
    data class SetGuideMultiStarEnabled(val enabled: Boolean) : RemoteCommand
    data class SetGuideReverseRa(val enabled: Boolean) : RemoteCommand
    data class SetGuideReverseDec(val enabled: Boolean) : RemoteCommand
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
    val mosaicCenterDecDeg: Double? = null,
    val rows: List<RemoteSequenceRowSpec> = emptyList(),
    val loopExposures: Boolean = false,
    val loopCount: Int = 1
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
            "sequence.configure", SequenceCenterPolicy.CONFIGURE -> parseSequenceConfiguration(root, type)
            "sequence.start" -> RemoteCommand.StartSequence(
                root.optBoolean("confirmRestart", false), root.requireOptionalInt("expectedRevision", 1, Int.MAX_VALUE),
                root.opt("centerPolicyReviewed") == true
            )
            "sequence.pointing.get" -> RemoteCommand.ReadSequencePointing
            "sequence.altitude.get" -> RemoteCommand.ReadSequenceAltitude(
                root.requireDouble("raHours", 0.0, 24.0), root.requireDouble("decDegrees", -90.0, 90.0)
            )
            "sequence.document.get" -> RemoteCommand.ReadSequenceDocument(
                root.requireInt("expectedRevision", 1, Int.MAX_VALUE)
            )
            "sequence.mode.set" -> RemoteCommand.SetSequenceMode(
                root.requireString("mode", 1, 16).also {
                    if (it !in setOf("simple", "advanced", "import")) throw RemoteCommandException("invalid sequence mode")
                },
                root.requireInt("expectedRevision", 1, Int.MAX_VALUE)
            )
            "sequence.document.set" -> RemoteCommand.SetSequenceDocument(
                json = root.requireString("json", 1, 400_000),
                expectedRevision = root.requireOptionalInt("expectedRevision", 1, Int.MAX_VALUE),
                centerPolicyReviewed = root.opt("centerPolicyReviewed") == true
            )
            "sequence.template.save" -> RemoteCommand.SaveSequenceTemplate(
                kind = parseSequenceTemplateKind(root.requireString("kind", 1, 16)),
                name = parseSequenceTemplateName(root.requireString("name", 1, 160)),
                json = root.requireString("json", 1, 400_000),
                expectedRevision = root.requireOptionalInt("expectedRevision", 1, Int.MAX_VALUE),
                apply = root.optBoolean("apply", false),
                centerPolicyReviewed = root.opt("centerPolicyReviewed") == true
            )
            "sequence.template.load" -> RemoteCommand.LoadSequenceTemplate(
                kind = parseSequenceTemplateKind(root.requireString("kind", 1, 16)),
                name = parseSequenceTemplateName(root.requireString("name", 1, 160)),
                applyRevision = root.requireOptionalInt("applyRevision", 1, Int.MAX_VALUE)
            )
            "sequence.template.delete" -> RemoteCommand.DeleteSequenceTemplate(
                kind = parseSequenceTemplateKind(root.requireString("kind", 1, 16)),
                name = parseSequenceTemplateName(root.requireString("name", 1, 160)),
                expectedRevision = root.requireOptionalInt("expectedRevision", 1, Int.MAX_VALUE)
            )
            "sequence.template.rename" -> RemoteCommand.RenameSequenceTemplate(
                kind = parseSequenceTemplateKind(root.requireString("kind", 1, 16)),
                name = parseSequenceTemplateName(root.requireString("name", 1, 160)),
                newName = parseSequenceTemplateName(root.requireString("newName", 1, 160)),
                expectedRevision = root.requireOptionalInt("expectedRevision", 1, Int.MAX_VALUE)
            )
            "sequence.pause" -> RemoteCommand.PauseSequence
            "sequence.resume" -> RemoteCommand.ResumeSequence
            "sequence.stop" -> RemoteCommand.StopSequence
            "sequence.skip" -> RemoteCommand.SkipSequence
            "sequence.skipToEnd" -> RemoteCommand.SkipSequenceToEnd
            "stack.start" -> RemoteCommand.StartLiveStack
            "stack.pause" -> RemoteCommand.PauseLiveStack
            "stack.edit" -> RemoteCommand.EditLiveStack(runCatching {
                com.indigo.mobileobservatory.remote.shared.parseLiveStackEdit(root.toString())
            }.getOrElse { throw RemoteCommandException("invalid live stack edit") })
            "stack.target.set" -> {
                val target = root.requireString("target", 1, 24).uppercase()
                if (target !in STACK_TARGETS) throw RemoteCommandException("unsupported stack target")
                RemoteCommand.SetLiveStackTarget(target, root.optBoolean("resetConfirmed", false))
            }
            "guide.exposure.setRunning" ->
                RemoteCommand.SetGuideExposureRunning(root.requireBoolean("enabled"))
            "guide.start" -> RemoteCommand.StartGuiding
            "guide.running.set" -> RemoteCommand.SetGuideRunning(root.requireBoolean("enabled"))
            "guide.calibration.start" -> RemoteCommand.StartGuideCalibration
            "guide.history.clear" -> RemoteCommand.ClearGuideHistory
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
            "guide.readoutMode.set" ->
                RemoteCommand.SetGuideReadoutMode(parseReadoutMode(root.requireString("mode", 1, 24)))
            "guide.nativeReadoutMode.set" ->
                RemoteCommand.SetGuideNativeReadoutMode(root.requireString("id", 1, 128))
            "guide.calibrationSteps.set" ->
                RemoteCommand.SetGuideCalibrationSteps(root.requireInt("value", 5, 20))
            "guide.calibrationDistance.set" ->
                RemoteCommand.SetGuideCalibrationDistance(root.requireFloat("value", 10f, 50f))
            "guide.calibrationPulseMs.set" ->
                RemoteCommand.SetGuideCalibrationPulseMs(root.requireInt("value", 300, 5000))
            "guide.rateSidereal.set" ->
                RemoteCommand.SetGuideRateSidereal(root.requireFloat("value", 0.1f, 1f))
            "guide.backlashEnabled.set" ->
                RemoteCommand.SetGuideBacklashEnabled(root.requireBoolean("enabled"))
            "guide.focalLength.set" ->
                RemoteCommand.SetGuideFocalLength(root.requireFloat("value", 0f, 10_000f))
            "guide.algorithm.set" ->
                RemoteCommand.SetGuideAlgorithm(
                    parseGuideAlgorithm(root.requireString("algorithm", 1, 24))
                )
            "guide.decAlgorithm.set" ->
                RemoteCommand.SetGuideDecAlgorithm(
                    parseGuideAlgorithm(root.requireString("algorithm", 1, 24), allowPredictive = false)
                )
            "guide.raAggressiveness.set" ->
                RemoteCommand.SetGuideRaAggressiveness(root.requireFloat("value", 0.1f, 1f))
            "guide.decAggressiveness.set" ->
                RemoteCommand.SetGuideDecAggressiveness(root.requireFloat("value", 0.1f, 1f))
            "guide.minMove.set" ->
                RemoteCommand.SetGuideMinMovePx(root.requireFloat("value", 0.05f, 1f))
            "guide.decMinMove.set" ->
                RemoteCommand.SetGuideDecMinMovePx(root.requireFloat("value", 0.05f, 1f))
            "guide.filter.set" -> RemoteCommand.SetGuideFilterParameters(
                dec = root.optBoolean("dec", false),
                hysteresis = root.requireDouble("hysteresis", 0.0, 0.99),
                slopeWeight = root.requireDouble("slopeWeight", 0.0, 20.0),
                fastSwitch = root.requireBoolean("fastSwitch"),
                predictionGain = root.requireDouble("predictionGain", 0.0, 1.0),
                periodSeconds = root.requireDouble("periodSeconds", 10.0, 2000.0),
                estimatePeriod = root.requireBoolean("estimatePeriod"),
                exposureFactor = root.requireDouble("exposureFactor", 1.0, 20.0)
            )
            "guide.multiStar.set" ->
                RemoteCommand.SetGuideMultiStarEnabled(root.requireBoolean("enabled"))
            "guide.reverseRa.set" ->
                RemoteCommand.SetGuideReverseRa(root.requireBoolean("enabled"))
            "guide.reverseDec.set" ->
                RemoteCommand.SetGuideReverseDec(root.requireBoolean("enabled"))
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
            "filterWheel.configure" -> {
                val count = root.requireInt("count", 1, 16)
                val namesArray = root.optJSONArray("slotNames")
                val names = (0 until (namesArray?.length() ?: 0)).map { index ->
                    val name = namesArray!!.optString(index).trim()
                    if (name.length > 64) {
                        throw RemoteCommandException("filter slot name is too long")
                    }
                    name
                }
                if (names.size > 16) throw RemoteCommandException("too many filter slot names")
                RemoteCommand.ConfigureFilterWheel(
                    count = count,
                    bidirectional = root.requireBoolean("bidirectional"),
                    slotNames = names
                )
            }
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
            "rotator.reversed.set" -> RemoteCommand.SetRotatorReversed(root.requireBoolean("reversed"))
            "rotator.hold.set" -> RemoteCommand.SetRotatorHold(root.requireBoolean("enabled"))
            "rotator.stepsPerDegree.set" ->
                RemoteCommand.SetRotatorStepsPerDegree(root.requireInt("value", 1, 100_000))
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
            "camera.main.scan" -> RemoteCommand.ScanMainCameras
            "camera.main.connect" -> RemoteCommand.ConnectMainCamera(
                serialNumber = root.requireString("serialNumber", 1, 80).trim().also {
                    if (it.isEmpty()) throw RemoteCommandException("serialNumber is invalid")
                }
            )
            "camera.main.switch" -> RemoteCommand.SwitchMainCamera(
                serialNumber = root.requireString("serialNumber", 1, 80).trim().also {
                    if (it.isEmpty()) throw RemoteCommandException("serialNumber is invalid")
                }
            )
            "camera.main.disconnect" -> RemoteCommand.DisconnectMainCamera
            "camera.simulated.start" -> RemoteCommand.StartSimulatedCamera
            "camera.simulated.stop" -> RemoteCommand.StopSimulatedCamera
            "camera.virtualObservation.start" -> RemoteCommand.StartVirtualObservation
            "camera.virtualObservation.stop" -> RemoteCommand.StopVirtualObservation
            "virtualObservation.pole.set" -> RemoteCommand.SetVirtualPoleError(
                eastDeg = root.requireDouble("eastDeg", -180.0, 180.0),
                upDeg = root.requireDouble("upDeg", -90.0, 90.0)
            )
            "virtualObservation.pole.adjust" -> RemoteCommand.AdjustVirtualPole(
                eastDeg = root.requireDouble("eastDeg", -10.0, 10.0),
                upDeg = root.requireDouble("upDeg", -10.0, 10.0)
            )
            "virtualObservation.stars.set" -> RemoteCommand.SetVirtualStarsVisible(
                root.requireBoolean("visible")
            )
            "virtualObservation.failSolve" -> RemoteCommand.QueueVirtualFailedSolve
            "virtualObservation.decBacklash.set" -> RemoteCommand.SetVirtualDecBacklash(
                root.requireInt("milliseconds", 0, 10_000)
            )
            "solar.slitMode.set" -> {
                val mode = root.requireString("mode", 1, 16).uppercase()
                if (mode !in SOLAR_SLIT_MODES) throw RemoteCommandException("unsupported solar slit mode")
                RemoteCommand.SolarSetSlitMode(mode)
            }
            "solar.trial.start" -> {
                val direction = root.requireString("direction", 1, 16).uppercase()
                if (direction !in SOLAR_TRIAL_DIRECTIONS) {
                    throw RemoteCommandException("unsupported solar trial direction")
                }
                RemoteCommand.SolarStartTrial(direction)
            }
            "solar.mountTest" -> {
                val direction = root.requireString("direction", 1, 16).uppercase()
                if (direction !in SOLAR_TRIAL_DIRECTIONS) {
                    throw RemoteCommandException("unsupported solar mount test direction")
                }
                RemoteCommand.SolarTestMountMotion(direction)
            }
            "solar.center" -> RemoteCommand.SolarCenterSun
            "solar.trial.finish" -> RemoteCommand.SolarFinishTrial
            "solar.manual.prepare" -> RemoteCommand.SolarPrepareManualTrial
            "solar.manual.leave" -> RemoteCommand.SolarLeaveManualPreparation
            "solar.manual.hold" -> RemoteCommand.SolarHoldManualMove(
                direction = root.requireString("direction", 1, 16).uppercase().also {
                    if (it !in SOLAR_MOVE_DIRECTIONS) {
                        throw RemoteCommandException("unsupported solar move direction")
                    }
                },
                token = root.requireString("token", 1, 80),
                manual = root.requireBoolean("manual")
            )
            "solar.manual.release" -> RemoteCommand.SolarReleaseManualMove(
                token = root.requireString("token", 1, 80)
            )
            "solar.manual.record" -> RemoteCommand.SolarStartManualRecording
            "solar.manual.finish" -> RemoteCommand.SolarFinishManualTrial
            "solar.reciprocating.start" -> RemoteCommand.SolarStartReciprocating(
                count = root.requireInt("count", 2, 200),
                deleteSerAfterReconstruction = root.requireBoolean("deleteSerAfterReconstruction")
            )
            "solar.reconstruct" -> {
                val settings = root.optJSONObject("settings")
                    ?: throw RemoteCommandException("settings is required")
                val decoded = runCatching {
                    SolarReconstructionSettingsCodec.decode(settings)
                }.getOrElse { throw RemoteCommandException("invalid solar reconstruction settings") }
                RemoteCommand.SolarReconstruct(
                    fileId = root.requireFileId("fileId"),
                    settingsJson = SolarReconstructionSettingsCodec.encode(decoded).toString(),
                    flatFileId = root.requireOptionalFileId("flatFileId")
                )
            }
            "solar.history" -> {
                val operation = root.requireString("operation")
                if (operation !in setOf("LIST", "DETAIL", "TRASH", "RESTORE", "DELETE")) {
                    throw RemoteCommandException("invalid solar history operation")
                }
                val values = root.optJSONArray("ids") ?: throw RemoteCommandException("missing solar history ids")
                if (values.length() > 1024 || (operation == "LIST") != (values.length() == 0)) {
                    throw RemoteCommandException("invalid solar history selection")
                }
                val ids = List(values.length()) { i ->
                    (values.opt(i) as? String)?.takeIf { id ->
                        id.length in 1..128 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }
                    } ?: throw RemoteCommandException("invalid solar history id")
                }
                if (ids.distinct().size != ids.size) throw RemoteCommandException("duplicate solar history id")
                RemoteCommand.SolarHistory(operation, ids)
            }
            "solar.cancel" -> RemoteCommand.SolarCancel
            "solar.cancelHardware" -> RemoteCommand.SolarCancelHardware
            "guide.camera.scan" -> RemoteCommand.ScanGuideCameras
            "guide.camera.connect" -> RemoteCommand.ConnectGuideCamera(
                serialNumber = root.requireString("serialNumber", 1, 80).trim().also {
                    if (it.isEmpty()) throw RemoteCommandException("serialNumber is invalid")
                }
            )
            "guide.camera.disconnect" -> RemoteCommand.DisconnectGuideCamera
            "accessory.scan" -> RemoteCommand.ScanAccessories
            "accessory.connect" -> RemoteCommand.ConnectAccessory(
                destination = parseAccessoryDestination(root.requireString("destination", 1, 24)),
                usbDeviceId = root.requireInt("usbDeviceId", 0, 100_000),
                name = root.requireOptionalString("name", 128)
            )
            "accessory.disconnect" -> RemoteCommand.DisconnectAccessory(
                destination = parseAccessoryDestination(root.requireString("destination", 1, 24))
            )
            "mount.connect" -> RemoteCommand.ConnectMount
            "mount.disconnect" -> RemoteCommand.DisconnectMount
            "mount.cancel" -> RemoteCommand.CancelMountConnection
            "mount.host.set" -> RemoteCommand.SetMountHost(
                root.requireEditableString("host", 255)
            )
            "mount.port.set" -> RemoteCommand.SetMountPort(
                root.requireDigits("port", 5)
            )
            "mount.accessMode.set" -> {
                val mode = root.requireString("mode", 1, 24).uppercase()
                if (mode != "READ_WRITE" && mode != "READ_ONLY") {
                    throw RemoteCommandException("unsupported mount access mode")
                }
                RemoteCommand.SetMountAccessMode(mode)
            }
            "mount.synScanHost.set" -> RemoteCommand.SetSynScanHost(
                root.requireEditableString("host", 255)
            )
            "mount.synScanPort.set" -> RemoteCommand.SetSynScanPort(
                root.requireDigits("port", 5)
            )
            "mount.skyWatcherMode.set" -> {
                val mode = root.requireString("mode", 1, 24).uppercase()
                if (mode != "EQUATORIAL" && mode != "ALTAZ") {
                    throw RemoteCommandException("unsupported SkyWatcher mount mode")
                }
                RemoteCommand.SetSkyWatcherMountMode(mode)
            }
            "mount.transport.set" -> {
                val transport = root.requireString("transport", 1, 24).uppercase()
                if (transport !in MOUNT_TRANSPORTS) {
                    throw RemoteCommandException("unsupported mount transport")
                }
                RemoteCommand.SetMountTransport(transport)
            }
            "mount.protocol.set" -> {
                val protocol = root.requireString("protocol", 1, 24).uppercase()
                if (protocol !in MOUNT_PROTOCOLS) {
                    throw RemoteCommandException("unsupported mount protocol")
                }
                RemoteCommand.SetMountProtocol(protocol)
            }
            "mount.usbDevice.set" ->
                RemoteCommand.SetMountUsbDevice(root.requireInt("deviceId", 0, 100_000))
            "mount.baudRate.set" -> RemoteCommand.SetMountBaudRate(
                root.requireDigits("baudRate", 7)
            )
            "mount.bluetoothAddress.set" -> RemoteCommand.SetMountBluetoothDevice(
                root.requireEditableString("address", 64)
            )
            "mount.usb.scan" -> RemoteCommand.ScanMountUsbDevices
            "mount.bluetooth.scan" -> RemoteCommand.ScanMountBluetoothDevices
            "mount.coordinates.read" -> RemoteCommand.ReadMountCoordinates
            "mount.time.read" -> RemoteCommand.ReadMountTime
            "mount.time.sync" -> RemoteCommand.SyncMountTime
            "mount.ra.move" -> RemoteCommand.MoveMountRaBy(
                distanceDeg = root.requireDouble("distanceDeg", 0.1, 90.0),
                east = root.requireBoolean("east"),
                rateDegPerSec = root.requireDouble("rateDegPerSec", 0.1, 20.0)
            )
            "mount.ra.stop" -> RemoteCommand.StopMountRaMove
            "mount.tracking.ensure" -> RemoteCommand.EnsureMountTracking
            "pointing.auxiliary.solve" -> {
                root.requireAuxiliaryKeys()
                RemoteCommand.SolveAuxiliary(root.auxiliaryRevision())
            }
            "pointing.auxiliary.push" -> {
                root.requireAuxiliaryKeys("raHours", "decDegrees", "frame", "solarBody", "tracking")
                RemoteCommand.PushAuxiliary(
                    root.auxiliaryRevision(), root.requireDouble("raHours", 0.0, 24.0),
                    root.requireDouble("decDegrees", -90.0, 90.0), root.auxiliaryFrame(), root.auxiliaryBody(),
                    root.strictBoolean("tracking")
                )
            }
            "mount.auxiliaryCenter.start" -> {
                root.requireAuxiliaryKeys("name", "raHours", "decDegrees", "frame", "solarBody",
                    "confirmed", "axis", "goal", "toleranceArcmin", "handoff")
                require(root.strictBoolean("confirmed")) { "mount movement was not confirmed" }
                val secondaryOnly = when (root.opt("axis")) {
                    "primary" -> false
                    "secondary" -> true
                    else -> throw RemoteCommandException("unknown optical axis")
                }
                val tolerance = when (root.opt("goal")) {
                    "FIELD" -> {
                        require(!secondaryOnly && !root.has("toleranceArcmin")) { "eyepiece goal required" }
                        null
                    }
                    "PRECISION" -> root.requireDouble("toleranceArcmin", 1.0, 30.0)
                    else -> throw RemoteCommandException("unknown centering goal")
                }
                RemoteCommand.StartAuxiliaryCenter(
                    root.auxiliaryRevision(), root.requireString("name", 1, 80),
                    root.requireDouble("raHours", 0.0, 24.0), root.requireDouble("decDegrees", -90.0, 90.0),
                    root.auxiliaryFrame(), root.auxiliaryBody(), secondaryOnly, tolerance, root.strictBoolean("handoff")
                )
            }
            "mount.precisionGoto.start" -> {
                require(root.keys().asSequence().all { it in setOf(
                    "type", "commandId", "name", "raHours", "decDegrees", "frame", "toleranceArcmin", "settings"
                ) }) { "unexpected precision GOTO options" }
                val frame = root.optString("frame", "JNOW").uppercase()
                if (frame != "J2000" && frame != "JNOW") {
                    throw RemoteCommandException("unsupported coordinate frame")
                }
                RemoteCommand.StartPrecisionGoto(
                    name = root.requireString("name", 1, 80),
                    raHours = root.requireDouble("raHours", 0.0, 24.0),
                    decDegrees = root.requireDouble("decDegrees", -90.0, 90.0),
                    frame = frame,
                    toleranceArcmin = root.requireDouble("toleranceArcmin", 1.0, 30.0),
                    settings = if (root.has("settings")) parseMainCenterSettings(root) else null
                )
            }
            "camera.solveFits.capture" -> RemoteCommand.CaptureTempFitsForPlateSolve(
                exposureUs = root.requireOptionalFloat("exposureUs", 1f, 86_400_000_000f),
                gain = root.requireOptionalFloat("gain", -10_000f, 10_000f),
                focalLengthMm = root.requireOptionalFloat("focalLengthMm", 0f, 1_000_000f),
                preferFullFrame = root.optBoolean("preferFullFrame", false),
                restoreQhySettings = root.optBoolean("restoreQhySettings", false)
            )
            "polar.cancel" -> RemoteCommand.CancelPolar(root.requireInt("sequence", 1, Int.MAX_VALUE))
            "polar.workflow" -> {
                val reference = root.requireInt("reference", 0, Int.MAX_VALUE)
                RemoteCommand.PolarWorkflow(
                    reference, root.requireBoolean("continuous"), root.requireDouble("toleranceArcMin", 0.0, 600.0),
                    root.requireFloat("exposureUs", 1f, 86_400_000_000f),
                    root.requireFloat("focalLengthMm", 0.1f, 1_000_000f),
                    root.requireFloat("pixelSizeUm", 0.01f, 1_000f),
                    if (reference != 0) null else RemoteCommand.PolarMeasurement(
                        root.requireDouble("latitudeDeg", -90.0, 90.0),
                        root.requireDouble("longitudeDeg", -180.0, 180.0),
                        root.requireDouble("distanceDeg", 1.0, 90.0),
                        root.requireBoolean("east"), root.requireDouble("rateDegPerSec", 0.1, 20.0)
                    )
                )
            }
            "polar.axis" -> RemoteCommand.CalculatePolarAxis(
                root.requireInt("first", 1, Int.MAX_VALUE),
                root.requireInt("second", 1, Int.MAX_VALUE),
                root.requireInt("third", 1, Int.MAX_VALUE),
                root.requireDouble("latitudeDeg", -90.0, 90.0),
                root.requireDouble("longitudeDeg", -180.0, 180.0)
            ).also {
                if (it.first >= it.second || it.second >= it.third)
                    throw RemoteCommandException("Expected three distinct captures in order")
            }
            "polar.captureSolve" -> RemoteCommand.CapturePolarSolve(
                exposureUs = root.requireOptionalFloat("exposureUs", 1f, 86_400_000_000f),
                focalLengthMm = root.requireFloat("focalLengthMm", 0.1f, 1_000_000f),
                pixelSizeUm = root.requireFloat("pixelSizeUm", 0.01f, 1_000f),
                searchRadiusDeg = root.requireOptionalDouble("searchRadiusDeg", 0.1, 180.0) ?: 30.0,
                blindFallback = root.requireOptionalBoolean("blindFallback", true),
                useMountHint = root.requireOptionalBoolean("useMountHint", true),
                preferFullFrame = root.requireOptionalBoolean("preferFullFrame", true),
                restoreQhySettings = root.requireOptionalBoolean("restoreQhySettings", true)
            )
            "plateSolve.file" -> RemoteCommand.PlateSolveHostFile(
                fileId = root.requireFileId("fileId"),
                focalLengthMm = root.requireOptionalFloat("focalLengthMm", 0.1f, 1_000_000f),
                pixelSizeUm = root.requireOptionalFloat("pixelSizeUm", 0.01f, 1_000f),
                useMountHint = root.requireOptionalBoolean("useMountHint", true),
                searchRadiusDeg = root.requireOptionalDouble("searchRadiusDeg", 0.1, 180.0) ?: 30.0,
                blindFallback = root.requireOptionalBoolean("blindFallback", false)
            )
            "camera.solveCurrent" -> RemoteCommand.CaptureAndSolveCurrentFrame(
                exposureUs = root.requireOptionalFloat("exposureUs", 1f, 86_400_000_000f),
                gain = root.requireOptionalFloat("gain", -10_000f, 10_000f),
                focalLengthMm = root.requireOptionalFloat("focalLengthMm", 0.1f, 1_000_000f),
                pixelSizeUm = root.requireOptionalFloat("pixelSizeUm", 0.01f, 1_000f),
                useMountHint = root.requireOptionalBoolean("useMountHint", true),
                searchRadiusDeg = root.requireOptionalDouble("searchRadiusDeg", 0.1, 180.0) ?: 30.0,
                blindFallback = root.requireOptionalBoolean("blindFallback", false),
                preferFullFrame = root.requireOptionalBoolean("preferFullFrame", true),
                restoreQhySettings = root.requireOptionalBoolean("restoreQhySettings", true)
            )
            "camera.autoExposure.set" -> {
                val mode = root.requireString("mode", 1, 24).uppercase()
                if (mode !in AUTO_EXPOSURE_MODES) throw RemoteCommandException("unsupported auto exposure mode")
                RemoteCommand.SetAutoExposureMode(mode)
            }
            "camera.awb.set" -> {
                val mode = root.requireString("mode", 1, 16).uppercase()
                if (mode !in AWB_MODES) throw RemoteCommandException("unsupported AWB mode")
                RemoteCommand.SetAwbMode(mode)
            }
            "camera.cfa.set" -> {
                val mode = root.requireString("mode", 1, 16).uppercase()
                if (mode !in CFA_INTERPRETATIONS) {
                    throw RemoteCommandException("unsupported camera CFA mode")
                }
                RemoteCommand.SetCameraCfa(mode, root.optBoolean("resetLiveStack", false))
            }
            "solarRoi.recommend" -> RemoteCommand.RecommendSolarRoi
            "camera.recording.start" -> RemoteCommand.StartRecording
            "camera.recording.stop" -> RemoteCommand.StopRecording
            "camera.recordFormat.set" -> {
                val format = root.requireString("format", 1, 16).uppercase()
                if (format !in RECORD_FORMATS) throw RemoteCommandException("unsupported record format")
                RemoteCommand.SetRecordFormat(format)
            }
            "camera.recordLimit.set" -> {
                val type = root.requireString("limitType", 1, 16).uppercase()
                if (type !in RECORD_LIMIT_TYPES) throw RemoteCommandException("unsupported record limit type")
                val value = root.requireInt("value", 0, 2_000_000_000)
                if (type != "NONE" && value < 1) throw RemoteCommandException("record limit value is invalid")
                RemoteCommand.SetRecordLimit(type, value)
            }
            "file.delete" -> RemoteCommand.DeleteRemoteFile(
                fileId = root.requireFileId("fileId")
            )
            "file.restore" -> RemoteCommand.RestoreRemoteFile(
                fileId = root.requireFileId("fileId")
            )
            "file.trash.delete" -> RemoteCommand.DeleteRemoteTrashFile(
                fileId = root.requireFileId("fileId")
            )
            "file.rename" -> RemoteCommand.RenameRemoteFile(
                fileId = root.requireFileId("fileId"),
                stem = root.requireString("stem", 1, 96)
            )
            "focuser.autofocus.start" -> RemoteCommand.StartAutofocus(
                exposureSeconds = root.requireDouble("exposureSeconds", 0.001, 120.0),
                stepSize = root.requireInt("stepSize", 1, 100_000),
                offsetSteps = root.requireInt("offsetSteps", 2, 8),
                framesPerPosition = root.requireInt("framesPerPosition", 1, 5),
                recordField = when (val value = root.opt("recordField")) {
                    null -> false
                    is Boolean -> value
                    else -> throw RemoteCommandException("recordField must be a boolean")
                }
            )
            "focuser.autofocus.stop" -> RemoteCommand.StopAutofocus
            "planetTracking.configure" -> {
                val mode = root.requireString("mode", 1, 24).uppercase()
                if (mode !in PLANET_TRACKING_MODES) {
                    throw RemoteCommandException("unsupported planet tracking mode")
                }
                RemoteCommand.ConfigurePlanetTracking(
                    mode = mode,
                    fraction = root.requireDouble("fraction", 1.0 / 3.0, 1.0),
                    detectionIntervalMs = root.requireInt("detectionIntervalMs", 100, 500)
                )
            }
            "planetTracking.arm" -> RemoteCommand.ArmPlanetTracking
            "focuser.zero" -> RemoteCommand.SetFocuserZero
            "focuser.direction.set" ->
                RemoteCommand.SetFocuserDirection(root.requireInt("direction", 0, 1))
            "focuser.fineStep.set" ->
                RemoteCommand.SetFocuserFineStep(root.requireInt("step", 1, 1_000_000))
            "focuser.coarseStep.set" ->
                RemoteCommand.SetFocuserCoarseStep(root.requireInt("step", 1, 1_000_000))
            "focuser.maxStep.set" ->
                RemoteCommand.SetFocuserMaxStep(root.requireInt("step", 100, 1_000_000))
            "focuser.backlash.set" -> RemoteCommand.SetFocuserBacklash(
                steps = root.requireInt("steps", 0, 1_000_000),
                direction = root.requireInt("direction", 0, 1)
            )
            "device.cameraDefaults.save" -> RemoteCommand.SaveCameraDefaults(
                readoutMode = root.requireOptionalString("readoutMode", 24)
                    ?.let { parseReadoutMode(it) },
                nativeReadoutModeId = root.requireOptionalString("nativeReadoutModeId", 128),
                gain = root.requireOptionalFloat("gain", -10_000f, 10_000f),
                offset = root.requireOptionalFloat("offset", -1_000_000f, 1_000_000f),
                pixelFormat = root.requireOptionalString("pixelFormat", 24)
                    ?.let { parsePixelFormat(it) },
                includeOverscan = root.optBoolean("includeOverscan", false)
            )
            "device.focuserDefaults.save" -> RemoteCommand.SaveFocuserDefaults(
                fineStep = root.requireInt("fineStep", 1, 1_000_000),
                coarseStep = root.requireInt("coarseStep", 1, 1_000_000),
                maxStep = root.requireOptionalInt("maxStep", 1, 1_000_000),
                direction = root.requireInt("direction", 0, 1),
                backlashSteps = root.requireInt("backlashSteps", 0, 1_000_000),
                backlashDirection = root.requireInt("backlashDirection", 0, 1)
            )
            "device.coverDefaults.save" -> RemoteCommand.SaveCoverDefaults(
                openAngle = root.requireInt("openAngle", 0, 360),
                closedAngle = root.requireInt("closedAngle", 0, 360),
                workingAngle = root.requireInt("workingAngle", 0, 360),
                brightness = root.requireOptionalInt("brightness", 0, 100_000)
            )
            "stack.continue" -> RemoteCommand.ContinueLiveStack
            "stack.reset" -> RemoteCommand.ResetLiveStack
            else -> throw RemoteCommandException("unsupported command: $type")
        }
    }

    fun accepted(message: String, commandId: String? = null): String = JSONObject()
        .put("ok", true)
        .put("message", message)
        .apply { if (commandId != null) put("commandId", commandId) }
        .toString()

    fun accepted(message: String, commandId: String? = null, result: JSONObject?): String =
        JSONObject()
            .put("ok", true)
            .put("message", message)
            .apply {
                if (commandId != null) put("commandId", commandId)
                if (result != null) put("result", result)
            }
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
            .put("type", if (command.centerPolicy != null && command.centerPolicy != SequenceCenterPolicy.LEGACY)
                SequenceCenterPolicy.CONFIGURE else "sequence.configure")
            .put("title", command.title)
            .put("raHours", command.raHours)
            .put("decDegrees", command.decDegrees)
            .apply {
                if (!command.fullDraft || command.rows.isNotEmpty()) {
                    put("exposureSeconds", command.exposureSeconds)
                    put("gain", command.gain)
                    put("count", command.count)
                }
            }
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
            .putOpt("centerPolicy", command.centerPolicy?.wire)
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
            .put("respectSiteHorizon", command.respectSiteHorizon)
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
                    .put("rows", org.json.JSONArray(target.rows.map { row ->
                        JSONObject()
                            .put("exposureSeconds", row.exposureSeconds)
                            .put("gain", row.gain)
                            .put("count", row.count)
                            .put("filterName", row.filterName ?: JSONObject.NULL)
                            .put("offset", row.offset)
                            .put("binX", row.binX)
                            .put("binY", row.binY)
                            .put("imageType", row.imageType)
                            .put("enabled", row.enabled)
                    }))
                    .put("loopExposures", target.loopExposures)
                    .put("loopCount", target.loopCount)
            }))
            .put("fullDraft", command.fullDraft)
            .putOpt("expectedRevision", command.expectedRevision)
        is RemoteCommand.StartSequence -> JSONObject()
            .put("type", "sequence.start")
            .put("confirmRestart", command.confirmRestart)
            .putOpt("centerPolicyReviewed", true.takeIf { command.centerPolicyReviewed })
            .putOpt("expectedRevision", command.expectedRevision)
        RemoteCommand.ReadSequencePointing -> JSONObject().put("type", "sequence.pointing.get")
        is RemoteCommand.ReadSequenceAltitude -> JSONObject()
            .put("type", "sequence.altitude.get")
            .put("raHours", command.raHours)
            .put("decDegrees", command.decDegrees)
        is RemoteCommand.ReadSequenceDocument -> JSONObject()
            .put("type", "sequence.document.get")
            .put("expectedRevision", command.expectedRevision)
        is RemoteCommand.SetSequenceMode -> JSONObject()
            .put("type", "sequence.mode.set")
            .put("mode", command.mode)
            .put("expectedRevision", command.expectedRevision)
        is RemoteCommand.SetSequenceDocument -> JSONObject()
            .put("type", "sequence.document.set")
            .put("json", command.json)
            .putOpt("centerPolicyReviewed", true.takeIf { command.centerPolicyReviewed })
            .putOpt("expectedRevision", command.expectedRevision)
        is RemoteCommand.SaveSequenceTemplate -> JSONObject()
            .put("type", "sequence.template.save")
            .put("kind", command.kind)
            .put("name", command.name)
            .put("json", command.json)
            .putOpt("centerPolicyReviewed", true.takeIf { command.centerPolicyReviewed })
            .putOpt("expectedRevision", command.expectedRevision)
            .apply { if (command.apply) put("apply", true) }
        is RemoteCommand.LoadSequenceTemplate -> JSONObject()
            .put("type", "sequence.template.load")
            .put("kind", command.kind)
            .put("name", command.name)
            .putOpt("applyRevision", command.applyRevision)
        is RemoteCommand.DeleteSequenceTemplate -> JSONObject()
            .put("type", "sequence.template.delete")
            .put("kind", command.kind)
            .put("name", command.name)
            .putOpt("expectedRevision", command.expectedRevision)
        is RemoteCommand.RenameSequenceTemplate -> JSONObject()
            .put("type", "sequence.template.rename")
            .put("kind", command.kind)
            .put("name", command.name)
            .put("newName", command.newName)
            .putOpt("expectedRevision", command.expectedRevision)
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
        is RemoteCommand.EditLiveStack -> JSONObject(command.edit.toCommandJson().toString())
        is RemoteCommand.SetLiveStackTarget -> JSONObject()
            .put("type", "stack.target.set")
            .put("target", command.target)
            .put("resetConfirmed", command.resetConfirmed)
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
        RemoteCommand.ClearGuideHistory -> JSONObject().put("type", "guide.history.clear")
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
        is RemoteCommand.SetGuideReadoutMode -> JSONObject()
            .put("type", "guide.readoutMode.set")
            .put("mode", command.mode)
        is RemoteCommand.SetGuideNativeReadoutMode -> JSONObject()
            .put("type", "guide.nativeReadoutMode.set")
            .put("id", command.id)
        is RemoteCommand.SetGuideCalibrationSteps -> JSONObject()
            .put("type", "guide.calibrationSteps.set")
            .put("value", command.value)
        is RemoteCommand.SetGuideCalibrationDistance -> JSONObject()
            .put("type", "guide.calibrationDistance.set")
            .put("value", command.value.toDouble())
        is RemoteCommand.SetGuideCalibrationPulseMs -> JSONObject()
            .put("type", "guide.calibrationPulseMs.set")
            .put("value", command.value)
        is RemoteCommand.SetGuideRateSidereal -> JSONObject()
            .put("type", "guide.rateSidereal.set")
            .put("value", command.value.toDouble())
        is RemoteCommand.SetGuideBacklashEnabled -> JSONObject()
            .put("type", "guide.backlashEnabled.set")
            .put("enabled", command.enabled)
        is RemoteCommand.SetGuideFocalLength -> JSONObject()
            .put("type", "guide.focalLength.set")
            .put("value", command.value.toDouble())
        is RemoteCommand.SetGuideAlgorithm -> JSONObject()
            .put("type", "guide.algorithm.set")
            .put("algorithm", command.algorithm)
        is RemoteCommand.SetGuideDecAlgorithm -> JSONObject()
            .put("type", "guide.decAlgorithm.set")
            .put("algorithm", command.algorithm)
        is RemoteCommand.SetGuideRaAggressiveness -> JSONObject()
            .put("type", "guide.raAggressiveness.set")
            .put("value", command.value.toDouble())
        is RemoteCommand.SetGuideDecAggressiveness -> JSONObject()
            .put("type", "guide.decAggressiveness.set")
            .put("value", command.value.toDouble())
        is RemoteCommand.SetGuideMinMovePx -> JSONObject()
            .put("type", "guide.minMove.set")
            .put("value", command.value.toDouble())
        is RemoteCommand.SetGuideDecMinMovePx -> JSONObject()
            .put("type", "guide.decMinMove.set")
            .put("value", command.value.toDouble())
        is RemoteCommand.SetGuideFilterParameters -> JSONObject()
            .put("type", "guide.filter.set")
            .put("dec", command.dec)
            .put("hysteresis", command.hysteresis)
            .put("slopeWeight", command.slopeWeight)
            .put("fastSwitch", command.fastSwitch)
            .put("predictionGain", command.predictionGain)
            .put("periodSeconds", command.periodSeconds)
            .put("estimatePeriod", command.estimatePeriod)
            .put("exposureFactor", command.exposureFactor)
        is RemoteCommand.SetGuideMultiStarEnabled -> JSONObject()
            .put("type", "guide.multiStar.set")
            .put("enabled", command.enabled)
        is RemoteCommand.SetGuideReverseRa -> JSONObject()
            .put("type", "guide.reverseRa.set")
            .put("enabled", command.enabled)
        is RemoteCommand.SetGuideReverseDec -> JSONObject()
            .put("type", "guide.reverseDec.set")
            .put("enabled", command.enabled)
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
        is RemoteCommand.ConfigureFilterWheel -> JSONObject()
            .put("type", "filterWheel.configure")
            .put("count", command.count)
            .put("bidirectional", command.bidirectional)
            .put("slotNames", org.json.JSONArray(command.slotNames))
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
        is RemoteCommand.SetRotatorReversed -> JSONObject()
            .put("type", "rotator.reversed.set")
            .put("reversed", command.reversed)
        is RemoteCommand.SetRotatorHold -> JSONObject()
            .put("type", "rotator.hold.set")
            .put("enabled", command.enabled)
        is RemoteCommand.SetRotatorStepsPerDegree -> JSONObject()
            .put("type", "rotator.stepsPerDegree.set")
            .put("value", command.value)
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
        RemoteCommand.ScanMainCameras -> JSONObject()
            .put("type", "camera.main.scan")
        is RemoteCommand.ConnectMainCamera -> JSONObject()
            .put("type", "camera.main.connect")
            .put("serialNumber", command.serialNumber)
        is RemoteCommand.SwitchMainCamera -> JSONObject()
            .put("type", "camera.main.switch")
            .put("serialNumber", command.serialNumber)
        RemoteCommand.DisconnectMainCamera -> JSONObject()
            .put("type", "camera.main.disconnect")
        RemoteCommand.StartSimulatedCamera -> JSONObject()
            .put("type", "camera.simulated.start")
        RemoteCommand.StopSimulatedCamera -> JSONObject()
            .put("type", "camera.simulated.stop")
        RemoteCommand.StartVirtualObservation -> JSONObject()
            .put("type", "camera.virtualObservation.start")
        RemoteCommand.StopVirtualObservation -> JSONObject()
            .put("type", "camera.virtualObservation.stop")
        is RemoteCommand.SetVirtualPoleError -> JSONObject()
            .put("type", "virtualObservation.pole.set")
            .put("eastDeg", command.eastDeg)
            .put("upDeg", command.upDeg)
        is RemoteCommand.AdjustVirtualPole -> JSONObject()
            .put("type", "virtualObservation.pole.adjust")
            .put("eastDeg", command.eastDeg)
            .put("upDeg", command.upDeg)
        is RemoteCommand.SetVirtualStarsVisible -> JSONObject()
            .put("type", "virtualObservation.stars.set")
            .put("visible", command.visible)
        RemoteCommand.QueueVirtualFailedSolve -> JSONObject()
            .put("type", "virtualObservation.failSolve")
        is RemoteCommand.SetVirtualDecBacklash -> JSONObject()
            .put("type", "virtualObservation.decBacklash.set")
            .put("milliseconds", command.milliseconds)
        is RemoteCommand.SolarSetSlitMode -> JSONObject()
            .put("type", "solar.slitMode.set")
            .put("mode", command.mode)
        is RemoteCommand.SolarStartTrial -> JSONObject()
            .put("type", "solar.trial.start")
            .put("direction", command.direction)
        is RemoteCommand.SolarTestMountMotion -> JSONObject()
            .put("type", "solar.mountTest")
            .put("direction", command.direction)
        RemoteCommand.SolarCenterSun -> JSONObject()
            .put("type", "solar.center")
        RemoteCommand.SolarFinishTrial -> JSONObject()
            .put("type", "solar.trial.finish")
        RemoteCommand.SolarPrepareManualTrial -> JSONObject()
            .put("type", "solar.manual.prepare")
        RemoteCommand.SolarLeaveManualPreparation -> JSONObject()
            .put("type", "solar.manual.leave")
        is RemoteCommand.SolarHoldManualMove -> JSONObject()
            .put("type", "solar.manual.hold")
            .put("direction", command.direction)
            .put("token", command.token)
            .put("manual", command.manual)
        is RemoteCommand.SolarReleaseManualMove -> JSONObject()
            .put("type", "solar.manual.release")
            .put("token", command.token)
        RemoteCommand.SolarStartManualRecording -> JSONObject()
            .put("type", "solar.manual.record")
        RemoteCommand.SolarFinishManualTrial -> JSONObject()
            .put("type", "solar.manual.finish")
        is RemoteCommand.SolarStartReciprocating -> JSONObject()
            .put("type", "solar.reciprocating.start")
            .put("count", command.count)
            .put("deleteSerAfterReconstruction", command.deleteSerAfterReconstruction)
        is RemoteCommand.SolarReconstruct -> JSONObject()
            .put("type", "solar.reconstruct")
            .put("fileId", command.fileId)
            .put("settings", JSONObject(command.settingsJson))
            .apply {
                command.flatFileId?.let { put("flatFileId", it) }
            }
        is RemoteCommand.SolarHistory -> JSONObject()
            .put("type", "solar.history")
            .put("operation", command.operation)
            .put("ids", JSONArray(command.ids))
        RemoteCommand.SolarCancel -> JSONObject()
            .put("type", "solar.cancel")
        RemoteCommand.SolarCancelHardware -> JSONObject()
            .put("type", "solar.cancelHardware")
        RemoteCommand.ScanGuideCameras -> JSONObject()
            .put("type", "guide.camera.scan")
        is RemoteCommand.ConnectGuideCamera -> JSONObject()
            .put("type", "guide.camera.connect")
            .put("serialNumber", command.serialNumber)
        RemoteCommand.DisconnectGuideCamera -> JSONObject()
            .put("type", "guide.camera.disconnect")
        RemoteCommand.ScanAccessories -> JSONObject()
            .put("type", "accessory.scan")
        is RemoteCommand.ConnectAccessory -> JSONObject()
            .put("type", "accessory.connect")
            .put("destination", command.destination)
            .put("usbDeviceId", command.usbDeviceId)
            .put("name", command.name ?: JSONObject.NULL)
        is RemoteCommand.DisconnectAccessory -> JSONObject()
            .put("type", "accessory.disconnect")
            .put("destination", command.destination)
        RemoteCommand.ConnectMount -> JSONObject()
            .put("type", "mount.connect")
        RemoteCommand.DisconnectMount -> JSONObject()
            .put("type", "mount.disconnect")
        RemoteCommand.CancelMountConnection -> JSONObject()
            .put("type", "mount.cancel")
        is RemoteCommand.SetMountHost -> JSONObject()
            .put("type", "mount.host.set")
            .put("host", command.host)
        is RemoteCommand.SetMountPort -> JSONObject()
            .put("type", "mount.port.set")
            .put("port", command.port)
        is RemoteCommand.SetMountAccessMode -> JSONObject()
            .put("type", "mount.accessMode.set")
            .put("mode", command.mode)
        is RemoteCommand.SetSynScanHost -> JSONObject()
            .put("type", "mount.synScanHost.set")
            .put("host", command.host)
        is RemoteCommand.SetSynScanPort -> JSONObject()
            .put("type", "mount.synScanPort.set")
            .put("port", command.port)
        is RemoteCommand.SetSkyWatcherMountMode -> JSONObject()
            .put("type", "mount.skyWatcherMode.set")
            .put("mode", command.mode)
        is RemoteCommand.SetMountTransport -> JSONObject()
            .put("type", "mount.transport.set")
            .put("transport", command.transport)
        is RemoteCommand.SetMountProtocol -> JSONObject()
            .put("type", "mount.protocol.set")
            .put("protocol", command.protocol)
        is RemoteCommand.SetMountUsbDevice -> JSONObject()
            .put("type", "mount.usbDevice.set")
            .put("deviceId", command.deviceId)
        is RemoteCommand.SetMountBaudRate -> JSONObject()
            .put("type", "mount.baudRate.set")
            .put("baudRate", command.baudRate)
        is RemoteCommand.SetMountBluetoothDevice -> JSONObject()
            .put("type", "mount.bluetoothAddress.set")
            .put("address", command.address)
        RemoteCommand.ScanMountUsbDevices -> JSONObject()
            .put("type", "mount.usb.scan")
        RemoteCommand.ScanMountBluetoothDevices -> JSONObject()
            .put("type", "mount.bluetooth.scan")
        RemoteCommand.ReadMountCoordinates -> JSONObject()
            .put("type", "mount.coordinates.read")
        RemoteCommand.ReadMountTime -> JSONObject()
            .put("type", "mount.time.read")
        RemoteCommand.SyncMountTime -> JSONObject()
            .put("type", "mount.time.sync")
        is RemoteCommand.MoveMountRaBy -> JSONObject()
            .put("type", "mount.ra.move")
            .put("distanceDeg", command.distanceDeg)
            .put("east", command.east)
            .put("rateDegPerSec", command.rateDegPerSec)
        RemoteCommand.StopMountRaMove -> JSONObject()
            .put("type", "mount.ra.stop")
        RemoteCommand.EnsureMountTracking -> JSONObject()
            .put("type", "mount.tracking.ensure")
        is RemoteCommand.SolveAuxiliary -> JSONObject(RemoteCommands.solveAuxiliary(command.revision).toString())
        is RemoteCommand.PushAuxiliary -> JSONObject(RemoteCommands.pushAuxiliary(
            command.revision, command.raHours, command.decDegrees, command.frame,
            command.solarBody?.name, command.tracking
        ).toString())
        is RemoteCommand.StartAuxiliaryCenter -> JSONObject(RemoteCommands.startAuxiliaryCenter(
            command.revision, command.name, command.raHours, command.decDegrees, command.frame, command.solarBody?.name,
            command.secondaryOnly, command.toleranceArcmin, command.handoff
        ).toString())
        is RemoteCommand.StartPrecisionGoto -> JSONObject(RemoteCommands.startPrecisionGoto(
            command.name, command.raHours, command.decDegrees, command.frame, command.toleranceArcmin, command.settings
        ).toString())
        is RemoteCommand.CaptureTempFitsForPlateSolve -> JSONObject()
            .put("type", "camera.solveFits.capture")
            .put("exposureUs", command.exposureUs?.toDouble() ?: JSONObject.NULL)
            .put("gain", command.gain?.toDouble() ?: JSONObject.NULL)
            .put("focalLengthMm", command.focalLengthMm?.toDouble() ?: JSONObject.NULL)
            .put("preferFullFrame", command.preferFullFrame)
            .put("restoreQhySettings", command.restoreQhySettings)
        is RemoteCommand.CancelPolar -> JSONObject().put("type", "polar.cancel").put("sequence", command.sequence)
        is RemoteCommand.PolarWorkflow -> JSONObject().put("type", "polar.workflow")
            .put("reference", command.reference).put("continuous", command.continuous)
            .put("toleranceArcMin", command.toleranceArcMin).put("exposureUs", command.exposureUs.toDouble())
            .put("focalLengthMm", command.focalLengthMm.toDouble()).put("pixelSizeUm", command.pixelSizeUm.toDouble())
            .apply {
                command.measure?.let {
                    put("latitudeDeg", it.latitudeDeg).put("longitudeDeg", it.longitudeDeg)
                    put("distanceDeg", it.distanceDeg).put("east", it.east).put("rateDegPerSec", it.rateDegPerSec)
                }
            }
        is RemoteCommand.CalculatePolarAxis -> JSONObject()
            .put("type", "polar.axis")
            .put("first", command.first).put("second", command.second).put("third", command.third)
            .put("latitudeDeg", command.latitudeDeg).put("longitudeDeg", command.longitudeDeg)
        is RemoteCommand.CapturePolarSolve -> JSONObject()
            .put("type", "polar.captureSolve")
            .put("exposureUs", command.exposureUs?.toDouble() ?: JSONObject.NULL)
            .put("focalLengthMm", command.focalLengthMm.toDouble())
            .put("pixelSizeUm", command.pixelSizeUm.toDouble())
            .put("searchRadiusDeg", command.searchRadiusDeg)
            .put("blindFallback", command.blindFallback)
            .put("useMountHint", command.useMountHint)
            .put("preferFullFrame", command.preferFullFrame)
            .put("restoreQhySettings", command.restoreQhySettings)
        is RemoteCommand.PlateSolveHostFile -> JSONObject()
            .put("type", "plateSolve.file")
            .put("fileId", command.fileId)
            .put("focalLengthMm", command.focalLengthMm?.toDouble() ?: JSONObject.NULL)
            .put("pixelSizeUm", command.pixelSizeUm?.toDouble() ?: JSONObject.NULL)
            .put("useMountHint", command.useMountHint)
            .put("searchRadiusDeg", command.searchRadiusDeg)
            .put("blindFallback", command.blindFallback)
        is RemoteCommand.CaptureAndSolveCurrentFrame -> JSONObject()
            .put("type", "camera.solveCurrent")
            .put("exposureUs", command.exposureUs?.toDouble() ?: JSONObject.NULL)
            .put("gain", command.gain?.toDouble() ?: JSONObject.NULL)
            .put("focalLengthMm", command.focalLengthMm?.toDouble() ?: JSONObject.NULL)
            .put("pixelSizeUm", command.pixelSizeUm?.toDouble() ?: JSONObject.NULL)
            .put("useMountHint", command.useMountHint)
            .put("searchRadiusDeg", command.searchRadiusDeg)
            .put("blindFallback", command.blindFallback)
            .put("preferFullFrame", command.preferFullFrame)
            .put("restoreQhySettings", command.restoreQhySettings)
        is RemoteCommand.SetAutoExposureMode -> JSONObject()
            .put("type", "camera.autoExposure.set")
            .put("mode", command.mode)
        is RemoteCommand.SetAwbMode -> JSONObject()
            .put("type", "camera.awb.set")
            .put("mode", command.mode)
        is RemoteCommand.SetCameraCfa -> JSONObject()
            .put("type", "camera.cfa.set")
            .put("mode", command.mode)
            .put("resetLiveStack", command.resetLiveStack)
        RemoteCommand.RecommendSolarRoi -> JSONObject()
            .put("type", "solarRoi.recommend")
        RemoteCommand.StartRecording -> JSONObject()
            .put("type", "camera.recording.start")
        RemoteCommand.StopRecording -> JSONObject()
            .put("type", "camera.recording.stop")
        is RemoteCommand.SetRecordFormat -> JSONObject()
            .put("type", "camera.recordFormat.set")
            .put("format", command.format)
        is RemoteCommand.SetRecordLimit -> JSONObject()
            .put("type", "camera.recordLimit.set")
            .put("limitType", command.type)
            .put("value", command.value)
        is RemoteCommand.DeleteRemoteFile -> JSONObject()
            .put("type", "file.delete")
            .put("fileId", command.fileId)
        is RemoteCommand.RestoreRemoteFile -> JSONObject()
            .put("type", "file.restore")
            .put("fileId", command.fileId)
        is RemoteCommand.DeleteRemoteTrashFile -> JSONObject()
            .put("type", "file.trash.delete")
            .put("fileId", command.fileId)
        is RemoteCommand.RenameRemoteFile -> JSONObject()
            .put("type", "file.rename")
            .put("fileId", command.fileId)
            .put("stem", command.stem)
        is RemoteCommand.StartAutofocus -> JSONObject()
            .put("type", "focuser.autofocus.start")
            .put("exposureSeconds", command.exposureSeconds)
            .put("stepSize", command.stepSize)
            .put("offsetSteps", command.offsetSteps)
            .put("framesPerPosition", command.framesPerPosition)
            .apply { if (command.recordField) put("recordField", true) }
        RemoteCommand.StopAutofocus -> JSONObject()
            .put("type", "focuser.autofocus.stop")
        is RemoteCommand.ConfigurePlanetTracking -> JSONObject()
            .put("type", "planetTracking.configure")
            .put("mode", command.mode)
            .put("fraction", command.fraction)
            .put("detectionIntervalMs", command.detectionIntervalMs)
        RemoteCommand.ArmPlanetTracking -> JSONObject()
            .put("type", "planetTracking.arm")
        RemoteCommand.SetFocuserZero -> JSONObject()
            .put("type", "focuser.zero")
        is RemoteCommand.SetFocuserDirection -> JSONObject()
            .put("type", "focuser.direction.set")
            .put("direction", command.direction)
        is RemoteCommand.SetFocuserFineStep -> JSONObject()
            .put("type", "focuser.fineStep.set")
            .put("step", command.step)
        is RemoteCommand.SetFocuserCoarseStep -> JSONObject()
            .put("type", "focuser.coarseStep.set")
            .put("step", command.step)
        is RemoteCommand.SetFocuserMaxStep -> JSONObject()
            .put("type", "focuser.maxStep.set")
            .put("step", command.step)
        is RemoteCommand.SetFocuserBacklash -> JSONObject()
            .put("type", "focuser.backlash.set")
            .put("steps", command.steps)
            .put("direction", command.direction)
        RemoteCommand.ContinueLiveStack -> JSONObject()
            .put("type", "stack.continue")
        RemoteCommand.ResetLiveStack -> JSONObject()
            .put("type", "stack.reset")
        is RemoteCommand.SaveCameraDefaults -> JSONObject()
            .put("type", "device.cameraDefaults.save")
            .put("readoutMode", command.readoutMode ?: JSONObject.NULL)
            .put("nativeReadoutModeId", command.nativeReadoutModeId ?: JSONObject.NULL)
            .put("gain", command.gain?.toDouble() ?: JSONObject.NULL)
            .put("offset", command.offset?.toDouble() ?: JSONObject.NULL)
            .put("pixelFormat", command.pixelFormat ?: JSONObject.NULL)
            .put("includeOverscan", command.includeOverscan)
        is RemoteCommand.SaveFocuserDefaults -> JSONObject()
            .put("type", "device.focuserDefaults.save")
            .put("fineStep", command.fineStep)
            .put("coarseStep", command.coarseStep)
            .put("maxStep", command.maxStep ?: JSONObject.NULL)
            .put("direction", command.direction)
            .put("backlashSteps", command.backlashSteps)
            .put("backlashDirection", command.backlashDirection)
        is RemoteCommand.SaveCoverDefaults -> JSONObject()
            .put("type", "device.coverDefaults.save")
            .put("openAngle", command.openAngle)
            .put("closedAngle", command.closedAngle)
            .put("workingAngle", command.workingAngle)
            .put("brightness", command.brightness ?: JSONObject.NULL)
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

    private fun parseGuideAlgorithm(value: String, allowPredictive: Boolean = true): String {
        val normalized = value.trim().uppercase()
        val algorithm = GuideAlgorithm.entries.firstOrNull { it.name == normalized }
        if (algorithm == null || (!allowPredictive && algorithm == GuideAlgorithm.PREDICTIVE_RA)) {
            throw RemoteCommandException("unsupported guide algorithm")
        }
        return algorithm.name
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

    private fun parseSequenceConfiguration(root: JSONObject, type: String): RemoteCommand.ConfigureSequence {
        val centerOnly = root.opt("fullDraft") == true && root.opt("centerBefore") == true &&
            root.optJSONArray("rows")?.length() == 0 && !root.has("exposureSeconds") &&
            !root.has("gain") && !root.has("count")
        if (root.optBoolean("fullDraft") && !centerOnly && root.optJSONArray("rows")?.optJSONObject(0) == null) {
            throw RemoteCommandException("full draft requires exposure rows or explicit centering")
        }
        return RemoteCommand.ConfigureSequence(
            title = root.requireString("title", 1, 80),
            raHours = root.requireDouble("raHours", 0.0, 24.0),
            decDegrees = root.requireDouble("decDegrees", -90.0, 90.0),
            exposureSeconds = if (centerOnly) 0.0 else root.requireDouble("exposureSeconds", 0.001, 86_400.0),
            gain = if (centerOnly) -1 else root.requireInt("gain", -1, 10_000),
            count = if (centerOnly) 0 else root.requireInt("count", 1, 10_000),
            rows = parseSequenceRows(root.optJSONArray("rows")),
            positionAngleDeg = root.requireOptionalDouble("positionAngleDeg", -360.0, 360.0) ?: 0.0,
            coolToC = root.requireOptionalDouble("coolToC", -273.15, 1_000.0),
            slewBefore = root.optBoolean("slewBefore", false),
            centerBefore = root.optBoolean("centerBefore", false),
            centerPolicy = if (!root.has("centerPolicy")) null else
                SequenceCenterPolicy.parse(root.requireString("centerPolicy", 1, 80))
                    ?: throw RemoteCommandException("invalid sequence center policy"),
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
            respectSiteHorizon = root.optBoolean("respectSiteHorizon", false),
            targets = parseSequenceTargets(root.optJSONArray("targets")),
            fullDraft = root.optBoolean("fullDraft", false),
            expectedRevision = root.requireOptionalInt("expectedRevision", 1, Int.MAX_VALUE)
        ).also {
            val explicit = it.centerPolicy != null && it.centerPolicy != SequenceCenterPolicy.LEGACY
            if (explicit != (type == SequenceCenterPolicy.CONFIGURE)) {
                throw RemoteCommandException("sequence center command and policy do not match")
            }
        }
    }

    private fun parseMainCenterSettings(root: JSONObject): MainCenterSettings {
        val input = root.optJSONObject("settings") ?: throw RemoteCommandException("invalid settings")
        require(input.keys().asSequence().all { it in setOf(
            "exposureUs", "searchRadius", "gain", "focal", "blindFallback"
        ) }) { "unexpected precision GOTO settings" }
        return MainCenterSettings(
            exposureUs = input.requireFloat("exposureUs", 1f, 86_400_000_000f),
            searchRadius = input.requireFloat("searchRadius", .1f, 180f),
            gain = input.requireOptionalFloat("gain", -10_000f, 10_000f),
            focal = input.requireFloat("focal", Float.MIN_VALUE, 1_000_000f),
            blindFallback = input.opt("blindFallback") as? Boolean
                ?: throw RemoteCommandException("invalid blindFallback")
        )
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
                mosaicCenterDecDeg = target.requireOptionalDouble("mosaicCenterDecDeg", -90.0, 90.0),
                rows = parseSequenceRows(target.optJSONArray("rows")),
                loopExposures = target.optBoolean("loopExposures", false),
                loopCount = (target.requireOptionalInt("loopCount", 1, 10_000) ?: 1)
            )
        }
    }

    private fun JSONObject.requireAuxiliaryKeys(vararg fields: String) {
        val allowed = setOf("type", "commandId", "revision", *fields)
        require(keys().asSequence().all { it in allowed }) { "unexpected auxiliary options" }
    }

    private fun JSONObject.auxiliaryRevision(): String =
        (opt("revision") as? String)?.takeIf { it.isNotBlank() && it.length <= 96 }
            ?: throw RemoteCommandException("invalid pointing revision")

    private fun JSONObject.strictBoolean(key: String): Boolean =
        opt(key) as? Boolean ?: throw RemoteCommandException("boolean required")

    private fun JSONObject.auxiliaryFrame(): String =
        requireString("frame").also { require(it == "J2000" || it == "JNOW") { "unsupported coordinate frame" } }

    private fun JSONObject.auxiliaryBody(): PushSolarBody? = if (!has("solarBody")) null else
        PushSolarBody.fromId(requireString("solarBody")) ?: throw RemoteCommandException("unknown moving target")

    private fun JSONObject.requireString(key: String, min: Int = 1, max: Int = 128): String {
        val value = optString(key)
        if (value.length !in min..max) throw RemoteCommandException("$key is invalid")
        return value
    }

    private fun JSONObject.requireEditableString(key: String, max: Int): String {
        if (!has(key)) throw RemoteCommandException("$key is required")
        val value = optString(key)
        if (value.length > max) throw RemoteCommandException("$key is too long")
        return value
    }

    private fun JSONObject.requireFileId(key: String): String {
        val value = requireString(key, 1, 80)
        if (!FILE_ID_PATTERN.matches(value)) throw RemoteCommandException("$key is invalid")
        return value
    }

    private fun JSONObject.requireOptionalFileId(key: String): String? =
        if (!has(key) || isNull(key)) null else requireFileId(key)

    private fun JSONObject.requireDigits(key: String, maxLength: Int): String {
        val value = requireEditableString(key, maxLength)
        if (value.any { !it.isDigit() }) throw RemoteCommandException("$key must contain digits")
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

    private fun JSONObject.requireOptionalFloat(key: String, min: Float, max: Float): Float? =
        if (has(key) && !isNull(key)) requireFloat(key, min, max) else null

    private fun JSONObject.requireOptionalBoolean(key: String, default: Boolean): Boolean =
        if (has(key) && !isNull(key)) requireBoolean(key) else default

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
    private val ACCESSORY_DESTINATIONS = setOf("FILTER", "FOCUSER", "COVER", "ROTATOR", "POWER")
    private val AUTO_EXPOSURE_MODES = setOf("OFF", "CONTINUOUS", "SINGLE_SHOT")
    private val AWB_MODES = setOf("OFF", "ONCE", "CONTINUOUS")
    private val CFA_INTERPRETATIONS = setOf("AUTO", "MONO", "RGGB", "BGGR", "GRBG", "GBRG")
    private val RECORD_FORMATS = setOf("SER", "PSER", "MP4", "FITS")
    private val SOLAR_SLIT_MODES = setOf("OFF", "MONITOR", "AUTO")
    private val SOLAR_TRIAL_DIRECTIONS = setOf("WEST", "EAST")
    private val SOLAR_MOVE_DIRECTIONS = setOf("WEST", "EAST", "NORTH", "SOUTH")
    private val SEQUENCE_TEMPLATE_KINDS = setOf("sequence", "set", "target")
    private val RECORD_LIMIT_TYPES = setOf("NONE", "FRAMES", "TIME")
    private val MOUNT_TRANSPORTS = setOf("TCP", "USB_SERIAL", "BLUETOOTH", "SYNSCAN_WIFI")
    private val MOUNT_PROTOCOLS = setOf("AUTO", "LX200_ONSTEP", "IOPTRON", "SKYWATCHER")
    private val PLANET_TRACKING_MODES = setOf("OFF", "SOFTWARE", "CONTINUOUS")
    private val STACK_TARGETS = setOf("DEEP_SKY", "PLANETARY")
    private val FILE_ID_PATTERN = Regex("[A-Za-z0-9_-]{1,80}")

    private fun parseSequenceTemplateKind(value: String): String {
        val kind = value.trim().lowercase()
        if (kind !in SEQUENCE_TEMPLATE_KINDS) {
            throw RemoteCommandException("unsupported sequence template kind")
        }
        return kind
    }

    private fun parseSequenceTemplateName(value: String): String {
        val name = value.trim()
        if (name.isEmpty()) throw RemoteCommandException("sequence template name is invalid")
        return name
    }

    private fun parseAccessoryDestination(value: String): String {
        val normalized = value.trim().uppercase()
        if (normalized !in ACCESSORY_DESTINATIONS) {
            throw RemoteCommandException("unsupported accessory destination")
        }
        return normalized
    }
}
