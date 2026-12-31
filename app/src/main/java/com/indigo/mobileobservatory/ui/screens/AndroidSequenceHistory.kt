package com.indigo.mobileobservatory.ui.screens

import android.graphics.Bitmap
import androidx.compose.runtime.State
import androidx.compose.ui.graphics.asImageBitmap
import com.indigo.mobileobservatory.camera.CameraPreviewSettings
import com.indigo.mobileobservatory.media.CameraImagePreview
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.sequence.SequenceFrameArchive
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal class AndroidSequenceHistory(
    private val runtime: SequenceRuntime,
    override val runId: String,
    override val total: Int,
    private val archive: State<SequenceFrameArchive?>,
    private val settings: () -> CameraPreviewSettings
) : SequenceCaptureHistorySource {
    // Only the open history list observes measurements. Never hold an old run's full frame list.
    override val revision: Long get() = archive.value?.takeIf { it.runId == runId }?.revision ?: 0L
    override suspend fun page(endExclusive: Int) =
        runtime.localArchive()?.takeIf { it.runId == runId }?.page(endExclusive).orEmpty()

    override suspend fun preview(frameId: String) = withContext(Dispatchers.IO) {
        runtime.readSequencePreview(runId, frameId, settings()) { !isActive }?.asImageBitmap()
    }
}

internal fun SequenceRuntime.readSequencePreview(
    run: String,
    frame: String,
    settings: CameraPreviewSettings,
    cancelled: () -> Boolean
): Bitmap? {
    fun current() = localArchive()?.takeIf { it.runId == run }
    val file = current()?.resolve(frame) ?: return null
    return MediaUsageRegistry.acquire(listOfNotNull(file.parentFile, file), waitForExclusive = false).use {
        if (current()?.resolve(frame) != file || cancelled()) return@use null
        val bitmap = CameraImagePreview.prepare(file, settings, 1280) { cancelled() || current() == null }.bitmap
        if (current()?.resolve(frame) == file && !cancelled()) bitmap else {
            bitmap.recycle()
            null
        }
    }
}
