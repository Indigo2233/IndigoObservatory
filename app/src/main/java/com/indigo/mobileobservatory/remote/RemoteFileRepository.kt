package com.indigo.mobileobservatory.remote

import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bounded view of the Host's media directories. Clients reference files by an
 * opaque id derived from scope and relative path; they never supply paths.
 */
internal class RemoteFileRepository(
    private val capturesDir: File?,
    private val recordingsDir: File?,
    private val excludedFile: () -> File? = { null }
) {
    data class Entry(
        val id: String,
        val file: File,
        val name: String,
        val relativePath: String,
        val scope: String,
        val kind: String,
        val size: Long,
        val modifiedMs: Long
    )

    data class Page(
        val files: List<Entry>,
        val total: Int,
        val offset: Int,
        val limit: Int
    )

    private val lock = Any()
    private var cachedAtMs = 0L
    private var cached = emptyList<Entry>()

    fun list(
        scope: String?,
        offset: Int,
        limit: Int,
        query: String?,
        nowMs: Long = System.currentTimeMillis()
    ): Page {
        val entries = snapshot(nowMs)
        val excluded = excludedPath()
        val normalizedScope = scope?.trim()?.lowercase().orEmpty()
        val needle = query?.trim()?.lowercase().orEmpty()
        val filtered = entries.asSequence().filter { entry ->
            val excludedOk = !isExcluded(entry.file, excluded)
            val scopeOk = when (normalizedScope) {
                "", "all" -> true
                "captures", "photos", "images" -> entry.scope == "captures"
                "recordings", "videos" -> entry.scope == "recordings"
                "stack" -> entry.name.startsWith("stack-", ignoreCase = true)
                else -> false
            }
            val queryOk = needle.isEmpty() ||
                entry.name.lowercase().contains(needle) ||
                entry.relativePath.lowercase().contains(needle)
            excludedOk && scopeOk && queryOk
        }.sortedWith(compareByDescending<Entry> { it.modifiedMs }.thenBy { it.name })
            .toList()
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, 200)
        return Page(
            files = filtered.drop(safeOffset).take(safeLimit),
            total = filtered.size,
            offset = safeOffset,
            limit = safeLimit
        )
    }

    fun find(id: String, nowMs: Long = System.currentTimeMillis()): Entry? {
        if (id.isBlank()) return null
        val excluded = excludedPath()
        return snapshot(nowMs).firstOrNull {
            it.id == id && it.file.isFile && !isExcluded(it.file, excluded)
        }
    }

    private fun excludedPath(): String? =
        runCatching { excludedFile()?.canonicalPath }.getOrNull()

    private fun isExcluded(file: File, excluded: String?): Boolean {
        if (excluded == null) return false
        if (file.path == excluded) return true
        val prefix = if (excluded.endsWith(File.separator)) excluded else excluded + File.separator
        return file.path.startsWith(prefix)
    }

    private fun snapshot(nowMs: Long): List<Entry> = synchronized(lock) {
        if (cached.isNotEmpty() && nowMs - cachedAtMs in 0..CACHE_TTL_MS) return cached
        val result = ArrayList<Entry>()
        collect(capturesDir, "captures", result)
        collect(recordingsDir, "recordings", result)
        cached = result
        cachedAtMs = nowMs
        result
    }

    private fun collect(root: File?, scope: String, out: MutableList<Entry>) {
        if (root == null || !root.isDirectory) return
        val base = runCatching { root.canonicalFile }.getOrNull() ?: return
        base.walkTopDown()
            .onEnter { dir -> dir.name != ".trash" && !dir.name.startsWith('.') }
            .forEach { file ->
                if (!file.isFile) return@forEach
                if (file.name.startsWith('.') || file.name.contains(".partial", ignoreCase = true)) {
                    return@forEach
                }
                val extension = file.extension.lowercase()
                if (extension !in ALLOWED_EXTENSIONS) return@forEach
                val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@forEach
                val basePrefix = base.path + File.separator
                if (!canonical.path.startsWith(basePrefix)) return@forEach
                val relative = canonical.relativeTo(base).invariantSeparatorsPath
                out += Entry(
                    id = stableId(scope, relative),
                    file = canonical,
                    name = canonical.name,
                    relativePath = relative,
                    scope = scope,
                    kind = extension.uppercase(),
                    size = canonical.length(),
                    modifiedMs = canonical.lastModified()
                )
            }
    }

    companion object {
        private const val CACHE_TTL_MS = 2_000L
        private val ALLOWED_EXTENSIONS = setOf(
            "jpg", "jpeg", "png", "fit", "fits", "ser", "pser", "mp4"
        )

        private fun stableId(scope: String, relativePath: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("indigo-remote-file\n$scope\n$relativePath".toByteArray(Charsets.UTF_8))
            val hex = digest.take(12).joinToString("") { "%02x".format(it) }
            return "f-$hex"
        }

        fun mimeType(kind: String): String = when (kind.uppercase()) {
            "JPG", "JPEG" -> "image/jpeg"
            "PNG" -> "image/png"
            "FIT", "FITS" -> "application/fits"
            "SER" -> "application/x-ser"
            "PSER" -> "application/x-pser"
            "MP4" -> "video/mp4"
            else -> "application/octet-stream"
        }

        fun pageJson(page: Page): String {
            val files = JSONArray()
            page.files.forEach { entry ->
                files.put(JSONObject()
                    .put("id", entry.id)
                    .put("name", entry.name)
                    .put("relativePath", entry.relativePath)
                    .put("scope", entry.scope)
                    .put("kind", entry.kind)
                    .put("size", entry.size)
                    .put("modifiedMs", entry.modifiedMs))
            }
            return JSONObject()
                .put("ok", true)
                .put("total", page.total)
                .put("offset", page.offset)
                .put("limit", page.limit)
                .put("files", files)
                .toString()
        }
    }
}

data class RemoteFileDownload(
    val file: File,
    val mimeType: String,
    val downloadName: String
)

internal interface RemoteFilePort {
    fun listRemoteFiles(
        context: RemoteRequestContext,
        scope: String?,
        offset: Int,
        limit: Int,
        query: String?
    ): String

    fun openRemoteFile(context: RemoteRequestContext, id: String): RemoteFileDownload?
}
