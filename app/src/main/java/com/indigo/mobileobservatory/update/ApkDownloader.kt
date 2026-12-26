package com.indigo.mobileobservatory.update

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

class UpdateDownloadException(message: String, cause: Throwable? = null) : IOException(message, cause)

data class ApkDownloadProgress(
    val fraction: Float,
    val downloadedBytes: Long,
    val totalDownloadBytes: Long?,
    val reusedBytes: Long = 0L,
    val incremental: Boolean = false
)

class ApkDownloader(
    private val openConnection: (String) -> HttpURLConnection = {
        URL(it).openConnection() as HttpURLConnection
    },
    private val timeoutMillis: Int = 30_000,
    private val mergeGapBytes: Long = ApkDeltaNative.DEFAULT_MERGE_GAP_BYTES,
    private val minReuseBytes: Long = ApkDeltaNative.DEFAULT_MIN_REUSE_BYTES,
    private val maxRanges: Int = ApkDeltaNative.DEFAULT_MAX_RANGES,
    private val maxRangeRetries: Int = 2
) {
    /**
     * Downloads [url] into [destination] and rejects the file unless its SHA-256
     * matches [expectedSha256]. When [localApk] and [deltaIndex] are provided,
     * unchanged ZIP entries are copied locally via Rust and only changed byte
     * ranges are fetched using HTTP Range requests, with transparent fallback
     * to a resumable full download.
     */
    fun download(
        url: String,
        destination: File,
        expectedSha256: String,
        localApk: File? = null,
        deltaIndex: ApkDeltaIndex? = null,
        onProgressDetail: ((ApkDownloadProgress) -> Unit)? = null,
        onLog: ((String) -> Unit)? = null,
        onProgress: (Float) -> Unit = {}
    ): File {
        destination.parentFile?.mkdirs()
        val normalizedSha = expectedSha256.trim().lowercase()
        val part = partFileFor(destination)
        val deltaStateFile = deltaStateFileFor(destination)
        val fullStateFile = fullStateFileFor(destination)

        val report: (ApkDownloadProgress) -> Unit = { detail ->
            onProgressDetail?.invoke(detail)
            onProgress(detail.fraction)
        }

        if (localApk != null && localApk.isFile && deltaIndex != null && ApkDeltaNative.isAvailable()) {
            when (
                val outcome = tryDeltaDownload(
                    url = url,
                    destination = destination,
                    part = part,
                    deltaStateFile = deltaStateFile,
                    fullStateFile = fullStateFile,
                    expectedSha256 = normalizedSha,
                    localApk = localApk,
                    deltaIndex = deltaIndex,
                    report = report,
                    onLog = onLog
                )
            ) {
                is DeltaOutcome.Completed -> return outcome.file
                DeltaOutcome.FallbackToFull -> Unit
            }
        }

        return downloadFull(
            url = url,
            destination = destination,
            part = part,
            fullStateFile = fullStateFile,
            deltaStateFile = deltaStateFile,
            expectedSha256 = normalizedSha,
            report = report,
            onLog = onLog
        )
    }

    private sealed interface DeltaOutcome {
        data class Completed(val file: File) : DeltaOutcome
        data object FallbackToFull : DeltaOutcome
    }

    private data class DeltaState(
        val sha256: String,
        val indexSha256: String,
        val apkSize: Long,
        val reusedBytes: Long,
        val downloadBytes: Long,
        val ranges: List<ApkDeltaByteRange>
    )

    internal data class ContentRangeHeader(
        val start: Long,
        val end: Long,
        val total: Long?
    )

    private fun tryDeltaDownload(
        url: String,
        destination: File,
        part: File,
        deltaStateFile: File,
        fullStateFile: File,
        expectedSha256: String,
        localApk: File,
        deltaIndex: ApkDeltaIndex,
        report: (ApkDownloadProgress) -> Unit,
        onLog: ((String) -> Unit)?
    ): DeltaOutcome {
        val state = loadDeltaState(deltaStateFile, part, expectedSha256, deltaIndex.sha256)
            ?: run {
                fullStateFile.delete()
                deltaStateFile.delete()
                part.delete()
                val plan = try {
                    ApkDeltaNative.prepare(
                        localApk = localApk,
                        partFile = part,
                        deltaIndex = deltaIndex,
                        mergeGapBytes = mergeGapBytes,
                        minReuseBytes = minReuseBytes,
                        maxRanges = maxRanges,
                        applyLocalCopies = true
                    )
                } catch (error: Throwable) {
                    part.delete()
                    onLog?.invoke("Incremental prepare unavailable (${error.message}); using full download.")
                    return DeltaOutcome.FallbackToFull
                }
                if (!plan.reusable) {
                    part.delete()
                    onLog?.invoke(
                        "Incremental reuse below threshold (${plan.reusedBytes} B reused); using full download."
                    )
                    return DeltaOutcome.FallbackToFull
                }
                val created = DeltaState(
                    sha256 = expectedSha256,
                    indexSha256 = deltaIndex.sha256,
                    apkSize = plan.apkSize,
                    reusedBytes = plan.reusedBytes,
                    downloadBytes = plan.downloadBytes,
                    ranges = plan.ranges
                )
                saveDeltaState(deltaStateFile, created)
                onLog?.invoke(
                    "Incremental update prepared: reused ${plan.reusedBytes} B, downloading " +
                        "${plan.downloadBytes} B in ${plan.ranges.size} range(s) " +
                        "(${plan.matchedEntries}/${plan.totalEntries} entries matched)."
                )
                created
            }

        var downloadedSoFar = state.ranges.sumOf { (it.cursor - it.start).coerceAtLeast(0L) }
        var lastReportedBucket = -1
        val emitDeltaProgress: (Boolean) -> Unit = { force ->
            val total = state.downloadBytes
            val fraction = if (total <= 0L) 1f else (downloadedSoFar.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
            val bucket = (fraction * 100f).toInt().coerceIn(0, 100)
            if (force || bucket != lastReportedBucket) {
                lastReportedBucket = bucket
                report(
                    ApkDownloadProgress(
                        fraction = fraction,
                        downloadedBytes = downloadedSoFar,
                        totalDownloadBytes = total,
                        reusedBytes = state.reusedBytes,
                        incremental = true
                    )
                )
            }
        }
        emitDeltaProgress(true)

        for (range in state.ranges) {
            if (range.isComplete) continue
            var attempt = 0
            while (!range.isComplete) {
                if (Thread.currentThread().isInterrupted) {
                    saveDeltaState(deltaStateFile, state)
                    throw InterruptedIOException("Update download cancelled.")
                }
                val requestStart = range.cursor
                val requestEndInclusive = range.end - 1L
                val expectedChunkBytes = range.remaining
                val connection = openHttpConnection(
                    url = url,
                    rangeHeader = "bytes=$requestStart-$requestEndInclusive"
                )
                var shouldDisconnect = true
                try {
                    val code = connection.responseCode
                    when (code) {
                        HttpURLConnection.HTTP_PARTIAL -> {
                            val contentRange = parseContentRange(connection.getHeaderField("Content-Range"))
                            if (contentRange != null) {
                                val validRange = contentRange.start == requestStart &&
                                    contentRange.end == requestEndInclusive &&
                                    (contentRange.total == null || contentRange.total == state.apkSize)
                                if (!validRange) {
                                    onLog?.invoke("Unexpected Content-Range header; falling back to full download.")
                                    deltaStateFile.delete()
                                    part.delete()
                                    return DeltaOutcome.FallbackToFull
                                }
                            } else {
                                val contentLen = connection.contentLengthLong
                                if (contentLen >= 0L && contentLen != expectedChunkBytes) {
                                    onLog?.invoke("Unexpected partial Content-Length; falling back to full download.")
                                    deltaStateFile.delete()
                                    part.delete()
                                    return DeltaOutcome.FallbackToFull
                                }
                            }

                            var bytesSinceFlush = 0L
                            try {
                                RandomAccessFile(part, "rw").use { raf ->
                                    raf.seek(range.cursor)
                                    connection.inputStream.use { input ->
                                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                        while (!range.isComplete) {
                                            if (Thread.currentThread().isInterrupted) {
                                                throw InterruptedIOException("Update download cancelled.")
                                            }
                                            val maxRead = minOf(buffer.size.toLong(), range.remaining).toInt()
                                            val read = input.read(buffer, 0, maxRead)
                                            if (read <= 0) break
                                            raf.write(buffer, 0, read)
                                            range.cursor += read
                                            downloadedSoFar += read
                                            bytesSinceFlush += read
                                            emitDeltaProgress(false)
                                            if (bytesSinceFlush >= STATE_FLUSH_INTERVAL_BYTES) {
                                                saveDeltaState(deltaStateFile, state)
                                                bytesSinceFlush = 0L
                                            }
                                        }
                                    }
                                }
                            } finally {
                                saveDeltaState(deltaStateFile, state)
                            }

                            if (!range.isComplete) {
                                if (attempt < maxRangeRetries) {
                                    attempt++
                                    continue
                                }
                                throw UpdateDownloadException(
                                    "Server closed connection early during incremental download."
                                )
                            }
                        }

                        HttpURLConnection.HTTP_OK -> {
                            onLog?.invoke("Server returned HTTP 200 for Range request; completing full download.")
                            deltaStateFile.delete()
                            shouldDisconnect = false
                            val file = streamFullFromOpenConnection(
                                connection = connection,
                                destination = destination,
                                part = part,
                                fullStateFile = fullStateFile,
                                expectedSha256 = expectedSha256,
                                report = report
                            )
                            return DeltaOutcome.Completed(file)
                        }

                        HTTP_RANGE_NOT_SATISFIABLE -> {
                            onLog?.invoke("Server returned HTTP 416 for Range request; falling back to full download.")
                            deltaStateFile.delete()
                            part.delete()
                            return DeltaOutcome.FallbackToFull
                        }

                        in 500..599 -> {
                            if (attempt < maxRangeRetries) {
                                attempt++
                                continue
                            }
                            throw UpdateDownloadException("Server returned HTTP $code.")
                        }

                        else -> {
                            throw UpdateDownloadException("Server returned HTTP $code.")
                        }
                    }
                } catch (cancelled: InterruptedIOException) {
                    saveDeltaState(deltaStateFile, state)
                    throw cancelled
                } catch (downloadError: UpdateDownloadException) {
                    throw downloadError
                } catch (ioError: IOException) {
                    saveDeltaState(deltaStateFile, state)
                    if (attempt < maxRangeRetries) {
                        attempt++
                        continue
                    }
                    throw UpdateDownloadException(
                        ioError.message ?: "Network error during incremental download.",
                        ioError
                    )
                } finally {
                    if (shouldDisconnect) {
                        connection.disconnect()
                    }
                }
            }
        }

        val actualSha256 = computeFileSha256(part)
        if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
            onLog?.invoke("Incremental package failed SHA-256 verification; falling back to full download.")
            deltaStateFile.delete()
            part.delete()
            return DeltaOutcome.FallbackToFull
        }

        deltaStateFile.delete()
        fullStateFile.delete()
        promotePartToDestination(part, destination)
        report(
            ApkDownloadProgress(
                fraction = 1f,
                downloadedBytes = state.downloadBytes,
                totalDownloadBytes = state.downloadBytes,
                reusedBytes = state.reusedBytes,
                incremental = true
            )
        )
        return DeltaOutcome.Completed(destination)
    }

    private fun downloadFull(
        url: String,
        destination: File,
        part: File,
        fullStateFile: File,
        deltaStateFile: File,
        expectedSha256: String,
        report: (ApkDownloadProgress) -> Unit,
        onLog: ((String) -> Unit)?
    ): File {
        deltaStateFile.delete()

        var resumeOffset = loadFullResumeOffset(fullStateFile, part, expectedSha256)
        var attempts = 0
        while (true) {
            attempts++
            if (resumeOffset == 0L) {
                part.delete()
                saveFullState(fullStateFile, expectedSha256)
            }

            val connection = openHttpConnection(
                url = url,
                rangeHeader = if (resumeOffset > 0L) "bytes=$resumeOffset-" else null
            )
            try {
                val code = connection.responseCode
                if (resumeOffset > 0L && code == HTTP_RANGE_NOT_SATISFIABLE) {
                    connection.disconnect()
                    if (part.isFile && computeFileSha256(part).equals(expectedSha256, ignoreCase = true)) {
                        fullStateFile.delete()
                        promotePartToDestination(part, destination)
                        val size = destination.length()
                        report(ApkDownloadProgress(1f, size, size, 0L, incremental = false))
                        return destination
                    }
                    onLog?.invoke("Stale partial file rejected with HTTP 416; restarting full download.")
                    part.delete()
                    fullStateFile.delete()
                    resumeOffset = 0L
                    if (attempts < 2) continue
                    throw UpdateDownloadException("Server returned HTTP $code.")
                }

                if (resumeOffset > 0L && code == HttpURLConnection.HTTP_PARTIAL) {
                    val contentRange = parseContentRange(connection.getHeaderField("Content-Range"))
                    if (contentRange != null && contentRange.start != resumeOffset) {
                        connection.disconnect()
                        part.delete()
                        fullStateFile.delete()
                        resumeOffset = 0L
                        if (attempts < 2) continue
                        throw UpdateDownloadException("Server returned mismatched Content-Range.")
                    }
                    val contentLength = connection.contentLengthLong.takeIf { it > 0L }
                    val totalBytes = contentRange?.total
                        ?: contentLength?.let { resumeOffset + it }
                    var copied = resumeOffset
                    var lastReportedBucket = -1

                    val reportProgress: (Boolean) -> Unit = { force ->
                        if (totalBytes != null && totalBytes > 0L) {
                            val bucket = ((copied * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            if (force || bucket != lastReportedBucket) {
                                lastReportedBucket = bucket
                                report(
                                    ApkDownloadProgress(
                                        fraction = (bucket / 100f).coerceIn(0f, 1f),
                                        downloadedBytes = copied,
                                        totalDownloadBytes = totalBytes,
                                        reusedBytes = 0L,
                                        incremental = false
                                    )
                                )
                            }
                        }
                    }
                    reportProgress(true)

                    connection.inputStream.use { input ->
                        FileOutputStream(part, true).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                if (Thread.currentThread().isInterrupted) {
                                    throw InterruptedIOException("Update download cancelled.")
                                }
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                copied += read
                                reportProgress(false)
                            }
                        }
                    }

                    val actualSha256 = computeFileSha256(part)
                    if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                        part.delete()
                        fullStateFile.delete()
                        throw UpdateDownloadException("Downloaded package failed checksum verification.")
                    }
                    fullStateFile.delete()
                    promotePartToDestination(part, destination)
                    val finalSize = destination.length()
                    report(ApkDownloadProgress(1f, finalSize, finalSize, 0L, incremental = false))
                    return destination
                }

                if (code != HttpURLConnection.HTTP_OK) {
                    if (!part.isFile || part.length() == 0L) {
                        part.delete()
                        fullStateFile.delete()
                    }
                    throw UpdateDownloadException("Server returned HTTP $code.")
                }

                return streamFullFromOpenConnection(
                    connection = connection,
                    destination = destination,
                    part = part,
                    fullStateFile = fullStateFile,
                    expectedSha256 = expectedSha256,
                    report = report
                )
            } catch (error: Throwable) {
                if (error is UpdateDownloadException && (!part.isFile || part.length() == 0L)) {
                    part.delete()
                    fullStateFile.delete()
                } else if (!part.isFile || part.length() == 0L) {
                    part.delete()
                    fullStateFile.delete()
                }
                throw error
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun streamFullFromOpenConnection(
        connection: HttpURLConnection,
        destination: File,
        part: File,
        fullStateFile: File,
        expectedSha256: String,
        report: (ApkDownloadProgress) -> Unit
    ): File {
        saveFullState(fullStateFile, expectedSha256)
        try {
            val totalBytes = connection.contentLengthLong.takeIf { it > 0L }
            val digest = MessageDigest.getInstance("SHA-256")
            var copied = 0L
            var lastReportedBucket = -1

            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        if (Thread.currentThread().isInterrupted) {
                            throw InterruptedIOException("Update download cancelled.")
                        }
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        copied += read
                        if (totalBytes != null) {
                            val bucket = ((copied * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            if (bucket != lastReportedBucket) {
                                lastReportedBucket = bucket
                                report(
                                    ApkDownloadProgress(
                                        fraction = (bucket / 100f).coerceIn(0f, 1f),
                                        downloadedBytes = copied,
                                        totalDownloadBytes = totalBytes,
                                        reusedBytes = 0L,
                                        incremental = false
                                    )
                                )
                            }
                        }
                    }
                }
            }

            val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                part.delete()
                fullStateFile.delete()
                throw UpdateDownloadException("Downloaded package failed checksum verification.")
            }
            fullStateFile.delete()
            promotePartToDestination(part, destination)
            report(ApkDownloadProgress(1f, copied, totalBytes ?: copied, 0L, incremental = false))
            return destination
        } finally {
            connection.disconnect()
        }
    }

    private fun openHttpConnection(url: String, rangeHeader: String?): HttpURLConnection =
        openConnection(url).apply {
            connectTimeout = timeoutMillis
            readTimeout = timeoutMillis
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", HttpUpdateFeedFetcher.USER_AGENT)
            if (rangeHeader != null) {
                setRequestProperty("Range", rangeHeader)
                setRequestProperty("Accept-Encoding", "identity")
            }
        }

    private fun promotePartToDestination(part: File, destination: File) {
        if (destination.exists() && !destination.delete()) {
            throw UpdateDownloadException("Could not replace the previous download.")
        }
        if (!part.renameTo(destination)) {
            part.copyTo(destination, overwrite = true)
            part.delete()
        }
    }

    private fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun loadDeltaState(
        stateFile: File,
        partFile: File,
        expectedSha256: String,
        expectedIndexSha256: String
    ): DeltaState? {
        if (!stateFile.isFile || !partFile.isFile) return null
        return try {
            val json = JSONObject(stateFile.readText(Charsets.UTF_8))
            val sha = json.optString("sha256").lowercase()
            val idxSha = json.optString("indexSha256").lowercase()
            val apkSize = json.optLong("apkSize", -1L)
            if (sha != expectedSha256 || idxSha != expectedIndexSha256.lowercase()) return null
            if (apkSize <= 0L || partFile.length() != apkSize) return null
            val reusedBytes = json.optLong("reusedBytes", -1L)
            val downloadBytes = json.optLong("downloadBytes", -1L)
            if (reusedBytes < 0L || downloadBytes < 0L || reusedBytes + downloadBytes != apkSize) {
                return null
            }
            val arr = json.optJSONArray("ranges") ?: return null
            val ranges = buildList {
                var prevEnd = 0L
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val start = obj.getLong("start")
                    val end = obj.getLong("end")
                    val cursor = obj.getLong("cursor")
                    if (start < prevEnd || end <= start || end > apkSize || cursor < start || cursor > end) {
                        return null
                    }
                    prevEnd = end
                    add(ApkDeltaByteRange(start = start, end = end, cursor = cursor))
                }
            }
            if (ranges.sumOf { it.length } != downloadBytes) return null
            DeltaState(
                sha256 = sha,
                indexSha256 = idxSha,
                apkSize = apkSize,
                reusedBytes = reusedBytes,
                downloadBytes = downloadBytes,
                ranges = ranges
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun saveDeltaState(stateFile: File, state: DeltaState) {
        val rangesJson = JSONArray().apply {
            state.ranges.forEach { range ->
                put(
                    JSONObject()
                        .put("start", range.start)
                        .put("end", range.end)
                        .put("cursor", range.cursor)
                )
            }
        }
        val json = JSONObject()
            .put("sha256", state.sha256)
            .put("indexSha256", state.indexSha256)
            .put("apkSize", state.apkSize)
            .put("reusedBytes", state.reusedBytes)
            .put("downloadBytes", state.downloadBytes)
            .put("ranges", rangesJson)
        stateFile.writeText(json.toString(), Charsets.UTF_8)
    }

    private fun loadFullResumeOffset(stateFile: File, partFile: File, expectedSha256: String): Long {
        if (!stateFile.isFile || !partFile.isFile) return 0L
        val length = partFile.length()
        if (length <= 0L) return 0L
        return try {
            val json = JSONObject(stateFile.readText(Charsets.UTF_8))
            if (json.optString("sha256").equals(expectedSha256, ignoreCase = true)) {
                length
            } else {
                0L
            }
        } catch (_: Exception) {
            0L
        }
    }

    private fun saveFullState(stateFile: File, expectedSha256: String) {
        val json = JSONObject().put("sha256", expectedSha256)
        stateFile.writeText(json.toString(), Charsets.UTF_8)
    }

    companion object {
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private const val STATE_FLUSH_INTERVAL_BYTES = 262_144L
        private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)

        internal fun partFileFor(destination: File): File =
            File(destination.parentFile, "${destination.name}.part")

        internal fun deltaStateFileFor(destination: File): File =
            File(destination.parentFile, "${destination.name}.delta-state.json")

        internal fun fullStateFileFor(destination: File): File =
            File(destination.parentFile, "${destination.name}.full-state.json")

        internal fun parseContentRange(raw: String?): ContentRangeHeader? {
            if (raw.isNullOrBlank()) return null
            val match = CONTENT_RANGE_REGEX.matchEntire(raw.trim()) ?: return null
            val start = match.groupValues[1].toLongOrNull() ?: return null
            val end = match.groupValues[2].toLongOrNull() ?: return null
            if (end < start) return null
            val totalRaw = match.groupValues[3]
            val total = if (totalRaw == "*") null else totalRaw.toLongOrNull() ?: return null
            if (total != null && end >= total) return null
            return ContentRangeHeader(start = start, end = end, total = total)
        }
    }
}
