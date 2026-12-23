package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryFullscreenImageViewer
import com.indigo.mobileobservatory.ui.components.ObservatoryStatusChip
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.theme.MobileObservatoryTheme
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun RemoteLiveApp() {
    val controller = remember { RemoteLiveController() }
    DisposableEffect(controller) {
        controller.start()
        onDispose { controller.close() }
    }
    RemoteLivePage(controller)
}

@Composable
internal fun RemoteLivePage(
    controller: RemoteLiveController,
    modifier: Modifier = Modifier,
) {
    val state by controller.state.collectAsState(initial = controller.state.value)
    var redNightMode by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var saveBusy by remember { mutableStateOf(false) }
    var saveOutcome by remember { mutableStateOf<Boolean?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(state.phase, state.preview) {
        val active = state.phase == RemoteLivePhase.LIVE || state.phase == RemoteLivePhase.PAUSED
        if (!active || state.preview == null) fullscreen = false
        if (state.phase == RemoteLivePhase.ENDED ||
            state.phase == RemoteLivePhase.UNAVAILABLE ||
            state.phase == RemoteLivePhase.CONNECTING
        ) {
            saveOutcome = null
        }
    }
    LaunchedEffect(saveOutcome) {
        if (saveOutcome != null) {
            delay(3_000)
            saveOutcome = null
        }
    }

    MobileObservatoryTheme(redNightMode = redNightMode) {
        Surface(
            modifier = modifier.fillMaxSize().testTag("live-public-page"),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ) {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    LiveHeader(
                        state = state,
                        redNightMode = redNightMode,
                        onToggleRedNight = { redNightMode = !redNightMode },
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        val snapshot = state.snapshot
                        val broadcast = snapshot?.broadcast
                        val active = state.phase == RemoteLivePhase.LIVE ||
                            state.phase == RemoteLivePhase.PAUSED
                        if (active && snapshot != null && broadcast != null) {
                            LiveContent(
                                state = state,
                                snapshot = snapshot,
                                broadcast = broadcast,
                                saveBusy = saveBusy,
                                saveOutcome = saveOutcome,
                                onSelectSource = controller::selectSource,
                                onOpenFullscreen = {
                                    if (state.preview != null) fullscreen = true
                                },
                                onSave = {
                                    if (!saveBusy) {
                                        saveBusy = true
                                        scope.launch {
                                            saveOutcome = controller.savePreview()
                                            saveBusy = false
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            LiveStatusPanel(
                                phase = state.phase,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                }

                val preview = state.preview
                val fullscreenAllowed = state.phase == RemoteLivePhase.LIVE ||
                    state.phase == RemoteLivePhase.PAUSED
                if (fullscreen && preview != null && fullscreenAllowed) {
                    ObservatoryFullscreenImageViewer(
                        image = preview,
                        onDismiss = { fullscreen = false },
                        rotateDescription = stringResource(Res.string.live_public_rotate_image),
                        closeDescription = stringResource(Res.string.live_public_exit_fullscreen),
                        modifier = Modifier.fillMaxSize().zIndex(2f),
                    )
                }
                if (!fullscreen) {
                    RemoteIrisOverlay(
                        state = state.iris,
                        canAsk = state.phase == RemoteLivePhase.LIVE,
                        paused = state.phase == RemoteLivePhase.PAUSED,
                        onAsk = controller::askIris,
                        onCancel = controller::cancelIris,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).zIndex(3f),
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveHeader(
    state: RemoteLiveUiState<ImageBitmap>,
    redNightMode: Boolean,
    onToggleRedNight: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(Res.string.live_public_brand),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ObservatoryStatusChip(
                text = liveStatusText(state.phase),
                tone = liveStatusTone(state.phase),
                modifier = Modifier
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("live-status"),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val snapshot = state.snapshot
            val viewing = state.phase == RemoteLivePhase.LIVE ||
                state.phase == RemoteLivePhase.PAUSED
            if (viewing && snapshot?.showViewerCount == true && snapshot.viewerCount != null) {
                ObservatoryStatusChip(
                    text = stringResource(
                        Res.string.live_public_viewer_count,
                        snapshot.viewerCount.toString(),
                    ),
                    tone = ObservatoryButtonTone.NEUTRAL,
                    modifier = Modifier.testTag("live-viewer-count"),
                )
            }
            ObservatoryActionButton(
                text = stringResource(
                    if (redNightMode) Res.string.live_public_normal_mode
                    else Res.string.live_public_red_mode
                ),
                onClick = onToggleRedNight,
                tone = if (redNightMode) ObservatoryButtonTone.WARNING
                else ObservatoryButtonTone.NEUTRAL,
                modifier = Modifier.testTag("live-red-mode"),
            )
        }
    }
}

@Composable
private fun LiveStatusPanel(
    phase: RemoteLivePhase,
    modifier: Modifier = Modifier,
) {
    val detail = when (phase) {
        RemoteLivePhase.ENDED -> stringResource(Res.string.live_public_ended_detail)
        RemoteLivePhase.UNAVAILABLE -> stringResource(Res.string.live_public_unavailable_detail)
        RemoteLivePhase.CONNECTING -> stringResource(Res.string.live_public_waiting_frame)
        RemoteLivePhase.LIVE, RemoteLivePhase.PAUSED -> ""
    }
    Column(
        modifier = modifier
            .widthIn(max = 420.dp)
            .padding(24.dp)
            .testTag("live-status-message"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (detail.isNotBlank()) {
            Text(
                text = detail,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LiveContent(
    state: RemoteLiveUiState<ImageBitmap>,
    snapshot: RemoteLiveSnapshot,
    broadcast: RemoteLiveBroadcast,
    saveBusy: Boolean,
    saveOutcome: Boolean?,
    onSelectSource: (RemoteLiveSource) -> Unit,
    onOpenFullscreen: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 860.dp
        if (wide) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LiveStage(
                    state = state,
                    broadcast = broadcast,
                    saveBusy = saveBusy,
                    saveOutcome = saveOutcome,
                    onSelectSource = onSelectSource,
                    onOpenFullscreen = onOpenFullscreen,
                    onSave = onSave,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                LiveInfoPanel(
                    state = state,
                    snapshot = snapshot,
                    broadcast = broadcast,
                    modifier = Modifier.width(360.dp).fillMaxHeight(),
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LiveStage(
                    state = state,
                    broadcast = broadcast,
                    saveBusy = saveBusy,
                    saveOutcome = saveOutcome,
                    onSelectSource = onSelectSource,
                    onOpenFullscreen = onOpenFullscreen,
                    onSave = onSave,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                LiveInfoPanel(
                    state = state,
                    snapshot = snapshot,
                    broadcast = broadcast,
                    modifier = Modifier.fillMaxWidth().weight(0.45f),
                )
            }
        }
    }
}

@Composable
private fun LiveStage(
    state: RemoteLiveUiState<ImageBitmap>,
    broadcast: RemoteLiveBroadcast,
    saveBusy: Boolean,
    saveOutcome: Boolean?,
    onSelectSource: (RemoteLiveSource) -> Unit,
    onOpenFullscreen: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = broadcast.title.ifBlank { stringResource(Res.string.live_public_brand) }
    val imageDescription = stringResource(Res.string.live_public_image_description, title)
    val preview = state.preview
    val capturedAtMs = state.previewCapturedAtMs
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = Color.Black,
        border = BorderStroke(1.dp, ObservatoryTheme.colors.hairline),
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (preview != null) {
                    Image(
                        bitmap = preview,
                        contentDescription = imageDescription,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().testTag("live-frame"),
                    )
                } else {
                    Text(
                        text = stringResource(
                            if (state.phase == RemoteLivePhase.PAUSED) {
                                Res.string.live_public_paused_short
                            } else {
                                Res.string.live_public_waiting_frame
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp).testTag("live-waiting"),
                    )
                }
                // Transient feedback must not move the source buttons under a pointer.
                if (saveOutcome != null) {
                    Text(
                        text = stringResource(
                            if (saveOutcome) Res.string.live_public_save_started
                            else Res.string.live_public_save_failed
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (saveOutcome) {
                            ObservatoryTheme.colors.status.ready
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(8.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag("live-save-status"),
                    )
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.compareEnabled) {
                        Text(
                            text = stringResource(Res.string.live_public_source_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RemoteLiveSource.entries.forEach { source ->
                                if (source in state.publicSources) {
                                    ObservatoryActionButton(
                                        text = liveSourceText(source),
                                        onClick = { onSelectSource(source) },
                                        enabled = state.phase == RemoteLivePhase.LIVE,
                                        tone = if (state.selectedSource == source) {
                                            ObservatoryButtonTone.PRIMARY
                                        } else {
                                            ObservatoryButtonTone.NEUTRAL
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("live-source-${source.wireName}"),
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Keep the action row in place while the new source's first frame loads.
                        if (preview != null || state.compareEnabled) {
                            ObservatoryActionButton(
                                text = stringResource(Res.string.live_public_fullscreen),
                                onClick = onOpenFullscreen,
                                enabled = preview != null,
                                modifier = Modifier.testTag("live-fullscreen"),
                            )
                        }
                        if (state.canSavePreview) {
                            ObservatoryActionButton(
                                text = stringResource(Res.string.live_public_save_preview),
                                onClick = onSave,
                                enabled = !saveBusy,
                                busy = saveBusy,
                                modifier = Modifier.testTag("live-save-preview"),
                            )
                        }
                        if (capturedAtMs != null) {
                            Text(
                                text = stringResource(
                                    Res.string.live_public_frame_time,
                                    formatLiveFrameTimeUtc(capturedAtMs),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("live-frame-time"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveInfoPanel(
    state: RemoteLiveUiState<ImageBitmap>,
    snapshot: RemoteLiveSnapshot,
    broadcast: RemoteLiveBroadcast,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(end = 2.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.phase == RemoteLivePhase.PAUSED) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Text(
                    text = stringResource(Res.string.live_public_paused_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                )
            }
        }
        if (broadcast.title.isNotBlank()) {
            Text(
                text = broadcast.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.testTag("live-title"),
            )
        }
        val objectType = broadcast.objectType.trim()
        val distance = broadcast.distance.trim()
        if (objectType.isNotBlank() || distance.isNotBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (objectType.isNotBlank()) {
                    Text(
                        text = objectType,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.testTag("live-type"),
                    )
                }
                if (distance.isNotBlank()) {
                    Text(
                        text = distance,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("live-distance"),
                    )
                }
            }
        }
        if (broadcast.description.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, ObservatoryTheme.colors.hairline),
            ) {
                Text(
                    text = broadcast.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp)
                        .testTag("live-description"),
                )
            }
        }
        if (snapshot.showStackStats &&
            (snapshot.stackCount != null || snapshot.totalExposureSeconds != null)
        ) {
            ObservatoryCard(
                title = stringResource(Res.string.live_public_stack_stats_title),
                modifier = Modifier.testTag("live-stack-stats"),
            ) {
                snapshot.stackCount?.let { count ->
                    Text(
                        text = stringResource(
                            Res.string.live_public_stack_count,
                            count.toString(),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                snapshot.totalExposureSeconds?.let { seconds ->
                    Text(
                        text = stringResource(
                            Res.string.live_public_exposure_seconds,
                            formatDecimal(seconds, 1),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun liveStatusText(phase: RemoteLivePhase): String = stringResource(
    when (phase) {
        RemoteLivePhase.CONNECTING -> Res.string.live_public_status_connecting
        RemoteLivePhase.LIVE -> Res.string.live_public_status_live
        RemoteLivePhase.PAUSED -> Res.string.live_public_status_paused
        RemoteLivePhase.ENDED -> Res.string.live_public_status_ended
        RemoteLivePhase.UNAVAILABLE -> Res.string.live_public_status_unavailable
    }
)

private fun liveStatusTone(phase: RemoteLivePhase): ObservatoryButtonTone = when (phase) {
    RemoteLivePhase.CONNECTING -> ObservatoryButtonTone.NEUTRAL
    RemoteLivePhase.LIVE -> ObservatoryButtonTone.GOOD
    RemoteLivePhase.PAUSED -> ObservatoryButtonTone.WARNING
    RemoteLivePhase.ENDED, RemoteLivePhase.UNAVAILABLE -> ObservatoryButtonTone.DANGER
}

@Composable
private fun liveSourceText(source: RemoteLiveSource): String = stringResource(
    when (source) {
        RemoteLiveSource.MAIN -> Res.string.live_public_source_main
        RemoteLiveSource.STACK -> Res.string.live_public_source_stack
    }
)
