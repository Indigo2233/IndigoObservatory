package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.remote.RemoteHostPhase
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcast
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcastConfig
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcastState
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcastStatus
import com.indigo.mobileobservatory.remote.RemoteLiveSourceMode
import com.indigo.mobileobservatory.remote.RemoteObservatoryState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLiveBroadcastSettingsAdapterTest {
    private val controlUrl =
        "http://192.168.1.20:37821/session?token=control-secret"
    private val viewUrl =
        "http://192.168.1.20:37821/session?token=view-secret"

    @Test
    fun sourceModesAndDraftMapBothWays() {
        RemoteLiveSourceMode.entries.forEach { mode ->
            assertEquals(mode, mode.toUiSourceMode().toHostSourceMode())
        }
        val host = RemoteLiveBroadcastConfig(
            sourceMode = RemoteLiveSourceMode.COMPARE,
            title = "M42",
            objectType = "Nebula",
            distance = "1,350 ly",
            description = "Line 1\nLine 2",
            showViewerCount = true,
            showStackStats = true,
            allowSavePreview = true
        )
        val draft = host.toUiDraft()
        assertEquals(RemoteLiveBroadcastSourceMode.COMPARE, draft.sourceMode)
        assertEquals(host.title, draft.title)
        assertEquals(host.objectType, draft.objectType)
        assertEquals(host.distance, draft.distance)
        assertEquals(host.description, draft.description)
        assertTrue(draft.showViewerCount)
        assertTrue(draft.showStackStats)
        assertTrue(draft.allowSavePreview)
        assertEquals(host, draft.toHostConfig())
    }

    @Test
    fun startSubmissionUsesBoundedNormalizedHostConfig() {
        val draft = RemoteLiveBroadcastDraft(
            sourceMode = RemoteLiveBroadcastSourceMode.STACK,
            title = "  M42  ",
            objectType = "  Nebula  ",
            distance = "  1,350 ly  ",
            description = "  First line\n  second line  ",
            showViewerCount = true,
            showStackStats = true,
            allowSavePreview = true
        )
        val config = checkNotNull(normalizedRemoteLiveHostConfig(draft))
        assertEquals(RemoteLiveSourceMode.STACK, config.sourceMode)
        assertEquals("M42", config.title)
        assertEquals("Nebula", config.objectType)
        assertEquals("1,350 ly", config.distance)
        assertEquals("First line\n  second line", config.description)

        assertNull(
            normalizedRemoteLiveHostConfig(
                RemoteLiveBroadcastDraft(title = "T".repeat(REMOTE_LIVE_TITLE_MAX + 1))
            )
        )
        assertNull(
            normalizedRemoteLiveHostConfig(
                RemoteLiveBroadcastDraft(
                    objectType = "O".repeat(REMOTE_LIVE_OBJECT_TYPE_MAX + 1)
                )
            )
        )
        assertNull(
            normalizedRemoteLiveHostConfig(
                RemoteLiveBroadcastDraft(distance = "D".repeat(REMOTE_LIVE_DISTANCE_MAX + 1))
            )
        )
        assertNull(
            normalizedRemoteLiveHostConfig(
                RemoteLiveBroadcastDraft(
                    description = "D".repeat(REMOTE_LIVE_DESCRIPTION_MAX + 1)
                )
            )
        )
        val bounded = RemoteLiveBroadcastDraft(
            title = "  " + "T".repeat(REMOTE_LIVE_TITLE_MAX + 5)
        ).bounded()
        assertNotNull(normalizedRemoteLiveHostConfig(bounded))
        assertEquals(REMOTE_LIVE_TITLE_MAX, bounded.title.length)
    }

    @Test
    fun watchUrlUsesExistingLinkOriginPortAndEncodesCode() {
        assertEquals(
            "http://192.168.1.20:37821",
            remoteLiveWatchOrigin(controlUrl, viewUrl)
        )
        assertEquals(
            "http://192.168.1.20:37821/live?code=watch-code-1",
            remoteLiveWatchUrl(controlUrl, viewUrl, "watch-code-1")
        )
        assertEquals(
            "http://192.168.1.20:37821/live?code=watch-code-1",
            remoteLiveWatchUrl(null, viewUrl, "watch-code-1")
        )
        assertEquals(
            "http://host:80/live?code=a%2Fb%3Fc",
            remoteLiveWatchUrl("http://host:80/session", null, "a/b?c")
        )
        assertFalse(remoteLiveWatchUrl(controlUrl, null, "watch-code-1")!!.contains("secret"))
        assertFalse(remoteLiveWatchUrl(null, viewUrl, "watch-code-1")!!.contains("secret"))
        assertNull(remoteLiveWatchUrl("file:///session", null, "code"))
        assertNull(remoteLiveWatchUrl("javascript:alert(1)", null, "code"))
        assertNull(remoteLiveWatchUrl("http://host/session", null, " "))
        assertNull(remoteLiveWatchUrl("http://host/session", null, "bad code"))
        assertNull(remoteLiveWatchUrl(null, null, "code"))

        val viaViewLink = mapRemoteLiveBroadcastUiState(
            backend = RemoteLiveBroadcastState(
                status = RemoteLiveBroadcastStatus.LIVE,
                watchCode = "watch-code-1"
            ),
            draft = RemoteLiveBroadcastDraft(),
            controlUrl = null,
            viewUrl = viewUrl
        )
        assertEquals(
            "http://192.168.1.20:37821/live?code=watch-code-1",
            viaViewLink.watchUrl
        )
        val withoutOrigin = mapRemoteLiveBroadcastUiState(
            backend = RemoteLiveBroadcastState(
                status = RemoteLiveBroadcastStatus.LIVE,
                watchCode = "watch-code-1"
            ),
            draft = RemoteLiveBroadcastDraft(),
            controlUrl = null,
            viewUrl = null
        )
        assertNull(withoutOrigin.watchUrl)
        assertNull(withoutOrigin.visibleWatchUrl)
    }

    @Test
    fun draftUpdateWritesConfigWithoutStartingOrGeneratingAWatchCode() {
        val live = RemoteLiveBroadcast(
            clock = { 1_000L },
            watchCodeFactory = { "not-used" }
        )
        live.updateConfig(
            RemoteLiveBroadcastDraft(
                sourceMode = RemoteLiveBroadcastSourceMode.COMPARE,
                title = "  M42  ",
                showViewerCount = true,
                allowSavePreview = true
            ).toHostConfig()
        )
        assertEquals(RemoteLiveBroadcastStatus.STOPPED, live.state.value.status)
        assertNull(live.watchCode)
        assertEquals(RemoteLiveSourceMode.COMPARE, live.state.value.config.sourceMode)
        assertEquals("M42", live.state.value.config.title)
        assertTrue(live.state.value.config.showViewerCount)
        assertTrue(live.state.value.config.allowSavePreview)
    }

    @Test
    fun backendLifecycleMapsToUiStateAndDropsStaleWatchLinks() {
        val codes = mutableListOf("watch-one", "watch-two")
        val live = RemoteLiveBroadcast(
            clock = { 1_000L },
            watchCodeFactory = { codes.removeAt(0) }
        )
        val draft = RemoteLiveBroadcastDraft(
            sourceMode = RemoteLiveBroadcastSourceMode.STACK,
            title = "M42",
            objectType = "Nebula",
            distance = "1,350 ly",
            description = "Orion Nebula",
            showViewerCount = true,
            showStackStats = true,
            allowSavePreview = true
        )
        val hostConfig = checkNotNull(normalizedRemoteLiveHostConfig(draft))
        assertTrue(live.start(hostConfig))
        val active = mapRemoteLiveBroadcastUiState(
            backend = live.state.value,
            draft = draft,
            controlUrl = controlUrl,
            viewUrl = viewUrl,
            stackCount = 12,
            totalExposureSeconds = 360.0
        )
        assertEquals(RemoteLiveBroadcastUiStatus.LIVE, active.status)
        assertEquals(
            "http://192.168.1.20:37821/live?code=watch-one",
            active.watchUrl
        )
        assertEquals(active.watchUrl, active.visibleWatchUrl)
        assertEquals(draft.normalized(), active.appliedDraft)
        assertEquals(12, active.stackCount)
        assertEquals(360.0, active.totalExposureSeconds!!, 0.0)

        assertTrue(live.pause())
        val paused = mapRemoteLiveBroadcastUiState(
            live.state.value,
            draft,
            controlUrl,
            viewUrl
        )
        assertEquals(RemoteLiveBroadcastUiStatus.PAUSED, paused.status)
        assertNotNull(paused.watchUrl)
        assertTrue(live.resume())

        assertEquals("watch-two", live.rotateWatchCode())
        val rotated = mapRemoteLiveBroadcastUiState(
            live.state.value,
            draft,
            controlUrl,
            viewUrl
        )
        assertEquals(
            "http://192.168.1.20:37821/live?code=watch-two",
            rotated.watchUrl
        )
        assertTrue(rotated.watchUrl != active.watchUrl)

        assertTrue(live.stop())
        val stopped = mapRemoteLiveBroadcastUiState(
            live.state.value,
            draft,
            controlUrl,
            viewUrl
        )
        assertEquals(RemoteLiveBroadcastUiStatus.STOPPED, stopped.status)
        assertNull(stopped.watchUrl)
        assertNull(stopped.visibleWatchUrl)
    }

    @Test
    fun pendingAndErrorStatesHideInvalidLinksAndShowActionableStatus() {
        val draft = RemoteLiveBroadcastDraft(title = "M42")
        val backend = RemoteLiveBroadcastState(
            status = RemoteLiveBroadcastStatus.LIVE,
            config = draft.toHostConfig(),
            generation = 4L,
            watchCode = "watch-four",
            viewerCount = 3,
            port = 37821
        )
        val stopping = mapRemoteLiveBroadcastUiState(
            backend = backend,
            draft = draft,
            controlUrl = controlUrl,
            viewUrl = viewUrl,
            pendingStatus = RemoteLiveBroadcastUiStatus.STOPPING
        )
        assertEquals(RemoteLiveBroadcastUiStatus.STOPPING, stopping.status)
        assertTrue(stopping.busy)
        assertNull(stopping.watchUrl)
        assertNull(stopping.visibleWatchUrl)
        assertFalse(stopping.canStop)

        val rotating = mapRemoteLiveBroadcastUiState(
            backend = backend,
            draft = draft,
            controlUrl = controlUrl,
            viewUrl = viewUrl,
            pendingStatus = RemoteLiveBroadcastUiStatus.ROTATING_CODE
        )
        assertEquals(RemoteLiveBroadcastUiStatus.ROTATING_CODE, rotating.status)
        assertNull(rotating.watchUrl)
        assertNull(rotating.visibleWatchUrl)
        assertFalse(rotating.canRotateCode)

        val activeError = mapRemoteLiveBroadcastUiState(
            backend = backend,
            draft = draft,
            controlUrl = controlUrl,
            viewUrl = viewUrl,
            errorMessage = "Pause failed"
        )
        assertEquals(RemoteLiveBroadcastUiStatus.LIVE, activeError.status)
        assertEquals("Pause failed", activeError.errorMessage)
        assertEquals("http://192.168.1.20:37821/live?code=watch-four", activeError.watchUrl)
        assertTrue(activeError.canStop)

        val stoppedError = mapRemoteLiveBroadcastUiState(
            backend = backend.copy(status = RemoteLiveBroadcastStatus.STOPPED, watchCode = null),
            draft = draft,
            controlUrl = controlUrl,
            viewUrl = viewUrl,
            errorMessage = "Start failed"
        )
        assertEquals(RemoteLiveBroadcastUiStatus.ERROR, stoppedError.status)
        assertEquals("Start failed", stoppedError.errorMessage)
        assertNull(stoppedError.watchUrl)
        assertNull(stoppedError.visibleWatchUrl)
        assertTrue(stoppedError.canStart)
        assertTrue(stoppedError.configEditable)

        val denied = mapRemoteLiveBroadcastUiState(
            backend = backend,
            draft = draft,
            controlUrl = controlUrl,
            viewUrl = viewUrl,
            permissionDenied = true
        )
        assertNull(denied.watchUrl)
        assertNull(denied.visibleWatchUrl)
        assertFalse(denied.configEditable)
        assertEquals(3, denied.viewerCount)
        assertEquals(4L, denied.generation)
    }

    @Test
    fun revokeControlRequiresRunningHostAndAnActiveRemoteSession() {
        val base = RemoteObservatoryState()
        assertFalse(remoteControlRevokeAvailable(base))
        listOf(
            RemoteHostPhase.STARTING,
            RemoteHostPhase.STOPPING,
            RemoteHostPhase.ERROR,
            RemoteHostPhase.STOPPED
        ).forEach { phase ->
            assertFalse(
                remoteControlRevokeAvailable(base.copy(phase = phase, clientCount = 2))
            )
        }
        assertTrue(
            remoteControlRevokeAvailable(
                base.copy(phase = RemoteHostPhase.RUNNING, clientCount = 1)
            )
        )
        assertFalse(
            remoteControlRevokeAvailable(
                base.copy(phase = RemoteHostPhase.RUNNING, clientCount = 0)
            )
        )
    }

    @Test
    fun settingsPageWiresPanelLifecycleRevokeAndPreservesExistingControls() {
        val settings = File(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/RemoteObservatorySettings.kt"
        ).readText()
        val adapter = File(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/RemoteLiveBroadcastUiAdapter.kt"
        ).readText()

        val running = settings.indexOf("if (state.phase == RemoteHostPhase.RUNNING)")
        val panel = settings.indexOf("RemoteLiveBroadcastSettingsPanel(")
        assertTrue("Live panel must be inside the Host RUNNING section", running >= 0 && panel > running)
        assertEquals(1, Regex("RemoteLiveBroadcastSettingsPanel\\(").findAll(settings).count())
        assertTrue(settings.contains("state = liveUiState"))
        assertTrue(settings.contains("callbacks = liveCallbacks"))
        assertTrue(settings.contains("qrSlot ="))
        assertTrue(settings.contains("mapRemoteLiveBroadcastUiState("))
        assertTrue(settings.contains("liveBroadcast.updateConfig("))
        assertTrue(settings.contains("liveBroadcast.start("))
        assertTrue(settings.contains("liveBroadcast.pause()"))
        assertTrue(settings.contains("liveBroadcast.resume()"))
        assertTrue(settings.contains("liveBroadcast.stop()"))
        assertTrue(settings.contains("liveBroadcast.rotateWatchCode()"))
        assertTrue(settings.contains("normalizedRemoteLiveHostConfig(submitted)"))
        assertTrue(
            settings.indexOf("liveBroadcast.start(hostConfig)") >
                settings.indexOf("normalizedRemoteLiveHostConfig(submitted)")
        )
        assertTrue(settings.contains("LaunchedEffect(state.phase)"))
        assertTrue(settings.contains("if (!revokeAvailable) confirmRevokeControl = false"))

        assertTrue(settings.contains("remoteControlRevokeAvailable(state)"))
        assertTrue(settings.contains("viewModel.remoteObservatory.revokeRemoteControl()"))
        assertTrue(settings.contains("AlertDialog("))
        assertTrue(settings.contains("remote-revoke-control"))
        assertTrue(settings.contains("remote-revoke-confirm"))
        assertTrue(settings.contains("R.string.remote_control_revoke"))
        val englishStrings = File("src/main/res/values/strings.xml").readText()
        val chineseStrings = File("src/main/res/values-zh-rCN/strings.xml").readText()
        assertTrue(englishStrings.contains(">Revoke remote control<"))
        assertTrue(chineseStrings.contains(">收回远程控制权<"))

        listOf(
            "remote_control_qr",
            "remote_view_qr",
            "remote_allow_background",
            "SharedRemoteHostPowerCard",
            "remote_scan_shared_qr",
            "remote_hotspot_credentials",
            "remote_waiting_network"
        ).forEach { marker ->
            assertTrue("Existing remote setting must remain: $marker", settings.contains(marker))
        }

        assertTrue(adapter.contains("remoteLiveWatchOrigin("))
        assertTrue(adapter.contains("remoteLiveWatchUrl("))
        assertTrue(adapter.contains("normalizedRemoteLiveHostConfig("))
        listOf(settings, adapter).forEach { source ->
            assertFalse(source.contains("android.util.Log"))
            assertFalse(source.contains("println("))
        }
    }
}
