package com.indigo.mobileobservatory.recording

import com.indigo.mobileobservatory.media.MediaLineage
import com.indigo.mobileobservatory.sequence.CompletedSequenceIndex
import java.io.File
import java.io.IOException
import java.nio.file.Files

data class VideoFileInfo(
    val file: File,
    val name: String,
    val size: Long,
    val format: String,
    val modifiedMs: Long? = null
)

enum class MediaCategory(val extensions: List<String>) {
    RECENT(emptyList()),
    PHOTOS(emptyList()),
    VIDEOS(emptyList()),
    SER_PSER(listOf("ser", "pser")),
    STACK_RESULTS(listOf("png", "fit", "fits")),
    MP4(listOf("mp4")),
    FITS(listOf("fit", "fits")),
    JPG(listOf("jpg", "jpeg", "png"))
}

/** App-owned media locations shared by the player and stacking picker.
 * File-system work is synchronous: UI callers must use Dispatchers.IO.
 */
object MediaLibrary {
    /** Browser categories keep stills, recording sessions and stack outputs separate. */
    fun browse(recordingsDir: File?, capturesDir: File?, category: MediaCategory,
               excludeFile: File? = null): List<VideoFileInfo> {
        // Player and stacking actions expand a selected directory again. Never give them
        // a directory containing the recording in progress, even if a sibling is finished.
        fun complete(kind: MediaCategory) = index(recordingsDir, capturesDir, kind, excludeFile, true)
        return when (category) {
            MediaCategory.PHOTOS, MediaCategory.STACK_RESULTS -> complete(MediaCategory.PHOTOS)
                .filter { it.file.isFile && isStackResult(it.file) == (category == MediaCategory.STACK_RESULTS) }
            MediaCategory.VIDEOS -> complete(MediaCategory.RECENT)
                .filter { it.format in videoFormats || it.file.isDirectory }
            else -> complete(category)
        }
    }

    /** Virtual sessions are browsable only, never inputs to list(), listImages() or batch operations. */
    internal fun browseSequences(index: CompletedSequenceIndex?, category: MediaCategory) =
        if (category == MediaCategory.RECENT || category == MediaCategory.PHOTOS) index?.list().orEmpty()
        else emptyList()

    private val videoFormats = setOf("SER", "PSER", "MP4")
    private fun isStackResult(file: File): Boolean =
        file.extension.lowercase() in MediaCategory.STACK_RESULTS.extensions &&
            (file.name.startsWith("stack-", ignoreCase = true) || MediaLineage.metadata(file)["schema"] == "indigo-stack-1")

    /** Individual still images, including completed frames within FITS recordings. */
    fun listImages(recordingsDir: File?, capturesDir: File?, excludeFile: File? = null): List<VideoFileInfo> =
        list(recordingsDir, capturesDir, MediaCategory.PHOTOS, excludeFile).flatMap { info ->
            if (info.file.isDirectory) {
                info.file.listFiles().orEmpty().filter {
                    !Files.isSymbolicLink(it.toPath()) && it.absoluteFile.normalize() != excludeFile?.absoluteFile?.normalize() &&
                        (it.extension.equals("fit", true) || it.extension.equals("fits", true))
                }.mapNotNull { describe(it)?.copy(name = "${info.name} / ${it.name}") }
            } else listOf(info)
        }.distinctBy { it.file.absoluteFile.normalize().path }
            .sortedWith(compareByDescending<VideoFileInfo> { it.file.lastModified() }.thenBy { it.name })

    /** Index only the visible members. Individual image pickers can use completed siblings. */
    fun list(recordingsDir: File?, capturesDir: File?, category: MediaCategory,
             excludeFile: File? = null): List<VideoFileInfo> =
        // The recent index is also supplied to rename and must contain only closed recordings.
        index(recordingsDir, capturesDir, category, excludeFile, wholeRecordingsOnly = category == MediaCategory.RECENT)

    private fun index(recordingsDir: File?, capturesDir: File?, category: MediaCategory,
                      excludeFile: File?, wholeRecordingsOnly: Boolean): List<VideoFileInfo> {
        val groups = when (category) {
            MediaCategory.RECENT -> listOf(MediaCategory.JPG, MediaCategory.FITS, MediaCategory.SER_PSER, MediaCategory.MP4)
            MediaCategory.PHOTOS -> listOf(MediaCategory.JPG, MediaCategory.FITS)
            MediaCategory.VIDEOS -> listOf(MediaCategory.SER_PSER, MediaCategory.MP4)
            else -> emptyList()
        }
        if (groups.isNotEmpty()) return groups.flatMap { index(recordingsDir, capturesDir, it, excludeFile, wholeRecordingsOnly) }
            .distinctBy { it.file.absoluteFile.normalize().path }
            .sortedWith(compareByDescending<VideoFileInfo> { it.file.lastModified() }.thenBy { it.name })
        val excluded = excludeFile?.absoluteFile?.normalize()?.path
        fun visible(file: File): Boolean = !file.name.startsWith('.') &&
            !file.name.contains(".partial", ignoreCase = true) && !Files.isSymbolicLink(file.toPath()) &&
            file.absoluteFile.normalize().path != excluded
        fun matches(file: File) = visible(file) && file.isFile &&
            category.extensions.any { file.extension.equals(it, true) }
        val directories = when (category) {
            MediaCategory.SER_PSER -> listOfNotNull(recordingsDir?.resolve("SER"), recordingsDir?.resolve("PSER"))
            MediaCategory.MP4 -> listOfNotNull(recordingsDir?.resolve("MP4"))
            MediaCategory.FITS -> listOfNotNull(capturesDir?.resolve("FITS"), recordingsDir?.resolve("FITS"))
            MediaCategory.JPG -> listOfNotNull(capturesDir?.resolve("JPG"))
            MediaCategory.STACK_RESULTS -> listOfNotNull(capturesDir?.resolve("JPG"), capturesDir?.resolve("FITS"))
            else -> emptyList()
        }
        val direct = directories.filterNot { Files.isSymbolicLink(it.toPath()) }
            .flatMap { it.listFiles().orEmpty().toList() }
        val solarResults = when (category) {
            MediaCategory.FITS, MediaCategory.JPG -> capturesDir?.resolve("SOLAR")
                ?.walkTopDown()
                ?.onEnter { !Files.isSymbolicLink(it.toPath()) }
                ?.filter { it.isFile }
                ?.toList()
                .orEmpty()
            else -> emptyList()
        }
        return (direct + solarResults).filter(::visible).mapNotNull { file ->
            when {
                category == MediaCategory.STACK_RESULTS && !file.name.startsWith("stack-", ignoreCase = true) -> null
                matches(file) -> describe(file)
                category == MediaCategory.FITS && file.isDirectory -> {
                    if (wholeRecordingsOnly && excludeFile?.absoluteFile?.normalize()?.startsWith(file.absoluteFile.normalize()) == true)
                        return@mapNotNull null
                    val frames = file.listFiles().orEmpty().filter(::matches)
                    if (frames.isEmpty()) null else VideoFileInfo(file, file.name, frames.sumOf(File::length), "FITS")
                }
                else -> null
            }
        }.distinctBy { it.file.absoluteFile.normalize().path }
            .sortedWith(compareByDescending<VideoFileInfo> { it.file.lastModified() }.thenBy { it.name })
    }

    /** One ordering and one visibility policy for playback, inspection, frame editing and stacking. */
    internal fun fitsRecordingMembers(directory: File): List<File> {
        if (!directory.isDirectory || Files.isSymbolicLink(directory.toPath())) return emptyList()
        return try {
            val parent = directory.canonicalFile
            directory.listFiles().orEmpty().filter { member ->
                member.extension.lowercase() in MediaCategory.FITS.extensions &&
                    !member.name.startsWith('.') && !member.name.contains(".partial", true) &&
                    !Files.isSymbolicLink(member.toPath()) && member.isFile &&
                    member.canonicalFile.parentFile == parent
            }.sortedWith(compareBy<File> { it.name.lowercase() }.thenBy { it.name })
        } catch (_: IOException) {
            // Inaccessible or changing directory. Do not publish a partially indexed recording.
            emptyList()
        }
    }

    /** Direct navigation may carry an app-owned FITS recording. Keep describe() file-only for
     * imports, edit recipes and every other consumer that requires an individual image. */
    internal fun describePlayerTarget(
        file: File, recordingsDir: File?, capturesDir: File?, excluded: File?
    ): VideoFileInfo? {
        if (excluded != null && file.absoluteFile.normalize().startsWith(excluded.absoluteFile.normalize())) return null
        if (!file.isDirectory) return describe(file)
        if (file.name.startsWith('.') || file.name.contains(".partial", true) ||
            Files.isSymbolicLink(file.toPath())) return null
        if (file.absoluteFile != file.absoluteFile.normalize()) return null
        val parent = file.absoluteFile.parentFile ?: return null
        if (Files.isSymbolicLink(parent.toPath()) || listOfNotNull(recordingsDir, capturesDir).none {
                parent == it.absoluteFile.normalize().resolve("FITS") && !Files.isSymbolicLink(it.toPath())
            }) return null
        try {
            if (excluded != null && excluded.canonicalFile.startsWith(file.canonicalFile)) return null
        } catch (_: IOException) {
            return null
        }
        val frames = fitsRecordingMembers(file)
        return if (frames.isEmpty()) null else
            VideoFileInfo(file, file.name, frames.sumOf(File::length), "FITS", file.lastModified())
    }

    /** Null for a missing/unsupported direct-open target; the browser remains usable. */
    fun describe(file: File): VideoFileInfo? {
        if (!file.isFile || file.name.startsWith('.') || file.name.contains(".partial", ignoreCase = true)) return null
        val format = file.extension.uppercase()
        if (format !in setOf("SER", "PSER", "MP4", "FIT", "FITS", "JPG", "JPEG", "PNG")) return null
        return VideoFileInfo(file, file.name, file.length(), format)
    }
}
