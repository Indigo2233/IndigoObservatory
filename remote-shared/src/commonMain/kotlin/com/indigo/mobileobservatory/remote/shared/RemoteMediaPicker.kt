package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.remote.shared.resources.*
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.jsonObject
import org.jetbrains.compose.resources.getString

internal const val REMOTE_MEDIA_UPLOAD_LIMIT_BYTES: Long = 8L * 1024L * 1024L * 1024L

private const val REMOTE_MEDIA_UPLOAD_MAX_NAME_CHARS = 255
private const val REMOTE_MEDIA_UPLOAD_MAX_MIME_CHARS = 128
private val REMOTE_MEDIA_UPLOAD_ILLEGAL_NAME_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

/** Keeps a safe single path component and valid extension within the Host name limit. */
internal fun sanitizeRemoteUploadName(raw: String?): String {
    val leaf = raw.orEmpty().substringAfterLast('/').substringAfterLast('\\')
    val cleaned = buildString(leaf.length) {
        for (ch in leaf) {
            if (ch == '\u0000' || ch.code < 0x20 || ch.code in 0x7f..0x9f ||
                ch in REMOTE_MEDIA_UPLOAD_ILLEGAL_NAME_CHARS
            ) append('_')
            else append(ch)
        }
    }.trim().trim('.', ' ')
    if (cleaned.isBlank()) return "upload.bin"
    if (cleaned.length <= REMOTE_MEDIA_UPLOAD_MAX_NAME_CHARS) return cleaned
    val dot = cleaned.lastIndexOf('.')
    val extension = if (dot > 0 && cleaned.length - dot <= 17) cleaned.substring(dot) else ""
    val maxBase = REMOTE_MEDIA_UPLOAD_MAX_NAME_CHARS - extension.length
    val base = cleaned.substring(0, if (dot > 0) dot else cleaned.length)
        .trimEnd('.', ' ')
        .take(maxBase)
        .ifBlank { "upload" }
    return (base + extension).take(REMOTE_MEDIA_UPLOAD_MAX_NAME_CHARS)
}

internal fun remoteMediaUploadQuery(name: String, mime: String?): String {
    val safeName = sanitizeRemoteUploadName(name)
    val safeMime = mime?.trim()?.lowercase()
        ?.takeIf { value ->
            value.length in 1..REMOTE_MEDIA_UPLOAD_MAX_MIME_CHARS &&
                value.all { it.isLetterOrDigit() || it in "/+-._" }
        }
    return buildString {
        append("name=").append(safeName.encodeURLParameter())
        if (safeMime != null) append("&mime=").append(safeMime.encodeURLParameter())
    }
}

internal expect val remoteMediaPicker: RemoteMediaPicker?

internal fun interface RemoteMediaPicker {
    /** null when dismissed. Cancellation must also stop the in-flight network request. */
    suspend fun pickAndUpload(instance: String, credential: String): RemoteUploadResponse?
}

internal data class RemoteUploadResponse(val code: Int, val body: String) {
    suspend fun requireAccepted() {
        val response = runCatching { remoteJson.parseToJsonElement(body).jsonObject }.getOrNull()
        if (code in 200..299 && response?.bool("ok") == true) return
        val reason = response?.str("reason")
        val message = when {
            code == 401 || code == 403 || code == 409 -> Res.string.observatory_media_upload_permission
            code == 413 || reason == "TOO_LARGE" -> Res.string.observatory_media_upload_large
            reason == "NO_SPACE" -> Res.string.observatory_media_upload_space
            code == 415 || reason == "UNSUPPORTED" -> Res.string.observatory_media_upload_unsupported
            code == 400 || reason == "INVALID_FILE" -> Res.string.observatory_media_upload_invalid
            else -> Res.string.observatory_media_upload_failed
        }
        throw RemoteApiException(code, getString(message), requiresNewSession = code == 401)
    }
}
