package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountMotionType
import com.indigo.mobileobservatory.ui.model.MountControlRestriction
import com.indigo.mobileobservatory.ui.model.MountEndpointEdit
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.toMountMotionState
import com.indigo.mobileobservatory.ui.screens.MountManualHold
import com.indigo.mobileobservatory.ui.screens.pendingChanges
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteMountDetailsTest {
    private val snapshot = parseStateResponse(
        """{
            "role":"control", "control":{"isController":true,"held":true,"epoch":17},
            "protocol":{"version":2,"capabilities":["mount.connect","mount.goto","mount.stop",
                "mount.home","mount.manualLease","mount.tracking","mount.rate"]},
            "mount":{
                "state":"connected", "motion":"idle", "accessMode":"READ_WRITE",
                "manualDirection":null, "showsGlobalStop":false, "connectionMessage":"Ready", "moveStatus":"Stopped",
                "transport":"TCP", "protocol":"LX200_ONSTEP", "host":"scope", "port":"9999",
                "synScanHost":"wifi", "synScanPort":"11880", "skyWatcherMode":"ALTAZ",
                "baudRate":"115200", "usbDeviceId":7,
                "usbDevices":[{"deviceId":7,"label":"Serial"},{"label":"Missing ID"}],
                "bluetoothAddress":"BT", "bluetoothDevices":[{"address":"BT","label":"Paired"}],
                "detectedInfo":"LX200", "timeEpochMillis":1234, "site":{"latitudeDeg":30.5,"longitudeDeg":118.4},
                "trackingEnabled":null, "trackingRate":"OFF", "slewRate":"RATE_8X",
                "capabilities":{"readCoordinates":true,"goto":true,"sync":true,"tracking":true,
                    "manualMove":true,"home":true,"setHome":true,"readSite":true,"writeSite":true,
                    "readTime":true,"writeTime":true,"siteUsesLocalConfiguration":false}
            }
        }"""
    )
    private val state = RemoteUiState(phase = RemoteConnectionPhase.CONNECTED, snapshot = snapshot,
        role = RemoteWorkspaceRole.CONTROL, isController = true, connectedAtMs = 123L)
    private val mount = mapMount(snapshot, state)

    @Test
    fun hostTelemetryDrivesTheNativeControls() {
        val setup = assertNotNull(mount.setup)
        assertEquals(123L, mount.sessionId)
        assertEquals(17L, mount.controlEpoch)
        assertEquals("LX200_ONSTEP", setup.protocol)
        assertEquals("wifi", setup.synScanHost)
        assertEquals("11880", setup.synScanPort)
        assertEquals("ALTAZ", setup.skyWatcherMode)
        assertEquals(7, setup.usbDeviceId)
        assertEquals("Serial", setup.usbDevices.single().label)
        assertEquals("115200", setup.baudRate)
        assertEquals(setup.bluetoothAddress, setup.bluetoothDevices.single().address)
        assertTrue(setup.stageEndpointEdits)
        assertFalse(setup.showSetupPanel)
        assertEquals("Ready", mount.connectionMessage)
        assertEquals("Stopped", mount.moveStatus)
        assertEquals(false, mount.showMotionStop)
        assertNull(mount.manualDirection)
        assertFalse(mount.canUsePhoneSite)
        assertTrue(mount.canReadCoordinates && mount.canReadSite && mount.canReadTime)
        assertTrue(mount.canSubmitSite && mount.canWriteTime)
        assertTrue(mount.canStartManualMove && mount.canSetSlewRate && mount.canTrack)
        assertTrue(mount.canGoto && mount.canSync && mount.canHome && mount.canSetHome)
        assertEquals("RATE_8X", mount.slewRate)
        assertNull(mount.selectedTrackingRate)
        assertEquals("OFF", mount.copy(trackingEnabled = false).selectedTrackingRate)
        assertEquals("LUNAR", mount.copy(trackingEnabled = true, trackingRate = "LUNAR").selectedTrackingRate)
    }

    @Test
    fun revocationAndReconnectHideCachedPrivateStateAndGateAllCommands() {
        val revoked = snapshot.copy(control = snapshot.control.copy(isController = false))
        listOf(
            mapMount(snapshot, state.copy(role = RemoteWorkspaceRole.VIEW)),
            mapMount(snapshot, state.copy(isController = false)),
            mapMount(revoked, state),
            mapMount(snapshot, state.copy(phase = RemoteConnectionPhase.RECONNECTING))
        ).forEach { view ->
            assertFalse(view.authorized || view.canRead || view.canConnect || view.canToggleReadOnly)
            assertFalse(view.canChangeMotion || view.canStartManualMove || view.canStopMotion || view.canUseSiteTime)
            assertNull(view.setup)
            assertNull(view.siteLatitudeDeg)
            assertNull(view.siteLongitudeDeg)
            assertNull(view.timeEpochMillis)
            assertTrue(view.detectedInfo.isEmpty())
            assertTrue(view.connectionMessage.isEmpty() && view.moveStatus.isEmpty())
            assertNull(view.readOnly)
            assertNull(view.showMotionStop)
        }
    }

    @Test
    fun differentRestrictionsDoNotMasqueradeAsDeviceReadOnly() {
        val occupied = snapshot.copy(control = snapshot.control.copy(isController = false))
        val waiting = occupied.copy(control = occupied.control.copy(held = false))
        val lost = state.copy(isController = false)
        assertEquals(MountControlRestriction.VIEW, mapMount(snapshot, state.copy(role = RemoteWorkspaceRole.VIEW)).controlRestriction)
        assertEquals(MountControlRestriction.OCCUPIED, mapMount(occupied, lost).controlRestriction)
        assertEquals(MountControlRestriction.WAITING, mapMount(waiting, lost).controlRestriction)
        val reconnecting = mapMount(snapshot, state.copy(phase = RemoteConnectionPhase.RECONNECTING))
        assertEquals(MountControlRestriction.RECONNECTING, reconnecting.controlRestriction)
        val unknown = mapMount(snapshot.copy(mount = snapshot.mount.copy(
            details = snapshot.mount.details.copy(accessMode = null, siteUsesLocalConfiguration = true)
        )), state)
        assertFalse(unknown.canSetSite || unknown.canToggleReadOnly || unknown.canTrack || unknown.canHome)
        assertFalse(unknown.copy(connected = false).canConfigure)
        assertTrue(unknown.canRead && unknown.canStopMotion)
    }

    @Test
    fun readOnlyAndUnknownCapabilitiesFailClosedButKeepStopAndLocalSite() {
        val info = snapshot.mount
        val readOnly = mapMount(snapshot.copy(mount = info.copy(details = info.details.copy(accessMode = "READ_ONLY"))), state)
        assertTrue(readOnly.canRead && readOnly.canReadTime && readOnly.canReadSite && readOnly.canToggleReadOnly)
        assertFalse(readOnly.canChangeMotion || readOnly.canSubmitSite || readOnly.canStartManualMove)
        assertFalse(readOnly.canTrack || readOnly.canSetSlewRate || readOnly.canWriteSite || readOnly.canWriteTime)
        assertFalse(readOnly.canGoto || readOnly.canHome || readOnly.canSetHome || readOnly.canSync)
        assertTrue(readOnly.copy(busy = true).canStopMotion)
        assertTrue(readOnly.copy(siteUsesLocalConfiguration = true).canSubmitSite)
        assertFalse(mount.copy(readOnly = null).canWrite)
        val unsupported = mapMount(snapshot.copy(mount = info.copy(details = RemoteMountDetails(accessMode = "READ_WRITE"))), state)
        assertFalse(unsupported.canGoto || unsupported.canSync || unsupported.canManualMove || unsupported.canHome)
        assertFalse(unsupported.canTrack || unsupported.canSetHome || unsupported.canSetSlewRate)
        val noLease = mapMount(snapshot.copy(capabilities = snapshot.capabilities - "mount.manualLease"), state)
        assertFalse(noLease.canStartManualMove)
        val connecting = mount.copy(connected = false, connecting = true, busy = true)
        assertFalse(connecting.canCancelConnection || connecting.canConfigure)
        assertTrue(connecting.copy(setup = assertNotNull(mount.setup).copy(transport = "BLUETOOTH")).canCancelConnection)
    }

    @Test
    fun manualFeedbackKeepsHoldAndNeverInvokesGlobalStop() {
        val moving = mount.copy(busy = true, moving = true, motion = "manual", manualDirection = "NORTH")
        assertTrue(moving.canHoldManualMove)
        assertFalse(moving.canStartManualMove || moving.canChangeMotion || moving.canDisconnect)
        assertFalse(moving.toMountMotionState().showsGlobalStop)
        assertFalse(moving.copy(readOnly = true).canHoldManualMove)
        val ra = moving.copy(motion = "ra_move")
        assertFalse(ra.canHoldManualMove)
        assertEquals(MountMotionType.RA_MOVE, ra.toMountMotionState().type)
        assertTrue(ra.copy(connected = false).canStopMotion)
        assertTrue(ra.toMountMotionState().showsGlobalStop)
        assertFalse(moving.copy(motion = "goto", showMotionStop = false).toMountMotionState().showsGlobalStop)
        assertTrue(mount.copy(precisionGotoActive = true).toMountMotionState().showsGlobalStop)
        listOf("IDLE", "SUCCEEDED", "CANCELLED", "FAILED").forEach { phase ->
            assertFalse(mapMount(snapshot.copy(mount = snapshot.mount.copy(precisionGotoPhase = phase)), state).precisionGotoActive)
        }
    }

    @Test
    fun holdRejectsSecondPointerAndReleasesOriginalOwnerExactlyOnce() {
        val events = mutableListOf<String>()
        fun actions(owner: String) = object : ObservatoryMountActions {
            override fun startManualMove(direction: String) { events.add("+$owner:$direction") }
            override fun stopManualMove(direction: String) { events.add("-$owner:$direction") }
        }
        val hold = MountManualHold()
        assertTrue(hold.begin(MountDirection.NORTH, actions("first")))
        assertFalse(hold.begin(MountDirection.EAST, actions("new")))
        hold.end(MountDirection.EAST)
        assertEquals(MountDirection.NORTH, hold.direction)
        hold.end()
        hold.end(MountDirection.NORTH)
        assertEquals(listOf("+first:NORTH", "-first:NORTH"), events)
    }

    @Test
    fun onlyUnacknowledgedFieldsRemainInTheCurrentTransportDraft() {
        val setup = assertNotNull(mount.setup)
        val edit = MountEndpointEdit("TCP", "new", "1234")
        assertEquals(edit, edit.pendingChanges(setup))
        assertEquals(edit.copy(host = null), edit.pendingChanges(setup.copy(host = "new")))
        assertNull(edit.pendingChanges(setup.copy(host = "new", port = "1234")))
        assertNull(edit.pendingChanges(setup.copy(transport = "SYNSCAN_WIFI")))
        assertNull(edit.pendingChanges(null))
    }

    @Test
    fun commandsUseHostWireNamesAndTypes() {
        assertEquals("mount.usb.scan", RemoteCommands.scanMountUsb().str("type"))
        assertEquals("mount.bluetooth.scan", RemoteCommands.scanMountBluetooth().str("type"))
        assertEquals("mount.cancel", RemoteCommands.cancelMountConnection().str("type"))
        assertEquals("mount.setHome", RemoteCommands.setMountHome().str("type"))
        assertEquals("READ_ONLY", RemoteCommands.setMountReadOnly(true).str("mode"))
        assertEquals("READ_WRITE", RemoteCommands.setMountReadOnly(false).str("mode"))
        assertEquals("BLUETOOTH", RemoteCommands.setMountTransport("BLUETOOTH").str("transport"))
        assertEquals("SKYWATCHER", RemoteCommands.setMountProtocol("SKYWATCHER").str("protocol"))
        assertEquals("EQUATORIAL", RemoteCommands.setSkyWatcherMode("EQUATORIAL").str("mode"))
        assertEquals(7, RemoteCommands.setMountUsbDevice(7).integer("deviceId"))
        assertEquals("BT", RemoteCommands.setMountBluetoothDevice("BT").str("address"))
        assertEquals("OFF", RemoteCommands.setMountTrackingRate("OFF").str("rate"))
        val site = RemoteCommands.setMountSite(30.5, -18.0)
        assertEquals("mount.setSite", site.str("type"))
        assertEquals(30.5, site.dbl("latitudeDeg"))
        assertEquals(-18.0, site.dbl("longitudeDeg"))
        val edit = MountEndpointEdit("TCP", "new", "1234")
        assertEquals(listOf("mount.host.set", "mount.port.set"), RemoteCommands.editMountEndpoint(edit).map { it.str("type") })
        val synScan = RemoteCommands.editMountEndpoint(edit.copy(transport = "SYNSCAN_WIFI"))
        assertEquals(listOf("mount.synScanHost.set", "mount.synScanPort.set"), synScan.map { it.str("type") })
        assertEquals("1234", synScan.last().str("port"))
        val serial = RemoteCommands.editMountEndpoint(MountEndpointEdit("USB_SERIAL", baudRate = "9600")).single()
        assertEquals("mount.baudRate.set", serial.str("type"))
        assertEquals("9600", serial.str("baudRate"))
    }
}
