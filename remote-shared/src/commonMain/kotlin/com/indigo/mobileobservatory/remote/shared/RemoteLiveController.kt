package com.indigo.mobileobservatory.remote.shared

import androidx.compose.ui.graphics.ImageBitmap
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.concurrent.Volatile

internal data class RemoteLiveFrameKey(
    val selectionVersion: Long,
    val generation: Long,
    val source: RemoteLiveSource,
    val frameSeq: Long,
)

/**
 * Atomic publication boundary for the public Live page. Selection, snapshot
 * publication, frame publication and revocation all pass through one
 * MutableStateFlow update, so network and image decoding can stay outside it.
 * The preview handle is generic so JVM unit tests can verify real publication
 * semantics without constructing Android graphics resources.
 */
internal class RemoteLiveStateStore<P : Any> {
    private val mutableState = MutableStateFlow(RemoteLiveUiState<P>())
    val state: StateFlow<RemoteLiveUiState<P>> = mutableState.asStateFlow()
    val value: RemoteLiveUiState<P> get() = mutableState.value

    fun updateIris(transform: (RemoteIrisUiState) -> RemoteIrisUiState) {
        mutableState.update { current -> current.copy(iris = transform(current.iris)) }
    }

    fun selectSource(source: RemoteLiveSource) {
        mutableState.update { current ->
            val broadcast = current.snapshot?.broadcast
            if (current.phase != RemoteLivePhase.LIVE ||
                broadcast == null ||
                source !in broadcast.publicSources ||
                source == current.selectedSource
            ) {
                current
            } else {
                current.copy(
                    selectedSource = source,
                    preview = null,
                    previewBytes = null,
                    previewFrameSeq = null,
                    previewCapturedAtMs = null,
                    selectionVersion = current.selectionVersion + 1L,
                )
            }
        }
    }

    fun applySnapshot(snapshot: RemoteLiveSnapshot): RemoteLiveUiState<P> =
        mutableState.updateAndGet { current ->
            if (current.phase == RemoteLivePhase.ENDED) {
                return@updateAndGet current
            }
            val previousGeneration = current.snapshot?.broadcast?.generation
            if (previousGeneration != null &&
                previousGeneration != snapshot.broadcast.generation
            ) {
                return@updateAndGet RemoteLiveUiState<P>(
                    phase = RemoteLivePhase.ENDED,
                    selectionVersion = current.selectionVersion + 1L,
                )
            }
            val transition = transitionRemoteLiveSnapshot(
                currentGeneration = previousGeneration,
                previewSource = current.selectedSource,
                requestedSource = current.selectedSource,
                snapshot = snapshot,
            )
            val keepPreview = transition.keepPreview && current.previewBytes != null
            val phase = if (
                snapshot.broadcast.status == RemoteLiveBroadcastStatus.LIVE
            ) RemoteLivePhase.LIVE else RemoteLivePhase.PAUSED
            val invalidated = current.selectedSource != transition.chosenSource ||
                !transition.keepPreview
            current.copy(
                phase = phase,
                snapshot = snapshot,
                selectedSource = transition.chosenSource,
                preview = if (keepPreview) current.preview else null,
                previewBytes = if (keepPreview) current.previewBytes else null,
                previewFrameSeq = if (keepPreview) current.previewFrameSeq else null,
                previewCapturedAtMs = if (keepPreview) current.previewCapturedAtMs else null,
                selectionVersion = if (invalidated) {
                    current.selectionVersion + 1L
                } else {
                    current.selectionVersion
                },
            )
        }

    fun frameRequest(source: RemoteLiveSource): RemoteLiveFrameKey? {
        val current = mutableState.value
        if (current.phase != RemoteLivePhase.LIVE || current.selectedSource != source) return null
        val broadcast = current.snapshot?.broadcast ?: return null
        if (broadcast.status != RemoteLiveBroadcastStatus.LIVE) return null
        val descriptor = broadcast.frames[source] ?: return null
        if (descriptor.frameSeq <= 0L) return null
        if (current.previewFrameSeq == descriptor.frameSeq &&
            current.previewBytes != null
        ) return null
        return RemoteLiveFrameKey(
            selectionVersion = current.selectionVersion,
            generation = broadcast.generation,
            source = source,
            frameSeq = descriptor.frameSeq,
        )
    }

    fun publishFrame(
        key: RemoteLiveFrameKey,
        bytes: ByteArray,
        preview: P,
    ): Boolean {
        val updated = mutableState.updateAndGet { current ->
            if (!current.accepts(key)) return@updateAndGet current
            val descriptor = current.snapshot?.broadcast?.frames?.get(key.source)
            current.copy(
                preview = preview,
                previewBytes = bytes,
                previewFrameSeq = key.frameSeq,
                previewCapturedAtMs = descriptor?.capturedAtMs,
            )
        }
        return updated.phase == RemoteLivePhase.LIVE &&
            updated.selectionVersion == key.selectionVersion &&
            updated.selectedSource == key.source &&
            updated.previewFrameSeq == key.frameSeq &&
            updated.previewBytes === bytes
    }

    fun pauseFrame(key: RemoteLiveFrameKey): Boolean {
        val updated = mutableState.updateAndGet { current ->
            if (!current.accepts(key)) return@updateAndGet current
            val snapshot = current.snapshot ?: return@updateAndGet current
            current.copy(
                phase = RemoteLivePhase.PAUSED,
                snapshot = snapshot.copy(
                    broadcast = snapshot.broadcast.copy(
                        status = RemoteLiveBroadcastStatus.PAUSED,
                    )
                ),
            )
        }
        return updated.phase == RemoteLivePhase.PAUSED &&
            updated.selectionVersion == key.selectionVersion &&
            updated.selectedSource == key.source &&
            updated.snapshot?.broadcast?.generation == key.generation
    }

    fun clearTo(phase: RemoteLivePhase): RemoteLiveUiState<P> {
        require(phase == RemoteLivePhase.ENDED || phase == RemoteLivePhase.UNAVAILABLE)
        return mutableState.updateAndGet { current ->
            if (current.phase == phase &&
                current.snapshot == null &&
                current.selectedSource == null
            ) {
                current
            } else {
                RemoteLiveUiState<P>(
                    phase = phase,
                    selectionVersion = current.selectionVersion + 1L,
                )
            }
        }
    }

    fun accepts(key: RemoteLiveFrameKey): Boolean = mutableState.value.accepts(key)

    private fun RemoteLiveUiState<P>.accepts(key: RemoteLiveFrameKey): Boolean {
        if (phase != RemoteLivePhase.LIVE ||
            selectionVersion != key.selectionVersion ||
            selectedSource != key.source
        ) return false
        val broadcast = snapshot?.broadcast ?: return false
        return broadcast.generation == key.generation &&
            broadcast.status == RemoteLiveBroadcastStatus.LIVE &&
            broadcast.frames[key.source]?.frameSeq == key.frameSeq
    }
}

/**
 * Public Live audience controller.
 *
 * Polling runs only while the document/page is visible. Authorization loss is
 * terminal and clears every cached public field and frame. Network failures
 * also clear displayed content before retrying with capped exponential backoff.
 */
internal class RemoteLiveController(
    private val pollIntervalMs: Long = 1_000L,
    private val retryBaseMs: Long = 1_000L,
    private val retryMaxMs: Long = 8_000L,
    private val httpClient: HttpClient = createRemotePlatformHttpClient(),
    private val transportFactory: suspend () -> RemoteLiveTransport = {
        val opened = openRemoteSession(httpClient, null)
        RemoteLiveApi(httpClient, opened.baseUrl)
    },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateStore = RemoteLiveStateStore<ImageBitmap>()
    val state: StateFlow<RemoteLiveUiState<ImageBitmap>> = stateStore.state

    private val foregroundSignal = Channel<Boolean>(Channel.CONFLATED)
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var foreground = true
    @Volatile private var started = false
    @Volatile private var closed = false
    private var observation: RemoteForegroundObservation? = null
    private var job: Job? = null
    @Volatile private var activeTransport: RemoteLiveTransport? = null

    private val irisClient: RemoteIrisClient by lazy {
        RemoteIrisClient(
            scope = scope,
            canAsk = { stateStore.value.phase == RemoteLivePhase.LIVE && stateStore.value.iris.available },
            askCall = { requestId, question ->
                activeTransport?.askRemoteIris(requestId, question)
                    ?: RemoteIrisAskOutcome(RemoteIrisAskKind.UNAVAILABLE, errorCode = "IRIS_UNAVAILABLE")
            },
            pollCall = { jobId ->
                activeTransport?.pollRemoteIris(jobId)
                    ?: RemoteIrisPollOutcome(RemoteIrisPollKind.UNAVAILABLE, errorCode = "IRIS_UNAVAILABLE")
            },
            cancelCall = { jobId ->
                activeTransport?.cancelRemoteIris(jobId)
                    ?: RemoteIrisCancelOutcome(RemoteIrisCancelKind.UNAVAILABLE)
            },
            onSessionInvalid = {
                irisClient.applyAvailability(null)
                stateStore.clearTo(RemoteLivePhase.ENDED)
                wakeSignal.trySend(Unit)
            },
            current = { stateStore.value.iris },
            update = { transform -> stateStore.updateIris(transform) },
        )
    }

    fun askIris(question: String) = irisClient.send(question)

    fun cancelIris() = irisClient.cancel()

    fun start() {
        if (started || closed) return
        started = true
        observation = observeRemoteForeground(
            onChange = ::onForegroundChanged,
            onMotionInterrupted = {},
        )
        job = scope.launch { runLiveLoop() }
    }

    fun close() {
        if (closed) return
        closed = true
        irisClient.applyAvailability(null)
        stateStore.clearTo(RemoteLivePhase.ENDED)
        observation?.dispose()
        observation = null
        job?.cancel()
        job = null
        scope.cancel()
        runCatching { httpClient.close() }
    }

    fun selectSource(source: RemoteLiveSource) {
        stateStore.selectSource(source)
        wakeSignal.trySend(Unit)
    }

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun savePreview(): Boolean {
        val current = stateStore.value
        if (!current.canSavePreview) return false
        val bytes = current.previewBytes ?: return false
        val source = current.selectedSource ?: return false
        val sequence = current.previewFrameSeq ?: 0L
        val selectionVersion = current.selectionVersion
        val fileName = "indigo-live-${source.wireName}-$sequence.jpg"
        // Encode the already validated public JPEG. No token or persistent URL is stored.
        val dataUrl = "data:image/jpeg;base64," + Base64.Default.encode(bytes)
        val latest = stateStore.value
        if (!latest.canSavePreview ||
            latest.selectionVersion != selectionVersion ||
            latest.selectedSource != source ||
            latest.previewFrameSeq != sequence ||
            latest.previewBytes !== bytes
        ) return false
        return try {
            saveRemoteFileToDevice(
                url = dataUrl,
                fileName = fileName,
                cookieHeader = null,
            )
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            false
        }
    }

    private fun onForegroundChanged(visible: Boolean) {
        if (closed) return
        if (foreground != visible) {
            foreground = visible
            foregroundSignal.trySend(visible)
            wakeSignal.trySend(Unit)
        }
    }

    private suspend fun awaitForeground() {
        while (!closed && !foreground) {
            foregroundSignal.receive()
        }
    }

    private suspend fun awaitDelay(delayMs: Long) {
        if (delayMs > 0L) {
            withTimeoutOrNull(delayMs) { wakeSignal.receive() }
        }
    }

    private suspend fun runLiveLoop() {
        var transport: RemoteLiveTransport? = null
        var retryDelayMs = retryBaseMs
        var generation: Long? = null
        var attemptedFrame: RemoteLiveFrameKey? = null

        fun clearToUnavailable() {
            generation = null
            attemptedFrame = null
            activeTransport = null
            irisClient.applyAvailability(null)
            stateStore.clearTo(RemoteLivePhase.UNAVAILABLE)
        }

        fun clearToEnded() {
            generation = null
            attemptedFrame = null
            transport = null
            activeTransport = null
            irisClient.applyAvailability(null)
            stateStore.clearTo(RemoteLivePhase.ENDED)
        }

        fun nextRetryDelay(): Long {
            val current = retryDelayMs
            retryDelayMs = (retryDelayMs * 2L).coerceAtMost(retryMaxMs)
            return current
        }

        liveLoop@ while (!closed) {
            awaitForeground()
            if (closed) break

            if (transport == null) {
                transport = try {
                    transportFactory()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Throwable) {
                    null
                }
                if (transport == null) {
                    clearToUnavailable()
                    awaitDelay(nextRetryDelay())
                    continue@liveLoop
                }
                activeTransport = transport
            }

            val currentTransport = transport ?: continue@liveLoop
            activeTransport = currentTransport
            val stateResult = try {
                currentTransport.fetchState()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                RemoteLiveStateResult.Unavailable
            }
            if (!foreground) continue@liveLoop

            when (stateResult) {
                RemoteLiveStateResult.Revoked -> {
                    clearToEnded()
                    return
                }

                RemoteLiveStateResult.Unavailable -> {
                    clearToUnavailable()
                    awaitDelay(nextRetryDelay())
                    continue@liveLoop
                }

                is RemoteLiveStateResult.Success -> {
                    val snapshot = stateResult.snapshot
                    val previousGeneration = generation
                    val nextGeneration = snapshot.broadcast.generation
                    if (previousGeneration != null && previousGeneration != nextGeneration) {
                        clearToEnded()
                        return
                    }

                    val applied = stateStore.applySnapshot(snapshot)
                    if (applied.phase == RemoteLivePhase.ENDED) {
                        clearToEnded()
                        return
                    }
                    generation = nextGeneration
                    retryDelayMs = retryBaseMs
                    irisClient.applyAvailability(snapshot.iris)

                    if (snapshot.broadcast.status == RemoteLiveBroadcastStatus.LIVE) {
                        val source = applied.selectedSource
                        val key = if (source != null) stateStore.frameRequest(source) else null
                        if (key != null &&
                            attemptedFrame != key &&
                            stateStore.accepts(key)
                        ) {
                            val frameResult = try {
                                currentTransport.fetchFrame(key.source, key.generation)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Throwable) {
                                RemoteLiveFrameResult.Unavailable
                            }
                            if (!foreground) continue@liveLoop

                            when (frameResult) {
                                is RemoteLiveFrameResult.Ready -> {
                                    if (frameResult.generation != key.generation ||
                                        !stateStore.accepts(key)
                                    ) {
                                        continue@liveLoop
                                    }
                                    val bitmap = runCatching {
                                        decodeRemoteImage(frameResult.bytes)
                                    }.getOrNull()
                                    if (bitmap != null) {
                                        if (stateStore.publishFrame(
                                                key = key,
                                                bytes = frameResult.bytes,
                                                preview = bitmap,
                                            )
                                        ) {
                                            attemptedFrame = key
                                        }
                                    } else {
                                        // Reject undecodable bytes. Keep any previous validated frame.
                                        if (stateStore.accepts(key)) {
                                            attemptedFrame = key
                                        }
                                    }
                                }

                                RemoteLiveFrameResult.NotReady -> {
                                    // Retry on the next state poll if the source has no image yet.
                                }

                                RemoteLiveFrameResult.Paused -> {
                                    if (!stateStore.pauseFrame(key)) {
                                        continue@liveLoop
                                    }
                                }

                                RemoteLiveFrameResult.InvalidFrame -> {
                                    attemptedFrame = key
                                }

                                RemoteLiveFrameResult.Forbidden -> {
                                    clearToUnavailable()
                                    awaitDelay(nextRetryDelay())
                                    continue@liveLoop
                                }

                                RemoteLiveFrameResult.Revoked -> {
                                    clearToEnded()
                                    return
                                }

                                RemoteLiveFrameResult.Unavailable -> {
                                    clearToUnavailable()
                                    awaitDelay(nextRetryDelay())
                                    continue@liveLoop
                                }
                            }
                        }
                    }

                    awaitDelay(pollIntervalMs)
                }
            }
        }
    }
}
