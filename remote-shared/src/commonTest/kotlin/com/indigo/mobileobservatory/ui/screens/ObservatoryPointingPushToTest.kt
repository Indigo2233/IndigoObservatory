package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraUi
import com.indigo.mobileobservatory.ui.model.ObservatoryCapabilities
import com.indigo.mobileobservatory.ui.model.ObservatoryControlUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryPlateSolveUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRecordingUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatorySolveHintsUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTaskActions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ObservatoryPointingPushToTest {
    private data class SolveCall(
        val focalLengthMm: Double?,
        val pixelSizeUm: Double?,
        val blindFallback: Boolean,
        val searchRadiusDeg: Double?,
        val useMountHint: Boolean
    )

    private class RecordingTasks : ObservatoryTaskActions {
        val calls = mutableListOf<SolveCall>()

        override fun captureAndSolveCurrentFrame(
            focalLengthMm: Double?,
            pixelSizeUm: Double?,
            fovHeightDeg: Double?,
            fovWidthDeg: Double?,
            blindFallback: Boolean,
            searchRadiusDeg: Double?,
            useMountHint: Boolean
        ) {
            calls += SolveCall(focalLengthMm, pixelSizeUm, blindFallback, searchRadiusDeg, useMountHint)
        }
    }

    private class RejectingPushToTasks : ObservatoryTaskActions {
        override fun captureAndSolveCurrentFrameForPushTo(
            focalLengthMm: Double?,
            pixelSizeUm: Double?,
            blindFallback: Boolean,
            searchRadiusDeg: Double?,
            useMountHint: Boolean,
            onStarted: (Long) -> Unit,
            onUnconfirmed: (String?) -> Unit
        ) {
            onUnconfirmed(null)
        }
    }

    private fun session(
        connected: Boolean = true,
        canControl: Boolean = true,
        plateSolve: Boolean = true,
        cameraConnected: Boolean = true,
        status: String = "IDLE",
        recording: Boolean = false,
        mountConnected: Boolean = true,
        hints: ObservatorySolveHintsUi = ObservatorySolveHintsUi(
            focalLengthMm = 430.0,
            pixelSizeUm = 3.76
        )
    ) = ObservatorySessionUi(
        phase = if (connected) ObservatorySessionPhase.CONNECTED else ObservatorySessionPhase.DISCONNECTED,
        role = ObservatoryRole.CONTROL,
        control = ObservatoryControlUi(
            role = ObservatoryRole.CONTROL,
            isController = canControl,
            canClaim = !canControl
        ),
        capabilities = ObservatoryCapabilities(plateSolve = plateSolve),
        camera = ObservatoryCameraUi(
            connected = cameraConnected,
            recording = ObservatoryRecordingUi(active = recording)
        ),
        mount = ObservatoryMountUi(connected = mountConnected, canReadCoordinates = mountConnected),
        plateSolve = ObservatoryPlateSolveUi(status = status, hints = hints)
    )

    @Test
    fun solveGateReportsReadOnlyDisconnectedAndHostCapabilityReasons() {
        assertEquals(ObservatorySolveBlocker.DISCONNECTED, session(connected = false).solveBlocker())
        assertEquals(ObservatorySolveBlocker.READ_ONLY, session(canControl = false).solveBlocker())
        assertEquals(ObservatorySolveBlocker.UNSUPPORTED, session(plateSolve = false).solveBlocker())
        assertEquals(ObservatorySolveBlocker.NO_CAMERA, session(cameraConnected = false).solveBlocker())
        assertEquals(ObservatorySolveBlocker.BUSY, session(status = "SOLVING").solveBlocker())
        assertEquals(ObservatorySolveBlocker.RECORDING, session(recording = true).solveBlocker())
        assertNull(session().solveBlocker())
    }

    @Test
    fun pushToPositionFormatsNumbersBeforeResourceSubstitution() {
        assertEquals(
            "5.588" to "-5.39",
            observatoryPushToPositionArguments(83.82, -5.391)
        )
        assertEquals(
            "0.000" to "0.00",
            observatoryPushToPositionArguments(0.0, 0.0)
        )
        assertNull(observatoryPushToPositionArguments(null, 1.0))
        assertNull(observatoryPushToPositionArguments(1.0, null))
    }

    @Test
    fun currentFrameSolveUsesHostArgumentsAndRefusesBlockedSessions() {
        val tasks = RecordingTasks()
        val actions = ObservatoryActions(tasks = tasks)
        val state = session()
        actions.requestCurrentFrameSolve(
            state = state,
            focalLengthMm = null,
            pixelSizeUm = null,
            blindFallback = true,
            searchRadiusDeg = 25.0
        )
        assertEquals(
            listOf(SolveCall(430.0, 3.76, true, 25.0, true)),
            tasks.calls
        )

        actions.requestCurrentFrameSolve(session(canControl = false))
        actions.requestCurrentFrameSolve(session(connected = false))
        actions.requestCurrentFrameSolve(session(plateSolve = false))
        actions.requestCurrentFrameSolve(session(cameraConnected = false))
        actions.requestCurrentFrameSolve(session(status = "SOLVING"))
        actions.requestCurrentFrameSolve(session(recording = true))
        assertEquals(1, tasks.calls.size)
    }

    @Test
    fun blockedOrUnconfirmedRequestsReachTheCallerInsteadOfStayingPending() {
        val tasks = RecordingTasks()
        val actions = ObservatoryActions(tasks = tasks)
        var blocked = false
        actions.requestCurrentFrameSolve(
            state = session(canControl = false),
            onUnconfirmed = { blocked = true }
        )
        assertEquals(0, tasks.calls.size)
        assertTrue(blocked)

        var unconfirmed = false
        ObservatoryActions(tasks = RejectingPushToTasks()).requestCurrentFrameSolve(
            state = session(),
            onUnconfirmed = { unconfirmed = true }
        )
        assertTrue(unconfirmed)
    }

    @Test
    fun trackerRejectsStaleReadyResultsAndOnlySettlesOnItsOwnSequence() {
        val tracker = ObservatoryPushToRequestTracker()
        assertFalse(tracker.matches(7L, "READY"))

        val first = tracker.begin()
        assertTrue(tracker.pending)
        tracker.dispatched(first, 7L)
        tracker.observe(6L, "READY")
        assertTrue(tracker.pending)
        assertFalse(tracker.matches(6L, "READY"))

        tracker.observe(7L, "SOLVING")
        assertTrue(tracker.pending)
        tracker.observe(7L, "READY")
        assertFalse(tracker.pending)
        assertTrue(tracker.matches(7L, "READY"))
        assertFalse(tracker.matches(8L, "READY"))

        val second = tracker.begin()
        assertFalse(tracker.matches(7L, "READY"))
        tracker.dispatched(second, 8L)
        tracker.fail(second, ObservatoryPushToFailure.UNCONFIRMED, "host error")
        assertFalse(tracker.pending)
        assertEquals("host error", tracker.failureMessage)
        assertEquals(ObservatoryPushToFailure.UNCONFIRMED, tracker.failure)
        assertFalse(tracker.matches(8L, "READY"))
    }

    @Test
    fun trackerHandlesSupersededTimeoutScopeAndControlLoss() {
        val scope = ObservatoryPushToScope(1L, 4L, 9, "M42|M42")
        val superseded = ObservatoryPushToRequestTracker(scope)
        val first = superseded.begin()
        superseded.dispatched(first, 11L)
        superseded.observe(12L, "READY")
        assertFalse(superseded.pending)
        assertEquals(ObservatoryPushToFailure.SUPERSEDED, superseded.failure)
        assertFalse(superseded.matches(12L, "READY"))

        val timedOut = ObservatoryPushToRequestTracker(scope)
        val second = timedOut.begin()
        timedOut.dispatched(second, 13L)
        timedOut.timeout(second)
        assertEquals(ObservatoryPushToFailure.TIMEOUT, timedOut.failure)
        timedOut.observe(13L, "READY")
        assertFalse(timedOut.matches(13L, "READY"))

        val lost = ObservatoryPushToRequestTracker(scope)
        val third = lost.begin()
        lost.dispatched(third, 14L)
        lost.invalidate()
        assertEquals(ObservatoryPushToFailure.LOST_CONTROL, lost.failure)
        lost.observe(14L, "READY")
        assertFalse(lost.matches(14L, "READY"))

        val settled = ObservatoryPushToRequestTracker(scope)
        val fourth = settled.begin()
        settled.dispatched(fourth, 15L)
        settled.observe(15L, "READY")
        assertTrue(settled.matches(15L, "READY"))
        assertTrue(settled.acceptsScope(scope))
        assertFalse(settled.acceptsScope(scope.copy(controlEpoch = 5L)))
        assertFalse(ObservatoryPushToRequestTracker(scope.copy(pageId = 10)).matches(15L, "READY"))
    }
}
