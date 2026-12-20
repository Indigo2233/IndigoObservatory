package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.indigo.mobileobservatory.ui.model.ObservatoryVirtualObservationUi
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlinx.coroutines.delay

internal data class AndroidVirtualObservationBinding(
    val state: ObservatoryVirtualObservationUi
)

/** Reads the native Host or legacy remote mirror state for the shared bar/menu/actions. */
internal fun androidVirtualObservationState(viewModel: CameraViewModel): ObservatoryVirtualObservationUi? {
    if (viewModel.remoteSessionActive.value) {
        val host = viewModel.remoteClient.state.value.host
        val message = viewModel.remoteVirtualObservationMessage.value ?: host.virtualObservationMessage
        val active = viewModel.remoteVirtualObservationActive.value
        val busy = viewModel.remoteVirtualObservationBusy.value || host.virtualObservationBusy
        if (!active && !busy && !host.virtualObservation && message.isNullOrBlank()) return null
        return ObservatoryVirtualObservationUi(
            active = active,
            busy = busy,
            eastDeg = host.virtualPoleEastDeg ?: 0.0,
            upDeg = host.virtualPoleUpDeg ?: 0.0,
            starsVisible = host.virtualStarsVisible,
            failedSolvesRemaining = host.virtualFailedSolvesRemaining,
            decBacklashMs = host.virtualDecBacklashMs,
            message = message
        )
    }
    val session = viewModel.virtualObservation.value ?: return null
    val pole = session.model.poleError()
    return ObservatoryVirtualObservationUi(
        active = true,
        busy = viewModel.virtualObservationBusy.value,
        eastDeg = pole.first,
        upDeg = pole.second,
        starsVisible = session.model.starsVisible,
        failedSolvesRemaining = session.model.failedSolvesRemaining,
        decBacklashMs = session.model.decBacklashMs,
        message = viewModel.virtualObservationMessage.value.takeIf(String::isNotBlank)
    )
}

@Composable
internal fun rememberAndroidVirtualObservation(
    viewModel: CameraViewModel
): AndroidVirtualObservationBinding? {
    val localSession by viewModel.virtualObservation.collectAsStateWithPageLifecycle()
    val localBusy by viewModel.virtualObservationBusy.collectAsStateWithPageLifecycle()
    val localMessage by viewModel.virtualObservationMessage.collectAsStateWithPageLifecycle()
    val remoteActive by viewModel.remoteSessionActive.collectAsStateWithPageLifecycle()
    val remoteSession by viewModel.remoteVirtualObservationActive.collectAsStateWithPageLifecycle()
    val remoteBusy by viewModel.remoteVirtualObservationBusy.collectAsStateWithPageLifecycle()
    val remoteMessage by viewModel.remoteVirtualObservationMessage.collectAsStateWithPageLifecycle()
    val remoteState by viewModel.remoteClient.state.collectAsStateWithPageLifecycle()
    // Touch the collected values so state recomputes when any of them changes.
    @Suppress("UNUSED_VARIABLE")
    val observed = listOf(
        localSession, localBusy, localMessage, remoteActive, remoteSession, remoteBusy, remoteMessage, remoteState
    )
    val state = androidVirtualObservationState(viewModel) ?: return null
    var poll by remember { mutableStateOf(0) }
    LaunchedEffect(state.active) {
        if (state.active) {
            while (true) {
                delay(500)
                poll++
            }
        }
    }
    @Suppress("UNUSED_VARIABLE")
    val polled = poll
    return AndroidVirtualObservationBinding(state)
}
