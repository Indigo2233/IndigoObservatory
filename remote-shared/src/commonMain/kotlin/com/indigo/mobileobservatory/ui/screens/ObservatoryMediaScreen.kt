package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.ui.components.WorkspaceMenu
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import com.indigo.mobileobservatory.quality.LocalInspectionForeground
import com.indigo.mobileobservatory.quality.LocalStarWorkspace
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryDivider
import com.indigo.mobileobservatory.ui.components.ObservatoryEmptyState
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatoryProgressBar
import com.indigo.mobileobservatory.ui.components.ObservatoryTextField
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jetbrains.compose.resources.stringResource

internal const val MEDIA_GRID_COLUMNS = 3
internal const val MEDIA_GRID_THUMBNAIL_PX = 256
internal const val MEDIA_GRID_VISIBLE_CELLS = 9

internal class MediaThumbnailCache<T>(private val maxEntries: Int = 72) {
    private val entries = LinkedHashMap<String, T>()

    fun get(key: String): T? {
        val existing = entries.remove(key) ?: return null
        entries[key] = existing
        return existing
    }

    fun put(key: String, value: T) {
        entries.remove(key)
        entries[key] = value
        while (entries.size > maxEntries) {
            val oldest = entries.keys.firstOrNull() ?: break
            entries.remove(oldest)
        }
    }

    fun size(): Int = entries.size

    fun clear() {
        entries.clear()
    }
}

internal fun mediaThumbnailCacheKey(item: ObservatoryMediaItem, sizePx: Int = MEDIA_GRID_THUMBNAIL_PX): String =
    "${item.id}|${item.modifiedMs}|${item.sizeBytes}|${item.sequenceRevision}|${item.contentRevision}|$sizePx"

// Resolve only visible cells, before consulting even a hot entry. Unversioned hosts
// can still serve previews, but their metadata alone is insufficient for reuse.
internal suspend fun <T : Any> MediaThumbnailCache<T>.getOrLoad(
    item: ObservatoryMediaItem,
    revision: suspend (ObservatoryMediaItem) -> String?,
    load: suspend (ObservatoryMediaItem) -> T?
): T? {
    val resolved = if (mediaItemIsSequenceGroup(item)) item else {
        val token = revision(item) ?: return load(item)
        item.copy(contentRevision = token)
    }
    val key = mediaThumbnailCacheKey(resolved)
    return get(key) ?: load(resolved)?.also {
        currentCoroutineContext().ensureActive()
        put(key, it)
    }
}

internal fun mediaBatchCandidates(items: List<ObservatoryMediaItem>): List<ObservatoryMediaItem> =
    items.filterNot(::mediaItemIsSequenceGroup)

private val MediaNineGridIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MediaNineGrid",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        val coords = floatArrayOf(3f, 10f, 17f)
        path(fill = SolidColor(Color.Black)) {
            for (y in coords) {
                for (x in coords) {
                    moveTo(x, y)
                    horizontalLineTo(x + 4f)
                    verticalLineTo(y + 4f)
                    horizontalLineTo(x)
                    close()
                }
            }
        }
    }.build()
}

@Composable
fun ObservatoryMediaScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    extras: ObservatoryMediaLibraryExtras = ObservatoryMediaLibraryExtras(),
    libraryActions: ObservatoryMediaLibraryActions = NoopObservatoryMediaLibraryActions,
    onBack: (() -> Unit)? = null,
    listState: LazyListState? = null
) {
    if (!state.canReadRestricted || !state.capabilities.filesRead) {
        ObservatoryNotice(
            title = stringResource(Res.string.observatory_read_only),
            body = state.control.reason ?: stringResource(Res.string.observatory_read_only),
            tone = NoticeTone.WARNING,
            modifier = modifier.fillMaxWidth()
        )
        return
    }

    val media = state.media
    val fallbackListState = rememberLazyListState()
    val mediaListState = listState ?: fallbackListState
    val mediaGridState = rememberLazyGridState()
    val trashListState = rememberLazyListState()
    val thumbnailCache = remember(state.role, state.baseUrl, media.connectionId, media.controlEpoch) {
        MediaThumbnailCache<ImageBitmap>()
    }
    var groupId by key(state.role.name, state.baseUrl, media.connectionId, media.controlEpoch) {
        rememberSaveable { mutableStateOf<String?>(null) }
    }
    val thumbnailSemaphore = remember { Semaphore(3) }
    val scope = rememberCoroutineScope()
    var gridMode by rememberSaveable { mutableStateOf(false) }
    var category by rememberSaveable { mutableStateOf(media.category) }
    var lastNonTrash by rememberSaveable {
        mutableStateOf(if (media.category == ObservatoryMediaCategory.TRASH) {
            ObservatoryMediaCategory.RECENT
        } else {
            media.category
        })
    }
    var query by rememberSaveable { mutableStateOf(media.query) }
    var renameTarget by remember { mutableStateOf<ObservatoryMediaItem?>(null) }
    var renameText by remember { mutableStateOf("") }
    var trashTarget by remember { mutableStateOf<ObservatoryMediaItem?>(null) }
    var deleteTarget by remember { mutableStateOf<ObservatoryMediaItem?>(null) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var pendingBatchTrash by remember { mutableStateOf(false) }
    var pendingEmptyTrash by remember { mutableStateOf(false) }

    val isTrash = category == ObservatoryMediaCategory.TRASH
    val shown = if (isTrash) media.trashItems else media.items
    val selectedSet = remember(selectedIds) { selectedIds.toSet() }
    val review = LocalStarWorkspace.current?.takeIf { state.canControl && it.canReview && !isTrash }
    val allowReview = review != null
    val selectableItems = remember(shown, allowReview, extras.canSelectMultiple) {
        when {
            extras.canSelectMultiple -> mediaBatchCandidates(shown)
            allowReview -> shown.filter { mediaReviewable(it, allowRecording = false) }
            else -> emptyList()
        }
    }
    val canSelect = extras.canSelectMultiple || (allowReview && selectableItems.isNotEmpty())
    fun selectable(item: ObservatoryMediaItem) = !mediaItemIsSequenceGroup(item) &&
        (extras.canSelectMultiple || (allowReview && mediaReviewable(item, allowRecording = false)))
    val selectedItems = remember(selectableItems, selectedSet) { selectableItems.filter { it.id in selectedSet } }
    val canWrite = state.canControl && state.capabilities.filesWrite
    val canTrash = canWrite && state.capabilities.filesTrash
    val canOpenTrash = extras.canOpenTrash && state.capabilities.filesTrash
    val allSelected = selectableItems.isNotEmpty() && selectedItems.size == selectableItems.size
    val failedCount = extras.batchFailedCount?.takeIf { it > 0 }
    val closeSelection: () -> Unit = {
        selectedIds = emptyList()
        selecting = false
    }
    val selectCategory: (ObservatoryMediaCategory) -> Unit = { target ->
        category = target
        query = ""
        closeSelection()
        actions.media.selectCategory(target)
        scope.launch {
            if (target == ObservatoryMediaCategory.TRASH) {
                trashListState.scrollToItem(0)
            } else {
                mediaListState.scrollToItem(0)
                mediaGridState.scrollToItem(0)
            }
        }
    }
    val returnFromTrash: () -> Unit = {
        val target = lastNonTrash.takeUnless { it == ObservatoryMediaCategory.TRASH }
            ?: ObservatoryMediaCategory.RECENT
        closeSelection()
        category = target
        query = ""
        actions.media.selectCategory(target)
    }

    LaunchedEffect(media.category, media.loaded) {
        if (media.loaded) {
            category = media.category
        }
    }
    LaunchedEffect(Unit) {
        if (!media.loaded && !media.loading) actions.media.load(category, query)
    }
    LaunchedEffect(query, category) {
        if (query != media.query && category != ObservatoryMediaCategory.TRASH) {
            delay(300)
            actions.media.load(category, query)
        }
    }
    LaunchedEffect(category) {
        if (category != ObservatoryMediaCategory.TRASH) lastNonTrash = category
        closeSelection()
    }
    // Revocation closes destructive confirmations immediately; the controller rejects late writes.
    LaunchedEffect(state.canControl, state.capabilities.filesWrite, state.capabilities.filesTrash) {
        if (!canWrite) {
            renameTarget = null
            closeSelection()
        }
        if (!canTrash) {
            trashTarget = null
            deleteTarget = null
            pendingBatchTrash = false
            pendingEmptyTrash = false
            if (category == ObservatoryMediaCategory.TRASH) {
                val target = lastNonTrash.takeUnless { it == ObservatoryMediaCategory.TRASH }
                    ?: ObservatoryMediaCategory.RECENT
                category = target
                query = ""
                actions.media.selectCategory(target)
                closeSelection()
            }
        }
    }
    // Keep the library's scroll state, but dispose grid requests while viewing a group.
    // A session/lease change discards both the reader and any already decoded images.
    val group = groupId?.let { id -> shown.firstOrNull { it.id == id && mediaItemIsSequenceGroup(it) } }
    if (group != null && state.canControl) {
        val history = remember(thumbnailCache, group) { actions.media.sequenceHistory(group) }
        if (history != null && history.total > 0 && history.runId == group.id) {
            key(state.role.name, state.baseUrl, media.connectionId, media.controlEpoch, group.id, group.sequenceRevision) {
                CompositionLocalProvider(
                    LocalInspectionForeground provides (media.foreground && LocalInspectionForeground.current)
                ) {
                    SequenceFrameHistory(
                        source = history,
                        chartColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onDismiss = { groupId = null },
                        modifier = modifier.fillMaxSize()
                    )
                }
            }
            return
        }
    }
    if (groupId != null && media.foreground && media.loaded && !media.loading) {
        LaunchedEffect(groupId) { groupId = null }
    }
    fun openItem(item: ObservatoryMediaItem) {
        if (mediaItemIsSequenceGroup(item)) {
            if (!selecting && state.canControl && item.sequenceCount > 0) groupId = item.id
        } else actions.media.openItem(item)
    }

    ObservatoryPopupBackHandler(
        enabled = selecting || isTrash || onBack != null
    ) {
        when {
            selecting -> closeSelection()
            isTrash -> returnFromTrash()
            else -> onBack?.invoke()
        }
    }

    val normalizedError = media.error?.takeIf(String::isNotBlank)?.let { raw ->
        when (classifyMediaError(raw)) {
            MediaProblem.TIMEOUT -> stringResource(Res.string.media_parity_preview_timeout)
            else -> raw
        }
    }

    renameTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(Res.string.observatory_media_rename_title)) },
            text = {
                ObservatoryTextField(
                    label = stringResource(Res.string.observatory_media_rename_label),
                    value = renameText,
                    onValueChange = { renameText = it },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (mediaItemIsFile(item)) {
                            actions.media.rename(item, renameText.trim())
                        }
                        renameTarget = null
                    },
                    enabled = mediaItemIsFile(item) && renameText.isNotBlank() &&
                        canWrite && !extras.busy
                ) { Text(stringResource(Res.string.observatory_save)) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(Res.string.observatory_cancel))
                }
            }
        )
    }
    trashTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { trashTarget = null },
            title = { Text(stringResource(Res.string.observatory_media_move_trash)) },
            text = { Text(stringResource(Res.string.observatory_media_move_confirm, item.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        actions.media.moveToTrash(item)
                        trashTarget = null
                    },
                    enabled = canTrash && !extras.busy,
                    modifier = Modifier.testTag("media-confirm-trash")
                ) { Text(stringResource(Res.string.observatory_media_move_trash)) }
            },
            dismissButton = {
                TextButton(onClick = { trashTarget = null }) {
                    Text(stringResource(Res.string.observatory_cancel))
                }
            }
        )
    }
    deleteTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(Res.string.observatory_media_delete_trash)) },
            text = { Text(stringResource(Res.string.observatory_media_delete_confirm, item.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        actions.media.deleteFromTrash(item)
                        deleteTarget = null
                    },
                    enabled = canTrash && !extras.busy
                ) { Text(stringResource(Res.string.observatory_media_delete_trash)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(Res.string.observatory_cancel))
                }
            }
        )
    }
    if (pendingBatchTrash) {
        val items = selectedItems
        AlertDialog(
            onDismissRequest = { pendingBatchTrash = false },
            title = { Text(stringResource(Res.string.observatory_media_move_trash)) },
            text = { Text(stringResource(Res.string.media_library_move_selected, items.size)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingBatchTrash = false
                        closeSelection()
                        libraryActions.moveManyToTrash(items)
                    },
                    enabled = items.isNotEmpty() && canTrash && !extras.busy,
                    modifier = Modifier.testTag("media-confirm-trash")
                ) { Text(stringResource(Res.string.observatory_media_move_trash)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingBatchTrash = false }) {
                    Text(stringResource(Res.string.observatory_cancel))
                }
            }
        )
    }
    if (pendingEmptyTrash) {
        AlertDialog(
            onDismissRequest = { pendingEmptyTrash = false },
            title = { Text(stringResource(Res.string.observatory_media_delete_trash)) },
            text = { Text(stringResource(Res.string.media_library_empty_trash_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingEmptyTrash = false
                        libraryActions.deleteManyFromTrash(shown)
                    },
                    enabled = shown.isNotEmpty() && canTrash && !extras.busy
                ) { Text(stringResource(Res.string.observatory_media_delete_trash)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingEmptyTrash = false }) {
                    Text(stringResource(Res.string.observatory_cancel))
                }
            }
        )
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth().testTag("media-browser")
    ) {
        val boundedHeight = constraints.hasBoundedHeight
        Column(
            modifier = if (boundedHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (selecting && !isTrash) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(onClick = closeSelection, enabled = !extras.busy) {
                        Icon(Icons.Default.Close, stringResource(Res.string.observatory_close))
                    }
                    Text(
                        stringResource(Res.string.media_library_selected_count, selectedItems.size),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (extras.canBatchTrash) {
                        IconButton(
                            onClick = { pendingBatchTrash = true },
                            enabled = selectedItems.isNotEmpty() && canTrash && !extras.busy,
                            modifier = Modifier.testTag("media-batch-trash")
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                stringResource(Res.string.observatory_media_move_trash)
                            )
                        }
                    }
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        IconButton(
                            onClick = { menu = true },
                            enabled = !extras.busy,
                            modifier = Modifier.testTag("media-batch-more")
                        ) {
                            Icon(Icons.Default.MoreVert, stringResource(Res.string.media_more_actions))
                        }
                        WorkspaceMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (allSelected) Res.string.media_library_clear_selection
                                            else Res.string.media_library_select_all
                                        )
                                    )
                                },
                                enabled = selectableItems.isNotEmpty() && !extras.busy,
                                onClick = {
                                    menu = false
                                    selectedIds = if (allSelected) emptyList() else selectableItems.map { it.id }
                                }
                            )
                            if (review != null) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (selectedItems.size > MEDIA_REVIEW_LIMIT)
                                                stringResource(Res.string.star_review_limit, MEDIA_REVIEW_LIMIT)
                                            else stringResource(Res.string.star_review_title)
                                        )
                                    },
                                    enabled = !extras.busy && mediaReviewableBatch(selectedItems),
                                    onClick = {
                                        menu = false
                                        review.review(items = selectedItems)
                                    },
                                    modifier = Modifier.testTag("media-batch-star-review")
                                )
                            }
                            if (extras.canBatchShare) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.observatory_media_share)) },
                                    enabled = selectedItems.isNotEmpty() && !extras.busy,
                                    onClick = {
                                        menu = false
                                        libraryActions.shareMany(selectedItems)
                                    },
                                    modifier = Modifier.testTag("media-batch-share")
                                )
                            }
                            if (extras.canBatchExport) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.media_library_batch_export)) },
                                    enabled = selectedItems.isNotEmpty() && !extras.busy,
                                    onClick = {
                                        menu = false
                                        libraryActions.exportMany(selectedItems)
                                    },
                                    modifier = Modifier.testTag("media-batch-export")
                                )
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isTrash || onBack != null) {
                        IconButton(
                            onClick = { if (isTrash) returnFromTrash() else onBack?.invoke() },
                            enabled = !extras.busy
                        ) {
                            Icon(Icons.Default.ArrowBack, stringResource(Res.string.observatory_back))
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f).padding(start = if (isTrash) 0.dp else 8.dp)
                    ) {
                        Text(
                            stringResource(
                                if (isTrash) Res.string.trash else Res.string.media_library_title
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            stringResource(
                                Res.string.observatory_media_items_count,
                                if (isTrash) shown.size else media.total
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (!isTrash && media.canImport && state.canControl && state.capabilities.filesImport) {
                        IconButton(
                            onClick = actions.media::importMedia,
                            enabled = !media.importBusy && !extras.busy,
                            modifier = Modifier.testTag("media-import")
                        ) {
                            Icon(
                                Icons.Default.Add,
                                stringResource(Res.string.observatory_media_import)
                            )
                        }
                    }
                    if (!isTrash) {
                        IconButton(
                            onClick = { gridMode = !gridMode },
                            enabled = !extras.busy,
                            modifier = Modifier.testTag("media-view-mode-toggle")
                        ) {
                            Icon(
                                imageVector = if (gridMode) {
                                    Icons.AutoMirrored.Filled.List
                                } else {
                                    MediaNineGridIcon
                                },
                                contentDescription = stringResource(
                                    if (gridMode) Res.string.media_view_list
                                    else Res.string.media_view_grid
                                )
                            )
                        }
                    }
                    if (!isTrash && extras.canOpenStack) {
                        IconButton(
                            onClick = libraryActions::openPostStack,
                            enabled = !extras.busy,
                            modifier = Modifier.testTag("media-post-stack")
                        ) {
                            Icon(Icons.Default.Layers, stringResource(Res.string.stack_planetary))
                        }
                    }
                    val showHeaderMenu = if (isTrash) {
                        canTrash && shown.isNotEmpty() && (extras.canRestoreAllTrash || extras.canEmptyTrash)
                    } else {
                        true
                    }
                    if (showHeaderMenu) {
                        Box {
                            var menu by remember { mutableStateOf(false) }
                            IconButton(
                                onClick = { menu = true },
                                enabled = !extras.busy,
                                modifier = Modifier.testTag("media-library-more")
                            ) {
                                Icon(Icons.Default.MoreVert, stringResource(Res.string.media_more_actions))
                            }
                            WorkspaceMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (isTrash) {
                                    if (extras.canRestoreAllTrash && canTrash) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(Res.string.restore_all)) },
                                            enabled = shown.isNotEmpty() && !extras.busy,
                                            onClick = {
                                                menu = false
                                                libraryActions.restoreManyFromTrash(shown)
                                            }
                                        )
                                    }
                                    if (extras.canEmptyTrash && canTrash) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(Res.string.empty_trash)) },
                                            enabled = shown.isNotEmpty() && !extras.busy,
                                            onClick = {
                                                menu = false
                                                pendingEmptyTrash = true
                                            }
                                        )
                                    }
                                } else {
                                    if (canSelect) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(Res.string.media_batch_select)) },
                                            enabled = selectableItems.isNotEmpty() && !extras.busy,
                                            onClick = {
                                                menu = false
                                                closeSelection()
                                                selecting = true
                                            },
                                            modifier = Modifier.testTag("media-multi-select")
                                        )
                                    }
                                    if (extras.canOpenPlateSolve) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(Res.string.observatory_media_plate_solve)) },
                                            enabled = !extras.busy,
                                            onClick = {
                                                menu = false
                                                libraryActions.openPlateSolve()
                                            },
                                            modifier = Modifier.testTag("media-plate-solve")
                                        )
                                    }
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.observatory_media_refresh)) },
                                    enabled = !media.loading && !extras.busy,
                                    onClick = {
                                        menu = false
                                        actions.media.refresh()
                                    },
                                    modifier = Modifier.testTag("media-refresh")
                                )
                                if (!isTrash && canOpenTrash) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(Res.string.trash)) },
                                        enabled = !extras.busy,
                                        onClick = {
                                            menu = false
                                            selectCategory(ObservatoryMediaCategory.TRASH)
                                        },
                                        modifier = Modifier.testTag("media-open-trash")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            normalizedError?.let { error ->
                ObservatoryNotice(
                    title = stringResource(
                        if (isTrash) Res.string.trash else Res.string.media_library_title
                    ),
                    body = error,
                    tone = NoticeTone.ERROR,
                    primaryAction = {
                        ObservatoryActionButton(
                            text = stringResource(Res.string.observatory_retry),
                            onClick = actions.media::refresh
                        )
                    }
                )
            }

        if (media.importBusy || media.importError != null) {
            ObservatoryCard {
                if (media.importBusy) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LinearProgressIndicator(Modifier.weight(1f))
                        Text(
                            stringResource(Res.string.observatory_media_import_busy),
                            style = MaterialTheme.typography.labelMedium
                        )
                        TextButton(onClick = actions.media::cancelImport) {
                            Text(stringResource(Res.string.observatory_cancel))
                        }
                    }
                }
                media.importError?.let { error ->
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        media.transfer?.let { transfer ->
            ObservatoryCard {
                Text(
                    stringResource(Res.string.observatory_media_downloading, transfer.name),
                    style = MaterialTheme.typography.bodyMedium
                )
                val fraction = if (transfer.totalBytes > 0L) {
                    transfer.doneBytes.toFloat() / transfer.totalBytes.toFloat()
                } else 0f
                ObservatoryProgressBar(fraction, Modifier.fillMaxWidth())
                Text(
                    "${formatMediaSize(transfer.doneBytes)} / ${formatMediaSize(transfer.totalBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

            if (!isTrash) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        ObservatoryMediaCategory.RECENT,
                        ObservatoryMediaCategory.PHOTOS,
                        ObservatoryMediaCategory.VIDEOS,
                        ObservatoryMediaCategory.STACK_RESULTS
                    ).forEach { option ->
                        val active = option == category
                        Surface(
                            selected = active,
                            onClick = {
                                if (!extras.busy) selectCategory(option)
                            },
                            color = if (active) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.testTag("media-category-${option.name}")
                        ) {
                            Text(
                                mediaCategoryLabel(option),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

        if (!isTrash) {
            ObservatoryTextField(
                label = stringResource(Res.string.observatory_media_search),
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().testTag("media-search")
            )
        }

        if (extras.busy && !extras.batchBusy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (extras.batchBusy) {
            ObservatoryCard {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        stringResource(
                            Res.string.media_library_batch_working,
                            extras.batchCompleted,
                            extras.batchTotal
                        ),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(onClick = libraryActions::cancelBatch) {
                        Text(stringResource(Res.string.observatory_cancel))
                    }
                }
            }
        }
        if (extras.batchFailed) {
            Text(
                text = if (failedCount != null) {
                    stringResource(Res.string.media_library_operation_partial, failedCount)
                } else {
                    stringResource(Res.string.media_library_batch_failed)
                },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        if (extras.batchSaved) {
            Text(
                text = stringResource(Res.string.media_library_batch_saved),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

            if (media.loading && shown.isEmpty()) {
                ObservatoryCard {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        stringResource(Res.string.observatory_media_loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (shown.isEmpty()) {
                ObservatoryCard {
                    val showEmptyActions = !isTrash &&
                        ((media.canImport && state.canControl && state.capabilities.filesImport) ||
                            extras.canOpenCamera)
                    ObservatoryEmptyState(
                        title = stringResource(
                            if (isTrash) Res.string.observatory_media_empty_trash
                            else Res.string.observatory_media_empty
                        ),
                        body = if (isTrash) null
                        else stringResource(Res.string.observatory_media_empty_hint),
                        icon = if (isTrash) Icons.Default.Delete
                        else Icons.Default.PhotoLibrary,
                        action = if (showEmptyActions) {
                            {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (media.canImport && state.canControl && state.capabilities.filesImport) {
                                        TextButton(
                                            onClick = actions.media::importMedia,
                                            enabled = !media.importBusy && !extras.busy,
                                            modifier = Modifier.testTag("media-empty-import")
                                        ) { Text(stringResource(Res.string.observatory_media_import)) }
                                    }
                                    if (extras.canOpenCamera) {
                                        TextButton(
                                            onClick = actions.media::openCamera,
                                            enabled = !extras.busy
                                        ) { Text(stringResource(Res.string.media_library_go_capture)) }
                                    }
                                }
                            }
                        } else null
                    )
                }
            } else {
                val listTag = if (isTrash) "media-trash-list" else "media-file-list"
                val renderGridTile: @Composable (ObservatoryMediaItem, Modifier) -> Unit = { item, tileModifier ->
                    MediaGridTile(
                        item = item,
                        thumbnailCache = thumbnailCache,
                        thumbnailSemaphore = thumbnailSemaphore,
                        thumbnailRefresh = media.thumbnailRefresh,
                        foreground = media.foreground,
                        thumbnailRevision = { actions.media.thumbnailRevision(it) },
                        loadThumbnail = { actions.media.loadThumbnail(it, MEDIA_GRID_THUMBNAIL_PX) },
                        canControl = state.canControl,
                        canWrite = canWrite,
                        canTrash = canTrash,
                        canDownload = state.canControl && media.canDownload && mediaItemIsFile(item),
                        canShare = state.canControl && media.canShare && mediaItemIsFile(item),
                        canEdit = state.canControl && media.canEdit &&
                            mediaItemIsFile(item) &&
                            mediaKindSupportsClientEdit(item.kind),
                        canPostStack = state.canControl && media.canPostStack && !mediaItemIsSequenceGroup(item) &&
                            media.postStackKinds?.contains(item.kind.uppercase()) != false,
                        canPlateSolve = state.canControl && media.canPlateSolve &&
                            mediaItemSupportsPlateSolve(item),
                        canReviewFrames = !mediaItemIsSequenceGroup(item) && extras.canReviewFramesFor(item),
                        canSolarReconstruct = extras.canSolarReconstruct &&
                            item.kind.equals("SER", ignoreCase = true),
                        selectionMode = selecting && selectable(item),
                        checked = item.id in selectedSet,
                        selectable = selectable(item) && !extras.busy && !extras.batchBusy,
                        busy = extras.busy || extras.batchBusy || (selecting && !selectable(item)),
                        onOpen = { openItem(item) },
                        onToggleSelect = {
                            selectedIds = if (item.id in selectedSet) {
                                selectedIds - item.id
                            } else {
                                selectedIds + item.id
                            }
                        },
                        onLongSelect = {
                            selecting = true
                            selectedIds = listOf(item.id)
                        },
                        onDownload = {
                            if (mediaItemIsFile(item)) actions.media.download(item)
                        },
                        onRename = {
                            if (mediaItemIsFile(item)) {
                                renameText = item.name.substringBeforeLast('.', item.name)
                                renameTarget = item
                            }
                        },
                        onReviewFrames = { libraryActions.reviewFrames(item) },
                        onShare = {
                            if (mediaItemIsFile(item)) actions.media.share(item)
                        },
                        onEdit = {
                            if (mediaItemIsFile(item) &&
                                mediaKindSupportsClientEdit(item.kind)
                            ) {
                                actions.media.edit(item)
                            }
                        },
                        onPostStack = { actions.media.postStack(item) },
                        onSolarReconstruct = { actions.media.solarReconstruct(item) },
                        onPlateSolve = {
                            if (mediaItemSupportsPlateSolve(item)) {
                                actions.media.plateSolve(item)
                            }
                        },
                        onMoveTrash = { if (!mediaItemIsSequenceGroup(item)) trashTarget = item },
                        modifier = tileModifier
                    )
                }
                val renderItem: @Composable (Int, ObservatoryMediaItem) -> Unit = { index, item ->
                    Column(Modifier.fillMaxWidth()) {
                        if (index > 0) {
                            ObservatoryDivider(Modifier.padding(start = 62.dp, end = 12.dp))
                        }
                        if (isTrash) {
                            TrashMediaRow(
                                item = item,
                                canWrite = canTrash,
                                busy = extras.busy,
                                onRestore = { actions.media.restoreFromTrash(item) },
                                onDelete = { deleteTarget = item }
                            )
                        } else {
                            MediaRow(
                                item = item,
                                canControl = state.canControl,
                                canWrite = canWrite,
                                canTrash = canTrash,
                                canDownload = state.canControl && media.canDownload &&
                                    mediaItemIsFile(item),
                                canShare = state.canControl && media.canShare &&
                                    mediaItemIsFile(item),
                                canEdit = state.canControl && media.canEdit &&
                                    mediaItemIsFile(item) &&
                                    mediaKindSupportsClientEdit(item.kind),
                                canPostStack = state.canControl && media.canPostStack && !mediaItemIsSequenceGroup(item) &&
                                    media.postStackKinds?.contains(item.kind.uppercase()) != false,
                                canPlateSolve = state.canControl && media.canPlateSolve &&
                                    mediaItemSupportsPlateSolve(item),
                                canReviewFrames = !mediaItemIsSequenceGroup(item) && extras.canReviewFramesFor(item),
                                canSolarReconstruct = extras.canSolarReconstruct &&
                                    item.kind.equals("SER", ignoreCase = true),
                                selectionMode = selecting && selectable(item),
                                checked = item.id in selectedSet,
                                selectable = selectable(item) && !extras.busy && !extras.batchBusy,
                                busy = extras.busy || extras.batchBusy || (selecting && !selectable(item)),
                                onOpen = { openItem(item) },
                                onToggleSelect = {
                                    selectedIds = if (item.id in selectedSet) {
                                        selectedIds - item.id
                                    } else {
                                        selectedIds + item.id
                                    }
                                },
                                onLongSelect = {
                                    selecting = true
                                    selectedIds = listOf(item.id)
                                },
                                onDownload = {
                                    if (mediaItemIsFile(item)) actions.media.download(item)
                                },
                                onRename = {
                                    if (mediaItemIsFile(item)) {
                                        renameText = item.name.substringBeforeLast('.', item.name)
                                        renameTarget = item
                                    }
                                },
                                onReviewFrames = { libraryActions.reviewFrames(item) },
                                onShare = {
                                    if (mediaItemIsFile(item)) actions.media.share(item)
                                },
                                onEdit = {
                                    if (mediaItemIsFile(item) &&
                                        mediaKindSupportsClientEdit(item.kind)
                                    ) {
                                        actions.media.edit(item)
                                    }
                                },
                                onPostStack = { actions.media.postStack(item) },
                                onSolarReconstruct = { actions.media.solarReconstruct(item) },
                                onPlateSolve = {
                                    if (mediaItemSupportsPlateSolve(item)) {
                                        actions.media.plateSolve(item)
                                    }
                                },
                                onMoveTrash = { if (!mediaItemIsSequenceGroup(item)) trashTarget = item }
                            )
                        }
                    }
                }
                if (boundedHeight) {
                    if (!isTrash && gridMode) {
                        Box(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(MEDIA_GRID_COLUMNS),
                                state = mediaGridState,
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .widthIn(max = 784.dp)
                                    .fillMaxWidth()
                                    .fillMaxHeight()
                                    .testTag("media-file-grid")
                            ) {
                                items(shown, key = { it.id }) { item ->
                                    renderGridTile(item, Modifier.fillMaxWidth())
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f).testTag(listTag),
                            state = if (isTrash) trashListState else mediaListState
                        ) {
                            itemsIndexed(shown, key = { _, item -> item.id }) { index, item ->
                                renderItem(index, item)
                            }
                        }
                    }
                } else {
                    if (!isTrash && gridMode) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            Column(
                                modifier = Modifier
                                    .widthIn(max = 784.dp)
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                                    .testTag("media-file-grid"),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                shown.chunked(MEDIA_GRID_COLUMNS).forEach { rowItems ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        rowItems.forEach { item ->
                                            renderGridTile(item, Modifier.weight(1f))
                                        }
                                        repeat(MEDIA_GRID_COLUMNS - rowItems.size) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxWidth().testTag(listTag)) {
                            shown.forEachIndexed { index, item -> renderItem(index, item) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaGridTile(
    item: ObservatoryMediaItem,
    thumbnailCache: MediaThumbnailCache<ImageBitmap>,
    thumbnailSemaphore: Semaphore,
    thumbnailRefresh: Long,
    foreground: Boolean,
    thumbnailRevision: suspend (ObservatoryMediaItem) -> String?,
    loadThumbnail: suspend (ObservatoryMediaItem) -> ImageBitmap?,
    canControl: Boolean,
    canWrite: Boolean,
    canTrash: Boolean,
    canDownload: Boolean,
    canShare: Boolean,
    canEdit: Boolean,
    canPostStack: Boolean,
    canPlateSolve: Boolean,
    canReviewFrames: Boolean,
    canSolarReconstruct: Boolean,
    selectionMode: Boolean,
    checked: Boolean,
    selectable: Boolean,
    busy: Boolean,
    onOpen: () -> Unit,
    onToggleSelect: () -> Unit,
    onLongSelect: () -> Unit,
    onDownload: () -> Unit,
    onRename: () -> Unit,
    onReviewFrames: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onPostStack: () -> Unit,
    onSolarReconstruct: () -> Unit,
    onPlateSolve: () -> Unit,
    onMoveTrash: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menu by remember { mutableStateOf(false) }
    val cacheKey = mediaThumbnailCacheKey(item, MEDIA_GRID_THUMBNAIL_PX)
    var thumbnail by remember(thumbnailCache, cacheKey) { mutableStateOf<ImageBitmap?>(null) }
    val selectLabel = stringResource(Res.string.media_batch_select)
    val isFileEntry = mediaItemIsFile(item)
    val canRename = canControl && canWrite && isFileEntry
    val shape = RoundedCornerShape(6.dp)

    LaunchedEffect(thumbnailCache, cacheKey, thumbnailRefresh, foreground) {
        if (!foreground) return@LaunchedEffect
        val loaded = try {
            thumbnailSemaphore.withPermit {
                thumbnailCache.getOrLoad(item, thumbnailRevision, loadThumbnail)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A changed or revoked cover leaves the type icon in place.
            null
        }
        // Keep the previous image during a refresh of the same identity.
        // A failed revalidation must still clear that image.
        thumbnail = loaded
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(
                if (selectionMode && checked) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                }
            )
            .testTag("media-grid-item-${item.id}")
            .semantics { if (selectionMode) selected = checked }
            .combinedClickable(
                enabled = !busy,
                onClick = { if (selectionMode) onToggleSelect() else onOpen() },
                onLongClick = if (selectable && !selectionMode) onLongSelect else null,
                onLongClickLabel = selectLabel
            )
    ) {
        val bitmap = thumbnail
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = mediaKindIcon(item.kind),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center).size(32.dp)
            )
        }

        Surface(
            color = Color.Black.copy(alpha = 0.62f),
            shape = RoundedCornerShape(4.dp),
            modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
        ) {
            Text(
                text = if (mediaItemIsSequenceGroup(item)) stringResource(Res.string.media_sequence_frames, item.sequenceCount)
                    else item.kind.uppercase().ifBlank { "FILE" },
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }

        if (selectionMode) {
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                enabled = !busy,
                modifier = Modifier.align(Alignment.TopEnd).padding(2.dp)
            )
        } else if (!mediaItemIsSequenceGroup(item)) {
            Box(modifier = Modifier.align(Alignment.TopEnd)) {
                IconButton(
                    onClick = { menu = true },
                    enabled = !busy,
                    modifier = Modifier.size(32.dp).testTag("media-file-menu-${item.name}")
                ) {
                    Icon(
                        Icons.Default.MoreVert,
                        stringResource(Res.string.media_file_actions, item.name),
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                MediaItemActionMenu(
                    expanded = menu,
                    onDismiss = { menu = false },
                    item = item,
                    isFileEntry = isFileEntry,
                    canDownload = canDownload,
                    canRename = canRename,
                    canReviewFrames = canReviewFrames,
                    canShare = canShare,
                    canEdit = canEdit,
                    canPostStack = canPostStack,
                    canSolarReconstruct = canSolarReconstruct,
                    canPlateSolve = canPlateSolve,
                    canTrash = canTrash,
                    onOpen = onOpen,
                    onDownload = onDownload,
                    onRename = onRename,
                    onReviewFrames = onReviewFrames,
                    onShare = onShare,
                    onEdit = onEdit,
                    onPostStack = onPostStack,
                    onSolarReconstruct = onSolarReconstruct,
                    onPlateSolve = onPlateSolve,
                    onMoveTrash = onMoveTrash
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                    )
                )
                .padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MediaItemActionMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    item: ObservatoryMediaItem,
    isFileEntry: Boolean,
    canDownload: Boolean,
    canRename: Boolean,
    canReviewFrames: Boolean,
    canShare: Boolean,
    canEdit: Boolean,
    canPostStack: Boolean,
    canSolarReconstruct: Boolean,
    canPlateSolve: Boolean,
    canTrash: Boolean,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onRename: () -> Unit,
    onReviewFrames: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onPostStack: () -> Unit,
    onSolarReconstruct: () -> Unit,
    onPlateSolve: () -> Unit,
    onMoveTrash: () -> Unit
) {
    WorkspaceMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(Res.string.observatory_media_open)) },
            onClick = { onDismiss(); onOpen() },
            modifier = Modifier.testTag("media-open-${item.name}")
        )
        val review = LocalStarWorkspace.current
        if (review?.canReview == true && mediaReviewable(item, allowRecording = true)) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.star_review_title)) },
                onClick = { onDismiss(); review.review(items = listOf(item)) },
                modifier = Modifier.testTag("media-star-review-${item.name}")
            )
        }
        if (canDownload && isFileEntry) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.observatory_media_download)) },
                onClick = { onDismiss(); onDownload() },
                modifier = Modifier.testTag("media-download-${item.name}")
            )
        }
        if (canRename) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.observatory_media_rename)) },
                onClick = { onDismiss(); onRename() },
                modifier = Modifier.testTag("media-rename-${item.name}")
            )
        }
        if (canReviewFrames) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.media_library_review_frames)) },
                onClick = { onDismiss(); onReviewFrames() },
                modifier = Modifier.testTag("media-review-${item.name}")
            )
        }
        if (canShare && isFileEntry) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.observatory_media_share)) },
                onClick = { onDismiss(); onShare() },
                modifier = Modifier.testTag("media-share-${item.name}")
            )
        }
        if (canEdit && isFileEntry && mediaKindSupportsClientEdit(item.kind)) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.media_edit_action)) },
                onClick = {
                    onDismiss()
                    if (isFileEntry && mediaKindSupportsClientEdit(item.kind)) onEdit()
                },
                modifier = Modifier.testTag("media-edit-${item.name}")
            )
        }
        if (canPostStack) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.media_stack_action)) },
                onClick = { onDismiss(); onPostStack() },
                modifier = Modifier.testTag("media-stack-${item.name}")
            )
        }
        if (canSolarReconstruct) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.observatory_media_solar)) },
                onClick = { onDismiss(); onSolarReconstruct() },
                modifier = Modifier.testTag("media-solar-${item.name}")
            )
        }
        if (canPlateSolve && mediaItemSupportsPlateSolve(item)) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.observatory_media_plate_solve)) },
                onClick = { onDismiss(); onPlateSolve() },
                modifier = Modifier.testTag("media-plate-solve-${item.name}")
            )
        }
        if (canTrash) {
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(Res.string.observatory_media_move_trash),
                        color = MaterialTheme.colorScheme.error
                    )
                },
                onClick = { onDismiss(); onMoveTrash() }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaRow(
    item: ObservatoryMediaItem,
    canControl: Boolean,
    canWrite: Boolean,
    canTrash: Boolean,
    canDownload: Boolean,
    canShare: Boolean,
    canEdit: Boolean,
    canPostStack: Boolean,
    canPlateSolve: Boolean,
    canReviewFrames: Boolean,
    canSolarReconstruct: Boolean,
    selectionMode: Boolean,
    checked: Boolean,
    selectable: Boolean,
    busy: Boolean,
    onOpen: () -> Unit,
    onToggleSelect: () -> Unit,
    onLongSelect: () -> Unit,
    onDownload: () -> Unit,
    onRename: () -> Unit,
    onReviewFrames: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onPostStack: () -> Unit,
    onSolarReconstruct: () -> Unit,
    onPlateSolve: () -> Unit,
    onMoveTrash: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val selectLabel = stringResource(Res.string.media_batch_select)
    val isFileEntry = mediaItemIsFile(item)
    val canRename = canControl && canWrite && isFileEntry
    val rowModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 60.dp)
        .testTag("media-item-${item.id}")
        .semantics { if (selectionMode) selected = checked }
        .combinedClickable(
            enabled = !busy,
            onClick = {
                if (selectionMode) onToggleSelect() else onOpen()
            },
            onLongClick = if (selectable && !selectionMode) onLongSelect else null,
            onLongClickLabel = selectLabel
        )
        .padding(start = 14.dp, top = 8.dp, end = 4.dp, bottom = 8.dp)
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (selectionMode) {
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                enabled = !busy,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        } else {
            Icon(
                imageVector = mediaKindIcon(item.kind),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(26.dp)
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                item.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                if (mediaItemIsSequenceGroup(item)) stringResource(Res.string.media_sequence_read_only, item.sequenceCount)
                else "${item.kind.uppercase().ifBlank { "FILE" }} · ${formatMediaSize(item.sizeBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!selectionMode && !mediaItemIsSequenceGroup(item)) {
            Box {
                IconButton(
                    onClick = { menu = true },
                    enabled = !busy,
                    modifier = Modifier.testTag("media-file-menu-${item.name}")
                ) {
                    Icon(
                        Icons.Default.MoreVert,
                        stringResource(Res.string.media_file_actions, item.name)
                    )
                }
                MediaItemActionMenu(
                    expanded = menu,
                    onDismiss = { menu = false },
                    item = item,
                    isFileEntry = isFileEntry,
                    canDownload = canDownload,
                    canRename = canRename,
                    canReviewFrames = canReviewFrames,
                    canShare = canShare,
                    canEdit = canEdit,
                    canPostStack = canPostStack,
                    canSolarReconstruct = canSolarReconstruct,
                    canPlateSolve = canPlateSolve,
                    canTrash = canTrash,
                    onOpen = onOpen,
                    onDownload = onDownload,
                    onRename = onRename,
                    onReviewFrames = onReviewFrames,
                    onShare = onShare,
                    onEdit = onEdit,
                    onPostStack = onPostStack,
                    onSolarReconstruct = onSolarReconstruct,
                    onPlateSolve = onPlateSolve,
                    onMoveTrash = onMoveTrash
                )
            }
        }
    }
}

@Composable
private fun TrashMediaRow(
    item: ObservatoryMediaItem,
    canWrite: Boolean,
    busy: Boolean,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("media-trash-${item.id}"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                mediaKindIcon(item.kind),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    "${item.kind.uppercase().ifBlank { "FILE" }} · ${formatMediaSize(item.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_media_restore),
                onClick = onRestore,
                enabled = canWrite && !busy,
                tone = ObservatoryButtonTone.GOOD,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_media_delete_trash),
                onClick = onDelete,
                enabled = canWrite && !busy,
                tone = ObservatoryButtonTone.DANGER,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun mediaCategoryLabel(category: ObservatoryMediaCategory): String = stringResource(
    when (category) {
        ObservatoryMediaCategory.RECENT -> Res.string.observatory_media_recent
        ObservatoryMediaCategory.PHOTOS -> Res.string.media_category_photos
        ObservatoryMediaCategory.VIDEOS -> Res.string.observatory_media_videos
        ObservatoryMediaCategory.STACK_RESULTS -> Res.string.media_category_results
        ObservatoryMediaCategory.TRASH -> Res.string.observatory_media_trash
    }
)

private fun mediaKindIcon(kind: String) = when (kind.uppercase()) {
    "JPG", "JPEG", "PNG", "FIT", "FITS" -> Icons.Default.Image
    "MP4", "SER", "PSER" -> Icons.Default.Movie
    "SEQUENCE" -> Icons.Default.PhotoLibrary
    else -> Icons.Default.Description
}

internal fun formatMediaSize(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> "${formatOneDecimal(bytes / 1_073_741_824.0)} GB"
    bytes >= 1_048_576L -> "${formatOneDecimal(bytes / 1_048_576.0)} MB"
    bytes >= 1024L -> "${formatOneDecimal(bytes / 1024.0)} KB"
    else -> "$bytes B"
}

private fun formatOneDecimal(value: Double): String {
    val rounded = kotlin.math.round(value * 10.0) / 10.0
    val text = rounded.toString()
    return if (text.contains('.')) text else "$text.0"
}
