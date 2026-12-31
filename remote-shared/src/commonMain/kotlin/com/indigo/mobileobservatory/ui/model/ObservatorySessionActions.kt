package com.indigo.mobileobservatory.ui.model

import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountMotionState
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.stacking.CalibrationType
import com.indigo.mobileobservatory.solar.SolarHistoryAction
import com.indigo.mobileobservatory.solar.SolarProductFileUi
import com.indigo.mobileobservatory.solar.SolarReconstructionSettings
import com.indigo.mobileobservatory.solar.SolarRunUi
import com.indigo.mobileobservatory.ui.components.RecordLimit
import com.indigo.mobileobservatory.ui.screens.SequenceCaptureHistorySource

interface ObservatoryControlActions {
    fun claimControl(takeover: Boolean) {}
    fun releaseControl() {}
    fun reconnect() {}
    fun disconnect() {}
    fun stopAll() {}
    fun dismissFeedback() {}
}

interface ObservatoryCaptureActions : ObservatoryCapturePreviewActions {
    fun configurePlanetTracking(mode: String, fraction: Double, intervalMs: Int) {}
    fun armPlanetTracking() {}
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
    fun openCfaSettings(): Boolean = false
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
    fun cancelMountConnection() {}
    fun setMountReadOnly(readOnly: Boolean) {}
    fun setMountTransport(transport: String) {}
    fun setMountProtocol(protocol: String) {}
    fun editMountEndpoint(edit: MountEndpointEdit) {}
    fun setSkyWatcherMode(mode: String) {}
    fun setMountUsbDevice(deviceId: Int) {}
    fun setMountBluetoothDevice(address: String) {}
    fun scanMountBluetooth() {}
    fun openMountPermissionSettings() {}
    fun leaveMountSetup() {}
    fun disconnectMount() {}
    fun scanMount() {}
    fun goto(name: String, raHours: Double, decDegrees: Double, frame: String) {}
    fun sync(name: String, raHours: Double, decDegrees: Double, frame: String) {}
    fun startAuxiliaryCenter(
        source: AuxiliaryPointingUi, target: ObservatoryTargetUi, secondaryOnly: Boolean, toleranceArcmin: Double?
    ): Boolean = false
    fun startPrecisionGoto(
        name: String,
        raHours: Double,
        decDegrees: Double,
        frame: String,
        toleranceArcmin: Double,
        settings: com.indigo.mobileobservatory.ui.screens.MainCenterSettings? = null
    ) {}
    fun setTracking(enabled: Boolean) {}
    fun setTrackingRate(rate: String) {}
    fun setSlewRate(rate: String) {}
    fun goHome() {}
    fun setHomeHere() {}
    fun stopMountMotion() {}
    fun startManualMove(direction: String) {}
    fun stopManualMove() {}
    fun stopManualMove(direction: String) = stopManualMove()
    fun readMountCoordinates() {}
    fun readMountSite() {}
    suspend fun syncPhoneSite() {}
    fun setMountSite(latitudeDeg: Double, longitudeDeg: Double) {}
    fun readMountTime() {}
    fun syncMountTime() {}
    fun selectTarget(target: ObservatoryTargetUi) {}
    fun clearTarget() {}
    fun setTargetQuery(query: String) {}
}

interface ObservatoryGuideActions {
    fun setNativeReadoutMode(id: String) {}
    fun setGuideRateSidereal(value: Float) {}
    fun setBacklashEnabled(enabled: Boolean) {}
    fun setFocalLength(value: Float) {}
    fun setFilterParameters(dec: Boolean, parameters: com.indigo.mobileobservatory.guide.GuideFilterParameters) {}
    fun setExposureRunning(enabled: Boolean) {}
    fun connectGuideCamera(serialNumber: String) {}
    fun disconnectGuideCamera() {}
    fun scanGuideCamera() {}
    fun startGuiding() {}
    fun stopGuiding() {}
    fun startCalibration() {}
    fun clearHistory() {}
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
    fun startSequence(expectedRevision: Int? = null) {}
    fun pauseSequence() {}
    fun resumeSequence() {}
    fun stopSequence() {}
    fun skipSequence() {}
    fun skipSequenceToEnd() {}
    fun configureSequence(draft: com.indigo.mobileobservatory.sequence.SimpleSequenceDraft, expectedRevision: Int? = null) {}
    fun readSequencePointing(onRead: (Double, Double) -> Unit) {}
    fun readSequenceAltitude(raHours: Double, decDegrees: Double, onRead: (List<Double>) -> Unit) {}
    fun readSequenceDocument(revision: Int, onRead: (String) -> Unit) {}
    fun setSequenceMode(mode: String, revision: Int) {}
    fun writeSequenceDocument(json: String, revision: Int, onSaved: (Int) -> Unit) {}
    fun saveSequenceTemplate(kind: String, name: String, json: String, revision: Int, onSaved: (Int) -> Unit) {}
    fun importSequenceFile(name: String, json: String, revision: Int, onResult: (Int?, String?) -> Unit) {}
    fun readSequenceSnippet(kind: String, name: String, onRead: (String) -> Unit) {}
    fun loadSequenceTemplate(kind: String, name: String, applyRevision: Int? = null) {}
    fun deleteSequenceTemplate(kind: String, name: String, revision: Int, onResult: (Int?) -> Unit) {}
    fun renameSequenceTemplate(
        kind: String,
        name: String,
        newName: String,
        revision: Int,
        onResult: (Int?, String?) -> Unit
    ) {}
    fun openSequenceEditor() {}
    fun startLiveStack() {}
    fun pauseLiveStack() {}
    fun resetLiveStack() {}
    suspend fun stackRecordings(): ObservatoryMediaUi = ObservatoryMediaUi()
    fun editLiveStack(edit: com.indigo.mobileobservatory.stacking.LiveStackEdit) {}
    suspend fun changeStackRoi(edit: com.indigo.mobileobservatory.stacking.LiveStackEdit): Boolean = false
    suspend fun planStackRoi(edit: com.indigo.mobileobservatory.stacking.LiveStackEdit):
        com.indigo.mobileobservatory.stacking.StackRoiPlan? = null
    fun setLiveStackTarget(target: String, resetConfirmed: Boolean = false) {}
    fun openLiveStack() {}
    fun openPostStack() {}
    fun captureAndSolveCurrentFrame(
        focalLengthMm: Double? = null,
        pixelSizeUm: Double? = null,
        fovHeightDeg: Double? = null,
        fovWidthDeg: Double? = null,
        blindFallback: Boolean = false,
        searchRadiusDeg: Double? = null,
        useMountHint: Boolean = true
    ) {}
    fun captureAndSolveCurrentFrameForPushTo(
        focalLengthMm: Double? = null,
        pixelSizeUm: Double? = null,
        blindFallback: Boolean = false,
        searchRadiusDeg: Double? = null,
        useMountHint: Boolean = true,
        onStarted: (Long) -> Unit = {},
        onUnconfirmed: (String?) -> Unit = {}
    ) {
        captureAndSolveCurrentFrame(
            focalLengthMm = focalLengthMm,
            pixelSizeUm = pixelSizeUm,
            blindFallback = blindFallback,
            searchRadiusDeg = searchRadiusDeg,
            useMountHint = useMountHint
        )
    }
    fun solveAuxiliary(revision: String) {}
    fun solveHostFile(
        fileId: String,
        focalLengthMm: Double? = null,
        pixelSizeUm: Double? = null,
        fovHeightDeg: Double? = null,
        fovWidthDeg: Double? = null,
        blindFallback: Boolean = false,
        searchRadiusDeg: Double? = null,
        useMountHint: Boolean = true
    ) {}
    fun startPolarWorkflow(request: PolarWorkflowRequest) {}
    fun stopPolarWorkflow(displayedSequence: Long? = null) {}
    fun capturePolarSolve(
        focalLengthMm: Double, pixelSizeUm: Double,
        exposureUs: Double? = null, onAccepted: (Long) -> Unit = {}
    ) {}
    fun calculatePolarAxis(
        samples: List<Long>, latitude: Double, longitude: Double, onResult: (PolarAxisReading) -> Unit
    ) {}
    fun openPolarSolve() {}
    fun openPlateSolve() {}
    fun openGuide() {}
    fun openSequence() {}
    fun openSolarScan() {}
    fun solarSetSlitMode(mode: String) {}
    fun solarStartTrial(direction: String) {}
    fun solarCenter() {}
    fun solarReconstruct(sourceId: String, settings: SolarReconstructionSettings, flatId: String?) {}
    suspend fun solarRecordings(): ObservatoryMediaUi = ObservatoryMediaUi()
    fun solarDownload(file: SolarProductFileUi) {}
    fun solarHistory(ids: List<String>, onLoaded: (List<SolarRunUi>, List<SolarRunUi>) -> Unit) {}
    fun solarUpdateHistory(ids: List<String>, action: SolarHistoryAction) {}
    fun solarCancel() {}
    fun solarCancelHardware() {}
    fun solarPrepareManualTrial() {}
    fun solarLeaveManualPreparation() {}
    fun solarStartManualRecording() {}
    fun solarFinishManualTrial() {}
    fun solarFinishTrial() {}
    fun solarTestMountMotion(direction: String) {}
    fun solarStartReciprocating(count: Int, deleteSerAfterReconstruction: Boolean = false) {}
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
    fun startAutofocus(
        exposureSeconds: Double = 2.0,
        stepSize: Int = 40,
        offsetSteps: Int = 4,
        framesPerPosition: Int = 1
    ) {}
    fun stopAutofocus() {}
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
    fun setHeaterLevel(level: Int) {}
    fun setFanLevel(level: Int) {}
}

interface ObservatoryMediaActions {
    fun load(category: ObservatoryMediaCategory, query: String) {}
    fun selectCategory(category: ObservatoryMediaCategory) {}
    fun setQuery(query: String) {}
    fun refresh() {}
    fun refreshTrash() {}
    fun openItem(item: ObservatoryMediaItem) {}
    fun sequenceHistory(item: ObservatoryMediaItem): SequenceCaptureHistorySource? = null
    fun preview(item: ObservatoryMediaItem) {}
    fun previewFrame(item: ObservatoryMediaItem, index: Int) {}
    suspend fun thumbnailRevision(item: ObservatoryMediaItem): String? = item.contentRevision
    suspend fun loadThumbnail(item: ObservatoryMediaItem, sizePx: Int = 256): ImageBitmap? = null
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
    fun openMountControls() = openEquipment()
    fun openTools() {}
    fun openTargetLibrary() {}
    fun openPreparation() {}
    fun openPointingCalibration() {}
    fun openPushTo() {}
    fun openPushToTarget(target: ObservatoryTargetUi, auxiliary: Boolean = false) {
        openPushTo()
    }
    fun openFindWithScope() = openPushTo()
    fun openPlateSolve() {}
    fun openPlateSolveCurrentFrame() = openPlateSolve()
    fun openPlateSolveFile(fileId: String, name: String) {}
    fun openPolarSolve() {}
    fun openGuide() {}
    fun openSequence() {}
    fun openLiveStack() {}
    fun openPostStack() {}
    fun openSolarScan() {}
    fun openMediaEditor(item: ObservatoryMediaItem) {}
    fun openPostStackFile(item: ObservatoryMediaItem) {}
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
        motion.equals("ra_move", ignoreCase = true) -> MountMotionType.RA_MOVE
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
        slewing = (showMotionStop ?: moving) && type == MountMotionType.GOTO,
        holdStop = precisionGotoActive,
        manualDirection = direction
    )
}
