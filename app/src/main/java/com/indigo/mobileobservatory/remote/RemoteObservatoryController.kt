package com.indigo.mobileobservatory.remote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.indigo.mobileobservatory.accessories.power.DewHeaterMode
import com.indigo.mobileobservatory.accessories.power.GeminiPowerCapabilities
import com.indigo.mobileobservatory.accessories.power.GeminiPowerTelemetry
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.camera.ExposureLimits
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.ReadoutMode
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.guide.GuideCalibration
import com.indigo.mobileobservatory.guide.GuideStar
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.SimpleSequenceTarget
import com.indigo.mobileobservatory.stacking.CalibrationType
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.Closeable
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class RemoteObservatoryController internal constructor(
    private val context: Context,
    private val viewModel: CameraViewModel
) : RemoteHostPort, RemoteFilePort, Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(RemoteObservatoryState())
    val state: StateFlow<RemoteObservatoryState> = _state.asStateFlow()

    private val fileRepository by lazy {
        RemoteFileRepository(viewModel.getCapturesDir(), viewModel.getRecordingsDir()) {
            viewModel.getActiveRecordingFile()
        }
    }

    private val mainFrame = AtomicReference<EncodedRemoteFrame?>()
    private val stackFrame = AtomicReference<EncodedRemoteFrame?>()
    private val guideFrame = AtomicReference<EncodedRemoteFrame?>()
    private val mainSequence = AtomicLong()
    private val stackSequence = AtomicLong()
    private val guideSequence = AtomicLong()
    private val latestMain = AtomicReference<Bitmap?>()
    private val latestStack = AtomicReference<Bitmap?>()
    private val latestGuide = AtomicReference<Bitmap?>()

    @Volatile private var clients = 0
    @Volatile private var power = RemotePowerSnapshot()
    @Volatile private var localUiVisible = true
    private var credentials: RemoteCredentials? = null
    private var server: RemoteHttpServer? = null
    private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var networkJob: Job? = null
    private val frameJobs = mutableListOf<Job>()
    private var mountLease: MountLease? = null
    private var mountLeaseJob: Job? = null
    private var startupFailure: String? = null
    private var closed = false

    fun start(useHotspot: Boolean) {
        if (_state.value.phase in setOf(
                RemoteHostPhase.STARTING, RemoteHostPhase.RUNNING, RemoteHostPhase.STOPPING
            )
        ) return
        startupFailure = null
        closed = false
        _state.value = RemoteObservatoryState(phase = RemoteHostPhase.STARTING, useHotspot = useHotspot)
        RemoteObservatoryRegistry.attach(this)
        runCatching { RemoteObservatoryService.start(context, useHotspot) }
            .onFailure { failure ->
                RemoteObservatoryRegistry.detach(this)
                _state.update {
                    it.copy(phase = RemoteHostPhase.ERROR, message = failure.message ?: "remote service failed")
                }
            }
    }

    fun stop() {
        if (_state.value.phase in setOf(RemoteHostPhase.STOPPED, RemoteHostPhase.STOPPING)) return
        _state.update { it.copy(phase = RemoteHostPhase.STOPPING, message = null) }
        runCatching { RemoteObservatoryService.stop(context) }
            .onFailure { failure ->
                _state.update {
                    it.copy(phase = RemoteHostPhase.ERROR, message = failure.message ?: "remote service stop failed")
                }
            }
    }

    internal suspend fun onServiceStarted(useHotspot: Boolean) {
        if (_state.value.phase == RemoteHostPhase.RUNNING) return
        try {
            credentials = generateCredentials()
            startServer()
            startNetworkMonitor()
            startFramePipelines()
            if (useHotspot) withContext(Dispatchers.Main.immediate) { startLocalOnlyHotspot() }
            refreshAddresses()
            _state.update {
                it.copy(
                    phase = RemoteHostPhase.RUNNING,
                    useHotspot = useHotspot,
                    message = if (useHotspot) "Starting offline hotspot" else null
                )
            }
            updatePreviewRenderRate()
        } catch (failure: Throwable) {
            startupFailure = failure.message ?: "remote server failed"
            _state.update {
                it.copy(phase = RemoteHostPhase.ERROR, message = startupFailure)
            }
            RemoteObservatoryService.stop(context)
        }
    }

    internal fun onServiceStopRequested() {
        _state.update { it.copy(phase = RemoteHostPhase.STOPPING) }
    }

    internal fun onServiceStopped() {
        releaseMountLease()
        frameJobs.toList().forEach(Job::cancel)
        frameJobs.clear()
        networkJob?.cancel()
        networkJob = null
        runCatching { server?.stop() }
        server = null
        hotspotReservation?.close()
        hotspotReservation = null
        credentials = null
        clients = 0
        RemoteObservatoryRegistry.detach(this)
        _state.value = startupFailure?.let { RemoteObservatoryState(phase = RemoteHostPhase.ERROR, message = it) }
            ?: RemoteObservatoryState()
        viewModel.setRemotePreviewFps(30)
    }

    internal fun onPowerState(snapshot: RemotePowerSnapshot) {
        power = snapshot
        updatePreviewRenderRate()
        _state.update {
            it.copy(
                batteryPercent = snapshot.batteryPercent,
                externalPower = snapshot.externalPower,
                batteryOptimized = snapshot.batteryOptimized,
                thermalStatus = snapshot.thermalStatus,
                imageFps = imageFps(snapshot.thermalStatus)
            )
        }
    }

    override fun clientsChanged(clients: Int) {
        val previous = this.clients
        this.clients = clients
        _state.update { it.copy(clientCount = clients) }
        updatePreviewRenderRate()
        if (previous == 0 && clients > 0) {
            latestMain.get()?.let { encodeLatest("main", it) }
            latestStack.get()?.let { encodeLatest("stack", it) }
            latestGuide.get()?.let { encodeLatest("guide", it) }
        }
    }

    fun setLocalUiVisible(visible: Boolean) {
        if (localUiVisible == visible) return
        localUiVisible = visible
        updatePreviewRenderRate()
    }

    override fun frame(kind: String): EncodedRemoteFrame? = when (kind) {
        "main" -> mainFrame.get()
        "stack" -> stackFrame.get()
        "guide" -> guideFrame.get()
        else -> null
    }

    override fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String {
        if (context.role != RemoteSessionRole.CONTROL) {
            return RemoteCommandCodec.failure("control session required")
        }
        if (!context.control.isController) {
            return RemoteCommandCodec.failure("another control client currently owns the host")
        }
        return runCatching {
            runBlocking { withContext(Dispatchers.Main.immediate) { executeOnMain(command.command) } }
            RemoteCommandCodec.accepted("command accepted", command.commandId)
        }.getOrElse { failure ->
            RemoteCommandCodec.failure(failure.message ?: "command failed")
        }
    }

    override fun statusJson(context: RemoteRequestContext, clients: Int): String {
        val role = context.role
        val host = _state.value
        val camera = viewModel.connectionState.value
        val mount = viewModel.mountConnectionState.value
        val sequence = viewModel.sequenceRuntime
        val draft = sequence.draft.value
        val sequenceState = sequence.state.value
        val stack = viewModel.stacking.live.state.value
        val gain = viewModel.gainCapability.value
        val cameraObject = JSONObject()
            .put("state", cameraLabel(camera))
            .put("exposureUs", viewModel.exposureUs.value.toDouble())
            .put("exposureUiMinUs", viewModel.exposureUiMinUs.value.toDouble())
            .put("exposureUiMaxUs", viewModel.exposureUiMaxUs.value.toDouble())
            .put("gain", viewModel.gain.value.toDouble())
            .put("gainLabel", gain?.label ?: "Gain")
            .put("gainUnit", gain?.unit ?: JSONObject.NULL)
            .put("offset", viewModel.offset.value ?: JSONObject.NULL)
            .put("offsetMin", viewModel.offsetRange.value?.min ?: JSONObject.NULL)
            .put("offsetMax", viewModel.offsetRange.value?.max ?: JSONObject.NULL)
            .put("offsetLabel", viewModel.offsetLabel.value)
            .put("offsetStep", viewModel.offsetStep.value.toDouble())
            .put("binning", viewModel.binning.value)
            .put("pixelFormat", viewModel.pixelFormat.value.name)
            .put("supportedPixelFormats", JSONArray(viewModel.supportedPixelFormats.value.map(PixelFormat::name)))
            .put("readoutMode", viewModel.readoutMode.value.name)
            .put("supportedReadoutModes", JSONArray(viewModel.supportedReadoutModes.value.map(ReadoutMode::name)))
            .put("nativeReadoutModes", JSONArray(viewModel.nativeReadoutModes.value.map { mode ->
                JSONObject().put("id", mode.id).put("displayName", mode.displayName)
            }))
            .put("nativeReadoutModeId", viewModel.nativeReadoutModeId.value ?: JSONObject.NULL)
            .put("usbBandwidth", viewModel.usbBandwidth.value ?: JSONObject.NULL)
            .put("usbBandwidthMin", viewModel.usbBandwidthRange.value?.first ?: JSONObject.NULL)
            .put("usbBandwidthMax", viewModel.usbBandwidthRange.value?.last ?: JSONObject.NULL)
            .put("imagingWidth", viewModel.imagingWidth.value)
            .put("imagingHeight", viewModel.imagingHeight.value)
            .put("supportsHostRoi", viewModel.supportsHostRoi.value)
            .put("roi", JSONObject()
                .put("x", viewModel.roi.value.x)
                .put("y", viewModel.roi.value.y)
                .put("width", viewModel.roi.value.width)
                .put("height", viewModel.roi.value.height))
            .put("longExposureEnabled", viewModel.longExposureEnabled.value)
            .put("autoStretch", viewModel.autoStretch.value)
            .put("lp750Enabled", viewModel.lp750PreviewEnabled.value)
            .put("sensorTemperatureC", temperatureC(viewModel.sensorTempTenths.value))
            .put("sensorTempTenths", viewModel.sensorTempTenths.value)
            .put("previewPaused", viewModel.previewPaused.value)
            .put("fps", viewModel.fps.value.toDouble())
            .put("coolerOn", viewModel.coolerOn.value)
            .put("targetTempTenths", viewModel.targetTempTenths.value)
            .put("coolingPowerPct", viewModel.coolingPowerPct.value.toDouble())
            .put("rampStatus", viewModel.rampStatus.value)
        viewModel.cameraManager.activeCamera?.let { active ->
            cameraObject
                .put("exposureMinUs", active.exposureRange.min.toDouble())
                .put("exposureMaxUs", active.exposureRange.max.toDouble())
                .put("roiMinWidth", active.roiMinWidth)
                .put("roiMinHeight", active.roiMinHeight)
                .put("roiWidthStep", active.roiWidthStep)
                .put("roiHeightStep", active.roiHeightStep)
                .put("roiOffsetXStep", active.roiOffsetXStep)
                .put("roiOffsetYStep", active.roiOffsetYStep)
        }
        viewModel.coolingInfo.value?.let { info ->
            cameraObject.put("coolingInfo", JSONObject()
                .put("hasTec", info.hasTec)
                .put("canSetTarget", info.canSetTarget)
                .put("targetMinTenths", info.targetMinTenths)
                .put("targetMaxTenths", info.targetMaxTenths)
                .put("tecVoltageMaxTenths", info.tecVoltageMaxTenths))
        }
        if (camera is ConnectionState.Connected) {
            cameraObject.put("name", camera.info.name)
                .put("sensorName", camera.info.sensorName ?: JSONObject.NULL)
                .put("serialNumber", camera.info.serialNumber)
                .put("maxBitDepth", camera.info.maxBitDepth)
                .put("pixelSizeUm", camera.info.pixelSizeUm?.toDouble() ?: JSONObject.NULL)
                .put("width", camera.info.sensorWidth)
                .put("height", camera.info.sensorHeight)
        }
        if (gain != null) {
            cameraObject.put("gainCapability", JSONObject()
                .put("kind", gain.kind.name)
                .put("label", gain.label)
                .put("unit", gain.unit ?: JSONObject.NULL)
                .put("min", gain.min.toDouble())
                .put("max", gain.max.toDouble())
                .put("step", gain.step.toDouble())
                .put("defaultValue", gain.defaultValue.toDouble())
                .put("allowedValues", JSONArray(gain.allowedValues.map { it.toDouble() }))
                .put("decimalPlaces", gain.decimalPlaces)
                .put("continuous", gain.continuous)
                .put("writable", gain.writable))
                .put("gainMin", gain.min.toDouble())
                .put("gainMax", gain.max.toDouble())
                .put("gainStep", gain.step.toDouble())
                .put("gainWritable", gain.writable)
        }

        val mountObject = JSONObject()
            .put("state", mountLabel(mount))
            .put("motion", viewModel.mountMotionState.value.type.name.lowercase())
            .put("motionLabel", viewModel.mountMotionState.value.label)
            .put("manualDirection", viewModel.mountMotionState.value.manualDirection?.name ?: JSONObject.NULL)
            .put("focusPosition", viewModel.eafPosition.value)
            .put("focusMoving", viewModel.eafMoving.value)
            .put("trackingEnabled", viewModel.mountTrackingEnabled.value ?: JSONObject.NULL)
            .put("trackingRate", viewModel.mountTrackingRate.value?.name ?: JSONObject.NULL)
            .put("slewRate", viewModel.mountSlewRate.value.name)
            .put("busy", viewModel.mountBusy.value)
        viewModel.mountCoordinates.value?.let {
            mountObject.put("raHours", it.raHours).put("decDegrees", it.decDeg)
        }
        viewModel.mountSite.value?.let { site ->
            mountObject.put("site", JSONObject()
                .put("latitudeDeg", site.latitudeDeg)
                .put("longitudeDeg", site.longitudeDeg))
        }
        viewModel.mountPointingCapabilities.value?.let { caps ->
            mountObject.put("capabilities", JSONObject()
                .put("readCoordinates", caps.readCoordinates)
                .put("goto", caps.goto)
                .put("sync", caps.sync)
                .put("tracking", caps.tracking)
                .put("manualMove", caps.manualMove)
                .put("axisReading", caps.axisReading.name)
                .put("observesReleasedClutch", caps.observesReleasedClutch)
                .put("home", caps.home)
                .put("setHome", caps.setHome)
                .put("readSite", caps.readSite)
                .put("writeSite", caps.writeSite)
                .put("readTime", caps.readTime)
                .put("writeTime", caps.writeTime))
        }

        val focuserObject = JSONObject()
            .put("connected", viewModel.eafConnected.value)
            .put("position", viewModel.eafPosition.value)
            .put("moving", viewModel.eafMoving.value)
            .put("temperatureC", viewModel.eafTemperature.value?.toDouble() ?: JSONObject.NULL)
        viewModel.eafInfo.value?.let { info ->
            focuserObject.put("info", JSONObject()
                .put("name", info.name)
                .put("minPosition", info.minPosition)
                .put("maxPosition", info.maxPosition)
                .put("maxStep", info.maxStep)
                .put("stepSize", info.stepSize)
                .put("fineStep", info.fineStep)
                .put("coarseStep", info.coarseStep)
                .put("direction", info.direction)
                .put("backlashSteps", info.backlashSteps)
                .put("backlashDirection", info.backlashDirection))
        }

        val guideHistory = JSONArray()
        viewModel.guideHistory.value.takeLast(240).forEach { point ->
            guideHistory.put(JSONArray()
                .put(point.timestampMs)
                .put(point.raErrorPx.toDouble())
                .put(point.decErrorPx.toDouble()))
        }
        val guideObject = JSONObject()
            .put("connected", viewModel.guideConnectionState.value is ConnectionState.Connected)
            .put("running", viewModel.guideRunning.value)
            .put("calibrating", viewModel.guideCalibrating.value)
            .put("locked", viewModel.guideLocked())
            .put("exposing", viewModel.guideExposing.value)
            .put("exposureRequested", viewModel.guideExposureRequested.value)
            .put("status", viewModel.guideStatus.value)
            .put("exposureUs", viewModel.guideExposureUs.value.toDouble())
            .put("gain", viewModel.guideGain.value.toDouble())
            .put("pixelFormat", viewModel.guidePixelFormat.value.name)
            .put("supportedPixelFormats", JSONArray(viewModel.guideSupportedPixelFormats.value.map(PixelFormat::name)))
            .put("calibrationState", viewModel.guideCalibrationState.value.name)
            .put("calibration", viewModel.guideCalibration.value?.let(::guideCalibrationJson) ?: JSONObject.NULL)
            .put("stars", guideStarArray(viewModel.guideStars.value))
            .put("referenceStars", guideStarArray(viewModel.guideReferenceStars.value))
            .put("primaryStar", (viewModel.guideReferenceStar.value
                ?: viewModel.guideDisplayFrame.value?.primary
                ?: viewModel.guideStar.value)?.let(::guideStarJson) ?: JSONObject.NULL)
            .put("gainCapability", viewModel.guideGainCapability.value?.let { gain ->
                JSONObject()
                    .put("kind", gain.kind.name)
                    .put("label", gain.label)
                    .put("unit", gain.unit ?: JSONObject.NULL)
                    .put("min", gain.min.toDouble())
                    .put("max", gain.max.toDouble())
                    .put("step", gain.step.toDouble())
                    .put("defaultValue", gain.defaultValue.toDouble())
                    .put("allowedValues", JSONArray(gain.allowedValues.map { it.toDouble() }))
                    .put("decimalPlaces", gain.decimalPlaces)
                    .put("continuous", gain.continuous)
                    .put("writable", gain.writable)
            } ?: JSONObject.NULL)
            .put("raRmsPx", viewModel.guideRaRmsPx.value.toDouble())
            .put("decRmsPx", viewModel.guideDecRmsPx.value.toDouble())
            .put("totalRmsPx", viewModel.guideTotalRmsPx.value.toDouble())
            .put("history", guideHistory)

        val filterWheel = JSONObject()
            .put("connected", viewModel.filterWheelConnected.value)
            .put("name", viewModel.filterWheelInfo.value?.name ?: JSONObject.NULL)
            .put("slotCount", viewModel.filterWheelInfo.value?.slotCount ?: 0)
            .put("position", viewModel.filterWheelPosition.value)
            .put("slotNames", JSONArray(viewModel.filterWheelSlotNames.value))
            .put("moving", viewModel.filterWheelMoving.value)
            .put("bidirectional", viewModel.filterWheelBidirectional.value)
        val cover = JSONObject()
            .put("connected", viewModel.coverConnected.value)
            .put("deviceInfo", viewModel.coverDeviceInfo.value ?: JSONObject.NULL)
            .put("coverState", viewModel.coverState.value.name)
            .put("calibratorState", viewModel.calibratorState.value.name)
            .put("brightness", viewModel.calibratorBrightness.value)
            .put("maxBrightness", viewModel.calibratorMaxBrightness.value)
        val rotator = JSONObject()
            .put("connected", viewModel.rotatorConnected.value)
            .put("deviceInfo", viewModel.rotatorDeviceInfo.value ?: JSONObject.NULL)
            .put("angleDegrees", viewModel.rotatorAngle.value)
            .put("positionSteps", viewModel.rotatorPositionSteps.value)
            .put("moving", viewModel.rotatorMoving.value)
            .put("stepsPerDegree", viewModel.rotatorStepsPerDegree.value)
            .put("stepsPerDegreeFromBoard", viewModel.rotatorStepsPerDegreeFromBoard.value)
            .put("supportsStepConfiguration", viewModel.rotatorSupportsStepConfiguration.value)
            .put("reversed", viewModel.rotatorReversed.value)
            .put("hold", viewModel.rotatorHold.value)
            .put("supportsHold", viewModel.rotatorSupportsHold.value)
        val powerBox = JSONObject()
            .put("connected", viewModel.powerBoxConnected.value)
            .put("capabilities", viewModel.powerBoxCapabilities.value?.let(::powerBoxCapabilitiesJson)
                ?: JSONObject.NULL)
            .put("telemetry", viewModel.powerBoxTelemetry.value?.let(::powerBoxTelemetryJson)
                ?: JSONObject.NULL)
            .put("interfaceNames", JSONObject(viewModel.powerBoxInterfaceNames.value))
        val environment = JSONObject()
            .put("heaterSupported", viewModel.heaterSupported.value)
            .put("heaterLevel", viewModel.heaterLevel.value)
            .put("heaterMaxLevel", viewModel.heaterMaxLevel.value)
            .put("fanSupported", viewModel.fanSupported.value)
            .put("fanLevel", viewModel.fanLevel.value)
            .put("fanMaxLevel", viewModel.fanMaxLevel.value)
        val accessories = JSONObject()
            .put("filterWheel", filterWheel)
            .put("cover", cover)
            .put("rotator", rotator)
            .put("powerBox", powerBox)
            .put("environment", environment)
        val selection = viewModel.captureSelection.value
        val capture = JSONObject()
            .put("targetName", selection.targetName ?: JSONObject.NULL)
            .put("calibration", selection.calibration?.name ?: JSONObject.NULL)
            .put("captureFormat", viewModel.captureFormat.value.name)
            .put("recordFormat", viewModel.recordFormat.value.name)

        val firstRow = draft.rows.firstOrNull()
        val sequenceObject = JSONObject()
            .put("phase", sequenceState.phase.name.lowercase())
            .put("message", sequenceState.message ?: JSONObject.NULL)
            .put("framesDone", sequenceState.framesDone)
            .put("plannedFrames", sequence.plannedFrameCount() ?: JSONObject.NULL)
            .put("mode", sequence.mode.value.name.lowercase())
            .put("locked", sequence.locked.value)
            .put("requiresSkip", sequence.control.requiresSkip)
            .put("title", draft.title)
            .put("raHours", draft.raHours)
            .put("decDegrees", draft.decDegrees)
            .put("positionAngleDeg", draft.positionAngleDeg)
            .put("coolToC", draft.coolToC ?: JSONObject.NULL)
            .put("slewBefore", draft.slewBefore)
            .put("centerBefore", draft.centerBefore)
            .put("guideBefore", draft.guideBefore)
            .put("autofocusBefore", draft.autofocusBefore)
            .put("rotateBefore", draft.rotateBefore)
            .put("ditherEvery", draft.ditherEvery ?: JSONObject.NULL)
            .put("ditherPixels", draft.ditherPixels)
            .put("altitudeEndDeg", draft.altitudeEndDeg ?: JSONObject.NULL)
            .put("endStopGuide", draft.endStopGuide)
            .put("endWarm", draft.endWarm)
            .put("endStopTracking", draft.endStopTracking)
            .put("endGoHome", draft.endGoHome)
            .put("endCloseCover", draft.endCloseCover)
        firstRow?.let { row ->
            sequenceObject.put("exposureSeconds", row.exposureSeconds)
                .put("gain", row.gain)
                .put("count", row.count)
        }
        sequenceObject.put("rows", JSONArray(draft.rows.map { row ->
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
        sequenceObject.put("targets", JSONArray(draft.targets.map { target ->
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

        val stackObject = JSONObject()
            .put("phase", stack.phase.name.lowercase())
            .put("received", stack.received)
            .put("accepted", stack.accepted)
            .put("rejected", stack.rejected)
            .put("dropped", stack.dropped)
            .put("exposureSeconds", stack.exposureSeconds)
            .put("stars", stack.stars)
            .put("rmsPixels", stack.rmsPixels)
            .put("rotationDegrees", stack.rotationDegrees)
            .put("processingMs", stack.processingMs)
            .put("reason", stack.reason)

        val powerObject = JSONObject()
            .put("batteryPercent", power.batteryPercent ?: JSONObject.NULL)
            .put("externalPower", power.externalPower)
            .put("batteryOptimized", power.batteryOptimized)
            .put("thermalStatus", power.thermalStatus)
            .put("imageFps", imageFps(power.thermalStatus))

        val frames = JSONObject()
            .put("main", mainFrame.get()?.sequence ?: 0L)
            .put("stack", stackFrame.get()?.sequence ?: 0L)
            .put("guide", guideFrame.get()?.sequence ?: 0L)
            .put("preferred", if (stack.accepted > 0 && stack.phase in setOf(
                    LiveStackPhase.RUNNING, LiveStackPhase.PAUSING, LiveStackPhase.PAUSED
                )) "stack" else "main")

        val protocol = JSONObject()
            .put("version", REMOTE_PROTOCOL_VERSION)
            .put("minimumClientVersion", REMOTE_MINIMUM_CLIENT_PROTOCOL_VERSION)
            .put("capabilities", JSONArray(
                RemoteCapability.entries
                    .filter { it != RemoteCapability.SEQUENCE_SIMPLE || SequenceFeature.ENABLED }
                    .map(RemoteCapability::wireName)
            ))
        val client = JSONObject()
            .put("id", context.sessionId)
            .put("kind", context.clientKind.name.lowercase())
        val control = JSONObject()
            .put("held", context.control.held)
            .put("isController", context.control.isController)
            .put("expiresAt", context.control.expiresAtMs?.let { Instant.ofEpochMilli(it).toString() }
                ?: JSONObject.NULL)

        return JSONObject()
            .put("ok", true)
            .put("serverTime", Instant.now().toString())
            .put("role", role.name.lowercase())
            .put("protocol", protocol)
            .put("client", client)
            .put("control", control)
            .put("statusMessage", viewModel.statusMessage.value)
            .put("host", JSONObject()
                .put("phase", host.phase.name.lowercase())
                .put("clients", clients)
                .put("useHotspot", host.useHotspot)
                .put("hotspotSsid", host.hotspotSsid ?: JSONObject.NULL)
                .put("addresses", JSONArray(host.addresses))
                .put("message", host.message ?: JSONObject.NULL))
            .put("power", powerObject)
            .put("camera", cameraObject)
            .put("focuser", focuserObject)
            .put("guide", guideObject)
            .put("mount", mountObject)
            .put("sequence", sequenceObject)
            .put("stack", stackObject)
            .put("accessories", accessories)
            .put("capture", capture)
            .put("frames", frames)
            .toString()
    }

    override fun listRemoteFiles(
        context: RemoteRequestContext,
        scope: String?,
        offset: Int,
        limit: Int,
        query: String?
    ): String {
        require(context.role == RemoteSessionRole.CONTROL) { "control session required" }
        val page = fileRepository.list(scope, offset, limit, query)
        return RemoteFileRepository.pageJson(page)
    }

    override fun openRemoteFile(context: RemoteRequestContext, id: String): RemoteFileDownload? {
        require(context.role == RemoteSessionRole.CONTROL) { "control session required" }
        val entry = fileRepository.find(id) ?: return null
        if (!entry.file.isFile) return null
        return RemoteFileDownload(
            file = entry.file,
            mimeType = RemoteFileRepository.mimeType(entry.kind),
            downloadName = entry.name
        )
    }

    private suspend fun executeOnMain(command: RemoteCommand) {
        require(_state.value.phase == RemoteHostPhase.RUNNING) { "remote host is not running" }
        val sequenceCommand = command is RemoteCommand.ConfigureSequence ||
            command is RemoteCommand.StartSequence ||
            command is RemoteCommand.SetSequenceDocument ||
            command == RemoteCommand.PauseSequence ||
            command == RemoteCommand.ResumeSequence ||
            command == RemoteCommand.StopSequence
        require(SequenceFeature.ENABLED || !sequenceCommand) { "sequence feature is disabled" }
        when (command) {
            is RemoteCommand.SetExposure -> {
                requireCamera()
                val camera = checkNotNull(viewModel.cameraManager.activeCamera)
                if (command.microseconds > ExposureLimits.uiMaxUs(camera, false) &&
                    !viewModel.longExposureEnabled.value
                ) {
                    viewModel.toggleLongExposure()
                }
                viewModel.setExposure(command.microseconds)
            }
            is RemoteCommand.SetGain -> {
                requireCamera()
                viewModel.setGain(command.value)
            }
            is RemoteCommand.SetOffset -> {
                requireCamera()
                viewModel.setOffset(command.value)
            }
            is RemoteCommand.SetTargetName -> viewModel.setTargetName(command.name.orEmpty())
            is RemoteCommand.SetCalibrationType -> {
                val calibration = command.type?.let { name ->
                    CalibrationType.entries.firstOrNull { it.name == name }
                        ?: error("unsupported calibration type")
                }
                viewModel.setCaptureFrameType(calibration)
            }
            is RemoteCommand.SetCaptureFormat -> viewModel.setCaptureFormat(command.format)
            is RemoteCommand.SetPreviewPaused -> if (viewModel.previewPaused.value != command.paused) {
                requireCamera()
                viewModel.togglePreviewPause()
            }
            RemoteCommand.CaptureSnapshot -> {
                requireCamera()
                viewModel.capture()
            }
            is RemoteCommand.SetLongExposure -> {
                requireCamera()
                if (viewModel.longExposureEnabled.value != command.enabled) viewModel.toggleLongExposure()
            }
            is RemoteCommand.SetBinning -> {
                requireCamera()
                viewModel.setBinning(command.value)
            }
            is RemoteCommand.SetRoi -> {
                requireCamera()
                viewModel.setRoi(Roi(command.x, command.y, command.width, command.height))
            }
            is RemoteCommand.SetPixelFormat -> {
                requireCamera()
                val format = PixelFormat.entries.firstOrNull { it.name == command.format }
                    ?: error("unsupported pixel format")
                viewModel.setPixelFormat(format)
            }
            is RemoteCommand.SetReadoutMode -> {
                requireCamera()
                val mode = ReadoutMode.entries.firstOrNull { it.name == command.mode }
                    ?: error("unsupported readout mode")
                viewModel.setReadoutMode(mode)
            }
            is RemoteCommand.SetNativeReadoutMode -> {
                requireCamera()
                viewModel.setNativeReadoutMode(command.id)
            }
            is RemoteCommand.SetUsbBandwidth -> {
                requireCamera()
                viewModel.setUsbBandwidth(command.value)
            }
            is RemoteCommand.SetHeaterLevel -> {
                requireCamera()
                viewModel.setHeaterLevel(command.level)
            }
            is RemoteCommand.SetFanLevel -> {
                requireCamera()
                viewModel.setFanLevel(command.level)
            }
            is RemoteCommand.SetAutoStretch -> viewModel.setAutoStretch(command.enabled)
            is RemoteCommand.SetLp750 -> viewModel.setLp750PreviewEnabled(command.enabled)
            is RemoteCommand.SetCooler -> {
                requireCamera()
                if (viewModel.coolerOn.value != command.on) viewModel.setCoolerOn(command.on)
            }
            is RemoteCommand.SetTargetTemperature -> {
                requireCamera()
                viewModel.setTargetTemperature(command.tenthsDegC)
            }
            is RemoteCommand.StartCoolDown -> {
                requireCamera()
                viewModel.startCoolDown(command.targetTenths, command.durationMinutes)
            }
            is RemoteCommand.StartWarmUp -> {
                requireCamera()
                viewModel.startWarmUp(command.durationMinutes)
            }
            RemoteCommand.StopCoolingRamp -> viewModel.stopRamp()
            is RemoteCommand.MoveFocuserRelative -> {
                requireFocuser()
                viewModel.eafMoveRelative(command.steps)
            }
            is RemoteCommand.MoveFocuserAbsolute -> {
                requireFocuser()
                viewModel.eafMoveTo(command.position)
            }
            RemoteCommand.StopFocuser -> viewModel.eafHalt()
            is RemoteCommand.Goto -> {
                require(viewModel.mountConnectionState.value == MountConnectionState.Connected) {
                    "mount is not connected"
                }
                viewModel.gotoMountTarget(command.name, command.raHours, command.decDegrees, command.frame)
            }
            RemoteCommand.StopMount -> viewModel.stopMountMotion()
            RemoteCommand.GoMountHome -> {
                require(viewModel.mountConnectionState.value == MountConnectionState.Connected) {
                    "mount is not connected"
                }
                viewModel.goMountHome()
            }
            is RemoteCommand.MountSync -> {
                require(viewModel.mountConnectionState.value == MountConnectionState.Connected) {
                    "mount is not connected"
                }
                viewModel.syncMountToTarget(command.name, command.raHours, command.decDegrees, command.frame)
            }
            RemoteCommand.SetMountHome -> {
                require(viewModel.mountConnectionState.value == MountConnectionState.Connected) {
                    "mount is not connected"
                }
                viewModel.setMountHomeHere()
            }
            RemoteCommand.ReadMountSite -> {
                require(viewModel.mountConnectionState.value == MountConnectionState.Connected) {
                    "mount is not connected"
                }
                viewModel.readMountSite()
            }
            is RemoteCommand.SetMountSite -> {
                require(viewModel.mountConnectionState.value == MountConnectionState.Connected) {
                    "mount is not connected"
                }
                viewModel.syncPhoneSiteToMount(command.latitudeDeg, command.longitudeDeg)
            }
            is RemoteCommand.SetMountTracking -> {
                require(viewModel.mountConnectionState.value == MountConnectionState.Connected) {
                    "mount is not connected"
                }
                viewModel.setMountTracking(command.enabled)
            }
            is RemoteCommand.SetMountRate -> viewModel.setMountSlewRate(command.rate)
            is RemoteCommand.SetMountTrackingRate -> viewModel.setMountTrackingRate(command.rate)
            is RemoteCommand.StartManualMove -> startMountLease(
                command.ownerToken, command.direction, command.durationMs
            )
            is RemoteCommand.RenewManualMove -> renewMountLease(command.ownerToken, command.durationMs)
            is RemoteCommand.StopManualMove -> stopMountLease(command.ownerToken)
            is RemoteCommand.ConfigureSequence -> configureSequence(command)
            is RemoteCommand.StartSequence -> viewModel.sequenceRuntime.start(
                settings = viewModel.sequenceSettings.value,
                confirmRestart = command.confirmRestart
            )
            is RemoteCommand.SetSequenceDocument -> setSequenceDocument(command)
            RemoteCommand.PauseSequence -> viewModel.sequenceRuntime.pause()
            RemoteCommand.ResumeSequence -> viewModel.sequenceRuntime.resume()
            RemoteCommand.StopSequence -> viewModel.sequenceRuntime.stop()
            RemoteCommand.SkipSequence -> viewModel.sequenceRuntime.skipLocal()
            RemoteCommand.SkipSequenceToEnd -> viewModel.sequenceRuntime.skipToEndLocal()
            RemoteCommand.StartLiveStack -> {
                requireCamera()
                viewModel.startLiveStack()
            }
            RemoteCommand.PauseLiveStack -> viewModel.stacking.live.pause("remote_pause")
            is RemoteCommand.SetGuideExposureRunning -> {
                requireGuide()
                viewModel.setGuideExposureRunning(command.enabled)
            }
            RemoteCommand.StartGuiding -> {
                requireGuide()
                viewModel.startGuiding()
            }
            is RemoteCommand.SetGuideRunning -> {
                requireGuide()
                viewModel.setGuideRunning(command.enabled)
            }
            RemoteCommand.StartGuideCalibration -> {
                requireGuide()
                viewModel.startGuideCalibration()
            }
            RemoteCommand.ClearGuideCalibration -> viewModel.clearGuideCalibration()
            RemoteCommand.AutoSelectGuideStar -> {
                requireGuide()
                viewModel.autoSelectGuideStar()
            }
            is RemoteCommand.SelectGuideStar -> {
                requireGuide()
                viewModel.selectGuideStar(command.x, command.y)
            }
            is RemoteCommand.SetGuideExposure -> {
                requireGuide()
                viewModel.setGuideExposure(command.microseconds)
            }
            is RemoteCommand.SetGuideGain -> {
                requireGuide()
                viewModel.setGuideGain(command.value)
            }
            is RemoteCommand.SetGuidePixelFormat -> {
                requireGuide()
                val format = PixelFormat.entries.firstOrNull { it.name == command.format }
                    ?: error("unsupported pixel format")
                viewModel.setGuidePixelFormat(format)
            }
            is RemoteCommand.SetFilterWheelPosition -> {
                requireFilterWheel()
                viewModel.setFilterWheelPosition(command.position)
            }
            RemoteCommand.ResetFilterWheel -> {
                requireFilterWheel()
                viewModel.resetFilterWheel()
            }
            is RemoteCommand.SetFilterWheelSlotName -> {
                requireFilterWheel()
                viewModel.setFilterWheelSlotName(command.index, command.name)
            }
            is RemoteCommand.SetFilterWheelSlotCount -> {
                requireFilterWheel()
                viewModel.setFilterWheelSlotCount(command.count)
            }
            is RemoteCommand.SetFilterWheelBidirectional -> {
                requireFilterWheel()
                viewModel.setFilterWheelBidirectional(command.enabled)
            }
            RemoteCommand.OpenCover -> {
                requireCover()
                viewModel.openCover()
            }
            RemoteCommand.CloseCover -> {
                requireCover()
                viewModel.closeCover()
            }
            RemoteCommand.HaltCover -> {
                requireCover()
                viewModel.haltCover()
            }
            is RemoteCommand.SetCalibratorBrightness -> {
                requireCover()
                viewModel.setCalibratorBrightness(command.value)
            }
            RemoteCommand.CalibratorOff -> {
                requireCover()
                viewModel.calibratorOff()
            }
            is RemoteCommand.MoveRotatorTo -> {
                requireRotator()
                viewModel.moveRotatorTo(command.angleDegrees)
            }
            is RemoteCommand.MoveRotatorRelative -> {
                requireRotator()
                viewModel.moveRotatorRelative(command.deltaDegrees)
            }
            RemoteCommand.HaltRotator -> {
                requireRotator()
                viewModel.haltRotator()
            }
            RemoteCommand.HomeRotator -> {
                requireRotator()
                viewModel.homeRotator()
            }
            RemoteCommand.ZeroRotator -> {
                requireRotator()
                viewModel.zeroRotator()
            }
            is RemoteCommand.SetPowerBoxDcOutput -> {
                requirePowerBox()
                viewModel.setPowerBoxDcOutput(command.index, command.enabled)
            }
            is RemoteCommand.SetPowerBoxUsbOutput -> {
                requirePowerBox()
                viewModel.setPowerBoxUsbOutput(command.index, command.enabled)
            }
            is RemoteCommand.SetPowerBoxUsbMaster -> {
                requirePowerBox()
                viewModel.setPowerBoxUsbMaster(command.enabled)
            }
            is RemoteCommand.SetPowerBoxDewEnabled -> {
                requirePowerBox()
                viewModel.setPowerBoxDewEnabled(command.index, command.enabled)
            }
            is RemoteCommand.SetPowerBoxDewMode -> {
                requirePowerBox()
                val mode = DewHeaterMode.entries.firstOrNull { it.name == command.mode }
                    ?: error("unsupported dew heater mode")
                viewModel.setPowerBoxDewMode(command.index, mode)
            }
            is RemoteCommand.SetPowerBoxDewPower -> {
                requirePowerBox()
                viewModel.setPowerBoxDewPower(command.index, command.value)
            }
            is RemoteCommand.SetPowerBoxInterfaceNames -> {
                requirePowerBox()
                viewModel.setPowerBoxInterfaceNames(command.names)
            }
        }
    }

    private fun configureSequence(command: RemoteCommand.ConfigureSequence) {
        val runtime = viewModel.sequenceRuntime
        require(!runtime.running() && !runtime.locked.value) { "sequence is running or locked" }
        runtime.setMode(SequenceEditorMode.Simple)
        val draft = runtime.draft.value
        val rows: List<SimpleExposureRow> = if (command.rows.isNotEmpty()) {
            command.rows.map { row ->
                SimpleExposureRow(
                    filterName = row.filterName,
                    exposureSeconds = row.exposureSeconds,
                    gain = row.gain,
                    offset = row.offset,
                    count = row.count,
                    binX = row.binX.coerceIn(1, 16),
                    binY = row.binY.coerceIn(1, 16),
                    enabled = row.enabled,
                    imageType = row.imageType
                )
            }
        } else {
            val mutable = draft.rows.toMutableList()
            val first = mutable.firstOrNull() ?: SimpleExposureRow(
                filterName = null,
                exposureSeconds = command.exposureSeconds,
                gain = command.gain,
                offset = -1,
                count = command.count
            )
            if (mutable.isEmpty()) mutable += first
            else mutable[0] = first.copy(
                exposureSeconds = command.exposureSeconds,
                gain = command.gain,
                count = command.count,
                enabled = true
            )
            mutable
        }
        if (command.fullDraft) {
            runtime.updateDraft(SimpleSequenceDraft(
                title = command.title,
                raHours = command.raHours,
                decDegrees = command.decDegrees,
                rows = rows,
                positionAngleDeg = command.positionAngleDeg,
                coolToC = command.coolToC,
                slewBefore = command.slewBefore,
                centerBefore = command.centerBefore,
                guideBefore = command.guideBefore,
                autofocusBefore = command.autofocusBefore,
                rotateBefore = command.rotateBefore,
                ditherEvery = command.ditherEvery,
                ditherPixels = command.ditherPixels,
                altitudeEndDeg = command.altitudeEndDeg,
                endStopGuide = command.endStopGuide,
                endWarm = command.endWarm,
                endStopTracking = command.endStopTracking,
                endGoHome = command.endGoHome,
                endCloseCover = command.endCloseCover,
                targets = command.targets.map { target ->
                    SimpleSequenceTarget(
                        name = target.name,
                        raHours = target.raHours,
                        decDegrees = target.decDegrees,
                        positionAngleDeg = target.positionAngleDeg,
                        enabled = target.enabled,
                        panelNumber = target.panelNumber,
                        panelRow = target.panelRow,
                        panelColumn = target.panelColumn,
                        mosaicRows = target.mosaicRows,
                        mosaicColumns = target.mosaicColumns,
                        overlapPercent = target.overlapPercent,
                        mosaicPlanName = target.mosaicPlanName,
                        mosaicTraversal = target.mosaicTraversal,
                        mosaicStartCorner = target.mosaicStartCorner,
                        mosaicCenterRaHours = target.mosaicCenterRaHours,
                        mosaicCenterDecDeg = target.mosaicCenterDecDeg
                    )
                }
            ))
        } else {
            runtime.updateDraft(draft.copy(
                title = command.title,
                raHours = command.raHours,
                decDegrees = command.decDegrees,
                rows = rows
            ))
        }
    }

    private fun setSequenceDocument(command: RemoteCommand.SetSequenceDocument) {
        val runtime = viewModel.sequenceRuntime
        require(!runtime.running() && !runtime.locked.value) { "sequence is running or locked" }
        runtime.importUnsavedDocument(command.json)
    }

    private fun startMountLease(owner: String, direction: MountDirection, durationMs: Int) {
        require(viewModel.mountConnectionState.value == MountConnectionState.Connected) {
            "mount is not connected"
        }
        val existing = mountLease
        require(existing == null || existing.owner == owner) { "another remote controller owns mount motion" }
        viewModel.startRemoteMountManualMove(direction, owner)
        extendMountLease(owner, direction, durationMs)
    }

    private fun renewMountLease(owner: String, durationMs: Int) {
        val lease = mountLease
        require(lease != null && lease.owner == owner) { "mount lease is not active" }
        extendMountLease(owner, lease.direction, durationMs)
    }

    private fun extendMountLease(owner: String, direction: MountDirection, durationMs: Int) {
        mountLeaseJob?.cancel()
        val expiresAt = System.currentTimeMillis() + durationMs
        mountLease = MountLease(owner, direction, expiresAt)
        mountLeaseJob = scope.launch {
            delay(durationMs.toLong() + 100L)
            if (mountLease?.expiresAtMs == expiresAt) stopMountLease(owner)
        }
    }

    private fun stopMountLease(owner: String? = null) {
        val lease = mountLease
        if (lease == null || (owner != null && lease.owner != owner)) return
        mountLeaseJob?.cancel()
        mountLeaseJob = null
        mountLease = null
        viewModel.releaseRemoteMountManualMove(lease.owner)
    }

    private fun releaseMountLease() {
        val lease = mountLease ?: return
        mountLeaseJob?.cancel()
        mountLeaseJob = null
        mountLease = null
        viewModel.releaseRemoteMountManualMove(lease.owner)
    }

    private fun startServer() {
        val page = runCatching {
            context.assets.open("remote/index.html").bufferedReader().use { it.readText() }
        }.getOrElse { throw IllegalStateException("remote page is unavailable", it) }
        val tokens = checkNotNull(credentials)
        var lastFailure: Throwable? = null
        for (port in PORT_START..PORT_END) {
            val candidate = RemoteHttpServer(port, tokens, this, page)
            try {
                candidate.start(5_000, false)
                server = candidate
                return
            } catch (failure: Throwable) {
                lastFailure = failure
                candidate.stop()
            }
        }
        throw IllegalStateException("no remote port is available", lastFailure)
    }

    private fun startNetworkMonitor() {
        networkJob?.cancel()
        networkJob = scope.launch {
            while (isActive) {
                refreshAddresses()
                server?.activeClientCount()?.let(::clientsChanged)
                delay(2_000)
            }
        }
    }

    private fun refreshAddresses() {
        val found = RemoteNetwork.addresses(context)
        val host = preferredRemoteHost(found, preferHotspot = _state.value.useHotspot)
        val port = server?.listeningPort ?: return
        val tokens = credentials ?: return
        val control = host?.let {
            remoteUrl(it, port, "session?token=${encodeUrl(tokens.controlToken)}")
        }
        val view = host?.let {
            remoteUrl(it, port, "session?token=${encodeUrl(tokens.viewToken)}")
        }
        _state.update {
            it.copy(
                addresses = found.map(RemoteNetworkAddress::host).distinct(),
                controlUrl = control,
                viewUrl = view
            )
        }
    }

    private fun startFramePipelines() {
        frameJobs += scope.launch(Dispatchers.Default) {
            viewModel.capturePreviewFrame.collect { frame ->
                if (frame != null) {
                    latestMain.set(frame.bitmap)
                    encodeIfVisible("main", frame.bitmap, frame.sequence)
                }
            }
        }
        frameJobs += scope.launch(Dispatchers.Default) {
            viewModel.stacking.preview.collect { bitmap ->
                if (bitmap == null) stackFrame.set(null)
                else {
                    latestStack.set(bitmap)
                    encodeIfVisible("stack", bitmap, stackSequence.incrementAndGet())
                }
            }
        }
        frameJobs += scope.launch(Dispatchers.Default) {
            viewModel.guideDisplayFrame.collect { frame ->
                if (frame != null) {
                    latestGuide.set(frame.bitmap)
                    encodeIfVisible("guide", frame.bitmap, frame.sequence)
                }
            }
        }
    }

    private fun encodeIfVisible(kind: String, bitmap: Bitmap, sequence: Long) {
        if (clients <= 0) return
        val previous = frame(kind)
        val now = System.currentTimeMillis()
        val interval = (1_000.0 / imageFps(power.thermalStatus)).toLong().coerceAtLeast(200L)
        if (previous != null && now - previous.capturedAtMs < interval) return
        runCatching { RemoteJpegEncoder.encode(bitmap) }
            .onSuccess { bytes ->
                if (bytes.isNotEmpty()) frameSlot(kind).set(EncodedRemoteFrame(sequence, now, bytes))
            }
    }

    private fun encodeLatest(kind: String, bitmap: Bitmap) {
        scope.launch(Dispatchers.Default) {
            runCatching { RemoteJpegEncoder.encode(bitmap) }
                .onSuccess { bytes ->
                    if (bytes.isNotEmpty()) {
                        val sequence = when (kind) {
                            "main" -> mainSequence.incrementAndGet()
                            "stack" -> stackSequence.incrementAndGet()
                            else -> guideSequence.incrementAndGet()
                        }
                        frameSlot(kind).set(EncodedRemoteFrame(sequence, System.currentTimeMillis(), bytes))
                    }
                }
        }
    }

    private fun frameSlot(kind: String): AtomicReference<EncodedRemoteFrame?> = when (kind) {
        "main" -> mainFrame
        "stack" -> stackFrame
        else -> guideFrame
    }

    private fun startLocalOnlyHotspot() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException("Nearby Wi-Fi permission is required for the offline hotspot")
        }
        val wifi = context.getSystemService(WifiManager::class.java)
        wifi.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
            override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                hotspotReservation?.close()
                hotspotReservation = reservation
                @Suppress("DEPRECATION")
                val legacy = reservation.wifiConfiguration
                val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    reservation.softApConfiguration.ssid
                } else legacy?.SSID.orEmpty()
                val passphrase = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    reservation.softApConfiguration.passphrase.orEmpty()
                } else legacy?.preSharedKey.orEmpty()
                _state.update {
                    it.copy(
                        hotspotSsid = ssid,
                        hotspotPassphrase = passphrase,
                        message = "Offline hotspot is running"
                    )
                }
                scope.launch {
                    delay(750)
                    refreshAddresses()
                }
            }

            override fun onStopped() {
                hotspotReservation = null
                _state.update {
                    it.copy(
                        hotspotSsid = null,
                        hotspotPassphrase = null,
                        message = "Offline hotspot stopped"
                    )
                }
            }

            override fun onFailed(reason: Int) {
                _state.update {
                    it.copy(message = "Offline hotspot failed with code $reason")
                }
            }
        }, Handler(Looper.getMainLooper()))
    }

    override fun close() {
        if (closed) return
        closed = true
        stop()
        if (_state.value.phase == RemoteHostPhase.ERROR) {
            onServiceStopped()
        }
        scope.cancel()
    }

    private fun imageFps(thermalStatus: Int): Double = when {
        thermalStatus >= 5 -> 0.2
        thermalStatus >= 4 -> 0.4
        thermalStatus >= 3 -> 1.0
        else -> 2.0
    }

    private fun updatePreviewRenderRate() {
        if (_state.value.phase != RemoteHostPhase.RUNNING) return
        val fps = when {
            localUiVisible -> 30
            clients > 0 && power.thermalStatus < 3 -> 3
            clients > 0 -> 2
            else -> 1
        }
        viewModel.setRemotePreviewFps(fps)
    }

    private fun cameraLabel(state: ConnectionState): String = when (state) {
        ConnectionState.Disconnected -> "disconnected"
        ConnectionState.Enumerating -> "enumerating"
        ConnectionState.Connecting -> "connecting"
        is ConnectionState.Connected -> "connected"
        is ConnectionState.Error -> "error"
    }

    private fun mountLabel(state: MountConnectionState): String = when (state) {
        MountConnectionState.Disconnected -> "disconnected"
        MountConnectionState.Connecting -> "connecting"
        MountConnectionState.Connected -> "connected"
        is MountConnectionState.Error -> "error"
    }

    private fun temperatureC(tenths: Int): Double? = if (tenths == 0) null else tenths / 10.0

    private fun requireCamera() {
        require(viewModel.connectionState.value is ConnectionState.Connected) { "camera is not connected" }
    }

    private fun requireFocuser() {
        require(viewModel.eafConnected.value) { "focuser is not connected" }
    }

    private fun requireGuide() {
        require(viewModel.guideConnectionState.value is ConnectionState.Connected) {
            "guide camera is not connected"
        }
    }

    private fun requireFilterWheel() {
        require(viewModel.filterWheelConnected.value) { "filter wheel is not connected" }
    }

    private fun requireCover() {
        require(viewModel.coverConnected.value) { "cover calibrator is not connected" }
    }

    private fun requireRotator() {
        require(viewModel.rotatorConnected.value) { "rotator is not connected" }
    }

    private fun requirePowerBox() {
        require(viewModel.powerBoxConnected.value) { "power box is not connected" }
    }

    private fun guideStarJson(star: GuideStar): JSONObject = JSONObject()
        .put("x", star.x.toDouble())
        .put("y", star.y.toDouble())
        .put("snr", star.snr.toDouble())
        .put("radiusPx", star.radiusPx.takeIf { it.isFinite() }?.toDouble() ?: JSONObject.NULL)
        .put("saturated", star.saturated)

    private fun guideStarArray(stars: List<GuideStar>): JSONArray {
        val array = JSONArray()
        stars.take(300).forEach { array.put(guideStarJson(it)) }
        return array
    }

    private fun guideCalibrationJson(calibration: GuideCalibration): JSONObject = JSONObject()
        .put("eastXPerMs", calibration.eastXPerMs.toDouble())
        .put("eastYPerMs", calibration.eastYPerMs.toDouble())
        .put("northXPerMs", calibration.northXPerMs.toDouble())
        .put("northYPerMs", calibration.northYPerMs.toDouble())
        .put("pulseMs", calibration.pulseMs)
        .put("eastSteps", calibration.eastSteps)
        .put("northSteps", calibration.northSteps)
        .put("eastTravelPx", calibration.eastTravelPx.toDouble())
        .put("northTravelPx", calibration.northTravelPx.toDouble())
        .put("raBacklashMs", calibration.raBacklashMs)
        .put("decBacklashMs", calibration.decBacklashMs)
        .put("fitResidualPx", calibration.fitResidualPx.toDouble())
        .put("raReturnResidualPx", calibration.raReturnResidualPx.toDouble())
        .put("decReturnResidualPx", calibration.decReturnResidualPx.toDouble())
        .put("eastRatePxPerSec", calibration.eastRatePxPerSec.toDouble())
        .put("northRatePxPerSec", calibration.northRatePxPerSec.toDouble())
        .put("advisories", JSONArray(calibration.advisories.map { it.name }))

    private fun powerBoxCapabilitiesJson(capabilities: GeminiPowerCapabilities): JSONObject {
        fun outputJson(
            output: com.indigo.mobileobservatory.accessories.power.PowerOutputCapability?
        ): Any = output?.let {
            JSONObject()
                .put("kind", it.kind.name)
                .put("index", it.index)
                .put("commandAddress", it.commandAddress)
        } ?: JSONObject.NULL
        return JSONObject()
            .put("identity", capabilities.identity)
            .put("firmware", capabilities.firmware)
            .put("dcOutputs", JSONArray(capabilities.dcOutputs.map(::outputJson)))
            .put("usbMasterOutput", outputJson(capabilities.usbMasterOutput))
            .put("usbOutputs", JSONArray(capabilities.usbOutputs.map(::outputJson)))
            .put("dewHeaters", JSONArray(capabilities.dewHeaters.map { heater ->
                JSONObject()
                    .put("index", heater.index)
                    .put("commandAddress", heater.commandAddress)
                    .put("supportedModes", JSONArray(heater.supportedModes.map { it.name }))
                    .put("supportsEnabledSwitch", heater.supportsEnabledSwitch)
                    .put("manualOutputMaximum", heater.manualOutputMaximum)
            }))
            .put("hasAmbientSensor", capabilities.hasAmbientSensor)
            .put("hasDeviceTemperatureSensor", capabilities.hasDeviceTemperatureSensor)
            .put("canControlOutputs", capabilities.canControlOutputs)
    }

    private fun powerBoxTelemetryJson(telemetry: GeminiPowerTelemetry): JSONObject = JSONObject()
        .put("statusFormat", telemetry.statusFormat.name)
        .put("dcOutputs", JSONArray(telemetry.dcOutputs))
        .put("usbMasterEnabled", telemetry.usbMasterEnabled ?: JSONObject.NULL)
        .put("usbOutputs", JSONArray(telemetry.usbOutputs))
        .put("usbControlCount", telemetry.usbControlCount)
        .put("dewHeaters", JSONArray(telemetry.dewHeaters.map { heater ->
            JSONObject()
                .put("enabled", heater.enabled)
                .put("mode", heater.mode?.name ?: JSONObject.NULL)
                .put("outputValue", heater.outputValue)
        }))
        .put("ambientSensorAttached", telemetry.ambientSensorAttached)
        .put("deviceTemperatureSensorAttached", telemetry.deviceTemperatureSensorAttached)
        .put("deviceTemperatureC", telemetry.deviceTemperatureC ?: JSONObject.NULL)
        .put("ambientTemperatureC", telemetry.ambientTemperatureC ?: JSONObject.NULL)
        .put("humidityPercent", telemetry.humidityPercent ?: JSONObject.NULL)
        .put("dewPointC", telemetry.dewPointC ?: JSONObject.NULL)
        .put("inputVoltageV", telemetry.inputVoltageV ?: JSONObject.NULL)
        .put("outputCurrentA", telemetry.outputCurrentA ?: JSONObject.NULL)
        .put("outputPowerW", telemetry.outputPowerW ?: JSONObject.NULL)

    private fun generateCredentials(): RemoteCredentials {
        val random = SecureRandom()
        fun token(): String {
            val bytes = ByteArray(24)
            random.nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
        return RemoteCredentials(controlToken = token(), viewToken = token())
    }

    private fun encodeUrl(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())

    private data class MountLease(
        val owner: String,
        val direction: MountDirection,
        val expiresAtMs: Long
    )

    private companion object {
        const val PORT_START = 37_821
        const val PORT_END = 37_830
    }
}
