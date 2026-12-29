package com.indigo.mobileobservatory.camera.uvc

import com.indigo.mobileobservatory.ui.screens.UvcDiagnosticDraft
import com.indigo.mobileobservatory.ui.screens.UvcExposureMode
import com.indigo.mobileobservatory.ui.screens.UvcLongExposure
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UvcSettingsTest {
    private val cameras = listOf(UvcDevice(42, "Camera A"))
    private val modes = listOf("1:2:500000" to "YUYV 640x480 50 ms")
    private val ready = UvcState().refreshed(cameras)
    private val manual = UvcDiagnosticDraft(ae = UvcExposureMode.MANUAL, exposure = "1234", gain = "0")

    @Test fun initialCheckAndNonManualModesRequestNoExposureOrGainWrites() {
        val defaults = UvcDiagnosticDraft()
        assertEquals(UvcExposureMode.KEEP, defaults.ae)
        assertTrue(defaults.valid(emptyList()))
        for (draft in listOf(defaults, manual.copy(ae = UvcExposureMode.AUTO),
            manual.copy(ae = UvcExposureMode.KEEP, exposure = "-1"))) {
            assertTrue(draft.valid(emptyList()))
            assertNull(draft.exposureUs)
            assertNull(draft.nativeGain)
        }
    }

    @Test fun manualFieldsAreOptionalAndPassWholeValuesToNativeWithoutRounding() {
        assertTrue(manual.valid(emptyList()))
        assertEquals(1234L, requireNotNull(manual.exposureUs))
        assertEquals(0, requireNotNull(manual.nativeGain))
        val blank = manual.copy(exposure = "", gain = "")
        assertTrue(blank.valid(emptyList()))
        assertNull(blank.exposureUs)
        assertNull(blank.nativeGain)
        for (bad in listOf("0", "-1", "1.25", "9223372036854775808")) {
            assertNull(ready.begin(ready.attachment, manual.copy(exposure = bad), 1))
        }
        for (bad in listOf("-1", "0.2", "2147483648")) {
            assertNull(ready.begin(ready.attachment, manual.copy(gain = bad), 1))
        }
    }

    @Test fun experimentalPresetsRequireExplicitOptInAndPreserveTheNormalEntry() {
        assertFalse(UvcDiagnosticDraft().experimental)
        for ((preset, us) in listOf(UvcLongExposure.HALF_SECOND to 500_000L, UvcLongExposure.ONE_SECOND to 1_000_000L)) {
            val typed = manual.copy(exposure = us.toString())
            assertEquals(us, requireNotNull(typed.exposureUs))
            assertFalse(typed.experimental)
            val trial = manual.copy(trial = preset)
            assertTrue(trial.experimental)
            assertEquals(us, requireNotNull(trial.exposureUs))
            assertEquals(0, requireNotNull(trial.nativeGain))
            assertNull(trial.copy(gain = "").nativeGain)
            assertFalse(trial.copy(gain = "-1").valid(emptyList()))
            assertEquals(manual, trial.copy(trial = UvcLongExposure.OFF))
        }
    }

    @Test fun leavingManualClearsTheExperimentAndRejectsAnInconsistentDraft() {
        val trial = manual.copy(exposure = "", trial = UvcLongExposure.HALF_SECOND)
        for (mode in listOf(UvcExposureMode.AUTO, UvcExposureMode.KEEP)) {
            val draft = trial.withExposureMode(mode)
            assertTrue(draft.valid(emptyList()))
            assertFalse(draft.experimental)
            assertNull(draft.exposureUs)
            assertNull(draft.nativeGain)
            val restored = draft.withExposureMode(UvcExposureMode.MANUAL)
            assertFalse(restored.experimental)
            assertNull(restored.exposureUs)
            assertNull(ready.begin(ready.attachment, trial.copy(ae = mode), 3))
        }
    }

    @Test fun trialUsesOnlyTheSelectedAttachmentAndRequiresStopBeforeChanges() {
        val trial = manual.copy(modeId = modes.single().first, trial = UvcLongExposure.ONE_SECOND)
        assertNull(ready.begin(ready.attachment, trial, 1))
        val active = requireNotNull(ready.copy(modes = modes).begin(ready.attachment, trial, 1)).copy(running = true)
        val changed = trial.copy(trial = UvcLongExposure.HALF_SECOND)
        assertNull(active.begin(ready.attachment, changed, 2))
        assertNull(active.copy(stopping = true).begin(ready.attachment, changed, 2))
        val idle = active.finish(1, modes)
        assertTrue(idle.begin(ready.attachment, changed, 2) != null)
        assertEquals(1_000_000L, requireNotNull(trial.exposureUs))
        val plugged = idle.refreshed(emptyList()).refreshed(cameras)
        assertNull(plugged.begin(ready.attachment, trial.copy(modeId = ""), 2))
        assertNull(plugged.begin(plugged.attachment, trial, 2))
    }

    @Test fun stopPublishesModesAndNextCheckRejectsPreviousCallbacks() {
        val exact = manual.copy(modeId = modes.single().first)
        assertNull(ready.begin(ready.attachment, exact, 1))
        val opening = requireNotNull(ready.begin(ready.attachment, UvcDiagnosticDraft(), 1))
        assertFalse(opening.accepts(1))
        val active = opening.copy(running = true)
        assertTrue(active.accepts(1))
        assertNull(active.begin(ready.attachment, manual, 2))
        val stopping = active.copy(stopping = true, readback = "old settings")
        assertFalse(stopping.accepts(1))
        assertNull(stopping.begin(ready.attachment, manual, 2))
        val idle = stopping.finish(1, modes).refreshed(cameras)
        assertFalse(idle.accepts(1))
        assertEquals(modes, idle.modes)
        assertEquals("old settings", idle.readback)
        val retry = idle.copy(failure = "Previous attempt failed")
        val next = requireNotNull(retry.begin(ready.attachment, exact, 2)).copy(running = true)
        assertTrue(next.readback.isEmpty())
        assertNull(next.failure)
        assertFalse(next.accepts(1))
        assertTrue(next.accepts(2))
        assertEquals(next, next.finish(1, emptyList()))
    }

    @Test fun reconnectAndCameraSwitchInvalidateDraftAndDiscoveredModes() {
        val running = requireNotNull(ready.begin(ready.attachment, manual, 1))
            .copy(running = true, modes = modes, readback = "camera A")
        val replugged = running.refreshed(emptyList()).refreshed(cameras)
        assertFalse(replugged.accepts(1))
        assertNull(replugged.begin(replugged.attachment, manual, 2))
        val switched = running.finish(1, modes).refreshed(cameras + UvcDevice(43, "Camera B")).select(43)
        for (state in listOf(replugged.finish(1, modes), switched)) {
            assertTrue(state.modes.isEmpty())
            assertTrue(state.readback.isEmpty())
            assertNull(state.begin(ready.attachment, manual, 2))
            assertTrue(state.begin(state.attachment, UvcDiagnosticDraft(), 2) != null)
        }
    }

    @Test fun archivedTimingAndFailureBelongToTheCapturedSession() {
        val still = "session=7\nExperimental 500000\nStill luma (0-255) mean=22.50"
        val report = "session=7 YUYV frames=4 repeatHints=1 meanPeriodUs=510000"
        val events = mutableListOf("session=7 YUYV frames=1", report, "session=70 MJPEG frames=21")
        val record = captureRecord(7, still, events, "Exposure readback changed")
        events.clear()
        assertEquals("$still\nLast stream report\n$report\nStream error: Exposure readback changed", record)
        assertEquals(still, captureRecord(7, still, listOf("session=70 YUYV frames=1"), null))
    }

    @Test fun archiveKeepsExactFramePayloadAndCaptureTimeMetadata() {
        val metadata = "session=7\nexposure=1200 µs\ngain=unsupported"
        val jpegBytes = byteArrayOf(1, 2, 3)
        val pngBytes = byteArrayOf(5, 6, 7)
        for (jpeg in listOf(jpegBytes, null)) {
            val output = ByteArrayOutputStream()
            writeUvcArchive(output, metadata, jpeg) {
                assertNull(jpeg)
                it.write(pngBytes)
            }
            ZipInputStream(output.toByteArray().inputStream()).use {
                assertEquals(if (jpeg == null) "luma.png" else "frame.jpg", it.nextEntry.name)
                assertArrayEquals(jpeg ?: pngBytes, it.readBytes())
                assertEquals("capture.txt", it.nextEntry.name)
                assertEquals(metadata, it.readBytes().decodeToString())
                assertNull(it.nextEntry)
            }
        }
    }
}
