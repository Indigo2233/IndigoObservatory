package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.SimpleSequenceTarget
import com.indigo.mobileobservatory.ui.model.ObservatorySequenceUi
import com.indigo.mobileobservatory.ui.screens.SequenceWorkspaceUi
import com.indigo.mobileobservatory.ui.screens.pendingSimpleEdit
import com.indigo.mobileobservatory.ui.screens.showsOfflineDraftNotice
import com.indigo.mobileobservatory.ui.screens.validForUpload
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RemoteSequenceEditBindingTest {
    private val hostDraft = SimpleSequenceDraft(
        title = "M42",
        raHours = 5.59,
        decDegrees = -5.4,
        rows = listOf(SimpleExposureRow("L", 4.5, 20, 7, 15, 2, 2)),
        guideBefore = true,
        ditherEvery = 3,
        targets = listOf(SimpleSequenceTarget("M42", 5.59, -5.4))
    )

    @Test fun addedExposureBecomesPendingDraftAndKeepsHostBaseline() {
        val host = ObservatorySequenceUi(
            revision = 1,
            mode = "simple",
            phase = "idle",
            draft = hostDraft
        )
        val added = hostDraft.copy(
            rows = hostDraft.rows + SimpleExposureRow(null, 30.0, -1, -1, 1)
        )
        val pending = pendingSimpleEdit(host, added)

        assertNotEquals(hostDraft, pending.draft)
        assertEquals(added, pending.draft)
        assertEquals(hostDraft, pending.original)
        assertEquals(1, pending.base)
        assertTrue(added.validForUpload())
        assertFalse(pending.conflicts(host))
        assertFalse(pending.conflicts(host.copy(framesDone = 1, message = "telemetry")))
        assertTrue(pending.conflicts(host.copy(revision = 2)))
        assertTrue(pending.conflicts(host.copy(draft = hostDraft.copy(title = "M31"))))
    }

    @Test fun offlineNoticeRequiresThePendingDraftToRemainDirty() {
        val host = ObservatorySequenceUi(
            revision = 1,
            mode = "simple",
            phase = "idle",
            draft = hostDraft
        )
        val added = hostDraft.copy(
            rows = hostDraft.rows + SimpleExposureRow(null, 30.0, -1, -1, 1)
        )
        val pending = pendingSimpleEdit(host, added)
        val offline = SequenceWorkspaceUi(
            canControl = false,
            phase = "idle",
            mode = "simple",
            draft = pending.draft,
            simpleDirty = pending.draft != hostDraft,
            revision = host.revision
        )

        assertTrue(offline.showsOfflineDraftNotice())
        assertFalse(offline.copy(simpleDirty = false).showsOfflineDraftNotice())
        assertFalse(offline.copy(canControl = true).showsOfflineDraftNotice())
    }
}
