package com.indigo.mobileobservatory.quality

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.*
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.stringResource

private fun ReviewQuery.payload() = buildJsonObject {
    put("filters", buildJsonObject { filters.forEach { (name, value) -> put(name, value) } })
    put("sort", sort)
    put("descending", descending)
    put("keptOnly", keptOnly)
}

private suspend fun StarTransport.exchange(payload: JsonObject): JsonObject = withContext(Dispatchers.Default) {
    val request = payload.toString()
    // Busy means the host declined the slot before invoking the handler.
    // Keep the same opening token and never replay an edit or a submission.
    val response = try {
        review(request)
    } catch (busy: RemoteApiException) {
        if (!busy.inspectionBusy || payload.str("action") !in setOf("open", "page")) throw busy
        delay(180)
        review(request)
    }
    remoteJson.parseToJsonElement(response).jsonObject
}

private fun JsonObject.draftIssue(): ReviewIssue? {
    val issue = obj("issue") ?: return null
    return ReviewIssue(issue.nonEmptyString("id") ?: return null,
        issue.integer("number")?.takeIf { it > 0 } ?: return null,
        issue.nonEmptyString("reason") ?: return null)
}

internal class StarReviewClient(
    private val workspace: StarWorkspace, override val key: String
) : StarReviewSource {
    private val channel get() = workspace.transport
    private var batchTicket: String? = null
    private var releaseOnRefresh: String? = null
    private var proposal: String? = null
    var unavailable by mutableStateOf(false)
        private set
    override val onPrepared = workspace.prepared?.let { open ->
        { workspace.group = null; open() }
    }

    private suspend fun send(
        action: String, query: ReviewQuery? = null, customize: JsonObjectBuilder.() -> Unit = {}
    ): JsonObject {
        check(!unavailable)
        return try {
            channel.exchange(buildJsonObject {
                put("action", action)
                put("key", key)
                if (query != null) put("query", query.payload())
                customize()
            })
        } catch (e: RemoteApiException) {
            // A sleeping client can outlive the host's group. Reopening must
            // resolve the original selection afresh and never replay an edit.
            if (e.statusCode == 404) unavailable = true
            throw e
        }
    }

    override suspend fun page(query: ReviewQuery, offset: Int): ReviewPage =
        viewerPage(query, offset, null, null)

    override suspend fun viewerPage(query: ReviewQuery, offset: Int, anchor: String?, viewing: Long?): ReviewPage {
        val release = releaseOnRefresh
        suspend fun fetch() = send("page", query) {
            put("offset", offset)
            if (anchor != null) put("anchor", anchor)
            if (viewing != null) put("viewing", viewing)
            if (release != null) put("stopBatch", release)
        }
        val root = fetch()
        currentCoroutineContext().ensureActive()
        batchTicket = root.nonEmptyString("batchTicket")
        if (releaseOnRefresh == release) releaseOnRefresh = null
        val options = root.obj("options").orEmpty().mapValues { (_, values) ->
            values.jsonArray.map { value ->
                val item = value as? JsonObject
                val id = item?.str("id") ?: value.jsonPrimitive.content
                ReviewOption(id, item?.str("label") ?: id)
            }
        }
        return ReviewPage(
            revision = requireNotNull(root.long("revision")), total = requireNotNull(root.integer("total")),
            frames = root.arr("frames").objects().map { row ->
                ReviewFrame(
                    id = requireNotNull(row.nonEmptyString("id")), number = requireNotNull(row.integer("number")),
                    name = row.str("name").orEmpty(), filter = row.str("filter"),
                    exposureSeconds = row.dbl("exposureSeconds"), hfr = row.dbl("hfr"), fwhm = row.dbl("fwhm"),
                    eccentricity = row.dbl("eccentricity"), stars = row.integer("stars"),
                    status = row.str("status") ?: "unmeasured", excluded = row.bool("excluded") == true,
                    available = row.bool("available") == true
                )
            },
            options = options, kept = root.integer("kept") ?: 0, excluded = root.integer("excluded") ?: 0,
            seconds = root.dbl("seconds") ?: 0.0, unmeasured = root.integer("unmeasured") ?: 0,
            canSubmit = root.bool("canSubmit") == true, mixedGroups = root.bool("mixedGroups") == true,
            issue = root.draftIssue(), resolvedOffset = root.integer("offset").takeIf { anchor != null }
        )
    }

    override suspend fun thumbnail(id: String) =
        channel.image(mapOf("action" to "reviewThumb", "group" to key, "id" to id))

    override suspend fun measure(query: ReviewQuery, onProgress: (Int, Int) -> Unit) {
        // A current host issues the stop token with the page, before begin can
        // be cancelled. Older hosts only supply it in the successful reply.
        val ticket = batchTicket
        batchTicket = null
        var cleanup = ticket
        var finished = false
        try {
            currentCoroutineContext().ensureActive()
            // Older hosts issue the only stop handle in their reply. Even
            // after a local cancel, collect that handle for bounded cleanup.
            // No measurement is started until we check cancellation below.
            val request = if (ticket == null) withContext(NonCancellable) {
                withTimeoutOrNull(2_000) { send("begin", query) }?.also {
                    cleanup = it.nonEmptyString("batch")
                } ?: error("Batch start timed out")
            } else send("begin", query) { put("batchTicket", ticket) }
            val token = requireNotNull(request.nonEmptyString("batch"))
            check(ticket == null || ticket == token)
            cleanup = token
            val total = requireNotNull(request.integer("total"))
            currentCoroutineContext().ensureActive()
            onProgress(0, total)
            repeat(total) { index ->
                currentCoroutineContext().ensureActive()
                val result = send("next") { put("batch", token); put("index", index) }
                check(result.integer("done") == index + 1)
                onProgress(index + 1, total)
            }
            finished = true
        } finally {
            if (!finished) releaseOnRefresh = ticket
            cleanup?.let { channel.endReview(key, it) }
        }
    }

    override suspend fun mark(id: String, excluded: Boolean) {
        check(send("mark") { put("id", id); put("excluded", excluded) }.bool("ok") == true)
    }

    override fun cancelReplacement() {
        val previous = proposal ?: return
        proposal = null
        channel.cancelReplacement(key, previous)
    }

    override suspend fun submit(query: ReviewQuery, revision: Long, replace: Boolean): ReviewSubmission {
        val result = send("submit", query) {
            put("revision", revision)
            put("replace", replace)
            if (replace) proposal?.let { put("proposal", it) }
        }
        proposal = if (result.str("status") == "conflict") result.nonEmptyString("proposal") else null
        return when (result.str("status")) {
            "ready" -> ReviewSubmission.CREATED
            "conflict" -> ReviewSubmission.CONFLICT
            "busy" -> ReviewSubmission.BUSY
            "stale", "changed" -> result.draftIssue()?.let { ReviewSubmission.Blocked(it) } ?: ReviewSubmission.CHANGED
            else -> result.draftIssue()?.let { ReviewSubmission.Blocked(it) } ?: ReviewSubmission.FAILED
        }
    }

    override fun inspect(frame: ReviewFrame, navigation: ReviewNavigation) {
        workspace.navigation = navigation
        workspace.open(InspectionSource.Review(key, frame.id, frame.name))
    }

    override fun close() = channel.endReview(key)

    companion object {
        suspend fun open(workspace: StarWorkspace, group: StarWorkspace.Group): StarReviewClient =
            workspace.transport.opening(review = true) { request ->
                val response = workspace.transport.exchange(buildJsonObject {
                    put("action", "open")
                    if (request != null) put("request", request)
                    if (group.run != null) {
                        put("run", group.run)
                        group.history?.let { history ->
                            put("history", buildJsonObject {
                                put("revision", history.revision)
                                put("count", history.count)
                                history.frameId?.let { id ->
                                    requireRemoteInspectionId(id)
                                    put("frame", id)
                                    put("number", requireNotNull(history.number))
                                }
                            })
                        }
                    } else put("items", buildJsonArray {
                        group.items.forEach { item ->
                            add(buildJsonObject {
                                put("id", item.id)
                                item.modifiedMs?.let { put("modified", it) }
                                item.contentRevision?.let { put("contentRevision", it) }
                            })
                        }
                    })
                })
                StarReviewClient(workspace, requireNotNull(response.nonEmptyString("key")))
            }
    }
}

@Composable
internal fun ReviewLayer(workspace: StarWorkspace, group: StarWorkspace.Group) {
    var review by remember(group) { mutableStateOf<StarReviewClient?>(null) }
    var failure by remember(group) { mutableStateOf<ReviewNotice?>(null) }
    var retry by remember(group) { mutableIntStateOf(0) }
    val close = { workspace.group = null }
    LaunchedEffect(group, retry, workspace.visible, workspace.viewingGeneration) {
        if (!workspace.visible || review != null) return@LaunchedEffect
        failure = null
        try { review = StarReviewClient.open(workspace, group) }
        catch (cancel: CancellationException) { ensureActive(); failure = ReviewNotice.FAILED }
        catch (e: Exception) { failure = e.reviewFailure() }
    }
    DisposableEffect(group) { onDispose { review?.close() } }
    Surface(Modifier.fillMaxSize().testTag("star-review"), color = MaterialTheme.colorScheme.surface) {
        val current = review
        if (current != null && !current.unavailable) StarReviewScreen(
            current, close, Modifier.fillMaxSize(), initialNumber = group.history?.number,
            onReturnFrame = group.history?.onReturn
        )
        else {
            ObservatoryPopupBackHandler { close() }
            Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                if (current?.unavailable == true) {
                    Text(stringResource(Res.string.star_review_unavailable))
                    Button({
                        current.close()
                        review = null
                        retry++
                    }, Modifier.testTag("review-reopen")) { Text(stringResource(Res.string.star_review_reopen)) }
                } else if (failure != null) {
                    Text(stringResource(failure.inspectionError(Res.string.star_review_failed)))
                    Button({ retry++ }) { Text(stringResource(Res.string.star_retry)) }
                } else LinearProgressIndicator()
                InspectionAction(close) { Text(stringResource(Res.string.observatory_close)) }
            }
        }
    }
}
