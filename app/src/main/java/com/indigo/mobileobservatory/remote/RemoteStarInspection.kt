package com.indigo.mobileobservatory.remote

import android.graphics.Bitmap
import com.indigo.mobileobservatory.media.MediaImageMemory
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.quality.StarInspectionService
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import com.indigo.mobileobservatory.sequence.CompletedSequenceIndex
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.historyJson
import org.json.JSONArray
import org.json.JSONObject

private class EncodedImage(estimate: Int) : ByteArrayOutputStream(estimate) {
    // Transfer this buffer once. Never reuse or expose the unused capacity to HTTP.
    fun finish() = RemoteInspectionPayload("image/png", buf, count)
}

internal class RemoteInspectionPayload(val type: String, val bytes: ByteArray, val length: Int = bytes.size) {
    init { require(length in 0..bytes.size) }
    constructor(data: JSONObject) : this("application/json; charset=utf-8", data.toString().toByteArray())
}

/** Resolve a frame only through the active or completed archive. No file paths, directories, or download tickets. */
internal fun SequenceRuntime.inspectHistory(
    context: RemoteRequestContext,
    query: Map<String, String>,
    completed: CompletedSequenceIndex? = null,
    preview: (java.io.File, Int, () -> Boolean) -> RemoteFilePreview? = { file, index, allowed -> renderRemoteFilePreview(file, index, allowed) }
): RemoteInspectionPayload? {
    val id = query["run"] ?: return null
    val group = CompletedSequenceIndex.isGroupId(id)
    if (context.control.epoch != query["epoch"]?.toLongOrNull()) return null
    fun authorized() = context.role == RemoteSessionRole.CONTROL && context.control.isController &&
        context.checkControl() &&
        (group || localArchive()?.runId == id)
    if (!SequenceFeature.ENABLED || !authorized()) return null
    if (group && query["action"] == "cover") {
        val file = completed?.resolveCover(id) ?: return null
        MediaUsageRegistry.acquire(file, waitForExclusive = false).use {
            val jpeg = renderRemoteFilePreview(file, 0, ::authorized, 256)?.jpeg ?: return null
            if (!authorized() || completed.resolveCover(id) != file) return null
            return RemoteInspectionPayload("image/jpeg", jpeg)
        }
    }
    val archive = if (group) completed?.resolve(id) ?: return null
        else localArchive()?.takeIf { it.runId == id } ?: return null
    return when (query["action"]) {
        "history" -> {
            val end = query["end"]?.toIntOrNull()?.takeIf { it in 1..archive.frames.size } ?: return null
            val rows = JSONArray(archive.page(end).map { it.historyJson() })
            RemoteInspectionPayload(JSONObject().put("run", id).put("end", end)
                .put("revision", archive.revision).put("frames", rows))
        }
        "preview" -> {
            val frameId = query["frame"] ?: return null
            val file = archive.resolve(frameId) ?: return null
            MediaUsageRegistry.acquire(file, waitForExclusive = false).use {
                if (archive.resolve(frameId) != file) return null
                val jpeg = preview(file, 0, ::authorized)?.jpeg ?: return null
                if (archive.resolve(frameId) != file) return null
                RemoteInspectionPayload("image/jpeg", jpeg)
            }
        }
        else -> null
    }?.takeIf { authorized() && (!group || completed?.isCurrent(id) == true) }
}

/** The controller sees only lossless display tiles or numerical summaries. No raw pixels or paths. */
internal fun StarInspectionService.remoteResponse(context: RemoteRequestContext, query: Map<String, String>): RemoteInspectionPayload? {
    if (context.control.epoch != query["epoch"]?.toLongOrNull()) return null
    fun authorized() = context.role == RemoteSessionRole.CONTROL && context.control.isController && context.checkControl()
    if (!authorized()) return null
    val epoch = context.control.epoch
    return runBlocking {
        if (query["action"] in StarInspectionService.imageActions) {
            image(query, epoch, ::authorized) { bitmap ->
                try {
                    val bytes = bitmap.width.toLong() * bitmap.height * 4
                    MediaImageMemory.check(bytes * 3, 2L shl 20)
                    val output = EncodedImage(minOf(bytes, 256L shl 10).toInt())
                    require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                    output.finish()
                } finally {
                    if (query["action"] != "overview") bitmap.recycle()
                }
            }
        } else {
            RemoteInspectionPayload(record(query, epoch, ::authorized))
        }
    }.takeIf { authorized() }
}
