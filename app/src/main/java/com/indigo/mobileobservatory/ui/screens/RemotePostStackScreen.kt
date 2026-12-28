package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import com.indigo.mobileobservatory.remote.shared.cacheRemoteFile
import com.indigo.mobileobservatory.recording.MediaCategory
import com.indigo.mobileobservatory.stacking.StackMode
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect

/**
 * Android app slot for the shared remote post-stack route. It copies an authorized Host
 * recording into a private task cache and then runs the native offline stacking workflow,
 * which keeps the existing controls and processing path. [sourceItem] is present
 * for a Host media entry and omitted when the user opens post stacking from Tools.
 */
@Composable
fun RemotePostStackScreen(
    viewModel: CameraViewModel,
    controller: RemoteWorkspaceController,
    sourceItem: ObservatoryMediaItem? = null,
    onBack: () -> Unit,
    initialFile: File? = null,
    sourceFileId: String? = null,
    sourceName: String? = null
) {
    var playerFile by remember { mutableStateOf<File?>(null) }
    var showPlayer by remember { mutableStateOf(false) }
    val openResult: (File?) -> Unit = { file ->
        playerFile = file
        showPlayer = true
    }
    if (initialFile != null) {
        if (sourceItem != null && !isPostStackRecording(initialFile.name, sourceItem.kind)) {
            PostStackBlocked(
                title = stringResource(R.string.remote_post_stack_type_title),
                body = stringResource(R.string.remote_post_stack_type_body),
                onBack = onBack
            )
            return
        }
        PostStackHost(
            viewModel = viewModel,
            onBack = onBack,
            showPlayer = showPlayer,
            playerFile = playerFile,
            onOpenResult = openResult,
            onClosePlayer = { showPlayer = false; playerFile = null },
            initialSource = initialFile,
            initialKey = sourceItem?.id ?: initialFile.absolutePath
        )
        return
    }
    if (sourceItem == null && !sourceFileId.isNullOrBlank()) {
        // A Host file id without its media item cannot be resolved without a global
        // list lookup or a same-name match. Require the caller to reopen from media.
        PostStackBlocked(
            title = stringResource(R.string.remote_post_stack_reopen_title),
            body = stringResource(R.string.remote_post_stack_reopen_body),
            onBack = onBack
        )
        return
    }
    if (sourceItem == null) {
        PostStackHost(
            viewModel = viewModel,
            onBack = onBack,
            showPlayer = showPlayer,
            playerFile = playerFile,
            onOpenResult = openResult,
            onClosePlayer = { showPlayer = false; playerFile = null }
        )
        return
    }

    val context = LocalContext.current
    val cacheLifecycle = rememberStackCacheLifecycle(
        viewModel,
        viewModel.stacking,
        controller.state.value.canControl
    )
    LaunchedEffect(cacheLifecycle, controller) {
        controller.state.collect { state ->
            cacheLifecycle.setAuthorized(state.canControl)
        }
    }
    DisposableEffect(cacheLifecycle) {
        onDispose { cacheLifecycle.dispose() }
    }
    var localFile by remember(sourceItem.id) { mutableStateOf<File?>(null) }
    var downloading by remember(sourceItem.id) { mutableStateOf(false) }
    var progressDone by remember(sourceItem.id) { mutableStateOf(0L) }
    var progressTotal by remember(sourceItem.id) { mutableStateOf(0L) }
    var error by remember(sourceItem.id) { mutableStateOf<String?>(null) }
    var retryToken by remember(sourceItem.id) { mutableStateOf(0) }
    var useLocalFile by remember(sourceItem.id) { mutableStateOf(false) }

    if (!isPostStackRecording(sourceItem.name, sourceItem.kind)) {
        PostStackBlocked(
            title = stringResource(R.string.remote_post_stack_type_title),
            body = stringResource(R.string.remote_post_stack_type_body),
            onBack = onBack
        )
        return
    }
    if (useLocalFile) {
        PostStackHost(
            viewModel = viewModel,
            onBack = onBack,
            showPlayer = showPlayer,
            playerFile = playerFile,
            onOpenResult = openResult,
            onClosePlayer = { showPlayer = false; playerFile = null }
        )
        return
    }
    localFile?.let { file ->
        PostStackHost(
            viewModel = viewModel,
            onBack = onBack,
            showPlayer = showPlayer,
            playerFile = playerFile,
            onOpenResult = openResult,
            onClosePlayer = { showPlayer = false; playerFile = null },
            initialSource = file,
            initialKey = sourceItem.id
        )
        return
    }

    LaunchedEffect(controller, sourceItem.id, retryToken) {
        if (localFile != null || downloading) return@LaunchedEffect
        downloading = true
        error = null
        progressDone = 0L
        progressTotal = sourceItem.sizeBytes.coerceAtLeast(0L)
        val directory = File(
            context.cacheDir,
            "post-stack-remote/${sourceItem.id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(48)}-" +
                "${System.nanoTime()}"
        )
        try {
            val file = controller.cacheRemoteFile(
                item = sourceItem,
                directory = directory
            ) { done, total ->
                progressDone = done
                progressTotal = total
            }
            cacheLifecycle.retainDirectory(directory)
            localFile = file
        } catch (failure: CancellationException) {
            runCatching { directory.deleteRecursively() }
            throw failure
        } catch (failure: Throwable) {
            runCatching { directory.deleteRecursively() }
            error = failure.message ?: "download_failed"
        } finally {
            downloading = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ObservatorySubpageHeader(
            title = stringResource(R.string.remote_post_stack_title),
            onBack = onBack
        )
        when {
            error != null -> {
                ObservatoryNotice(
                    title = stringResource(R.string.remote_post_stack_download_failed_title),
                    body = stringResource(R.string.remote_post_stack_download_failed_body),
                    tone = NoticeTone.ERROR,
                    modifier = Modifier.testTag("post-stack-download-error")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ObservatoryPrimaryButton(
                        onClick = { error = null; retryToken += 1 },
                        modifier = Modifier.testTag("post-stack-download-retry")
                    ) { Text(stringResource(R.string.remote_post_stack_refresh)) }
                    ObservatorySecondaryButton(onClick = { useLocalFile = true }) {
                        Text(stringResource(R.string.remote_post_stack_select_local))
                    }
                }
            }
            else -> {
                Text(
                    text = stringResource(R.string.remote_post_stack_preparing_title),
                    style = MaterialTheme.typography.titleSmall
                )
                if (progressTotal > 0L) {
                    val fraction = (progressDone.toDouble() / progressTotal).toFloat().coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Text(
                        text = stringResource(
                            R.string.remote_post_stack_download_progress,
                            formatMiB(progressDone),
                            formatMiB(progressTotal)
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                ObservatorySecondaryButton(onClick = { useLocalFile = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.remote_post_stack_select_local))
                }
            }
        }
    }
}

@Composable
private fun PostStackHost(
    viewModel: CameraViewModel,
    onBack: () -> Unit,
    showPlayer: Boolean,
    playerFile: File?,
    onOpenResult: (File?) -> Unit,
    onClosePlayer: () -> Unit,
    initialSource: File? = null,
    initialKey: String? = null
) {
    // Keep the stacking page composed underneath the result viewer so its draft state and
    // the downloaded task copy stay valid when the user returns from the player.
    Box(Modifier.fillMaxSize()) {
        StackingScreen(
            viewModel = viewModel,
            mode = StackMode.PLANETARY,
            onBack = onBack,
            onCamera = onBack,
            onOpenResult = onOpenResult,
            initialOfflineSource = initialSource,
            initialOfflineSourceKey = initialKey
        )
        if (showPlayer) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                PlayerScreen(
                    recordingsDir = viewModel.getRecordingsDir(),
                    capturesDir = viewModel.getCapturesDir(),
                    initialFile = playerFile,
                    initialCategory = MediaCategory.STACK_RESULTS,
                    excludeFile = viewModel.getActiveRecordingFile(),
                    onBack = onClosePlayer,
                    onFramesEdited = viewModel.stacking::refreshEditedSource,
                    isRecordingFile = { it.absoluteFile == viewModel.getActiveRecordingFile()?.absoluteFile }
                )
            }
        }
    }
}

@Composable
private fun PostStackBlocked(title: String, body: String, onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ObservatorySubpageHeader(
            title = stringResource(R.string.remote_post_stack_title),
            onBack = onBack
        )
        ObservatoryNotice(
            title = title,
            body = body,
            tone = NoticeTone.WARNING,
            modifier = Modifier.testTag("post-stack-type-blocked")
        )
    }
}

internal fun isPostStackRecording(name: String, kind: String? = null): Boolean {
    val extension = name.substringAfterLast('.', "").lowercase()
    if (extension.isNotEmpty()) return extension == "ser" || extension == "pser"
    val normalized = kind?.uppercase(Locale.US).orEmpty()
    return normalized == "SER" || normalized == "PSER"
}

internal fun cachedFileWithin(directory: File, candidate: File): Boolean {
    val root = runCatching { directory.canonicalFile }.getOrElse { directory.absoluteFile }
    val file = runCatching { candidate.canonicalFile }.getOrElse { candidate.absoluteFile }
    return file == root || file.path.startsWith(root.path + File.separator)
}

private fun formatMiB(bytes: Long): String =
    String.format(Locale.US, "%.1f", bytes.coerceAtLeast(0L) / 1048576.0)
