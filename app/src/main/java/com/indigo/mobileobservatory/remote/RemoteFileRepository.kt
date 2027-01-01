package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.media.MediaEditRecipeStore
import com.indigo.mobileobservatory.media.MediaTrash
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.media.mediaDisplayRevision
import com.indigo.mobileobservatory.sequence.CompletedSequenceIndex
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.ui.screens.MEDIA_SEQUENCE_GROUP_SCOPE
import java.nio.file.Files
import java.io.File
import java.io.InputStream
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
    sequenceRuntime: (() -> SequenceRuntime?)? = null,
    private val excludedFiles: () -> List<File> = { emptyList() }
) {
    data class Entry(
        val id: String,
        val file: File,
        val name: String,
        val relativePath: String,
        val scope: String,
        val kind: String,
        val size: Long,
        val modifiedMs: Long,
        val archive: CompletedSequenceIndex.Group? = null,
        val contentRevision: String? = null
    )

    data class Page(
        val files: List<Entry>,
        val total: Int,
        val offset: Int,
        val limit: Int
    )

    data class TrashEntry(
        val id: String,
        val file: File,
        val name: String,
        val kind: String,
        val size: Long,
        val modifiedMs: Long,
        val expiresAtMs: Long?
    )

    data class TrashPage(
        val files: List<TrashEntry>,
        val total: Int,
        val offset: Int,
        val limit: Int
    )

    val completedSequences = CompletedSequenceIndex(capturesDir, sequenceRuntime, excludedFiles)
    private val sequenceRoot by lazy { capturesDir?.canonicalFile?.resolve("Sequences") }
    private val lock = Any()
    private var cachedAtMs = 0L
    private var cached = emptyList<Entry>()
    private val transientLock = Any()
    private val transientEntries = LinkedHashMap<String, TransientEntry>()

    private data class TransientEntry(val entry: Entry, val expiresAtMs: Long)

    fun list(
        scope: String?,
        offset: Int,
        limit: Int,
        query: String?,
        nowMs: Long = System.currentTimeMillis()
    ): Page {
        val normalizedScope = scope?.trim()?.lowercase().orEmpty()
        // The regular file snapshot must never contain a group or its members.
        // Add virtual entries only to this browser page, after active exclusions.
        val groups = if (SequenceFeature.ENABLED && normalizedScope in GROUP_SCOPES) {
            completedSequences.list().asSequence().map { group ->
                Entry(
                    id = group.id, file = File(group.id), name = group.name, relativePath = group.name,
                    scope = MEDIA_SEQUENCE_GROUP_SCOPE, kind = "SEQUENCE", size = 0,
                    modifiedMs = group.modifiedMs, archive = group
                )
            }
        } else emptySequence()
        val entries = snapshot(nowMs).asSequence() + groups
        val excluded = excludedPaths()
        val needle = query?.trim()?.lowercase().orEmpty()
        val filtered = entries.filter { entry ->
            val excludedOk = entry.archive != null || !isExcluded(entry.file, excluded)
            val scopeOk = when (normalizedScope) {
                "", "all" -> true
                "captures", "photos", "images" -> entry.scope == "captures" || entry.archive != null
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
            // Do not trust the directory snapshot for content. Only sample this requested page.
            files = filtered.drop(safeOffset).take(safeLimit).map { entry ->
                if (entry.archive != null) entry
                else entry.copy(contentRevision = entry.file.mediaDisplayRevision())
            },
            total = filtered.size,
            offset = safeOffset,
            limit = safeLimit
        )
    }

    fun find(id: String, nowMs: Long = System.currentTimeMillis()): Entry? {
        if (id.isBlank() || CompletedSequenceIndex.isGroupId(id)) return null
        transientEntry(id, nowMs)?.let { entry ->
            if (entry.file.isFile && !isSequenceMember(entry.file)) return entry
        }
        val excluded = excludedPaths()
        return snapshot(nowMs).firstOrNull {
            it.id == id && it.file.isFile && !isExcluded(it.file, excluded) && !isSequenceMember(it.file)
        }
    }

    fun isExcluded(file: File): Boolean = MediaUsageRegistry.overlaps(file, excludedFiles())

    private fun isSequenceMember(file: File): Boolean = runCatching {
        sequenceRoot?.let { file.canonicalFile.startsWith(it) } == true
    }.getOrDefault(true)

    fun listTrash(offset: Int, limit: Int, query: String?): TrashPage {
        val entries = trashSnapshot()
        val needle = query?.trim()?.lowercase().orEmpty()
        val filtered = entries.asSequence()
            .filter { needle.isEmpty() || it.name.lowercase().contains(needle) }
            .sortedWith(compareByDescending<TrashEntry> { it.modifiedMs }.thenBy { it.name })
            .toList()
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, 200)
        return TrashPage(
            files = filtered.drop(safeOffset).take(safeLimit),
            total = filtered.size,
            offset = safeOffset,
            limit = safeLimit
        )
    }

    fun findTrash(id: String): TrashEntry? =
        trashSnapshot().firstOrNull { it.id == id && it.file.exists() }

    // Both storage scopes share the local library's trash and retention worker.
    private val trashDir get() = recordingsDir?.resolve(".trash")?.takeUnless { Files.isSymbolicLink(it.toPath()) }

    fun moveToTrash(id: String, recipes: MediaEditRecipeStore) {
        val entry = find(id) ?: error("file not found")
        check(!entry.id.startsWith("t-")) { "file cannot be deleted" }
        check(!isExcluded(entry.file)) { "file is in use" }
        // Revalidate the original scope root and opaque ID against the current path.
        val managed = findByFile(entry.file, entry.scope)?.takeIf { it.id == id }
            ?: error("file is outside managed storage")
        val trash = trashDir ?: error("storage unavailable")
        check(MediaTrash.move(managed.file, trash, ::isExcluded, recipes)) { "file delete failed" }
        invalidate()
    }

    fun invalidate() {
        synchronized(lock) {
            cachedAtMs = 0
            cached = emptyList()
        }
    }

    fun findByFile(file: File, scope: String): Entry? {
        val root = when (scope) {
            "captures" -> capturesDir
            "recordings" -> recordingsDir
            else -> null
        } ?: return null
        val base = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return null
        if (!canonical.isFile || !canonical.path.startsWith(base.path + File.separator) ||
            isSequenceMember(canonical) || isExcluded(canonical)) return null
        val relative = canonical.relativeTo(base).invariantSeparatorsPath
        return Entry(
            id = stableId(scope, relative),
            file = canonical,
            name = canonical.name,
            relativePath = relative,
            scope = scope,
            kind = canonical.extension.uppercase(),
            size = canonical.length(),
            modifiedMs = canonical.lastModified()
        )
    }

    /**
     * Registers one short-lived solved frame for authenticated download.
     * Transient entries are never included in the file browser listing.
     */
    fun registerTransient(
        file: File,
        scope: String = "solve",
        nowMs: Long = System.currentTimeMillis()
    ): Entry? {
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return null
        if (!canonical.isFile || isSequenceMember(canonical)) return null
        val extension = canonical.extension.uppercase().ifBlank { "FITS" }
        val id = "t-" + java.util.UUID.randomUUID().toString().replace("-", "").take(24)
        val entry = Entry(
            id = id,
            file = canonical,
            name = canonical.name,
            relativePath = "$scope/${canonical.name}",
            scope = scope,
            kind = extension,
            size = canonical.length(),
            modifiedMs = canonical.lastModified()
        )
        synchronized(transientLock) {
            pruneTransient(nowMs)
            transientEntries[id] = TransientEntry(entry, nowMs + TRANSIENT_TTL_MS)
        }
        return entry
    }

    private fun transientEntry(id: String, nowMs: Long): Entry? = synchronized(transientLock) {
        pruneTransient(nowMs)
        transientEntries[id]?.entry
    }

    private fun pruneTransient(nowMs: Long) {
        val expired = transientEntries.values.filter { it.expiresAtMs <= nowMs }
        expired.forEach { item ->
            transientEntries.remove(item.entry.id)
            runCatching { item.entry.file.delete() }
        }
    }

    private fun excludedPaths(): List<String> =
        excludedFiles().mapNotNull { file ->
            runCatching { file.canonicalPath }.getOrNull()
        }

    private fun isExcluded(file: File, excluded: List<String>): Boolean {
        if (excluded.isEmpty()) return false
        val path = runCatching { file.canonicalPath }.getOrNull() ?: file.path
        return excluded.any { protectedPath ->
            if (path == protectedPath) return@any true
            val prefix = if (protectedPath.endsWith(File.separator)) {
                protectedPath
            } else {
                protectedPath + File.separator
            }
            path.startsWith(prefix)
        }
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
            .onEnter { dir ->
                !dir.name.startsWith('.') && dir != sequenceRoot && !Files.isSymbolicLink(dir.toPath())
            }
            .forEach { file ->
                if (!file.isFile || Files.isSymbolicLink(file.toPath())) return@forEach
                if (file.name.startsWith('.') || file.name.contains(".partial", ignoreCase = true)) {
                    return@forEach
                }
                val extension = file.extension.lowercase()
                if (extension !in ALLOWED_EXTENSIONS) return@forEach
                val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@forEach
                val basePrefix = base.path + File.separator
                if (!canonical.path.startsWith(basePrefix) || sequenceRoot?.let { canonical.startsWith(it) } == true) return@forEach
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

    private fun trashSnapshot(): List<TrashEntry> {
        val trash = trashDir ?: return emptyList()
        if (!trash.isDirectory) return emptyList()
        val base = runCatching { trash.canonicalFile }.getOrNull() ?: return emptyList()
        val basePrefix = base.path + File.separator
        return base.listFiles().orEmpty().mapNotNull { file ->
            if (file.name.startsWith('.') || file.extension.equals("json", true) ||
                file.name.endsWith(".fits.hdr", true) || file.name.endsWith(".solve.txt", true)
            ) return@mapNotNull null
            val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@mapNotNull null
            if (!canonical.path.startsWith(basePrefix)) return@mapNotNull null
            TrashEntry(
                id = stableId("trash", canonical.name),
                file = canonical,
                name = canonical.name,
                kind = if (canonical.isDirectory) "FITS" else canonical.extension.uppercase(),
                size = canonical.length(),
                modifiedMs = canonical.lastModified(),
                expiresAtMs = MediaTrash.expiresAtUtcMs(canonical)
            )
        }
    }

    companion object {
        private val GROUP_SCOPES = setOf("", "all", "captures", "photos", "images")
        private const val CACHE_TTL_MS = 2_000L
        private const val TRANSIENT_TTL_MS = 10 * 60_000L
        private val ALLOWED_EXTENSIONS = setOf(
            "jpg", "jpeg", "png", "webp", "fit", "fits", "fts", "ser", "pser", "mp4"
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
            "WEBP" -> "image/webp"
            "FIT", "FITS", "FTS" -> "application/fits"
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
                    .put("modifiedMs", entry.modifiedMs)
                    .putOpt("contentRevision", entry.contentRevision)
                    .putOpt("archive", entry.archive?.let {
                        JSONObject().put("run", it.id).put("count", it.count).put("revision", it.revision)
                    }))
            }
            return JSONObject()
                .put("ok", true)
                .put("total", page.total)
                .put("offset", page.offset)
                .put("limit", page.limit)
                .put("files", files)
                .toString()
        }

        fun trashPageJson(page: TrashPage): String {
            val files = JSONArray()
            page.files.forEach { entry ->
                files.put(JSONObject()
                    .put("id", entry.id)
                    .put("name", entry.name)
                    .put("relativePath", entry.name)
                    .put("scope", "trash")
                    .put("kind", entry.kind)
                    .put("size", entry.size)
                    .put("modifiedMs", entry.modifiedMs)
                    .put("expiresAtMs", entry.expiresAtMs ?: JSONObject.NULL))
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

internal fun remoteTrashRestoreFallback(
    entry: RemoteFileRepository.TrashEntry,
    recordingsDir: File?,
    capturesDir: File?
): File? = when (entry.kind.uppercase()) {
    "SER", "PSER", "MP4" -> recordingsDir?.resolve(entry.kind.uppercase())
    "FIT", "FITS", "FTS" -> {
        val root = if (entry.name.startsWith("stack-", ignoreCase = true)) capturesDir else recordingsDir
        root?.resolve("FITS")
    }
    "JPG", "JPEG", "PNG", "WEBP" -> capturesDir?.resolve("JPG")
    else -> capturesDir?.resolve("JPG")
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

data class RemoteImportResult(
    val status: Int,
    val json: String
)

interface RemoteMediaImportPort {
    fun importRemoteMedia(
        context: RemoteRequestContext,
        name: String,
        mime: String?,
        length: Long,
        input: InputStream
    ): RemoteImportResult
}
