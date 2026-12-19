package com.indigo.mobileobservatory.ui

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.remote.shared.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RemoteRecompositionInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<WorkflowTestActivity>()

    @Test fun heartbeatAndRealBitmapsSkipWorkspaceButBusinessChangesRecompose() {
        val snapshot = RemoteSnapshot(role = RemoteWorkspaceRole.CONTROL,
            control = RemoteControlInfo(held = true, isController = true, epoch = 42))
        val source = MutableStateFlow(RemoteUiState(phase = RemoteConnectionPhase.CONNECTED,
            role = snapshot.role, snapshot = snapshot, isController = true, connectedAtMs = 1))
        var compositions = 0
        var mappings = 0
        var authorized = false
        compose.setContent {
            val input by source.collectWorkspaceInput()
            val session = remember(input) {
                mappings++
                input.toObservatorySessionUi(includePreviews = false)
            }
            SideEffect {
                compositions++
                authorized = session.canControl
            }
        }
        fun update(edit: (RemoteUiState) -> RemoteUiState) {
            compose.runOnIdle { source.value = edit(source.value) }
            compose.waitForIdle()
        }
        repeat(24) { index ->
            update { current ->
                val tick = index + 1L
                val frame = RemotePreviewImage("main", tick, ImageBitmap(8, 8), tick)
                current.copy(
                    snapshot = snapshot.copy(serverTime = "t$tick",
                        control = snapshot.control.copy(expiresAt = "e$tick"),
                        frames = RemoteFramesInfo(tick, tick, tick)),
                    lastUpdatedAtMs = tick,
                    preview = frame, guidePreview = frame.copy(kind = "guide"),
                    feedback = RemoteFeedback(false, "f$tick", tick),
                    mediaPreview = RemoteMediaPreview("m$tick", "frame", "JPEG", frame.bitmap)
                )
            }
        }
        assertEquals(1, compositions)
        assertEquals(1, mappings)
        assertEquals(true, authorized)
        update { it.copy(snapshot = snapshot.copy(camera = RemoteCameraInfo(state = "Connected"))) }
        assertEquals(2, compositions)
        update { it.copy(phase = RemoteConnectionPhase.RECONNECTING) }
        assertEquals(false, authorized)
        assertEquals(3, compositions)
        assertEquals(3, mappings)
    }
}
