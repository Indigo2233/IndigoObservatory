package com.indigo.mobileobservatory.ui.screens

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.indigo.mobileobservatory.camera.CameraPreviewSettings
import com.indigo.mobileobservatory.media.CameraImagePreview
import com.indigo.mobileobservatory.media.MediaThumbnailLoader
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.sequence.CompletedSequenceIndex
import com.indigo.mobileobservatory.sequence.SessionFrame
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal fun CompletedSequenceIndex.Group.mediaItem() = ObservatoryMediaItem(
    id = id,
    name = name,
    kind = "SEQUENCE",
    modifiedMs = modifiedMs,
    scope = MEDIA_SEQUENCE_GROUP_SCOPE,
    sequenceCount = count,
    sequenceRevision = revision
)

internal class AndroidCompletedSequenceMedia(
    val index: CompletedSequenceIndex,
    private val settings: () -> CameraPreviewSettings
) {
    suspend fun cover(context: Context, item: ObservatoryMediaItem, sizePx: Int): ImageBitmap? =
        withContext(Dispatchers.IO) {
            val file = index.resolveCover(item.id) ?: return@withContext null
            MediaUsageRegistry.acquire(listOfNotNull(file.parentFile, file), waitForExclusive = false).use {
                if (file != index.resolveCover(item.id)) return@use null
                val bitmap = MediaThumbnailLoader.loadSquareThumbnail(context, file, sizePx)
                bitmap.takeIf { isActive && file == index.resolveCover(item.id) }
            }
        }

    fun history(item: ObservatoryMediaItem): SequenceCaptureHistorySource? {
        if (!mediaItemIsSequenceGroup(item) || item.sequenceCount <= 0 || !CompletedSequenceIndex.isGroupId(item.id)) {
            return null
        }
        return object : SequenceCaptureHistorySource {
            override val runId = item.id
            override val total = item.sequenceCount
            override val revision = item.sequenceRevision

            private fun archive() = index.resolve(runId)?.takeIf { it.revision == revision && it.frames.size == total }

            override suspend fun page(endExclusive: Int): List<SessionFrame> = withContext(Dispatchers.IO) {
                archive()?.page(endExclusive).orEmpty()
            }

            override suspend fun preview(frameId: String): ImageBitmap? = withContext(Dispatchers.IO) {
                val archive = archive() ?: return@withContext null
                val file = archive.resolve(frameId) ?: return@withContext null
                MediaUsageRegistry.acquire(listOf(archive.directory, file), waitForExclusive = false).use {
                    fun current() = isActive && index.isCurrent(runId) && file == archive.resolve(frameId)
                    if (!current()) return@use null
                    val bitmap = CameraImagePreview.prepare(file, settings(), 1280) { !isActive }.bitmap
                    if (current()) bitmap.asImageBitmap() else {
                        bitmap.recycle()
                        null
                    }
                }
            }
        }
    }
}
