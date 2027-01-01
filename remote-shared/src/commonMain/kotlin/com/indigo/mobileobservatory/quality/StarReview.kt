package com.indigo.mobileobservatory.quality

import androidx.compose.ui.graphics.ImageBitmap

/** Filters use host-issued option IDs, never paths, labels or client-derived dates. */
data class ReviewQuery(
    val filters: Map<String, String> = emptyMap(),
    val sort: String = "capture",
    val descending: Boolean = false,
    val keptOnly: Boolean = false
)

data class ReviewOption(val id: String, val label: String)

data class ReviewFrame(
    val id: String,
    val number: Int,
    val name: String,
    val filter: String? = null,
    val exposureSeconds: Double? = null,
    val hfr: Double? = null,
    val fwhm: Double? = null,
    val eccentricity: Double? = null,
    val stars: Int? = null,
    val status: String = "unmeasured",
    val excluded: Boolean = false,
    val available: Boolean = true
)

/** Total is the count matching the query. Counts and exposure next to a
 * hand-off preview describe the actual subset accepted by the host. */
data class ReviewPage(
    val revision: Long,
    val total: Int,
    val frames: List<ReviewFrame>,
    val options: Map<String, List<ReviewOption>> = emptyMap(),
    val kept: Int = 0,
    val excluded: Int = 0,
    val seconds: Double = 0.0,
    val unmeasured: Int = 0,
    val canSubmit: Boolean = false,
    val mixedGroups: Boolean = false,
    val resolvedOffset: Int? = null,
    val issue: ReviewIssue? = null
)

data class ReviewIssue(val id: String, val number: Int, val reason: String)

sealed interface ReviewSubmission {
    data object CREATED : ReviewSubmission
    data object CONFLICT : ReviewSubmission
    data object BUSY : ReviewSubmission
    data object CHANGED : ReviewSubmission
    data object FAILED : ReviewSubmission
    data class Blocked(val issue: ReviewIssue) : ReviewSubmission
}

enum class ReviewStepNotice { NO_PREVIOUS, NO_NEXT, CONTINUE, FAILED, CHANGED }

/** Position counts every row in the current host order, including missing frames. */
interface ReviewNavigation {
    val position: Int
    val total: Int
    val canPrevious: Boolean
    val canNext: Boolean
    val feedback: ReviewStepNotice?
    suspend fun move(delta: Int): ReviewFrame?
    fun refreshAfterInspection() {}
}

interface StarReviewSource {
    val key: String
    val onPrepared: (() -> Unit)? get() = null

    /** Zero-based offset. Pages contain up to 96 ordered rows. */
    suspend fun page(query: ReviewQuery, offset: Int): ReviewPage
    /** A viewer steps in its original order and returns to the selected ID in the updated order. */
    suspend fun viewerPage(query: ReviewQuery, offset: Int, anchor: String?, viewing: Long?): ReviewPage =
        page(query, offset)
    suspend fun thumbnail(id: String): ImageBitmap?
    suspend fun measure(query: ReviewQuery, onProgress: (done: Int, total: Int) -> Unit)
    suspend fun mark(id: String, excluded: Boolean)
    suspend fun submit(query: ReviewQuery, revision: Long, replace: Boolean): ReviewSubmission
    fun cancelReplacement() {}
    fun inspect(frame: ReviewFrame, navigation: ReviewNavigation)
    fun close() {}
}
