package com.indigo.mobileobservatory.ui.screens

import android.content.Context
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.ui.components.PopupWindowBackHandler
import com.indigo.mobileobservatory.ui.components.RegisterSettingsExitGuard
import com.indigo.mobileobservatory.ui.components.SettingsExitConfirmation
import com.indigo.mobileobservatory.ui.components.rememberSettingsExitState
import com.indigo.mobileobservatory.ui.devices.DeviceControlDestination
import com.indigo.mobileobservatory.ui.model.ObservatoryNavigationActions
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Equipment owns the complete device details. Both the full accessories page and the
 * status-strip shortcut render the shared equipment page and its shared settings page.
 */
@Composable
fun AccessoriesScreen(
    viewModel: CameraViewModel,
    modifier: Modifier = Modifier,
    onOpenCamera: () -> Unit = {},
    onBack: (() -> Unit)? = null
) {
    val navigation = remember(onOpenCamera, onBack) {
        object : ObservatoryNavigationActions {
            override fun openCapture() = onOpenCamera()
            override fun closePage() { onBack?.invoke() }
        }
    }
    val session = rememberAndroidObservatorySession(
        viewModel = viewModel,
        solarViewModel = viewModel.solarScanViewModel,
        navigation = navigation
    )
    val settingsHost = rememberAndroidEquipmentSettingsHost(viewModel)
    LaunchedEffect(Unit) { viewModel.scanAccessories() }
    val close = onBack
    if (close != null) BackHandler { close() }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        ObservatoryEquipmentScreen(
            state = session.state,
            actions = session.actions,
            modifier = Modifier.fillMaxWidth(),
            deviceSettingsHost = settingsHost,
            cameraExtras = { CameraEnvironmentControls(viewModel) }
        )
    }
}

/** One tap from the global status strip; dismissing preserves the underlying task. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceQuickControlSheet(
    viewModel: CameraViewModel,
    deviceKey: String,
    onDismiss: () -> Unit,
    onOpenCamera: () -> Unit = {}
) {
    val destination = DeviceControlDestination.fromKey(deviceKey) ?: return
    val initialKey = sharedEquipmentSelectionKey(destination)
    val navigation = remember(onDismiss, onOpenCamera) {
        object : ObservatoryNavigationActions {
            override fun openCapture() {
                onDismiss()
                onOpenCamera()
            }
            override fun closePage() = onDismiss()
        }
    }
    val session = rememberAndroidObservatorySession(
        viewModel = viewModel,
        solarViewModel = viewModel.solarScanViewModel,
        navigation = navigation
    )
    val settingsHost = rememberAndroidEquipmentSettingsHost(viewModel)
    val mountMotion by viewModel.mountMotionState.collectAsStateWithPageLifecycle()
    val stopMount = stringResource(R.string.stop_mount)
    val exit = rememberSettingsExitState()
    var settingsWasVisible by remember { mutableStateOf(false) }
    val settingsBridge = remember(exit, initialKey) {
        ObservatoryEquipmentSettingsExitBridge().apply {
            onSync = { dirty, canSave, saving, saveError, save, clearDraft ->
                exit.dirty = dirty
                exit.canSave = canSave
                exit.saving = saving
                exit.saveError = saveError
                exit.save = save
                exit.clearDraft = clearDraft
            }
        }
    }
    val saveExit: () -> Unit = remember(settingsBridge, exit) { { settingsBridge.save() } }
    val clearExit: () -> Unit = remember(settingsBridge, exit) { { settingsBridge.clearDraft() } }
    val safetyAction = remember(mountMotion.showsGlobalStop, stopMount) {
        if (mountMotion.showsGlobalStop) stopMount to viewModel::stopMountMotion else null
    }
    RegisterSettingsExitGuard(exit)
    SideEffect {
        exit.register("close", onDismiss)
        exit.safetyAction = safetyAction
        exit.save = saveExit
        exit.clearDraft = clearExit
    }
    SettingsExitConfirmation(exit)
    val host = LocalView.current
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { value ->
            if (value == SheetValue.Hidden && (exit.dirty || exit.saving)) {
                exit.request("close")
                false
            } else true
        }
    )
    ModalBottomSheet(
        onDismissRequest = {
            // On API 26-32 Material 3 consumes BACK before notifying Compose. Restore the
            // sheet while the shared settings page asks to keep or discard its draft.
            if (Build.VERSION.SDK_INT < 33 && (exit.dirty || exit.saving)) {
                scope.launch { sheet.show() }
                exit.request("close")
            } else exit.request("close")
        },
        sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        MatchDevicePopupToHostWidth(host)
        PopupWindowBackHandler { exit.request("close") }
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(deviceTitle(destination), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = { exit.request("close") }) {
                    Icon(Icons.Default.Close, stringResource(R.string.close))
                }
            }
            if (mountMotion.showsGlobalStop) {
                MountMotionStopBanner(
                    state = mountMotion,
                    onStop = viewModel::stopMountMotion,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                ObservatoryEquipmentScreen(
                    state = session.state,
                    actions = session.actions,
                    modifier = Modifier.fillMaxWidth(),
                    deviceSettingsHost = settingsHost,
                    deviceSettingsExitBridge = settingsBridge,
                    initialDeviceKey = initialKey,
                    onBackFromDetail = { exit.request("close") },
                    cameraExtras = { CameraEnvironmentControls(viewModel) },
                    onDeviceSettingsVisibleChanged = { visible ->
                        if (!visible && settingsWasVisible) {
                            exit.dirty = false
                            exit.saving = false
                            exit.saveError = null
                            exit.clearDraft = {}
                        }
                        settingsWasVisible = visible
                    }
                )
            }
        }
    }
}

private fun sharedEquipmentSelectionKey(destination: DeviceControlDestination): String = when (destination) {
    DeviceControlDestination.CAMERA -> "main_camera"
    DeviceControlDestination.MOUNT -> "mount"
    DeviceControlDestination.COOLER -> "cooler"
    DeviceControlDestination.FILTER -> "filter_wheel"
    DeviceControlDestination.FOCUSER -> "focuser"
    DeviceControlDestination.COVER -> "cover"
    DeviceControlDestination.ROTATOR -> "rotator"
    DeviceControlDestination.POWER -> "power_box"
}

/** Material 3 1.1.2 snapshots screenWidthDp for its panel even when the owning activity draws under cutouts. */
@Composable
private fun MatchDevicePopupToHostWidth(host: View) {
    val popup = LocalView.current
    DisposableEffect(host, popup) {
        val resize = Runnable {
            val panel = popup.rootView
            val params = panel.layoutParams as? WindowManager.LayoutParams ?: return@Runnable
            if (panel !== host.rootView && panel.isAttachedToWindow &&
                params.type == WindowManager.LayoutParams.TYPE_APPLICATION_PANEL &&
                host.width > 0 && params.width != host.width
            ) {
                params.width = host.width
                (panel.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).updateViewLayout(panel, params)
            }
        }
        val listener = View.OnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) popup.post(resize)
        }
        host.addOnLayoutChangeListener(listener)
        popup.post(resize)
        onDispose {
            host.removeOnLayoutChangeListener(listener)
            popup.removeCallbacks(resize)
        }
    }
}

@Composable
private fun deviceTitle(destination: DeviceControlDestination): String = stringResource(
    when (destination) {
        DeviceControlDestination.CAMERA -> R.string.tab_camera
        DeviceControlDestination.MOUNT -> R.string.tab_mount
        DeviceControlDestination.COOLER -> R.string.cooler
        DeviceControlDestination.FILTER -> R.string.filter_wheel
        DeviceControlDestination.FOCUSER -> R.string.focuser
        DeviceControlDestination.COVER -> R.string.cover_calibrator
        DeviceControlDestination.ROTATOR -> R.string.motorized_caa
        DeviceControlDestination.POWER -> R.string.power_management
    }
)

/** Runtime environment controls remain immediate; defaults are edited in the shared settings page. */
@Composable
private fun CameraEnvironmentControls(viewModel: CameraViewModel) {
    val heaterSupported by viewModel.heaterSupported.collectAsStateWithPageLifecycle()
    val heaterLevel by viewModel.heaterLevel.collectAsStateWithPageLifecycle()
    val heaterMaximum by viewModel.heaterMaxLevel.collectAsStateWithPageLifecycle()
    val fanSupported by viewModel.fanSupported.collectAsStateWithPageLifecycle()
    val fanLevel by viewModel.fanLevel.collectAsStateWithPageLifecycle()
    val fanMaximum by viewModel.fanMaxLevel.collectAsStateWithPageLifecycle()
    if (heaterSupported || fanSupported) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.wf_device_runtime_hint), style = MaterialTheme.typography.bodySmall)
                if (heaterSupported && heaterMaximum > 0) {
                    EnvironmentLevelControl(
                        stringResource(R.string.anti_dew_heater),
                        heaterLevel,
                        heaterMaximum,
                        viewModel::setHeaterLevel
                    )
                }
                if (fanSupported && fanMaximum > 0) {
                    EnvironmentLevelControl(
                        stringResource(R.string.fan_speed),
                        fanLevel,
                        fanMaximum,
                        viewModel::setFanLevel
                    )
                }
            }
        }
    }
}

@Composable
private fun EnvironmentLevelControl(title: String, current: Int, maximum: Int, onChange: (Int) -> Unit) {
    var value by remember(current) { mutableStateOf(current.toFloat()) }
    if (maximum <= 1) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title)
            Switch(checked = current > 0, onCheckedChange = { onChange(if (it) 1 else 0) })
        }
    } else {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Slider(
            value = value,
            onValueChange = { value = it },
            onValueChangeFinished = { onChange(value.roundToInt()) },
            valueRange = 0f..maximum.toFloat(),
            steps = (maximum - 1).coerceAtMost(100)
        )
    }
}
