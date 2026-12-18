package com.indigo.mobileobservatory.ui.viewmodel

import com.indigo.mobileobservatory.remote.RemoteCommandCodec
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.SimpleSequenceTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSequenceSessionTest {
    @Test
    fun configureCommandCarriesFullSimpleDraftAndRoundTripsWireFormat() {
        val draft = SimpleSequenceDraft(
            title = "Mosaic run",
            raHours = 5.588,
            decDegrees = -5.391,
            rows = listOf(
                SimpleExposureRow(
                    filterName = "Ha",
                    exposureSeconds = 120.0,
                    gain = 200,
                    offset = 25,
                    count = 4,
                    binX = 2,
                    binY = 3,
                    enabled = false,
                    imageType = "FLAT"
                )
            ),
            positionAngleDeg = 15.5,
            coolToC = -10.0,
            slewBefore = true,
            centerBefore = true,
            guideBefore = true,
            autofocusBefore = true,
            rotateBefore = true,
            ditherEvery = 2,
            ditherPixels = 4.5,
            altitudeEndDeg = 25.0,
            endStopGuide = true,
            endWarm = true,
            endStopTracking = true,
            endGoHome = true,
            endCloseCover = true,
            targets = listOf(
                SimpleSequenceTarget(
                    name = "M42",
                    raHours = 5.588,
                    decDegrees = -5.391,
                    positionAngleDeg = 20.0,
                    enabled = false,
                    panelNumber = 1,
                    panelRow = 2,
                    panelColumn = 3,
                    mosaicRows = 2,
                    mosaicColumns = 3,
                    overlapPercent = 20,
                    mosaicPlanName = "Orion",
                    mosaicTraversal = "ROW_MAJOR",
                    mosaicStartCorner = "TOP_LEFT",
                    mosaicCenterRaHours = 5.6,
                    mosaicCenterDecDeg = -5.4
                )
            )
        )

        val command = remoteSequenceConfigureCommand(draft)

        assertTrue(command.fullDraft)
        assertEquals("Mosaic run", command.title)
        assertEquals(draft.raHours, command.raHours, 0.0)
        assertEquals(draft.decDegrees, command.decDegrees, 0.0)
        assertEquals(120.0, command.exposureSeconds, 0.0)
        assertEquals(200, command.gain)
        assertEquals(4, command.count)
        assertEquals(15.5, command.positionAngleDeg, 0.0)
        assertEquals(-10.0, command.coolToC ?: 0.0, 0.0)
        assertTrue(command.slewBefore && command.centerBefore && command.guideBefore &&
            command.autofocusBefore && command.rotateBefore)
        assertEquals(2, command.ditherEvery)
        assertEquals(4.5, command.ditherPixels, 0.0)
        assertEquals(25.0, command.altitudeEndDeg ?: 0.0, 0.0)
        assertTrue(command.endStopGuide && command.endWarm && command.endStopTracking &&
            command.endGoHome && command.endCloseCover)
        val row = command.rows.single()
        assertEquals("Ha", row.filterName)
        assertEquals(25, row.offset)
        assertEquals(2, row.binX)
        assertEquals(3, row.binY)
        assertEquals("FLAT", row.imageType)
        assertFalse(row.enabled)
        val target = command.targets.single()
        assertEquals("M42", target.name)
        assertEquals(20.0, target.positionAngleDeg, 0.0)
        assertFalse(target.enabled)
        assertEquals(1, target.panelNumber)
        assertEquals(2, target.panelRow)
        assertEquals(3, target.panelColumn)
        assertEquals(2, target.mosaicRows)
        assertEquals(3, target.mosaicColumns)
        assertEquals(20, target.overlapPercent)
        assertEquals("Orion", target.mosaicPlanName)
        assertEquals("ROW_MAJOR", target.mosaicTraversal)
        assertEquals("TOP_LEFT", target.mosaicStartCorner)
        assertEquals(5.6, target.mosaicCenterRaHours ?: 0.0, 0.0)
        assertEquals(-5.4, target.mosaicCenterDecDeg ?: 0.0, 0.0)

        val wire = RemoteCommandCodec.encode(command)
        val decoded = RemoteCommandCodec.parse(wire.toString())
        assertEquals(command, decoded)
    }

    @Test
    fun emptyDraftRowsStillProduceAValidDefaultRow() {
        val draft = SimpleSequenceDraft(
            title = "",
            raHours = 0.0,
            decDegrees = 0.0,
            rows = emptyList()
        )

        val command = remoteSequenceConfigureCommand(draft)

        assertEquals("Target", command.title)
        assertEquals(30.0, command.exposureSeconds, 0.0)
        assertEquals(-1, command.gain)
        assertEquals(1, command.count)
        assertEquals(1, command.rows.size)
        assertEquals(-1, command.rows.single().offset)
        assertEquals("LIGHT", command.rows.single().imageType)
        assertTrue(command.fullDraft)
    }
}
