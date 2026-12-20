package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.astro.FovComputation
import com.indigo.mobileobservatory.astro.SensorAngleComputation
import com.indigo.mobileobservatory.astro.SensorAngleRequest
import com.indigo.mobileobservatory.astro.StarMapFovRequest
import com.indigo.mobileobservatory.astro.StarMapHostFovClient
import com.indigo.mobileobservatory.sequence.SEQUENCE_WIRE_CHAR_LIMIT
import com.indigo.mobileobservatory.sequence.addSequenceNode
import com.indigo.mobileobservatory.sequence.applyDsoSkyTarget
import com.indigo.mobileobservatory.sequence.childItems
import com.indigo.mobileobservatory.sequence.editorJson
import com.indigo.mobileobservatory.sequence.parseEditorNode
import com.indigo.mobileobservatory.solar.SolarHistoryAction
import com.indigo.mobileobservatory.solar.SolarProductFileUi
import com.indigo.mobileobservatory.solar.SolarReconstructionSettings
import com.indigo.mobileobservatory.solar.SolarRunUi
import com.indigo.mobileobservatory.ui.components.RecordLimit
import com.indigo.mobileobservatory.ui.components.RecordLimitType
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.PolarAxisReading
import com.indigo.mobileobservatory.ui.model.ObservatoryCaptureActions
import com.indigo.mobileobservatory.ui.model.ObservatorySolarRoiUi
import com.indigo.mobileobservatory.ui.model.ObservatoryVirtualObservationUi
import com.indigo.mobileobservatory.ui.model.ObservatoryControlActions
import com.indigo.mobileobservatory.ui.model.ObservatoryDeviceCandidate
import com.indigo.mobileobservatory.ui.model.ObservatoryEquipmentActions
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.MountEndpointEdit
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryNavigationActions
import com.indigo.mobileobservatory.ui.model.ObservatoryTaskActions
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import kotlinx.serialization.json.JsonObject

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
        override fun configurePlanetTracking(mode: String, fraction: Double, intervalMs: Int) {
            val current = controller.state.value
            val live = current.snapshot ?: return
            if (!current.canControl || !live.control.isController || !live.camera.connected || live.planet == null) return
            if (live.recording.finalizing || (live.recording.active && mode != "OFF")) return
            controller.sendCommand(RemoteCommands.configurePlanetTracking(mode, fraction, intervalMs))
        }
        override fun armPlanetTracking() {
            val current = controller.state.value
            val live = current.snapshot ?: return
            val panel = live.planet ?: return
            if (!current.canControl || !live.control.isController || !live.camera.connected ||
                live.recording.active || live.recording.finalizing || !panel.mountAvailable ||
                !panel.hasFreshMountTarget || panel.mode.name != "CONTINUOUS" ||
                panel.phase.name !in setOf("ARM", "FAILED")) return
            controller.sendCommand(RemoteCommands.armPlanetTracking())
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

        private fun canControlNow(): Boolean {
            val current = controller.state.value
            return current.canControl && current.snapshot?.control?.isController == true
        }

        override fun solarRoiAvailable(): Boolean? {
            val current = controller.state.value
            val snapshot = current.snapshot ?: return null
            return current.canControl &&
                snapshot.camera.connected &&
                snapshot.camera.supportsRoi &&
                snapshot.camera.solarRoiAvailable
        }

        override fun recommendSolarRoi(onResult: (ObservatorySolarRoiUi?, String?) -> Unit) {
            val current = controller.state.value
            val snapshot = current.snapshot
            if (!canControlNow() || snapshot == null || solarRoiAvailable() != true) {
                onResult(null, "当前无法读取谱线")
                return
            }
            controller.sendForResult(RemoteCommands.recommendSolarRoi()) { result ->
                val roi = result?.let {
                    val x = it.integer("x")
                    val y = it.integer("y")
                    val width = it.integer("width")
                    val height = it.integer("height")
                    if (x != null && y != null && width != null && height != null && width > 0 && height > 0) {
                        ObservatorySolarRoiUi(x, y, width, height)
                    } else null
                }
                if (roi != null) onResult(roi, null) else onResult(null, "未找到谱线")
            }
        }

        override fun virtualObservation(): ObservatoryVirtualObservationUi? {
            val current = controller.state.value
            val snapshot = current.snapshot ?: return null
            val host = snapshot.host
            val busy = current.busyCommand == "camera.virtualObservation.start" ||
                current.busyCommand == "camera.virtualObservation.stop" ||
                host.virtualObservationBusy
            return ObservatoryVirtualObservationUi(
                active = host.virtualObservation,
                busy = busy,
                eastDeg = host.virtualPoleEastDeg ?: 0.0,
                upDeg = host.virtualPoleUpDeg ?: 0.0,
                starsVisible = host.virtualStarsVisible,
                failedSolvesRemaining = host.virtualFailedSolvesRemaining,
                decBacklashMs = host.virtualDecBacklashMs,
                message = host.virtualObservationMessage ?: current.feedback?.takeIf {
                    !it.ok && (it.message.contains("virtual", ignoreCase = true) ||
                        it.message.contains("模拟"))
                }?.message
            )
        }

        override fun startVirtualObservation() {
            if (!canControlNow()) return
            val current = controller.state.value
            if (current.busyCommand?.startsWith("camera.virtualObservation") == true) return
            controller.sendCommand(RemoteCommands.startVirtualObservation())
        }

        override fun stopVirtualObservation() {
            if (!canControlNow()) return
            controller.sendCommand(RemoteCommands.stopVirtualObservation())
        }

        override fun setVirtualPoleError(eastDeg: Double, upDeg: Double) {
            if (!canControlNow() || virtualObservation()?.active != true) return
            controller.sendCommand(RemoteCommands.setVirtualPoleError(eastDeg, upDeg))
        }

        override fun adjustVirtualPole(eastDeg: Double, upDeg: Double) {
            if (!canControlNow() || virtualObservation()?.active != true) return
            controller.sendCommand(RemoteCommands.adjustVirtualPole(eastDeg, upDeg))
        }

        override fun setVirtualStarsVisible(visible: Boolean) {
            if (!canControlNow() || virtualObservation()?.active != true) return
            controller.sendCommand(RemoteCommands.setVirtualStarsVisible(visible))
        }

        override fun queueVirtualFailedSolve() {
            if (!canControlNow() || virtualObservation()?.active != true) return
            controller.sendCommand(RemoteCommands.queueVirtualFailedSolve())
        }

        override fun setVirtualDecBacklash(milliseconds: Int) {
            if (!canControlNow() || virtualObservation()?.active != true) return
            controller.sendCommand(RemoteCommands.setVirtualDecBacklash(milliseconds.coerceIn(0, 10_000)))
        }
    }
    val mount = object : ObservatoryMountActions, StarMapHostFovClient {
        // Re-evaluate the live snapshot, not the composable's last rendered button state.
        private fun current(): ObservatoryMountUi? {
            val state = controller.state.value
            return state.snapshot?.let { mapMount(it, state) }?.takeIf { it.authorized }
        }

        private fun changeMotion(command: JsonObject, supported: (ObservatoryMountUi) -> Boolean) {
            val mount = current() ?: return
            if (mount.canChangeMotion && supported(mount)) controller.sendCommand(command)
        }

        override fun connectMount() {
            if (current()?.canConfigure == true) controller.sendCommand(RemoteCommands.connectMount())
        }
        override fun cancelMountConnection() {
            if (current()?.canCancelConnection == true) controller.sendCommand(RemoteCommands.cancelMountConnection())
        }
        override fun setMountReadOnly(readOnly: Boolean) {
            if (current()?.canToggleReadOnly != true) return
            if (readOnly) controller.stopManualMove()
            controller.sendCommand(RemoteCommands.setMountReadOnly(readOnly))
        }
        override fun setMountTransport(transport: String) {
            submitSetup(buildList {
                add(RemoteCommands.setMountTransport(transport))
                when (transport) {
                    "USB_SERIAL" -> add(RemoteCommands.scanMountUsb())
                    "BLUETOOTH" -> add(RemoteCommands.scanMountBluetooth())
                    "SYNSCAN_WIFI" -> add(RemoteCommands.setMountProtocol("SKYWATCHER"))
                }
            })
        }
        override fun setMountProtocol(protocol: String) {
            submitSetup(listOf(RemoteCommands.setMountProtocol(protocol)))
        }
        override fun editMountEndpoint(edit: MountEndpointEdit) {
            submitSetup(RemoteCommands.editMountEndpoint(edit), edit.transport)
        }
        private fun submitSetup(
            commands: List<JsonObject>,
            transport: String? = null
        ) {
            val session = controller.state.value
            val epoch = session.snapshot?.control?.epoch ?: return
            fun submit(index: Int) {
                val command = commands.getOrNull(index) ?: return
                val current = controller.state.value
                val snapshot = current.snapshot ?: return
                val ui = mapMount(snapshot, current)
                if (!ui.canConfigure || current.connectedAtMs != session.connectedAtMs ||
                    current.baseUrl != session.baseUrl || snapshot.control.epoch != epoch ||
                    (transport != null && ui.setup?.transport != transport)
                ) return
                controller.sendCommand(command) { submit(index + 1) }
            }
            submit(0)
        }
        override fun setSkyWatcherMode(mode: String) {
            submitSetup(listOf(RemoteCommands.setSkyWatcherMode(mode)), "SYNSCAN_WIFI")
        }
        override fun setMountUsbDevice(deviceId: Int) {
            submitSetup(listOf(RemoteCommands.setMountUsbDevice(deviceId)), "USB_SERIAL")
        }
        override fun setMountBluetoothDevice(address: String) {
            submitSetup(listOf(RemoteCommands.setMountBluetoothDevice(address)), "BLUETOOTH")
        }
        override fun scanMountBluetooth() {
            submitSetup(listOf(RemoteCommands.scanMountBluetooth()), "BLUETOOTH")
        }
        override fun disconnectMount() {
            if (current()?.canDisconnect == true) controller.sendCommand(RemoteCommands.disconnectMount())
        }
        override fun scanMount() {
            submitSetup(listOf(RemoteCommands.scanMountUsb()), "USB_SERIAL")
        }
        override fun goto(name: String, raHours: Double, decDegrees: Double, frame: String) {
            changeMotion(RemoteCommands.mountGoto(name, raHours, decDegrees, frame)) { it.canGoto }
        }
        override fun sync(name: String, raHours: Double, decDegrees: Double, frame: String) {
            changeMotion(RemoteCommands.mountSync(name, raHours, decDegrees, frame)) { it.canSync }
        }
        override fun startPrecisionGoto(
            name: String,
            raHours: Double,
            decDegrees: Double,
            frame: String,
            toleranceArcmin: Double
        ) {
            changeMotion(RemoteCommands.startPrecisionGoto(name, raHours, decDegrees, frame, toleranceArcmin)) { it.canGoto }
        }
        override fun setTracking(enabled: Boolean) {
            changeMotion(RemoteCommands.setMountTracking(enabled)) { it.canTrack }
        }
        override fun setTrackingRate(rate: String) {
            changeMotion(RemoteCommands.setMountTrackingRate(rate)) { it.canTrack }
        }
        override fun setSlewRate(rate: String) {
            changeMotion(RemoteCommands.setMountSlewRate(rate)) { it.canSetSlewRate }
        }
        override fun goHome() {
            changeMotion(RemoteCommands.mountHome()) { it.canHome }
        }
        override fun setHomeHere() {
            changeMotion(RemoteCommands.setMountHome()) { it.canSetHome }
        }
        override fun stopMountMotion() {
            controller.stopManualMove()
            if (current()?.canStopMotion == true) controller.sendCommand(RemoteCommands.mountStop())
        }
        override fun startManualMove(direction: String) {
            if (current()?.canStartManualMove == true) controller.startManualMove(direction)
        }
        override fun stopManualMove() {
            controller.stopManualMove()
        }
        override fun stopManualMove(direction: String) {
            if (controller.state.value.manualDirection == direction) controller.stopManualMove()
        }
        override fun readMountCoordinates() {
            val ui = current() ?: return
            if (ui.canRead && ui.canReadCoordinates) controller.sendCommand(RemoteCommands.readMountCoordinates())
        }
        override fun readMountSite() {
            val ui = current() ?: return
            if (ui.canRead && ui.canReadSite) controller.sendCommand(RemoteCommands.readMountSite())
        }
        override fun setMountSite(latitudeDeg: Double, longitudeDeg: Double) {
            if (current()?.canSubmitSite == true) controller.sendCommand(RemoteCommands.setMountSite(latitudeDeg, longitudeDeg))
        }
        override fun readMountTime() {
            val ui = current() ?: return
            if (ui.canRead && ui.canReadTime) controller.sendCommand(RemoteCommands.readMountTime())
        }
        override fun syncMountTime() {
            changeMotion(RemoteCommands.syncMountTime()) { it.canWriteTime }
        }
        override fun selectTarget(target: ObservatoryTargetUi) {
            if (current() != null) controller.sendCommand(RemoteCommands.setTargetName(target.name))
        }
        override fun clearTarget() {
            if (current() != null) controller.sendCommand(RemoteCommands.setTargetName(null))
        }
        override fun setTargetQuery(query: String) = controller.setTargetQuery(query)

        override suspend fun computeStarMapFov(
            request: StarMapFovRequest
        ): FovComputation? = controller.computeStarMapFov(request)

        override suspend fun computeSensorAngle(
            request: SensorAngleRequest
        ): SensorAngleComputation? = controller.computeSensorAngle(request)
    }
    val guide = object : ObservatoryGuideActions {
        override fun setNativeReadoutMode(id: String) {
            controller.sendCommand(RemoteCommands.setGuideNativeReadoutMode(id))
        }
        override fun setGuideRateSidereal(value: Float) {
            controller.sendCommand(RemoteCommands.setGuideRateSidereal(value))
        }
        override fun setBacklashEnabled(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setGuideBacklash(enabled))
        }
        override fun setFocalLength(value: Float) {
            controller.sendCommand(RemoteCommands.setGuideFocalLength(value))
        }
        override fun setFilterParameters(dec: Boolean, parameters: com.indigo.mobileobservatory.guide.GuideFilterParameters) {
            controller.sendCommand(RemoteCommands.setGuideFilter(dec, parameters))
        }
        override fun connectGuideCamera(serialNumber: String) {
            controller.sendCommand(RemoteCommands.connectGuideCamera(serialNumber))
        }
        override fun disconnectGuideCamera() {
            controller.sendCommand(RemoteCommands.guideCameraDisconnect())
        }
        override fun scanGuideCamera() {
            controller.sendCommand(RemoteCommands.guideCameraScan())
        }
        override fun setExposureRunning(enabled: Boolean) {
            controller.sendCommand(RemoteCommands.setGuideExposureRunning(enabled))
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
        override fun clearHistory() {
            controller.sendCommand(RemoteCommands.clearGuideHistory())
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
        override fun startSequence(expectedRevision: Int?) {
            controller.sendCommand(RemoteCommands.startSequence(expectedRevision = expectedRevision))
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
        override fun configureSequence(draft: com.indigo.mobileobservatory.sequence.SimpleSequenceDraft, expectedRevision: Int?) {
            controller.sendCommand(encodeSimpleDraft(draft, expectedRevision))
        }
        override fun readSequencePointing(onRead: (Double, Double) -> Unit) {
            controller.sendForResult(RemoteCommands.readSequencePointing()) { result ->
                val ra = result?.dbl("raHours") ?: return@sendForResult
                val dec = result.dbl("decDegrees") ?: return@sendForResult
                if (ra in 0.0..24.0 && dec in -90.0..90.0) onRead(ra, dec)
            }
        }
        override fun readSequenceAltitude(raHours: Double, decDegrees: Double, onRead: (List<Double>) -> Unit) {
            controller.sendForResult(RemoteCommands.readSequenceAltitude(raHours, decDegrees)) { result ->
                result?.arr("altitude")?.mapNotNull { it.toString().toDoubleOrNull()?.takeIf(Double::isFinite) }
                    ?.let(onRead)
            }
        }
        override fun readSequenceDocument(revision: Int, onRead: (String) -> Unit) {
            controller.sendForResult(RemoteCommands.readSequenceDocument(revision)) { result ->
                if (result?.integer("revision") == revision) result.str("json")?.let(onRead)
            }
        }
        override fun setSequenceMode(mode: String, revision: Int) {
            controller.sendCommand(RemoteCommands.setSequenceMode(mode, revision))
        }
        override fun writeSequenceDocument(json: String, revision: Int, onSaved: (Int) -> Unit) {
            controller.sendForResult(RemoteCommands.writeSequenceDocument(json, revision)) {
                it?.integer("revision")?.let(onSaved)
            }
        }
        override fun saveSequenceTemplate(kind: String, name: String, json: String, revision: Int, onSaved: (Int) -> Unit) {
            controller.sendForResult(RemoteCommands.saveSequenceTemplate(kind, name, json, revision)) {
                it?.integer("revision")?.let(onSaved)
            }
        }
        override fun readSequenceSnippet(kind: String, name: String, onRead: (String) -> Unit) {
            controller.sendForResult(RemoteCommands.loadSequenceTemplate(kind, name)) { it?.str("json")?.let(onRead) }
        }
        override fun loadSequenceTemplate(kind: String, name: String, applyRevision: Int?) {
            controller.sendCommand(RemoteCommands.loadSequenceTemplate(kind, name, applyRevision))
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
        override suspend fun changeStackRoi(edit: com.indigo.mobileobservatory.stacking.LiveStackEdit) =
            controller.requestStackRoi(edit) != null
        override suspend fun planStackRoi(edit: com.indigo.mobileobservatory.stacking.LiveStackEdit) =
            controller.requestStackRoi(edit)?.roiPlan()
        override fun editLiveStack(edit: com.indigo.mobileobservatory.stacking.LiveStackEdit) {
            controller.sendCommand(edit.toCommandJson())
        }
        override fun setLiveStackTarget(target: String, resetConfirmed: Boolean) {
            controller.sendCommand(RemoteCommands.setLiveStackTarget(target, resetConfirmed))
        }
        override fun openLiveStack() = navigation.openLiveStack()
        override fun openPostStack() = navigation.openPostStack()
        override fun captureAndSolveCurrentFrame(
            focalLengthMm: Double?,
            pixelSizeUm: Double?,
            fovHeightDeg: Double?,
            fovWidthDeg: Double?,
            blindFallback: Boolean,
            searchRadiusDeg: Double?,
            useMountHint: Boolean
        ) {
            controller.sendCommand(
                RemoteCommands.captureAndSolveCurrentFrame(
                    focalLengthMm = focalLengthMm,
                    pixelSizeUm = pixelSizeUm,
                    useMountHint = useMountHint,
                    searchRadiusDeg = searchRadiusDeg ?: 30.0,
                    blindFallback = blindFallback
                )
            )
        }
        override fun captureAndSolveCurrentFrameForPushTo(
            focalLengthMm: Double?,
            pixelSizeUm: Double?,
            blindFallback: Boolean,
            searchRadiusDeg: Double?,
            useMountHint: Boolean,
            onStarted: (Long) -> Unit,
            onUnconfirmed: (String?) -> Unit
        ) {
            val currentState = controller.state.value
            if (!currentState.canControl || currentState.snapshot?.supports("plate.solve") != true) {
                onUnconfirmed(null)
                return
            }
            controller.sendForResult(
                RemoteCommands.captureAndSolveCurrentFrame(
                    focalLengthMm = focalLengthMm,
                    pixelSizeUm = pixelSizeUm,
                    useMountHint = useMountHint,
                    searchRadiusDeg = searchRadiusDeg ?: 30.0,
                    blindFallback = blindFallback
                )
            ) { result ->
                val sequence = result?.long("sequence")?.takeIf { it > 0L }
                if (sequence != null) onStarted(sequence) else onUnconfirmed(null)
            }
        }
        override fun solveHostFile(
            fileId: String,
            focalLengthMm: Double?,
            pixelSizeUm: Double?,
            fovHeightDeg: Double?,
            fovWidthDeg: Double?,
            blindFallback: Boolean,
            searchRadiusDeg: Double?,
            useMountHint: Boolean
        ) {
            controller.sendCommand(
                RemoteCommands.plateSolveHostFile(
                    fileId = fileId,
                    focalLengthMm = focalLengthMm,
                    pixelSizeUm = pixelSizeUm,
                    useMountHint = useMountHint,
                    searchRadiusDeg = searchRadiusDeg ?: 30.0,
                    blindFallback = blindFallback
                )
            )
        }
        override fun capturePolarSolve(
            focalLengthMm: Double, pixelSizeUm: Double, exposureUs: Double?, onAccepted: (Long) -> Unit
        ) {
            controller.sendForResult(RemoteCommands.capturePolarSolve(focalLengthMm, pixelSizeUm, exposureUs)) {
                it?.long("sequence")?.let(onAccepted)
            }
        }

        override fun calculatePolarAxis(
            samples: List<Long>, latitude: Double, longitude: Double, onResult: (PolarAxisReading) -> Unit
        ) {
            controller.sendForResult(RemoteCommands.calculatePolarAxis(samples, latitude, longitude)) { data ->
                data?.polarReading()?.let(onResult)
            }
        }
        override fun startPolarWorkflow(request: com.indigo.mobileobservatory.ui.model.PolarWorkflowRequest) =
            controller.startPolarWorkflow(RemoteCommands.polarWorkflow(request))
        override fun stopPolarWorkflow(displayedSequence: Long?) = controller.stopPolarWorkflow(displayedSequence)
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
        override fun solarReconstruct(sourceId: String, settings: SolarReconstructionSettings, flatId: String?) {
            controller.sendCommand(RemoteCommands.solarReconstruct(sourceId, settings, flatId))
        }
        override suspend fun stackRecordings() = controller.serRecordings(includePser = true)
        override suspend fun solarRecordings() = controller.serRecordings()
        override fun solarDownload(file: SolarProductFileUi) {
            controller.downloadFile(RemoteFileEntry(file.fileId, file.name, file.name, file.scope,
                file.kind, file.size, file.modifiedMs))
        }
        override fun solarHistory(ids: List<String>, onLoaded: (List<SolarRunUi>, List<SolarRunUi>) -> Unit) {
            val operation = if (ids.isEmpty()) "LIST" else "DETAIL"
            controller.sendForResult(RemoteCommands.solarHistory(operation, ids)) { result ->
                if (result != null) onLoaded(result.solarRuns("runs"), result.solarRuns("trash"))
            }
        }
        override fun solarUpdateHistory(ids: List<String>, action: SolarHistoryAction) {
            controller.sendCommand(RemoteCommands.solarHistory(action.name, ids))
        }
        override fun solarCancel() {
            controller.stopSolarManualMove()
            controller.sendCommand(RemoteCommands.solarCancel())
        }
        override fun solarCancelHardware() {
            controller.stopSolarManualMove()
            controller.sendCommand(RemoteCommands.solarCancelHardware())
        }
        override fun solarPrepareManualTrial() {
            controller.sendCommand(RemoteCommands.solarPrepareManualTrial())
        }
        override fun solarLeaveManualPreparation() {
            controller.stopSolarManualMove()
            controller.sendCommand(RemoteCommands.solarLeaveManualPreparation())
        }
        override fun solarStartManualRecording() {
            controller.sendCommand(RemoteCommands.solarStartManualRecording())
        }
        override fun solarFinishManualTrial() {
            controller.stopSolarManualMove()
            controller.sendCommand(RemoteCommands.solarFinishManualTrial())
        }
        override fun solarFinishTrial() {
            controller.sendCommand(RemoteCommands.solarFinishTrial())
        }
        override fun solarTestMountMotion(direction: String) {
            controller.sendCommand(RemoteCommands.solarTestMountMotion(direction))
        }
        override fun solarStartReciprocating(count: Int, deleteSerAfterReconstruction: Boolean) {
            controller.sendCommand(RemoteCommands.solarStartReciprocating(count, deleteSerAfterReconstruction))
        }
        override fun solarStartManualMove(direction: String) {
            controller.startSolarManualMove(direction)
        }
        override fun solarStopManualMove() {
            controller.stopSolarManualMove()
        }
        override fun addToSequence(target: ObservatoryTargetUi) {
            val current = controller.state.value
            val snapshot = current.snapshot ?: return
            if (!current.canControl || !snapshot.control.isController) return
            val sequence = snapshot.sequence
            val revision = sequence.revision ?: return
            if (sequence.active || sequence.locked) return
            when (sequence.mode.lowercase()) {
                "advanced" -> controller.sendForResult(RemoteCommands.readSequenceDocument(revision)) { result ->
                    val json = result?.str("json") ?: return@sendForResult
                    val live = controller.state.value
                    if (!live.canControl || live.snapshot?.control?.isController != true) return@sendForResult
                    val updated = addTargetToAdvancedSequence(json, target) ?: return@sendForResult
                    controller.sendForResult(RemoteCommands.writeSequenceDocument(updated, revision)) {}
                }
                "simple" -> sequenceAddTargetCommand(sequence, target, revision)?.let { controller.sendCommand(it) }
            }
        }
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
                "mount" -> mount.connectMount()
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
                "mount" -> mount.disconnectMount()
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
        override fun importMedia() = controller.importMedia()
        override fun cancelImport() = controller.cancelMediaImport()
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
            controller.findEntry(item.id)?.let { controller.openMediaPreview(it) }
        }
        override fun previewFrame(item: ObservatoryMediaItem, index: Int) {
            controller.findEntry(item.id)?.let { controller.openMediaPreview(it, index) }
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
        override fun edit(item: ObservatoryMediaItem) {
            if (controller.state.value.canControl) navigation.openMediaEditor(item)
        }
        override fun postStack(item: ObservatoryMediaItem) {
            if (controller.state.value.canControl && item.kind.uppercase() in setOf("SER", "PSER"))
                navigation.openPostStackFile(item)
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

private const val SEQUENCE_TARGET_TITLE_MAX = 80

private fun ObservatoryTargetUi.validSequenceTargetName(): String? {
    if (raHours !in 0.0..24.0 || decDegrees !in -90.0..90.0) return null
    return name.trim().takeIf { it.isNotEmpty() && it.length <= SEQUENCE_TARGET_TITLE_MAX }
}

/**
 * Simple edits keep one primary target. Adding from the target library replaces it,
 * matching the native SequenceRuntime.addTarget behavior.
 */
internal fun sequenceAddTargetCommand(
    sequence: RemoteSequenceInfo,
    target: ObservatoryTargetUi,
    revision: Int
): JsonObject? {
    if (sequence.active || sequence.locked || !sequence.mode.equals("simple", ignoreCase = true)) return null
    val title = target.validSequenceTargetName() ?: return null
    val draft = sequence.draft ?: return null
    return encodeSimpleDraft(
        draft.copy(
            title = title,
            raHours = target.raHours,
            decDegrees = target.decDegrees,
            positionAngleDeg = 0.0,
            targets = emptyList()
        ),
        revision
    )
}

/**
 * Advanced edits append a target node under the existing TargetAreaContainer and
 * preserve every other node, reference and unknown field of the Host document.
 */
internal fun addTargetToAdvancedSequence(json: String, target: ObservatoryTargetUi): String? {
    val title = target.validSequenceTargetName() ?: return null
    val root = runCatching { parseEditorNode(json) }.getOrNull() ?: return null
    if (root.className != "SequenceRootContainer") return null
    val area = root.childItems().firstOrNull { it.className == "TargetAreaContainer" } ?: return null
    val areaId = area.id ?: return null
    if (!addSequenceNode(root, areaId, "DeepSkyObjectContainer")) return null
    val targetId = area.childItems().lastOrNull()?.id ?: return null
    if (!applyDsoSkyTarget(root, targetId, title, target.raHours, target.decDegrees, 0.0)) return null
    return root.editorJson().takeIf { it.length <= SEQUENCE_WIRE_CHAR_LIMIT }
}
