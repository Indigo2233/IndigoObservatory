package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.polar.PolarAlignmentCalculator
import com.indigo.mobileobservatory.polar.PolarSolvePoint
import com.indigo.mobileobservatory.remote.shared.RemoteCommands
import com.indigo.mobileobservatory.ui.model.PolarWorkflowRequest
import kotlinx.coroutines.runBlocking
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RemotePolarSamplesTest {
    private val request = RemoteCommand.CalculatePolarAxis(1, 2, 3, 40.0, 0.0)
    private val date = Instant.parse("2000-01-01T00:00:00Z")
    private val points = listOf(
        PolarSolvePoint(127.00972423, 27.34989335, date),
        PolarSolvePoint(156.6798968, 27.40124463, date.plusSeconds(30)),
        PolarSolvePoint(186.4193401, 27.75369312, date.plusSeconds(60))
    )
    private fun recorded() = RemotePolarSamples().also { session ->
        points.forEachIndexed { index, p ->
            session.record(8, index + 1L, p.raDeg, p.decDeg, p.solvedAt.toEpochMilli())
        }
    }

    @Test fun sharedCommandUsesOrderedCaptureIdsAndNativeHostSolution() {
        val encoded = RemoteCommands.calculatePolarAxis(listOf(1L, 2L, 3L), 40.0, 0.0)
        assertEquals(request, RemoteCommandCodec.parse(encoded.toString()))
        assertEquals(request, RemoteCommandCodec.parse(RemoteCommandCodec.encode(request).toString()))
        val value = recorded().calculate(8, request)
        val reference = PolarAlignmentCalculator.determine(points, ObserverSite(40.0, 0.0)).initial
        assertEquals(reference.altitudeErrorDeg, value.getDouble("altitudeErrorDeg"), 1e-10)
        assertEquals(reference.azimuthErrorDeg, value.getDouble("azimuthErrorDeg"), 1e-10)
        assertEquals(reference.totalErrorDeg, value.getDouble("totalErrorDeg"), 1e-10)
    }

    @Test fun rejectsInvalidSiteReusedSamplesAndStaleControl() {
        for (bad in listOf(request.copy(first = 2), request.copy(second = 4), request.copy(latitudeDeg = 95.0))) {
            assertThrows(IllegalArgumentException::class.java) {
                RemoteCommandCodec.parse(RemoteCommandCodec.encode(bad).toString())
            }
        }
        val session = recorded()
        assertThrows(IllegalArgumentException::class.java) { session.calculate(9, request) }
        assertThrows(IllegalArgumentException::class.java) { session.calculate(8, request.copy(third = 4)) }
        session.release(7)
        session.calculate(8, request)
        session.release(8)
        assertThrows(IllegalArgumentException::class.java) { session.calculate(8, request) }
    }

    private val auto = PolarWorkflowRequest(0, false, 0.0, 100_000.0, 400.0, 3.76,
        40.0, 0.0, 30.0, true, 3.0)

    private fun decode(plan: PolarWorkflowRequest) =
        RemoteCommandCodec.parse(RemoteCommands.polarWorkflow(plan).toString()) as RemoteCommand.PolarWorkflow

    @Test fun automatedWorkflowUsesHostPointsAndCorrectionNeverMoves() = runBlocking {
        val session = RemotePolarSamples()
        val events = mutableListOf<String>()
        val cmd = decode(auto)
        assertEquals(cmd, RemoteCommandCodec.parse(RemoteCommandCodec.encode(cmd).toString()))
        session.runWorkflow(8, 4, cmd, {}, { events += "move" },
            { index -> events += "capture$index"; points[index] }, { _, _ -> })
        assertEquals(listOf("capture0", "move", "capture1", "move", "capture2"), events)
        val initial = session.resume(8, 4).current
        val result = PolarAlignmentCalculator.determine(points, ObserverSite(40.0, 0.0)).initial
        assertEquals(result.totalErrorDeg, initial.totalErrorDeg, 1e-10)
        val adjust = auto.copy(reference = 4, toleranceArcMin = 600.0)
        assertEquals(false, RemoteCommands.polarWorkflow(adjust).containsKey("distanceDeg"))
        var frames = 0
        val statuses = mutableListOf<String>()
        suspend fun refresh(continuous: Boolean) {
            session.runWorkflow(8, 5, decode(adjust.copy(continuous = continuous)),
                {}, { error("Unexpected movement during adjustment") }, { index ->
                    assertEquals(3, index)
                    check(++frames <= 3)
                    points.last()
                }, { stage, _ -> statuses += stage })
        }
        refresh(false)
        assertEquals(1, frames)
        refresh(true)
        assertEquals(3, frames)
        assertEquals("ALIGNED", statuses.last())
        session.release(8)
        assertThrows(IllegalArgumentException::class.java) { session.resume(8, 4) }
        Unit
    }

    @Test fun revokedControlAfterFirstFrameCannotStartAMove() {
        var authorized = true
        var moves = 0
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                RemotePolarSamples().runWorkflow(8, 4, decode(auto), { check(authorized) }, { moves++ },
                    { authorized = false; points[it] }, { _, _ -> })
            }
        }
        assertEquals(0, moves)
        for (bad in listOf(auto.copy(distance = 91.0), auto.copy(rate = 0.0), auto.copy(reference = -1))) {
            assertThrows(IllegalArgumentException::class.java) { decode(bad) }
        }
        val cancel = RemoteCommand.CancelPolar(17)
        assertEquals(cancel, RemoteCommandCodec.parse(RemoteCommands.cancelPolar(17).toString()))
        assertEquals(cancel, RemoteCommandCodec.parse(RemoteCommandCodec.encode(cancel).toString()))
    }
}
