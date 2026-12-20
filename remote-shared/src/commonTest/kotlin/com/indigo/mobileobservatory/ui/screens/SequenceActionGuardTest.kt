package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot
import com.indigo.mobileobservatory.sequence.emptyAdvancedSequence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SequenceActionGuardTest {
    private val draft = SimpleSequenceDraft(
        title = "M42",
        raHours = 5.588,
        decDegrees = -5.391,
        rows = listOf(SimpleExposureRow(null, 10.0, 100, 0, 1))
    )
    private val hardware = SequenceHardwareSnapshot(
        cameraConnected = true,
        guiderConnected = true,
        mountConnected = true
    )

    private fun state() = SequenceWorkspaceUi(
        canControl = true,
        phase = "idle",
        framesDone = 0,
        plannedFrames = 1,
        mode = "simple",
        draft = draft,
        canStart = true,
        confirmStart = true,
        planTitle = "M42",
        overviewZh = "曝光 10 秒",
        overviewEn = "Expose 10 s",
        overviewComplete = true,
        revision = 7,
        hardware = hardware,
        executionReady = true,
        sessionKey = "host-a|session-1",
        controlEpoch = 3L
    )

    @Test
    fun currentConfirmationGuardAllowsStartAndEditing() {
        val current = state()
        val guard = current.actionGuard()
        assertTrue(guard.matches(current))
        assertTrue(guard.editableFor(current))
        assertTrue(guard.startableFor(current))
        assertEquals(guard, state().copy(framesDone = 9).actionGuard())
        assertTrue(guard.matches(state().copy(mode = "SIMPLE", phase = "IDLE")))
    }

    @Test
    fun everyHostPermissionAndPlanChangeInvalidatesStartConfirmation() {
        val base = state()
        val guard = base.actionGuard()
        val mutations = listOf(
            "host switch" to base.copy(sessionKey = "host-b|session-1"),
            "control generation" to base.copy(controlEpoch = 4L),
            "revoked control" to base.copy(canControl = false),
            "started run" to base.copy(phase = "running"),
            "revision changed" to base.copy(revision = 8),
            "mode changed" to base.copy(mode = "advanced"),
            "draft changed" to base.copy(draft = draft.copy(title = "M31")),
            "draft dirty" to base.copy(simpleDirty = true),
            "draft conflict" to base.copy(simpleConflict = true),
            "session locked" to base.copy(locked = true),
            "command applying" to base.copy(applying = true),
            "recovery still running" to base.copy(checkingRecovery = true),
            "start disabled" to base.copy(canStart = false),
            "plan title changed" to base.copy(planTitle = "M31"),
            "overview changed" to base.copy(overviewEn = "Expose 20 s"),
            "device disconnected" to base.copy(hardware = hardware.copy(mountConnected = false)),
            "execution blocked" to base.copy(executionReady = false),
            "advanced generation" to base.copy(
                advanced = SequenceAdvancedUi(emptyAdvancedSequence("M42"), generation = 1)
            ),
            "advanced dirty" to base.copy(
                advanced = SequenceAdvancedUi(emptyAdvancedSequence("M42"), generation = 1, dirty = true)
            ),
            "advanced conflict" to base.copy(advancedConflict = true)
        )
        for ((name, changed) in mutations) {
            assertNotEquals(guard, changed.actionGuard(), name)
            assertFalse(guard.matches(changed), name)
            assertFalse(guard.startableFor(changed), name)
        }
    }

    @Test
    fun permissionRevisionAndDirtyChangesAlsoInvalidateEditConfirmations() {
        val base = state()
        val guard = base.actionGuard()
        val templateLoadGuard = guard.copy(
            canStart = true,
            simpleDirty = false,
            advancedDirty = false
        )
        val mutations = listOf(
            "revoked control" to base.copy(canControl = false),
            "host switch" to base.copy(sessionKey = "host-b|session-1"),
            "control generation" to base.copy(controlEpoch = 9L),
            "revision changed" to base.copy(revision = 8),
            "session locked" to base.copy(locked = true),
            "command applying" to base.copy(applying = true),
            "run active" to base.copy(phase = "paused"),
            "simple conflict" to base.copy(simpleConflict = true),
            "advanced conflict" to base.copy(advancedConflict = true)
        )
        for ((name, changed) in mutations) {
            assertNotEquals(templateLoadGuard, changed.actionGuard(), name)
            assertFalse(templateLoadGuard.editableFor(changed), name)
        }
    }

    @Test
    fun runningAliasesAndInterruptedStateAreNormalized() {
        assertEquals(SequencePhaseKind.Running, sequencePhaseKind("starting"))
        assertEquals(SequencePhaseKind.Paused, sequencePhaseKind("pausing"))
        assertEquals(SequencePhaseKind.Interrupted, sequencePhaseKind("INTERRUPTED"))
        assertTrue(state().copy(phase = "starting").isActive())
        assertTrue(state().copy(phase = "pausing").isPaused())
        assertFalse(state().copy(phase = "interrupted").isActive())
    }

    @Test
    fun offlineDraftNoticeRequiresLostControlAndLocalEdits() {
        val offline = state().copy(canControl = false)
        val dirtyAdvanced = SequenceAdvancedUi(emptyAdvancedSequence("M42"), generation = 1, dirty = true)
        assertFalse(offline.showsOfflineDraftNotice())
        assertTrue(offline.copy(simpleDirty = true).showsOfflineDraftNotice())
        assertTrue(offline.copy(advanced = dirtyAdvanced).showsOfflineDraftNotice())
        assertFalse(offline.copy(advanced = dirtyAdvanced.copy(dirty = false)).showsOfflineDraftNotice())
        assertFalse(state().copy(simpleDirty = true).showsOfflineDraftNotice())
        assertFalse(state().copy(advanced = dirtyAdvanced).showsOfflineDraftNotice())
    }
}
