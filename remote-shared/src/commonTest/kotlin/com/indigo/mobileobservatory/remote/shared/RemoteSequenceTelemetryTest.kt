package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.screens.remoteSequenceAltitudeMatches
import com.indigo.mobileobservatory.ui.screens.remoteSequenceAltitudeRequest
import com.indigo.mobileobservatory.ui.screens.remoteSequenceExecutionReady
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteSequenceTelemetryTest {
    private fun state(
        autofocus: String? = null,
        sequenceExtra: String = "",
        activeController: Boolean = true,
        phase: RemoteConnectionPhase = RemoteConnectionPhase.CONNECTED
    ): RemoteUiState {
        val role = if (activeController) "control" else "view"
        val control = if (activeController) {
            """{"held":true,"isController":true,"epoch":4}"""
        } else {
            """{"held":true,"isController":false,"epoch":4}"""
        }
        val autofocusPart = autofocus?.let { """"autofocus":$it,""" }.orEmpty()
        val json = """{
            "ok":true,
            "role":"$role",
            "protocol":{"version":2,"capabilities":["sequence.simple","sequence.configure"]},
            "control":$control,
            ${autofocusPart}"sequence":{
                "phase":"idle","revision":7,"mode":"simple",
                "raHours":5.59,"decDegrees":-5.4,"title":"M42"$sequenceExtra
            },
            "mount":{"state":"Connected","site":{"latitudeDeg":31.2,"longitudeDeg":121.5}}
        }"""
        return RemoteUiState(
            phase = phase,
            role = if (activeController) RemoteWorkspaceRole.CONTROL else RemoteWorkspaceRole.VIEW,
            isController = activeController,
            snapshot = parseStateResponse(json),
            connectedAtMs = 1234L
        )
    }

    private val sweepAutofocus = """{
        "phase":"SWEEP",
        "samples":[
            {"position":1100,"hfr":2.5,"uncertainty":0.10,"stars":22},
            {"position":1200,"hfr":2.1,"uncertainty":0.09,"stars":25}
        ],
        "baseline":{"hfr":2.8,"uncertainty":0.06,"stars":38},
        "fit":{"center":1200.0,"scale":100.0,"a":0.2,"b":-0.1,"c":2.4},
        "target":1215,
        "validation":{"hfr":2.4,"uncertainty":0.05,"stars":31},
        "sampledPositions":4,
        "plannedPositions":9,
        "positionRestored":true,
        "issue":"POOR_FIT",
        "detail":"curve fit"
    }"""

    @Test
    fun missingAutofocusAndCurveRemainUnavailable() {
        val snapshot = state().snapshot!!
        assertNull(snapshot.autofocus)
        assertTrue(snapshot.sequence.autofocus.isEmpty())
        assertTrue(snapshot.sequence.altitudeCurve.isEmpty())

        val sequence = state().toObservatorySessionUi().sequence
        assertNull(sequence.autofocusProgress)
        assertTrue(sequence.autofocus.isEmpty())
        assertTrue(sequence.altitudeCurve.isEmpty())
        assertTrue(remoteSequenceExecutionReady(sequence))
    }

    @Test
    fun parsesAutofocusProgressWithoutInventingAResult() {
        val ui = state(autofocus = sweepAutofocus).toObservatorySessionUi().sequence
        val progress = assertNotNull(ui.autofocusProgress)
        assertEquals("SWEEP", progress.phase)
        assertTrue(progress.running)
        assertFalse(progress.complete)
        assertFalse(progress.failed)
        assertEquals(2, progress.samples.size)
        assertEquals(1100, progress.samples.first().position)
        assertEquals(2.5, progress.samples.first().hfr, 0.0001)
        assertEquals(0.10, progress.samples.first().uncertainty, 0.0001)
        assertEquals(22, progress.samples.first().stars)
        assertEquals(2.8, progress.baseline?.hfr ?: 0.0, 0.0001)
        assertEquals(0.2, progress.fit?.a ?: 0.0, 0.0001)
        assertEquals(1215, progress.target)
        assertEquals(2.4, progress.validation?.hfr ?: 0.0, 0.0001)
        assertEquals(4, progress.sampledPositions)
        assertEquals(9, progress.plannedPositions)
        assertTrue(progress.positionRestored)
        assertEquals("POOR_FIT", progress.issue)
        assertEquals("curve fit", progress.detail)
        assertFalse(remoteSequenceExecutionReady(ui))
        assertTrue(ui.autofocus.isEmpty())
    }

    @Test
    fun absentPhaseIsUnavailableRatherThanIdleOrComplete() {
        val snapshot = state(autofocus = """{"samples":[]}""").snapshot!!
        assertNull(snapshot.autofocus)
        assertNull(state(autofocus = """{"samples":[]}""").toObservatorySessionUi().sequence.autofocusProgress)

        val computed = state(autofocus = sweepAutofocus.replace("\"SWEEP\"", "\"COMPLETE\""))
            .toObservatorySessionUi().sequence.autofocusProgress
        val completed = assertNotNull(computed)
        assertTrue(completed.complete)
        assertFalse(completed.running)
        assertTrue(remoteSequenceExecutionReady(state(autofocus = sweepAutofocus.replace("\"SWEEP\"", "\"COMPLETE\""))
            .toObservatorySessionUi().sequence))

        val failed = assertNotNull(
            state(autofocus = sweepAutofocus.replace("\"SWEEP\"", "\"FAILED\""))
                .toObservatorySessionUi().sequence.autofocusProgress
        )
        assertTrue(failed.failed)
        assertFalse(failed.complete)
        assertFalse(failed.running)

        val idle = assertNotNull(
            state(autofocus = sweepAutofocus.replace("\"SWEEP\"", "\"IDLE\""))
                .toObservatorySessionUi().sequence.autofocusProgress
        )
        assertFalse(idle.complete)
        assertFalse(idle.running)
    }

    @Test
    fun parsesOptionalSequenceAutofocusHistoryAndAltitudeCurve() {
        val extra = ""","altitudeCurve":[0.0,30.0,45.5,90.0,91.0,-91.0,10.5],
            "autofocus":[{"atMillis":1700000000000,"temperatureC":12.5,"filter":"Ha",
                "position":1200,"hfr":2.1,"curve":[
                    {"position":1100,"hfr":2.5},{"position":1200,"hfr":2.1},
                    {"position":1300,"hfr":2.3}]}]"""
        val snapshot = state(sequenceExtra = extra).snapshot!!
        assertEquals(listOf(0.0, 30.0, 45.5, 90.0, 10.5), snapshot.sequence.altitudeCurve)
        val run = snapshot.sequence.autofocus.single()
        assertEquals(1700000000000L, run.atMillis)
        assertEquals(12.5, run.temperatureC!!, 0.0001)
        assertEquals("Ha", run.filter)
        assertEquals(1200, run.position)
        assertEquals(2.1, run.hfr, 0.0001)
        assertEquals(listOf(1100 to 2.5, 1200 to 2.1, 1300 to 2.3), run.curve)

        val ui = state(sequenceExtra = extra).toObservatorySessionUi().sequence
        assertEquals(snapshot.sequence.altitudeCurve, ui.altitudeCurve)
        assertEquals(snapshot.sequence.autofocus, ui.autofocus)
    }

    @Test
    fun commandAltitudeValuesAreFiniteAndBounded() {
        val values = Json.parseToJsonElement("""[10.0,"bad",true,null,95.0,-90.0,45.0]""")
            .jsonArray
        assertEquals(listOf(10.0, -90.0, 45.0), parseAltitudeCurve(values))
        assertTrue(parseAltitudeCurve(Json.parseToJsonElement("""[]""").jsonArray).isEmpty())
        assertTrue(parseAltitudeCurve(null).isEmpty())
    }

    @Test
    fun viewerAndReconnectHideAutofocusHistoryAndCurve() {
        val extra = ""","altitudeCurve":[10.0,20.0],
            "autofocus":[{"atMillis":1,"temperatureC":null,"filter":null,"position":100,"hfr":2.0,
                "curve":[{"position":100,"hfr":2.0}]}]"""
        val activeSnap = state(autofocus = sweepAutofocus, sequenceExtra = extra)
            .snapshot!!
        val reconnect = RemoteUiState(
            phase = RemoteConnectionPhase.RECONNECTING,
            role = RemoteWorkspaceRole.CONTROL,
            isController = true,
            snapshot = activeSnap,
            connectedAtMs = 1L
        ).toObservatorySessionUi()
        assertNull(reconnect.sequence.autofocusProgress)
        assertTrue(reconnect.sequence.autofocus.isEmpty())
        assertTrue(reconnect.sequence.altitudeCurve.isEmpty())
        assertFalse(reconnect.canControl)

        val viewerState = state(
            autofocus = sweepAutofocus,
            sequenceExtra = extra,
            activeController = false
        )
        val viewerSnap = viewerState.snapshot!!
        assertNull(viewerSnap.autofocus)
        assertTrue(viewerSnap.sequence.autofocus.isEmpty())
        assertTrue(viewerSnap.sequence.altitudeCurve.isEmpty())
        val viewer = viewerState.toObservatorySessionUi()
        assertNull(viewer.sequence.autofocusProgress)
        assertTrue(viewer.sequence.autofocus.isEmpty())
        assertTrue(viewer.sequence.altitudeCurve.isEmpty())
        assertFalse(viewer.canControl)
    }

    @Test
    fun altitudeRequestIsControllerOnlyAndRejectsInvalidOrStaleSnapshots() {
        val base = state().toObservatorySessionUi()
        val request = assertNotNull(remoteSequenceAltitudeRequest(base))
        assertEquals(5.59, request.raHours, 0.0001)
        assertEquals(-5.4, request.decDegrees, 0.0001)
        assertEquals(31.2, request.siteLatitudeDeg, 0.0001)
        assertEquals(121.5, request.siteLongitudeDeg, 0.0001)
        assertEquals(7, request.revision)
        assertTrue(remoteSequenceAltitudeMatches(base, request))

        val variants = listOf(
            base.copy(control = base.control.copy(isController = false)),
            base.copy(capabilities = base.capabilities.copy(sequence = false)),
            base.copy(phase = ObservatorySessionPhase.RECONNECTING),
            base.copy(baseUrl = "http://other-host:1234"),
            base.copy(mount = base.mount.copy(sessionId = 9999L)),
            base.copy(mount = base.mount.copy(controlEpoch = 5L)),
            base.copy(mount = base.mount.copy(siteLatitudeDeg = null)),
            base.copy(mount = base.mount.copy(siteLatitudeDeg = 91.0)),
            base.copy(mount = base.mount.copy(siteLongitudeDeg = -181.0)),
            base.copy(sequence = base.sequence.copy(revision = 8)),
            base.copy(sequence = base.sequence.copy(raHours = 25.0)),
            base.copy(sequence = base.sequence.copy(decDegrees = 91.0)),
            base.copy(sequence = base.sequence.copy(altitudeCurve = listOf(10.0, 20.0)))
        )
        variants.forEach { variant ->
            assertFalse(remoteSequenceAltitudeMatches(variant, request))
        }
        assertNull(remoteSequenceAltitudeRequest(base.copy(sequence = base.sequence.copy(revision = null))))
        assertNull(remoteSequenceAltitudeRequest(base.copy(sequence = base.sequence.copy(altitudeCurve = listOf(10.0)))))
        assertNull(remoteSequenceAltitudeRequest(base.copy(control = base.control.copy(isController = false))))
        assertNull(remoteSequenceAltitudeRequest(base.copy(capabilities = base.capabilities.copy(sequence = false))))
    }
}
