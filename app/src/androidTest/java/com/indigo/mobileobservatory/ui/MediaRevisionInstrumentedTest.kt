package com.indigo.mobileobservatory.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.recording.VideoFileInfo
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.screens.AndroidMediaLibraryHost
import com.indigo.mobileobservatory.ui.screens.LocalMediaDetailHost
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaRevisionInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

    private fun write(file: File, brightLeft: Boolean) {
        val pixels = ByteArray(192 * 192) { if ((it % 192 < 96) == brightLeft) 200.toByte() else 10 }
        FITSWriter().write(file, FrameData(pixels, 192, 192, PixelFormat.MONO8, 1, 1), 1f, 100f, imageType = "LIGHT")
        assertTrue(file.setLastModified(1_700_000_000_000L))
    }

    private fun expectImage(surface: SemanticsMatcher, brightLeft: Boolean) {
        compose.waitUntil(15_000L) {
            if (compose.onAllNodes(surface).fetchSemanticsNodes().size != 1) return@waitUntil false
            val pixels = compose.onNode(surface).captureToImage().toPixelMap()
            val offset = minOf(pixels.width, pixels.height) / 4
            val left = pixels[pixels.width / 2 - offset, pixels.height / 2].red
            val right = pixels[pixels.width / 2 + offset, pixels.height / 2].red
            if (brightLeft) left - right > 0.15f else right - left > 0.15f
        }
    }

    @Test fun unchangedListingRefreshesHotGridAndReopenedDetail() {
        val captures = folder.newFolder("captures")
        val file = folder.newFolder("captures", "FITS").resolve("field.fits")
        write(file, true)
        val size = file.length()
        val refresh = mutableIntStateOf(0)
        val opened = mutableStateOf<VideoFileInfo?>(null)
        compose.setContent {
            MaterialTheme {
                val info = opened.value
                if (info == null) {
                    AndroidMediaLibraryHost(null, captures, ObservatoryMediaCategory.RECENT, {},
                        { item, _ -> opened.value = item }, externalRefreshKey = refresh.intValue)
                } else {
                    LocalMediaDetailHost(info, captures, null, null, { opened.value = null }, false, false)
                }
            }
        }
        val cell = hasTestTag("media-grid-item-${file.absolutePath}")
        // Local stills use MediaImageInspection's native canvas in the shared detail slot.
        val detail = hasContentDescription(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.image_desc))
        fun enterGrid() {
            compose.waitUntil(10_000L) {
                compose.onAllNodesWithTag("media-view-mode-toggle").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("media-view-mode-toggle").performClick()
        }
        enterGrid()
        expectImage(cell, true)
        val replacement = folder.newFile("replacement.fits")
        write(replacement, false)
        Files.move(replacement.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        assertEquals(size, file.length())
        compose.runOnIdle { refresh.intValue++ }
        expectImage(cell, false)
        write(file, true)
        assertEquals(size, file.length())
        compose.runOnIdle { refresh.intValue++ }
        expectImage(cell, true)
        compose.onNode(cell).performClick()
        expectImage(detail, true)
        compose.runOnIdle { opened.value = null }
        enterGrid()
        expectImage(cell, true)
        write(file, false)
        compose.runOnIdle { refresh.intValue++ }
        expectImage(cell, false)
        compose.onNode(cell).performClick()
        expectImage(detail, false)
        compose.runOnIdle { opened.value = null }
        enterGrid()
        expectImage(cell, false)
        write(replacement, true)
        Files.move(replacement.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        assertEquals(size, file.length())
        compose.runOnIdle { refresh.intValue++ }
        expectImage(cell, true)
        compose.onNode(cell).performClick()
        expectImage(detail, true)
    }
}
