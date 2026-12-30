package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.model.CenteringIssue
import com.indigo.mobileobservatory.ui.model.confirmationTarget
import com.indigo.mobileobservatory.ui.model.pointingSolarBody
import kotlin.test.*

class RemoteAuxiliaryPointingTest {
    private fun state(role: String = "control", controller: Boolean = true, capability: String = AUXILIARY_POINTING) =
        parseStateResponse("""{
            "role":"$role","control":{"isController":$controller,"epoch":3},
            "protocol":{"version":2,"capabilities":["$capability","mount.goto","plate.solve"]},
            "camera":{"state":"Disconnected"},
            "mount":{"state":"Connected","accessMode":"READ_WRITE","capabilities":{"goto":true},
                "auxiliary":{"camera":"finder","revision":"x","primary":{"eyepiece":true,"handoff":true},
                    "secondary":{"eyepiece":false,"handoff":true,"issue":"UNKNOWN"},"pushIssue":"GUIDING"},
                "precisionGoto":{"phase":"SOLVING","auxiliary":{"id":"p","name":"M42","raHours":5.5,
                    "decDegrees":-5.0,"frame":"J2000","secondaryOnly":false,"eyepiece":true,"handoff":true}}},
            "host":{"plateSolve":{"status":"READY","sequence":13,"auxiliaryCamera":"finder",
                "primaryEstimate":{"raDeg":82.5,"decDeg":-5.0,"utcMs":7,"uncertaintyDeg":0.05},
                "pushSample":{"utcMs":7,"altDeg":0.2,"azDeg":-0.7,"separationDeg":0.75,"uncertaintyDeg":0.05}}}
        }""")

    @Test fun activeSeatCanUseAnIndependentGuideWithoutMainCamera() {
        val snapshot = state()
        val session = RemoteUiState(phase = RemoteConnectionPhase.CONNECTED, role = RemoteWorkspaceRole.CONTROL,
            isController = true, snapshot = snapshot)
        val ui = session.toObservatorySessionUi(includePreviews = false)
        assertFalse(ui.camera.connected)
        val source = assertNotNull(ui.mount.auxiliary)
        assertEquals("finder", source.camera)
        assertTrue(source.primary?.handoff == true)
        assertEquals(CenteringIssue.GUIDING, source.pushIssue)
        assertEquals(CenteringIssue.BUSY, source.secondary?.issue)
        assertEquals("M42", ui.mount.auxiliaryProgress?.target?.name)
        assertEquals(-0.7, ui.plateSolve.pushSample?.deltaAzDeg)
        assertEquals(82.5, ui.plateSolve.primaryEstimate?.raDeg)
        assertEquals("finder", ui.plateSolve.auxiliaryCamera)
        assertNull(mapMount(snapshot, session.copy(pointingForeground = false)).auxiliary)
        assertNull(mapMount(snapshot, session.copy(isController = false)).auxiliary)
        assertNull(mapMount(snapshot, session.copy(phase = RemoteConnectionPhase.RECONNECTING)).auxiliary)
    }

    @Test fun finderFrameNeverSeedsMainOpticsOrTurnsIntoALiveFrame() {
        val snapshot = state()
        // Legacy guide metadata may still occupy the generic slot. Do not prefill from it.
        val hints = RemoteSolveHintsInfo(width = 1280, height = 960, binning = 2,
            focalLengthMm = 120.0, pixelSizeUm = 2.4, instrumentName = "finder")
        val exposure = com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame(5.6, -4.0, 3.0, 2.0, 0.0)
        val solve = snapshot.plateSolve.copy(hints = hints, framing = exposure, pushSample = null)
        val seat = RemoteUiState(phase = RemoteConnectionPhase.CONNECTED, role = RemoteWorkspaceRole.CONTROL,
            isController = true, snapshot = snapshot.copy(plateSolve = solve))
        val ui = seat.toObservatorySessionUi(false).plateSolve
        assertEquals(com.indigo.mobileobservatory.ui.model.ObservatorySolveHintsUi(), ui.hints)
        assertEquals(exposure.copy(auxiliary = true, sourceLabel = "finder"), ui.framing)
        assertNull(seat.copy(isController = false).toObservatorySessionUi(false).plateSolve.framing)
        val primary = solve.copy(auxiliaryCamera = null, primaryEstimate = null)
        val normal = seat.copy(snapshot = snapshot.copy(plateSolve = primary)).toObservatorySessionUi(false).plateSolve
        assertEquals(120.0, normal.hints.focalLengthMm)
        assertEquals(2.4, normal.hints.pixelSizeUm)
        assertEquals(exposure, normal.framing)
    }

    @Test fun recoveryUsesOriginalAuxiliaryCoordinatesWithoutWaitingForCaptureName() {
        val routes = RemoteWorkspaceNavigation()
        val target = assertNotNull(state().mount.auxiliaryProgress).target
        routes.openStarMap()
        routes.openPushToTarget(target, auxiliary = true)
        assertEquals(com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination.PUSH_TO_AUXILIARY, routes.stack.current)
        assertEquals(target, routes.pushTarget)
        routes.openTargetLibrary()
        routes.closePage()
        val another = target.copy(name = "Custom", raHours = 7.7)
        routes.selectPushTarget(another)
        assertEquals(another, routes.pushTarget)
        routes.openPushToTarget(target, auxiliary = true)
        assertEquals(target, routes.pushTarget)
        routes.closePage()
        assertNull(routes.stack.current)
        assertNull(routes.pushTarget)
    }

    @Test fun switchingToGuideRecoveryPreservesTheOriginalMainTargetOnBack() {
        val navigation = RemoteWorkspaceNavigation()
        navigation.openStarMap()
        val target = assertNotNull(state().mount.auxiliaryProgress).target
        val guideTarget = target.copy(name = "Custom", raHours = 7.7)
        navigation.openPushToTarget(target)
        navigation.openPushToTarget(guideTarget, auxiliary = true)
        assertEquals(com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination.PUSH_TO_AUXILIARY,
            navigation.stack.current)
        assertEquals(guideTarget, navigation.pushTarget)
        navigation.openMountControls()
        assertEquals("mount", navigation.equipmentKey)
        navigation.closePage()
        assertEquals(guideTarget, navigation.pushTarget)
        navigation.closePage()
        assertEquals(target, navigation.pushTarget)
    }

    @Test fun movingPositionsKeepConsentButFixedMapCentersDoNot() {
        val fixed = assertNotNull(state().mount.auxiliaryProgress).target.copy(
            id = "sky:Moon", name = "Moon", solarBody = pointingSolarBody(emptyList()))
        assertNull(fixed.solarBody)
        assertNotEquals(fixed.confirmationTarget(), fixed.copy(raHours = 4.5).confirmationTarget())
        val moon = fixed.copy(solarBody = pointingSolarBody(listOf("NAME Moon")))
        assertEquals("Moon", moon.solarBody)
        assertEquals(moon.confirmationTarget(), moon.copy(raHours = 4.5).confirmationTarget())
        assertNotEquals(moon.confirmationTarget(), fixed.confirmationTarget())
    }

    @Test fun oldHostsRevokedAndViewCannotSupplySourceOrResults() {
        for (snapshot in listOf(state(capability = "mount.goto"), state(controller = false), state(role = "view"))) {
            assertNull(snapshot.mount.auxiliary)
            assertNull(snapshot.mount.auxiliaryProgress)
            assertNull(snapshot.plateSolve.primaryEstimate)
            assertNull(snapshot.plateSolve.pushSample)
        }
        assertNull(parseAuxiliaryPointing("""{"camera":"guide"}"""))
        assertNull(parseAuxiliaryPush("""{"altDeg":1234}"""))
    }
}
