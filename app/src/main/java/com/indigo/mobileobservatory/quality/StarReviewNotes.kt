package com.indigo.mobileobservatory.quality

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import org.json.JSONArray
import org.json.JSONObject

internal fun reviewId(vararg fields: Any?) =
    UUID.nameUUIDFromBytes(JSONArray(fields.toList()).toString().toByteArray()).toString()

/** No sidecars in a capture directory. Only explicit choices survive cache eviction.
 * Callers key each record by source revision. No names or coordinates are stored here. */
internal class StarReviewNotes(files: File, cache: File) {
    private val measurements = File(cache, "star-summaries-v" + StarQualityReader.VERSION)
    private val marks = File(files, "star-review")

    data class MarkChange(val version: Long, val id: String)

    // Even partially overlapping sets of files share marks. Keep a small journal so
    // committing one set does not invalidate an unrelated set. On overflow revalidate.
    private class Shared {
        val writers = ReentrantLock()
        val journal = ArrayDeque<MarkChange>()
        @Volatile var latest = MarkChange(0, "")
        var writing: String? = null
        val cacheLock = ReentrantLock()
        var inspected = 0
    }

    private companion object {
        private val stores = mutableMapOf<File, java.lang.ref.WeakReference<Shared>>()

        @Synchronized fun forDirectory(directory: File): Shared {
            stores[directory]?.get()?.let { return it }
            stores.entries.removeAll { it.value.get() == null }
            return Shared().also { stores[directory] = java.lang.ref.WeakReference(it) }
        }
    }

    private val shared = forDirectory(marks.absoluteFile)
    val change get() = shared.latest
    fun isExcluded(id: String) = File(marks, "$id.json").isFile

    fun mark(id: String, excluded: Boolean, current: () -> Boolean): MarkChange = shared.writers.withLock {
        val file = File(marks, "$id.json")
        synchronized(shared) { shared.writing = id }
        try {
            if (excluded) writeReviewRecord(file, JSONObject().put("excluded", true), current)
            else {
                check(current())
                Files.deleteIfExists(file.toPath())
            }
            synchronized(shared) {
                MarkChange(change.version + 1, id).also {
                    if (shared.journal.size >= 128) shared.journal.removeFirst()
                    shared.journal.addLast(it)
                    shared.latest = it
                }
            }
        } finally {
            synchronized(shared) { shared.writing = null }
        }
    }

    fun changesSince(version: Long): List<MarkChange>? = synchronized(shared) {
        if (change.version - version > shared.journal.size) null
        else shared.journal.filter { it.version > version }
    }

    // No file I/O and no waiting on the writers lock inside the stack monitor.
    fun unchanged(version: Long, members: Set<String>): Boolean = synchronized(shared) {
        shared.writing?.let(members::contains) != true && change.version - version in 0L..shared.journal.size.toLong() &&
            (version == change.version || shared.journal.none { it.version > version && it.id in members })
    }

    fun publishIfUnchanged(version: Long, members: Set<String>, install: () -> Unit): Boolean =
        synchronized(shared) {
            if (!unchanged(version, members)) return false
            install()
            true
        }

    fun cached(id: String): JSONObject? = runCatching {
        val file = File(measurements, "$id.json")
        if (!file.isFile || file.length() !in 1L..4096L) return null
        JSONObject(file.readText()).takeIf { it.optInt("version") == StarQualityReader.VERSION }
    }.getOrNull()

    fun store(id: String, summary: JSONObject, current: () -> Boolean) {
        if (summary.optString("status") !in setOf("valid", "few_stars")) return
        val record = JSONObject()
        for (name in listOf("version", "method", "status", "hfr", "fwhm", "eccentricity", "validStars", "coverage"))
            record.put(name, summary.opt(name))
        shared.cacheLock.withLock { runCatching { writeReviewRecord(File(measurements, "$id.json"), record, current) } }
    }

    // Single-frame reviews have no end-of-batch callback. Amortize cache
    // maintenance across explicit measurements, never across captured frames.
    fun storeInspection(id: String, summary: JSONObject, current: () -> Boolean) {
        store(id, summary, current)
        shared.cacheLock.withLock {
            if (++shared.inspected >= 64) {
                shared.inspected = 0
                runCatching { trim() }
            }
        }
    }

    fun trim() = shared.cacheLock.withLock {
        val files = measurements.listFiles().orEmpty()
        if (files.size > 2048) files.filter { it.extension == "json" }.map { it to it.lastModified() }
            .sortedByDescending { it.second }.drop(2048).forEach { it.first.delete() }
    }
}

internal fun writeReviewRecord(to: File, json: JSONObject, current: () -> Boolean = { true }) {
    val dir = requireNotNull(to.parentFile)
    check(dir.isDirectory || dir.mkdirs() || dir.isDirectory)
    val temp = File.createTempFile("notes", ".part", dir)
    try {
        temp.writeText(json.toString())
        check(current())
        Files.move(temp.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally { temp.delete() }
}
