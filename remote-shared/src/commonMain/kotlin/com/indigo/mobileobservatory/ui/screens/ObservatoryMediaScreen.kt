package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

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
    val trashListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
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
    val selectedItems = remember(shown, selectedSet) { shown.filter { it.id in selectedSet } }
    val canWrite = state.canControl && state.capabilities.filesWrite
    val canTrash = canWrite && state.capabilities.filesTrash
    val canOpenTrash = extras.canOpenTrash && state.capabilities.filesTrash
    val allSelected = shown.isNotEmpty() && selectedItems.size == shown.size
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
            if (target == ObservatoryMediaCategory.TRASH) trashListState.scrollToItem(0)
            else mediaListState.scrollToItem(0)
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
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (allSelected) Res.string.media_library_clear_selection
                                            else Res.string.media_library_select_all
                                        )
                                    )
                                },
                                enabled = shown.isNotEmpty() && !extras.busy,
                                onClick = {
                                    menu = false
                                    selectedIds = if (allSelected) emptyList() else shown.map { it.id }
                                }
                            )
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
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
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
                                    if (extras.canSelectMultiple) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(Res.string.media_batch_select)) },
                                            enabled = shown.isNotEmpty() && !extras.busy,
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
                            shape = RoundedCornerShape(999.dp),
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
                                canTrash = extras.canBatchTrash && canTrash,
                                canDownload = state.canControl && media.canDownload &&
                                    mediaItemIsFile(item),
                                canShare = state.canControl && media.canShare &&
                                    mediaItemIsFile(item),
                                canEdit = state.canControl && media.canEdit &&
                                    mediaItemIsFile(item) &&
                                    mediaKindSupportsClientEdit(item.kind),
                                canPostStack = state.canControl && media.canPostStack &&
                                    media.postStackKinds?.contains(item.kind.uppercase()) != false,
                                canPlateSolve = state.canControl && media.canPlateSolve &&
                                    mediaItemSupportsPlateSolve(item),
                                canReviewFrames = extras.canReviewFramesFor(item),
                                canSolarReconstruct = extras.canSolarReconstruct &&
                                    item.kind.equals("SER", ignoreCase = true),
                                selectionMode = selecting,
                                checked = item.id in selectedSet,
                                selectable = extras.canSelectMultiple && !extras.busy && !extras.batchBusy,
                                busy = extras.busy || extras.batchBusy,
                                onOpen = { actions.media.openItem(item) },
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
                                onMoveTrash = { trashTarget = item }
                            )
                        }
                    }
                }
                if (boundedHeight) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f).testTag(listTag),
                        state = if (isTrash) trashListState else mediaListState
                    ) {
                        itemsIndexed(shown, key = { _, item -> item.id }) { index, item ->
                            renderItem(index, item)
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
                "${item.kind.uppercase().ifBlank { "FILE" }} · ${formatMediaSize(item.sizeBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!selectionMode) {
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
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.observatory_media_open)) },
                        onClick = { menu = false; onOpen() },
                        modifier = Modifier.testTag("media-open-${item.name}")
                    )
                    if (canDownload && isFileEntry) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.observatory_media_download)) },
                            onClick = { menu = false; onDownload() },
                            modifier = Modifier.testTag("media-download-${item.name}")
                        )
                    }
                    if (canRename) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.observatory_media_rename)) },
                            onClick = { menu = false; onRename() },
                            modifier = Modifier.testTag("media-rename-${item.name}")
                        )
                    }
                    if (canReviewFrames) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.media_library_review_frames)) },
                            onClick = { menu = false; onReviewFrames() },
                            modifier = Modifier.testTag("media-review-${item.name}")
                        )
                    }
                    if (canShare && isFileEntry) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.observatory_media_share)) },
                            onClick = { menu = false; onShare() },
                            modifier = Modifier.testTag("media-share-${item.name}")
                        )
                    }
                    if (canEdit && isFileEntry && mediaKindSupportsClientEdit(item.kind)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.media_edit_action)) },
                            onClick = {
                                menu = false
                                if (isFileEntry && mediaKindSupportsClientEdit(item.kind)) onEdit()
                            },
                            modifier = Modifier.testTag("media-edit-${item.name}")
                        )
                    }
                    if (canPostStack) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.media_stack_action)) },
                            onClick = { menu = false; onPostStack() },
                            modifier = Modifier.testTag("media-stack-${item.name}")
                        )
                    }
                    if (canSolarReconstruct) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.observatory_media_solar)) },
                            onClick = { menu = false; onSolarReconstruct() },
                            modifier = Modifier.testTag("media-solar-${item.name}")
                        )
                    }
                    if (canPlateSolve && mediaItemSupportsPlateSolve(item)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.observatory_media_plate_solve)) },
                            onClick = { menu = false; onPlateSolve() },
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
                            onClick = { menu = false; onMoveTrash() }
                        )
                    }
                }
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
