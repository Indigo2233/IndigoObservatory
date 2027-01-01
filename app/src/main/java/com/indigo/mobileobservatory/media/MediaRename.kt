package com.indigo.mobileobservatory.media

import com.indigo.mobileobservatory.util.FitsHeaderParser
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Renames an app-owned media file without stranding its capture or edit metadata. */
object MediaRename {
    internal const val BUSY = "rename_busy"
    private const val FITS_BLOCK = 2880L
    private const val FITS_CARD = 80
    private val invalidStemCharacters = Regex("""[\\/:*?"<>|]""")
    private const val MAX_STEM_LENGTH = 96

    fun normalizedStem(value: String): String {
        val stem = value.trim().trimEnd('.')
        require(stem.isNotEmpty()) { "name_empty" }
        require(stem.length <= MAX_STEM_LENGTH) { "name_too_long" }
        require(!invalidStemCharacters.containsMatchIn(stem)) { "name_invalid" }
        // A leading dot would make the file invisible to MediaLibrary (hidden/temporary prefix).
        require(stem != "." && stem != ".." && !stem.startsWith('.')) { "name_invalid" }
        return stem
    }

    /** Renames one file, preserving its extension and moving all filename-keyed sidecars. */
    @Synchronized
    fun rename(file: File, requestedStem: String,
               indexed: List<com.indigo.mobileobservatory.recording.VideoFileInfo> = emptyList(),
               recipes: MediaEditRecipeStore? = null,
               isProtected: (File) -> Boolean = { false }): File {
        require(file.isFile) { "rename_file" }
        require(file.extension.isNotEmpty()) { "rename_extension" }
        val stem = normalizedStem(requestedStem)
        val target = File(file.parentFile, "$stem.${file.extension}")
        if (target.absoluteFile.normalize() == file.absoluteFile.normalize()) return file
        require(!target.exists()) { "name_exists" }
        check(!isProtected(file)) { BUSY }
        val revision = file.mediaRevision()

        val sourceSidecar = MediaLineage.sidecar(file)
        val targetSidecar = MediaLineage.sidecar(target)
        val sourceSolveLog = com.indigo.mobileobservatory.astrometry.SolveFailureArchive.logFor(file)
        val targetSolveLog = com.indigo.mobileobservatory.astrometry.SolveFailureArchive.logFor(target)
        val sourceCapture = captureSidecar(file)
        val targetCapture = captureSidecar(target)
        val sourceFitsHdr = StillFitsMetadata.fitsHeaderSidecar(file)
        val targetFitsHdr = StillFitsMetadata.fitsHeaderSidecar(target)
        val moveNotes = MediaLineage.ownsSidecar(file)
        require(!moveNotes || !MediaLineage.reservedSidecar(targetSidecar)) { "name_exists" }
        val companions = listOfNotNull(
            (sourceSidecar to targetSidecar).takeIf { moveNotes },
            sourceSolveLog to targetSolveLog,
            sourceCapture to targetCapture,
            sourceFitsHdr to targetFitsHdr
        )
        // Discover references before moving anything. A reader of an unrelated library item
        // must not block rename. Reparse affected metadata under the complete set of leases.
        val fits = linkedSetOf<File>()
        val sidecars = linkedSetOf<File>()
        val affected = linkedSetOf(file, target)
        // Record only revision-bearing links during the existing discovery pass.
        // Resolve them against the indexed library, never against a path supplied by metadata.
        val dependents = HashMap<String, MutableSet<File>>()
        val noteOwners = HashMap<File, File>()
        fun record(entry: File, parent: String) {
            dependents.getOrPut(parent) { linkedSetOf() }.add(entry)
        }
        for (candidate in indexed.asSequence().map { it.file.absoluteFile }.distinct()) {
            if (candidate == file.absoluteFile || !candidate.isFile) continue
            if (candidate.isFits() && rewriteFits(candidate, file, target, null, null) { record(candidate, it) }) {
                fits += candidate
                affected += candidate
            }
            val sidecar = MediaLineage.sidecar(candidate)
            if (sidecar.isFile && rewriteJson(sidecar, file, target, null, null) {
                    noteOwners[sidecar] = candidate
                    record(sidecar, it)
                }) {
                affected += candidate
                if (sidecar != sourceSidecar.absoluteFile || companions.none { it.first == sourceSidecar }) sidecars += sidecar
            }
        }
        // A change to a FITS metadata HDU changes that file's own revision.
        // Walk downstream once, then refresh parents before their children.
        val edges = linkedMapOf<File, Set<File>>()
        val degree = HashMap<File, Int>()
        val pending = ArrayDeque(fits)
        while (pending.isNotEmpty()) {
            val parent = pending.removeFirst()
            val children = dependents[parent.absolutePath].orEmpty() + dependents[parent.canonicalPath].orEmpty()
            edges[parent] = children
            for (child in children) {
                if (child.isFits()) {
                    if (fits.add(child)) pending.addLast(child)
                    degree[child] = (degree[child] ?: 0) + 1
                    affected += child
                } else {
                    sidecars += child
                    affected += noteOwners.getValue(child)
                }
            }
        }
        pending.addAll(fits.filter { it !in degree })
        val ordered = ArrayList<File>()
        while (pending.isNotEmpty()) {
            val parent = pending.removeFirst()
            ordered += parent
            for (child in edges.getValue(parent)) {
                val count = degree[child] ?: continue
                degree[child] = count - 1
                if (count == 1) pending.addLast(child)
            }
        }
        check(ordered.size == fits.size) { "rename_fits_metadata" }
        val paths = affected + sidecars + targetSidecar + companions.flatMap { listOf(it.first, it.second) }
        check(MediaUsageRegistry.withExclusiveMedia(paths) {
            check(affected.none(isProtected)) { BUSY }
            check(!target.exists() && !targetSidecar.exists() && companions.none { it.second.exists() }) { "name_exists" }
            if (moveNotes) {
                // A newly moved stem-only recipe must not attach to a pre-existing sibling.
                check(target.parentFile?.listFiles { other ->
                    other.isFile && other.nameWithoutExtension.equals(stem, true) &&
                        !(target.extension.equals("png", true) && other.isFits())
                }?.isEmpty() == true) { "name_exists" }
            }
            check(file.isFile && file.mediaRevision() == revision) { "source_changed" }
            val before = ordered.filter { edges.getValue(it).isNotEmpty() }.associateWith {
                checkNotNull(it.mediaRevision()) { "source_changed" }
            }
            val journal = RenameJournal(recipes)
            try {
                journal.move(file, target)
                for ((from, to) in companions) if (from.isFile) journal.move(from, to)
                // Sidecars referencing the new path need the final FITS fingerprint.
                if (target.isFits()) rewriteFits(target, file, target, revision, journal)
                for (candidate in fits) rewriteFits(candidate, file, target, revision, journal)
                if (companions.any { it.second == targetSidecar } && targetSidecar.isFile) {
                    rewriteJson(targetSidecar, file, target, revision, journal)
                }
                for (sidecar in sidecars) rewriteJson(sidecar, file, target, revision, journal)
                for (parent in ordered) {
                    val old = before[parent] ?: continue
                    if (parent.mediaRevision() == old) continue
                    for (child in edges.getValue(parent)) {
                        if (child.isFits()) rewriteFits(child, parent, parent, old, journal)
                        else rewriteJson(child, parent, parent, old, journal)
                    }
                }
                if (revision != null) recipes?.rename(file, target, "${file.absolutePath}:$revision")
                journal.commit()
                true
            } catch (failure: Throwable) {
                journal.rollback(failure)
                // A rename followed by a rollback can still advance ctime on Android.
                if (revision != null) runCatching { recipes?.refresh(file, "${file.absolutePath}:$revision") }
                    .onFailure(failure::addSuppressed)
                throw failure
            }
        }) { BUSY }
        return target
    }

    private fun File.isFits() = extension.equals("fit", true) || extension.equals("fits", true)

    /** Only back up ranges that may be replaced. In particular, never duplicate the
     * primary image merely to patch a metadata extension. Keep a failed undo's backup. */
    private class RenameJournal(val recipes: MediaEditRecipeStore?) {
        private val undo = mutableListOf<() -> Unit>()
        private val backups = mutableListOf<File>()

        fun move(from: File, to: File) {
            check(from.renameTo(to)) { "rename_failed" }
            undo += { check(to.renameTo(from)) { "rename_rollback" } }
        }

        fun backup(file: File, offset: Long, end: Long, recipe: MediaEditRecipe? = null) {
            val length = file.length()
            val modified = file.lastModified()
            val backup = File.createTempFile(".rename-", ".partial", file.parentFile)
            try {
                file.inputStream().use { input ->
                    input.channel.position(offset)
                    backup.outputStream().use { output -> copyExactly(input, output, end - offset) }
                }
            } catch (failure: Throwable) {
                backup.delete()
                throw failure
            }
            backups += backup
            undo += {
                val fingerprint = recipe?.let { recipes?.load(file)?.sourceFingerprint ?: it.sourceFingerprint }
                RandomAccessFile(file, "rw").use { output ->
                    output.seek(offset)
                    backup.inputStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val size = input.read(buffer)
                            if (size < 0) break
                            output.write(buffer, 0, size)
                        }
                    }
                    output.setLength(length)
                }
                file.setLastModified(modified)
                if (fingerprint != null) recipes?.refresh(file, fingerprint)
                backup.delete()
            }
        }

        fun rollback(failure: Throwable) {
            for (restore in undo.asReversed()) runCatching(restore).onFailure(failure::addSuppressed)
        }

        fun commit() { backups.forEach { it.delete() } }
    }

    private fun captureSidecar(file: File): File = File(file.parentFile, "${file.name}.capture.json")

    private fun rewriteJson(sidecar: File, oldFile: File, newFile: File, revision: String?, journal: RenameJournal?,
                            record: ((String) -> Unit)? = null): Boolean {
        val json = runCatching { JSONObject(sidecar.readText(Charsets.UTF_8)) }.getOrNull() ?: return false
        if (!rewriteJsonObject(json, oldFile, newFile, revision, record)) return false
        if (journal == null) return true
        journal.backup(sidecar, 0L, sidecar.length())
        val temporary = File(sidecar.parentFile, ".${sidecar.name}.rename.partial")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(json.toString(2).toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            Files.move(temporary.toPath(), sidecar.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            temporary.delete()
        }
        return true
    }

    private fun rewriteJsonObject(json: JSONObject, oldFile: File, newFile: File, revision: String?,
                                  record: ((String) -> Unit)?): Boolean {
        var changed = false
        val oldAbs = oldFile.absolutePath
        val newAbs = newFile.absolutePath
        val oldCanonical = oldFile.canonicalPath
        val newCanonical = newFile.canonicalPath

        fun replacePath(text: String, prefix: String, replacement: String): String? {
            if (!text.startsWith(prefix)) return null
            val suffix = text.removePrefix(prefix)
            if (suffix.isEmpty() || suffix[0] == '|' || suffix[0] == ':') {
                changed = true
                return replacement + suffix
            }
            return null
        }

        fun value(text: String): String {
            if (record != null) {
                when {
                    ":r2-" in text -> record(text.substringBeforeLast(":r2-"))
                    "|r2-" in text -> record(text.substringBefore('|'))
                }
            }
            if (oldFile != newFile && text == oldFile.name) {
                changed = true
                return newFile.name
            }
            if (oldFile != newFile && text == oldAbs) {
                changed = true
                return newAbs
            }
            if (oldFile != newFile && text == oldCanonical) {
                changed = true
                return newCanonical
            }
            // A rename can change ctime. Never promote a stale or legacy fingerprint
            // to a verified one just because the original pathname still matches.
            if (revision != null && (text == "$oldAbs:$revision" || text == "$oldCanonical:$revision")) {
                changed = true
                return MediaImageEditing.fingerprint(newFile)
            }
            if (revision != null && text.startsWith("$oldCanonical|") &&
                text.substringAfter('|').split('|', limit = 4).getOrNull(2) == revision) {
                val next = newFile.mediaRevision() ?: return text
                changed = true
                return "$newCanonical|${newFile.length()}|${newFile.lastModified()}|$next|" +
                    text.substringAfter("|$revision|")
            }
            if (oldFile == newFile) return text
            replacePath(text, oldAbs, newAbs)?.let { return it }
            replacePath(text, oldCanonical, newCanonical)?.let { return it }
            return text
        }

        fun visit(node: Any?) {
            when (node) {
                is JSONObject -> node.keys().asSequence().toList().forEach { key ->
                    val child = node.opt(key)
                    if (child is String) node.put(key, value(child))
                    else visit(child)
                }
                is JSONArray -> for (index in 0 until node.length()) {
                    val child = node.opt(index)
                    if (child is String) node.put(index, value(child))
                    else visit(child)
                }
            }
        }
        visit(json)
        return changed
    }

    /**
     * Stack FITS files keep the authoritative lineage in their STACKMETA/EDITMETA
     * extension. Patch it in place when the replacement fits the existing block;
     * otherwise rewrite the file through a same-directory temporary and atomically
     * replace the original.
     */
    private fun rewriteFits(file: File, oldFile: File, newFile: File, revision: String?, journal: RenameJournal?,
                            record: ((String) -> Unit)? = null): Boolean {
        val layout = RandomAccessFile(file, "r").use { reader ->
            val primary = runCatching { FitsHeaderParser.read(reader) }.getOrNull() ?: return false
            val primaryBytes = fitsDataBytes(primary) ?: return false
            val extensionStart = alignBlock(reader.filePointer + primaryBytes)
            if (extensionStart >= reader.length()) return false
            reader.seek(extensionStart)
            val extensionHeaderStart = reader.filePointer
            val extension = runCatching { FitsHeaderParser.read(reader) }.getOrNull() ?: return false
            val extensionDataStart = reader.filePointer
            FitsLayout(reader.length(), extensionStart, extensionHeaderStart, extensionDataStart, extension)
        }
        val extension = layout.extension
        if (extension["EXTNAME"] !in listOf("STACKMETA", "EDITMETA")) return false
        require(extension["BITPIX"] == "8" && extension["NAXIS"] == "1") { "rename_fits_metadata" }
        val oldSize = extension["NAXIS1"]?.toIntOrNull() ?: error("rename_fits_metadata")
        require(oldSize in 0..16 * 1024 * 1024 && layout.length - layout.extensionDataStart >= oldSize) {
            "rename_fits_metadata"
        }
        val oldPadded = alignBlock(oldSize.toLong())
        val oldEnd = layout.extensionDataStart + oldPadded
        require(oldEnd <= layout.length) { "rename_fits_metadata" }
        val (json, headerBytes) = RandomAccessFile(file, "r").use { reader ->
            val oldBytes = ByteArray(oldSize)
            reader.seek(layout.extensionDataStart)
            reader.readFully(oldBytes)
            val parsed = runCatching { JSONObject(String(oldBytes, Charsets.UTF_8)) }.getOrNull()
                ?: error("rename_fits_metadata")
            if (!rewriteJsonObject(parsed, oldFile, newFile, revision, record)) return false
            if (journal == null) return true
            val header = ByteArray((layout.extensionDataStart - layout.extensionHeaderStart).toInt())
            reader.seek(layout.extensionHeaderStart)
            reader.readFully(header)
            parsed to header
        }
        val recipes = checkNotNull(journal).recipes
        val currentRecipe = if (file != newFile) recipes?.load(file) else null
        val newBytes = json.toString().toByteArray(Charsets.UTF_8)
        require(newBytes.size <= 16 * 1024 * 1024) { "rename_fits_metadata" }
        val newPadded = alignBlock(newBytes.size.toLong())
        // A shorter payload must not move the next HDU's inferred offset. Keep the
        // old extent with legal trailing JSON whitespace, then zero the FITS padding.
        val payloadSize = if (newPadded < oldPadded) oldSize else newBytes.size
        check(replaceFitsCard(headerBytes, "NAXIS1", payloadSize.toString())) { "rename_fits_metadata" }
        journal.backup(file, layout.extensionStart, if (newPadded <= oldPadded) oldEnd else layout.length, currentRecipe)
        if (newPadded <= oldPadded) {
            RandomAccessFile(file, "rw").use { writer ->
                writer.seek(layout.extensionHeaderStart)
                writer.write(headerBytes)
                writer.seek(layout.extensionDataStart)
                writer.write(newBytes)
                writer.write(ByteArray((oldPadded - newBytes.size).toInt()).apply {
                    fill(32, toIndex = payloadSize - newBytes.size)
                })
            }
            if (currentRecipe != null) recipes?.refresh(file, currentRecipe.sourceFingerprint)
            return true
        }

        val temporary = File(file.parentFile, ".${file.name}-${UUID.randomUUID()}.rename.partial")
        try {
            BufferedInputStream(java.io.FileInputStream(file)).use { input ->
                BufferedOutputStream(FileOutputStream(temporary), 64 * 1024).use { output ->
                    copyExactly(input, output, layout.extensionStart)
                    output.write(headerBytes)
                    output.write(newBytes)
                    output.write(ByteArray((newPadded - newBytes.size).toInt()))
                    skipExactly(input, oldEnd - layout.extensionStart)
                    input.copyTo(output, 64 * 1024)
                }
            }
            Files.move(temporary.toPath(), file.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            if (currentRecipe != null) recipes?.refresh(file, currentRecipe.sourceFingerprint)
            return true
        } finally {
            temporary.delete()
        }
    }

    private data class FitsLayout(
        val length: Long,
        val extensionStart: Long,
        val extensionHeaderStart: Long,
        val extensionDataStart: Long,
        val extension: com.indigo.mobileobservatory.util.FitsHeader
    )

    private fun fitsDataBytes(header: com.indigo.mobileobservatory.util.FitsHeader): Long? {
        val bitpix = header["BITPIX"]?.toIntOrNull() ?: return null
        val axes = header["NAXIS"]?.toIntOrNull() ?: return null
        if (axes < 0 || axes > 4) return null
        var samples = 1L
        for (axis in 1..axes) {
            val dimension = header["NAXIS$axis"]?.toLongOrNull() ?: return null
            if (dimension <= 0) return null
            samples = Math.multiplyExact(samples, dimension)
        }
        val bytesPerSample = when (bitpix) {
            8 -> 1L
            16 -> 2L
            32, -32 -> 4L
            -64 -> 8L
            else -> return null
        }
        return Math.multiplyExact(samples, bytesPerSample)
    }

    private fun replaceFitsCard(header: ByteArray, key: String, value: String): Boolean {
        var offset = 0
        while (offset + FITS_CARD <= header.size) {
            val card = String(header, offset, FITS_CARD, Charsets.US_ASCII)
            if (card.substring(0, 8).trim() == key) {
                val replacement = (key.padEnd(8) + "= " + value.padStart(20)).padEnd(FITS_CARD).take(FITS_CARD)
                replacement.toByteArray(Charsets.US_ASCII).copyInto(header, offset)
                return true
            }
            offset += FITS_CARD
        }
        return false
    }

    private fun copyExactly(input: InputStream, output: OutputStream, count: Long) {
        var remaining = count
        val buffer = ByteArray(64 * 1024)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IllegalArgumentException("rename_fits_truncated")
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun skipExactly(input: InputStream, count: Long) {
        var remaining = count
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
                continue
            }
            if (input.read() < 0) throw IllegalArgumentException("rename_fits_truncated")
            remaining--
        }
    }

    private fun alignBlock(value: Long): Long =
        Math.multiplyExact(Math.addExact(value, FITS_BLOCK - 1) / FITS_BLOCK, FITS_BLOCK)
}
