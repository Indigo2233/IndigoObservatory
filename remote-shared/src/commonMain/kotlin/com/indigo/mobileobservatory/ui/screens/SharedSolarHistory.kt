package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.solar.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun SharedSolarHistoryTab(
    activeRuns: List<SolarRunUi>,
    trashedRuns: List<SolarRunUi>,
    busy: Boolean,
    historyUpdating: Boolean,
    historyMessage: String?,
    backHandler: @Composable (Boolean, () -> Unit) -> Unit = { _, _ -> },
    resultsDialog: @Composable (List<SolarRunUi>, () -> Unit, ((String) -> Unit)?) -> Unit,
    onUpdate: (ids: List<String>, action: SolarHistoryAction) -> Unit
) {
    var showTrash by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var pending by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var confirmEmpty by rememberSaveable { mutableStateOf(false) }
    val runs = if (showTrash) trashedRuns else activeRuns
    val groups = remember(runs) { runs.groupBy { it.batchId ?: it.id } }
    val canUpdate = !busy && !historyUpdating
    val historyScroll = rememberLazyListState()
    val trashScroll = rememberLazyListState()
    backHandler(showTrash) { showTrash = false }

    Column(Modifier.fillMaxSize().testTag("solar-history-list")) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (showTrash) {
                IconButton(onClick = { showTrash = false }) {
                    Icon(Icons.Default.ArrowBack, stringResource(Res.string.back))
                }
                Text(stringResource(Res.string.trash), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                SolarHistoryActionsMenu(stringResource(Res.string.media_more_actions),
                    Modifier.testTag("solar-trash-more"), enabled = canUpdate && runs.isNotEmpty()) { close ->
                    DropdownMenuItem(text = { Text(stringResource(Res.string.restore_all)) }, onClick = {
                        close()
                        onUpdate(runs.map { it.id }, SolarHistoryAction.RESTORE)
                    })
                    DropdownMenuItem(text = { Text(stringResource(Res.string.empty_trash)) }, onClick = {
                        close()
                        pending = runs.map { it.id }
                        confirmEmpty = true
                    })
                }
            } else {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { selected = null; showTrash = true }) { Text(stringResource(Res.string.trash)) }
            }
        }
        if (showTrash) Text(stringResource(Res.string.solar_history_retention), Modifier.padding(horizontal = 16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        historyMessage?.let { message ->
            Text(message, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall)
        }
        if (groups.isEmpty()) {
            Text(stringResource(if (showTrash) Res.string.solar_history_trash_empty else Res.string.solar_scan_no_runs),
                Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            state = if (showTrash) trashScroll else historyScroll
        ) {
            items(groups.values.toList(), key = { it.first().batchId ?: it.first().id }) { group ->
                val latest = group.first()
                val id = latest.batchId ?: latest.id
                val title = if (latest.batchId == null) latest.title else stringResource(Res.string.solar_hardware_auto)
                val summary = stringResource(Res.string.solar_scan_run_summary, group.sumOf { it.legs.size },
                    group.sumOf { run -> run.legs.sumOf { it.recordingFrames } })
                val date = latest.date
                SolarHistoryRow(
                    icon = if (latest.batchId == null) Icons.Default.Image else Icons.Default.BurstMode,
                    title = title, subtitle = "$date · $summary", note = null,
                    enabled = !historyUpdating, onClick = if (showTrash) null else ({ selected = id })
                ) {
                    if (showTrash) IconButton(enabled = canUpdate, onClick = {
                        onUpdate(group.map { it.id }, SolarHistoryAction.RESTORE)
                    }) {
                        Icon(Icons.Default.Restore, stringResource(Res.string.restore))
                    }
                    SolarHistoryActionsMenu(stringResource(Res.string.media_file_actions, title),
                        Modifier.testTag("solar-history-menu-$id"), enabled = canUpdate) { close ->
                        DropdownMenuItem(
                            text = { Text(stringResource(if (showTrash) Res.string.solar_history_delete else Res.string.media_move_to_trash)) },
                            onClick = { close(); pending = group.map { it.id } }
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(start = 52.dp))
            }
        }
    }

    LaunchedEffect(groups) {
        if (selected !in groups) selected = null
    }
    groups[selected]?.let { results ->
        resultsDialog(
            results,
            { selected = null },
            if (canUpdate && results.size > 1) { id ->
                selected = null
                pending = listOf(id)
            } else null
        )
    }
    if (pending.isNotEmpty()) {
        val action = if (showTrash) SolarHistoryAction.DELETE else SolarHistoryAction.TRASH
        val title = when {
            confirmEmpty -> Res.string.empty_trash
            showTrash -> Res.string.solar_history_delete
            else -> Res.string.media_move_to_trash
        }
        val dismiss = { pending = emptyList<String>(); confirmEmpty = false }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(title)) },
            text = { Text(pluralStringResource(
                if (showTrash) Res.plurals.solar_history_delete_confirm else Res.plurals.solar_history_trash_confirm,
                pending.size, pending.size
            )) },
            confirmButton = {
                TextButton(enabled = canUpdate, modifier = Modifier.testTag("solar-history-confirm-${action.name.lowercase()}"),
                    onClick = { onUpdate(pending, action); dismiss() }) {
                    Text(stringResource(title), color = if (showTrash) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = dismiss) { Text(stringResource(Res.string.cancel)) }
            }
        )
    }
}

@Composable
fun SharedSolarResultsDialog(
    records: List<SolarRunUi>,
    onDismiss: () -> Unit,
    onTrashRun: ((String) -> Unit)? = null,
    onOpenResult: (SolarProductFileUi) -> Unit
) {
    val first = records.firstOrNull() ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (first.batchId == null) first.title else stringResource(Res.string.solar_hardware_auto)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(records.sortedBy { it.legs.firstOrNull()?.number }, key = { it.id }) { run ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (run.batchId != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(run.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                if (onTrashRun != null) TextButton(onClick = { onTrashRun(run.id) }) {
                                    Text(stringResource(Res.string.media_move_to_trash))
                                }
                            }
                        }
                        run.legs.forEach { leg ->
                            leg.coverage?.let { coverage ->
                                Text(stringResource(Res.string.solar_scan_coverage_report, formatDecimal(coverage.startBlankArcsec, 0),
                                    formatDecimal(coverage.endBlankArcsec, 0), formatDecimal(coverage.stableCoverageFraction * 100.0, 1)),
                                    style = MaterialTheme.typography.bodySmall)
                                if (coverage.accelerationOverlapsDisk || coverage.decelerationOverlapsDisk) {
                                    Text(stringResource(Res.string.solar_scan_coverage_warning), color = MaterialTheme.colorScheme.error)
                                }
                            }
                            if (leg.slitReports.isNotEmpty() ||
                                leg.slitTracking.requested != SolarSlitMode.OFF
                            ) {
                                SolarSlitRunMode(leg.slitTracking, leg.slitReports.lastOrNull()?.status)
                                SolarSlitDiagnostics(leg.slitReports)
                            }
                            leg.files.chunked(2).forEach { row ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                                    row.forEach { file ->
                                        val product = SolarOutputProduct.entries.firstOrNull { it.name == file.product }
                                        TextButton(onClick = { onOpenResult(file) }, modifier = Modifier.weight(1f)) {
                                            Text(if (product != null) stringResource(sharedSolarProductLabel(product)) else file.name)
                                        }
                                    }
                                    if (row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                        run.warnings.forEach { warning ->
                            Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.close)) } }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SolarHistoryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    note: String?,
    enabled: Boolean,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit
) {
    val selectLabel = stringResource(Res.string.media_batch_select)
    val interaction = if (onClick == null) Modifier else Modifier.combinedClickable(
        enabled = enabled, onClick = onClick, onLongClick = onLongClick, onLongClickLabel = selectLabel
    )
    Row(modifier.fillMaxWidth().then(interaction)
        .heightIn(min = 60.dp).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = .12f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
            // Preserve the sequence number at the end of a capture name when text is enlarged.
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (LocalDensity.current.fontScale >= 1.3f) 2 else 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            note?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        actions()
    }
}

@Composable
private fun SolarHistoryActionsMenu(
    description: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable (close: () -> Unit) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled, modifier = modifier) {
            Icon(Icons.Default.MoreVert, description)
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            content { expanded = false }
        }
    }
}
