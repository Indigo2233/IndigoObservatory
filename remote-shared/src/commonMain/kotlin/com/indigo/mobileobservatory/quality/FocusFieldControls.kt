package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.ui.components.WorkspaceMenu
import com.indigo.mobileobservatory.ui.components.WorkspaceConfirmation
import com.indigo.mobileobservatory.ui.components.WorkspaceDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryBackButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** Appended after the existing action so neither Start nor Stop moves. */
@Composable
fun FocusFieldControls(running: Boolean, modifier: Modifier = Modifier, allowRecording: Boolean = true) {
    val source = LocalFocusField.current ?: return
    key(source.key, running) {
        val recording = allowRecording && source.recording
        var confirm by remember { mutableStateOf(false) }
        var reviewing by rememberSaveable { mutableStateOf(false) }
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (allowRecording) Row(
                Modifier.weight(1f).heightIn(min = 48.dp).testTag("focus-field-record")
                    .toggleable(recording, enabled = !running, role = Role.Checkbox) { enabled ->
                        if (enabled) confirm = true else source.setRecording(false)
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(recording, onCheckedChange = null, enabled = !running)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.focus_field_toggle), style = MaterialTheme.typography.bodyMedium)
            }
            InspectionAction(
                onClick = { reviewing = true }, enabled = !running, modifier = Modifier.testTag("focus-field-open")
            ) { Text(stringResource(Res.string.focus_field_report)) }
        }
        if (confirm && !running && allowRecording) WorkspaceConfirmation(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(Res.string.focus_field_enable)) },
            text = { Text(stringResource(Res.string.focus_field_confirm)) },
            confirmButton = {
                InspectionAction(
                    onClick = { confirm = false; source.setRecording(true) },
                    modifier = Modifier.testTag("focus-field-confirm")
                ) { Text(stringResource(Res.string.focus_field_toggle)) }
            },
            dismissButton = {
                InspectionAction(onClick = { confirm = false }, modifier = Modifier.testTag("focus-field-cancel")) {
                    Text(stringResource(Res.string.observatory_cancel))
                }
            }
        )
        if (reviewing && !running) FocusFieldReportDialog(source) { reviewing = false }
    }
}

/** Read-only history is shared by autofocus and image inspection. A changed
 * authority, scan revision or selection disposes the previous request and view. */
@Composable
internal fun FocusFieldReportDialog(source: FocusFieldSource, frame: StarFrame? = null, onDismiss: () -> Unit) {
    var retry by remember(source.key) { mutableIntStateOf(0) }
    key(source.key, source.revision, retry, frame?.key) {
        var allScans by remember { mutableStateOf(frame == null) }
        var selected by rememberSaveable { mutableStateOf<String?>(null) }
        var region by rememberSaveable { mutableStateOf<Int?>(null) }
        fun back() {
            if (region != null) region = null else onDismiss()
        }
        WorkspaceDialog(onDismissRequest = ::back) {
            Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                Surface(
                    Modifier.widthIn(max = 540.dp).fillMaxWidth().heightIn(max = 720.dp)
                        .testTag("focus-field-dialog"),
                    shape = MaterialTheme.shapes.large, tonalElevation = 6.dp
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (region != null) ObservatoryBackButton(::back, Modifier.testTag("focus-field-back"))
                            Text(
                                stringResource(Res.string.focus_field_report), Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium
                            )
                            if (region == null) {
                                IconButton({ retry++ }, Modifier.testTag("focus-field-refresh")) {
                                    Icon(Icons.Default.Refresh, stringResource(Res.string.star_refresh))
                                }
                            }
                            IconButton(onDismiss, Modifier.testTag("focus-field-close")) {
                                Icon(Icons.Default.Close, stringResource(Res.string.close))
                            }
                        }
                        HorizontalDivider()
                        key(allScans) {
                            FocusRead(load = {
                                if (allScans) source.scans() else frame?.focusScan?.let { linked ->
                                    source.scans().filter { it.id == linked }
                                }.orEmpty()
                            }) { records ->
                                val scan = records.firstOrNull { it.id == selected } ?: records.firstOrNull()
                                if (scan == null) {
                                    Text(
                                        stringResource(if (allScans) Res.string.focus_field_empty else Res.string.focus_field_unmatched),
                                        Modifier.padding(vertical = 16.dp).testTag("focus-field-empty")
                                    )
                                    if (!allScans) {
                                        InspectionAction({ allScans = true }, Modifier.testTag("focus-field-all")) {
                                            Text(stringResource(Res.string.focus_field_all))
                                        }
                                    }
                                } else {
                                    ScanSelection(records, scan, enabled = region == null) { selected = it }
                                    key(scan.id) {
                                        FocusRead(load = {
                                            val raw = requireNotNull(source.report(scan.id))
                                            withContext(Dispatchers.Default) {
                                                parseFocusFieldReport(scan.id, raw, scan.reason)
                                            }
                                        }) { report ->
                                            val detail = region?.let { report.regions[it] }
                                            if (detail == null) FocusOverview(report) { region = it }
                                            else FocusRegionDetail(detail)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun <T : Any> FocusRead(load: suspend () -> T, content: @Composable (T) -> Unit) {
    var retry by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<T?>(null) }
    var failed by remember(retry) { mutableStateOf(false) }
    val foreground = LocalInspectionForeground.current
    LaunchedEffect(retry, foreground) {
        if (!foreground || data != null || failed) return@LaunchedEffect
        try {
            val result = load()
            ensureActive()
            data = result
        } catch (cancelled: CancellationException) {
            ensureActive()
            failed = true
        } catch (_: Exception) {
            failed = true
        }
    }
    val value = data
    when {
        value != null -> content(value)
        failed -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.focus_field_failed), Modifier.weight(1f))
            InspectionAction({ retry++ }, Modifier.testTag("focus-field-retry")) {
                Text(stringResource(Res.string.observatory_retry))
            }
        }
        else -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
    }
}

private fun FocusFieldScan.title() = listOfNotNull(label, filter?.takeIf { it.isNotBlank() }).joinToString(" · ")

@Composable
private fun ScanSelection(
    records: List<FocusFieldScan>,
    selected: FocusFieldScan,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    if (records.size < 2 || !enabled) {
        Text(selected.title(), Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
    } else Box {
        InspectionAction({ expanded = true }, Modifier.fillMaxWidth().testTag("focus-field-scans")) {
            Text(selected.title(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ArrowDropDown, null)
        }
        WorkspaceMenu(expanded, { expanded = false }) {
            records.forEachIndexed { index, scan ->
                DropdownMenuItem(
                    text = { Text(scan.title()) },
                    onClick = { expanded = false; onSelect(scan.id) },
                    modifier = Modifier.testTag("focus-field-scan-$index")
                )
            }
        }
    }
}
