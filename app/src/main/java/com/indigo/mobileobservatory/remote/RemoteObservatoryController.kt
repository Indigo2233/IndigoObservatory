package com.indigo.mobileobservatory.remote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.camera.ExposureLimits
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.sequence.SequenceEditorMode
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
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
) : RemoteHostPort, Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(RemoteObservatoryState())
    val state: StateFlow<RemoteObservatoryState> = _state.asStateFlow()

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
            .put("gain", viewModel.gain.value.toDouble())
            .put("gainLabel", gain?.label ?: "Gain")
            .put("gainUnit", gain?.unit ?: JSONObject.NULL)
            .put("binning", viewModel.binning.value)
            .put("longExposureEnabled", viewModel.longExposureEnabled.value)
            .put("sensorTemperatureC", temperatureC(viewModel.sensorTempTenths.value))
            .put("previewPaused", viewModel.previewPaused.value)
            .put("fps", viewModel.fps.value.toDouble())
        if (camera is ConnectionState.Connected) {
            cameraObject.put("name", camera.info.name)
                .put("sensorName", camera.info.sensorName ?: JSONObject.NULL)
                .put("width", camera.info.sensorWidth)
                .put("height", camera.info.sensorHeight)
        }
        if (gain != null) {
            cameraObject.put("gainMin", gain.min.toDouble())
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
        viewModel.mountCoordinates.value?.let {
            mountObject.put("raHours", it.raHours).put("decDegrees", it.decDeg)
        }

        val guideHistory = JSONArray()
        viewModel.guideHistory.value.takeLast(240).forEach { point ->
            guideHistory.put(JSONArray()
                .put(point.timestampMs)
                .put(point.raErrorPx.toDouble())
                .put(point.decErrorPx.toDouble()))
        }
        val guideObject = JSONObject()
            .put("running", viewModel.guideRunning.value)
            .put("calibrating", viewModel.guideCalibrating.value)
            .put("locked", viewModel.guideLocked())
            .put("status", viewModel.guideStatus.value)
            .put("raRmsPx", viewModel.guideRaRmsPx.value.toDouble())
            .put("decRmsPx", viewModel.guideDecRmsPx.value.toDouble())
            .put("totalRmsPx", viewModel.guideTotalRmsPx.value.toDouble())
            .put("history", guideHistory)

        val firstRow = draft.rows.firstOrNull()
        val sequenceObject = JSONObject()
            .put("phase", sequenceState.phase.name.lowercase())
            .put("message", sequenceState.message ?: JSONObject.NULL)
            .put("framesDone", sequenceState.framesDone)
            .put("plannedFrames", sequence.plannedFrameCount() ?: JSONObject.NULL)
            .put("mode", sequence.mode.value.name.lowercase())
            .put("locked", sequence.locked.value)
        firstRow?.let { row ->
            sequenceObject.put("title", draft.title)
                .put("raHours", draft.raHours)
                .put("decDegrees", draft.decDegrees)
                .put("exposureSeconds", row.exposureSeconds)
                .put("gain", row.gain)
                .put("count", row.count)
        }

        val stackObject = JSONObject()
            .put("phase", stack.phase.name.lowercase())
            .put("accepted", stack.accepted)
            .put("rejected", stack.rejected)
            .put("stars", stack.stars)
            .put("rmsPixels", stack.rmsPixels)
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
            .put("guide", guideObject)
            .put("mount", mountObject)
            .put("sequence", sequenceObject)
            .put("stack", stackObject)
            .put("frames", frames)
            .toString()
    }

    private suspend fun executeOnMain(command: RemoteCommand) {
        require(_state.value.phase == RemoteHostPhase.RUNNING) { "remote host is not running" }
        val sequenceCommand = command is RemoteCommand.ConfigureSequence ||
            command == RemoteCommand.StartSequence ||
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
            is RemoteCommand.SetPreviewPaused -> if (viewModel.previewPaused.value != command.paused) {
                requireCamera()
                viewModel.togglePreviewPause()
            }
            RemoteCommand.CaptureSnapshot -> {
                requireCamera()
                viewModel.capture()
            }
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
            is RemoteCommand.StartManualMove -> startMountLease(
                command.ownerToken, command.direction, command.durationMs
            )
            is RemoteCommand.RenewManualMove -> renewMountLease(command.ownerToken, command.durationMs)
            is RemoteCommand.StopManualMove -> stopMountLease(command.ownerToken)
            is RemoteCommand.ConfigureSequence -> configureSequence(command)
            RemoteCommand.StartSequence -> viewModel.sequenceRuntime.start()
            RemoteCommand.PauseSequence -> viewModel.sequenceRuntime.pause()
            RemoteCommand.ResumeSequence -> viewModel.sequenceRuntime.resume()
            RemoteCommand.StopSequence -> viewModel.sequenceRuntime.stop()
            RemoteCommand.StartLiveStack -> {
                requireCamera()
                viewModel.startLiveStack()
            }
            RemoteCommand.PauseLiveStack -> viewModel.stacking.live.pause("remote_pause")
        }
    }

    private fun configureSequence(command: RemoteCommand.ConfigureSequence) {
        val runtime = viewModel.sequenceRuntime
        require(!runtime.running() && !runtime.locked.value) { "sequence is running or locked" }
        runtime.setMode(SequenceEditorMode.Simple)
        val draft = runtime.draft.value
        val rows = draft.rows.toMutableList()
        val row = rows.firstOrNull() ?: SimpleExposureRow(
            filterName = null,
            exposureSeconds = command.exposureSeconds,
            gain = command.gain,
            offset = -1,
            count = command.count
        )
        if (rows.isEmpty()) rows += row
        else rows[0] = row.copy(
            exposureSeconds = command.exposureSeconds,
            gain = command.gain,
            count = command.count,
            enabled = true
        )
        runtime.updateDraft(draft.copy(
            title = command.title,
            raHours = command.raHours,
            decDegrees = command.decDegrees,
            rows = rows
        ))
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
