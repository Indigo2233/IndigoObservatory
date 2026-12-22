package com.indigo.mobileobservatory.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.screens.MediaPreviewAvailability
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaDetailActions
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaDetailScreen
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaDetailUi
import com.indigo.mobileobservatory.ui.screens.ObservatoryMediaEditUi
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
                        modifier = Modifier.fillMaxWidth().height(380.dp)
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
}
