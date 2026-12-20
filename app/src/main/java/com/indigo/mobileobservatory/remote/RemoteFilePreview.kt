package com.indigo.mobileobservatory.remote

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import com.indigo.mobileobservatory.media.MediaImageEditing
import com.indigo.mobileobservatory.recording.SERReader
import java.io.ByteArrayOutputStream
import java.io.File

internal data class RemoteFilePreview(val jpeg: ByteArray, val count: Int)

/** Reads one display-sized frame. Original files are never returned by this endpoint. */
internal fun renderRemoteFilePreview(file: File, index: Int, authorized: () -> Boolean): RemoteFilePreview? {
    fun checkAccess() = check(authorized())
    checkAccess()
    val count: Int
    val bitmap: Bitmap
    when (file.extension.lowercase()) {
        "jpg", "jpeg", "png", "webp" -> {
            if (index != 0) return null
            count = 1
            val source = MediaImageEditing.prepare(file, cancelled = { !authorized() })
            bitmap = MediaImageEditing.renderPreview(source, com.indigo.mobileobservatory.media.MediaImageEditSettings()) {
                !authorized()
            }
        }
        "fits", "fit", "fts" -> {
            if (index != 0) return null
            count = 1
            bitmap = MediaImageEditing.previewFitsFrame(file, ::checkAccess)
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
                bitmap = video.getScaledFrameAtTime(index * 100_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST, 1024, 1024) ?: return null
            } finally {
                video.release()
            }
        }
        else -> return null
    }
    return try {
        checkAccess()
        val bytes = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, bytes)) return null
        RemoteFilePreview(bytes.toByteArray(), count)
    } finally {
        bitmap.recycle()
    }
}
