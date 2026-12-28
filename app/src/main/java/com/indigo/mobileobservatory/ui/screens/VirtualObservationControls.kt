package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.ui.components.SharedVirtualObservationBar
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel

@Composable
fun VirtualObservationEntry(vm: CameraViewModel) {
    val session by vm.virtualObservation.collectAsStateWithPageLifecycle()
    val busy by vm.virtualObservationBusy.collectAsStateWithPageLifecycle()
    val message by vm.virtualObservationMessage.collectAsStateWithPageLifecycle()
    val remoteActive by vm.remoteSessionActive.collectAsStateWithPageLifecycle()
    val remoteActiveSession by vm.remoteVirtualObservationActive.collectAsStateWithPageLifecycle()
    val remoteBusy by vm.remoteVirtualObservationBusy.collectAsStateWithPageLifecycle()
    val remoteMessage by vm.remoteVirtualObservationMessage.collectAsStateWithPageLifecycle()
    val effectiveActive = if (remoteActive) remoteActiveSession else session != null
    val effectiveBusy = if (remoteActive) remoteBusy else busy
    val displayedMessage = if (remoteActive) remoteMessage.orEmpty() else message
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.virtual_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.virtual_description), style = MaterialTheme.typography.bodySmall)
            if (displayedMessage.isNotEmpty()) Text(displayedMessage, color = MaterialTheme.colorScheme.error)
            ObservatoryPrimaryButton(
                onClick = if (remoteActive && effectiveActive) vm::stopVirtualObservation else vm::startVirtualObservation,
                enabled = if (remoteActive) !effectiveBusy else session == null && !busy,
                modifier = Modifier.testTag(if (remoteActive && effectiveActive) "virtual-remote-stop" else "virtual-start")
            ) {
                Text(stringResource(when {
                    remoteActive && effectiveActive -> R.string.sim_camera_stop
                    effectiveBusy -> R.string.connecting
                    else -> R.string.virtual_start
                }))
            }
        }
    }
}

/** Native adapter for the shared virtual observation bar/overlay. */
@Composable
fun VirtualObservationBar(
    vm: CameraViewModel,
    captureOverlay: Boolean = false,
    expansion: MutableState<Boolean>? = null
) {
    val actions = rememberAndroidCaptureActions(vm)
    val binding = rememberAndroidVirtualObservation(vm) ?: return
    val remoteActive by vm.remoteSessionActive.collectAsStateWithPageLifecycle()
    val remoteState by vm.remoteClient.state.collectAsStateWithPageLifecycle()
    val remoteCanControl = remoteState.phase == com.indigo.mobileobservatory.remote.RemoteClientPhase.CONNECTED &&
        remoteState.isController
    SharedVirtualObservationBar(
        state = binding.state,
        canControl = if (remoteActive) remoteCanControl else true,
        actions = actions,
        captureOverlay = captureOverlay,
        expansion = expansion
    )
}
