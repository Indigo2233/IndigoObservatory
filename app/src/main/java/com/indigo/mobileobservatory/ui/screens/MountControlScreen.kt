package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.BuildConfig
import com.indigo.mobileobservatory.mount.MountAccessMode
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.pointing.PointingMountCapabilities
import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteSessionRole
import com.indigo.mobileobservatory.remote.RemoteMountTelemetry
import com.indigo.mobileobservatory.ui.MountConnectionUiState
import com.indigo.mobileobservatory.ui.model.MountControlRestriction
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMountBluetoothDevice
import com.indigo.mobileobservatory.ui.model.ObservatoryMountSetupUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUsbDevice
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.ui.viewmodel.remoteMountCapabilities
import com.indigo.mobileobservatory.ui.viewmodel.remoteMountConnectionState
import com.indigo.mobileobservatory.ui.viewmodel.remoteMountMotionState
import com.indigo.mobileobservatory.ui.viewmodel.remoteMountTrackingRate
import com.indigo.mobileobservatory.ui.viewmodel.remotePrecisionGotoProgress

@Composable
fun MountControlScreen(
    viewModel: CameraViewModel,
    onOpenStarMap: () -> Unit,
    onOpenPolarAlignment: () -> Unit,
    onOpenGuiding: () -> Unit,
    onOpenPushTo: () -> Unit = {},
    onOpenTargetLibrary: () -> Unit = {},
    modifier: Modifier = Modifier,
    showObservingShortcuts: Boolean = true
) {
    val binding = rememberAndroidMount(viewModel)
    MountControlScreen(
        mount = binding.state,
        actions = binding.actions,
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        onOpenStarMap = onOpenStarMap.takeIf { showObservingShortcuts && BuildConfig.STELLARIUM_ENABLED },
        onOpenPolarAlignment = onOpenPolarAlignment.takeIf { showObservingShortcuts },
        onOpenGuiding = onOpenGuiding.takeIf { showObservingShortcuts },
        onOpenPushTo = onOpenPushTo.takeIf { showObservingShortcuts },
        onOpenTargetLibrary = onOpenTargetLibrary.takeIf { showObservingShortcuts }
    )
}

internal data class AndroidMountBinding(val state: ObservatoryMountUi, val actions: ObservatoryMountActions)

/** Both native entry points and the equipment session use the same ViewModel projections and permission bridge. */
@Composable
internal fun rememberAndroidMount(viewModel: CameraViewModel): AndroidMountBinding {
    val reportedConnection by viewModel.mountConnectionState.collectAsStateWithPageLifecycle()
    val coordinates by viewModel.mountCoordinates.collectAsStateWithPageLifecycle()
    val transport by viewModel.mountTransport.collectAsStateWithPageLifecycle()
    val host by viewModel.mountHost.collectAsStateWithPageLifecycle()
    val port by viewModel.mountPort.collectAsStateWithPageLifecycle()
    val synScanHost by viewModel.synScanHost.collectAsStateWithPageLifecycle()
    val synScanPort by viewModel.synScanPort.collectAsStateWithPageLifecycle()
    val skyWatcherMode by viewModel.skyWatcherMountMode.collectAsStateWithPageLifecycle()
    val usbDevices by viewModel.mountUsbDevices.collectAsStateWithPageLifecycle()
    val usbDeviceId by viewModel.mountUsbDeviceId.collectAsStateWithPageLifecycle()
    val baudRate by viewModel.mountBaudRate.collectAsStateWithPageLifecycle()
    val bluetoothDevices by viewModel.mountBluetoothDevices.collectAsStateWithPageLifecycle()
    val bluetoothAddress by viewModel.mountBluetoothAddress.collectAsStateWithPageLifecycle()
    val protocol by viewModel.mountProtocol.collectAsStateWithPageLifecycle()
    val detectedInfo by viewModel.mountDetectedInfo.collectAsStateWithPageLifecycle()
    val site by viewModel.mountSite.collectAsStateWithPageLifecycle()
    val time by viewModel.mountTime.collectAsStateWithPageLifecycle()
    val busy by viewModel.mountBusy.collectAsStateWithPageLifecycle()
    val connectionMessage by viewModel.mountConnectionMessage.collectAsStateWithPageLifecycle()
    val moveStatus by viewModel.mountMoveStatus.collectAsStateWithPageLifecycle()
    val slewRate by viewModel.mountSlewRate.collectAsStateWithPageLifecycle()
    val trackingRate by viewModel.mountTrackingRate.collectAsStateWithPageLifecycle()
    val trackingEnabled by viewModel.mountTrackingEnabled.collectAsStateWithPageLifecycle()
    val accessMode by viewModel.mountAccessMode.collectAsStateWithPageLifecycle()
    val reportedCapabilities by viewModel.mountPointingCapabilities.collectAsStateWithPageLifecycle()
    val reportedMotion by viewModel.mountMotionState.collectAsStateWithPageLifecycle()
    val reportedPrecision by viewModel.precisionGotoProgress.collectAsStateWithPageLifecycle()
    val revision by viewModel.mountModelRevision.collectAsStateWithPageLifecycle()
    val remote by viewModel.remoteClient.state.collectAsStateWithPageLifecycle()
    val mirrored by viewModel.remoteSessionActive.collectAsStateWithPageLifecycle()
    val remoteActive = remote.isRemoteActive || mirrored
    // Use one telemetry frame, not a mixture of the local and mirrored flows during a session switch.
    val connectionState = if (remoteActive) remoteMountConnectionState(remote) else reportedConnection
    val motion = if (remoteActive) remoteMountMotionState(remote) else reportedMotion
    val precision = if (remoteActive) remotePrecisionGotoProgress(remote) else reportedPrecision
    val authorized = if (remoteActive) {
        remote.phase == RemoteClientPhase.CONNECTED && remote.role == RemoteSessionRole.CONTROL && remote.isController
    } else remote.phase != RemoteClientPhase.CONNECTING
    fun supports(capability: String) = !remoteActive || capability in remote.capabilities
    // Older clients infer capabilities from the protocol when the device did not report them.
    // For commands, only use explicit device support, never that optimistic fallback.
    val capabilities = when {
        !authorized -> PointingMountCapabilities()
        !remoteActive -> reportedCapabilities
        remote.mount.capabilities != null -> remoteMountCapabilities(remote)
        else -> PointingMountCapabilities()
    }
    val connectionUi = MountConnectionUiState.from(connectionState, transport, busy)
    val canConfigure = authorized && supports("mount.connect")
    val remoteSession = remember(remoteActive, remote.hostAddress, authorized) { android.os.SystemClock.elapsedRealtimeNanos() }
    val readOnly = if (!remoteActive) accessMode == MountAccessMode.READ_ONLY else when (remote.mount.accessMode) {
        "READ_ONLY" -> true
        "READ_WRITE" -> false
        else -> null
    }
    val writable = authorized && readOnly == false
    val state = ObservatoryMountUi(
        connected = connectionState is MountConnectionState.Connected,
        connecting = connectionState is MountConnectionState.Connecting,
        error = (connectionState as? MountConnectionState.Error)?.let { if (!authorized) "" else it.message },
        state = when (connectionState) {
            MountConnectionState.Connected -> "Connected"
            MountConnectionState.Connecting -> "Connecting"
            is MountConnectionState.Error -> "Error"
            else -> "Disconnected"
        },
        authorized = authorized,
        controlRestriction = when {
            remote.phase == RemoteClientPhase.RECONNECTING || remote.phase == RemoteClientPhase.CONNECTING ->
                MountControlRestriction.RECONNECTING
            remote.role != RemoteSessionRole.CONTROL -> MountControlRestriction.VIEW
            remote.controlHeld && !remote.isController -> MountControlRestriction.OCCUPIED
            else -> MountControlRestriction.WAITING
        },
        sessionId = if (remoteActive) remoteSession else revision.connection,
        readOnly = readOnly.takeIf { authorized },
        canConnect = canConfigure,
        controlEpoch = if (remoteActive) remote.controlEpoch else 0L,
        connectionMessage = if (!authorized) "" else if (remoteActive) remote.mount.connectionMessage else connectionMessage,
        detectedInfo = if (!authorized) "" else if (remoteActive) remote.mount.detectedInfo.orEmpty() else detectedInfo,
        moveStatus = if (!authorized) "" else if (remoteActive) remote.mount.moveStatus.ifBlank { remote.mount.motionLabel } else moveStatus,
        setup = if (!canConfigure) null else if (remoteActive) remote.mount.setupUi() else ObservatoryMountSetupUi(
            transport = transport.name,
            protocol = protocol.name,
            host = host,
            port = port,
            synScanHost = synScanHost,
            synScanPort = synScanPort,
            skyWatcherMode = skyWatcherMode.name,
            usbDevices = usbDevices.map { ObservatoryMountUsbDevice(it.deviceId, it.label) },
            usbDeviceId = usbDeviceId,
            baudRate = baudRate,
            bluetoothDevices = bluetoothDevices.map { ObservatoryMountBluetoothDevice(it.address, it.label) },
            bluetoothAddress = bluetoothAddress,
            showSetupPanel = connectionUi.showSetupPanel,
            canScan = true,
            scanUsbOnOpen = connectionUi.showSetupPanel
        ),
        moving = motion.isActive,
        motion = motion.type.name.lowercase(),
        motionLabel = motion.label,
        showMotionStop = motion.showsGlobalStop,
        // The shell only observes motion. During a precision solve the axes may already be idle.
        shellShowsMotionStop = motion.showsGlobalStop,
        trackingEnabled = if (remoteActive) remote.mount.trackingEnabled else trackingEnabled,
        trackingRate = if (remoteActive) remoteMountTrackingRate(remote)?.name else trackingRate?.name,
        slewRate = if (remoteActive) remote.mount.slewRate.orEmpty() else slewRate.name,
        busy = if (remoteActive) remote.mount.busy else busy,
        raHours = if (remoteActive) remote.mount.raHours else coordinates?.raHours,
        decDegrees = if (remoteActive) remote.mount.decDegrees else coordinates?.decDeg,
        siteLatitudeDeg = (if (remoteActive) remote.mount.siteLatitudeDeg else site?.latitudeDeg).takeIf { authorized },
        siteLongitudeDeg = (if (remoteActive) remote.mount.siteLongitudeDeg else site?.longitudeDeg).takeIf { authorized },
        timeEpochMillis = (if (remoteActive) remote.mount.timeEpochMillis else time?.epochMillis).takeIf { authorized },
        canGoto = writable && capabilities.goto && supports("mount.goto"),
        canSync = writable && capabilities.sync,
        canManualMove = writable && capabilities.manualMove && supports("mount.manualLease"),
        canSetSlewRate = writable && capabilities.manualMove && supports("mount.rate"),
        canTrack = writable && capabilities.tracking && supports("mount.tracking"),
        canHome = writable && capabilities.home && supports("mount.home"),
        canSetHome = writable && capabilities.setHome && supports("mount.home"),
        canStop = authorized && supports("mount.stop"),
        canReadCoordinates = capabilities.readCoordinates,
        canReadSite = capabilities.readSite,
        canWriteSite = writable && capabilities.writeSite,
        siteUsesLocalConfiguration = capabilities.siteUsesLocalConfiguration,
        canUsePhoneSite = authorized,
        canReadTime = capabilities.readTime,
        canWriteTime = writable && capabilities.writeTime,
        manualDirection = motion.manualDirection?.name.takeIf { authorized },
        precisionGotoPhase = precision.phase.name.takeIf { authorized },
        precisionGotoMessage = precision.message.takeIf { authorized && it.isNotBlank() },
        precisionGotoActive = authorized && precision.isActive
    )
    val actions = rememberAndroidMountActions(viewModel, remoteActive, remote.hostAddress, state)
    val setup = state.setup
    val ui = if (!remoteActive && setup != null) state.copy(setup = setup.copy(
        bluetoothPermissionDenied = actions.bluetoothDenied,
        bluetoothNeedsSettings = actions.bluetoothNeedsSettings
    )) else state
    return AndroidMountBinding(ui, actions)
}

// Do not use the mirror's local fallback for private configuration or unacknowledged remote edits.
private fun RemoteMountTelemetry.setupUi(): ObservatoryMountSetupUi? =
    if (transport == null || protocol == null) null else ObservatoryMountSetupUi(
        transport = transport,
        protocol = protocol,
        host = host.orEmpty(),
        port = port.orEmpty(),
        synScanHost = synScanHost.orEmpty(),
        synScanPort = synScanPort.orEmpty(),
        skyWatcherMode = skyWatcherMode.orEmpty(),
        usbDevices = usbDevices.map { ObservatoryMountUsbDevice(it.deviceId, it.label) },
        usbDeviceId = usbDeviceId,
        baudRate = baudRate.orEmpty(),
        bluetoothDevices = bluetoothDevices.map { ObservatoryMountBluetoothDevice(it.address, it.label) },
        bluetoothAddress = bluetoothAddress.orEmpty(),
        showSetupPanel = !isConnected,
        canScan = true,
        stageEndpointEdits = true
    )
