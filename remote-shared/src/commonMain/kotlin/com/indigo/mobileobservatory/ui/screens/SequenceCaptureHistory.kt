package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.quality.InspectionAction
import com.indigo.mobileobservatory.quality.LocalInspectionForeground
import com.indigo.mobileobservatory.quality.StarWorkspace
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.sequence.SessionFrame
import com.indigo.mobileobservatory.ui.components.ObservatoryBackButton
import com.indigo.mobileobservatory.ui.components.ObservatoryImageZoomState
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatoryZoomableImage
import com.indigo.mobileobservatory.ui.components.formatDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import org.jetbrains.compose.resources.stringResource

/** An authorized snapshot of one run. No paths, file operations or acquisition commands. */
interface SequenceCaptureHistorySource {
    val runId: String
    val total: Int
    val revision: Long

    /** Up to 96 saved frames in capture order, ending at the exclusive zero-based offset. */
    suspend fun page(endExclusive: Int): List<SessionFrame>
    suspend fun preview(frameId: String): ImageBitmap?
}

private const val HISTORY_PAGE = 12
private const val HISTORY_WINDOW = 96

internal fun SequenceWorkspaceUi.visibleCaptureHistory(): SequenceCaptureHistorySource? =
    history?.takeIf {
        canControl && sequencePhaseKind(phase) != SequencePhaseKind.Idle && it.total > 0 && it.runId.isNotBlank()
    }

@Composable
internal fun SequenceProgressSummary(
    text: String,
    color: Color,
    history: SequenceCaptureHistorySource?,
    planned: Int?,
    important: Boolean = false,
    onHistory: () -> Unit
) {
    val style = MaterialTheme.typography.bodySmall
    if (history == null) {
        Text(text, style = style, color = color)
        return
    }
    val label = stringResource(Res.string.seq_history_open, history.total)
    val count = if (planned != null && planned > 0) "${history.total}/$planned" else history.total.toString()
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(text, Modifier.weight(1f, fill = false), color = color, style = style,
            maxLines = if (important) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
        Text(
            "$count ›",
            modifier = Modifier.testTag("sequence-history-open")
                .clickable(role = Role.Button, onClick = onHistory)
                .semantics { contentDescription = label }
                .widthIn(min = 44.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
            softWrap = false
        )
    }
}

internal fun historyPageEndFor(end: Int, index: Int): Int =
    end - (end - 1 - index) / HISTORY_PAGE * HISTORY_PAGE

/** Absolute offsets remain stable when later captures or measurements arrive. */
internal data class CaptureHistoryWindow(
    val end: Int,
    val frames: List<SessionFrame>,
    val revision: Long
) {
    val start: Int get() = end - frames.size
    val pending = frames.any { it.measurement == "pending" }

    fun covers(pageEnd: Int): Boolean =
        pageEnd in 1..end && start <= (pageEnd - HISTORY_PAGE).coerceAtLeast(0)

    fun pageEndFor(index: Int): Int = historyPageEndFor(end, index)
}

internal fun captureHistoryWindow(end: Int, frames: List<SessionFrame>, revision: Long): CaptureHistoryWindow? {
    if (end <= 0 || frames.size !in minOf(end, HISTORY_PAGE)..minOf(end, HISTORY_WINDOW)) return null
    val ids = frames.map { it.frameId }
    if (ids.any { it.isBlank() } || ids.toSet().size != ids.size) return null
    // Local pages can be subList views. Do not retain the entire old run snapshot
    // while a photo stays open and the runtime publishes newer lists.
    return CaptureHistoryWindow(end, frames.toList(), revision)
}

@Composable
internal fun SequenceFrameHistory(
    source: SequenceCaptureHistorySource,
    chartColor: Color,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val total = source.total
    val historyOnly = source.runId.startsWith("sg-h-")
    var anchor by rememberSaveable { mutableStateOf<Int?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var returningNumber by rememberSaveable { mutableStateOf<Int?>(null) }
    var inspecting by rememberSaveable { mutableStateOf(false) }
    var revealSelection by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    var loaded by remember { mutableStateOf<CaptureHistoryWindow?>(null) }
    var retry by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val requestedEnd = (anchor ?: total).coerceIn(1, total)
    // While the tail advances, keep drawing the last coherent page, using its own
    // offsets for taps and labels. Explicit navigation never borrows an unrelated page.
    val window = loaded?.takeIf { it.end <= total && (anchor == null || it.covers(requestedEnd)) }
    val end = if (anchor == null && window != null) window.end else requestedEnd
    val start = (end - HISTORY_PAGE).coerceAtLeast(0)
    val zoomSaver = remember { ObservatoryImageZoomState.saver() }
    val zoom = rememberSaveable(selectedId, saver = zoomSaver) {
        ObservatoryImageZoomState()
    }

    val currentSource by rememberUpdatedState(source)
    val pinned = anchor
    val foreground = LocalInspectionForeground.current
    LaunchedEffect(source.runId, pinned, inspecting, retry, foreground) {
        if (!foreground) return@LaunchedEffect
        // Sequential collection coalesces updates during slow HTTP reads instead of
        // cancelling each request before it can publish. A changed anchor cancels it.
        snapshotFlow { currentSource.total to currentSource.revision }.collect { (count, revision) ->
            val wanted = (pinned ?: count).coerceIn(1, count)
            val cached = loaded?.takeIf { it.end <= count && it.covers(wanted) }
            if (cached != null && (inspecting || (pinned != null && !cached.pending) ||
                    (cached.revision == revision && !failed))) {
                failed = false
                return@collect
            }
            val requestEnd = cached?.end ?: wanted
            val page = try {
                captureHistoryWindow(requestEnd, currentSource.page(requestEnd), revision)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            ensureActive()
            failed = page == null
            if (page != null) loaded = page
        }
    }

    fun back() {
        if (inspecting) {
            if (!zoom.resetZoomIfTransformed()) inspecting = false
        } else onDismiss()
    }
    ObservatoryPopupBackHandler { back() }

    fun changePage(next: Int) {
        returningNumber = null
        selectedId = null
        anchor = next.takeIf { it < total }
        list.requestScrollToItem(0)
    }

    val selectedIndex = remember(window, selectedId) {
        if (selectedId == null) -1 else window?.frames?.indexOfFirst { it.frameId == selectedId } ?: -1
    }
    val selected = window?.frames?.getOrNull(selectedIndex)
    val selectedNumber = if (selected != null) window.start + selectedIndex + 1 else null

    // Resolve just the returned row against this archive's existing window or
    // the single page requested by the new anchor. Never open its preview here.
    val returned = returningNumber
    if (returned != null && window != null) {
        LaunchedEffect(returned, window) {
            selectedId = window.frames.getOrNull(returned - 1 - window.start)?.frameId
            revealSelection = selectedId != null
            returningNumber = null
        }
    }
    fun returnToHistory(number: Int) {
        if (number !in 1..total) return
        if (number == selectedNumber) {
            revealSelection = true
            return
        }
        anchor = if (number - 1 in start until end) end else historyPageEndFor(total, number - 1)
        selectedId = null
        returningNumber = number
    }
    fun openFrame(page: CaptureHistoryWindow, offset: Int, fromChart: Boolean) {
        val index = page.start + offset
        anchor = if (index in start until end) end else page.pageEndFor(index)
        returningNumber = null
        selectedId = page.frames[offset].frameId
        revealSelection = fromChart
        inspecting = true
    }

    Column(modifier.testTag("sequence-history")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ObservatoryBackButton(::back, Modifier.testTag("sequence-history-back"))
            Text(
                when {
                    inspecting && selected != null -> selected.name
                    historyOnly -> stringResource(Res.string.seq_history_interrupted)
                    else -> stringResource(Res.string.seq_history_title)
                },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            if (!inspecting && failed && window != null) {
                InspectionAction(onClick = { retry++ }, modifier = Modifier.testTag("sequence-history-retry")) {
                    Text(stringResource(Res.string.observatory_retry))
                }
            }
            if (!inspecting && !historyOnly && source.runId.startsWith("sg-")) {
                val review = com.indigo.mobileobservatory.quality.LocalStarWorkspace.current
                if (review?.canReview == true) {
                    InspectionAction(
                        onClick = {
                            review.reviewHistory(source.runId, StarWorkspace.History(
                                source.revision, total, selectedNumber, selected?.frameId, ::returnToHistory
                            ))
                        },
                        enabled = returningNumber == null && (selectedId == null || selected != null),
                        modifier = Modifier.testTag("sequence-star-review")
                    ) { Text(stringResource(Res.string.star_review_title)) }
                }
            }
        }
        when {
            failed && window == null -> HistoryProblem(Res.string.seq_history_load_failed) { retry++ }
            window == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            inspecting && selected == null -> Text(stringResource(Res.string.seq_history_missing))
            inspecting && selected != null -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        HistoryFrameText(selected, window.start + selectedIndex + 1)
                    }
                    val workspace = com.indigo.mobileobservatory.quality.LocalStarWorkspace.current
                    if (workspace != null && selected.available) InspectionAction(
                        onClick = { workspace.open(com.indigo.mobileobservatory.quality.InspectionSource.Exposure(
                            source.runId, selected.frameId, selected.name)) },
                        modifier = Modifier.testTag("history-inspect-stars")
                    ) { Text(stringResource(Res.string.star_inspect)) }
                }
                HistoryPreview(source, selected, zoom, Modifier.weight(1f).fillMaxWidth())
            }
            else -> {
                HistoryPaging(start, end, total, ::changePage)
                val highlightedId = selectedId ?: window.frames[end - window.start - 1].frameId
                LaunchedEffect(revealSelection, selectedIndex) {
                    if (revealSelection && selectedIndex >= 0) {
                        // The chart is item 0. Rows run newest first.
                        list.scrollToItem(end - window.start - selectedIndex)
                        revealSelection = false
                    }
                }
                LazyColumn(Modifier.fillMaxSize().testTag("sequence-history-list"), state = list) {
                    item {
                        HistoryTrend(window.frames, window.start, chartColor, highlightedId) { offset ->
                            openFrame(window, offset, fromChart = true)
                        }
                    }
                    items(end - start) { row ->
                        val number = end - row
                        val offset = number - 1 - window.start
                        val frame = window.frames[offset]
                        val isSelected = selectedId?.let { it == frame.frameId } ?: (row == 0)
                        val background = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                        Column(
                            Modifier.fillMaxWidth()
                                .testTag("sequence-history-row-$number")
                                .background(background)
                                .clickable(role = Role.Button) { openFrame(window, offset, fromChart = false) }
                                .semantics { this.selected = isSelected }
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            HistoryFrameText(frame, number)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryPaging(start: Int, end: Int, total: Int, onPage: (Int) -> Unit) {
    if (total <= HISTORY_PAGE) return
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        InspectionAction(
            enabled = start > 0, onClick = { onPage(start) },
            modifier = Modifier.testTag("sequence-history-earlier")
        ) { Text(stringResource(Res.string.seq_earlier)) }
        Text(
            stringResource(Res.string.seq_frame_range, start + 1, end, total),
            modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelMedium
        )
        InspectionAction(
            enabled = end < total, onClick = { onPage(minOf(total, end + HISTORY_PAGE)) },
            modifier = Modifier.testTag("sequence-history-newer")
        ) { Text(stringResource(Res.string.seq_newer)) }
    }
}

@Composable
private fun HistoryFrameText(frame: SessionFrame, number: Int) {
    val title = stringResource(Res.string.seq_history_frame, number)
    val filter = frame.filter?.takeIf(String::isNotBlank)
        ?: if (frame.filterKnown) stringResource(Res.string.seq_history_filter_none) else "–"
    val exposure = if (frame.exposureSeconds.isFinite() && frame.exposureSeconds > 0) "${simpleNumber(frame.exposureSeconds)} s" else "–"
    val calibrationType = when (frame.imageType.uppercase()) {
        "DARK" -> stringResource(Res.string.sequence_image_dark)
        "BIAS" -> stringResource(Res.string.sequence_image_bias)
        "FLAT" -> stringResource(Res.string.sequence_image_flat)
        else -> null
    }
    val heading = listOfNotNull(title, frame.capturedTime ?: "–", filter, exposure, calibrationType)
    Text(heading.joinToString(" · "), Modifier.testTag("history-heading-$number"),
        style = MaterialTheme.typography.bodyMedium)

    val hfr = frame.historyHfr()
    val status = when (frame.measurement) {
        "legacy" -> if (hfr == null) Res.string.seq_history_unmeasured else Res.string.seq_history_legacy
        "pending" -> Res.string.seq_history_pending
        "few" -> Res.string.seq_history_few
        "unsupported" -> Res.string.seq_history_unsupported
        "timeout" -> Res.string.seq_history_timeout
        "cancelled" -> Res.string.seq_history_cancelled
        "failed" -> Res.string.seq_history_failed
        "simulated" -> Res.string.seq_history_simulated
        "valid" -> if (hfr == null) Res.string.seq_history_unmeasured else null
        else -> Res.string.seq_history_unmeasured
    }
    val stars = frame.starCount?.takeIf { it >= 0 }?.let {
        stringResource(
            if (frame.measurement == "legacy" || frame.measurement == "simulated") Res.string.seq_stars
            else Res.string.seq_history_valid_stars, it
        )
    }
    val parts = listOfNotNull(
        hfr?.let { "HFR ${formatDecimal(it, 2)} px" },
        stars,
        status?.let { stringResource(it) },
        if (frame.acquisition?.simulated == true && frame.measurement != "simulated")
            stringResource(Res.string.seq_history_simulated) else null,
        if (frame.decisionMissed) stringResource(Res.string.seq_history_missed) else null,
        if (!frame.available) stringResource(Res.string.seq_history_missing) else null
    )
    Text(
        parts.joinToString(" · "), Modifier.testTag("history-statistics-$number"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun HistoryProblem(reason: org.jetbrains.compose.resources.StringResource, onRetry: () -> Unit) {
    Column(Modifier.padding(8.dp)) {
        Text(stringResource(reason), style = MaterialTheme.typography.bodyMedium)
        InspectionAction(onClick = onRetry) { Text(stringResource(Res.string.observatory_retry)) }
    }
}

@Composable
private fun HistoryPreview(
    source: SequenceCaptureHistorySource,
    frame: SessionFrame,
    zoom: ObservatoryImageZoomState,
    modifier: Modifier
) {
    if (!frame.available) return
    var retry by remember { mutableStateOf(0) }
    var image by remember(frame.frameId, retry) { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember(frame.frameId, retry) { mutableStateOf(true) }
    val foreground = LocalInspectionForeground.current
    LaunchedEffect(frame.frameId, retry, foreground) {
        if (!foreground || !loading) return@LaunchedEffect
        val result = try {
            source.preview(frame.frameId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        ensureActive()
        image = result
        loading = false
    }
    Box(modifier.testTag("sequence-history-preview"), contentAlignment = Alignment.Center) {
        val bitmap = image
        when {
            loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            bitmap == null -> HistoryProblem(Res.string.seq_history_preview_failed) { retry++ }
            else -> ObservatoryZoomableImage(
                image = bitmap,
                imageDescription = frame.name,
                zoomState = zoom,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

private fun SessionFrame.historyHfr(): Double? = when (measurement) {
    "valid", "legacy", "simulated" -> hfr?.takeIf { it.isFinite() && it > 0.0 }
    else -> null
}

private fun SessionFrame.sameTrend(other: SessionFrame) =
    measurement != "legacy" && filterKnown && other.filterKnown &&
        (!trendGroup.isNullOrBlank() || !opticalSignature.isNullOrBlank()) &&
        measurement == other.measurement && measurementVersion == other.measurementVersion &&
        focusSegment == other.focusSegment && filter == other.filter &&
        target == other.target && targetId == other.targetId && trendGroup == other.trendGroup &&
        opticalSignature == other.opticalSignature && hfrFilterKey == other.hfrFilterKey &&
        acquisition?.simulated == other.acquisition?.simulated

/** Split before drawing or bucketing. Missing values and condition changes must survive thinning. */
internal fun sessionHfrSegments(frames: List<SessionFrame>): List<List<Pair<Int, Double>>> = buildList {
    val stride = 1 + (frames.size - 1).coerceAtLeast(0) / HISTORY_WINDOW
    var start = 0
    while (start < frames.size) {
        if (frames[start].historyHfr() == null) {
            start++
            continue
        }
        var end = start + 1
        while (end < frames.size && frames[end].historyHfr() != null && frames[start].sameTrend(frames[end])) {
            end++
        }
        add(buildList {
            add(start to checkNotNull(frames[start].historyHfr()))
            for (first in start + 1 until end - 1 step stride) {
                val bucket = first until minOf(first + stride, end - 1)
                val low = bucket.minBy { checkNotNull(frames[it].historyHfr()) }
                val high = bucket.maxBy { checkNotNull(frames[it].historyHfr()) }
                if (high < low) add(high to checkNotNull(frames[high].historyHfr()))
                add(low to checkNotNull(frames[low].historyHfr()))
                if (high > low) add(high to checkNotNull(frames[high].historyHfr()))
            }
            if (end > start + 1) add(end - 1 to checkNotNull(frames[end - 1].historyHfr()))
        })
        start = end
    }
}

internal fun sessionHfrPoints(frames: List<SessionFrame>): List<Pair<Int, Double>> =
    sessionHfrSegments(frames).flatten()

@Composable
private fun HistoryTrend(
    frames: List<SessionFrame>,
    firstIndex: Int,
    color: Color,
    selectedId: String?,
    onOpen: ((Int) -> Unit)? = null
) {
    val segments = remember(frames) { sessionHfrSegments(frames) }
    if (segments.isEmpty()) return
    val points = remember(segments) { segments.flatten() }
    val low = remember(points) { points.minOf { it.second } }
    val high = remember(points) { points.maxOf { it.second } }
    val headline = stringResource(Res.string.seq_history_chart, firstIndex + 1, firstIndex + frames.size)
    val range = if (high == low) formatDecimal(high, 2)
        else "${formatDecimal(low, 2)}–${formatDecimal(high, 2)}"
    val description = "$headline · $range px"
    Text(description, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp))
    val open by rememberUpdatedState(onOpen)
    fun position(point: Pair<Int, Double>, width: Float, height: Float): Offset {
        val x = if (frames.size == 1) 0.5f else point.first.toFloat() / (frames.size - 1)
        val y = if (high == low) 0.5f else ((high - point.second) / (high - low)).toFloat()
        return Offset(x * width, y * height)
    }
    val tap = if (onOpen == null) Modifier else Modifier.pointerInput(points, frames.size) {
        detectTapGestures { at ->
            fun distance(point: Pair<Int, Double>) =
                (position(point, size.width.toFloat(), size.height.toFloat()) - at).getDistance()
            val nearest = points.minBy { distance(it) }
            if (distance(nearest) <= 20.dp.toPx()) open?.invoke(nearest.first)
        }
    }
    Canvas(
        Modifier.fillMaxWidth().height(108.dp).testTag("sequence-history-chart")
            .semantics { contentDescription = description }
            .padding(10.dp).then(tap)
    ) {
        for (segment in segments) {
            var previous: Offset? = null
            for (point in segment) {
                val center = position(point, size.width, size.height)
                previous?.let { drawLine(color, it, center, strokeWidth = 1.5.dp.toPx()) }
                val selected = selectedId?.let { it == frames[point.first].frameId } ?: (point.first == frames.lastIndex)
                drawCircle(color, radius = if (selected) 5.dp.toPx() else 2.5.dp.toPx(), center = center)
                previous = center
            }
        }
    }
}

/** Retained for standalone callers without a run or a file-access grant. */
@Composable
fun SequenceFrameHistory(frames: List<SessionFrame>, chartColor: Color) {
    val latest = frames.lastOrNull() ?: return
    SequenceDisclosure(stringResource(Res.string.sequence_history), latest.name) {
        var anchor by rememberSaveable { mutableStateOf<Int?>(null) }
        val end = (anchor ?: frames.size).coerceIn(1, frames.size)
        val start = (end - HISTORY_PAGE).coerceAtLeast(0)
        HistoryPaging(start, end, frames.size) { next -> anchor = next.takeIf { it < frames.size } }
        for (index in end - 1 downTo start) {
            Text(frames[index].name)
            HistoryFrameText(frames[index], index + 1)
        }
        HistoryTrend(frames, 0, chartColor, selectedId = null)
    }
}
