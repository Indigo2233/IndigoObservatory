package com.indigo.mobileobservatory.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.screens.MountControlScreen
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedMountHoldInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<WorkflowTestActivity>()
    private val events = mutableListOf<String>()
    private var visible by mutableStateOf(true)
    private var state by mutableStateOf(ObservatoryMountUi(
        connected = true, authorized = true, readOnly = false, canManualMove = true, canStop = true,
        sessionId = 7L, controlEpoch = 3L, moveStatus = "initial"
    ))
    private val north get() = compose.onNodeWithTag("mount-move-NORTH")

    @Before
    fun open() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    if (visible) {
                        // Deliberately change the callback instance on every telemetry update.
                        val owner = state.moveStatus
                        MountControlScreen(
                            mount = state,
                            actions = object : ObservatoryMountActions {
                                override fun startManualMove(direction: String) { events.add("+$direction:$owner") }
                                override fun stopManualMove(direction: String) { events.add("-$direction:$owner") }
                                override fun stopMountMotion() { events.add("global") }
                            },
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        )
                    }
                }
            }
        }
        north.performScrollTo().assertIsEnabled().performTouchInput { down(center) }
        assertEvents("+NORTH:initial")
    }

    private fun assertEvents(vararg expected: String) {
        compose.runOnIdle { assertEquals(expected.toList(), events) }
    }

    @Test
    fun feedbackAndPollsKeepOriginalPressUntilUp() {
        repeat(4) { poll ->
            compose.runOnIdle {
                state = state.copy(busy = poll % 2 == 0, moving = true, motion = "manual",
                    manualDirection = "NORTH", moveStatus = "frame $poll", raHours = poll.toDouble())
            }
            assertEvents("+NORTH:initial")
        }
        north.performTouchInput { up() }
        assertEvents("+NORTH:initial", "-NORTH:initial")
    }

    @Test
    fun cancellationReleasesOnce() {
        north.performTouchInput { cancel() }
        assertEvents("+NORTH:initial", "-NORTH:initial")
    }

    @Test
    fun leavingBoundsReleasesBeforeFingerLifts() {
        north.performTouchInput { moveTo(Offset(-10f, center.y)) }
        assertEvents("+NORTH:initial", "-NORTH:initial")
        north.performTouchInput { up() }
        assertEvents("+NORTH:initial", "-NORTH:initial")
    }

    @Test
    fun leavingPageReleasesWithoutUp() {
        compose.runOnIdle { visible = false }
        assertEvents("+NORTH:initial", "-NORTH:initial")
        compose.onRoot().performTouchInput { cancel() }
    }

    @Test
    fun switchingToReadOnlyReleasesEvenBeforeTelemetryShowsMovement() {
        compose.runOnIdle { state = state.copy(readOnly = true) }
        north.assertIsNotEnabled()
        assertEvents("+NORTH:initial", "-NORTH:initial")
        north.performTouchInput { up() }
        assertEvents("+NORTH:initial", "-NORTH:initial")
    }

    @Test
    fun aNewControlEpochCannotInheritTheOldPress() {
        compose.runOnIdle { state = state.copy(controlEpoch = 4L, moveStatus = "new owner") }
        assertEvents("+NORTH:initial", "-NORTH:initial")
        north.performTouchInput { up() }
        assertEvents("+NORTH:initial", "-NORTH:initial")
    }

    @Test
    fun revokingControlWhilePressedDoesNotRestartOnRegrant() {
        compose.runOnIdle { state = state.copy(authorized = false) }
        north.assertIsNotEnabled()
        assertEvents("+NORTH:initial", "-NORTH:initial")
        compose.runOnIdle { state = state.copy(authorized = true, controlEpoch = 4L) }
        north.performTouchInput { up() }
        assertEvents("+NORTH:initial", "-NORTH:initial")
    }
}
