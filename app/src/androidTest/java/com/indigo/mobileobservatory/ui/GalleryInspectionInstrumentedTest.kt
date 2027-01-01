package com.indigo.mobileobservatory.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.media.MediaImageEditSettings
import com.indigo.mobileobservatory.media.MediaImageEditing
import com.indigo.mobileobservatory.media.MediaImageExportFormat
import com.indigo.mobileobservatory.quality.LocalStarWorkspace
import com.indigo.mobileobservatory.quality.StarTransport
import com.indigo.mobileobservatory.quality.StarWorkspace
import com.indigo.mobileobservatory.quality.StarWorkspaceLayer
import com.indigo.mobileobservatory.quality.matchesInspectionOriginal
import com.indigo.mobileobservatory.quality.openSavedInspection
import com.indigo.mobileobservatory.stacking.LinearImage
import com.indigo.mobileobservatory.stacking.StackFitsWriter
import com.indigo.mobileobservatory.ui.screens.PlayerScreen
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GalleryInspectionInstrumentedTest {
    @get:Rule val tmp = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
    @get:Rule val compose = createComposeRule()
    private val recordings get() = tmp.root.resolve("recordings")
    private val captures get() = tmp.root.resolve("captures")
    private val pin = AtomicReference<Map<String, String>?>(null)

    // Exercise playback and edit restoration with real FITS files. Stop at the inspector handoff,
    // so this also verifies a failed inspection leaves the original view and files intact.
    private val inspector = StarWorkspace(object : StarTransport {
        override suspend fun record(parameters: Map<String, String>): String {
            if (parameters["action"] == "pin") pin.set(parameters)
            return """{"error":"unavailable"}"""
        }
        override suspend fun image(parameters: Map<String, String>): ImageBitmap? = null
        override fun close(key: String) = Unit
    }) {}

    private fun writeFits(file: File): File {
        requireNotNull(file.parentFile).mkdirs()
        StackFitsWriter.write(file, LinearImage(64, 48, 1, FloatArray(64 * 48) { (it % 64) / 64f }))
        return file
    }

    private fun play(file: File, edit: Boolean = false, detached: Boolean = false) {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalStarWorkspace provides inspector) {
                    Box {
                        PlayerScreen(recordings, captures, initialFile = file, onBack = {},
                            startInEdit = edit, detached = detached)
                        StarWorkspaceLayer(inspector)
                    }
                }
            }
        }
    }

    private fun waitForFilename(name: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitForEditor() {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("media-detail-edit-panel").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun inspectAndReturn(): Map<String, String> {
        val action = hasTestTag("media-inspect-stars") and isEnabled()
        compose.waitUntil(15_000) { compose.onAllNodes(action).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(action).pressQualityControl()
        compose.waitUntil(15_000) { pin.get() != null }
        compose.onNodeWithTag("star-back").pressQualityControl()
        return requireNotNull(pin.get())
    }

    @Test fun directRecordingInspectsTheVisibleMemberAndReturnsToIt() {
        val dir = recordings.resolve("FITS/run")
        val second = writeFits(dir.resolve("B.FITS"))
        val first = writeFits(dir.resolve("a.fit"))
        val before = second.readBytes()
        play(dir)
        waitForFilename(first.name)
        compose.onNodeWithTag("media-recording-next").performClick()
        waitForFilename(second.name)
        compose.onNodeWithTag("media-recording-menu").performClick()
        val request = inspectAndReturn()
        assertEquals(dir.absolutePath, request["id"])
        assertEquals("1", request["member"])
        assertEquals(second.name, request["expectedName"])
        requireNotNull(openSavedInspection(dir, request, remote = false) { true }).use {
            assertEquals(second, it.file)
            assertEquals(2, it.count)
            assertTrue(it.matches())
        }
        waitForFilename(second.name)
        assertArrayEquals(before, second.readBytes())
        assertEquals(setOf(first.name, second.name), dir.list().orEmpty().toSet())
    }

    @Test fun restoredExportInspectsTheEditorsOriginalWithoutSavingEdits() {
        val raw = writeFits(captures.resolve("FITS/source.fit"))
        val export = MediaImageEditing.export(MediaImageEditing.prepare(raw), captures,
            MediaImageExportFormat.PNG, MediaImageEditSettings(redGain = 1.2f))
        val rawBytes = raw.readBytes()
        val exportBytes = export.readBytes()
        play(export, edit = true)
        waitForEditor()
        val request = inspectAndReturn()
        assertEquals(raw.absolutePath, request["id"])
        assertEquals(raw.name, request["expectedName"])
        assertTrue(matchesInspectionOriginal(raw, request, remote = false))
        waitForEditor()
        assertArrayEquals(rawBytes, raw.readBytes())
        assertArrayEquals(exportBytes, export.readBytes())
    }

    @Test fun detachedCopyWithoutHostIdentityNeverOffersALocalInspection() {
        play(writeFits(tmp.root.resolve("private.fit")), edit = true, detached = true)
        waitForEditor()
        compose.onNodeWithTag("media-inspect-stars").assertDoesNotExist()
    }
}
