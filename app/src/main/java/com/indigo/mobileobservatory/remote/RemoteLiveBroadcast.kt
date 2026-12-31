package com.indigo.mobileobservatory.remote

import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

const val REMOTE_LIVE_MAX_VIEWERS = 20
const val REMOTE_LIVE_VIEWER_TIMEOUT_MS = 15_000L
const val REMOTE_LIVE_SESSION_RETENTION_MS = 30L * 60_000L
const val REMOTE_LIVE_MAX_RETAINED_SESSIONS = 256
const val REMOTE_LIVE_TITLE_MAX = 120
const val REMOTE_LIVE_OBJECT_TYPE_MAX = 60
const val REMOTE_LIVE_DISTANCE_MAX = 60
const val REMOTE_LIVE_DESCRIPTION_MAX = 2_000

internal const val REMOTE_LIVE_COOKIE = "indigo_live"
internal const val REMOTE_LIVE_CODE_REVOKED = "LIVE_REVOKED"
internal const val REMOTE_LIVE_CODE_PAUSED = "LIVE_PAUSED"
internal const val REMOTE_LIVE_CODE_FORBIDDEN_SOURCE = "LIVE_SOURCE_FORBIDDEN"
internal const val REMOTE_LIVE_CODE_INVALID_SOURCE = "LIVE_INVALID_SOURCE"
internal const val REMOTE_LIVE_CODE_LIMIT_REACHED = "LIVE_LIMIT_REACHED"

enum class RemoteLiveSourceMode(
    val wireName: String,
    val publicSources: List<String>,
    val defaultSource: String
) {
    MAIN("main", listOf("main"), "main"),
    STACK("stack", listOf("stack"), "stack"),
    COMPARE("compare", listOf("main", "stack"), "main");

    companion object {
        fun fromWire(value: String?): RemoteLiveSourceMode? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

enum class RemoteLiveBroadcastStatus {
    STOPPED,
    LIVE,
    PAUSED
}

data class RemoteLiveBroadcastConfig(
    val sourceMode: RemoteLiveSourceMode = RemoteLiveSourceMode.MAIN,
    val title: String = "",
    val objectType: String = "",
    val distance: String = "",
    val description: String = "",
    val showViewerCount: Boolean = false,
    val showStackStats: Boolean = false,
    val allowSavePreview: Boolean = false
)

data class RemoteLiveBroadcastState(
    val status: RemoteLiveBroadcastStatus = RemoteLiveBroadcastStatus.STOPPED,
    val config: RemoteLiveBroadcastConfig = RemoteLiveBroadcastConfig(),
    val generation: Long = 0L,
    val watchCode: String? = null,
    val viewerCount: Int = 0,
    val port: Int? = null
)

internal data class RemoteLiveFrameInfo(
    val frameSeq: Long,
    val capturedAtMs: Long
)

internal data class RemoteLiveStackStats(
    val stackCount: Int = 0,
    val totalExposureSeconds: Double = 0.0
)

internal data class RemoteLiveSessionSnapshot(
    val generation: Long,
    val status: RemoteLiveBroadcastStatus,
    val config: RemoteLiveBroadcastConfig,
    val viewerCount: Int
)

internal sealed class RemoteLiveOpenResult {
    data class Opened(val sessionId: String, val generation: Long) : RemoteLiveOpenResult()
    object InvalidOrRevoked : RemoteLiveOpenResult()
    object AtCapacity : RemoteLiveOpenResult()
}

/**
 * Host-side public Live broadcast state. Viewer access uses a separate
 * indigo_live session cookie and never creates an indigo_remote session.
 */
class RemoteLiveBroadcast internal constructor(
    private val clock: () -> Long = System::currentTimeMillis,
    private val watchCodeFactory: () -> String = { secureRemoteToken(18) },
    sessionIdFactory: () -> String = { "live-" + secureRemoteToken(24) },
    maxActiveViewers: Int = REMOTE_LIVE_MAX_VIEWERS,
    activeTimeoutMs: Long = REMOTE_LIVE_VIEWER_TIMEOUT_MS,
    sessionRetentionMs: Long = REMOTE_LIVE_SESSION_RETENTION_MS,
    maxRetainedSessions: Int = REMOTE_LIVE_MAX_RETAINED_SESSIONS
) {
    private val lock = Any()
    private val sessions = RemoteLiveSessionRegistry(
        maxActive = maxActiveViewers,
        activeTimeoutMs = activeTimeoutMs,
        sessionRetentionMs = sessionRetentionMs,
        maxRetainedSessions = maxRetainedSessions,
        idFactory = sessionIdFactory
    )
    private val _state = MutableStateFlow(RemoteLiveBroadcastState())
    val state: StateFlow<RemoteLiveBroadcastState> = _state.asStateFlow()

    val watchCode: String? get() = _state.value.watchCode
    val port: Int? get() = _state.value.port

    private var broadcastStatus = RemoteLiveBroadcastStatus.STOPPED
    private var broadcastConfig = RemoteLiveBroadcastConfig()
    private var generation = 0L
    private var currentWatchCode: String? = null
    private var viewerCount = 0
    private var portNumber: Int? = null

    @Volatile
    private var onDemandChanged: ((Boolean) -> Unit)? = null

    fun updateConfig(config: RemoteLiveBroadcastConfig) {
        val normalized = normalizeRemoteLiveConfig(config)
        synchronized(lock) {
            broadcastConfig = normalized
            publishLocked()
        }
    }

    fun updateConfig(
        sourceMode: RemoteLiveSourceMode? = null,
        title: String? = null,
        objectType: String? = null,
        distance: String? = null,
        description: String? = null,
        showViewerCount: Boolean? = null,
        showStackStats: Boolean? = null,
        allowSavePreview: Boolean? = null
    ) {
        synchronized(lock) {
            val current = broadcastConfig
            broadcastConfig = normalizeRemoteLiveConfig(current.copy(
                sourceMode = sourceMode ?: current.sourceMode,
                title = title ?: current.title,
                objectType = objectType ?: current.objectType,
                distance = distance ?: current.distance,
                description = description ?: current.description,
                showViewerCount = showViewerCount ?: current.showViewerCount,
                showStackStats = showStackStats ?: current.showStackStats,
                allowSavePreview = allowSavePreview ?: current.allowSavePreview
            ))
            publishLocked()
        }
    }

    fun start(config: RemoteLiveBroadcastConfig? = null): Boolean {
        var before = false
        var after = false
        var changed = false
        synchronized(lock) {
            before = isDemandLocked()
            pruneLocked(clock())
            if (config != null) broadcastConfig = normalizeRemoteLiveConfig(config)
            changed = when (broadcastStatus) {
                RemoteLiveBroadcastStatus.LIVE -> false
                RemoteLiveBroadcastStatus.PAUSED -> {
                    broadcastStatus = RemoteLiveBroadcastStatus.LIVE
                    true
                }
                RemoteLiveBroadcastStatus.STOPPED -> {
                    val nextCode = if (currentWatchCode.isNullOrEmpty()) {
                        newWatchCode()
                    } else {
                        currentWatchCode!!
                    }
                    generation += 1L
                    sessions.clear()
                    viewerCount = 0
                    currentWatchCode = nextCode
                    broadcastStatus = RemoteLiveBroadcastStatus.LIVE
                    true
                }
            }
            if (changed || config != null) publishLocked()
            after = isDemandLocked()
        }
        if (before != after) onDemandChanged?.invoke(after)
        return changed
    }

    fun pause(): Boolean {
        var before = false
        var after = false
        var changed = false
        synchronized(lock) {
            before = isDemandLocked()
            pruneLocked(clock())
            if (broadcastStatus == RemoteLiveBroadcastStatus.LIVE) {
                broadcastStatus = RemoteLiveBroadcastStatus.PAUSED
                changed = true
                publishLocked()
            }
            after = isDemandLocked()
        }
        if (before != after) onDemandChanged?.invoke(after)
        return changed
    }

    fun resume(): Boolean {
        var before = false
        var after = false
        var changed = false
        synchronized(lock) {
            before = isDemandLocked()
            pruneLocked(clock())
            if (broadcastStatus == RemoteLiveBroadcastStatus.PAUSED) {
                broadcastStatus = RemoteLiveBroadcastStatus.LIVE
                changed = true
                publishLocked()
            }
            after = isDemandLocked()
        }
        if (before != after) onDemandChanged?.invoke(after)
        return changed
    }

    fun stop(): Boolean {
        var before = false
        var after = false
        var changed = false
        synchronized(lock) {
            before = isDemandLocked()
            pruneLocked(clock())
            if (broadcastStatus != RemoteLiveBroadcastStatus.STOPPED) {
                broadcastStatus = RemoteLiveBroadcastStatus.STOPPED
                generation += 1L
                currentWatchCode = null
                sessions.clear()
                viewerCount = 0
                publishLocked()
                changed = true
            }
            after = isDemandLocked()
        }
        if (before != after) onDemandChanged?.invoke(after)
        return changed
    }

    fun rotateWatchCode(): String {
        var before = false
        var after = false
        var code = ""
        synchronized(lock) {
            val nextCode = newWatchCode()
            before = isDemandLocked()
            pruneLocked(clock())
            generation += 1L
            code = nextCode
            currentWatchCode = code
            sessions.clear()
            viewerCount = 0
            publishLocked()
            after = isDemandLocked()
        }
        if (before != after) onDemandChanged?.invoke(after)
        return code
    }

    internal fun attachPort(port: Int?) {
        synchronized(lock) {
            if (portNumber != port) {
                portNumber = port
                publishLocked()
            }
        }
    }

    internal fun setOnDemandChanged(listener: ((Boolean) -> Unit)?) {
        onDemandChanged = listener
    }

    internal fun nowMs(): Long = clock()

    internal fun openLiveSession(
        code: String?,
        existingSessionId: String?
    ): RemoteLiveOpenResult {
        var before = false
        var after = false
        val result = synchronized(lock) {
            before = isDemandLocked()
            val now = clock()
            pruneLocked(now)
            val opened = if (broadcastStatus == RemoteLiveBroadcastStatus.STOPPED ||
                !watchCodeMatchesLocked(code)
            ) {
                RemoteLiveOpenResult.InvalidOrRevoked
            } else {
                val reused = !existingSessionId.isNullOrEmpty() &&
                    sessions.touch(existingSessionId, generation, now)
                if (reused) {
                    viewerCount = sessions.prune(now)
                    publishLocked()
                    RemoteLiveOpenResult.Opened(existingSessionId!!, generation)
                } else {
                    val issued = sessions.open(generation, now)
                    if (issued == null) {
                        RemoteLiveOpenResult.AtCapacity
                    } else {
                        viewerCount = sessions.prune(now)
                        publishLocked()
                        RemoteLiveOpenResult.Opened(issued, generation)
                    }
                }
            }
            after = isDemandLocked()
            opened
        }
        if (before != after) onDemandChanged?.invoke(after)
        return result
    }

    internal fun touchLiveSession(sessionId: String?): RemoteLiveSessionSnapshot? {
        var before = false
        var after = false
        var snapshot: RemoteLiveSessionSnapshot? = null
        synchronized(lock) {
            before = isDemandLocked()
            val now = clock()
            pruneLocked(now)
            if (broadcastStatus != RemoteLiveBroadcastStatus.STOPPED &&
                !sessionId.isNullOrEmpty() &&
                sessions.touch(sessionId, generation, now)
            ) {
                viewerCount = sessions.prune(now)
                publishLocked()
                snapshot = snapshotLocked()
            }
            after = isDemandLocked()
        }
        if (before != after) onDemandChanged?.invoke(after)
        return snapshot
    }

    internal fun confirmLiveSession(
        sessionId: String?,
        expectedGeneration: Long
    ): RemoteLiveSessionSnapshot? {
        var before = false
        var after = false
        var snapshot: RemoteLiveSessionSnapshot? = null
        synchronized(lock) {
            before = isDemandLocked()
            val now = clock()
            pruneLocked(now)
            if (broadcastStatus != RemoteLiveBroadcastStatus.STOPPED &&
                expectedGeneration == generation &&
                !sessionId.isNullOrEmpty() &&
                sessions.contains(sessionId, generation, now)
            ) {
                snapshot = snapshotLocked()
            }
            after = isDemandLocked()
        }
        if (before != after) onDemandChanged?.invoke(after)
        return snapshot
    }

    internal fun pruneExpiredSessions() {
        var before = false
        var after = false
        synchronized(lock) {
            before = isDemandLocked()
            pruneLocked(clock())
            after = isDemandLocked()
        }
        if (before != after) onDemandChanged?.invoke(after)
    }

    internal fun hasActiveLiveDemand(): Boolean {
        var before = false
        var after = false
        synchronized(lock) {
            before = isDemandLocked()
            pruneLocked(clock())
            after = isDemandLocked()
        }
        if (before != after) onDemandChanged?.invoke(after)
        return after
    }

    internal fun needsFrameEncoding(kind: String): Boolean {
        if (kind != "main" && kind != "stack") return false
        var before = false
        var after = false
        var wanted = false
        synchronized(lock) {
            before = isDemandLocked()
            pruneLocked(clock())
            after = isDemandLocked()
            wanted = after && kind in broadcastConfig.sourceMode.publicSources
        }
        if (before != after) onDemandChanged?.invoke(after)
        return wanted
    }

    private fun isDemandLocked(): Boolean =
        broadcastStatus == RemoteLiveBroadcastStatus.LIVE && viewerCount > 0

    private fun pruneLocked(nowMs: Long): Int {
        val count = sessions.prune(nowMs)
        if (count != viewerCount) {
            viewerCount = count
            publishLocked()
        }
        return count
    }

    private fun snapshotLocked(): RemoteLiveSessionSnapshot = RemoteLiveSessionSnapshot(
        generation = generation,
        status = broadcastStatus,
        config = broadcastConfig,
        viewerCount = viewerCount
    )

    private fun publishLocked() {
        val next = RemoteLiveBroadcastState(
            status = broadcastStatus,
            config = broadcastConfig,
            generation = generation,
            watchCode = currentWatchCode,
            viewerCount = viewerCount,
            port = portNumber
        )
        if (_state.value != next) _state.value = next
    }

    private fun watchCodeMatchesLocked(candidate: String?): Boolean {
        val expected = currentWatchCode ?: return false
        if (candidate.isNullOrEmpty() || candidate.length > 256) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            candidate.toByteArray(Charsets.UTF_8)
        )
    }

    private fun newWatchCode(): String {
        val code = watchCodeFactory()
        check(code.isNotEmpty() && code.none { it.isWhitespace() || it.isISOControl() }) {
            "invalid live watch code"
        }
        return code
    }
}

internal class RemoteLiveSessionRegistry(
    private val maxActive: Int,
    private val activeTimeoutMs: Long,
    private val sessionRetentionMs: Long = REMOTE_LIVE_SESSION_RETENTION_MS,
    private val maxRetainedSessions: Int = REMOTE_LIVE_MAX_RETAINED_SESSIONS,
    private val idFactory: () -> String
) {
    private data class Entry(
        val generation: Long,
        var lastSeenMs: Long
    )

    private val sessions = LinkedHashMap<String, Entry>()
    private val activeLimit = maxActive.coerceAtLeast(0)
    private val activeTimeout = activeTimeoutMs.coerceAtLeast(0L)
    private val retentionTimeout = maxOf(activeTimeout, sessionRetentionMs.coerceAtLeast(0L))
    private val retainedLimit = maxOf(activeLimit, maxRetainedSessions, 1)

    @Synchronized
    fun prune(nowMs: Long): Int {
        cleanupLocked(nowMs)
        return activeCountLocked(nowMs)
    }

    @Synchronized
    fun activeCount(nowMs: Long): Int {
        cleanupLocked(nowMs)
        return activeCountLocked(nowMs)
    }

    @Synchronized
    fun retainedCount(): Int {
        return sessions.size
    }

    @Synchronized
    fun touch(sessionId: String?, generation: Long, nowMs: Long): Boolean {
        cleanupLocked(nowMs)
        if (sessionId.isNullOrEmpty()) return false
        val entry = sessions[sessionId] ?: return false
        if (entry.generation != generation) return false
        if (!isActiveLocked(entry, nowMs) && activeCountLocked(nowMs) >= activeLimit) {
            return false
        }
        entry.lastSeenMs = nowMs
        return true
    }

    @Synchronized
    fun contains(sessionId: String?, generation: Long, nowMs: Long): Boolean {
        cleanupLocked(nowMs)
        if (sessionId.isNullOrEmpty()) return false
        val entry = sessions[sessionId] ?: return false
        return entry.generation == generation && isRetainedLocked(entry, nowMs)
    }

    @Synchronized
    fun open(generation: Long, nowMs: Long): String? {
        cleanupLocked(nowMs)
        if (activeCountLocked(nowMs) >= activeLimit) return null
        if (sessions.size >= retainedLimit) {
            val required = sessions.size - retainedLimit + 1
            val evicted = evictOldestDormantLocked(nowMs, required)
            if (evicted < required) return null
        }
        var id: String
        do {
            id = idFactory()
        } while (id.isEmpty() || sessions.containsKey(id))
        sessions[id] = Entry(generation, nowMs)
        return id
    }

    @Synchronized
    fun clear() {
        sessions.clear()
    }

    private fun cleanupLocked(nowMs: Long) {
        sessions.entries.removeIf { !isRetainedLocked(it.value, nowMs) }
        val overflow = sessions.size - retainedLimit
        if (overflow > 0) {
            evictOldestDormantLocked(nowMs, overflow)
        }
    }

    private fun evictOldestDormantLocked(nowMs: Long, count: Int): Int {
        if (count <= 0) return 0
        val dormant = sessions.entries
            .filter { !isActiveLocked(it.value, nowMs) }
            .sortedBy { it.value.lastSeenMs }
        var removed = 0
        for (entry in dormant) {
            if (removed >= count) break
            sessions.remove(entry.key)
            removed += 1
        }
        return removed
    }

    private fun activeCountLocked(nowMs: Long): Int =
        sessions.values.count { isActiveLocked(it, nowMs) }

    private fun isActiveLocked(entry: Entry, nowMs: Long): Boolean {
        if (activeTimeout <= 0L) return false
        val elapsed = nowMs - entry.lastSeenMs
        return elapsed in 0 until activeTimeout
    }

    private fun isRetainedLocked(entry: Entry, nowMs: Long): Boolean {
        if (retentionTimeout <= 0L) return false
        val elapsed = nowMs - entry.lastSeenMs
        return elapsed in 0 until retentionTimeout
    }
}

internal fun normalizeRemoteLiveConfig(config: RemoteLiveBroadcastConfig): RemoteLiveBroadcastConfig =
    config.copy(
        title = normalizeLiveText(config.title, REMOTE_LIVE_TITLE_MAX),
        objectType = normalizeLiveText(config.objectType, REMOTE_LIVE_OBJECT_TYPE_MAX),
        distance = normalizeLiveText(config.distance, REMOTE_LIVE_DISTANCE_MAX),
        description = normalizeLiveText(config.description, REMOTE_LIVE_DESCRIPTION_MAX)
    )

internal fun buildRemoteLiveStateJson(
    snapshot: RemoteLiveSessionSnapshot,
    nowMs: Long,
    mainFrame: RemoteLiveFrameInfo?,
    stackFrame: RemoteLiveFrameInfo?,
    stackStats: RemoteLiveStackStats
): String {
    val config = normalizeRemoteLiveConfig(snapshot.config)
    val mode = config.sourceMode
    fun frameJson(frame: RemoteLiveFrameInfo?): JSONObject = JSONObject()
        .put("frameSeq", (frame?.frameSeq ?: 0L).coerceAtLeast(0L))
        .put("capturedAtMs", (frame?.capturedAtMs ?: 0L).coerceAtLeast(0L))

    val frames = JSONObject()
    for (source in mode.publicSources) {
        when (source) {
            "main" -> frames.put("main", frameJson(mainFrame))
            "stack" -> frames.put("stack", frameJson(stackFrame))
        }
    }
    val broadcast = JSONObject()
        .put("generation", snapshot.generation)
        .put("status", snapshot.status.name)
        .put("defaultSource", mode.defaultSource)
        .put("publicSources", JSONArray(mode.publicSources))
        .put("title", config.title)
        .put("objectType", config.objectType)
        .put("distance", config.distance)
        .put("description", config.description)
        .put("frames", frames)
    val root = JSONObject()
        .put("ok", true)
        .put("serverTimeMs", nowMs.coerceAtLeast(0L))
        .put("broadcast", broadcast)
        .put("showViewerCount", config.showViewerCount)
        .put("showStackStats", config.showStackStats)
        .put("allowSavePreview", config.allowSavePreview)
    if (config.showViewerCount) {
        root.put("viewerCount", snapshot.viewerCount.coerceAtLeast(0))
    }
    if (config.showStackStats) {
        root.put("stackCount", stackStats.stackCount.coerceAtLeast(0))
        val seconds = stackStats.totalExposureSeconds
        root.put(
            "totalExposureSeconds",
            if (seconds.isFinite() && seconds >= 0.0) seconds else 0.0
        )
    }
    return root.toString()
}

/**
 * Shared monotonic publication point for preview frames and on-demand Live
 * encodes. A late smaller sequence must never overwrite a newer frame or move
 * the ETag/frame sequence backwards.
 */
internal fun publishRemoteFrameIfNewer(
    slot: AtomicReference<EncodedRemoteFrame?>,
    sequence: Long,
    capturedAtMs: Long,
    bytes: ByteArray,
    sourceEpoch: Long = 0L
): Boolean {
    if (bytes.isEmpty()) return false
    while (true) {
        val current = slot.get()
        if (current != null && sequence <= current.sequence) return false
        if (slot.compareAndSet(current, EncodedRemoteFrame(sequence, capturedAtMs, bytes, sourceEpoch))) return true
    }
}

private fun normalizeLiveText(raw: String, maxChars: Int): String {
    if (raw.isEmpty() || maxChars <= 0) return ""
    val cleaned = buildString(raw.length) {
        var index = 0
        while (index < raw.length) {
            when (val ch = raw[index]) {
                '\r' -> {
                    if (index + 1 < raw.length && raw[index + 1] == '\n') index++
                    append('\n')
                }
                '\t' -> append(' ')
                '\n' -> append('\n')
                else -> if (!ch.isISOControl()) append(ch)
            }
            index++
        }
    }.trim()
    if (cleaned.isEmpty()) return ""
    return cleaned.take(maxChars).trimEnd()
}
