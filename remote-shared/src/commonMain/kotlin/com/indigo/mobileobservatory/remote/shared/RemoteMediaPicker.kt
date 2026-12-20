package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.remote.shared.resources.*
import kotlinx.serialization.json.jsonObject
import org.jetbrains.compose.resources.getString

// Android's native player already owns its document picker and content URI grants.
// Only the browser needs a picker in the shared workspace.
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
