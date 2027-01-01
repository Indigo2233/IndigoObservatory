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
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteWorkspaceProjectionTest {
    @Test
    fun historyRevisionsRefreshOnlyTheListWhileRunAndCountStillReachTheWorkspace() {
        val host = RemoteSnapshot(
            role = RemoteWorkspaceRole.CONTROL, capabilities = setOf("sequence.history"),
            control = RemoteControlInfo(held = true, isController = true, epoch = 8),
            sequence = RemoteSequenceInfo(phase = "running", revision = 7)
        )
        fun state(run: String, count: Int, revision: Long) = RemoteUiState(
            phase = RemoteConnectionPhase.CONNECTED, role = host.role, isController = true,
            snapshot = host.copy(sequence = host.sequence.copy(archive = SequenceArchiveInfo(run, count, revision)))
        )
        val source = MutableStateFlow(state("first", 36, 1))
        val scope = CoroutineScope(Dispatchers.Unconfined)
        var mappings = 0
        val revisions = mutableListOf<Long?>()
        val workspace = source.selectRemote(RemoteUiState::workspaceInput).onEach { mappings++ }.launchIn(scope)
        val history = source.selectRemote(RemoteUiState::activeSequenceHistory)
            .onEach { revisions.add(it?.revision) }.launchIn(scope)
        try {
            source.value = state("first", 36, 2)
            source.value = state("first", 36, 3)
            assertEquals(1, mappings)
            assertEquals(listOf<Long?>(1L, 2L, 3L), revisions)
            assertEquals(7, source.value.workspaceInput().snapshot?.sequence?.revision)
            source.value = state("first", 37, 4)
            assertEquals(2, mappings)
            source.value = state("second", 37, 1)
            assertEquals(3, mappings)
            assertEquals("second", source.value.workspaceInput().snapshot?.sequence?.archive?.run)
            val current = source.value
            val foreground = current.workspaceInput().toObservatorySessionUi().media
            val background = current.copy(pointingForeground = false).workspaceInput().toObservatorySessionUi().media
            assertTrue(foreground.foreground)
            assertFalse(background.foreground)
            assertEquals(foreground, background.copy(foreground = true))
            val snapshot = requireNotNull(current.snapshot)
            // A system document picker can temporarily cover the workspace.
            // Keep the same run, but don't send late measurement updates to the root.
            source.value = current.copy(pointingForeground = false)
            assertEquals(snapshot.sequence.archive, source.value.activeSequenceHistory())
            assertEquals(current.workspaceInput().snapshot, source.value.workspaceInput().snapshot)
            source.value = current
            assertEquals(listOf<Long?>(1L, 2L, 3L, 4L, 1L), revisions)
            listOf(
                current.copy(isController = false), current.copy(role = RemoteWorkspaceRole.VIEW),
                current.copy(phase = RemoteConnectionPhase.RECONNECTING),
                current.copy(snapshot = snapshot.copy(capabilities = emptySet())),
                current.copy(snapshot = snapshot.copy(control = snapshot.control.copy(isController = false)))
            ).forEach {
                assertNull(it.workspaceInput().snapshot?.sequence?.archive)
                assertNull(it.activeSequenceHistory())
            }
            source.value = current.copy(isController = false)
            assertNull(revisions.last())
        } finally {
            workspace.cancel()
            history.cancel()
        }
    }

    @Test
    fun onlyTheOwnersGrantScopesNavigationButEveryoneSeesTheOccupiedSeat() {
        for (role in listOf(RemoteWorkspaceRole.CONTROL, RemoteWorkspaceRole.VIEW)) {
            val seat = RemoteControlInfo(held = true, isController = false, epoch = 8)
            val host = RemoteSnapshot(role = role, control = seat)
            val observer = RemoteUiState(
                phase = RemoteConnectionPhase.CONNECTED, role = role, connectedAtMs = 1,
                snapshot = host, controlHeld = true
            )
            val changed = observer.copy(snapshot = host.copy(control = seat.copy(epoch = 9)))
            assertEquals(observer.workspaceInput(), changed.workspaceInput())
            assertEquals(9L, changed.snapshot?.control?.epoch)
            val expired = observer.copy(controlHeld = false,
                snapshot = host.copy(control = seat.copy(held = false, epoch = 10)))
            assertFalse(expired.workspaceInput().snapshot!!.control.held)
            assertEquals(observer.workspaceInput().snapshot!!.control.epoch, expired.workspaceInput().snapshot!!.control.epoch)
            assertEquals(role == RemoteWorkspaceRole.CONTROL, expired.workspaceInput().canClaimControl)
        }
    }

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
