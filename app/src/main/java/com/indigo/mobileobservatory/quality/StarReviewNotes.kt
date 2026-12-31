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

    // Local and remote services share the same app-private marks directory but have
    // independent page locks. Publish the last committed edit for a cheap single-row refresh.
    data class MarkChange(val version: Long, val id: String)
    private companion object {
        @Volatile var latest = MarkChange(0, "")
        val edits = ReentrantLock()
    }

    val change get() = latest
    fun isExcluded(id: String) = File(marks, "$id.json").isFile
    fun mark(id: String, excluded: Boolean, current: () -> Boolean): MarkChange = edits.withLock {
        val file = File(marks, "$id.json")
        if (excluded) writeReviewRecord(file, JSONObject().put("excluded", true), current)
        else {
            check(current())
            Files.deleteIfExists(file.toPath())
        }
        MarkChange(latest.version + 1, id).also { latest = it }
    }

    // The stack monitor must never wait for disk I/O or acquire locks in reverse order.
    // A writer in the rename/delete window invalidates this attempt even before it has
    // published the new version. Only the final in-memory install runs under both locks.
    fun publishIfUnchanged(version: Long, install: () -> Unit): Boolean {
        if (!edits.tryLock()) return false
        try {
            if (version != latest.version) return false
            install()
            return true
        } finally {
            edits.unlock()
        }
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
        runCatching { writeReviewRecord(File(measurements, "$id.json"), record, current) }
    }

    // Single-frame reviews have no end-of-batch callback. Amortize cache
    // maintenance across explicit measurements, never across captured frames.
    private var inspected = 0
    fun storeInspection(id: String, summary: JSONObject, current: () -> Boolean) {
        store(id, summary, current)
        if (++inspected >= 64) {
            inspected = 0
            runCatching { trim() }
        }
    }

    fun trim() {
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
