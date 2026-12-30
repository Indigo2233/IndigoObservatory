package com.indigo.mobileobservatory.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.mount.*
import com.indigo.mobileobservatory.permissions.AppSettingsNavigator
import com.indigo.mobileobservatory.permissions.BluetoothPermissionPolicy
import com.indigo.mobileobservatory.pointing.PhoneSiteProvider
import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteCommand
import com.indigo.mobileobservatory.remote.RemoteSessionRole
import com.indigo.mobileobservatory.ui.model.MountEndpointEdit
import com.indigo.mobileobservatory.ui.model.ObservatoryMountActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import com.indigo.mobileobservatory.pointing.PointingMountCapabilities
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.ui.viewmodel.remoteMountCapabilities
import com.indigo.mobileobservatory.ui.viewmodel.remoteMountMotionState
import com.indigo.mobileobservatory.ui.viewmodel.remotePrecisionGotoProgress
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

@Composable
internal fun rememberAndroidMountActions(
    viewModel: CameraViewModel,
    remoteActive: Boolean,
    host: String?,
    state: ObservatoryMountUi
): AndroidMountActions {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(state)
    val actions = remember(viewModel, remoteActive, host, state.authorized, state.controlEpoch, context) {
        AndroidMountActions(viewModel, context, remoteActive, host, scope) { current }
    }
    val bluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        actions.bluetoothResult()
    }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        actions.locationResult()
    }
    SideEffect {
        actions.askBluetooth = { bluetooth.launch(it) }
        actions.askLocation = { location.launch(it) }
    }
    DisposableEffect(lifecycle, actions) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> actions.stopManualMove()
                Lifecycle.Event.ON_RESUME -> actions.refreshPermissions()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            actions.dispose()
        }
    }
    return actions
}

/** Keeps permission continuations and the physical press attached to their original device/session. */
internal class AndroidMountActions(
    private val vm: CameraViewModel,
    private val context: Context,
    private val remote: Boolean,
    private val host: String?,
    private val scope: CoroutineScope,
    private val current: () -> ObservatoryMountUi
) : ObservatoryMountActions {
    private var disposed = false
    private var held: MountDirection? = null
    private var ownerToken: String? = null
    private var pendingBluetooth: (() -> Unit)? = null
    private var pendingLocation: CompletableDeferred<Boolean>? = null
    var bluetoothDenied by mutableStateOf(false)
        private set
    var bluetoothNeedsSettings by mutableStateOf(false)
        private set
    lateinit var askBluetooth: (Array<String>) -> Unit
    lateinit var askLocation: (Array<String>) -> Unit

    private fun authorized(): Boolean {
        if (disposed || !current().authorized) return false
        val client = vm.remoteClient.state.value
        return if (remote) client.phase == RemoteClientPhase.CONNECTED && client.hostAddress == host &&
            client.role == RemoteSessionRole.CONTROL && client.isController && client.controlEpoch == current().controlEpoch
        else !client.isRemoteActive && client.phase != RemoteClientPhase.CONNECTING
    }

    private fun configuring(): Boolean {
        if (!authorized() || !current().canConfigure) return false
        if (remote) return vm.remoteClient.state.value.let { client ->
            val mount = client.mount
            "mount.connect" in client.capabilities && !mount.isConnected &&
                !mount.state.equals("connecting", true) && !mount.busy &&
                (mount.accessMode == "READ_WRITE" || mount.accessMode == "READ_ONLY")
        }
        val connection = vm.mountConnectionState.value
        return !vm.mountBusy.value && connection !is MountConnectionState.Connected &&
            connection !is MountConnectionState.Connecting
    }

    private fun canRead(supported: (PointingMountCapabilities) -> Boolean): Boolean {
        if (!authorized() || !current().canRead) return false
        if (remote) return vm.remoteClient.state.value.let { client ->
            val mount = client.mount
            mount.isConnected && !mount.busy && mount.capabilities != null && supported(remoteMountCapabilities(client))
        }
        return vm.mountConnectionState.value is MountConnectionState.Connected && !vm.mountBusy.value &&
            supported(vm.mountPointingCapabilities.value)
    }

    private fun deviceIdle(): Boolean {
        if (held != null) return false
        if (remote) return vm.remoteClient.state.value.let { client ->
            val mount = client.mount
            val motion = remoteMountMotionState(client)
            mount.isConnected && mount.capabilities != null && !mount.busy &&
                mount.motion.equals("idle", true) && motion.manualDirection == null && !remotePrecisionGotoProgress(client).isActive
        }
        return vm.mountConnectionState.value is MountConnectionState.Connected && !vm.mountBusy.value &&
            !vm.mountMotionState.value.isActive && !vm.precisionGotoProgress.value.isActive
    }

    private fun canWrite(supported: (PointingMountCapabilities) -> Boolean): Boolean {
        if (!authorized() || !current().canChangeMotion || !deviceIdle()) return false
        if (remote) {
            val client = vm.remoteClient.state.value
            return client.mount.accessMode == "READ_WRITE" && client.mount.capabilities != null &&
                supported(remoteMountCapabilities(client))
        }
        return vm.mountAccessMode.value == MountAccessMode.READ_WRITE && supported(vm.mountPointingCapabilities.value)
    }

    private fun canSubmitSite(local: Boolean): Boolean {
        val ui = current()
        if (!authorized() || !ui.canSubmitSite || ui.siteUsesLocalConfiguration != local || !deviceIdle()) return false
        if (!local) return canWrite { it.writeSite && !it.siteUsesLocalConfiguration }
        return if (remote) vm.remoteClient.state.value.mount.capabilities?.siteUsesLocalConfiguration == true
        else vm.mountPointingCapabilities.value.siteUsesLocalConfiguration
    }

    private fun missingBluetooth() = BluetoothPermissionPolicy.requiredPermissions(Build.VERSION.SDK_INT).filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }

    fun refreshPermissions() {
        if (bluetoothDenied && missingBluetooth().isEmpty()) {
            bluetoothDenied = false
            bluetoothNeedsSettings = false
        }
    }

    fun bluetoothResult() {
        val action = pendingBluetooth ?: return
        pendingBluetooth = null
        val missing = missingBluetooth()
        val activity = context as? Activity
        bluetoothDenied = missing.isNotEmpty()
        bluetoothNeedsSettings = activity != null && missing.any {
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
        }
        if (!bluetoothDenied && configuring() && vm.mountTransport.value == MountTransportType.BLUETOOTH) action()
    }

    private fun withBluetooth(action: () -> Unit) {
        if (remote) return action()
        val missing = missingBluetooth()
        if (missing.isEmpty()) {
            refreshPermissions()
            action()
        } else if (pendingBluetooth == null) {
            pendingBluetooth = action
            askBluetooth(missing.toTypedArray())
        }
    }

    override fun openMountPermissionSettings() {
        if (!remote && configuring()) AppSettingsNavigator.openApplicationDetails(context)
    }

    override fun leaveMountSetup() {
        pendingBluetooth = null
        pendingLocation?.cancel()
        pendingLocation = null
    }

    fun dispose() {
        disposed = true
        leaveMountSetup()
        stopManualMove()
    }

    override fun connectMount() {
        if (!configuring()) return
        if (current().setup?.transport == "BLUETOOTH") withBluetooth(vm::connectMount) else vm.connectMount()
    }
    override fun disconnectMount() {
        if (authorized() && current().canDisconnect && held == null) vm.disconnectMount()
    }
    override fun cancelMountConnection() {
        if (authorized() && current().canCancelConnection) {
            vm.cancelMountConnection()
        }
    }
    override fun setMountReadOnly(readOnly: Boolean) {
        if (!authorized() || !current().canToggleReadOnly) return
        if (readOnly) stopManualMove()
        vm.setMountAccessMode(if (readOnly) MountAccessMode.READ_ONLY else MountAccessMode.READ_WRITE)
    }
    override fun scanMount() { if (configuring()) vm.scanMountUsbDevices() }
    override fun scanMountBluetooth() { if (configuring()) withBluetooth(vm::scanMountBluetoothDevices) }
    override fun setMountTransport(transport: String) {
        if (!configuring()) return
        val type = MountTransportType.entries.firstOrNull { it.name == transport } ?: return
        pendingBluetooth = null
        if (remote) {
            submitSetup(buildList {
                add(RemoteCommand.SetMountTransport(transport))
                when (type) {
                    MountTransportType.USB_SERIAL -> add(RemoteCommand.ScanMountUsbDevices)
                    MountTransportType.BLUETOOTH -> add(RemoteCommand.ScanMountBluetoothDevices)
                    MountTransportType.SYNSCAN_WIFI -> add(RemoteCommand.SetMountProtocol("SKYWATCHER"))
                    else -> Unit
                }
            })
            return
        }
        vm.setMountTransport(type)
        when (type) {
            MountTransportType.USB_SERIAL -> scanMount()
            MountTransportType.BLUETOOTH -> scanMountBluetooth()
            MountTransportType.SYNSCAN_WIFI -> vm.setMountProtocol(MountProtocolType.SKYWATCHER)
            else -> Unit
        }
    }
    override fun setMountProtocol(protocol: String) {
        if (configuring()) MountProtocolType.entries.firstOrNull { it.name == protocol }?.let(vm::setMountProtocol)
    }
    override fun setSkyWatcherMode(mode: String) {
        if (configuring()) SkyWatcherMountMode.entries.firstOrNull { it.name == mode }?.let(vm::setSkyWatcherMountMode)
    }
    override fun setMountUsbDevice(deviceId: Int) { if (configuring()) vm.setMountUsbDevice(deviceId) }
    override fun setMountBluetoothDevice(address: String) { if (configuring()) vm.setMountBluetoothDevice(address) }

    // Explicit Apply bypasses the old per-keystroke debounce. Never send a remaining field after revocation.
    private fun submitSetup(commands: List<RemoteCommand>, transport: String? = null) {
        fun send(index: Int) {
            val command = commands.getOrNull(index) ?: return
            val mount = vm.remoteClient.state.value.mount
            if (!configuring() || (transport != null && mount.transport != transport)) return
            vm.remoteClient.submit(command) { result ->
                if (result.isSuccess) scope.launch { send(index + 1) }
            }
        }
        send(0)
    }

    override fun editMountEndpoint(edit: MountEndpointEdit) {
        if (!configuring() || current().setup?.transport != edit.transport) return
        val synScan = edit.transport == "SYNSCAN_WIFI"
        if (remote) {
            submitSetup(buildList {
                edit.host?.let { add(if (synScan) RemoteCommand.SetSynScanHost(it) else RemoteCommand.SetMountHost(it)) }
                edit.port?.let { add(if (synScan) RemoteCommand.SetSynScanPort(it) else RemoteCommand.SetMountPort(it)) }
                edit.baudRate?.let { add(RemoteCommand.SetMountBaudRate(it)) }
            }, edit.transport)
        } else {
            edit.host?.let { if (synScan) vm.setSynScanHost(it) else vm.setMountHost(it) }
            edit.port?.let { if (synScan) vm.setSynScanPort(it) else vm.setMountPort(it) }
            edit.baudRate?.let(vm::setMountBaudRate)
        }
    }

    override fun goto(name: String, raHours: Double, decDegrees: Double, frame: String) {
        if (current().canGoto && canWrite { it.goto }) vm.gotoMountTarget(name, raHours, decDegrees, frame)
    }
    override fun sync(name: String, raHours: Double, decDegrees: Double, frame: String) {
        if (current().canSync && canWrite { it.sync }) vm.syncMountToTarget(name, raHours, decDegrees, frame)
    }
    override fun startPrecisionGoto(name: String, raHours: Double, decDegrees: Double, frame: String,
        toleranceArcmin: Double, settings: MainCenterSettings?) {
        if (current().canGoto && canWrite { it.goto }) {
            vm.startPrecisionGoto(name, raHours, decDegrees, frame, toleranceArcmin, settings = settings)
        }
    }
    override fun selectTarget(target: ObservatoryTargetUi) { if (authorized()) vm.setTargetName(target.name) }
    override fun setTracking(enabled: Boolean) { if (current().canTrack && canWrite { it.tracking }) vm.setMountTracking(enabled) }
    override fun setTrackingRate(rate: String) {
        if (current().canTrack && canWrite { it.tracking }) {
            MountTrackingRate.entries.firstOrNull { it.name == rate }?.let(vm::setMountTrackingRate)
        }
    }
    override fun setSlewRate(rate: String) {
        if (current().canSetSlewRate && canWrite { it.manualMove }) {
            MountSlewRate.entries.firstOrNull { it.name == rate }?.let(vm::setMountSlewRate)
        }
    }
    override fun goHome() { if (current().canHome && canWrite { it.home }) vm.goMountHome() }
    override fun setHomeHere() { if (current().canSetHome && canWrite { it.setHome }) vm.setMountHomeHere() }
    override fun stopMountMotion() {
        stopManualMove()
        if (authorized() && current().canStopMotion) vm.stopMountMotion()
    }
    override fun startManualMove(direction: String) {
        val move = MountDirection.entries.firstOrNull { it.name == direction } ?: return
        if (!current().canStartManualMove || !canWrite { it.manualMove }) return
        if (remote && "mount.manualLease" !in vm.remoteClient.state.value.capabilities) return
        held = move
        val token = "mount-page-${UUID.randomUUID()}"
        ownerToken = token
        if (remote) vm.remoteClient.startMountManualMove(move, token = token)
        else vm.startRemoteMountManualMove(move, token)
    }
    override fun stopManualMove(direction: String) { if (held?.name == direction) stopManualMove() }
    override fun stopManualMove() {
        if (held == null) return
        held = null
        ownerToken?.let { token ->
            if (remote) vm.remoteClient.stopMountManualMove(token) else vm.releaseRemoteMountManualMove(token)
        }
        ownerToken = null
    }
    override fun readMountCoordinates() {
        if (current().canReadCoordinates && canRead { it.readCoordinates }) vm.readMountCoordinates()
    }
    override fun readMountSite() {
        if (current().canReadSite && canRead { it.readSite }) vm.readMountSite()
    }
    override fun readMountTime() {
        if (current().canReadTime && canRead { it.readTime }) vm.readMountTime()
    }
    override fun syncMountTime() { if (current().canWriteTime && canWrite { it.writeTime }) vm.syncPhoneTimeToMount() }
    override fun setMountSite(latitudeDeg: Double, longitudeDeg: Double) {
        val local = current().siteUsesLocalConfiguration
        if (!canSubmitSite(local)) return
        if (local) vm.setMountLocalSite(latitudeDeg, longitudeDeg)
        else vm.syncPhoneSiteToMount(latitudeDeg, longitudeDeg)
    }

    fun locationResult() { pendingLocation?.complete(PhoneSiteProvider.hasPermission(context)) }

    override suspend fun syncPhoneSite() {
        val revision = vm.mountModelRevision.value
        val localSite = current().siteUsesLocalConfiguration
        val session = current().sessionId
        val device = current().detectedInfo
        fun checkSite() {
            val ui = current()
            check(authorized() && ui.canUsePhoneSite && ui.sessionId == session && ui.detectedInfo == device &&
                vm.mountModelRevision.value == revision && deviceIdle()) {
                context.getString(R.string.wf_mount_connection_changed)
            }
            check(canSubmitSite(localSite)) {
                context.getString(R.string.wf_mount_read_only_hint)
            }
        }
        checkSite()
        if (!PhoneSiteProvider.hasPermission(context)) {
            val permission = CompletableDeferred<Boolean>()
            pendingLocation = permission
            try {
                askLocation(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                check(permission.await()) { context.getString(R.string.location_permission_required) }
            } finally {
                if (pendingLocation === permission) pendingLocation = null
            }
            checkSite()
        }
        val site = PhoneSiteProvider.currentSite(context.applicationContext)
        currentCoroutineContext().ensureActive()
        checkSite()
        setMountSite(site.latitudeDeg, site.longitudeDeg)
    }
}
