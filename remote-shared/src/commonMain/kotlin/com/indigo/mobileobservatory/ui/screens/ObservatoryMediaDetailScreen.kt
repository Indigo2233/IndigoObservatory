package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryMediaPlayer
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryProgressBar
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryMediaDetailScreen(
    state: ObservatorySessionUi,
    item: ObservatoryMediaItem,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    onOpenFullscreen: (ImageBitmap) -> Unit = {},
    contentSlot: (@Composable (Modifier) -> Unit)? = null,
    /** Optional client editor entry for a downloaded copy. Android supplies the native editor. */
    onLocalEdit: ((ObservatoryMediaItem) -> Unit)? = null
) {
    val media = state.media
    val readAllowed = state.canReadRestricted && state.capabilities.filesRead
    val canControl = state.canControl
    val preview = state.mediaPreview?.takeIf { it.itemId == item.id }
    val availability = previewAvailability(item.kind, item.sizeBytes, media.canPreviewFrames)
    val frameCount = (preview?.frameCount ?: 1).coerceAtLeast(1)
    val frameIndex = (preview?.frameIndex ?: 0).coerceIn(0, frameCount - 1)
    val framesPlayable = canPlayMediaFrames(item.kind, frameCount, media.canPreviewFrames)
    val playingAllowed = readAllowed && canControl &&
        availability == MediaPreviewAvailability.READY && framesPlayable

    var playing by remember(item.id) { mutableStateOf(false) }
    var playbackProblem by remember(item.id) { mutableStateOf(MediaProblem.NONE) }
    val latestPreview by rememberUpdatedState(preview)
    val latestFrameCount by rememberUpdatedState(frameCount)
    val latestActions by rememberUpdatedState(actions)

    LaunchedEffect(item.id, canControl, readAllowed, availability) {
        playing = false
        playbackProblem = MediaProblem.NONE
        if (readAllowed && canControl && availability == MediaPreviewAvailability.READY) {
            actions.media.preview(item)
        }
    }

    // Sequential Host frame requests pace playback by response arrival plus the kind interval.
    LaunchedEffect(playing, item.id, playingAllowed) {
        if (!playing) return@LaunchedEffect
        if (!playingAllowed) {
            playing = false
            return@LaunchedEffect
        }
        val interval = playableFrameIntervalMs(item.kind)
        val timeout = frameRequestTimeoutMs(item.kind)
        var target = playbackStartFrame(latestPreview?.frameIndex ?: 0, latestFrameCount)
        try {
            while (isActive && playing) {
                val count = latestFrameCount
                if (count <= 1) break
                if (target !in 0 until count) target = 0
                val shown = latestPreview
                val displayed = shown != null && shown.frameIndex == target &&
                    !shown.loading && shown.bitmap != null && shown.error == null
                if (!displayed) {
                    val before = latestPreview
                    latestActions.media.previewFrame(item, target)
                    // The controller publishes the requested index with loading=true before the
                    // frame arrives. Wait for a new, settled preview object instead of the old one.
                    val settledState = withTimeoutOrNull(timeout) {
                        snapshotFlow { latestPreview }.first { current ->
                            current != null && current !== before &&
                                current.frameIndex == target && !current.loading
                        }
                    }
                    if (!isActive || !playing) break
                    if (settledState == null) {
                        playbackProblem = MediaProblem.TIMEOUT
                        break
                    }
                    val settledError = settledState.error?.takeIf(String::isNotBlank)
                    if (settledError != null) {
                        playbackProblem = classifyMediaError(settledError).let { problem ->
                            if (problem == MediaProblem.NONE) MediaProblem.GENERAL else problem
                        }
                        break
                    }
                }
                if (interval > 0L) delay(interval)
                val next = nextPlaybackFrame(target, latestFrameCount)
                if (next == null) break
                target = next
            }
        } finally {
            if (playing) playing = false
        }
    }

    fun requestFrame(rawIndex: Int) {
        if (!canControl || !media.canPreviewFrames ||
            availability != MediaPreviewAvailability.READY || frameCount <= 1
        ) return
        val target = rawIndex.coerceIn(0, frameCount - 1)
        if (playing) playing = false
        playbackProblem = MediaProblem.NONE
        if (target != frameIndex) actions.media.previewFrame(item, target)
    }

    val togglePlayback: () -> Unit = {
        if (playingAllowed) {
            playbackProblem = MediaProblem.NONE
            playing = !playing
        }
    }

    val errorProblem = classifyMediaError(preview?.error)
    val previewErrorText = preview?.error?.takeIf { it.isNotBlank() }?.let { raw ->
        when (errorProblem) {
            MediaProblem.TIMEOUT -> stringResource(Res.string.media_parity_preview_timeout)
            MediaProblem.PERMISSION -> stringResource(Res.string.observatory_read_only)
            MediaProblem.TOO_LARGE -> stringResource(Res.string.media_parity_preview_too_large)
            else -> raw
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ObservatorySubpageHeader(
            title = item.name,
            onBack = actions.navigation::closePage
        )
        when {
            !readAllowed -> {
                ObservatoryNotice(
                    title = stringResource(Res.string.observatory_read_only),
                    body = state.control.reason ?: stringResource(Res.string.observatory_read_only),
                    tone = NoticeTone.WARNING,
                    modifier = Modifier.fillMaxWidth()
                )
                MediaSummaryCard(item)
            }
            !canControl -> {
                ObservatoryNotice(
                    title = stringResource(Res.string.observatory_read_only),
                    body = state.control.reason ?: stringResource(Res.string.media_parity_permission_hint),
                    tone = NoticeTone.WARNING,
                    modifier = Modifier.fillMaxWidth()
                )
                MediaSummaryCard(item)
            }
            else -> {
                media.transfer?.takeIf { it.itemId == item.id }?.let { transfer ->
                    ObservatoryCard {
                        Text(
                            stringResource(Res.string.observatory_media_downloading, transfer.name),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        val fraction = if (transfer.totalBytes > 0L) {
                            (transfer.doneBytes.toFloat() / transfer.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        ObservatoryProgressBar(fraction, Modifier.fillMaxWidth())
                        Text(
                            "${formatMediaSize(transfer.doneBytes)} / ${formatMediaSize(transfer.totalBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                val previewModifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (frameCount > 1) 4f / 3f else 16f / 9f)
                when {
                    contentSlot != null -> contentSlot(previewModifier)
                    availability != MediaPreviewAvailability.READY -> Box(
                        modifier = previewModifier
                            .background(Color.Black)
                            .testTag("media-preview-placeholder"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(
                                when (availability) {
                                    MediaPreviewAvailability.TOO_LARGE ->
                                        Res.string.media_parity_preview_too_large
                                    MediaPreviewAvailability.FRAME_PREVIEW_UNSUPPORTED ->
                                        Res.string.media_parity_frame_preview_unavailable
                                    MediaPreviewAvailability.UNSUPPORTED_KIND ->
                                        Res.string.media_parity_media_unsupported
                                    MediaPreviewAvailability.READY ->
                                        Res.string.observatory_media_preview_unavailable
                                }
                            ),
                            color = Color.White.copy(alpha = 0.8f),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    else -> {
                        val bitmap = preview?.bitmap
                        val loadingPreview = preview == null || preview.loading ||
                            (bitmap == null && previewErrorText == null)
                        ObservatoryMediaPlayer(
                            image = bitmap,
                            imageDescription = item.name,
                            frameIndex = frameIndex,
                            frameCount = frameCount,
                            playing = playing,
                            canPlay = playingAllowed,
                            loading = loadingPreview,
                            error = previewErrorText,
                            onTogglePlay = togglePlayback,
                            onSeek = { target -> requestFrame(target) },
                            onStep = { delta ->
                                requestFrame(stepMediaFrame(frameIndex, frameCount, delta))
                            },
                            modifier = previewModifier,
                            placeholder = {
                                Text(
                                    stringResource(Res.string.observatory_media_preview_unavailable),
                                    color = Color.White.copy(alpha = 0.75f),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            },
                            onImageClick = bitmap?.let { image ->
                                { onOpenFullscreen(image) }
                            },
                            imageTestTag = "media-preview-image",
                            playerTestTag = "media-preview-player"
                        )
                    }
                }

                val problem = if (playbackProblem != MediaProblem.NONE) {
                    playbackProblem
                } else {
                    errorProblem
                }
                if (problem != MediaProblem.NONE) {
                    ObservatoryNotice(
                        title = stringResource(
                            when (problem) {
                                MediaProblem.TIMEOUT -> Res.string.media_parity_frame_timeout
                                MediaProblem.PERMISSION -> Res.string.observatory_read_only
                                else -> Res.string.media_parity_preview_failed
                            }
                        ),
                        body = when (problem) {
                            MediaProblem.TIMEOUT -> stringResource(Res.string.media_parity_preview_timeout)
                            MediaProblem.PERMISSION -> stringResource(Res.string.media_parity_permission_hint)
                            MediaProblem.TOO_LARGE -> stringResource(Res.string.media_parity_preview_too_large)
                            MediaProblem.GENERAL -> previewErrorText
                                ?: stringResource(Res.string.media_parity_preview_failed)
                            MediaProblem.NONE -> ""
                        },
                        tone = NoticeTone.WARNING,
                        modifier = Modifier.fillMaxWidth(),
                        primaryAction = {
                            ObservatoryActionButton(
                                text = stringResource(Res.string.observatory_retry),
                                onClick = {
                                    playbackProblem = MediaProblem.NONE
                                    if (media.canPreviewFrames && frameCount > 1) {
                                        actions.media.previewFrame(item, frameIndex)
                                    } else {
                                        actions.media.preview(item)
                                    }
                                }
                            )
                        }
                    )
                }

                MediaActionCard(
                    item = item,
                    state = state,
                    actions = actions,
                    frameIndex = frameIndex,
                    frameCount = frameCount,
                    onLocalEdit = onLocalEdit
                )
            }
        }
    }
}

@Composable
private fun MediaSummaryCard(item: ObservatoryMediaItem) {
    ObservatoryCard(title = item.name) {
        ObservatoryItemLine(
            stringResource(Res.string.observatory_media_title),
            "${item.kind.uppercase().ifBlank { "FILE" }} · ${formatMediaSize(item.sizeBytes)}"
        )
    }
}

@Composable
private fun MediaActionCard(
    item: ObservatoryMediaItem,
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    frameIndex: Int,
    frameCount: Int,
    onLocalEdit: ((ObservatoryMediaItem) -> Unit)?
) {
    val media = state.media
    val canControl = state.canControl
    val localEditor = onLocalEdit
    val editAvailable = canControl && mediaKindSupportsClientEdit(item.kind) &&
        (media.canEdit || localEditor != null)
    ObservatoryCard(title = item.name) {
        ObservatoryItemLine(
            stringResource(Res.string.observatory_media_title),
            "${item.kind.uppercase().ifBlank { "FILE" }} · ${formatMediaSize(item.sizeBytes)}"
        )
        if (frameCount > 1) {
            ObservatoryItemLine(
                stringResource(Res.string.media_parity_frame_counter_label),
                stringResource(
                    Res.string.media_parity_frame_counter,
                    frameIndex + 1,
                    frameCount
                )
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (media.canDownload) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_media_download),
                    onClick = { actions.media.download(item) },
                    enabled = canControl,
                    tone = ObservatoryButtonTone.PRIMARY,
                    modifier = Modifier.weight(1f)
                )
            }
            if (media.canPlateSolve) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_media_plate_solve),
                    onClick = { actions.media.plateSolve(item) },
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (media.canShare) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_media_share),
                    onClick = { actions.media.share(item) },
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
            }
            if (editAvailable) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_media_edit),
                    onClick = {
                        if (localEditor != null) localEditor(item)
                        else actions.media.edit(item)
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            if (media.canPostStack &&
                media.postStackKinds?.contains(item.kind.uppercase()) != false
            ) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_media_post_stack),
                    onClick = { actions.media.postStack(item) },
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (canControl && !editAvailable && mediaKindSupportsClientEdit(item.kind)) {
            Text(
                stringResource(Res.string.media_parity_edit_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (canControl) {
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_media_move_trash),
                onClick = { actions.media.moveToTrash(item) },
                enabled = canControl,
                tone = ObservatoryButtonTone.DANGER,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
