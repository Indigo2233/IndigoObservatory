package com.indigo.mobileobservatory.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.assistant.IrisConfigStore
import com.indigo.mobileobservatory.permissions.AppSettingsNavigator
import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteHostPhase
import com.indigo.mobileobservatory.remote.RemoteIrisHostSettings
import com.indigo.mobileobservatory.remote.RemoteObservatoryState
import com.indigo.mobileobservatory.remote.RemoteSessionRole
import com.indigo.mobileobservatory.remote.shared.RemoteHostSummaryUi
import com.indigo.mobileobservatory.remote.shared.SharedRemoteHostPowerCard
import com.indigo.mobileobservatory.remote.shared.SharedRemoteHostStatusCard
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@Composable
internal fun RemoteObservatorySettingsPage(viewModel: CameraViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val powerManager = remember { context.getSystemService(PowerManager::class.java) }
    val state by viewModel.remoteObservatory.state.collectAsStateWithPageLifecycle()
    val clientState by viewModel.remoteClient.state.collectAsStateWithPageLifecycle()
    val liveBroadcast = viewModel.remoteObservatory.liveBroadcast
    val liveBroadcastState by liveBroadcast.state.collectAsStateWithPageLifecycle()
    val irisSettingsStore = remember(context) { RemoteIrisHostSettings.get(context) }
    val irisSettings by irisSettingsStore.state.collectAsStateWithPageLifecycle()
    val irisConfigStore = remember(context) { IrisConfigStore.get(context) }
    val irisModelEnabled by irisConfigStore.enabled.collectAsStateWithPageLifecycle()
    val liveStack by viewModel.liveStackState.collectAsStateWithPageLifecycle()
    val liveActionFailed = stringResource(R.string.remote_live_action_failed)
    val remoteControlCardTitle = stringResource(R.string.remote_control_section)
    val revokeControlLabel = stringResource(R.string.remote_control_revoke)
    val revokeControlDialogTitle = stringResource(R.string.remote_control_revoke_title)
    val revokeControlHint = stringResource(R.string.remote_control_revoke_hint)
    val revokeControlConfirm = stringResource(R.string.remote_control_revoke_confirm)
    var liveDraft by remember(liveBroadcast) { mutableStateOf(liveBroadcastState.config.toUiDraft()) }
    var livePending by remember(liveBroadcast) { mutableStateOf<RemoteLiveBroadcastUiStatus?>(null) }
    var liveError by remember(liveBroadcast) { mutableStateOf<String?>(null) }
    var confirmRevokeControl by remember { mutableStateOf(false) }
    val revokeAvailable = remoteControlRevokeAvailable(state)
    LaunchedEffect(state.phase) {
        if (state.phase != RemoteHostPhase.RUNNING) {
            livePending = null
            liveError = null
        }
    }
    LaunchedEffect(revokeAvailable) {
        if (!revokeAvailable) confirmRevokeControl = false
    }
    val liveUiState = mapRemoteLiveBroadcastUiState(
        backend = liveBroadcastState,
        draft = liveDraft,
        controlUrl = state.controlUrl,
        viewUrl = state.viewUrl,
        pendingStatus = livePending,
        errorMessage = liveError,
        stackCount = liveStack.accepted.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        totalExposureSeconds = liveStack.exposureSeconds.takeIf { it.isFinite() && it >= 0.0 }
    )
    val liveCallbacks = RemoteLiveBroadcastCallbacks(
        onDraftChange = { next ->
            val bounded = next.bounded()
            liveDraft = bounded
            liveError = null
            runCatching { liveBroadcast.updateConfig(bounded.toHostConfig()) }
                .onFailure { liveError = liveActionFailed }
        },
        onStart = { submitted ->
            val normalized = submitted.normalized()
            val hostConfig = normalizedRemoteLiveHostConfig(submitted)
            if (hostConfig == null) {
                liveError = liveActionFailed
            } else {
                liveError = null
                livePending = RemoteLiveBroadcastUiStatus.STARTING
                try {
                    if (liveBroadcast.start(hostConfig)) {
                        liveDraft = normalized
                    } else {
                        liveError = liveActionFailed
                    }
                } catch (_: Throwable) {
                    liveError = liveActionFailed
                } finally {
                    livePending = null
                }
            }
        },
        onPause = {
            liveError = null
            runCatching { liveBroadcast.pause() }
                .onFailure { liveError = liveActionFailed }
                .onSuccess { if (!it) liveError = liveActionFailed }
        },
        onResume = {
            liveError = null
            runCatching { liveBroadcast.resume() }
                .onFailure { liveError = liveActionFailed }
                .onSuccess { if (!it) liveError = liveActionFailed }
        },
        onStop = {
            if (livePending == null) {
                liveError = null
                livePending = RemoteLiveBroadcastUiStatus.STOPPING
                try {
                    if (!liveBroadcast.stop()) liveError = liveActionFailed
                } catch (_: Throwable) {
                    liveError = liveActionFailed
                } finally {
                    livePending = null
                }
            }
        },
        onRotateWatchCode = {
            if (livePending == null) {
                liveError = null
                livePending = RemoteLiveBroadcastUiStatus.ROTATING_CODE
                try {
                    if (liveBroadcast.rotateWatchCode().isBlank()) {
                        liveError = liveActionFailed
                    }
                } catch (_: Throwable) {
                    liveError = liveActionFailed
                } finally {
                    livePending = null
                }
            }
        },
        onDismissError = { liveError = null }
    )
    val hostSummary = RemoteHostSummaryUi(
        phaseText = remotePhaseLabel(state),
        clients = state.clientCount,
        networkText = if (state.useHotspot) {
            stringResource(R.string.remote_network_hotspot) + (state.hotspotSsid?.let { " · $it" } ?: "")
        } else {
            stringResource(R.string.remote_network_lan)
        },
        addresses = state.addresses,
        batteryPercent = state.batteryPercent,
        externalPower = state.externalPower,
        thermalStatus = state.thermalStatus,
        backgroundRestricted = state.backgroundRestricted,
        storageLow = state.storageLow
    )
    var startHotspotAfterPermission by remember { mutableStateOf(false) }
    var nearbyPermissionDenied by remember { mutableStateOf(false) }
    var controlLink by rememberSaveable { mutableStateOf("") }
    var batteryOptimizationIgnored by remember {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
    }
    val scanHostQr = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.takeIf(String::isNotBlank)?.let { link ->
            controlLink = link
            viewModel.openSharedRemote(link)
        }
    }
    val pendingStart = remember { mutableStateOf<Boolean?>(null) }
    fun refreshBatteryOptimization() {
        batteryOptimizationIgnored = powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshBatteryOptimization()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val batteryOptimizationRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshBatteryOptimization()
        pendingStart.value?.let { useHotspot ->
            pendingStart.value = null
            viewModel.remoteObservatory.start(useHotspot = useHotspot)
        }
    }
    fun startRemote(useHotspot: Boolean) {
        if (batteryOptimizationIgnored) {
            viewModel.remoteObservatory.start(useHotspot = useHotspot)
        } else {
            pendingStart.value = useHotspot
            val intent = Intent(
                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}")
            )
            runCatching { batteryOptimizationRequest.launch(intent) }
                .onFailure {
                    pendingStart.value = null
                    AppSettingsNavigator.openApplicationDetails(context)
                }
        }
    }
    val nearbyPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        nearbyPermissionDenied = !granted
        if (granted) startRemote(useHotspot = true)
        startHotspotAfterPermission = false
    }

    fun startHotspot() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            nearbyPermissionDenied = false
            startHotspotAfterPermission = true
            nearbyPermission.launch(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            startRemote(useHotspot = true)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(stringResource(R.string.remote_settings), style = MaterialTheme.typography.titleLarge)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.remote_shared_workspace_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    stringResource(R.string.remote_shared_workspace_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = {
                        scanHostQr.launch(ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt("")
                            .setBeepEnabled(false)
                            .setOrientationLocked(false))
                    },
                    enabled = clientState.phase == RemoteClientPhase.STOPPED ||
                        clientState.phase == RemoteClientPhase.ERROR,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(stringResource(R.string.remote_scan_shared_qr))
                }
                OutlinedTextField(
                    value = controlLink,
                    onValueChange = { controlLink = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = clientState.phase != RemoteClientPhase.CONNECTING &&
                        clientState.phase != RemoteClientPhase.CONNECTED &&
                        clientState.phase != RemoteClientPhase.RECONNECTING,
                    label = { Text(stringResource(R.string.remote_control_link_optional)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            if (controlLink.isNotBlank()) viewModel.openSharedRemote(controlLink)
                        }
                    )
                )
                if (clientState.phase == RemoteClientPhase.STOPPED ||
                    clientState.phase == RemoteClientPhase.ERROR
                ) {
                    // One client entry opens the shared remote workspace. An existing legacy
                    // session remains visible below and can be disconnected without being restarted.
                    Button(
                        onClick = { viewModel.openSharedRemote(controlLink) },
                        enabled = controlLink.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(stringResource(R.string.remote_open_shared_workspace))
                    }
                } else {
                    OutlinedButton(
                        onClick = viewModel.remoteClient::disconnect,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(stringResource(R.string.remote_disconnect))
                    }
                }
                RemoteClientSummary(clientState)
            }
        }
        SharedRemoteHostStatusCard(hostSummary)

        when (state.phase) {
            RemoteHostPhase.STOPPED, RemoteHostPhase.ERROR -> {
                Button(
                    onClick = { startRemote(useHotspot = false) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(stringResource(R.string.remote_start_lan))
                }
                OutlinedButton(onClick = ::startHotspot, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                    Text(stringResource(R.string.remote_start_hotspot))
                }
            }
            RemoteHostPhase.STARTING, RemoteHostPhase.RUNNING, RemoteHostPhase.STOPPING -> {
                OutlinedButton(
                    onClick = viewModel.remoteObservatory::stop,
                    enabled = state.phase != RemoteHostPhase.STOPPING,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(stringResource(R.string.remote_stop))
                }
            }
        }

        state.message?.takeIf(String::isNotBlank)?.takeIf { state.phase == RemoteHostPhase.ERROR }?.let { message ->
            Text(
                message,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (nearbyPermissionDenied) {
            Text(
                stringResource(R.string.remote_permission_required),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }

        Card(Modifier.fillMaxWidth().testTag("remote-iris-settings")) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.remote_iris_section_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    stringResource(R.string.remote_iris_section_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!irisModelEnabled) {
                    Text(
                        stringResource(R.string.remote_iris_model_required),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                IrisScopeSwitch(
                    title = stringResource(R.string.remote_iris_control_enabled),
                    checked = irisSettings.controlEnabled,
                    enabled = irisModelEnabled,
                    testTag = "remote-iris-control",
                    onCheckedChange = {
                        irisSettingsStore.setControlEnabled(it)
                        viewModel.remoteObservatory.onIrisPolicyChanged()
                    },
                )
                IrisScopeSwitch(
                    title = stringResource(R.string.remote_iris_view_enabled),
                    checked = irisSettings.workspaceViewEnabled,
                    enabled = irisModelEnabled,
                    testTag = "remote-iris-view",
                    onCheckedChange = {
                        irisSettingsStore.setWorkspaceViewEnabled(it)
                        viewModel.remoteObservatory.onIrisPolicyChanged()
                    },
                )
                IrisScopeSwitch(
                    title = stringResource(R.string.remote_iris_live_enabled),
                    checked = irisSettings.liveEnabled,
                    enabled = irisModelEnabled,
                    testTag = "remote-iris-live",
                    onCheckedChange = {
                        irisSettingsStore.setLiveEnabled(it)
                        viewModel.remoteObservatory.onIrisPolicyChanged()
                    },
                )
            }
        }

        if (state.phase == RemoteHostPhase.RUNNING) {
            SharedRemoteHostPowerCard(hostSummary)
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                modifier = Modifier.fillMaxWidth().testTag("remote-revoke-card")
            ) {
                Column(
                    Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(remoteControlCardTitle, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.remote_clients, state.clientCount),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        revokeControlHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = { confirmRevokeControl = true },
                        enabled = revokeAvailable,
                        modifier = Modifier.fillMaxWidth().testTag("remote-revoke-control"),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(revokeControlLabel)
                    }
                }
            }
            state.hotspotSsid?.let { ssid ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Text(
                        stringResource(R.string.remote_hotspot_credentials, ssid, state.hotspotPassphrase.orEmpty()),
                        modifier = Modifier.padding(14.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            if (state.addresses.isEmpty()) {
                Text(
                    stringResource(R.string.remote_waiting_network),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            state.controlUrl?.let { QrCodeCard(stringResource(R.string.remote_control_qr), it,
                stringResource(R.string.remote_control_qr_desc)) }
            state.viewUrl?.let { QrCodeCard(stringResource(R.string.remote_view_qr), it,
                stringResource(R.string.remote_view_qr_desc)) }
            RemoteLiveBroadcastSettingsPanel(
                state = liveUiState,
                callbacks = liveCallbacks,
                modifier = Modifier.fillMaxWidth(),
                qrSlot = { url, contentDescription -> LiveWatchQr(url, contentDescription) }
            )
        }

        if (!batteryOptimizationIgnored) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            pendingStart.value = null
                            runCatching {
                                batteryOptimizationRequest.launch(Intent(
                                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:${context.packageName}")
                                ))
                            }.onFailure {
                                AppSettingsNavigator.openApplicationDetails(context)
                            }
                        }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                            Text(stringResource(R.string.remote_allow_background))
                        }
                        OutlinedButton(
                            onClick = { AppSettingsNavigator.openApplicationDetails(context) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(stringResource(R.string.remote_open_app_settings))
                        }
                    }
                }
            }
        }
    }
    if (confirmRevokeControl && revokeAvailable) {
        AlertDialog(
            onDismissRequest = { confirmRevokeControl = false },
            title = { Text(revokeControlDialogTitle) },
            text = { Text(revokeControlHint) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRevokeControl = false
                        viewModel.remoteObservatory.revokeRemoteControl()
                    },
                    modifier = Modifier.testTag("remote-revoke-confirm")
                ) {
                    Text(revokeControlConfirm)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmRevokeControl = false },
                    modifier = Modifier.testTag("remote-revoke-cancel")
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun IrisScopeSwitch(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun RemoteClientSummary(state: RemoteClientState) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            remoteClientPhaseLabel(state),
            style = MaterialTheme.typography.labelLarge,
            color = if (state.phase == RemoteClientPhase.ERROR) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurface
        )
        if (state.phase == RemoteClientPhase.CONNECTED ||
            state.phase == RemoteClientPhase.RECONNECTING
        ) {
            if (state.role == RemoteSessionRole.VIEW) {
                Text(
                    stringResource(R.string.remote_client_view_only),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
            Text(
                stringResource(
                    R.string.remote_client_control,
                    stringResource(
                        if (state.isController) R.string.remote_control_active
                        else R.string.remote_control_waiting
                    )
                ),
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                stringResource(
                    R.string.remote_client_camera,
                    state.cameraName ?: state.cameraState ?: stringResource(R.string.remote_camera_none)
                ),
                style = MaterialTheme.typography.bodyMedium
            )
            state.sequenceTitle?.let { title ->
                Text(
                    stringResource(
                        R.string.remote_client_sequence,
                        title,
                        state.sequenceDone,
                        state.sequencePlanned
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Text(
                stringResource(R.string.remote_client_clients, state.clients),
                style = MaterialTheme.typography.bodyMedium
            )
            if (state.phase == RemoteClientPhase.CONNECTED) {
                Text(
                    stringResource(R.string.remote_client_native_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        state.message?.takeIf(String::isNotBlank)?.takeIf { state.phase == RemoteClientPhase.ERROR }?.let { message ->
            Text(
                message,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun QrCodeCard(title: String, value: String, contentDescription: String) {
    val bitmap = remember(value) { createQrBitmap(value) }
    DisposableEffect(bitmap) {
        onDispose { bitmap?.recycle() }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = contentDescription,
                    modifier = Modifier.size(232.dp)
                )
            }
        }
    }
}

@Composable
private fun LiveWatchQr(url: String, contentDescription: String) {
    val bitmap = remember(url) { createQrBitmap(url) }
    DisposableEffect(bitmap) {
        onDispose { bitmap?.recycle() }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = contentDescription,
            modifier = Modifier.size(176.dp).testTag("remote-live-qr")
        )
    } else {
        Box(
            modifier = Modifier
                .size(176.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                .testTag("remote-live-qr-placeholder"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                stringResource(R.string.remote_live_broadcast_qr_placeholder),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun createQrBitmap(value: String): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(
        value,
        BarcodeFormat.QR_CODE,
        512,
        512,
        mapOf(EncodeHintType.MARGIN to 2)
    )
    val pixels = IntArray(matrix.width * matrix.height)
    for (y in 0 until matrix.height) {
        for (x in 0 until matrix.width) {
            pixels[y * matrix.width + x] = if (matrix[x, y]) 0xff000000.toInt() else 0xffffffff.toInt()
        }
    }
    Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)
    }
}.getOrNull()

@Composable
private fun remotePhaseLabel(state: RemoteObservatoryState): String = stringResource(
    when (state.phase) {
        RemoteHostPhase.STOPPED -> R.string.remote_phase_stopped
        RemoteHostPhase.STARTING -> R.string.remote_phase_starting
        RemoteHostPhase.RUNNING -> R.string.remote_phase_running
        RemoteHostPhase.STOPPING -> R.string.remote_phase_stopping
        RemoteHostPhase.ERROR -> R.string.remote_phase_error
    }
)

@Composable
private fun remoteClientPhaseLabel(state: RemoteClientState): String = stringResource(
    when (state.phase) {
        RemoteClientPhase.STOPPED -> R.string.remote_client_stopped
        RemoteClientPhase.CONNECTING -> R.string.remote_client_connecting
        RemoteClientPhase.CONNECTED -> R.string.remote_client_connected
        RemoteClientPhase.RECONNECTING -> R.string.remote_client_reconnecting
        RemoteClientPhase.ERROR -> R.string.remote_client_error
    }
)
