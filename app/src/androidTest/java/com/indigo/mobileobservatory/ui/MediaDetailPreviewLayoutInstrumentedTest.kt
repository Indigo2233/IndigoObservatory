package com.indigo.mobileobservatory.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaTransferUi
import com.indigo.mobileobservatory.ui.screens.MediaProblem
import com.indigo.mobileobservatory.ui.screens.MediaPreviewAvailability
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaDetailActions
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaDetailScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaDetailUi
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaEditUi
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaFitsHeaderUi
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaMetadataUi
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaDetailPreviewLayoutInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun previewFillsAvailableHeightAndEditPanelStaysBounded() {
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        val editing = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                ObservatoryMediaDetailScreen(
                    ui = ObservatoryMediaDetailUi(
                        item = ObservatoryMediaItem("image-id", "photo.png", "PNG"),
                        availability = MediaPreviewAvailability.READY,
                        image = bitmap.asImageBitmap(),
                        imageDescription = "photo.png",
                        metadata = ObservatoryMediaMetadataUi(summary = "64×48 8bit RGB"),
                        edit = ObservatoryMediaEditUi(
                            inlineCapable = true,
                            inlineAvailable = true,
                            active = editing.value
                        ),
                        canEnterEdit = true,
                        canDelete = true
                    ),
                    actions = object : ObservatoryMediaDetailActions {
                        override fun onBack() {}
                        override fun onEditActiveChange(active: Boolean) {
                            editing.value = active
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        compose.waitForIdle()
        val pageHeight = compose.onRoot().fetchSemanticsNode().size.height.toFloat()
        val density = InstrumentationRegistry.getInstrumentation().targetContext
            .resources.displayMetrics.density
        val previewHeight = compose.onNodeWithTag("media-preview-player")
            .fetchSemanticsNode().boundsInRoot.height
        assertTrue(
            "preview height $previewHeight must fill the page height $pageHeight",
            previewHeight >= pageHeight * 0.45f
        )

        compose.runOnIdle { editing.value = true }
        compose.waitForIdle()
        val editPanel = compose.onNodeWithTag("media-detail-edit-panel")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val editingPreviewHeight = compose.onNodeWithTag("media-preview-player")
            .fetchSemanticsNode().boundsInRoot.height
        assertTrue(
            "preview height $editingPreviewHeight must stay at least 200dp while editing",
            editingPreviewHeight >= 200f * density - 4f
        )
        assertTrue(
            "edit panel height ${editPanel.boundsInRoot.height} must stay within 340dp",
            editPanel.boundsInRoot.height <= 340f * density + 4f
        )
    }

    @Test fun shortViewportKeepsPreviewVisibleWhileEditing() {
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ObservatoryMediaDetailScreen(
                        ui = ObservatoryMediaDetailUi(
                            item = ObservatoryMediaItem("short-image-id", "photo.png", "PNG"),
                            availability = MediaPreviewAvailability.READY,
                            image = bitmap.asImageBitmap(),
                            imageDescription = "photo.png",
                            metadata = ObservatoryMediaMetadataUi(summary = "64×48 8bit RGB"),
                            edit = ObservatoryMediaEditUi(
                                inlineCapable = true,
                                inlineAvailable = true,
                                active = true
                            ),
                            canEnterEdit = true,
                            canDelete = true
                        ),
                        actions = object : ObservatoryMediaDetailActions {
                            override fun onBack() {}
                        },
                        modifier = Modifier.requiredSize(400.dp, 300.dp)
                    )
                }
            }
        }
        compose.waitForIdle()
        val preview = compose.onNodeWithTag("media-preview-player")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "short viewport must keep the preview at least 200dp tall, got ${preview.height}",
            preview.height.value >= 198f
        )
        compose.onNodeWithTag("media-detail-edit-panel")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test fun landscapeKeepsPreviewFullHeightBesideControls() {
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        val editing = mutableStateOf(false)
        val viewportWidth = 776.dp
        val viewportHeight = 320.dp
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    ObservatoryMediaDetailScreen(
                        ui = ObservatoryMediaDetailUi(
                            item = ObservatoryMediaItem("landscape-image-id", "landscape.png", "PNG"),
                            availability = MediaPreviewAvailability.READY,
                            image = bitmap.asImageBitmap(),
                            imageDescription = "landscape.png",
                            metadata = ObservatoryMediaMetadataUi(
                                summary = "64×48 8bit RGB",
                                details = "Landscape frame",
                                fitsHeader = ObservatoryMediaFitsHeaderUi(headerText = "SIMPLE = T")
                            ),
                            edit = ObservatoryMediaEditUi(
                                inlineCapable = true,
                                inlineAvailable = true,
                                active = editing.value
                            ),
                            canEnterEdit = true,
                            canPlateSolve = true,
                            canShare = true,
                            canRename = true,
                            canDelete = true
                        ),
                        actions = object : ObservatoryMediaDetailActions {
                            override fun onBack() {}
                            override fun onEditActiveChange(active: Boolean) {
                                editing.value = active
                            }
                        },
                        modifier = Modifier.requiredSize(viewportWidth, viewportHeight)
                    )
                }
            }
        }
        compose.waitForIdle()
        val preview = compose.onNodeWithTag("media-preview-player").getUnclippedBoundsInRoot()
        val panel = compose.onNodeWithTag("media-detail-control-panel").getUnclippedBoundsInRoot()
        assertTrue(
            "landscape preview height ${preview.height} must fill the page height $viewportHeight",
            preview.height >= viewportHeight - 1.dp
        )
        assertTrue(
            "landscape preview width ${preview.width} must stay wider than the control panel ${panel.width}",
            preview.width > panel.width && preview.width >= viewportWidth * 0.55f
        )
        assertTrue(
            "control panel must sit beside the preview: previewEnd=${preview.right}, panelStart=${panel.left}",
            panel.left >= preview.right
        )
        listOf(
            "media-edit-toggle",
            "media-detail-plate-solve",
            "media-fits-header-button",
            "media-detail-share",
            "media-detail-rename",
            "media-detail-delete"
        ).forEach { tag ->
            compose.onNodeWithTag(tag).assertExists()
        }

        compose.onNodeWithTag("media-edit-toggle").performClick()
        compose.waitForIdle()
        assertTrue("edit toggle must enter landscape editing", editing.value)
        val editingPreview = compose.onNodeWithTag("media-preview-player").getUnclippedBoundsInRoot()
        assertTrue(
            "landscape editing must keep preview height ${preview.height}, got ${editingPreview.height}",
            editingPreview.height >= preview.height - 1.dp
        )
        val editPanel = compose.onNodeWithTag("media-detail-edit-panel").getUnclippedBoundsInRoot()
        assertTrue(
            "landscape edit panel must stay inside the control panel",
            editPanel.left >= panel.left - 1.dp && editPanel.right <= panel.right + 1.dp
        )
    }

    @Test fun layoutSwitchKeepsPreviewVisible() {
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        val landscape = mutableStateOf(false)
        val slot: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier.testTag("media-detail-preview-slot"))
        }
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    ObservatoryMediaDetailScreen(
                        ui = ObservatoryMediaDetailUi(
                            item = ObservatoryMediaItem("rotation-image-id", "rotation.png", "PNG"),
                            availability = MediaPreviewAvailability.READY,
                            image = bitmap.asImageBitmap(),
                            imageDescription = "rotation.png"
                        ),
                        actions = object : ObservatoryMediaDetailActions {
                            override fun onBack() {}
                        },
                        modifier = if (landscape.value) {
                            Modifier.requiredSize(776.dp, 320.dp)
                        } else {
                            Modifier.requiredSize(400.dp, 520.dp)
                        },
                        imageContentSlot = slot
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("media-preview-player").assertIsDisplayed()
        compose.onNodeWithTag("media-detail-preview-slot").assertIsDisplayed()
        compose.runOnIdle { landscape.value = true }
        compose.waitForIdle()
        compose.onNodeWithTag("media-detail-landscape").assertExists()
        compose.onNodeWithTag("media-preview-player").assertIsDisplayed()
        compose.onNodeWithTag("media-detail-preview-slot").assertIsDisplayed()
        compose.runOnIdle { landscape.value = false }
        compose.waitForIdle()
        compose.onNodeWithTag("media-detail-landscape").assertDoesNotExist()
        compose.onNodeWithTag("media-preview-player").assertIsDisplayed()
        compose.onNodeWithTag("media-detail-preview-slot").assertIsDisplayed()
    }

    @Test fun largeLandscapeBoundsEditPanelAndKeepsPreviewFullHeight() {
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        val editing = mutableStateOf(false)
        val viewportWidth = 900.dp
        val viewportHeight = 600.dp
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    ObservatoryMediaDetailScreen(
                        ui = ObservatoryMediaDetailUi(
                            item = ObservatoryMediaItem("large-landscape-id", "large.png", "PNG"),
                            availability = MediaPreviewAvailability.READY,
                            image = bitmap.asImageBitmap(),
                            imageDescription = "large.png",
                            edit = ObservatoryMediaEditUi(
                                inlineCapable = true,
                                inlineAvailable = true,
                                active = editing.value
                            ),
                            canEnterEdit = true,
                            canPlateSolve = true,
                            canShare = true,
                            canRename = true,
                            canDelete = true
                        ),
                        actions = object : ObservatoryMediaDetailActions {
                            override fun onBack() {}
                            override fun onEditActiveChange(active: Boolean) {
                                editing.value = active
                            }
                        },
                        modifier = Modifier.requiredSize(viewportWidth, viewportHeight)
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("media-detail-landscape").assertExists()
        val preview = compose.onNodeWithTag("media-preview-player").getUnclippedBoundsInRoot()
        assertTrue(
            "large landscape preview height ${preview.height} must fill $viewportHeight",
            preview.height >= viewportHeight - 1.dp
        )
        compose.onNodeWithTag("media-edit-toggle").performClick()
        compose.waitForIdle()
        assertTrue("edit toggle must enter large landscape editing", editing.value)
        val editPanel = compose.onNodeWithTag("media-detail-edit-panel").getUnclippedBoundsInRoot()
        assertTrue(
            "large landscape edit panel height ${editPanel.height} must stay within 340dp",
            editPanel.height <= 341.dp
        )
        val editingPreview = compose.onNodeWithTag("media-preview-player").getUnclippedBoundsInRoot()
        assertTrue(
            "large landscape editing must keep preview height ${editingPreview.height}",
            editingPreview.height >= viewportHeight - 1.dp
        )
    }

    @Test fun shortLandscapePanelScrollsActionsAndEditingControlsIntoView() {
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        val editing = mutableStateOf(false)
        val viewportWidth = 600.dp
        val viewportHeight = 220.dp
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    ObservatoryMediaDetailScreen(
                        ui = ObservatoryMediaDetailUi(
                            item = ObservatoryMediaItem("short-landscape-id", "short.png", "PNG"),
                            availability = MediaPreviewAvailability.READY,
                            image = bitmap.asImageBitmap(),
                            imageDescription = "short.png",
                            transfer = ObservatoryMediaTransferUi(
                                itemId = "short-landscape-id",
                                name = "short.png",
                                doneBytes = 512,
                                totalBytes = 1024
                            ),
                            previewError = "Preview failed",
                            previewProblem = MediaProblem.GENERAL,
                            edit = ObservatoryMediaEditUi(
                                inlineCapable = true,
                                inlineAvailable = true,
                                active = editing.value
                            ),
                            canEnterEdit = true,
                            canPlateSolve = true,
                            canShare = true,
                            canRename = true,
                            canDelete = true
                        ),
                        actions = object : ObservatoryMediaDetailActions {
                            override fun onBack() {}
                            override fun onEditActiveChange(active: Boolean) {
                                editing.value = active
                            }
                        },
                        modifier = Modifier.requiredSize(viewportWidth, viewportHeight)
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("media-detail-landscape").assertExists()
        val preview = compose.onNodeWithTag("media-preview-player").getUnclippedBoundsInRoot()
        assertTrue(
            "short landscape preview height ${preview.height} must fill $viewportHeight",
            preview.height >= viewportHeight - 1.dp
        )
        compose.onNodeWithTag("media-detail-plate-solve")
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithTag("media-edit-toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose.waitForIdle()
        assertTrue("edit toggle must enter short landscape editing", editing.value)
        compose.onNodeWithTag("media-detail-edit-panel")
            .performScrollTo()
            .assertIsDisplayed()
        val editingPreview = compose.onNodeWithTag("media-preview-player").getUnclippedBoundsInRoot()
        assertTrue(
            "short landscape editing must keep preview height ${editingPreview.height}",
            editingPreview.height >= viewportHeight - 1.dp
        )
    }
}
