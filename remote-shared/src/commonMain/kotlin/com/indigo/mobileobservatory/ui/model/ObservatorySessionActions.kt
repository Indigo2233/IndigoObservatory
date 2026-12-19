package com.indigo.mobileobservatory.ui.model

import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountMotionState
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.stacking.CalibrationType
import com.indigo.mobileobservatory.ui.components.RecordLimit

interface ObservatoryControlActions {
    fun claimControl(takeover: Boolean) {}
    fun releaseControl() {}
    fun reconnect() {}
    fun disconnect() {}
    fun stopAll() {}
    fun dismissFeedback() {}
}

interface ObservatoryCaptureActions {
    fun setExposure(us: Float) {}
    fun setGain(value: Float) {}
    fun setOffset(value: Float) {}
    fun setBinning(value: Int) {}
    fun setPixelFormat(format: String) {}
    fun setReadoutMode(mode: String) {}
    fun setUsbBandwidth(value: Int) {}
    fun setPreviewPaused(paused: Boolean) {}
    fun setAutoStretch(enabled: Boolean) {}
    fun setLp750(enabled: Boolean) {}
    fun setLongExposure(enabled: Boolean) {}
    fun setAutoExposureMode(mode: String) {}
    fun setAwbMode(mode: String) {}
    fun setCameraCfa(mode: String, resetLiveStack: Boolean) {}
    fun setCooler(on: Boolean) {}
    fun setTargetTemperature(tenths: Int) {}
    fun startCoolDown(targetTenths: Int, minutes: Int) {}
    fun startWarmUp(minutes: Int) {}
    fun stopCoolingRamp() {}
    fun setTargetName(name: String?) {}
    fun setCalibrationType(type: CalibrationType?) {}
    fun setCaptureFormat(format: String) {}
    fun setRecordFormat(format: String) {}
    fun setRecordLimit(limit: RecordLimit) {}
    fun capture() {}
    fun startRecording() {}
    fun stopRecording() {}
    fun continueAfterRecordLimit() {}
    fun setRoi(roi: ObservatoryRoiUi) {}
    fun resetRoi() {}
    fun applyRoi() {}
    fun chooseCaptureTarget() {}
    fun openMedia() {}
    fun findWithScope() {}
    fun openPreparation() {}
    fun openPlateSolve() {}
    fun openSolarScan() {}
}

interface ObservatoryMountActions {
    fun connectMount() {}
    fun disconnectMount() {}
    fun scanMount() {}
    fun goto(name: String, raHours: Double, decDegrees: Double, frame: String) {}
    fun sync(name: String, raHours: Double, decDegrees: Double, frame: String) {}
    fun startPrecisionGoto(
        name: String,
        raHours: Double,
        decDegrees: Double,
        frame: String,
        toleranceArcmin: Double
    ) {}
    fun setTracking(enabled: Boolean) {}
    fun setTrackingRate(rate: String) {}
    fun setSlewRate(rate: String) {}
    fun goHome() {}
    fun stopMountMotion() {}
    fun startManualMove(direction: String) {}
    fun stopManualMove() {}
    fun readMountCoordinates() {}
    fun readMountSite() {}
    fun readMountTime() {}
    fun syncMountTime() {}
    fun selectTarget(target: ObservatoryTargetUi) {}
    fun clearTarget() {}
    fun setTargetQuery(query: String) {}
}

interface ObservatoryGuideActions {
    fun connectGuideCamera(serialNumber: String) {}
    fun disconnectGuideCamera() {}
    fun scanGuideCamera() {}
    fun startGuiding() {}
    fun stopGuiding() {}
    fun startCalibration() {}
    fun clearCalibration() {}
    fun autoSelectStar() {}
    fun selectStar(x: Double, y: Double) {}
    fun setExposure(us: Float) {}
    fun setGain(value: Float) {}
    fun setPixelFormat(format: String) {}
    fun setReadoutMode(mode: String) {}
    fun setMultiStar(enabled: Boolean) {}
    fun setCalibrationSteps(value: Int) {}
    fun setCalibrationDistance(value: Double) {}
    fun setCalibrationPulseMs(value: Int) {}
    fun setAlgorithm(algorithm: String) {}
    fun setDecAlgorithm(algorithm: String) {}
    fun setRaAggressiveness(value: Double) {}
    fun setDecAggressiveness(value: Double) {}
    fun setMinMovePx(value: Double) {}
    fun setDecMinMovePx(value: Double) {}
    fun setReverseRa(enabled: Boolean) {}
    fun setReverseDec(enabled: Boolean) {}
}

interface ObservatoryTaskActions {
    fun startSequence() {}
    fun pauseSequence() {}
    fun resumeSequence() {}
    fun stopSequence() {}
    fun skipSequence() {}
    fun skipSequenceToEnd() {}
    fun configureSequence(
        title: String,
        raHours: Double,
        decDegrees: Double,
        exposureSeconds: Double,
        gain: Int,
        count: Int,
        slewBefore: Boolean,
        centerBefore: Boolean,
        guideBefore: Boolean,
        autofocusBefore: Boolean
    ) {}
    fun loadSequenceTemplate(kind: String, name: String) {}
    fun openSequenceEditor() {}
    fun startLiveStack() {}
    fun pauseLiveStack() {}
    fun resetLiveStack() {}
    fun setLiveStackTarget(target: String) {}
    fun openLiveStack() {}
    fun openPostStack() {}
    fun captureAndSolveCurrentFrame(
        focalLengthMm: Double? = null,
        pixelSizeUm: Double? = null,
        fovHeightDeg: Double? = null,
        fovWidthDeg: Double? = null,
        blindFallback: Boolean = false,
        searchRadiusDeg: Double? = null
    ) {}
    fun solveHostFile(
        fileId: String,
        focalLengthMm: Double? = null,
        pixelSizeUm: Double? = null,
        fovHeightDeg: Double? = null,
        fovWidthDeg: Double? = null,
        blindFallback: Boolean = false,
        searchRadiusDeg: Double? = null
    ) {}
    fun capturePolarSolve(focalLengthMm: Double, pixelSizeUm: Double) {}
    fun openPolarSolve() {}
    fun openPlateSolve() {}
    fun openGuide() {}
    fun openSequence() {}
    fun openSolarScan() {}
    fun solarSetSlitMode(mode: String) {}
    fun solarStartTrial(direction: String) {}
    fun solarCenter() {}
    fun solarCancel() {}
    fun solarCancelHardware() {}
    fun solarPrepareManualTrial() {}
    fun solarLeaveManualPreparation() {}
    fun solarStartManualRecording() {}
    fun solarFinishManualTrial() {}
    fun solarStartReciprocating(count: Int) {}
    fun solarStartManualMove(direction: String) {}
    fun solarStopManualMove() {}
    fun addToSequence(target: ObservatoryTargetUi) {}
}

interface ObservatoryEquipmentActions {
    fun scanEquipment() {}
    fun startSimulatedCamera() {}
    fun stopSimulatedCamera() {}
    fun connectDevice(deviceKey: String, candidate: ObservatoryDeviceCandidate? = null) {}
    fun disconnectDevice(deviceKey: String) {}
    fun setFilterWheelPosition(index: Int) {}
    fun resetFilterWheel() {}
    fun setFilterWheelBidirectional(enabled: Boolean) {}
    fun setFilterWheelSlotName(index: Int, name: String) {}
    fun setFilterWheelSlotCount(count: Int) {}
    fun configureFilterWheel(count: Int, bidirectional: Boolean, slotNames: List<String>) {}
    fun moveFocuserRelative(steps: Int) {}
    fun moveFocuserAbsolute(position: Int) {}
    fun stopFocuser() {}
    fun openCover() {}
    fun closeCover() {}
    fun haltCover() {}
    fun setCalibratorBrightness(value: Int) {}
    fun turnOffCalibrator() {}
    fun moveRotatorTo(angleDegrees: Double) {}
    fun moveRotatorRelative(deltaDegrees: Double) {}
    fun haltRotator() {}
    fun homeRotator() {}
    fun zeroRotator() {}
    fun setRotatorReversed(enabled: Boolean) {}
    fun setRotatorHold(enabled: Boolean) {}
    fun setPowerDcOutput(index: Int, enabled: Boolean) {}
    fun setPowerUsbOutput(index: Int, enabled: Boolean) {}
    fun setPowerUsbMaster(enabled: Boolean) {}
    fun setPowerDewEnabled(index: Int, enabled: Boolean) {}
    fun setPowerDewMode(index: Int, mode: String) {}
    fun setPowerDewPower(index: Int, value: Int) {}
}

interface ObservatoryMediaActions {
    fun load(category: ObservatoryMediaCategory, query: String) {}
    fun selectCategory(category: ObservatoryMediaCategory) {}
    fun setQuery(query: String) {}
    fun refresh() {}
    fun refreshTrash() {}
    fun openItem(item: ObservatoryMediaItem) {}
    fun preview(item: ObservatoryMediaItem) {}
    fun importMedia() {}
    fun cancelImport() {}
    fun rename(item: ObservatoryMediaItem, stem: String) {}
    fun moveToTrash(item: ObservatoryMediaItem) {}
    fun restoreFromTrash(item: ObservatoryMediaItem) {}
    fun deleteFromTrash(item: ObservatoryMediaItem) {}
    fun download(item: ObservatoryMediaItem) {}
    fun share(item: ObservatoryMediaItem) {}
    fun edit(item: ObservatoryMediaItem) {}
    fun plateSolve(item: ObservatoryMediaItem) {}
    fun postStack(item: ObservatoryMediaItem) {}
    fun solarReconstruct(item: ObservatoryMediaItem) {}
    fun openCamera() {}
    fun goBack() {}
    fun closeViewer() {}
}

interface ObservatoryNavigationActions {
    fun openStarMap() {}
    fun openCapture() {}
    fun openMedia() {}
    fun openEquipment() {}
    fun openTools() {}
    fun openTargetLibrary() {}
    fun openPreparation() {}
    fun openPointingCalibration() {}
    fun openPlateSolve() {}
    fun openPlateSolveFile(fileId: String, name: String) {}
    fun openPolarSolve() {}
    fun openGuide() {}
    fun openSequence() {}
    fun openLiveStack() {}
    fun openPostStack() {}
    fun openSolarScan() {}
    fun openMediaItem(item: ObservatoryMediaItem) {}
    fun closePage() {}
}

data class ObservatoryActions(
    val control: ObservatoryControlActions = NoopControlActions,
    val capture: ObservatoryCaptureActions = NoopCaptureActions,
    val mount: ObservatoryMountActions = NoopMountActions,
    val guide: ObservatoryGuideActions = NoopGuideActions,
    val tasks: ObservatoryTaskActions = NoopTaskActions,
    val equipment: ObservatoryEquipmentActions = NoopEquipmentActions,
    val media: ObservatoryMediaActions = NoopMediaActions,
    val navigation: ObservatoryNavigationActions = NoopNavigationActions
)

object NoopControlActions : ObservatoryControlActions
object NoopCaptureActions : ObservatoryCaptureActions
object NoopMountActions : ObservatoryMountActions
object NoopGuideActions : ObservatoryGuideActions
object NoopTaskActions : ObservatoryTaskActions
object NoopEquipmentActions : ObservatoryEquipmentActions
object NoopMediaActions : ObservatoryMediaActions
object NoopNavigationActions : ObservatoryNavigationActions

fun ObservatoryMountUi.toMountMotionState(): MountMotionState {
    val type = when {
        precisionGotoActive -> MountMotionType.GOTO
        motion.contains("home", ignoreCase = true) -> MountMotionType.HOME
        motion.contains("manual", ignoreCase = true) -> MountMotionType.MANUAL
        motion.contains("solar", ignoreCase = true) -> MountMotionType.SOLAR_SWEEP
        motion.contains("planet", ignoreCase = true) -> MountMotionType.PLANET_TRACKING
        moving || motion.contains("goto", ignoreCase = true) -> MountMotionType.GOTO
        else -> MountMotionType.IDLE
    }
    val direction = runCatching { MountDirection.valueOf(manualDirection.orEmpty().uppercase()) }.getOrNull()
    return MountMotionState(
        type = type,
        label = motionLabel,
        isStopping = state.contains("stop", ignoreCase = true),
        slewing = moving && type == MountMotionType.GOTO,
        holdStop = precisionGotoActive,
        manualDirection = direction
    )
}

