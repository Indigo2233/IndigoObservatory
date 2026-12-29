package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard

/** Only the debug host supplies these labels and invokes the screen. */
data class UvcDiagnosticLabels(
    val title: String, val connect: String, val select: String, val refresh: String,
    val start: String, val stop: String, val stopping: String, val permission: String,
    val waiting: String, val receiving: String, val firstFrame: String, val log: String, val copy: String,
    val readback: String, val save: String, val settings: UvcSettingsLabels
)

@Composable
fun UvcDiagnosticScreen(
    labels: UvcDiagnosticLabels,
    devices: List<Pair<Int, String>>,
    busy: Boolean,
    running: Boolean,
    stopping: Boolean,
    selected: Int?,
    attachment: Long,
    modes: List<Pair<String, String>>,
    readback: String,
    firstFrame: ImageBitmap?,
    metadata: String?,
    saving: Boolean,
    displayError: String?,
    events: List<String>,
    refresh: () -> Unit,
    select: (Int) -> Unit,
    start: (Long, UvcDiagnosticDraft) -> Unit,
    save: () -> Unit,
    stop: () -> Unit,
    copyLog: () -> Unit
) {
    var draft by remember(attachment) { mutableStateOf(UvcDiagnosticDraft()) }
    val scroll = rememberLazyListState()
    LaunchedEffect(busy) { if (busy) scroll.scrollToItem(0) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
            // Keep Stop reachable while browsing a long list of advertised modes.
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(labels.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                when {
                    busy -> ObservatoryActionButton(
                        if (stopping) labels.stopping else labels.stop, stop,
                        enabled = !stopping, tone = ObservatoryButtonTone.DANGER
                    )
                    devices.isEmpty() -> ObservatoryActionButton(labels.refresh, refresh)
                    else -> ObservatoryActionButton(
                        labels.start, { start(attachment, draft) },
                        enabled = selected != null && draft.valid(modes) && !saving, tone = ObservatoryButtonTone.PRIMARY
                    )
                }
            }
            LazyColumn(
                state = scroll,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                item {
                    ObservatoryCard {
                        if (displayError != null) Text(displayError, color = MaterialTheme.colorScheme.error)
                        if (!busy && devices.isEmpty()) {
                            Text(labels.connect)
                        } else if (!busy) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(labels.select, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                TextButton(onClick = refresh) { Text(labels.refresh) }
                            }
                            Column(Modifier.selectableGroup()) {
                                devices.forEach { (id, name) ->
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                            selected = selected == id, role = Role.RadioButton, onClick = { select(id) }
                                        ),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        RadioButton(selected = selected == id, onClick = null)
                                        Text(name)
                                    }
                                }
                            }
                            if (selected != null) key(attachment) {
                                UvcSettings(labels.settings, modes, draft) { draft = it }
                            }
                        } else {
                            Text(when {
                                stopping -> labels.stopping
                                !running -> labels.permission
                                firstFrame == null && displayError == null -> labels.waiting
                                else -> labels.receiving
                            })
                        }
                    }
                }
                if (readback.isNotEmpty()) item {
                    ObservatoryCard(title = labels.readback) {
                        Text(readback, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (firstFrame != null) item {
                    ObservatoryCard {
                        Text("${labels.firstFrame} · ${firstFrame.width} × ${firstFrame.height}",
                            style = MaterialTheme.typography.labelLarge)
                        Image(
                            firstFrame, labels.firstFrame,
                            Modifier.fillMaxWidth().heightIn(max = 240.dp),
                            contentScale = ContentScale.Fit
                        )
                        if (metadata != null) Text(metadata, style = MaterialTheme.typography.bodySmall)
                        if (!busy) ObservatoryActionButton(labels.save, save, enabled = !saving)
                    }
                }
                if (events.isNotEmpty()) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(labels.log, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = copyLog) { Text(labels.copy) }
                        }
                    }
                    items(events.size) { index ->
                        Text(
                            events[events.lastIndex - index], fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
