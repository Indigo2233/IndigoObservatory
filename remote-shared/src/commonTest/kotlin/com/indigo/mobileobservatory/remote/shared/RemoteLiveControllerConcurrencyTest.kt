package com.indigo.mobileobservatory.remote.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteLiveControllerConcurrencyTest {
    private class PreviewHandle(val name: String)

    @Test
    fun delayedFrameFromOldSourceCannotOverwriteNewSelectionOrPreview() {
        val store = RemoteLiveStateStore<PreviewHandle>()
        val snapshot = snapshot(generation = 4L, mainSeq = 12L, stackSeq = 3L)
        assertTrue(store.applySnapshot(snapshot).selectedSource == RemoteLiveSource.MAIN)

        val delayedMain = assertNotNull(store.frameRequest(RemoteLiveSource.MAIN))

        store.selectSource(RemoteLiveSource.STACK)
        assertEquals(RemoteLiveSource.STACK, store.value.selectedSource)
        assertNull(store.value.preview)
        assertNull(store.value.previewBytes)
        assertNull(store.frameRequest(RemoteLiveSource.MAIN))

        val stackRequest = assertNotNull(store.frameRequest(RemoteLiveSource.STACK))
        val stackBytes = byteArrayOf(0x11, 0x22)
        val stackPreview = PreviewHandle("stack-preview")
        assertTrue(store.publishFrame(stackRequest, stackBytes, stackPreview))
        assertEquals(RemoteLiveSource.STACK, store.value.selectedSource)
        assertTrue(store.value.preview === stackPreview)
        assertTrue(store.value.previewBytes === stackBytes)

        val stalePreview = PreviewHandle("stale-main-preview")
        assertFalse(
            store.publishFrame(
                key = delayedMain,
                bytes = byteArrayOf(0x33, 0x44),
                preview = stalePreview,
            )
        )
        assertEquals(RemoteLiveSource.STACK, store.value.selectedSource)
        assertTrue(store.value.preview === stackPreview)
        assertTrue(store.value.previewBytes === stackBytes)
        assertTrue(store.value.previewFrameSeq == stackRequest.frameSeq)
    }

    @Test
    fun rapidSelectionReturnStillRejectsEarlierRequestForSameSource() {
        val store = RemoteLiveStateStore<PreviewHandle>()
        store.applySnapshot(snapshot(generation = 2L, mainSeq = 9L, stackSeq = 5L))
        val oldMain = assertNotNull(store.frameRequest(RemoteLiveSource.MAIN))
        val oldVersion = oldMain.selectionVersion

        store.selectSource(RemoteLiveSource.STACK)
        store.selectSource(RemoteLiveSource.MAIN)

        assertEquals(RemoteLiveSource.MAIN, store.value.selectedSource)
        assertTrue(store.value.selectionVersion > oldVersion)
        assertNull(store.value.preview)
        assertFalse(
            store.publishFrame(
                key = oldMain,
                bytes = byteArrayOf(0x01),
                preview = PreviewHandle("stale-preview"),
            )
        )
        assertNull(store.value.preview)
        assertNull(store.value.previewBytes)

        val currentMain = assertNotNull(store.frameRequest(RemoteLiveSource.MAIN))
        assertTrue(currentMain.selectionVersion > oldVersion)
        val freshBytes = byteArrayOf(0x02)
        val freshPreview = PreviewHandle("fresh-main-preview")
        assertTrue(
            store.publishFrame(
                key = currentMain,
                bytes = freshBytes,
                preview = freshPreview,
            )
        )
        assertEquals(RemoteLiveSource.MAIN, store.value.selectedSource)
        assertTrue(store.value.preview === freshPreview)
        assertTrue(store.value.previewBytes === freshBytes)
    }

    @Test
    fun revocationOrUnavailableClearRejectsLateFrameAndSnapshot() {
        listOf(RemoteLivePhase.ENDED, RemoteLivePhase.UNAVAILABLE).forEach { terminal ->
            val store = RemoteLiveStateStore<PreviewHandle>()
            val snapshot = snapshot(generation = 7L, mainSeq = 21L, stackSeq = 2L)
            store.applySnapshot(snapshot)
            val delayed = assertNotNull(store.frameRequest(RemoteLiveSource.MAIN))
            val loaded = byteArrayOf(0x55)
            val loadedPreview = PreviewHandle("loaded-preview")
            assertTrue(store.publishFrame(delayed, loaded, loadedPreview))
            assertTrue(store.value.preview === loadedPreview)

            store.clearTo(terminal)
            assertEquals(terminal, store.value.phase)
            assertNull(store.value.snapshot)
            assertNull(store.value.selectedSource)
            assertNull(store.value.preview)
            assertNull(store.value.previewBytes)
            assertNull(store.frameRequest(RemoteLiveSource.MAIN))

            val lateBytes = byteArrayOf(0x66)
            assertFalse(store.publishFrame(delayed, byteArrayOf(0x77), PreviewHandle("late-1")))
            assertFalse(store.publishFrame(delayed, lateBytes, PreviewHandle("late-2")))
            assertFalse(store.pauseFrame(delayed))
            assertEquals(terminal, store.value.phase)
            assertNull(store.value.snapshot)
            assertNull(store.value.selectedSource)
            assertNull(store.value.preview)
            assertNull(store.value.previewBytes)

            if (terminal == RemoteLivePhase.ENDED) {
                val afterRevocation = store.applySnapshot(snapshot)
                assertEquals(RemoteLivePhase.ENDED, afterRevocation.phase)
                assertNull(afterRevocation.snapshot)
                assertNull(afterRevocation.previewBytes)
            }
        }
    }

    @Test
    fun sameGenerationStateRefreshKeepsPreviewUntilSelectionChanges() {
        val store = RemoteLiveStateStore<PreviewHandle>()
        val snapshot = snapshot(generation = 3L, mainSeq = 8L, stackSeq = 1L)
        store.applySnapshot(snapshot)
        val request = assertNotNull(store.frameRequest(RemoteLiveSource.MAIN))
        val bytes = byteArrayOf(0x12, 0x34)
        val preview = PreviewHandle("kept-preview")
        assertTrue(store.publishFrame(request, bytes, preview))
        val versionAfterPreview = store.value.selectionVersion

        val refreshed = store.applySnapshot(snapshot)
        assertEquals(RemoteLiveSource.MAIN, refreshed.selectedSource)
        assertTrue(refreshed.preview === preview)
        assertTrue(refreshed.previewBytes === bytes)
        assertEquals(versionAfterPreview, refreshed.selectionVersion)

        val nextVersion = snapshot.copy(
            broadcast = snapshot.broadcast.copy(generation = 4L)
        )
        val ended = store.applySnapshot(nextVersion)
        assertEquals(RemoteLivePhase.ENDED, ended.phase)
        assertNull(ended.preview)
        assertNull(ended.previewBytes)
        assertNull(ended.selectedSource)
    }

    private fun snapshot(
        generation: Long,
        mainSeq: Long,
        stackSeq: Long,
    ): RemoteLiveSnapshot = assertNotNull(
        parseRemoteLiveState(
            """
            {
              "ok": true,
              "serverTimeMs": 1790000000000,
              "broadcast": {
                "generation": $generation,
                "status": "LIVE",
                "defaultSource": "main",
                "publicSources": ["main", "stack"],
                "title": "M42",
                "objectType": "Nebula",
                "distance": "1,350 ly",
                "description": "Plain text.",
                "frames": {
                  "main": {"frameSeq": $mainSeq, "capturedAtMs": 1000},
                  "stack": {"frameSeq": $stackSeq, "capturedAtMs": 2000}
                }
              },
              "showViewerCount": false,
              "showStackStats": false,
              "allowSavePreview": false
            }
            """.trimIndent()
        )
    )
}
