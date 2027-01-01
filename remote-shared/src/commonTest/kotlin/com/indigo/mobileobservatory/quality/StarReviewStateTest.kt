package com.indigo.mobileobservatory.quality

import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.screens.MEDIA_FITS_SEQUENCE_SCOPE
import com.indigo.mobileobservatory.ui.screens.MEDIA_SEQUENCE_GROUP_SCOPE
import com.indigo.mobileobservatory.ui.screens.mediaReviewable
import com.indigo.mobileobservatory.ui.screens.mediaReviewableBatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class StarReviewStateTest {
    private class Source(
        private val total: Int = 60,
        private val missing: Set<Int> = emptySet(),
        private val pageSize: Int = REVIEW_PAGE_SIZE
    ) : StarReviewSource {
        var failAt: Int? = null
        override val key = "test-review"
        var version = 7L
        val pages = mutableListOf<Pair<ReviewQuery, Int>>()
        val marks = mutableSetOf<String>()
        val submissions = mutableListOf<Triple<ReviewQuery, Long, Boolean>>()
        var outcome: ReviewSubmission = ReviewSubmission.CREATED
        var measurements = 0
        var cancelled = false
        var opened: ReviewFrame? = null
        lateinit var navigation: ReviewNavigation
        suspend fun move(delta: Int) = navigation.move(delta)

        override suspend fun page(query: ReviewQuery, offset: Int): ReviewPage {
            pages += query to offset
            check(offset != failAt)
            val subset = (1..total).filter { !query.keptOnly || it !in missing && "id-$it" !in marks }
            val rows = subset.drop(offset).take(pageSize).map {
                ReviewFrame("id-$it", it, "same.fits", excluded = "id-$it" in marks, available = it !in missing)
            }
            return ReviewPage(
                revision = version, total = subset.size, frames = rows, kept = total - marks.size - missing.size,
                excluded = marks.size, seconds = 1800.0, unmeasured = 4, canSubmit = true
            )
        }

        override suspend fun mark(id: String, excluded: Boolean) {
            if (excluded) marks.add(id) else marks.remove(id)
            version++
        }

        override suspend fun submit(query: ReviewQuery, revision: Long, replace: Boolean): ReviewSubmission {
            assertTrue(query.keptOnly)
            submissions += Triple(query, revision, replace)
            return outcome
        }

        override fun inspect(frame: ReviewFrame, navigation: ReviewNavigation) {
            opened = frame
            this.navigation = navigation
        }

        override suspend fun thumbnail(id: String): ImageBitmap? = error("Index unexpectedly requested a thumbnail")

        override suspend fun measure(query: ReviewQuery, onProgress: (Int, Int) -> Unit) {
            measurements++
            onProgress(1, 4)
            try { awaitCancellation() } finally { cancelled = true }
        }
    }

    /** The fake host is synchronous. Deliberate suspensions are explicitly cancelled. */
    private fun runNow(block: suspend () -> Unit) {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            var result: Result<Unit>? = null
            scope.launch { result = runCatching { block() } }
            requireNotNull(result).getOrThrow()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun historySelectsOnlyTheRequestedPageAndDoesNotOpenAMissingOriginal() = runNow {
        val host = Source(230, missing = setOf(198))
        val state = StarReviewState(host, initialNumber = 198)
        assertEquals(5, state.initialRow)
        state.load()
        assertEquals(listOf(ReviewQuery() to 192), host.pages)
        assertEquals("id-198", state.selectedId)
        assertEquals("id-198", state.reveal)
        state.inspect(state.page!!.frames[5])
        assertNull(host.opened)
        assertNull(state.reviewedNumber)
        assertEquals(0, host.measurements)
        state.turn(next = false)
        state.load()
        assertEquals(96, state.offset)
        assertEquals(listOf(192, 96), host.pages.map { it.second })
    }

    @Test
    fun returningFromAFilteredListUsesCaptureNumberInsteadOfVisiblePosition() = runNow {
        val host = Source(60, missing = setOf(1, 2, 37))
        val state = StarReviewState(host, initialNumber = 36)
        host.failAt = 0
        state.load()
        assertTrue(state.loadFailed)
        host.failAt = null
        state.refresh()
        state.load()
        assertEquals("id-36", state.selectedId)
        assertNull(host.opened)
        assertNull(state.reviewedNumber)
        state.togglePreview()
        state.load()
        state.inspect(state.page!!.frames[33])
        assertEquals(34, host.navigation.position)
        assertEquals(36, state.reviewedNumber)
        assertEquals("id-38", host.move(1)?.id)
        assertEquals(35, host.navigation.position)
        assertEquals(38, state.reviewedNumber)
        state.togglePreview()
        state.load()
        assertEquals("id-38", state.selectedId)
        assertEquals(38, state.reviewedNumber)
        assertEquals(0, host.measurements)
    }

    @Test
    fun viewerFollowsTheSameIdAfterSortingAndNeverFetchesUnrequestedFrames() = runNow {
        val host = Source()
        val state = StarReviewState(host)
        state.load()
        assertEquals(0, host.measurements)
        val query = ReviewQuery(mapOf("filter" to "R", "night" to "night-2"), "stars", descending = true)
        state.change(query)
        state.load()
        state.inspect(state.page!!.frames[35])
        assertEquals("id-36", host.opened?.id)
        assertEquals("id-35", host.move(-1)?.id)
        assertEquals("id-36", host.move(1)?.id)
        assertEquals("id-37", host.move(1)?.id)
        assertEquals("id-37", state.selectedId)
        assertEquals(query, state.query)
        assertEquals(listOf(ReviewQuery() to 0, query to 0), host.pages)
        state.change(ReviewQuery())
        assertNull(host.move(1))
    }

    @Test
    fun viewerPagesOnlyAtBoundariesAndRejectsAChangedOrder() = runNow {
        val host = Source(200)
        val state = StarReviewState(host)
        state.load()
        state.inspect(state.page!!.frames.last())
        assertEquals("id-97", host.move(1)?.id)
        assertEquals(96, state.offset)
        assertEquals("id-96", host.move(-1)?.id)
        assertEquals(0, state.offset)
        host.version++
        assertNull(host.move(1))
        assertEquals("id-96", state.selectedId)
        assertEquals(ReviewNotice.CHANGED, state.notice)
        assertEquals(ReviewStepNotice.CHANGED, host.navigation.feedback)
        assertFalse(host.navigation.canPrevious)
        assertFalse(host.navigation.canNext)
        assertEquals(listOf(0, 96, 0, 96), host.pages.map { it.second })
    }

    @Test
    fun missingRowsKeepTheirPositionsButAreSkippedInBothDirections() = runNow {
        val host = Source(5, setOf(1, 3, 5))
        val state = StarReviewState(host)
        state.load()
        state.inspect(state.page!!.frames.first())
        assertNull(host.opened)
        state.inspect(state.page!!.frames[1])
        val navigation = host.navigation
        assertEquals(2, navigation.position)
        assertEquals(5, navigation.total)
        assertFalse(navigation.canPrevious)
        assertTrue(navigation.canNext)
        assertEquals("id-4", navigation.move(1)?.id)
        assertEquals(4, navigation.position)
        assertEquals("id-4", state.reveal)
        assertTrue(navigation.canPrevious)
        assertFalse(navigation.canNext)
        assertNull(navigation.move(1))
        assertEquals(ReviewStepNotice.NO_NEXT, navigation.feedback)
        assertEquals("id-2", navigation.move(-1)?.id)
        assertNull(navigation.feedback)
        assertEquals("id-2", state.selectedId)
        assertEquals(1, host.pages.size)
    }

    @Test
    fun noAvailableNeighboursDisableBothDirectionsEvenAcrossShortPages() = runNow {
        val host = Source(7, (1..7).toSet() - 4, pageSize = 3)
        val state = StarReviewState(host, initialOffset = 3)
        state.load()
        state.inspect(state.page!!.frames.first())
        val navigation = host.navigation
        assertNull(navigation.move(-1))
        assertEquals(ReviewStepNotice.NO_PREVIOUS, navigation.feedback)
        assertFalse(navigation.canPrevious)
        assertNull(navigation.move(1))
        assertEquals(ReviewStepNotice.NO_NEXT, navigation.feedback)
        assertFalse(navigation.canNext)
        assertEquals(4, navigation.position)
        assertEquals(3, state.offset)
        assertEquals("id-4", state.selectedId)
        assertNull(state.reveal)
        assertEquals(listOf(3, 0, 6), host.pages.map { it.second })
    }

    @Test
    fun aLongGapResumesWithoutRepeatedRequestsOrMovingTheListUntilAHit() = runNow {
        val host = Source(301, (2..300).toSet())
        val query = ReviewQuery(mapOf("filter" to "R"), sort = "stars", descending = true)
        val state = StarReviewState(host, query)
        state.load()
        state.inspect(state.page!!.frames.first())
        val navigation = host.navigation
        assertNull(navigation.move(1))
        assertEquals(ReviewStepNotice.CONTINUE, navigation.feedback)
        assertTrue(navigation.canNext)
        assertEquals(REVIEW_STEP_PAGE_LIMIT + 1, host.pages.size)
        assertEquals(0, state.offset)
        assertEquals("id-1", state.selectedId)
        assertEquals("id-301", navigation.move(1)?.id)
        assertFalse(navigation.canNext)
        assertNull(navigation.feedback)
        assertEquals(288, state.offset)
        assertEquals("id-301", state.reveal)
        assertNull(navigation.move(-1))
        assertEquals(ReviewStepNotice.CONTINUE, navigation.feedback)
        assertEquals("id-1", navigation.move(-1)?.id)
        assertFalse(navigation.canPrevious)
        assertEquals(0, state.offset)
        assertEquals(listOf(0, 96, 192, 288, 192, 96, 0), host.pages.map { it.second })
        assertTrue(host.pages.all { it.first == query })
    }

    @Test
    fun failedPageCanBeRetriedAndTheViewerCanBeInvalidatedWhileOpen() = runNow {
        val host = Source(102, (96..99).toSet())
        val state = StarReviewState(host)
        state.load()
        state.inspect(state.page!!.frames[94])
        val navigation = host.navigation
        host.failAt = 96
        assertNull(navigation.move(1))
        assertEquals(ReviewStepNotice.FAILED, navigation.feedback)
        assertEquals("id-95", state.selectedId)
        assertTrue(navigation.canNext)
        host.failAt = null
        assertEquals("id-100", navigation.move(1)?.id)
        assertNull(navigation.feedback)
        assertEquals("id-95", navigation.move(-1)?.id)
        state.change(ReviewQuery(sort = "hfr"))
        assertFalse(navigation.canPrevious)
        assertFalse(navigation.canNext)
        assertNull(navigation.move(1))
        assertEquals(listOf(0, 96, 96, 0), host.pages.map { it.second })
    }

    @Test
    fun aBadLightCanBeLocatedAndExcludedWithoutRepeatingTheSameSubmission() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val host = Source()
            val state = StarReviewState(host)
            val bad = ReviewIssue("id-36", 36, "layout_mismatch")
            host.outcome = ReviewSubmission.Blocked(bad)
            state.change(ReviewQuery(mapOf("filter" to "R")))
            runNow { state.load() }
            state.togglePreview()
            runNow { state.load() }
            state.submit(scope)
            assertEquals(bad, state.issue)
            state.locateIssue()
            runNow { state.load() }
            assertFalse(state.query.keptOnly)
            assertEquals("R", state.query.filters["filter"])
            assertEquals("id-36", state.reveal)
            assertEquals(36, state.reviewedNumber)
            assertEquals(1, host.submissions.size)
            state.mark(scope, state.page!!.frames[35])
            runNow { state.load() }
            assertNull(state.issue)
            assertEquals(setOf("id-36"), host.marks)
        } finally { scope.cancel() }
    }

    @Test
    fun selectionNeedsPreviewAndCanOnlyReplaceAnExplicitlyConflictingDraft() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val host = Source()
            val state = StarReviewState(host)
            runNow { state.load() }
            state.mark(scope, state.page!!.frames[35])
            assertEquals(setOf("id-36"), host.marks)
            runNow { state.load() }
            state.change(ReviewQuery(mapOf("filter" to "R")))
            runNow { state.load() }
            assertEquals("id-36", state.undo?.id)
            state.submit(scope)
            assertTrue(host.submissions.isEmpty())
            state.togglePreview()
            runNow { state.load() }
            assertEquals(59, state.page!!.kept)
            assertTrue(state.page!!.frames.none { it.id == "id-36" })
            state.submit(scope, replace = true)
            assertTrue(host.submissions.isEmpty())
            host.outcome = ReviewSubmission.CONFLICT
            state.submit(scope)
            assertTrue(state.conflict)
            state.submit(scope)
            assertEquals(1, host.submissions.size)
            host.outcome = ReviewSubmission.CREATED
            state.submit(scope, replace = true)
            assertEquals(ReviewNotice.CREATED, state.notice)
            assertEquals(listOf(false, true), host.submissions.map { it.third })
            assertTrue(host.submissions.all { it.first.filters["filter"] == "R" && it.second == 8L })
            state.togglePreview()
            runNow { state.load() }
            state.restore(scope)
            assertTrue(host.marks.isEmpty())
            assertNull(state.undo)
            runNow { state.load() }
            assertEquals(60, state.page!!.kept)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun measurementIsExplicitCancellableAndNeverImplicitlyExcludesAnyFrame() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val host = Source()
            val state = StarReviewState(host)
            runNow { state.load() }
            assertEquals(0, host.measurements)
            state.measure(scope)
            state.measure(scope)
            assertEquals(1, host.measurements)
            assertEquals(1 to 4, state.progress)
            assertEquals(ReviewWork.MEASURING, state.work)
            state.cancelMeasurement()
            assertTrue(host.cancelled)
            assertEquals(ReviewWork.IDLE, state.work)
            assertTrue(state.loading)
            assertTrue(host.marks.isEmpty())
            assertEquals(ReviewNotice.CANCELLED, state.notice)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun malformedPagesAndExcludedPreviewMembersAreRejected() {
        val frame = ReviewFrame("id", 1, "a.fits")
        val good = ReviewPage(1, 1, listOf(frame), kept = 1)
        good.validate(0, true)
        val blocked = good.copy(frames = listOf(frame.copy(status = "missing", available = false)),
            issue = ReviewIssue(frame.id, 1, "missing"))
        blocked.validate(0, true)
        assertFailsWith<IllegalArgumentException> { blocked.copy(canSubmit = true).validate(0, true) }
        listOf(
            good.copy(total = 2, frames = listOf(frame, frame)),
            good.copy(total = 97, frames = List(97) { frame.copy(id = "$it") }),
            good.copy(frames = listOf(frame.copy(id = ""))),
            good.copy(frames = emptyList())
        ).forEach { assertFailsWith<IllegalArgumentException> { it.validate(0, false) } }
        assertFailsWith<IllegalArgumentException> {
            good.copy(frames = listOf(frame.copy(excluded = true))).validate(0, true)
        }
    }

    @Test
    fun entryPointsKeepRecordingsAndProtectedGroupsOutOfOrdinaryMultiSelection() {
        val image = ObservatoryMediaItem("image", "same.fits", "FITS")
        val folder = image.copy(scope = MEDIA_FITS_SEQUENCE_SCOPE)
        val group = image.copy(scope = MEDIA_SEQUENCE_GROUP_SCOPE)
        assertTrue(mediaReviewable(folder, allowRecording = true))
        assertFalse(mediaReviewable(group, allowRecording = true))
        assertFalse(mediaReviewableBatch(emptyList()))
        assertFalse(mediaReviewableBatch(listOf(image, folder)))
        assertFalse(mediaReviewableBatch(listOf(image, group)))
        assertFalse(mediaReviewableBatch(listOf(image.copy(scope = "trash"))))
        assertFalse(mediaReviewableBatch(listOf(image.copy(kind = "SER"))))
        assertTrue(mediaReviewableBatch(List(256) { image.copy(id = "$it") }))
        assertFalse(mediaReviewableBatch(List(257) { image.copy(id = "$it") }))
    }
}
