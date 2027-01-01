package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.indigo.mobileobservatory.media.MediaImageEditSettings
import com.indigo.mobileobservatory.media.MediaImageExportFormat
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.Lp750Credit
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryImageZoomState
import com.indigo.mobileobservatory.ui.components.ObservatoryMediaPlayer
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatoryProgressBar
import com.indigo.mobileobservatory.ui.components.ObservatoryZoomableImage
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

/**
 * Remote/session binding for the single shared media detail page.
 * Android local files use the same page through [ObservatoryMediaDetailScreen] with a
 * platform editor adapter; Host frame playback is bound here for CONTROL sessions.
 */
@Composable
fun ObservatoryMediaDetailScreen(
    state: ObservatorySessionUi,
    item: ObservatoryMediaItem,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    onOpenFullscreen: (ImageBitmap) -> Unit = {},
    onLocalEdit: ((ObservatoryMediaItem) -> Unit)? = null,
    onDeleteRequested: (() -> Unit)? = null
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
        if (!playing && preview?.loading == true) return
        val target = rawIndex.coerceIn(0, frameCount - 1)
        if (playing) playing = false
        playbackProblem = MediaProblem.NONE
        if (target != frameIndex) actions.media.previewFrame(item, target)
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
    val transfer = media.transfer?.takeIf { it.itemId == item.id }
    val loadingPreview = readAllowed && canControl && availability == MediaPreviewAvailability.READY &&
        (preview == null || preview.loading || (preview.bitmap == null && previewErrorText == null))
    val fileEntry = mediaItemIsFile(item)
    val shareAllowed = canControl && media.canShare && fileEntry
    val plateSolveAllowed = canControl && media.canPlateSolve &&
        mediaItemSupportsPlateSolve(item)
    val editEntry = canControl && fileEntry && mediaKindSupportsClientEdit(item.kind) &&
        (media.canEdit || onLocalEdit != null)
    val deleteAllowed = canControl && state.capabilities.filesWrite && state.capabilities.filesTrash
    val openFullscreen: (ImageBitmap) -> Unit = onOpenFullscreen

    val detail = ObservatoryMediaDetailUi(
        item = item,
        readAllowed = readAllowed,
        canControl = canControl,
        readOnlyReason = state.control.reason,
        transfer = transfer,
        availability = availability,
        image = preview?.bitmap,
        frameIndex = frameIndex,
        frameCount = frameCount,
        playing = playing,
        canPlay = playingAllowed,
        loading = loadingPreview,
        previewError = previewErrorText,
        previewProblem = errorProblem,
        playbackProblem = playbackProblem,
        canRetryPreview = readAllowed && canControl && availability == MediaPreviewAvailability.READY,
        canDownload = canControl && media.canDownload && fileEntry,
        canShare = shareAllowed,
        canEnterEdit = editEntry,
        canPostStack = canControl && media.canPostStack &&
            media.postStackKinds?.contains(item.kind.uppercase()) != false,
        canPlateSolve = plateSolveAllowed,
        canRename = canControl && state.capabilities.filesWrite && fileEntry,
        canDelete = deleteAllowed,
        canOpenFullscreen = preview?.bitmap != null
    )
    val detailActions = object : ObservatoryMediaDetailActions {
        override fun onBack() = actions.navigation.closePage()

        override fun onTogglePlay() {
            if (playingAllowed) {
                playbackProblem = MediaProblem.NONE
                playing = !playing
            }
        }

        override fun onSeek(index: Int) = requestFrame(index)

        override fun onStep(delta: Int) =
            requestFrame(stepMediaFrame(frameIndex, frameCount, delta))

        override fun onRetryPreview() {
            playbackProblem = MediaProblem.NONE
            if (media.canPreviewFrames && frameCount > 1) {
                actions.media.previewFrame(item, frameIndex)
            } else {
                actions.media.preview(item)
            }
        }

        override fun onOpenFullscreen() {
            preview?.bitmap?.let(openFullscreen)
        }

        override fun onDownload() {
            if (canControl && media.canDownload && fileEntry) actions.media.download(item)
        }
        override fun onShare() {
            if (shareAllowed) actions.media.share(item)
        }
        override fun onPlateSolve() {
            if (plateSolveAllowed) actions.media.plateSolve(item)
        }
        override fun onPostStack() = actions.media.postStack(item)

        override fun onEnterEdit() {
            if (!editEntry) return
            if (onLocalEdit != null) onLocalEdit(item) else actions.media.edit(item)
        }

        override fun onDelete() {
            if (!deleteAllowed) return
            val handler = onDeleteRequested
            if (handler != null) handler() else actions.media.moveToTrash(item)
        }

        override suspend fun rename(stem: String): String? {
            if (!canControl || !state.capabilities.filesWrite || !fileEntry) return null
            actions.media.rename(item, stem)
            return null
        }
    }

    ObservatoryMediaDetailScreen(
        ui = detail,
        actions = detailActions,
        modifier = modifier
    )
}

/**
 * Single shared media detail surface for Android local, Android remote, and Web.
 * Layout, dialogs, playback controls, edit controls, and export controls live here.
 * In a bounded host height the preview takes the remaining page space. An
 * unbounded host receives a viewport-derived preview height instead. Short
 * viewports fall back to internal scrolling while preserving a minimum preview.
 * Platform adapters supply decoded content and scientific processing callbacks.
 */
@Composable
fun ObservatoryMediaDetailScreen(
    ui: ObservatoryMediaDetailUi,
    actions: ObservatoryMediaDetailActions,
    modifier: Modifier = Modifier,
    imageContentSlot: (@Composable (Modifier) -> Unit)? = null,
    shareSlot: (@Composable (Boolean) -> Unit)? = null
) {
    val currentUi by rememberUpdatedState(ui)
    val currentActions by rememberUpdatedState(actions)
    val inlineImageZoomSaver = remember { ObservatoryImageZoomState.saver() }
    val inlineImageZoom = rememberSaveable(
        ui.item.id,
        saver = inlineImageZoomSaver
    ) { ObservatoryImageZoomState() }
    val previewContent: @Composable (Modifier) -> Unit = { previewModifier ->
        MediaDetailPreview(
            ui = ui,
            actions = currentActions,
            imageContentSlot = imageContentSlot,
            inlineImageZoom = inlineImageZoom,
            modifier = previewModifier
        )
    }
    val scope = rememberCoroutineScope()
    val item = ui.item
    val edit = ui.edit
    val uriHandler = LocalUriHandler.current

    var showMetadata by remember(item.id) { mutableStateOf(false) }
    var showFitsHeader by remember(item.id) { mutableStateOf(false) }
    var showLp750Help by remember(item.id) { mutableStateOf(false) }
    var showDiscard by remember(item.id) { mutableStateOf(false) }
    var busyDiscard by remember(item.id) { mutableStateOf(false) }
    var pendingLeave by remember(item.id) { mutableStateOf<(() -> Unit)?>(null) }
    var renameOpen by remember(item.id) { mutableStateOf(false) }
    var renameText by remember(item.id) { mutableStateOf(item.name.substringBeforeLast('.', item.name)) }
    var renameError by remember(item.id) { mutableStateOf<String?>(null) }
    var renaming by remember(item.id) { mutableStateOf(false) }

    fun leaveGuarded(action: () -> Unit) {
        val latest = currentUi
        if (latest.edit.dirty || latest.edit.exporting) {
            pendingLeave = action
            showDiscard = true
        } else {
            action()
        }
    }

    fun requestBack() {
        if (busyDiscard) return
        val latest = currentUi
        val current = currentActions
        when {
            showMetadata -> { showMetadata = false; return }
            showFitsHeader -> { showFitsHeader = false; return }
            showLp750Help -> { showLp750Help = false; return }
            showDiscard -> { showDiscard = false; pendingLeave = null; return }
            renameOpen -> { if (!renaming) { renameOpen = false; renameError = null }; return }
            inlineImageZoom.resetZoomIfTransformed() -> return
            current.interceptBack() -> return
            latest.edit.exporting -> {
                pendingLeave = { current.onBack() }
                showDiscard = true
                return
            }
            latest.edit.active -> {
                current.onEditActiveChange(false)
                return
            }
            else -> leaveGuarded { current.onBack() }
        }
    }

    ObservatoryPopupBackHandler(enabled = true) { requestBack() }

    val problem = when {
        ui.playbackProblem != MediaProblem.NONE -> ui.playbackProblem
        ui.previewProblem != MediaProblem.NONE -> ui.previewProblem
        ui.previewError != null -> classifyMediaError(ui.previewError)
        else -> MediaProblem.NONE
    }
    val editUnavailable = ui.readAllowed && ui.canControl && mediaItemIsFile(item) &&
        mediaKindSupportsClientEdit(item.kind) &&
        !ui.edit.inlineCapable && !ui.canEnterEdit

    SubcomposeLayout(modifier = modifier.fillMaxWidth()) { constraints ->
        val bounded = constraints.hasBoundedHeight
        val viewportWidth = if (constraints.hasBoundedWidth) constraints.maxWidth.toDp() else 0.dp
        val viewportHeight = if (bounded) constraints.maxHeight.toDp() else 0.dp
        val landscapeLayout = bounded && constraints.hasBoundedWidth && ui.readAllowed &&
            viewportWidth >= DetailLandscapeMinWidth && viewportWidth > viewportHeight
        val placeables = subcompose(if (landscapeLayout) "landscape" else "portrait") {
            val density = LocalDensity.current
            val windowHeight = with(density) {
                LocalWindowInfo.current.containerSize.height.toDp()
            }
            var surfaceSize by remember { mutableStateOf(IntSize.Zero) }
            var headerSize by remember { mutableStateOf(IntSize.Zero) }
            val pageHeight = if (bounded) viewportHeight else windowHeight
            val previewHeight = if (pageHeight > 0.dp) {
                (pageHeight * 0.55f).coerceAtLeast(220.dp)
            } else {
                (viewportWidth * 0.75f).coerceAtLeast(220.dp)
            }
            val editPanelMaxHeight = if (pageHeight > 0.dp) {
                minOf(DetailEditPanelPreferredMaxHeight, pageHeight * 0.45f)
            } else DetailEditPanelPreferredMaxHeight
            val pageModifier = when {
                bounded && ui.readAllowed -> Modifier.fillMaxSize()
                bounded -> Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                else -> Modifier.fillMaxWidth()
            }
            val editingInline = mediaItemIsFile(item) && ui.edit.active && ui.edit.inlineCapable
            val measuredAvailable = with(density) {
                if (surfaceSize.height > 0) {
                    (surfaceSize.height - headerSize.height).coerceAtLeast(0).toDp()
                } else null
            }
            val previewAndEditAvailable = measuredAvailable ?: (pageHeight - 160.dp).coerceAtLeast(0.dp)
            if (landscapeLayout) {
                val panelWidth = (viewportWidth * DetailLandscapePanelFraction)
                    .coerceIn(DetailLandscapePanelMinWidth, DetailLandscapePanelMaxWidth)
                Row(
                    modifier = Modifier.fillMaxSize().testTag("media-detail-landscape"),
                    horizontalArrangement = Arrangement.spacedBy(DetailLandscapeGap)
                ) {
                    Surface(
                        modifier = Modifier.weight(1f).fillMaxHeight().testTag("media-detail-preview-pane"),
                        color = Color.Black,
                        contentColor = ObservatoryTheme.colors.onImage,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        previewContent(Modifier.fillMaxSize())
                    }
                    MediaDetailLandscapePanel(
                        ui = ui,
                        actions = currentActions,
                        item = item,
                        editingInline = editingInline,
                        editUnavailable = editUnavailable,
                        problem = problem,
                        panelWidth = panelWidth,
                        onBack = ::requestBack,
                        onInfo = {
                            if (ui.metadata.fitsHeader != null) showFitsHeader = true
                            else showMetadata = true
                        },
                        onRename = {
                            renameText = item.name.substringBeforeLast('.', item.name)
                            renameError = null
                            renameOpen = true
                        },
                        onDelete = { leaveGuarded { currentActions.onDelete() } },
                        onLp750Help = { showLp750Help = true },
                        onLeaveAction = ::leaveGuarded,
                        onShowFitsHeader = { showFitsHeader = true },
                        onShowMetadata = { showMetadata = true },
                        onRetryPreview = currentActions::onRetryPreview,
                        onViewSaved = { leaveGuarded { currentActions.onViewSaved() } },
                        onViewLinearSource = { leaveGuarded { currentActions.onViewLinearSource() } },
                        shareSlot = shareSlot
                    )
                }
            } else {
                Column(
                    modifier = pageModifier,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        modifier = if (bounded && ui.readAllowed) {
                            Modifier.fillMaxWidth().weight(1f)
                        } else {
                            Modifier.fillMaxWidth()
                        },
                        color = Color.Black,
                        contentColor = ObservatoryTheme.colors.onImage,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(
                            modifier = if (bounded && ui.readAllowed) {
                                Modifier.fillMaxSize().onSizeChanged { surfaceSize = it }
                            } else {
                                Modifier.fillMaxWidth()
                            }
                        ) {
                            Column(Modifier.fillMaxWidth().onSizeChanged { headerSize = it }) {
                                MediaDetailToolbar(
                                    ui = ui,
                                    actions = currentActions,
                                    onBack = ::requestBack,
                                    onInfo = {
                                        if (ui.metadata.fitsHeader != null) showFitsHeader = true
                                        else showMetadata = true
                                    },
                                    onRename = {
                                        renameText = item.name.substringBeforeLast('.', item.name)
                                        renameError = null
                                        renameOpen = true
                                    },
                                    onDelete = { leaveGuarded { currentActions.onDelete() } },
                                    onLp750Help = { showLp750Help = true }
                                )

                                if (ui.readAllowed) {
                                    MediaDetailActionRow(
                                        ui = ui,
                                        actions = currentActions,
                                        onLeaveAction = ::leaveGuarded,
                                        onShowFitsHeader = { showFitsHeader = true },
                                        onShowMetadata = { showMetadata = true },
                                        shareSlot = shareSlot
                                    )
                                    MediaDetailMetaLine(ui)
                                    ui.transfer?.let { MediaDetailTransfer(it) }
                                    if (problem != MediaProblem.NONE) {
                                        MediaDetailProblemNotice(
                                            problem = problem,
                                            previewError = ui.previewError,
                                            canRetry = ui.canRetryPreview,
                                            onRetry = currentActions::onRetryPreview,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            if (ui.readAllowed) {
                                if (bounded) {
                                    MediaDetailPreviewAndEdit(
                                        ui = ui,
                                        actions = currentActions,
                                        previewContent = previewContent,
                                        editingInline = editingInline,
                                        available = previewAndEditAvailable,
                                        onShowLp750Help = { showLp750Help = true },
                                        onViewSaved = { leaveGuarded { currentActions.onViewSaved() } },
                                        onViewLinearSource = { leaveGuarded { currentActions.onViewLinearSource() } },
                                        modifier = Modifier.weight(1f).fillMaxWidth()
                                    )
                                } else {
                                    previewContent(Modifier.fillMaxWidth().height(previewHeight))
                                    if (editingInline) {
                                        MediaDetailEditPanel(
                                            edit = ui.edit,
                                            actions = currentActions,
                                            onShowLp750Help = { showLp750Help = true },
                                            onViewSaved = { leaveGuarded { currentActions.onViewSaved() } },
                                            onViewLinearSource = { leaveGuarded { currentActions.onViewLinearSource() } },
                                            modifier = Modifier.heightIn(max = editPanelMaxHeight)
                                        )
                                    }
                                }
                                if (editUnavailable) {
                                    Text(
                                        text = stringResource(Res.string.media_parity_edit_unavailable),
                                        color = ObservatoryTheme.colors.onImage.copy(alpha = 0.72f),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (!ui.readAllowed) {
                        ObservatoryNotice(
                            title = stringResource(Res.string.observatory_read_only),
                            body = ui.readOnlyReason ?: stringResource(Res.string.observatory_read_only),
                            tone = NoticeTone.WARNING,
                            modifier = Modifier.fillMaxWidth()
                        )
                        MediaDetailSummaryCard(item)
                    } else if (!ui.canControl) {
                        ObservatoryNotice(
                            title = stringResource(Res.string.observatory_read_only),
                            body = ui.readOnlyReason ?: stringResource(Res.string.media_parity_permission_hint),
                            tone = NoticeTone.WARNING,
                            modifier = Modifier.fillMaxWidth()
                        )
                        MediaDetailSummaryCard(item)
                    }
                }
            }
        }.map { it.measure(constraints) }
        val layoutWidth = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            placeables.maxOfOrNull { it.width } ?: 0
        }
        val layoutHeight = if (bounded) {
            constraints.maxHeight
        } else {
            placeables.maxOfOrNull { it.height } ?: 0
        }
        layout(layoutWidth, layoutHeight) {
            placeables.forEach { it.placeRelative(0, 0) }
        }
    }

    if (showMetadata && ui.metadata.details.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { showMetadata = false },
            title = { Text(stringResource(Res.string.media_detail_info)) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        Text(ui.metadata.details, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMetadata = false }) {
                    Text(stringResource(Res.string.close))
                }
            }
        )
    }

    ui.metadata.fitsHeader?.takeIf { showFitsHeader }?.let { fits ->
        MediaDetailFitsDialog(
            fits = fits,
            onDismiss = { showFitsHeader = false },
            onCopy = { currentActions.onCopyText(fits.headerText) },
            onShare = currentActions::onShareFitsHeader
        )
    }

    if (showLp750Help) {
        AlertDialog(
            onDismissRequest = { showLp750Help = false },
            title = { Text(stringResource(Res.string.lp750_help_title)) },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(
                            if (ui.edit.active) Res.string.media_detail_lp700_hint
                            else Res.string.lp750_help_description
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Lp750Credit(uriHandler = uriHandler)
                }
            },
            confirmButton = {
                TextButton(onClick = { showLp750Help = false }) {
                    Text(stringResource(Res.string.close))
                }
            }
        )
    }

    if (renameOpen) {
        val extension = item.name.substringAfterLast('.', "")
        AlertDialog(
            onDismissRequest = {
                if (!renaming) {
                    renameOpen = false
                    renameError = null
                }
            },
            title = { Text(stringResource(Res.string.observatory_media_rename_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it; renameError = null },
                        label = { Text(stringResource(Res.string.observatory_media_rename_label)) },
                        singleLine = true,
                        isError = renameError != null
                    )
                    renameError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (extension.isNotBlank()) {
                        Text(
                            stringResource(Res.string.media_detail_rename_hint, extension.uppercase()),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = renameText.isNotBlank() && !renaming,
                    onClick = {
                        val requested = renameText.trim()
                        renaming = true
                        scope.launch {
                            val error = currentActions.rename(requested)
                            renaming = false
                            if (error == null) {
                                renameOpen = false
                                renameError = null
                            } else {
                                renameError = error
                            }
                        }
                    }
                ) {
                    Text(stringResource(Res.string.observatory_media_rename))
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !renaming,
                    onClick = { renameOpen = false; renameError = null }
                ) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        )
    }

    if (showDiscard) {
        val exporting = edit.exporting
        val canSaveRecipe = !exporting && edit.inlineAvailable
        AlertDialog(
            onDismissRequest = {
                if (!busyDiscard) {
                    showDiscard = false
                    pendingLeave = null
                }
            },
            title = {
                Text(stringResource(
                    if (exporting) Res.string.media_detail_cancel_save_title
                    else Res.string.media_detail_discard_title
                ))
            },
            text = {
                Text(stringResource(
                    if (exporting) Res.string.media_detail_cancel_save_hint
                    else Res.string.media_detail_discard_hint
                ))
            },
            confirmButton = {
                Column {
                    if (canSaveRecipe) {
                        TextButton(
                            enabled = !busyDiscard && !edit.savingRecipe,
                            onClick = {
                                busyDiscard = true
                                scope.launch {
                                    val saved = currentActions.saveRecipeAndLeave()
                                    busyDiscard = false
                                    if (saved) {
                                        showDiscard = false
                                        val action = pendingLeave
                                        pendingLeave = null
                                        if (action != null) action() else currentActions.onBack()
                                    } else {
                                        showDiscard = false
                                        if (currentUi.edit.inlineCapable) {
                                            currentActions.onEditActiveChange(true)
                                        }
                                    }
                                }
                            }
                        ) {
                            if (busyDiscard) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text(stringResource(Res.string.media_detail_recipe_save_leave))
                            }
                        }
                    }
                    TextButton(
                        enabled = !busyDiscard,
                        onClick = {
                            busyDiscard = true
                            scope.launch {
                                currentActions.discardEdits()
                                busyDiscard = false
                                showDiscard = false
                                val action = pendingLeave
                                pendingLeave = null
                                if (action != null) action() else currentActions.onBack()
                            }
                        }
                    ) {
                        Text(stringResource(Res.string.media_detail_discard))
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !busyDiscard,
                    onClick = {
                        showDiscard = false
                        pendingLeave = null
                        if (currentUi.edit.inlineCapable) currentActions.onEditActiveChange(true)
                    }
                ) {
                    Text(stringResource(Res.string.media_detail_continue))
                }
            }
        )
    }

    if (ui.waitingForMediaLease || ui.deleting) {
        Dialog(onDismissRequest = { if (!ui.deleting) requestBack() }) {
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
                Box(Modifier.padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

@Composable
private fun MediaDetailToolbar(
    ui: ObservatoryMediaDetailUi,
    actions: ObservatoryMediaDetailActions,
    onBack: () -> Unit,
    onInfo: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onLp750Help: () -> Unit,
    stacked: Boolean = false
) {
    val onImage = ObservatoryTheme.colors.onImage
    val hasInfo = ui.metadata.details.isNotBlank() || ui.metadata.fitsHeader != null
    val fileEntry = mediaItemIsFile(ui.item)
    val editVisible = fileEntry && (ui.edit.inlineCapable || ui.canEnterEdit)
    val editEnabled = if (ui.edit.inlineCapable) {
        ui.edit.inlineAvailable && !ui.edit.exporting
    } else {
        ui.canControl && ui.canEnterEdit && !ui.edit.exporting
    }
    val showLp700 = ui.readAllowed && fileEntry && ui.edit.inlineCapable && !ui.edit.active &&
        ui.edit.colorSource && mediaViewKind(ui.item.kind) == MediaViewKind.FITS
    val showEdit = ui.readAllowed && editVisible
    val showRename = ui.readAllowed && ui.canRename && fileEntry && !ui.edit.active
    val showDelete = ui.readAllowed && ui.canDelete && !ui.edit.active
    val backDescription = stringResource(
        if (ui.edit.active) Res.string.observatory_back
        else if (ui.externalUp) Res.string.media_detail_external_up
        else Res.string.observatory_back
    )
    if (stacked) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(onClick = onBack, enabled = !ui.waitingForMediaLease) {
                    Icon(Icons.Default.ArrowBack, backDescription, tint = onImage)
                }
                Text(
                    text = ui.item.name,
                    color = onImage,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (ui.readAllowed && hasInfo) {
                    IconButton(onClick = onInfo, enabled = !ui.edit.exporting) {
                        Icon(Icons.Default.Info, stringResource(Res.string.media_detail_info), tint = onImage)
                    }
                }
            }
            if (showLp700 || showEdit || showRename || showDelete) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    MediaDetailLp700Control(ui, actions, onLp750Help, showLp700)
                    MediaDetailEditToggle(ui, actions, showEdit, editEnabled)
                    MediaDetailRenameButton(ui, onRename, showRename)
                    MediaDetailDeleteButton(ui, onDelete, showDelete)
                }
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            IconButton(onClick = onBack, enabled = !ui.waitingForMediaLease) {
                Icon(Icons.Default.ArrowBack, backDescription, tint = onImage)
            }
            Text(
                text = ui.item.name,
                color = onImage,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (ui.readAllowed && hasInfo) {
                IconButton(onClick = onInfo, enabled = !ui.edit.exporting) {
                    Icon(Icons.Default.Info, stringResource(Res.string.media_detail_info), tint = onImage)
                }
            }
            MediaDetailLp700Control(ui, actions, onLp750Help, showLp700)
            MediaDetailEditToggle(ui, actions, showEdit, editEnabled)
            MediaDetailRenameButton(ui, onRename, showRename)
            MediaDetailDeleteButton(ui, onDelete, showDelete)
        }
    }
}

@Composable
private fun MediaDetailLp700Control(
    ui: ObservatoryMediaDetailUi,
    actions: ObservatoryMediaDetailActions,
    onLp750Help: () -> Unit,
    visible: Boolean
) {
    if (visible) {
        val onImage = ObservatoryTheme.colors.onImage
        FilterChip(
            selected = ui.edit.settings.lp700,
            onClick = {
                actions.onChangeSettings(ui.edit.settings.copy(lp700 = !ui.edit.settings.lp700))
            },
            label = { Text("LP700", fontSize = 11.sp) },
            modifier = Modifier.padding(horizontal = 2.dp),
            shape = MaterialTheme.shapes.small
        )
        IconButton(onClick = onLp750Help) {
            Icon(
                Icons.Default.HelpOutline,
                stringResource(Res.string.lp750_help_button),
                tint = onImage
            )
        }
    }
}

@Composable
private fun MediaDetailEditToggle(
    ui: ObservatoryMediaDetailUi,
    actions: ObservatoryMediaDetailActions,
    visible: Boolean,
    enabled: Boolean
) {
    if (visible) {
        val onImage = ObservatoryTheme.colors.onImage
        val editLabel = stringResource(
            if (ui.edit.active) Res.string.media_detail_edit_done
            else Res.string.media_edit_action
        )
        TextButton(
            onClick = {
                if (ui.edit.inlineCapable) actions.onEditActiveChange(!ui.edit.active)
                else actions.onEnterEdit()
            },
            enabled = enabled,
            modifier = Modifier.testTag("media-edit-toggle")
        ) {
            Text(
                editLabel,
                color = if (enabled) onImage else onImage.copy(alpha = 0.4f),
                modifier = Modifier.semantics {
                    contentDescription = editLabel
                }
            )
        }
    }
}

@Composable
private fun MediaDetailRenameButton(
    ui: ObservatoryMediaDetailUi,
    onRename: () -> Unit,
    visible: Boolean
) {
    if (visible) {
        IconButton(
            onClick = onRename,
            enabled = !ui.edit.exporting && !ui.deleting && !ui.waitingForMediaLease,
            modifier = Modifier.testTag("media-detail-rename")
        ) {
            Icon(
                Icons.Default.Edit,
                stringResource(Res.string.observatory_media_rename),
                tint = ObservatoryTheme.colors.onImage
            )
        }
    }
}

@Composable
private fun MediaDetailDeleteButton(
    ui: ObservatoryMediaDetailUi,
    onDelete: () -> Unit,
    visible: Boolean
) {
    if (visible) {
        IconButton(
            onClick = onDelete,
            enabled = !ui.edit.exporting && !ui.deleting && !ui.waitingForMediaLease,
            modifier = Modifier.testTag("media-detail-delete")
        ) {
            Icon(
                Icons.Default.Delete,
                stringResource(Res.string.observatory_media_move_trash),
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaDetailActionRow(
    ui: ObservatoryMediaDetailUi,
    actions: ObservatoryMediaDetailActions,
    onLeaveAction: (() -> Unit) -> Unit,
    onShowFitsHeader: () -> Unit,
    onShowMetadata: () -> Unit,
    shareSlot: (@Composable (Boolean) -> Unit)?,
    wrap: Boolean = false
) {
    val onImage = ObservatoryTheme.colors.onImage
    if (wrap) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            MediaDetailActionItems(
                ui, actions, onLeaveAction, onShowFitsHeader, onShowMetadata, shareSlot
            )
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MediaDetailActionItems(
                ui, actions, onLeaveAction, onShowFitsHeader, onShowMetadata, shareSlot
            )
        }
    }
}

@Composable
private fun MediaDetailActionItems(
    ui: ObservatoryMediaDetailUi,
    actions: ObservatoryMediaDetailActions,
    onLeaveAction: (() -> Unit) -> Unit,
    onShowFitsHeader: () -> Unit,
    onShowMetadata: () -> Unit,
    shareSlot: (@Composable (Boolean) -> Unit)?
) {
    val onImage = ObservatoryTheme.colors.onImage
    if (ui.canPlateSolve && mediaItemSupportsPlateSolve(ui.item) && !ui.edit.active) {
        TextButton(
            onClick = { onLeaveAction { actions.onPlateSolve() } },
            enabled = ui.canControl && !ui.edit.exporting,
            modifier = Modifier.testTag("media-detail-plate-solve")
        ) {
            Icon(
                Icons.Default.Search,
                stringResource(Res.string.observatory_media_plate_solve),
                tint = onImage
            )
            Spacer(Modifier.width(6.dp))
            Text(stringResource(Res.string.observatory_media_plate_solve), color = onImage)
        }
    }
    MediaDetailInspectionAction(ui, actions)
    if (ui.metadata.fitsHeader != null && !ui.edit.active) {
        TextButton(
            onClick = onShowFitsHeader,
            enabled = !ui.edit.exporting,
            modifier = Modifier.testTag("media-fits-header-button")
        ) {
            Icon(Icons.Default.Description, null, tint = onImage)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(Res.string.media_detail_fits_header), color = onImage)
        }
    }
    if (ui.canShare && mediaItemIsFile(ui.item)) {
        val enabled = ui.canControl && !ui.edit.exporting
        if (shareSlot != null) {
            shareSlot(enabled)
        } else {
            TextButton(
                onClick = actions::onShare,
                enabled = enabled,
                modifier = Modifier.testTag("media-detail-share")
            ) {
                Icon(Icons.Default.Share, null, tint = onImage)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(Res.string.observatory_media_share), color = onImage)
            }
        }
    }
    if (ui.canControl && ui.canPostStack && !ui.edit.active) {
        TextButton(
            onClick = { onLeaveAction { actions.onPostStack() } },
            enabled = ui.canControl && !ui.edit.exporting,
            modifier = Modifier.testTag("media-detail-post-stack")
        ) {
            Text(stringResource(Res.string.observatory_media_post_stack), color = onImage)
        }
    }
    if (ui.canSolarScan && !ui.edit.active) {
        TextButton(
            onClick = { onLeaveAction { actions.onSolarScan() } },
            enabled = ui.canControl && !ui.edit.exporting,
            modifier = Modifier.testTag("media-detail-solar")
        ) {
            Text(stringResource(Res.string.observatory_media_solar), color = onImage)
        }
    }
    if (ui.canDownload && mediaItemIsFile(ui.item)) {
        TextButton(onClick = actions::onDownload, enabled = ui.canControl,
            modifier = Modifier.testTag("media-detail-download")) {
            Text(stringResource(Res.string.observatory_media_download), color = onImage)
        }
    }
    if (ui.metadata.details.isNotBlank() && !ui.edit.active) {
        TextButton(onClick = onShowMetadata, enabled = !ui.edit.exporting) {
            Text(stringResource(Res.string.media_detail_info), color = onImage)
        }
    }
}

@Composable
private fun MediaDetailInspectionAction(ui: ObservatoryMediaDetailUi, actions: ObservatoryMediaDetailActions) {
    val inspector = com.indigo.mobileobservatory.quality.LocalStarWorkspace.current
    // The Android remote editor holds a private copy. Never supply its path to a host.
    val hostOriginal = com.indigo.mobileobservatory.quality.LocalInspectionOriginal.current
    val original = ui.inspectionOriginal
    if (inspector != null && ui.readAllowed && ui.canControl && mediaKindSupportsImageZoom(ui.item.kind) &&
        (!ui.detachedEditor || hostOriginal != null)) {
        TextButton(
            onClick = {
                if (ui.playing) actions.onTogglePlay()
                when {
                    hostOriginal != null -> inspector.open(hostOriginal, ui.frameIndex)
                    original != null -> inspector.open(original)
                    else -> inspector.open(ui.item, ui.frameIndex)
                }
            },
            enabled = !ui.edit.exporting && !ui.edit.preparing && !ui.deleting && !ui.waitingForMediaLease,
            modifier = Modifier.testTag("media-inspect-stars")
        ) {
            Text(stringResource(if (ui.edit.active && ui.edit.notice != ObservatoryMediaEditNotice.RECIPE_MISSING_SOURCE)
                Res.string.star_inspect_original else Res.string.star_inspect),
                color = ObservatoryTheme.colors.onImage)
        }
    }
}

@Composable
private fun MediaDetailMetaLine(ui: ObservatoryMediaDetailUi) {
    val onImage = ObservatoryTheme.colors.onImage
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${ui.item.kind.uppercase().ifBlank { "FILE" }} · ${formatMediaSize(ui.item.sizeBytes)}",
                color = onImage.copy(alpha = 0.75f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            if (ui.frameCount > 1) {
                Text(
                    "${stringResource(Res.string.media_parity_frame_counter_label)} " +
                        stringResource(Res.string.media_parity_frame_counter, ui.frameIndex + 1, ui.frameCount),
                    color = onImage.copy(alpha = 0.75f),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
        if (ui.metadata.summary.isNotBlank()) {
            Text(
                ui.metadata.summary,
                color = onImage.copy(alpha = 0.7f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun MediaDetailTransfer(transfer: com.indigo.mobileobservatory.ui.model.ObservatoryMediaTransferUi) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            stringResource(Res.string.observatory_media_downloading, transfer.name),
            color = ObservatoryTheme.colors.onImage,
            style = MaterialTheme.typography.bodyMedium
        )
        val fraction = if (transfer.totalBytes > 0L) {
            (transfer.doneBytes.toFloat() / transfer.totalBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f
        ObservatoryProgressBar(fraction, Modifier.fillMaxWidth())
        Text(
            "${formatMediaSize(transfer.doneBytes)} / ${formatMediaSize(transfer.totalBytes)}",
            style = MaterialTheme.typography.labelSmall,
            color = ObservatoryTheme.colors.onImage.copy(alpha = 0.72f)
        )
    }
}

@Composable
private fun MediaDetailLandscapePanel(
    ui: ObservatoryMediaDetailUi,
    actions: ObservatoryMediaDetailActions,
    item: ObservatoryMediaItem,
    editingInline: Boolean,
    editUnavailable: Boolean,
    problem: MediaProblem,
    panelWidth: Dp,
    onBack: () -> Unit,
    onInfo: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onLp750Help: () -> Unit,
    onLeaveAction: (() -> Unit) -> Unit,
    onShowFitsHeader: () -> Unit,
    onShowMetadata: () -> Unit,
    onRetryPreview: () -> Unit,
    onViewSaved: () -> Unit,
    onViewLinearSource: () -> Unit,
    shareSlot: (@Composable (Boolean) -> Unit)?
) {
    Surface(
        modifier = Modifier.width(panelWidth).fillMaxHeight().testTag("media-detail-control-panel"),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = ObservatoryTheme.colors.onImage,
        shape = RoundedCornerShape(8.dp)
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            MediaDetailToolbar(
                ui = ui,
                actions = actions,
                onBack = onBack,
                onInfo = onInfo,
                onRename = onRename,
                onDelete = onDelete,
                onLp750Help = onLp750Help,
                stacked = true
            )
            ui.transfer?.let { MediaDetailTransfer(it) }
            if (problem != MediaProblem.NONE) {
                MediaDetailProblemNotice(
                    problem = problem,
                    previewError = ui.previewError,
                    canRetry = ui.canRetryPreview,
                    onRetry = onRetryPreview,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            if (editingInline) {
                MediaDetailInspectionAction(ui, actions)
                MediaDetailEditPanel(
                    edit = ui.edit,
                    actions = actions,
                    onShowLp750Help = onLp750Help,
                    onViewSaved = onViewSaved,
                    onViewLinearSource = onViewLinearSource,
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(max = DetailEditPanelPreferredMaxHeight),
                    compact = true
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
                ) {
                    MediaDetailActionRow(
                        ui = ui,
                        actions = actions,
                        onLeaveAction = onLeaveAction,
                        onShowFitsHeader = onShowFitsHeader,
                        onShowMetadata = onShowMetadata,
                        shareSlot = shareSlot,
                        wrap = true
                    )
                    MediaDetailMetaLine(ui)
                    if (editUnavailable) {
                        Text(
                            text = stringResource(Res.string.media_parity_edit_unavailable),
                            color = ObservatoryTheme.colors.onImage.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                    if (!ui.canControl) {
                        ObservatoryNotice(
                            title = stringResource(Res.string.observatory_read_only),
                            body = ui.readOnlyReason ?: stringResource(Res.string.media_parity_permission_hint),
                            tone = NoticeTone.WARNING,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                        Box(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                            MediaDetailSummaryCard(item)
                        }
                    }
                }
            }
        }
    }
}

private val DetailPreviewMinHeight = 200.dp
private val DetailEditPanelMinHeight = 150.dp
private val DetailEditPanelPreferredMaxHeight = 340.dp
private val DetailLandscapeMinWidth = 480.dp
private val DetailLandscapePanelMinWidth = 240.dp
private val DetailLandscapePanelMaxWidth = 320.dp
private val DetailLandscapeGap = 12.dp
private const val DetailLandscapePanelFraction = 0.38f

@Composable
private fun MediaDetailPreviewAndEdit(
    ui: ObservatoryMediaDetailUi,
    actions: ObservatoryMediaDetailActions,
    previewContent: @Composable (Modifier) -> Unit,
    editingInline: Boolean,
    available: Dp,
    onShowLp750Help: () -> Unit,
    onViewSaved: () -> Unit,
    onViewLinearSource: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollable = available < DetailPreviewMinHeight ||
        (editingInline && available < DetailPreviewMinHeight + DetailEditPanelMinHeight)
    val editPanelMaxHeight = if (scrollable) {
        minOf(
            DetailEditPanelPreferredMaxHeight,
            maxOf(DetailEditPanelMinHeight, available - DetailPreviewMinHeight)
        )
    } else {
        minOf(
            DetailEditPanelPreferredMaxHeight,
            (available - DetailPreviewMinHeight).coerceAtLeast(DetailEditPanelMinHeight)
        )
    }
    Column(
        modifier = modifier.then(
            if (scrollable) {
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxSize()
            }
        )
    ) {
        previewContent(
            if (scrollable) {
                Modifier.fillMaxWidth().height(DetailPreviewMinHeight)
            } else {
                Modifier.fillMaxWidth().weight(1f)
            }
        )
        if (editingInline) {
            MediaDetailEditPanel(
                edit = ui.edit,
                actions = actions,
                onShowLp750Help = onShowLp750Help,
                onViewSaved = onViewSaved,
                onViewLinearSource = onViewLinearSource,
                modifier = Modifier.heightIn(max = editPanelMaxHeight)
            )
        }
    }
}

@Composable
private fun MediaDetailPreview(
    ui: ObservatoryMediaDetailUi,
    actions: ObservatoryMediaDetailActions,
    imageContentSlot: (@Composable (Modifier) -> Unit)?,
    inlineImageZoom: ObservatoryImageZoomState,
    modifier: Modifier = Modifier
) {
    val previewModifier = modifier.background(Color.Black)
    val previewImage = ui.image
    val zoomableImage = imageContentSlot == null && previewImage != null &&
        ui.frameCount <= 1 && mediaKindSupportsImageZoom(ui.item.kind)
    val imageContent: (@Composable (Modifier) -> Unit)? = when {
        imageContentSlot != null -> imageContentSlot
        zoomableImage -> {
            val bitmap = requireNotNull(previewImage)
            val content: @Composable (Modifier) -> Unit = { contentModifier ->
                ObservatoryZoomableImage(
                    image = bitmap,
                    imageDescription = ui.imageDescription ?: ui.item.name,
                    zoomState = inlineImageZoom,
                    modifier = contentModifier,
                    onOpenFullscreen = if (ui.canOpenFullscreen) {
                        {
                            inlineImageZoom.resetZoom()
                            actions.onOpenFullscreen()
                        }
                    } else null
                )
            }
            content
        }
        else -> null
    }
    when {
        ui.availability != MediaPreviewAvailability.READY -> Box(
            modifier = previewModifier.testTag("media-preview-placeholder"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(
                    when (ui.availability) {
                        MediaPreviewAvailability.TOO_LARGE -> Res.string.media_parity_preview_too_large
                        MediaPreviewAvailability.FRAME_PREVIEW_UNSUPPORTED ->
                            Res.string.media_parity_frame_preview_unavailable
                        MediaPreviewAvailability.UNSUPPORTED_KIND -> Res.string.media_parity_media_unsupported
                        MediaPreviewAvailability.READY -> Res.string.observatory_media_preview_unavailable
                    }
                ),
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp)
            )
        }
        ui.externalPlayback -> ObservatoryMediaPlayer(
            image = null,
            imageDescription = ui.imageDescription ?: ui.item.name,
            frameIndex = 0,
            frameCount = 1,
            playing = false,
            canPlay = false,
            loading = ui.loading,
            error = ui.previewError,
            onTogglePlay = {},
            onSeek = {},
            onStep = {},
            modifier = previewModifier,
            placeholder = {
                ObservatoryPrimaryButton(onClick = actions::onExternalPlay) {
                    Text(stringResource(Res.string.media_parity_play))
                }
            },
            playerTestTag = "media-player-mp4"
        )
        else -> ObservatoryMediaPlayer(
            image = ui.image,
            imageDescription = ui.imageDescription ?: ui.item.name,
            frameIndex = ui.frameIndex,
            frameCount = ui.frameCount,
            playing = ui.playing,
            canPlay = ui.canPlay,
            loading = ui.loading,
            error = ui.previewError,
            onTogglePlay = actions::onTogglePlay,
            onSeek = actions::onSeek,
            onStep = actions::onStep,
            modifier = previewModifier,
            placeholder = {
                Text(
                    stringResource(Res.string.observatory_media_preview_unavailable),
                    color = Color.White.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.bodySmall
                )
            },
            onImageClick = if (!zoomableImage && ui.canOpenFullscreen && previewImage != null) {
                actions::onOpenFullscreen
            } else null,
            imageContent = imageContent,
            imageTestTag = "media-preview-image",
            playerTestTag = "media-preview-player"
        )
    }
}

@Composable
private fun MediaDetailProblemNotice(
    problem: MediaProblem,
    previewError: String?,
    canRetry: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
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
            MediaProblem.GENERAL -> previewError ?: stringResource(Res.string.media_parity_preview_failed)
            MediaProblem.NONE -> ""
        },
        tone = NoticeTone.WARNING,
        modifier = modifier,
        primaryAction = if (canRetry) {
            {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_retry),
                    onClick = onRetry
                )
            }
        } else null
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaDetailEditPanel(
    edit: ObservatoryMediaEditUi,
    actions: ObservatoryMediaDetailActions,
    onShowLp750Help: () -> Unit,
    onViewSaved: () -> Unit,
    onViewLinearSource: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val onImage = ObservatoryTheme.colors.onImage
    val exportPadding = if (compact) PaddingValues(horizontal = 8.dp, vertical = 8.dp)
    else ButtonDefaults.ContentPadding
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xEE111111))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("media-detail-edit-panel"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ObservatorySecondaryButton(
                onClick = { actions.onExport(MediaImageExportFormat.JPG) },
                enabled = !edit.exporting && edit.inlineAvailable,
                contentPadding = exportPadding,
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(Res.string.media_detail_save_jpg)) }
            ObservatorySecondaryButton(
                onClick = { actions.onExport(MediaImageExportFormat.PNG) },
                enabled = !edit.exporting && edit.inlineAvailable,
                contentPadding = exportPadding,
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(Res.string.media_detail_save_png)) }
            ObservatoryPrimaryButton(
                onClick = { actions.onExport(MediaImageExportFormat.FIT) },
                enabled = !edit.exporting && edit.inlineAvailable,
                contentPadding = exportPadding,
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(Res.string.media_detail_save_fit)) }
        }
        if (edit.exporting || edit.preparing) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    stringResource(
                        if (edit.exporting) Res.string.media_detail_saving
                        else Res.string.media_detail_preparing
                    ),
                    color = onImage,
                    style = MaterialTheme.typography.bodySmall
                )
                if (edit.exporting) {
                    TextButton(onClick = actions::onCancelExport) {
                        Text(stringResource(Res.string.cancel))
                    }
                }
            }
        }
        if (!edit.exporting && edit.savedOutputName != null) {
            TextButton(onClick = onViewSaved) {
                Text(stringResource(Res.string.media_detail_view_saved))
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (edit.showLinearSource) {
                Text(
                    stringResource(Res.string.media_detail_linear_hint),
                    color = onImage,
                    style = MaterialTheme.typography.bodySmall
                )
                ObservatorySecondaryButton(
                    onClick = onViewLinearSource,
                    enabled = !edit.exporting
                ) { Text(stringResource(Res.string.media_detail_linear_source)) }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = actions::onUndo,
                    enabled = !edit.exporting && edit.canUndo
                ) { Text(stringResource(Res.string.media_detail_undo)) }
                TextButton(
                    onClick = actions::onRedo,
                    enabled = !edit.exporting && edit.canRedo
                ) { Text(stringResource(Res.string.media_detail_redo)) }
                TextButton(
                    enabled = !edit.exporting && !edit.savingRecipe && edit.inlineAvailable,
                    onClick = actions::onSaveRecipe
                ) { Text(stringResource(Res.string.media_detail_recipe_save)) }
            }
            if (compact) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    if (edit.colorSource) {
                        FilterChip(
                            selected = edit.settings.lp700,
                            onClick = {
                                actions.onChangeSettings(edit.settings.copy(lp700 = !edit.settings.lp700))
                            },
                            enabled = !edit.exporting && edit.inlineAvailable,
                            label = { Text("LP700") },
                            shape = MaterialTheme.shapes.small
                        )
                        TextButton(
                            enabled = !edit.exporting && edit.inlineAvailable,
                            onClick = actions::onAutoWhiteBalance
                        ) { Text(stringResource(Res.string.media_detail_auto_wb)) }
                    }
                    TextButton(
                        enabled = !edit.exporting,
                        onClick = { actions.onChangeSettings(MediaImageEditSettings()) }
                    ) { Text(stringResource(Res.string.media_detail_reset)) }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (edit.colorSource) {
                        FilterChip(
                            selected = edit.settings.lp700,
                            onClick = {
                                actions.onChangeSettings(edit.settings.copy(lp700 = !edit.settings.lp700))
                            },
                            enabled = !edit.exporting && edit.inlineAvailable,
                            label = { Text("LP700") },
                            shape = MaterialTheme.shapes.small
                        )
                        TextButton(
                            enabled = !edit.exporting && edit.inlineAvailable,
                            onClick = actions::onAutoWhiteBalance
                        ) { Text(stringResource(Res.string.media_detail_auto_wb)) }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        enabled = !edit.exporting,
                        onClick = { actions.onChangeSettings(MediaImageEditSettings()) }
                    ) { Text(stringResource(Res.string.media_detail_reset)) }
                }
            }
            if (edit.colorSource) {
                MediaEditSectionLabel(stringResource(Res.string.media_detail_white_balance))
                MediaEditSlider(
                    label = stringResource(Res.string.media_detail_red),
                    value = edit.settings.redGain,
                    range = 0.5f..2f,
                    enabled = !edit.exporting,
                    onValue = { actions.onUpdateSettings(edit.settings.copy(redGain = it)) },
                    onFinished = actions::onCommitGesture
                )
                MediaEditSlider(
                    label = stringResource(Res.string.media_detail_green),
                    value = edit.settings.greenGain,
                    range = 0.5f..2f,
                    enabled = !edit.exporting,
                    onValue = { actions.onUpdateSettings(edit.settings.copy(greenGain = it)) },
                    onFinished = actions::onCommitGesture
                )
                MediaEditSlider(
                    label = stringResource(Res.string.media_detail_blue),
                    value = edit.settings.blueGain,
                    range = 0.5f..2f,
                    enabled = !edit.exporting,
                    onValue = { actions.onUpdateSettings(edit.settings.copy(blueGain = it)) },
                    onFinished = actions::onCommitGesture
                )
            }
            MediaEditSectionLabel(stringResource(Res.string.media_detail_curve))
            MediaEditCurve(edit.settings)
            MediaEditSlider(
                label = stringResource(Res.string.media_detail_exposure),
                value = edit.settings.exposureStops,
                range = -3f..3f,
                enabled = !edit.exporting,
                onValue = { actions.onUpdateSettings(edit.settings.copy(exposureStops = it)) },
                onFinished = actions::onCommitGesture
            )
            MediaEditSlider(
                label = stringResource(Res.string.media_detail_black_point),
                value = edit.settings.blackPoint,
                range = 0f..0.30f,
                enabled = !edit.exporting,
                onValue = { actions.onUpdateSettings(edit.settings.copy(blackPoint = it)) },
                onFinished = actions::onCommitGesture
            )
            MediaEditSlider(
                label = stringResource(Res.string.media_detail_white_point),
                value = edit.settings.whitePoint,
                range = 0.70f..1f,
                enabled = !edit.exporting,
                onValue = { actions.onUpdateSettings(edit.settings.copy(whitePoint = it)) },
                onFinished = actions::onCommitGesture
            )
            MediaEditSlider(
                label = stringResource(Res.string.media_detail_gamma),
                value = edit.settings.gamma,
                range = 0.5f..2f,
                enabled = !edit.exporting,
                onValue = { actions.onUpdateSettings(edit.settings.copy(gamma = it)) },
                onFinished = actions::onCommitGesture
            )
            Text(
                stringResource(Res.string.media_detail_fits_note),
                color = onImage.copy(alpha = 0.72f),
                style = MaterialTheme.typography.bodySmall
            )
            if (edit.colorSource) {
                TextButton(onClick = onShowLp750Help) {
                    Text(stringResource(Res.string.lp750_help_button))
                }
            }
            edit.notice?.let {
                Text(
                    editNoticeText(it, edit.savedOutputName),
                    color = onImage,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (edit.recipeWarning) {
                Text(
                    stringResource(Res.string.media_detail_recipe_save_failed),
                    color = onImage,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            edit.error?.let {
                Text(
                    editErrorText(it),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
                if (edit.canRetryPrepare && !edit.preparing) {
                    TextButton(onClick = actions::onRetryPrepare) {
                        Text(stringResource(Res.string.observatory_retry))
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaEditSectionLabel(text: String) {
    Text(
        text,
        color = ObservatoryTheme.colors.onImage,
        style = MaterialTheme.typography.labelLarge
    )
}

@Composable
private fun MediaEditSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValue: (Float) -> Unit,
    onFinished: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            label,
            color = ObservatoryTheme.colors.onImage.copy(alpha = 0.85f),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.width(82.dp)
        )
        Slider(
            value = value,
            onValueChange = onValue,
            valueRange = range,
            enabled = enabled,
            onValueChangeFinished = onFinished,
            modifier = Modifier.weight(1f).height(48.dp)
        )
        Text(
            formatEditValue(value),
            color = ObservatoryTheme.colors.onImage,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.width(42.dp)
        )
    }
}

@Composable
private fun MediaEditCurve(settings: MediaImageEditSettings) {
    val lineColor = MaterialTheme.colorScheme.primary
    val description = stringResource(Res.string.media_detail_curve)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .semantics { contentDescription = description }
    ) {
        drawLine(
            Color.DarkGray,
            Offset(0f, size.height),
            Offset(size.width, 0f),
            1f
        )
        val path = Path()
        val gain = 2.0.pow(settings.exposureStops.toDouble())
        for (step in 0..128) {
            val input = step / 128.0
            val output = ((input * gain - settings.blackPoint) /
                (settings.whitePoint - settings.blackPoint))
                .coerceIn(0.0, 1.0).pow(1.0 / settings.gamma)
            val x = (input * size.width).toFloat()
            val y = ((1.0 - output) * size.height).toFloat()
            if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, lineColor, style = Stroke(2.dp.toPx()))
    }
}

@Composable
private fun MediaDetailFitsDialog(
    fits: ObservatoryMediaFitsHeaderUi,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.media_detail_fits_header_title)) },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val hasSummary = listOf(
                    fits.instrument, fits.exposure, fits.isoSpeed, fits.geometry,
                    fits.pixels, fits.headerFile, fits.rawFile
                ).any { it.isNotBlank() }
                if (hasSummary) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (fits.instrument.isNotBlank()) {
                                Text(
                                    "${stringResource(Res.string.media_detail_fits_camera)}: ${fits.instrument}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (fits.exposure.isNotBlank()) {
                                Text(
                                    "${stringResource(Res.string.media_detail_fits_exposure)}: ${fits.exposure}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (fits.isoSpeed.isNotBlank()) {
                                Text(
                                    "${stringResource(Res.string.media_detail_fits_iso_gain)}: ${fits.isoSpeed}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (fits.geometry.isNotBlank()) {
                                Text(
                                    "${stringResource(Res.string.media_detail_fits_geometry)}: ${fits.geometry}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (fits.pixels.isNotBlank()) {
                                Text(
                                    "${stringResource(Res.string.media_detail_fits_pixels)}: ${fits.pixels}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (fits.headerFile.isNotBlank()) {
                                Text(
                                    "${stringResource(Res.string.media_detail_fits_header_file)}: ${fits.headerFile}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (fits.rawFile.isNotBlank()) {
                                Text(
                                    "${stringResource(Res.string.media_detail_fits_raw_file)}: ${fits.rawFile}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
                SelectionContainer {
                    Text(
                        fits.headerText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    enabled = fits.headerText.isNotBlank(),
                    onClick = onCopy
                ) { Text(stringResource(Res.string.media_detail_fits_copy)) }
                if (fits.canShare) {
                    TextButton(onClick = onShare) {
                        Text(stringResource(Res.string.media_detail_fits_share))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(Res.string.close))
                }
            }
        }
    )
}

@Composable
private fun MediaDetailSummaryCard(item: ObservatoryMediaItem) {
    ObservatoryCard(title = item.name) {
        ObservatoryItemLine(
            stringResource(Res.string.observatory_media_title),
            "${item.kind.uppercase().ifBlank { "FILE" }} · ${formatMediaSize(item.sizeBytes)}"
        )
    }
}

@Composable
private fun editNoticeText(notice: ObservatoryMediaEditNotice, savedName: String?): String = when (notice) {
    ObservatoryMediaEditNotice.SAVED ->
        stringResource(Res.string.media_detail_saved, savedName.orEmpty())
    ObservatoryMediaEditNotice.RECIPE_SAVED ->
        stringResource(Res.string.media_detail_recipe_saved)
    ObservatoryMediaEditNotice.RECIPE_RESTORED ->
        stringResource(Res.string.media_detail_recipe_restored)
    ObservatoryMediaEditNotice.RECIPE_MISSING_SOURCE ->
        stringResource(Res.string.media_detail_recipe_missing_source)
    ObservatoryMediaEditNotice.RECIPE_SAVE_FAILED ->
        stringResource(Res.string.media_detail_recipe_save_failed)
}

@Composable
private fun editErrorText(error: String): String = when (error) {
    "memory_budget" -> stringResource(Res.string.media_detail_memory)
    "storage_budget" -> stringResource(Res.string.media_detail_storage)
    "source_changed" -> stringResource(Res.string.media_detail_source_changed)
    "save_unavailable" -> stringResource(Res.string.media_detail_save_unavailable)
    "save_failed" -> stringResource(Res.string.media_detail_save_failed)
    "recipe_save_failed" -> stringResource(Res.string.media_detail_recipe_save_failed)
    else -> error.ifBlank { stringResource(Res.string.media_detail_save_failed) }
}

private fun formatEditValue(value: Float): String {
    val scaled = round(value * 100.0).toInt()
    val sign = if (scaled < 0) "-" else ""
    val absolute = abs(scaled)
    return "$sign${absolute / 100}.${(absolute % 100).toString().padStart(2, '0')}"
}
