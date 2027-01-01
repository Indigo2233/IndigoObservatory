package com.indigo.mobileobservatory.remote

import android.graphics.BitmapFactory
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import com.indigo.mobileobservatory.astrometry.PlateSolveResult
import com.indigo.mobileobservatory.astrometry.FitsSolveHints
import com.indigo.mobileobservatory.astrometry.RemotePlateSolveOutcome
import com.indigo.mobileobservatory.astro.PushSolarBody
import com.indigo.mobileobservatory.ui.viewmodel.AuxiliaryCenterOffer
import com.indigo.mobileobservatory.remote.shared.AUXILIARY_POINTING
import com.indigo.mobileobservatory.remote.shared.parseAuxiliaryPointing
import com.indigo.mobileobservatory.remote.shared.parseAuxiliaryProgress
import com.indigo.mobileobservatory.remote.shared.parseAuxiliaryPush
import com.indigo.mobileobservatory.remote.shared.parsePrimaryEstimate
import com.indigo.mobileobservatory.astrometry.SolvedImageWcs
import com.indigo.mobileobservatory.media.ExternalMediaImportError
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.polar.RemotePolarSolveOutcome
import com.indigo.mobileobservatory.polar.RemotePolarSolveRequest
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.util.UUID
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Native Android client session bound to one remote Host. This class owns the
 * protocol transport, full Host telemetry, preview frames and command
 * execution. UI layers read the Host state from here instead of creating a
 * second, simplified device state.
 */
class RemoteClientController(
    private val cacheDirectory: File? = null,
    private val maxCacheBytes: Long = MAX_CACHE_BYTES
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(RemoteClientState())
    val state: StateFlow<RemoteClientState> = _state.asStateFlow()

    private val _previewFrame = MutableStateFlow<RemotePreviewFrame?>(null)
    val previewFrame: StateFlow<RemotePreviewFrame?> = _previewFrame.asStateFlow()

    private val _guideFrame = MutableStateFlow<RemotePreviewFrame?>(null)
    val guideFrame: StateFlow<RemotePreviewFrame?> = _guideFrame.asStateFlow()

    private val _fileList = MutableStateFlow(RemoteFileListState())
    val fileList: StateFlow<RemoteFileListState> = _fileList.asStateFlow()

    private val _trashList = MutableStateFlow(RemoteFileListState())
    val trashList: StateFlow<RemoteFileListState> = _trashList.asStateFlow()

    private val _fileTransfers = MutableStateFlow<Map<String, RemoteFileTransfer>>(emptyMap())
    val fileTransfers: StateFlow<Map<String, RemoteFileTransfer>> = _fileTransfers.asStateFlow()

    private val _commandFeedback = MutableStateFlow<RemoteCommandFeedback?>(null)
    val commandFeedback: StateFlow<RemoteCommandFeedback?> = _commandFeedback.asStateFlow()

    private val refreshSignal = Channel<Unit>(Channel.CONFLATED)

    private var connectionJob: Job? = null
    @Volatile
    private var session: RemoteClientHttpSession? = null
    @Volatile
    private var closed = false

    @Volatile
    private var previewKind: String? = null
    @Volatile
    private var previewSequence: Long = 0L
    @Volatile
    private var guidePreviewSequence: Long = 0L
    private var lastPreviewRequestAtMs: Long = 0L
    private var lastGuideRequestAtMs: Long = 0L

    private val previewLock = Any()
    private var previewJob: Job? = null
    private var pendingPreviewFrames: RemoteFramesTelemetry? = null

    private var fileListJob: Job? = null
    private var trashListJob: Job? = null
    private val downloadMutexLock = Any()
    private val downloadMutexes = mutableMapOf<String, Mutex>()
    private val thumbnailSemaphore = Semaphore(1)
    private val protectedCacheLock = Any()
    private val protectedCachePaths = mutableMapOf<String, Int>()
    private val retainedCacheLock = Any()
    private val retainedCachePaths = mutableMapOf<String, Int>()

    private val manualLock = Any()
    private var manualOwnerToken: String? = null
    private var manualRenewJob: Job? = null
    private val solarManualLock = Any()
    private var solarManualOwnerToken: String? = null
    private var solarManualRenewJob: Job? = null
    private var solarManualDirection: MountDirection? = null

    fun connect(controlLink: String) {
        if (closed) return
        connectionJob?.cancel()
        connectionJob = null
        cancelManualLease(notifyHost = false)
        cancelSolarManualLease()
        session?.close()
        session = null
        clearPreview()
        clearFiles()
        _commandFeedback.value = null
        _state.value = RemoteClientState(
            phase = RemoteClientPhase.CONNECTING,
            message = "正在连接 Host…"
        )
        connectionJob = scope.launch {
            var retryDelayMs = 500L
            var opened: RemoteClientHttpSession? = null
            try {
                opened = RemoteClientHttpSession.open(controlLink)
                opened.claimControl()
                if (!isActive) return@launch
                session = opened
                while (isActive) {
                    try {
                        val snapshot = opened.poll()
                        if (!isActive || session !== opened) return@launch
                        if (!snapshot.isController || snapshot.controlEpoch != _state.value.controlEpoch) {
                            cancelManualLease(notifyHost = false)
                            cancelSolarManualLease()
                        }
                        _state.value = snapshot.toClientState(opened.hostAddress)
                        retryDelayMs = 500L
                        schedulePreviewRefresh(opened, snapshot.frames)
                        withTimeoutOrNull(STATE_POLL_INTERVAL_MS) { refreshSignal.receive() }
                    } catch (failure: RemoteClientHttpException) {
                        if (failure.requiresNewSession) throw failure
                        if (!isActive || session !== opened) return@launch
                        stopMountManualMove()
                        stopSolarManualMove()
                        _state.value = _state.value.copy(
                            phase = RemoteClientPhase.RECONNECTING,
                            message = failure.message ?: "Host 暂时不可达，正在重连…"
                        )
                        delay(retryDelayMs)
                        retryDelayMs = min(retryDelayMs * 2L, MAX_RETRY_DELAY_MS)
                    } catch (failure: Throwable) {
                        if (failure is CancellationException) throw failure
                        if (!isActive || session !== opened) return@launch
                        stopMountManualMove()
                        stopSolarManualMove()
                        _state.value = _state.value.copy(
                            phase = RemoteClientPhase.RECONNECTING,
                            message = failure.message?.takeIf(String::isNotBlank)
                                ?: "无法连接 Host，正在重试…"
                        )
                        delay(retryDelayMs)
                        retryDelayMs = min(retryDelayMs * 2L, MAX_RETRY_DELAY_MS)
                    }
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                cancelManualLease(notifyHost = false)
                cancelSolarManualLease()
                opened?.close()
                if (session === opened) session = null
                clearPreview()
                clearFiles()
                _state.value = _state.value.copy(
                    phase = RemoteClientPhase.ERROR,
                    message = failure.message ?: "无法连接 Host"
                )
            }
        }
    }

    fun disconnect() {
        val token = synchronized(manualLock) {
            manualRenewJob?.cancel()
            manualRenewJob = null
            manualOwnerToken.also { manualOwnerToken = null }
        }
        val solarToken = synchronized(solarManualLock) {
            solarManualRenewJob?.cancel()
            solarManualRenewJob = null
            solarManualDirection = null
            solarManualOwnerToken.also { solarManualOwnerToken = null }
        }
        connectionJob?.cancel()
        connectionJob = null
        val oldSession = session
        session = null
        if (token != null && oldSession != null) {
            scope.launch { runCatching { oldSession.execute(RemoteCommand.StopManualMove(token)) } }
        }
        if (solarToken != null && oldSession != null) {
            scope.launch {
                runCatching { oldSession.execute(RemoteCommand.SolarReleaseManualMove(solarToken)) }
            }
        }
        if (oldSession != null) {
            Thread({
                runCatching { oldSession.releaseControl() }
            }, "indigo-remote-release").apply {
                isDaemon = true
                start()
            }
        }
        oldSession?.close()
        clearPreview()
        clearFiles()
        _commandFeedback.value = null
        _state.value = RemoteClientState()
    }

    override fun close() {
        if (closed) return
        closed = true
        disconnect()
        scope.cancel()
    }

    /**
     * Executes one native action on the Host. Results are also published to
     * [commandFeedback] so the existing UI can show common error feedback.
     */
    fun submit(command: RemoteCommand, onResult: ((Result<String>) -> Unit)? = null) {
        val current = session
        val currentState = _state.value
        if (current == null || !currentState.isRemoteActive) {
            val error = IllegalStateException("未连接 Host，命令未发送")
            _commandFeedback.value = RemoteCommandFeedback(false, commandType(command), error.message.orEmpty())
            onResult?.invoke(Result.failure(error))
            return
        }
        if (currentState.role != RemoteSessionRole.CONTROL) {
            val error = IllegalStateException("当前为只读会话，请扫描 Host 控制二维码")
            _commandFeedback.value = RemoteCommandFeedback(false, commandType(command), error.message.orEmpty())
            onResult?.invoke(Result.failure(error))
            return
        }
        scope.launch {
            val result = runCatching { executeOn(current, command, publishFeedback = true) }
            onResult?.invoke(result)
        }
    }

    suspend fun executeAndWait(command: RemoteCommand): String {
        val current = session ?: throw IllegalStateException("未连接 Host")
        if (!_state.value.isRemoteActive) throw IllegalStateException("未连接 Host")
        if (_state.value.role != RemoteSessionRole.CONTROL) {
            throw IllegalStateException("当前为只读会话，请扫描 Host 控制二维码")
        }
        return executeOn(current, command, publishFeedback = true)
    }

    /** Executes a command and returns the Host's structured JSON response. */
    suspend fun executeJsonAndWait(command: RemoteCommand): JSONObject {
        val current = session ?: error("未连接 Host")
        if (!_state.value.isRemoteActive) error("未连接 Host")
        if (_state.value.role != RemoteSessionRole.CONTROL) {
            error("当前为只读会话，请扫描 Host 控制二维码")
        }
        try {
            val readTimeoutMs = when (command) {
                is RemoteCommand.SaveCameraDefaults -> 60_000
                RemoteCommand.RecommendSolarRoi -> {
                    val exposureMs = (_state.value.camera.exposureUs / 1_000f).toLong().coerceAtLeast(0L)
                    (exposureMs + 60_000L).coerceIn(45_000L, 3_600_000L).toInt()
                }
                else -> 8_000
            }
            val response = withContext(Dispatchers.IO) {
                command.requireSequenceSupport(_state.value.capabilities, _state.value.sequence.centerPolicy != null)
                requireCurrentPointingCommand(current, command)
                current.executeResponse(command, readTimeoutMs)
            }
            _commandFeedback.value = RemoteCommandFeedback(
                true,
                commandType(command),
                response.optString("message").takeIf(String::isNotBlank) ?: "命令已执行"
            )
            refreshSignal.trySend(Unit)
            return response
        } catch (failure: Throwable) {
            publishCommandFailure(command, failure)
            if (failure is RemoteClientHttpException && failure.requiresNewSession) {
                expireSession(current, failure.message ?: "Host 会话已失效，请重新连接")
            } else if (failure is RemoteClientHttpException && failure.statusCode == HttpURLConnection.HTTP_CONFLICT) {
                refreshSignal.trySend(Unit)
            }
            throw failure
        }
    }

    /**
     * Holds one directional manual-move lease. Renewals run in the controller
     * so a released or disconnected UI cannot keep the mount moving past the
     * Host's 1.5-second lease.
     */
    fun startMountManualMove(direction: MountDirection, durationMs: Int = MANUAL_LEASE_MS,
        token: String = "android-${UUID.randomUUID()}") {
        val current = session ?: return
        val status = _state.value
        if (status.phase != RemoteClientPhase.CONNECTED) return
        if (status.role != RemoteSessionRole.CONTROL || !status.isController) {
            publishCommandFailure(
                RemoteCommand.StartManualMove("", direction, durationMs),
                IllegalStateException("当前没有控制权")
            )
            return
        }
        stopSolarManualMove()
        stopMountManualMove()
        synchronized(manualLock) {
            manualRenewJob?.cancel()
            manualOwnerToken = token
            manualRenewJob = scope.launch {
                if (!isActive || session !== current || _state.value.controlEpoch != status.controlEpoch) return@launch
                val started = runCatching {
                    executeOn(current, RemoteCommand.StartManualMove(token, direction, durationMs), publishFeedback = false)
                }
                if (!isActive || session !== current) return@launch
                if (started.isFailure) {
                    synchronized(manualLock) {
                        if (manualOwnerToken == token) manualOwnerToken = null
                    }
                    publishCommandFailure(RemoteCommand.StartManualMove(token, direction, durationMs), started.exceptionOrNull())
                    return@launch
                }
                while (isActive && synchronized(manualLock) { manualOwnerToken == token }) {
                    delay(MANUAL_RENEW_INTERVAL_MS)
                    if (!isActive || synchronized(manualLock) { manualOwnerToken != token }) break
                    if (session !== current || _state.value.controlEpoch != status.controlEpoch ||
                        !_state.value.isController || _state.value.phase != RemoteClientPhase.CONNECTED
                    ) break
                    val renewed = runCatching {
                        executeOn(current, RemoteCommand.RenewManualMove(token, durationMs), publishFeedback = false)
                    }
                    if (renewed.isFailure) {
                        synchronized(manualLock) {
                            if (manualOwnerToken == token) manualOwnerToken = null
                        }
                        break
                    }
                }
            }
        }
    }

    fun stopMountManualMove(expectedToken: String? = null) {
        val token = synchronized(manualLock) {
            if (expectedToken != null && manualOwnerToken != expectedToken) return
            manualRenewJob?.cancel()
            manualRenewJob = null
            manualOwnerToken.also { manualOwnerToken = null }
        } ?: return
        val current = session ?: return
        scope.launch {
            runCatching { executeOn(current, RemoteCommand.StopManualMove(token), publishFeedback = false) }
        }
    }

    /**
     * Holds a solar manual-move lease while renewing it in the controller.
     * Leaving the screen, releasing the button, losing control or disconnecting
     * stops the Host movement within the lease window.
     */
    fun startSolarManualMove(direction: MountDirection, manual: Boolean) {
        val current = session ?: return
        val status = _state.value
        if (status.phase != RemoteClientPhase.CONNECTED) return
        if (status.role != RemoteSessionRole.CONTROL || !status.isController) {
            publishCommandFailure(
                RemoteCommand.SolarHoldManualMove(direction.name, "", manual),
                IllegalStateException("当前没有控制权")
            )
            return
        }
        stopMountManualMove()
        val token = "solar-${UUID.randomUUID()}"
        synchronized(solarManualLock) {
            solarManualRenewJob?.cancel()
            val previous = solarManualOwnerToken
            solarManualOwnerToken = token
            solarManualDirection = direction
            solarManualRenewJob = scope.launch {
                if (previous != null) {
                    runCatching {
                        executeOn(current, RemoteCommand.SolarReleaseManualMove(previous), publishFeedback = false)
                    }
                }
                if (!isActive || session !== current || _state.value.controlEpoch != status.controlEpoch) return@launch
                val started = runCatching {
                    executeOn(
                        current,
                        RemoteCommand.SolarHoldManualMove(direction.name, token, manual),
                        publishFeedback = false
                    )
                }
                if (!isActive || session !== current) return@launch
                if (started.isFailure) {
                    synchronized(solarManualLock) {
                        if (solarManualOwnerToken == token) {
                            solarManualOwnerToken = null
                            solarManualDirection = null
                        }
                    }
                    publishCommandFailure(
                        RemoteCommand.SolarHoldManualMove(direction.name, token, manual),
                        started.exceptionOrNull()
                    )
                    return@launch
                }
                while (isActive && synchronized(solarManualLock) { solarManualOwnerToken == token }) {
                    delay(MANUAL_RENEW_INTERVAL_MS)
                    if (!isActive || synchronized(solarManualLock) { solarManualOwnerToken != token }) break
                    if (session !== current || _state.value.controlEpoch != status.controlEpoch ||
                        !_state.value.isController || _state.value.phase != RemoteClientPhase.CONNECTED
                    ) break
                    val renewed = runCatching {
                        executeOn(
                            current,
                            RemoteCommand.SolarHoldManualMove(direction.name, token, manual),
                            publishFeedback = false
                        )
                    }
                    if (renewed.isFailure) {
                        synchronized(solarManualLock) {
                            if (solarManualOwnerToken == token) {
                                solarManualOwnerToken = null
                                solarManualDirection = null
                            }
                        }
                        break
                    }
                }
            }
        }
    }

    fun stopSolarManualMove(direction: MountDirection? = null) {
        val token = synchronized(solarManualLock) {
            if (direction != null && solarManualDirection != direction) return
            solarManualRenewJob?.cancel()
            solarManualRenewJob = null
            solarManualDirection = null
            solarManualOwnerToken.also { solarManualOwnerToken = null }
        } ?: return
        val current = session ?: return
        scope.launch {
            runCatching {
                executeOn(current, RemoteCommand.SolarReleaseManualMove(token), publishFeedback = false)
            }
        }
    }

    fun stopMountMotion() {
        cancelManualLease(notifyHost = false)
        cancelSolarManualLease()
        submit(RemoteCommand.StopMount)
    }

    private suspend fun executeOn(
        current: RemoteClientHttpSession,
        command: RemoteCommand,
        publishFeedback: Boolean
    ): String {
        try {
            val message = withContext(Dispatchers.IO) {
                command.requireSequenceSupport(_state.value.capabilities, _state.value.sequence.centerPolicy != null)
                requireCurrentPointingCommand(current, command)
                current.execute(command)
            }
            if (publishFeedback) {
                _commandFeedback.value = RemoteCommandFeedback(true, commandType(command), message)
            }
            refreshSignal.trySend(Unit)
            return message
        } catch (failure: Throwable) {
            if (publishFeedback) publishCommandFailure(command, failure)
            if (failure is RemoteClientHttpException && failure.requiresNewSession) {
                expireSession(current, failure.message ?: "Host 会话已失效，请重新连接")
            } else if (failure is RemoteClientHttpException && failure.statusCode == HttpURLConnection.HTTP_CONFLICT) {
                refreshSignal.trySend(Unit)
            }
            throw failure
        }
    }

    private fun publishCommandFailure(command: RemoteCommand, failure: Throwable?) {
        _commandFeedback.value = RemoteCommandFeedback(
            success = false,
            commandType = commandType(command),
            message = failure?.message?.takeIf(String::isNotBlank) ?: "Host 未接受该操作"
        )
    }

    private fun expireSession(current: RemoteClientHttpSession, message: String) {
        if (session !== current) return
        session = null
        current.close()
        cancelManualLease(notifyHost = false)
        cancelSolarManualLease()
        connectionJob?.cancel()
        connectionJob = null
        clearPreview()
        clearFiles()
        _state.value = _state.value.copy(
            phase = RemoteClientPhase.ERROR,
            message = message
        )
    }

    private fun cancelManualLease(notifyHost: Boolean) {
        val token = synchronized(manualLock) {
            manualRenewJob?.cancel()
            manualRenewJob = null
            manualOwnerToken.also { manualOwnerToken = null }
        }
        if (!notifyHost || token == null) return
        val current = session ?: return
        scope.launch { runCatching { current.execute(RemoteCommand.StopManualMove(token)) } }
    }

    private fun cancelSolarManualLease() {
        synchronized(solarManualLock) {
            solarManualRenewJob?.cancel()
            solarManualRenewJob = null
            solarManualDirection = null
            solarManualOwnerToken = null
        }
    }

    private fun clearPreview() {
        synchronized(previewLock) {
            previewJob?.cancel()
            previewJob = null
            pendingPreviewFrames = null
        }
        previewKind = null
        previewSequence = 0L
        guidePreviewSequence = 0L
        lastPreviewRequestAtMs = 0L
        lastGuideRequestAtMs = 0L
        _previewFrame.value = null
        _guideFrame.value = null
    }

    private fun schedulePreviewRefresh(
        opened: RemoteClientHttpSession,
        frames: RemoteFramesTelemetry
    ) {
        synchronized(previewLock) {
            pendingPreviewFrames = frames
            if (previewJob?.isActive == true) return
            previewJob = scope.launch {
                val self = coroutineContext[Job]
                while (isActive) {
                    val next = synchronized(previewLock) {
                        pendingPreviewFrames.also { pendingPreviewFrames = null }
                    } ?: break
                    if (opened !== session) break
                    fetchPreferredPreview(opened, next)
                    fetchGuidePreview(opened, next.guide)
                }
                val again = synchronized(previewLock) {
                    if (previewJob === self) previewJob = null
                    pendingPreviewFrames != null && opened === session
                }
                if (again) {
                    val latest = synchronized(previewLock) { pendingPreviewFrames } ?: return@launch
                    schedulePreviewRefresh(opened, latest)
                }
            }
        }
    }

    private fun fetchPreferredPreview(
        opened: RemoteClientHttpSession,
        frames: RemoteFramesTelemetry
    ) {
        val kind = frames.preferredKind
        val sequence = frames.preferredSequence
        if (sequence <= 0L && _previewFrame.value != null) {
            _previewFrame.value = null
        }
        val now = SystemClock.elapsedRealtime()
        val changed = previewKind != kind || previewSequence != sequence
        if (!changed && lastPreviewRequestAtMs != 0L &&
            now - lastPreviewRequestAtMs < PREVIEW_DEMAND_REFRESH_MS
        ) return
        val cachedSequence = _previewFrame.value
            ?.takeIf { it.kind == kind }
            ?.sequence
            ?.takeIf { it > 0L }
        lastPreviewRequestAtMs = now
        val response = try {
            opened.fetchFrame(kind, cachedSequence?.let { "\"$it\"" })
        } catch (failure: RemoteClientHttpException) {
            if (failure.requiresNewSession) {
                expireSession(opened, failure.message ?: "Host 会话已失效，请重新连接")
            }
            return
        } catch (_: Throwable) {
            return
        }
        if (opened !== session) return
        when (response) {
            RemoteFrameResponse.None -> {
                _previewFrame.value = null
                previewKind = kind
                previewSequence = sequence
            }
            RemoteFrameResponse.NotModified -> {
                previewKind = kind
                previewSequence = sequence
            }
            is RemoteFrameResponse.Bytes -> {
                val previousKind = previewKind
                val previousSequence = previewSequence
                val bitmap = runCatching {
                    BitmapFactory.decodeByteArray(response.bytes, 0, response.bytes.size)
                }.getOrNull()
                previewKind = kind
                previewSequence = sequence
                if (bitmap != null) {
                    _previewFrame.value = RemotePreviewFrame(
                        kind = kind,
                        sequence = sequence,
                        bitmap = bitmap,
                        receivedAtMs = System.currentTimeMillis()
                    )
                } else if (previousKind != kind || previousSequence != sequence) {
                    _previewFrame.value = null
                }
            }
        }
    }

    private fun fetchGuidePreview(opened: RemoteClientHttpSession, sequence: Long) {
        if (!_state.value.isController) {
            if (_guideFrame.value != null) _guideFrame.value = null
            guidePreviewSequence = 0L
            lastGuideRequestAtMs = 0L
            return
        }
        if (sequence <= 0L && _guideFrame.value != null) {
            _guideFrame.value = null
        }
        val now = SystemClock.elapsedRealtime()
        val changed = guidePreviewSequence != sequence
        if (!changed && lastGuideRequestAtMs != 0L &&
            now - lastGuideRequestAtMs < PREVIEW_DEMAND_REFRESH_MS
        ) return
        val cachedSequence = _guideFrame.value?.sequence?.takeIf { it > 0L }
        lastGuideRequestAtMs = now
        val response = try {
            opened.fetchFrame("guide", cachedSequence?.let { "\"$it\"" })
        } catch (failure: RemoteClientHttpException) {
            if (failure.requiresNewSession) {
                expireSession(opened, failure.message ?: "Host 会话已失效，请重新连接")
            }
            return
        } catch (_: Throwable) {
            return
        }
        if (opened !== session) return
        when (response) {
            RemoteFrameResponse.None -> {
                _guideFrame.value = null
                guidePreviewSequence = sequence
            }
            RemoteFrameResponse.NotModified -> {
                guidePreviewSequence = sequence
            }
            is RemoteFrameResponse.Bytes -> {
                val bitmap = runCatching {
                    BitmapFactory.decodeByteArray(response.bytes, 0, response.bytes.size)
                }.getOrNull()
                guidePreviewSequence = sequence
                if (bitmap != null) {
                    _guideFrame.value = RemotePreviewFrame(
                        kind = "guide",
                        sequence = sequence,
                        bitmap = bitmap,
                        receivedAtMs = System.currentTimeMillis()
                    )
                }
            }
        }
    }

    fun refreshFileList(
        fileScope: String? = null,
        query: String = "",
        offset: Int = 0,
        limit: Int = 200
    ) {
        val current = session
        if (current == null || !_state.value.isRemoteActive) {
            _fileList.value = RemoteFileListState(
                loaded = true,
                error = "未连接 Host",
                scope = fileScope,
                query = query
            )
            return
        }
        fileListJob?.cancel()
        _fileList.value = RemoteFileListState(
            loading = true,
            scope = fileScope,
            query = query,
            offset = offset,
            limit = limit
        )
        fileListJob = scope.launch {
            val self = coroutineContext[Job]
            try {
                val page = withContext(Dispatchers.IO) {
                    current.listFiles(
                        fileScope,
                        offset.coerceAtLeast(0),
                        limit.coerceIn(1, 200),
                        query.trim().takeIf(String::isNotBlank)
                    )
                }
                if (fileListJob !== self) return@launch
                if (_state.value.isRemoteActive) {
                    _fileList.value = RemoteFileListState(
                        loading = false,
                        loaded = true,
                        scope = fileScope,
                        query = query,
                        offset = page.offset,
                        limit = page.limit,
                        total = page.total,
                        files = page.files
                    )
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                if (fileListJob !== self) return@launch
                if (failure is RemoteClientHttpException && failure.requiresNewSession) {
                    expireSession(current, failure.message ?: "Host 会话已失效，请重新连接")
                }
                _fileList.value = _fileList.value.copy(
                    loading = false,
                    loaded = true,
                    error = failure.message?.takeIf(String::isNotBlank) ?: "无法读取 Host 文件列表"
                )
            }
        }
    }

    fun cachedFile(entry: RemoteFileEntry): File? {
        val target = cacheTarget(entry) ?: return null
        return target.takeIf { it.isFile && it.length() == entry.size }
    }

    fun refreshTrashList(query: String = "", offset: Int = 0, limit: Int = 200) {
        val current = session
        if (current == null || !_state.value.isRemoteActive) {
            _trashList.value = RemoteFileListState(
                loaded = true,
                error = "未连接 Host",
                scope = "trash",
                query = query
            )
            return
        }
        trashListJob?.cancel()
        _trashList.value = RemoteFileListState(
            loading = true,
            scope = "trash",
            query = query,
            offset = offset,
            limit = limit
        )
        trashListJob = scope.launch {
            val self = coroutineContext[Job]
            try {
                val page = withContext(Dispatchers.IO) {
                    current.listFiles(
                        "trash",
                        offset.coerceAtLeast(0),
                        limit.coerceIn(1, 200),
                        query.trim().takeIf(String::isNotBlank)
                    )
                }
                if (trashListJob !== self) return@launch
                if (_state.value.isRemoteActive) {
                    _trashList.value = RemoteFileListState(
                        loading = false,
                        loaded = true,
                        scope = "trash",
                        query = query,
                        offset = page.offset,
                        limit = page.limit,
                        total = page.total,
                        files = page.files
                    )
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                if (trashListJob !== self) return@launch
                if (failure is RemoteClientHttpException && failure.requiresNewSession) {
                    expireSession(current, failure.message ?: "Host 会话已失效，请重新连接")
                }
                _trashList.value = _trashList.value.copy(
                    loading = false,
                    loaded = true,
                    error = failure.message?.takeIf(String::isNotBlank) ?: "无法读取 Host 回收站"
                )
            }
        }
    }

    suspend fun downloadFile(entry: RemoteFileEntry): Result<File> {
        val current = session
        if (current == null || !_state.value.isRemoteActive) {
            return Result.failure(IllegalStateException("未连接 Host"))
        }
        return downloadMutex(entry.id).withLock {
            downloadFileLocked(current, entry, cacheTarget(entry), prune = true)
        }
    }

    suspend fun fetchFileThumbnail(fileId: String, sizePx: Int = 256, revision: String? = null): ByteArray? {
        val current = session ?: return null
        val currentState = _state.value
        if (!currentState.isRemoteActive || !currentState.isController) return null
        if (sizePx !in 64..1024) return null
        return thumbnailSemaphore.withPermit {
            withContext(Dispatchers.IO) {
                try {
                    current.fetchFileThumbnail(fileId, sizePx, revision)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            }
        }
    }

    /**
     * Downloads a set of files for one offline operation. Files in the batch
     * stay protected from the cache limit until the caller uses the result,
     * even when the combined size exceeds the normal cache budget.
     */
    suspend fun downloadFiles(entries: List<RemoteFileEntry>): Result<List<File>> {
        if (entries.isEmpty()) return Result.success(emptyList())
        val current = session
        if (current == null || !_state.value.isRemoteActive) {
            return Result.failure(IllegalStateException("未连接 Host"))
        }
        val targets = ArrayList<File>(entries.size)
        for (entry in entries) {
            val target = cacheTarget(entry)
                ?: return failTransferList(entry, "Host 文件路径无效")
            if (entry.size > MAX_DOWNLOAD_BYTES) {
                return failTransferList(entry, "文件超过本机下载上限")
            }
            targets += target
        }
        val missingBytes = entries.zip(targets).sumOf { (entry, target) ->
            if (target.isFile && target.length() == entry.size) 0L
            else entry.size.coerceAtLeast(0L)
        }
        if (missingBytes > 0L) {
            val root = cacheRoot()
            val storageError = withContext(Dispatchers.IO) {
                when {
                    !root.isDirectory && !root.mkdirs() -> "无法创建下载缓存目录"
                    root.usableSpace < missingBytes + MIN_FREE_SPACE_BYTES -> "设备剩余存储空间不足"
                    else -> null
                }
            }
            if (storageError != null) return failTransferList(entries.first(), storageError)
        }
        protectCache(targets)
        try {
            val downloaded = ArrayList<File>(entries.size)
            for ((entry, target) in entries.zip(targets)) {
                val result = downloadMutex(entry.id).withLock {
                    downloadFileLocked(current, entry, target, prune = false)
                }
                val file = result.getOrNull()
                    ?: return Result.failure(
                        result.exceptionOrNull() ?: IllegalStateException("下载失败")
                    )
                downloaded += file
            }
            retainCache(downloaded)
            withContext(Dispatchers.IO) {
                pruneCache(emptySet())
            }
            return Result.success(downloaded)
        } finally {
            releaseCache(targets)
        }
    }

    /**
     * Requests one Host-side temporary FITS capture and downloads the result
     * into the same media cache used by the file browser.
     */
    suspend fun captureTempFitsForPlateSolve(command: RemoteCommand.CaptureTempFitsForPlateSolve): File {
        val grant = plateGrant()
        val current = grant.first
        val response = executeJsonAndWait(command)
        val sequence = response.optJSONObject("result")?.optLong("sequence", 0L) ?: 0L
        if (sequence <= 0L) error("Host returned no capture sequence")
        val exposureUs = command.exposureUs
            ?: _state.value.camera.exposureUs.takeIf { it > 0f }
            ?: 0f
        val timeoutMs = ((exposureUs / 1_000f).toLong().coerceIn(0L, 3_600_000L) + 60_000L)
            .coerceIn(120_000L, 3_660_000L)
        val snapshot = awaitSolveState(grant, timeoutMs, sequence, { it.solveCapture.sequence }) { state ->
            state.solveCapture.status !in setOf("IDLE", "RUNNING")
        }
        val result = snapshot.solveCapture
        if (result.status != "READY") error(result.message ?: "FITS capture failed")
        val id = result.fileId ?: error("Host returned no FITS file")
        val name = result.name ?: "$id.fits"
        val entry = RemoteFileEntry(
            id = id,
            name = name,
            relativePath = name,
            scope = "solve",
            kind = result.kind,
            size = result.size,
            modifiedMs = result.modifiedMs
        )
        return downloadMutex(entry.id).withLock {
            check(plateGrant() == grant && _state.value.solveCapture.sequence == sequence) { "FITS capture was superseded" }
            val file = downloadFileLocked(current, entry, cacheTarget(entry), prune = true).getOrElse { failure ->
                error(failure.message?.takeIf(String::isNotBlank) ?: "FITS download failed")
            }
            check(plateGrant() == grant && _state.value.solveCapture.sequence == sequence) { "FITS capture was superseded" }
            file
        }
    }

    /**
     * Runs one polar-alignment exposure and ASTAP solve on the Host. Only the
     * solve telemetry and a small preview JPEG are downloaded.
     */
    suspend fun captureAndSolvePolarSample(
        request: RemotePolarSolveRequest
    ): RemotePolarSolveOutcome {
        val grant = plateGrant()
        val current = grant.first
        val response = executeJsonAndWait(RemoteCommand.CapturePolarSolve(
            exposureUs = request.exposureUs,
            focalLengthMm = request.focalLengthMm.toFloat(),
            pixelSizeUm = request.pixelSizeUm.toFloat(),
            searchRadiusDeg = request.searchRadiusDeg,
            blindFallback = request.blindFallback,
            useMountHint = request.useMountHint
        ))
        val sequence = response.optJSONObject("result")?.optLong("sequence", 0L) ?: 0L
        if (sequence <= 0L) error("Host returned no polar solve sequence")
        val timeoutMs = ((request.exposureUs / 1_000f).toLong().coerceIn(0L, 3_600_000L) + 90_000L)
            .coerceIn(120_000L, 3_660_000L)
        val snapshot = awaitSolveState(grant, timeoutMs, sequence, { it.host.polarSolve.sequence }) { state ->
            state.host.polarSolve.status in setOf("READY", "FAILED", "CANCELLED")
        }
        val telemetry = snapshot.host.polarSolve
        val result = PlateSolveResult(
            success = telemetry.status == "READY",
            message = telemetry.message ?: when (telemetry.status) {
                "READY" -> "Host plate solve complete"
                "CANCELLED" -> "Host polar capture cancelled"
                else -> "Host plate solve failed"
            },
            raDeg = telemetry.raDeg,
            decDeg = telemetry.decDeg,
            raHms = telemetry.raHms,
            decDms = telemetry.decDms,
            fovWidthDeg = telemetry.fovWidthDeg,
            fovHeightDeg = telemetry.fovHeightDeg,
            rotationDeg = telemetry.rotationDeg,
            arcsecPerPixel = telemetry.arcsecPerPixel,
            elapsedMs = telemetry.elapsedMs,
            matchedStars = telemetry.matchedStars,
            rmsResidualDeg = telemetry.rmsResidualDeg,
            confidence = telemetry.confidence,
            log = telemetry.log
        )
        var previewFile: File? = null
        val previewId = telemetry.previewFileId
        if (!previewId.isNullOrBlank()) {
            val name = telemetry.previewName?.takeIf(String::isNotBlank) ?: "$previewId.jpg"
            val entry = RemoteFileEntry(
                id = previewId,
                name = name,
                relativePath = name,
                scope = "polar",
                kind = "JPG",
                size = telemetry.previewSize,
                modifiedMs = telemetry.previewModifiedMs
            )
            previewFile = downloadMutex(entry.id).withLock {
                check(plateGrant() == grant && _state.value.host.polarSolve.sequence == sequence) { "Host polar solve was superseded" }
                downloadFileLocked(current, entry, cacheTarget(entry), prune = true).getOrNull()
            }
        }
        val wcs = if (telemetry.wcsHeader.isNotEmpty() && telemetry.imageWidth > 0 &&
            telemetry.imageHeight > 0
        ) {
            SolvedImageWcs.parse(
                telemetry.wcsHeader,
                telemetry.imageWidth,
                telemetry.imageHeight
            )?.let { parsed ->
                if (previewFile != null && telemetry.previewWidth > 0 && telemetry.previewHeight > 0) {
                    parsed.scaledTo(telemetry.previewWidth, telemetry.previewHeight)
                } else parsed
            }
        } else null
        check(plateGrant() == grant && _state.value.host.polarSolve.sequence == sequence) { "Host polar solve was superseded" }
        return RemotePolarSolveOutcome(
            result = if (wcs == null) result else result.copy(imageWcs = wcs),
            capturedAtUtcMs = telemetry.capturedAtUtcMs ?: System.currentTimeMillis(),
            previewFile = previewFile
        )
    }

    suspend fun solveRemotePlateSolveFile(
        fileId: String,
        focalLengthMm: Double?,
        pixelSizeUm: Double?,
        useMountHint: Boolean,
        searchRadiusDeg: Double = 30.0,
        blindFallback: Boolean = false
    ): RemotePlateSolveOutcome {
        val grant = plateGrant()
        val response = executeJsonAndWait(RemoteCommand.PlateSolveHostFile(
            fileId = fileId,
            focalLengthMm = focalLengthMm?.toFloat(),
            pixelSizeUm = pixelSizeUm?.toFloat(),
            useMountHint = useMountHint,
            searchRadiusDeg = searchRadiusDeg,
            blindFallback = blindFallback
        ))
        return awaitPlateSolveOutcome(grant, response, PLATE_SOLVE_TIMEOUT_MS)
    }

    suspend fun captureAndSolveRemoteCurrentFrame(
        exposureUs: Float? = null,
        gain: Float? = null,
        focalLengthMm: Double?,
        pixelSizeUm: Double?,
        useMountHint: Boolean,
        searchRadiusDeg: Double = 30.0,
        blindFallback: Boolean = false,
        preferFullFrame: Boolean = true,
        restoreQhySettings: Boolean = true
    ): RemotePlateSolveOutcome {
        val grant = plateGrant()
        val response = executeJsonAndWait(RemoteCommand.CaptureAndSolveCurrentFrame(
            exposureUs = exposureUs,
            gain = gain,
            focalLengthMm = focalLengthMm?.toFloat(),
            pixelSizeUm = pixelSizeUm?.toFloat(),
            useMountHint = useMountHint,
            searchRadiusDeg = searchRadiusDeg,
            blindFallback = blindFallback,
            preferFullFrame = preferFullFrame,
            restoreQhySettings = restoreQhySettings
        ))
        val exposureMs = (exposureUs ?: _state.value.camera.exposureUs.takeIf { it > 0f } ?: 0f) / 1_000f
        val timeoutMs = (exposureMs.toLong().coerceIn(0L, 3_600_000L) + 180_000L)
            .coerceIn(180_000L, 3_840_000L)
        return awaitPlateSolveOutcome(grant, response, timeoutMs)
    }

    private fun requireCurrentPointingCommand(current: RemoteClientHttpSession, command: RemoteCommand) {
        if (command is RemoteCommand.StartPrecisionGoto && command.settings != null) {
            check(session === current && RemoteCapability.MAIN_CENTER_SETTINGS.wireName in _state.value.capabilities) {
                "Host cannot accept precision GOTO settings"
            }
        }
        val revision = when (command) {
            is RemoteCommand.StartAuxiliaryCenter -> command.revision
            is RemoteCommand.SolveAuxiliary -> command.revision
            is RemoteCommand.PushAuxiliary -> command.revision
            else -> return
        }
        check(session === current && auxiliaryAccess()?.revision == revision) { "Pointing setup changed" }
    }

    private fun auxiliaryAccess() = _state.value.run {
        mount.auxiliary.takeIf {
            phase == RemoteClientPhase.CONNECTED && isController && role == RemoteSessionRole.CONTROL &&
                AUXILIARY_POINTING in capabilities
        }
    }

    fun auxiliaryCenterOffer(secondaryOnly: Boolean): AuxiliaryCenterOffer? {
        val current = auxiliaryAccess() ?: return null
        val offer = (if (secondaryOnly) current.secondary else current.primary) ?: return null
        return AuxiliaryCenterOffer(current.camera, offer.eyepiece, offer.fieldDiameterDeg, offer.handoff,
            offer.temporaryExposureUs, offer.issue, offer.residualArcmin, secondaryOnly = secondaryOnly,
            remoteRevision = current.revision)
    }

    fun startAuxiliaryCenter(
        offer: AuxiliaryCenterOffer, name: String, raHours: Double, decDeg: Double, frame: String,
        toleranceArcmin: Double?, solarBody: PushSolarBody?
    ): Boolean {
        val revision = offer.remoteRevision ?: return false
        if (offer.problem != null || offer != auxiliaryCenterOffer(offer.secondaryOnly) ||
            (toleranceArcmin == null && !offer.eyepiece)) return false
        submit(RemoteCommand.StartAuxiliaryCenter(revision, name, raHours, decDeg, frame,
            solarBody, offer.secondaryOnly, toleranceArcmin, offer.handoff))
        return true
    }

    fun auxiliarySolveCamera(): String? =
        auxiliaryAccess()?.camera?.takeIf { "plate.solve" in _state.value.capabilities }

    suspend fun solveAuxiliaryFrame(): RemotePlateSolveOutcome {
        val current = checkNotNull(auxiliaryAccess())
        val grant = plateGrant()
        val response = executeJsonAndWait(RemoteCommand.SolveAuxiliary(current.revision))
        return awaitPlateSolveOutcome(grant, response, PLATE_SOLVE_TIMEOUT_MS, current.camera)
    }

    suspend fun pushAuxiliary(
        revision: String, raHours: Double, decDegrees: Double, frame: String, solarBody: PushSolarBody?, tracking: Boolean
    ): Long {
        check(auxiliaryAccess()?.revision == revision)
        return executeJsonAndWait(RemoteCommand.PushAuxiliary(revision, raHours, decDegrees, frame, solarBody, tracking))
            .getJSONObject("result").getLong("sequence").also { check(it > 0) }
    }

    private fun plateGrant(): Pair<RemoteClientHttpSession, Long> {
        val state = _state.value
        check(state.phase == RemoteClientPhase.CONNECTED && state.isController) { "Control required" }
        return checkNotNull(session) to state.controlEpoch
    }

    private suspend fun awaitSolveState(
        grant: Pair<RemoteClientHttpSession, Long>,
        timeoutMs: Long,
        sequence: Long,
        sequenceOf: (RemoteClientState) -> Long,
        finished: (RemoteClientState) -> Boolean
    ): RemoteClientState {
        val (expected, epoch) = grant
        fun owns(state: RemoteClientState) = expected === session && state.controlEpoch == epoch &&
            state.isController && state.phase == RemoteClientPhase.CONNECTED
        val snapshot = withTimeout(timeoutMs) {
            _state.first { state ->
                !owns(state) || sequenceOf(state) > sequence || (sequenceOf(state) == sequence && finished(state))
            }
        }
        if (snapshot.phase == RemoteClientPhase.ERROR || snapshot.phase == RemoteClientPhase.STOPPED) {
            error(snapshot.message ?: "Host 连接已断开")
        }
        val latest = _state.value
        check(owns(snapshot) && owns(latest) && sequenceOf(snapshot) == sequence && sequenceOf(latest) == sequence) {
            "Host plate solve was superseded"
        }
        return snapshot
    }

    private suspend fun awaitPlateSolveOutcome(
        grant: Pair<RemoteClientHttpSession, Long>,
        response: JSONObject,
        timeoutMs: Long,
        auxiliaryCamera: String? = null
    ): RemotePlateSolveOutcome {
        val sequence = response.optJSONObject("result")?.optLong("sequence", 0L) ?: 0L
        if (sequence <= 0L) error("Host returned no plate-solve sequence")
        val snapshot = awaitSolveState(grant, timeoutMs, sequence, { it.host.plateSolve.sequence }) { state ->
            state.host.plateSolve.status in setOf("READY", "FAILED", "CANCELLED")
        }
        val telemetry = snapshot.host.plateSolve
        check(telemetry.auxiliaryCamera == auxiliaryCamera && telemetry.pushSample == null) {
            "Host plate solve was superseded"
        }
        val result = PlateSolveResult(
            success = telemetry.status == "READY",
            message = telemetry.message ?: when (telemetry.status) {
                "READY" -> "Host plate solve complete"
                "CANCELLED" -> "Host plate solve cancelled"
                else -> "Host plate solve failed"
            },
            raDeg = telemetry.raDeg,
            decDeg = telemetry.decDeg,
            raHms = telemetry.raHms,
            decDms = telemetry.decDms,
            fovWidthDeg = telemetry.fovWidthDeg,
            fovHeightDeg = telemetry.fovHeightDeg,
            rotationDeg = telemetry.rotationDeg,
            arcsecPerPixel = telemetry.arcsecPerPixel,
            elapsedMs = telemetry.elapsedMs,
            matchedStars = telemetry.matchedStars,
            rmsResidualDeg = telemetry.rmsResidualDeg,
            confidence = telemetry.confidence,
            measuredFocalLengthMm = telemetry.measuredFocalLengthMm,
            log = telemetry.log
        )
        val wcs = if (telemetry.wcsHeader.isNotEmpty() && telemetry.imageWidth > 0 &&
            telemetry.imageHeight > 0
        ) {
            SolvedImageWcs.parse(telemetry.wcsHeader, telemetry.imageWidth, telemetry.imageHeight)
        } else null
        val hints = telemetry.hints.let { value ->
            FitsSolveHints(
                width = value.width,
                height = value.height,
                pixelSizeUm = value.pixelSizeUm,
                focalLengthMm = value.focalLengthMm,
                binning = value.binning.coerceAtLeast(1),
                fovHeightDeg = value.fovHeightDeg,
                instrumentName = value.instrumentName,
                exposureStartedAt = value.exposureStartedAt?.let {
                    runCatching { Instant.parse(it) }.getOrNull()
                }
            )
        }
        return RemotePlateSolveOutcome(
            result = if (wcs == null) result else result.copy(imageWcs = wcs),
            remoteEstimate = telemetry.primaryEstimate.takeIf { auxiliaryCamera != null },
            hints = hints
        )
    }

    suspend fun deleteRemoteFile(fileId: String) {
        executeJsonAndWait(RemoteCommand.DeleteRemoteFile(fileId))
    }

    suspend fun importMedia(context: Context, uri: Uri): Result<RemoteMediaImportResult> {
        val current = session ?: return Result.failure(IllegalStateException("未连接 Host"))
        if (!_state.value.isRemoteActive) return Result.failure(IllegalStateException("未连接 Host"))
        if (_state.value.role != RemoteSessionRole.CONTROL) {
            return Result.failure(
                RemoteMediaImportException(
                    ExternalMediaImportError.COPY_FAILED,
                    "当前为只读会话，请扫描 Host 控制二维码"
                )
            )
        }
        return withContext(Dispatchers.IO) {
            var temporary: File? = null
            try {
                val resolver = context.contentResolver
                var displayName: String? = null
                var reportedSize: Long? = null
                runCatching {
                    resolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                                displayName = cursor.getString(nameIndex)
                            }
                            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                                reportedSize = cursor.getLong(sizeIndex).takeIf { it > 0L }
                            }
                        }
                    }
                }
                val mime = resolver.getType(uri)
                val name = displayName?.takeIf(String::isNotBlank)?.take(255)
                    ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank)?.take(255)
                    ?: "upload.bin"
                val descriptorSize = runCatching {
                    resolver.openFileDescriptor(uri, "r")?.use { it.statSize }
                }.getOrNull()?.takeIf { it > 0L }
                var length = reportedSize ?: descriptorSize
                if (length == null) {
                    val uploadDirectory = File(cacheRoot(), "remote-uploads").apply {
                        check(isDirectory || mkdirs()) { "无法创建上传缓存目录" }
                    }
                    val target = File(uploadDirectory, "upload-${UUID.randomUUID()}.partial")
                    temporary = target
                    resolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(target).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var copied = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read == 0) continue
                                copied += read
                                check(copied <= MAX_UPLOAD_BYTES) { "文件超过 Host 上传上限" }
                                output.write(buffer, 0, read)
                            }
                        }
                    } ?: throw IOException("无法读取所选文件")
                    length = target.length()
                }
                check(length > 0L) { "文件为空" }
                check(length <= MAX_UPLOAD_BYTES) { "文件超过 Host 上传上限" }
                val localTemp = temporary
                val source = if (localTemp != null) {
                    localTemp.inputStream()
                } else {
                    resolver.openInputStream(uri) ?: throw IOException("无法读取所选文件")
                }
                source.use { input ->
                    val response = current.uploadFile(name, mime, length, input)
                    refreshSignal.trySend(Unit)
                    Result.success(
                        RemoteMediaImportResult(
                            fileId = response.optString("fileId").takeIf(String::isNotBlank),
                            name = response.optString("name").takeIf(String::isNotBlank) ?: name,
                            scope = response.optString("scope").takeIf(String::isNotBlank) ?: "captures",
                            size = response.optLong("size", length)
                        )
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Result.failure(failure)
            } finally {
                temporary?.delete()
            }
        }
    }

    suspend fun restoreRemoteFile(fileId: String) {
        executeJsonAndWait(RemoteCommand.RestoreRemoteFile(fileId))
    }

    suspend fun deleteRemoteTrashFile(fileId: String) {
        executeJsonAndWait(RemoteCommand.DeleteRemoteTrashFile(fileId))
    }

    suspend fun renameRemoteFile(fileId: String, stem: String): RemoteFileRenameResult {
        val response = executeJsonAndWait(RemoteCommand.RenameRemoteFile(fileId, stem))
        val result = response.optJSONObject("result")
        return RemoteFileRenameResult(
            id = result?.optString("fileId").orEmpty().ifBlank { fileId },
            name = result?.optString("fileName").orEmpty().ifBlank { stem }
        )
    }

    suspend fun saveCameraDefaults(
        command: RemoteCommand.SaveCameraDefaults
    ): RemoteCameraDefaultsTelemetry? {
        val response = executeJsonAndWait(command)
        return parseCameraDefaults(response.optJSONObject("result"))
    }

    suspend fun saveFocuserDefaults(
        command: RemoteCommand.SaveFocuserDefaults
    ): RemoteFocuserDefaultsTelemetry? {
        val response = executeJsonAndWait(command)
        return parseFocuserDefaults(response.optJSONObject("result"))
    }

    suspend fun saveCoverDefaults(
        command: RemoteCommand.SaveCoverDefaults
    ): RemoteCoverDefaultsTelemetry? {
        val response = executeJsonAndWait(command)
        return parseCoverDefaults(response.optJSONObject("result"))
    }

    private suspend fun downloadFileLocked(
        current: RemoteClientHttpSession,
        entry: RemoteFileEntry,
        target: File?,
        prune: Boolean
    ): Result<File> {
        target ?: return failTransfer(entry, "Host 文件路径无效")
        val cached = target.takeIf { it.isFile && it.length() == entry.size }
        if (cached != null) {
            markTransferReady(entry, cached)
            return Result.success(cached)
        }
        if (entry.size > MAX_DOWNLOAD_BYTES) {
            return failTransfer(entry, "文件超过本机下载上限")
        }
        val parent = target.parentFile ?: return failTransfer(entry, "缓存目录无效")
        _fileTransfers.update {
            it + (entry.id to RemoteFileTransfer(
                fileId = entry.id,
                name = entry.name,
                totalBytes = entry.size
            ))
        }
        return try {
            val result = withContext(Dispatchers.IO) {
                if (!parent.isDirectory && !parent.mkdirs()) error("无法创建下载缓存目录")
                if (parent.usableSpace < entry.size.coerceAtLeast(0L) + MIN_FREE_SPACE_BYTES) {
                    error("设备剩余存储空间不足")
                }
                val temp = File(parent, target.name + ".partial")
                if (temp.exists()) temp.delete()
                var lastUpdateAtMs = 0L
                try {
                    current.downloadFile(entry.id, temp) { downloaded, total ->
                        val now = System.currentTimeMillis()
                        if (now - lastUpdateAtMs >= 150 ||
                            downloaded >= (total ?: entry.size)
                        ) {
                            lastUpdateAtMs = now
                            _fileTransfers.update { transfers ->
                                val previous = transfers[entry.id]
                                    ?: RemoteFileTransfer(entry.id, entry.name)
                                transfers + (entry.id to previous.copy(
                                    downloadedBytes = downloaded,
                                    totalBytes = total ?: entry.size,
                                    phase = RemoteFileTransferPhase.DOWNLOADING
                                ))
                            }
                        }
                    }
                    if (entry.size > 0 && temp.length() != entry.size) {
                        error("下载文件大小与 Host 记录不一致")
                    }
                    if (target.exists()) target.delete()
                    if (!temp.renameTo(target)) error("无法写入下载文件")
                    if (prune) pruneCache(setOf(target))
                    target
                } catch (failure: Throwable) {
                    temp.delete()
                    throw failure
                }
            }
            markTransferReady(entry, result)
            Result.success(result)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            if (failure is RemoteClientHttpException && failure.requiresNewSession) {
                expireSession(current, failure.message ?: "Host 会话已失效，请重新连接")
            }
            failTransfer(entry, failure.message?.takeIf(String::isNotBlank) ?: "下载失败")
        }
    }

    private fun downloadMutex(fileId: String): Mutex =
        synchronized(downloadMutexLock) { downloadMutexes.getOrPut(fileId) { Mutex() } }

    private fun clearFiles() {
        fileListJob?.cancel()
        fileListJob = null
        trashListJob?.cancel()
        trashListJob = null
        _fileList.value = RemoteFileListState()
        _trashList.value = RemoteFileListState()
        _fileTransfers.value = emptyMap()
        synchronized(retainedCacheLock) {
            retainedCachePaths.clear()
        }
    }

    private fun markTransferReady(entry: RemoteFileEntry, file: File) {
        _fileTransfers.update { transfers ->
            val previous = transfers[entry.id] ?: RemoteFileTransfer(entry.id, entry.name)
            transfers + (entry.id to previous.copy(
                downloadedBytes = file.length(),
                totalBytes = maxOf(file.length(), entry.size),
                phase = RemoteFileTransferPhase.READY,
                localPath = file.absolutePath,
                message = null
            ))
        }
    }

    private fun failTransfer(entry: RemoteFileEntry, message: String): Result<File> {
        _fileTransfers.update { transfers ->
            val previous = transfers[entry.id] ?: RemoteFileTransfer(entry.id, entry.name)
            transfers + (entry.id to previous.copy(
                phase = RemoteFileTransferPhase.FAILED,
                message = message
            ))
        }
        return Result.failure(IllegalStateException(message))
    }

    private fun failTransferList(entry: RemoteFileEntry, message: String): Result<List<File>> {
        failTransfer(entry, message)
        return Result.failure(IllegalStateException(message))
    }

    private fun cacheTarget(entry: RemoteFileEntry): File? {
        if (!FILE_ID_PATTERN.matches(entry.id)) return null
        val safeName = entry.name
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(96)
            .ifBlank { entry.id }
        val host = session?.hostAddress ?: _state.value.hostAddress ?: "unknown"
        val hostKey = Integer.toHexString(host.hashCode())
        return File(File(cacheRoot(), "host-$hostKey"), "${entry.id}-$safeName")
    }

    private fun cacheRoot(): File =
        cacheDirectory ?: File(System.getProperty("java.io.tmpdir") ?: ".", "indigo-remote-media")

    private fun protectCache(targets: Collection<File>) {
        val paths = targets.mapNotNull { file -> runCatching { file.canonicalPath }.getOrNull() }
        synchronized(protectedCacheLock) {
            paths.forEach { path ->
                protectedCachePaths[path] = (protectedCachePaths[path] ?: 0) + 1
            }
        }
    }

    private fun releaseCache(targets: Collection<File>) {
        val paths = targets.mapNotNull { file -> runCatching { file.canonicalPath }.getOrNull() }
        synchronized(protectedCacheLock) {
            paths.forEach { path ->
                val count = (protectedCachePaths[path] ?: 0) - 1
                if (count <= 0) protectedCachePaths.remove(path) else protectedCachePaths[path] = count
            }
        }
    }

    private fun protectedCacheSnapshot(): Set<String> =
        synchronized(protectedCacheLock) { protectedCachePaths.keys.toSet() } +
            synchronized(retainedCacheLock) { retainedCachePaths.keys.toSet() }

    private fun retainCache(files: Collection<File>) {
        val paths = files.mapNotNull { file -> runCatching { file.canonicalPath }.getOrNull() }
        synchronized(retainedCacheLock) {
            paths.forEach { path ->
                retainedCachePaths[path] = (retainedCachePaths[path] ?: 0) + 1
            }
        }
    }

    /** Releases retention after the caller has finished using a batch download. */
    fun releaseDownloadedFiles(files: Collection<File>) {
        val paths = files.mapNotNull { file -> runCatching { file.canonicalPath }.getOrNull() }
        synchronized(retainedCacheLock) {
            paths.forEach { path ->
                val count = (retainedCachePaths[path] ?: 0) - 1
                if (count <= 0) retainedCachePaths.remove(path) else retainedCachePaths[path] = count
            }
        }
    }

    private fun pruneCache(keep: Set<File>) {
        val root = cacheRoot()
        if (!root.isDirectory) return
        val rootPath = runCatching { root.canonicalPath + File.separator }.getOrNull() ?: return
        val keepPaths = keep.mapNotNull { file -> runCatching { file.canonicalPath }.getOrNull() }.toSet()
        val protectedPaths = protectedCacheSnapshot()
        val files = root.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".partial") }
            .mapNotNull { file ->
                runCatching { file.canonicalFile }.getOrNull()
                    ?.takeIf { it.path.startsWith(rootPath) }
            }
            .sortedBy { it.lastModified() }
            .toMutableList()
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= maxCacheBytes) break
            if (file.path in keepPaths || file.path in protectedPaths) continue
            val length = file.length()
            if (file.delete()) total -= length
        }
    }

    private fun commandType(command: RemoteCommand): String = when (command) {
        is RemoteCommand.SetExposure -> "exposure.set"
        is RemoteCommand.SetGain -> "gain.set"
        is RemoteCommand.SetOffset -> "camera.offset.set"
        is RemoteCommand.SetTargetName -> "capture.target.set"
        is RemoteCommand.SetCalibrationType -> "capture.calibration.set"
        is RemoteCommand.SetCaptureFormat -> "capture.format.set"
        is RemoteCommand.SetPreviewPaused -> "preview.setPaused"
        RemoteCommand.CaptureSnapshot -> "capture.snapshot"
        is RemoteCommand.SetLongExposure -> "camera.longExposure.set"
        is RemoteCommand.SetBinning -> "camera.binning.set"
        is RemoteCommand.SetRoi -> "camera.roi.set"
        is RemoteCommand.SetPixelFormat -> "camera.pixelFormat.set"
        is RemoteCommand.SetReadoutMode -> "camera.readoutMode.set"
        is RemoteCommand.SetNativeReadoutMode -> "camera.nativeReadout.set"
        is RemoteCommand.SetUsbBandwidth -> "camera.usbBandwidth.set"
        is RemoteCommand.SetHeaterLevel -> "camera.environment.heater.set"
        is RemoteCommand.SetFanLevel -> "camera.environment.fan.set"
        is RemoteCommand.SetAutoStretch -> "preview.autoStretch.set"
        is RemoteCommand.SetLp750 -> "preview.lp750.set"
        is RemoteCommand.SetCooler -> "camera.cooler.set"
        is RemoteCommand.SetTargetTemperature -> "camera.cooling.target.set"
        is RemoteCommand.StartCoolDown -> "camera.cooling.coolDown"
        is RemoteCommand.StartWarmUp -> "camera.cooling.warmUp"
        RemoteCommand.StopCoolingRamp -> "camera.cooling.stopRamp"
        is RemoteCommand.MoveFocuserRelative -> "focuser.relative"
        is RemoteCommand.MoveFocuserAbsolute -> "focuser.absolute"
        RemoteCommand.StopFocuser -> "focuser.stop"
        is RemoteCommand.Goto -> "mount.goto"
        is RemoteCommand.MountSync -> "mount.sync"
        RemoteCommand.StopMount -> "mount.stop"
        RemoteCommand.GoMountHome -> "mount.home"
        RemoteCommand.SetMountHome -> "mount.setHome"
        RemoteCommand.ReadMountSite -> "mount.readSite"
        is RemoteCommand.SetMountSite -> "mount.setSite"
        is RemoteCommand.SetMountTracking -> "mount.tracking.set"
        is RemoteCommand.SetMountRate -> "mount.rate.set"
        is RemoteCommand.SetMountTrackingRate -> "mount.trackingRate.set"
        is RemoteCommand.StartManualMove -> "mount.manual.start"
        is RemoteCommand.RenewManualMove -> "mount.manual.renew"
        is RemoteCommand.StopManualMove -> "mount.manual.stop"
        is RemoteCommand.ConfigureSequence -> "sequence.configure"
        is RemoteCommand.StartSequence -> "sequence.start"
        RemoteCommand.ReadSequencePointing -> "sequence.pointing.get"
        is RemoteCommand.ReadSequenceAltitude -> "sequence.altitude.get"
        is RemoteCommand.ReadSequenceDocument -> "sequence.document.get"
        is RemoteCommand.SetSequenceMode -> "sequence.mode.set"
        is RemoteCommand.SetSequenceDocument -> "sequence.document.set"
        is RemoteCommand.SaveSequenceTemplate -> "sequence.template.save"
        is RemoteCommand.LoadSequenceTemplate -> "sequence.template.load"
        is RemoteCommand.DeleteSequenceTemplate -> "sequence.template.delete"
        is RemoteCommand.RenameSequenceTemplate -> "sequence.template.rename"
        RemoteCommand.PauseSequence -> "sequence.pause"
        RemoteCommand.ResumeSequence -> "sequence.resume"
        RemoteCommand.StopSequence -> "sequence.stop"
        RemoteCommand.SkipSequence -> "sequence.skip"
        RemoteCommand.SkipSequenceToEnd -> "sequence.skipToEnd"
        RemoteCommand.StartLiveStack -> "stack.start"
        RemoteCommand.PauseLiveStack -> "stack.pause"
        is RemoteCommand.EditLiveStack -> "stack.edit"
        is RemoteCommand.SetLiveStackTarget -> "stack.target.set"
        is RemoteCommand.SetGuideExposureRunning -> "guide.exposure.setRunning"
        RemoteCommand.StartGuiding -> "guide.start"
        is RemoteCommand.SetGuideRunning -> "guide.running.set"
        RemoteCommand.StartGuideCalibration -> "guide.calibration.start"
        RemoteCommand.ClearGuideHistory -> "guide.history.clear"
        RemoteCommand.ClearGuideCalibration -> "guide.calibration.clear"
        RemoteCommand.AutoSelectGuideStar -> "guide.star.autoSelect"
        is RemoteCommand.SelectGuideStar -> "guide.star.select"
        is RemoteCommand.SetGuideExposure -> "guide.exposure.set"
        is RemoteCommand.SetGuideGain -> "guide.gain.set"
        is RemoteCommand.SetGuidePixelFormat -> "guide.pixelFormat.set"
        is RemoteCommand.SetGuideReadoutMode -> "guide.readoutMode.set"
        is RemoteCommand.SetGuideNativeReadoutMode -> "guide.nativeReadoutMode.set"
        is RemoteCommand.SetGuideCalibrationSteps -> "guide.calibrationSteps.set"
        is RemoteCommand.SetGuideCalibrationDistance -> "guide.calibrationDistance.set"
        is RemoteCommand.SetGuideCalibrationPulseMs -> "guide.calibrationPulseMs.set"
        is RemoteCommand.SetGuideRateSidereal -> "guide.rateSidereal.set"
        is RemoteCommand.SetGuideBacklashEnabled -> "guide.backlashEnabled.set"
        is RemoteCommand.SetGuideFocalLength -> "guide.focalLength.set"
        is RemoteCommand.SetGuideAlgorithm -> "guide.algorithm.set"
        is RemoteCommand.SetGuideDecAlgorithm -> "guide.decAlgorithm.set"
        is RemoteCommand.SetGuideRaAggressiveness -> "guide.raAggressiveness.set"
        is RemoteCommand.SetGuideDecAggressiveness -> "guide.decAggressiveness.set"
        is RemoteCommand.SetGuideMinMovePx -> "guide.minMove.set"
        is RemoteCommand.SetGuideDecMinMovePx -> "guide.decMinMove.set"
        is RemoteCommand.SetGuideFilterParameters -> "guide.filter.set"
        is RemoteCommand.SetGuideMultiStarEnabled -> "guide.multiStar.set"
        is RemoteCommand.SetGuideReverseRa -> "guide.reverseRa.set"
        is RemoteCommand.SetGuideReverseDec -> "guide.reverseDec.set"
        is RemoteCommand.SetFilterWheelPosition -> "filterWheel.position.set"
        RemoteCommand.ResetFilterWheel -> "filterWheel.reset"
        is RemoteCommand.SetFilterWheelSlotName -> "filterWheel.slotName.set"
        is RemoteCommand.SetFilterWheelSlotCount -> "filterWheel.slotCount.set"
        is RemoteCommand.SetFilterWheelBidirectional -> "filterWheel.bidirectional.set"
        is RemoteCommand.ConfigureFilterWheel -> "filterWheel.configure"
        RemoteCommand.OpenCover -> "cover.open"
        RemoteCommand.CloseCover -> "cover.close"
        RemoteCommand.HaltCover -> "cover.halt"
        is RemoteCommand.SetCalibratorBrightness -> "cover.brightness.set"
        RemoteCommand.CalibratorOff -> "cover.calibrator.off"
        is RemoteCommand.MoveRotatorTo -> "rotator.moveTo"
        is RemoteCommand.MoveRotatorRelative -> "rotator.moveRelative"
        RemoteCommand.HaltRotator -> "rotator.halt"
        RemoteCommand.HomeRotator -> "rotator.home"
        RemoteCommand.ZeroRotator -> "rotator.zero"
        is RemoteCommand.SetRotatorReversed -> "rotator.reversed.set"
        is RemoteCommand.SetRotatorHold -> "rotator.hold.set"
        is RemoteCommand.SetRotatorStepsPerDegree -> "rotator.stepsPerDegree.set"
        is RemoteCommand.SetPowerBoxDcOutput -> "powerBox.dc.set"
        is RemoteCommand.SetPowerBoxUsbOutput -> "powerBox.usb.set"
        is RemoteCommand.SetPowerBoxUsbMaster -> "powerBox.usbMaster.set"
        is RemoteCommand.SetPowerBoxDewEnabled -> "powerBox.dew.enabled.set"
        is RemoteCommand.SetPowerBoxDewMode -> "powerBox.dew.mode.set"
        is RemoteCommand.SetPowerBoxDewPower -> "powerBox.dew.power.set"
        is RemoteCommand.SetPowerBoxInterfaceNames -> "powerBox.interfaceNames.set"
        RemoteCommand.ScanMainCameras -> "camera.main.scan"
        is RemoteCommand.ConnectMainCamera -> "camera.main.connect"
        is RemoteCommand.SwitchMainCamera -> "camera.main.switch"
        RemoteCommand.DisconnectMainCamera -> "camera.main.disconnect"
        RemoteCommand.StartSimulatedCamera -> "camera.simulated.start"
        RemoteCommand.StopSimulatedCamera -> "camera.simulated.stop"
        RemoteCommand.StartVirtualObservation -> "camera.virtualObservation.start"
        RemoteCommand.StopVirtualObservation -> "camera.virtualObservation.stop"
        is RemoteCommand.SetVirtualPoleError -> "virtualObservation.pole.set"
        is RemoteCommand.AdjustVirtualPole -> "virtualObservation.pole.adjust"
        is RemoteCommand.SetVirtualStarsVisible -> "virtualObservation.stars.set"
        RemoteCommand.QueueVirtualFailedSolve -> "virtualObservation.failSolve"
        is RemoteCommand.SetVirtualDecBacklash -> "virtualObservation.decBacklash.set"
        is RemoteCommand.SolarSetSlitMode -> "solar.slitMode.set"
        is RemoteCommand.SolarStartTrial -> "solar.trial.start"
        is RemoteCommand.SolarTestMountMotion -> "solar.mountTest"
        RemoteCommand.SolarCenterSun -> "solar.center"
        RemoteCommand.SolarFinishTrial -> "solar.trial.finish"
        RemoteCommand.SolarPrepareManualTrial -> "solar.manual.prepare"
        RemoteCommand.SolarLeaveManualPreparation -> "solar.manual.leave"
        is RemoteCommand.SolarHoldManualMove -> "solar.manual.hold"
        is RemoteCommand.SolarReleaseManualMove -> "solar.manual.release"
        RemoteCommand.SolarStartManualRecording -> "solar.manual.record"
        RemoteCommand.SolarFinishManualTrial -> "solar.manual.finish"
        is RemoteCommand.SolarStartReciprocating -> "solar.reciprocating.start"
        is RemoteCommand.SolarReconstruct -> "solar.reconstruct"
        is RemoteCommand.SolarHistory -> "solar.history"
        RemoteCommand.SolarCancel -> "solar.cancel"
        RemoteCommand.SolarCancelHardware -> "solar.cancelHardware"
        RemoteCommand.ScanGuideCameras -> "guide.camera.scan"
        is RemoteCommand.ConnectGuideCamera -> "guide.camera.connect"
        RemoteCommand.DisconnectGuideCamera -> "guide.camera.disconnect"
        RemoteCommand.ScanAccessories -> "accessory.scan"
        is RemoteCommand.ConnectAccessory -> "accessory.connect"
        is RemoteCommand.DisconnectAccessory -> "accessory.disconnect"
        RemoteCommand.ConnectMount -> "mount.connect"
        RemoteCommand.DisconnectMount -> "mount.disconnect"
        RemoteCommand.CancelMountConnection -> "mount.cancel"
        is RemoteCommand.SetMountHost -> "mount.host.set"
        is RemoteCommand.SetMountPort -> "mount.port.set"
        is RemoteCommand.SetMountAccessMode -> "mount.accessMode.set"
        is RemoteCommand.SetSynScanHost -> "mount.synScanHost.set"
        is RemoteCommand.SetSynScanPort -> "mount.synScanPort.set"
        is RemoteCommand.SetSkyWatcherMountMode -> "mount.skyWatcherMode.set"
        is RemoteCommand.SetMountTransport -> "mount.transport.set"
        is RemoteCommand.SetMountProtocol -> "mount.protocol.set"
        is RemoteCommand.SetMountUsbDevice -> "mount.usbDevice.set"
        is RemoteCommand.SetMountBaudRate -> "mount.baudRate.set"
        is RemoteCommand.SetMountBluetoothDevice -> "mount.bluetoothAddress.set"
        RemoteCommand.ScanMountUsbDevices -> "mount.usb.scan"
        RemoteCommand.ScanMountBluetoothDevices -> "mount.bluetooth.scan"
        RemoteCommand.ReadMountCoordinates -> "mount.coordinates.read"
        RemoteCommand.ReadMountTime -> "mount.time.read"
        RemoteCommand.SyncMountTime -> "mount.time.sync"
        is RemoteCommand.MoveMountRaBy -> "mount.ra.move"
        RemoteCommand.StopMountRaMove -> "mount.ra.stop"
        RemoteCommand.EnsureMountTracking -> "mount.tracking.ensure"
        is RemoteCommand.StartAuxiliaryCenter -> "mount.auxiliaryCenter.start"
        is RemoteCommand.SolveAuxiliary -> "pointing.auxiliary.solve"
        is RemoteCommand.PushAuxiliary -> "pointing.auxiliary.push"
        is RemoteCommand.StartPrecisionGoto -> "mount.precisionGoto.start"
        is RemoteCommand.CaptureTempFitsForPlateSolve -> "camera.solveFits.capture"
        is RemoteCommand.CancelPolar, is RemoteCommand.PolarWorkflow -> "polar.workflow"
        is RemoteCommand.CalculatePolarAxis -> "polar.axis"
        is RemoteCommand.CapturePolarSolve -> "polar.captureSolve"
        is RemoteCommand.PlateSolveHostFile -> "plateSolve.file"
        is RemoteCommand.CaptureAndSolveCurrentFrame -> "camera.solveCurrent"
        is RemoteCommand.SetAutoExposureMode -> "camera.autoExposure.set"
        is RemoteCommand.SetAwbMode -> "camera.awb.set"
        is RemoteCommand.SetCameraCfa -> "camera.cfa.set"
        RemoteCommand.RecommendSolarRoi -> "solarRoi.recommend"
        RemoteCommand.StartRecording -> "camera.recording.start"
        RemoteCommand.StopRecording -> "camera.recording.stop"
        is RemoteCommand.SetRecordFormat -> "camera.recordFormat.set"
        is RemoteCommand.SetRecordLimit -> "camera.recordLimit.set"
        is RemoteCommand.DeleteRemoteFile -> "file.delete"
        is RemoteCommand.RestoreRemoteFile -> "file.restore"
        is RemoteCommand.DeleteRemoteTrashFile -> "file.trash.delete"
        is RemoteCommand.RenameRemoteFile -> "file.rename"
        is RemoteCommand.StartAutofocus -> "focuser.autofocus.start"
        RemoteCommand.StopAutofocus -> "focuser.autofocus.stop"
        is RemoteCommand.ConfigurePlanetTracking -> "planetTracking.configure"
        RemoteCommand.ArmPlanetTracking -> "planetTracking.arm"
        RemoteCommand.SetFocuserZero -> "focuser.zero"
        is RemoteCommand.SetFocuserDirection -> "focuser.direction.set"
        is RemoteCommand.SetFocuserFineStep -> "focuser.fineStep.set"
        is RemoteCommand.SetFocuserCoarseStep -> "focuser.coarseStep.set"
        is RemoteCommand.SetFocuserMaxStep -> "focuser.maxStep.set"
        is RemoteCommand.SetFocuserBacklash -> "focuser.backlash.set"
        RemoteCommand.ContinueLiveStack -> "stack.continue"
        RemoteCommand.ResetLiveStack -> "stack.reset"
        is RemoteCommand.SaveCameraDefaults -> "device.cameraDefaults.save"
        is RemoteCommand.SaveFocuserDefaults -> "device.focuserDefaults.save"
        is RemoteCommand.SaveCoverDefaults -> "device.coverDefaults.save"
    }

    internal companion object {
        const val STATE_POLL_INTERVAL_MS = 500L
        const val PREVIEW_DEMAND_REFRESH_MS = 2_000L
        const val MAX_RETRY_DELAY_MS = 8_000L
        const val MANUAL_LEASE_MS = 1_200
        const val MANUAL_RENEW_INTERVAL_MS = 400L
        const val PLATE_SOLVE_TIMEOUT_MS = 300_000L
        const val MAX_UPLOAD_BYTES = 8L * 1024L * 1024L * 1024L
        const val MAX_DOWNLOAD_BYTES = 2L * 1024L * 1024L * 1024L
        const val MAX_CACHE_BYTES = 512L * 1024L * 1024L
        private const val MIN_FREE_SPACE_BYTES = 32L * 1024L * 1024L
        private val FILE_ID_PATTERN = Regex("[A-Za-z0-9_-]{1,80}")
    }
}

internal data class RemoteClientSnapshot(
    val protocolVersion: Int,
    val minimumClientVersion: Int,
    val role: RemoteSessionRole,
    val controlHeld: Boolean,
    val controlEpoch: Long,
    val isController: Boolean,
    val controlExpiresAt: String?,
    val capabilities: Set<String>,
    val host: RemoteHostTelemetry,
    val camera: RemoteCameraTelemetry,
    val mount: RemoteMountTelemetry,
    val focuser: RemoteFocuserTelemetry,
    val guide: RemoteGuideTelemetry,
    val sequence: RemoteSequenceTelemetry,
    val stack: RemoteStackTelemetry,
    val accessories: RemoteAccessoriesTelemetry,
    val capture: RemoteCaptureTelemetry,
    val recording: RemoteRecordingTelemetry,
    val autofocus: RemoteAutofocusTelemetry,
    val planetTracking: RemotePlanetTrackingTelemetry,
    val solveCapture: RemoteSolveCaptureTelemetry,
    val power: RemotePowerTelemetry,
    val frames: RemoteFramesTelemetry,
    val devices: RemoteDevicesTelemetry,
    val statusMessage: String?
) {
    fun toClientState(hostAddress: String): RemoteClientState = RemoteClientState(
        phase = RemoteClientPhase.CONNECTED,
        hostAddress = hostAddress,
        protocolVersion = protocolVersion,
        minimumClientVersion = minimumClientVersion,
        role = role,
        controlHeld = controlHeld,
        controlEpoch = controlEpoch,
        isController = isController,
        controlExpiresAt = controlExpiresAt,
        capabilities = capabilities,
        host = host,
        camera = camera,
        mount = mount,
        focuser = focuser,
        guide = guide,
        sequence = sequence,
        stack = stack,
        accessories = accessories,
        capture = capture,
        recording = recording,
        autofocus = autofocus,
        planetTracking = planetTracking,
        solveCapture = solveCapture,
        power = power,
        frames = frames,
        devices = devices,
        statusMessage = statusMessage,
        message = statusMessage,
        lastUpdatedAtMs = System.currentTimeMillis()
    )
}

internal sealed interface RemoteFrameResponse {
    data class Bytes(val bytes: ByteArray) : RemoteFrameResponse
    data object None : RemoteFrameResponse
    data object NotModified : RemoteFrameResponse
}

internal data class RemoteFilePage(
    val files: List<RemoteFileEntry>,
    val total: Int,
    val offset: Int,
    val limit: Int
)

internal class RemoteClientHttpSession private constructor(
    private val baseUrl: URL,
    private val cookie: String
) : Closeable {
    val hostAddress: String = baseUrl.authority
    private val instanceId: String = "android-${UUID.randomUUID()}"
    @Volatile
    private var controlCredential: String? = null
    @Volatile
    private var lastHeartbeatMs: Long = 0L

    /**
     * Connecting with a control link is an explicit user action. Claim once
     * here; later polls only view or heartbeat the already-granted lease and
     * never re-claim automatically after release, expiry or takeover.
     */
    fun claimControl(): Boolean {
        val result = runCatching { requestControl("claim") }.getOrNull() ?: return false
        if (result.ok && !result.credential.isNullOrBlank()) {
            controlCredential = result.credential
            lastHeartbeatMs = System.currentTimeMillis()
            return true
        }
        return false
    }

    fun releaseControl() {
        val credential = controlCredential ?: return
        controlCredential = null
        runCatching { requestControl("release", credential) }
    }

    fun poll(): RemoteClientSnapshot {
        val credential = controlCredential
        if (credential != null) {
            val now = System.currentTimeMillis()
            if (now - lastHeartbeatMs >= 5_000L) {
                lastHeartbeatMs = now
                val heartbeat = runCatching { requestControl("heartbeat", credential) }.getOrNull()
                if (heartbeat != null && (heartbeat.statusCode == 409 || heartbeat.statusCode == 403)) {
                    if (controlCredential == credential) controlCredential = null
                }
            }
        }
        val response = request(
            URL(baseUrl, "api/v1/state"),
            cookie = cookie,
            accept = "application/json",
            credential = controlCredential,
            instanceId = instanceId
        )
        if (response.code !in 200..299) {
            throw RemoteClientHttpException(
                response.code,
                response.body.takeIf(String::isNotBlank)?.let { messageFromJson(it) }
                    ?: "Host returned HTTP ${response.code}",
                requiresNewSession = response.code == HttpURLConnection.HTTP_UNAUTHORIZED
            )
        }
        val snapshot = parseState(response.body)
        val credentialUsed = controlCredential
        if (credentialUsed != null && !snapshot.isController && controlCredential == credentialUsed) {
            controlCredential = null
        }
        return snapshot
    }

    fun fetchFrame(kind: String, ifNoneMatch: String? = null): RemoteFrameResponse {
        val connection = URL(baseUrl, "api/v1/frame/$kind.jpg").openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 4_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("Accept", "image/jpeg")
        connection.setRequestProperty("Cookie", cookie)
        connection.setRequestProperty("Connection", "close")
        ifNoneMatch?.takeIf(String::isNotEmpty)?.let {
            connection.setRequestProperty("If-None-Match", it)
        }
        connection.addControlHeaders()
        return try {
            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> {
                    val bytes = connection.inputStream.use { it.readBytes() }
                    RemoteFrameResponse.Bytes(bytes)
                }
                HttpURLConnection.HTTP_NO_CONTENT -> RemoteFrameResponse.None
                HttpURLConnection.HTTP_NOT_MODIFIED -> RemoteFrameResponse.NotModified
                else -> {
                    val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    throw RemoteClientHttpException(
                        code,
                        messageFromJson(body).ifBlank { "Host returned HTTP $code" },
                        requiresNewSession = code == HttpURLConnection.HTTP_UNAUTHORIZED
                    )
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    fun listFiles(
        fileScope: String?,
        offset: Int,
        limit: Int,
        query: String?
    ): RemoteFilePage {
        val params = buildString {
            if (!fileScope.isNullOrBlank()) {
                append("scope=").append(urlEncode(fileScope)).append('&')
            }
            append("offset=").append(offset)
            append("&limit=").append(limit)
            if (!query.isNullOrBlank()) {
                append("&q=").append(urlEncode(query))
            }
        }
        val response = request(
            URL(baseUrl, "api/v1/files?$params"),
            cookie = cookie,
            accept = "application/json",
            credential = controlCredential,
            instanceId = instanceId
        )
        if (response.code !in 200..299) {
            throw RemoteClientHttpException(
                response.code,
                response.body.takeIf(String::isNotBlank)?.let(::messageFromJson)
                    ?: "Host returned HTTP ${response.code}",
                requiresNewSession = response.code == HttpURLConnection.HTTP_UNAUTHORIZED
            )
        }
        val root = runCatching { JSONObject(response.body) }.getOrNull()
            ?: throw RemoteClientHttpException(200, "Host returned invalid file list", false)
        if (!root.optBoolean("ok", false)) {
            throw RemoteClientHttpException(
                200,
                root.optString("message").takeIf(String::isNotBlank) ?: "Host rejected file listing",
                false
            )
        }
        val files = root.optJSONArray("files").objects().mapNotNull { entry ->
            val id = entry.optString("id")
            val name = entry.optString("name")
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            RemoteFileEntry(
                id = id,
                name = name,
                relativePath = entry.optString("relativePath"),
                scope = entry.optString("scope"),
                kind = entry.optString("kind").uppercase(),
                size = entry.optLong("size", 0L),
                modifiedMs = entry.optLong("modifiedMs", 0L),
                expiresAtMs = entry.optLongOrNull("expiresAtMs"),
                contentRevision = entry.optString("contentRevision").takeIf { it.length in 1..128 && it != "null" }
            )
        }
        return RemoteFilePage(
            files = files,
            total = root.optInt("total", files.size),
            offset = root.optInt("offset", offset),
            limit = root.optInt("limit", limit)
        )
    }

    fun uploadFile(name: String, mime: String?, length: Long, input: InputStream): JSONObject {
        val query = buildString {
            append("name=").append(urlEncode(name))
            if (!mime.isNullOrBlank()) append("&mime=").append(urlEncode(mime))
        }
        val connection = URL(baseUrl, "api/v1/files/import?$query").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 6_000
        connection.readTimeout = 120_000
        connection.doOutput = true
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Content-Type", "application/octet-stream")
        connection.setRequestProperty("Cookie", cookie)
        connection.setRequestProperty("Connection", "close")
        connection.addControlHeaders()
        connection.setFixedLengthStreamingMode(length)
        try {
            connection.outputStream.use { output ->
                val buffer = ByteArray(64 * 1024)
                var remaining = length
                while (remaining > 0L) {
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) throw IOException("文件在读取过程中发生变化")
                    if (read == 0) continue
                    output.write(buffer, 0, read)
                    remaining -= read
                }
                output.flush()
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val root = runCatching { JSONObject(body) }.getOrNull()
            if (code in 200..299) {
                if (root == null || !root.optBoolean("ok", false)) {
                    throw RemoteClientHttpException(
                        code,
                        root?.optString("message")?.takeIf(String::isNotBlank)
                            ?: "Host rejected file import",
                        false
                    )
                }
                return root
            }
            val reasonName = root?.optString("reason").orEmpty()
            val reason = ExternalMediaImportError.entries.firstOrNull { it.name == reasonName }
            val message = root?.optString("message")?.takeIf(String::isNotBlank)
                ?: "Host returned HTTP $code"
            if (reason != null) throw RemoteMediaImportException(reason, message)
            throw RemoteClientHttpException(
                code,
                message,
                requiresNewSession = code == HttpURLConnection.HTTP_UNAUTHORIZED
            )
        } finally {
            connection.disconnect()
        }
    }

    fun downloadFile(id: String, target: File, onProgress: (Long, Long?) -> Unit) {
        require(DOWNLOAD_ID_PATTERN.matches(id)) { "invalid Host file id" }
        val connection = URL(baseUrl, "api/v1/files/" + urlEncode(id)).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 6_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("Accept", "*/*")
        connection.setRequestProperty("Cookie", cookie)
        connection.setRequestProperty("Connection", "close")
        connection.addControlHeaders()
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw RemoteClientHttpException(
                    code,
                    messageFromJson(body).ifBlank { "Host returned HTTP $code" },
                    requiresNewSession = code == HttpURLConnection.HTTP_UNAUTHORIZED
                )
            }
            val total = connection.getHeaderFieldLong("Content-Length", -1L).takeIf { it >= 0L }
            var copied = 0L
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        output.write(buffer, 0, read)
                        copied += read
                        if (copied > MAX_DOWNLOAD_BYTES) {
                            throw IOException("Host file exceeds size limit")
                        }
                        onProgress(copied, total)
                    }
                    output.flush()
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    fun fetchFileThumbnail(id: String, sizePx: Int, revision: String? = null): ByteArray? {
        require(DOWNLOAD_ID_PATTERN.matches(id)) { "invalid Host file id" }
        require(sizePx in 64..1024) { "invalid thumbnail size" }
        repeat(3) { attempt ->
            val connection = URL(
                baseUrl,
                "api/v1/files/" + urlEncode(id) + "/preview?frame=0&size=$sizePx" +
                    revision?.let { "&revision=" + urlEncode(it) }.orEmpty()
            ).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "image/jpeg")
            connection.setRequestProperty("Cookie", cookie)
            connection.setRequestProperty("Connection", "close")
            connection.addControlHeaders()
            try {
                val code = connection.responseCode
                if (code == HttpURLConnection.HTTP_CONFLICT && attempt < 2) {
                    Thread.sleep(180L)
                    return@repeat
                }
                if (code != HttpURLConnection.HTTP_OK) return null
                val contentLength = connection.getHeaderFieldLong("Content-Length", -1L)
                if (contentLength > 4L * 1024L * 1024L) return null
                val bytes = connection.inputStream.use { it.readBytes() }
                return bytes.takeIf { it.size <= 4 * 1024 * 1024 }
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    /**
     * Sends one command with a stable commandId. A transport timeout is retried
     * once with the same id so the Host's idempotency ledger can return the
     * original result without repeating the physical operation.
     */
    fun execute(command: RemoteCommand): String =
        executeResponse(command).optString("message").takeIf(String::isNotBlank) ?: "命令已执行"

    fun executeResponse(command: RemoteCommand, readTimeoutMs: Int = 8_000): JSONObject {
        val envelope = RemoteCommandCodec.encode(command)
            .put("commandId", "android-" + UUID.randomUUID().toString())
            .toString()
        val grant = controlCredential
        var lastFailure: IOException? = null
        repeat(2) { attempt ->
            check(grant == controlCredential) { "control authority changed" }
            try {
                val connection = URL(baseUrl, "api/v1/command").openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 4_000
                connection.readTimeout = readTimeoutMs
                connection.doOutput = true
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("Cookie", cookie)
                connection.setRequestProperty("Connection", "close")
                connection.addControlHeaders(grant)
                val body = envelope.toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(body.size)
                return try {
                    connection.outputStream.use { it.write(body) }
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val responseBody = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val parsed = runCatching { JSONObject(responseBody) }.getOrNull()
                    val ok = code in 200..299 && parsed?.optBoolean("ok", false) == true
                    if (ok) {
                        parsed ?: JSONObject().put("ok", true)
                    } else {
                        val message = parsed?.optString("message")?.takeIf(String::isNotBlank)
                            ?: "Host returned HTTP $code"
                        throw RemoteClientHttpException(
                            code,
                            message,
                            requiresNewSession = code == HttpURLConnection.HTTP_UNAUTHORIZED
                        )
                    }
                } finally {
                    connection.disconnect()
                }
            } catch (failure: IOException) {
                lastFailure = failure
                if (attempt == 0) Thread.sleep(150)
            } catch (failure: RemoteClientHttpException) {
                throw failure
            }
        }
        throw lastFailure ?: IOException("Host command failed")
    }

    private fun HttpURLConnection.addControlHeaders(
        credential: String? = this@RemoteClientHttpSession.controlCredential
    ) {
        setRequestProperty("X-Indigo-Instance", instanceId)
        credential?.takeIf(String::isNotBlank)?.let {
            setRequestProperty("X-Indigo-Control", it)
        }
    }

    private fun requestControl(
        action: String,
        credential: String? = controlCredential
    ): RemoteControlHttpResponse {
        val connection = URL(baseUrl, "api/v1/control").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 4_000
        connection.readTimeout = 6_000
        connection.doOutput = true
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.setRequestProperty("Cookie", cookie)
        connection.setRequestProperty("Connection", "close")
        connection.addControlHeaders(credential)
        val payload = """{"action":"$action"}""".toByteArray(Charsets.UTF_8)
        return try {
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val root = runCatching { JSONObject(body) }.getOrNull()
            RemoteControlHttpResponse(
                statusCode = code,
                ok = code in 200..299 && root?.optBoolean("ok", false) == true,
                message = root?.optString("message")?.takeIf(String::isNotBlank) ?: "",
                credential = root?.optString("credential")?.takeIf(String::isNotBlank),
                control = root?.optJSONObject("control")
            )
        } finally {
            connection.disconnect()
        }
    }

    override fun close() = Unit

    companion object {
        fun open(controlLink: String): RemoteClientHttpSession {
            val sessionUrl = parseControlLink(controlLink)
            val response = request(sessionUrl, cookie = null, accept = "text/html,application/json")
            if (response.code !in 300..399) {
                throw RemoteClientHttpException(
                    response.code,
                    if (response.code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                        "Host 控制链接无效或已过期"
                    } else {
                        response.body.takeIf(String::isNotBlank)?.let(::messageFromJson)
                            ?: "Host returned HTTP ${response.code}"
                    },
                    requiresNewSession = response.code == HttpURLConnection.HTTP_UNAUTHORIZED
                )
            }
            val cookie = response.headers["set-cookie"]
                ?.substringBefore(';')
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: throw RemoteClientHttpException(
                    response.code,
                    "Host 未签发会话 Cookie",
                    requiresNewSession = true
                )
            val base = URL(
                sessionUrl.protocol,
                sessionUrl.host,
                sessionUrl.port,
                "/"
            )
            return RemoteClientHttpSession(base, cookie)
        }

        internal fun parseControlLink(raw: String): URL {
            val value = raw.trim()
            require(value.isNotEmpty()) { "Enter the Host control link" }
            val uri = runCatching { URI(value) }
                .getOrElse { throw IllegalArgumentException("The Host control link is invalid", it) }
            require(uri.scheme == "http" || uri.scheme == "https") {
                "The Host control link must use HTTP or HTTPS"
            }
            require(uri.host?.isNotBlank() == true) { "The Host control link has no host" }
            if (uri.scheme == "http") {
                require(isPrivateNetworkHost(uri.host)) {
                    "Cleartext HTTP is allowed only for a private local-network host"
                }
            }
            require(uri.rawPath?.trimEnd('/')?.endsWith("/session") == true) {
                "Open the Host control or viewing link, not the page root"
            }
            val query = uri.rawQuery.orEmpty()
                .split('&')
                .filter(String::isNotBlank)
                .filterNot { it.substringBefore('=').equals("client", ignoreCase = true) }
                .plus("client=android")
                .joinToString("&")
            return URL("${uri.scheme}://${uri.rawAuthority}${uri.rawPath}?$query")
        }

        private fun isPrivateNetworkHost(host: String): Boolean {
            val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull().orEmpty()
            return addresses.isNotEmpty() && addresses.all { address ->
                address.isAnyLocalAddress ||
                    address.isLoopbackAddress ||
                    address.isLinkLocalAddress ||
                    address.isSiteLocalAddress ||
                    address is Inet6Address && (address.address.first().toInt() and 0xfe) == 0xfc
            }
        }

        internal fun parseState(body: String): RemoteClientSnapshot {
            val root = runCatching { JSONObject(body) }
                .getOrElse { throw RemoteClientHttpException(200, "Host returned invalid JSON", false) }
            if (!root.optBoolean("ok", true)) {
                throw RemoteClientHttpException(
                    200,
                    root.optString("message").takeIf(String::isNotBlank) ?: "Host returned an error",
                    false
                )
            }
            val role = RemoteSessionRole.fromWire(root.optString("role"))
                ?: throw RemoteClientHttpException(200, "Host returned an invalid session role", false)
            val protocol = root.optJSONObject("protocol")
            val control = root.optJSONObject("control")
            val host = root.optJSONObject("host")
            val camera = root.optJSONObject("camera")
            val mount = root.optJSONObject("mount")
            val focuser = root.optJSONObject("focuser")
            val guide = root.optJSONObject("guide")
            val sequence = root.optJSONObject("sequence")
            val stack = root.optJSONObject("stack")
            val accessories = root.optJSONObject("accessories")
            val capture = root.optJSONObject("capture")
            val power = root.optJSONObject("power")
            val frames = root.optJSONObject("frames")
            val devices = root.optJSONObject("devices")
            val recording = root.optJSONObject("recording")
            val autofocus = root.optJSONObject("autofocus")
            val planetTracking = root.optJSONObject("planetTracking")
            val solveCapture = root.optJSONObject("solveCapture")

            val capabilities = protocol?.optJSONArray("capabilities").strings().toSet()
            val privateAccess = role == RemoteSessionRole.CONTROL && control?.optBoolean("isController") == true
            val auxiliaryAccess = privateAccess && AUXILIARY_POINTING in capabilities

            val gainObject = camera?.optJSONObject("gainCapability")
            val gain = gainObject?.let { g ->
                RemoteGainCapabilityState(
                    kind = g.optString("kind").takeIf(String::isNotBlank),
                    label = g.optString("label").takeIf(String::isNotBlank) ?: "Gain",
                    unit = g.optString("unit").takeIf(String::isNotBlank),
                    min = g.optDouble("min", 0.0).toFloat(),
                    max = g.optDouble("max", 0.0).toFloat(),
                    step = g.optDouble("step", 1.0).toFloat(),
                    defaultValue = g.optDouble("defaultValue", 0.0).toFloat(),
                    allowedValues = g.optJSONArray("allowedValues").numbers().map(Double::toFloat),
                    decimalPlaces = g.optInt("decimalPlaces", 0),
                    continuous = g.optBoolean("continuous", false),
                    writable = g.optBoolean("writable", true)
                )
            } ?: camera?.takeIf { it.has("gainMin") }?.let { c ->
                RemoteGainCapabilityState(
                    label = c.optString("gainLabel").takeIf(String::isNotBlank) ?: "Gain",
                    unit = c.optString("gainUnit").takeIf(String::isNotBlank),
                    min = c.optDouble("gainMin", 0.0).toFloat(),
                    max = c.optDouble("gainMax", 0.0).toFloat(),
                    step = c.optDouble("gainStep", 1.0).toFloat(),
                    defaultValue = c.optDouble("gain", 0.0).toFloat(),
                    writable = c.optBoolean("gainWritable", true)
                )
            }

            val cooling = camera?.optJSONObject("coolingInfo")?.let { c ->
                RemoteCoolingInfo(
                    hasTec = c.optBoolean("hasTec", false),
                    canSetTarget = c.optBoolean("canSetTarget", false),
                    targetMinTenths = c.optInt("targetMinTenths", 0),
                    targetMaxTenths = c.optInt("targetMaxTenths", 0),
                    tecVoltageMaxTenths = c.optInt("tecVoltageMaxTenths", 0)
                )
            }

            val mountSite = mount?.optJSONObject("site")
            val mountCaps = mount?.optJSONObject("capabilities")?.let { c ->
                RemoteMountCapabilities(
                    readCoordinates = c.optBoolean("readCoordinates", false),
                    goto = c.optBoolean("goto", false),
                    sync = c.optBoolean("sync", false),
                    tracking = c.optBoolean("tracking", false),
                    manualMove = c.optBoolean("manualMove", false),
                    axisReading = c.optString("axisReading").takeIf(String::isNotBlank),
                    observesReleasedClutch = c.optBoolean("observesReleasedClutch", false),
                    home = c.optBoolean("home", false),
                    setHome = c.optBoolean("setHome", false),
                    readSite = c.optBoolean("readSite", false),
                    writeSite = c.optBoolean("writeSite", false),
                    readTime = c.optBoolean("readTime", false),
                    writeTime = c.optBoolean("writeTime", false),
                    siteUsesLocalConfiguration = c.optBoolean("siteUsesLocalConfiguration", false)
                )
            }

            val focuserInfo = focuser?.optJSONObject("info")?.let { i ->
                RemoteFocuserInfoTelemetry(
                    name = i.optString("name"),
                    minPosition = i.optInt("minPosition", 0),
                    maxPosition = i.optInt("maxPosition", 0),
                    maxStep = i.optInt("maxStep", 0),
                    stepSize = i.optInt("stepSize", 0),
                    fineStep = i.optInt("fineStep", 1),
                    coarseStep = i.optInt("coarseStep", 5),
                    direction = i.optInt("direction", 0),
                    backlashSteps = i.optInt("backlashSteps", 0),
                    backlashDirection = i.optInt("backlashDirection", 0)
                )
            }

            // Absent means pre-policy Host. An explicit null or unknown policy
            // locks only the sequence editor, never the telemetry/STOP channel.
            val centerPolicy = if (sequence?.has("centerPolicy") == true) {
                (sequence.opt("centerPolicy") as? String)?.let(com.indigo.mobileobservatory.sequence.SequenceCenterPolicy::parse)
            } else com.indigo.mobileobservatory.sequence.SequenceCenterPolicy.LEGACY
            val sequenceRows = sequence?.optJSONArray("rows").objects().map { row ->
                RemoteSequenceRowTelemetry(
                    exposureSeconds = row.optDouble("exposureSeconds", 0.0),
                    gain = row.optInt("gain", -1),
                    count = row.optInt("count", 1),
                    filterName = row.optString("filterName").takeIf(String::isNotBlank),
                    offset = row.optInt("offset", -1),
                    binX = row.optInt("binX", 1).coerceAtLeast(1),
                    binY = row.optInt("binY", 1).coerceAtLeast(1),
                    imageType = row.optString("imageType").takeIf(String::isNotBlank)?.uppercase() ?: "LIGHT",
                    enabled = row.optBoolean("enabled", true)
                )
            }
            val sequenceTargets = sequence?.optJSONArray("targets").objects().mapNotNull { target ->
                val name = target.optString("name")
                if (name.isBlank()) return@mapNotNull null
                RemoteSequenceTargetTelemetry(
                    name = name,
                    raHours = target.optDouble("raHours", 0.0),
                    decDegrees = target.optDouble("decDegrees", 0.0),
                    positionAngleDeg = target.optDouble("positionAngleDeg", 0.0),
                    enabled = target.optBoolean("enabled", true),
                    panelNumber = target.optIntOrNull("panelNumber"),
                    panelRow = target.optIntOrNull("panelRow"),
                    panelColumn = target.optIntOrNull("panelColumn"),
                    mosaicRows = target.optIntOrNull("mosaicRows"),
                    mosaicColumns = target.optIntOrNull("mosaicColumns"),
                    overlapPercent = target.optIntOrNull("overlapPercent"),
                    mosaicPlanName = target.optString("mosaicPlanName").takeIf(String::isNotBlank),
                    mosaicTraversal = target.optString("mosaicTraversal").takeIf(String::isNotBlank),
                    mosaicStartCorner = target.optString("mosaicStartCorner").takeIf(String::isNotBlank),
                    mosaicCenterRaHours = target.optDoubleOrNull("mosaicCenterRaHours"),
                    mosaicCenterDecDeg = target.optDoubleOrNull("mosaicCenterDecDeg"),
                    rows = target.optJSONArray("rows").objects().map { row ->
                        RemoteSequenceRowTelemetry(
                            exposureSeconds = row.optDouble("exposureSeconds", 0.0),
                            gain = row.optInt("gain", -1),
                            count = row.optInt("count", 1),
                            filterName = row.optString("filterName").takeIf(String::isNotBlank),
                            offset = row.optInt("offset", -1),
                            binX = row.optInt("binX", 1).coerceAtLeast(1),
                            binY = row.optInt("binY", 1).coerceAtLeast(1),
                            imageType = row.optString("imageType").takeIf(String::isNotBlank)?.uppercase() ?: "LIGHT",
                            enabled = row.optBoolean("enabled", true)
                        )
                    },
                    loopExposures = target.optBoolean("loopExposures", false),
                    loopCount = target.optInt("loopCount", 1).coerceAtLeast(1)
                )
            }

            val guidePoints = guide?.optJSONArray("history").arrays().mapNotNull { point ->
                if (point.length() < 3) return@mapNotNull null
                RemoteGuidePoint(
                    timestampMs = point.optLong(0),
                    raErrorPx = point.optDouble(1).toFloat(),
                    decErrorPx = point.optDouble(2).toFloat()
                )
            }

            return RemoteClientSnapshot(
                protocolVersion = protocol?.optInt("version", 1) ?: 1,
                minimumClientVersion = protocol?.optInt("minimumClientVersion", 1) ?: 1,
                role = role,
                controlHeld = control?.optBoolean("held", false) ?: false,
                controlEpoch = control?.optLong("epoch", 0L) ?: 0L,
                isController = control?.optBoolean("isController", false) ?: false,
                controlExpiresAt = control?.optString("expiresAt")?.takeIf(String::isNotBlank),
                capabilities = capabilities,
                host = RemoteHostTelemetry(
                    phase = host?.optString("phase")?.takeIf(String::isNotBlank),
                    clients = host?.optInt("clients", 0) ?: 0,
                    useHotspot = host?.optBoolean("useHotspot", false) ?: false,
                    hotspotSsid = host?.optStringOrNull("hotspotSsid")?.takeIf(String::isNotBlank),
                    addresses = host?.optJSONArray("addresses").strings(),
                    message = host?.optStringOrNull("message")?.takeIf(String::isNotBlank),
                    virtualObservation = host?.optBoolean("virtualObservation", false) ?: false,
                    virtualObservationBusy = host?.optBoolean("virtualObservationBusy", false) ?: false,
                    virtualObservationMessage = host?.optStringOrNull("virtualObservationMessage")?.takeIf(String::isNotBlank),
                    virtualPoleEastDeg = host?.optDoubleOrNull("virtualPoleEastDeg"),
                    virtualPoleUpDeg = host?.optDoubleOrNull("virtualPoleUpDeg"),
                    virtualStarsVisible = host?.optBoolean("virtualStarsVisible", true) ?: true,
                    virtualFailedSolvesRemaining = host?.optInt("virtualFailedSolvesRemaining", 0) ?: 0,
                    virtualDecBacklashMs = host?.optInt("virtualDecBacklashMs", 1800) ?: 1800,
                    solarScan = parseSolarScan(host?.optJSONObject("solarScan")),
                    polarSolve = parsePolarSolve(host?.optJSONObject("polarSolve")),
                    plateSolve = parsePlateSolve(host?.optJSONObject("plateSolve")?.takeIf {
                        privateAccess && (auxiliaryAccess ||
                            (!it.has("auxiliaryCamera") && !it.has("primaryEstimate") && !it.has("pushSample")))
                    })
                ),
                camera = RemoteCameraTelemetry(
                    state = camera?.optString("state")?.takeIf(String::isNotBlank),
                    name = camera?.optString("name")?.takeIf(String::isNotBlank),
                    sensorName = camera?.optString("sensorName")?.takeIf(String::isNotBlank),
                    serialNumber = camera?.optString("serialNumber")?.takeIf(String::isNotBlank),
                    maxBitDepth = camera?.optInt("maxBitDepth", 8) ?: 8,
                    pixelSizeUm = camera?.optDoubleOrNull("pixelSizeUm")?.toFloat(),
                    width = camera?.optInt("width", 0) ?: 0,
                    height = camera?.optInt("height", 0) ?: 0,
                    imagingWidth = camera?.optIntOrNull("imagingWidth"),
                    imagingHeight = camera?.optIntOrNull("imagingHeight"),
                    exposureUs = camera?.optDouble("exposureUs", 0.0)?.toFloat() ?: 0f,
                    exposureMinUs = camera?.optDoubleOrNull("exposureMinUs")?.toFloat(),
                    exposureMaxUs = camera?.optDoubleOrNull("exposureMaxUs")?.toFloat(),
                    exposureUiMinUs = camera?.optDoubleOrNull("exposureUiMinUs")?.toFloat(),
                    exposureUiMaxUs = camera?.optDoubleOrNull("exposureUiMaxUs")?.toFloat(),
                    roiMinWidth = camera?.optIntOrNull("roiMinWidth"),
                    roiMinHeight = camera?.optIntOrNull("roiMinHeight"),
                    roiWidthStep = camera?.optIntOrNull("roiWidthStep"),
                    roiHeightStep = camera?.optIntOrNull("roiHeightStep"),
                    roiOffsetXStep = camera?.optIntOrNull("roiOffsetXStep"),
                    roiOffsetYStep = camera?.optIntOrNull("roiOffsetYStep"),
                    gain = camera?.optDouble("gain", 0.0)?.toFloat() ?: 0f,
                    gainCapability = gain,
                    offset = camera?.optDoubleOrNull("offset")?.toFloat(),
                    offsetMin = camera?.optDoubleOrNull("offsetMin")?.toFloat(),
                    offsetMax = camera?.optDoubleOrNull("offsetMax")?.toFloat(),
                    offsetLabel = camera?.optString("offsetLabel")?.takeIf(String::isNotBlank) ?: "Offset",
                    offsetStep = camera?.optDoubleOrNull("offsetStep")?.toFloat() ?: 1f,
                    binning = camera?.optInt("binning", 1) ?: 1,
                    pixelFormat = camera?.optString("pixelFormat")?.takeIf(String::isNotBlank),
                    supportedPixelFormats = camera?.optJSONArray("supportedPixelFormats").strings(),
                    readoutMode = camera?.optString("readoutMode")?.takeIf(String::isNotBlank),
                    supportedReadoutModes = camera?.optJSONArray("supportedReadoutModes").strings(),
                    nativeReadoutModes = camera?.optJSONArray("nativeReadoutModes").objects().mapNotNull { mode ->
                        val id = mode.optString("id")
                        if (id.isBlank()) null else RemoteNativeReadoutMode(
                            id = id,
                            displayName = mode.optString("displayName").ifBlank { id }
                        )
                    },
                    nativeReadoutModeId = camera?.optString("nativeReadoutModeId")?.takeIf(String::isNotBlank),
                    usbBandwidth = camera?.optIntOrNull("usbBandwidth"),
                    usbBandwidthMin = camera?.optIntOrNull("usbBandwidthMin"),
                    usbBandwidthMax = camera?.optIntOrNull("usbBandwidthMax"),
                    roi = camera?.optJSONObject("roi")?.let { r ->
                        RemoteRoiTelemetry(
                            x = r.optInt("x", 0),
                            y = r.optInt("y", 0),
                            width = r.optInt("width", 1).coerceAtLeast(1),
                            height = r.optInt("height", 1).coerceAtLeast(1)
                        )
                    },
                    supportsHostRoi = camera?.optBoolean("supportsHostRoi", true) ?: true,
                    longExposureEnabled = camera?.optBoolean("longExposureEnabled", false) ?: false,
                    autoStretch = camera?.optBoolean("autoStretch", true) ?: true,
                    lp750Enabled = camera?.optBoolean("lp750Enabled", false) ?: false,
                    previewPaused = camera?.optBoolean("previewPaused", false) ?: false,
                    fps = camera?.optDouble("fps", 0.0)?.toFloat() ?: 0f,
                    sensorTemperatureC = camera?.optDoubleOrNull("sensorTemperatureC"),
                    sensorTempTenths = camera?.optIntOrNull("sensorTempTenths"),
                    roiSensorScale = camera?.optInt("roiSensorScale", 1)?.coerceAtLeast(1) ?: 1,
                    cfa = camera?.optString("cfa")?.takeIf(String::isNotBlank)?.uppercase(),
                    simulated = camera?.optBoolean("simulated", false) ?: false,
                    solarRoiAvailable = camera?.optBoolean("solarRoiAvailable", false) ?: false,
                    defaults = parseCameraDefaults(camera?.optJSONObject("defaults")),
                    coolerOn = camera?.optBoolean("coolerOn", false) ?: false,
                    coolingInfo = cooling,
                    targetTempTenths = camera?.optIntOrNull("targetTempTenths"),
                    coolingPowerPct = camera?.optDoubleOrNull("coolingPowerPct")?.toFloat(),
                    rampStatus = camera?.optString("rampStatus")?.takeIf(String::isNotBlank),
                    autoExposureMode = camera?.optString("autoExposureMode")?.takeIf(String::isNotBlank) ?: "OFF",
                    awbMode = camera?.optString("awbMode")?.takeIf(String::isNotBlank) ?: "OFF"
                ),
                mount = RemoteMountTelemetry(
                    state = mount?.optString("state")?.takeIf(String::isNotBlank),
                    motion = mount?.optString("motion")?.uppercase()?.takeIf(String::isNotBlank) ?: "IDLE",
                    motionLabel = mount?.optStringOrNull("motionLabel").orEmpty(),
                    showsGlobalStop = mount?.optBooleanOrNull("showsGlobalStop"),
                    connectionMessage = mount?.optStringOrNull("connectionMessage").orEmpty(),
                    moveStatus = mount?.optStringOrNull("moveStatus").orEmpty(),
                    manualDirection = mount?.optStringOrNull("manualDirection")?.takeIf(String::isNotBlank),
                    focusPosition = mount?.optIntOrNull("focusPosition"),
                    trackingEnabled = mount?.optBooleanOrNull("trackingEnabled"),
                    trackingRate = mount?.optString("trackingRate")?.takeIf(String::isNotBlank),
                    slewRate = mount?.optString("slewRate")?.takeIf(String::isNotBlank),
                    busy = mount?.optBoolean("busy", false) ?: false,
                    raHours = mount?.optDoubleOrNull("raHours"),
                    decDegrees = mount?.optDoubleOrNull("decDegrees"),
                    siteLatitudeDeg = mountSite?.optDoubleOrNull("latitudeDeg"),
                    siteLongitudeDeg = mountSite?.optDoubleOrNull("longitudeDeg"),
                    host = mount?.optStringOrNull("host"),
                    port = mount?.optStringOrNull("port"),
                    transport = mount?.optString("transport")?.takeIf(String::isNotBlank),
                    protocol = mount?.optString("protocol")?.takeIf(String::isNotBlank),
                    accessMode = mount?.optString("accessMode")?.takeIf(String::isNotBlank),
                    synScanHost = mount?.optStringOrNull("synScanHost"),
                    synScanPort = mount?.optStringOrNull("synScanPort"),
                    skyWatcherMode = mount?.optString("skyWatcherMode")?.takeIf(String::isNotBlank),
                    usbDeviceId = mount?.optIntOrNull("usbDeviceId"),
                    baudRate = mount?.optStringOrNull("baudRate"),
                    bluetoothAddress = mount?.optStringOrNull("bluetoothAddress"),
                    detectedInfo = mount?.optString("detectedInfo")?.takeIf(String::isNotBlank),
                    timeEpochMillis = mount?.optLongOrNull("timeEpochMillis"),
                    usbDevices = mount?.optJSONArray("usbDevices").objects().mapNotNull { device ->
                        val deviceId = device.optIntOrNull("deviceId") ?: return@mapNotNull null
                        RemoteMountUsbDeviceTelemetry(
                            deviceId = deviceId,
                            label = device.optString("label").takeIf(String::isNotBlank) ?: "USB $deviceId",
                            vendorId = device.optInt("vendorId", 0),
                            productId = device.optInt("productId", 0)
                        )
                    },
                    bluetoothDevices = mount?.optJSONArray("bluetoothDevices").objects().mapNotNull { device ->
                        val address = device.optString("address").takeIf(String::isNotBlank)
                            ?: return@mapNotNull null
                        RemoteMountBluetoothDeviceTelemetry(
                            address = address,
                            label = device.optString("label").takeIf(String::isNotBlank) ?: address
                        )
                    },
                    auxiliary = if (auxiliaryAccess) mount?.optJSONObject("auxiliary")?.let {
                        parseAuxiliaryPointing(it.toString())
                    } else null,
                    auxiliaryProgress = if (auxiliaryAccess) mount?.optJSONObject("precisionGoto")
                        ?.optJSONObject("auxiliary")?.let { parseAuxiliaryProgress(it.toString()) } else null,
                    precisionGoto = parsePrecisionGoto(mount?.optJSONObject("precisionGoto")),
                    capabilities = mountCaps,
                    canSolarSweep = mount?.optBoolean("canSolarSweep", false) ?: false
                ),
                focuser = RemoteFocuserTelemetry(
                    connected = focuser?.optBoolean("connected", false) ?: false,
                    position = focuser?.optIntOrNull("position"),
                    moving = focuser?.optBoolean("moving", false) ?: false,
                    temperatureC = focuser?.optDoubleOrNull("temperatureC")?.toFloat(),
                    info = focuserInfo,
                    defaults = parseFocuserDefaults(focuser?.optJSONObject("defaults"))
                ),
                guide = RemoteGuideTelemetry(
                    connected = guide?.optBoolean("connected", false) ?: false,
                    running = guide?.optBoolean("running", false) ?: false,
                    calibrating = guide?.optBoolean("calibrating", false) ?: false,
                    locked = guide?.optBoolean("locked", false) ?: false,
                    exposing = guide?.optBoolean("exposing", false) ?: false,
                    exposureRequested = guide?.optBoolean("exposureRequested", false) ?: false,
                    status = guide?.optString("status").orEmpty(),
                    exposureUs = guide?.optDoubleOrNull("exposureUs")?.toFloat(),
                    gain = guide?.optDoubleOrNull("gain")?.toFloat(),
                    gainCapability = parseGainCapability(guide?.optJSONObject("gainCapability")),
                    pixelFormat = guide?.optString("pixelFormat")?.takeIf(String::isNotBlank),
                    supportedPixelFormats = guide?.optJSONArray("supportedPixelFormats").strings(),
                    readoutMode = guide?.optString("readoutMode")?.takeIf(String::isNotBlank) ?: "NORMAL",
                    supportedReadoutModes = guide?.optJSONArray("supportedReadoutModes").strings(),
                    nativeReadoutModes = guide?.optJSONArray("nativeReadoutModes").objects().mapNotNull { mode ->
                        val id = mode.optString("id")
                        if (id.isBlank()) null else RemoteNativeReadoutMode(
                            id = id,
                            displayName = mode.optString("displayName").ifBlank { id }
                        )
                    },
                    nativeReadoutModeId = guide?.optString("nativeReadoutModeId")?.takeIf(String::isNotBlank),
                    calibrationSteps = guide?.optInt("calibrationSteps", 12)?.coerceIn(5, 20) ?: 12,
                    calibrationDistancePx = guide?.optDouble("calibrationDistancePx", 25.0)?.toFloat()?.coerceIn(10f, 50f) ?: 25f,
                    calibrationPulseMs = guide?.optInt("calibrationPulseMs", 1200)?.coerceIn(300, 5000) ?: 1200,
                    rateSidereal = guide?.optDouble("rateSidereal", 0.5)?.toFloat()?.coerceIn(0.1f, 1f) ?: 0.5f,
                    backlashEnabled = guide?.optBoolean("backlashEnabled", true) ?: true,
                    focalLengthMm = guide?.optDouble("focalLengthMm", 0.0)?.toFloat()?.coerceIn(0f, 10_000f) ?: 0f,
                    algorithm = guide?.optString("algorithm")?.takeIf(String::isNotBlank)?.uppercase() ?: "HYSTERESIS",
                    decAlgorithm = guide?.optString("decAlgorithm")?.takeIf(String::isNotBlank)?.uppercase() ?: "RESIST_SWITCH",
                    raAggressiveness = guide?.optDouble("raAggressiveness", 0.7)?.toFloat()?.coerceIn(0.1f, 1f) ?: 0.7f,
                    decAggressiveness = guide?.optDouble("decAggressiveness", 1.0)?.toFloat()?.coerceIn(0.1f, 1f) ?: 1f,
                    minMovePx = guide?.optDouble("minMovePx", 0.2)?.toFloat()?.coerceIn(0.05f, 1f) ?: 0.2f,
                    decMinMovePx = guide?.optDouble("decMinMovePx", 0.2)?.toFloat()?.coerceIn(0.05f, 1f) ?: 0.2f,
                    filterParameters = parseGuideFilterParameters(guide?.optJSONObject("filterParameters")),
                    decFilterParameters = parseGuideFilterParameters(guide?.optJSONObject("decFilterParameters")),
                    multiStarEnabled = guide?.optBoolean("multiStarEnabled", true) ?: true,
                    reverseRa = guide?.optBoolean("reverseRa", false) ?: false,
                    reverseDec = guide?.optBoolean("reverseDec", false) ?: false,
                    geometry = parseGuideGeometry(guide?.optJSONObject("geometry")),
                    calibrationState = guide?.optString("calibrationState")?.takeIf(String::isNotBlank) ?: "IDLE",
                    calibration = parseGuideCalibration(guide?.optJSONObject("calibration")),
                    stars = parseGuideStars(guide?.optJSONArray("stars")),
                    referenceStars = parseGuideStars(guide?.optJSONArray("referenceStars")),
                    primaryStar = parseGuideStar(guide?.optJSONObject("primaryStar")),
                    raRmsPx = guide?.optDouble("raRmsPx", 0.0)?.toFloat() ?: 0f,
                    decRmsPx = guide?.optDouble("decRmsPx", 0.0)?.toFloat() ?: 0f,
                    totalRmsPx = guide?.optDouble("totalRmsPx", 0.0)?.toFloat() ?: 0f,
                    history = guidePoints
                ),
                sequence = RemoteSequenceTelemetry(
                    phase = sequence?.optString("phase")?.takeIf(String::isNotBlank) ?: "idle",
                    message = sequence?.optString("message")?.takeIf(String::isNotBlank),
                    framesDone = sequence?.optInt("framesDone", 0) ?: 0,
                    plannedFrames = sequence?.optIntOrNull("plannedFrames"),
                    mode = sequence?.optString("mode")?.takeIf(String::isNotBlank),
                    revision = sequence?.optIntOrNull("revision")?.takeIf { it > 0 && centerPolicy != null },
                    locked = centerPolicy == null || sequence?.optBoolean("locked", false) == true,
                    requiresSkip = sequence?.optBoolean("requiresSkip", false) ?: false,
                    title = sequence?.optString("title")?.takeIf(String::isNotBlank),
                    planTitle = sequence?.optString("planTitle")?.takeIf(String::isNotBlank),
                    raHours = sequence?.optDoubleOrNull("raHours"),
                    decDegrees = sequence?.optDoubleOrNull("decDegrees"),
                    exposureSeconds = sequence?.optDoubleOrNull("exposureSeconds"),
                    gain = sequence?.optIntOrNull("gain"),
                    count = sequence?.optIntOrNull("count"),
                    rows = sequenceRows,
                    positionAngleDeg = sequence?.optDouble("positionAngleDeg", 0.0) ?: 0.0,
                    coolToC = sequence?.optDoubleOrNull("coolToC"),
                    slewBefore = sequence?.optBoolean("slewBefore", false) ?: false,
                    centerBefore = sequence?.optBoolean("centerBefore", false) ?: false,
                    centerPolicy = centerPolicy,
                    guideBefore = sequence?.optBoolean("guideBefore", false) ?: false,
                    autofocusBefore = sequence?.optBoolean("autofocusBefore", false) ?: false,
                    rotateBefore = sequence?.optBoolean("rotateBefore", false) ?: false,
                    ditherEvery = sequence?.optIntOrNull("ditherEvery"),
                    ditherPixels = sequence?.optDouble("ditherPixels", 3.0) ?: 3.0,
                    altitudeEndDeg = sequence?.optDoubleOrNull("altitudeEndDeg"),
                    endStopGuide = sequence?.optBoolean("endStopGuide", false) ?: false,
                    endWarm = sequence?.optBoolean("endWarm", false) ?: false,
                    endStopTracking = sequence?.optBoolean("endStopTracking", false) ?: false,
                    endGoHome = sequence?.optBoolean("endGoHome", false) ?: false,
                    endCloseCover = sequence?.optBoolean("endCloseCover", false) ?: false,
                    respectSiteHorizon = sequence?.optBoolean("respectSiteHorizon", false) ?: false,
                    targets = sequenceTargets,
                    templates = sequence?.optJSONArray("templates").strings(),
                    setTemplates = sequence?.optJSONArray("setTemplates").strings(),
                    savedTargets = sequence?.optJSONArray("savedTargets").strings()
                ),
                stack = RemoteStackTelemetry(
                    phase = stack?.optString("phase")?.takeIf(String::isNotBlank) ?: "empty",
                    target = stack?.optString("target")?.takeIf(String::isNotBlank)?.uppercase() ?: "DEEP_SKY",
                    received = stack?.optLong("received", 0) ?: 0,
                    accepted = stack?.optLong("accepted", 0) ?: 0,
                    rejected = stack?.optLong("rejected", 0) ?: 0,
                    dropped = stack?.optLong("dropped", 0) ?: 0,
                    exposureSeconds = stack?.optDouble("exposureSeconds", 0.0) ?: 0.0,
                    stars = stack?.optInt("stars", 0) ?: 0,
                    rmsPixels = stack?.optDouble("rmsPixels", 0.0) ?: 0.0,
                    rotationDegrees = stack?.optDouble("rotationDegrees", 0.0) ?: 0.0,
                    processingMs = stack?.optDouble("processingMs", 0.0) ?: 0.0,
                    reason = stack?.optString("reason").orEmpty()
                ),
                accessories = parseAccessories(accessories),
                capture = RemoteCaptureTelemetry(
                    targetName = capture?.optString("targetName")?.takeIf(String::isNotBlank),
                    calibration = capture?.optString("calibration")?.takeIf(String::isNotBlank),
                    captureFormat = capture?.optString("captureFormat")?.takeIf(String::isNotBlank) ?: "JPG",
                    recordFormat = capture?.optString("recordFormat")?.takeIf(String::isNotBlank) ?: "MP4"
                ),
                recording = parseRecording(recording),
                autofocus = parseAutofocus(autofocus),
                planetTracking = parsePlanetTracking(planetTracking),
                solveCapture = parseSolveCapture(solveCapture),
                power = RemotePowerTelemetry(
                    batteryPercent = power?.optIntOrNull("batteryPercent"),
                    externalPower = power?.optBoolean("externalPower", false) ?: false,
                    batteryOptimized = power?.optBoolean("batteryOptimized", false) ?: false,
                    thermalStatus = power?.optInt("thermalStatus", 0) ?: 0,
                    imageFps = power?.optDouble("imageFps", 0.0) ?: 0.0
                ),
                frames = RemoteFramesTelemetry(
                    main = frames?.optLong("main", 0) ?: 0,
                    stack = frames?.optLong("stack", 0) ?: 0,
                    guide = frames?.optLong("guide", 0) ?: 0,
                    preferred = frames?.optString("preferred", "main")?.takeIf(String::isNotBlank) ?: "main"
                ),
                devices = RemoteDevicesTelemetry(
                    mainCameras = devices?.optJSONArray("mainCameras").objects().mapNotNull { camera ->
                        val serial = camera.optString("serialNumber").takeIf(String::isNotBlank)
                            ?: return@mapNotNull null
                        RemoteCameraDeviceTelemetry(
                            index = camera.optInt("index", 0),
                            name = camera.optString("name").takeIf(String::isNotBlank) ?: serial,
                            serialNumber = serial,
                            brand = camera.optString("brand").takeIf(String::isNotBlank) ?: "TOUPCAM"
                        )
                    },
                    guideCameras = devices?.optJSONArray("guideCameras").objects().mapNotNull { camera ->
                        val serial = camera.optString("serialNumber").takeIf(String::isNotBlank)
                            ?: return@mapNotNull null
                        RemoteCameraDeviceTelemetry(
                            index = camera.optInt("index", 0),
                            name = camera.optString("name").takeIf(String::isNotBlank) ?: serial,
                            serialNumber = serial,
                            brand = camera.optString("brand").takeIf(String::isNotBlank) ?: "TOUPCAM"
                        )
                    },
                    accessories = devices?.optJSONArray("accessories").objects().mapNotNull { accessory ->
                        val type = accessory.optString("type").takeIf(String::isNotBlank)
                            ?: return@mapNotNull null
                        val name = accessory.optString("name").takeIf(String::isNotBlank)
                            ?: return@mapNotNull null
                        val roles = accessory.optJSONArray("serialRoles")?.let { array -> array.strings() }
                        RemoteAccessoryDeviceTelemetry(
                            name = name,
                            type = type,
                            usbDeviceId = accessory.optInt("usbDeviceId", 0),
                            serialRoles = if (accessory.isNull("serialRoles")) null else roles,
                            probing = accessory.optBoolean("probing", false)
                        )
                    }
                ),
                statusMessage = root.optString("statusMessage").takeIf(String::isNotBlank)
            )
        }

        private fun request(
            url: URL,
            cookie: String?,
            accept: String,
            credential: String? = null,
            instanceId: String? = null
        ): ClientHttpResponse {
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 4_000
            connection.readTimeout = 6_000
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("Connection", "close")
            cookie?.let { connection.setRequestProperty("Cookie", it) }
            instanceId?.let { connection.setRequestProperty("X-Indigo-Instance", it) }
            credential?.takeIf(String::isNotBlank)?.let {
                connection.setRequestProperty("X-Indigo-Control", it)
            }
            return try {
                val code = connection.responseCode
                val headers = connection.headerFields.entries
                    .mapNotNull { (name, values) -> name?.lowercase()?.let { it to values.firstOrNull() } }
                    .toMap()
                val stream = if (code in 200..399) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                ClientHttpResponse(code, headers, body)
            } finally {
                connection.disconnect()
            }
        }

        private fun messageFromJson(body: String): String = runCatching {
            JSONObject(body).optString("message")
        }.getOrDefault("")

        private fun urlEncode(value: String): String =
            URLEncoder.encode(value, Charsets.UTF_8.name())

        private val DOWNLOAD_ID_PATTERN = Regex("[A-Za-z0-9_-]{1,80}")
        private const val MAX_DOWNLOAD_BYTES = 2L * 1024L * 1024L * 1024L
    }
}

internal data class ClientHttpResponse(
    val code: Int,
    val headers: Map<String, String?>,
    val body: String
)

internal data class RemoteControlHttpResponse(
    val statusCode: Int,
    val ok: Boolean,
    val message: String,
    val credential: String?,
    val control: JSONObject?
)

internal class RemoteClientHttpException(
    val statusCode: Int,
    message: String,
    val requiresNewSession: Boolean
) : IllegalStateException(message)

class RemoteMediaImportException(
    val reason: ExternalMediaImportError,
    message: String
) : IllegalStateException(message)

private fun org.json.JSONArray?.strings(): List<String> {
    if (this == null) return emptyList()
    return buildList {
        for (index in 0 until length()) {
            optString(index).takeIf(String::isNotBlank)?.let(::add)
        }
    }
}

private fun org.json.JSONArray?.numbers(): List<Double> {
    if (this == null) return emptyList()
    return buildList {
        for (index in 0 until length()) {
            val value = optDouble(index, Double.NaN)
            if (value.isFinite()) add(value)
        }
    }
}

private fun org.json.JSONArray?.objects(): List<JSONObject> {
    if (this == null) return emptyList()
    return buildList {
        for (index in 0 until length()) {
            optJSONObject(index)?.let(::add)
        }
    }
}

private fun org.json.JSONArray?.arrays(): List<org.json.JSONArray> {
    if (this == null) return emptyList()
    return buildList {
        for (index in 0 until length()) {
            optJSONArray(index)?.let(::add)
        }
    }
}

private fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) optDouble(key, Double.NaN).takeIf { it.isFinite() } else null

private fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key) else null

private fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE } else null

private fun JSONObject.optLongOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE } else null

private fun JSONObject.optBooleanOrNull(key: String): Boolean? =
    if (has(key) && !isNull(key)) optBoolean(key) else null

private fun org.json.JSONArray?.booleans(): List<Boolean> {
    if (this == null) return emptyList()
    return buildList {
        for (index in 0 until length()) add(optBoolean(index, false))
    }
}

private fun parseGainCapability(g: JSONObject?): RemoteGainCapabilityState? {
    g ?: return null
    return RemoteGainCapabilityState(
        kind = g.optString("kind").takeIf(String::isNotBlank),
        label = g.optString("label").takeIf(String::isNotBlank) ?: "Gain",
        unit = g.optString("unit").takeIf(String::isNotBlank),
        min = g.optDouble("min", 0.0).toFloat(),
        max = g.optDouble("max", 0.0).toFloat(),
        step = g.optDouble("step", 1.0).toFloat(),
        defaultValue = g.optDouble("defaultValue", 0.0).toFloat(),
        allowedValues = g.optJSONArray("allowedValues").numbers().map(Double::toFloat),
        decimalPlaces = g.optInt("decimalPlaces", 0),
        continuous = g.optBoolean("continuous", false),
        writable = g.optBoolean("writable", true)
    )
}

private fun parseRecording(obj: JSONObject?): RemoteRecordingTelemetry {
    if (obj == null) return RemoteRecordingTelemetry()
    return RemoteRecordingTelemetry(
        active = obj.optBoolean("active", false),
        finalizing = obj.optBoolean("finalizing", false),
        format = obj.optString("format").takeIf(String::isNotBlank)?.uppercase(),
        limitType = obj.optString("limitType").takeIf(String::isNotBlank)?.uppercase() ?: "NONE",
        limitValue = obj.optInt("limitValue", 0).coerceAtLeast(0),
        frameCount = obj.optInt("frameCount", 0).coerceAtLeast(0),
        durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
        bytes = obj.optLong("bytes", 0L).coerceAtLeast(0L)
    )
}

private fun parseSolveCapture(obj: JSONObject?): RemoteSolveCaptureTelemetry {
    if (obj == null) return RemoteSolveCaptureTelemetry()
    return RemoteSolveCaptureTelemetry(
        sequence = obj.optLong("sequence", 0L).coerceAtLeast(0L),
        status = obj.optString("status").takeIf(String::isNotBlank)?.uppercase() ?: "IDLE",
        message = obj.optString("message").takeIf(String::isNotBlank),
        fileId = obj.optString("fileId").takeIf(String::isNotBlank),
        name = obj.optString("name").takeIf(String::isNotBlank),
        kind = obj.optString("kind").takeIf(String::isNotBlank) ?: "FITS",
        size = obj.optLong("size", 0L).coerceAtLeast(0L),
        modifiedMs = obj.optLong("modifiedMs", 0L).coerceAtLeast(0L)
    )
}

private fun parseSolarScan(obj: JSONObject?): RemoteSolarScanTelemetry {
    if (obj == null) return RemoteSolarScanTelemetry()
    return RemoteSolarScanTelemetry(
        hardwareActive = obj.optBoolean("hardwareActive", false),
        manualTrialPreparing = obj.optBoolean("manualTrialPreparing", false),
        manualTrialRecording = obj.optBoolean("manualTrialRecording", false),
        trialMoving = obj.optBoolean("trialMoving", false),
        mountTesting = obj.optBoolean("mountTesting", false),
        busy = obj.optBoolean("busy", false),
        phase = obj.optString("phase").takeIf(String::isNotBlank)?.uppercase() ?: "IDLE",
        progress = obj.optDouble("progress", 0.0).toFloat().coerceIn(0f, 1f),
        currentLeg = obj.optInt("currentLeg", 0).coerceAtLeast(0),
        totalLegs = obj.optInt("totalLegs", 0).coerceAtLeast(0),
        completedLegs = obj.optInt("completedLegs", 0).coerceAtLeast(0),
        currentDirection = obj.optStringOrNull("currentDirection")?.uppercase(),
        appTimedSweep = obj.optBoolean("appTimedSweep", false),
        slitMode = obj.optString("slitMode").takeIf(String::isNotBlank)?.uppercase() ?: "OFF",
        slitTrackingJson = obj.optJSONObject("slitTracking")?.toString(),
        slitHistoryJson = obj.optJSONArray("slitHistory")?.toString(),
        message = obj.optStringOrNull("message")?.takeIf(String::isNotBlank),
        lastManualTrialFileId = obj.optStringOrNull("lastManualTrialFileId")?.takeIf(String::isNotBlank),
        lastManualTrialName = obj.optStringOrNull("lastManualTrialName")?.takeIf(String::isNotBlank),
        lastManualTrialSize = obj.optLong("lastManualTrialSize", 0L).coerceAtLeast(0L),
        lastManualTrialModifiedMs = obj.optLong("lastManualTrialModifiedMs", 0L).coerceAtLeast(0L),
        trials = obj.optJSONArray("trials").objects().map { trial ->
            RemoteSolarTrialTelemetry(
                direction = trial.optString("direction").takeIf(String::isNotBlank)?.uppercase() ?: "WEST",
                motionMs = trial.optLong("motionMs", 0L).coerceAtLeast(0L),
                leftMargin = trial.optInt("leftMargin", 0),
                rightMargin = trial.optInt("rightMargin", 0),
                weakFrames = trial.optInt("weakFrames", 0).coerceAtLeast(0),
                sweepControl = trial.optString("sweepControl").takeIf(String::isNotBlank)?.uppercase() ?: "APP"
            )
        },
        paired = obj.optBoolean("paired", false),
        appTimedRepeat = obj.optBoolean("appTimedRepeat", false),
        slitModeBlocksRepeat = obj.optBoolean("slitModeBlocksRepeat", false),
        returnExceedsTime = obj.optBoolean("returnExceedsTime", false),
        pairOffsetWestArcsec = obj.optDoubleOrNull("pairOffsetWestArcsec"),
        pairOffsetNorthArcsec = obj.optDoubleOrNull("pairOffsetNorthArcsec"),
        weakFrames = obj.optInt("weakFrames", 0).coerceAtLeast(0),
        hasRequiredDispersion = obj.optBoolean("hasRequiredDispersion", false),
        hasRuns = obj.optBoolean("hasRuns", false),
        lastReconstruction = obj.optJSONObject("lastReconstruction")?.let { record ->
            RemoteSolarReconstructionTelemetry(
                id = record.optString("id"),
                title = record.optString("title"),
                completedAtUtc = record.optStringOrNull("completedAtUtc"),
                files = record.optJSONArray("files").objects().map { file ->
                    RemoteSolarReconstructionFileTelemetry(
                        fileId = file.optString("fileId"),
                        name = file.optString("name"),
                        product = file.optString("product"),
                        scope = file.optString("scope").takeIf(String::isNotBlank) ?: "captures",
                        kind = file.optString("kind").uppercase(),
                        size = file.optLong("size", 0L).coerceAtLeast(0L),
                        modifiedMs = file.optLong("modifiedMs", 0L).coerceAtLeast(0L)
                    )
                }
            )
        }
    )
}

private fun parsePolarSolve(obj: JSONObject?): RemotePolarSolveTelemetry {
    if (obj == null) return RemotePolarSolveTelemetry()
    val wcsHeader = obj.optJSONObject("wcsHeader")?.let { header ->
        buildMap {
            header.keys().forEach { key ->
                val value = header.optString(key)
                if (value.isNotBlank()) put(key, value)
            }
        }
    }.orEmpty()
    return RemotePolarSolveTelemetry(
        sequence = obj.optLong("sequence", 0L).coerceAtLeast(0L),
        status = obj.optString("status").takeIf(String::isNotBlank)?.uppercase() ?: "IDLE",
        message = obj.optStringOrNull("message")?.takeIf(String::isNotBlank),
        raDeg = obj.optDoubleOrNull("raDeg"),
        decDeg = obj.optDoubleOrNull("decDeg"),
        raHms = obj.optStringOrNull("raHms")?.takeIf(String::isNotBlank),
        decDms = obj.optStringOrNull("decDms")?.takeIf(String::isNotBlank),
        fovWidthDeg = obj.optDoubleOrNull("fovWidthDeg"),
        fovHeightDeg = obj.optDoubleOrNull("fovHeightDeg"),
        rotationDeg = obj.optDoubleOrNull("rotationDeg"),
        arcsecPerPixel = obj.optDoubleOrNull("arcsecPerPixel"),
        elapsedMs = obj.optLong("elapsedMs", 0L).coerceAtLeast(0L),
        matchedStars = obj.optInt("matchedStars", 0).coerceAtLeast(0),
        rmsResidualDeg = obj.optDoubleOrNull("rmsResidualDeg"),
        confidence = obj.optDoubleOrNull("confidence"),
        capturedAtUtcMs = obj.optLongOrNull("capturedAtUtcMs"),
        imageWidth = obj.optInt("imageWidth", 0).coerceAtLeast(0),
        imageHeight = obj.optInt("imageHeight", 0).coerceAtLeast(0),
        previewWidth = obj.optInt("previewWidth", 0).coerceAtLeast(0),
        previewHeight = obj.optInt("previewHeight", 0).coerceAtLeast(0),
        wcsHeader = wcsHeader,
        previewFileId = obj.optStringOrNull("previewFileId")?.takeIf(String::isNotBlank),
        previewName = obj.optStringOrNull("previewName")?.takeIf(String::isNotBlank),
        previewSize = obj.optLong("previewSize", 0L).coerceAtLeast(0L),
        previewModifiedMs = obj.optLong("previewModifiedMs", 0L).coerceAtLeast(0L),
        log = obj.optString("log").take(64_000)
    )
}

private fun parsePlateSolve(obj: JSONObject?): RemotePlateSolveTelemetry {
    if (obj == null) return RemotePlateSolveTelemetry()
    val wcsHeader = obj.optJSONObject("wcsHeader")?.let { header ->
        buildMap {
            header.keys().forEach { key ->
                val value = header.optString(key)
                if (value.isNotBlank()) put(key, value)
            }
        }
    }.orEmpty()
    val auxiliaryCamera = obj.optStringOrNull("auxiliaryCamera")
    val hints = obj.optJSONObject(if (auxiliaryCamera == null) "hints" else "auxiliaryHints")?.let { value ->
        RemoteSolveHintsTelemetry(
            width = value.optInt("width", 0).coerceAtLeast(0),
            height = value.optInt("height", 0).coerceAtLeast(0),
            pixelSizeUm = value.optDoubleOrNull("pixelSizeUm"),
            focalLengthMm = value.optDoubleOrNull("focalLengthMm"),
            binning = value.optInt("binning", 1).coerceAtLeast(1),
            fovHeightDeg = value.optDoubleOrNull("fovHeightDeg"),
            instrumentName = value.optStringOrNull("instrumentName")?.takeIf(String::isNotBlank),
            exposureStartedAt = value.optStringOrNull("exposureStartedAt")?.takeIf(String::isNotBlank)
        )
    } ?: RemoteSolveHintsTelemetry()
    return RemotePlateSolveTelemetry(
        auxiliaryCamera = auxiliaryCamera,
        primaryEstimate = obj.optJSONObject("primaryEstimate")?.let { parsePrimaryEstimate(it.toString()) },
        pushSample = obj.optJSONObject("pushSample")?.let { parseAuxiliaryPush(it.toString()) },
        sequence = obj.optLong("sequence", 0L).coerceAtLeast(0L),
        status = obj.optString("status").takeIf(String::isNotBlank)?.uppercase() ?: "IDLE",
        message = obj.optStringOrNull("message")?.takeIf(String::isNotBlank),
        raDeg = obj.optDoubleOrNull("raDeg"),
        decDeg = obj.optDoubleOrNull("decDeg"),
        raHms = obj.optStringOrNull("raHms")?.takeIf(String::isNotBlank),
        decDms = obj.optStringOrNull("decDms")?.takeIf(String::isNotBlank),
        fovWidthDeg = obj.optDoubleOrNull("fovWidthDeg"),
        fovHeightDeg = obj.optDoubleOrNull("fovHeightDeg"),
        rotationDeg = obj.optDoubleOrNull("rotationDeg"),
        arcsecPerPixel = obj.optDoubleOrNull("arcsecPerPixel"),
        elapsedMs = obj.optLong("elapsedMs", 0L).coerceAtLeast(0L),
        matchedStars = obj.optInt("matchedStars", 0).coerceAtLeast(0),
        rmsResidualDeg = obj.optDoubleOrNull("rmsResidualDeg"),
        confidence = obj.optDoubleOrNull("confidence"),
        measuredFocalLengthMm = obj.optDoubleOrNull("measuredFocalLengthMm"),
        imageWidth = obj.optInt("imageWidth", 0).coerceAtLeast(0),
        imageHeight = obj.optInt("imageHeight", 0).coerceAtLeast(0),
        wcsHeader = wcsHeader,
        hints = hints,
        log = obj.optString("log").take(64_000)
    )
}

private fun parseAutofocusMeasurement(obj: JSONObject?): RemoteAutofocusMeasurementTelemetry? =
    obj?.let {
        RemoteAutofocusMeasurementTelemetry(
            hfr = it.optDouble("hfr", 0.0),
            uncertainty = it.optDouble("uncertainty", 0.0),
            stars = it.optInt("stars", 0)
        )
    }

private fun parseAutofocus(obj: JSONObject?): RemoteAutofocusTelemetry {
    if (obj == null) return RemoteAutofocusTelemetry()
    return RemoteAutofocusTelemetry(
        phase = obj.optString("phase").takeIf(String::isNotBlank)?.uppercase() ?: "IDLE",
        samples = obj.optJSONArray("samples").objects().map { sample ->
            RemoteAutofocusSampleTelemetry(
                position = sample.optInt("position", 0),
                hfr = sample.optDouble("hfr", 0.0),
                uncertainty = sample.optDouble("uncertainty", 0.0),
                stars = sample.optInt("stars", 0)
            )
        },
        baseline = parseAutofocusMeasurement(obj.optJSONObject("baseline")),
        fit = obj.optJSONObject("fit")?.let { fit ->
            RemoteAutofocusFitTelemetry(
                center = fit.optDouble("center", 0.0),
                scale = fit.optDouble("scale", 0.0),
                a = fit.optDouble("a", 0.0),
                b = fit.optDouble("b", 0.0),
                c = fit.optDouble("c", 0.0),
                model = fit.optString("model", "quadratic").ifBlank { "quadratic" },
                rSquared = fit.optDouble("rSquared", 1.0),
                rejectedPositions = fit.optJSONArray("rejectedPositions")?.let { arr ->
                    List(arr.length()) { index -> arr.optInt(index) }
                } ?: emptyList()
            )
        },
        target = obj.optIntOrNull("target"),
        validation = parseAutofocusMeasurement(obj.optJSONObject("validation")),
        sampledPositions = obj.optInt("sampledPositions", 0).coerceAtLeast(0),
        plannedPositions = obj.optInt("plannedPositions", 0).coerceAtLeast(0),
        positionRestored = obj.optBoolean("positionRestored", false),
        issue = obj.optString("issue").takeIf(String::isNotBlank)?.uppercase(),
        detail = obj.optString("detail").takeIf(String::isNotBlank)
    )
}

private fun parsePlanetTracking(obj: JSONObject?): RemotePlanetTrackingTelemetry {
    if (obj == null) return RemotePlanetTrackingTelemetry()
    val diagnostics = obj.optJSONObject("diagnostics")
    val target = obj.optJSONObject("target")
    val crop = obj.optJSONObject("crop")
    return RemotePlanetTrackingTelemetry(
        mode = obj.optString("mode").takeIf(String::isNotBlank)?.uppercase() ?: "OFF",
        fraction = obj.optDouble("fraction", 0.5).coerceIn(1.0 / 3.0, 1.0),
        phase = obj.optString("phase").takeIf(String::isNotBlank)?.uppercase() ?: "OFF",
        width = obj.optInt("width", 0).coerceAtLeast(0),
        height = obj.optInt("height", 0).coerceAtLeast(0),
        target = target?.let {
            RemotePlanetObservationTelemetry(
                x = it.optDouble("x", 0.0),
                y = it.optDouble("y", 0.0),
                radius = it.optDouble("radius", 0.0),
                halfWidth = it.optDouble("halfWidth", it.optDouble("radius", 0.0)),
                halfHeight = it.optDouble("halfHeight", it.optDouble("radius", 0.0))
            )
        },
        crop = crop?.let {
            RemoteRoiTelemetry(
                x = it.optInt("x", 0),
                y = it.optInt("y", 0),
                width = it.optInt("width", 1).coerceAtLeast(1),
                height = it.optInt("height", 1).coerceAtLeast(1)
            )
        },
        detail = obj.optString("detail").orEmpty(),
        diagnostics = RemotePlanetDiagnosticsTelemetry(
            axis = diagnostics?.optString("axis")?.takeIf(String::isNotBlank)?.uppercase(),
            step = diagnostics?.optInt("step", 0)?.coerceAtLeast(0) ?: 0,
            destination = diagnostics?.optJSONObject("destination")?.let {
                RemotePlanetPointTelemetry(
                    x = it.optDouble("x", 0.0),
                    y = it.optDouble("y", 0.0)
                )
            },
            corrections = diagnostics?.optInt("corrections", 0)?.coerceAtLeast(0) ?: 0,
            beforePx = diagnostics?.optDoubleOrNull("beforePx"),
            afterPx = diagnostics?.optDoubleOrNull("afterPx")
        ),
        detectionIntervalMs = obj.optInt("detectionIntervalMs", 200).coerceIn(100, 500),
        outputBin = obj.optInt("outputBin", 1).coerceAtLeast(1),
        hasFreshMountTarget = obj.optBoolean("hasFreshMountTarget", false),
        mountAvailable = obj.optBoolean("mountAvailable", false)
    )
}

private fun parseGuideStar(obj: JSONObject?): RemoteGuideStarTelemetry? {
    obj ?: return null
    if (!obj.has("x") || !obj.has("y")) return null
    return RemoteGuideStarTelemetry(
        x = obj.optDouble("x", 0.0).toFloat(),
        y = obj.optDouble("y", 0.0).toFloat(),
        snr = obj.optDouble("snr", 0.0).toFloat(),
        radiusPx = obj.optDoubleOrNull("radiusPx")?.toFloat(),
        saturated = obj.optBoolean("saturated", false)
    )
}

private fun parseGuideStars(array: org.json.JSONArray?): List<RemoteGuideStarTelemetry> =
    array.objects().mapNotNull(::parseGuideStar)

private fun parseGuideCalibration(obj: JSONObject?): RemoteGuideCalibrationTelemetry? {
    obj ?: return null
    return RemoteGuideCalibrationTelemetry(
        eastXPerMs = obj.optDouble("eastXPerMs", 0.0).toFloat(),
        eastYPerMs = obj.optDouble("eastYPerMs", 0.0).toFloat(),
        northXPerMs = obj.optDouble("northXPerMs", 0.0).toFloat(),
        northYPerMs = obj.optDouble("northYPerMs", 0.0).toFloat(),
        pulseMs = obj.optInt("pulseMs", 0),
        eastSteps = obj.optInt("eastSteps", 0),
        northSteps = obj.optInt("northSteps", 0),
        eastTravelPx = obj.optDouble("eastTravelPx", 0.0).toFloat(),
        northTravelPx = obj.optDouble("northTravelPx", 0.0).toFloat(),
        raBacklashMs = obj.optInt("raBacklashMs", 0),
        decBacklashMs = obj.optInt("decBacklashMs", 0),
        fitResidualPx = obj.optDouble("fitResidualPx", 0.0).toFloat(),
        raReturnResidualPx = obj.optDouble("raReturnResidualPx", 0.0).toFloat(),
        decReturnResidualPx = obj.optDouble("decReturnResidualPx", 0.0).toFloat(),
        eastRatePxPerSec = obj.optDouble("eastRatePxPerSec", 0.0).toFloat(),
        northRatePxPerSec = obj.optDouble("northRatePxPerSec", 0.0).toFloat(),
        advisories = obj.optJSONArray("advisories").strings()
    )
}

private fun parsePrecisionGoto(obj: JSONObject?): RemotePrecisionGotoTelemetry {
    if (obj == null) return RemotePrecisionGotoTelemetry()
    return RemotePrecisionGotoTelemetry(
        phase = obj.optString("phase").takeIf(String::isNotBlank)?.uppercase() ?: "IDLE",
        targetName = obj.optString("targetName").orEmpty(),
        iteration = obj.optInt("iteration", 0).coerceAtLeast(0),
        maxIterations = obj.optInt("maxIterations", 5).coerceAtLeast(1),
        errorArcmin = obj.optDoubleOrNull("errorArcmin"),
        solvedRaHours = obj.optDoubleOrNull("solvedRaHours"),
        solvedDecDeg = obj.optDoubleOrNull("solvedDecDeg"),
        message = obj.optString("message").orEmpty()
    )
}

private fun parseCameraDefaults(obj: JSONObject?): RemoteCameraDefaultsTelemetry? {
    obj ?: return null
    return RemoteCameraDefaultsTelemetry(
        readoutMode = obj.optStringOrNull("readoutMode")?.takeIf(String::isNotBlank),
        nativeReadoutModeId = obj.optStringOrNull("nativeReadoutModeId")?.takeIf(String::isNotBlank),
        gain = obj.optDoubleOrNull("gain")?.toFloat(),
        offset = obj.optDoubleOrNull("offset")?.toFloat(),
        pixelFormat = obj.optStringOrNull("pixelFormat")?.takeIf(String::isNotBlank),
        includeOverscan = obj.optBoolean("includeOverscan", false)
    )
}

private fun parseFocuserDefaults(obj: JSONObject?): RemoteFocuserDefaultsTelemetry? {
    obj ?: return null
    return RemoteFocuserDefaultsTelemetry(
        fineStep = obj.optInt("fineStep", 10).coerceAtLeast(1),
        coarseStep = obj.optInt("coarseStep", 50).coerceAtLeast(1),
        maxStep = obj.optIntOrNull("maxStep")?.coerceAtLeast(1),
        direction = obj.optInt("direction", 0).coerceIn(0, 1),
        backlashSteps = obj.optInt("backlashSteps", 0).coerceAtLeast(0),
        backlashDirection = obj.optInt("backlashDirection", 0).coerceIn(0, 1)
    )
}

private fun parseCoverDefaults(obj: JSONObject?): RemoteCoverDefaultsTelemetry? {
    obj ?: return null
    return RemoteCoverDefaultsTelemetry(
        openAngle = obj.optInt("openAngle", 180).coerceIn(0, 360),
        closedAngle = obj.optInt("closedAngle", 0).coerceIn(0, 360),
        workingAngle = obj.optInt("workingAngle", 180).coerceIn(0, 360),
        brightness = obj.optIntOrNull("brightness")?.coerceAtLeast(0)
    )
}

private fun parseGuideFilterParameters(obj: JSONObject?): RemoteGuideFilterParametersTelemetry {
    if (obj == null) return RemoteGuideFilterParametersTelemetry()
    return RemoteGuideFilterParametersTelemetry(
        hysteresis = obj.optDouble("hysteresis", 0.1).coerceIn(0.0, 0.99),
        slopeWeight = obj.optDouble("slopeWeight", 5.0).coerceIn(0.0, 20.0),
        fastSwitch = obj.optBoolean("fastSwitch", true),
        predictionGain = obj.optDouble("predictionGain", 0.5).coerceIn(0.0, 1.0),
        periodSeconds = obj.optDouble("periodSeconds", 200.0).coerceIn(10.0, 2000.0),
        estimatePeriod = obj.optBoolean("estimatePeriod", true),
        exposureFactor = obj.optDouble("exposureFactor", 2.0).coerceIn(1.0,20.0)
    )
}

private fun parseGuideGeometry(obj: JSONObject?): RemoteGuideGeometryTelemetry? {
    obj ?: return null
    val pixelSize = obj.optDoubleOrNull("pixelSizeUm")?.toFloat() ?: return null
    val width = obj.optInt("widthPx", 0)
    val height = obj.optInt("heightPx", 0)
    if (!pixelSize.isFinite() || pixelSize <= 0f || width <= 0 || height <= 0) return null
    return RemoteGuideGeometryTelemetry(
        pixelSizeUm = pixelSize,
        widthPx = width,
        heightPx = height,
        binning = obj.optInt("binning", 1).coerceAtLeast(1),
        deviceId = obj.optString("deviceId").orEmpty(),
        axisPixelX = obj.optDoubleOrNull("axisPixelX"),
        axisPixelY = obj.optDoubleOrNull("axisPixelY"),
        axisKnown = obj.optBoolean("axisKnown", false)
    )
}

private fun parsePowerOutput(obj: JSONObject): RemotePowerOutputTelemetry =
    RemotePowerOutputTelemetry(
        kind = obj.optString("kind").ifBlank { "DC" },
        index = obj.optInt("index", 0),
        commandAddress = obj.optInt("commandAddress", 0)
    )

private fun parsePowerOutputOrNull(value: Any?): RemotePowerOutputTelemetry? =
    (value as? JSONObject)?.let(::parsePowerOutput)

private fun parsePowerBox(obj: JSONObject?): RemotePowerBoxTelemetry {
    if (obj == null) return RemotePowerBoxTelemetry()
    val capsObj = obj.optJSONObject("capabilities")
    val telemetryObj = obj.optJSONObject("telemetry")
    val namesObj = obj.optJSONObject("interfaceNames")
    val names = if (namesObj == null) emptyMap() else buildMap {
        val keys = namesObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = namesObj.optString(key)
            if (value.isNotBlank()) put(key, value)
        }
    }
    return RemotePowerBoxTelemetry(
        connected = obj.optBoolean("connected", false),
        capabilities = capsObj?.let { c ->
            RemotePowerBoxCapabilitiesTelemetry(
                identity = c.optString("identity"),
                firmware = c.optInt("firmware", 0),
                dcOutputs = c.optJSONArray("dcOutputs").objects().map(::parsePowerOutput),
                usbMasterOutput = parsePowerOutputOrNull(c.opt("usbMasterOutput")),
                usbOutputs = c.optJSONArray("usbOutputs").objects().map(::parsePowerOutput),
                dewHeaters = c.optJSONArray("dewHeaters").objects().map { heater ->
                    RemoteDewHeaterCapabilityTelemetry(
                        index = heater.optInt("index", 0),
                        commandAddress = heater.optInt("commandAddress", 0),
                        supportedModes = heater.optJSONArray("supportedModes").strings(),
                        supportsEnabledSwitch = heater.optBoolean("supportsEnabledSwitch", true),
                        manualOutputMaximum = heater.optInt("manualOutputMaximum", 100)
                    )
                },
                hasAmbientSensor = c.optBoolean("hasAmbientSensor", false),
                hasDeviceTemperatureSensor = c.optBoolean("hasDeviceTemperatureSensor", false),
                canControlOutputs = c.optBoolean("canControlOutputs", false)
            )
        },
        telemetry = telemetryObj?.let { t ->
            RemotePowerBoxTelemetryState(
                statusFormat = t.optString("statusFormat").takeIf(String::isNotBlank) ?: "EXTENDED",
                dcOutputs = t.optJSONArray("dcOutputs").booleans(),
                usbMasterEnabled = t.optBooleanOrNull("usbMasterEnabled"),
                usbOutputs = t.optJSONArray("usbOutputs").booleans(),
                usbControlCount = t.optInt("usbControlCount", 0),
                dewHeaters = t.optJSONArray("dewHeaters").objects().map { heater ->
                    RemoteDewHeaterStateTelemetry(
                        enabled = heater.optBoolean("enabled", false),
                        mode = heater.optString("mode").takeIf(String::isNotBlank),
                        outputValue = heater.optDouble("outputValue", 0.0)
                    )
                },
                ambientSensorAttached = t.optBoolean("ambientSensorAttached", false),
                deviceTemperatureSensorAttached = t.optBoolean("deviceTemperatureSensorAttached", false),
                deviceTemperatureC = t.optDoubleOrNull("deviceTemperatureC"),
                ambientTemperatureC = t.optDoubleOrNull("ambientTemperatureC"),
                humidityPercent = t.optDoubleOrNull("humidityPercent"),
                dewPointC = t.optDoubleOrNull("dewPointC"),
                inputVoltageV = t.optDoubleOrNull("inputVoltageV"),
                outputCurrentA = t.optDoubleOrNull("outputCurrentA"),
                outputPowerW = t.optDoubleOrNull("outputPowerW")
            )
        },
        interfaceNames = names
    )
}

private fun parseAccessories(obj: JSONObject?): RemoteAccessoriesTelemetry {
    val fw = obj?.optJSONObject("filterWheel")
    val cover = obj?.optJSONObject("cover")
    val rotator = obj?.optJSONObject("rotator")
    val powerBox = obj?.optJSONObject("powerBox")
    val environment = obj?.optJSONObject("environment")
    return RemoteAccessoriesTelemetry(
        filterWheel = RemoteFilterWheelTelemetry(
            connected = fw?.optBoolean("connected", false) ?: false,
            name = fw?.optString("name")?.takeIf(String::isNotBlank),
            slotCount = fw?.optInt("slotCount", 0) ?: 0,
            position = fw?.optInt("position", -2) ?: -2,
            slotNames = fw?.optJSONArray("slotNames").strings(),
            moving = fw?.optBoolean("moving", false) ?: false,
            bidirectional = fw?.optBoolean("bidirectional", true) ?: true
        ),
        cover = RemoteCoverTelemetry(
            connected = cover?.optBoolean("connected", false) ?: false,
            deviceInfo = cover?.optString("deviceInfo")?.takeIf(String::isNotBlank),
            coverState = cover?.optString("coverState")?.takeIf(String::isNotBlank) ?: "NOT_PRESENT",
            calibratorState = cover?.optString("calibratorState")?.takeIf(String::isNotBlank) ?: "NOT_PRESENT",
            brightness = cover?.optInt("brightness", 0) ?: 0,
            maxBrightness = cover?.optInt("maxBrightness", 0) ?: 0,
            defaults = parseCoverDefaults(cover?.optJSONObject("defaults"))
        ),
        rotator = RemoteRotatorTelemetry(
            connected = rotator?.optBoolean("connected", false) ?: false,
            deviceInfo = rotator?.optString("deviceInfo")?.takeIf(String::isNotBlank),
            angleDegrees = rotator?.optDouble("angleDegrees", 0.0) ?: 0.0,
            positionSteps = rotator?.optInt("positionSteps", 0) ?: 0,
            moving = rotator?.optBoolean("moving", false) ?: false,
            stepsPerDegree = rotator?.optInt("stepsPerDegree", 0) ?: 0,
            stepsPerDegreeFromBoard = rotator?.optBoolean("stepsPerDegreeFromBoard", false) ?: false,
            supportsStepConfiguration = rotator?.optBoolean("supportsStepConfiguration", false) ?: false,
            reversed = rotator?.optBoolean("reversed", false) ?: false,
            hold = rotator?.optBoolean("hold", false) ?: false,
            supportsHold = rotator?.optBoolean("supportsHold", false) ?: false
        ),
        powerBox = parsePowerBox(powerBox),
        environment = RemoteEnvironmentTelemetry(
            heaterSupported = environment?.optBoolean("heaterSupported", false) ?: false,
            heaterLevel = environment?.optInt("heaterLevel", 0) ?: 0,
            heaterMaxLevel = environment?.optInt("heaterMaxLevel", 0) ?: 0,
            fanSupported = environment?.optBoolean("fanSupported", false) ?: false,
            fanLevel = environment?.optInt("fanLevel", 0) ?: 0,
            fanMaxLevel = environment?.optInt("fanMaxLevel", 0) ?: 0
        )
    )
}
