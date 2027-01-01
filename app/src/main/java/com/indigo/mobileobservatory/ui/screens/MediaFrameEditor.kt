package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.media.MediaTrash
import com.indigo.mobileobservatory.media.mediaRevision
import com.indigo.mobileobservatory.recording.RecordingFrameSelection
import com.indigo.mobileobservatory.recording.SERReader
import com.indigo.mobileobservatory.recording.SerFrameEditor
import com.indigo.mobileobservatory.stacking.fitsSequenceMembers
import com.indigo.mobileobservatory.stacking.previewFitsFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class FitsMember(val file: File, val revision: String = checkNotNull(file.mediaRevision()) { "source_changed" }) {
    fun current() = file.mediaRevision() == revision
}

@Composable
internal fun MediaFrameEditor(
    file: File,
    trash: File?,
    isRecording: (File) -> Boolean,
    onDismiss: () -> Unit,
    onEdited: (failed: Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sourceBusy by rememberUpdatedState(isRecording)
    val snapshot by produceState<Result<Pair<SerFrameEditor.Layout?, List<FitsMember>>>?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                check(!sourceBusy(file)) { "recording_active" }
                if (file.isDirectory) {
                    checkNotNull(trash) { "storage_unavailable" }
                    val frames = fitsSequenceMembers(file).map { FitsMember(it) }
                    check(frames.isNotEmpty()) { "stack_fits_empty" }
                    null to frames
                } else SerFrameEditor.readLayout(file) to emptyList()
            }
        }
    }
    val result = snapshot
    val info = result?.getOrNull()
    if (info == null) {
        AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.stack_review_frames)) },
            text = {
                if (result == null) CircularProgressIndicator()
                else Text(stringResource(frameEditMessage(result.exceptionOrNull()?.message)))
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } })
        return
    }

    val (recording, members) = info
    val directory = recording == null
    val total = recording?.frames ?: members.size.toLong()
    val identity = "${file.absolutePath}|${info.hashCode()}"
    var pending by remember(identity) { mutableStateOf<RecordingFrameSelection?>(null) }
    var progress by remember(identity) { mutableIntStateOf(-1) }
    var operationError by remember(identity) { mutableStateOf<String?>(null) }
    val working = progress >= 0
    val filenames = remember(members) { members.map { it.file.name } }
    key(identity) {
        FrameReview(total, filenames, working, progress, operationError,
            load = { index -> withContext(Dispatchers.IO) {
                check(!sourceBusy(file)) { "recording_active" }
                if (directory) {
                    val member = members[index.toInt()]
                    check(member.current()) { "source_changed" }
                    previewFitsFrame(member.file) { ensureActive() }.also {
                        if (!member.current()) {
                            it.recycle()
                            error("source_changed")
                        }
                    }
                }
                else SERReader(file).use { reader ->
                    check(reader.open()) { reader.lastError ?: "frame_edit_invalid_ser" }
                    reader.readPreviewBitmap(index.toInt(), maxPixels = 262_144) { ensureActive() }
                        ?: error("frame_edit_invalid_ser")
                }
            } }, onDismiss = { if (!working) onDismiss() }, onRequest = { pending = it })
    }
    pending?.let { selection ->
        AlertDialog(onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.frame_edit_confirm_title)) },
            text = { Text(stringResource(if (directory) R.string.frame_edit_confirm_fits else R.string.frame_edit_confirm_ser,
                selection.total - selection.count)) },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    progress = 0
                    operationError = null
                    scope.launch {
                        try {
                            val failed = withContext(Dispatchers.IO) {
                                check(!sourceBusy(file)) { "recording_active" }
                                if (recording != null) {
                                    SerFrameEditor.removeExcluded(file, recording, selection, { sourceBusy(file) },
                                        { ensureActive() }) { copied, bytes ->
                                        progress = (100.0 * copied / bytes).toInt()
                                    }
                                    0
                                } else {
                                    check(fitsSequenceMembers(file).map { FitsMember(it) } == members) { "source_changed" }
                                    val target = checkNotNull(trash)
                                    var failedFrames = 0
                                    var completed = 0L
                                    for (range in selection.excluded) for (index in range) {
                                        ensureActive()
                                        val member = members[index.toInt()]
                                        val moved = MediaTrash.moveSequenceFrame(member.file, target) {
                                            ensureActive()
                                            !sourceBusy(file) && member.current()
                                        }
                                        if (!moved) failedFrames++
                                        completed++
                                        progress = (100.0 * completed / (selection.total - selection.count)).toInt()
                                    }
                                    failedFrames
                                }
                            }
                            if (failed.toLong() == selection.total - selection.count) {
                                operationError = context.getString(R.string.media_trash_failed)
                            } else onEdited(failed)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            operationError = context.getString(frameEditMessage(failure.message))
                        } finally {
                            progress = -1
                        }
                    }
                }) { Text(stringResource(R.string.stack_apply_frame_selection)) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

private fun frameEditMessage(code: String?) = when (code) {
    "source_changed" -> R.string.stack_reason_source
    "recording_active" -> R.string.stack_recording_excluded
    "stack_fits_empty" -> R.string.stack_fits_empty
    "storage_full", "storage_unavailable" -> R.string.stack_reason_storage
    "frame_edit_invalid_ser" -> R.string.frame_edit_invalid_ser
    else -> R.string.frame_edit_failed
}

@Composable
private fun FrameReview(
    total: Long,
    filenames: List<String>,
    working: Boolean,
    progress: Int,
    error: String?,
    load: suspend (Long) -> Bitmap,
    onDismiss: () -> Unit,
    onRequest: (RecordingFrameSelection) -> Unit
) {
    val saver = listSaver<RecordingFrameSelection, Long>(
        save = { selection -> listOf(selection.total) + selection.excluded.flatMap { listOf(it.first, it.last) } },
        restore = { values ->
            RecordingFrameSelection.fromExcluded(values.first(), values.drop(1).chunked(2).map { it[0]..it[1] })
        }
    )
    var selection by rememberSaveable(stateSaver = saver) { mutableStateOf(RecordingFrameSelection(total)) }
    var frame by rememberSaveable { mutableLongStateOf(0) }
    var rangeOpen by rememberSaveable { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(16.dp).widthIn(max = 620.dp).fillMaxWidth().fillMaxHeight(.92f),
            shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.stack_review_frames), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.stack_frames_kept, selection.count, selection.total),
                    style = MaterialTheme.typography.bodySmall)
                if (working) {
                    LinearProgressIndicator(progress = progress / 100f, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.frame_edit_writing))
                } else {
                RecordingFramePreview(frame, Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 280.dp)) {
                    decodedRecordingFrame { load(it) }
                }
                RecordingFrameNavigation(frame, total, { frame = it }, filenames.getOrNull(frame.toInt()))
                val excluded = selection.isExcluded(frame)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (excluded) R.string.stack_frame_excluded else R.string.stack_frame_kept))
                    ObservatorySecondaryButton(onClick = {
                        selection = if (excluded) selection.restore(frame..frame) else selection.exclude(frame..frame)
                    }) { Text(stringResource(if (excluded) R.string.stack_restore_frame else R.string.stack_exclude_frame)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { rangeOpen = true }) { Text(stringResource(R.string.stack_edit_frame_range)) }
                    TextButton(onClick = { selection = RecordingFrameSelection(selection.total) },
                        enabled = selection.excluded.isNotEmpty()) {
                        Text(stringResource(R.string.stack_restore_all_frames))
                    }
                }
                if (selection.count == 0L) Text(stringResource(R.string.stack_no_kept_frames), color = MaterialTheme.colorScheme.error)
                }
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, enabled = !working) { Text(stringResource(R.string.cancel)) }
                    ObservatoryPrimaryButton(onClick = { onRequest(selection) }, enabled = !working && selection.count in 1 until total) {
                        Text(stringResource(R.string.stack_apply_frame_selection))
                    }
                }
            }
        }
    }
    if (rangeOpen) FrameRangeDialog(frame, selection.total, { rangeOpen = false }) { range, remove ->
        selection = if (remove) selection.exclude(range) else selection.restore(range)
        rangeOpen = false
    }
}

@Composable
private fun FrameRangeDialog(frame: Long, total: Long, onDismiss: () -> Unit,
    onApply: (LongRange, Boolean) -> Unit) {
    var start by rememberSaveable { mutableStateOf((frame + 1).toString()) }
    var end by rememberSaveable { mutableStateOf((frame + 1).toString()) }
    val first = start.toLongOrNull()
    val last = end.toLongOrNull()
    val range = if (first != null && last != null && first in 1..total && last in first..total)
        (first - 1)..(last - 1) else null
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stack_edit_frame_range)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.stack_frame_range_hint, total))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RecordingFrameNumberField(start, { start = it }, stringResource(R.string.stack_frame_start), Modifier.weight(1f))
                    RecordingFrameNumberField(end, { end = it }, stringResource(R.string.stack_frame_end), Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { range?.let { onApply(it, true) } }, enabled = range != null) {
                Text(stringResource(R.string.stack_exclude_range))
            }
        },
        dismissButton = {
            TextButton(onClick = { range?.let { onApply(it, false) } }, enabled = range != null) {
                Text(stringResource(R.string.stack_restore_range))
            }
        }
    )
}
