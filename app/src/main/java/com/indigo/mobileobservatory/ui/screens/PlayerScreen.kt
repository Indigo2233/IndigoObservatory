package com.indigo.mobileobservatory.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.*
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
import com.indigo.mobileobservatory.ui.components.ObservatoryMediaPlayer
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.recording.SERReader
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.remote.RemoteClientController
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteFileEntry
import com.indigo.mobileobservatory.remote.RemoteFileTransfer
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

internal fun firstFitsIn(file: File): File? {
    if (file.isFile) return file
    return MediaLibrary.fitsRecordingMembers(file).firstOrNull()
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
    onPlateSolveFile: ((File) -> Unit)? = null,
    /** External file viewing has a platform Back boundary and a separate app-owned Up destination. */
    onNavigateUp: (() -> Unit)? = null,
    onFramesEdited: (File) -> Unit = {},
    isRecordingFile: (File) -> Boolean = { MediaUsageRegistry.overlaps(it, listOfNotNull(excludeFile)) },
    remoteClient: RemoteClientController? = null,
    onRemotePlateSolve: ((RemoteFileEntry) -> Unit)? = null,
    /** Downloaded copy for playback or optional editing. Hides local rename, delete and solve. */
    detached: Boolean = false,
    /** One-shot intent from the media workspace list; consumed by the detail adapter. */
    startInEdit: Boolean = false,
    onStartInEditConsumed: () -> Unit = {}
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
    var fitsRecording by remember(selection) { mutableStateOf(false) }
    var readyLeaseRevision by remember(selection) { mutableStateOf<Int?>(null) }
    var plateSolvePath by rememberSaveable { mutableStateOf<String?>(null) }
    val plateSolveFile = remember(plateSolvePath) { plateSolvePath?.let(::File) }
    var selectedCategory by rememberSaveable(initialCategory) {
        mutableStateOf(observatoryCategoryForInitial(initialCategory))
    }
    val mediaListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var frameEditPath by rememberSaveable { mutableStateOf<String?>(null) }
    var listEditPath by rememberSaveable { mutableStateOf<String?>(null) }
    var showFilePicker by rememberSaveable { mutableStateOf(true) }
    val emptyRemoteState = remember { MutableStateFlow(RemoteClientState()) }
    val emptyRemoteTransfers = remember { MutableStateFlow(emptyMap<String, RemoteFileTransfer>()) }
    val remoteState by (remoteClient?.state ?: emptyRemoteState).collectAsStateWithPageLifecycle()
    val remoteActive = remoteState.isRemoteActive
    val remoteTransfers by (remoteClient?.fileTransfers ?: emptyRemoteTransfers)
        .collectAsStateWithPageLifecycle()
    var pendingRemoteEntry by remember { mutableStateOf<RemoteFileEntry?>(null) }
    var selectedRemoteEntry by remember { mutableStateOf<RemoteFileEntry?>(null) }
    com.indigo.mobileobservatory.ui.components.ReportObservatoryImmersion(selectedFile != null && !showFilePicker)
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var directFileUnavailable by remember { mutableStateOf(false) }
    LaunchedEffect(selection, leaseRevision) {
        val file = selection?.file ?: return@LaunchedEffect
        var lease: AutoCloseable? = null
        try {
            val jobContext = currentCoroutineContext()
            val recording = try {
                runInterruptible(Dispatchers.IO) {
                    val editable = selection.format == "FITS" && file.isDirectory
                    lease = MediaUsageRegistry.acquireInterruptibly(file, pathOnly = editable) { jobContext.ensureActive() }
                    editable
                }
            } catch (_: IllegalArgumentException) {
                // The original path may have been removed while the request was waiting.
                false
            } catch (busy: IllegalStateException) {
                currentCoroutineContext().ensureActive()
                false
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
            fitsRecording = recording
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
                if (file.absoluteFile == excludeFile?.absoluteFile) null
                else if (detached || remoteActive) MediaLibrary.describe(file)
                else MediaLibrary.describePlayerTarget(file, recordingsDir, capturesDir, excludeFile)
            }
            selectedFile = info
            showFilePicker = info == null
            directFileUnavailable = info == null
        }
    }

    val leaveFile: () -> Unit = {
        selectedRemoteEntry = null
        listEditPath = null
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
    var deletingFile by remember { mutableStateOf(false) }
    fun refreshLibrary(@Suppress("UNUSED_PARAMETER") removed: Set<File> = emptySet()) {
        refreshTrigger++
    }
    frameEditPath?.let { path ->
        val file = remember(path) { File(path) }
        var editorLeaseHeld by remember(path) { mutableStateOf(false) }
        DisposableEffect(path) {
            val lease = runCatching {
                MediaUsageRegistry.acquireForEditing(file)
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
        AndroidMediaLibraryHost(
            recordingsDir = recordingsDir,
            capturesDir = capturesDir,
            category = selectedCategory,
            onCategoryChanged = { selectedCategory = it },
            onOpenLocal = { info, _ ->
                listEditPath = null
                selectedRemoteEntry = null
                selectedFile = info
                showFilePicker = false
                directFileUnavailable = false
            },
            onOpenRemote = { entry ->
                pendingRemoteEntry = entry
                scope.launch {
                    val result = remoteClient?.downloadFile(entry)
                    pendingRemoteEntry = null
                    result?.onSuccess { downloaded ->
                        if (entry.kind.equals("MP4", ignoreCase = true)) {
                            openMp4(context, downloaded)
                        } else {
                            listEditPath = null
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
            },
            excludeFile = if (remoteActive) null else excludeFile,
            isProtected = isRecordingFile,
            isWorkspace = isWorkspace,
            externalRefreshKey = refreshTrigger,
            fileUnavailable = directFileUnavailable,
            listState = mediaListState,
            remoteClient = remoteClient,
            onEditFile = { file, _ ->
                val info = MediaLibrary.describe(file)
                if (info != null) {
                    listEditPath = file.absolutePath
                    selectedRemoteEntry = null
                    selectedFile = info
                    showFilePicker = false
                    directFileUnavailable = false
                } else {
                    directFileUnavailable = true
                    refreshTrigger++
                }
            },
            onPostStackFile = onStackFile,
            onSolarScanFile = onSolarScanFile,
            onPlateSolveFile = { file ->
                val target = firstFitsIn(file) ?: file
                if (onPlateSolveFile != null) onPlateSolveFile(target)
                else plateSolvePath = target.absolutePath
            },
            onReviewFrames = { frameEditPath = it.absolutePath },
            onPostStack = if (remoteActive) null else onPostStack,
            onPlateSolve = if (remoteActive) {
                if ("plate.solve" in remoteState.capabilities) onPlateSolve else null
            } else onPlateSolve,
            onCamera = onCamera,
            onImport = onImport,
            onBack = onNavigateUp ?: onBack,
            onRetry = { directFileUnavailable = false },
            openMp4Externally = true,
            modifier = Modifier.fillMaxSize()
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
            if (fitsRecording) {
                FitsSequencePreviewScreen(info.file, refreshTrigger, onNavigateUp ?: leaveFile,
                    onStackFile?.let { stack -> { stack(info.file) } },
                    if (trashDir != null) ({ frameEditPath = info.file.absolutePath }) else null)
                return
            }
            key(info.file.absolutePath) {
            LocalMediaDetailHost(
                fileInfo = info,
                capturesDir = capturesDir,
                recordingsDir = recordingsDir,
                excludeFile = excludeFile,
                isProtected = isRecordingFile,
                onBack = leaveFile,
                detached = detached,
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
                        val target = firstFitsIn(info.file) ?: info.file
                        if (onPlateSolveFile != null) onPlateSolveFile(target)
                        else plateSolvePath = target.absolutePath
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
                                        ?: error(context.getString(R.string.remote_host_not_connected))
                                }
                                deletingFile = false
                                if (result.isSuccess) {
                                    remoteClient?.refreshFileList(
                                        remoteLibraryScopeFor(selectedCategory), "", 0, 200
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
                        if (deletingFile) return@LocalMediaDetailHost
                        deletingFile = true
                        selectedMediaLease?.close()
                        selectedMediaLease = null
                        scope.launch {
                            val moved = withContext(Dispatchers.IO) {
                                trashDir != null && MediaTrash.move(info.file, trashDir, isRecordingFile,
                                    MediaEditRecipeStore.forApp(context.filesDir))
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
                                ?: error(context.getString(R.string.remote_host_not_connected))
                            selectedRemoteEntry = entry.copy(id = renamed.id, name = renamed.name)
                            selectedFile = info.copy(name = renamed.name)
                            remoteClient?.refreshFileList(
                                remoteLibraryScopeFor(selectedCategory), "", 0, 200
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
                },
                startInEdit = listEditPath == info.file.absolutePath ||
                    (startInEdit && initialFile != null &&
                        initialFile.absoluteFile == info.file.absoluteFile),
                onStartInEditConsumed = {
                    if (listEditPath == info.file.absolutePath) listEditPath = null
                    if (startInEdit && initialFile != null &&
                        initialFile.absoluteFile == info.file.absoluteFile
                    ) {
                        onStartInEditConsumed()
                    }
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

internal data class LocalRenameAvailability(val enabled: Boolean)

internal fun localRenameAvailability(fileInfo: VideoFileInfo, exporting: Boolean) =
    LocalRenameAvailability(enabled = fileInfo.file.isFile && !exporting)

internal suspend fun renameLocalMediaFile(
    original: File,
    name: String,
    indexedMedia: List<VideoFileInfo>,
    recordingsDir: File?,
    capturesDir: File?,
    excludeFile: File?,
    recipeStore: MediaEditRecipeStore,
    remoteRename: (suspend (String) -> Unit)?,
    isProtected: (File) -> Boolean = { MediaUsageRegistry.overlaps(it, listOfNotNull(excludeFile)) }
): Result<File?> = runCatching {
    if (remoteRename != null) {
        remoteRename(name)
        null
    } else {
        withContext(Dispatchers.IO) {
            val indexed = indexedMedia.ifEmpty {
                MediaLibrary.list(recordingsDir, capturesDir, MediaCategory.RECENT, excludeFile)
            }
            MediaRename.rename(original, name, indexed, recipeStore, isProtected)
        }
    }
}

internal fun renameFailureMessage(context: Context, failure: Throwable): String =
    context.getString(when (failure.message) {
        "name_empty", "name_invalid", "name_too_long", "name_exists" -> R.string.media_rename_invalid
        MediaRename.BUSY -> R.string.media_rename_busy
        else -> R.string.media_rename_failed
    })
