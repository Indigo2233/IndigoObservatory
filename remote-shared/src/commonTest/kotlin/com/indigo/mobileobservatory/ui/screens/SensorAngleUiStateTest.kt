package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.astro.SensorAngleConfiguration
import com.indigo.mobileobservatory.ui.model.ObservatoryControlUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class SensorAngleUiStateTest {
    private fun session() = ObservatorySessionUi(
        phase = ObservatorySessionPhase.CONNECTED,
        baseUrl = "https://host.example",
        role = ObservatoryRole.CONTROL,
        control = ObservatoryControlUi(role = ObservatoryRole.CONTROL, isController = true),
        mount = ObservatoryMountUi(sessionId = 7L, controlEpoch = 11L)
    )

    @Test
    fun authorityKeyInvalidatesOnControlEpochAndMountSessionChanges() {
        val base = session()
        val key = sensorAngleAuthorityKey(base)
        assertEquals(key, sensorAngleAuthorityKey(base.copy()))
        assertNotEquals(key, sensorAngleAuthorityKey(base.copy(mount = base.mount.copy(controlEpoch = 12L))))
        assertNotEquals(key, sensorAngleAuthorityKey(base.copy(mount = base.mount.copy(sessionId = 8L))))
        assertNotEquals(
            key,
            sensorAngleAuthorityKey(base.copy(control = base.control.copy(isController = false)))
        )
        assertNotEquals(
            key,
            sensorAngleAuthorityKey(base.copy(control = base.control.copy(heldByOther = true)))
        )
    }

    @Test
    fun rotatorConnectionTransitionRebuildsMechanicalAngleInput() {
        val configuration = SensorAngleConfiguration(offsetDeg = 12.0, reversed = true)
        val disconnected = sensorAngleUiInput(
            hasSelectedTarget = true,
            skyPositionAngleText = "90",
            configuration = configuration,
            rotatorConnected = false,
            rotatorAngleDegrees = 42.5,
            solvedSkyPositionAngleDeg = 88.0
        )
        val reconnected = sensorAngleUiInput(
            hasSelectedTarget = true,
            skyPositionAngleText = "90",
            configuration = configuration,
            rotatorConnected = true,
            rotatorAngleDegrees = 42.5,
            solvedSkyPositionAngleDeg = 88.0
        )
        assertNull(disconnected?.mechanicalAngleDeg)
        assertEquals(42.5, reconnected?.mechanicalAngleDeg ?: 0.0, 0.0)
        assertNotEquals(disconnected, reconnected)
        assertNull(
            sensorAngleUiInput(
                hasSelectedTarget = false,
                skyPositionAngleText = "90",
                configuration = configuration,
                rotatorConnected = true,
                rotatorAngleDegrees = 42.5,
                solvedSkyPositionAngleDeg = 88.0
            )
        )
    }
}
