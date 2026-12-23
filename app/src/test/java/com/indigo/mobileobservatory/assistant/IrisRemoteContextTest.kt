package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteHostPhase
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcastConfig
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcastState
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcastStatus
import com.indigo.mobileobservatory.remote.RemoteObservatoryState
import com.indigo.mobileobservatory.remote.RemoteSessionRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IrisRemoteContextTest {
    @Test fun distinguishesHostViewerAndActiveControllerWithoutLeakingCredentials() {
        val host = RemoteObservatoryState(
            phase = RemoteHostPhase.RUNNING,
            useHotspot = true,
            addresses = listOf("192.168.43.1"),
            controlUrl = "http://192.168.43.1/control?token=CONTROL-SECRET",
            viewUrl = "http://192.168.43.1/view?token=VIEW-SECRET",
            hotspotSsid = "Indigo-Private-SSID",
            hotspotPassphrase = "Indigo-Private-Password",
            clientCount = 4,
            message = "raw diagnostic that must stay out",
        )
        val broadcast = RemoteLiveBroadcastState(
            status = RemoteLiveBroadcastStatus.LIVE,
            config = RemoteLiveBroadcastConfig(title = "PRIVATE BROADCAST COPY"),
            generation = 12,
            watchCode = "LIVE-WATCH-SECRET",
            viewerCount = 7,
            port = 8080,
        )

        val hostContext = irisRemoteContext(host, RemoteClientState(), broadcast)
        assertTrue(hostContext.contains("remoteAuthority=host"))
        assertTrue(hostContext.contains("hostService=RUNNING"))
        assertTrue(hostContext.contains("useHotspot=true"))
        assertTrue(hostContext.contains("controlLinkAvailable=true"))
        assertTrue(hostContext.contains("publicBroadcast=LIVE"))
        assertTrue(hostContext.contains("broadcastViewers=7"))

        val viewer = RemoteClientState(
            phase = RemoteClientPhase.CONNECTED,
            hostAddress = "192.168.43.1",
            role = RemoteSessionRole.VIEW,
            message = "private diagnostic",
        )
        val viewerContext = irisRemoteContext(RemoteObservatoryState(), viewer, RemoteLiveBroadcastState())
        assertTrue(viewerContext.contains("remoteAuthority=viewer"))
        assertTrue(viewerContext.contains("remoteQualification=view_only"))
        assertTrue(viewerContext.contains("isController=false"))
        assertTrue(viewerContext.contains("publicBroadcast=STOPPED"))
        assertFalse(viewerContext.contains("broadcastViewers="))

        val controller = viewer.copy(role = RemoteSessionRole.CONTROL, controlHeld = true, isController = true)
        val controllerContext = irisRemoteContext(RemoteObservatoryState(), controller, broadcast)
        assertTrue(controllerContext.contains("remoteAuthority=controller"))
        assertTrue(controllerContext.contains("remoteQualification=active_controller"))
        assertTrue(controllerContext.contains("controlHeld=true"))

        val waiting = viewer.copy(role = RemoteSessionRole.CONTROL)
        val waitingContext = irisRemoteContext(RemoteObservatoryState(), waiting, RemoteLiveBroadcastState())
        assertTrue(waitingContext.contains("remoteAuthority=viewer"))
        assertTrue(waitingContext.contains("remoteQualification=control_not_held"))

        val stopped = irisRemoteContext(RemoteObservatoryState(), RemoteClientState(), RemoteLiveBroadcastState())
        assertTrue(stopped.contains("remoteAuthority=local"))
        assertTrue(stopped.contains("hostService=STOPPED"))
        assertTrue(stopped.contains("clientConnection=STOPPED"))

        val typed = irisRemoteProjection(host, RemoteClientState(), broadcast).toTypedValue()
        assertEquals("host", (typed.fields.getValue("remoteAuthority") as com.indigo.mobileobservatory.iris.capability.IrisValue.Text).value)
        assertEquals(4.0, (typed.fields.getValue("clients") as com.indigo.mobileobservatory.iris.capability.IrisValue.Quantity).value, 0.0)
        assertEquals(7.0, (typed.fields.getValue("broadcastViewers") as com.indigo.mobileobservatory.iris.capability.IrisValue.Quantity).value, 0.0)
        val revision = irisContentRevision(typed)
        assertTrue(revision >= 0L)
        assertEquals(revision, irisContentRevision(irisRemoteProjection(host, RemoteClientState(), broadcast).toTypedValue()))
        assertTrue(revision != irisContentRevision(irisRemoteProjection(RemoteObservatoryState(), RemoteClientState(), broadcast).toTypedValue()))

        val all = listOf(hostContext, viewerContext, controllerContext, waitingContext, stopped).joinToString("\n")
        for (secret in listOf(
            "192.168.43.1", "CONTROL-SECRET", "VIEW-SECRET", "Indigo-Private-SSID",
            "Indigo-Private-Password", "raw diagnostic", "PRIVATE BROADCAST COPY", "LIVE-WATCH-SECRET",
        )) assertFalse("leaked $secret: $all", all.contains(secret))
    }
}
