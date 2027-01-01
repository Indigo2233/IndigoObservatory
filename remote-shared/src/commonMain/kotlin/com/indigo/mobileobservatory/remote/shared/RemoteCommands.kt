package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.screens.MainCenterSettings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

import com.indigo.mobileobservatory.solar.toRemoteSettings

object RemoteCommands {
    fun setExposure(microseconds: Double): JsonObject = buildJsonObject {
        put("type", "exposure.set")
        put("microseconds", microseconds)
    }

    fun setGain(value: Double): JsonObject = buildJsonObject {
        put("type", "gain.set")
        put("value", value)
    }

    fun setOffset(value: Double): JsonObject = buildJsonObject {
        put("type", "camera.offset.set")
        put("value", value)
    }

    fun setBinning(value: Int): JsonObject = buildJsonObject {
        put("type", "camera.binning.set")
        put("value", value)
    }

    fun setPixelFormat(format: String): JsonObject = buildJsonObject {
        put("type", "camera.pixelFormat.set")
        put("format", format)
    }

    fun setReadoutMode(mode: String): JsonObject = buildJsonObject {
        put("type", "camera.readoutMode.set")
        put("mode", mode)
    }

    fun setUsbBandwidth(value: Int): JsonObject = buildJsonObject {
        put("type", "camera.usbBandwidth.set")
        put("value", value)
    }

    fun setPreviewPaused(paused: Boolean): JsonObject = buildJsonObject {
        put("type", "preview.setPaused")
        put("paused", paused)
    }

    fun setAutoStretch(enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "preview.autoStretch.set")
        put("enabled", enabled)
    }

    fun setLp750(enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "preview.lp750.set")
        put("enabled", enabled)
    }

    fun setLongExposure(enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "camera.longExposure.set")
        put("enabled", enabled)
    }

    fun captureSnapshot(): JsonObject = buildJsonObject {
        put("type", "capture.snapshot")
    }

    fun setTargetName(name: String?): JsonObject = buildJsonObject {
        put("type", "capture.target.set")
        put("name", name.orEmpty())
    }

    fun setCalibrationType(calibration: String?): JsonObject = buildJsonObject {
        put("type", "capture.calibration.set")
        put("calibration", calibration.orEmpty())
    }

    fun setCaptureFormat(format: String): JsonObject = buildJsonObject {
        put("type", "capture.format.set")
        put("format", format)
    }

    fun setCooler(on: Boolean): JsonObject = buildJsonObject {
        put("type", "camera.cooler.set")
        put("on", on)
    }

    fun setTargetTemperature(tenthsDegC: Int): JsonObject = buildJsonObject {
        put("type", "camera.cooling.target.set")
        put("tenthsDegC", tenthsDegC)
    }

    fun startCoolDown(targetTenths: Int, durationMinutes: Int): JsonObject = buildJsonObject {
        put("type", "camera.cooling.coolDown")
        put("targetTenths", targetTenths)
        put("durationMinutes", durationMinutes)
    }

    fun startWarmUp(durationMinutes: Int): JsonObject = buildJsonObject {
        put("type", "camera.cooling.warmUp")
        put("durationMinutes", durationMinutes)
    }

    fun stopCoolingRamp(): JsonObject = buildJsonObject {
        put("type", "camera.cooling.stopRamp")
    }

    fun moveFocuserRelative(steps: Int): JsonObject = buildJsonObject {
        put("type", "focuser.relative")
        put("steps", steps)
    }

    fun moveFocuserAbsolute(position: Int): JsonObject = buildJsonObject {
        put("type", "focuser.absolute")
        put("position", position)
    }

    fun stopFocuser(): JsonObject = buildJsonObject {
        put("type", "focuser.stop")
    }

    fun startAutofocus(
        exposureSeconds: Double,
        stepSize: Int,
        offsetSteps: Int,
        framesPerPosition: Int,
        recordField: Boolean = false
    ): JsonObject = buildJsonObject {
        put("type", "focuser.autofocus.start")
        put("exposureSeconds", exposureSeconds)
        put("stepSize", stepSize)
        put("offsetSteps", offsetSteps)
        put("framesPerPosition", framesPerPosition)
        if (recordField) put("recordField", true)
    }

    fun stopAutofocus(): JsonObject = buildJsonObject {
        put("type", "focuser.autofocus.stop")
    }

    fun mountGoto(name: String, raHours: Double, decDegrees: Double, frame: String = "J2000"): JsonObject =
        buildJsonObject {
            put("type", "mount.goto")
            put("name", name)
            put("raHours", raHours)
            put("decDegrees", decDegrees)
            put("frame", frame.uppercase())
            put("confirmed", true)
        }

    fun mountSync(name: String, raHours: Double, decDegrees: Double, frame: String = "J2000"): JsonObject =
        buildJsonObject {
            put("type", "mount.sync")
            put("name", name)
            put("raHours", raHours)
            put("decDegrees", decDegrees)
            put("frame", frame.uppercase())
        }

    fun mountStop(): JsonObject = buildJsonObject { put("type", "mount.stop") }

    fun mountHome(): JsonObject = buildJsonObject { put("type", "mount.home") }

    fun setMountTracking(enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "mount.tracking.set")
        put("enabled", enabled)
    }

    fun setMountTrackingRate(rate: String): JsonObject = buildJsonObject {
        put("type", "mount.trackingRate.set")
        put("rate", rate.uppercase())
    }

    fun setMountSlewRate(rate: String): JsonObject = buildJsonObject {
        put("type", "mount.rate.set")
        put("rate", rate.uppercase())
    }

    fun readMountCoordinates(): JsonObject = buildJsonObject {
        put("type", "mount.coordinates.read")
    }

    fun connectMount(): JsonObject = buildJsonObject { put("type", "mount.connect") }
    fun disconnectMount(): JsonObject = buildJsonObject { put("type", "mount.disconnect") }

    fun startManualMove(ownerToken: String, direction: String, durationMs: Int = 1_200): JsonObject =
        buildJsonObject {
            put("type", "mount.manual.start")
            put("ownerToken", ownerToken)
            put("direction", direction.uppercase())
            put("durationMs", durationMs)
        }

    fun renewManualMove(ownerToken: String, durationMs: Int = 1_200): JsonObject = buildJsonObject {
        put("type", "mount.manual.renew")
        put("ownerToken", ownerToken)
        put("durationMs", durationMs)
    }

    fun stopManualMove(ownerToken: String): JsonObject = buildJsonObject {
        put("type", "mount.manual.stop")
        put("ownerToken", ownerToken)
    }

    fun configureSequence(
        title: String,
        raHours: Double,
        decDegrees: Double,
        exposureSeconds: Double,
        gain: Int,
        count: Int,
        positionAngleDeg: Double = 0.0,
        slewBefore: Boolean = false,
        centerBefore: Boolean = false,
        guideBefore: Boolean = false,
        autofocusBefore: Boolean = false,
        ditherEvery: Int? = null,
        ditherPixels: Double = 3.0
    ): JsonObject = buildJsonObject {
        put("type", "sequence.configure")
        put("title", title)
        put("raHours", raHours)
        put("decDegrees", decDegrees)
        put("exposureSeconds", exposureSeconds)
        put("gain", gain)
        put("count", count)
        put("positionAngleDeg", positionAngleDeg)
        put("slewBefore", slewBefore)
        put("centerBefore", centerBefore)
        put("guideBefore", guideBefore)
        put("autofocusBefore", autofocusBefore)
        if (ditherEvery != null) put("ditherEvery", ditherEvery)
        put("ditherPixels", ditherPixels)
    }

    fun startSequence(
        confirmRestart: Boolean = false, expectedRevision: Int? = null, centerPolicyReviewed: Boolean = false
    ): JsonObject = buildJsonObject {
        put("type", "sequence.start")
        expectedRevision?.let { put("expectedRevision", it) }
        put("confirmRestart", confirmRestart)
        if (centerPolicyReviewed) put("centerPolicyReviewed", true)
    }

    fun pauseSequence(): JsonObject = buildJsonObject { put("type", "sequence.pause") }
    fun resumeSequence(): JsonObject = buildJsonObject { put("type", "sequence.resume") }
    fun stopSequence(): JsonObject = buildJsonObject { put("type", "sequence.stop") }
    fun skipSequence(): JsonObject = buildJsonObject { put("type", "sequence.skip") }
    fun skipSequenceToEnd(): JsonObject = buildJsonObject { put("type", "sequence.skipToEnd") }

    fun startLiveStack(): JsonObject = buildJsonObject { put("type", "stack.start") }
    fun pauseLiveStack(): JsonObject = buildJsonObject { put("type", "stack.pause") }
    fun setLiveStackTarget(target: String, resetConfirmed: Boolean = false): JsonObject = buildJsonObject {
        put("type", "stack.target.set")
        put("target", target.uppercase())
        put("resetConfirmed", resetConfirmed)
    }

    fun setGuideExposureRunning(enabled: Boolean) = buildJsonObject {
        put("type", "guide.exposure.setRunning")
        put("enabled", enabled)
    }

    fun startGuiding(): JsonObject = buildJsonObject { put("type", "guide.start") }
    fun setGuideRunning(enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "guide.running.set")
        put("enabled", enabled)
    }

    fun startGuideCalibration(): JsonObject = buildJsonObject { put("type", "guide.calibration.start") }
    fun clearGuideHistory() = buildJsonObject { put("type", "guide.history.clear") }
    fun clearGuideCalibration(): JsonObject = buildJsonObject { put("type", "guide.calibration.clear") }
    fun autoSelectGuideStar(): JsonObject = buildJsonObject { put("type", "guide.star.autoSelect") }
    fun selectGuideStar(x: Double, y: Double): JsonObject = buildJsonObject {
        put("type", "guide.star.select")
        put("x", x)
        put("y", y)
    }

    fun setGuideExposure(microseconds: Double): JsonObject = buildJsonObject {
        put("type", "guide.exposure.set")
        put("microseconds", microseconds)
    }

    fun setGuideGain(value: Double): JsonObject = buildJsonObject {
        put("type", "guide.gain.set")
        put("value", value)
    }

    fun setGuidePixelFormat(format: String): JsonObject = buildJsonObject {
        put("type", "guide.pixelFormat.set")
        put("format", format)
    }

    fun setGuideReadoutMode(mode: String): JsonObject = buildJsonObject {
        put("type", "guide.readoutMode.set")
        put("mode", mode)
    }

    fun setGuideMultiStar(enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "guide.multiStar.set")
        put("enabled", enabled)
    }

    fun setGuideReverseRa(enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "guide.reverseRa.set")
        put("enabled", enabled)
    }

    fun setGuideReverseDec(enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "guide.reverseDec.set")
        put("enabled", enabled)
    }

    fun setFilterWheelPosition(position: Int): JsonObject = buildJsonObject {
        put("type", "filterWheel.position.set")
        put("position", position)
    }

    fun openCover(): JsonObject = buildJsonObject { put("type", "cover.open") }
    fun closeCover(): JsonObject = buildJsonObject { put("type", "cover.close") }
    fun haltCover(): JsonObject = buildJsonObject { put("type", "cover.halt") }
    fun setCalibratorBrightness(value: Int): JsonObject = buildJsonObject {
        put("type", "cover.brightness.set")
        put("value", value)
    }

    fun calibratorOff(): JsonObject = buildJsonObject { put("type", "cover.calibrator.off") }

    fun moveRotatorTo(angleDegrees: Double): JsonObject = buildJsonObject {
        put("type", "rotator.moveTo")
        put("angleDegrees", angleDegrees)
    }

    fun moveRotatorRelative(deltaDegrees: Double): JsonObject = buildJsonObject {
        put("type", "rotator.moveRelative")
        put("deltaDegrees", deltaDegrees)
    }

    fun haltRotator(): JsonObject = buildJsonObject { put("type", "rotator.halt") }
    fun homeRotator(): JsonObject = buildJsonObject { put("type", "rotator.home") }

    fun startRecording(): JsonObject = buildJsonObject { put("type", "camera.recording.start") }
    fun stopRecording(): JsonObject = buildJsonObject { put("type", "camera.recording.stop") }

    fun captureTempFitsForPlateSolve(
        exposureUs: Double? = null,
        gain: Double? = null,
        focalLengthMm: Double? = null,
        preferFullFrame: Boolean = false
    ): JsonObject = buildJsonObject {
        put("type", "camera.solveFits.capture")
        if (exposureUs != null) put("exposureUs", exposureUs)
        if (gain != null) put("gain", gain)
        if (focalLengthMm != null) put("focalLengthMm", focalLengthMm)
        put("preferFullFrame", preferFullFrame)
    }

    fun captureAndSolveCurrentFrame(
        exposureUs: Double? = null,
        gain: Double? = null,
        focalLengthMm: Double? = null,
        pixelSizeUm: Double? = null,
        useMountHint: Boolean = true,
        searchRadiusDeg: Double = 30.0,
        blindFallback: Boolean = false
    ): JsonObject = buildJsonObject {
        put("type", "camera.solveCurrent")
        if (exposureUs != null) put("exposureUs", exposureUs)
        if (gain != null) put("gain", gain)
        if (focalLengthMm != null) put("focalLengthMm", focalLengthMm)
        if (pixelSizeUm != null) put("pixelSizeUm", pixelSizeUm)
        put("useMountHint", useMountHint)
        put("searchRadiusDeg", searchRadiusDeg)
        put("blindFallback", blindFallback)
    }

    fun plateSolveHostFile(
        fileId: String,
        focalLengthMm: Double? = null,
        pixelSizeUm: Double? = null,
        useMountHint: Boolean = true,
        searchRadiusDeg: Double = 30.0,
        blindFallback: Boolean = false
    ): JsonObject = buildJsonObject {
        put("type", "plateSolve.file")
        put("fileId", fileId)
        if (focalLengthMm != null) put("focalLengthMm", focalLengthMm)
        if (pixelSizeUm != null) put("pixelSizeUm", pixelSizeUm)
        put("useMountHint", useMountHint)
        put("searchRadiusDeg", searchRadiusDeg)
        put("blindFallback", blindFallback)
    }

    fun polarWorkflow(request: com.indigo.mobileobservatory.ui.model.PolarWorkflowRequest): JsonObject = buildJsonObject {
        put("type", "polar.workflow")
        put("reference", request.reference)
        put("continuous", request.continuous)
        put("toleranceArcMin", request.toleranceArcMin)
        put("exposureUs", request.exposureUs)
        put("focalLengthMm", request.focalLengthMm)
        put("pixelSizeUm", request.pixelSizeUm)
        if (request.reference == 0L) {
            put("latitudeDeg", request.latitude)
            put("longitudeDeg", request.longitude)
            put("distanceDeg", request.distance)
            put("east", request.east)
            put("rateDegPerSec", request.rate)
        }
    }

    fun cancelPolar(sequence: Long) = buildJsonObject {
        put("type", "polar.cancel")
        put("sequence", sequence)
    }

    fun calculatePolarAxis(samples: List<Long>, latitude: Double, longitude: Double): JsonObject = buildJsonObject {
        require(samples.size == 3)
        put("type", "polar.axis")
        put("first", samples[0])
        put("second", samples[1])
        put("third", samples[2])
        put("latitudeDeg", latitude)
        put("longitudeDeg", longitude)
    }

    fun capturePolarSolve(
        focalLengthMm: Double,
        pixelSizeUm: Double,
        exposureUs: Double? = null,
        searchRadiusDeg: Double = 30.0,
        blindFallback: Boolean = true,
        useMountHint: Boolean = true
    ): JsonObject = buildJsonObject {
        put("type", "polar.captureSolve")
        if (exposureUs != null) put("exposureUs", exposureUs)
        put("focalLengthMm", focalLengthMm)
        put("pixelSizeUm", pixelSizeUm)
        put("searchRadiusDeg", searchRadiusDeg)
        put("blindFallback", blindFallback)
        put("useMountHint", useMountHint)
    }

    fun solarSetSlitMode(mode: String): JsonObject = buildJsonObject {
        put("type", "solar.slitMode.set")
        put("mode", mode.uppercase())
    }

    fun solarStartTrial(direction: String): JsonObject = buildJsonObject {
        put("type", "solar.trial.start")
        put("direction", direction.uppercase())
    }

    fun solarFinishTrial(): JsonObject = buildJsonObject { put("type", "solar.trial.finish") }
    fun solarTestMountMotion(direction: String): JsonObject = buildJsonObject {
        put("type", "solar.mountTest")
        put("direction", direction.uppercase())
    }
    fun solarCenter(): JsonObject = buildJsonObject { put("type", "solar.center") }
    fun solarReconstruct(fileId: String, settings: com.indigo.mobileobservatory.solar.SolarReconstructionSettings,
        flatFileId: String?): JsonObject = buildJsonObject {
        require(fileId.isNotBlank() && fileId != flatFileId && settings.hasRequiredDispersion)
        require(flatFileId == null || !settings.flat.synthetic && flatFileId.isNotBlank())
        put("type", "solar.reconstruct")
        put("fileId", fileId)
        put("settings", settings.toRemoteSettings())
        flatFileId?.let { put("flatFileId", it) }
    }

    fun solarHistory(operation: String, ids: List<String> = emptyList()): JsonObject = buildJsonObject {
        put("type", "solar.history")
        put("operation", operation)
        put("ids", kotlinx.serialization.json.JsonArray(ids.map { kotlinx.serialization.json.JsonPrimitive(it) }))
    }

    fun solarCancel(): JsonObject = buildJsonObject { put("type", "solar.cancel") }
    fun solarCancelHardware(): JsonObject = buildJsonObject { put("type", "solar.cancelHardware") }
    fun solarPrepareManualTrial(): JsonObject = buildJsonObject { put("type", "solar.manual.prepare") }
    fun solarLeaveManualPreparation(): JsonObject = buildJsonObject { put("type", "solar.manual.leave") }
    fun solarStartManualRecording(): JsonObject = buildJsonObject { put("type", "solar.manual.record") }
    fun solarFinishManualTrial(): JsonObject = buildJsonObject { put("type", "solar.manual.finish") }

    fun deleteRemoteFile(fileId: String): JsonObject = buildJsonObject {
        put("type", "file.delete")
        put("fileId", fileId)
    }

    fun restoreRemoteFile(fileId: String): JsonObject = buildJsonObject {
        put("type", "file.restore")
        put("fileId", fileId)
    }

    fun deleteRemoteTrashFile(fileId: String): JsonObject = buildJsonObject {
        put("type", "file.trash.delete")
        put("fileId", fileId)
    }

    fun renameRemoteFile(fileId: String, stem: String): JsonObject = buildJsonObject {
        put("type", "file.rename")
        put("fileId", fileId)
        put("stem", stem)
    }

    fun filterWheelReset(): JsonObject = buildJsonObject { put("type", "filterWheel.reset") }

    fun setFilterWheelBidirectional(enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "filterWheel.bidirectional.set")
        put("enabled", enabled)
    }

    fun setFilterWheelSlotName(index: Int, name: String): JsonObject = buildJsonObject {
        put("type", "filterWheel.slotName.set")
        put("index", index)
        put("name", name)
    }

    fun setFilterWheelSlotCount(count: Int): JsonObject = buildJsonObject {
        put("type", "filterWheel.slotCount.set")
        put("count", count)
    }

    fun zeroRotator(): JsonObject = buildJsonObject { put("type", "rotator.zero") }

    fun setRotatorReversed(reversed: Boolean): JsonObject = buildJsonObject {
        put("type", "rotator.reversed.set")
        put("reversed", reversed)
    }

    fun setRotatorHold(enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "rotator.hold.set")
        put("enabled", enabled)
    }

    fun setPowerBoxDcOutput(index: Int, enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "powerBox.dc.set")
        put("index", index)
        put("enabled", enabled)
    }

    fun setPowerBoxUsbOutput(index: Int, enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "powerBox.usb.set")
        put("index", index)
        put("enabled", enabled)
    }

    fun setPowerBoxUsbMaster(enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "powerBox.usbMaster.set")
        put("enabled", enabled)
    }

    fun setPowerBoxDewEnabled(index: Int, enabled: Boolean): JsonObject = buildJsonObject {
        put("type", "powerBox.dew.enabled.set")
        put("index", index)
        put("enabled", enabled)
    }

    fun setPowerBoxDewMode(index: Int, mode: String): JsonObject = buildJsonObject {
        put("type", "powerBox.dew.mode.set")
        put("index", index)
        put("mode", mode.uppercase())
    }

    fun setPowerBoxDewPower(index: Int, value: Int): JsonObject = buildJsonObject {
        put("type", "powerBox.dew.power.set")
        put("index", index)
        put("value", value)
    }

    fun solarHoldManualMove(direction: String, token: String, manual: Boolean): JsonObject = buildJsonObject {
        put("type", "solar.manual.hold")
        put("direction", direction.uppercase())
        put("token", token)
        put("manual", manual)
    }

    fun solarReleaseManualMove(token: String): JsonObject = buildJsonObject {
        put("type", "solar.manual.release")
        put("token", token)
    }

    fun solarStartReciprocating(count: Int, deleteSerAfterReconstruction: Boolean = false): JsonObject =
        buildJsonObject {
            put("type", "solar.reciprocating.start")
            put("count", count)
            put("deleteSerAfterReconstruction", deleteSerAfterReconstruction)
        }

    fun connectMainCamera(serialNumber: String): JsonObject = buildJsonObject {
        put("type", "camera.main.connect")
        put("serialNumber", serialNumber)
    }

    fun switchMainCamera(serialNumber: String): JsonObject = buildJsonObject {
        put("type", "camera.main.switch")
        put("serialNumber", serialNumber)
    }

    fun connectGuideCamera(serialNumber: String): JsonObject = buildJsonObject {
        put("type", "guide.camera.connect")
        put("serialNumber", serialNumber)
    }

    fun connectAccessory(destination: String, usbDeviceId: Int, name: String? = null): JsonObject =
        buildJsonObject {
            put("type", "accessory.connect")
            put("destination", destination.uppercase())
            put("usbDeviceId", usbDeviceId)
            if (!name.isNullOrBlank()) put("name", name)
        }

    fun disconnectAccessory(destination: String): JsonObject = buildJsonObject {
        put("type", "accessory.disconnect")
        put("destination", destination.uppercase())
    }

    fun startSimulatedCamera(): JsonObject = buildJsonObject { put("type", "camera.simulated.start") }
    fun stopSimulatedCamera(): JsonObject = buildJsonObject { put("type", "camera.simulated.stop") }

    fun setAutoExposureMode(mode: String): JsonObject = buildJsonObject {
        put("type", "camera.autoExposure.set")
        put("mode", mode.uppercase())
    }

    fun setAwbMode(mode: String): JsonObject = buildJsonObject {
        put("type", "camera.awb.set")
        put("mode", mode.uppercase())
    }

    fun configurePlanetTracking(mode: String, fraction: Double, intervalMs: Int): JsonObject = buildJsonObject {
        put("type", "planetTracking.configure")
        put("mode", mode)
        put("fraction", fraction)
        put("detectionIntervalMs", intervalMs)
    }

    fun armPlanetTracking(): JsonObject = buildJsonObject { put("type", "planetTracking.arm") }

    fun setCameraCfa(mode: String, resetLiveStack: Boolean = false): JsonObject = buildJsonObject {
        put("type", "camera.cfa.set")
        put("mode", mode.uppercase())
        put("resetLiveStack", resetLiveStack)
    }

    fun setRecordFormat(format: String): JsonObject = buildJsonObject {
        put("type", "camera.recordFormat.set")
        put("format", format.uppercase())
    }

    fun setRecordLimit(type: String, value: Int): JsonObject = buildJsonObject {
        put("type", "camera.recordLimit.set")
        put("limitType", type.uppercase())
        put("value", value)
    }

    fun setGuideNativeReadoutMode(id: String) = buildJsonObject {
        put("type", "guide.nativeReadoutMode.set")
        put("id", id)
    }

    fun setGuideRateSidereal(value: Float) = buildJsonObject {
        put("type", "guide.rateSidereal.set")
        put("value", value)
    }

    fun setGuideBacklash(enabled: Boolean) = buildJsonObject {
        put("type", "guide.backlashEnabled.set")
        put("enabled", enabled)
    }

    fun setGuideFocalLength(value: Float) = buildJsonObject {
        put("type", "guide.focalLength.set")
        put("value", value)
    }

    fun setGuideFilter(dec: Boolean, parameters: com.indigo.mobileobservatory.guide.GuideFilterParameters) = buildJsonObject {
        put("type", "guide.filter.set")
        put("dec", dec)
        put("hysteresis", parameters.hysteresis)
        put("slopeWeight", parameters.slopeWeight)
        put("fastSwitch", parameters.fastSwitch)
        put("predictionGain", parameters.predictionGain)
        put("periodSeconds", parameters.periodSeconds)
        put("estimatePeriod", parameters.estimatePeriod)
        put("exposureFactor", parameters.exposureFactor)
    }

    fun setGuideCalibrationSteps(value: Int): JsonObject = buildJsonObject {
        put("type", "guide.calibrationSteps.set")
        put("value", value)
    }

    fun setGuideCalibrationDistance(value: Double): JsonObject = buildJsonObject {
        put("type", "guide.calibrationDistance.set")
        put("value", value)
    }

    fun setGuideCalibrationPulseMs(value: Int): JsonObject = buildJsonObject {
        put("type", "guide.calibrationPulseMs.set")
        put("value", value)
    }

    fun setGuideAlgorithm(algorithm: String): JsonObject = buildJsonObject {
        put("type", "guide.algorithm.set")
        put("algorithm", algorithm.uppercase())
    }

    fun setGuideDecAlgorithm(algorithm: String): JsonObject = buildJsonObject {
        put("type", "guide.decAlgorithm.set")
        put("algorithm", algorithm.uppercase())
    }

    fun setGuideRaAggressiveness(value: Double): JsonObject = buildJsonObject {
        put("type", "guide.raAggressiveness.set")
        put("value", value)
    }

    fun setGuideDecAggressiveness(value: Double): JsonObject = buildJsonObject {
        put("type", "guide.decAggressiveness.set")
        put("value", value)
    }

    fun setGuideMinMovePx(value: Double): JsonObject = buildJsonObject {
        put("type", "guide.minMove.set")
        put("value", value)
    }

    fun setGuideDecMinMovePx(value: Double): JsonObject = buildJsonObject {
        put("type", "guide.decMinMove.set")
        put("value", value)
    }

    fun readMountTime(): JsonObject = buildJsonObject { put("type", "mount.time.read") }
    fun syncMountTime(): JsonObject = buildJsonObject { put("type", "mount.time.sync") }
    fun readMountSite(): JsonObject = buildJsonObject { put("type", "mount.readSite") }

    fun solveAuxiliary(revision: String): JsonObject = buildJsonObject {
        put("type", "pointing.auxiliary.solve")
        put("revision", revision)
    }

    fun pushAuxiliary(
        revision: String, raHours: Double, decDegrees: Double, frame: String, solarBody: String?, tracking: Boolean
    ): JsonObject = buildJsonObject {
        put("type", "pointing.auxiliary.push")
        put("revision", revision)
        put("raHours", raHours)
        put("decDegrees", decDegrees)
        put("frame", frame)
        solarBody?.let { put("solarBody", it) }
        put("tracking", tracking)
    }

    fun startAuxiliaryCenter(
        revision: String, name: String, raHours: Double, decDegrees: Double, frame: String,
        solarBody: String?, secondaryOnly: Boolean, toleranceArcmin: Double?, handoff: Boolean
    ): JsonObject = buildJsonObject {
        put("type", "mount.auxiliaryCenter.start")
        put("confirmed", true)
        put("revision", revision)
        put("name", name)
        put("raHours", raHours)
        put("decDegrees", decDegrees)
        put("frame", frame)
        solarBody?.let { put("solarBody", it) }
        put("axis", if (secondaryOnly) "secondary" else "primary")
        put("goal", if (toleranceArcmin == null) "FIELD" else "PRECISION")
        toleranceArcmin?.let { put("toleranceArcmin", it) }
        put("handoff", handoff)
    }

    fun startPrecisionGoto(
        name: String,
        raHours: Double,
        decDegrees: Double,
        frame: String = "JNOW",
        toleranceArcmin: Double = 5.0,
        settings: MainCenterSettings? = null
    ): JsonObject = buildJsonObject {
        put("type", "mount.precisionGoto.start")
        if (settings != null) put("settings", buildJsonObject {
            put("exposureUs", settings.exposureUs)
            put("searchRadius", settings.searchRadius)
            settings.gain?.let { put("gain", it) }
            settings.focal?.let { put("focal", it) }
            put("blindFallback", settings.blindFallback)
        })
        put("name", name)
        put("raHours", raHours)
        put("decDegrees", decDegrees)
        put("frame", frame.uppercase())
        put("toleranceArcmin", toleranceArcmin)
    }

    fun readSequencePointing() = buildJsonObject { put("type", "sequence.pointing.get") }

    fun readSequenceAltitude(raHours: Double, decDegrees: Double) = buildJsonObject {
        put("type", "sequence.altitude.get")
        put("raHours", raHours)
        put("decDegrees", decDegrees)
    }

    fun readSequenceDocument(revision: Int) = buildJsonObject {
        put("type", "sequence.document.get")
        put("expectedRevision", revision)
    }

    fun setSequenceMode(mode: String, revision: Int) = buildJsonObject {
        put("type", "sequence.mode.set")
        put("mode", mode)
        put("expectedRevision", revision)
    }

    fun writeSequenceDocument(json: String, revision: Int) = buildJsonObject {
        put("type", "sequence.document.set")
        put("centerPolicyReviewed", true)
        put("json", json)
        put("expectedRevision", revision)
    }

    fun saveSequenceTemplate(
        kind: String,
        name: String,
        json: String,
        revision: Int,
        apply: Boolean = false
    ) = buildJsonObject {
        put("type", "sequence.template.save")
        put("kind", kind)
        put("name", name)
        put("json", json)
        put("expectedRevision", revision)
        if (apply) {
            put("apply", true)
            put("centerPolicyReviewed", true)
        }
    }

    fun loadSequenceTemplate(kind: String, name: String, applyRevision: Int? = null): JsonObject = buildJsonObject {
        put("type", "sequence.template.load")
        applyRevision?.let { put("applyRevision", it) }
        put("kind", kind)
        put("name", name)
    }

    fun deleteSequenceTemplate(kind: String, name: String, revision: Int): JsonObject = buildJsonObject {
        put("type", "sequence.template.delete")
        put("kind", kind)
        put("name", name)
        put("expectedRevision", revision)
    }

    fun renameSequenceTemplate(
        kind: String,
        name: String,
        newName: String,
        revision: Int
    ): JsonObject = buildJsonObject {
        put("type", "sequence.template.rename")
        put("kind", kind)
        put("name", name)
        put("newName", newName)
        put("expectedRevision", revision)
    }

    fun mainCameraScan(): JsonObject = buildJsonObject { put("type", "camera.main.scan") }
    fun mainCameraDisconnect(): JsonObject = buildJsonObject { put("type", "camera.main.disconnect") }
    fun guideCameraScan(): JsonObject = buildJsonObject { put("type", "guide.camera.scan") }
    fun guideCameraDisconnect(): JsonObject = buildJsonObject { put("type", "guide.camera.disconnect") }
    fun accessoryScan(): JsonObject = buildJsonObject { put("type", "accessory.scan") }

    fun setRoi(x: Int, y: Int, width: Int, height: Int): JsonObject = buildJsonObject {
        put("type", "camera.roi.set")
        put("x", x)
        put("y", y)
        put("width", width)
        put("height", height)
    }

    fun configureFilterWheel(
        count: Int,
        bidirectional: Boolean,
        slotNames: List<String>
    ): JsonObject = buildJsonObject {
        put("type", "filterWheel.configure")
        put("count", count)
        put("bidirectional", bidirectional)
        put(
            "slotNames",
            kotlinx.serialization.json.JsonArray(
                slotNames.map { kotlinx.serialization.json.JsonPrimitive(it) }
            )
        )
    }

    fun continueLiveStack(): JsonObject = buildJsonObject { put("type", "stack.continue") }
    fun resetLiveStack(): JsonObject = buildJsonObject { put("type", "stack.reset") }

    /** Host-side spectral-line ROI recommendation, computed by the existing Rust path. */
    fun recommendSolarRoi(): JsonObject = buildJsonObject { put("type", "solarRoi.recommend") }

    fun startVirtualObservation(): JsonObject = buildJsonObject {
        put("type", "camera.virtualObservation.start")
    }

    fun stopVirtualObservation(): JsonObject = buildJsonObject {
        put("type", "camera.virtualObservation.stop")
    }

    fun setVirtualPoleError(eastDeg: Double, upDeg: Double): JsonObject = buildJsonObject {
        put("type", "virtualObservation.pole.set")
        put("eastDeg", eastDeg)
        put("upDeg", upDeg)
    }

    fun adjustVirtualPole(eastDeg: Double, upDeg: Double): JsonObject = buildJsonObject {
        put("type", "virtualObservation.pole.adjust")
        put("eastDeg", eastDeg)
        put("upDeg", upDeg)
    }

    fun setVirtualStarsVisible(visible: Boolean): JsonObject = buildJsonObject {
        put("type", "virtualObservation.stars.set")
        put("visible", visible)
    }

    fun queueVirtualFailedSolve(): JsonObject = buildJsonObject {
        put("type", "virtualObservation.failSolve")
    }

    fun setVirtualDecBacklash(milliseconds: Int): JsonObject = buildJsonObject {
        put("type", "virtualObservation.decBacklash.set")
        put("milliseconds", milliseconds)
    }
}
