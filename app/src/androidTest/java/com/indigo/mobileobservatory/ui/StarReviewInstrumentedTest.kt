package com.indigo.mobileobservatory.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import com.indigo.mobileobservatory.quality.LocalFocusField
import com.indigo.mobileobservatory.quality.LocalStarWorkspace
import com.indigo.mobileobservatory.remote.shared.RemoteApiException
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.quality.ReviewFrame
import com.indigo.mobileobservatory.quality.ReviewNavigation
import com.indigo.mobileobservatory.quality.ReviewOption
import com.indigo.mobileobservatory.quality.ReviewPage
import com.indigo.mobileobservatory.quality.ReviewQuery
import com.indigo.mobileobservatory.quality.ReviewSubmission
import com.indigo.mobileobservatory.quality.StarReviewScreen
import com.indigo.mobileobservatory.quality.StarReviewSource
import com.indigo.mobileobservatory.quality.StarTransport
import com.indigo.mobileobservatory.quality.StarWorkspace
import com.indigo.mobileobservatory.quality.StarWorkspaceLayer
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.awaitCancellation
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StarReviewInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    private class Source : StarReviewSource {
        override val key = "review-60"
        val queries = mutableListOf<ReviewQuery>()
        val thumbnails = mutableListOf<String>()
        val marked = mutableSetOf<String>()
        val opened = mutableListOf<String>()
        val calls = mutableListOf<Boolean>()
        var draftOpened = false
        var cancelled = false
        var measurements = 0
        var version = 1L
        override val onPrepared: () -> Unit = { draftOpened = true }

        override suspend fun page(query: ReviewQuery, offset: Int): ReviewPage {
            queries += query
            val frames = (1..60).map { n ->
                ReviewFrame(
                    id = "key-$n", number = n, name = "same.fits", filter = if (n % 2 == 0) "R" else "L",
                    exposureSeconds = 30.0, excluded = "key-$n" in marked
                )
            }.filter { !query.keptOnly || !it.excluded }
            return ReviewPage(
                revision = version, frames = frames, total = frames.size, kept = 60 - marked.size,
                excluded = marked.size, seconds = 1800.0, canSubmit = true, unmeasured = 60,
                options = mapOf("filter" to listOf(ReviewOption("red", "R"), ReviewOption("luminance", "L")))
            )
        }

        override suspend fun thumbnail(id: String): ImageBitmap {
            thumbnails += id
            return if (id == "key-36") qualityTestFrame() else ImageBitmap(32, 32)
        }

        override suspend fun measure(query: ReviewQuery, onProgress: (Int, Int) -> Unit) {
            measurements++
            onProgress(5, 60)
            try { awaitCancellation() } finally { cancelled = true }
        }

        override suspend fun mark(id: String, excluded: Boolean) {
            if (excluded) marked.add(id) else marked.remove(id)
            version++
        }

        override suspend fun submit(query: ReviewQuery, revision: Long, replace: Boolean): ReviewSubmission {
            assertTrue(query.keptOnly)
            assertEquals(version, revision)
            calls += replace
            return if (replace) ReviewSubmission.CREATED else ReviewSubmission.CONFLICT
        }

        override fun inspect(frame: ReviewFrame, navigation: ReviewNavigation) {
            opened += frame.id
        }
    }

    private fun show(): Source {
        val source = Source()
        compose.setContent {
            MaterialTheme {
                StarReviewScreen(source, {}, Modifier.size(360.dp, 560.dp))
            }
        }
        compose.onNodeWithTag("review-frames").assertIsDisplayed()
        return source
    }

    @Test
    fun frame36IsSelectedByIdAndCanBeExcludedRestoredAndHandedOffAfterConfirmation() {
        val source = show()
        compose.runOnIdle {
            assertTrue(source.thumbnails.size in 1..20)
            assertEquals(0, source.measurements)
        }
        compose.onNodeWithTag("review-frames").performScrollToIndex(35)
        val row = compose.onNodeWithTag("review-select-36")
        val mark = compose.onNodeWithTag("review-mark-36")
        row.assertQualityFrameVisible()
        assertTrue(row.fetchSemanticsNode().boundsInRoot.right <= mark.fetchSemanticsNode().boundsInRoot.left)
        row.pressQualityControl().assertIsSelected()
        mark.pressQualityControl()
        compose.runOnIdle {
            assertEquals(listOf("key-36"), source.opened)
            assertEquals(setOf("key-36"), source.marked)
        }
        compose.onNodeWithTag("review-undo").performClick()
        compose.runOnIdle { assertTrue(source.marked.isEmpty()) }
        compose.onNodeWithTag("review-mark-36").performClick()
        compose.onNodeWithTag("review-stack").performClick()
        compose.onNodeWithTag("review-frames").performScrollToIndex(35)
        compose.onNodeWithTag("review-select-37").assertIsDisplayed()
        compose.onNodeWithTag("review-select-36").assertDoesNotExist()
        compose.runOnIdle { assertTrue(source.calls.isEmpty()) }
        compose.onNodeWithTag("review-confirm").performClick()
        compose.onNodeWithTag("review-replace").performClick()
        compose.onNodeWithTag("review-open-draft").performClick()
        compose.runOnIdle {
            assertEquals(listOf(false, true), source.calls)
            assertTrue(source.draftOpened)
        }
    }

    @Test
    fun expiredSessionReopensTheOriginalGroupOnlyAfterExplicitTap() {
        val events = java.util.concurrent.CopyOnWriteArrayList<String>()
        val transport = object : StarTransport {
            override val canReview = true
            override suspend fun review(body: String): String {
                val input = JSONObject(body)
                val action = input.getString("action")
                events.add(action)
                return when (action) {
                    "open" -> {
                        check(input.getString("run") == "session")
                        JSONObject().put("key", "group-${events.count { it == "open" }}").toString()
                    }
                    "page" -> {
                        if (input.getString("key") == "group-1") throw RemoteApiException(404, "missing")
                        """{"revision":2,"total":1,"kept":1,"frames":[
                            {"id":"f","number":1,"name":"reopened.fit","available":true}]}"""
                    }
                    else -> error("Unexpected mutation $action")
                }
            }
            override suspend fun record(parameters: Map<String, String>) = error("No implicit inspection")
            override suspend fun image(parameters: Map<String, String>): ImageBitmap? = null
            override fun close(key: String) = Unit
            override fun endReview(key: String, batch: String?) { events.add("close-$key") }
        }
        val workspace = StarWorkspace(transport) {}.apply { review("session") }
        compose.setContent {
            CompositionLocalProvider(LocalStarWorkspace provides workspace) {
                MaterialTheme { StarWorkspaceLayer(workspace) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("review-reopen").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("open", "page"), events.toList())
        compose.onNodeWithTag("review-reopen").pressQualityControl()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("review-select-1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("reopened.fit").assertIsDisplayed()
        assertEquals(listOf("open", "page", "close-group-1", "open", "page"), events.toList())
    }

    @Test
    fun viewerButtonsSkipMissingRowsPreserveScaleAndReturnToTheVisibleFrame() {
        val pins = CopyOnWriteArrayList<Pair<String, String?>>()
        val closedPins = CopyOnWriteArrayList<String>()
        val ended = CopyOnWriteArrayList<String>()
        val tiles = (0..8).joinToString { index ->
            """{"index":$index,"displayIndex":$index,"left":${index % 3 * 96},"top":${index / 3 * 96},
                "width":96,"height":96}"""
        }
        val transport = object : StarTransport {
            override val canReview = true
            override suspend fun review(body: String) = when (JSONObject(body).getString("action")) {
                "open" -> """{"key":"session"}"""
                "page" -> """{"revision":1,"total":3,"kept":2,"frames":[
                    {"id":"a","number":1,"name":"same.fit","available":true},
                    {"id":"b","number":2,"name":"same.fit","available":false},
                    {"id":"c","number":3,"name":"same.fit","available":true}]}"""
                else -> error(body)
            }
            override suspend fun record(parameters: Map<String, String>) = when (parameters["action"]) {
                "pin" -> {
                    val id = parameters.getValue("id")
                    pins.add(id to parameters["lock"])
                    JSONObject().put("key", id).put("width", 288).put("height", 288)
                        .put("stamp", "same-sensor-window")
                        .put("focusScan", "old".takeIf { id == "c" }).toString()
                }
                "layout" -> """{"blockSize":96,"tiles":[$tiles],
                    "window":{"left":0,"top":0,"width":96,"height":96}}"""
                else -> error(parameters)
            }
            override suspend fun image(parameters: Map<String, String>): ImageBitmap? = when (parameters["action"]) {
                "atlas" -> ImageBitmap(288, 288)
                "window" -> ImageBitmap(96, 96)
                else -> null
            }
            override fun close(key: String) { closedPins.add(key) }
            override fun endReview(key: String, batch: String?) { ended.add(key) }
        }
        val workspace = StarWorkspace(transport) {}.apply { review("session") }
        val field = FocusFieldInstrumentedTest.Source()
        compose.setContent {
            CompositionLocalProvider(LocalFocusField provides field, LocalStarWorkspace provides workspace) {
                MaterialTheme { StarWorkspaceLayer(workspace) }
            }
        }
        fun waitFor(tag: String) {
            compose.waitUntil(10_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        }
        waitFor("review-select-1")
        compose.onNodeWithTag("review-select-2").assertIsNotEnabled()
        compose.onNodeWithTag("review-select-1").performClick()
        waitFor("star-pixels")
        compose.onNodeWithTag("star-review-position").assertTextEquals("1/3")
        compose.onNodeWithTag("star-menu").performClick()
        compose.onNodeWithTag("star-field-report").performScrollTo().performClick()
        waitFor("focus-field-empty")
        compose.onNodeWithTag("focus-field-all").assertIsDisplayed()
        compose.onNodeWithTag("focus-field-close").performClick()
        compose.runOnIdle { assertEquals(0, field.loads) }
        compose.onNodeWithTag("star-prev").assertIsNotEnabled()
        compose.onNodeWithTag("star-next").assertIsEnabled().performClick()
        waitFor("star-pixels")
        compose.onNodeWithTag("star-review-position").assertTextEquals("3/3")
        compose.onNodeWithTag("star-next").assertIsNotEnabled()
        compose.onNodeWithTag("star-menu").performClick()
        compose.onNodeWithTag("star-field-report").performScrollTo().performClick()
        waitFor("focus-field-reason")
        compose.onNodeWithTag("focus-field-plane").assertDoesNotExist()
        compose.onNodeWithTag("focus-field-close").performClick()
        compose.runOnIdle { assertEquals(listOf("old"), field.reads) }
        compose.onNodeWithTag("star-pixels").performTouchInput { click(center) }
        waitFor("star-tile-next")
        waitFor("star-pixels")
        compose.onNodeWithTag("star-native-scale").performClick()
        compose.onNodeWithText("100%").assertIsDisplayed()
        compose.runOnIdle { workspace.setViewingActive(false) }
        compose.onNodeWithTag("star-pixels").assertDoesNotExist()
        compose.runOnIdle { workspace.setViewingActive(true) }
        waitFor("star-pixels")
        compose.onNodeWithText("100%").assertIsDisplayed()
        compose.onNodeWithTag("star-tile-next").performScrollTo().performClick()
        waitFor("star-pixels")
        compose.onNodeWithText("100%").assertIsDisplayed()
        compose.onNodeWithTag("star-prev").assertIsEnabled().performClick()
        waitFor("star-pixels")
        compose.onNodeWithText("100%").assertIsDisplayed()
        compose.onNodeWithTag("star-prev").assertIsNotEnabled()
        assertEquals(listOf("a" to null, "c" to "a", "a" to "c"), pins.toList())
        compose.onNodeWithTag("star-back").performClick() // reset zoom
        compose.onNodeWithTag("star-back").performClick() // leave tile
        compose.onNodeWithTag("star-back").performClick() // return to the list
        compose.onNodeWithTag("star-inspection").assertDoesNotExist()
        compose.onNodeWithTag("review-select-1").assertIsSelected()
        // Finish the actual navigation flow while the Compose owner is still
        // resumed, before the instrumentation activity starts tearing down.
        compose.onNodeWithTag("review-back").performClick()
        compose.onNodeWithTag("star-review").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("a", closedPins.last())
            assertEquals(listOf("session"), ended.toList())
        }
    }

    @Test
    fun filterEditLoadsOnlyOnApplyAndMeasurementStopsOnCancel() {
        val source = show()
        compose.onNodeWithTag("review-filters").performClick()
        compose.onNodeWithTag("review-filter-filter").performClick()
        compose.onNodeWithTag("review-option-filter-0").performClick()
        compose.runOnIdle { assertEquals(1, source.queries.size) }
        compose.onNodeWithTag("review-apply").performClick()
        compose.onNodeWithTag("review-sort").performClick()
        compose.onNodeWithTag("review-sort-hfr").performClick()
        compose.runOnIdle {
            assertEquals(ReviewQuery(mapOf("filter" to "red"), "hfr"), source.queries.last())
            assertEquals(0, source.measurements)
        }
        compose.onNodeWithTag("review-measure").performScrollTo().performClick()
        compose.onNodeWithTag("review-progress").assertIsDisplayed()
        compose.onNodeWithTag("review-cancel").performClick()
        compose.onNodeWithTag("review-notice").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, source.measurements)
            assertTrue(source.cancelled)
            assertTrue(source.marked.isEmpty())
        }
    }
}
