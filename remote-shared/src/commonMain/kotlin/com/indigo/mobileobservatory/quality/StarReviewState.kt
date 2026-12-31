package com.indigo.mobileobservatory.quality

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import com.indigo.mobileobservatory.remote.shared.RemoteApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val REVIEW_PAGE_SIZE = 96
internal const val REVIEW_STEP_PAGE_LIMIT = 2
internal val reviewFields = listOf("group", "night", "filter", "camera", "exposure", "bin", "status")
internal val reviewSorts = listOf("capture", "hfr", "fwhm", "eccentricity", "stars")

internal data class ReviewUndo(val id: String, val number: Int, val restoreExcluded: Boolean)
internal enum class ReviewNotice { CANCELLED, FAILED, CREATED, BUSY, CHANGED, HOST_BUSY, CONTROL_LOST }

internal fun Exception.reviewFailure() = when {
    this !is RemoteApiException -> ReviewNotice.FAILED
    inspectionBusy -> ReviewNotice.HOST_BUSY
    errorCode == "control_lost" || statusCode == 401 || statusCode == 403 ||
        statusCode == 409 && message == "control lost" -> ReviewNotice.CONTROL_LOST
    else -> ReviewNotice.FAILED
}
internal enum class ReviewWork { IDLE, MEASURING, MARKING, SUBMITTING }

internal fun ReviewPage.validate(offset: Int, preview: Boolean) {
    require(offset >= 0 && total >= 0 && frames.size <= REVIEW_PAGE_SIZE)
    require(offset >= total && frames.isEmpty() ||
        offset < total && frames.size in 1..(total - offset))
    require(frames.all { it.id.isNotBlank() } && frames.map { it.id }.distinct().size == frames.size)
    require(kept >= 0 && excluded >= 0 && seconds.isFinite() && seconds >= 0)
    if (preview) {
        require(total == kept && frames.none { it.excluded })
        require(frames.all { it.available } || !canSubmit)
    }
}

/** UI state only. The host owns ordering, filtering, totals, revisions and persisted marks. */
internal class StarReviewState(
    val source: StarReviewSource,
    initialQuery: ReviewQuery = ReviewQuery(),
    initialOffset: Int = 0,
    initialNumber: Int? = null
) {
    // Only the initial, unfiltered capture order maps numbers directly to offsets.
    private var pendingNumber = initialNumber?.takeIf { it > 0 && initialOffset == 0 && initialQuery == ReviewQuery() }
    val initialRow get() = pendingNumber?.let { (it - 1) % REVIEW_PAGE_SIZE } ?: 0
    var reviewedNumber: Int? = null
        private set
    var query by mutableStateOf(initialQuery)
        private set
    var offset by mutableIntStateOf(pendingNumber?.let { it - 1 - initialRow } ?: initialOffset)
        private set
    var page by mutableStateOf<ReviewPage?>(null)
        private set
    var request by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(true)
        private set
    var loadError by mutableStateOf<ReviewNotice?>(null)
        private set
    val loadFailed get() = loadError != null
    var work by mutableStateOf(ReviewWork.IDLE)
        private set
    var progress by mutableStateOf(0 to 0)
        private set
    var undo by mutableStateOf<ReviewUndo?>(null)
        private set
    var notice by mutableStateOf<ReviewNotice?>(null)
    private var preflightIssue by mutableStateOf<ReviewIssue?>(null)
    private var restoreStatus: String? = null
    val issue: ReviewIssue? get() = preflightIssue ?: page?.issue
    var conflict by mutableStateOf(false)
        private set
    var selectedId by mutableStateOf<String?>(null)
        private set
    var reveal by mutableStateOf<String?>(null)
    private var listOffset = offset
    private var measurement: Job? = null
    private var returnAnchor: String? = null
    private val steps = Mutex()
    private val previous = mutableMapOf<Int, Int>()
    val enabled get() = !loading && work == ReviewWork.IDLE && !conflict && page != null

    private suspend fun fetch(query: ReviewQuery, offset: Int, anchor: String? = null, viewing: Long? = null): ReviewPage {
        val result = if (anchor == null && viewing == null) source.page(query, offset)
            else source.viewerPage(query, offset, anchor, viewing)
        currentCoroutineContext().ensureActive()
        result.validate(result.resolvedOffset?.takeIf { anchor != null } ?: offset, query.keptOnly)
        return result
    }

    suspend fun load() {
        val ticket = request
        val filter = query
        val anchor = returnAnchor
        try {
            val result = fetch(filter, offset, anchor)
            if (ticket != request) return
            val start = result.resolvedOffset?.takeIf { anchor != null } ?: offset
            if (start > 0 && start >= result.total) {
                change(filter, 0)
                return
            }
            pendingNumber?.let { number ->
                // Missing originals still have a row. Highlight it without opening an image.
                val target = requireNotNull(result.frames.getOrNull(number - start - 1))
                require(target.number == number)
                selectedId = target.id
                reveal = target.id
                pendingNumber = null
            }
            if (anchor != null) {
                returnAnchor = null
                offset = start
                reveal = anchor.takeIf { id -> result.frames.any { it.id == id } }
            }
            page = result
            previous[start + result.frames.size] = start
            loadError = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (ticket == request) {
                page = null
                loadError = e.reviewFailure()
            }
        } finally {
            if (ticket == request) loading = false
        }
    }

    fun dismissConflict() {
        if (!conflict) return
        conflict = false
        source.cancelReplacement()
    }

    fun refresh() {
        loading = true
        loadError = null
        dismissConflict()
        request++
    }

    fun change(filter: ReviewQuery, start: Int = 0) {
        if (work != ReviewWork.IDLE || conflict) return
        pendingNumber = null
        preflightIssue = null
        restoreStatus = null
        returnAnchor = null
        if (query != filter) previous.clear()
        query = filter
        offset = start.coerceAtLeast(0)
        page = null
        notice = null
        refresh()
    }

    fun locateIssue() {
        val blocked = issue ?: return
        if (!enabled) return
        // A lost source drops out of a status filter. Reveal it in the same group
        // and restore the original subset as soon as the user excludes the frame.
        val status = restoreStatus ?: query.filters["status"]?.takeIf {
            it != "missing" && blocked.reason in setOf("missing", "source_changed")
        }
        val filters = if (status == null) query.filters else query.filters - "status"
        change(query.copy(filters = filters, keptOnly = false), if (query.keptOnly) listOffset else offset)
        restoreStatus = status
        preflightIssue = blocked
        selectedId = blocked.id
        reviewedNumber = blocked.number
        returnAnchor = blocked.id
    }

    fun togglePreview() {
        if (!query.keptOnly) {
            if (!enabled || page?.canSubmit != true || (page?.kept ?: 0) <= 0) return
            listOffset = offset
        }
        change(query.copy(keptOnly = !query.keptOnly), if (query.keptOnly) listOffset else 0)
    }

    private fun before() = previous[offset] ?: (offset - REVIEW_PAGE_SIZE).coerceAtLeast(0)

    fun turn(next: Boolean) {
        val current = page ?: return
        if (!enabled) return
        val target = if (next) offset + current.frames.size else before()
        if (target != offset && target in 0 until current.total) change(query, target)
    }

    private fun select(frame: ReviewFrame) {
        selectedId = frame.id
        reviewedNumber = frame.number
    }

    fun inspect(frame: ReviewFrame) {
        val visible = page ?: return
        val row = visible.frames.indexOfFirst { it.id == frame.id && it.available }
        if (!enabled || row < 0) return
        select(visible.frames[row])
        source.inspect(visible.frames[row], Navigation(visible, row))
    }

    /** Skip missing rows without moving the list or fetching pixels for the intervening frames.
     * Long gaps resume at the first unexamined row on the next tap in that direction. */
    private inner class Navigation(visible: ReviewPage, row: Int) : ReviewNavigation {
        private val ticket = request
        private val revision = visible.revision
        override val total = visible.total
        override var position by mutableIntStateOf(offset + row + 1)
            private set
        override var feedback by mutableStateOf<ReviewStepNotice?>(null)
            private set
        private var earlier by mutableIntStateOf(nearest(visible, row, -1))
        private var later by mutableIntStateOf(nearest(visible, row, 1))
        private val current get() = request == ticket && enabled
        override val canPrevious get() = current && earlier >= 0
        override val canNext get() = current && later < total

        override fun refreshAfterInspection() {
            if (!current) return
            returnAnchor = selectedId
            previous.clear()
            reveal = null
            refresh()
        }

        private fun nearest(result: ReviewPage, from: Int, delta: Int): Int {
            var index = from + delta
            while (index in result.frames.indices && !result.frames[index].available) index += delta
            return offset + index
        }

        override suspend fun move(delta: Int): ReviewFrame? = steps.withLock {
            if (!current || (delta != -1 && delta != 1)) return@withLock null
            var result = page ?: return@withLock null
            var start = offset
            var target = if (delta < 0) earlier else later
            var reads = 0
            feedback = null
            while (target in 0 until total) {
                val index = target - start
                val frame = result.frames.getOrNull(index)
                if (frame != null) {
                    if (frame.available) {
                        page = result
                        offset = start
                        select(frame)
                        reveal = frame.id
                        position = target + 1
                        earlier = nearest(result, index, -1)
                        later = nearest(result, index, 1)
                        return@withLock frame
                    }
                    target += delta
                    continue
                }
                if (reads++ >= REVIEW_STEP_PAGE_LIMIT) break
                // Prefer the actual previous page. After a restore we may not know its
                // length. If the estimate falls short, request the exact target next.
                start = if (target < start) previous[target + 1] ?: (target + 1 - REVIEW_PAGE_SIZE).coerceAtLeast(0)
                    else target
                result = try {
                    fetch(query, start, viewing = revision)
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    feedback = ReviewStepNotice.FAILED
                    return@withLock null
                } catch (_: Exception) {
                    feedback = ReviewStepNotice.FAILED
                    return@withLock null
                }
                if (!current) return@withLock null
                if (result.revision != revision || result.total != total) {
                    feedback = ReviewStepNotice.CHANGED
                    notice = ReviewNotice.CHANGED
                    refresh()
                    return@withLock null
                }
                previous[start + result.frames.size] = start
            }
            if (delta < 0) earlier = target else later = target
            feedback = when {
                target < 0 -> ReviewStepNotice.NO_PREVIOUS
                target >= total -> ReviewStepNotice.NO_NEXT
                else -> ReviewStepNotice.CONTINUE
            }
            null
        }
    }

    fun mark(scope: CoroutineScope, frame: ReviewFrame) {
        if (query.keptOnly || page?.frames?.none { it.id == frame.id } != false) return
        val prior = ReviewUndo(frame.id, frame.number, frame.excluded)
        updateMark(scope, prior, restoring = false)
    }

    fun restore(scope: CoroutineScope) {
        if (!query.keptOnly) undo?.let { updateMark(scope, it, restoring = true) }
    }

    private fun updateMark(scope: CoroutineScope, prior: ReviewUndo, restoring: Boolean) {
        if (!enabled) return
        preflightIssue = null
        work = ReviewWork.MARKING
        notice = null
        scope.launch {
            try {
                source.mark(prior.id, if (restoring) prior.restoreExcluded else !prior.restoreExcluded)
                ensureActive()
                undo = if (restoring) null else prior
                restoreStatus?.let {
                    query = query.copy(filters = query.filters + ("status" to it))
                    offset = listOffset
                    previous.clear()
                    restoreStatus = null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                notice = e.reviewFailure()
            } finally {
                work = ReviewWork.IDLE
                if (isActive) refresh()
            }
        }
    }

    fun measure(scope: CoroutineScope) {
        val remaining = page?.unmeasured ?: return
        if (!enabled || query.keptOnly || remaining <= 0) return
        work = ReviewWork.MEASURING
        progress = 0 to remaining
        notice = null
        // Install cleanup before a same-turn cancellation can skip the body.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            measurement = currentCoroutineContext()[Job]
            try {
                ensureActive()
                source.measure(query) { done, total ->
                    if (isActive) progress = done to total
                }
            } catch (cancelled: CancellationException) {
                notice = ReviewNotice.CANCELLED
                throw cancelled
            } catch (e: Exception) {
                notice = e.reviewFailure()
            } finally {
                work = ReviewWork.IDLE
                measurement = null
                if (scope.isActive) refresh()
            }
        }
    }

    fun cancelMeasurement() { measurement?.cancel() }

    fun submit(scope: CoroutineScope, replace: Boolean = false) {
        val preview = page ?: return
        if (!query.keptOnly || !preview.canSubmit || preview.kept <= 0 || loading ||
            work != ReviewWork.IDLE || conflict != replace || issue != null || notice == ReviewNotice.CREATED) return
        conflict = false
        notice = null
        preflightIssue = null
        work = ReviewWork.SUBMITTING
        scope.launch {
            try {
                val result = source.submit(query, preview.revision, replace)
                ensureActive()
                when (result) {
                    ReviewSubmission.CREATED -> notice = ReviewNotice.CREATED
                    ReviewSubmission.CONFLICT -> conflict = true
                    ReviewSubmission.BUSY -> notice = ReviewNotice.BUSY
                    ReviewSubmission.CHANGED -> {
                        notice = ReviewNotice.CHANGED
                        refresh()
                    }
                    is ReviewSubmission.Blocked -> preflightIssue = result.issue
                    ReviewSubmission.FAILED -> notice = ReviewNotice.FAILED
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                notice = e.reviewFailure()
            } finally {
                if (!conflict) source.cancelReplacement()
                work = ReviewWork.IDLE
                if (isActive && preflightIssue?.reason in setOf("missing", "source_changed")) locateIssue()
            }
        }
    }

    companion object {
        /** Restore only IDs and UI choices. Never save bitmaps, host data or a replacement confirmation. */
        fun saver(source: StarReviewSource) = listSaver<StarReviewState, String>(
            save = { state ->
                listOf(
                    state.query.sort, state.query.descending.toString(), state.query.keptOnly.toString(),
                    state.offset.toString(), state.listOffset.toString(), state.selectedId.orEmpty(),
                    state.undo?.id.orEmpty(), state.undo?.number.toString(), state.undo?.restoreExcluded.toString()
                ) + reviewFields.map { state.query.filters[it].orEmpty() } +
                    listOf(state.reviewedNumber.toString(), state.pendingNumber.toString(), state.restoreStatus.orEmpty())
            },
            restore = { values ->
                val filters = reviewFields.mapIndexedNotNull { i, key ->
                    values[i + 9].takeIf(String::isNotBlank)?.let { key to it }
                }.toMap()
                val query = ReviewQuery(filters, values[0], values[1].toBoolean(), values[2].toBoolean())
                StarReviewState(source, query, values[3].toInt()).apply {
                    listOffset = values[4].toInt()
                    selectedId = values[5].ifEmpty { null }
                    reviewedNumber = values.getOrNull(9 + reviewFields.size)?.toIntOrNull()
                    pendingNumber = values.getOrNull(10 + reviewFields.size)?.toIntOrNull()
                    restoreStatus = values.getOrNull(11 + reviewFields.size)?.takeIf(String::isNotEmpty)
                    if (values[6].isNotEmpty()) undo = ReviewUndo(values[6], values[7].toInt(), values[8].toBoolean())
                }
            }
        )
    }
}
