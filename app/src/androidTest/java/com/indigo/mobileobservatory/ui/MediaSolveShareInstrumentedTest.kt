package com.indigo.mobileobservatory.ui

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.recording.MediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryCapabilities
import com.indigo.mobileobservatory.ui.model.ObservatoryControlUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaDetailScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaLibraryActions
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaLibraryExtras
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaScreen
import com.indigo.mobileobservatory.ui.screens.PlateSolveScreen
import com.indigo.mobileobservatory.ui.screens.PlayerScreen
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaSolveShareInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    @Before fun fixtures() { root = File(context.cacheDir, "media-selection-${UUID.randomUUID()}").apply { check(mkdirs()) } }
    @After fun cleanUp() { root.deleteRecursively() }

    private fun image(path: String): File = File(root, path).apply {
        parentFile!!.mkdirs()
        val bitmap = Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888)
        outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }

    @Test fun appImageSelectionCancelAndRestorationPreserveCurrentFile() {
        val first = image("captures/JPG/first.png")
        val second = image("captures/JPG/second.png")
        val restoration = StateRestorationTester(compose)
        restoration.setContent { MaterialTheme {
            PlateSolveScreen(initialFile = first, recordingsDir = File(root, "recordings"),
                capturesDir = File(root, "captures"), onBack = {})
        } }
        compose.onNodeWithTag("plate-choose-library").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(second.name).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(context.getString(R.string.cancel)).performClick()
        compose.onNodeWithTag("plate-selected-image").assertTextEquals(first.name)
        compose.onNodeWithTag("plate-choose-library").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(second.name).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(second.name).performClick()
        compose.onNodeWithTag("plate-selected-image").assertTextEquals(second.name)
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("plate-selected-image").assertTextEquals(second.name)
    }

    @Test fun albumExposesSingleFileShareWithoutBatchSelection() {
        val image = image("captures/JPG/photo.png")
        compose.setContent { MaterialTheme {
            PlayerScreen(File(root, "recordings"), File(root, "captures"), initialCategory = MediaCategory.PHOTOS, onBack = {})
        } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("media-file-menu-${image.name}").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("media-file-menu-${image.name}").performClick()
        compose.onNodeWithTag("media-share-${image.name}").assertIsDisplayed().assertHasClickAction()
    }

    @Test fun viewerOffersPreviewAndOriginalSharingAndReturnsFromSolveToSameImage() {
        val image = image("captures/JPG/photo.png")
        val restoration = StateRestorationTester(compose)
        restoration.setContent { MaterialTheme {
            PlayerScreen(File(root, "recordings"), File(root, "captures"), initialFile = image, onBack = {})
        } }
        compose.onNodeWithTag("media-image-share").performClick()
        compose.onNodeWithText(context.getString(R.string.media_share_preview)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.media_share_original)).assertIsDisplayed()
        // A normal Back closes the share menu before leaving the image.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.onNodeWithContentDescription(context.getString(R.string.plate_solve)).performClick()
        compose.onNodeWithTag("plate-selected-image").assertTextEquals(image.name)
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("plate-selected-image").assertTextEquals(image.name)
        compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
        compose.onNodeWithTag("media-image-share").assertIsDisplayed()
        compose.onNodeWithText(image.name).assertIsDisplayed()
    }

    @Test fun sharedMediaListGatesSolveAndDirectoryFileActions() {
        val opened = mutableListOf<String>()
        val stacked = mutableListOf<String>()
        val solved = mutableListOf<String>()
        val mediaActions = object : ObservatoryMediaActions {
            override fun openItem(item: ObservatoryMediaItem) { opened += item.id }
            override fun postStack(item: ObservatoryMediaItem) { stacked += item.id }
            override fun plateSolve(item: ObservatoryMediaItem) { solved += item.id }
        }
        val items = mutableStateOf(listOf(ObservatoryMediaItem("mp4-id", "clip.mp4", "MP4")))
        compose.setContent {
            MaterialTheme {
                val current = items.value
                ObservatoryMediaScreen(
                    state = ObservatorySessionUi(
                        phase = ObservatorySessionPhase.CONNECTED,
                        role = ObservatoryRole.HOST,
                        control = ObservatoryControlUi(role = ObservatoryRole.HOST, isController = true),
                        capabilities = ObservatoryCapabilities(
                            filesRead = true,
                            filesWrite = true,
                            imageEdit = true,
                            postStack = true,
                            plateSolve = true
                        ),
                        media = ObservatoryMediaUi(
                            loaded = true,
                            category = ObservatoryMediaCategory.RECENT,
                            total = current.size,
                            items = current,
                            canShare = true,
                            canEdit = true,
                            canDownload = true,
                            canPostStack = true,
                            postStackKinds = setOf("SER", "PSER", "FIT", "FITS"),
                            canPlateSolve = true
                        )
                    ),
                    actions = ObservatoryActions(media = mediaActions),
                    extras = ObservatoryMediaLibraryExtras(canReviewFramesFor = { true })
                )
            }
        }
        fun openMenu(item: ObservatoryMediaItem) {
            compose.runOnIdle { items.value = listOf(item) }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("media-file-menu-${item.name}").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("media-file-menu-${item.name}").performClick()
        }

        val mp4 = ObservatoryMediaItem("mp4-id", "clip.mp4", "MP4")
        openMenu(mp4)
        compose.onNodeWithTag("media-open-${mp4.name}").assertExists()
        compose.onNodeWithTag("media-plate-solve-${mp4.name}").assertDoesNotExist()
        compose.onNodeWithTag("media-open-${mp4.name}").performClick()
        compose.runOnIdle { assertEquals(listOf(mp4.id), opened) }

        val ser = ObservatoryMediaItem("ser-id", "capture.ser", "SER")
        openMenu(ser)
        compose.onNodeWithTag("media-plate-solve-${ser.name}").assertDoesNotExist()
        compose.onNodeWithTag("media-stack-${ser.name}").assertExists()
        compose.onNodeWithTag("media-open-${ser.name}").performClick()

        val sequence = ObservatoryMediaItem(
            "fits-sequence-id",
            "sequence-run",
            "FITS",
            scope = "fits-sequence"
        )
        openMenu(sequence)
        compose.onNodeWithTag("media-open-${sequence.name}").assertExists()
        compose.onNodeWithTag("media-review-${sequence.name}").assertExists()
        compose.onNodeWithTag("media-stack-${sequence.name}").assertExists()
        listOf(
            "media-rename-${sequence.name}",
            "media-share-${sequence.name}",
            "media-edit-${sequence.name}",
            "media-download-${sequence.name}",
            "media-plate-solve-${sequence.name}"
        ).forEach { tag -> compose.onNodeWithTag(tag).assertDoesNotExist() }
        compose.onNodeWithTag("media-stack-${sequence.name}").performClick()
        compose.runOnIdle { assertEquals(listOf(sequence.id), stacked) }

        val fitsFile = ObservatoryMediaItem("fits-id", "light.fit", "FIT")
        openMenu(fitsFile)
        listOf(
            "media-rename-${fitsFile.name}",
            "media-share-${fitsFile.name}",
            "media-edit-${fitsFile.name}",
            "media-download-${fitsFile.name}",
            "media-plate-solve-${fitsFile.name}",
            "media-stack-${fitsFile.name}"
        ).forEach { tag -> compose.onNodeWithTag(tag).assertExists() }
        compose.onNodeWithTag("media-plate-solve-${fitsFile.name}").performClick()
        compose.runOnIdle { assertEquals(listOf(fitsFile.id), solved) }
    }

    @Test fun sharedMediaBatchArchiveKeepsFitsSequenceDirectoryEligible() {
        val shared = CopyOnWriteArrayList<List<ObservatoryMediaItem>>()
        val exported = CopyOnWriteArrayList<List<ObservatoryMediaItem>>()
        val trashed = CopyOnWriteArrayList<List<ObservatoryMediaItem>>()
        val libraryActions = object : ObservatoryMediaLibraryActions {
            override fun shareMany(items: List<ObservatoryMediaItem>) { shared.add(items) }
            override fun exportMany(items: List<ObservatoryMediaItem>) { exported.add(items) }
            override fun moveManyToTrash(items: List<ObservatoryMediaItem>) { trashed.add(items) }
        }
        val sequence = ObservatoryMediaItem(
            "fits-sequence-id",
            "sequence-run",
            "FITS",
            scope = "fits-sequence"
        )
        val jpg = ObservatoryMediaItem("jpg-id", "photo.jpg", "JPG")
        compose.setContent {
            MaterialTheme {
                ObservatoryMediaScreen(
                    state = ObservatorySessionUi(
                        phase = ObservatorySessionPhase.CONNECTED,
                        role = ObservatoryRole.HOST,
                        control = ObservatoryControlUi(role = ObservatoryRole.HOST, isController = true),
                        capabilities = ObservatoryCapabilities(filesRead = true, filesWrite = true),
                        media = ObservatoryMediaUi(
                            loaded = true,
                            category = ObservatoryMediaCategory.RECENT,
                            total = 2,
                            items = listOf(sequence, jpg),
                            canShare = true
                        )
                    ),
                    actions = ObservatoryActions(),
                    extras = ObservatoryMediaLibraryExtras(
                        canSelectMultiple = true,
                        canBatchShare = true,
                        canBatchExport = true,
                        canBatchTrash = true
                    ),
                    libraryActions = libraryActions
                )
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-item-${sequence.id}").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("media-item-${sequence.id}").performTouchInput { longClick() }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-batch-more").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("media-batch-more").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-batch-share").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("media-batch-share").performClick()
        compose.waitUntil(10_000) { shared.isNotEmpty() }
        compose.runOnIdle { assertEquals(listOf(sequence.id), shared.single().map { it.id }) }

        compose.onNodeWithTag("media-batch-more").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-batch-export").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("media-batch-export").performClick()
        compose.waitUntil(10_000) { exported.isNotEmpty() }
        compose.runOnIdle { assertEquals(listOf(sequence.id), exported.single().map { it.id }) }

        compose.onNodeWithTag("media-batch-trash").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-confirm-trash").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("media-confirm-trash").performClick()
        compose.waitUntil(10_000) { trashed.isNotEmpty() }
        compose.runOnIdle { assertEquals(listOf(sequence.id), trashed.single().map { it.id }) }
    }

    @Test fun sharedMediaDetailGatesSolveDirectoryActionsAndReadOnly() {
        val solved = mutableListOf<String>()
        val edits = mutableListOf<String>()
        val mediaActions = object : ObservatoryMediaActions {
            override fun plateSolve(item: ObservatoryMediaItem) { solved += item.id }
            override fun edit(item: ObservatoryMediaItem) { edits += item.id }
        }
        val current = mutableStateOf<ObservatoryMediaItem>(
            ObservatoryMediaItem("mp4-id", "clip.mp4", "MP4")
        )
        val controllable = mutableStateOf(true)
        val editable = mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                val activeController = controllable.value
                ObservatoryMediaDetailScreen(
                    state = ObservatorySessionUi(
                        phase = ObservatorySessionPhase.CONNECTED,
                        role = if (activeController) ObservatoryRole.HOST else ObservatoryRole.CONTROL,
                        control = ObservatoryControlUi(
                            role = if (activeController) ObservatoryRole.HOST else ObservatoryRole.CONTROL,
                            isController = activeController,
                            heldByOther = !activeController
                        ),
                        capabilities = ObservatoryCapabilities(
                            filesRead = true,
                            filesWrite = true,
                            imageEdit = true,
                            postStack = true,
                            plateSolve = true
                        ),
                        media = ObservatoryMediaUi(
                            loaded = true,
                            canShare = true,
                            canEdit = editable.value,
                            canDownload = true,
                            canPostStack = true,
                            postStackKinds = setOf("FIT", "FITS"),
                            canPlateSolve = true
                        )
                    ),
                    item = current.value,
                    actions = ObservatoryActions(media = mediaActions)
                )
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-detail-delete").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("media-detail-plate-solve").assertDoesNotExist()

        val jpg = ObservatoryMediaItem("jpg-id", "photo.jpg", "JPG")
        compose.runOnIdle { current.value = jpg }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-detail-plate-solve").fetchSemanticsNodes().isNotEmpty()
        }
        listOf(
            "media-detail-rename",
            "media-detail-share",
            "media-edit-toggle",
            "media-detail-download",
            "media-detail-plate-solve"
        ).forEach { tag -> compose.onNodeWithTag(tag).assertExists() }
        compose.onNodeWithTag("media-edit-toggle")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        compose.runOnIdle { assertEquals(listOf(jpg.id), edits) }
        compose.onNodeWithTag("media-detail-plate-solve")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose.runOnIdle { assertEquals(listOf(jpg.id), solved) }

        compose.runOnIdle { editable.value = false }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-edit-toggle").fetchSemanticsNodes().isEmpty()
        }
        listOf(
            "media-detail-rename",
            "media-detail-share",
            "media-detail-download",
            "media-detail-plate-solve"
        ).forEach { tag -> compose.onNodeWithTag(tag).assertExists() }
        compose.runOnIdle { editable.value = true }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-edit-toggle").fetchSemanticsNodes().isNotEmpty()
        }

        val sequence = ObservatoryMediaItem(
            "fits-sequence-id",
            "sequence-run",
            "FITS",
            scope = "fits-sequence"
        )
        compose.runOnIdle { current.value = sequence }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-detail-plate-solve").fetchSemanticsNodes().isEmpty()
        }
        listOf(
            "media-detail-rename",
            "media-detail-share",
            "media-edit-toggle",
            "media-detail-download",
            "media-detail-plate-solve"
        ).forEach { tag -> compose.onNodeWithTag(tag).assertDoesNotExist() }
        compose.onNodeWithTag("media-detail-delete").assertIsDisplayed()
        compose.onNodeWithTag("media-detail-post-stack").assertIsDisplayed()

        val fitsFile = ObservatoryMediaItem("fits-id", "light.fit", "FIT")
        compose.runOnIdle {
            current.value = fitsFile
            controllable.value = false
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-detail-delete").fetchSemanticsNodes().isEmpty()
        }
        listOf(
            "media-detail-rename",
            "media-detail-share",
            "media-edit-toggle",
            "media-detail-download",
            "media-detail-plate-solve",
            "media-detail-delete",
            "media-detail-post-stack"
        ).forEach { tag -> compose.onNodeWithTag(tag).assertDoesNotExist() }
    }

    @Test fun sharedMediaDetailAllowsLocalEditorWithoutRemoteEditCapability() {
        val edits = mutableListOf<ObservatoryMediaItem>()
        val jpg = ObservatoryMediaItem("local-jpg-id", "local-photo.jpg", "JPG")
        compose.setContent {
            MaterialTheme {
                ObservatoryMediaDetailScreen(
                    state = ObservatorySessionUi(
                        phase = ObservatorySessionPhase.CONNECTED,
                        role = ObservatoryRole.HOST,
                        control = ObservatoryControlUi(
                            role = ObservatoryRole.HOST,
                            isController = true
                        ),
                        capabilities = ObservatoryCapabilities(
                            filesRead = true,
                            filesWrite = true
                        ),
                        media = ObservatoryMediaUi(
                            loaded = true,
                            canShare = true,
                            canEdit = false,
                            canDownload = true
                        )
                    ),
                    item = jpg,
                    actions = ObservatoryActions(),
                    onLocalEdit = { edits += it }
                )
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-edit-toggle").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("media-edit-toggle")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        compose.runOnIdle { assertEquals(listOf(jpg), edits) }
    }
}
