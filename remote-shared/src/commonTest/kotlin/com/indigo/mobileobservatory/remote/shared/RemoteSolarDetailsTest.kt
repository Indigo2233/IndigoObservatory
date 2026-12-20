package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.solar.SolarSlitMode
import com.indigo.mobileobservatory.solar.SolarSlitStatus
import com.indigo.mobileobservatory.solar.SolarTrialDetails
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteSolarDetailsTest {
    @Test
    fun controllerSeesHostPairingAndSlitDowngradeButViewerNeverGetsCachedData() {
        val snapshot = parseStateResponse("""
            {
              "role":"control", "control":{"isController":true,"held":true},
              "protocol":{"capabilities":["solar.scan"]},
              "mount":{"canSolarSweep":true},
              "host":{"solarScan":{
                "phase":"COMPLETED", "slitMode":"AUTO", "appTimedRepeat":true,
                "paired":true, "slitModeBlocksRepeat":true, "hasRequiredDispersion":true,
                "pairOffsetWestArcsec":45.5, "pairOffsetNorthArcsec":30.0,
                "trials":[{"direction":"WEST", "motionMs":9876, "leftMargin":5, "rightMargin":7},
                          {"direction":"EAST","motionMs":9234, "leftMargin":6, "rightMargin":4}],
                "slitTracking":{"requested":"AUTO","effective":"MONITOR","downgradedAtLeg":1,
                                "downgradeReason":"UNSTABLE"},
                "slitHistory":[{"direction":"A_TO_B","status":"UNSTABLE","leg":1,
                                "referencePx":[1.0,null,3.0],"measuredPx":[1.5,2.0,3.0],
                                "samples":2,"sourceName":"private.ser"}]
              }}
            }
        """.trimIndent())
        val state = RemoteUiState(
            phase = RemoteConnectionPhase.CONNECTED, role = RemoteWorkspaceRole.CONTROL,
            isController = true, snapshot = snapshot
        )
        val details = state.toObservatorySessionUi().solarScan.details
        assertTrue(details.canSolarSweep && details.paired && details.hasRequiredDispersion)
        assertTrue(details.appTimedRepeat && details.slitModeBlocksRepeat)
        assertEquals(45.5, details.pairOffsetWestArcsec)
        assertEquals(MountDirection.WEST, details.trials[0].direction)
        assertEquals(9234L, details.trials[1].motionMs)
        assertEquals(SolarSlitMode.MONITOR, details.slitTracking?.effective)
        assertEquals(SolarSlitStatus.UNSTABLE, details.slitTracking?.downgradeReason)
        assertEquals(listOf(1.0, null, 3.0), details.slitHistory.single().referencePx)
        assertEquals("private.ser", details.slitHistory.single().sourceName)
        listOf(
            state.copy(isController = false),
            state.copy(role = RemoteWorkspaceRole.VIEW),
            state.copy(snapshot = snapshot.copy(role = RemoteWorkspaceRole.VIEW)),
            state.copy(snapshot = snapshot.copy(control = snapshot.control.copy(isController = false)))
        ).forEach { inactive ->
            assertEquals(SolarTrialDetails(), inactive.toObservatorySessionUi().solarScan.details)
        }
    }

    @Test
    fun solarControlsMatchHostCommandNamesAndRetainSerUnlessConfirmed() {
        val test = RemoteCommands.solarTestMountMotion("west")
        assertEquals("solar.mountTest", test.str("type"))
        assertEquals("WEST", test.str("direction"))
        assertEquals("solar.trial.finish", RemoteCommands.solarFinishTrial().str("type"))
        val keep = RemoteCommands.solarStartReciprocating(4)
        assertEquals("solar.reciprocating.start", keep.str("type"))
        assertEquals(4, keep.integer("count"))
        assertFalse(keep.bool("deleteSerAfterReconstruction")!!)
        assertTrue(RemoteCommands.solarStartReciprocating(2, true).bool("deleteSerAfterReconstruction")!!)
    }
}
