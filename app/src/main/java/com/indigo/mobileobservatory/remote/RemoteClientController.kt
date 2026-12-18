package com.indigo.mobileobservatory.remote

import android.graphics.BitmapFactory
import com.indigo.mobileobservatory.mount.MountDirection
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Native Android client session bound to one remote Host. This class owns the
 * protocol transport, full Host telemetry, preview frames and command
 * execution. UI layers read the Host state from here instead of creating a
 * second, simplified device state.
 */
class RemoteClientController(
    private val cacheDirectory: File? = null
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

    private val previewLock = Any()
    private var previewJob: Job? = null
    private var pendingPreviewFrames: RemoteFramesTelemetry? = null

    private var fileListJob: Job? = null
    private val downloadMutexLock = Any()
    private val downloadMutexes = mutableMapOf<String, Mutex>()

    private val manualLock = Any()
    private var manualOwnerToken: String? = null
    private var manualRenewJob: Job? = null

    fun connect(controlLink: String) {
        if (closed) return
        connectionJob?.cancel()
        connectionJob = null
        cancelManualLease(notifyHost = false)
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
                if (!isActive) return@launch
                session = opened
                while (isActive) {
                    try {
                        val snapshot = opened.poll()
                        _state.value = snapshot.toClientState(opened.hostAddress)
                        retryDelayMs = 500L
                        schedulePreviewRefresh(opened, snapshot.frames)
                        withTimeoutOrNull(STATE_POLL_INTERVAL_MS) { refreshSignal.receive() }
                    } catch (failure: RemoteClientHttpException) {
                        if (failure.requiresNewSession) throw failure
                        _state.value = _state.value.copy(
                            phase = RemoteClientPhase.RECONNECTING,
                            message = failure.message ?: "Host 暂时不可达，正在重连…"
                        )
                        delay(retryDelayMs)
                        retryDelayMs = min(retryDelayMs * 2L, MAX_RETRY_DELAY_MS)
                    } catch (failure: Throwable) {
                        if (failure is CancellationException) throw failure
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
        connectionJob?.cancel()
        connectionJob = null
        val oldSession = session
        session = null
        if (token != null && oldSession != null) {
            scope.launch { runCatching { oldSession.execute(RemoteCommand.StopManualMove(token)) } }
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

    /**
     * Holds one directional manual-move lease. Renewals run in the controller
     * so a released or disconnected UI cannot keep the mount moving past the
     * Host's 1.5-second lease.
     */
    fun startMountManualMove(direction: MountDirection, durationMs: Int = MANUAL_LEASE_MS) {
        val current = session ?: return
        if (!_state.value.isRemoteActive) return
        if (_state.value.role != RemoteSessionRole.CONTROL) {
            publishCommandFailure(
                RemoteCommand.StartManualMove("", direction, durationMs),
                IllegalStateException("当前为只读会话，请扫描 Host 控制二维码")
            )
            return
        }
        val token = "android-${UUID.randomUUID()}"
        synchronized(manualLock) {
            manualRenewJob?.cancel()
            manualOwnerToken = token
            manualRenewJob = scope.launch {
                val started = runCatching {
                    executeOn(current, RemoteCommand.StartManualMove(token, direction, durationMs), publishFeedback = false)
                }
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

    fun stopMountManualMove() {
        val token = synchronized(manualLock) {
            manualRenewJob?.cancel()
            manualRenewJob = null
            manualOwnerToken.also { manualOwnerToken = null }
        } ?: return
        val current = session ?: return
        scope.launch {
            runCatching { executeOn(current, RemoteCommand.StopManualMove(token), publishFeedback = false) }
        }
    }

    fun stopMountMotion() {
        cancelManualLease(notifyHost = false)
        submit(RemoteCommand.StopMount)
    }

    private suspend fun executeOn(
        current: RemoteClientHttpSession,
        command: RemoteCommand,
        publishFeedback: Boolean
    ): String {
        try {
            val message = withContext(Dispatchers.IO) { current.execute(command) }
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

    private fun clearPreview() {
        synchronized(previewLock) {
            previewJob?.cancel()
            previewJob = null
            pendingPreviewFrames = null
        }
        previewKind = null
        previewSequence = 0L
        guidePreviewSequence = 0L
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
        if (sequence <= 0L) {
            if (_previewFrame.value != null) _previewFrame.value = null
            previewKind = null
            previewSequence = 0L
            return
        }
        if (previewKind == kind && previewSequence == sequence) return
        val response = try {
            opened.fetchFrame(kind)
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
            RemoteFrameResponse.NotModified -> Unit
            is RemoteFrameResponse.Bytes -> {
                val bitmap = runCatching {
                    BitmapFactory.decodeByteArray(response.bytes, 0, response.bytes.size)
                }.getOrNull() ?: return
                _previewFrame.value = RemotePreviewFrame(
                    kind = kind,
                    sequence = sequence,
                    bitmap = bitmap,
                    receivedAtMs = System.currentTimeMillis()
                )
                previewKind = kind
                previewSequence = sequence
            }
        }
    }

    private fun fetchGuidePreview(opened: RemoteClientHttpSession, sequence: Long) {
        if (sequence <= 0L) {
            if (_guideFrame.value != null) _guideFrame.value = null
            guidePreviewSequence = 0L
            return
        }
        if (guidePreviewSequence == sequence) return
        val response = try {
            opened.fetchFrame("guide")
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
            RemoteFrameResponse.NotModified -> Unit
            is RemoteFrameResponse.Bytes -> {
                val bitmap = runCatching {
                    BitmapFactory.decodeByteArray(response.bytes, 0, response.bytes.size)
                }.getOrNull() ?: return
                _guideFrame.value = RemotePreviewFrame(
                    kind = "guide",
                    sequence = sequence,
                    bitmap = bitmap,
                    receivedAtMs = System.currentTimeMillis()
                )
                guidePreviewSequence = sequence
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

    suspend fun downloadFile(entry: RemoteFileEntry): Result<File> {
        val current = session
        if (current == null || !_state.value.isRemoteActive) {
            return Result.failure(IllegalStateException("未连接 Host"))
        }
        return downloadMutex(entry.id).withLock {
            downloadFileLocked(current, entry)
        }
    }

    private suspend fun downloadFileLocked(
        current: RemoteClientHttpSession,
        entry: RemoteFileEntry
    ): Result<File> {
        val target = cacheTarget(entry)
            ?: return failTransfer(entry, "Host 文件路径无效")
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
                    pruneCache(keep = target)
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
        _fileList.value = RemoteFileListState()
        _fileTransfers.value = emptyMap()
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
        val root = cacheDirectory
            ?: File(System.getProperty("java.io.tmpdir") ?: ".", "indigo-remote-media")
        return File(File(root, "host-$hostKey"), "${entry.id}-$safeName")
    }

    private fun pruneCache(keep: File) {
        val root = cacheDirectory
            ?: File(System.getProperty("java.io.tmpdir") ?: ".", "indigo-remote-media")
        if (!root.isDirectory) return
        val rootPath = runCatching { root.canonicalPath + File.separator }.getOrNull() ?: return
        val keepPath = runCatching { keep.canonicalPath }.getOrNull()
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
            if (total <= MAX_CACHE_BYTES) break
            if (file.path == keepPath) continue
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
        is RemoteCommand.SetSequenceDocument -> "sequence.document.set"
        RemoteCommand.PauseSequence -> "sequence.pause"
        RemoteCommand.ResumeSequence -> "sequence.resume"
        RemoteCommand.StopSequence -> "sequence.stop"
        RemoteCommand.SkipSequence -> "sequence.skip"
        RemoteCommand.SkipSequenceToEnd -> "sequence.skipToEnd"
        RemoteCommand.StartLiveStack -> "stack.start"
        RemoteCommand.PauseLiveStack -> "stack.pause"
        is RemoteCommand.SetGuideExposureRunning -> "guide.exposure.setRunning"
        RemoteCommand.StartGuiding -> "guide.start"
        is RemoteCommand.SetGuideRunning -> "guide.running.set"
        RemoteCommand.StartGuideCalibration -> "guide.calibration.start"
        RemoteCommand.ClearGuideCalibration -> "guide.calibration.clear"
        RemoteCommand.AutoSelectGuideStar -> "guide.star.autoSelect"
        is RemoteCommand.SelectGuideStar -> "guide.star.select"
        is RemoteCommand.SetGuideExposure -> "guide.exposure.set"
        is RemoteCommand.SetGuideGain -> "guide.gain.set"
        is RemoteCommand.SetGuidePixelFormat -> "guide.pixelFormat.set"
        is RemoteCommand.SetFilterWheelPosition -> "filterWheel.position.set"
        RemoteCommand.ResetFilterWheel -> "filterWheel.reset"
        is RemoteCommand.SetFilterWheelSlotName -> "filterWheel.slotName.set"
        is RemoteCommand.SetFilterWheelSlotCount -> "filterWheel.slotCount.set"
        is RemoteCommand.SetFilterWheelBidirectional -> "filterWheel.bidirectional.set"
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
        is RemoteCommand.SetPowerBoxDcOutput -> "powerBox.dc.set"
        is RemoteCommand.SetPowerBoxUsbOutput -> "powerBox.usb.set"
        is RemoteCommand.SetPowerBoxUsbMaster -> "powerBox.usbMaster.set"
        is RemoteCommand.SetPowerBoxDewEnabled -> "powerBox.dew.enabled.set"
        is RemoteCommand.SetPowerBoxDewMode -> "powerBox.dew.mode.set"
        is RemoteCommand.SetPowerBoxDewPower -> "powerBox.dew.power.set"
        is RemoteCommand.SetPowerBoxInterfaceNames -> "powerBox.interfaceNames.set"
    }

    internal companion object {
        const val STATE_POLL_INTERVAL_MS = 500L
        const val MAX_RETRY_DELAY_MS = 8_000L
        const val MANUAL_LEASE_MS = 1_200
        const val MANUAL_RENEW_INTERVAL_MS = 400L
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
    val power: RemotePowerTelemetry,
    val frames: RemoteFramesTelemetry,
    val statusMessage: String?
) {
    fun toClientState(hostAddress: String): RemoteClientState = RemoteClientState(
        phase = RemoteClientPhase.CONNECTED,
        hostAddress = hostAddress,
        protocolVersion = protocolVersion,
        minimumClientVersion = minimumClientVersion,
        role = role,
        controlHeld = controlHeld,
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
        power = power,
        frames = frames,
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

    fun poll(): RemoteClientSnapshot {
        val response = request(URL(baseUrl, "api/v1/state"), cookie = cookie, accept = "application/json")
        if (response.code !in 200..299) {
            throw RemoteClientHttpException(
                response.code,
                response.body.takeIf(String::isNotBlank)?.let { messageFromJson(it) }
                    ?: "Host returned HTTP ${response.code}",
                requiresNewSession = response.code == HttpURLConnection.HTTP_UNAUTHORIZED
            )
        }
        return parseState(response.body)
    }

    fun fetchFrame(kind: String): RemoteFrameResponse {
        val connection = URL(baseUrl, "api/v1/frame/$kind.jpg").openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 4_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("Accept", "image/jpeg")
        connection.setRequestProperty("Cookie", cookie)
        connection.setRequestProperty("Connection", "close")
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
            accept = "application/json"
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
                modifiedMs = entry.optLong("modifiedMs", 0L)
            )
        }
        return RemoteFilePage(
            files = files,
            total = root.optInt("total", files.size),
            offset = root.optInt("offset", offset),
            limit = root.optInt("limit", limit)
        )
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

    /**
     * Sends one command with a stable commandId. A transport timeout is retried
     * once with the same id so the Host's idempotency ledger can return the
     * original result without repeating the physical operation.
     */
    fun execute(command: RemoteCommand): String {
        val envelope = RemoteCommandCodec.encode(command)
            .put("commandId", "android-" + UUID.randomUUID().toString())
            .toString()
        var lastFailure: IOException? = null
        repeat(2) { attempt ->
            try {
                val connection = URL(baseUrl, "api/v1/command").openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 4_000
                connection.readTimeout = 8_000
                connection.doOutput = true
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("Cookie", cookie)
                connection.setRequestProperty("Connection", "close")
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
                        parsed?.optString("message")?.takeIf(String::isNotBlank) ?: "命令已执行"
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

        private fun parseState(body: String): RemoteClientSnapshot {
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

            val capabilities = protocol?.optJSONArray("capabilities").strings().toSet()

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
                    writeTime = c.optBoolean("writeTime", false)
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
                    mosaicCenterDecDeg = target.optDoubleOrNull("mosaicCenterDecDeg")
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
                controlHeld = control?.optBoolean("held", false) ?: (role == RemoteSessionRole.CONTROL),
                isController = control?.optBoolean("isController")
                    ?: (role == RemoteSessionRole.CONTROL),
                controlExpiresAt = control?.optString("expiresAt")?.takeIf(String::isNotBlank),
                capabilities = capabilities,
                host = RemoteHostTelemetry(
                    phase = host?.optString("phase")?.takeIf(String::isNotBlank),
                    clients = host?.optInt("clients", 0) ?: 0,
                    useHotspot = host?.optBoolean("useHotspot", false) ?: false,
                    hotspotSsid = host?.optString("hotspotSsid")?.takeIf(String::isNotBlank),
                    addresses = host?.optJSONArray("addresses").strings(),
                    message = host?.optString("message")?.takeIf(String::isNotBlank)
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
                    coolerOn = camera?.optBoolean("coolerOn", false) ?: false,
                    coolingInfo = cooling,
                    targetTempTenths = camera?.optIntOrNull("targetTempTenths"),
                    coolingPowerPct = camera?.optDoubleOrNull("coolingPowerPct")?.toFloat(),
                    rampStatus = camera?.optString("rampStatus")?.takeIf(String::isNotBlank)
                ),
                mount = RemoteMountTelemetry(
                    state = mount?.optString("state")?.takeIf(String::isNotBlank),
                    motion = mount?.optString("motion")?.uppercase()?.takeIf(String::isNotBlank) ?: "IDLE",
                    motionLabel = mount?.optString("motionLabel").orEmpty(),
                    manualDirection = mount?.optString("manualDirection")?.takeIf(String::isNotBlank),
                    focusPosition = mount?.optIntOrNull("focusPosition"),
                    trackingEnabled = mount?.optBooleanOrNull("trackingEnabled"),
                    trackingRate = mount?.optString("trackingRate")?.takeIf(String::isNotBlank),
                    slewRate = mount?.optString("slewRate")?.takeIf(String::isNotBlank),
                    busy = mount?.optBoolean("busy", false) ?: false,
                    raHours = mount?.optDoubleOrNull("raHours"),
                    decDegrees = mount?.optDoubleOrNull("decDegrees"),
                    siteLatitudeDeg = mountSite?.optDoubleOrNull("latitudeDeg"),
                    siteLongitudeDeg = mountSite?.optDoubleOrNull("longitudeDeg"),
                    capabilities = mountCaps
                ),
                focuser = RemoteFocuserTelemetry(
                    connected = focuser?.optBoolean("connected", false) ?: false,
                    position = focuser?.optIntOrNull("position"),
                    moving = focuser?.optBoolean("moving", false) ?: false,
                    temperatureC = focuser?.optDoubleOrNull("temperatureC")?.toFloat(),
                    info = focuserInfo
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
                    locked = sequence?.optBoolean("locked", false) ?: false,
                    requiresSkip = sequence?.optBoolean("requiresSkip", false) ?: false,
                    title = sequence?.optString("title")?.takeIf(String::isNotBlank),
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
                    targets = sequenceTargets
                ),
                stack = RemoteStackTelemetry(
                    phase = stack?.optString("phase")?.takeIf(String::isNotBlank) ?: "empty",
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
                statusMessage = root.optString("statusMessage").takeIf(String::isNotBlank)
            )
        }

        private fun request(url: URL, cookie: String?, accept: String): ClientHttpResponse {
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 4_000
            connection.readTimeout = 6_000
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("Connection", "close")
            cookie?.let { connection.setRequestProperty("Cookie", it) }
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

internal class RemoteClientHttpException(
    val statusCode: Int,
    message: String,
    val requiresNewSession: Boolean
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

private fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE } else null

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
            maxBrightness = cover?.optInt("maxBrightness", 0) ?: 0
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
