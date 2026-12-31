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

private data class Stamp(
    val size: Long, val modified: FileTime, val key: Any?, val changed: FileTime?
)

private fun Path.stamp(): Stamp? {
    // Unix change time also catches writes outside the sampled blocks with restored mtime.
    // Basic-only providers can return a null fileKey. Always sample on both paths.
    if ("unix" in fileSystem.supportedFileAttributeViews()) {
        val a = Files.readAttributes(this, "unix:isRegularFile,size,lastModifiedTime,fileKey,ctime", NOFOLLOW_LINKS)
        if (a["isRegularFile"] != true) return null
        return Stamp(a["size"] as Long, a["lastModifiedTime"] as FileTime, a["fileKey"], a["ctime"] as? FileTime)
    }
    val a = Files.readAttributes(this, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    return if (a.isRegularFile) Stamp(a.size(), a.lastModifiedTime(), a.fileKey(), a.creationTime()) else null
}

/**
 * File I/O only. Opaque revision for a known path, never a file locator. Bound reads to
 * 12 KiB even for multi-GB recordings. This is a change detector, not a full-file checksum.
 * Never cache by stat alone: in-place writes can preserve both the inode and mtime.
 */
internal fun File.mediaRevision(): String? {
    val path = toPath()
    return try {
        val before = path.stamp() ?: return null
        val size = before.size
        if (size <= 0) return null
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
        "r2-" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest())
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}
