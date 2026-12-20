package com.indigo.mobileobservatory.ui

import com.indigo.mobileobservatory.ui.screens.MediaPreviewAvailability
import com.indigo.mobileobservatory.ui.screens.mediaKindSupportsClientEdit
import com.indigo.mobileobservatory.ui.screens.previewAvailability
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaParityWiringTest {
    @Test
    fun parityResourcesExposeTheSameKeysInEnglishAndChinese() {
        val english = stringsFrom("remote-shared/src/commonMain/composeResources/values/media_parity.xml")
        val chinese = stringsFrom("remote-shared/src/commonMain/composeResources/values-zh/media_parity.xml")
        assertEquals(english.keys, chinese.keys)
        assertTrue(english.isNotEmpty())
        listOf(
            "media_parity_play",
            "media_parity_pause",
            "media_parity_prev_frame",
            "media_parity_next_frame",
            "media_parity_rewind",
            "media_parity_forward",
            "media_parity_frame_counter",
            "media_parity_preview_timeout",
            "media_parity_preview_too_large",
            "media_parity_frame_preview_unavailable",
            "media_parity_edit_unavailable"
        ).forEach { key ->
            assertTrue("missing $key", english.getValue(key).isNotBlank())
            assertTrue("missing zh $key", chinese.getValue(key).isNotBlank())
            assertFalse("$key contains replacement character", chinese.getValue(key).contains('\uFFFD'))
        }
    }

    @Test
    fun sharedDetailScreenDrivesPlaybackThroughHostPreviewFrames() {
        val detail = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaDetailScreen.kt"
        )
        val player = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryMediaPlayer.kt"
        )
        assertTrue(detail.contains("actions.media.previewFrame(item, target)"))
        assertTrue(detail.contains("actions.media.preview(item)"))
        assertTrue(detail.contains("media.canPreviewFrames"))
        assertTrue(detail.contains("preview?.frameCount"))
        assertTrue(detail.contains("preview?.frameIndex"))
        assertTrue(detail.contains("ObservatoryMediaPlayer("))
        assertTrue(detail.contains("previewAvailability(item.kind, item.sizeBytes, media.canPreviewFrames)"))
        assertTrue(detail.contains("media_parity_edit_unavailable"))
        assertTrue(detail.contains("onLocalEdit"))
        assertTrue(detail.contains("MediaProblem.TIMEOUT"))
        assertTrue(player.contains("Slider("))
        assertTrue(player.contains("media_parity_frame_counter"))
        assertTrue(player.contains("media-player-play"))
        assertTrue(player.contains("media-player-slider"))

        val compactPlayer = player.replace(Regex("\\s+"), " ")
        assertTrue(compactPlayer.contains("val currentOnTogglePlay by rememberUpdatedState(onTogglePlay)"))
        assertTrue(compactPlayer.contains("val currentOnSeek by rememberUpdatedState(onSeek)"))
        assertTrue(compactPlayer.contains("val currentOnStep by rememberUpdatedState(onStep)"))
        assertTrue(compactPlayer.contains("onValueChangeFinished = { dragging = false currentOnSeek("))
        assertTrue(compactPlayer.contains("val currentOnClick by rememberUpdatedState(onClick)"))
    }

    @Test
    fun nativePlayerReusesSharedPlayerAndHidesLocalMutationForDetachedCopies() {
        val player = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/PlayerScreen.kt"
        )
        val workspace = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidMediaWorkspace.kt"
        )
        assertTrue(player.contains("import com.indigo.mobileobservatory.ui.components.ObservatoryMediaPlayer"))
        assertTrue(player.contains("ObservatoryMediaPlayer("))
        assertTrue(player.contains("detached: Boolean = false"))
        assertTrue(player.contains("openMp4(context, fileInfo.file)"))
        assertTrue(player.contains("if (!editing && !detached)"))
        assertTrue(player.contains("if (!detached) {"))
        // Existing native rename lease checks stay intact for local files.
        assertTrue(player.contains("enabled = fileInfo.file.isFile && !exporting"))
        assertTrue(workspace.contains("ObservatoryMediaScreen("))
    }

    @Test
    fun remoteEditorAdapterCachesOneCopyAndReleasesIt() {
        val adapter = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/RemoteMediaEditor.kt"
        )
        assertTrue(adapter.contains("fun RemoteMediaEditor("))
        assertTrue(adapter.contains("viewModel: CameraViewModel"))
        assertTrue(adapter.contains("controller: RemoteWorkspaceController"))
        assertTrue(adapter.contains("item: ObservatoryMediaItem"))
        assertTrue(adapter.contains("onBack: () -> Unit"))
        assertTrue(adapter.contains("cacheRemoteFile(item, directory)"))
        assertTrue(adapter.contains("detached = true"))
        assertTrue(adapter.contains("directory.deleteRecursively()"))
        assertTrue(adapter.contains("remoteState.canControl"))
        assertTrue(adapter.contains("media-share/remote-edit/"))
    }

    @Test
    fun editEntryPointsRejectUnsupportedKindsBeforeCreatingAnEditableCopy() {
        val list = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaScreen.kt"
        ).replace(Regex("\\s+"), " ")
        assertTrue(
            list.contains(
                "canEdit = state.canControl && media.canEdit && mediaKindSupportsClientEdit(item.kind)"
            )
        )
        assertTrue(list.contains("if (canEdit && mediaKindSupportsClientEdit(item.kind))"))
        assertTrue(list.contains("if (mediaKindSupportsClientEdit(item.kind)) onEdit()"))

        val detail = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaDetailScreen.kt"
        ).replace(Regex("\\s+"), " ")
        assertTrue(
            detail.contains(
                "val editAvailable = canControl && mediaKindSupportsClientEdit(item.kind) &&"
            )
        )

        val adapter = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/RemoteMediaEditor.kt"
        ).replace(Regex("\\s+"), " ")
        val guardIndex = adapter.indexOf("if (!mediaKindSupportsClientEdit(item.kind))")
        val unsupportedIndex = adapter.indexOf("RemoteMediaEditorUnsupported(item, onBack)")
        val downloadIndex = adapter.indexOf("RemoteMediaEditorDownload(viewModel, controller, item, onBack)")
        val cacheIndex = adapter.indexOf("cacheRemoteFile(item, directory)")
        assertTrue(guardIndex >= 0)
        assertTrue(unsupportedIndex > guardIndex)
        assertTrue(downloadIndex > unsupportedIndex)
        assertTrue(cacheIndex > downloadIndex)
        assertEquals(1, Regex("cacheRemoteFile\\(").findAll(adapter).count())
    }

    @Test
    fun policyIsAvailableToTheAndroidModule() {
        assertEquals(
            MediaPreviewAvailability.READY,
            previewAvailability("MP4", 4L * 1024L * 1024L * 1024L, canPreviewFrames = true)
        )
        assertEquals(
            MediaPreviewAvailability.READY,
            previewAvailability("FTS", 4L * 1024L * 1024L * 1024L, canPreviewFrames = true)
        )
        listOf("JPG", "JPEG", "PNG", "FIT", "FITS", " fit ").forEach { kind ->
            assertTrue("$kind should support client editing", mediaKindSupportsClientEdit(kind))
        }
        listOf("FTS", "SER", "PSER", "MP4", "WEBP", "TXT", "").forEach { kind ->
            assertFalse("$kind must not support client editing", mediaKindSupportsClientEdit(kind))
        }
    }

    private fun stringsFrom(relative: String): Map<String, String> {
        val file = resolve(relative)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        return buildMap {
            repeat(nodes.length) { index ->
                val node = nodes.item(index)
                put(node.attributes.getNamedItem("name").nodeValue, node.textContent)
            }
        }
    }

    private fun read(relative: String): String = resolve(relative).readText()

    private fun resolve(relative: String): File {
        val candidates = listOf(File(relative), File("../$relative"), File("app/$relative"))
        val file = candidates.firstOrNull { it.isFile }
        assertTrue("missing $relative", file != null)
        return file!!
    }
}
