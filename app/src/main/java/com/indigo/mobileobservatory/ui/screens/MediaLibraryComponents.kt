package com.indigo.mobileobservatory.ui.screens

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.quality.InspectionSource
import com.indigo.mobileobservatory.quality.recordingRevision
import com.indigo.mobileobservatory.quality.starRevision
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.stacking.previewFitsFrame
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Called on IO, at the same time as the gallery opens the original file. */
internal fun File.inspectionSnapshot(): InspectionSource.Saved = InspectionSource.Saved(
    absolutePath, name, 0, lastModified(), listOf(InspectionSource.Original(name, starRevision().orEmpty()))
)

internal fun File.recordingSnapshot(): InspectionSource.Saved {
    val modified = lastModified()
    val directoryRevision = recordingRevision()
    val members = MediaLibrary.fitsRecordingMembers(this).map { member ->
        InspectionSource.Original(member.name, member.starRevision().orEmpty())
    }
    return InspectionSource.Saved(absolutePath, name, 0, modified,
        members.takeIf {
            directoryRevision != null && lastModified() == modified && recordingRevision() == directoryRevision
        }.orEmpty(),
        recordingRevision = directoryRevision)
}

internal suspend fun decodedRecordingFrame(load: suspend () -> Bitmap) =
    try { load().asImageBitmap() } catch (_: OutOfMemoryError) { error("memory_budget") }

@Composable
internal fun FitsSequencePreviewScreen(directory: File, revision: Int, onBack: () -> Unit,
    onStack: (() -> Unit)?, onEdit: (() -> Unit)?) {
    val context = LocalContext.current
    val shareFiles = rememberMediaShareLauncher(leaseDirectory = directory) {
        Toast.makeText(context, R.string.media_share_failed, Toast.LENGTH_LONG).show()
    }
    key(directory.absolutePath) {
        val recording by produceState<InspectionSource.Saved?>(null, revision) {
            value = null
            value = withContext(Dispatchers.IO) { directory.recordingSnapshot() }
        }
        val snapshot = recording
        ObservatoryFitsRecordingDetail(
            directory.name, snapshot, revision,
            load = { frame ->
                val currentRecording = requireNotNull(snapshot)
                val member = currentRecording.originals?.getOrNull(Math.toIntExact(frame))
                    ?: error("source_changed")
                val file = directory.resolve(member.name)
                decodedRecordingFrame {
                    withContext(Dispatchers.IO) {
                        MediaUsageRegistry.acquire(file, waitForExclusive = false).use {
                            fun current() = directory.recordingRevision() == currentRecording.recordingRevision &&
                                file.starRevision() == member.revision
                            check(current())
                            val bitmap = previewFitsFrame(file) { ensureActive() }
                            if (!current()) {
                                bitmap.recycle()
                                error("source_changed")
                            }
                            bitmap
                        }
                    }
                }
            },
            onBack = onBack,
            onShareFirst = { snapshot?.originals?.firstOrNull()?.let { shareFiles(listOf(directory.resolve(it.name))) } },
            onStack = onStack,
            onEdit = onEdit
        )
    }
}
