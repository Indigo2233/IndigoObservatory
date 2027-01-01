package com.indigo.mobileobservatory.remote.shared

import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaUi

import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.Volatile
import kotlin.random.Random

class RemoteWorkspaceController(
    private val httpClient: HttpClient = createRemotePlatformHttpClient(),
    private val pollIntervalMs: Long = 500L,
    private val statePollRetryMaxMs: Long = 8_000L,
    private val decodePreviewImage: (ByteArray) -> ImageBitmap? = ::decodeRemoteImage,
    private val decodeThumbnailImage: (ByteArray, Int) -> ImageBitmap? = ::decodeRemoteThumbnail
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(RemoteUiState())
    val state: StateFlow<RemoteUiState> = _state.asStateFlow()
    private val previewSemaphore = Semaphore(1)
    private val foregroundPreviewActive = MutableStateFlow(false)

    /** Client-side target search text. The target catalog lives on the client and never reaches the Host. */
    private val _targetQuery = MutableStateFlow("")
    val targetQuery: StateFlow<String> = _targetQuery.asStateFlow()

    fun setTargetQuery(query: String) {
        _targetQuery.value = query.take(MAX_TARGET_QUERY_LENGTH)
    }

    private val refreshSignal = Channel<Unit>(Channel.CONFLATED)
    // Off-screen charts cost no bandwidth. Clear them immediately, including during a pending poll.
    @Volatile private var cameraPanel: RemoteCameraPanel? = null

    internal fun requestCameraPanel(panel: RemoteCameraPanel?) {
        if (cameraPanel == panel) return
        cameraPanel = panel
        _state.update { previous ->
            val snapshot = previous.snapshot ?: return@update previous
            previous.copy(snapshot = snapshot.copy(frames = snapshot.frames.forPanel(null)))
        }
        if (panel != null) refreshSignal.trySend(Unit)
    }

    private var connectionJob: Job? = null
    private var previewJob: Job? = null
    private var guidePreviewJob: Job? = null
    private var manualMoveJob: Job? = null
    private var solarManualMoveJob: Job? = null
    private var controlHeartbeatJob: Job? = null
    private var filesRequestJob: Job? = null
    private var pendingControlRelease: Job? = null
    private var filesRequestGeneration: Long = 0L
    private val filesRequestLock = Mutex()
    @Volatile private var api: RemoteApi? = null
    private val controlInstanceId: String =
        generateRemoteInstanceId(if (remotePlatformName() == "android") "android" else "web")
    @Volatile private var controlCredential: String? = null
    private var manualOwnerToken: String? = null
    private var solarManualOwnerToken: String? = null
    private var lastPreviewKey: String? = null
    private var lastGuideSequence: Long = 0L
    private var lastPreviewRequestAtMs: Long = 0L
    private var lastGuideRequestAtMs: Long = 0L
    private var lastLink: String? = null
    @Volatile private var irisViewerCookie: String? = null
    @Volatile
    private var foreground: Boolean = true
    @Volatile
    private var mainPreviewVisible: Boolean = false
    @Volatile
    private var guidePreviewVisible: Boolean = false
    private val previewVisibilityLock = Mutex()
    private var mainPreviewHolders: Int = 0
    private var guidePreviewHolders: Int = 0
    @Volatile
    private var resetPreviewRequest: Boolean = false
    @Volatile
    private var resetGuidePreviewRequest: Boolean = false
    private var closed = false

    private val irisClient: RemoteIrisClient by lazy {
        RemoteIrisClient(
            scope = scope,
            canAsk = { _state.value.phase == RemoteConnectionPhase.CONNECTED && _state.value.iris.available },
            askCall = { requestId, question ->
                val currentApi = api
                if (currentApi == null) {
                    RemoteIrisAskOutcome(RemoteIrisAskKind.UNAVAILABLE, errorCode = "IRIS_UNAVAILABLE")
                } else {
                    val outcome = currentApi.askRemoteIris(requestId, question, controlCredential)
                    irisViewerCookie = currentApi.irisViewerCookie
                    outcome
                }
            },
            pollCall = { jobId ->
                api?.pollRemoteIris(jobId, controlCredential)
                    ?: RemoteIrisPollOutcome(RemoteIrisPollKind.UNAVAILABLE, errorCode = "IRIS_UNAVAILABLE")
            },
            cancelCall = { jobId ->
                api?.cancelRemoteIris(jobId, controlCredential)
                    ?: RemoteIrisCancelOutcome(RemoteIrisCancelKind.UNAVAILABLE)
            },
            onSessionInvalid = { handleSessionInvalid("连接已失效，请重新扫码") },
            current = { _state.value.iris },
            update = { transform -> _state.update { it.copy(iris = transform(it.iris)) } },
            actionCall = { proposalId, commandId, confirm ->
                val currentApi = api
                if (currentApi == null) {
                    RemoteIrisActionOutcome(RemoteIrisActionKind.UNAVAILABLE, errorCode = "IRIS_UNAVAILABLE")
                } else if (confirm) {
                    currentApi.confirmRemoteIrisAction(proposalId, commandId, controlCredential)
                } else {
                    currentApi.cancelRemoteIrisAction(proposalId, controlCredential)
                }
            },
        )
    }

    fun askIris(question: String) = irisClient.send(question)

    fun cancelIris() = irisClient.cancel()

    fun confirmIrisAction() = irisClient.confirmPendingAction()

    fun cancelIrisAction() = irisClient.cancelPendingAction()

    fun start(link: String? = null) {
        if (closed) return
        lastLink = link
        irisClient.reset()
        cancelConnection()
        cancelFileRequests()
        clearControlCredential()
        clearManualLease(notifyHost = false)
        clearSolarManualLease(notifyHost = false)
        api = null
        _state.value = RemoteUiState(
            phase = RemoteConnectionPhase.CONNECTING,
            pointingForeground = foreground,
            message = "正在连接主机…"
        )
        connectionJob = scope.launch { runConnection(link) }
    }

    fun reconnect() {
        if (closed) return
        if (connectionJob?.isActive == true && api != null) {
            refreshSignal.trySend(Unit)
            return
        }
        start(lastLink)
    }

    fun disconnect() {
        irisClient.reset()
        cancelFileRequests()
        clearManualLease(notifyHost = true)
        clearSolarManualLease(notifyHost = true)
        releaseControlLease(notifyHost = true)
        cancelConnection()
        api = null
        _state.value = RemoteUiState(phase = RemoteConnectionPhase.STOPPED)
    }

    fun close() {
        if (closed) return
        closed = true
        irisClient.reset()
        val currentApi = api
        val credential = controlCredential
        val previousRelease = pendingControlRelease?.takeIf { it.isActive }
        cancelConnection()
        cancelFileRequests()
        clearManualLease(notifyHost = false)
        clearSolarManualLease(notifyHost = false)
        clearControlCredential()
        api = null
        val releases = mutableListOf<Job>()
        if (previousRelease != null) releases += previousRelease
        if (currentApi != null && credential != null) {
            val releaseJob = scope.launch {
                withTimeoutOrNull(CONTROL_RELEASE_TIMEOUT_MS) {
                    runCatching { currentApi.requestControl("release", credential) }
                }
            }
            pendingControlRelease = releaseJob
            releases += releaseJob
        }
        if (releases.isEmpty()) {
            scope.cancel()
            httpClient.close()
        } else {
            val completion = scope.launch {
                releases.forEach { it.join() }
            }
            completion.invokeOnCompletion {
                scope.cancel()
                httpClient.close()
            }
        }
    }

    fun clearFeedback() {
        _state.update { it.copy(feedback = null) }
    }

    /**
     * Preview views call this while an image is actually visible. State-only
     * sessions keep both flags false and do not create Host frame demand.
     */
    fun setPreviewVisible(visible: Boolean) {
        val changed = withPreviewVisibilityLock {
            val wasVisible = mainPreviewHolders > 0
            mainPreviewHolders = (mainPreviewHolders + if (visible) 1 else -1).coerceAtLeast(0)
            val isVisible = mainPreviewHolders > 0
            if (wasVisible != isVisible) {
                resetPreviewRequest = true
                mainPreviewVisible = isVisible
            }
            wasVisible != isVisible
        }
        if (changed) refreshSignal.trySend(Unit)
    }

    fun setGuidePreviewVisible(visible: Boolean) {
        val changed = withPreviewVisibilityLock {
            val wasVisible = guidePreviewHolders > 0
            guidePreviewHolders = (guidePreviewHolders + if (visible) 1 else -1).coerceAtLeast(0)
            val isVisible = guidePreviewHolders > 0
            if (wasVisible != isVisible) {
                resetGuidePreviewRequest = true
                guidePreviewVisible = isVisible
            }
            wasVisible != isVisible
        }
        if (changed) refreshSignal.trySend(Unit)
    }

    fun setForeground(foreground: Boolean) {
        if (closed) return
        if (this.foreground == foreground) return
        this.foreground = foreground
        _state.update { it.copy(pointingForeground = foreground) }
        resetPreviewRequest = true
        resetGuidePreviewRequest = true
        if (!foreground) {
            stopManualMove()
            stopSolarManualMove()
            cancelControlHeartbeat()
        } else {
            refreshSignal.trySend(Unit)
        }
    }

    fun claimControl(takeover: Boolean = false) {
        val currentApi = api ?: run {
            publishFeedback(false, "未连接主机")
            return
        }
        val current = _state.value
        if (current.role != RemoteWorkspaceRole.CONTROL) {
            publishFeedback(false, "当前为观看端，不能申请控制权")
            return
        }
        if (current.controlBusy || current.phase != RemoteConnectionPhase.CONNECTED) return
        if (!takeover && current.isController && controlCredential != null) return
        _state.update { it.copy(controlBusy = true) }
        val action = if (takeover) "takeover" else "claim"
        scope.launch {
            try {
                val result = currentApi.requestControl(action, controlCredential)
                if (api !== currentApi || closed) {
                    if (result.ok && result.credential != null) {
                        currentApi.requestControl("release", result.credential)
                    }
                    return@launch
                }
                if (result.ok && result.credential != null) {
                    controlCredential = result.credential
                    val grantedControl = result.control.copy(
                        held = true,
                        isController = true,
                        epoch = result.control.epoch.takeIf { it > 0L }
                            ?: _state.value.snapshot?.control?.epoch ?: 0L
                    )
                    _state.update { previous ->
                        previous.copy(
                            controlBusy = false,
                            isController = true,
                            controlHeld = true,
                            snapshot = previous.snapshot?.copy(control = grantedControl),
                            feedback = null
                        )
                    }
                    if (foreground) startControlHeartbeat(currentApi)
                    refreshSignal.trySend(Unit)
                } else {
                    if (!result.control.isController) {
                        clearControlCredential()
                    }
                    val holderState = if (result.control.held || result.control.epoch > 0L) {
                        result.control.copy(isController = false)
                    } else {
                        _state.value.snapshot?.control?.copy(isController = false, held = false)
                            ?: result.control.copy(isController = false)
                    }
                    _state.update { previous ->
                        previous.copy(
                            controlBusy = false,
                            isController = false,
                            controlHeld = holderState.held,
                            snapshot = previous.snapshot?.copy(control = holderState),
                            feedback = RemoteFeedback(
                                false,
                                localizedControlError(result.message, holderState.held),
                                remoteEpochMillis()
                            )
                        )
                    }
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: RemoteApiException) {
                _state.update {
                    it.copy(
                        controlBusy = false,
                        feedback = RemoteFeedback(
                            false,
                            failure.message ?: "申请控制权失败",
                            remoteEpochMillis()
                        )
                    )
                }
                if (failure.requiresNewSession) {
                    handleSessionInvalid(failure.message ?: "连接已失效，请重新扫码")
                }
            } catch (failure: Throwable) {
                _state.update {
                    it.copy(
                        controlBusy = false,
                        feedback = RemoteFeedback(
                            false,
                            failure.message ?: "申请控制权失败",
                            remoteEpochMillis()
                        )
                    )
                }
            }
        }
    }

    fun releaseControl() {
        val currentApi = api
        val credential = controlCredential
        if (currentApi == null || credential == null) {
            publishFeedback(false, "当前没有控制权")
            return
        }
        stopManualMove()
        stopSolarManualMove()
        clearControlCredential()
        _state.update { previous ->
            previous.copy(
                isController = false,
                controlHeld = false,
                snapshot = previous.snapshot?.copy(
                    control = previous.snapshot.control.copy(isController = false, held = false)
                ),
                feedback = null
            )
        }
        pendingControlRelease = scope.launch {
            withTimeoutOrNull(CONTROL_RELEASE_TIMEOUT_MS) {
                runCatching { currentApi.requestControl("release", credential) }
            }
            refreshSignal.trySend(Unit)
        }
    }

    fun sendCommand(command: JsonObject, onSuccess: (() -> Unit)? = null) =
        sendForResult(command) { onSuccess?.invoke() }

    internal fun sendForResult(
        command: JsonObject,
        onFailure: (() -> Unit)? = null,
        onSuccess: (JsonObject?) -> Unit
    ) {
        val currentApi = api
        if (currentApi == null) {
            publishFeedback(false, "未连接主机")
            onFailure?.invoke()
            return
        }
        val current = _state.value
        if (current.role != RemoteWorkspaceRole.CONTROL) {
            publishFeedback(false, "只读观看，无法操作设备")
            onFailure?.invoke()
            return
        }
        val credential = controlCredential
        if (!current.isController || credential == null) {
            publishFeedback(false, "请先申请控制权")
            onFailure?.invoke()
            return
        }
        val type = command.str("type") ?: "command"
        if (type == "mount.precisionGoto.start" && "settings" in command &&
            current.snapshot?.supports(MAIN_CENTER_SETTINGS) != true
        ) {
            publishFeedback(false, "主机版本过旧，无法使用指定居中参数")
            onFailure?.invoke()
            return
        }
        val pointing = type in setOf("pointing.auxiliary.solve", "pointing.auxiliary.push", "mount.auxiliaryCenter.start")
        if (pointing && (!foreground || current.snapshot?.supports(AUXILIARY_POINTING) != true)) {
            onFailure?.invoke()
            return
        }
        if (current.snapshot?.supports(AUXILIARY_POINTING) != true && command.requiresCenterSupport()) {
            publishFeedback(false, "主机版本过旧，无法使用指定居中方式")
            onFailure?.invoke()
            return
        }
        if (!current.canControl && type != RemoteCommands.mountStop().str("type")) {
            onFailure?.invoke()
            return
        }
        scope.launch {
            if (api !== currentApi || credential != controlCredential || (pointing && !foreground)) {
                onFailure?.invoke()
                return@launch
            }
            _state.update { it.copy(busyCommand = type) }
            try {
                val result = currentApi.submitCommand(command, credential) {
                    api === currentApi && controlCredential == credential && !closed && (!pointing || foreground)
                }
                if (api !== currentApi || credential != controlCredential) {
                    onFailure?.invoke()
                    return@launch
                }
                _state.update {
                    it.copy(
                        busyCommand = null,
                        feedback = if (result.ok) null else RemoteFeedback(false, result.message, remoteEpochMillis())
                    )
                }
                if (result.ok) onSuccess(result.result) else onFailure?.invoke()
                refreshSignal.trySend(Unit)
            } catch (failure: CancellationException) {
                onFailure?.invoke()
                throw failure
            } catch (failure: RemoteApiException) {
                if (api === currentApi && credential == controlCredential) {
                    handleCommandFailure(failure)
                }
                onFailure?.invoke()
            } catch (failure: Throwable) {
                if (api === currentApi && credential == controlCredential) {
                    _state.update {
                        it.copy(
                            busyCommand = null,
                            feedback = RemoteFeedback(
                                false,
                                failure.message ?: "命令发送失败",
                                remoteEpochMillis()
                            )
                        )
                    }
                }
                onFailure?.invoke()
            }
        }
    }

    internal fun authorizeEquipmentCommand(): RemoteEquipmentCommandAuthorization? {
        val currentApi = api ?: return null
        val credential = controlCredential ?: return null
        val current = _state.value
        if (!current.canControl) return null
        return RemoteEquipmentCommandAuthorization(
            connection = currentApi,
            credential = credential,
            controlEpoch = current.snapshot?.control?.epoch ?: 0L
        )
    }

    internal fun isEquipmentCommandAuthorized(
        authorization: RemoteEquipmentCommandAuthorization
    ): Boolean = authorization.isStillAuthorized(api, controlCredential, _state.value)

    /**
     * Equipment settings use their own result channel. Do not inject these
     * commands into global feedback or accept a newer control credential.
     */
    internal suspend fun sendEquipmentCommand(
        authorization: RemoteEquipmentCommandAuthorization,
        command: JsonObject
    ): RemoteEquipmentCommandOutcome {
        val currentApi = api
        if (currentApi == null ||
            !authorization.isStillAuthorized(currentApi, controlCredential, _state.value)
        ) {
            return RemoteEquipmentCommandOutcome.Rejected("device_changed")
        }
        return try {
            val result = currentApi.submitCommand(command, authorization.credential) {
                authorization.isStillAuthorized(currentApi, controlCredential, _state.value)
            }
            if (!authorization.isStillAuthorized(api, controlCredential, _state.value)) {
                RemoteEquipmentCommandOutcome.Rejected("device_changed")
            } else if (result.ok) {
                refreshSignal.trySend(Unit)
                RemoteEquipmentCommandOutcome.Accepted(result.result)
            } else {
                RemoteEquipmentCommandOutcome.Rejected(result.message)
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: RemoteApiException) {
            if (!authorization.isStillAuthorized(api, controlCredential, _state.value)) {
                return RemoteEquipmentCommandOutcome.Rejected("device_changed")
            }
            if (failure.requiresNewSession) {
                val message = failure.message ?: "连接已失效，请重新扫码"
                handleSessionInvalid(message)
                RemoteEquipmentCommandOutcome.Rejected(message)
            } else {
                if (failure.statusCode == 409) refreshSignal.trySend(Unit)
                RemoteEquipmentCommandOutcome.Rejected(
                    localizedControlError(failure.message ?: "命令失败", controlHeld = true)
                )
            }
        } catch (failure: Throwable) {
            if (!authorization.isStillAuthorized(api, controlCredential, _state.value)) {
                return RemoteEquipmentCommandOutcome.Rejected("device_changed")
            }
            RemoteEquipmentCommandOutcome.Rejected(failure.message ?: "命令发送失败")
        }
    }

    /**
     * Fresh state for equipment save pre/post checks. The caller keeps the
     * original connection, credential and control epoch for the whole save.
     */
    internal suspend fun readEquipmentState(
        authorization: RemoteEquipmentCommandAuthorization
    ): RemoteEquipmentStateOutcome {
        val currentApi = api
        if (currentApi == null ||
            !authorization.isStillAuthorized(currentApi, controlCredential, _state.value)
        ) {
            return RemoteEquipmentStateOutcome.Rejected("device_changed")
        }
        return try {
            val snapshot = currentApi.fetchState(authorization.credential)
            when {
                !authorization.isStillAuthorized(api, controlCredential, _state.value) ||
                    snapshot.role != RemoteWorkspaceRole.CONTROL ||
                    !snapshot.control.isController ||
                    snapshot.control.epoch != authorization.controlEpoch ||
                    snapshot.equipmentSettings == null ->
                    RemoteEquipmentStateOutcome.Rejected("device_changed")
                else -> RemoteEquipmentStateOutcome.Current(snapshot)
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: RemoteApiException) {
            if (failure.requiresNewSession) {
                val message = failure.message ?: "连接已失效，请重新扫码"
                handleSessionInvalid(message)
                RemoteEquipmentStateOutcome.Rejected(message)
            } else {
                if (failure.statusCode == 409) refreshSignal.trySend(Unit)
                RemoteEquipmentStateOutcome.Rejected(
                    localizedControlError(failure.message ?: "读取状态失败", controlHeld = true)
                )
            }
        } catch (failure: Throwable) {
            RemoteEquipmentStateOutcome.Rejected(failure.message ?: "读取状态失败")
        }
    }

    // A late reply can arrive after the user closed the page. Cancel only that job,
    // never the newer observation now running on the same Host.
    private var polarAttempt = 0L
    private var ownedPolar: Long? = null

    internal fun startPolarWorkflow(command: JsonObject) {
        val attempt = ++polarAttempt
        sendForResult(command) { result ->
            val sequence = result?.long("sequence") ?: return@sendForResult
            if (attempt != polarAttempt) sendCommand(RemoteCommands.cancelPolar(sequence))
            else ownedPolar = sequence
        }
    }

    internal fun stopPolarWorkflow(displayedSequence: Long? = null) {
        // A lost POST response can leave us without the ID. An explicit stop may
        // name the observed job. Host also checks the seat epoch and current ID.
        if (displayedSequence != null && ownedPolar != null && ownedPolar != displayedSequence) {
            sendCommand(RemoteCommands.cancelPolar(displayedSequence))
            return
        }
        polarAttempt++
        val owned = displayedSequence ?: ownedPolar ?: return
        ownedPolar = null
        val latest = _state.value.snapshot?.polarSolve
        if (latest != null && (latest.sequence > owned || latest.sequence == owned &&
                latest.status in setOf("READY", "FAILED", "CANCELLED", "ALIGNED"))) return
        sendCommand(RemoteCommands.cancelPolar(owned))
    }

    internal fun releaseHeldMotion() {
        stopPolarWorkflow()
        stopManualMove()
        stopSolarManualMove()
    }

    fun startManualMove(direction: String) {
        val normalized = direction.uppercase()
        val currentApi = api ?: run {
            publishFeedback(false, "未连接主机")
            return
        }
        val current = _state.value
        val credential = controlCredential
        if (!foreground || !current.canControl || credential == null) {
            publishFeedback(false, "当前没有控制权")
            return
        }
        if (manualMoveJob?.isActive == true) {
            clearManualLease(notifyHost = true)
        }
        val token = generateManualOwnerToken()
        manualOwnerToken = token
        _state.update { it.copy(manualDirection = normalized) }
        manualMoveJob = scope.launch {
            try {
                var first = true
                while (isActive && manualOwnerToken == token) {
                    if (!foreground || !_state.value.canControl || controlCredential !== credential ||
                        _state.value.snapshot?.control?.epoch != current.snapshot?.control?.epoch
                    ) break
                    val command = if (first) {
                        RemoteCommands.startManualMove(token, normalized, MANUAL_LEASE_MS)
                    } else {
                        RemoteCommands.renewManualMove(token, MANUAL_LEASE_MS)
                    }
                    val result = currentApi.submitCommand(command, credential) {
                        foreground &&
                            _state.value.canControl &&
                            controlCredential === credential &&
                            _state.value.snapshot?.control?.epoch == current.snapshot?.control?.epoch &&
                            manualOwnerToken == token
                    }
                    if (manualOwnerToken != token || controlCredential !== credential) return@launch
                    if (!result.ok) {
                        _state.update {
                            it.copy(
                                feedback = RemoteFeedback(false, result.message, remoteEpochMillis()),
                                manualDirection = null
                            )
                        }
                        break
                    }
                    first = false
                    delay(MANUAL_RENEW_INTERVAL_MS)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                if (manualOwnerToken != token || controlCredential !== credential) return@launch
                _state.update {
                    it.copy(
                        feedback = RemoteFeedback(
                            false,
                            failure.message ?: "手动移动连接中断",
                            remoteEpochMillis()
                        ),
                        manualDirection = null
                    )
                }
            } finally {
                // A lost response does not prove the motor failed to start. Try an explicit release.
                if (manualOwnerToken == token) stopManualMove()
            }
        }
    }

    fun stopManualMove() {
        val token = manualOwnerToken ?: return
        manualOwnerToken = null
        manualMoveJob?.cancel()
        manualMoveJob = null
        _state.update { it.copy(manualDirection = null) }
        val currentApi = api ?: return
        val credential = controlCredential
        scope.launch {
            runCatching {
                currentApi.submitCommand(RemoteCommands.stopManualMove(token), credential) {
                    api === currentApi && controlCredential == credential && !closed
                }
            }
            refreshSignal.trySend(Unit)
        }
    }

    fun startSolarManualMove(direction: String) {
        val normalized = direction.uppercase()
        val currentApi = api ?: run {
            publishFeedback(false, "未连接主机")
            return
        }
        val current = _state.value
        val credential = controlCredential
        if (!foreground || !current.canControl || credential == null) {
            publishFeedback(false, "当前没有控制权")
            return
        }
        val manualMode = current.snapshot?.solarScan?.let {
            it.manualTrialPreparing || it.manualTrialRecording
        } ?: false
        clearSolarManualLease(notifyHost = true)
        val token = generateSolarOwnerToken()
        solarManualOwnerToken = token
        _state.update { it.copy(solarManualDirection = normalized) }
        solarManualMoveJob = scope.launch {
            try {
                while (isActive && solarManualOwnerToken == token) {
                    if (!foreground || !_state.value.canControl || controlCredential !== credential ||
                        _state.value.snapshot?.control?.epoch != current.snapshot?.control?.epoch
                    ) break
                    val command = RemoteCommands.solarHoldManualMove(normalized, token, manualMode)
                    val result = currentApi.submitCommand(command, credential) {
                        foreground &&
                            _state.value.canControl &&
                            controlCredential === credential &&
                            _state.value.snapshot?.control?.epoch == current.snapshot?.control?.epoch &&
                            solarManualOwnerToken == token
                    }
                    if (solarManualOwnerToken != token || controlCredential !== credential) return@launch
                    if (!result.ok) {
                        _state.update {
                            it.copy(
                                feedback = RemoteFeedback(false, result.message, remoteEpochMillis()),
                                solarManualDirection = null
                            )
                        }
                        break
                    }
                    delay(MANUAL_RENEW_INTERVAL_MS)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                if (solarManualOwnerToken != token || controlCredential !== credential) return@launch
                _state.update {
                    it.copy(
                        feedback = RemoteFeedback(
                            false,
                            failure.message ?: "太阳手动移动连接中断",
                            remoteEpochMillis()
                        ),
                        solarManualDirection = null
                    )
                }
            } finally {
                if (solarManualOwnerToken == token) stopSolarManualMove()
            }
        }
    }

    fun stopSolarManualMove() {
        val token = solarManualOwnerToken ?: return
        solarManualOwnerToken = null
        solarManualMoveJob?.cancel()
        solarManualMoveJob = null
        _state.update { it.copy(solarManualDirection = null) }
        val currentApi = api ?: return
        val credential = controlCredential
        scope.launch {
            runCatching {
                currentApi.submitCommand(RemoteCommands.solarReleaseManualMove(token), credential) {
                    api === currentApi && controlCredential == credential && !closed
                }
            }
            refreshSignal.trySend(Unit)
        }
    }

    fun deleteFile(entry: RemoteFileEntry, onSuccess: (() -> Unit)? = null) {
        deleteFile(entry.id, onSuccess)
    }

    fun deleteFile(fileId: String, onSuccess: (() -> Unit)? = null) {
        if (fileId.isBlank()) return
        sendCommand(RemoteCommands.deleteRemoteFile(fileId)) {
            refreshFilesAfterMutation()
            onSuccess?.invoke()
        }
    }

    fun restoreTrashFile(entry: RemoteFileEntry) {
        restoreTrashFile(entry.id)
    }

    fun restoreTrashFile(fileId: String) {
        if (fileId.isBlank()) return
        sendCommand(RemoteCommands.restoreRemoteFile(fileId)) {
            refreshFilesAfterMutation()
        }
    }

    fun deleteTrashFile(entry: RemoteFileEntry) {
        deleteTrashFile(entry.id)
    }

    fun deleteTrashFile(fileId: String) {
        if (fileId.isBlank()) return
        sendCommand(RemoteCommands.deleteRemoteTrashFile(fileId)) {
            refreshFilesAfterMutation()
        }
    }

    fun renameFile(entry: RemoteFileEntry, stem: String) {
        renameFile(entry.id, stem)
    }

    fun renameFile(fileId: String, stem: String) {
        if (fileId.isBlank()) return
        val normalized = stem.trim()
        if (normalized.isEmpty()) {
            publishFeedback(false, "新文件名不能为空")
            return
        }
        sendCommand(RemoteCommands.renameRemoteFile(fileId, normalized)) {
            refreshFilesAfterMutation()
        }
    }

    private var mediaImportJob: Job? = null

    fun importMedia() {
        val picker = remoteMediaPicker ?: return
        val credential = controlCredential ?: return
        val current = _state.value
        if (closed || !current.canControl || current.files.importBusy ||
            current.snapshot?.supports("files.import") != true) return
        _state.update { it.copy(files = it.files.copy(importBusy = true, importError = null)) }
        // Safari needs the file chooser opened synchronously within the tap.
        mediaImportJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val response = picker.pickAndUpload(controlInstanceId, credential) ?: return@launch
                response.requireAccepted()
                if (isActive && controlCredential == credential && _state.value.canControl) {
                    refreshFilesAfterMutation()
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: RemoteApiException) {
                if (controlCredential != credential) return@launch
                if (failure.requiresNewSession) handleSessionInvalid(failure.message.orEmpty())
                else {
                    _state.update { it.copy(files = it.files.copy(importError = failure.message)) }
                    if (failure.statusCode == 403 || failure.statusCode == 409) refreshNow()
                }
            } finally {
                if (isActive && controlCredential == credential) {
                    _state.update { it.copy(files = it.files.copy(importBusy = false)) }
                }
            }
        }
    }

    fun cancelMediaImport() {
        mediaImportJob?.cancel()
        mediaImportJob = null
        _state.update { it.copy(files = it.files.copy(importBusy = false, importError = null)) }
    }

    private fun refreshFilesAfterMutation() {
        val files = _state.value.files
        loadFiles(files.scope, files.query)
    }

    /** A range preview never updates the global busy state. Invalidated seats discard late responses. */
    internal suspend fun requestStackRoi(
        edit: com.indigo.mobileobservatory.stacking.LiveStackEdit
    ): JsonObject? {
        val preview = edit.operation == com.indigo.mobileobservatory.stacking.StackOperation.ROI_PLAN
        require(preview || edit.operation == com.indigo.mobileobservatory.stacking.StackOperation.ROI_APPLY ||
            edit.operation == com.indigo.mobileobservatory.stacking.StackOperation.ROI_BIN)
        val currentApi = api ?: return null
        val credential = controlCredential ?: return null
        fun authorized() = api === currentApi && controlCredential == credential && _state.value.canControl
        if (!authorized()) return null
        return try {
            val reply = currentApi.submitCommand(edit.toCommandJson(), credential) {
                authorized() && !closed
            }
            if (!authorized() || !reply.ok) return null
            if (preview) reply.result else {
                refreshSignal.trySend(Unit)
                JsonObject(emptyMap())
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: RemoteApiException) {
            if (authorized()) handleCommandFailure(failure)
            null
        } catch (_: Exception) {
            null
        }
    }

    // Solar reconstruction and live calibration use a local SER picker without changing the Media query.
    internal suspend fun serRecordings(includePser: Boolean = false): ObservatoryMediaUi {
        val currentApi = api
        val credential = controlCredential
        fun authorized() = currentApi === api && credential == controlCredential && _state.value.canControl
        val denied = ObservatoryMediaUi(error = "当前无法读取录像")
        if (currentApi == null || credential == null || !authorized()) return denied
        return try {
            val items = mutableListOf<ObservatoryMediaItem>()
            var offset = 0
            while (true) {
                val page = currentApi.listFiles("recordings", offset, 200, if (includePser) "ser" else ".ser", credential)
                if (!authorized()) return denied
                for (file in page.files) {
                    if (file.isSerRecording(includePser)) {
                        items += ObservatoryMediaItem(file.id, file.name, file.kind, file.size,
                            file.modifiedMs, scope = file.scope)
                    }
                }
                offset += page.files.size
                if (page.files.isEmpty() || offset >= page.total || page.offset + page.files.size != offset) break
            }
            ObservatoryMediaUi(loaded = true, category = ObservatoryMediaCategory.VIDEOS,
                items = items.distinctBy { it.id })
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            if (authorized()) ObservatoryMediaUi(error = failure.message ?: denied.error) else denied
        }
    }

    fun loadFiles(scopeName: String = "all", query: String = "") {
        val currentApi = api ?: return
        val current = _state.value
        val credential = controlCredential
        if (!current.canControl || credential == null) {
            cancelFileRequests()
            _state.update {
                it.copy(
                    files = it.files.copy(
                        loading = false,
                        error = if (current.role == RemoteWorkspaceRole.CONTROL) {
                            "另一个控制端正在操作，当前不能读取文件"
                        } else {
                            "文件列表仅对控制端开放"
                        }
                    )
                )
            }
            return
        }
        _state.update {
            it.copy(
                files = it.files.copy(
                    loading = true,
                    loaded = false,
                    scope = scopeName,
                    query = query,
                    error = null
                )
            )
        }
        var requestGeneration = 0L
        val requestJob = scope.launch(start = CoroutineStart.LAZY) {
            val generation = requestGeneration
            try {
                val page = currentApi.listFiles(scopeName, 0, 100, query, credential)
                publishFilesIfCurrent(generation) { files ->
                    files.copy(
                        loading = false,
                        loaded = true,
                        total = page.total,
                        offset = page.offset,
                        limit = page.limit,
                        files = page.files,
                        refreshGeneration = generation,
                        error = null
                    )
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: RemoteApiException) {
                if (failure.requiresNewSession) {
                    if (isCurrentFileRequest(generation)) {
                        handleSessionInvalid(failure.message ?: "连接已失效，请重新扫码")
                    }
                } else {
                    publishFilesIfCurrent(generation) { files ->
                        files.copy(loading = false, error = failure.message)
                    }
                }
            } catch (failure: Throwable) {
                publishFilesIfCurrent(generation) { files ->
                    files.copy(
                        loading = false,
                        error = failure.message ?: "无法读取文件列表"
                    )
                }
            }
        }
        var previousJob: Job? = null
        requestGeneration = withFilesRequestLock {
            filesRequestGeneration += 1L
            previousJob = filesRequestJob
            filesRequestJob = requestJob
            filesRequestGeneration
        }
        previousJob?.cancel()
        requestJob.start()
    }

    /** Scope a local working copy to the original control grant, including each streamed chunk. */
    internal suspend fun <T> withMediaDownload(
        id: String,
        consume: suspend (String, String?, () -> Boolean) -> T
    ): T {
        val currentApi = checkNotNull(api)
        val credential = checkNotNull(controlCredential)
        fun authorized() = api === currentApi && controlCredential == credential && _state.value.canControl
        check(authorized())
        val url = currentApi.requestDownloadTicket(id, credential)
        check(authorized())
        return consume(url, currentApi.cookieHeader, ::authorized)
    }

    fun downloadFile(entry: RemoteFileEntry) {
        val currentApi = api ?: run {
            publishFeedback(false, "未连接主机")
            return
        }
        val credential = controlCredential
        if (!_state.value.canControl || credential == null) {
            publishFeedback(false, "当前无法读取文件")
            return
        }
        scope.launch {
            fun stillAuthorized() = api === currentApi && controlCredential == credential && _state.value.canControl
            val message = try {
                val ticketUrl = currentApi.requestDownloadTicket(entry.id, credential)
                if (!stillAuthorized()) return@launch
                saveRemoteFileToDevice(
                    url = ticketUrl,
                    fileName = entry.name,
                    cookieHeader = currentApi.cookieHeader
                )
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                "下载失败：${failure.message ?: "无法连接主机"}"
            }
            if (!stillAuthorized()) return@launch
            val ok = message.startsWith("已")
            _state.update {
                it.copy(
                    feedback = RemoteFeedback(ok, message, remoteEpochMillis())
                )
            }
        }
    }

    internal fun starTransport(): com.indigo.mobileobservatory.quality.StarTransport? {
        val reader = inspectionReader("inspection.stars") ?: return null
        val boundApi = api ?: return null
        val boundCredential = controlCredential ?: return null
        val grant = _state.value.snapshot?.control?.epoch ?: return null
        val groups = _state.value.snapshot?.supports("inspection.review") == true
        return object : com.indigo.mobileobservatory.quality.StarTransport {
            override val canReview = groups
            override val canCancelOpen = _state.value.snapshot?.supports("inspection.cancelOpen") == true
            private fun current(): Boolean {
                val state = _state.value
                return !closed && foreground && boundApi === api && state.canControl &&
                    boundCredential == controlCredential && grant == state.snapshot?.control?.epoch &&
                    state.snapshot.supports("inspection.stars") && state.snapshot.supports("inspection.review")
            }
            override suspend fun review(body: String): String {
                check(current())
                return boundApi.inspectGroup(body, grant, boundCredential).also { check(current()) }
            }
            // Local disposal can happen *after* losing the foreground. Only these
            // idempotent cleanup messages may outlive the page. Never replay a mutation,
            // attach a new credential or deliver a private response to the abandoned page.
            private fun cleanup(send: suspend () -> Unit) {
                scope.launch {
                    for (backoff in listOf(0L, 400L, 1_500L)) {
                        if (backoff != 0L) delay(backoff)
                        val state = _state.value
                        if (closed || boundApi !== api || controlCredential != boundCredential ||
                            !state.isController || state.snapshot?.control?.epoch != grant) return@launch
                        try {
                            if (withTimeoutOrNull(3_000) { send(); true } == true) return@launch
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (failure: RemoteApiException) {
                            if (!failure.inspectionBusy && failure.statusCode in 400..499) return@launch
                        }
                        catch (_: Exception) { /* A short connection loss can preserve the same grant. */ }
                    }
                }
            }
            override fun endReview(key: String, batch: String?) {
                if (!groups) return
                cleanup {
                    boundApi.inspectGroup(kotlinx.serialization.json.buildJsonObject {
                        put("action", kotlinx.serialization.json.JsonPrimitive(if (batch == null) "close" else "stop"))
                        put("key", kotlinx.serialization.json.JsonPrimitive(key))
                        batch?.let { put("batch", kotlinx.serialization.json.JsonPrimitive(it)) }
                    }.toString(), grant, boundCredential)
                }
            }
            override fun cancelReplacement(key: String, proposal: String) {
                if (!groups) return
                cleanup {
                    boundApi.inspectGroup(kotlinx.serialization.json.buildJsonObject {
                        put("action", kotlinx.serialization.json.JsonPrimitive("cancelReplacement"))
                        put("key", kotlinx.serialization.json.JsonPrimitive(key))
                        put("proposal", kotlinx.serialization.json.JsonPrimitive(proposal))
                    }.toString(), grant, boundCredential)
                }
            }
            override suspend fun record(parameters: Map<String, String>): String {
                if (parameters["source"] == "saved") requireRemoteInspectionId(parameters.getValue("id"))
                return reader.text(parameters)
            }
            override suspend fun image(parameters: Map<String, String>) = reader.image(parameters)
            override fun cancelOpen(request: String) {
                if (canCancelOpen) cleanup {
                    boundApi.inspection(mapOf("action" to "cancelOpen", "epoch" to grant.toString(),
                        "request" to request), boundCredential)
                }
            }
            override fun cancelMeasurement(key: String, request: String) {
                cleanup {
                    boundApi.inspection(mapOf("action" to "cancelMeasurement", "epoch" to grant.toString(),
                        "key" to key, "request" to request), boundCredential)
                }
            }
            override fun close(key: String) {
                cleanup {
                    boundApi.inspection(mapOf("action" to "release", "key" to key,
                        "epoch" to grant.toString()), boundCredential)
                }
            }
        }
    }

    private val inspectionPermit = Semaphore(1)
    private val reviewThumbnailPermit = Semaphore(1)

    /** Bind each request to one connection and lease, including decode completion. */
    internal fun inspectionReader(capability: String, run: String? = null): InspectionReader? {
        val currentApi = api ?: return null
        val credential = controlCredential ?: return null
        val epoch = _state.value.snapshot?.control?.epoch ?: return null
        fun authorized(): Boolean {
            val s = _state.value
            return !closed && api === currentApi && controlCredential == credential &&
                s.canControl && s.snapshot?.control?.epoch == epoch && s.snapshot.control.isController &&
                s.snapshot.supports(capability) &&
                (run == null || s.snapshot.sequence.archive?.run == run)
        }
        // A grant can arrive behind a system picker or in a hidden tab. Keep the
        // binding stable, but require visibility for every read, retry and result.
        if (!authorized()) return null
        fun current() = foreground && authorized()
        return InspectionReader(::current, decodePreviewImage) { query ->
            suspend fun read(): ByteArray {
                check(current())
                return currentApi.inspection(query + ("epoch" to epoch.toString()), credential, ::current)
                    .also { check(current()) }
            }
            when (query["action"]) {
                "release", "cancelMeasurement", "cancelOpen" -> read()
                "reviewThumb" -> reviewThumbnailPermit.withPermit { read() }
                else -> inspectionPermit.withPermit { read() }
            }
        }
    }

    private var filePreviewJob: Job? = null

    fun openMediaPreview(entry: RemoteFileEntry, index: Int = 0) {
        val currentApi = api ?: return
        val credential = controlCredential ?: return
        val state = _state.value
        if (!state.canControl || index < 0) return
        val kind = entry.kind.uppercase()
        val frames = kind in setOf("FIT", "FITS", "FTS", "SER", "PSER", "MP4", "JPG", "JPEG", "PNG", "WEBP") &&
            state.snapshot?.supports("files.preview") == true
        val previewable = frames || kind in setOf("JPG", "JPEG", "PNG", "WEBP")
        if (index > 0 && !frames) return
        val previous = state.mediaPreview?.takeIf {
            it.itemId == entry.id && it.contentRevision == entry.contentRevision
        }
        val request = RemoteMediaPreview(entry.id, entry.name, entry.kind,
            bitmap = previous?.bitmap, loading = previewable, frameIndex = index,
            frameCount = previous?.frameCount ?: 1, contentRevision = entry.contentRevision)
        // StateFlow compares structurally. Keep an in-flight identical request, while a
        // settled or failed frame at the same index still retries.
        if (previous == request && filePreviewJob?.isActive == true) return
        filePreviewJob?.cancel()
        filePreviewJob = null
        _state.update {
            if (api === currentApi && controlCredential == credential && it.canControl)
                it.copy(mediaPreview = request) else it
        }
        // An equal request can leave the previous instance in StateFlow; compare by value.
        val published = _state.value
        if (!previewable || published.mediaPreview != request ||
            api !== currentApi || controlCredential != credential || !published.canControl) return
        filePreviewJob = scope.launch {
            foregroundPreviewActive.value = true
            val result = try {
                val (bytes, count) = if (frames) {
                    previewSemaphore.withPermit {
                        currentApi.fetchFileFrame(entry.id, index, credential, entry.contentRevision)
                    }
                } else {
                    currentApi.fetchFileBytes(entry.id, credential) to 1
                }
                val bitmap = decodeRemoteImage(bytes)
                request.copy(bitmap = bitmap, frameCount = count, loading = false,
                    error = if (bitmap == null) "无法显示此文件" else null)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                request.copy(loading = false, error = failure.message ?: "无法读取文件")
            } finally {
                if (filePreviewJob === currentCoroutineContext()[Job]) {
                    foregroundPreviewActive.value = false
                }
            }
            _state.update {
                if (api !== currentApi || controlCredential != credential || !it.canControl ||
                    it.mediaPreview != request) it else it.copy(mediaPreview = result)
            }
        }
    }

    suspend fun loadFileThumbnail(fileId: String, sizePx: Int = 256): ImageBitmap? {
        val currentApi = api ?: return null
        val credential = controlCredential ?: return null
        val current = _state.value
        if (!foreground || !current.canControl || sizePx !in 64..1024) return null
        if (current.snapshot?.supports("files.preview") != true) return null
        val entry = current.files.files.firstOrNull { it.id == fileId } ?: return null
        fun stillCurrent(): Boolean {
            val state = _state.value
            return !closed && foreground && currentApi === api && controlCredential == credential &&
                state.canControl && state.snapshot?.control?.epoch == current.snapshot.control.epoch &&
                (state.files.files === current.files.files || state.files.files.any {
                    it.id == fileId && it.contentRevision == entry.contentRevision
                })
        }
        val kind = entry.kind.uppercase()
        val previewable = kind in setOf("FIT", "FITS", "FTS", "SER", "PSER", "MP4", "JPG", "JPEG", "PNG", "WEBP")
        if (!previewable) return null
        foregroundPreviewActive.first { !it }
        return previewSemaphore.withPermit {
            if (!stillCurrent()) return@withPermit null
            try {
                val bytes = currentApi.fetchFileThumbnail(entry.id, sizePx, credential, entry.contentRevision)
                    ?: return@withPermit null
                if (!stillCurrent()) return@withPermit null
                decodeThumbnailImage(bytes, sizePx)?.takeIf { stillCurrent() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
        }
    }

    fun clearMediaPreview() {
        filePreviewJob?.cancel()
        filePreviewJob = null
        foregroundPreviewActive.value = false
        _state.update { it.copy(mediaPreview = null) }
    }

    fun refreshNow() {
        refreshSignal.trySend(Unit)
    }

    private suspend fun runConnection(link: String?) {
        val session = try {
            openRemoteSession(httpClient, link)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            _state.value = RemoteUiState(
                phase = RemoteConnectionPhase.ERROR,
                message = failure.message ?: "无法连接主机"
            )
            return
        }
        val currentApi = RemoteApi(
            httpClient = httpClient,
            baseUrl = session.baseUrl,
            cookieHeader = session.cookieHeader,
            clientKind = session.clientKind,
            instanceId = controlInstanceId,
            initialIrisViewerCookie = irisViewerCookie,
        )
        api = currentApi
        var retryDelayMs = 500L
        while (currentCoroutineContext().isActive) {
            try {
                val credentialAtRequest = controlCredential
                val requestedPanel = cameraPanel.takeIf { foreground && credentialAtRequest != null }
                val snapshot = currentApi.fetchState(credentialAtRequest, requestedPanel)
                // Never attach an in-flight private response to a released or replaced seat.
                if (api !== currentApi || credentialAtRequest != controlCredential) continue
                ensureProtocolCompatible(snapshot)
                val effectiveController = snapshot.control.isController && credentialAtRequest != null
                if (!effectiveController && credentialAtRequest != null) clearControlCredential()
                val expectedCredential = if (effectiveController) credentialAtRequest else null
                if (!effectiveController) cancelFileRequests()
                val now = remoteEpochMillis()
                _state.update { previous ->
                    if (api !== currentApi || expectedCredential != controlCredential) return@update previous
                    previous.copy(
                        phase = RemoteConnectionPhase.CONNECTED,
                        message = null,
                        baseUrl = session.baseUrl,
                        role = snapshot.role,
                        isController = effectiveController,
                        controlHeld = snapshot.control.held,
                        snapshot = snapshot.copy(
                            control = snapshot.control.copy(isController = effectiveController),
                            frames = snapshot.frames.forPanel(requestedPanel?.takeIf {
                                effectiveController && snapshot.role == RemoteWorkspaceRole.CONTROL &&
                                    snapshot.camera.connected && foreground && it == cameraPanel
                            })
                        ),
                        lastUpdatedAtMs = now,
                        connectedAtMs = previous.connectedAtMs ?: now,
                        files = if (
                            snapshot.role == RemoteWorkspaceRole.CONTROL &&
                            effectiveController
                        ) previous.files else RemoteFilesState(),
                        guidePreview = previous.guidePreview.takeIf { effectiveController },
                        mediaPreview = previous.mediaPreview.takeIf { effectiveController }
                    )
                }
                if (api !== currentApi || expectedCredential != controlCredential) continue
                irisClient.applyAvailability(snapshot.iris)
                if (foreground && effectiveController && controlHeartbeatJob?.isActive != true) {
                    startControlHeartbeat(currentApi)
                }
                updatePreviews(currentApi, snapshot, controlCredential)
                retryDelayMs = 500L
                withTimeoutOrNull(pollIntervalMs) { refreshSignal.receive() }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: RemoteApiException) {
                if (failure.requiresNewSession) {
                    handleSessionInvalid(failure.message ?: "连接已失效，请重新扫码")
                    break
                }
                if (failure.statusCode in 400..499) {
                    releaseHeldMotion()
                    irisClient.reset()
                    _state.update {
                        it.copy(
                            phase = RemoteConnectionPhase.ERROR,
                            message = failure.message
                        )
                    }
                    break
                }
                markReconnecting(failure.message ?: "主机暂时不可达，正在重连…", retryDelayMs)
                awaitRetry(retryDelayMs)
                retryDelayMs = (retryDelayMs * 2L).coerceAtMost(statePollRetryMaxMs)
            } catch (failure: RemoteProtocolException) {
                releaseHeldMotion()
                _state.update {
                    it.copy(
                        phase = RemoteConnectionPhase.ERROR,
                        message = failure.message ?: "主机数据不兼容"
                    )
                }
                break
            } catch (failure: Throwable) {
                markReconnecting(
                    failure.message ?: "主机暂时不可达，正在重连…",
                    retryDelayMs
                )
                awaitRetry(retryDelayMs)
                retryDelayMs = (retryDelayMs * 2L).coerceAtMost(statePollRetryMaxMs)
            }
        }
    }

    private suspend fun awaitRetry(delayMs: Long) {
        withTimeoutOrNull(delayMs) { refreshSignal.receive() }
    }

    private fun ensureProtocolCompatible(snapshot: RemoteSnapshot) {
        if (snapshot.protocolVersion < REQUIRED_PROTOCOL_VERSION) {
            throw RemoteProtocolException(
                "主机版本过旧，请更新靛空台"
            )
        }
        if (snapshot.minimumClientVersion > CLIENT_PROTOCOL_VERSION) {
            throw RemoteProtocolException(
                "客户端版本过旧，请更新客户端"
            )
        }
    }

    private var stackPreviewOverride: Boolean? = null

    /** A local monitor choice. Never switch the Host display or alter its recording mode. */
    fun selectStackPreview(accumulated: Boolean?) {
        if (stackPreviewOverride == accumulated) return
        stackPreviewOverride = accumulated
        previewJob?.cancel()
        previewJob = null
        lastPreviewKey = null
        lastPreviewRequestAtMs = 0L
        _state.update { it.copy(preview = null) }
        refreshSignal.trySend(Unit)
    }

    private fun RemoteFramesInfo.currentKind(): String = when (stackPreviewOverride) {
        true -> "stack"
        false -> "main"
        null -> preferredKind
    }

    internal val focusMeter = com.indigo.mobileobservatory.ui.components.PreviewFocusMeter { bitmap, selection ->
        val current = api ?: return@PreviewFocusMeter null
        val credential = controlCredential ?: return@PreviewFocusMeter null
        val state = _state.value
        val image = state.preview?.takeIf { it.kind == "main" && it.bitmap === bitmap }
            ?: return@PreviewFocusMeter null
        if (!state.canControl) return@PreviewFocusMeter null
        try {
            current.measureFocus(image.sequence, selection, credential)?.takeIf {
                api === current && credential == controlCredential && _state.value.canControl
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    private fun updatePreviews(
        currentApi: RemoteApi,
        snapshot: RemoteSnapshot,
        controlCredential: String?
    ) {
        if (!foreground || !mainPreviewVisible) {
            previewJob?.cancel()
            previewJob = null
            lastPreviewKey = null
            lastPreviewRequestAtMs = 0L
            resetPreviewRequest = false
            if (_state.value.preview != null) {
                _state.update { it.copy(preview = null) }
            }
        } else {
            updateMainPreview(currentApi, snapshot.frames, controlCredential)
        }
        if (!foreground || !guidePreviewVisible || controlCredential == null) {
            guidePreviewJob?.cancel()
            guidePreviewJob = null
            lastGuideSequence = 0L
            lastGuideRequestAtMs = 0L
            resetGuidePreviewRequest = false
            if (_state.value.guidePreview != null) {
                _state.update { it.copy(guidePreview = null) }
            }
        } else {
            updateGuidePreview(currentApi, snapshot.frames, controlCredential)
        }
    }

    private fun updateMainPreview(
        currentApi: RemoteApi,
        frames: RemoteFramesInfo,
        controlCredential: String?
    ) {
        val kind = frames.currentKind()
        val sequence = if (kind == "stack") frames.stack else frames.main
        val now = remoteEpochMillis()
        if (resetPreviewRequest) {
            resetPreviewRequest = false
            previewJob?.cancel()
            previewJob = null
            lastPreviewKey = null
            lastPreviewRequestAtMs = 0L
        }
        if (sequence <= 0L) {
            if (_state.value.preview != null) {
                _state.update { it.copy(preview = null) }
            }
        }
        val key = "$kind:$sequence"
        if (key != lastPreviewKey) {
            previewJob?.cancel()
            previewJob = null
            lastPreviewKey = key
            lastPreviewRequestAtMs = 0L
        }
        if (previewJob?.isActive == true) return
        val elapsed = now - lastPreviewRequestAtMs
        if (lastPreviewRequestAtMs != 0L &&
            elapsed >= 0L && elapsed < PREVIEW_DEMAND_REFRESH_MS
        ) return
        lastPreviewRequestAtMs = now
        previewJob = scope.launch {
            try {
                var actualSequence = sequence
                val cachedSequence = _state.value.preview
                    ?.takeIf { it.kind == kind }
                    ?.sequence
                    ?.takeIf { it > 0L }
                val bytes = currentApi.fetchFrame(
                    kind = kind,
                    controlCredential = controlCredential,
                    onSequence = { actualSequence = it },
                    ifNoneMatch = cachedSequence?.let { "\"$it\"" }
                ) ?: return@launch
                val bitmap = decodePreviewImage(bytes) ?: return@launch
                _state.update { state ->
                    if (api === currentApi && lastPreviewKey == key &&
                        state.snapshot?.frames?.currentKind() == kind
                    ) {
                        state.copy(
                            preview = RemotePreviewImage(
                                kind = kind,
                                sequence = actualSequence,
                                bitmap = bitmap,
                                receivedAtMs = remoteEpochMillis()
                            )
                        )
                    } else state
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: RemoteApiException) {
                if (failure.requiresNewSession) handleSessionInvalid(failure.message ?: "连接已失效，请重新扫码")
            } catch (_: Throwable) {
                // The heartbeat retries a missed preview without polling every frame.
            }
        }
    }

    private fun updateGuidePreview(
        currentApi: RemoteApi,
        frames: RemoteFramesInfo,
        controlCredential: String
    ) {
        val guideSequence = frames.guide
        val now = remoteEpochMillis()
        if (resetGuidePreviewRequest) {
            resetGuidePreviewRequest = false
            guidePreviewJob?.cancel()
            guidePreviewJob = null
            lastGuideSequence = 0L
            lastGuideRequestAtMs = 0L
        }
        if (guideSequence <= 0L) {
            if (_state.value.guidePreview != null) {
                _state.update { it.copy(guidePreview = null) }
            }
        }
        if (guideSequence != lastGuideSequence) {
            guidePreviewJob?.cancel()
            guidePreviewJob = null
            lastGuideSequence = guideSequence
            lastGuideRequestAtMs = 0L
        }
        if (guidePreviewJob?.isActive == true) return
        val elapsed = now - lastGuideRequestAtMs
        if (lastGuideRequestAtMs != 0L &&
            elapsed >= 0L && elapsed < PREVIEW_DEMAND_REFRESH_MS
        ) return
        lastGuideRequestAtMs = now
        guidePreviewJob = scope.launch {
            try {
                val cachedSequence = _state.value.guidePreview?.sequence?.takeIf { it > 0L }
                val bytes = currentApi.fetchFrame(
                    kind = "guide",
                    controlCredential = controlCredential,
                    ifNoneMatch = cachedSequence?.let { "\"$it\"" }
                ) ?: return@launch
                val bitmap = decodePreviewImage(bytes) ?: return@launch
                _state.update {
                    if (api !== currentApi || controlCredential != this@RemoteWorkspaceController.controlCredential ||
                        !it.isController || lastGuideSequence != guideSequence
                    ) return@update it
                    it.copy(
                        guidePreview = RemotePreviewImage(
                            kind = "guide",
                            sequence = guideSequence,
                            bitmap = bitmap,
                            receivedAtMs = remoteEpochMillis()
                        )
                    )
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: RemoteApiException) {
                if (failure.requiresNewSession) handleSessionInvalid(failure.message ?: "连接已失效，请重新扫码")
            } catch (_: Throwable) {
                // The heartbeat retries a missed guide preview.
            }
        }
    }

    private fun markReconnecting(message: String, retryDelayMs: Long) {
        releaseHeldMotion()
        _state.update {
            if (it.phase == RemoteConnectionPhase.STOPPED || it.phase == RemoteConnectionPhase.ERROR) it
            else it.copy(
                phase = RemoteConnectionPhase.RECONNECTING,
                message = "${message}（${(retryDelayMs / 100L).coerceAtLeast(1L) / 10.0} 秒后重试）"
            )
        }
    }

    private fun handleSessionInvalid(message: String) {
        irisClient.reset()
        cancelConnection()
        cancelFileRequests()
        clearControlCredential()
        clearManualLease(notifyHost = false)
        clearSolarManualLease(notifyHost = false)
        api = null
        _state.update {
            RemoteUiState(
                phase = RemoteConnectionPhase.ERROR,
                message = message.takeIf(String::isNotBlank) ?: "连接已失效，请重新扫码"
            )
        }
    }

    private fun handleCommandFailure(failure: RemoteApiException) {
        if (failure.requiresNewSession) {
            handleSessionInvalid(failure.message ?: "连接已失效，请重新扫码")
        } else {
            _state.update {
                it.copy(
                    busyCommand = null,
                    feedback = RemoteFeedback(
                        false,
                        localizedControlError(failure.message ?: "命令失败", controlHeld = true),
                        remoteEpochMillis()
                    )
                )
            }
            if (failure.statusCode == 409) {
                refreshSignal.trySend(Unit)
            }
        }
    }

    internal fun publishFeedback(ok: Boolean, message: String) {
        _state.update {
            it.copy(feedback = RemoteFeedback(ok, message, remoteEpochMillis()))
        }
    }

    private fun cancelConnection() {
        connectionJob?.cancel()
        connectionJob = null
        previewJob?.cancel()
        previewJob = null
        guidePreviewJob?.cancel()
        guidePreviewJob = null
        lastPreviewKey = null
        lastGuideSequence = 0L
        lastPreviewRequestAtMs = 0L
        lastGuideRequestAtMs = 0L
    }

    private fun clearManualLease(notifyHost: Boolean) {
        val token = manualOwnerToken ?: return
        manualOwnerToken = null
        manualMoveJob?.cancel()
        manualMoveJob = null
        _state.update { it.copy(manualDirection = null) }
        if (notifyHost) {
            val currentApi = api
            val credential = controlCredential
            if (currentApi != null) {
                scope.launch {
                    runCatching {
                        currentApi.submitCommand(RemoteCommands.stopManualMove(token), credential) {
                            api === currentApi && controlCredential == credential && !closed
                        }
                    }
                }
            }
        }
    }

    private fun clearSolarManualLease(notifyHost: Boolean) {
        val token = solarManualOwnerToken ?: return
        solarManualOwnerToken = null
        solarManualMoveJob?.cancel()
        solarManualMoveJob = null
        _state.update { it.copy(solarManualDirection = null) }
        if (notifyHost) {
            val currentApi = api
            val credential = controlCredential
            if (currentApi != null) {
                scope.launch {
                    runCatching {
                        currentApi.submitCommand(
                            RemoteCommands.solarReleaseManualMove(token),
                            credential
                        ) {
                            api === currentApi && controlCredential == credential && !closed
                        }
                    }
                }
            }
        }
    }

    private fun startControlHeartbeat(currentApi: RemoteApi) {
        controlHeartbeatJob?.cancel()
        controlHeartbeatJob = scope.launch {
            while (isActive) {
                delay(CONTROL_HEARTBEAT_INTERVAL_MS)
                if (!foreground) break
                val credential = controlCredential ?: break
                try {
                    val result = currentApi.requestControl("heartbeat", credential)
                    if (!result.ok) {
                        if (controlCredential == credential) {
                            clearControlCredential()
                            _state.update { previous ->
                                previous.copy(
                                    isController = false,
                                    controlHeld = result.control.held,
                                    snapshot = previous.snapshot?.copy(
                                        control = result.control.copy(isController = false)
                                    ),
                                    feedback = RemoteFeedback(
                                        false,
                                        "控制权已失效，请重新申请",
                                        remoteEpochMillis()
                                    )
                                )
                            }
                            refreshSignal.trySend(Unit)
                        }
                        break
                    }
                    if (controlCredential == credential) {
                        _state.update { previous ->
                            previous.copy(
                                isController = true,
                                controlHeld = true,
                                snapshot = previous.snapshot?.copy(
                                    control = result.control.copy(
                                        held = true,
                                        isController = true
                                    )
                                )
                            )
                        }
                    }
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: RemoteApiException) {
                    if (failure.requiresNewSession) {
                        handleSessionInvalid(failure.message ?: "连接已失效，请重新扫码")
                        break
                    }
                } catch (_: Throwable) {
                    // Transient network failure: keep the credential until the
                    // next state poll or heartbeat confirms whether it is valid.
                }
            }
        }
    }

    private fun cancelControlHeartbeat() {
        controlHeartbeatJob?.cancel()
        controlHeartbeatJob = null
    }

    private fun clearControlCredential() {
        controlCredential = null
        cancelMediaImport()
        clearManualLease(notifyHost = false)
        clearSolarManualLease(notifyHost = false)
        cancelControlHeartbeat()
        guidePreviewJob?.cancel()
        lastGuideSequence = 0L
        lastGuideRequestAtMs = 0L
        cancelFileRequests()
        _state.update { previous ->
            if (!previous.isController) previous else previous.copy(
                isController = false,
                busyCommand = null,
                files = RemoteFilesState(),
                mediaPreview = null,
                guidePreview = null,
                feedback = null,
                // Only the Host can project a public snapshot. Keep no private fields while waiting.
                snapshot = previous.snapshot?.let {
                    RemoteSnapshot(role = it.role, control = it.control.copy(isController = false))
                }
            )
        }
    }

    private fun releaseControlLease(notifyHost: Boolean) {
        val credential = controlCredential
        clearControlCredential()
        if (notifyHost && credential != null) {
            val currentApi = api
            if (currentApi != null) {
                pendingControlRelease = scope.launch {
                    withTimeoutOrNull(CONTROL_RELEASE_TIMEOUT_MS) {
                        runCatching { currentApi.requestControl("release", credential) }
                    }
                }
            }
        }
    }

    private fun cancelFileRequests() {
        clearMediaPreview()
        val previousJob = withFilesRequestLock {
            filesRequestGeneration += 1L
            val job = filesRequestJob
            filesRequestJob = null
            job
        }
        previousJob?.cancel()
    }

    private fun <T> withFilesRequestLock(block: () -> T): T {
        while (!filesRequestLock.tryLock()) {
            // The lock only guards in-memory field swaps and state publication.
        }
        return try {
            block()
        } finally {
            filesRequestLock.unlock()
        }
    }

    private fun <T> withPreviewVisibilityLock(block: () -> T): T {
        while (!previewVisibilityLock.tryLock()) {
            // Visibility changes only update in-memory holders and flags.
        }
        return try {
            block()
        } finally {
            previewVisibilityLock.unlock()
        }
    }

    private fun publishFilesIfCurrent(
        generation: Long,
        transform: (RemoteFilesState) -> RemoteFilesState
    ) {
        withFilesRequestLock {
            if (filesRequestGeneration == generation && _state.value.canControl) {
                _state.update { it.copy(files = transform(it.files)) }
            }
        }
    }

    private fun isCurrentFileRequest(generation: Long): Boolean =
        withFilesRequestLock {
            filesRequestGeneration == generation && _state.value.canControl
        }

    private fun localizedControlError(message: String, controlHeld: Boolean): String =
        when (message.trim()) {
            "another control client currently owns the host" ->
                "另一个控制端正在操作"
            "control lease is not active",
            "control credential is not active",
            "control credential required" ->
                "控制权已失效，请重新申请"
            "claim control after opening a control link",
            "control claim required" ->
                if (controlHeld) "另一个控制端正在操作" else "请先申请控制权"
            "control session required" ->
                "当前为观看端，没有控制资格"
            "control authority changed" ->
                "控制权已变更，本次操作未执行"
            else -> message.ifBlank { "控制操作失败" }
        }

    private fun generateSolarOwnerToken(): String {
        val prefix = if (remotePlatformName() == "android") "android" else "web"
        return "solar-$prefix-${remoteEpochMillis()}-${Random.nextInt(0, Int.MAX_VALUE).toString(16)}"
    }

    private fun generateManualOwnerToken(): String {
        val prefix = if (remotePlatformName() == "android") "android" else "web"
        return "$prefix-${remoteEpochMillis()}-${Random.nextInt(0, Int.MAX_VALUE).toString(16)}"
    }

    private companion object {
        const val REQUIRED_PROTOCOL_VERSION = 2
        const val CLIENT_PROTOCOL_VERSION = 2
        const val MAX_TARGET_QUERY_LENGTH = 80
        const val MANUAL_LEASE_MS = 1_200
        const val MANUAL_RENEW_INTERVAL_MS = 400L
        const val CONTROL_HEARTBEAT_INTERVAL_MS = 5_000L
        const val CONTROL_RELEASE_TIMEOUT_MS = 1_500L
        const val PREVIEW_DEMAND_REFRESH_MS = 2_000L
    }
}

internal fun RemoteFramesInfo.forPanel(panel: RemoteCameraPanel?): RemoteFramesInfo =
    if (histogram == null && coolingHistory.isEmpty()) this else copy(
        histogram = histogram.takeIf { panel == RemoteCameraPanel.IMAGE || panel == RemoteCameraPanel.BOTH },
        coolingHistory = if (panel == RemoteCameraPanel.DEVICE || panel == RemoteCameraPanel.BOTH) coolingHistory else emptyList()
    )

internal fun RemoteFileEntry.isSerRecording(includePser: Boolean): Boolean =
    scope == "recordings" && !id.startsWith("t-") &&
        (kind.equals("SER", true) || includePser && kind.equals("PSER", true))
