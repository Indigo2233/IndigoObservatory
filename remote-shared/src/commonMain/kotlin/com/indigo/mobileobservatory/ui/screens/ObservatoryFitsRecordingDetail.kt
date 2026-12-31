package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.quality.InspectionAction
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.quality.InspectionSource
import com.indigo.mobileobservatory.quality.LocalStarWorkspace
import com.indigo.mobileobservatory.remote.shared.resources.*
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource

/** FITS recording playback retains the current frame while the star inspector covers it.
 * Frame editing is a separate action with its own confirmation and is never invoked here
 * when opening the read-only inspection. */
@Composable
fun ObservatoryFitsRecordingDetail(
    directoryName: String, recording: InspectionSource.Saved?, revision: Int,
    load: suspend (Long) -> ImageBitmap, onBack: () -> Unit, onShareFirst: () -> Unit,
    onStack: (() -> Unit)?, onEdit: (() -> Unit)?
) {
    val files = recording?.originals
    var index by rememberSaveable { mutableLongStateOf(0) }
    val position = if (files.isNullOrEmpty()) 0L else index.coerceIn(0, files.lastIndex.toLong())
    val inspector = LocalStarWorkspace.current
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(Res.string.back)) }
            Text(directoryName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium)
            if (onStack != null) InspectionAction(onClick = onStack, enabled = !files.isNullOrEmpty()) {
                Text(stringResource(Res.string.stack_offline_title))
            }
            MediaActionsMenu(stringResource(Res.string.media_more_actions),
                Modifier.testTag("media-recording-menu"), enabled = !files.isNullOrEmpty()) { close ->
                if (inspector != null && recording != null && !files.isNullOrEmpty()) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.star_inspect)) },
                        onClick = { close(); inspector.open(recording.copy(member = position.toInt())) },
                        modifier = Modifier.testTag("media-inspect-stars")
                    )
                }
                DropdownMenuItem(text = { Text(stringResource(Res.string.media_recording_share_first)) },
                    onClick = { close(); onShareFirst() })
                if (onEdit != null) {
                    DropdownMenuItem(text = { Text(stringResource(Res.string.media_recording_review_frames)) },
                        onClick = { close(); onEdit() })
                }
            }
        }
        if (files.isNullOrEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (files == null) CircularProgressIndicator()
                else Text(stringResource(Res.string.stack_fits_empty))
            }
        } else {
            key(revision, files[position.toInt()]) {
                RecordingFramePreview(position, Modifier.fillMaxWidth().weight(1f), load)
            }
            RecordingFrameNavigation(position, files.size.toLong(), { index = it }, files[position.toInt()].name)
        }
    }
}

@Composable
private fun MediaActionsMenu(
    description: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable (close: () -> Unit) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled, modifier = modifier) {
            Icon(Icons.Default.MoreVert, description)
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            content { expanded = false }
        }
    }
}

@Composable
fun RecordingFrameNavigation(index: Long, total: Long, onMove: (Long) -> Unit, filename: String?) {
    var number by rememberSaveable(index) { mutableStateOf((index + 1).toString()) }
    val destination = number.toLongOrNull()?.takeIf { it in 1..total }
    Column {
        Text(stringResource(Res.string.media_parity_frame_counter, index + 1, total), style = MaterialTheme.typography.labelLarge)
        if (filename != null) Text(filename, style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = { onMove(index - 1) }, enabled = index > 0) {
                Icon(Icons.Default.ChevronLeft, stringResource(Res.string.media_parity_prev_frame))
            }
            IconButton(onClick = { onMove(index + 1) }, enabled = index + 1 < total,
                modifier = Modifier.testTag("media-recording-next")) {
                Icon(Icons.Default.ChevronRight, stringResource(Res.string.media_parity_next_frame))
            }
            RecordingFrameNumberField(number, { number = it }, stringResource(Res.string.media_recording_frame_number), Modifier.weight(1f))
            InspectionAction(onClick = { destination?.let { onMove(it - 1) } }, enabled = destination != null) {
                Text(stringResource(Res.string.go))
            }
        }
    }
}

@Composable
fun RecordingFrameNumberField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier) {
    OutlinedTextField(value, { onChange(it.filter(Char::isDigit).take(18)) }, modifier,
        label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable
fun RecordingFramePreview(index: Long, modifier: Modifier, load: suspend (Long) -> ImageBitmap) {
    val currentLoad by rememberUpdatedState(load)
    val preview by produceState<Result<ImageBitmap>?>(null, index) {
        value = null
        value = try { Result.success(currentLoad(index)) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { Result.failure(failure) }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val result = preview
        val bitmap = result?.getOrNull()
        when {
            bitmap != null -> Image(bitmap, stringResource(Res.string.seq_history_frame, index + 1),
                Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            result == null -> CircularProgressIndicator()
            else -> Text(stringResource(Res.string.media_recording_preview_failed))
        }
    }
}
