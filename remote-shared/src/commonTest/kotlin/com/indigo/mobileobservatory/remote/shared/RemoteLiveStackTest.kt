package com.indigo.mobileobservatory.remote.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteLiveStackTest {
    @Test fun preservesTargetLockAndPendingResultForControllerAndLegacyDefaults() {
        val snapshot = parseStateResponse(
            """{"role":"control","control":{"isController":true,"epoch":3},
                "protocol":{"version":2,"capabilities":["stack.start","stack.target.set"]},
                "stack":{"phase":"PAUSED","target":"PLANETARY","generation":42,"targetLocked":true,
                  "hasResult":true,"accepted":13,"reason":"capture_limit_reached"},
                "frames":{"preferred":"main","main":83,"stack":5}}"""
        )
        val state = RemoteUiState(
            phase = RemoteConnectionPhase.CONNECTED, snapshot = snapshot,
            role = RemoteWorkspaceRole.CONTROL, isController = true
        ).toObservatorySessionUi()
        assertTrue(state.stack.targetLocked)
        assertTrue(state.stack.hasResult)
        assertEquals("PLANETARY", state.stack.target)
        assertEquals(42L, state.stack.generation)
        assertEquals(13, state.stack.accepted)
        assertEquals("capture_limit_reached", state.stack.reason)
        val legacy = parseStateResponse("""{"role":"view","stack":{"phase":"EMPTY"}}""").stack
        assertFalse(legacy.targetLocked)
        assertFalse(legacy.hasResult)
    }

    @Test fun targetChangeNeverImpliesConsentToDiscard() {
        val initial = RemoteCommands.setLiveStackTarget("deep_sky")
        assertEquals("stack.target.set", initial.str("type"))
        assertEquals("DEEP_SKY", initial.str("target"))
        assertEquals(false, initial.bool("resetConfirmed"))
        val confirmed = RemoteCommands.setLiveStackTarget("deep_sky", resetConfirmed = true)
        assertEquals(true, confirmed.bool("resetConfirmed"))
    }
}
