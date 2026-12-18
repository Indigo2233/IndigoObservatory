package com.indigo.mobileobservatory.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.listSaver
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.graphics.BitmapFactory
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.media.LibraryImportViewModel
import com.indigo.mobileobservatory.media.LibraryImportState
import com.indigo.mobileobservatory.media.ExternalMediaImportError
import com.indigo.mobileobservatory.media.StillFitsInspection
import com.indigo.mobileobservatory.media.StillFitsMetadata
import com.indigo.mobileobservatory.media.MediaImageEditSettings
import com.indigo.mobileobservatory.media.MediaImageMemory
import com.indigo.mobileobservatory.media.MediaImageEditing
import com.indigo.mobileobservatory.media.MediaImageExportFormat
import com.indigo.mobileobservatory.media.PreparedMediaImage
import com.indigo.mobileobservatory.media.MediaImageEditViewModel
import com.indigo.mobileobservatory.media.MediaEditRecipe
import com.indigo.mobileobservatory.media.MediaEditRecipeStore
import com.indigo.mobileobservatory.media.MediaLineage
import com.indigo.mobileobservatory.media.MediaRename
import com.indigo.mobileobservatory.media.MediaTrash
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.ui.components.Lp750Credit
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.recording.SERReader
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.remote.RemoteClientController
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteFileEntry
import com.indigo.mobileobservatory.remote.RemoteFileListState
import com.indigo.mobileobservatory.remote.RemoteFileTransfer
import com.indigo.mobileobservatory.remote.RemoteMediaImportException
import androidx.core.content.FileProvider
import android.widget.Toast
import com.indigo.mobileobservatory.stacking.StackBitmap
import com.indigo.mobileobservatory.stacking.StackFitsReader
import com.indigo.mobileobservatory.stacking.StackFitsPreview
import com.indigo.mobileobservatory.util.FitsIntegerPreview
import com.indigo.mobileobservatory.util.FitsIntegerPreviewDecoder
import com.indigo.mobileobservatory.util.FitsHeaderParser
import com.indigo.mobileobservatory.util.FitsDisplayStretch
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import com.indigo.mobileobservatory.util.FileLogger
import com.indigo.mobileobservatory.util.ImageUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import org.json.JSONObject
import kotlin.math.pow

@Composable
private fun RepeatableIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onTap: () -> Unit,
    onRepeat: () -> Unit,
    size: androidx.compose.ui.unit.Dp = 36.dp,
    iconSize: androidx.compose.ui.unit.Dp = 20.dp
) {
    val scope = rememberCoroutineScope()
    var repeatJob by remember { mutableStateOf<Job?>(null) }

    Box(
        modifier = Modifier
            .size(size)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        onTap()
                        repeatJob = scope.launch {
                            delay(300)
                            while (true) {
                                onRepeat()
                                delay(33)
                            }
                        }
                        tryAwaitRelease()
                        repeatJob?.cancel()
                        repeatJob = null
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, description, tint = Color.White, modifier = Modifier.size(iconSize))
    }
}

// Preserve source compatibility for screens that previously imported these UI types.
typealias VideoFileInfo = com.indigo.mobileobservatory.recording.VideoFileInfo
typealias MediaCategory = com.indigo.mobileobservatory.recording.MediaCategory

/** Read-only content URI; the recorder's app-owned file is never exposed as a file:// URI. */
internal fun mediaVideoViewIntent(context: Context, file: File): Intent = Intent(Intent.ACTION_VIEW).apply {
    setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file), "video/mp4")
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (context.findActivity() == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun openMp4(context: Context, file: File) {
    try {
        context.startActivity(mediaVideoViewIntent(context, file))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.media_no_video_player, Toast.LENGTH_LONG).show()
    } catch (_: Exception) {
        Toast.makeText(context, R.string.media_video_open_failed, Toast.LENGTH_LONG).show()
    }
}

private fun firstFitsIn(file: File): File? {
    if (file.isFile) return file
    return file.listFiles()
        ?.filter { it.isFile && (it.extension.equals("fit", true) || it.extension.equals("fits", true)) }
        ?.sortedBy { it.name }
        ?.firstOrNull()
}

private fun remoteScopeFor(category: MediaCategory): String = when (category) {
    MediaCategory.RECENT -> "all"
    MediaCategory.PHOTOS, MediaCategory.JPG -> "captures"
    MediaCategory.VIDEOS -> "recordings"
    MediaCategory.STACK_RESULTS -> "stack"
    MediaCategory.FITS -> "all"
    MediaCategory.SER_PSER, MediaCategory.MP4 -> "recordings"
}

private fun remoteKindMatches(category: MediaCategory, kind: String): Boolean {
    val normalized = kind.uppercase()
    return when (category) {
        MediaCategory.RECENT -> true
        MediaCategory.PHOTOS, MediaCategory.JPG -> normalized in setOf("JPG", "JPEG", "PNG")
        MediaCategory.VIDEOS -> normalized in setOf("SER", "PSER", "MP4")
        MediaCategory.STACK_RESULTS -> normalized in setOf("JPG", "JPEG", "PNG", "FIT", "FITS")
        MediaCategory.FITS -> normalized in setOf("FIT", "FITS")
        MediaCategory.SER_PSER -> normalized in setOf("SER", "PSER")
        MediaCategory.MP4 -> normalized == "MP4"
    }
}

@Composable
fun PlayerScreen(
    recordingsDir: File?,
    capturesDir: File? = null,
    mountCoordinates: MountCoordinates? = null,
    onStackFile: ((File) -> Unit)? = null,
    onSolarScanFile: ((File) -> Unit)? = null,
    initialFile: File? = null,
    initialCategory: MediaCategory = MediaCategory.SER_PSER,
    excludeFile: File? = null,
    onBack: () -> Unit,
    isWorkspace: Boolean = false,
    onCamera: (() -> Unit)? = null,
    onImport: (() -> Unit)? = null,
    onPostStack: (() -> Unit)? = null,
    onPlateSolve: (() -> Unit)? = null,
    /** External file viewing has a platform Back boundary and a separate app-owned Up destination. */
    onNavigateUp: (() -> Unit)? = null,
    onFramesEdited: (File) -> Unit = {},
    isRecordingFile: (File) -> Boolean = { it.absoluteFile == excludeFile?.absoluteFile },
    remoteClient: RemoteClientController? = null,
    onRemotePlateSolve: ((RemoteFileEntry) -> Unit)? = null
) {
    // Orientation belongs to CameraScreen's navigation owner. Mutating it again here,
    // especially during disposal, can request a second Activity configuration change.
    val context = LocalContext.current
    val fileSaver = listSaver<VideoFileInfo?, String>(
        save = { info -> info?.let { listOf(it.file.absolutePath, it.name, it.size.toString(), it.format) } ?: emptyList() },
        restore = { if (it.isEmpty()) null else VideoFileInfo(File(it[0]), it[1], it[2].toLong(), it[3]) })
    var selectedFile by rememberSaveable(stateSaver = fileSaver) { mutableStateOf<VideoFileInfo?>(null) }
    var mediaLeaseRevision by remember { mutableIntStateOf(0) }
    var selectedMediaLease by remember { mutableStateOf<AutoCloseable?>(null) }
    val selection = selectedFile
    val leaseRevision = mediaLeaseRevision
    var selectionOpened by remember(selection) { mutableStateOf(false) }
    var readyLeaseRevision by remember(selection) { mutableStateOf<Int?>(null) }
    var plateSolvePath by rememberSaveable { mutableStateOf<String?>(null) }
    val plateSolveFile = remember(plateSolvePath) { plateSolvePath?.let(::File) }
    var selectedCategory by rememberSaveable(initialCategory) { mutableStateOf(initialCategory) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var frameEditPath by rememberSaveable { mutableStateOf<String?>(null) }
    var showFilePicker by rememberSaveable { mutableStateOf(true) }
    val emptyRemoteState = remember { MutableStateFlow(RemoteClientState()) }
    val emptyRemoteFiles = remember { MutableStateFlow(RemoteFileListState()) }
    val emptyRemoteTrash = remember { MutableStateFlow(RemoteFileListState()) }
    val emptyRemoteTransfers = remember { MutableStateFlow(emptyMap<String, RemoteFileTransfer>()) }
    val remoteState by (remoteClient?.state ?: emptyRemoteState).collectAsStateWithPageLifecycle()
    val remoteActive = remoteState.isRemoteActive
    val remoteFiles by (remoteClient?.fileList ?: emptyRemoteFiles).collectAsStateWithPageLifecycle()
    val remoteTrash by (remoteClient?.trashList ?: emptyRemoteTrash).collectAsStateWithPageLifecycle()
    val remoteTransfers by (remoteClient?.fileTransfers ?: emptyRemoteTransfers)
        .collectAsStateWithPageLifecycle()
    var pendingRemoteEntry by remember { mutableStateOf<RemoteFileEntry?>(null) }
    var selectedRemoteEntry by remember { mutableStateOf<RemoteFileEntry?>(null) }
    val remoteRestoreTrash: (suspend (List<RemoteFileEntry>) -> Int)? = if (remoteActive) {
        { entries ->
            var failures = 0
            for (entry in entries) {
                try {
                    remoteClient?.restoreRemoteFile(entry.id) ?: error("未连接 Host")
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    failures++
                }
            }
            failures
        }
    } else null
    val remoteDeleteTrash: (suspend (List<RemoteFileEntry>) -> Int)? = if (remoteActive) {
        { entries ->
            var failures = 0
            for (entry in entries) {
                try {
                    remoteClient?.deleteRemoteTrashFile(entry.id) ?: error("未连接 Host")
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    failures++
                }
            }
            failures
        }
    } else null
    com.indigo.mobileobservatory.ui.components.ReportObservatoryImmersion(selectedFile != null && !showFilePicker)
    var refreshTrigger by remember { mutableIntStateOf(0) }
    val importer: LibraryImportViewModel = androidx.lifecycle.viewmodel.compose.viewModel(key = "library-import")
    val importState by importer.state.collectAsStateWithPageLifecycle()
    var lastImportCompletion by rememberSaveable { mutableStateOf<String?>(null) }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importer.importFile(uri)
    }
    var remoteImporting by remember { mutableStateOf(false) }
    var remoteImportError by remember { mutableStateOf<ExternalMediaImportError?>(null) }
    var remoteImportRevision by remember { mutableLongStateOf(0L) }
    var remoteImportJob by remember { mutableStateOf<Job?>(null) }
    val remoteImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && remoteActive) {
            remoteImporting = true
            remoteImportError = null
            remoteImportJob = scope.launch {
                val result = remoteClient?.importMedia(context, uri)
                    ?: Result.failure(IllegalStateException("未连接 Host"))
                remoteImporting = false
                remoteImportJob = null
                result.onSuccess {
                    remoteImportRevision++
                    selectedCategory = MediaCategory.RECENT
                    refreshTrigger++
                    if (showFilePicker && selectedFile == null) listState.scrollToItem(0)
                }.onFailure { failure ->
                    remoteImportError = (failure as? RemoteMediaImportException)?.reason
                        ?: ExternalMediaImportError.COPY_FAILED
                }
            }
        }
    }
    LaunchedEffect(remoteActive) {
        if (!remoteActive) {
            remoteImportJob?.cancel()
            remoteImportJob = null
            remoteImporting = false
        }
    }
    LaunchedEffect(importState.completionId) {
        if (isWorkspace && importState.completionId != null && importState.completionId != lastImportCompletion) {
            lastImportCompletion = importState.completionId
            selectedCategory = MediaCategory.RECENT
            refreshTrigger++
            if (showFilePicker && selectedFile == null) listState.scrollToItem(0)
        }
    }
    var directFileUnavailable by remember { mutableStateOf(false) }
    LaunchedEffect(selection, leaseRevision) {
        val file = selection?.file ?: return@LaunchedEffect
        var lease: AutoCloseable? = null
        try {
            val jobContext = currentCoroutineContext()
            try {
                runInterruptible(Dispatchers.IO) {
                    lease = MediaUsageRegistry.acquireInterruptibly(file) { jobContext.ensureActive() }
                }
            } catch (_: IllegalArgumentException) {
                // The original path may have been removed while the request was waiting.
            }
            if (selectedFile != selection || mediaLeaseRevision != leaseRevision) return@LaunchedEffect
            if (lease == null) {
                selectedFile = null
                showFilePicker = true
                directFileUnavailable = true
                refreshTrigger++
                return@LaunchedEffect
            }
            selectedMediaLease = lease
            readyLeaseRevision = leaseRevision
            selectionOpened = true
            awaitCancellation()
        } finally {
            lease?.close()
            if (selectedMediaLease === lease) selectedMediaLease = null
        }
    }
    var initialFileLoaded by rememberSaveable(initialFile?.absolutePath) { mutableStateOf(false) }
    LaunchedEffect(initialFile) {
        if (initialFileLoaded) return@LaunchedEffect
        initialFileLoaded = true
        initialFile?.let { file ->
            val info = withContext(Dispatchers.IO) {
                if (file.absolutePath == excludeFile?.absolutePath) null else MediaLibrary.describe(file)
            }
            selectedFile = info
            showFilePicker = info == null
            directFileUnavailable = info == null
        }
    }

    val leaveFile: () -> Unit = {
        selectedRemoteEntry = null
        if (initialFile != null) onBack() else { selectedFile = null; showFilePicker = true }
    }
    val navigateBack: () -> Unit = {
        when {
            plateSolveFile != null -> plateSolvePath = null
            selectedFile != null -> leaveFile()
            else -> onBack()
        }
    }
    BackHandler(enabled = !isWorkspace || selectedFile != null || plateSolveFile != null) { navigateBack() }
    plateSolveFile?.let { file ->
        PlateSolveScreen(
            initialFile = file,
            mountCoordinates = mountCoordinates,
            recordingsDir = recordingsDir,
            capturesDir = capturesDir,
            excludeFile = excludeFile,
            onBack = { plateSolvePath = null }
        )
        return
    }
    
    val trashDir = recordingsDir?.resolve(".trash")
    var listing by remember(recordingsDir, capturesDir) { mutableStateOf<Pair<MediaCategory, List<VideoFileInfo>>?>(null) }
    LaunchedEffect(remoteActive, recordingsDir, capturesDir, selectedCategory, refreshTrigger, excludeFile) {
        if (remoteActive) return@LaunchedEffect
        val category = selectedCategory
        val files = withContext(Dispatchers.IO) { MediaLibrary.browse(recordingsDir, capturesDir, category, excludeFile) }
        listing = category to files
    }
    LaunchedEffect(remoteActive, selectedCategory, refreshTrigger) {
        if (remoteActive) {
            remoteClient?.refreshFileList(
                fileScope = remoteScopeFor(selectedCategory),
                query = "",
                offset = 0,
                limit = 200
            )
        }
    }
    val remotePlaceholderRoot = remember { File("indigo-remote") }
    val remoteInfos = remember(remoteActive, remoteFiles.files, selectedCategory) {
        if (!remoteActive) emptyList()
        else remoteFiles.files
            .filter { remoteKindMatches(selectedCategory, it.kind) }
            .map { entry ->
                VideoFileInfo(
                    file = File(remotePlaceholderRoot, entry.id),
                    name = entry.name,
                    size = entry.size,
                    format = entry.kind.uppercase(),
                    modifiedMs = entry.modifiedMs
                )
            }
    }
    val remoteEntriesByPath = remember(remoteActive, remoteFiles.files) {
        remoteFiles.files.associateBy { File(remotePlaceholderRoot, it.id).absolutePath }
    }
    val currentFiles = if (remoteActive) {
        if (remoteFiles.loading && !remoteFiles.loaded) null else remoteInfos
    } else {
        listing?.takeIf { it.first == selectedCategory }?.second
    }
    val currentLoading = if (remoteActive) {
        remoteFiles.loading && !remoteFiles.loaded
    } else {
        currentFiles == null
    }
    val currentExclude by rememberUpdatedState(excludeFile)
    var deletingFile by remember { mutableStateOf(false) }
    fun refreshLibrary(removed: Set<File> = emptySet()) {
        if (removed.isNotEmpty()) listing = listing?.let { (category, files) ->
            category to files.filterNot { it.file in removed }
        }
        refreshTrigger++
    }
    frameEditPath?.let { path ->
        val file = remember(path) { File(path) }
        var editorLeaseHeld by remember(path) { mutableStateOf(false) }
        DisposableEffect(path) {
            val lease = runCatching {
                MediaUsageRegistry.acquire(file, waitForExclusive = false)
            }.getOrNull()
            if (lease == null) {
                Toast.makeText(context, R.string.media_frame_edit_unavailable, Toast.LENGTH_LONG).show()
                frameEditPath = null
            } else {
                editorLeaseHeld = true
            }
            onDispose { lease?.close() }
        }
        if (editorLeaseHeld) {
            MediaFrameEditor(file, trashDir, isRecordingFile, onDismiss = { frameEditPath = null }, onEdited = { failed ->
                frameEditPath = null
                refreshLibrary()
                onFramesEdited(file)
                if (failed > 0) Toast.makeText(context, context.getString(R.string.media_trash_partial, failed), Toast.LENGTH_LONG).show()
            })
        }
    }

    if (showFilePicker && selectedFile == null) {
        pendingRemoteEntry?.let { entry ->
            val transfer = remoteTransfers[entry.id]
            val downloaded = transfer?.downloadedBytes ?: 0L
            val total = transfer?.totalBytes?.takeIf { it > 0L } ?: entry.size
            Dialog(onDismissRequest = {}) {
                Surface(shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            stringResource(R.string.remote_file_downloading, entry.name),
                            style = MaterialTheme.typography.titleMedium
                        )
                        if (total > 0L) {
                            LinearProgressIndicator(
                                progress = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f),
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        Text(
                            "${ImageUtils.formatFileSize(downloaded)} / ${ImageUtils.formatFileSize(total)}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
        MediaFileBrowser(
            recordingsDir = recordingsDir,
            capturesDir = capturesDir,
            trashDir = if (remoteActive) null else trashDir,
            listState = listState,
            files = currentFiles?.filterNot { it.file == excludeFile }.orEmpty(),
            loading = currentLoading,
            initialCategory = initialCategory,
            onSelect = { info ->
                if (remoteActive) {
                    val entry = remoteEntriesByPath[info.file.absolutePath]
                    if (entry != null) {
                        pendingRemoteEntry = entry
                        scope.launch {
                            val result = remoteClient?.downloadFile(entry)
                            pendingRemoteEntry = null
                            result?.onSuccess { downloaded ->
                                if (entry.kind.equals("MP4", ignoreCase = true)) {
                                    openMp4(context, downloaded)
                                } else {
                                    selectedRemoteEntry = entry
                                    selectedFile = VideoFileInfo(
                                        file = downloaded,
                                        name = entry.name,
                                        size = downloaded.length(),
                                        format = entry.kind.uppercase(),
                                        modifiedMs = entry.modifiedMs
                                    )
                                    showFilePicker = false
                                    directFileUnavailable = false
                                }
                            }?.onFailure { failure ->
                                Toast.makeText(
                                    context,
                                    failure.message ?: context.getString(R.string.remote_file_download_failed),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                } else {
                    selectedFile = info
                    showFilePicker = false
                    directFileUnavailable = false
                }
            },
            onBack = onNavigateUp ?: onBack,
            onStackFile = onStackFile,
            onSolarScanFile = onSolarScanFile,
            onReviewFrames = { frameEditPath = it.absolutePath },
            selectedCategory = selectedCategory,
            excludeFile = if (remoteActive) null else excludeFile,
            fileUnavailable = directFileUnavailable || (remoteActive && remoteFiles.error != null),
            onCategoryChange = { cat ->
                if (cat != selectedCategory) {
                    selectedCategory = cat
                    scope.launch { listState.scrollToItem(0) }
                }
            },
            isWorkspace = isWorkspace, onCamera = onCamera,
            onImport = if (remoteActive) {
                if (remoteState.isController && "files.import" in remoteState.capabilities) {
                    { remoteImportPicker.launch(arrayOf("*/*")) }
                } else null
            } else onImport ?: if (isWorkspace) ({ importPicker.launch(arrayOf("*/*")) }) else null,
            onPostStack = if (remoteActive) null else onPostStack,
            onPlateSolve = if (remoteActive) {
                if ("plate.solve" in remoteState.capabilities) onPlateSolve else null
            } else onPlateSolve,
            importState = if (remoteActive) {
                LibraryImportState(
                    busy = remoteImporting,
                    revision = remoteImportRevision,
                    error = remoteImportError
                )
            } else if (isWorkspace) importState else null,
            onCancelImport = if (remoteActive) {
                { remoteImportJob?.cancel(); remoteImportJob = null; remoteImporting = false }
            } else importer::cancel,
            onRemoteDelete = if (remoteActive) {
                { targets ->
                    val client = remoteClient
                    if (client == null) false else {
                        var failed = 0
                        for (info in targets) {
                            val entry = remoteEntriesByPath[info.file.absolutePath]
                            if (entry == null) {
                                failed++
                                continue
                            }
                            val deleted = try {
                                client.deleteRemoteFile(entry.id)
                                true
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                false
                            }
                            if (!deleted) failed++
                        }
                        failed == 0
                    }
                }
            } else null,
            remoteMode = remoteActive,
            remoteTrash = if (remoteActive) remoteTrash else null,
            onRefreshRemoteTrash = if (remoteActive) {
                { remoteClient?.refreshTrashList() }
            } else null,
            onRemoteRestoreTrash = remoteRestoreTrash,
            onRemoteDeleteTrash = remoteDeleteTrash,
            onRefresh = ::refreshLibrary
        )
    } else {
        val info = selectedFile
        if (info != null) {
            if (!selectionOpened) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                return
            }
            if (info.format == "FITS" && info.file.isDirectory) {
                FitsSequencePreviewScreen(info.file, refreshTrigger, onNavigateUp ?: leaveFile,
                    onStackFile?.let { stack -> { stack(info.file) } },
                    if (trashDir != null) ({ frameEditPath = info.file.absolutePath }) else null)
                return
            }
            key(info.file.absolutePath) {
            PlaybackView(
                fileInfo = info,
                capturesDir = capturesDir,
                recordingsDir = recordingsDir,
                excludeFile = excludeFile,
                onBack = leaveFile,
                onNavigateUp = onNavigateUp,
                waitingForMediaLease = readyLeaseRevision != leaseRevision || selectedMediaLease == null,
                deletingFile = deletingFile,
                onImageExported = { refreshTrigger++ },
                onViewExported = { file ->
                    MediaLibrary.describe(file)?.let { selectedFile = it; showFilePicker = false }
                },
                onSolve = {
                    val entry = selectedRemoteEntry
                    if (remoteActive && entry != null && onRemotePlateSolve != null &&
                        "plate.solve" in remoteState.capabilities
                    ) {
                        onRemotePlateSolve(entry)
                    } else {
                        plateSolvePath = (firstFitsIn(info.file) ?: info.file).absolutePath
                    }
                },
                onStackFile = onStackFile?.let { launch -> { file: File ->
                    launch(file)
                } },
                onSolarScanFile = onSolarScanFile?.let { launch -> { file: File ->
                    launch(file)
                } },
                onDelete = {
                    if (remoteActive) {
                        val entry = selectedRemoteEntry
                        if (entry != null && !deletingFile) {
                            deletingFile = true
                            scope.launch {
                                val result = runCatching {
                                    remoteClient?.deleteRemoteFile(entry.id)
                                        ?: error("未连接 Host")
                                }
                                deletingFile = false
                                if (result.isSuccess) {
                                    remoteClient?.refreshFileList(
                                        remoteScopeFor(selectedCategory), "", 0, 200
                                    )
                                    if (selectedFile == info) leaveFile()
                                } else {
                                    Toast.makeText(
                                        context,
                                        result.exceptionOrNull()?.message
                                            ?: context.getString(R.string.remote_file_manage_on_host),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    } else {
                        if (deletingFile) return@PlaybackView
                        deletingFile = true
                        selectedMediaLease?.close()
                        selectedMediaLease = null
                        scope.launch {
                            val moved = withContext(Dispatchers.IO) {
                                trashDir != null && info.file != currentExclude && MediaTrash.move(info.file, trashDir)
                            }
                            deletingFile = false
                            if (moved) {
                                refreshLibrary(setOf(info.file))
                                if (selectedFile == info) leaveFile()
                            } else {
                                if (selectedFile == info) mediaLeaseRevision++
                                Toast.makeText(context, R.string.media_trash_failed, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                },
                onRename = { renamed ->
                    if (!remoteActive) {
                        refreshTrigger++
                        selectedFile = MediaLibrary.describe(renamed)
                    }
                },
                remoteRename = if (remoteActive) {
                    selectedRemoteEntry?.let { entry ->
                        { requestedStem ->
                            val renamed = remoteClient?.renameRemoteFile(entry.id, requestedStem)
                                ?: error("未连接 Host")
                            selectedRemoteEntry = entry.copy(id = renamed.id, name = renamed.name)
                            selectedFile = info.copy(name = renamed.name)
                            remoteClient?.refreshFileList(
                                remoteScopeFor(selectedCategory), "", 0, 200
                            )
                        }
                    }
                } else null,
                onReleaseRenameLease = {
                    selectedMediaLease?.close()
                    selectedMediaLease = null
                },
                onReacquireRenameLease = {
                    if (selectedFile == info) mediaLeaseRevision++
                }
            )
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun MediaLeaseProgressDialog(deletingFile: Boolean, onBack: () -> Unit) {
    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(
            dismissOnBackPress = !deletingFile,
            dismissOnClickOutside = false
        )
    ) {
        CircularProgressIndicator()
    }
}

@Composable
private fun PlaybackView(
    fileInfo: VideoFileInfo,
    capturesDir: File?,
    recordingsDir: File?,
    excludeFile: File?,
    onBack: () -> Unit,
    waitingForMediaLease: Boolean,
    deletingFile: Boolean,
    onSolve: () -> Unit = {},
    onStackFile: ((File) -> Unit)? = null,
    onSolarScanFile: ((File) -> Unit)? = null,
    onDelete: () -> Unit = {},
    onRename: (File) -> Unit = {},
    remoteRename: (suspend (String) -> Unit)? = null,
    onReleaseRenameLease: () -> Unit = {},
    onReacquireRenameLease: () -> Unit = {},
    onNavigateUp: (() -> Unit)? = null,
    onImageExported: () -> Unit = {},
    onViewExported: (File) -> Unit = {}
) {
    val isImage = fileInfo.format.equals("JPG", true) ||
                  fileInfo.format.equals("JPEG", true) ||
                  fileInfo.format.equals("PNG", true) ||
                  fileInfo.format.equals("FIT", true) ||
                  fileInfo.format.equals("FITS", true)

    if (isImage) {
        ImageViewScreen(
            fileInfo = fileInfo,
            capturesDir = capturesDir,
            recordingsDir = recordingsDir,
            excludeFile = excludeFile,
            onBack = onNavigateUp ?: onBack,
            onSolve = onSolve,
            onDelete = onDelete,
            waitingForMediaLease = waitingForMediaLease,
            deletingFile = deletingFile,
            onRename = onRename,
            remoteRename = remoteRename,
            onReleaseRenameLease = onReleaseRenameLease,
            onReacquireRenameLease = onReacquireRenameLease,
            externalUp = onNavigateUp != null,
            onExported = onImageExported,
            onViewExported = onViewExported
        )
        return
    }

    val reader = remember { SERReader(fileInfo.file) }
    var isOpened by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var currentFrame by rememberSaveable { mutableIntStateOf(0) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    val scope = rememberCoroutineScope()
    var playJob by remember { mutableStateOf<Job?>(null) }
    var seekJob by remember { mutableStateOf<Job?>(null) }
    var openJob by remember { mutableStateOf<Job?>(null) }
    var readerClosed by remember { mutableStateOf(false) }
    var navigationJob by remember { mutableStateOf<Job?>(null) }
    var navigationPending by remember { mutableStateOf(false) }

    var totalFrames by remember { mutableIntStateOf(0) }

    var pendingAutoPlay by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        openJob = scope.launch(Dispatchers.IO) {
            try {
                val opened = reader.open()
                withContext(Dispatchers.Main) { if (!readerClosed) isOpened = opened }
                if (opened && isActive && !readerClosed) {
                    withContext(Dispatchers.Main) {
                        totalFrames = reader.header?.frameCount ?: 0
                    }
                    val bmp = reader.readPreviewBitmap(currentFrame.coerceIn(0, (totalFrames - 1).coerceAtLeast(0))) { ensureActive() }
                    if (bmp != null) {
                        withContext(Dispatchers.Main) {
                            if (!readerClosed) bitmap = bmp
                        }
                    }
                }
            } finally {
                if (!isActive || readerClosed) reader.close()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            readerClosed = true
            playJob?.cancel()
            seekJob?.cancel()
            openJob?.cancel()
            navigationJob?.cancel()
            reader.close()
        }
    }

    fun closeThen(action: () -> Unit) {
        if (readerClosed) return
        readerClosed = true
        navigationJob?.cancel()
        isPlaying = false
        pendingAutoPlay = false
        val pending = listOfNotNull(openJob, playJob, seekJob)
        pending.forEach { it.cancel() }
        scope.launch {
            pending.joinAll()
            withContext(Dispatchers.IO) { reader.close() }
            action()
        }
    }

    BackHandler { closeThen(onBack) }
    if (waitingForMediaLease || deletingFile) {
        MediaLeaseProgressDialog(deletingFile) { closeThen(onBack) }
    }

    fun pauseThen(action: () -> Unit) {
        if (readerClosed || navigationPending) return
        navigationPending = true
        isPlaying = false
        pendingAutoPlay = false
        val pending = listOfNotNull(playJob, seekJob)
        pending.forEach { it.cancel() }
        navigationJob = scope.launch {
            try {
                pending.joinAll()
                // A covered player stays composed. Retain its reader and current frame
                // so returning from processing restores a paused, usable player.
                if (!readerClosed) action()
            } finally {
                navigationPending = false
            }
        }
    }

    fun seekTo(frame: Int) {
        if (readerClosed || totalFrames <= 0) return
        val f = frame.coerceIn(0, (totalFrames - 1).coerceAtLeast(0))
        currentFrame = f
        seekJob?.cancel()
        seekJob = scope.launch(Dispatchers.IO) {
            if (readerClosed) return@launch
            try {
                val bmp = reader.readPreviewBitmap(f) { ensureActive() } ?: return@launch
                if (readerClosed || !isActive) return@launch
                withContext(Dispatchers.Main) {
                    if (!readerClosed) bitmap = bmp
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
            } catch (_: Exception) {
            }
        }
    }

    fun togglePlay() {
        if (readerClosed || totalFrames <= 1) return
        if (isPlaying) {
            isPlaying = false
            playJob?.cancel()
        } else {
            if (currentFrame >= totalFrames - 1) {
                currentFrame = 0
            }
            isPlaying = true
            playJob = scope.launch(Dispatchers.Default) {
                val ts = reader.frameTimestamps
                val maxDisplayFps = 30
                val minDisplayIntervalMs = 1000L / maxDisplayFps
                val playStart = System.currentTimeMillis()
                val startFrame = currentFrame
                val startTick = if (ts != null && startFrame < ts.size) ts[startFrame] else 0L

                try {
                    while (isActive && isPlaying && !readerClosed && currentFrame < totalFrames - 1) {
                        val wallElapsed = System.currentTimeMillis() - playStart

                        val nextFrame: Int
                        if (ts != null && startTick > 0 && ts.size == totalFrames) {
                            val wallTicks = wallElapsed * 10_000L
                            val targetTick = startTick + wallTicks
                            var f = currentFrame + 1
                            while (f < totalFrames - 1 && f < ts.size && ts[f] < targetTick) {
                                f++
                            }
                            if (f < ts.size && ts[f] > targetTick && f > currentFrame + 1) {
                                f--
                            }
                            nextFrame = f.coerceAtMost(totalFrames - 1)
                        } else {
                            nextFrame = currentFrame + 1
                        }

                        if (nextFrame <= currentFrame || nextFrame >= totalFrames) {
                            delay(minDisplayIntervalMs)
                            continue
                        }

                        val renderStart = System.currentTimeMillis()
                        val bmp = withContext(Dispatchers.IO) {
                            if (readerClosed) null else reader.readPreviewBitmap(nextFrame) { ensureActive() }
                        }
                        if (bmp != null && !readerClosed) {
                            withContext(Dispatchers.Main) {
                                if (!readerClosed) {
                                    currentFrame = nextFrame
                                    bitmap = bmp
                                }
                            }
                        }
                        val renderTime = System.currentTimeMillis() - renderStart
                        val sleepMs = (minDisplayIntervalMs - renderTime).coerceAtLeast(1)
                        delay(sleepMs)
                    }
                } catch (_: Exception) {}
                withContext(Dispatchers.Main) {
                    isPlaying = false
                }
            }
        }
    }

    val pageVisible = rememberPageForeground()
    LaunchedEffect(pageVisible) {
        if (!pageVisible) { isPlaying = false; pendingAutoPlay = false; playJob?.cancel() }
    }
    LaunchedEffect(isOpened, pendingAutoPlay, pageVisible) {
        if (pageVisible && isOpened && pendingAutoPlay && totalFrames > 1) {
            pendingAutoPlay = false
            togglePlay()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xCC000000))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                closeThen(onNavigateUp ?: onBack)
            }) {
                Icon(Icons.Default.ArrowBack, stringResource(if (onNavigateUp != null) R.string.external_media_up else R.string.back), tint = Color.White)
            }
            Text(
                fileInfo.name,
                color = Color.White,
                fontSize = 13.sp,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            if (onStackFile != null && (fileInfo.format.equals("SER", true) || fileInfo.format.equals("PSER", true))) {
                IconButton(onClick = { pauseThen { onStackFile(fileInfo.file) } }, enabled = !readerClosed && !navigationPending) {
                    Icon(Icons.Default.Layers, stringResource(R.string.stack_planetary), tint = Color.White)
                }
            }
            if (onSolarScanFile != null && fileInfo.format.equals("SER", true)) {
                IconButton(
                    onClick = { pauseThen { onSolarScanFile(fileInfo.file) } },
                    enabled = !readerClosed && !navigationPending
                ) {
                    Icon(
                        Icons.Default.WbSunny,
                        stringResource(R.string.solar_scan_reconstruct),
                        tint = Color.White
                    )
                }
            }
            IconButton(onClick = {
                closeThen(onDelete)
            }) {
                Icon(Icons.Default.Delete, stringResource(R.string.delete), tint = Color(0xFFFF6B6B))
            }
        }
        if (isOpened && !readerClosed) {
            val h = reader.header
            val recFps = reader.recordedFps
            val fpsStr = if (recFps > 0) " %.0ffps".format(recFps) else ""
            Text(
                "${h?.width}x${h?.height} ${h?.pixelDepth}bit ${h?.frameCount}f$fpsStr" +
                    if (h?.isPSER == true) " PSER" else " SER",
                color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp,
                fontFamily = FontFamily.Monospace, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val bmp = bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = stringResource(R.string.frame_desc, currentFrame),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (!isOpened) {
                Text(stringResource(R.string.failed_to_open_file), color = Color.Red, fontSize = 14.sp)
            } else {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(32.dp))
            }
        }

        if (isOpened && totalFrames > 0) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xCC000000))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Slider(
                    value = currentFrame.toFloat(),
                    onValueChange = { seekTo(it.toInt()) },
                    onValueChangeFinished = {},
                    valueRange = 0f..(totalFrames - 1).toFloat().coerceAtLeast(0f),
                    modifier = Modifier.fillMaxWidth().height(24.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                    )
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RepeatableIconButton(
                            icon = Icons.Default.FastRewind,
                            description = stringResource(R.string.rewind),
                            onTap = { seekTo(currentFrame - 20) },
                            onRepeat = { seekTo(currentFrame - 20) },
                            size = 36.dp,
                            iconSize = 20.dp
                        )
                        RepeatableIconButton(
                            icon = Icons.Default.SkipPrevious,
                            description = stringResource(R.string.prev_frame),
                            onTap = { seekTo(currentFrame - 1) },
                            onRepeat = { seekTo(currentFrame - 1) },
                            size = 36.dp,
                            iconSize = 20.dp
                        )
                        IconButton(
                            onClick = { togglePlay() },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                if (isPlaying) stringResource(R.string.pause) else stringResource(R.string.play),
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        RepeatableIconButton(
                            icon = Icons.Default.SkipNext,
                            description = stringResource(R.string.next_frame),
                            onTap = { seekTo(currentFrame + 1) },
                            onRepeat = { seekTo(currentFrame + 1) },
                            size = 36.dp,
                            iconSize = 20.dp
                        )
                        RepeatableIconButton(
                            icon = Icons.Default.FastForward,
                            description = stringResource(R.string.forward),
                            onTap = { seekTo(currentFrame + 20) },
                            onRepeat = { seekTo(currentFrame + 20) },
                            size = 36.dp,
                            iconSize = 20.dp
                        )
                    }

                    Text(
                        stringResource(R.string.frame_counter, currentFrame + 1, totalFrames),
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageViewScreen(
    fileInfo: VideoFileInfo,
    capturesDir: File?,
    recordingsDir: File?,
    excludeFile: File?,
    onBack: () -> Unit,
    onSolve: () -> Unit,
    onDelete: () -> Unit,
    waitingForMediaLease: Boolean,
    deletingFile: Boolean,
    onRename: (File) -> Unit = {},
    remoteRename: (suspend (String) -> Unit)? = null,
    onReleaseRenameLease: () -> Unit = {},
    onReacquireRenameLease: () -> Unit = {},
    externalUp: Boolean = false,
    onExported: () -> Unit = {},
    onViewExported: (File) -> Unit = {}
) {
    var sourceBitmap by remember(fileInfo) { mutableStateOf<Bitmap?>(null) }
    var bitmap by remember(fileInfo) { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var fitsInfo by remember(fileInfo) { mutableStateOf("") }
    var resultMetadata by remember(fileInfo) { mutableStateOf("") }
    var showMetadata by remember(fileInfo) { mutableStateOf(false) }
    var fitsInspection by remember(fileInfo) { mutableStateOf<StillFitsInspection?>(null) }
    var showFitsHeader by remember(fileInfo) { mutableStateOf(false) }
    var showLp750Help by remember(fileInfo) { mutableStateOf(false) }
    var indexedMedia by remember(fileInfo, recordingsDir, capturesDir) { mutableStateOf(emptyList<VideoFileInfo>()) }
    var fileToRename by remember { mutableStateOf<File?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf<String?>(null) }
    var fitsCache by remember(fileInfo) { mutableStateOf<FitsViewCache?>(null) }
    var colorSource by remember(fileInfo) { mutableStateOf(true) }
    var editing by rememberSaveable(fileInfo.file.absolutePath) { mutableStateOf(false) }
    var editPreviewActive by rememberSaveable(fileInfo.file.absolutePath) { mutableStateOf(false) }
    val editor: MediaImageEditViewModel = androidx.lifecycle.viewmodel.compose.viewModel(key = "image-edit:${fileInfo.file.absolutePath}")
    val exportState by editor.state.collectAsStateWithPageLifecycle()
    val exporting = exportState.running
    var exportMessage by remember { mutableStateOf<String?>(null) }
    var preparedImage by remember(fileInfo) { mutableStateOf<PreparedMediaImage?>(null) }
    var preparing by remember { mutableStateOf(false) }
    var prepareRetry by remember { mutableIntStateOf(0) }
    val savedFile = exportState.result
    var showDiscard by remember { mutableStateOf(false) }
    var discardAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val history by editor.history.collectAsStateWithPageLifecycle()
    val editSettings = history.current
    val savedSettings by editor.checkpoint.collectAsStateWithPageLifecycle()
    val dirty = editSettings != savedSettings
    val context = LocalContext.current
    val shareFitsHdr = rememberMediaShareLauncher {
        Toast.makeText(context, R.string.media_share_failed, Toast.LENGTH_LONG).show()
    }
    val recipeStore = remember(context) { MediaEditRecipeStore(File(context.filesDir, "image-recipes")) }
    var recipeSaving by remember { mutableStateOf(false) }
    var linearSource by remember(fileInfo) { mutableStateOf<File?>(null) }
    var beforeBitmap by remember(fileInfo) { mutableStateOf<Bitmap?>(null) }
    val inspectionNavigation = remember(fileInfo) { MediaInspectionNavigation() }
    val nativePreview = remember(fileInfo) { MediaNativePreview() }
    val scope = rememberCoroutineScope()
    val unknownError = stringResource(R.string.unknown_error)
    val editorMaximumHeight = minOf(340.dp, (LocalConfiguration.current.screenHeightDp * .45f).dp)

    fun leaveImage(action: () -> Unit) {
        if (dirty || exporting) { discardAction = action; showDiscard = true } else action()
    }
    fun navigateImageBack() {
        if (inspectionNavigation.onBack()) return
        if (editing && !exporting) editing = false else leaveImage(onBack)
    }
    BackHandler(enabled = editing || dirty || exporting) { navigateImageBack() }
    val showLeaseProgress = !showDiscard && !renaming && (waitingForMediaLease || deletingFile)

    if (showDiscard) {
        AlertDialog(
            onDismissRequest = { showDiscard = false; discardAction = null },
            title = { Text(stringResource(if (exporting) R.string.media_edit_cancel_save_title else R.string.media_edit_discard_title)) },
            text = { Text(stringResource(if (exporting) R.string.media_edit_cancel_save_hint else R.string.media_edit_discard_hint)) },
            confirmButton = { Column {
                if (!exporting && preparedImage != null) TextButton(enabled = !recipeSaving, onClick = {
                    val prepared = preparedImage ?: return@TextButton
                    val settings = editSettings
                    recipeSaving = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { recipeStore.save(prepared, settings) }
                            editor.markSaved(settings)
                            showDiscard = false
                            val action = discardAction; discardAction = null; action?.invoke()
                        } catch (cancelled: CancellationException) { throw cancelled
                        } catch (_: Exception) {
                            exportMessage = context.getString(R.string.media_recipe_save_failed)
                            showDiscard = false; editing = true
                        } finally { recipeSaving = false }
                    }
                }) { Text(stringResource(R.string.media_recipe_save_leave)) }
                TextButton(enabled = !recipeSaving, onClick = {
                    showDiscard = false
                    val action = discardAction; discardAction = null
                    scope.launch { editor.cancelAndJoin(); editor.resetHistory(savedSettings); action?.invoke() }
                }) { Text(stringResource(R.string.media_edit_discard)) }
            } },
            dismissButton = { TextButton(onClick = { showDiscard = false; discardAction = null; editing = true }) {
                Text(stringResource(R.string.media_edit_continue))
            } }
        )
    }

    if (showMetadata) {
        AlertDialog(
            onDismissRequest = { showMetadata = false },
            title = { Text(stringResource(R.string.section_info)) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer { Text(resultMetadata, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = { showMetadata = false }) { Text(stringResource(R.string.close)) } }
        )
    }

    if (showFitsHeader && fitsInspection != null) {
        val inspection = fitsInspection!!
        val cards = inspection.cards
        AlertDialog(
            onDismissRequest = { showFitsHeader = false },
            title = { Text(stringResource(R.string.fits_header_title)) },
            text = {
                Column(
                    Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val instrument = listOfNotNull(
                                cards["INSTRUME"]?.takeIf { it.isNotBlank() },
                                cards["CAMFW"]?.takeIf { it.isNotBlank() }?.let { "($it)" }
                            ).joinToString(" ")
                            if (instrument.isNotBlank()) {
                                Text("${stringResource(R.string.fits_check_camera)}: $instrument", style = MaterialTheme.typography.bodySmall)
                            }
                            val expVal = cards["EXPTIME"] ?: cards["EXPOSURE"]
                            if (!expVal.isNullOrBlank()) {
                                val exifExp = cards["EXIFEXP"]?.takeIf { it.isNotBlank() }?.let { " | EXIF $it" }.orEmpty()
                                val reqExp = cards["REQEXP"]?.takeIf { it.isNotBlank() && it != expVal }?.let { " (req ${it}s)" }.orEmpty()
                                Text("${stringResource(R.string.fits_check_exposure)}: ${expVal}s$exifExp$reqExp", style = MaterialTheme.typography.bodySmall)
                            }
                            val isoOrGain = cards["ISOSPEED"]?.takeIf { it.isNotBlank() }?.let { "ISO $it" }
                                ?: cards["GAIN"]?.takeIf { it.isNotBlank() }?.let { "Gain $it" }
                            if (isoOrGain != null) {
                                Text("${stringResource(R.string.fits_check_iso_gain)}: $isoOrGain", style = MaterialTheme.typography.bodySmall)
                            }
                            val w = cards["NAXIS1"]; val h = cards["NAXIS2"]; val bp = cards["BITPIX"]
                            if (!w.isNullOrBlank() && !h.isNullOrBlank()) {
                                val planes = if ((cards["NAXIS3"]?.toIntOrNull() ?: 1) == 3) "RGB" else "Mono"
                                Text("${stringResource(R.string.fits_check_geometry)}: ${w}×${h} · BITPIX=${bp ?: "?"} · $planes", style = MaterialTheme.typography.bodySmall)
                            }
                            if (cards["DATAMEAN"] != null) {
                                Text(
                                    "${stringResource(R.string.fits_check_pixels)}: MIN=${cards["DATAMIN"] ?: "?"} · MAX=${cards["DATAMAX"] ?: "?"} · MEAN=${cards["DATAMEAN"]} · SAT=${cards["SATPCT"] ?: "0"}%",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            inspection.fitsHeaderFile?.let { hdr ->
                                Text("${stringResource(R.string.fits_check_header_file)}: ${hdr.name}", style = MaterialTheme.typography.bodySmall)
                            }
                            cards["RAWFILE"]?.takeIf { it.isNotBlank() }?.let { raw ->
                                Text("${stringResource(R.string.fits_check_raw_file)}: $raw", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    SelectionContainer {
                        Text(
                            inspection.headerText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        )
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("FITS Header", inspection.headerText))
                        Toast.makeText(context, R.string.fits_header_copied, Toast.LENGTH_SHORT).show()
                    }) {
                        Text(stringResource(R.string.fits_header_copy))
                    }
                    TextButton(onClick = {
                        scope.launch {
                            val hdr = withContext(Dispatchers.IO) {
                                inspection.fitsHeaderFile?.takeIf { it.isFile } ?: run {
                                    val tmp = File(context.cacheDir, "${fileInfo.file.name}.fits.hdr")
                                    tmp.writeBytes(
                                        StillFitsMetadata.encodeFitsHeaderBlock(
                                            inspection.headerLines.filterNot { it.trim() == "END" }
                                        )
                                    )
                                    tmp
                                }
                            }
                            shareFitsHdr(listOf(hdr))
                        }
                    }) {
                        Text(stringResource(R.string.fits_header_share_file))
                    }
                    TextButton(onClick = { showFitsHeader = false }) {
                        Text(stringResource(R.string.close))
                    }
                }
            }
        )
    }

    if (showLp750Help) {
        AlertDialog(
            onDismissRequest = { showLp750Help = false },
            title = { Text(stringResource(R.string.lp750_help_title)) },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(if (editing) R.string.media_edit_lp700_hint else R.string.lp750_help_description),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Lp750Credit()
                }
            },
            confirmButton = {
                TextButton(onClick = { showLp750Help = false }) {
                    Text(stringResource(R.string.close))
                }
            }
        )
    }

    fileToRename?.takeUnless { showDiscard || showLeaseProgress }?.let { original ->
        AlertDialog(
            onDismissRequest = { if (!renaming) { fileToRename = null; renameError = null } },
            title = { Text(stringResource(R.string.media_rename_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it; renameError = null },
                        label = { Text(stringResource(R.string.media_rename_label)) },
                        singleLine = true,
                        isError = renameError != null
                    )
                    renameError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    Text(stringResource(R.string.media_rename_hint, original.extension.uppercase()),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = renameText.isNotBlank() && !renaming, onClick = {
                    val name = renameText
                    renaming = true
                    scope.launch {
                        onReleaseRenameLease()
                        try {
                            val result: Result<File?> = runCatching {
                                if (remoteRename != null) {
                                    remoteRename(name)
                                    null
                                } else {
                                    withContext(Dispatchers.IO) {
                                        val indexed = indexedMedia.ifEmpty {
                                            MediaLibrary.list(recordingsDir, capturesDir, MediaCategory.RECENT, excludeFile)
                                        }
                                        MediaRename.rename(original, name, indexed, onRewritten = { recipeStore.refresh(it) })
                                            .also { recipeStore.rename(original, it) }
                                    }
                                }
                            }
                            result.onSuccess { renamed ->
                                fileToRename = null
                                renameError = null
                                if (renamed != null) onRename(renamed)
                            }.onFailure { failure ->
                                renameError = context.getString(when (failure.message) {
                                    "name_empty", "name_invalid", "name_too_long", "name_exists" ->
                                        R.string.media_rename_invalid
                                    MediaRename.BUSY -> R.string.media_rename_busy
                                    else -> R.string.media_rename_failed
                                })
                            }
                        } finally {
                            onReacquireRenameLease()
                            renaming = false
                        }
                    }
                }) { Text(stringResource(R.string.rename)) }
            },
            dismissButton = {
                TextButton(enabled = !renaming, onClick = { fileToRename = null; renameError = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (showLeaseProgress) {
        MediaLeaseProgressDialog(deletingFile) {
            fileToRename = null
            renameError = null
            navigateImageBack()
        }
    }

    LaunchedEffect(fileInfo) {
        withContext(Dispatchers.IO) {
            try {
                val taskContext = currentCoroutineContext()
                val isFits = fileInfo.format.equals("FIT", true) || fileInfo.format.equals("FITS", true)
                if (isFits) {
                    val startedAt = SystemClock.elapsedRealtime()
                    val source = firstFitsIn(fileInfo.file) ?: throw IllegalArgumentException("Empty FITS session")
                    val sourceHeader = FitsHeaderParser.read(source)
                    val displayImage = MediaImageEditing.isEditedFits(source)
                    val largeImage = (sourceHeader.intValue("NAXIS1") ?: 0).toLong() *
                        (sourceHeader.intValue("NAXIS2") ?: 0) > 4_194_304L
                    if (displayImage || largeImage || !StackFitsReader.isNormalizedStack(source)) {
                        val prepared = MediaImageEditing.prepare(source) { !taskContext.isActive }
                        val viewSettings = if (displayImage) MediaImageEditSettings() else
                            MediaImageEditSettings(gamma = 1f / FitsDisplayStretch.DISPLAY_GAMMA)
                        val decoded = MediaImageEditing.renderPreview(prepared, viewSettings) { !taskContext.isActive }
                        val metadata = StackFitsReader.readMetadata(source)
                        val inspection = runCatching { StillFitsMetadata.inspectForViewer(source, prepared) }.getOrNull()
                        withContext(Dispatchers.Main) {
                            sourceBitmap = decoded; bitmap = decoded
                            fitsInspection = inspection
                            fitsInfo = inspection?.headlineSummary?.takeIf { it.isNotEmpty() }
                                ?: "${prepared.originalWidth}×${prepared.originalHeight} ${sourceHeader["BITPIX"]}bit ${if (prepared.preview.channels == 3) "RGB" else "Mono"}"
                            colorSource = prepared.preview.channels == 3
                            resultMetadata = if (metadata.isEmpty()) "" else JSONObject(metadata).toString(2).take(20000)
                            error = null
                        }
                        return@withContext
                    }
                    val sourceKey = "${source.absolutePath}:${source.length()}:${source.lastModified()}"
                    var workingCache = fitsCache?.takeIf { it.sourceKey == sourceKey }
                    val sourceCacheHit = workingCache != null
                    if (workingCache == null) {
                        val normalized = StackFitsReader.isNormalizedStack(source)
                        val integerPreview = if (normalized) null else {
                            FitsIntegerPreviewDecoder.read(source) { !taskContext.isActive }
                        }
                        val metadata = if (StackFitsReader.isFloatingPoint(source)) {
                            StackFitsReader.readMetadata(source)
                        } else {
                            emptyMap()
                        }
                        workingCache = FitsViewCache(
                            sourceKey = sourceKey,
                            normalized = normalized,
                            integerPreview = integerPreview,
                            metadata = metadata
                        )
                    }
                    val cached = workingCache.bitmaps[false]
                    val decoded = if (cached != null) {
                        cached to workingCache.infoByMode.getValue(false)
                    } else if (workingCache.normalized) {
                        decodeNormalizedFits(source, false) { !taskContext.isActive }
                    } else {
                        renderIntegerFits(
                            requireNotNull(workingCache.integerPreview),
                            false
                        ) { !taskContext.isActive }
                    }
                    val updatedCache = if (cached != null) {
                        workingCache
                    } else {
                        workingCache.copy(
                            bitmaps = workingCache.bitmaps + (false to decoded.first),
                            infoByMode = workingCache.infoByMode + (false to decoded.second)
                        )
                    }
                    FileLogger.i(
                        "FitsPreview",
                        "file=${source.name} sourceCacheHit=$sourceCacheHit " +
                            "bitmapCacheHit=${cached != null} size=${decoded.first.width}x${decoded.first.height} " +
                            "elapsedMs=${SystemClock.elapsedRealtime() - startedAt}"
                    )
                    val extra = if (fileInfo.file.isDirectory) {
                        val n = fileInfo.file.listFiles()?.count {
                            it.isFile && (it.extension.equals("fit", true) || it.extension.equals("fits", true))
                        } ?: 0
                        if (n > 1) "  $n frames" else ""
                    } else ""
                    val inspection = runCatching { StillFitsMetadata.inspectForViewer(source) }.getOrNull()
                    withContext(Dispatchers.Main) {
                        fitsCache = updatedCache
                        sourceBitmap = decoded.first
                        bitmap = decoded.first
                        fitsInspection = inspection
                        val baseHeadline = inspection?.headlineSummary?.takeIf { it.isNotEmpty() } ?: decoded.second
                        fitsInfo = baseHeadline + extra
                        colorSource = decoded.second.contains(" RGB") || decoded.second.contains("Bayer(")
                        resultMetadata = if (updatedCache.metadata.isEmpty()) "" else {
                            JSONObject(updatedCache.metadata).toString(2).take(20000)
                        }
                        error = null
                    }
                } else {
                    val prepared = MediaImageEditing.prepare(fileInfo.file) { !taskContext.isActive }
                    val bmp = MediaImageEditing.renderPreview(prepared, MediaImageEditSettings()) { !taskContext.isActive }
                    val inspection = runCatching { StillFitsMetadata.inspectForViewer(fileInfo.file, prepared) }.getOrNull()
                    val sidecar = File(fileInfo.file.parentFile, "${fileInfo.file.nameWithoutExtension}.json")
                    val metadata = if (sidecar.isFile && sidecar.length() <= 16 * 1024 * 1024) {
                        runCatching { JSONObject(sidecar.readText()).toString(2).take(20000) }.getOrDefault("")
                    } else ""
                    withContext(Dispatchers.Main) {
                        sourceBitmap = bmp
                        bitmap = bmp
                        fitsInspection = inspection
                        fitsInfo = inspection?.headlineSummary.orEmpty()
                        colorSource = true
                        resultMetadata = metadata
                        error = null
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    error = e.message ?: unknownError
                }
            }
        }
    }

    LaunchedEffect(fileInfo, prepareRetry) {
        MediaImageMemory.configure(context)
        preparing = true
        try {
            val taskContext = currentCoroutineContext()
            val (restored, linkedLinear) = withContext(Dispatchers.IO) {
                val opened = firstFitsIn(fileInfo.file) ?: fileInfo.file
                val indexed = MediaLibrary.list(recordingsDir, capturesDir, MediaCategory.RECENT, excludeFile)
                withContext(Dispatchers.Main) { indexedMedia = indexed }
                val exportedRecipe = MediaEditRecipe.parse(MediaLineage.metadata(opened))
                val original = exportedRecipe?.let { MediaLineage.recipeSource(it, indexed) }
                val source = original ?: opened
                val recipe = exportedRecipe?.takeIf { original != null } ?: recipeStore.load(source)
                val prepared = MediaImageEditing.prepare(source, recipe) { !taskContext.isActive }
                Triple(prepared, recipe, exportedRecipe != null && original == null) to MediaLineage.linearSource(source, indexed)
            }
            linearSource = linkedLinear
            val prepared = restored.first
            editor.bind(prepared.sourceFingerprint, restored.second?.settings ?: MediaImageEditSettings())
            if (restored.second != null && !restored.third) editPreviewActive = true
            preparedImage = prepared
            beforeBitmap = withContext(Dispatchers.Default) { MediaImageEditing.renderPreview(prepared, MediaImageEditSettings()) { !taskContext.isActive } }
            if (restored.third) exportMessage = context.getString(R.string.media_recipe_missing_source)
            else if (restored.second != null) exportMessage = context.getString(R.string.media_recipe_restored)
            colorSource = prepared.preview.channels == 3
            error = null
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: OutOfMemoryError) { error = context.getString(R.string.media_edit_memory)
        } catch (failure: Exception) { error = mediaEditError(context, failure)
        } finally { preparing = false }
    }

    LaunchedEffect(sourceBitmap, preparedImage, editSettings, editing, editPreviewActive) {
        val source = sourceBitmap ?: return@LaunchedEffect
        if (!editing && !editPreviewActive) {
            bitmap = source
            return@LaunchedEffect
        }
        val prepared = preparedImage ?: return@LaunchedEffect
        try {
            delay(60)
            val taskContext = currentCoroutineContext()
            val rendered = withContext(Dispatchers.Default) {
                MediaImageEditing.renderPreview(prepared, editSettings) { !taskContext.isActive }
            }
            bitmap = rendered
            error = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: OutOfMemoryError) { error = context.getString(R.string.media_edit_memory)
        } catch (failure: Exception) {
            error = mediaEditError(context, failure)
        }
    }

    fun exportImage(format: MediaImageExportFormat) {
        if (exporting) return
        val prepared = preparedImage ?: return
        val settings = editSettings
        val library = capturesDir ?: run {
            Toast.makeText(context, R.string.media_edit_save_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        exportMessage = null
        editor.export(prepared, library, format, settings, recipeStore)
    }

    LaunchedEffect(exportState.completionId) {
        if (exportState.completionId == null) return@LaunchedEffect
        if (exportState.error != null) {
            exportMessage = mediaEditError(context, IllegalStateException(exportState.error))
        } else {
            exportState.result?.let { output ->
                exportState.savedSettings?.let { editor.markSaved(it) }
                exportMessage = context.getString(R.string.media_edit_saved, output.name)
                if (exportState.recipeError) exportMessage += "\n" + context.getString(R.string.media_recipe_save_failed)
                onExported()
                Toast.makeText(context, exportMessage, Toast.LENGTH_LONG).show()
            }
        }
        editor.acknowledgeCompletion()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xCC000000))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = ::navigateImageBack) {
                Icon(
                    Icons.Default.ArrowBack,
                    stringResource(if (editing) R.string.back else if (externalUp) R.string.external_media_up else R.string.back),
                    tint = ObservatoryTheme.colors.onImage
                )
            }
            Text(
                fileInfo.name,
                color = ObservatoryTheme.colors.onImage,
                fontSize = 13.sp,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            if (resultMetadata.isNotEmpty() || fitsInspection != null) {
                IconButton(onClick = {
                    if (fitsInspection != null) showFitsHeader = true else showMetadata = true
                }) {
                    Icon(Icons.Default.Info, stringResource(R.string.section_info), tint = ObservatoryTheme.colors.onImage)
                }
            }
            if (!editing && colorSource && (fileInfo.format.equals("FIT", true) || fileInfo.format.equals("FITS", true))) {
                FilterChip(
                    selected = editSettings.lp700,
                    onClick = { editPreviewActive = true; editor.change(editSettings.copy(lp700 = !editSettings.lp700)) },
                    label = { Text("LP700", fontSize = 11.sp) },
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
                IconButton(onClick = { showLp750Help = true }) {
                    Icon(
                        Icons.Default.HelpOutline,
                        contentDescription = stringResource(R.string.lp750_help_button),
                        tint = ObservatoryTheme.colors.onImage
                    )
                }
            }
            if (fileInfo.file.isFile) {
                    TextButton(onClick = { editPreviewActive = true; editing = !editing }, enabled = preparedImage != null && sourceBitmap != null && !exporting) {
                    Text(stringResource(if (editing) R.string.media_edit_done else R.string.media_edit_action), color = ObservatoryTheme.colors.onImage,
                        modifier = Modifier.semantics { contentDescription = context.getString(if (editing) R.string.media_edit_done else R.string.media_edit_action) })
                }
            }
            if (!editing) {
                IconButton(onClick = {
                    fileToRename = fileInfo.file
                    renameText = fileInfo.name.substringBeforeLast('.', fileInfo.name)
                    renameError = null
                },
                    enabled = fileInfo.file.isFile && !exporting) {
                    Icon(Icons.Default.Edit, stringResource(R.string.rename), tint = ObservatoryTheme.colors.onImage)
                }
                IconButton(onClick = { leaveImage(onDelete) }, enabled = !exporting) {
                    Icon(Icons.Default.Delete, stringResource(R.string.delete), tint = Color(0xFFFF6B6B))
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!editing) TextButton(onClick = { leaveImage(onSolve) }, enabled = !exporting) {
                Icon(Icons.Default.Search, null, tint = ObservatoryTheme.colors.onImage)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.plate_solve), color = ObservatoryTheme.colors.onImage,
                    modifier = Modifier.semantics { contentDescription = context.getString(R.string.plate_solve) })
            }
            if (!editing && fitsInspection != null) {
                TextButton(
                    onClick = { showFitsHeader = true },
                    enabled = !exporting,
                    modifier = Modifier.testTag("media-fits-header-button")
                ) {
                    Icon(Icons.Default.Description, null, tint = ObservatoryTheme.colors.onImage)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.fits_header_button), color = ObservatoryTheme.colors.onImage)
                }
            }
            val shareSource = remember(fileInfo) { firstFitsIn(fileInfo.file) ?: fileInfo.file }
            if (shareSource.isFile) MediaImageShareButton(shareSource, bitmap, enabled = !exporting)
            if (!editing && resultMetadata.isNotEmpty() && fitsInspection != null) {
                TextButton(onClick = { showMetadata = true }, enabled = !exporting) {
                    Text(stringResource(R.string.section_info), color = ObservatoryTheme.colors.onImage)
                }
            }
        }
        if (fitsInfo.isNotEmpty()) {
            Text(fitsInfo, color = ObservatoryTheme.colors.onImage.copy(alpha = 0.7f), fontSize = 11.sp,
                fontFamily = FontFamily.Monospace, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val bmp = bitmap
            val err = error
            if (bmp != null) {
                val prepared = preparedImage
                if (prepared != null) MediaImageInspection(
                    image = bmp, before = if (editPreviewActive || editing) beforeBitmap else null,
                    imageKey = fileInfo.file.absolutePath, navigation = inspectionNavigation, originalWidth = prepared.originalWidth,
                    originalHeight = prepared.originalHeight, nativeKey = listOf(editSettings, editPreviewActive, editing, prepared.sourceFingerprint),
                    renderNative = { region, before ->
                        val taskContext = currentCoroutineContext()
                        withContext(Dispatchers.IO) {
                            if (editing || editPreviewActive) MediaImageEditing.renderRegion(prepared,
                                if (before) MediaImageEditSettings() else editSettings, region) { !taskContext.isActive }
                            else nativePreview.render(prepared, bmp, region) { !taskContext.isActive }
                        }
                    }, modifier = Modifier.fillMaxSize())
                else Image(bitmap = bmp.asImageBitmap(), contentDescription = stringResource(R.string.image_desc),
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            } else if (err != null) {
                Text(err, color = Color.Red, fontSize = 14.sp)
            } else {
                CircularProgressIndicator(color = ObservatoryTheme.colors.onImage, modifier = Modifier.size(32.dp))
            }
        }
        if (editing) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = editorMaximumHeight)
                    .background(Color(0xEE111111))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { exportImage(MediaImageExportFormat.JPG) }, enabled = !exporting && preparedImage != null,
                        modifier = Modifier.weight(1f)) { Text(stringResource(R.string.media_edit_export_jpg)) }
                    OutlinedButton(onClick = { exportImage(MediaImageExportFormat.PNG) }, enabled = !exporting && preparedImage != null,
                        modifier = Modifier.weight(1f)) { Text(stringResource(R.string.media_edit_export_png)) }
                    Button(onClick = { exportImage(MediaImageExportFormat.FIT) }, enabled = !exporting && preparedImage != null,
                        modifier = Modifier.weight(1f)) { Text(stringResource(R.string.media_edit_export_fit)) }
                }
                if (exporting || preparing) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(stringResource(if (exporting) R.string.media_edit_saving else R.string.media_edit_preparing), color = ObservatoryTheme.colors.onImage, style = MaterialTheme.typography.bodySmall)
                        if (exporting) TextButton(onClick = { editor.cancel() }) { Text(stringResource(R.string.cancel)) }
                    }
                }
                if (!exporting) savedFile?.let { output -> TextButton(onClick = { leaveImage { onViewExported(output) } }) {
                    Text(stringResource(R.string.media_edit_view_saved))
                } }
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                linearSource?.let { original ->
                    Text(stringResource(R.string.media_edit_linear_hint), color = ObservatoryTheme.colors.onImage,
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { leaveImage { onViewExported(original) } }, enabled = !exporting) {
                        Text(stringResource(R.string.media_edit_linear_source))
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { editor.undo() }, enabled = !exporting && (history.past.isNotEmpty() || history.gestureStart != null)) {
                        Text(stringResource(R.string.media_edit_undo))
                    }
                    TextButton(onClick = { editor.redo() }, enabled = !exporting && history.future.isNotEmpty()) {
                        Text(stringResource(R.string.media_edit_redo))
                    }
                    TextButton(enabled = !exporting && !recipeSaving && preparedImage != null, onClick = {
                        val prepared = preparedImage ?: return@TextButton
                        val settings = editSettings
                        recipeSaving = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { recipeStore.save(prepared, settings) }
                                editor.markSaved(settings)
                                exportMessage = context.getString(R.string.media_recipe_saved)
                            } catch (failure: Exception) { exportMessage = context.getString(R.string.media_recipe_save_failed)
                            } finally { recipeSaving = false }
                        }
                    }) { Text(stringResource(R.string.media_recipe_save)) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (colorSource) {
                        FilterChip(
                            selected = editSettings.lp700,
                            onClick = { editor.change(editSettings.copy(lp700 = !editSettings.lp700)) },
                            enabled = !exporting && preparedImage != null,
                            label = { Text("LP700") }
                        )
                        TextButton(enabled = !exporting && preparedImage != null, onClick = {
                            val prepared = preparedImage ?: return@TextButton
                            val requested = editSettings
                            scope.launch {
                                val gains = withContext(Dispatchers.Default) { MediaImageEditing.estimateWhiteBalance(prepared, requested) }
                                if (editor.history.value.current == requested) editor.change(requested.copy(
                                    redGain = gains[0], greenGain = gains[1], blueGain = gains[2]))
                            }
                        }) { Text(stringResource(R.string.media_edit_auto_wb)) }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(enabled = !exporting, onClick = { editor.change(MediaImageEditSettings()) }) {
                        Text(stringResource(R.string.media_edit_reset))
                    }
                }
                if (colorSource) {
                    Text(stringResource(R.string.media_edit_white_balance), color = ObservatoryTheme.colors.onImage, style = MaterialTheme.typography.labelLarge)
                    EditSlider(stringResource(R.string.media_edit_red), editSettings.redGain, 0.5f..2f,
                        { editor.update(editSettings.copy(redGain = it)) }, !exporting, editor::commitGesture)
                    EditSlider(stringResource(R.string.media_edit_green), editSettings.greenGain, 0.5f..2f,
                        { editor.update(editSettings.copy(greenGain = it)) }, !exporting, editor::commitGesture)
                    EditSlider(stringResource(R.string.media_edit_blue), editSettings.blueGain, 0.5f..2f,
                        { editor.update(editSettings.copy(blueGain = it)) }, !exporting, editor::commitGesture)
                }
                Text(stringResource(R.string.media_edit_curve), color = ObservatoryTheme.colors.onImage, style = MaterialTheme.typography.labelLarge)
                ImageEditCurve(editSettings)
                EditSlider(stringResource(R.string.media_edit_exposure), editSettings.exposureStops, -3f..3f,
                    { editor.update(editSettings.copy(exposureStops = it)) }, !exporting, editor::commitGesture)
                EditSlider(stringResource(R.string.media_edit_black_point), editSettings.blackPoint, 0f..0.30f,
                    { editor.update(editSettings.copy(blackPoint = it)) }, !exporting, editor::commitGesture)
                EditSlider(stringResource(R.string.media_edit_white_point), editSettings.whitePoint, 0.70f..1f,
                    { editor.update(editSettings.copy(whitePoint = it)) }, !exporting, editor::commitGesture)
                EditSlider(stringResource(R.string.media_edit_gamma), editSettings.gamma, 0.5f..2f,
                    { editor.update(editSettings.copy(gamma = it)) }, !exporting, editor::commitGesture)
                Text(stringResource(R.string.media_edit_fits_note), color = ObservatoryTheme.colors.onImage.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall)
                if (colorSource) TextButton(onClick = { showLp750Help = true }) { Text(stringResource(R.string.lp750_help_button)) }
                exportMessage?.let { Text(it, color = ObservatoryTheme.colors.onImage, style = MaterialTheme.typography.bodySmall) }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (preparedImage == null && !preparing) TextButton(onClick = { prepareRetry++ }) {
                        Text(stringResource(R.string.media_edit_retry))
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun EditSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onValue: (Float) -> Unit,
                       enabled: Boolean = true, onFinished: () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = ObservatoryTheme.colors.onImage.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.width(82.dp))
        Slider(value = value, onValueChange = onValue, valueRange = range, enabled = enabled, onValueChangeFinished = onFinished,
            modifier = Modifier.weight(1f).height(48.dp))
        Text(String.format("%.2f", value), color = ObservatoryTheme.colors.onImage, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.width(38.dp))
    }
}

@Composable
private fun ImageEditCurve(settings: MediaImageEditSettings) {
    val lineColor = MaterialTheme.colorScheme.primary
    val description = stringResource(R.string.media_edit_curve)
    Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = description }) {
        drawLine(Color.DarkGray, androidx.compose.ui.geometry.Offset(0f, size.height),
            androidx.compose.ui.geometry.Offset(size.width, 0f), 1f)
        val path = Path()
        val gain = 2.0.pow(settings.exposureStops.toDouble())
        for (step in 0..128) {
            val input = step / 128.0
            val output = ((input * gain - settings.blackPoint) / (settings.whitePoint - settings.blackPoint))
                .coerceIn(0.0, 1.0).pow(1.0 / settings.gamma)
            val x = (input * size.width).toFloat()
            val y = ((1.0 - output) * size.height).toFloat()
            if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, lineColor, style = Stroke(2.dp.toPx()))
    }
}

private fun mediaEditError(context: Context, failure: Exception): String = context.getString(when (failure.message) {
    "memory_budget" -> R.string.media_edit_memory
    "storage_budget" -> R.string.media_edit_storage
    "source_changed" -> R.string.media_edit_source_changed
    else -> R.string.media_edit_save_failed
})

private data class FitsViewCache(
    val sourceKey: String,
    val normalized: Boolean,
    val integerPreview: FitsIntegerPreview?,
    val metadata: Map<String, String>,
    val bitmaps: Map<Boolean, Bitmap> = emptyMap(),
    val infoByMode: Map<Boolean, String> = emptyMap()
)

private fun decodeNormalizedFits(
    file: File,
    applyLp750: Boolean,
    cancelled: () -> Boolean
): Pair<Bitmap, String> {
    if (!applyLp750) stackDisplayFile(file)?.let { display ->
        val prepared = MediaImageEditing.prepare(display, cancelled = cancelled)
        val header = FitsHeaderParser.read(file)
        if (prepared.originalWidth == header.intValue("NAXIS1") && prepared.originalHeight == header.intValue("NAXIS2")) {
            return MediaImageEditing.renderPreview(prepared, MediaImageEditSettings(), cancelled) to
                "${prepared.originalWidth}×${prepared.originalHeight} Float32 ${if (header.intValue("NAXIS3") == 3) "RGB" else "Mono"}"
        }
    }
    val result = StackFitsPreview.read(file, applyLp750, cancelled)
    val image = result.image
    val bitmap = StackBitmap.create(image, 2048) {
        if (cancelled()) throw CancellationException("FITS preview cancelled")
    }
    return bitmap to "${image.width}×${image.height} Float32 ${if (image.channels == 3) "RGB" else "Mono"}"
}

private fun renderIntegerFits(
    preview: FitsIntegerPreview,
    applyLp750: Boolean,
    cancelled: () -> Boolean
): Pair<Bitmap, String> {
    val pixels = preview.render(applyLp750, cancelled)
    val bitmap = Bitmap.createBitmap(preview.width, preview.height, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, preview.width, 0, 0, preview.width, preview.height)
    return bitmap to preview.info
}
