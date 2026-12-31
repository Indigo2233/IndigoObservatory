package com.indigo.mobileobservatory.remote.shared

import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.sequence.SessionFrame
import com.indigo.mobileobservatory.ui.screens.MEDIA_SEQUENCE_GROUP_SCOPE
import com.indigo.mobileobservatory.ui.screens.SequenceCaptureHistorySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

private val sequenceGroupId = Regex("sg-(?:h-)?[0-9a-f]{32}")

internal fun RemoteFileEntry.isVirtualSequence() =
    scope.equals(MEDIA_SEQUENCE_GROUP_SCOPE, true) || kind.equals("SEQUENCE", true) ||
        archive != null || id.startsWith("sg-")

internal fun RemoteFileEntry.sequenceGroup(): SequenceArchiveInfo? = archive?.takeIf {
    scope == MEDIA_SEQUENCE_GROUP_SCOPE && kind == "SEQUENCE" &&
        it.run == id && sequenceGroupId.matches(id) && it.count > 0 && it.revision >= 0
}

internal class InspectionReader(
    private val current: () -> Boolean,
    private val decode: (ByteArray) -> ImageBitmap?,
    private val fetch: suspend (Map<String, String>) -> ByteArray
) {
    // An Android history or thumbnail request usually resumes on the UI thread.
    // JSON parsing and full atlas decoding must not delay the next user action.
    private suspend fun <T> read(query: Map<String, String>, convert: (ByteArray) -> T): T {
        check(current())
        val bytes = fetch(query)
        return withContext(Dispatchers.Default) {
            check(current())
            convert(bytes)
        }.also { check(current()) }
    }

    suspend fun text(query: Map<String, String>) = read(query) { it.decodeToString() }

    suspend fun json(query: Map<String, String>): JsonObject =
        read(query) { remoteJson.parseToJsonElement(it.decodeToString()).jsonObject }

    suspend fun image(query: Map<String, String>) = read(query, decode)
}

internal class RemoteSequenceHistory(
    info: SequenceArchiveInfo,
    private val reader: InspectionReader,
    private val latest: () -> SequenceArchiveInfo? = { info }
) : SequenceCaptureHistorySource {
    override val runId = info.run
    override val total = info.count

    // Only the expanded list observes the live revision. Gallery groups use their fixed snapshot.
    private fun current() = latest()?.takeIf { it.run == runId }
    override val revision: Long get() = current()?.revision ?: 0L

    override suspend fun page(endExclusive: Int): List<SessionFrame> {
        require(endExclusive in 1..total)
        val requestedRevision = checkNotNull(current()).revision
        val result = reader.json(mapOf("action" to "history", "run" to runId, "end" to endExclusive.toString()))
        require(result.str("run") == runId && result.integer("end") == endExclusive &&
            (result.long("revision") ?: -1L) >= requestedRevision)
        val rows = result.arr("frames").objects()
        require(rows.size == minOf(96, endExclusive))
        return rows.map {
            SessionFrame(
                frameId = requireNotNull(it.nonEmptyString("frameId")),
                name = it.str("name").orEmpty(), filter = it.str("filter"),
                exposureSeconds = requireNotNull(it.dbl("exposureSeconds")),
                hfr = it.dbl("hfr")?.takeIf(Double::isFinite), starCount = it.integer("starCount"),
                measurement = it.str("measurement") ?: "legacy",
                measurementVersion = it.integer("measurementVersion") ?: 0,
                capturedAtMillis = it.long("capturedAtMillis"), capturedTime = it.str("capturedTime"),
                target = it.str("target"), focusSegment = it.integer("focusSegment") ?: 0,
                trendGroup = it.nonEmptyString("trendGroup"),
                decisionMissed = it.bool("decisionMissed") == true, available = it.bool("available") == true,
                filterKnown = it.bool("filterKnown") == true, imageType = it.str("imageType") ?: "UNKNOWN"
            )
        }
    }

    override suspend fun preview(frameId: String) =
        reader.image(mapOf("action" to "preview", "run" to runId, "frame" to frameId))
}

/** Local media IDs are paths. A remote request must carry only the host's opaque handle. */
internal fun requireRemoteInspectionId(id: String) {
    require(id.length in 1..96 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' })
}
