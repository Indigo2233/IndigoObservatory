package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.ui.components.RegisterSettingsExitGuard
import com.indigo.mobileobservatory.ui.components.SettingsExitConfirmation
import com.indigo.mobileobservatory.ui.components.rememberSettingsExitState
import com.indigo.mobileobservatory.ui.model.ObservatoryNavigationActions
import com.indigo.mobileobservatory.ui.screens.ObservatoryEquipmentScreen
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanViewModel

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
    val deviceSettingsHost = rememberAndroidEquipmentSettingsHost(viewModel)
    val mountMotion by viewModel.mountMotionState.collectAsStateWithPageLifecycle()
    val stopMount = stringResource(R.string.stop_mount)
    val settingsExit = rememberSettingsExitState()
    val settingsBridge = remember(settingsExit) {
        ObservatoryEquipmentSettingsExitBridge().apply {
            onSync = { dirty, canSave, saving, saveError, _, _ ->
                settingsExit.dirty = dirty
                settingsExit.canSave = canSave
                settingsExit.saving = saving
                settingsExit.saveError = saveError
            }
        }
    }
    val saveExit: () -> Unit = remember(settingsBridge, settingsExit) { { settingsBridge.save() } }
    val clearExit: () -> Unit = remember(settingsBridge, settingsExit) { { settingsBridge.clearDraft() } }
    val safetyAction = remember(mountMotion.showsGlobalStop, stopMount) {
        if (mountMotion.showsGlobalStop) stopMount to viewModel::stopMountMotion else null
    }
    RegisterSettingsExitGuard(settingsExit)
    SideEffect {
        settingsExit.safetyAction = safetyAction
        settingsExit.save = saveExit
        settingsExit.clearDraft = clearExit
    }
    SettingsExitConfirmation(settingsExit)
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
            deviceSettingsHost = deviceSettingsHost,
            deviceSettingsExitBridge = settingsBridge
        )
    }
}

