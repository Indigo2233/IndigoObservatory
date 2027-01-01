package com.indigo.mobileobservatory.media

import com.indigo.mobileobservatory.astrometry.SolveFailureArchive
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CancellationException
import org.json.JSONObject

/** Keeps recipes with their image and remembers the exact app-owned restoration location. */
object MediaTrash {
    const val RETENTION_MS = 7L * 24L * 60L * 60L * 1000L

    private fun captureSidecar(file: File) = File(file.parentFile, "${file.name}.capture.json")
    private fun fitsHeaderSidecar(file: File) = StillFitsMetadata.fitsHeaderSidecar(file)
    private fun sidecars(file: File) = listOf(
        MediaLineage.sidecar(file),
        SolveFailureArchive.logFor(file),
        captureSidecar(file),
        fitsHeaderSidecar(file)
    )

    private fun companions(from: File, to: File): List<Pair<File, File>> {
        if (!from.isFile) return emptyList()
        val pairs = sidecars(from).zip(sidecars(to))
        return if (MediaLineage.ownsSidecar(from)) pairs else pairs.drop(1)
    }

    private fun marker(file: File): File {
        val key = MessageDigest.getInstance("SHA-256").digest(file.name.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
        return File(file.parentFile, ".entry-$key.json")
    }

    fun move(source: File, trash: File, isProtected: (File) -> Boolean = { false },
             recipes: MediaEditRecipeStore? = null): Boolean =
        move(source, trash, uniqueName = false, recipes = recipes) { !isProtected(source) }

    internal fun moveIf(
        source: File,
        trash: File,
        commit: (() -> Boolean) -> Boolean = { it() },
        canMove: () -> Boolean
    ): Boolean = move(source, trash, uniqueName = false, commit = commit, canMove = canMove)

    internal fun moveSequenceFrame(source: File, trash: File, canMove: () -> Boolean): Boolean =
        move(source, trash, uniqueName = true, canMove = canMove)

    @Synchronized
    private fun move(
        source: File,
        trash: File,
        uniqueName: Boolean,
        commit: (() -> Boolean) -> Boolean = { it() },
        recipes: MediaEditRecipeStore? = null,
        canMove: () -> Boolean
    ): Boolean =
        MediaUsageRegistry.withExclusiveAccess(source) {
            canMove() && moveExclusive(source, trash, uniqueName, commit, recipes)
        } == ExclusiveAccessResult.SUCCESS

    private fun moveExclusive(
        source: File,
        trash: File,
        uniqueName: Boolean,
        commit: (() -> Boolean) -> Boolean,
        recipes: MediaEditRecipeStore?
    ): Boolean = runCatching {
        // A.jpg and A.png share A.json, even if only the second file brings a
        // sidecar. Only look for siblings when we are about to add such a file.
        val plain = File(trash, source.name)
        if (!uniqueName && plain.exists()) return false
        val disambiguate = uniqueName || source.isFile && trash.isDirectory && (
            MediaLineage.sidecar(plain).exists() ||
                MediaLineage.sidecar(source).isFile && Files.newDirectoryStream(trash.toPath()).use { entries ->
                    val stem = source.nameWithoutExtension
                    entries.any { it.toFile().nameWithoutExtension.equals(stem, ignoreCase = true) }
                }
            )
        val name = if (disambiguate)
            "${source.nameWithoutExtension.take(40)}-${UUID.randomUUID().toString().take(12)}.${source.extension}"
        else source.name
        val target = File(trash, name)
        val companions = companions(source, target)
        if (!source.exists() || target.exists() || companions.any { it.second.exists() }) return false
        val saved = recipes?.load(source)?.sourceFingerprint
        check(trash.isDirectory || trash.mkdirs())
        val metadata = marker(target)
        var movedSource = false
        val moved = mutableListOf<Pair<File, File>>()
        if (metadata.exists()) {
            // A timestamped marker without its target is left by a stop before the rename.
            metadata.delete()
        }
        try {
            metadata.writeText(JSONObject()
                .put("original", source.canonicalPath)
                .put("trashedAtUtc", System.currentTimeMillis())
                .apply {
                    if (disambiguate) put("storedName", name).put("sequenceFrame", uniqueName)
                }.toString())
            check(commit { source.renameTo(target).also { movedSource = it } } && movedSource)
            for ((from, to) in companions) {
                if (!from.isFile) continue
                check(!to.exists() && from.renameTo(to))
                moved += from to to
            }
            if (saved != null) recipes.rename(source, target, saved)
            true
        } catch (failure: Exception) {
            moved.asReversed().forEach { (from, to) -> if (!from.exists()) to.renameTo(from) }
            val restored = movedSource && !source.exists() && target.renameTo(source)
            if (!movedSource || restored) metadata.delete()
            if (restored && saved != null) runCatching { recipes.refresh(source, saved) }
            if (failure is CancellationException) throw failure
            false
        }
    }.getOrElse { if (it is CancellationException) throw it else false }

    @Synchronized
    fun restore(source: File, fallback: File, roots: List<File>,
                isProtected: (File) -> Boolean = { false },
                recipes: MediaEditRecipeStore? = null): Boolean = runCatching {
        val metadata = marker(source)
        val entry = if (metadata.isFile && metadata.length() < 16 * 1024) JSONObject(metadata.readText()) else null
        val path = entry?.getString("original")
        val target = path?.let(::File) ?: File(fallback, source.name)
        val canonical = target.canonicalFile
        require(roots.any { root -> canonical.toPath().startsWith(root.canonicalFile.toPath()) && canonical != root.canonicalFile })
        require(target.name == source.name || entry?.optString("storedName") == source.name)
        val companions = companions(source, target)
        // A frame removed from a FITS recording also changes the directory's member list.
        val recording = target.parentFile.takeIf {
            entry != null && entry.optString("storedName") == source.name && entry.optBoolean("sequenceFrame", true)
        }
        val paths = listOfNotNull(source, target, recording) + companions.flatMap { listOf(it.first, it.second) }
        MediaUsageRegistry.withExclusiveMedia(paths) {
            // Recheck the destination inside the same lease as the rename, even if it was
            // missing when the user opened the trash. Never replace an occupied path.
            require(target.canonicalFile == canonical && !isProtected(target) && !target.exists())
            require(companions.none { it.first.isFile && it.second.exists() })
            val saved = recipes?.load(source)?.sourceFingerprint
            check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
            val moved = mutableListOf<Pair<File, File>>()
            check(source.renameTo(target))
            try {
                for ((from, to) in companions) {
                    if (!from.isFile) continue
                    check(from.renameTo(to))
                    moved += from to to
                }
                if (saved != null) recipes.rename(source, target, saved)
            } catch (failure: Throwable) {
                moved.asReversed().forEach { (old, restored) -> restored.renameTo(old) }
                target.renameTo(source)
                if (saved != null) runCatching { recipes.refresh(source, saved) }
                throw failure
            }
            metadata.delete()
            true
        }
    }.getOrDefault(false)

    fun delete(source: File): Boolean = deleteIf(source) { true }

    @Synchronized
    internal fun deleteIf(
        source: File,
        commit: (() -> Boolean) -> Boolean = { it() },
        canDelete: () -> Boolean
    ): Boolean =
        MediaUsageRegistry.withExclusiveAccess(source) {
            canDelete() && deleteExclusive(source, commit)
        } == ExclusiveAccessResult.SUCCESS

    private fun deleteExclusive(source: File, commit: (() -> Boolean) -> Boolean): Boolean {
        val owned = when {
            !source.isFile -> emptyList()
            MediaLineage.ownsSidecar(source) -> sidecars(source)
            else -> sidecars(source).drop(1)
        }
        if (!commit { source.deleteRecursively() }) return false
        owned.forEach { it.delete() }
        marker(source).delete()
        return true
    }

    /**
     * First successful trash timestamp in epoch milliseconds. Legacy entries created
     * before retention metadata existed return null and stay available for manual deletion.
     */
    @Synchronized
    fun trashedAtUtcMs(source: File): Long? = runCatching {
        val metadata = marker(source)
        if (!metadata.isFile || metadata.length() >= 16 * 1024) null else
            JSONObject(metadata.readText()).optLong("trashedAtUtc", 0L).takeIf { it > 0L }
    }.getOrNull()

    fun expiresAtUtcMs(source: File): Long? =
        trashedAtUtcMs(source)?.let { it + RETENTION_MS }

    /**
     * Deletes only entries with a valid retention timestamp. Missing or malformed
     * timestamps never cause data loss. [inUse] is evaluated immediately before deletion.
     */
    @Synchronized
    fun purgeExpired(
        trash: File,
        nowUtcMs: Long = System.currentTimeMillis(),
        inUse: (File) -> Boolean = { false }
    ): TrashPurgeResult {
        if (!trash.isDirectory) return TrashPurgeResult()
        var purged = 0
        var retained = 0
        var failed = 0
        for (entry in trash.listFiles().orEmpty()) {
            if (entry.name.startsWith(".entry-")) continue
            val trashedAt = trashedAtUtcMs(entry)
            if (trashedAt == null || nowUtcMs - trashedAt < RETENTION_MS || inUse(entry)) {
                retained++
                continue
            }
            when (MediaUsageRegistry.withExclusiveAccess(entry) {
                if (inUse(entry)) false else delete(entry)
            }) {
                ExclusiveAccessResult.SUCCESS -> purged++
                ExclusiveAccessResult.BUSY -> retained++
                ExclusiveAccessResult.FAILED -> failed++
            }
        }
        return TrashPurgeResult(purged, retained, failed)
    }
}

data class TrashPurgeResult(
    val purged: Int = 0,
    val retained: Int = 0,
    val failed: Int = 0
)
