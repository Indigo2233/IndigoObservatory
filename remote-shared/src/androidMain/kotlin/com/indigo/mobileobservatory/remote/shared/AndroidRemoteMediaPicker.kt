package com.indigo.mobileobservatory.remote.shared

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume

private const val MAX_UPLOAD_RESPONSE_BYTES = 64 * 1024
private const val UPLOAD_COPY_BUFFER_BYTES = 64 * 1024

/**
 * Registers an ActivityResult document picker for the shared remote workspace.
 * The launcher belongs to this composition and is unregistered on dispose;
 * no Activity field or URI grant is retained after leaving the workspace.
 */
@Composable
fun ProvideAndroidRemoteMediaPicker(content: @Composable () -> Unit) {
    val contract = remember { ActivityResultContracts.OpenDocument() }
    val launcher = rememberLauncherForActivityResult(contract) { uri ->
        AndroidRemoteMediaPickerBridge.onActivityResult(uri)
    }
    DisposableEffect(launcher) {
        val registration = AndroidRemoteMediaPickerBridge.register {
            try {
                launcher.launch(arrayOf("*/*"))
                true
            } catch (_: Throwable) {
                false
            }
        }
        onDispose {
            if (AndroidRemoteMediaPickerBridge.unregister(registration)) {
                AndroidRemotePlatformRuntime.clearRemoteSession()
            }
        }
    }
    content()
}

private sealed class RemoteUploadSelection {
    data class Selected(val uri: Uri) : RemoteUploadSelection()
    data object Cancelled : RemoteUploadSelection()
    data object Failed : RemoteUploadSelection()
}

internal object AndroidRemoteMediaPickerBridge {
    internal class Registration(val launch: () -> Boolean)

    private val lock = Any()
    private var activeRegistration: Registration? = null
    private var pendingSelection: PendingSelection? = null
    private val picker = RemoteMediaPicker { instance, credential ->
        pickAndUpload(instance, credential)
    }

    fun current(): RemoteMediaPicker? = synchronized(lock) {
        if (activeRegistration == null) null else picker
    }

    fun register(launch: () -> Boolean): Registration {
        val registration = Registration(launch)
        var stale: PendingSelection? = null
        synchronized(lock) {
            stale = pendingSelection
            pendingSelection = null
            activeRegistration = registration
        }
        stale?.let { complete(it, RemoteUploadSelection.Failed) }
        return registration
    }

    /** Returns true only when this call removed the active composition. */
    fun unregister(registration: Registration): Boolean {
        var removed = false
        var stale: PendingSelection? = null
        synchronized(lock) {
            if (activeRegistration === registration) {
                activeRegistration = null
                stale = pendingSelection
                pendingSelection = null
                removed = true
            }
        }
        if (removed) stale?.let { complete(it, RemoteUploadSelection.Failed) }
        return removed
    }

    fun onActivityResult(uri: Uri?) {
        val pending = synchronized(lock) {
            val current = pendingSelection
            pendingSelection = null
            current
        } ?: return
        complete(
            pending,
            if (uri == null) RemoteUploadSelection.Cancelled else RemoteUploadSelection.Selected(uri)
        )
    }

    private fun complete(pending: PendingSelection, result: RemoteUploadSelection) {
        if (pending.continuation.isActive) pending.continuation.resume(result)
    }

    private suspend fun pickAndUpload(
        instance: String,
        credential: String
    ): RemoteUploadResponse? {
        val session = AndroidRemotePlatformRuntime.currentRemoteSession()
            ?: return RemoteUploadResponse(0, "")
        val selection = withContext(Dispatchers.Main.immediate) { requestSelection() }
        val uri = when (selection) {
            is RemoteUploadSelection.Selected -> selection.uri
            RemoteUploadSelection.Cancelled -> return null
            RemoteUploadSelection.Failed -> return RemoteUploadResponse(0, "")
        }
        val context = AndroidRemotePlatformRuntime.contextOrNull()
            ?: return RemoteUploadResponse(0, "")
        return uploadSelected(context, uri, session, instance, credential)
    }

    private suspend fun requestSelection(): RemoteUploadSelection =
        suspendCancellableCoroutine { continuation ->
            val pending = PendingSelection(continuation)
            val launch: (() -> Boolean)? = synchronized(lock) {
                val registration = activeRegistration
                if (registration == null || pendingSelection != null) {
                    null
                } else {
                    pendingSelection = pending
                    registration.launch
                }
            }
            if (launch == null) {
                if (continuation.isActive) continuation.resume(RemoteUploadSelection.Failed)
                return@suspendCancellableCoroutine
            }
            continuation.invokeOnCancellation {
                synchronized(lock) {
                    if (pendingSelection === pending) pendingSelection = null
                }
            }
            val launched = try {
                launch()
            } catch (_: Throwable) {
                false
            }
            if (!launched) {
                val removed = synchronized(lock) {
                    if (pendingSelection === pending) {
                        pendingSelection = null
                        true
                    } else {
                        false
                    }
                }
                if (removed && continuation.isActive) {
                    continuation.resume(RemoteUploadSelection.Failed)
                }
            }
        }

    private class PendingSelection(
        val continuation: CancellableContinuation<RemoteUploadSelection>
    )

    private suspend fun uploadSelected(
        context: Context,
        uri: Uri,
        session: AndroidRemoteUploadSession,
        instance: String,
        credential: String
    ): RemoteUploadResponse = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val metadata = readUploadMetadata(resolver, uri)
        val externalCacheDir = runCatching { context.externalCacheDir }.getOrNull()
        val internalCacheDir = context.cacheDir
        val primaryCacheDir = externalCacheDir ?: internalCacheDir
        val alternateCacheDir = if (
            externalCacheDir != null &&
            externalCacheDir.absolutePath != internalCacheDir.absolutePath
        ) {
            internalCacheDir
        } else {
            null
        }
        uploadSpooledSource(
            cacheDir = primaryCacheDir,
            alternateCacheDir = alternateCacheDir,
            openInput = { resolver.openInputStream(uri) },
            metadata = metadata,
            session = session,
            instance = instance,
            credential = credential,
            uploadContext = currentCoroutineContext(),
        )
    }

    private fun readUploadMetadata(resolver: ContentResolver, uri: Uri): RemoteUploadMetadata {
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
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        displayName = cursor.getString(nameIndex)
                    }
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        reportedSize = cursor.getLong(sizeIndex).takeIf { it > 0L }
                    }
                }
            }
        }
        val mime = runCatching { resolver.getType(uri) }
            .getOrNull()
            ?.trim()
            ?.takeIf(String::isNotEmpty)
        return RemoteUploadMetadata(
            name = sanitizeRemoteUploadName(displayName ?: uri.lastPathSegment),
            mime = mime,
            declaredSizeBytes = reportedSize,
        )
    }
}

internal data class RemoteUploadMetadata(
    val name: String,
    val mime: String?,
    val declaredSizeBytes: Long? = null,
)

internal data class SpooledUpload(
    val file: File,
    val length: Long,
)

internal fun spoolUploadToCache(
    cacheDir: File,
    openInput: () -> InputStream?,
    ensureActive: () -> Unit = {},
    maxBytes: Long = REMOTE_MEDIA_UPLOAD_LIMIT_BYTES,
    bufferSize: Int = UPLOAD_COPY_BUFFER_BYTES,
    declaredSizeBytes: Long? = null,
    alternateCacheDir: File? = null,
    usableSpace: (File) -> Long = { it.usableSpace },
): SpooledUpload {
    require(bufferSize > 0) { "bufferSize must be positive" }
    val declared = declaredSizeBytes?.takeIf { it > 0L }
    if (declared != null && declared > maxBytes) throw UploadTooLargeException()
    val selectedRoot = selectUploadCacheRoot(
        candidates = listOfNotNull(cacheDir, alternateCacheDir),
        declaredSizeBytes = declared,
        usableSpace = usableSpace,
    ) ?: throw UploadCacheSpaceException()
    val directory = File(selectedRoot, "remote-uploads").apply {
        if (!isDirectory && !mkdirs()) throw IOException("upload cache unavailable")
    }
    val target = File(directory, "upload-${UUID.randomUUID()}.partial")
    var completed = false
    var total = 0L
    try {
        ensureActive()
        val input = openInput() ?: throw IOException("cannot read selected file")
        input.use { source ->
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(bufferSize)
                while (true) {
                    ensureActive()
                    val read = source.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    if (read.toLong() > maxBytes - total) throw UploadTooLargeException()
                    total += read
                    output.write(buffer, 0, read)
                }
                ensureActive()
                if (total <= 0L) throw UploadEmptyException()
                output.flush()
            }
        }
        completed = true
        return SpooledUpload(file = target, length = total)
    } finally {
        if (!completed) runCatching { target.delete() }
    }
}

internal fun uploadSpooledSource(
    cacheDir: File,
    openInput: () -> InputStream?,
    metadata: RemoteUploadMetadata,
    session: AndroidRemoteUploadSession,
    instance: String,
    credential: String,
    maxBytes: Long = REMOTE_MEDIA_UPLOAD_LIMIT_BYTES,
    uploadContext: CoroutineContext = EmptyCoroutineContext,
    connectionFactory: (URL) -> HttpURLConnection? = {
        it.openConnection() as? HttpURLConnection
    },
    alternateCacheDir: File? = null,
    usableSpace: (File) -> Long = { it.usableSpace },
): RemoteUploadResponse {
    var temporary: File? = null
    var input: InputStream? = null
    var connection: HttpURLConnection? = null
    try {
        uploadContext.ensureActive()
        val spooled = spoolUploadToCache(
            cacheDir = cacheDir,
            alternateCacheDir = alternateCacheDir,
            openInput = openInput,
            ensureActive = { uploadContext.ensureActive() },
            maxBytes = maxBytes,
            declaredSizeBytes = metadata.declaredSizeBytes,
            usableSpace = usableSpace,
        )
        temporary = spooled.file
        val uploadLength = spooled.length
        if (uploadLength <= 0L) return RemoteUploadResponse(400, "")
        if (uploadLength > maxBytes) return RemoteUploadResponse(413, "")
        if (!spooled.file.isFile || spooled.file.length() != uploadLength) {
            throw IOException("upload spool incomplete")
        }
        uploadContext.ensureActive()
        val query = remoteMediaUploadQuery(metadata.name, metadata.mime)
        val url = URL(session.baseUrl.trimEnd('/') + "/api/v1/files/import?$query")
        val active = connectionFactory(url) ?: return RemoteUploadResponse(0, "")
        connection = active
        active.requestMethod = "POST"
        active.instanceFollowRedirects = false
        active.connectTimeout = 6_000
        active.readTimeout = 120_000
        active.doOutput = true
        active.useCaches = false
        active.setRequestProperty("Accept", "application/json")
        active.setRequestProperty("Content-Type", "application/octet-stream")
        active.setRequestProperty("Connection", "close")
        active.setRequestProperty("X-Indigo-Instance", instance)
        active.setRequestProperty("X-Indigo-Control", credential)
        session.cookieHeader?.takeIf(String::isNotBlank)?.let {
            active.setRequestProperty("Cookie", it)
        }
        active.setFixedLengthStreamingMode(uploadLength)

        val cancellation = uploadContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { active.disconnect() }
        }
        try {
            val source = FileInputStream(spooled.file)
            input = source
            active.outputStream.use { output ->
                source.use { stream ->
                    copyExactUpload(stream, output, uploadLength, uploadContext)
                }
                output.flush()
            }
            uploadContext.ensureActive()
            val code = active.responseCode
            val body = readUploadResponse(active)
            uploadContext.ensureActive()
            return RemoteUploadResponse(code, body)
        } finally {
            cancellation?.dispose()
            runCatching { input?.close() }
            runCatching { active.disconnect() }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: UploadTooLargeException) {
        uploadContext.ensureActive()
        return RemoteUploadResponse(413, "")
    } catch (_: UploadEmptyException) {
        uploadContext.ensureActive()
        return RemoteUploadResponse(400, "")
    } catch (_: UploadCacheSpaceException) {
        uploadContext.ensureActive()
        return RemoteUploadResponse(0, "")
    } catch (_: SecurityException) {
        uploadContext.ensureActive()
        return RemoteUploadResponse(0, "")
    } catch (_: IOException) {
        uploadContext.ensureActive()
        return RemoteUploadResponse(0, "")
    } catch (_: Exception) {
        uploadContext.ensureActive()
        return RemoteUploadResponse(0, "")
    } finally {
        runCatching { input?.close() }
        runCatching { connection?.disconnect() }
        runCatching { temporary?.delete() }
    }
}

private fun copyExactUpload(
    source: InputStream,
    output: OutputStream,
    length: Long,
    context: CoroutineContext
) {
    val buffer = ByteArray(UPLOAD_COPY_BUFFER_BYTES)
    var remaining = length
    while (remaining > 0L) {
        context.ensureActive()
        val read = source.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
        if (read < 0) throw IOException("selected file changed while uploading")
        if (read == 0) continue
        output.write(buffer, 0, read)
        remaining -= read
    }
    if (source.read() >= 0) throw IOException("selected file size changed while uploading")
}

private fun readUploadResponse(connection: HttpURLConnection): String {
    val stream = try {
        if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
    } catch (_: IOException) {
        null
    } ?: return ""
    stream.use { input ->
        val buffer = ByteArray(4096)
        val bytes = ByteArrayOutputStream()
        var total = 0
        while (total < MAX_UPLOAD_RESPONSE_BYTES) {
            val read = input.read(buffer, 0, minOf(buffer.size, MAX_UPLOAD_RESPONSE_BYTES - total))
            if (read < 0) break
            if (read == 0) continue
            bytes.write(buffer, 0, read)
            total += read
        }
        return bytes.toByteArray().toString(Charsets.UTF_8)
    }
}

internal class UploadTooLargeException : IOException()
internal class UploadEmptyException : IOException()
internal class UploadCacheSpaceException : IOException()

private fun selectUploadCacheRoot(
    candidates: List<File>,
    declaredSizeBytes: Long?,
    usableSpace: (File) -> Long,
): File? {
    val requiredBytes = declaredSizeBytes?.takeIf { it > 0L } ?: 1L
    return candidates
        .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
        .firstOrNull { candidate ->
            val usable = candidate.isDirectory ||
                runCatching { candidate.mkdirs() }.getOrDefault(false) ||
                candidate.isDirectory
            usable && runCatching { usableSpace(candidate) }.getOrDefault(0L) >= requiredBytes
        }
}
