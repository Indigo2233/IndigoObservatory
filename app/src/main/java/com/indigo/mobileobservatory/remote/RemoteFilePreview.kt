package com.indigo.mobileobservatory.remote

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import com.indigo.mobileobservatory.media.MediaImageEditing
import com.indigo.mobileobservatory.media.MediaThumbnailLoader
import com.indigo.mobileobservatory.recording.SERReader
import java.io.ByteArrayOutputStream
import java.io.File

internal data class RemoteFilePreview(val jpeg: ByteArray, val count: Int)

/** Reads one display-sized frame. Original files are never returned by this endpoint. */
internal fun renderRemoteFilePreview(
    file: File,
    index: Int,
    authorized: () -> Boolean,
    maxSide: Int? = null
): RemoteFilePreview? {
    fun checkAccess() = check(authorized())
    checkAccess()
    val squareSize = maxSide?.coerceIn(64, 1024)
    val count: Int
    val bitmap: Bitmap
    when (file.extension.lowercase()) {
        "jpg", "jpeg", "png", "webp" -> {
            if (index != 0) return null
            count = 1
            bitmap = if (squareSize != null) {
                MediaThumbnailLoader.decodeSubsampledBitmap(file, squareSize) ?: return null
            } else {
                val source = MediaImageEditing.prepare(file, cancelled = { !authorized() })
                MediaImageEditing.renderPreview(
                    source,
                    com.indigo.mobileobservatory.media.MediaImageEditSettings()
                ) { !authorized() }
            }
        }
        "fits", "fit", "fts" -> {
            if (index != 0) return null
            count = 1
            bitmap = MediaImageEditing.previewFitsFrame(
                file = file,
                check = ::checkAccess,
                maximumSide = squareSize ?: 640
            )
        }
        "ser", "pser" -> {
            SERReader(file).use { reader ->
                if (!reader.open()) return null
                count = reader.header?.frameCount ?: return null
                if (index !in 0 until count) return null
                bitmap = reader.readPreviewBitmap(index, cancelCheck = ::checkAccess) ?: return null
            }
        }
        "mp4" -> {
            if (Build.VERSION.SDK_INT < 27) return null
            val video = MediaMetadataRetriever()
            try {
                video.setDataSource(file.absolutePath)
                val duration = video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE.toLong() } ?: return null
                // MP4 previews use 100 ms positions, independent of the recording frame rate.
                count = ((duration + 99) / 100).toInt()
                if (index !in 0 until count) return null
                val target = if (squareSize != null) (squareSize * 2).coerceAtMost(1024) else 1024
                val option = if (squareSize != null && index == 0) {
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                } else {
                    MediaMetadataRetriever.OPTION_CLOSEST
                }
                bitmap = video.getScaledFrameAtTime(
                    index * 100_000L,
                    option,
                    target,
                    target
                ) ?: return null
            } finally {
                video.release()
            }
        }
        else -> return null
    }
    var output = bitmap
    return try {
        checkAccess()
        if (squareSize != null) {
            val cropped = MediaThumbnailLoader.centerCropSquareBitmap(bitmap, squareSize)
            if (cropped !== bitmap) {
                bitmap.recycle()
                output = cropped
            }
        }
        val bytes = ByteArrayOutputStream()
        val quality = if (squareSize != null) 85 else 90
        if (!output.compress(Bitmap.CompressFormat.JPEG, quality, bytes)) return null
        RemoteFilePreview(bytes.toByteArray(), count)
    } finally {
        if (!output.isRecycled) output.recycle()
    }
}
