package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.camera.CameraPreviewSettings
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.recording.MediaCategory
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.remote.RemoteFileRepository
import com.indigo.mobileobservatory.sequence.CompletedSequenceIndex
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.sequence.SequenceFrameArchive
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import org.json.JSONObject

/** A previously measured frame needs no second read of the entire FITS just to show
 * HFR beside the nine tiles. Never mix saved, provisional and legacy measurements. */
internal fun inspectionSummary(status: String, hfr: Double?, stars: Int?, coverage: Int?): JSONObject? {
    if (stars == null || stars < 0 || status !in setOf("valid", "few")) return null
    if (status == "valid" && (hfr == null || !hfr.isFinite() || hfr <= 0 || stars < 3)) return null
    return JSONObject().put("status", if (status == "few") "few_stars" else "valid")
        .put("validStars", stars).put("coverage", coverage?.takeIf { it in 0..9 })
        .put("hfr", hfr?.takeIf { status == "valid" })
}

/** Exactly one source at a time. A preview frame may own a disposable file.
 * Ordinary media and saved sequence frames are never copied or deleted here. */
internal class InspectionFile(
    val file: File,
    val label: String = file.name,
    val member: Int = 0,
    val count: Int = 1,
    val cropped: Boolean = false,
    val summary: JSONObject? = null,
    val stamp: String? = null,
    val focusScan: String? = null,
    val previewOnly: Boolean = false,
    val rotation: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val settings: CameraPreviewSettings = CameraPreviewSettings(),
    val sourceCurrent: () -> Boolean,
    expectedRevision: String? = null,
    private val dispose: () -> Unit = {}
) : AutoCloseable {
    // Match the revision supplied by the review before taking a lease. Subsequent
    // matches() only need one fingerprint, even for thumbnails and review pins.
    val revision = requireNotNull(file.starRevision()).also {
        check(expectedRevision == null || it == expectedRevision) { "source_changed" }
    }
    // Serialized by the frame service. A covered Android activity keeps the immutable
    // identifier, not a lease blocking media cleanup or another editor.
    private fun acquire() = MediaUsageRegistry.acquire(listOfNotNull(file.parentFile, file), waitForExclusive = false)
    private var lease: AutoCloseable? = acquire()
    fun matches() = sourceCurrent() && file.starRevision() == revision
    fun reacquire() {
        if (lease != null) return
        val held = acquire()
        try {
            check(matches()) { "source_changed" }
            lease = held
        } finally {
            if (lease == null) held.close()
        }
    }
    fun pause() {
        lease?.close()
        lease = null
    }
    override fun close() {
        try { pause() } finally { dispose() }
    }
}

internal val inspectableExtensions = setOf("fit", "fits", "fts", "jpg", "jpeg", "png", "webp")

/** Index local FITS sets in the same order as the existing player, excluding transient artifacts. */
internal fun inspectionMembers(directory: File): List<File> = MediaLibrary.fitsRecordingMembers(directory)

/** Only local playback can supply a snapshot. A changed index must never silently select its new occupant. */
internal fun matchesInspectionOriginal(
    file: File, parameters: Map<String, String>, remote: Boolean
): Boolean {
    if ("expectedName" !in parameters && "expectedRevision" !in parameters) return true
    return !remote && parameters["expectedName"] == file.name &&
        parameters["expectedRevision"]?.let { it.isNotBlank() && it == file.starRevision() } == true
}

/** A local recording is bound to the directory itself as well as the selected image. */
internal fun File.recordingRevision(includeContents: Boolean = true): String? = try {
    val attr = Files.readAttributes(toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    when {
        !attr.isDirectory -> null
        includeContents -> listOf(attr.fileKey(), attr.creationTime(), attr.lastModifiedTime()).joinToString(":")
        // A review pins individual members. Removing one must not invalidate its siblings.
        // Some Unix providers synthesize creationTime from mtime. Prefer the directory key.
        else -> listOf(canonicalPath, attr.fileKey() ?: attr.creationTime()).joinToString(":")
    }
} catch (_: Exception) {
    null
}

/** Playback already sorted the recording on IO. Resolve one pinned name without walking the
 * directory again. Only callers without a snapshot need the original index-based lookup. */
internal fun openSavedInspection(
    source: File, q: Map<String, String>, remote: Boolean, available: (File) -> Boolean
): InspectionFile? {
    val selection = if ("member" in q) q["member"]?.toIntOrNull() ?: return null else 0
    val modified = source.lastModified()
    if ("modified" in q && modified != q["modified"]?.toLongOrNull()) return null
    val member: File
    val count: Int
    val folderRevision: String?
    if (source.isDirectory) {
        if (remote) return null
        folderRevision = source.recordingRevision() ?: return null
        if ("expectedName" in q || "expectedRevision" in q || "expectedDirectory" in q || "expectedCount" in q) {
            if ("modified" !in q || q["expectedDirectory"] != folderRevision || "expectedRevision" !in q) return null
            count = q["expectedCount"]?.toIntOrNull() ?: return null
            if (selection !in 0 until count) return null
            val name = q["expectedName"] ?: return null
            if (name.startsWith('.') || name.contains(".partial", true) ||
                name.any { it == '/' || it == '\\' || it == ':' || it == '\u0000' }) return null
            member = source.resolve(name)
            if (member.extension.lowercase() !in MediaCategory.FITS.extensions ||
                Files.isSymbolicLink(member.toPath()) || member.canonicalFile.parentFile != source.canonicalFile) return null
        } else {
            val files = inspectionMembers(source)
            member = files.getOrNull(selection) ?: return null
            count = files.size
        }
    } else {
        if (selection != 0 || "expectedDirectory" in q || "expectedCount" in q) return null
        folderRevision = null
        member = source
        count = 1
    }
    if (!available(member) || !matchesInspectionOriginal(member, q, remote)) return null
    val canonical = member.canonicalFile
    return InspectionFile(member, member = selection, count = count, sourceCurrent = {
        member.canonicalFile == canonical && source.lastModified() == modified &&
            (folderRevision == null || source.recordingRevision() == folderRevision) && available(member)
    }).also { pinned ->
        if (q["expectedRevision"]?.let { it != pinned.revision } == true ||
            q["contentRevision"]?.let { it != pinned.revision } == true) {
            pinned.close()
            return null
        }
    }
}

private val frameClock = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
internal fun previewFrameLabel(frameId: Long, received: Long): String =
    "#$frameId · " + frameClock.format(java.time.Instant.ofEpochMilli(received).atZone(java.time.ZoneId.systemDefault()))

internal class InspectionSources(
    val vm: CameraViewModel,
    private val remote: RemoteFileRepository? = null
) {
    val groups get() = remote?.completedSequences ?: vm.completedSequences

    fun archive(id: String, keepReading: () -> Boolean = { true }): SequenceFrameArchive? = when {
        CompletedSequenceIndex.isGroupId(id) -> groups.resolve(id, keepReading)
        SequenceFeature.ENABLED -> vm.sequenceRuntime.localArchive()?.takeIf { it.runId == id }
        else -> null
    }

    fun saved(id: String): File? {
        if (remote == null) return File(id).takeIf { it.isAbsolute }
        // Never interpret a remote identifier as a path, even when a cached entry disappears.
        val entry = remote.find(id) ?: return null
        if (entry.scope != "captures" && entry.scope != "recordings") return null
        val file = entry.file
        return file.takeIf { it.isFile && it.length() == entry.size && it.lastModified() == entry.modifiedMs &&
            !Files.isSymbolicLink(it.toPath()) && remote.findByFile(it, entry.scope)?.id == id }
    }

    fun available(file: File): Boolean {
        if (file.extension.lowercase() !in inspectableExtensions || !file.isFile ||
            Files.isSymbolicLink(file.toPath())) return false
        val path = file.canonicalFile
        if (remote?.isExcluded(path) == true) return false
        if (vm.getActiveRecordingFile()?.let { path.startsWith(it.canonicalFile) } == true) return false
        if (vm.getActiveSequenceSessionDirectory()?.let { path.startsWith(it.canonicalFile) } == true) return false
        return true
    }

    suspend fun open(q: Map<String, String>, current: () -> Boolean): InspectionFile? {
        if (!current()) return null
        return when (q["source"]) {
            "live" -> {
                val linked = vm.currentFocusLink()
                val frame = vm.inspectionFrame(current) ?: return null
                try {
                    check(current())
                    InspectionFile(
                        frame.file, previewFrameLabel(frame.frameId, frame.capturedAtMs),
                        cropped = frame.cropped, previewOnly = frame.previewOnly,
                        stamp = if (frame.previewOnly) frame.subframe?.let {
                            reviewId(it.roi.x, it.roi.y, it.scale)
                        } else null,
                        focusScan = linked?.takeIf { it === vm.currentFocusLink() }?.id,
                        rotation = vm.rotation.value, flipH = vm.flipH.value, flipV = vm.flipV.value,
                        settings = vm.cameraPreviewSettings().copy(focusAssist = false), sourceCurrent = { true },
                        dispose = frame::close
                    )
                } catch (failure: Throwable) {
                    frame.close()
                    throw failure
                }
            }
            "sequence" -> {
                val run = q["run"] ?: return null
                val id = q["frame"] ?: return null
                val job = currentCoroutineContext().job
                val group = archive(run) { job.isActive } ?: return null
                val file = group.resolve(id) ?: return null
                val saved = group.frames.first { it.frameId == id }
                val meta = saved.acquisition
                val summary = if (saved.measurementVersion == StarQualityReader.VERSION)
                    inspectionSummary(saved.measurement, saved.hfr, saved.starCount, saved.quality?.coverage) else null
                InspectionFile(file, summary = summary, focusScan = meta?.focusScan,
                    cropped = meta?.cropped == true || (meta?.roiX ?: 0) > 0 || (meta?.roiY ?: 0) > 0,
                    sourceCurrent = { archive(run)?.resolve(id) == file })
            }
            "saved" -> {
                val id = q["id"] ?: return null
                val file = saved(id) ?: return null
                openSavedInspection(file, q, remote != null) { member ->
                    available(member) && (member == file ||
                        vm.getActiveRecordingFile()?.canonicalFile?.startsWith(file.canonicalFile) != true)
                }
            }
            else -> null
        }
    }
}
