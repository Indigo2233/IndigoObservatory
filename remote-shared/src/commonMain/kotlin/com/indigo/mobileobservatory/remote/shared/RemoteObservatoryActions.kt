package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.components.RecordLimit
import com.indigo.mobileobservatory.ui.components.RecordLimitType
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryCaptureActions
import com.indigo.mobileobservatory.ui.model.ObservatoryControlActions
import com.indigo.mobileobservatory.ui.model.ObservatoryDeviceCandidate
import com.indigo.mobileobservatory.ui.model.ObservatoryEquipmentActions
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryNavigationActions
import com.indigo.mobileobservatory.ui.model.ObservatoryTaskActions

fun remoteObservatoryActions(
    controller: RemoteWorkspaceController,
    navigation: ObservatoryNavigationActions
): ObservatoryActions {
    val control = object : ObservatoryControlActions {
        override fun claimControl(takeover: Boolean) = controller.claimControl(takeover)
        override fun releaseControl() = controller.releaseControl()
        override fun reconnect() = controller.reconnect()
        override fun disconnect() = controller.disconnect()
        override fun stopAll() {
            controller.sendCommand(RemoteCommands.mountStop())
        }
        override fun dismissFeedback() = controller.clearFeedback()
    }
    val capture = object : ObservatoryCaptureActions {
        override fun setExposure(us: Float) {
            controller.sendCommand(RemoteCommands.setExposure(us.toDouble()))
        }
        override fun setGain(value: Float) {
            controller.sendCommand(RemoteCommands.setGain(value.toDouble()))
        }
        override fun setOffset(value: Float) {
            controller.sendCommand(RemoteCommands.setOffset(value.toDouble()))
        }
        override fun setBinning(value: Int) {
            controller.sendCommand(RemoteCommands.setBinning(value))
        }
        override fun setPixelFormat(format: String) {
            controller.sendCommand(RemoteCommands.setPixelFormat(format))
        }
        override fun setReadoutMode(mode: String) {
            controller.sendCommand(RemoteCommands.setReadoutMode(mode))
        }
        override fun setUsbBandwidth(value: Int) {
            controller.sendCommand(RemoteCommands.setUsbBandwidth(value))
        }
        override fun setPreviewPaused(paused: Boolean) {
            controller.sendCommand(RemoteCommands.setPreviewPaused(paused))
        }
        override fun setAutoStretch(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setAutoStretch(enabled))
        }
        override fun setLp750(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setLp750(enabled))
        }
        override fun setLongExposure(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setLongExposure(enabled))
        }
        override fun setAutoExposureMode(mode: String) {
            controller.sendCommand(RemoteCommands.setAutoExposureMode(mode))
        }
        override fun setAwbMode(mode: String) {
            controller.sendCommand(RemoteCommands.setAwbMode(mode))
        }
        override fun setCameraCfa(mode: String, resetLiveStack: Boolean) {
            controller.sendCommand(RemoteCommands.setCameraCfa(mode, resetLiveStack))
        }
        override fun setCooler(on: Boolean) {
            controller.sendCommand(RemoteCommands.setCooler(on))
        }
        override fun setTargetTemperature(tenths: Int) {
            controller.sendCommand(RemoteCommands.setTargetTemperature(tenths))
        }
        override fun startCoolDown(targetTenths: Int, minutes: Int) {
            controller.sendCommand(RemoteCommands.startCoolDown(targetTenths, minutes))
        }
        override fun startWarmUp(minutes: Int) {
            controller.sendCommand(RemoteCommands.startWarmUp(minutes))
        }
        override fun stopCoolingRamp() {
            controller.sendCommand(RemoteCommands.stopCoolingRamp())
        }
        override fun setTargetName(name: String?) {
            controller.sendCommand(RemoteCommands.setTargetName(name))
        }
        override fun setCalibrationType(type: com.indigo.mobileobservatory.stacking.CalibrationType?) {
            controller.sendCommand(RemoteCommands.setCalibrationType(type?.name))
        }
        override fun setCaptureFormat(format: String) {
            controller.sendCommand(RemoteCommands.setCaptureFormat(format))
        }
        override fun setRecordFormat(format: String) {
            controller.sendCommand(RemoteCommands.setRecordFormat(format))
        }
        override fun setRecordLimit(limit: RecordLimit) {
            val type = when (limit.type) {
                RecordLimitType.NONE -> "NONE"
                RecordLimitType.FRAMES -> "FRAMES"
                RecordLimitType.TIME -> "TIME"
            }
            controller.sendCommand(RemoteCommands.setRecordLimit(type, limit.value))
        }
        override fun capture() {
            controller.sendCommand(RemoteCommands.captureSnapshot())
        }
        override fun startRecording() {
            controller.sendCommand(RemoteCommands.startRecording())
        }
        override fun stopRecording() {
            controller.sendCommand(RemoteCommands.stopRecording())
        }
        override fun continueAfterRecordLimit() {
            controller.sendCommand(RemoteCommands.continueLiveStack())
        }
        override fun setRoi(roi: com.indigo.mobileobservatory.ui.model.ObservatoryRoiUi) {
            controller.sendCommand(RemoteCommands.setRoi(roi.x, roi.y, roi.width, roi.height))
        }
        override fun resetRoi() {
            val camera = controller.state.value.snapshot?.camera ?: return
            val width = camera.imagingWidth.takeIf { it > 0 } ?: return
            val height = camera.imagingHeight.takeIf { it > 0 } ?: return
            controller.sendCommand(RemoteCommands.setRoi(0, 0, width, height))
        }
        override fun chooseCaptureTarget() = navigation.openTargetLibrary()
        override fun openMedia() = navigation.openMedia()
        override fun findWithScope() = navigation.openStarMap()
        override fun openPreparation() = navigation.openPreparation()
        override fun openPlateSolve() = navigation.openPlateSolve()
        override fun openSolarScan() = navigation.openSolarScan()
    }
    val mount = object : ObservatoryMountActions {
        override fun connectMount() {
            controller.sendCommand(RemoteCommands.connectMount())
        }
        override fun disconnectMount() {
            controller.sendCommand(RemoteCommands.disconnectMount())
        }
        override fun scanMount() {
            controller.sendCommand(RemoteCommands.readMountSite())
        }
        override fun goto(name: String, raHours: Double, decDegrees: Double, frame: String) {
            controller.sendCommand(RemoteCommands.mountGoto(name, raHours, decDegrees, frame))
        }
        override fun sync(name: String, raHours: Double, decDegrees: Double, frame: String) {
            controller.sendCommand(RemoteCommands.mountSync(name, raHours, decDegrees, frame))
        }
        override fun startPrecisionGoto(
            name: String,
            raHours: Double,
            decDegrees: Double,
            frame: String,
            toleranceArcmin: Double
        ) {
            controller.sendCommand(
                RemoteCommands.startPrecisionGoto(name, raHours, decDegrees, frame, toleranceArcmin)
            )
        }
        override fun setTracking(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setMountTracking(enabled))
        }
        override fun setTrackingRate(rate: String) {
            controller.sendCommand(RemoteCommands.setMountTrackingRate(rate))
        }
        override fun setSlewRate(rate: String) {
            controller.sendCommand(RemoteCommands.setMountSlewRate(rate))
        }
        override fun goHome() {
            controller.sendCommand(RemoteCommands.mountHome())
        }
        override fun stopMountMotion() {
            controller.stopManualMove()
            controller.sendCommand(RemoteCommands.mountStop())
        }
        override fun startManualMove(direction: String) {
            controller.startManualMove(direction)
        }
        override fun stopManualMove() {
            controller.stopManualMove()
        }
        override fun readMountCoordinates() {
            controller.sendCommand(RemoteCommands.readMountCoordinates())
        }
        override fun readMountSite() {
            controller.sendCommand(RemoteCommands.readMountSite())
        }
        override fun readMountTime() {
            controller.sendCommand(RemoteCommands.readMountTime())
        }
        override fun syncMountTime() {
            controller.sendCommand(RemoteCommands.syncMountTime())
        }
        override fun selectTarget(target: com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi) {}
        override fun clearTarget() {}
        override fun setTargetQuery(query: String) {}
    }
    val guide = object : ObservatoryGuideActions {
        override fun connectGuideCamera(serialNumber: String) {
            controller.sendCommand(RemoteCommands.connectGuideCamera(serialNumber))
        }
        override fun disconnectGuideCamera() {
            controller.sendCommand(RemoteCommands.guideCameraDisconnect())
        }
        override fun scanGuideCamera() {
            controller.sendCommand(RemoteCommands.guideCameraScan())
        }
        override fun startGuiding() {
            controller.sendCommand(RemoteCommands.startGuiding())
        }
        override fun stopGuiding() {
            controller.sendCommand(RemoteCommands.setGuideRunning(false))
        }
        override fun startCalibration() {
            controller.sendCommand(RemoteCommands.startGuideCalibration())
        }
        override fun clearCalibration() {
            controller.sendCommand(RemoteCommands.clearGuideCalibration())
        }
        override fun autoSelectStar() {
            controller.sendCommand(RemoteCommands.autoSelectGuideStar())
        }
        override fun selectStar(x: Double, y: Double) {
            controller.sendCommand(RemoteCommands.selectGuideStar(x, y))
        }
        override fun setExposure(us: Float) {
            controller.sendCommand(RemoteCommands.setGuideExposure(us.toDouble()))
        }
        override fun setGain(value: Float) {
            controller.sendCommand(RemoteCommands.setGuideGain(value.toDouble()))
        }
        override fun setPixelFormat(format: String) {
            controller.sendCommand(RemoteCommands.setGuidePixelFormat(format))
        }
        override fun setReadoutMode(mode: String) {
            controller.sendCommand(RemoteCommands.setGuideReadoutMode(mode))
        }
        override fun setMultiStar(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setGuideMultiStar(enabled))
        }
        override fun setCalibrationSteps(value: Int) {
            controller.sendCommand(RemoteCommands.setGuideCalibrationSteps(value))
        }
        override fun setCalibrationDistance(value: Double) {
            controller.sendCommand(RemoteCommands.setGuideCalibrationDistance(value))
        }
        override fun setCalibrationPulseMs(value: Int) {
            controller.sendCommand(RemoteCommands.setGuideCalibrationPulseMs(value))
        }
        override fun setAlgorithm(algorithm: String) {
            controller.sendCommand(RemoteCommands.setGuideAlgorithm(algorithm))
        }
        override fun setDecAlgorithm(algorithm: String) {
            controller.sendCommand(RemoteCommands.setGuideDecAlgorithm(algorithm))
        }
        override fun setRaAggressiveness(value: Double) {
            controller.sendCommand(RemoteCommands.setGuideRaAggressiveness(value))
        }
        override fun setDecAggressiveness(value: Double) {
            controller.sendCommand(RemoteCommands.setGuideDecAggressiveness(value))
        }
        override fun setMinMovePx(value: Double) {
            controller.sendCommand(RemoteCommands.setGuideMinMovePx(value))
        }
        override fun setDecMinMovePx(value: Double) {
            controller.sendCommand(RemoteCommands.setGuideDecMinMovePx(value))
        }
        override fun setReverseRa(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setGuideReverseRa(enabled))
        }
        override fun setReverseDec(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setGuideReverseDec(enabled))
        }
    }
    val tasks = object : ObservatoryTaskActions {
        override fun startSequence() {
            controller.sendCommand(RemoteCommands.startSequence())
        }
        override fun pauseSequence() {
            controller.sendCommand(RemoteCommands.pauseSequence())
        }
        override fun resumeSequence() {
            controller.sendCommand(RemoteCommands.resumeSequence())
        }
        override fun stopSequence() {
            controller.sendCommand(RemoteCommands.stopSequence())
        }
        override fun skipSequence() {
            controller.sendCommand(RemoteCommands.skipSequence())
        }
        override fun skipSequenceToEnd() {
            controller.sendCommand(RemoteCommands.skipSequenceToEnd())
        }
        override fun configureSequence(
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
        ) {
            controller.sendCommand(
                RemoteCommands.configureSequence(
                    title = title,
                    raHours = raHours,
                    decDegrees = decDegrees,
                    exposureSeconds = exposureSeconds,
                    gain = gain,
                    count = count,
                    slewBefore = slewBefore,
                    centerBefore = centerBefore,
                    guideBefore = guideBefore,
                    autofocusBefore = autofocusBefore
                )
            )
        }
        override fun loadSequenceTemplate(kind: String, name: String) {
            controller.sendCommand(RemoteCommands.loadSequenceTemplate(kind, name))
        }
        override fun openSequenceEditor() = navigation.openSequence()
        override fun startLiveStack() {
            controller.sendCommand(RemoteCommands.startLiveStack())
        }
        override fun pauseLiveStack() {
            controller.sendCommand(RemoteCommands.pauseLiveStack())
        }
        override fun resetLiveStack() {
            controller.sendCommand(RemoteCommands.resetLiveStack())
        }
        override fun setLiveStackTarget(target: String) {
            controller.sendCommand(RemoteCommands.setLiveStackTarget(target))
        }
        override fun openLiveStack() = navigation.openLiveStack()
        override fun openPostStack() = navigation.openPostStack()
        override fun captureAndSolveCurrentFrame(
            focalLengthMm: Double?,
            pixelSizeUm: Double?,
            fovHeightDeg: Double?,
            fovWidthDeg: Double?,
            blindFallback: Boolean,
            searchRadiusDeg: Double?
        ) {
            controller.sendCommand(
                RemoteCommands.captureAndSolveCurrentFrame(
                    focalLengthMm = focalLengthMm,
                    pixelSizeUm = pixelSizeUm,
                    searchRadiusDeg = searchRadiusDeg ?: 30.0,
                    blindFallback = blindFallback
                )
            )
        }
        override fun solveHostFile(
            fileId: String,
            focalLengthMm: Double?,
            pixelSizeUm: Double?,
            fovHeightDeg: Double?,
            fovWidthDeg: Double?,
            blindFallback: Boolean,
            searchRadiusDeg: Double?
        ) {
            controller.sendCommand(
                RemoteCommands.plateSolveHostFile(
                    fileId = fileId,
                    focalLengthMm = focalLengthMm,
                    pixelSizeUm = pixelSizeUm,
                    searchRadiusDeg = searchRadiusDeg ?: 30.0,
                    blindFallback = blindFallback
                )
            )
        }
        override fun capturePolarSolve(focalLengthMm: Double, pixelSizeUm: Double) {
            controller.sendCommand(
                RemoteCommands.capturePolarSolve(
                    focalLengthMm = focalLengthMm,
                    pixelSizeUm = pixelSizeUm
                )
            )
        }
        override fun openPolarSolve() = navigation.openPolarSolve()
        override fun openPlateSolve() = navigation.openPlateSolve()
        override fun openGuide() = navigation.openGuide()
        override fun openSequence() = navigation.openSequence()
        override fun openSolarScan() = navigation.openSolarScan()
        override fun solarSetSlitMode(mode: String) {
            controller.sendCommand(RemoteCommands.solarSetSlitMode(mode))
        }
        override fun solarStartTrial(direction: String) {
            controller.sendCommand(RemoteCommands.solarStartTrial(direction))
        }
        override fun solarCenter() {
            controller.sendCommand(RemoteCommands.solarCenter())
        }
        override fun solarCancel() {
            controller.sendCommand(RemoteCommands.solarCancel())
        }
        override fun solarCancelHardware() {
            controller.sendCommand(RemoteCommands.solarCancelHardware())
        }
        override fun solarPrepareManualTrial() {
            controller.sendCommand(RemoteCommands.solarPrepareManualTrial())
        }
        override fun solarLeaveManualPreparation() {
            controller.sendCommand(RemoteCommands.solarLeaveManualPreparation())
        }
        override fun solarStartManualRecording() {
            controller.sendCommand(RemoteCommands.solarStartManualRecording())
        }
        override fun solarFinishManualTrial() {
            controller.sendCommand(RemoteCommands.solarFinishManualTrial())
        }
        override fun solarStartReciprocating(count: Int) {
            controller.sendCommand(RemoteCommands.solarStartReciprocating(count))
        }
        override fun solarStartManualMove(direction: String) {
            controller.startSolarManualMove(direction)
        }
        override fun solarStopManualMove() {
            controller.stopSolarManualMove()
        }
        override fun addToSequence(target: com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi) {}
    }
    val equipment = object : ObservatoryEquipmentActions {
        override fun scanEquipment() {
            controller.sendCommand(RemoteCommands.accessoryScan())
            controller.sendCommand(RemoteCommands.mainCameraScan())
            controller.sendCommand(RemoteCommands.guideCameraScan())
        }
        override fun startSimulatedCamera() {
            controller.sendCommand(RemoteCommands.startSimulatedCamera())
        }
        override fun stopSimulatedCamera() {
            controller.sendCommand(RemoteCommands.stopSimulatedCamera())
        }
        override fun connectDevice(deviceKey: String, candidate: ObservatoryDeviceCandidate?) {
            when (deviceKey) {
                "main_camera" -> candidate?.serialNumber?.let {
                    val connected = controller.state.value.snapshot?.camera?.connected == true
                    controller.sendCommand(
                        if (connected) RemoteCommands.switchMainCamera(it) else RemoteCommands.connectMainCamera(it)
                    )
                }
                "guide_camera" -> candidate?.serialNumber?.let {
                    controller.sendCommand(RemoteCommands.connectGuideCamera(it))
                }
                "mount" -> controller.sendCommand(RemoteCommands.connectMount())
                "filter_wheel", "focuser", "cover", "rotator", "power_box" -> {
                    val usbId = candidate?.usbDeviceId ?: return
                    val destination = when (deviceKey) {
                        "filter_wheel" -> "FILTER"
                        "focuser" -> "FOCUSER"
                        "cover" -> "COVER"
                        "rotator" -> "ROTATOR"
                        "power_box" -> "POWER"
                        else -> return
                    }
                    controller.sendCommand(RemoteCommands.connectAccessory(destination, usbId, candidate.label))
                }
            }
        }
        override fun disconnectDevice(deviceKey: String) {
            when (deviceKey) {
                "main_camera" -> controller.sendCommand(RemoteCommands.mainCameraDisconnect())
                "guide_camera" -> controller.sendCommand(RemoteCommands.guideCameraDisconnect())
                "mount" -> controller.sendCommand(RemoteCommands.disconnectMount())
                "filter_wheel" -> controller.sendCommand(RemoteCommands.disconnectAccessory("FILTER"))
                "focuser" -> controller.sendCommand(RemoteCommands.disconnectAccessory("FOCUSER"))
                "cover" -> controller.sendCommand(RemoteCommands.disconnectAccessory("COVER"))
                "rotator" -> controller.sendCommand(RemoteCommands.disconnectAccessory("ROTATOR"))
                "power_box" -> controller.sendCommand(RemoteCommands.disconnectAccessory("POWER"))
            }
        }
        override fun setFilterWheelPosition(index: Int) {
            controller.sendCommand(RemoteCommands.setFilterWheelPosition(index))
        }
        override fun resetFilterWheel() {
            controller.sendCommand(RemoteCommands.filterWheelReset())
        }
        override fun setFilterWheelBidirectional(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setFilterWheelBidirectional(enabled))
        }
        override fun setFilterWheelSlotName(index: Int, name: String) {
            controller.sendCommand(RemoteCommands.setFilterWheelSlotName(index, name))
        }
        override fun setFilterWheelSlotCount(count: Int) {
            controller.sendCommand(RemoteCommands.setFilterWheelSlotCount(count))
        }
        override fun configureFilterWheel(count: Int, bidirectional: Boolean, slotNames: List<String>) {
            controller.sendCommand(RemoteCommands.configureFilterWheel(count, bidirectional, slotNames))
        }
        override fun moveFocuserRelative(steps: Int) {
            controller.sendCommand(RemoteCommands.moveFocuserRelative(steps))
        }
        override fun moveFocuserAbsolute(position: Int) {
            controller.sendCommand(RemoteCommands.moveFocuserAbsolute(position))
        }
        override fun stopFocuser() {
            controller.sendCommand(RemoteCommands.stopFocuser())
        }
        override fun openCover() {
            controller.sendCommand(RemoteCommands.openCover())
        }
        override fun closeCover() {
            controller.sendCommand(RemoteCommands.closeCover())
        }
        override fun haltCover() {
            controller.sendCommand(RemoteCommands.haltCover())
        }
        override fun setCalibratorBrightness(value: Int) {
            controller.sendCommand(RemoteCommands.setCalibratorBrightness(value))
        }
        override fun turnOffCalibrator() {
            controller.sendCommand(RemoteCommands.calibratorOff())
        }
        override fun moveRotatorTo(angleDegrees: Double) {
            controller.sendCommand(RemoteCommands.moveRotatorTo(angleDegrees))
        }
        override fun moveRotatorRelative(deltaDegrees: Double) {
            controller.sendCommand(RemoteCommands.moveRotatorRelative(deltaDegrees))
        }
        override fun haltRotator() {
            controller.sendCommand(RemoteCommands.haltRotator())
        }
        override fun homeRotator() {
            controller.sendCommand(RemoteCommands.homeRotator())
        }
        override fun zeroRotator() {
            controller.sendCommand(RemoteCommands.zeroRotator())
        }
        override fun setRotatorReversed(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setRotatorReversed(enabled))
        }
        override fun setRotatorHold(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setRotatorHold(enabled))
        }
        override fun setPowerDcOutput(index: Int, enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setPowerBoxDcOutput(index, enabled))
        }
        override fun setPowerUsbOutput(index: Int, enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setPowerBoxUsbOutput(index, enabled))
        }
        override fun setPowerUsbMaster(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setPowerBoxUsbMaster(enabled))
        }
        override fun setPowerDewEnabled(index: Int, enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setPowerBoxDewEnabled(index, enabled))
        }
        override fun setPowerDewMode(index: Int, mode: String) {
            controller.sendCommand(RemoteCommands.setPowerBoxDewMode(index, mode))
        }
        override fun setPowerDewPower(index: Int, value: Int) {
            controller.sendCommand(RemoteCommands.setPowerBoxDewPower(index, value))
        }
    }
    val media = object : ObservatoryMediaActions {
        override fun load(category: ObservatoryMediaCategory, query: String) {
            controller.loadFiles(remoteScope(category), query)
        }
        override fun selectCategory(category: ObservatoryMediaCategory) {
            controller.loadFiles(remoteScope(category), "")
        }
        override fun refresh() {
            val files = controller.state.value.files
            controller.loadFiles(files.scope.ifBlank { "all" }, files.query)
        }
        override fun refreshTrash() {
            controller.loadFiles("trash", "")
        }
        override fun openItem(item: ObservatoryMediaItem) {
            navigation.openMediaItem(item)
        }
        override fun preview(item: ObservatoryMediaItem) {
            controller.findEntry(item.id)?.let(controller::openMediaPreview)
        }
        override fun rename(item: ObservatoryMediaItem, stem: String) {
            controller.findEntry(item.id)?.let { controller.renameFile(it, stem) }
        }
        override fun moveToTrash(item: ObservatoryMediaItem) {
            controller.findEntry(item.id)?.let(controller::deleteFile)
        }
        override fun restoreFromTrash(item: ObservatoryMediaItem) {
            controller.findEntry(item.id)?.let(controller::restoreTrashFile)
        }
        override fun deleteFromTrash(item: ObservatoryMediaItem) {
            controller.findEntry(item.id)?.let(controller::deleteTrashFile)
        }
        override fun download(item: ObservatoryMediaItem) {
            controller.findEntry(item.id)?.let(controller::downloadFile)
        }
        override fun plateSolve(item: ObservatoryMediaItem) {
            navigation.openPlateSolveFile(item.id, item.name)
        }
        override fun openCamera() = navigation.openCapture()
        override fun goBack() = navigation.closePage()
        override fun closeViewer() = navigation.closePage()
    }
    return ObservatoryActions(
        control = control,
        capture = capture,
        mount = mount,
        guide = guide,
        tasks = tasks,
        equipment = equipment,
        media = media,
        navigation = navigation
    )
}

private fun remoteScope(category: ObservatoryMediaCategory): String = when (category) {
    ObservatoryMediaCategory.RECENT -> "all"
    ObservatoryMediaCategory.PHOTOS -> "captures"
    ObservatoryMediaCategory.VIDEOS -> "recordings"
    ObservatoryMediaCategory.STACK_RESULTS -> "stack"
    ObservatoryMediaCategory.TRASH -> "trash"
}

private fun RemoteWorkspaceController.findEntry(id: String): RemoteFileEntry? =
    state.value.files.files.firstOrNull { it.id == id }

