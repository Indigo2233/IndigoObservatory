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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.permissions.AppSettingsNavigator
import com.indigo.mobileobservatory.remote.RemoteHostPhase
import com.indigo.mobileobservatory.remote.RemoteObservatoryState
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel

@Composable
internal fun RemoteObservatorySettingsPage(viewModel: CameraViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val powerManager = remember { context.getSystemService(PowerManager::class.java) }
    val state by viewModel.remoteObservatory.state.collectAsStateWithPageLifecycle()
    var startHotspotAfterPermission by remember { mutableStateOf(false) }
    var nearbyPermissionDenied by remember { mutableStateOf(false) }
    var batteryOptimizationIgnored by remember {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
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
        Text(
            stringResource(R.string.remote_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AssistChip(
                onClick = {},
                label = { Text(remotePhaseLabel(state)) },
                enabled = false
            )
            if (state.phase == RemoteHostPhase.RUNNING) {
                AssistChip(
                    onClick = {},
                    label = {
                        Text(stringResource(
                            if (state.useHotspot) R.string.remote_network_hotspot else R.string.remote_network_lan
                        ))
                    },
                    enabled = false
                )
            }
        }

        when (state.phase) {
            RemoteHostPhase.STOPPED, RemoteHostPhase.ERROR -> {
                Button(
                    onClick = { startRemote(useHotspot = false) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.remote_start_lan))
                }
                OutlinedButton(onClick = ::startHotspot, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.remote_start_hotspot))
                }
            }
            RemoteHostPhase.STARTING, RemoteHostPhase.RUNNING, RemoteHostPhase.STOPPING -> {
                OutlinedButton(
                    onClick = viewModel.remoteObservatory::stop,
                    enabled = state.phase != RemoteHostPhase.STOPPING,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.remote_stop))
                }
            }
        }

        state.message?.takeIf(String::isNotBlank)?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.phase == RemoteHostPhase.ERROR) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (nearbyPermissionDenied) {
            Text(
                stringResource(R.string.remote_permission_required),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }

        if (state.phase == RemoteHostPhase.RUNNING) {
            RemoteRuntimeSummary(state)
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
            } else {
                Text(
                    stringResource(R.string.remote_addresses, state.addresses.joinToString()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            state.controlUrl?.let { QrCodeCard(stringResource(R.string.remote_control_qr), it,
                stringResource(R.string.remote_control_qr_desc)) }
            state.viewUrl?.let { QrCodeCard(stringResource(R.string.remote_view_qr), it,
                stringResource(R.string.remote_view_qr_desc)) }
        }

        if (!batteryOptimizationIgnored) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.remote_battery_optimized),
                        style = MaterialTheme.typography.bodySmall
                    )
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
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.remote_allow_background))
                        }
                        OutlinedButton(
                            onClick = { AppSettingsNavigator.openApplicationDetails(context) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.remote_open_app_settings))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteRuntimeSummary(state: RemoteObservatoryState) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.remote_clients, state.clientCount))
        state.batteryPercent?.let { percent ->
            Text(stringResource(
                R.string.remote_battery_status,
                percent,
                stringResource(if (state.externalPower) R.string.remote_power_external else R.string.remote_power_battery)
            ))
        }
        Text(stringResource(R.string.remote_thermal, state.thermalStatus))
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
            Text(value, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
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
