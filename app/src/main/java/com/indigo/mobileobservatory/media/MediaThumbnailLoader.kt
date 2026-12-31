package com.indigo.mobileobservatory.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.exifinterface.media.ExifInterface
import com.indigo.mobileobservatory.recording.SERReader
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal object MediaThumbnailLoader {
    private const val MAX_DISK_CACHE_FILES = 300
    private const val PRUNE_TARGET_FILES = 240
    private const val JPEG_QUALITY = 85

    internal fun centerCropSquareBitmap(source: Bitmap, sizePx: Int): Bitmap {
        require(sizePx > 0) { "sizePx must be positive" }
        val width = source.width
        val height = source.height
        if (width <= 0 || height <= 0) return source
        if (width == sizePx && height == sizePx) return source
        val side = minOf(width, height)
        val left = (width - side) / 2
        val top = (height - side) / 2
        val srcRect = Rect(left, top, left + side, top + side)
        val dstRect = Rect(0, 0, sizePx, sizePx)
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        Canvas(out).drawBitmap(source, srcRect, dstRect, paint)
        return out
    }

    internal fun decodeSubsampledBitmap(file: File, minSidePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return null
        val shortSide = minOf(width, height)
        var sample = 1
        while (shortSide / (sample * 2) >= minSidePx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        return applyExifOrientation(decoded, orientation)
    }

    private fun applyExifOrientation(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return source
        }
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (rotated !== source) source.recycle()
        return rotated
    }

    suspend fun decodeSquareThumbnailBytes(bytes: ByteArray, sizePx: Int = 256): ImageBitmap? {
        if (bytes.isEmpty() || sizePx !in 64..1024) return null
        return withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val width = bounds.outWidth
            val height = bounds.outHeight
            if (width <= 0 || height <= 0) return@withContext null
            val shortSide = minOf(width, height)
            var sample = 1
            while (shortSide / (sample * 2) >= sizePx) {
                sample *= 2
            }
            val decoded = BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            ) ?: return@withContext null
            val square = centerCropSquareBitmap(decoded, sizePx)
            if (square !== decoded) decoded.recycle()
            square.asImageBitmap()
        }
    }

    suspend fun loadSquareThumbnail(
        context: Context,
        file: File,
        sizePx: Int = 256,
        expectedRevision: String? = null
    ): ImageBitmap? {
        if (sizePx !in 64..1024) return null
        return withContext(Dispatchers.IO) {
            val ctx = currentCoroutineContext()
            ctx.ensureActive()
            val revision = file.mediaRevision() ?: return@withContext null
            if (expectedRevision != null && expectedRevision != revision) return@withContext null
            val cacheDir = File(context.cacheDir, "media_thumbs_$sizePx")
            val cacheFile = File(cacheDir, "${diskCacheKey(file, revision, sizePx)}.jpg")
            if (cacheFile.isFile) {
                val cached = BitmapFactory.decodeFile(cacheFile.absolutePath)
                if (cached != null) {
                    if (cached.width == sizePx && cached.height == sizePx) {
                        if (file.mediaRevision() == revision) return@withContext cached.asImageBitmap()
                        cached.recycle()
                        return@withContext null
                    }
                    cached.recycle()
                }
            }

            val raw = try {
                decodeRawBitmap(file, sizePx) { ctx.ensureActive() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            } ?: return@withContext null

            ctx.ensureActive()
            val square = try {
                centerCropSquareBitmap(raw, sizePx)
            } finally {
                // Recycle only when a new bitmap was allocated below.
            }
            if (square !== raw) raw.recycle()

            if (file.mediaRevision() != revision) {
                square.recycle()
                return@withContext null
            }
            writeDiskCache(cacheDir, cacheFile, square)
            square.asImageBitmap()
        }
    }

    private fun decodeRawBitmap(file: File, sizePx: Int, checkActive: () -> Unit): Bitmap? {
        checkActive()
        return when (file.extension.lowercase()) {
            "jpg", "jpeg", "png", "webp" -> decodeSubsampledBitmap(file, sizePx)
            "fits", "fit", "fts" -> MediaImageEditing.previewFitsFrame(
                file = file,
                check = checkActive,
                maximumSide = sizePx
            )
            "ser", "pser" -> SERReader(file).use { reader ->
                if (!reader.open()) return null
                reader.readPreviewBitmap(0, cancelCheck = checkActive)
            }
            "mp4" -> {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    val scaledTarget = (sizePx * 2).coerceAtMost(1024)
                    if (Build.VERSION.SDK_INT >= 27) {
                        retriever.getScaledFrameAtTime(
                            0L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            scaledTarget,
                            scaledTarget
                        )
                    } else {
                        retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    }
                } finally {
                    retriever.release()
                }
            }
            else -> null
        }
    }

    private fun diskCacheKey(file: File, revision: String, sizePx: Int): String {
        val raw = "${file.absolutePath}|$revision|$sizePx"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(32)
        for (i in 0 until 16) {
            val v = digest[i].toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private fun writeDiskCache(cacheDir: File, target: File, bitmap: Bitmap) {
        try {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            val tmp = File(cacheDir, "${target.name}.tmp")
            FileOutputStream(tmp).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                    tmp.delete()
                    return
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
            }
            pruneDiskCache(cacheDir)
        } catch (_: Throwable) {
            // Disk cache is best-effort only.
        }
    }

    private fun pruneDiskCache(cacheDir: File) {
        val files = cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") } ?: return
        if (files.size <= MAX_DISK_CACHE_FILES) return
        files.sortBy { it.lastModified() }
        val removeCount = files.size - PRUNE_TARGET_FILES
        for (i in 0 until removeCount) {
            files[i].delete()
        }
    }

    private const val HEX = "0123456789abcdef"
}
