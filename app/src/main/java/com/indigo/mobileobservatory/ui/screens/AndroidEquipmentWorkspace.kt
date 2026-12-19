package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.model.ObservatoryNavigationActions
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentScreen
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanViewModel
import androidx.compose.ui.res.stringResource

@Composable
internal fun AndroidEquipmentWorkspace(
    viewModel: CameraViewModel,
    solarScanViewModel: SolarScanViewModel,
    onOpenCamera: () -> Unit,
    onOpenOptics: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenStarMap: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var advancedDevice by rememberSaveable { mutableStateOf<String?>(null) }
    val advanced = advancedDevice
    if (advanced != null) {
        ObservatoryPopupBackHandler(enabled = true) { advancedDevice = null }
        if (advanced == "mount") {
            Column(Modifier.fillMaxSize()) {
                ObservatorySubpageHeader(
                    title = stringResource(R.string.tab_mount),
                    onBack = { advancedDevice = null }
                )
                MountControlScreen(
                    viewModel = viewModel,
                    onOpenStarMap = { advancedDevice = null; onOpenStarMap() },
                    onOpenPolarAlignment = {},
                    onOpenGuiding = { advancedDevice = null; onOpenGuide() },
                    showObservingShortcuts = false,
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            DeviceSettingsScreen(
                cameraViewModel = viewModel,
                deviceKey = advanced,
                onBack = { advancedDevice = null }
            )
        }
        return
    }

    val navigation = remember {
        object : ObservatoryNavigationActions {
            override fun openStarMap() = onOpenStarMap()
            override fun openCapture() = onOpenCamera()
            override fun openTools() = Unit
            override fun openTargetLibrary() = onOpenStarMap()
            override fun openPointingCalibration() = onOpenOptics()
            override fun openGuide() = onOpenGuide()
            override fun openPlateSolve() = Unit
            override fun openPolarSolve() = Unit
            override fun openSequence() = Unit
            override fun openLiveStack() = Unit
            override fun openPostStack() = Unit
            override fun openSolarScan() = Unit
            override fun closePage() = onBack()
        }
    }
    val session = rememberAndroidObservatorySession(
        viewModel = viewModel,
        solarViewModel = solarScanViewModel,
        navigation = navigation
    )
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        ObservatoryEquipmentScreen(
            state = session.state,
            actions = session.actions,
            modifier = Modifier.fillMaxWidth(),
            deviceSettingsAvailable = { it != "cooler" && it != "guide_camera" },
            onOpenDeviceSettings = { key ->
                advancedDevice = when (key) {
                    "main_camera" -> "camera"
                    "filter_wheel" -> "filter"
                    "power_box" -> "power"
                    "mount", "focuser", "cover", "rotator" -> key
                    else -> null
                }
            }
        )
    }
}

