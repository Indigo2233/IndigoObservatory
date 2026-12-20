package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
import com.indigo.mobileobservatory.ui.components.ObservatoryProgressBar
import com.indigo.mobileobservatory.ui.components.ObservatoryTextField
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryMediaScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier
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
    var category by rememberSaveable { mutableStateOf(media.category) }
    var query by rememberSaveable { mutableStateOf(media.query) }
    var renameTarget by remember { mutableStateOf<ObservatoryMediaItem?>(null) }
    var renameText by remember { mutableStateOf("") }
    var trashTarget by remember { mutableStateOf<ObservatoryMediaItem?>(null) }
    var deleteTarget by remember { mutableStateOf<ObservatoryMediaItem?>(null) }

    LaunchedEffect(media.category, media.loaded) {
        if (media.loaded) category = media.category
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
    // Revocation closes destructive confirmations immediately; the controller rejects late writes.
    LaunchedEffect(state.canControl) {
        if (!state.canControl) {
            renameTarget = null
            trashTarget = null
            deleteTarget = null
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
                        actions.media.rename(item, renameText.trim())
                        renameTarget = null
                    },
                    enabled = renameText.isNotBlank()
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
                    }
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
                    }
                ) { Text(stringResource(Res.string.observatory_media_delete_trash)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(Res.string.observatory_cancel))
                }
            }
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(Res.string.observatory_media_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    stringResource(Res.string.observatory_media_items_count, media.total),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (media.canImport && state.canControl) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_media_import),
                    onClick = actions.media::importMedia,
                    enabled = !media.importBusy,
                    tone = ObservatoryButtonTone.PRIMARY
                )
            }
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_media_refresh),
                onClick = actions.media::refresh,
                enabled = !media.loading
            )
        }

        normalizedError?.let { error ->
            ObservatoryNotice(
                title = stringResource(Res.string.observatory_media_title),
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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ObservatoryMediaCategory.entries.forEach { option ->
                val active = option == category
                Surface(
                    selected = active,
                    onClick = {
                        category = option
                        query = ""
                        actions.media.selectCategory(option)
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

        if (category != ObservatoryMediaCategory.TRASH) {
            ObservatoryTextField(
                label = stringResource(Res.string.observatory_media_search),
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().testTag("media-search")
            )
        }

        val shown = if (category == ObservatoryMediaCategory.TRASH) media.trashItems else media.items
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
                ObservatoryEmptyState(
                    title = stringResource(
                        if (category == ObservatoryMediaCategory.TRASH) Res.string.observatory_media_empty_trash
                        else Res.string.observatory_media_empty
                    ),
                    body = if (category == ObservatoryMediaCategory.TRASH) null
                    else stringResource(Res.string.observatory_media_empty_hint),
                    icon = if (category == ObservatoryMediaCategory.TRASH) Icons.Default.Delete
                    else Icons.Default.PhotoLibrary
                )
            }
        } else {
            ObservatoryCard {
                shown.forEachIndexed { index, item ->
                    if (index > 0) ObservatoryDivider()
                    if (category == ObservatoryMediaCategory.TRASH) {
                        TrashMediaRow(
                            item = item,
                            canControl = state.canControl,
                            onRestore = { actions.media.restoreFromTrash(item) },
                            onDelete = { deleteTarget = item }
                        )
                    } else {
                        MediaRow(
                            item = item,
                            canControl = state.canControl,
                            canDownload = state.canControl && media.canDownload,
                            canShare = state.canControl && media.canShare,
                            canEdit = state.canControl && media.canEdit &&
                                mediaKindSupportsClientEdit(item.kind),
                            canPostStack = state.canControl && media.canPostStack &&
                                media.postStackKinds?.contains(item.kind.uppercase()) != false,
                            canPlateSolve = state.canControl && media.canPlateSolve,
                            onOpen = { actions.media.openItem(item) },
                            onDownload = { actions.media.download(item) },
                            onRename = {
                                renameText = item.name.substringBeforeLast('.', item.name)
                                renameTarget = item
                            },
                            onMoveTrash = { trashTarget = item },
                            onShare = { actions.media.share(item) },
                            onEdit = { actions.media.edit(item) },
                            onPostStack = { actions.media.postStack(item) },
                            onPlateSolve = { actions.media.plateSolve(item) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaRow(
    item: ObservatoryMediaItem,
    canControl: Boolean,
    canDownload: Boolean,
    canShare: Boolean,
    canEdit: Boolean,
    canPostStack: Boolean,
    canPlateSolve: Boolean,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onRename: () -> Unit,
    onMoveTrash: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onPostStack: () -> Unit,
    onPlateSolve: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 8.dp)
            .testTag("media-item-${item.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = mediaKindIcon(item.kind),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(26.dp)
        )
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
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Default.MoreVert, stringResource(Res.string.observatory_media_more))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.observatory_media_open)) },
                    onClick = { menu = false; onOpen() }
                )
                if (canDownload) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.observatory_media_download)) },
                        onClick = { menu = false; onDownload() }
                    )
                }
                if (canControl) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.observatory_media_rename)) },
                        onClick = { menu = false; onRename() }
                    )
                }
                if (canShare) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.observatory_media_share)) },
                        onClick = { menu = false; onShare() }
                    )
                }
                if (canEdit && mediaKindSupportsClientEdit(item.kind)) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.observatory_media_edit)) },
                        onClick = {
                            menu = false
                            if (mediaKindSupportsClientEdit(item.kind)) onEdit()
                        }
                    )
                }
                if (canPostStack) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.observatory_media_post_stack)) },
                        onClick = { menu = false; onPostStack() }
                    )
                }
                if (canPlateSolve) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.observatory_media_plate_solve)) },
                        onClick = { menu = false; onPlateSolve() }
                    )
                }
                if (canControl) {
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

@Composable
private fun TrashMediaRow(
    item: ObservatoryMediaItem,
    canControl: Boolean,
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
                enabled = canControl,
                tone = ObservatoryButtonTone.GOOD,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_media_delete_trash),
                onClick = onDelete,
                enabled = canControl,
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
        ObservatoryMediaCategory.PHOTOS -> Res.string.observatory_media_photos
        ObservatoryMediaCategory.VIDEOS -> Res.string.observatory_media_videos
        ObservatoryMediaCategory.STACK_RESULTS -> Res.string.observatory_media_results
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
