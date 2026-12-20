package com.indigo.mobileobservatory.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaParityPolicyTest {
    @Test
    fun hostFramePreviewCoversAllSupportedKindsRegardlessOfSize() {
        val huge = 12L * 1024L * 1024L * 1024L
        listOf("JPG", "JPEG", "PNG", "FIT", "FITS", "FTS", "SER", "PSER", "MP4", "WEBP").forEach { kind ->
            assertEquals(
                MediaPreviewAvailability.READY,
                previewAvailability(kind, huge, canPreviewFrames = true),
                kind
            )
        }
        assertEquals(
            MediaPreviewAvailability.UNSUPPORTED_KIND,
            previewAvailability("TXT", 10L, canPreviewFrames = true)
        )
    }

    @Test
    fun legacyPreviewKeepsSmallStillsAndSkipsLargeOrFramedFiles() {
        assertEquals(
            MediaPreviewAvailability.READY,
            previewAvailability("JPG", 2L * 1024L * 1024L, canPreviewFrames = false)
        )
        assertEquals(
            MediaPreviewAvailability.TOO_LARGE,
            previewAvailability("PNG", MEDIA_LEGACY_PREVIEW_MAX_BYTES + 1L, canPreviewFrames = false)
        )
        assertEquals(
            MediaPreviewAvailability.FRAME_PREVIEW_UNSUPPORTED,
            previewAvailability("SER", 1024L, canPreviewFrames = false)
        )
        assertEquals(
            MediaPreviewAvailability.FRAME_PREVIEW_UNSUPPORTED,
            previewAvailability("MP4", 1024L, canPreviewFrames = false)
        )
        assertEquals(
            MediaPreviewAvailability.FRAME_PREVIEW_UNSUPPORTED,
            previewAvailability("FITS", 1024L, canPreviewFrames = false)
        )
        assertEquals(
            MediaPreviewAvailability.FRAME_PREVIEW_UNSUPPORTED,
            previewAvailability("FTS", 1024L, canPreviewFrames = false)
        )
        assertEquals(
            MediaPreviewAvailability.UNSUPPORTED_KIND,
            previewAvailability("TXT", 10L, canPreviewFrames = false)
        )
    }

    @Test
    fun framePacingMatchesHostPreviews() {
        assertEquals(100L, playableFrameIntervalMs("MP4"))
        assertEquals(33L, playableFrameIntervalMs("SER"))
        assertEquals(33L, playableFrameIntervalMs("PSER"))
        assertEquals(0L, playableFrameIntervalMs("FITS"))
        assertEquals(0L, playableFrameIntervalMs("FTS"))
        assertEquals(0L, playableFrameIntervalMs("JPG"))
        assertTrue(frameRequestTimeoutMs("MP4") > playableFrameIntervalMs("MP4"))
        assertTrue(frameRequestTimeoutMs("SER") > playableFrameIntervalMs("SER"))
    }

    @Test
    fun playbackRestartsAtStartAndStopsAtLastFrame() {
        assertEquals(0, playbackStartFrame(0, 5))
        assertEquals(2, playbackStartFrame(2, 5))
        assertEquals(0, playbackStartFrame(4, 5))
        assertEquals(0, playbackStartFrame(2, 0))
        assertEquals(0, playbackStartFrame(-3, 5))
        assertEquals(0, playbackStartFrame(9, 5))
        assertEquals(3, nextPlaybackFrame(2, 5))
        assertNull(nextPlaybackFrame(4, 5))
        assertNull(nextPlaybackFrame(0, 1))
        assertNull(nextPlaybackFrame(0, 0))
        assertEquals(1, nextPlaybackFrame(-4, 5))
        assertEquals(0, stepMediaFrame(1, 5, -20))
        assertEquals(4, stepMediaFrame(3, 5, 20))
        assertEquals(0, stepMediaFrame(2, 1, 1))
        assertEquals(0, stepMediaFrame(2, 1, -1))
        assertEquals(0, stepMediaFrame(2, 0, 1))
        assertEquals(0, stepMediaFrame(2, 0, -1))
        assertEquals(0, stepMediaFrame(-5, 5, 1))
        assertEquals(4, stepMediaFrame(99, 5, -1))
        assertTrue(canPlayMediaFrames("SER", 3, canPreviewFrames = true))
        assertFalse(canPlayMediaFrames("SER", 1, canPreviewFrames = true))
        assertFalse(canPlayMediaFrames("SER", 0, canPreviewFrames = true))
        assertFalse(canPlayMediaFrames("SER", 3, canPreviewFrames = false))
        assertFalse(canPlayMediaFrames("MP4", 20, canPreviewFrames = false))
        assertFalse(canPlayMediaFrames("TXT", 20, canPreviewFrames = true))
    }

    @Test
    fun errorClassificationDrivesShortTimeoutAndPermissionNotices() {
        assertEquals(MediaProblem.NONE, classifyMediaError(null))
        assertEquals(MediaProblem.NONE, classifyMediaError("  "))
        assertEquals(MediaProblem.TIMEOUT, classifyMediaError("Request timeout after 8000 ms"))
        assertEquals(MediaProblem.TIMEOUT, classifyMediaError("读取超时"))
        assertEquals(MediaProblem.PERMISSION, classifyMediaError("HTTP 403 forbidden"))
        assertEquals(MediaProblem.PERMISSION, classifyMediaError("当前没有控制权"))
        assertEquals(MediaProblem.TOO_LARGE, classifyMediaError("File exceeds limit"))
        assertEquals(MediaProblem.GENERAL, classifyMediaError("decode failed"))
    }

    @Test
    fun onlyStillImagesAndFitsUseNativeClientEditing() {
        assertTrue(mediaKindSupportsClientEdit("JPG"))
        assertTrue(mediaKindSupportsClientEdit("fits"))
        // Host preview reads FTS; the local Android FITS codec accepts FIT/FITS only.
        assertFalse(mediaKindSupportsClientEdit("FTS"))
        assertFalse(mediaKindSupportsClientEdit("mp4"))
        assertFalse(mediaKindSupportsClientEdit("SER"))
        assertEquals(MediaViewKind.MP4, mediaViewKind("mp4"))
        assertEquals(MediaViewKind.SER, mediaViewKind(" pser "))
        assertEquals(MediaViewKind.FITS, mediaViewKind("fts"))
    }
}
