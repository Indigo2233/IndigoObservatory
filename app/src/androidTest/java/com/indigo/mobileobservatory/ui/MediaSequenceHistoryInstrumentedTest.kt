package com.indigo.mobileobservatory.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.quality.LocalStarWorkspace
import com.indigo.mobileobservatory.quality.StarTransport
import com.indigo.mobileobservatory.quality.StarWorkspace
import com.indigo.mobileobservatory.quality.StarWorkspaceLayer
import com.indigo.mobileobservatory.sequence.SessionFrame
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.screens.MEDIA_SEQUENCE_GROUP_SCOPE
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaLibraryExtras
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaScreen
import com.indigo.mobileobservatory.ui.screens.SequenceCaptureHistorySource
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaSequenceHistoryInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    private val group = ObservatoryMediaItem(
        "sg-" + "a".repeat(32), "M31", "SEQUENCE", scope = MEDIA_SEQUENCE_GROUP_SCOPE,
        sequenceCount = 60, sequenceRevision = 1L
    )
    private val still = ObservatoryMediaItem("file-id", "ordinary.fits", "FITS")
    private val state = mutableStateOf(ObservatorySessionUi(
        phase = ObservatorySessionPhase.CONNECTED,
        role = ObservatoryRole.CONTROL,
        media = ObservatoryMediaUi(
            loaded = true, items = listOf(group, still), total = 2, canShare = true, canEdit = true,
            canDownload = true, canPostStack = true, connectionId = 1L, controlEpoch = 2L
        )
    ))
    private val pages = mutableListOf<Int>()
    private val images = mutableListOf<String>()
    private var covers = 0

    private fun show(
        workspace: StarWorkspace? = null,
        extras: ObservatoryMediaLibraryExtras = ObservatoryMediaLibraryExtras(
            canSelectMultiple = true, canBatchTrash = true
        )
    ) {
        val actions = ObservatoryActions(media = object : ObservatoryMediaActions {
            override fun openItem(item: ObservatoryMediaItem) = error("Group sent to ordinary file page")

            override fun sequenceHistory(item: ObservatoryMediaItem) = object : SequenceCaptureHistorySource {
                override val runId = item.id
                override val total = item.sequenceCount
                override val revision = item.sequenceRevision

                override suspend fun page(endExclusive: Int): List<SessionFrame> {
                    pages += endExclusive
                    return ((endExclusive - 96).coerceAtLeast(0) until endExclusive).map {
                        SessionFrame("same.fits", "L", 30.0, 2.0, frameId = "frame-$it")
                    }
                }

                override suspend fun preview(frameId: String): ImageBitmap {
                    images += frameId
                    return if (frameId == "frame-59") qualityTestFrame() else ImageBitmap(64, 64)
                }
            }

            override suspend fun loadThumbnail(item: ObservatoryMediaItem, sizePx: Int): ImageBitmap? {
                if (item == group) covers++ else return null
                return ImageBitmap(sizePx, sizePx)
            }
        })
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalStarWorkspace provides workspace) {
                    Box(Modifier.size(360.dp, 560.dp)) {
                        ObservatoryMediaScreen(state.value, actions, Modifier.fillMaxSize(), extras = extras)
                        StarWorkspaceLayer(workspace)
                    }
                }
            }
        }
    }

    @Test
    fun foregroundRestoresTheSelectedFrameAndDefersArchiveChangesUntilVisible() {
        fun setForeground(visible: Boolean) {
            compose.runOnIdle {
                state.value = state.value.copy(media = state.value.media.copy(foreground = visible))
            }
        }
        fun assertReads(expectedPages: List<Int>) {
            compose.runOnIdle {
                assertEquals(expectedPages, pages)
                assertEquals(listOf("frame-59"), images)
                assertEquals(0, covers)
            }
        }

        show()
        compose.onNodeWithTag("media-item-${group.id}").performClick()
        compose.onNodeWithTag("sequence-history-row-60").pressQualityControl()
        compose.onNodeWithTag("media-image-zoom").assertIsDisplayed()
        setForeground(false)
        compose.runOnIdle { state.value = state.value.copy(message = "background poll") }
        compose.onNodeWithTag("sequence-history-preview").assertExists()
        assertReads(listOf(60))
        setForeground(true)
        compose.onNodeWithTag("media-image-zoom-surface").assertQualityFrameVisible()
        compose.onNodeWithTag("sequence-history-back").pressQualityControl()
        compose.onNodeWithTag("sequence-history-row-60").assertIsDisplayed().assertIsSelected()
        assertReads(listOf(60))

        setForeground(false)
        compose.runOnIdle {
            val updated = group.copy(sequenceCount = 61, sequenceRevision = 2L)
            state.value = state.value.copy(media = state.value.media.copy(items = listOf(updated, still)))
        }
        assertReads(listOf(60))
        setForeground(true)
        compose.onNodeWithTag("sequence-history-row-61").assertIsDisplayed()
        assertReads(listOf(60, 61))
    }

    @Test
    fun listAndGridReusePrivateHistoryWithoutOpeningOrDownloadingTheDirectory() {
        show()
        compose.onNodeWithTag("media-file-menu-M31").assertDoesNotExist()
        compose.onNodeWithTag("media-item-${group.id}").performClick()
        compose.onNodeWithTag("sequence-history-row-60").pressQualityControl()
        compose.onNodeWithTag("media-image-zoom").assertIsDisplayed()
        compose.onNodeWithTag("media-image-zoom-surface").assertQualityFrameVisible()
        compose.onNodeWithTag("sequence-history-back").pressQualityControl()
        compose.onNodeWithTag("sequence-history-back").performClick()
        compose.runOnIdle {
            assertEquals(listOf(60), pages)
            assertEquals(listOf("frame-59"), images)
            assertEquals(0, covers)
        }
        compose.onNodeWithTag("media-view-mode-toggle").performClick()
        compose.onNodeWithTag("media-grid-item-${group.id}").assertIsDisplayed()
        repeat(8) { tick ->
            compose.runOnIdle { state.value = state.value.copy(message = "tick-$tick") }
        }
        compose.runOnIdle { assertEquals(1, covers) }
        compose.onNodeWithTag("media-grid-item-${group.id}").performClick()
        compose.onNodeWithTag("sequence-history-row-60").assertIsDisplayed()
        compose.runOnIdle {
            state.value = state.value.copy(media = state.value.media.copy(controlEpoch = 3L))
        }
        compose.onNodeWithTag("sequence-history").assertDoesNotExist()
        compose.onNodeWithTag("media-grid-item-${group.id}").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, covers) }
        compose.runOnIdle { state.value = state.value.copy(role = ObservatoryRole.VIEW) }
        compose.onNodeWithTag("media-grid-item-${group.id}").assertDoesNotExist()
    }

    @Test
    fun historyAndReviewLocateTheSameMemberAcrossWindowsWithoutOpeningOtherImages() {
        val archive = group.copy(sequenceCount = 204)
        state.value = state.value.copy(media = state.value.media.copy(items = listOf(archive), total = 1))
        val requests = CopyOnWriteArrayList<JSONObject>()
        val pins = CopyOnWriteArrayList<String>()
        val tiles = (0..8).joinToString { index ->
            """{"index":$index,"displayIndex":$index,"left":${index % 3 * 96},"top":${index / 3 * 96},
                "width":96,"height":96}"""
        }
        val transport = object : StarTransport {
            override val canReview = true
            override suspend fun review(body: String): String {
                val request = JSONObject(body)
                requests.add(request)
                return when (request.getString("action")) {
                    "open" -> """{"key":"review-test"}"""
                    "page" -> {
                        val offset = request.getInt("offset")
                        val rows = (offset + 1..minOf(offset + 96, 204)).joinToString { n ->
                            """{"id":"review-$n","number":$n,"name":"same.fits","available":${n != 180}}"""
                        }
                        """{"revision":1,"total":204,"frames":[$rows]}"""
                    }
                    else -> error(body)
                }
            }
            override suspend fun record(parameters: Map<String, String>): String = when (parameters["action"]) {
                "pin" -> {
                    val id = parameters.getValue("id")
                    pins.add(id)
                    """{"key":"$id","width":288,"height":288}"""
                }
                "layout" -> """{"blockSize":96,"tiles":[$tiles],
                    "window":{"left":0,"top":0,"width":96,"height":96}}"""
                else -> error(parameters)
            }
            override suspend fun image(parameters: Map<String, String>) =
                if (parameters["action"] == "atlas") ImageBitmap(288, 288) else null
            override fun close(key: String) = Unit
        }
        fun waitFor(tag: String) {
            compose.waitUntil(10_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        }
        show(StarWorkspace(transport) {})
        compose.onNodeWithTag("media-item-${archive.id}").performClick()
        repeat(2) { compose.onNodeWithTag("sequence-history-earlier").performClick() }
        compose.onNodeWithTag("sequence-history-row-180").performClick()
        compose.onNodeWithTag("media-image-zoom").assertIsDisplayed()
        compose.onNodeWithTag("sequence-history-back").performClick()
        compose.onNodeWithTag("sequence-star-review").performClick()
        waitFor("review-select-180")
        // The original became unavailable after the history preview. Its row still exists.
        compose.onNodeWithTag("review-select-180").assertIsDisplayed().assertIsSelected().assertIsNotEnabled()
        val history = requests.first().getJSONObject("history")
        assertEquals(180, history.getInt("number"))
        assertEquals("frame-179", history.getString("frame"))
        assertEquals(204, history.getInt("count"))
        assertEquals(1L, history.getLong("revision"))
        assertFalse(requests.first().toString().contains("same.fits"))
        assertEquals(96, requests[1].getInt("offset"))
        assertEquals(emptyList<String>(), pins.toList())
        compose.onNodeWithTag("review-previous").performClick()
        waitFor("review-select-1")
        compose.onNodeWithTag("review-select-1").performClick()
        waitFor("star-pixels")
        compose.onNodeWithTag("star-back").performClick()
        compose.onNodeWithTag("review-back").performClick()
        waitFor("sequence-history-row-1")
        compose.onNodeWithTag("sequence-history-row-1").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle {
            assertEquals(listOf(204, 12), pages)
            assertEquals(listOf("frame-179"), images)
            assertEquals(listOf("review-1"), pins.toList())
        }
    }

    @Test
    fun interruptedHistorySupportsIndividualInspectionWithoutGroupReview() {
        val history = group.copy(id = "sg-h-" + "1".repeat(32))
        state.value = state.value.copy(media = state.value.media.copy(items = listOf(history), total = 1))
        val transport = object : StarTransport {
            override val canReview = true
            override suspend fun record(parameters: Map<String, String>) = error("Unexpected full image request")
            override suspend fun image(parameters: Map<String, String>) = error("Unexpected pixel request")
            override fun close(key: String) = Unit
        }
        show(StarWorkspace(transport) {})
        compose.onNodeWithTag("media-file-menu-M31").assertDoesNotExist()
        compose.onNodeWithTag("media-item-${history.id}").performClick()
        compose.onNodeWithTag("sequence-history-row-60").assertIsDisplayed()
        compose.onNodeWithTag("sequence-star-review").assertDoesNotExist()
        compose.onNodeWithTag("sequence-history-row-60").performClick()
        compose.onNodeWithTag("media-image-zoom").assertIsDisplayed()
        compose.onNodeWithTag("history-inspect-stars").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf(60), pages)
            assertEquals(listOf("frame-59"), images)
        }
    }

    @Test
    fun reviewOnlySelectionUsesOpaqueFitsIdsAndLeavesOtherOperationsUnavailable() {
        val raw = still.copy(modifiedMs = 11L)
        val second = still.copy(id = "light-2", name = "second.fits", modifiedMs = 12L)
        val jpeg = still.copy(id = "jpeg", name = "export.jpg", kind = "JPG")
        state.value = state.value.copy(media = state.value.media.copy(items = listOf(raw, second, group, jpeg), total = 4))
        val requests = CopyOnWriteArrayList<JSONObject>()
        val transport = object : StarTransport {
            override val canReview = true
            override suspend fun record(parameters: Map<String, String>) = error("Unexpected full image request")
            override suspend fun image(parameters: Map<String, String>) = error("Unexpected pixel request")
            override fun close(key: String) = Unit
            override suspend fun review(body: String): String {
                val request = JSONObject(body)
                requests.add(request)
                return when (request.getString("action")) {
                    "open" -> """{"key":"review-test"}"""
                    "page" -> """{"revision":1,"total":0,"frames":[]}"""
                    else -> error("Unexpected review operation")
                }
            }
        }
        show(StarWorkspace(transport) {}, extras = ObservatoryMediaLibraryExtras())
        compose.onNodeWithTag("media-library-more").performClick()
        compose.onNodeWithTag("media-multi-select").performClick()
        compose.onNodeWithTag("media-batch-trash").assertDoesNotExist()
        compose.onNodeWithTag("media-item-${group.id}").assertIsNotEnabled()
        compose.onNodeWithTag("media-item-${jpeg.id}").assertIsNotEnabled()
        compose.onNodeWithTag("media-item-${raw.id}").performClick()
        compose.onNodeWithTag("media-item-${second.id}").performClick()
        compose.onNodeWithTag("media-batch-more").performClick()
        compose.onNodeWithTag("media-batch-star-review").performClick()
        compose.waitUntil(timeoutMillis = 5000) { requests.size >= 2 }
        compose.onNodeWithTag("review-back").assertIsDisplayed()
        val open = requests.first()
        assertEquals("open", open.getString("action"))
        assertFalse(open.has("run"))
        val members = open.getJSONArray("items")
        assertEquals(2, members.length())
        for ((index, expected) in listOf(raw, second).withIndex()) {
            val member = members.getJSONObject(index)
            assertEquals(expected.id, member.getString("id"))
            assertEquals(expected.modifiedMs, member.getLong("modified"))
            assertFalse(member.has("name"))
        }
        assertEquals("page", requests[1].getString("action"))
        assertEquals("review-test", requests[1].getString("key"))
        assertEquals(emptyList<Int>(), pages)
    }

    @Test
    fun aProtectedGroupCannotBecomeABatchOperand() {
        show()
        compose.onNodeWithTag("media-library-more").performClick()
        compose.onNodeWithTag("media-multi-select").performClick()
        compose.onNodeWithTag("media-item-${group.id}").assertIsNotEnabled()
        compose.onNodeWithTag("media-batch-trash").assertIsNotEnabled()
        compose.onNodeWithTag("media-item-${still.id}").performClick()
        compose.runOnIdle {
            assertEquals(emptyList<Int>(), pages)
            assertEquals(0, covers)
        }
    }
}
