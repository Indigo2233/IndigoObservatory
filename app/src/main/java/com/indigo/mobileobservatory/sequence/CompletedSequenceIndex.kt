package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.media.MediaImageFitsCodec
import com.indigo.mobileobservatory.media.MediaImageWindow
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.quality.starRevision
import com.indigo.mobileobservatory.quality.fitsObservedAt
import com.indigo.mobileobservatory.quality.recordingRevision
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

/**
 * A separate, read-only namespace. Nothing here is a VideoFileInfo or an input
 * to rename, trash, batch export or the FITS recording editor. Call on IO.
 */
internal class CompletedSequenceIndex(
    private val capturesDir: File?,
    private val sequenceRuntime: (() -> SequenceRuntime?)? = null,
    private val excludedFiles: () -> List<File> = { emptyList() }
) {
    data class Group(
        val id: String,
        val name: String,
        val count: Int,
        val modifiedMs: Long,
        val revision: Long,
        val originalPhase: String? = null
    ) {
        val historyOnly: Boolean get() = originalPhase != null && originalPhase in RECOVERABLE
    }

    private data class Ownership(
        val runtime: SequenceRuntime?,
        val excluded: List<File>,
        val attached: File?
    ) {
        fun mayReadCheckpoint(directory: File) = runtime != null && directory != attached
    }

    private data class Stamp(val directory: String, val manifest: String?)
    private data class Cover(val name: String, val revision: String)
    private data class Record(
        val group: Group,
        val directory: File,
        val stamp: Stamp,
        val cover: Cover?,
        val loose: List<SessionFrame>? = null,
        val recovered: List<SessionFrame> = emptyList()
    )

    // Reuse the lightweight descriptors across searches. Only a requested
    // archive retains full measurement data. Grid covers never populate it.
    @Volatile private var listed = emptyMap<String, Record>()
    private var opened: SequenceFrameArchive? = null
    private val browseLock = Any()
    private val openLock = Any()

    fun list(): List<Group> = synchronized(browseLock) {
        val root = sequenceRoot()
        val directories = root?.listFiles().orEmpty()
        val before = if (directories.isEmpty()) null else ownership()
        if (before == null) {
            listed = emptyMap()
            return emptyList()
        }
        val previous = listed.values.associateBy { it.directory }
        val records = directories.mapNotNull { directory ->
            try {
                val version = stamp(directory, root, before.excluded) ?: return@mapNotNull null
                val snapshots = before.mayReadCheckpoint(directory)
                val cached = previous[directory]
                if (cached != null && cached.stamp == version && cached.cover?.let {
                        readableMember(directory, it.name)?.starRevision() == it.revision
                    } != false) {
                    return@mapNotNull cached.takeIf { snapshots || !it.group.historyOnly }
                }
                val entry = if (version.manifest != null) {
                    readManifest(directory, version, snapshots) { document, rows, names ->
                        descriptor(directory, version, document, rows, names)
                    }
                } else {
                    looseFiles(directory, version)
                }
                entry?.takeIf { stamp(directory, root, before.excluded) == version }
            } catch (_: Exception) {
                // A partial, malformed or concurrently removed session cannot
                // turn into a generic directory or suppress other groups.
                null
            }
        }
        // A run may have started or been restored during a slow directory scan.
        val after = ownership()
        val safe = when (after) {
            null -> emptyList()
            before -> records
            else -> records.filter { record ->
                (!record.group.historyOnly || after.mayReadCheckpoint(record.directory)) &&
                    stamp(record.directory, root, after.excluded) == record.stamp
            }
        }
        listed = safe.associateBy { it.group.id }
        safe.map { it.group }
    }

    fun isCurrent(safeGroupId: String): Boolean = current(safeGroupId) != null

    /** A review never adopts a new member by position. Keep the original folder,
     * ownership and manifest pinned but let the review report individual missing files. */
    fun reviewGuard(archive: SequenceFrameArchive): () -> Boolean {
        require(isReviewGroupId(archive.runId))
        val record = requireNotNull(current(archive.runId))
        val directory = record.directory
        require(directory == archive.directory && record.group.revision == archive.revision)
        val identity = requireNotNull(directory.recordingRevision(includeContents = false))
        val manifest = record.stamp.manifest
        return {
            val access = ownership()
            access != null && directory.recordingRevision(includeContents = false) == identity &&
                stamp(directory, sequenceRoot(), access.excluded)?.let { it.manifest == manifest } == true
        }
    }

    /** Never interpret an opaque group ID as a relative or absolute path. */
    fun resolve(safeGroupId: String, keepReading: () -> Boolean = { true }): SequenceFrameArchive? = synchronized(openLock) {
        if (!keepReading()) return null
        val record = current(safeGroupId) ?: return null
        val group = record.group
        opened?.takeIf { it.runId == group.id && it.revision == group.revision }?.let { return it }
        val frames = try {
            record.loose ?: readManifest(record.directory, record.stamp, group.historyOnly) { _, rows, _ ->
                val result = ArrayList<SessionFrame>(group.count)
                rows.mapIndexedTo(result) { index, row ->
                    // Only consult the caller's job here. Do not revalidate ownership per file.
                    if (index % 32 == 0 && !keepReading()) return@readManifest null
                    val name = row.getString("name")
                    val file = readableMember(record.directory, name)
                    row.sessionFrame(file).let { frame ->
                        if (row.isNull("frameId")) frame.copy(frameId = memberId(group.id, name)) else frame
                    }
                }
                if (record.recovered.isNotEmpty()) result.addAll(record.recovered)
                result
            }
        } catch (_: Exception) {
            null
        } ?: return null
        if (frames.size != group.count || !keepReading() || current(safeGroupId) !== record) return null
        SequenceFrameArchive(group.id, record.directory, group.revision, frames).also { opened = it }
    }

    fun resolveCover(safeGroupId: String): File? {
        val record = current(safeGroupId) ?: return null
        val cover = record.cover ?: return null
        return readableMember(record.directory, cover.name)?.takeIf { it.starRevision() == cover.revision }
    }

    private fun current(id: String): Record? {
        if (!isGroupId(id)) return null
        val record = listed[id] ?: return null
        val access = ownership() ?: return null
        if (record.group.historyOnly && !access.mayReadCheckpoint(record.directory)) return null
        val stamp = stamp(record.directory, sequenceRoot(), access.excluded)
        return record.takeIf { stamp == it.stamp }
    }

    private fun sequenceRoot(): File? = runCatching {
        val root = capturesDir?.canonicalFile?.resolve("Sequences") ?: return null
        root.takeIf { it.isDirectory && !Files.isSymbolicLink(it.toPath()) && it.canonicalFile == it }
    }.getOrNull()

    // Do not infer ownership from the on-disk phase or a directory's age.
    // The local runtime protects its active session and the newest restorable
    // checkpoint before the editor has opened. The archive protects a published
    // snapshot while its ownership is changing. Never create a runtime here.
    private fun ownership(): Ownership? = try {
        val runtime = sequenceRuntime?.invoke()
        val excluded = (excludedFiles() + listOfNotNull(runtime?.activeSessionDirectory()))
            .distinct().map { it.canonicalFile }
        Ownership(runtime, excluded, runtime?.archive?.value?.directory?.canonicalFile)
    } catch (_: Exception) {
        // During a storage transition the owning directory may be unavailable.
        null
    }

    private fun stamp(directory: File, root: File?, excluded: List<File>): Stamp? = runCatching {
        if (root == null || directory.parentFile != root || !visible(directory.name) ||
            excluded.any { directory.startsWith(it) || it.startsWith(directory) }) return null
        val attr = Files.readAttributes(directory.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (!attr.isDirectory || !directory.canRead() || directory.canonicalFile != directory) return null
        val manifest = directory.resolve("session.json")
        val revision = if (Files.notExists(manifest.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.notExists(directory.resolve("exposure-starts.json").toPath(), LinkOption.NOFOLLOW_LINKS)) return null
            null
        } else {
            manifest.starRevision() ?: return null
        }
        Stamp("${attr.fileKey()}:${attr.creationTime()}:${attr.lastModifiedTime()}", revision)
    }.getOrNull()

    private fun <T> readManifest(
        directory: File,
        stamp: Stamp,
        allowSnapshot: Boolean,
        consume: (JSONObject, List<JSONObject>, Set<String>) -> T?
    ): T? {
        val manifest = directory.resolve("session.json")
        if (stamp.manifest == null || manifest.length() !in 1L..MAX_MANIFEST_BYTES) return null
        val document = MediaUsageRegistry.acquire(manifest, waitForExclusive = false).use {
            if (manifest.starRevision() != stamp.manifest) return null
            val parsed = JSONObject(manifest.readText())
            if (manifest.starRevision() != stamp.manifest) return null
            parsed
        }
        val phase = document.optString("phase")
        if (phase !in TERMINAL && !(allowSnapshot && phase in RECOVERABLE)) return null
        val frames = document.optJSONArray("frames") ?: return null
        val names = HashSet<String>()
        val ids = HashSet<String>()
        val rows = ArrayList<JSONObject>()
        for (i in 0 until frames.length()) {
            val row = frames.optJSONObject(i) ?: continue
            val name = row.optString("name")
            if (!memberName(name)) continue
            // Ambiguous identities cannot be used to hand a selected frame
            // back to a caller. A malformed manifest is never a loose folder.
            if (!names.add(name)) return null
            // A malformed entry is still listed. Never reclassify it as a FITS
            // committed between the last exposure and a checkpoint replacement.
            if (!row.optDouble("exposureSeconds").isFinite()) continue
            if (!row.isNull("frameId")) {
                val id = row.getString("frameId")
                if (!FRAME_ID.matches(id) || !ids.add(id)) return null
            }
            rows.add(row)
        }
        return if (rows.isEmpty() && phase in TERMINAL) null else consume(document, rows, names)
    }

    private fun descriptor(
        directory: File,
        stamp: Stamp,
        document: JSONObject,
        rows: List<JSONObject>,
        listedNames: Set<String>
    ): Record? {
        val manifest = directory.resolve("session.json")
        val phase = document.getString("phase")
        val snapshot = phase in RECOVERABLE
        // A completed FITS can have been atomically renamed just before a
        // process exit interrupted the manifest replacement. Preserve it as
        // read-only history, never as an inferred review or stacking input.
        val recovered = if (snapshot) unlistedFiles(directory, listedNames) else emptyList()
        if (rows.isEmpty() && recovered.isEmpty()) return null
        val identity = digest(directory.name + "\n" + stamp.manifest)
        val title = document.optJSONObject("sequence")?.optString("Name")?.trim()
            ?.takeIf { it.isNotBlank() && it.length <= 120 && it.none(::unsafeCharacter) }
            ?: rows.firstOrNull()?.getString("name") ?: recovered.first().name
        val time = manifest.lastModified()
        val date = DATE.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))
        // Sample only a bounded number of covers, never the entire manifested run.
        val cover = rows.asSequence().take(4).firstNotNullOfOrNull { row ->
            val name = row.getString("name")
            val file = readableMember(directory, name) ?: return@firstNotNullOfOrNull null
            val revision = file.starRevision() ?: return@firstNotNullOfOrNull null
            val expected = row.optJSONObject("acquisition")?.optString("revision").orEmpty()
            if (expected.isNotBlank() && expected != revision) null else Cover(name, revision)
        } ?: recovered.firstOrNull()?.let { Cover(it.name, requireNotNull(it.acquisition?.revision)) }
        val revision = revision(identity, stamp, cover)
        val id = if (snapshot) "sg-h-$identity" else "sg-$identity"
        val group = Group(id, "$date · $title", rows.size + recovered.size, time, revision, phase)
        return Record(group, directory, stamp, cover, recovered = recovered)
    }

    private fun unlistedFiles(directory: File, listedNames: Set<String>? = null): List<SessionFrame> {
        val names = directory.list()?.asSequence() ?: return emptyList()
        return readUnlistedFrames(directory, names.filterNot { listedNames?.contains(it) == true },
            requireExposure = listedNames != null)
    }

    private fun looseFiles(directory: File, stamp: Stamp): Record? {
        val frames = unlistedFiles(directory)
        val first = frames.firstOrNull() ?: return null
        val identity = digest(directory.name + "\n" + frames.joinToString("\n") { it.frameId })
        val cover = Cover(first.name, requireNotNull(first.acquisition?.revision))
        val group = Group("sg-$identity", first.name, frames.size,
            frames.last().capturedAtMillis ?: 0L, revision(identity, stamp, cover))
        return Record(group, directory, stamp, cover, frames)
    }

    companion object {
        private const val MAX_MANIFEST_BYTES = 16L * 1024 * 1024
        private val TERMINAL = setOf("Completed", "Stopped", "Failed")
        private val RECOVERABLE = setOf("Running", "Paused", "Interrupted")
        private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
        private val GROUP_ID = Regex("sg-(?:h-)?[0-9a-f]{32}")
        private val FRAME_ID = Regex("[a-zA-Z0-9_-]{1,96}")
        fun isGroupId(id: String): Boolean = GROUP_ID.matches(id)
        fun isReviewGroupId(id: String): Boolean = isGroupId(id) && !id.startsWith("sg-h-")

        private fun visible(name: String): Boolean = !name.startsWith('.') && !name.contains(".partial", true)
        private fun unsafeCharacter(ch: Char) = ch == '/' || ch == '\\' || ch == ':' || ch.isISOControl()
        private fun memberName(name: String): Boolean = visible(name) && name.length <= 255 &&
            name.endsWith(".fits", ignoreCase = true) && name.none(::unsafeCharacter)

        internal fun readableMember(directory: File, name: String): File? {
            if (!memberName(name)) return null
            return runCatching { sequenceMember(directory, name)?.takeIf { it.canRead() } }.getOrNull()
        }

        // Both the latest interrupted run and older groups can contain a FITS
        // renamed just before a crash. Validate its full primary image extent
        // without a pixel scan. Only loose, pre-manifest folders may lack exposure.
        internal fun readUnlistedFrames(
            directory: File, names: Sequence<String>, requireExposure: Boolean = true
        ): List<SessionFrame> {
            return names.mapNotNull { name ->
                val file = readableMember(directory, name) ?: return@mapNotNull null
                val revision = file.starRevision() ?: return@mapNotNull null
                val header = try {
                    MediaUsageRegistry.acquire(file, waitForExclusive = false).use {
                        MediaImageFitsCodec.open(file, MediaImageWindow(0f, 1f)).use { it.header }
                    }
                } catch (_: Exception) {
                    return@mapNotNull null
                }
                if (file.starRevision() != revision) return@mapNotNull null
                val exposure = (header["EXPOSURE"] ?: header["EXPTIME"])?.toDoubleOrNull()?.takeIf(Double::isFinite)
                if (requireExposure && exposure == null) return@mapNotNull null
                SessionFrame(
                    name = file.name, filter = header["FILTER"], exposureSeconds = exposure ?: 0.0, hfr = null,
                    frameId = memberId(directory.name, file.name + "\n" + revision),
                    capturedAtMillis = header.fitsObservedAt()?.first ?: file.lastModified(), measurement = "unmeasured",
                    imageType = header["IMAGETYP"] ?: "UNKNOWN", acquisition = FrameAcquisition(revision = revision)
                )
            }.sortedWith(compareBy<SessionFrame> { it.capturedAtMillis }.thenBy { it.name }).toList()
        }

        private fun memberId(group: String, name: String) = "sf-" + digest("$group\n$name")
        private fun revision(identity: String, stamp: Stamp, cover: Cover?): Long =
            digest("$identity\n$stamp\n$cover").take(12).toLong(16)

        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    }
}
