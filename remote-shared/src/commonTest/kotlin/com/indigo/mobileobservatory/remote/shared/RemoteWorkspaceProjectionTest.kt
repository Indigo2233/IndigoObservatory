package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.guide.GuideVisuals
import com.indigo.mobileobservatory.guide.GuideHistoryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteWorkspaceProjectionTest {
    @Test
    fun pollingHeartbeatAndPreviewMetadataDoNotRebuildTheWorkspace() {
        val snapshot = RemoteSnapshot(
            role = RemoteWorkspaceRole.CONTROL,
            control = RemoteControlInfo(held = true, isController = true, epoch = 8)
        )
        val source = MutableStateFlow(RemoteUiState(
            phase = RemoteConnectionPhase.CONNECTED, role = snapshot.role,
            snapshot = snapshot, isController = true, connectedAtMs = 1
        ))
        var mapped = 0
        var updates = 0
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val raw = source.onEach { updates++ }.launchIn(scope)
        val screen = source.selectRemote(RemoteUiState::workspaceInput).onEach {
            it.toObservatorySessionUi(includePreviews = false)
            mapped++
        }.launchIn(scope)
        try {
            repeat(120) { i ->
                val tick = i.toLong() + 1
                source.value = source.value.copy(
                    snapshot = snapshot.copy(
                        serverTime = "t$tick",
                        control = snapshot.control.copy(expiresAt = "e$tick"),
                        guide = snapshot.guide.copy(visuals = GuideVisuals(
                            history = listOf(GuideHistoryPoint(tick, tick.toFloat(), 0f))
                        )),
                        frames = RemoteFramesInfo(tick, tick, tick)
                    ),
                    lastUpdatedAtMs = tick,
                    feedback = RemoteFeedback(false, "notice", tick),
                    mediaPreview = RemoteMediaPreview("f$tick", "preview", "JPEG")
                )
            }
            assertEquals(121, updates)
            assertEquals(1, mapped)
            assertEquals(120L, source.value.lastUpdatedAtMs)
            assertEquals("e120", source.value.snapshot?.control?.expiresAt)
            source.value = source.value.copy(snapshot = snapshot.copy(camera = RemoteCameraInfo(state = "Connected")))
            assertEquals(2, mapped)
            val changed = source.value.snapshot!!
            source.value = source.value.copy(snapshot = changed.copy(control = changed.control.copy(epoch = 9)))
            assertEquals(3, mapped)
            assertTrue(source.value.workspaceInput().toObservatorySessionUi().canControl)
            source.value = source.value.copy(phase = RemoteConnectionPhase.RECONNECTING)
            assertEquals(4, mapped)
            assertFalse(source.value.canControl)
            assertFalse(source.value.workspaceInput().toObservatorySessionUi().canControl)
            source.value = source.value.copy(phase = RemoteConnectionPhase.CONNECTED, isController = false)
            assertEquals(5, mapped)
            assertFalse(source.value.workspaceInput().toObservatorySessionUi().canControl)
        } finally {
            raw.cancel()
            screen.cancel()
        }
    }
}
