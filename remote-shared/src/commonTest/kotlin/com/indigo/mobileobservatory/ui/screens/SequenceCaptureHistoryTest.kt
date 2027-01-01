package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.sequence.SessionFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SequenceCaptureHistoryTest {
    private val valid = SessionFrame(
        "same.fits", "L", 30.0, 2.0, 10, instructionId = "loop",
        frameId = "frame", measurement = "valid", measurementVersion = 1, filterKnown = true, trendGroup = "train"
    )

    private class Source(
        override val total: Int = 1,
        override val runId: String = "one"
    ) : SequenceCaptureHistorySource {
        override val revision = 1L
        override suspend fun page(endExclusive: Int): List<SessionFrame> = error("unexpected read")
        override suspend fun preview(frameId: String): Nothing = error("unexpected preview")
    }

    @Test
    fun accessIsIndependentOfEditLockAndDoesNotReadFrames() {
        val source = Source()
        val locked = SequenceWorkspaceUi(locked = true, applying = true, history = source)
        for (phase in listOf("running", "paused", "completed", "stopped", "failed", "interrupted")) {
            val state = locked.copy(phase = phase)
            assertSame(source, state.visibleCaptureHistory())
            assertFalse(state.actionGuard().editableFor(state))
            assertNull(state.copy(canControl = false).visibleCaptureHistory())
            assertNull(state.copy(history = Source(total = 0)).visibleCaptureHistory())
            assertNull(state.copy(history = Source(runId = "")).visibleCaptureHistory())
            // A legacy adapter may have local frames, but no authorized source for the active host.
            assertNull(state.copy(history = null, frames = listOf(valid)).visibleCaptureHistory())
        }
        assertNull(locked.copy(phase = "idle").visibleCaptureHistory())
    }

    @Test
    fun windowUsesAbsoluteOffsetsAndChecksIdentityBeforeAllowingPreview() {
        val frames = List(96) { valid.copy(frameId = "id-${it + 105}") }
        val window = assertNotNull(captureHistoryWindow(201, frames, 3L))
        assertEquals(105, window.start)
        assertTrue(window.covers(201))
        assertTrue(window.covers(117))
        assertFalse(window.covers(116))
        assertFalse(window.covers(202))
        for (index in 105..200) {
            val pageEnd = window.pageEndFor(index)
            assertTrue(window.covers(pageEnd))
            assertTrue(index in pageEnd - 12 until pageEnd)
            assertEquals("id-$index", window.frames[index - window.start].frameId)
        }
        assertNotNull(captureHistoryWindow(1, listOf(valid), 1L))
        assertNull(captureHistoryWindow(0, emptyList(), 1L))
        assertNull(captureHistoryWindow(2, listOf(valid, valid), 1L))
        assertNull(captureHistoryWindow(1, listOf(valid.copy(frameId = "")), 1L))
        assertNull(captureHistoryWindow(201, frames + valid, 1L))
        assertNull(captureHistoryWindow(201, frames.take(11), 1L))
        assertNull(captureHistoryWindow(10, frames.take(11), 1L))
    }

    @Test
    fun returningToAFrameOutsideTheLoadedWindowFindsOneHistoryPage() {
        // Pages count back from the newest frame, even when the oldest page is short.
        for (total in listOf(1, 12, 60, 97, 201)) {
            for (index in 0 until total) {
                val pageEnd = historyPageEndFor(total, index)
                assertTrue(pageEnd in 1..total)
                assertEquals(0, (total - pageEnd) % 12)
                assertTrue(index in (pageEnd - 12).coerceAtLeast(0) until pageEnd)
            }
        }
    }

    @Test
    fun isolatedPointsAndChangesOfFilterFocusVersionOrProvenanceBreakLines() {
        val rows = listOf(
            valid, valid.copy(hfr = 3.0),
            valid.copy(hfr = null), valid, valid.copy(hfr = Double.NaN), valid.copy(hfr = 0.0),
            valid.copy(measurement = "legacy"), valid, valid.copy(measurementVersion = 2),
            valid.copy(targetId = "different-identifier"), valid.copy(trendGroup = "other-sampling"),
            valid.copy(hfrFilterKey = "another-slot"),
            valid.copy(focusSegment = 1), valid.copy(filter = "R"), valid.copy(filterKnown = false),
            valid.copy(target = "M42"), valid.copy(opticalSignature = "binned"),
            valid.copy(measurement = "simulated")
        )
        assertEquals(
            listOf(listOf(0, 1), listOf(3)) + (6..rows.lastIndex).map { listOf(it) },
            sessionHfrSegments(rows).map { segment -> segment.map { it.first } }
        )
        for (status in listOf("pending", "few", "unsupported", "timeout", "cancelled", "failed", "unmeasured", "other")) {
            val gap = valid.copy(measurement = status)
            assertEquals(listOf(listOf(0 to 2.0), listOf(2 to 2.0)), sessionHfrSegments(listOf(valid, gap, valid)))
        }
        assertTrue(sessionHfrSegments(emptyList()).isEmpty())
    }

    @Test
    fun legacyOrUnknownAcquisitionNeverImpliesComparableSamples() {
        for (row in listOf(
            valid.copy(measurement = "legacy"),
            valid.copy(filterKnown = false),
            valid.copy(trendGroup = null),
            valid.copy(trendGroup = " ")
        )) {
            assertEquals(listOf(listOf(0 to 2.0), listOf(1 to 2.0)), sessionHfrSegments(listOf(row, row)))
        }
        val local = valid.copy(trendGroup = null, opticalSignature = "layout")
        assertEquals(1, sessionHfrSegments(listOf(local, local)).size)
        assertEquals(1, sessionHfrSegments(listOf(valid, valid)).size)
    }

    @Test
    fun longTrendRetainsEarlySpikeLaterMinimumAndSubBucketGap() {
        val rows = MutableList(100_000) { valid }
        rows[87] = valid.copy(hfr = 18.0)
        rows[89] = valid.copy(hfr = 0.5)
        rows[92] = valid.copy(measurement = "timeout", hfr = null)
        val segments = sessionHfrSegments(rows)
        assertEquals(2, segments.size)
        assertEquals(91, segments.first().last().first)
        assertEquals(93, segments.last().first().first)
        val points = segments.flatten()
        assertTrue(points.size <= 2 * 96 + 8)
        assertTrue((87 to 18.0) in points)
        assertTrue((89 to 0.5) in points)
        assertEquals(0, points.first().first)
        assertEquals(rows.lastIndex, points.last().first)
        assertTrue(points.zipWithNext().all { (a, b) -> a.first < b.first })
    }
}
