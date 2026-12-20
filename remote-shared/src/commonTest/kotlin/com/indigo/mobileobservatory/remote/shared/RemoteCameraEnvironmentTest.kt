package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.model.ObservatoryCameraEnvironmentUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteCameraEnvironmentTest {
    @Test
    fun parsesEnvironmentAndClampsLevelsToSupportedRange() {
        val snapshot = parseStateResponse(ENVIRONMENT_STATE)
        assertTrue(snapshot.supports("camera.environment"))
        val environment = snapshot.accessories.environment
        assertTrue(environment.heaterSupported)
        assertEquals(5, environment.heaterMaxLevel)
        assertEquals(5, environment.heaterLevel)
        assertTrue(environment.heaterAvailable)
        assertTrue(environment.fanSupported)
        assertEquals(4, environment.fanMaxLevel)
        assertEquals(0, environment.fanLevel)
        assertTrue(environment.fanAvailable)
        assertTrue(environment.available)
    }

    @Test
    fun missingEnvironmentKeepsControlsUnavailable() {
        val snapshot = parseStateResponse(
            """{"ok":true,"role":"control","protocol":{"version":2,"minimumClientVersion":2,"capabilities":["camera.environment"]}}"""
        )
        val environment = snapshot.accessories.environment
        assertFalse(environment.heaterSupported)
        assertFalse(environment.fanSupported)
        assertFalse(environment.available)
        assertEquals(0, environment.heaterMaxLevel)
        assertEquals(0, environment.fanMaxLevel)
    }

    @Test
    fun sharedCameraMapsEnvironmentOnlyWhenHostSupportsIt() {
        val snapshot = parseStateResponse(ENVIRONMENT_STATE)
        val state = RemoteUiState(
            phase = RemoteConnectionPhase.CONNECTED,
            role = RemoteWorkspaceRole.CONTROL,
            isController = true,
            snapshot = snapshot
        )
        val ui = state.toObservatorySessionUi()
        assertTrue(ui.capabilities.cameraEnvironment)
        assertTrue(ui.camera.environment.heaterAvailable)
        assertEquals(5, ui.camera.environment.heaterLevel)
        assertEquals(5, ui.camera.environment.heaterMaxLevel)
        assertTrue(ui.camera.environment.fanAvailable)
        assertEquals(0, ui.camera.environment.fanLevel)
        assertEquals(4, ui.camera.environment.fanMaxLevel)

        val oldHost = state.copy(snapshot = snapshot.copy(capabilities = emptySet()))
            .toObservatorySessionUi()
        assertFalse(oldHost.capabilities.cameraEnvironment)
        assertFalse(oldHost.camera.environment.available)
        assertEquals(0, oldHost.camera.environment.heaterMaxLevel)
        assertEquals(0, oldHost.camera.environment.fanMaxLevel)
    }

    @Test
    fun environmentControlsRequireSupportedChannelWithPositiveRange() {
        val unavailable = ObservatoryCameraEnvironmentUi(
            heaterSupported = true,
            heaterMaxLevel = 0,
            fanSupported = true,
            fanMaxLevel = 0
        )
        assertFalse(unavailable.heaterAvailable)
        assertFalse(unavailable.fanAvailable)
        assertFalse(unavailable.available)

        val fanOnly = ObservatoryCameraEnvironmentUi(
            heaterSupported = false,
            fanSupported = true,
            fanMaxLevel = 1
        )
        assertFalse(fanOnly.heaterAvailable)
        assertTrue(fanOnly.fanAvailable)
        assertTrue(fanOnly.available)
    }

    private companion object {
        const val ENVIRONMENT_STATE = """
            {
              "ok": true,
              "role": "control",
              "protocol": {
                "version": 2,
                "minimumClientVersion": 2,
                "capabilities": ["camera.environment"]
              },
              "control": {"held": true, "isController": true, "epoch": 1},
              "accessories": {
                "environment": {
                  "heaterSupported": true,
                  "heaterLevel": 7,
                  "heaterMaxLevel": 5,
                  "fanSupported": true,
                  "fanLevel": -3,
                  "fanMaxLevel": 4
                }
              }
            }
        """
    }
}
