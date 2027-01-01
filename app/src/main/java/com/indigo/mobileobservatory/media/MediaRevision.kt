package com.indigo.mobileobservatory.media

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.util.Base64

private const val BLOCK = 4096
private const val CHANGE_WINDOW_MS = 1_000L
private const val MAX_DISPLAY_HINTS = 2048

// File timestamps use wall time. A forward correction must not instantly make a
// just-written file cacheable. Quarantine hints for a full tick window after
// discontinuities, including resume on devices whose nanoTime pauses in sleep.
internal class MediaHintClock {
    private var offsetMs: Long? = null
    private var resumeMs = Long.MIN_VALUE
    private var generation = Any()

    @Synchronized
    fun generationAt(wallMs: Long, elapsedMs: Long): Any? {
        val offset = wallMs - elapsedMs
        val anchor = offsetMs
        if (anchor == null || kotlin.math.abs(offset - anchor) > 250L) {
            if (anchor != null) {
                // Old hints must not come back after the quarantine, even for an
                // in-flight sample that publishes after the clock changed.
                generation = Any()
                resumeMs = elapsedMs + CHANGE_WINDOW_MS
            }
            offsetMs = offset
        }
        return if (elapsedMs >= resumeMs) generation else null
    }
}

private val hintClock = MediaHintClock()

private data class Stamp(
    val size: Long, val modified: FileTime, val key: Any?, val changed: FileTime?
)

private fun Path.stamp(): Stamp? {
    // Unix change time also catches writes outside the sampled blocks with restored mtime.
    // Basic-only providers can return a null fileKey and have no Unix change time.
    if ("unix" in fileSystem.supportedFileAttributeViews()) {
        val a = Files.readAttributes(this, "unix:isRegularFile,size,lastModifiedTime,fileKey,ctime", NOFOLLOW_LINKS)
        if (a["isRegularFile"] != true) return null
        return Stamp(a["size"] as Long, a["lastModifiedTime"] as FileTime, a["fileKey"], a["ctime"] as? FileTime)
    }
    val a = Files.readAttributes(this, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    return if (a.isRegularFile) Stamp(a.size(), a.lastModifiedTime(), a.fileKey(), a.creationTime()) else null
}

// Cache hints for display and speculative reads only. Every measurement and
// write/transfer still verifies actual bytes before the result can escape.
private class DisplayHint(val stamp: Stamp, val generation: Any, val revision: String)
private val recentRevisions = object : LinkedHashMap<String, DisplayHint>(256, .75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DisplayHint>) = size > MAX_DISPLAY_HINTS
}

internal fun File.mediaDisplayRevision(): String? = readRevision(allowHint = true)

// Linux can assign the same fractional ctime to writes in one clock tick.
// Never publish a hint sampled in that window: it could become stale before
// the next lookup, even when that lookup happens much later.
internal fun canCacheMediaChangeTime(changed: FileTime, sampleStartedMs: Long): Boolean =
    changed.toMillis() < sampleStartedMs - CHANGE_WINDOW_MS && changed.toInstant().nano != 0

/**
 * File I/O only. Opaque revision for a known path, never a file locator. Bound reads to
 * 12 KiB even for multi-GB recordings. This is a change detector, not a full-file checksum.
 * Never cache by stat alone: in-place writes can preserve both the inode and mtime.
 */
internal fun File.mediaRevision(): String? = readRevision(allowHint = false)

private fun File.readRevision(allowHint: Boolean): String? {
    val path = toPath()
    return try {
        val sampleStartedMs = System.currentTimeMillis()
        val generation = hintClock.generationAt(sampleStartedMs, System.nanoTime() / 1_000_000L)
        val before = path.stamp() ?: return null
        val size = before.size
        if (size <= 0) return null
        // File creation time on Basic-only providers is not change time.
        val cacheable = before.key != null && before.changed != null &&
            "unix" in path.fileSystem.supportedFileAttributeViews() &&
            canCacheMediaChangeTime(before.changed, sampleStartedMs)
        if (allowHint && cacheable && generation != null) {
            val hint = synchronized(recentRevisions) { recentRevisions[absolutePath] }
            if (hint?.generation === generation && hint.stamp == before) return hint.revision
        }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("$size|${before.modified}|${before.key}|${before.changed}\u0000".toByteArray())
        FileChannel.open(path, READ, NOFOLLOW_LINKS).use { input ->
            val buffer = ByteBuffer.allocate(minOf(BLOCK.toLong(), size).toInt())
            fun sample(offset: Long, count: Int) {
                buffer.clear()
                buffer.limit(count)
                while (buffer.hasRemaining()) {
                    if (input.read(buffer, offset + buffer.position()) <= 0) throw IOException("short read")
                }
                digest.update(buffer.array(), 0, count)
            }
            if (size <= 3L * BLOCK) {
                for (offset in 0 until size.toInt() step BLOCK) {
                    sample(offset.toLong(), minOf(BLOCK, size.toInt() - offset))
                }
            } else {
                sample(0, BLOCK)
                sample((size - BLOCK) / 2, BLOCK)
                sample(size - BLOCK, BLOCK)
            }
        }
        if (before != path.stamp()) return null
        val token = "r2-" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest())
        if (cacheable && generation != null) synchronized(recentRevisions) {
            recentRevisions[absolutePath] = DisplayHint(before, generation, token)
        }
        token
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}
