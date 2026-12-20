package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import com.indigo.mobileobservatory.remote.shared.cacheRemoteFile
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.util.ImageUtils
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Android adapter for editing one remote media item.
 * Downloads an authorized copy into a task cache directory, opens the native detached editor,
 * and deletes the copy when the editor closes, authority changes, or the composable leaves.
 */
@Composable
fun RemoteMediaEditor(
    viewModel: CameraViewModel,
    controller: RemoteWorkspaceController,
    item: ObservatoryMediaItem,
    onBack: () -> Unit
) {
    if (!mediaKindSupportsClientEdit(item.kind)) {
        RemoteMediaEditorUnsupported(item, onBack)
        return
    }
    RemoteMediaEditorDownload(viewModel, controller, item, onBack)
}

@Composable
private fun RemoteMediaEditorUnsupported(
    item: ObservatoryMediaItem,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val chinese = context.resources.configuration.locales[0].language.startsWith("zh")
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("remote-media-editor"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, stringResource(R.string.back), tint = Color.White)
                }
                Text(
                    text = item.name,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                text = if (chinese) REMOTE_EDIT_UNSUPPORTED_ZH else REMOTE_EDIT_UNSUPPORTED_EN,
                color = Color(0xFFFF8A80),
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedButton(onClick = onBack) {
                Text(stringResource(R.string.back))
            }
        }
    }
}

@Composable
private fun RemoteMediaEditorDownload(
    viewModel: CameraViewModel,
    controller: RemoteWorkspaceController,
    item: ObservatoryMediaItem,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val directory = remember(item.id) {
        val safeId = item.id
            .filter { it.isLetterOrDigit() || it in "-_." }
            .take(48)
            .ifBlank { "media" }
        // Under FileProvider's configured cache root so sharing the original copy works.
        File(context.cacheDir, "media-share/remote-edit/$safeId-${UUID.randomUUID()}")
    }
    val remoteState by controller.state.collectAsStateWithPageLifecycle()
    val startConnectionAtMs = remember(item.id) { controller.state.value.connectedAtMs }
    val progress = remember(item.id) { MutableStateFlow<Pair<Long, Long>?>(null) }
    val progressState by progress.collectAsStateWithPageLifecycle()
    var localFile by remember(item.id) { mutableStateOf<File?>(null) }
    var error by remember(item.id) { mutableStateOf<String?>(null) }
    var downloading by remember(item.id) { mutableStateOf(true) }
    var attempt by remember(item.id) { mutableIntStateOf(0) }
    var closed by remember(item.id) { mutableStateOf(false) }

    fun releaseAndClose(notify: Boolean) {
        if (closed) return
        closed = true
        directory.deleteRecursively()
        if (notify) onBack()
    }

    DisposableEffect(item.id) {
        onDispose { directory.deleteRecursively() }
    }

    LaunchedEffect(item.id, attempt, remoteState.canControl, remoteState.connectedAtMs) {
        if (closed) return@LaunchedEffect
        val revoked = !remoteState.canControl ||
            (startConnectionAtMs != null && remoteState.connectedAtMs != startConnectionAtMs)
        if (revoked) {
            localFile = null
            releaseAndClose(notify = true)
            return@LaunchedEffect
        }
        if (localFile != null) return@LaunchedEffect
        downloading = true
        error = null
        progress.value = null
        if (item.sizeBytes !in 1L..REMOTE_EDIT_MAX_BYTES) {
            error = context.getString(R.string.remote_file_download_failed)
            downloading = false
            return@LaunchedEffect
        }
        try {
            directory.parentFile?.mkdirs()
            val cached = controller.cacheRemoteFile(item, directory) { done, total ->
                progress.value = done to total
            }
            if (closed) {
                directory.deleteRecursively()
                return@LaunchedEffect
            }
            if (!controller.state.value.canControl) {
                directory.deleteRecursively()
                releaseAndClose(notify = true)
                return@LaunchedEffect
            }
            localFile = cached
        } catch (cancelled: CancellationException) {
            directory.deleteRecursively()
            throw cancelled
        } catch (failure: Exception) {
            directory.deleteRecursively()
            error = when {
                failure.message == "storage_full" -> context.getString(R.string.media_edit_storage)
                else -> context.getString(R.string.remote_file_download_failed)
            }
        } finally {
            downloading = false
        }
    }

    val file = localFile
    if (file != null) {
        PlayerScreen(
            recordingsDir = viewModel.getRecordingsDir(),
            capturesDir = viewModel.getCapturesDir(),
            initialFile = file,
            onBack = { releaseAndClose(notify = true) },
            detached = true
        )
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("remote-media-editor"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(onClick = { releaseAndClose(notify = true) }) {
                    Icon(Icons.Default.ArrowBack, stringResource(R.string.back), tint = Color.White)
                }
                Text(
                    text = item.name,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            val message = error
            if (message != null || !downloading) {
                Text(
                    text = message ?: context.getString(R.string.remote_file_download_failed),
                    color = Color(0xFFFF8A80),
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = {
                        error = null
                        attempt++
                    }) {
                        Text(stringResource(R.string.retry))
                    }
                    OutlinedButton(onClick = { releaseAndClose(notify = true) }) {
                        Text(stringResource(R.string.back))
                    }
                }
            } else {
                Text(
                    text = context.getString(R.string.remote_file_downloading, item.name),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium
                )
                val bytes = progressState
                val done = bytes?.first ?: 0L
                val total = bytes?.second ?: 0L
                if (total > 0L) {
                    LinearProgressIndicator(
                        progress = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "${ImageUtils.formatFileSize(done)} / ${ImageUtils.formatFileSize(total)}",
                        color = Color.White.copy(alpha = 0.72f),
                        style = MaterialTheme.typography.labelSmall
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                OutlinedButton(onClick = { releaseAndClose(notify = true) }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    }
}

private const val REMOTE_EDIT_MAX_BYTES: Long = 2L * 1024L * 1024L * 1024L
private const val REMOTE_EDIT_UNSUPPORTED_ZH = "当前客户端不支持离线编辑，请下载后处理。"
private const val REMOTE_EDIT_UNSUPPORTED_EN = "Offline editing is unavailable. Download the file to edit it."
