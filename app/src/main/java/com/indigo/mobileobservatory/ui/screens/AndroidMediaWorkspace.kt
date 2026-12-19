package com.indigo.mobileobservatory.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.indigo.mobileobservatory.media.LibraryImportViewModel
import com.indigo.mobileobservatory.media.MediaEditRecipeStore
import com.indigo.mobileobservatory.media.MediaRename
import com.indigo.mobileobservatory.media.MediaTrash
import com.indigo.mobileobservatory.recording.MediaCategory
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.recording.VideoFileInfo
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaUi
import com.indigo.mobileobservatory.ui.model.ObservatoryNavigationActions
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaScreen
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AndroidMediaWorkspace(
    viewModel: CameraViewModel,
    solarScanViewModel: SolarScanViewModel,
    onOpenFile: (File, MediaCategory) -> Unit,
    onPostStackFile: (File) -> Unit,
    onPlateSolveFile: (File) -> Unit,
    onOpenCamera: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recipeStore = remember(context) {
        MediaEditRecipeStore(File(context.filesDir, "image-recipes"))
    }
    val importer: LibraryImportViewModel = viewModel(key = "library-import")
    val importState by importer.state.collectAsStateWithPageLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importer.importFile(uri)
    }
    val recordingsDir = remember(viewModel) { viewModel.getRecordingsDir() }
    val capturesDir = remember(viewModel) { viewModel.getCapturesDir() }
    val activeRecording = remember(viewModel) { viewModel.getActiveRecordingFile() }
    val trashDir = remember(recordingsDir) { recordingsDir?.resolve(".trash") }

    var selectedCategory by rememberSaveable { mutableStateOf(ObservatoryMediaCategory.RECENT) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }

    fun nativeCategory(selected: ObservatoryMediaCategory): MediaCategory? = when (selected) {
        ObservatoryMediaCategory.RECENT -> MediaCategory.RECENT
        ObservatoryMediaCategory.PHOTOS -> MediaCategory.PHOTOS
        ObservatoryMediaCategory.VIDEOS -> MediaCategory.VIDEOS
        ObservatoryMediaCategory.STACK_RESULTS -> MediaCategory.STACK_RESULTS
        ObservatoryMediaCategory.TRASH -> null
    }

    val listing by produceState<Pair<Boolean, List<ObservatoryMediaItem>>?>(
        initialValue = null,
        selectedCategory,
        searchQuery,
        revision,
        importState.revision
    ) {
        value = withContext(Dispatchers.IO) {
            val needle = searchQuery.trim()
            if (selectedCategory == ObservatoryMediaCategory.TRASH) {
                val items = trashDir?.listFiles().orEmpty()
                    .filter { file ->
                        !file.name.startsWith('.') &&
                            !file.extension.equals("json", true) &&
                            !file.name.endsWith(".fits.hdr", true)
                    }
                    .sortedByDescending(File::lastModified)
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
                    .filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
                true to items
            } else {
                val mapped = nativeCategory(selectedCategory) ?: MediaCategory.RECENT
                val files = MediaLibrary.browse(recordingsDir, capturesDir, mapped, activeRecording)
                    .filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
                    .map { info ->
                        ObservatoryMediaItem(
                            id = info.file.absolutePath,
                            name = info.name,
                            kind = info.format,
                            sizeBytes = info.size,
                            modifiedMs = info.modifiedMs ?: info.file.lastModified(),
                            scope = mapped.name.lowercase()
                        )
                    }
                false to files
            }
        }
    }
    val loaded = listing
    val isTrash = selectedCategory == ObservatoryMediaCategory.TRASH
    val mediaState = ObservatoryMediaUi(
        loading = loaded == null,
        loaded = loaded != null,
        category = selectedCategory,
        query = searchQuery,
        total = loaded?.second?.size ?: 0,
        items = if (!isTrash) loaded?.second.orEmpty() else emptyList(),
        trashItems = if (isTrash) loaded?.second.orEmpty() else emptyList(),
        importBusy = importState.busy,
        importError = importState.error?.name,
        importRevision = importState.revision,
        canImport = true,
        canShare = true,
        canEdit = true,
        canPostStack = true,
        canPlateSolve = true,
        canDownload = false
    )
    val mediaActions = object : ObservatoryMediaActions {
        override fun load(category: ObservatoryMediaCategory, query: String) {
            selectedCategory = category
            searchQuery = query
        }

        override fun selectCategory(category: ObservatoryMediaCategory) {
            selectedCategory = category
            searchQuery = ""
        }

        override fun refresh() {
            revision++
        }

        override fun refreshTrash() {
            revision++
        }

        override fun openItem(item: ObservatoryMediaItem) {
            val file = File(item.id)
            onOpenFile(file, nativeCategory(selectedCategory) ?: MediaCategory.RECENT)
        }

        override fun importMedia() {
            picker.launch(arrayOf("*/*"))
        }

        override fun cancelImport() {
            importer.cancel()
        }

        override fun rename(item: ObservatoryMediaItem, stem: String) {
            val file = File(item.id)
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val indexed = MediaLibrary.list(
                            recordingsDir,
                            capturesDir,
                            MediaCategory.RECENT,
                            activeRecording
                        )
                        MediaRename.rename(file, stem, indexed, onRewritten = { recipeStore.refresh(it) })
                            .also { recipeStore.rename(file, it) }
                    }
                }
                revision++
            }
        }

        override fun moveToTrash(item: ObservatoryMediaItem) {
            val file = File(item.id)
            val trash = trashDir ?: return
            scope.launch {
                withContext(Dispatchers.IO) {
                    if (file.absoluteFile != activeRecording?.absoluteFile) {
                        MediaTrash.move(file, trash)
                    }
                }
                revision++
            }
        }

        override fun restoreFromTrash(item: ObservatoryMediaItem) {
            val file = File(item.id)
            scope.launch {
                withContext(Dispatchers.IO) {
                    val fallback = when (file.extension.uppercase()) {
                        "SER", "PSER", "MP4" -> recordingsDir?.resolve(file.extension.uppercase())
                        "FIT", "FITS" -> (if (file.name.startsWith("stack-", true)) capturesDir else recordingsDir)
                            ?.resolve("FITS")
                        else -> capturesDir?.resolve("JPG")
                    }
                    if (fallback != null) {
                        MediaTrash.restore(
                            file,
                            fallback,
                            listOfNotNull(recordingsDir, capturesDir)
                        )
                    }
                }
                revision++
            }
        }

        override fun deleteFromTrash(item: ObservatoryMediaItem) {
            val file = File(item.id)
            scope.launch {
                withContext(Dispatchers.IO) { MediaTrash.delete(file) }
                revision++
            }
        }

        override fun share(item: ObservatoryMediaItem) = openItem(item)
        override fun edit(item: ObservatoryMediaItem) = openItem(item)
        override fun postStack(item: ObservatoryMediaItem) = onPostStackFile(File(item.id))
        override fun plateSolve(item: ObservatoryMediaItem) = onPlateSolveFile(File(item.id))
        override fun solarReconstruct(item: ObservatoryMediaItem) = onPlateSolveFile(File(item.id))
        override fun openCamera() = onOpenCamera()
        override fun goBack() = onBack()
        override fun closeViewer() = onBack()
    }

    val navigation = remember(onBack, onOpenCamera) {
        object : ObservatoryNavigationActions {
            override fun openCapture() = onOpenCamera()
            override fun closePage() = onBack()
        }
    }
    val base = rememberAndroidObservatorySession(
        viewModel = viewModel,
        solarViewModel = solarScanViewModel,
        navigation = navigation
    )
    val state = base.state.copy(media = mediaState)
    val actions = base.actions.copy(media = mediaActions, navigation = navigation)
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        ObservatoryMediaScreen(
            state = state,
            actions = actions,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

