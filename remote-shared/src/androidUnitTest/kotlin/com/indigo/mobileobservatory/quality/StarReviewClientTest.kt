package com.indigo.mobileobservatory.quality

import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.remote.shared.RemoteApiException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import kotlin.test.*

class StarReviewClientTest {
    private class Transport(val respond: suspend (String, JsonObject) -> String) : StarTransport {
        val stops = mutableListOf<Pair<String, String>>()
        val dismissed = mutableListOf<Pair<String, String>>()
        override fun cancelReplacement(key: String, proposal: String) { dismissed.add(key to proposal) }
        override suspend fun review(body: String): String {
            val input = Json.parseToJsonElement(body).jsonObject
            if (input.getValue("action").jsonPrimitive.content != "open")
                assertEquals("group", input.getValue("key").jsonPrimitive.content)
            return respond(input.getValue("action").jsonPrimitive.content, input)
        }
        override fun endReview(key: String, batch: String?) { stops.add(key to requireNotNull(batch)) }
        override suspend fun record(parameters: Map<String, String>): String = error("Unused")
        override suspend fun image(parameters: Map<String, String>): ImageBitmap? = error("Unused")
        override fun close(key: String) = Unit
    }

    private val query = ReviewQuery()

    @Test fun retryOnlyBusyOpensAndPagesAndKeepTheGroupAfterTransientIo() = runBlocking<Unit> {
        val sent = mutableListOf<JsonObject>()
        val host = Transport { action, input ->
            sent.add(input)
            when (sent.size) {
                1, 3, 6 -> throw RemoteApiException(409, "wait", errorCode = "busy")
                2 -> """{"key":"group"}"""
                4 -> page(null)
                5 -> throw RemoteApiException(503, "read failed")
                else -> error("Unexpected replay of $action")
            }
        }
        val client = StarReviewClient.open(StarWorkspace(host) {}, StarWorkspace.Group("run", emptyList()))
        assertEquals(1, client.page(query, 0).total)
        assertEquals(sent[0], sent[1])
        assertEquals(sent[2], sent[3])
        assertFailsWith<RemoteApiException> { client.page(query, 0) }
        assertFalse(client.unavailable)
        assertFailsWith<RemoteApiException> { client.mark("f", true) }
        assertEquals(6, sent.size)
    }

    @Test fun missingGroupRequiresExplicitReopenWithoutReplayingTheFailedMark() = runBlocking<Unit> {
        val actions = mutableListOf<String>()
        val host = Transport { action, _ ->
            actions.add(action)
            throw RemoteApiException(404, "unavailable")
        }
        val client = StarReviewClient(StarWorkspace(host) {}, "group")
        assertFailsWith<RemoteApiException> { client.mark("f", true) }
        assertTrue(client.unavailable)
        assertFailsWith<IllegalStateException> { client.page(query, 0) }
        assertEquals(listOf("mark"), actions)
    }

    private fun page(ticket: String?) = buildJsonObject {
        put("revision", 1)
        put("total", 1)
        put("unmeasured", 1)
        put("frames", buildJsonArray { add(buildJsonObject { put("id", "f"); put("number", 1) }) })
        if (ticket != null) put("batchTicket", ticket)
    }.toString()

    @Test fun dismissalReleasesTheProposalOnceAndSubmissionOnlyUsesTheCurrentId() = runBlocking<Unit> {
        var round = 0
        val host = Transport { action, input ->
            assertEquals("submit", action)
            if (input.getValue("replace").jsonPrimitive.boolean) {
                assertEquals("p2", input.getValue("proposal").jsonPrimitive.content)
                """{"status":"ready"}"""
            } else {
                assertFalse("proposal" in input)
                """{"status":"conflict","proposal":"p${++round}"}"""
            }
        }
        val source = StarReviewClient(StarWorkspace(host) {}, "group")
        assertEquals(ReviewSubmission.CONFLICT, source.submit(query, 1, false))
        source.cancelReplacement()
        source.cancelReplacement()
        assertEquals(ReviewSubmission.CONFLICT, source.submit(query, 1, false))
        assertEquals(ReviewSubmission.CREATED, source.submit(query, 1, true))
        source.cancelReplacement()
        assertEquals(listOf("group" to "p1"), host.dismissed)
    }

    @Test fun controlLossIsNotRetriedAsBusyEvenAfterABatchCancellation() = runBlocking<Unit> {
        var calls = 0
        val host = Transport { action, _ ->
            when (action) {
                "page" -> if (++calls == 1) page("ticket")
                    else throw RemoteApiException(409, "review busy", errorCode = "control_lost")
                "begin" -> throw RemoteApiException(409, "wait", errorCode = "busy")
                else -> error("No write allowed")
            }
        }
        val state = StarReviewState(StarReviewClient(StarWorkspace(host) {}, "group"))
        state.load()
        state.measure(this)
        coroutineContext.job.children.toList().joinAll()
        assertEquals(ReviewNotice.HOST_BUSY, state.notice)
        state.load()
        assertEquals(2, calls)
        assertEquals(ReviewNotice.CONTROL_LOST, state.loadError)
    }

    @Test fun legacyCancellationWaitsForTheOnlyHandleAndDoesNotMeasure() = runBlocking<Unit> {
        val began = CompletableDeferred<Unit>()
        val reply = CompletableDeferred<Unit>()
        val host = Transport { action, _ ->
            assertEquals("begin", action)
            began.complete(Unit)
            reply.await()
            """{"batch":"late","total":2}"""
        }
        val source = StarReviewClient(StarWorkspace(host) {}, "group")
        val job = launch { source.measure(query) { _, _ -> fail("Cancelled before next") } }
        withTimeout(5000) { began.await() }
        job.cancel()
        reply.complete(Unit)
        job.join()
        assertEquals(listOf("group" to "late"), host.stops)
    }

    @Test fun cancelBeforeBeginReplyStopsExactlyThatBatchAndSettlesItOnRefresh() = runBlocking<Unit> {
        val began = CompletableDeferred<Unit>()
        var refreshes = 0
        var begins = 0
        val host = Transport { action, input ->
            when (action) {
                "page" -> if ("stopBatch" !in input) page("old") else {
                    assertEquals("old", input.getValue("stopBatch").jsonPrimitive.content)
                    if (++refreshes == 1) throw RemoteApiException(409, "review busy")
                    page("new")
                }
                "begin" -> if (++begins == 1) {
                    assertEquals("old", input.getValue("batchTicket").jsonPrimitive.content)
                    began.complete(Unit)
                    awaitCancellation()
                } else {
                    assertEquals("new", input.getValue("batchTicket").jsonPrimitive.content)
                    """{"batch":"new","total":1}"""
                }
                "next" -> {
                    assertEquals("new", input.getValue("batch").jsonPrimitive.content)
                    """{"done":1}"""
                }
                else -> error("Unexpected mutation")
            }
        }
        val source = StarReviewClient(StarWorkspace(host) {}, "group")
        source.page(query, 0)
        val job = launch { source.measure(query) { _, _ -> error("No reply") } }
        withTimeout(5000) { began.await() }
        job.cancelAndJoin()
        assertEquals(listOf("group" to "old"), host.stops)
        source.page(query, 0)
        assertEquals(2, refreshes)
        val progress = mutableListOf<Int>()
        source.measure(query) { done, _ -> progress.add(done) }
        assertEquals(listOf(0, 1), progress)
        assertEquals(2, begins)
        assertEquals(listOf("group" to "old", "group" to "new"), host.stops)
    }

    @Test fun staleSourceLocatesTheMissingRowOnItsOwnPageAndRestoresTheFilterAfterExclusion() = runBlocking<Unit> {
        var reads = 0
        var marks = 0
        val host = Transport { action, input ->
            when (action) {
                "page" -> {
                    val query = input.getValue("query").jsonObject
                    val filters = query.getValue("filters").jsonObject
                    assertEquals("R", filters.getValue("filter").jsonPrimitive.content)
                    when (++reads) {
                        1 -> {
                            assertTrue(query.getValue("keptOnly").jsonPrimitive.boolean)
                            """{"revision":1,"total":100,"kept":100,"canSubmit":true,
                                "frames":[{"id":"a","available":true,"number":1}]}"""
                        }
                        2 -> {
                            assertEquals("b", input.getValue("anchor").jsonPrimitive.content)
                            assertFalse(query.getValue("keptOnly").jsonPrimitive.boolean)
                            assertFalse("status" in filters)
                            """{"revision":2,"total":100,"offset":96,"kept":100,"canSubmit":false,
                                "frames":[{"id":"b","available":false,"number":97,"status":"missing"}],
                                "issue":{"id":"b","number":97,"reason":"missing"}}"""
                        }
                        3 -> {
                            assertEquals("valid", filters.getValue("status").jsonPrimitive.content)
                            """{"revision":3,"total":99,"kept":99,"canSubmit":true,
                                "frames":[{"id":"a","available":true,"number":1}]}"""
                        }
                        else -> error("Unexpected page read")
                    }
                }
                "submit" -> """{"status":"stale","issue":{"id":"b","number":97,"reason":"source_changed"}}"""
                "mark" -> {
                    assertEquals("b", input.getValue("id").jsonPrimitive.content)
                    assertTrue(input.getValue("excluded").jsonPrimitive.boolean)
                    marks++
                    """{"ok":true}"""
                }
                else -> error("Unexpected action")
            }
        }
        val query = ReviewQuery(mapOf("filter" to "R", "status" to "valid"), keptOnly = true)
        val state = StarReviewState(StarReviewClient(StarWorkspace(host) {}, "group"), query)
        state.load()
        state.submit(this)
        val submitJobs = coroutineContext.job.children.toList()
        withTimeout(5000) { submitJobs.joinAll() }
        assertTrue(state.loading)
        state.load()
        assertFalse(state.loadFailed)
        assertEquals("b", state.reveal)
        assertEquals(96, state.offset)
        assertEquals(0, marks)
        state.mark(this, state.page!!.frames.single())
        val children = coroutineContext.job.children.toList()
        withTimeout(5000) { children.joinAll() }
        state.load()
        assertEquals(1, marks)
        assertEquals(query.copy(keptOnly = false), state.query)
        assertTrue(state.page!!.canSubmit)
        assertNull(state.issue)
    }

    @Test fun cancellationInTheSameUiTurnCannotLeaveTheReviewBusy() = runBlocking<Unit> {
        val host = Transport { action, _ ->
            when (action) {
                "page" -> page("early")
                "begin" -> awaitCancellation()
                else -> error("Unexpected advance")
            }
        }
        val state = StarReviewState(StarReviewClient(StarWorkspace(host) {}, "group"))
        state.load()
        state.measure(this)
        state.cancelMeasurement()
        val children = coroutineContext.job.children.toList()
        withTimeout(5000) { children.joinAll() }
        assertEquals(ReviewWork.IDLE, state.work)
        assertEquals(ReviewNotice.CANCELLED, state.notice)
        assertTrue(state.loading)
        assertEquals(listOf("group" to "early"), host.stops)
    }

    @Test fun mismatchedReplyCanNeverStopOrAdvanceAnotherBatch() = runBlocking<Unit> {
        val host = Transport { action, _ ->
            when (action) {
                "page" -> page("my-ticket")
                "begin" -> """{"batch":"another-ticket","total":1}"""
                else -> error("Unexpected advance")
            }
        }
        val source = StarReviewClient(StarWorkspace(host) {}, "group")
        source.page(query, 0)
        assertFailsWith<IllegalStateException> { source.measure(query) { _, _ -> fail() } }
        assertEquals(listOf("group" to "my-ticket"), host.stops)
    }

    @Test fun viewerReturnsOnceToTheLastSelectedFrameAfterItsSortedPositionChanges() = runBlocking<Unit> {
        var reads = 0
        val host = Transport { action, input ->
            assertEquals("page", action)
            val query = input.getValue("query").jsonObject
            assertEquals("hfr", query.getValue("sort").jsonPrimitive.content)
            assertEquals("L", query.getValue("filters").jsonObject.getValue("filter").jsonPrimitive.content)
            when (++reads) {
                1 -> """{"revision":7,"total":120,"frames":[{"id":"a","available":true,"number":96}]}"""
                2 -> {
                    assertEquals(7, input.getValue("viewing").jsonPrimitive.int)
                    assertFalse("anchor" in input)
                    """{"revision":7,"total":120,"frames":[{"id":"b","available":true,"number":97}]}"""
                }
                3 -> {
                    assertEquals("b", input.getValue("anchor").jsonPrimitive.content)
                    assertFalse("viewing" in input)
                    """{"revision":8,"total":120,"offset":0,"frames":[{"id":"b","available":true,"number":97,"hfr":2.1}]}"""
                }
                else -> error("Unexpected page read")
            }
        }
        val workspace = StarWorkspace(host) {}
        val source = StarReviewClient(workspace, "group")
        val sorted = ReviewQuery(mapOf("filter" to "L"), sort = "hfr")
        val state = StarReviewState(source, sorted, initialOffset = 95)
        state.load()
        state.inspect(state.page!!.frames.single())
        val viewer = requireNotNull(workspace.navigation)
        assertEquals("b", viewer.move(1)?.id)
        assertEquals(96, state.offset)
        viewer.refreshAfterInspection()
        viewer.refreshAfterInspection()
        assertEquals(1, state.request)
        state.load()
        assertEquals(3, reads)
        assertEquals(0, state.offset)
        assertEquals("b", state.selectedId)
        assertEquals("b", state.reveal)
        assertEquals(2.1, state.page!!.frames.single().hfr)
        assertEquals(sorted, state.query)
    }

    @Test fun legacyHostStillIssuesItsOwnTokenAndStopsDuringNext() = runBlocking<Unit> {
        val processing = CompletableDeferred<Unit>()
        val host = Transport { action, input ->
            assertFalse("batchTicket" in input || "stopBatch" in input)
            when (action) {
                "page" -> page(null)
                "begin" -> """{"batch":"legacy","total":1}"""
                "next" -> {
                    assertEquals("legacy", input.getValue("batch").jsonPrimitive.content)
                    processing.complete(Unit)
                    awaitCancellation()
                }
                else -> error("Unexpected mutation")
            }
        }
        val source = StarReviewClient(StarWorkspace(host) {}, "group")
        source.page(query, 0)
        val job = launch { source.measure(query) { _, _ -> } }
        withTimeout(5000) { processing.await() }
        job.cancelAndJoin()
        source.page(query, 0)
        assertEquals(listOf("group" to "legacy"), host.stops)
    }
}
