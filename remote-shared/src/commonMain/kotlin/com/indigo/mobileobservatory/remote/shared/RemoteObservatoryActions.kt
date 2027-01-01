package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.screens.MainCenterSettings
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
import com.indigo.mobileobservatory.ui.model.AuxiliaryPointingUi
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
import com.indigo.mobileobservatory.ui.model.sequenceAllowsEditing
import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.ui.screens.mediaItemIsFile
import com.indigo.mobileobservatory.ui.screens.mediaItemIsSequenceGroup
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

fun remoteObservatoryActions(
    controller: RemoteWorkspaceController,
    navigation: ObservatoryNavigationActions,
    recordField: () -> Boolean = { false }
): ObservatoryActions {
    fun sequenceBusyBlocks(
        state: RemoteUiState,
        allowReadOnlyBusy: Boolean
    ): Boolean {
        val busy = state.busyCommand ?: return false
        if (!busy.startsWith("sequence.")) return false
        if (!allowReadOnlyBusy) return true
        // A template load can also apply a template, so it stays a blocking write.
        return busy != "sequence.altitude.get" &&
            busy != "sequence.document.get" &&
            busy != "sequence.pointing.get"
    }

    fun sequenceGuardAllows(
        state: RemoteUiState,
        requiredMode: String? = null,
        allowReadOnlyBusy: Boolean = false
    ): Boolean {
        val snapshot = state.snapshot ?: return false
        val sequence = snapshot.sequence
        return sequenceAllowsEditing(
            canControl = state.canControl && snapshot.control.isController,
            sequenceCapability = snapshot.supports("sequence.simple"),
            revision = sequence.revision,
            active = sequence.active,
            locked = sequence.locked,
            applying = sequenceBusyBlocks(state, allowReadOnlyBusy),
            requiresSkip = sequence.requiresSkip,
            phase = sequence.phase,
            mode = sequence.mode,
            requiredMode = requiredMode
        )
    }

    fun guardSequenceAction(
        state: RemoteUiState,
        requiredMode: String? = null,
        joining: Boolean = false,
        revision: Int? = null,
        allowReadOnlyBusy: Boolean = false
    ): Boolean {
        val snapshot = state.snapshot ?: return false
        if (!state.canControl || !snapshot.control.isController) return false
        if (sequenceGuardAllows(state, requiredMode, allowReadOnlyBusy) &&
            (revision == null || snapshot.sequence.revision == revision)
        ) return true
        val sequence = snapshot.sequence
        val message = when {
            !snapshot.supports("sequence.simple") ->
                if (joining) "当前主机不支持加入序列" else "当前主机不支持序列操作"
            sequence.revision == null -> "序列尚未就绪，请稍后重试"
            sequence.requiresSkip ->
                if (joining) "序列需要跳过失败项，暂不能加入" else "序列需要跳过失败项，暂不能编辑"
            sequence.phase.equals("interrupted", ignoreCase = true) -> "序列已中断，请先处理"
            sequence.active || sequence.locked -> "序列运行或锁定中，暂不能操作"
            sequenceBusyBlocks(state, allowReadOnlyBusy) -> "序列正在更新，请稍后重试"
            requiredMode != null && !sequence.mode.equals(requiredMode, ignoreCase = true) ->
                if (joining) "当前序列模式不支持加入目标" else "当前序列模式不支持此操作"
            revision != null && sequence.revision != revision -> "序列已变化，请重试"
            else -> if (joining) "当前序列模式不支持加入目标" else "当前序列模式不支持此操作"
        }
        controller.publishFeedback(false, message)
        return false
    }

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

        private fun hasCapability(name: String): Boolean =
            controller.state.value.snapshot?.supports(name) == true

        override fun solarRoiAvailable(): Boolean? {
            val current = controller.state.value
            val snapshot = current.snapshot ?: return null
            if (!snapshot.supports("solar.roi")) return false
            return current.canControl &&
                snapshot.camera.connected &&
                snapshot.camera.supportsRoi &&
                snapshot.camera.solarRoiAvailable
        }

        override fun recommendSolarRoi(onResult: (ObservatorySolarRoiUi?, String?) -> Unit) {
            val current = controller.state.value
            val snapshot = current.snapshot
            if (!canControlNow() || snapshot == null || !snapshot.supports("solar.roi") ||
                solarRoiAvailable() != true
            ) {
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
            if (!snapshot.supports("camera.virtualObservation")) return null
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
            if (!canControlNow() || !hasCapability("camera.virtualObservation")) return
            val virtual = virtualObservation() ?: return
            if (virtual.active || virtual.busy) return
            controller.sendCommand(RemoteCommands.startVirtualObservation())
        }

        override fun stopVirtualObservation() {
            if (!canControlNow() || !hasCapability("camera.virtualObservation")) return
            val virtual = virtualObservation() ?: return
            if (!virtual.active || virtual.busy) return
            controller.sendCommand(RemoteCommands.stopVirtualObservation())
        }

        private fun activeVirtualObservation(): ObservatoryVirtualObservationUi? {
            if (!canControlNow() || !hasCapability("camera.virtualObservation")) return null
            val virtual = virtualObservation() ?: return null
            return virtual.takeIf { it.active && !it.busy }
        }

        override fun setVirtualPoleError(eastDeg: Double, upDeg: Double) {
            if (activeVirtualObservation() == null) return
            controller.sendCommand(RemoteCommands.setVirtualPoleError(eastDeg, upDeg))
        }

        override fun adjustVirtualPole(eastDeg: Double, upDeg: Double) {
            if (activeVirtualObservation() == null) return
            controller.sendCommand(RemoteCommands.adjustVirtualPole(eastDeg, upDeg))
        }

        override fun setVirtualStarsVisible(visible: Boolean) {
            if (activeVirtualObservation() == null) return
            controller.sendCommand(RemoteCommands.setVirtualStarsVisible(visible))
        }

        override fun queueVirtualFailedSolve() {
            if (activeVirtualObservation() == null) return
            controller.sendCommand(RemoteCommands.queueVirtualFailedSolve())
        }

        override fun setVirtualDecBacklash(milliseconds: Int) {
            if (activeVirtualObservation() == null) return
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
        override fun startAuxiliaryCenter(
            source: AuxiliaryPointingUi, target: ObservatoryTargetUi, secondaryOnly: Boolean, toleranceArcmin: Double?
        ): Boolean {
            val mount = current() ?: return false
            val offer = (if (secondaryOnly) source.secondary else source.primary) ?: return false
            if (!mount.canChangeMotion || !mount.canGoto || !target.hasPosition || mount.auxiliary != source ||
                offer.issue != null || (toleranceArcmin == null && !offer.eyepiece)) return false
            controller.sendCommand(RemoteCommands.startAuxiliaryCenter(
                source.revision, target.name, target.raHours, target.decDegrees, target.frame,
                target.solarBody, secondaryOnly, toleranceArcmin, offer.handoff
            ))
            return true
        }
        override fun startPrecisionGoto(
            name: String,
            raHours: Double,
            decDegrees: Double,
            frame: String,
            toleranceArcmin: Double,
            settings: MainCenterSettings?
        ) {
            changeMotion(RemoteCommands.startPrecisionGoto(name, raHours, decDegrees, frame, toleranceArcmin, settings)) {
                it.canGoto && (settings == null || it.canSetMainCenterSettings)
            }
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
        private fun canGuideControl(): Boolean {
            val current = controller.state.value
            return current.canControl && current.snapshot?.supports("guide.control") == true
        }

        private fun canGuideSettings(): Boolean {
            val current = controller.state.value
            return current.canControl && current.snapshot?.supports("guide.cameraSettings") == true
        }

        private fun guideAvailable(): Boolean = canGuideControl() || canGuideSettings()

        override fun setNativeReadoutMode(id: String) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideNativeReadoutMode(id))
        }
        override fun setGuideRateSidereal(value: Float) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideRateSidereal(value))
        }
        override fun setBacklashEnabled(enabled: Boolean) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideBacklash(enabled))
        }
        override fun setFocalLength(value: Float) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideFocalLength(value))
        }
        override fun setFilterParameters(dec: Boolean, parameters: com.indigo.mobileobservatory.guide.GuideFilterParameters) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideFilter(dec, parameters))
        }
        override fun connectGuideCamera(serialNumber: String) {
            if (guideAvailable()) controller.sendCommand(RemoteCommands.connectGuideCamera(serialNumber))
        }
        override fun disconnectGuideCamera() {
            if (guideAvailable()) controller.sendCommand(RemoteCommands.guideCameraDisconnect())
        }
        override fun scanGuideCamera() {
            if (guideAvailable()) controller.sendCommand(RemoteCommands.guideCameraScan())
        }
        override fun setExposureRunning(enabled: Boolean) {
            if (canGuideControl()) controller.sendCommand(RemoteCommands.setGuideExposureRunning(enabled))
        }
        override fun startGuiding() {
            if (canGuideControl()) controller.sendCommand(RemoteCommands.startGuiding())
        }
        override fun stopGuiding() {
            if (canGuideControl()) controller.sendCommand(RemoteCommands.setGuideRunning(false))
        }
        override fun startCalibration() {
            if (canGuideControl()) controller.sendCommand(RemoteCommands.startGuideCalibration())
        }
        override fun clearHistory() {
            if (canGuideControl()) controller.sendCommand(RemoteCommands.clearGuideHistory())
        }
        override fun clearCalibration() {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.clearGuideCalibration())
        }
        override fun autoSelectStar() {
            if (canGuideControl()) controller.sendCommand(RemoteCommands.autoSelectGuideStar())
        }
        override fun selectStar(x: Double, y: Double) {
            if (canGuideControl()) controller.sendCommand(RemoteCommands.selectGuideStar(x, y))
        }
        override fun setExposure(us: Float) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideExposure(us.toDouble()))
        }
        override fun setGain(value: Float) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideGain(value.toDouble()))
        }
        override fun setPixelFormat(format: String) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuidePixelFormat(format))
        }
        override fun setReadoutMode(mode: String) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideReadoutMode(mode))
        }
        override fun setMultiStar(enabled: Boolean) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideMultiStar(enabled))
        }
        override fun setCalibrationSteps(value: Int) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideCalibrationSteps(value))
        }
        override fun setCalibrationDistance(value: Double) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideCalibrationDistance(value))
        }
        override fun setCalibrationPulseMs(value: Int) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideCalibrationPulseMs(value))
        }
        override fun setAlgorithm(algorithm: String) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideAlgorithm(algorithm))
        }
        override fun setDecAlgorithm(algorithm: String) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideDecAlgorithm(algorithm))
        }
        override fun setRaAggressiveness(value: Double) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideRaAggressiveness(value))
        }
        override fun setDecAggressiveness(value: Double) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideDecAggressiveness(value))
        }
        override fun setMinMovePx(value: Double) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideMinMovePx(value))
        }
        override fun setDecMinMovePx(value: Double) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideDecMinMovePx(value))
        }
        override fun setReverseRa(enabled: Boolean) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideReverseRa(enabled))
        }
        override fun setReverseDec(enabled: Boolean) {
            if (canGuideSettings()) controller.sendCommand(RemoteCommands.setGuideReverseDec(enabled))
        }
    }
    val tasks = object : ObservatoryTaskActions {
        override fun startSequence(expectedRevision: Int?) {
            val supports = controller.state.value.snapshot?.supports(AUXILIARY_POINTING) == true
            controller.sendCommand(RemoteCommands.startSequence(
                expectedRevision = expectedRevision, centerPolicyReviewed = supports
            ))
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
            val current = controller.state.value
            if (!guardSequenceAction(current, requiredMode = "simple", revision = expectedRevision)) return
            controller.sendCommand(encodeSimpleDraft(draft, expectedRevision))
        }
        override fun readSequencePointing(onRead: (Double, Double) -> Unit) {
            val current = controller.state.value
            val revision = current.snapshot?.sequence?.revision
            if (!guardSequenceAction(
                    current,
                    requiredMode = "advanced",
                    allowReadOnlyBusy = true
                )
            ) return
            controller.sendForResult(RemoteCommands.readSequencePointing()) { result ->
                val live = controller.state.value
                if (!guardSequenceAction(
                        live,
                        requiredMode = "advanced",
                        revision = revision,
                        allowReadOnlyBusy = true
                    )
                ) {
                    return@sendForResult
                }
                val ra = result?.dbl("raHours") ?: return@sendForResult
                val dec = result.dbl("decDegrees") ?: return@sendForResult
                if (ra in 0.0..24.0 && dec in -90.0..90.0) onRead(ra, dec)
            }
        }
        override fun readSequenceAltitude(raHours: Double, decDegrees: Double, onRead: (List<Double>) -> Unit) {
            controller.sendForResult(RemoteCommands.readSequenceAltitude(raHours, decDegrees)) { result ->
                onRead(parseAltitudeCurve(result?.arr("altitude")))
            }
        }
        override fun readSequenceDocument(revision: Int, onRead: (String) -> Unit) {
            val current = controller.state.value
            if (!guardSequenceAction(
                    current,
                    requiredMode = "advanced",
                    revision = revision,
                    allowReadOnlyBusy = true
                )
            ) return
            controller.sendForResult(RemoteCommands.readSequenceDocument(revision)) { result ->
                val live = controller.state.value
                if (!guardSequenceAction(
                        live,
                        requiredMode = "advanced",
                        revision = revision,
                        allowReadOnlyBusy = true
                    )
                ) return@sendForResult
                if (result?.integer("revision") == revision) result.str("json")?.let(onRead)
            }
        }
        override fun setSequenceMode(mode: String, revision: Int) {
            val current = controller.state.value
            if (!guardSequenceAction(current, revision = revision)) return
            val normalized = mode.lowercase()
            val snapshot = current.snapshot ?: return
            if (normalized !in setOf("simple", "advanced", "import")) {
                controller.publishFeedback(false, "当前序列模式不支持此操作")
                return
            }
            if (normalized != "simple" && !snapshot.sequence.treeEditor) {
                controller.publishFeedback(false, "当前主机不支持高级序列")
                return
            }
            controller.sendCommand(RemoteCommands.setSequenceMode(normalized, revision))
        }
        override fun writeSequenceDocument(json: String, revision: Int, onSaved: (Int) -> Unit) {
            val current = controller.state.value
            if (!guardSequenceAction(current, requiredMode = "advanced", revision = revision)) return
            controller.sendForResult(RemoteCommands.writeSequenceDocument(json, revision)) {
                val live = controller.state.value
                if (!guardSequenceAction(live, requiredMode = "advanced")) return@sendForResult
                it?.integer("revision")?.let(onSaved)
            }
        }
        override fun saveSequenceTemplate(kind: String, name: String, json: String, revision: Int, onSaved: (Int) -> Unit) {
            val current = controller.state.value
            if (!guardSequenceAction(current, requiredMode = "advanced", revision = revision)) return
            controller.sendForResult(RemoteCommands.saveSequenceTemplate(kind, name, json, revision)) {
                val live = controller.state.value
                if (!guardSequenceAction(live, requiredMode = "advanced")) return@sendForResult
                it?.integer("revision")?.let(onSaved)
            }
        }
        override fun importSequenceFile(
            name: String,
            json: String,
            revision: Int,
            onResult: (Int?, String?) -> Unit
        ) {
            val current = controller.state.value
            if (!guardSequenceAction(current, revision = revision)) {
                onResult(null, null)
                return
            }
            controller.sendForResult(
                RemoteCommands.saveSequenceTemplate("sequence", name, json, revision, apply = true),
                onFailure = { onResult(null, null) }
            ) { result ->
                val live = controller.state.value
                if (!guardSequenceAction(live)) {
                    onResult(null, null)
                    return@sendForResult
                }
                val newRev = result?.integer("revision")
                if (newRev == null) {
                    onResult(null, null)
                    return@sendForResult
                }
                val savedName = result.str("name")?.takeIf(String::isNotBlank) ?: name
                onResult(newRev, savedName)
            }
        }
        override fun readSequenceSnippet(kind: String, name: String, onRead: (String) -> Unit) {
            val current = controller.state.value
            val revision = current.snapshot?.sequence?.revision
            if (!guardSequenceAction(
                    current,
                    requiredMode = if (kind == "sequence") null else "advanced",
                    allowReadOnlyBusy = true
                )
            ) return
            controller.sendForResult(RemoteCommands.loadSequenceTemplate(kind, name)) {
                val live = controller.state.value
                if (!guardSequenceAction(
                        live,
                        requiredMode = if (kind == "sequence") null else "advanced",
                        revision = revision,
                        allowReadOnlyBusy = true
                    )
                ) {
                    return@sendForResult
                }
                it?.str("json")?.let(onRead)
            }
        }
        override fun loadSequenceTemplate(kind: String, name: String, applyRevision: Int?) {
            if (applyRevision == null) {
                controller.sendCommand(RemoteCommands.loadSequenceTemplate(kind, name))
                return
            }
            val current = controller.state.value
            if (!guardSequenceAction(current, revision = applyRevision)) return
            controller.sendCommand(RemoteCommands.loadSequenceTemplate(kind, name, applyRevision))
        }
        override fun deleteSequenceTemplate(
            kind: String,
            name: String,
            revision: Int,
            onResult: (Int?) -> Unit
        ) {
            val current = controller.state.value
            if (!guardSequenceAction(current, revision = revision)) {
                onResult(null)
                return
            }
            controller.sendForResult(
                RemoteCommands.deleteSequenceTemplate(kind, name, revision),
                onFailure = { onResult(null) }
            ) { result ->
                val live = controller.state.value
                if (!guardSequenceAction(live)) {
                    onResult(null)
                    return@sendForResult
                }
                onResult(result?.integer("revision"))
            }
        }
        override fun renameSequenceTemplate(
            kind: String,
            name: String,
            newName: String,
            revision: Int,
            onResult: (Int?, String?) -> Unit
        ) {
            val current = controller.state.value
            if (!guardSequenceAction(current, revision = revision)) {
                onResult(null, null)
                return
            }
            controller.sendForResult(
                RemoteCommands.renameSequenceTemplate(kind, name, newName, revision),
                onFailure = { onResult(null, null) }
            ) { result ->
                val live = controller.state.value
                if (!guardSequenceAction(live)) {
                    onResult(null, null)
                    return@sendForResult
                }
                val newRev = result?.integer("revision")
                if (newRev == null) {
                    onResult(null, null)
                    return@sendForResult
                }
                val renamed = result.str("name")?.takeIf(String::isNotBlank) ?: newName
                onResult(newRev, renamed)
            }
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
        override fun solveAuxiliary(revision: String) {
            val current = controller.state.value
            val snapshot = current.snapshot ?: return
            if (snapshot.supports("plate.solve") && mapMount(snapshot, current).auxiliary?.revision == revision) {
                controller.sendCommand(RemoteCommands.solveAuxiliary(revision))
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
            if (!guardSequenceAction(current, joining = true)) return
            val sequence = current.snapshot?.sequence ?: return
            val revision = sequence.revision ?: return
            when (sequence.mode.lowercase()) {
                "advanced" -> controller.sendForResult(RemoteCommands.readSequenceDocument(revision)) { result ->
                    val live = controller.state.value
                    val stillAllowed = guardSequenceAction(
                        state = live,
                        requiredMode = "advanced",
                        joining = true,
                        revision = revision,
                        allowReadOnlyBusy = true
                    )
                    if (!stillAllowed) return@sendForResult
                    if (result == null) return@sendForResult
                    val json = result.str("json")
                    val updated = json?.let { addTargetToAdvancedSequence(it, target) }
                    if (updated == null) {
                        controller.publishFeedback(false, "无法把目标加入当前序列")
                        return@sendForResult
                    }
                    val stillCurrent = guardSequenceAction(
                        state = controller.state.value,
                        requiredMode = "advanced",
                        joining = true,
                        revision = revision
                    )
                    if (!stillCurrent) return@sendForResult
                    controller.sendForResult(RemoteCommands.writeSequenceDocument(updated, revision)) {}
                }
                "simple" -> {
                    val command = sequenceAddTargetCommand(sequence, target, revision)
                    if (command == null) {
                        controller.publishFeedback(false, "目标无法加入当前序列")
                    } else {
                        controller.sendCommand(command)
                    }
                }
                else -> controller.publishFeedback(false, "当前序列模式不支持加入目标")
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

        override fun startAutofocus(
            exposureSeconds: Double,
            stepSize: Int,
            offsetSteps: Int,
            framesPerPosition: Int
        ) {
            controller.sendCommand(
                RemoteCommands.startAutofocus(
                    exposureSeconds = exposureSeconds,
                    stepSize = stepSize,
                    offsetSteps = offsetSteps,
                    framesPerPosition = framesPerPosition,
                    recordField = recordField()
                )
            )
        }

        override fun stopAutofocus() {
            controller.sendCommand(RemoteCommands.stopAutofocus())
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
        private fun environmentSnapshot(): RemoteCameraEnvironmentInfo? {
            val current = controller.state.value
            val snapshot = current.snapshot ?: return null
            if (!current.canControl || !snapshot.supports("camera.environment")) return null
            return snapshot.accessories.environment
        }
        private fun sendEnvironmentLevel(type: String, level: Int) {
            if (controller.state.value.busyCommand == type) return
            controller.sendCommand(cameraEnvironmentLevelCommand(type, level))
        }
        override fun setHeaterLevel(level: Int) {
            val environment = environmentSnapshot() ?: return
            if (!environment.heaterAvailable) return
            sendEnvironmentLevel(
                "camera.environment.heater.set",
                level.coerceIn(0, environment.heaterMaxLevel.coerceAtMost(10_000))
            )
        }
        override fun setFanLevel(level: Int) {
            val environment = environmentSnapshot() ?: return
            if (!environment.fanAvailable) return
            sendEnvironmentLevel(
                "camera.environment.fan.set",
                level.coerceIn(0, environment.fanMaxLevel.coerceAtMost(10_000))
            )
        }
    }
    val media = object : ObservatoryMediaActions {
        private fun trashAvailable(): Boolean {
            val current = controller.state.value
            val snapshot = current.snapshot ?: return false
            return current.canControl &&
                snapshot.supports("files.browse") &&
                snapshot.supports("files.trash")
        }

        override fun importMedia() = controller.importMedia()
        override fun cancelImport() = controller.cancelMediaImport()
        override fun load(category: ObservatoryMediaCategory, query: String) {
            if (category == ObservatoryMediaCategory.TRASH && !trashAvailable()) return
            controller.loadFiles(remoteScope(category), query)
        }
        override fun selectCategory(category: ObservatoryMediaCategory) {
            if (category == ObservatoryMediaCategory.TRASH && !trashAvailable()) return
            controller.loadFiles(remoteScope(category), "")
        }
        override fun refresh() {
            val files = controller.state.value.files
            controller.loadFiles(files.scope.ifBlank { "all" }, files.query)
        }
        override fun refreshTrash() {
            if (!trashAvailable()) return
            controller.loadFiles("trash", "")
        }
        override fun openItem(item: ObservatoryMediaItem) {
            if (!mediaItemIsSequenceGroup(item)) navigation.openMediaItem(item)
        }
        private fun group(item: ObservatoryMediaItem): SequenceArchiveInfo? =
            controller.findEntry(item.id)?.sequenceGroup()?.takeIf {
                mediaItemIsSequenceGroup(item) && it.revision == item.sequenceRevision && it.count == item.sequenceCount
            }

        override fun sequenceHistory(item: ObservatoryMediaItem): RemoteSequenceHistory? {
            val archive = group(item) ?: return null
            val reader = controller.inspectionReader("sequence.history") ?: return null
            return RemoteSequenceHistory(archive, reader)
        }
        override fun preview(item: ObservatoryMediaItem) {
            if (mediaItemIsSequenceGroup(item)) return
            controller.findEntry(item.id)?.let { controller.openMediaPreview(it) }
        }
        override fun previewFrame(item: ObservatoryMediaItem, index: Int) {
            if (mediaItemIsSequenceGroup(item)) return
            controller.findEntry(item.id)?.let { controller.openMediaPreview(it, index) }
        }
        override suspend fun loadThumbnail(item: ObservatoryMediaItem, sizePx: Int): ImageBitmap? {
            if (mediaItemIsSequenceGroup(item)) {
                val archive = group(item) ?: return null
                val reader = controller.inspectionReader("sequence.history") ?: return null
                return try {
                    reader.image(mapOf("action" to "cover", "run" to archive.run))
                        ?.takeIf { group(item) == archive }
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) { null }
            }
            if (!mediaItemIsFile(item)) return null
            if (controller.findEntry(item.id)?.contentRevision != item.contentRevision) return null
            return controller.loadFileThumbnail(item.id, sizePx)
        }
        override fun rename(item: ObservatoryMediaItem, stem: String) {
            if (mediaItemIsFile(item)) controller.renameFile(item.id, stem)
        }
        override fun moveToTrash(item: ObservatoryMediaItem) {
            if (mediaItemIsSequenceGroup(item)) return
            if (!trashAvailable()) return
            controller.deleteFile(item.id)
        }
        override fun restoreFromTrash(item: ObservatoryMediaItem) {
            if (mediaItemIsSequenceGroup(item)) return
            if (!trashAvailable()) return
            controller.restoreTrashFile(item.id)
        }
        override fun deleteFromTrash(item: ObservatoryMediaItem) {
            if (mediaItemIsSequenceGroup(item)) return
            if (!trashAvailable()) return
            controller.deleteTrashFile(item.id)
        }
        override fun download(item: ObservatoryMediaItem) {
            if (mediaItemIsFile(item)) controller.findEntry(item.id)?.let(controller::downloadFile)
        }
        override fun edit(item: ObservatoryMediaItem) {
            if (controller.state.value.canControl && mediaItemIsFile(item)) navigation.openMediaEditor(item)
        }
        override fun postStack(item: ObservatoryMediaItem) {
            if (controller.state.value.canControl && !mediaItemIsSequenceGroup(item) && item.kind.uppercase() in setOf("SER", "PSER"))
                navigation.openPostStackFile(item)
        }
        override fun plateSolve(item: ObservatoryMediaItem) {
            if (mediaItemIsFile(item)) navigation.openPlateSolveFile(item.id, item.name)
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

private fun cameraEnvironmentLevelCommand(type: String, level: Int): JsonObject = buildJsonObject {
    put("type", type)
    put("level", level)
}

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
    val allowed = sequence.revision == revision && sequenceAllowsEditing(
        canControl = true,
        sequenceCapability = true,
        revision = sequence.revision,
        active = sequence.active,
        locked = sequence.locked,
        applying = false,
        requiresSkip = sequence.requiresSkip,
        phase = sequence.phase,
        mode = sequence.mode,
        requiredMode = "simple"
    )
    if (!allowed) return null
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
