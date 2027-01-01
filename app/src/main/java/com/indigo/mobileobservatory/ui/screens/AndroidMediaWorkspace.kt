package com.indigo.mobileobservatory.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.media.ExternalMediaImportError
import com.indigo.mobileobservatory.media.LibraryImportViewModel
import com.indigo.mobileobservatory.media.MediaBatchViewModel
import com.indigo.mobileobservatory.media.MediaEditRecipeStore
import com.indigo.mobileobservatory.media.MediaRename
import com.indigo.mobileobservatory.media.MediaThumbnailLoader
import com.indigo.mobileobservatory.media.mediaDisplayRevision
import com.indigo.mobileobservatory.media.MediaTrash
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.recording.MediaCategory
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.recording.VideoFileInfo
import com.indigo.mobileobservatory.sequence.SequenceFeature
import com.indigo.mobileobservatory.remote.RemoteClientController
import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteFileEntry
import com.indigo.mobileobservatory.remote.RemoteFileListState
import com.indigo.mobileobservatory.remote.RemoteMediaImportException
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryCapabilities
import com.indigo.mobileobservatory.ui.model.ObservatoryControlUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanViewModel
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Re-read ownership on the I/O thread at mutation time, including during recorder drain. */
internal fun CameraViewModel.protectsMedia(file: File) = MediaUsageRegistry.overlaps(
    file, listOfNotNull(getActiveRecordingFile(), getActiveSequenceSessionDirectory())
)

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun AndroidMediaWorkspace(
    viewModel: CameraViewModel,
    solarScanViewModel: SolarScanViewModel,
    onOpenFile: (File, MediaCategory) -> Unit,
    onEditFile: (File, MediaCategory) -> Unit,
    onPostStackFile: (File) -> Unit,
    onPlateSolveFile: (File) -> Unit,
    onPostStack: (() -> Unit)? = null,
    onPlateSolve: (() -> Unit)? = null,
    onOpenCamera: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val recordingsDir = remember(viewModel) { viewModel.getRecordingsDir() }
    val capturesDir = remember(viewModel) { viewModel.getCapturesDir() }
    val recording by viewModel.isRecording.collectAsStateWithPageLifecycle()
    val finishing by viewModel.recordingFinalizing.collectAsStateWithPageLifecycle()
    val activeRecording = remember(viewModel, recording, finishing) { viewModel.getActiveRecordingFile() }
    var category by rememberSaveable {
        mutableStateOf(ObservatoryMediaCategory.RECENT)
    }
    AndroidMediaLibraryHost(
        recordingsDir = recordingsDir,
        capturesDir = capturesDir,
        category = category,
        onCategoryChanged = { category = it },
        onOpenLocal = { info, nativeCategory -> onOpenFile(info.file, nativeCategory) },
        excludeFile = activeRecording,
        isProtected = viewModel::protectsMedia,
        sequences = remember(viewModel) {
            if (SequenceFeature.ENABLED) AndroidCompletedSequenceMedia(
                viewModel.completedSequences, viewModel::cameraPreviewSettings
            ) else null
        },
        isWorkspace = true,
        onEditFile = { file, nativeCategory -> onEditFile(file, nativeCategory) },
        onPostStackFile = { file -> onPostStackFile(file) },
        onPlateSolveFile = { file -> onPlateSolveFile(file) },
        onPostStack = onPostStack,
        onPlateSolve = onPlateSolve,
        onCamera = onOpenCamera,
        onBack = onBack,
        modifier = modifier
    )
}

@Composable
internal fun AndroidMediaLibraryHost(
    recordingsDir: File?,
    capturesDir: File?,
    category: ObservatoryMediaCategory,
    onCategoryChanged: (ObservatoryMediaCategory) -> Unit,
    onOpenLocal: (VideoFileInfo, MediaCategory) -> Unit,
    onOpenRemote: (RemoteFileEntry) -> Unit = {},
    excludeFile: File? = null,
    isWorkspace: Boolean = false,
    externalRefreshKey: Int = 0,
    fileUnavailable: Boolean = false,
    listState: LazyListState? = null,
    remoteClient: RemoteClientController? = null,
    onEditFile: (File, MediaCategory) -> Unit = { _, _ -> },
    onPostStackFile: ((File) -> Unit)? = null,
    onSolarScanFile: ((File) -> Unit)? = null,
    onPlateSolveFile: ((File) -> Unit)? = null,
    onReviewFrames: ((File) -> Unit)? = null,
    onPostStack: (() -> Unit)? = null,
    onPlateSolve: (() -> Unit)? = null,
    onCamera: (() -> Unit)? = null,
    onImport: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onRetry: () -> Unit = {},
    openMp4Externally: Boolean = false,
    modifier: Modifier = Modifier,
    sequences: AndroidCompletedSequenceMedia? = null,
    isProtected: (File) -> Boolean = { MediaUsageRegistry.overlaps(it, listOfNotNull(excludeFile)) }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val importer: LibraryImportViewModel = viewModel(key = "library-import")
    val importState by importer.state.collectAsStateWithPageLifecycle()
    val batchTask: MediaBatchViewModel = viewModel(
        key = "android-media-batch:${if (isWorkspace) "workspace" else "player"}"
    )
    val batchState by batchTask.state.collectAsStateWithPageLifecycle()
    val recipeStore = remember(context) {
        MediaEditRecipeStore.forApp(context.filesDir)
    }
    val trashDir = remember(recordingsDir) { recordingsDir?.resolve(".trash") }

    val emptyRemoteState = remember { MutableStateFlow(RemoteClientState()) }
    val emptyRemoteFiles = remember { MutableStateFlow(RemoteFileListState()) }
    val emptyRemoteTrash = remember { MutableStateFlow(RemoteFileListState()) }
    val remoteState by (remoteClient?.state ?: emptyRemoteState).collectAsStateWithPageLifecycle()
    val remoteFiles by (remoteClient?.fileList ?: emptyRemoteFiles).collectAsStateWithPageLifecycle()
    val remoteTrash by (remoteClient?.trashList ?: emptyRemoteTrash).collectAsStateWithPageLifecycle()
    val remoteActive = remoteClient != null && remoteState.isRemoteActive &&
        remoteState.phase != RemoteClientPhase.STOPPED
    val remoteCanRead = remoteActive && remoteState.isController &&
        "files.browse" in remoteState.capabilities
    val remoteCanImport = remoteCanRead && "files.import" in remoteState.capabilities
    val remoteCanSolve = remoteCanRead && "plate.solve" in remoteState.capabilities
    val remoteCanTrash = remoteCanRead

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var thumbnailRefresh by remember { mutableLongStateOf(0L) }
    var mutating by remember { mutableStateOf(false) }
    var batchFailed by remember { mutableStateOf(false) }
    var batchFailedCount by remember { mutableStateOf<Int?>(null) }
    var shareFailed by remember { mutableStateOf(false) }
    var remoteImporting by remember { mutableStateOf(false) }
    var remoteImportError by remember { mutableStateOf<ExternalMediaImportError?>(null) }
    var remoteImportRevision by remember { mutableLongStateOf(0L) }
    var remoteImportJob by remember { mutableStateOf<Job?>(null) }
    var lastImportCompletion by rememberSaveable { mutableStateOf<String?>(null) }

    val shareFiles = rememberMediaShareLauncher { shareFailed = true }
    val createArchive = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri -> batchTask.save(uri) }
    val currentRemoteActive by rememberUpdatedState(remoteActive)
    val currentRemoteClient by rememberUpdatedState(remoteClient)
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (currentRemoteActive) {
            val client = currentRemoteClient ?: return@rememberLauncherForActivityResult
            remoteImporting = true
            remoteImportError = null
            remoteImportJob = scope.launch {
                val result = client.importMedia(context, uri)
                remoteImporting = false
                remoteImportJob = null
                result.onSuccess {
                    remoteImportRevision++
                    batchFailed = false
                    batchFailedCount = null
                    onCategoryChanged(ObservatoryMediaCategory.RECENT)
                    revision++
                }.onFailure { failure ->
                    remoteImportError = (failure as? RemoteMediaImportException)?.reason
                        ?: ExternalMediaImportError.COPY_FAILED
                }
            }
        } else {
            importer.importFile(uri)
        }
    }

    LaunchedEffect(remoteActive) {
        if (!remoteActive) {
            remoteImportJob?.cancel()
            remoteImportJob = null
            remoteImporting = false
            remoteImportError = null
        }
    }
    LaunchedEffect(importState.completionId) {
        val completion = importState.completionId
        if (completion != null && completion != lastImportCompletion) {
            lastImportCompletion = completion
            revision++
            if (isWorkspace) {
                onCategoryChanged(ObservatoryMediaCategory.RECENT)
            }
        }
    }
    LaunchedEffect(batchState.readyId) {
        if (batchState.readyId == null) return@LaunchedEffect
        val archive = batchState.archive
        batchTask.acknowledge()
        if (archive == null) return@LaunchedEffect
        if (batchState.share) shareFiles(listOf(archive))
        else createArchive.launch("Indigo-captures.zip")
    }

    val listing by produceState<Pair<ObservatoryMediaCategory, List<ObservatoryMediaItem>>?>(
        initialValue = null,
        remoteActive,
        category,
        searchQuery,
        revision,
        excludeFile,
        externalRefreshKey,
        sequences,
        importState.revision
    ) {
        if (remoteActive) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val needle = searchQuery.trim()
            if (category == ObservatoryMediaCategory.TRASH) {
                val items = trashDir?.listFiles().orEmpty()
                    .filter { file ->
                        !file.name.startsWith('.') &&
                            !file.extension.equals("json", true) &&
                            !file.name.endsWith(".fits.hdr", true) && !file.name.endsWith(".solve.txt", true)
                    }
                    .sortedByDescending(File::lastModified)
                    .filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
                    .map { file ->
                        ObservatoryMediaItem(
                            id = file.absolutePath,
                            name = file.name,
                            kind = if (file.isDirectory) "FITS" else file.extension.uppercase(),
                            sizeBytes = file.length(),
                            modifiedMs = file.lastModified(),
                            expiresAtMs = MediaTrash.expiresAtUtcMs(file),
                            scope = "trash"
                        )
                    }
                category to items
            } else {
                val mapped = nativeCategoryFor(category)
                val items = MediaLibrary.browse(recordingsDir, capturesDir, mapped, excludeFile)
                    .filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
                    .map { info ->
                        ObservatoryMediaItem(
                            id = info.file.absolutePath,
                            name = info.name,
                            kind = info.format,
                            sizeBytes = info.size,
                            modifiedMs = info.modifiedMs ?: info.file.lastModified(),
                            scope = if (info.file.isDirectory) MEDIA_FITS_SEQUENCE_SCOPE
                            else category.name.lowercase()
                        )
                    }
                val groups = MediaLibrary.browseSequences(sequences?.index, mapped)
                    .filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
                    .map { it.mediaItem() }
                category to if (groups.isEmpty()) items else (items + groups)
                    .sortedWith(compareByDescending<ObservatoryMediaItem> { it.modifiedMs }.thenBy { it.name })
            }
        }
        // A reload can produce a structurally identical list after an in-place rewrite.
        thumbnailRefresh++
    }

    val remoteExpectedScope = if (category == ObservatoryMediaCategory.TRASH) {
        "trash"
    } else {
        remoteLibraryScopeFor(category)
    }
    val remoteSource = if (category == ObservatoryMediaCategory.TRASH) remoteTrash else remoteFiles
    val remoteLoaded = remoteCanRead && remoteSource.loaded &&
        (remoteSource.scope == null || remoteSource.scope == remoteExpectedScope)
    val remoteLoading = remoteCanRead && !remoteLoaded
    val remoteItems = remember(
        remoteActive,
        remoteCanRead,
        category,
        searchQuery,
        remoteSource.scope,
        remoteSource.files
    ) {
        if (!remoteCanRead || remoteSource.scope != remoteExpectedScope) {
            emptyList()
        } else {
            val needle = searchQuery.trim()
            remoteSource.files
                // The legacy file picker has no access to the shared private history reader.
                .filterNot { it.scope == MEDIA_SEQUENCE_GROUP_SCOPE || it.kind.equals("SEQUENCE", true) }
                .filter { entry ->
                    category == ObservatoryMediaCategory.TRASH ||
                        remoteKindMatches(category, entry.kind)
                }
                .filter { entry -> needle.isEmpty() || entry.name.contains(needle, ignoreCase = true) }
                .map { entry ->
                    val kind = entry.kind.uppercase().ifBlank {
                        entry.name.substringAfterLast('.', "").uppercase()
                    }
                    ObservatoryMediaItem(
                        id = entry.id,
                        name = entry.name,
                        kind = kind,
                        sizeBytes = entry.size,
                        modifiedMs = entry.modifiedMs,
                        expiresAtMs = entry.expiresAtMs,
                        contentRevision = entry.contentRevision,
                        scope = if (category == ObservatoryMediaCategory.TRASH) "trash" else entry.scope
                    )
                }
        }
    }
    val localLoaded = !remoteActive && listing?.first == category
    val localItems = if (localLoaded) listing?.second.orEmpty() else emptyList()
    val sourceItems = if (remoteActive) remoteItems else localItems
    val loading = if (remoteActive) remoteLoading else !localLoaded
    val loaded = if (remoteActive) remoteLoaded else localLoaded
    val remoteEntriesById = remember(remoteFiles.files) {
        remoteFiles.files.associateBy { it.id }
    }

    LaunchedEffect(
        remoteActive,
        remoteCanRead,
        category,
        searchQuery,
        revision,
        externalRefreshKey,
        remoteState.controlEpoch
    ) {
        val client = remoteClient ?: return@LaunchedEffect
        if (!remoteActive || !remoteCanRead) return@LaunchedEffect
        if (category == ObservatoryMediaCategory.TRASH) {
            client.refreshTrashList(query = searchQuery)
        } else {
            client.refreshFileList(
                fileScope = remoteLibraryScopeFor(category),
                query = searchQuery,
                offset = 0,
                limit = 200
            )
        }
    }

    val importBusy = if (remoteActive) remoteImporting else importState.busy
    val importError = importErrorMessage(
        context,
        if (remoteActive) remoteImportError else importState.error
    )
    val importRevision = if (remoteActive) remoteImportRevision else importState.revision
    val batchArchiveBusy = batchState.archive != null && !batchState.share
    val batchBusy = batchState.busy || batchArchiveBusy
    val busy = mutating || batchBusy
    val isTrash = category == ObservatoryMediaCategory.TRASH
    val sourceError = when {
        remoteActive -> if (remoteCanRead) remoteSource.error else null
        fileUnavailable -> context.getString(R.string.media_file_unavailable)
        else -> null
    }
    val canLocalImport = !remoteActive
    val canRemoteImport = remoteActive && remoteCanImport
    val canShare = !remoteActive
    val canEdit = !remoteActive
    val canPostStack = !remoteActive && onPostStackFile != null
    val canTrash = if (remoteActive) remoteCanTrash else trashDir != null
    val canRestoreTrash = if (remoteActive) remoteCanTrash else trashDir != null
    val canEmptyTrash = if (remoteActive) remoteCanTrash else trashDir != null
    val canSelectMultiple = if (remoteActive) remoteCanRead else true
    val remoteReadOnly = remoteActive && !remoteCanRead
    val sessionPhase = when {
        !remoteActive -> ObservatorySessionPhase.CONNECTED
        remoteState.phase == RemoteClientPhase.RECONNECTING -> ObservatorySessionPhase.RECONNECTING
        remoteState.phase == RemoteClientPhase.CONNECTED -> ObservatorySessionPhase.CONNECTED
        else -> ObservatorySessionPhase.DISCONNECTED
    }
    val mediaState = ObservatoryMediaUi(
        loading = loading,
        loaded = loaded,
        category = category,
        query = searchQuery,
        total = sourceItems.size,
        items = if (!isTrash) sourceItems else emptyList(),
        trashItems = if (isTrash) sourceItems else emptyList(),
        error = sourceError,
        importBusy = importBusy,
        importError = importError,
        importRevision = importRevision,
        thumbnailRefresh = if (remoteActive) revision.toLong() else thumbnailRefresh,
        canImport = if (remoteActive) canRemoteImport else canLocalImport,
        canShare = canShare,
        canEdit = canEdit,
        canPostStack = canPostStack,
        postStackKinds = setOf("SER", "PSER", "FIT", "FITS"),
        canPlateSolve = !remoteActive && onPlateSolveFile != null,
        canDownload = false
    )
    val sessionState = ObservatorySessionUi(
        phase = sessionPhase,
        role = if (remoteActive) ObservatoryRole.CONTROL else ObservatoryRole.HOST,
        control = ObservatoryControlUi(
            isController = if (remoteActive) remoteState.isController else true,
            heldByOther = remoteActive && !remoteState.isController
        ),
        capabilities = ObservatoryCapabilities(
            filesRead = if (remoteActive) remoteCanRead else true,
            filesWrite = if (remoteActive) remoteCanTrash else true,
            filesImport = if (remoteActive) remoteCanImport else true,
            filesDownload = remoteActive && remoteCanRead,
            imageEdit = !remoteActive,
            postStack = !remoteActive && onPostStackFile != null,
            plateSolve = if (remoteActive) remoteCanSolve else onPlateSolveFile != null || onPlateSolve != null
        ),
        media = mediaState
    )

    fun performMoveManyToTrash(items: List<ObservatoryMediaItem>) {
        if (busy || items.isEmpty() || items.any(::mediaItemIsSequenceGroup)) return
        batchFailed = false
        batchFailedCount = null
        if (remoteActive) {
            val client = remoteClient ?: return
            if (!remoteCanTrash) return
            mutating = true
            scope.launch {
                var failed = 0
                try {
                    for (item in items) {
                        try {
                            client.deleteRemoteFile(item.id)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            failed++
                        }
                    }
                } finally {
                    mutating = false
                    batchFailed = failed > 0
                    batchFailedCount = failed.takeIf { it > 0 }
                    revision++
                }
            }
            return
        }
        val trash = trashDir ?: return
        mutating = true
        scope.launch {
            var failed = 0
            try {
                failed = withContext(Dispatchers.IO) {
                    var failures = 0
                    for (item in items) {
                        val file = File(item.id)
                        if (!MediaTrash.move(file, trash, isProtected, recipeStore)) {
                            failures++
                        }
                    }
                    failures
                }
            } finally {
                mutating = false
                batchFailed = failed > 0
                batchFailedCount = failed.takeIf { it > 0 }
                revision++
            }
        }
    }

    fun performRestoreManyFromTrash(items: List<ObservatoryMediaItem>) {
        if (busy || items.isEmpty() || items.any(::mediaItemIsSequenceGroup)) return
        batchFailed = false
        batchFailedCount = null
        if (remoteActive) {
            val client = remoteClient ?: return
            if (!remoteCanTrash) return
            mutating = true
            scope.launch {
                var failed = 0
                try {
                    for (item in items) {
                        try {
                            client.restoreRemoteFile(item.id)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            failed++
                        }
                    }
                } finally {
                    mutating = false
                    batchFailed = failed > 0
                    batchFailedCount = failed.takeIf { it > 0 }
                    revision++
                }
            }
            return
        }
        mutating = true
        scope.launch {
            var failed = 0
            try {
                failed = withContext(Dispatchers.IO) {
                    var failures = 0
                    for (item in items) {
                        val file = File(item.id)
                        val format = item.kind.uppercase()
                        val fallback = when (format) {
                            "SER", "PSER", "MP4" -> recordingsDir?.resolve(format)
                            "FIT", "FITS" -> {
                                val root = if (item.name.startsWith("stack-", true)) capturesDir
                                else recordingsDir
                                root?.resolve("FITS")
                            }
                            else -> capturesDir?.resolve("JPG")
                        }
                        if (fallback == null || !MediaTrash.restore(
                                file,
                                fallback,
                                listOfNotNull(recordingsDir, capturesDir),
                                isProtected,
                                recipeStore
                            )
                        ) {
                            failures++
                        }
                    }
                    failures
                }
            } finally {
                mutating = false
                batchFailed = failed > 0
                batchFailedCount = failed.takeIf { it > 0 }
                revision++
            }
        }
    }

    fun performDeleteManyFromTrash(items: List<ObservatoryMediaItem>) {
        if (busy || items.isEmpty() || items.any(::mediaItemIsSequenceGroup)) return
        batchFailed = false
        batchFailedCount = null
        if (remoteActive) {
            val client = remoteClient ?: return
            if (!remoteCanTrash) return
            mutating = true
            scope.launch {
                var failed = 0
                try {
                    for (item in items) {
                        try {
                            client.deleteRemoteTrashFile(item.id)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            failed++
                        }
                    }
                } finally {
                    mutating = false
                    batchFailed = failed > 0
                    batchFailedCount = failed.takeIf { it > 0 }
                    revision++
                }
            }
            return
        }
        mutating = true
        scope.launch {
            var failed = 0
            try {
                failed = withContext(Dispatchers.IO) {
                    items.count { item -> !MediaTrash.delete(File(item.id)) }
                }
            } finally {
                mutating = false
                batchFailed = failed > 0
                batchFailedCount = failed.takeIf { it > 0 }
                revision++
            }
        }
    }

    val mediaActions = object : ObservatoryMediaActions {
        override fun load(nextCategory: ObservatoryMediaCategory, nextQuery: String) {
            onCategoryChanged(nextCategory)
            searchQuery = nextQuery
            revision++
        }

        override fun selectCategory(nextCategory: ObservatoryMediaCategory) {
            onCategoryChanged(nextCategory)
            searchQuery = ""
            revision++
            if (nextCategory == ObservatoryMediaCategory.TRASH) onRetry()
        }

        override fun setQuery(nextQuery: String) {
            searchQuery = nextQuery
            revision++
        }

        override fun refresh() {
            onRetry()
            revision++
        }

        override fun refreshTrash() {
            revision++
        }

        override fun sequenceHistory(item: ObservatoryMediaItem): SequenceCaptureHistorySource? =
            if (remoteActive) null else sequences?.history(item)

        override fun openItem(item: ObservatoryMediaItem) {
            if (mediaItemIsSequenceGroup(item)) return
            if (remoteActive) {
                val entry = remoteEntriesById[item.id] ?: return
                if (!remoteCanRead) return
                onOpenRemote(entry)
            } else {
                val file = File(item.id)
                if (openMp4Externally && item.kind.equals("MP4", ignoreCase = true)) {
                    openMp4(context, file)
                } else {
                    onOpenLocal(
                        VideoFileInfo(
                            file = file,
                            name = item.name,
                            size = item.sizeBytes,
                            format = item.kind,
                            modifiedMs = item.modifiedMs
                        ),
                        nativeCategoryFor(category)
                    )
                }
            }
        }

        override suspend fun thumbnailRevision(item: ObservatoryMediaItem): String? {
            if (remoteActive || !mediaItemIsFile(item)) return item.contentRevision
            return withContext(Dispatchers.IO) { File(item.id).mediaDisplayRevision() }
        }

        override suspend fun loadThumbnail(item: ObservatoryMediaItem, sizePx: Int): ImageBitmap? {
            if (mediaItemIsSequenceGroup(item)) {
                return if (remoteActive) null else sequences?.cover(context, item, sizePx)
            }
            if (!mediaItemIsFile(item)) return null
            return if (remoteActive) {
                val client = remoteClient ?: return null
                if (!remoteCanRead) return null
                val bytes = client.fetchFileThumbnail(item.id, sizePx, item.contentRevision) ?: return null
                MediaThumbnailLoader.decodeSquareThumbnailBytes(bytes, sizePx)
            } else {
                MediaThumbnailLoader.loadSquareThumbnail(context, File(item.id), sizePx, item.contentRevision)
            }
        }

        override fun importMedia() {
            if (importBusy) return
            if (!remoteActive && onImport != null) onImport?.invoke()
            else importPicker.launch(arrayOf("*/*"))
        }

        override fun cancelImport() {
            if (remoteActive) {
                remoteImportJob?.cancel()
                remoteImportJob = null
                remoteImporting = false
            } else {
                importer.cancel()
            }
        }

        override fun rename(item: ObservatoryMediaItem, stem: String) {
            if (mediaItemIsSequenceGroup(item)) return
            if (busy || stem.isBlank() || mediaItemIsDirectory(item)) return
            if (remoteActive && !remoteCanTrash) return
            if (!remoteActive && !File(item.id).isFile) return
            mutating = true
            scope.launch {
                try {
                    if (remoteActive) {
                        val client = remoteClient ?: return@launch
                        client.renameRemoteFile(item.id, stem)
                    } else {
                        val file = File(item.id)
                        withContext(Dispatchers.IO) {
                            val indexed = MediaLibrary.list(
                                recordingsDir,
                                capturesDir,
                                MediaCategory.RECENT,
                                excludeFile
                            )
                            MediaRename.rename(file, stem, indexed, recipeStore, isProtected)
                        }
                        onRetry()
                    }
                    revision++
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    Toast.makeText(
                        context,
                        renameErrorMessage(context, failure),
                        Toast.LENGTH_LONG
                    ).show()
                } finally {
                    mutating = false
                }
            }
        }

        override fun moveToTrash(item: ObservatoryMediaItem) {
            performMoveManyToTrash(listOf(item))
        }

        override fun restoreFromTrash(item: ObservatoryMediaItem) {
            performRestoreManyFromTrash(listOf(item))
        }

        override fun deleteFromTrash(item: ObservatoryMediaItem) {
            performDeleteManyFromTrash(listOf(item))
        }

        override fun share(item: ObservatoryMediaItem) {
            if (mediaItemIsSequenceGroup(item)) return
            if (remoteActive || mediaItemIsDirectory(item)) return
            val file = File(item.id)
            if (!file.isFile) {
                Toast.makeText(context, R.string.media_share_failed, Toast.LENGTH_LONG).show()
                return
            }
            shareFailed = false
            shareFiles(listOf(file))
        }

        override fun edit(item: ObservatoryMediaItem) {
            if (remoteActive) return
            if (mediaItemIsSequenceGroup(item)) return
            val file = File(item.id)
            val nativeCategory = nativeCategoryFor(category)
            if (file.isFile && mediaItemIsFile(item) && mediaKindSupportsClientEdit(item.kind)) {
                onEditFile(file, nativeCategory)
            } else {
                onOpenLocal(
                    VideoFileInfo(
                        file = file,
                        name = item.name,
                        size = item.sizeBytes,
                        format = item.kind,
                        modifiedMs = item.modifiedMs
                    ),
                    nativeCategory
                )
            }
        }

        override fun postStack(item: ObservatoryMediaItem) {
            if (remoteActive || mediaItemIsSequenceGroup(item)) return
            if (item.kind.uppercase() !in setOf("SER", "PSER", "FIT", "FITS")) return
            if (onPostStackFile != null) onPostStackFile(File(item.id))
        }

        override fun plateSolve(item: ObservatoryMediaItem) {
            if (remoteActive || !mediaItemSupportsPlateSolve(item)) return
            val file = File(item.id)
            if (file.isFile && onPlateSolveFile != null) onPlateSolveFile(file)
        }

        override fun solarReconstruct(item: ObservatoryMediaItem) {
            if (remoteActive || mediaItemIsSequenceGroup(item) || !item.kind.equals("SER", ignoreCase = true)) return
            onSolarScanFile?.invoke(File(item.id))
        }

        override fun openCamera() {
            onCamera?.invoke()
        }

        override fun goBack() {
            onBack?.invoke()
        }

        override fun closeViewer() {
            onBack?.invoke()
        }
    }

    val libraryActions = object : ObservatoryMediaLibraryActions {
        override fun shareMany(items: List<ObservatoryMediaItem>) {
            if (remoteActive || busy || items.isEmpty() || items.any(::mediaItemIsSequenceGroup)) return
            shareFailed = false
            batchFailed = false
            batchFailedCount = null
            val files = items.map { File(it.id) }
            if (files.any { it.isDirectory }) {
                batchTask.prepare(items.map(::itemToFileInfo), share = true)
            } else {
                shareFiles(files)
            }
        }

        override fun exportMany(items: List<ObservatoryMediaItem>) {
            if (remoteActive || busy || items.isEmpty() || items.any(::mediaItemIsSequenceGroup)) return
            shareFailed = false
            batchFailed = false
            batchFailedCount = null
            batchTask.prepare(items.map(::itemToFileInfo), share = false)
        }

        override fun moveManyToTrash(items: List<ObservatoryMediaItem>) {
            performMoveManyToTrash(items)
        }

        override fun restoreManyFromTrash(items: List<ObservatoryMediaItem>) {
            performRestoreManyFromTrash(items)
        }

        override fun deleteManyFromTrash(items: List<ObservatoryMediaItem>) {
            performDeleteManyFromTrash(items)
        }

        override fun reviewFrames(item: ObservatoryMediaItem) {
            if (remoteActive || mediaItemIsSequenceGroup(item)) return
            onReviewFrames?.invoke(File(item.id))
        }

        override fun openPostStack() {
            if (!remoteActive) onPostStack?.invoke()
        }

        override fun openPlateSolve() {
            if (!remoteActive || remoteCanSolve) onPlateSolve?.invoke()
        }

        override fun cancelBatch() {
            batchTask.cancel()
        }
    }

    val extras = ObservatoryMediaLibraryExtras(
        canSelectMultiple = canSelectMultiple && loaded,
        canBatchShare = canShare,
        canBatchExport = canShare,
        canBatchTrash = canTrash,
        canRestoreAllTrash = canRestoreTrash && !remoteReadOnly,
        canEmptyTrash = canEmptyTrash && !remoteReadOnly,
        canReviewFramesFor = { item ->
            if (remoteActive || onReviewFrames == null) {
                false
            } else {
                val format = item.kind.uppercase()
                format == "SER" || format == "PSER" ||
                    (format == "FITS" && trashDir != null && mediaItemIsDirectory(item))
            }
        },
        canSolarReconstruct = !remoteActive && onSolarScanFile != null,
        canOpenTrash = canTrash,
        canOpenStack = !remoteActive && onPostStack != null,
        canOpenPlateSolve = if (remoteActive) remoteCanSolve else onPlateSolve != null,
        canOpenCamera = onCamera != null,
        busy = busy,
        batchBusy = batchBusy,
        batchCompleted = batchState.completed,
        batchTotal = batchState.total,
        batchFailed = batchState.error || shareFailed || batchFailed,
        batchFailedCount = batchFailedCount,
        batchSaved = batchState.saved
    )

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            ObservatoryMediaScreen(
                state = sessionState,
                actions = ObservatoryActions(media = mediaActions),
                modifier = Modifier.fillMaxSize(),
                extras = extras,
                libraryActions = libraryActions,
                onBack = if (isWorkspace) null else onBack,
                listState = listState
            )
        }
    }
}

private fun itemToFileInfo(item: ObservatoryMediaItem): VideoFileInfo = VideoFileInfo(
    file = File(item.id),
    name = item.name,
    size = item.sizeBytes,
    format = item.kind,
    modifiedMs = item.modifiedMs
)

private fun observatoryCategoryFor(category: MediaCategory): ObservatoryMediaCategory = when (category) {
    MediaCategory.RECENT -> ObservatoryMediaCategory.RECENT
    MediaCategory.PHOTOS, MediaCategory.JPG, MediaCategory.FITS -> ObservatoryMediaCategory.PHOTOS
    MediaCategory.VIDEOS, MediaCategory.SER_PSER, MediaCategory.MP4 -> ObservatoryMediaCategory.VIDEOS
    MediaCategory.STACK_RESULTS -> ObservatoryMediaCategory.STACK_RESULTS
}

private fun nativeCategoryFor(category: ObservatoryMediaCategory): MediaCategory = when (category) {
    ObservatoryMediaCategory.RECENT -> MediaCategory.RECENT
    ObservatoryMediaCategory.PHOTOS -> MediaCategory.PHOTOS
    ObservatoryMediaCategory.VIDEOS -> MediaCategory.VIDEOS
    ObservatoryMediaCategory.STACK_RESULTS -> MediaCategory.STACK_RESULTS
    ObservatoryMediaCategory.TRASH -> MediaCategory.RECENT
}

internal fun observatoryCategoryForInitial(category: MediaCategory): ObservatoryMediaCategory =
    observatoryCategoryFor(category)

internal fun remoteLibraryScopeFor(category: ObservatoryMediaCategory): String = when (category) {
    ObservatoryMediaCategory.RECENT -> "all"
    ObservatoryMediaCategory.PHOTOS -> "captures"
    ObservatoryMediaCategory.VIDEOS -> "recordings"
    ObservatoryMediaCategory.STACK_RESULTS -> "stack"
    ObservatoryMediaCategory.TRASH -> "trash"
}

private fun remoteKindMatches(category: ObservatoryMediaCategory, kind: String): Boolean {
    val normalized = kind.uppercase()
    return when (category) {
        ObservatoryMediaCategory.RECENT -> true
        ObservatoryMediaCategory.PHOTOS -> normalized in setOf("JPG", "JPEG", "PNG")
        ObservatoryMediaCategory.VIDEOS -> normalized in setOf("SER", "PSER", "MP4")
        ObservatoryMediaCategory.STACK_RESULTS -> normalized in setOf("JPG", "JPEG", "PNG", "FIT", "FITS")
        ObservatoryMediaCategory.TRASH -> true
    }
}

private fun importErrorMessage(
    context: Context,
    reason: ExternalMediaImportError?
): String? = reason?.let {
    context.getString(
        when (it) {
            ExternalMediaImportError.MISSING_FILE -> R.string.external_media_missing
            ExternalMediaImportError.UNSUPPORTED -> R.string.external_media_unsupported
            ExternalMediaImportError.READ_PERMISSION -> R.string.external_media_permission
            ExternalMediaImportError.NO_SPACE -> R.string.external_media_space
            ExternalMediaImportError.TOO_LARGE -> R.string.external_media_large
            ExternalMediaImportError.INVALID_FILE -> R.string.external_media_invalid
            ExternalMediaImportError.COPY_FAILED -> R.string.external_media_copy_failed
        }
    )
}

private fun renameErrorMessage(context: Context, failure: Throwable): String =
    context.getString(
        when (failure.message) {
            "name_empty", "name_invalid", "name_too_long", "name_exists" ->
                R.string.media_rename_invalid
            MediaRename.BUSY -> R.string.media_rename_busy
            else -> R.string.media_rename_failed
        }
    )
