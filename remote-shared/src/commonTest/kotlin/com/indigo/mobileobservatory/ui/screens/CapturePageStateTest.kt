package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.ui.model.ObservatoryCameraUi
import com.indigo.mobileobservatory.ui.model.ObservatoryCapabilities
import com.indigo.mobileobservatory.ui.model.ObservatoryControlUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRecordingUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatorySequenceUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatoryStackUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CapturePageStateTest {
    private fun baseState() = ObservatorySessionUi(
        phase = ObservatorySessionPhase.CONNECTED,
        baseUrl = "https://host-a.example",
        role = ObservatoryRole.CONTROL,
        control = ObservatoryControlUi(role = ObservatoryRole.CONTROL, isController = true),
        camera = ObservatoryCameraUi(
            connected = true,
            name = "Main camera",
            serialNumber = "SN-1",
            binning = 1
        ),
        mount = ObservatoryMountUi(sessionId = 7L, controlEpoch = 11L)
    )

    @Test
    fun roiSessionKeyChangesOnHostAuthorityAndCameraSwitch() {
        val base = baseState()
        val key = captureRoiSessionKey(base)
        assertEquals(key, captureRoiSessionKey(base.copy()))

        assertNotEquals(key, captureRoiSessionKey(base.copy(baseUrl = "https://host-b.example")))
        assertNotEquals(
            key,
            captureRoiSessionKey(
                base.copy(control = base.control.copy(isController = false))
            )
        )
        assertNotEquals(key, captureRoiSessionKey(base.copy(role = ObservatoryRole.VIEW)))
        assertNotEquals(
            key,
            captureRoiSessionKey(base.copy(mount = base.mount.copy(sessionId = 8L)))
        )
        assertNotEquals(
            key,
            captureRoiSessionKey(base.copy(mount = base.mount.copy(controlEpoch = 12L)))
        )
        assertNotEquals(
            key,
            captureRoiSessionKey(base.copy(camera = base.camera.copy(serialNumber = "SN-2")))
        )
        assertNotEquals(
            key,
            captureRoiSessionKey(base.copy(camera = base.camera.copy(binning = 2)))
        )
        assertNotEquals(
            key,
            captureRoiSessionKey(base.copy(camera = base.camera.copy(connected = false)))
        )
    }

    @Test
    fun captureSelectionEditabilityHonorsRecordingStackAndSequenceLocks() {
        val base = baseState()
        assertTrue(base.canEditCaptureSelection())

        assertFalse(
            base.copy(
                camera = base.camera.copy(recording = ObservatoryRecordingUi(active = true))
            ).canEditCaptureSelection()
        )
        assertFalse(
            base.copy(
                camera = base.camera.copy(recording = ObservatoryRecordingUi(finalizing = true))
            ).canEditCaptureSelection()
        )
        assertFalse(
            base.copy(stack = ObservatoryStackUi(phase = "running")).canEditCaptureSelection()
        )
        assertFalse(
            base.copy(stack = ObservatoryStackUi(phase = "paused")).canEditCaptureSelection()
        )
        assertTrue(
            base.copy(stack = ObservatoryStackUi(phase = "empty")).canEditCaptureSelection()
        )
        assertTrue(
            base.copy(stack = ObservatoryStackUi(phase = "closed")).canEditCaptureSelection()
        )
        assertFalse(
            base.copy(sequence = ObservatorySequenceUi(phase = "running")).canEditCaptureSelection()
        )
        assertFalse(
            base.copy(sequence = ObservatorySequenceUi(phase = "paused")).canEditCaptureSelection()
        )
        assertFalse(
            base.copy(role = ObservatoryRole.VIEW, control = ObservatoryControlUi(isController = false))
                .canEditCaptureSelection()
        )
    }

    @Test
    fun connectedReadOnlyMountKeepsDirectionPadAvailableForDisabledControls() {
        val connected = baseState().copy(
            mount = baseState().mount.copy(
                connected = true,
                canManualMove = false,
                canSetSlewRate = false
            )
        )
        assertTrue(captureMountPadAvailable(connected))
        assertFalse(
            captureMountPadAvailable(
                connected.copy(control = connected.control.copy(isController = false))
            )
        )
        assertFalse(
            captureMountPadAvailable(connected.copy(role = ObservatoryRole.VIEW))
        )
        assertFalse(
            captureMountPadAvailable(
                connected.copy(mount = connected.mount.copy(connected = false))
            )
        )
    }

    @Test
    fun rateControlFollowsCapabilityWithoutDisablingManualMoveSafety() {
        val connected = baseState().copy(
            mount = baseState().mount.copy(
                connected = true,
                authorized = true,
                readOnly = false,
                canManualMove = true,
                canSetSlewRate = true
            )
        )

        assertTrue(captureMountPadAvailable(connected))
        assertTrue(captureMountRateChangeAvailable(connected))
        assertTrue(connected.mount.canStartManualMove)

        val noRateCapability = connected.copy(
            mount = connected.mount.copy(canSetSlewRate = false)
        )
        assertTrue(captureMountPadAvailable(noRateCapability))
        assertFalse(captureMountRateChangeAvailable(noRateCapability))
        assertTrue(noRateCapability.mount.canStartManualMove)

        val readOnly = connected.copy(
            mount = connected.mount.copy(
                readOnly = true,
                canManualMove = false,
                canSetSlewRate = false
            )
        )
        assertTrue(captureMountPadAvailable(readOnly))
        assertFalse(captureMountRateChangeAvailable(readOnly))
        assertFalse(readOnly.mount.canStartManualMove)

        val revoked = connected.copy(
            control = connected.control.copy(isController = false),
            mount = connected.mount.copy(canSetSlewRate = true)
        )
        assertFalse(captureMountPadAvailable(revoked))
        assertFalse(captureMountRateChangeAvailable(revoked))
    }

    @Test
    fun captureSequenceStripTracksActiveSequenceAndFormatsProgress() {
        val base = baseState().copy(capabilities = ObservatoryCapabilities(sequence = true))
        assertFalse(captureSequenceStripVisible(base))
        assertTrue(
            captureSequenceStripVisible(
                base.copy(sequence = ObservatorySequenceUi(phase = "running"))
            )
        )
        assertTrue(
            captureSequenceStripVisible(
                base.copy(sequence = ObservatorySequenceUi(phase = "paused"))
            )
        )
        assertTrue(
            captureSequenceStripVisible(
                base.copy(sequence = ObservatorySequenceUi(phase = "starting"))
            )
        )
        assertFalse(
            captureSequenceStripVisible(
                base.copy(
                    capabilities = ObservatoryCapabilities(sequence = false),
                    sequence = ObservatorySequenceUi(phase = "running")
                )
            )
        )
        assertEquals(
            "4/20",
            captureSequenceProgressLabel(ObservatorySequenceUi(framesDone = 4, plannedFrames = 20))
        )
        assertEquals(
            "4",
            captureSequenceProgressLabel(ObservatorySequenceUi(framesDone = 4, plannedFrames = null))
        )
        assertEquals(
            "M31-plan",
            captureSequenceDisplayTitle(
                ObservatorySequenceUi(mode = "advanced", title = "M42", planTitle = "M31-plan")
            )
        )
        assertEquals(
            "M42",
            captureSequenceDisplayTitle(
                ObservatorySequenceUi(mode = "simple", title = "M42", planTitle = "M31-plan")
            )
        )
        assertTrue(captureSequenceCanPause(true, ObservatorySequenceUi(phase = "running")))
        assertFalse(captureSequenceCanPause(true, ObservatorySequenceUi(phase = "running", applying = true)))
        assertFalse(captureSequenceCanPause(false, ObservatorySequenceUi(phase = "running")))
        assertTrue(captureSequenceCanResume(true, ObservatorySequenceUi(phase = "paused")))
        assertFalse(captureSequenceCanResume(true, ObservatorySequenceUi(phase = "paused", requiresSkip = true)))
        assertFalse(captureSequenceCanResume(true, ObservatorySequenceUi(phase = "paused", applying = true)))
        assertFalse(captureSequenceCanResume(true, ObservatorySequenceUi(phase = "pausing")))
    }
}
