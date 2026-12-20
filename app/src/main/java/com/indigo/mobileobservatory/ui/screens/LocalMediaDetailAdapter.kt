package com.indigo.mobileobservatory.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.media.MediaEditRecipe
import com.indigo.mobileobservatory.media.MediaEditRecipeStore
import com.indigo.mobileobservatory.media.MediaImageEditSettings
import com.indigo.mobileobservatory.media.MediaImageEditing
import com.indigo.mobileobservatory.media.MediaImageExportFormat
import com.indigo.mobileobservatory.media.MediaImageEditViewModel
import com.indigo.mobileobservatory.media.MediaImageMemory
import com.indigo.mobileobservatory.media.MediaLineage
import com.indigo.mobileobservatory.media.PreparedMediaImage
import com.indigo.mobileobservatory.media.StillFitsInspection
import com.indigo.mobileobservatory.media.StillFitsMetadata
import com.indigo.mobileobservatory.recording.MediaCategory
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.recording.SERReader
import com.indigo.mobileobservatory.recording.VideoFileInfo
import com.indigo.mobileobservatory.stacking.StackBitmap
import com.indigo.mobileobservatory.stacking.StackFitsPreview
import com.indigo.mobileobservatory.stacking.StackFitsReader
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.util.FileLogger
import com.indigo.mobileobservatory.util.FitsDisplayStretch
import com.indigo.mobileobservatory.util.FitsHeaderParser
import com.indigo.mobileobservatory.util.FitsIntegerPreview
import com.indigo.mobileobservatory.util.FitsIntegerPreviewDecoder
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun LocalMediaDetailHost(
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
    onViewExported: (File) -> Unit = {},
    detached: Boolean = false,
    startInEdit: Boolean = false,
    onStartInEditConsumed: () -> Unit = {}
) {
    val isImage = fileInfo.format.equals("JPG", true) ||
        fileInfo.format.equals("JPEG", true) ||
        fileInfo.format.equals("PNG", true) ||
        fileInfo.format.equals("FIT", true) ||
        fileInfo.format.equals("FITS", true)
    LaunchedEffect(fileInfo, startInEdit, isImage) {
        if (startInEdit && !isImage) onStartInEditConsumed()
    }
    when {
        isImage -> LocalImageDetailHost(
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
            detached = detached,
            onExported = onImageExported,
            onViewExported = onViewExported,
            startInEdit = startInEdit,
            onStartInEditConsumed = onStartInEditConsumed
        )
        fileInfo.format.equals("MP4", true) -> LocalMp4DetailHost(
            fileInfo = fileInfo,
            onBack = onNavigateUp ?: onBack,
            externalUp = onNavigateUp != null,
            waitingForMediaLease = waitingForMediaLease,
            deletingFile = deletingFile,
            onDelete = onDelete,
            detached = detached
        )
        else -> LocalFrameDetailHost(
            fileInfo = fileInfo,
            onBack = onNavigateUp ?: onBack,
            externalUp = onNavigateUp != null,
            waitingForMediaLease = waitingForMediaLease,
            deletingFile = deletingFile,
            onStackFile = onStackFile,
            onSolarScanFile = onSolarScanFile,
            onDelete = onDelete,
            detached = detached
        )
    }
}

private fun localMediaItem(fileInfo: VideoFileInfo): ObservatoryMediaItem =
    ObservatoryMediaItem(
        id = fileInfo.file.absolutePath,
        name = fileInfo.name,
        kind = fileInfo.format.ifBlank { fileInfo.file.extension.uppercase() },
        sizeBytes = fileInfo.size.takeIf { it > 0L } ?: fileInfo.file.length(),
        modifiedMs = fileInfo.modifiedMs?.takeIf { it > 0L } ?: fileInfo.file.lastModified()
    )

@Composable
private fun localDetailModifier() = Modifier
    .fillMaxSize()
    .verticalScroll(rememberScrollState())
    .padding(horizontal = 12.dp, vertical = 8.dp)

@Composable
private fun LocalMp4DetailHost(
    fileInfo: VideoFileInfo,
    onBack: () -> Unit,
    externalUp: Boolean,
    waitingForMediaLease: Boolean,
    deletingFile: Boolean,
    onDelete: () -> Unit,
    detached: Boolean
) {
    val context = LocalContext.current
    LaunchedEffect(fileInfo.file) { openMp4(context, fileInfo.file) }
    val ui = ObservatoryMediaDetailUi(
        item = localMediaItem(fileInfo),
        readAllowed = true,
        canControl = true,
        externalUp = externalUp,
        availability = MediaPreviewAvailability.READY,
        externalPlayback = true,
        canDelete = !detached,
        waitingForMediaLease = waitingForMediaLease,
        deleting = deletingFile
    )
    val leaveDetail: () -> Unit = onBack
    val deleteDetail: () -> Unit = onDelete
    val actions = object : ObservatoryMediaDetailActions {
        override fun onBack() = leaveDetail()
        override fun onExternalPlay() = openMp4(context, fileInfo.file)
        override fun onDelete() = deleteDetail()
    }
    ObservatoryMediaDetailScreen(
        ui = ui,
        actions = actions,
        modifier = localDetailModifier()
    )
}

@Composable
private fun LocalFrameDetailHost(
    fileInfo: VideoFileInfo,
    onBack: () -> Unit,
    externalUp: Boolean,
    waitingForMediaLease: Boolean,
    deletingFile: Boolean,
    onStackFile: ((File) -> Unit)?,
    onSolarScanFile: ((File) -> Unit)?,
    onDelete: () -> Unit,
    detached: Boolean
) {
    val context = LocalContext.current
    val reader = remember(fileInfo) { SERReader(fileInfo.file) }
    var isOpened by remember(fileInfo) { mutableStateOf(false) }
    var openFinished by remember(fileInfo) { mutableStateOf(false) }
    var isPlaying by remember(fileInfo) { mutableStateOf(false) }
    var currentFrame by rememberSaveable(fileInfo.file.absolutePath) { mutableIntStateOf(0) }
    var bitmap by remember(fileInfo) { mutableStateOf<Bitmap?>(null) }
    val scope = rememberCoroutineScope()
    var playJob by remember(fileInfo) { mutableStateOf<Job?>(null) }
    var seekJob by remember(fileInfo) { mutableStateOf<Job?>(null) }
    var openJob by remember(fileInfo) { mutableStateOf<Job?>(null) }
    var readerClosed by remember(fileInfo) { mutableStateOf(false) }
    var navigationJob by remember(fileInfo) { mutableStateOf<Job?>(null) }
    var navigationPending by remember(fileInfo) { mutableStateOf(false) }
    var totalFrames by remember(fileInfo) { mutableIntStateOf(0) }
    var pendingAutoPlay by rememberSaveable(fileInfo.file.absolutePath) { mutableStateOf(true) }

    LaunchedEffect(fileInfo) {
        openJob = scope.launch(Dispatchers.IO) {
            try {
                val opened = reader.open()
                withContext(Dispatchers.Main) {
                    if (!readerClosed) {
                        isOpened = opened
                        openFinished = true
                    }
                }
                if (opened && isActive && !readerClosed) {
                    withContext(Dispatchers.Main) {
                        totalFrames = reader.header?.frameCount ?: 0
                    }
                    val bmp = reader.readPreviewBitmap(
                        currentFrame.coerceIn(0, (totalFrames - 1).coerceAtLeast(0))
                    ) { ensureActive() }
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

    DisposableEffect(fileInfo) {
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
                if (!readerClosed) action()
            } finally {
                navigationPending = false
            }
        }
    }

    fun seekTo(frame: Int) {
        if (readerClosed || totalFrames <= 0) return
        val target = frame.coerceIn(0, (totalFrames - 1).coerceAtLeast(0))
        currentFrame = target
        seekJob?.cancel()
        seekJob = scope.launch(Dispatchers.IO) {
            if (readerClosed) return@launch
            try {
                val bmp = reader.readPreviewBitmap(target) { ensureActive() } ?: return@launch
                if (readerClosed || !isActive) return@launch
                withContext(Dispatchers.Main) {
                    if (!readerClosed) bitmap = bmp
                }
            } catch (_: CancellationException) {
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
            if (currentFrame >= totalFrames - 1) currentFrame = 0
            pendingAutoPlay = false
            isPlaying = true
            val job = scope.launch(start = CoroutineStart.LAZY) {
                val self = coroutineContext[Job]
                try {
                    val ts = withContext(Dispatchers.IO) { reader.frameTimestamps }
                    val maxDisplayFps = 30
                    val minDisplayIntervalMs = 1000L / maxDisplayFps
                    val playStart = System.currentTimeMillis()
                    val startFrame = currentFrame
                    val startTick = if (ts != null && startFrame < ts.size) ts[startFrame] else 0L
                    while (isActive && isPlaying && !readerClosed && currentFrame < totalFrames - 1) {
                        val wallElapsed = System.currentTimeMillis() - playStart
                        val nextFrame: Int
                        if (ts != null && startTick > 0 && ts.size == totalFrames) {
                            val targetTick = startTick + wallElapsed * 10_000L
                            var f = currentFrame + 1
                            while (f < totalFrames - 1 && f < ts.size && ts[f] < targetTick) f++
                            if (f < ts.size && ts[f] > targetTick && f > currentFrame + 1) f--
                            nextFrame = f.coerceAtMost(totalFrames - 1)
                        } else {
                            nextFrame = currentFrame + 1
                        }
                        if (nextFrame <= currentFrame || nextFrame >= totalFrames) {
                            delay(minDisplayIntervalMs)
                            continue
                        }
                        val renderStart = System.currentTimeMillis()
                        if (!readerClosed) {
                            val bmp = withContext(Dispatchers.IO) {
                                reader.readPreviewBitmap(nextFrame) { ensureActive() }
                            }
                            if (bmp != null && !readerClosed) {
                                currentFrame = nextFrame
                                bitmap = bmp
                            }
                        }
                        val renderTime = System.currentTimeMillis() - renderStart
                        delay((minDisplayIntervalMs - renderTime).coerceAtLeast(1))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                } finally {
                    withContext(NonCancellable) {
                        if (playJob === self) {
                            playJob = null
                            isPlaying = false
                        }
                    }
                }
            }
            playJob = job
            job.start()
        }
    }

    val pageVisible = rememberPageForeground()
    LaunchedEffect(pageVisible) {
        if (!pageVisible) {
            isPlaying = false
            pendingAutoPlay = false
            playJob?.cancel()
        }
    }
    LaunchedEffect(isOpened, pendingAutoPlay, pageVisible) {
        if (pageVisible && isOpened && pendingAutoPlay && totalFrames > 1) {
            pendingAutoPlay = false
            togglePlay()
        }
    }

    val metadataText = if (isOpened && !readerClosed) {
        val h = reader.header
        val recFps = reader.recordedFps
        val fpsStr = if (recFps > 0) " %.0ffps".format(recFps) else ""
        "${h?.width}x${h?.height} ${h?.pixelDepth}bit ${h?.frameCount}f$fpsStr" +
            if (h?.isPSER == true) " PSER" else " SER"
    } else ""
    val previewError = if (openFinished && !isOpened) {
        context.getString(R.string.failed_to_open_file)
    } else null
    val kind = fileInfo.format.uppercase()
    val ui = ObservatoryMediaDetailUi(
        item = localMediaItem(fileInfo),
        readAllowed = true,
        canControl = true,
        externalUp = externalUp,
        availability = MediaPreviewAvailability.READY,
        image = bitmap?.asImageBitmap(),
        imageDescription = context.getString(R.string.frame_desc, currentFrame),
        frameIndex = currentFrame,
        frameCount = totalFrames.coerceAtLeast(1),
        playing = isPlaying,
        canPlay = totalFrames > 1 && !readerClosed,
        loading = bitmap == null && !(openFinished && !isOpened),
        previewError = previewError,
        previewProblem = if (previewError != null) MediaProblem.GENERAL else MediaProblem.NONE,
        metadata = ObservatoryMediaMetadataUi(summary = metadataText),
        canPostStack = !detached && onStackFile != null && kind in setOf("SER", "PSER"),
        canSolarScan = !detached && onSolarScanFile != null && kind == "SER",
        canDelete = !detached,
        waitingForMediaLease = waitingForMediaLease,
        deleting = deletingFile
    )
    val leaveDetail: () -> Unit = onBack
    val deleteDetail: () -> Unit = onDelete
    val actions = object : ObservatoryMediaDetailActions {
        override fun onBack() = closeThen(leaveDetail)
        override fun onTogglePlay() {
            if (!readerClosed && totalFrames > 1) togglePlay()
        }
        override fun onSeek(index: Int) = seekTo(index)
        override fun onStep(delta: Int) =
            seekTo(stepMediaFrame(currentFrame, totalFrames, delta))
        override fun onPostStack() {
            onStackFile?.let { callback -> pauseThen { callback(fileInfo.file) } }
        }
        override fun onSolarScan() {
            onSolarScanFile?.let { callback -> pauseThen { callback(fileInfo.file) } }
        }
        override fun onDelete() = closeThen(deleteDetail)
    }
    ObservatoryMediaDetailScreen(
        ui = ui,
        actions = actions,
        modifier = localDetailModifier()
    )
}

@Composable
private fun LocalImageDetailHost(
    fileInfo: VideoFileInfo,
    capturesDir: File?,
    recordingsDir: File?,
    excludeFile: File?,
    onBack: () -> Unit,
    onSolve: () -> Unit,
    onDelete: () -> Unit,
    waitingForMediaLease: Boolean,
    deletingFile: Boolean,
    onRename: (File) -> Unit,
    remoteRename: (suspend (String) -> Unit)?,
    onReleaseRenameLease: () -> Unit,
    onReacquireRenameLease: () -> Unit,
    externalUp: Boolean,
    detached: Boolean,
    onExported: () -> Unit,
    onViewExported: (File) -> Unit,
    startInEdit: Boolean,
    onStartInEditConsumed: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sourceBitmap by remember(fileInfo) { mutableStateOf<Bitmap?>(null) }
    var bitmap by remember(fileInfo) { mutableStateOf<Bitmap?>(null) }
    var previewError by remember(fileInfo) { mutableStateOf<String?>(null) }
    var editErrorCode by remember(fileInfo) { mutableStateOf<String?>(null) }
    var editNotice by remember(fileInfo) { mutableStateOf<ObservatoryMediaEditNotice?>(null) }
    var recipeWarning by remember(fileInfo) { mutableStateOf(false) }
    var fitsInfo by remember(fileInfo) { mutableStateOf("") }
    var resultMetadata by remember(fileInfo) { mutableStateOf("") }
    var fitsInspection by remember(fileInfo) { mutableStateOf<StillFitsInspection?>(null) }
    var indexedMedia by remember(fileInfo, recordingsDir, capturesDir) {
        mutableStateOf(emptyList<VideoFileInfo>())
    }
    var fitsCache by remember(fileInfo) { mutableStateOf<FitsViewCache?>(null) }
    var colorSource by remember(fileInfo) { mutableStateOf(true) }
    var editing by rememberSaveable(fileInfo.file.absolutePath) { mutableStateOf(false) }
    var editPreviewActive by rememberSaveable(fileInfo.file.absolutePath) { mutableStateOf(false) }
    var pendingInitialEdit by rememberSaveable(fileInfo.file.absolutePath) {
        mutableStateOf(startInEdit)
    }
    val editor: MediaImageEditViewModel = viewModel(key = "image-edit:${fileInfo.file.absolutePath}")
    val exportState by editor.state.collectAsStateWithPageLifecycle()
    val exporting = exportState.running
    val savedFile = exportState.result
    val history by editor.history.collectAsStateWithPageLifecycle()
    val editSettings = history.current
    val savedSettings by editor.checkpoint.collectAsStateWithPageLifecycle()
    val dirty = editSettings != savedSettings
    var preparedImage by remember(fileInfo) { mutableStateOf<PreparedMediaImage?>(null) }
    var preparing by remember(fileInfo) { mutableStateOf(false) }
    var prepareRetry by remember(fileInfo) { mutableIntStateOf(0) }
    var recipeSaving by remember(fileInfo) { mutableStateOf(false) }
    var linearSource by remember(fileInfo) { mutableStateOf<File?>(null) }
    var beforeBitmap by remember(fileInfo) { mutableStateOf<Bitmap?>(null) }
    val recipeStore = remember(context) {
        MediaEditRecipeStore(File(context.filesDir, "image-recipes"))
    }
    val inspectionNavigation = remember(fileInfo) { MediaInspectionNavigation() }
    val nativePreview = remember(fileInfo) { MediaNativePreview() }
    val shareFitsHdr = rememberMediaShareLauncher {
        Toast.makeText(context, R.string.media_share_failed, Toast.LENGTH_LONG).show()
    }
    val renameState = localRenameAvailability(fileInfo, exporting)

    LaunchedEffect(fileInfo.file.absolutePath, startInEdit) {
        if (startInEdit) {
            pendingInitialEdit = true
            onStartInEditConsumed()
        }
    }
    LaunchedEffect(pendingInitialEdit, preparedImage, sourceBitmap, exporting) {
        if (pendingInitialEdit && preparedImage != null && sourceBitmap != null && !exporting) {
            pendingInitialEdit = false
            editPreviewActive = true
            editing = true
        }
    }

    LaunchedEffect(fileInfo) {
        withContext(Dispatchers.IO) {
            try {
                val taskContext = currentCoroutineContext()
                val isFits = fileInfo.format.equals("FIT", true) ||
                    fileInfo.format.equals("FITS", true)
                if (isFits) {
                    val startedAt = SystemClock.elapsedRealtime()
                    val source = firstFitsIn(fileInfo.file)
                        ?: throw IllegalArgumentException("Empty FITS session")
                    val sourceHeader = FitsHeaderParser.read(source)
                    val displayImage = MediaImageEditing.isEditedFits(source)
                    val largeImage = (sourceHeader.intValue("NAXIS1") ?: 0).toLong() *
                        (sourceHeader.intValue("NAXIS2") ?: 0) > 4_194_304L
                    if (displayImage || largeImage || !StackFitsReader.isNormalizedStack(source)) {
                        val prepared = MediaImageEditing.prepare(source) { !taskContext.isActive }
                        val viewSettings = if (displayImage) MediaImageEditSettings()
                        else MediaImageEditSettings(gamma = 1f / FitsDisplayStretch.DISPLAY_GAMMA)
                        val decoded = MediaImageEditing.renderPreview(prepared, viewSettings) {
                            !taskContext.isActive
                        }
                        val metadata = StackFitsReader.readMetadata(source)
                        val inspection = runCatching {
                            StillFitsMetadata.inspectForViewer(source, prepared)
                        }.getOrNull()
                        withContext(Dispatchers.Main) {
                            sourceBitmap = decoded
                            bitmap = decoded
                            fitsInspection = inspection
                            fitsInfo = inspection?.headlineSummary?.takeIf { it.isNotEmpty() }
                                ?: "${prepared.originalWidth}×${prepared.originalHeight} ${sourceHeader["BITPIX"]}bit ${if (prepared.preview.channels == 3) "RGB" else "Mono"}"
                            colorSource = prepared.preview.channels == 3
                            resultMetadata = if (metadata.isEmpty()) "" else {
                                JSONObject(metadata).toString(2).take(20000)
                            }
                            previewError = null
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
                        val count = fileInfo.file.listFiles()?.count {
                            it.isFile && (it.extension.equals("fit", true) ||
                                it.extension.equals("fits", true))
                        } ?: 0
                        if (count > 1) "  $count frames" else ""
                    } else ""
                    val inspection = runCatching {
                        StillFitsMetadata.inspectForViewer(source)
                    }.getOrNull()
                    withContext(Dispatchers.Main) {
                        fitsCache = updatedCache
                        sourceBitmap = decoded.first
                        bitmap = decoded.first
                        fitsInspection = inspection
                        val baseHeadline = inspection?.headlineSummary?.takeIf { it.isNotEmpty() }
                            ?: decoded.second
                        fitsInfo = baseHeadline + extra
                        colorSource = decoded.second.contains(" RGB") ||
                            decoded.second.contains("Bayer(")
                        resultMetadata = if (updatedCache.metadata.isEmpty()) "" else {
                            JSONObject(updatedCache.metadata).toString(2).take(20000)
                        }
                        previewError = null
                    }
                } else {
                    val prepared = MediaImageEditing.prepare(fileInfo.file) { !taskContext.isActive }
                    val bmp = MediaImageEditing.renderPreview(
                        prepared,
                        MediaImageEditSettings()
                    ) { !taskContext.isActive }
                    val inspection = runCatching {
                        StillFitsMetadata.inspectForViewer(fileInfo.file, prepared)
                    }.getOrNull()
                    val sidecar = File(fileInfo.file.parentFile, "${fileInfo.file.nameWithoutExtension}.json")
                    val metadata = if (sidecar.isFile && sidecar.length() <= 16 * 1024 * 1024) {
                        runCatching { JSONObject(sidecar.readText()).toString(2).take(20000) }
                            .getOrDefault("")
                    } else ""
                    withContext(Dispatchers.Main) {
                        sourceBitmap = bmp
                        bitmap = bmp
                        fitsInspection = inspection
                        fitsInfo = inspection?.headlineSummary.orEmpty()
                        colorSource = true
                        resultMetadata = metadata
                        previewError = null
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                withContext(Dispatchers.Main) {
                    previewError = failure.message ?: context.getString(R.string.unknown_error)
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
                val indexed = MediaLibrary.list(
                    recordingsDir,
                    capturesDir,
                    MediaCategory.RECENT,
                    excludeFile
                )
                withContext(Dispatchers.Main) { indexedMedia = indexed }
                val exportedRecipe = MediaEditRecipe.parse(MediaLineage.metadata(opened))
                val original = exportedRecipe?.let { MediaLineage.recipeSource(it, indexed) }
                val source = original ?: opened
                val recipe = exportedRecipe?.takeIf { original != null } ?: recipeStore.load(source)
                val prepared = MediaImageEditing.prepare(source, recipe) { !taskContext.isActive }
                Triple(prepared, recipe, exportedRecipe != null && original == null) to
                    MediaLineage.linearSource(source, indexed)
            }
            linearSource = linkedLinear
            val prepared = restored.first
            editor.bind(
                prepared.sourceFingerprint,
                restored.second?.settings ?: MediaImageEditSettings()
            )
            if (restored.second != null && !restored.third) editPreviewActive = true
            preparedImage = prepared
            beforeBitmap = withContext(Dispatchers.Default) {
                MediaImageEditing.renderPreview(
                    prepared,
                    MediaImageEditSettings()
                ) { !taskContext.isActive }
            }
            editNotice = when {
                restored.third -> ObservatoryMediaEditNotice.RECIPE_MISSING_SOURCE
                restored.second != null -> ObservatoryMediaEditNotice.RECIPE_RESTORED
                else -> editNotice
            }
            colorSource = prepared.preview.channels == 3
            editErrorCode = null
            previewError = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OutOfMemoryError) {
            editErrorCode = "memory_budget"
        } catch (failure: Exception) {
            editErrorCode = mediaEditErrorCode(failure.message)
        } finally {
            preparing = false
        }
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
            editErrorCode = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OutOfMemoryError) {
            editErrorCode = "memory_budget"
        } catch (failure: Exception) {
            editErrorCode = mediaEditErrorCode(failure.message)
        }
    }

    fun exportImage(format: MediaImageExportFormat) {
        if (exporting) return
        val prepared = preparedImage ?: return
        val settings = editSettings
        val library = capturesDir ?: run {
            editErrorCode = "save_unavailable"
            return
        }
        editNotice = null
        editErrorCode = null
        recipeWarning = false
        editor.export(prepared, library, format, settings, recipeStore)
    }

    LaunchedEffect(exportState.completionId) {
        if (exportState.completionId == null) return@LaunchedEffect
        if (exportState.error != null) {
            editNotice = null
            editErrorCode = editErrorCodeFor(exportState.error)
        } else {
            exportState.result?.let { output ->
                exportState.savedSettings?.let { editor.markSaved(it) }
                editErrorCode = null
                editNotice = ObservatoryMediaEditNotice.SAVED
                recipeWarning = exportState.recipeError
                onExported()
                Toast.makeText(
                    context,
                    context.getString(R.string.media_edit_saved, output.name),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        editor.acknowledgeCompletion()
    }

    val fitsHeaderUi = fitsInspection?.let { inspection ->
        val cards = inspection.cards
        val instrument = listOfNotNull(
            cards["INSTRUME"]?.takeIf { it.isNotBlank() },
            cards["CAMFW"]?.takeIf { it.isNotBlank() }?.let { "($it)" }
        ).joinToString(" ")
        val expVal = cards["EXPTIME"] ?: cards["EXPOSURE"]
        val exposure = if (expVal.isNullOrBlank()) "" else {
            val exifExp = cards["EXIFEXP"]?.takeIf { it.isNotBlank() }
                ?.let { " | EXIF $it" }.orEmpty()
            val reqExp = cards["REQEXP"]
                ?.takeIf { it.isNotBlank() && it != expVal }
                ?.let { " (req ${it}s)" }.orEmpty()
            "${expVal}s$exifExp$reqExp"
        }
        val isoSpeed = cards["ISOSPEED"]?.takeIf { it.isNotBlank() }?.let { "ISO $it" }
            ?: cards["GAIN"]?.takeIf { it.isNotBlank() }?.let { "Gain $it" }.orEmpty()
        val width = cards["NAXIS1"]
        val height = cards["NAXIS2"]
        val geometry = if (!width.isNullOrBlank() && !height.isNullOrBlank()) {
            val planes = if ((cards["NAXIS3"]?.toIntOrNull() ?: 1) == 3) "RGB" else "Mono"
            "$width×$height · BITPIX=${cards["BITPIX"] ?: "?"} · $planes"
        } else ""
        val pixels = if (cards["DATAMEAN"] != null) {
            "MIN=${cards["DATAMIN"] ?: "?"} · MAX=${cards["DATAMAX"] ?: "?"} · " +
                "MEAN=${cards["DATAMEAN"]} · SAT=${cards["SATPCT"] ?: "0"}%"
        } else ""
        ObservatoryMediaFitsHeaderUi(
            instrument = instrument,
            exposure = exposure,
            isoSpeed = isoSpeed,
            geometry = geometry,
            pixels = pixels,
            headerFile = inspection.fitsHeaderFile?.name.orEmpty(),
            rawFile = cards["RAWFILE"].orEmpty(),
            headerText = inspection.headerText,
            canShare = true
        )
    }

    val editUi = ObservatoryMediaEditUi(
        inlineCapable = mediaKindSupportsClientEdit(fileInfo.format),
        inlineAvailable = preparedImage != null && sourceBitmap != null,
        active = editing,
        settings = editSettings,
        colorSource = colorSource,
        canUndo = history.past.isNotEmpty() || history.gestureStart != null,
        canRedo = history.future.isNotEmpty(),
        dirty = dirty,
        preparing = preparing,
        exporting = exporting,
        savingRecipe = recipeSaving,
        savedOutputName = savedFile?.name,
        showLinearSource = linearSource != null,
        notice = editNotice,
        recipeWarning = recipeWarning,
        error = editErrorCode,
        canRetryPrepare = preparedImage == null && !preparing
    )
    val shareSource = remember(fileInfo) { firstFitsIn(fileInfo.file) ?: fileInfo.file }
    val detailUi = ObservatoryMediaDetailUi(
        item = localMediaItem(fileInfo),
        readAllowed = true,
        canControl = true,
        externalUp = externalUp,
        availability = MediaPreviewAvailability.READY,
        image = bitmap?.asImageBitmap(),
        imageDescription = context.getString(R.string.image_desc),
        frameIndex = 0,
        frameCount = 1,
        playing = false,
        canPlay = false,
        loading = bitmap == null && previewError == null,
        previewError = previewError,
        previewProblem = if (previewError != null) MediaProblem.GENERAL else MediaProblem.NONE,
        metadata = ObservatoryMediaMetadataUi(
            summary = fitsInfo,
            details = resultMetadata,
            fitsHeader = fitsHeaderUi
        ),
        edit = editUi,
        canShare = shareSource.isFile,
        canEnterEdit = mediaKindSupportsClientEdit(fileInfo.format),
        canPlateSolve = !detached && mediaKindSupportsPlateSolve(fileInfo.format),
        canRename = !detached && renameState.enabled,
        canDelete = !detached,
        canOpenFullscreen = false,
        waitingForMediaLease = waitingForMediaLease,
        deleting = deletingFile
    )

    val shareSlot: (@Composable (Boolean) -> Unit)? =
        if (shareSource.isFile) {
            { enabled -> MediaImageShareButton(shareSource, bitmap, enabled = enabled) }
        } else null
    val currentBitmap = bitmap
    val prepared = preparedImage
    val imageSlot: (@Composable (Modifier) -> Unit)? =
        if (currentBitmap != null && prepared != null) {
            { modifier ->
                MediaImageInspection(
                    image = currentBitmap,
                    before = if (editPreviewActive || editing) beforeBitmap else null,
                    imageKey = fileInfo.file.absolutePath,
                    navigation = inspectionNavigation,
                    originalWidth = prepared.originalWidth,
                    originalHeight = prepared.originalHeight,
                    nativeKey = listOf(editSettings, editPreviewActive, editing, prepared.sourceFingerprint),
                    renderNative = { region, before ->
                        val taskContext = currentCoroutineContext()
                        withContext(Dispatchers.IO) {
                            if (editing || editPreviewActive) {
                                MediaImageEditing.renderRegion(
                                    prepared,
                                    if (before) MediaImageEditSettings() else editSettings,
                                    region
                                ) { !taskContext.isActive }
                            } else {
                                nativePreview.render(prepared, currentBitmap, region) {
                                    !taskContext.isActive
                                }
                            }
                        }
                    },
                    modifier = modifier
                )
            }
        } else null

    val leaveDetail: () -> Unit = onBack
    val solveDetail: () -> Unit = onSolve
    val deleteDetail: () -> Unit = onDelete
    val detailActions = object : ObservatoryMediaDetailActions {
        override fun onBack() = leaveDetail()
        override fun interceptBack(): Boolean = inspectionNavigation.onBack()
        override fun onPlateSolve() = solveDetail()
        override fun onEnterEdit() {
            if (preparedImage != null && sourceBitmap != null && !exporting) {
                editPreviewActive = true
                editing = !editing
            }
        }
        override fun onEditActiveChange(active: Boolean) {
            if (preparedImage != null && sourceBitmap != null && !exporting) {
                editPreviewActive = true
                editing = active
            }
        }
        override fun onUpdateSettings(settings: MediaImageEditSettings) {
            editPreviewActive = true
            editor.update(settings)
        }
        override fun onChangeSettings(settings: MediaImageEditSettings) {
            editPreviewActive = true
            editor.change(settings)
        }
        override fun onCommitGesture() = editor.commitGesture()
        override fun onUndo() = editor.undo()
        override fun onRedo() = editor.redo()
        override fun onAutoWhiteBalance() {
            val prepared = preparedImage ?: return
            val requested = editSettings
            editPreviewActive = true
            scope.launch {
                val gains = withContext(Dispatchers.Default) {
                    MediaImageEditing.estimateWhiteBalance(prepared, requested)
                }
                if (editor.history.value.current == requested) {
                    editor.change(requested.copy(redGain = gains[0], greenGain = gains[1], blueGain = gains[2]))
                }
            }
        }
        override fun onExport(format: MediaImageExportFormat) = exportImage(format)
        override fun onCancelExport() = editor.cancel()
        override fun onViewSaved() {
            savedFile?.let(onViewExported)
        }
        override fun onViewLinearSource() {
            linearSource?.let(onViewExported)
        }
        override fun onRetryPrepare() {
            prepareRetry++
        }
        override fun onSaveRecipe() {
            val prepared = preparedImage ?: return
            val settings = editSettings
            recipeSaving = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { recipeStore.save(prepared, settings) }
                    editor.markSaved(settings)
                    editErrorCode = null
                    editNotice = ObservatoryMediaEditNotice.RECIPE_SAVED
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    editNotice = null
                    editErrorCode = "recipe_save_failed"
                } finally {
                    recipeSaving = false
                }
            }
        }
        override fun onShareFitsHeader() {
            val inspection = fitsInspection ?: return
            scope.launch {
                val header = withContext(Dispatchers.IO) {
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
                shareFitsHdr(listOf(header))
            }
        }
        override fun onCopyText(text: String) {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            manager?.setPrimaryClip(ClipData.newPlainText("FITS Header", text))
            Toast.makeText(context, R.string.fits_header_copied, Toast.LENGTH_SHORT).show()
        }
        override fun onDelete() = deleteDetail()
        override suspend fun rename(stem: String): String? {
            if (!renameState.enabled) return null
            onReleaseRenameLease()
            return try {
                val original = fileInfo.file
                val result = renameLocalMediaFile(
                    original = original,
                    name = stem,
                    indexedMedia = indexedMedia,
                    recordingsDir = recordingsDir,
                    capturesDir = capturesDir,
                    excludeFile = excludeFile,
                    recipeStore = recipeStore,
                    remoteRename = remoteRename
                )
                result.fold(
                    onSuccess = { renamed ->
                        if (renamed != null) onRename(renamed)
                        null
                    },
                    onFailure = { failure -> renameFailureMessage(context, failure) }
                )
            } finally {
                onReacquireRenameLease()
            }
        }
        override suspend fun saveRecipeAndLeave(): Boolean {
            val prepared = preparedImage ?: return false
            val settings = editSettings
            recipeSaving = true
            return try {
                withContext(Dispatchers.IO) { recipeStore.save(prepared, settings) }
                editor.markSaved(settings)
                editNotice = ObservatoryMediaEditNotice.RECIPE_SAVED
                editErrorCode = null
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                editNotice = null
                editErrorCode = "recipe_save_failed"
                false
            } finally {
                recipeSaving = false
            }
        }
        override suspend fun discardEdits() {
            editor.cancelAndJoin()
            editor.resetHistory(savedSettings)
            editing = false
            editPreviewActive = false
            editErrorCode = null
            editNotice = null
            recipeWarning = false
        }
    }

    ObservatoryMediaDetailScreen(
        ui = detailUi,
        actions = detailActions,
        modifier = localDetailModifier(),
        imageContentSlot = imageSlot,
        shareSlot = shareSlot
    )
}

private fun mediaEditErrorCode(message: String?): String = when (message) {
    "memory_budget" -> "memory_budget"
    "storage_budget" -> "storage_budget"
    "source_changed" -> "source_changed"
    else -> "save_failed"
}

private fun editErrorCodeFor(message: String?): String = when (message) {
    "memory_budget" -> "memory_budget"
    "storage_budget" -> "storage_budget"
    "source_changed" -> "source_changed"
    "save_unavailable" -> "save_unavailable"
    "recipe_save_failed" -> "recipe_save_failed"
    else -> "save_failed"
}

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
        if (prepared.originalWidth == header.intValue("NAXIS1") &&
            prepared.originalHeight == header.intValue("NAXIS2")
        ) {
            return MediaImageEditing.renderPreview(
                prepared,
                MediaImageEditSettings(),
                cancelled
            ) to "${prepared.originalWidth}×${prepared.originalHeight} Float32 " +
                "${if (header.intValue("NAXIS3") == 3) "RGB" else "Mono"}"
        }
    }
    val result = StackFitsPreview.read(file, applyLp750, cancelled)
    val image = result.image
    val bitmap = StackBitmap.create(image, 2048) {
        if (cancelled()) throw CancellationException("FITS preview cancelled")
    }
    return bitmap to "${image.width}×${image.height} Float32 " +
        "${if (image.channels == 3) "RGB" else "Mono"}"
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
