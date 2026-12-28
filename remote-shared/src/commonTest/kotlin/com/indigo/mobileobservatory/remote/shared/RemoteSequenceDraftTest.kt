package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.SimpleSequenceTarget
import com.indigo.mobileobservatory.ui.screens.validForUpload
import com.indigo.mobileobservatory.ui.screens.PendingSequenceEdit
import com.indigo.mobileobservatory.ui.model.ObservatorySequenceUi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteSequenceDraftTest {
    private val draft = SimpleSequenceDraft(
        title = "M42", raHours = 0.0, decDegrees = 0.0,
        rows = listOf(
            SimpleExposureRow(null, 15.0, 0, -1, 60),
            SimpleExposureRow("Ha", 2.5, 50, 10, 16, 2, 2, false, "DARK")
        ),
        positionAngleDeg = -40.25, coolToC = -12.0,
        slewBefore = true, centerBefore = true, guideBefore = true, autofocusBefore = true,
        rotateBefore = true, ditherEvery = 2, ditherPixels = 4.5, altitudeEndDeg = 30.0,
        endStopGuide = true, endWarm = true, endStopTracking = true, endGoHome = true, endCloseCover = true,
        targets = listOf(
            SimpleSequenceTarget("panel 1", 1.0, -5.0, 4.0, false,
                1, 1, 1, 1, 2, 20, "mosaic", "snake", "tl", 1.5, -4.0),
            SimpleSequenceTarget("panel 2", 2.0, -5.0)
        )
    )

    @Test fun fullDraftRoundTripPreservesMosaicAndAllExposureGroupsWithoutStarting() {
        val command = encodeSimpleDraft(draft)
        assertTrue(draft.validForUpload())
        assertEquals("sequence.configure", command.str("type"))
        assertEquals(true, command.bool("fullDraft"))
        assertEquals(draft, parseSimpleDraft(command))
        val snapshot = parseStateResponse(
            """{"role":"control","control":{"isController":true,"epoch":3},
                "protocol":{"version":2,"capabilities":["sequence.configure"]},"sequence":$command}"""
        )
        val state = RemoteUiState(
            phase = RemoteConnectionPhase.CONNECTED, snapshot = snapshot,
            role = RemoteWorkspaceRole.CONTROL, isController = true
        )
        assertEquals(draft, state.toObservatorySessionUi().sequence.draft)
        assertTrue(state.copy(busyCommand = "sequence.configure").toObservatorySessionUi().sequence.applying)
    }

    @Test fun editsKeepTheirBaseAndCannotOverwriteAnotherPlan() {
        val edit = PendingSequenceEdit(7, draft, draft.copy(title = "New plan"))
        val host = ObservatorySequenceUi(revision = 7, draft = draft)
        assertFalse(edit.conflicts(host.copy(framesDone = 1)))
        assertTrue(edit.conflicts(host.copy(revision = 8)))
        assertTrue(edit.conflicts(host.copy(mode = "advanced")))
        assertTrue(edit.conflicts(host.copy(draft = draft.copy(rows = emptyList()))))
        assertEquals(7, encodeSimpleDraft(edit.draft, edit.base).integer("expectedRevision"))
        assertEquals(7, RemoteCommands.startSequence(expectedRevision = 7).integer("expectedRevision"))
        assertEquals(7, RemoteCommands.loadSequenceTemplate("sequence", "M42", 7).integer("applyRevision"))
        assertNull(RemoteCommands.loadSequenceTemplate("sequence", "M42").integer("applyRevision"))
        val importCmd = RemoteCommands.saveSequenceTemplate("sequence", "Bench", "{}", 7, apply = true)
        assertEquals("sequence.template.save", importCmd.str("type"))
        assertEquals(true, importCmd.bool("apply"))
        assertEquals(7, importCmd.integer("expectedRevision"))
        assertNull(RemoteCommands.saveSequenceTemplate("sequence", "Bench", "{}", 7).bool("apply"))
        val deleteCmd = RemoteCommands.deleteSequenceTemplate("sequence", "Bench", 7)
        assertEquals("sequence.template.delete", deleteCmd.str("type"))
        assertEquals("Bench", deleteCmd.str("name"))
        assertEquals(7, deleteCmd.integer("expectedRevision"))
        val renameCmd = RemoteCommands.renameSequenceTemplate("sequence", "Bench", "Indoor", 7)
        assertEquals("sequence.template.rename", renameCmd.str("type"))
        assertEquals("Bench", renameCmd.str("name"))
        assertEquals("Indoor", renameCmd.str("newName"))
        assertEquals(7, renameCmd.integer("expectedRevision"))
    }

    @Test fun malformedGroupsDoNotSilentlyBecomePartialUpdates() {
        val malformed = Json.parseToJsonElement(
            """{"title":"M42","raHours":0,"decDegrees":0,"rows":[{"count":2}]}"""
        ).jsonObject
        assertNull(parseSimpleDraft(malformed))
        assertFalse(draft.copy(rows = emptyList()).validForUpload())
        assertFalse(draft.copy(rows = List(65) { draft.rows.first() }).validForUpload())
        assertFalse(draft.copy(rows = listOf(draft.rows.first().copy(exposureSeconds = Double.NaN))).validForUpload())
        assertFalse(draft.copy(raHours = 26.0).validForUpload())
    }
}
