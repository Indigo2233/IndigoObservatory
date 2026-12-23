package com.indigo.mobileobservatory.remote.shared

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal const val REMOTE_LIVE_STATE_PATH = "/api/v1/live/state"
internal const val REMOTE_LIVE_FRAME_PATH = "/api/v1/live/frame.jpg"
internal const val REMOTE_LIVE_GENERATION_HEADER = "X-Indigo-Live-Generation"
internal const val REMOTE_LIVE_REVOKED_CODE = "LIVE_REVOKED"

private const val LIVE_TITLE_LIMIT = 120
private const val LIVE_TYPE_LIMIT = 60
private const val LIVE_DISTANCE_LIMIT = 60
private const val LIVE_DESCRIPTION_LIMIT = 2_000

internal enum class RemoteLiveSource(val wireName: String) {
    MAIN("main"),
    STACK("stack"),
    ;

    companion object {
        fun fromWire(value: String?): RemoteLiveSource? =
            entries.firstOrNull { it.wireName == value?.lowercase() }
    }
}

internal enum class RemoteLiveBroadcastStatus {
    LIVE,
    PAUSED,
    ;

    companion object {
        fun fromWire(value: String?): RemoteLiveBroadcastStatus? = when (value?.uppercase()) {
            "LIVE" -> LIVE
            "PAUSED" -> PAUSED
            else -> null
        }
    }
}

internal enum class RemoteLivePhase {
    CONNECTING,
    LIVE,
    PAUSED,
    ENDED,
    UNAVAILABLE,
}

internal data class RemoteLiveFrameDescriptor(
    val frameSeq: Long,
    val capturedAtMs: Long,
)

internal data class RemoteLiveBroadcast(
    val generation: Long,
    val status: RemoteLiveBroadcastStatus,
    val defaultSource: RemoteLiveSource,
    val publicSources: List<RemoteLiveSource>,
    val title: String,
    val objectType: String,
    val distance: String,
    val description: String,
    val frames: Map<RemoteLiveSource, RemoteLiveFrameDescriptor>,
)

/**
 * Public Live payload only. Unknown JSON fields are discarded during parsing and
 * optional counters are retained only when the Host explicitly enables them.
 */
internal data class RemoteLiveSnapshot(
    val serverTimeMs: Long,
    val broadcast: RemoteLiveBroadcast,
    val showViewerCount: Boolean,
    val showStackStats: Boolean,
    val allowSavePreview: Boolean,
    val viewerCount: Int?,
    val stackCount: Int?,
    val totalExposureSeconds: Double?,
    val iris: RemoteIrisAvailability? = null,
)

/** UI state parameterized by its validated preview handle. */
internal data class RemoteLiveUiState<P : Any>(
    val phase: RemoteLivePhase = RemoteLivePhase.CONNECTING,
    val snapshot: RemoteLiveSnapshot? = null,
    val selectedSource: RemoteLiveSource? = null,
    val preview: P? = null,
    val previewBytes: ByteArray? = null,
    val previewFrameSeq: Long? = null,
    val previewCapturedAtMs: Long? = null,
    val selectionVersion: Long = 0L,
    val iris: RemoteIrisUiState = RemoteIrisUiState(),
) {
    val publicSources: List<RemoteLiveSource>
        get() = snapshot?.broadcast?.publicSources.orEmpty()

    val compareEnabled: Boolean
        get() = publicSources.contains(RemoteLiveSource.MAIN) &&
            publicSources.contains(RemoteLiveSource.STACK)

    val canSavePreview: Boolean
        get() = snapshot?.allowSavePreview == true &&
            previewBytes != null &&
            selectedSource != null &&
            (phase == RemoteLivePhase.LIVE || phase == RemoteLivePhase.PAUSED)
}

internal data class RemoteLiveSnapshotTransition(
    val chosenSource: RemoteLiveSource,
    val keepPreview: Boolean,
)

internal fun transitionRemoteLiveSnapshot(
    currentGeneration: Long?,
    previewSource: RemoteLiveSource?,
    requestedSource: RemoteLiveSource?,
    snapshot: RemoteLiveSnapshot,
): RemoteLiveSnapshotTransition {
    val sources = snapshot.broadcast.publicSources
    val chosenSource = requestedSource?.takeIf { it in sources } ?: snapshot.broadcast.defaultSource
    val keepPreview = currentGeneration == snapshot.broadcast.generation &&
        previewSource != null &&
        previewSource == chosenSource
    return RemoteLiveSnapshotTransition(chosenSource = chosenSource, keepPreview = keepPreview)
}

internal fun <P : Any> endedRemoteLiveState(): RemoteLiveUiState<P> =
    RemoteLiveUiState<P>(phase = RemoteLivePhase.ENDED)

internal fun <P : Any> unavailableRemoteLiveState(): RemoteLiveUiState<P> =
    RemoteLiveUiState<P>(phase = RemoteLivePhase.UNAVAILABLE)

internal fun parseRemoteLiveState(body: String): RemoteLiveSnapshot? {
    val root = runCatching {
        liveJson.parseToJsonElement(body) as? JsonObject
    }.getOrNull() ?: return null
    if (root.liveBoolean("ok") != true) return null

    val serverTimeMs = root.liveLong("serverTimeMs")?.takeIf { it >= 0L } ?: return null
    val broadcastObject = root.liveObject("broadcast") ?: return null
    val generation = broadcastObject.liveLong("generation")?.takeIf { it >= 0L } ?: return null
    val status = RemoteLiveBroadcastStatus.fromWire(broadcastObject.liveString("status")) ?: return null
    val defaultSource = RemoteLiveSource.fromWire(broadcastObject.liveString("defaultSource")) ?: return null

    val rawSources = broadcastObject.liveArray("publicSources") ?: return null
    val parsedSources = ArrayList<RemoteLiveSource>(rawSources.size)
    for (element in rawSources) {
        val primitive = element as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        val source = RemoteLiveSource.fromWire(primitive.content) ?: return null
        parsedSources += source
    }
    val publicSources = parsedSources.distinct().sortedBy { it.ordinal }
    if (publicSources.isEmpty() || defaultSource !in publicSources) return null

    val title = broadcastObject.liveText("title", LIVE_TITLE_LIMIT) ?: return null
    val objectType = broadcastObject.liveText("objectType", LIVE_TYPE_LIMIT) ?: return null
    val distance = broadcastObject.liveText("distance", LIVE_DISTANCE_LIMIT) ?: return null
    val description = broadcastObject.liveText("description", LIVE_DESCRIPTION_LIMIT) ?: return null

    val rawFrames = broadcastObject.liveObject("frames") ?: return null
    val frames = LinkedHashMap<RemoteLiveSource, RemoteLiveFrameDescriptor>()
    for (source in publicSources) {
        val element = rawFrames[source.wireName] ?: continue
        if (element is JsonNull) continue
        val frameObject = element as? JsonObject ?: return null
        val frameSeq = frameObject.liveLong("frameSeq")?.takeIf { it >= 0L } ?: return null
        val capturedAtMs = frameObject.liveLong("capturedAtMs")?.takeIf { it >= 0L } ?: return null
        frames[source] = RemoteLiveFrameDescriptor(frameSeq = frameSeq, capturedAtMs = capturedAtMs)
    }

    val showViewerCount = root.liveBoolean("showViewerCount") == true
    val showStackStats = root.liveBoolean("showStackStats") == true
    val viewerCount = if (showViewerCount) {
        root.liveInt("viewerCount")?.takeIf { it >= 0 }
    } else null
    val stackCount = if (showStackStats) {
        root.liveInt("stackCount")?.takeIf { it >= 0 }
    } else null
    val totalExposureSeconds = if (showStackStats) {
        root.liveDouble("totalExposureSeconds")?.takeIf { it.isFinite() && it >= 0.0 }
    } else null

    return RemoteLiveSnapshot(
        serverTimeMs = serverTimeMs,
        broadcast = RemoteLiveBroadcast(
            generation = generation,
            status = status,
            defaultSource = defaultSource,
            publicSources = publicSources,
            title = title,
            objectType = objectType,
            distance = distance,
            description = description,
            frames = frames,
        ),
        showViewerCount = showViewerCount,
        showStackStats = showStackStats,
        allowSavePreview = root.liveBoolean("allowSavePreview") == true,
        viewerCount = viewerCount,
        stackCount = stackCount,
        totalExposureSeconds = totalExposureSeconds,
        iris = parseRemoteIrisAvailability(root.liveObject("iris")),
    )
}

internal fun parseRemoteLiveErrorCode(body: String): String? {
    val root = runCatching {
        liveJson.parseToJsonElement(body) as? JsonObject
    }.getOrNull() ?: return null
    return root.liveString("code")?.takeIf { it.length in 1..64 }
}

/** Structural JPEG envelope check. Full decoding still happens before display. */
internal fun hasPublicJpegMarkers(bytes: ByteArray): Boolean {
    if (bytes.size < 4) return false
    return bytes[0] == 0xFF.toByte() &&
        bytes[1] == 0xD8.toByte() &&
        bytes[bytes.size - 2] == 0xFF.toByte() &&
        bytes[bytes.size - 1] == 0xD9.toByte()
}

internal fun formatLiveFrameTimeUtc(timestampMs: Long): String {
    val dayMs = 86_400_000L
    val timeOfDay = ((timestampMs % dayMs) + dayMs) % dayMs
    val hours = timeOfDay / 3_600_000L
    val minutes = (timeOfDay / 60_000L) % 60L
    val seconds = (timeOfDay / 1_000L) % 60L
    return "${hours.toString().padStart(2, '0')}:" +
        "${minutes.toString().padStart(2, '0')}:" +
        "${seconds.toString().padStart(2, '0')} UTC"
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
private val liveJson = kotlinx.serialization.json.Json {
    ignoreUnknownKeys = true
    isLenient = false
    allowTrailingComma = false
}

private fun JsonObject.liveString(key: String): String? {
    val primitive = get(key) as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.content
}

private fun JsonObject.liveText(key: String, limit: Int): String? =
    liveString(key)?.take(limit)

private fun JsonObject.liveLong(key: String): Long? =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

private fun JsonObject.liveInt(key: String): Int? =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

private fun JsonObject.liveDouble(key: String): Double? =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun JsonObject.liveBoolean(key: String): Boolean? =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonObject.liveObject(key: String): JsonObject? =
    get(key) as? JsonObject

private fun JsonObject.liveArray(key: String): JsonArray? =
    get(key) as? JsonArray
