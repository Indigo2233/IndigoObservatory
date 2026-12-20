package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Caller owns the returned file. Neither the remote path nor a ticket is used as its name. */
suspend fun RemoteWorkspaceController.cacheRemoteFile(
    item: ObservatoryMediaItem,
    directory: File,
    onProgress: (Long, Long) -> Unit = { _, _ -> }
): File {
    val extension = item.name.substringAfterLast('.', "").lowercase()
    require(extension in setOf("ser", "pser", "fit", "fits", "fts", "jpg", "jpeg", "png", "mp4", "webp"))
    require(item.sizeBytes in 1..2L * 1024 * 1024 * 1024)
    var pending: File? = null
    try {
        val file = withContext(Dispatchers.IO) {
            check(directory.isDirectory || directory.mkdirs())
            check(directory.usableSpace > item.sizeBytes + 16L * 1024 * 1024) { "storage_full" }
            withMediaDownload(item.id) { url, cookie, authorized ->
                val connection = URL(url).openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.useCaches = false
                    connection.connectTimeout = 5_000
                    connection.readTimeout = 15_000
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    if (cookie != null) connection.setRequestProperty("Cookie", cookie)
                    check(connection.responseCode == 200 && connection.contentLengthLong == item.sizeBytes)
                    val temp = File.createTempFile("remote-", ".part", directory)
                    pending = temp
                    var copied = 0L
                    val buffer = ByteArray(64 * 1024)
                    connection.inputStream.use { input ->
                        temp.outputStream().buffered().use { output ->
                            while (true) {
                                ensureActive()
                                check(authorized())
                                val count = input.read(buffer)
                                if (count < 0) break
                                copied += count
                                check(copied <= item.sizeBytes)
                                output.write(buffer, 0, count)
                                onProgress(copied, item.sizeBytes)
                            }
                        }
                    }
                    ensureActive()
                    check(copied == item.sizeBytes && authorized())
                    val result = File(directory, "${temp.nameWithoutExtension}.$extension")
                    check(!result.exists() && temp.renameTo(result))
                    pending = result
                    result
                } finally {
                    connection.disconnect()
                }
            }
        }
        pending = null
        return file
    } finally {
        pending?.delete()
    }
}
