package com.indigo.mobileobservatory.quality

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.remote.shared.*
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Identifiers are local to one connection. Only the host maps them to files. */
sealed class InspectionSource {
    data object Live : InspectionSource()
    data class Review(val key: String, val id: String, val name: String) : InspectionSource()
    /** Captured by the local decoder. The remote editor always uses its host-issued item instead. */
    data class Original(val name: String, val revision: String)
    data class Saved(
        val id: String, val label: String, val member: Int, val modified: Long?,
        val originals: List<Original>? = null,
        val recordingRevision: String? = null,
        val contentRevision: String? = null
    ) : InspectionSource()
    data class Exposure(val run: String, val frame: String, val label: String) : InspectionSource()

    internal fun arguments(): Map<String, String>? = when (this) {
        Live -> mapOf("source" to "live")
        is Review -> mapOf("source" to "review", "review" to key, "id" to id)
        is Saved -> buildMap {
            put("source", "saved")
            put("id", id)
            put("member", member.toString())
            modified?.let { put("modified", it.toString()) }
            contentRevision?.let { put("contentRevision", it) }
            originals?.let { entries ->
                // A local snapshot that lost a frame must never fall through
                // to an unguarded pin by index (even for an empty recording).
                val original = entries.getOrNull(member)?.takeIf { it.revision.isNotBlank() }
                    ?: return null
                put("expectedName", original.name)
                put("expectedRevision", original.revision)
                if (recordingRevision != null) {
                    put("expectedDirectory", recordingRevision)
                    put("expectedCount", entries.size.toString())
                }
            }
        }
        is Exposure -> mapOf("source" to "sequence", "run" to run, "frame" to frame)
    }
}

/** Only display bitmaps and compact records cross this boundary. No pixel math on the client. */
interface StarTransport {
    suspend fun record(parameters: Map<String, String>): String
    suspend fun image(parameters: Map<String, String>): ImageBitmap?
    fun close(key: String)
    fun cancelMeasurement(key: String, request: String) {}
    val canCancelOpen: Boolean get() = false
    fun cancelOpen(request: String) {}
    val canReview: Boolean get() = false
    fun endReview(key: String, batch: String? = null) {}
    fun cancelReplacement(key: String, proposal: String) {}
    suspend fun review(body: String): String = error("not supported")
}

/** A page can disappear before it receives the host key. The request only identifies
 * that pending operation and cannot be used to read the resulting frame or group. */
internal suspend fun <T> StarTransport.opening(review: Boolean, start: suspend (String?) -> T): T {
    val prefix = if (review) "review" else "pin"
    val request = if (canCancelOpen) "$prefix-${Random.nextLong().toString(16)}-${Random.nextLong().toString(16)}" else null
    try {
        val result = start(request)
        currentCoroutineContext().ensureActive()
        return result
    } catch (failure: Throwable) {
        if (request != null) cancelOpen(request)
        throw failure
    }
}

internal suspend fun StarTransport.read(parameters: Map<String, String>): JsonObject =
    withContext(Dispatchers.Default) { remoteJson.parseToJsonElement(record(parameters)).jsonObject }

internal data class StarFrame(
    val key: String, val width: Int, val height: Int, val canMeasure: Boolean,
    val cropped: Boolean, val previewOnly: Boolean, val rotation: Int, val flipH: Boolean, val flipV: Boolean,
    val label: String, val member: Int, val count: Int, val stamp: String?, val summary: JsonObject? = null,
    val focusScan: String? = null
) {
    fun args(action: String) = mapOf("action" to action, "key" to key)
    fun layout(block: Int, x: Int? = null, y: Int? = null) = buildMap {
        putAll(args("layout"))
        put("block", block.toString())
        if (x != null && y != null) {
            put("x", x.toString())
            put("y", y.toString())
        }
    }
}

internal fun JsonObject.starFrame(): StarFrame {
    val w = requireNotNull(integer("width")).also { require(it > 0) }
    val h = requireNotNull(integer("height")).also { require(it > 0) }
    return StarFrame(requireNotNull(nonEmptyString("key")), w, h, bool("canMeasure") == true,
        bool("cropped") == true, bool("previewOnly") == true, integer("rotation") ?: 0,
        bool("flipH") == true, bool("flipV") == true, str("label").orEmpty(),
        integer("member") ?: 0, integer("count") ?: 1, str("stamp"), obj("summary"), nonEmptyString("focusScan"))
}

internal data class FieldRect(
    val index: Int, val display: Int, val left: Int, val top: Int,
    val width: Int, val height: Int
)

internal fun JsonObject.rect() = FieldRect(integer("index") ?: 0, integer("displayIndex") ?: 0,
    requireNotNull(integer("left")), requireNotNull(integer("top")),
    requireNotNull(integer("width")), requireNotNull(integer("height")))

internal data class FieldLayout(
    val block: Int, val tiles: List<FieldRect>, val regions: List<FieldRect>, val window: FieldRect
)

internal fun JsonObject.fieldLayout() = FieldLayout(integer("blockSize") ?: 0,
    arr("tiles").objects().map { it.rect() }, arr("regions").objects().map { it.rect() },
    requireNotNull(obj("window")).rect())

/** Scoped to the current page and control grant. Reading the selection only in the overlay
 * keeps camera callbacks and the underlying Android view out of inspection recompositions. */
@Stable
class StarWorkspace(
    val transport: StarTransport,
    internal val prepared: (() -> Unit)? = null,
    internal val library: () -> Unit
) {
    internal class History(
        val revision: Long, val count: Int, val number: Int?, val frameId: String?, val onReturn: (Int) -> Unit
    )
    internal data class Group(
        val run: String?, val items: List<ObservatoryMediaItem>, val history: History? = null
    )
    internal var group by mutableStateOf<Group?>(null)
    internal var navigation: ReviewNavigation? = null
    // Suspend local pixel work while a system picker or another activity covers us.
    // The retained task owns just its selection and viewport. A new authority still
    // creates a different workspace and cannot restore this state.
    internal var visible by mutableStateOf(true)
        private set
    internal var viewingGeneration by mutableIntStateOf(0)
        private set
    fun setViewingActive(active: Boolean) {
        if (visible == active) return
        visible = active
        if (active) viewingGeneration++
    }
    val canReview get() = transport.canReview
    fun dismiss() {
        selected = null
        navigation = null
        group = null
    }
    fun review(runId: String? = null, items: List<ObservatoryMediaItem> = emptyList()) {
        if (!canReview || runId == null && items.size !in 1..256) return
        group = Group(runId, items.map { it.copy(thumbnail = null) })
    }
    internal fun reviewHistory(runId: String, history: History) {
        if (canReview) group = Group(runId, emptyList(), history)
    }
    internal var selected by mutableStateOf<InspectionSource?>(null)
    internal fun open(item: ObservatoryMediaItem, index: Int) {
        selected = InspectionSource.Saved(item.id, item.name, index, item.modifiedMs, contentRevision = item.contentRevision)
    }
    internal fun open(source: InspectionSource) { selected = source }
}

val LocalStarWorkspace = staticCompositionLocalOf<StarWorkspace?> { null }

// Sequence history and focus reports can be available without the star inspector.
// Retain the current selection but suspend in-flight loads in hidden remote views.
internal val LocalInspectionForeground = compositionLocalOf { true }

// A detached Android editor works on a temporary copy. Its path is never a remote ID.
internal val LocalInspectionOriginal = staticCompositionLocalOf<ObservatoryMediaItem?> { null }
