package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.ui.components.WorkspaceMenu
import com.indigo.mobileobservatory.ui.components.WorkspaceConfirmation
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryBackButton
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatoryProgressBar
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.screens.MediaThumbnailCache
import com.indigo.mobileobservatory.ui.screens.simpleNumber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.StringResource

internal fun ReviewNotice?.inspectionError(fallback: StringResource) = when (this) {
    ReviewNotice.HOST_BUSY -> Res.string.star_host_busy
    ReviewNotice.CONTROL_LOST -> Res.string.star_control_lost
    else -> fallback
}

@Composable
fun StarReviewScreen(
    source: StarReviewSource, onDismiss: () -> Unit, modifier: Modifier = Modifier,
    initialNumber: Int? = null, onReturnFrame: ((Int) -> Unit)? = null
) {
    key(source.key) {
        ReviewContent(source, onDismiss, modifier, initialNumber, onReturnFrame)
    }
}

@Composable
private fun ReviewContent(
    source: StarReviewSource, onDismiss: () -> Unit, modifier: Modifier,
    initialNumber: Int?, onReturnFrame: ((Int) -> Unit)?
) {
    val state = rememberSaveable(saver = StarReviewState.saver(source)) {
        StarReviewState(source, initialNumber = initialNumber)
    }
    val mainList = rememberLazyListState(initialFirstVisibleItemIndex = state.initialRow)
    val keptList = rememberLazyListState()
    val filterPanel = rememberSaveable { mutableStateOf(false) }
    val workspace = LocalStarWorkspace.current
    if (workspace?.visible == false) {
        LaunchedEffect(state) { state.cancelMeasurement(); state.dismissConflict() }
    } else {
        VisibleReview(state, mainList, keptList, filterPanel, workspace?.viewingGeneration,
            onDismiss, modifier, onReturnFrame)
    }
}

@Composable
private fun VisibleReview(
    state: StarReviewState, mainList: LazyListState, keptList: LazyListState,
    filterPanel: androidx.compose.runtime.MutableState<Boolean>, generation: Int?,
    onDismiss: () -> Unit, modifier: Modifier, onReturnFrame: ((Int) -> Unit)?
) {
    val preview = state.query.keptOnly
    val list = if (preview) keptList else mainList
    var filters by filterPanel
    val scope = rememberCoroutineScope()
    val thumbnails = remember(state.source, generation) { ReviewThumbnails(state.source) }
    LaunchedEffect(state.request, generation) { state.load() }
    fun back() {
        when {
            state.conflict -> state.dismissConflict()
            filters -> filters = false
            preview -> state.togglePreview()
            else -> {
                state.reviewedNumber?.let { onReturnFrame?.invoke(it) }
                onDismiss()
            }
        }
    }
    ObservatoryPopupBackHandler { back() }
    if (state.conflict) {
        WorkspaceConfirmation(
            onDismissRequest = state::dismissConflict,
            title = { Text(stringResource(Res.string.star_review_conflict)) },
            confirmButton = {
                InspectionAction(
                    onClick = { state.submit(scope, replace = true) },
                    modifier = Modifier.testTag("review-replace")
                ) { Text(stringResource(Res.string.star_review_replace)) }
            },
            dismissButton = {
                InspectionAction(state::dismissConflict, Modifier.testTag("review-cancel-replacement")) {
                    Text(stringResource(Res.string.observatory_cancel))
                }
            }
        )
    }
    Surface(modifier.fillMaxSize().testTag("star-review")) {
        Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
            val page = state.page
            if (filters && page != null) {
                StarReviewFilters(state.query, page.options, { filters = false }) { query ->
                    filters = false
                    if (query != state.query) {
                        mainList.requestScrollToItem(0)
                        state.change(query)
                    }
                }
                return@Column
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ObservatoryBackButton(::back, Modifier.testTag("review-back"))
                Text(
                    stringResource(if (preview) Res.string.star_review_preview else Res.string.star_review_title),
                    style = MaterialTheme.typography.titleMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                val blocked = state.issue
                if (!preview && page?.mixedGroups == true) {
                    InspectionAction({ filters = true }, enabled = state.enabled,
                        modifier = Modifier.testTag("review-choose-group")) {
                        Text(stringResource(Res.string.star_review_choose_group))
                    }
                } else if (blocked != null && !preview && state.undo != null) {
                    InspectionAction(state::locateIssue, enabled = state.enabled,
                        modifier = Modifier.testTag("review-locate-issue")) {
                        Text(stringResource(Res.string.star_review_locate, blocked.number))
                    }
                } else if (state.issue == null && page != null && page.canSubmit && page.kept > 0 &&
                    state.notice != ReviewNotice.CREATED) {
                    InspectionAction(
                        onClick = {
                            if (preview) state.submit(scope) else {
                                keptList.requestScrollToItem(0)
                                state.togglePreview()
                            }
                        },
                        enabled = state.enabled,
                        modifier = Modifier.testTag(if (preview) "review-confirm" else "review-stack")
                    ) {
                        Text(stringResource(if (preview) Res.string.star_review_create else Res.string.star_review_stack))
                    }
                }
            }
            if (state.loading || state.work == ReviewWork.MARKING || state.work == ReviewWork.SUBMITTING) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (state.loadFailed) {
                Text(stringResource(state.loadError.inspectionError(Res.string.star_review_load_failed)))
                InspectionAction(onClick = state::refresh, modifier = Modifier.testTag("review-retry")) {
                    Text(stringResource(Res.string.observatory_retry))
                }
            }
            ReviewFeedback(state, onUndo = { state.restore(scope) })
            if (page == null) return@Column
            if (state.work == ReviewWork.MEASURING) {
                MeasurementProgress(state)
            } else if (!preview) {
                ReviewOrdering(state, page, mainList, onFilter = { filters = true }, onMeasure = { state.measure(scope) })
            }
            ReviewTotal(state, page, list)
            if (page.frames.isEmpty()) {
                Text(stringResource(Res.string.star_review_empty), Modifier.padding(12.dp))
            } else {
                val reveal = state.reveal
                LaunchedEffect(reveal) {
                    if (reveal != null) {
                        val row = page.frames.indexOfFirst { it.id == reveal }
                        if (row >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == row }) {
                            list.scrollToItem(row)
                        }
                        state.reveal = null
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("review-frames"),
                    state = list
                ) {
                    items(page.frames, key = { it.id }) { frame ->
                        ReviewRow(
                            frame, thumbnails, frame.id == state.selectedId, preview, state.enabled,
                            onOpen = { state.inspect(frame) }, onMark = { state.mark(scope, frame) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewOrdering(
    state: StarReviewState, page: ReviewPage, list: LazyListState, onFilter: () -> Unit, onMeasure: () -> Unit
) {
    val query = state.query
    val enabled = state.enabled
    fun applySort(next: ReviewQuery) {
        if (next == query) return
        list.requestScrollToItem(0)
        state.change(next)
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        InspectionAction(onClick = onFilter, enabled = enabled, modifier = Modifier.testTag("review-filters")) {
            Text(if (query.filters.isEmpty()) stringResource(Res.string.star_review_filters)
                else stringResource(Res.string.star_review_filter_count, query.filters.size))
        }
        Box {
            var menu by remember { mutableStateOf(false) }
            InspectionAction(
                onClick = { menu = true }, enabled = enabled, modifier = Modifier.testTag("review-sort")
            ) { Text(reviewSortName(query.sort)) }
            WorkspaceMenu(expanded = menu, onDismissRequest = { menu = false }) {
                reviewSorts.forEach { field ->
                    DropdownMenuItem(
                        text = { Text(reviewSortName(field)) },
                        onClick = { menu = false; applySort(query.copy(sort = field)) },
                        modifier = Modifier.testTag("review-sort-$field").semantics { selected = field == query.sort }
                    )
                }
            }
        }
        InspectionAction(
            onClick = { applySort(query.copy(descending = !query.descending)) },
            enabled = enabled, modifier = Modifier.testTag("review-direction")
        ) {
            Text(stringResource(if (query.descending) Res.string.star_review_descending else Res.string.star_review_ascending))
        }
        if (page.unmeasured > 0) {
            InspectionAction(
                onClick = onMeasure,
                enabled = enabled, modifier = Modifier.testTag("review-measure")
            ) { Text(stringResource(Res.string.star_review_measure, page.unmeasured)) }
        }
    }
}

@Composable
private fun ReviewFeedback(state: StarReviewState, onUndo: () -> Unit) {
    val notice = state.notice
    val undo = state.undo
    val prepared = state.source.onPrepared
    val issue = state.issue
    if (notice != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(when (notice) {
                    ReviewNotice.FAILED, ReviewNotice.HOST_BUSY, ReviewNotice.CONTROL_LOST ->
                        notice.inspectionError(Res.string.star_review_failed)
                    ReviewNotice.CANCELLED -> Res.string.star_review_cancelled
                    ReviewNotice.CREATED -> if (prepared == null) Res.string.star_review_created_remote
                        else Res.string.star_review_created
                    ReviewNotice.CHANGED -> Res.string.star_review_changed
                    ReviewNotice.BUSY -> Res.string.star_review_busy
                }),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).testTag("review-notice")
            )
            if (notice == ReviewNotice.CREATED) {
                if (prepared != null) {
                    InspectionAction(onClick = prepared, modifier = Modifier.testTag("review-open-draft")) {
                        Text(stringResource(Res.string.star_review_open))
                    }
                }
            } else {
                InspectionAction(onClick = { state.notice = null }) { Text(stringResource(Res.string.observatory_close)) }
            }
        }
    } else if (undo != null && !state.query.keptOnly && state.work != ReviewWork.MEASURING) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(
                    if (undo.restoreExcluded) Res.string.star_review_did_restore else Res.string.star_review_did_exclude,
                    undo.number
                ),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
            )
            InspectionAction(onClick = onUndo, enabled = state.enabled, modifier = Modifier.testTag("review-undo")) {
                Text(stringResource(Res.string.media_detail_undo))
            }
        }
    } else if (issue != null && state.work == ReviewWork.IDLE) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(when (issue.reason) {
                "missing", "source_changed" -> Res.string.star_review_source_missing
                "layout_mismatch", "calibration_mismatch" -> Res.string.star_review_layout_mismatch
                "recording_active" -> Res.string.star_review_in_use
                else -> Res.string.star_review_not_light
            }, issue.number), Modifier.weight(1f).testTag("review-blocked"), style = MaterialTheme.typography.bodySmall)
            InspectionAction(state::locateIssue, enabled = state.enabled, modifier = Modifier.testTag("review-locate-issue")) {
                Text(stringResource(Res.string.star_review_locate, issue.number))
            }
        }
    }
}

@Composable
private fun MeasurementProgress(state: StarReviewState) {
    val (done, total) = state.progress
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).testTag("review-progress")) {
            Text(stringResource(Res.string.star_review_progress, done, total))
            ObservatoryProgressBar(if (total > 0) done.toFloat() / total else 0f)
        }
        InspectionAction(onClick = state::cancelMeasurement, modifier = Modifier.testTag("review-cancel")) {
            Text(stringResource(Res.string.observatory_cancel))
        }
    }
}

@Composable
private fun ReviewTotal(state: StarReviewState, page: ReviewPage, list: LazyListState) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (state.offset != 0 || page.total > page.frames.size) {
            InspectionAction(
                onClick = { list.requestScrollToItem(0); state.turn(false) },
                enabled = state.enabled && state.offset > 0, modifier = Modifier.testTag("review-previous")
            ) { Text(stringResource(Res.string.star_review_previous)) }
            val end = state.offset + page.frames.size
            Text(stringResource(Res.string.star_review_range, state.offset + 1, end, page.total))
            InspectionAction(
                onClick = { list.requestScrollToItem(0); state.turn(true) },
                enabled = state.enabled && end < page.total, modifier = Modifier.testTag("review-next")
            ) { Text(stringResource(Res.string.star_review_next)) }
        }
        Text(
            stringResource(Res.string.star_review_summary, page.kept, page.excluded, simpleNumber(page.seconds)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 6.dp).testTag("review-summary")
        )
    }
}

/** The LazyColumn requests only composed thumbnails. A mark or a viewer step
 * can rebind the same frame without fetching its bitmap again. */
private class ReviewThumbnails(private val source: StarReviewSource) {
    private val cache = MediaThumbnailCache<ImageBitmap>(maxEntries = 12)
    private val slots = Semaphore(2)
    suspend fun read(id: String): ImageBitmap? = slots.withPermit {
        cache.get(id) ?: source.thumbnail(id)?.also { image ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            cache.put(id, image)
        }
    }
}

@Composable
private fun ReviewRow(
    frame: ReviewFrame,
    thumbnails: ReviewThumbnails,
    highlighted: Boolean,
    preview: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onMark: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val background = if (highlighted) colors.primaryContainer else colors.surface
    Row(
        Modifier.fillMaxWidth().background(background).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f).testTag("review-select-${frame.number}")
                .semantics { selected = highlighted }.clickable(enabled = enabled && frame.available, onClick = onOpen)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReviewThumbnail(frame.id, frame.available, thumbnails)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val title = stringResource(Res.string.seq_history_frame, frame.number)
                val exposure = frame.exposureSeconds?.takeIf { it.isFinite() && it > 0 }?.let { "${simpleNumber(it)} s" }
                val exclusion = if (frame.excluded) stringResource(Res.string.star_review_excluded) else null
                Text(
                    listOfNotNull(title, exclusion, frame.filter, exposure).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (frame.excluded) colors.error else colors.onSurface
                )
                Text(frame.name, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
                val metrics = listOfNotNull(
                    frame.hfr?.takeIf(Double::isFinite)?.let { "HFR ${formatDecimal(it, 2)} px" },
                    frame.fwhm?.takeIf(Double::isFinite)?.let { "FWHM ${formatDecimal(it, 2)} px" },
                    frame.eccentricity?.takeIf(Double::isFinite)?.let {
                        "${stringResource(Res.string.star_review_eccentricity)} ${formatDecimal(it, 3)}"
                    },
                    frame.stars?.let { stringResource(Res.string.seq_history_valid_stars, it) }
                )
                if (metrics.isNotEmpty()) {
                    Text(metrics.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
                if (!frame.available || frame.status != "valid" || metrics.isEmpty()) {
                    val info = when {
                        !frame.available -> stringResource(Res.string.seq_history_missing)
                        frame.status == "few" -> stringResource(Res.string.star_review_not_enough)
                        frame.status == "valid" -> stringResource(Res.string.seq_history_unmeasured)
                        else -> reviewStatus(frame.status)
                    }
                    Text(info, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }
        if (!preview) {
            InspectionAction(
                onClick = onMark, enabled = enabled, modifier = Modifier.testTag("review-mark-${frame.number}")
            ) {
                Text(stringResource(if (frame.excluded) Res.string.star_review_restore else Res.string.star_review_exclude))
            }
        }
    }
}

@Composable
private fun ReviewThumbnail(id: String, available: Boolean, thumbnails: ReviewThumbnails) {
    var image by remember(id, available) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(id, available) {
        if (!available) return@LaunchedEffect
        image = try {
            thumbnails.read(id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    Box(Modifier.size(56.dp).background(MaterialTheme.colorScheme.surfaceVariant)) {
        image?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
